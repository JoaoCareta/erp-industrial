package erp

import erp.production.domain.PartCount
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

/** O que uma OS encerrada soma de cada peça (ADR 0045). */
@Tag("unit")
class PartCountTest {
    private val wall = UUID.randomUUID()
    private val roof = UUID.randomUUID()
    private val door = UUID.randomUUID()

    /** As usadas nos kits da OS e as das separações dela somam na mesma peça; a que só as separações usaram também entra. */
    @Test fun theUsedPartsOfTheKitsAndOfTheSeparationsAddUp() = assertEquals(
        mapOf(wall to PartCount(20, 12), roof to PartCount(5, 0), door to PartCount(0, 3)),
        PartCount.of(mapOf(wall to 20L, roof to 5L), mapOf(wall to 8L), mapOf(wall to 4L, door to 3L)),
    )

    /** A peça com zero fica na soma: o Estoque continua a mostrá-la como movimentada. */
    @Test fun aPartWithNothingLeftStaysInTheCount() {
        val counted = PartCount.of(mapOf(wall to 0L), emptyMap(), mapOf(door to 0L))
        assertEquals(mapOf(wall to PartCount(0, 0), door to PartCount(0, 0)), counted)
    }
}
