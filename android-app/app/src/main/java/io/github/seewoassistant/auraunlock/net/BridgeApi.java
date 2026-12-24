package io.github.seewoassistant.auraunlock.net;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Minimal HTTP client for the LAN bridge. Uses only java.net + Android's built-in org.json. */
public final class BridgeApi {
    public static final int DEFAULT_PORT = 18923;

    public static final class Status {
        public boolean ok;
        public boolean locked;
        public boolean controllerReady;
        public boolean auth = true;
        public String error;
        public String message;
        public String version;
        public String deviceName;
        public int httpCode;
    }

    public static final class Outcome {
        public boolean ok;
        public boolean locked;
        public String error;
        public String message;
        public int httpCode;
    }

    private final String host;
    private final int port;
    private final String token;

    public BridgeApi(String rawHost, int port, String token) {
        this.host = normalizeHost(rawHost);
        this.port = port;
        this.token = token == null ? "" : token.trim();
    }

    public Status status() throws IOException {
        HttpResult response = request("GET", "/api/v1/status");
        JSONObject json = parse(response.body);
        Status status = new Status();
        status.httpCode = response.code;
        if (response.code >= 200 && response.code < 300 && json != null && json.optBoolean("ok", false)) {
            status.ok = true;
            status.locked = json.optBoolean("locked", false);
            status.controllerReady = json.optBoolean("controllerReady", false);
            status.auth = json.optBoolean("auth", true);
            status.version = blankToNull(json.optString("version", ""));
            status.deviceName = blankToNull(json.optString("deviceName", ""));
        } else if (json != null) {
            status.error = blankToNull(json.optString("error", ""));
            status.message = blankToNull(json.optString("message", ""));
        }
        return status;
    }

    public Outcome unlock() throws IOException {
        return action("/api/v1/unlock");
    }

    public Outcome lock() throws IOException {
        return action("/api/v1/lock");
    }

    private Outcome action(String path) throws IOException {
        HttpResult response = request("POST", path);
        JSONObject json = parse(response.body);
        Outcome outcome = new Outcome();
        outcome.httpCode = response.code;
        if (response.code >= 200 && response.code < 300 && json != null && json.optBoolean("ok", false)) {
            outcome.ok = true;
            outcome.locked = json.optBoolean("locked", false);
            outcome.message = blankToNull(json.optString("message", ""));
        } else if (json != null) {
            outcome.locked = json.optBoolean("locked", false);
            outcome.error = blankToNull(json.optString("error", ""));
            outcome.message = blankToNull(json.optString("message", ""));
        }
        return outcome;
    }

    private HttpResult request(String method, String path) throws IOException {
        if (host.isEmpty()) throw new IOException("host is empty");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("http://" + host + ":" + port + path).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(6000);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept", "application/json");
            if (!token.isEmpty()) conn.setRequestProperty("X-Aura-Token", token);
            if ("POST".equals(method)) {
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(body.length);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body);
                }
            }
            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            return new HttpResult(code, readAll(stream));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) >= 0) {
                if (count > 0) out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static JSONObject parse(String body) {
        if (body == null || body.isEmpty()) return null;
        try {
            return new JSONObject(body);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String normalizeHost(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.regionMatches(true, 0, "http://", 0, 7)) value = value.substring(7);
        else if (value.regionMatches(true, 0, "https://", 0, 8)) value = value.substring(8);
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    private static String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private static final class HttpResult {
        final int code;
        final String body;

        HttpResult(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }
}
