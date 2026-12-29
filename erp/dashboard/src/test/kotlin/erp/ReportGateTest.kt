package erp

import erp.access.api.Authorizer
import erp.dashboard.application.CurrentSituation
import erp.dashboard.application.CurrentStages
import erp.dashboard.application.REPORT_SLOTS
import erp.dashboard.application.ReportGate
import erp.outsourcing.api.PendingServices
import erp.planning.api.PlanningFortnight
import erp.planning.api.PlanningQueries
import erp.production.api.ProductionOrders
import erp.production.api.StageLocator
import erp.production.api.StageTotals
import erp.shared.kernel.Actor
import erp.shared.kernel.DomainError
import erp.shared.kernel.GroupId
import erp.shared.kernel.PlantId
import erp.stock.api.NegativeStock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus
import java.lang.reflect.Proxy
import java.time.Clock

/**
 * P5.4: o Painel ocupa no máximo [REPORT_SLOTS] conexões; quem não acha vaga recebe 503 em vez de tomar o pool. A vaga vem
 * antes da transação: quem espera ainda não abriu conexão.
 */
@Tag("unit")
class ReportGateTest {
    private val opened = mutableListOf<TransactionDefinition>()
    private val transactions = object : AbstractPlatformTransactionManager() {
        override fun doGetTransaction() = Any()

        override fun doBegin(transaction: Any, definition: TransactionDefinition) {
            opened += definition
        }

        override fun doCommit(status: DefaultTransactionStatus) = Unit

        override fun doRollback(status: DefaultTransactionStatus) = Unit
    }

    @Test fun reportsBeyondTheSlotsWaitAndThenGiveUp() {
        val gate = ReportGate(transactions, 1, 0)
        val inner = gate.read { assertThrows<DomainError.Unavailable> { gate.read { "segundo" } } }
        assertEquals("Painel ocupado; tente de novo em instantes", inner.message)
        assertEquals("liberado", gate.read { "liberado" })
        assertEquals(3, REPORT_SLOTS)
    }

    @Test fun whoWaitsForASlotHoldsNoConnection() {
        val gate = ReportGate(transactions, 1, 0)
        gate.read { assertThrows<DomainError.Unavailable> { gate.read { "segundo" } } }
        assertEquals(1, opened.size)
        assertEquals(true, opened.single().isReadOnly)
        assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ, opened.single().isolationLevel)
    }

    /** A situação atual também espera vaga: com as três ocupadas, nenhuma das cinco leituras chega a uma porta. */
    @Test fun currentReadsWaitForASlot() {
        val gate = ReportGate(transactions, REPORT_SLOTS, 0)
        AnnotationConfigApplicationContext().use { context ->
            context.beanFactory.registerSingleton("reportGate", gate)
            context.beanFactory.registerSingleton("clock", Clock.systemUTC())
            ports.forEach { context.beanFactory.registerSingleton(it.simpleName, untouched(it)) }
            context.register(CurrentStages::class.java, CurrentSituation::class.java)
            context.refresh()
            val stages = context.getBean(CurrentStages::class.java)
            val situation = context.getBean(CurrentSituation::class.java)
            val plant = PlantId("f")
            gate.read {
                gate.read {
                    gate.read {
                        assertThrows<DomainError.Unavailable> { stages.stages(Actor("i", "ana"), plant) }
                        assertThrows<DomainError.Unavailable> { situation.assembly(GroupId("g"), plant) }
                        assertThrows<DomainError.Unavailable> { situation.outsourcing(plant) }
                        assertThrows<DomainError.Unavailable> { situation.stockAlerts(plant) }
                        assertThrows<DomainError.Unavailable> { situation.fortnight(GroupId("g"), plant) }
                    }
                }
            }
        }
    }

    private val ports = listOf(
        Authorizer::class.java,
        StageLocator::class.java,
        StageTotals::class.java,
        PlanningQueries::class.java,
        PlanningFortnight::class.java,
        PendingServices::class.java,
        NegativeStock::class.java,
        ProductionOrders::class.java,
    )

    /** Porta que reprova qualquer leitura. */
    private fun untouched(port: Class<*>): Any = Proxy.newProxyInstance(port.classLoader, arrayOf(port)) { _, method, _ ->
        when (method.name) {
            "toString" -> port.simpleName
            "hashCode" -> port.hashCode()
            "equals" -> false
            else -> error("${method.name} leu sem vaga")
        }
    }
}
