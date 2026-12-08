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
               p.product_material AS materialId, COALESCE(d.product_unit, p.product_unit) AS unit,
               SUM(d.demand_quantity) AS quantity
          FROM t_warehouse_demand_manage d
          JOIN t_warehouse_product_info p ON p.tenant_id = d.tenant_id AND p.id = d.product_id AND p.del_flag = '0'
         WHERE d.tenant_id = #{tenantId} AND d.del_flag = '0'
           AND d.demand_date BETWEEN #{from} AND #{to}
           AND d.demand_type = 'store' AND d.demand_quantity > 0
           AND d.demand_status IN ('CONFIRMED', 'IN_PRODUCTION', 'PARTIAL_SHIPPED', 'COMPLETED')
         GROUP BY d.demand_date, d.store_id, p.belong_type, d.product_id, p.product_name, p.product_spec,
                  p.product_material, COALESCE(d.product_unit, p.product_unit)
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

    /**
     * 猪只入库管理里每头猪的出栏、接收、处理完成日期（D-0245）。接收以录了接收重量为准，与待处理完成头数一致；
     * 没走接收就已离开待处理状态的历史行不算待接收。
     */
    @Select("""
        SELECT DATE(COALESCE(b.marketing_time, b.buy_date)) AS marketed,
               CASE WHEN b.arrive_weight IS NOT NULL THEN DATE(COALESCE(b.arrive_time, b.in_time)) END AS received,
               DATE(b.finish_time) AS finished
          FROM t_warehouse_bar_info b
         WHERE b.tenant_id = #{tenantId} AND b.del_flag = '0' AND b.in_method = 1
           AND (b.arrive_weight IS NOT NULL OR b.status IN ('pending_singe', 'singing'))
        """)
    List<PigDates> selectPigDates(@Param("tenantId") String tenantId);

    /** 每扇入库白条的入库日与离库日（D-0245）：分割、发门店、仓库出库的操作日或其他出库流水日取最早，仍在库为空。 */
    @Select("""
        SELECT DATE(f.flow_date) AS inbound,
               DATE(CASE WHEN p.picked IS NULL THEN o.shipped WHEN o.shipped IS NULL THEN p.picked
                         ELSE LEAST(p.picked, o.shipped) END) AS outbound
          FROM t_warehouse_stock_flow f
          JOIN t_warehouse_product_info pi
            ON pi.tenant_id = f.tenant_id AND pi.id = f.product_id AND pi.belong_type = 'white_bar'
          LEFT JOIN (SELECT white_bar_no, MIN(pickup_time) AS picked FROM t_warehouse_pig_cut_record
                      WHERE tenant_id = #{tenantId} AND del_flag = '0' AND white_bar_no <> ''
                      GROUP BY white_bar_no) p ON p.white_bar_no = f.white_bar_no
          LEFT JOIN (SELECT white_bar_no, MIN(flow_date) AS shipped FROM t_warehouse_stock_flow
                      WHERE tenant_id = #{tenantId} AND del_flag = '0' AND inout_type = 'OT'
                        AND flow_type <> 'loss' AND white_bar_no <> ''
                      GROUP BY white_bar_no) o ON o.white_bar_no = f.white_bar_no
         WHERE f.tenant_id = #{tenantId} AND f.del_flag = '0'
           AND f.flow_type = 'slaughter_burn' AND f.inout_type = 'IN'
        """)
    List<BarSideDates> selectBarSideDates(@Param("tenantId") String tenantId);

    record PigDates(LocalDate marketed, LocalDate received, LocalDate finished) {
    }

    record BarSideDates(LocalDate inbound, LocalDate outbound) {
    }

    record DemandLine(LocalDate demandDate, Long storeId, String belongType, Long productId, String productName,
                      String productSpec, Long materialId, String unit, BigDecimal quantity) {
    }

    record DayProduct(LocalDate day, Long productId) {
    }
}
