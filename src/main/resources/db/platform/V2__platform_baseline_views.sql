-- Baseline do corte (ADR 0011): as visões de platform, com o texto da última definição no legado.

-- Acesso (access)

create view account_display as
select issuer,subject,name,removed_at is not null as removed from account;

create view effective_role as
select a.id as account_id,a.issuer,a.subject,p.group_id,p.id as plant_id,
       b.sector_id,b.role_id,b.plant_id is null as group_wide
from account a join assignment b on b.account_id=a.id
join plant p on p.group_id=b.group_id and (b.plant_id is null or b.plant_id=p.id)
where a.active;

create view effective_action as
select r.*,ra.action from effective_role r join role_action ra on ra.role_id=r.role_id
where (ra.action not in ('engineering.edit','engineering.publish','account.suspend') or r.group_wide)
and not exists(select 1 from operational_grant g where g.plant_id=r.plant_id and g.account_id=r.account_id and g.action=ra.action and not g.enabled)
union
select r.account_id,r.issuer,r.subject,r.group_id,r.plant_id,null,r.role_id,false,g.action
from effective_role r join operational_grant g on g.account_id=r.account_id and g.plant_id=r.plant_id where g.enabled
union
select r.account_id,r.issuer,r.subject,r.group_id,r.plant_id,r.sector_id,r.role_id,r.group_wide,op.action
from effective_role r cross join operational_action op where r.role_id='admin' and r.sector_id is null;
