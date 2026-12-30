-- A trava da fábrica tem linha própria (ADR 0042): nenhuma chave estrangeira aponta para ela, então só espera quem trava a
-- fábrica. A linha nasce no primeiro uso, já travada; unidade nova ou antiga não precisa de carga.
create table plant_lock (
  plant_id varchar(255) not null,
  primary key (plant_id),
  constraint fk_plant_lock_plant_id foreign key (plant_id) references plant (id) on delete cascade
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
