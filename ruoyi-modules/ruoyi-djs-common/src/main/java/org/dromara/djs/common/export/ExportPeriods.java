package org.dromara.djs.common.export;

import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/** 导出区间按粒度切成的期间：每期给出起止日与标签。 */
public final class ExportPeriods {

    public record Period(String label, LocalDate start, LocalDate end) {
    }

    private ExportPeriods() {
    }

    public static List<Period> of(IndicatorExportQuery query) {
        List<Period> periods = new ArrayList<>();
        switch (query.granularity()) {
            case DAY -> {
                for (LocalDate d = query.from(); !d.isAfter(query.to()); d = d.plusDays(1)) {
                    periods.add(new Period(d.toString(), d, d));
                }
            }
            case MONTH -> {
                for (YearMonth m = YearMonth.from(query.from()); !m.isAfter(YearMonth.from(query.to())); m = m.plusMonths(1)) {
                    periods.add(new Period(m.toString(), m.atDay(1), m.atEndOfMonth()));
                }
            }
            case YEAR -> {
                for (int y = query.from().getYear(); y <= query.to().getYear(); y++) {
                    periods.add(new Period(String.valueOf(y), Year.of(y).atDay(1), Year.of(y).atMonth(12).atEndOfMonth()));
                }
            }
        }
        return periods;
    }

    /** 期间的起点，按月、按年导出时向前取整到月初、年初。 */
    public static LocalDate start(IndicatorExportQuery query) {
        return of(query).getFirst().start();
    }

    /** 期间的终点，按月、按年导出时向后取整到月末、年末。 */
    public static LocalDate end(IndicatorExportQuery query) {
        return of(query).getLast().end();
    }
}
