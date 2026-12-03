package org.dromara.djs.common.export;

import cn.idev.excel.ExcelWriter;
import cn.idev.excel.FastExcel;
import cn.idev.excel.write.metadata.WriteSheet;
import cn.idev.excel.write.style.column.LongestMatchColumnWidthStyleStrategy;
import cn.idev.excel.write.style.column.SimpleColumnWidthStyleStrategy;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.io.OutputStream;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 生产指标导出（D-0234）：一个 Excel，依次为「说明」、各板块数据表、「指标说明」。
 *
 * <p>数值直接取各板块已落盘或已有的统计结果，与后台、小程序看到的数一致；这里只按注册表排列列、
 * 给比率与均值补分子分母列。</p>
 */
@Service
public class IndicatorExportService {

    /** 按日导出最多一年，避免一次拉太多天。 */
    static final int MAX_DAY_SPAN = 366;
    /** 按月、按年导出最多覆盖 10 个自然年。 */
    static final int MAX_YEAR_SPAN = 10;

    private final Map<String, IndicatorExportProvider> providers;
    private final IndicatorRegistry registry;

    public IndicatorExportService(List<IndicatorExportProvider> providers, IndicatorRegistry registry) {
        this.providers = providers.stream().collect(Collectors.toMap(IndicatorExportProvider::domain, Function.identity()));
        this.registry = registry;
    }

    /** 可选板块，按文件中的顺序。 */
    public List<IndicatorExportProvider> domains() {
        return providers.values().stream().sorted(Comparator.comparingInt(IndicatorExportProvider::order)).toList();
    }

    public void export(IndicatorExportQuery query, Collection<String> domains, OutputStream out) {
        List<IndicatorExportProvider> selected = validate(query, domains);
        List<SheetData> sheets = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (IndicatorExportProvider provider : selected) {
            List<IndicatorColumn> columns = columns(provider, query.granularity());
            sheets.add(sheet(provider, columns, provider.rows(query), query.granularity()));
            provider.dataNotes(query).forEach(note -> notes.add(provider.label() + "：" + note));
        }

        ExcelWriter writer = FastExcel.write(out).build();
        try {
            int index = 0;
            WriteSheet guide = FastExcel.writerSheet(index++, "说明").head(List.of(List.of("东角山 · 生产指标导出")))
                .registerWriteHandler(new SimpleColumnWidthStyleStrategy(120)).build();
            writer.write(guideRows(query, selected, notes), guide);
            for (SheetData data : sheets) {
                WriteSheet sheet = FastExcel.writerSheet(index++, data.name()).head(data.head())
                    .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy()).build();
                writer.write(data.rows(), sheet);
            }
            WriteSheet dictionary = FastExcel.writerSheet(index, "指标说明")
                .head(List.of(List.of("板块"), List.of("粒度"), List.of("列名"), List.of("单位"), List.of("核对表行号"),
                    List.of("口径"), List.of("分子 ÷ 分母")))
                .registerWriteHandler(new SimpleColumnWidthStyleStrategy(24)).build();
            writer.write(dictionaryRows(selected, query.granularity()), dictionary);
        } finally {
            writer.finish();
        }
    }

    public String filename(IndicatorExportQuery query) {
        return "生产指标导出_按" + query.granularity().label() + "_" + query.from() + "_" + query.to() + ".xlsx";
    }

    private List<IndicatorExportProvider> validate(IndicatorExportQuery query, Collection<String> domains) {
        if (query.granularity() == null || query.from() == null || query.to() == null) {
            throw new ServiceException("请选择粒度和日期范围");
        }
        if (query.from().isAfter(query.to())) {
            throw new ServiceException("开始日期不能晚于结束日期");
        }
        if (query.granularity() == ExportGranularity.DAY
            && ChronoUnit.DAYS.between(query.from(), query.to()) + 1 > MAX_DAY_SPAN) {
            throw new ServiceException("按日导出最多 " + MAX_DAY_SPAN + " 天，更长的时段请按月或按年导出");
        }
        if (query.granularity() != ExportGranularity.DAY
            && query.to().getYear() - query.from().getYear() + 1 > MAX_YEAR_SPAN) {
            throw new ServiceException("按月、按年导出最多 " + MAX_YEAR_SPAN + " 年");
        }
        if (domains == null || domains.isEmpty()) {
            throw new ServiceException("请至少选择一个板块");
        }
        Set<String> unknown = domains.stream().filter(domain -> !providers.containsKey(domain)).collect(Collectors.toSet());
        if (!unknown.isEmpty()) {
            throw new ServiceException("未知板块：" + String.join("、", unknown));
        }
        return domains().stream().filter(provider -> domains.contains(provider.domain())).toList();
    }

    private record SheetData(String name, List<List<String>> head, List<List<Object>> rows) {
    }

    private static SheetData sheet(IndicatorExportProvider provider, List<IndicatorColumn> columns,
                                   List<IndicatorExportRow> rows, ExportGranularity granularity) {
        List<List<String>> head = new ArrayList<>();
        head.add(List.of(granularity.periodHeader()));
        if (provider.perStore()) {
            head.add(List.of("门店"));
        }
        for (IndicatorColumn column : columns) {
            head.add(List.of(column.header()));
            if (column.hasRatioParts()) {
                head.add(List.of(column.name() + "·分子"));
                head.add(List.of(column.name() + "·分母"));
            }
        }
        List<List<Object>> data = new ArrayList<>();
        for (IndicatorExportRow row : rows) {
            List<Object> line = new ArrayList<>();
            line.add(row.period());
            if (provider.perStore()) {
                line.add(row.store());
            }
            for (IndicatorColumn column : columns) {
                line.add(cell(row.values().get(column.field())));
                if (column.hasRatioParts()) {
                    line.add(cell(row.values().get(column.num())));
                    line.add(cell(row.values().get(column.den())));
                }
            }
            data.add(line);
        }
        return new SheetData(provider.label() + "-按" + granularity.label(), head, data);
    }

    static Object cell(Object value) {
        if (value == null || value instanceof Number || value instanceof String) {
            return value;
        }
        if (value instanceof Boolean flag) {
            return flag ? "是" : "否";
        }
        if (value instanceof TemporalAccessor) {
            return value.toString();
        }
        return String.valueOf(value);
    }

    private static List<List<Object>> guideRows(IndicatorExportQuery query, List<IndicatorExportProvider> selected,
                                                List<String> notes) {
        List<String> lines = new ArrayList<>();
        lines.add("导出范围：" + query.from() + " 至 " + query.to() + "，按" + query.granularity().label() + "；板块："
            + selected.stream().map(IndicatorExportProvider::label).collect(Collectors.joining("、"))
            + (query.storeIds() == null || query.storeIds().isEmpty() ? "" : "；仅所选门店"));
        lines.add("导出时间：" + LocalDate.now() + "。系统每天凌晨计算前一天的数据，所以最新一天是昨天；单据补录后，受影响的日期会重算，再导出即为更正后的数。");
        lines.add("");
        lines.add("怎么用");
        lines.add("每个板块一张数据表，每行是一天（或一月、一年），门店板块每家门店一行；每列是一个指标，列名带单位。最后一张「指标说明」写了每列的口径。");
        lines.add("把数据表和「指标说明」一起交给 AI，让它按「指标说明」理解每一列，再生成需要的看板。");
        lines.add("");
        lines.add("给 AI 的三条提示");
        lines.add("1. 头数、重量、次数这类计数可以相加；比率和均值不要把各行直接平均，也不要自己跨期汇总。需要月度、年度的比率，请按月、按年重新导出，系统按核对表口径重新计算。");
        lines.add("2. 带「·分子」「·分母」的两列用于核对：本行结果 = 分子 ÷ 分母（百分比再乘 100）。以存栏为分母的比率，分母是该期的平均存栏，不能跨期相加。PSY、地块利用率、需求满足率等由多个量算出的指标只给结果，算法见「指标说明」。");
        lines.add("3. 空白表示系统这一期没有这项数据（例如还没开始记录收工快照、当月报表尚未生成）；0 表示有记录、结果为 0。比率的分母为 0 时也显示 0，可看「·分母」列区分。");
        lines.add("");
        lines.add("数据提示");
        if (notes.isEmpty()) {
            lines.add("无");
        } else {
            lines.addAll(notes);
        }
        return lines.stream().map(line -> List.<Object>of(line)).toList();
    }

    private List<List<Object>> dictionaryRows(List<IndicatorExportProvider> selected, ExportGranularity granularity) {
        List<List<Object>> rows = new ArrayList<>();
        for (IndicatorExportProvider provider : selected) {
            for (IndicatorColumn column : columns(provider, granularity)) {
                rows.add(List.of(provider.label(), granularity.label(), column.header(), nullToEmpty(column.unit()),
                    column.row() == null ? "看板额外指标" : String.valueOf(column.row()), nullToEmpty(column.caliber()),
                    column.hasRatioParts() ? ratioText(column) : ""));
            }
        }
        return rows;
    }

    private List<IndicatorColumn> columns(IndicatorExportProvider provider, ExportGranularity granularity) {
        List<IndicatorColumn> columns = new ArrayList<>(registry.columns(provider.domain(), granularity));
        columns.addAll(provider.dynamicColumns(granularity));
        return columns;
    }

    private static String ratioText(IndicatorColumn column) {
        String factor = column.factor() == null || column.factor().intValue() == 1 ? "" : " × " + column.factor().toPlainString();
        return column.name() + "·分子 ÷ " + column.name() + "·分母" + factor;
    }

    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }
}
