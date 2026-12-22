CREATE TABLE IF NOT EXISTS `app_users` (
    `user_id` VARCHAR(64) NOT NULL,
    `nickname` VARCHAR(32) NOT NULL DEFAULT '',
    `app_version` VARCHAR(32) NOT NULL DEFAULT '',
    `device_model` VARCHAR(64) NOT NULL DEFAULT '',
    `campus` VARCHAR(16) NOT NULL DEFAULT 'longshan',
    `platform` VARCHAR(12) NOT NULL DEFAULT 'unknown',
    `ux_opt_in` TINYINT(1) NOT NULL DEFAULT 0,
    `ux_settings` VARCHAR(160) NOT NULL DEFAULT '',
    `admin_note` VARCHAR(120) NOT NULL DEFAULT '',
    `is_pinned` TINYINT(1) NOT NULL DEFAULT 0,
    `is_banned` TINYINT(1) NOT NULL DEFAULT 0,
    `ban_reason` VARCHAR(120) NOT NULL DEFAULT '',
    `first_seen_at` DATETIME NOT NULL,
    `last_seen_at` DATETIME NOT NULL,
    PRIMARY KEY (`user_id`),
    KEY `idx_last_seen` (`last_seen_at`),
    KEY `idx_platform_seen` (`platform`, `last_seen_at`),
    KEY `idx_banned` (`is_banned`),
    KEY `idx_campus` (`campus`),
    KEY `idx_pin_seen` (`is_pinned`, `last_seen_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `daily_active` (
    `active_date` DATE NOT NULL,
    `user_id` VARCHAR(64) NOT NULL,
    `app_version` VARCHAR(32) NOT NULL DEFAULT '',
    `campus` VARCHAR(16) NOT NULL DEFAULT 'longshan',
    `platform` VARCHAR(12) NOT NULL DEFAULT 'unknown',
    `created_at` DATETIME NOT NULL,
    PRIMARY KEY (`active_date`, `user_id`),
    KEY `idx_user_date` (`user_id`, `active_date`),
    KEY `idx_platform_date` (`platform`, `active_date`),
    KEY `idx_date_campus` (`active_date`, `campus`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `direct_messages` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `target_user_id` VARCHAR(64) NULL DEFAULT NULL,
    `target_platform` VARCHAR(12) NOT NULL DEFAULT 'all',
    `feedback_id` BIGINT UNSIGNED NULL DEFAULT NULL,
    `title` VARCHAR(80) NOT NULL DEFAULT '',
    `content` TEXT NOT NULL,
    `is_read` TINYINT(1) NOT NULL DEFAULT 0,
    `read_at` DATETIME NULL DEFAULT NULL,
    `created_at` DATETIME NOT NULL,
    PRIMARY KEY (`id`),
    KEY idx_message_age (created_at),
    KEY `idx_target_id` (`target_user_id`, `id`),
    KEY `idx_feedback_id` (`feedback_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `message_reads` (
    `message_id` BIGINT UNSIGNED NOT NULL,
    `user_id` VARCHAR(64) NOT NULL,
    `read_at` DATETIME NOT NULL,
    PRIMARY KEY (`message_id`, `user_id`),
    KEY `idx_user_msg` (`user_id`, `message_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `feedbacks` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` VARCHAR(64) NOT NULL,
    `campus` VARCHAR(16) NOT NULL DEFAULT 'longshan',
    `category` VARCHAR(24) NOT NULL DEFAULT 'suggestion',
    `content` TEXT NOT NULL,
    `contact` VARCHAR(80) NOT NULL DEFAULT '',
    `app_version` VARCHAR(32) NOT NULL DEFAULT '',
    `device_info` VARCHAR(100) NOT NULL DEFAULT '',
    `status` VARCHAR(16) NOT NULL DEFAULT 'open',
    `admin_reply` TEXT NULL,
    closed_at DATETIME NULL DEFAULT NULL,
    `replied_at` DATETIME NULL DEFAULT NULL,
    `created_at` DATETIME NOT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`, `id`),
    KEY idx_feedback_age (status, closed_at),
    KEY `idx_status_id` (`status`, `id`),
    KEY `idx_campus_id` (`campus`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `guestbook_posts` (
    `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `user_id` VARCHAR(64) NOT NULL,
    `nickname` VARCHAR(32) NOT NULL DEFAULT '匿名同学',
    `content` TEXT NOT NULL,
    `is_pinned` TINYINT(1) NOT NULL DEFAULT 0,
    `is_admin` TINYINT(1) NOT NULL DEFAULT 0,
    `is_deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `client_ip` VARCHAR(45) NOT NULL DEFAULT '',
    `created_at` DATETIME NOT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_visible_order` (`is_deleted`, `is_pinned`, `id`),
    KEY `idx_user_created` (`user_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `rate_limits` (
    `bucket_key` VARCHAR(120) NOT NULL,
    `last_hit_at` INT UNSIGNED NOT NULL,
    `hit_count` INT UNSIGNED NOT NULL DEFAULT 1,
    `window_start` INT UNSIGNED NOT NULL,
    PRIMARY KEY (`bucket_key`),
    KEY `idx_last_hit` (`last_hit_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `blocked_words` (
    `id` INT UNSIGNED NOT NULL AUTO_INCREMENT,
    `word` VARCHAR(64) NOT NULL,
    `created_at` DATETIME NOT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_word` (`word`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS retention_state (
    id TINYINT UNSIGNED NOT NULL PRIMARY KEY,
    last_success DATE NULL,
    retry_after DATETIME NULL
) ENGINE=InnoDB;
INSERT IGNORE INTO retention_state (id) VALUES (1);
