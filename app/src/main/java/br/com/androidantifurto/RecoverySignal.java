package br.com.androidantifurto;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Handler;
import android.os.VibrationEffect;
import android.os.Vibrator;

final class RecoverySignal {
    private static final AudioAttributes ALARM = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build();
    private static final long DURATION_MS = 60_000;
    private static final String CHANNEL = "recovery_signal";
    private static final int NOTIFICATION_ID = 45;
    private final Context context;
    private final Handler handler;
    private final PendingIntent stopAction;
    private final Runnable endSignal = this::stop;
    private Ringtone ringtone;
    private Vibrator vibrator;

    RecoverySignal(Context context, Handler handler, PendingIntent stopAction) {
        this.context = context;
        this.handler = handler;
        this.stopAction = stopAction;
    }

    void play(RemoteRecovery.Signal signal) {
        if (signal == null || signal == RemoteRecovery.Signal.SILENT) return;
        stop();
        EventLog events = new EventLog(context);
        if (signal == RemoteRecovery.Signal.SOUND) {
            try {
                ringtone = RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM));
                if (ringtone != null) {
                    ringtone.setAudioAttributes(ALARM);
                    ringtone.setLooping(true);
                    ringtone.play();
                }
                events.add(ringtone != null && ringtone.isPlaying() ? "Som do pedido remoto iniciado."
                        : "Som do pedido remoto indisponível. Confira o volume de alarmes.");
            } catch (RuntimeException ignored) {
                events.add("O Android não conseguiu tocar o som do pedido remoto.");
            }
        }
        boolean vibrating = vibrate(events);
        boolean sounding = ringtone != null && ringtone.isPlaying();
        if (!sounding && !vibrating) {
            stop();
            return;
        }
        handler.postDelayed(endSignal, DURATION_MS);
        showStopNotification(sounding);
    }

    @SuppressWarnings("deprecation")
    private boolean vibrate(EventLog events) {
        try {
            vibrator = context.getSystemService(Vibrator.class);
            if (vibrator != null && vibrator.hasVibrator()) {
                int cycles = (int) (DURATION_MS / 1000);
                long[] pulses = new long[1 + cycles * 2];
                for (int i = 1; i < pulses.length; i += 2) {
                    pulses[i] = 700;
                    pulses[i + 1] = 300;
                }
                vibrator.vibrate(VibrationEffect.createWaveform(pulses, -1), ALARM);
                events.add("Vibração do pedido remoto solicitada ao Android.");
                return true;
            } else {
                events.add("Vibração indisponível para o pedido remoto.");
            }
        } catch (RuntimeException ignored) {
            events.add("O Android não autorizou a vibração do pedido remoto.");
        }
        return false;
    }

    private void showStopNotification(boolean sounding) {
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Sinal de localização",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);
        notifications.createNotificationChannel(channel);
        notifications.notify(NOTIFICATION_ID, new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(sounding ? "Toque de localização ativo" : "Vibração de localização ativa")
                .setContentText("Toque para parar o sinal.")
                .setContentIntent(stopAction)
                .addAction(new Notification.Action.Builder(null, "Parar som e vibração", stopAction).build())
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setTimeoutAfter(DURATION_MS)
                .build());
    }

    void stop() {
        handler.removeCallbacks(endSignal);
        if (ringtone != null) {
            ringtone.stop();
            ringtone = null;
        }
        if (vibrator != null) {
            vibrator.cancel();
            vibrator = null;
        }
        context.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);
    }
}
