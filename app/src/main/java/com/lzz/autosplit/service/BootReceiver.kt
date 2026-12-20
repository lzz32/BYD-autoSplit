package com.lzz.autosplit.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lzz.autosplit.SplitApp

/** 可选：开机自动分屏 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val cfg = try {
            SplitApp.get().config
        } catch (e: Exception) {
            return
        }
        // 上次分屏期间改写了 global policy_control（系统栏隐藏），重启后先复位，避免系统栏一直隐藏
        if (cfg.sysBarsOverridden) {
            try {
                SplitService.start(context, SplitService.ACTION_CLEANUP_BARS)
            } catch (ignored: Exception) {
            }
        }
        if (cfg.autoStartOnBoot) {
            try {
                SplitService.start(context, SplitService.ACTION_APPLY)
            } catch (ignored: Exception) {
            }
        }
    }
}
