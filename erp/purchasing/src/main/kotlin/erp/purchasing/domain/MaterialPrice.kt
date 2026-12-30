package erp.purchasing.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.Money
import erp.shared.kernel.ensureNoConflict
import erp.shared.kernel.isAboveCap
import erp.shared.kernel.moneyText
import erp.stock.api.PriceInUse
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * Preço por unidade de uma matéria-prima, digitado para a fábrica, em reais com duas casas (ADR 0008), e o instante em que
 * foi digitado ([setAt], em UTC). Vale sobre as compras só quando é mais recente que a última delas ([prevailsOver]).
 */
data class MaterialPrice(val unitPrice: Money, val setAt: LocalDateTime) {
    /** O dia em que o preço foi digitado, no fuso da fábrica: é ele que se compara com a data da compra. */
    fun date(zone: ZoneId): LocalDate = setAt.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate()

    /** Digitado num dia depois da última compra ([last]), vale ele; no mesmo dia é empate, e o empate fica com a compra. */
    fun prevailsOver(last: Purchase?, zone: ZoneId) = last == null || date(zone) > last.date

    companion object {
        const val INVALID = "Informe o preço por unidade em reais, com até duas casas decimais"

        /** Acima do teto, a recusa diz o teto, como a tela. */
        val ABOVE_CAP = "Informe o preço por unidade de até ${Caps.amount(Caps.UNIT_PRICE)}"
        const val UNIT_CHANGED = "A unidade do material mudou. Atualize a tela e informe o preço de novo"
        const val NOT_TYPABLE = "O custo deste produto intermediário é calculado pela ficha publicada; ele não aceita preço digitado"

        /**
         * Composição, decisão 6: o produto intermediário com ficha publicada ([calculated]) tem o custo calculado pela ficha e recusa o
         * preço digitado. O produto intermediário ainda sem ficha publicada aceita, como o preço copiado do inventário.
         */
        fun requireTypable(calculated: Boolean) = ensureNoConflict(!calculated) { NOT_TYPABLE }

        /** O preço vale por unidade: a que o pedido diz ([asked]), lida na tela, precisa ser a do material na fábrica ([unit]). */
        fun requireUnit(asked: UUID, unit: UUID) = ensureNoConflict(asked == unit) { UNIT_CHANGED }

        /**
         * O preço em uso que Compras e o Estoque mostram. O produto intermediário com ficha publicada ([calculated]) tem o custo
         * calculado em Custos: o preço digitado antes da ficha, ou o de uma compra, não vale mais e nem é lido ([stored]).
         */
        fun inUse(calculated: Boolean, stored: () -> PriceInUse?): PriceInUse? = if (calculated) PriceInUse.CALCULATED else stored()

        /**
         * O preço a gravar, ou `null` quando [text] repete o preço [current] e ele já está em uso (vence a última compra
         * [last]): essa repetição não grava nem audita. Vale o mais recente: o mesmo valor que uma compra passou para trás,
         * ou empatou no mesmo dia, grava de novo, com novo instante.
         */
        fun change(current: MaterialPrice?, text: String, last: Purchase?, zone: ZoneId): Money? =
            moneyText(text, Caps.UNIT_PRICE) { if (isAboveCap(text, Caps.UNIT_PRICE)) ABOVE_CAP else INVALID }
                .takeUnless { current != null && it == current.unitPrice && current.prevailsOver(last, zone) }

        /** O que a auditoria registra: o material pelo nome, o preço anterior e o novo. */
        fun audited(material: String, current: MaterialPrice?, price: Money) = "$material: ${current?.unitPrice ?: "sem preço"} -> $price"
    }
}
