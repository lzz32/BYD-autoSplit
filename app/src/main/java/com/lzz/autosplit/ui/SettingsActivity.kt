package com.lzz.autosplit.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.lzz.autosplit.R
import com.lzz.autosplit.SplitApp
import com.lzz.autosplit.core.Bounds
import com.lzz.autosplit.core.Config
import com.lzz.autosplit.core.DeviceInfo
import com.lzz.autosplit.service.SplitService

/**
 * 设置页（需求 1~5）。
 *
 * 特殊行为（需求 7）：若当前处于分屏运行中且开启了"从桌面点图标恢复分屏"，
 * 打开本页时不会停在设置界面，而是直接触发恢复并退出 —— 用户点图标即见分屏结果。
 */
class SettingsActivity : Activity() {

    companion object {
        const val REQ_LEFT = 101
        const val REQ_RIGHT = 102

        /** 中缝小圆圈打开设置页时带的 extra：不要走"点图标直接恢复分屏"的逻辑 */
        const val EXTRA_OPEN_SETTINGS = "open_settings"

        @Volatile
        private var sink: ((String) -> Unit)? = null

        /** 供 SplitService 把执行日志回显到设置页 */
        fun pushLog(text: String) {
            sink?.invoke(text)
        }
    }

    private val app: SplitApp by lazy { SplitApp.get() }
    private val cfg: Config get() = app.config

    private lateinit var tvDevice: TextView
    private lateinit var tvAdb: TextView
    private lateinit var tvLeft: TextView
    private lateinit var tvRight: TextView
    private lateinit var tvLog: TextView

    private lateinit var etLL: EditText
    private lateinit var etLT: EditText
    private lateinit var etLR: EditText
    private lateinit var etLB: EditText
    private lateinit var etRL: EditText
    private lateinit var etRT: EditText
    private lateinit var etRR: EditText
    private lateinit var etRB: EditText

    private lateinit var cbPortrait: CheckBox
    private lateinit var cbRestore: CheckBox
    private lateinit var cbFullscreen: CheckBox
    private lateinit var cbBoot: CheckBox
    private lateinit var cbHideBars: CheckBox

    /** 设置页 UI 是否已初始化（自动恢复分屏时延后到真正需要显示设置页时再初始化） */
    private var uiReady = false

    /** 本次启动是"从桌面点图标静默恢复分屏"：onResume 时保持窗口透明，不闪设置页 */
    private var silentRestore = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 需求 7：从桌面点本应用图标 → 直接恢复分屏（不显示设置页、也不闪设置页）
        if (tryRestoreFromLauncher(intent)) return

        showSettingsUi()
    }

    /**
     * 真正显示设置页时调用：
     *  - 先把窗口 alpha 恢复为 1（自动恢复分屏时曾设为 0 保持完全透明）；
     *  - 首次显示时才 setContentView + bind 并连接 ADB；之后（同一实例 onNewIntent）只刷新数值。
     */
    private fun showSettingsUi() {
        silentRestore = false
        // 恢复默认输入法弹出策略（静默恢复期间会改成 ALWAYS_HIDDEN 防止隐藏窗口弹出键盘）
        try {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED)
        } catch (ignored: Exception) {
        }
        setWindowAlpha(1f)
        if (uiReady) {
            loadValues()
            return
        }
        setContentView(R.layout.activity_settings)
        bind()
        uiReady = true
        loadValues()
        bindEvents()
        sink = { text -> runOnUiThread { tvLog.text = text } }
        autoConnect()
    }

    private fun setWindowAlpha(alpha: Float) {
        try {
            val lp = window.attributes
            if (lp.alpha != alpha) {
                lp.alpha = alpha
                window.attributes = lp
            }
        } catch (ignored: Exception) {
        }
    }

    /**
     * Activity 是 singleTop：按 Home 后再点桌面图标，系统走的是 onNewIntent（不会重新 onCreate）。
     * 原来判断只写在 onCreate 里，所以会停在设置页而不是恢复分屏 —— 这里补上。
     */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (tryRestoreFromLauncher(intent)) return
        // 从小圆圈/通知等带 EXTRA_OPEN_SETTINGS 打开（或此前只是自动恢复实例）→ 显示/刷新设置页
        showSettingsUi()
    }

    /**
     * 分屏运行中且开启"从桌面点图标恢复分屏"：直接触发重新分屏。
     * 从中缝小圆圈（带 EXTRA_OPEN_SETTINGS）进来时不处理，留在设置页。
     * 返回 true 表示已处理，调用方必须立即 return。
     *
     * ★ 两个关键点（v2.4）：
     *  1. **不 finish()**：保留 SettingsActivity 实例在后台（与"保存并执行"路径一致），
     *     分屏窗口由 service 的 `am start` 带到前台盖住本页 —— v2.2 实测这样原生系统栏保持隐藏；
     *  2. **窗口 alpha 设为 0**：本页全程透明，不会再闪一下设置页（桌面保持可见，直到分屏窗口起来）。
     *     窗口本身仍存在（fullscreen/opaque 属性不变），所以不影响第 1 点的系统栏行为；
     *     等用户之后点小圆圈进设置页时再在 showSettingsUi() 里把 alpha 恢复为 1 并加载页面。
     */
    private fun tryRestoreFromLauncher(intent: Intent?): Boolean {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) == true) return false
        if (!(cfg.running && cfg.restoreOnLaunch)) return false
        com.lzz.autosplit.core.AppLog.i("[settings] launcher tap -> restore split (ACTION_RESTORE), cfg.running=true, hide settings window (alpha=0)")
        // 先隐身（不先加载布局、不闪设置页），再让服务执行恢复
        silentRestore = true
        setWindowAlpha(0f)
        // ★ 关键：如果设置页之前打开过（uiReady=true，界面里有 EditText 且可能处于上次编辑焦点），
        //   仅把窗口 alpha 设 0 只隐藏应用窗口；系统输入法（IME）是独立窗口，窗口重新获得焦点时
        //   输入法仍会弹出来（v2.9 实测：桌面点图标恢复分屏时会先黑屏再弹出输入法键盘）。
        //   这里清掉输入框焦点、隐藏输入法，并把软键盘状态设为 ALWAYS_HIDDEN，直到真正显示设置页。
        suppressIme()
        // 用 ACTION_RESTORE（安全模式）：只搬栈/提前台 + resize，绝不 force-stop
        SplitService.start(this, SplitService.ACTION_RESTORE)
        return true
    }

    /** 静默恢复分屏时收起输入法并清除输入框焦点，避免隐藏的设置页窗口带出系统键盘 */
    private fun suppressIme() {
        try {
            currentFocus?.clearFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        } catch (ignored: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        // 只有真正在显示设置页时才恢复不透明；静默恢复分屏的实例保持透明、不弹输入法
        if (silentRestore) {
            setWindowAlpha(0f)
            suppressIme()
        } else if (uiReady) {
            try {
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED)
            } catch (ignored: Exception) {
            }
            setWindowAlpha(1f)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 窗口被拉到前台获得焦点时再兜底一次（部分 ROM 会在这里自动恢复上次的输入法状态）
        if (hasFocus && silentRestore) suppressIme()
    }

    override fun onPause() {
        super.onPause()
        // 分屏运行中：退到后台就保持窗口透明，避免下次从桌面点图标恢复分屏时闪一下设置页；
        // 同时清焦点/收输入法，避免下次带出键盘
        if (cfg.running && cfg.restoreOnLaunch) {
            setWindowAlpha(0f)
            suppressIme()
        }
    }

    override fun onDestroy() {
        sink = null
        super.onDestroy()
    }

    private fun bind() {
        tvDevice = findViewById(R.id.tvDevice)
        tvAdb = findViewById(R.id.tvAdb)
        tvLeft = findViewById(R.id.tvLeft)
        tvRight = findViewById(R.id.tvRight)
        tvLog = findViewById(R.id.tvLog)

        etLL = findViewById(R.id.etLL)
        etLT = findViewById(R.id.etLT)
        etLR = findViewById(R.id.etLR)
        etLB = findViewById(R.id.etLB)
        etRL = findViewById(R.id.etRL)
        etRT = findViewById(R.id.etRT)
        etRR = findViewById(R.id.etRR)
        etRB = findViewById(R.id.etRB)

        cbPortrait = findViewById(R.id.cbPortrait)
        cbRestore = findViewById(R.id.cbRestore)
        cbFullscreen = findViewById(R.id.cbFullscreen)
        cbBoot = findViewById(R.id.cbBoot)
        cbHideBars = findViewById(R.id.cbHideBars)
    }

    private fun loadValues() {
        val c = cfg
        set(etLL, c.leftBounds.l); set(etLT, c.leftBounds.t); set(etLR, c.leftBounds.r); set(etLB, c.leftBounds.b)
        set(etRL, c.rightBounds.l); set(etRT, c.rightBounds.t); set(etRR, c.rightBounds.r); set(etRB, c.rightBounds.b)

        cbPortrait.isChecked = c.stopOnPortrait
        cbRestore.isChecked = c.restoreOnLaunch
        cbFullscreen.isChecked = c.fullscreenOnAppLaunch
        cbBoot.isChecked = c.autoStartOnBoot
        cbHideBars.isChecked = c.hideSystemBars

        refreshAppLabels()
        tvAdb.text = "未连接（端口 ${c.port}）"
        tvLog.text = ""
    }

    private fun bindEvents() {
        findViewById<Button>(R.id.btnConnect).setOnClickListener { connect() }
        findViewById<Button>(R.id.btnShell).setOnClickListener {
            startActivity(Intent(this, ShellConsoleActivity::class.java))
        }
        findViewById<Button>(R.id.btnDiag).setOnClickListener { startDiagnostics() }
        findViewById<Button>(R.id.btnPickLeft).setOnClickListener {
            startActivityForResult(Intent(this, AppPickerActivity::class.java), REQ_LEFT)
        }
        findViewById<Button>(R.id.btnPickRight).setOnClickListener {
            startActivityForResult(Intent(this, AppPickerActivity::class.java), REQ_RIGHT)
        }
        findViewById<Button>(R.id.btnDefaults).setOnClickListener { loadDefaults() }
        findViewById<Button>(R.id.btnPreview).setOnClickListener { preview() }
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            readValues()
            app.save()
            toast("已保存")
        }
        findViewById<Button>(R.id.btnApply).setOnClickListener { saveAndApply() }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            tvLog.text = "正在停止分屏…"
            SplitService.start(this, SplitService.ACTION_STOP)
        }
    }

    // ---------------- ADB ----------------

    private var connecting = false

    private fun autoConnect() {
        doConnect(false)
    }

    private fun connect() {
        doConnect(true)
    }

    /** 连接并实时显示握手阶段（定位卡在 TCP / AUTH / 授权哪一步） */
    private fun doConnect(showToast: Boolean) {
        if (connecting) return
        connecting = true

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val ticker = object : Runnable {
            override fun run() {
                tvAdb.text = "正在连接 ${cfg.host}:${cfg.port} …\n" + app.adb.phase
                handler.postDelayed(this, 400)
            }
        }
        handler.post(ticker)

        Thread {
            val ok = app.adb.connect()
            val msg = if (ok) {
                "✅ 已连接 ${cfg.host}:${cfg.port}\n${app.adb.phase}"
            } else {
                val authHint = if (app.adb.lastFailure == com.lzz.autosplit.adb.AdbConnectFailure.AUTH_REJECTED) {
                    "\n提示：弹窗出现后请勾选「一律允许使用这台计算机进行调试」再点「允许」；" +
                        "若已勾选仍失败，请确认弹窗是否在 60 秒内点完。"
                } else {
                    ""
                }
                "❌ 连接失败：${app.adb.lastError ?: app.adb.phase}$authHint\n\n" +
                    "端口探测：${app.adb.probePort()}"
            }
            runOnUiThread {
                handler.removeCallbacks(ticker)
                connecting = false
                tvAdb.text = msg
                if (!ok && showToast) toast("ADB 连接失败，详细原因见上方文字")
            }
            if (ok) probeDevice()
        }.start()
    }

    private fun probeDevice() {
        Thread {
            val info: DeviceInfo? = try {
                DeviceInfo.probe(app.adb)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                tvDevice.text = info?.describe() ?: "读取失败（ADB 未连接？）"
            }
        }.start()
    }

    // ---------------- 需求 3：选择应用 ----------------

    private fun refreshAppLabels() {
        tvLeft.text = "左侧(2/3)：" + (cfg.left?.display() ?: "未选择")
        tvRight.text = "右侧(1/3)：" + (cfg.right?.display() ?: "未选择")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val pkg = data.getStringExtra(AppPickerActivity.EXTRA_PKG) ?: return
        val label = data.getStringExtra(AppPickerActivity.EXTRA_LABEL) ?: pkg
        val act = data.getStringExtra(AppPickerActivity.EXTRA_ACT) ?: ""
        val entry = com.lzz.autosplit.core.AppEntry(pkg, label, act)
        when (requestCode) {
            REQ_LEFT -> cfg.left = entry
            REQ_RIGHT -> cfg.right = entry
        }
        refreshAppLabels()
        app.save()
    }

    // ---------------- 需求 4：坐标 / 预览 ----------------

    private fun loadDefaults() {
        val info = try {
            DeviceInfo.probe(app.adb)
        } catch (e: Exception) {
            null
        }
        val w = info?.w ?: 1920
        val h = info?.h ?: 1080
        val top = if (info != null) info.appT else 60
        val bottom = if (info != null) info.appB else 990

        // 左 2/3、右 1/3，中间留 20px 给中缝小圆圈
        val gap = 20
        val splitX = w * 2 / 3
        val lb = Bounds(10, top, splitX - gap / 2, bottom)
        val rb = Bounds(splitX + gap / 2, top, w - 10, bottom)

        set(etLL, lb.l); set(etLT, lb.t); set(etLR, lb.r); set(etLB, lb.b)
        set(etRL, rb.l); set(etRT, rb.t); set(etRR, rb.r); set(etRB, rb.b)

        cfg.baseW = w
        cfg.baseH = h
        toast("已按当前分辨率 $w × $h 载入默认坐标")
    }

    private fun preview() {
        readValues()
        val p = Point()
        windowManager.defaultDisplay.getRealSize(p)
        val c = cfg
        val lb = c.leftBounds.scaled(c.baseW, c.baseH, p.x, p.y)
        val rb = c.rightBounds.scaled(c.baseW, c.baseH, p.x, p.y)
        val i = Intent(this, PreviewActivity::class.java)
        i.putExtra(PreviewActivity.EXTRA_LEFT, lb.toArray())
        i.putExtra(PreviewActivity.EXTRA_RIGHT, rb.toArray())
        i.putExtra(PreviewActivity.EXTRA_W, p.x)
        i.putExtra(PreviewActivity.EXTRA_H, p.y)
        startActivity(i)
    }

    // ---------------- 需求 5：保存并执行 ----------------

    private fun saveAndApply() {
        readValues()
        app.save()

        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("需要「显示在其他应用上层」权限")
                .setMessage("用于在左右两窗中间显示一个小圆圈按钮（单击回到设置页）。\n不授权也能分屏，只是这个小圆圈不可用。")
                .setPositiveButton("去授权") { _, _ ->
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (ignored: Exception) {
                    }
                }
                .setNegativeButton("暂不", null)
                .show()
        }

        tvLog.text = "正在执行分屏…"
        SplitService.start(this, SplitService.ACTION_APPLY)
    }

    // ---------------- 一键排查 ----------------

    /**
     * 一键排查（导航栏重叠 / 点击无反应等）：
     *  不读取、不保存当前表单（不改配置）→ 交接给 SplitService.ACTION_DIAG →
     *  本页 finish()，服务先把分屏窗口重新提到前台（保持"分屏显示"现场），
     *  再跑只读 adb 命令生成 TXT（App 私有目录 + 系统 Download 文件夹）。
     */
    private fun startDiagnostics() {
        tvLog.text = "开始一键排查：将退回分屏显示后采集，约 20~40 秒…\n" +
            "完成后会提示保存路径（Download/AutoSplit-diag-*.txt）"
        SplitService.start(this, SplitService.ACTION_DIAG)
        finish()
    }

    // ---------------- 工具 ----------------

    private fun readValues() {
        val c = cfg
        val newLeft = Bounds(i(etLL), i(etLT), i(etLR), i(etLB))
        val newRight = Bounds(i(etRL), i(etRT), i(etRR), i(etRB))
        if (newLeft.isValid()) c.leftBounds = newLeft else toast("左侧坐标无效，已保留原值")
        if (newRight.isValid()) c.rightBounds = newRight else toast("右侧坐标无效，已保留原值")
        c.stopOnPortrait = cbPortrait.isChecked
        c.restoreOnLaunch = cbRestore.isChecked
        c.fullscreenOnAppLaunch = cbFullscreen.isChecked
        c.autoStartOnBoot = cbBoot.isChecked
        c.hideSystemBars = cbHideBars.isChecked
    }

    private fun i(e: EditText): Int = e.text.toString().trim().toIntOrNull() ?: 0

    private fun set(e: EditText, v: Int) {
        e.setText(v.toString())
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
