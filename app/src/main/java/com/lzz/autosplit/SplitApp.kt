package com.lzz.autosplit

import android.app.Application
import com.lzz.autosplit.adb.AdbClient
import com.lzz.autosplit.adb.AdbKey
import com.lzz.autosplit.core.Config
import com.lzz.autosplit.core.ConfigStore

class SplitApp : Application() {

    lateinit var store: ConfigStore
        private set

    var config: Config = Config()
        private set

    private var client: AdbClient? = null

    /** 全局唯一的 ADB 客户端（同一时间只允许一条连接，内部自己重连） */
    val adb: AdbClient
        get() {
            val old = client
            if (old != null) return old
            val created = AdbClient(config.host, config.port, AdbKey.load(this))
            client = created
            return created
        }

    override fun onCreate() {
        super.onCreate()
        INSTANCE = this
        store = ConfigStore(this)
        config = store.load()
        // 提前生成 RSA 密钥，避免首次连接时因生成密钥卡顿
        AdbKey.load(this)
    }

    fun reload() {
        config = store.load()
    }

    fun save() {
        store.save(config)
    }

    companion object {
        @Volatile
        private var INSTANCE: SplitApp? = null

        fun get(): SplitApp = INSTANCE ?: throw IllegalStateException("SplitApp not created")
    }
}
