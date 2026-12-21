-- Kit de produtos (21/12/2026, ADR 0028): a OS de kit separa produtos acabados. O separado sai do disponível na hora
-- (bundle_separated) e, na conferência do kit, sai do físico (bundle_used); a perda na etapa do kit e o encerramento devolvem
-- o que não foi usado. bundle_component guarda os produtos por unidade do kit de cada separação, como assembly_component guarda
-- as peças. Só acrescenta: a conta de acabados sem kit continua igual (ADR 0011, M5).
alter table finished_stock
  add column bundle_separated bigint not null default 0,
  add column bundle_used bigint not null default 0,
  add constraint ck_finished_stock_bundle check (bundle_separated >= 0 and bundle_used >= 0 and sold + bundle_used <= opening + produced);

create table bundle_component (
  plant_id varchar(255) not null,
  order_id uuid not null,
  separation_id uuid not null,
  product_id uuid not null,
  per_bundle int not null check (per_bundle > 0),
  primary key (plant_id, order_id, separation_id, product_id),
  key ix_bundle_component_product (plant_id, product_id),
  constraint fk_bundle_component_separation foreign key (plant_id, order_id, separation_id)
    references assembly_separation (plant_id, order_id, id),
  constraint fk_bundle_component_stock foreign key (plant_id, product_id) references finished_stock (plant_id, product_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger bundle_component_append_only_delete before delete on bundle_component for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger bundle_component_append_only_update before update on bundle_component for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
