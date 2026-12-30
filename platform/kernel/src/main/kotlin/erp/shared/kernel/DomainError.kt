package erp.shared.kernel

/**
 * Falha de uma regra de negócio. A mensagem está na linguagem da fábrica e chega à interface sem tradução.
 * O adaptador web associa cada tipo a um status HTTP; o domínio não conhece o protocolo.
 */
sealed class DomainError(message: String) : RuntimeException(message) {
    /** O pedido descumpre uma regra de formato ou de faixa. */
    class Invalid(message: String) : DomainError(message)

    /** O registro não existe no escopo da fábrica ou do grupo. */
    class NotFound(message: String) : DomainError(message)

    /** O pedido é válido, mas conflita com o estado atual ou com uma chave já usada. */
    class Conflict(message: String) : DomainError(message)

    /** Um serviço externo necessário à operação, como o diretório de identidades, não respondeu ou não está configurado. */
    class Unavailable(message: String) : DomainError(message)

    /** A conta não tem a concessão exigida pela operação. */
    class Forbidden(message: String = "Sem acesso efetivo") : DomainError(message)
}

/** Interrompe o comando com [DomainError.Invalid] quando a condição não vale. */
inline fun ensure(condition: Boolean, message: () -> String) {
    if (!condition) throw DomainError.Invalid(message())
}

/** Devolve o valor ou interrompe o comando com [DomainError.Invalid]. */
inline fun <T : Any> ensureNotNull(value: T?, message: () -> String): T = value ?: throw DomainError.Invalid(message())

/** Interrompe o comando com [DomainError.Conflict] quando a condição não vale. */
inline fun ensureNoConflict(condition: Boolean, message: () -> String) {
    if (!condition) throw DomainError.Conflict(message())
}

/**
 * Quem edita um cadastro manda a revisão que a tela mostrava ([expected]); a gravada ([actual]) já avançou quando outra pessoa
 * salvou antes. Sem revisão não dá para saber o que a tela mostrava, e a edição também é recusada (ADR 0043).
 */
fun requireUnchanged(actual: Int?, expected: Int?) = ensureNoConflict(expected != null && actual == expected) {
    "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual"
}

/*
 * Inline de propósito: o `throw` fica no método de quem chama. Numa chamada comum, o JaCoCo nunca vê como executado o
 * desvio que termina numa exceção lançada dentro de outro método, e `x ?: notFound(...)` parecia sempre sem teste.
 */
@Suppress("NOTHING_TO_INLINE")
inline fun conflict(message: String): Nothing = throw DomainError.Conflict(message)

@Suppress("NOTHING_TO_INLINE")
inline fun notFound(message: String): Nothing = throw DomainError.NotFound(message)

@Suppress("NOTHING_TO_INLINE")
inline fun forbidden(): Nothing = throw DomainError.Forbidden()
