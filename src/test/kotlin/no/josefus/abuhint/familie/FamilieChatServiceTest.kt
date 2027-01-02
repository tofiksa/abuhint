package no.josefus.abuhint.familie

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.conversation.RecordingListener
import no.josefus.abuhint.privacy.ScriptedPrivacy
import no.josefus.abuhint.service.TokenUsageContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension

@ExtendWith(OutputCaptureExtension::class)
class FamilieChatServiceTest {

    private val assistant: FamilieplanleggernAssistant = mock()
    private val props = FamilieplanleggernProperties(
        googleClientId = "c",
        googleClientSecret = "s",
        googleRedirectUri = "r",
        defaultTimezone = "Europe/Oslo",
        tokenEncryptionKeyBase64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    )

    private val service = service(ScriptedPrivacy(InMemoryConversationLog(), enabled = false))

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
    fun `feilmeldingen fra modellen logges ikke`(output: CapturedOutput) {
        whenever(assistant.chat(any(), any(), any())).thenThrow(IllegalStateException("gjengitt melding"))

        service.processChat(TokenUsageContext("alice", "chat-1", "FAMILIE", "web"), "hei", null)

        assertTrue(output.all.contains("IllegalStateException"))
        assertFalse(output.all.contains("gjengitt melding"))
    }

    @Test
    fun `buildDateTimeContext falls back to server defaults when metadata absent`() {
        val ctx = service.buildDateTimeContext(null)
        assertTrue(ctx.contains("Europe/Oslo"), "expected default zone in: $ctx")
    }

    @Test
    fun `kalendermodellen i EU svarer og kan bruke Google-verktøyene når sjekken er på`() {
        val calendarClient = mock<GoogleCalendarClient>()
        whenever(calendarClient.listCalendars("alice")).thenReturn(emptyList())
        val privacy = euPrivacy(calendarClient)
        privacy.calendarModel.replies += listOf(
            AiMessage.from(ToolExecutionRequest.builder().id("1").name("listCalendars").arguments("{}").build()),
            AiMessage.from("Du har ingen kalendere."),
        )

        val reply = service(privacy).processChat(alice, "Hvilke kalendere har jeg?", null)

        assertEquals("Du har ingen kalendere.", reply)
        verify(calendarClient).listCalendars("alice")
        verifyNoInteractions(assistant)
        assertTrue(privacy.classifier.requests.isEmpty())
    }

    @Test
    fun `svaret fra kalendermodellen strømmes`() {
        val privacy = euPrivacy(mock())
        privacy.calendarModel.replies += AiMessage.from("Hei!")
        val listener = RecordingListener()

        service(privacy).processChatStream(alice, "hei", null, listener)

        assertEquals(listOf("Hei!"), listener.replies)
        verifyNoInteractions(assistant)
    }

    private val alice = TokenUsageContext("alice", "chat-1", "FAMILIE", "web")

    private fun euPrivacy(calendarClient: GoogleCalendarClient) = ScriptedPrivacy(
        InMemoryConversationLog(),
        enabled = true,
        googleCalendarTool = FamilieplanleggernTool(
            calendarClient,
            mock { on { load("alice") } doReturn mock<GoogleCredentials>() },
            InMemoryProposalStore(),
            props,
        ),
    )

    private fun service(privacy: ScriptedPrivacy) =
        FamilieChatService(assistant, privacy.euAssistants, privacy.properties, ConversationTurns(), props)
}
