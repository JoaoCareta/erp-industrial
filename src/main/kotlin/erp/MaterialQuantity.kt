package erp

import java.math.BigDecimal

private val exclusiveLimit = BigDecimal("1000000000000")

/** Positive quantities representable in the stock ledger's DECIMAL(18,6), without rounding. */
fun BigDecimal.fitsMaterialLedger(): Boolean =
    signum() > 0 && this < exclusiveLimit && stripTrailingZeros().scale() <= 6
