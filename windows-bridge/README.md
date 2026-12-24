# Windows Bridge · Aura LAN Bridge v0.1

这是配合 **HugoAura-Enhanced** 的 Windows 端局域网解锁桥。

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

安装后必须**重启希沃管家**（或重启 HugoAura 注入的进程），因为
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
| `unlockCooldownMs` | 解锁冷却，毫秒 |
| `logToFile` | 是否写 `logs/lanBridge.log` |

修改配置后重启希沃管家生效。

### 关闭令牌鉴权（可选）

把 `lanBridge.json` 的 `"auth"` 改成 `false`，重启希沃管家；安卓端令牌可以留空。
也可以用安装器：

```powershell
.\install.ps1 -SkipHookCopy -NoAuth
```

关闭鉴权后，**同一局域网内任何设备都可以解锁**，仅剩 `lanOnly` 私有网段限制。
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

HugoAura 的 `resources/aura/init/main/windowHooksManager.js` 会：

```js
const files = fs.readdirSync(hooksPath);
files.forEach((file) => {
  if (!file.endsWith(".js")) return;
  const hook = require(path.join(hooksPath, file));
  ...
});
```

因此 `lanBridge.js` 被 require 时会执行 `bootstrap()`：

1. 读取/创建 `lanBridge.json`；
2. 启动 HTTP 服务（`0.0.0.0:18923`）和 UDP 发现（`18924`）；
3. 通过 `module.parent` 找到 `WindowHooksManager`，patch
   `prototype.initHookForWindow`；
4. 第一个窗口创建时捕获 `central`，解析模块 33；
5. 收到解锁请求后调用 `stopLockTask({ actionOperator: 1, operationLogId: "0" })`。

模块 33 定位顺序：

1. `resolveModule(central, 33)`；
2. 如果失败，用 `resolveByScan` 按工厂源码中的
   `unlockStreamControl` / `lockStreamControl` 特征扫描；
3. 校验实例具有 `stopLockTask` / `startLockTask` / `unlockAction`。

全程 fail-soft：找不到控制器不会崩溃，只会让 `/api/v1/unlock` 返回 503。

## 火绒 / 希沃文件保护导致 Access denied

如果安装时报：

```
Copy-Item : 对路径“...\hooks\lanBridge.js”的访问被拒绝
```

即使 PowerShell 是管理员，这也可能是 **火绒安全软件** 或希沃的文件保护驱动
在拦截对 `Program Files` 的写入（常见现象：可以创建空文件，但不能写入内容/删除）。

安装脚本现在会自动兜底：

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

## 手动验证（在 Windows 本机）

先看健康检查（不需要 token）：

```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:18923/health"
```

再查状态（把 `<token>` 换成 `lanBridge.json` 里的 token）：

```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:18923/api/v1/status" `
  -Headers @{ "X-Aura-Token" = "<token>" }
```

锁屏后手动解锁：

```powershell
Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:18923/api/v1/unlock" `
  -Headers @{ "X-Aura-Token" = "<token>" }
```

如果 `controllerReady` 为 `false`，查看
`Documents\HugoAura\logs\lanBridge.log`，应能看到：

```
WindowHooksManager patched; waiting for main-process central
Lock controller attached (module 33)
```

## HTTP API

详见 [../docs/PROTOCOL.md](../docs/PROTOCOL.md)。

- `GET /health`（无鉴权）
- `GET /api/v1/status`
- `GET|POST /api/v1/ping`
- `POST /api/v1/unlock`
- `POST /api/v1/lock`（v0.1 固定 501）

除 `/health` 外都需要：

```
X-Aura-Token: <token>
```

或：

```
Authorization: Bearer <token>
```

## 测试

```bash
cd windows-bridge
node --test test/
```

不需要 Electron / Windows；测试用假 `central` 和假锁屏控制器模拟模块 33。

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

- 经验证：希沃管家 `1.6.7.4018` + HugoAura-Enhanced `v0.3.1`（安装日志）。
- 希沃管家内嵌的 Electron/Node 版本可能较老，桥**不使用**
  `Buffer.toString("base64url")`（Node 15+ 才有），兼容 Node 12/14。
- 不同版本模块编号可能漂移；桥自带特征扫描兜底。
- HugoAura 更新可能覆盖 `aura/mainProcess/hooks/`，重新运行安装脚本即可。
- 桥不修改 `app.asar`，不修改 HugoAura 的 `config.json`，只新增
  `lanBridge.js` 和一个独立的 `lanBridge.json`。
