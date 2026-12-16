package org.dromara.djs.warehouse.product.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.djs.warehouse.common.QuantityUnitRule;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;

import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.djs.common.base.DjsBaseServiceImpl;
import org.dromara.djs.common.encoder.BizCodeType;
import org.dromara.djs.common.encoder.IBizCodeGenerator;
import org.dromara.djs.common.image.service.ImageUrlResolver;
import org.dromara.djs.common.supplier.domain.Supplier;
import org.dromara.djs.common.supplier.mapper.SupplierMapper;
import org.dromara.djs.common.util.I18nMessages;
import org.dromara.djs.warehouse.check.service.IStockCheckService;
import org.dromara.djs.warehouse.flow.domain.StockFlow;
import org.dromara.djs.warehouse.flow.mapper.StockFlowMapper;
import org.dromara.djs.warehouse.location.domain.LocationInfo;
import org.dromara.djs.warehouse.location.domain.vo.LocationPickerVo;
import org.dromara.djs.warehouse.location.mapper.LocationInfoMapper;
import org.dromara.djs.warehouse.product.domain.ProductInfo;
import org.dromara.djs.warehouse.product.domain.ProductOutsourceTrace;
import org.dromara.djs.warehouse.product.domain.bo.ProductStockInBo;
import org.dromara.djs.warehouse.product.domain.bo.ProductInfoBo;
import org.dromara.djs.warehouse.product.domain.query.ProductInfoQuery;
import org.dromara.djs.warehouse.product.domain.vo.ProductFlowRecordExportVo;
import org.dromara.djs.warehouse.product.domain.vo.ProductFlowRecordVo;
import org.dromara.djs.warehouse.product.domain.vo.ProductInfoVo;
import org.dromara.djs.warehouse.product.domain.vo.ProductProductionRecordVo;
import org.dromara.djs.warehouse.product.mapper.ProductInfoMapper;
import org.dromara.djs.warehouse.product.mapper.ProductOutsourceTraceMapper;
import org.dromara.djs.warehouse.product.service.IProductDisplayNameResolver;
import org.dromara.djs.warehouse.product.service.IProductInfoService;
import org.dromara.djs.warehouse.product.util.WorkshopMatcher;
import org.dromara.djs.warehouse.stock.domain.LocationStock;
import org.dromara.djs.warehouse.stock.mapper.LocationStockMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 产品 / 商品 Service 实现（WMS-MD-002）。
 *
 * <p>差异化处理（共表 2 形态）：</p>
 * <ul>
 *   <li>{@code productType=1 自产} → belongType 必填校验（礼盒 = 自产 + belongType=gift_box，由用户选产品类别确定）</li>
 *   <li>{@code productType=2 外购} → supplierId 必填校验（buyClass 客户字典空时可空）</li>
 * </ul>
 *
 * <p>软删走基类 {@link DjsBaseServiceImpl#softDelete}。</p>
 *
 * <p>{@code productId} 业务码 DB UNIQUE(tenant_id, product_id, del_unique) 兜底；
 * 重复时捕获 {@link DuplicateKeyException} 转译为 {@code product.code_duplicate}。</p>
 *
 * @author djs
 * @since WMS-MD-002
 */
@Slf4j
@Service
public class ProductInfoServiceImpl extends DjsBaseServiceImpl<ProductInfoMapper, ProductInfo> implements IProductInfoService {

    /** 礼盒归属类型固定值（belong_type）：礼盒 = 自产 + belongType=gift_box。 */
    private static final String BELONG_TYPE_GIFT_BOX = "gift_box";
    /** productType 两态（djs_product_type 已废弃 3 礼盒；礼盒 = 自产 + belongType=gift_box）。 */
    private static final int PRODUCT_TYPE_SELF = 1;
    private static final int PRODUCT_TYPE_PURCHASE = 2;
    /** 产品属性 {@code djs_product_attr}：2 = 原材料。 */
    private static final int PRODUCT_ATTR_FINISHED = 1;
    private static final int PRODUCT_ATTR_RAW = 2;
    /** 归属类型：果蔬产品（外购追溯码配置只开给果蔬类，V7 row100）。 */
    private static final Set<String> OUTSOURCE_TRACE_BELONG_TYPES = Set.of("vegetable", "dry_good");

    /** 出入库方向（stock_flow.inout_type CHAR(3)）。 */
    private static final String INOUT_IN = "IN";
    /** 产品入库 flow_type（djs_flow_type）。 */
    private static final String FLOW_TYPE_PURCHASE_IN = "purchase_in";

    private final ImageUrlResolver imageUrlResolver;
    private final LocationInfoMapper locationInfoMapper;
    private final StockFlowMapper stockFlowMapper;
    private final LocationStockMapper locationStockMapper;
    private final IBizCodeGenerator bizCodeGenerator;
    private final IStockCheckService stockCheckService;
    private final SupplierMapper supplierMapper;
    private final IProductDisplayNameResolver displayNameResolver;
    /** 外购追溯码配置关联表（V7 row100）。 */
    private final ProductOutsourceTraceMapper outsourceTraceMapper;

    public ProductInfoServiceImpl(ProductInfoMapper baseMapper,
                                  ImageUrlResolver imageUrlResolver,
                                  LocationInfoMapper locationInfoMapper,
                                  StockFlowMapper stockFlowMapper,
                                  LocationStockMapper locationStockMapper,
                                  IBizCodeGenerator bizCodeGenerator,
                                  IStockCheckService stockCheckService,
                                  SupplierMapper supplierMapper,
                                  IProductDisplayNameResolver displayNameResolver,
                                  ProductOutsourceTraceMapper outsourceTraceMapper) {
        super(baseMapper);
        this.imageUrlResolver = imageUrlResolver;
        this.locationInfoMapper = locationInfoMapper;
        this.stockFlowMapper = stockFlowMapper;
        this.locationStockMapper = locationStockMapper;
        this.bizCodeGenerator = bizCodeGenerator;
        this.stockCheckService = stockCheckService;
        this.supplierMapper = supplierMapper;
        this.displayNameResolver = displayNameResolver;
        this.outsourceTraceMapper = outsourceTraceMapper;
    }

    @Override
    public TableDataInfo<ProductInfoVo> queryPageList(ProductInfoQuery query, PageQuery pageQuery) {
        LambdaQueryWrapper<ProductInfo> wrapper = buildQueryWrapper(query);
        Page<ProductInfoVo> page = baseMapper.selectVoPage(pageQuery.build(), wrapper);
        fillImageUrls(page.getRecords());
        fillStoreLocationNames(page.getRecords());
        fillSupplierNames(page.getRecords());
        fillDisplayNames(page.getRecords(), query);
        return TableDataInfo.build(page);
    }

    @Override
    public List<ProductInfoVo> queryList(ProductInfoQuery query) {
        List<ProductInfoVo> list = baseMapper.selectVoList(buildQueryWrapper(query));
        fillImageUrls(list);
        fillStoreLocationNames(list);
        fillSupplierNames(list);
        fillDisplayNames(list, query);
        for (ProductInfoVo product : list) {
            String label = "-";
            if (!Integer.valueOf(PRODUCT_TYPE_PURCHASE).equals(product.getProductType())
                && Integer.valueOf(PRODUCT_ATTR_FINISHED).equals(product.getProductAttr())) {
                label = Integer.valueOf(1).equals(product.getAllowStoreOrder()) ? "是" : "否";
            }
            product.setAllowStoreOrderLabel(label);
        }
        return list;
    }

    /**
     * 批量回填展示名 {@code displayName}（DENGBO-R16，仅 {@code query.withDisplayName=true} 时）。
     *
     * <p>果蔬产品按「原材料作物是否有有效有机证书」解析（有证=产品名 / 无证=别名，别名空回落产品名），
     * 非果蔬=产品名；批量一次 IN 查询防 N+1，解析器内部异常一律兜底（不设即回落 {@code productName}）。
     * flag 未开 → 直接返回，产品配置等原有列表零额外查询、零影响。</p>
     */
    private void fillDisplayNames(List<ProductInfoVo> records, ProductInfoQuery query) {
        if (query == null || !Boolean.TRUE.equals(query.getWithDisplayName())
            || CollUtil.isEmpty(records) || displayNameResolver == null) {
            return;
        }
        List<Long> ids = records.stream().map(ProductInfoVo::getId).filter(Objects::nonNull).collect(Collectors.toList());
        Map<Long, String> nameMap = displayNameResolver.resolveDisplayNames(ids);
        for (ProductInfoVo vo : records) {
            String resolved = nameMap.get(vo.getId());
            vo.setDisplayName(StringUtils.isNotBlank(resolved) ? resolved : vo.getProductName());
        }
    }

    /**
     * 批量回填商品 imageUrl（禁 N+1）。取图优先「商品配置」表单上传的缩略图 product_thumb，
     * 缺失才退回历史 image_oss_id（COALESCE(product_thumb, image_oss_id)，与三端展示口径一致）。
     */
    private void fillImageUrls(List<ProductInfoVo> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        List<ImageUrlResolver.Item> items = new ArrayList<>(records.size());
        for (ProductInfoVo vo : records) {
            String ossId = StrUtil.isNotBlank(vo.getProductThumb()) ? vo.getProductThumb() : vo.getImageOssId();
            items.add(new ImageUrlResolver.Item(ossId, vo.getBelongType()));
        }
        List<String> urls = imageUrlResolver.resolveList(items);
        if (urls.size() != records.size()) {
            return;
        }
        for (int i = 0; i < records.size(); i++) {
            records.get(i).setImageUrl(urls.get(i));
        }
    }

    @Override
    public ProductInfoVo queryById(Long id) {
        ProductInfoVo vo = baseMapper.selectVoById(id);
        if (vo == null) {
            return null;
        }
        // row31：详情「原材料产品」展示关联原材料的产品名称（productMaterial 自引用 FK → product_info.id）
        if (vo.getProductMaterial() != null) {
            ProductInfo material = baseMapper.selectById(vo.getProductMaterial());
            if (material != null) {
                vo.setProductMaterialName(material.getProductName());
            }
        }
        fillOutsourceTrace(vo);
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int insertByBo(ProductInfoBo bo) {
        validateBoBeforeWrite(bo);
        checkProductNameUnique(bo, null);
        ProductInfo entity = toEntity(bo);
        if (entity == null) {
            throw new ServiceException("产品入参转换失败");
        }
        normalizeWorkshop(entity);
        applyDefaultsBeforeInsert(entity);
        // 外购追溯码配置：先校验再写主表
        List<Long> traceMaterialIds = isOutsourceTraceEligible(
            entity.getProductType(), entity.getIsBuyOut(), entity.getBelongType())
            ? validateOutsourceTraceMaterials(bo.getOutsourceTraceMaterialIds())
            : null;

        // 商品图只来自「商品配置」表单手动上传（product_thumb / image_oss_id）；上传了则标记手动
        if (StrUtil.isNotBlank(entity.getImageOssId())) {
            entity.setImageSource(1);
        }

        int rows;
        try {
            rows = baseMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            throw new ServiceException(I18nMessages.t("product.code_duplicate", bo.getProductId()));
        }
        if (traceMaterialIds != null) {
            replaceOutsourceTrace(entity.getId(), traceMaterialIds);
        }
        return rows;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int updateByBo(ProductInfoBo bo) {
        if (bo.getId() == null) {
            throw new ServiceException("产品 ID 不能为空");
        }
        ProductInfo exists = baseMapper.selectById(bo.getId());
        if (exists == null) {
            throw new ServiceException("产品不存在或已删除：" + bo.getId());
        }
        // 编辑路径下 productType + productId 双锁（拉回旧值）
        bo.setProductType(exists.getProductType());
        validateBoBeforeWrite(bo);
        checkProductNameUnique(bo, bo.getId());

        ProductInfo entity = toEntity(bo);
        if (entity == null) {
            throw new ServiceException("产品入参转换失败");
        }
        normalizeWorkshop(entity);
        // 编辑端点不允许改 productId / productType
        entity.setProductId(exists.getProductId());
        entity.setProductType(exists.getProductType());
        // 用户在编辑里改了图 → 标记手动（image_source=1）
        if (StrUtil.isNotBlank(entity.getImageOssId())
            && !entity.getImageOssId().equals(exists.getImageOssId())) {
            entity.setImageSource(1);
        }
        // 外购追溯码配置：按改完之后的生效值判定（BO 没传的字段沿用旧值），先校验再写主表
        boolean traceEligible = isOutsourceTraceEligible(
            exists.getProductType(),
            bo.getIsBuyOut() != null ? bo.getIsBuyOut() : exists.getIsBuyOut(),
            StrUtil.isNotBlank(bo.getBelongType()) ? bo.getBelongType() : exists.getBelongType());
        List<Long> traceMaterialIds = traceEligible
            ? validateOutsourceTraceMaterials(bo.getOutsourceTraceMaterialIds())
            : null;
        int rows = baseMapper.updateById(entity);
        if (!traceEligible) {
            // 关了「支持外购」或改了类别：配置随之清空
            outsourceTraceMapper.softDeleteByProduct(bo.getId(), currentUserIdSafe());
        } else if (traceMaterialIds != null) {
            replaceOutsourceTrace(bo.getId(), traceMaterialIds);
        }
        return rows;
    }

    @Override
    public int updateStatus(Long id, Integer status) {
        if (id == null) {
            throw new ServiceException("产品 ID 不能为空");
        }
        if (status == null) {
            throw new ServiceException("产品状态不能为空");
        }
        // 仅更新 product_status 单字段（updateById 默认非 null 才更新，updateBy/updateTime 由 MetaObjectHandler 自动填）
        ProductInfo entity = new ProductInfo();
        entity.setId(id);
        entity.setProductStatus(status);
        return baseMapper.updateById(entity);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteWithValidByIds(Collection<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            return 0;
        }
        // 删除前校验：每个产品都不能有非零库存 / 被作为原材料引用
        for (Long id : ids) {
            long activeStock = baseMapper.countActiveStockByProduct(id);
            if (activeStock > 0) {
                String name = lookupProductName(id);
                throw new ServiceException(I18nMessages.t("product.has_stock", name));
            }
            long referenced = baseMapper.countReferencedAsMaterial(id);
            if (referenced > 0) {
                String name = lookupProductName(id);
                throw new ServiceException(I18nMessages.t("product.referenced_as_material", name));
            }
        }
        int rows = softDelete(ids);
        Long userId = currentUserIdSafe();
        for (Long id : ids) {
            outsourceTraceMapper.softDeleteByProduct(id, userId);
        }
        return rows;
    }

    // ---------- 内部辅助 ----------

    /**
     * 能否配「外购追溯码配置」：自产 + 支持外购=是 + 类别为果蔬或干货。
     */
    private static boolean isOutsourceTraceEligible(Integer productType, Integer isBuyOut, String belongType) {
        return Integer.valueOf(PRODUCT_TYPE_SELF).equals(productType)
            && Integer.valueOf(1).equals(isBuyOut)
            && supportsOutsourceTrace(belongType);
    }

    private static boolean supportsOutsourceTrace(String belongType) {
        return belongType != null && OUTSOURCE_TRACE_BELONG_TYPES.contains(belongType);
    }

    /**
     * 校验追溯关联的原材料：每个都得是存在且未删的自产果蔬或干货原材料。
     *
     * @return 去重后的 ID 列表；入参为 {@code null}（本次不改配置）返回 {@code null}
     */
    private List<Long> validateOutsourceTraceMaterials(List<Long> materialIds) {
        if (materialIds == null) {
            return null;
        }
        List<Long> distinct = materialIds.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return distinct;
        }
        long valid = baseMapper.selectByIds(distinct).stream()
            .filter(p -> Integer.valueOf(PRODUCT_TYPE_SELF).equals(p.getProductType())
                && Integer.valueOf(PRODUCT_ATTR_RAW).equals(p.getProductAttr())
                && supportsOutsourceTrace(p.getBelongType()))
            .count();
        if (valid != distinct.size()) {
            throw new ServiceException("外购追溯码配置只能选择果蔬或干货类原材料产品，请刷新后重新选择", 400);
        }
        return distinct;
    }

    /**
     * 整体替换某产品的外购追溯码配置（空列表 = 清空）。
     */
    private void replaceOutsourceTrace(Long productId, List<Long> materialIds) {
        outsourceTraceMapper.softDeleteByProduct(productId, currentUserIdSafe());
        for (Long materialId : materialIds) {
            ProductOutsourceTrace row = new ProductOutsourceTrace();
            row.setProductId(productId);
            row.setMaterialProductId(materialId);
            outsourceTraceMapper.insert(row);
        }
    }

    /**
     * 详情回填外购追溯码配置（只含仍然有效的原材料）。
     */
    private void fillOutsourceTrace(ProductInfoVo vo) {
        List<ProductInfo> materials = outsourceTraceMapper.selectValidMaterials(vo.getId());
        vo.setOutsourceTraceMaterialIds(materials.stream().map(ProductInfo::getId).toList());
        vo.setOutsourceTraceMaterialNames(materials.stream().map(ProductInfo::getProductName).toList());
    }

    /**
     * BO → Entity 转换钩子；走 MapStruct-Plus，protected 便于单测覆盖。
     */
    protected ProductInfo toEntity(ProductInfoBo bo) {
        return MapstructUtils.convert(bo, ProductInfo.class);
    }

    /**
     * 归一化生产车间 CSV（去空格 / 去空段 / 去重），写入路径统一调用。
     *
     * <p>带空格的段会让 {@code FIND_IN_SET} 静默不命中（{@code FIND_IN_SET('5','3, 5')} = 0），
     * 产品会从燎毛 / 分割 / 门店打包的取数里凭空消失且不报错。放在 {@link #toEntity} 之外，
     * 是因为该钩子在单测里被整体 override，归一化藏在里面会测不到。</p>
     */
    private void normalizeWorkshop(ProductInfo entity) {
        entity.setProductWorkshop(WorkshopMatcher.normalize(entity.getProductWorkshop()));
    }

    /**
     * 「产品配置」同产品属性下产品名称唯一（V6-R159）。
     *
     * <p>甲方原文：「产品名称相同类型不能同名，如都是原材料时产品名称不能同名，都是生产产品时同样不能同名」。
     * 这里的「类型」= 产品属性 {@code product_attr}（字典 {@code djs_product_attr}：1 生产产品 / 2 原材料），
     * 不是 {@code product_type}（自产 / 外购）。所以判重键 = 产品名称 + 产品属性，属性不同则允许同名。</p>
     *
     * <h3>为什么只管自产（{@code productType=1}，即「产品配置」页）</h3>
     * 甲方这条填在「产品配置」下，而该页 {@code query_param} 锁的就是 {@code productType=1}。
     * 外购（「商品配置」页）现存 41 组同名不同规格的行——同一种蔬菜种子按 40 克 / 50 克 / 450 克分袋各建一条，
     * 是正常录入方式；一并拦会当场挡住他们加新规格。要不要对外购也开，等甲方明确表态再说。
     *
     * <h3>只拦新写入，不动存量</h3>
     * 不加 DB UNIQUE：staging 现存 80 组重名（含外购），加索引会直接建不上；
     * 且删存量产品会牵连库存与流水，属于「删数据」高风险动作，不自行决定。
     * 这里只在新增 / 编辑时挡住<b>新的</b>重名，存量原样保留。
     *
     * @param bo        待写入的产品
     * @param excludeId 编辑时排除自身 id（新增传 {@code null}）
     */
    private void checkProductNameUnique(ProductInfoBo bo, Long excludeId) {
        if (bo.getProductType() == null || bo.getProductType() != PRODUCT_TYPE_SELF) {
            return;
        }
        if (StrUtil.isBlank(bo.getProductName())) {
            return;
        }
        String name = bo.getProductName().trim();
        Integer attr = bo.getProductAttr();
        LambdaQueryWrapper<ProductInfo> wrapper = new LambdaQueryWrapper<ProductInfo>()
            .eq(ProductInfo::getProductType, PRODUCT_TYPE_SELF)
            .eq(ProductInfo::getProductName, name)
            // 属性为空的产品自成一档：两条都没填属性且同名，同样算重复
            .isNull(attr == null, ProductInfo::getProductAttr)
            .eq(attr != null, ProductInfo::getProductAttr, attr)
            .ne(excludeId != null, ProductInfo::getId, excludeId);
        if (baseMapper.exists(wrapper)) {
            throw new ServiceException(I18nMessages.t("product.name_duplicate", name));
        }
    }

    /**
     * 共表 3 形态差异化校验（写入路径前置）。
     */
    private void validateBoBeforeWrite(ProductInfoBo bo) {
        Integer type = bo.getProductType();
        if (type == null) {
            throw new ServiceException(I18nMessages.t("product.type.required"));
        }
        switch (type) {
            case PRODUCT_TYPE_SELF -> {
                if (StrUtil.isBlank(bo.getBelongType())) {
                    throw new ServiceException(I18nMessages.t("product.belong_type.required"));
                }
                // 礼盒（belongType=gift_box）= 独立成品，无组件清单/BOM，跳过生产产品规格必填。
                // 其余自产生产产品(product_attr=1) 必填规格（doc/14 §4；打包卡按规格展示，「按重量/散装」非空即合规）。
                if (!BELONG_TYPE_GIFT_BOX.equals(bo.getBelongType())
                    && bo.getProductAttr() != null && bo.getProductAttr() == 1
                    && StrUtil.isBlank(bo.getProductSpec())) {
                    throw new ServiceException(I18nMessages.t("product.spec.required"));
                }
            }
            case PRODUCT_TYPE_PURCHASE -> {
                if (bo.getSupplierId() == null) {
                    throw new ServiceException(I18nMessages.t("product.supplier.required"));
                }
            }
            default -> throw new ServiceException("不支持的产品类型：" + type);
        }
    }

    /**
     * 插入前默认值兜底：productStatus 默认 0（正常）；isDelivery 默认 1；isBuyOut 默认 0；isMaterialSold 默认 0。
     */
    private void applyDefaultsBeforeInsert(ProductInfo entity) {
        if (entity.getProductStatus() == null) {
            entity.setProductStatus(0);
        }
        if (entity.getIsDelivery() == null) {
            entity.setIsDelivery(1);
        }
        if (entity.getIsBuyOut() == null) {
            entity.setIsBuyOut(0);
        }
        if (entity.getAllowStoreOrder() == null) {
            entity.setAllowStoreOrder(1);
        }
        if (entity.getIsMaterialSold() == null) {
            entity.setIsMaterialSold(0);
        }
    }

    /**
     * 拉产品名称用于错误提示；查不到回退到 id 字符串。
     */
    private String lookupProductName(Long id) {
        ProductInfo p = baseMapper.selectById(id);
        return p != null && p.getProductName() != null ? p.getProductName() : String.valueOf(id);
    }

    private LambdaQueryWrapper<ProductInfo> buildQueryWrapper(ProductInfoQuery query) {
        LambdaQueryWrapper<ProductInfo> wrapper = new LambdaQueryWrapper<>();
        if (query == null) {
            // row22：产品配置列表按更新时间倒序（id 兜底，update_time 相同时稳定排序）
            return wrapper.orderByDesc(ProductInfo::getUpdateTime).orderByDesc(ProductInfo::getId);
        }
        boolean hasTypeSet = query.getProductTypes() != null && !query.getProductTypes().isEmpty();
        wrapper.eq(StringUtils.isNotBlank(query.getProductId()), ProductInfo::getProductId, query.getProductId())
            .like(StringUtils.isNotBlank(query.getProductName()), ProductInfo::getProductName, query.getProductName())
            // productTypes 集合优先（产品配置入口 {1}=自产含礼盒）；否则退回单值 productType
            .in(hasTypeSet, ProductInfo::getProductType, query.getProductTypes())
            .eq(!hasTypeSet && query.getProductType() != null, ProductInfo::getProductType, query.getProductType())
            .eq(StringUtils.isNotBlank(query.getBelongType()), ProductInfo::getBelongType, query.getBelongType())
            // belongTypes 集合（其他产品打包入口 {egg, dry_good, other}）落 belong_type IN (...)
            .in(CollUtil.isNotEmpty(query.getBelongTypes()), ProductInfo::getBelongType, query.getBelongTypes())
            .eq(StringUtils.isNotBlank(query.getBuyClass()), ProductInfo::getBuyClass, query.getBuyClass())
            // 是否支持外购（原型「是否支持外购」筛选项）
            .eq(query.getIsBuyOut() != null, ProductInfo::getIsBuyOut, query.getIsBuyOut())
            // 产品属性（打包目标成品 product_attr=1 / 原材料=2，取数逻辑 doc#13）
            .eq(query.getProductAttr() != null, ProductInfo::getProductAttr, query.getProductAttr())
            .and(query.getAllowStoreOrder() != null, w -> w
                .nested(finished -> finished.eq(ProductInfo::getProductAttr, PRODUCT_ATTR_FINISHED)
                    .eq(ProductInfo::getAllowStoreOrder, query.getAllowStoreOrder()))
                .or().ne(ProductInfo::getProductAttr, PRODUCT_ATTR_FINISHED)
                .or().isNull(ProductInfo::getProductAttr))
            .and(Boolean.TRUE.equals(query.getForStoreOrder()), w -> w
                .ne(ProductInfo::getProductAttr, PRODUCT_ATTR_FINISHED)
                .or().isNull(ProductInfo::getProductAttr)
                .or().eq(ProductInfo::getAllowStoreOrder, 1))
            // 关联原材料（自引用 FK → product_info.id 雪花 id）
            .eq(query.getProductMaterial() != null, ProductInfo::getProductMaterial, query.getProductMaterial())
            // 关联原材料集合（findings 步12：果蔬打包按「本次领用原料产品 ID」反查命中成品）
            .in(CollUtil.isNotEmpty(query.getProductMaterials()), ProductInfo::getProductMaterial, query.getProductMaterials())
            // 存储库位：R70 多选 storeLocationIds 落 IN（...）；否则退回单值 storeLocationId
            .in(CollUtil.isNotEmpty(query.getStoreLocationIds()), ProductInfo::getStoreLocationId, query.getStoreLocationIds())
            .eq(CollUtil.isEmpty(query.getStoreLocationIds()) && StringUtils.isNotBlank(query.getStoreLocationId()), ProductInfo::getStoreLocationId, query.getStoreLocationId())
            .eq(query.getProductStatus() != null, ProductInfo::getProductStatus, query.getProductStatus())
            .eq(query.getUpdateBy() != null, ProductInfo::getUpdateBy, query.getUpdateBy())
            .ge(query.getUpdateBeginTime() != null, ProductInfo::getUpdateTime, query.getUpdateBeginTime())
            .le(query.getUpdateEndTime() != null, ProductInfo::getUpdateTime, query.getUpdateEndTime());

        // 生产车间（CSV 多归属）：多选 productWorkshops 落 OR 连接的 FIND_IN_SET 组（命中任一即入选）；
        // 否则退回单值 productWorkshop。列是 CSV，禁 eq/in——'3,5' 既不等于 '3' 也不等于 '5'。
        if (CollUtil.isNotEmpty(query.getProductWorkshops())) {
            WorkshopMatcher.matchAny(wrapper, query.getProductWorkshops());
        } else {
            WorkshopMatcher.match(wrapper, query.getProductWorkshop());
        }

        // row22：产品配置列表按更新时间倒序（id 兜底，update_time 相同时稳定排序）
        return wrapper.orderByDesc(ProductInfo::getUpdateTime).orderByDesc(ProductInfo::getId);
    }

    /**
     * 批量回填 {@code storeLocationName}（store_location_id 逗号分隔 → location_info.location_name 逗号拼接，禁 N+1）。
     */
    private void fillStoreLocationNames(List<ProductInfoVo> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        // 收集全部库位 ID（逗号分隔展开 + 去重）
        List<Long> allLocIds = records.stream()
            .map(ProductInfoVo::getStoreLocationId)
            .filter(StringUtils::isNotBlank)
            .flatMap(s -> java.util.Arrays.stream(s.split(",")))
            .map(String::trim)
            .filter(StringUtils::isNotBlank)
            .map(s -> {
                try {
                    return Long.valueOf(s);
                } catch (NumberFormatException e) {
                    return null;
                }
            })
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        if (allLocIds.isEmpty()) {
            return;
        }
        List<LocationInfo> locations = locationInfoMapper.selectList(
            new LambdaQueryWrapper<LocationInfo>().in(LocationInfo::getId, allLocIds));
        Map<Long, String> nameMap = locations.stream()
            .collect(Collectors.toMap(LocationInfo::getId, LocationInfo::getLocationName, (a, b) -> a));
        for (ProductInfoVo vo : records) {
            if (StringUtils.isBlank(vo.getStoreLocationId())) {
                continue;
            }
            String names = java.util.Arrays.stream(vo.getStoreLocationId().split(","))
                .map(String::trim)
                .filter(StringUtils::isNotBlank)
                .map(s -> {
                    try {
                        return nameMap.get(Long.valueOf(s));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.joining(", "));
            vo.setStoreLocationName(StringUtils.isBlank(names) ? null : names);
        }
    }

    /**
     * 批量回填 {@code supplierName}（row81：商品配置列表「供应商」列；按 supplier_id 关联 t_md_supplier，禁 N+1）。
     * 商品的供应商来自商品主数据 {@code product_info.supplier_id}（外购商品建档时所选供应商）。
     */
    private void fillSupplierNames(List<ProductInfoVo> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        List<Long> supplierIds = records.stream()
            .map(ProductInfoVo::getSupplierId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        if (supplierIds.isEmpty()) {
            return;
        }
        List<Supplier> suppliers = supplierMapper.selectList(
            new LambdaQueryWrapper<Supplier>().in(Supplier::getId, supplierIds));
        Map<Long, String> nameMap = suppliers.stream()
            .collect(Collectors.toMap(Supplier::getId, Supplier::getSupplierName, (a, b) -> a));
        for (ProductInfoVo vo : records) {
            if (vo.getSupplierId() != null) {
                vo.setSupplierName(nameMap.get(vo.getSupplierId()));
            }
        }
    }

    @Override
    public List<ProductProductionRecordVo> queryProductionRecords(Long productId, Date produceDate, String produceType) {
        if (productId == null) {
            throw new ServiceException("产品 ID 不能为空");
        }
        String type = StringUtils.isBlank(produceType) ? null : produceType.trim();
        List<ProductProductionRecordVo> records =
            baseMapper.selectProductionRecords(productId, produceDate, type);
        // 标准计重 / 差异源表无独立列，留 NULL；若后续 schema 补 standard_weight，此处计算 diff = 生产重量 - 标准计重
        for (ProductProductionRecordVo r : records) {
            BigDecimal std = r.getStandardWeight();
            if (std != null && r.getProduceWeight() != null) {
                r.setDiffWeight(r.getProduceWeight().subtract(std));
            }
        }
        return records;
    }

    @Override
    public List<ProductFlowRecordVo> queryFlowRecords(Long productId, Date bizDateFrom, Date bizDateTo) {
        if (productId == null) {
            throw new ServiceException("产品 ID 不能为空");
        }
        return baseMapper.selectFlowRecords(productId, bizDateFrom, bizDateTo);
    }

    @Override
    public List<ProductFlowRecordExportVo> queryFlowRecordExportList(Long productId, Date bizDateFrom, Date bizDateTo) {
        return queryFlowRecords(productId, bizDateFrom, bizDateTo).stream().map(r -> {
            ProductFlowRecordExportVo e = new ProductFlowRecordExportVo();
            e.setBizDate(r.getBizDate());
            e.setBizTypeLabel(flowBizTypeLabel(r.getBizType()));
            e.setBizNumLabel(formatFlowQtyByUnit(r.getBizNum(), r.getBizUnit()));
            e.setBizUnit(r.getBizUnit());
            e.setSupplierName(r.getSupplierName());
            e.setOperatorName(r.getOperatorName());
            return e;
        }).toList();
    }

    /** 流水业务类型码 → 中文（与前端 ProductView bizTypeLabel 同口径；未知码原样透出便于排查）。 */
    private static String flowBizTypeLabel(String bizType) {
        if (bizType == null) {
            return "";
        }
        return switch (bizType) {
            case "in_stock" -> "入库";
            case "pick_out" -> "领用出库";
            case "backend_out" -> "后台出库";
            default -> bizType;
        };
    }

    /**
     * KG（含「公斤」）单位恒保留 3 位小数，其余单位去掉无意义尾零（与前端 formatQtyByUnit 同口径）。
     *
     * <p>非 KG 不做取整：单位里既有「瓶 / 袋 / 枚」这类离散计数，也有「吨 / 斤 / 升 / 亩」这类连续量，
     * 取整会把 2.5 吨 抹成 3 吨。去尾零已经能满足「别再显示 90.000 瓶」的诉求且不损失数据。</p>
     */
    private static String formatFlowQtyByUnit(BigDecimal qty, String unit) {
        if (qty == null) {
            return "";
        }
        String u = unit == null ? "" : unit.trim().toLowerCase();
        boolean kg = "kg".equals(u) || "公斤".equals(u);
        return kg
            ? qty.setScale(3, RoundingMode.HALF_UP).toPlainString()
            : qty.stripTrailingZeros().toPlainString();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long inbound(ProductStockInBo bo) {
        if (bo == null || bo.getProductId() == null || bo.getLocationId() == null
            || bo.getQuantity() == null || bo.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException("入库参数不合法");
        }
        ProductInfo product = baseMapper.selectById(bo.getProductId());
        if (product == null) {
            throw new ServiceException("产品不存在或已删除：" + bo.getProductId());
        }
        // 入库量小数位闸（V6-R141 第 3 条）：kg 类单位最多三位小数，非 kg 单位只能整数。
        // 闸放后端而不是只靠前端 el-input-number 的 precision —— 前端限制只是输入体验，
        // 直连接口照样能提交 0.5 瓶（row140 已经吃过「按钮藏了但接口没关」这个亏）。
        assertQuantityScale(bo.getQuantity(), product.getProductUnit());
        // 配置库位强制：商品/产品配了 store_location_id（逗号分隔多库位）时，
        // 只能入配置库位之一；前端已锁库位下拉，此处后端兜底防绕过（118.2 / 119.2）。
        enforceConfiguredLocation(product, bo.getLocationId());
        // 盘点锁：库位被盘点锁定时禁止入库（与其他写入路径一致）
        stockCheckService.assertLocationUnlocked(bo.getLocationId());
        Long userId = LoginHelper.getUserId();

        // 1. INSERT 入库流水（IN / purchase_in）
        StockFlow flow = new StockFlow();
        flow.setFlowNo(generateFlowNo(INOUT_IN));
        flow.setFlowDate(new Date());
        flow.setProductId(bo.getProductId());
        flow.setWarehouseId(bo.getLocationId());
        flow.setInoutType(INOUT_IN);
        flow.setFlowType(FLOW_TYPE_PURCHASE_IN);
        flow.setChangeNum(bo.getQuantity());
        flow.setChangeQuantity(bo.getQuantity());
        flow.setOperatorId(userId);
        flow.setRemark(bo.getRemark());
        // row34：外购商品（productType=2）入库落供应商到流水，商品「查看」业务流水按当次入库记录的 supplier 显示。
        // V6-R141：供应商改为按本次到货实际选择 —— bo 传了就用 bo 的（校验存在），没传回落商品配置快照。
        // 同一商品这次从张三进、下次从李四进是常态，锁死在配置上那一个不符合实际；
        // 这也正是「入库记录」页供应商列（V6-R139）能反映每笔真实来源的前提。
        if (Integer.valueOf(2).equals(product.getProductType())) {
            flow.setSupplierId(resolveInboundSupplierId(bo.getSupplierId(), product.getSupplierId()));
        }
        stockFlowMapper.insert(flow);

        // 2. UPDATE location_stock 加库存；无对应行 → 兜底 INSERT 新库存行
        int affected = locationStockMapper.addByProductLocation(bo.getLocationId(), bo.getProductId(), bo.getQuantity(), userId);
        if (affected == 0) {
            LocationStock stock = new LocationStock();
            stock.setLocationId(bo.getLocationId());
            stock.setProductId(bo.getProductId());
            stock.setProductName(product.getProductName());
            stock.setProductStock(bo.getQuantity());
            stock.setProductUnit(product.getProductUnit());
            stock.setIsEnd(0);
            stock.setOperatorId(userId);
            locationStockMapper.insert(stock);
        }

        // 路B 首次采购入库自配置：采购入库上下文 + 商品未配存储库位 → 回写本次库位为该商品存储库位
        if (Boolean.TRUE.equals(bo.getAutoConfigLocation()) && StringUtils.isBlank(product.getStoreLocationId())) {
            ProductInfo upd = new ProductInfo();
            upd.setId(product.getId());
            upd.setStoreLocationId(String.valueOf(bo.getLocationId()));
            baseMapper.updateById(upd);
        }
        return flow.getId();
    }

    /**
     * 配置库位约束校验：商品/产品在配置里设了 {@code store_location_id}
     * （逗号分隔，可多库位）时，入库 {@code locationId} 必须命中其中之一；
     * 否则抛 {@link ServiceException}。未配置库位的产品则不限制（任意库位可入）。
     *
     * @param product    入库产品
     * @param locationId 前端传入的入库库位 ID
     */
    private void enforceConfiguredLocation(ProductInfo product, Long locationId) {
        String configured = product.getStoreLocationId();
        if (StringUtils.isBlank(configured)) {
            return;
        }
        boolean matched = java.util.Arrays.stream(configured.split(","))
            .map(String::trim)
            .filter(StringUtils::isNotBlank)
            .map(s -> {
                try {
                    return Long.valueOf(s);
                } catch (NumberFormatException e) {
                    return null;
                }
            })
            .filter(Objects::nonNull)
            .anyMatch(id -> id.equals(locationId));
        if (!matched) {
            throw new ServiceException("该产品已配置专属存储库位，只能入库到配置库位");
        }
    }

    /**
     * 入库量小数位校验（V6-R141）：计数类单位必须整数，计量类单位最多三位小数。
     * 单位口径见 {@link QuantityUnitRule}（后端唯一一份名单，与前端 utils/weight.ts 对齐）。
     */
    private void assertQuantityScale(BigDecimal quantity, String productUnit) {
        if (quantity == null) {
            return;
        }
        int scale = quantity.stripTrailingZeros().scale();
        if (QuantityUnitRule.isCountingUnit(productUnit)) {
            if (scale > 0) {
                throw new ServiceException(
                    I18nMessages.t("product.inbound.quantity.scale_int",
                        StringUtils.blankToDefault(productUnit, "-")), 400);
            }
        } else if (scale > QuantityUnitRule.MAX_SCALE) {
            throw new ServiceException(I18nMessages.t("product.inbound.quantity.scale_kg"), 400);
        }
    }

    /**
     * 解析本次入库落到流水上的供应商（V6-R141）。
     *
     * <p>选了就用选的（校验供应商真实存在，防直连接口塞个不存在的 id 进流水，
     * 那样「入库记录」的供应商列会永远空着且查不出原因）；没选回落商品配置快照。</p>
     */
    private Long resolveInboundSupplierId(Long picked, Long configured) {
        if (picked == null) {
            return configured;
        }
        Supplier supplier = supplierMapper.selectById(picked);
        if (supplier == null) {
            throw new ServiceException(I18nMessages.t("product.inbound.supplier.not_found", String.valueOf(picked)), 400);
        }
        return picked;
    }

    @Override
    public List<LocationPickerVo> queryStoreLocations(Long productId, String locationType) {
        if (productId == null) {
            return Collections.emptyList();
        }
        ProductInfo product = baseMapper.selectById(productId);
        if (product == null || StringUtils.isBlank(product.getStoreLocationId())) {
            // 该产品未配置存储仓库 → 返回空，前端回落自由选库位
            return Collections.emptyList();
        }
        // store_location_id 逗号分隔库位 ID 列表（doc/11 §2.5；V2 改关联表）
        List<Long> locationIds = new ArrayList<>();
        for (String token : product.getStoreLocationId().split(",")) {
            String trimmed = token.trim();
            if (StringUtils.isNotBlank(trimmed)) {
                try {
                    locationIds.add(Long.valueOf(trimmed));
                } catch (NumberFormatException ignore) {
                    // 脏数据（非数字 ID）跳过，不拖垮整体取数
                }
            }
        }
        if (locationIds.isEmpty()) {
            return Collections.emptyList();
        }
        // 仅返启用库位（location_status=1），可选 locationType 过滤，保持配置顺序
        List<LocationInfo> rows = locationInfoMapper.selectList(
            new LambdaQueryWrapper<LocationInfo>()
                .in(LocationInfo::getId, locationIds)
                .eq(LocationInfo::getLocationStatus, 1)
                .eq(StringUtils.isNotBlank(locationType), LocationInfo::getLocationType, locationType));
        Map<Long, LocationInfo> rowMap = rows.stream()
            .collect(Collectors.toMap(LocationInfo::getId, l -> l, (a, b) -> a));
        List<LocationPickerVo> result = new ArrayList<>(locationIds.size());
        for (Long id : locationIds) {
            LocationInfo l = rowMap.get(id);
            if (l == null) {
                continue;
            }
            LocationPickerVo vo = new LocationPickerVo();
            vo.setId(l.getId());
            vo.setLocationCode(l.getLocationCode());
            vo.setLocationName(l.getLocationName());
            vo.setLocationType(l.getLocationType());
            result.add(vo);
        }
        return result;
    }

    /**
     * 生成流水号（复用 SYS-INFRA-004 BizCodeService；ioCode = IN/OT）。
     */
    private String generateFlowNo(String ioCode) {
        Map<String, Object> ctx = new HashMap<>(2);
        ctx.put("ioCode", ioCode);
        return bizCodeGenerator.generate(BizCodeType.STOCK_FLOW_NO, ctx);
    }

}
