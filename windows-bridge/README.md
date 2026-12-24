# Windows Bridge · Aura LAN Bridge v0.2.1

这是配合 **HugoAura-Enhanced** 的 Windows 端局域网解锁 / 锁定桥。

## 文件

| 文件 | 作用 |
|---|---|
| `lanBridge.js` | 核心单文件。放入 HugoAura 的 `mainProcess/hooks/` 后自动加载 |
| `install.ps1` | 自动查找希沃管家、复制钩子、写 token、开防火墙、重启 |
| `uninstall.ps1` | 移除钩子、防火墙规则，可选清除配置/日志 |
| `test/` | Node 自动化测试（Linux/macOS/Windows 均可运行） |

## 安装

管理员 PowerShell：

```powershell
cd windows-bridge
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

常用参数：

```powershell
# 指定希沃管家 resources 目录（自动查找失败时）
.\install.ps1 -SeewoResources "C:\Program Files (x86)\Seewo\SeewoService\SeewoService_1.6.7.4018\SeewoServiceAssistant\resources"

# 指定端口 / 固定 token
.\install.ps1 -Port 18923 -DiscoveryPort 18924 -Token "my-own-token-123456"

# 只复制文件，不重启、不开防火墙
.\install.ps1 -NoRestart -NoFirewall

# 指定 HugoAura 数据目录（默认会写所有用户的 Documents\HugoAura）
.\install.ps1 -HugoAuraDir "C:\Users\seewo\Documents\HugoAura"
```

安装或更新后必须**重启希沃管家**（或重启 HugoAura 注入的进程），因为
`windowHooksManager.loadHooks()` 只在启动时扫描 hooks 目录。

## 配置文件

路径：`C:\Users\<用户>\Documents\HugoAura\lanBridge.json`

```json
{
  "enabled": true,
  "port": 18923,
  "discovery": true,
  "discoveryPort": 18924,
  "token": "xxxxxxxxxxxxxxxxxxxxxxxx",
  "auth": true,
  "lanOnly": true,
  "unlockCooldownMs": 800,
  "logToFile": true
}
```

| 字段 | 说明 |
|---|---|
| `enabled` | false 时桥不启动 HTTP 服务 |
| `port` | HTTP 端口，默认 18923 |
| `discovery` | 是否开启 UDP 发现 |
| `discoveryPort` | UDP 发现端口，默认 18924 |
| `token` | 访问令牌；`auth: true` 时安卓端需填写 |
| `auth` | `true`（默认）要求 token；`false` 时局域网内免令牌 |
| `lanOnly` | 只允许私有网段访问 |
| `unlockCooldownMs` | 解锁和锁定共用的动作冷却，毫秒；字段名为兼容 v0.1 保留 |
| `logToFile` | 是否写 `logs/lanBridge.log` |

修改配置后重启希沃管家生效。

### 关闭令牌鉴权（可选）

把 `lanBridge.json` 的 `"auth"` 改成 `false`，重启希沃管家；安卓端令牌可以留空。
也可以用安装器：

```powershell
.\install.ps1 -SkipHookCopy -NoAuth
```

关闭鉴权后，**同一局域网内任何设备都可以解锁或锁定**，仅剩 `lanOnly` 私有网段限制。
确认网络可信再使用；想恢复时把 `"auth"` 改回 `true`，重启管家，并在安卓端填回 token。

> **多用户提示**：安装脚本会扫描 `C:\Users\*\Documents\HugoAura`，给每个已存在的
> 目录写配置。请使用**希沃管家实际运行账户**下的那个 token（通常是
> `C:\Users\seewo\Documents\HugoAura\lanBridge.json`）。
>
> **校园网/公网地址段**：如果手机和电脑都在同一个局域网，但 IP 不是
> `10/172.16-31/192.168` 段，`lanOnly: true` 会返回 403。确认网络安全后，
> 可把 `lanOnly` 改为 `false`（风险自负）。

## 日志

```
C:\Users\<用户>\Documents\HugoAura\logs\lanBridge.log
```

超过 2 MB 会轮转为 `lanBridge.log.old`。日志包含请求方法、路径、状态码、
来源 IP、耗时；**不会打印完整 token**。

## 工作原理

HugoAura 的 `resources/aura/init/main/windowHooksManager.js` 会读取
`resources/aura/mainProcess/hooks/` 下所有 `.js` 并 `require`，因此
`lanBridge.js` 被 require 时会执行 `bootstrap()`：

1. 读取/创建 `lanBridge.json`；
2. 启动 HTTP 服务（`0.0.0.0:18923`）和 UDP 发现（`18924`）；
3. 通过 `module.parent` 与 `require.cache` 找到 `WindowHooksManager`，
   patch `prototype.initHookForWindow`；
4. 第一个窗口创建时捕获 `central`，解析模块 33；
5. 收到请求后调用控制器自己的方法：
   - 解锁：`stopLockTask({ actionOperator: 1, operationLogId: "0" })`；
   - 锁定：`startLockTask(true)`。

### 为什么锁定是 `startLockTask(true)`

从本机安装的希沃管家 `1.6.7.4018` 的 `app.asar` 中模块 33 可确认：

- `userLock()` 直接执行 `this.startLockTask(true)`；
- 云端锁屏消息路径执行 `this.startLockTask(false, e.data)`；
- `startLockTask(e, t)` 最后读取 `this.message.operationLogId`。无参调用时
  `this.message` 为 undefined，会抛 TypeError，不能使用。

所以桥调用 `startLockTask(true)`，由希沃控制器创建 `screenLock_*` 全屏窗口、
入队锁屏任务并上报 `operationLogId: "0"` 的锁屏回执。它不依赖云连接，也不经过
HugoAura 的 `lockScreenInterceptor`（该钩子包装 `onMessage`，新版还包装
`userLock`；本机 0.3.x 版本的注释明确说明直接 `startLockTask` 的手动锁屏不受影响）。

模块 33 定位顺序：

1. `resolveModule(central, 33)`；
2. 如果失败，用 `resolveByScan` 按工厂源码中的
   `unlockStreamControl` / `lockStreamControl` 特征扫描；
3. 校验实例具有 `stopLockTask` / `startLockTask` / `unlockAction`。

全程 fail-soft：找不到控制器不会崩溃，只会让 `/api/v1/unlock` 和
`/api/v1/lock` 返回 503。

## HTTP API

详见 [../docs/PROTOCOL.md](../docs/PROTOCOL.md)。

- `GET /health`（无鉴权）
- `GET /api/v1/status`
- `GET|POST /api/v1/ping`
- `POST /api/v1/unlock`
- `POST /api/v1/lock`

除 `/health` 外都需要：

```
X-Aura-Token: <token>
```

或：

```
Authorization: Bearer <token>
```

解锁和锁定共用 `unlockCooldownMs`（默认 800ms）冷却，v0.2 的响应：
解锁成功为 `unlocked` / `unlock_sent`；锁定成功为 `locked` / `lock_sent`；
未锁屏解锁为 409 `not_locked`，已锁屏再锁定为 409 `already_locked`。

## 手动验证（在 Windows 本机）

先看健康检查（不需要 token）：

```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:18923/health"
```

再查状态（把 `<token>` 换成 `lanBridge.json` 里的 token；若 `auth:false` 可省略）：

```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:18923/api/v1/status" `
  -Headers @{ "X-Aura-Token" = "<token>" }
```

锁屏后手动解锁：

```powershell
Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:18923/api/v1/unlock" `
  -Headers @{ "X-Aura-Token" = "<token>" }
```

主动锁定（会真的锁住本机屏幕，请先保存工作）：

```powershell
Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:18923/api/v1/lock" `
  -Headers @{ "X-Aura-Token" = "<token>" }
```

如果 `controllerReady` 为 `false`，查看
`Documents\HugoAura\logs\lanBridge.log`，应能看到：

```
WindowHooksManager patched; waiting for main-process central
Lock controller attached (module 33)
```

## 升级与文件保护（v0.2.1）

- 安装脚本保存为带 BOM 的 UTF-8，Windows PowerShell 5.1 可直接解析；
- 旧 `lanBridge.js` 若是硬链接，脚本会优先通过另一个可写 backing 就地更新，不产生重复钩子；
- 无法删除受保护旧钩子时，先把旧 backing 改为无害模块，再安装新钩子，避免两个桥争抢 18923 端口；
- 会清理 `lanBridge_*.js` 中仍在工作的旧桥副本；
- 重启时先等待 `SeewoCoreService` 自动拉起新进程，不会额外手工启动第二个实例。

## 火绒 / 希沃文件保护导致 Access denied

如果安装时报：

```
Copy-Item : 对路径“...\hooks\lanBridge.js”的访问被拒绝
```

即使 PowerShell 是管理员，这也可能是 **火绒安全软件** 或希沃的文件保护驱动
在拦截对 `Program Files` 的写入（常见现象：可以创建空文件，但不能写入内容/删除）。

安装脚本会自动兜底：

1. 先尝试普通复制；
2. 被拦截时，把 `lanBridge.js` 写到可写目录
   （`C:\ProgramData\AuraBridge\lanBridge.hook.js`，失败则用当前用户的
   `Documents\HugoAura\lanBridge.hook.js`）；
3. 在 hooks 目录创建指向该文件的**硬链接** `lanBridge.js`。

硬链接模式下，**不要删除/移动 backing 文件**，否则钩子失效。

如果硬链接也被拦截，按提示二选一：

- 火绒 → 防护中心 → 系统防护 → 临时关闭“文件实时监控/自我保护”，
  或把 `...\resources\aura\mainProcess\hooks` 加入信任区；
- 用资源管理器手动把 `lanBridge.js` 复制进 hooks 目录，然后运行：

```powershell
.\install.ps1 -SkipHookCopy
```

安装完成后重新开启火绒防护。卸载时如果删除被拦截，同样需要临时关闭保护。

## 测试

```bash
cd windows-bridge
npm test
# 或显式指定文件（Node 24 不再接受目录参数）
node --test test/bridge.test.js test/config-bom.test.js test/parent-integration.test.js
```

不需要 Electron / Windows；测试用假 `central` 和假锁屏控制器模拟模块 33。
v0.2 共 18 项全部通过，覆盖健康检查、鉴权限流、状态、解锁、锁定
（假控制器按真实签名要求 `startLockTask(true)`）、409 状态、UDP 发现，以及
`WindowHooksManager` → require 桥 → 捕获 central → 解锁 → 锁定 → 再查询状态的
生产路径。自动化测试不能替代真实希沃锁屏验证。

## 卸载

管理员 PowerShell：

```powershell
.\uninstall.ps1
```

额外清除 token / 日志：

```powershell
.\uninstall.ps1 -Purge
```

卸载后重启希沃管家。

## 兼容性说明

- 解锁路径沿用 v0.1 在希沃管家 `1.6.7.4018` + HugoAura-Enhanced `v0.3.1` 上的实现；
- v0.2 的 `startLockTask(true)` 签名由本机 `1.6.7.4018` 的 `app.asar` 模块 33 代码确认；
- 希沃管家内嵌的 Electron/Node 版本可能较老，桥不使用
  `Buffer.toString("base64url")`（Node 15+ 才有），兼容 Node 12/14；
- 不同版本模块编号可能漂移；桥自带特征扫描兜底；
- HugoAura 更新可能覆盖 `aura/mainProcess/hooks/`，重新运行安装脚本即可；
- 桥不修改 `app.asar`，不修改 HugoAura 的 `config.json`，只新增
  `lanBridge.js` 和一个独立的 `lanBridge.json`。
