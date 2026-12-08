-- Composição, 5.5a (08/12/2026): a falta que a liberação "Liberar mesmo assim" grava na OS, em JSON, uma linha por material
-- ([{"materialId", "name", "unitCode", "quantity"}]); nula na OS liberada com tudo reservado e nas OS anteriores. Coluna nova
-- e anulável: a versão anterior da API continua gravando e lendo a OS sem conhecê-la (ADR 0011, M5).
alter table production_order
  add column shortage longtext character set utf8mb4 collate utf8mb4_bin default null,
  add constraint ck_production_order_shortage check (shortage is null or json_valid(shortage));
