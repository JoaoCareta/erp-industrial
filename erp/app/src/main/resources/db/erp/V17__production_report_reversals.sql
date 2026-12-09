-- Economia (09/12/2026): o apontamento errado é estornado. Cada estorno é uma linha só-inserção com a chave da requisição
-- e o apontamento estornado (um estorno por apontamento); as peças voltam à etapa e o consumo volta ao estoque pela devolução
-- (stock_movement kind 'return'). A visão stage_report_author ganha a coluna reversed no fim.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create table production_report_reversal (
  plant_id varchar(255) not null,
  order_id uuid not null,
  request_id uuid not null,
  report_id uuid not null,
  actor_name longtext not null,
  actor_issuer longtext not null,
  actor_subject longtext not null,
  occurred_at datetime(6) not null,
  primary key (plant_id, order_id, request_id),
  unique key ix_production_report_reversal_report (plant_id, order_id, report_id),
  constraint fk_production_report_reversal_report foreign key (plant_id, order_id, report_id)
    references production_stage_report (plant_id, order_id, request_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger production_report_reversal_append_only_delete before delete on production_report_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger production_report_reversal_append_only_update before update on production_report_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create or replace view stage_report_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor,
  exists(select 1 from production_report_reversal v where v.plant_id=r.plant_id and v.order_id=r.order_id and v.report_id=r.request_id)
    as reversed
from production_stage_report r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;
