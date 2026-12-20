package com.lzz.autosplit.core

import com.lzz.autosplit.adb.AdbClient

/** 一个窗口任务（来自 `am stack list` 的一行 taskId=xxx） */
data class TaskInfo(
    val taskId: Int,
    val pkg: String,
    val act: String,
    val stackId: Int,
    val mode: String,
    val visible: Boolean,
    val bounds: Bounds?,
    /** 所属 stack 的 bounds（`Stack id=xx bounds=[l,t][r,b]`；am stack resize 后会变） */
    val stackBounds: Bounds? = null
) {
    fun describe(): String = "task=$taskId $pkg mode=$mode bounds=$bounds visible=$visible"
}

/**
 * 解析 `am stack list` 的输出。
 *
 * 该 ROM 每个 task 独立占一个 stack（调试记录第 7/9 节），实际输出形如：
 *
 *   Stack id=6 bounds=[0,0][1080,1920] displayId=0 userId=0
 *     configuration={ ... mWindowingMode=freeform ... }
 *     taskId=10: cn.kuwo.kwmusiccazz/cn.kuwo.kwmusiccar.ui.WelcomeActivity bounds=[1008,84][1648,990] userId=0 visible=false topActivity=ComponentInfo{...}
 */
class TaskRepository(private val adb: AdbClient) {

    fun list(): List<TaskInfo> {
        val out = adb.amCmd("stack list").output
        val result = ArrayList<TaskInfo>()
        var stackId = -1
        var mode = ""
        var stackBounds: Bounds? = null

        val stackRe = Regex("""Stack id=(\d+)\s+bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")
        val modeRe = Regex("""mWindowingMode=(\w+)""")
        val taskRe = Regex(
            """taskId=(\d+):\s*([^/\s]+)/(\S+)\s+bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\].*?visible=(true|false)"""
        )

        for (line in out.split("\n")) {
            val sm = stackRe.find(line)
            if (sm != null) {
                stackId = sm.groupValues[1].toIntOrNull() ?: -1
                stackBounds = Bounds(
                    sm.groupValues[2].toIntOrNull() ?: 0,
                    sm.groupValues[3].toIntOrNull() ?: 0,
                    sm.groupValues[4].toIntOrNull() ?: 0,
                    sm.groupValues[5].toIntOrNull() ?: 0
                )
                mode = ""
            }
            if (line.contains("configuration")) {
                modeRe.find(line)?.let { mode = it.groupValues[1] }
            }
            val tm = taskRe.find(line) ?: continue
            val g = tm.groupValues
            result.add(
                TaskInfo(
                    taskId = g[1].toIntOrNull() ?: -1,
                    pkg = g[2],
                    act = g[3],
                    stackId = stackId,
                    mode = mode,
                    visible = g[8] == "true",
                    bounds = Bounds(
                        g[4].toIntOrNull() ?: 0,
                        g[5].toIntOrNull() ?: 0,
                        g[6].toIntOrNull() ?: 0,
                        g[7].toIntOrNull() ?: 0
                    ),
                    stackBounds = stackBounds
                )
            )
        }
        return result
    }

    fun find(pkg: String): TaskInfo? = list().firstOrNull { it.pkg == pkg }

    /** 当前 resumed（前台）的包名 */
    fun resumedPackage(): String? {
        val out = adb.shell("dumpsys activity activities | grep mResumedActivity").output
        val m = Regex("""mResumedActivity:.*?\su\d+\s+([A-Za-z0-9_.]+)/""").find(out) ?: return null
        return m.groupValues[1]
    }
}
