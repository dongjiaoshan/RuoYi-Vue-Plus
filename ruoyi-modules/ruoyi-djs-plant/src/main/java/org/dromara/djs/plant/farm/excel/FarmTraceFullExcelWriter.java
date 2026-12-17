package org.dromara.djs.plant.farm.excel;

import cn.idev.excel.FastExcel;
import cn.idev.excel.write.handler.CellWriteHandler;
import cn.idev.excel.write.handler.SheetWriteHandler;
import cn.idev.excel.write.handler.context.CellWriteHandlerContext;
import cn.idev.excel.write.handler.context.SheetWriteHandlerContext;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.djs.plant.farm.domain.vo.FarmTraceVo;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FarmTraceFullExcelWriter {

    private static final int CYCLE_ROW_COUNT = 7;
    private static final Comparator<FarmTraceVo.Record> RECORD_ORDER = Comparator
        .comparing(FarmTraceVo.Record::farmDate).thenComparing(FarmTraceVo.Record::id);

    private FarmTraceFullExcelWriter() {
    }

    public static void write(List<FarmTraceVo.Detail> cycles, Map<String, String> typeLabels, OutputStream out) {
        List<List<String>> rows = new ArrayList<>();
        for (var cycle : cycles) {
            if (!rows.isEmpty()) {
                rows.add(List.of());
            }
            appendCycle(rows, cycle, typeLabels);
        }
        FastExcel.write(out).autoCloseStream(false).needHead(false).useDefaultStyle(false)
            .registerWriteHandler(new CycleSheetStyle()).sheet("农事全追溯").doWrite(rows);
    }

    private static void appendCycle(List<List<String>> rows, FarmTraceVo.Detail cycle, Map<String, String> typeLabels) {
        rows.add(List.of("作物信息"));
        rows.add(List.of("作物", "地块片区", "地块编号", "地块名称", "开始日期", "结束日期"));
        rows.add(List.of(Objects.toString(cycle.cropName(), ""), Objects.toString(cycle.zoneName(), ""),
            Objects.toString(cycle.plotCode(), ""), Objects.toString(cycle.plotName(), ""),
            Objects.toString(cycle.startDate(), ""), Objects.toString(cycle.endDate(), "")));
        rows.add(List.of("农事记录"));
        List<String> dates = new ArrayList<>(List.of("农事日期"));
        List<String> types = new ArrayList<>(List.of("农事类型"));
        List<String> remarks = new ArrayList<>(List.of("农事备注"));
        for (var record : cycle.records().stream().sorted(RECORD_ORDER).toList()) {
            String type = Objects.toString(record.farmType(), "");
            dates.add(record.farmDate().toString());
            types.add(StringUtils.defaultIfBlank(typeLabels.get(type), type));
            remarks.add(Objects.toString(record.remark(), ""));
        }
        rows.add(dates);
        rows.add(types);
        rows.add(remarks);
    }

    private static class CycleSheetStyle implements SheetWriteHandler, CellWriteHandler {

        private XSSFCellStyle section;
        private XSSFCellStyle heading;
        private XSSFCellStyle value;

        @Override
        public void afterSheetCreate(SheetWriteHandlerContext context) {
            var sheet = context.getWriteSheetHolder().getSheet();
            sheet.setDefaultColumnWidth(20);
            sheet.setColumnWidth(0, 14 * 256);
            var workbook = sheet.getWorkbook();
            var bold = workbook.createFont();
            bold.setBold(true);

            section = (XSSFCellStyle) workbook.createCellStyle();
            section.setFont(bold);
            section.setFillForegroundColor(new XSSFColor(new byte[]{(byte) 0xFF, (byte) 0xF2, (byte) 0xCC}));
            section.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            heading = (XSSFCellStyle) workbook.createCellStyle();
            heading.cloneStyleFrom(section);
            addBorders(heading);

            value = (XSSFCellStyle) workbook.createCellStyle();
            addBorders(value);
        }

        @Override
        public void afterCellDispose(CellWriteHandlerContext context) {
            var cell = context.getCell();
            int rowWithinCycle = cell.getRowIndex() % (CYCLE_ROW_COUNT + 1);
            switch (rowWithinCycle) {
                case 0, 3 -> cell.setCellStyle(section);
                case 1 -> cell.setCellStyle(heading);
                case 2 -> cell.setCellStyle(value);
                case 4, 5, 6 -> cell.setCellStyle(cell.getColumnIndex() == 0 ? heading : value);
                default -> {
                }
            }
        }

        private void addBorders(XSSFCellStyle style) {
            style.setBorderTop(BorderStyle.THIN);
            style.setBorderBottom(BorderStyle.THIN);
            style.setBorderLeft(BorderStyle.THIN);
            style.setBorderRight(BorderStyle.THIN);
        }
    }
}
