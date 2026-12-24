package org.dromara.djs.warehouse.stat.export;

import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.BarSideDates;
import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.PigDates;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("dev")
class PigBacklogTest {

    private static LocalDate d(int day) {
        return LocalDate.of(2026, 11, day);
    }

    private static Map<String, Object> at(PigBacklog backlog, int day) {
        Map<String, Object> values = new HashMap<>();
        backlog.putInto(values, d(day));
        return values;
    }

    @Test
    void pigMovesFromPendingReceiveToPendingFinishToDone() {
        // 10 日出栏、12 日接收、15 日处理完成
        var backlog = new PigBacklog(List.of(new PigDates(d(10), d(12), d(15))), List.of());
        assertThat(at(backlog, 9)).containsEntry("x.pendingReceive", 0L).containsEntry("x.pendingFinish", 0L);
        assertThat(at(backlog, 10)).containsEntry("x.pendingReceive", 1L).containsEntry("x.pendingFinish", 0L);
        assertThat(at(backlog, 11)).containsEntry("x.pendingReceive", 1L).containsEntry("x.pendingFinish", 0L);
        assertThat(at(backlog, 12)).containsEntry("x.pendingReceive", 0L).containsEntry("x.pendingFinish", 1L);
        assertThat(at(backlog, 14)).containsEntry("x.pendingReceive", 0L).containsEntry("x.pendingFinish", 1L);
        assertThat(at(backlog, 15)).containsEntry("x.pendingReceive", 0L).containsEntry("x.pendingFinish", 0L);
    }

    @Test
    void pigsStillOpenKeepCounting() {
        var backlog = new PigBacklog(List.of(new PigDates(d(10), null, null), new PigDates(d(10), d(11), null)), List.of());
        assertThat(at(backlog, 30)).containsEntry("x.pendingReceive", 1L).containsEntry("x.pendingFinish", 1L);
    }

    @Test
    void sideIsOverdueOnlyBetweenTheDayAfterInboundAndItsOperation() {
        // 10 日入库、13 日操作；另一扇一直在库
        var cut = new PigBacklog(List.of(), List.of(new BarSideDates(d(10), d(13))));
        assertThat(at(cut, 10)).as("当天入库不算超期").containsEntry("x.overdueUncutSides", 0L);
        assertThat(at(cut, 12)).containsEntry("x.overdueUncutSides", 1L);
        assertThat(at(cut, 13)).containsEntry("x.overdueUncutSides", 0L);
        assertThat(at(new PigBacklog(List.of(), List.of(new BarSideDates(d(10), null))), 30))
            .containsEntry("x.overdueUncutSides", 1L);
    }
}
