package org.dromara.djs.plant.pick.domain.vo;

import cn.idev.excel.annotation.ExcelIgnoreUnannotated;
import cn.idev.excel.annotation.ExcelProperty;
import lombok.Data;

import java.math.BigDecimal;

/** 每行对应一笔原始采摘活动。 */
@Data
@ExcelIgnoreUnannotated
public class PickActivityDetailVo {

    private Long id;

    @ExcelProperty("记录时间")
    private String recordTime;

    @ExcelProperty("记录重量(kg)")
    private BigDecimal pickWeight;

    private String pickDest;

    @ExcelProperty("采摘类型")
    private String pickDestName;

    @ExcelProperty("地块编号")
    private String plotCodes;

    @ExcelProperty("班组")
    private String teamNames;

    private Integer perfPercent;

    @ExcelProperty("绩效百分比")
    private String perfPercentText;
}
