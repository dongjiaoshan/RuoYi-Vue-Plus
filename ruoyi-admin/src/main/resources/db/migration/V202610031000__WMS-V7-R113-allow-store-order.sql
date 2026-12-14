ALTER TABLE t_warehouse_product_info
    ADD COLUMN allow_store_order TINYINT NOT NULL DEFAULT 1 COMMENT '是否允许门店下单 1=是 0=否';
