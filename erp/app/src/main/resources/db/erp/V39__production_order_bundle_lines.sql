-- Kit de produtos (21/12/2026, ADR 0028): a OS de kit copia da ficha publicada os produtos por unidade do kit, como copia as
-- peças e o roteiro do produto. Nula na OS que não é de kit. Só acrescenta (ADR 0011, M5).
alter table production_order
  add column bundle_lines longtext character set utf8mb4 collate utf8mb4_bin null check (json_valid(bundle_lines));
