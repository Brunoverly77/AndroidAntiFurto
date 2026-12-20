package br.com.androidantifurto;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.location.Location;
import android.os.SystemClock;
import android.util.Base64;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public final class PinAlertJob extends JobService {
    private enum Delivery { DONE, WAITING_FOR_EVIDENCE, RETRY }
    private Thread worker;

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!PinFailureReceiver.enabled(this) || !new CredentialStore(this).configured()) return false;
        int version = PinFailureReceiver.queueVersion();
        worker = new Thread(() -> {
            boolean retry = deliverQueued();
            Thread finished = Thread.currentThread();
            getMainExecutor().execute(() -> {
                if (worker != finished) return;
                worker = null;
                jobFinished(params, retry || version != PinFailureReceiver.queueVersion());
            });
        }, "pin-alert-delivery");
        worker.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        return PinFailureReceiver.enabled(this) && new CredentialStore(this).configured();
    }

    private boolean deliverQueued() {
        AlertQueue queue = new AlertQueue(this);
        boolean retry = false;
        List<String> awaitingEvidence = new ArrayList<>();
        long evidenceDeadline = SystemClock.elapsedRealtime() + 13_000;
        for (String id : queue.ids()) {
            if (Thread.currentThread().isInterrupted() || !PinFailureReceiver.enabled(this)) return false;
            Delivery result = deliverOne(queue, id);
            if (result == Delivery.WAITING_FOR_EVIDENCE) awaitingEvidence.add(id);
            if (result == Delivery.RETRY) retry = true;
        }
        for (String id : awaitingEvidence) {
            if (Thread.currentThread().isInterrupted() || !PinFailureReceiver.enabled(this)) return false;
            try {
                queue.awaitEvidence(id, evidenceDeadline);
                if (deliverOne(queue, id) != Delivery.DONE) retry = true;
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return false;
            } catch (Exception ignored) {
                retry = true;
            }
        }
        return retry;
    }

    private Delivery deliverOne(AlertQueue queue, String id) {
        try {
            TelegramConfig config = new CredentialStore(this).load();
            JSONObject alert = queue.get(id);
            if (alert == null || !config.chat().equals(alert.optString("chat"))) return Delivery.DONE;
            if (!deliver(queue, id, config, alert)) return Delivery.RETRY;
            if (!queue.finish(id)) return Delivery.WAITING_FOR_EVIDENCE;
            record("Alerta de PIN enviado ao Telegram.");
            return Delivery.DONE;
        } catch (Exception ignored) {
            return Delivery.RETRY;
        }
    }

    private boolean deliver(AlertQueue queue, String id, TelegramConfig config, JSONObject alert) throws Exception {
        boolean remote = alert.optBoolean("remote");
        String tag = remote ? TelegramClient.REMOTE : TelegramClient.REAL;
        String time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                .format(new Date(alert.getLong("time")));
        long replyTo = alert.optLong("messageId");
        if (!alert.optBoolean("textSent")) {
            TelegramClient.Receipt receipt = TelegramClient.sendMessage(config,
                    tag + (remote ? "Solicitação de foto e localização. " : "Tentativa incorreta de desbloqueio. ") + time);
            if (receipt.error() != null) return false;
            replyTo = receipt.messageId();
            queue.deliveredText(id, replyTo);
        }
        if (!mayContinue(config)) return false;
        if (alert.has("photo")) {
            byte[] jpeg = Base64.decode(alert.getString("photo"), Base64.NO_WRAP);
            if (TelegramClient.sendPhoto(config, jpeg, tag + "Foto frontal · " + time) != null) return false;
            queue.delivered(id, "photo");
            record(remote ? "Foto do pedido remoto confirmada pelo Telegram."
                    : "Foto frontal do alerta real confirmada pelo Telegram.");
        }
        if (!mayContinue(config)) return false;
        if (alert.has("latitude")) {
            if (alert.has("lastKnownTime")) {
                replyTo = alert.optLong("locationMessageId");
                if (replyTo <= 0) {
                    String readAt = DateFormat.getTimeInstance(DateFormat.MEDIUM)
                            .format(new Date(alert.getLong("lastKnownTime")));
                    TelegramClient.Receipt receipt = TelegramClient.sendMessage(config, tag
                            + "Última localização conhecida, obtida às " + readAt + ". Evento: " + time);
                    if (receipt.error() != null) return false;
                    replyTo = receipt.messageId();
                    queue.labelLastKnownLocation(id, replyTo);
                }
            } else if (replyTo <= 0) {
                TelegramClient.Receipt receipt = TelegramClient.sendMessage(config,
                        tag + "Localização do evento. " + time);
                if (receipt.error() != null) return false;
                replyTo = receipt.messageId();
                queue.deliveredText(id, replyTo);
            }
            Location position = new Location("alert");
            position.setLatitude(alert.getDouble("latitude"));
            position.setLongitude(alert.getDouble("longitude"));
            position.setAccuracy((float) alert.getDouble("accuracy"));
            if (TelegramClient.sendLocation(config, position, replyTo) != null) return false;
            queue.delivered(id, "location");
            record(remote ? "Localização do pedido remoto confirmada pelo Telegram."
                    : "Localização do alerta real confirmada pelo Telegram.");
        }
        return true;
    }

    private void record(String message) {
        getMainExecutor().execute(() -> new EventLog(this).add(message));
    }

    private boolean mayContinue(TelegramConfig config) throws Exception {
        return !Thread.currentThread().isInterrupted() && PinFailureReceiver.enabled(this)
                && config.equals(new CredentialStore(this).load());
    }
}
