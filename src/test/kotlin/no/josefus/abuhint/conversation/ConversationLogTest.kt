package no.josefus.abuhint.conversation

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource

@DataJpaTest
@Import(ConversationLog::class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = [
    "spring.datasource.url=jdbc:h2:mem:conversation_log_test;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;INIT=CREATE DOMAIN IF NOT EXISTS TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE",
    "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver",
])
class ConversationLogTest {
    @Autowired lateinit var log: ConversationLog
    @Autowired lateinit var entityManager: EntityManager

    private val aliceAbuHint = ConversationId("alice", Assistant.ABU_HINT)
    private val aliceAbdikverrulant = ConversationId("alice", Assistant.ABDIKVERRULANT)
    private val bobAbuHint = ConversationId("bob", Assistant.ABU_HINT)

    @Test
    fun `samtaleloggen overlever omstart med verktøyresultater i riktig rekkefølge`() {
        val request = ToolExecutionRequest.builder().id("1").name("readPhoneCalendar").arguments("{}").build()
        val messages = listOf(
            UserMessage.from("Hva skjer i dag?"),
            AiMessage.from(request),
            ToolExecutionResultMessage.from(request, "Ingen avtaler"),
            AiMessage.from("Du har fri."),
        )
        messages.forEach { log.append(aliceAbuHint, it) }

        restart()

        assertEquals(messages, log.recentMessages(aliceAbuHint))
    }

    @Test
    fun `loggen er adskilt per bruker og assistent`() {
        log.append(aliceAbuHint, UserMessage.from("Hei Abu-Hint"))
        log.append(aliceAbdikverrulant, UserMessage.from("Hei Abdikverrulant"))

        assertEquals(listOf(UserMessage.from("Hei Abu-Hint")), log.recentMessages(aliceAbuHint))
        assertTrue(log.recentMessages(bobAbuHint).isEmpty())
    }

    @Test
    fun `tømming fjerner loggen og EU-låsen for bare én assistent`() {
        listOf(aliceAbuHint, aliceAbdikverrulant, bobAbuHint).forEach {
            log.append(it, UserMessage.from("Hei"))
            log.lockToEu(it)
        }

        log.clear(aliceAbuHint)
        restart()

        assertTrue(log.recentMessages(aliceAbuHint).isEmpty())
        assertFalse(log.isLockedToEu(aliceAbuHint))
        listOf(aliceAbdikverrulant, bobAbuHint).forEach {
            assertEquals(listOf(UserMessage.from("Hei")), log.recentMessages(it))
            assertTrue(log.isLockedToEu(it))
        }
    }

    @Test
    fun `en samtale uten meldinger og lås kan tømmes`() {
        log.clear(aliceAbuHint)

        assertTrue(log.recentMessages(aliceAbuHint).isEmpty())
    }

    @Test
    fun `EU-låsen overlever omstart og gjelder bare én bruker og assistent`() {
        log.lockToEu(aliceAbuHint)
        log.lockToEu(aliceAbuHint)

        restart()

        assertTrue(log.isLockedToEu(aliceAbuHint))
        assertFalse(log.isLockedToEu(aliceAbdikverrulant))
        assertFalse(log.isLockedToEu(bobAbuHint))
    }

    @Test
    fun `historikken viser brukerens synlige meldinger fra valgte assistenter`() {
        val request = ToolExecutionRequest.builder().id("1").name("getSecretaryTask").arguments("{}").build()
        log.append(aliceAbuHint, UserMessage.from("Hei Abu-Hint"))
        log.append(aliceAbuHint, AiMessage.from(request))
        log.append(aliceAbuHint, ToolExecutionResultMessage.from(request, "{}"))
        log.append(aliceAbuHint, UserMessage.from("$TASK_RESULT_MARKER\nOppgave: Vær"))
        log.append(aliceAbuHint, AiMessage.from("Det blir sol."))
        log.append(aliceAbdikverrulant, UserMessage.from("Hei Abdikverrulant"))
        log.append(bobAbuHint, UserMessage.from("Hemmelig"))

        assertEquals(
            listOf(
                UserMessage.from("Hei Abu-Hint"),
                AiMessage.from("Det blir sol."),
                UserMessage.from("Hei Abdikverrulant"),
            ),
            log.history("alice", Assistant.ABU_HINT, Assistant.ABDIKVERRULANT),
        )
    }

    private fun restart() {
        entityManager.flush()
        entityManager.clear()
    }
}
