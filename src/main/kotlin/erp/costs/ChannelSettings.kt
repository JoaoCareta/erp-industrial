package erp.costs

import com.fasterxml.jackson.annotation.JsonInclude
import erp.ScopedProjection
import erp.access.Access
import erp.engineering.Catalog
import erp.engineering.Kind
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.JsonNode
import java.sql.ResultSet
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

/** Percentages use basis points. Monetary values use cents. Null means the seller has not supplied a rate. */
data class ChannelRates(val commission:Long?=null,val fixed:Long?=null,val payment:Long?=null,val tax:Long?=null)
data class ChannelSettings(val id:String,val name:String,val active:Boolean=false,val rates:ChannelRates=ChannelRates(),
                           val ref:Long?=null,val fixedOverride:Long?=null,
                           @get:JsonInclude(JsonInclude.Include.NON_NULL) val visibleFields:CostFields?=null)
data class ActiveSalesChannel(val id:String,val name:String)

private val defaults=mapOf("shopee" to "Shopee","ml" to "Mercado Livre","tiktok" to "TikTok Shop",
    "shein" to "SHEIN","site" to "Site próprio","whatsapp" to "WhatsApp")
private val customId=Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private const val MAX_CENTS=999_999_999_999_999L
private fun missingChannel():Nothing=throw ResponseStatusException(HttpStatus.NOT_FOUND,"Canal não encontrado")
private fun nameKey(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT)
private fun ResultSet.amount(column:String)=getLong(column).takeUnless { wasNull() }

private fun JsonNode.allow(vararg fields:String) {
    require(isObject && !isEmpty && propertyNames().all { it in fields }) { "Confira os campos informados" }
}

/** Missing members preserve the current value; explicit JSON null clears only that field. */
private fun JsonNode.amount(key:String,previous:Long?,max:Long,min:Long=0):Long? {
    val value=get(key) ?: return previous
    if (value.isNull) return null
    require(value.isIntegralNumber && value.canConvertToLong() && value.longValue() in min..max) {
        "Valor inválido para $key"
    }
    return value.longValue()
}

@Service
class ChannelDirectory(private val db:JdbcTemplate) {
    /** All plants see the same initial choices. A channel is off until its own plant enables it. */
    fun list(plant:String,productId:UUID?=null):List<ChannelSettings> {
        val result=defaults.mapValuesTo(linkedMapOf()) { (id,name)->ChannelSettings(id,name) }
        val settings=db.query("""select c.*, p.reference_cents,p.fixed_override_cents from sales_channel c
            left join product_channel_price p on p.plant_id=c.plant_id and p.channel_id=c.channel_id and p.product_id=?
            where c.plant_id=? order by c.name_key,c.channel_id""",{r,_->
            ChannelSettings(r.getString("channel_id"),r.getString("name"),r.getBoolean("active"),
                ChannelRates(r.amount("commission_bp"),r.amount("fixed_cents"),r.amount("payment_bp"),r.amount("tax_bp")),
                r.amount("reference_cents"),r.amount("fixed_override_cents"))
        },productId,plant)
        settings.forEach { result[it.id]=it }
        return result.values.toList()
    }

    /** The sale stores this display name as a historical snapshot while the channel row is locked for confirmation. */
    fun activeName(plant:String,channelId:String):String {
        val row=db.query("select name,active from sales_channel where plant_id=? and channel_id=? for update",
            {r,_-> r.getString("name") to r.getBoolean("active")},plant,channelId).singleOrNull()
            ?: defaults[channelId]?.let { it to false } ?: missingChannel()
        require(row.second) { "Canal de venda desabilitado" }
        return row.first
    }

    /** Serializes updates to the same plant, including the first use of a default channel without a stored row. */
    private fun lock(plant:String) {
        db.queryForObject("select id from plant where id=? for update",String::class.java,plant)
    }

    private fun store(plant:String,channel:ChannelSettings) {
        val rates=channel.rates
        db.update("""insert into sales_channel(plant_id,channel_id,name,name_key,active,commission_bp,fixed_cents,payment_bp,tax_bp)
            values(?,?,?,?,?,?,?,?,?) on duplicate key update name=values(name),name_key=values(name_key),active=values(active),
            commission_bp=values(commission_bp),fixed_cents=values(fixed_cents),payment_bp=values(payment_bp),tax_bp=values(tax_bp)""",
            plant,channel.id,channel.name,nameKey(channel.name),channel.active,rates.commission,rates.fixed,rates.payment,rates.tax)
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun change(plant:String,id:String,patch:JsonNode):ChannelSettings {
        patch.allow("name","active","rates")
        require(id in defaults || customId.matches(id)) { "Identificador de canal inválido" }
        lock(plant)
        val channels=list(plant)
        val previous=channels.find { it.id==id }
        val nameNode=patch.get("name")
        val name=if (nameNode==null) requireNotNull(previous?.name) { "Informe o nome do novo canal" }
            else { require(nameNode.isString) { "Informe o nome do canal" };nameNode.stringValue().trim() }
        val key=nameKey(name)
        require(name.length in 1..70 && key.isNotBlank()) { "Informe um nome de até 70 caracteres" }
        if (channels.any { it.id!=id && nameKey(it.name)==key }) throw ResponseStatusException(HttpStatus.CONFLICT,"Nome de canal já cadastrado")
        val enabled=patch.get("active")?.let { require(it.isBoolean) { "Habilitação inválida" };it.booleanValue() }
            ?: previous?.active ?: false
        val oldRates=previous?.rates ?: ChannelRates()
        val rates=patch.get("rates")?.let {
            it.allow("commission","fixed","payment","tax")
            ChannelRates(it.amount("commission",oldRates.commission,10000),it.amount("fixed",oldRates.fixed,MAX_CENTS),
                it.amount("payment",oldRates.payment,10000),it.amount("tax",oldRates.tax,10000))
        } ?: oldRates
        return ChannelSettings(id,name,enabled,rates).also { store(plant,it) }
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    fun listing(group:String,plant:String,productId:UUID,channelId:String,patch:JsonNode):ChannelSettings {
        patch.allow("ref","fixedOverride")
        lock(plant)
        val channel=list(plant,productId).find { it.id==channelId } ?: missingChannel()
        val reference=patch.amount("ref",channel.ref,MAX_CENTS,1)
        val fee=patch.amount("fixedOverride",channel.fixedOverride,MAX_CENTS)
        store(plant,channel)
        db.update("""insert into product_channel_price(group_id,plant_id,product_id,channel_id,reference_cents,fixed_override_cents)
            values(?,?,?,?,?,?) on duplicate key update reference_cents=values(reference_cents),fixed_override_cents=values(fixed_override_cents)""",
            group,plant,productId,channelId,reference,fee)
        return channel.copy(ref=reference,fixedOverride=fee)
    }
}

@RestController
@RequestMapping("/api/units/{plant}")
class ChannelSettingsApi(private val access:Access,private val catalog:Catalog,private val directory:ChannelDirectory) {
    @ScopedProjection
    @GetMapping("/sales/channels")
    fun sales(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String):List<ActiveSalesChannel> {
        access.check(jwt,"sales.read",plant)
        return directory.list(plant).filter { it.active }.map { ActiveSalesChannel(it.id,it.name) }
    }

    @ScopedProjection
    @GetMapping("/costs/channels")
    fun list(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@RequestParam(required=false) productId:UUID?):List<ChannelSettings> {
        val scope=access.unitScope(jwt,"costs.read",plant)
        if (productId!=null) catalog.get(scope.groupId,productId,Kind.product)
        val fields=scope.costFields()
        return directory.list(plant,productId).map { channel ->
            if (scope.legacy) channel else channel.copy(ref=channel.ref.takeIf { fields.prices },
                rates=if (fields.margin) channel.rates else ChannelRates(),
                fixedOverride=channel.fixedOverride.takeIf { fields.margin },visibleFields=fields)
        }
    }

    private fun writableGroup(jwt:Jwt,plant:String):String {
        access.check(jwt,"costs.read",plant)
        return access.check(jwt,"costs.write",plant)
    }

    @PatchMapping("/costs/channels/{channelId}")
    fun change(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable channelId:String,@RequestBody patch:JsonNode):ChannelSettings {
        writableGroup(jwt,plant)
        return directory.change(plant,channelId,patch)
    }

    @PatchMapping("/costs/products/{productId}/channels/{channelId}")
    fun listing(@AuthenticationPrincipal jwt:Jwt,@PathVariable plant:String,@PathVariable productId:UUID,
                @PathVariable channelId:String,@RequestBody patch:JsonNode):ChannelSettings {
        val group=writableGroup(jwt,plant)
        catalog.get(group,productId,Kind.product)
        return directory.listing(group,plant,productId,channelId,patch)
    }
}
