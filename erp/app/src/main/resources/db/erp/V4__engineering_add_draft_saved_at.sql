-- C11 (estranhezas, 04/12/2026): o rascunho em aberto mais recente do produto volta à tela depois de recarregar.
-- A coluna tem valor padrão, então a versão anterior da API continua gravando rascunhos sem conhecê-la (ADR 0011, M5).
alter table draft
  add column saved_at datetime(6) not null default utc_timestamp(6),
  add index ix_draft_product_saved_at (product_id, saved_at);
