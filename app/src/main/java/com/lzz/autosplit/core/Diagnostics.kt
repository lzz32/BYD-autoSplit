package com.lzz.autosplit.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import com.lzz.autosplit.adb.AdbClient
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 一键排查：跑一批**只读** adb shell 命令，生成 TXT 诊断报告。
 *
 *  - 一份保存在 App 私有目录 `filesDir/diag/`（备用）
 *  - 一份写入系统公共目录 `Download/`（MediaStore；失败则用 adb shell 分块写 /sdcard/Download）
 *
 * 报告中含「App 内部运行日志」（[AppLog] 环形缓冲：设置页恢复分屏 / apply / 桌面启动轮询每次状态变化），
 * 用于排查"回桌面点 AutoSplit 图标后右侧窗口被铺满"这类轮询误判。
 *
 * 关注点：
 *  - 迪友桌面 / 系统 NavigationBar / 各种 APPLICATION_OVERLAY 窗口的层级、frame、可见性、触摸区域
 *  - 分屏 freeform 窗口、当前前台/焦点、输入分发焦点
 *  - 导航栏相关设置、桌面包与进程、近期相关日志
 */
object Diagnostics {

    private const val TAG = "AutoSplitDiag"

    class Result(
        val fileName: String,
        val report: String,
        val downloadPath: String?,
        val appFilePath: String?,
        val error: String?
    ) {
        fun summary(): String {
            val sb = StringBuilder("诊断完成\n文件：").append(fileName)
            if (downloadPath != null) sb.append("\nDownload：").append(downloadPath)
            if (appFilePath != null) sb.append("\n备用路径：").append(appFilePath)
            if (error != null) sb.append("\n说明：").append(error)
            return sb.toString()
        }
    }

    private data class Cmd(val label: String, val cmd: String, val timeoutMs: Int = 30000)

    /** 全部只读命令；每条的原始输出都会完整写进报告 */
    private val COMMANDS = listOf(
        Cmd(
            "设备属性",
            "getprop ro.product.model; getprop ro.build.display.id; getprop ro.build.fingerprint; " +
                "getprop ro.build.version.release; getprop ro.boot.bootreason; getprop ro.adb.secure; " +
                "getprop ro.debuggable"
        ),
        Cmd("屏幕尺寸/密度", "wm size; wm density"),
        Cmd("窗口显示信息(displays)", "dumpsys window displays"),
        Cmd(
            "默认 HOME 解析",
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
        ),
        Cmd(
            "Activity 前台/焦点",
            "dumpsys activity activities | grep -E \"mResumedActivity|mFocusedApp|mFocusedStack|ResumedActivity\" | head -40"
        ),
        Cmd("任务栈(am stack list)", "am stack list"),
        Cmd("窗口完整清单(dumpsys window windows)", "dumpsys window windows"),
        Cmd("窗口策略(dumpsys window policy)", "dumpsys window policy"),
        Cmd(
            "输入焦点状态",
            "dumpsys input | grep -E -A 6 \"FocusedApplication|FocusedWindow|TouchStates\" | head -120"
        ),
        Cmd("状态栏/导航栏服务(dumpsys statusbar)", "dumpsys statusbar | head -120"),
        Cmd(
            "导航栏相关设置",
            "settings get secure navigation_mode; settings get secure navigation_bar_show; " +
                "settings get global policy_control; settings get secure immersive_mode_confirmations; " +
                "settings get global device_provisioned; settings get global adb_enabled"
        ),
        Cmd("settings list secure", "settings list secure"),
        Cmd("settings list global", "settings list global"),
        Cmd("settings list system", "settings list system"),
        Cmd(
            "桌面/导航相关包",
            "pm list packages | grep -iE \"diyou|dydesktop|smg|launcher|desktop|navbar|navigation|dock|systemui|byd\""
        ),
        Cmd("第三方包清单", "pm list packages -3"),
        Cmd(
            "相关进程",
            "ps -A | grep -iE \"dydesktop|desktop|launcher|systemui|autosplit|kwmusic|amap\""
        ),
        Cmd(
            "迪友桌面包信息",
            "dumpsys package com.smg.dydesktop | grep -E \"versionName|versionCode|Activity|Service|Receiver|enabled=|permission|HOME|LAUNCHER\" | head -100"
        ),
        Cmd(
            "SurfaceFlinger 相关层",
            "dumpsys SurfaceFlinger --list | grep -iE \"dydesktop|NavigationBar|StatusBar|autosplit|freeform|amap|kwmusic\" | head -80"
        ),
        Cmd(
            "近期相关日志",
            "logcat -d -t 900 | grep -iE \"dydesktop|desktop|NavigationBar|navigation_bar|InputDispatcher|WindowManager|autosplit|ANR|statusbar\" | tail -160"
        ),
        Cmd("崩溃日志(logcat -b crash)", "logcat -b crash -d -t 100")
    )

    /** 供「一键测试」等复用：把任意文本写到系统 Download 文件夹（返回路径，失败 null） */
    fun saveTextToDownload(ctx: Context, adb: AdbClient, fileName: String, text: String): String? =
        saveToDownload(ctx, adb, fileName, text)

    /** 供「一键测试」等复用：把任意文本写到 App 私有目录 files/diag/（返回路径，失败 null） */
    fun saveTextPrivate(ctx: Context, fileName: String, text: String): String? =
        savePrivate(ctx, fileName, text)

    fun run(ctx: Context, adb: AdbClient, cfg: Config?, note: String = ""): Result {
        val now = Date()
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)
        val fileName = "AutoSplit-diag-$ts.txt"

        val ver = try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${pi.versionName} (${pi.versionCode})"
        } catch (e: Exception) {
            "?"
        }

        var connError: String? = null
        try {
            if (!adb.isConnected) {
                if (!adb.connect()) connError = adb.lastError ?: adb.phase
            }
        } catch (e: Exception) {
            connError = e.message ?: e.javaClass.simpleName
        }

        val outputs = ArrayList<Pair<Cmd, String>>()
        if (adb.isConnected) {
            for (c in COMMANDS) {
                val text = try {
                    val r = adb.shell(c.cmd, c.timeoutMs)
                    when {
                        r.output.isNotEmpty() -> r.output.trimEnd()
                        r.ok -> "(无输出)"
                        else -> "!! 执行失败：${r.error ?: "unknown"} \n" + r.output
                    }
                } catch (e: Exception) {
                    "!! 执行异常：${e.message ?: e.javaClass.simpleName}"
                }
                outputs.add(c to text)
            }
        }

        val sb = StringBuilder()
        sb.append("AutoSplit 一键排查报告\n")
        sb.append("时间：").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)).append('\n')
        sb.append("App：").append(ver).append('\n')
        if (note.isNotEmpty()) sb.append("说明：").append(note).append('\n')
        sb.append("系统：").append(android.os.Build.MODEL).append(" / Android ").append(android.os.Build.VERSION.RELEASE)
            .append(" / ").append(android.os.Build.DISPLAY).append('\n')
        if (cfg != null) {
            sb.append("分屏配置：left=").append(cfg.left?.pkg).append('/').append(cfg.left?.act)
                .append(" right=").append(cfg.right?.pkg).append('/').append(cfg.right?.act).append('\n')
            sb.append("坐标配置：base=").append(cfg.baseW).append('x').append(cfg.baseH)
                .append(" left=").append(cfg.leftBounds).append(" right=").append(cfg.rightBounds)
                .append(" running=").append(cfg.running).append('\n')
        }
        sb.append("ADB：").append(if (adb.isConnected) "已连接 ${cfg?.host ?: "127.0.0.1"}:${cfg?.port ?: 5555}" else "未连接（${connError ?: "unknown"}）")
            .append('\n')

        sb.append("\n==================== App 内部运行日志（最近 ${AppLog.dump().lines().size} 行） ====================\n")
        sb.append(AppLog.dump()).append('\n')

        val winRaw = outputs.firstOrNull { it.first.label.startsWith("窗口完整清单") }?.second
        sb.append("\n==================== 窗口摘要（自动解析 dumpsys window windows） ====================\n")
        if (winRaw != null) {
            sb.append(summarizeWindows(winRaw))
        } else {
            sb.append("(没有窗口数据：ADB 未连接或命令失败)\n")
        }

        sb.append("\n==================== 命令原始输出 ====================\n")
        if (outputs.isEmpty()) {
            sb.append("(ADB 未连接，未执行任何命令；错误：${connError ?: "unknown"})\n")
        }
        outputs.forEachIndexed { idx, (c, text) ->
            sb.append("\n### ").append(idx + 1).append(". ").append(c.label).append('\n')
            sb.append("$ ").append(c.cmd).append('\n')
            sb.append(text).append('\n')
        }

        val report = sb.toString()

        val appFilePath = savePrivate(ctx, fileName, report)
        val downloadPath = saveToDownload(ctx, adb, fileName, report)

        return Result(fileName, report, downloadPath, appFilePath, connError)
    }

    /**
     * 从原始 `dumpsys window windows` 抽取一行一个窗口的摘要，便于快速阅读（原始 dump 仍在后面完整保留）。
     * 字段：Window#、包/窗口名、type、frame、baseLayer、isVisible、flags、touchable region。
     */
    private fun summarizeWindows(raw: String): String {
        val out = StringBuilder()
        val headerRe = Regex("""^\s*Window #(\d+) Window\{[0-9a-f]+ u(\d+) ([^}]+)\}:""")
        val tyRe = Regex("""\bty=([A-Z0-9_a-z]+)""")
        val frameRe = Regex("""mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")
        val layerRe = Regex("""mBaseLayer=(\d+)""")
        val visibleRe = Regex("""isVisible=(true|false)""")
        val touchRe = Regex("""touchable region=(.*)$""")

        var curNo: String? = null
        var curName: String = ""
        var ty = ""
        var frame = ""
        var layer = ""
        var visible = ""
        var flags = ""
        var touch = ""
        var count = 0

        fun flush() {
            val no = curNo ?: return
            count++
            out.append('#').append(no).append(" name=").append(curName)
            if (ty.isNotEmpty()) out.append(" ty=").append(ty)
            if (frame.isNotEmpty()) out.append(" frame=").append(frame)
            if (layer.isNotEmpty()) out.append(" layer=").append(layer)
            if (visible.isNotEmpty()) out.append(" visible=").append(visible)
            if (flags.isNotEmpty()) out.append(" flags=").append(flags.take(140))
            if (touch.isNotEmpty()) out.append(" touchable=").append(touch.take(120))
            out.append('\n')
        }

        for (line in raw.split("\n")) {
            val hm = headerRe.find(line)
            if (hm != null) {
                flush()
                curNo = hm.groupValues[1]
                curName = hm.groupValues[3].trim()
                ty = ""; frame = ""; layer = ""; visible = ""; flags = ""; touch = ""
                continue
            }
            if (curNo == null) continue
            if (ty.isEmpty()) tyRe.find(line)?.let { ty = it.groupValues[1] }
            if (frame.isEmpty()) frameRe.find(line)?.let {
                frame = "[${it.groupValues[1]},${it.groupValues[2]}][${it.groupValues[3]},${it.groupValues[4]}]"
            }
            if (layer.isEmpty()) layerRe.find(line)?.let { layer = it.groupValues[1] }
            if (visible.isEmpty()) visibleRe.find(line)?.let { visible = it.groupValues[1] }
            if (flags.isEmpty() && line.trimStart().startsWith("fl=")) {
                flags = line.trim().removePrefix("fl=").trim()
            }
            if (touch.isEmpty()) touchRe.find(line)?.let { touch = it.groupValues[1].trim() }
        }
        flush()
        if (count == 0) return "(未能自动解析窗口条目，请看下方原始 dump)\n"
        return out.toString()
    }

    private fun savePrivate(ctx: Context, name: String, text: String): String? = try {
        val dir = File(ctx.filesDir, "diag")
        dir.mkdirs()
        val f = File(dir, name)
        f.writeText(text)
        f.absolutePath
    } catch (e: Exception) {
        Log.w(TAG, "savePrivate failed: ${e.message}")
        null
    }

    /**
     * 写入系统 Download 目录：
     *  1) 优先 MediaStore.Downloads（Android 10 无需存储权限，落到 /sdcard/Download/<name>）
     *  2) 失败则通过 adb shell 分块 base64 直接写 /sdcard/Download/<name>
     */
    private fun saveToDownload(ctx: Context, adb: AdbClient, name: String, text: String): String? {
        val bytes = text.toByteArray(Charsets.UTF_8)

        // ---- 1) MediaStore ----
        try {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri: Uri? = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                val ok = try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) } != null
                } catch (e: Exception) {
                    Log.w(TAG, "MediaStore write failed: ${e.message}")
                    false
                }
                if (ok) {
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    return "Download/$name"
                }
                try {
                    resolver.delete(uri, null, null)
                } catch (ignored: Exception) {
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore insert failed: ${e.message}")
        }

        // ---- 2) adb shell 兜底 ----
        if (!adb.isConnected) return null
        return try {
            val path = "/sdcard/Download/$name"
            val mk = adb.shell("mkdir -p /sdcard/Download && : > '$path'", 8000)
            if (!mk.ok) return null
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val chunk = 3000
            var off = 0
            while (off < b64.length) {
                val part = b64.substring(off, minOf(off + chunk, b64.length))
                val r = adb.shell("printf '%s' '$part' | base64 -d >> '$path'", 8000)
                if (!r.ok) return null
                off += chunk
            }
            path
        } catch (e: Exception) {
            Log.w(TAG, "shell save failed: ${e.message}")
            null
        }
    }
}
