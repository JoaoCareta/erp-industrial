package erp.stock.domain

import erp.shared.kernel.Money
import erp.shared.kernel.Quantity
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import erp.stock.api.PriceInUse
import erp.stock.api.PriceSource
import erp.stock.api.PurchaseOrigin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** O JSON do extrato de um material, campo a campo: o que a tela do Estoque recebe. */
@Tag("unit")
class StatementJsonTest {
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .keyedEnums().build()
    private val at = Instant.parse("2026-12-30T11:00:00Z")
    private val day = LocalDate.of(2026, 12, 29)

    private fun id(number: Long) = UUID(0, number)

    private fun text(number: Long) = "\"${id(number)}\""

    private fun q(value: String) = Quantity.of(value.toBigDecimal())

    private fun assertJson(expected: String, value: Any) =
        assertEquals(json.readTree(expected), json.readTree(json.writeValueAsString(value)))

    @Test fun theStatementCarriesEveryFieldOfTheScreen() {
        val bought = PurchaseOrigin(id(5), "Fornecedor", day)
        val undone = Movement(
            id(1), q("-2.5"), at, MovementKind.REVERSAL, id(2), id(3), id(4), id(6), "Ana", reversed = true,
            sourceKind = MovementKind.RECEIPT, sourceAt = at, orderNumber = 7, purchase = bought, sourcePurchase = bought,
        )
        val price = PriceInUse(Money.of("4.00".toBigDecimal()), PriceSource.PURCHASE, day, "Fornecedor")
        val balance = Balance(
            q("10"), q("4"), q("6"), "kg", listOf(undone), listOf(ReservationRelease(id(3), q("1"), 7)), next = "antes",
            releasesNext = "depois", priceInUse = price, stockValue = Money.of("40.00".toBigDecimal()), showsCosts = true,
        )
        val origin = """{"id":${text(5)},"supplier":"Fornecedor","date":"2026-12-29"}"""
        val movement = """{"requestId":${text(1)},"quantity":"-2.5","occurredAt":"2026-12-30T11:00:00Z","kind":"reversal",
            "sourceId":${text(2)},"orderId":${text(3)},"reportId":${text(4)},"receiptId":${text(6)},"actorName":"Ana",
            "reversed":true,"sourceKind":"receipt","sourceAt":"2026-12-30T11:00:00Z","orderNumber":7,"purchase":$origin,
            "sourcePurchase":$origin}"""
        assertJson(
            """{"physical":"10","reserved":"4","available":"6","unitCode":"kg","movements":[$movement],
            "releases":[{"orderId":${text(3)},"quantity":"1","number":7}],"opened":true,"next":"antes","releasesNext":"depois",
            "priceInUse":{"unitPrice":"4.00","source":"purchase","date":"2026-12-29","supplier":"Fornecedor"},
            "stockValue":"40.00","showsCosts":true}""",
            balance,
        )
    }

    @Test fun theMaterialWithoutMovementsIsNotOpened() {
        val none = Quantity.ZERO
        assertJson(
            """{"physical":"0","reserved":"0","available":"0","unitCode":"kg","movements":[],"releases":[],"opened":false,
            "next":null,"releasesNext":null,"priceInUse":null,"stockValue":null,"showsCosts":false}""",
            Balance(none, none, none, "kg", emptyList(), emptyList()),
        )
    }
}
