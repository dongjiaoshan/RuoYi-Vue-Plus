package org.dromara.djs.store.stat.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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

    record StoreProduct(LocalDate day, Long storeId, Long productId) {
    }
}
