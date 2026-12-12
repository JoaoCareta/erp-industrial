-- Dia na fábrica, rodada 2 (11/12/2026, R2-03, opção (b) do usuário): o kit separado perdido no roteiro do produto dá a
-- separação por consumida. lost são os kits dela que a Produção deu por perdidos no roteiro; consumed, na visão, passa a somar
-- as conferências e os perdidos: saem da separação, as peças deles são usadas na montagem e o encerramento não as devolve ao
-- livre. As separações anteriores ficam com zero. A visão assembly_separation_balance é a da V30, recriada para levar lost.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
alter table assembly_separation
  add column lost int not null default 0,
  add constraint ck_assembly_separation_lost check (lost >= 0 and lost <= quantity);

create or replace view assembly_separation_balance as
select s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,s.assembled_before,s.lost,
  coalesce(sum(a.quantity),0)+s.lost consumed
from assembly_separation s left join assembly_receipt a
on a.plant_id=s.plant_id and a.order_id=s.order_id and a.separation_id=s.id
group by s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,s.assembled_before,s.lost;
