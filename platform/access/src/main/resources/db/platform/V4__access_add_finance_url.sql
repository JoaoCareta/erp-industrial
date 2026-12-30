-- O endereço do Financeiro de cada cliente (ADR 0038). Ele vira link na tela, então o banco só aceita https.
alter table tenant
  add column finance_url varchar(512) default null,
  add constraint ck_tenant_finance_url check (finance_url like 'https://%');
