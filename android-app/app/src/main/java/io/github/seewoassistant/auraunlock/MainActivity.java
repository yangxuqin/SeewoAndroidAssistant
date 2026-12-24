package io.github.seewoassistant.auraunlock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import io.github.seewoassistant.auraunlock.net.BridgeApi;
import io.github.seewoassistant.auraunlock.net.BridgeDiscovery;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keypad-first remote control. The two primary buttons are the first focusable
 * views; unlock receives focus on entry. All settings live below them and use
 * the framework's normal D-pad focus navigation.
 */
public class MainActivity extends Activity {
    private static final String PREFS = "aura_unlock_prefs";
    private static final String KEY_HOST = "host";
    private static final String KEY_PORT = "port";
    private static final String KEY_TOKEN = "token";
    private static final int MAX_HISTORY = 8;

    private static final int C_GREEN = 0xFF6EE7B7;
    private static final int C_AMBER = 0xFFFCD34D;
    private static final int C_RED = 0xFFFCA5A5;
    private static final int C_MUTED = 0xFF9CA3AF;

    private EditText hostInput;
    private EditText portInput;
    private EditText tokenInput;
    private Button unlockButton;
    private Button lockButton;
    private Button saveButton;
    private Button scanButton;
    private TextView statusView;
    private TextView detailView;
    private TextView messageView;
    private TextView historyView;

    private SharedPreferences prefs;
    private ExecutorService io;
    private Handler mainHandler;
    private final Deque<String> history = new ArrayDeque<>();

    private boolean connecting;
    private boolean actionBusy;
    private boolean scanning;
    private boolean firstFocus = true;
    private Boolean online;
    private Boolean locked;
    private Boolean controllerReady;
    private Boolean authEnabled;
    private String bridgeVersion;
    private String deviceName;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        hostInput = findViewById(R.id.hostInput);
        portInput = findViewById(R.id.portInput);
        tokenInput = findViewById(R.id.tokenInput);
        unlockButton = findViewById(R.id.unlockButton);
        lockButton = findViewById(R.id.lockButton);
        saveButton = findViewById(R.id.saveButton);
        scanButton = findViewById(R.id.scanButton);
        statusView = findViewById(R.id.statusView);
        detailView = findViewById(R.id.detailView);
        messageView = findViewById(R.id.messageView);
        historyView = findViewById(R.id.historyView);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        mainHandler = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();

        hostInput.setText(prefs.getString(KEY_HOST, ""));
        portInput.setText(String.valueOf(prefs.getInt(KEY_PORT, BridgeApi.DEFAULT_PORT)));
        tokenInput.setText(prefs.getString(KEY_TOKEN, ""));

        unlockButton.setOnClickListener(v -> performAction(false));
        lockButton.setOnClickListener(v -> performAction(true));
        saveButton.setOnClickListener(v -> saveAndTest());
        scanButton.setOnClickListener(v -> scanLan());

        render();
        if (!hostInput.getText().toString().trim().isEmpty()) {
            refreshStatus(false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        firstFocus = true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && firstFocus) {
            firstFocus = false;
            unlockButton.requestFocus();
        }
    }

    @Override
    protected void onDestroy() {
        if (mainHandler != null) mainHandler.removeCallbacksAndMessages(null);
        if (io != null) io.shutdownNow();
        super.onDestroy();
    }

    private boolean saveInputs() {
        String host = hostInput.getText().toString().trim();
        if (host.isEmpty()) {
            setMessage("请先在下方设置电脑 IP 或主机名");
            return false;
        }
        String portText = portInput.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException err) {
            port = -1;
        }
        if (port < 1 || port > 65535) {
            setMessage("端口必须为 1-65535");
            return false;
        }
        String token = tokenInput.getText().toString().trim();
        if (!host.equals(hostInput.getText().toString())) hostInput.setText(host);
        if (!String.valueOf(port).equals(portInput.getText().toString())) {
            portInput.setText(String.valueOf(port));
        }
        if (!token.equals(tokenInput.getText().toString())) tokenInput.setText(token);
        prefs.edit()
                .putString(KEY_HOST, host)
                .putInt(KEY_PORT, port)
                .putString(KEY_TOKEN, token)
                .apply();
        return true;
    }

    private void saveAndTest() {
        if (!saveInputs()) return;
        if (connecting) {
            setMessage("正在连接，请稍候…");
            return;
        }
        setMessage("正在测试连接…");
        refreshStatus(true);
    }

    private void refreshStatus(final boolean announceSuccess) {
        if (connecting) return;
        final String host = hostInput.getText().toString().trim();
        final int port;
        try {
            port = Integer.parseInt(portInput.getText().toString().trim());
        } catch (NumberFormatException err) {
            if (announceSuccess) setMessage("端口必须为 1-65535");
            return;
        }
        if (host.isEmpty() || port < 1 || port > 65535) {
            if (announceSuccess) setMessage("请先填写正确的电脑地址和端口");
            return;
        }
        final String token = tokenInput.getText().toString().trim();
        connecting = true;
        render();

        io.execute(() -> {
            BridgeApi.Status result = null;
            String error = null;
            try {
                result = new BridgeApi(host, port, token).status();
            } catch (IOException err) {
                error = explainNetworkError(err);
            } catch (Exception err) {
                error = "请求失败：" + describe(err);
            }
            final BridgeApi.Status status = result;
            final String failure = error;
            mainHandler.post(() -> onStatusDone(status, failure, announceSuccess));
        });
    }

    private void onStatusDone(BridgeApi.Status status, String error, boolean announceSuccess) {
        connecting = false;
        if (status == null) {
            online = Boolean.FALSE;
            setMessage(error);
            render();
            return;
        }
        if (status.ok) {
            online = Boolean.TRUE;
            locked = status.locked;
            controllerReady = status.controllerReady;
            authEnabled = status.auth;
            bridgeVersion = status.version;
            deviceName = status.deviceName;
            if (announceSuccess) setMessage("连接成功");
            render();
            return;
        }
        online = Boolean.FALSE;
        String message = mapError(status.error, status.message, status.httpCode);
        setMessage(message);
        render();
    }

    private void performAction(final boolean wantLock) {
        if (actionBusy) {
            setMessage("正在执行，请稍候…");
            return;
        }
        if (!saveInputs()) return;
        final String host = hostInput.getText().toString().trim();
        final int port = Integer.parseInt(portInput.getText().toString().trim());
        final String token = tokenInput.getText().toString().trim();

        actionBusy = true;
        setMessage(wantLock ? "正在发送锁定指令…" : "正在发送解锁指令…");
        render();

        io.execute(() -> {
            BridgeApi.Outcome result = null;
            String error = null;
            try {
                BridgeApi api = new BridgeApi(host, port, token);
                result = wantLock ? api.lock() : api.unlock();
            } catch (IOException err) {
                error = explainNetworkError(err);
            } catch (Exception err) {
                error = "请求失败：" + describe(err);
            }
            final BridgeApi.Outcome outcome = result;
            final String failure = error;
            mainHandler.post(() -> onActionDone(wantLock, outcome, failure, host, port, token));
        });
    }

    private void onActionDone(boolean wantLock, BridgeApi.Outcome outcome, String error,
                              String host, int port, String token) {
        actionBusy = false;
        if (outcome == null) {
            online = Boolean.FALSE;
            setMessage(error);
            addHistory(false, error);
            render();
            return;
        }
        if (outcome.ok) {
            online = Boolean.TRUE;
            locked = outcome.locked;
            final String message;
            if (wantLock) {
                message = outcome.locked ? "已锁定" : "锁屏指令已发送";
            } else {
                message = outcome.locked ? "解锁指令已发送" : "已解锁";
            }
            setMessage(message);
            addHistory(true, message);
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            render();
            mainHandler.postDelayed(() -> {
                if (!actionBusy && !connecting) refreshStatus(false);
            }, 700);
            return;
        }

        String message = mapError(outcome.error, outcome.message, outcome.httpCode);
        if ("already_locked".equals(outcome.error)) {
            online = Boolean.TRUE;
            locked = Boolean.TRUE;
        } else if ("not_locked".equals(outcome.error)) {
            online = Boolean.TRUE;
            locked = Boolean.FALSE;
        } else if (outcome.httpCode > 0) {
            online = Boolean.TRUE;
        }
        setMessage(message);
        addHistory(false, message);
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        render();
    }

    private void scanLan() {
        if (scanning) return;
        scanning = true;
        setMessage("正在扫描局域网…");
        io.execute(() -> {
            List<BridgeDiscovery.Device> found = null;
            String error = null;
            try {
                found = BridgeDiscovery.discover(1800);
            } catch (Exception err) {
                error = describe(err);
            }
            final List<BridgeDiscovery.Device> devices = found;
            final String failure = error;
            mainHandler.post(() -> onScanDone(devices, failure));
        });
    }

    private void onScanDone(List<BridgeDiscovery.Device> devices, String error) {
        scanning = false;
        if (devices == null) {
            setMessage("扫描失败：" + error);
            render();
            return;
        }
        if (devices.isEmpty()) {
            setMessage("未发现设备，请检查防火墙或手动填写");
            render();
            return;
        }
        setMessage("发现 " + devices.size() + " 台桥设备");
        render();
        String[] labels = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            BridgeDiscovery.Device device = devices.get(i);
            String version = device.version.isEmpty() ? "" : " · " + device.version;
            labels[i] = device.name + "\n" + device.host + ":" + device.port + version;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择要连接的电脑")
                .setItems(labels, (dialog, which) -> {
                    BridgeDiscovery.Device device = devices.get(which);
                    hostInput.setText(device.host);
                    portInput.setText(String.valueOf(device.port));
                    saveInputs();
                    setMessage("已选择 " + device.name + "，正在连接…");
                    refreshStatus(true);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void addHistory(boolean success, String text) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        String clean = text == null ? "" : text.replace('\n', ' ');
        history.addFirst(time + "  " + (success ? "[成功] " : "[失败] ") + clean);
        while (history.size() > MAX_HISTORY) history.removeLast();
    }

    private void setMessage(String message) {
        messageView.setText(message == null ? "" : message);
    }

    private void render() {
        int statusColor;
        String statusText;
        if (actionBusy) {
            statusText = "正在执行…";
            statusColor = C_AMBER;
        } else if (connecting) {
            statusText = "正在连接…";
            statusColor = C_AMBER;
        } else if (Boolean.TRUE.equals(online)) {
            String lockState = locked == null ? "锁屏状态未知" : (locked ? "已锁屏" : "未锁屏");
            statusText = "在线 · " + lockState;
            statusColor = Boolean.TRUE.equals(locked) ? C_AMBER : C_GREEN;
        } else if (Boolean.FALSE.equals(online)) {
            statusText = "离线";
            statusColor = C_RED;
        } else {
            statusText = "未连接";
            statusColor = C_MUTED;
        }
        statusView.setText(statusText);
        statusView.setTextColor(statusColor);

        if (Boolean.TRUE.equals(online)) {
            String name = deviceName == null ? "未知电脑" : deviceName;
            String version = bridgeVersion == null ? "未知版本" : bridgeVersion;
            String controller = controllerReady == null ? "未知" : (controllerReady ? "已就绪" : "未就绪");
            String auth = authEnabled == null ? "未知" : (authEnabled ? "已开启" : "已关闭");
            detailView.setText(name + " · 桥 " + version + "\n控制器：" + controller + " · 鉴权：" + auth);
        } else if (Boolean.FALSE.equals(online)) {
            detailView.setText("无法连接桥。请检查电脑是否开机、希沃管家与桥是否运行，以及 IP / 端口。");
        } else {
            detailView.setText("左右方向键选择「解锁 / 锁定」，按确认键执行。\n向下方向键进入下方设置。");
        }

        if (history.isEmpty()) {
            historyView.setText("暂无记录");
        } else {
            StringBuilder builder = new StringBuilder();
            for (String line : history) {
                if (builder.length() > 0) builder.append('\n');
                builder.append(line);
            }
            historyView.setText(builder.toString());
        }
    }

    private static String mapError(String error, String message, int httpCode) {
        if ("unauthorized".equals(error)) return "令牌错误，请检查 lanBridge.json 中的 token";
        if ("controller_not_ready".equals(error)) {
            return nonEmpty(message, "桥已连接，但未找到锁屏控制器");
        }
        if ("not_locked".equals(error)) return "当前没有检测到锁屏";
        if ("already_locked".equals(error)) return "当前已经处于锁屏状态";
        if ("rate_limited".equals(error)) return "鉴权失败次数过多，请稍后再试";
        if ("too_frequent".equals(error)) return "操作过于频繁，请稍后再试";
        if ("lan_only".equals(error)) return "桥只允许局域网访问，请检查手机网络";
        if (error == null) return nonEmpty(message, "请求失败（HTTP " + httpCode + "）");
        return nonEmpty(message, error);
    }

    private static String nonEmpty(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static String explainNetworkError(IOException error) {
        if (error instanceof SocketTimeoutException) return "连接超时，请检查 IP、端口和防火墙";
        if (error instanceof ConnectException) return "无法连接，请确认桥已启动且在同一局域网";
        if (error instanceof UnknownHostException) return "找不到主机，请检查 IP 或主机名";
        return "网络错误：" + describe(error);
    }

    private static String describe(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? error.getClass().getSimpleName() : message;
    }
}
