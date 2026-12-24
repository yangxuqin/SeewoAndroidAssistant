// @ts-check
/**
 * Aura LAN Bridge v0.2
 * ------------------------------------------------------------------
 * 配合 HugoAura-Enhanced 使用的局域网解锁 / 锁定桥。
 *
 * 放置位置:
 *   <希沃管家安装目录>\resources\aura\mainProcess\hooks\lanBridge.js
 *
 * 原理:
 *   HugoAura 的 windowHooksManager.loadHooks() 会 require 本目录下所有
 *   .js 文件。本文件在 require 时启动一个仅监听局域网的 HTTP 服务，并
 *   patch WindowHooksManager.prototype.initHookForWindow，在首个窗口
 *   创建时拿到管家主进程的 webpack `central`，随后即可定位锁屏任务
 *   控制器（模块 33）：
 *
 *     controller.stopLockTask({ actionOperator: 1, operationLogId: "0" })
 *
 *   这正是希沃原生“远程解锁指令”走的同一条链路
 *   （模块 399 -> 模块 33.onMessage -> stopLockTask），
 *   因此不需要知道密码或激活码，也不会修改 HugoAura 的 asar。
 *
 * v0.2 范围:
 *   - 解锁：调用模块 33.stopLockTask({ actionOperator: 1 })；
 *   - 锁定：调用模块 33.startLockTask(true)（与本地锁屏按钮同一条路径）；
 *   - 不修改 HugoAura 任何文件，只新增本文件。
 *
 * 安全:
 *   - 默认只允许私有网段访问（lanOnly）。
 *   - 所有 /api 接口要求 X-Aura-Token 或 Authorization: Bearer。
 *   - 令牌保存在 %USERPROFILE%\Documents\HugoAura\lanBridge.json。
 *   - 明文 HTTP，仅限可信局域网；不要把端口映射到公网。
 */

"use strict";

const http = require("http");
const fs = require("fs");
const path = require("path");
const os = require("os");
const crypto = require("crypto");
const dgram = require("dgram");

const VERSION = "0.2.0";
const SERVICE = "seewo-aura-bridge";
const DEFAULT_PORT = 18923;
const DEFAULT_DISCOVERY_PORT = 18924;
const DISCOVERY_MAGIC = "AURA_DISCOVER_V1";
const CONTROLLER_MODULE_ID = 33;
const MAX_BODY_BYTES = 64 * 1024;
const AUTH_FAIL_LIMIT = 5;
const AUTH_BLOCK_MS = 30 * 1000;
const LOG_MAX_BYTES = 2 * 1024 * 1024;

const state = {
  config: null,
  configPath: "",
  central: null,
  controller: null,
  server: null,
  discovery: null,
  httpPort: 0,
  discoveryPort: 0,
  startedAt: Date.now(),
  lastActionAt: 0,
  authFailures: new Map(),
  bootstrapped: false,
};

// ---------------------------------------------------------------------------
// 基础工具
// ---------------------------------------------------------------------------

function randomToken() {
  // 注意：希沃管家内嵌的 Electron/Node 版本较老，不一定支持
  // Buffer.toString("base64url")（Node 15+ 才有）。这里用 base64 手动转换，
  // 兼容 Node 12/14。
  return crypto
    .randomBytes(18)
    .toString("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, "");
}

function clampPort(value, fallback, allowZero) {
  const n = Number(value);
  if (!Number.isInteger(n)) return fallback;
  if (allowZero && n === 0) return 0;
  if (n < 1 || n > 65535) return fallback;
  return n;
}

function normalizeIp(ip) {
  if (!ip) return "";
  const s = String(ip);
  if (s.startsWith("::ffff:")) return s.slice(7);
  return s;
}

function isPrivateIp(ip) {
  const s = normalizeIp(ip);
  if (!s) return false;
  if (s === "::1" || s === "127.0.0.1") return true;
  if (/^10\./.test(s)) return true;
  if (/^192\.168\./.test(s)) return true;
  if (/^172\.(1[6-9]|2\d|3[0-1])\./.test(s)) return true;
  if (/^169\.254\./.test(s)) return true;
  // CGNAT / Tailscale 等 100.64.0.0/10
  if (/^100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\./.test(s)) return true;
  // IPv6 ULA fc00::/7, link-local fe80::/10
  if (/^f[cd][0-9a-f]{2}:/i.test(s)) return true;
  if (/^fe[89ab][0-9a-f]:/i.test(s)) return true;
  return false;
}

function safeEqual(a, b) {
  const ba = Buffer.from(String(a), "utf8");
  const bb = Buffer.from(String(b), "utf8");
  if (ba.length !== bb.length) return false;
  try {
    return crypto.timingSafeEqual(ba, bb);
  } catch {
    return false;
  }
}

function getHeaderToken(req) {
  const direct = req.headers["x-aura-token"];
  if (typeof direct === "string" && direct.trim()) return direct.trim();
  const auth = req.headers.authorization;
  if (typeof auth === "string") {
    const m = /^Bearer\s+(.+)$/i.exec(auth.trim());
    if (m) return m[1].trim();
  }
  return "";
}

function resolveAuraDir() {
  if (process.env.LAN_BRIDGE_CONFIG) {
    return path.dirname(process.env.LAN_BRIDGE_CONFIG);
  }
  const g = global.__HUGO_AURA__;
  if (g && g.auraDir) return g.auraDir;
  try {
    const electron = require("electron");
    if (electron && electron.app && typeof electron.app.getPath === "function") {
      return path.join(electron.app.getPath("documents"), "HugoAura");
    }
  } catch {
    // 非 Electron 环境（测试/脚本）
  }
  return path.join(os.homedir(), "Documents", "HugoAura");
}

function defaultConfig() {
  return {
    enabled: true,
    port: DEFAULT_PORT,
    discovery: true,
    discoveryPort: DEFAULT_DISCOVERY_PORT,
    token: randomToken(),
    // true = 必须带 X-Aura-Token；false = 仅依赖 lanOnly 限制，局域网内免令牌。
    auth: true,
    lanOnly: true,
    unlockCooldownMs: 800,
    logToFile: true,
  };
}

function writeConfig(cfg) {
  try {
    fs.mkdirSync(path.dirname(state.configPath), { recursive: true });
    fs.writeFileSync(state.configPath, JSON.stringify(cfg, null, 2) + "\n", "utf8");
    try {
      fs.chmodSync(state.configPath, 0o600);
    } catch {
      // Windows 下 chmod 语义有限，忽略
    }
  } catch (err) {
    console.error("[LanBridge] Failed to write config:", err && err.message);
  }
}

function loadConfig() {
  const defaults = defaultConfig();
  defaults.port = clampPort(process.env.LAN_BRIDGE_PORT || defaults.port, DEFAULT_PORT, true);
  defaults.discoveryPort = clampPort(
    process.env.LAN_BRIDGE_DISCOVERY_PORT || defaults.discoveryPort,
    DEFAULT_DISCOVERY_PORT,
    true
  );

  let cfg = defaults;
  try {
    if (fs.existsSync(state.configPath)) {
      let rawText = fs.readFileSync(state.configPath, "utf8");
      // Windows PowerShell 5.1 的 Set-Content -Encoding UTF8 会带 BOM；
      // JSON.parse 不接受 BOM，这里主动剥掉。
      if (rawText.charCodeAt(0) === 0xfeff) rawText = rawText.slice(1);
      const raw = JSON.parse(rawText);
      cfg = Object.assign({}, defaults, raw && typeof raw === "object" ? raw : {});
      cfg.port = clampPort(cfg.port, DEFAULT_PORT, true);
      cfg.discoveryPort = clampPort(cfg.discoveryPort, DEFAULT_DISCOVERY_PORT, true);
      cfg.enabled = cfg.enabled !== false;
      cfg.discovery = cfg.discovery !== false;
      cfg.lanOnly = cfg.lanOnly !== false;
      cfg.auth = cfg.auth !== false && cfg.auth !== "false";
      const cooldown = Number(cfg.unlockCooldownMs);
      cfg.unlockCooldownMs = Number.isFinite(cooldown) && cooldown >= 0 ? cooldown : 800;
      if (typeof cfg.token !== "string" || cfg.token.trim().length < 8) {
        cfg.token = defaults.token;
        writeConfig(cfg);
      }
    } else {
      writeConfig(cfg);
    }
  } catch (err) {
    console.error("[LanBridge] Failed to load config, using defaults:", err && err.message);
    try {
      writeConfig(defaults);
    } catch {
      // ignore
    }
    cfg = defaults;
  }
  return cfg;
}

// ---------------------------------------------------------------------------
// 日志
// ---------------------------------------------------------------------------

function appendLog(line) {
  const cfg = state.config;
  if (cfg && cfg.logToFile === false) return;
  try {
    const dir = path.dirname(state.configPath);
    const logDir = path.join(dir, "logs");
    fs.mkdirSync(logDir, { recursive: true });
    const logPath = path.join(logDir, "lanBridge.log");
    try {
      const st = fs.statSync(logPath);
      if (st.size > LOG_MAX_BYTES) fs.renameSync(logPath, logPath + ".old");
    } catch {
      // 文件不存在
    }
    fs.appendFileSync(logPath, line + "\n", "utf8");
  } catch {
    // 日志失败绝不影响主流程
  }
}

function log(message) {
  const line = `${new Date().toISOString()} [INFO] ${message}`;
  console.log(`[LanBridge] ${message}`);
  appendLog(line);
}

function logWarn(message) {
  const line = `${new Date().toISOString()} [WARN] ${message}`;
  console.warn(`[LanBridge] ${message}`);
  appendLog(line);
}

function logError(message, err) {
  const detail = err ? ` | ${err && err.stack ? err.stack : String(err)}` : "";
  const line = `${new Date().toISOString()} [ERROR] ${message}${detail}`;
  console.error(`[LanBridge] ${message}`, err || "");
  appendLog(line);
}

// ---------------------------------------------------------------------------
// 管家模块定位与解锁
// ---------------------------------------------------------------------------

function isControllerInstance(c) {
  return !!(
    c &&
    typeof c === "object" &&
    typeof c.stopLockTask === "function" &&
    typeof c.startLockTask === "function" &&
    typeof c.unlockAction === "function"
  );
}

function resolveController(central) {
  if (!central || typeof central !== "function") return null;

  let resolveModule = null;
  let resolveByScan = null;
  try {
    const retry = require("./retryHook");
    resolveModule = retry && retry.resolveModule;
    resolveByScan = retry && retry.resolveByScan;
  } catch {
    // retryHook 不存在时退回直接调用
  }

  try {
    const c = resolveModule
      ? resolveModule(central, CONTROLLER_MODULE_ID)
      : central(CONTROLLER_MODULE_ID);
    if (isControllerInstance(c)) return c;
  } catch (err) {
    logWarn(`Module ${CONTROLLER_MODULE_ID} fast path failed: ${err && err.message}`);
  }

  if (typeof resolveByScan === "function") {
    try {
      const hit = resolveByScan(
        central,
        ["unlockStreamControl", "lockStreamControl"],
        isControllerInstance
      );
      if (hit && isControllerInstance(hit.mod)) {
        log(`Lock controller recovered by scan (module ${hit.id}, via ${hit.how})`);
        return hit.mod;
      }
    } catch (err) {
      logWarn(`Lock controller scan failed: ${err && err.message}`);
    }
  }

  return null;
}

function getController() {
  if (state.controller && isControllerInstance(state.controller)) {
    return state.controller;
  }
  if (!state.central) return null;
  const c = resolveController(state.central);
  state.controller = c || null;
  return state.controller;
}

function isLocked(controller) {
  if (!controller) return false;
  try {
    if (controller.message) return true;
    if (Array.isArray(controller.windows) && controller.windows.length > 0) return true;
  } catch {
    // ignore
  }
  return false;
}

function attachCentral(central) {
  if (typeof central !== "function") return false;
  if (state.central === central && state.controller) return true;
  state.central = central;
  const c = resolveController(central);
  state.controller = c || null;
  if (c) {
    log("Lock controller attached (module 33)");
  } else {
    logWarn(
      "central attached, but lock controller (module 33) is not available yet. " +
        "It will be retried on the next /api/v1/status or /api/v1/unlock request."
    );
  }
  return !!c;
}

/**
 * patch WindowHooksManager.prototype.initHookForWindow，拿到主进程 central。
 * 本文件由 windowHooksManager.loadHooks() require，因此 module.parent 就是
 * 该模块；同时用 require.cache 扫描做兜底。
 */
function patchWindowHookManager() {
  const candidates = [];
  try {
    if (module.parent && module.parent.exports) candidates.push(module.parent.exports);
  } catch {
    // ignore
  }
  try {
    for (const m of Object.values(require.cache)) {
      if (m && m.exports) candidates.push(m.exports);
    }
  } catch {
    // ignore
  }

  for (const exp of candidates) {
    if (!exp || !exp.prototype) continue;
    const proto = exp.prototype;
    if (typeof proto.initHookForWindow !== "function") continue;
    if (proto.__lanBridgePatched) return true;

    const original = proto.initHookForWindow;
    // HugoAura 0.3.x / 希沃 1.6.7.4018 的实际签名：
    //   initHookForWindow(windowName, centralIns, appIns, browserWindowIns)
    // 不是 (central, app, window, windowName)，不能想当然。
    proto.initHookForWindow = function (windowName, centralIns, appIns, browserWindowIns) {
      try {
        if (typeof centralIns === "function") {
          log(`initHookForWindow(${windowName}) captured main-process central (pid=${process.pid})`);
          attachCentral(centralIns);
        } else {
          logWarn(
            `initHookForWindow(${windowName}) got no central (typeof=${typeof centralIns})`
          );
        }
      } catch (err) {
        logError("attachCentral failed", err);
      }
      return original.call(this, windowName, centralIns, appIns, browserWindowIns);
    };
    proto.__lanBridgePatched = true;
    log("WindowHooksManager patched; waiting for main-process central");
    return true;
  }

  return false;
}

// ---------------------------------------------------------------------------
// HTTP
// ---------------------------------------------------------------------------

function sendJson(res, statusCode, body, extraHeaders) {
  const payload = JSON.stringify(body);
  const headers = Object.assign(
    {
      "Content-Type": "application/json; charset=utf-8",
      "Content-Length": Buffer.byteLength(payload),
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      "Connection": "close",
    },
    extraHeaders || {}
  );
  res.writeHead(statusCode, headers);
  res.end(payload);
}

function readBody(req, limit) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > limit) {
        reject(Object.assign(new Error("request body too large"), { code: "BODY_TOO_LARGE" }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
    req.on("error", reject);
  });
}

function beginAuthFailure(ip) {
  const now = Date.now();
  const entry = state.authFailures.get(ip) || { count: 0, blockedUntil: 0 };
  entry.count += 1;
  if (entry.count >= AUTH_FAIL_LIMIT) {
    entry.blockedUntil = now + AUTH_BLOCK_MS;
    entry.count = 0;
    logWarn(`Auth failures exceeded from ${ip}; blocked for ${AUTH_BLOCK_MS / 1000}s`);
  }
  state.authFailures.set(ip, entry);
  if (state.authFailures.size > 256) {
    for (const [key, val] of state.authFailures) {
      if (val.blockedUntil && val.blockedUntil < now) state.authFailures.delete(key);
    }
  }
}

function isAuthBlocked(ip) {
  const entry = state.authFailures.get(ip);
  if (!entry) return false;
  if (entry.blockedUntil && entry.blockedUntil > Date.now()) return true;
  if (entry.blockedUntil && entry.blockedUntil <= Date.now()) {
    state.authFailures.delete(ip);
    return false;
  }
  return false;
}

function authorized(req, ip) {
  if (state.config && state.config.auth === false) return { ok: true };
  if (isAuthBlocked(ip)) return { ok: false, blocked: true };
  const token = getHeaderToken(req);
  const expected = state.config ? state.config.token : "";
  if (token && expected && safeEqual(token, expected)) {
    state.authFailures.delete(ip);
    return { ok: true };
  }
  beginAuthFailure(ip);
  return { ok: false, blocked: false };
}

function collectPrivateAddresses() {
  const result = [];
  try {
    const ifaces = os.networkInterfaces();
    for (const list of Object.values(ifaces)) {
      for (const item of list || []) {
        const family = item.family;
        if (family !== "IPv4" && family !== 4) continue;
        if (!item.address || item.internal) continue;
        if (!isPrivateIp(item.address)) continue;
        if (!result.includes(item.address)) result.push(item.address);
      }
    }
  } catch {
    // ignore
  }
  return result;
}

function statusPayload() {
  const controller = getController();
  const locked = isLocked(controller);
  const g = global.__HUGO_AURA__;
  return {
    ok: true,
    service: SERVICE,
    version: VERSION,
    locked,
    controllerReady: !!controller,
    auth: !state.config || state.config.auth !== false,
    hugoAuraVersion: g && g.version ? String(g.version) : null,
    deviceName: os.hostname(),
    addresses: collectPrivateAddresses(),
    port: state.httpPort || (state.config && state.config.port) || DEFAULT_PORT,
    uptimeSec: Math.floor((Date.now() - state.startedAt) / 1000),
    timestamp: new Date().toISOString(),
  };
}

function doUnlock() {
  const controller = getController();
  if (!controller) {
    return {
      status: 503,
      body: {
        ok: false,
        error: "controller_not_ready",
        message: "未找到希沃锁屏控制器。请确认 HugoAura-Enhanced 已加载，并重启希沃管家。",
      },
    };
  }

  if (!isLocked(controller)) {
    return {
      status: 409,
      body: {
        ok: false,
        error: "not_locked",
        message: "当前没有检测到锁屏。",
        locked: false,
      },
    };
  }

  try {
    controller.stopLockTask({ actionOperator: 1, operationLogId: "0" });
  } catch (err) {
    logError("stopLockTask failed", err);
    return {
      status: 500,
      body: {
        ok: false,
        error: "unlock_failed",
        message: "调用锁屏控制器失败：" + (err && err.message ? err.message : String(err)),
      },
    };
  }

  const stillLocked = isLocked(controller);
  return {
    status: 200,
    body: {
      ok: true,
      locked: stillLocked,
      message: stillLocked ? "unlock_sent" : "unlocked",
      timestamp: new Date().toISOString(),
    },
  };
}

/**
 * 主动锁定。希沃管家 1.6.7.4018 的模块 33 中，userLock() 等价于
 * startLockTask(true)：创建 screenLock_* 全屏窗口、挂接锁屏键盘，
 * 并用 operationLogId "0" 上报锁屏回执。无参 startLockTask() 会读取
 * undefined.operationLogId 而抛错，远程指令路径则是 startLockTask(false, data)。
 * 这里直接走本地锁屏的 true 分支，不经过云端，也不依赖 HugoAura 的拦截开关。
 */
function doLock() {
  const controller = getController();
  if (!controller) {
    return {
      status: 503,
      body: {
        ok: false,
        error: "controller_not_ready",
        message: "未找到希沃锁屏控制器。请确认 HugoAura-Enhanced 已加载，并重启希沃管家。",
      },
    };
  }

  if (isLocked(controller)) {
    return {
      status: 409,
      body: {
        ok: false,
        error: "already_locked",
        message: "当前已经处于锁屏状态。",
        locked: true,
      },
    };
  }

  try {
    controller.startLockTask(true);
  } catch (err) {
    logError("startLockTask(true) failed", err);
    return {
      status: 500,
      body: {
        ok: false,
        error: "lock_failed",
        message: "调用锁屏控制器失败：" + (err && err.message ? err.message : String(err)),
      },
    };
  }

  const isNowLocked = isLocked(controller);
  return {
    status: 200,
    body: {
      ok: true,
      locked: isNowLocked,
      message: isNowLocked ? "locked" : "lock_sent",
      timestamp: new Date().toISOString(),
    },
  };
}

async function handleRequest(req, res) {
  const started = Date.now();
  const ip = normalizeIp(req.socket.remoteAddress);
  let statusCode = 500;
  let pathname = "/";

  try {
    const host = req.headers.host || "localhost";
    const url = new URL(req.url || "/", `http://${host}`);
    pathname = url.pathname.replace(/\/+$/, "") || "/";

    if (state.config && state.config.lanOnly && !isPrivateIp(ip)) {
      statusCode = 403;
      return sendJson(res, statusCode, {
        ok: false,
        error: "lan_only",
        message: "仅允许局域网访问。",
      });
    }

    // 无鉴权健康检查
    if (req.method === "GET" && (pathname === "/health" || pathname === "/api/health")) {
      statusCode = 200;
      return sendJson(res, statusCode, {
        ok: true,
        service: SERVICE,
        version: VERSION,
        timestamp: new Date().toISOString(),
      });
    }

    if (!pathname.startsWith("/api/")) {
      statusCode = 404;
      return sendJson(res, statusCode, { ok: false, error: "not_found", message: "接口不存在。" });
    }

    const auth = authorized(req, ip);
    if (!auth.ok) {
      statusCode = auth.blocked ? 429 : 401;
      return sendJson(res, statusCode, {
        ok: false,
        error: auth.blocked ? "rate_limited" : "unauthorized",
        message: auth.blocked ? "鉴权失败次数过多，请稍后再试。" : "令牌无效或缺失。",
      });
    }

    if (req.method === "POST") {
      try {
        await readBody(req, MAX_BODY_BYTES);
      } catch (err) {
        if (err && err.code === "BODY_TOO_LARGE") {
          statusCode = 413;
          return sendJson(res, statusCode, { ok: false, error: "body_too_large" });
        }
        throw err;
      }
    }

    if (pathname === "/api/v1/status" || pathname === "/api/status") {
      if (req.method !== "GET") {
        statusCode = 405;
        return sendJson(res, statusCode, { ok: false, error: "method_not_allowed" });
      }
      statusCode = 200;
      return sendJson(res, statusCode, statusPayload());
    }

    if (pathname === "/api/v1/ping" || pathname === "/api/ping") {
      if (req.method !== "GET" && req.method !== "POST") {
        statusCode = 405;
        return sendJson(res, statusCode, { ok: false, error: "method_not_allowed" });
      }
      statusCode = 200;
      return sendJson(res, statusCode, { ok: true, pong: true, timestamp: new Date().toISOString() });
    }

    if (pathname === "/api/v1/unlock" || pathname === "/api/unlock") {
      if (req.method !== "POST") {
        statusCode = 405;
        return sendJson(res, statusCode, { ok: false, error: "method_not_allowed" });
      }
      // unlockCooldownMs 是 v0.1 的配置名；v0.2 起同时约束解锁与锁定，
      // 保持旧字段名以免已有 lanBridge.json 失效。
      const cooldown = state.config && Number(state.config.unlockCooldownMs);
      if (Number.isFinite(cooldown) && cooldown > 0) {
        const elapsed = Date.now() - state.lastActionAt;
        if (elapsed < cooldown) {
          statusCode = 429;
          return sendJson(res, statusCode, {
            ok: false,
            error: "too_frequent",
            message: "操作请求过于频繁，请稍后再试。",
            retryAfterMs: cooldown - elapsed,
          });
        }
      }
      state.lastActionAt = Date.now();
      const result = doUnlock();
      statusCode = result.status;
      return sendJson(res, statusCode, result.body);
    }

    if (pathname === "/api/v1/lock" || pathname === "/api/lock") {
      if (req.method !== "POST") {
        statusCode = 405;
        return sendJson(res, statusCode, { ok: false, error: "method_not_allowed" });
      }
      const cooldown = state.config && Number(state.config.unlockCooldownMs);
      if (Number.isFinite(cooldown) && cooldown > 0) {
        const elapsed = Date.now() - state.lastActionAt;
        if (elapsed < cooldown) {
          statusCode = 429;
          return sendJson(res, statusCode, {
            ok: false,
            error: "too_frequent",
            message: "操作请求过于频繁，请稍后再试。",
            retryAfterMs: cooldown - elapsed,
          });
        }
      }
      state.lastActionAt = Date.now();
      const result = doLock();
      statusCode = result.status;
      return sendJson(res, statusCode, result.body);
    }

    statusCode = 404;
    return sendJson(res, statusCode, { ok: false, error: "not_found", message: "接口不存在。" });
  } catch (err) {
    statusCode = 500;
    logError(`Request failed: ${req.method} ${pathname}`, err);
    try {
      return sendJson(res, statusCode, {
        ok: false,
        error: "internal",
        message: "内部错误：" + (err && err.message ? err.message : String(err)),
      });
    } catch {
      // response already sent
    }
  } finally {
    log(
      `${req.method} ${pathname} ${statusCode} ${ip || "-"} ${Date.now() - started}ms`
    );
  }
}

function listenHttp() {
  return new Promise((resolve, reject) => {
    const server = http.createServer((req, res) => {
      Promise.resolve(handleRequest(req, res)).catch((err) => {
        logError("Unhandled request error", err);
        try {
          res.writeHead(500, { "Content-Type": "application/json; charset=utf-8" });
          res.end(JSON.stringify({ ok: false, error: "internal" }));
        } catch {
          // ignore
        }
      });
    });

    server.headersTimeout = 10 * 1000;
    server.requestTimeout = 15 * 1000;
    server.keepAliveTimeout = 5 * 1000;

    server.on("error", (err) => {
      logError(`HTTP server error on port ${state.config.port}`, err);
      reject(err);
    });

    server.listen(state.config.port, "0.0.0.0", () => {
      state.server = server;
      const addr = server.address();
      state.httpPort = addr && typeof addr === "object" ? addr.port : state.config.port;
      log(`HTTP listening on 0.0.0.0:${state.httpPort}`);
      try {
        server.unref();
      } catch {
        // ignore
      }
      resolve(state.httpPort);
    });
  });
}

function listenDiscovery() {
  return new Promise((resolve) => {
    const socket = dgram.createSocket({ type: "udp4", reuseAddr: true });

    socket.on("error", (err) => {
      logWarn(`UDP discovery error: ${err && err.message}`);
      try {
        socket.close();
      } catch {
        // ignore
      }
      state.discovery = null;
      resolve(0);
    });

    socket.on("message", (msg, rinfo) => {
      if (msg.toString("utf8").trim() !== DISCOVERY_MAGIC) return;
      const reply = Buffer.from(
        JSON.stringify({
          service: SERVICE,
          version: VERSION,
          name: os.hostname(),
          port: state.httpPort || state.config.port,
          timestamp: new Date().toISOString(),
        }),
        "utf8"
      );
      socket.send(reply, rinfo.port, rinfo.address, (err) => {
        if (err) logWarn(`Discovery reply failed: ${err.message}`);
      });
    });

    socket.bind(state.config.discoveryPort, "0.0.0.0", () => {
      try {
        socket.setBroadcast(true);
      } catch {
        // ignore
      }
      const addr = socket.address();
      state.discoveryPort = addr && typeof addr === "object" ? addr.port : state.config.discoveryPort;
      state.discovery = socket;
      log(`UDP discovery listening on 0.0.0.0:${state.discoveryPort}`);
      try {
        socket.unref();
      } catch {
        // ignore
      }
      resolve(state.discoveryPort);
    });
  });
}

// ---------------------------------------------------------------------------
// 生命周期
// ---------------------------------------------------------------------------

async function start() {
  if (state.server) {
    return { port: state.httpPort, discoveryPort: state.discoveryPort };
  }
  if (!state.config) state.config = loadConfig();
  if (!state.config.enabled) {
    log("Bridge disabled by config; HTTP server not started");
    return { port: 0, discoveryPort: 0 };
  }
  await listenHttp();
  if (state.config.discovery) {
    await listenDiscovery();
  }
  log(
    `Ready. service=${SERVICE} version=${VERSION} port=${state.httpPort} ` +
      `discovery=${state.discoveryPort || "off"} ` +
      `auth=${state.config.auth === false ? "off" : "on"} tokenFile=${state.configPath}`
  );
  return { port: state.httpPort, discoveryPort: state.discoveryPort };
}

async function stop() {
  const tasks = [];
  if (state.server) {
    const server = state.server;
    state.server = null;
    tasks.push(
      new Promise((resolve) => {
        try {
          server.close(() => resolve());
        } catch {
          resolve();
        }
      })
    );
  }
  if (state.discovery) {
    const socket = state.discovery;
    state.discovery = null;
    tasks.push(
      new Promise((resolve) => {
        try {
          socket.close(() => resolve());
        } catch {
          resolve();
        }
      })
    );
  }
  state.httpPort = 0;
  state.discoveryPort = 0;
  await Promise.all(tasks);
}

function bootstrap() {
  if (state.bootstrapped) return;
  state.bootstrapped = true;

  const isTest = process.env.LAN_BRIDGE_TEST === "1";
  state.configPath =
    process.env.LAN_BRIDGE_CONFIG || path.join(resolveAuraDir(), "lanBridge.json");
  state.config = loadConfig();

  if (isTest) {
    log(`Test mode: config=${state.configPath}, port=${state.config.port}`);
    return;
  }

  if (!state.config.enabled) {
    log("Bridge disabled by config; hook loaded but inactive");
    return;
  }

  if (!patchWindowHookManager()) {
    logWarn(
      "WindowHooksManager not found during bootstrap. " +
        "The HTTP server will still start, but central capture may fail."
    );
  }

  start().catch((err) => {
    logError("Failed to start bridge", err);
  });
}

// 调试/测试导出
module.exports = {
  VERSION,
  SERVICE,
  attach: attachCentral,
  resolveController,
  isLocked,
  start,
  stop,
  randomToken,
  getConfigPath: () => state.configPath,
  _state: state,
};

// 被 HugoAura 的 windowHooksManager require 时自动启动
bootstrap();
