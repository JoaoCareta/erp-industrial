-- Auditoria P7.2 (achado C7): a OS e o lote de terceiros mostram um número por unidade. Os números globais
-- (production_order.number, external_shipment.lot_number) ficam só como chave interna: um cliente não deduz mais o
-- volume do outro pela sequência.
alter table production_order add column plant_number bigint;
update production_order o
join (select number, row_number() over (partition by plant_id order by number) n from production_order) r on r.number=o.number
set o.plant_number=r.n;
alter table production_order modify plant_number bigint not null,
    add constraint production_order_plant_number unique (plant_id, plant_number);

alter table external_shipment add column plant_lot_number bigint;
-- O gatilho de V62 recusa mudar as colunas antigas; as novas recebem o valor agora e passam a ser guardadas por ele.
update external_shipment s
join (select lot_number, row_number() over (partition by plant_id order by lot_number) n from external_shipment) r
    on r.lot_number=s.lot_number
set s.plant_lot_number=r.n;
update external_shipment s join production_order o on o.plant_id=s.plant_id and o.id=s.order_id
set s.order_number=o.plant_number;
alter table external_shipment modify plant_lot_number bigint not null,
    add constraint external_shipment_plant_lot_number unique (plant_id, plant_lot_number);
create index external_shipment_plant_page on external_shipment(plant_id, shipped, plant_lot_number);
drop index external_shipment_page on external_shipment;

-- As visões publicadas mostram o número da unidade com o mesmo nome de coluna.
create or replace view order_label as
select plant_id,id,plant_number as number,product_name from production_order;

create or replace view external_lot_balance as
select s.plant_id,s.id,s.order_id,s.plant_lot_number as lot_number,s.partner,s.contract_unit,s.quantity,
       coalesce(r.delivered,0) as delivered,coalesce(r.lost,0) as lost,
       s.quantity-coalesce(r.delivered,0)-if(s.release_on_completion,0,coalesce(r.lost,0)) as pending
from external_shipment s left join
    (select plant_id,shipment_id,sum(returned) as delivered,sum(lost) as lost from external_return group by plant_id,shipment_id) r
    on r.plant_id=s.plant_id and r.shipment_id=s.id;

DELIMITER $$

-- O próximo número da unidade sai do maior já usado, com a linha da unidade travada: duas inclusões simultâneas na
-- mesma unidade esperam uma pela outra, e um reenvio da mesma OS não gasta número.
create trigger production_order_plant_number before insert on production_order for each row
begin
    declare locked varchar(255);
    select id into locked from plant where id = new.plant_id for update;
    set new.plant_number = (select coalesce(max(plant_number), 0) + 1 from production_order where plant_id = new.plant_id);
end$$

create trigger external_shipment_plant_lot_number before insert on external_shipment for each row
begin
    declare locked varchar(255);
    select id into locked from plant where id = new.plant_id for update;
    set new.plant_lot_number =
        (select coalesce(max(plant_lot_number), 0) + 1 from external_shipment where plant_id = new.plant_id);
end$$

drop trigger external_shipment_append_only_update$$

create trigger external_shipment_append_only_update before update on external_shipment for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.id <=> new.id
        and old.order_id <=> new.order_id
        and old.piece_index <=> new.piece_index
        and old.partner <=> new.partner
        and old.shipped <=> new.shipped
        and old.quantity <=> new.quantity
        and old.unit_price <=> new.unit_price
        and old.actor_subject <=> new.actor_subject
        and old.actor_issuer <=> new.actor_issuer
        and old.material_id <=> new.material_id
        and old.material_unit <=> new.material_unit
        and old.lot_number <=> new.lot_number
        and old.plant_lot_number <=> new.plant_lot_number
        and old.order_number <=> new.order_number
        and old.contract_unit <=> new.contract_unit
        and old.release_on_completion <=> new.release_on_completion) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

DELIMITER ;
