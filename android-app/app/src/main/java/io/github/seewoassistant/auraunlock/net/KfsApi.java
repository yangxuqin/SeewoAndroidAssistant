package io.github.seewoassistant.auraunlock.net;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * KFSnet Windows 服务 HTTP 客户端（纯 java.net + Android 内置 org.json，无第三方依赖）。
 *
 * 服务端配置见 config.json：server.token 为空时不发送 X-Auth-Token；
 * /api/status 返回的 hugo_delay_sec 为服务端配置的「停止 killBat 后延迟秒数」。
 */
public final class KfsApi {
    public static final int DEFAULT_PORT = 8010;
    public static final double DEFAULT_HUGO_DELAY_SEC = 3.0;
    public static final int CONNECT_TIMEOUT_MS = 3000;
    public static final int STATUS_READ_TIMEOUT_MS = 5000;
    public static final int ACTION_READ_TIMEOUT_MS = 15000;
    // 服务端可配置最长 60 秒 Hugo 延迟，外加停止进程树等待
    public static final int HUGO_READ_TIMEOUT_MS = 75000;

    /** 服务端返回了 HTML（端口指向其他 Web 服务，或服务端版本过旧缺少该接口）。 */
    public static final class HtmlResponseException extends IOException {
        public HtmlResponseException(String message) {
            super(message);
        }
    }

    public static final class Status {
        public boolean ok;
        public boolean running;
        public int pid;
        public String batName;
        public String hugoBatName;
        public double hugoDelaySec = DEFAULT_HUGO_DELAY_SEC;
        public String error;
        public String message;
        public int httpCode;
    }

    public static final class Result {
        public boolean success;
        public String message;
        public String error;
        public List<String> steps = new ArrayList<>();
        public int httpCode;
    }

    private final String baseUrl;
    private final String token;

    public KfsApi(String rawUrl, String token) {
        this.baseUrl = normalizeUrl(rawUrl);
        this.token = token == null ? "" : token.trim();
    }

    /** 规范化 KFS 服务地址：去空白、补 http://、去尾部斜杠。 */
    public static String normalizeUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return "";
        String prefix;
        String rest;
        if (value.regionMatches(true, 0, "http://", 0, 7)) {
            prefix = "http://";
            rest = value.substring(7);
        } else if (value.regionMatches(true, 0, "https://", 0, 8)) {
            prefix = "https://";
            rest = value.substring(8);
        } else {
            prefix = "http://";
            rest = value;
        }
        while (rest.endsWith("/")) {
            rest = rest.substring(0, rest.length() - 1);
        }
        if (rest.isEmpty()) return "";
        return prefix + rest;
    }

    public Status status() throws IOException {
        HttpResult response = request("GET", "/api/status", STATUS_READ_TIMEOUT_MS);
        JSONObject json = parseJson(response.code, response.body, "/api/status");
        Status status = new Status();
        status.httpCode = response.code;
        if (response.code >= 200 && response.code < 300 && json != null) {
            status.ok = true;
            status.running = json.optBoolean("running", false);
            if (!json.isNull("pid")) status.pid = json.optInt("pid", 0);
            status.batName = blankToNull(json.optString("bat_name", ""));
            status.hugoBatName = blankToNull(json.optString("hugo_bat_name", ""));
            double delay = json.optDouble("hugo_delay_sec", DEFAULT_HUGO_DELAY_SEC);
            if (Double.isNaN(delay) || Double.isInfinite(delay)) delay = DEFAULT_HUGO_DELAY_SEC;
            if (delay < 0) delay = 0;
            if (delay > 60) delay = 60;
            status.hugoDelaySec = delay;
        } else if (json != null) {
            status.error = blankToNull(json.optString("error", ""));
            status.message = blankToNull(json.optString("message", ""));
            if (response.code == 401 && status.error == null) status.error = "unauthorized";
        } else {
            status.error = response.code == 401 ? "unauthorized" : "invalid_response";
            status.message = "服务端返回了无法解析的内容（HTTP " + response.code + "）";
        }
        return status;
    }

    /** 启动 killBat（主 BAT）。 */
    public Result start() throws IOException {
        return action("/api/start", ACTION_READ_TIMEOUT_MS);
    }

    /** 停止 killBat（含进程树）。 */
    public Result stop() throws IOException {
        return action("/api/stop", ACTION_READ_TIMEOUT_MS);
    }

    /** 原子接口：仅以管理员权限启动 start.bat（新版服务）。旧版服务返回 HTML 时抛 HtmlResponseException。 */
    public Result startHugoBat() throws IOException {
        return action("/api/start_hugo_bat", HUGO_READ_TIMEOUT_MS);
    }

    /** 服务端组合流程（旧版服务也有的接口）。 */
    public Result startHugo() throws IOException {
        return action("/api/start_hugo", HUGO_READ_TIMEOUT_MS);
    }

    private Result action(String path, int timeoutMs) throws IOException {
        HttpResult response = request("POST", path, timeoutMs);
        JSONObject json = parseJson(response.code, response.body, path);
        Result result = new Result();
        result.httpCode = response.code;
        if (json != null) {
            result.success = response.code >= 200 && response.code < 300
                    && json.optBoolean("success", false);
            result.message = blankToNull(json.optString("message", ""));
            result.error = blankToNull(json.optString("error", ""));
            JSONArray steps = json.optJSONArray("steps");
            if (steps != null) {
                for (int i = 0; i < steps.length(); i++) {
                    String step = steps.optString(i, "");
                    if (!step.trim().isEmpty()) result.steps.add(step);
                }
            }
            if (response.code == 401 && result.error == null) result.error = "unauthorized";
        } else {
            result.error = response.code == 401 ? "unauthorized" : "invalid_response";
            result.message = "服务端未返回有效 JSON（HTTP " + response.code + "）";
        }
        return result;
    }

    private HttpResult request(String method, String path, int readTimeoutMs) throws IOException {
        if (baseUrl.isEmpty()) throw new IOException("KFS 服务地址为空");
        HttpURLConnection conn = null;
        try {
            URL url = new URL(baseUrl + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(readTimeoutMs);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept", "application/json");
            if (!token.isEmpty()) conn.setRequestProperty("X-Auth-Token", token);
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

    private static JSONObject parseJson(int code, String body, String path) throws IOException {
        String trimmed = body == null ? "" : body.trim();
        if (trimmed.startsWith("<") || trimmed.toLowerCase(Locale.ROOT).startsWith("<!doctype")) {
            throw new HtmlResponseException("接口 " + path
                    + " 返回了网页而非 JSON（端口指向了其他服务或服务端版本过旧）");
        }
        if (trimmed.isEmpty()) return null;
        try {
            return new JSONObject(trimmed);
        } catch (Exception e) {
            throw new IOException("服务端响应不是有效 JSON（接口 " + path + "，HTTP " + code + "）");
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
