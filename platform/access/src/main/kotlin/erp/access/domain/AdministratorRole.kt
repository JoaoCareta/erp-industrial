package erp.access.domain

import erp.shared.kernel.PlantId
import erp.shared.kernel.ensureNoConflict
import java.util.UUID

/**
 * Numa edição, o papel de administrador só sai pela mão do próprio titular ([own]), que também é o único a trocar a própria
 * senha e o próprio e-mail ([IdentityChange.requireOwnCredentials]). Nem ele o larga quando a unidade ficaria sem
 * administrador ([requireAnotherAdministrator]).
 */
fun AdminPerson.requireRoleKept(input: PersonInput, own: () -> Boolean, administrators: () -> Map<PlantId, Set<UUID>>) {
    if (!administrator || input.administrator) return
    ensureNoConflict(own()) { "Só a própria pessoa larga o papel de administrador. Peça a ela ou exclua a conta dela" }
    requireAnotherAdministrator(id, administrators())
}

/**
 * Toda unidade mantém um administrador, porque só ele muda os acessos dela. A [person] só deixa de administrar quando sobra
 * outro em cada unidade tocada; [administrators] é quem administra cada uma, lido com o grupo travado, para que dois
 * administradores que saem ao mesmo tempo não contem um com o outro.
 */
fun requireAnotherAdministrator(person: UUID, administrators: Map<PlantId, Set<UUID>>) =
    ensureNoConflict(administrators.values.none { it == setOf(person) }) {
        "Esta é a única pessoa administradora. Dê o acesso a outra antes"
    }
