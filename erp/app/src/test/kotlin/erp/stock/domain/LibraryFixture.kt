package erp.stock.domain

import com.fasterxml.jackson.annotation.JsonInclude
import javax.imageio.ImageIO

/** Exemplo ruim do `HarnessSelfTest`: a forma do JSON e a leitura de imagem no domínio. */
class LibraryFixture(@get:JsonInclude(JsonInclude.Include.NON_NULL) val note: String?) {
    fun readable(bytes: ByteArray) = ImageIO.read(bytes.inputStream()) != null
}
