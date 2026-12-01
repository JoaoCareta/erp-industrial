package erp.access

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

/** Provisions the login in the configured realm. Only the admin-owned correlation attribute can resume a creation. */
@Service
class DirectoryIdentity(
    private val json: ObjectMapper,
    @Value("\${spring.security.oauth2.resourceserver.jwt.issuer-uri}") private val trustedIssuer: String,
    @Value("\${ERP_DIRECTORY_BASE:}") private val base: String,
    @Value("\${ERP_DIRECTORY_CLIENT:erp-directory}") private val clientId: String,
    @Value("\${ERP_DIRECTORY_SECRET:}") private val secret: String
) {
    /** Indicates whether this process received the service configuration. It does not contact the realm. */
    val configured: Boolean get() = base.isNotBlank() && clientId.isNotBlank() && secret.isNotBlank()

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build()
    private val realm get() = segment(trustedIssuer.substringAfterLast("/"))
    private val users get() = base.trimEnd('/') + "/admin/realms/" + realm + "/users"
    private fun segment(value: String) = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
    private fun unavailable(): Nothing = throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Diretório de identidades indisponível")

    private fun exchange(request: HttpRequest.Builder): HttpResponse<String> =
        try {
            http.send(request.timeout(Duration.ofSeconds(8)).build(), HttpResponse.BodyHandlers.ofString())
        } catch (_: IOException) {
            unavailable()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            unavailable()
        }

    private fun send(request: HttpRequest.Builder, accepted: Set<Int>): HttpResponse<String> {
        val response = exchange(request)
        if (response.statusCode() !in accepted) {
            when (response.statusCode()) {
                400 -> throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Cadastro recusado pelo diretório")
                409 -> throw ResponseStatusException(HttpStatus.CONFLICT, "Login em uso")
                else -> unavailable()
            }
        }
        return response
    }

    private fun token(issuer: String): String {
        if (issuer != trustedIssuer || !configured) unavailable()
        val body = "grant_type=client_credentials&client_id=" + segment(clientId) + "&client_secret=" + segment(secret)
        val request = HttpRequest.newBuilder(URI.create(base.trimEnd('/') + "/realms/" + realm + "/protocol/openid-connect/token"))
            .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body))
        val response = exchange(request)
        if (response.statusCode() != 200) unavailable()
        return json.readTree(response.body()).path("access_token").asString("").ifBlank { unavailable() }
    }

    private fun request(url: String, bearer: String) = HttpRequest.newBuilder(URI.create(url))
        .header("Authorization","Bearer " + bearer).header("Content-Type","application/json")

    fun provision(issuer: String, accountId: UUID, login: String, name: String, temporaryPassword: String): String {
        val bearer = token(issuer)
        val user = mapOf("username" to login, "firstName" to name, "enabled" to true,
            "attributes" to mapOf("erpAccountId" to listOf(accountId.toString())),
            "requiredActions" to listOf("UPDATE_PASSWORD"),
            "credentials" to temporaryCredentials(temporaryPassword))
        val result = send(request(users,bearer).POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(user))),setOf(201,409))
        if (result.statusCode() == 201) {
            val subject = result.headers().firstValue("Location").orElse("").substringAfterLast("/")
            return subject.ifBlank { unavailable() }
        }
        val existing = send(request(users + "?exact=true&briefRepresentation=false&username=" + segment(login),bearer).GET(),setOf(200))
        val match = json.readTree(existing.body()).singleOrNull()
        if (match != null && match.path("username").asString("").equals(login,ignoreCase=true) &&
            match.path("attributes").path("erpAccountId").singleOrNull()?.asString("") == accountId.toString()) {
            return match.path("id").asString("").ifBlank { unavailable() }
        }
        throw ResponseStatusException(HttpStatus.CONFLICT, "Login em uso")
    }

    private fun temporaryCredentials(password: String) =
        listOf(mapOf("type" to "password", "value" to password, "temporary" to true))

    /** Keycloak applies these changes together. A temporary credential adds UPDATE_PASSWORD to existing required actions. */
    fun update(issuer: String, subject: String, login: String?, name: String?, temporaryPassword: String? = null) {
        val changes = buildMap<String, Any> {
            if (login != null) put("username", login)
            if (name != null) put("firstName", name)
            if (temporaryPassword != null) put("credentials", temporaryCredentials(temporaryPassword))
        }
        put(issuer, subject, changes, setOf(204))
    }

    fun disable(issuer: String, subject: String) =
        put(issuer,subject,mapOf("enabled" to false),setOf(204,404))

    private fun put(issuer: String, subject: String, changes: Map<String,Any>, statuses: Set<Int>) {
        val bearer = token(issuer)
        send(request(users + "/" + segment(subject),bearer)
            .PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(changes))),statuses)
    }
}
