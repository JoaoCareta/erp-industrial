-- Base do reset (ADR 0036): as visões de erp, com o texto da última definição.

-- Engenharia (engineering)

create view item_label as
select id,name from item;

-- As publicações que a Engenharia oferece: todas, menos as excluídas. A condição existe só aqui.
create view current_publication as
select p.product_id,p.version,p.draft_id,p.actor,p.published_at,p.body,p.actor_issuer,p.actor_snapshot
    from publication p
    where not exists (select 1 from removed_publication r where r.product_id = p.product_id and r.version = p.version);

-- Estoque (stock)

create view assembly_separation_balance as
select s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,s.assembled_before,s.lost,
  coalesce(sum(a.quantity),0)+s.lost consumed
from assembly_separation s left join assembly_receipt a
on a.plant_id=s.plant_id and a.order_id=s.order_id and a.separation_id=s.id
group by s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,s.assembled_before,s.lost;

create view internal_receipt_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor
from internal_receipt r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

create view stock_reversal as
select plant_id,source_id,request_id,occurred_at,material_id from stock_movement where source_id is not null;

create view piece_movement_author as
select m.*, case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from piece_movement m left join account_display a on a.issuer=m.actor_issuer and a.subject=m.actor_subject;

create view stock_movement_author as
select m.plant_id,m.material_id,m.request_id,
       case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from stock_movement m left join account_display a on a.issuer=m.actor_issuer and a.subject=m.actor_subject;

-- Produção (production)

-- As colunas uma a uma: com `c.*`, a visão instalada do zero teria `replaced`, que a de produção não tem.
create view kit_correction_author as
select c.plant_id,c.order_id,c.id,c.receipt_id,c.revision,c.prior,c.counted,c.reason,c.actor_subject,c.actor_issuer,c.created_at,
    c.state,c.resolution,c.resolved_at,c.resolved_by,c.resolved_issuer,
    case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else coalesce(a.name,c.actor_subject) end as display_actor
from kit_correction c left join account_display a on a.issuer=c.actor_issuer and a.subject=c.actor_subject;

create view order_label as
select plant_id,id,plant_number as number,product_name from production_order;

create view production_stage_name as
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

-- O painel do turno mostra o estorno como linha negativa da etapa ("Estorno · …"), como o estorno de compra; a chave da
-- linha é a do estorno.
create view production_shift_event as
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

create view stage_report_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor,
  exists(select 1 from production_report_reversal v where v.plant_id=r.plant_id and v.order_id=r.order_id and v.report_id=r.request_id)
    as reversed,
  (select f.minutes from production_report_worked_fix f where f.plant_id=r.plant_id and f.order_id=r.order_id and f.report_id=r.request_id
    order by f.sequence_id desc limit 1) as fixed_minutes
from production_stage_report r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

create view finished_kit_receipt_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor
from finished_kit_receipt r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

-- Produtividade (productivity)

create view machine_maintenance_author as
select m.plant_id,m.id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from machine_maintenance m left join account_display a on a.issuer=m.actor_issuer and a.subject=m.actor_subject;

-- Compras (purchasing)

create view purchasing_shift_event as
select p.plant_id,'purchases.read' as grant_name,'purchase' as kind,p.id as source_id,cast(null as uuid) as order_id,
    concat(i.name,' · ',p.supplier) as label,p.created_at as occurred_at,p.amount as quantity,'R$' as unit,
    p.purchase_date as commercial_date,p.id as record_id
    from material_purchase p join item_label i on i.id=p.material_id
union all
select p.plant_id,'purchases.read','purchase',s.request_id,null,concat('Estorno · ',i.name,' · ',p.supplier),s.occurred_at,-p.amount,'R$',null,p.id
    from material_purchase p join item_label i on i.id=p.material_id join stock_reversal s on s.plant_id=p.plant_id and s.source_id=p.movement_id;

create view purchase_reversal as
select p.plant_id,p.id from material_purchase p
join stock_reversal s on s.plant_id=p.plant_id and s.material_id=p.material_id and s.source_id=p.movement_id;

create view material_purchase_author as
select p.plant_id,p.id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from material_purchase p left join account_display a on a.issuer=p.actor_issuer and a.subject=p.actor_subject;

-- Terceirização (outsourcing)

create view external_lot_balance as
select s.plant_id,s.id,s.order_id,s.plant_lot_number as lot_number,s.partner,s.contract_unit,s.quantity,
       coalesce(r.delivered,0) as delivered,coalesce(r.lost,0) as lost,
       if(s.release_on_completion and s.release_date is not null,0,
          s.quantity-coalesce(r.delivered,0)-if(s.release_on_completion,0,coalesce(r.lost,0))) as pending
from external_shipment s left join
    (select plant_id,shipment_id,sum(returned) as delivered,sum(lost) as lost from external_return group by plant_id,shipment_id) r
    on r.plant_id=s.plant_id and r.shipment_id=s.id;

create view outsourcing_management_posting as
select s.plant_id,'outsourcing' as metric,s.release_event as id,s.id as source_id,cast(null as uuid) as dispatch_id,'release' as kind,
       s.release_date as event_date,
       concat(s.partner,' · OS-',lpad(o.number,greatest(4,char_length(o.number)),'0')) as label,
       (select coalesce(sum(r.returned),0) from external_return r where r.plant_id=s.plant_id and r.shipment_id=s.id) as quantity,
       s.unit_price,
       s.unit_price*(select coalesce(sum(r.returned),0) from external_return r where r.plant_id=s.plant_id and r.shipment_id=s.id) as amount
from external_shipment s join order_label o on o.plant_id=s.plant_id and o.id=s.order_id where s.release_event is not null;

create view external_shipment_author as
select s.plant_id,s.id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from external_shipment s left join account_display a on a.issuer=s.actor_issuer and a.subject=s.actor_subject;

-- Vendas (sales)

create view sales_management_posting as
select d.plant_id,'sales' as metric,d.id,d.sale_id as source_id,d.id as dispatch_id,'shipment' as kind,d.event_date,
       concat(i.name,' · ',s.channel) as label,d.quantity,s.unit_price,d.quantity*s.unit_price as amount
from sale_dispatch d join product_sale s on s.plant_id=d.plant_id and s.request_id=d.sale_id join item_label i on i.id=s.product_id
union all
select e.plant_id,'sales',e.id,e.sale_id,e.dispatch_id,'adjustment',e.event_date,concat(i.name,' · ',e.reason),-e.quantity,s.unit_price,-e.quantity*s.unit_price
from sale_return_event e join product_sale s on s.plant_id=e.plant_id and s.request_id=e.sale_id join item_label i on i.id=s.product_id
where e.kind='adjustment';

create view sales_shift_event as
select s.plant_id,'sales.read' as grant_name,'sale' as kind,s.request_id as source_id,cast(null as uuid) as order_id,
    concat(i.name,' · ',s.channel) as label,s.created_at as occurred_at,s.quantity,'kits' as unit,s.sale_date as commercial_date,
    s.request_id as record_id
    from product_sale s join item_label i on i.id=s.product_id
    where s.cancelled_on is null;

create view product_sale_author as
select s.plant_id,s.request_id as id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from product_sale s left join account_display a on a.issuer=s.actor_issuer and a.subject=s.actor_subject;

-- Painel (dashboard)

create view management_posting as
select plant_id,metric,id,source_id,dispatch_id,kind,event_date,label,quantity,unit_price,amount from sales_management_posting
union all
select plant_id,metric,id,source_id,dispatch_id,kind,event_date,label,quantity,unit_price,amount from outsourcing_management_posting;

create view shift_event as
select plant_id,grant_name,kind,source_id,order_id,label,occurred_at,quantity,unit,commercial_date,record_id from production_shift_event
union all
select plant_id,grant_name,kind,source_id,order_id,label,occurred_at,quantity,unit,commercial_date,record_id from sales_shift_event
union all
select plant_id,grant_name,kind,source_id,order_id,label,occurred_at,quantity,unit,commercial_date,record_id from purchasing_shift_event;
