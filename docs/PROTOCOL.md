# Aura LAN Bridge Protocol v0.2.1

Windows 桥默认监听：

- HTTP：`0.0.0.0:18923`
- UDP 发现：`0.0.0.0:18924`

所有响应为 UTF-8 JSON。除 `/health` 外，所有 `/api/*` 都需要 token。

---

## 鉴权

如果 `lanBridge.json` 里 `"auth": false`，则 `/api/*` 不需要令牌，
`/api/v1/status` 会返回 `"auth": false`。默认 `auth: true`，此时任选一种请求头：

```
X-Aura-Token: <token>
```

```
Authorization: Bearer <token>
```

Token 来自 `Documents\HugoAura\lanBridge.json`。

鉴权失败：

- 第 1-5 次：`401 unauthorized`
- 同一来源 IP 连续 5 次失败后：`429 rate_limited`，封禁 30 秒

---

## GET /health

无需鉴权，用于确认服务是否启动。

```json
{
  "ok": true,
  "service": "seewo-aura-bridge",
  "version": "0.2.1",
  "timestamp": "2026-12-24T12:00:00.000Z"
}
```

---

## GET /api/v1/status

需要鉴权。

```json
{
  "ok": true,
  "service": "seewo-aura-bridge",
  "version": "0.2.1",
  "locked": true,
  "controllerReady": true,
  "hugoAuraVersion": "v0.3.1",
  "deviceName": "SEEWO-PC",
  "addresses": ["192.168.1.100"],
  "port": 18923,
  "uptimeSec": 128,
  "timestamp": "2026-12-24T12:00:00.000Z"
}
```

| 字段 | 说明 |
|---|---|
| `locked` | 当前是否检测到希沃锁屏（`controller.message` 或 `controller.windows` 非空） |
| `controllerReady` | 是否找到模块 33 锁屏控制器 |
| `hugoAuraVersion` | HugoAura 版本（拿不到时为 null） |
| `addresses` | 本机私有 IPv4 地址 |
| `port` | 实际 HTTP 端口 |

即使 `controllerReady` 为 false，也会返回 200；客户端应据此提示用户重启希沃管家。

---

## POST /api/v1/unlock

需要鉴权。请求体可以为空或 `{}`，桥会读取并丢弃（上限 64 KB）。

成功：

```json
{
  "ok": true,
  "locked": false,
  "message": "unlocked",
  "timestamp": "2026-12-24T12:00:00.000Z"
}
```

`message` 可能为 `unlocked` 或 `unlock_sent`（调用后仍检测到锁屏时）。
桥内部调用模块 33：

```js
controller.stopLockTask({ actionOperator: 1, operationLogId: "0" });
```

未锁屏：

- HTTP `409`
- `{"ok":false,"error":"not_locked","message":"当前没有检测到锁屏。","locked":false}`

控制器未就绪：

- HTTP `503`
- `{"ok":false,"error":"controller_not_ready","message":"未找到希沃锁屏控制器..."}`

解锁调用异常：

- HTTP `500`
- `{"ok":false,"error":"unlock_failed","message":"..."}`

请求过于频繁（默认 800ms 冷却）：

- HTTP `429`
- `{"ok":false,"error":"too_frequent","message":"...","retryAfterMs":420}`

---

## POST /api/v1/lock

需要鉴权。请求体可以为空或 `{}`，上限 64 KB。

桥调用模块 33 的本地锁屏分支：

```js
controller.startLockTask(true);
```

在希沃管家 `1.6.7.4018` 中这等价于 `controller.userLock()`；`true` 表示
本地锁屏，`operationLogId` 为 `"0"`。不要改为无参调用，也不要改走
`startLockTask(false, data)` 的云端消息分支。

成功：

```json
{
  "ok": true,
  "locked": true,
  "message": "locked",
  "timestamp": "2026-12-24T12:00:00.000Z"
}
```

若调用返回后控制器尚未报告锁屏，`locked` 为 false，`message` 为
`lock_sent`；客户端可稍后刷新状态。

已经处于锁屏：

- HTTP `409`
- `{"ok":false,"error":"already_locked","message":"当前已经处于锁屏状态。","locked":true}`

控制器未就绪：

- HTTP `503`
- `{"ok":false,"error":"controller_not_ready","message":"未找到希沃锁屏控制器..."}`

锁定调用异常：

- HTTP `500`
- `{"ok":false,"error":"lock_failed","message":"..."}`

### 冷却

解锁和锁定共用同一个冷却时间，默认 `unlockCooldownMs: 800`（保留 v0.1
字段名以兼容已有配置）。冷却期内再请求任一动作都会得到：

- HTTP `429`
- `{"ok":false,"error":"too_frequent","message":"操作请求过于频繁，请稍后再试。","retryAfterMs":420}`

---

## GET|POST /api/v1/ping

需要鉴权。

```json
{"ok":true,"pong":true,"timestamp":"..."}
```

---

## UDP 发现

1. 手机向广播地址 `:18924` 发送 ASCII：

```
AURA_DISCOVER_V1
```

2. 桥向发送方单播回复：

```json
{
  "service": "seewo-aura-bridge",
  "version": "0.2.1",
  "name": "SEEWO-PC",
  "port": 18923,
  "timestamp": "2026-12-24T12:00:00.000Z"
}
```

发现响应**不包含 token**。手机仍需 token 才能调用 API。

建议手机同时向 `255.255.255.255` 和各网卡广播地址发送；超时 1.5-2 秒。

---

## 通用错误

| HTTP | error | 说明 |
|---|---|---|
| 401 | `unauthorized` | token 缺失/错误 |
| 429 | `rate_limited` | 鉴权失败次数过多 |
| 403 | `lan_only` | 来源不是私有网段 |
| 404 | `not_found` | 路径不存在 |
| 405 | `method_not_allowed` | 方法不对 |
| 413 | `body_too_large` | 请求体 > 64 KB |
| 500 | `internal` | 未捕获异常 |

---

## 安全建议

- 只在可信局域网使用；
- 不要把 18923/18924 端口映射到公网；
- 定期更换 `lanBridge.json` 的 token 并重启希沃管家；
- 不使用时把 `enabled` 设为 false 或卸载桥；
- v0.2 仍无 TLS，token 在局域网内以明文传输，请自行评估风险。
