package br.com.androidantifurto;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.location.Location;
import android.location.LocationManager;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class PinLocationJob extends JobService {
    private Thread worker;

    @Override
    public boolean onStartJob(JobParameters params) {
        if (!PinFailureReceiver.enabled(this)) return false;
        int version = PinFailureReceiver.queueVersion();
        worker = new Thread(() -> {
            collect();
            Thread finished = Thread.currentThread();
            getMainExecutor().execute(() -> {
                if (worker != finished) return;
                worker = null;
                jobFinished(params, version != PinFailureReceiver.queueVersion());
                PinFailureReceiver.resumeDelivery(this);
            });
        }, "pin-location");
        worker.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        return PinFailureReceiver.enabled(this);
    }

    private void collect() {
        AlertQueue queue = new AlertQueue(this);
        List<String> alerts = new ArrayList<>();
        for (String id : queue.ids()) {
            try {
                JSONObject alert = queue.get(id);
                if (alert != null && alert.optBoolean("locationPending") && !AlertQueue.evidenceExpired(alert)) {
                    alerts.add(id);
                }
            } catch (Exception ignored) {
                // Continue collecting for other independent alerts.
            }
        }
        if (alerts.isEmpty()) return;
        try {
            LocationManager manager = getSystemService(LocationManager.class);
            Location position = PinFailureReceiver.canUseLocation(this) ? LocationSearch.find(manager) : null;
            boolean lastKnown = false;
            if (position == null && PinFailureReceiver.canUseLocation(this)) {
                position = LocationSearch.lastKnown(manager);
                lastKnown = position != null;
                if (position == null) position = LocationSearch.find(manager);
            }
            if (Thread.currentThread().isInterrupted() || !PinFailureReceiver.enabled(this)) return;
            if (!PinFailureReceiver.canUseLocation(this)) position = null;
            for (String id : alerts) {
                try {
                    boolean saved = queue.location(id, position, lastKnown);
                    String message = !saved ? "O Samsung não forneceu localização para o alerta real."
                            : lastKnown ? "Última posição conhecida guardada para o alerta real."
                            : "Localização guardada para o alerta real.";
                    getMainExecutor().execute(() -> new EventLog(this).add(message));
                } catch (Exception ignored) {
                    // The delivery job can send any other available parts.
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
