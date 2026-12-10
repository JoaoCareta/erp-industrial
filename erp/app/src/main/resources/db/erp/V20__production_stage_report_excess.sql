-- Peças (09/12/2026, ADR 0017): o apontamento grava o excedente, as peças além do lote, numa trilha paralela a ele: as
-- concluídas (excess), as perdidas (excess_lost) e o destino das concluídas (excess_to: 'next' segue no roteiro, 'stock'
-- entra no estoque de peças; nulo sem excedente ou na última etapa). O apontamento só de excedente passa a valer. A visão
-- stage_report_author é a da V17 (reversed no fim), recriada para levar as colunas novas; o painel do turno não muda.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
alter table production_stage_report
  add column excess int not null default 0,
  add column excess_lost int not null default 0,
  add column excess_to varchar(10) null,
  add constraint ck_production_stage_report_excess check (excess >= 0 and excess_lost >= 0),
  drop constraint stage_report_amount,
  add constraint stage_report_amount check (quantity > 0 or lost > 0 or excess > 0 or excess_lost > 0);

create or replace view stage_report_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor,
  exists(select 1 from production_report_reversal v where v.plant_id=r.plant_id and v.order_id=r.order_id and v.report_id=r.request_id)
    as reversed
from production_stage_report r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;
