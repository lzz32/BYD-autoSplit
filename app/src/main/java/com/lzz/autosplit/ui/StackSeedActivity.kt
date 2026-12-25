package com.lzz.autosplit.ui

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.lzz.autosplit.core.AppLog

/**
 * 占位 Activity（对用户完全不可见，仅在 StackSeedActivity 所在进程内运行，不显示任何内容）。
 *
 * 作用：Android 10 的 shell 没有"新建 freeform 栈"的命令，但 `am start --windowingMode 5/1
 * --activity-multiple-task` 启动一个**没有现存任务**的 Activity 时，系统一定会新建一条
 * freeform / fullscreen 栈（ActivityDisplay.alwaysCreateStack）。SplitEngine 用本页做"占位"：
 *   1. 启动本页 → 系统新建栈 S；
 *   2. `am stack move-task <目标任务> S true` 把目标应用的任务搬到 S 顶部；
 *   3. 本页被压到后台（onPause）后立刻 finish()：本页的 task 被移除，而 S 里还有目标应用的
 *      任务，所以 S 保留给目标应用（窗口模式不变）；
 *   4. 若 5 秒内没被切到后台（搬栈失败），也自动 finish() 自清理，不留残留任务/栈。
 */
class StackSeedActivity : Activity() {

    companion object {
        /** 当前活着的占位页（同进程，SplitEngine / SplitService 直接调用） */
        @Volatile
        private var active: StackSeedActivity? = null

        /** 占位页是否还活着（分屏轮询据此忽略"占位页短暂成为前台"的瞬间，避免误恢复原生栏） */
        fun isActive(): Boolean = active != null

        /** 立即关闭当前占位页（最大化失败/搬栈完成时由 SplitEngine 调用） */
        fun finishActive() {
            val a = active ?: return
            try {
                a.runOnUiThread {
                    try {
                        if (!a.isFinishing) a.finish()
                    } catch (ignored: Exception) {
                    }
                }
            } catch (ignored: Exception) {
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val autoFinish = Runnable {
        AppLog.i("[seed] auto-finish timeout task=$taskId")
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        active = this
        try {
            val lp = window.attributes
            lp.alpha = 0f
            window.attributes = lp
        } catch (ignored: Exception) {
        }
        AppLog.i("[seed] onCreate task=$taskId")
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(autoFinish)
        handler.postDelayed(autoFinish, 5000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(autoFinish)
        AppLog.i("[seed] onPause → finish task=$taskId")
        finish()
    }

    override fun onDestroy() {
        if (active === this) active = null
        handler.removeCallbacks(autoFinish)
        super.onDestroy()
    }
}
