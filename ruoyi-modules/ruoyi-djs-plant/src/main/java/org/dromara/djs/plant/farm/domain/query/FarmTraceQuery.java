package org.dromara.djs.plant.farm.domain.query;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

@Data
public class FarmTraceQuery {

    private String cropName;
    private Long zoneId;
    private String plotCode;
    private String plotName;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate startDateBegin;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate startDateEnd;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate endDateBegin;
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate endDateEnd;
}
