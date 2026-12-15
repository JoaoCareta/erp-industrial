package erp.outsourcing.application

import erp.access.api.RecordScope
import erp.outsourcing.domain.LotPeriod
import erp.outsourcing.domain.PartnerMovement
import erp.outsourcing.domain.PartnerStatement
import erp.outsourcing.domain.Partners
import erp.shared.kernel.PlantId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

interface PartnerRepository {
    /** Os terceiros das remessas da fábrica, com todas as grafias digitadas. */
    fun partners(plant: PlantId): Partners

    /** O que foi e voltou por grafia e unidade de contrato: os lotes do [period] e, de qualquer data, o que está em aberto hoje. */
    fun movements(plant: PlantId, period: LotPeriod): List<PartnerMovement>
}

/** O que foi entregue a cada terceiro e quanto pagar por período (pedido do cliente de 15/12/2026). Só consulta. */
@Service
class PartnerStatementService(private val partners: PartnerRepository) {
    /** Os nomes já usados, para o filtro do resumo e a sugestão na remessa. */
    fun names(plant: PlantId): List<String> = partners.partners(plant).names

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun statement(plant: PlantId, scope: RecordScope, period: LotPeriod): PartnerStatement {
        val statement = PartnerStatement.of(partners.partners(plant), partners.movements(plant, period))
        return if (scope.showsServicePrices()) statement else statement.withoutPrices()
    }
}
