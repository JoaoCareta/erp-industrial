package erp

import erp.engineering.adapters.ImageIoPhotoCodec
import erp.engineering.application.CatalogService
import erp.engineering.domain.ItemInput
import erp.engineering.domain.Kind
import erp.engineering.domain.PhotoContent
import erp.shared.kernel.CatalogChanged
import erp.shared.kernel.GroupId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.*
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class ItemPhotoTest @Autowired constructor(val mvc: MockMvc, val json: ObjectMapper, val catalog: CatalogService, val db: JdbcTemplate) {
    private fun actor(suffix: Int) = jwt().jwt {
        it.subject("00000000-0000-4000-8000-%012d".format(suffix)).issuer(System.getenv("OIDC_ISSUER"))
    }

    private fun photo(format: String): String {
        val bytes = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), format, bytes)
        return "data:image/$format;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray())
    }

    @Test fun storesReplacesAndRemovesPhotosWithoutChangingPublishedOrListResponses() {
        val png = photo("png")
        val jpeg = photo("jpeg")
        val category = catalog.save(GroupId("mundo-eduk"), Kind.CATEGORY, ItemInput("F", "Madeiras"), null)
        val unit = catalog.save(GroupId("mundo-eduk"), Kind.UNIT, ItemInput("PL", "Placa", "contagem"), null)
        for (kind in listOf("material", "product")) {
            val base = "/api/units/eduk/catalog/$kind"
            val fields = mutableMapOf<String, Any>("code" to "UF", "name" to "Placa 2,5 mm branca UF")
            if (kind == "material") {
                fields["categoryId"] = category.id
                fields["unitId"] = unit.id
            }
            val created = mvc.post(base) {
                with(actor(2))
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(fields + ("photo" to mapOf("dataUrl" to png)))
            }.andExpect {
                status { isOk() }
                jsonPath("$.value.photo") { doesNotExist() }
            }.andReturn().response
            val id = json.readTree(created.contentAsString)["id"].stringValue()
            val stockPhoto = "/api/units/eduk/stock/items/$id/photo"
            fun read(expected: String?) {
                for (url in listOf(stockPhoto, "$base/$id/photo")) {
                    val response = mvc.get(url) { with(actor(2)) }.andExpect { status { isOk() } }.andReturn().response
                    assertEquals(
                        json.readTree(json.writeValueAsString(mapOf("dataUrl" to expected))),
                        json.readTree(response.contentAsString),
                    )
                }
            }
            var revision = 1
            fun update(extra: Map<String, Any>) = mvc.put("$base/$id") {
                with(actor(2))
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(fields + extra + ("revision" to revision++))
            }
            // O servidor grava a imagem codificada de novo, não os bytes enviados.
            val storedPng = PhotoContent.decode(png, ImageIoPhotoCodec()).dataUrl()
            read(storedPng)
            update(mapOf("name" to "Placa renomeada")).andExpect { status { isOk() } }
            read(storedPng)
            update(mapOf("photo" to mapOf("dataUrl" to jpeg))).andExpect { status { isOk() } }
            read(PhotoContent.decode(jpeg, ImageIoPhotoCodec()).dataUrl())
            val listed = mvc.get(base) { with(actor(2)) }.andReturn().response.contentAsString
            assertFalse(listed.contains("data:image"))
            mvc.get(stockPhoto) { with(actor(1)) }.andExpect { status { isForbidden() } }
            mvc.get("/api/units/birigui/stock/items/$id/photo") { with(actor(6)) }.andExpect { status { isNotFound() } }
            mvc.put("$base/$id") {
                with(actor(1))
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(fields)
            }.andExpect { status { isForbidden() } }
            update(mapOf("photo" to mapOf("dataUrl" to null))).andExpect { status { isOk() } }
            read(null)
        }
    }

    /** ADR 0043: repetir a edição já gravada, com a revisão antiga, responde igual e não avisa; trocar só a foto é outra edição. */
    @Test fun resendingASavedEditAnswersTheSame(events: ApplicationEvents) {
        val id = catalog.save(GroupId("mundo-eduk"), Kind.PRODUCT, ItemInput("Q", "Quadro"), null).id
        fun edit(revision: Int, photo: String? = null) = mvc.put("/api/units/eduk/catalog/product/$id") {
            with(actor(2))
            contentType = MediaType.APPLICATION_JSON
            val fields = mapOf("code" to "Q", "name" to "Quadro azul", "revision" to revision)
            content = json.writeValueAsString(if (photo == null) fields else fields + ("photo" to mapOf("dataUrl" to photo)))
        }
        fun saved(revision: Int, answer: ResultActionsDsl) = answer.andExpect {
            status { isOk() }
            jsonPath("$.revision") { value(revision) }
        }
        repeat(2) { saved(2, edit(1)) }
        repeat(2) { saved(3, edit(2, photo("png"))) }
        edit(2, photo("jpeg")).andExpect { status { isConflict() } }
        saved(3, edit(1))
        assertEquals(3, events.stream(CatalogChanged::class.java).count())
    }

    @Test fun validatesContentBeforeSavingAndRequiresAStockItem() {
        val png = photo("png")
        val values = listOf(
            "file:///x",
            "data:image/png;base64,!",
            "data:image/png;base64,YWJj",
            png.replace("image/png", "image/jpeg"),
            "data:image/png;base64," + "A".repeat(700000),
        )
        for (bad in values) {
            mvc.post("/api/units/eduk/catalog/product") {
                with(actor(2))
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("code" to "FAIL", "name" to "Inválido", "photo" to mapOf("dataUrl" to bad)))
            }.andExpect { status { isBadRequest() } }
        }
        assertEquals(0, db.queryForObject("select count(*) from item where code='FAIL'", Int::class.java))
        val category = catalog.save(GroupId("mundo-eduk"), Kind.CATEGORY, ItemInput("C", "Categoria"), null)
        mvc.get("/api/units/eduk/stock/items/${category.id}/photo") { with(actor(2)) }.andExpect {
            status { isNotFound() }
            jsonPath("$.error") { value("Item de estoque ausente.") }
        }
        // B18: a rota da Engenharia fala do cadastro, não do estoque.
        mvc.get("/api/units/eduk/catalog/product/${category.id}/photo") { with(actor(2)) }.andExpect {
            status { isNotFound() }
            jsonPath("$.error") { value("Cadastro ausente.") }
        }
        mvc.put("/api/units/eduk/catalog/category/${category.id}") {
            with(actor(2))
            contentType = MediaType.APPLICATION_JSON
            val sent = mapOf("code" to "C", "name" to "Categoria", "photo" to mapOf("dataUrl" to png), "revision" to 1)
            content = json.writeValueAsString(sent)
        }.andExpect { status { isBadRequest() } }
    }

    @Test fun stockReadersCanViewThePhotoWithoutEngineeringAccess() {
        val item = catalog.save(GroupId("mundo-eduk"), Kind.PRODUCT, ItemInput("X", "Produto"), null)
        db.update(
            """insert into operational_grant(group_id,plant_id,account_id,action,enabled)
            values('mundo-eduk','eduk','00000000-0000-4000-8000-000000000001','stock.read',true)""",
        )
        mvc.get("/api/units/eduk/stock/items/${item.id}/photo") { with(actor(1)) }.andExpect {
            status { isOk() }
            content { json("""{"dataUrl":null}""") }
        }
        mvc.get("/api/units/eduk/catalog/product/${item.id}/photo") { with(actor(1)) }.andExpect { status { isForbidden() } }
    }
}
