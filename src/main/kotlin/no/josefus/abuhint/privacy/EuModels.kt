package no.josefus.abuhint.privacy

import dev.langchain4j.http.client.spring.restclient.SpringRestClientBuilderFactory
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.openai.OpenAiChatModel
import dev.langchain4j.model.openai.OpenAiStreamingChatModel
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Duration

/** Samlet i én klasse, slik at ingen får en EU-modell ved å be Spring om en vilkårlig [ChatModel]. */
class EuModels(
    val classifier: ChatModel,
    val chat: ChatModel,
    val streamingChat: StreamingChatModel,
)

/** Sliplane snakker samme API som OpenAI. Regionen EU settes på nøkkelen i Sliplane, ikke her. */
@Configuration
@EnableConfigurationProperties(PrivacyProperties::class)
class EuModelConfiguration(private val properties: PrivacyProperties) {

    @Bean
    fun euModels(): EuModels {
        require(!properties.enabled || properties.apiKey.isNotBlank()) {
            "Personvernsjekken er på, men AI_SLIPLANE_API_KEY mangler"
        }
        return EuModels(
            // Ingen nye forsøk: hele sjekken skal være ferdig innen fristen.
            classifier = chatModel(properties.checkModel, properties.checkTimeout, maxRetries = 0),
            chat = chatModel(properties.chatModel, properties.chatTimeout, maxRetries = 2),
            streamingChat = OpenAiStreamingChatModel.builder()
                .baseUrl(properties.baseUrl)
                .apiKey(properties.apiKey)
                .modelName(properties.chatModel)
                .timeout(properties.chatTimeout)
                .httpClientBuilder(SpringRestClientBuilderFactory().create())
                .build(),
        )
    }

    private fun chatModel(modelName: String, timeout: Duration, maxRetries: Int): ChatModel =
        OpenAiChatModel.builder()
            .baseUrl(properties.baseUrl)
            .apiKey(properties.apiKey)
            .modelName(modelName)
            .timeout(timeout)
            .maxRetries(maxRetries)
            .httpClientBuilder(SpringRestClientBuilderFactory().create())
            .build()
}
