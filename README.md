# 希沃安卓助手 · Aura 遥控

局域网下用安卓手机遥控 Windows 希沃管家的**解锁与锁定**。

本项目不是替代希沃管家，也不是重新实现一套锁屏破解；它作为
[HugoAura-Enhanced](https://github.com/HugoAura-CE/Main-Enhanced)
的配套工具，调用 HugoAura 已接管的希沃锁屏控制器完成解锁或锁定。

> **v0.2.1 同时支持解锁和锁定。** 安卓端改为纯原生 View + Java 的精简实现，专门适配实体方向键的按键机。

> **v0.2.1 安装器补丁**：恢复 Windows PowerShell 5.1 所需的 UTF-8 BOM；对受保护的旧硬链接钩子改为就地更新，自动停用重复钩子，并避免在希沃服务已自动重启时再次手工拉起第二个实例。

---

## 1. 组成

```
SeewoAndroidAssistant/
├── windows-bridge/          Windows 端桥（HugoAura 单文件钩子 + 安装脚本）
│   ├── lanBridge.js         核心：局域网 HTTP + UDP 发现 + 解锁 / 锁定
│   ├── install.ps1          安装到希沃管家 resources，写配置，开防火墙
│   ├── uninstall.ps1        卸载
│   └── test/                Node 自动化测试（不需要 Windows）
├── android-app/             Android 遥控端（原生 View + Java，无第三方依赖）
│   └── app/                 APK 工程
├── dist/                    0.2.1 发行产物
└── docs/
    └── PROTOCOL.md          HTTP / UDP 协议说明
```

---

## 2. 它是怎么解锁 / 锁定的

希沃管家的锁屏最终由主进程单例控制（HugoAura 文档里称为模块 33，
`screenLockController`）。桥不修改 `app.asar`，而是由 HugoAura 从
`resources/aura/mainProcess/hooks/` 加载，取得模块 33 后调用它自己的方法：

- **解锁**：`controller.stopLockTask({ actionOperator: 1, operationLogId: "0" })`；
- **锁定**：`controller.startLockTask(true)`，与模块 33 的 `userLock()` 走同一路径。

`startLockTask(true)` 这个参数不是可选的。本机安装的希沃管家
`1.6.7.4018` 中，无参 `startLockTask()` 会读取未定义的
`operationLogId` 并抛错；远程指令路径实际是
`startLockTask(false, data)`，`userLock()` 则是 `startLockTask(true)`。
桥使用 `true` 分支，并沿用 `operationLogId: "0"`，不经过云端，也不依赖
HugoAura 的远程锁屏拦截开关。

两条路径都由希沃自己的控制器创建或关闭锁屏窗口，不需要密码、激活码，
不截图、不模拟鼠标键盘，也不会把数据发到云端。

---

## 3. 快速开始

### 3.1 Windows 端

要求：

- Windows 10 / 11；
- 已安装希沃管家（已验证的方法签名来自 `1.6.7.4018`）；
- 已安装 **HugoAura-Enhanced**；
- 安装脚本需要管理员权限（复制到 `Program Files`、创建防火墙规则）。

在 `windows-bridge` 目录打开**管理员 PowerShell**：

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

脚本会：

- 自动查找 `C:\Program Files (x86)\Seewo\SeewoService\SeewoService_*\SeewoServiceAssistant\resources`；
- 复制 `lanBridge.js` 到 `resources\aura\mainProcess\hooks\`；
- 在 `C:\Users\<用户>\Documents\HugoAura\lanBridge.json` 写入随机 token；
- 创建私有网络下的 TCP `18923` / UDP `18924` 防火墙规则；
- 询问是否重启希沃管家。

更新桥之后同样需要重启希沃管家。Windows 桥的发布压缩包是
`dist/aura-lan-bridge-0.2.1.zip`（解压后运行其中的 `install.ps1`）。
健康检查（手机或另一台电脑浏览器）：

```
http://192.168.1.100:18923/health
```

### 3.2 Android 端

直接安装发行 APK：

```
dist/AuraUnlock-0.2.1.apk
```

或在 WSL / Linux 中构建（JDK 25，Android SDK 37）：

```bash
cd android-app
./gradlew :app:assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk
```

安装 APK 后：

1. 手机和电脑连同一个 Wi-Fi / 局域网；
2. 点击“扫描局域网”自动发现桥；或手动填写电脑 IP、端口、Token；
3. “保存并测试”，看到“在线”；
4. 用方向键选择“解锁”或“锁定”，按确认键执行。

> 如果电脑有多个网卡/IP，优先填写和手机同网段的那个。Windows 上可用
> `ipconfig` 查看。

---

## 4. 按键机操作

- **进入应用时焦点固定在“解锁”按钮上**，无需触摸屏；
- 按**左右方向键**在“解锁 / 锁定”之间切换，焦点按钮会变成亮绿色并带白色描边；
- 按**确认键（OK / Enter / 方向键中键）**直接执行所选动作，没有额外弹窗；
- 按**向下方向键**进入底部的“连接设置”：主机、端口、Token、保存并测试、扫描；
- 焦点在设置区时，方向键按 Android 原生焦点顺序移动；返回上级焦点后可再次用左右键选择动作；
- 从后台返回时焦点也会回到“解锁”；
- 设置全部放在主要操作按钮下方，小屏设备可滚动；应用声明不要求触摸屏。

---

## 5. 安全说明

- 桥默认 `lanOnly: true`，只接受私有网段（10/8、172.16/12、192.168/16、
  CGNAT、IPv6 ULA/link-local）的请求。如果校园网使用公网地址段导致 403，
  确认网络安全后可把 `lanOnly` 改为 `false`（风险自负）。
- 多用户电脑上，安装脚本会给每个 `Documents\HugoAura` 写配置；请使用希沃管家
  实际运行账户下的 token。
- 默认所有 `/api/*` 接口都需要 `X-Aura-Token` 或 `Authorization: Bearer <token>`。
  如果 `lanBridge.json` 里设 `"auth": false`，则局域网内免令牌；此时任何同网段设备
  都能解锁或锁定，请只在可信网络使用。
- Token 使用 18 字节随机数（Base64URL），保存在
  `Documents\HugoAura\lanBridge.json`，日志不会打印完整 token。
- 同一 IP 连续 5 次鉴权失败会被封禁 30 秒；解锁和锁定共用默认 800ms 冷却。
- **HTTP 是明文**，仅用于可信局域网。不要把 `18923/18924` 端口映射到公网，
  不要在公共 Wi-Fi 使用。
- 换 token：编辑 `lanBridge.json` 的 `token`，重启希沃管家。
- 不使用时运行 `windows-bridge\uninstall.ps1`，或把 `enabled` 设为 `false`。

---

## 6. v0.2 范围

已实现：

- Android 手机 → Windows 希沃管家，局域网解锁与锁定；
- 手动填写 / UDP 广播自动发现；
- Token 鉴权、限流、局域网限制；
- 状态查询（是否锁屏、控制器是否就绪、桥版本）；
- 最近 8 次操作记录（内存，不落盘）；
- 按键机焦点导航：默认解锁、左右切换解锁/锁定、设置下置。

暂不包含：

- 远程关机 / 重启 / 唤醒；
- 截图 / 屏幕共享；
- 多设备管理、账号体系、HTTPS；
- 开机自启（由希沃管家自身启动，桥随 HugoAura 加载）；
- 确认对话框、操作密码或二次验证。

---

## 7. 故障排查

### `controllerReady: false`

说明桥连上了，但没有找到锁屏控制器。可能原因：

1. 安装/更新后没有重启希沃管家；
2. HugoAura 没有正常注入（打开 HugoAura 配置页确认）；
3. 希沃管家版本变化导致模块 33 编号/方法名变化。桥会尝试用
   `unlockStreamControl` / `lockStreamControl` 特征扫描兜底；如果仍失败，
   请把 `Documents\HugoAura\logs\lanBridge.log` 和希沃管家日志发到 issue。

### 解锁返回 500 或锁定返回 500

- 解锁失败：`stopLockTask` 调用异常；
- 锁定失败：`startLockTask(true)` 调用异常，请确认希沃管家版本的方法签名是否变化；
- 查看 `Documents\HugoAura\logs\lanBridge.log` 中的 `ERROR` 行。

### 安装时报 Access denied（火绒 / 希沃文件保护）

即使以管理员运行，火绒或希沃的文件保护也可能拦截对
`resources\aura\mainProcess\hooks` 的写入。安装脚本会自动尝试**硬链接兜底**：
把内容写到可写目录，再在 hooks 目录创建 `lanBridge.js` 硬链接。
如果硬链接也被拦截，按 `windows-bridge/README.md` 的说明处理。

### 手机连不上

- 确认手机和电脑在同一网段；
- Windows 防火墙是否允许 TCP 18923 / UDP 18924（脚本会建私有网络规则）；
- 公司/学校 Wi-Fi 可能开启 AP 隔离，设备之间无法互访；
- 电脑有虚拟网卡（VMware/VirtualBox/Hyper-V）时，确认填写的是真实局域网 IP。

### 按键机无法选择按钮

- 确认按的是左右方向键；焦点在“解锁”时为亮绿色；
- 按向下方向键进入设置；要回到按钮可连续按向上方向键；
- 如果输入法占用了方向键，先按返回键收起输入法。

---

## 8. 开发、测试与构建产物

### Windows 桥

```bash
cd windows-bridge
npm test
# 等价于：node --test test/bridge.test.js test/config-bom.test.js test/parent-integration.test.js
```

测试覆盖：HTTP 健康检查 / 鉴权 / Token 错误限流；状态查询；未锁屏 409；
锁定调用 `startLockTask(true)` 并进入锁屏态、已锁屏 409、锁定后再次解锁；
UDP 发现；真实生产路径（模拟 `WindowHooksManager` require 桥、patch、
捕获 central、调用解锁和锁定）。测试中的假控制器按真实模块 33 要求检查
`startLockTask(true)` 参数。

### Android

```bash
cd android-app
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease   # R8 minify + resource shrink；输出未签名 APK
```

- AGP `9.4.1`，Gradle `9.8.1`，JDK 25，compileSdk / targetSdk 37，minSdk 24；
- 纯 Java + Android framework View，**无 AndroidX、无 Compose、无 Kotlin stdlib 依赖**；
- Release 使用 R8 与资源压缩，另用独立发布密钥签名（密钥不在仓库内）。

### 本次验证结果

| 项目 | 结果 |
|---|---|
| Windows 桥测试 | Node v24.22.3，**18 项全部通过** |
| Android debug 构建 | 成功，APK 约 64 KB |
| Android release 构建 | 成功，R8 + 资源压缩；签名 APK 约 33 KB（33,725 字节） |
| APK 体积对比 | 旧 0.1.0 debug APK 18,726,262 字节 → 新 0.2.1 release APK 33,725 字节，约缩小 99.82% |
| 签名校验 | `apksigner verify` 通过，APK Signature Scheme v2 / v3 |

**仍未做真实端到端验证**：未在本机把新版钩子部署并重启希沃管家后实际锁屏，
也未在实体按键机上按键测试；锁屏调用路径来自本机安装包模块 33 的实际代码，
自动化测试使用模拟控制器，不能替代真机验证。

---

## 9. 许可证

GNU GPL-3.0-or-later，见 [LICENSE](LICENSE)。第三方声明见 [NOTICE](NOTICE)。
