-- O que a baixa já usou de cada entrada do intermediário fica gravado (ADR 0052): a baixa seguinte lê só as que ainda têm sobra.
alter table internal_receipt
    add column consumed decimal(18,6) not null default 0,
    add column remaining decimal(18,6) generated always as (accepted - consumed) stored,
    add key ix_internal_receipt_remaining (plant_id, material_id, remaining);

-- A separação cancelada devolve peças sem movimento (ADR 0044): a oferta pendente segue a conta da peça, e a chave dela é a do
-- movimento ou uma própria.
alter table part_offer
    drop foreign key fk_part_offer_movement_id,
    add constraint fk_part_offer_part_id foreign key (plant_id, part_id) references piece_account (plant_id, part_id) on delete cascade;

DELIMITER $$

-- A conferência continua só com inclusão; muda apenas o que as baixas já usaram dela.
create or replace trigger internal_receipt_append_only_update before update on internal_receipt for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.order_id <=> new.order_id
        and old.request_id <=> new.request_id
        and old.material_id <=> new.material_id
        and old.unit_id <=> new.unit_id
        and old.accepted <=> new.accepted
        and old.lost <=> new.lost
        and old.movement_id <=> new.movement_id
        and old.actor_name <=> new.actor_name
        and old.actor_subject <=> new.actor_subject
        and old.actor_issuer <=> new.actor_issuer
        and old.received_at <=> new.received_at) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

-- Na mesma instrução e na mesma transação da baixa, venha ela de onde vier, inclusive da versão anterior da API.
create trigger internal_consumption_uses_lot after insert on internal_consumption for each row
update internal_receipt set consumed = consumed + new.quantity
    where plant_id = new.plant_id and movement_id = new.receipt_movement$$

-- O estorno da baixa devolve a cada entrada o que ela tinha dado. O estorno de outro lançamento não acha baixa nenhuma.
create trigger stock_movement_returns_lots after insert on stock_movement for each row
begin
    if new.source_id is not null then
        update internal_consumption c straight_join internal_receipt r
            on r.plant_id = c.plant_id and r.movement_id = c.receipt_movement
            set r.consumed = r.consumed - c.quantity
            where c.plant_id = new.plant_id and c.consumption_movement = new.source_id;
    end if;
end$$

DELIMITER ;

-- Depois dos gatilhos, com a soma inteira no lugar da que eles já fizeram: a baixa ou o estorno gravado no meio não fica de fora
-- nem conta duas vezes. Toda entrada recebe a soma, e a que não tem baixa em pé fica em zero.
update internal_receipt r
    left join (select c.plant_id, c.receipt_movement, sum(c.quantity) as used
        from internal_consumption c
        join stock_movement m on m.plant_id = c.plant_id and m.request_id = c.consumption_movement
        left join stock_movement x on x.plant_id = m.plant_id and x.material_id = m.material_id and x.source_id = m.request_id
        where x.request_id is null
        group by c.plant_id, c.receipt_movement) spent
        on spent.plant_id = r.plant_id and spent.receipt_movement = r.movement_id
    set r.consumed = coalesce(spent.used, 0);

-- Por último: antes do preenchimento, o estorno de uma baixa antiga deixa a conta abaixo de zero por um instante.
alter table internal_receipt
    add constraint ck_internal_receipt_consumed check (consumed between 0 and accepted);
