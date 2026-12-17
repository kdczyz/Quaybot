package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalWsProtocolTest {

    @Test
    fun parsesDataReadyExitAndPongFrames() {
        val data = parseTerminalWsMessage("""{"type":"data","data":"\u001b[32mok\u001b[0m\r\n"}""")
        assertEquals(TerminalWsMessage.Data("\u001b[32mok\u001b[0m\r\n"), data)

        val ready = parseTerminalWsMessage(
            """{"type":"ready","cwd":"/home/bot/workspace","sessionId":"t_abc","cols":96,"rows":28,"fallback":false}""",
        )
        assertEquals(
            TerminalWsMessage.Ready(
                TerminalReadyInfo(
                    cwd = "/home/bot/workspace",
                    sessionId = "t_abc",
                    cols = 96,
                    rows = 28,
                    fallback = false,
                ),
            ),
            ready,
        )

        val exit = parseTerminalWsMessage("""{"type":"exit","exitCode":0,"signal":null}""")
        assertEquals(TerminalWsMessage.Exit(0, null), exit)

        assertEquals(TerminalWsMessage.Pong, parseTerminalWsMessage("""{"type":"pong"}"""))
    }

    @Test
    fun ignoresMalformedOrUnknownFrames() {
        assertNull(parseTerminalWsMessage("not json"))
        assertNull(parseTerminalWsMessage("""{"type":"unknown"}"""))
        assertEquals(TerminalWsMessage.Ignored, parseTerminalWsMessage("""{"type":"data","data":""}"""))
    }

    @Test
    fun readyFrameFallsBackToSafeDefaults() {
        val ready = parseTerminalWsMessage("""{"type":"ready"}""") as TerminalWsMessage.Ready
        assertEquals("", ready.info.cwd)
        assertEquals(0, ready.info.cols)
        assertEquals(0, ready.info.rows)
        assertFalse(ready.info.fallback)
        assertTrue(ready.info.sessionId.isEmpty())
    }
}
