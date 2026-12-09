package erp.production.application

import erp.access.api.Authorizer
import erp.access.api.Permission
import erp.production.domain.ConsumptionSummary
import erp.production.domain.Economy
import erp.shared.kernel.Actor
import erp.shared.kernel.PlantId
import erp.shared.kernel.notFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Economia, excesso e economia líquida da OS por material e etapa ([Economy]). */
@Service
class OrderConsumption(private val authorizer: Authorizer, private val orders: OrderRepository, private val reports: StageReports) {
    /**
     * Os materiais valem para a OS inteira: quem alcança só alguns setores não encontra a OS, como na leitura recortada. O R$
     * fica com quem vê os custos das OS.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun summary(actor: Actor, plant: PlantId, id: UUID): ConsumptionSummary {
        val reading = authorizer.scope(actor, Permission.ORDERS_OPEN, plant)
        if (!reading.unrestricted) notFound("OS ausente nesta unidade")
        val order = orders.required(plant, id)
        val rows = reports.materials(plant, id)
        val showCosts = reading.allowsField(Permission.ORDERS_COSTS)
        return Economy.of(order, reports.forOrder(plant, id, rows), rows, orders.closure(plant, id), showCosts)
    }
}
