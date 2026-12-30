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

    fun enrichedUserMessage(memoryId: String, userMessage: String): String {
        if (userMessage.trimStart().startsWith("[Oppgaveresultat]")) return userMessage
        return memoryContextService.buildFinalUserMessage(memoryId, userMessage, openAiTokenizer).finalUserMessage
    }

    fun chat(
        memoryId: String,
        userMessage: String,
        uuid: String,
        dateTime: String,
        invocationContext: InvocationParameters,
    ): String =
        secretaryAssistant.chat(
            memoryId,
            enrichedUserMessage(memoryId, userMessage),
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
            enrichedUserMessage(memoryId, userMessage),
            uuid,
            dateTime,
            invocationContext,
        )
}