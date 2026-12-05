package erp.portrait

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.time.Clock

@SpringBootTest
@AutoConfigureMockMvc
@Import(PortraitClock::class)
@Tag("portrait")
class PersonasTest @Autowired constructor(val mvc: MockMvc, val clock: Clock) {
    @Test fun applicationRunsOnThePortraitClock() = assertEquals(PORTRAIT_INSTANT, clock.instant())

    /**
     * Cada conta do `seed/demo` chega ao contexto de trabalho e a resposta não muda entre duas chamadas. Sem token, 401;
     * com token de quem não tem conta no ERP, 403.
     */
    @Test fun everyPersonaReadsAStableContext() {
        val refused = mapOf(Persona.ANONYMOUS to 401, Persona.NO_GRANT to 403)
        for (persona in Persona.entries) {
            val (first, second) = List(2) {
                mvc.get("/api/me/context") { persona.auth()?.let { with(it) } }.andReturn().response
            }
            val expected = refused[persona] ?: 200
            assertEquals(expected, first.status, persona.name)
            assertEquals(first.status to first.contentAsString, second.status to second.contentAsString, persona.name)
        }
    }
}
