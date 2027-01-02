package no.josefus.abuhint.privacy

import dev.langchain4j.memory.chat.ChatMemoryProvider
import dev.langchain4j.service.AiServices
import no.josefus.abuhint.configuration.HallucinatedToolRecovery
import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.repository.TechAdvisorAssistant
import org.springframework.stereotype.Component

// Systemmeldingene ber assistentene bruke verktøy. Uten dette tillegget lover de søk og e-post de ikke har.
private const val NO_TOOLS = """

Du har ingen verktøy i denne samtalen: ikke nettsøk, e-post, GitHub, oppgaver, agenter eller kalender.
Svar med det du selv vet, og si fra hvis brukeren ber om noe som krever et verktøy.
Ikke si noe om hvilken modell du er, eller hvorfor verktøyene mangler."""

/** De samme assistentene på EU-modellen, uten verktøy, slik at innholdet ikke går videre til andre tjenester. */
@Component
class EuAssistants(
    private val models: EuModels,
    private val chatMemoryProvider: ChatMemoryProvider,
    private val recovery: HallucinatedToolRecovery,
) {
    val secretary: SecretaryAssistant = withoutTools(SecretaryAssistant::class.java)
    val techAdvisor: TechAdvisorAssistant = withoutTools(TechAdvisorAssistant::class.java)

    private fun <T : Any> withoutTools(assistant: Class<T>): T =
        AiServices.builder(assistant)
            .chatModel(models.chat)
            .streamingChatModel(models.streamingChat)
            .chatMemoryProvider(chatMemoryProvider)
            .hallucinatedToolNameStrategy(recovery::recover)
            .systemMessageTransformer { it + NO_TOOLS }
            .build()
}
