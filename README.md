# BYD-autoSplit（车机分屏助手）

面向 **21 款比亚迪宋 PLUS DM-i**（DiLink 3.0 / Android 10 / `trinket` / 1920×1080 横屏车机）的本地分屏工具：
**左 2/3 + 右 1/3 双自由窗（freeform）**，默认左侧高德地图、右侧酷我音乐；在桌面点应用图标可切换为**单应用全屏**（等价点 freeform 标题栏最大化按钮），再点 AutoSplit 图标即可**不重启应用**恢复左右分屏。

- 当前版本：**v3.2**（`versionCode 23`）
- 安装包：[`apk/AutoSplit-v3.2-debug.apk`](apk/AutoSplit-v3.2-debug.apk)（2,767,039 字节，SHA-256 `43e70d785d2f748f7b3cbf532e204ea85470b81b543345cf89e9026d09f7c43d`）
- 全版本变更记录：[`CHANGELOG.md`](CHANGELOG.md)

> 仅针对上述车型/ROM 验证，其他 Android 10 车机可参考但需自行测试。debug 签名，仅供个人学习与测试，使用风险自负。

---

## 功能特性

- **左右分屏**：可自由选择 A/B 应用（默认高德 `com.autonavi.amapautp`、酷我 `cn.kuwo.kwmusiccazz`），8 个坐标参数可编辑、可预览蒙版，按实际 `wm size` 等比缩放。
- **桌面点 A/B 图标 → 单应用全屏**：
  - 把该应用任务 `cmd activity stack move-task` 搬入全屏标准栈（等价于点击 freeform 标题栏最大化按钮）；
  - 无 freeform 标题栏，`am stack resize` 收进迪友桌面顶部/底部悬浮栏之间 `[0,48][1920,990]`，应用画面完整显示（高德顶部 HUD、底部「继续导航」按钮，酷我底部播放条都不会被挡）；
  - 手动点标题栏最大化按钮时，前台轮询也会约 2 秒内自动收进可见区；
  - v3.1 起最大化接受系统对全屏占位页的实际落点（新建全屏栈 / 已有全屏栈 / 直接翻转焦点 freeform 栈），并主动关闭占位页、跳过占位期间的前台判定，避免原生栏误恢复与迪友栏重叠；
  - v3.2 起从单应用全屏的 A 直接点迪友悬浮栏/桌面上的 B 也视为“从桌面启动”，B 同样进入单应用全屏（不会出现 B 停在左 2/3、A 变错位背景或消失只剩桌面）。
- **回分屏不重启应用**：
  - 点桌面 AutoSplit 图标（或设置页「保存并执行」）→ service 自动恢复左右分屏；
  - 已在全屏栈的任务通过**透明占位页** `StackSeedActivity` 新建 freeform 栈，再用 `cmd activity stack move-task` 搬回并 `task resize` 定位，**不 force-stop、不重启应用**；
  - A/B 各自独占 freeform 栈，避免共栈导致 multi-resume 丢失或整栈被最大化；
  - 静默恢复：保留设置页实例在后台以维持原生栏隐藏，窗口 `alpha=0` 不闪设置页（v2.4），并抑制隐藏设置页带出的输入法键盘（v3.0）。
- **原生栏隐藏（方案 2）**：
  - 分屏/单应用全屏且前台为 A/B 时，写 `settings put global policy_control 'immersive.full=*:immersive.preconfirms=*'`，隐藏系统原生 `StatusBar` / `NavigationBar0`，只保留迪友桌面自己的顶部/底部 `APPLICATION_OVERLAY` 悬浮栏；
  - 回桌面、AutoSplit 设置页或其它应用时恢复 `policy_control` 原值；停止分屏/竖屏时恢复；开机由 `BootReceiver` 发送 `ACTION_CLEANUP_BARS` 复位。
- **中缝小圆圈**：
  - 放在左侧窗口内部贴近中缝（圆心距左窗右边 99px：30dp 缩放手势带 45px + 半径 36px + 安全余量），**避开 Android 10 系统 30dp 缩放手势带**，防止 `TaskPositioner.unregister` NPE 导致 system_server 崩溃重启；
  - **单击**打开设置页；**长按**在后台抓取只读状态快照。
- **一键排查 / 状态快照**：
  - 设置页「一键排查」：不切前台，后台执行几十条只读 `dumpsys`/`am`/`settings` 命令，报告写入 `Download/AutoSplit-diag-*.txt` + App 私有目录；
  - 长按小圆圈 / 通知栏「一键测试」：只读状态快照（`am stack list`、焦点、`policy_control`、AppLog），写入 `Download/AutoSplit-probe-*.txt`。
- **其它**：
  - 竖屏自动停止分屏并回桌面（`input keyevent 3`）；
  - 开机自启可选；
  - 自实现 ADB 客户端（无需 root/第三方工具），参考 BYDMate 的授权流程：首次弹窗点「允许」后密钥写入车机 `adb_keys` 永久复用，不再反复弹窗；
  - 零第三方依赖（无 AndroidX/Compose/Retrofit），APK 约 2.6 MB。

---

## 使用方法

1. **安装**：将 `apk/AutoSplit-v3.2-debug.apk` 拷到车机安装（甲壳虫 ADB 文件管理 / `adb install -r`）。
2. **首次授权 ADB**：
   - 打开应用，点「连接 ADB」（默认连本机 `127.0.0.1:5555`）；
   - 车机弹出「是否允许 USB 调试」时勾选「一律允许使用这台计算机进行调试」再点「允许」（60 秒内点完）；
   - 之后应用会把 RSA 密钥保存在应用私有目录 `files/adb_keys/` 并写入车机信任列表。
3. **选择应用与坐标**：
   - 点「选择…」进入应用列表，分别选择左侧（2/3，默认高德）和右侧（1/3，默认酷我）；
   - 可修改 8 个坐标数字，点「预览蒙版」检查位置，点「保存」或「保存并执行」。
4. **开始分屏**：点「保存并执行」→ 服务执行 `start --windowingMode 5` + `task resize`，两个应用出现左右分屏，原生栏隐藏，只露迪友桌面栏。
5. **单应用全屏**：按 Home 回桌面，点高德/酷我图标 → 该应用进入单应用全屏（无标题栏、画面在迪友上下栏之间）。
6. **恢复分屏**：按 Home 回桌面，点 **AutoSplit 图标** → 自动恢复左右分屏（不闪设置页、不弹输入法、不重启应用）。
7. **回到设置页**：单击左窗内的小圆圈（或点通知栏「车机分屏」）→ 进入设置页；长按小圆圈 → 后台状态快照。
8. **停止分屏**：设置页点「停止分屏」→ 恢复原生栏、应用窗口复原整屏；车机转竖屏时也会自动停止并回桌面。
9. **可选**：勾选「开机自动分屏」后，开机广播会启动服务；开机时还会自动清理上次遗留的 `policy_control`。

> 若车机重启后车机把应用杀掉了，重新打开 AutoSplit 即可。

---

## 工作原理

- **通道**：应用内用 Kotlin 手写 ADB 客户端，通过本机回环 `127.0.0.1:5555` 以 shell 身份执行 `cmd activity ...` / `settings ...` / `dumpsys ...` 等命令（不需要 root，也不需要 PC）。
- **启动/搬运窗口**：
  - 新任务：`cmd activity start --windowingMode 5 -n <pkg>/<act>`（freeform）；
  - 分屏定位：`cmd activity task resize <taskId> <l> <t> <r> <b>`；
  - 最大化：`cmd activity stack move-task <taskId> <全屏栈id> true` + `cmd activity stack resize <全屏栈id> 0 48 1920 990`；
  - 恢复 freeform：启动透明占位页 `StackSeedActivity`（`--windowingMode 5 --activity-multiple-task`）新建栈 → `stack move-task` 搬入 → 占位页 `onPause` 自动 `finish()` → `task resize`。
- **性能**：ActivityManager 命令优先走原生 `cmd activity`（直接 binder 到 system_server），不可用时自动回退 `am`；`DeviceInfo` 缓存 5 分钟；恢复路径只做必要命令。
- **系统栏**：`global policy_control` 沉浸式 + 前台轮询（桌面 600ms、其它 2s）按当前前台包名切换；原值保存在配置中，停止/开机恢复。
- **诊断**：`AppLog` 400 条环形日志写入状态快照/排查 TXT；所有关键命令都有 `[eng]`/`[max]`/`[fit]`/`[bars]` 日志。

---

## 构建

环境（已验证）：

| 组件 | 版本 / 位置 |
|---|---|
| Android Studio | 2026.2.3（JBR = JDK 25） |
| Gradle | 9.9.4 |
| Android Gradle Plugin | 9.5.3（AGP 9 内置 Kotlin，不能再 apply `kotlin-android`） |
| compileSdk / minSdk / targetSdk | 36 / 29 / 29 |

```bash
# Windows 下（需设置 JAVA_HOME 指向 Android Studio 自带 JBR，gradle 加入 PATH）
gradle assembleDebug
# 或直接运行 build.bat（自动设置 JAVA_HOME/GRADLE 并复制 APK）
```

注意事项：
- 工程路径含中文时 AGP 默认会拒绝构建，已在 `gradle.properties` 设置 `android.overridePathCheck=true`（无 NDK/CMake）。
- APK 产物：`app/build/outputs/apk/debug/app-debug.apk`。

---

## 目录结构

```
BYD-autoSplit/
├── README.md                       # 本说明
├── CHANGELOG.md                    # v1.0 ~ v3.2 全版本变更记录
├── apk/
│   └── AutoSplit-v3.2-debug.apk    # 最新安装包
├── build.gradle / settings.gradle / gradle.properties / build.bat
└── app/
    ├── build.gradle
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/lzz/autosplit/
        │   ├── SplitApp.kt
        │   ├── adb/AdbClient.kt, AdbKey.kt          # 自实现 ADB 协议 / RSA 授权
        │   ├── core/Config.kt, DeviceInfo.kt, TaskRepository.kt,
        │   │        SplitEngine.kt, Diagnostics.kt, AppLog.kt
        │   ├── service/SplitService.kt, BootReceiver.kt
        │   └── ui/SettingsActivity.kt, AppPickerActivity.kt,
        │            ShellConsoleActivity.kt, PreviewActivity.kt,
        │            PreviewMaskView.kt, CircleHandleView.kt, StackSeedActivity.kt
        └── res/                                    # 布局、图标、字符串
```

---

## 已知限制与注意事项

- 仅面向 Android 10 / 1920×1080 / DiLink 3.0 车机实测；需车机开发者选项中 freeform 相关开关（`enable_freeform_support`、`force_resizable_activities`、`enable_non_resizable_multi_window`）已为开启状态并重启生效。
- 竖屏模式下不工作（符合原需求：竖屏自动停止分屏并回桌面）。
- 高德在车机上入口为 `com.autonavi.auto.remote.fill.UsbFillActivity`，酷我为 `cn.kuwo.kwmusiccar.ui.WelcomeActivity`；不同版本车机包名/入口可能不同。
- Android 10 AOSP 的 freeform 外侧 30dp 是系统缩放手势带，点击会触发 `TaskPositioner` NPE 重启（system_server 崩溃）；本应用已把中缝小圆圈放入左窗内部避开，**请勿在窗口边缘外侧 30dp 区域放置悬浮按钮**。
- 隐藏原生栏依赖 `policy_control` 全局设置；若车机 ROM 修改了系统 UI 行为可能无效；停止分屏/重启后应用会尽量恢复原值，但极端情况下可手动 `settings delete global policy_control`。
- 调试版（debug 签名）仅供个人测试；使用本工具造成的任何车辆/系统问题由使用者自行承担。

---

## 致谢

- ADB 授权握手与密钥持久化思路参考 BYDMate（StartReminder）项目。
- Android 10 窗口/栈行为参考 AOSP `android-10.0.0_r41` 源码。
- 详细调试过程与版本迭代见 [`CHANGELOG.md`](CHANGELOG.md)。
