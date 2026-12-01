package erp

import erp.access.Access
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.*
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.method.HandlerMethod
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.HandlerMapping
import java.security.Principal

@Tag("unit")
class UnitProjectionGuardTest {
    private val access=mock(Access::class.java)
    private val guard=UnitProjectionGuard(access)
    private val jwt=Jwt.withTokenValue("fixture").header("alg","none").subject("fixture").build()
    private val plant="test"
    private val response=MockHttpServletResponse()
    class Handlers {
        fun raw() = Unit
        @ScopedProjection fun projected() = Unit
    }
    private fun request(segment:String) = MockHttpServletRequest().apply {
        userPrincipal=JwtAuthenticationToken(jwt)
        setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,mapOf("plant" to plant))
        setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,"/api/units/{plant}/"+segment)
    }
    private fun run(request:MockHttpServletRequest,method:String="raw") =
        guard.preHandle(request,response,HandlerMethod(Handlers(),Handlers::class.java.getMethod(method)))

    @Test fun missingAuthenticationAndUnboundPlantFailBeforeDispatch() {
        for (identity in listOf<Principal?>(null,Principal { "fixture" },TestingAuthenticationToken("not-a-jwt","fixture"))) {
            val request=request("dashboard")
            request.userPrincipal=identity
            assertEquals(401,assertThrows<ResponseStatusException> { run(request) }.statusCode.value())
        }
        for (variables in listOf(null,42,emptyMap<String,String>(),mapOf("plant" to 42))) {
            val request=request("dashboard")
            request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,variables)
            assertEquals(403,assertThrows<ResponseStatusException> { run(request) }.statusCode.value())
        }
        verifyNoInteractions(access)
    }

    @Test fun everyUnprojectedModuleUsesTheWholeUnitGuard() {
        val modules=mapOf("production-orders" to "orders","catalog" to "engineering","products" to "engineering","sectors" to "team",
            "costs" to "costs","dashboard" to "dashboard","planning" to "planning","outsourcing" to "outsourcing",
            "purchases" to "purchases","sales" to "sales","stock" to "stock")
        for ((segment,module) in modules) {
            assertTrue(run(request(segment+"/resource")))
            verify(access).requireUnprojected(jwt,plant,module)
            clearInvocations(access)
        }
    }

    @Test fun administrationUsesItsOwnGuardAndUnclassifiedManagedRoutesFailClosed() {
        for (segment in listOf("user-administration","operational-access")) {
            val request=request(segment)
            assertTrue(run(request))
            verify(access).requireAdmin(jwt,plant)
            clearInvocations(access)
        }
        doReturn(true).`when`(access).managed(jwt,plant)
        val unknown=request("other/resource")
        assertEquals(403,assertThrows<ResponseStatusException> { run(unknown) }.statusCode.value())
        unknown.removeAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)
        assertEquals(403,assertThrows<ResponseStatusException> { run(unknown) }.statusCode.value())
        doReturn(false).`when`(access).managed(jwt,plant)
        assertTrue(run(unknown))
    }

    @Test fun explicitProjectionsOwnTheirChecksAndMissingResourcesKeepTheirStatus() {
        assertTrue(run(request("production-orders"),"projected"))
        assertTrue(guard.preHandle(MockHttpServletRequest(),response,Any()))
        verifyNoInteractions(access)
    }
}
