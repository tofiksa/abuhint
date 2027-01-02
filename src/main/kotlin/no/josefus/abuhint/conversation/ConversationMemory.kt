package no.josefus.abuhint.conversation

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.memory.ChatMemory

/**
 * Minnet modellen får se, lest rett fra samtaleloggen. Flere assistenttjenester kan derfor
 * fortsette på samme samtale. Feil fra loggen sendes videre, slik at turen stopper.
 */
class ConversationMemory(private val id: ConversationId, private val log: ConversationLog) : ChatMemory {
    // Instruksen følger med i hvert kall, så den hører ikke hjemme i loggen.
    @Volatile
    private var systemMessage: SystemMessage? = null

    override fun id(): Any = id.memoryId

    override fun add(message: ChatMessage) {
        if (message is SystemMessage) {
            systemMessage = message
            return
        }
        // Et nytt forsøk etter modellfeil sender det samme spørsmålet en gang til.
        val isRetry = message is UserMessage && log.recentMessages(id).lastOrNull() == message
        if (!isRetry) log.append(id, message)
    }

    override fun messages(): List<ChatMessage> =
        listOfNotNull(systemMessage) +
            // Gemini krever at samtalen starter med en brukermelding.
            withoutIncompleteToolCalls(log.recentMessages(id)).dropWhile { it !is UserMessage }

    override fun clear() = throw UnsupportedOperationException("Samtalen tømmes gjennom samtaleloggen")
}

/** Modellene avviser verktøykall uten svar, og svar uten kall. Begge deler kan oppstå når en tur avbrytes. */
private fun withoutIncompleteToolCalls(messages: List<ChatMessage>): List<ChatMessage> {
    val complete = mutableListOf<ChatMessage>()
    var index = 0
    while (index < messages.size) {
        val message = messages[index++]
        if (message is ToolExecutionResultMessage) continue
        val results = messages.drop(index).takeWhile { it is ToolExecutionResultMessage }
        val expectedResults = (message as? AiMessage)?.toolExecutionRequests().orEmpty().size
        if (expectedResults == results.size) complete += listOf(message) + results
    }
    return complete
}
