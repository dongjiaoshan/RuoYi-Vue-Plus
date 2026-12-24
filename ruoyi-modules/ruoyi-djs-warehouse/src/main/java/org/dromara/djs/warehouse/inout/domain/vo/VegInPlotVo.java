package org.dromara.djs.warehouse.inout.domain.vo;

import org.dromara.djs.warehouse.veg.domain.vo.VegPlotDetailVo;
import org.dromara.djs.warehouse.veg.domain.vo.VegPlotProductVo;

import java.math.BigDecimal;
import java.util.List;

/** 后台入库卡，按普通种植记录或活动明细识别提交来源。 */
public record VegInPlotVo(String kind, Long plantingRecordId, Long plantDetailId, Long plotId, String plotCode,
                          BigDecimal expectYield, BigDecimal harvestWeight, BigDecimal remainWeight,
                          List<VegPlotProductVo> products, String weighStatus, String processStatus, Long handleId, Boolean harvestCompleted) {

    public static VegInPlotVo ordinary(VegPlotDetailVo plot) {
        return new VegInPlotVo("ordinary", plot.getPlantingRecordId(), null, plot.getPlotId(), plot.getPlotCode(),
            plot.getExpectYield(), plot.getHarvestWeight(), plot.getRemainWeight(), plot.getProducts(),
            plot.getWeighStatus(), plot.getProcessStatus(), plot.getHandleId(), plot.getHarvestCompleted());
    }

    public static VegInPlotVo activity(Long detailId, Long plotId, String plotCode, BigDecimal expectYield,
                                       BigDecimal harvestWeight, List<VegPlotProductVo> products, boolean harvestCompleted) {
        return new VegInPlotVo("activity", null, detailId, plotId, plotCode, expectYield, harvestWeight, null,
            products, "pending", "pending", null, harvestCompleted);
    }
}
