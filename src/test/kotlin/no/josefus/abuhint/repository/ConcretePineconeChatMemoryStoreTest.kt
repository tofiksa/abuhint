package no.josefus.abuhint.repository

import dev.langchain4j.data.embedding.Embedding
import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.output.Response
import dev.langchain4j.store.embedding.EmbeddingMatch
import dev.langchain4j.store.embedding.EmbeddingSearchRequest
import dev.langchain4j.store.embedding.EmbeddingSearchResult
import dev.langchain4j.store.embedding.EmbeddingStore
import io.grpc.Status
import io.grpc.StatusRuntimeException
import no.josefus.abuhint.configuration.LangChain4jConfiguration
import no.josefus.abuhint.service.EmbeddingCache
import no.josefus.abuhint.service.SimpleTokenizer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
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
    fun `spørsmålet og svaret embeddes når en tur huskes`() {
        val embeddingStore = RecordingEmbeddingStore()
        val store = memoryStore(embeddingStore)

        store.rememberTurn("ABU_HINT:bob", "Hva er god tilbakemelding?", "Den er konkret.")

        assertThat(embeddingStore.embedded.map { it.text() })
            .containsExactly("USER: Hva er god tilbakemelding?", "AI: Den er konkret.")
    }

    @Test
    fun `et glemt minne gir ingen treff`() {
        val embeddingStore = RecordingEmbeddingStore()
        val store = memoryStore(embeddingStore)
        store.rememberTurn("ABU_HINT:bob", "Hva er god tilbakemelding?", "Den er konkret.")

        store.forget("ABU_HINT:bob")

        assertThat(embeddingStore.embedded).isEmpty()
    }

    @Test
    fun `et glemt sammendrag hentes ikke fra mellomlageret`() {
        val summary = PineconeStoredMessage.SUMMARY_PREFIX + " Bob vil bli bedre på tilbakemeldinger."
        val store = memoryStore(RecordingEmbeddingStore(summary = summary))
        assertThat(retrievedTexts(store)).contains(summary)

        store.forget("ABU_HINT:bob")

        assertThat(retrievedTexts(store)).doesNotContain(summary)
    }

    @Test
    fun `en bruker uten minne i Pinecone kan glemmes`() {
        val embeddingStore = RecordingEmbeddingStore(removeFailure = StatusRuntimeException(Status.NOT_FOUND))

        assertThatCode { memoryStore(embeddingStore).forget("ABU_HINT:bob") }.doesNotThrowAnyException()
    }

    @Test
    fun `den som glemmer får vite at Pinecone feilet`() {
        val embeddingStore = RecordingEmbeddingStore(removeFailure = StatusRuntimeException(Status.UNAVAILABLE))

        assertThatThrownBy { memoryStore(embeddingStore).forget("ABU_HINT:bob") }
            .isInstanceOf(StatusRuntimeException::class.java)
    }

    private fun retrievedTexts(store: ConcretePineconeChatMemoryStore): List<String> =
        store.retrieveFromPineconeWithTokenLimit("ABU_HINT:bob", "tilbakemelding", 1000, SimpleTokenizer())
            .map { it.embedded().text() }

    private fun memoryStore(embeddingStore: EmbeddingStore<TextSegment>): ConcretePineconeChatMemoryStore {
        val embeddingModel = mock<EmbeddingModel> {
            on { embed(any<String>()) } doReturn Response.from(Embedding.from(floatArrayOf(1f)))
        }
        val configuration = mock<LangChain4jConfiguration> {
            on { embeddingModel() } doReturn embeddingModel
            on { embeddingStore(any(), any()) } doReturn embeddingStore
        }
        return ConcretePineconeChatMemoryStore(configuration, EmbeddingCache())
    }

    private class RecordingEmbeddingStore(
        private val removeFailure: RuntimeException? = null,
        private var summary: String? = null,
    ) : EmbeddingStore<TextSegment> {
        var lastRequest: EmbeddingSearchRequest? = null
        val embedded = mutableListOf<TextSegment>()

        override fun search(request: EmbeddingSearchRequest): EmbeddingSearchResult<TextSegment> {
            lastRequest = request
            val match = EmbeddingMatch(
                0.9,
                "test-id",
                request.queryEmbedding(),
                TextSegment.from(summary ?: "USER: hi")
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

        override fun removeAll() {
            removeFailure?.let { throw it }
            embedded.clear()
            summary = null
        }

        override fun addAll(embeddings: List<Embedding>): List<String> = emptyList()
    }
}
