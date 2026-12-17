-- Início e fim da tarefa (17/12/2026): o operador marca o início da etapa e o apontamento grava os minutos trabalhados.
-- production_stage_start guarda os inícios abertos (um por pessoa e etapa); some ao apontar ou ao cancelar, por isso não é
-- lançamento. O apontamento ganha o início (UTC), os minutos e se foram informados em vez de medidos; todos anuláveis ou com
-- padrão, e o apontamento da API anterior continua válido. A correção do administrador é uma linha só-inserção, como o
-- estorno, e a mais recente de cada apontamento vale (fixed_minutes na visão stage_report_author).
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create table production_stage_start (
  plant_id varchar(255) not null,
  order_id uuid not null,
  id uuid not null,
  piece_index int not null check (piece_index >= 0),
  step_index int not null check (step_index >= 0),
  actor_name longtext not null,
  actor_issuer varchar(255) not null,
  actor_subject varchar(255) not null,
  started_at datetime(6) not null,
  primary key (plant_id, order_id, id),
  unique key ix_production_stage_start_person (plant_id, order_id, piece_index, step_index, actor_issuer, actor_subject),
  constraint fk_production_stage_start_order foreign key (plant_id, order_id) references production_order (plant_id, id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

alter table production_stage_report
  add column started_at datetime(6) null,
  add column worked_minutes int null,
  add column worked_typed boolean not null default false,
  add constraint ck_production_stage_report_worked check (worked_minutes is null or worked_minutes >= 0);

create table production_report_worked_fix (
  sequence_id bigint not null auto_increment,
  plant_id varchar(255) not null,
  order_id uuid not null,
  request_id uuid not null,
  report_id uuid not null,
  minutes int not null check (minutes >= 0),
  actor_name longtext not null,
  actor_issuer longtext not null,
  actor_subject longtext not null,
  occurred_at datetime(6) not null,
  primary key (sequence_id),
  unique key ix_production_report_worked_fix_request (plant_id, order_id, request_id),
  key ix_production_report_worked_fix_report (plant_id, order_id, report_id, sequence_id),
  constraint fk_production_report_worked_fix_order foreign key (plant_id, order_id) references production_order (plant_id, id),
  constraint fk_production_report_worked_fix_report foreign key (plant_id, order_id, report_id)
    references production_stage_report (plant_id, order_id, request_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger production_report_worked_fix_append_only_delete before delete on production_report_worked_fix for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger production_report_worked_fix_append_only_update before update on production_report_worked_fix for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create or replace view stage_report_author as
select r.*, case when coalesce(a.removed,false) then concat(r.actor_name,' (Removido)') else r.actor_name end as display_actor,
  exists(select 1 from production_report_reversal v where v.plant_id=r.plant_id and v.order_id=r.order_id and v.report_id=r.request_id)
    as reversed,
  (select f.minutes from production_report_worked_fix f where f.plant_id=r.plant_id and f.order_id=r.order_id and f.report_id=r.request_id
    order by f.sequence_id desc limit 1) as fixed_minutes
from production_stage_report r left join account_display a on a.issuer=r.actor_issuer and a.subject=r.actor_subject;
