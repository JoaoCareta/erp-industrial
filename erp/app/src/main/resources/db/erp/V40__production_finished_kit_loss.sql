-- A1 (21/12/2026): a perda da unidade que terminou o roteiro do produto e não foi conferida. A conferência de unidades aponta a
-- perda com a mesma chave da conferência; a perda fica nesta tabela, e não numa coluna de finished_kit_receipt, para a
-- recontagem ("Corrigir conferência") não mudar nem ver linha de 0 conferidas. Lançamento só de inclusão, como a conferência.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create table finished_kit_loss (
  plant_id varchar(255) not null,
  order_id uuid not null,
  request_id uuid not null,
  quantity int not null,
  actor_name longtext not null,
  actor_subject longtext not null,
  actor_issuer longtext not null,
  lost_at datetime(6) not null default utc_timestamp(6),
  primary key (plant_id, order_id, request_id),
  constraint ck_finished_kit_loss_quantity check (quantity > 0),
  constraint fk_finished_kit_loss_order foreign key (plant_id, order_id) references production_order (plant_id, id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger finished_kit_loss_append_only_delete before delete on finished_kit_loss for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger finished_kit_loss_append_only_update before update on finished_kit_loss for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
