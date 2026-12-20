package com.lzz.autosplit.adb

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** shell 命令执行结果 */
class ShellResult(val output: String, val ok: Boolean, val error: String? = null)

/** 连接失败的归类：端口不通 vs 授权被拒（供 UI 给出不同提示） */
enum class AdbConnectFailure {
    /** 端口连不上 / 没回应 / 握手响应不合法 */
    UNREACHABLE,
    /** adbd 要求了授权，但公钥被拒或用户没在 60s 内点允许 */
    AUTH_REJECTED
}

/**
 * 极简 ADB 客户端：连 127.0.0.1:5555 → RSA 公钥授权 → 跑一条 shell 命令 → 拿回输出。
 *
 * 握手细节对齐 BYDMate(StartReminder) 实测可用的 `AdbProtocolClient`：
 *
 *   1) 发 A_CNXN(version=0x01000001, maxdata=262144, payload="host::\0")；
 *   2) 首包 A_STLS → 这是 Android 11+ 无线调试型 adbd 的 TLS 入口，本 App 面向
 *      Android 10 经典 adbd，直接明确报错而不是傻等超时；
 *      首包 A_CNXN → 免鉴权直连；首包 A_AUTH(TOKEN) → 进入 authenticate()；
 *   3) authenticate(token)：
 *        a. 发 A_AUTH(SIGNATURE) = NONEwithRSA(ADB_AUTH_PADDING ‖ token)
 *        b. 回 CNXN → 这把 key 车机已认识，连接成功
 *        c. 回 AUTH(TOKEN) → 车机不认识：发 A_AUTH(RSAPUBLICKEY)
 *           = base64(524B) + " autosplit@dilink\0"
 *        d. 把 socket 读超时放宽到 60s，在【同一条连接】上等用户点「允许 USB 调试」
 *           并勾选「一律允许使用这台计算机进行调试」；收到 CNXN 即成功
 *   4) 【不再自动重连】：以前超时就重连 3 次，每次重连 adbd 都会再弹一次窗，
 *      用户看到的就是"多次弹窗、多次允许还是失败"。现在一次连接只有一次弹窗，
 *      失败把原因归类给 UI，重试由用户点「连接 ADB」触发。
 *
 * 为什么需要它：Android 10 没有 ActivityOptions.setLaunchBounds，
 * IActivityTaskManager.resizeTask 又要 signature 级权限，只能借 shell 身份跑
 * `am start --windowingMode 5` / `am task resize`。
 */
class AdbClient(
    private val host: String,
    private val port: Int,
    private val key: AdbKey
) {

    private var socket: Socket? = null
    private var ins: InputStream? = null
    private var outs: OutputStream? = null
    private var nextLocalId = 1

    @Volatile
    var lastError: String? = null
        private set

    /** 最近一次 connect() 失败的归类；成功后清空 */
    @Volatile
    var lastFailure: AdbConnectFailure? = null
        private set

    /** 当前连接阶段（供 UI 实时显示，便于定位卡在哪一步） */
    @Volatile
    var phase: String = "未开始"
        private set

    val isConnected: Boolean
        get() = socket?.let { it.isConnected && !it.isClosed } == true

    /**
     * 先只做一次 TCP 探测，用来区分「端口没开」和「握手失败」。
     * 返回可读结论字符串。
     */
    fun probePort(timeoutMs: Int = 2000): String {
        return try {
            val s = Socket()
            s.connect(InetSocketAddress(host, port), timeoutMs)
            s.close()
            "端口 $host:$port 可连接（TCP OK）"
        } catch (e: java.net.SocketTimeoutException) {
            "端口 $host:$port 连接超时（可能被 DROP 或未监听）"
        } catch (e: java.net.ConnectException) {
            "端口 $host:$port 拒绝连接（adbd 未监听该端口）"
        } catch (e: Exception) {
            "端口 $host:$port 探测异常：${e.message}"
        }
    }

    /**
     * 单次握手（不在内部自动重连，避免反复触发「允许 USB 调试」弹窗）。
     *
     * @param connectTimeoutMs TCP 连接超时
     * @param promptTimeoutMs  发送公钥后等待用户点「允许」的超时（BYDMate 用 60s）
     */
    @Synchronized
    fun connect(connectTimeoutMs: Int = 3000, promptTimeoutMs: Int = USER_PROMPT_TIMEOUT_MS): Boolean {
        if (isConnected) {
            phase = "已连接（复用现有连接）"
            return true
        }
        close()
        lastError = null
        lastFailure = null
        var authStarted = false
        try {
            phase = "TCP 连接 $host:$port …"
            val s = Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            s.soTimeout = SOCKET_TIMEOUT_MS
            socket = s
            ins = s.getInputStream()
            outs = s.getOutputStream()

            phase = "已连上端口，发送 CNXN，等待 adbd 回应…"
            send(A_CNXN, A_VERSION, MAXDATA, HOST_BANNER)

            var first = readMessage()
            if (first.cmd == A_STLS) {
                // Android 11+ 无线调试的 TLS 分支；经典 5555 端口的 Android 10 adbd 不会走这里
                authStarted = true
                phase = "adbd 要求 STLS/TLS 升级（无线调试型 adbd，本客户端只支持经典 5555 端口）"
                lastFailure = AdbConnectFailure.AUTH_REJECTED
                lastError = phase
                close()
                return false
            }

            val ok = when (first.cmd) {
                A_CNXN -> {
                    phase = "已连接（无需鉴权）"
                    true
                }
                A_AUTH -> {
                    if (first.arg0 == AUTH_TOKEN) {
                        authStarted = true
                        authenticate(first.data, promptTimeoutMs)
                    } else {
                        phase = "意外的 AUTH 类型 arg0=${first.arg0}"
                        false
                    }
                }
                else -> {
                    phase = "意外的握手响应 cmd=0x${Integer.toHexString(first.cmd)}"
                    false
                }
            }

            if (ok) {
                lastError = null
                lastFailure = null
                return true
            }
            if (lastFailure == null) lastFailure = if (authStarted) AdbConnectFailure.AUTH_REJECTED else AdbConnectFailure.UNREACHABLE
            if (lastError == null) lastError = phase
            close()
            return false
        } catch (e: Exception) {
            lastFailure = if (authStarted) AdbConnectFailure.AUTH_REJECTED else AdbConnectFailure.UNREACHABLE
            lastError = "${e.message ?: e.javaClass.simpleName}（阶段：$phase）"
            close()
            return false
        }
    }

    /**
     * 处理 AUTH 挑战（与 BYDMate AdbProtocolClient.authenticate 同流程）：
     *  1. 发签名 AUTH(SIGNATURE)；
     *  2. 回 CNXN → key 已被信任；
     *  3. 回 AUTH(TOKEN) → 发 524 字节公钥串 AUTH(RSAPUBLICKEY)，在**同一 socket** 上
     *     最多等 60s 用户点「允许」（收到 CNXN = 成功）。
     */
    private fun authenticate(token: ByteArray, promptTimeoutMs: Int): Boolean {
        phase = "adbd 要求授权：用私钥签名（第 1 步）…"
        send(A_AUTH, AUTH_SIGNATURE, 0, key.sign(token))

        var resp = readMessage()
        if (resp.cmd == A_CNXN) {
            phase = "已连接（车机已信任本密钥，签名直接通过）"
            return true
        }
        if (resp.cmd != A_AUTH || resp.arg0 != AUTH_TOKEN) {
            phase = "签名后收到意外响应 cmd=0x${Integer.toHexString(resp.cmd)} arg0=${resp.arg0}"
            lastFailure = AdbConnectFailure.AUTH_REJECTED
            lastError = phase
            return false
        }

        phase = "已发送公钥 → 请在车机上点「允许 USB 调试」，并勾选「一律允许使用这台计算机进行调试」"
        send(A_AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyPayload())

        val s = socket ?: throw EOFException("socket closed")
        try {
            s.soTimeout = promptTimeoutMs
            resp = readMessage()
        } finally {
            try {
                s.soTimeout = SOCKET_TIMEOUT_MS
            } catch (ignored: Exception) {
            }
        }
        if (resp.cmd == A_CNXN) {
            phase = "已连接（用户已点允许，公钥已写入车机 adb_keys）"
            return true
        }
        phase = "车机未接受公钥（最后响应 cmd=0x${Integer.toHexString(resp.cmd)}）；" +
            "请确认弹窗点了「允许」并勾选了「一律允许使用这台计算机进行调试」"
        lastFailure = AdbConnectFailure.AUTH_REJECTED
        lastError = phase
        return false
    }

    @Volatile
    private var cmdActivitySupported: Boolean? = null

    /**
     * 执行 ActivityManagerShellCommand（即 `am` 的子命令，如 `stack list` / `stack move-task` /
     * `stack resize` / `start --windowingMode 5 -n ...` / `task resize` / `force-stop`）。
     *
     * 优先用系统原生命令 `cmd activity ...`：`cmd` 直接 binder 到 system_server 执行
     * ActivityManagerShellCommand，而 `am` 每次都要启动一个 app_process/ART（车机上单次数百毫秒），
     * 桌面点图标最大化会连续执行多条命令，换用 `cmd activity` 可明显缩短切换时间。
     * 首次若发现 `cmd` 不可用，自动回退为 `am ...`。
     */
    @Synchronized
    fun amCmd(args: String, timeoutMs: Int = 15000): ShellResult {
        if (cmdActivitySupported != false) {
            val r = shell("cmd activity $args", timeoutMs)
            val out = r.output
            val cmdMissing = out.contains("/system/bin/sh: cmd") || out.contains("cmd: not found") ||
                out.contains("Can't find service") || out.contains("Unknown service")
            if (cmdMissing) {
                cmdActivitySupported = false
            } else {
                if (cmdActivitySupported == null) cmdActivitySupported = true
                return r
            }
        }
        return shell("am $args", timeoutMs)
    }

    /** 执行一条 shell 命令（等价于 `adb shell <cmd>`），stdout/stderr 合并 */
    @Synchronized
    fun shell(cmd: String, timeoutMs: Int = 25000): ShellResult {
        val s = socket
        if (s == null || s.isClosed) {
            lastError = "ADB 未连接"
            return ShellResult("", false, lastError)
        }
        try {
            s.soTimeout = timeoutMs
            val localId = nextLocalId++
            send(A_OPEN, localId, 0, ("shell:" + cmd + "\u0000").toByteArray(Charsets.UTF_8))

            // 等 adbd 回 OKAY（remoteId = arg0，localId = arg1）；期间容忍陈旧包
            var remoteId = 0
            var gotOkay = false
            for (i in 0 until 64) {
                val m = readMessage()
                if (m.cmd == A_OKAY && m.arg1 == localId) {
                    remoteId = m.arg0
                    gotOkay = true
                    break
                }
                if (m.cmd == A_CLSE && m.arg1 == localId) {
                    lastError = "adbd 拒绝打开 shell 流"
                    s.soTimeout = SOCKET_TIMEOUT_MS
                    return ShellResult("", false, lastError)
                }
                handleStalePacket(m, localId)
            }
            if (!gotOkay) {
                lastError = "打开 shell 流超时（未收到 OKAY）"
                s.soTimeout = SOCKET_TIMEOUT_MS
                return ShellResult("", false, lastError)
            }

            // 累积 WRTE 载荷并逐个回 OKAY；收到 CLSE 后回 CLSE 结束
            val buf = ByteArrayOutputStream()
            while (true) {
                val m = readMessage()
                when {
                    m.cmd == A_WRTE && m.arg0 == remoteId && m.arg1 == localId -> {
                        buf.write(m.data)
                        send(A_OKAY, localId, remoteId, EMPTY)
                    }
                    m.cmd == A_CLSE && m.arg0 == remoteId -> {
                        send(A_CLSE, localId, remoteId, EMPTY)
                        break
                    }
                    else -> handleStalePacket(m, localId)
                }
            }
            s.soTimeout = SOCKET_TIMEOUT_MS
            return ShellResult(buf.toString("UTF-8"), true, null)
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            try {
                s.soTimeout = SOCKET_TIMEOUT_MS
            } catch (ignored: Exception) {
            }
            return ShellResult("", false, lastError)
        }
    }

    @Synchronized
    fun close() {
        try {
            socket?.close()
        } catch (ignored: Exception) {
        }
        socket = null
        ins = null
        outs = null
    }

    // ---------------- 协议内部 ----------------

    private class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    /** 对不匹配当前流的 CLSE/WRTE 礼貌应答，防止 adbd 卡住 */
    private fun handleStalePacket(m: Msg, currentLocalId: Int) {
        when (m.cmd) {
            A_CLSE -> {
                try {
                    send(A_CLSE, m.arg1, m.arg0, EMPTY)
                } catch (ignored: Exception) {
                }
            }
            A_WRTE -> {
                try {
                    send(A_OKAY, m.arg1, m.arg0, EMPTY)
                } catch (ignored: Exception) {
                }
            }
            else -> Log.d(TAG, "skip stale packet 0x${Integer.toHexString(m.cmd)} (local=$currentLocalId)")
        }
    }

    private fun send(cmd: Int, arg0: Int, arg1: Int, data: ByteArray) {
        val o = outs ?: throw IllegalStateException("socket closed")
        val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        h.putInt(cmd)
        h.putInt(arg0)
        h.putInt(arg1)
        h.putInt(data.size)
        h.putInt(checksum(data))
        h.putInt(cmd.inv())
        o.write(h.array())
        if (data.isNotEmpty()) o.write(data)
        o.flush()
    }

    private fun readMessage(): Msg {
        val h = ByteArray(24)
        readFully(h)
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val a0 = bb.int
        val a1 = bb.int
        val len = bb.int
        bb.int // checksum（忽略）
        bb.int // magic（忽略）
        val data = if (len > 0) ByteArray(len).also { readFully(it) } else EMPTY
        return Msg(cmd, a0, a1, data)
    }

    private fun readFully(b: ByteArray) {
        val i = ins ?: throw IllegalStateException("socket closed")
        var off = 0
        while (off < b.size) {
            val n = i.read(b, off, b.size - off)
            if (n <= 0) throw EOFException("adb connection closed")
            off += n
        }
    }

    private fun checksum(d: ByteArray): Int {
        var s = 0
        for (b in d) s += (b.toInt() and 0xFF)
        return s
    }

    companion object {
        private const val TAG = "AdbClient"
        private val EMPTY = ByteArray(0)

        const val A_SYNC = 0x434e5953.toInt()  // 'SYNC'
        const val A_CNXN = 0x4e584e43.toInt()  // 'CNXN'
        const val A_OPEN = 0x4e45504f.toInt()  // 'OPEN'
        const val A_OKAY = 0x59414b4f.toInt()  // 'OKAY'
        const val A_CLSE = 0x45534c43.toInt()  // 'CLSE'
        const val A_WRTE = 0x45545257.toInt()  // 'WRTE'
        const val A_AUTH = 0x48545541.toInt()  // 'AUTH'
        const val A_STLS = 0x534C5453.toInt()  // 'STLS'（Android 11+ 无线调试 TLS 入口）

        /** 与 BYDMate 一致：0x01000001（skip-checksum 版本），adbd 认这个 */
        const val A_VERSION = 0x01000001
        const val MAXDATA = 256 * 1024

        /** CNXN 的 payload 只有 banner 本身（不带 version/maxdata，那是 arg0/arg1 的事） */
        private val HOST_BANNER = "host::\u0000".toByteArray(Charsets.UTF_8)

        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        /** 普通 socket 操作超时 */
        const val SOCKET_TIMEOUT_MS = 5_000

        /** 发完公钥后等用户点「允许 USB 调试」的超时（BYDMate 用 60s） */
        const val USER_PROMPT_TIMEOUT_MS = 60_000
    }
}
