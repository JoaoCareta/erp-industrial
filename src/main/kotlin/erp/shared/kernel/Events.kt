package erp.shared.kernel

/**
 * Fato ocorrido numa fábrica. Publicado na transação do comando; quem escuta reage somente depois do commit,
 * de modo que um rollback não avisa ninguém. Cada contexto publica os seus fatos de negócio na própria `api`.
 */
interface PlantEvent {
    val plant: PlantId
}

/** Um comando alterou a situação da fábrica sem um fato de negócio mais específico. */
data class PlantChanged(override val plant: PlantId) : PlantEvent

/** O catálogo do grupo mudou, o que pode alterar as leituras de todas as suas fábricas. */
data class CatalogChanged(val group: GroupId)
