package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class BotTerminalModifierTest {

    @Test
    fun appliesStickyCtrlToPrintableCharacters() {
        assertEquals("\u0003", applyTerminalModifiers("c", ctrlArmed = true, altArmed = false))
        assertEquals("\u0003", applyTerminalModifiers("C", ctrlArmed = true, altArmed = false))
        assertEquals("\u0004", applyTerminalModifiers("d", ctrlArmed = true, altArmed = false))
        assertEquals("\u0000", applyTerminalModifiers(" ", ctrlArmed = true, altArmed = false))
        assertEquals("\u007f", applyTerminalModifiers("?", ctrlArmed = true, altArmed = false))
        assertEquals("\u001b", applyTerminalModifiers("[", ctrlArmed = true, altArmed = false))
    }

    @Test
    fun prefixesAltAndLeavesEscapeSequencesIntact() {
        assertEquals("\u001bx", applyTerminalModifiers("x", ctrlArmed = false, altArmed = true))
        assertEquals("\u001b[A", applyTerminalModifiers("\u001b[A", ctrlArmed = false, altArmed = false))
        assertEquals("\u001b\u001b[A", applyTerminalModifiers("\u001b[A", ctrlArmed = true, altArmed = true))
        assertEquals("ls -la", applyTerminalModifiers("ls -la", ctrlArmed = true, altArmed = false))
    }
}
