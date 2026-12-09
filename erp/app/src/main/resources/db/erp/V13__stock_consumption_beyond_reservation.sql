-- Economia (08/12/2026): a baixa do apontamento sai da reserva da OS, depois do saldo livre, e o que passar dos dois deixa o
-- físico negativo. A baixa da OS sem reserva do material deixa de exigir a linha da reserva (stock_consumption_reservation;
-- o índice de mesmo nome fica). A devolução de uma baixa (kind = 'return') repete a OS, o apontamento e o material da baixa,
-- por isso o tipo entra na chave ix_stock_movement_report_material (V10); a origem continua única por material (plant_id_3).
-- Só afrouxa: a versão anterior da API continua válida (ADR 0011, M5).
alter table stock_movement
  drop foreign key stock_consumption_reservation,
  add unique key ix_stock_movement_report_material_kind (plant_id, order_id, report_id, material_id, kind),
  drop key ix_stock_movement_report_material,
  drop constraint stock_movement_kind,
  add constraint stock_movement_kind check (
    kind in ('opening','receipt','internal') and quantity > 0 and source_id is null and order_id is null and report_id is null
    or kind = 'reversal' and quantity < 0 and source_id is not null and order_id is null and report_id is null
    or kind = 'consumption' and quantity < 0 and source_id is null and order_id is not null and report_id is not null
    or kind = 'return' and quantity > 0 and source_id is not null and order_id is not null and report_id is not null
  );
