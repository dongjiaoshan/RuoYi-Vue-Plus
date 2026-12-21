package org.dromara.djs.warehouse.inout.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.djs.warehouse.inout.domain.vo.RecentOutDestVo;
import org.dromara.djs.warehouse.inout.domain.vo.VegOutStockRow;
import org.dromara.djs.warehouse.veg.domain.vo.VegCropVo;

import java.math.BigDecimal;
import java.time.LocalDate;

import java.util.List;

import static org.dromara.djs.plant.plan.mapper.PlantDetailsMapper.ACTIVE_PICK_PLOT_WHERE;
import static org.dromara.djs.plant.plan.mapper.PlantDetailsMapper.PICK_PLOT_JOIN;
import static org.dromara.djs.plant.plan.mapper.PlantDetailsMapper.PENDING_ACTIVITY_IN_WHERE;
import static org.dromara.djs.warehouse.veg.mapper.PlantingRecordMapper.EXCLUDE_ACTIVITY_SEASON;

/** 果蔬工作台列表查询及出库完成事务的锁定读（V6 row282/283/293）。 */
public interface VegInoutWorkbenchMapper {

    /**
     * 库存里的果蔬原材料篮（全部库位，row283「此时不区分库位」），一行一个篮。
     *
     * <p>业态 {@code vegetable} + 原材料 {@code product_attr=2}（打包成品走发货 / 门店链路，与毛菜间出库同一范围约束）。
     * 排序即先进先出序：同一张地块卡背后的多个篮按建篮时间、同刻按 id 扣减。</p>
     *
     * @param productId 产品 id（可空 = 全部产品）
     */
    String VEG_STOCK_QUERY = """
        SELECT s.id AS stock_id, s.product_id, p.product_name, p.product_unit,
               s.plot_id, pl.plot_code, pl.plot_name, s.ear_no,
               s.location_id, l.location_name, s.third_phase, s.product_stock AS stock_weight
          FROM t_warehouse_location_stock s
          JOIN t_warehouse_location_info l ON l.id = s.location_id AND l.del_flag = '0'
          JOIN t_warehouse_product_info p ON p.id = s.product_id AND p.del_flag = '0'
          LEFT JOIN t_plant_plot_info pl ON pl.id = s.plot_id AND pl.del_flag = '0'
         WHERE s.del_flag = '0' AND s.tenant_id = '1001'
           AND p.belong_type = 'vegetable' AND p.product_attr = 2
           AND s.product_stock &gt; 0
        <if test="productId != null">
           AND s.product_id = #{productId}
        </if>
         ORDER BY p.product_name, s.product_id, s.create_time, s.id
        """;

    @Select("<script>" + VEG_STOCK_QUERY + "</script>")
    List<VegOutStockRow> selectVegStocks(@Param("productId") Long productId);

    /** 出库完成：锁定同产品正库存并读取最新余量（D-0144）。只锁库存行，不连带锁库位 / 产品 / 地块行。 */
    @Select("<script>" + VEG_STOCK_QUERY + " FOR UPDATE OF s</script>")
    List<VegOutStockRow> selectVegStocksForUpdate(@Param("productId") Long productId);

    /** 仍有未称重完成采摘记录的作物：与入库地块列表的 weighStatus（is_weighed=1 为 done）同一判据。 */
    @Select("SELECT DISTINCT p.crop_id FROM t_warehouse_planting_record p"
        + " WHERE p.tenant_id = #{tenantId} AND p.del_flag = '0' AND p.crop_id IS NOT NULL"
        + "   AND NOT EXISTS (SELECT 1 FROM t_warehouse_vegetable_handle h"
        + "                    WHERE h.planting_record_id = p.id AND h.del_flag = '0' AND h.is_weighed = 1)"
        + EXCLUDE_ACTIVITY_SEASON)
    List<Long> selectCropIdsWithPendingWeigh(@Param("tenantId") String tenantId);

    String ACTIVITY_CROP_SELECT = """
        SELECT c.id AS crop_id, c.crop_name, c.image_oss_id,
               COALESCE(SUM(p.plot_area * c.predicted_per), 0) AS expected_yield,
               COALESCE(SUM(d.actual_yield), 0) AS harvest_weight,
               COUNT(*) AS pending_plot_count
        """ + PICK_PLOT_JOIN + """
          JOIN t_plant_crop_info c ON c.id = d.crop_id AND c.tenant_id = d.tenant_id AND c.del_flag = '0'
        """;
    String ACTIVITY_CROP_GROUP = """
         GROUP BY c.id, c.crop_name, c.image_oss_id
         ORDER BY c.crop_name, c.id
        """;

    /** 采摘活动销售只包含采摘中地块。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select(ACTIVITY_CROP_SELECT + ACTIVE_PICK_PLOT_WHERE + ACTIVITY_CROP_GROUP)
    List<VegCropVo> selectActivityCrops(@Param("tenantId") String tenantId);

    /** 果蔬入库还包含采摘已完成但尚未收口的活动地块。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select(ACTIVITY_CROP_SELECT + PENDING_ACTIVITY_IN_WHERE + ACTIVITY_CROP_GROUP)
    List<VegCropVo> selectActivityInCrops(@Param("tenantId") String tenantId);

    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT d.id AS detail_id, d.plot_id, p.plot_code,
               COALESCE(p.plot_area * c.predicted_per, 0) AS expect_yield,
               COALESCE(d.actual_yield, 0) AS harvest_weight,
               d.harvest_status = 'completed' AS harvest_completed
        """ + PICK_PLOT_JOIN + """
          JOIN t_plant_crop_info c ON c.id = d.crop_id AND c.tenant_id = d.tenant_id AND c.del_flag = '0'
        """ + PENDING_ACTIVITY_IN_WHERE + " AND d.crop_id = #{cropId} ORDER BY p.plot_code, d.id")
    List<ActivityPlot> selectActivityPlots(@Param("tenantId") String tenantId, @Param("cropId") Long cropId);

    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT crop_id, plot_id
          FROM t_plant_plant_details
         WHERE tenant_id = #{tenantId} AND id = #{detailId} AND del_flag = '0'
        """)
    ActivitySource selectActivitySource(@Param("tenantId") String tenantId, @Param("detailId") Long detailId);

    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT crop_id, COALESCE(SUM(pick_weight), 0) AS sale_weight
          FROM t_plant_plant_activity
         WHERE tenant_id = #{tenantId} AND del_flag = '0' AND pick_dest = 'sale' AND activity_date = #{day}
         GROUP BY crop_id
        """)
    List<ActivitySaleWeight> selectActivitySales(@Param("tenantId") String tenantId, @Param("day") LocalDate day);

    record ActivityPlot(Long detailId, Long plotId, String plotCode, BigDecimal expectYield, BigDecimal harvestWeight, boolean harvestCompleted) {
    }

    record ActivitySource(Long cropId, Long plotId) {
    }

    record ActivitySaleWeight(Long cropId, BigDecimal saleWeight) {
    }

    /** 近 30 天果蔬产品后台出库去向按次数排序，由 service 过滤有效字典后取前 10 个。 */
    @Select("SELECT f.stock_out_dest AS value, COUNT(*) AS count FROM t_warehouse_stock_flow f "
        + "JOIN t_warehouse_product_info p ON p.id = f.product_id AND p.del_flag = '0' AND p.belong_type = 'vegetable' "
        + "WHERE f.del_flag = '0' AND f.tenant_id = '1001' AND f.flow_type = 'backstage_out' AND f.inout_type = 'OT' "
        + "AND f.flow_date >= DATE_SUB(NOW(), INTERVAL 30 DAY) AND f.flow_date <= NOW() "
        + "AND f.stock_out_dest IS NOT NULL AND f.stock_out_dest <> '' GROUP BY f.stock_out_dest "
        + "ORDER BY COUNT(*) DESC, MAX(f.flow_date) DESC, f.stock_out_dest ASC")
    List<RecentOutDestVo> selectRecentVegOutDests();
}
