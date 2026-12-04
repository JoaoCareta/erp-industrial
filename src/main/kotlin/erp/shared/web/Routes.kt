package erp.shared.web

/**
 * Rota aberta sem token. O caminho entra também em [PUBLIC_ROUTES], que alimenta o `permitAll` da segurança;
 * `BoundariesTest.everyRouteDeclaresItsAuthorization` confere que as duas listas são a mesma.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class PublicRoute

/** Rota de qualquer conta autenticada, sem ação exigida: só lê dados da própria conta ou do processo. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class SignedInRoute

/** Caminhos abertos sem token; cada um corresponde a um método com [PublicRoute]. */
val PUBLIC_ROUTES = listOf("/api/ready", "/api/tenant")
