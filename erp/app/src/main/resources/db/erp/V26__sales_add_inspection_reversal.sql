-- Dia na fábrica (A1-36, 11/12/2026): a inspeção física lançada errada não tinha como ser desfeita, e o kit que não voltou
-- ficava no estoque de acabados. O estorno da inspeção é um lançamento próprio, só de inclusão: um por inspeção (a chave
-- primária), com a chave do pedido para a repetição idempotente. A coluna inspection_kind fixa o tipo da linha apontada em
-- sale_return_event, cuja chave inclui o tipo. O estorno tira a inspeção do inspecionado da venda (product_sale.inspected).
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create table sale_inspection_reversal (
  plant_id varchar(255) not null,
  sale_id uuid not null,
  dispatch_id uuid not null,
  inspection_kind varchar(12) not null default 'inspection',
  inspection_id uuid not null,
  request_id uuid not null,
  event_date date not null,
  reason varchar(500) not null,
  actor_subject longtext not null,
  actor_issuer longtext not null,
  recorded_at datetime(6) not null default utc_timestamp(6),
  primary key (plant_id, sale_id, dispatch_id, inspection_id),
  unique key ix_sale_inspection_reversal_request (plant_id, request_id),
  constraint ck_sale_inspection_reversal_kind check (inspection_kind = 'inspection'),
  constraint fk_sale_inspection_reversal_inspection foreign key (plant_id, sale_id, dispatch_id, inspection_kind, inspection_id)
    references sale_return_event (plant_id, sale_id, dispatch_id, kind, id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger sale_inspection_reversal_append_only_delete before delete on sale_inspection_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger sale_inspection_reversal_append_only_update before update on sale_inspection_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
