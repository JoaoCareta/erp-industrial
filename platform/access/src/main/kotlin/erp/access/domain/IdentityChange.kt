package erp.access.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNoConflict

/** O que uma edição muda na conta da pessoa: nome, login e e-mail vivem no provedor de identidade, junto com a senha. */
class IdentityChange(prior: AdminPerson, input: PersonInput) {
    private val login = if (input.login == null) prior.login else input.trimmedLogin

    init {
        ensure(login.isNotEmpty() || prior.login.isEmpty()) { "Informe o login do usuário" }
        requirePasswordApartFrom(login, input.temporaryPassword)
    }

    val name = input.trimmedName
    val newLogin = login.takeIf { it != prior.login }
    val newName = name.takeIf { it != prior.name }
    val newEmail = input.trimmedEmail?.takeIf { it != prior.email }
    val password = input.temporaryPassword
    val renamed = newLogin != null || newName != null || newEmail != null
    val none get() = !renamed && password == null
    val storedLogin get() = login.ifEmpty { null }
    val storedEmail = (newEmail ?: prior.email).ifEmpty { null }

    /**
     * A senha e o e-mail de um administrador são só do próprio titular ([own]): o e-mail recebe o link de "Esqueceu sua
     * senha?". Vale para quem é administrador em qualquer fábrica ([administrator]), pela ficha gravada, e não pela enviada.
     */
    fun requireOwnCredentials(own: () -> Boolean, administrator: () -> Boolean) {
        val act = when {
            password != null -> "redefine a senha"
            newEmail != null -> "altera o e-mail"
            else -> return
        }
        ensureNoConflict(own() || !administrator()) { "Um administrador não $act de outro administrador" }
    }
}

fun requireFreeLogin(taken: Boolean) = ensureNoConflict(!taken) { "Login já cadastrado" }

/*
 * O que o diretório de identidades já tem noutra conta (dia na fábrica, A1-13). Cada recusa devolve o erro em vez de
 * lançá-lo: quem recusa faz o `throw` na própria linha, e o JaCoCo vê como testado o desvio que termina na recusa.
 */

/** O login já é de outra conta do diretório de identidades, ou o achado lá não é o desta conta. */
fun loginInUse() = DomainError.Conflict("Login em uso")

/** O e-mail já é de outra conta do diretório de identidades. */
fun emailInUse() = DomainError.Conflict("E-mail em uso")

/** O diretório de identidades já tem o login ou o e-mail noutra conta e não disse qual dos dois. */
fun identityInUse() = DomainError.Conflict("Login ou e-mail em uso")

/** O 409 diz qual dos dois está em uso quando as [reasons] do diretório citam só um; citando os dois ou nenhum, os dois. */
fun identityTaken(reasons: String): DomainError = when (listOf("email", "username").filter { it in reasons }) {
    listOf("email") -> emailInUse()
    listOf("username") -> loginInUse()
    else -> identityInUse()
}

/**
 * O diretório de identidades recusou o cadastro que passou pelas regras daqui. Só ele conhece as últimas senhas da pessoa: a recusa
 * da senha repetida ("invalidPasswordHistoryMessage" nas [reasons]) diz o motivo (achado 4 do manual).
 */
fun identityRefused(reasons: String = "") = DomainError.Invalid(
    if (PASSWORD_REUSED in reasons) {
        "Esta senha já foi usada por esta pessoa. Escolha outra senha temporária"
    } else {
        "Cadastro recusado pelo diretório"
    },
)

private const val PASSWORD_REUSED = "invalidpasswordhistory"
