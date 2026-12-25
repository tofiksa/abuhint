package no.josefus.abuhint.dto

import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Et enkelt innholdselement i en melding")
data class OpenAiCompatibleContentItem(
    @field:Schema(
        description = "Innholdstype. `text` for tekstinnhold, `image_url` for bilde-URL.",
        example = "text",
        allowableValues = ["text", "image_url"],
    )
    val type: String = "text",

    @field:Schema(
        description = "Tekstinnholdet. Brukes når `type` er `text`.",
        example = "Hva er forskjellen mellom Kotlin og Java?",
    )
    val text: String? = null,

    @JsonProperty("image_url")
    @field:Schema(description = "Bilde-URL-detaljer. Brukes når `type` er `image_url`.")
    val imageUrl: ImageUrl? = null,
)

@Schema(description = "Bilde-URL med analysedetalj-nivå")
data class ImageUrl(
    @field:Schema(
        description = "URL til bildet. Kan være http(s)-URL eller base64 data URI.",
        example = "https://example.com/bilde.jpg",
    )
    val url: String,

    @field:Schema(
        description = "Ønsket detaljeringsnivå for bildeanalyse.",
        example = "auto",
        allowableValues = ["auto", "low", "high"],
    )
    val detail: String? = "auto",
)
