package erp.shared.web

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain

/**
 * API sem sessão, autenticada por JWT do provedor OIDC; só a prontidão é pública. O 401 responde só `Bearer`: o padrão
 * do Spring anexa o endereço de metadados montado com o host interno da API (plano da auditoria, P2.5).
 */
@Configuration
class Security {
    @Bean
    fun filterChain(http: HttpSecurity): SecurityFilterChain = http
        .csrf { it.disable() }
        .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
        .authorizeHttpRequests { it.requestMatchers("/api/ready").permitAll().anyRequest().authenticated() }
        .oauth2ResourceServer {
            it.jwt(Customizer.withDefaults()).authenticationEntryPoint { _, response, _ ->
                response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                response.status = HttpStatus.UNAUTHORIZED.value()
            }
        }
        .build()
}
