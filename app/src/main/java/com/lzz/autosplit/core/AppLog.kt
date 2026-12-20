package com.lzz.autosplit.core

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * App 内部关键事件日志（环形缓冲，最多 [MAX] 条）：
 *  - SplitService 的 apply / 桌面启动轮询 / 前后台变化
 *  - SettingsActivity 的"从桌面点图标恢复分屏"判断
 * 都会写到这里，同时输出到 logcat（tag=AutoSplit）。
 *
 * 诊断报告的「App 内部运行日志」一节直接 dump 这里，方便把"回到桌面再点 AutoSplit 图标"前后
 * 到底发生了什么和系统窗口状态对照起来。
 */
object AppLog {
    private const val TAG = "AutoSplit"
    private const val MAX = 400

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val buf = ArrayDeque<String>()

    @Synchronized
    fun i(msg: String) {
        val line = fmt.format(Date()) + " " + msg
        while (buf.size >= MAX) buf.removeFirst()
        buf.addLast(line)
        try {
            Log.i(TAG, msg)
        } catch (ignored: Exception) {
        }
    }

    @Synchronized
    fun dump(): String = if (buf.isEmpty()) "(无)" else buf.joinToString("\n")
}
