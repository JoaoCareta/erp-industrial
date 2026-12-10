-- O setor cadastra os parâmetros que o cartão da etapa dele mostra na ficha (tipo e nome; o valor fica na etapa) e a marca
-- de setor de corte a laser, cuja etapa leva o cálculo do corte. Os setores que já existem ficam sem parâmetros e sem marca.
alter table sector add column cutting tinyint(1) not null default 0,
    add column parameters longtext character set utf8mb4 collate utf8mb4_bin not null default '[]',
    add constraint ck_sector_cutting check (cutting in (0, 1)),
    add constraint ck_sector_parameters check (json_valid(parameters));
