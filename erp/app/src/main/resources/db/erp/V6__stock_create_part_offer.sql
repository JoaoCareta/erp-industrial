-- A oferta de peças que falta fazer (ADR 0044): uma linha por movimento, gravada com ele e apagada na transação da oferta.
create table part_offer (
  plant_id varchar(255) not null,
  movement_id uuid not null,
  group_id varchar(255) not null,
  part_id uuid not null,
  stage varchar(80) default null,
  primary key (plant_id, movement_id),
  constraint fk_part_offer_movement_id foreign key (plant_id, movement_id) references piece_movement (plant_id, id) on delete cascade
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
