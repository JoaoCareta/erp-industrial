package erp.engineering.domain

import erp.shared.kernel.DomainError
import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

/**
 * Foto de um material ou produto, guardada à parte do cadastro. Aceita somente PNG ou JPEG de até 512 KiB
 * e 4 megapixels; o formato declarado na URL de dados precisa coincidir com o conteúdo. O servidor decodifica a imagem
 * e grava uma codificação nova dela, sem metadados nem bytes extras do arquivo enviado (auditoria 2.9).
 */
class PhotoContent private constructor(val mediaType: String, val bytes: ByteArray) {
    fun dataUrl(): String = "data:$mediaType;base64," + Base64.getEncoder().encodeToString(bytes)

    companion object {
        private const val MAX_BYTES = 512 * 1024
        private const val MAX_PIXELS = 4_194_304L

        /** Tamanho em base64 de [MAX_BYTES]: cada grupo de três bytes vira quatro caracteres. */
        private const val BASE64_LIMIT = (MAX_BYTES + 2) / 3 * 4

        fun stored(mediaType: String, bytes: ByteArray) = PhotoContent(mediaType, bytes)

        fun decode(url: String): PhotoContent {
            val format = ensureNotNull(listOf("jpeg", "png").find { url.startsWith("data:image/$it;base64,") }) {
                "Escolha uma foto PNG ou JPEG"
            }
            val start = url.indexOf(',') + 1
            ensure(url.length - start <= BASE64_LIMIT) { "A foto deve ter até 512 KiB" }
            val bytes = ensureNotNull(runCatching { Base64.getDecoder().decode(url.substring(start)) }.getOrNull()) {
                "O arquivo da foto é inválido"
            }
            ensure(bytes.size <= MAX_BYTES) { "A foto deve ter até 512 KiB" }
            val encoded = ByteArrayOutputStream()
            try {
                val image = MemoryCacheImageInputStream(bytes.inputStream()).use { stream ->
                    val reader =
                        ensureNotNull(ImageIO.getImageReaders(stream).asSequence().firstOrNull()) { "O arquivo da foto é inválido" }
                    try {
                        ensure(reader.formatName.equals(format, ignoreCase = true)) { "O formato da foto está incorreto" }
                        reader.input = stream
                        val pixels = reader.getWidth(0).toLong() * reader.getHeight(0)
                        ensure(pixels in 1..MAX_PIXELS) { "A foto deve ter até 4 megapixels" }
                        reader.read(0)
                    } finally {
                        reader.dispose()
                    }
                }
                ensure(ImageIO.write(image, format, encoded)) { "O arquivo da foto é inválido" }
            } catch (_: IOException) {
                throw DomainError.Invalid("O arquivo da foto é inválido")
            }
            return PhotoContent("image/$format", encoded.toByteArray())
        }
    }
}
