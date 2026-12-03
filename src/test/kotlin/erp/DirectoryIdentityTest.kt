package erp

import com.sun.net.httpserver.HttpServer
import erp.access.adapters.directory.DirectorySettings
import erp.access.adapters.directory.KeycloakDirectory
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.util.UUID

@Tag("unit")
class DirectoryIdentityTest {
    private val DomainError.status get() = when (this) {
        is DomainError.Invalid -> 400
        is DomainError.Conflict -> 409
        is DomainError.Unavailable -> 503
        is DomainError.NotFound -> 404
        is DomainError.Forbidden -> 403
    }

    @Test fun configurationReportsOnlyThePresenceOfServiceCredentials() {
        val mapper = JsonMapper.builder().build()
        val issuer = "https://erp.example/realms/industrial"
        val base = "http://localhost:8080/auth"
        fun configured(url: String, client: String, secret: String) = DirectorySettings(issuer, url, client, secret).configured
        assertTrue(configured(base, "directory", "secret"))
        assertFalse(configured(" ", "directory", "secret"))
        assertFalse(configured(base, " ", "secret"))
        assertFalse(configured(base, "directory", " "))
    }

    @Test fun firstLoginRequiresAPasswordChangeAndRetriesDoNotClaimExistingUsers() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val json = JsonMapper.builder().build()
        val account = UUID.randomUUID()
        val subject = UUID.randomUUID().toString()
        val calls = mutableListOf<String>()
        val updates = mutableListOf<String>()
        var duplicate = false
        var owned = true
        server.createContext("/") { request ->
            val path = request.requestURI.path
            val body = request.requestBody.bufferedReader().readText()
            calls += request.requestMethod + " " + path
            var status = 200
            var reply = ""
            when {
                path.endsWith("/token") -> reply = """{"access_token":"test-session"}"""
                request.requestHeaders.getFirst("Authorization") != "Bearer test-session" -> status = 401
                path.endsWith("/users") && request.requestMethod == "POST" -> {
                    val user = json.readTree(body)
                    val valid = user["credentials"][0]["temporary"].asBoolean() &&
                        user["requiredActions"][0].asString() == "UPDATE_PASSWORD" &&
                        user["attributes"]["erpAccountId"][0].asString() == account.toString()
                    status = if (!valid) {
                        400
                    } else if (duplicate) {
                        409
                    } else {
                        201
                    }
                    if (status == 201) request.responseHeaders.add("Location", "/auth/admin/realms/industrial/users/" + subject)
                }
                path.endsWith("/users") && request.requestMethod == "GET" ->
                    reply = json.writeValueAsString(
                        listOf(
                            mapOf(
                                "id" to subject,
                                "username" to "maria",
                                "attributes" to mapOf("erpAccountId" to listOf(if (owned) account.toString() else "another")),
                            ),
                        ),
                    )
                path.endsWith("/" + subject) && request.requestMethod == "PUT" -> {
                    updates += body
                    status = 204
                }
                else -> status = 404
            }
            val bytes = reply.toByteArray()
            request.sendResponseHeaders(status, if (bytes.isEmpty()) -1L else bytes.size.toLong())
            request.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
        }
        server.start()
        try {
            val issuer = "https://erp.example/realms/industrial"
            val directory =
                KeycloakDirectory(json, DirectorySettings(issuer, "http://127.0.0.1:" + server.address.port + "/auth", "client", "secret"))
            assertEquals(subject, directory.provision(issuer, account, "maria", "Maria", "Temporaria-4567"))
            duplicate = true
            assertEquals(subject, directory.provision(issuer, account, "maria", "Maria", "Temporaria-4567"))
            owned = false
            assertEquals(
                409,
                assertThrows<DomainError> {
                    directory.provision(issuer, account, "maria", "Maria", "Temporaria-4567")
                }.status,
            )
            directory.update(issuer, subject, "maria.p", "Maria P.")
            directory.update(issuer, subject, null, "Maria P.")
            val password = "Temporaria-7890"
            directory.update(issuer, subject, "maria.r", "Maria R.", password)
            directory.update(issuer, subject, null, null, password)
            directory.update(issuer, subject, null, null, email = "maria@fabrica.example")
            directory.update(issuer, subject, null, null, email = "")
            val credential = listOf(mapOf("type" to "password", "value" to password, "temporary" to true))
            val expected = listOf(
                mapOf("firstName" to "Maria P.", "username" to "maria.p"),
                mapOf("firstName" to "Maria P."),
                mapOf("firstName" to "Maria R.", "username" to "maria.r", "credentials" to credential),
                mapOf("credentials" to credential),
                mapOf("email" to "maria@fabrica.example", "emailVerified" to true),
                mapOf("email" to ""),
            )
            assertEquals(expected.map { json.valueToTree<JsonNode>(it) }, updates.map { json.readTree(it) })
            directory.disable(issuer, subject)
            // Remover libera login e e-mail: um novo cadastro pode reusá-los sem conflito no diretório.
            val released = mapOf("enabled" to false, "username" to "removido.$subject", "email" to "")
            assertEquals(json.valueToTree<JsonNode>(released), json.readTree(updates.last()))
            val count = calls.size
            assertThrows<DomainError> { directory.disable("https://elsewhere.example", subject) }
            assertEquals(count, calls.size)
        } finally {
            server.stop(0)
        }
    }

    @Test fun administratorRoleFollowsTheErpAndOnlyTouchesItsOwnRole() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val json = JsonMapper.builder().build()
        val admin = mapOf("id" to "role-id", "name" to "erp-administrador")
        val other = mapOf("id" to "default-id", "name" to "default-roles-industrial")
        val mapped = mutableListOf(other)
        var realmHasRole = true
        val writes = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val body = exchange.requestBody.bufferedReader().readText()
            val (code, reply) = when {
                path.endsWith("/token") -> 200 to """{"access_token":"session"}"""
                exchange.requestMethod == "GET" && path.endsWith("/role-mappings/realm/available") ->
                    200 to json.writeValueAsString(if (realmHasRole && admin !in mapped) listOf(admin) else emptyList())
                exchange.requestMethod == "GET" && path.endsWith("/users/subject/role-mappings/realm") ->
                    200 to
                        json.writeValueAsString(mapped)
                path.endsWith("/users/subject/role-mappings/realm") -> {
                    writes += exchange.requestMethod + " " + body
                    if (exchange.requestMethod == "POST") mapped += admin else mapped -= admin
                    204 to ""
                }
                else -> 404 to ""
            }
            val bytes = reply.toByteArray()
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1L else bytes.size.toLong())
            exchange.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
        }
        server.start()
        try {
            val issuer = "https://erp.example/realms/industrial"
            val directory =
                KeycloakDirectory(json, DirectorySettings(issuer, "http://127.0.0.1:${server.address.port}/auth", "client", "secret"))
            directory.administrator(issuer, "subject", true)
            directory.administrator(issuer, "subject", true)
            assertEquals(listOf(other, admin), mapped)
            directory.administrator(issuer, "subject", false)
            directory.administrator(issuer, "subject", false)
            assertEquals(listOf(other), mapped)
            val role = """[{"id":"role-id","name":"erp-administrador"}]"""
            assertEquals(listOf("POST $role", "DELETE $role"), writes)
            // Um realm sem o papel não foi preparado pelo configurador: o ERP não concede administração sem segundo fator.
            realmHasRole = false
            assertEquals(503, assertThrows<DomainError> { directory.administrator(issuer, "subject", true) }.status)
        } finally {
            server.stop(0)
        }
    }

    @Test fun directoryFailuresKeepTheirMeaningAndNeverAcceptAnUncorrelatedSubject() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val mapper = JsonMapper.builder().build()
        val issuer = "https://test.invalid/realms/industrial"
        val account = UUID.randomUUID()
        var token = """{"access_token":"session"}"""
        var tokenStatus = 200
        var status = 201
        var users = "[]"
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val (code, reply) = when {
                path.endsWith("/token") -> tokenStatus to token
                exchange.requestMethod == "GET" -> 200 to users
                else -> status to ""
            }
            val bytes = reply.toByteArray()
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1L else bytes.size.toLong())
            exchange.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        val directory = KeycloakDirectory(mapper, DirectorySettings(issuer, base, "client", "secret"))
        fun create() = directory.provision(issuer, account, "maria", "Maria", "temporaria-4567")
        fun fails(code: Int, request: () -> Unit) {
            assertEquals(code, assertThrows<DomainError> { request() }.status)
        }
        try {
            // A created user without a Location, and a correlated result missing an id, cannot be bound.
            fails(503) { create() }
            status = 409
            for (result in listOf("[]", "[{},{}]", """[{"username":"outra"}]""", """[{"username":"maria"}]""")) {
                users = result
                fails(409) { create() }
            }
            users = """[{"username":"MARIA","attributes":{"erpAccountId":["$account"]}}]"""
            fails(503) { create() }
            for (code in listOf(400, 409, 403)) {
                status = code
                fails(if (code == 403) 503 else code) { directory.update(issuer, "subject", "maria", "Maria") }
            }
            status = 404
            directory.disable(issuer, "subject")
            for (rejected in listOf(400, 401, 403, 404, 409)) {
                tokenStatus = rejected
                fails(503) { create() }
            }
            tokenStatus = 200
            token = "{}"
            fails(503) { create() }
            fails(503) { KeycloakDirectory(mapper, DirectorySettings(issuer, "", "client", "secret")).disable(issuer, "id") }
            fails(503) { KeycloakDirectory(mapper, DirectorySettings(issuer, base, "client", "")).disable(issuer, "id") }
            Thread.currentThread().interrupt()
            try {
                fails(503) { create() }
                assertTrue(Thread.currentThread().isInterrupted)
            } finally {
                Thread.interrupted()
            }
        } finally {
            server.stop(0)
        }
        fails(503) { create() }
    }
}
