package org.dromara.djs.warehouse.report;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

@Data
public class WarehouseReportQuery {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate dateFrom;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate dateTo;

    public void applyDateRange() {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        dateFrom = dateFrom == null ? today.minusDays(29) : dateFrom;
        dateTo = dateTo == null ? today : dateTo;
        if (dateFrom.isAfter(dateTo) || dateTo.getYear() >= 9999 || dateFrom.getYear() < 1000) {
            throw new ResponseStatusException(BAD_REQUEST, "日期范围无效");
        }
    }

    public LocalDateTime getStartTime() {
        return dateFrom.atStartOfDay();
    }

    public LocalDateTime getEndTime() {
        return dateTo.plusDays(1).atStartOfDay();
    }

    public static <T> Page<T> page(PageQuery query, int defaultSize, int maxSize) {
        int number = query.getPageNum() == null ? 1 : Math.max(1, query.getPageNum());
        int size = query.getPageSize() == null || query.getPageSize() <= 0 ? defaultSize : query.getPageSize();
        return new Page<>(number, Math.min(maxSize, size));
    }
}
