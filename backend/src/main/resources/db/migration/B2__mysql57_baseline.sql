-- MySQL 5.7 baseline for fresh databases; historical V1/B1 remain unchanged.
-- Explicit defaults avoid the legacy first-TIMESTAMP behavior in MySQL 5.7.
CREATE TABLE store (
 id BIGINT PRIMARY KEY,
 name VARCHAR(120) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE app_user (
 id BIGINT PRIMARY KEY,
 username VARCHAR(80) NOT NULL UNIQUE,
 password_hash VARCHAR(100) NOT NULL,
 enabled BOOLEAN NOT NULL DEFAULT TRUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE user_store_role (
 user_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 role_name VARCHAR(20) NOT NULL,
 PRIMARY KEY (user_id, store_id, role_name),
 FOREIGN KEY (user_id) REFERENCES app_user(id),
 FOREIGN KEY (store_id) REFERENCES store(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE sales_order (
 id BIGINT PRIMARY KEY,
 store_id BIGINT NOT NULL,
 buyer_id BIGINT NOT NULL,
 order_no VARCHAR(50) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE (store_id, order_no),
 INDEX idx_buyer (buyer_id, created_at, id),
 FOREIGN KEY (store_id) REFERENCES store(id),
 FOREIGN KEY (buyer_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE sales_order_item (
 id BIGINT PRIMARY KEY,
 order_id BIGINT NOT NULL,
 product_name VARCHAR(160) NOT NULL,
 paid_minor BIGINT UNSIGNED NOT NULL,
 currency CHAR(3) NOT NULL,
 signed_at TIMESTAMP(6) NULL DEFAULT NULL,
 FOREIGN KEY (order_id) REFERENCES sales_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE after_sale_case (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 order_item_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 buyer_id BIGINT NOT NULL,
 reason_code VARCHAR(50) NOT NULL,
 remark VARCHAR(1000),
 status VARCHAR(30) NOT NULL,
 amount_minor BIGINT UNSIGNED NOT NULL,
 currency CHAR(3) NOT NULL,
 rule_version VARCHAR(40) NOT NULL,
 version BIGINT NOT NULL DEFAULT 0,
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 INDEX idx_item_status (order_item_id, status),
 INDEX idx_staff_queue (store_id, status, created_at, id),
 FOREIGN KEY (order_item_id) REFERENCES sales_order_item(id),
 FOREIGN KEY (store_id) REFERENCES store(id),
 FOREIGN KEY (buyer_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE refund (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 case_id BIGINT NOT NULL UNIQUE,
 refund_no CHAR(36) NOT NULL UNIQUE,
 status VARCHAR(30) NOT NULL,
 gateway_reference VARCHAR(100),
 last_error VARCHAR(80),
 FOREIGN KEY (case_id) REFERENCES after_sale_case(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE idempotency_record (
 actor_id BIGINT NOT NULL,
 operation_name VARCHAR(30) NOT NULL,
 request_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_hash CHAR(64) NOT NULL,
 case_id BIGINT NULL,
 PRIMARY KEY (actor_id, operation_name, request_key),
 FOREIGN KEY (actor_id) REFERENCES app_user(id),
 FOREIGN KEY (case_id) REFERENCES after_sale_case(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE outbox_event (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 aggregate_id BIGINT NOT NULL,
 event_type VARCHAR(40) NOT NULL,
 aggregate_version BIGINT NOT NULL,
 status VARCHAR(20) NOT NULL,
 lease_token CHAR(36),
 lease_until TIMESTAMP(6) NULL DEFAULT NULL,
 attempts INT NOT NULL DEFAULT 0,
 next_attempt_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE (aggregate_id, event_type, aggregate_version),
 INDEX idx_outbox_poll (event_type, status, next_attempt_at, id),
 INDEX idx_outbox_expired (event_type, status, lease_until, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE audit_log (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 aggregate_id BIGINT NOT NULL,
 actor_id BIGINT NULL,
 state_before VARCHAR(30),
 state_after VARCHAR(30) NOT NULL,
 reason VARCHAR(500),
 trace_id VARCHAR(80) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 INDEX idx_audit_case (aggregate_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE mock_refund_ledger (
 refund_no CHAR(36) PRIMARY KEY,
 amount_minor BIGINT UNSIGNED NOT NULL,
 currency CHAR(3) NOT NULL,
 gateway_reference VARCHAR(100) NOT NULL UNIQUE,
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
