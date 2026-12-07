package org.dromara.djs.plant.farm.domain.vo;

import cn.idev.excel.annotation.ExcelIgnoreUnannotated;
import cn.idev.excel.annotation.ExcelProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.dromara.common.excel.annotation.ExcelDictFormat;
import org.dromara.djs.common.excel.DictOrRawConvert;

import java.time.LocalDate;

public final class FarmTraceExportVo {

    private FarmTraceExportVo() {
    }

    @Getter
    @AllArgsConstructor
    @ExcelIgnoreUnannotated
    public static class ListRow {
        @ExcelProperty(value = "地块片区", index = 0)
        private final String zoneName;
        @ExcelProperty(value = "地块编号", index = 1)
        private final String plotCode;
        @ExcelProperty(value = "地块名称", index = 2)
        private final String plotName;
        @ExcelProperty(value = "作物", index = 3)
        private final String cropName;
        @ExcelProperty(value = "农事日期", index = 4)
        private final LocalDate farmDate;
        @ExcelProperty(value = "农事类型", index = 5, converter = DictOrRawConvert.class)
        @ExcelDictFormat(dictType = "djs_farm_work_type")
        private final String farmType;
        @ExcelProperty(value = "农事备注", index = 6)
        private final String remark;
        @ExcelProperty(value = "处理班组", index = 7)
        private final String teams;
    }

    @Getter
    @AllArgsConstructor
    @ExcelIgnoreUnannotated
    public static class DetailRow {
        @ExcelProperty(value = "农事日期", index = 0)
        private final LocalDate farmDate;
        @ExcelProperty(value = "农事类型", index = 1, converter = DictOrRawConvert.class)
        @ExcelDictFormat(dictType = "djs_farm_work_type")
        private final String farmType;
        @ExcelProperty(value = "备注", index = 2)
        private final String remark;
        @ExcelProperty(value = "处理班组", index = 3)
        private final String teams;
    }
}
