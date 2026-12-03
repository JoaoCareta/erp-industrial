package erp.access.adapters.directory

import erp.access.application.DirectoryIdentity
import erp.access.application.TenantRealm
import erp.access.application.TenantRepository
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.web.DirectoryStatus
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_CONFLICT
import java.net.HttpURLConnection.HTTP_CREATED
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_NO_CONTENT
import java.net.HttpURLConnection.HTTP_OK
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID

private val TIMEOUT: Duration = Duration.ofSeconds(8)

/**
 * Configuração do cliente de serviço do diretório. O cliente da instalação original usa `ERP_DIRECTORY_SECRET`; cada
 * cliente novo tem o segredo do seu realm em `ERP_DIRECTORY_SECRETS/<grupo>.secret` (modo 600). Um segredo vazado
 * alcança um realm só.
 */
@Component
class DirectorySettings(
    @param:Value("\${OIDC_ISSUER:}") val trustedIssuer: String,
    @param:Value("\${ERP_DIRECTORY_BASE:}") val base: String,
    @param:Value("\${ERP_DIRECTORY_CLIENT:erp-directory}") val clientId: String,
    @param:Value("\${ERP_DIRECTORY_SECRET:}") val secret: String,
    @param:Value("\${ERP_DIRECTORY_SECRETS:}") val secrets: String = "",
) : DirectoryStatus {
    /** Indica se o processo recebeu a configuração do serviço; não contata o diretório. */
    override val configured: Boolean get() = base.isNotBlank() && clientId.isNotBlank() && secret.isNotBlank()

    /** Segredo do diretório no realm do cliente, ou nulo sem configuração para ele. */
    fun secretFor(issuer: String, group: GroupId): String? {
        val file = secrets.takeIf { it.isNotBlank() }?.let { Path.of(it, group.value + ".secret") }
        if (file != null && Files.isRegularFile(file)) return Files.readString(file).trim().ifBlank { null }
        return secret.takeIf { issuer == trustedIssuer && it.isNotBlank() }
    }
}

/** Provisiona logins no realm do emissor. Só o atributo de correlação, mantido pelo administrador, retoma uma criação. */
@Component
class KeycloakDirectory(private val json: ObjectMapper, private val settings: DirectorySettings, private val tenants: TenantRepository) :
    DirectoryIdentity {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build()
    private val base get() = settings.base.trimEnd('/')

    /** O realm sai do emissor da conta: cada cliente administra só os logins do próprio realm. */
    private fun users(issuer: String) = "$base/admin/realms/" + segment(realmOf(issuer).realm) + "/users"

    private fun realmOf(issuer: String): TenantRealm = tenants.realm(issuer) ?: unavailable()

    private fun segment(value: String) = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    private fun unavailable(): Nothing = throw DomainError.Unavailable("Diretório de identidades indisponível")

    private fun exchange(request: HttpRequest.Builder): HttpResponse<String> = try {
        http.send(request.timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofString())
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
                HTTP_BAD_REQUEST -> throw DomainError.Invalid("Cadastro recusado pelo diretório")
                HTTP_CONFLICT -> throw DomainError.Conflict(IN_USE)
                else -> unavailable()
            }
        }
        return response
    }

    private fun token(issuer: String): String {
        val tenant = realmOf(issuer)
        val secret = settings.secretFor(issuer, tenant.group)
        if (base.isBlank() || secret == null) unavailable()
        val client = if (issuer == settings.trustedIssuer) settings.clientId else tenant.directoryClient
        val body = "grant_type=client_credentials&client_id=" + segment(client) + "&client_secret=" + segment(secret)
        val realm = segment(tenant.realm)
        val request = HttpRequest.newBuilder(URI.create("$base/realms/$realm/protocol/openid-connect/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        val response = exchange(request)
        if (response.statusCode() != HTTP_OK) unavailable()
        return json.readTree(response.body()).path("access_token").asString("").ifBlank { unavailable() }
    }

    private fun request(url: String, bearer: String) = HttpRequest.newBuilder(URI.create(url))
        .header("Authorization", "Bearer $bearer")
        .header("Content-Type", "application/json")

    override fun provision(
        issuer: String,
        accountId: UUID,
        login: String,
        name: String,
        temporaryPassword: String,
        email: String?,
    ): String {
        val bearer = token(issuer)
        val user = emailChange(email) + mapOf(
            "username" to login,
            "firstName" to name,
            "enabled" to true,
            "attributes" to mapOf("erpAccountId" to listOf(accountId.toString())),
            "requiredActions" to listOf("UPDATE_PASSWORD"),
            "credentials" to temporaryCredentials(temporaryPassword),
        )
        val body = HttpRequest.BodyPublishers.ofString(json.writeValueAsString(user))
        val result = send(request(users(issuer), bearer).POST(body), setOf(HTTP_CREATED, HTTP_CONFLICT))
        if (result.statusCode() == HTTP_CREATED) {
            return result.headers().firstValue("Location").orElse("").substringAfterLast("/").ifBlank { unavailable() }
        }
        val existing =
            send(request(users(issuer) + "?exact=true&briefRepresentation=false&username=" + segment(login), bearer).GET(), setOf(HTTP_OK))
        val match = json.readTree(existing.body()).singleOrNull()
        if (match != null && match.path("username").asString("").equals(login, ignoreCase = true) &&
            match.path("attributes").path("erpAccountId").singleOrNull()?.asString("") == accountId.toString()
        ) {
            return match.path("id").asString("").ifBlank { unavailable() }
        }
        throw DomainError.Conflict(IN_USE)
    }

    private fun temporaryCredentials(password: String) = listOf(mapOf("type" to "password", "value" to password, "temporary" to true))

    /** O diretório aplica as mudanças juntas. Uma credencial temporária acrescenta UPDATE_PASSWORD às ações exigidas. */
    override fun update(issuer: String, subject: String, login: String?, name: String?, temporaryPassword: String?, email: String?) {
        val changes = buildMap<String, Any> {
            putAll(emailChange(email))
            if (login != null) put("username", login)
            if (name != null) put("firstName", name)
            if (temporaryPassword != null) put("credentials", temporaryCredentials(temporaryPassword))
        }
        put(issuer, subject, changes, setOf(HTTP_NO_CONTENT))
    }

    /** O administrador digitou o e-mail, então ele vale como confirmado: é para ele que vai o link de "Esqueceu sua senha?". */
    private fun emailChange(email: String?): Map<String, Any> = when {
        email == null -> emptyMap()
        email.isEmpty() -> mapOf("email" to "")
        else -> mapOf("email" to email, "emailVerified" to true)
    }

    /** Desativa o login e libera usuário e e-mail para um novo cadastro; o id do diretório continua ligado à ficha removida. */
    override fun disable(issuer: String, subject: String) = put(
        issuer,
        subject,
        mapOf("enabled" to false, "username" to "removido.$subject", "email" to ""),
        setOf(HTTP_NO_CONTENT, HTTP_NOT_FOUND),
    )

    private fun put(issuer: String, subject: String, changes: Map<String, Any>, statuses: Set<Int>) {
        val bearer = token(issuer)
        send(
            request(
                users(issuer) + "/" + segment(subject),
                bearer,
            ).PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(changes))),
            statuses,
        )
    }
}

private const val IN_USE = "Login ou e-mail em uso"
