package erp.dashboard

import erp.access.Access
import erp.outsourcing.PendingServices
import erp.outsourcing.ServiceGroup
import erp.planning.AssemblyOption
import erp.planning.FactoryPlanning
import erp.planning.PlanningWeek
import erp.production.ProductionStages
import erp.production.StageTotal
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.time.Instant

data class CurrentRows<T>(val asOf:Instant,val rows:List<T>)

@RestController
@RequestMapping("/api/units/{plant}/dashboard/current")
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
class CurrentDashboard(private val access:Access,private val planning:FactoryPlanning,private val stages:ProductionStages,
                       private val outsourcing:PendingServices) {
    private fun authorize(jwt:Jwt,plant:String,source:String):String {
        access.check(jwt,"dashboard.read",plant)
        return access.check(jwt,source,plant)
    }

    @GetMapping("/materials")
    fun materials(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):PlanningWeek {
        val group=authorize(jwt,plant,"planning.read")
        access.check(jwt,"stock.read",plant)
        val week=planning.week(group,plant,Instant.now())
        return week.copy(rows=week.rows.filter { it.reorder })
    }

    @GetMapping("/stages")
    fun stages(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):CurrentRows<StageTotal> {
        authorize(jwt,plant,"production.read")
        return CurrentRows(Instant.now(),stages.rows(plant))
    }

    @GetMapping("/assembly")
    fun assembly(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):CurrentRows<AssemblyOption> {
        val group=authorize(jwt,plant,"planning.read")
        return CurrentRows(Instant.now(),planning.assembly(group,plant))
    }

    @GetMapping("/outsourcing")
    fun outsourcing(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):CurrentRows<ServiceGroup> {
        authorize(jwt,plant,"outsourcing.read")
        return CurrentRows(Instant.now(),outsourcing.rows(plant))
    }
}
