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

/** What went wrong and where. The words only come along where they can't hold an address or a name. */
fun Throwable.brief(): String {
    val words = message?.takeIf { this is ReflectiveOperationException || this is LinkageError || this is SecurityException }?.take(160)
    val at = stackTrace.firstOrNull { it.className.startsWith("dev.doorman") }?.let { " at ${it.fileName}:${it.lineNumber}" } ?: ""
    return "${javaClass.simpleName}${words?.let { ": $it" } ?: ""}$at" + (cause?.takeIf { it !== this }?.let { ", as ${it.javaClass.simpleName}" } ?: "")
}

/** The end of an address: enough to tell two devices apart, not enough to know whose it is. */
fun String.tail(): String = takeLast(5)
