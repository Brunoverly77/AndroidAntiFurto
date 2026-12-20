package br.com.androidantifurto;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RemoteRecoveryTest {
    @Test
    public void recognizesOnlyTheSupportedSignalOptions() {
        assertEquals(RemoteRecovery.Signal.SILENT, RemoteRecovery.signalFor("/localizar"));
        assertEquals(RemoteRecovery.Signal.VIBRATION, RemoteRecovery.signalFor("/localizar vibrar"));
        assertEquals(RemoteRecovery.Signal.SOUND, RemoteRecovery.signalFor("/localizar som"));
        assertTrue(RemoteRecovery.authorizedCommand(42, 42, 42, "private", "/localizar som",
                false, false, 995, 900, 1000));
        assertFalse(RemoteRecovery.authorizedCommand(42, 42, 43, "private", "/localizar vibrar",
                false, false, 995, 900, 1000));
    }

    @Test
    public void onlyConfiguredPrivateSenderCanRequestRecovery() {
        assertTrue(RemoteRecovery.authorizedCommand(42, 42, 42, "private", "/localizar",
                false, false, 995, 900, 1000));
        assertFalse(RemoteRecovery.authorizedCommand(42, 42, 43, "private", "/localizar",
                false, false, 995, 900, 1000));
        assertFalse(RemoteRecovery.authorizedCommand(42, 42, 42, "group", "/localizar",
                false, false, 995, 900, 1000));
        assertFalse(RemoteRecovery.authorizedCommand(42, 42, 42, "private", "/localizar",
                false, true, 995, 900, 1000));
    }

    @Test
    public void ignoresStaleCommandsAndCommandsBeforeOptIn() {
        assertFalse(RemoteRecovery.authorizedCommand(42, 42, 42, "private", "/localizar",
                false, false, 800, 900, 1000));
        assertFalse(RemoteRecovery.authorizedCommand(42, 42, 42, "private", "/localizar",
                false, false, 699, 500, 1000));
        assertFalse(RemoteRecovery.authorizedCommand(42, 42, 42, "private", "/localizar outra coisa",
                false, false, 995, 900, 1000));
    }
}
