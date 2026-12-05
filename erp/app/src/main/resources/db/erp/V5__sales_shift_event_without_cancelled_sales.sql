-- FA1: "Kits vendidos" no painel da unidade somava a venda cancelada. Só se cancela a venda sem expedição nenhuma, então
-- ela nunca chegou a sair: some dos movimentos. O cancelamento já devolve a reserva ao saldo de acabados.
create or replace view sales_shift_event as
select s.plant_id,'sales.read' as grant_name,'sale' as kind,s.request_id as source_id,cast(null as uuid) as order_id,
    concat(i.name,' · ',s.channel) as label,s.created_at as occurred_at,s.quantity,'kits' as unit,s.sale_date as commercial_date,
    s.request_id as record_id
    from product_sale s join item_label i on i.id=s.product_id
    where s.cancelled_on is null;
