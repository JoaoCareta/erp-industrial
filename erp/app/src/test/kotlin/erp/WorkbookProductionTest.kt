package erp

import erp.engineering.application.CatalogService
import erp.engineering.application.SheetService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.LegacyCut
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.production.application.ExecutionService
import erp.production.application.OrderCreation
import erp.production.application.OrderRelease
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.shared.kernel.RouteStep
import erp.stock.api.MovementKind
import erp.stock.application.MaterialLedgerService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.RoundingMode
import java.util.UUID

@SpringBootTest
class WorkbookProductionTest @Autowired constructor(
    private val db: JdbcTemplate,
    private val catalog: CatalogService,
    private val sheets: SheetService,
    private val stock: MaterialLedgerService,
    private val creation: OrderCreation,
    private val release: OrderRelease,
    private val execution: ExecutionService,
) {
    /** Uses the published BOM of the variant selected for printing; each fixture item receives a synthetic identity. */
    @Test @Transactional
    fun comparesReleasedRequirementsAndKanbanVolumesWithTheSelectedOrder() {
        val group = UUID.randomUUID().toString()
        val plant = "plant-$group"
        db.createGroup(group, "Ensaio")
        db.update("insert into plant(id,group_id,name) values(?,?,?)", plant, group, "Unidade")
        fun item(kind: Kind, name: String, category: UUID? = null, unit: UUID? = null) = catalog.save(
            GroupId(group),
            kind,
            ItemInput(name, name, "contagem", categoryId = category, unitId = unit),
            null,
        ).id
        val category = item(Kind.CATEGORY, "Categoria")
        val unit = item(Kind.UNIT, "un")
        val product = item(Kind.PRODUCT, "Produto")
        val materials = listOf("C", "E", "G", "T").map { column ->
            MaterialLine(item(Kind.MATERIAL, "Material $column", category, unit), unit, workbookNumber("3!${column}9"))
        }
        val pieces = (7..17).map { row ->
            LegacyCut(piecesPerPlate = workbookNumber("14!F$row").intValueExact(), minutesPerCut = workbookNumber("14!H$row")).line(
                PieceLine(
                    item(Kind.PART, "Peça $row"),
                    workbookNumber("14!D$row").intValueExact(),
                    listOf(RouteStep("Corte"), RouteStep("Limpeza"), RouteStep("Embalagem")),
                ),
            )
        } + PieceLine(item(Kind.PART, "Finalização"), 1, listOf(RouteStep("Conferir"), RouteStep("Embalar"), RouteStep("Etiquetar")))
        val draft = sheets.create(GroupId(group), product, Sheet(pieces, materials))
        val version = sheets.publishIn(db, plant, GroupId(group), product, draft, draft.revision, Actor("teste", "Responsável de ensaio"))
        val order = creation.create(
            GroupId(group),
            PlantId(plant),
            UUID.randomUUID(),
            product,
            version,
            workbookNumber("4!D5").intValueExact(),
            Actor("ensaio", "responsável"),
        )
        val requirements = listOf("G", "I", "K", "X").map { column ->
            // Excel stores K5 as a binary float; compare at the ledger's six-decimal precision.
            workbookNumber("4!${column}5").setScale(6, RoundingMode.HALF_UP).stripTrailingZeros()
        }
        for ((index, line) in order.materials.withIndex()) {
            assertEquals(requirements[index], line.required.value.stripTrailingZeros())
            stock.open(
                GroupId(group),
                PlantId(plant),
                line.materialId,
                UUID.randomUUID(),
                Actor("ensaio", "estoque"),
                requirements[index],
                line.unitId,
            )
        }
        release.release(GroupId(group), PlantId(plant), order.id, Actor("ensaio", "responsável"))
        for ((index, line) in order.materials.withIndex()) {
            val balance = stock.balance(GroupId(group), PlantId(plant), line.materialId)
            assertEquals(requirements[index], balance.reserved.value.stripTrailingZeros())
            assertEquals("0", balance.available.toString())
        }
        val board = execution.detail(PlantId(plant), order.id, Actor("ensaio", "responsável"))
        assertEquals(12, board.pieces.size)
        for ((index, piece) in board.pieces.withIndex()) {
            val printed = workbookNumber("6!D${11 + index}").intValueExact().toString()
            val kanban = workbookNumber("5!F${7 + index}").intValueExact().toString()
            assertEquals(printed, piece.total.toString())
            assertEquals(kanban, piece.steps.first().available.toString())
            assertEquals(pieces[index].steps.map { it.name }, piece.steps.map { it.name })
        }
    }
}
