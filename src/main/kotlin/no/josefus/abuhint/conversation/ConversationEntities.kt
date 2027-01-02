package no.josefus.abuhint.conversation

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

@Entity
@Table(name = "conversation_message")
class ConversationMessageEntity(
    @Column(name = "user_id", nullable = false, length = 128)
    val userId: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val assistant: Assistant,

    @Column(nullable = false, columnDefinition = "TEXT")
    val message: String,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,
)

/** Raden finnes bare når samtalen er låst til EU. */
@Entity
@Table(name = "conversation_lock")
class ConversationLockEntity(
    @Id
    @Column(name = "memory_id", length = 160)
    val memoryId: String,

    @Column(name = "locked_at", nullable = false)
    val lockedAt: Instant = Instant.now(),
)

interface ConversationMessageRepository : JpaRepository<ConversationMessageEntity, Long> {
    fun findTop100ByUserIdAndAssistantOrderByIdDesc(userId: String, assistant: Assistant): List<ConversationMessageEntity>

    fun findAllByUserIdAndAssistantInOrderById(userId: String, assistants: Collection<Assistant>): List<ConversationMessageEntity>

    // Én setning i databasen – ellers ville hver melding blitt hentet og slettet for seg.
    @Modifying
    @Query("delete from ConversationMessageEntity m where m.userId = :userId and m.assistant = :assistant")
    fun deleteAllOf(userId: String, assistant: Assistant)
}

interface ConversationLockRepository : JpaRepository<ConversationLockEntity, String>
