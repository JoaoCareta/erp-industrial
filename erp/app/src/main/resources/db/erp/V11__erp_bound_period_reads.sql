-- Os movimentos do período no Painel deixam de percorrer a história (ADR 0053): cada ramo das visões parte da fábrica e da data.
alter table production_order add key ix_production_order_created_at (plant_id, created_at);
alter table production_report_reversal add key ix_production_report_reversal_occurred_at (plant_id, occurred_at);

-- A correção de unidades vale desde a decisão ou, sem ela, desde o registro; a que não vale fica sem data.
alter table kit_correction
    add column applied_at datetime(6) generated always as (if(state = 'applied', coalesce(resolved_at, created_at), null)) stored,
    add key ix_kit_correction_applied_at (plant_id, applied_at);

-- As visões da V2, com o que muda dito em cada uma.

-- Com o tipo do lançamento: só o estorno de entrada (`reversal`) desfaz uma compra, e o índice de data é por tipo.
create or replace view stock_reversal as
select plant_id,source_id,request_id,occurred_at,material_id,kind from stock_movement where source_id is not null;

-- O estorno parte do movimento, pela data dele, e não de todas as compras.
create or replace view purchasing_shift_event as
select p.plant_id,'purchases.read' as grant_name,'purchase' as kind,p.id as source_id,cast(null as uuid) as order_id,
    concat(i.name,' · ',p.supplier) as label,p.created_at as occurred_at,p.amount as quantity,'R$' as unit,
    p.purchase_date as commercial_date,p.id as record_id
    from material_purchase p join item_label i on i.id=p.material_id
union all
select s.plant_id,'purchases.read','purchase',s.request_id,null,concat('Estorno · ',i.name,' · ',p.supplier),s.occurred_at,-p.amount,'R$',null,p.id
    from stock_reversal s join material_purchase p on p.plant_id=s.plant_id and p.movement_id=s.source_id
    join item_label i on i.id=p.material_id where s.kind='reversal';

-- A correção entra pela data em que passou a valer. O apontamento é lido primeiro, pela data (`straight_join`): num período de semanas
-- o banco podia partir de todas as OS e reler os apontamentos de cada uma.
create or replace view production_shift_event as
select plant_id,'production.read' as grant_name,'order' as kind,id as source_id,id as order_id,
    product_name as label,created_at as occurred_at,1 as quantity,'OS' as unit,cast(null as date) as commercial_date,id as record_id
    from production_order
union all
select straight_join r.plant_id,'production.read','stage',r.request_id,r.order_id,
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
select c.plant_id,'production.read','finished',c.id,c.order_id,concat(o.product_name,' · ',c.reason),c.applied_at,
    c.counted-c.prior,'kits',null,c.order_id from kit_correction c join production_order o on o.plant_id=c.plant_id and o.id=c.order_id
    where c.applied_at is not null;
