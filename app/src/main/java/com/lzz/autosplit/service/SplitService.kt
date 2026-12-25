package com.lzz.autosplit.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.lzz.autosplit.R
import com.lzz.autosplit.SplitApp
import com.lzz.autosplit.core.AppLog
import com.lzz.autosplit.core.Bounds
import com.lzz.autosplit.core.Config
import com.lzz.autosplit.core.DeviceInfo
import com.lzz.autosplit.core.Diagnostics
import com.lzz.autosplit.core.SplitEngine
import com.lzz.autosplit.ui.CircleHandleView
import com.lzz.autosplit.ui.SettingsActivity
import com.lzz.autosplit.ui.StackSeedActivity
import java.util.concurrent.Executors

/**
 * 分屏守护服务（前台服务）。
 *
 * 职责：
 *  - 执行 / 停止分屏（SplitEngine）
 *  - 中缝小圆圈（需求 8，单击回设置页）
 *  - 竖屏检测 → 停分屏 + 回桌面（需求 2）
 *  - 前台轮询 → 桌面点 A/B 图标时铺满全屏（需求 9 方案 α）
 */
class SplitService : Service() {

    companion object {
        const val ACTION_APPLY = "com.lzz.autosplit.action.APPLY"
        const val ACTION_RESTORE = "com.lzz.autosplit.action.RESTORE"
        const val ACTION_STOP = "com.lzz.autosplit.action.STOP"
        const val ACTION_RELAYOUT = "com.lzz.autosplit.action.RELAYOUT"
        const val ACTION_DIAG = "com.lzz.autosplit.action.DIAG"
        const val ACTION_CLEANUP_BARS = "com.lzz.autosplit.action.CLEANUP_BARS"
        const val ACTION_PROBE = "com.lzz.autosplit.action.PROBE"

        /** PolicyControl 强制沉浸（隐藏系统原生 StatusBar / NavigationBar0，保留迪友桌面等悬浮栏） */
        private const val IMMERSIVE_POLICY = "immersive.full=*:immersive.preconfirms=*"

        private const val CHANNEL_ID = "split"
        private const val NOTI_ID = 1001
        private const val POLL_MS = 2000L
        /** 前台是桌面时加快轮询：用户从桌面点 A/B 图标后能更快搬进全屏栈（等价最大化） */
        private const val HOME_POLL_MS = 600L
        private const val QUIET_AFTER_APPLY_MS = 6000L

        /** 中缝小圆圈的直径（dp）；240dpi 车机上 48dp = 72px，刚好满足最小点击区域 */
        private const val HANDLE_SIZE_DP = 48f

        /**
         * WMS 的 freeform 窗口"缩放手势带"宽度：WindowState.RESIZE_HANDLE_WIDTH_IN_DP = 30dp。
         * 落在任意 freeform task 外侧该宽度内的 ACTION_DOWN 会进入系统
         * TaskPositioningController.startPositioningLocked()，而 Android 10 这份代码有 AOSP bug：
         * transferTouchFocus 失败后 cleanUpTaskPositioner() → TaskPositioner.unregister() 对
         * 尚未赋值的 mClientCallback 调 unlinkToDeath → NPE 杀死 system_server → 车机重启。
         * 所以悬浮圆圈必须完全放在某个 freeform 窗口内部、且离边缘至少 30dp + 半径 + 余量。
         */
        private const val RESIZE_RING_DP = 30f

        /** 圆圈边缘到窗口边缘的额外安全余量（dp），抵消 dim bounds 与配置坐标的误差 */
        private const val HANDLE_SAFE_MARGIN_DP = 12f

        /** 车机桌面 / 最近任务，用来判断"用户是从桌面点图标"的 */
        private val HOME_PKGS = setOf(
            "com.smg.dydesktop",
            "com.android.launcher3",
            "com.android.systemui",
            "com.android.launcher"
        )

        fun start(ctx: Context, action: String) {
            val i = Intent(ctx, SplitService::class.java)
            i.action = action
            ctx.startForegroundService(i)
        }
    }

    private val app: SplitApp by lazy { SplitApp.get() }
    private lateinit var engine: SplitEngine
    private lateinit var wm: WindowManager
    private lateinit var displayManager: DisplayManager

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var lastApplyAt = 0L
    @Volatile
    private var lastForeground = ""
    /** 静默期内发生了"桌面 → A/B"切换：等静默期结束前台仍是该应用时补做最大化 */
    @Volatile
    private var pendingMaximizePkg = ""
    private var running = false

    private var divider: View? = null

    override fun onCreate() {
        super.onCreate()
        engine = SplitEngine(app.adb)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

        createChannel()
        startForeground(NOTI_ID, buildNotification("分屏守护已启动"))
        displayManager.registerDisplayListener(displayListener, main)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val act = intent?.action ?: "(null)"
        AppLog.i("[service] onStartCommand action=$act")
        when (intent?.action) {
            ACTION_APPLY -> applySplit(destructive = true)
            // 从桌面点图标回来 / 系统恢复：只做搬栈+提前台+resize，绝不 force-stop（全屏任务也能搬回 freeform）
            ACTION_RESTORE -> applySplit(destructive = false)
            ACTION_STOP -> stopSplit()
            ACTION_RELAYOUT -> applySplit(destructive = false)
            ACTION_DIAG -> runDiagnostics()
            ACTION_CLEANUP_BARS -> cleanupBarsAfterBoot()
            ACTION_PROBE -> runProbe()
        }
        return START_STICKY
    }

    /**
     * 状态快照（只读，不改动任何窗口/任务）：可在分屏、最大化、任意页面由通知栏「一键测试」
     * 或长按小圆圈触发（v2.6 起不再做搬栈/缩放实验，避免把任务状态改乱）。
     * 生成 TXT（Download/AutoSplit-probe-*.txt）+ 最近 AppLog，方便反馈现场。
     */
    private fun runProbe() {
        AppLog.i("[probe] trigger received (read-only snapshot)")
        main.post { Toast.makeText(this, "正在抓取当前状态快照…", Toast.LENGTH_SHORT).show() }
        exec.execute {
            val cfg = app.config
            val sb = StringBuilder()
            val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            val name = "AutoSplit-probe-$ts.txt"

            fun out(s: String) {
                sb.append(s).append('\n')
                AppLog.i("[probe] " + s.replace("\n", " | ").take(200))
            }

            try {
                if (!app.adb.isConnected) app.adb.connect()
                out("AutoSplit 状态快照（只读，不改动窗口）")
                out("时间: " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()))
                out("配置: left=${cfg.left?.pkg} bounds=${cfg.leftBounds} | right=${cfg.right?.pkg} bounds=${cfg.rightBounds} | hideBars=${cfg.hideSystemBars} overridden=${cfg.sysBarsOverridden} lastForeground='$lastForeground' running=$running")
                if (!app.adb.isConnected) {
                    out("!! ADB 未连接：${app.adb.lastError ?: app.adb.phase}")
                } else {
                    out("---- [state] ----")
                    val sl = try {
                        app.adb.shell("am stack list", 15000).output.trim()
                    } catch (e: Exception) {
                        "(err ${e.message})"
                    }
                    sb.append("$ am stack list\n").append(sl).append('\n')
                    try {
                        val f = app.adb.shell(
                            "dumpsys activity activities | grep -E \"mResumedActivity|mFocusedApp\" | head -12", 10000
                        ).output.trim().replace("\n", " | ")
                        out("focus: $f")
                        val d = app.adb.shell(
                            "dumpsys window displays | grep -E \"mCurrentFocus|mLastStatusBarVisibility\" | head -8", 10000
                        ).output.trim().replace("\n", " | ")
                        out("display: $d")
                        val pc = app.adb.shell("settings get global policy_control", 8000).output.trim()
                        out("policy_control=$pc")
                    } catch (e: Exception) {
                        out("state err: ${e.message}")
                    }
                    val tasks = try {
                        engine.tasks()
                    } catch (e: Exception) {
                        emptyList()
                    }
                    val targets = tasks.filter { it.pkg == cfg.left?.pkg || it.pkg == cfg.right?.pkg }
                    for (t in targets) out("target: ${t.describe()} stackId=${t.stackId}")
                    if (targets.isEmpty()) out("target: (未找到已配置的左右应用任务)")
                    val info = try {
                        DeviceInfo.probe(app.adb)
                    } catch (e: Exception) {
                        null
                    }
                    out("设备: ${info?.describe() ?: "(读取失败)"} full=${info?.fullBounds}")
                }
            } catch (e: Exception) {
                out("!! snapshot 异常：${e.message ?: e.javaClass.simpleName}")
            }
            try {
                sb.append("---- [applog 最近 80 条] ----\n")
                sb.append(AppLog.dump().lines().takeLast(80).joinToString("\n")).append('\n')
            } catch (ignored: Exception) {
            }

            val dlPath = Diagnostics.saveTextToDownload(this, app.adb, name, sb.toString())
            val privPath = Diagnostics.saveTextPrivate(this, name, sb.toString())
            val where = dlPath ?: privPath ?: "保存失败"
            AppLog.i("[probe] saved: $where")
            main.post {
                Toast.makeText(this, "状态快照完成：$where", Toast.LENGTH_LONG).show()
                updateNotification("状态快照完成：${dlPath ?: name}")
            }
        }
    }

    /** 开机后复位上次分屏遗留的 immersive 策略（避免原生状态栏/导航栏一直隐藏） */
    private fun cleanupBarsAfterBoot() {
        exec.execute {
            val cfg = app.config
            AppLog.i("[bars] boot cleanup requested overridden=${cfg.sysBarsOverridden}")
            restoreSystemBars(cfg)
            if (!running && !cfg.autoStartOnBoot) stopSelf()
        }
    }

    /**
     * 分屏期间隐藏系统原生状态栏/导航栏（PolicyControl: `immersive.full=*:immersive.preconfirms=*`），
     * 让迪友桌面自己的顶部/底部悬浮栏（com.smg.dydesktop 的 APPLICATION_OVERLAY）露出来。
     * 改写前会先保存原始 policy_control 到 Config，停止分屏时原样恢复。
     */
    private fun applySystemBars(cfg: Config) {
        if (!cfg.hideSystemBars) {
            restoreSystemBars(cfg)
            return
        }
        // 已经由我们隐藏着：不重复写 settings
        if (cfg.sysBarsOverridden) return
        try {
            if (!app.adb.isConnected) app.adb.connect()
            if (!app.adb.isConnected) {
                AppLog.i("[bars] skip: adb not connected (${app.adb.lastError ?: app.adb.phase})")
                return
            }
            // 原值只采集一次；之后"桌面恢复原生栏 → 点图标重新隐藏"循环直接复用，省一次 settings get
            if (!cfg.savedPolicyControlKnown) {
                val cur = app.adb.shell("settings get global policy_control", 8000).output.trim()
                cfg.savedPolicyControl = cur
                cfg.savedPolicyControlKnown = true
                AppLog.i("[bars] saved original policy_control='$cur'")
            }
            cfg.sysBarsOverridden = true
            app.save()
            val r = app.adb.shell("settings put global policy_control '$IMMERSIVE_POLICY'", 8000)
            AppLog.i("[bars] set policy_control='$IMMERSIVE_POLICY' ok=${r.ok} out=${r.output.trim().take(120)}")
            if (!r.ok) {
                cfg.sysBarsOverridden = false
                app.save()
            }
        } catch (e: Exception) {
            AppLog.i("[bars] apply failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 恢复分屏前保存的 policy_control 原值 */
    private fun restoreSystemBars(cfg: Config) {
        if (!cfg.sysBarsOverridden) return
        try {
            if (!app.adb.isConnected) app.adb.connect()
            if (!app.adb.isConnected) {
                AppLog.i("[bars] restore skip: adb not connected")
                return
            }
            val orig = cfg.savedPolicyControl.trim()
            val cmd = if (orig.isEmpty() || orig == "null") {
                "settings delete global policy_control"
            } else {
                "settings put global policy_control '" + orig.replace("'", "") + "'"
            }
            val r = app.adb.shell(cmd, 8000)
            AppLog.i("[bars] restore via [${cmd.take(120)}] ok=${r.ok} out=${r.output.trim().take(120)}")
            if (r.ok) {
                // 保留 savedPolicyControl / savedPolicyControlKnown，下次从桌面点图标重新隐藏时免去 settings get
                cfg.sysBarsOverridden = false
                app.save()
            }
        } catch (e: Exception) {
            AppLog.i("[bars] restore failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 一键排查：
     *  设置页点了按钮后会 finish()，本服务先等页面退出 →
     *  如果分屏正在运行，用非破坏性方式把左右窗口重新提到前台（还原"分屏显示"状态）→
     *  再跑一批只读 adb shell 命令，把报告写到 App 私有目录 + 系统 Download 文件夹。
     */
    private fun runDiagnostics() {
        AppLog.i("[diag] start wasRunning=${app.config.running}")
        main.post {
            Toast.makeText(this, "开始一键排查，约需 20~40 秒…", Toast.LENGTH_SHORT).show()
        }
        exec.execute {
            val cfg = app.config
            val wasRunning = cfg.running
            try {
                if (wasRunning) {
                    // 等设置页 finish 完成，再恢复分屏显示状态后采样
                    try { Thread.sleep(700) } catch (ignored: InterruptedException) {}
                    if (!engine.busy) {
                        engine.apply(cfg, destructive = false)
                        // 回到分屏画面后重新隐藏原生栏（设置页前台时已被轮询恢复）
                        applySystemBars(cfg)
                        lastForeground = ""
                        lastApplyAt = System.currentTimeMillis()
                    }
                    try { Thread.sleep(1300) } catch (ignored: InterruptedException) {}
                }
                val note = if (wasRunning) "分屏显示中（已自动退回分屏视图后采样）" else "未处于分屏状态"
                val res = Diagnostics.run(this, app.adb, cfg, note)
                main.post {
                    updateNotification("排查完成：${res.downloadPath ?: res.fileName}")
                    Toast.makeText(this, res.summary(), Toast.LENGTH_LONG).show()
                    if (!cfg.running) stopSelf()
                }
            } catch (e: Exception) {
                main.post {
                    val msg = "排查失败：${e.message ?: e.javaClass.simpleName}"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    if (!cfg.running) stopSelf()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (ignored: Exception) {
        }
        main.removeCallbacks(pollRunnable)
        hideDivider()
        exec.shutdownNow()
        super.onDestroy()
    }

    // ---------------- 分屏执行 ----------------

    private fun applySplit(destructive: Boolean = true) {
        exec.execute {
            val cfg = app.config
            AppLog.i("[apply] start destructive=$destructive")
            // 「保存并执行」时用户可能刚改过分辨率/缩放，强制重新探测一次；回分屏恢复用缓存加速
            if (destructive) engine.invalidateDeviceCache()
            // 提前置 running=true：执行中用户若按 Home 再点图标，也能立刻走"恢复分屏"分支
            cfg.running = true
            app.save()
            // 隐藏系统原生状态栏/导航栏（保留迪友桌面悬浮栏），在把分屏窗口带上前台之前生效
            applySystemBars(cfg)
            val log = engine.apply(cfg, destructive)
            AppLog.i("[apply] done: " + log.replace("\n", " | ").take(1200))
            try {
                val st = app.adb.shell(
                    "dumpsys window displays | grep -E 'mCurrentFocus|mLastStatusBarVisibility|mTopIsFullscreen' | head -6",
                    8000
                ).output.trim().replace("\n", " | ")
                AppLog.i("[apply] display state: " + st.take(260))
            } catch (ignored: Exception) {
            }
            lastApplyAt = System.currentTimeMillis()
            // ★ 关键：apply 刚把左右窗口重新带到前台，此时前台已变成 A/B 应用。
            // 清掉 apply 前遗留的 lastForeground（之前是桌面），否则 QUIET_AFTER_APPLY_MS 之后
            // pollForeground() 会把"apply 带上前台的右侧应用"误判成"用户从桌面点了右侧应用图标"，
            // 触发 am task resize 铺满全屏（v1.9 的 bug）。
            lastForeground = ""
            pendingMaximizePkg = ""
            AppLog.i("[apply] reset lastForeground='' (was stale desktop)")
            running = true
            app.save()
            main.post {
                updateNotification("分屏运行中")
                SettingsActivity.pushLog(log)
                showDivider(cfg)
                armPolling()
            }
        }
    }

    private fun stopSplit() {
        exec.execute {
            val cfg = app.config
            val log = engine.stop(cfg)
            restoreSystemBars(cfg)
            running = false
            cfg.running = false
            app.save()
            main.post {
                SettingsActivity.pushLog(log)
                hideDivider()
                main.removeCallbacks(pollRunnable)
                updateNotification("分屏已停止")
                stopSelf()
            }
        }
    }

    // ---------------- 需求 8：中缝小圆圈（单击回设置页） ----------------

    private fun showDivider(cfg: Config) {
        hideDivider()
        if (!Settings.canDrawOverlays(this)) {
            SettingsActivity.pushLog("[提示] 未授予“显示在其他应用上层”权限，中缝小圆圈不可用（分屏功能本身不受影响）")
            return
        }
        val density = resources.displayMetrics.density
        val sizePx = (HANDLE_SIZE_DP * density).toInt().coerceAtLeast(24)
        val ringPx = (RESIZE_RING_DP * density).toInt()
        val marginPx = (HANDLE_SAFE_MARGIN_DP * density).toInt()
        // 圆圈整体落在窗口内部所需的最小内缩 = 系统缩放手势带宽度 + 半径 + 余量
        val insetPx = ringPx + sizePx / 2 + marginPx

        // 优先用 am stack list 里真实 task 的 bounds（freeform 标题栏/inset 会让实际 bounds 与配置略有出入），
        // 拿不到再退回按分辨率缩放的配置坐标。
        val tasks = try {
            engine.tasks()
        } catch (e: Exception) {
            emptyList()
        }
        // 用 engine 的缓存设备信息（避免在主线程重复跑耗时的 dumpsys window displays）
        val info: DeviceInfo? = try {
            engine.deviceInfo()
        } catch (e: Exception) {
            null
        }
        val cfgLeft: Bounds? = info?.let { cfg.leftBounds.scaled(cfg.baseW, cfg.baseH, it.w, it.h) }
        val cfgRight: Bounds? = info?.let { cfg.rightBounds.scaled(cfg.baseW, cfg.baseH, it.w, it.h) }
        val leftB: Bounds? = tasks.firstOrNull {
            it.pkg == cfg.left?.pkg && it.mode == "freeform" && it.bounds?.isValid() == true
        }?.bounds ?: cfgLeft
        val rightB: Bounds? = tasks.firstOrNull {
            it.pkg == cfg.right?.pkg && it.mode == "freeform" && it.bounds?.isValid() == true
        }?.bounds ?: cfgRight

        // 宿主窗口：优先左窗内部，其次右窗内部；都没有就不显示（宁可不显示，也不放到中缝里）
        val host: Bounds
        val hostIsLeft: Boolean
        if (leftB != null) {
            host = leftB
            hostIsLeft = true
        } else if (rightB != null) {
            host = rightB
            hostIsLeft = false
        } else {
            SettingsActivity.pushLog("[提示] 未找到分屏窗口位置，中缝小圆圈未显示")
            return
        }

        // ⚠️ 不能放在中缝正中：20px 中缝整个落在两窗各自的 30dp(45px) 缩放手势带里，
        // 点在那里会触发 Android 10 的 TaskPositioner NPE，system_server 崩溃 → 车机重启（已从 dropbox 确认）。
        // 所以把圆圈放进宿主窗口内部、紧贴中缝但离窗口边缘 ≥ 30dp + 半径 + 12dp。
        val desiredX = if (hostIsLeft) {
            val seam = if (rightB != null) minOf(host.r, rightB.l) else host.r
            seam - insetPx
        } else {
            val seam = if (leftB != null) maxOf(host.l, leftB.r) else host.l
            seam + insetPx
        }
        val minX = host.l + sizePx / 2
        val maxX = host.r - sizePx / 2
        val centerX = if (minX <= maxX) desiredX.coerceIn(minX, maxX) else (host.l + host.r) / 2
        val minY = host.t + sizePx / 2
        val maxY = host.b - sizePx / 2
        val centerY = if (minY <= maxY) ((host.t + host.b) / 2).coerceIn(minY, maxY) else (host.t + host.b) / 2

        val v = CircleHandleView(this)
        v.setOnClickListener {
            try {
                val i = Intent(this@SplitService, SettingsActivity::class.java)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                i.putExtra(SettingsActivity.EXTRA_OPEN_SETTINGS, true)
                startActivity(i)
            } catch (ignored: Exception) {
            }
        }
        // 长按小圆圈 = 一键测试（不切换前台页面；在导航全屏/最大化状态也能触发）
        v.setOnLongClickListener {
            AppLog.i("[probe] long-press circle -> ACTION_PROBE")
            try {
                startService(Intent(this@SplitService, SplitService::class.java).setAction(ACTION_PROBE))
                Toast.makeText(this@SplitService, "一键测试：开始采集…", Toast.LENGTH_SHORT).show()
            } catch (ignored: Exception) {
            }
            true
        }

        val lp = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = centerX - sizePx / 2
        lp.y = centerY - sizePx / 2

        try {
            wm.addView(v, lp)
            divider = v
        } catch (ignored: Exception) {
        }
    }

    private fun hideDivider() {
        val d = divider ?: return
        divider = null
        try {
            wm.removeView(d)
        } catch (ignored: Exception) {
        }
    }

    // ---------------- 需求 2：竖屏处理 ----------------

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}

        override fun onDisplayRemoved(displayId: Int) {}

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            main.removeCallbacks(orientationCheck)
            main.postDelayed(orientationCheck, 700)
        }
    }

    private val orientationCheck = Runnable {
        val landscape = isLandscape()
        if (!landscape) {
            if (running && app.config.stopOnPortrait) {
                SettingsActivity.pushLog("[旋转] 检测到竖屏 → 停止分屏并回桌面")
                hideDivider()
                main.removeCallbacks(pollRunnable)
                running = false
                app.config.running = false
                app.save()
                exec.execute {
                    try {
                        // 用 shell 发 HOME，比 Intent(ACTION_MAIN/HOME) 更可靠（车机桌面是定制的）
                        app.adb.shell("input keyevent 3")
                    } catch (ignored: Exception) {
                    }
                }
            }
        } else if (running) {
            // 转回横屏：分辨率/旋转可能变了，清掉设备信息缓存后按新的 appBounds 重新布局（安全模式）
            engine.invalidateDeviceCache()
            applySplit(destructive = false)
        }
    }

    private fun isLandscape(): Boolean = try {
        val p = Point()
        displayManager.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p)
        p.x >= p.y
    } catch (e: Exception) {
        true
    }

    // ---------------- 需求 9（v2.6）：桌面点 A/B → 搬入全屏栈（等价于标题栏最大化按钮） ----------------

    private fun armPolling() {
        main.removeCallbacks(pollRunnable)
        main.postDelayed(pollRunnable, 2500)
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val cfg = app.config
            // 只要还需要"最大化"或"原生栏跟随前台显隐"，轮询就得跑
            if (!cfg.fullscreenOnAppLaunch && !cfg.hideSystemBars) {
                main.postDelayed(this, POLL_MS)
                return
            }
            exec.execute {
                try {
                    pollForeground()
                } catch (ignored: Exception) {
                }
            }
            // 前台是桌面（等用户点 A/B 图标）时加快轮询，缩短"先闪一下 freeform 小窗再铺满"的等待
            val delay = if (HOME_PKGS.contains(lastForeground)) HOME_POLL_MS else POLL_MS
            main.postDelayed(this, delay)
        }
    }

    private fun pollForeground() {
        if (engine.busy) return
        // 透明占位页（仅用于让系统建栈的瞬时窗口）会短暂成为前台：不要把它当成"离开分屏"，
        // 否则会误恢复系统原生状态栏/导航栏，并打断"桌面 → A/B"的最大化判定（v3.1）
        if (StackSeedActivity.isActive()) return
        val cfg = app.config
        // ★ 先读前台并刷新 lastForeground，再判断 QUIET_AFTER_APPLY_MS：
        // 否则 apply 后的 6 秒静默期内 lastForeground 会一直停在桌面（apply 前的值），
        // 静默期一过就会把"apply 带上前台的那一侧（右侧酷我）"误判成"从桌面点图标"。
        val pkg = engine.resumedPackage() ?: return
        val prev = lastForeground
        lastForeground = pkg
        val sinceApply = System.currentTimeMillis() - lastApplyAt
        val quiet = sinceApply < QUIET_AFTER_APPLY_MS
        if (prev != pkg) {
            AppLog.i("[poll] prev='$prev' -> pkg='$pkg' sinceApply=${sinceApply}ms quiet=$quiet")
        }

        val isSplitApp = pkg == cfg.left?.pkg || pkg == cfg.right?.pkg

        // ★ 系统原生状态栏/导航栏显隐（方案 2，v2.6 调整）：
        //   前台是分屏的 A/B（无论是左右分屏，还是桌面点图标后的单应用全屏/最大化）→ 隐藏原生栏，
        //   只露迪友桌面自己的顶部/底部悬浮栏；
        //   回桌面 / AutoSplit 设置页 / 其它应用 → 恢复原生栏。
        if (cfg.hideSystemBars && isSplitApp) {
            if (!cfg.sysBarsOverridden) {
                AppLog.i("[bars] poll: pkg='$pkg' is split app -> hide system bars")
                applySystemBars(cfg)
            }
        } else {
            if (cfg.sysBarsOverridden) {
                AppLog.i("[bars] poll: pkg='$pkg' not split app -> restore system bars")
                restoreSystemBars(cfg)
            }
        }

        // "上一个前台是桌面、当前是 A/B" → 用户从桌面点了该应用图标 → 需求 9：搬入全屏栈（等价最大化）
        // v3.2：上一个前台是 A/B 且它的任务正处在全屏栈（单应用全屏/最大化）时，用户点迪友悬浮栏
        // 或快速「回桌面→点另一个 A/B」会让前台直接从 A 变成 B（轮询不一定看得到中间的桌面）；
        // 同样视为"从桌面启动"→ 把当前 A/B 搬成全屏。否则当前应用会停在左 2/3 自由窗，前一个
        // 全屏应用要么成为错位背景（probe 190544），要么被桌面盖住只剩单窗（probe 191629）。
        val prevIsFullscreenSplitApp = prev.isNotEmpty() && prev != pkg &&
            (prev == cfg.left?.pkg || prev == cfg.right?.pkg) && isFullscreenTask(prev)
        val desktopTap = prev != pkg && isSplitApp && (HOME_PKGS.contains(prev) || prevIsFullscreenSplitApp)

        // 单应用全屏时把全屏栈收进迪友桌面上下悬浮栏之间的可见区 [0,48][1920,990]：
        //  - 桌面点图标最大化时 maximizeFromDesktop 里已立即做一次；
        //  - 这里兜底"手动点 freeform 标题栏最大化按钮"（整栈翻成全屏、bounds 回到 1920×1080）的情况，
        //    下一次轮询（约 2 秒内）自动收进可见区，画面不再被上下栏盖住。
        // desktopTap 时马上要走 maximizeFromDesktop（内部会搬栈+收进可见区），这里不必再查一次
        if (isSplitApp && !desktopTap) {
            val fgTask = engine.findTask(pkg)
            if (fgTask != null && fgTask.mode == "fullscreen" && fgTask.stackId > 0) {
                engine.fitFullscreenTask(fgTask)
            }
        }

        if (prev == pkg) {
            // 静默期内发生的"桌面 → A/B"切换，静默期结束后若前台仍是该应用则补做最大化
            if (!quiet && pendingMaximizePkg == pkg) {
                pendingMaximizePkg = ""
                if (cfg.fullscreenOnAppLaunch) maximizeFromDesktop(pkg, cfg)
            }
            return
        }
        if (!desktopTap) pendingMaximizePkg = ""
        if (quiet) {
            if (desktopTap) pendingMaximizePkg = pkg
            return
        }
        if (HOME_PKGS.contains(pkg)) return
        if (!isSplitApp) return
        // 只有"上一个前台是桌面"或"上一个 A/B 正处于单应用全屏"才算从桌面/迪友栏启动；
        // 在分屏内部互点两个 freeform 窗口时 prev 是另一个 A/B 但它不在全屏栈，不会误判
        if (!desktopTap) return
        if (!cfg.fullscreenOnAppLaunch) return
        maximizeFromDesktop(pkg, cfg)
    }

    /** prev 这个分屏应用的任务当前是否在全屏栈（单应用全屏状态） */
    private fun isFullscreenTask(pkg: String): Boolean = try {
        engine.findTask(pkg)?.mode == "fullscreen"
    } catch (e: Exception) {
        false
    }

    /**
     * 需求 9：桌面点 A/B 图标 → 把该应用任务搬到全屏标准栈（等价于 freeform 标题栏最大化按钮）：
     * 无 freeform 标题栏、铺满整个屏幕、只露迪友桌面自己的悬浮栏；应用状态保留。
     * 同时保留中缝小圆圈（长按可抓只读状态快照）。
     */
    private fun maximizeFromDesktop(pkg: String, cfg: Config) {
        val actHint = when (pkg) {
            cfg.left?.pkg -> cfg.left?.act ?: ""
            cfg.right?.pkg -> cfg.right?.act ?: ""
            else -> ""
        }
        main.post { SettingsActivity.pushLog("[桌面启动] $pkg → 单应用全屏（搬入全屏栈）…") }
        val ok = engine.maximizeFromDesktop(pkg, actHint)
        AppLog.i("[poll] desktop-icon maximize result: pkg='$pkg' ok=$ok")
        main.post {
            if (ok) {
                SettingsActivity.pushLog("[桌面启动] $pkg → 已单应用全屏（无标题栏，迪友栏可见）")
            } else {
                SettingsActivity.pushLog("[桌面启动] $pkg → 进入单应用全屏失败（详见 AppLog [max]）")
            }
        }
    }

    // ---------------- 通知 ----------------

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "分屏守护", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        val i = Intent(this, SettingsActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT)
        // 通知栏动作：一键测试（不切前台，导航全屏时也能通过下拉通知栏触发）
        val probeIntent = Intent(this, SplitService::class.java).setAction(ACTION_PROBE)
        val probePi = PendingIntent.getService(this, 2, probeIntent, PendingIntent.FLAG_UPDATE_CURRENT)
        val probeAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_manage),
            "一键测试",
            probePi
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("车机分屏")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .addAction(probeAction)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTI_ID, buildNotification(text))
        } catch (ignored: Exception) {
        }
    }
}
