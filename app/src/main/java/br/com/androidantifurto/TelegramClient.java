package br.com.androidantifurto;

import android.location.Location;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;

final class TelegramClient {
    static final String TEST = "[TESTE] ";
    static final String REAL = "[ALERTA REAL] ";
    static final String REMOTE = "[PEDIDO REMOTO] ";
    record Receipt(String error, long messageId) {}
    private record Response(int status, JSONObject json) {}
    record BotCheck(String name, String error) {}

    static BotCheck verifyBot(TelegramConfig config) throws Exception {
        String jsonType = "application/json; charset=UTF-8";
        Response identity = exchange(config, "getMe", jsonType, new byte[]{'{', '}'}, 8_000);
        if (identity.status() != 200) return new BotCheck(null, failureMessage(identity.status()));
        if (!identity.json().optBoolean("ok")) return new BotCheck(null, "O Telegram não confirmou o bot.");
        String name = identity.json().getJSONObject("result").getString("username");
        byte[] body = new JSONObject().put("chat_id", Long.parseLong(config.chat()))
                .toString().getBytes(StandardCharsets.UTF_8);
        Response chat = exchange(config, "getChat", jsonType, body, 8_000);
        if (chat.status() != 200 || !chat.json().optBoolean("ok")) {
            return new BotCheck(name, "O Telegram não confirmou o chat. Confira o ID e a conversa com o bot.");
        }
        return new BotCheck(name, null);
    }

    static JSONArray updates(TelegramConfig config, long offset) throws Exception {
        JSONObject request = new JSONObject().put("offset", offset).put("timeout", 20)
                .put("limit", 30).put("allowed_updates", new JSONArray().put("message"));
        Response response = exchange(config, "getUpdates", "application/json; charset=UTF-8",
                request.toString().getBytes(StandardCharsets.UTF_8), 28_000);
        if (response.status() != 200) throw new UpdateException(response.status());
        if (!response.json().optBoolean("ok")) throw new UpdateException(response.json().optInt("error_code"));
        return response.json().getJSONArray("result");
    }

    static final class UpdateException extends java.io.IOException {
        final int status;

        UpdateException(int status) {
            super("getUpdates HTTP " + status);
            this.status = status;
        }
    }

    static boolean hasWebhook(TelegramConfig config) throws Exception {
        Response response = exchange(config, "getWebhookInfo", "application/json; charset=UTF-8",
                new byte[]{'{', '}'}, 8_000);
        if (response.status() != 200 || !response.json().optBoolean("ok")) return false;
        return !response.json().getJSONObject("result").optString("url").isEmpty();
    }

    static Receipt sendMessage(TelegramConfig config, String message) throws Exception {
        JSONObject json = new JSONObject().put("chat_id", Long.parseLong(config.chat()))
                .put("text", message);
        return postJson(config, "sendMessage", json);
    }

    static String sendLocation(TelegramConfig config, Location location, long replyTo) throws Exception {
        if (replyTo <= 0) return "O Telegram não confirmou a mensagem que identifica o mapa.";
        JSONObject json = new JSONObject().put("chat_id", Long.parseLong(config.chat()))
                .put("latitude", location.getLatitude()).put("longitude", location.getLongitude())
                .put("horizontal_accuracy", location.getAccuracy())
                .put("reply_parameters", new JSONObject().put("message_id", replyTo));
        return postJson(config, "sendLocation", json).error();
    }

    private static Receipt postJson(TelegramConfig config, String method, JSONObject json) throws Exception {
        return post(config, method, "application/json; charset=UTF-8",
                json.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String sendPhoto(TelegramConfig config, byte[] jpeg, String caption) throws Exception {
        String boundary = UUID.randomUUID().toString();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n"
                + config.chat() + "\r\n--" + boundary
                + "\r\nContent-Disposition: form-data; name=\"caption\"\r\n\r\n" + caption
                + "\r\n--" + boundary
                + "\r\nContent-Disposition: form-data; name=\"photo\"; filename=\"foto.jpg\""
                + "\r\nContent-Type: image/jpeg\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(jpeg);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return post(config, "sendPhoto", "multipart/form-data; boundary=" + boundary,
                body.toByteArray()).error();
    }

    private static Receipt post(TelegramConfig config, String method, String contentType, byte[] payload)
            throws Exception {
        Response response = exchange(config, method, contentType, payload, 8_000);
        if (response.status() != 200) return new Receipt(failureMessage(response.status()), 0);
        if (!response.json().optBoolean("ok")) return new Receipt("O Telegram não confirmou o envio.", 0);
        return new Receipt(null, response.json().getJSONObject("result").getLong("message_id"));
    }

    private static Response exchange(TelegramConfig config, String method, String contentType,
                                     byte[] payload, int readTimeout) throws Exception {
        URL url = new URL("https://api.telegram.org/bot" + config.token() + "/" + method);
        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(readTimeout);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", contentType);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload);
            }
            int status = connection.getResponseCode();
            if (status != 200) {
                return new Response(status, null);
            }
            try (BufferedReader input = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                char[] buffer = new char[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    body.append(buffer, 0, count);
                }
                return new Response(status, new JSONObject(body.toString()));
            }
        } finally {
            connection.disconnect();
        }
    }

    static String failureMessage(int status) {
        return switch (status) {
            case 400 -> "Telegram (400). Confira o ID do chat e envie /start ao seu bot.";
            case 401, 404 -> "Telegram (" + status + "). Confira o token do seu bot no BotFather.";
            case 403 -> "Telegram (403). Desbloqueie o bot ou confira a permissão dele para enviar ao chat.";
            case 429 -> "Telegram (429). Aguarde antes de testar novamente.";
            default -> "O Telegram recusou o envio (HTTP " + status + ").";
        };
    }
}
