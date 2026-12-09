-- Economia (09/12/2026): o apontamento errado é estornado. Cada estorno é uma linha só-inserção com a chave da requisição
-- e o apontamento estornado (um estorno por apontamento); as peças voltam à etapa e o consumo volta ao estoque pela devolução
-- (stock_movement kind 'return'). A visão stage_report_author ganha a coluna reversed no fim e a production_shift_event,
-- a linha negativa do estorno.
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

-- O painel do turno mostra o estorno como linha negativa da etapa ("Estorno · …"), como o estorno de compra; a chave da
-- linha é a do estorno. O resto da visão é a da V12.
create or replace view production_shift_event as
select plant_id,'production.read' as grant_name,'order' as kind,id as source_id,id as order_id,
    product_name as label,created_at as occurred_at,1 as quantity,'OS' as unit,cast(null as date) as commercial_date,id as record_id
    from production_order
union all
select r.plant_id,'production.read','stage',r.request_id,r.order_id,
    concat_ws(' · ',o.product_name,n.piece_name,n.stage),
    r.occurred_at,r.quantity,'peças',null,r.order_id from production_stage_report r
    join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
    join production_stage_name n on n.plant_id=r.plant_id and n.order_id=r.order_id and n.request_id=r.request_id
union all
select v.plant_id,'production.read','stage',v.request_id,v.order_id,
    concat('Estorno · ',concat_ws(' · ',o.product_name,n.piece_name,n.stage)),
    v.occurred_at,-r.quantity,'peças',null,v.order_id from production_report_reversal v
    join production_stage_report r on r.plant_id=v.plant_id and r.order_id=v.order_id and r.request_id=v.report_id
    join production_order o on o.plant_id=v.plant_id and o.id=v.order_id
    join production_stage_name n on n.plant_id=v.plant_id and n.order_id=v.order_id and n.request_id=v.report_id
union all
select r.plant_id,'production.read','finished',r.request_id,r.order_id,o.product_name,r.received_at,r.quantity,'kits',null,r.order_id
    from finished_kit_receipt r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
union all
select c.plant_id,'production.read','finished',c.id,c.order_id,concat(o.product_name,' · ',c.reason),coalesce(c.resolved_at,c.created_at),
    c.counted-c.prior,'kits',null,c.order_id from kit_correction c join production_order o on o.plant_id=c.plant_id and o.id=c.order_id
    where c.state='applied';
