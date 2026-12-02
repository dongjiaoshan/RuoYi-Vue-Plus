package org.dromara.djs.plant.indicator.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 生产指标导出的种植额外取数（D-0237），显式限定租户。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface PlantExportMapper {

    /** 计划量：计划最早采摘日落在区间内的种植明细预计产量，按计划最早采摘日分日汇总（kg）。 */
    @Select("""
        SELECT d.earliest_harvestdate AS day, COALESCE(SUM(d.expected_yield), 0) AS weight
          FROM t_plant_plant_details d
         WHERE d.tenant_id = #{tenantId} AND d.del_flag = '0'
           AND d.earliest_harvestdate BETWEEN #{from} AND #{to}
         GROUP BY d.earliest_harvestdate
        """)
    List<DayWeight> selectPlanYieldByDay(@Param("tenantId") String tenantId, @Param("from") LocalDate from,
                                         @Param("to") LocalDate to);

    record DayWeight(LocalDate day, BigDecimal weight) {
    }
}
