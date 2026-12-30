package erp.shared.kernel

/** Cadastro que se edita pela revisão que a tela mostrava (ADR 0043); a [revision] avança a cada alteração gravada. */
interface Revised<T : Revised<T>> {
    val revision: Int

    /** O mesmo cadastro, com a [revision] dada. */
    fun at(revision: Int): T

    /**
     * O que gravar sobre o cadastro atual ([before], nulo no novo), com a revisão seguinte; nulo se nada muda, com qualquer
     * revisão: é a repetição de uma edição já aceita. A edição feita sobre outra revisão que a [read] é conflito.
     */
    fun over(before: T?, read: Int?): T? {
        if (before == null) return at(revision)
        if (at(before.revision) == before) return null
        requireUnchanged(before.revision, read)
        return at(before.revision + 1)
    }
}
