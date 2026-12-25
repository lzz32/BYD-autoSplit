package com.lzz.autosplit.core

import com.lzz.autosplit.adb.AdbClient
import com.lzz.autosplit.ui.StackSeedActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 分屏执行器（需求 5 / 6 / 7 / 9 的核心）。
 *
 * 设计要点（v2.6，基于车机 4 份一键测试实测）：
 *  1. **绝不 force-stop 目标应用**（仅 destructive 兜底时才会用）：
 *     - 应用已在 freeform 栈：`am start --windowingMode 5` 把栈带到前台 + `am task resize` 定位；
 *     - 应用在 fullscreen 等非 freeform 栈（例如用户点了 freeform 标题栏最大化按钮，或从桌面点图标被搬进全屏栈）：
 *       实测 `am task resize` 对全屏任务报 `resizeTask not allowed`，但
 *       `am stack move-task <taskId> <freeformStackId> true` 能把它搬回 freeform（并自动恢复上次自由窗 bounds），
 *       搬完再 `am task resize` 精确定位即可，应用不会被重启；
 *     - 如果当前系统里**没有任何 freeform 栈**（A/B 都在全屏栈时会出现），先启动一个完全透明的占位
 *       Activity（`StackSeedActivity`，`--activity-multiple-task --windowingMode 5`）让系统新建一个 freeform 栈，
 *       把目标任务搬进去后占位页在 onPause 里自己 finish()，任务被移除、栈留给目标任务。
 *  2. **每个分屏应用独占一个 freeform 栈**：`am stack list` 实测同一 freeform 栈里放多个 task 时，
 *     只有栈顶 task 处于 resumed（失去 multi-resume），且点标题栏最大化会把整条栈一起变成全屏；
 *     所以 A/B 若共用一个 freeform 栈会拆开，避免再次出现"两个任务挤在同一个全屏栈里"的状态。
 *  3. **桌面点 A/B 图标 → 最大化（需求 9）**：`maximizeFromDesktop()` 把该应用任务 `am stack move-task`
 *     到一个全屏标准栈（其它应用的全屏栈；没有就临时用占位页新建一个；绝不占用 AutoSplit 设置页自己的栈），
 *     效果与点 freeform 标题栏最大化按钮一致（无 freeform 标题栏、铺满整个屏幕、只露迪友桌面自己的悬浮栏），
 *     之后再点 AutoSplit 图标走 `apply(destructive=false)` 就能把它搬回 freeform 恢复分屏。
 *  4. 坐标系：bounds 以 baseW×baseH 保存，运行时按实际分辨率等比缩放。
 */
class SplitEngine(private val adb: AdbClient) {

    private val repo = TaskRepository(adb)
    private val sb = StringBuilder()

    /** 本次 apply 中已被某一侧占用的 freeform 栈 id（防止 A/B 共用一个 freeform 栈） */
    private val usedFreeformStacks = HashSet<Int>()

    /** 单应用全屏时真正可见的应用区缓存（上方让出迪友顶部栏、下方让出底部导航栏） */
    @Volatile
    private var visibleCache: Bounds? = null
    @Volatile
    private var visibleCacheAt = 0L

    /** 设备信息缓存（wm size + dumpsys window displays 较慢；分辨率不变时复用，旋转时 invalidate） */
    @Volatile
    private var infoCache: DeviceInfo? = null
    @Volatile
    private var infoCacheAt = 0L

    /** fitFullscreenTask 冷却：同一全屏栈 resize 失败时避免每次轮询都刷命令 */
    private var fitTriedStack = -1
    private var fitTriedAt = 0L

    @Volatile
    var busy: Boolean = false
        private set

    // ---------------- 对外 ----------------

    fun apply(cfg: Config): String = applyInternal(cfg, destructive = true)

    /**
     * destructive=false 时**不做**任何 force-stop，只用「搬栈 + resize」恢复分屏。
     * 用于「从桌面点图标回分屏」等场景。
     * destructive=true（保存并执行 / 开机自启）时，若搬栈仍失败，才退回旧方案 force-stop 后重新自由窗启动。
     */
    fun apply(cfg: Config, destructive: Boolean): String = applyInternal(cfg, destructive)

    private fun applyInternal(cfg: Config, destructive: Boolean): String {
        busy = true
        sb.setLength(0)
        usedFreeformStacks.clear()
        try {
            if (!adb.isConnected) {
                L("连接 ADB ${cfg.host}:${cfg.port} …")
                if (!adb.connect()) {
                    L("!! ADB 连接失败：${adb.lastError ?: "未知原因"}")
                    L("   请确认车机 adb tcp 端口是否开启，或用本页的「调试控制台」验证。")
                    return sb.toString()
                }
            }

            val info = probeInfo()
            L("设备：${info.describe()}")
            // 顺便预热可见区缓存（之后桌面点图标最大化时无需再探测/等待）
            computeVisibleAppBounds(info)?.let { b ->
                visibleCache = b
                visibleCacheAt = System.currentTimeMillis()
            }

            if (!info.isLandscape) {
                L("当前为竖屏 —— 按需求 2，分屏只在横屏生效，已跳过执行。")
                return sb.toString()
            }

            val refW = if (cfg.baseW > 0) cfg.baseW else info.w
            val refH = if (cfg.baseH > 0) cfg.baseH else info.h

            val lb = cfg.leftBounds.scaled(refW, refH, info.w, info.h)
            val rb = cfg.rightBounds.scaled(refW, refH, info.w, info.h)

            L("模式：${if (destructive) "完整执行（允许兜底 force-stop）" else "安全恢复（绝不 force-stop）"}")
            doSide("左侧 A(2/3)", cfg, cfg.left, lb, destructive)
            doSide("右侧 B(1/3)", cfg, cfg.right, rb, destructive)

            L("—— 结果核对 ——")
            val all = repo.list()
            var found = 0
            for (t in all) {
                if (t.pkg == cfg.left?.pkg || t.pkg == cfg.right?.pkg) {
                    found++
                    L("  " + t.describe() + " stack=${t.stackId} stackBounds=${t.stackBounds}")
                }
            }
            if (found == 0) L("  !! 未发现目标窗口，请检查应用包名/Activity")
        } catch (e: Exception) {
            L("!! 异常：${e.message}")
        } finally {
            busy = false
        }
        return sb.toString()
    }

    /**
     * 需求 9：从桌面点 A/B 图标 → 把该应用任务搬到全屏标准栈（等价于 freeform 标题栏最大化按钮），
     * 并把全屏栈收进迪友上下悬浮栏之间的可见区 [0,48][1920,990]。
     *
     * v2.9 性能优化（尽量缩短"分屏小窗 → 单应用全屏"的切换时间）：
     *  - ActivityManager 命令改走原生 `cmd activity ...`（见 AdbClient.amCmd），不再每次启动 app_process；
     *  - 整条路径只用 1 次 stack list 取任务/栈信息，紧接着 move-task + stack resize 两条命令连发，
     *    最后 1 次 stack list 核验；不再反复轮询等待；
     *  - 优先复用已有的其它应用全屏栈（无需启动占位页）；没有现成栈时才用透明占位页新建；
     *  - 可见区 bounds 有缓存（apply 时已预热），不需要再 dumpsys。
     *
     * v3.1：全屏占位页/占位栈不再要求"必须是新栈"——接受系统实际落点（新全屏栈 / 已有全屏栈 /
     * 目标 freeform 栈被直接翻成全屏），并在搬栈后主动关闭占位页；兜底复用设置页所在全屏栈。
     */
    fun maximizeFromDesktop(pkg: String, actHint: String? = null): Boolean {
        var seedLaunched = false
        try {
            if (!adb.isConnected && !adb.connect()) {
                AppLog.i("[max] ADB 未连接，跳过")
                return false
            }
            // 只查一次 stack list：拿目标任务 + 可复用的全屏栈
            val tasks = try {
                repo.list()
            } catch (e: Exception) {
                emptyList()
            }
            val task = tasks.firstOrNull { it.pkg == pkg }
            if (task == null) {
                AppLog.i("[max] $pkg 没有任务，跳过")
                return false
            }
            AppLog.i(
                "[poll] desktop-icon launch: pkg='$pkg' task=${task.taskId} mode=${task.mode} " +
                    "stack=${task.stackId} bounds=${task.bounds}"
            )
            val vb = visibleAppBounds()

            // 已在全屏栈（例如刚最大化过）：只修正可见区 & 必要时带到前台
            if (task.mode == "fullscreen" && task.stackId > 0) {
                AppLog.i("[max] $pkg 已是 fullscreen：${task.describe()} stack=${task.stackId} stackBounds=${task.stackBounds}")
                if (vb != null && task.stackBounds != vb) {
                    val rr = adb.amCmd("stack resize ${task.stackId} ${vb.l} ${vb.t} ${vb.r} ${vb.b}", 8000)
                    AppLog.i("[max] 修正全屏栈 bounds → $vb : ok=${rr.ok} ${oneLine(rr).take(100)}")
                }
                if (!task.visible) {
                    val act = pickAct(pkg, actHint, task.act)
                    bringToFrontNoMode(pkg, act, "max")
                }
                return true
            }

            // 目标全屏栈：
            //  1) 优先复用已有的"其它应用"全屏栈（不用启动占位页，切换最快；恢复分屏搬走任务时
            //     会把该栈复原为整屏，不影响原应用）；
            //  2) 没有现成栈时，用透明占位页向系统要一条全屏栈，并**接受系统实际给的落点**（v3.1）：
            //     - 新建了专用全屏栈（seed 在一条新栈里）；
            //     - ROM 把占位页放进了已有的全屏栈（AutoSplit 设置页栈 / 其它应用全屏栈）；
            //     - ROM 直接把当前 freeform 焦点栈翻成全屏（目标任务自己变成 fullscreen，无需 move-task）。
            //     v3.0 之前只认"栈 id 不在启动前集合"的新占位栈 → 后两种会被误判超时放弃，
            //     占位页短暂成为前台又让原生栏恢复，用户看到高德停在左 2/3 + 原生栏与迪友栏重叠；
            //  3) 占位页没产生可用全屏栈（启动失败/落进 freeform 栈）时，兜底复用 AutoSplit 设置页所在的
            //     全屏栈（透明隐藏实例，回分屏时任务搬走并把该栈 bounds 复原）。
            val selfStackIds = tasks.filter { it.pkg == PACKAGE_SELF }.map { it.stackId }.toSet()
            var targetStack = tasks.firstOrNull {
                it.mode == "fullscreen" && it.stackId > 0 && it.stackId !in selfStackIds && it.pkg != pkg &&
                    !isHomeOrLauncher(it.pkg) && !isProtectedPkg(it.pkg)
            }?.stackId
            var viaSeed = false
            var targetAlreadyFullscreen = false

            if (targetStack == null) {
                val before = tasks.map { it.stackId }.toSet()
                val cmd = "start --windowingMode $WINDOWING_MODE_FULLSCREEN --activity-multiple-task -n $SEED_COMPONENT"
                val r = adb.amCmd(cmd, 8000)
                val out = oneLine(r)
                L("   新建占位栈（fullscreen）: cmd activity $cmd → ok=${r.ok} ${out.take(140)}")
                val startFailed = out.contains("Error") || out.contains("Exception")
                if (!startFailed) seedLaunched = true

                if (seedLaunched) {
                    val deadline = System.currentTimeMillis() + 1600
                    while (System.currentTimeMillis() < deadline) {
                        val now = try {
                            repo.list()
                        } catch (e: Exception) {
                            null
                        }
                        if (now != null) {
                            // a) 目标应用自己已变成全屏（ROM 把焦点 freeform 栈直接翻成 fullscreen）
                            val tNow = now.firstOrNull { it.pkg == pkg }
                            if (tNow != null && tNow.mode == "fullscreen" && tNow.stackId > 0) {
                                targetStack = tNow.stackId
                                viaSeed = true
                                targetAlreadyFullscreen = true
                                AppLog.i("[max] 占位页启动后目标任务已进入全屏栈 ${tNow.stackId}（无需 move-task）")
                                break
                            }
                            // b) 占位任务所在的全屏栈：优先新栈，其次可接受的已有全屏栈（排除 home/launcher/受保护任务）
                            val seedTasks = now.filter {
                                it.act.contains(SEED_ACTIVITY_NAME) && it.stackId > 0 && it.mode == "fullscreen"
                            }
                            val seed = seedTasks.firstOrNull {
                                it.stackId !in before && !stackBlockedByProtectedTask(now, it.stackId)
                            } ?: seedTasks.firstOrNull {
                                !stackBlockedByProtectedTask(now, it.stackId)
                            }
                            if (seed != null) {
                                targetStack = seed.stackId
                                viaSeed = true
                                AppLog.i(
                                    "[max] 占位任务就绪：task=${seed.taskId} stack=${seed.stackId} " +
                                        "new=${seed.stackId !in before}（共 ${now.size} 个任务）"
                                )
                                break
                            }
                        }
                        sleep(90)
                    }
                    if (targetStack == null) {
                        AppLog.i("[max] 占位页 1.6s 内未产生可用全屏栈 → 走兜底")
                    }
                }
            }

            if (targetStack == null) {
                // 兜底：复用 AutoSplit 设置页所在的全屏栈（透明隐藏实例）
                val ownFullscreen = tasks.firstOrNull {
                    it.pkg == PACKAGE_SELF && it.mode == "fullscreen" && it.stackId > 0 &&
                        !isHomeOrLauncher(it.pkg) && !isProtectedPkg(it.pkg)
                }?.stackId
                if (ownFullscreen != null) {
                    targetStack = ownFullscreen
                    AppLog.i("[max] 兜底复用 AutoSplit 设置页全屏栈 $ownFullscreen（任务搬到其上方，设置页保持透明）")
                }
            }
            if (targetStack == null) {
                AppLog.i("[max] !! 无法获得全屏栈，放弃最大化")
                return false
            }

            if (targetAlreadyFullscreen) {
                AppLog.i("[max] 目标任务已在全屏栈 $targetStack，跳过 move-task")
            } else {
                AppLog.i(
                    "[max] 搬栈：$pkg task=${task.taskId} ${task.mode} stack=${task.stackId} → 全屏栈 $targetStack" +
                        (if (viaSeed) "（占位页全屏栈）" else "（复用现有全屏栈）")
                )
                val r = adb.amCmd("stack move-task ${task.taskId} $targetStack true", 10000)
                AppLog.i("[max] move-task → ok=${r.ok} ${oneLine(r).take(120)}")
            }
            // 紧接着把全屏栈收进可见区，不等中间验证
            if (vb != null) {
                val rr = adb.amCmd("stack resize $targetStack ${vb.l} ${vb.t} ${vb.r} ${vb.b}", 8000)
                AppLog.i("[max] stack resize $targetStack → $vb : ok=${rr.ok} ${oneLine(rr).take(100)}")
            }
            // 占位页已被压到目标任务下面/被移除：主动关闭仍活着的占位页，让目标应用立刻回到前台，
            // 不要让它继续占着前台等到 5 秒自动超时（那期间轮询会把前台误判成"离开分屏"→ 恢复原生栏）
            if (seedLaunched) {
                dismissSeed()
                seedLaunched = false
                val settle = System.currentTimeMillis() + 1200
                while (System.currentTimeMillis() < settle) {
                    val lst = try {
                        repo.list()
                    } catch (e: Exception) {
                        null
                    }
                    if (lst != null && lst.none { it.act.contains(SEED_ACTIVITY_NAME) && it.stackId == targetStack }) break
                    sleep(90)
                }
            }
            // 一次 stack list 核验最终状态
            var now = try {
                repo.list()
            } catch (e: Exception) {
                emptyList()
            }
            var t2 = now.firstOrNull { it.pkg == pkg } ?: task
            if (t2.mode != "fullscreen") {
                AppLog.i("[max] !! move-task 后任务仍未进入 fullscreen：${t2.describe()} stack=${t2.stackId}")
                return false
            }
            // 只有源栈本就在前台时 move-task 才把目标栈提到前台；visible=false 时补一次带前台
            if (!t2.visible) {
                AppLog.i("[max] 目标栈未在前台（visible=false）→ 带到前台")
                val act = pickAct(pkg, actHint, task.act)
                bringToFrontNoMode(pkg, act, "max")
                sleep(100)
                now = try {
                    repo.list()
                } catch (e: Exception) {
                    emptyList()
                }
                t2 = now.firstOrNull { it.pkg == pkg } ?: t2
                if (t2.visible && vb != null && t2.stackBounds != vb) {
                    adb.amCmd("stack resize ${t2.stackId} ${vb.l} ${vb.t} ${vb.r} ${vb.b}", 8000)
                }
            }
            AppLog.i("[max] 完成：${t2.describe()} stack=${t2.stackId} stackBounds=${t2.stackBounds} seed=$viaSeed")
            return t2.mode == "fullscreen"
        } catch (e: Exception) {
            AppLog.i("[max] 异常：${e.message ?: e.javaClass.simpleName}")
            return false
        } finally {
            if (seedLaunched) dismissSeed()
        }
    }

    /** 主动关闭当前的透明占位页（失败路径兜底：不让占位页滞留前台） */
    private fun dismissSeed() {
        try {
            StackSeedActivity.finishActive()
        } catch (ignored: Exception) {
        }
    }

    /** 栈内若含桌面/launcher/系统栏等受保护任务，不能作为最大化目标栈 */
    private fun stackBlockedByProtectedTask(list: List<TaskInfo>, stackId: Int): Boolean =
        list.any { it.stackId == stackId && (isHomeOrLauncher(it.pkg) || isProtectedPkg(it.pkg)) }

    /** 停止分屏：把 A/B 的窗口铺回全屏可用区，不结束进程 */
    fun stop(cfg: Config): String {
        busy = true
        sb.setLength(0)
        try {
            if (!adb.isConnected && !adb.connect()) {
                L("!! ADB 未连接")
                return sb.toString()
            }
            val info = probeInfo()
            val full = info.fullBounds
            val displayBounds = Bounds(0, 0, info.w, info.h)
            for (app in listOfNotNull(cfg.left, cfg.right)) {
                val t = repo.find(app.pkg) ?: continue
                if (t.mode != "freeform") {
                    // 单应用全屏时可能被我们收进过 [0,48][1920,990] 的可见区；停止分屏后复原为整屏
                    if (t.mode == "fullscreen" && t.stackId > 0 && t.stackBounds != null && t.stackBounds != displayBounds) {
                        val r = adb.amCmd("stack resize ${t.stackId} 0 0 ${info.w} ${info.h}")
                        val out = r.output.trim()
                        L("复原全屏栈 ${t.stackId}（${app.pkg}）→ " + if (out.isEmpty()) "OK" else out.replace("\n", " | ").take(160))
                    } else {
                        L("停止分屏：${app.pkg} task=${t.taskId} 已在 ${t.mode} 栈，无需 resize")
                    }
                    continue
                }
                val r = adb.amCmd("task resize ${t.taskId} ${full.l} ${full.t} ${full.r} ${full.b}")
                val out = r.output.trim()
                L("恢复全屏 ${app.pkg} task=${t.taskId} → " + if (out.isEmpty()) "OK" else out.replace("\n", " | ").take(200))
            }
        } catch (e: Exception) {
            L("!! 异常：${e.message}")
        } finally {
            busy = false
        }
        return sb.toString()
    }

    fun findTask(pkg: String): TaskInfo? = repo.find(pkg)

    /** 当前全部 task（给中缝小圆圈用真实 freeform task 边界来定位） */
    fun tasks(): List<TaskInfo> = repo.list()

    fun resumedPackage(): String? = repo.resumedPackage()

    fun deviceInfo(): DeviceInfo? = try {
        probeInfo()
    } catch (e: Exception) {
        null
    }

    /** 设备旋转/分辨率可能变化时调用：下次重新探测 wm size / dumpsys window displays */
    fun invalidateDeviceCache() {
        infoCache = null
        infoCacheAt = 0L
        visibleCache = null
        visibleCacheAt = 0L
    }

    /** 设备信息缓存 5 分钟（apply/最大化/停止/圆圈定位共用，避免反复跑耗时的 dumpsys window displays） */
    private fun probeInfo(force: Boolean = false): DeviceInfo {
        val now = System.currentTimeMillis()
        val cached = infoCache
        if (!force && cached != null && now - infoCacheAt < 300000) return cached
        val info = DeviceInfo.probe(adb)
        infoCache = info
        infoCacheAt = now
        return info
    }

    private fun computeVisibleAppBounds(info: DeviceInfo): Bounds? {
        if (!info.isLandscape) return null
        val top = (48L * info.h / 1080).toInt().coerceAtLeast(0)
        // 底部迪友悬浮栏高 90px（1080p 下 [0,990][1920,1080]）。
        // 注意不能直接依赖 DeviceInfo.appB：policy_control 沉浸式隐藏原生导航栏时，
        // dumpsys 里的 appBounds 会变成整屏 1080（v2.7 实测：只收紧了顶部、底部仍被遮挡）。
        // 只有比 1080-90 更靠上的 appB 才采用。
        val barTop = info.h - (90L * info.h / 1080).toInt()
        val bottom = if (info.appB > top && info.appB < barTop) info.appB else barTop
        val left = info.appL.takeIf { it in 0 until info.w } ?: 0
        val right = info.appR.takeIf { it in (left + 1)..info.w } ?: info.w
        return Bounds(left, top, right, bottom)
    }

    /**
     * 单应用全屏时真正可见的应用区：上方让出迪友桌面顶部悬浮栏（1080p 下 48px），
     * 下方让出底部导航栏（1080p 下 90px，即到 990）。显示器和悬浮栏尺寸固定，缓存 10 分钟。
     */
    fun visibleAppBounds(force: Boolean = false): Bounds? {
        val now = System.currentTimeMillis()
        val cached = visibleCache
        if (!force && cached != null && now - visibleCacheAt < 600000) return cached
        val info = try {
            probeInfo()
        } catch (e: Exception) {
            null
        } ?: return cached
        val b = computeVisibleAppBounds(info) ?: return cached
        visibleCache = b
        visibleCacheAt = now
        return b
    }

    /**
     * 把全屏栈收进迪友上下悬浮栏之间的可见区 [0,48][1920,990]：
     * 全屏栈默认 bounds=[0,0][1920,1080]，应用窗口会被顶部 48px / 底部 90px 的迪友悬浮栏盖住。
     * `cmd activity stack resize <stackId> 0 48 1920 990` 给全屏栈设置自定义 bounds 后，
     * 任务窗口随之收进 [0,48][1920,990]，且没有 freeform 标题栏。
     * 幂等：stackBounds 已是目标值时不发命令；同一栈失败后 12 秒内不重复尝试。
     */
    fun fitFullscreenTask(task: TaskInfo, force: Boolean = false): Boolean {
        if (task.mode != "fullscreen" || task.stackId <= 0) return true
        val vb = visibleAppBounds() ?: return false
        if (task.stackBounds == vb) return true
        val now = System.currentTimeMillis()
        if (!force && fitTriedStack == task.stackId && now - fitTriedAt < 12000) return false
        fitTriedStack = task.stackId
        fitTriedAt = now
        val r = adb.amCmd("stack resize ${task.stackId} ${vb.l} ${vb.t} ${vb.r} ${vb.b}", 8000)
        AppLog.i(
            "[fit] 全屏栈 ${task.stackId} (${task.pkg}) stackBounds=${task.stackBounds} " +
                "taskBounds=${task.bounds} → 收到可见区 $vb : ok=${r.ok} ${oneLine(r).take(120)}"
        )
        return r.ok
    }

    // ---------------- 内部：单侧执行 ----------------

    private fun doSide(name: String, cfg: Config, app: AppEntry?, b: Bounds, destructive: Boolean) {
        if (app == null || app.pkg.isEmpty()) {
            L("$name 未配置应用，跳过")
            return
        }
        if (!b.isValid()) {
            L("$name 坐标无效 $b，跳过")
            return
        }
        val pkg = app.pkg
        val otherPkgs = listOfNotNull(cfg.left?.pkg, cfg.right?.pkg).filter { it != pkg }.toSet()

        var task = repo.find(pkg)
        if (task == null) {
            val act0 = if (app.act.isNotEmpty()) app.act else resolveAct(pkg)
            if (act0.isEmpty()) {
                L("$name 无法解析启动 Activity：$pkg，跳过")
                return
            }
            L("$name → $pkg/$act0（无现存任务 → 自由窗启动）目标 $b")
            val started = launchFreeform(pkg, act0)
            if (started == null) {
                L("   !! 启动失败或等待窗口超时，放弃本侧")
                return
            }
            task = started
        } else {
            L("$name → $pkg（已有任务 ${task.describe()} stack=${task.stackId}）目标 $b")
        }
        val act = pickAct(pkg, app.act, task.act)

        // 情况 1：已在 freeform 栈，且该栈还没被另一侧占用 → 带到前台 + resize
        // 快速路径（v3.0）：任务本来就独立在 freeform 栈时，`start --windowingMode 5` 会同步把该栈带到前台，
        // 无需 waitForTask 轮询和 250ms sleep 后再 stack list；两步命令连发，最后统一在 apply 末尾核对，
        // 缩短"桌面点 AutoSplit 图标 → 分屏出现"之间的等待/黑屏时间。
        if (task.mode == "freeform" && task.stackId > 0 && !usedFreeformStacks.contains(task.stackId)) {
            if (bringFreeformToFrontFast(pkg, act)) {
                usedFreeformStacks.add(task.stackId)
                resizeTo(pkg, task, b, verify = false)
                return
            }
            L("   !! 现有 freeform 任务带到前台失败，改为搬到新的 freeform 栈")
        } else if (task.mode == "freeform") {
            L("   与另一侧共用 freeform 栈 ${task.stackId} → 拆到独立 freeform 栈")
        } else {
            L("   任务不在 freeform（mode=${task.mode} stack=${task.stackId}）→ 搬到新的 freeform 栈（不重启应用）")
        }

        // 情况 2：非 freeform（全屏/最大化/未知）或需要拆栈 → 搬到新的 freeform 栈
        var moved = moveToSeededFreeformStack(pkg, act, task, otherPkgs)
        if (moved == null && task.mode == "freeform") {
            // 拆栈失败：至少保证还能用原 freeform 栈（两侧共栈，总比不显示好）
            L("   !! 拆栈失败，退回与原栈共用")
            val front = bringFreeformToFront(pkg, act, task)
            if (front != null) {
                usedFreeformStacks.add(front.stackId)
                resizeTo(pkg, front, b)
                return
            }
        }
        if (moved == null && destructive) {
            // 情况 3：兜底（仅「保存并执行」/开机自启用）——旧方案：force-stop 后以自由窗重开
            if (isProtectedPkg(pkg)) {
                L("   !! $pkg 是系统/桌面包，拒绝执行 force-stop")
                return
            }
            L("   !! 搬栈失败 → 兜底：force-stop $pkg 后以自由窗重开")
            adb.amCmd("force-stop $pkg")
            waitTaskGone(pkg, 3000)
            val relaunched = launchFreeform(pkg, act)
            if (relaunched == null) {
                L("   !! force-stop 后启动失败，放弃本侧")
                return
            }
            moved = if (relaunched.mode == "freeform") relaunched else moveToSeededFreeformStack(pkg, act, relaunched, otherPkgs)
        }
        if (moved == null) {
            if (!destructive) {
                L("   !! [安全模式] 无法把任务搬回自由窗，已放弃本侧（不执行 force-stop）")
            } else {
                L("   !! 仍无法进入自由窗，放弃本侧")
            }
            return
        }
        if (moved.mode == "freeform") {
            if (moved.stackId > 0) usedFreeformStacks.add(moved.stackId)
            resizeTo(pkg, moved, b)
        } else {
            L("   !! 无法进入自由窗（task=${moved.taskId} mode=${moved.mode}），跳过 resize")
        }
    }

    private fun pickAct(pkg: String, hint: String?, taskAct: String): String {
        if (!hint.isNullOrEmpty()) return hint
        if (taskAct.isNotEmpty()) return taskAct
        return resolveAct(pkg)
    }

    /** 快速带前台（不等待/不重新列表核验）：用于任务本就在独立 freeform 栈的恢复路径 */
    private fun bringFreeformToFrontFast(pkg: String, act: String): Boolean {
        val r = adb.amCmd("start --windowingMode 5 -n $pkg/$act")
        val out = r.output.trim()
        L("   带到前台: start --windowingMode 5 -n $pkg/$act → " +
            (if (out.isEmpty()) "OK" else out.replace("\n", " | ").take(160)))
        if (out.contains("Error") || out.contains("Exception")) {
            L("   !! 带到前台命令报错")
            return false
        }
        return true
    }

    /**
     * 把已在 freeform 栈的任务带到前台并核验（不新建任务/不改变窗口模式）：
     * 实测对已存在的 task 执行 `am start --windowingMode 5 -n pkg/act` 只会把该 task 的栈提到前台。
     */
    private fun bringFreeformToFront(pkg: String, act: String, task: TaskInfo): TaskInfo? {
        val r = adb.amCmd("start --windowingMode 5 -n $pkg/$act")
        val out = r.output.trim()
        L("   带到前台: am start --windowingMode 5 -n $pkg/$act → " +
            (if (out.isEmpty()) "OK" else out.replace("\n", " | ").take(160)))
        if (out.contains("Error") || out.contains("Exception")) {
            L("   !! 带到前台命令报错")
        }
        val t = waitForTask(pkg, 2500) { it.mode == "freeform" }
        if (t == null) L("   !! 带到前台后任务不在 freeform：${repo.find(pkg)?.describe()}")
        return t
    }

    /**
     * 把任务搬到一个新的 freeform 栈：
     *  1) 启动透明占位页 `StackSeedActivity`（`--windowingMode 5 --activity-multiple-task`）→ 系统必新建一条 freeform 栈；
     *  2) `am stack move-task <taskId> <seedStack> true` 把目标任务搬进这条栈；
     *  3) 占位页被压到后台（onPause）后自己 finish()，任务被移除、栈留给目标任务；
     *  4) 搬完若目标不在前台，再用 `am start --windowingMode 5` 把它带到前台。
     * 失败时尝试借用另一侧已占用的 freeform 栈（共栈），仍失败返回 null。
     */
    private fun moveToSeededFreeformStack(pkg: String, act: String, task: TaskInfo, otherPkgs: Set<String>): TaskInfo? {
        val seedStack = createSeedStack(WINDOWING_MODE_FREEFORM)
        if (seedStack != null) {
            val r = adb.amCmd("stack move-task ${task.taskId} $seedStack true", 10000)
            L("   am stack move-task ${task.taskId} $seedStack true → ok=${r.ok} ${oneLine(r).take(140)}")
            val t = waitForTask(pkg, 2500) { it.mode == "freeform" && it.stackId == seedStack }
                ?: waitForTask(pkg, 700) { it.mode == "freeform" }
            if (t != null) {
                if (t.stackId != seedStack) {
                    L("   注意：任务落在 freeform 栈 ${t.stackId}（期望 $seedStack），也接受")
                }
                L("   已搬入 freeform：${t.describe()} stack=${t.stackId}")
                if (repo.resumedPackage() != pkg) {
                    L("   搬栈后未取得前台 → am start 带到前台")
                    bringFreeformToFront(pkg, act, t)
                }
                resetFullscreenStackBoundsIfNeeded(task, t.stackId)
                return repo.find(pkg)?.takeIf { it.mode == "freeform" } ?: t
            }
            L("   !! 搬入新 freeform 栈失败：${repo.find(pkg)?.describe()}")
            cleanupSeedStack(seedStack)
        }

        // 备用：借用另一侧目标应用已占用的 freeform 栈（两侧共用一个 freeform 栈，仅作降级）
        val fallbackCandidates = LinkedHashSet<Int>()
        fallbackCandidates.addAll(usedFreeformStacks)
        try {
            for (t in repo.list()) {
                if (t.mode == "freeform" && t.stackId > 0 && t.pkg in otherPkgs) fallbackCandidates.add(t.stackId)
            }
        } catch (ignored: Exception) {
        }
        val fallbackStack = fallbackCandidates.firstOrNull { it != task.stackId }
        if (fallbackStack != null) {
            L("   备用：搬到另一侧 freeform 栈 $fallbackStack（降级为共栈）")
            val r = adb.amCmd("stack move-task ${task.taskId} $fallbackStack true", 10000)
            L("   am stack move-task ${task.taskId} $fallbackStack true → ok=${r.ok} ${oneLine(r).take(140)}")
            val t = waitForTask(pkg, 2500) { it.mode == "freeform" }
            if (t != null) {
                L("   已搬入 freeform：${t.describe()} stack=${t.stackId}")
                if (repo.resumedPackage() != pkg) bringFreeformToFront(pkg, act, t)
                resetFullscreenStackBoundsIfNeeded(task, t.stackId)
                return repo.find(pkg)?.takeIf { it.mode == "freeform" } ?: t
            }
        }
        return null
    }

    /**
     * 任务从全屏栈搬走后：如果那条全屏栈里还留着别的应用任务（兼容旧版 v2.6 复用过其它应用全屏栈的情况），
     * 把它恢复成整屏 display bounds（[0,0][w,h]），避免别的应用以后被限制在 [0,48][1920,990]。
     * 任务搬空后栈会被系统自动移除，无需处理。
     */
    private fun resetFullscreenStackBoundsIfNeeded(oldTask: TaskInfo, newStackId: Int) {
        if (oldTask.mode != "fullscreen" || oldTask.stackId <= 0 || oldTask.stackId == newStackId) return
        try {
            val remaining = repo.list().filter { it.stackId == oldTask.stackId }
            if (remaining.isEmpty()) return
            val info = probeInfo()
            val r = adb.amCmd("stack resize ${oldTask.stackId} 0 0 ${info.w} ${info.h}", 8000)
            L("   原全屏栈 ${oldTask.stackId} 还剩 ${remaining.size} 个任务 → 复原为整屏 ${info.w}×${info.h} : ok=${r.ok}")
        } catch (ignored: Exception) {
        }
    }

    /**
     * 启动透明占位页 `StackSeedActivity`，等系统为它新建一条 `windowingMode`（5=freeform, 1=fullscreen）的栈。
     * 返回值：新栈的 stackId；失败返回 null。
     */
    private fun createSeedStack(windowingMode: Int, knownStacks: Set<Int>? = null): Int? {
        val modeName = if (windowingMode == WINDOWING_MODE_FREEFORM) "freeform" else "fullscreen"
        // 记录启动前已有的栈，避免把残留的旧占位任务误认为新栈（调用方已有快照时直接传入）
        val before = knownStacks ?: try {
            repo.list().map { it.stackId }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
        val cmd = "start --windowingMode $windowingMode --activity-multiple-task -n $SEED_COMPONENT"
        val r = adb.amCmd(cmd, 8000)
        L("   新建占位栈（$modeName）: cmd activity $cmd → ok=${r.ok} ${oneLine(r).take(140)}")
        val deadline = System.currentTimeMillis() + 3500
        while (System.currentTimeMillis() < deadline) {
            val seed = try {
                repo.list().firstOrNull {
                    it.act.contains(SEED_ACTIVITY_NAME) && it.stackId > 0 &&
                        it.stackId !in before && it.mode == modeName
                }
            } catch (e: Exception) {
                null
            }
            if (seed != null) {
                L("   占位任务就绪：task=${seed.taskId} stack=${seed.stackId} mode=${seed.mode} bounds=${seed.bounds}")
                return seed.stackId
            }
            sleep(120)
        }
        L("   !! 等待占位栈超时（mode=$modeName）")
        return null
    }

    /** 清理没用上的占位栈（只在栈里全是占位页时执行，避免误删目标任务） */
    private fun cleanupSeedStack(stackId: Int) {
        try {
            val inStack = repo.list().filter { it.stackId == stackId }
            if (inStack.isNotEmpty() && inStack.all { it.act.contains(SEED_ACTIVITY_NAME) }) {
                val r = adb.amCmd("stack remove $stackId", 6000)
                L("   清理占位栈 $stackId → ok=${r.ok} ${oneLine(r).take(100)}")
            }
        } catch (ignored: Exception) {
        }
    }

    /**
     * 可用的全屏标准栈：
     *  - 排除 AutoSplit 自己的栈（SettingsActivity 的实例必须留在独立栈里，不能和全屏应用混在同一栈，
     *    否则从桌面点 AutoSplit 图标时任务层级会变得不确定）；
     *  - 排除桌面 / launcher / 系统 UI；
     *  - 没有现成栈时由调用方用占位页新建一个全屏栈。
     */
    private fun findFullscreenStacks(): List<Int> {
        val tasks = try {
            repo.list()
        } catch (e: Exception) {
            emptyList()
        }
        val selfStacks = tasks.filter { it.pkg == PACKAGE_SELF }.map { it.stackId }.toSet()
        val eligible = tasks.filter {
            it.mode == "fullscreen" && it.stackId > 0 && it.stackId !in selfStacks &&
                !isHomeOrLauncher(it.pkg) && !isProtectedPkg(it.pkg)
        }
        return eligible.map { it.stackId }.distinct()
    }

    private fun bringToFrontNoMode(pkg: String, act: String, tag: String): Boolean {
        if (pkg.isEmpty() || act.isEmpty()) return false
        val r = adb.amCmd("start -n $pkg/$act", 8000)
        AppLog.i("[$tag] am start -n $pkg/$act → ok=${r.ok} ${oneLine(r).take(140)}")
        val deadline = System.currentTimeMillis() + 1500
        while (System.currentTimeMillis() < deadline) {
            if (repo.resumedPackage() == pkg) return true
            sleep(150)
        }
        return repo.resumedPackage() == pkg
    }

    private fun resizeTo(pkg: String, task: TaskInfo, b: Bounds, verify: Boolean = true) {
        val r = adb.amCmd("task resize ${task.taskId} ${b.l} ${b.t} ${b.r} ${b.b}")
        val out = r.output.trim()
        L("   resize(task=${task.taskId}) → " + if (out.isEmpty()) "OK" else out.replace("\n", " | ").take(200))
        if (out.contains("Exception") || out.contains("not allowed")) {
            L("   !! resize 被拒（task=${task.taskId} mode=${task.mode}），该应用可能不支持自由窗")
        }
        if (!verify) return
        sleep(250)
        val now = repo.find(pkg)
        if (now != null) {
            L("   结果：${now.describe()} stack=${now.stackId}")
        } else {
            L("   !! resize 后未找到 $pkg 的任务")
        }
    }

    private fun isProtectedPkg(pkg: String): Boolean {
        if (pkg == "android" || pkg.startsWith("com.android.systemui")) return true
        return pkg in PROTECTED_PKGS
    }

    private fun isHomeOrLauncher(pkg: String): Boolean {
        if (pkg == "com.smg.dydesktop" || pkg == "com.android.launcher3" || pkg == "com.android.launcher") return true
        if (pkg == "com.android.systemui" || pkg.startsWith("com.android.systemui")) return true
        return false
    }

    companion object {
        private const val WINDOWING_MODE_FULLSCREEN = 1
        private const val WINDOWING_MODE_FREEFORM = 5

        private const val PACKAGE_SELF = "com.lzz.autosplit"
        private const val SEED_COMPONENT = "com.lzz.autosplit/.ui.StackSeedActivity"
        private const val SEED_ACTIVITY_NAME = "StackSeedActivity"

        /** 车机桌面 / launcher / 通知背景 — 这些包绝不能 force-stop、也不能当全屏栈目标 */
        private val PROTECTED_PKGS = setOf(
            "com.smg.dydesktop",
            "com.android.launcher3",
            "com.android.launcher",
            "com.android.systemui",
            "com.iflytek.inputmethod",
            "com.sohu.inputmethod.sogou"
        )
    }

    /** 以自由窗启动并等它出现在 am stack list 里 */
    private fun launchFreeform(pkg: String, act: String): TaskInfo? {
        val start = adb.amCmd("start --windowingMode $WINDOWING_MODE_FREEFORM -n $pkg/$act")
        val startOut = start.output.trim()
        L("   启动: am start --windowingMode 5 -n $pkg/$act → " +
            (if (startOut.isEmpty()) "OK" else startOut.replace("\n", " | ").take(160)))
        if (startOut.contains("Error") || startOut.contains("Exception")) {
            L("   !! 启动失败，放弃本侧")
            return null
        }
        val task = waitForTask(pkg, 9000) { true }
        if (task == null) {
            L("   !! 等待窗口超时（9s），可能是应用拒绝自由窗")
        }
        return task
    }

    private fun waitTaskGone(pkg: String, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (repo.find(pkg) == null) return
            sleep(200)
        }
    }

    /** 等待 pkg 的任务出现并满足 cond（超时返回 null） */
    private fun waitForTask(pkg: String, timeoutMs: Long, cond: (TaskInfo) -> Boolean): TaskInfo? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val t = try {
                repo.find(pkg)
            } catch (e: Exception) {
                null
            }
            if (t != null && cond(t)) return t
            if (System.currentTimeMillis() >= deadline) return null
            sleep(180)
        }
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (ignored: InterruptedException) {
        }
    }

    private fun resolveAct(pkg: String): String {
        val out = adb.shell("cmd package resolve-activity --brief $pkg").output
        for (line in out.split("\n").reversed()) {
            val s = line.trim()
            if (s.contains("/")) return s.substringAfter("/")
        }
        return ""
    }

    private fun oneLine(r: com.lzz.autosplit.adb.ShellResult): String =
        (r.output.trim() + if (r.error != null) " err=${r.error}" else "").replace("\n", " | ")

    private fun L(s: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        sb.append(ts).append(' ').append(s).append('\n')
        try {
            AppLog.i("[eng] $s")
        } catch (ignored: Exception) {
        }
    }
}
