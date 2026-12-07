package org.dromara.djs.common.export;

import cn.idev.excel.FastExcel;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("dev")
class IndicatorExportServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    record Fake(String domain, String label, int order, boolean perStore, List<IndicatorExportRow> data)
        implements IndicatorExportProvider {
        @Override
        public List<IndicatorExportRow> rows(IndicatorExportQuery query) {
            return data;
        }

        @Override
        public List<String> dataNotes(IndicatorExportQuery query) {
            return List.of(label + "的提示");
        }
    }

    record Sample(int count, BigDecimal weight, Boolean timely) {
        public BigDecimal getAvgWeight() {
            return weight.divide(BigDecimal.valueOf(count));
        }
    }

    private static IndicatorColumn column(String name, String unit, ExportGranularity granularity, String field,
                                          String num, String den) {
        return new IndicatorColumn(name, unit, 3, granularity, field, num, den,
            num == null ? null : BigDecimal.ONE, name + "的口径");
    }

    private static IndicatorExportService service() {
        var registry = new IndicatorRegistry(Map.of(
            "breed", List.of(
                column("头数", "头", ExportGranularity.DAY, "count", null, null),
                column("均重", "kg/头", ExportGranularity.DAY, "avgWeight", "weight", "count"),
                column("月度才有", "头", ExportGranularity.MONTH, "count", null, null)),
            "store", List.of(column("下单是否及时", "是/否", ExportGranularity.DAY, "timely", null, null))));
        Map<String, Object> values = IndicatorValues.of(new Sample(4, new BigDecimal("10"), true));
        return new IndicatorExportService(List.of(
            new Fake("store", "门店", 4, true, List.of(new IndicatorExportRow(DAY.toString(), "一号店", values))),
            new Fake("breed", "养殖", 1, false, List.of(new IndicatorExportRow(DAY.toString(), null, values),
                new IndicatorExportRow(DAY.plusDays(1).toString(), null, new LinkedHashMap<>())))), registry);
    }

    private static List<Map<Integer, String>> read(byte[] book, int sheet) {
        List<Map<Integer, String>> rows = new ArrayList<>();
        FastExcel.read(new ByteArrayInputStream(book)).sheet(sheet).headRowNumber(0)
            .registerReadListener(new cn.idev.excel.read.listener.ReadListener<Map<Integer, String>>() {
                @Override
                public void invoke(Map<Integer, String> row, cn.idev.excel.context.AnalysisContext context) {
                    rows.add(row);
                }

                @Override
                public void doAfterAllAnalysed(cn.idev.excel.context.AnalysisContext context) {
                }
            }).doRead();
        return rows;
    }

    @Test
    void writesGuideDataSheetsInDomainOrderAndDictionary() {
        var out = new ByteArrayOutputStream();
        service().export(new IndicatorExportQuery(ExportGranularity.DAY, DAY, DAY.plusDays(1), List.of()),
            List.of("store", "breed"), out);
        byte[] book = out.toByteArray();

        List<Map<Integer, String>> guide = read(book, 0);
        assertThat(guide).extracting(row -> row.get(0)).anyMatch(text -> text.contains("养殖的提示"))
            .anyMatch(text -> text.contains("门店的提示"));

        List<Map<Integer, String>> breed = read(book, 1);
        assertThat(breed.get(0)).containsValues("日期", "头数（头）", "均重（kg/头）", "均重·分子", "均重·分母")
            .doesNotContainValue("月度才有（头）");
        assertThat(breed.get(1)).containsEntry(0, "2026-11-20").containsEntry(1, "4").containsEntry(2, "2.5")
            .containsEntry(3, "10").containsEntry(4, "4");
        assertThat(breed.get(2)).containsEntry(0, "2026-11-21").containsEntry(1, null);

        List<Map<Integer, String>> store = read(book, 2);
        assertThat(store.get(0)).containsEntry(1, "门店").containsEntry(2, "下单是否及时（是/否）");
        assertThat(store.get(1)).containsEntry(1, "一号店").containsEntry(2, "是");

        List<Map<Integer, String>> dictionary = read(book, 3);
        assertThat(dictionary).hasSize(1 + 3);
        assertThat(dictionary.get(2)).containsEntry(2, "均重（kg/头）").containsEntry(5, "均重的口径")
            .containsEntry(6, "均重·分子 ÷ 均重·分母");
    }

    @Test
    void rejectsInvalidRequests() {
        var service = service();
        var out = new ByteArrayOutputStream();
        assertThatThrownBy(() -> service.export(new IndicatorExportQuery(ExportGranularity.DAY, DAY, DAY.minusDays(1), List.of()),
            List.of("breed"), out)).isInstanceOf(ServiceException.class).hasMessageContaining("开始日期");
        assertThatThrownBy(() -> service.export(new IndicatorExportQuery(ExportGranularity.DAY, DAY.minusDays(366), DAY, List.of()),
            List.of("breed"), out)).isInstanceOf(ServiceException.class).hasMessageContaining("366");
        assertThatThrownBy(() -> service.export(new IndicatorExportQuery(ExportGranularity.MONTH, DAY, DAY, List.of()),
            List.of(), out)).isInstanceOf(ServiceException.class).hasMessageContaining("板块");
        assertThatThrownBy(() -> service.export(new IndicatorExportQuery(ExportGranularity.MONTH, LocalDate.of(2016, 1, 1),
            LocalDate.of(2026, 1, 1), List.of()), List.of("breed"), out))
            .isInstanceOf(ServiceException.class).hasMessageContaining("10 年");
        assertThat(out.size()).as("校验失败时一个字节都不写").isZero();
        assertThatThrownBy(() -> service.export(new IndicatorExportQuery(ExportGranularity.MONTH, DAY, DAY, List.of()),
            List.of("unknown"), out)).isInstanceOf(ServiceException.class).hasMessageContaining("unknown");
    }

    @Test
    void periodsRoundMonthsAndYearsToWholePeriods() {
        var months = ExportPeriods.of(new IndicatorExportQuery(ExportGranularity.MONTH, LocalDate.of(2026, 10, 15),
            LocalDate.of(2026, 11, 3), List.of()));
        assertThat(months).extracting(ExportPeriods.Period::label).containsExactly("2026-10", "2026-11");
        assertThat(months.getLast().end()).isEqualTo(LocalDate.of(2026, 11, 30));
        var years = ExportPeriods.of(new IndicatorExportQuery(ExportGranularity.YEAR, LocalDate.of(2025, 6, 1),
            LocalDate.of(2026, 2, 1), List.of()));
        assertThat(years).extracting(ExportPeriods.Period::label).containsExactly("2025", "2026");
        assertThat(years.getFirst().start()).isEqualTo(LocalDate.of(2025, 1, 1));
    }

    @Test
    void valuesIncludeRecordComponentsAndDerivedGetters() {
        Map<String, Object> values = IndicatorValues.of(new Sample(4, new BigDecimal("10"), null));
        assertThat(values).containsEntry("count", 4).containsEntry("avgWeight", new BigDecimal("2.5"))
            .containsKey("timely");
        assertThat(IndicatorExportService.cell(Boolean.FALSE)).isEqualTo("否");
        assertThat(IndicatorExportService.cell(DAY)).isEqualTo("2026-11-20");
    }
}
