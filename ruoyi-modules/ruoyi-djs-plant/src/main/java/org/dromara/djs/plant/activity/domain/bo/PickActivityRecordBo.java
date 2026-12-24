package org.dromara.djs.plant.activity.domain.bo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 仓库校验后传给种植侧的单笔采摘活动。 */
@Data
public class PickActivityRecordBo {

    private Long cropId;
    private LocalDate activityDate;
    private BigDecimal pickWeight;
    private String pickDest;
    private Long plotId;
    private Long plantDetailId;
    private boolean useBatchHarvestTeams;
    private Long recorderId;
    private Long productId;
    private Integer perfPercent;
    private List<Long> teamIds;
}
