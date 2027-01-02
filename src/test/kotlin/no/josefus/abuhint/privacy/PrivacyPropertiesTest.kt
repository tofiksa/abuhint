package no.josefus.abuhint.privacy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.io.ClassPathResource

/** Leser den ekte `application.yml`, som også er oppsettet i produksjon. */
class PrivacyPropertiesTest {

    @Test
    fun `personvernsjekken er av når ingen har slått den på`() {
        assertEquals(false, properties().enabled)
    }

    @Test
    fun `personvernsjekken slås på med én miljøvariabel`() {
        assertEquals(true, properties("PRIVACY_CHECK_ENABLED" to "true").enabled)
    }

    @Test
    fun `utviklernøkkelen brukes lokalt når egne nøkler mangler`() {
        val properties = properties("AI_SLIPLANE_ABUHINT_DEV" to "dev")

        assertEquals("dev", properties.apiKey)
        assertEquals("dev", properties.calendarApiKey)
    }

    private fun properties(vararg variables: Pair<String, String>): PrivacyProperties {
        val environment = StandardEnvironment()
        // Fjerner maskinens egne miljøvariabler, så testen gir samme svar overalt.
        environment.propertySources.forEach { environment.propertySources.remove(it.name) }
        environment.propertySources.addFirst(MapPropertySource("variabler", variables.toMap()))
        YamlPropertySourceLoader().load("application", ClassPathResource("application.yml"))
            .forEach(environment.propertySources::addLast)
        ConfigurationPropertySources.attach(environment)
        return Binder.get(environment).bind("abuhint.privacy", PrivacyProperties::class.java).get()
    }
}
