-- Defeitos do manual (10/12/2026): o que as peças do estoque poupam à OS além do que ela reservou entra reservado e devolvido
-- ao mesmo tempo (Reservations.spare), mas nunca esteve no livre. A coluna guarda essa parte, e "Reservas liberadas" mostra
-- só o que voltou ao livre de fato (relinquished - spared). As linhas anteriores ficam com zero: a parte poupada delas não
-- foi guardada e continua contada como liberada.
-- Só afrouxa: a versão anterior da API continua válida (ADR 0011, M5).
alter table stock_reservation
  add column spared decimal(18,6) not null default 0,
  add constraint ck_stock_reservation_spared check (spared >= 0 and spared <= relinquished);
