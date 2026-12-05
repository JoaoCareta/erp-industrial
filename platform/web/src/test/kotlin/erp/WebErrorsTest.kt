package erp

import erp.shared.web.ErrorBody
import erp.shared.web.ErrorHandler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Auditoria 2.16 e 3.7: a recusa de uma entrada malformada não repete o texto interno da biblioteca. */
@Tag("unit")
class WebErrorsTest {
    @Test fun malformedInputGetsAFixedMessage() {
        assertEquals(ErrorBody("Dados inválidos"), ErrorHandler().invalid())
    }
}
