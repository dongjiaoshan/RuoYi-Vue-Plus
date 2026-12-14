package org.dromara.djs.warehouse.veg.domain.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 采摘活动录入共用入参。 */
@Data
public class PickActivitySubmitBo {

    @NotNull(message = "作物不能为空")
    private Long cropId;
    private String cropName;
    private LocalDate activityDate;
    private BigDecimal pickWeight;
    private String pickDest;
    private Long plotId;
    private Long recorderId;
    private Long productId;
    private Integer perfPercent;
    private BigDecimal grossWeight;
    private BigDecimal tareWeight;
    private List<Long> teamIds;

    /** 识别旧客户端的纯结算请求。 */
    private Integer finishFlag;
}
