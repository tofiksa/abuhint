package no.josefus.abuhint.dto

import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.annotation.JsonDeserialize

@Schema(description = "Forespørsel med brukerens melding")
data class ChatRequest(
    @field:Schema(description = "Meldingsteksten som sendes til assistenten", example = "Hva er de viktigste prinsippene for god teamledelse?")
    val message: String,
    @field:Schema(description = "Telefonens kalender, sendt med meldingen. Brukes bare av sekretæren og lagres ikke.")
    @JsonDeserialize(using = LenientPhoneCalendarDeserializer::class)
    val phoneCalendar: PhoneCalendarRequest? = null,
)

// Et kalenderfelt som ikke lar seg lese, skal verken stoppe meldingen eller gi en feilmelding med
// avtaledata som logges. Da regnes kalenderen som utilgjengelig.
class LenientPhoneCalendarDeserializer : ValueDeserializer<PhoneCalendarRequest>() {
    override fun deserialize(parser: JsonParser, context: DeserializationContext): PhoneCalendarRequest {
        // Hele feltet leses først, så resten av meldingen kan leses selv om innholdet er feil.
        val field = context.readTree(parser)
        return try {
            context.readTreeAsValue(field, PhoneCalendarRequest::class.java)
        } catch (_: JacksonException) {
            PhoneCalendarRequest(access = "unavailable")
        }
    }
}

// Alle felt er valgfrie: en mangelfull kalender skal aldri stoppe selve meldingen.
@Schema(description = "Avtalene telefonen deler for denne ene meldingen")
data class PhoneCalendarRequest(
    @field:Schema(description = "Kalendertilgangen i appen", allowableValues = ["on", "off", "unavailable"])
    val access: String? = null,
    @field:Schema(description = "Telefonens tidssone som IANA-navn", example = "Europe/Oslo")
    val timezone: String? = null,
    @field:Schema(description = "Start på tidsrommet avtalene dekker. Bare når access er on.", example = "2026-12-24T00:00:00+01:00")
    val from: String? = null,
    @field:Schema(description = "Slutt på tidsrommet avtalene dekker. Bare når access er on.", example = "2027-01-30T00:00:00+01:00")
    val to: String? = null,
    @field:Schema(description = "Avtalene i tidsrommet. Maks 200; resten kuttes.")
    val events: List<PhoneCalendarEventRequest?>? = null,
    @field:Schema(description = "Sann når telefonen hadde flere avtaler enn den sendte")
    val truncated: Boolean? = null,
)

@Schema(description = "Én avtale fra telefonens kalender, i samme form som device-API-et bruker")
data class PhoneCalendarEventRequest(
    @field:Schema(description = "Tittel. Maks 500 tegn; resten kuttes.", example = "Tannlege")
    val title: String? = null,
    @field:Schema(description = "Start, ISO-8601 med offset. Heldagsavtaler: midnatt UTC.", example = "2027-01-05T10:00:00+01:00")
    val start: String? = null,
    @field:Schema(description = "Slutt, ISO-8601 med offset. Heldagsavtaler: eksklusiv midnatt UTC.", example = "2027-01-05T11:00:00+01:00")
    val end: String? = null,
    @field:Schema(description = "Sann for heldagsavtaler")
    val allDay: Boolean? = null,
    @field:Schema(description = "Sted. Maks 500 tegn; resten kuttes.", example = "Storgata 1")
    val location: String? = null,
)

@Schema(description = "Svar fra assistenten")
data class ChatResponse(
    @field:Schema(description = "Svarteksten fra assistenten")
    val reply: String,
    @field:Schema(description = "Unik identifikator for svaret", example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
    val uuid: String,
)

@Schema(description = "En melding i samtalehistorikken")
data class ChatHistoryMessage(
    @field:Schema(description = "Meldingstype: USER, AI, eller SYSTEM", example = "USER")
    val role: String,
    @field:Schema(description = "Meldingsinnholdet")
    val content: String,
)

@Schema(description = "Paginert samtalehistorikk")
data class ChatHistoryResponse(
    @field:Schema(description = "Samtale-ID")
    val chatId: String,
    @field:Schema(description = "Meldingene i samtalen")
    val messages: List<ChatHistoryMessage>,
    @field:Schema(description = "Totalt antall meldinger")
    val total: Int,
    @field:Schema(description = "Offset brukt i forespørselen")
    val offset: Int,
    @field:Schema(description = "Maks antall meldinger returnert")
    val limit: Int,
)

@Schema(description = "Tokenforbruk for en samtale")
data class TokenUsageResponse(
    @field:Schema(description = "Samtale-ID")
    val chatId: String,
    @field:Schema(description = "Totalt antall input-tokens sendt til API")
    val inputTokens: Long,
    @field:Schema(description = "Antall input-tokens som traff cache (redusert kostnad)")
    val cachedInputTokens: Long,
    @field:Schema(description = "Totalt antall output-tokens mottatt fra API")
    val outputTokens: Long,
    @field:Schema(description = "Sum av input + output tokens")
    val totalTokens: Long,
    @field:Schema(description = "Antall API-kall for denne samtalen")
    val requestCount: Int,
    @field:Schema(description = "Siste modell brukt")
    val modelName: String,
)

@Schema(description = "Tokenforbruk for én aggregert dimensjon")
data class TokenUsageBreakdownResponse(
    @field:Schema(description = "Samtale-ID")
    val chatId: String,
    @field:Schema(description = "Assistent/persona")
    val assistant: String,
    @field:Schema(description = "Klientplattform, f.eks. web, android eller ios")
    val clientPlatform: String,
    @field:Schema(description = "Modellnavn")
    val modelName: String,
    @field:Schema(description = "Totalt antall input-tokens")
    val inputTokens: Long,
    @field:Schema(description = "Antall cached input-tokens")
    val cachedInputTokens: Long,
    @field:Schema(description = "Totalt antall output-tokens")
    val outputTokens: Long,
    @field:Schema(description = "Sum av input + output tokens")
    val totalTokens: Long,
    @field:Schema(description = "Antall API-kall")
    val requestCount: Int,
    @field:Schema(description = "Sist oppdatert tidspunkt")
    val updatedAt: String,
)

@Schema(description = "Tokenforbruk for innlogget bruker")
data class TokenUsageSummaryResponse(
    @field:Schema(description = "Innlogget bruker-ID")
    val userId: String,
    @field:Schema(description = "Totalt antall input-tokens")
    val inputTokens: Long,
    @field:Schema(description = "Antall cached input-tokens")
    val cachedInputTokens: Long,
    @field:Schema(description = "Totalt antall output-tokens")
    val outputTokens: Long,
    @field:Schema(description = "Sum av input + output tokens")
    val totalTokens: Long,
    @field:Schema(description = "Antall API-kall")
    val requestCount: Int,
    @field:Schema(description = "Breakdown per chat, assistant, platform og modell")
    val breakdown: List<TokenUsageBreakdownResponse>,
)

@Schema(description = "Informasjon om et enkelt AI-verktøy")
data class ToolInfo(
    @field:Schema(description = "Verktøyets unike navn", example = "searchWeb")
    val name: String,
    @field:Schema(description = "Beskrivelse av hva verktøyet gjør", example = "Utfør et kort websøk for å hente oppdatert informasjon")
    val description: String,
)

@Schema(description = "Liste over tilgjengelige AI-verktøy")
data class ToolsResponse(
    @field:Schema(description = "Sortert liste over alle registrerte verktøy")
    val tools: List<ToolInfo>,
)
