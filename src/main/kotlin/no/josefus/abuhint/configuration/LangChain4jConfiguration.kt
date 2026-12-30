package no.josefus.abuhint.configuration

import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.memory.chat.ChatMemoryProvider
import dev.langchain4j.memory.chat.MessageWindowChatMemory
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.model.openai.OpenAiEmbeddingModel
import no.josefus.abuhint.service.ModelAwareTokenizer
import no.josefus.abuhint.service.Tokenizer
import dev.langchain4j.store.embedding.EmbeddingStore
import dev.langchain4j.store.embedding.pinecone.PineconeEmbeddingStore
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.tools.EmailService
import no.josefus.abuhint.service.S3FileLinkService
import no.josefus.abuhint.tools.PowerPointEmailTool
import no.josefus.abuhint.tools.PowerPointGeneratorTool
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import com.github.benmanes.caffeine.cache.Caffeine
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.UUID
import java.util.concurrent.TimeUnit

@Configuration
public class LangChain4jConfiguration {

    @Value("\${pinecone.api-key}")
    lateinit var pinecone_api: String

    @Value("\${langchain4j.open-ai.chat-model.api-key}")
    lateinit var openaiapikey: String

    @Value("\${langchain4j.open-ai.embedding-model.model-name}")
    lateinit var embeddingModelName: String

    @Value("\${langchain4j.open-ai.chat-model.model-name}")
    lateinit var openAiChatModelName: String

    @Value("\${langchain4j.gemini.model-name}")
    lateinit var geminiModelName: String

    private val embeddingStoreCache = Caffeine.newBuilder()
        .maximumSize(1000)
        .expireAfterAccess(2, TimeUnit.HOURS)
        .build<String, EmbeddingStore<TextSegment>>()


    @Bean
    fun embeddingModel(): EmbeddingModel {
        return OpenAiEmbeddingModel.builder()
            .apiKey(openaiapikey)
            .modelName(embeddingModelName)
            .httpClientBuilder(dev.langchain4j.http.client.spring.restclient.SpringRestClientBuilderFactory().create())
            .build()
    }

    fun embeddingStore(embeddingModel: EmbeddingModel, id: String): EmbeddingStore<TextSegment> {
        val logger = org.slf4j.LoggerFactory.getLogger(LangChain4jConfiguration::class.java)
        val effectiveNamespace = id.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().also {
            logger.warn("Empty chatId provided - generated namespace '$it' to avoid cross-talk.")
        }

        return embeddingStoreCache.get(effectiveNamespace) {
            // Note: createIndex() is removed to avoid missing dependency issue with org.openapitools.db_control.client
            // The index should already exist in Pinecone. If not, create it manually via Pinecone console or API.
            logger.info("Creating Pinecone embedding store for namespace: $effectiveNamespace")
            PineconeEmbeddingStore.builder()
                .apiKey(pinecone_api)
                .index("paaskeeggjakt")
                .nameSpace(effectiveNamespace)
                .build()
        }
    }

    @Bean
    fun chatMemoryProvider(
        chatMemoryStore: ConcretePineconeChatMemoryStore,
    ): ChatMemoryProvider {
        val maxMessages = 100

        return ChatMemoryProvider { chatId ->
            val logger = org.slf4j.LoggerFactory.getLogger(LangChain4jConfiguration::class.java)
            logger.info("Creating chat memory for chatId: $chatId with $maxMessages messages capacity")

            MessageWindowChatMemory.builder() // Try using MessageWindowChatMemory instead
                .id(chatId)
                .maxMessages(maxMessages) // Adjust as needed
                .chatMemoryStore(chatMemoryStore)
                .build()
        }
    }

    @Bean
    fun emailService(
        @Value("\${resend.api-key}") apiKey: String,
        @Value("\${resend.from}") from: String,
        @Value("\${resend.subject}") subject: String = "Abuhint Notification"
    ): EmailService {
        return EmailService(apiKey, from, subject)
    }

    @Bean
    fun powerPointTool(s3FileLinkService: S3FileLinkService): PowerPointGeneratorTool {
        return PowerPointGeneratorTool(s3FileLinkService)
    }

    @Bean
    fun powerPointEmailTool(
        emailService: EmailService,
        powerPointGeneratorTool: PowerPointGeneratorTool,
        @Value("\${resend.pptx-email-template:}") pptxEmailTemplate: String
    ): PowerPointEmailTool {
        return PowerPointEmailTool(emailService, powerPointGeneratorTool, pptxEmailTemplate)
    }

    @Bean(name = ["geminiTokenizer"])
    fun geminiTokenizer(): Tokenizer {
        return ModelAwareTokenizer(geminiModelName)
    }

    @Bean(name = ["openAiTokenizer"])
    fun openAiTokenizer(): Tokenizer {
        return ModelAwareTokenizer(openAiChatModelName)
    }
}
