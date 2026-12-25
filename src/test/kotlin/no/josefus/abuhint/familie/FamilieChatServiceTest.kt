package no.josefus.abuhint.familie

import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.service.TokenUsageContext
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FamilieChatServiceTest {

    private val assistant: FamilieplanleggernAssistant = mock()
    private val chatMemoryStore: ConcretePineconeChatMemoryStore = mock()
    private val props = FamilieplanleggernProperties(
        googleClientId = "c",
        googleClientSecret = "s",
        googleRedirectUri = "r",
        defaultTimezone = "Europe/Oslo",
        tokenEncryptionKeyBase64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    )

    private val service = FamilieChatService(assistant, chatMemoryStore, props)

    @Test
    fun `buildDateTimeContext prefers client timezone and sentAt`() {
        val meta = FamilieClientMetadata(
            timezone = "UTC",
            sentAt = "2026-04-18T12:00:00Z",
        )
        val ctx = service.buildDateTimeContext(meta)
        assertTrue(ctx.contains("UTC"), "expected UTC in: $ctx")
        assertTrue(ctx.contains("2026-04-18"), "expected date in: $ctx")
    }

    @Test
    fun `brukere med samme chatId får hver sitt minne`() {
        whenever(assistant.chat(any(), any(), any())).thenReturn("Hei!")

        for (userId in listOf("alice", "bob")) {
            service.processChat("chat-1", "hei", userId, null, TokenUsageContext(userId, "chat-1", "FAMILIE", "web"))
        }

        verify(assistant).chat(eq("5:alice:chat-1"), any(), any())
        verify(assistant).chat(eq("3:bob:chat-1"), any(), any())
    }

    @Test
    fun `kalenderverktøyene finner innlogget bruker via minnenøkkelen`() {
        var boundUser: String? = null
        whenever(assistant.chat(any(), any(), any())).thenAnswer {
            boundUser = FamilieUserChatRegistry.userIdFor(it.getArgument(0))
            "Hei!"
        }

        service.processChat("chat-1", "hei", "alice", null, TokenUsageContext("alice", "chat-1", "FAMILIE", "web"))

        assertEquals("alice", boundUser)
    }

    @Test
    fun `historikk hentes bare fra minnet til innlogget bruker`() {
        whenever(chatMemoryStore.getMessages("5:alice:chat-1")).thenReturn(mutableListOf(UserMessage("hemmelig")))

        assertEquals(1, service.getChatHistory("alice", "chat-1").size)
        assertEquals(0, service.getChatHistory("bob", "chat-1").size)
    }

    @Test
    fun `buildDateTimeContext falls back to server defaults when metadata absent`() {
        val ctx = service.buildDateTimeContext(null)
        assertTrue(ctx.contains("Europe/Oslo"), "expected default zone in: $ctx")
    }
}
