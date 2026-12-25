package no.josefus.abuhint.familie

import no.josefus.abuhint.service.chatMemoryKey
import java.util.concurrent.ConcurrentHashMap

/**
 * Maps LangChain4j chat memory id ([chatMemoryKey]) → authenticated user id (JWT subject)
 * for the duration of a Familieplanleggern request.
 *
 * Tool invocations often run on a worker thread where [SecurityContextHolder] is empty; the
 * memory id is still passed via [@ToolMemoryId][dev.langchain4j.agent.tool.ToolMemoryId], so
 * we can resolve OAuth credentials without relying on thread-local security state.
 */
object FamilieUserChatRegistry {
    private val memoryKeyToUserId = ConcurrentHashMap<String, String>()

    fun bind(memoryKey: String, userId: String) {
        memoryKeyToUserId[memoryKey] = userId
    }

    fun unbind(memoryKey: String) {
        memoryKeyToUserId.remove(memoryKey)
    }

    fun userIdFor(memoryKey: String): String? = memoryKeyToUserId[memoryKey]
}
