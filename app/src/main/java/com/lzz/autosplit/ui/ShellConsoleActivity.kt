package com.lzz.autosplit.ui

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.lzz.autosplit.R
import com.lzz.autosplit.SplitApp

/**
 * Shell 调试控制台（M1 交付物）。
 * 等价于 `adb shell <命令>`，用来在车机上直接验证 freeform / bounds / am task 等。
 */
class ShellConsoleActivity : Activity() {

    private lateinit var etCmd: EditText
    private lateinit var tvOut: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_shell)

        etCmd = findViewById(R.id.etCmd)
        tvOut = findViewById(R.id.tvOut)

        findViewById<Button>(R.id.btnPresetStack).setOnClickListener {
            etCmd.setText("am stack list")
            run()
        }
        findViewById<Button>(R.id.btnPresetSize).setOnClickListener {
            etCmd.setText("wm size && wm density")
            run()
        }
        findViewById<Button>(R.id.btnPresetDisplays).setOnClickListener {
            etCmd.setText("dumpsys window displays | grep -E \"mRotation|mAppBounds|mBounds\"")
            run()
        }
        findViewById<Button>(R.id.btnPresetResumed).setOnClickListener {
            etCmd.setText("dumpsys activity activities | grep mResumedActivity")
            run()
        }
        findViewById<Button>(R.id.btnRun).setOnClickListener { run() }
        findViewById<Button>(R.id.btnDiag).setOnClickListener { runDiag() }

        etCmd.setText("am stack list")
    }

    /**
     * 一键诊断（与设置页「一键排查」共用同一份报告逻辑）：
     * 结果完整显示在界面，并写入 App 私有目录 + 系统 Download 文件夹。
     */
    private fun runDiag() {
        tvOut.text = "开始诊断：正在采集窗口/输入/导航栏/日志…\n"
        Thread {
            val app = SplitApp.get()
            val res = try {
                com.lzz.autosplit.core.Diagnostics.run(this, app.adb, app.config, "从调试控制台触发")
            } catch (e: Exception) {
                post("诊断失败：${e.message ?: e.javaClass.simpleName}")
                return@Thread
            }
            val sb = StringBuilder()
            sb.append("✅ ").append(res.fileName).append('\n')
            if (res.downloadPath != null) sb.append("Download：").append(res.downloadPath).append('\n')
            if (res.appFilePath != null) sb.append("备用：").append(res.appFilePath).append('\n')
            sb.append('\n').append(res.report)
            post(sb.toString())
        }.start()
    }

    private fun run() {
        val cmd = etCmd.text?.toString()?.trim() ?: return
        if (cmd.isEmpty()) return

        tvOut.text = "$ $cmd\n\n执行中…"
        Thread {
            val app = SplitApp.get() 
            val sb = StringBuilder()
            sb.append("$ ").append(cmd).append('\n')
            if (!app.adb.isConnected) {
                sb.append("连接 ADB …\n")
                if (!app.adb.connect()) {
                    sb.append("!! 连接失败：").append(app.adb.lastError ?: "未知").append('\n')
                    post(sb.toString())
                    return@Thread
                }
            }
            val r = app.adb.shell(cmd, 40000)
            if (!r.ok) sb.append("!! 执行失败：").append(r.error ?: "未知").append('\n')
            sb.append(r.output)
            if (r.output.isEmpty() && r.ok) sb.append("(无输出)")
            post(sb.toString())
        }.start()
    }

    private fun post(text: String) {
        runOnUiThread { tvOut.text = text }
    }
}
