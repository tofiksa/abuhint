package no.josefus.abuhint.repository

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.output.Response
import dev.langchain4j.store.embedding.EmbeddingMatch
import dev.langchain4j.store.embedding.EmbeddingSearchRequest
import dev.langchain4j.store.embedding.EmbeddingSearchResult
import dev.langchain4j.store.embedding.EmbeddingStore
import no.josefus.abuhint.configuration.LangChain4jConfiguration
import no.josefus.abuhint.service.EmbeddingCache
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

class ConcretePineconeChatMemoryStoreTest {

    @Test
    fun `searchWithRequest uses EmbeddingSearchRequest signature`() {
        val store = RecordingEmbeddingStore()
        val queryEmbedding = Embedding.from(floatArrayOf(1f, 2f))

        val results = ConcretePineconeChatMemoryStore.searchWithRequest(
            embeddingStore = store,
            queryEmbedding = queryEmbedding,
            maxResults = 5,
            minScore = 0.42
        )

        assertEquals(1, results.size)
        assertEquals(queryEmbedding, store.lastRequest?.queryEmbedding())
        assertEquals(5, store.lastRequest?.maxResults())
        assertEquals(0.42, store.lastRequest?.minScore())
    }

    @Test
    fun `orderByScoreThenRecencyAndDedupe keeps best match and sorts by score then recency`() {
        val embedding = Embedding.from(floatArrayOf(0.1f))
        val matches = listOf(
            EmbeddingMatch(
                0.6,
                "dup-older",
                embedding,
                TextSegment.from("USER: same", Metadata.from(mapOf("order" to 2L)))
            ),
            EmbeddingMatch(
                0.6,
                "dup-newer",
                embedding,
                TextSegment.from("USER: same", Metadata.from(mapOf("order" to 5L)))
            ),
            EmbeddingMatch(
                0.9,
                "top-score",
                embedding,
                TextSegment.from("USER: high", Metadata.from(mapOf("order" to 1L)))
            ),
            EmbeddingMatch(
                0.8,
                "recent-medium",
                embedding,
                TextSegment.from("USER: medium-recent", Metadata.from(mapOf("order" to 9L)))
            ),
            EmbeddingMatch(
                0.8,
                "older-medium",
                embedding,
                TextSegment.from("USER: medium-older", Metadata.from(mapOf("order" to 3L)))
            )
        )

        val ordered = ConcretePineconeChatMemoryStore.orderByScoreThenRecencyAndDedupe(matches)

        assertEquals(
            listOf(
                "USER: high",
                "USER: medium-recent",
                "USER: medium-older",
                "USER: same"
            ),
            ordered.map { it.embedded().text() }
        )
    }

    @Test
    fun `verktøyresultat med avtaler embeddes ikke, men svarteksten gjør det`() {
        val embeddingStore = RecordingEmbeddingStore()
        val embeddingModel = mock<EmbeddingModel> {
            on { embed(any<String>()) } doReturn Response.from(Embedding.from(floatArrayOf(1f)))
        }
        val configuration = mock<LangChain4jConfiguration> {
            on { embeddingModel() } doReturn embeddingModel
            on { embeddingStore(any(), any()) } doReturn embeddingStore
        }
        val store = ConcretePineconeChatMemoryStore(configuration, EmbeddingCache())
        val readCalendar = ToolExecutionRequest.builder()
            .id("call-1")
            .name("readPhoneCalendar")
            .arguments("""{"from":"2027-01-05T00:00:00","to":"2027-01-06T00:00:00"}""")
            .build()

        store.updateMessages(
            "bruker:chat",
            listOf(
                UserMessage.from("Hva skjer tirsdag?"),
                AiMessage.from(readCalendar),
                ToolExecutionResultMessage.from(
                    readCalendar,
                    """{"status":"ok","events":[{"title":"Tannlege","location":"Storgata 1"}]}""",
                ),
                AiMessage.from("Du har én avtale tirsdag."),
            ),
        )

        assertThat(embeddingStore.embedded.map { it.text() })
            .containsExactly("USER: Hva skjer tirsdag?", "AI: Du har én avtale tirsdag.")
    }

    private class RecordingEmbeddingStore : EmbeddingStore<TextSegment> {
        var lastRequest: EmbeddingSearchRequest? = null
        val embedded = mutableListOf<TextSegment>()

        override fun search(request: EmbeddingSearchRequest): EmbeddingSearchResult<TextSegment> {
            lastRequest = request
            val match = EmbeddingMatch(
                0.9,
                "test-id",
                request.queryEmbedding(),
                TextSegment.from("USER: hi")
            )
            return EmbeddingSearchResult(listOf(match))
        }

        override fun add(embedding: Embedding): String = "id"

        override fun add(id: String, embedding: Embedding) {
            // no-op for test double
        }

        override fun add(embedding: Embedding, embedded: TextSegment): String {
            this.embedded += embedded
            return "id"
        }

        override fun addAll(embeddings: List<Embedding>): List<String> = emptyList()
    }
}
