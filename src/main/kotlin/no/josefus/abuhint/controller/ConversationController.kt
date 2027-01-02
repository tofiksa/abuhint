package no.josefus.abuhint.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import no.josefus.abuhint.conversation.Assistant
import no.josefus.abuhint.conversation.ConversationId
import no.josefus.abuhint.conversation.ConversationLog
import no.josefus.abuhint.dto.ChatHistoryResponse
import no.josefus.abuhint.service.ConversationClearing
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "Samtaler", description = "Historikk og tømming per assistent")
@RestController
@RequestMapping("/api/conversations")
class ConversationController(
    private val conversationLog: ConversationLog,
    private val conversationClearing: ConversationClearing,
) {
    @Operation(
        summary = "Hent samtalen med en assistent",
        description = "Henter den innloggede brukerens synlige meldinger med paginering.",
    )
    @GetMapping("/{assistant}/messages")
    fun messages(
        @PathVariable assistant: Assistant,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
    ): ResponseEntity<ChatHistoryResponse> =
        chatHistoryResponse(assistant.name, conversationLog.history(authenticatedUserId(), assistant), limit, offset)

    @Operation(
        summary = "Tøm samtalen med en assistent",
        description = "Sletter meldinger, EU-lås og minne. For ABU_HINT slettes også oppgavene. " +
            "Kallet kan trygt gjentas hvis det feiler.",
    )
    @DeleteMapping("/{assistant}")
    fun clear(@PathVariable assistant: Assistant): ResponseEntity<Void> {
        conversationClearing.clear(ConversationId(authenticatedUserId(), assistant))
        return ResponseEntity.noContent().build()
    }
}
