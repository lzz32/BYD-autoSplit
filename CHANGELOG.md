# AutoSplit（车机分屏助手）版本变更记录

- 适配设备：21 款宋 PLUS DM-i 车机（Android 10 / `trinket` / 1920×1080）
- 默认分屏应用：左侧 2/3 高德地图（`com.autonavi.amapautp`），右侧 1/3 酷我音乐（`cn.kuwo.kwmusiccazz`）
- 记录范围：v1.0（2026-12-14）～ v3.2（2026-12-25）
- 说明：
  - v1.2～v2.9 本机保留了 APK（见文末「APK 归档表」）；**v1.0、v1.1、v1.5、v1.6、v1.7 的原 APK 未保留**（历史文件缺失）。
  - v1.0、v1.1 与 v1.5～v1.7 的部分过程发生在本机会话记录之外，对应条目依据 `分屏APP-开发方案.md`、README、v1.4/v1.8 APK 差异及用户反馈整理；无法还原的细节已注明「记录缺失」。
  - 从 v2.5 起，每个版本已在 `AutoSplit-backups/` 下独立备份（APK + 版本说明）。

## 版本总览

| 版本 | versionCode | 构建时间 | 主题 | 本地 APK |
|---|---|---|---|---|
| v1.0 | 1 | 2026-12-14 | 首个完整可用版本（基础分屏/设置/预览/中缝长按） | 未保留 |
| v1.1 | 2 | 2026-12-15 上午前 | 安装测试包；旧 ADB 鉴权实现（细节记录缺失） | 未保留 |
| v1.2 | 3 | 2026-12-16 08:26 | 按 BYDMate 重写 ADB 授权（PKCS#8 密钥 / NONEwithRSA / 单次弹窗） | ✅ |
| v1.3 | 4 | 2026-12-16 18:59 | 修复酷我铺满全屏 + 回桌面点 AutoSplit 图标不恢复分屏 | ✅ |
| v1.4 | 5 | 2026-12-16 19:16 | 移除长按中缝，改为中缝 48dp 小圆圈单击回设置页 | ✅ |
| v1.5 | 6 | 2026-12-16 19:20–19:53 | 重启风险加固（安全模式跳过 remove/force-stop）+ 诊断工具 | 未保留 |
| v1.6 | 7 | 2026-12-16 19:53–20:44 | 诊断命令/稳定性迭代（记录缺失） | 未保留 |
| v1.7 | 8 | 2026-12-16 20:44 前 | 同上（用户确认已更新到 1.7，点设置仍重启） | 未保留 |
| v1.8 | 9 | 2026-12-16 20:53 | 小圆圈移入左窗内部，修复 Android 10 TaskPositioner NPE 重启 | ✅ |
| v1.9 | 10 | 2026-12-17 19:04 | 设置页「一键排查」+ `Diagnostics` 报告写入 Download | ✅ |
| v2.0 | 11 | 2026-12-17 19:15 | 修复回桌面点 AutoSplit 图标后右侧酷我几秒后铺满 + 新增 AppLog | ✅ |
| v2.1 | 12 | 2026-12-17 20:13 | 分屏时隐藏系统原生状态栏/导航栏（policy_control 沉浸式，保留迪友栏） | ✅ |
| v2.2 | 13 | 2026-12-17 20:43 | 方案 2：原生栏随前台显隐（仅分屏 A/B 前台时隐藏） | ✅ |
| v2.3 | 14 | 2026-12-17 21:26 | ACTION_RESTORE 保留设置页实例不 finish，原生栏保持隐藏 | ✅ |
| v2.4 | 15 | 2026-12-17 23:20 | 静默恢复不闪设置页：窗口 alpha=0 + 懒加载 UI | ✅ |
| v2.5 | 16 | 2026-12-18 00:05 | 一键测试 probe（长按小圆圈 / 通知栏按钮），实测窗口搬运行为 | ✅ |
| v2.6 | 17 | 2026-12-18 08:43 | 桌面点 A/B 搬入全屏栈（等价最大化）；回分屏用透明占位页新建 freeform 栈搬回；只读快照 | ✅ |
| v2.7 | 18 | 2026-12-18 21:47 | 全屏栈 `am stack resize` 收进迪友上下悬浮栏之间 `[0,48][1920,990]` | ✅ |
| v2.8 | 19 | 2026-12-18 22:03 | 修复底部可见区计算（不再依赖沉浸式下变成 1080 的 `appB`，按底栏 90px） | ✅ |
| v2.9 | 20 | 2026-12-18 22:17 | 切换加速：ActivityManager 命令改走原生 `cmd activity`，精简单应用全屏链路 | ✅ |
| v3.0 | 21 | 2026-12-19 14:38 | 修复桌面点 AutoSplit 图标恢复分屏时隐藏设置页带出输入法弹窗；恢复分屏快速路径 + 设备信息缓存缩短黑屏 | ✅ |
| v3.1 | 22 | 2026-12-25 19:16 | 修复桌面点高德导航悬浮窗无法单应用全屏（占位栈落点误判）+ 占位页滞留前台导致原生栏与迪友栏重叠 | ✅ |
| v3.2 | 23 | 2026-12-25 19:25 | 修复单应用全屏(酷我)→点另一个分屏应用(高德)时高德不最大化、酷我变错位背景/消失只剩左2/3+桌面 | ✅ |

---

## v1.0（versionCode 1）— 2026-12-14 — 首个完整可用版本

> 本机会话记录缺失，APK 未保留；根据 `分屏APP-开发方案.md`、`README.md` 与后续代码整理。

- 实现基础分屏 App：设置页、ADB 连接（自实现 ADB 二进制协议，连本地 `127.0.0.1:5555`）、应用选择器（默认高德/酷我）、8 个坐标输入框、坐标预览蒙版、保存并执行、停止分屏、调试控制台（Shell 命令）。
- 坐标系：以 1920×1080 为基准保存（默认左 `[10,60][1270,990]`、右 `[1290,60][1910,990]`），运行时按 `wm size` 等比缩放。
- 分屏方式：`am start --windowingMode 5 -n <pkg>/<act>` 建自由窗任务 + `am task resize` 定位；`DeviceInfo` 读取分辨率/可用区/旋转；`TaskRepository` 解析 `am stack list`。
- 竖屏自动停止分屏并回桌面（`input keyevent 3`）；开机自启可选（`BootReceiver`）。
- 初步的中缝长按热区（`SplitService.showDivider()` 放 `TextView` 长按打开设置页），后续 v1.4 废弃。
- 涉及文件：`SplitApp.kt`、`adb/AdbKey.kt`、`adb/AdbClient.kt`、`core/Config.kt`、`core/DeviceInfo.kt`、`core/TaskRepository.kt`、`core/SplitEngine.kt`、`service/SplitService.kt`、`service/BootReceiver.kt`、`ui/SettingsActivity.kt`、`ui/AppPickerActivity.kt`、`ui/ShellConsoleActivity.kt`、`ui/PreviewActivity.kt`、`ui/PreviewMaskView.kt`、布局与 Manifest、README、开发方案文档。

## v1.1（versionCode 2）— 2026-12-15 — 安装测试包

- 用户 12-15 11:37 提供 `app-debug-v1.1.apk`；至 12-15 22:21 `build.gradle` 为 `versionCode 2 / versionName "1.1"`。
- **详细变更记录缺失**（当时的会话记录未保存在本机）。已知该版本仍使用旧 ADB 鉴权实现（`filesDir/adb_key.bin` 自定义密钥、`SHA1withRSA(token)`），存在“弹窗点允许后仍连接失败、每次重连多次弹窗”的问题，v1.2 重写解决。
- 原 APK 未保留。

## v1.2（versionCode 3）— 2026-12-16 08:18–08:26 — ADB 授权重写（对齐 BYDMate）

- 背景：用户反馈 ADB 连接反复弹窗且点允许仍失败；参考 BYDMate（StartReminder）的 `AdbProtocolClient` / `AdbKeyStore` 重写。
- `adb/AdbKey.kt`：
  - 密钥改存 `filesDir/adb_keys/adb_key.priv`（PKCS#8）与 `adb_key.pub`（X.509），生成一次永久复用；
  - 签名改为 `NONEwithRSA(ADB_AUTH_PADDING(15B) ‖ token)`；
  - 公钥串改为 `base64(524B ADB 公钥结构) + " autosplit@dilink\0"`。
- `adb/AdbClient.kt`：
  - `A_CNXN` 改为 `version=0x01000001 / maxdata=262144 / payload="host::\0"`；
  - 首包分支：`A_CNXN` 直连、`A_AUTH(TOKEN)` 走认证、`A_STLS` 明确报错“不支持无线调试型 adbd”；
  - 认证同一连接完成：发签名 → 需要时发公钥 → 读超时放宽到 60s 等用户点「允许」→ 收 `CNXN` 成功；
  - 删除“失败自动重连 3 次”，改为一次连接只弹一次窗；新增失败归类 `UNREACHABLE` / `AUTH_REJECTED` 与端口探测，设置页显示握手阶段。
- 涉及文件：`adb/AdbKey.kt`、`adb/AdbClient.kt`、`ui/SettingsActivity.kt`、README。
- 结果：用户 12-16 18:56 确认 ADB 权限可正常连接。

## v1.3（versionCode 4）— 2026-12-16 18:56–18:59 — 修复酷我铺满全屏 + 回桌面点图标不恢复分屏

- 问题 1：酷我已在全屏栈有旧任务时，`am start --windowingMode 5` 只会把旧任务提前台，不会搬进 freeform 栈，随后 `am task resize` 报 `resizeTask not allowed`，导致酷我铺满全屏。
  - `SplitEngine` 新增 `ensureNoNonFreeformTask`：启动前先 `am stack list`，若已有非 freeform task 先 `am task remove`；再 `--windowingMode 5` 启动；若仍为 fullscreen 则 `am force-stop` 后重试一次；只有确认 `mode=freeform` 才执行 `am task resize`，失败明确写日志。
- 问题 2：`SettingsActivity` 为 `singleTop`，从桌面点图标走 `onNewIntent` 而不走 `onCreate`，原恢复判断只在 `onCreate`，导致回到设置页而非分屏。
  - `SettingsActivity` 增加 `onNewIntent` 同样调用 `tryRestoreFromLauncher`；中缝长按打开设置带 `EXTRA_OPEN_SETTINGS=true` 不触发自动恢复；`SplitService.applySplit` 提前置 `cfg.running=true`。
- 涉及文件：`core/SplitEngine.kt`、`ui/SettingsActivity.kt`、`service/SplitService.kt`、`app/build.gradle`。
- 结果：两个问题修复；随后用户报告长按中缝会重启 → v1.4 改为小圆圈。

## v1.4（versionCode 5）— 2026-12-16 19:15–19:16 — 移除长按中缝，改为中缝小圆圈单击

- 新增 `ui/CircleHandleView.kt`：自绘 48dp 圆形按钮（深色半透明底 + 浅色描边 + 中间三个点，按下变亮），**只有普通 `OnClickListener`，无任何长按监听**。
- `SplitService.showDivider()` 重写：去掉覆盖整条中缝的透明 `TextView`，只在中缝圆心放一个 72×72px 圆形 View，两侧窗口触摸不再被长条遮挡。
- 单击小圆圈带 `EXTRA_OPEN_SETTINGS=true` 打开设置页；同步设置页悬浮窗授权说明、Manifest 注释、README 文案。
- 涉及文件：`ui/CircleHandleView.kt`（新增）、`service/SplitService.kt`、`ui/SettingsActivity.kt`、`AndroidManifest.xml`、README。

## v1.5（versionCode 6）— 2026-12-16 19:20–19:53 — 重启风险加固 + 诊断工具

> 本版本在本机会话记录之外更新；以下依据 `分屏APP-开发方案.md` §15.4 与 v1.4/v1.8 APK 差异整理。

- 背景：打开设置页/执行恢复后车机会重启；审计 shell 命令风险（`am task remove`、`am force-stop` 对可见 freeform task 风险最高）。
- `SplitEngine.apply(cfg, destructive)` 新增**安全模式**（`destructive=false`）：跳过 `am task remove` / `am force-stop`；`isProtectedPkg()` 拦截系统/桌面/输入法包。
- `SplitService`：`ACTION_RESTORE`（桌面点图标恢复、横屏重排）与 `ACTION_DIAG` 走安全模式；仅「保存并执行」走 `ACTION_APPLY`（destructive 兜底）。
- `ShellConsoleActivity` 新增「一键诊断（导航栏/重启）」按钮：执行 20+ 条只读命令，结果写到 `/sdcard/Android/data/com.lzz.autosplit/files/diag_<时间>.txt`（含 `dumpsys window windows`、`dumpsys dropbox` 崩溃日志等）。
- 涉及文件（按文档与 APK 差异）：`core/SplitEngine.kt`、`service/SplitService.kt`、`ui/ShellConsoleActivity.kt`、`分屏APP-开发方案.md`。
- 结果：重启仍复现，后续定位为 Android 10 系统 `TaskPositioner` NPE（v1.8 修复）。

## v1.6（versionCode 7）— 2026-12-16 19:53–20:44 — 诊断/稳定性迭代

- **本机会话无记录、APK 未保留**；用户 20:44 确认“目前已经更新到 1.7 版本”。v1.5→v1.8 之间 APK 差异可确认：
  - `ShellConsoleActivity` 诊断命令扩充（`dumpsys dropbox --print system_server_crash/system_server_watchdog/data_app_crash`、`dumpsys input | grep FocusedWindow/FocusedApplication`、`dumpsys window windows | grep ty=2038`、`dumpsys window displays | grep mCurrentFocus/mFocusedApp/mRotation/mAppBounds`、`am stack list` 等）；
  - 安全模式/受保护包文案落地；
  - 其余 v1.6 与 v1.7 各自的具体改动无法从现有记录精确区分（版本号 vc7/vc8）。

## v1.7（versionCode 8）— 2026-12-16 20:44 前 — 同上

- 同 v1.6：原始记录缺失、APK 未保留。
- 用户 12-16 20:44 反馈：分屏成功后点设置按钮返回设置界面仍必触发 Android 系统/桌面重启；提供了 dropbox 诊断 TXT，据此在 v1.8 定位根因。

## v1.8（versionCode 9）— 2026-12-16 20:44–20:56 — 小圆圈移入左窗内部，修复 TaskPositioner NPE 重启

- 根因：dropbox 中 4 次 `system_server_crash` 均为 `TaskPositioner.unregister()` 对 null 调 `IBinder.unlinkToDeath`。Android 10 freeform 窗口**外侧 30dp（240dpi 下 45px）是系统缩放手势带**；点在两窗之间的中缝/小圆圈会触发 `TaskTapPointerEventListener.handleTapOutsideTask` → `TaskPositioningController.startPositioningLocked` → NPE 杀死 `system_server` → 车机重启。
- 修改 `SplitService.showDivider()`：
  - 不再按配置坐标把圆圈放在 20px 中缝；改用 `engine.tasks()` 真实的 freeform task bounds + `DeviceInfo` 计算宿主窗口；
  - 圆圈放进**左窗内部紧贴中缝**，圆心距左窗右边沿 99px（30dp 手势带 45px + 半径 36px + 安全余量 18px），垂直居中；确保不落入两侧窗口 45px 缩放手势带；
  - 若拿不到窗口 bounds 则退回按分辨率缩放配置坐标。
- `SplitEngine` 新增 `findTask(pkg)` 供定位；README 更新说明。
- 涉及文件：`service/SplitService.kt`、`core/SplitEngine.kt`、README。

## v1.9（versionCode 10）— 2026-12-17 18:59–19:05 — 一键排查 Diagnostics + 报告写 Download

- 设置页「② ADB 通道」新增「一键排查」按钮（`ACTION_DIAG`）：不读/不改表单，自动 `finish()` 设置页 → 服务等 0.7s 以非破坏性方式把左右分屏窗口带回前台 → 等 1.3s 执行只读 adb 命令采集 → 写入报告。
- 报告保存两份：系统公共目录 `/sdcard/Download/AutoSplit-diag-<yyyyMMdd_HHmmss>.txt`（MediaStore.Downloads，失败则 adb shell 分块写同路径）与 App 私有 `files/diag/` 备份；Toast 显示路径。
- 报告内容：头部（时间/App 版本/配置/ADB 状态）；自动解析的窗口摘要（`#编号 / 窗口名 / ty / frame / layer / visible / flags / touchableRegion`）；几十条原始只读命令（getprop、wm size/density/overscan、dumpsys window displays/windows/policy、焦点、`am stack list`、dumpsys input、statusbar、settings secure/global/system、pm list packages、ps、SurfaceFlinger --list、logcat/logcat -b crash、dydesktop 包信息等）。
- 新增 `core/Diagnostics.kt`；设置页布局新增按钮；`ShellConsoleActivity` 原「一键诊断」复用同一逻辑；`SplitService` 增加 `ACTION_DIAG`。
- 结果：报告确认迪友桌面底部 overlay `[0,990][1920,1080]`（layer 121000）与原生 `NavigationBar0`（layer 231000）完全重叠、touchableRegion 均为整条。

## v2.0（versionCode 11）— 2026-12-17 19:13–19:15 — 修复回桌面点 AutoSplit 图标后右侧酷我铺满 + AppLog

- 根因：`pollForeground()` 先判断 6 秒静默期并直接 return，期间不刷新 `lastForeground`（仍停在桌面）；静默期过后把 apply 最后带到前台的右侧酷我误判为“从桌面点了酷我图标”，执行 `am task resize` 铺满全屏。
- 修复 `pollForeground`：**先读 `resumedPackage()` 并更新 `lastForeground`，再判断静默期**；静默期后 `prev == pkg` 不再误触发；`applySplit()` 完成后显式 `lastForeground = ""` 清掉残留桌面状态（同时修复桌面点图标铺满仍有效）。
- 新增 `core/AppLog.kt`：400 条环形缓冲日志（`[settings]` / `[service]` / `[apply]` / `[poll]` / `[bars]` 等），同步 logcat（tag=AutoSplit），并写入排查 TXT 的「App 内部运行日志」。
- 涉及文件：`service/SplitService.kt`、`core/AppLog.kt`（新增）、`core/Diagnostics.kt`、`ui/SettingsActivity.kt`。

## v2.1（versionCode 12）— 2026-12-17 20:09–20:13 — 分屏时隐藏系统原生栏（policy_control 沉浸式）

- 设置页「⑤ 行为选项」新增勾选「分屏时隐藏系统原生状态栏/导航栏（保留迪友桌面栏）」，`Config.hideSystemBars` 默认开启。
- `SplitService`：
  - `applySystemBars()`：`settings get global policy_control` 保存原值到 `Config.savedPolicyControl` 并置 `sysBarsOverridden=true`，再写 `settings put global policy_control 'immersive.full=*:immersive.preconfirms=*'`；
  - `restoreSystemBars()`：原值为空/`null` → `settings delete global policy_control`，否则写回原值，清除标记；
  - 停止分屏 / 关闭勾选 / 竖屏停止时恢复；`BootReceiver` 开机收到 `BOOT_COMPLETED` 先发 `ACTION_CLEANUP_BARS` 复位，防止重启后原生栏一直隐藏；
  - 所有动作写 `[bars]` 日志。
- `Diagnostics` 移除会报错的 `wm overscan` 排查命令。
- 涉及文件：`core/Config.kt`、`service/SplitService.kt`、`service/BootReceiver.kt`、`ui/SettingsActivity.kt` + 布局、`core/Diagnostics.kt`。
- 结果：设置页「保存并执行」能隐藏原生栏；但回桌面再点 AutoSplit 图标恢复分屏后原生栏又出现 → v2.2 改方案 2。

## v2.2（versionCode 13）— 2026-12-17 20:36–20:44 — 方案 2：原生栏随前台显隐

- `pollForeground()` 新增：
  - `isSplitApp = (pkg == 左应用 || pkg == 右应用)`；
  - `desktopTap = 非静默 && prev 是桌面 && isSplitApp`（即将单应用全屏）；
  - 原生栏：`isSplitApp && !desktopTap` 时保持隐藏（已隐藏不重复写 settings）；回桌面 / AutoSplit 设置页 / 其它应用 / desktopTap 单应用全屏时恢复原生栏。
- `applySplit()` 开头先隐藏原生栏避免闪一下；「一键排查」退回分屏后补 `applySystemBars`；停止分屏/竖屏/开机清理逻辑保留；显隐动作写 `[bars] poll:` 日志。
- 涉及文件：`service/SplitService.kt`。
- 结果：回桌面/设置页原生栏恢复；但“桌面点 AutoSplit 图标恢复分屏”仍会让原生栏冒出来（v2.3 修复）。

## v2.3（versionCode 14）— 2026-12-17 21:10–21:26 — ACTION_RESTORE 保留设置页实例不 finish

- 根因（结合 2.2 诊断）：从桌面点 AutoSplit 图标恢复时报告里 `mLastSystemUiFlags=0x1608`（丢失 `HIDE_NAVIGATION/FULLSCREEN`），`NavigationBar0`/`StatusBar` 又变 SHOWING。AOSP 10 `DisplayPolicy.updateSystemBarsLw()` 在 freeform 栈可见时会清掉可清除的沉浸 flags；对比「保存并执行」（设置页还活着）能保持隐藏，差异在于 `tryRestoreFromLauncher()` 里立即 `finish()` 了 SettingsActivity。
- 修改：
  - `SettingsActivity.tryRestoreFromLauncher()` **去掉 `finish()`**，保留 SettingsActivity 实例在后台；由 service 的 `am start` 把分屏窗口带到前台盖住设置页；
  - 新增 `ensureUi()` 懒初始化：自动恢复时不创建表单；之后单击小圆圈（带 `EXTRA_OPEN_SETTINGS` 走 `onNewIntent`）再初始化/刷新设置页；
  - `SplitService.applySplit()` 结束追加 `[apply] display state: mCurrentFocus=… | mLastStatusBarVisibility=…` 日志。
- 涉及文件：`ui/SettingsActivity.kt`、`service/SplitService.kt`。
- 结果：原生栏保持隐藏；但点图标会先显示设置页约 0.5 秒 → v2.4。

## v2.4（versionCode 15）— 2026-12-17 23:18–23:21 — 静默恢复不闪设置页

- `SettingsActivity.onCreate`：若“分屏运行中 + 从桌面点图标”，**不调用 `setContentView`、不加载布局**，将窗口 `WindowManager.LayoutParams.alpha = 0f`（整窗透明，实例保留继续维持原生栏隐藏），再启动 `ACTION_RESTORE`。
- 新增 `showSettingsUi()`：真正要显示设置页时先恢复 `alpha = 1f`；首次才 `setContentView` + `bind` + 连接 ADB，之后同一实例 `onNewIntent` 只刷新数值。小圆圈/通知带 `EXTRA_OPEN_SETTINGS` 或分屏未运行时正常进入设置页。
- 涉及文件：`ui/SettingsActivity.kt`。
- 结果：桌面点 AutoSplit 图标不再闪设置页；分屏/原生栏正常。随后用户反馈桌面点 A/B 单应用全屏存在 freeform 标题栏、底部被导航栏遮挡、原生栏与迪友栏重叠 → v2.5 先加后台一键测试，v2.6 修复。

## v2.5（versionCode 16）— 2026-12-17 23:46–2026-12-18 00:05 — 一键测试 probe

- 新增后台「一键测试」：**长按小圆圈约 1 秒** 或下拉通知栏「车机分屏」通知的 **「一键测试」** 按钮（`SplitService.ACTION_PROBE`），全程不切换前台页面（解决导航全屏时切甲壳虫抓不到现场的问题）。
- 执行并记录：
  - 先抓快照：`am stack list`、`mResumedActivity/mFocusedApp`、`mCurrentFocus/mLastStatusBarVisibility`、`policy_control`、左右目标 task 的 `stackId/mode/bounds`；
  - 情况 A（检测到非 freeform 目标任务）：试 `am task resize` → 不行再找现有 freeform 栈 `am stack move-task` + `resize`，每步前后快照；
  - 情况 B（正常 freeform 分屏）：找 fullscreen 标准栈试 `am stack move-task <左任务>`（模拟桌面点图标最大化）→ `am task resize` → 再搬回 freeform 栈 + resize，每步前后快照。
- 输出 `Download/AutoSplit-probe-<yyyyMMdd_HHmmss>.txt`（主）和 App 私有目录备份，摘要写入 AppLog；`Diagnostics` 新增 `saveTextToDownload/saveTextPrivate`。
- `desktopTap` 铺满后不再 `hideDivider()`，保留小圆圈供长按。
- 涉及文件：`service/SplitService.kt`、`core/Diagnostics.kt`、`ui/SettingsActivity.kt` 等。
- 实测结论（本版本 probe 报告）：
  - 全屏栈任务 `am task resize` 一律报 `resizeTask not allowed`；
  - `am stack move-task <task> <全屏栈> true` 等价点标题栏最大化（`bounds=[0,0][1920,1080]`、`mLastStatusBarVisibility=0x1606`）；
  - `am stack move-task <task> <freeform栈> true` 能把全屏任务搬回 freeform 并恢复上次自由窗 bounds，之后 `am task resize` 生效；
  - 旧 probe 把两应用搬进同一 freeform 栈后再点最大化，会让整条栈变成 fullscreen（两个 task 都在内、系统零 freeform 栈）。

## v2.6（versionCode 17）— 2026-12-18 08:20–08:44 — 桌面最大化/回分屏完整修复（占位栈方案）

- **桌面点 A/B 图标 → 单应用全屏**：
  - 不再 `am task resize` 铺在 freeform 里，而是把该应用任务 `am stack move-task <taskId> <全屏标准栈> true` 搬进全屏栈（等价标题栏最大化：无 freeform 标题栏、`bounds=[0,0][1920,1080]`、`0x1606`）；
  - 全屏栈优先复用已有的其它应用全屏栈，没有则用透明占位页新建专用全屏栈；
  - 原生栏策略：前台为 A/B（分屏或桌面点图标后的单应用全屏）都保持隐藏，只露迪友桌面栏；回桌面/设置页/其它应用才恢复；
  - 桌面状态轮询加速到 600ms；6 秒静默期内发生“桌面→A/B”切换会记 `pendingMaximizePkg`，静默期结束若仍前台则补做最大化。
- **点 AutoSplit 图标回分屏（`SplitEngine` 重写）**：
  - 任务已在独立 freeform 栈：`am start --windowingMode 5` 带到前台 + `am task resize`；
  - 非 freeform（全屏栈/最大化/旧状态）：新增 `StackSeedActivity` 透明占位页（`am start --windowingMode 5 --activity-multiple-task`）让系统必新建一条 freeform 栈 → `am stack move-task` 把任务搬进去 → 占位页被压后台 `onPause` 自动 `finish()`，任务移除、栈留给目标应用 → `am task resize` 精确定位；
  - **不再 force-stop 目标应用**恢复分屏（仅保存并执行的兜底路径保留旧 force-stop 重试）；A/B 各自独占 freeform 栈（发现共用会自动拆栈）；
  - 停止分屏对非 freeform 任务跳过 resize。
- 新增 `ui/StackSeedActivity.kt`（`exported=true`、`Theme.Translucent.NoTitleBar`、窗口 alpha=0、`onPause → finish()`、5 秒未暂停自动 finish 自清理），`AndroidManifest.xml` 注册。
- `SettingsActivity`：新增 `silentRestore` 标记（静默恢复时 `onResume` 不把 alpha 恢复为 1）；`onPause` 在 `running && restoreOnLaunch` 时保持 alpha=0，进一步防闪设置页。
- 「一键测试」改为**只读状态快照**（标题「AutoSplit 状态快照（只读，不改动窗口）」，含 am stack list / focus / display / policy_control / 设备 / AppLog 最近 80 条），不再做搬栈实验。
- 涉及文件：`core/SplitEngine.kt`（重写）、`service/SplitService.kt`、`ui/SettingsActivity.kt`、`ui/StackSeedActivity.kt`（新增）、`AndroidManifest.xml`、`app/build.gradle`。
- 结果：用户确认分屏/回分屏/原生栏/酷我都正常，但桌面点图标单应用全屏时应用画面伸到迪友上下悬浮栏下面（上下超出窗口）→ v2.7/v2.8。

## v2.7（versionCode 18）— 2026-12-18 21:38–21:47 — 全屏栈收进迪友上下栏之间的可见区

- 实测：全屏栈默认 bounds 为 `[0,0][1920,1080]`，会被迪友桌面顶部悬浮栏（48px）与底部导航栏（90px）盖住；`am stack resize <stackId> 0 48 1920 990` 可给全屏栈设置自定义 bounds，任务窗口随之收进 `[0,48][1920,990]`，仍无 freeform 标题栏。
- `TaskRepository`：解析 `Stack id=xx bounds=[l,t][r,b]` 保存为 `TaskInfo.stackBounds`。
- `SplitEngine`：
  - 新增 `visibleAppBounds()` / `fitFullscreenTask()`：幂等（stackBounds 已是目标不发命令）、同一栈失败 12 秒冷却；
  - `maximizeFromDesktop` 改为始终用透明占位页新建**专用全屏栈**，任务搬入后立即把全屏栈 resize 到可见区；
  - 恢复分屏/停止分屏时若原全屏栈仍有其它任务，复原为整屏 `[0,0][w,h]`，避免影响其它应用。
- `SplitService.pollForeground`：前台是 A/B 且任务是全屏栈但 bounds 不是可见区时（例如手动点 freeform 标题栏最大化按钮），轮询兜底 `fitFullscreenTask`，约 2 秒内收进可见区。
- 涉及文件：`core/TaskRepository.kt`、`core/SplitEngine.kt`、`service/SplitService.kt`、`app/build.gradle`。
- 结果：顶部遮挡解决；但底部边界误取了沉浸式下变成 1080 的 `DeviceInfo.appB`，实际 resize 成 `[0,48][1920,1080]`，底部 90px 仍被遮（高德缩放后的「继续导航」按钮不可见）→ v2.8。

## v2.8（versionCode 19）— 2026-12-18 21:58–22:03 — 修复底部可见区计算

- 原因：`policy_control` 沉浸式隐藏原生导航栏时，dumpsys 的 `mAppBounds` 会变成整屏到 1080；v2.7 用 `info.appB` 作底边，导致只收紧了顶部、底部仍是 1080。
- 修复 `visibleAppBounds()`：底部按迪友底部悬浮栏高度 90px（1080p 基准等比缩放）计算 `barTop = h - 90*h/1080`；只有 `appB` 比 `barTop` 更靠上时才采用 `appB`，否则用 `barTop`；目标固定 `[0,48][1920,990]`。
- 涉及文件：`core/SplitEngine.kt`、`app/build.gradle`。
- 结果：用户确认遮挡、导航栏重叠、酷我单应用无法全屏等问题都修复；单应用全屏高德/酷我完整显示。

## v2.9（versionCode 20）— 2026-12-18 22:12–22:17 — 加速单应用全屏切换

- 问题：桌面点图标从分屏小窗切到单应用全屏需 2～3 秒；链路上串行十几条 `am ...`，车机上每条 `am` 都要启动 `app_process/ART`。
- `AdbClient` 新增 `amCmd(args)`：优先用系统原生 `cmd activity ...`（直接 binder 到 system_server 执行同一 `ActivityManagerShellCommand`），首次检测 `cmd` 不存在/服务不可用自动回退 `am ...`；`TaskRepository` 与 `SplitEngine` 全部迁移（`stack list` / `stack move-task` / `stack resize` / `start` / `task resize` / `force-stop` / `stack remove`）。
- `SplitEngine.maximizeFromDesktop` 精简：
  - 只查 1 次 `stack list` 拿目标任务与候选全屏栈；
  - 优先复用已有其它应用的全屏栈（无需启动占位页），没有现成栈才用 `StackSeedActivity` 新建；
  - `stack move-task` 后紧接 `stack resize` 收进可见区，最后一次 `stack list` 核验；去掉多轮 `waitForTask`/`sleep`；仅在目标 `visible=false` 时 `start` 带前台；
  - `visibleAppBounds` 缓存 10 分钟并在 `apply` 时预热；`fitFullscreenTask` 去掉 400ms sleep 和二次 list。
- `SplitService`：`pollForeground` 在 `desktopTap` 时跳过额外 `findTask`；`Config` 新增 `savedPolicyControlKnown`，`policy_control` 原值只采集一次，桌面↔应用来回切换省去一次 `settings get`；`applySystemBars` 写失败回滚标记；`stopSplit` 恢复被收窄过的全屏栈为整屏。
- 涉及文件：`adb/AdbClient.kt`、`core/TaskRepository.kt`、`core/SplitEngine.kt`、`service/SplitService.kt`、`core/Config.kt`、`app/build.gradle`。
- 结果：用户实测切换问题已缓解；同时发现桌面点 AutoSplit 图标恢复分屏时会先黑屏、再弹出输入法键盘（v3.0 修复）。

## v3.0（versionCode 21）— 2026-12-19 14:30–14:38 — 修复静默恢复带出输入法弹窗 + 缩短恢复黑屏

- 现象（v2.9）：正常分屏 → 返回桌面 → 点 AutoSplit 图标恢复分屏时，先出现短暂黑屏，随后系统输入法键盘弹出来（设置页输入框），最后才显示分屏。
- 根因：
  - 输入法弹窗不是“需要输入”，而是 v2.4/v2.6 静默恢复机制的副作用：设置页实例曾被打开过（`uiReady=true`，界面里有坐标 EditText，用户之前点过输入框修改分屏位置）；从桌面点图标回到设置页实例时，`onNewIntent` 只把窗口 `alpha=0` 设透明，但窗口内 EditText 的焦点/输入法状态仍被系统恢复；系统输入法（IME）是独立窗口，不受应用窗口 alpha 影响 → 键盘弹出。直到 service 把分屏 freeform 窗口带到前台，设置页窗口失焦，IME 才收起。
  - 短暂黑屏是静默恢复期间隐藏的全屏设置页窗口（opaque 属性，只 alpha=0 透明）在分屏窗口起来之前盖住桌面造成的；之前 `DeviceInfo.probe`（`dumpsys window displays`）+ 多次等待/列表使这段过渡变长。
- `SettingsActivity` 修改：
  - 静默恢复（`tryRestoreFromLauncher`）时清掉输入框焦点 `currentFocus?.clearFocus()`、以 `InputMethodManager.hideSoftInputFromWindow` 收起输入法，并临时设置 `SOFT_INPUT_STATE_ALWAYS_HIDDEN`；
  - `onResume`（`silentRestore` 时）、`onWindowFocusChanged(true)`、以及分屏运行中 `onPause` 时再次兜底清焦点/收输入法（防止部分 ROM 自动恢复上次输入法状态）；
  - `showSettingsUi()` / 正常 `onResume` 真正显示设置页时把软键盘策略恢复为默认（`SOFT_INPUT_STATE_UNSPECIFIED`），设置页输入框照常可用。
- 恢复分屏提速（缩短黑屏）：
  - `SplitEngine` 增加 `DeviceInfo` 缓存（5 分钟；`apply/最大化/停止/圆圈定位` 共用，避免每次恢复都跑耗时的 `dumpsys window displays`）；旋转/重排时调用 `invalidateDeviceCache()`，保存并执行时强制重新探测；
  - `doSide` 正常 freeform 恢复路径走快速分支：`start --windowingMode 5` 后直接 `task resize`，不再 `waitForTask` 轮询、250ms sleep 和多次 stack list；统一在 `apply` 末尾做一次结果核对；
  - `SplitService.showDivider()` 使用缓存的 `engine.deviceInfo()`（不再在主线程直接 `DeviceInfo.probe`）。
- 涉及文件：`ui/SettingsActivity.kt`、`core/SplitEngine.kt`、`service/SplitService.kt`、`app/build.gradle`。
- 说明：黑屏本身是“保留隐藏设置页实例维持原生栏隐藏（v2.3 机制）”的过渡现象，已显著缩短；输入法弹窗属于已修复的 bug。

## v3.1（versionCode 22）— 2026-12-25 19:16 — 修复桌面点高德导航悬浮窗无法单应用全屏 + 原生栏与迪友栏重叠

- 现象（v3.0）：正常分屏 → 返回桌面 → 点迪友桌面上的高德导航悬浮窗，高德没有进入单应用全屏，而是停在左 2/3 自由窗（带 freeform 标题栏）+ 右侧桌面，同时系统原生状态栏/导航栏出现并与迪友上下栏重叠。
- 现场快照（`AutoSplit-probe-20261225_084605.txt`）：
  - `[poll] desktop-icon launch: pkg='com.autonavi.amapautp' task=382 mode=freeform stack=285` → `[max]` 启动全屏占位页：`cmd activity start --windowingMode 1 --activity-multiple-task -n com.lzz.autosplit/.ui.StackSeedActivity` → `[seed] onCreate task=390`，但 3.5s 后 `!! 等待占位栈超时（mode=fullscreen）` → `[max] !! 无法获得全屏栈，放弃最大化`；
  - 占位页（`com.lzz.autosplit`）短暂成为前台 → `[poll] prev='com.autonavi.amapautp' -> pkg='com.lzz.autosplit'` → `[bars] restore` 恢复原生栏；08:45:22 才由 `[fit]` 把已被翻转成全屏的 stack 285 收进 `[0,48][1920,990]`；再次点击同样失败，最终停在左 2/3 + 原生栏重叠。
- 根因：
  1. `createSeedStack(WINDOWING_MODE_FULLSCREEN)` 只认「栈 id 不在启动前集合里、mode=fullscreen 的占位任务」。实测该 ROM 对 `--windowingMode 1` 的落点并不总是“新建全屏栈”：可能放进已有全屏栈（如设置页栈 288），或直接把当前焦点 freeform 栈（高德 stack 285）翻成全屏——两种都会被误判为超时；
  2. 失败返回后占位页仍在前台（要等 5 秒自动 finish 才退出），轮询把 `com.lzz.autosplit` 当成“离开分屏”→ 恢复原生状态栏/导航栏，与迪友悬浮栏重叠；
  3. 最大化失败后没有兜底，高德留在左 2/3 freeform，体感就是“点了悬浮窗没全屏、原生栏还出来了”。
- 修复：
  - `SplitEngine.maximizeFromDesktop` 启动全屏占位页后，在 1.6s 内轮询 `am stack list` 并**接受系统实际落点**：① 目标任务自己已变 fullscreen（ROM 直接翻转焦点栈）→ 不再 move-task，直接收进可见区；② 占位任务所在全屏栈（优先新栈，其次已有可用全屏栈，排除含桌面/launcher/系统栏等受保护任务的栈）→ `stack move-task` 搬入；③ 占位页未产生可用全屏栈时兜底复用 AutoSplit 设置页所在的隐藏全屏栈（任务搬到设置页任务上方，回分屏时搬走并把该栈 bounds 复原）；
  - 搬栈 + `stack resize <全屏栈> 0 48 1920 990` 后**主动关闭占位页**（同一进程内调用 `StackSeedActivity.finishActive()`），并等占位任务离开目标栈、确认目标可见/前台，避免占位页滞留前台误触发原生栏恢复；
  - `StackSeedActivity` 新增 `isActive()/finishActive()`；`SplitService.pollForeground` 在占位页存活期间直接跳过本轮前台判定（不记 `lastForeground`、不恢复原生栏、不误判桌面图标启动）；
  - 失败路径通过 `finally` 关闭占位页，最大化过程中原生栏保持不变。
- 涉及文件：`core/SplitEngine.kt`、`ui/StackSeedActivity.kt`、`service/SplitService.kt`、`app/build.gradle`。

## v3.2（versionCode 23）— 2026-12-25 19:25 — 修复单应用全屏(A)直接切到另一个分屏应用(B)时 B 不最大化、界面错乱

- 现象（v3.0/v3.1，两份现场快照 `AutoSplit-probe-20261225_190544.txt` / `AutoSplit-probe-20261225_191629.txt`）：
  1. 分屏 → 桌面点酷我图标（酷我全屏 stack 9）→ 点迪友悬浮栏上的高德 → 屏幕变成「高德左 2/3 自由窗（带标题栏）盖在酷我全屏之上」，右侧露出的其实是酷我全屏被裁掉的右 1/3（probe 190544：`amap freeform visible=true` + `kuwo fullscreen visible=true stack 9`，两者都 resumed）；
  2. 分屏 → 桌面点酷我（已是全屏）→ 快速回桌面/点高德 → 屏幕只剩「高德左 2/3 自由窗 + 右侧迪友桌面」，酷我全屏 `visible=false` 藏在 home 之后（probe 191629：home stack `visible=true`、focus `amap t17 | dydesktop t10`）。
- 根因：`SplitService.pollForeground` 只用「上一个前台是桌面/launcher（`HOME_PKGS`）」判定“从桌面启动”（`desktopTap`）。从单应用全屏的酷我直接点迪友悬浮栏上的高德、或回桌面后在 2 秒轮询间隔内点了高德时，轮询只看到 `prev='cn.kuwo.kwmusiccazz' -> pkg='com.autonavi.amapautp'`，不满足 `HOME_PKGS.contains(prev)` → 跳过最大化；高德自由窗被带到前台盖在酷我全屏（或 home+酷我）之上，形成上述两种错乱画面。
- 修复（`SplitService`）：
  - `desktopTap` 判定扩展为：`prev ∈ HOME_PKGS` **或**「`prev` 也是分屏 A/B 且它的任务当前所在栈为 fullscreen（单应用全屏状态）」；后一种情况同样把当前 A/B 经 `maximizeFromDesktop` 搬成全屏（复用全屏栈/占位页/兜底逻辑不变）；
  - 分屏内部互点两个 freeform 窗口时 `prev` 仍在 freeform 栈 → 不会误触发最大化；
  - 末尾 `if (!HOME_PKGS.contains(prev)) return` 改为 `if (!desktopTap) return`，静默期 `pendingMaximizePkg` 同样覆盖该场景。
- 涉及文件：`service/SplitService.kt`、`app/build.gradle`。
- 说明：v3.1 只修复了「桌面→高德悬浮窗」时全屏占位栈落点误判导致的最大化失败，未覆盖本条的「全屏 A→B」切换。

---

## APK 归档表（本机 `C:\Users\Zhongzi.Liang\Documents\Default Project\`）

| 版本 | 构建号 | 时间 | 大小（字节） | SHA-256 |
|---|---|---|---|---|
| v1.0 | 1 | 2026-12-14 | — | 未保留 |
| v1.1 | 2 | 2026-12-15 前 | — | 未保留 |
| v1.2 | 3 | 2026-12-16 08:26 | 2,669,199 | `5ba7b698a485c0815df937ebd6007cf01fd2c571daac1c50867acc70fce24373` |
| v1.3 | 4 | 2026-12-16 18:59 | 2,671,599 | `640175a60f287c0093ecea618425cc0fe7ee0d3e2c394ae879f4c4b780f3e8da` |
| v1.4 | 5 | 2026-12-16 19:16 | 2,674,055 | `d323a34794fb7bb87af3010ff25c64fe4a8a135d54795131bbafae6c6b375d24` |
| v1.5 | 6 | 2026-12-16 19:20–19:53 | — | 未保留 |
| v1.6 | 7 | 2026-12-16 19:53–20:44 | — | 未保留 |
| v1.7 | 8 | 2026-12-16 20:44 前 | — | 未保留 |
| v1.8 | 9 | 2026-12-16 20:53 | 2,684,803 | `cfc405d9e87368bdc3786b83d9d1c2b299b7c99591520eb741bdc2f94141cb9f` |
| v1.9 | 10 | 2026-12-17 19:04 | 2,705,663 | `e8e3cb057026a023480edfa33125eabb85f01d983ffe54ed5426b6cddf72cb15` |
| v2.0 | 11 | 2026-12-17 19:15 | 2,708,831 | `cbb1ac1d7db2120bdbaf9fe4cd2876fd5d6943f56825da00e33e3452e113ee68` |
| v2.1 | 12 | 2026-12-17 20:13 | 2,713,479 | `1825f1627859b037a0106d724d5b7d474b6176022b46d00e07c7f91cbce922a4` |
| v2.2 | 13 | 2026-12-17 20:43 | 2,714,095 | `944022879173ecc12614a130dd4b775db7198b6698a6e8dccecc15e89df93ddd` |
| v2.3 | 14 | 2026-12-17 21:26 | 2,714,619 | `6f4e21257306401bc270bcfe5c9ff6075da9e5d6169673141fe5a124d5f1d047` |
| v2.4 | 15 | 2026-12-17 23:20 | 2,715,095 | `6910390485c6459fd6f78e752c28d600487516c33ec9c5564ed89b71b53d0fa3` |
| v2.5 | 16 | 2026-12-18 00:05 | 2,735,399 | `e4f28757030f0a4e25ee0774a9fecd9b358bc20da07889bdfffb5816617a534a` |
| v2.6 | 17 | 2026-12-18 08:43 | 2,824,236 | `d13fd7647887ddcce6a1d09a93ffd97bfe0b908345daef0736890b23898f758a` |
| v2.7 | 18 | 2026-12-18 21:47 | 2,751,367 | `37497eff14de513778274186aceaad4cf425f8db8df30fd1f3cddcf82319d6c0` |
| v2.8 | 19 | 2026-12-18 22:03 | 2,751,375 | `f3b326de17ffd3711b0109390eb2e43e99d4cd96ef52ceab759614671257f7a5` |
| v2.9 | 20 | 2026-12-18 22:17 | 2,755,919 | `067bf761dd955c37aaaba69b6c9e8aade42689cb1db5d371663ca8513cb48cff` |
| v3.0 | 21 | 2026-12-19 14:38 | 2,758,059 | `62973f4f0506a7d61e8f2e6d61a9d36803ba17e5bfadbdbc0a8d5c20de1e630f` |
| v3.1 | 22 | 2026-12-25 19:16 | 2,766,687 | `8dc9b851b188ef23af3c17c46b514247417f333538131421accc20f0dee2812a` |
| v3.2 | 23 | 2026-12-25 19:25 | 2,767,039 | `43e70d785d2f748f7b3cbf532e204ea85470b81b543345cf89e9026d09f7c43d` |

> v1.2～v1.4、v1.8、v1.9 的本地 APK 均为当时保留的 `AutoSplit-vX.Y-debug.apk`；v1.0、v1.1、v1.5～v1.7 的原始 APK 已缺失（v1.5～v1.7 期间仅 v1.8 APK 保留）。
> 夸克网盘 `apk/AutoSplit/` 中已按版本分别保留：**v1.8、v1.9、v2.0、v2.1、v2.2、v2.3、v2.4、v2.5、v2.6、v2.7、v2.8、v2.9、v3.0、v3.1、v3.2**（共 15 个文件）；v1.2～v1.7 早期通过 TextSync/本地分享，未上传夸克。

## v2.5 以来的独立备份

`C:\Users\Zhongzi.Liang\Documents\Default Project\AutoSplit-backups\`：

```
AutoSplit-backups/
├── CHANGELOG.md                    # 本文件副本
├── v2.5/
│   ├── AutoSplit-v2.5-debug.apk
│   └── VERSION.md                  # 版本号 / 大小 / SHA-256 / 本版变更摘要
├── v2.6/
│   ├── AutoSplit-v2.6-debug.apk
│   └── VERSION.md
├── v2.7/
│   ├── AutoSplit-v2.7-debug.apk
│   └── VERSION.md
├── v2.8/
│   ├── AutoSplit-v2.8-debug.apk
│   └── VERSION.md
├── v2.9/
│   ├── AutoSplit-v2.9-debug.apk
│   └── VERSION.md
├── v3.0/
│   ├── AutoSplit-v3.0-debug.apk
│   └── VERSION.md
├── v3.1/
│   ├── AutoSplit-v3.1-debug.apk
│   └── VERSION.md
└── v3.2/
    ├── AutoSplit-v3.2-debug.apk
    └── VERSION.md
```
