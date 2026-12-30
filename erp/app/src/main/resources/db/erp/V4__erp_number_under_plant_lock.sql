-- A numeração do lote e da OS trava a linha própria da fábrica (plant_lock, ADR 0042), a mesma do PlantLock, e não mais a
-- de plant. As contas dos dois gatilhos são as da V3.
DELIMITER $$

drop trigger external_shipment_plant_lot_number$$

create trigger external_shipment_plant_lot_number before insert on external_shipment for each row
begin
    insert into plant_lock (plant_id) values (new.plant_id) on duplicate key update plant_id = values(plant_id);
    set new.plant_lot_number =
        (select coalesce(max(plant_lot_number), 0) + 1 from external_shipment where plant_id = new.plant_id);
end$$

drop trigger production_order_plant_number$$

create trigger production_order_plant_number before insert on production_order for each row
begin
    insert into plant_lock (plant_id) values (new.plant_id) on duplicate key update plant_id = values(plant_id);
    set new.group_id = (select group_id from plant where id = new.plant_id);
    set new.plant_number = (select coalesce(max(plant_number), 0) + 1 from production_order where plant_id = new.plant_id);
end$$

DELIMITER ;
