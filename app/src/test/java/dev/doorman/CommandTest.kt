package dev.doorman

import dev.doorman.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandTest {
    private val on = Prefs(commands = true, token = "abc")

    @Test fun `only with the token, and only when switched on`() {
        assertEquals(Command.On, command(on, "abc", "on", null))
        assertNull(command(on, "abd", "on", null)); assertNull(command(on, null, "on", null)); assertNull(command(on, "", "on", null))
        assertNull(command(on.copy(commands = false), "abc", "on", null))
        assertNull(command(on.copy(token = ""), "", "on", null))
    }

    @Test fun `each command`() {
        fun c(what: String?, minutes: String? = null) = command(on, "abc", what, minutes)
        assertEquals(Command.Off, c("off")); assertEquals(Command.Toggle, c(" Toggle "))
        assertEquals(Command.AllowedOnly(false), c("everyone")); assertEquals(Command.AllowedOnly(true), c("allowed"))
        assertEquals(Command.Timer(30), c("timer", "30")); assertEquals(Command.Timer(null), c("timer")); assertEquals(Command.Timer(null), c("timer", "0"))
        assertNull(c("timer", "soon")); assertNull(c("timer", "-5")); assertNull(c("timer", "9999")); assertNull(c("explode")); assertNull(c(null))
    }
}
