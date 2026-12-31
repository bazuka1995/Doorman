package dev.doorman.data

import dev.doorman.rules.Book
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.SecureRandom

@Serializable
data class Prefs(
    /** Stay on watch while the hotspot is off, to notice it being switched on elsewhere. */
    val alwaysOnWatch: Boolean = false,
    /** Minutes after which a session ends; null for no timer. Kept for the next session too. */
    val timer: Int? = null,
    val commands: Boolean = false,
    val token: String = newToken(),
    /** Whether Android's own lists were read into the book once, so that nothing set by another app is lost. */
    val imported: Boolean = false,
    /** The colours Android makes of the wallpaper, or else Doorman's own green. */
    val phoneColours: Boolean = true,
    /** The bar with the tabs is frosted glass too, with this much of its own colour, in percent. */
    val glassBar: Boolean = false,
    val barOpacity: Int = 40,
)

@Serializable
data class Saved(val book: Book = Book(), val prefs: Prefs = Prefs())

fun newToken(): String {
    val letters = "abcdefghjkmnpqrstuvwxyz23456789"
    val random = SecureRandom()
    return String(CharArray(12) { letters[random.nextInt(letters.length)] })
}

/** One file. It's written next to the old one and then swapped, so that being cut off never costs both. */
class Store(private val dir: File) {
    private val file get() = File(dir, "doorman.json")
    private val old get() = File(dir, "doorman.old.json")
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun load(): Saved = read(file) ?: read(old) ?: Saved()

    private fun read(from: File): Saved? = runCatching { json.decodeFromString<Saved>(from.readText()) }.getOrNull()

    fun save(saved: Saved) {
        val new = File(dir, "doorman.new.json")
        new.outputStream().use { it.write(json.encodeToString(saved).toByteArray()); it.fd.sync() }
        if (read(file) != null) file.renameTo(old)
        if (!new.renameTo(file)) throw IOException("not renamed")
    }
}
