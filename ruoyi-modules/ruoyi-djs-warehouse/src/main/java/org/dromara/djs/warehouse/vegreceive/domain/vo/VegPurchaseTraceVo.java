package org.dromara.djs.warehouse.vegreceive.domain.vo;

import lombok.Data;

import java.util.List;

/**
 * 外购收货「果蔬溯源码」选项（V7 row101，{@code GET /applet/warehouse/vegReceive/purchaseTracePlots}）。
 *
 * @author djs
 */
@Data
public class VegPurchaseTraceVo {

    /**
     * 该产品是否配了可用的外购追溯码配置。{@code false} 时 mp 不显示「果蔬溯源码」。
     */
    private boolean enabled;

    /**
     * 可选地块（配置原材料近 30 天出库过的地块，最近出库的在前）；{@code enabled=false} 时恒为空。
     */
    private List<VegPurchaseTracePlotVo> plots;

}
