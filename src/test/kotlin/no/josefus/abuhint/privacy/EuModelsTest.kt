package no.josefus.abuhint.privacy

import com.sun.net.httpserver.HttpServer
import dev.langchain4j.model.chat.response.ChatResponse
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class EuModelsTest {

    private val calls = LinkedBlockingQueue<Pair<String, String>>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            val model = Regex("\"model\"\\s*:\\s*\"([^\"]+)\"").find(exchange.requestBody.reader().readText())!!
            calls += exchange.requestHeaders.getFirst("Authorization") to model.groupValues[1]
            val body = """{"choices":[{"message":{"role":"assistant","content":"Hei"}}]}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }
    private val properties = PrivacyProperties(
        enabled = true,
        baseUrl = "http://127.0.0.1:${server.address.port}",
        apiKey = "vanlig",
        calendarApiKey = "kalender",
    )
    private val models = EuModelConfiguration(properties).euModels()

    @AfterEach
    fun stopServer() = server.stop(0)

    @Test
    fun `kalenderen har egen nøkkel og den lille modellen`() {
        models.calendar.chat("hei")

        assertEquals("Bearer kalender" to "sliplane/cheap", nextCall())
    }

    @Test
    fun `strømmet kalendersvar bruker samme nøkkel og modell`() {
        models.streamingCalendar.chat("hei", IgnoringHandler)

        assertEquals("Bearer kalender" to "sliplane/cheap", nextCall())
    }

    @Test
    fun `sjekken og låste samtaler bruker den vanlige nøkkelen`() {
        models.classifier.chat("hei")
        assertEquals("Bearer vanlig" to "sliplane/cheap", nextCall())

        models.chat.chat("hei")
        assertEquals("Bearer vanlig" to "sliplane/balanced", nextCall())
    }

    @Test
    fun `appen starter ikke med sjekken på uten begge nøklene`() {
        assertThrows<IllegalArgumentException> { EuModelConfiguration(properties.copy(apiKey = "")).euModels() }
        assertThrows<IllegalArgumentException> { EuModelConfiguration(properties.copy(calendarApiKey = "")).euModels() }
    }

    private fun nextCall() = calls.poll(10, TimeUnit.SECONDS)
}

private object IgnoringHandler : StreamingChatResponseHandler {
    override fun onCompleteResponse(response: ChatResponse) = Unit
    override fun onError(error: Throwable) = Unit
}
