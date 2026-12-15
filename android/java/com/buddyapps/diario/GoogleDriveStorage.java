package com.buddyapps.diario;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Google Drive REST API v3 storage backend (scope: https://www.googleapis.com/auth/drive.file).
 * Supports folder hierarchy /[CarpetaBase]/[YYYY]/[mes_3_letras]/[DD].md,
 * automatic folder creation on save, and OAuth 2.0 token refresh.
 */
public class GoogleDriveStorage implements DiaryStorage {

    private static final String DRIVE_API = "https://www.googleapis.com/drive/v3";
    private static final String DRIVE_UPLOAD_API = "https://www.googleapis.com/upload/drive/v3";
    private static final String FOLDER_MIME = "application/vnd.google-apps.folder";
    private static final Pattern DAY_MD_PATTERN =
            Pattern.compile("^(\\d{2})\\.md$", Pattern.CASE_INSENSITIVE);

    public static final String ACCOUNT_TYPE_GOOGLE = "com.google";
    public static final String OAUTH_TOKEN_TYPE_DRIVE =
            "oauth2:" + GoogleOAuthHelper.SCOPE_DRIVE_FILE;

    private final SettingsRepository settings;

    public GoogleDriveStorage(SettingsRepository settings) {
        this.settings = settings;
    }

    private String getValidAccessToken(boolean forceRefresh) throws Exception {
        String token = settings.getDriveAccessToken();
        long expiry = settings.getDriveTokenExpiry();
        boolean expired = expiry > 0 && System.currentTimeMillis() >= (expiry - 60_000L);
        String mode = settings.getDriveAuthMode();

        if (SettingsRepository.DRIVE_AUTH_ACCOUNT_MANAGER.equals(mode)) {
            if (forceRefresh || token.isEmpty()) {
                String email = settings.getDriveAccountEmail();
                if (email == null || email.isEmpty()) {
                    throw new IOException("No hay cuenta de Google seleccionada. Selecciónala en Ajustes.");
                }
                AccountManager am = AccountManager.get(settings.getAppContext());
                if (!token.isEmpty()) {
                    am.invalidateAuthToken(ACCOUNT_TYPE_GOOGLE, token);
                }
                Account account = new Account(email, ACCOUNT_TYPE_GOOGLE);
                Bundle res = am.getAuthToken(
                        account, OAUTH_TOKEN_TYPE_DRIVE, null, true, null, null).getResult();
                String fresh = res != null ? res.getString(AccountManager.KEY_AUTHTOKEN) : null;
                if (fresh == null || fresh.isEmpty()) {
                    throw new IOException("No se pudo renovar el acceso de la cuenta " + email
                            + ". Vuelve a seleccionarla en Ajustes.");
                }
                settings.updateDriveAccessToken(fresh, 0L);
                token = fresh;
            }
        } else if ((forceRefresh || token.isEmpty() || expired)
                && !settings.getDriveRefreshToken().isEmpty()) {
            token = GoogleOAuthHelper.refreshAccessToken(settings);
        }

        if (token == null || token.isEmpty()) {
            throw new IOException("No hay sesión iniciada en Google Drive. Conéctate en Ajustes.");
        }
        return token;
    }

    private SimpleHttpClient.Response authedRequest(String method, String url,
                                                    String contentType, byte[] body) throws Exception {
        String token = getValidAccessToken(false);
        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", "Bearer " + token);
        if (contentType != null) headers.put("Content-Type", contentType);

        SimpleHttpClient.Response resp = SimpleHttpClient.request(method, url, headers, body);
        boolean canRefresh = !settings.getDriveRefreshToken().isEmpty()
                || (SettingsRepository.DRIVE_AUTH_ACCOUNT_MANAGER.equals(settings.getDriveAuthMode())
                && !settings.getDriveAccountEmail().isEmpty());
        if (resp.code == 401 && canRefresh) {
            token = getValidAccessToken(true);
            headers.put("Authorization", "Bearer " + token);
            resp = SimpleHttpClient.request(method, url, headers, body);
        }
        return resp;
    }

    private static String escapeQuery(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    private String findChild(String parentId, String name, boolean isFolder) throws Exception {
        String mimeClause = isFolder
                ? "mimeType='" + FOLDER_MIME + "'"
                : "mimeType!='" + FOLDER_MIME + "'";
        String q = "name='" + escapeQuery(name) + "' and '" + escapeQuery(parentId)
                + "' in parents and trashed=false and " + mimeClause;
        String url = DRIVE_API + "/files?q=" + URLEncoder.encode(q, "UTF-8")
                + "&fields=files(id,name)&spaces=drive&pageSize=10";

        SimpleHttpClient.Response resp = authedRequest("GET", url, null, null);
        checkOk(resp, "buscar " + name);
        JSONObject json = new JSONObject(resp.bodyString());
        JSONArray files = json.optJSONArray("files");
        if (files != null && files.length() > 0) {
            return files.getJSONObject(0).getString("id");
        }
        return null;
    }

    private String ensureFolder(String parentId, String name) throws Exception {
        String existing = findChild(parentId, name, true);
        if (existing != null) return existing;

        JSONObject meta = new JSONObject();
        meta.put("name", name);
        meta.put("mimeType", FOLDER_MIME);
        JSONArray parents = new JSONArray();
        parents.put(parentId);
        meta.put("parents", parents);

        SimpleHttpClient.Response resp = authedRequest(
                "POST",
                DRIVE_API + "/files?fields=id",
                "application/json; charset=utf-8",
                meta.toString().getBytes(StandardCharsets.UTF_8));
        checkOk(resp, "crear carpeta " + name);
        return new JSONObject(resp.bodyString()).getString("id");
    }

    private List<String> monthFolderSegments(int year, int month1Based) {
        List<String> segs = new ArrayList<>(DatePathHelper.baseFolderSegments(settings.getBaseFolder()));
        segs.add(DatePathHelper.yearFolder(year));
        segs.add(DatePathHelper.monthAbbr(month1Based));
        return segs;
    }

    private String findMonthFolderId(int year, int month1Based) throws Exception {
        String parentId = "root";
        for (String seg : monthFolderSegments(year, month1Based)) {
            parentId = findChild(parentId, seg, true);
            if (parentId == null) return null;
        }
        return parentId;
    }

    private String ensureMonthFolderId(int year, int month1Based) throws Exception {
        String parentId = "root";
        for (String seg : monthFolderSegments(year, month1Based)) {
            parentId = ensureFolder(parentId, seg);
        }
        return parentId;
    }

    @Override
    public Set<Integer> listDaysWithEntries(int year, int month1Based) throws Exception {
        Set<Integer> days = new HashSet<>();
        String monthFolderId = findMonthFolderId(year, month1Based);
        if (monthFolderId == null) return days;

        String q = "'" + escapeQuery(monthFolderId)
                + "' in parents and trashed=false and mimeType!='" + FOLDER_MIME + "'";
        String url = DRIVE_API + "/files?q=" + URLEncoder.encode(q, "UTF-8")
                + "&fields=files(id,name)&spaces=drive&pageSize=100";

        SimpleHttpClient.Response resp = authedRequest("GET", url, null, null);
        checkOk(resp, "listar mes");

        JSONObject json = new JSONObject(resp.bodyString());
        JSONArray files = json.optJSONArray("files");
        if (files != null) {
            for (int i = 0; i < files.length(); i++) {
                String name = files.getJSONObject(i).optString("name", "");
                Matcher m = DAY_MD_PATTERN.matcher(name);
                if (m.matches()) {
                    int day = Integer.parseInt(m.group(1));
                    if (day >= 1 && day <= 31) days.add(day);
                }
            }
        }
        return days;
    }

    @Override
    public String loadEntry(int year, int month1Based, int day) throws Exception {
        String monthFolderId = findMonthFolderId(year, month1Based);
        if (monthFolderId == null) return "";

        String fileName = DatePathHelper.dayFileName(day);
        String fileId = findChild(monthFolderId, fileName, false);
        if (fileId == null) return "";

        String url = DRIVE_API + "/files/" + URLEncoder.encode(fileId, "UTF-8") + "?alt=media";
        SimpleHttpClient.Response resp = authedRequest("GET", url, null, null);
        if (resp.code == 404) return "";
        checkOk(resp, "descargar " + fileName);
        return resp.bodyString();
    }

    @Override
    public void saveEntry(int year, int month1Based, int day, String content) throws Exception {
        String monthFolderId = ensureMonthFolderId(year, month1Based);
        String fileName = DatePathHelper.dayFileName(day);
        String existingFileId = findChild(monthFolderId, fileName, false);
        byte[] contentBytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);

        if (existingFileId != null) {
            String url = DRIVE_UPLOAD_API + "/files/" + URLEncoder.encode(existingFileId, "UTF-8")
                    + "?uploadType=media";
            SimpleHttpClient.Response resp = authedRequest(
                    "PATCH", url, "text/markdown; charset=utf-8", contentBytes);
            checkOk(resp, "actualizar " + fileName);
        } else {
            String boundary = "diario_md_boundary_" + System.currentTimeMillis();
            JSONObject meta = new JSONObject();
            meta.put("name", fileName);
            meta.put("mimeType", "text/markdown");
            JSONArray parents = new JSONArray();
            parents.put(monthFolderId);
            meta.put("parents", parents);

            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            body.write("Content-Type: application/json; charset=UTF-8\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            body.write(meta.toString().getBytes(StandardCharsets.UTF_8));
            body.write(("\r\n--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            body.write("Content-Type: text/markdown; charset=UTF-8\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            body.write(contentBytes);
            body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            String url = DRIVE_UPLOAD_API + "/files?uploadType=multipart&fields=id";
            SimpleHttpClient.Response resp = authedRequest(
                    "POST", url, "multipart/related; boundary=" + boundary, body.toByteArray());
            checkOk(resp, "crear " + fileName);
        }
    }

    public String[] fetchAccountInfo() throws Exception {
        String url = DRIVE_API + "/about?fields=user(displayName,emailAddress)";
        SimpleHttpClient.Response resp = authedRequest("GET", url, null, null);
        checkOk(resp, "obtener cuenta");
        JSONObject root = new JSONObject(resp.bodyString());
        JSONObject user = root.optJSONObject("user");
        if (user == null) return new String[]{"", ""};
        return new String[]{
                user.optString("emailAddress", ""),
                user.optString("displayName", "")
        };
    }

    @Override
    public String testConnection() throws Exception {
        String[] info = fetchAccountInfo();
        String email = info[0];
        String name = info[1];
        if (!email.isEmpty()) {
            return "Conectado a Google Drive: " + (name.isEmpty() ? email : name + " (" + email + ")");
        }
        return "Conexión con Google Drive API v3 correcta.";
    }

    private void checkOk(SimpleHttpClient.Response resp, String action) throws IOException {
        if (resp.code >= 200 && resp.code < 300) return;
        if (resp.code == 401) {
            throw new IOException("Token de Google Drive expirado o inválido (401). Vuelve a iniciar sesión.");
        }
        if (resp.code == 403) {
            throw new IOException("Permiso denegado en Google Drive (403) al " + action + ".");
        }
        String detail = resp.bodyString();
        if (detail.length() > 160) detail = detail.substring(0, 160);
        throw new IOException("Error Google Drive (" + resp.code + ") al " + action + ": " + detail);
    }
}
