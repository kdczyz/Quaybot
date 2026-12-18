package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class VirtualScreenInputModeTest {

    @Test
    fun `default mode is touch and unknown stored values fall back to touch`() {
        assertEquals(VirtualScreenInputMode.TOUCH, VirtualScreenInputMode.fromStorage(null))
        assertEquals(VirtualScreenInputMode.TOUCH, VirtualScreenInputMode.fromStorage(""))
        assertEquals(VirtualScreenInputMode.TOUCH, VirtualScreenInputMode.fromStorage("bogus"))
        assertEquals(VirtualScreenInputMode.POINTER, VirtualScreenInputMode.fromStorage("pointer"))
        assertEquals(VirtualScreenInputMode.TOUCH, VirtualScreenInputMode.fromStorage("POINTER"))
    }

    @Test
    fun `selected mode is persisted independently per bot`() {
        val ctx = RuntimeEnvironment.getApplication()
        VirtualScreenInputModeStore.save(ctx, "bot-a", VirtualScreenInputMode.POINTER)
        assertEquals(VirtualScreenInputMode.POINTER, VirtualScreenInputModeStore.load(ctx, "bot-a"))
        assertEquals(VirtualScreenInputMode.TOUCH, VirtualScreenInputModeStore.load(ctx, "bot-b"))

        VirtualScreenInputModeStore.save(ctx, "bot-b", VirtualScreenInputMode.POINTER)
        VirtualScreenInputModeStore.save(ctx, "bot-a", VirtualScreenInputMode.TOUCH)
        assertEquals(VirtualScreenInputMode.TOUCH, VirtualScreenInputModeStore.load(ctx, "bot-a"))
        assertEquals(VirtualScreenInputMode.POINTER, VirtualScreenInputModeStore.load(ctx, "bot-b"))
    }
}
