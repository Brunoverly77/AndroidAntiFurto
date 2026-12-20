package br.com.androidantifurto;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Size;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PinCameraService extends Service {
    private static final String CHANNEL = "pin_camera";
    private static final String STOP = "br.com.androidantifurto.STOP_PIN_CAMERA";
    private static final String STOP_SIGNAL = "br.com.androidantifurto.STOP_RECOVERY_SIGNAL";
    private static PinCameraService armed;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Runnable timeout = () -> captureFailed("Tempo esgotado ao abrir a câmera frontal.");
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private boolean uploading;
    private boolean testCapture;
    private final ArrayDeque<String> pendingPhotos = new ArrayDeque<>();
    private String activeAlert;
    private RemoteRecovery remote;
    private RecoverySignal recoverySignal;

    static boolean isArmed() {
        return armed != null;
    }

    static void refreshRemote() {
        if (armed == null) return;
        if (!armed.remote.enabled()) armed.recoverySignal.stop();
        armed.remote.start();
        armed.getSystemService(NotificationManager.class).notify(43, armed.protectionNotification());
    }

    static void playRecoverySignal(RemoteRecovery.Signal signal) {
        if (armed != null) armed.recoverySignal.play(signal);
    }

    static boolean hasExistingNotificationChannel(NotificationManager notifications) {
        NotificationChannel channel = notifications.getNotificationChannel(CHANNEL);
        return channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void requestAlertPhoto(String id) {
        if (armed != null) {
            armed.pendingPhotos.add(id);
            armed.captureNext();
        }
    }

    static boolean requestTest() {
        if (armed == null || armed.reader != null || armed.uploading
                || !armed.pendingPhotos.isEmpty() || !PinFailureReceiver.enabled(armed)) return false;
        armed.capture(true);
        return true;
    }

    private void captureNext() {
        if (armed != this || reader != null || uploading || activeAlert != null
                || !PinFailureReceiver.enabled(this)) return;
        while (!pendingPhotos.isEmpty()) {
            String id = pendingPhotos.remove();
            try {
                org.json.JSONObject alert = new AlertQueue(this).get(id);
                if (alert == null || AlertQueue.evidenceExpired(alert)) continue;
            } catch (Exception ignored) {
                continue;
            }
            activeAlert = id;
            capture(false);
            return;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP_SIGNAL.equals(intent.getAction())) {
            if (armed != this || recoverySignal == null) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            recoverySignal.stop();
            record("Sinal de localização parado no aparelho.");
            return START_STICKY;
        }
        if (intent != null && STOP.equals(intent.getAction())) {
            PinFailureReceiver.setEnabled(this, false);
            record("Proteção automática desligada pela notificação.");
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,
                "Foto frontal no alerta de PIN", NotificationManager.IMPORTANCE_LOW));
        if (!PinFailureReceiver.enabled(this) || !PinFailureReceiver.cameraAuthorized(this)
                || !new CredentialStore(this).configured()
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                || !canNotify(notifications)) {
            record("Foto frontal indisponível. Confira o alerta de PIN e as notificações do app.");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (remote == null) remote = new RemoteRecovery(this);
        if (recoverySignal == null) {
            PendingIntent stopSignal = PendingIntent.getService(this, 2, new Intent(this, PinCameraService.class)
                    .setAction(STOP_SIGNAL), PendingIntent.FLAG_IMMUTABLE);
            recoverySignal = new RecoverySignal(this, handler, stopSignal);
        }
        try {
            startForeground(43, protectionNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
            armed = this;
            ProtectionRestartReceiver.dismiss(this);
            remote.start();
            record("Foto frontal para alerta de PIN ativada.");
            return START_STICKY;
        } catch (SecurityException | IllegalStateException ignored) {
            record("O Android não autorizou o serviço de câmera.");
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification protectionNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, PinCameraService.class)
                .setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_shield)
                .setContentTitle("AndroidAntiFurto · foto frontal ativa")
                .setContentText(remote.enabled()
                        ? "Foto e localização podem ser solicitadas pelo Telegram."
                        : "Uma foto pode ser enviada após um erro de PIN.")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Desligar proteção", stop).build())
                .build();
    }

    @SuppressLint("MissingPermission")
    private void capture(boolean test) {
        if (reader != null || uploading || !PinFailureReceiver.enabled(this)) return;
        testCapture = test;
        if (!canNotify(getSystemService(NotificationManager.class))) {
            captureFailed("Ative a notificação de foto frontal para usar a câmera.");
            stopSelf();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            captureFailed("Permissão de câmera revogada.");
            stopSelf();
            return;
        }
        CameraManager manager = getSystemService(CameraManager.class);
        try {
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics info = manager.getCameraCharacteristics(id);
                if (!Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT)
                        .equals(info.get(CameraCharacteristics.LENS_FACING))) continue;
                StreamConfigurationMap formats = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                Size size = formats == null ? null : photoSize(formats.getOutputSizes(ImageFormat.JPEG));
                if (size == null) continue;
                ImageReader photo = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.JPEG, 2);
                reader = photo;
                photo.setOnImageAvailableListener(this::onPhoto, handler);
                handler.postDelayed(timeout, 8000);
                Integer orientation = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
                manager.openCamera(id, getMainExecutor(), cameraCallback(photo, orientation));
                return;
            }
            captureFailed("Câmera frontal indisponível para o alerta de PIN.");
        } catch (CameraAccessException | RuntimeException ignored) {
            captureFailed("O Android não disponibilizou a câmera frontal com a tela bloqueada.");
        }
    }

    private boolean canNotify(NotificationManager notifications) {
        return notifications.areNotificationsEnabled() && hasExistingNotificationChannel(notifications);
    }

    private CameraDevice.StateCallback cameraCallback(ImageReader photo, Integer orientation) {
        return new CameraDevice.StateCallback() {
            @Override
            public void onOpened(CameraDevice device) {
                if (reader != photo) {
                    device.close();
                    return;
                }
                camera = device;
                OutputConfiguration output = new OutputConfiguration(photo.getSurface());
                try {
                    device.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                            List.of(output), getMainExecutor(), new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession configured) {
                            if (reader != photo) {
                                configured.close();
                                return;
                            }
                            session = configured;
                            try {
                                CaptureRequest.Builder request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                request.addTarget(photo.getSurface());
                                if (orientation != null) request.set(CaptureRequest.JPEG_ORIENTATION, orientation);
                                configured.capture(request.build(), null, handler);
                            } catch (CameraAccessException | RuntimeException ignored) {
                                captureFailed("A câmera frontal não conseguiu tirar a foto.");
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession failed) {
                            failed.close();
                            if (reader == photo) captureFailed("A câmera frontal recusou a configuração da foto.");
                        }
                    }));
                } catch (CameraAccessException | RuntimeException ignored) {
                    captureFailed("O Android não abriu uma sessão de câmera frontal.");
                }
            }

            @Override
            public void onDisconnected(CameraDevice device) {
                device.close();
                if (reader == photo) captureFailed("A câmera frontal foi desconectada pelo Android.");
            }

            @Override
            public void onError(CameraDevice device, int error) {
                device.close();
                if (reader == photo) captureFailed("A câmera frontal ficou indisponível (código " + error + ").");
            }
        };
    }

    private static Size photoSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return null;
        Size selected = sizes[0];
        for (Size size : sizes) {
            int pixels = size.getWidth() * size.getHeight();
            int selectedPixels = selected.getWidth() * selected.getHeight();
            if (selectedPixels > 1_000_000 ? pixels < selectedPixels
                    : pixels <= 1_000_000 && pixels > selectedPixels) selected = size;
        }
        return selected;
    }

    private void onPhoto(ImageReader photo) {
        if (reader != photo) return;
        byte[] jpeg;
        try (Image image = photo.acquireNextImage()) {
            if (image == null) return;
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            jpeg = new byte[buffer.remaining()];
            buffer.get(jpeg);
        } catch (RuntimeException ignored) {
            captureFailed("A câmera não retornou uma imagem válida.");
            return;
        }
        closeCapture();
        if (activeAlert != null) {
            finishAlertPhoto(jpeg);
            return;
        }
        new TestResults(this).showCapturedPhoto(jpeg);
        uploading = true;
        network.execute(() -> {
            if (Thread.currentThread().isInterrupted()) return;
            String error;
            try {
                error = PinFailureReceiver.enabled(this)
                        ? TelegramClient.sendPhoto(new CredentialStore(this).load(), jpeg,
                                TelegramClient.TEST + "Foto frontal")
                        : "Ative o alerta de PIN em Permissões.";
            } catch (Exception ignored) {
                error = "Foto capturada. Envio ao Telegram sem confirmação.";
            }
            String failure = error;
            handler.post(() -> {
                if (!testCapture) return;
                uploading = false;
                completePhotoTest(failure);
                captureNext();
            });
        });
    }

    private void captureFailed(String message) {
        closeCapture();
        if (testCapture) completePhotoTest(message);
        else record(message);
        if (activeAlert != null) finishAlertPhoto(null);
        else handler.post(this::captureNext);
    }

    private void completePhotoTest(String error) {
        testCapture = false;
        String detail = error == null ? "Foto enviada ao Telegram." : error;
        new TestResults(this).finish(TestResults.Part.PHOTO, error == null, detail);
        record("Teste completo · " + detail);
    }

    private void finishAlertPhoto(byte[] jpeg) {
        String id = activeAlert;
        activeAlert = null;
        storeAlertPhoto(id, jpeg);
        PinFailureReceiver.resumeDelivery(this);
        handler.post(this::captureNext);
    }

    private void storeAlertPhoto(String id, byte[] jpeg) {
        try {
            if (new AlertQueue(this).photo(id, jpeg)) {
                record("Foto frontal guardada na fila do alerta de PIN.");
            }
        } catch (Exception ignored) {
            record("O app não conseguiu guardar a foto do alerta.");
        }
    }

    private void closeCapture() {
        handler.removeCallbacks(timeout);
        if (session != null) session.close();
        if (camera != null) camera.close();
        if (reader != null) reader.close();
        session = null;
        camera = null;
        reader = null;
    }

    private void record(String message) {
        new EventLog(this).add(message);
    }

    @Override
    public void onDestroy() {
        if (armed == this) armed = null;
        if (remote != null) remote.stop();
        if (recoverySignal != null) recoverySignal.stop();
        closeCapture();
        if (testCapture) completePhotoTest("Serviço de câmera interrompido.");
        if (activeAlert != null) storeAlertPhoto(activeAlert, null);
        for (String id : pendingPhotos) storeAlertPhoto(id, null);
        pendingPhotos.clear();
        network.shutdownNow();
        super.onDestroy();
    }
}
