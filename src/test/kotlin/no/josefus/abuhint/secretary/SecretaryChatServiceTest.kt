package no.josefus.abuhint.secretary

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.service.AiServices
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationMemory
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.InMemoryConversationLog
import no.josefus.abuhint.conversation.RecordingListener
import no.josefus.abuhint.conversation.ScriptedModel
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.service.MemoryContextService
import no.josefus.abuhint.service.SimpleTokenizer
import no.josefus.abuhint.service.TokenUsageContext
import no.josefus.abuhint.service.TokenUsageContextHolder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecretaryChatServiceTest {

    private val model = ScriptedModel()
    private val conversationLog = InMemoryConversationLog()
    private val pinecone = mock<ConcretePineconeChatMemoryStore>()
    private val memoryContext = mock<MemoryContextService> {
        on { recap(any(), any(), any(), any()) } doReturn "Tidligere: liker te"
    }
    private val assistant = AiServices.builder(SecretaryAssistant::class.java)
        .chatModel(model)
        .streamingChatModel(model.streaming)
        .chatMemoryProvider { ConversationMemory(ConversationId.fromMemoryId(it as String)!!, conversationLog) }
        .build()
    private val service =
        SecretaryChatService(assistant, memoryContext, SimpleTokenizer(), ConversationTurns(), pinecone)

    private val alice = ConversationId("alice", Assistant.ABU_HINT)
    private val usageContext = TokenUsageContext("alice", "chat", "ABU_HINT", "web")

    @Test
    fun `vanlig tur får minnesammendrag, logges uendret og blir søkbar i Pinecone`() {
        model.replies += AiMessage.from("Hei!")

        assertEquals("Hei!", service.chat(usageContext, "hei", null))

        assertTrue(model.requests.single().first().toString().contains("liker te"))
        assertEquals(listOf(UserMessage.from("hei"), AiMessage.from("Hei!")), conversationLog.recentMessages(alice))
        verify(pinecone).rememberTurn("ABU_HINT:alice", "hei", "Hei!")
    }

    @Test
    fun `strømmet tur blir søkbar i Pinecone`() {
        model.replies += AiMessage.from("Hei!")
        val listener = RecordingListener()

        service.chatStream(usageContext, "hei", null, listener)

        assertEquals(listOf("Hei!"), listener.replies)
        verify(pinecone).rememberTurn("ABU_HINT:alice", "hei", "Hei!")
    }

    @Test
    fun `svar på en oppgave logges, men går verken til minnesøk eller Pinecone`() {
        model.replies += AiMessage.from("Det blir sol.")
        val note = "[Oppgaveresultat]\nOppgave: Vær"

        assertEquals("Det blir sol.", service.answerTaskResult(usageContext, note))

        assertEquals(
            listOf(UserMessage.from(note), AiMessage.from("Det blir sol.")),
            conversationLog.recentMessages(alice),
        )
        verifyNoInteractions(memoryContext, pinecone)
    }

    @Test
    fun `turen stopper når loggen ikke kan lagres`() {
        conversationLog.failing = { true }

        assertThrows<IllegalStateException> { service.chat(usageContext, "hei", null) }

        assertTrue(model.requests.isEmpty())
        verifyNoInteractions(pinecone)
    }

    @Test
    fun `konteksten for tokenbruk er ryddet etter turen`() {
        model.replies += AiMessage.from("Hei!")

        service.chat(usageContext, "hei", null)

        assertNull(TokenUsageContextHolder.get())
    }
}
