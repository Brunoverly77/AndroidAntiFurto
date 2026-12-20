package br.com.androidantifurto;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.FutureTask;

final class RemoteRecovery {
    enum Signal { SILENT, VIBRATION, SOUND }
    private static final long MAX_COMMAND_AGE_SECONDS = 300;
    private static final Object POLL_LOCK = new Object();
    private final Context context;
    private final SharedPreferences settings;
    private Thread worker;

    RemoteRecovery(Context context) {
        this.context = context.getApplicationContext();
        settings = context.getSharedPreferences("remote_recovery", Context.MODE_PRIVATE);
    }

    boolean enabled() {
        return settings.getLong("enabledSince", 0) > 0;
    }

    void setEnabled(boolean enabled) {
        settings.edit().putLong("enabledSince", enabled ? nowSeconds() : 0).apply();
    }

    void reset() {
        settings.edit().clear().apply();
    }

    void start() {
        stop();
        if (!enabled()) return;
        long since = settings.getLong("enabledSince", 0);
        worker = new Thread(() -> poll(since), "telegram-recovery");
        worker.start();
    }

    void stop() {
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    private void poll(long since) {
        Thread current = Thread.currentThread();
        String lastStatus = null;
        while (!current.isInterrupted() && settings.getLong("enabledSince", 0) == since) {
            TelegramConfig config = null;
            try {
                config = new CredentialStore(context).load();
                TelegramConfig receivingConfig = config;
                long userId = Long.parseLong(config.chat());
                if (userId <= 0) return;
                long offset = settings.getLong("offset", 0);
                // Telegram can choose a new update ID after a week without any updates.
                if (nowSeconds() - settings.getLong("offsetTime", 0) >= 6 * 24 * 3600L) offset = 0;
                JSONArray updates;
                synchronized (POLL_LOCK) {
                    if (current.isInterrupted()) return;
                    updates = TelegramClient.updates(config, offset);
                }
                if (!"connected".equals(lastStatus)) {
                    record(current, "Comando /localizar conectado ao Telegram.");
                    lastStatus = "connected";
                }
                for (int i = 0; i < updates.length() && !current.isInterrupted(); i++) {
                    JSONObject update = updates.getJSONObject(i);
                    long updateId = update.getLong("update_id");
                    if (updateId < offset) continue;
                    JSONObject message = update.optJSONObject("message");
                    boolean locate = message != null && authorizedMessage(message, userId, since);
                    FutureTask<Boolean> accept = new FutureTask<>(() -> {
                        if (worker != current || !enabled() || !PinCameraService.isArmed()
                                || !PinFailureReceiver.enabled(context)
                                || !receivingConfig.equals(new CredentialStore(context).load())) return false;
                        if (locate) {
                            PinFailureReceiver.enqueue(context, receivingConfig, true);
                            PinCameraService.playRecoverySignal(signalFor(message.optString("text")));
                        }
                        return settings.edit().putLong("offset", updateId + 1)
                                .putLong("offsetTime", nowSeconds()).commit();
                    });
                    context.getMainExecutor().execute(accept);
                    if (!accept.get()) return;
                    offset = updateId + 1;
                }
            } catch (InterruptedException ignored) {
                current.interrupt();
            } catch (Exception failure) {
                if (!current.isInterrupted()) {
                    String status = describeFailure(config, failure);
                    if (!status.equals(lastStatus)) record(current, status);
                    lastStatus = status;
                }
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException interrupted) {
                    current.interrupt();
                }
            }
        }
    }

    private static String describeFailure(TelegramConfig config, Exception failure) {
        if (failure instanceof TelegramClient.UpdateException error) {
            if (error.status == 409) {
                try {
                    if (config != null && TelegramClient.hasWebhook(config)) {
                        return "/localizar indisponível (409): o bot usa um webhook. Use um bot dedicado sem webhook.";
                    }
                } catch (Exception ignored) {
                    return "/localizar indisponível (409): conflito ao consultar mensagens do bot.";
                }
                return "/localizar indisponível (409): outra integração está lendo as mensagens do bot.";
            }
            return "/localizar indisponível. " + TelegramClient.failureMessage(error.status);
        }
        if (failure instanceof java.net.SocketTimeoutException) {
            return "/localizar temporariamente sem resposta do Telegram. O app vai tentar novamente.";
        }
        if (failure instanceof java.io.IOException) {
            return "/localizar sem conexão. Confira a internet do Samsung.";
        }
        return "/localizar não conseguiu ler ou processar a resposta do Telegram.";
    }

    private void record(Thread current, String status) {
        context.getMainExecutor().execute(() -> {
            if (worker == current) new EventLog(context).add(status);
        });
    }

    private static boolean authorizedMessage(JSONObject message, long userId, long since) {
        JSONObject chat = message.optJSONObject("chat");
        JSONObject sender = message.optJSONObject("from");
        return chat != null && sender != null && authorizedCommand(userId, chat.optLong("id"),
                sender.optLong("id"), chat.optString("type"), message.optString("text"),
                sender.optBoolean("is_bot"), message.has("forward_origin") || message.has("sender_chat"),
                message.optLong("date"), since, nowSeconds());
    }

    static boolean authorizedCommand(long userId, long chatId, long senderId, String chatType,
                                     String text, boolean bot, boolean forwarded, long date, long since, long now) {
        return userId > 0 && userId == chatId && userId == senderId && "private".equals(chatType)
                && signalFor(text) != null && !bot && !forwarded
                && date >= since && date <= now + 30 && date >= now - MAX_COMMAND_AGE_SECONDS;
    }

    static Signal signalFor(String message) {
        return switch (message.trim()) {
            case "/localizar" -> Signal.SILENT;
            case "/localizar vibrar" -> Signal.VIBRATION;
            case "/localizar som" -> Signal.SOUND;
            default -> null;
        };
    }

    private static long nowSeconds() {
        return System.currentTimeMillis() / 1000;
    }
}
