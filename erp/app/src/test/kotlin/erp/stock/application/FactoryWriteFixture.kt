package erp.stock.application

import erp.plant.api.ScheduleRegistry
import erp.plant.api.SectorRegistry

/** Exemplo ruim do `HarnessSelfTest`: outro contexto com as portas que gravam o setor e o horário. */
class FactoryWriteFixture(val sectors: SectorRegistry, val schedules: ScheduleRegistry)
