package erp.shared.web

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain

/** API sem sessão, autenticada por JWT do provedor OIDC; só a prontidão é pública. */
@Configuration
class Security {
    @Bean
    fun filterChain(http: HttpSecurity): SecurityFilterChain = http
        .csrf { it.disable() }
        .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
        .authorizeHttpRequests { it.requestMatchers("/api/ready").permitAll().anyRequest().authenticated() }
        .oauth2ResourceServer { it.jwt(Customizer.withDefaults()) }
        .build()
}
