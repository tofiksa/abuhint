package no.josefus.abuhint.service

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ChatMemoryKeyTest {

    @Test
    fun `brukerens egen samtale beholder nøkkelen den alltid har hatt`() {
        assertEquals("alice", chatMemoryKey("alice", "alice"))
    }

    @Test
    fun `kolon i brukernavn gir ikke tilgang til andres minne`() {
        assertNotEquals(chatMemoryKey("a", "b:c"), chatMemoryKey("a:b", "c"))

        val aliceKey = chatMemoryKey("alice", "chat-1")
        assertNotEquals(aliceKey, chatMemoryKey(aliceKey, aliceKey))
    }
}
