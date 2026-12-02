-- Perda apontada na etapa do Kanban: sai do saldo da etapa e não segue para a próxima.
-- No MariaDB o check de coluna pertence à definição da coluna: troca-se com modify, não por nome.
alter table production_stage_report
    modify quantity int not null check (quantity >= 0),
    add column lost int not null default 0 check (lost >= 0),
    add constraint stage_report_amount check (quantity > 0 or lost > 0);

-- A view fixa as colunas de r.* ao ser criada: recria para expor a perda.
create or replace view stage_report_author as
select r.*, case when a.removed_at is null then r.actor_name else concat(r.actor_name,' (Removido)') end as display_actor
from production_stage_report r left join account a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;
