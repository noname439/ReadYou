package me.ash.reader.infrastructure.feedgen

import java.security.MessageDigest
import kotlin.random.Random

/**
 * Signs requests to Zhihu's web API the way zhihu.com's own scripts do (x-zse-93 / x-zse-96,
 * version 2.0 of the header with the "v3" cipher).
 *
 * Ported from RSSHub's lib/routes/zhihu/execlib/x-zse-96-v3.ts (MIT), which credits
 * https://blog.csdn.net/zjq592767809/article/details/126512798 and
 * https://blog.csdn.net/zhoumi_/article/details/126659351.
 */
object ZhihuSigner {

    const val ZSE_93 = "101_3_3.0"
    const val API_VERSION = "3.0.91"

    /**
     * Headers for a GET of [apiPathWithQuery] (such as "/api/v4/members/x/answers?limit=20", as it
     * goes on the wire), signed with the value of the d_c0 cookie.
     */
    fun signedHeaders(apiPathWithQuery: String, dc0: String, random: Random = Random): Map<String, String> =
        mapOf(
            "x-api-version" to API_VERSION,
            "x-zse-93" to ZSE_93,
            "x-zse-96" to "2.0_" + encrypt(md5Hex("$ZSE_93+$apiPathWithQuery+$dc0"), random),
            "x-app-za" to "OS=Web",
        )

    fun md5Hex(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun encrypt(md5: String, random: Random = Random): String {
        val processed = preProcess(md5, random)
        val sb = StringBuilder()
        var current = 0
        for (i in processed.indices) {
            val pop = processed[processed.size - i - 1]
            val c = (58 ushr (8 * (i % 4))) and 255
            current = current or ((pop xor c) shl (8 * (i % 3)))
            if (i % 3 != 2) continue
            sb.append(encode(current))
            current = 0
        }
        return sb.toString()
    }

    private const val SALT = "6fpLRqJO8M/c3jnYxFkUVC4ZIG12SiH=5v0mXDazWBTsuw7QetbKdoPyAl+hN9rgE"

    private fun encode(param: Int): String {
        val sb = StringBuilder(4)
        for (x in intArrayOf(0, 6, 12, 18)) sb.append(SALT[(param ushr x) and 63])
        return sb.toString()
    }

    private val FIX = intArrayOf(48, 53, 57, 48, 53, 51, 102, 55, 100, 49, 53, 101, 48, 49, 100, 55)

    private fun preProcess(md5: String, random: Random): IntArray {
        val arr = ArrayList<Int>(48)
        arr.add(random.nextInt(127))
        arr.add(0)
        md5.forEach { arr.add(it.code) }
        repeat(15) { arr.add(14) }

        val front = IntArray(16) { arr[it] xor FIX[it] xor 42 }
        val r = blockR(front)
        val back = IntArray(32) { arr[16 + it] }
        val x = blockX(back, r)
        return r + x
    }

    private fun putInt(e: Int, t: IntArray, n: Int) {
        t[n] = 255 and (e ushr 24)
        t[n + 1] = 255 and (e ushr 16)
        t[n + 2] = 255 and (e ushr 8)
        t[n + 3] = 255 and e
    }

    private fun getInt(e: IntArray, t: Int): Int =
        ((255 and e[t]) shl 24) or ((255 and e[t + 1]) shl 16) or
            ((255 and e[t + 2]) shl 8) or (255 and e[t + 3])

    private fun rotl(e: Int, t: Int): Int = (e shl t) or (e ushr (32 - t))

    private fun g(e: Int): Int {
        val t = IntArray(4)
        putInt(e, t, 0)
        val n = IntArray(4) { ZB[255 and t[it]] }
        val r = getInt(n, 0)
        return r xor rotl(r, 2) xor rotl(r, 10) xor rotl(r, 18) xor rotl(r, 24)
    }

    private fun blockR(e: IntArray): IntArray {
        val n = IntArray(36)
        n[0] = getInt(e, 0)
        n[1] = getInt(e, 4)
        n[2] = getInt(e, 8)
        n[3] = getInt(e, 12)
        for (r in 0 until 32) {
            n[r + 4] = n[r] xor g(n[r + 1] xor n[r + 2] xor n[r + 3] xor ZK[r])
        }
        val t = IntArray(16)
        putInt(n[35], t, 0)
        putInt(n[34], t, 4)
        putInt(n[33], t, 8)
        putInt(n[32], t, 12)
        return t
    }

    private fun blockX(e: IntArray, key: IntArray): IntArray {
        var t = key
        val out = ArrayList<Int>()
        var i = 0
        var remaining = e.size
        while (remaining > 0) {
            val a = IntArray(16) { c -> e[16 * i + c] xor t[c] }
            t = blockR(a)
            t.forEach { out.add(it) }
            i++
            remaining -= 16
        }
        return out.toIntArray()
    }

    private val ZK = intArrayOf(
            1170614578, 1024848638, 1413669199, -343334464, -766094290, -1373058082,
            -143119608, -297228157, 1933479194, -971186181, -406453910, 460404854,
            -547427574, -1891326262, -1679095901, 2119585428, -2029270069, 2035090028,
            -1521520070, -5587175, -77751101, -2094365853, -1243052806, 1579901135,
            1321810770, 456816404, -1391643889, -229302305, 330002838, -788960546,
            363569021, -1947871109,
    )

    private val ZB = intArrayOf(
            20, 223, 245, 7, 248, 2, 194, 209, 87, 6, 227, 253, 240, 128, 222, 91,
            237, 9, 125, 157, 230, 93, 252, 205, 90, 79, 144, 199, 159, 197, 186, 167,
            39, 37, 156, 198, 38, 42, 43, 168, 217, 153, 15, 103, 80, 189, 71, 191,
            97, 84, 247, 95, 36, 69, 14, 35, 12, 171, 28, 114, 178, 148, 86, 182,
            32, 83, 158, 109, 22, 255, 94, 238, 151, 85, 77, 124, 254, 18, 4, 26,
            123, 176, 232, 193, 131, 172, 143, 142, 150, 30, 10, 146, 162, 62, 224, 218,
            196, 229, 1, 192, 213, 27, 110, 56, 231, 180, 138, 107, 242, 187, 54, 120,
            19, 44, 117, 228, 215, 203, 53, 239, 251, 127, 81, 11, 133, 96, 204, 132,
            41, 115, 73, 55, 249, 147, 102, 48, 122, 145, 106, 118, 74, 190, 29, 16,
            174, 5, 177, 129, 63, 113, 99, 31, 161, 76, 246, 34, 211, 13, 60, 68,
            207, 160, 65, 111, 82, 165, 67, 169, 225, 57, 112, 244, 155, 51, 236, 200,
            233, 58, 61, 47, 100, 137, 185, 64, 17, 70, 234, 163, 219, 108, 170, 166,
            59, 149, 52, 105, 24, 212, 78, 173, 45, 0, 116, 226, 119, 136, 206, 135,
            175, 195, 25, 92, 121, 208, 126, 139, 3, 75, 141, 21, 130, 98, 241, 40,
            154, 66, 184, 49, 181, 46, 243, 88, 101, 183, 8, 23, 72, 188, 104, 179,
            210, 134, 250, 201, 164, 89, 216, 202, 220, 50, 221, 152, 140, 33, 235, 214,
    )
}
