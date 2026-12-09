-- Economia (09/12/2026): o apontamento anterior à lista de materiais (V15) vira linhas com previsto = real = o que a baixa
-- dele tirou do estoque (stock_movement, kind = 'consumption'), por material: sem economia nem excesso retroativos; o
-- apontamento sem baixa não ganha linha; o custo fica nulo. Correção de dados idempotente (ADR 0011, M6): o apontamento que já
-- tem a linha do material não é copiado de novo.
-- Contagem esperada: select count(distinct m.plant_id, m.order_id, m.report_id, m.material_id) from stock_movement m join
-- production_stage_report r on r.plant_id = m.plant_id and r.order_id = m.order_id and r.request_id = m.report_id
-- where m.kind = 'consumption' (linhas novas em production_report_material).
insert into production_report_material(plant_id, order_id, request_id, material_id, planned, actual, unit_cost)
select m.plant_id, m.order_id, m.report_id, m.material_id, -sum(m.quantity), -sum(m.quantity), null
  from stock_movement m
  join production_stage_report r on r.plant_id = m.plant_id and r.order_id = m.order_id and r.request_id = m.report_id
  where m.kind = 'consumption'
    and not exists (
      select 1 from production_report_material x
        where x.plant_id = m.plant_id and x.order_id = m.order_id and x.request_id = m.report_id and x.material_id = m.material_id
    )
  group by m.plant_id, m.order_id, m.report_id, m.material_id;
