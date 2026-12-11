-- Dia na fábrica (A1-24, 11/12/2026): o preço digitado não conta como uso do material. Excluir o cadastro leva o preço junto;
-- a compra, o estoque e a ficha continuam barrando a exclusão pelas chaves deles, e a exclusão barrada não apaga o preço.
-- A versão anterior da API continua no ar sem conhecer a mudança (ADR 0011, M5): ela só ganha a exclusão que antes recusava.
alter table material_price drop foreign key fk_material_price_material;
alter table material_price
  add constraint fk_material_price_material foreign key (material_id) references item (id) on delete cascade;
