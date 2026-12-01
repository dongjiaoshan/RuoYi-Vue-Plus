-- ============================================================================
-- V7 需求和问题（测试环境）row100 / row101：外购果蔬按地块追溯
--
-- row100 产品配置「支持外购 = 是」且「类别 = 果蔬产品」时可配「外购追溯码配置」（多选果蔬原材料）；
-- row101 果蔬月台外购入库按这份配置给出「果蔬溯源码」（地块）候选。
--
-- 新建 t_warehouse_product_outsource_trace：一个外购产品关联多个果蔬原材料。
-- 删除走软删：del_flag='1' 且 del_unique=id，删掉后同一对关系可以重新加回。
-- ============================================================================

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS t_warehouse_product_outsource_trace (
    id                  BIGINT      NOT NULL                COMMENT '主键（雪花）',
    tenant_id           VARCHAR(20) NOT NULL DEFAULT '1001' COMMENT '租户/农场 ID',
    product_id          BIGINT      NOT NULL                COMMENT '外购果蔬产品 FK → t_warehouse_product_info.id',
    material_product_id BIGINT      NOT NULL                COMMENT '追溯关联的果蔬原材料 FK → t_warehouse_product_info.id',
    create_by           BIGINT      NULL                    COMMENT '创建人',
    create_time         DATETIME    NULL                    COMMENT '创建时间',
    update_by           BIGINT      NULL                    COMMENT '更新人',
    update_time         DATETIME    NULL                    COMMENT '更新时间',
    create_dept         BIGINT      NULL                    COMMENT '创建部门',
    del_flag            CHAR(1)     NOT NULL DEFAULT '0'    COMMENT '软删标记 0=正常 / 1=已删',
    del_unique          BIGINT      NOT NULL DEFAULT 0      COMMENT '软删唯一辅助列（删除时写 id）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_outsource_trace (tenant_id, product_id, material_product_id, del_unique)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '外购产品追溯码配置';
