package erp.costs.domain

import erp.costs.api.SaleTerms
import erp.production.api.BoardAmount
import erp.production.api.ProtectedField
import erp.shared.kernel.BasisPoints
import erp.shared.kernel.Caps
import erp.shared.kernel.Money
import erp.shared.kernel.Shown
import erp.shared.kernel.Text
import erp.shared.kernel.conflict
import erp.shared.kernel.dividedToNearest
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import erp.shared.kernel.notFound
import java.math.BigDecimal

private const val CHANNEL_NAME_MAX = 70

/** As taxas do canal, com a fixa ([fixed]) em centavos. Nulo indica que o vendedor não informou a taxa. */
data class ChannelRates(
    val commission: BasisPoints? = null,
    val fixed: Long? = null,
    val payment: BasisPoints? = null,
    val tax: BasisPoints? = null,
)

/** Canal de venda da fábrica, com a referência de preço e a taxa fixa própria do produto consultado ([ref], [fixedOverride]). */
data class ChannelSettings(
    val id: String,
    val name: String,
    val active: Boolean = false,
    val rates: ChannelRates = ChannelRates(),
    val ref: Long? = null,
    val fixedOverride: Long? = null,
) {
    fun withListing(change: ListingChange) = copy(
        ref = change.ref.applyTo(ref, "ref", MAX_CENTS, min = 1),
        fixedOverride = change.fixedOverride.applyTo(fixedOverride, "fixedOverride", MAX_CENTS),
    )

    /** As condições de venda: a referência do canal prevalece sobre o preço base [base] e a taxa fixa do produto, sobre a do canal. */
    fun terms(base: Long?) = SaleTerms(
        id,
        name,
        (ref ?: base)?.let(Money::ofCents),
        rates.commission,
        (fixedOverride ?: rates.fixed)?.let(Money::ofCents),
        rates.payment,
        rates.tax,
    )

    /** Sem preços, oculta a referência; sem margem, oculta as taxas do canal e a taxa fixa do produto. */
    fun visibleTo(fields: CostFields) = copy(
        ref = ref.takeIf { fields.prices },
        rates = if (fields.margin) rates else ChannelRates(),
        fixedOverride = fixedOverride.takeIf { fields.margin },
    )

    /**
     * Uma unidade vendida por [price] com o custo direto [direct], em centavos ([SaleOutcome]): cada taxa sobre o preço, a fixa
     * do produto no lugar da do canal, o total, o líquido e a margem. É a conta que a tela de Custos mostra a cada ajuste.
     */
    fun outcome(price: Long, direct: Long?): SaleOutcome {
        ensure(price in 0..MAX_CENTS && (direct ?: 0) in 0..MAX_CENTS) { "Informe preço e custo em centavos, de zero ao teto" }
        val fees = ChannelFees(
            share(price, rates.commission),
            fixedOverride ?: rates.fixed,
            share(price, rates.payment),
            share(price, rates.tax),
        )
        val amounts = listOf(fees.commission, fees.fixed, fees.payment, fees.tax)
        val total = amounts.takeIf { null !in it }?.sumOf { it ?: 0 }
        val net = if (total == null || direct == null) null else price - direct - total
        val margin = net?.takeIf { price > 0 }?.let { BasisPoints((it * BasisPoints.WHOLE).dividedToNearest(price)) }
        return SaleOutcome(fees, total, net, margin)
    }
}

/** O valor de cada taxa do canal numa unidade vendida, em centavos; nulo é a taxa que o canal não configurou. */
data class ChannelFees(val commission: Long?, val fixed: Long?, val payment: Long?, val tax: Long?)

/**
 * O resultado de uma unidade vendida: as taxas, o [total] delas e o líquido ([net], o preço menos o custo direto e as taxas),
 * em centavos, e a [margin] do líquido sobre o preço. Sem alguma taxa, total, líquido e margem ficam
 * indisponíveis; sem custo, líquido e margem; preço zero não tem margem.
 */
data class SaleOutcome(val fees: ChannelFees, val total: Long?, val net: Long?, val margin: BasisPoints?)

/** A parte [rate] de [cents], ao centavo mais próximo. */
private fun share(cents: Long, rate: BasisPoints?) = rate?.let { (cents * it.value).dividedToNearest(BasisPoints.WHOLE) }

/** Novo valor de um campo opcional: ausente no pedido (nulo aqui) conserva o atual; presente, mesmo nulo, substitui só aquele campo. */
data class Replacement<out T>(val value: T)

data class RatesChange(
    val commission: Replacement<BasisPoints?>? = null,
    val fixed: Replacement<Long?>? = null,
    val payment: Replacement<BasisPoints?>? = null,
    val tax: Replacement<BasisPoints?>? = null,
)

data class ChannelChange(val name: String? = null, val active: Boolean? = null, val rates: RatesChange? = null) {
    /** O que o histórico de acessos registra: o canal pelo nome e os campos enviados ([auditedFields]). */
    fun audited(channel: String) = auditedFields(
        "channel" to channel,
        "name" to name,
        "active" to active,
        "commission" to rates?.commission?.points(),
        "fixed" to rates?.fixed,
        "payment" to rates?.payment?.points(),
        "tax" to rates?.tax?.points(),
    )
}

data class ListingChange(val ref: Replacement<Long?>? = null, val fixedOverride: Replacement<Long?>? = null) {
    /**
     * O que o histórico de acessos registra: o produto e o canal pelo nome e os campos enviados ([auditedFields]), cada um com o
     * valor que tinha no canal [before].
     */
    fun audited(product: String, before: ChannelSettings) = auditedFields(
        "product" to product,
        "channel" to before.name,
        "ref" to ref?.let { swap(before.ref, it.value) },
        "fixedOverride" to fixedOverride?.let { swap(before.fixedOverride, it.value) },
    )
}

/** A troca de um valor para o histórico: `antes → depois`, vazio no lado sem valor, como a ficha da pessoa grava. */
private fun swap(before: Long?, after: Long?) = "${before ?: ""} → ${after ?: ""}"

/**
 * Alteração para o histórico de acessos: `chave=valor;...`, só os campos enviados, com o valor gravado (pontos-base,
 * centavos) e vazio no que foi apagado. O rótulo, o `%` e o `R$` ficam com a tela.
 */
private fun auditedFields(vararg fields: Pair<String, Any?>) = fields.filter { it.second != null }.joinToString(";") { (key, value) ->
    "$key=${if (value is Replacement<*>) value.value ?: "" else value}"
}

/* Inline como o `notFound` do kernel: o desvio que termina na recusa fica no método de quem chama. */
@Suppress("NOTHING_TO_INLINE")
inline fun missingChannel(): Nothing = notFound("Canal não encontrado")

/** Preço e taxa fixa em centavos seguem o teto de preço unitário do kernel. */
val MAX_CENTS = Caps.UNIT_PRICE_CENTS

private fun Replacement<Long?>?.applyTo(previous: Long?, key: String, max: Long, min: Long = 0): Long? {
    if (this == null) return previous
    value?.let { ensure(it in min..max) { "Valor inválido para $key" } }
    return value
}

private fun Replacement<BasisPoints?>?.rateOver(previous: BasisPoints?, key: String) =
    this?.points().applyTo(previous?.value, key, BasisPoints.WHOLE)?.let(::BasisPoints)

private fun Replacement<BasisPoints?>.points() = Replacement(value?.value)

object SalesChannels {
    /** Opções iniciais, iguais em todas as fábricas. Um canal fica desabilitado até a própria fábrica habilitá-lo. */
    val DEFAULTS = linkedMapOf(
        "shopee" to "Shopee",
        "ml" to "Mercado Livre",
        "tiktok" to "TikTok Shop",
        "shein" to "SHEIN",
        "site" to "Site próprio",
        "whatsapp" to "WhatsApp",
    )
    private val CUSTOM_ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    /** Chave de unicidade do nome: sem acentos e sem distinguir maiúsculas. */
    fun nameKey(name: String) = Text.key(name)

    /** O custo unitário estimado da OS, no quadro. */
    fun estimatedCost(value: BigDecimal) = BoardAmount(ProtectedField.COSTS, Shown.Label.EstimatedCost, Shown.Reais(Money.of(value)))

    /** O que o quadro mostra de um [channel] na OS: a referência (centavos) e a comissão (pontos-base) gravadas. */
    fun boardTerms(channel: String, referenceCents: BigDecimal?, commissionBp: BigDecimal?): List<BoardAmount> = listOfNotNull(
        referenceCents?.let {
            BoardAmount(ProtectedField.PRICES, Shown.Label.ReferencePrice(channel), Shown.Reais(Money.of(it.movePointLeft(2))))
        },
        commissionBp?.let { BoardAmount(ProtectedField.MARGIN, Shown.Label.Commission(channel), Shown.Percent(it.movePointLeft(2))) },
    )

    /** Canais iniciais seguidos dos personalizados; um canal gravado substitui o inicial de mesma chave, na mesma posição. */
    fun merge(stored: List<ChannelSettings>): List<ChannelSettings> {
        val result = DEFAULTS.mapValuesTo(linkedMapOf()) { (id, name) -> ChannelSettings(id, name) }
        stored.forEach { result[it.id] = it }
        return result.values.toList()
    }

    /** Os canais da fábrica com a referência e a taxa fixa que um produto tem gravadas em [listed]. */
    fun listing(plant: List<ChannelSettings>, listed: List<ChannelSettings>): List<ChannelSettings> {
        val own = listed.associateBy { it.id }
        return plant.map { own[it.id] ?: it }
    }

    /** O canal que vende: o gravado ([stored]: nome e habilitação) ou, sem linha, o inicial, que nasce desabilitado. */
    fun sellingName(id: String, stored: Pair<String, Boolean>?): String {
        val (name, active) = stored ?: DEFAULTS[id]?.let { it to false } ?: missingChannel()
        ensure(active) { "Canal de venda desabilitado" }
        return name
    }

    /**
     * O preço base para o histórico de acessos, em campos como [ChannelChange.audited]: o anterior ([before]) e o novo, vazio no
     * lado sem preço.
     */
    fun auditedBasePrice(product: String, before: Long?, cents: Long?) = auditedFields("product" to product, "price" to swap(before, cents))

    /** Preço base positivo, em centavos, até o teto; nulo apaga. */
    fun requireBasePrice(cents: Long?) =
        ensure(cents == null || cents in 1..MAX_CENTS) { "Informe um preço base positivo com até duas casas decimais" }

    /** O canal [id] entre os [channels] lidos; um identificador desconhecido falha com "Canal não encontrado". */
    fun pick(channels: List<ChannelSettings>, id: String) = channels.find { it.id == id } ?: missingChannel()

    fun requireValidId(id: String) = ensure(id in DEFAULTS || CUSTOM_ID.matches(id)) { "Identificador de canal inválido" }

    /** Aplica a alteração ao canal [id] (ou cria o canal personalizado), validando tudo antes de qualquer gravação. */
    fun change(id: String, channels: List<ChannelSettings>, change: ChannelChange): ChannelSettings {
        val previous = channels.find { it.id == id }
        val name = change.name?.let(Text::clean) ?: ensureNotNull(previous?.name) { "Informe o nome do novo canal" }
        val key = nameKey(name)
        ensure(name.length in 1..CHANNEL_NAME_MAX && key.isNotBlank()) { "Informe um nome de até $CHANNEL_NAME_MAX caracteres" }
        if (channels.any { it.id != id && nameKey(it.name) == key }) conflict("Nome de canal já cadastrado")
        val old = previous?.rates ?: ChannelRates()
        val rates = change.rates?.let {
            ChannelRates(
                it.commission.rateOver(old.commission, "commission"),
                it.fixed.applyTo(old.fixed, "fixed", MAX_CENTS),
                it.payment.rateOver(old.payment, "payment"),
                it.tax.rateOver(old.tax, "tax"),
            )
        } ?: old
        ensure(listOf(rates.commission, rates.payment, rates.tax).sumOf { it?.value ?: 0 } <= BasisPoints.WHOLE) {
            "Comissão, pagamento e imposto somam no máximo ${BasisPoints.WHOLE_TEXT}"
        }
        return ChannelSettings(id, name, change.active ?: previous?.active ?: false, rates)
    }
}
