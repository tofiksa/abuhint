package no.josefus.abuhint.secretary

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

interface SecretaryTaskRepository : JpaRepository<SecretaryTaskEntity, UUID> {
    fun findAllByStatusIn(status: Collection<SecretaryTaskStatus>): List<SecretaryTaskEntity>

    fun findAllByChatIdOrderBySortOrderAsc(chatId: String): List<SecretaryTaskEntity>
    fun findAllByChatIdAndUserIdOrderBySortOrderAsc(chatId: String, userId: String): List<SecretaryTaskEntity>
    fun findByIdAndUserId(id: UUID, userId: String): SecretaryTaskEntity?

    /**
     * Atomic claim before delegation: only one caller can move a task into [SecretaryTaskStatus.delegated]
     * while it is not already delegated or running. Clears the previous follow-up, which no longer applies.
     *
     * @return rows updated (0 if another delegation already owns the task).
     */
    @Transactional
    @Modifying
    @Query(
        """
        UPDATE SecretaryTaskEntity t
        SET t.status = 'delegated', t.updatedAt = :now, t.followUpText = NULL, t.followUpAt = NULL
        WHERE t.id = :id AND t.status NOT IN ('delegated', 'running')
        """
    )
    fun markDelegatedIfIdle(@Param("id") id: UUID, @Param("now") now: Instant): Int

    /** Oppdaterer bare oppfølgingssvaret, så et nytt forsøk som startet imens ikke får statusen sin overskrevet. */
    @Transactional
    @Modifying
    @Query("UPDATE SecretaryTaskEntity t SET t.followUpText = :text, t.followUpAt = :at WHERE t.id = :id")
    fun saveFollowUp(@Param("id") id: UUID, @Param("text") text: String, @Param("at") at: Instant)
}
