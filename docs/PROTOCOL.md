# Aura LAN Bridge Protocol v0.1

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

- 第 1-4 次：`401 unauthorized`
- 同一来源 IP 连续 5 次失败后：`429 rate_limited`，封禁 30 秒

---

## GET /health

无需鉴权，用于确认服务是否启动。

```json
{
  "ok": true,
  "service": "seewo-aura-bridge",
  "version": "0.1.0",
  "timestamp": "2026-12-13T12:00:00.000Z"
}
```

---

## GET /api/v1/status

需要鉴权。

```json
{
  "ok": true,
  "service": "seewo-aura-bridge",
  "version": "0.1.0",
  "locked": true,
  "controllerReady": true,
  "hugoAuraVersion": "v0.3.1",
  "deviceName": "SEEWO-PC",
  "addresses": ["192.168.1.100"],
  "port": 18923,
  "uptimeSec": 128,
  "timestamp": "2026-12-13T12:00:00.000Z"
}
```

| 字段 | 说明 |
|---|---|
| `locked` | 当前是否检测到希沃锁屏 |
| `controllerReady` | 是否找到模块 33 锁屏控制器 |
| `hugoAuraVersion` | HugoAura 版本（拿不到时为 null） |
| `addresses` | 本机私有 IPv4 地址 |
| `port` | 实际 HTTP 端口 |

即使 `controllerReady` 为 false，也会返回 200；客户端应据此提示用户重启希沃管家。

---

## POST /api/v1/unlock

需要鉴权。请求体可以为空，桥会读取并丢弃（上限 64 KB）。

成功：

```json
{
  "ok": true,
  "locked": false,
  "message": "unlocked",
  "timestamp": "2026-12-13T12:00:00.000Z"
}
```

`message` 可能为 `unlocked` 或 `unlock_sent`（调用后仍检测到锁屏时）。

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

v0.1 未实现，固定返回 `501`：

```json
{
  "ok": false,
  "error": "not_implemented",
  "message": "v0.1 仅实现解锁，锁屏将在后续版本提供。"
}
```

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
  "version": "0.1.0",
  "name": "SEEWO-PC",
  "port": 18923,
  "timestamp": "2026-12-13T12:00:00.000Z"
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
- 不要把 18923/18924 映射到公网；
- 定期更换 `lanBridge.json` 的 token 并重启希沃管家；
- 不使用时把 `enabled` 设为 false 或卸载桥；
- v0.1 无 TLS，token 在局域网内以明文传输，请自行评估风险。
