package dev.doorman

import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** The last things that happened, for the report. Never a name, a password or a whole address. */
object Log {
    private val lines = ArrayDeque<String>()

    @Synchronized fun add(line: String) {
        runCatching { android.util.Log.i("Doorman", line) }
        lines += "${LocalTime.now().truncatedTo(ChronoUnit.MILLIS)}  $line"
        while (lines.size > 300) lines.removeFirst()
    }

    @Synchronized fun all(): List<String> = lines.toList()
}

/** The end of an address: enough to tell two devices apart, not enough to know whose it is. */
fun String.tail(): String = takeLast(5)
