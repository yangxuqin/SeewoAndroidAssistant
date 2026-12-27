package io.github.seewoassistant.auraunlock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.seewoassistant.auraunlock.net.BridgeApi;
import io.github.seewoassistant.auraunlock.net.BridgeDiscovery;
import io.github.seewoassistant.auraunlock.net.KfsApi;

import java.io.IOException;
import java.net.ConnectException;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keypad-first remote control with two independent modules:
 *
 * 1. SAA module: Aura/HugoAura LAN unlock & lock (existing behavior preserved).
 * 2. KFS module: KFSnet Windows BAT controller (start killBat / stop killBat / start Hugo).
 *
 * Both modules use framework views, native D-pad focus navigation and
 * confirm-to-execute. The module switcher stays visible at the top; the
 * currently shown module fills the rest of the screen. Focus lands on the
 * primary action of the active module.
 */
public class MainActivity extends Activity {
    /* ==================== SAA module (原有功能) ==================== */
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

    /* ==================== KFS module（BAT 任务控制） ==================== */
    private static final String KFS_PREFS = "kfs_prefs";
    private static final String KEY_KFS_URL = "kfs_server_url";
    private static final String KEY_KFS_TOKEN = "kfs_token";
    private static final long KFS_POLL_MS = 1500;
    private static final int KFS_MAX_LOG_LINES = 12;

    private ScrollView saaScroll;
    private ScrollView kfsScroll;
    private Button saaTab;
    private Button kfsTab;

    private TextView kfsStatusView;
    private TextView kfsDetailView;
    private TextView kfsMessageView;
    private Button kfsStartButton;
    private Button kfsStopButton;
    private Button kfsHugoButton;
    private Button kfsSaveButton;
    private EditText kfsUrlInput;
    private EditText kfsTokenInput;

    private SharedPreferences kfsPrefs;
    private ExecutorService kfsIo;
    private final Deque<String> kfsLog = new ArrayDeque<>();

    private boolean resumed;
    private boolean kfsActive;
    private boolean kfsOnline;
    private boolean kfsRunning;
    private int kfsPid;
    private String kfsBatName;
    private String kfsHugoBatName;
    private double kfsHugoDelaySec = KfsApi.DEFAULT_HUGO_DELAY_SEC;
    private String kfsServerUrl = "";
    private String kfsToken = "";
    private boolean kfsBusy;
    private boolean kfsStatusInFlight;
    private int kfsRequestSeq;

    private final Runnable kfsPollTask = new Runnable() {
        @Override
        public void run() {
            if (!resumed || !kfsActive) return;
            refreshKfsStatus(false, false);
            if (mainHandler != null) {
                mainHandler.postDelayed(this, KFS_POLL_MS);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        /* ---------- SAA module views ---------- */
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

        /* ---------- 模块切换 ---------- */
        saaScroll = findViewById(R.id.rootScroll);
        kfsScroll = findViewById(R.id.kfsScroll);
        saaTab = findViewById(R.id.saaTab);
        kfsTab = findViewById(R.id.kfsTab);

        /* ---------- KFS module views ---------- */
        kfsStatusView = findViewById(R.id.kfsStatusView);
        kfsDetailView = findViewById(R.id.kfsDetailView);
        kfsMessageView = findViewById(R.id.kfsMessageView);
        kfsStartButton = findViewById(R.id.kfsStartButton);
        kfsStopButton = findViewById(R.id.kfsStopButton);
        kfsHugoButton = findViewById(R.id.kfsHugoButton);
        kfsSaveButton = findViewById(R.id.kfsSaveButton);
        kfsUrlInput = findViewById(R.id.kfsUrlInput);
        kfsTokenInput = findViewById(R.id.kfsTokenInput);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        mainHandler = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();
        kfsIo = Executors.newSingleThreadExecutor();

        hostInput.setText(prefs.getString(KEY_HOST, ""));
        portInput.setText(String.valueOf(prefs.getInt(KEY_PORT, BridgeApi.DEFAULT_PORT)));
        tokenInput.setText(prefs.getString(KEY_TOKEN, ""));

        kfsPrefs = getSharedPreferences(KFS_PREFS, MODE_PRIVATE);
        kfsServerUrl = KfsApi.normalizeUrl(kfsPrefs.getString(KEY_KFS_URL, ""));
        kfsToken = kfsPrefs.getString(KEY_KFS_TOKEN, "");
        kfsUrlInput.setText(kfsServerUrl);
        kfsTokenInput.setText(kfsToken);

        /* ---------- SAA module listeners ---------- */
        unlockButton.setOnClickListener(v -> performAction(false));
        lockButton.setOnClickListener(v -> performAction(true));
        saveButton.setOnClickListener(v -> saveAndTest());
        scanButton.setOnClickListener(v -> scanLan());

        /* ---------- 模块切换与 KFS listeners ---------- */
        saaTab.setOnClickListener(v -> switchModule(false, true));
        kfsTab.setOnClickListener(v -> switchModule(true, true));
        kfsStartButton.setOnClickListener(v -> kfsSimpleAction(true));
        kfsStopButton.setOnClickListener(v -> kfsSimpleAction(false));
        kfsHugoButton.setOnClickListener(v -> kfsStartHugoAction());
        kfsSaveButton.setOnClickListener(v -> kfsSaveAndTest());

        // 默认进入 SAA 模块（保留原有按键机体验）；KFS 模块从顶部切换进入。
        kfsActive = false;
        saaScroll.setVisibility(View.VISIBLE);
        kfsScroll.setVisibility(View.GONE);
        saaTab.setSelected(true);
        kfsTab.setSelected(false);
        updateKfsButtons();

        render();
        if (!hostInput.getText().toString().trim().isEmpty()) {
            refreshStatus(false);
        }
    }

    @Override
    protected void onResume() {
        resumed = true;
        super.onResume();
        firstFocus = true;
        if (kfsActive) {
            startKfsPolling();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        stopKfsPolling();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && firstFocus) {
            firstFocus = false;
            focusActiveModulePrimary();
        }
    }

    @Override
    protected void onDestroy() {
        if (mainHandler != null) mainHandler.removeCallbacksAndMessages(null);
        if (io != null) io.shutdownNow();
        if (kfsIo != null) kfsIo.shutdownNow();
        super.onDestroy();
    }

    /** 菜单键 / 设置键：跳到当前模块的页底设置区（按键机快捷入口）。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && (event.getKeyCode() == KeyEvent.KEYCODE_MENU
                || event.getKeyCode() == KeyEvent.KEYCODE_SETTINGS)) {
            if (kfsActive) {
                kfsUrlInput.requestFocus();
            } else {
                hostInput.requestFocus();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void focusActiveModulePrimary() {
        if (kfsActive) {
            focusKfsPrimary();
        } else if (unlockButton != null) {
            unlockButton.requestFocus();
        }
    }

    /* =====================================================================
     * SAA module（保持原有解锁 / 锁定逻辑与按键体验）
     * ===================================================================== */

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
            detailView.setText("左右方向键选择「解锁 / 锁定」，按确认键执行。\n向上回模块切换，向下进入设置。");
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
        if (error instanceof MalformedURLException) return "地址格式不正确，请检查 IP / 地址";
        return "网络错误：" + describe(error);
    }

    private static String describe(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? error.getClass().getSimpleName() : message;
    }

    /* =====================================================================
     * 模块切换（SAA <-> KFS）
     * ===================================================================== */

    private void switchModule(boolean showKfs, boolean moveFocus) {
        if (kfsActive == showKfs) {
            if (moveFocus) focusActiveModulePrimary();
            return;
        }
        kfsActive = showKfs;
        if (showKfs) {
            saaScroll.setVisibility(View.GONE);
            kfsScroll.setVisibility(View.VISIBLE);
            kfsScroll.scrollTo(0, 0);
            saaTab.setSelected(false);
            kfsTab.setSelected(true);
            updateKfsButtons();
            if (resumed) startKfsPolling();
            if (moveFocus) focusKfsPrimary();
        } else {
            stopKfsPolling();
            kfsScroll.setVisibility(View.GONE);
            saaScroll.setVisibility(View.VISIBLE);
            saaScroll.scrollTo(0, 0);
            saaTab.setSelected(true);
            kfsTab.setSelected(false);
            if (moveFocus) unlockButton.requestFocus();
        }
    }

    /* =====================================================================
     * KFS module（BAT 任务控制）：状态轮询 / 动作 / 设置 / 消息日志
     * ===================================================================== */

    private void startKfsPolling() {
        if (mainHandler == null) return;
        mainHandler.removeCallbacks(kfsPollTask);
        if (resumed && kfsActive) {
            mainHandler.post(kfsPollTask);
        }
    }

    private void stopKfsPolling() {
        if (mainHandler != null) mainHandler.removeCallbacks(kfsPollTask);
    }

    private void setKfsStatus(String text, int color, String detail) {
        kfsStatusView.setText(text);
        kfsStatusView.setTextColor(color);
        kfsDetailView.setText(detail);
    }

    private void renderKfsOnlineStatus() {
        String bat = (kfsBatName == null || kfsBatName.isEmpty()) ? "kfs.bat" : kfsBatName;
        String hugo = (kfsHugoBatName == null || kfsHugoBatName.isEmpty()) ? "start.bat" : kfsHugoBatName;
        String statusText;
        int color;
        if (kfsRunning) {
            statusText = "在线 · 运行中" + (kfsPid > 0 ? " · PID " + kfsPid : "");
            color = C_GREEN;
        } else {
            statusText = "在线 · 已停止";
            color = C_AMBER;
        }
        setKfsStatus(statusText, color, bat + " · 启动Hugo 延迟 " + formatDelay(kfsHugoDelaySec)
                + " 秒\nHugo 脚本：" + hugo);
    }

    private void refreshKfsStatus(final boolean announce, boolean force) {
        if (kfsBusy) return;
        if (!force && kfsStatusInFlight) return;
        String url = kfsServerUrl == null ? "" : kfsServerUrl.trim();
        if (url.isEmpty()) {
            kfsOnline = false;
            kfsRunning = false;
            kfsPid = 0;
            kfsStatusInFlight = false;
            setKfsStatus("未配置", C_MUTED, "请先在下方填写 KFS 电脑地址（如 http://192.168.1.100:8010）并保存。");
            updateKfsButtons();
            if (announce) kfsLogLine("请先填写并保存 KFS 电脑地址");
            return;
        }
        final int seq = ++kfsRequestSeq;
        final String finalUrl = url;
        final String token = kfsToken;
        kfsStatusInFlight = true;
        kfsIo.execute(() -> {
            KfsApi.Status status = null;
            String error = null;
            try {
                status = new KfsApi(finalUrl, token).status();
            } catch (KfsApi.HtmlResponseException e) {
                error = e.getMessage();
            } catch (IOException e) {
                error = explainNetworkError(e);
            } catch (Exception e) {
                error = "请求失败：" + describe(e);
            }
            final KfsApi.Status result = status;
            final String failure = error;
            mainHandler.post(() -> onKfsStatus(seq, result, failure, announce));
        });
    }

    private void onKfsStatus(int seq, KfsApi.Status status, String error, boolean announce) {
        if (seq != kfsRequestSeq) return; // 过期响应（例如刚保存了新地址）直接丢弃
        kfsStatusInFlight = false;
        if (status == null) {
            kfsOnline = false;
            kfsRunning = false;
            kfsPid = 0;
            String text = error == null ? "无法连接 KFS 服务" : error;
            setKfsStatus("离线", C_RED, text);
            if (announce) kfsLogLine("连接失败：" + text);
            updateKfsButtons();
            return;
        }
        if (status.httpCode == 401 || "unauthorized".equals(status.error)) {
            kfsOnline = false;
            kfsRunning = false;
            kfsPid = 0;
            setKfsStatus("未授权", C_RED, "令牌错误，请检查 config.json 的 server.token（请求头 X-Auth-Token）");
            if (announce) kfsLogLine("未授权：请检查访问令牌");
            updateKfsButtons();
            return;
        }
        if (!status.ok) {
            kfsOnline = false;
            kfsRunning = false;
            kfsPid = 0;
            String text = kfsStatusError(status);
            setKfsStatus("离线", C_RED, text);
            if (announce) kfsLogLine("连接失败：" + text);
            updateKfsButtons();
            return;
        }
        kfsOnline = true;
        kfsRunning = status.running;
        kfsPid = status.pid;
        kfsBatName = status.batName;
        kfsHugoBatName = status.hugoBatName;
        kfsHugoDelaySec = status.hugoDelaySec;
        renderKfsOnlineStatus();
        if (announce) {
            kfsLogLine("连接成功：" + kfsServerUrl + " · " + (status.running ? "运行中" : "已停止"));
        }
        updateKfsButtons();
    }

    /**
     * 统一更新 KFS 动作按钮可用状态与方向键焦点环：
     * - 只在「在线」时开放动作，运行中只能停止，停止时只能启动；
     * - 焦点只落到可用按钮；状态变化导致当前按钮失效时自动移到新的可用按钮；
     * - 设置区保存按钮始终可用（连接断开后可在下方重新保存/测试）。
     */
    private void updateKfsButtons() {
        if (kfsStartButton == null) return;
        boolean startOn = kfsOnline && !kfsRunning;
        boolean stopOn = kfsOnline && kfsRunning;
        boolean hugoOn = kfsOnline;
        boolean focusWasDisabled = (kfsStartButton.hasFocus() && !startOn)
                || (kfsStopButton.hasFocus() && !stopOn)
                || (kfsHugoButton.hasFocus() && !hugoOn);

        kfsStartButton.setEnabled(startOn);
        kfsStopButton.setEnabled(stopOn);
        kfsHugoButton.setEnabled(hugoOn);
        kfsSaveButton.setEnabled(true);
        kfsStartButton.setAlpha(startOn ? 1f : 0.42f);
        kfsStopButton.setAlpha(stopOn ? 1f : 0.42f);
        kfsHugoButton.setAlpha(hugoOn ? 1f : 0.42f);
        kfsSaveButton.setAlpha(1f);

        List<Button> active = new ArrayList<>();
        if (startOn) active.add(kfsStartButton);
        if (stopOn) active.add(kfsStopButton);
        if (hugoOn) active.add(kfsHugoButton);
        int n = active.size();
        for (int i = 0; i < n; i++) {
            Button b = active.get(i);
            b.setNextFocusLeftId(active.get((i - 1 + n) % n).getId());
            b.setNextFocusRightId(active.get((i + 1) % n).getId());
            b.setNextFocusUpId(R.id.kfsTab);
            b.setNextFocusDownId(R.id.kfsUrlInput);
        }
        int primaryId = n > 0 ? active.get(0).getId() : R.id.kfsTab;
        kfsTab.setNextFocusDownId(n > 0 ? active.get(0).getId() : R.id.kfsUrlInput);
        kfsUrlInput.setNextFocusUpId(primaryId);
        kfsTokenInput.setNextFocusUpId(primaryId);
        kfsSaveButton.setNextFocusUpId(primaryId);

        if (!kfsActive) return;
        if (focusWasDisabled) {
            focusKfsPrimary();
        } else if (kfsTab.hasFocus() && n > 0) {
            focusKfsPrimary();
        }
    }

    private void focusKfsPrimary() {
        Button target = null;
        if (kfsStartButton.isEnabled()) {
            target = kfsStartButton;
        } else if (kfsStopButton.isEnabled()) {
            target = kfsStopButton;
        } else if (kfsHugoButton.isEnabled()) {
            target = kfsHugoButton;
        }
        if (target != null) {
            target.requestFocus();
        } else if (kfsTab != null) {
            kfsTab.requestFocus();
        }
    }

    private boolean saveKfsInputs() {
        String raw = kfsUrlInput.getText().toString().trim();
        if (raw.isEmpty()) {
            kfsLogLine("请先填写 KFS 电脑地址（如 http://192.168.1.100:8010）");
            return false;
        }
        String url = KfsApi.normalizeUrl(raw);
        if (url.isEmpty()) {
            kfsLogLine("KFS 地址格式不正确，请填写如 http://192.168.1.100:8010");
            return false;
        }
        String tk = kfsTokenInput.getText().toString().trim();
        if (!url.equals(kfsUrlInput.getText().toString())) kfsUrlInput.setText(url);
        if (!tk.equals(kfsTokenInput.getText().toString())) kfsTokenInput.setText(tk);
        kfsServerUrl = url;
        kfsToken = tk;
        kfsPrefs.edit().putString(KEY_KFS_URL, url).putString(KEY_KFS_TOKEN, tk).apply();
        return true;
    }

    private void kfsSaveAndTest() {
        if (kfsBusy) {
            kfsLogLine("正在执行操作，请稍候…");
            return;
        }
        if (!saveKfsInputs()) return;
        kfsClearLog();
        kfsLogLine("正在连接 " + kfsServerUrl + " …");
        refreshKfsStatus(true, true);
    }

    private void kfsSimpleAction(final boolean start) {
        if (kfsBusy) {
            kfsLogLine("正在执行操作，请稍候…");
            return;
        }
        if (!kfsOnline) {
            kfsLogLine("未连接 KFS 服务，请先在下方保存并测试连接");
            return;
        }
        kfsBusy = true;
        final String url = kfsServerUrl;
        final String token = kfsToken;
        kfsLogLine(start ? "正在启动Kill..." : "正在停止Kill...");
        kfsIo.execute(() -> {
            KfsApi.Result result = null;
            String error = null;
            try {
                KfsApi api = new KfsApi(url, token);
                result = start ? api.start() : api.stop();
            } catch (KfsApi.HtmlResponseException e) {
                error = e.getMessage();
            } catch (IOException e) {
                error = explainNetworkError(e);
            } catch (Exception e) {
                error = "请求失败：" + describe(e);
            }
            final KfsApi.Result res = result;
            final String failure = error;
            mainHandler.post(() -> onKfsSimpleDone(res, failure));
        });
    }

    private void onKfsSimpleDone(KfsApi.Result result, String error) {
        kfsBusy = false;
        if (result == null) {
            kfsLogLine("失败：" + (error == null ? "网络错误" : error));
        } else {
            String msg = kfsResultError(result, result.success ? "已执行" : "执行失败");
            kfsLogLine((result.success ? "完成：" : "失败：") + msg);
        }
        updateKfsButtons();
        refreshKfsStatus(false, false);
    }

    /**
     * 启动Hugo：按服务端 /api/status 返回的 hugo_delay_sec 编排
     * 判断 killBat → 停止主 bat → 延迟 → 提权启动 start.bat（与 README 一致）。
     */
    private void kfsStartHugoAction() {
        if (kfsBusy) {
            kfsLogLine("正在执行操作，请稍候…");
            return;
        }
        if (!kfsOnline) {
            kfsLogLine("未连接 KFS 服务，请先在下方保存并测试连接");
            return;
        }
        kfsBusy = true;
        kfsClearLog();
        final String url = kfsServerUrl;
        final String token = kfsToken;
        kfsIo.execute(() -> {
            try {
                KfsApi api = new KfsApi(url, token);
                kfsLogPost("1/4 判断 killBat 是否开启...");
                KfsApi.Status status = api.status();
                if (status.httpCode == 401 || "unauthorized".equals(status.error)) {
                    kfsLogPost("失败：未授权，请检查访问令牌");
                    return;
                }
                if (!status.ok) {
                    kfsLogPost("失败：" + kfsStatusError(status));
                    return;
                }
                if (status.running) {
                    kfsLogPost("2/4 killBat 正在运行" + (status.pid > 0 ? " (PID " + status.pid + ")" : "")
                            + "，先停止主 bat");
                    KfsApi.Result stopResult = api.stop();
                    if (!stopResult.success) {
                        kfsLogPost("失败：" + kfsResultError(stopResult, "停止失败"));
                        return;
                    }
                    kfsLogPost("     主 bat 已停止");
                } else {
                    kfsLogPost("2/4 killBat 未开启，无需停止");
                }
                double delay = status.hugoDelaySec;
                kfsLogPost("3/4 延迟 " + formatDelay(delay) + " 秒...");
                long waitMs = Math.round(delay * 1000.0);
                if (waitMs > 0) Thread.sleep(waitMs);
                String hugoName = (status.hugoBatName != null && !status.hugoBatName.isEmpty())
                        ? status.hugoBatName : "start.bat";
                kfsLogPost("4/4 以管理员启动 " + hugoName + " (sc start SeewoCoreService)...");
                KfsApi.Result result;
                try {
                    result = api.startHugoBat();
                } catch (KfsApi.HtmlResponseException e) {
                    // 旧版服务只有组合接口 /api/start_hugo；降级重试，保证旧服务端也可用
                    kfsLogPost("     旧版服务缺少 start_hugo_bat，改用组合接口 /api/start_hugo");
                    result = api.startHugo();
                }
                String msg = kfsResultError(result, result.success ? "已执行" : "执行失败");
                kfsLogPost((result.success ? "完成：" : "失败：") + msg);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                kfsLogPost("失败：操作已中断");
            } catch (KfsApi.HtmlResponseException e) {
                kfsLogPost("失败：" + e.getMessage());
            } catch (IOException e) {
                kfsLogPost("失败：" + explainNetworkError(e));
            } catch (Exception e) {
                kfsLogPost("失败：" + describe(e));
            } finally {
                if (mainHandler != null) {
                    mainHandler.post(() -> {
                        kfsBusy = false;
                        updateKfsButtons();
                        refreshKfsStatus(false, false);
                    });
                }
            }
        });
    }

    private static String kfsStatusError(KfsApi.Status status) {
        if (status == null) return "未知错误";
        if (status.message != null && !status.message.trim().isEmpty()) return status.message;
        if ("unauthorized".equals(status.error)) return "未授权，请检查访问令牌";
        if (status.error != null && !status.error.trim().isEmpty()) return status.error;
        return "HTTP " + status.httpCode;
    }

    private static String kfsResultError(KfsApi.Result result, String fallback) {
        if (result == null) return fallback;
        if (result.message != null && !result.message.trim().isEmpty()) return result.message;
        if ("unauthorized".equals(result.error) || result.httpCode == 401) {
            return "未授权，请检查访问令牌";
        }
        if (result.error != null && !result.error.trim().isEmpty()) return result.error;
        if (result.httpCode > 0) return "HTTP " + result.httpCode;
        return fallback;
    }

    private static String formatDelay(double delay) {
        if (delay == Math.floor(delay)) return String.valueOf((long) delay);
        String text = String.format(Locale.US, "%.2f", delay);
        while (text.contains(".") && text.endsWith("0")) {
            text = text.substring(0, text.length() - 1);
        }
        if (text.endsWith(".")) text = text.substring(0, text.length() - 1);
        return text;
    }

    private void kfsClearLog() {
        kfsLog.clear();
        if (kfsMessageView != null) kfsMessageView.setText("");
    }

    /** 只能在主线程调用。 */
    private void kfsLogLine(String line) {
        String text = line == null ? "" : line;
        kfsLog.addLast(text);
        while (kfsLog.size() > KFS_MAX_LOG_LINES) kfsLog.removeFirst();
        StringBuilder builder = new StringBuilder();
        for (String item : kfsLog) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(item);
        }
        kfsMessageView.setText(builder.toString());
    }

    private void kfsLogPost(final String line) {
        if (mainHandler != null) {
            mainHandler.post(() -> kfsLogLine(line));
        }
    }
}
