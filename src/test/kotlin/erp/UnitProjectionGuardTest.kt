package erp

import erp.access.adapters.web.UnitProjectionGuard
import erp.access.api.ScopedProjection
import erp.access.application.AuthorizationService
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.PlantId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerMapping
import java.security.Principal

@Tag("unit")
class UnitProjectionGuardTest {
    private val access = mock(AuthorizationService::class.java)
    private val guard = UnitProjectionGuard(access)
    private val issuer = "https://fixture.example/realms/test"
    private val jwt = Jwt.withTokenValue("fixture").header("alg", "none").issuer(issuer).subject("fixture").build()
    private val actor = Actor(issuer, "fixture")
    private val plant = PlantId("test")

    class Handlers {
        fun raw() = Unit

        @ScopedProjection fun projected() = Unit
    }

    private fun request(segment: String) = MockHttpServletRequest().apply {
        userPrincipal = JwtAuthenticationToken(jwt)
        setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, mapOf("plant" to plant.value))
        setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/units/{plant}/$segment")
    }

    private fun run(
        request: MockHttpServletRequest,
        method: String = "raw",
        response: MockHttpServletResponse = MockHttpServletResponse(),
    ) = guard.preHandle(request, response, HandlerMethod(Handlers(), Handlers::class.java.getMethod(method)))

    @Test fun missingAuthenticationAndUnboundPlantFailBeforeDispatch() {
        for (identity in listOf<Principal?>(null, Principal { "fixture" }, TestingAuthenticationToken("not-a-jwt", "fixture"))) {
            val request = request("dashboard")
            request.userPrincipal = identity
            val response = MockHttpServletResponse()
            assertFalse(run(request, response = response))
            assertEquals(401, response.status)
        }
        for (variables in listOf(null, 42, emptyMap<String, String>(), mapOf("plant" to 42))) {
            val request = request("dashboard")
            request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, variables)
            assertThrows<DomainError.Forbidden> { run(request) }
        }
        verifyNoInteractions(access)
    }

    @Test fun everyUnprojectedModuleUsesTheWholeUnitGuard() {
        val modules = mapOf(
            "production-orders" to "orders", "catalog" to "engineering", "products" to "engineering", "sectors" to "team",
            "costs" to "costs", "dashboard" to "dashboard", "planning" to "planning", "outsourcing" to "outsourcing",
            "purchases" to "purchases", "sales" to "sales", "stock" to "stock",
        )
        for ((segment, module) in modules) {
            assertTrue(run(request("$segment/resource")))
            verify(access).requireUnprojected(actor, plant, module)
            clearInvocations(access)
        }
    }

    @Test fun administrationUsesItsOwnGuardAndUnclassifiedManagedRoutesFailClosed() {
        for (segment in listOf("user-administration", "operational-access")) {
            assertTrue(run(request(segment)))
            verify(access).requireAdmin(actor, plant)
            clearInvocations(access)
        }
        doReturn(true).`when`(access).managed(actor, plant)
        val unknown = request("other/resource")
        assertThrows<DomainError.Forbidden> { run(unknown) }
        unknown.removeAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)
        assertThrows<DomainError.Forbidden> { run(unknown) }
        doReturn(false).`when`(access).managed(actor, plant)
        assertTrue(run(unknown))
    }

    @Test fun explicitProjectionsOwnTheirChecksAndMissingResourcesKeepTheirStatus() {
        assertTrue(run(request("production-orders"), "projected"))
        assertTrue(guard.preHandle(MockHttpServletRequest(), MockHttpServletResponse(), Any()))
        verifyNoInteractions(access)
    }
}
