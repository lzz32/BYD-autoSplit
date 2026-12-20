package com.lzz.autosplit.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/**
 * 分屏中缝上的圆形手柄：**单击**回到 AutoSplit 设置页。
 *
 * 只占中缝正中一个小圆区域，不拦截两侧窗口的触摸。
 * 原来的"长按整条中缝"在车机上会触发系统重启，已废弃。
 */
class CircleHandleView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEAF2FF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEAF2FF.toInt()
        style = Paint.Style.FILL
    }

    init {
        isClickable = true
        isFocusable = false
        contentDescription = "打开分屏设置"
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - strokePaint.strokeWidth
        if (r <= 0f) return

        // 按下时高亮，给用户一点点击反馈
        fillPaint.color = if (isPressed) 0xF02C4E7A.toInt() else 0xD91B2635.toInt()
        canvas.drawCircle(cx, cy, r, fillPaint)
        canvas.drawCircle(cx, cy, r, strokePaint)

        // 中间三个小圆点（横向），提示这里可以点
        val dotR = 3.5f * density
        val gap = 10f * density
        canvas.drawCircle(cx - gap, cy, dotR, dotPaint)
        canvas.drawCircle(cx, cy, dotR, dotPaint)
        canvas.drawCircle(cx + gap, cy, dotR, dotPaint)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }
}
