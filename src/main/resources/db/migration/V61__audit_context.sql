-- Auditoria P4.3 e P4.8: emissor, nome, grupo, fábrica e IP de quem agiu; negativas repetidas do mesmo usuário,
-- ação e alvo dentro de um minuto viram uma linha com contador.
alter table access_audit
    add column issuer longtext null after actor,
    add column actor_name varchar(160) null after issuer,
    add column group_id varchar(255) null after actor_name,
    add column plant_id varchar(255) null after group_id,
    add column ip varchar(45) null after reason,
    add column occurrences int not null default 1 after ip,
    add column last_at datetime(6) null after occurrences,
    add index access_audit_time (occurred_at),
    add index access_audit_group (group_id, occurred_at),
    add index access_audit_plant (plant_id, occurred_at);

-- O histórico anterior guarda a fábrica no começo do alvo e o assunto do token no autor.
update access_audit a join plant p on p.id = substring_index(a.target, '/', 1)
set a.plant_id = p.id, a.group_id = p.group_id;
update access_audit a join account c on c.subject = a.actor
set a.issuer = c.issuer, a.actor_name = left(c.name, 160), a.group_id = coalesce(a.group_id, c.group_id);
