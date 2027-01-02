package no.josefus.abuhint.conversation

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.ChatMessageDeserializer
import dev.langchain4j.data.message.ChatMessageSerializer
import dev.langchain4j.data.message.UserMessage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Samtaleloggen og EU-låsen i databasen. Feil fanges ikke her:
 * en tur skal stoppe når loggen eller låsen ikke kan lagres.
 */
@Service
class ConversationLog(
    private val messages: ConversationMessageRepository,
    private val locks: ConversationLockRepository,
) {
    fun append(id: ConversationId, message: ChatMessage) {
        messages.save(ConversationMessageEntity(id.userId, id.assistant, ChatMessageSerializer.messageToJson(message)))
    }

    /** De siste 100 meldingene, eldste først. */
    fun recentMessages(id: ConversationId): List<ChatMessage> =
        messages.findTop100ByUserIdAndAssistantOrderByIdDesc(id.userId, id.assistant)
            .asReversed()
            .map(::toChatMessage)

    /** Hele den synlige samtalen, eldste først. Flere assistenter flettes i den rekkefølgen meldingene kom. */
    fun history(userId: String, vararg assistants: Assistant): List<ChatMessage> =
        messages.findAllByUserIdAndAssistantInOrderById(userId, assistants.toList())
            .map(::toChatMessage)
            .filter { it.isVisibleToUser() }

    fun lockToEu(id: ConversationId) {
        if (!isLockedToEu(id)) locks.save(ConversationLockEntity(id.memoryId))
    }

    fun isLockedToEu(id: ConversationId): Boolean = locks.existsById(id.memoryId)

    /** Loggen og låsen slettes samlet, så en tømt samtale aldri blir stående med lås eller omvendt. */
    @Transactional
    fun clear(id: ConversationId) {
        messages.deleteAllOf(id.userId, id.assistant)
        locks.deleteById(id.memoryId)
    }

    private fun toChatMessage(entity: ConversationMessageEntity) = ChatMessageDeserializer.messageFromJson(entity.message)
}

/** Starten på det interne notatet der modellen får svaret på en oppgave. */
const val TASK_RESULT_MARKER = "[Oppgaveresultat]"

/** Rå verktøysvar og interne oppgavenotater er bare til for modellen. */
fun ChatMessage.isVisibleToUser(): Boolean = when (this) {
    is UserMessage -> !singleText().startsWith(TASK_RESULT_MARKER)
    is AiMessage -> !text().isNullOrBlank()
    else -> false
}
