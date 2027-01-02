package no.josefus.abuhint.service

import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.store.embedding.EmbeddingMatch
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemoryContextServiceTest {

    private val memoryStore: ConcretePineconeChatMemoryStore = mock()
    private val service = MemoryContextService(memoryStore)

    @Test
    fun `minnet inneholder tidligere relevante meldinger, men ikke den nye`() {
        val match = EmbeddingMatch(0.9, "id", Embedding.from(floatArrayOf(0.1f)), TextSegment.from("USER: tidligere tema"))
        whenever(memoryStore.retrieveFromPineconeWithTokenLimit(eq("ABU_HINT:alice"), eq("hvordan går det?"), any(), any()))
            .thenReturn(listOf(match))
        whenever(memoryStore.parseResultsToMessages(listOf(match))).thenReturn(listOf(UserMessage("tidligere tema")))

        val recap = service.recap("ABU_HINT:alice", "hvordan går det?", SimpleTokenizer())

        assertTrue(recap.contains("User: tidligere tema"))
        assertFalse(recap.contains("hvordan går det?"))
    }

    @Test
    fun `minnet er tomt uten treff i Pinecone`() {
        whenever(memoryStore.retrieveFromPineconeWithTokenLimit(eq("ABU_HINT:alice"), eq("husker du?"), any(), any()))
            .thenReturn(emptyList())

        assertEquals("", service.recap("ABU_HINT:alice", "husker du?", SimpleTokenizer()))
    }
}
