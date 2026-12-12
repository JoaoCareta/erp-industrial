-- Terceiro dia, T2-11 (decisão do usuário de 12/12/2026: deixar refazer a recontagem): enquanto a divergência de uma
-- recontagem está aberta, o encarregado refaz a recontagem da conferência. A aberta passa a 'replaced': nunca mexeu no saldo, e
-- a retenção dela volta. A nova entra na mesma revisão da conferência, e voltar ao número vigente só fecha a aberta. A chave
-- única de uma correção por revisão passa a valer só para as que não foram substituídas (open_revision é nula nelas).
-- Só acrescenta: a versão anterior da API grava só 'pending' e 'applied', com a mesma unicidade de antes (ADR 0011, M5).
alter table kit_correction
  modify state varchar(8) not null check (state in ('pending','applied','replaced')),
  add column open_revision int as (if(state='replaced',null,revision)) stored,
  add unique key ix_kit_correction_open_revision (plant_id, order_id, receipt_id, open_revision),
  drop key plant_id;
