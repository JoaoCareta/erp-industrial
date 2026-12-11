package erp.access.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.conflict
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
     * Quem define a senha temporária entra como o dono da conta. Entre administradores isso seria tomar a conta do outro,
     * então só o próprio titular ([own]) troca a senha de um administrador. Vale para quem é administrador em qualquer
     * fábrica ([administrator]), mesmo que a ficha enviada tire o papel: a ficha gravada ainda o tem.
     */
    fun requirePasswordReset(own: () -> Boolean, administrator: () -> Boolean) =
        ensureNoConflict(password == null || own() || !administrator()) { "Um administrador não redefine a senha de outro administrador" }
}

fun requireFreeLogin(taken: Boolean) = ensureNoConflict(!taken) { "Login já cadastrado" }

/** O diretório de identidades já tem o login ou o e-mail noutra conta e não disse qual dos dois. */
fun identityInUse(): Nothing = conflict("Login ou e-mail em uso")

/** O login já é de outra conta do diretório de identidades, ou o achado lá não é o desta conta. */
fun loginInUse(): Nothing = conflict("Login em uso")

/** O e-mail já é de outra conta do diretório de identidades. */
fun emailInUse(): Nothing = conflict("E-mail em uso")

/** O diretório de identidades recusou o cadastro que passou pelas regras daqui. */
fun identityRefused(): Nothing = throw DomainError.Invalid("Cadastro recusado pelo diretório")
