package com.lzz.autosplit.ui

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import com.lzz.autosplit.R

/**
 * 坐标预览（需求 4）：半透明蒙版盖在真实画面上，显示左 2/3 / 右 1/3 的范围。
 * 左上角/顶部有「← 返回设置」按钮（点击 = finish，回到设置页）。
 */
class PreviewActivity : Activity() {

    companion object {
        const val EXTRA_LEFT = "lb"
        const val EXTRA_RIGHT = "rb"
        const val EXTRA_W = "w"
        const val EXTRA_H = "h"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preview)

        val mask = findViewById<PreviewMaskView>(R.id.mask)

        val lb = intent.getIntArrayExtra(EXTRA_LEFT) ?: intArrayOf(0, 0, 0, 0)
        val rb = intent.getIntArrayExtra(EXTRA_RIGHT) ?: intArrayOf(0, 0, 0, 0)
        mask.setAreas(lb, rb)

        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }
    }
}
