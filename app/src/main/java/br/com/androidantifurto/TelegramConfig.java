package br.com.androidantifurto;

record TelegramConfig(String token, String chat) {
    static boolean valid(String token, String chat) {
        return token.matches("[0-9]{1,20}:[A-Za-z0-9_-]{20,128}")
                && chat.matches("-?[1-9][0-9]{0,15}");
    }
}