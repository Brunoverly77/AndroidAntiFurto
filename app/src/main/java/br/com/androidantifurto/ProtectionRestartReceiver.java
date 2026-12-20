package br.com.androidantifurto;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ProtectionRestartReceiver extends BroadcastReceiver {
    private static final String CHANNEL = "protection_restart";
    private static final int NOTIFICATION_ID = 46;

    @Override
    @SuppressLint("MissingPermission")
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || !PinFailureReceiver.enabled(context)
                || !PinFailureReceiver.cameraAuthorized(context)
                || !new CredentialStore(context).configured()
                || PinCameraService.isArmed()) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                "Retomar proteção após reiniciar", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context, 46,
                new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        manager.notify(NOTIFICATION_ID, new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle("Retomar câmera do AndroidAntiFurto")
                .setContentText("Toque para abrir o app e retomar as fotos dos alertas.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
    }

    static void dismiss(Context context) {
        context.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);
    }
}
