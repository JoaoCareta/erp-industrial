package erp.shared.kernel

/**
 * Fato ocorrido numa fábrica. Publicado na transação do comando; quem escuta reage somente depois do commit,
 * de modo que um rollback não avisa ninguém. Cada contexto guarda os seus na própria `application`, e na `api` só o que outro
 * contexto escuta pelo tipo (ADR 0025).
 */
interface PlantEvent {
    val plant: PlantId
}

/** O catálogo do grupo mudou, o que pode alterar as leituras de todas as suas fábricas. */
data class CatalogChanged(val group: GroupId)
