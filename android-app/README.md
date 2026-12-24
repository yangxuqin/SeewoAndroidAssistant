# Android App · Aura 解锁 / 锁定 v0.2.1

纯原生 Android 遥控端：**framework View + Java**，不引入 AndroidX、Compose、
Kotlin stdlib 或任何第三方运行库。界面刻意保持简陋，以实体方向键的按键机为第一优先级。

## 要求

- Android 7.0（API 24）及以上；
- 手机与 Windows 电脑在同一局域网；
- Windows 端已安装 `windows-bridge` 并重启过希沃管家；
- 不要求触摸屏（清单中 touchscreen / faketouch 均为 non-required）。

构建环境（已验证）：

- Android Gradle Plugin `9.4.1`
- Gradle `9.8.1`
- JDK 25（AGP 要求 JDK 17+）
- compileSdk / targetSdk `37`，minSdk `24`
- versionCode `2`，versionName `0.2.1`

## 构建

```bash
cd android-app
./gradlew :app:assembleDebug
# APK：app/build/outputs/apk/debug/app-debug.apk（约 64 KB）
```

发布版开启 R8 混淆压缩与资源压缩：

```bash
./gradlew :app:assembleRelease
# 未签名输出：app/build/outputs/apk/release/app-release-unsigned.apk
```

签名需要仓库外的 keystore（本项目不提交私钥/口令）：

```bash
BT="$ANDROID_HOME/build-tools/37.0.0"
"$BT/zipalign" -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
"$BT/apksigner" sign \
  --ks "$AURA_KEYSTORE" --ks-key-alias aura-unlock \
  --out ../dist/AuraUnlock-0.2.1.apk app-release-aligned.apk
"$BT/apksigner" verify --verbose ../dist/AuraUnlock-0.2.1.apk
```

本次 0.2.1 签名 APK 为 **33,725 字节（约 33 KB）**，校验 APK Signature Scheme v2 / v3。
相对 0.1.0 的 18,726,262 字节 debug APK，体积约减少 99.82%。

> 若要重新发布更新版本，请继续使用原发布密钥签名，否则已安装用户不能覆盖升级。
> 本次使用的发布 keystore 已保存在本机 WSL 的仓库外目录，不随源码或 Release 上传。

## 按键机操作

进入应用时由 Activity 主动把焦点放在**解锁**按钮（已经从布局顺序和 `requestFocus` 双重保证）：

- **左右方向键**：在“解锁 / 锁定”两按钮之间切换；获得焦点的按钮变为亮绿色 + 白色描边；
- **确认键 / OK / Enter**：直接执行当前选中的解锁或锁定，没有确认弹窗；
- **向下方向键**：进入底部的连接设置；设置区可用方向键依次操作；
- **向上方向键**：从设置返回上方主要操作区；
- 从后台回到前台时焦点重新回到“解锁”。

主要操作按钮位于屏幕最上方，连接设置全部放在它们的下方，小屏可滚动。
布局中所有按钮均 `focusable` / `focusableInTouchMode`，并有独立的聚焦高亮状态，
不依赖 Compose 或 Material 组件。

## 首次使用

1. 打开 App（焦点已经在“解锁”，即使尚未配置也不会失去焦点）；
2. 按向下键进入“连接设置”，填写电脑 IP / 主机名、端口（默认 18923）、Token；
   - Token 来自 Windows 端 `lanBridge.json` 的 `token`；若桥设了 `auth:false` 可留空；
3. 点“保存并测试”，顶部状态变为“在线 · 已锁屏 / 未锁屏”；
4. 向上返回“解锁”，左右选择动作，按确认键执行；
5. 也可点“扫描局域网”发送 UDP 广播，发现设备后在弹窗中用方向键选择。

## 功能

- 手动连接 / UDP 广播发现；
- 状态查询：在线、当前是否锁屏、锁屏控制器是否就绪、桥版本、电脑名、鉴权开关；
- 远程解锁（`POST /api/v1/unlock`）；
- 远程锁定（`POST /api/v1/lock`）；
- 最近 8 次操作记录（内存，不落盘）；
- 按键机方向键焦点导航，进入默认焦点在解锁；
- 小包体：纯 Java、无 AndroidX、无 Compose、无 Kotlin stdlib。

## 权限

只申请：

- `INTERNET`：访问局域网 HTTP 和 UDP 广播。

不再申请定位、存储、无障碍、设备管理员、Wi-Fi 状态、网络状态或 root。
清单中声明 `android.hardware.touchscreen` 与 `android.hardware.faketouch` 为非必需。

## 网络与安全

- App 只使用 **HTTP 明文**，仅面向可信局域网；
- Token 存储在应用私有 `SharedPreferences`，不做额外加密；输入框为密码样式；
- App 不包含任何云端地址，也不会把 token 发到互联网；
- 请勿在公共 Wi-Fi 使用，或将 Windows 桥端口映射到公网；
- 选中“解锁 / 锁定”后按确认键会**立即执行**，请确认当前焦点（高亮按钮）；
- 应用关闭了备份（`android:allowBackup="false"`）。

## 代码结构

```
app/src/main/java/io/github/seewoassistant/auraunlock/
├── MainActivity.java           Activity、状态、按键机焦点、设置、历史记录
└── net/
    ├── BridgeApi.java          java.net.HttpURLConnection 的 status/unlock/lock 客户端
    └── BridgeDiscovery.java    UDP 广播发现
app/src/main/res/
├── layout/activity_main.xml    解锁/锁定（上）→ 设置（下）的单一滚动布局
├── drawable/bg_action.xml      解锁/锁定按钮，含 focus / pressed 高亮
├── drawable/bg_button.xml      设置按钮，含 focus / pressed 高亮
├── color/action_text.xml       动作按钮文字状态色
├── color/button_text.xml       设置按钮文字状态色
└── values/styles.xml           原生 Button 样式
```

`BridgeApi.java` 与 `BridgeDiscovery.java` 不依赖 Android 类（除 `org.json` 来自平台），
方便用普通 JVM 做逻辑测试；业务调度和 UI 仍由原生 Android 组件完成。

## 常见问题

**扫描不到设备**：某些路由器/AP 开启客户端隔离；尝试手动输入 IP。Windows 防火墙
需要允许 UDP 18924 和 TCP 18923（安装脚本会创建私有网络规则）。

**提示令牌错误**：重新打开 `Documents\HugoAura\lanBridge.json` 复制 `token`，
注意不要带引号或空格；令牌输入框是密码样式，看不到内容时可重新粘贴。

**提示桥已连接但控制器未就绪**：重启希沃管家，并确认 HugoAura-Enhanced 正常加载。

**锁定失败**：查看桥日志，确认希沃管家还是支持
`startLockTask(true)` 的版本（签名由 `1.6.7.4018` 确认）；检查桥是否已更新到 0.2.1。

**按方向键没有反应**：确认从后台返回后焦点在“解锁”；若当前在 Token 输入框里，
先按返回键收起输入法，再按向下键。
