package com.buddyapps.diario;

import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

/**
 * Pure-Java OAuth 2.0 + PKCE (S256) flow for Google Drive REST API v3 (scope: drive.file)
 * using a temporary localhost loopback callback server (127.0.0.1).
 */
public final class GoogleOAuthHelper {

    public static final String SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file";
    private static final String AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token";

    public static final class AuthSession {
        public final ServerSocket serverSocket;
        public final String redirectUri;
        public final String codeVerifier;
        public final String state;
        public final String authUrl;

        public AuthSession(ServerSocket serverSocket, String redirectUri,
                           String codeVerifier, String state, String authUrl) {
            this.serverSocket = serverSocket;
            this.redirectUri = redirectUri;
            this.codeVerifier = codeVerifier;
            this.state = state;
            this.authUrl = authUrl;
        }

        public void closeQuietly() {
            try {
                serverSocket.close();
            } catch (Exception ignored) {}
        }
    }

    private GoogleOAuthHelper() {}

    public static AuthSession startLoopbackSession(String clientId) throws Exception {
        if (clientId == null || clientId.trim().isEmpty()) {
            throw new IOException("Introduce tu OAuth 2.0 Client ID (Google Cloud) para iniciar sesión.");
        }
        ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        ss.setSoTimeout(180_000); // 3 minutes
        int port = ss.getLocalPort();
        String redirectUri = "http://127.0.0.1:" + port + "/callback";

        String verifier = randomBase64Url(48);
        String challenge = sha256Base64Url(verifier);
        String state = randomBase64Url(16);

        String authUrl = AUTH_ENDPOINT
                + "?client_id=" + enc(clientId.trim())
                + "&redirect_uri=" + enc(redirectUri)
                + "&response_type=code"
                + "&scope=" + enc(SCOPE_DRIVE_FILE)
                + "&code_challenge=" + enc(challenge)
                + "&code_challenge_method=S256"
                + "&state=" + enc(state)
                + "&access_type=offline"
                + "&prompt=consent";

        return new AuthSession(ss, redirectUri, verifier, state, authUrl);
    }

    public static String awaitAuthorizationCode(AuthSession session) throws Exception {
        try (Socket client = session.serverSocket.accept()) {
            client.setSoTimeout(10_000);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
            String requestLine = reader.readLine();
            String code = null;
            String returnedState = null;
            String error = null;

            if (requestLine != null && requestLine.contains("?")) {
                String[] parts = requestLine.split(" ");
                if (parts.length >= 2) {
                    String target = parts[1];
                    int qIdx = target.indexOf('?');
                    if (qIdx >= 0) {
                        String query = target.substring(qIdx + 1);
                        for (String pair : query.split("&")) {
                            int eq = pair.indexOf('=');
                            if (eq > 0) {
                                String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                                String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                                if ("code".equals(k)) code = v;
                                else if ("state".equals(k)) returnedState = v;
                                else if ("error".equals(k)) error = v;
                            }
                        }
                    }
                }
            }

            boolean ok = code != null && !code.isEmpty() && session.state.equals(returnedState);
            String html = ok
                    ? "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                    + "<body style='font-family:sans-serif;text-align:center;padding:40px;background:#F4F7FA;color:#1565C0;'>"
                    + "<h2 style='color:#2E7D32;'>¡Conectado a Google Drive!</h2>"
                    + "<p>Ya puedes volver a <b>Diario Markdown</b>.</p></body></html>"
                    : "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                    + "<body style='font-family:sans-serif;text-align:center;padding:40px;background:#F4F7FA;color:#C62828;'>"
                    + "<h2>No se pudo completar el acceso</h2>"
                    + "<p>Vuelve a Diario Markdown e inténtalo de nuevo.</p></body></html>";

            byte[] htmlBytes = html.getBytes(StandardCharsets.UTF_8);
            String resp = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: text/html; charset=utf-8\r\n"
                    + "Content-Length: " + htmlBytes.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = client.getOutputStream();
            out.write(resp.getBytes(StandardCharsets.ISO_8859_1));
            out.write(htmlBytes);
            out.flush();

            if (error != null) {
                throw new IOException("Google devolvió error: " + error);
            }
            if (!ok) {
                throw new IOException("No se recibió un código de autorización válido.");
            }
            return code;
        } finally {
            session.closeQuietly();
        }
    }

    public static void exchangeCodeForTokens(SettingsRepository settings,
                                             String clientId, String clientSecret,
                                             AuthSession session, String code) throws Exception {
        StringBuilder form = new StringBuilder();
        form.append("code=").append(enc(code));
        form.append("&client_id=").append(enc(clientId.trim()));
        if (clientSecret != null && !clientSecret.trim().isEmpty()) {
            form.append("&client_secret=").append(enc(clientSecret.trim()));
        }
        form.append("&redirect_uri=").append(enc(session.redirectUri));
        form.append("&grant_type=authorization_code");
        form.append("&code_verifier=").append(enc(session.codeVerifier));

        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        SimpleHttpClient.Response resp = SimpleHttpClient.request(
                "POST", TOKEN_ENDPOINT, headers, form.toString().getBytes(StandardCharsets.UTF_8));
        if (resp.code < 200 || resp.code >= 300) {
            throw new IOException("Error al obtener token (" + resp.code + "): " + resp.bodyString());
        }

        JSONObject json = new JSONObject(resp.bodyString());
        String accessToken = json.getString("access_token");
        String refreshToken = json.optString("refresh_token", "");
        long expiresIn = json.optLong("expires_in", 3600L);
        long expiryMs = System.currentTimeMillis() + (expiresIn * 1000L);

        settings.saveDriveSession(accessToken, refreshToken, expiryMs, "", "");
        // Fetch Google account profile
        try {
            GoogleDriveStorage drive = new GoogleDriveStorage(settings);
            String[] info = drive.fetchAccountInfo();
            settings.saveDriveSession(accessToken, refreshToken, expiryMs, info[0], info[1]);
        } catch (Exception ignored) {}
    }

    public static String refreshAccessToken(SettingsRepository settings) throws Exception {
        String clientId = settings.getDriveClientId();
        String clientSecret = settings.getDriveClientSecret();
        String refreshToken = settings.getDriveRefreshToken();
        if (clientId.isEmpty() || refreshToken.isEmpty()) {
            throw new IOException("No se puede renovar la sesión de Google Drive.");
        }

        StringBuilder form = new StringBuilder();
        form.append("client_id=").append(enc(clientId));
        if (!clientSecret.isEmpty()) {
            form.append("&client_secret=").append(enc(clientSecret));
        }
        form.append("&refresh_token=").append(enc(refreshToken));
        form.append("&grant_type=refresh_token");

        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        SimpleHttpClient.Response resp = SimpleHttpClient.request(
                "POST", TOKEN_ENDPOINT, headers, form.toString().getBytes(StandardCharsets.UTF_8));
        if (resp.code < 200 || resp.code >= 300) {
            throw new IOException("Error renovando token (" + resp.code + "). Inicia sesión de nuevo.");
        }

        JSONObject json = new JSONObject(resp.bodyString());
        String newAccess = json.getString("access_token");
        long expiresIn = json.optLong("expires_in", 3600L);
        long expiryMs = System.currentTimeMillis() + (expiresIn * 1000L);
        settings.updateDriveAccessToken(newAccess, expiryMs);
        return newAccess;
    }

    private static String randomBase64Url(int numBytes) {
        byte[] b = new byte[numBytes];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    private static String sha256Base64Url(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(input.getBytes(StandardCharsets.US_ASCII));
        return Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }
}
