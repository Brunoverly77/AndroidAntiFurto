package br.com.androidantifurto;

import static org.junit.Assert.*;
import org.junit.Test;

public class TelegramConfigTest {
    private static final String TOKEN = "123456789:abcdefghijklmnopqrst_0123456789";

    @Test public void acceptsPrivateAndGroupIds() {
        assertTrue(TelegramConfig.valid(TOKEN, "123456789"));
        assertTrue(TelegramConfig.valid(TOKEN, "-1001234567890"));
    }

    @Test public void rejectsInvalidTokenAndChat() {
        assertFalse(TelegramConfig.valid(TOKEN + "/sendMessage", "1"));
        assertFalse(TelegramConfig.valid("short", "1"));
        assertFalse(TelegramConfig.valid(TOKEN, "0"));
        assertFalse(TelegramConfig.valid(TOKEN, "@chat"));
        assertFalse(TelegramConfig.valid(TOKEN, "12345678901234567"));
    }
}