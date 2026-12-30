package erp.harness

import com.tngtech.archunit.core.importer.ClassFileImporter
import erp.BoundariesTest
import erp.MigrationLayoutTest
import erp.PermissionKeysTest
import erp.TableOwnershipTest
import erp.access.application.AdministrationFixture
import erp.access.domain.AuditAction
import erp.costs.api.ContractFixture
import erp.costs.api.CycleBackFixture
import erp.costs.api.ProvidedFixture
import erp.costs.application.OwnUseFixture
import erp.dashboard.adapters.web.DirectReadFixture
import erp.dashboard.application.UngatedPanelFixture
import erp.stock.adapters.persistence.JdbcLoopFixture
import erp.stock.application.ContractUseFixture
import erp.stock.application.CycleFixture
import erp.stock.application.FactoryWriteFixture
import erp.stock.application.JdbcFixture
import erp.stock.application.LeakFixture
import erp.stock.application.LoopFixture
import erp.stock.application.RouteFixture
import erp.stock.application.StockOperation
import erp.stock.domain.LibraryFixture
import erp.stock.domain.LooseOperationFixture
import erp.stock.domain.OperationFixture
import erp.stock.domain.TransactionalFixture
import erp.stock.domain.UnkeyedFixture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.ObjectMapper
import java.io.File

/**
 * Prova negativa de cada regra do harness: a regra recebe um exemplo ruim e precisa reprová-lo, citando o exemplo. Uma
 * regra que passa calada sobre o que deveria barrar (filtro errado, pacote que mudou) aparece aqui, não em produção.
 * As classes `*Fixture` ficam em `src/test`, fora da varredura do código real (`DoNotIncludeTests`).
 */
@Tag("architecture")
class HarnessSelfTest {
    @TempDir lateinit var dir: File

    private fun classes(vararg types: Class<*>) = ClassFileImporter().importClasses(types.toList())

    private fun file(name: String, text: String) = dir.resolve(name).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    private fun assertCites(example: String, violations: List<String>) =
        assertTrue(violations.any { example in it }, "A regra não citou $example: $violations")

    @Test fun contextsSeeEachOtherOnlyThroughTheirApi() =
        assertCites("LeakFixture", BoundariesTest.contextsSeeEachOtherOnlyThroughTheirApi(classes(LeakFixture::class.java)))

    @Test fun contextsHaveNoCycles() = assertCites(
        "CycleBackFixture",
        BoundariesTest.contextsHaveNoCycles(classes(CycleFixture::class.java, CycleBackFixture::class.java)),
    )

    /** Cada camada entra com uma classe: a regra reprova quando o `that()` de uma camada não acha nenhuma (`failOnEmptyShould`). */
    @Test fun layersPointInward() {
        val violations = BoundariesTest.layersPointInward(
            classes(TransactionalFixture::class.java, LibraryFixture::class.java, LeakFixture::class.java, CycleBackFixture::class.java),
        )
        listOf("TransactionalFixture", "JsonInclude", "ImageIO").forEach { assertCites(it, violations) }
    }

    @Test fun transactionsBelongToUseCases() =
        assertCites("TransactionalFixture", BoundariesTest.transactionsBelongToUseCases(classes(TransactionalFixture::class.java)))

    @Test fun sqlStaysInPersistenceAdapters() =
        assertCites("JdbcFixture", BoundariesTest.sqlStaysInPersistenceAdapters(classes(JdbcFixture::class.java)))

    @Test fun httpStaysInWebAdapters() = assertCites(
        "RouteFixture",
        BoundariesTest.httpStaysInWebAdapters(classes(RouteFixture::class.java)),
    )

    @Test fun enumsCarryAStableKey() = assertCites(
        "UnkeyedFixture",
        BoundariesTest.enumsCarryAStableKey(classes(UnkeyedFixture::class.java)),
    )

    @Test fun auditedKeysBelongToOneContext() = assertEquals(
        setOf(
            "production.release declarada em stock",
            "account.create declarada em stock",
            "erp.stock.domain.LooseOperationFixture não é enum",
            "account.create repetida",
            "stock.reverse repetida",
        ),
        BoundariesTest.auditedKeysBelongToOneContext(
            classes(
                OperationFixture::class.java,
                LooseOperationFixture::class.java,
                StockOperation::class.java,
                AuditAction::class.java,
            ),
        ).toSet(),
    )

    @Test fun routesReceiveEnumKeysAsText() =
        assertCites("RouteFixture", BoundariesTest.routesReceiveEnumKeysAsText(classes(RouteFixture::class.java)))

    @Test fun panelReadsWaitForASlot() =
        assertCites("UngatedPanelFixture", BoundariesTest.panelReadsWaitForASlot(classes(UngatedPanelFixture::class.java)))

    @Test fun panelControllersReadThroughServices() = assertCites(
        "DirectReadFixture chama PlanningFortnight",
        BoundariesTest.panelControllersReadThroughServices(classes(DirectReadFixture::class.java)),
    )

    @Test fun administrationCommandsCloseThroughTheGate() = assertCites(
        "UngatedAdministrationService",
        BoundariesTest.administrationCommandsCloseThroughTheGate(classes(AdministrationFixture.UngatedAdministrationService::class.java)),
    )

    @Test fun onlyTheGatePublishesAccessFacts() = assertCites(
        "PublisherFixture",
        BoundariesTest.onlyTheGatePublishesAccessFacts(classes(AdministrationFixture.PublisherFixture::class.java)),
    )

    /** As duas portas de gravação reprovam, cada uma pelo seu nome. */
    @Test fun onlyTheAccessWritesTheFactory() {
        val violations = BoundariesTest.onlyTheAccessWritesTheFactory(classes(FactoryWriteFixture::class.java))
        listOf("SectorRegistry", "ScheduleRegistry").forEach { port ->
            assertTrue(violations.any { "FactoryWriteFixture" in it && port in it }, "A regra não citou $port: $violations")
        }
    }

    @Test fun everyRouteDeclaresItsAuthorization() {
        val violations = BoundariesTest.everyRouteDeclaresItsAuthorization(classes(RouteFixture::class.java))
        assertCites("RouteFixture.list", violations)
        assertCites("RouteFixture.informed", violations)
        assertTrue(violations.none { "gated" in it }, "A autorização dentro de uma lambda não foi vista: $violations")
    }

    @Test fun unitRoutesDeclareTheirModule() =
        assertCites("RouteFixture", BoundariesTest.unitRoutesDeclareTheirModule(classes(RouteFixture::class.java)))

    @Test fun plantTravelsAsPlantId() {
        val text = "fun load(plant: String) = plant\ndata class PlantUnit(val id: String)\nfun publish(actor: String) = actor\n"
        val violations = BoundariesTest.plantTravelsAsPlantId(listOf(file("PlantFixture.kt", text)))
        assertCites("PlantFixture.kt:1", violations)
        assertCites("PlantFixture.kt: PlantUnit.id é String", violations)
        assertCites("PlantFixture.kt: fun publish(actor: String)", violations)
    }

    @Test fun screenTextStaysOutOfTheBack() {
        val text = """
            package erp.costs.domain

            /** Um rótulo " (Removido)" citado no KDoc não conta. */
            val cap = "até R$ 1 bilhão"
            val rate = "${'$'}{points}% do preço"
            val lane = "Concluído"
            val path = "lance em Estoque › Peças"
            val sectors = names.joinToString(", ")
            val link = "https://example.com/a%20b"
            val field = Shown.Plain("Quantidade")
            val name = Shown.Plain(product.name)
        """.trimIndent()
        assertEquals(
            listOf(
                "ScreenFixture.kt: \"até R$ 1 bilhão\"",
                "ScreenFixture.kt: \"${'$'}{points}% do preço\"",
                "ScreenFixture.kt: \"Concluído\"",
                "ScreenFixture.kt: \"lance em Estoque › Peças\"",
                "ScreenFixture.kt: val field = Shown.Plain(\"Quantidade\")",
                "ScreenFixture.kt: val sectors = names.joinToString(\", \")",
            ),
            BoundariesTest.screenTextStaysOutOfTheBack(listOf(file("ScreenFixture.kt", text))),
        )
    }

    @Test fun moneyTravelsTypedInContracts() {
        val text = "data class Terms(val price: BigDecimal?, val commission: Long?, val unitCost: String, val quantity: Long)\n"
        val violations = BoundariesTest.moneyTravelsTypedInContracts(listOf(file("erp/costs-api/src/main/kotlin/Terms.kt", text)))
        assertEquals(listOf("Terms.kt: ${text.trim()}"), violations)
        val domain = file("erp/costs/src/main/kotlin/T.kt", "package erp.costs.domain\n\n$text")
        assertEquals(listOf("T.kt: ${text.trim()}"), BoundariesTest.moneyTravelsTypedInContracts(listOf(domain)))
        // No domínio, o custo unitário da conta intermediária é BigDecimal; o corpo de requisição traz o texto digitado.
        val valuation = "package erp.costs.domain\n\ndata class Valuation(\n    val adjustment: String,\n    val labor: String?,\n" +
            "    val unitCost: BigDecimal,\n)\n\ndata class Typed(\n    val unitCost: String,\n    val fixedFee: String = \"0\",\n)\n"
        val web = "package erp.costs.adapters.web\n\nfun estimate(@RequestBody input: Typed) = input\n"
        assertEquals(
            listOf("Valuation.kt: val adjustment: String,", "Valuation.kt: val labor: String?,"),
            BoundariesTest.moneyTravelsTypedInContracts(
                listOf(file("erp/costs/src/main/kotlin/Valuation.kt", valuation), file("erp/costs/src/main/kotlin/Web.kt", web)),
            ),
        )
        val result = "interface Prices {\n    fun referencePrice(product: UUID): BigDecimal?\n" +
            "    fun unitCosts(ids: Set<UUID>): Map<UUID, UnitCost>\n}\n"
        assertEquals(
            listOf("Prices.kt: fun referencePrice(product: UUID): BigDecimal?"),
            BoundariesTest.moneyTravelsTypedInContracts(listOf(file("erp/costs-api/src/main/kotlin/Prices.kt", result))),
        )
        val response = "package erp.sales.application\n\ndata class Terms(val price: String?, val fixed: Long?)\n" +
            "fun close(totalCost: String?) = 1\n"
        assertEquals(
            listOf("Terms.kt: data class Terms(val price: String?, val fixed: Long?)"),
            BoundariesTest.moneyTravelsTypedInContracts(listOf(file("erp/sales/src/main/kotlin/Terms.kt", response))),
        )
    }

    /** Volta ao 10/10, 9.4: no contrato, nenhum `BigDecimal` (nem dentro de um genérico) e nenhuma quantidade em texto. */
    @Test fun decimalsTravelTypedInContracts() {
        val text = "data class Requirement(val perKit: BigDecimal)\n" +
            "data class Release(val quantity: String?, val unitCode: String)\n" +
            "fun interface Costs {\n    fun unitCosts(ids: Set<UUID>): Map<UUID, BigDecimal>\n}\n" +
            "data class Window(val stageMinutes: Map<String, Quantity>, val available: Quantity, val costs: Map<UUID, UnitCost>)\n"
        val violations = listOf(
            "Line.kt: data class Requirement(val perKit: BigDecimal)",
            "Line.kt: data class Release(val quantity: String?, val unitCode: String)",
            "Line.kt: fun unitCosts(ids: Set<UUID>): Map<UUID, BigDecimal>",
        )
        assertEquals(violations, BoundariesTest.decimalsTravelTypedInContracts(listOf(file("erp/stock-api/src/main/kotlin/Line.kt", text))))
        // Dentro do módulo, fora do contrato, a conta continua em BigDecimal.
        val inside = listOf(file("erp/stock/src/main/kotlin/Line.kt", text))
        assertEquals(emptyList<String>(), BoundariesTest.decimalsTravelTypedInContracts(inside))
    }

    @Test fun moneyTextLivesInTheKernel() = assertCites(
        "MoneyFixture.kt",
        BoundariesTest.moneyTextLivesInTheKernel(listOf(file("MoneyFixture.kt", """val money = Regex("\\d+(\\.\\d{1,2})?")"""))),
    )

    @Test fun moneyIsRoundedInTheKernel() {
        val text = "fun a(x: BigDecimal) = x.setScale(2, HALF_UP)\n" +
            "fun b(x: BigDecimal, q: BigDecimal) = x.divide(q, 2, RoundingMode.HALF_UP)\n" +
            "fun c(x: BigDecimal) = x.setScale(6, HALF_UP)\n" +
            "fun d(x: BigDecimal, q: BigDecimal) = x.divide(q, 0, RoundingMode.HALF_UP).longValueExact()\n" +
            "fun e(x: BigDecimal, q: BigDecimal) = x.divide(q, 12, HALF_UP)\n"
        assertEquals(
            listOf(
                "Cents.kt: fun a(x: BigDecimal) = x.setScale(2, HALF_UP)",
                "Cents.kt: fun b(x: BigDecimal, q: BigDecimal) = x.divide(q, 2, RoundingMode.HALF_UP)",
                "Cents.kt: fun d(x: BigDecimal, q: BigDecimal) = x.divide(q, 0, RoundingMode.HALF_UP).longValueExact()",
            ),
            BoundariesTest.moneyIsRoundedInTheKernel(listOf(file("erp/costs/src/main/kotlin/Cents.kt", text))),
        )
        val kernel = file("platform/kernel/src/main/kotlin/Values.kt", text)
        assertEquals(emptyList<String>(), BoundariesTest.moneyIsRoundedInTheKernel(listOf(kernel)))
    }

    /** O texto do exemplo é montado aqui: o próprio teste não pode conter o operador que a regra proíbe. */
    @Test fun noNotNullAssertion() = assertCites(
        "BangFixture.kt",
        BoundariesTest.noNotNullAssertion(listOf(file("BangFixture.kt", "val y = x" + "!".repeat(2) + "\n"))),
    )

    /** O texto do exemplo é montado aqui: o próprio teste não pode conter a anotação que a regra proíbe. */
    @Test fun lintIsNeverSilenced() {
        val suppress = "Suppress"
        val detekt = "@$suppress(\"CyclomaticComplexMethod\")"
        val ktlint = "@file:$suppress(\"ktlint:standard:max-line-length\")"
        val compiler = "@$suppress(\"NOTHING_TO_INLINE\")"
        val everything = "@$suppress(\"all\")"
        val shouted = "@$suppress(\"ALL\")"
        assertEquals(
            listOf("LintFixture.kt: $detekt", "LintFixture.kt: $ktlint", "LintFixture.kt: $everything", "LintFixture.kt: $shouted"),
            BoundariesTest.lintIsNeverSilenced(listOf(file("LintFixture.kt", "$detekt\n$compiler\n$ktlint\n$everything\n$shouted\n"))),
        )
    }

    @Test fun springFreeTestsAreTagged() = assertCites(
        "UntaggedFixture.kt",
        BoundariesTest.springFreeTestsAreTagged(
            listOf(file("UntaggedFixture.kt", "class UntaggedFixture {\n    @Test fun x() = Unit\n}\n")),
        ),
    )

    @Test fun batchesUseInChunk() {
        val text = "package erp.stock.adapters.persistence\n\nconst val CHUNK = 500\nval x = ids.chunked(250)\n"
        val violations = BoundariesTest.batchesUseInChunk(listOf(file("ChunkFixture.kt", text)))
        assertCites("ChunkFixture.kt: const val CHUNK", violations)
        assertCites("ChunkFixture.kt: val x = ids.chunked(250)", violations)
        fun pairs(size: String, marks: String): List<String> {
            val source = """val x = keys.chunked($size).flatMap { chunk -> chunk.joinToString(",") { "$marks" } }"""
            val text = "package erp.stock.adapters.persistence\n\n$source\n"
            return BoundariesTest.batchesUseInChunk(listOf(file("PairsFixture.kt", text)))
        }
        assertEquals(listOf("PairsFixture.kt: lote de IN_CHUNK com (?,?)"), pairs("IN_CHUNK", "(?,?)"))
        assertEquals(emptyList<String>(), pairs("IN_CHUNK / 2", "(?,?)"))
        assertEquals(emptyList<String>(), pairs("IN_CHUNK", "?"))
    }

    @Test fun noQueryInALoop() {
        val violations = BoundariesTest.noQueryInALoop(classes(LoopFixture::class.java))
        assertCites("LoopFixture.direct lê MaterialAccounts.find num laço", violations)
        assertCites("LoopFixture.indirect lê MaterialAccounts.physical num laço", violations)
        assertCites("LoopFixture.participle lê MaterialAccounts.reserved num laço", violations)
        assertCites("LoopFixture.published lê StockReservations.left num laço", violations)
        assertCites("LoopFixture.service lê AccountUnits.units num laço", violations)
        assertCites("LoopFixture.component lê OrderProgress.order num laço", violations)
        assertCites("LoopFixture.checked lê StockInventoryService.requireStockEntry num laço", violations)
        assertTrue(violations.none { "lock" in it }, "travar em laço não é leitura: $violations")
    }

    /** No repositório, a leitura JDBC por elemento reprova com qualquer número de linhas; o lote do `chunked` não. */
    @Test fun noQueryInALoopInTheRepository() {
        val violations = BoundariesTest.noQueryInALoop(classes(JdbcLoopFixture::class.java))
        assertCites("JdbcLoopFixture.perRow lê JdbcTemplate.queryForList num laço", violations)
        assertCites("JdbcLoopFixture.counted lê JdbcKt.one num laço", violations)
        assertTrue(violations.none { "batched" in it }, "o lote do IN_CHUNK lê um lote por volta: $violations")
    }

    /** O `@Races` que cita uma rota que o teste nunca chamou reprova, mesmo com a outra rota chamada. */
    @Test fun racesCallTheirRoutes() = assertEquals(
        listOf("DELETE /api/units/{plant}/sales/{id}"),
        RaceRoutes.uncalled(
            arrayOf("PUT /api/units/{plant}/sales/{id}", "DELETE /api/units/{plant}/sales/{id}"),
            setOf("PUT /api/units/{plant}/sales/{id}", "GET /api/units/{plant}/sales/{id}"),
        ),
    )

    /** O comentário de documentação seguido de linha em branco ou de outro reprova; o comum e o colado na declaração, não. */
    @Test fun docsSitOnTheirDeclaration() = assertEquals(
        listOf("DocFixture.kt: Órfão.", "DocFixture.kt: Empilhado.", "DocFixture.kt: Empilhado de novo."),
        BoundariesTest.docsSitOnTheirDeclaration(
            listOf(
                file(
                    "DocFixture.kt",
                    "/* Arquivo. */\r\n\r\n/** Órfão. */\r\n\r\n/** Empilhado. */\n" +
                        "/**\n * Empilhado de novo.\n */\n/** Certo. */\nfun a() = 1\n",
                ),
            ),
        ),
    )

    /**
     * O comentário da constante, da interface e do controller que ficou na declaração nova, posta no meio, reprova; o que
     * descreve a declaração logo abaixo dele, não.
     */
    @Test fun docsDescribeTheirDeclaration() {
        // Escrito numa linha: inteiro, o exemplo errado seria acusado aqui mesmo, que a regra também lê os testes.
        val constants = "/** Tamanho em texto de [MAX_BYTES]. */\nconst val INVALID = 1\nconst val TEXT_LIMIT = MAX_BYTES * 2\n\n"
        val interfaces = """
            /** As correções do tempo pelo administrador. */
            interface Starts {
                /** Os inícios abertos. */
                fun open(): List<Start>
            }

            interface Fixes {
                /** Grava a correção. */
                fun correct(): Boolean
            }

            /** Custo da OS de intermediário. */
            data class Estimate(val reason: String)

            @RestController
            class IntermediateCosts
        """.trimIndent()
        val strayed = file("StrayFixture.kt", constants + interfaces)
        val right = file(
            "RightFixture.kt",
            """
            /** Tamanho em texto de [MAX_BYTES]. */
            const val TEXT_LIMIT = MAX_BYTES * 2
            const val HALF = MAX_BYTES / 2

            /** As correções do tempo pelo administrador. */
            interface Fixes {
                /** Grava a correção. */
                fun correct(): Boolean
            }

            interface Fixers {
                /** Quem fez a correção. */
                fun people(): List<Person>
            }

            /** A estimativa digitada. */
            data class Correction(val estimate: String)

            /** Custo da OS de intermediário. */
            @RestController
            class IntermediateCosts
            """.trimIndent(),
        )
        assertEquals(
            listOf("Tamanho em texto de [MAX_BYTES].", "As correções do tempo pelo administrador.", "Custo da OS de intermediário.")
                .map { "StrayFixture.kt: $it" },
            BoundariesTest.docsSitOnTheirDeclaration(listOf(strayed, right)),
        )
    }

    /** O erro que o kernel já lança e o `plain()` escritos à mão reprovam fora do kernel; o `Invalid` e o próprio kernel, não. */
    @Test fun kernelHelpersAreReused() {
        val text = "package erp.stock.application\n\n" +
            "fun a(): Nothing = throw DomainError.NotFound(\"x\")\n" +
            "fun b(q: BigDecimal) = q.stripTrailingZeros().toPlainString()\n" +
            "fun c(): Nothing = throw DomainError.Invalid(\"y\")\n"
        val kernel = "package erp.shared.kernel\n\ninline fun notFound(message: String): Nothing = throw DomainError.NotFound(message)\n"
        assertEquals(
            listOf(
                "HelperFixture.kt: fun a(): Nothing = throw DomainError.NotFound(\"x\")",
                "HelperFixture.kt: fun b(q: BigDecimal) = q.stripTrailingZeros().toPlainString()",
            ),
            BoundariesTest.kernelHelpersAreReused(listOf(file("HelperFixture.kt", text), file("KernelFixture.kt", kernel))),
        )
    }

    /**
     * A rota que a thread do próprio teste chama (preparação, conferência) não conta como corrida, nem a da corrida de um comando
     * só, mesmo repetida ou ao lado de uma leitura; as de dois comandos do mesmo `pool` contam.
     */
    @Test fun racesCountOnlyOtherThreads() {
        fun call(thread: String, route: String) = Thread({ RaceRoutes.heard(route) }, thread).apply { start() }.join()
        RaceRoutes.begin()
        RaceRoutes.heard("POST /api/units/{plant}/sales")
        call("pool-1-thread-1", "PUT /api/units/{plant}/sales/{id}/cancellation")
        call("pool-1-thread-2", "GET /api/units/{plant}/sales/{id}")
        call("pool-2-thread-1", "PUT /api/units/{plant}/sales/{id}/cancellation")
        call("pool-3-thread-1", "PUT /api/units/{plant}/sales/{id}")
        call("pool-3-thread-2", "DELETE /api/units/{plant}/sales/{id}")
        assertEquals(setOf("PUT /api/units/{plant}/sales/{id}", "DELETE /api/units/{plant}/sales/{id}"), RaceRoutes.raced)
        RaceRoutes.begin()
    }

    @Test fun refusalsAreBornInTheDomain() {
        val text = "package erp.stock.application\n\nfun a(x: Int) = ensure(x > 0) { \"x\" }\nfun b() = conflict(\"y\")\n"
        val violations = BoundariesTest.refusalsAreBornInTheDomain(listOf(file("RefusalFixture.kt", text)))
        assertCites("RefusalFixture.kt: fun a(x: Int) = ensure(x > 0)", violations)
        assertCites("RefusalFixture.kt: fun b() = conflict", violations)
        val contract = "package erp.planning.api\n\nfun c(minutes: Int) = ensure(minutes < 60) { \"fuso\" }\n"
        assertCites(
            "ContractFixture.kt: fun c(minutes: Int) = ensure(minutes < 60)",
            BoundariesTest.refusalsAreBornInTheDomain(listOf(file("ContractFixture.kt", contract))),
        )
        val narrow = "package erp.stock.api.production\n\nfun c(kits: Int) = ensure(kits > 0) { \"kits\" }\n"
        assertCites(
            "NarrowFixture.kt: fun c(kits: Int) = ensure(kits > 0)",
            BoundariesTest.refusalsAreBornInTheDomain(listOf(file("NarrowFixture.kt", narrow))),
        )
        val adapter = "package erp.costs.adapters.web\n\nfun d(text: String) = ensureNotNull(keyed<Kind>(text)) { \"tipo\" }\n"
        assertCites(
            "AdapterFixture.kt: fun d(text: String) = ensureNotNull(",
            BoundariesTest.refusalsAreBornInTheDomain(listOf(file("AdapterFixture.kt", adapter))),
        )
        val shape = "package erp.shared.web\n\nfun e(node: JsonNode) = ensure(node.isString) { \"texto\" }\n"
        assertEquals(emptyList<String>(), BoundariesTest.refusalsAreBornInTheDomain(listOf(file("ShapeFixture.kt", shape))))
    }

    @Test fun balancesAreCountedInTheDomain() {
        val text = "package erp.stock.application\n\nfun a(b: Balance) = b.physical - b.reserved\nfun c(page: Int) = page - 1\n" +
            "fun d(o: Order) = o.ordered - o.shipped\nfun e(o: Order) = o.totalReceived.minus(o.lost)\n" +
            "fun f(o: Order) = o.lots.sumOf { it.size } - o.done\n" +
            "val g = \"stock.opening-cost.change\"\nfun h(b: Balance) = \"${'$'}{b.physical} - livre\"\n" +
            "fun i(b: Balance) = \"${'$'}{b.physical - b.reserved}\"\n" +
            "fun j(b: Balance) = \"${'$'}{b.names[\"a\"] ?: b.physical - b.reserved} PL\"\n"
        assertEquals(
            listOf(
                "BalanceFixture.kt: fun a(b: Balance) = b.physical - b.reserved",
                "BalanceFixture.kt: fun d(o: Order) = o.ordered - o.shipped",
                "BalanceFixture.kt: fun e(o: Order) = o.totalReceived.minus(o.lost)",
                "BalanceFixture.kt: fun f(o: Order) = o.lots.sumOf { it.size } - o.done",
                "BalanceFixture.kt: fun i(b: Balance) = \"${'$'}{b.physical - b.reserved}\"",
                "BalanceFixture.kt: fun j(b: Balance) = \"${'$'}{b.names[\"a\"] ?: b.physical - b.reserved} PL\"",
            ),
            BoundariesTest.balancesAreCountedInTheDomain(listOf(file("BalanceFixture.kt", text))),
        )
    }

    @Test fun onlyOrderProgressBuildsTheOrderInWork() {
        val built = "fun a(order: ProductionOrder) = OrderInWork(order, emptyList(), PartnerProgress(emptyList()), 0)\n"
        val read = "/** Recebe uma OrderInWork(order). */\nfun b(work: OrderInWork): OrderInWork = work\n"
        val files = listOf("Reference.kt" to "val c = ::OrderInWork\n", "Read.kt" to read, "Built.kt" to built)
        assertEquals(
            listOf("Built.kt", "Reference.kt"),
            BoundariesTest.buildersOfTheOrderInWork(files.map { (name, text) -> file(name, text) }),
        )
    }

    /** O campo que a leitura da linha não preenche, ou preenche com um valor fixo, reprova, com qualquer comentário ou nenhum. */
    @Test fun theOrderHasOnlyWhatItsRowKeeps() {
        val order = """
            data class ProductionOrder(
                val id: UUID,
                /** O lote, gravado na criação. */
                val quantity: Int,
                val steps: List<Step> = emptyList(),
                /** A perda no roteiro do produto. */
                val lost: Long = 0,
                val stockParts: List<StockPart> = emptyList(),
            ) {
                val open get() = lost == 0L
                private var partner: List<Lot> = emptyList()

                fun pending(): Int {
                    var left = quantity
                    return left
                }
            }
        """.trimIndent()
        val rows = """
            private val other = RowMapper { row, _ -> Other(row.getInt("n")) }

            internal fun orderRows(json: ObjectMapper) = RowMapper { row, _ ->
                val stored = json.list(row.getString("stock_parts"))
                ProductionOrder(row.getObject("id", UUID::class.java), row.getInt("quantity"), lost = 0, stockParts = received(stored))
            }
        """.trimIndent()
        assertEquals(
            listOf("steps", "lost", "partner").map { "$it não sai da linha da OS" },
            BoundariesTest.theOrderHasOnlyWhatItsRowKeeps(listOf(file("OrderFixture.kt", order), file("RowsFixture.kt", rows))),
        )
    }

    /** O método que só o próprio contexto chama reprova; o que outro chama, o de que ele depende e o que outro implementa, não. */
    @Test fun contractMethodsServeOtherContexts() = assertEquals(
        listOf("ContractFixture.idle só serve ao próprio contexto"),
        BoundariesTest.contractMethodsServeOtherContexts(
            classes(
                ContractFixture::class.java,
                ProvidedFixture::class.java,
                OwnUseFixture::class.java,
                ContractUseFixture::class.java,
            ),
        ),
    )

    @Test fun sqlNumbersHaveNames() {
        val text = """
            package erp.access.adapters.persistence

            val a = "select left(name,160) from account where id<coalesce(?,9223372036854775807) limit 1"
            val b = "delete from audit where at<utc_timestamp(6)-interval 1 minute"
            val c = "select id from t where id=? limit ${'$'}{Caps.ROWS} offset ${'$'}offset"
            val d = "Informe até 100 itens"
        """.trimIndent()
        assertEquals(
            listOf("SqlFixture.kt: 160", "SqlFixture.kt: 9223372036854775807", "SqlFixture.kt: interval 1"),
            BoundariesTest.sqlNumbersHaveNames(listOf(file("SqlFixture.kt", text))),
        )
    }

    @Test fun mappersOnlyReadColumns() {
        val text = """
            package erp.sales.adapters.persistence

            private val sale = RowMapper { row, _ ->
                val status = when { row.getBoolean("legacy") -> 1 else -> 2 }
                val price = if (row.getObject("p") == null) null else 1
                Sale(status, price, row.getLong("q").takeUnless { row.wasNull() })
            }

            private fun head(row: ResultSet) = Head(if (row.getInt("q") > 0) "a" else "b")
        """.trimIndent()
        val violations = BoundariesTest.mappersOnlyReadColumns(listOf(file("MapperFixture.kt", text)))
        assertEquals(
            listOf(
                "MapperFixture.kt: val status = when { row.getBoolean(\"\") -> 1 else -> 2 }",
                "MapperFixture.kt: private fun head(row: ResultSet) = Head(if (row.getInt(\"\") > 0) \"\" else \"\")",
            ),
            violations,
        )
    }

    @Test fun controllersOnlyConvert() {
        val text = """
            package erp.planning.adapters.web

            fun basis(kind: String?, minutes: Int, limit: Int) = Basis(
                kind?.let(::parse) ?: Basis.DEFAULT,
                minutes * 60,
                if (limit > 0) limit else null,
                kind in setOf("a", "b"),
            )
        """.trimIndent()
        val violations = BoundariesTest.controllersOnlyConvert(listOf(file("WebFixture.kt", text)))
        assertEquals(
            listOf(
                "WebFixture.kt: if (limit > 0) limit else null,",
                "WebFixture.kt: minutes * 60,",
                "WebFixture.kt: kind in setOf(\"\", \"\"),",
            ),
            violations,
        )
    }

    @Test fun debitsHaveACeiling() {
        val text = """
            package erp.stock.adapters.persistence

            fun ceilingless(db: JdbcTemplate) = db.update("update finished_stock set sold=sold-? where plant_id=?", 1, "p")

            fun unchecked(db: JdbcTemplate) = db.update(
                "update finished_stock set sold = sold - ? where plant_id=? and sold >= ?",
                1,
                "p",
                1,
            )

            fun aliased(db: JdbcTemplate) = db.update("update stock s set s.held=s.held-? where s.id=?", 1, 2) == 1

            fun column(db: JdbcTemplate) = db.update("update stock set held=held-lost where id=?", 2) == 1

            fun other(db: JdbcTemplate) = db.update("update stock set held=held-lost where id=? and held>=lost_total", 2) == 1

            fun clamped(db: JdbcTemplate) = db.update("update stock set held=greatest(held-?,0) where id=?", 1, 2) == 1

            fun right(db: JdbcTemplate) = db.update("update stock set held=held-? where id=? and held>=?", 1, 2, 1) == 1

            fun joined(db: JdbcTemplate) =
                db.update("update stock s join lot l on l.id=s.id set s.held=s.held-l.lost where s.id=? and s.held>=l.lost", 2) == 1

            fun shift(db: JdbcTemplate, delta: Int, heldChange: Long) =
                db.update("update stock set produced=produced+?,held=held+? where id=?", delta, heldChange, 1)
        """.trimIndent()
        assertEquals(
            listOf(
                "DebitFixture.kt: \"update finished_stock set sold=sold-? where plant_id=?\"",
                "DebitFixture.kt: \"update finished_stock set sold = sold - ? where plant_id=? and sold >= ?\"",
                "DebitFixture.kt: \"update stock s set s.held=s.held-? where s.id=?\"",
                "DebitFixture.kt: \"update stock set held=held-lost where id=?\"",
                "DebitFixture.kt: \"update stock set held=held-lost where id=? and held>=lost_total\"",
                "DebitFixture.kt: \"update stock set held=greatest(held-?,0) where id=?\"",
                "DebitFixture.kt: shift recebe delta com sinal",
            ),
            BoundariesTest.debitsHaveACeiling(listOf(file("DebitFixture.kt", text))),
        )
    }

    @Test fun onlyTheLedgerMovesTheBalance() {
        val text = """
            package erp.stock.adapters.persistence

            /** Nunca "update stock_account set physical=?". */
            val a = "update stock_account set physical=physical+? where plant_id=? and material_id=?"
            val b = "insert into stock_account(plant_id,material_id,physical) values(?,?,?)"
            val c = "insert into stock_account(plant_id,material_id) values(?,?)"
            val d = "select physical from stock_account where plant_id=? for update"
            val e = "update stock_movement m join stock_account a on a.plant_id=m.plant_id set a.physical=0"
            val f = "update stock_reservation r join stock_account a on a.plant_id=r.plant_id set r.spared=0"
        """.trimIndent()
        assertEquals(
            listOf(
                "BalanceFixture.kt: \"update stock_account set physical=physical+? where plant_id=? and material_id=?\"",
                "BalanceFixture.kt: \"insert into stock_account(plant_id,material_id,physical) values(?,?,?)\"",
                "BalanceFixture.kt: \"update stock_movement m join stock_account a on a.plant_id=m.plant_id set a.physical=0\"",
            ),
            BoundariesTest.onlyTheLedgerMovesTheBalance(listOf(file("BalanceFixture.kt", text))),
        )
    }

    @Test fun partTotalsHaveOneWriter() {
        val text = """
            package erp.production.adapters.persistence

            /** Nunca "update piece_movement_total set physical=?". */
            val a = "update piece_movement_total set physical=physical+? where plant_id=? and part_id=?"
            val b = "insert into production_settled_part(plant_id,part_id,completed,assembled) values(?,?,?,?)"
            val c = "update production_order set parts_settled_at=null where plant_id=? and id=?"
            val d = "select completed from production_settled_part where plant_id=?"
            val e = "update production_order set closed_at=utc_timestamp(6) where plant_id=? and id=?"
            val f = "update assembly_separation set settled=true where plant_id=? and order_id=?"
            val g = "update assembly_separation set lost=? where plant_id=? and order_id=?"
            val h = "update internal_receipt set consumed=consumed+? where plant_id=? and movement_id=?"
            val i = "insert into internal_receipt(plant_id,order_id,request_id,accepted,lost) values(?,?,?,?,?)"
        """.trimIndent()
        val separation = "\"update assembly_separation set settled=true where plant_id=? and order_id=?\""
        val lot = "\"update internal_receipt set consumed=consumed+? where plant_id=? and movement_id=?\""
        val movement = "\"update piece_movement_total set physical=physical+? where plant_id=? and part_id=?\""
        assertEquals(
            listOf(
                "TotalFixture.kt: $movement",
                "TotalFixture.kt: \"insert into production_settled_part(plant_id,part_id,completed,assembled) values(?,?,?,?)\"",
                "TotalFixture.kt: \"update production_order set parts_settled_at=null where plant_id=? and id=?\"",
                "TotalFixture.kt: $separation",
                "TotalFixture.kt: $lot",
            ),
            BoundariesTest.partTotalsHaveOneWriter(listOf(file("TotalFixture.kt", text))),
        )
        // O dono grava a soma das OS, e nem ele grava a dos movimentos nem a das entradas.
        assertEquals(
            listOf("JdbcSettledParts.kt: $movement", "JdbcSettledParts.kt: $separation", "JdbcSettledParts.kt: $lot"),
            BoundariesTest.partTotalsHaveOneWriter(listOf(file("JdbcSettledParts.kt", text))),
        )
    }

    /** O número diferente e a chave que só um dos lados tem. */
    @Test fun settledPartsMatchTheHistory() = assertEquals(
        listOf(
            "fabrica, a: gravado 1, contado 2",
            "fabrica, b: gravado 3, contado null",
            "fabrica, c: gravado null, contado 4",
        ),
        SettledPartsCheck.differences("fabrica", mapOf("a" to 1, "b" to 3, "d" to 5), mapOf("a" to 2, "c" to 4, "d" to 5)),
    )

    /** A regra casa a anotação inteira: uma configuração de teste do Spring sem nenhum teste não é teste sem tag. */
    @Test fun springFreeTestsAreTaggedIgnoresATestConfiguration() = assertEquals(
        emptyList<String>(),
        BoundariesTest.springFreeTestsAreTagged(listOf(file("ConfigFixture.kt", "@TestConfiguration\nclass ConfigFixture\n"))),
    )

    @Test fun everyTableHasExactlyOneOwner() = assertCites(
        "orphan_fixture",
        TableOwnershipTest.everyTableHasExactlyOneOwner(
            listOf(file("V1__stock_orphan_fixture.sql", "create table orphan_fixture (id int);\n")),
        ),
    )

    @Test fun everyTableDeclaresItsGrowth() = assertCites(
        "unmarked_fixture sem GROWS nem BOUNDED",
        TableOwnershipTest.everyTableDeclaresItsGrowth(listOf(file("V1__stock_unmarked.sql", "create table unmarked_fixture (id int);\n"))),
    )

    @Test fun noQueryPerRow() {
        val perRow = (1..3).flatMap {
            listOf(QueryLog.Query("select a from t where id = ?", listOf(it)), QueryLog.Query("update t", listOf(it)))
        }
        assertEquals(listOf("GET /x repete select a from t where id = ?"), QueryLog.repeatedReads("GET /x", perRow))
        assertEquals(emptyList<String>(), QueryLog.repeatedReads("GET /x", perRow.take(2 * QueryLog.REPEAT_MAX)))
        val same = List(5) { QueryLog.Query("select a from t where id = ?", listOf(1)) }
        assertEquals(emptyList<String>(), QueryLog.repeatedReads("GET /x", same))
    }

    /** A leitura com limite de tempo, comentário, parêntese ou `with` conta como qualquer outra; o comando desconhecido reprova. */
    @Test fun everyReadIsSeenWhateverComesBeforeIt() {
        val bare = "select a from t where id = ?"
        val written = listOf(
            "set statement max_statement_time=10 for\n  $bare",
            "SET STATEMENT max_statement_time = 10 FOR $bare",
            "/* painel */ $bare",
            "/* painel */ set statement max_statement_time=10 for $bare",
        )
        for (sql in written) assertEquals(bare, QueryLog.statement(sql))
        for (sql in written + "with r as (select 1) select a from r where id = ?" + "($bare) union all ($bare)") {
            val perRow = (1..3).map { QueryLog.Query(QueryLog.statement(sql), listOf(it)) }
            assertEquals(listOf("GET /x repete ${QueryLog.statement(sql)}"), QueryLog.repeatedReads("GET /x", perRow))
        }
        val known = written.map(QueryLog::statement) + "insert into t values(?)" + "update t set a=?" + "delete from t"
        val replanned = QueryLog.statement("set statement optimizer_switch='index_merge=off' for $bare")
        val unknown = listOf("table t", "call close_all()", replanned)
        assertEquals(unknown, QueryLog.unrecognized(known + unknown))
    }

    /**
     * As tabelas que o [ReadPlan] acusa em [query], com o plano e o rastro como o MariaDB os escreve: [reads] traz o acesso de cada
     * apelido, [ranges], a faixa do índice de colunas [key] dele, e [equals], a coluna dele que um índice compara e com o quê. O texto
     * de uma visão juntada, [view], o rastro traz à parte.
     */
    private fun growing(
        query: String,
        reads: Map<String, String>,
        ranges: Map<String, String> = emptyMap(),
        equals: Map<String, String> = emptyMap(),
        key: String = "plant_id,at",
        view: String = "select 1 from dual",
    ): List<String> {
        val json = ObjectMapper()
        val tables = reads.map { (alias, access) -> """{"table":{"table_name":"$alias",$access}}""" }
        val uses = equals.map { (alias, value) -> """{"table":"$alias","index":"k","field":"id","equals":"$value"}""" }
        val columns = key.split(',').map { "\"$it\"" }
        val estimates = ranges.map { (alias, range) ->
            """{"table":"$alias","range_analysis":{"potential_range_indexes":[{"index":"k","key_parts":$columns}],
            "analyzing_range_alternatives":{"range_scan_alternatives":[{"index":"k","ranges":["$range"]}]}}}"""
        }
        val steps = """{"table_dependencies":${reads.keys.map { """{"table":"$it"}""" }}},{"ref_optimizer_key_uses":$uses},
            {"rows_estimation":$estimates}"""
        return ReadPlan(
            json.readTree("""{"query_block":{"select_id":1,"nested_loop":$tables}}"""),
            json.readTree(
                """{"steps":[{"join_preparation":{"select_id":1,"steps":[{"expanded_query":"$query"}]}},
                {"join_preparation":{"select_id":2,"steps":[{"expanded_query":"$view"}]}},
                {"join_optimization":{"select_id":1,"steps":[$steps]}}]}""",
            ),
        ).growing()
    }

    @Test fun readsUseAKey() {
        val sql = "select m.id AS id from stock_movement m where m.plant_id = 'eduk'"
        val scan = mapOf("m" to """"access_type":"ALL","possible_keys":["plant_id"]""")
        val index = mapOf("m" to """"access_type":"index","key":"PRIMARY","used_key_parts":["id"]""")
        val plant = mapOf("m" to """"access_type":"ref","key":"k","used_key_parts":["plant_id"]""")
        val wholePlant = mapOf("m" to "(eduk) <= (plant_id) <= (eduk)")
        val byDate = mapOf("m" to "(eduk,2026-12-16) < (plant_id,at) <= (eduk)")
        val caught = listOf("stock_movement")
        // O índice possível não basta: a varredura, o índice inteiro e a chave usada só até a fábrica reprovam.
        assertEquals(caught, growing(sql, scan))
        assertEquals(caught, growing(sql, index))
        assertEquals(caught, growing(sql, plant, wholePlant))
        // Em tabela pequena o banco escolhe qualquer um deles mesmo com o índice da data, que atende a leitura.
        for (read in listOf(scan, index, plant)) assertEquals(emptyList<String>(), growing(sql, read, byDate))
        assertEquals(emptyList<String>(), growing(sql, mapOf("m" to """"access_type":"ref","used_key_parts":["plant_id","at"]""")))
        // O `limit` vale para a leitura pela chave e no próprio `select`.
        assertEquals(emptyList<String>(), growing("$sql order by m.at limit 50", plant))
        assertEquals(caught, growing("$sql order by m.at limit 50", scan))
        assertEquals(caught, growing("select (select 1 from item i limit 1) AS one from stock_movement m", plant))
        assertEquals(emptyList<String>(), growing("select 1 from item m", scan))
    }

    /** O grupo é tão largo quanto a fábrica: a leitura só por ele, ou pelos dois, traz a história inteira. */
    @Test fun theGroupIsAsWideAsThePlant() {
        val sql = "select m.id AS id from stock_movement m where m.group_id = 'g'"
        val key = "group_id,plant_id,at"
        fun read(columns: String) = mapOf("m" to """"access_type":"ref","key":"k","used_key_parts":[$columns]""")
        val caught = listOf("stock_movement")
        assertEquals(caught, growing(sql, read(""""group_id""""), mapOf("m" to "(g) <= (group_id) <= (g)"), key = key))
        val both = read(""""group_id","plant_id"""")
        assertEquals(caught, growing(sql, both, mapOf("m" to "(g,eduk) <= (group_id,plant_id) <= (g,eduk)"), key = key))
        val byDate = mapOf("m" to "(g,eduk,2026-12-16) < (group_id,plant_id,at) <= (g,eduk)")
        assertEquals(emptyList<String>(), growing(sql, both, byDate, key = key))
    }

    /** A leitura larga de um apelido que o rastro não liga a uma tabela reprova, e não desculpa a tabela juntada com ele. */
    @Test fun anAliasWithoutATableIsCaught() {
        val scan = """"access_type":"ALL""""
        val plan = """{"query_block":{"select_id":1,"nested_loop":[{"table":{"table_name":"m",$scan}}]}}"""
        val json = ObjectMapper()
        assertEquals(listOf("apelido sem tabela (m)"), ReadPlan(json.readTree(plan), json.readTree("""{"steps":[]}""")).growing())
        assertEquals(listOf("apelido sem tabela (m)"), growing("texto que a regra não reconhece", mapOf("m" to scan)))
        val joined = mapOf("m" to "x.id")
        val sql = "select 1 from stock_movement m"
        assertEquals(listOf("apelido sem tabela (x)", "stock_movement"), growing(sql, mapOf("m" to scan, "x" to scan), equals = joined))
        // Derivado é só o que o plano mostra como tal: o resultado de outro `select` e a função que faz as vezes de tabela.
        assertEquals(emptyList<String>(), growing(sql, mapOf("m" to scan, "<derived2>" to scan), equals = mapOf("m" to "`<derived2>`.id")))
        val function = """$scan,"table_function":"json_table""""
        assertEquals(emptyList<String>(), growing(sql, mapOf("m" to scan, "x" to function), equals = joined))
        // O apelido de dentro de uma visão juntada está no texto dela, fora do `select` que a lê.
        assertEquals(listOf("stock_movement"), growing("select 1 from part_view v", mapOf("m" to scan), view = sql))
        // O mesmo apelido em outro `select` não troca a tabela deste: `item` é cadastro e não cresce.
        assertEquals(emptyList<String>(), growing("select 1 from item m", mapOf("m" to scan), view = sql))
    }

    @Test fun joinedReadsNeedAKeyOfTheirOwn() {
        val sql = "select 1 from (production_order o join stock_movement m on(m.order_id = o.id))"
        val reads = listOf("o", "m").associateWith { """"access_type":"ref","used_key_parts":["plant_id"]""" }
        val joined = mapOf("o" to "m.order_id", "m" to "o.`id`")
        assertEquals(listOf("production_order", "stock_movement"), growing(sql, reads, equals = joined))
        assertEquals(emptyList<String>(), growing(sql, reads, mapOf("o" to "(eduk,1) <= (plant_id,at) <= (eduk,1)"), joined))
        // A subconsulta compara com a linha do `select` de fora, que não está entre as tabelas dela.
        assertEquals(emptyList<String>(), growing(sql, reads.minus("o"), equals = joined.minus("o")))
    }

    @Test fun onlyTheOwnerQueriesItsTables() = assertCites(
        "QueryFixture.kt cita item",
        TableOwnershipTest.onlyTheOwnerQueriesItsTables(
            listOf(file("QueryFixture.kt", "package erp.stock.adapters.persistence\n\nval sql = \"select id from item\"\n")),
        ),
    )

    @Test fun nobodyLocksThePlantRow() {
        val adapter = """
            val a = "select id from plant where id=? for update"
            val b = "select p.id from account a join plant p on p.id=a.plant_id where p.id in (?,?) lock in share mode"
            val group = "select id from business_group where id=(select group_id from plant where id=?) for update"
            val name = "select name from plant where id=?"
            val own = "select plant_id from plant_lock where plant_id=? for update"
            val rename = "update plant set name=? where id=?"
            val alias = "update plant p join business_group g on g.id=p.group_id set p.name=g.name"
            val ownWrite = "update plant_lock set plant_id=? where plant_id=?"
        """.trimIndent()
        val trigger = "begin\n    select id into locked from plant\n        where id = new.plant_id for update;\nend$$\n"
        assertEquals(
            listOf(
                "Lock.kt: from plant where id=? for update",
                "Lock.kt: join plant p on p.id=a.plant_id where p.id in (?,?) lock in share mode",
                "Lock.kt: update plant set",
                "Lock.kt: update plant p join business_group g on g.id=p.group_id set",
                "V9__erp_lock.sql: from plant where id = new.plant_id for update",
            ),
            TableOwnershipTest.nobodyLocksThePlantRow(listOf(file("Lock.kt", adapter), file("V9__erp_lock.sql", trigger))),
        )
    }

    @Test fun eachModuleCreatesOnlyItsOwnTables() = assertCites(
        "cria stock_fixture",
        TableOwnershipTest.eachModuleCreatesOnlyItsOwnTables(
            listOf(file("platform/V1__access_fixture.sql", "create table stock_fixture (id int);\n")),
        ),
    )

    @Test fun viewsReadOtherContextsOnlyThroughPublishedViews() = assertCites(
        "stock_view_fixture lê item",
        TableOwnershipTest.viewsReadOtherContextsOnlyThroughPublishedViews(
            listOf(file("V1__stock_view_fixture.sql", "create view stock_view_fixture as select id from item;\n")),
        ),
    )

    /** Reprovam a chave e o gatilho que atravessam sem motivo escrito, e a linha do ADR que ninguém mais usa. */
    @Test fun keysAndTriggersCrossOnlyWhereDeclared() {
        val first = """
            create table machine (plant_id int, constraint fk_machine_plant_id foreign key (plant_id) references plant (id));
            create table stock_account (plant_id int references plant (id), material_id int,
                constraint fk_stock_account_item foreign key (material_id) references `item` (id));
            create table finished_stock (plant_id int references plant (id));
            create table part_offer (movement_id int,
                constraint fk_part_offer_order foreign key (movement_id) references production_order (id));
            delimiter $$
            create trigger old_guard before insert on part_offer for each row begin select id into @a from item; end$$
            create trigger order_number before insert on production_order for each row update plant_lock set last = last + 1$$
        """.trimIndent()
        val second = """
            -- alter table part_offer add constraint fk_c foreign key (a) references draft (id);
            alter table part_offer drop foreign key fk_part_offer_order;
            delimiter $$
            create or replace trigger old_guard before insert on part_offer for each row
            begin select physical into @a from stock_account; select name into @b from item_label; end$$
        """.trimIndent()
        val adr = "| Tabela | De onde | Por quê |\n|---|---|---|\n" +
            "| `plant` | `stock_account`, `product_sale` | A fábrica é dona de tudo. |\n| `item` | `stock_account` | O cadastro. |\n"
        assertEquals(
            listOf(
                "machine alcança plant sem estar no ADR 0006",
                "finished_stock alcança plant sem estar no ADR 0006",
                "order_number alcança plant_lock sem estar no ADR 0006",
                "product_sale não alcança plant, que o ADR 0006 declara",
            ),
            TableOwnershipTest.keysAndTriggersCrossOnlyWhereDeclared(
                listOf(file("V1__erp_first.sql", first), file("V2__erp_second.sql", second)),
                file("adr.md", adr),
            ),
        )
    }

    @Test fun everyModuleNumbersItsMigrationsWithoutGapsOrRepeats() {
        val module = dir.resolve("erp")
        listOf("V1__stock_first.sql", "V3__stock_third.sql", "v2-fixture.sql").forEach { file("erp/$it", "select 1;\n") }
        val violations = MigrationLayoutTest.everyModuleNumbersItsMigrationsWithoutGapsOrRepeats(listOf(module))
        assertCites("v2-fixture.sql", violations)
        assertCites("Numeração de $module", violations)
    }

    @Test fun theCollationCallbackIsTheOnlyFileOutsideTheModules() {
        file("db/loose_fixture.sql", "select 1;\n")
        file("db/callback/afterMigrate.sql", "select 1;\n")
        val violations = MigrationLayoutTest.theCollationCallbackIsTheOnlyFileOutsideTheModules(listOf(dir.resolve("db")))
        assertCites("loose_fixture.sql", violations)
        assertCites("afterMigrate.sql", violations)
    }

    /** Um repositório de mentira: o `settings.gradle.kts` inclui cada módulo, e cada um ganha o `build.gradle.kts` dado. */
    private fun graph(vararg modules: Pair<String, String>): List<ModuleGraphTest.Module> {
        file("settings.gradle.kts", modules.joinToString("") { "include(\"${it.first}\")\n" })
        modules.forEach { (path, build) -> file(path.trim(':').replace(':', '/') + "/build.gradle.kts", build) }
        return ModuleGraphTest.graph(dir)
    }

    /** O contexto novo entra nas regras só por ter módulo; a plataforma, as ferramentas e o `erp:app` não são contextos. */
    @Test fun contextsComeFromTheModules() = assertEquals(
        setOf("stock", "quality", "plant"),
        ModuleGraphTest.contexts(
            graph(
                ":erp:app" to "",
                ":platform:kernel" to "",
                ":platform:web" to "",
                ":platform:plant-api" to "",
                ":erp:stock-production-api" to "",
                ":erp:quality" to "",
                ":tools:mutation-filter" to "",
            ),
        ),
    )

    @Test fun platformNeverDependsOnErp() = assertCites(
        ":platform:x depende de :erp:stock",
        ModuleGraphTest.platformNeverDependsOnErp(
            graph(":platform:x" to "dependencies { implementation(project(\":erp:stock\")) }\n", ":erp:stock" to ""),
        ),
    )

    @Test fun contextsMeetOnlyThroughTheirApi() = assertCites(
        ":erp:sales depende de :erp:costs",
        ModuleGraphTest.contextsMeetOnlyThroughTheirApi(
            graph(":erp:sales" to "dependencies { implementation(project(\":erp:costs\")) }\n", ":erp:costs" to ""),
        ),
    )

    @Test fun apiModulesStayPlain() {
        val uses = "plugins { id(\"erp.spring\") }\ndependencies { implementation(project(\":platform:web\")) }\n"
        val modules = graph(":erp:sales-api" to uses, ":erp:costs-api" to "dependencies { api(project(\":platform:kernel\")) }\n")
        file("erp/sales-api/src/main/kotlin/Api.kt", "package erp.sales.api\n\nimport org.springframework.stereotype.Component\n")
        assertEquals(
            listOf("depende de :platform:web", "aplica Spring no build", "importa Spring em Api.kt").map { ":erp:sales-api $it" },
            ModuleGraphTest.apiModulesStayPlain(modules),
        )
    }

    @Test fun onlyTheAppDependsOnImplementations() {
        val uses = "dependencies { implementation(project(\":erp:costs\")) }\n"
        assertEquals(
            listOf(":erp:sales-api depende da implementação :erp:costs"),
            ModuleGraphTest.onlyTheAppDependsOnImplementations(graph(":erp:app" to uses, ":erp:sales-api" to uses, ":erp:costs" to "")),
        )
    }

    @Test fun everyModuleHoldsCodeOfItsOwnPackages() {
        val modules = graph(":erp:sales" to "", ":erp:costs" to "", ":erp:planning" to "")
        file("erp/sales/src/main/kotlin/Sale.kt", "package erp.sales.domain\n")
        file("erp/costs/src/main/kotlin/Cost.kt", "package erp.sales.domain\n")
        assertEquals(
            listOf(":erp:costs guarda erp.sales.domain (Cost.kt), que é de :erp:sales", ":erp:planning sem código em src/main/kotlin"),
            ModuleGraphTest.everyModuleHoldsCodeOfItsOwnPackages(modules),
        )
    }

    @Test fun declaredDependenciesAreTheImportedOnes() {
        val app = "dependencies { implementation(project(\":erp:outsourcing\")); implementation(project(\":erp:costs-api\")) }\n"
        val violations = ModuleGraphTest.declaredDependenciesAreTheImportedOnes(
            graph(":erp:app" to app, ":erp:outsourcing" to "", ":erp:costs-api" to ""),
        )
        assertEquals(listOf(":erp:app declara :erp:costs-api sem importar"), violations)
    }

    @Test fun contractsHoldOnlyWhatOthersUse() {
        val modules = graph(":erp:stock-api" to "", ":erp:stock" to "", ":erp:sales" to "")
        val contract = """
            |package erp.stock.api
            |data class Balance(val unit: UnitLabel)
            |data class UnitLabel(val code: String)
            |/** O KDoc que cita [Balance] não é uso. */
            |fun interface Lonely { fun balance(): Balance }
            |data class Moved(val plant: PlantId) : PlantEvent
            |fun Balance.idle() = true
            |fun Map<UUID, List<Balance>>.total() = size
        """.trimMargin()
        file("erp/stock-api/src/main/kotlin/Api.kt", contract)
        file("erp/stock/src/main/kotlin/Own.kt", "package erp.stock\n\nimport erp.stock.api.Lonely\n")
        file("erp/sales/src/main/kotlin/Sale.kt", "package erp.sales\n\nimport erp.stock.api.Balance\nimport erp.stock.api.total\n")
        file("erp/sales/src/test/kotlin/SaleTest.kt", "package erp.sales\n\nimport erp.stock.api.Lonely\n")
        assertEquals(
            listOf("Lonely", "Moved", "idle").map { ":erp:stock-api publica $it, que nenhum outro contexto usa" },
            ModuleGraphTest.contractsHoldOnlyWhatOthersUse(modules),
        )
    }

    /** O contrato largo com dois consumidores reprova, mesmo se um só usa um fato; o de um só e o que cabe no limite, não. */
    @Test fun wideContractsSplitByConsumer() {
        val modules = graph(
            ":erp:stock-api" to "",
            ":erp:stock-sales-api" to "",
            ":erp:costs-api" to "",
            ":erp:purchasing-api" to "",
            ":erp:sales" to "",
            ":erp:planning" to "",
        )
        val body = { lines: Int -> (1..lines).joinToString("\n") { "    val v$it: Int" } }
        val shared = "interface Balance {\n${body(196)}\n}\ninterface Sold { val balance: Balance }\ninterface Week { val day: Int }\n"
        file("erp/stock-api/src/main/kotlin/Api.kt", "package erp.stock.api\n$shared")
        file("erp/stock-sales-api/src/main/kotlin/Narrow.kt", "package erp.stock.api.sales\ninterface Order {\n${body(230)}\n}\n")
        file("erp/costs-api/src/main/kotlin/Costs.kt", "package erp.costs.api\ninterface Rate {\n${body(197)}\n}\n")
        val bought = "interface Cart {\n${body(198)}\n}\ndata class Bought(val plant: PlantId) : PlantEvent\n"
        file("erp/purchasing-api/src/main/kotlin/Purchases.kt", "package erp.purchasing.api\n$bought")
        val sales = "import erp.stock.api.Sold\nimport erp.stock.api.sales.Order\nimport erp.costs.api.Rate\n" +
            "import erp.purchasing.api.Cart\n"
        file("erp/sales/src/main/kotlin/Sale.kt", "package erp.sales\n\n$sales")
        val planning = "import erp.stock.api.Balance\nimport erp.stock.api.Week\nimport erp.costs.api.Rate\n" +
            "import erp.purchasing.api.Bought\n"
        file("erp/planning/src/main/kotlin/Plan.kt", "package erp.planning\n\n$planning")
        assertEquals(
            listOf(
                ":erp:stock-api tem 201 linhas; com um consumidor só: planning (Week); sales (Sold)",
                ":erp:purchasing-api tem 202 linhas; com um consumidor só: sales (Cart)",
            ),
            ModuleGraphTest.wideContractsSplitByConsumer(modules),
        )
    }

    @Test fun contractsAndFilesStaySmall() {
        val code = { lines: Int -> (1..lines).joinToString("\n") { "val v$it = $it" } }
        val modules = graph(":erp:sales-api" to "", ":erp:stock" to "")
        file("erp/sales-api/src/main/kotlin/A.kt", code(130))
        file("erp/sales-api/src/main/kotlin/B.kt", code(130))
        file("erp/stock/src/main/kotlin/Long.kt", code(251))
        file("erp/stock/src/main/kotlin/Quiet.kt", "/*\n" + "\n".repeat(300) + "*/\n// nada\n" + code(250))
        assertEquals(
            listOf(":erp:sales-api tem 260 linhas", "Long.kt tem 251 linhas"),
            ModuleGraphTest.contractsAndFilesStaySmall(modules).sorted(),
        )
    }

    @Test fun everyPermissionLiteralIsInTheCatalog() = assertCites(
        "orders.clsoe",
        PermissionKeysTest.everyPermissionLiteralIsInTheCatalog(listOf(file("KeyFixture.ts", "const key = \"orders.clsoe\";\n"))),
    )

    @Test fun theFrontTypesListEveryKeyTheBackSends() {
        val enums = listOf("WorkAction", "PermissionKey", "Capability").joinToString(",") { """"$it":{"enum":["fixture.extra"]}""" }
        val openapi = file("openapi.json", """{"components":{"schemas":{$enums}}}""")
        assertCites("fixture.extra", PermissionKeysTest.theFrontTypesListEveryKeyTheBackSends(openapi))
    }
}
