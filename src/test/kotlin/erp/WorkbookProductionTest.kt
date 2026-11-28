package erp

import erp.engineering.Catalog
import erp.engineering.ItemInput
import erp.engineering.Kind
import erp.engineering.Sheets
import erp.engineering.domain.MaterialLine
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.production.OrderActor
import erp.production.OrderExecution
import erp.production.ProductionOrders
import erp.stock.Actor
import erp.stock.MovementKind
import erp.stock.Stock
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
    private val db:JdbcTemplate, private val catalog:Catalog, private val sheets:Sheets, private val stock:Stock,
    private val orders:ProductionOrders, private val execution:OrderExecution
) {
    /** Uses the published BOM of the variant selected for printing; each fixture item receives a synthetic identity. */
    @Test @Transactional fun comparesReleasedRequirementsAndKanbanVolumesWithTheSelectedOrder() {
        val group = UUID.randomUUID().toString()
        val plant = "plant-$group"
        db.update("insert into business_group(id,name) values(?,?)",group,"Ensaio")
        db.update("insert into plant(id,group_id,name) values(?,?,?)",plant,group,"Unidade")
        fun item(kind:Kind,name:String,category:UUID?=null,unit:UUID?=null) = catalog.save(group,kind,
            ItemInput(name,name,"contagem",categoryId=category,unitId=unit),null).id
        val category = item(Kind.category,"Categoria")
        val unit = item(Kind.unit,"un")
        val product = item(Kind.product,"Produto")
        val materials = listOf("C","E","G","T").map { column ->
            MaterialLine(item(Kind.material,"Material $column",category,unit),unit,workbookNumber("3!${column}9"))
        }
        val pieces = (7..17).map { row ->
            PieceLine(item(Kind.part,"Peça $row"),workbookNumber("14!D$row").intValueExact(),listOf("Corte","Limpeza","Embalagem"),
                piecesPerPlate=workbookNumber("14!F$row").intValueExact(),minutesPerCut=workbookNumber("14!H$row"))
        } + PieceLine(item(Kind.part,"Finalização"),1,listOf("Conferir","Embalar","Etiquetar"))
        val draft = sheets.create(group,product,Sheet(pieces,materials))
        val version = sheets.publish(group,product,draft.id,draft.revision,"Responsável de ensaio")
        val order = orders.create(group,plant,UUID.randomUUID(),product,version,workbookNumber("4!D5").intValueExact(),
            OrderActor("ensaio","responsável"))
        val requirements = listOf("G","I","K","X").map { column ->
            // Excel stores K5 as a binary float; compare at the ledger's six-decimal precision.
            workbookNumber("4!${column}5").setScale(6,RoundingMode.HALF_UP).stripTrailingZeros()
        }
        for ((index,line) in order.materials.withIndex()) {
            assertEquals(requirements[index],line.required.toBigDecimal().stripTrailingZeros())
            stock.record(group,plant,line.materialId,UUID.randomUUID(),MovementKind.opening,Actor("ensaio","estoque"),
                requirements[index],line.unitId)
        }
        orders.release(plant,order.id,OrderActor("ensaio","responsável"))
        for ((index,line) in order.materials.withIndex()) {
            val balance = stock.balance(group,plant,line.materialId)
            assertEquals(requirements[index],balance.reserved.toBigDecimal().stripTrailingZeros())
            assertEquals("0",balance.available)
        }
        val board = execution.detail(plant,order.id)
        assertEquals(12,board.pieces.size)
        for ((index,piece) in board.pieces.withIndex()) {
            val printed = workbookNumber("6!D${11+index}").intValueExact().toString()
            val kanban = workbookNumber("5!F${7+index}").intValueExact().toString()
            assertEquals(printed,piece.total)
            assertEquals(kanban,piece.steps.first().available)
            assertEquals(pieces[index].steps,piece.steps.map { it.name })
        }
    }
}
