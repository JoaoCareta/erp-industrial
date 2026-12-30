package erp.engineering.domain

import erp.shared.kernel.ensure
import erp.shared.kernel.ensureNotNull
import java.util.Base64

/** Decodifica e codifica de novo uma imagem. Se ela é aceita quem diz é o [PhotoContent], pelo cabeçalho (ADR 0048). */
fun interface PhotoCodec {
    /**
     * Os [bytes] codificados de novo em [format], só com a imagem; nulo quando não se leem como uma. [accept] recebe o formato e
     * a conta dos pixels do cabeçalho antes de a imagem ser decodificada, e a recusa dele sai daqui como veio.
     */
    fun recode(bytes: ByteArray, format: String, accept: (format: String, pixels: () -> Long) -> Unit): ByteArray?
}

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
        private const val INVALID_FILE = "O arquivo da foto é inválido"
        private const val BASE64_LIMIT = (MAX_BYTES + 2) / 3 * 4

        fun stored(mediaType: String, bytes: ByteArray) = PhotoContent(mediaType, bytes)

        fun decode(url: String, codec: PhotoCodec): PhotoContent {
            val format = ensureNotNull(listOf("jpeg", "png").find { url.startsWith("data:image/$it;base64,") }) {
                "Escolha uma foto PNG ou JPEG"
            }
            val start = url.indexOf(',') + 1
            ensure(url.length - start <= BASE64_LIMIT) { "A foto deve ter até 512 KiB" }
            val bytes = ensureNotNull(runCatching { Base64.getDecoder().decode(url.substring(start)) }.getOrNull()) {
                INVALID_FILE
            }
            ensure(bytes.size <= MAX_BYTES) { "A foto deve ter até 512 KiB" }
            val encoded = codec.recode(bytes, format) { found, pixels ->
                ensure(found.equals(format, ignoreCase = true)) { "O formato da foto está incorreto" }
                ensure(pixels() in 1..MAX_PIXELS) { "A foto deve ter até 4 megapixels" }
            }
            return PhotoContent("image/$format", ensureNotNull(encoded) { INVALID_FILE })
        }
    }
}
