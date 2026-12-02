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

/**
 * Entrada de chave [text] lida de onde o próprio sistema gravou (uma coluna do banco). Ali uma chave desconhecida é dado
 * corrompido, não entrada inválida: falha em vez de virar erro de validação.
 */
inline fun <reified E> stored(text: String?): E where E : Enum<E>, E : Keyed = storedIn(enumValues<E>(), text)

fun <E> storedIn(entries: Array<E>, text: String?): E where E : Enum<E>, E : Keyed =
    entries.find { it.key == text } ?: error("Chave desconhecida: $text")
