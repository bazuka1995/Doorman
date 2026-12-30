package dev.doorman.data

import java.io.InputStream
import java.util.zip.GZIPInputStream

/** Phones and most laptops make up an address for each network. The second digit gives it away, and no maker goes with it. */
fun isPrivateAddress(mac: String): Boolean = (mac.take(2).toIntOrNull(16) ?: 0) and 2 != 0

/** Who made a device, by the first half of its address. The list is read once, when it's first needed. */
class Makers(private val open: () -> InputStream) {
    private val lines: List<String> by lazy {
        runCatching { GZIPInputStream(open()).bufferedReader().readLines() }.getOrDefault(emptyList())
    }

    fun of(mac: String): String? {
        if (isPrivateAddress(mac)) return null
        val key = mac.replace(":", "").take(6)
        val at = lines.binarySearchBy(key) { it.take(6) }
        return if (at >= 0) lines[at].drop(7) else null
    }
}
