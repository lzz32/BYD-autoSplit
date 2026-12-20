package com.lzz.autosplit.adb

import android.content.Context
import android.util.Base64
import android.util.Log
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Arrays

/**
 * ADB 认证用的 RSA 密钥（首次人工授权 + 之后免弹窗就靠它）。
 *
 * 做法对齐 BYDMate(StartReminder) 的 `AdbKeyStore` / `AdbProtocolClient`：
 *
 *  1. 密钥对持久化在 `filesDir/adb_keys/` 下：
 *       - `adb_key.priv`  PKCS#8 原始 DER
 *       - `adb_key.pub`   X.509 SubjectPublicKeyInfo 原始 DER
 *     生成一次、永远复用（所以授权一次之后车机记住的就是这把钥匙）。
 *  2. 签名：ADB 的 adbd 校验的是 `RSA(PKCS1v15, SHA-1(token))`，但要求 host 自己
 *     把 15 字节 SHA-1 DigestInfo 前缀拼在 token 前面，所以我们用 `NONEwithRSA`
 *     对 `ADB_AUTH_PADDING ‖ token` 签名（而不是 Java 的 `SHA1withRSA(token)`，
 *     两者数学上等价，但显式拼接与实测可用的 BYDMate 完全一致）。
 *  3. 公钥串：`Base64(524 字节 mincrypt 公钥) + " autosplit@dilink\0"`。
 *     `adb_keys` 里每行的格式就是 `base64 user@host`，用户名段不能省。
 *
 * 密钥不用 Android Keystore：ADB 需要原始 modulus/exponent 来拼 524 字节结构，
 * Keystore 里的 key 拿不到这些原始值。
 */
class AdbKey(val keyPair: KeyPair) {

    /** 对 adbd 下发的 token 签名：NONEwithRSA( ADB_AUTH_PADDING ‖ token ) */
    fun sign(token: ByteArray): ByteArray {
        val padded = Arrays.copyOf(ADB_AUTH_PADDING, ADB_AUTH_PADDING.size + token.size)
        System.arraycopy(token, 0, padded, ADB_AUTH_PADDING.size, token.size)
        val sig = Signature.getInstance("NONEwithRSA")
        sig.initSign(keyPair.private)
        sig.update(padded)
        return sig.sign()
    }

    /**
     * A_AUTH(type=3) 的载荷：
     *   Base64(524 字节 mincrypt RSAPublicKey) + " autosplit@dilink" + '\0'
     */
    fun publicKeyPayload(): ByteArray {
        val b64 = Base64.encodeToString(encodePublicKey(keyPair.public as RSAPublicKey), Base64.NO_WRAP)
        return (b64 + ADB_PUBKEY_USERNAME).toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val TAG = "AdbKey"

        private const val KEY_DIR = "adb_keys"
        private const val PRIV_FILE = "adb_key.priv"
        private const val PUB_FILE = "adb_key.pub"

        /** adb_keys 每行 = base64 + 空格 + user@host，末尾 NUL */
        const val ADB_PUBKEY_USERNAME = " autosplit@dilink\u0000"

        /** SHA-1 的 15 字节 ASN.1 DigestInfo 前缀（ADB AUTH 前置填充） */
        val ADB_AUTH_PADDING: ByteArray = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )

        @Volatile
        private var cached: AdbKey? = null

        fun load(ctx: Context): AdbKey {
            cached?.let { return it }
            synchronized(AdbKey::class.java) {
                cached?.let { return it }
                val dir = File(ctx.filesDir, KEY_DIR)
                val k = AdbKey(loadOrGenerate(dir))
                cached = k
                return k
            }
        }

        /** 与 BYDMate 的 AdbKeyStore.loadOrGenerate 同逻辑：读不到/解析失败就重新生成并覆盖 */
        private fun loadOrGenerate(dir: File): KeyPair {
            val privFile = File(dir, PRIV_FILE)
            val pubFile = File(dir, PUB_FILE)
            if (privFile.exists() && pubFile.exists()) {
                try {
                    val f = KeyFactory.getInstance("RSA")
                    val priv = f.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                    val pub = f.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                    return KeyPair(pub, priv)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load saved keypair, regenerating: ${e.message}")
                }
            }
            val gen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
            val pair = gen.generateKeyPair()
            // 落盘失败也不让 App 启动崩溃：本次进程内仍用内存里的这把 key；
            // 只是下次启动会换新 key、需要重新授权一次。
            try {
                dir.mkdirs()
                privFile.writeBytes(pair.private.encoded)
                pubFile.writeBytes(pair.public.encoded)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to persist keypair: ${e.message}")
            }
            return pair
        }

        /**
         * Android / mincrypt 的 RSAPublicKey 二进制格式（524 字节，全小端）：
         *   uint32 modulus_size_in_words (64)
         *   uint32 n0inv = -n^-1 mod 2^32
         *   uint8[256] modulus
         *   uint8[256] rr = 2^4096 mod n
         *   uint32 exponent
         */
        private fun encodePublicKey(k: RSAPublicKey): ByteArray {
            val n = k.modulus
            val words = (n.bitLength() + 31) / 32
            val byteLen = words * 4

            val mod2_32 = BigInteger.ONE.shiftLeft(32)
            val n0 = n.mod(mod2_32)
            val n0inv = BigInteger.ZERO.subtract(n0.modInverse(mod2_32)).mod(mod2_32)

            val r = BigInteger.ONE.shiftLeft(byteLen * 8)
            val rr = r.multiply(r).mod(n)

            val out = ByteBuffer.allocate(4 + 4 + byteLen + byteLen + 4).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(words)
            out.putInt(n0inv.toInt())
            out.put(le(n, byteLen))
            out.put(le(rr, byteLen))
            out.putInt(k.publicExponent.toInt())
            return out.array()
        }

        /** 把 BigInteger 写成固定长度的 little-endian 字节数组 */
        private fun le(v: BigInteger, len: Int): ByteArray {
            val be = v.toByteArray()
            val out = ByteArray(len)
            for (i in 0 until len) {
                val idx = be.size - 1 - i
                out[i] = if (idx >= 0) be[idx] else 0
            }
            return out
        }
    }
}
