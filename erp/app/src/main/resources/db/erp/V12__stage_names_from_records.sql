-- Etapas do roteiro: a etapa agora é um registro (`name`, `sectorId`, parâmetros) e as OS antigas guardam só o texto do nome.
-- O nome e o setor do apontamento saem desta visão, a única que conhece os dois formatos e o roteiro do produto
-- (piece_index = quantidade de peças da OS). Histórico, painel do turno e Kanban leem daqui.
create or replace view production_stage_name as
select r.plant_id,r.order_id,r.request_id,r.piece_index,r.step_index,
    case when r.piece_index=json_length(o.pieces) then null
        else json_unquote(json_extract(o.pieces,concat('$[',r.piece_index,'].name'))) end as piece_name,
    coalesce(json_unquote(json_extract(o.pieces,concat('$[',r.piece_index,'].steps[',r.step_index,'].name'))),
        json_unquote(json_extract(o.pieces,concat('$[',r.piece_index,'].steps[',r.step_index,']'))),
        case when r.piece_index=json_length(o.pieces)
            then json_unquote(json_extract(o.product_steps,concat('$[',r.step_index,'].name'))) end) as stage,
    nullif(coalesce(json_unquote(json_extract(o.pieces,concat('$[',r.piece_index,'].steps[',r.step_index,'].sectorId'))),
        case when r.piece_index=json_length(o.pieces)
            then json_unquote(json_extract(o.product_steps,concat('$[',r.step_index,'].sectorId'))) end),'null') as sector_id
    from production_stage_report r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id;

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
select r.plant_id,'production.read','finished',r.request_id,r.order_id,o.product_name,r.received_at,r.quantity,'kits',null,r.order_id
    from finished_kit_receipt r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
union all
select c.plant_id,'production.read','finished',c.id,c.order_id,concat(o.product_name,' · ',c.reason),coalesce(c.resolved_at,c.created_at),
    c.counted-c.prior,'kits',null,c.order_id from kit_correction c join production_order o on o.plant_id=c.plant_id and o.id=c.order_id
    where c.state='applied';
