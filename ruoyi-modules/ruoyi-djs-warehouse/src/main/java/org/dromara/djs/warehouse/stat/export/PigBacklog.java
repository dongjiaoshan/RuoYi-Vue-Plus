package org.dromara.djs.warehouse.stat.export;

import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.BarSideDates;
import org.dromara.djs.warehouse.stat.mapper.WarehouseExportMapper.PigDates;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 某天结束时猪肉处理的积压（D-0245），按单据日期还原，任何历史日期都能算。
 *
 * <ul>
 *   <li>待接收猪只：出栏日不晚于当天，当天结束时还没接收。</li>
 *   <li>待处理完成猪只：接收日不晚于当天，当天结束时还没点处理完成（同日表燎毛间数据待完成头数）。</li>
 *   <li>超期未分割扇数：入库日早于当天，当天结束时还没分割、也没出库的白条；当天刚入库的不算。</li>
 * </ul>
 */
record PigBacklog(List<PigDates> pigs, List<BarSideDates> sides) {

    void putInto(Map<String, Object> values, LocalDate day) {
        values.put("x.pendingReceive", pigs.stream().filter(pig -> pig.marketed() != null && !pig.marketed().isAfter(day)
            && openAt(pig.received(), day) && openAt(pig.finished(), day)).count());
        values.put("x.pendingFinish", pigs.stream().filter(pig -> pig.received() != null && !pig.received().isAfter(day)
            && openAt(pig.finished(), day)).count());
        values.put("x.overdueUncutSides", sides.stream().filter(side -> side.inbound().isBefore(day)
            && openAt(side.outbound(), day)).count());
    }

    /** 到 day 结束时，这一步还没发生。 */
    private static boolean openAt(LocalDate done, LocalDate day) {
        return done == null || done.isAfter(day);
    }
}
