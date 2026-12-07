package com.smdaf.app.domain

/**
 * B 站标准 BV1 <-> AV (aid) 双向无损编解码器：
 * - 兼容早期短位 `aid` 与 2024+ 51-bit 大整数 `aid`（如 15 位 `117733945515991`）；
 * - 用于原生移动端 gRPC / REST 接口（常以 `param = aid` 标识稿件）与全站 `bvid` 路由无缝互转。
 */
object BilibiliIdCodec {
    private const val XOR_CODE = 23442827791579L
    private const val MASK_CODE = 2251799813685247L
    private const val MAX_AID = 1L shl 51
    private const val BASE = 58L
    private const val ALPHABET = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"
    private val INDEX = IntArray(128) { -1 }.apply {
        ALPHABET.forEachIndexed { idx, ch -> this[ch.code] = idx }
    }

    fun bvidToAid(bvid: String): Long {
        val clean = bvid.trim()
        if (clean.length != 12 || !clean.startsWith("BV1")) return 0L
        val chars = clean.toCharArray()
        swap(chars, 3, 9)
        swap(chars, 4, 7)

        var acc = 0L
        for (i in 3 until 12) {
            val ch = chars[i].code
            val digit = if (ch in INDEX.indices) INDEX[ch] else -1
            if (digit < 0) return 0L
            acc = acc * BASE + digit
        }
        return (acc and MASK_CODE) xor XOR_CODE
    }

    fun aidToBvid(aid: Long): String {
        if (aid <= 0L || aid >= MAX_AID) return ""
        val chars = charArrayOf('B', 'V', '1', '0', '0', '0', '0', '0', '0', '0', '0', '0')
        var tmp = (MAX_AID or aid) xor XOR_CODE
        for (i in 11 downTo 3) {
            chars[i] = ALPHABET[(tmp % BASE).toInt()]
            tmp /= BASE
        }
        swap(chars, 3, 9)
        swap(chars, 4, 7)
        return String(chars)
    }

    private fun swap(chars: CharArray, i: Int, j: Int) {
        val t = chars[i]
        chars[i] = chars[j]
        chars[j] = t
    }
}
