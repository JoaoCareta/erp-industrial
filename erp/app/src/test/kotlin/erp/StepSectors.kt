package erp

import erp.access.api.PlantSector
import erp.engineering.application.SheetService
import erp.engineering.domain.Draft
import erp.engineering.domain.Routing
import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/**
 * Publica [draft] na fábrica [plant], que confere o setor de cada etapa. A etapa que a fábrica ainda não reconhece ganha
 * um setor só durante a publicação: depois ele sai, e a fábrica fica com os setores que o próprio teste arrumou.
 */
fun SheetService.publishIn(
    db: JdbcTemplate,
    plant: String,
    group: GroupId,
    product: UUID,
    draft: Draft,
    revision: Int,
    actor: Actor,
    authorName: String? = null,
): Int {
    val known = Routing.knownSector(
        db.query("select id,name,production_step from sector where plant_id=?", { row, _ ->
            PlantSector(row.getString(1), row.getString(2), row.getBoolean(3))
        }, plant),
    )
    val missing = (draft.sheet.pieces.flatMap { it.steps } + draft.sheet.productSteps).filterNot(known)
        .map { (it.sectorId ?: "etapa-${it.name}") to (it.sectorId ?: it.name) }.distinctBy { it.first }
    missing.forEach { (id, name) -> db.update("insert into sector(plant_id,id,name) values(?,?,?)", plant, id, name) }
    try {
        return publish(group, product, draft.id, revision, actor, PlantId(plant), authorName)
    } finally {
        missing.forEach { (id) -> db.update("delete from sector where plant_id=? and id=?", plant, id) }
    }
}
