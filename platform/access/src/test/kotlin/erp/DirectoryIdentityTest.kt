package erp

import com.sun.net.httpserver.HttpServer
import erp.access.adapters.OwnInstallation
import erp.access.adapters.directory.DirectorySettings
import erp.access.adapters.directory.KeycloakDirectory
import erp.access.application.TenantRepository
import erp.access.domain.TenantAddress
import erp.access.domain.TenantRealm
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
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

    private fun tenants(realm: (String) -> TenantRealm?) = object : TenantRepository {
        override fun realm(issuer: String) = realm(issuer)

        override fun addresses() = emptyList<TenantAddress>()

        override fun count() = 1
    }

    /** Um cliente só: o do emissor informado, com o realm do fim do endereço. */
    private fun realmOf(issuer: String) = tenants {
        if (it == issuer) TenantRealm(GroupId("mundo-eduk"), it.substringAfterLast("/"), "erp-directory") else null
    }

    @Test fun eachClientIsAdministeredInItsOwnRealmWithItsOwnSecret(@TempDir secrets: Path) {
        // Login por cliente, fase 2: o realm sai do emissor da conta e o segredo, do arquivo do grupo dela.
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val calls = mutableListOf<String>()
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            calls += exchange.requestMethod + " " + exchange.requestURI.path + " " + body
            val token = exchange.requestURI.path.endsWith("/token")
            val reply = if (token) """{"access_token":"b-session"}""".toByteArray() else ByteArray(0)
            exchange.sendResponseHeaders(if (token) 200 else 204, if (reply.isEmpty()) -1L else reply.size.toLong())
            exchange.responseBody.use { if (reply.isNotEmpty()) it.write(reply) }
        }
        server.start()
        try {
            val original = "https://erp.example/realms/industrial"
            val clientB = "https://b.example/auth/realms/cliente-b"
            Files.writeString(secrets.resolve("grupo-b.secret"), "segredo-b")
            val tenants = tenants {
                when (it) {
                    clientB -> TenantRealm(GroupId("grupo-b"), "cliente-b", "erp-directory-b")
                    original -> TenantRealm(GroupId("mundo-eduk"), "industrial", "erp-directory")
                    else -> null
                }
            }
            val base = "http://127.0.0.1:${server.address.port}/auth"
            val directory = KeycloakDirectory(
                JsonMapper.builder().build(),
                DirectorySettings(OwnInstallation(original), base, "client", "secret", secrets.toString()),
                tenants,
            )
            directory.disable(clientB, "pessoa-b")
            assertEquals(
                listOf(
                    "POST /auth/realms/cliente-b/protocol/openid-connect/token " +
                        "grant_type=client_credentials&client_id=erp-directory-b&client_secret=segredo-b",
                    "PUT /auth/admin/realms/cliente-b/users/pessoa-b",
                ),
                calls.map { it.substringBefore(" {") },
            )
            // Emissor sem cliente ativo, ou cliente sem segredo: nada chega ao diretório.
            calls.clear()
            assertEquals(503, assertThrows<DomainError> { directory.disable("https://c.example/realms/c", "x") }.status)
            Files.delete(secrets.resolve("grupo-b.secret"))
            assertEquals(503, assertThrows<DomainError> { directory.disable(clientB, "pessoa-b") }.status)
            assertTrue(calls.isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test fun configurationReportsOnlyThePresenceOfServiceCredentials() {
        val mapper = JsonMapper.builder().build()
        val issuer = "https://erp.example/realms/industrial"
        val base = "http://localhost:8080/auth"
        fun configured(url: String, client: String, secret: String) =
            DirectorySettings(OwnInstallation(issuer), url, client, secret).configured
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
                KeycloakDirectory(
                    json,
                    DirectorySettings(OwnInstallation(issuer), "http://127.0.0.1:" + server.address.port + "/auth", "client", "secret"),
                    realmOf(issuer),
                )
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

    /**
     * Dia na fábrica A1-13: o 409 do diretório diz se é o login ou o e-mail que já é de outra conta. Na criação, a busca
     * pelo login decide (nenhum igual: foi o e-mail); na edição, a mensagem do diretório, quando cita um só dos dois.
     */
    @Test fun aConflictSaysWhetherTheLoginOrTheEmailIsTaken() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val issuer = "https://test.invalid/realms/industrial"
        var users = "[]"
        var conflict = ""
        server.createContext("/") { exchange ->
            val (code, reply) = when {
                exchange.requestURI.path.endsWith("/token") -> 200 to """{"access_token":"session"}"""
                exchange.requestMethod == "GET" -> 200 to users
                else -> 409 to conflict
            }
            val bytes = reply.toByteArray()
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1L else bytes.size.toLong())
            exchange.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        val settings = DirectorySettings(OwnInstallation(issuer), base, "client", "secret")
        val directory = KeycloakDirectory(JsonMapper.builder().build(), settings, realmOf(issuer))

        fun refusal(request: () -> Unit) = assertThrows<DomainError.Conflict> { request() }.message
        try {
            assertEquals(
                "E-mail em uso",
                refusal {
                    directory.provision(issuer, UUID.randomUUID(), "carla", "Carla", "temporaria-4567", "c@x.example")
                },
            )
            users = """[{"username":"admin","attributes":{}}]"""
            assertEquals("Login em uso", refusal { directory.provision(issuer, UUID.randomUUID(), "admin", "Carla", "temporaria-4567") })
            val replies = mapOf(
                """{"errorMessage":"User exists with same email"}""" to "E-mail em uso",
                """{"field":"email","errorMessage":"emailExistsMessage","params":["email","username@x.example"]}""" to "E-mail em uso",
                """{"errorMessage":"User exists with same username"}""" to "Login em uso",
                """{"errors":[{"field":"username","errorMessage":"usernameExistsMessage"}]}""" to "Login em uso",
                """{"errorMessage":"User exists with same username or email"}""" to "Login ou e-mail em uso",
                "<html>conflito</html>" to "Login ou e-mail em uso",
                "" to "Login ou e-mail em uso",
            )
            for ((reply, message) in replies) {
                conflict = reply
                assertEquals(message, refusal { directory.update(issuer, "subject", "paulo", "Paulo", email = "c@x.example") }, reply)
            }
        } finally {
            server.stop(0)
        }
    }

    /** Achado 4 do manual: o diretório guarda as últimas senhas e recusa a repetida; o administrador precisa saber por quê. */
    @Test fun aReusedPasswordIsNamedInTheRefusal() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val issuer = "https://test.invalid/realms/industrial"
        var refusal = ""
        server.createContext("/") { exchange ->
            exchange.requestBody.readAllBytes()
            val token = exchange.requestURI.path.endsWith("/token")
            val bytes = (if (token) """{"access_token":"session"}""" else refusal).toByteArray()
            exchange.sendResponseHeaders(if (token) 200 else 400, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val settings = DirectorySettings(OwnInstallation(issuer), "http://127.0.0.1:${server.address.port}", "client", "secret")
        val directory = KeycloakDirectory(JsonMapper.builder().build(), settings, realmOf(issuer))
        fun message() = assertThrows<DomainError.Invalid> {
            directory.update(issuer, "subject", "paulo", "Paulo", "temporaria-4567")
        }.message
        try {
            refusal = """{"error":"invalidPasswordHistoryMessage",""" +
                """"error_description":"Invalid password: must not be equal to any of last 3 passwords."}"""
            assertEquals("Esta senha já foi usada por esta pessoa. Escolha outra senha temporária", message())
            refusal = """{"error":"invalidPasswordMinLengthMessage"}"""
            assertEquals("Cadastro recusado pelo diretório", message())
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
        val directory = KeycloakDirectory(mapper, DirectorySettings(OwnInstallation(issuer), base, "client", "secret"), realmOf(issuer))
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
            fails(503) {
                KeycloakDirectory(
                    mapper,
                    DirectorySettings(OwnInstallation(issuer), "", "client", "secret"),
                    realmOf(issuer),
                ).disable(issuer, "id")
            }
            fails(503) {
                KeycloakDirectory(
                    mapper,
                    DirectorySettings(OwnInstallation(issuer), base, "client", ""),
                    realmOf(issuer),
                ).disable(issuer, "id")
            }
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
