-- Base do reset (ADR 0036): as tabelas de platform, iguais às do banco de produção em 28/12/2026. Uma seção por contexto
-- dono, com os nomes de restrição que o banco já tinha. Migração integrada não se edita: a correção é uma migração nova (M4).

-- Acesso (access)

CREATE TABLE `access_audit` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `occurred_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `actor` longtext NOT NULL,
  `issuer` longtext DEFAULT NULL,
  `actor_name` varchar(160) DEFAULT NULL,
  `group_id` varchar(255) DEFAULT NULL,
  `plant_id` varchar(255) DEFAULT NULL,
  `action` longtext NOT NULL,
  `target` longtext NOT NULL,
  `result` longtext NOT NULL,
  `reason` longtext NOT NULL,
  `ip` varchar(45) DEFAULT NULL,
  `occurrences` int(11) NOT NULL DEFAULT 1,
  `last_at` datetime(6) DEFAULT NULL,
  `correlation` uuid NOT NULL,
  PRIMARY KEY (`id`),
  KEY `access_audit_time` (`occurred_at`),
  KEY `access_audit_group` (`group_id`,`occurred_at`),
  KEY `access_audit_plant` (`plant_id`,`occurred_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `business_group` (
  `id` varchar(255) NOT NULL,
  `name` longtext NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `account` (
  `id` uuid NOT NULL,
  `group_id` varchar(255) NOT NULL,
  `issuer` varchar(512) NOT NULL,
  `subject` varchar(191) NOT NULL,
  `name` longtext NOT NULL,
  `active` tinyint(1) NOT NULL DEFAULT 1 CHECK (`active` in (0,1)),
  `directory_login` varchar(128) DEFAULT NULL,
  `removed_at` datetime(6) DEFAULT NULL,
  `email` varchar(254) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `group_id` (`group_id`,`id`),
  UNIQUE KEY `issuer` (`issuer`,`subject`),
  UNIQUE KEY `account_directory_login` (`issuer`,`directory_login`),
  CONSTRAINT `account_ibfk_1` FOREIGN KEY (`group_id`) REFERENCES `business_group` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `job_role` (
  `id` varchar(191) NOT NULL,
  `name` varchar(128) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `operational_action` (
  `action` varchar(255) NOT NULL,
  PRIMARY KEY (`action`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `plant` (
  `id` varchar(255) NOT NULL,
  `group_id` varchar(255) NOT NULL,
  `name` longtext NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `group_id` (`group_id`,`id`),
  UNIQUE KEY `group_id_2` (`group_id`,`name`) USING HASH,
  CONSTRAINT `plant_ibfk_1` FOREIGN KEY (`group_id`) REFERENCES `business_group` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `access_profile` (
  `id` uuid NOT NULL,
  `plant_id` varchar(255) NOT NULL,
  `name` varchar(128) NOT NULL,
  `description` varchar(255) NOT NULL DEFAULT '',
  `scope` enum('unit','sectors') NOT NULL,
  `revision` int(11) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `plant_id` (`plant_id`,`id`),
  UNIQUE KEY `plant_id_2` (`plant_id`,`name`),
  CONSTRAINT `access_profile_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `access_profile_right` (
  `profile_id` uuid NOT NULL,
  `permission_key` varchar(80) NOT NULL,
  `plant_id` varchar(255) NOT NULL DEFAULT '',
  PRIMARY KEY (`profile_id`,`permission_key`),
  KEY `access_profile_right_plant` (`plant_id`,`profile_id`),
  CONSTRAINT `access_profile_right_ibfk_1` FOREIGN KEY (`profile_id`) REFERENCES `access_profile` (`id`) ON DELETE CASCADE,
  CONSTRAINT `access_profile_right_plant` FOREIGN KEY (`plant_id`, `profile_id`) REFERENCES `access_profile` (`plant_id`, `id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `operational_decision` (
  `plant_id` varchar(255) NOT NULL,
  `request_id` uuid NOT NULL,
  `account_id` uuid NOT NULL,
  `action` varchar(255) NOT NULL,
  `enabled` tinyint(1) NOT NULL,
  `reason` varchar(500) NOT NULL,
  PRIMARY KEY (`plant_id`,`request_id`),
  CONSTRAINT `operational_decision_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `operational_grant` (
  `group_id` varchar(255) NOT NULL,
  `plant_id` varchar(255) NOT NULL,
  `account_id` uuid NOT NULL,
  `action` varchar(255) NOT NULL,
  `enabled` tinyint(1) NOT NULL,
  PRIMARY KEY (`plant_id`,`account_id`,`action`),
  KEY `group_id` (`group_id`,`plant_id`),
  KEY `group_id_2` (`group_id`,`account_id`),
  CONSTRAINT `operational_grant_ibfk_1` FOREIGN KEY (`group_id`, `plant_id`) REFERENCES `plant` (`group_id`, `id`),
  CONSTRAINT `operational_grant_ibfk_2` FOREIGN KEY (`group_id`, `account_id`) REFERENCES `account` (`group_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `plant_calendar` (
  `plant_id` varchar(255) NOT NULL,
  `time_zone` varchar(100) NOT NULL,
  PRIMARY KEY (`plant_id`),
  CONSTRAINT `plant_calendar_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `removed_record` (
  `sequence_id` bigint(20) NOT NULL AUTO_INCREMENT,
  `kind` enum('account','team','profile') NOT NULL,
  `plant_id` varchar(255) DEFAULT NULL,
  `record_id` uuid NOT NULL,
  `removed_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `snapshot` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL CHECK (json_valid(`snapshot`)),
  PRIMARY KEY (`sequence_id`),
  KEY `removed_record_lookup` (`kind`,`record_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `role_action` (
  `role_id` varchar(191) NOT NULL,
  `action` varchar(255) NOT NULL,
  PRIMARY KEY (`role_id`,`action`),
  CONSTRAINT `role_action_ibfk_1` FOREIGN KEY (`role_id`) REFERENCES `job_role` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `sector` (
  `plant_id` varchar(255) NOT NULL,
  `id` varchar(255) NOT NULL,
  `name` varchar(128) NOT NULL,
  `production_step` tinyint(1) NOT NULL DEFAULT 1,
  `parameters` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '[]',
  `request_key` uuid DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`id`),
  CONSTRAINT `sector_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `ck_sector_production_step` CHECK (`production_step` in (0,1)),
  CONSTRAINT `ck_sector_parameters` CHECK (json_valid(`parameters`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `access_team` (
  `id` uuid NOT NULL,
  `plant_id` varchar(255) NOT NULL,
  `sector_id` varchar(255) NOT NULL,
  `name` varchar(128) NOT NULL,
  `revision` int(11) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `plant_id` (`plant_id`,`id`),
  UNIQUE KEY `plant_id_2` (`plant_id`,`sector_id`,`name`),
  CONSTRAINT `access_team_ibfk_1` FOREIGN KEY (`plant_id`, `sector_id`) REFERENCES `sector` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `access_team_right` (
  `team_id` uuid NOT NULL,
  `permission_key` varchar(80) NOT NULL,
  PRIMARY KEY (`team_id`,`permission_key`),
  CONSTRAINT `access_team_right_ibfk_1` FOREIGN KEY (`team_id`) REFERENCES `access_team` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `assignment` (
  `group_id` varchar(255) NOT NULL,
  `account_id` uuid NOT NULL,
  `role_id` varchar(191) NOT NULL,
  `plant_id` varchar(255) DEFAULT NULL,
  `sector_id` varchar(255) DEFAULT NULL,
  `plant_scope` varchar(256) GENERATED ALWAYS AS (if(`plant_id` is null,'0',concat('1',`plant_id`))) STORED,
  `sector_scope` varchar(256) GENERATED ALWAYS AS (if(`sector_id` is null,'0',concat('1',`sector_id`))) STORED,
  UNIQUE KEY `account_id` (`account_id`,`role_id`,`plant_scope`,`sector_scope`),
  KEY `role_id` (`role_id`),
  KEY `group_id` (`group_id`,`account_id`),
  KEY `group_id_2` (`group_id`,`plant_id`),
  KEY `plant_id` (`plant_id`,`sector_id`),
  CONSTRAINT `assignment_ibfk_1` FOREIGN KEY (`role_id`) REFERENCES `job_role` (`id`),
  CONSTRAINT `assignment_ibfk_2` FOREIGN KEY (`group_id`, `account_id`) REFERENCES `account` (`group_id`, `id`),
  CONSTRAINT `assignment_ibfk_3` FOREIGN KEY (`group_id`, `plant_id`) REFERENCES `plant` (`group_id`, `id`),
  CONSTRAINT `assignment_ibfk_4` FOREIGN KEY (`plant_id`, `sector_id`) REFERENCES `sector` (`plant_id`, `id`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`sector_id` is null or `plant_id` is not null)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `team_member` (
  `group_id` varchar(255) NOT NULL,
  `plant_id` varchar(255) NOT NULL,
  `sector_id` varchar(255) NOT NULL,
  `account_id` uuid NOT NULL,
  PRIMARY KEY (`plant_id`,`sector_id`,`account_id`),
  KEY `group_id` (`group_id`,`plant_id`),
  KEY `group_id_2` (`group_id`,`account_id`),
  CONSTRAINT `team_member_ibfk_1` FOREIGN KEY (`group_id`, `plant_id`) REFERENCES `plant` (`group_id`, `id`),
  CONSTRAINT `team_member_ibfk_2` FOREIGN KEY (`plant_id`, `sector_id`) REFERENCES `sector` (`plant_id`, `id`),
  CONSTRAINT `team_member_ibfk_3` FOREIGN KEY (`group_id`, `account_id`) REFERENCES `account` (`group_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `tenant` (
  `group_id` varchar(255) NOT NULL,
  `issuer` varchar(512) NOT NULL,
  `jwks_uri` varchar(1024) NOT NULL,
  `realm` varchar(255) NOT NULL,
  `web_host` varchar(255) DEFAULT NULL,
  `directory_client` varchar(255) NOT NULL DEFAULT 'erp-directory',
  `active` tinyint(1) NOT NULL DEFAULT 1 CHECK (`active` in (0,1)),
  `suspended_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`group_id`),
  UNIQUE KEY `web_host` (`web_host`),
  KEY `tenant_issuer` (`issuer`,`active`),
  CONSTRAINT `tenant_ibfk_1` FOREIGN KEY (`group_id`) REFERENCES `business_group` (`id`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`active` = 1 = (`suspended_at` is null))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `user_policy` (
  `plant_id` varchar(255) NOT NULL,
  `account_id` uuid NOT NULL,
  `administrator` tinyint(1) NOT NULL DEFAULT 0,
  `revision` int(11) NOT NULL DEFAULT 1,
  `profile_id` uuid DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`account_id`),
  KEY `account_id` (`account_id`),
  KEY `user_policy_profile` (`plant_id`,`profile_id`),
  CONSTRAINT `user_policy_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `user_policy_ibfk_2` FOREIGN KEY (`account_id`) REFERENCES `account` (`id`),
  CONSTRAINT `user_policy_profile` FOREIGN KEY (`plant_id`, `profile_id`) REFERENCES `access_profile` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `access_team_member` (
  `plant_id` varchar(255) NOT NULL,
  `team_id` uuid NOT NULL,
  `account_id` uuid NOT NULL,
  PRIMARY KEY (`plant_id`,`team_id`,`account_id`),
  KEY `plant_id` (`plant_id`,`account_id`),
  CONSTRAINT `access_team_member_ibfk_1` FOREIGN KEY (`plant_id`, `team_id`) REFERENCES `access_team` (`plant_id`, `id`) ON DELETE CASCADE,
  CONSTRAINT `access_team_member_ibfk_2` FOREIGN KEY (`plant_id`, `account_id`) REFERENCES `user_policy` (`plant_id`, `account_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `person_rule` (
  `plant_id` varchar(255) NOT NULL,
  `account_id` uuid NOT NULL,
  `permission_key` varchar(80) NOT NULL,
  `sector_id` varchar(255) DEFAULT NULL,
  `decision` enum('allow','deny') NOT NULL,
  `sector_scope` varchar(256) GENERATED ALWAYS AS (if(`sector_id` is null,'0',concat('1',`sector_id`))) STORED,
  UNIQUE KEY `plant_id` (`plant_id`,`account_id`,`permission_key`,`sector_scope`),
  KEY `plant_id_2` (`plant_id`,`sector_id`),
  CONSTRAINT `person_rule_ibfk_1` FOREIGN KEY (`plant_id`, `account_id`) REFERENCES `user_policy` (`plant_id`, `account_id`) ON DELETE CASCADE,
  CONSTRAINT `person_rule_ibfk_2` FOREIGN KEY (`plant_id`, `sector_id`) REFERENCES `sector` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `team_schedule` (
  `plant_id` varchar(255) NOT NULL,
  `team_id` uuid NOT NULL,
  `since` date NOT NULL,
  `sector_id` varchar(255) NOT NULL,
  `stations` int(11) NOT NULL,
  `shifts` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  PRIMARY KEY (`team_id`,`since`),
  KEY `ix_team_schedule_plant` (`plant_id`,`since`),
  CONSTRAINT `fk_team_schedule_plant` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `ck_team_schedule_stations` CHECK (`stations` between 1 and 999),
  CONSTRAINT `ck_team_schedule_shifts` CHECK (json_valid(`shifts`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Catálogos que toda instalação recebe (legado V1, V5, V29, V43 e V47). Numa instalação que já existe, o corte
-- substitui estas linhas pelas do banco de origem, que pode ter papéis próprios do cliente.
insert into job_role values ('leader','Líder'),('manager','Gerente de unidade'),('regional','Gerente regional'),
('admin','Administrador do grupo'),('operator','Operador');
insert into role_action values ('leader','team.read'),('manager','team.read'),('manager','engineering.read'),
('regional','team.read'),('regional','engineering.read'),('admin','team.read'),('admin','engineering.read'),
('admin','engineering.edit'),('admin','engineering.publish');
insert into operational_action(action) values
    ('production.read'),
    ('production.create'),
    ('production.release'),
    ('production.report'),
    ('production.receive'),
    ('production.correct'),
    ('production.close'),
    ('stock.read'),
    ('stock.write'),
    ('sales.read'),
    ('sales.write'),
    ('purchases.read'),
    ('purchases.write'),
    ('outsourcing.read'),
    ('outsourcing.write'),
    ('planning.read'),
    ('planning.write'),
    ('costs.read'),
    ('dashboard.read'),
    ('access.operations'),
    ('dashboard.management'),
    ('costs.write');
