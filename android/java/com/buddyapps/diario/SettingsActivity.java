package com.buddyapps.diario;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.OperationCanceledException;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SettingsActivity extends Activity {

    private static final int REQ_PICK_GOOGLE_ACCOUNT = 2001;
    private static final int REQ_GOOGLE_CONSENT = 2002;

    private SettingsRepository settings;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private RadioGroup rgProvider;
    private RadioButton rbWebDav;
    private RadioButton rbGoogleDrive;

    private LinearLayout panelWebDav;
    private EditText etWebDavUrl;
    private EditText etWebDavUser;
    private EditText etWebDavPass;
    private EditText etWebDavRoot;
    private Button btnTestWebDav;
    private ProgressBar pbWebDavTest;
    private TextView tvWebDavStatus;

    private LinearLayout panelGoogleDrive;
    private TextView tvDriveAccountStatus;
    private Button btnDrivePickAccount;
    private Button btnDriveSignOut;
    private EditText etDriveRoot;
    private Button btnTestDrive;
    private ProgressBar pbDriveTest;
    private TextView tvDriveStatus;

    private TextView tvToggleAdvancedDrive;
    private LinearLayout panelDriveAdvanced;
    private TextView tvAppSha1Info;
    private EditText etDriveClientId;
    private EditText etDriveClientSecret;
    private Button btnDriveSignIn;
    private EditText etDriveManualToken;
    private Button btnDriveApplyToken;

    private Account pendingConsentAccount;
    private volatile GoogleOAuthHelper.AuthSession activeAuthSession;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        settings = new SettingsRepository(this);
        applySystemInsets();
        bindViews();
        loadValues();
        setupListeners();
    }

    private void applySystemInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            View root = findViewById(R.id.settingsRoot);
            View topBar = findViewById(R.id.settingsTopBar);
            final int origTop = topBar.getPaddingTop();
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                topBar.setPadding(topBar.getPaddingLeft(), origTop + bars.top,
                        topBar.getPaddingRight(), topBar.getPaddingBottom());
                v.setPadding(bars.left, 0, bars.right, Math.max(bars.bottom, ime.bottom));
                return WindowInsets.CONSUMED;
            });
        }
    }

    private void bindViews() {
        rgProvider = findViewById(R.id.rgProvider);
        rbWebDav = findViewById(R.id.rbWebDav);
        rbGoogleDrive = findViewById(R.id.rbGoogleDrive);

        panelWebDav = findViewById(R.id.panelWebDav);
        etWebDavUrl = findViewById(R.id.etWebDavUrl);
        etWebDavUser = findViewById(R.id.etWebDavUser);
        etWebDavPass = findViewById(R.id.etWebDavPass);
        etWebDavRoot = findViewById(R.id.etWebDavRoot);
        btnTestWebDav = findViewById(R.id.btnTestWebDav);
        pbWebDavTest = findViewById(R.id.pbWebDavTest);
        tvWebDavStatus = findViewById(R.id.tvWebDavStatus);

        panelGoogleDrive = findViewById(R.id.panelGoogleDrive);
        tvDriveAccountStatus = findViewById(R.id.tvDriveAccountStatus);
        btnDrivePickAccount = findViewById(R.id.btnDrivePickAccount);
        btnDriveSignOut = findViewById(R.id.btnDriveSignOut);
        etDriveRoot = findViewById(R.id.etDriveRoot);
        btnTestDrive = findViewById(R.id.btnTestDrive);
        pbDriveTest = findViewById(R.id.pbDriveTest);
        tvDriveStatus = findViewById(R.id.tvDriveStatus);

        tvToggleAdvancedDrive = findViewById(R.id.tvToggleAdvancedDrive);
        panelDriveAdvanced = findViewById(R.id.panelDriveAdvanced);
        tvAppSha1Info = findViewById(R.id.tvAppSha1Info);
        etDriveClientId = findViewById(R.id.etDriveClientId);
        etDriveClientSecret = findViewById(R.id.etDriveClientSecret);
        btnDriveSignIn = findViewById(R.id.btnDriveSignIn);
        etDriveManualToken = findViewById(R.id.etDriveManualToken);
        btnDriveApplyToken = findViewById(R.id.btnDriveApplyToken);
    }

    private void loadValues() {
        String provider = settings.getProvider();
        if (SettingsRepository.PROVIDER_GDRIVE.equals(provider)) {
            rbGoogleDrive.setChecked(true);
        } else {
            rbWebDav.setChecked(true);
        }
        updateProviderPanels();

        String baseFolder = settings.getBaseFolder();
        etWebDavUrl.setText(settings.getWebDavUrl());
        etWebDavUser.setText(settings.getWebDavUser());
        etWebDavPass.setText(settings.getWebDavPass());
        etWebDavRoot.setText(baseFolder);

        etDriveRoot.setText(baseFolder);
        etDriveClientId.setText(settings.getDriveClientId());
        etDriveClientSecret.setText(settings.getDriveClientSecret());
        tvAppSha1Info.setText("Paquete: " + getPackageName() + "\nSHA-1: " + getSigningSha1());
        updateDriveAccountUi();
    }

    private void setupListeners() {
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnSettingsCancel).setOnClickListener(v -> finish());
        findViewById(R.id.btnSettingsSave).setOnClickListener(v -> saveAndClose());

        rgProvider.setOnCheckedChangeListener((group, checkedId) -> updateProviderPanels());

        btnTestWebDav.setOnClickListener(v -> testWebDavConnection());

        btnDrivePickAccount.setOnClickListener(v -> launchGoogleAccountPicker());
        btnDriveSignOut.setOnClickListener(v -> {
            String oldToken = settings.getDriveAccessToken();
            if (!oldToken.isEmpty()
                    && SettingsRepository.DRIVE_AUTH_ACCOUNT_MANAGER.equals(settings.getDriveAuthMode())) {
                try {
                    AccountManager.get(this).invalidateAuthToken(
                            GoogleDriveStorage.ACCOUNT_TYPE_GOOGLE, oldToken);
                } catch (Exception ignored) {}
            }
            settings.clearDriveSession();
            etDriveManualToken.setText("");
            updateDriveAccountUi();
            setDriveStatus("Sesión cerrada correctamente.", false);
        });
        btnTestDrive.setOnClickListener(v -> testDriveConnection());

        tvToggleAdvancedDrive.setOnClickListener(v -> toggleAdvancedDrivePanel());
        btnDriveSignIn.setOnClickListener(v -> startGoogleOAuthSignIn());
        btnDriveApplyToken.setOnClickListener(v -> applyManualDriveToken());
    }

    private void toggleAdvancedDrivePanel() {
        boolean show = panelDriveAdvanced.getVisibility() != View.VISIBLE;
        setAdvancedDriveVisible(show);
    }

    private void setAdvancedDriveVisible(boolean show) {
        panelDriveAdvanced.setVisibility(show ? View.VISIBLE : View.GONE);
        tvToggleAdvancedDrive.setText(show
                ? "▾ Opciones avanzadas (OAuth Client ID / Token)"
                : "▸ Opciones avanzadas (OAuth Client ID / Token)");
    }

    private void updateProviderPanels() {
        boolean isDrive = rbGoogleDrive.isChecked();
        panelWebDav.setVisibility(isDrive ? View.GONE : View.VISIBLE);
        panelGoogleDrive.setVisibility(isDrive ? View.VISIBLE : View.GONE);
    }

    private void updateDriveAccountUi() {
        if (settings.isDriveConnected()) {
            String email = settings.getDriveAccountEmail();
            String name = settings.getDriveAccountName();
            String label;
            if (!name.isEmpty() && !email.isEmpty()) {
                label = "Conectado: " + name + " (" + email + ")";
            } else if (!email.isEmpty()) {
                label = "Conectado: " + email;
            } else {
                label = "Conectado (token activo)";
            }
            tvDriveAccountStatus.setText(label);
            tvDriveAccountStatus.setTextColor(Color.parseColor("#2E7D32"));
            btnDrivePickAccount.setText("Cambiar cuenta de Google");
            btnDriveSignOut.setVisibility(View.VISIBLE);
        } else {
            tvDriveAccountStatus.setText("No conectado");
            tvDriveAccountStatus.setTextColor(Color.parseColor("#546E7A"));
            btnDrivePickAccount.setText("Seleccionar cuenta de Google");
            btnDriveSignOut.setVisibility(View.GONE);
        }
    }

    /**
     * Opens Android's native account chooser menu listing Google accounts on this device.
     */
    private void launchGoogleAccountPicker() {
        try {
            Account preselected = null;
            String currentEmail = settings.getDriveAccountEmail();
            if (!currentEmail.isEmpty()) {
                preselected = new Account(currentEmail, GoogleDriveStorage.ACCOUNT_TYPE_GOOGLE);
            }
            Intent picker = AccountManager.newChooseAccountIntent(
                    preselected,
                    null,
                    new String[]{GoogleDriveStorage.ACCOUNT_TYPE_GOOGLE},
                    "Selecciona tu cuenta de Google para Diario Markdown",
                    null,
                    null,
                    null);
            startActivityForResult(picker, REQ_PICK_GOOGLE_ACCOUNT);
        } catch (Exception e) {
            setDriveStatus("No se pudo abrir el selector de cuentas: " + e.getMessage(), true);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_GOOGLE_ACCOUNT) {
            if (resultCode == RESULT_OK && data != null) {
                String accountName = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
                String accountType = data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE);
                if (accountName != null && !accountName.isEmpty()) {
                    if (accountType == null || accountType.isEmpty()) {
                        accountType = GoogleDriveStorage.ACCOUNT_TYPE_GOOGLE;
                    }
                    requestDriveTokenForDeviceAccount(new Account(accountName, accountType));
                }
            }
        } else if (requestCode == REQ_GOOGLE_CONSENT) {
            if (resultCode == RESULT_OK && pendingConsentAccount != null) {
                Account acct = pendingConsentAccount;
                pendingConsentAccount = null;
                requestDriveTokenForDeviceAccount(acct);
            } else {
                pendingConsentAccount = null;
                btnDrivePickAccount.setEnabled(true);
                pbDriveTest.setVisibility(View.GONE);
                setDriveStatus("Permiso cancelado por el usuario.", true);
            }
        }
    }

    private void requestDriveTokenForDeviceAccount(Account account) {
        btnDrivePickAccount.setEnabled(false);
        pbDriveTest.setVisibility(View.VISIBLE);
        setDriveStatus("Conectando con " + account.name + "...", false);

        AccountManager am = AccountManager.get(this);
        am.getAuthToken(
                account,
                GoogleDriveStorage.OAUTH_TOKEN_TYPE_DRIVE,
                null,
                this,
                future -> {
                    try {
                        Bundle result = future.getResult();
                        Intent consentIntent = result.getParcelable(AccountManager.KEY_INTENT);
                        if (consentIntent != null) {
                            pendingConsentAccount = account;
                            startActivityForResult(consentIntent, REQ_GOOGLE_CONSENT);
                            return;
                        }
                        String token = result.getString(AccountManager.KEY_AUTHTOKEN);
                        if (token == null || token.isEmpty()) {
                            throw new Exception("Google no devolvió un token de acceso.");
                        }
                        verifyAndStoreDeviceAccountToken(account.name, token);
                    } catch (OperationCanceledException e) {
                        btnDrivePickAccount.setEnabled(true);
                        pbDriveTest.setVisibility(View.GONE);
                        setDriveStatus("Autorización cancelada.", true);
                    } catch (Exception e) {
                        btnDrivePickAccount.setEnabled(true);
                        pbDriveTest.setVisibility(View.GONE);
                        String raw = e.getMessage() != null ? e.getMessage() : e.toString();
                        String msg = "Google Play Services rechazó el acceso directo (" + raw + "). "
                                + "Para una app compilada localmente, registra el paquete y SHA-1 en Google Cloud Console "
                                + "o usa 'Opciones avanzadas' (OAuth Client ID / Token).";
                        setDriveStatus(msg, true);
                        setAdvancedDriveVisible(true);
                    }
                },
                mainHandler
        );
    }

    private void verifyAndStoreDeviceAccountToken(String email, String token) {
        executor.execute(() -> {
            try {
                settings.setDriveAuthMode(SettingsRepository.DRIVE_AUTH_ACCOUNT_MANAGER);
                settings.saveDriveSession(token, "", 0L, email, "");
                GoogleDriveStorage drive = new GoogleDriveStorage(settings);
                String[] info = drive.fetchAccountInfo();
                String resolvedEmail = !info[0].isEmpty() ? info[0] : email;
                String resolvedName = info[1];
                settings.saveDriveSession(token, "", 0L, resolvedEmail, resolvedName);
                mainHandler.post(() -> {
                    btnDrivePickAccount.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    updateDriveAccountUi();
                    setDriveStatus("Cuenta conectada correctamente con Google Drive.", false);
                });
            } catch (Exception e) {
                String err = e.getMessage() != null ? e.getMessage() : e.toString();
                mainHandler.post(() -> {
                    btnDrivePickAccount.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    updateDriveAccountUi();
                    setDriveStatus("Error verificando acceso a Drive: " + err, true);
                });
            }
        });
    }

    private void testWebDavConnection() {
        String url = etWebDavUrl.getText().toString().trim();
        String user = etWebDavUser.getText().toString().trim();
        String pass = etWebDavPass.getText().toString();
        String root = DatePathHelper.normalizeBaseFolder(etWebDavRoot.getText().toString());

        if (url.isEmpty()) {
            tvWebDavStatus.setText("Introduce la URL del servidor WebDAV.");
            tvWebDavStatus.setTextColor(Color.parseColor("#C62828"));
            return;
        }

        btnTestWebDav.setEnabled(false);
        pbWebDavTest.setVisibility(View.VISIBLE);
        tvWebDavStatus.setText("Probando conexión...");
        tvWebDavStatus.setTextColor(Color.parseColor("#1565C0"));

        executor.execute(() -> {
            try {
                WebDavStorage storage = new WebDavStorage(url, user, pass, root);
                String msg = storage.testConnection();
                mainHandler.post(() -> {
                    btnTestWebDav.setEnabled(true);
                    pbWebDavTest.setVisibility(View.GONE);
                    tvWebDavStatus.setText(msg);
                    tvWebDavStatus.setTextColor(Color.parseColor("#2E7D32"));
                });
            } catch (Exception e) {
                String err = e.getMessage() != null ? e.getMessage() : e.toString();
                mainHandler.post(() -> {
                    btnTestWebDav.setEnabled(true);
                    pbWebDavTest.setVisibility(View.GONE);
                    tvWebDavStatus.setText("Error: " + err);
                    tvWebDavStatus.setTextColor(Color.parseColor("#C62828"));
                });
            }
        });
    }

    private void startGoogleOAuthSignIn() {
        String clientId = etDriveClientId.getText().toString().trim();
        String clientSecret = etDriveClientSecret.getText().toString().trim();
        if (clientId.isEmpty()) {
            setDriveStatus("Introduce tu OAuth 2.0 Client ID de Google Cloud.", true);
            return;
        }
        settings.setDriveClientId(clientId);
        settings.setDriveClientSecret(clientSecret);

        if (activeAuthSession != null) {
            activeAuthSession.closeQuietly();
            activeAuthSession = null;
        }

        btnDriveSignIn.setEnabled(false);
        pbDriveTest.setVisibility(View.VISIBLE);
        setDriveStatus("Abriendo navegador para iniciar sesión en Google...", false);

        executor.execute(() -> {
            try {
                GoogleOAuthHelper.AuthSession session = GoogleOAuthHelper.startLoopbackSession(clientId);
                activeAuthSession = session;
                mainHandler.post(() -> {
                    try {
                        Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(session.authUrl));
                        startActivity(browser);
                    } catch (Exception ex) {
                        session.closeQuietly();
                        btnDriveSignIn.setEnabled(true);
                        pbDriveTest.setVisibility(View.GONE);
                        setDriveStatus("No se pudo abrir el navegador: " + ex.getMessage(), true);
                    }
                });

                String code = GoogleOAuthHelper.awaitAuthorizationCode(session);
                settings.setDriveAuthMode(SettingsRepository.DRIVE_AUTH_OAUTH_PKCE);
                GoogleOAuthHelper.exchangeCodeForTokens(settings, clientId, clientSecret, session, code);

                mainHandler.post(() -> {
                    activeAuthSession = null;
                    btnDriveSignIn.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    updateDriveAccountUi();
                    setDriveStatus("Sesión iniciada correctamente en Google Drive.", false);
                });
            } catch (Exception e) {
                String err = e.getMessage() != null ? e.getMessage() : e.toString();
                mainHandler.post(() -> {
                    activeAuthSession = null;
                    btnDriveSignIn.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    setDriveStatus("Error de inicio de sesión: " + err, true);
                });
            }
        });
    }

    private void applyManualDriveToken() {
        String token = etDriveManualToken.getText().toString().trim();
        if (token.isEmpty()) {
            setDriveStatus("Pega un Access Token válido de Google Drive.", true);
            return;
        }
        btnDriveApplyToken.setEnabled(false);
        pbDriveTest.setVisibility(View.VISIBLE);
        setDriveStatus("Verificando token con Google Drive...", false);

        executor.execute(() -> {
            try {
                settings.setDriveAuthMode(SettingsRepository.DRIVE_AUTH_MANUAL_TOKEN);
                settings.saveDriveSession(token, "", 0L, "", "");
                GoogleDriveStorage drive = new GoogleDriveStorage(settings);
                String[] info = drive.fetchAccountInfo();
                settings.saveDriveSession(token, "", 0L, info[0], info[1]);
                mainHandler.post(() -> {
                    btnDriveApplyToken.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    etDriveManualToken.setText("");
                    updateDriveAccountUi();
                    setDriveStatus("Token verificado y cuenta conectada.", false);
                });
            } catch (Exception e) {
                settings.clearDriveSession();
                String err = e.getMessage() != null ? e.getMessage() : e.toString();
                mainHandler.post(() -> {
                    btnDriveApplyToken.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    updateDriveAccountUi();
                    setDriveStatus("Token inválido: " + err, true);
                });
            }
        });
    }

    private void testDriveConnection() {
        btnTestDrive.setEnabled(false);
        pbDriveTest.setVisibility(View.VISIBLE);
        setDriveStatus("Comprobando conexión con Google Drive...", false);

        executor.execute(() -> {
            try {
                GoogleDriveStorage drive = new GoogleDriveStorage(settings);
                String msg = drive.testConnection();
                mainHandler.post(() -> {
                    btnTestDrive.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    updateDriveAccountUi();
                    setDriveStatus(msg, false);
                });
            } catch (Exception e) {
                String err = e.getMessage() != null ? e.getMessage() : e.toString();
                mainHandler.post(() -> {
                    btnTestDrive.setEnabled(true);
                    pbDriveTest.setVisibility(View.GONE);
                    setDriveStatus("Error: " + err, true);
                });
            }
        });
    }

    @SuppressWarnings("deprecation")
    private String getSigningSha1() {
        try {
            PackageInfo pi;
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                pi = getPackageManager().getPackageInfo(
                        getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                sigs = pi.signingInfo != null ? pi.signingInfo.getApkContentsSigners() : null;
            } else {
                pi = getPackageManager().getPackageInfo(
                        getPackageName(), PackageManager.GET_SIGNATURES);
                sigs = pi.signatures;
            }
            if (sigs != null && sigs.length > 0) {
                MessageDigest md = MessageDigest.getInstance("SHA-1");
                byte[] digest = md.digest(sigs[0].toByteArray());
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < digest.length; i++) {
                    if (i > 0) sb.append(':');
                    sb.append(String.format(Locale.US, "%02X", digest[i]));
                }
                return sb.toString();
            }
        } catch (Exception ignored) {}
        return "(no disponible)";
    }

    private void setDriveStatus(String text, boolean isError) {
        tvDriveStatus.setText(text);
        tvDriveStatus.setTextColor(Color.parseColor(isError ? "#C62828" : "#2E7D32"));
    }

    private void saveAndClose() {
        boolean isDrive = rbGoogleDrive.isChecked();
        settings.setProvider(isDrive
                ? SettingsRepository.PROVIDER_GDRIVE
                : SettingsRepository.PROVIDER_WEBDAV);

        settings.setWebDavUrl(etWebDavUrl.getText().toString());
        settings.setWebDavUser(etWebDavUser.getText().toString());
        settings.setWebDavPass(etWebDavPass.getText().toString());

        settings.setDriveClientId(etDriveClientId.getText().toString());
        settings.setDriveClientSecret(etDriveClientSecret.getText().toString());

        String chosenRoot = isDrive
                ? etDriveRoot.getText().toString()
                : etWebDavRoot.getText().toString();
        settings.setBaseFolder(chosenRoot);

        Toast.makeText(this, "Ajustes guardados", Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeAuthSession != null) {
            activeAuthSession.closeQuietly();
            activeAuthSession = null;
        }
        executor.shutdownNow();
    }
}
