-- Fase 0 da composição: levantamento só de leitura no banco do cliente.
-- Tudo roda numa transação READ ONLY: qualquer escrita falha.
set session transaction read only;
start transaction read only;

select '1. produtos com ficha publicada' as secao;
select i.group_id, count(*) as produtos, sum(i.active) as ativos
from item i
where i.kind = 'product' and exists (select 1 from publication p where p.product_id = i.id)
group by i.group_id;

select '2. linhas de material na ficha do produto (ultima versao, produtos ativos)' as secao;
with latest as (
  select p.product_id, p.body from publication p join item i on i.id = p.product_id
  where i.kind = 'product' and i.active
    and p.version = (select max(v.version) from publication v where v.product_id = p.product_id)
), outputs as (
  select distinct json_value(p.body, '$.output.materialId') as id from publication p
  where json_value(p.body, '$.output.materialId') is not null
)
select i.group_id,
       count(distinct l.product_id) as produtos_com_material,
       count(*) as linhas,
       sum(not (m.is_subproduct or m.id in (select id from outputs))) as linhas_materia_prima,
       sum(m.is_subproduct or m.id in (select id from outputs)) as linhas_subproduto
from latest l join item i on i.id = l.product_id
cross join json_table(l.body, '$.sheet.materials[*]' columns (material_id char(36) path '$.materialId')) mt
join item m on m.id = mt.material_id
group by i.group_id;

select '3. pecas: usadas em mais de um produto e com roteiro ou corte diferente' as secao;
with latest as (
  select p.product_id, p.body from publication p join item i on i.id = p.product_id
  where i.kind = 'product' and i.active
    and p.version = (select max(v.version) from publication v where v.product_id = p.product_id)
), pc as (
  select i.group_id, l.product_id, jt.part_id,
         md5(json_compact(json_extract(l.body, concat('$.sheet.pieces[', jt.n - 1, '].steps')))) as steps,
         concat_ws('|', ifnull(jt.ppp, '-'), ifnull(jt.ppc, '-'), ifnull(jt.mpc, '-'), ifnull(jt.th, '-')) as corte,
         md5(ifnull(json_compact(json_extract(l.body, concat('$.sheet.pieces[', jt.n - 1, '].stageMinutes'))), '{}')) as tempos
  from latest l join item i on i.id = l.product_id
  cross join json_table(l.body, '$.sheet.pieces[*]' columns (
    n for ordinality,
    part_id char(36) path '$.partId',
    ppp varchar(40) path '$.piecesPerPlate',
    ppc varchar(40) path '$.piecesPerCut',
    mpc varchar(40) path '$.minutesPerCut',
    th varchar(40) path '$.thicknessMm')) jt
), por_peca as (
  select group_id, part_id,
         count(distinct product_id) as produtos,
         count(distinct concat_ws('#', steps, corte, tempos)) as variantes,
         count(distinct steps) as roteiros,
         count(distinct corte) as cortes,
         count(distinct tempos) as tempos
  from pc group by group_id, part_id
)
select group_id,
       count(*) as pecas_nas_fichas,
       sum(produtos > 1) as em_mais_de_um_produto,
       sum(produtos > 1 and variantes > 1) as com_alguma_diferenca,
       sum(produtos > 1 and roteiros > 1) as roteiro_diferente,
       sum(produtos > 1 and cortes > 1) as corte_diferente,
       sum(produtos > 1 and tempos > 1) as tempo_diferente,
       max(variantes) as maior_numero_de_variantes
from por_peca group by group_id;

select '3b. pecas cadastradas' as secao;
select i.group_id, count(*) as pecas, sum(i.active) as ativas
from item i where i.kind = 'part' group by i.group_id;

select '4. produtos produtores (output), ultima versao' as secao;
select i.group_id, count(*) as produtores, sum(i.active) as ativos
from publication p join item i on i.id = p.product_id
where p.version = (select max(v.version) from publication v where v.product_id = p.product_id)
  and json_value(p.body, '$.output.materialId') is not null
group by i.group_id;

select '5. OS por situacao' as secao;
select group_id,
       sum(released_at is null and closed_at is null) as rascunho,
       sum(released_at is not null and closed_at is null) as liberadas_abertas,
       sum(closed_at is not null) as encerradas,
       sum(closed_at is null and stock_output is not null) as abertas_com_output
from production_order group by group_id;

select '6. materias-primas ativas por origem do preco' as secao;
with outputs as (
  select distinct json_value(p.body, '$.output.materialId') as id from publication p
  where json_value(p.body, '$.output.materialId') is not null
), compra as (
  select distinct p.material_id from material_purchase p
  where not exists (select 1 from stock_movement s where s.plant_id = p.plant_id and s.request_id = p.reversal_id)
), inventario as (
  select distinct a.material_id from stock_account a where a.opening_cost is not null
), em_uso as (
  select distinct mt.material_id
  from publication p join item i on i.id = p.product_id
  cross join json_table(p.body, '$.sheet.materials[*]' columns (material_id char(36) path '$.materialId')) mt
  where i.kind = 'product' and i.active
    and p.version = (select max(v.version) from publication v where v.product_id = p.product_id)
)
select m.group_id,
       count(*) as materias_primas,
       sum(m.id in (select material_id from compra)) as com_compra,
       sum(m.id not in (select material_id from compra) and m.id in (select material_id from inventario)) as so_inventario_inicial,
       sum(m.id not in (select material_id from compra) and m.id not in (select material_id from inventario)) as sem_preco,
       sum(m.id not in (select material_id from compra) and m.id not in (select material_id from inventario)
           and m.id in (select material_id from em_uso)) as sem_preco_e_em_uso,
       sum(m.id in (select material_id from compra) and m.id in (select material_id from inventario)) as compra_e_inventario
from item m
where m.kind = 'material' and m.active and not m.is_subproduct and m.id not in (select id from outputs)
group by m.group_id;

select '6b. subprodutos ativos' as secao;
with outputs as (
  select distinct json_value(p.body, '$.output.materialId') as id from publication p
  where json_value(p.body, '$.output.materialId') is not null
)
select m.group_id, count(*) as subprodutos,
       sum(m.is_subproduct) as marcados, sum(m.id in (select id from outputs)) as com_produtor
from item m where m.kind = 'material' and m.active and (m.is_subproduct or m.id in (select id from outputs))
group by m.group_id;

select '7. etapas das fichas sem R$/hora, por fabrica' as secao;
with latest as (
  select i.group_id, p.body from publication p join item i on i.id = p.product_id
  where i.kind = 'product' and i.active
    and p.version = (select max(v.version) from publication v where v.product_id = p.product_id)
), etapas as (
  select distinct l.group_id, st.step
  from latest l cross join json_table(l.body, '$.sheet.pieces[*]' columns (
    nested path '$.steps[*]' columns (step varchar(80) path '$'))) st
  where st.step is not null
)
select pl.group_id, pl.id as fabrica,
       count(*) as etapas_usadas,
       sum(r.stage is null) as sem_valor_hora
from etapas e join plant pl on pl.group_id = e.group_id
left join cost_stage_rate r on r.plant_id = pl.id and r.stage = e.step
group by pl.group_id, pl.id;

rollback;
