package org.dromara.djs.warehouse.inout.domain.bo;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.AssertTrue;
import lombok.Data;

import java.util.List;

/** 果蔬入库工作台「处理完成」（V6 row282）= 小程序「地块是否称重完成」按 0 kg 收口。 */
@Data
public class VegInFinishBo {
    private Long plantingRecordId;
    private Long plantDetailId;

    @AssertTrue(message = "请选择一个采摘地块")
    public boolean isSingleSource() {
        return (plantingRecordId != null) != (plantDetailId != null);
    }
    /** 兼容旧客户端；0 kg 收口不记班组绩效，不使用此值。 */
    private List<Long> teamIds;
    /** 兼容旧客户端；0 kg 收口无需填写绩效。 */
    @Min(value = 1, message = "绩效百分比须为 1-100 的整数")
    @Max(value = 100, message = "绩效百分比须为 1-100 的整数")
    @JsonDeserialize(using = IntegerPercentDeserializer.class)
    private Integer perfPercent;
}
