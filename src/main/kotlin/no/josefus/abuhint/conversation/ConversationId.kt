package no.josefus.abuhint.conversation

enum class Assistant { ABU_HINT, ABDIKVERRULANT, FAMILIEPLANLEGGERN }

/** En samtale tilhører én innlogget bruker og én assistent. Klientens chatId kan være hva som helst og brukes derfor ikke. */
data class ConversationId(val userId: String, val assistant: Assistant) {

    /** Id-en LangChain4j og Pinecone bruker. Assistentnavnet har aldri kolon, så nøkkelen er entydig. */
    val memoryId: String = "${assistant.name}:$userId"

    companion object {
        /** Gir null for minne som ikke er en samtale, for eksempel minnet til en agent. */
        fun fromMemoryId(memoryId: String): ConversationId? =
            Assistant.entries
                .find { memoryId.startsWith("${it.name}:") }
                ?.let { ConversationId(memoryId.substringAfter(':'), it) }
    }
}
