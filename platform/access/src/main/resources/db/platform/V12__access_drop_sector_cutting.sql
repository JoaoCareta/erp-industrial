-- O corte a laser deixou de ser regra do sistema (ADR 0023): a V11 levou a marca para os parâmetros do setor, e a versão
-- anterior da API, a última que lia `cutting`, já saiu do ar.
alter table sector drop constraint ck_sector_cutting, drop column cutting;
