-- 成品与打印模型的一对多关系。历史数据按订单另行运行 repair-production-merged-products.sql。
CREATE TABLE IF NOT EXISTS production_product_model (
    production_product_id BIGINT NOT NULL,
    design_product_id BIGINT NOT NULL,
    print_file_id BIGINT NOT NULL,
    file_name VARCHAR(256) NOT NULL,
    sort_order INT NOT NULL,
    legacy_product_id BIGINT NULL,
    legacy_product_no VARCHAR(50) NULL,
    legacy_weight DECIMAL(10,2) NULL,
    PRIMARY KEY (production_product_id, print_file_id),
    UNIQUE KEY uk_legacy_product (legacy_product_id),
    KEY idx_legacy_number (legacy_product_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
