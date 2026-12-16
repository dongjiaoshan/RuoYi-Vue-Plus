package org.dromara.djs.warehouse.product.domain.vo;

import cn.idev.excel.annotation.ExcelIgnoreUnannotated;
import cn.idev.excel.annotation.ExcelProperty;
import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.common.excel.annotation.ExcelDictFormat;
import org.dromara.djs.common.excel.DictOrRawConvert;
import org.dromara.common.translation.annotation.Translation;
import org.dromara.common.translation.constant.TransConstant;
import org.dromara.djs.warehouse.product.domain.ProductInfo;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * 产品视图对象（WMS-MD-002）。
 *
 * <p>字典翻译走 admin 端 {@code <dict-tag>} 自渲染（ADR-0004 §2.3 范式），后端 VO 不主动 JOIN
 * {@code sys_dict_data}，保持瘦 VO。</p>
 *
 * @author djs
 * @since WMS-MD-002
 */
@Data
@ExcelIgnoreUnannotated
@AutoMapper(target = ProductInfo.class)
public class ProductInfoVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @ExcelProperty(value = "ID")
    private Long id;

    @ExcelProperty(value = "产品编码")
    private String productId;

    @ExcelProperty(value = "产品名称")
    private String productName;

    @ExcelProperty(value = "产品类型", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_product_type")
    private Integer productType;

    @ExcelProperty(value = "单位")
    private String productUnit;

    @ExcelProperty(value = "规格")
    private String productSpec;

    @ExcelProperty(value = "产品别名")
    private String productAlias;

    /**
     * 展示名（DENGBO-R16）：果蔬产品按「原材料作物是否有有效有机证书」解析（有证=产品名 / 无证=别名，别名空回落产品名），
     * 非果蔬=产品名。<b>仅当查询 {@code withDisplayName=true} 时填充</b>（下单选择器等展示端用），
     * 其余场景为 null（产品配置等读 {@code productName} 原始名，不受影响）。
     */
    private String displayName;

    @ExcelProperty(value = "归属类型", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_belong_type")
    private String belongType;

    @ExcelProperty(value = "外购类", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_buy_class")
    private String buyClass;

    @ExcelProperty(value = "缩略图")
    private String productThumb;

    @ExcelProperty(value = "原图")
    private String productImg;

    /** 主图 ossId（IMG-LIB-001 L1）。 */
    private String imageOssId;

    /** 图来源（IMG-LIB-001：0 自动 / 1 手动）。 */
    private Integer imageSource;

    /** 主图 public URL（IMG-LIB-001 resolver 4 层兜底回填）。 */
    private String imageUrl;

    @ExcelProperty(value = "产品属性", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_product_attr")
    private Integer productAttr;

    /**
     * 生产车间 CSV 多值（如 {@code "3,5"}）。导出时 {@link ExcelDictConvert} 按 {@code separator}
     * 逐值翻译再拼回（「肉品打包间,门店打包间」），无需自定义转换器。
     */
    @ExcelProperty(value = "生产车间", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_product_workshop")
    private String productWorkshop;

    @ExcelProperty(value = "存储库位")
    private String storeLocationId;

    /**
     * 存储仓库名称（service 层按 store_location_id 关联 location_info 回填；多库位逗号拼接）。
     */
    @ExcelProperty(value = "存储仓库")
    private String storeLocationName;

    @ExcelProperty(value = "状态", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "sys_normal_disable")
    private Integer productStatus;

    @ExcelProperty(value = "原材料 ID")
    private Long productMaterial;

    /**
     * 关联原材料产品名称（row31：详情「原材料产品」列；service 按 {@link #productMaterial} 回查 product_name 回填）。
     */
    private String productMaterialName;

    @ExcelProperty(value = "描述")
    private String productDesc;

    @ExcelProperty(value = "原料计算量")
    private BigDecimal materialNum;

    /** 销售价格（row191）：原材料对外出库单价，毛菜间出库「销售单价」的默认值来源。 */
    @ExcelProperty(value = "销售价格")
    private BigDecimal salePrice;

    @ExcelProperty(value = "是否发货", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_yes_no")
    private Integer isDelivery;

    @ExcelProperty(value = "供应商 ID")
    private Long supplierId;

    /**
     * 供应商名称（row81：商品配置列表「供应商」列；service 按 {@link #supplierId} 关联 t_md_supplier.supplier_name 批量回填）。
     */
    @ExcelProperty(value = "供应商")
    private String supplierName;

    @ExcelProperty(value = "是否可外购", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_yes_no")
    private Integer isBuyOut;

    /** 是否允许门店下单（1=是，0=否）。 */
    private Integer allowStoreOrder;

    @ExcelProperty(value = "是否允许门店下单")
    private String allowStoreOrderLabel;

    @ExcelProperty(value = "是否原材料外售", converter = DictOrRawConvert.class)
    @ExcelDictFormat(dictType = "djs_yes_no")
    private Integer isMaterialSold;

    /** 外购追溯码配置：关联的果蔬原材料产品 ID（V7 row100，仅详情接口回填；只含仍然有效的原材料）。 */
    private List<Long> outsourceTraceMaterialIds;

    /** 外购追溯码配置：关联的果蔬或干货原材料名称，顺序与 {@link #outsourceTraceMaterialIds} 一一对应（仅详情接口回填）。 */
    private List<String> outsourceTraceMaterialNames;

    @ExcelProperty(value = "备注")
    private String remark;

    @ExcelProperty(value = "创建时间")
    private Date createTime;

    /**
     * 更新时间。
     */
    @ExcelProperty(value = "更新时间")
    private Date updateTime;

    /**
     * 更新人 ID（{@code sys_user.user_id}），供 {@link Translation} 反射取数翻译成 updateByName。
     */
    private Long updateBy;

    /**
     * 更新人姓名（注解翻译，VO 序列化时填）。
     */
    @ExcelProperty(value = "更新人")
    @Translation(type = TransConstant.USER_ID_TO_NICKNAME, mapper = "updateBy")
    private String updateByName;

}
