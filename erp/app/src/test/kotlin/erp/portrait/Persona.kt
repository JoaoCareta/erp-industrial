package erp.portrait

import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.request.RequestPostProcessor

/**
 * Perfis dos retratos, cada um uma conta do `seed/demo` (e do `infra/realm.json`). [NO_GRANT] é um token válido do
 * emissor da demonstração cuja conta não existe no banco: quem entrou no Keycloak e nunca foi cadastrado no ERP.
 * [OPERADOR] (`operador`, Bia) está na equipe da Pintura de Eduk e não tem papel nem regra pessoal.
 */
enum class Persona(val subject: String?) {
    ANONYMOUS(null),
    NO_GRANT("00000000-0000-4000-8000-0000000000ff"),
    OPERADOR("00000000-0000-4000-8000-000000000003"),
    LIDER("00000000-0000-4000-8000-000000000001"),
    REGIONAL("00000000-0000-4000-8000-000000000006"),
    GERENTE_BIRIGUI("00000000-0000-4000-8000-000000000007"),
    ADMIN("00000000-0000-4000-8000-000000000002"),
}

/** O mesmo token de teste do `JourneyTest.principal`; `null` para quem chega sem token. */
fun Persona.auth(): RequestPostProcessor? = subject?.let { id -> jwt().jwt { it.subject(id).issuer(System.getenv("OIDC_ISSUER")) } }
