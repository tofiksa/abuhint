package no.josefus.abuhint.configuration

import dev.langchain4j.data.message.UserMessage
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.secretary.SecretaryChatIds
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ChatMemoryProviderTest {

    private val conversationLog = InMemoryConversationLog()
    private val memories = LangChain4jConfiguration().chatMemoryProvider(conversationLog)
    private val abuHint = ConversationId("user-a", Assistant.ABU_HINT)

    @Test
    fun `agentens minne varer bare så lenge oppgaven løses`() {
        val workerMemoryId = SecretaryChatIds.workerMemoryId("oppgave-1")

        memories.get(workerMemoryId).add(UserMessage.from("Finn været i Oslo"))

        assertEquals(emptyList(), memories.get(workerMemoryId).messages())
        assertEquals(emptyList(), conversationLog.recentMessages(abuHint))
    }

    @Test
    fun `samtalen med en assistent huskes i loggen`() {
        memories.get(abuHint.memoryId).add(UserMessage.from("Hei"))

        assertEquals(listOf(UserMessage.from("Hei")), memories.get(abuHint.memoryId).messages())
    }
}
