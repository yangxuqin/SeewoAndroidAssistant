"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const http = require("node:http");
const dgram = require("node:dgram");

const TOKEN = "test-token-1234567890";
const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "aura-bridge-"));
const configPath = path.join(tmpDir, "lanBridge.json");

fs.writeFileSync(
  configPath,
  JSON.stringify(
    {
      enabled: true,
      port: 0,
      discovery: true,
      discoveryPort: 0,
      token: TOKEN,
      lanOnly: false,
      unlockCooldownMs: 0,
      logToFile: false,
    },
    null,
    2
  )
);

process.env.LAN_BRIDGE_TEST = "1";
process.env.LAN_BRIDGE_CONFIG = configPath;

const bridge = require("../lanBridge");

const calls = [];
const lockCalls = [];
const fakeController = {
  message: { operationLogId: "0", screenLockStatus: 1 },
  windows: ["screenLock_0"],
  stopLockTask(arg) {
    calls.push(arg);
    this.message = null;
    this.windows = [];
  },
  unlockAction(op = 1) {
    this.stopLockTask({ actionOperator: op, operationLogId: "0" });
  },
  startLockTask(manual) {
    // 与希沃管家 1.6.7.4018 的模块 33 一致：本地锁屏必须传 true。
    if (manual !== true) throw new Error("startLockTask requires true");
    lockCalls.push(manual);
    this.message = { operationLogId: "0", screenLockStatus: 1 };
    this.windows = ["screenLock_0"];
  },
};

const central = (id) => (id === 33 ? fakeController : undefined);

function request(port, method, requestPath, token) {
  return new Promise((resolve, reject) => {
    const headers = {};
    if (token) headers["X-Aura-Token"] = token;
    const req = http.request(
      { host: "127.0.0.1", port, path: requestPath, method, headers },
      (res) => {
        let data = "";
        res.on("data", (chunk) => {
          data += chunk;
        });
        res.on("end", () => {
          let body = null;
          try {
            body = JSON.parse(data);
          } catch {
            body = data;
          }
          resolve({ status: res.statusCode, body });
        });
      }
    );
    req.on("error", reject);
    req.end();
  });
}

function discover(port, timeoutMs = 1200) {
  return new Promise((resolve) => {
    const socket = dgram.createSocket("udp4");
    const replies = [];
    const timer = setTimeout(() => {
      try {
        socket.close();
      } catch {
        // ignore
      }
      resolve(replies);
    }, timeoutMs);

    socket.on("message", (msg, rinfo) => {
      try {
        replies.push({ body: JSON.parse(msg.toString("utf8")), from: rinfo.address });
      } catch {
        // ignore
      }
    });
    socket.bind(0, "0.0.0.0", () => {
      try {
        socket.setBroadcast(true);
      } catch {
        // ignore
      }
      socket.send(Buffer.from("AURA_DISCOVER_V1"), port, "127.0.0.1");
    });
    socket.on("error", () => {
      clearTimeout(timer);
      resolve(replies);
    });
  });
}

test("Aura LAN Bridge v0.2", async (t) => {
  let target = null;

  await t.test("starts HTTP and UDP discovery", async () => {
    bridge.attach(central);
    target = await bridge.start();
    assert.ok(target.port > 0, "HTTP port should be assigned");
    assert.ok(target.discoveryPort > 0, "discovery port should be assigned");
    assert.equal(bridge.getConfigPath(), configPath);
  });

  await t.test("random token is URL-safe and Node-14 compatible", () => {
    const token = bridge.randomToken();
    assert.match(token, /^[A-Za-z0-9_-]{20,}$/);
    assert.equal(token.includes("="), false);
  });

  await t.test("health is public", async () => {
    const res = await request(target.port, "GET", "/health");
    assert.equal(res.status, 200);
    assert.equal(res.body.ok, true);
    assert.equal(res.body.service, "seewo-aura-bridge");
    assert.equal(res.body.version, "0.2.1");
  });

  await t.test("status requires token", async () => {
    const res = await request(target.port, "GET", "/api/v1/status");
    assert.equal(res.status, 401);
    assert.equal(res.body.error, "unauthorized");
  });

  await t.test("status reports locked with valid token", async () => {
    const res = await request(target.port, "GET", "/api/v1/status", TOKEN);
    assert.equal(res.status, 200);
    assert.equal(res.body.ok, true);
    assert.equal(res.body.locked, true);
    assert.equal(res.body.controllerReady, true);
    assert.equal(res.body.auth, true);
    assert.equal(res.body.port, target.port);
  });

  await t.test("auth can be disabled for LAN-only use", async () => {
    bridge._state.config.auth = false;
    const res = await request(target.port, "GET", "/api/v1/status");
    assert.equal(res.status, 200);
    assert.equal(res.body.ok, true);
    assert.equal(res.body.auth, false);
    bridge._state.config.auth = true;
  });

  await t.test("ping works", async () => {
    const res = await request(target.port, "GET", "/api/v1/ping", TOKEN);
    assert.equal(res.status, 200);
    assert.equal(res.body.pong, true);
  });

  await t.test("unlock calls module 33 stopLockTask with actionOperator 1", async () => {
    const before = calls.length;
    const res = await request(target.port, "POST", "/api/v1/unlock", TOKEN);
    assert.equal(res.status, 200);
    assert.equal(res.body.ok, true);
    assert.equal(res.body.locked, false);
    assert.equal(calls.length, before + 1);
    assert.equal(calls[calls.length - 1].actionOperator, 1);
    assert.equal(calls[calls.length - 1].operationLogId, "0");
  });

  await t.test("unlock returns 409 when already unlocked", async () => {
    const res = await request(target.port, "POST", "/api/v1/unlock", TOKEN);
    assert.equal(res.status, 409);
    assert.equal(res.body.error, "not_locked");
  });

  await t.test("lock calls module 33 startLockTask(true)", async () => {
    const before = lockCalls.length;
    const res = await request(target.port, "POST", "/api/v1/lock", TOKEN);
    assert.equal(res.status, 200);
    assert.equal(res.body.ok, true);
    assert.equal(res.body.locked, true);
    assert.equal(res.body.message, "locked");
    assert.equal(lockCalls.length, before + 1);
    assert.equal(lockCalls[lockCalls.length - 1], true);
  });

  await t.test("lock returns 409 when already locked", async () => {
    const res = await request(target.port, "POST", "/api/v1/lock", TOKEN);
    assert.equal(res.status, 409);
    assert.equal(res.body.error, "already_locked");
    assert.equal(res.body.locked, true);
  });

  await t.test("unlock works again after remote lock", async () => {
    const before = calls.length;
    const res = await request(target.port, "POST", "/api/v1/unlock", TOKEN);
    assert.equal(res.status, 200);
    assert.equal(res.body.ok, true);
    assert.equal(res.body.locked, false);
    assert.equal(calls.length, before + 1);
    assert.equal(fakeController.message, null);
  });

  await t.test("UDP discovery replies with service info", async () => {
    const replies = await discover(target.discoveryPort);
    assert.ok(replies.length >= 1, "expected at least one discovery reply");
    const body = replies[0].body;
    assert.equal(body.service, "seewo-aura-bridge");
    assert.equal(body.version, "0.2.1");
    assert.equal(body.port, target.port);
  });

  await t.test("bad token is rate limited", async () => {
    for (let i = 0; i < 5; i += 1) {
      const res = await request(target.port, "GET", "/api/v1/status", "wrong-token");
      assert.ok(res.status === 401 || res.status === 429);
    }
    const blocked = await request(target.port, "GET", "/api/v1/status", TOKEN);
    assert.equal(blocked.status, 429);
    assert.equal(blocked.body.error, "rate_limited");
  });

  await t.test("stops cleanly", async () => {
    await bridge.stop();
    let failed = false;
    try {
      await request(target.port, "GET", "/health");
    } catch {
      failed = true;
    }
    assert.equal(failed, true);
  });
});
