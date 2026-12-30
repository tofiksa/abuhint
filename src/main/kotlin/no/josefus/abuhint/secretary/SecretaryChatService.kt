package no.josefus.abuhint.secretary

import dev.langchain4j.invocation.InvocationParameters
import dev.langchain4j.service.TokenStream
import no.josefus.abuhint.repository.SecretaryAssistant
import no.josefus.abuhint.service.MemoryContextService
import no.josefus.abuhint.service.Tokenizer
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service

@Service
class SecretaryChatService(
    private val secretaryAssistant: SecretaryAssistant,
    private val memoryContextService: MemoryContextService,
    @Qualifier("openAiTokenizer")
    private val openAiTokenizer: Tokenizer,
) {

    fun chat(
        memoryId: String,
        userMessage: String,
        uuid: String,
        dateTime: String,
        invocationContext: InvocationParameters,
    ): String =
        secretaryAssistant.chat(
            memoryId,
            messageForModel(memoryId, userMessage, enrichMemory = true),
            uuid,
            dateTime,
            invocationContext,
        )

    /** Background task result: must not go through memory retrieval (would mask the [Oppgaveresultat] signal). */
    fun chatWithTaskResult(
        memoryId: String,
        taskResultNote: String,
        uuid: String,
        dateTime: String,
        invocationContext: InvocationParameters,
    ): String =
        secretaryAssistant.chat(
            memoryId,
            taskResultNote,
            uuid,
            dateTime,
            invocationContext,
        )

    fun chatStream(
        memoryId: String,
        userMessage: String,
        uuid: String,
        dateTime: String,
        invocationContext: InvocationParameters,
    ): TokenStream =
        secretaryAssistant.chatStream(
            memoryId,
            messageForModel(memoryId, userMessage, enrichMemory = true),
            uuid,
            dateTime,
            invocationContext,
        )

    private fun messageForModel(memoryId: String, userMessage: String, enrichMemory: Boolean): String {
        if (!enrichMemory) return userMessage
        return memoryContextService.buildFinalUserMessage(memoryId, userMessage, openAiTokenizer).finalUserMessage
    }
}