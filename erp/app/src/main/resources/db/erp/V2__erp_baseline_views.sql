-- Baseline do corte (ADR 0011): as visões de erp, com o texto da última definição no legado.

-- Engenharia (engineering)

create view item_label as
select id,name from item;

-- Estoque (stock)

create view assembly_separation_balance as
select s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,coalesce(sum(a.quantity),0) consumed
from assembly_separation s left join assembly_receipt a
on a.plant_id=s.plant_id and a.order_id=s.order_id and a.separation_id=s.id
group by s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at;

create view internal_receipt_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor
from internal_receipt r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

create view stock_reversal as
select plant_id,source_id,request_id,occurred_at from stock_movement where source_id is not null;

-- Produção (production)

create view kit_correction_author as
select c.*, case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else coalesce(a.name,c.actor_subject) end as display_actor
from kit_correction c left join account_display a on a.issuer=c.actor_issuer and a.subject=c.actor_subject;

create view order_label as
select plant_id,id,plant_number as number,product_name from production_order;

create view production_shift_event as
select plant_id,'production.read' as grant_name,'order' as kind,id as source_id,id as order_id,
    product_name as label,created_at as occurred_at,1 as quantity,'OS' as unit,cast(null as date) as commercial_date,id as record_id
    from production_order
union all
select r.plant_id,'production.read','stage',r.request_id,r.order_id,
    concat(o.product_name,' · ',json_unquote(json_extract(o.pieces,concat('$[',r.piece_index,'].name'))),' · ',
        json_unquote(json_extract(o.pieces,concat('$[',r.piece_index,'].steps[',r.step_index,']')))),
    r.occurred_at,r.quantity,'peças',null,r.order_id from production_stage_report r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
union all
select r.plant_id,'production.read','finished',r.request_id,r.order_id,o.product_name,r.received_at,r.quantity,'kits',null,r.order_id
    from finished_kit_receipt r join production_order o on o.plant_id=r.plant_id and o.id=r.order_id
union all
select c.plant_id,'production.read','finished',c.id,c.order_id,concat(o.product_name,' · ',c.reason),coalesce(c.resolved_at,c.created_at),
    c.counted-c.prior,'kits',null,c.order_id from kit_correction c join production_order o on o.plant_id=c.plant_id and o.id=c.order_id
    where c.state='applied';

create view stage_report_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor
from production_stage_report r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

-- Compras (purchasing)

create view purchasing_shift_event as
select p.plant_id,'purchases.read' as grant_name,'purchase' as kind,p.id as source_id,cast(null as uuid) as order_id,
    concat(i.name,' · ',p.supplier) as label,p.created_at as occurred_at,p.amount as quantity,'R$' as unit,
    p.purchase_date as commercial_date,p.id as record_id
    from material_purchase p join item_label i on i.id=p.material_id
union all
select p.plant_id,'purchases.read','purchase',s.request_id,null,concat('Estorno · ',i.name,' · ',p.supplier),s.occurred_at,-p.amount,'R$',null,p.id
    from material_purchase p join item_label i on i.id=p.material_id join stock_reversal s on s.plant_id=p.plant_id and s.source_id=p.movement_id;

-- Terceirização (outsourcing)

create view external_lot_balance as
select s.plant_id,s.id,s.order_id,s.plant_lot_number as lot_number,s.partner,s.contract_unit,s.quantity,
       coalesce(r.delivered,0) as delivered,coalesce(r.lost,0) as lost,
       s.quantity-coalesce(r.delivered,0)-if(s.release_on_completion,0,coalesce(r.lost,0)) as pending
from external_shipment s left join
    (select plant_id,shipment_id,sum(returned) as delivered,sum(lost) as lost from external_return group by plant_id,shipment_id) r
    on r.plant_id=s.plant_id and r.shipment_id=s.id;

create view outsourcing_management_posting as
select s.plant_id,'outsourcing' as metric,s.release_event as id,s.id as source_id,cast(null as uuid) as dispatch_id,'release' as kind,
       s.release_date as event_date,concat(s.partner,' · OS ',o.number) as label,s.quantity,s.unit_price,s.quantity*s.unit_price as amount
from external_shipment s join order_label o on o.plant_id=s.plant_id and o.id=s.order_id where s.release_event is not null;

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
    from product_sale s join item_label i on i.id=s.product_id;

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
