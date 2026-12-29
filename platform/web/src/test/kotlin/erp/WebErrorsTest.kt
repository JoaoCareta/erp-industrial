package erp

import erp.shared.kernel.DomainError
import erp.shared.web.ErrorBody
import erp.shared.web.ErrorHandler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.dao.CannotAcquireLockException
import org.springframework.http.ResponseEntity
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver

/** Auditoria 2.16 e 3.7: a recusa de uma entrada malformada não repete o texto interno da biblioteca. */
@Tag("unit")
class WebErrorsTest {
    @Test fun malformedInputGetsAFixedMessage() {
        assertEquals(ErrorBody("Dados inválidos."), ErrorHandler().invalid())
    }

    /** Volta ao 10/10, 2.1: a chave única violada é um 409 de mensagem fixa, não um 500 que cita a chave. */
    @Test fun aDuplicateKeyIsAConflictThatDoesNotQuoteTheKey() {
        val response = ErrorHandler().duplicate()
        assertEquals(409, response.statusCode.value())
        assertEquals(ErrorBody("Já existe um cadastro com esses dados."), response.body)
    }

    /** A trava que o banco não deu, como a do impasse entre duas gravações, pede para tentar de novo, sem citar o banco. */
    @Test fun aLockFailureAsksToTryAgain() {
        val method = ExceptionHandlerMethodResolver(ErrorHandler::class.java)
            .resolveMethod(CannotAcquireLockException("Deadlock found when trying to get lock"))
        val response = checkNotNull(method) { "Falha de trava sem tratamento" }.invoke(ErrorHandler()) as ResponseEntity<*>
        assertEquals(503, response.statusCode.value())
        assertEquals(ErrorBody("Outra pessoa está gravando os mesmos dados; tente de novo."), response.body)
    }

    /** Dia na fábrica, R1-11: toda recusa do domínio chega à tela como frase, com ponto final uma vez só. */
    @Test fun everyRefusalEndsWithAFullStop() {
        val handler = ErrorHandler()
        assertEquals(ErrorBody("Login em uso."), handler.domain(DomainError.Conflict("Login em uso")).body)
        assertEquals(ErrorBody("Setor não encontrado."), handler.domain(DomainError.NotFound("Setor não encontrado")).body)
        val stale = "O cadastro foi alterado. Atualize a ficha."
        assertEquals(ErrorBody(stale), handler.domain(DomainError.Invalid(stale)).body)
    }
}
