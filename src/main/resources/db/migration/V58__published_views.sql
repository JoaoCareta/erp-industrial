-- Cada contexto publica visões de leitura; as visões de outro contexto leem só o que foi publicado, nunca as tabelas alheias.
-- As colunas e os valores de shift_event, management_posting e das visões de autoria ficam idênticos.

-- Access: nome exibido de uma conta e se ela foi removida.
create view account_display as
select issuer,subject,name,removed_at is not null as removed from account;

-- Engineering: nome atual de um item do catálogo.
create view item_label as
select id,name from item;

-- Production: número e produto de uma OS.
create view order_label as
select plant_id,id,number,product_name from production_order;

-- Stock: estornos, pela movimentação de origem.
create view stock_reversal as
select plant_id,source_id,request_id,occurred_at from stock_movement where source_id is not null;

create or replace view stage_report_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor
from production_stage_report r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

create or replace view internal_receipt_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor
from internal_receipt r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

create or replace view kit_correction_author as
select c.*, case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else coalesce(a.name,c.actor_subject) end as display_actor
from kit_correction c left join account_display a on a.issuer=c.actor_issuer and a.subject=c.actor_subject;

-- Eventos do turno: cada contexto publica os seus, e o Painel só os reúne.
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

create view sales_shift_event as
select s.plant_id,'sales.read' as grant_name,'sale' as kind,s.request_id as source_id,cast(null as uuid) as order_id,
    concat(i.name,' · ',s.channel) as label,s.created_at as occurred_at,s.quantity,'kits' as unit,s.sale_date as commercial_date,
    s.request_id as record_id
    from product_sale s join item_label i on i.id=s.product_id;

create view purchasing_shift_event as
select p.plant_id,'purchases.read' as grant_name,'purchase' as kind,p.id as source_id,cast(null as uuid) as order_id,
    concat(i.name,' · ',p.supplier) as label,p.created_at as occurred_at,p.amount as quantity,'R$' as unit,
    p.purchase_date as commercial_date,p.id as record_id
    from material_purchase p join item_label i on i.id=p.material_id
union all
select p.plant_id,'purchases.read','purchase',s.request_id,null,concat('Estorno · ',i.name,' · ',p.supplier),s.occurred_at,-p.amount,'R$',null,p.id
    from material_purchase p join item_label i on i.id=p.material_id join stock_reversal s on s.plant_id=p.plant_id and s.source_id=p.movement_id;

create or replace view shift_event as
select plant_id,grant_name,kind,source_id,order_id,label,occurred_at,quantity,unit,commercial_date,record_id from production_shift_event
union all
select plant_id,grant_name,kind,source_id,order_id,label,occurred_at,quantity,unit,commercial_date,record_id from sales_shift_event
union all
select plant_id,grant_name,kind,source_id,order_id,label,occurred_at,quantity,unit,commercial_date,record_id from purchasing_shift_event;

-- Lançamentos gerenciais: vendas expedidas e ajustes (Sales) e liberação de lotes de terceiros (Outsourcing).
create view sales_management_posting as
select d.plant_id,'sales' as metric,d.id,d.sale_id as source_id,d.id as dispatch_id,'shipment' as kind,d.event_date,
       concat(i.name,' · ',s.channel) as label,d.quantity,s.unit_price,d.quantity*s.unit_price as amount
from sale_dispatch d join product_sale s on s.plant_id=d.plant_id and s.request_id=d.sale_id join item_label i on i.id=s.product_id
union all
select e.plant_id,'sales',e.id,e.sale_id,e.dispatch_id,'adjustment',e.event_date,concat(i.name,' · ',e.reason),-e.quantity,s.unit_price,-e.quantity*s.unit_price
from sale_return_event e join product_sale s on s.plant_id=e.plant_id and s.request_id=e.sale_id join item_label i on i.id=s.product_id
where e.kind='adjustment';

create view outsourcing_management_posting as
select s.plant_id,'outsourcing' as metric,s.release_event as id,s.id as source_id,cast(null as uuid) as dispatch_id,'release' as kind,
       s.release_date as event_date,concat(s.partner,' · OS ',o.number) as label,s.quantity,s.unit_price,s.quantity*s.unit_price as amount
from external_shipment s join order_label o on o.plant_id=s.plant_id and o.id=s.order_id where s.release_event is not null;

create or replace view management_posting as
select plant_id,metric,id,source_id,dispatch_id,kind,event_date,label,quantity,unit_price,amount from sales_management_posting
union all
select plant_id,metric,id,source_id,dispatch_id,kind,event_date,label,quantity,unit_price,amount from outsourcing_management_posting;
