-- As peças das OS encerradas viram um total gravado (ADR 0045), e os movimentos de peças, uma soma por tipo: o saldo não relê
-- mais a história inteira. A OS encerrada antes desta migração fica sem `parts_settled_at` e segue contada pela história dela.
alter table production_order
    add column parts_settled_at datetime(6) default null,
    add constraint ck_production_order_parts_settled check (parts_settled_at is null or closed_at is not null),
    add key ix_production_order_open (plant_id, closed_at, released_at),
    add key ix_production_order_parts_settled (plant_id, parts_settled_at, released_at);

create table production_settled_part (
    plant_id varchar(255) not null,
    part_id uuid not null,
    completed bigint not null,
    assembled bigint not null,
    primary key (plant_id, part_id),
    constraint fk_production_settled_part_account foreign key (plant_id, part_id) references piece_account (plant_id, part_id),
    constraint ck_production_settled_part check (completed >= 0 and assembled >= 0)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

-- A separação da OS já somada: o que ela usou está no total.
alter table assembly_separation
    add column settled tinyint(1) not null default 0,
    add key ix_assembly_separation_settled (plant_id, settled);

alter table stock_reservation add key ix_stock_reservation_order (plant_id, order_id);

-- Chave não aceita nulo: a etapa vazia é a pronta, e `reverses` vazio é o movimento que não estorna nada.
create table piece_movement_total (
    plant_id varchar(255) not null,
    part_id uuid not null,
    stage varchar(80) not null,
    kind varchar(20) not null,
    reverses varchar(20) not null,
    physical bigint not null,
    reserved bigint not null,
    quantity bigint not null,
    primary key (plant_id, part_id, stage, kind, reverses),
    constraint fk_piece_movement_total_account foreign key (plant_id, part_id) references piece_account (plant_id, part_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

DELIMITER $$

-- Na mesma instrução e na mesma transação do movimento, venha ele de onde vier, inclusive da versão anterior da API.
create trigger piece_movement_into_total after insert on piece_movement for each row
insert into piece_movement_total(plant_id, part_id, stage, kind, reverses, physical, reserved, quantity)
values (new.plant_id, new.part_id, coalesce(new.stage, ''), new.kind,
    coalesce((select o.kind from piece_movement o where o.plant_id = new.plant_id and o.id = new.origin), ''),
    new.physical_delta, new.reserved_delta, new.quantity)
on duplicate key update physical = physical + new.physical_delta, reserved = reserved + new.reserved_delta,
    quantity = quantity + new.quantity$$

-- A OS somada só muda depois de sair da soma, na mesma transação. Quem não sabe disso, como a versão anterior da API numa volta,
-- é recusado aqui: o total nunca fica diferente da história sem ninguém ver.
create trigger finished_kit_receipt_settled_parts before update on finished_kit_receipt for each row
begin
    if new.effective_quantity <> old.effective_quantity and exists (
        select 1 from production_order o
        where o.plant_id = old.plant_id and o.id = old.order_id and o.parts_settled_at is not null) then
        signal sqlstate '45000' set message_text = 'As peças desta OS já estão no total: reabra a soma antes de mudar';
    end if;
end$$

create trigger external_return_settled_parts before insert on external_return for each row
begin
    if exists (
        select 1 from external_shipment s join production_order o on o.plant_id = s.plant_id and o.id = s.order_id
        where s.plant_id = new.plant_id and s.id = new.shipment_id
            and (s.step_index is not null or s.contract_unit = 'kit') and o.parts_settled_at is not null) then
        signal sqlstate '45000' set message_text = 'As peças desta OS já estão no total: reabra a soma antes de mudar';
    end if;
end$$

create trigger external_supplement_settled_parts before insert on external_supplement for each row
begin
    if exists (
        select 1 from external_shipment s join production_order o on o.plant_id = s.plant_id and o.id = s.order_id
        where s.plant_id = new.plant_id and s.id = new.shipment_id
            and (s.step_index is not null or s.contract_unit = 'kit') and o.parts_settled_at is not null) then
        signal sqlstate '45000' set message_text = 'As peças desta OS já estão no total: reabra a soma antes de mudar';
    end if;
end$$

DELIMITER ;

-- Depois do gatilho, com a soma inteira no lugar da que ele já fez: um movimento gravado no meio não fica de fora nem conta duas
-- vezes.
insert into piece_movement_total(plant_id, part_id, stage, kind, reverses, physical, reserved, quantity)
select m.plant_id, m.part_id, coalesce(m.stage, '') stage_key, m.kind, coalesce(o.kind, '') reversed_kind,
    sum(m.physical_delta), sum(m.reserved_delta), sum(m.quantity)
from piece_movement m left join piece_movement o on o.plant_id = m.plant_id and o.id = m.origin
group by m.plant_id, m.part_id, stage_key, m.kind, reversed_kind
on duplicate key update physical = values(physical), reserved = values(reserved), quantity = values(quantity);
