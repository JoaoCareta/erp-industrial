package erp.shared.web

import jakarta.servlet.Filter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.AuthenticationManagerResolver
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.jwt.JwtClaimNames
import org.springframework.security.oauth2.jwt.JwtClaimValidator
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.logout.LogoutFilter
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import java.util.concurrent.ConcurrentHashMap

/** Emissores aceitos: os dos clientes ativos, cada um com o endereço das suas chaves. */
fun interface TrustedIssuers {
    /** Endereço das chaves do emissor, ou nulo para emissor desconhecido ou cliente suspenso. */
    fun jwks(issuer: String): String?
}

/**
 * Cada cliente entra pelo próprio realm (plano de login por cliente, fase 1). O emissor do token escolhe o validador,
 * consultado a cada requisição: um cliente suspenso perde o acesso na hora. O validador exige o emissor exato,
 * a audiência `erp-api` e a assinatura das chaves daquele realm.
 */
class TenantAuthentication(private val issuers: TrustedIssuers) : AuthenticationManagerResolver<String> {
    private val managers = ConcurrentHashMap<Pair<String, String>, AuthenticationManager>()

    override fun resolve(issuer: String): AuthenticationManager {
        val jwks = issuers.jwks(issuer) ?: throw InvalidBearerTokenException("Emissor não aceito")
        return managers.computeIfAbsent(issuer to jwks) {
            val decoder = NimbusJwtDecoder.withJwkSetUri(jwks).build()
            decoder.setJwtValidator(
                DelegatingOAuth2TokenValidator(
                    JwtValidators.createDefaultWithIssuer(issuer),
                    JwtClaimValidator<List<String>?>(JwtClaimNames.AUD, ::forErp),
                ),
            )
            ProviderManager(JwtAuthenticationProvider(decoder))
        }
    }

    companion object {
        private const val AUDIENCE = "erp-api"

        /** Só tokens emitidos para a API do ERP; um token sem audiência é recusado. */
        fun forErp(audience: List<String>?): Boolean = audience.orEmpty().contains(AUDIENCE)
    }
}

/**
 * API sem sessão, autenticada por JWT do provedor OIDC; só as [PUBLIC_ROUTES] são abertas.
 * O 401 responde só `Bearer`: o padrão do Spring anexa o endereço de metadados montado com o host interno da API (plano da auditoria, P2.5).
 * O próprio endereço de metadados, que o Spring Security 7 publica antes da autorização e sem opção para desligar, responde
 * o mesmo 401.
 */
@Configuration
class Security {
    @Bean
    fun filterChain(http: HttpSecurity, issuers: TrustedIssuers): SecurityFilterChain = http
        .csrf { it.disable() }
        .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
        .addFilterBefore(refusal(RESOURCE_METADATA), LogoutFilter::class.java)
        .authorizeHttpRequests { requests ->
            PUBLIC_ROUTES.forEach { requests.requestMatchers(it).permitAll() }
            requests.anyRequest().authenticated()
        }
        .oauth2ResourceServer {
            it.authenticationManagerResolver(JwtIssuerAuthenticationManagerResolver(TenantAuthentication(issuers)))
            it.authenticationEntryPoint { _, response, _ -> response.unauthorized() }
        }
        .build()

    private fun refusal(path: String): Filter {
        val refused = PathPatternRequestMatcher.withDefaults().matcher(path)
        return Filter { request, response, chain ->
            if (refused.matches(request as HttpServletRequest)) {
                (response as HttpServletResponse).unauthorized()
            } else {
                chain.doFilter(request, response)
            }
        }
    }

    private fun HttpServletResponse.unauthorized() {
        setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        status = HttpStatus.UNAUTHORIZED.value()
    }

    private companion object {
        const val RESOURCE_METADATA = "/.well-known/oauth-protected-resource/**"
    }
}
