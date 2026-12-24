package org.dromara.djs.warehouse.product.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.djs.warehouse.product.domain.ProductInfo;
import org.dromara.djs.warehouse.product.domain.ProductOutsourceTrace;

import java.util.List;

/**
 * 外购产品追溯码配置 Mapper（V7 row100）。
 *
 * <p>聚合 SQL 显式带 {@code tenant_id='1001'}（V1 单租户，与同模块其他 {@code @Select} 一致）。</p>
 *
 * @author djs
 */
public interface ProductOutsourceTraceMapper extends BaseMapperPlus<ProductOutsourceTrace, ProductOutsourceTrace> {

    /**
     * 某外购产品配置里<b>仍然有效</b>的自产果蔬或干货原材料。
     *
     * <p>原材料被删或改了类别后配置行还在，读侧过滤掉即可（删原料不加拦截）。停用状态不过滤。</p>
     *
     * @param productId 外购产品 id
     * @return 只带 {@code id} / {@code productName} 的原材料产品，按配置行先后
     */
    @Select("SELECT m.id AS id, m.product_name AS productName "
        + "  FROM t_warehouse_product_outsource_trace t "
        + "  JOIN t_warehouse_product_info m ON m.id = t.material_product_id AND m.tenant_id = '1001' "
        + "   AND m.del_flag = '0' AND m.product_type = 1 AND m.product_attr = 2 AND m.belong_type IN ('vegetable', 'dry_good') "
        + " WHERE t.tenant_id = '1001' AND t.del_flag = '0' AND t.product_id = #{productId} "
        + " ORDER BY t.id")
    List<ProductInfo> selectValidMaterials(@Param("productId") Long productId);

    /**
     * 软删某产品的全部配置行（{@code del_unique=id} 让同一对关系可以重新加回）。
     *
     * @return 受影响行数
     */
    @Update("UPDATE t_warehouse_product_outsource_trace "
        + "   SET del_flag = '1', del_unique = id, update_by = #{userId}, update_time = NOW() "
        + " WHERE product_id = #{productId} AND del_flag = '0' AND tenant_id = '1001'")
    int softDeleteByProduct(@Param("productId") Long productId, @Param("userId") Long userId);

}
