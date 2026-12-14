package org.dromara.djs.plant.activity.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_plant_activity_allocation")
public class PlantActivityAllocation extends TenantEntity {

    @TableId
    private Long id;
    private Long activityId;
    private Long plantDetailId;
    private Long plotId;
    private String plotCode;
    private BigDecimal allocatedWeight;
    @TableLogic
    private String delFlag;
    private Long delUnique;
}
