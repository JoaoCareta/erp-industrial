package erp.engineering

import com.fasterxml.jackson.annotation.JsonProperty
import erp.access.Access
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.io.IOException
import java.util.Base64
import java.util.UUID
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

data class ItemPhoto(@param:JsonProperty(required = true) val dataUrl: String?)

private const val MAX_BYTES = 512 * 1024
private const val MAX_PIXELS = 16_000_000L

internal class PhotoContent(val mediaType: String, val bytes: ByteArray) {
    companion object {
        fun decode(url: String): PhotoContent {
            val format = when {
                url.startsWith("data:image/jpeg;base64,") -> "jpeg"
                url.startsWith("data:image/png;base64,") -> "png"
                else -> throw IllegalArgumentException("Escolha uma foto PNG ou JPEG")
            }
            val start = url.indexOf(',') + 1
            require(url.length - start <= (MAX_BYTES + 2) / 3 * 4) { "A foto deve ter até 512 KiB" }
            val bytes = try {
                Base64.getDecoder().decode(url.substring(start))
            } catch (ex: IllegalArgumentException) {
                throw IllegalArgumentException("O arquivo da foto é inválido", ex)
            }
            require(bytes.size <= MAX_BYTES) { "A foto deve ter até 512 KiB" }
            try {
                MemoryCacheImageInputStream(bytes.inputStream()).use { stream ->
                    val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull()
                    requireNotNull(reader) { "O arquivo da foto é inválido" }
                    try {
                        require(reader.formatName.equals(format, ignoreCase = true)) { "O formato da foto está incorreto" }
                        reader.input = stream
                        val pixels = reader.getWidth(0).toLong() * reader.getHeight(0)
                        require(pixels in 1..MAX_PIXELS) { "A foto deve ter até 16 megapixels" }
                        reader.read(0)
                    } finally {
                        reader.dispose()
                    }
                }
            } catch (ex: IOException) {
                throw IllegalArgumentException("O arquivo da foto é inválido", ex)
            }
            return PhotoContent("image/$format", bytes)
        }
    }
}

@Service
class ItemPhotos(private val db: JdbcTemplate) {
    internal fun replace(item: UUID, content: PhotoContent?) {
        if (content == null) {
            db.update("delete from item_photo where item_id=?", item)
        } else {
            db.update("""insert into item_photo(item_id,media_type,image_data) values(?,?,?)
                on duplicate key update media_type=values(media_type), image_data=values(image_data)""",
                item, content.mediaType, content.bytes)
        }
    }

    fun get(group: String, item: UUID, kind: Kind? = null): ItemPhoto =
        db.query("""select p.media_type, p.image_data from item i left join item_photo p on p.item_id=i.id
            where i.group_id=? and i.id=? and i.kind in ('material','product') and i.kind=coalesce(?,i.kind)""",
            { row, _ -> ItemPhoto(row.getBytes("image_data")?.let {
                "data:${row.getString("media_type")};base64," + Base64.getEncoder().encodeToString(it)
            }) }, group, item, kind?.name).singleOrNull()
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Item de estoque ausente")
}

@RestController
class ItemPhotoApi(private val access: Access, private val photos: ItemPhotos) {
    @erp.ScopedProjection
    @GetMapping("/api/units/{plant}/catalog/{kind}/{id}/photo")
    fun catalogPhoto(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String,
                     @PathVariable kind: Kind, @PathVariable id: UUID) =
        photos.get(access.check(jwt, "engineering.read", plant), id, kind)

    @erp.ScopedProjection
    @GetMapping("/api/units/{plant}/stock/items/{id}/photo")
    fun stockPhoto(@AuthenticationPrincipal jwt: Jwt, @PathVariable plant: String, @PathVariable id: UUID) =
        photos.get(access.check(jwt, "stock.read", plant), id)
}
