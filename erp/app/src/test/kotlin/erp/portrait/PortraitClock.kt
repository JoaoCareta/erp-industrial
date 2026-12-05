package erp.portrait

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Instante fixo dos retratos: o que a aplicação carimba com o relógio não muda de uma execução para outra. */
val PORTRAIT_INSTANT: Instant = Instant.parse("2026-12-01T12:00:00Z")

/** Toma o lugar de `Application.clock()`: `@Primary` vence a injeção por tipo sem ligar a sobrescrita de beans. */
@TestConfiguration
class PortraitClock {
    @Bean
    @Primary
    fun portraitClock(): Clock = Clock.fixed(PORTRAIT_INSTANT, ZoneOffset.UTC)
}
