package no.josefus.abuhint.privacy

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** Av som standard: klientene må kunne tømme en EU-låst samtale før sjekken slås på i produksjon. */
@ConfigurationProperties(prefix = "abuhint.privacy")
data class PrivacyProperties(
    val enabled: Boolean = false,
    val baseUrl: String = "https://inference.sliplane.io/v1",
    val apiKey: String = "",
    val calendarApiKey: String = "",
    val checkModel: String = "sliplane/cheap",
    val chatModel: String = "sliplane/balanced",
    val calendarModel: String = "sliplane/cheap",
    val checkTimeout: Duration = Duration.ofSeconds(10),
    val chatTimeout: Duration = Duration.ofMinutes(2),
)
