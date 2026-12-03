-- Auditoria 2.7/2.8: códigos e nomes com o mesmo teto da API, e código único sem diferenciar caixa nem acento.
alter table item
    modify code varchar(40) collate utf8mb4_nopad_bin not null,
    modify name varchar(160) collate utf8mb4_nopad_bin not null,
    modify dimension varchar(80) collate utf8mb4_nopad_bin not null,
    add column code_key varchar(40) character set utf8mb4 collate utf8mb4_unicode_ci as (code) stored,
    add unique key item_code_key (group_id, kind, code_key);

alter table stock_account
    modify material_code varchar(40) collate utf8mb4_nopad_bin not null,
    modify material_name varchar(160) collate utf8mb4_nopad_bin not null,
    modify unit_code varchar(40) collate utf8mb4_nopad_bin not null;

alter table production_order
    modify product_code varchar(40) collate utf8mb4_nopad_bin not null,
    modify product_name varchar(160) collate utf8mb4_nopad_bin not null;

alter table sector modify name varchar(128) collate utf8mb4_nopad_bin not null;
alter table job_role modify name varchar(128) collate utf8mb4_nopad_bin not null;
