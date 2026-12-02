package org.dromara.djs.warehouse.stat.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 生产指标导出的需求与生产额外取数（D-0237），仓库与门店板块共用，显式限定租户。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface WarehouseExportMapper {

    /**
     * 有效门店需求明细，按需求日、门店、产品、单位汇总。筛选与果蔬需求满足率的分母相同：
     * 门店单、需求量大于 0、已确认及之后的状态（不含草稿、已提交未确认、已取消），产品资料未删除。
     */
    @Select("""
        SELECT d.demand_date AS demandDate, d.store_id AS storeId, p.belong_type AS belongType,
               d.product_id AS productId, p.product_name AS productName, p.product_spec AS productSpec,
               COALESCE(d.product_unit, p.product_unit) AS unit,
               SUM(d.demand_quantity) AS quantity
          FROM t_warehouse_demand_manage d
          JOIN t_warehouse_product_info p ON p.tenant_id = d.tenant_id AND p.id = d.product_id AND p.del_flag = '0'
         WHERE d.tenant_id = #{tenantId} AND d.del_flag = '0'
           AND d.demand_date BETWEEN #{from} AND #{to}
           AND d.demand_type = 'store' AND d.demand_quantity > 0
           AND d.demand_status IN ('CONFIRMED', 'IN_PRODUCTION', 'PARTIAL_SHIPPED', 'COMPLETED')
         GROUP BY d.demand_date, d.store_id, p.belong_type, d.product_id, p.product_name, p.product_spec,
                  COALESCE(d.product_unit, p.product_unit)
        """)
    List<DemandLine> selectDemandLines(@Param("tenantId") String tenantId, @Param("from") LocalDate from,
                                       @Param("to") LocalDate to);

    /** 有效果蔬生产涉及的产品，按生产日去重；与「有效果蔬生产份数」同一筛选。 */
    @Select("SELECT DISTINCT pp.produce_date AS day, pp.product_id AS productId "
        + WarehouseProductionStatSql.PRODUCE_FROM + WarehouseProductionStatSql.VEG_PRODUCE_WHERE + """
          AND pp.produce_date BETWEEN #{from} AND #{to}
        """)
    List<DayProduct> selectProducedVegProducts(@Param("tenantId") String tenantId, @Param("from") LocalDate from,
                                               @Param("to") LocalDate to);

    record DemandLine(LocalDate demandDate, Long storeId, String belongType, Long productId, String productName,
                      String productSpec, String unit, BigDecimal quantity) {
    }

    record DayProduct(LocalDate day, Long productId) {
    }
}
