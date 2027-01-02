package no.josefus.abuhint.familie

import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.conversation.ReplyListener
import no.josefus.abuhint.conversation.sendTo
import no.josefus.abuhint.privacy.EuAssistants
import no.josefus.abuhint.privacy.PrivacyProperties
import no.josefus.abuhint.service.TokenUsageContext
import no.josefus.abuhint.service.withTokenUsageContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Samtaleminnet kommer fra samtaleloggen. Ingenting herfra lagres eller søkes i Pinecone,
 * fordi meldingene handler om kalenderen til brukeren.
 */
@Service
class FamilieChatService(
    openAiAssistant: FamilieplanleggernAssistant,
    euAssistants: EuAssistants,
    privacyProperties: PrivacyProperties,
    private val turns: ConversationTurns,
    private val properties: FamilieplanleggernProperties,
) {
    // Alt her handler om kalenderen, så innholdet trenger ingen sjekk før det går til EU.
    private val assistant = if (privacyProperties.enabled) euAssistants.familieplanleggern else openAiAssistant

    private val log = LoggerFactory.getLogger(FamilieChatService::class.java)

    fun processChat(
        usageContext: TokenUsageContext,
        userMessage: String,
        metadata: FamilieClientMetadata?,
    ): String {
        val id = conversationId(usageContext.userId)
        return try {
            turns.run(id) {
                withTokenUsageContext(usageContext) {
                    assistant.chat(id.memoryId, userMessage, buildDateTimeContext(metadata))
                }
            }
        } catch (e: Exception) {
            // Bare feiltypen logges, fordi feilmeldingen fra leverandøren kan gjengi teksten.
            log.error("Familieplanleggern chat failed for chatId={}: {}", usageContext.chatId, e.javaClass.simpleName)
            "Beklager, teknisk feil mot Familieplanleggern. Prøv igjen om litt."
        }
    }

    fun processChatStream(
        usageContext: TokenUsageContext,
        userMessage: String,
        metadata: FamilieClientMetadata?,
        listener: ReplyListener,
    ) {
        val id = conversationId(usageContext.userId)
        turns.stream(id, listener) { turn ->
            withTokenUsageContext(usageContext) {
                assistant.chatStream(id.memoryId, userMessage, buildDateTimeContext(metadata)).sendTo(turn)
            }
        }
    }

    private fun conversationId(userId: String) = ConversationId(userId, Assistant.FAMILIEPLANLEGGERN)

    /**
     * Richer than raw server local time: uses optional [metadata] from the client so the model
     * can interpret «om 5 dager» relative to the user's timezone and clock.
     */
    internal fun buildDateTimeContext(metadata: FamilieClientMetadata?): String {
        val zone = metadata?.timezone?.let { z ->
            runCatching { ZoneId.of(z.trim()) }.getOrNull()
        } ?: ZoneId.of(properties.defaultTimezone)
        val instant = metadata?.sentAt?.let { s ->
            runCatching { Instant.parse(s.trim()) }.getOrNull()
        } ?: Instant.now()
        val local = instant.atZone(zone)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        return buildString {
            append("Brukerens referanseklokke: ")
            append(local.format(fmt))
            append(" (")
            append(zone.id)
            append("). ISO-instant: ")
            append(instant)
            append(". Bruk dette når du tolker relative uttrykk som «i morgen», «neste uke» eller «om 5 dager».")
        }
    }
}
