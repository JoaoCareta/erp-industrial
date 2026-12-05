package erp

import erp.access.domain.TenantAddress
import erp.access.domain.TenantLogin
import erp.access.domain.TenantLogins
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Login por cliente: qual cliente atende o endereço aberto (ADR 0009). */
@Tag("unit")
class TenantLoginsTest {
    private val acme = TenantAddress("acme.example", TenantLogin("Acme", "acme"))
    private val eduk = TenantAddress("erp.example", TenantLogin("Mundo Eduk", "industrial"))

    @Test fun theAddressChoosesItsClientIgnoringCase() {
        assertEquals(acme.login, TenantLogins.resolve("ACME.example", listOf(acme, eduk), 2))
        assertNull(TenantLogins.resolve("outro.example", listOf(acme, eduk), 2))
    }

    @Test fun aSingleClientAnswersAnyAddressButNotWhenAnotherIsSuspended() {
        assertEquals(eduk.login, TenantLogins.resolve("outro.example", listOf(eduk), 1))
        assertEquals(eduk.login, TenantLogins.resolve("outro.example", listOf(eduk.copy(host = null)), 1))
        assertNull(TenantLogins.resolve("outro.example", listOf(eduk), 2))
        assertNull(TenantLogins.resolve("erp.example", emptyList(), 1))
    }

    @Test fun theWebClientIsTheSameInEveryRealm() = assertEquals("erp-web", acme.login.clientId)

    @Test fun theLoginCarriesTheShownNameAndTheRealm() = assertEquals("Mundo Eduk" to "industrial", eduk.login.name to eduk.login.realm)
}
