package erp

import erp.engineering.application.CatalogService
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.shared.kernel.GroupId
import java.util.UUID

/** Salva o cadastro [id] sobre a revisão gravada, como a tela que acabou de abri-lo (ADR 0043). */
fun CatalogService.edit(group: GroupId, kind: Kind, input: ItemInput, id: UUID): Item =
    save(group, kind, input, id, revision = get(group, id, kind).revision)
