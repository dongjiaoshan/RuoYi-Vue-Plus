package org.dromara.djs.warehouse.pack.service.impl;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.djs.common.encoder.BizCodeType;
import org.dromara.djs.common.encoder.IBizCodeGenerator;
import org.dromara.djs.warehouse.flow.domain.StockFlow;
import org.dromara.djs.warehouse.flow.mapper.StockFlowMapper;
import org.dromara.djs.warehouse.location.domain.LocationInfo;
import org.dromara.djs.warehouse.location.mapper.LocationInfoMapper;
import org.dromara.djs.warehouse.pack.domain.ProductProduction;
import org.dromara.djs.warehouse.pack.domain.bo.CeleryPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.DryPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.GiftPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.MarkDamageBo;
import org.dromara.djs.warehouse.pack.domain.bo.VegPackBo;
import org.dromara.djs.warehouse.pack.domain.bo.WhiteBarOutBo;
import org.dromara.djs.warehouse.pack.mapper.ProductProductionMapper;
import org.dromara.djs.warehouse.product.domain.ProductInfo;
import org.dromara.djs.warehouse.product.domain.ProductInhouse;
import org.dromara.djs.warehouse.product.mapper.ProductInfoMapper;
import org.dromara.djs.warehouse.product.mapper.ProductInhouseMapper;
import org.dromara.djs.warehouse.stock.domain.LocationStock;
import org.dromara.djs.warehouse.stock.mapper.LocationStockMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProductProductionServiceImpl} 单测（WMS-PACK-001）。
 *
 * <p>覆盖 4 业态打包跨表事务核心场景：</p>
 * <ol>
 *   <li>vegPack happy：来源 inhouse 存在 + 目标 product 是发货品 → INSERT production + stock_flow + location_stock += + softDelete inhouse</li>
 *   <li>vegPack 来源不存在 → 抛 + 不动 production</li>
 *   <li>vegPack 目标产品非发货品 → 抛 + 不动 production</li>
 *   <li>giftPack happy：礼盒为独立成品 → 只产出 N 盒 production + 扣门店礼盒需求，不查/不消耗组件</li>
 *   <li>giftPack 产品非礼盒类型 → 抛</li>
 *   <li>dryPack happy：写 produce_no H 前缀 + 自定义单位</li>
 *   <li>celeryPack happy：自动写 productSpec='按重量'</li>
 *   <li>produceNo 委托 IBizCodeGenerator PRODUCE_NO（按 belong_type 传业态前缀）</li>
 * </ol>
 *
 * @author djs
 * @since WMS-PACK-001
 */
@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ProductProductionServiceImpl 单元测试")
class ProductProductionServiceImplTest {

    @Mock private ProductProductionMapper productionMapper;
    @Mock private ProductInhouseMapper inhouseMapper;
    @Mock private ProductInfoMapper productInfoMapper;
    @Mock private LocationInfoMapper locationInfoMapper;
    @Mock private LocationStockMapper locationStockMapper;
    @Mock private StockFlowMapper stockFlowMapper;
    @Mock private org.dromara.djs.common.store.mapper.StoreMapper storeMapper;
    @Mock private org.dromara.djs.plant.plot.mapper.PlotInfoMapper plotInfoMapper;
    @Mock private org.dromara.djs.warehouse.demand.mapper.DemandManageMapper demandManageMapper;
    @Mock private org.dromara.djs.warehouse.cross.mapper.BarInfoMapper barInfoMapper;
    @Mock private IBizCodeGenerator bizCodeGenerator;
    @Mock private org.dromara.djs.warehouse.trace.service.ITraceService traceService;
    @Mock private org.dromara.djs.warehouse.check.service.IStockCheckService stockCheckService;
    @Mock private org.dromara.djs.warehouse.loss.service.ILossFlowService lossFlowService;
    @Mock private org.dromara.djs.warehouse.cut.service.IPigCutRecordService pigCutService;

    private ProductProductionServiceImpl service;
    private MockedStatic<LoginHelper> loginHelperMock;

    @BeforeAll
    static void initMpEntityCache() {
        // MyBatis-Plus 单测 entity cache 预热（coder-mp-entity-cache-test）：
        // checkVegMaterialIfConfigured/deductPorkMaterialIfConfigured → sumProductStock 用
        // LambdaQueryWrapper<LocationStock>；listSourceForVeg/Dry 用 LambdaQueryWrapper<ProductInfo>/<ProductInhouse>。
        // 无 Spring 上下文时 TableInfoHelper 解析不到 lambda 列名 → 预热三类实体。
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "");
        assistant.setCurrentNamespace("test");
        TableInfoHelper.initTableInfo(assistant, LocationStock.class);
        TableInfoHelper.initTableInfo(assistant, ProductInfo.class);
        TableInfoHelper.initTableInfo(assistant, ProductInhouse.class);
        // V6 row115：产品明细 wrapper 用 ProductProduction 的 lambda 列名，不预热会抛 can not find lambda cache
        TableInfoHelper.initTableInfo(assistant, org.dromara.djs.warehouse.pack.domain.ProductProduction.class);
    }

    @BeforeEach
    void setup() {
        service = new ProductProductionServiceImpl(
            productionMapper, inhouseMapper, productInfoMapper,
            locationInfoMapper, locationStockMapper, stockFlowMapper, storeMapper, plotInfoMapper,
            demandManageMapper, barInfoMapper, bizCodeGenerator, traceService, stockCheckService);

        // lossFlowService / pigCutService 走 @Autowired @Lazy 字段注入（非构造器），单测用反射塞 mock
        try {
            java.lang.reflect.Field f = ProductProductionServiceImpl.class.getDeclaredField("lossFlowService");
            f.setAccessible(true);
            f.set(service, lossFlowService);
            java.lang.reflect.Field f2 = ProductProductionServiceImpl.class.getDeclaredField("pigCutService");
            f2.setAccessible(true);
            f2.set(service, pigCutService);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("注入 @Lazy 字段 mock 失败", e);
        }

        loginHelperMock = Mockito.mockStatic(LoginHelper.class);
        loginHelperMock.when(LoginHelper::getUserId).thenReturn(9001L);

        // BizCodeType.STOCK_FLOW_NO 默认 stub
        when(bizCodeGenerator.generate(eq(BizCodeType.STOCK_FLOW_NO), anyMap()))
            .thenReturn("F2606280001");

        // BizCodeType.PRODUCE_NO 默认 stub：全部打包/出库生码共用一个每日计数器
        // （daily_reset=1，前缀由 code rule 决定、ctx 不再传业态 prefix）
        when(bizCodeGenerator.generate(eq(BizCodeType.PRODUCE_NO), anyMap()))
            .thenReturn("P2606280001");

        // consumeInhouse 部分扣减（来源余量 > 打包实重 → deductWeightById 行锁扣减，非整行软删）默认成功
        when(inhouseMapper.deductWeightById(anyLong(), any())).thenReturn(1);
    }

    @AfterEach
    void tearDown() {
        loginHelperMock.close();
    }

    // ============================================================
    // veg pack
    // ============================================================

    private ProductInhouse sampleVegSource() {
        ProductInhouse i = new ProductInhouse();
        i.setId(70001L);
        i.setProductId(60001L);
        i.setProductName("毛菜·番茄");
        i.setProductType(1);
        i.setProductUnit("kg");
        i.setProductWeight(new BigDecimal("50.000"));
        i.setPlotId(50001L);
        // P1-2 跨域隔离：仓库打包/出库只认 source='warehouse' 的分割产
        i.setSource("warehouse");
        return i;
    }

    private ProductInfo sampleVegProduct() {
        ProductInfo p = new ProductInfo();
        p.setId(60010L);
        p.setProductId("PROD-VEG-TOMATO-01");
        p.setProductName("番茄·小盒装");
        p.setProductType(1);
        p.setProductUnit("kg");
        p.setProductSpec("500g/盒");
        p.setBelongType("vegetable");
        p.setIsDelivery(1);
        return p;
    }

    private LocationInfo sampleLocation() {
        LocationInfo l = new LocationInfo();
        l.setId(90001L);
        l.setLocationName("蔬菜鲜品库");
        return l;
    }

    private VegPackBo sampleVegBo() {
        VegPackBo bo = new VegPackBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductId(60010L);
        bo.setProductWeight(new BigDecimal("30.500"));
        bo.setLocationId(90001L);
        bo.setMaterialConsume(new BigDecimal("0.5"));
        bo.setRemark("e2e veg pack");
        // 需求 C：发货月台打包须选门店（打包即扣需求）；无未完成需求时 warn 跳过扣减
        bo.setStoreId(7L);
        return bo;
    }

    @Test
    @DisplayName("submitVegPack: happy → INSERT production + 消耗来源 inhouse；row42 不写入库流水/不动 location_stock")
    void testVegPack_Happy() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        when(productInfoMapper.selectById(60010L)).thenReturn(sampleVegProduct());
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ProductProduction p = inv.getArgument(0);
            p.setId(80001L);
            return 1;
        });

        Long id = service.submitVegPack(sampleVegBo());

        assertThat(id).isEqualTo(80001L);
        // 验证 production 字段
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper, times(1)).insert(cap.capture());
        ProductProduction saved = cap.getValue();
        assertThat(saved.getProductId()).isEqualTo(60010L);
        assertThat(saved.getProductName()).isEqualTo("番茄·小盒装");
        assertThat(saved.getProductWeight()).isEqualByComparingTo("30.500");
        assertThat(saved.getPlotId()).isEqualTo(50001L);
        assertThat(saved.getPackStatus()).isEqualTo("packed");
        assertThat(saved.getProduceNo()).isEqualTo("P2606280001"); // PRODUCE_NO 共用每日计数器
        assertThat(saved.getIsDeliveryCheck()).isEqualTo(0);
        // row42：生产产品不入库 → 不写入库流水、不动 location_stock
        verify(stockFlowMapper, never()).insert(any(StockFlow.class));
        verify(locationStockMapper, never()).addByProductLocation(any(), any(), any(), any());
        // 验证 inhouse 按实重部分扣减（来源 50 > 打包 30.5，非整行软删）
        verify(inhouseMapper, times(1)).deductWeightById(eq(70001L), any());
    }

    @Test
    @DisplayName("黄色胡萝卜与旧成品不能交叉打包，拒绝时不扣库或生成追溯")
    void testVegPack_RejectsYellowCarrotCrossBinding() {
        ProductInfo yellowMaterial = new ProductInfo();
        yellowMaterial.setId(60002L);
        yellowMaterial.setProductId("Y0309");
        ProductInhouse ordinary = sampleVegSource();
        ProductInfo finished = sampleVegProduct();
        finished.setProductMaterial(60002L);
        when(inhouseMapper.selectById(70001L)).thenReturn(ordinary);
        when(productInfoMapper.selectById(60010L)).thenReturn(finished);
        when(productInfoMapper.selectBatchIds(List.of(60001L, 60002L))).thenReturn(List.of(yellowMaterial));
        when(productInfoMapper.selectBatchIds(List.of(60002L, 60001L))).thenReturn(List.of(yellowMaterial));

        assertThatThrownBy(() -> service.submitVegPack(sampleVegBo()))
            .isInstanceOf(ServiceException.class).hasMessageContaining("黄色胡萝卜原料");

        ordinary.setProductId(60002L);
        finished.setProductMaterial(60001L);
        assertThatThrownBy(() -> service.submitVegPack(sampleVegBo()))
            .isInstanceOf(ServiceException.class).hasMessageContaining("黄色胡萝卜原料");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
        verify(inhouseMapper, never()).deductWeightById(anyLong(), any());
    }

    @Test
    @DisplayName("黄色胡萝卜按独立成品打包时，生产快照保留原料和实重")
    void testVegPack_YellowCarrotStoresMaterialSnapshot() {
        ProductInhouse source = sampleVegSource();
        source.setProductId(60002L);
        ProductInfo finished = sampleVegProduct();
        finished.setProductId("P0310");
        finished.setProductName("黄色胡萝卜500g");
        finished.setProductMaterial(60002L);
        finished.setMaterialNum(new BigDecimal("0.500"));
        when(inhouseMapper.selectById(70001L)).thenReturn(source);
        when(productInfoMapper.selectById(60010L)).thenReturn(finished);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(invocation -> {
            ProductProduction row = invocation.getArgument(0);
            row.setId(80001L);
            return 1;
        });
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.505"));
        assertThat(service.submitVegPack(bo)).isEqualTo(80001L);

        var captured = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper).insert(captured.capture());
        assertThat(captured.getValue().getMaterialId()).isEqualTo(60002L);
        assertThat(captured.getValue().getProductWeight()).isEqualByComparingTo("0.505");
        assertThat(captured.getValue().getPlotId()).isEqualTo(50001L);
    }

    @Test
    @DisplayName("submitVegPack: 无论实称重量 / material_num 为何，门店需求恒恰好扣 1 份")
    void testVegPack_DeductExactlyOneCopy_RegardlessOfWeightOrMaterialNum() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        ProductInfo p = sampleVegProduct();
        p.setMaterialNum(new BigDecimal("0.500"));
        when(productInfoMapper.selectById(60010L)).thenReturn(p);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80013L);
            return 1;
        });
        // 门店有未完成需求 → 打包即扣
        org.dromara.djs.warehouse.demand.domain.DemandManage demand =
            new org.dromara.djs.warehouse.demand.domain.DemandManage();
        demand.setId(50002L);
        demand.setDemandQuantity(new BigDecimal("3"));
        demand.setShippedCount(BigDecimal.ZERO);
        when(demandManageMapper.selectUncompletedDemands(eq(60010L), eq(7L))).thenReturn(java.util.List.of(demand));
        when(demandManageMapper.incrementShipped(eq(50002L), any(), any())).thenReturn(1);

        // 打包 0.55kg（=550g）
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.550"));
        bo.setAllowOverMeasure(true);
        service.submitVegPack(bo);

        // 铁令：扣减量恒 1 份（整数），不是 0.55
        ArgumentCaptor<BigDecimal> qtyCap = ArgumentCaptor.forClass(BigDecimal.class);
        verify(demandManageMapper, times(1)).incrementShipped(eq(50002L), any(), qtyCap.capture());
        assertThat(qtyCap.getValue()).isEqualByComparingTo("1");
    }

    /**
     * 打包称重用例的公共 stub：规则 0.500kg（放行区间 [0.500, 0.515]，低于 0.500 硬拒）+ 允许 INSERT。
     *
     * @param productionId INSERT 时回填的自增 id
     */
    private void stubVegPackWithMeasureRule(long productionId) {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        ProductInfo p = sampleVegProduct();
        p.setMaterialNum(new BigDecimal("0.500"));
        when(productInfoMapper.selectById(60010L)).thenReturn(p);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(productionId);
            return 1;
        });
    }

    /** 只 stub 到校验发生前（校验不通过时后续 mapper 都不该被碰）。规则 0.500kg。 */
    private void stubVegPackMeasureRuleOnly() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        ProductInfo p = sampleVegProduct();
        p.setMaterialNum(new BigDecimal("0.500"));
        when(productInfoMapper.selectById(60010L)).thenReturn(p);
    }

    @Test
    @DisplayName("submitVegPack: 实称恰等于规则重量（0.500/规则 0.500）→ 通过，production 照常 INSERT")
    void testVegPack_ExactlyRuleWeightAllowed() {
        stubVegPackWithMeasureRule(80014L);
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.500"));

        Long id = service.submitVegPack(bo);

        assertThat(id).isEqualTo(80014L);
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper, times(1)).insert(cap.capture());
        assertThat(cap.getValue().getProductWeight()).isEqualByComparingTo("0.500");
    }

    @Test
    @DisplayName("submitVegPack: 实称恰为允许上界 rule×1.03（0.515）→ 边界含入，直接通过")
    void testVegPack_ExactlyUpperToleranceBoundAllowed() {
        stubVegPackWithMeasureRule(80016L);
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.515"));

        assertThat(service.submitVegPack(bo)).isEqualTo(80016L);
        verify(productionMapper, times(1)).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: 实称低于规则重量（0.499 < 0.500）→ 硬拒，文案不带二次确认标识，不 INSERT")
    void testVegPack_BelowRuleRejected() {
        stubVegPackMeasureRuleOnly();
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.499"));

        assertThatThrownBy(() -> service.submitVegPack(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("低于打包规则")
            .hasMessageContaining("不能少于规则重量")
            .hasMessageContaining("0.499")
            .hasMessageContaining("0.5")
            // 关键：不带标识串 -> 前端不会弹「继续打包」，硬拒生效
            .hasMessageNotContaining("超出3%");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: 实称低于规则重量 + allowOverMeasure=true → 仍硬拒（确认绕不过下限），不 INSERT")
    void testVegPack_BelowRuleNotBypassableByConfirmation() {
        stubVegPackMeasureRuleOnly();
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.300"));
        bo.setAllowOverMeasure(true);

        assertThatThrownBy(() -> service.submitVegPack(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不能少于规则重量");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: 实称超出允许上界（0.516 > 0.515）且未确认 → 抛带标识的提示，不 INSERT")
    void testVegPack_OverToleranceRequiresConfirmation() {
        stubVegPackMeasureRuleOnly();
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.516"));

        assertThatThrownBy(() -> service.submitVegPack(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("超出3%");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: 超出上界但带 allowOverMeasure=true（二次确认）→ 放行 INSERT")
    void testVegPack_OverToleranceAllowedAfterConfirmation() {
        stubVegPackWithMeasureRule(80017L);
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.600"));
        bo.setAllowOverMeasure(true);

        assertThat(service.submitVegPack(bo)).isEqualTo(80017L);
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper, times(1)).insert(cap.capture());
        assertThat(cap.getValue().getProductWeight()).isEqualByComparingTo("0.600");
    }

    @Test
    @DisplayName("submitVegPack: 未配打包规则（material_num 空）→ 任意实称都不校验")
    void testVegPack_NoMeasureRuleSkipsValidation() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        when(productInfoMapper.selectById(60010L)).thenReturn(sampleVegProduct());
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80018L);
            return 1;
        });
        VegPackBo bo = sampleVegBo();
        bo.setProductWeight(new BigDecimal("0.010"));

        assertThat(service.submitVegPack(bo)).isEqualTo(80018L);
        verify(productionMapper, times(1)).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: 来源不存在 → 抛 + production 不 INSERT")
    void testVegPack_SourceMissing() {
        when(inhouseMapper.selectById(70001L)).thenReturn(null);

        assertThatThrownBy(() -> service.submitVegPack(sampleVegBo()))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("来源过程产品不存在");

        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: 目标产品 is_delivery!=1 → 抛")
    void testVegPack_NotDeliveryProduct() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        ProductInfo p = sampleVegProduct();
        p.setIsDelivery(0);
        when(productInfoMapper.selectById(60010L)).thenReturn(p);

        assertThatThrownBy(() -> service.submitVegPack(sampleVegBo()))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不是发货品");

        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: row42 生产产品不入库 → 全程不写 location_stock（无 UPDATE 增量、无兜底 INSERT）")
    void testVegPack_UpsertInsertsWhenNoStockRow() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        when(productInfoMapper.selectById(60010L)).thenReturn(sampleVegProduct());
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ProductProduction p = inv.getArgument(0);
            p.setId(80001L);
            return 1;
        });

        service.submitVegPack(sampleVegBo());

        // row42：打包成品直送发货月台，不进 location_stock（原 WMS-PACK-UPSERT-001 upsert 链路已随之移除）
        verify(locationStockMapper, never()).addByProductLocation(any(), any(), any(), any());
        verify(locationStockMapper, never()).insert(any(LocationStock.class));
    }

    // ============================================================
    // gift pack
    // ============================================================

    private ProductInfo sampleGiftProduct() {
        // 礼盒 = 自产（productType=1）+ belong_type=gift_box（djs_product_type 已废弃 3）
        ProductInfo p = new ProductInfo();
        p.setId(60100L);
        p.setProductId("PROD-GIFT-A-01");
        p.setProductName("精品礼盒 A");
        p.setProductType(1);
        p.setProductUnit("盒");
        p.setBelongType("gift_box");
        p.setIsDelivery(1);
        return p;
    }

    private GiftPackBo sampleGiftBo() {
        GiftPackBo bo = new GiftPackBo();
        bo.setGiftBoxProductId(60100L);
        bo.setPackBoxCount(5);
        bo.setLocationId(90100L);
        bo.setStoreId(7L);
        return bo;
    }

    @Test
    @DisplayName("submitGiftPack: 礼盒为独立成品 → 只产出 N 盒 production + 扣门店礼盒需求；不查/不消耗任何组件")
    void testGiftPack_Happy() {
        when(productInfoMapper.selectById(60100L)).thenReturn(sampleGiftProduct());
        when(locationInfoMapper.selectById(90100L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ProductProduction p = inv.getArgument(0);
            p.setId(80100L);
            return 1;
        });
        // 门店有未完成礼盒需求 → 打包即扣 shipped_count
        org.dromara.djs.warehouse.demand.domain.DemandManage demand =
            new org.dromara.djs.warehouse.demand.domain.DemandManage();
        demand.setId(50001L);
        // row53-BE 硬拦：剩余份数（demand_quantity − shipped_count）须 ≥ 本次打包 5 盒
        demand.setDemandQuantity(new BigDecimal("10"));
        demand.setShippedCount(BigDecimal.ZERO);
        when(demandManageMapper.selectUncompletedDemands(eq(60100L), eq(7L))).thenReturn(java.util.List.of(demand));
        // incrementShipped 带上界守卫：affected=1 = 守卫命中正常扣减（0 会被 service 判并发超打抛错）
        when(demandManageMapper.incrementShipped(eq(50001L), any(), any())).thenReturn(1);

        Long id = service.submitGiftPack(sampleGiftBo());

        assertThat(id).isEqualTo(80100L);
        // 不查/不消耗任何组件：无组件 production 软删、无组件库存扣减、无组件消耗流水
        verify(productionMapper, never()).deleteById(anyLong());
        verify(locationStockMapper, never()).deductByProductLocation(anyLong(), anyLong(), any(), anyLong());
        // 只产出 N 盒礼盒成品：1 行 production insert；row42 不写入库流水/不进 location_stock
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper, times(1)).insert(cap.capture());
        ProductProduction saved = cap.getValue();
        assertThat(saved.getProductId()).isEqualTo(60100L);
        assertThat(saved.getProductType()).isEqualTo(1); // 产出沿用礼盒源产品 type=1（djs_product_type 已废弃 3）
        assertThat(saved.getProductWeight()).isEqualByComparingTo("5"); // packBoxCount=5 盒
        assertThat(saved.getProduceQuantity()).isEqualByComparingTo("5");
        // R161：礼盒一条记录抵 5 盒需求 —— 到店量按本列求和，写死 1 会把「5 盒全额送到」算成 1/5 部分到店
        assertThat(saved.getDemandDeductQty()).isEqualByComparingTo("5");
        assertThat(saved.getProductUnit()).isEqualTo("盒");
        assertThat(saved.getPackStatus()).isEqualTo("packed");
        assertThat(saved.getProduceNo()).isNotBlank();
        // row42：生产产品不入库 → 无入库流水、不动 location_stock
        verify(stockFlowMapper, never()).insert(any(StockFlow.class));
        verify(locationStockMapper, never()).addByProductLocation(any(), any(), any(), any());
        // 扣门店礼盒需求（deductDemandOnPack）：按盒数累加 shipped_count
        verify(demandManageMapper, times(1)).incrementShipped(eq(50001L), any(), any());
    }

    @Test
    @DisplayName("submitGiftPack: 产品 belong_type != gift_box → 抛")
    void testGiftPack_NotGiftType() {
        ProductInfo p = sampleGiftProduct();
        p.setBelongType("pork"); // 非礼盒（belong_type != gift_box）
        when(productInfoMapper.selectById(60100L)).thenReturn(p);

        assertThatThrownBy(() -> service.submitGiftPack(sampleGiftBo()))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("产品不是礼盒类型");
    }

    // ============================================================
    // dry pack
    // ============================================================

    @Test
    @DisplayName("submitDryPack: happy → produceNo H 前缀 + 自定义单位")
    void testDryPack_Happy() {
        ProductInhouse src = sampleVegSource();
        src.setPlotId(null);
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        ProductInfo p = sampleVegProduct();
        p.setBelongType("dry_good");
        p.setProductName("干货·腊肉");
        p.setProductUnit("个");
        when(productInfoMapper.selectById(60010L)).thenReturn(p);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ProductProduction pp = inv.getArgument(0);
            pp.setId(80200L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        DryPackBo bo = new DryPackBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductId(60010L);
        bo.setProductWeight(new BigDecimal("12.000"));
        bo.setProductUnit("个");
        bo.setLocationId(90001L);
        bo.setStoreId(7L);

        Long id = service.submitDryPack(bo);

        assertThat(id).isEqualTo(80200L);
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper).insert(cap.capture());
        ProductProduction saved = cap.getValue();
        assertThat(saved.getProductUnit()).isEqualTo("个");
        // produce_no 全业态共用 PRODUCE_NO 每日计数器（前缀由 code rule 决定，非业态分桶）
        assertThat(saved.getProduceNo()).isEqualTo("P2606280001");
    }

    /** 肉品打包称重用例公共 stub：规则 0.500kg（放行区间 [0.500, 0.515]，低于 0.500 硬拒）。 */
    private DryPackBo stubPorkDryPackWithMeasureRule(String actualWeight) {
        ProductInhouse src = sampleVegSource();
        src.setPlotId(null);
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        ProductInfo p = sampleVegProduct();
        p.setBelongType("pork");
        p.setMaterialNum(new BigDecimal("0.500"));
        when(productInfoMapper.selectById(60010L)).thenReturn(p);
        DryPackBo bo = new DryPackBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductId(60010L);
        bo.setProductWeight(new BigDecimal(actualWeight));
        bo.setProductUnit("kg");
        bo.setLocationId(90001L);
        return bo;
    }

    private DryPackBo cutStorePack(String weight, boolean today) {
        var bo=stubPorkDryPackWithMeasureRule(weight); bo.setStoreId(7L); bo.setDeliverDest("platform");
        var src=sampleVegSource(); src.setPlotId(null); src.setMaterialId(60001L); src.setWhiteBarNo("HALF-1");
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        var product=sampleVegProduct(); product.setBelongType("pork"); product.setProductAttr(1); product.setProductStatus(0);
        product.setIsMaterialSold(1); product.setProductMaterial(60001L); product.setMaterialNum(new BigDecimal("0.500"));
        when(productInfoMapper.selectById(60010L)).thenReturn(product);
        var d=new org.dromara.djs.warehouse.demand.domain.DemandManage(); d.setId(77L); d.setStoreId(7L); d.setProductId(60010L);
        d.setDemandDate(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(today?0:1)); d.setDemandQuantity(new BigDecimal("0.500")); d.setShippedCount(BigDecimal.ZERO);
        when(demandManageMapper.selectUncompletedDemands(60010L,7L)).thenReturn(List.of(d)); return bo;
    }
    @Test void cutStoreKgCannotConfirmBelowCombinedRemainingDemand() {
        var bo=cutStorePack("0.600",true); bo.setAllowOverMeasure(true);
        var first=demandManageMapper.selectUncompletedDemands(60010L,7L).getFirst();
        var second=new org.dromara.djs.warehouse.demand.domain.DemandManage();
        second.setId(78L); second.setDemandDate(first.getDemandDate()); second.setDemandQuantity(new BigDecimal("0.500"));
        when(demandManageMapper.selectUncompletedDemands(60010L,7L)).thenReturn(List.of(first,second));
        assertThatThrownBy(() -> service.submitCutStorePack(bo)).hasMessageContaining("不能少于");
        verify(productionMapper,never()).insert(any(ProductProduction.class));
    }
    @Test void cutStoreKgUsesDemandInsteadOfLargerMaterialRule() {
        var bo=cutStorePack("0.510",true);
        productInfoMapper.selectById(60010L).setMaterialNum(new BigDecimal("10"));
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv->{((ProductProduction)inv.getArgument(0)).setId(801L);return 1;});
        when(demandManageMapper.incrementShipped(eq(77L),any(),any())).thenReturn(1);
        assertThat(service.submitCutStorePack(bo)).isEqualTo(801L);
    }

    @Test void cutStoreKgThreePercentBoundaryAndConfirmationAreDemandBased() {
        var bo=cutStorePack("0.515",true);
        productInfoMapper.selectById(60010L).setMaterialNum(new BigDecimal("0.100"));
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv->{((ProductProduction)inv.getArgument(0)).setId(801L);return 1;});
        when(demandManageMapper.incrementShipped(eq(77L),any(),any())).thenReturn(1);
        assertThat(service.submitCutStorePack(bo)).isEqualTo(801L);
        bo.setProductWeight(new BigDecimal("0.516"));
        assertThatThrownBy(() -> service.submitCutStorePack(bo)).hasMessageContaining("超出3%");
        bo.setAllowOverMeasure(true);
        assertThat(service.submitCutStorePack(bo)).isEqualTo(801L);
    }
    @Test void nonKgCutStoreKeepsSinglePortionMeasureRule() {
        var bo=cutStorePack("0.499",true); bo.setAllowOverMeasure(true);
        productInfoMapper.selectById(60010L).setProductUnit("份");
        demandManageMapper.selectUncompletedDemands(60010L,7L).getFirst().setDemandQuantity(new BigDecimal("20"));
        assertThatThrownBy(() -> service.submitCutStorePack(bo)).hasMessageContaining("打包规则").hasMessageContaining("不能少于");
        verify(productionMapper,never()).insert(any(ProductProduction.class));
    }

    @Test void cutStorePackAcceptsFutureDemandAndDeductsTheSameRow() {
        var bo=cutStorePack("0.510",false);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv->{((ProductProduction)inv.getArgument(0)).setId(801L);return 1;});
        when(demandManageMapper.incrementShipped(eq(77L),any(),any())).thenReturn(1);
        assertThat(service.submitCutStorePack(bo)).isEqualTo(801L);
        verify(demandManageMapper).incrementShipped(eq(77L),any(),eq(new BigDecimal("0.500")));
    }

    @Test void cutStoreKgDeductsTodayAndPartiallyPackedFutureDemandTogether() {
        var bo = cutStorePack("3.000", true);
        var today = demandManageMapper.selectUncompletedDemands(60010L, 7L).getFirst();
        today.setDemandQuantity(new BigDecimal("1.000"));
        var future = new org.dromara.djs.warehouse.demand.domain.DemandManage();
        future.setId(78L); future.setStoreId(7L); future.setProductId(60010L);
        future.setDemandDate(today.getDemandDate().plusDays(1));
        future.setDemandQuantity(new BigDecimal("3.000"));
        future.setShippedCount(new BigDecimal("1.000"));
        future.setDemandStatus("PARTIAL_SHIPPED");
        when(demandManageMapper.selectUncompletedDemands(60010L, 7L)).thenReturn(List.of(today, future));
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(801L); return 1;
        });
        when(demandManageMapper.incrementShipped(anyLong(), any(), any())).thenReturn(1);

        assertThat(service.submitCutStorePack(bo)).isEqualTo(801L);

        verify(demandManageMapper).incrementShipped(eq(77L), any(), eq(new BigDecimal("1.000")));
        verify(demandManageMapper).incrementShipped(eq(78L), any(), eq(new BigDecimal("2.000")));
        var saved = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper, times(2)).insert(saved.capture());
        assertThat(saved.getAllValues()).extracting(ProductProduction::getProductWeight)
            .containsExactly(new BigDecimal("1.000"), new BigDecimal("2.000"));
    }

    @Test void cutStorePackRejectsPastOnlyAndWrongMaterialBeforeWriting() {
        var bo=cutStorePack("0.510",false);
        demandManageMapper.selectUncompletedDemands(60010L,7L).getFirst().setDemandDate(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(1));
        assertThatThrownBy(() -> service.submitCutStorePack(bo)).hasMessageContaining("今日及以后");
        var invalid=cutStorePack("0.510",true); var p=productInfoMapper.selectById(60010L); p.setProductMaterial(999L);
        assertThatThrownBy(() -> service.submitCutStorePack(invalid)).hasMessageContaining("不支持");
        verify(productionMapper,never()).insert(any(ProductProduction.class));
    }
    @Test void cutStorePackConsumesExactSourceAndPreservesHalfTrace() {
        var bo=cutStorePack("0.510",true); when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv->{((ProductProduction)inv.getArgument(0)).setId(801L);return 1;});
        when(demandManageMapper.incrementShipped(eq(77L),any(),any())).thenReturn(1);
        assertThat(service.submitCutStorePack(bo)).isEqualTo(801L);
        var saved=ArgumentCaptor.forClass(ProductProduction.class); verify(productionMapper).insert(saved.capture());
        assertThat(saved.getValue().getWhiteBarNo()).isEqualTo("HALF-1");
        assertThat(saved.getValue().getMaterialId()).isEqualTo(60001L);
        verify(inhouseMapper).deductWeightById(70001L,new BigDecimal("0.510"));
        verify(inhouseMapper,never()).selectList(any());
    }
    @Test void cutStorePackUsesExistingMeasureWarningAndNeverAllowsShortWeightOverride() {
        var bo=cutStorePack("0.516",true);
        assertThatThrownBy(() -> service.submitCutStorePack(bo)).hasMessageContaining("超出3%");
        var shortWeight=cutStorePack("0.499",true); shortWeight.setAllowOverMeasure(true);
        assertThatThrownBy(() -> service.submitCutStorePack(shortWeight)).hasMessageContaining("不能少于");
        verify(productionMapper,never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitDryPack: 肉品实称超允许上界（0.560 > 0.515）且未确认 → fail-fast，文案带二次确认标识")
    void testDryPack_PorkOverToleranceRequiresConfirmation() {
        DryPackBo bo = stubPorkDryPackWithMeasureRule("0.560");

        assertThatThrownBy(() -> service.submitDryPack(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("超出3%");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitDryPack: 肉品实称低于规则重量（0.400 < 0.500）→ 硬拒，文案不带二次确认标识")
    void testDryPack_PorkBelowRuleRejected() {
        DryPackBo bo = stubPorkDryPackWithMeasureRule("0.400");

        assertThatThrownBy(() -> service.submitDryPack(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不能少于规则重量")
            .hasMessageNotContaining("超出3%");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitDryPack: 肉品实称在 [规则, 规则×1.03] 内（0.510）→ 直接通过")
    void testDryPack_PorkWithinToleranceAllowed() {
        DryPackBo bo = stubPorkDryPackWithMeasureRule("0.510");
        // KG 肉品打包必选门店（fulfillKgDemandOnPack）；无未完成需求时 warn 跳过扣减，不阻塞主链路
        bo.setStoreId(7L);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80210L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        assertThat(service.submitDryPack(bo)).isEqualTo(80210L);
        verify(productionMapper, times(1)).insert(any(ProductProduction.class));
    }

    // ============================================================
    // celery pack
    // ============================================================

    @Test
    @DisplayName("submitCeleryPack: happy → 自动写 productSpec='按重量' + G 前缀")
    void testCeleryPack_Happy() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        when(productInfoMapper.selectById(60010L)).thenReturn(sampleVegProduct());
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ProductProduction p = inv.getArgument(0);
            p.setId(80300L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        CeleryPackBo bo = new CeleryPackBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductId(60010L);
        bo.setProductWeight(new BigDecimal("20.500"));
        bo.setLocationId(90001L);
        bo.setStoreId(7L);

        Long id = service.submitCeleryPack(bo);

        assertThat(id).isEqualTo(80300L);
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper).insert(cap.capture());
        ProductProduction saved = cap.getValue();
        assertThat(saved.getProductSpec()).isEqualTo("按重量");
        // produce_no 全业态共用 PRODUCE_NO 每日计数器（前缀由 code rule 决定，非业态分桶）
        assertThat(saved.getProduceNo()).isEqualTo("P2606280001");
    }

    @Test
    @DisplayName("submitCeleryPack: 目标产品配了 material_num 且实称低于规则 → 硬拒（芹菜页与蔬菜页同一 SKU 集合，不能成为绕过口）")
    void testCeleryPack_BelowRuleRejected() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        ProductInfo p = sampleVegProduct();
        p.setMaterialNum(new BigDecimal("0.500"));
        when(productInfoMapper.selectById(60010L)).thenReturn(p);

        CeleryPackBo bo = new CeleryPackBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductId(60010L);
        bo.setProductWeight(new BigDecimal("0.400"));
        bo.setLocationId(90001L);
        bo.setStoreId(7L);

        assertThatThrownBy(() -> service.submitCeleryPack(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不能少于规则重量")
            .hasMessageNotContaining("超出3%");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitDryPack: 其他产品「打包量模式」packQuantity=1 时只落 1 条产出记录（本用例只钉这一点；「打包量模式不套重量规则」由 DryPackSplitAndMeasureTest.amountModeExcludedFromMeasureRule 钉，此处 fixture 的重量恰好等于规则、即便套上也会通过，断不住那条口径）")
    void testDryPack_AmountModeInsertsSingleRow() {
        ProductInhouse src = sampleVegSource();
        src.setPlotId(null);
        // 打包量模式的前提：原料按件计量（鸡蛋=枚），不是重量制
        src.setProductUnit("枚");
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        ProductInfo p = sampleVegProduct();
        p.setBelongType("dry_good");
        // 干货「30 枚/份」：份数模式提交的 productWeight 是份数×规格的件数，量纲不是 kg，
        // 若误套重量规则（30kg 下限）会被硬拒 → 该页彻底不能提交
        p.setMaterialNum(new BigDecimal("30.000"));
        p.setProductUnit("份");
        when(productInfoMapper.selectById(60010L)).thenReturn(p);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80211L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        DryPackBo bo = new DryPackBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductId(60010L);
        // 打包 1 份 = 消耗 30 枚（份数×规格），打包量回传 1
        bo.setProductWeight(new BigDecimal("30.000"));
        bo.setPackQuantity(BigDecimal.ONE);
        bo.setProductUnit("枚");
        bo.setLocationId(90001L);
        // 其他产品打包同样必选门店（fulfillDirectDemandOnPack 前置校验）；无未完成需求时 warn 跳过扣减
        bo.setStoreId(7L);

        assertThat(service.submitDryPack(bo)).isEqualTo(80211L);
        verify(productionMapper, times(1)).insert(any(ProductProduction.class));
    }

    // ============================================================
    // produceNo 生成委托 IBizCodeGenerator（PRODUCE_NO + 业态前缀）
    // ============================================================

    @Test
    @DisplayName("produceNo: 委托 IBizCodeGenerator PRODUCE_NO（全业态共用每日计数器，ctx 不传业态前缀）")
    void testProduceNo_DelegatesToBizCodeGenerator() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        when(productInfoMapper.selectById(60010L)).thenReturn(sampleVegProduct());
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ProductProduction p = inv.getArgument(0);
            p.setId(80999L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        Long id = service.submitVegPack(sampleVegBo());

        assertThat(id).isEqualTo(80999L);
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper).insert(cap.capture());
        // produceNo 由 generator 按 PRODUCE_NO 规则生成（daily_reset 共用计数器，前缀在 code rule 内）
        assertThat(cap.getValue().getProduceNo()).isEqualTo("P2606280001");
        // 校验确实走 PRODUCE_NO 规则（ctx 不再携带业态 prefix）
        verify(bizCodeGenerator).generate(eq(BizCodeType.PRODUCE_NO), eq(Map.of()));
    }

    // ============================================================
    // white_bar / pork out (WMS-WHITEBAR-SHIP-001)
    // ============================================================

    @Test void whiteBarStoreOptionsAreScopedToRawProductAndKeepSnowflakeStrings() {
        var left=new ProductInfo(); left.setId(101L); left.setProductName("左半扇"); left.setBelongType("white_bar"); left.setProductStatus(0);
        var right=new ProductInfo(); right.setId(102L); right.setProductName("右半扇"); right.setBelongType("white_bar"); right.setProductStatus(0);
        when(productInfoMapper.selectById(101L)).thenReturn(left); when(productInfoMapper.selectById(102L)).thenReturn(right);
        var demand=new org.dromara.djs.warehouse.pack.domain.vo.StoreDemandCopiesVo();
        demand.setStoreId(2104385571342807042L); demand.setStoreName("浦东店"); demand.setCopies(new BigDecimal("2.000"));
        when(demandManageMapper.selectWhiteBarStoreDemandCopies(101L)).thenReturn(List.of(demand));
        assertThat(service.listWhiteBarShipStores(101L)).hasSize(1);
        assertThat(service.listWhiteBarShipStores(101L).getFirst()).containsEntry("storeId","2104385571342807042").containsEntry("demandQty",new BigDecimal("2.000"));
        assertThat(service.listWhiteBarShipStores(102L)).isEmpty();
        assertThat(service.listWhiteBarShipStores(null)).isEmpty();
    }

    @Test void whiteBarShipRejectsStoreWithNoRemainingDemandForThisExactProduct() {
        var src=sampleVegSource(); when(inhouseMapper.selectById(70001L)).thenReturn(src);
        var product=sampleVegProduct(); product.setId(60001L); product.setBelongType("white_bar");
        product.setProductName("右半扇"); when(productInfoMapper.selectById(60001L)).thenReturn(product);
        when(storeMapper.selectById(9L)).thenReturn(new org.dromara.djs.common.store.domain.Store());
        var bo=new WhiteBarOutBo(); bo.setSourceInhouseId(70001L); bo.setStoreId(9L); bo.setProductWeight(new BigDecimal("12"));
        assertThatThrownBy(() -> service.submitWhiteBarOut(bo)).hasMessageContaining("该白条产品");
        verify(productionMapper,never()).insert(any(ProductProduction.class));
        verify(inhouseMapper,never()).deductWeightById(any(),any());
    }

    @Test
    @DisplayName("submitWhiteBarOut: happy 白条 inhouse → production B 前缀 + 不校验 is_delivery（白条 SKU is_delivery=0 仍出库）+ consumeInhouse")
    void testWhiteBarOut_Happy() {
        ProductInhouse src = sampleVegSource(); // id=70001, productId=60001
        src.setEarNo("010126050101");
        src.setLocationId(90001L);
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        ProductInfo wb = sampleVegProduct();
        wb.setId(60001L);
        wb.setBelongType("white_bar");
        wb.setProductName("白条·整只");
        wb.setIsDelivery(0); // 关键：白条整只 SKU is_delivery=0，出库发货不校验
        when(productInfoMapper.selectById(60001L)).thenReturn(wb);
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80500L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        WhiteBarOutBo bo = new WhiteBarOutBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductWeight(new BigDecimal("12.000"));
        bo.setStoreId(9L);
        when(storeMapper.selectById(9L)).thenReturn(new org.dromara.djs.common.store.domain.Store());

        var demand=new org.dromara.djs.warehouse.demand.domain.DemandManage();
        demand.setId(99L); demand.setDemandQuantity(BigDecimal.ONE); demand.setProductId(60001L); demand.setStoreId(9L);
        demand.setDemandDate(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(7));
        when(demandManageMapper.selectUncompletedWhiteBarDemands(60001L,9L)).thenReturn(List.of(demand));
        when(demandManageMapper.incrementShipped(eq(99L),any(),eq(BigDecimal.ONE))).thenReturn(1);
        Long id = service.submitWhiteBarOut(bo);

        assertThat(id).isEqualTo(80500L);
        ArgumentCaptor<ProductProduction> cap = ArgumentCaptor.forClass(ProductProduction.class);
        verify(productionMapper).insert(cap.capture());
        ProductProduction saved = cap.getValue();
        assertThat(saved.getProduceNo()).isEqualTo("P2606280001"); // PRODUCE_NO 共用计数器（非业态前缀分桶）
        assertThat(saved.getProductId()).isEqualTo(60001L); // 真实需求引用原材料 ID，保留该身份
        assertThat(saved.getDemandDeductQty()).isEqualByComparingTo("1");
        assertThat(saved.getStoreId()).isEqualTo(9L);
        assertThat(saved.getEarNo()).isEqualTo("010126050101");
        assertThat(saved.getProductWeight()).isEqualByComparingTo("12.000");
        verify(demandManageMapper).incrementShipped(eq(99L),any(),eq(BigDecimal.ONE));
        verify(demandManageMapper,never()).selectUncompletedDemands(60001L,9L);
        verify(pigCutService).insertOutRecord(eq("ship"), any(), eq(src), eq(bo.getProductWeight()), eq(9L), eq(99L), any(), any());
        // DENGBO row28：发货月台出库按「整条产出行」消耗软删（产出重 50 全额 → deleteById），
        // 差额(50−12)=预冷损耗由 lossFlowService 记，不留零头残行。
        // row60：整行用尽先经带条件的 deductWeightById 扣到 0 拿行锁（防并发两人同时"删成功"各自产出），再软删。
        verify(inhouseMapper, times(1)).deductWeightById(70001L, new BigDecimal("50.000"));
        verify(inhouseMapper, times(1)).deleteById(70001L);
    }

    @Test
    @DisplayName("D-0147 ③ 白条出库领用·发货月台：秤读数落白条出库流水；旧客户端为 NULL")
    void whiteBarOutStoresScaleReadingOnTheBarOutFlow() {
        ProductInhouse src = sampleVegSource();
        src.setLocationId(90001L);
        src.setWhiteBarNo("WB-1");
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        ProductInfo wb = sampleVegProduct();
        wb.setId(60001L);
        wb.setBelongType("white_bar");
        when(productInfoMapper.selectById(60001L)).thenReturn(wb);
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80500L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);
        when(storeMapper.selectById(9L)).thenReturn(new org.dromara.djs.common.store.domain.Store());
        var demand=new org.dromara.djs.warehouse.demand.domain.DemandManage();
        demand.setId(99L); demand.setDemandQuantity(BigDecimal.ONE); demand.setProductId(60001L); demand.setStoreId(9L);
        when(demandManageMapper.selectUncompletedWhiteBarDemands(60001L,9L)).thenReturn(List.of(demand));
        when(demandManageMapper.incrementShipped(eq(99L),any(),eq(BigDecimal.ONE))).thenReturn(1);

        WhiteBarOutBo bo = new WhiteBarOutBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductWeight(new BigDecimal("12.000"));
        bo.setGrossWeight(new BigDecimal("12.350"));
        bo.setTareWeight(new BigDecimal("0.350"));
        bo.setStoreId(9L);
        service.submitWhiteBarOut(bo);

        ArgumentCaptor<StockFlow> flows = ArgumentCaptor.forClass(StockFlow.class);
        verify(stockFlowMapper, org.mockito.Mockito.atLeastOnce()).insert(flows.capture());
        StockFlow out = flows.getAllValues().stream().filter(f -> "cut_out".equals(f.getFlowType())).findFirst().orElseThrow();
        assertThat(out.getChangeQuantity()).isEqualByComparingTo("12.000");
        assertThat(out.getGrossWeight()).isEqualByComparingTo("12.350");
        assertThat(out.getTareWeight()).isEqualByComparingTo("0.350");
    }

    @Test
    @DisplayName("D-0147 ③ 白条出库领用·仓库出库 / 发货月台：秤读数对不上或只传一个 → 拒绝，不写任何生产记录")
    void barOutRejectsScaleReadingThatDoesNotAddUp() {
        var wh = new org.dromara.djs.warehouse.pack.domain.bo.WarehouseOutBo();
        wh.setSourceInhouseId(70001L);
        wh.setProductWeight(new BigDecimal("12.000"));
        wh.setOutDest("kitchen");
        wh.setGrossWeight(new BigDecimal("12.500"));
        wh.setTareWeight(new BigDecimal("0.300"));
        assertThatThrownBy(() -> service.submitWarehouseOut(wh)).isInstanceOf(ServiceException.class).hasMessageContaining("不一致");
        WhiteBarOutBo ship = new WhiteBarOutBo();
        ship.setSourceInhouseId(70001L);
        ship.setProductWeight(new BigDecimal("12.000"));
        ship.setStoreId(9L);
        ship.setGrossWeight(new BigDecimal("12.000"));
        assertThatThrownBy(() -> service.submitWhiteBarOut(ship)).hasMessageContaining("同时提交");
        verify(inhouseMapper, never()).selectById(any());
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    // ============================================================
    // veg pack — product_material 库存校验（V4 果疏全流程 Part II）
    // ============================================================

    @Test
    @DisplayName("submitVegPack: 来源 inhouse 余量 < 打包实重 → 抛「来源待打包库存不足」+ production 不 INSERT（fail-fast，doc/14 §1）")
    void testVegPack_SourceInhouseInsufficient() {
        // 领用已把原材料从冷库转入 inhouse；打包的真正闸 = 来源 inhouse 余量（非冷库 location_stock）
        ProductInhouse src = sampleVegSource();
        src.setProductWeight(new BigDecimal("10.000")); // 来源余量 10 < 打包 30.5
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        when(productInfoMapper.selectById(60010L)).thenReturn(sampleVegProduct());

        assertThatThrownBy(() -> service.submitVegPack(sampleVegBo()))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("来源待打包库存不足");

        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    @Test
    @DisplayName("submitVegPack: 配 product_material 且原材料库存 >= 打包重量 → 通过（不扣减原材料，沿用 consumeInhouse）")
    void testVegPack_MaterialStockSufficient_NoExtraDeduct() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        ProductInfo p = sampleVegProduct();
        p.setProductMaterial(60001L);
        when(productInfoMapper.selectById(60010L)).thenReturn(p);
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        // 原材料库存 100kg >= 打包 30.5kg
        when(locationStockMapper.selectList(any())).thenReturn(List.of(stockRow(new BigDecimal("100.000"))));
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80011L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        Long id = service.submitVegPack(sampleVegBo());

        assertThat(id).isEqualTo(80011L);
        // 果蔬不扣原材料 location_stock：来源消耗走 consumeInhouse（按实重部分扣减），不调 deductByProductLocation
        verify(inhouseMapper, times(1)).deductWeightById(eq(70001L), any());
        verify(locationStockMapper, never()).deductByProductLocation(any(), any(), any(), any());
    }

    @Test
    @DisplayName("submitVegPack: 未配 product_material → 降级跳过校验，正常打包（向后兼容现有数据全 NULL）")
    void testVegPack_NoMaterialConfigured_Degrades() {
        when(inhouseMapper.selectById(70001L)).thenReturn(sampleVegSource());
        when(productInfoMapper.selectById(60010L)).thenReturn(sampleVegProduct()); // productMaterial=null
        when(locationInfoMapper.selectById(90001L)).thenReturn(sampleLocation());
        when(productionMapper.insert(any(ProductProduction.class))).thenAnswer(inv -> {
            ((ProductProduction) inv.getArgument(0)).setId(80012L);
            return 1;
        });
        when(locationStockMapper.addByProductLocation(any(), any(), any(), any())).thenReturn(1);
        when(inhouseMapper.deleteById(any())).thenReturn(1);

        Long id = service.submitVegPack(sampleVegBo());

        assertThat(id).isEqualTo(80012L);
        // 未配料 → 不查原材料库存（不调 selectList 做 sumProductStock）
        verify(locationStockMapper, never()).selectList(any());
    }

    // ============================================================
    // veg daily loss (V4 compute-on-read)
    // ============================================================

    @Test
    @DisplayName("queryVegDailyLoss: 公式 = 领用(pick_out) − 打包(pack_in) − 退回(return_in) − 饲喂(=0)")
    void testVegDailyLoss_Formula() {
        // 领用 = pick_out（物资领用出库）
        when(stockFlowMapper.sumVegFlowByTypeAndDate(eq("pick_out"), any()))
            .thenReturn(new BigDecimal("100.000"));
        // 打包 = pack_in（果蔬打包入库，submitVegPack 写）
        when(stockFlowMapper.sumVegFlowByTypeAndDate(eq("pack_in"), any()))
            .thenReturn(new BigDecimal("70.000"));
        // 退回 = return_in
        when(stockFlowMapper.sumVegFlowByTypeAndDate(eq("pick_return_in"), any()))
            .thenReturn(new BigDecimal("5.000"));
        // 饲喂：物资领用 V1 无果蔬饲喂操作 → service 端置 0，不查 mapper（故不 mock，校验 never 调用）

        org.dromara.djs.warehouse.pack.domain.vo.VegDailyLossVo vo = service.queryVegDailyLoss(null);

        assertThat(vo.getPickedWeight()).isEqualByComparingTo("100.000");
        assertThat(vo.getPackedWeight()).isEqualByComparingTo("70.000");
        assertThat(vo.getReturnedWeight()).isEqualByComparingTo("5.000");
        assertThat(vo.getFeedWeight()).isEqualByComparingTo("0");
        // 100 - 70 - 5 - 0 = 25
        assertThat(vo.getLossWeight()).isEqualByComparingTo("25.000");
        assertThat(vo.getStatDate()).isNotBlank();
        // 饲喂不查任何 flow_type（旧 veg_stock_in / pack_consume / loss 口径已弃用）
        verify(stockFlowMapper, never()).sumVegFlowByTypeAndDate(eq("loss"), any());
        verify(stockFlowMapper, never()).sumVegFlowByTypeAndDate(eq("veg_stock_in"), any());
        verify(stockFlowMapper, never()).sumVegFlowByTypeAndDate(eq("pack_consume"), any());
    }

    @Test
    @DisplayName("queryVegDailyLoss: 负损耗（打包 > 领用，录入未配齐）→ 归零")
    void testVegDailyLoss_NegativeClampedToZero() {
        when(stockFlowMapper.sumVegFlowByTypeAndDate(eq("pick_out"), any()))
            .thenReturn(new BigDecimal("10.000"));
        when(stockFlowMapper.sumVegFlowByTypeAndDate(eq("pack_in"), any()))
            .thenReturn(new BigDecimal("50.000"));
        when(stockFlowMapper.sumVegFlowByTypeAndDate(eq("pick_return_in"), any())).thenReturn(BigDecimal.ZERO);

        org.dromara.djs.warehouse.pack.domain.vo.VegDailyLossVo vo = service.queryVegDailyLoss(null);

        assertThat(vo.getLossWeight()).isEqualByComparingTo("0");
    }

    private LocationStock stockRow(BigDecimal stock) {
        LocationStock s = new LocationStock();
        s.setProductStock(stock);
        return s;
    }

    // ============================================================
    // listSourceForVeg (G8: belong_type='vegetable' + product_attr=2)
    // ============================================================

    @Test
    @DisplayName("listSourceForVeg: 解析 belong_type='vegetable' + product_attr=2 的 product_id 集 → inhouse WHERE product_id IN + 今天 + weight>0")
    void testListSourceForVeg_FiltersByVegAndAttrMaterial() {
        ProductInfo material = sampleVegProduct();
        material.setId(60001L);
        material.setProductAttr(2);
        when(productInfoMapper.selectList(any())).thenReturn(List.of(material));
        when(inhouseMapper.selectList(any())).thenReturn(List.of(sampleVegSource()));

        List<ProductInhouse> rows = service.listSourceForVeg();

        assertThat(rows).hasSize(1);
        // product_info 查询带 belong_type='vegetable' + product_attr=2 双条件（G8 守门）
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProductInfo>> piCap =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(productInfoMapper).selectList(piCap.capture());
        String piSql = piCap.getValue().getTargetSql();
        assertThat(piSql).contains("belong_type").contains("product_attr");
        // inhouse 查询带「今天」过滤（DATE(produce_date)=CURDATE()）+ product_weight
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProductInhouse>> ihCap =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(inhouseMapper).selectList(ihCap.capture());
        assertThat(ihCap.getValue().getTargetSql()).contains("CURDATE()").contains("product_weight");
    }

    @Test
    @DisplayName("listSourceForVeg: 无 vegetable 原料 product → 直接返空，不查 inhouse")
    void testListSourceForVeg_NoVegMaterialProduct_ReturnsEmpty() {
        when(productInfoMapper.selectList(any())).thenReturn(List.of());

        List<ProductInhouse> rows = service.listSourceForVeg();

        assertThat(rows).isEmpty();
        verify(inhouseMapper, never()).selectList(any());
    }

    // ============================================================
    // listSourceForDry (G5: belong_type IN(egg,dry_good,other) + product_attr=2 + 今天，去裸捞)
    // ============================================================

    @Test
    @DisplayName("listSourceForDry: 解析 belong_type∈{egg,dry_good,other} + product_attr=2 的 product_id 集 → inhouse WHERE product_id IN + 今天 + weight>0（不再裸捞全表）")
    void testListSourceForDry_FiltersByOtherBelongTypesAndAttrMaterial() {
        ProductInfo eggMaterial = sampleVegProduct();
        eggMaterial.setId(60050L);
        eggMaterial.setBelongType("egg");
        eggMaterial.setProductAttr(2);
        when(productInfoMapper.selectList(any())).thenReturn(List.of(eggMaterial));
        ProductInhouse src = sampleVegSource();
        src.setProductId(60050L);
        when(inhouseMapper.selectList(any())).thenReturn(List.of(src));

        List<ProductInhouse> rows = service.listSourceForDry();

        assertThat(rows).hasSize(1);
        // product_info 查询带业态白名单 IN + product_attr=2（G5：去裸捞，按白名单过滤）
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProductInfo>> piCap =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(productInfoMapper).selectList(piCap.capture());
        String piSql = piCap.getValue().getTargetSql();
        assertThat(piSql).contains("belong_type").contains("IN").contains("product_attr");
        // inhouse 查询按 product_id IN + 今天 + weight>0（不再裸捞）
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProductInhouse>> ihCap =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(inhouseMapper).selectList(ihCap.capture());
        String ihSql = ihCap.getValue().getTargetSql();
        assertThat(ihSql).contains("product_id").contains("CURDATE()").contains("product_weight");
    }

    @Test
    @DisplayName("listSourceForDry: 无 egg/dry_good/other 原料 product → 直接返空，不查 inhouse（去裸捞验证）")
    void testListSourceForDry_NoOtherMaterialProduct_ReturnsEmpty() {
        when(productInfoMapper.selectList(any())).thenReturn(List.of());

        List<ProductInhouse> rows = service.listSourceForDry();

        assertThat(rows).isEmpty();
        verify(inhouseMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("submitWhiteBarOut: 来源业态非 white_bar/pork → 抛 + production 不 INSERT")
    void testWhiteBarOut_NotWhiteBarOrPork() {
        ProductInhouse src = sampleVegSource();
        when(inhouseMapper.selectById(70001L)).thenReturn(src);
        ProductInfo veg = sampleVegProduct();
        veg.setId(60001L);
        veg.setBelongType("vegetable"); // 非白条/猪肉
        when(productInfoMapper.selectById(60001L)).thenReturn(veg);

        WhiteBarOutBo bo = new WhiteBarOutBo();
        bo.setSourceInhouseId(70001L);
        bo.setProductWeight(new BigDecimal("12.000"));

        assertThatThrownBy(() -> service.submitWhiteBarOut(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("出库发货仅限白条/猪肉");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
    }

    // ============================================================
    // damage marking guard (admin row99)
    // ============================================================

    @Test
    @DisplayName("markDamage: KG 生产产品禁止标损，且不更新损坏信息")
    void markDamageRejectsKgProduct() {
        ProductProduction production = new ProductProduction();
        production.setId(81001L);
        production.setProductName("小白菜");
        production.setProductUnit("KG");
        when(productionMapper.selectById(81001L)).thenReturn(production);

        MarkDamageBo bo = new MarkDamageBo();
        bo.setId(81001L);
        bo.setRemark("不应落库");

        assertThatThrownBy(() -> service.markDamage(bo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("KG")
            .hasMessageContaining("损坏");
        verify(productionMapper, never()).updateDamage(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("markDamage: 非 KG 生产产品允许标损")
    void markDamageAllowsNonKgProduct() {
        ProductProduction production = new ProductProduction();
        production.setId(81002L);
        production.setProductName("鸡蛋礼盒");
        production.setProductUnit("盒");
        when(productionMapper.selectById(81002L)).thenReturn(production);
        when(productionMapper.updateDamage(eq(81002L), any(), eq("破损"), any())).thenReturn(1);

        MarkDamageBo bo = new MarkDamageBo();
        bo.setId(81002L);
        bo.setRemark("破损");

        service.markDamage(bo);

        verify(productionMapper).updateDamage(eq(81002L), any(), eq("破损"), any());
    }

    @Test
    @DisplayName("markDamage: 已确认到店的非白条 KG 生产产品允许标损，未到店拒绝")
    void markDamageAllowsArrivedKgFinishedProductOnly() {
        ProductProduction production = arrivedKgProduction();
        when(productionMapper.selectById(81003L)).thenReturn(production);
        var demand = arrivedKgDemand("vegetable");
        when(demandManageMapper.selectById(91003L)).thenReturn(demand);
        ProductInfo product = new ProductInfo();
        product.setId(71003L);
        product.setProductAttr(1);
        product.setBelongType("vegetable");
        when(productInfoMapper.selectById(71003L)).thenReturn(product);
        when(productionMapper.updateDamage(eq(81003L), any(), any(), any())).thenReturn(1);
        MarkDamageBo bo = new MarkDamageBo();
        bo.setId(81003L);

        service.markDamage(bo);
        verify(productionMapper).updateDamage(eq(81003L), any(), any(), any());

        demand.setReceivedTime(null);
        assertThatThrownBy(() -> service.markDamage(bo)).isInstanceOf(ServiceException.class).hasMessageContaining("到店");
        verify(productionMapper, times(1)).updateDamage(eq(81003L), any(), any(), any());
    }

    @Test
    @DisplayName("markDamage: 已到店白条和仓库自用 KG 仍拒绝，不通过状态放大范围")
    void markDamageStillRejectsWhiteBarAndWarehouseKg() {
        ProductProduction production = arrivedKgProduction();
        when(productionMapper.selectById(81003L)).thenReturn(production);
        when(demandManageMapper.selectById(91003L)).thenReturn(arrivedKgDemand("white_bar"));
        MarkDamageBo bo = new MarkDamageBo();
        bo.setId(81003L);

        assertThatThrownBy(() -> service.markDamage(bo)).isInstanceOf(ServiceException.class);

        production.setDeliverDest("warehouse_out");
        assertThatThrownBy(() -> service.markDamage(bo)).isInstanceOf(ServiceException.class);
        verify(productionMapper, never()).updateDamage(eq(81003L), any(), any(), any());
    }

    @Test
    @DisplayName("markDamage: 邮寄去向或邮寄方式不能借已到店门店需求开放 KG 标损")
    void markDamageRejectsMailedKgEvenWhenLinkedToArrivedStoreDemand() {
        ProductProduction production = arrivedKgProduction();
        when(productionMapper.selectById(81003L)).thenReturn(production);
        when(demandManageMapper.selectById(91003L)).thenReturn(arrivedKgDemand("vegetable"));
        ProductInfo product = new ProductInfo();
        product.setId(71003L);
        product.setProductAttr(1);
        product.setBelongType("vegetable");
        when(productInfoMapper.selectById(71003L)).thenReturn(product);
        when(productionMapper.updateDamage(eq(81003L), any(), any(), any())).thenReturn(1);
        MarkDamageBo bo = new MarkDamageBo();
        bo.setId(81003L);

        service.markDamage(bo);
        production.setDeliverDest("mail");
        assertThatThrownBy(() -> service.markDamage(bo)).isInstanceOf(ServiceException.class);
        production.setDeliverDest("platform");
        production.setDeliverType(2);
        assertThatThrownBy(() -> service.markDamage(bo)).isInstanceOf(ServiceException.class);
        production.setDeliverDest("mail");
        assertThatThrownBy(() -> service.markDamage(bo)).isInstanceOf(ServiceException.class);
        verify(productionMapper, times(1)).updateDamage(eq(81003L), any(), any(), any());
    }

    private ProductProduction arrivedKgProduction() {
        ProductProduction production = new ProductProduction();
        production.setId(81003L);
        production.setProductId(71003L);
        production.setProductUnit("KG");
        production.setIsDeliveryCheck(1);
        production.setStoreId(51003L);
        production.setDemandId(91003L);
        production.setDeliverDest("platform");
        return production;
    }

    private org.dromara.djs.warehouse.demand.domain.DemandManage arrivedKgDemand(String type) {
        var demand = new org.dromara.djs.warehouse.demand.domain.DemandManage();
        demand.setId(91003L);
        demand.setStoreId(51003L);
        demand.setDemandType("store");
        demand.setProductType(type);
        demand.setReceivedTime(java.time.LocalDateTime.now());
        return demand;
    }

    // ============================================================
    // listMaterialStock（打包卡片「原材料实时库存」批量口径）
    // ============================================================

    private ProductInfo materialLinkedProduct(Long id, Long materialProductId) {
        ProductInfo p = new ProductInfo();
        p.setId(id);
        p.setProductMaterial(materialProductId);
        return p;
    }

    @Test
    @DisplayName("listMaterialStock: 一次 IN 查产品 + 一次 GROUP BY 查库存（不再逐个 selectById，N+1 已消除）")
    void listMaterialStockUsesBatchQueries() {
        when(productInfoMapper.selectBatchIds(any())).thenReturn(List.of(
            materialLinkedProduct(60001L, 70001L),
            materialLinkedProduct(60002L, 70002L),
            // 未配 product_material 的成品不进 Map（前端展示 '—'）
            materialLinkedProduct(60003L, null)));
        // 70002 无库存行 → 不在 GROUP BY 结果里，按 BigDecimal.ZERO 兜底（与单条 sumProductStock 口径一致）
        when(locationStockMapper.selectMaps(any())).thenReturn(List.<Map<String, Object>>of(
            Map.<String, Object>of("productId", 70001L, "totalStock", new BigDecimal("12.500"))));

        Map<String, BigDecimal> result = service.listMaterialStock(List.of(60001L, 60002L, 60003L));

        assertThat(result).containsOnlyKeys("60001", "60002");
        assertThat(result.get("60001")).isEqualByComparingTo("12.500");
        assertThat(result.get("60002")).isEqualByComparingTo("0");
        verify(productInfoMapper, times(1)).selectBatchIds(any());
        verify(productInfoMapper, never()).selectById(anyLong());
        verify(locationStockMapper, times(1)).selectMaps(any());
    }

    @Test
    @DisplayName("listMaterialStock: 成品全部未配 product_material → 空 Map，且不查库存表")
    void listMaterialStockSkipsProductsWithoutMaterial() {
        when(productInfoMapper.selectBatchIds(any())).thenReturn(List.of(materialLinkedProduct(60001L, null)));

        assertThat(service.listMaterialStock(List.of(60001L))).isEmpty();
        verify(locationStockMapper, never()).selectMaps(any());
    }

    @Test
    @DisplayName("listMaterialStock: 多个成品共用同一原材料 → 各自都拿到同一库存合计")
    void listMaterialStockSharesSameMaterial() {
        when(productInfoMapper.selectBatchIds(any())).thenReturn(List.of(
            materialLinkedProduct(60001L, 70001L),
            materialLinkedProduct(60002L, 70001L)));
        when(locationStockMapper.selectMaps(any())).thenReturn(List.<Map<String, Object>>of(
            Map.<String, Object>of("productId", 70001L, "totalStock", new BigDecimal("8.000"))));

        Map<String, BigDecimal> result = service.listMaterialStock(List.of(60001L, 60002L));

        assertThat(result.get("60001")).isEqualByComparingTo("8.000");
        assertThat(result.get("60002")).isEqualByComparingTo("8.000");
        verify(locationStockMapper, times(1)).selectMaps(any());
    }

    @Test
    @DisplayName("V6 row115: 产品明细 excludeGiftDeliver 必须同时排掉 gift 与 warehouse_out（两处口径同源）")
    void queryItemPageList_excludeGiftDeliver_alsoExcludesWarehouseOut() {
        org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery q =
            new org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery();
        q.setDemandId(777L);
        q.setExcludeGiftDeliver(Boolean.TRUE);
        when(productionMapper.selectVoPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());

        service.queryItemPageList(q, new org.dromara.common.mybatis.core.page.PageQuery(1, 10));

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<org.dromara.djs.warehouse.pack.domain.ProductProduction>> captor =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(productionMapper).selectVoPage(any(), captor.capture());
        // getTargetSql() 触发 MP 生成 SQL，参数才会落进 paramNameValuePairs（懒填充）
        assertThat(captor.getValue().getTargetSql()).contains("deliver_dest");
        // 后台出库的货和礼盒组件一样，不履约门店直接需求 —— 明细里多出来就会比需求量多行
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains("gift", "warehouse_out");
    }

    @Test
    @DisplayName("row204: 需求「产品明细」按 demandId + is_delivery_check=1 锁定，不掺生产日期条件")
    void queryItemPageList_byDemandAndDeliveryChecked_ignoresProduceDate() {
        org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery q =
            new org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery();
        q.setDemandId(777L);
        q.setDeliveryChecked(Boolean.TRUE);
        when(productionMapper.selectVoPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());

        service.queryItemPageList(q, new org.dromara.common.mybatis.core.page.PageQuery(1, 10));

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<org.dromara.djs.warehouse.pack.domain.ProductProduction>> captor =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(productionMapper).selectVoPage(any(), captor.capture());
        String sql = captor.getValue().getTargetSql();

        assertThat(sql).contains("demand_id");
        // 与「到店量」的聚合条件逐字一致，否则「到店量 N」配不上明细里的行
        assertThat(sql).contains("is_delivery_check");
        // ⚠️ 生产日期不能进条件：产出记在**生产**当天、需求挂在**到店**那天，
        // 「今天生产明天到店」时按日期筛会一行都查不到（甲方 row204 复现的正是这个空明细）
        assertThat(sql).doesNotContain("produce_date");
        // 🔒 D-0048：到店量聚合（selectArrivedQuantityByDemandIds）没有 deliver_dest 过滤，
        // 明细这侧也一条都不许加 —— 多一道条件，明细行的抵扣量之和就对不上需求行的到店量
        // （线上实证：需求 2089615514926686209 到店量 100，带 excludeGiftDeliver 只剩 1 行 50）。
        assertThat(sql).doesNotContain("deliver_dest");
    }

    @Test
    @DisplayName("产品明细批量回填生产产品/原材料属性，缺主数据不伪造属性")
    void queryItemPageListFillsProductAttributes() {
        var finished = new org.dromara.djs.warehouse.pack.domain.vo.ProductProductionVo();
        finished.setProductId(771L);
        var material = new org.dromara.djs.warehouse.pack.domain.vo.ProductProductionVo();
        material.setProductId(772L);
        var missing = new org.dromara.djs.warehouse.pack.domain.vo.ProductProductionVo();
        missing.setProductId(773L);
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<org.dromara.djs.warehouse.pack.domain.vo.ProductProductionVo>();
        page.setRecords(List.of(finished, material, missing));
        when(productionMapper.selectVoPage(any(), any())).thenReturn(page);
        ProductInfo product = new ProductInfo();
        product.setId(771L);
        product.setProductAttr(1);
        ProductInfo raw = new ProductInfo();
        raw.setId(772L);
        raw.setProductAttr(2);
        when(productInfoMapper.selectList(any())).thenReturn(List.of(product, raw));

        var query = new org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery();
        query.setDemandId(999L);
        service.queryItemPageList(query, new org.dromara.common.mybatis.core.page.PageQuery(1, 10));

        assertThat(finished.getProductAttr()).isEqualTo(1);
        assertThat(material.getProductAttr()).isEqualTo(2);
        assertThat(missing.getProductAttr()).isNull();
        verify(productInfoMapper, times(1)).selectList(any());
    }

    @Test
    @DisplayName("row204: 门店损耗页仍按 demandId 全量下钻 —— 不置 deliveryChecked 就不加清点条件")
    void queryItemPageList_byDemandWithoutFlag_keepsAllProduction() {
        org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery q =
            new org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery();
        q.setDemandId(777L);
        when(productionMapper.selectVoPage(any(), any())).thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());

        service.queryItemPageList(q, new org.dromara.common.mybatis.core.page.PageQuery(1, 10));

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<org.dromara.djs.warehouse.pack.domain.ProductProduction>> captor =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(productionMapper).selectVoPage(any(), captor.capture());
        assertThat(captor.getValue().getTargetSql()).doesNotContain("is_delivery_check");
    }

    @Test
    @DisplayName("V7-R99/D-0230: 需求门店随主列表、导出、产品明细下钻一起下传")
    void demandStoreFilterReachesGroupListExportAndItems() {
        var group = new org.dromara.djs.warehouse.pack.domain.vo.ProductProductionGroupVo();
        group.setProductId(771L);
        when(productionMapper.selectProductionGroupList(any(), any(), any(), any(), any(), any(), any(), any(), eq(11L)))
            .thenReturn(List.of(group));
        when(productionMapper.selectVoPage(any(), any()))
            .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        var query = new org.dromara.djs.warehouse.pack.domain.query.ProductProductionQuery();
        query.setStoreId(11L);

        // 主列表分页与导出（controller 走 queryGroupList）拿到的是同一份门店过滤结果
        var page = service.queryGroupPageList(query, new org.dromara.common.mybatis.core.page.PageQuery(10, 1));
        assertThat(page.getRows()).containsExactly(group);
        assertThat(service.queryGroupList(query)).containsExactly(group);
        verify(productionMapper, times(2))
            .selectProductionGroupList(any(), any(), any(), any(), any(), any(), any(), any(), eq(11L));

        // 「查看」下钻同一批次时只列这家店的件
        query.setProductId(771L);
        query.setProduceDate(new java.util.Date());
        service.queryItemPageList(query, new org.dromara.common.mybatis.core.page.PageQuery(10, 1));
        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ProductProduction>> captor =
            ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(productionMapper).selectVoPage(any(), captor.capture());
        assertThat(captor.getValue().getTargetSql()).contains("store_id = ?");
        assertThat(captor.getValue().getParamNameValuePairs()).containsValue(11L);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void whiteBarOutLocksPigThenRereadsSourceBeforeAnyBusinessWrites(boolean warehouse) {
        ProductInhouse src = sampleVegSource(); src.setWhiteBarId(70001L);
        when(inhouseMapper.selectById(src.getId())).thenReturn(src);
        when(barInfoMapper.selectForUpdate(70001L)).thenReturn(new org.dromara.djs.warehouse.cross.domain.BarInfo());
        when(inhouseMapper.selectOne(any())).thenReturn(null); // Another transaction consumed this half before the lock.
        if (warehouse) {
            var bo = new org.dromara.djs.warehouse.pack.domain.bo.WarehouseOutBo(); bo.setSourceInhouseId(src.getId()); bo.setProductWeight(BigDecimal.ONE);
            assertThatThrownBy(() -> service.submitWarehouseOut(bo)).hasMessageContaining("已消耗或变更");
        } else {
            var bo = new WhiteBarOutBo(); bo.setSourceInhouseId(src.getId()); bo.setProductWeight(BigDecimal.ONE); bo.setStoreId(9L);
            assertThatThrownBy(() -> service.submitWhiteBarOut(bo)).hasMessageContaining("已消耗或变更");
        }
        var order = org.mockito.Mockito.inOrder(inhouseMapper, barInfoMapper);
        order.verify(inhouseMapper).selectById(src.getId());
        order.verify(barInfoMapper).selectForUpdate(70001L);
        var wrapper = ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        order.verify(inhouseMapper).selectOne(wrapper.capture());
        assertThat(wrapper.getValue().getSqlSegment()).contains("FOR UPDATE");
        verify(productionMapper, never()).insert(any(ProductProduction.class));
        verify(inhouseMapper, never()).deleteById(any());
    }

}
