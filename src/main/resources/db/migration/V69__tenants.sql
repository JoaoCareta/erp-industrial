-- Auditoria P3 (login por cliente) e P6.6 (suspender cliente). Cada grupo é um cliente com o próprio emissor (realm do
-- Keycloak). A API só aceita tokens de emissores de clientes ativos, e uma conta só vale com o emissor do seu grupo.
-- `web_host` é o endereço do cliente; `directory_client` é o cliente do diretório no realm dele.
create table tenant (
    group_id varchar(255) primary key,
    issuer varchar(512) not null,
    jwks_uri varchar(1024) not null,
    realm varchar(255) not null,
    web_host varchar(255) unique,
    directory_client varchar(255) not null default 'erp-directory',
    active boolean not null default true check (active in (0,1)),
    suspended_at datetime(6),
    check ((active = 1) = (suspended_at is null)),
    foreign key (group_id) references business_group(id),
    index tenant_issuer (issuer, active)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

-- Os grupos que já existem usam o emissor configurado hoje.
set @issuer = '${issuer}';
insert into tenant(group_id, issuer, jwks_uri, realm)
select id, @issuer, '${jwks}', substring_index(@issuer, '/realms/', -1) from business_group;

-- Numa instalação com um cliente só, o endereço dele é o do emissor (o login fica no endereço do cliente).
update tenant set web_host = lower(substring_index(substring_index(substring_index(@issuer, '://', -1), '/', 1), ':', 1))
where (select count(*) from business_group) = 1;
