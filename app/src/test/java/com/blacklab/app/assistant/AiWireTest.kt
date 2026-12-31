package com.blacklab.app.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Streaming replies and the home AI server: what the chat shows while a reply is written, and where keys may go. */
class AiWireTest {
    @Test fun answerPrefixIsHiddenWhileStreaming() {
        assertEquals("", AiWire.visible(""))
        assertEquals("", AiWire.visible("AN"))          // could still become ANSWER:
        assertEquals("", AiWire.visible(" ANSWER:"))
        assertEquals("Hello", AiWire.visible("ANSWER: Hello"))
        assertEquals("Hello there", AiWire.visible("answer:Hello there"))
    }

    @Test fun commandsNeverShow() {
        assertEquals("", AiWire.visible("COMM"))
        assertEquals("", AiWire.visible("COMMAND: add task call Trane"))
    }

    @Test fun plainRepliesShowAsWritten() {
        assertEquals("Sure! Three uses", AiWire.visible("Sure! Three uses"))
        assertEquals("An apple a day", AiWire.visible("An apple a day"))
    }

    @Test fun speedLabel() {
        assertEquals("ff4 · ff4-chat · 31 tok/s", AiSpeed(server = "ff4", model = "ff4-chat:latest", tokPerSec = 31.4).label)
        assertEquals("ff4 · ff4-big · 16 tok/s · warmed up in 150 s · deep model",
            AiSpeed(server = "ff4", model = "ff4-big:latest", tokPerSec = 16.0, loadSeconds = 150.2, cold = true, route = "deep").label)
        assertEquals("qwen3:8b", AiSpeed(model = "qwen3:8b").label)
    }

    /** The AI server's key goes only to a Tailscale address, like the desktop's. */
    @Test fun aiServerOnlyOverTailscale() {
        assertTrue(DesktopAi.isTailnetUrl("http://100.101.102.103:8771"))
        assertTrue(DesktopAi.isTailnetUrl("http://ff4.example-tailnet.ts.net:8771"))
        listOf("http://192.168.1.50:8771", "https://100.101.102.103:8771", "http://ff4.local:8771", "http://100.200.1.1:8771").forEach {
            assertFalse(it, DesktopAi.isTailnetUrl(it))
        }
    }
}
