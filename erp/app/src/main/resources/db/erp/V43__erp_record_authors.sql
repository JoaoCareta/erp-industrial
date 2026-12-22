-- Achado 18 do manual (22/12/2026): Compras, Vendas, a entrada de material, o lote de terceiro e a manutenção gravam a conta de quem
-- registrou, mas a tela não dizia o nome. As visões dão o nome como as outras visões de autor (piece_movement_author), com
-- "(Removido)" para a conta removida; o registro antigo ou de sistema sem conta fica sem nome.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create view material_purchase_author as
select p.plant_id,p.id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from material_purchase p left join account_display a on a.issuer=p.actor_issuer and a.subject=p.actor_subject;

create view product_sale_author as
select s.plant_id,s.request_id as id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from product_sale s left join account_display a on a.issuer=s.actor_issuer and a.subject=s.actor_subject;

create view external_shipment_author as
select s.plant_id,s.id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from external_shipment s left join account_display a on a.issuer=s.actor_issuer and a.subject=s.actor_subject;

create view machine_maintenance_author as
select m.plant_id,m.id,case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from machine_maintenance m left join account_display a on a.issuer=m.actor_issuer and a.subject=m.actor_subject;

create view stock_movement_author as
select m.plant_id,m.material_id,m.request_id,
       case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from stock_movement m left join account_display a on a.issuer=m.actor_issuer and a.subject=m.actor_subject;
