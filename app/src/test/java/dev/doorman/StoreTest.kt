package dev.doorman

import dev.doorman.data.*
import dev.doorman.rules.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoreTest {
    @get:Rule val dir = TemporaryFolder()
    private val file get() = File(dir.root, "doorman.json")
    private val saved = Saved(Book(mapOf("a" to Device("a", Standing.Blocked, "Laptop")), allowedOnly = true, present = setOf("a")), Prefs(timer = 30))

    @Test fun `what's saved comes back`() {
        Store(dir.root).save(saved)
        assertEquals(saved, Store(dir.root).load())
    }

    @Test fun `a broken file gives the one before it, and doesn't replace it`() {
        val store = Store(dir.root)
        store.save(saved); store.save(saved.copy(prefs = saved.prefs.copy(timer = 60)))
        file.writeText(file.readText().take(40))
        assertEquals(30, store.load().prefs.timer)
        store.save(saved.copy(prefs = saved.prefs.copy(timer = 90)))
        assertEquals(90, store.load().prefs.timer)
        file.delete()
        assertEquals(30, store.load().prefs.timer)
    }

    @Test fun `a newer version's file still loads`() {
        file.writeText("""{"book":{"allowedOnly":true,"later":1,"devices":{"a":{"mac":"a","standing":"Later"}}},"new":{}}""")
        val s = Store(dir.root).load()
        assertTrue(s.book.allowedOnly); assertEquals(Standing.New, s.book.devices["a"]!!.standing)
    }

    @Test fun `nothing yet`() = assertEquals(Book(), Store(dir.root).load().book)

    @Test fun `makers`() {
        val makers = Makers { File("src/main/assets/makers.bin").inputStream() }
        assertEquals("Apple", makers.of("3c:06:30:12:34:56"))
        assertNull("made up by the phone", makers.of("3e:06:30:12:34:56"))
        assertNull(makers.of("fc:ff:ff:00:00:01"))
        assertTrue(isPrivateAddress("da:12:00:00:00:00")); assertFalse(isPrivateAddress("3c:06:30:00:00:00"))
        assertNull(Makers { error("gone") }.of("3c:06:30:12:34:56"))
    }
}
