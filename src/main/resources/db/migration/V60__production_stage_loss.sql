-- Perda apontada na etapa do Kanban: sai do saldo da etapa e não segue para a próxima.
-- O número fica acima das migrações já aplicadas na master (até V54) para não colidir depois do rebase.
alter table production_stage_report add column lost int not null default 0 check (lost >= 0);
alter table production_stage_report drop constraint quantity;
alter table production_stage_report add constraint stage_report_amount
    check (quantity >= 0 and (quantity > 0 or lost > 0));
