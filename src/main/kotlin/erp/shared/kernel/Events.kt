package erp.shared.kernel

/**
 * Fato de integração: um comando alterou a situação desta fábrica. Publicado na transação do comando;
 * quem escuta reage somente depois do commit, de modo que um rollback não avisa ninguém.
 */
data class PlantChanged(val plant: PlantId)

/** O catálogo do grupo mudou, o que pode alterar as leituras de todas as suas fábricas. */
data class CatalogChanged(val group: GroupId)
