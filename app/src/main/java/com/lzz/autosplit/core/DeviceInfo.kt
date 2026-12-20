package com.lzz.autosplit.core

import com.lzz.autosplit.adb.AdbClient

/**
 * 实时探测屏幕信息（全部通过 shell 拿，比本地 API 准，且和 `am task resize` 的坐标系一致）。
 *
 * 该 ROM 特征（调试记录第 12 节）：
 *   - 横屏：1920×1080，mAppBounds = Rect(0, 0 - 1920, 990)  ← 底部导航栏 90px
 *   - 竖屏：1080×1920，mAppBounds = Rect(0, 0 - 1080, 1830)
 * 判定横竖只看宽高比较，**不能看 rotation**（竖屏时 rotation 是 270）。
 */
data class DeviceInfo(
    val w: Int,
    val h: Int,
    val appL: Int,
    val appT: Int,
    val appR: Int,
    val appB: Int,
    val rotation: Int
) {

    val isLandscape: Boolean get() = w >= h

    /** 整块可用区（去掉状态栏 / 导航栏） */
    val fullBounds: Bounds get() = Bounds(appL, appT, appR, appB)

    fun describe(): String =
        "分辨率 ${w}×${h}  可用区 [${appL},${appT}]-[${appR},${appB}]  rotation=$rotation  " +
            (if (isLandscape) "横屏" else "竖屏")

    companion object {

        fun probe(adb: AdbClient): DeviceInfo {
            var w = 1920
            var h = 1080

            val sizeOut = adb.shell("wm size").output
            val override = Regex("Override size:\\s*(\\d+)x(\\d+)").find(sizeOut)
            val physical = Regex("Physical size:\\s*(\\d+)x(\\d+)").find(sizeOut)
            val sizeMatch = override ?: physical
            if (sizeMatch != null) {
                w = sizeMatch.groupValues[1].toIntOrNull() ?: w
                h = sizeMatch.groupValues[2].toIntOrNull() ?: h
            }

            var l = 0
            var t = 0
            var r = w
            var b = h
            var rot = 0

            val d = adb.shell("dumpsys window displays").output
            Regex("mAppBounds=Rect\\((-?\\d+),\\s*(-?\\d+)\\s*-\\s*(-?\\d+),\\s*(-?\\d+)\\)")
                .findAll(d)
                .forEach { m ->
                    val al = m.groupValues[1].toIntOrNull() ?: return@forEach
                    val at = m.groupValues[2].toIntOrNull() ?: return@forEach
                    val ar = m.groupValues[3].toIntOrNull() ?: return@forEach
                    val ab = m.groupValues[4].toIntOrNull() ?: return@forEach
                    if (ar > al && ab > at) {
                        l = al
                        t = at
                        r = ar
                        b = ab
                    }
                }

            Regex("mRotation=ROTATION_(\\d+)").find(d)?.let {
                rot = (it.groupValues[1].toIntOrNull() ?: 0) / 90
            }

            if (r <= l || b <= t) {
                l = 0
                t = 0
                r = w
                b = h
            }
            return DeviceInfo(w, h, l, t, r, b, rot)
        }
    }
}
