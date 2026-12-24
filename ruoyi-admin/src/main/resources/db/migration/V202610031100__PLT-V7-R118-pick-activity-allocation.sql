ALTER TABLE t_plant_plant_activity
    ADD COLUMN perf_percent INT NULL COMMENT '本笔活动绩效百分比';

CREATE TABLE t_plant_activity_allocation (
    id                  BIGINT         NOT NULL,
    tenant_id           VARCHAR(20)    NOT NULL DEFAULT '1001',
    activity_id         BIGINT         NOT NULL,
    plant_detail_id     BIGINT         NOT NULL,
    plot_id             BIGINT         NOT NULL,
    plot_code           VARCHAR(32)    NULL,
    allocated_weight    DECIMAL(12,3)  NOT NULL COMMENT '本笔活动分摊重量 kg',
    create_dept         BIGINT         NULL,
    create_by           BIGINT         NULL,
    create_time         DATETIME       NULL,
    update_by           BIGINT         NULL,
    update_time         DATETIME       NULL,
    del_flag            CHAR(1)        NOT NULL DEFAULT '0',
    del_unique          BIGINT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_activity_detail (tenant_id, activity_id, plant_detail_id, del_unique)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采摘活动分摊快照';
