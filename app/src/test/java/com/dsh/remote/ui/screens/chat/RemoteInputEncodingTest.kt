package com.dsh.remote.ui.screens.chat

import android.view.KeyEvent as AndroidKeyEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteInputEncodingTest {

    private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.intOrNull ?: 0
    private fun JsonObject.double(key: String): Double = getValue(key).jsonPrimitive.doubleOrNull ?: 0.0
    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

    @Test
    fun `host pointer events encode normalized coordinates and DSHV kinds`() {
        val move = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.HOST,
            RemotePointerEvent.Move(960f, 540f),
            screenW = 1920,
            screenH = 1080,
        )
        assertTrue(move.coalesce)
        assertEquals("move", move.json.str("kind"))
        assertEquals(0.5, move.json.double("x"), 1e-9)
        assertEquals(0.5, move.json.double("y"), 1e-9)

        val click = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.HOST,
            RemotePointerEvent.Click(RemoteMouseButton.RIGHT, 0f, 1080f, double = true),
            screenW = 1920,
            screenH = 1080,
        )
        assertFalse(click.coalesce)
        assertEquals("click", click.json.str("kind"))
        assertEquals(3, click.json.int("button"))
        assertTrue(click.json.getValue("double").jsonPrimitive.booleanOrNull == true)
        assertEquals(0.0, click.json.double("x"), 1e-9)
        assertEquals(1.0, click.json.double("y"), 1e-9)

        val down = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.HOST,
            RemotePointerEvent.Down(RemoteMouseButton.LEFT, 1f, 1f),
            100, 100,
        )
        assertEquals("down", down.json.str("kind"))

        val up = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.HOST,
            RemotePointerEvent.Up(RemoteMouseButton.LEFT, 1f, 1f),
            100, 100,
        )
        assertEquals("up", up.json.str("kind"))

        val wheel = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.HOST,
            RemotePointerEvent.Wheel(50f, 25f, deltaY = -2),
            100, 100,
        )
        assertEquals("wheel", wheel.json.str("kind"))
        assertEquals(-2, wheel.json.int("deltaY"))
    }

    @Test
    fun `bot pointer events encode pixel coordinates and bot kinds`() {
        val move = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.BOT,
            RemotePointerEvent.Move(100.6f, 50.2f),
            1280, 720,
        )
        assertTrue(move.coalesce)
        assertEquals("move", move.json.str("kind"))
        assertEquals(101, move.json.int("x"))
        assertEquals(50, move.json.int("y"))

        val dbl = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.BOT,
            RemotePointerEvent.Click(RemoteMouseButton.LEFT, 10f, 20f, double = true),
            1280, 720,
        )
        assertEquals("dblclick", dbl.json.str("kind"))
        assertEquals(1, dbl.json.int("button"))

        val down = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.BOT,
            RemotePointerEvent.Down(RemoteMouseButton.LEFT, 10f, 20f),
            1280, 720,
        )
        assertEquals("mousedown", down.json.str("kind"))

        val up = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.BOT,
            RemotePointerEvent.Up(RemoteMouseButton.LEFT, 10f, 20f),
            1280, 720,
        )
        assertEquals("mouseup", up.json.str("kind"))

        val scroll = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.BOT,
            RemotePointerEvent.Wheel(10f, 20f, deltaY = 2),
            1280, 720,
        )
        assertEquals("scroll", scroll.json.str("kind"))
        assertEquals(2, scroll.json.int("clicks"))
    }

    @Test
    fun `coordinates are clamped into the remote screen bounds`() {
        val host = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.HOST,
            RemotePointerEvent.Move(-100f, 9999f),
            1920, 1080,
        )
        assertEquals(0.0, host.json.double("x"), 1e-9)
        assertEquals(1.0, host.json.double("y"), 1e-9)

        val bot = RemoteInputEncoder.encodePointer(
            RemoteScreenKind.BOT,
            RemotePointerEvent.Move(9999f, -50f),
            1280, 720,
        )
        assertEquals(1279, bot.json.int("x"))
        assertEquals(0, bot.json.int("y"))
    }

    @Test
    fun `modifier combos use rustdesk style ordering and one-shot semantics`() {
        val state = RemoteModifierState(
            setOf(RemoteModifier.SHIFT, RemoteModifier.META, RemoteModifier.CTRL, RemoteModifier.ALT),
        )
        assertEquals("ctrl+alt+shift+super+c", state.combo("c"))
        assertEquals("ctrl+c", RemoteModifierState(setOf(RemoteModifier.CTRL)).combo("c"))
        assertEquals("a", RemoteModifierState.EMPTY.combo("a"))
        assertEquals("", RemoteModifierState.EMPTY.combo("  "))

        val toggled = RemoteModifierState.EMPTY.toggled(RemoteModifier.CTRL)
        assertEquals(setOf(RemoteModifier.CTRL), toggled.active)
        assertEquals(emptySet<RemoteModifier>(), toggled.toggled(RemoteModifier.CTRL).active)
    }

    @Test
    fun `keyboard catalog maps android keycodes to cross backend keysym names`() {
        assertEquals("Escape", RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_ESCAPE))
        assertEquals("Return", RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_ENTER))
        assertEquals("BackSpace", RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_DEL))
        assertEquals("Prior", RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_PAGE_UP))
        assertEquals("Next", RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_PAGE_DOWN))
        assertEquals("Left", RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals("F12", RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_F12))
        assertNull(RemoteKeyCatalog.specialKeyName(AndroidKeyEvent.KEYCODE_A))
        assertEquals("a", RemoteKeyCatalog.printableKeyName(AndroidKeyEvent.KEYCODE_A))
        assertEquals("7", RemoteKeyCatalog.printableKeyName(AndroidKeyEvent.KEYCODE_7))
    }

    @Test
    fun `input session emits key and text as non coalesced events`() {
        val sent = mutableListOf<Pair<JsonObject, Boolean>>()
        val session = RemoteScreenInputSession(RemoteScreenKind.BOT) { json, coalesce ->
            sent += json to coalesce
        }
        session.pointer(RemotePointerEvent.Move(10f, 20f), 1280, 720)
        session.key("ctrl+c")
        session.text("你好")
        assertEquals(3, sent.size)
        assertTrue(sent[0].second)
        assertFalse(sent[1].second)
        assertEquals("key", sent[1].first.str("kind"))
        assertEquals("ctrl+c", sent[1].first.str("combo"))
        assertEquals("type", sent[2].first.str("kind"))
        assertEquals("你好", sent[2].first.str("text"))
    }
}
