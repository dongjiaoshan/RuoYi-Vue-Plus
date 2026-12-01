package org.dromara.djs.warehouse.product.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.tenant.core.TenantEntity;

import java.io.Serial;

/**
 * 外购产品追溯码配置（V7 row100）。
 *
 * <p>对应表 {@code t_warehouse_product_outsource_trace}（V202610011000）。一个支持外购的果蔬产品
 * 关联多个果蔬原材料；果蔬月台外购入库时，这些原材料近 30 天出库过的地块就是「果蔬溯源码」候选。</p>
 *
 * <p>软删必须同时写 {@code del_flag='1'} 与 {@code del_unique=id}（见
 * {@link org.dromara.djs.warehouse.product.mapper.ProductOutsourceTraceMapper#softDeleteByProduct}），
 * 只靠 {@code @TableLogic} 删除不写 {@code del_unique}，同一对关系删掉再加回会撞唯一键。</p>
 *
 * @author djs
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("t_warehouse_product_outsource_trace")
public class ProductOutsourceTrace extends TenantEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId
    private Long id;

    /** 外购果蔬产品 FK → t_warehouse_product_info.id。 */
    private Long productId;

    /** 追溯关联的果蔬原材料 FK → t_warehouse_product_info.id。 */
    private Long materialProductId;

    @TableLogic
    private String delFlag;

    private Long delUnique;
}
