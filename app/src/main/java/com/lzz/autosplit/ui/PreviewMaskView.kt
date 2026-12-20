package com.lzz.autosplit.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** 预览蒙版的绘制：左块红、右块蓝、白框 + 尺寸文字 */
class PreviewMaskView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val left = Rect()
    private val right = Rect()

    private val fillLeft = Paint().apply {
        style = Paint.Style.FILL
        color = Color.argb(0x66, 0xFF, 0x3B, 0x30)
    }
    private val fillRight = Paint().apply {
        style = Paint.Style.FILL
        color = Color.argb(0x66, 0x00, 0xA0, 0xFF)
    }
    private val stroke = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.WHITE
        isAntiAlias = true
    }
    private val gapPaint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.argb(0xCC, 0xFF, 0xFF, 0x00)
    }
    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 40f
        isAntiAlias = true
        setShadowLayer(6f, 0f, 0f, Color.BLACK)
    }
    private val hintPaint = Paint().apply {
        color = Color.argb(0xFF, 0xCC, 0xCC, 0xCC)
        textSize = 26f
        isAntiAlias = true
    }

    fun setAreas(leftArr: IntArray, rightArr: IntArray) {
        if (leftArr.size >= 4) left.set(leftArr[0], leftArr[1], leftArr[2], leftArr[3])
        if (rightArr.size >= 4) right.set(rightArr[0], rightArr[1], rightArr[2], rightArr[3])
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val lf = RectF(left)
        val rf = RectF(right)

        canvas.drawRect(lf, fillLeft)
        canvas.drawRect(lf, stroke)

        canvas.drawRect(rf, fillRight)
        canvas.drawRect(rf, stroke)

        // 中缝（长按热区）高亮
        if (right.left > left.right) {
            canvas.drawRect(
                left.right.toFloat(),
                minOf(left.top, right.top).toFloat(),
                right.left.toFloat(),
                maxOf(left.bottom, right.bottom).toFloat(),
                gapPaint
            )
        }

        // 只在底部画一行极小的坐标提示，不画任何“标题”，保证能看清下层 App 内容
        canvas.drawText(
            "A $left   B $right",
            20f,
            height - 16f,
            hintPaint
        )
    }
}
