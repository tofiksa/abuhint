package no.josefus.abuhint.service

import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.store.embedding.EmbeddingMatch
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertTrue

class MemoryContextServiceTest {

    private val memoryStore: ConcretePineconeChatMemoryStore = mock()
    private val service = MemoryContextService(memoryStore)

    @Test
    fun `henter fra Pinecone selv når lokal cache er tom`() {
        whenever(memoryStore.retrieveFromPineconeWithTokenLimit(any(), any(), any(), any()))
            .thenReturn(emptyList())

        service.retrieveRelevantContext("3:alice:chat-1", "husker du?", 1000, SimpleTokenizer())

        verify(memoryStore).retrieveFromPineconeWithTokenLimit(any(), any(), any(), any())
    }

    @Test
    fun `sekretærsti får semantisk kontekst i brukermeldingen`() {
        val match = EmbeddingMatch(0.9, "id", Embedding.from(floatArrayOf(0.1f)), TextSegment.from("USER: tidligere tema"))
        whenever(memoryStore.retrieveFromPineconeWithTokenLimit(any(), any(), any(), any()))
            .thenReturn(listOf(match))
        whenever(memoryStore.parseResultsToMessages(any()))
            .thenReturn(listOf(dev.langchain4j.data.message.UserMessage("tidligere tema")))

        val result = service.buildFinalUserMessage("alice", "hvordan går det?", SimpleTokenizer())

        assertTrue(result.finalUserMessage.contains("tidligere tema"))
        assertTrue(result.finalUserMessage.contains("hvordan går det?"))
    }
}