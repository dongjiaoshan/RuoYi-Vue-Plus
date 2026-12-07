package org.dromara.djs.warehouse.vegreceive.domain.vo;

import lombok.Data;

import java.util.Date;

/**
 * 外购收货「果蔬溯源码」的一个候选地块（V7 row101）。
 *
 * @author djs
 */
@Data
public class VegPurchaseTracePlotVo {

    /** 地块 ID（snowflake，序列化为 string）。 */
    private Long plotId;

    /** 地块编号（mp 下拉展示值）。 */
    private String plotCode;

    /** 地块名称。 */
    private String plotName;

    /** 配置原材料在该地块最近一次出库时间。 */
    private Date latestOutTime;

}
