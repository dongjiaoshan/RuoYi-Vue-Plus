package org.dromara.djs.plant.farm.domain.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.LocalDate;
import java.util.List;

public final class FarmTraceVo {

    private FarmTraceVo() {
    }

    public record Row(@JsonSerialize(using = ToStringSerializer.class) Long cycleId,
                      String zoneName, String plotCode, String plotName, String cropName,
                      LocalDate startDate, LocalDate endDate) {
    }

    public record Detail(@JsonSerialize(using = ToStringSerializer.class) Long cycleId,
                         String zoneName, String plotCode, String plotName, String cropName,
                         LocalDate startDate, LocalDate endDate, List<Record> records) {
    }

    public record Record(@JsonSerialize(using = ToStringSerializer.class) Long id, LocalDate farmDate,
                         String farmType, String remark, List<String> teamNames) {
    }
}
