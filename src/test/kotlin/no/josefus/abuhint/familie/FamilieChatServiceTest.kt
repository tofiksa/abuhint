package no.josefus.abuhint.familie

import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.service.TokenUsageContext
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertTrue

class FamilieChatServiceTest {

    private val assistant: FamilieplanleggernAssistant = mock()
    private val props = FamilieplanleggernProperties(
        googleClientId = "c",
        googleClientSecret = "s",
        googleRedirectUri = "r",
        defaultTimezone = "Europe/Oslo",
        tokenEncryptionKeyBase64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    )

    private val service = FamilieChatService(assistant, ConversationTurns(), props)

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
            service.processChat(TokenUsageContext(userId, "chat-1", "FAMILIE", "web"), "hei", null)
        }

        verify(assistant).chat(eq("FAMILIEPLANLEGGERN:alice"), any(), any())
        verify(assistant).chat(eq("FAMILIEPLANLEGGERN:bob"), any(), any())
    }

    @Test
    fun `buildDateTimeContext falls back to server defaults when metadata absent`() {
        val ctx = service.buildDateTimeContext(null)
        assertTrue(ctx.contains("Europe/Oslo"), "expected default zone in: $ctx")
    }
}
