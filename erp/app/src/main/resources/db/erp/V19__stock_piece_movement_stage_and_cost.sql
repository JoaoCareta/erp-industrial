-- Peças (09/12/2026, ADR 0017): o saldo de peças do Estoque ganha a etapa em que a peça parou e o custo médio móvel. Cada
-- movimento grava a etapa (o nome no roteiro; nula é a pronta), o custo unitário da entrada, o custo médio da peça·etapa
-- depois dele e a OS dos movimentos de sistema. As linhas antigas ficam com a etapa nula: continuam prontas.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
alter table piece_movement
  add column stage varchar(80) null,
  add column unit_cost decimal(30,12) null,
  add column average_cost decimal(30,12) null,
  add column order_id uuid null,
  add constraint ck_piece_movement_costs check (
    (unit_cost is null or unit_cost >= 0) and (average_cost is null or average_cost >= 0)
  ),
  add key ix_piece_movement_stage (plant_id, part_id, stage, created_at, id);
