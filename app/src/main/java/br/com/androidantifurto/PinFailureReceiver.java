package br.com.androidantifurto;

import android.Manifest;
import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.UserHandle;

public final class PinFailureReceiver extends DeviceAdminReceiver {
    static final int JOB_ID = 42;
    static final int LOCATION_JOB_ID = 44;
    private static int queueVersion;

    static int queueVersion() {
        return queueVersion;
    }

    static ComponentName component(Context context) {
        return new ComponentName(context, PinFailureReceiver.class);
    }

    static boolean administratorActive(Context context) {
        return context.getSystemService(DevicePolicyManager.class).isAdminActive(component(context));
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("pin_alert", Context.MODE_PRIVATE);
    }

    static boolean hasProtectionSetting(Context context) {
        return settings(context).contains("enabled");
    }

    static boolean enabled(Context context) {
        return settings(context).getBoolean("enabled", false) && administratorActive(context);
    }

    static boolean cameraAuthorized(Context context) {
        return settings(context).getBoolean("camera_authorized", false);
    }

    static void authorizeCamera(Context context) {
        settings(context).edit().putBoolean("camera_authorized", true).apply();
    }

    static void setEnabled(Context context, boolean enabled) {
        settings(context).edit().putBoolean("enabled", enabled).apply();
        if (!enabled) {
            ProtectionRestartReceiver.dismiss(context);
            context.stopService(new Intent(context, PinCameraService.class));
            context.getSystemService(JobScheduler.class).cancel(JOB_ID);
            context.getSystemService(JobScheduler.class).cancel(LOCATION_JOB_ID);
        } else {
            resumeDelivery(context);
        }
    }

    static boolean canUseLocation(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    static void resumeDelivery(Context context) {
        if (enabled(context) && new CredentialStore(context).configured()
                && !new AlertQueue(context).ids().isEmpty()) schedule(context, JOB_ID);
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        setEnabled(context, false);
    }

    @Override
    public void onPasswordFailed(Context context, Intent intent, UserHandle user) {
        if (!android.os.Process.myUserHandle().equals(user) || !enabled(context)) return;

        EventLog events = new EventLog(context);
        events.add("O Android informou uma tentativa incorreta de desbloqueio.");
        CredentialStore credentials = new CredentialStore(context);
        if (!credentials.configured()) {
            events.add("Alerta de PIN pendente de configuração do bot.");
            return;
        }
        try {
            enqueue(context, credentials.load(), false);
        } catch (Exception ignored) {
            events.add("O app não conseguiu preparar o alerta de PIN.");
        }
    }

    static void enqueue(Context context, TelegramConfig config, boolean remote) throws Exception {
        EventLog events = new EventLog(context);
        boolean camera = PinCameraService.isArmed();
        boolean location = canUseLocation(context);
        String id = new AlertQueue(context).add(config.chat(), camera, location, remote);
        queueVersion++;
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities network = connectivity.getNetworkCapabilities(connectivity.getActiveNetwork());
        boolean connected = network != null && network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        String label = remote ? "Pedido remoto" : "Alerta de PIN";
        events.add(label + (connected ? " salvo. Aguardando envio ao Telegram."
                : " salvo. Aguardando conexão."));
        if (camera) PinCameraService.requestAlertPhoto(id);
        else events.add("Foto frontal indisponível para " + (remote ? "o pedido remoto." : "o alerta de PIN."));
        if (location && !schedule(context, LOCATION_JOB_ID)) {
            new AlertQueue(context).location(id, null, false);
        }
        if (!location) events.add("Localização do alerta indisponível. Confira as permissões de localização.");
        if (!schedule(context, JOB_ID)) events.add(label + " salvo. Agendamento pendente.");
    }

    private static boolean schedule(Context context, int id) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(id) != null) return true;
        boolean delivery = id == JOB_ID;
        JobInfo.Builder job = new JobInfo.Builder(id, new ComponentName(context,
                delivery ? PinAlertJob.class : PinLocationJob.class));
        if (delivery) job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (scheduler.schedule(job.setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS) return true;
            job.setExpedited(false);
        }
        return scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS;
    }
}
