package erp.engineering.adapters

import erp.engineering.domain.PhotoCodec
import org.springframework.stereotype.Component
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import javax.imageio.stream.ImageInputStream
import javax.imageio.stream.MemoryCacheImageInputStream

/** Lê e grava a foto com o `ImageIO` do JDK, na memória. */
@Component
class ImageIoPhotoCodec : PhotoCodec {
    override fun recode(bytes: ByteArray, format: String, accept: (String, () -> Long) -> Unit): ByteArray? = try {
        decoded(bytes, accept)?.let { encoded(it, format) }
    } catch (_: IOException) {
        null
    }

    private fun decoded(bytes: ByteArray, accept: (String, () -> Long) -> Unit): BufferedImage? =
        MemoryCacheImageInputStream(bytes.inputStream()).use { stream ->
            ImageIO.getImageReaders(stream).asSequence().firstOrNull()?.accepted(stream, accept)
        }

    /** A largura e a altura vêm do cabeçalho; só o `read`, depois do [accept], decodifica a imagem. */
    private fun ImageReader.accepted(stream: ImageInputStream, accept: (String, () -> Long) -> Unit): BufferedImage = try {
        input = stream
        accept(formatName) { getWidth(0).toLong() * getHeight(0) }
        read(0)
    } finally {
        dispose()
    }

    private fun encoded(image: BufferedImage, format: String): ByteArray? =
        ByteArrayOutputStream().takeIf { ImageIO.write(image, format, it) }?.toByteArray()
}
