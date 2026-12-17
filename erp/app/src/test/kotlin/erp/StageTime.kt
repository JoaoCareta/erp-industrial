package erp

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Quanto tempo levou (30 min), no corpo do apontamento de quem não iniciou a etapa (início e fim da tarefa). */
val TOOK = "minutes" to 30

/** O relógio da aplicação que o teste acerta num instante ([at]) para medir um tempo exato; sem acerto, o do sistema. */
class SettableClock : Clock() {
    @Volatile private var pinned: Instant? = null

    /** Fixa o relógio em [instant]; nulo volta ao do sistema. */
    fun at(instant: Instant?) {
        pinned = instant
    }

    override fun instant(): Instant = pinned ?: Instant.now()

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
}

/** Toma o lugar de `Application.clock()` na classe que a importa, como o `PortraitClock` dos retratos. */
@TestConfiguration
class SettableClockConfig {
    @Bean
    @Primary
    fun settableClock(): SettableClock = SettableClock()
}
