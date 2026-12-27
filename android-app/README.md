# 希沃助手 Android App · SAA 解锁 + KFS 任务控制 v0.3.0

纯原生 Android 遥控端：**framework View + Java**，不引入 AndroidX、Compose、Kotlin stdlib
或任何第三方运行库。一个 APK 内分为两个独立模块，均以实体方向键 / 确认键的按键机为第一优先级：

| 模块 | 功能 | 对接 Windows 端 |
|---|---|---|
| **SAA 模块**（默认进入） | 局域网解锁 / 锁定希沃管家（HugoAura-Enhanced） | [HugoBridge](https://github.com/yangxuqin/HugoBridge)（原 `windows-bridge/`） |
| **KFS 模块** | 启动Kill / 停止Kill / 启动Hugo（BAT 任务远程控制） | [KFSnet](https://github.com/yangxuqin/KFSnet) Windows 独立服务 |

## 要求

- Android 7.0（API 24）及以上（minSdk 24，target/compileSdk 37）；
- 手机与 Windows 电脑在同一局域网；
- SAA 模块：Windows 已安装 HugoBridge 并重启希沃管家；
- KFS 模块：Windows 已运行 KFSnet 服务（默认端口 8010），并在 App 内填写地址与可选令牌；
- 不要求触摸屏（清单中 `touchscreen` / `faketouch` 均为 `required=false`）。

构建环境（已验证）：AGP `9.4.1`、Gradle `9.8.1`、JDK 25、compileSdk/targetSdk 37、minSdk 24；
`versionCode 4`，`versionName 0.3.0`，`applicationId io.github.seewoassistant.auraunlock`（包名未变，可覆盖旧版安装）。

## 构建

```bash
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
cd android-app
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk，约 80 KB
./gradlew :app:assembleRelease   # R8 + 资源压缩；app/build/outputs/apk/release/app-release-unsigned.apk
```

> 网络访问 Maven Central 被 403 拒绝时，可用 Gradle init script 把仓库指向可用镜像（如阿里云
> `public` / `gradle-plugin` / `google`），无需改本仓库的 `settings.gradle.kts`。

发布版签名需仓库外的发布密钥（本仓库不提交私钥/口令）。`dist/` 里的 debug APK 仅用于测试安装；
若要覆盖旧版 0.2.1 的正式安装，请继续使用原发布密钥对 release APK 签名：

```bash
BT="$ANDROID_HOME/build-tools/37.0.0"
"$BT/zipalign" -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
"$BT/apksigner" sign --ks "$AURA_KEYSTORE" --ks-key-alias "$ALIAS" \
  --out ../dist/SeewoAssistant-0.3.0.apk app-release-aligned.apk
"$BT/apksigner" verify --verbose ../dist/SeewoAssistant-0.3.0.apk
```

## 按键机操作

### 通用

- 启动 App 默认进入 **SAA 模块**（焦点在「解锁」）；顶部固定显示 `SAA 解锁` / `KFS 任务` 两个切换按钮。
- 从模块动作按钮按 **向上方向键**回到顶部切换行；**左 / 右方向键**在两个模块间移动焦点；
  **确认键**切换进入并聚焦该模块主操作按钮。
- 从动作按钮按 **向下方向键**进入当前模块设置；**菜单键 / 设置键**直接跳到当前模块设置。
- 从后台返回时焦点回到当前模块主操作按钮（首次启动/未切换时默认 SAA「解锁」，保持原体验）。

### SAA 模块（解锁 / 锁定）

- 进入时焦点在「解锁」；左右方向键在「解锁 / 锁定」间切换，焦点按钮亮绿色 + 白色描边；
- 确认键立即执行，执行后自动刷新状态；
- 向下进入连接设置：电脑 IP / 主机名、端口（默认 18923）、Token、保存并测试、扫描局域网（UDP 18924）；
- 原有 0.2.1 的行为、布局顺序和配色保持不变。

### KFS 模块（启动Kill / 停止Kill / 启动Hugo）

- 在线且任务已停止时焦点落在「启动Kill」；运行中自动落到「停止Kill」；
- 左右方向键只在**当前可用**动作间循环（不可用按钮置灰并跳过焦点环）；确认键执行；
- 动作执行中再次按确认不会重复发送，日志提示「正在执行操作，请稍候…」；
- 向下进入 KFS 连接设置：
  - **电脑地址**：如 `http://192.168.1.100:8010`（可只填 `192.168.1.100:8010`，保存时补全 `http://` 并去掉末尾 `/`）；
  - **访问令牌**：KFSnet `config.json` 的 `server.token`，未配置可留空；
  - **保存并测试**：保存到最新 `SharedPreferences` 并立即拉取状态；
- 状态区显示 `在线 · 已停止` / `在线 · 运行中 · PID xxx` / `未授权` / `离线` / `未配置`，
  并显示当前 BAT 名称、Hugo 脚本名与服务端配置的 Hugo 延迟；
- 自动轮询 1.5 秒一次（仅在 KFS 页面可见且 App 在前台时；单请求去重，不堆积线程）；
- 「启动Hugo」按服务端返回的 `hugo_delay_sec` 自行编排并在消息区逐步显示：
  `1/4` 判断 killBat → `2/4` 运行中则停止主 bat → `3/4` 延迟 `hugo_delay_sec` 秒 →
  `4/4` 调 `/api/start_hugo_bat` 由服务端管理员权限启动 `start.bat`；
  旧版服务缺少该接口（HTML 404）时自动降级 `/api/start_hugo` 组合接口；
- 响应不是 JSON（返回 HTML 页面）时不崩溃，提示「接口返回了 X 而非 JSON…/返回了网页而非 JSON…」；
- 未授权（401）提示检查访问令牌；离线时不可误触动作，但下方设置仍可编辑并重新保存测试。

## 代码结构

```
app/src/main/java/io/github/seewoassistant/auraunlock/
├── MainActivity.java          活动：模块切换 + SAA 模块逻辑 + KFS 模块逻辑 + 按键焦点
└── net/
    ├── BridgeApi.java          SAA：HttpURLConnection 的 status / unlock / lock 客户端
    ├── BridgeDiscovery.java    SAA：UDP 广播发现桥
    └── KfsApi.java             KFS：HttpURLConnection 客户端（status/start/stop/start_hugo_bat/start_hugo）
app/src/main/res/
├── layout/activity_main.xml    顶部模块切换 + SAA 页 + KFS 页（FrameLayout 内二选一显示）
├── drawable/bg_action.xml      动作按钮（解锁/锁定 + KFS 三个按钮），focus/pressed 高亮
├── drawable/bg_button.xml      设置按钮 focus/pressed 高亮
├── drawable/bg_tab.xml         顶部模块按钮（selected / focused 高亮）
├── color/action_text.xml、button_text.xml、tab_text.xml
├── drawable/ic_launcher.xml    矢量图标
└── values/styles.xml、themes.xml、strings.xml、colors.xml
```

`BridgeApi.java`、`BridgeDiscovery.java` 与 `KfsApi.java` 不依赖 Android 类（除平台内置 `org.json`），
可用普通 JVM 配合 `org.json` jar 做逻辑联调。本次已用真实 KFS 服务 + HTML 旧接口模拟验证 `KfsApi`：
状态、启动、重复启动拒绝、停止、延迟读取、401、HTML 异常、旧接口降级全部通过。

## 首次使用

1. 确保电脑上已运行对应 Windows 端（SAA 需 HugoBridge，KFS 需 KFSnet）；
2. 安装 APK；打开后默认在 SAA 模块：
   - 按向下键进入连接设置，填写电脑 IP、端口（默认 18923）、Token，按「保存并测试」；
   - 也可「扫描局域网」发现桥设备；
3. 从动作按钮向上回到切换行，按右键选到 `KFS 任务`，按确认进入；
4. 按向下进入 KFS 设置，填写电脑地址（如 `http://192.168.1.100:8010`）和可选令牌，
   按「保存并测试」；状态显示在线后，按向上回到动作按钮；
5. 用左右键选择可用动作，按确认执行。

## 权限与安全

只申请：

- `INTERNET`：访问局域网 HTTP 与 UDP 广播。

不申请定位、存储、无障碍、设备管理员、Wi-Fi 状态、网络状态或 root。
清单声明 `android.hardware.touchscreen` / `faketouch` 为非必需；`allowBackup="false"`。

- App 只使用 **HTTP 明文**，仅面向可信局域网；请勿在公共 Wi-Fi 使用，或将桥/KFS 端口映射到公网；
- SAA Token 存于 `aura_unlock_prefs`，KFS Token 存于 `kfs_prefs`，均为应用私有 `SharedPreferences`；
- 选中可用动作后按确认会**立即执行**，请确认焦点高亮位置；
- KFS 模块会读取服务端 `hugo_delay_sec`（0~60 秒）并按其等待，读取超时 75 秒；服务端默认 3 秒。

## 常见问题

**SAA 扫描不到设备**：某些路由器/AP 开启客户端隔离；尝试手动输入 IP。Windows 防火墙需放行 UDP 18924 / TCP 18923（HugoBridge 安装脚本会建规则）。

**SAA 提示令牌错误**：重新打开 `Documents\HugoAura\lanBridge.json` 复制 `token`；令牌输入框是密码样式，注意不要带引号或空格。

**KFS 提示未配置 / 离线**：确认已填写 `http://IP:端口` 并点「保存并测试」；检查电脑防火墙放行 8010，或 KFSnet `config.json` 的 `server.port` 是否一致。

**KFS 提示未授权**：核对 `config.json` 的 `server.token` 与 App 令牌一致。

**KFS 提示接口返回网页而非 JSON**：端口指向了别的 Web 服务或 KFSnet 版本过旧；浏览器打开 `http://IP:端口/api/status` 应返回 JSON。

**启动Hugo 失败**：查看 KFS 消息区逐步日志与电脑端 `service.log`；`sc start SeewoCoreService` 需要管理员权限，KFSnet 服务本身以 SYSTEM/管理员运行时不会再弹 UAC。

**按方向键没反应**：确认当前焦点位置（如正在编辑输入框时方向键移动光标）；按返回键收起输入法或用向下/确认离开输入框；从动作按钮按向上可回模块切换行。

**覆盖安装失败**：`dist` 中 debug APK 与 0.2.1 release 签名不同，需要先卸载旧版或使用原发布密钥签名的 release 包。

## 与旧版的关系

- 旧版 SAA 仓库内的 `windows-bridge/` 与 `docs/PROTOCOL.md` 已迁至独立仓库
  [HugoBridge](https://github.com/yangxuqin/HugoBridge)；
- 旧版 `KFSnet/android-app` 的功能已合并到本 App 的 KFS 模块，KFSnet 仓库现在只保留 Windows 独立服务；
- 旧 tag `v0.2.1` 仍保留原 0.2.1 版本内容。
