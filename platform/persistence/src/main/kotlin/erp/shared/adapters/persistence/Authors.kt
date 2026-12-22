package erp.shared.adapters.persistence

import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.PlantId
import org.springframework.jdbc.core.JdbcOperations
import java.util.UUID

/**
 * O nome de quem registrou cada um dos [ids] da fábrica (achado 18 do manual). [select] é o `select id,display_actor from` na visão de
 * autor do próprio contexto; o registro sem conta conhecida fica fora do mapa.
 */
fun JdbcOperations.authors(select: String, plant: PlantId, ids: Collection<UUID>): Map<UUID, String> =
    ids.chunked(IN_CHUNK).flatMap { chunk ->
        query(
            "$select where plant_id=? and id in (${chunk.joinToString(",") { "?" }}) and display_actor is not null",
            { row, _ -> row.getObject("id", UUID::class.java) to row.getString("display_actor") },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()
