package no.josefus.abuhint.secretary

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import no.josefus.abuhint.conversation.TASK_RESULT_MARKER
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "secretary_task")
class SecretaryTaskEntity(
    @Id
    @Column(name = "id", nullable = false)
    val id: UUID = UUID.randomUUID(),

    @Column(name = "user_id", nullable = false, length = 128)
    var userId: String,

    @Column(name = "chat_id", nullable = false, length = 128)
    var chatId: String,

    @Column(name = "title", nullable = false, length = 512)
    var title: String,

    @Column(name = "description", columnDefinition = "TEXT")
    var description: String?,

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    var status: SecretaryTaskStatus,

    @Column(name = "assigned_agent_id", length = 64)
    var assignedAgentId: String?,

    @Column(name = "delegated_brief", columnDefinition = "TEXT")
    var delegatedBrief: String?,

    @Column(name = "result_summary", columnDefinition = "TEXT")
    var resultSummary: String?,

    @Column(name = "error_message", columnDefinition = "TEXT")
    var errorMessage: String?,

    @Column(name = "requires_confirmation", nullable = false)
    var requiresConfirmation: Boolean = false,

    @Column(name = "acceptance_criteria", columnDefinition = "TEXT")
    var acceptanceCriteria: String?,

    @Column(name = "sort_order", nullable = false)
    var sortOrder: Int = 0,

    @Column(name = "list_version", nullable = false)
    var listVersion: Int = 0,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),

    @Column(name = "follow_up_text", columnDefinition = "TEXT")
    var followUpText: String? = null,

    @Column(name = "follow_up_at")
    var followUpAt: Instant? = null,

    /** Skiller en oppgave som mistet svaret sitt, fra en der resultatet kom med i chat-svaret. */
    @Column(name = "follow_up_pending", nullable = false)
    var followUpPending: Boolean = false,
) {
    fun hasResult(): Boolean = !resultSummary.isNullOrBlank() || !errorMessage.isNullOrBlank()

    /** Oppgavesvaret slik sekretæren får det. Begge felt er med, så personvernsjekken ser alt modellen kan lese. */
    fun resultNote(): String = buildString {
        appendLine(TASK_RESULT_MARKER)
        appendLine("Oppgave: $title")
        appendLine("Status: $status")
        if (!resultSummary.isNullOrBlank()) appendLine("Resultat:\n$resultSummary")
        if (!errorMessage.isNullOrBlank()) {
            appendLine("Feil: $errorMessage")
        } else if (status == SecretaryTaskStatus.failed) {
            appendLine("Feil: ukjent feil")
        }
    }.trim()

    /** Oppfølgingssvaret når sekretæren ikke kan formulere det selv. */
    fun fallbackFollowUpText(): String =
        resultSummary?.takeIf { it.isNotBlank() && status != SecretaryTaskStatus.failed } ?: outcomeText()

    /** Sier bare hvordan det gikk, for svar som ikke er sjekket for personlig innhold. */
    fun outcomeText(): String =
        if (status == SecretaryTaskStatus.failed) {
            "Jeg fikk dessverre ikke svar på «$title». Vil du at jeg prøver igjen?"
        } else {
            "«$title» er ferdig."
        }
}
