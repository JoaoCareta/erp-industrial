-- Composição, 1.2 (07/12/2026): o preço por unidade digitado de uma matéria-prima, um por fábrica, em reais (ADR 0008), com
-- o instante (UTC) e quem digitou. Vale sobre as compras só quando é mais recente que a última delas (PurchaseMath.unitCosts).
-- Tabela nova: a versão anterior da API continua no ar sem conhecê-la (ADR 0011, M5).
create table material_price (
  plant_id varchar(255) not null,
  material_id uuid not null,
  unit_price decimal(18,2) not null,
  set_at datetime(6) not null,
  actor_subject longtext not null,
  actor_issuer longtext not null,
  primary key (plant_id, material_id),
  key ix_material_price_material (material_id),
  constraint fk_material_price_plant foreign key (plant_id) references plant (id),
  constraint fk_material_price_material foreign key (material_id) references item (id),
  constraint ck_material_price_unit_price check (unit_price >= 0)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
