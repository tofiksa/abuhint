package no.josefus.abuhint.conversation

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.internal.InternalStreamingChatResponseHandlerUtils
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.chat.request.ChatRequest
import dev.langchain4j.model.chat.response.ChatResponse
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler
import org.mockito.Mockito.mock

/** Samtalelogg uten database, for tester av det som bruker loggen. */
class InMemoryConversationLog : ConversationLog(
    mock(ConversationMessageRepository::class.java),
    mock(ConversationLockRepository::class.java),
) {
    var failing: (ChatMessage) -> Boolean = { false }
    private val messages = mutableMapOf<ConversationId, MutableList<ChatMessage>>()
    private val locked = mutableSetOf<ConversationId>()

    override fun append(id: ConversationId, message: ChatMessage) {
        check(!failing(message)) { "Kan ikke lagre" }
        messages.getOrPut(id) { mutableListOf() } += message
    }

    override fun recentMessages(id: ConversationId): List<ChatMessage> = messages[id].orEmpty().takeLast(100)

    override fun lockToEu(id: ConversationId) {
        locked += id
    }

    override fun isLockedToEu(id: ConversationId): Boolean = id in locked

    override fun clear(id: ConversationId) {
        messages.remove(id)
        locked -= id
    }
}

/** Språkmodell som svarer med de forhåndsbestemte svarene, eller feiler med [failure]. */
class ScriptedModel : ChatModel {
    val replies = ArrayDeque<AiMessage>()
    val requests = mutableListOf<List<ChatMessage>>()
    val offeredTools = mutableListOf<Set<String>>()
    var failure: RuntimeException? = null

    val streaming = object : StreamingChatModel {
        override fun doChat(request: ChatRequest, handler: StreamingChatResponseHandler) {
            val response = this@ScriptedModel.doChat(request)
            response.aiMessage().text()?.let(handler::onPartialResponse)
            // Som de ekte modellene: en feil under verktøykallet går til handleren, ikke til den som kalte.
            InternalStreamingChatResponseHandlerUtils.onCompleteResponse(handler, response)
        }
    }

    override fun doChat(request: ChatRequest): ChatResponse {
        requests += request.messages().toList()
        offeredTools += request.toolSpecifications().orEmpty().map { it.name() }.toSet()
        failure?.let { throw it }
        return ChatResponse.builder().aiMessage(replies.removeFirst()).build()
    }
}

class RecordingListener : ReplyListener {
    val tokens = mutableListOf<String>()
    val replies = mutableListOf<String>()
    val errors = mutableListOf<Throwable>()

    override fun onToken(token: String) {
        tokens += token
    }

    override fun onComplete(reply: String) {
        replies += reply
    }

    override fun onError(error: Throwable) {
        errors += error
    }
}
