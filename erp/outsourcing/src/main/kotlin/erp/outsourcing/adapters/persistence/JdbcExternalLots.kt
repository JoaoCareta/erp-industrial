package erp.outsourcing.adapters.persistence

import erp.outsourcing.application.ExternalLotRepository
import erp.outsourcing.application.LotLabel
import erp.outsourcing.application.LotQuery
import erp.outsourcing.application.LotSummary
import erp.outsourcing.application.PendingBalance
import erp.outsourcing.domain.Closure
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.Delivery
import erp.outsourcing.domain.Dispatch
import erp.outsourcing.domain.ExternalLot
import erp.outsourcing.domain.LotPeriod
import erp.outsourcing.domain.LotState
import erp.outsourcing.domain.PeriodOf
import erp.outsourcing.domain.ReturnTarget
import erp.outsourcing.domain.Supplement
import erp.outsourcing.domain.stepTarget
import erp.production.api.PartnerStep
import erp.shared.adapters.persistence.authors
import erp.shared.adapters.persistence.one
import erp.shared.kernel.Actor
import erp.shared.kernel.FilteredQuery
import erp.shared.kernel.IN_CHUNK
import erp.shared.kernel.Money
import erp.shared.kernel.OrderLabel
import erp.shared.kernel.Page
import erp.shared.kernel.PlantId
import erp.shared.kernel.Search
import erp.shared.kernel.pageCursor
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

/*
 * O pendente de cada lote `s`, a conta de `ExternalLot.pending` (no contrato por conclusão, enviado − devolvidas; senão, o
 * saldo com o terceiro, enviado − devolvidas − perdas + complementos; o lote por conclusão já liberado, inclusive o encerrado com
 * a perda, não tem pendente), lido pela chave do lote: a view
 * `external_lot_balance` soma os retornos da tabela inteira antes de filtrar a fábrica. É a única cópia da conta no SQL.
 */
private const val OF_LOT = "plant_id=s.plant_id and shipment_id=s.id"
internal const val DELIVERED = "(select coalesce(sum(returned),0) from external_return where $OF_LOT)"
internal const val LOST = "(select coalesce(sum(lost),0) from external_return where $OF_LOT)"
internal const val SUPPLIED = "(select coalesce(sum(quantity),0) from external_supplement where $OF_LOT)"
private const val BALANCE = "s.quantity-$DELIVERED-if(s.release_on_completion,0,$LOST-$SUPPLIED)"

/** A remessa do kit em que o terceiro faz todas as etapas do produto; com etapa, ela segue no roteiro da OS. */
private const val WHOLE_KIT = "s.contract_unit='kit' and s.step_index is null"
internal const val PENDING = "if(s.release_on_completion and s.release_date is not null,0,$BALANCE)"

/**
 * Os lotes ainda não somados no total da fábrica, pelo índice deles. Sem a indicação, logo depois de somar vários lotes o banco
 * superestima o que o índice traz e lê todos os da fábrica pela chave primária (ADR 0051).
 */
internal const val UNSETTLED =
    "external_shipment s force index (ix_external_shipment_settled_at) where s.plant_id=? and s.settled_at is null"

/** A situação do lote em SQL, a mesma de `ExternalLot.state`. */
private const val STATE = "case when $PENDING=0 then 'closed' when $DELIVERED>0 then 'partial' else 'open' end"

/** A coluna do dia que o período conta; o lote ainda não liberado não tem o da liberação e fica fora dele. */
internal val LotPeriod.column get() = when (by) {
    PeriodOf.RELEASE -> "s.release_date"
    PeriodOf.DISPATCH -> "s.shipped"
}

private const val HEAD = "select s.*,(select c.id from external_closure c where c.plant_id=s.plant_id and c.shipment_id=s.id) closure from"
private const val HEADS = "$HEAD external_shipment s where s.plant_id=?"
private const val NEWEST = "s.shipped desc,s.plant_lot_number desc"

/*
 * Mesma busca da tela: OS (rótulo de OrderLabel), lote, terceiro e peça ou produto do kit, gravados no envio, sem diferenciar
 * caixa nem acento. O `if` evita que o lpad corte um número com mais dígitos que o rótulo.
 */
private const val LABEL = "concat_ws(' ',concat('OS-',if(length(s.order_number)<${OrderLabel.DIGITS}," +
    "lpad(s.order_number,${OrderLabel.DIGITS},'0'),s.order_number)),s.plant_lot_number,s.partner,s.lot_name)"

@Repository
class JdbcExternalLots(private val db: JdbcTemplate) : ExternalLotRepository {
    override fun lots(plant: PlantId, id: UUID?): List<ExternalLot> =
        if (id == null) shipments(plant, "$HEADS order by $NEWEST", plant.value) else shipments(plant, "$HEADS and s.id=?", plant.value, id)

    /** O lote já somado no total está encerrado: sem pedir os encerrados, a página nem os lê ([UNSETTLED]). */
    override fun page(plant: PlantId, query: LotQuery, spellings: List<String>?, cursor: String?): Page<ExternalLot> {
        val after = pageCursor(cursor, 2) { listOf(LocalDate.parse(it[0]), it[1].toLong()) }
        val open = query.states != null && LotState.CLOSED !in query.states
        val (sql, args) = FilteredQuery(if (open) "$HEAD $UNSETTLED" else HEADS, plant.value)
            .and(Search.like(LABEL), query.search?.let(Search::contains))
            .andAll("s.partner in (${spellings.orEmpty().joinToString(",") { "?" }})", spellings)
            .andAll("${query.period.column} between ? and ?", listOf(query.period.from, query.period.until))
            .andAll("$STATE in (${query.states.orEmpty().joinToString(",") { "?" }})", query.states?.map { it.key })
            .before("s.shipped,s.plant_lot_number", after)
            .page(NEWEST, Page.SIZE + 1)
        return Page.of(shipments(plant, sql, *args)) { listOf(it.date, it.lotNumber) }
    }

    /** Os lotes já somados ([release]) vêm do total deles; os outros, um a um. */
    override fun summary(plant: PlantId): List<LotSummary> = db.query(
        """select contract_unit,sum(lots) lots,sum(planned) planned,sum(delivered) delivered,sum(lost) lost,sum(pending) pending
        from (select contract_unit,lots,planned,delivered,lost,0 pending from external_settled_total where plant_id=?
            union all select s.contract_unit,1,s.quantity,$DELIVERED,$LOST,$PENDING
            from $UNSETTLED) b
        group by contract_unit order by contract_unit""",
        { row, _ ->
            LotSummary(
                row.getString("contract_unit"),
                row.getLong("lots"),
                row.getLong("planned"),
                row.getLong("delivered"),
                row.getLong("pending"),
                row.getLong("lost"),
            )
        },
        plant.value,
        plant.value,
    )

    /** Os lotes de [sql] (a partir de [HEADS]), com os retornos e complementos só deles. */
    private fun shipments(plant: PlantId, sql: String, vararg args: Any): List<ExternalLot> {
        val heads = db.query(sql, { row, _ -> head(row) }, *args).toList()
        if (heads.isEmpty()) return emptyList()
        val ids = heads.map { it.id }
        val among = " and shipment_id in (" + ids.joinToString(",") { "?" } + ")"
        val deliveries = db.query("select * from external_return where plant_id=?$among order by received,id", { row, _ ->
            row.getObject("shipment_id", UUID::class.java) to Delivery(
                row.getObject("id", UUID::class.java),
                row.getObject("received", LocalDate::class.java),
                row.getInt("returned"),
                row.getInt("lost"),
                row.getString("note"),
                row.getObject("kit_receipt_id", UUID::class.java),
            )
        }, plant.value, *ids.toTypedArray()).groupBy({ it.first }, { it.second })
        val supplements = db.query("select * from external_supplement where plant_id=?$among order by supplied,id", { row, _ ->
            row.getObject("shipment_id", UUID::class.java) to Supplement(
                row.getObject("id", UUID::class.java),
                row.getObject("supplied", LocalDate::class.java),
                row.getInt("quantity"),
                row.getString("note"),
            )
        }, plant.value, *ids.toTypedArray()).groupBy({ it.first }, { it.second })
        return heads.map { it.copy(deliveries = deliveries[it.id].orEmpty(), supplements = supplements[it.id].orEmpty()) }
    }

    override fun authors(plant: PlantId, ids: Collection<UUID>): Map<UUID, String> =
        db.authors("select id,display_actor from external_shipment_author", plant, ids)

    override fun orderOf(plant: PlantId, shipment: UUID): UUID? = db.queryForList(
        "select order_id from external_shipment where plant_id=? and id=?",
        UUID::class.java,
        plant.value,
        shipment,
    ).singleOrNull()

    override fun pendingKits(plant: PlantId, order: UUID): Long = db.one(
        "select coalesce(sum($PENDING),0) from external_shipment s where s.plant_id=? and s.order_id=? and $WHOLE_KIT",
        Long::class.java,
        plant.value,
        order,
    )

    override fun returnedKits(plant: PlantId, orders: Collection<UUID>): Map<UUID, Long> = orders.chunked(IN_CHUNK).flatMap { chunk ->
        db.query(
            """select kit_order_id,sum(returned) from external_return where plant_id=?
                and kit_order_id in (${chunk.joinToString(",") { "?" }}) and kit_receipt_id is not null group by kit_order_id""",
            { row, _ -> row.getObject(1, UUID::class.java) to row.getLong(2) },
            plant.value,
            *chunk.toTypedArray(),
        )
    }.toMap()

    /**
     * As mandadas (lote e complementos), devolvidas e perdidas de cada etapa feita por terceiros e o serviço reconhecido (preço
     * unitário × devolvidas, o `ExternalLot.serviceOnReturned`), somados por OS e etapa ([stepTarget]). Os lotes do kit
     * inteiro vêm juntos: os kits mandados levam as prontas da OS. O lote antigo por peça fica de fora.
     */
    override fun partnerSteps(plant: PlantId, orders: Collection<UUID>): Map<UUID, List<PartnerStep>> =
        orders.distinct().chunked(IN_CHUNK).flatMap { chunk ->
            db.query(
                """select order_id,contract_unit,piece_index,step_index,sum(sent) sent,sum(returned) returned,sum(lost) lost,
                sum(service) service
                from (select s.order_id,s.contract_unit,s.piece_index,s.step_index,s.quantity+$SUPPLIED sent,
                    $DELIVERED returned,$LOST lost,s.unit_price*$DELIVERED service
                    from external_shipment s where s.plant_id=? and (s.step_index is not null or s.contract_unit='kit')
                    and s.order_id in (${chunk.joinToString(",") { "?" }})) b
                group by order_id,contract_unit,piece_index,step_index""",
                { row, _ ->
                    row.getObject("order_id", UUID::class.java) to PartnerStep(
                        checkNotNull(row.step()) { "Lote por peça sem etapa entre as etapas de terceiros" },
                        row.getLong("sent"),
                        row.getLong("returned"),
                        row.getLong("lost"),
                        Money.of(row.getBigDecimal("service")),
                    )
                },
                plant.value,
                *chunk.toTypedArray(),
            )
        }.groupBy({ it.first }, { it.second })

    override fun pending(plant: PlantId): List<PendingBalance> = db.query(
        """select s.id,s.plant_lot_number,s.order_id,s.partner,s.contract_unit,s.quantity,$PENDING pending
        from $UNSETTLED having pending>0""",
        { row, _ ->
            PendingBalance(
                row.getObject("id", UUID::class.java),
                row.getLong("plant_lot_number"),
                row.getObject("order_id", UUID::class.java),
                row.getString("partner"),
                stored<ContractUnit>(row.getString("contract_unit")),
                row.getInt("quantity"),
                row.getInt("pending"),
            )
        },
        plant.value,
    )

    override fun insert(plant: PlantId, id: UUID, dispatch: Dispatch, label: LotLabel, actor: Actor) {
        db.update(
            """insert into external_shipment(plant_id,id,order_id,piece_index,partner,shipped,quantity,unit_price,actor_subject,
            actor_issuer,contract_unit,order_number,lot_name,step_index) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, id, dispatch.orderId, dispatch.pieceIndex, dispatch.partner, dispatch.date, dispatch.quantity,
            dispatch.unitPrice.amount, actor.subject, actor.issuer, dispatch.unit.key, label.orderNumber, label.name, dispatch.stepIndex,
        )
    }

    override fun insert(plant: PlantId, shipment: UUID, delivery: Delivery, movement: UUID?, kitOrder: UUID?, actor: Actor) {
        db.update(
            """insert into external_return(plant_id,shipment_id,id,received,returned,lost,note,actor_subject,actor_issuer,
            stock_movement_id,kit_order_id,kit_receipt_id) values(?,?,?,?,?,?,?,?,?,?,?,?)""",
            plant.value, shipment, delivery.id, delivery.date, delivery.returned, delivery.lost, delivery.note, actor.subject, actor.issuer,
            movement, kitOrder, delivery.kitReceiptId,
        )
    }

    override fun insert(plant: PlantId, shipment: UUID, closure: Closure, actor: Actor) {
        db.update(
            "insert into external_closure(plant_id,id,shipment_id,closed_on,actor_subject,actor_issuer) values(?,?,?,?,?,?)",
            plant.value,
            closure.id,
            shipment,
            closure.on,
            actor.subject,
            actor.issuer,
        )
    }

    /**
     * O lote liberado não tem pendente nem recebe mais lançamento (os gatilhos da V9 o recusam): sai das leituras dos em aberto e
     * entra uma vez no total, que é a última trava do comando, por ser de todos os lotes da fábrica. O lote que não passar por aqui,
     * como o do contrato antigo, que nunca é liberado, segue contado um a um, com o mesmo resultado.
     *
     * A soma do lote é lida antes e vai pronta na gravação: com o `select` dentro do `insert`, o retrato dele ficaria mais velho que
     * a linha do total que outro lote acabou de mudar, e o banco recusaria a gravação (erro 1020, ADR 0051).
     */
    override fun release(plant: PlantId, shipment: UUID, on: LocalDate, event: UUID) {
        val released = db.update(
            """update external_shipment set release_date=?,release_event=?,settled_at=utc_timestamp(6)
            where plant_id=? and id=? and release_event is null""",
            on,
            event,
            plant.value,
            shipment,
        )
        if (released == 0) return
        val sums = db.one(
            "select s.contract_unit,s.quantity,$DELIVERED,$LOST from external_shipment s where s.plant_id=? and s.id=?",
            { row, _ -> arrayOf<Any>(row.getString(1), row.getLong(2), row.getLong(3), row.getLong(4)) },
            plant.value,
            shipment,
        )
        db.update(
            """insert into external_settled_total(plant_id,contract_unit,lots,planned,delivered,lost) values(?,?,1,?,?,?)
            on duplicate key update lots=lots+values(lots),planned=planned+values(planned),delivered=delivered+values(delivered),
            lost=lost+values(lost)""",
            plant.value,
            *sums,
        )
    }

    override fun insert(plant: PlantId, shipment: UUID, supplement: Supplement, actor: Actor) {
        db.update(
            """insert into external_supplement(plant_id,shipment_id,id,supplied,quantity,note,actor_subject,actor_issuer)
            values(?,?,?,?,?,?,?,?)""",
            plant.value, shipment, supplement.id, supplement.date, supplement.quantity, supplement.note,
            actor.subject, actor.issuer,
        )
    }
}

private fun ResultSet.step() =
    stepTarget(stored<ContractUnit>(getString("contract_unit")), getInt("piece_index"), getObject("step_index", Int::class.javaObjectType))

private fun head(row: ResultSet): ExternalLot {
    val material = row.getObject("material_id", UUID::class.java)
    val unit = row.getObject("material_unit", UUID::class.java)
    return ExternalLot(
        row.getObject("id", UUID::class.java), row.getObject("order_id", UUID::class.java), row.getInt("piece_index"),
        row.getString("partner"), row.getObject("shipped", LocalDate::class.java), row.getInt("quantity"),
        Money.of(row.getBigDecimal("unit_price")), stored<ContractUnit>(row.getString("contract_unit")),
        row.getObject("release_date", LocalDate::class.java), emptyList(), emptyList(), row.getLong("plant_lot_number"),
        row.getBoolean("release_on_completion"), if (material != null && unit != null) ReturnTarget(material, unit) else null,
        row.getObject("step_index", Int::class.javaObjectType), row.getObject("release_event", UUID::class.java),
        row.getObject("closure", UUID::class.java),
    )
}
