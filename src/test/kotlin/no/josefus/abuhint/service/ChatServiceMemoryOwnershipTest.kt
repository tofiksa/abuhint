package no.josefus.abuhint.service

import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.repository.TechAdvisorAssistant
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals

class ChatServiceMemoryOwnershipTest {

    private val techAdvisor: TechAdvisorAssistant = mock()
    private val memoryStore: ConcretePineconeChatMemoryStore = mock()
    private val service = ChatService(techAdvisor, MemoryContextService(memoryStore), mock())

    @Test
    fun `brukere med samme chatId får hver sitt minne`() {
        whenever(techAdvisor.chat(any(), any(), any(), any())).thenReturn("Hei!")

        service.processGeminiChat("alice", "hei", usageContext("alice"))
        service.processGeminiChat("alice", "hei", usageContext("bob"))

        val memoryIds = argumentCaptor<String>()
        verify(techAdvisor, times(2)).chat(memoryIds.capture(), any(), any(), any())
        assertEquals(listOf("alice", "3:bob:alice"), memoryIds.allValues)
    }

    @Test
    fun `historikk hentes bare fra minnet til innlogget bruker`() {
        whenever(memoryStore.getMessages("alice")).thenReturn(mutableListOf(UserMessage("hemmelig")))

        assertEquals(1, service.getChatHistory("alice", "alice").size)
        assertEquals(0, service.getChatHistory("bob", "alice").size)
    }

    private fun usageContext(userId: String) = TokenUsageContext(userId, "alice", "ABUHINT", "web")
}
