-- Read projections keep the stored name and original authorship immutable.
create view stage_report_author as
select r.*, case when a.removed_at is null then r.actor_name else concat(r.actor_name,' (Removido)') end as display_actor
from production_stage_report r left join account a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

create view internal_receipt_author as
select r.*, case when a.removed_at is null then r.actor_name else concat(r.actor_name,' (Removido)') end as display_actor
from internal_receipt r left join account a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;

create view kit_correction_author as
select c.*, case when a.removed_at is null then coalesce(a.name,c.actor_subject) else concat(a.name,' (Removido)') end as display_actor
from kit_correction c left join account a on a.issuer=c.actor_issuer and a.subject=c.actor_subject;

alter table publication add column actor_issuer varchar(512), add column actor_snapshot longtext;
