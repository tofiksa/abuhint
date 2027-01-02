package no.josefus.abuhint.controller

import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.security.SignatureException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClientException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.resource.NoResourceFoundException
import java.util.concurrent.TimeoutException

@ControllerAdvice
class GlobalExceptionHandler {

    private val log = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)

    data class ErrorResponse(val error: String, val code: String)

    @ExceptionHandler(
        IllegalArgumentException::class,
        MissingServletRequestParameterException::class,
        MethodArgumentTypeMismatchException::class,
    )
    fun handleBadRequest(ex: Exception): ResponseEntity<ErrorResponse> {
        log.warn("Bad request: {}", ex.message)
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            // Uten fast type kan ikke feilen skrives til klienter som bare godtar text/event-stream.
            .contentType(MediaType.APPLICATION_JSON)
            .body(ErrorResponse(error = ex.message ?: "Invalid request", code = "BAD_REQUEST"))
    }

    // Uten denne fanger handleGeneric ukjente adresser og svarer 500.
    @ExceptionHandler(NoResourceFoundException::class)
    fun handleNotFound(ex: NoResourceFoundException): ResponseEntity<ErrorResponse> {
        log.warn("Not found: {}", ex.message)
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(ErrorResponse(error = "Fant ikke ressursen.", code = "NOT_FOUND"))
    }

    @ExceptionHandler(SignatureException::class)
    fun handleJwtSignature(ex: SignatureException): ResponseEntity<ErrorResponse> {
        log.warn("JWT signature invalid: {}", ex.message)
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .body(ErrorResponse(error = "Ugyldig token-signatur.", code = "INVALID_TOKEN"))
    }

    @ExceptionHandler(ExpiredJwtException::class)
    fun handleJwtExpired(ex: ExpiredJwtException): ResponseEntity<ErrorResponse> {
        log.warn("JWT expired: {}", ex.message)
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .body(ErrorResponse(error = "Token er utløpt.", code = "TOKEN_EXPIRED"))
    }

    @ExceptionHandler(AccessDeniedException::class)
    fun handleAccessDenied(ex: AccessDeniedException): ResponseEntity<ErrorResponse> {
        log.warn("Access denied: {}", ex.message)
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .body(ErrorResponse(error = "Ingen tilgang.", code = "FORBIDDEN"))
    }

    @ExceptionHandler(HttpClientErrorException.TooManyRequests::class)
    fun handleRateLimit(ex: HttpClientErrorException.TooManyRequests): ResponseEntity<ErrorResponse> {
        // Bare feiltypen logges, fordi feilmeldingen fra leverandøren kan gjengi teksten.
        log.warn("Upstream rate limit hit: {}", ex.javaClass.simpleName)
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .body(ErrorResponse(error = "Tjenesten er midlertidig overbelastet. Prøv igjen om litt.", code = "RATE_LIMITED"))
    }

    @ExceptionHandler(HttpClientErrorException::class)
    fun handleHttpClientError(ex: HttpClientErrorException): ResponseEntity<ErrorResponse> {
        log.error("Upstream HTTP error: {} {}", ex.statusCode, ex.javaClass.simpleName)
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body(ErrorResponse(error = "En ekstern tjeneste returnerte en feil. Prøv igjen.", code = "UPSTREAM_ERROR"))
    }

    @ExceptionHandler(TimeoutException::class)
    fun handleTimeout(ex: TimeoutException): ResponseEntity<ErrorResponse> {
        log.error("Request timed out: {}", ex.javaClass.simpleName)
        return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
            .body(ErrorResponse(error = "Forespørselen tok for lang tid. Prøv igjen.", code = "TIMEOUT"))
    }

    @ExceptionHandler(ResourceAccessException::class)
    fun handleResourceAccess(ex: ResourceAccessException): ResponseEntity<ErrorResponse> {
        log.error("Resource access error (network/timeout): {}", ex.javaClass.simpleName)
        return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
            .body(ErrorResponse(error = "Kunne ikke nå en ekstern tjeneste. Prøv igjen.", code = "CONNECTION_ERROR"))
    }

    @ExceptionHandler(RestClientException::class)
    fun handleRestClientError(ex: RestClientException): ResponseEntity<ErrorResponse> {
        log.error("REST client error: {}", ex.javaClass.simpleName)
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body(ErrorResponse(error = "En feil oppstod mot en ekstern tjeneste.", code = "REST_CLIENT_ERROR"))
    }

    @ExceptionHandler(Exception::class)
    fun handleGeneric(ex: Exception): ResponseEntity<ErrorResponse> {
        log.error("Unhandled exception: {}", ex.javaClass.simpleName)
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(ErrorResponse(error = "En uventet feil oppstod. Prøv igjen senere.", code = "INTERNAL_ERROR"))
    }
}
