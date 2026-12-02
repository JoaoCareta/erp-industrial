package erp.access.api

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import java.time.ZoneId
import java.util.UUID

/**
 * Exige as ações informadas na fábrica da rota `{plant}` antes de executar o handler.
 * Com [sector], a concessão também precisa valer para o setor da rota `{sector}`.
 * O handler recebe a concessão por um parâmetro do tipo [PlantAccess].
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class RequiresAction(vararg val actions: String, val sector: Boolean = false)

/** Concessão vigente da conta na fábrica, com o nome da pessoa para o histórico da operação. */
data class PlantAccess(val plant: PlantId, val group: GroupId, val actor: Actor, val actorName: String)

/**
 * Handler que projeta cada registro e campo devolvido pelo [RecordScope] da pessoa.
 * Rotas de unidade sem esta marca exigem a unidade inteira e todos os campos do módulo (veja `UnitProjectionGuard`).
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ScopedProjection

/**
 * Registros e campos que uma ação alcança na fábrica: a fábrica inteira ([unrestricted]) ou alguns [sectors].
 * Um campo protegido (`<módulo>.data.<campo>`) segue o mesmo setor da linha que o contém.
 * [legacy] indica conta ainda sem política gerenciada, que enxerga todos os campos da ação concedida.
 */
class RecordScope(
    val group: GroupId,
    val unrestricted: Boolean,
    val sectors: Set<String>,
    val legacy: Boolean,
    private val fieldPermission: (field: String, sector: String?) -> Boolean,
) {
    val granted: Boolean get() = unrestricted || sectors.isNotEmpty()

    fun allows(sector: String): Boolean = unrestricted || sector in sectors

    fun allowsField(field: String, sector: String? = null): Boolean =
        (if (sector == null) unrestricted else allows(sector)) && fieldPermission(field, sector)
}

/** Verificações feitas pelos handlers e casos de uso além de [RequiresAction]. Toda negativa é auditada e vira 403. */
interface Authorizer {
    /** Exige a ação na fábrica inteira ou, com [sector], naquele setor. */
    fun require(actor: Actor, action: String, plant: PlantId, sector: String? = null): PlantAccess

    /** Escopo da ação; nega quando ela não vale em nenhum setor. */
    fun scope(actor: Actor, action: String, plant: PlantId): RecordScope

    /** Escopo da ação exigindo a fábrica inteira. */
    fun unitScope(actor: Actor, action: String, plant: PlantId): RecordScope

    /** Escopo da ação, possivelmente vazio, para quem participa da fábrica. Usado por leituras que combinam módulos. */
    fun availableScope(actor: Actor, action: String, plant: PlantId): RecordScope

    /** A conta tem política gerenciada (equipes e regras pessoais) na fábrica. */
    fun managed(actor: Actor, plant: PlantId): Boolean
}

/** Ações operacionais concedidas por fábrica. Os nomes coincidem com a tabela `action`. */
object Actions {
    const val ACCESS_OPERATIONS = "access.operations"
    const val COSTS_READ = "costs.read"
    const val COSTS_SIMULATE = "costs.simulate"
    const val COSTS_WRITE = "costs.write"
    const val DASHBOARD_MANAGEMENT = "dashboard.management"
    const val DASHBOARD_READ = "dashboard.read"
    const val ENGINEERING_EDIT = "engineering.edit"
    const val ENGINEERING_PUBLISH = "engineering.publish"
    const val ENGINEERING_READ = "engineering.read"
    const val ORDERS_OPEN = "orders.open"
    const val OUTSOURCING_READ = "outsourcing.read"
    const val OUTSOURCING_WRITE = "outsourcing.write"
    const val PLANNING_READ = "planning.read"
    const val PLANNING_WRITE = "planning.write"
    const val PRODUCTION_CLOSE = "production.close"
    const val PRODUCTION_CORRECT = "production.correct"
    const val PRODUCTION_CREATE = "production.create"
    const val PRODUCTION_READ = "production.read"
    const val PRODUCTION_RECEIVE = "production.receive"
    const val PRODUCTION_RELEASE = "production.release"
    const val PRODUCTION_REPORT = "production.report"
    const val PURCHASES_READ = "purchases.read"
    const val PURCHASES_WRITE = "purchases.write"
    const val SALES_READ = "sales.read"
    const val SALES_WRITE = "sales.write"
    const val STOCK_READ = "stock.read"
    const val STOCK_WRITE = "stock.write"
    const val TEAM_READ = "team.read"
}

/** Bloqueio da linha da fábrica, que serializa comandos sem outra linha natural para bloquear (como a chave de uma compra). */
fun interface PlantLock {
    fun lock(plant: PlantId)
}

/** Calendário da fábrica e concessões de fábrica inteira da conta, para leituras que filtram linhas por ação. */
interface PlantDirectory {
    fun timeZone(plant: PlantId): ZoneId

    /** Ações concedidas à conta na fábrica inteira, sem as que valem só para um setor. */
    fun plantActions(actor: Actor, plant: PlantId): Set<String>

    fun plants(group: GroupId): List<PlantId>
}

/** Um administrador alterou pessoas, equipes ou perfis da fábrica. */
data class AdministrationChanged(override val plant: PlantId) : PlantEvent

/** Um administrador concedeu ou revogou uma ação operacional para uma conta. */
data class OperationalAccessDecided(override val plant: PlantId, val account: UUID, val action: String, val enabled: Boolean) : PlantEvent
