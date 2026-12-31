package no.josefus.abuhint.service

import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage

object ChatMessageUtils {

    /** Teksten som embeddes i langtidsminnet og vises i historikken. */
    fun getMessageText(message: ChatMessage): String =
        when (message) {
            is UserMessage -> message.singleText()
            is AiMessage -> message.text().orEmpty()
            is SystemMessage -> message.text().orEmpty()
            // Verktøyresultater kan inneholde avtalelister fra brukerens telefon, og skal aldri lagres.
            is ToolExecutionResultMessage -> ""
            else -> ""
        }
}