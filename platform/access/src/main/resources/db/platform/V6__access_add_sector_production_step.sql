-- Setor marcado como "não é uma etapa da produção" (administrativo, comercial...) não aparece entre as etapas do roteiro
-- da Engenharia. Os setores que já existem continuam como etapa; o administrador desmarca os que não são.
alter table sector add column production_step tinyint(1) not null default 1,
    add constraint ck_sector_production_step check (production_step in (0, 1));
