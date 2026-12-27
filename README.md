# 希沃助手（SeewoAndroidAssistant）· SAA 解锁 + KFS 任务控制

局域网内用安卓设备（尤其是**方向键 / 确认键的按键机**）遥控 Windows 的两类工具：

| 模块 | 功能 | Windows 端 |
|---|---|---|
| **SAA 模块** | 解锁 / 锁定希沃管家（HugoAura-Enhanced 配套） | [HugoBridge](https://github.com/yangxuqin/HugoBridge)（原 `windows-bridge/`，已拆分为独立仓库） |
| **KFS 模块** | BAT 任务远程控制：启动Kill / 停止Kill / 启动Hugo | [KFSnet](https://github.com/yangxuqin/KFSnet)（仅 Windows 独立服务） |

> **本仓库只包含安卓 App 与发行产物。** Windows 端桥与协议文档已迁出到
> [HugoBridge](https://github.com/yangxuqin/HugoBridge)，Windows BAT 服务在
> [KFSnet](https://github.com/yangxuqin/KFSnet)。
> KFSnet 的安卓控制功能（原 `KFSnet/android-app`）已合并进本 App 的 **KFS 模块**，
> 不再单独维护。

---

## 1. App 组成（两个模块，同一 APK）

- **SAA 模块**（默认进入）：原 Aura 解锁 / 锁定的原生精简实现，原有按键机体验保持不变。
- **KFS 模块**：合并自 KFSnet 安卓端，并修复原版问题：状态轮询去重、不会并发堆积请求；动作中不误启用按钮；
  「启动Hugo」按服务端返回的 `hugo_delay_sec` 编排四步流程；对旧版服务缺少 `/api/start_hugo_bat` 自动降级
  `/api/start_hugo`；对 HTML/非 JSON 响应给出可操作提示。
- 零第三方运行库：纯 Java + Android framework View + `HttpURLConnection` + 平台内置 `org.json`；
  不使用 WebView、AndroidX、Compose 或 Kotlin stdlib。
- 只申请 `INTERNET` 权限，`allowBackup="false"`，明文 HTTP 仅面向可信局域网。
- 清单声明 `touchscreen` / `faketouch` 均 `required="false"`，无触摸屏的大屏/按键机也能安装。

```
android-app/
├── app/src/main/java/io/github/seewoassistant/auraunlock/
│   ├── MainActivity.java          # 顶部模块切换 + SAA 逻辑 + KFS 逻辑（同一 Activity，两个页面）
│   └── net/
│       ├── BridgeApi.java         # SAA：Aura 桥 /api/v1/{status,unlock,lock}
│       ├── BridgeDiscovery.java   # SAA：UDP 18924 广播发现
│       └── KfsApi.java            # KFS：/api/{status,start,stop,start_hugo,start_hugo_bat} 客户端
└── app/src/main/res/
    ├── layout/activity_main.xml   # 顶部模块切换 + SAA 页 + KFS 页（同一时间只显示一页）
    ├── drawable/bg_action.xml     # 解锁/锁定与 KFS 动作按钮（含焦点白框）
    ├── drawable/bg_button.xml     # 设置按钮
    ├── drawable/bg_tab.xml        # 顶部模块切换（选中 / 聚焦状态）
    ├── color/action_text.xml / button_text.xml / tab_text.xml
    └── values/styles.xml / themes.xml / strings.xml / colors.xml
```

---

## 2. 下载与构建

发行产物在 `dist/`。当前版本 **0.3.0**（versionCode 4），`applicationId` 为
`io.github.seewoassistant.auraunlock`：

- `dist/SeewoAssistant-0.3.0.apk`：已签名正式发布版（R8 + 资源压缩，约 42 KB，APK Signature Scheme v2/v3）。
- `dist/SHA256SUMS.txt`：发行文件校验和。

> **签名变更提示**：v0.2.1 使用的旧发布密钥已无法取得，v0.3.0 使用**全新的发布密钥**重新签名。
> 因此从 v0.2.1 或 0.3.0 debug 测试包覆盖安装会出现签名不一致，需先卸载旧版再安装 v0.3.0。
> 卸载会清除 App 内保存的连接地址和 Token，请安装后重新填写；自 v0.3.0 起使用同一发布密钥签名的后续版本可相互覆盖升级。

### 构建（WSL / Linux 已验证）

环境：JDK 25、Android SDK（platform `android-37.0`、build-tools `37.0.0`）、Gradle Wrapper 9.8.1、AGP 9.4.1。

```bash
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64
export ANDROID_HOME=/opt/android-sdk
cd android-app
./gradlew :app:assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk（约 80 KB）
./gradlew :app:assembleRelease
# 未签名输出：app/build/outputs/apk/release/app-release-unsigned.apk（R8 + 资源压缩）
```

> 若当前网络访问 Maven Central 被拒绝（403），可在本地 `~/.gradle/init.gradle` 或 `--init-script`
> 把 `repo.maven.apache.org` / `repo1.maven.org` 指向可用镜像（如阿里云 `public`、
> `gradle-plugin`、`google`）；仓库自身保持标准 `google() / mavenCentral() / gradlePluginPortal()` 配置。

### 签名发布

`dist/SeewoAssistant-0.3.0.apk` 已使用独立发布密钥签名，并通过 `apksigner` 校验（v2 + v3）：

| 项 | 值 |
|---|---|
| 证书 DN | `CN=Seewo Assistant, OU=SeewoAndroidAssistant, O=yangxuqin, C=CN` |
| 密钥 | RSA 4096-bit，SHA256withRSA |
| 证书有效期 | 2026-12-27 ~ 2054-05-14 |
| 证书 SHA-256 | `39d4a621bcb87e8446e327459b2aae54a14666ff2b44a27d4c3888fccb6d8608` |

仓库**不包含发布私钥与口令**；它们只保存在构建者本机仓库外，请单独、安全地备份。
私钥丢失后无法给已安装用户提供覆盖升级。使用同一发布密钥重新签名的命令：

```bash
BT="$ANDROID_HOME/build-tools/37.0.0"
"$BT/zipalign" -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
export KS_PASS='…'  # 从安全位置读取发布密钥口令，切勿写入仓库
"$BT/apksigner" sign --ks "$YOUR_KEYSTORE" --ks-type PKCS12 --ks-key-alias "$YOUR_ALIAS" \
  --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --out ../dist/SeewoAssistant-0.3.0.apk app-release-aligned.apk
"$BT/apksigner" verify --verbose --print-certs ../dist/SeewoAssistant-0.3.0.apk
```

发行包 `SeewoAssistant-0.3.0.apk` 的 SHA-256：
`60d480cb1ce2fda27c3d178ba24be3a15f8d7fc0df62fc99f0c70d3bd94f5375`。
`assembleDebug` 生成的调试包仅位于构建目录，不随 Release 发布。

---

## 3. 按键机操作（两个模块均支持）

启动 App 后默认进入 **SAA 模块**，焦点在「解锁」；顶部始终显示 `SAA 解锁` / `KFS 任务` 两个模块切换按钮。

### 通用导航

| 操作 | 行为 |
|---|---|
| 进入时 | 焦点落在当前模块的主操作按钮（SAA 默认「解锁」；KFS 在线时「启动Kill」或运行中的「停止Kill」） |
| **向上方向键** | 从主操作按钮回到顶部模块切换行 |
| 模块切换行内 **左 / 右方向键** | 在 `SAA 解锁` 与 `KFS 任务` 之间移动焦点（选中项高亮） |
| **确认键 / Enter** | 切换并进入当前焦点所在模块，焦点落到该模块主操作按钮 |
| **向下方向键** | 从动作按钮进入当前模块的连接设置区 |
| **菜单键 / 设置键** | 直接跳到当前模块的设置区（SAA：电脑 IP；KFS：电脑地址） |
| 从后台回到前台 | 焦点回到当前模块主操作按钮（默认模块仍为 SAA） |

### SAA 模块（解锁 / 锁定）

- 进入时焦点在「解锁」；**左 / 右方向键**在「解锁 / 锁定」间切换，焦点按钮亮绿色+白框；
- **确认键**立即执行解锁或锁定（无确认弹窗）；执行完 700ms 后自动刷新状态；
- **向下**进入连接设置：电脑 IP / 主机名、端口（默认 18923）、Token、保存并测试、扫描局域网；
- 扫描结果弹窗可用方向键选择；原有行为与配色未改动。

### KFS 模块（BAT 任务控制）

- 在线且任务已停止时焦点默认在「启动Kill」；运行中自动移到「停止Kill」；**左 / 右方向键**只在当前可用动作间循环
  （启动Kill / 停止Kill / 启动Hugo），不可用动作会置灰且被跳过；
- **确认键**执行当前动作，日志显示在动作按钮下方；动作进行中再次按确认不会重复发送；
- **向下**进入 KFS 连接设置：
  - **电脑地址（含端口）**：如 `http://192.168.1.100:8010`（可省略 `http://`，保存时会规范化并去尾斜杠）；
  - **访问令牌**：对应 KFSnet `config.json` 的 `server.token`（未配置可留空，密码样式输入框）；
  - **保存并测试**：保存到应用私有 `SharedPreferences` 并立即请求 `/api/status`，顶部状态显示
    `在线 · 已停止` / `在线 · 运行中 · PID xxx` / `未授权` / `离线`；
- 在线后每 1.5 秒轮询状态；切到 SAA 模块或退到后台自动停止轮询，返回时恢复；
- 「启动Hugo」按服务端配置的延迟编排并逐步显示：
  1. `1/4 判断 killBat 是否开启...`（`GET /api/status`）
  2. `2/4` 运行中则 `POST /api/stop` 停主 bat，否则提示无需停止
  3. `3/4 延迟 <hugo_delay_sec> 秒...`（来自 `/api/status` 的 `hugo_delay_sec`，不再写死 3 秒）
  4. `4/4 以管理员启动 start.bat...`（`POST /api/start_hugo_bat`，由服务端 `ShellExecuteW runas` 提权）
  - 若电脑端是旧版服务缺少 `/api/start_hugo_bat`（返回 HTML 404），自动降级调用组合接口 `/api/start_hugo`；
  - 若返回 HTML 页面（端口指向别的 Web 服务），提示「接口返回了网页而非 JSON…」，不会抛出原始 JSON 异常。

---

## 4. Windows 端准备

### 4.1 SAA 模块所需的桥

按 [HugoBridge](https://github.com/yangxuqin/HugoBridge) 的 README 在 Windows 上安装：

- 要求希沃管家（已验证 `1.6.7.4018`）+ HugoAura-Enhanced；安装脚本需管理员权限；
- 安装后重启希沃管家，默认 HTTP `18923`、UDP 发现 `18924`；
- Token 在 `C:\Users\<用户>\Documents\HugoAura\lanBridge.json`；卸载/升级/火绒拦截处理见 HugoBridge 仓库；
- 协议详见 [HugoBridge docs/PROTOCOL.md](https://github.com/yangxuqin/HugoBridge/blob/main/docs/PROTOCOL.md)。

### 4.2 KFS 模块所需的服务

按 [KFSnet](https://github.com/yangxuqin/KFSnet) 的 README 部署 Windows 服务（源码 `python app.py run` 或 `KFS.exe`）：

- 网页/客户端默认端口 `8010`；`config.json` 的 `server.token` 对应 App 的「访问令牌」；
- `task.bat_path` 指向目标 killBat 脚本，`task.hugo_bat_path` 指向 `sc start SeewoCoreService` 的 `start.bat`；
- `hugo.delay_sec` 控制启动Hugo 延迟；`server.open_port` 仅影响网页免大屏锁定，不影响 App；
- 新版 `/api/status` 返回 `hugo_bat_name` 与 `hugo_delay_sec`，App 据此编排并显示。

---

## 5. 网络与安全

- App 只使用 **HTTP 明文**，仅面向可信局域网；不要把 `18923/18924` 或 `8010` 映射到公网；
- SAA Token 存在 `aura_unlock_prefs`，KFS Token 存在 `kfs_prefs`，均为应用私有 `SharedPreferences`（不做额外加密）；
- KFS 模块不会把 token 发到互联网以外地址，日志不打印 token；输入框为密码样式；
- 选中「解锁 / 锁定」或 KFS 可用动作后按确认键会**立即执行**，请确认当前焦点（白框高亮）；
- 应用已关闭备份（`android:allowBackup="false"`），只申请 `INTERNET` 权限。

---

## 6. 验证结果（本环境 WSL）

| 项目 | 结果 |
|---|---|
| Android debug 构建（AGP 9.4.1 / Gradle 9.8.1 / JDK 25 / SDK 37.0） | 成功；`app-debug.apk` 80,388 字节，包名不变、versionCode 4 / versionName 0.3.0 |
| Android release 构建与签名 | 成功；`SeewoAssistant-0.3.0.apk` 42,041 字节；`apksigner verify` 通过 v2 + v3；证书 SHA-256 见上表 |
| APK 清单检查（`aapt2 dump badging`） | `application-label:'希沃助手'`；`touchscreen`/`faketouch` 均 not-required；仅 `INTERNET` 权限 |
| APK 签名校验（debug） | `apksigner verify` 通过（APK Signature Scheme v2） |
| `KfsApi` JVM 联调（真实 KFS 服务 + HTML 旧接口模拟） | 通过：状态/启动/重复启动拒绝/停止/`hugo_delay_sec`/401/HTML 异常/旧接口降级均验证 |
| HugoBridge Node 测试 | 18 项全部通过（在独立仓库内） |
| KFSnet 服务端与 EXE | 58 项 pytest 全部通过；`KFS.exe` 在 Windows 11 上完成隔离冒烟（状态 / 鉴权 / 启停 / 页面注入），详见 KFSnet README |

**未做 Android 真机验证**：本环境没有 Android 模拟器/按键机；按键焦点路径、真实希沃锁屏/`sc start` 需在目标设备上实测。

---

## 7. 常见问题

| 现象 | 排查 |
|---|---|
| 按方向键没有反应 | 确认当前焦点在哪个模块；在输入框内时方向键移动光标，先按向下/确认收起或跳到按钮；按向上回模块切换行 |
| KFS 显示「未配置」 | 向下进入 KFS 设置填写地址（如 `http://192.168.1.100:8010`），按「保存并测试」 |
| KFS 显示「未授权」 | 核对 KFSnet `config.json` 的 `server.token` 是否与 App「访问令牌」一致（注意无多余空格） |
| KFS 显示「离线」/「接口返回了网页而非 JSON」 | 检查电脑 IP、端口、防火墙是否放行 8010；确认该端口是 KFSnet 服务而不是别的 Web 服务；更新到新版 KFSnet |
| 点「启动Hugo」提示旧版服务/失败 | App 会在缺少 `/api/start_hugo_bat` 时自动降级 `/api/start_hugo`；若服务端旧到没有组合接口，请更新 KFSnet |
| SAA 连接失败 | 确认 HugoBridge 已安装并重启希沃管家、桥端口 18923 已放行、token 正确；详见 HugoBridge README |
| 覆盖安装失败/签名冲突 | v0.3.0 换用了新的发布密钥，v0.2.1 与 debug 测试包需先卸载再安装；之后同一发布密钥签名的版本可正常覆盖升级 |

---

## 8. 许可证

GNU GPL-3.0-or-later，见 [LICENSE](LICENSE)。第三方声明见 [NOTICE](NOTICE)。
