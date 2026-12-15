package com.buddyapps.diario;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Lightweight HTTP/1.1 + TLS client supporting standard and WebDAV methods
 * (GET, PUT, POST, PATCH, DELETE, PROPFIND, MKCOL, OPTIONS) without external libraries.
 */
public final class SimpleHttpClient {

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 25000;
    private static final int MAX_REDIRECTS = 5;

    public static final class Response {
        public final int code;
        public final String statusMessage;
        public final Map<String, String> headers;
        public final byte[] bodyBytes;

        public Response(int code, String statusMessage, Map<String, String> headers, byte[] bodyBytes) {
            this.code = code;
            this.statusMessage = statusMessage;
            this.headers = headers;
            this.bodyBytes = bodyBytes;
        }

        public String bodyString() {
            return bodyBytes == null ? "" : new String(bodyBytes, StandardCharsets.UTF_8);
        }

        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.US));
        }
    }

    private SimpleHttpClient() {}

    public static Response request(String method, String urlString,
                                   Map<String, String> headers, byte[] body) throws IOException {
        String currentUrl = urlString;
        String currentMethod = method;
        byte[] currentBody = body;

        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            Response resp = executeOnce(currentMethod, currentUrl, headers, currentBody);
            if ((resp.code == 301 || resp.code == 302 || resp.code == 303
                    || resp.code == 307 || resp.code == 308) && resp.header("location") != null) {
                String loc = resp.header("location").trim();
                URI base = URI.create(currentUrl);
                URI resolved = base.resolve(loc);
                currentUrl = resolved.toASCIIString();
                if (resp.code == 303) {
                    currentMethod = "GET";
                    currentBody = null;
                }
                continue;
            }
            return resp;
        }
        throw new IOException("Demasiadas redirecciones HTTP");
    }

    private static Response executeOnce(String method, String urlString,
                                        Map<String, String> headers, byte[] body) throws IOException {
        URI uri = URI.create(urlString);
        String scheme = uri.getScheme() == null ? "https" : uri.getScheme().toLowerCase(Locale.US);
        boolean isHttps = "https".equals(scheme);
        if (!isHttps && !"http".equals(scheme)) {
            throw new IOException("Protocolo no soportado: " + scheme);
        }

        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new IOException("URL inválida (falta el servidor): " + urlString);
        }
        int port = uri.getPort();
        if (port == -1) port = isHttps ? 443 : 80;

        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) {
            path = path + "?" + uri.getRawQuery();
        }

        Socket socket = null;
        try {
            Socket plain = new Socket();
            plain.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            plain.setSoTimeout(READ_TIMEOUT_MS);

            if (isHttps) {
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket ssl = (SSLSocket) factory.createSocket(plain, host, port, true);
                ssl.setSoTimeout(READ_TIMEOUT_MS);
                try {
                    SSLParameters params = ssl.getSSLParameters();
                    if (!isIpAddress(host)) {
                        params.setServerNames(Collections.singletonList(new SNIHostName(host)));
                    }
                    ssl.setSSLParameters(params);
                } catch (Exception ignored) {}
                ssl.startHandshake();
                HostnameVerifier hv = HttpsURLConnection.getDefaultHostnameVerifier();
                if (!hv.verify(host, ssl.getSession())) {
                    ssl.close();
                    throw new IOException("Certificado SSL no coincide con " + host);
                }
                socket = ssl;
            } else {
                socket = plain;
            }

            String hostHeader = ((isHttps && port == 443) || (!isHttps && port == 80))
                    ? host : (host + ":" + port);

            StringBuilder req = new StringBuilder();
            req.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(hostHeader).append("\r\n");
            req.append("User-Agent: DiarioMarkdown-Android/1.0\r\n");
            req.append("Accept-Encoding: identity\r\n");
            req.append("Connection: close\r\n");

            boolean hasContentLength = false;
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() == null || e.getValue() == null) continue;
                    if ("content-length".equalsIgnoreCase(e.getKey())) hasContentLength = true;
                    req.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }
            if (!hasContentLength) {
                int len = body == null ? 0 : body.length;
                if (len > 0 || "PUT".equalsIgnoreCase(method) || "POST".equalsIgnoreCase(method)
                        || "PATCH".equalsIgnoreCase(method) || "PROPFIND".equalsIgnoreCase(method)) {
                    req.append("Content-Length: ").append(len).append("\r\n");
                }
            }
            req.append("\r\n");

            OutputStream out = socket.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (body != null && body.length > 0) {
                out.write(body);
            }
            out.flush();

            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            String statusLine = readAsciiLine(in);
            if (statusLine == null) {
                throw new IOException("Respuesta vacía del servidor");
            }
            // Skip 100 Continue if present
            while (statusLine.startsWith("HTTP/1.1 100") || statusLine.startsWith("HTTP/1.0 100")) {
                while (true) {
                    String h = readAsciiLine(in);
                    if (h == null || h.isEmpty()) break;
                }
                statusLine = readAsciiLine(in);
                if (statusLine == null) throw new IOException("Respuesta vacía tras 100 Continue");
            }

            int code = 0;
            String message = "";
            String[] parts = statusLine.split(" ", 3);
            if (parts.length >= 2) {
                try {
                    code = Integer.parseInt(parts[1].trim());
                } catch (NumberFormatException ignored) {}
            }
            if (parts.length >= 3) {
                message = parts[2].trim();
            }

            Map<String, String> respHeaders = new LinkedHashMap<>();
            String line;
            while ((line = readAsciiLine(in)) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    String k = line.substring(0, idx).trim().toLowerCase(Locale.US);
                    String v = line.substring(idx + 1).trim();
                    respHeaders.put(k, v);
                }
            }

            byte[] respBody;
            if ("HEAD".equalsIgnoreCase(method) || code == 204 || code == 304) {
                respBody = new byte[0];
            } else {
                String te = respHeaders.get("transfer-encoding");
                String cl = respHeaders.get("content-length");
                if (te != null && te.toLowerCase(Locale.US).contains("chunked")) {
                    respBody = readChunkedBody(in);
                } else if (cl != null) {
                    int length = 0;
                    try {
                        length = Integer.parseInt(cl.trim());
                    } catch (NumberFormatException ignored) {}
                    respBody = readFixedBody(in, length);
                } else {
                    respBody = readUntilEof(in);
                }
            }

            return new Response(code, message, respHeaders, respBody);
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {}
            }
        }
    }

    private static boolean isIpAddress(String host) {
        return host.matches("^[0-9.]+$") || host.contains(":");
    }

    private static String readAsciiLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
        }
        if (!any) return null;
        return buf.toString("ISO-8859-1");
    }

    private static byte[] readFixedBody(InputStream in, int length) throws IOException {
        if (length <= 0) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(length, 65536));
        byte[] buf = new byte[8192];
        int remaining = length;
        while (remaining > 0) {
            int n = in.read(buf, 0, Math.min(buf.length, remaining));
            if (n == -1) break;
            out.write(buf, 0, n);
            remaining -= n;
        }
        return out.toByteArray();
    }

    private static byte[] readUntilEof(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static byte[] readChunkedBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readAsciiLine(in);
            if (sizeLine == null) break;
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
            sizeLine = sizeLine.trim();
            if (sizeLine.isEmpty()) continue;
            int chunkSize;
            try {
                chunkSize = Integer.parseInt(sizeLine, 16);
            } catch (NumberFormatException e) {
                break;
            }
            if (chunkSize == 0) break;
            byte[] chunk = readFixedBody(in, chunkSize);
            out.write(chunk);
            readAsciiLine(in); // trailing CRLF
        }
        return out.toByteArray();
    }
}
