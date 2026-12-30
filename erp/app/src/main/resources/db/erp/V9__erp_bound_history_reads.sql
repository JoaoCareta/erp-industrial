-- As leituras de Terceiros, da Produtividade e da quinzena do Planejamento deixam de percorrer a história.

-- O lote de terceiros que já foi liberado e somado em external_settled_total: daí em diante ele não muda mais. O já liberado por
-- uma versão anterior da API fica sem a data, e a leitura segue contando as linhas dele, com o mesmo resultado (ADR 0051).
alter table external_shipment add column settled_at datetime(6) default null,
  add key ix_external_shipment_settled_at (plant_id, settled_at),
  add constraint ck_external_shipment_settled_released
    check (settled_at is null or (release_date is not null and release_event is not null));

create table external_settled_total (
  plant_id varchar(255) not null,
  contract_unit varchar(5) not null,
  lots bigint not null,
  planned bigint not null,
  delivered bigint not null,
  lost bigint not null,
  primary key (plant_id, contract_unit),
  constraint fk_external_settled_total_plant_id foreign key (plant_id) references plant (id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

-- O resumo por terceiro lê os lotes liberados no período, e o nome de cada terceiro sai do último lote dele.
alter table external_shipment add key ix_external_shipment_release_date (plant_id, release_date),
  add key ix_external_shipment_partner (plant_id, partner, plant_lot_number);

-- A Produtividade lê os apontamentos de um período.
alter table production_stage_report add key ix_production_stage_report_occurred_at (plant_id, occurred_at);

-- A quinzena lê as conferências da janela.
alter table finished_kit_receipt add key ix_finished_kit_receipt_received_at (plant_id, received_at);

DELIMITER $$

create trigger external_return_settled_lot before insert on external_return for each row
begin
    if exists (select 1 from external_shipment where plant_id = new.plant_id and id = new.shipment_id and settled_at is not null) then
        signal sqlstate '45000' set message_text = 'O lote já somado no total não recebe lançamento';
    end if;
end$$

create trigger external_supplement_settled_lot before insert on external_supplement for each row
begin
    if exists (select 1 from external_shipment where plant_id = new.plant_id and id = new.shipment_id and settled_at is not null) then
        signal sqlstate '45000' set message_text = 'O lote já somado no total não recebe lançamento';
    end if;
end$$

create trigger external_shipment_settled_lot before update on external_shipment for each row
begin
    if old.settled_at is not null and not (old.settled_at <=> new.settled_at) then
        signal sqlstate '45000' set message_text = 'O lote já somado no total não volta a em aberto';
    end if;
end$$

DELIMITER ;
