-- Kit de produtos (21/12/2026, ADR 0028): o produto marcado como kit tem na ficha produtos acabados, matérias-primas e etapas.
-- A marca vale só para produtos, como a de subproduto vale só para materiais. Só acrescenta: o cadastro da API anterior, sem a
-- marca, grava produto comum (ADR 0011, M5).
alter table item
  add column is_bundle boolean not null default false,
  add constraint ck_item_bundle_product check (is_bundle = 0 or kind = 'product');
