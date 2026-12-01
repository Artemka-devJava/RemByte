-- =====================================================================
--  V1 — исходная схема FixByte CRM (версия 2.0.0, до перехода на Flyway).
--
--  Выполняется ТОЛЬКО на пустой базе. Существующие базы (созданные раньше
--  через Hibernate ddl-auto=update или ручные SQL из deploy/sql) Flyway
--  помечает этой версией без выполнения (baseline-on-migrate), и дальше к
--  ним применяются только V2, V3, …
--
--  Снято с MariaDB 11.4 (mariadb-dump --no-data) после запуска 2.0.0.
-- =====================================================================

SET FOREIGN_KEY_CHECKS = 0;
CREATE TABLE `app_users` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) DEFAULT NULL,
  `display_name` varchar(255) DEFAULT NULL,
  `enabled` bit(1) NOT NULL,
  `password` varchar(255) NOT NULL,
  `role` varchar(255) NOT NULL,
  `username` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKspsnwr241e9k9c8p5xl4k45ih` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `backup_schedule` (
  `id` bigint(20) NOT NULL,
  `backup_dir` varchar(500) DEFAULT NULL,
  `frequency` enum('DAILY','MONTHLY','OFF','QUARTERLY','YEARLY') NOT NULL,
  `last_run_at` datetime(6) DEFAULT NULL,
  `last_status` varchar(500) DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `chat_conversations` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `assigned_operator_username` varchar(120) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `last_message_at` datetime(6) DEFAULT NULL,
  `public_token` varchar(64) NOT NULL,
  `site_key` varchar(120) NOT NULL,
  `status` enum('CLOSED','OPEN') NOT NULL,
  `unread_for_operator` int(11) NOT NULL,
  `unread_for_visitor` int(11) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `visitor_email` varchar(160) DEFAULT NULL,
  `visitor_name` varchar(160) DEFAULT NULL,
  `visitor_origin` varchar(255) DEFAULT NULL,
  `visitor_page_url` varchar(1000) DEFAULT NULL,
  `visitor_phone` varchar(64) DEFAULT NULL,
  `visitor_user_agent` text DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKepaqr812vj7shs0w6vro7gv5u` (`public_token`),
  KEY `idx_chat_conversations_status_last_message` (`status`,`last_message_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `chat_messages` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `message` longtext NOT NULL,
  `sender_name` varchar(160) DEFAULT NULL,
  `sender_type` enum('OPERATOR','SYSTEM','VISITOR') NOT NULL,
  `conversation_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_chat_messages_conversation` (`conversation_id`),
  CONSTRAINT `FKqgkanrr90j46564w4ww63jcna` FOREIGN KEY (`conversation_id`) REFERENCES `chat_conversations` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `chat_widget_sites` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `accent_color` varchar(16) NOT NULL,
  `allowed_origins_text` text DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `display_name` varchar(160) NOT NULL,
  `enabled` bit(1) NOT NULL,
  `site_key` varchar(120) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `welcome_message` longtext NOT NULL,
  `widget_title` varchar(160) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKe1o7wnj2268w5mtf9f3iy3l81` (`site_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `client_devices` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `kind` varchar(40) DEFAULT NULL,
  `model` varchar(160) NOT NULL,
  `notes` text DEFAULT NULL,
  `serial_number` varchar(120) DEFAULT NULL,
  `client_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_client_devices_client` (`client_id`),
  CONSTRAINT `FK34tkmltbw8ujcyemvl1n0c1ep` FOREIGN KEY (`client_id`) REFERENCES `clients` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `client_notes` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `author` varchar(120) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `kind` varchar(16) NOT NULL,
  `text` text NOT NULL,
  `client_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_client_notes_client` (`client_id`),
  CONSTRAINT `FKqme6s87s9k2d4wy0wt4b3f0o8` FOREIGN KEY (`client_id`) REFERENCES `clients` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `client_photos` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `caption` varchar(255) DEFAULT NULL,
  `content` longblob NOT NULL,
  `content_type` varchar(150) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `original_name` varchar(255) NOT NULL,
  `client_id` bigint(20) NOT NULL,
  `device_id` bigint(20) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_client_photos_client` (`client_id`),
  KEY `FK5it37ttjjneiw8k8jn89b7hd0` (`device_id`),
  CONSTRAINT `FK5it37ttjjneiw8k8jn89b7hd0` FOREIGN KEY (`device_id`) REFERENCES `client_devices` (`id`),
  CONSTRAINT `FKh3nwvb12i3ss4sgufhrn69lll` FOREIGN KEY (`client_id`) REFERENCES `clients` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `clients` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `address` varchar(255) DEFAULT NULL,
  `archived_at` datetime(6) DEFAULT NULL,
  `company_details` text DEFAULT NULL,
  `consent_marketing_at` datetime(6) DEFAULT NULL,
  `consent_pdn_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `email` varchar(255) DEFAULT NULL,
  `is_active` bit(1) DEFAULT NULL,
  `name` varchar(255) NOT NULL,
  `notes` text DEFAULT NULL,
  `phone` varchar(255) NOT NULL,
  `preferred_channel` varchar(20) DEFAULT NULL,
  `source` varchar(60) DEFAULT NULL,
  `tags` varchar(255) DEFAULT NULL,
  `type` varchar(20) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKe3it7h0veoeergtkfqxhos5qj` (`phone`),
  KEY `idx_clients_archived_at` (`archived_at`),
  KEY `idx_clients_is_active` (`is_active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `company_settings` (
  `id` bigint(20) NOT NULL,
  `address` varchar(300) DEFAULT NULL,
  `email` varchar(160) DEFAULT NULL,
  `employee` varchar(160) DEFAULT NULL,
  `name` varchar(200) DEFAULT NULL,
  `phone` varchar(120) DEFAULT NULL,
  `subtitle` varchar(300) DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `kanban_boards` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `name` varchar(120) NOT NULL,
  `owner_username` varchar(120) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_kanban_board_owner` (`owner_username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `kanban_card_attachments` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `attachment_type` enum('IMAGE','TEXT') NOT NULL,
  `content` longblob NOT NULL,
  `content_type` varchar(150) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `original_name` varchar(255) NOT NULL,
  `stored_name` varchar(180) NOT NULL,
  `card_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kanban_attachment_name` (`card_id`,`stored_name`),
  KEY `idx_kanban_attachment_card` (`card_id`),
  CONSTRAINT `FKslp8fxwfh3imy9g34j8ar825` FOREIGN KEY (`card_id`) REFERENCES `kanban_cards` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `kanban_cards` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `description` text DEFAULT NULL,
  `position` int(11) NOT NULL,
  `title` varchar(200) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `column_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_kanban_cards_column` (`column_id`),
  KEY `idx_kanban_cards_column_pos` (`column_id`,`position`),
  CONSTRAINT `FKe3q6lgwlrxux3gvvwhcmcye8m` FOREIGN KEY (`column_id`) REFERENCES `kanban_columns` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `kanban_columns` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `name` varchar(120) NOT NULL,
  `position` int(11) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `board_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_kanban_columns_board` (`board_id`),
  KEY `idx_kanban_columns_board_pos` (`board_id`,`position`),
  CONSTRAINT `FKpfou8by2fa18oitib8ex4vij0` FOREIGN KEY (`board_id`) REFERENCES `kanban_boards` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `note_folders` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `description` text DEFAULT NULL,
  `name` varchar(120) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKjc6taalrhux8179exj7cybx2f` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `note_items` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `content` longtext NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `title` varchar(180) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `folder_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_note_items_folder` (`folder_id`),
  CONSTRAINT `FKdkcq00lbv3nshonm8phlsaa4f` FOREIGN KEY (`folder_id`) REFERENCES `note_folders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `order_attachments` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `attachment_type` varchar(12) NOT NULL,
  `content` longblob NOT NULL,
  `content_type` varchar(150) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `original_name` varchar(255) NOT NULL,
  `stored_name` varchar(180) NOT NULL,
  `order_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_attachment_name` (`order_id`,`stored_name`),
  KEY `idx_order_attachments_order` (`order_id`),
  CONSTRAINT `FK70bk1wue2snwcj5rlhj0omukk` FOREIGN KEY (`order_id`) REFERENCES `orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `order_lines` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `name` varchar(255) NOT NULL,
  `quantity` int(11) NOT NULL,
  `sort_order` int(11) NOT NULL,
  `unit_price` double NOT NULL,
  `order_id` bigint(20) NOT NULL,
  `service_id` bigint(20) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `FK1smc0s578t2oih21yn9hw6usr` (`order_id`),
  KEY `FK9qv6jdcuwuy05echdrpbyg1f1` (`service_id`),
  CONSTRAINT `FK1smc0s578t2oih21yn9hw6usr` FOREIGN KEY (`order_id`) REFERENCES `orders` (`id`),
  CONSTRAINT `FK9qv6jdcuwuy05echdrpbyg1f1` FOREIGN KEY (`service_id`) REFERENCES `services` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `orders` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `completed_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `device_description` text DEFAULT NULL,
  `file_urls` text DEFAULT NULL,
  `material_cost` double NOT NULL DEFAULT 0,
  `notes` text DEFAULT NULL,
  `order_number` varchar(255) NOT NULL,
  `paid_amount` double NOT NULL,
  `photo_urls` text DEFAULT NULL,
  `status` varchar(255) NOT NULL,
  `total_price` double NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `video_urls` text DEFAULT NULL,
  `client_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKnthkiu7pgmnqnu86i2jyoe2v7` (`order_number`),
  KEY `idx_orders_status` (`status`),
  KEY `idx_orders_created_at` (`created_at`),
  KEY `idx_orders_client` (`client_id`),
  CONSTRAINT `FKm2dep9derpoaehshbkkatam3v` FOREIGN KEY (`client_id`) REFERENCES `clients` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `part_item_photos` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `content` longblob NOT NULL,
  `content_type` varchar(150) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `original_name` varchar(255) NOT NULL,
  `item_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_part_item_photos_item` (`item_id`),
  CONSTRAINT `FKb4gjqv11vh4x2dpkpkam2ow0e` FOREIGN KEY (`item_id`) REFERENCES `part_items` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `part_items` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `category` varchar(255) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `notes` text DEFAULT NULL,
  `purchase_date` datetime(6) NOT NULL,
  `purchase_price` double NOT NULL,
  `sale_date` datetime(6) DEFAULT NULL,
  `sale_price` double DEFAULT NULL,
  `source` varchar(255) DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `title` varchar(255) NOT NULL,
  `lot_id` bigint(20) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `FKqlb9tjf41mri9weld63f87xik` (`lot_id`),
  CONSTRAINT `FKqlb9tjf41mri9weld63f87xik` FOREIGN KEY (`lot_id`) REFERENCES `part_lots` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `part_lots` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `notes` text DEFAULT NULL,
  `sale_date` datetime(6) DEFAULT NULL,
  `sale_price` double DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `title` varchar(255) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `parts_budget` (
  `id` bigint(20) NOT NULL,
  `starting_amount` double NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `payments` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `amount` double NOT NULL,
  `method` enum('CARD','CASH','INSTALLMENT','TRANSFER') NOT NULL,
  `notes` text DEFAULT NULL,
  `payment_date` datetime(6) DEFAULT NULL,
  `order_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_payments_order` (`order_id`),
  CONSTRAINT `FK81gagumt0r8y3rmudcgpbk42l` FOREIGN KEY (`order_id`) REFERENCES `orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `plugin_settings` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `enabled` bit(1) NOT NULL,
  `plugin_key` varchar(120) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKlei68upha5hqaatjlb2h3sipb` (`plugin_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `reminders` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `client_id` bigint(20) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `done` bit(1) NOT NULL,
  `done_at` datetime(6) DEFAULT NULL,
  `due_at` datetime(6) DEFAULT NULL,
  `order_id` bigint(20) DEFAULT NULL,
  `text` varchar(500) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_reminders_open` (`done`,`due_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `service_categories` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `icon` varchar(255) DEFAULT NULL,
  `name` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK3ik7fw1s6ksl14tdpyw9ml0t1` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE `services` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `base_price` double NOT NULL,
  `category` varchar(255) NOT NULL,
  `description` text DEFAULT NULL,
  `is_active` bit(1) DEFAULT NULL,
  `name` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKh4rqgjwnqidx6mvj4i22dxwxe` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET FOREIGN_KEY_CHECKS = 1;
