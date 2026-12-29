-- Base do reset (ADR 0036): as tabelas de erp, iguais às do banco de produção em 28/12/2026. Uma seção por contexto
-- dono, com os nomes de restrição que o banco já tinha. Migração integrada não se edita: a correção é uma migração nova (M4).

-- FKs em ciclo (external_return e external_shipment): a checagem fica desligada durante a criação, o que também permite
-- uma seção por contexto.
set foreign_key_checks = 0;

-- Engenharia (engineering)

CREATE TABLE `catalog_lock` (
  `group_id` varchar(255) NOT NULL,
  PRIMARY KEY (`group_id`),
  CONSTRAINT `catalog_lock_ibfk_1` FOREIGN KEY (`group_id`) REFERENCES `business_group` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `item` (
  `id` uuid NOT NULL,
  `group_id` varchar(255) NOT NULL,
  `kind` varchar(16) NOT NULL CHECK (`kind` in ('category','unit','material','product','part')),
  `code` varchar(40) NOT NULL,
  `name` varchar(160) NOT NULL,
  `dimension` varchar(80) NOT NULL,
  `active` tinyint(1) NOT NULL CHECK (`active` in (0,1)),
  `category_id` uuid DEFAULT NULL,
  `unit_id` uuid DEFAULT NULL,
  `is_intermediate_product` tinyint(1) NOT NULL DEFAULT 0,
  `code_key` varchar(40) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci GENERATED ALWAYS AS (`code`) STORED,
  `is_bundle` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `group_id_2` (`group_id`,`id`),
  UNIQUE KEY `group_id` (`group_id`,`kind`,`code`),
  UNIQUE KEY `item_code_key` (`group_id`,`kind`,`code_key`),
  KEY `group_id_3` (`group_id`,`category_id`),
  KEY `group_id_4` (`group_id`,`unit_id`),
  CONSTRAINT `item_ibfk_1` FOREIGN KEY (`group_id`) REFERENCES `business_group` (`id`),
  CONSTRAINT `item_ibfk_2` FOREIGN KEY (`group_id`, `category_id`) REFERENCES `item` (`group_id`, `id`),
  CONSTRAINT `item_ibfk_3` FOREIGN KEY (`group_id`, `unit_id`) REFERENCES `item` (`group_id`, `id`),
  CONSTRAINT `ck_item_bundle_product` CHECK (`is_bundle` = 0 or `kind` = 'product'),
  CONSTRAINT `material_intermediate_product_only` CHECK (`is_intermediate_product` = 0 or `kind` = 'material')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `draft` (
  `id` uuid NOT NULL,
  `product_id` uuid NOT NULL,
  `revision` int(11) NOT NULL,
  `body` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL CHECK (json_valid(`body`)),
  `saved_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  PRIMARY KEY (`id`),
  KEY `product_id` (`product_id`),
  KEY `ix_draft_product_saved_at` (`product_id`,`saved_at`),
  CONSTRAINT `draft_ibfk_1` FOREIGN KEY (`product_id`) REFERENCES `item` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `item_photo` (
  `item_id` uuid NOT NULL,
  `media_type` varchar(16) NOT NULL CHECK (`media_type` in ('image/png','image/jpeg')),
  `image_data` mediumblob NOT NULL,
  `group_id` varchar(255) NOT NULL DEFAULT '',
  PRIMARY KEY (`item_id`),
  KEY `item_photo_item_group` (`group_id`,`item_id`),
  CONSTRAINT `item_photo_ibfk_1` FOREIGN KEY (`item_id`) REFERENCES `item` (`id`) ON DELETE CASCADE,
  CONSTRAINT `item_photo_item_group` FOREIGN KEY (`group_id`, `item_id`) REFERENCES `item` (`group_id`, `id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `publication` (
  `product_id` uuid NOT NULL,
  `version` int(11) NOT NULL,
  `draft_id` uuid NOT NULL,
  `actor` longtext NOT NULL,
  `published_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `body` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL CHECK (json_valid(`body`)),
  `actor_issuer` varchar(512) DEFAULT NULL,
  `actor_snapshot` longtext DEFAULT NULL,
  PRIMARY KEY (`product_id`,`version`),
  UNIQUE KEY `draft_id` (`draft_id`),
  CONSTRAINT `publication_ibfk_1` FOREIGN KEY (`product_id`) REFERENCES `item` (`id`),
  CONSTRAINT `publication_ibfk_2` FOREIGN KEY (`draft_id`) REFERENCES `draft` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `removed_publication` (
  `product_id` uuid NOT NULL,
  `version` int(11) NOT NULL,
  `removed_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  PRIMARY KEY (`product_id`,`version`),
  CONSTRAINT `removed_publication_ibfk_1` FOREIGN KEY (`product_id`) REFERENCES `item` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Estoque (stock)

CREATE TABLE `assembly_separation` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `cancelled` tinyint(1) NOT NULL DEFAULT 0,
  `created_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `actor_issuer` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `cancelled_at` datetime(6) DEFAULT NULL,
  `cancelled_by` longtext DEFAULT NULL,
  `cancelled_issuer` longtext DEFAULT NULL,
  `assembled_before` int(11) NOT NULL DEFAULT 0,
  `lost` int(11) NOT NULL DEFAULT 0,
  PRIMARY KEY (`plant_id`,`order_id`,`id`),
  CONSTRAINT `assembly_separation_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`),
  CONSTRAINT `ck_assembly_separation_assembled_before` CHECK (`assembled_before` >= 0),
  CONSTRAINT `ck_assembly_separation_lost` CHECK (`lost` >= 0 and `lost` <= `quantity`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `assembly_receipt` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `separation_id` uuid NOT NULL,
  `receipt_id` uuid NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` >= 0),
  PRIMARY KEY (`plant_id`,`order_id`,`separation_id`,`receipt_id`),
  KEY `plant_id` (`plant_id`,`order_id`,`receipt_id`),
  CONSTRAINT `assembly_receipt_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`, `separation_id`) REFERENCES `assembly_separation` (`plant_id`, `order_id`, `id`),
  CONSTRAINT `assembly_receipt_ibfk_2` FOREIGN KEY (`plant_id`, `order_id`, `receipt_id`) REFERENCES `finished_kit_receipt` (`plant_id`, `order_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `finished_stock` (
  `plant_id` varchar(255) NOT NULL,
  `product_id` uuid NOT NULL,
  `opening` bigint(20) NOT NULL DEFAULT 0,
  `produced` bigint(20) NOT NULL DEFAULT 0,
  `sold` bigint(20) NOT NULL DEFAULT 0,
  `opening_request` uuid DEFAULT NULL,
  `opening_actor` longtext DEFAULT NULL,
  `opening_issuer` longtext DEFAULT NULL,
  `opened_at` datetime(6) DEFAULT NULL,
  `disputed` bigint(20) NOT NULL DEFAULT 0 CHECK (`disputed` >= 0),
  `sale_reserved` bigint(20) NOT NULL DEFAULT 0 CHECK (`sale_reserved` >= 0),
  `sale_returned` bigint(20) NOT NULL DEFAULT 0 CHECK (`sale_returned` >= 0),
  `bundle_separated` bigint(20) NOT NULL DEFAULT 0,
  `bundle_used` bigint(20) NOT NULL DEFAULT 0,
  PRIMARY KEY (`plant_id`,`product_id`),
  UNIQUE KEY `plant_id` (`plant_id`,`opening_request`),
  KEY `product_id` (`product_id`),
  CONSTRAINT `finished_stock_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `finished_stock_ibfk_2` FOREIGN KEY (`product_id`) REFERENCES `item` (`id`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`opening` >= 0 and `produced` >= 0 and `sold` >= 0 and `sold` <= `opening` + `produced`),
  CONSTRAINT `ck_finished_stock_bundle` CHECK (`bundle_separated` >= 0 and `bundle_used` >= 0 and `sold` + `bundle_used` <= `opening` + `produced`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `piece_account` (
  `plant_id` varchar(255) NOT NULL,
  `part_id` uuid NOT NULL,
  PRIMARY KEY (`plant_id`,`part_id`),
  KEY `part_id` (`part_id`),
  CONSTRAINT `piece_account_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `piece_account_ibfk_2` FOREIGN KEY (`part_id`) REFERENCES `item` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `assembly_component` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `separation_id` uuid NOT NULL,
  `part_id` uuid NOT NULL,
  `per_kit` int(11) NOT NULL CHECK (`per_kit` > 0),
  `held` int(11) NOT NULL DEFAULT 0,
  PRIMARY KEY (`plant_id`,`order_id`,`separation_id`,`part_id`),
  KEY `plant_id` (`plant_id`,`part_id`),
  CONSTRAINT `assembly_component_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`, `separation_id`) REFERENCES `assembly_separation` (`plant_id`, `order_id`, `id`),
  CONSTRAINT `assembly_component_ibfk_2` FOREIGN KEY (`plant_id`, `part_id`) REFERENCES `piece_account` (`plant_id`, `part_id`),
  CONSTRAINT `ck_assembly_component_held` CHECK (`held` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `stock_account` (
  `plant_id` varchar(255) NOT NULL,
  `material_id` uuid NOT NULL,
  `material_code` varchar(40) NOT NULL,
  `material_name` varchar(160) NOT NULL,
  `unit_id` uuid NOT NULL,
  `unit_code` varchar(40) NOT NULL,
  `group_id` varchar(255) NOT NULL DEFAULT '',
  `opening_cost` decimal(15,2) DEFAULT NULL CHECK (`opening_cost` >= 0),
  PRIMARY KEY (`plant_id`,`material_id`),
  KEY `stock_account_plant_group` (`group_id`,`plant_id`),
  KEY `stock_account_material_group` (`group_id`,`material_id`),
  CONSTRAINT `stock_account_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `stock_account_material_group` FOREIGN KEY (`group_id`, `material_id`) REFERENCES `item` (`group_id`, `id`),
  CONSTRAINT `stock_account_plant_group` FOREIGN KEY (`group_id`, `plant_id`) REFERENCES `plant` (`group_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `stock_reservation` (
  `plant_id` varchar(255) NOT NULL,
  `material_id` uuid NOT NULL,
  `order_id` uuid NOT NULL,
  `quantity` decimal(18,6) NOT NULL CHECK (`quantity` > 0),
  `consumed` decimal(18,6) NOT NULL DEFAULT 0.000000,
  `relinquished` decimal(18,6) NOT NULL DEFAULT 0.000000,
  `spared` decimal(18,6) NOT NULL DEFAULT 0.000000,
  PRIMARY KEY (`plant_id`,`material_id`,`order_id`),
  CONSTRAINT `stock_reservation_ibfk_1` FOREIGN KEY (`plant_id`, `material_id`) REFERENCES `stock_account` (`plant_id`, `material_id`),
  CONSTRAINT `stock_reservation_consumed` CHECK (`consumed` >= 0 and `consumed` <= `quantity`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`relinquished` >= 0 and `relinquished` + `consumed` <= `quantity`),
  CONSTRAINT `ck_stock_reservation_spared` CHECK (`spared` >= 0 and `spared` <= `relinquished`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `stock_movement` (
  `sequence_id` bigint(20) NOT NULL AUTO_INCREMENT,
  `plant_id` varchar(255) NOT NULL,
  `material_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `kind` varchar(16) NOT NULL,
  `quantity` decimal(18,6) NOT NULL,
  `source_id` uuid DEFAULT NULL,
  `actor_issuer` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `occurred_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `order_id` uuid DEFAULT NULL,
  `report_id` uuid DEFAULT NULL,
  `from_reserve` decimal(18,6) DEFAULT NULL,
  `from_free` decimal(18,6) DEFAULT NULL,
  PRIMARY KEY (`sequence_id`),
  UNIQUE KEY `plant_id` (`plant_id`,`request_id`),
  UNIQUE KEY `plant_id_2` (`plant_id`,`material_id`,`request_id`),
  UNIQUE KEY `plant_id_3` (`plant_id`,`material_id`,`source_id`),
  UNIQUE KEY `ix_stock_movement_report_material_kind` (`plant_id`,`order_id`,`report_id`,`material_id`,`kind`),
  KEY `stock_consumption_reservation` (`plant_id`,`material_id`,`order_id`),
  KEY `stock_movement_page` (`plant_id`,`material_id`,`sequence_id`),
  CONSTRAINT `stock_movement_ibfk_1` FOREIGN KEY (`plant_id`, `material_id`) REFERENCES `stock_account` (`plant_id`, `material_id`),
  CONSTRAINT `stock_movement_ibfk_2` FOREIGN KEY (`plant_id`, `material_id`, `source_id`) REFERENCES `stock_movement` (`plant_id`, `material_id`, `request_id`),
  CONSTRAINT `stock_movement_kind` CHECK (`kind` in ('opening','receipt','internal') and `quantity` > 0 and `source_id` is null and `order_id` is null and `report_id` is null or `kind` = 'reversal' and `quantity` < 0 and `source_id` is not null and `order_id` is null and `report_id` is null or `kind` = 'consumption' and `quantity` < 0 and `source_id` is null and `order_id` is not null and `report_id` is not null or `kind` = 'return' and `quantity` > 0 and `source_id` is not null and `order_id` is not null and `report_id` is not null)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `internal_receipt` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `material_id` uuid NOT NULL,
  `unit_id` uuid NOT NULL,
  `accepted` int(11) NOT NULL,
  `lost` int(11) NOT NULL,
  `movement_id` uuid DEFAULT NULL,
  `actor_name` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `received_at` datetime(6) NOT NULL,
  PRIMARY KEY (`plant_id`,`order_id`,`request_id`),
  UNIQUE KEY `plant_id` (`plant_id`,`movement_id`),
  KEY `plant_id_2` (`plant_id`,`material_id`,`movement_id`),
  CONSTRAINT `internal_receipt_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `internal_order_cost` (`plant_id`, `order_id`),
  CONSTRAINT `internal_receipt_ibfk_2` FOREIGN KEY (`plant_id`, `material_id`, `movement_id`) REFERENCES `stock_movement` (`plant_id`, `material_id`, `request_id`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`accepted` >= 0 and `lost` >= 0 and (`accepted` > 0 or `lost` > 0)),
  CONSTRAINT `CONSTRAINT_2` CHECK (`accepted` > 0 = (`movement_id` is not null))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `internal_consumption` (
  `plant_id` varchar(255) NOT NULL,
  `receipt_movement` uuid NOT NULL,
  `consumption_movement` uuid NOT NULL,
  `quantity` decimal(18,6) NOT NULL CHECK (`quantity` > 0),
  PRIMARY KEY (`plant_id`,`receipt_movement`,`consumption_movement`),
  KEY `plant_id` (`plant_id`,`consumption_movement`),
  CONSTRAINT `internal_consumption_ibfk_1` FOREIGN KEY (`plant_id`, `receipt_movement`) REFERENCES `internal_receipt` (`plant_id`, `movement_id`),
  CONSTRAINT `internal_consumption_ibfk_2` FOREIGN KEY (`plant_id`, `consumption_movement`) REFERENCES `stock_movement` (`plant_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `piece_movement` (
  `plant_id` varchar(255) NOT NULL,
  `part_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `kind` varchar(20) NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `physical_delta` int(11) NOT NULL,
  `reserved_delta` int(11) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `origin` uuid DEFAULT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `stage` varchar(80) DEFAULT NULL,
  `unit_cost` decimal(30,12) DEFAULT NULL,
  `average_cost` decimal(30,12) DEFAULT NULL,
  `order_id` uuid DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`id`),
  UNIQUE KEY `plant_id` (`plant_id`,`origin`),
  KEY `piece_movement_page` (`plant_id`,`created_at`,`id`),
  KEY `piece_movement_part_page` (`plant_id`,`part_id`,`created_at`,`id`),
  KEY `ix_piece_movement_stage` (`plant_id`,`part_id`,`stage`,`created_at`,`id`),
  CONSTRAINT `piece_movement_ibfk_1` FOREIGN KEY (`plant_id`, `part_id`) REFERENCES `piece_account` (`plant_id`, `part_id`),
  CONSTRAINT `piece_movement_ibfk_2` FOREIGN KEY (`plant_id`, `origin`) REFERENCES `piece_movement` (`plant_id`, `id`),
  CONSTRAINT `ck_piece_movement_costs` CHECK ((`unit_cost` is null or `unit_cost` >= 0) and (`average_cost` is null or `average_cost` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `bundle_component` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `separation_id` uuid NOT NULL,
  `product_id` uuid NOT NULL,
  `per_bundle` int(11) NOT NULL CHECK (`per_bundle` > 0),
  PRIMARY KEY (`plant_id`,`order_id`,`separation_id`,`product_id`),
  KEY `ix_bundle_component_product` (`plant_id`,`product_id`),
  CONSTRAINT `fk_bundle_component_separation` FOREIGN KEY (`plant_id`, `order_id`, `separation_id`) REFERENCES `assembly_separation` (`plant_id`, `order_id`, `id`),
  CONSTRAINT `fk_bundle_component_stock` FOREIGN KEY (`plant_id`, `product_id`) REFERENCES `finished_stock` (`plant_id`, `product_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Produção (production)

CREATE TABLE `production_order` (
  `number` bigint(20) NOT NULL AUTO_INCREMENT,
  `plant_id` varchar(255) NOT NULL,
  `id` uuid NOT NULL,
  `product_id` uuid NOT NULL,
  `version` int(11) NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `product_code` varchar(40) NOT NULL,
  `product_name` varchar(160) NOT NULL,
  `materials` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL CHECK (json_valid(`materials`)),
  `pieces` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL CHECK (json_valid(`pieces`)),
  `created_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `created_by` longtext NOT NULL,
  `created_issuer` longtext NOT NULL,
  `released_at` datetime(6) DEFAULT NULL,
  `released_by` longtext DEFAULT NULL,
  `released_issuer` longtext DEFAULT NULL,
  `closed_at` datetime(6) DEFAULT NULL,
  `closed_by` longtext DEFAULT NULL,
  `closed_issuer` longtext DEFAULT NULL,
  `closure_reason` varchar(500) DEFAULT NULL,
  `stock_output` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL CHECK (json_valid(`stock_output`)),
  `plant_number` bigint(20) NOT NULL,
  `group_id` varchar(255) NOT NULL DEFAULT '',
  `shortage` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL,
  `product_steps` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL CHECK (json_valid(`product_steps`)),
  `stock_parts` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL CHECK (json_valid(`stock_parts`)),
  `bundle_lines` longtext CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL CHECK (json_valid(`bundle_lines`)),
  PRIMARY KEY (`number`),
  UNIQUE KEY `plant_id` (`plant_id`,`id`),
  UNIQUE KEY `production_order_plant_number` (`plant_id`,`plant_number`),
  KEY `product_id` (`product_id`,`version`),
  KEY `production_order_page` (`plant_id`,`number`),
  KEY `production_order_plant_group` (`group_id`,`plant_id`),
  KEY `production_order_product_group` (`group_id`,`product_id`),
  CONSTRAINT `production_order_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `production_order_ibfk_2` FOREIGN KEY (`product_id`, `version`) REFERENCES `publication` (`product_id`, `version`),
  CONSTRAINT `production_order_plant_group` FOREIGN KEY (`group_id`, `plant_id`) REFERENCES `plant` (`group_id`, `id`),
  CONSTRAINT `production_order_product_group` FOREIGN KEY (`group_id`, `product_id`) REFERENCES `item` (`group_id`, `id`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`released_at` is null = (`released_by` is null) and `released_at` is null = (`released_issuer` is null)),
  CONSTRAINT `ck_production_order_shortage` CHECK (`shortage` is null or json_valid(`shortage`))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `finished_kit_receipt` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `actor_name` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `received_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `effective_quantity` int(11) NOT NULL CHECK (`effective_quantity` >= 0),
  `revision` int(11) NOT NULL DEFAULT 0,
  PRIMARY KEY (`plant_id`,`order_id`,`request_id`),
  CONSTRAINT `finished_kit_receipt_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `kit_correction` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `receipt_id` uuid NOT NULL,
  `revision` int(11) NOT NULL,
  `prior` int(11) NOT NULL,
  `counted` int(11) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `state` varchar(8) NOT NULL CHECK (`state` in ('pending','applied','replaced')),
  `resolution` varchar(500) DEFAULT NULL,
  `resolved_at` datetime(6) DEFAULT NULL,
  `resolved_by` longtext DEFAULT NULL,
  `resolved_issuer` longtext DEFAULT NULL,
  `open_revision` int(11) GENERATED ALWAYS AS (if(`state` = 'replaced',NULL,`revision`)) STORED,
  PRIMARY KEY (`plant_id`,`order_id`,`id`),
  UNIQUE KEY `ix_kit_correction_open_revision` (`plant_id`,`order_id`,`receipt_id`,`open_revision`),
  KEY `kit_correction_page` (`plant_id`,`created_at`,`id`),
  KEY `kit_correction_state_page` (`plant_id`,`state`,`created_at`,`id`),
  CONSTRAINT `kit_correction_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`, `receipt_id`) REFERENCES `finished_kit_receipt` (`plant_id`, `order_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `production_stage_report` (
  `sequence_id` bigint(20) NOT NULL AUTO_INCREMENT,
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `piece_index` int(11) NOT NULL CHECK (`piece_index` >= 0),
  `step_index` int(11) NOT NULL CHECK (`step_index` >= 0),
  `quantity` int(11) NOT NULL CHECK (`quantity` >= 0),
  `material_id` uuid DEFAULT NULL,
  `consumed` decimal(18,6) DEFAULT NULL,
  `actor_name` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `occurred_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `lost` int(11) NOT NULL DEFAULT 0 CHECK (`lost` >= 0),
  `excess` int(11) NOT NULL DEFAULT 0,
  `excess_lost` int(11) NOT NULL DEFAULT 0,
  `excess_to` varchar(10) DEFAULT NULL,
  `started_at` datetime(6) DEFAULT NULL,
  `worked_minutes` int(11) DEFAULT NULL,
  `worked_typed` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`sequence_id`),
  UNIQUE KEY `plant_id` (`plant_id`,`order_id`,`request_id`),
  KEY `report_history` (`plant_id`,`order_id`,`sequence_id`),
  CONSTRAINT `production_stage_report_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`),
  CONSTRAINT `ck_production_stage_report_consumed` CHECK (`material_id` is null and `consumed` is null or `material_id` is not null and `consumed` is not null and `consumed` <> 0),
  CONSTRAINT `ck_production_stage_report_excess` CHECK (`excess` >= 0 and `excess_lost` >= 0),
  CONSTRAINT `stage_report_amount` CHECK (`quantity` > 0 or `lost` > 0 or `excess` > 0 or `excess_lost` > 0),
  CONSTRAINT `ck_production_stage_report_worked` CHECK (`worked_minutes` is null or `worked_minutes` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `production_report_material` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `material_id` uuid NOT NULL,
  `planned` decimal(18,6) NOT NULL,
  `actual` decimal(18,6) NOT NULL,
  `unit_cost` decimal(30,12) DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`order_id`,`request_id`,`material_id`),
  CONSTRAINT `fk_production_report_material_report` FOREIGN KEY (`plant_id`, `order_id`, `request_id`) REFERENCES `production_stage_report` (`plant_id`, `order_id`, `request_id`),
  CONSTRAINT `ck_production_report_material_amounts` CHECK (`planned` >= 0 and `actual` >= 0 and (`unit_cost` is null or `unit_cost` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `production_report_reversal` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `report_id` uuid NOT NULL,
  `actor_name` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `occurred_at` datetime(6) NOT NULL,
  PRIMARY KEY (`plant_id`,`order_id`,`request_id`),
  UNIQUE KEY `ix_production_report_reversal_report` (`plant_id`,`order_id`,`report_id`),
  CONSTRAINT `fk_production_report_reversal_report` FOREIGN KEY (`plant_id`, `order_id`, `report_id`) REFERENCES `production_stage_report` (`plant_id`, `order_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `production_closure_material` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `material_id` uuid NOT NULL,
  `planned` decimal(18,6) NOT NULL,
  `actual` decimal(18,6) NOT NULL,
  `unit_cost` decimal(30,12) DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`order_id`,`material_id`),
  CONSTRAINT `fk_production_closure_material_order` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`),
  CONSTRAINT `ck_production_closure_material_amounts` CHECK (`planned` >= 0 and `actual` >= 0 and (`unit_cost` is null or `unit_cost` >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `production_stage_start` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `piece_index` int(11) NOT NULL CHECK (`piece_index` >= 0),
  `step_index` int(11) NOT NULL CHECK (`step_index` >= 0),
  `actor_name` longtext NOT NULL,
  `actor_issuer` varchar(255) NOT NULL,
  `actor_subject` varchar(255) NOT NULL,
  `started_at` datetime(6) NOT NULL,
  PRIMARY KEY (`plant_id`,`order_id`,`id`),
  UNIQUE KEY `ix_production_stage_start_person` (`plant_id`,`order_id`,`piece_index`,`step_index`,`actor_issuer`,`actor_subject`) USING HASH,
  CONSTRAINT `fk_production_stage_start_order` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `production_report_worked_fix` (
  `sequence_id` bigint(20) NOT NULL AUTO_INCREMENT,
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `report_id` uuid NOT NULL,
  `minutes` int(11) NOT NULL CHECK (`minutes` >= 0),
  `actor_name` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `occurred_at` datetime(6) NOT NULL,
  PRIMARY KEY (`sequence_id`),
  UNIQUE KEY `ix_production_report_worked_fix_request` (`plant_id`,`order_id`,`request_id`),
  KEY `ix_production_report_worked_fix_report` (`plant_id`,`order_id`,`report_id`,`sequence_id`),
  CONSTRAINT `fk_production_report_worked_fix_order` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`),
  CONSTRAINT `fk_production_report_worked_fix_report` FOREIGN KEY (`plant_id`, `order_id`, `report_id`) REFERENCES `production_stage_report` (`plant_id`, `order_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `finished_kit_loss` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `quantity` int(11) NOT NULL,
  `actor_name` longtext NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `lost_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  PRIMARY KEY (`plant_id`,`order_id`,`request_id`),
  CONSTRAINT `fk_finished_kit_loss_order` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`),
  CONSTRAINT `ck_finished_kit_loss_quantity` CHECK (`quantity` > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Produtividade (productivity)

CREATE TABLE `machine` (
  `plant_id` varchar(255) NOT NULL,
  `id` uuid NOT NULL,
  `name` varchar(160) NOT NULL,
  `sector_id` varchar(255) NOT NULL,
  `removed_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`id`),
  CONSTRAINT `fk_machine_plant` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `machine_plan` (
  `plant_id` varchar(255) NOT NULL,
  `id` uuid NOT NULL,
  `machine_id` uuid NOT NULL,
  `service` varchar(160) NOT NULL,
  `every_days` int(11) NOT NULL,
  `last_done` date NOT NULL,
  `removed_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`id`),
  KEY `fk_machine_plan_machine` (`plant_id`,`machine_id`),
  CONSTRAINT `fk_machine_plan_machine` FOREIGN KEY (`plant_id`, `machine_id`) REFERENCES `machine` (`plant_id`, `id`),
  CONSTRAINT `ck_machine_plan_every_days` CHECK (`every_days` between 1 and 3650)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `machine_maintenance` (
  `sequence_id` bigint(20) NOT NULL AUTO_INCREMENT,
  `plant_id` varchar(255) NOT NULL,
  `id` uuid NOT NULL,
  `machine_id` uuid NOT NULL,
  `plan_id` uuid DEFAULT NULL,
  `sector_id` varchar(255) NOT NULL,
  `event_date` date NOT NULL,
  `stopped_minutes` int(11) NOT NULL,
  `note` varchar(500) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `recorded_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  PRIMARY KEY (`plant_id`,`id`),
  UNIQUE KEY `ix_machine_maintenance_sequence` (`sequence_id`),
  KEY `ix_machine_maintenance_date` (`plant_id`,`event_date`,`sequence_id`),
  KEY `ix_machine_maintenance_plan` (`plant_id`,`plan_id`,`event_date`),
  KEY `fk_machine_maintenance_machine` (`plant_id`,`machine_id`),
  CONSTRAINT `fk_machine_maintenance_machine` FOREIGN KEY (`plant_id`, `machine_id`) REFERENCES `machine` (`plant_id`, `id`),
  CONSTRAINT `fk_machine_maintenance_plan` FOREIGN KEY (`plant_id`, `plan_id`) REFERENCES `machine_plan` (`plant_id`, `id`),
  CONSTRAINT `ck_machine_maintenance_stopped` CHECK (`stopped_minutes` between 0 and 1440)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `machine_maintenance_reversal` (
  `plant_id` varchar(255) NOT NULL,
  `maintenance_id` uuid NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `recorded_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  PRIMARY KEY (`plant_id`,`maintenance_id`),
  CONSTRAINT `fk_machine_maintenance_reversal_maintenance` FOREIGN KEY (`plant_id`, `maintenance_id`) REFERENCES `machine_maintenance` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Compras (purchasing)

CREATE TABLE `material_purchase` (
  `plant_id` varchar(255) NOT NULL,
  `id` uuid NOT NULL,
  `material_id` uuid NOT NULL,
  `unit_id` uuid NOT NULL,
  `movement_id` uuid NOT NULL,
  `reversal_id` uuid NOT NULL,
  `purchase_date` date NOT NULL,
  `supplier` varchar(160) NOT NULL,
  `quantity` decimal(18,6) NOT NULL CHECK (`quantity` > 0),
  `amount` decimal(18,2) NOT NULL CHECK (`amount` >= 0),
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  PRIMARY KEY (`plant_id`,`id`),
  UNIQUE KEY `plant_id` (`plant_id`,`movement_id`),
  KEY `plant_id_2` (`plant_id`,`material_id`,`movement_id`),
  KEY `material_purchase_page` (`plant_id`,`purchase_date`,`created_at`,`id`),
  CONSTRAINT `material_purchase_ibfk_1` FOREIGN KEY (`plant_id`, `material_id`, `movement_id`) REFERENCES `stock_movement` (`plant_id`, `material_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `material_price` (
  `plant_id` varchar(255) NOT NULL,
  `material_id` uuid NOT NULL,
  `unit_price` decimal(18,2) NOT NULL,
  `set_at` datetime(6) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  PRIMARY KEY (`plant_id`,`material_id`),
  KEY `ix_material_price_material` (`material_id`),
  CONSTRAINT `fk_material_price_material` FOREIGN KEY (`material_id`) REFERENCES `item` (`id`) ON DELETE CASCADE,
  CONSTRAINT `fk_material_price_plant` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`),
  CONSTRAINT `ck_material_price_unit_price` CHECK (`unit_price` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Terceirização (outsourcing)

CREATE TABLE `external_return` (
  `plant_id` varchar(255) NOT NULL,
  `shipment_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `received` date NOT NULL,
  `returned` int(11) NOT NULL CHECK (`returned` >= 0),
  `lost` int(11) NOT NULL CHECK (`lost` >= 0),
  `note` varchar(500) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `stock_movement_id` uuid DEFAULT NULL,
  `kit_order_id` uuid DEFAULT NULL,
  `kit_receipt_id` uuid DEFAULT NULL,
  PRIMARY KEY (`plant_id`,`shipment_id`,`id`),
  UNIQUE KEY `plant_id` (`plant_id`,`stock_movement_id`),
  UNIQUE KEY `plant_id_2` (`plant_id`,`kit_order_id`,`kit_receipt_id`),
  CONSTRAINT `external_return_ibfk_1` FOREIGN KEY (`plant_id`, `shipment_id`) REFERENCES `external_shipment` (`plant_id`, `id`),
  CONSTRAINT `external_return_ibfk_2` FOREIGN KEY (`plant_id`, `stock_movement_id`) REFERENCES `stock_movement` (`plant_id`, `request_id`),
  CONSTRAINT `external_return_ibfk_3` FOREIGN KEY (`plant_id`, `kit_order_id`, `kit_receipt_id`) REFERENCES `finished_kit_receipt` (`plant_id`, `order_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `external_shipment` (
  `plant_id` varchar(255) NOT NULL,
  `id` uuid NOT NULL,
  `order_id` uuid NOT NULL,
  `piece_index` int(11) NOT NULL,
  `partner` varchar(160) NOT NULL,
  `shipped` date NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `unit_price` decimal(15,2) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `material_id` uuid DEFAULT NULL,
  `material_unit` uuid DEFAULT NULL,
  `lot_number` bigint(20) NOT NULL AUTO_INCREMENT,
  `contract_unit` varchar(5) NOT NULL DEFAULT 'piece' CHECK (`contract_unit` in ('piece','kit')),
  `release_on_completion` tinyint(1) NOT NULL DEFAULT 1,
  `release_date` date DEFAULT NULL,
  `release_event` uuid DEFAULT NULL,
  `order_number` bigint(20) DEFAULT NULL,
  `lot_name` varchar(500) DEFAULT NULL,
  `plant_lot_number` bigint(20) NOT NULL,
  `step_index` int(11) DEFAULT NULL CHECK (`step_index` >= 0),
  PRIMARY KEY (`plant_id`,`id`),
  UNIQUE KEY `lot_number` (`lot_number`),
  UNIQUE KEY `external_shipment_plant_lot_number` (`plant_id`,`plant_lot_number`),
  KEY `plant_id` (`plant_id`,`order_id`),
  KEY `material_id` (`material_id`),
  KEY `material_unit` (`material_unit`),
  KEY `plant_id_2` (`plant_id`,`id`,`release_event`),
  KEY `external_shipment_plant_page` (`plant_id`,`shipped`,`plant_lot_number`),
  CONSTRAINT `external_shipment_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`),
  CONSTRAINT `external_shipment_ibfk_2` FOREIGN KEY (`material_id`) REFERENCES `item` (`id`),
  CONSTRAINT `external_shipment_ibfk_3` FOREIGN KEY (`material_unit`) REFERENCES `item` (`id`),
  CONSTRAINT `external_shipment_ibfk_4` FOREIGN KEY (`plant_id`, `id`, `release_event`) REFERENCES `external_return` (`plant_id`, `shipment_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `external_supplement` (
  `plant_id` varchar(255) NOT NULL,
  `shipment_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `supplied` date NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `note` varchar(500) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  PRIMARY KEY (`plant_id`,`shipment_id`,`id`),
  CONSTRAINT `external_supplement_ibfk_1` FOREIGN KEY (`plant_id`, `shipment_id`) REFERENCES `external_shipment` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `external_closure` (
  `plant_id` varchar(255) NOT NULL,
  `id` uuid NOT NULL,
  `shipment_id` uuid NOT NULL,
  `closed_on` date NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  PRIMARY KEY (`plant_id`,`id`),
  UNIQUE KEY `ix_external_closure_shipment` (`plant_id`,`shipment_id`),
  CONSTRAINT `fk_external_closure_shipment` FOREIGN KEY (`plant_id`, `shipment_id`) REFERENCES `external_shipment` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Vendas (sales)

CREATE TABLE `product_sale` (
  `plant_id` varchar(255) NOT NULL,
  `request_id` uuid NOT NULL,
  `product_id` uuid NOT NULL,
  `sale_date` date NOT NULL,
  `channel` varchar(120) NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `unit_price` decimal(15,2) NOT NULL CHECK (`unit_price` >= 0),
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `created_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `legacy` tinyint(1) NOT NULL DEFAULT 0,
  `shipped` int(11) NOT NULL DEFAULT 0,
  `adjusted` int(11) NOT NULL DEFAULT 0,
  `inspected` int(11) NOT NULL DEFAULT 0,
  `cancelled_on` date DEFAULT NULL,
  `cancelled_by` longtext DEFAULT NULL,
  `cancelled_issuer` longtext DEFAULT NULL,
  `channel_id` varchar(120) DEFAULT NULL,
  `reference_price` decimal(15,2) DEFAULT NULL CHECK (`reference_price` >= 0),
  PRIMARY KEY (`plant_id`,`request_id`),
  KEY `plant_id` (`plant_id`,`product_id`),
  KEY `product_sale_page` (`plant_id`,`sale_date`,`created_at`,`request_id`),
  CONSTRAINT `product_sale_ibfk_1` FOREIGN KEY (`plant_id`, `product_id`) REFERENCES `finished_stock` (`plant_id`, `product_id`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`shipped` between 0 and `quantity` and `adjusted` between 0 and `shipped` and `inspected` between 0 and `shipped`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `sale_dispatch` (
  `plant_id` varchar(255) NOT NULL,
  `sale_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `event_date` date NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `recorded_at` datetime(6) DEFAULT utc_timestamp(6),
  PRIMARY KEY (`plant_id`,`sale_id`,`id`),
  KEY `plant_id` (`plant_id`,`event_date`),
  CONSTRAINT `sale_dispatch_ibfk_1` FOREIGN KEY (`plant_id`, `sale_id`) REFERENCES `product_sale` (`plant_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `sale_return_event` (
  `plant_id` varchar(255) NOT NULL,
  `sale_id` uuid NOT NULL,
  `dispatch_id` uuid NOT NULL,
  `id` uuid NOT NULL,
  `kind` varchar(12) NOT NULL,
  `event_date` date NOT NULL,
  `quantity` int(11) NOT NULL CHECK (`quantity` > 0),
  `damaged` int(11) NOT NULL DEFAULT 0,
  `reason` varchar(500) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  PRIMARY KEY (`plant_id`,`sale_id`,`dispatch_id`,`kind`,`id`),
  KEY `plant_id` (`plant_id`,`event_date`),
  CONSTRAINT `sale_return_event_ibfk_1` FOREIGN KEY (`plant_id`, `sale_id`, `dispatch_id`) REFERENCES `sale_dispatch` (`plant_id`, `sale_id`, `id`),
  CONSTRAINT `CONSTRAINT_1` CHECK (`kind` in ('adjustment','inspection') and `damaged` between 0 and `quantity` and (`kind` = 'inspection' or `damaged` = 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `sale_inspection_reversal` (
  `plant_id` varchar(255) NOT NULL,
  `sale_id` uuid NOT NULL,
  `dispatch_id` uuid NOT NULL,
  `inspection_kind` varchar(12) NOT NULL DEFAULT 'inspection',
  `inspection_id` uuid NOT NULL,
  `request_id` uuid NOT NULL,
  `event_date` date NOT NULL,
  `reason` varchar(500) NOT NULL,
  `actor_subject` longtext NOT NULL,
  `actor_issuer` longtext NOT NULL,
  `recorded_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  PRIMARY KEY (`plant_id`,`sale_id`,`dispatch_id`,`inspection_id`),
  UNIQUE KEY `ix_sale_inspection_reversal_request` (`plant_id`,`request_id`),
  KEY `fk_sale_inspection_reversal_inspection` (`plant_id`,`sale_id`,`dispatch_id`,`inspection_kind`,`inspection_id`),
  CONSTRAINT `fk_sale_inspection_reversal_inspection` FOREIGN KEY (`plant_id`, `sale_id`, `dispatch_id`, `inspection_kind`, `inspection_id`) REFERENCES `sale_return_event` (`plant_id`, `sale_id`, `dispatch_id`, `kind`, `id`),
  CONSTRAINT `ck_sale_inspection_reversal_kind` CHECK (`inspection_kind` = 'inspection')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

-- Custos (costs)

CREATE TABLE `cost_stage_rate` (
  `plant_id` varchar(255) NOT NULL,
  `stage` varchar(80) NOT NULL,
  `rate` decimal(15,2) NOT NULL CHECK (`rate` >= 0),
  PRIMARY KEY (`plant_id`,`stage`),
  CONSTRAINT `cost_stage_rate_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `internal_order_cost` (
  `plant_id` varchar(255) NOT NULL,
  `order_id` uuid NOT NULL,
  `estimated_unit_cost` decimal(18,6) NOT NULL CHECK (`estimated_unit_cost` >= 0),
  `estimate_source` varchar(500) NOT NULL,
  `estimated_by` longtext NOT NULL,
  `estimated_issuer` longtext NOT NULL,
  `estimated_at` datetime(6) NOT NULL DEFAULT utc_timestamp(6),
  `final_total` decimal(18,2) DEFAULT NULL CHECK (`final_total` >= 0),
  PRIMARY KEY (`plant_id`,`order_id`),
  CONSTRAINT `internal_order_cost_ibfk_1` FOREIGN KEY (`plant_id`, `order_id`) REFERENCES `production_order` (`plant_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `product_base_price` (
  `group_id` varchar(255) NOT NULL,
  `plant_id` varchar(255) NOT NULL,
  `product_id` uuid NOT NULL,
  `price_cents` bigint(20) NOT NULL CHECK (`price_cents` between 1 and 999999999999999),
  PRIMARY KEY (`plant_id`,`product_id`),
  KEY `group_id` (`group_id`,`plant_id`),
  KEY `group_id_2` (`group_id`,`product_id`),
  CONSTRAINT `product_base_price_ibfk_1` FOREIGN KEY (`group_id`, `plant_id`) REFERENCES `plant` (`group_id`, `id`),
  CONSTRAINT `product_base_price_ibfk_2` FOREIGN KEY (`group_id`, `product_id`) REFERENCES `item` (`group_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `sales_channel` (
  `plant_id` varchar(255) NOT NULL,
  `channel_id` varchar(36) NOT NULL,
  `name` varchar(70) NOT NULL,
  `name_key` varchar(255) NOT NULL,
  `active` tinyint(1) NOT NULL CHECK (`active` in (0,1)),
  `commission_bp` int(11) DEFAULT NULL CHECK (`commission_bp` between 0 and 10000),
  `fixed_cents` bigint(20) DEFAULT NULL CHECK (`fixed_cents` between 0 and 999999999999999),
  `payment_bp` int(11) DEFAULT NULL CHECK (`payment_bp` between 0 and 10000),
  `tax_bp` int(11) DEFAULT NULL CHECK (`tax_bp` between 0 and 10000),
  PRIMARY KEY (`plant_id`,`channel_id`),
  UNIQUE KEY `plant_id` (`plant_id`,`name_key`),
  CONSTRAINT `sales_channel_ibfk_1` FOREIGN KEY (`plant_id`) REFERENCES `plant` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

CREATE TABLE `product_channel_price` (
  `group_id` varchar(255) NOT NULL,
  `plant_id` varchar(255) NOT NULL,
  `product_id` uuid NOT NULL,
  `channel_id` varchar(36) NOT NULL,
  `reference_cents` bigint(20) DEFAULT NULL CHECK (`reference_cents` between 1 and 999999999999999),
  `fixed_override_cents` bigint(20) DEFAULT NULL CHECK (`fixed_override_cents` between 0 and 999999999999999),
  PRIMARY KEY (`plant_id`,`product_id`,`channel_id`),
  KEY `group_id` (`group_id`,`plant_id`),
  KEY `group_id_2` (`group_id`,`product_id`),
  KEY `plant_id` (`plant_id`,`channel_id`),
  CONSTRAINT `product_channel_price_ibfk_1` FOREIGN KEY (`group_id`, `plant_id`) REFERENCES `plant` (`group_id`, `id`),
  CONSTRAINT `product_channel_price_ibfk_2` FOREIGN KEY (`group_id`, `product_id`) REFERENCES `item` (`group_id`, `id`),
  CONSTRAINT `product_channel_price_ibfk_3` FOREIGN KEY (`plant_id`, `channel_id`) REFERENCES `sales_channel` (`plant_id`, `channel_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_nopad_bin;

set foreign_key_checks = 1;
