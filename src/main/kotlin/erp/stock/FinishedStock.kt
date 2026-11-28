package erp.stock

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

data class KitBalance(val opening: Long, val produced: Long, val sold: Long, val disputed: Long = 0,
                      val reserved: Long = 0, val returned: Long = 0) {
    val physical get() = opening + produced - sold + returned
    val available get() = (physical - reserved - disputed).coerceAtLeast(0)
}

/** The product account serializes receipts, sales and opening inventory across orders in one factory. */
@Service
class FinishedStock(private val db: JdbcTemplate) {
    fun balance(plant: String, product: UUID): KitBalance =
        db.query("select opening,produced,sold+sale_returned,disputed,sale_reserved,sale_returned from finished_stock where plant_id=? and product_id=?",
            { r,_ -> KitBalance(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getLong(6)) },
            plant,product).singleOrNull() ?: KitBalance(0,0,0)

    @Transactional(propagation = Propagation.MANDATORY)
    fun lock(plant: String, product: UUID) {
        db.update("""insert into finished_stock(plant_id,product_id) values(?,?)
            on duplicate key update product_id=values(product_id)""",plant,product)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun receive(plant: String, product: UUID, quantity: Int) {
        lock(plant,product)
        db.update("update finished_stock set produced=produced+? where plant_id=? and product_id=?",quantity,plant,product)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun adjust(plant: String, product: UUID, delta: Int, disputedChange: Int) {
        db.update("update finished_stock set produced=produced+?,disputed=disputed+? where plant_id=? and product_id=?",
            delta,disputedChange,plant,product)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun reserveSale(plant: String, product: UUID, quantity: Int) {
        val changed = db.update("""update finished_stock set sale_reserved=sale_reserved+? where plant_id=? and product_id=?
            and opening+produced-sold-sale_reserved-disputed>=?""",quantity,plant,product,quantity)
        if (changed != 1) throw ResponseStatusException(HttpStatus.CONFLICT,"Saldo de acabados insuficiente")
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun dispatchSale(plant: String, product: UUID, quantity: Int) {
        val changed=db.update("""update finished_stock set sale_reserved=sale_reserved-?,sold=sold+?
            where plant_id=? and product_id=? and sale_reserved>=? and opening+produced-sold-disputed>=?""",
            quantity,quantity,plant,product,quantity,quantity)
        if(changed!=1) throw ResponseStatusException(HttpStatus.CONFLICT,"Saldo físico comprometido pela recontagem")
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun cancelSale(plant: String, product: UUID, quantity: Int) {
        db.update("update finished_stock set sale_reserved=sale_reserved-? where plant_id=? and product_id=?",quantity,plant,product)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun inspectReturn(plant: String, product: UUID, good: Int) {
        db.update("update finished_stock set sold=sold-?,sale_returned=sale_returned+? where plant_id=? and product_id=?",
            good,good,plant,product)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun open(plant: String, product: UUID, request: UUID, quantity: Int, actor: Actor) {
        lock(plant,product)
        val changed = db.update("""update finished_stock set opening=?,opening_request=?,opening_actor=?,opening_issuer=?,
            opened_at=utc_timestamp(6) where plant_id=? and product_id=? and opening_request is null""",
            quantity,request,actor.subject,actor.issuer,plant,product)
        if (changed == 0 && db.queryForObject("""select count(*) from finished_stock where plant_id=? and product_id=?
            and opening_request=? and opening=?""",Int::class.java,plant,product,request,quantity) != 1)
            throw ResponseStatusException(HttpStatus.CONFLICT,"Inventário inicial já registrado")
    }
}
