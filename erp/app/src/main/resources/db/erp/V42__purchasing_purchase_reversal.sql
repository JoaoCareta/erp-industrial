-- As compras estornadas, para o filtro de situação do histórico de Compras: o estorno é o movimento do Estoque que desfaz a
-- entrada da compra, feito em Compras ou, antes do Dia na fábrica (A1-23), no próprio Estoque.
create view purchase_reversal as
select p.plant_id,p.id from material_purchase p
join stock_reversal s on s.plant_id=p.plant_id and s.material_id=p.material_id and s.source_id=p.movement_id;
