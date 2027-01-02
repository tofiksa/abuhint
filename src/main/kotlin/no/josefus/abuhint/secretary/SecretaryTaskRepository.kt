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
    fun findAllByFollowUpPendingTrueAndStatusIn(status: Collection<SecretaryTaskStatus>): List<SecretaryTaskEntity>

    fun findAllByChatIdOrderBySortOrderAsc(chatId: String): List<SecretaryTaskEntity>
    fun findAllByChatIdAndUserIdOrderBySortOrderAsc(chatId: String, userId: String): List<SecretaryTaskEntity>
    fun findByIdAndUserId(id: UUID, userId: String): SecretaryTaskEntity?
    fun findAllByUserId(userId: String): List<SecretaryTaskEntity>

    /** Databasen sletter også kjøringene og vedleggene til oppgavene. */
    @Transactional
    @Modifying
    @Query("DELETE FROM SecretaryTaskEntity t WHERE t.userId = :userId")
    fun deleteAllOf(@Param("userId") userId: String)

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
        SET t.status = 'delegated', t.updatedAt = :now, t.followUpText = NULL, t.followUpAt = NULL,
            t.followUpPending = false
        WHERE t.id = :id AND t.status NOT IN ('delegated', 'running')
        """
    )
    fun markDelegatedIfIdle(@Param("id") id: UUID, @Param("now") now: Instant): Int

    /**
     * Lagrer oppfølgingssvaret bare når det fortsatt gjelder siste forsøk. Oppgaven kan ha blitt delegert på nytt
     * etter [finishedAt], mens sekretæren formulerte svaret.
     */
    @Transactional
    @Modifying
    @Query(
        """
        UPDATE SecretaryTaskEntity t
        SET t.followUpText = :text, t.followUpAt = :at, t.followUpPending = false
        WHERE t.id = :id AND t.status NOT IN ('delegated', 'running', 'waiting_for_confirmation')
        AND NOT EXISTS (SELECT 1 FROM TaskExecutionEntity e WHERE e.taskId = t.id AND e.startedAt > :finishedAt)
        """
    )
    fun saveFollowUp(
        @Param("id") id: UUID,
        @Param("text") text: String,
        @Param("at") at: Instant,
        @Param("finishedAt") finishedAt: Instant,
    )

    /** Resultatet kom med i chat-svaret. Et nytt forsøk som allerede er i gang, venter fortsatt på sitt svar. */
    @Transactional
    @Modifying
    @Query("UPDATE SecretaryTaskEntity t SET t.followUpPending = false WHERE t.id = :id AND t.status IN ('done', 'failed')")
    fun clearFollowUpPending(@Param("id") id: UUID)
}
