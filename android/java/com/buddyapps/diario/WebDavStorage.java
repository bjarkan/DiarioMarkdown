package com.buddyapps.diario;

import android.util.Base64;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WebDAV storage backend using standard HTTP methods (PROPFIND, MKCOL, GET, PUT)
 * with HTTP Basic Authentication.
 */
public class WebDavStorage implements DiaryStorage {

    private static final String PROPFIND_BODY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>";

    private static final Pattern HREF_PATTERN =
            Pattern.compile("<(?:[a-zA-Z0-9_-]+:)?href[^>]*>([^<]+)</(?:[a-zA-Z0-9_-]+:)?href>",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern DAY_MD_PATTERN =
            Pattern.compile("^(\\d{2})\\.md$", Pattern.CASE_INSENSITIVE);

    private final String baseUrl;
    private final String username;
    private final String password;
    private final String baseFolder;

    public WebDavStorage(String baseUrl, String username, String password, String baseFolder) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        this.baseUrl = url;
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
        this.baseFolder = DatePathHelper.normalizeBaseFolder(baseFolder);
    }

    private void ensureConfigured() throws IOException {
        if (baseUrl.isEmpty()) {
            throw new IOException("Configura la URL del servidor WebDAV en Ajustes.");
        }
    }

    private Map<String, String> baseHeaders() {
        Map<String, String> h = new HashMap<>();
        if (!username.isEmpty() || !password.isEmpty()) {
            String raw = username + ":" + password;
            String enc = Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            h.put("Authorization", "Basic " + enc);
        }
        return h;
    }

    private String encodeSegment(String seg) throws IOException {
        return URLEncoder.encode(seg, "UTF-8").replace("+", "%20");
    }

    private String buildUrl(List<String> segments, boolean trailingSlash) throws IOException {
        StringBuilder sb = new StringBuilder(baseUrl);
        for (String seg : segments) {
            sb.append('/').append(encodeSegment(seg));
        }
        if (trailingSlash) sb.append('/');
        return sb.toString();
    }

    private List<String> monthSegments(int year, int month1Based) {
        List<String> segs = new ArrayList<>(DatePathHelper.baseFolderSegments(baseFolder));
        segs.add(DatePathHelper.yearFolder(year));
        segs.add(DatePathHelper.monthAbbr(month1Based));
        return segs;
    }

    @Override
    public Set<Integer> listDaysWithEntries(int year, int month1Based) throws Exception {
        ensureConfigured();
        String url = buildUrl(monthSegments(year, month1Based), true);
        Map<String, String> headers = baseHeaders();
        headers.put("Depth", "1");
        headers.put("Content-Type", "application/xml; charset=utf-8");

        SimpleHttpClient.Response resp = SimpleHttpClient.request(
                "PROPFIND", url, headers, PROPFIND_BODY.getBytes(StandardCharsets.UTF_8));

        Set<Integer> days = new HashSet<>();
        if (resp.code == 404 || resp.code == 409) {
            return days;
        }
        if (resp.code == 401 || resp.code == 403) {
            throw new IOException("Acceso denegado (" + resp.code + "). Revisa usuario y contraseña.");
        }
        if (resp.code != 207 && resp.code != 200) {
            throw new IOException("Error WebDAV PROPFIND (" + resp.code + " " + resp.statusMessage + ")");
        }

        String xml = resp.bodyString();
        Matcher m = HREF_PATTERN.matcher(xml);
        while (m.find()) {
            String href = m.group(1);
            if (href == null) continue;
            href = href.trim();
            if (href.endsWith("/")) continue;
            int slash = href.lastIndexOf('/');
            String fileName = slash >= 0 ? href.substring(slash + 1) : href;
            try {
                fileName = URLDecoder.decode(fileName, "UTF-8");
            } catch (Exception ignored) {}
            Matcher dm = DAY_MD_PATTERN.matcher(fileName);
            if (dm.matches()) {
                int day = Integer.parseInt(dm.group(1));
                if (day >= 1 && day <= 31) {
                    days.add(day);
                }
            }
        }
        return days;
    }

    @Override
    public String loadEntry(int year, int month1Based, int day) throws Exception {
        ensureConfigured();
        List<String> segs = monthSegments(year, month1Based);
        segs.add(DatePathHelper.dayFileName(day));
        String url = buildUrl(segs, false);

        SimpleHttpClient.Response resp = SimpleHttpClient.request("GET", url, baseHeaders(), null);
        if (resp.code == 404) {
            return "";
        }
        if (resp.code == 401 || resp.code == 403) {
            throw new IOException("Acceso denegado (" + resp.code + "). Revisa tus credenciales.");
        }
        if (resp.code >= 200 && resp.code < 300) {
            return resp.bodyString();
        }
        throw new IOException("Error al leer nota (HTTP " + resp.code + " " + resp.statusMessage + ")");
    }

    @Override
    public void saveEntry(int year, int month1Based, int day, String content) throws Exception {
        ensureConfigured();

        // Automatically create missing folders: /[CarpetaBase]/[YYYY]/[mes]/
        List<String> folderChain = monthSegments(year, month1Based);
        List<String> current = new ArrayList<>();
        for (String seg : folderChain) {
            current.add(seg);
            ensureCollection(current);
        }

        List<String> fileSegs = new ArrayList<>(folderChain);
        fileSegs.add(DatePathHelper.dayFileName(day));
        String fileUrl = buildUrl(fileSegs, false);

        Map<String, String> headers = baseHeaders();
        headers.put("Content-Type", "text/markdown; charset=utf-8");
        byte[] bytes = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);

        SimpleHttpClient.Response resp = SimpleHttpClient.request("PUT", fileUrl, headers, bytes);
        if (resp.code == 401 || resp.code == 403) {
            throw new IOException("Sin permisos para guardar (HTTP " + resp.code + ").");
        }
        if (resp.code < 200 || resp.code >= 300) {
            throw new IOException("Error al guardar archivo (HTTP " + resp.code + " " + resp.statusMessage + ")");
        }
    }

    private void ensureCollection(List<String> segments) throws IOException {
        String url = buildUrl(segments, true);
        SimpleHttpClient.Response resp = SimpleHttpClient.request("MKCOL", url, baseHeaders(), null);
        // 201 Created, 405 Method Not Allowed (already exists), 200/204/301 already exists
        if (resp.code == 201 || resp.code == 405 || resp.code == 200 || resp.code == 204 || resp.code == 301) {
            return;
        }
        if (resp.code == 401 || resp.code == 403) {
            throw new IOException("Sin permisos para crear carpetas (HTTP " + resp.code + ").");
        }
        // Some servers return 409/400 if collection already exists; verify with PROPFIND Depth:0
        Map<String, String> checkHeaders = baseHeaders();
        checkHeaders.put("Depth", "0");
        SimpleHttpClient.Response check = SimpleHttpClient.request(
                "PROPFIND", url, checkHeaders, PROPFIND_BODY.getBytes(StandardCharsets.UTF_8));
        if (check.code == 207 || check.code == 200) {
            return;
        }
        throw new IOException("No se pudo crear la carpeta " + url + " (HTTP " + resp.code + ")");
    }

    @Override
    public String testConnection() throws Exception {
        ensureConfigured();
        String url = baseUrl + "/";
        Map<String, String> headers = baseHeaders();
        headers.put("Depth", "0");
        headers.put("Content-Type", "application/xml; charset=utf-8");

        SimpleHttpClient.Response resp = SimpleHttpClient.request(
                "PROPFIND", url, headers, PROPFIND_BODY.getBytes(StandardCharsets.UTF_8));
        if (resp.code == 207 || resp.code == 200 || resp.code == 204) {
            return String.format(Locale.US, "Conexión WebDAV correcta (HTTP %d).", resp.code);
        }
        if (resp.code == 401 || resp.code == 403) {
            throw new IOException("Autenticación rechazada (HTTP " + resp.code + "). Verifica usuario y contraseña.");
        }
        if (resp.code == 404) {
            throw new IOException("URL no encontrada (HTTP 404). Comprueba la ruta WebDAV.");
        }
        // Fallback OPTIONS check
        SimpleHttpClient.Response opt = SimpleHttpClient.request("OPTIONS", url, baseHeaders(), null);
        if (opt.code >= 200 && opt.code < 300) {
            return "Servidor accesible (OPTIONS HTTP " + opt.code + ").";
        }
        throw new IOException("Error de conexión WebDAV (HTTP " + resp.code + " " + resp.statusMessage + ")");
    }
}
