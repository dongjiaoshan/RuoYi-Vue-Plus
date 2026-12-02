ALTER TABLE t_farm_indicator_record
  ADD COLUMN total_stock_count INT NULL DEFAULT NULL COMMENT '日末总存栏（当日收盘快照全部在场猪只，缺快照为NULL）',
  ADD COLUMN farrow_weak_raised_count INT NOT NULL DEFAULT 0 COMMENT '分娩留养弱仔数（弱仔留养公+母，按分娩日）';

CREATE TABLE t_farm_stock_structure_daily (
    tenant_id   VARCHAR(20) NOT NULL DEFAULT '1001' COMMENT '租户编号',
    stat_date   DATE        NOT NULL COMMENT '统计日（当日收盘）',
    dimension   VARCHAR(32) NOT NULL COMMENT '分布维度：SOW_STATUS 母猪状态 / PARITY 生产母猪胎次 / PREG_DAYS 怀孕天数 / RESERVE_WEEKS 后备母猪周龄 / FATTENING_AGE 育肥猪日龄 / PIGLET_AGE 仔猪日龄',
    bucket      VARCHAR(32) NOT NULL COMMENT '分档编码，含义见 StockStructureBuckets',
    head_count  INT         NOT NULL DEFAULT 0 COMMENT '该档日末头数',
    create_dept BIGINT      NULL COMMENT '创建部门',
    create_by   BIGINT      NULL COMMENT '创建者',
    create_time DATETIME    NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by   BIGINT      NULL COMMENT '更新者',
    update_time DATETIME    NULL COMMENT '更新时间',
    del_flag    CHAR(1)     NOT NULL DEFAULT '0' COMMENT '删除标志',
    PRIMARY KEY (tenant_id, stat_date, dimension, bucket)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='养殖日末存栏结构分布（导出用；每个维度各档之和等于对应猪群存栏）';
