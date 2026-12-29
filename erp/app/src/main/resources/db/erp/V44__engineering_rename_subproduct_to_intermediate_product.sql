-- "Subproduto" passa a se chamar "Produto intermediário" (escolha do cliente, 09/12/2026). Só o nome da coluna e da regra muda; o
-- valor de cada cadastro fica. O corpo das versões publicadas não é reescrito (ADR 0004): a leitura traduz o nome anterior.
alter table item drop constraint material_subproduct_only;
alter table item rename column is_subproduct to is_intermediate_product;
alter table item
    add constraint material_intermediate_product_only check (is_intermediate_product = 0 or kind = 'material');
