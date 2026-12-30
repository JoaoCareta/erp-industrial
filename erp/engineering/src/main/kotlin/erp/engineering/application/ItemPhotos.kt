package erp.engineering.application

import erp.engineering.api.ItemPhoto
import erp.engineering.domain.CatalogRules
import erp.engineering.domain.Item
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PhotoCodec
import erp.engineering.domain.PhotoContent
import erp.shared.kernel.GroupId
import org.springframework.stereotype.Component
import java.util.UUID

/** As fotos dos materiais e produtos: a enviada é conferida e codificada de novo antes de ser comparada ou gravada. */
@Component
class ItemPhotos(private val stored: ItemPhotoRepository, private val codec: PhotoCodec) {
    /** A foto enviada, já conferida e codificada de novo; sem `dataUrl`, nenhuma. */
    fun content(kind: Kind, photo: ItemPhoto?): PhotoContent? = photo?.let {
        CatalogRules.requirePhotoAllowed(kind)
        it.dataUrl?.let { url -> PhotoContent.decode(url, codec) }
    }

    /** O cadastro gravado, quando a edição o repete: o reenvio depois de uma resposta perdida (ADR 0043). */
    fun repeated(group: GroupId, current: Item?, input: ItemInput, photo: ItemPhoto?, content: PhotoContent?): Item? =
        current?.takeIf { CatalogRules.unchanged(it, input) && keeps(group, it, photo, content) }

    /** Sem [photo], a gravada não muda; com ela, vale a comparação com o [content] já codificado de novo. */
    private fun keeps(group: GroupId, item: Item, photo: ItemPhoto?, content: PhotoContent?) =
        photo == null || CatalogRules.samePhoto(stored.find(group, item.id, item.kind)?.content, content)

    /** Grava ou, com [content] nulo, remove a foto. */
    fun replace(item: UUID, content: PhotoContent?) = stored.replace(item, content)

    /** Foto de um material ou produto, restrita a [kind] quando informado; nula para outro cadastro. */
    fun find(group: GroupId, item: UUID, kind: Kind?): ItemPhoto? = stored.find(group, item, kind)?.let { ItemPhoto(it.content?.dataUrl()) }
}
