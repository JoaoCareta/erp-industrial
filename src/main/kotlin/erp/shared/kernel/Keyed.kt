package erp.shared.kernel

/**
 * Enum com chave estável no contrato e no banco. O nome Kotlin segue a convenção de constantes; a chave é o texto que
 * trafega na API, nas colunas e nas rotas, e também o `toString` de cada entrada.
 */
interface Keyed {
    val key: String
}

/** Entrada cuja chave é [text], ou nula. */
inline fun <reified E> keyed(text: String?): E? where E : Enum<E>, E : Keyed = enumValues<E>().find { it.key == text }
