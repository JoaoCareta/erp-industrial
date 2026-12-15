-- Produtividade (ADR 0021): as máquinas de cada setor, as preventivas delas e as manutenções feitas. O setor fica gravado sem
-- chave estrangeira: ele é do Acesso, pode ser excluído, e a máquina espera ser movida. A manutenção guarda o setor que a
-- máquina tinha, porque o tempo parada sai das horas dele mesmo depois de a máquina mudar. Máquina e preventiva excluídas saem
-- das listas e ficam no histórico. Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create table machine (
  plant_id varchar(255) not null,
  id uuid not null,
  name varchar(160) not null,
  sector_id varchar(255) not null,
  removed_at datetime(6),
  primary key (plant_id, id),
  constraint fk_machine_plant foreign key (plant_id) references plant (id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table machine_plan (
  plant_id varchar(255) not null,
  id uuid not null,
  machine_id uuid not null,
  service varchar(160) not null,
  every_days int not null,
  last_done date not null,
  removed_at datetime(6),
  primary key (plant_id, id),
  constraint ck_machine_plan_every_days check (every_days between 1 and 3650),
  constraint fk_machine_plan_machine foreign key (plant_id, machine_id) references machine (plant_id, id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table machine_maintenance (
  sequence_id bigint not null auto_increment,
  plant_id varchar(255) not null,
  id uuid not null,
  machine_id uuid not null,
  plan_id uuid,
  sector_id varchar(255) not null,
  event_date date not null,
  stopped_minutes int not null,
  note varchar(500) not null,
  actor_subject longtext not null,
  actor_issuer longtext not null,
  recorded_at datetime(6) not null default utc_timestamp(6),
  primary key (plant_id, id),
  unique key ix_machine_maintenance_sequence (sequence_id),
  key ix_machine_maintenance_date (plant_id, event_date, sequence_id),
  key ix_machine_maintenance_plan (plant_id, plan_id, event_date),
  constraint ck_machine_maintenance_stopped check (stopped_minutes between 0 and 1440),
  constraint fk_machine_maintenance_machine foreign key (plant_id, machine_id) references machine (plant_id, id),
  constraint fk_machine_maintenance_plan foreign key (plant_id, plan_id) references machine_plan (plant_id, id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table machine_maintenance_reversal (
  plant_id varchar(255) not null,
  maintenance_id uuid not null,
  actor_subject longtext not null,
  actor_issuer longtext not null,
  recorded_at datetime(6) not null default utc_timestamp(6),
  primary key (plant_id, maintenance_id),
  constraint fk_machine_maintenance_reversal_maintenance foreign key (plant_id, maintenance_id)
    references machine_maintenance (plant_id, id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger machine_maintenance_append_only_delete before delete on machine_maintenance for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger machine_maintenance_append_only_update before update on machine_maintenance for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger machine_maintenance_reversal_append_only_delete before delete on machine_maintenance_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger machine_maintenance_reversal_append_only_update before update on machine_maintenance_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
