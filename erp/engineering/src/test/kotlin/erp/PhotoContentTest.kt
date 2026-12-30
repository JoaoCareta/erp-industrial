package erp

import erp.engineering.adapters.ImageIoPhotoCodec
import erp.engineering.domain.PhotoContent
import erp.shared.kernel.DomainError
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

/** Fotos de cadastro: formato declarado, tamanho, megapixels e conteúdo decodificável, sem banco. */
@Tag("unit")
class PhotoContentTest {
    private val limit = 512 * 1024

    private fun image(width: Int, height: Int, format: String, type: Int = BufferedImage.TYPE_INT_RGB): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(width, height, type), format, it) }.toByteArray()

    private fun url(format: String, bytes: ByteArray) = "data:image/$format;base64," + Base64.getEncoder().encodeToString(bytes)

    private fun decoded(url: String) = PhotoContent.decode(url, ImageIoPhotoCodec())

    private fun problem(url: String) = assertThrows<DomainError.Invalid> { decoded(url) }.message

    @Test fun acceptsPngAndJpegMatchingTheDeclaredFormat() {
        val png = image(2, 3, "png")
        val photo = decoded(url("png", png))
        assertEquals("image/png", photo.mediaType)
        assertEquals(url("png", photo.bytes), photo.dataUrl())
        val stored = ImageIO.read(photo.bytes.inputStream())
        assertEquals(listOf(2, 3), listOf(stored.width, stored.height))
        assertArrayEquals(photo.bytes, decoded(photo.dataUrl()).bytes)
        assertEquals("image/jpeg", decoded(url("jpeg", image(2, 2, "jpeg"))).mediaType)
        assertEquals("O formato da foto está incorreto", problem(url("png", image(2, 2, "jpeg"))))
        assertEquals("Escolha uma foto PNG ou JPEG", problem(url("gif", image(2, 2, "gif"))))
    }

    @Test fun sizeIsLimitedTo512KiBIncludingTheLastByte() {
        val png = image(1, 1, "png")
        val full = png + ByteArray(limit - png.size)
        // Os bytes que sobram depois da imagem não chegam ao banco: o servidor grava a imagem codificada de novo.
        assertEquals(decoded(url("png", png)).bytes.size, decoded(url("png", full)).bytes.size)
        assertEquals("A foto deve ter até 512 KiB", problem(url("png", full + 0.toByte())))
        assertEquals("A foto deve ter até 512 KiB", problem(url("png", full + ByteArray(3))))
    }

    @Test fun pixelsAreLimitedTo4Megapixels() {
        val binary = BufferedImage.TYPE_BYTE_BINARY
        assertEquals("image/png", decoded(url("png", image(2048, 2048, "png", binary))).mediaType)
        assertEquals("A foto deve ter até 4 megapixels", problem(url("png", image(2048, 2049, "png", binary))))
        assertEquals("A foto deve ter até 4 megapixels", problem(url("png", image(4_194_305, 1, "png", binary))))
    }

    /** Só com o cabeçalho no arquivo, a recusa ainda é a do tamanho: a imagem grande nunca chega a ser decodificada. */
    @Test fun pixelsAreCountedFromTheHeaderBeforeDecoding() {
        val header = image(2048, 2049, "png", BufferedImage.TYPE_BYTE_BINARY).copyOf(40)
        assertEquals("A foto deve ter até 4 megapixels", problem(url("png", header)))
    }

    @Test fun unreadableContentIsRejected() {
        val png = image(8, 8, "png")
        assertEquals("O arquivo da foto é inválido", problem("data:image/png;base64,@@@"))
        assertEquals("O arquivo da foto é inválido", problem(url("png", "não é imagem".toByteArray())))
        assertEquals("O arquivo da foto é inválido", problem(url("png", png.copyOf(40))))
    }
}
