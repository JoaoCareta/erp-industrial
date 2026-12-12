-- Dia na fábrica, rodada 2 (11/12/2026, R2-07): a separação grava o que a OS tinha quando ela foi feita. assembled_before são
-- os kits que a 1ª etapa do roteiro do produto já tinha tomado: só os que ela toma depois disso podem ser os da separação.
-- held, em cada peça do kit, são as prontas que a separação tirou das que a OS guardava; o resto saiu do livre. As separações
-- anteriores ficam com zero nas duas. A visão assembly_separation_balance é a da V2, recriada para levar assembled_before.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
alter table assembly_separation
  add column assembled_before int not null default 0,
  add constraint ck_assembly_separation_assembled_before check (assembled_before >= 0);

alter table assembly_component
  add column held int not null default 0,
  add constraint ck_assembly_component_held check (held >= 0);

create or replace view assembly_separation_balance as
select s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,s.assembled_before,coalesce(sum(a.quantity),0) consumed
from assembly_separation s left join assembly_receipt a
on a.plant_id=s.plant_id and a.order_id=s.order_id and a.separation_id=s.id
group by s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,s.assembled_before;
