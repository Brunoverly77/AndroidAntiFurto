package br.com.androidantifurto;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.LayoutInflater;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity {
    private static final int LOCATION_PERMISSION = 1;
    private static final int PIN_ADMIN = 3;
    private static final int BACKGROUND_LOCATION = 4;
    private static final int PIN_CAMERA_PERMISSION = 6;
    private static final String APPROXIMATE = Manifest.permission.ACCESS_COARSE_LOCATION;
    private static final String PRECISE = Manifest.permission.ACCESS_FINE_LOCATION;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();

    private CredentialStore credentials;
    private EventLog events;
    private TestResults testResults;
    private RemoteRecovery remoteRecovery;
    private LocationManager locations;
    private Future<?> locationRequest;
    private int locationRequestId;
    private boolean sending;
    private boolean testsSelected;
    private String botChat = "";
    private String botName = "";
    private String botVerification = "";
    private int botCheckId;
    private final SharedPreferences.OnSharedPreferenceChangeListener historyListener =
            (preferences, key) -> refresh();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_main);
        View screen = findViewById(R.id.screen);
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        credentials = new CredentialStore(this);
        events = new EventLog(this);
        testResults = new TestResults(this);
        remoteRecovery = new RemoteRecovery(this);
        locations = getSystemService(LocationManager.class);
        bind(R.id.tab_dashboard, () -> selectTab(false));
        bind(R.id.tab_tests, () -> selectTab(true));
        bind(R.id.protection_switch, this::toggleProtection);
        selectTab(state != null && state.getBoolean("testsSelected"));
        bind(R.id.authorize, this::configurePermissions);
        bind(R.id.configure, this::configureBot);
        bind(R.id.test, () -> {
            testResults.begin(TestResults.Part.MESSAGE, "Enviando mensagem…");
            sendTest(TestResults.Part.MESSAGE, "AndroidAntiFurto: notificação de teste.", null);
        });
        bind(R.id.full_test, this::testProtection);
        bind(R.id.open_test_map, this::openTestMap);
        bind(R.id.clear, () -> confirm("Limpar histórico?", "Os eventos locais serão apagados.",
                () -> {
                    events.clear();
                    refresh();
                }));
        verifyBot();
    }

    @Override
    protected void onStart() {
        super.onStart();
        events.listen(historyListener);
        testResults.listen(historyListener);
    }

    @Override
    protected void onResume() {
        super.onResume();
        observeSystemState();
        PinFailureReceiver.resumeDelivery(this);
        startCameraIfReady();
        refresh();
    }

    @Override
    protected void onStop() {
        super.onStop();
        events.unlisten(historyListener);
        testResults.unlisten(historyListener);
        cancelLocation();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("testsSelected", testsSelected);
    }

    private void selectTab(boolean tests) {
        boolean changed = tests != testsSelected;
        testsSelected = tests;
        findViewById(R.id.tab_dashboard).setSelected(!tests);
        findViewById(R.id.tab_tests).setSelected(tests);
        findViewById(R.id.dashboard_page).setVisibility(tests ? View.GONE : View.VISIBLE);
        findViewById(R.id.tests_page).setVisibility(tests ? View.VISIBLE : View.GONE);
        if (changed) ((ScrollView) findViewById(R.id.tab_scroll)).scrollTo(0, 0);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && credentials != null) refresh();
    }

    private void bind(int id, Runnable action) {
        findViewById(id).setOnClickListener(view -> action.run());
    }

    private void label(int id, String text) {
        ((TextView) findViewById(id)).setText(text);
    }

    private boolean locationAllowed() {
        return checkSelfPermission(APPROXIMATE) == PackageManager.PERMISSION_GRANTED;
    }

    private void observeSystemState() {
        SharedPreferences state = getSharedPreferences("system_state", MODE_PRIVATE);
        boolean allowed = locationAllowed();
        boolean enabled = locations.isLocationEnabled();
        if (state.contains("allowed") && state.getBoolean("allowed", false) != allowed) {
            events.add(allowed ? "Permissão de localização concedida." : "Permissão de localização revogada.");
        }
        if (state.contains("enabled") && state.getBoolean("enabled", false) != enabled) {
            events.add(enabled ? "Localização do aparelho ativada." : "Localização do aparelho desativada.");
        }
        state.edit().putBoolean("allowed", allowed).putBoolean("enabled", enabled).apply();
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean backgroundAllowed() {
        return granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION);
    }

    private boolean notificationsAllowed() {
        return getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    private void refresh() {
        boolean configured = credentials.configured();
        boolean pinEnabled = PinFailureReceiver.enabled(this);
        boolean cameraArmed = pinEnabled && PinCameraService.isArmed();
        boolean precise = granted(PRECISE);
        boolean ready = configured && pinEnabled && cameraArmed && precise
                && backgroundAllowed() && locations.isLocationEnabled();
        ((Switch) findViewById(R.id.protection_switch)).setChecked(pinEnabled);
        label(R.id.protection_status, ready ? "Proteção ligada"
                : pinEnabled ? "Ligada · configuração incompleta" : "Proteção desligada");
        label(R.id.permissions, "Administrador · "
                + (PinFailureReceiver.administratorActive(this) ? "Autorizado" : "Pendente")
                + "\nLocalização precisa · " + (precise ? "Autorizada" : "Pendente")
                + "\nLocalização em segundo plano · " + (backgroundAllowed() ? "Autorizada" : "Pendente")
                + "\nFoto frontal · " + (cameraArmed ? "Ativa" : "Inativa")
                + "\nNotificações · " + (notificationsAllowed() ? "Autorizadas" : "Pendentes")
                + (locations.isLocationEnabled() ? "" : "\nLocalização do aparelho desligada"));
        boolean remoteEnabled = remoteRecovery.enabled();
        label(R.id.botStatus, configured ? "Bot configurado" + (botName.isEmpty() ? "" : " · @" + botName)
                + (botChat.isEmpty() ? "" : "\nID da conversa: " + botChat)
                + "\nToken protegido"
                + (botVerification.isEmpty() ? "" : "\n" + botVerification)
                + (remoteEnabled ? "\n/localizar · " + (cameraArmed ? "Ativo" : "Aguardando proteção") : "")
                : "Bot ainda não configurado");
        label(R.id.configure, getString(configured ? R.string.edit_bot : R.string.configure_bot));
        label(R.id.history, events.display());
        boolean available = !sending && locationRequest == null
                && !testResults.isRunning(TestResults.Part.MESSAGE)
                && !testResults.isRunning(TestResults.Part.PHOTO)
                && !testResults.isRunning(TestResults.Part.LOCATION);
        boolean permissionsReady = PinFailureReceiver.administratorActive(this) && precise
                && backgroundAllowed() && granted(Manifest.permission.CAMERA) && notificationsAllowed()
                && PinFailureReceiver.cameraAuthorized(this) && locations.isLocationEnabled();
        findViewById(R.id.authorize).setEnabled(available && (!permissionsReady || (pinEnabled && !cameraArmed)));
        findViewById(R.id.configure).setEnabled(available);
        findViewById(R.id.test).setEnabled(configured && available);
        findViewById(R.id.full_test).setEnabled(configured && available);
        findViewById(R.id.tests_setup_hint).setVisibility(configured ? View.GONE : View.VISIBLE);
        showTestResult(R.id.message_result, TestResults.Part.MESSAGE);
        showTestResult(R.id.photo_result, TestResults.Part.PHOTO);
        showTestResult(R.id.location_result, TestResults.Part.LOCATION);
        ImageView photoPreview = findViewById(R.id.test_photo_preview);
        photoPreview.setImageBitmap(testResults.photoPreview());
        photoPreview.setVisibility(testResults.photoPreview() == null ? View.GONE : View.VISIBLE);
        Location locationPreview = testResults.locationPreview();
        View coordinates = findViewById(R.id.location_coordinates);
        coordinates.setVisibility(locationPreview == null ? View.GONE : View.VISIBLE);
        findViewById(R.id.open_test_map).setVisibility(coordinates.getVisibility());
        if (locationPreview != null) {
            label(R.id.location_coordinates, String.format(Locale.ROOT,
                    "Latitude: %.6f\nLongitude: %.6f", locationPreview.getLatitude(), locationPreview.getLongitude()));
        }
        findViewById(R.id.location_accuracy_hint).setVisibility(coordinates.getVisibility());
    }

    private void showTestResult(int id, TestResults.Part part) {
        TestResults.Result result = testResults.get(part);
        TextView row = findViewById(id);
        row.setText(result.detail());
        row.setTextColor(Color.parseColor(switch (result.state()) {
            case NONE -> "#B5C5D7";
            case RUNNING -> "#F7CD84";
            case SUCCESS -> "#82E8BE";
            case FAILURE -> "#FFB0AB";
        }));
    }

    private void confirm(String title, String message, Runnable action) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Confirmar", (dialog, which) -> action.run()).show();
    }

    private void configurePermissions() {
        confirm("Configurar proteção?",
                "Autorize o alerta de PIN, a localização precisa em segundo plano e a câmera frontal. "
                        + "Quando houver um erro de PIN, o app poderá enviar uma foto e a localização ao chat configurado. "
                        + "O Android vai pedir as autorizações em etapas.",
                this::continuePermissions);
    }

    private void toggleProtection() {
        if (PinFailureReceiver.enabled(this)) {
            PinFailureReceiver.setEnabled(this, false);
            record("Proteção automática desligada.");
            return;
        }
        if (!PinFailureReceiver.administratorActive(this)) {
            refresh();
            configurePermissions();
            return;
        }
        PinFailureReceiver.setEnabled(this, true);
        record("Proteção automática ligada.");
        startCameraIfReady();
    }

    private void continuePermissions() {
        if (!PinFailureReceiver.administratorActive(this)) {
            Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, PinFailureReceiver.component(this))
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.pin_admin_description));
            try {
                startActivityForResult(intent, PIN_ADMIN);
            } catch (ActivityNotFoundException | SecurityException ignored) {
                record("O Samsung não disponibilizou a ativação do administrador.");
            }
            return;
        }
        if (!PinFailureReceiver.hasProtectionSetting(this)) {
            PinFailureReceiver.setEnabled(this, true);
            events.add("Alerta de PIN ativado.");
            refresh();
        }
        if (!granted(PRECISE)) {
            requestPermissions(new String[]{PRECISE, APPROXIMATE}, LOCATION_PERMISSION);
            return;
        }
        if (!backgroundAllowed()) {
            confirm("Localização com a tela bloqueada",
                    "Na tela do Android, selecione \"" + getPackageManager().getBackgroundPermissionOptionLabel()
                            + "\" para incluir a localização no alerta de PIN.",
                    () -> requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION},
                            BACKGROUND_LOCATION));
            return;
        }
        List<String> permissions = new ArrayList<>();
        if (!granted(Manifest.permission.CAMERA)) permissions.add(Manifest.permission.CAMERA);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!permissions.isEmpty()) {
            requestPermissions(permissions.toArray(new String[0]), PIN_CAMERA_PERMISSION);
            return;
        }
        if (!notificationsAllowed()) {
            offerPermissionSettings("Ative as notificações para exibir o aviso de que a foto frontal está ativa.");
            return;
        }
        PinFailureReceiver.authorizeCamera(this);
        if (!locations.isLocationEnabled()) {
            confirm("Ativar localização do aparelho?",
                    "Ligue a localização do Samsung e volte ao painel.",
                    () -> startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        }
        if (!credentials.configured()) {
            record("Permissões autorizadas. Configure o bot para enviar alertas.");
            return;
        }
        startCameraIfReady();
        refresh();
    }

    private void startCameraIfReady() {
        if (PinCameraService.isArmed() || !PinFailureReceiver.enabled(this)
                || !credentials.configured()
                || !granted(Manifest.permission.CAMERA) || !notificationsAllowed()) return;
        if (!PinFailureReceiver.cameraAuthorized(this)) {
            // Earlier versions created the channel only after the user chose to start the camera.
            if (!PinCameraService.hasExistingNotificationChannel(getSystemService(NotificationManager.class))) return;
            PinFailureReceiver.authorizeCamera(this);
        }
        try {
            startForegroundService(new Intent(this, PinCameraService.class));
            getWindow().getDecorView().postDelayed(() -> {
                if (!isDestroyed()) refresh();
            }, 300);
        } catch (IllegalStateException | SecurityException ignored) {
            record("O Android não autorizou iniciar o serviço de foto frontal.");
        }
    }

    private void offerPermissionSettings(String message) {
        new AlertDialog.Builder(this).setTitle("Permissão pendente").setMessage(message)
                .setNegativeButton("Agora não", null)
                .setPositiveButton("Abrir configurações", (dialog, which) -> startActivity(
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", getPackageName(), null))))
                .show();
    }

    private void configureBot() {
        boolean configured = credentials.configured();
        TelegramConfig saved;
        try {
            saved = configured ? credentials.load() : null;
        } catch (Exception ignored) {
            saved = null;
        }
        TelegramConfig existing = saved;
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.BotDialogTheme);
        View fields = LayoutInflater.from(builder.getContext()).inflate(R.layout.dialog_bot, null);
        EditText token = fields.findViewById(R.id.token);
        EditText chat = fields.findViewById(R.id.chat);
        if (existing != null) {
            token.setHint(R.string.token_saved_hint);
            chat.setText(existing.chat());
        }
        builder.setTitle(configured ? R.string.edit_bot : R.string.configure_bot)
                .setMessage(existing == null ? "Informe o token do BotFather e o ID da conversa."
                        : "O token continua protegido. Preencha o campo do token apenas para substituí-lo.")
                .setView(fields).setNegativeButton("Cancelar", null).setPositiveButton("Salvar", null);
        if (configured) {
            builder.setNeutralButton("Remover", (dialog, which) -> confirm(
                    "Remover configuração?", "As credenciais serão apagadas deste aparelho.", () -> {
                        try {
                            credentials.clear();
                            botCheckId++;
                            botChat = "";
                            botName = "";
                            botVerification = "";
                            remoteRecovery.reset();
                            stopService(new Intent(this, PinCameraService.class));
                            record("Configuração do Telegram removida.");
                        } catch (Exception ignored) {
                            notifyUser("Falha ao remover a configuração.");
                            refresh();
                        }
                    }));
        }
        AlertDialog dialog = builder.create();
        View recovery = fields.findViewById(R.id.remote_recovery);
        if (existing != null) {
            recovery.setVisibility(View.VISIBLE);
            ((android.widget.Button) recovery).setText(remoteRecovery.enabled()
                    ? R.string.disable_remote_recovery : R.string.enable_remote_recovery);
            recovery.setOnClickListener(view -> {
                dialog.dismiss();
                configureRemoteRecovery();
            });
        }
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String enteredToken = token.getText().toString().trim();
            String value = enteredToken.isEmpty() && existing != null ? existing.token() : enteredToken;
            String target = chat.getText().toString().trim();
            if (!TelegramConfig.valid(value, target)) {
                notifyUser("Confira o formato do token e do ID numérico do chat.");
                return;
            }
            try {
                TelegramConfig updated = new TelegramConfig(value, target);
                if (!updated.equals(existing)) {
                    credentials.save(updated);
                    remoteRecovery.reset();
                    PinCameraService.refreshRemote();
                    PinFailureReceiver.resumeDelivery(this);
                    startCameraIfReady();
                    botName = "";
                    events.add("Configuração do Telegram atualizada.");
                }
                token.getText().clear();
                dialog.dismiss();
                verifyBot();
            } catch (Exception ignored) {
                notifyUser("O Android não conseguiu proteger as credenciais.");
            }
        });
    }

    private void verifyBot() {
        if (!credentials.configured()) return;
        int request = ++botCheckId;
        TelegramConfig config;
        try {
            config = credentials.load();
        } catch (Exception ignored) {
            botChat = "";
            botName = "";
            botVerification = "Não foi possível ler a configuração. Use Editar bot para salvá-la novamente.";
            refresh();
            return;
        }
        botChat = config.chat();
        botVerification = "Verificando bot e chat…";
        refresh();
        NETWORK.execute(() -> {
            TelegramClient.BotCheck response;
            try {
                response = TelegramClient.verifyBot(config);
            } catch (Exception ignored) {
                response = new TelegramClient.BotCheck(null, "Verificação indisponível. Confira a conexão.");
            }
            TelegramClient.BotCheck result = response;
            runOnUiThread(() -> {
                if (isDestroyed() || request != botCheckId) return;
                botName = result.name() == null ? "" : result.name();
                botVerification = result.error() == null ? "Bot e chat confirmados pelo Telegram." : result.error();
                refresh();
            });
        });
    }

    private void configureRemoteRecovery() {
        if (remoteRecovery.enabled()) {
            remoteRecovery.setEnabled(false);
            PinCameraService.refreshRemote();
            record("Comando remoto do Telegram desativado.");
            return;
        }
        try {
            if (Long.parseLong(credentials.load().chat()) <= 0) {
                notifyUser("O comando remoto precisa de uma conversa privada com o bot.");
                return;
            }
        } catch (Exception ignored) {
            notifyUser("Configure o bot do Telegram primeiro.");
            return;
        }
        confirm("Autorizar o comando /localizar?",
                "Na sua conversa privada com o bot, /localizar poderá acionar a câmera frontal e enviar a posição. "
                        + "Use /localizar vibrar ou /localizar som para emitir um sinal no aparelho. "
                        + "Deixe a proteção ligada e use um bot dedicado. Você pode desativar o comando aqui.",
                () -> {
                    remoteRecovery.setEnabled(true);
                    if (PinCameraService.isArmed()) PinCameraService.refreshRemote();
                    else startCameraIfReady();
                    record("Comando /localizar autorizado na conversa privada do Telegram.");
                });
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        observeSystemState();
        refresh();
        if (results.length == 0) return;
        switch (request) {
            case LOCATION_PERMISSION -> {
                if (granted(PRECISE)) continuePermissions();
                else offerPermissionSettings("Selecione a opção de localização precisa para concluir a configuração.");
            }
            case BACKGROUND_LOCATION -> {
                if (backgroundAllowed()) continuePermissions();
                else offerPermissionSettings("Em Localização, selecione Permitir o tempo todo.");
            }
            case PIN_CAMERA_PERMISSION -> {
                if (granted(Manifest.permission.CAMERA) && notificationsAllowed()) continuePermissions();
                else offerPermissionSettings("Autorize a câmera e as notificações para usar a foto frontal.");
            }
        }
    }

    private void testProtection() {
        confirm("Enviar foto e localização de teste?",
                "Olhe para a câmera frontal. O app tentará enviar a foto e a localização ao chat configurado.",
                () -> {
                    testResults.beginPhoto();
                    testResults.beginLocation();
                    if (!PinCameraService.isArmed()) {
                        finishTest(TestResults.Part.PHOTO, false, "Câmera inativa. Abra Painel → Configurar permissões.");
                    } else if (!PinCameraService.requestTest()) {
                        finishTest(TestResults.Part.PHOTO, false, "Câmera ocupada. Tente novamente.");
                    }
                    requestLocation();
                });
    }

    private void requestLocation() {
        if (!granted(PRECISE) || !backgroundAllowed()) {
            finishTest(TestResults.Part.LOCATION, false, "Localização pendente. Abra Painel → Configurar permissões.");
            return;
        }
        if (!locations.isLocationEnabled()) {
            finishTest(TestResults.Part.LOCATION, false, "A localização do aparelho está desativada.");
            return;
        }
        int requestId = ++locationRequestId;
        locationRequest = NETWORK.submit(() -> {
            try {
                Location position = LocationSearch.find(locations);
                runOnUiThread(() -> onLocation(requestId, position));
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException ignored) {
                runOnUiThread(() -> onLocation(requestId, null));
            }
        });
    }

    private void onLocation(int requestId, Location position) {
        if (locationRequest == null || requestId != locationRequestId) return;
        locationRequest = null;
        if (position == null || !granted(PRECISE)) {
            finishTest(TestResults.Part.LOCATION, false, "O Samsung não forneceu uma localização recente.");
            return;
        }
        sendTest(TestResults.Part.LOCATION, null, position);
    }

    private void cancelLocation() {
        if (locationRequest != null) {
            locationRequest.cancel(true);
            locationRequest = null;
            finishTest(TestResults.Part.LOCATION, false, "Busca interrompida. Tente novamente com o app aberto.");
        }
    }

    private void sendTest(TestResults.Part part, String message, Location position) {
        TelegramConfig config;
        try {
            config = credentials.load();
        } catch (Exception ignored) {
            finishTest(part, false, "Credenciais do Telegram indisponíveis. Configure o bot novamente.");
            return;
        }
        sending = true;
        if (position != null) testResults.showLocation(position);
        NETWORK.execute(() -> {
            String failure;
            try {
                if (position == null) {
                    failure = TelegramClient.sendMessage(config, TelegramClient.TEST + message).error();
                } else {
                    TelegramClient.Receipt label = TelegramClient.sendMessage(config,
                            TelegramClient.TEST + "Localização do teste completo");
                    failure = label.error() == null
                            ? TelegramClient.sendLocation(config, position, label.messageId()) : label.error();
                }
            } catch (java.net.SocketTimeoutException ignored) {
                failure = "O Telegram demorou para responder. Confira o chat antes de reenviar.";
            } catch (java.io.IOException ignored) {
                failure = "Falha de conexão com o Telegram. Confira a internet do celular.";
            } catch (Exception ignored) {
                failure = "O app não conseguiu confirmar a resposta do Telegram.";
            }
            String error = failure;
            String detail = error != null ? error : position == null ? "Mensagem enviada ao Telegram."
                    : "Localização enviada · raio de incerteza estimado de " + Math.round(position.getAccuracy()) + " m.";
            runOnUiThread(() -> {
                sending = false;
                finishTest(part, error == null, detail);
            });
        });
    }

    private void finishTest(TestResults.Part part, boolean success, String detail) {
        testResults.finish(part, success, detail);
        events.add((part == TestResults.Part.MESSAGE ? "Teste de mensagem" : "Teste completo") + " · " + detail);
    }

    private void openTestMap() {
        Location position = testResults.locationPreview();
        if (position == null) return;
        String coordinates = position.getLatitude() + "," + position.getLongitude();
        Uri map = Uri.parse("geo:" + coordinates + "?q=" + Uri.encode(coordinates));
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, map));
        } catch (ActivityNotFoundException ignored) {
            Uri webMap = Uri.parse("https://www.google.com/maps/search/").buildUpon()
                    .appendQueryParameter("api", "1").appendQueryParameter("query", coordinates).build();
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, webMap));
            } catch (ActivityNotFoundException noBrowser) {
                notifyUser("Nenhum app de mapas ou navegador disponível.");
            }
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PIN_ADMIN && result == RESULT_OK && PinFailureReceiver.administratorActive(this)) {
            PinFailureReceiver.setEnabled(this, true);
            events.add("Proteção automática ligada.");
            continuePermissions();
        }
    }

    private void record(String message) {
        events.add(message);
        refresh();
        notifyUser(message);
    }

    private void notifyUser(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
