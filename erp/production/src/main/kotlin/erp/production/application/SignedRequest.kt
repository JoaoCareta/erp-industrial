package erp.production.application

import erp.shared.kernel.Actor
import java.util.UUID

/** A chave de um comando na OS e quem o assina: a repetição da chave não grava de novo, e o nome fica no histórico. */
data class SignedRequest(val key: UUID, val actor: Actor, val actorName: String)
