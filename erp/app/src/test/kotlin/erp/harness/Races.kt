package erp.harness

/**
 * As rotas de comando que um teste `@Tag("concurrency")` faz correr juntas, escritas como no `openapi.json`
 * (`PUT /api/units/{plant}/sales/{id}`). O `scripts/inventory.py` exige uma para cada rota de comando (ADR 0010).
 */
@Target(AnnotationTarget.FUNCTION)
annotation class Races(vararg val routes: String)
