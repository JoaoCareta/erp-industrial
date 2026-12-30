package erp.access.api

import erp.shared.kernel.Actor
import erp.shared.kernel.GroupId
import erp.shared.kernel.Keyed
import erp.shared.kernel.PlantEvent
import erp.shared.kernel.PlantId
import erp.shared.kernel.Reason
import java.time.LocalDate
import java.time.ZoneId

/**
 * Exige as ações informadas na fábrica da rota `{plant}` antes de executar o handler.
 * Com [sector], a concessão também precisa valer para o setor da rota `{sector}`.
 * Com [group], o dado vale para o grupo inteiro (catálogo e fichas técnicas): a ação precisa valer, na unidade inteira,
 * em todas as unidades do grupo. Quem é administrador em todas elas é o administrador do grupo.
 * O handler recebe a concessão por um parâmetro do tipo [PlantAccess].
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class RequiresAction(vararg val actions: Permission, val sector: Boolean = false, val group: Boolean = false)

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
 * Módulo de origem dos registros de uma rota de unidade: o `id` do módulo no catálogo de permissões, mais a
 * administração. Sem [ScopedProjection], a conta gerenciada precisa do módulo inteiro (`UnitProjectionGuard`).
 */
enum class UnitModule(override val key: String) : Keyed {
    ADMINISTRATION("administration"),
    COSTS("costs"),
    DASHBOARD("dashboard"),
    ENGINEERING("engineering"),
    ORDERS("orders"),
    OUTSOURCING("outsourcing"),
    PLANNING("planning"),
    PRODUCTIVITY("productivity"),
    PURCHASES("purchases"),
    SALES("sales"),
    STOCK("stock"),
}

/**
 * Declara, no controller, o módulo das rotas `/api/units/{plant}/...`. Uma rota de unidade sem a marca falha fechada
 * para conta gerenciada; `BoundariesTest.unitRoutesDeclareTheirModule` exige a marca.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class UnitRoutes(val module: UnitModule)

/**
 * Registros e campos que uma ação alcança na fábrica: a fábrica inteira ([unrestricted]) ou alguns [sectors].
 * Um campo protegido (`<módulo>.data.<campo>`) segue o mesmo setor da linha que o contém.
 * [legacy] indica conta ainda sem política gerenciada, que enxerga todos os campos da ação concedida. [sectorGrant] diz se o
 * campo vale no setor pela concessão do próprio setor, e não pela da fábrica inteira.
 */
class RecordScope(
    val group: GroupId,
    val unrestricted: Boolean,
    val sectors: Set<String>,
    val legacy: Boolean,
    private val sectorGrant: (field: String, sector: String) -> Boolean = { _, _ -> false },
    private val fieldPermission: (field: String, sector: String?) -> Boolean,
) {
    val granted: Boolean get() = unrestricted || sectors.isNotEmpty()

    fun allows(sector: String): Boolean = unrestricted || sector in sectors

    /** Sem setor, a ação precisa valer na fábrica inteira; com setor, naquele setor. */
    fun reaches(sector: String?): Boolean = if (sector == null) unrestricted else allows(sector)

    fun allowsField(field: Permission, sector: String? = null): Boolean = reaches(sector) && fieldPermission(field.key, sector)

    /**
     * O campo vale no [sector] pela concessão do próprio setor (regra pessoal dele, equipe ou perfil do setor); o
     * administrador, o perfil da unidade inteira e a regra sem setor valem na fábrica inteira (dia na fábrica, A2-21).
     */
    fun grantsFieldIn(field: Permission, sector: String): Boolean = allowsField(field, sector) && sectorGrant(field.key, sector)

    /** O campo aparece na resposta: a conta legada vê todos; a gerenciada, só os que a política libera na fábrica inteira. */
    fun shows(vararg fields: Permission): Boolean = legacy || fields.all { allowsField(it) }
}

/** Verificações feitas pelos handlers e casos de uso além de [RequiresAction]. Toda negativa é auditada e vira 403. */
interface Authorizer {
    /** Exige a ação na fábrica inteira ou, com [sector], naquele setor. */
    fun require(actor: Actor, action: Permission, plant: PlantId, sector: String? = null): PlantAccess

    /** Escopo da ação; nega quando ela não vale em nenhum setor. */
    fun scope(actor: Actor, action: Permission, plant: PlantId): RecordScope

    /** Escopo da ação exigindo a fábrica inteira. */
    fun unitScope(actor: Actor, action: Permission, plant: PlantId): RecordScope

    /** Escopo da ação, possivelmente vazio, para quem participa da fábrica. Usado por leituras que combinam módulos. */
    fun availableScope(actor: Actor, action: Permission, plant: PlantId): RecordScope

    /** A conta tem política gerenciada (equipes e regras pessoais) na fábrica. */
    fun managed(actor: Actor, plant: PlantId): Boolean
}

/** Correção de um valor que não teria como ser desfeito: só administrador, com motivo, gravada na auditoria. */
enum class Correction(override val key: String) : Keyed {
    KIT_OPENING("stock.opening.correct"),
    INTERNAL_ESTIMATE("costs.estimate.correct"),
    ;

    override fun toString() = key
}

/** Grava a correção na auditoria do Acesso, na mesma transação do comando. */
fun interface CorrectionAudit {
    fun record(actor: Actor, correction: Correction, target: String, reason: Reason)
}

/**
 * Trecho de texto livre (o nome de um produto) num alvo de auditoria. O "/" separa os trechos do alvo: o "/" e o "%" do nome
 * vão codificados ("%2F", "%25"), e o Histórico de acessos os devolve, com o nome inteiro (revalidação R2AN01).
 */
fun auditSegment(text: String): String = text.replace("%", "%25").replace("/", "%2F")

/** Operação de negócio sensível, gravada na auditoria do Acesso com quem fez, onde e o quê (auditoria P4.4). */
enum class AuditedOperation(override val key: String) : Keyed {
    ORDER_RELEASE("production.release"),
    ORDER_CLOSE("production.close"),
    STAGE_REPORT_REVERSAL("production.report.reverse"),
    STAGE_REPORT_WORKED_CORRECTION("production.report.worked"),

    /** A recontagem de uma conferência de kits, a divergência que a refeita substituiu e a conciliação (terceiro dia, T1-18). */
    KIT_RECOUNT("production.recount"),
    KIT_RECOUNT_REPLACE("production.recount.replace"),
    KIT_RECOUNT_RESOLVE("production.recount.resolve"),

    /** A perda da unidade que terminou o roteiro do produto sem conferência, apontada na conferência (A1). */
    ORDER_FINISHED_LOSS("production.finished.loss"),

    SEPARATION_CANCEL("planning.separation.cancel"),
    STOCK_REVERSAL("stock.reverse"),

    /** Só nas linhas antigas da auditoria: o custo do inventário inicial virou o preço de Compras (Composição, 1.4). */
    STOCK_OPENING_COST_CHANGE("stock.opening-cost.change"),
    PURCHASE_REVERSAL("purchasing.reverse"),
    PURCHASE_PRICE_CHANGE("purchasing.price.change"),
    SALE_CANCEL("sales.cancel"),
    CHANNEL_CHANGE("costs.channel.change"),
    LISTING_CHANGE("costs.listing.change"),
    STAGE_RATE_CHANGE("costs.stage-rate.change"),
    BASE_PRICE_CHANGE("costs.base-price.change"),
    CATALOG_REMOVE("engineering.catalog.remove"),
    SHEET_REMOVE("engineering.sheet.remove"),
    MAINTENANCE_REVERSAL("productivity.maintenance.reverse"),
}

/** Grava a operação na auditoria do Acesso, na mesma transação do comando. */
fun interface OperationAudit {
    fun record(actor: Actor, operation: AuditedOperation, target: String, detail: String)
}

/**
 * Bloqueio da fábrica, que serializa comandos sem outra linha natural para bloquear (como a chave de uma compra). A linha é só
 * dele (`plant_lock`, ADR 0042): gravar algo da fábrica não espera por ela.
 */
fun interface PlantLock {
    fun lock(plant: PlantId)
}

/** Calendário da fábrica e concessões de fábrica inteira da conta, para leituras que filtram linhas por ação. */
interface PlantDirectory {
    fun timeZone(plant: PlantId): ZoneId

    /** Dia corrente no fuso da fábrica, limite das datas de negócio. */
    fun today(plant: PlantId): LocalDate

    /** Ações concedidas à conta na fábrica inteira, sem as que valem só para um setor. */
    fun plantActions(actor: Actor, plant: PlantId): Set<String>

    fun plants(group: GroupId): List<PlantId>
}

/** Um administrador alterou pessoas, equipes ou perfis da fábrica. */
data class AdministrationChanged(override val plant: PlantId) : PlantEvent
