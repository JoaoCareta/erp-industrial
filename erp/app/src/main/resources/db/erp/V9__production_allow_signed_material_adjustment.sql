-- Composição, 7.3 (08/12/2026): o consumo informado no apontamento vira o ajuste do operador sobre a baixa automática:
-- positivo na perda, negativo na sobra, nunca zero. A regra herdada da baseline (CONSTRAINT_1, consumed > 0) dá lugar a
-- ck_production_stage_report_consumed. Só afrouxa: a versão anterior da API, que grava só positivo, continua válida (ADR 0011, M5).
alter table production_stage_report
  drop constraint `CONSTRAINT_1`,
  add constraint ck_production_stage_report_consumed check (
    material_id is null and consumed is null or material_id is not null and consumed is not null and consumed <> 0
  );
