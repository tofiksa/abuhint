package no.josefus.abuhint.service

import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationLog
import no.josefus.abuhint.conversation.ConversationTurns
import no.josefus.abuhint.repository.ConcretePineconeChatMemoryStore
import no.josefus.abuhint.secretary.SecretaryTaskService
import org.springframework.stereotype.Service

/** Sletter alt serveren har lagret om samtalen med én assistent. */
@Service
class ConversationClearing(
    private val turns: ConversationTurns,
    private val conversationLog: ConversationLog,
    private val memoryStore: ConcretePineconeChatMemoryStore,
    private val taskService: SecretaryTaskService,
) {
    fun clear(id: ConversationId) = turns.run(id) {
        memoryStore.forget(id.memoryId)
        // Bare Abu-Hint har oppgaver.
        if (id.assistant == Assistant.ABU_HINT) taskService.deleteTasks(id.userId)
        // Loggen bærer EU-låsen og slettes sist, så låsen står hvis noe over feiler.
        conversationLog.clear(id)
    }
}
