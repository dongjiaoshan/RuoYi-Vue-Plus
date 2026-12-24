package org.dromara.djs.warehouse.pigtrace.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceFlowQuery;
import org.dromara.djs.warehouse.pigtrace.domain.query.PigTraceQuery;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowOptions;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceFlowVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceStockVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.PigTraceVo;
import org.dromara.djs.warehouse.pigtrace.domain.vo.WhiteBarVo;

import java.util.List;

@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface PigTraceMapper {
    String WHITE_BAR_LOCATION_CODE = "L0001";

    IPage<PigTraceVo> selectList(IPage<PigTraceVo> page, @Param("tenantId") String tenantId,
                                 @Param("query") PigTraceQuery query);

    boolean existsMarketing(@Param("tenantId") String tenantId, @Param("marketingId") long marketingId);

    List<WhiteBarVo> selectWhiteBars(@Param("tenantId") String tenantId, @Param("marketingId") long marketingId);

    List<PigTraceStockVo> selectStock(IPage<PigTraceStockVo> page, @Param("tenantId") String tenantId,
                                      @Param("marketingId") long marketingId, @Param("productName") String productName);

    List<PigTraceFlowVo> selectFlows(IPage<PigTraceFlowVo> page, @Param("tenantId") String tenantId,
                                     @Param("marketingId") long marketingId, @Param("filter") PigTraceFlowQuery filter);

    List<PigTraceFlowOptions.Values> selectFlowOptionValues(@Param("tenantId") String tenantId, @Param("marketingId") long marketingId);
}
