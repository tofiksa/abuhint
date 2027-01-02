package no.josefus.abuhint.familie

import dev.langchain4j.data.message.AiMessage
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.privacy.ScriptedPrivacy
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.kotlin.*

class DeviceCalendarChatServiceTest {
    private val assistant = mock<DeviceCalendarAssistant>()
    private val stored = mutableMapOf<String, DeviceCalendarSessionEntity>()
    private val sessions = mock<DeviceCalendarSessionRepository> {
        on { findById(any()) } doAnswer { java.util.Optional.ofNullable(stored[it.getArgument<String>(0)]) }
        on { saveAndFlush(any<DeviceCalendarSessionEntity>()) } doAnswer {
            it.getArgument<DeviceCalendarSessionEntity>(0).also { entity -> stored[entity.id] = entity }
        }
    }
    private val service = service()

    @Test
    fun `device chat attributes model usage and clears thread context`() {
        whenever(assistant.respond(any(), any())).thenAnswer {
            val usage = no.josefus.abuhint.service.TokenUsageContextHolder.get()
            assertEquals("user", usage?.userId)
            assertEquals("FAMILIE", usage?.assistant)
            DeviceAgentDecision("Hei!")
        }
        service.turn("user", "chat", DeviceTurnRequest("one", "Hei"), "android")
        assertNull(no.josefus.abuhint.service.TokenUsageContextHolder.get())
    }

    @Test
    fun `pending operation and request replay survive service restart`() {
        whenever(assistant.respond(any(), any())).thenReturn(DeviceAgentDecision("Sjekker.", read()))
        val request = DeviceTurnRequest("one", "I morgen?")
        val first = service.turn("user", "chat", request, "android")
        val restarted = service()
        assertEquals(first, restarted.state("user", "chat"))
        assertEquals(first, restarted.turn("user", "chat", request, "android"))
        verify(assistant, times(1)).respond(any(), any())
    }

    @Test
    fun `read request is returned as a pending operation without Google credentials`() {
        whenever(assistant.respond(any(), any())).thenReturn(DeviceAgentDecision("Jeg sjekker torsdag.", read()))
        val reply = service.turn("user", "chat", DeviceTurnRequest("request-1", "Hva skjer torsdag?"), "android")
        assertEquals("read_events", reply.pendingOperation?.action?.type)
        assertFalse(reply.pendingOperation!!.id.isBlank())
        assertEquals(2, reply.messages.size)
    }

    @Test
    fun `result resumes agent and duplicate request does not execute model twice`() {
        whenever(assistant.respond(any(), any())).thenReturn(
            DeviceAgentDecision("Sjekker.", read()), DeviceAgentDecision("Du har ingen avtaler.")
        )
        val first = service.turn("user", "chat", DeviceTurnRequest("one", "I morgen?"), "android")
        val request = DeviceTurnRequest("two", result = DeviceOperationResult(first.pendingOperation!!.id, "success"))
        val completed = service.turn("user", "chat", request, "android")
        assertNull(completed.pendingOperation)
        assertEquals(completed, service.turn("user", "chat", request, "android"))
        verify(assistant, times(2)).respond(any(), any())
    }

    @Test
    fun `foreign operation results are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            service.turn("user", "chat", DeviceTurnRequest("one", result = DeviceOperationResult("unknown", "success")), "android")
        }
        verifyNoInteractions(assistant)
    }

    @Test
    fun `same chat id is isolated by authenticated user`() {
        whenever(assistant.respond(any(), any())).thenReturn(DeviceAgentDecision("Sjekker.", read()))
        service.turn("alice", "chat", DeviceTurnRequest("one", "Mine avtaler"), "android")
        assertTrue(service.state("bob", "chat").messages.isEmpty())
    }

    @Test
    fun `invalid model date range cannot become a device operation`() {
        whenever(assistant.respond(any(), any())).thenReturn(DeviceAgentDecision("Sjekker.", read().copy(end = "2026-01-01T00:00:00Z")))
        assertThrows(IllegalArgumentException::class.java) {
            service.turn("user", "chat", DeviceTurnRequest("one", "Avtaler?"), "android")
        }
        assertTrue(service.state("user", "chat").messages.isEmpty())
    }

    @Test
    fun `offset and local model dates become pending operations`() {
        whenever(assistant.respond(any(), any())).thenReturn(
            DeviceAgentDecision(
                "Sjekker.",
                DeviceCalendarAction(
                    "read_events",
                    "2026-09-24T00:00:00+02:00",
                    "2026-09-25T00:00:00",
                    "Europe/Oslo",
                ),
            ),
        )
        val reply = service.turn("user", "chat", DeviceTurnRequest("one", "Torsdag?"), "android")
        assertEquals("read_events", reply.pendingOperation?.action?.type)
        assertEquals("2026-09-24T00:00:00+02:00", reply.pendingOperation?.action?.start)
        assertEquals("2026-09-25T00:00:00", reply.pendingOperation?.action?.end)
    }

    @Test
    fun `retrying completed operation with new request id replays without second model call`() {
        whenever(assistant.respond(any(), any())).thenReturn(
            DeviceAgentDecision("Sjekker.", read()), DeviceAgentDecision("Denne uka er luftig."),
        )
        val first = service.turn("user", "chat", DeviceTurnRequest("one", "Denne uka?"), "android")
        val operationId = first.pendingOperation!!.id
        val result = DeviceTurnRequest(
            "two",
            result = DeviceOperationResult(operationId, "success", events = listOf(event())),
        )
        val completed = service.turn("user", "chat", result, "android")
        val replay = service.turn(
            "user",
            "chat",
            DeviceTurnRequest("retry-fetch", result = result.result),
            "android",
        )
        assertEquals(completed, replay)
        verify(assistant, times(2)).respond(any(), any())
    }

    @Test
    fun `duplicate calendar events are normalized before model sees them`() {
        val event = event()
        whenever(assistant.respond(any(), any())).thenReturn(
            DeviceAgentDecision("Sjekker.", read()), DeviceAgentDecision("Én avtale."),
        )
        val first = service.turn("user", "chat", DeviceTurnRequest("one", "Avtaler?"), "android")
        service.turn(
            "user",
            "chat",
            DeviceTurnRequest(
                "two",
                result = DeviceOperationResult(
                    first.pendingOperation!!.id,
                    "success",
                    events = listOf(event, event, event),
                ),
            ),
            "android",
        )
        val transcript = argumentCaptor<String>()
        verify(assistant, times(2)).respond(transcript.capture(), any())
        assertEquals(1, transcript.secondValue.split(event.title).size - 1)
    }

    @Test
    fun `appendedMessages lists only new bubbles from the turn`() {
        whenever(assistant.respond(any(), any())).thenReturn(DeviceAgentDecision("Hei!"))
        val reply = service.turn("user", "chat", DeviceTurnRequest("one", "Hei"), "android")
        assertEquals(reply.messages, reply.appendedMessages)
        assertEquals(2, reply.appendedMessages.size)
    }

    @Test
    fun `unparseable model dates become IllegalArgumentException not DateTimeParseException`() {
        whenever(assistant.respond(any(), any())).thenReturn(
            DeviceAgentDecision("Sjekker.", read().copy(start = "torsdag", end = "fredag")),
        )
        assertThrows(IllegalArgumentException::class.java) {
            service.turn("user", "chat", DeviceTurnRequest("one", "Avtaler?"), "android")
        }
        assertTrue(service.state("user", "chat").messages.isEmpty())
    }

    @Test
    fun `kalendermodellen i EU kan be om oppslag og foreslå en avtale`() {
        val privacy = ScriptedPrivacy(InMemoryConversationLog(), enabled = true)
        val read = """{"text":"Sjekker.","action":{"type":"read_events","start":"2026-09-24T00:00:00Z","end":"2026-09-25T00:00:00Z","timezone":"Europe/Oslo","allDay":false}}"""
        val create = """{"text":"Skal jeg legge til?","action":{"type":"create_event","start":"2026-09-24T16:00:00Z","end":"2026-09-24T17:00:00Z","timezone":"Europe/Oslo","title":"Tannlege","allDay":false}}"""
        // Modeller uten JSON-modus pakker ofte svaret inn i en kodeblokk.
        privacy.calendarModel.replies += listOf(AiMessage.from(read), AiMessage.from("```json\n$create\n```"))
        val service = service(privacy)

        val lookup = service.turn("user", "chat", DeviceTurnRequest("one", "Er torsdag ledig?"), "ios")
        val result = DeviceOperationResult(lookup.pendingOperation!!.id, "success")
        val proposal = service.turn("user", "chat", DeviceTurnRequest("two", result = result), "ios")

        assertEquals("read_events", lookup.pendingOperation?.action?.type)
        assertEquals("Tannlege", proposal.pendingOperation?.action?.title)
        verifyNoInteractions(assistant)
    }

    private fun service(privacy: ScriptedPrivacy = ScriptedPrivacy(InMemoryConversationLog(), enabled = false)) =
        DeviceCalendarChatService(assistant, privacy.euAssistants, privacy.properties, sessions)

    private fun read() = DeviceCalendarAction("read_events", "2026-09-24T00:00:00Z", "2026-09-25T00:00:00Z", "Europe/Oslo")

    private fun event() = DeviceCalendarEvent(
        title = "Trening",
        start = "2026-09-24T16:00:00Z",
        end = "2026-09-24T17:00:00Z",
    )
}
