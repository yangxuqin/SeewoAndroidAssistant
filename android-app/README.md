# Android App · Aura 解锁 v0.1

Kotlin + Jetpack Compose 的局域网遥控端。

## 要求

- Android 7.0（API 24）及以上；
- 手机与 Windows 电脑在同一局域网；
- Windows 端已安装 `windows-bridge` 并重启过希沃管家。

## 构建

构建环境（已验证）：

- Android Gradle Plugin `9.4.1`（内置 Kotlin）
- Gradle `9.8.1`
- Kotlin / Compose Compiler `2.4.21`
- compileSdk / targetSdk `37`，minSdk `24`
- JDK 25（AGP 9 要求 JDK 17+）

```bash
cd android-app
./gradlew assembleDebug
```

APK：

```
app/build/outputs/apk/debug/app-debug.apk
```

安装：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 使用

1. 打开 App；
2. 点击“扫描”自动发现，或手动填写：
   - 电脑 IP / 主机名；
   - 端口（默认 18923）；
   - Token（Windows 端 `lanBridge.json` 里的 `token`；如果桥设了 `"auth": false`，
     这一栏可以留空）；
3. 点“保存并测试”，顶部状态变为“在线”；
4. 电脑锁屏后，点“远程解锁”，确认即可。

## 功能

- 手动连接 / UDP 广播发现；
- 状态查询：是否锁屏、锁屏控制器是否就绪、桥版本、电脑名；
- 远程解锁；
- 最近 8 次操作记录（内存，不落盘）；
- 令牌显示/隐藏。

## 权限

只申请：

- `INTERNET`：访问局域网；
- `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE`：用于计算广播地址和网络状态。

不需要定位、存储、无障碍、设备管理员或 root。

## 网络与安全

- App 只使用 **HTTP 明文**，仅面向可信局域网；
- Token 存储在应用私有 `SharedPreferences`，不做额外加密；
- App 不包含任何云端地址，也不会把 token 发到互联网；
- 请勿在公共 Wi-Fi 使用，或将 Windows 桥端口映射到公网。

## 代码结构

```
app/src/main/java/io/github/seewoassistant/auraunlock/
├── MainActivity.kt
├── data/AppPrefs.kt          连接信息持久化
├── net/BridgeApi.kt          status / unlock HTTP 客户端
├── net/BridgeDiscovery.kt    UDP 发现
├── ui/UnlockScreen.kt        Compose UI
├── ui/UnlockViewModel.kt     状态与业务逻辑
└── ui/theme/Theme.kt         深色主题
```

## 常见问题

**扫描不到设备**：某些路由器/AP 开启客户端隔离；尝试手动输入 IP。Windows 防火墙
需要允许 UDP 18924 和 TCP 18923（安装脚本会创建私有网络规则）。

**提示令牌错误**：重新打开 `Documents\HugoAura\lanBridge.json` 复制 `token`，
注意不要带引号或空格。

**提示桥已连接但控制器未就绪**：重启希沃管家，并确认 HugoAura-Enhanced 正常加载。
详见根目录 README 的故障排查。
