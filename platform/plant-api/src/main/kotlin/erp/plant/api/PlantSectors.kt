package erp.plant.api

import erp.shared.kernel.PlantId
import erp.shared.kernel.SectorParameter
import java.util.UUID

/**
 * Setor cadastrado na fábrica; [productionStep] falso marca setor que não é etapa do roteiro (administrativo, comercial);
 * [parameters] são os campos que o cartão da etapa desse setor mostra na ficha; [revision] avança a cada alteração (ADR 0043).
 */
data class PlantSector(
    val id: String,
    val name: String,
    val productionStep: Boolean = true,
    val parameters: List<SectorParameter> = emptyList(),
    val revision: Int = 1,
)

/** Setores da fábrica, usados para situar as etapas livres dos roteiros. */
fun interface PlantSectors {
    fun sectors(plant: PlantId): List<PlantSector>
}

/** Setor da unidade; o que não é etapa da produção (administrativo, comercial) fica fora do roteiro da Engenharia. */
data class Sector(val id: String, val name: String, val productionStep: Boolean = true)

/**
 * Os setores sem os parâmetros, para o Acesso: a conta de autorização só usa o [Sector.id]; o nome e a marca de etapa são
 * para mostrar.
 */
interface SectorNames {
    fun names(plant: PlantId): List<Sector>

    /** Como [names], para várias fábricas de uma vez; a fábrica sem setor fica fora do mapa. */
    fun names(plants: Collection<PlantId>): Map<PlantId, List<Sector>>
}

/**
 * Setor novo da unidade. Com o mesmo nome da etapa do roteiro, ele reconhece os apontamentos dessa etapa. O [id] enviado é
 * só a chave de reenvio; o setor ganha o código tirado do nome.
 */
data class SectorInput(val name: String, val productionStep: Boolean = true, val id: UUID? = null)

/** Troca num setor já cadastrado: a marca de etapa da produção e os parâmetros; nulo mantém o que está. */
data class SectorChange(
    val productionStep: Boolean? = null,
    val parameters: List<SectorParameter>? = null,
    /** A revisão que a tela mostrava; só a troca que nada muda passa sem ela (ADR 0043). */
    val revision: Int? = null,
)

/** O [sector] como ficou; [changed] falso é a repetição, que nada gravou e por isso não se audita nem se publica. */
data class SavedSector(val sector: PlantSector, val changed: Boolean)

/**
 * O cadastro dos setores, gravado na transação de quem administra a unidade: o Acesso trava o grupo, exige o administrador,
 * confere que nada dele usa o setor, audita e publica.
 */
interface SectorRegistry {
    fun create(plant: PlantId, input: SectorInput): SavedSector

    fun update(plant: PlantId, id: String, change: SectorChange): SavedSector

    fun remove(plant: PlantId, id: String)
}
