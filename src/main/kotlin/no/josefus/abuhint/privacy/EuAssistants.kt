package no.josefus.abuhint.privacy

import dev.langchain4j.memory.chat.ChatMemoryProvider
import dev.langchain4j.service.AiServices
import no.josefus.abuhint.configuration.HallucinatedToolRecovery
import no.josefus.abuhint.familie.DeviceCalendarAssistant
import no.josefus.abuhint.familie.FamilieplanleggernAssistant
import no.josefus.abuhint.familie.FamilieplanleggernTool
import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.repository.TechAdvisorAssistant
import no.josefus.abuhint.secretary.PhoneCalendarTool
import org.springframework.stereotype.Component

// Systemmeldingene ber assistentene bruke verktøy. Uten dette tillegget lover de søk og e-post de ikke har.
private const val NO_TOOLS = """

Du har ingen verktøy i denne samtalen: ikke nettsøk, e-post, GitHub, oppgaver, agenter eller kalender.
Svar med det du selv vet, og si fra hvis brukeren ber om noe som krever et verktøy.
Ikke si noe om hvilken modell du er, eller hvorfor verktøyene mangler."""

private const val ONLY_CALENDAR_TOOLS = """

Du har bare kalenderverktøyene i denne samtalen: ikke nettsøk, e-post, GitHub, oppgaver eller agenter.
Si fra hvis brukeren ber om noe som krever et verktøy du ikke har.
Ikke si noe om hvilken modell du er, eller hvorfor verktøyene mangler."""

/**
 * De samme assistentene på EU-modellene. De får ingen verktøy som sender innholdet videre til andre
 * tjenester; bare kalenderassistentene har verktøy, og de når ikke lenger enn kalenderen.
 */
@Component
class EuAssistants(
    private val models: EuModels,
    private val chatMemoryProvider: ChatMemoryProvider,
    private val recovery: HallucinatedToolRecovery,
    phoneCalendarTool: PhoneCalendarTool,
    familieplanleggernTool: FamilieplanleggernTool,
) {
    val secretary: SecretaryAssistant = chat(SecretaryAssistant::class.java).build()
    val techAdvisor: TechAdvisorAssistant = chat(TechAdvisorAssistant::class.java).build()

    val secretaryWithCalendar: SecretaryAssistant = calendar(SecretaryAssistant::class.java)
        .tools(phoneCalendarTool)
        .systemMessageTransformer { it + ONLY_CALENDAR_TOOLS }
        .build()
    val familieplanleggern: FamilieplanleggernAssistant = calendar(FamilieplanleggernAssistant::class.java)
        .tools(familieplanleggernTool)
        .build()

    // Telefonkalenderen har sin egen samtale i databasen og trenger verken minne eller verktøy.
    val deviceCalendar: DeviceCalendarAssistant = AiServices.builder(DeviceCalendarAssistant::class.java)
        .chatModel(models.calendar)
        .build()

    private fun <T : Any> chat(assistant: Class<T>): AiServices<T> =
        withMemory(assistant)
            .chatModel(models.chat)
            .streamingChatModel(models.streamingChat)
            .systemMessageTransformer { it + NO_TOOLS }

    private fun <T : Any> calendar(assistant: Class<T>): AiServices<T> =
        withMemory(assistant)
            .chatModel(models.calendar)
            .streamingChatModel(models.streamingCalendar)

    private fun <T : Any> withMemory(assistant: Class<T>): AiServices<T> =
        AiServices.builder(assistant)
            .chatMemoryProvider(chatMemoryProvider)
            .hallucinatedToolNameStrategy(recovery::recover)
}
