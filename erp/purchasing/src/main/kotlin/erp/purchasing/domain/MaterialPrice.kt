package erp.purchasing.domain

import erp.shared.kernel.Caps
import erp.shared.kernel.Money
import erp.shared.kernel.moneyText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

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

        /** O preço a gravar, ou `null` quando [text] repete o preço [current]: a repetição não grava nem audita. */
        fun change(current: MaterialPrice?, text: String): Money? =
            moneyText(text, Caps.UNIT_PRICE) { INVALID }.takeUnless { it == current?.unitPrice }

        /** O que a auditoria registra: o preço anterior e o novo. */
        fun audited(current: MaterialPrice?, price: Money) = "${current?.unitPrice ?: "sem preço"} -> $price"
    }
}
