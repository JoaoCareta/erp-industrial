package erp.outsourcing.adapters.persistence

import erp.outsourcing.application.PartnerRepository
import erp.outsourcing.domain.ContractUnit
import erp.outsourcing.domain.LotPeriod
import erp.outsourcing.domain.PartnerMovement
import erp.outsourcing.domain.Partners
import erp.outsourcing.domain.Spelling
import erp.outsourcing.domain.UnitMovement
import erp.shared.kernel.Money
import erp.shared.kernel.PlantId
import erp.shared.kernel.stored
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class JdbcPartners(private val db: JdbcTemplate) : PartnerRepository {
    override fun partners(plant: PlantId) = Partners(
        db.query(
            "select partner,max(plant_lot_number) latest from external_shipment where plant_id=? group by partner",
            { row, _ -> Spelling(row.getString("partner"), row.getLong("latest")) },
            plant.value,
        ),
    )

    /** O a pagar é o lançamento da Gestão (`outsourcing_management_posting`): preço × devolvidas, só do lote liberado. */
    override fun movements(plant: PlantId, period: LotPeriod): List<PartnerMovement> = db.query(
        """select partner,contract_unit,sum(pending>0) open_lots,sum(pending) open,sum(counted) lots,sum(if(counted,sent,0)) sent,
            sum(if(counted,returned,0)) returned,sum(if(counted,lost,0)) lost,
            sum(if(counted and released,unit_price*returned,0)) payable
        from (select s.partner,s.contract_unit,s.unit_price,s.quantity+$SUPPLIED sent,$DELIVERED returned,$LOST lost,
                $PENDING pending,s.release_event is not null released,coalesce(${period.column} between ? and ?,0) counted
            from external_shipment s where s.plant_id=?) b
        group by partner,contract_unit having lots>0 or open>0""",
        { row, _ ->
            PartnerMovement(
                row.getString("partner"),
                stored<ContractUnit>(row.getString("contract_unit")),
                row.getLong("open_lots"),
                UnitMovement(
                    row.getLong("lots"),
                    row.getLong("sent"),
                    row.getLong("returned"),
                    row.getLong("lost"),
                    row.getLong("open"),
                ),
                Money.of(row.getBigDecimal("payable")),
            )
        },
        period.from,
        period.until,
        plant.value,
    )
}
