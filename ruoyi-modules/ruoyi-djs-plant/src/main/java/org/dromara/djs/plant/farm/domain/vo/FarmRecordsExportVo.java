package org.dromara.djs.plant.farm.domain.vo;

import cn.idev.excel.annotation.ExcelIgnoreUnannotated;
import cn.idev.excel.annotation.ExcelProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.dromara.common.excel.annotation.ExcelDictFormat;
import org.dromara.djs.common.excel.DictOrRawConvert;

import java.time.LocalDate;
import java.util.Date;

@Getter
@AllArgsConstructor
@ExcelIgnoreUnannotated
public class FarmRecordsExportVo {

    @ExcelProperty(value = "记录编号", index = 0)
    private final String recordNo;
    @ExcelProperty(value = "农事日期", index = 1)
    private final LocalDate farmDate;
    @ExcelProperty(value = "农事类型", index = 2, converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_farm_work_type")
    private final String farmType;
    @ExcelProperty(value = "地块片区", index = 3)
    private final String zoneName;
    @ExcelProperty(value = "地块编号", index = 4)
    private final String plotCode;
    @ExcelProperty(value = "地块名称", index = 5)
    private final String plotName;
    @ExcelProperty(value = "作物", index = 6)
    private final String cropName;
    @ExcelProperty(value = "备注", index = 7)
    private final String remark;
    @ExcelProperty(value = "处理班组", index = 8)
    private final String teams;
    @ExcelProperty(value = "登记人", index = 9)
    private final String createByName;
    @ExcelProperty(value = "登记时间", index = 10)
    private final Date createTime;
    @ExcelProperty(value = "转移后地块编号", index = 11)
    private final String transplantPlotCode;
    @ExcelProperty(value = "转移后片区", index = 12)
    private final String transplantPlotZoneName;
    @ExcelProperty(value = "移栽百分比(%)", index = 13)
    private final Integer transplantPercent;

    public static FarmRecordsExportVo from(FarmRecordsVo row) {
        return new FarmRecordsExportVo(row.getRecordNo(), row.getFarmDate(), row.getFarmType(),
            row.getPlotZoneName(), row.getPlotCode(), row.getPlotName(), row.getCropName(), row.getRemark(),
            String.join("、", row.getTeamNames()), row.getCreateByName(), row.getCreateTime(),
            row.getTransplantPlotCode(), row.getTransplantPlotZoneName(), row.getTransplantPercent());
    }
}
