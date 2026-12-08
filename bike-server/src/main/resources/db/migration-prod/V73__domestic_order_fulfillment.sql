CREATE TABLE bike_domestic_order_step (
    order_id BIGINT NOT NULL,
    step_code VARCHAR(32) NOT NULL,
    completed_by BIGINT NOT NULL,
    completed_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (order_id, step_code),
    FOREIGN KEY (order_id) REFERENCES bike_sales_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE bike_domestic_order_waybill (
    order_id BIGINT NOT NULL,
    carrier VARCHAR(100) NOT NULL,
    tracking_no VARCHAR(100) NOT NULL,
    created_by BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (order_id, carrier, tracking_no),
    FOREIGN KEY (order_id) REFERENCES bike_sales_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE bike_domestic_order_receipt (
    id CHAR(36) PRIMARY KEY,
    order_id BIGINT NOT NULL,
    object_key VARCHAR(255) NOT NULL UNIQUE,
    sha256 CHAR(64) NOT NULL,
    UNIQUE KEY uk_domestic_order_receipt (order_id, sha256),
    FOREIGN KEY (order_id) REFERENCES bike_sales_order(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
