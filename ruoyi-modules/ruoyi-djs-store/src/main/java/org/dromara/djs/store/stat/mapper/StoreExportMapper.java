package org.dromara.djs.store.stat.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 生产指标导出的门店额外取数（D-0237），显式限定租户。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface StoreExportMapper {

    /**
     * 门店确认收货的果蔬产品，按到店日去重。到店日与果蔬接收量相同：收货当天及以前清点的批次归收货日，
     * 收货之后才清点的补发批次归清点日。
     */
    @Select("SELECT DISTINCT DATE(CASE WHEN pp.delivery_check_time >= DATE_ADD(DATE(d.received_time), INTERVAL 1 DAY) "
        + "THEN pp.delivery_check_time ELSE d.received_time END) AS day, d.store_id AS storeId, pp.product_id AS productId "
        + StoreProductionIndicatorMapper.VEG_RECEIPT_SOURCE + """
          AND pp.demand_deduct_qty > 0
          AND d.received_time < DATE_ADD(#{to}, INTERVAL 1 DAY)
          AND (d.received_time >= #{from} OR pp.delivery_check_time >= #{from})
        """)
    List<StoreProduct> selectVegReceivedProducts(@Param("tenantId") String tenantId, @Param("from") LocalDate from,
                                                 @Param("to") LocalDate to);

    /** 逐需求行取数量和分组维度，到店量由 DemandArrivedQuantityFiller 批量解析。 */
    @Select("""
        SELECT d.id AS demandId, d.demand_date AS day, d.store_id AS storeId, d.product_id AS productId,
               d.demand_quantity AS requested,
               COALESCE(p.belong_type, '') <> 'white_bar'
                 AND COALESCE(LOWER(TRIM(COALESCE(d.product_unit, p.product_unit))), '') IN ('kg', '公斤') AS byWeight
        FROM t_warehouse_demand_manage d
        JOIN t_warehouse_product_info p
          ON p.tenant_id = d.tenant_id AND p.id = d.product_id AND p.del_flag = '0'
        WHERE d.tenant_id = #{tenantId} AND d.del_flag = '0' AND d.store_id IS NOT NULL
          AND d.demand_date BETWEEN #{from} AND #{to} AND d.demand_type = 'store' AND d.demand_quantity > 0
          AND d.demand_status IN ('CONFIRMED', 'IN_PRODUCTION', 'PARTIAL_SHIPPED', 'COMPLETED')
        """)
    List<FulfillmentDemand> selectFulfillmentDemands(@Param("tenantId") String tenantId,
                                                    @Param("from") LocalDate from, @Param("to") LocalDate to);

    record StoreProduct(LocalDate day, Long storeId, Long productId) {
    }

    record FulfillmentDemand(Long demandId, LocalDate day, Long storeId, Long productId, BigDecimal requested,
                             boolean byWeight) {
    }
}
