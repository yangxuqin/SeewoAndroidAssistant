# 希沃安卓助手 · Aura 解锁

局域网下用 **安卓手机遥控 Windows 希沃管家解锁**。

本项目不是替代希沃管家，也不是重新实现一套锁屏破解；它作为
[HugoAura-Enhanced](https://github.com/blingbling-bow/HugoAura-Enhanced)
的配套工具，调用 HugoAura 已经接管的希沃锁屏控制器完成解锁。

> **v0.1 只实现解锁。** 锁屏接口保留但返回 `501 not_implemented`。

---

## 1. 组成

```
SeewoAndroidAssistant/
├── windows-bridge/          Windows 端桥（HugoAura 单文件钩子 + 安装脚本）
│   ├── lanBridge.js         核心：局域网 HTTP + UDP 发现 + 解锁
│   ├── install.ps1          安装到希沃管家 resources，写配置，开防火墙
│   ├── uninstall.ps1        卸载
│   └── test/                Node 自动化测试（不需要 Windows）
├── android-app/             Android 遥控端（Kotlin + Jetpack Compose）
│   └── app/                 APK 工程
└── docs/
    └── PROTOCOL.md          HTTP / UDP 协议说明
```

---

## 2. 它是怎么解锁的

希沃管家的锁屏最终由一个主进程单例控制（HugoAura 文档里称为模块 33，
`screenLockController`）。原生“远程解锁指令”的链路是：

```
云端 WebSocket -> 模块 399 -> 模块 33.onMessage
  -> module33.stopLockTask({ actionOperator: 1, operationLogId })
```

HugoAura 会读取 `resources/aura/mainProcess/hooks/` 下的所有 `.js` 并 require。
`lanBridge.js` 因此可以在**不修改 `app.asar`** 的情况下：

1. 启动一个只监听局域网的 HTTP 服务；
2. patch `WindowHooksManager.prototype.initHookForWindow`，在第一个窗口创建时
   拿到希沃管家主进程的 webpack `central`；
3. 通过 `central(33)`（必要时用特征扫描兜底）找到锁屏控制器；
4. 收到安卓端解锁请求时，调用：

```js
controller.stopLockTask({
  actionOperator: 1,
  operationLogId: "0"
});
```

这和希沃原生远程解锁走的是同一条本地链路，所以**不需要密码，也不需要激活码**，
不会截图、不会模拟鼠标键盘，也不会把数据发到云端。

---

## 3. 快速开始

### 3.1 Windows 端

要求：

- Windows 10 / 11；
- 已安装希沃管家（测试版本 `SeewoServiceAssistant 1.6.7.4018`）；
- 已安装 **HugoAura-Enhanced**（测试版本 `v0.3.1` / `v0.3.2`）；
- 安装脚本需要管理员权限（复制到 `Program Files`、创建防火墙规则）。

在 `windows-bridge` 目录打开 **管理员 PowerShell**：

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

脚本会：

- 自动查找 `C:\Program Files (x86)\Seewo\SeewoService\SeewoService_*\SeewoServiceAssistant\resources`；
- 复制 `lanBridge.js` 到 `resources\aura\mainProcess\hooks\`；
- 在 `C:\Users\<用户>\Documents\HugoAura\lanBridge.json` 写入随机 token；
- 创建私有网络下的 TCP `18923` / UDP `18924` 防火墙规则；
- 询问是否重启希沃管家。

如果不想自动重启：

```powershell
.\install.ps1 -NoRestart
```

安装完成后，记下脚本输出的：

- **电脑 IP**（例如 `192.168.1.100`）
- **端口**（默认 `18923`）
- **Token**（`lanBridge.json` 里的 `token`）

健康检查（手机或另一台电脑浏览器）：

```
http://192.168.1.100:18923/health
```

### 3.2 Android 端

用 Android Studio 打开 `android-app`，或命令行构建：

```bash
cd android-app
./gradlew assembleDebug
```

APK 输出：

```
android-app/app/build/outputs/apk/debug/app-debug.apk
```

安装 APK 后：

1. 手机和电脑连同一个 Wi-Fi / 局域网；
2. 点击“扫描”，自动发现桥；或手动填写电脑 IP、端口、Token；
3. “保存并测试”，看到“在线”；
4. 电脑进入希沃锁屏后，点“远程解锁”。

> 如果电脑有多个网卡/IP，优先填写和手机同网段的那个。Windows 上可用
> `ipconfig` 查看。

---

## 4. 安全说明

- 桥默认 `lanOnly: true`，只接受私有网段（10/8、172.16/12、192.168/16、
  CGNAT、IPv6 ULA/link-local）的请求。如果校园网使用公网地址段导致 403，
  确认网络安全后可把 `lanOnly` 改为 `false`（风险自负）。
- 多用户电脑上，安装脚本会给每个 `Documents\HugoAura` 写配置；请使用希沃管家
  实际运行账户下的 token。
- 默认所有 `/api/*` 接口都需要 `X-Aura-Token` 或 `Authorization: Bearer <token>`。
  如果 `lanBridge.json` 里设 `"auth": false`，则局域网内免令牌；此时任何同网段设备
  都能解锁，请只在可信网络使用。
- Token 使用 18 字节随机数（Base64URL），保存在
  `Documents\HugoAura\lanBridge.json`，日志不会打印完整 token。
- 同一 IP 连续 5 次鉴权失败会被封禁 30 秒；解锁默认有 800ms 冷却。
- **HTTP 是明文**，仅用于可信局域网。不要把 `18923/18924` 端口映射到公网，
  不要在公共 Wi-Fi 使用。
- 换 token：编辑 `lanBridge.json` 的 `token`，重启希沃管家。
- 不用的时侯运行 `windows-bridge\uninstall.ps1`，或把 `enabled` 设为 `false`。

---

## 5. v0.1 边界

已实现：

- Android 手机 → Windows 希沃管家，局域网解锁；
- 手动填写 / UDP 广播自动发现；
- Token 鉴权、限流、局域网限制；
- 状态查询（是否锁屏、控制器是否就绪、桥版本）；
- 最近操作记录。

暂不包含：

- 远程锁屏（接口返回 501）；
- 远程关机 / 重启 / 唤醒；
- 截图 / 屏幕共享；
- 多设备管理、账号体系、HTTPS；
- 开机自启（由希沃管家自身启动，桥随 HugoAura 加载）。

---

## 6. 兼容性与故障排查

### `controllerReady: false`

说明桥连上了，但没有找到锁屏控制器。可能原因：

1. **安装/更新后没有重启希沃管家**；
2. HugoAura 没有正常注入（打开 HugoAura 配置页确认）；
3. 希沃管家版本变化导致模块 33 编号/方法名变化。桥会尝试用
   `unlockStreamControl` / `lockStreamControl` 特征扫描兜底；如果仍失败，
   请把 `Documents\HugoAura\logs\lanBridge.log` 和希沃管家日志发到 issue。

### 安装时报 Access denied（火绒 / 希沃文件保护）

即使以管理员运行，火绒或希沃的文件保护也可能拦截对
`resources\aura\mainProcess\hooks` 的写入。安装脚本会自动尝试**硬链接兜底**：
把内容写到可写目录，再在 hooks 目录创建 `lanBridge.js` 硬链接。
如果硬链接也被拦截，按 `windows-bridge/README.md` 的说明临时关闭火绒文件保护，
或手动复制后运行 `install.ps1 -SkipHookCopy`。

### 手机连不上

- 确认手机和电脑在同一网段；
- Windows 防火墙是否允许 TCP 18923 / UDP 18924（脚本会建私有网络规则）；
- 公司/学校 Wi-Fi 可能开启了 AP 隔离，设备之间无法互访；
- 电脑有虚拟网卡（VMware/VirtualBox/Hyper-V）时，确认填写的是真实局域网 IP。

### HugoAura 更新后失效

HugoAura 更新可能覆盖 `resources\aura\mainProcess\hooks\`。重新运行
`install.ps1` 即可（脚本是幂等的，不会覆盖已有 token）。

### 端口被占用

修改 `lanBridge.json` 的 `port`（或安装时 `-Port 18925`），重启希沃管家，
并在安卓端填写新端口。防火墙规则也要放行新端口。

---

## 7. 开发与测试

Windows 桥不依赖 Electron 就能跑自动化测试：

```bash
cd windows-bridge
node --test test/
```

测试覆盖：

- HTTP 健康检查 / 鉴权 / Token 错误限流；
- 状态查询、未锁屏 409、锁屏接口 501；
- 解锁调用 `stopLockTask({ actionOperator: 1 })`；
- UDP 发现；
- 真实生产路径：模拟 `WindowHooksManager` require 桥、patch、捕获 central、解锁。

Android 构建：

```bash
cd android-app
./gradlew assembleDebug
```

---

## 8. 免责声明

本项目仅用于学习、研究和在**自己拥有或已获授权**的设备上做局域网自动化。
请勿用于绕过他人设备的安全控制、侵犯隐私或违反当地法律 / 学校规定。
使用本项目造成的一切后果由使用者自行承担。

本项目与希沃（Seewo）、HugoAura 原作者及 HugoAura-CE 组织均无隶属关系。

## 9. 构建产物与验证状态

`dist/` 已生成：

| 文件 | 说明 |
|---|---|
| `AuraUnlock-0.1.0-debug.apk` | 已构建的调试版 APK（18 MB，minSdk 24 / targetSdk 37） |
| `aura-lan-bridge-0.1.0.zip` | Windows 桥（脚本 + 钩子 + 测试） |
| `SHA256SUMS.txt` | 校验和 |

已验证：

- Windows 桥：`node --test test/` **16 项全部通过**，包括真实生产路径
  （模拟 `WindowHooksManager` require 钩子、patch、捕获 central、调用解锁）；
- Android：`./gradlew assembleDebug` **构建成功**，APK 包名
  `io.github.seewoassistant.auraunlock`，versionName `0.1.0`；
- PowerShell 安装/卸载脚本通过 Windows PowerShell 5.1 语法解析。

**尚未完成真机端到端验证**：需要在你的希沃电脑上运行 `install.ps1`、
重启希沃管家、锁屏后用手机点解锁。自动化测试无法替代这一步。

## 10. 许可证

GNU GPL-3.0-or-later，见 [LICENSE](LICENSE)。
