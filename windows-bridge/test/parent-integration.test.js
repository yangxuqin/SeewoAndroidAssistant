"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { spawnSync } = require("node:child_process");

/**
 * 验证真正的生产路径：
 *   windowHooksManager.loadHooks() require lanBridge.js
 *   -> lanBridge 通过 module.parent 找到 WindowHooksManager
 *   -> patch initHookForWindow
 *   -> 第一个窗口创建时拿到 central，解锁控制器可用
 */
test("lanBridge patches WindowHooksManager and captures central", () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "aura-parent-"));
  const configPath = path.join(tmpDir, "lanBridge.json");
  const bridgePath = path.resolve(__dirname, "../lanBridge.js");

  fs.writeFileSync(
    configPath,
    JSON.stringify(
      {
        enabled: true,
        port: 0,
        discovery: false,
        discoveryPort: 0,
        token: "parent-test-token-123",
        lanOnly: false,
        unlockCooldownMs: 0,
        logToFile: false,
      },
      null,
      2
    )
  );

  // 这个文件模拟 HugoAura 的 windowHooksManager.js。
  // lanBridge 被它 require 时，module.parent 就是它。
  const fakeManagerPath = path.join(tmpDir, "fakeManager.js");
  fs.writeFileSync(
    fakeManagerPath,
    `
"use strict";
class WindowHooksManager {
  loadHooks() {
    this.bridge = require(${JSON.stringify(bridgePath)});
    return this.bridge;
  }
  initHookForWindow(windowName, centralIns, appIns, browserWindowIns) {
    if (windowName !== "screenLock_0") throw new Error("wrong windowName: " + windowName);
    if (typeof centralIns !== "function") throw new Error("central was not passed");
    return "original-called";
  }
}
module.exports = WindowHooksManager;
`
  );

  const runnerPath = path.join(tmpDir, "runner.js");
  fs.writeFileSync(
    runnerPath,
    `
"use strict";
const http = require("http");
const Manager = require(${JSON.stringify(fakeManagerPath)});

const mgr = new Manager();
const bridge = mgr.loadHooks();

let unlocked = 0;
const fakeController = {
  message: { operationLogId: "0", screenLockStatus: 1 },
  windows: ["screenLock_0"],
  stopLockTask(arg) {
    unlocked += 1;
    if (!arg || arg.actionOperator !== 1) throw new Error("wrong actionOperator");
    this.message = null;
    this.windows = [];
  },
  unlockAction(op = 1) {
    this.stopLockTask({ actionOperator: op, operationLogId: "0" });
  },
  startLockTask(manual) {
    if (manual !== true) throw new Error("wrong lock argument: " + manual);
    this.message = { operationLogId: "0", screenLockStatus: 1 };
    this.windows = ["screenLock_0"];
  },
};

const central = (id) => (id === 33 ? fakeController : undefined);

const originalResult = mgr.initHookForWindow("screenLock_0", central, {}, {});
if (originalResult !== "original-called") {
  console.error("original initHookForWindow was not called");
  process.exit(1);
}

function request(port, method, urlPath, token) {
  return new Promise((resolve, reject) => {
    const req = http.request(
      {
        host: "127.0.0.1",
        port,
        path: urlPath,
        method,
        headers: token ? { "X-Aura-Token": token } : {},
      },
      (res) => {
        let data = "";
        res.on("data", (c) => (data += c));
        res.on("end", () => resolve({ status: res.statusCode, body: data }));
      }
    );
    req.on("error", reject);
    req.end();
  });
}

async function main() {
  const deadline = Date.now() + 8000;
  while (!bridge._state.httpPort && Date.now() < deadline) {
    await new Promise((r) => setTimeout(r, 50));
  }
  const port = bridge._state.httpPort;
  if (!port) throw new Error("bridge HTTP server did not start");

  const status = await request(port, "GET", "/api/v1/status", "parent-test-token-123");
  const parsed = JSON.parse(status.body);
  if (status.status !== 200 || parsed.controllerReady !== true || parsed.locked !== true) {
    throw new Error("unexpected status: " + status.body);
  }

  const unlock = await request(port, "POST", "/api/v1/unlock", "parent-test-token-123");
  if (unlock.status !== 200 || unlocked !== 1) {
    throw new Error("unlock failed: " + unlock.body + " calls=" + unlocked);
  }

  const lock = await request(port, "POST", "/api/v1/lock", "parent-test-token-123");
  const lockedStatus = JSON.parse(lock.body);
  if (lock.status !== 200 || lockedStatus.locked !== true) {
    throw new Error("lock failed: " + lock.body);
  }

  const afterLock = await request(port, "GET", "/api/v1/status", "parent-test-token-123");
  const parsedAfterLock = JSON.parse(afterLock.body);
  if (afterLock.status !== 200 || parsedAfterLock.locked !== true) {
    throw new Error("lock did not restore locked state: " + afterLock.body);
  }

  console.log("PARENT-OK");
  process.exit(0);
}

main().catch((err) => {
  console.error(err && err.stack ? err.stack : err);
  process.exit(1);
});
`
  );

  const result = spawnSync(process.execPath, [runnerPath], {
    env: { ...process.env, LAN_BRIDGE_CONFIG: configPath },
    encoding: "utf8",
    timeout: 15000,
  });

  assert.equal(result.status, 0, `child failed:\n${result.stdout}\n${result.stderr}`);
  assert.match(result.stdout, /PARENT-OK/);
});
