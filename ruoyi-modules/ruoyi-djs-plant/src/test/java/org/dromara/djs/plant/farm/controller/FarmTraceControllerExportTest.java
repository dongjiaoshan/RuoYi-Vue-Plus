package org.dromara.djs.plant.farm.controller;

import cn.hutool.extra.spring.SpringUtil;
import cn.idev.excel.FastExcel;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.dromara.common.core.service.DictService;
import org.dromara.djs.plant.farm.domain.query.FarmTraceQuery;
import org.dromara.djs.plant.farm.domain.vo.FarmTraceVo;
import org.dromara.djs.plant.farm.service.FarmTraceService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class FarmTraceControllerExportTest {

    private static final LocalDate SOWING_DATE = LocalDate.of(2026, 12, 11);
    private static final LocalDate WORK_DATE = LocalDate.of(2026, 12, 14);
    private static final LocalDate ROTATION_DATE = LocalDate.of(2026, 12, 16);

    @Mock private FarmTraceService trace;
    @Mock private DictService dictService;
    @InjectMocks private FarmTraceController controller;

    @Test
    void listExportWritesTheSixListColumnsAndOneRowPerCycle() throws Exception {
        when(trace.list(query())).thenReturn(List.of(
            new FarmTraceVo.Row(2L, "连栋棚1", "B-连1-2-005", "连栋棚1-5号", "油菜", SOWING_DATE, ROTATION_DATE),
            new FarmTraceVo.Row(1L, "连栋棚1", "B-连1-2-006", "连栋棚1-6号", "油菜", SOWING_DATE.minusDays(1), null)));

        List<Map<Integer, String>> rows;
        try (var spring = mockStatic(SpringUtil.class)) {
            spring.when(() -> SpringUtil.getBean(DictService.class)).thenReturn(dictService);
            rows = read(export("export"));
        }

        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).values()).containsExactly("地块片区", "地块编号", "地块名称", "作物", "开始日期", "结束日期");
        assertThat(rows.get(1).values()).containsExactly("连栋棚1", "B-连1-2-005", "连栋棚1-5号", "油菜", "2026-12-11", "2026-12-16");
        assertThat(rows.get(2).values()).containsExactly("连栋棚1", "B-连1-2-006", "连栋棚1-6号", "油菜", "2026-12-10", null);
    }

    @Test
    void fullExportWritesCycleBlocksWithChronologicalRecordsAndDictionaryLabels() throws Exception {
        var firstCycle = new FarmTraceVo.Detail(2L, "连栋棚1", "B-连1-2-005", "连栋棚1-5号", "油菜",
            SOWING_DATE, ROTATION_DATE, List.of(
                new FarmTraceVo.Record(19L, WORK_DATE, "legacy_type", "历史记录", List.of()),
                new FarmTraceVo.Record(18L, WORK_DATE, "weeding", "人工除草", List.of()),
                new FarmTraceVo.Record(20L, SOWING_DATE, "sowing", null, List.of())));
        var secondCycle = new FarmTraceVo.Detail(1L, "连栋棚1", "B-连1-2-006", "连栋棚1-6号", "油菜",
            SOWING_DATE.minusDays(1), null, List.of());
        when(trace.export(query())).thenReturn(List.of(firstCycle, secondCycle));
        when(dictService.getAllDictByDictType("djs_farm_work_type"))
            .thenReturn(Map.of("sowing", "播种", "weeding", "除草"));

        byte[] workbook = export("exportFull");
        List<Map<Integer, String>> rows = read(workbook);

        assertThat(rows).hasSize(15);
        assertThat(rows.get(0).values()).containsExactly("作物信息");
        assertThat(rows.get(1).values()).containsExactly("作物", "地块片区", "地块编号", "地块名称", "开始日期", "结束日期");
        assertThat(rows.get(2).values()).containsExactly("油菜", "连栋棚1", "B-连1-2-005", "连栋棚1-5号", "2026-12-11", "2026-12-16");
        assertThat(rows.get(3).values()).containsExactly("农事记录");
        assertThat(rows.get(4).values()).containsExactly("农事日期", "2026-12-11", "2026-12-14", "2026-12-14");
        assertThat(rows.get(5).values()).containsExactly("农事类型", "播种", "除草", "legacy_type");
        assertThat(rows.get(6).values()).containsExactly("农事备注", null, "人工除草", "历史记录");
        assertThat(rows.get(7).values()).containsOnlyNulls();
        assertThat(rows.get(8)).isEqualTo(rows.get(0));
        assertThat(rows.get(9)).isEqualTo(rows.get(1));
        assertThat(rows.get(10).values()).containsExactly("油菜", "连栋棚1", "B-连1-2-006", "连栋棚1-6号", "2026-12-10", null);
        assertThat(rows.get(11)).isEqualTo(rows.get(3));
        assertThat(rows.get(12).values()).containsExactly("农事日期");
        assertThat(rows.get(13).values()).containsExactly("农事类型");
        assertThat(rows.get(14).values()).containsExactly("农事备注");

        try (var book = new XSSFWorkbook(new ByteArrayInputStream(workbook))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(1);
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(7).getPhysicalNumberOfCells()).isZero();
            assertThat(sheet.getColumnWidth(0)).isEqualTo(14 * 256);
            assertThat(sheet.getColumnWidth(1)).isEqualTo(20 * 256);
            for (int row : List.of(0, 1, 3, 4, 5, 6)) {
                var style = sheet.getRow(row).getCell(0).getCellStyle();
                assertThat(style.getFont().getBold()).isTrue();
                assertThat(style.getFillForegroundXSSFColor().getARGBHex()).endsWith("FFF2CC");
            }
            assertThat(sheet.getRow(1).getCell(5).getCellStyle().getFont().getBold()).isTrue();
            assertThat(sheet.getRow(4).getCell(1).getCellStyle().getWrapText()).isFalse();
            assertThat(sheet.getRow(5).getCell(1).getCellStyle().getWrapText()).isFalse();
        }
    }

    private FarmTraceQuery query() {
        var query = new FarmTraceQuery();
        query.setCropName("油菜");
        query.setStartDateEnd(SOWING_DATE);
        return query;
    }

    private byte[] export(String endpoint) throws Exception {
        return MockMvcBuilders.standaloneSetup(controller).build()
            .perform(post("/djs/plant/farmTrace/" + endpoint)
                .param("cropName", "油菜").param("startDateEnd", "2026-12-11"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private List<Map<Integer, String>> read(byte[] workbook) {
        return FastExcel.read(new ByteArrayInputStream(workbook)).ignoreEmptyRow(false).sheet().headRowNumber(0).doReadSync();
    }
}
