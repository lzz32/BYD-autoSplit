package com.lzz.autosplit.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 屏幕上一块矩形区域（单位：px） */
data class Bounds(val l: Int, val t: Int, val r: Int, val b: Int) {

    fun isValid(): Boolean = r > l && b > t

    /** 按基准分辨率等比换算到实际分辨率 */
    fun scaled(fromW: Int, fromH: Int, toW: Int, toH: Int): Bounds {
        if (fromW <= 0 || fromH <= 0 || toW <= 0 || toH <= 0) return this
        if (fromW == toW && fromH == toH) return this
        val sx = toW.toDouble() / fromW
        val sy = toH.toDouble() / fromH
        return Bounds(
            (l * sx).toInt(),
            (t * sy).toInt(),
            (r * sx).toInt(),
            (b * sy).toInt()
        )
    }

    fun toArray() = intArrayOf(l, t, r, b)

    fun toJson(): JSONArray = JSONArray().put(l).put(t).put(r).put(b)

    override fun toString(): String = "[$l,$t][$r,$b] ${r - l}×${b - t}"

    companion object {
        fun fromJson(a: JSONArray?): Bounds =
            Bounds(a?.optInt(0, 0) ?: 0, a?.optInt(1, 0) ?: 0, a?.optInt(2, 0) ?: 0, a?.optInt(3, 0) ?: 0)
    }
}

/** 一个被选中的分屏应用 */
data class AppEntry(val pkg: String, val label: String, val act: String) {

    fun toJson(): JSONObject = JSONObject()
        .put("pkg", pkg)
        .put("label", label)
        .put("act", act)

    fun display(): String = if (pkg.isEmpty()) "未选择" else "$label\n$pkg/${act.ifEmpty { "(自动解析)" }}"

    companion object {
        fun fromJson(o: JSONObject?): AppEntry? {
            if (o == null) return null
            val p = o.optString("pkg", "")
            if (p.isEmpty()) return null
            return AppEntry(p, o.optString("label", p), o.optString("act", ""))
        }
    }
}

/**
 * 全部配置。bounds 以 baseW × baseH 为基准保存，
 * 运行期按实际分辨率等比缩放，绝不写死像素（调试记录第 11 节第 3 条）。
 */
class Config {

    var host: String = "127.0.0.1"
    var port: Int = 5555

    /** A：左侧 2/3 —— 默认高德导航 */
    var left: AppEntry? = AppEntry(
        "com.autonavi.amapautp",
        "高德地图",
        "com.autonavi.auto.remote.fill.UsbFillActivity"
    )

    /** B：右侧 1/3 —— 默认酷我音乐 */
    var right: AppEntry? = AppEntry(
        "cn.kuwo.kwmusiccazz",
        "酷我音乐",
        "cn.kuwo.kwmusiccar.ui.WelcomeActivity"
    )

    /** bounds 的基准分辨率（横屏 1920×1080） */
    var baseW: Int = 1920
    var baseH: Int = 1080

    var leftBounds: Bounds = Bounds(10, 60, 1270, 990)
    var rightBounds: Bounds = Bounds(1290, 60, 1910, 990)

    /** 竖屏时停止分屏并回桌面（需求 2） */
    var stopOnPortrait: Boolean = true

    /** 从桌面点本应用图标时恢复分屏（需求 7） */
    var restoreOnLaunch: Boolean = true

    /** 桌面点 A/B 图标时铺满全屏（需求 9，方案 α） */
    var fullscreenOnAppLaunch: Boolean = true

    /** 开机自动分屏 */
    var autoStartOnBoot: Boolean = false

    /**
     * 分屏时隐藏系统原生状态栏/导航栏（`global policy_control = immersive.full=*:immersive.preconfirms=*`），
     * 保留迪友桌面自己的顶部/底部悬浮栏（com.smg.dydesktop 的 APPLICATION_OVERLAY）。
     */
    var hideSystemBars: Boolean = true

    /** 我们是否已经改写 global policy_control（停止分屏/重启后据此恢复原值） */
    var sysBarsOverridden: Boolean = false

    /** 改写前 `settings get global policy_control` 的原始输出（空串或 "null" = 原本未设置） */
    var savedPolicyControl: String = ""

    /** savedPolicyControl 是否已经采集过（之后恢复/重新隐藏循环复用，省去一次 settings get） */
    var savedPolicyControlKnown: Boolean = false

    /** 当前是否处于分屏运行中（供需求 7 判断） */
    var running: Boolean = false

    fun toJson(): JSONObject = JSONObject()
        .put("host", host)
        .put("port", port)
        .put("left", left?.toJson() ?: JSONObject.NULL)
        .put("right", right?.toJson() ?: JSONObject.NULL)
        .put("baseW", baseW)
        .put("baseH", baseH)
        .put("leftBounds", leftBounds.toJson())
        .put("rightBounds", rightBounds.toJson())
        .put("stopOnPortrait", stopOnPortrait)
        .put("restoreOnLaunch", restoreOnLaunch)
        .put("fullscreenOnAppLaunch", fullscreenOnAppLaunch)
        .put("autoStartOnBoot", autoStartOnBoot)
        .put("hideSystemBars", hideSystemBars)
        .put("sysBarsOverridden", sysBarsOverridden)
        .put("savedPolicyControl", savedPolicyControl)
        .put("savedPolicyControlKnown", savedPolicyControlKnown)
        .put("running", running)

    companion object {
        fun fromJson(s: String): Config {
            val c = Config()
            try {
                val o = JSONObject(s)
                c.host = o.optString("host", c.host)
                c.port = o.optInt("port", c.port)
                c.left = AppEntry.fromJson(o.optJSONObject("left"))
                c.right = AppEntry.fromJson(o.optJSONObject("right"))
                c.baseW = o.optInt("baseW", c.baseW)
                c.baseH = o.optInt("baseH", c.baseH)
                c.leftBounds = Bounds.fromJson(o.optJSONArray("leftBounds"))
                c.rightBounds = Bounds.fromJson(o.optJSONArray("rightBounds"))
                c.stopOnPortrait = o.optBoolean("stopOnPortrait", true)
                c.restoreOnLaunch = o.optBoolean("restoreOnLaunch", true)
                c.fullscreenOnAppLaunch = o.optBoolean("fullscreenOnAppLaunch", true)
                c.autoStartOnBoot = o.optBoolean("autoStartOnBoot", false)
                c.hideSystemBars = o.optBoolean("hideSystemBars", true)
                c.sysBarsOverridden = o.optBoolean("sysBarsOverridden", false)
                c.savedPolicyControl = o.optString("savedPolicyControl", "")
                c.savedPolicyControlKnown = o.optBoolean("savedPolicyControlKnown", false)
                c.running = o.optBoolean("running", false)
            } catch (ignored: Exception) {
            }
            return c
        }
    }
}

class ConfigStore(ctx: Context) {

    private val file = File(ctx.filesDir, "config.json")

    fun load(): Config {
        return try {
            if (!file.exists()) Config() else Config.fromJson(file.readText())
        } catch (e: Exception) {
            Config()
        }
    }

    fun save(c: Config) {
        try {
            file.writeText(c.toJson().toString(2))
        } catch (ignored: Exception) {
        }
    }
}
