package org.dromara.djs.warehouse.trace.pub.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.dromara.common.core.service.OssService;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.djs.breed.core.domain.Pig;
import org.dromara.djs.breed.core.domain.vo.PedigreeVo;
import org.dromara.djs.breed.core.mapper.PigMapper;
import org.dromara.djs.breed.core.service.ISowDetailService;
import org.dromara.djs.breed.event.growth.domain.PigGrowth;
import org.dromara.djs.breed.event.growth.mapper.PigGrowthMapper;
import org.dromara.djs.breed.event.slaughter.mapper.PigMarketingMapper;
import org.dromara.djs.breed.med.domain.Medicine;
import org.dromara.djs.breed.med.mapper.MedicineMapper;
import org.dromara.djs.breed.med.record.domain.MedRecord;
import org.dromara.djs.breed.med.record.mapper.MedRecordMapper;
import org.dromara.djs.common.store.domain.Store;
import org.dromara.djs.common.store.mapper.StoreMapper;
import org.dromara.djs.plant.crop.domain.CropInfo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.crop.mapper.CropProductMapper;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.farm.mapper.FarmRecordsMapper;
import org.dromara.djs.plant.farm.service.FarmCycleCalculator.Cycle;
import org.dromara.djs.plant.farm.service.FarmCycleService;
import org.dromara.djs.plant.organic.domain.CropOrganic;
import org.dromara.djs.plant.organic.mapper.CropOrganicMapper;
import org.dromara.djs.plant.organic.mapper.PlotOrganicMapper;
import org.dromara.djs.plant.plan.domain.PlantDetails;
import org.dromara.djs.plant.plan.mapper.PlantDetailsMapper;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.dromara.djs.plant.zone.domain.PlotZone;
import org.dromara.djs.plant.zone.mapper.PlotZoneMapper;
import org.dromara.djs.warehouse.pack.domain.ProductProduction;
import org.dromara.djs.warehouse.pack.mapper.ProductProductionMapper;
import org.dromara.djs.warehouse.product.domain.ProductInfo;
import org.dromara.djs.warehouse.product.mapper.ProductInfoMapper;
import org.dromara.djs.warehouse.product.mapper.VegDisplayNameMapper;
import org.dromara.djs.warehouse.trace.domain.TraceCode;
import org.dromara.djs.warehouse.trace.domain.TraceEvent;
import org.dromara.djs.warehouse.trace.mapper.TraceCodeMapper;
import org.dromara.djs.warehouse.trace.mapper.TraceEventMapper;
import org.dromara.djs.warehouse.trace.mapper.TraceFarmNameMapper;
import org.dromara.djs.warehouse.trace.pub.domain.vo.PublicTraceVo;
import org.dromara.djs.warehouse.trace.pub.mapper.TraceUserNameMapper;
import org.dromara.djs.warehouse.veg.domain.PlantingRecord;
import org.dromara.djs.warehouse.cut.domain.PigCutRecord;
import org.dromara.djs.warehouse.cut.mapper.PigCutRecordMapper;
import org.dromara.djs.warehouse.veg.mapper.PlantingRecordMapper;
import org.dromara.djs.warehouse.vegreceive.mapper.VegReceiveMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.dromara.djs.warehouse.flow.domain.StockFlow;
import org.mockito.ArgumentCaptor;

import java.util.Collection;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * {@link TracePublicServiceImpl} happy path 单测（TRC-PUB-API-001）。
 *
 * <p>覆盖：</p>
 * <ol>
 *   <li>pork 链路：codeType=pork，填 pig / growthRecords / medications / store；
 *       veg 专属（crop/plot/organicCerts）为 null；timeline 按 trace_time 升序；
 *       operatorId 翻译为姓名。</li>
 *   <li>veg 链路：codeType=veg，填 crop / plot / plotRecords / organicCerts；
 *       pork 专属（pig/growthRecords）为 null。</li>
 *   <li>追溯码不存在：返 null（controller 转友好响应）。</li>
 * </ol>
 *
 * <p>@SaIgnore 端无登录态：service 走 {@link TenantHelper#ignore}（mock 直执行 supplier）
 * + {@link RedisUtils} 缓存（mock 返 null 模拟未命中）。只读，无写方法。</p>
 *
 * @author djs
 * @since TRC-PUB-API-001
 */
@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TracePublicServiceImpl 单元测试")
class TracePublicServiceImplTest {

    @Mock private TraceCodeMapper traceCodeMapper;
    @Mock private TraceEventMapper traceEventMapper;
    @Mock private ProductInfoMapper productInfoMapper;
    @Mock private StoreMapper storeMapper;
    @Mock private TraceFarmNameMapper traceFarmNameMapper;
    @Mock private TraceUserNameMapper traceUserNameMapper;
    @Mock private org.dromara.djs.warehouse.trace.mapper.TracePageConfigMapper tracePageConfigMapper;
    @Mock private OssService ossService;
    @Mock private PigMapper pigMapper;
    @Mock private PigGrowthMapper pigGrowthMapper;
    @Mock private PigMarketingMapper pigMarketingMapper;
    @Mock private org.dromara.djs.warehouse.cross.mapper.PigReceptionMapper pigReceptionMapper;
    @Mock private MedRecordMapper medRecordMapper;
    @Mock private MedicineMapper medicineMapper;
    @Mock private ISowDetailService sowDetailService;
    @Mock private PlotInfoMapper plotInfoMapper;
    @Mock private PlotZoneMapper plotZoneMapper;
    @Mock private FarmRecordsMapper farmRecordsMapper;
    @Mock private FarmCycleService farmCycles;
    @Mock private CropOrganicMapper cropOrganicMapper;
    @Mock private PlotOrganicMapper plotOrganicMapper;
    @Mock private PlantDetailsMapper plantDetailsMapper;
    @Mock private CropInfoMapper cropInfoMapper;
    @Mock private CropProductMapper cropProductMapper;
    @Mock private VegReceiveMapper vegReceiveMapper;
    @Mock private PlantingRecordMapper plantingRecordMapper;
    @Mock private ProductProductionMapper productProductionMapper;
    @Mock private VegDisplayNameMapper vegDisplayNameMapper;
    @Mock private org.dromara.djs.warehouse.flow.mapper.StockFlowMapper stockFlowMapper;
    @Mock private PigCutRecordMapper pigCutRecordMapper;
    @Mock private org.dromara.common.core.service.DictService dictService;

    private TracePublicServiceImpl service;
    private MockedStatic<TenantHelper> tenantHelperMock;

    private static final String PORK_CODE = "T20260604PG000005";
    private static final String VEG_CODE = "T20260604VG000001";
    private static final Long PRODUCT_ID = 100000000000000105L;
    private static final Long PIG_ID = 2059482914806059010L;
    private static final Long PLOT_ID = 6001L;
    private static final Long ZONE_ID = 6101L;
    /** 生产领用发生在这个库位（D-0119 的键之一）。 */
    private static final Long PICK_LOCATION_ID = 9301000000000006L;

    /** 原材料作物产品 id（成品由它加工而来），采摘入库流水按它 + 领用库位 + 地块收窄。 */
    private static final Long MATERIAL_ID = 100000000000000341L;
    private static final Long STORE_ID = 5001L;
    private static final Long FARM_ID = 100L;
    private static final Long CROP_CERT_ID = 7001L;
    private static final String EAR_NO = "010126060004";

    /**
     * MyBatis-Plus 单测 entity cache 预热（skill coder-mp-entity-cache-test）：service 内
     * LambdaQueryWrapper method-reference 在 mock 路径下触发 TableInfoHelper.getTableInfo()
     * 解析 lambda 列名，必须先注册所有被 wrapper 引用的 entity（否则 can not find lambda cache）。
     */
    @BeforeAll
    static void initMpEntityCache() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(cfg, "");
        assistant.setCurrentNamespace("test");
        TableInfoHelper.initTableInfo(assistant, TraceCode.class);
        TableInfoHelper.initTableInfo(assistant, TraceEvent.class);
        TableInfoHelper.initTableInfo(assistant, Pig.class);
        TableInfoHelper.initTableInfo(assistant, PigGrowth.class);
        TableInfoHelper.initTableInfo(assistant, MedRecord.class);
        TableInfoHelper.initTableInfo(assistant, FarmRecords.class);
        TableInfoHelper.initTableInfo(assistant, PlantDetails.class);
        TableInfoHelper.initTableInfo(assistant, PlantingRecord.class);
        TableInfoHelper.initTableInfo(assistant, ProductProduction.class);
        TableInfoHelper.initTableInfo(assistant, PigCutRecord.class);
        // 现场码按部位名反查产品：断言 WHERE 谓词要 getTargetSql()，需先注册 ProductInfo 的 lambda cache
        TableInfoHelper.initTableInfo(assistant, ProductInfo.class);
        // 采摘节点按地块+原材料查采摘入库流水，同样走 lambda
        TableInfoHelper.initTableInfo(assistant, StockFlow.class);
    }

    @BeforeEach
    void setup() {
        service = traceService(farmCycles);
        tenantHelperMock = Mockito.mockStatic(TenantHelper.class);
        tenantHelperMock.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    private TracePublicServiceImpl traceService(FarmCycleService cycleService) {
        // RedisUtils 静态字段依赖 Spring，单测绕开缓存并执行真实聚合。
        TracePublicServiceImpl traceService = spy(new TracePublicServiceImpl(
            traceCodeMapper, traceEventMapper, productInfoMapper, storeMapper,
            traceFarmNameMapper, traceUserNameMapper, tracePageConfigMapper, ossService, dictService,
            pigMapper, pigGrowthMapper, pigMarketingMapper, pigReceptionMapper, medRecordMapper, medicineMapper, sowDetailService,
            plotInfoMapper, plotZoneMapper, farmRecordsMapper, cropOrganicMapper, plotOrganicMapper,
            plantDetailsMapper, cropInfoMapper,
            plantingRecordMapper, productProductionMapper, vegDisplayNameMapper, stockFlowMapper, cycleService,
            cropProductMapper, vegReceiveMapper));
        doReturn(null).when(traceService).readCache(anyString());
        doNothing().when(traceService).writeCache(anyString(), any());
        return traceService;
    }

    @AfterEach
    void tearDown() {
        tenantHelperMock.close();
    }

    // ============================ pork 链路 ============================

    @Test
    @DisplayName("猪肉与果蔬公开追溯返回对应门店的店长电话")
    void storePhonesFollowTheTraceStores() {
        for (String type : List.of("pork", "veg")) {
            Long storeId = "pork".equals(type) ? STORE_ID : STORE_ID + 1;
            String phone = "pork".equals(type) ? "13800138286" : "13800138294";
            TraceCode code = new TraceCode();
            code.setProduceCode("V6-R286-" + type);
            code.setCodeType(type);
            code.setStoreId(storeId);
            when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
            Store store = new Store();
            store.setId(storeId);
            store.setStoreName("对应" + type + "门店");
            store.setManagerPhone(phone);
            // 电话文本可独立编辑：不以人员关联存在与否覆盖这个门店配置。
            store.setManagerUserId(null);
            when(storeMapper.selectById(storeId)).thenReturn(store);

            PublicTraceVo vo = service.getByProduceCode(code.getProduceCode());
            var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(vo.getStore());
            assertThat(json.path("managerPhone").asText(null)).isEqualTo(phone);
        }
    }

    @Test
    @DisplayName("未配置门店店长电话时公开追溯不生成占位号码")
    void missingStorePhoneIsNotFabricated() {
        TraceCode code = new TraceCode();
        code.setProduceCode("V6-R286-EMPTY");
        code.setCodeType("veg");
        code.setStoreId(STORE_ID);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        Store store = new Store();
        store.setId(STORE_ID);
        store.setStoreName("无电话门店");
        when(storeMapper.selectById(STORE_ID)).thenReturn(store);

        PublicTraceVo vo = service.getByProduceCode(code.getProduceCode());
        var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(vo.getStore());
        assertThat(json.path("managerPhone").asText(null)).isNull();
    }

    @Test
    @DisplayName("pork 码：填 pig/growth/medications/store，veg 专属为 null，timeline 倒序，operator 翻译")
    void getByProduceCode_pork_happy() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setProductId(PRODUCT_ID);
        code.setPigEarNo(EAR_NO);
        code.setStoreId(STORE_ID);
        code.setFarmId(FARM_ID);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);

        ProductInfo product = new ProductInfo();
        product.setId(PRODUCT_ID);
        product.setProductName("猪肉·里脊");
        product.setProductSpec("500g/份");
        product.setProductDesc("散养黑猪精选里脊");
        product.setProductImg("9001");
        when(productInfoMapper.selectById(PRODUCT_ID)).thenReturn(product);
        when(ossService.selectUrlByIds("9001")).thenReturn("http://oss/img-9001.jpg");

        // 两条事件，mapper 倒序返回（最新在前）：ship(6/3) 在 marketing(6/1) 前。
        // 两条都取 row128 白名单内的节点——本例验的是倒序与操作人翻译，不该被白名单过滤掉。
        TraceEvent e1 = event("ship", LocalDateTime.of(2026, 6, 3, 10, 0), 9101L);
        TraceEvent e2 = event("marketing", LocalDateTime.of(2026, 6, 1, 8, 0), 9102L);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of(e1, e2));
        when(traceUserNameMapper.selectUserNames(anyList())).thenReturn(List.of(
            Map.of("userId", 9101L, "nickName", "张三"),
            Map.of("userId", 9102L, "nickName", "李四")));

        Pig pig = new Pig();
        pig.setId(PIG_ID);
        pig.setEarNo(EAR_NO);
        pig.setPigSex("M");
        pig.setPigBreedCode("black_pig");
        pig.setBirthDate(LocalDate.of(2025, 12, 1));
        when(pigMapper.selectOne(any(Wrapper.class))).thenReturn(pig);

        // 两条生长记录，mapper 倒序返回（最新在前）：4/1 在 3/1 前，取首条体重/首图
        PigGrowth gLatest = new PigGrowth();
        gLatest.setMeasureDate(LocalDate.of(2026, 4, 1));
        gLatest.setWeight(new BigDecimal("95.00"));
        gLatest.setBackfatThickness(new BigDecimal("13.0"));
        gLatest.setBarnName("1号栋舍");
        gLatest.setPhotoOssIds("9100");
        PigGrowth gOld = new PigGrowth();
        gOld.setMeasureDate(LocalDate.of(2026, 3, 1));
        gOld.setWeight(new BigDecimal("88.50"));
        gOld.setBackfatThickness(new BigDecimal("12.0"));
        gOld.setBarnName("1号栋舍");
        when(pigGrowthMapper.selectList(any(Wrapper.class))).thenReturn(List.of(gLatest, gOld));
        when(ossService.selectUrlByIds("9100")).thenReturn("http://oss/grow-9100.jpg");

        MedRecord med = new MedRecord();
        med.setUseDate(LocalDateTime.of(2026, 2, 1, 9, 0));
        med.setMedicineName("猪瘟疫苗");
        med.setMedicineType("vaccine");
        med.setMedicineReason("常规免疫");
        when(medRecordMapper.selectList(any(Wrapper.class))).thenReturn(List.of(med));

        Store store = new Store();
        store.setId(STORE_ID);
        store.setStoreName("东角山旗舰店");
        store.setAddress("上海市XX路1号");
        store.setManagerWechatOssId(9500L);
        when(storeMapper.selectById(STORE_ID)).thenReturn(store);
        when(ossService.selectUrlByIds("9500")).thenReturn("http://oss/wechat-9500.jpg");

        when(traceFarmNameMapper.selectFarmNames(anyList(), any()))
            .thenReturn(List.of(Map.of("id", FARM_ID, "farmName", "东角山农场")));

        // 谱系：复用 breed queryPedigree，返父母系
        PedigreeVo pedigree = new PedigreeVo();
        pedigree.setSireEarNo("S250001");
        pedigree.setSireBreed("杜洛克");
        pedigree.setSireAgeDays(600);
        pedigree.setSirePigId(PIG_ID + 1);
        Pig sire = new Pig();
        sire.setBirthDate(LocalDate.of(2024, 10, 1));
        when(pigMapper.selectById(PIG_ID + 1)).thenReturn(sire);
        pedigree.setDamEarNo("D250002");
        pedigree.setDamBreed("长白");
        pedigree.setDamAgeDays(720);
        pedigree.setDamPigId(PIG_ID + 2);
        Pig dam = new Pig();
        dam.setBirthDate(LocalDate.of(2024, 6, 1));
        when(pigMapper.selectById(PIG_ID + 2)).thenReturn(dam);
        pedigree.setDamParity(4);
        when(sowDetailService.queryPedigree(PIG_ID)).thenReturn(pedigree);

        PublicTraceVo vo = service.getByProduceCode(PORK_CODE);

        assertThat(vo).isNotNull();
        assertThat(vo.getCodeType()).isEqualTo("pork");
        // 通用产品块
        assertThat(vo.getProduct().getName()).isEqualTo("猪肉·里脊");
        assertThat(vo.getProduct().getDescription()).isEqualTo("散养黑猪精选里脊");
        assertThat(vo.getProduct().getImageUrl()).isEqualTo("http://oss/img-9001.jpg");
        assertThat(vo.getProduct().getProduceCode()).isEqualTo(PORK_CODE);
        // timeline 倒序 + 翻译（最新 ship 在前）
        assertThat(vo.getTimeline()).hasSize(2);
        assertThat(vo.getTimeline().get(0).getTraceContent()).isEqualTo("ship");
        assertThat(vo.getTimeline().get(0).getTraceTime()).isAfter(vo.getTimeline().get(1).getTraceTime());
        assertThat(vo.getTimeline().get(0).getOperatorName()).isEqualTo("张三");
        // pork 专属填充
        assertThat(vo.getPig()).isNotNull();
        assertThat(vo.getPig().getEarNo()).isEqualTo(EAR_NO);
        assertThat(vo.getPig().getSex()).isEqualTo("M");
        assertThat(vo.getPig().getBreed()).isEqualTo("black_pig");
        assertThat(vo.getPig().getBarnName()).isEqualTo("1号栋舍");
        assertThat(vo.getPig().getFarmName()).isEqualTo("东角山农场");
        // 体重/照片取最新一条生长记录（倒序后首条 = 4/1 那条）
        assertThat(vo.getPig().getWeight()).isEqualTo("95");
        assertThat(vo.getPig().getPhotoUrl()).isEqualTo("http://oss/grow-9100.jpg");
        assertThat(vo.getGrowthRecords()).hasSize(2);
        assertThat(vo.getGrowthRecords().get(0).getWeight()).isEqualTo("95");
        assertThat(vo.getMedications()).hasSize(1);
        assertThat(vo.getMedications().get(0).getName()).isEqualTo("猪瘟疫苗");
        assertThat(vo.getStore().getName()).isEqualTo("东角山旗舰店");
        // 店长微信二维码图（row165）：manager_wechat_oss_id 解析成可访问 URL
        assertThat(vo.getStore().getManagerWechatUrl()).isEqualTo("http://oss/wechat-9500.jpg");
        // 谱系块（复用 breed queryPedigree）
        assertThat(vo.getPedigree()).isNotNull();
        assertThat(vo.getPedigree().getSireEarNo()).isEqualTo("S250001");
        assertThat(vo.getPedigree().getSireBreed()).isEqualTo("杜洛克");
        assertThat(vo.getPedigree().getSireAgeDays()).isEqualTo(600);
        assertThat(vo.getPedigree().getDamEarNo()).isEqualTo("D250002");
        assertThat(vo.getPedigree().getDamParity()).isEqualTo(4);
        // veg 专属为 null
        assertThat(vo.getCrop()).isNull();
        assertThat(vo.getPlotCropHistory()).isNull();
        assertThat(vo.getPlot()).isNull();
        assertThat(vo.getOrganicCerts()).isNull();
        // 检疫 V1 缺口
        assertThat(vo.getQuarantine()).isNull();
    }

    @Test
    @DisplayName("pork 码 row61：时间轴重构成 7 节点（去白条入库/屠宰/排酸，补白条分割，倒序）")
    void getByProduceCode_pork_timelineRemodel() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setPigEarNo(EAR_NO);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);

        // 全量 9 事件（含要被剔除的 white_bar_in/slaughter/acid），mapper 倒序返回
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(new java.util.ArrayList<>(List.of(
            event("arrival", LocalDateTime.of(2026, 7, 22, 17, 0), null),
            event("ship", LocalDateTime.of(2026, 7, 22, 16, 30), null),
            event("in_stock", LocalDateTime.of(2026, 7, 22, 16, 0), null),
            event("acid", LocalDateTime.of(2026, 7, 21, 14, 30), null),
            event("slaughter", LocalDateTime.of(2026, 7, 21, 14, 0), null),
            event("white_bar_pick", LocalDateTime.of(2026, 7, 18, 11, 0), null),
            event("white_bar_in", LocalDateTime.of(2026, 7, 15, 22, 5), null),
            event("singe", LocalDateTime.of(2026, 7, 15, 22, 0), null),
            event("marketing", LocalDateTime.of(2026, 7, 15, 8, 0), null))));

        PublicTraceVo vo = service.getByProduceCode(PORK_CODE);

        assertThat(vo).isNotNull();
        // V6 row128：只留四节点、倒序（最新在上）。白条领用 / 白条分割 / 产品生产 / 白条入库 /
        // 屠宰 / 排酸 一律不外露 —— 白名单过滤，新增事件默认也不会自己冒出来。
        assertThat(vo.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent)
            .containsExactly("arrival", "ship", "singe", "marketing");
        for (int i = 1; i < vo.getTimeline().size(); i++) {
            assertThat(vo.getTimeline().get(i).getTraceTime())
                .isBeforeOrEqualTo(vo.getTimeline().get(i - 1).getTraceTime());
        }
    }

    @Test
    @DisplayName("生产半扇串码样本：只保留首次屠宰节点，运输到店时间和重量保持各自原值")
    void porkTimeline_collapsesHistoricalHalfSingeWithoutChangingDelivery() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setPigEarNo(EAR_NO);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        TraceEvent first = event("singe", LocalDateTime.of(2026, 11, 11, 2, 48, 30), null);
        TraceEvent second = event("singe", LocalDateTime.of(2026, 11, 11, 2, 49, 13), null);
        second.setEventData("{\"weight\":\"57.220\"}");
        TraceEvent ship = event("ship", LocalDateTime.of(2026, 11, 11, 4, 2, 12), null);
        ship.setEventData("{\"weight\":\"49.340\"}");
        TraceEvent arrival = event("arrival", LocalDateTime.of(2026, 11, 11, 5, 34, 11), null);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of(arrival, ship, second, first,
            event("marketing", LocalDateTime.of(2026, 11, 8, 10, 17, 16), null)));

        PublicTraceVo vo;
        // JsonUtils 首次初始化需要 ObjectMapper；仅在本测试作用域提供，不启动 Spring 或覆盖业务查询。
        try (MockedStatic<cn.hutool.extra.spring.SpringUtil> spring = Mockito.mockStatic(cn.hutool.extra.spring.SpringUtil.class)) {
            spring.when(() -> cn.hutool.extra.spring.SpringUtil.getBean(com.fasterxml.jackson.databind.ObjectMapper.class))
                .thenReturn(new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());
            vo = service.getByProduceCode(PORK_CODE);
        }

        assertThat(vo.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent)
            .containsExactly("arrival", "ship", "singe", "marketing");
        assertThat(vo.getTimeline().get(2).getTraceTime()).isEqualTo(first.getTraceTime());
        assertThat(vo.getTimeline().get(2).getWeight()).isNull();
        assertThat(vo.getTimeline().get(1).getTraceTime()).isEqualTo(ship.getTraceTime());
        assertThat(vo.getTimeline().get(1).getWeight()).isEqualTo("49.340");
        assertThat(vo.getTimeline().get(0).getTraceTime()).isEqualTo(arrival.getTraceTime());
        // 数据库事件对象不被修改，历史事实仍能用于审计。
        assertThat(second.getEventData()).contains("57.220");
        org.mockito.Mockito.verify(traceEventMapper, org.mockito.Mockito.never()).delete(any(Wrapper.class));
    }

    @Test
    @DisplayName("无时间旧屠宰节点不压过真实时间，运输分批节点不被去重")
    void porkTimeline_nullSingeAndMultipleShipments() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        TraceEvent real = event("singe", LocalDateTime.of(2026, 11, 11, 2, 48, 30), null);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
            event("singe", null, null), real,
            event("ship", LocalDateTime.of(2026, 11, 11, 4, 2), null),
            event("ship", LocalDateTime.of(2026, 11, 11, 4, 3), null)));

        PublicTraceVo vo = service.getByProduceCode(PORK_CODE);

        assertThat(vo.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent)
            .containsExactly("ship", "ship", "singe");
        assertThat(vo.getTimeline().get(2).getTraceTime()).isEqualTo(real.getTraceTime());
    }

    // ============================ veg 链路 ============================

    @Test
    @DisplayName("veg 码：填 crop/plot/plotRecords/organicCerts，pork 专属为 null")
    void getByProduceCode_veg_happy() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        code.setCropCertId(CROP_CERT_ID);
        code.setPlantDays(75);
        code.setHarvestDate(LocalDate.of(2026, 6, 1));
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);

        ProductInfo product = new ProductInfo();
        product.setId(PRODUCT_ID);
        product.setProductName("有机番茄");
        product.setProductSpec("1kg/盒");
        when(productInfoMapper.selectById(PRODUCT_ID)).thenReturn(product);

        TraceEvent e1 = event("in_stock", LocalDateTime.of(2026, 6, 2, 8, 0), 9103L);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of(e1));
        when(traceUserNameMapper.selectUserNames(anyList())).thenReturn(List.of(
            Map.of("userId", 9103L, "nickName", "王五")));

        PlotInfo plot = new PlotInfo();
        plot.setId(PLOT_ID);
        plot.setPlotName("东区3号地块");
        plot.setPlotCode("东区3号地块");   // 追溯页地块编号取 plot_code（C 端「地块编号」列）
        plot.setPlotArea(new BigDecimal("2.50"));
        plot.setZoneId(ZONE_ID);
        when(plotInfoMapper.selectById(PLOT_ID)).thenReturn(plot);

        PlotZone zone = new PlotZone();
        zone.setId(ZONE_ID);
        zone.setZoneName("东片区");
        when(plotZoneMapper.selectById(ZONE_ID)).thenReturn(zone);

        FarmRecords fr = new FarmRecords();
        fr.setFarmDate(LocalDate.of(2026, 4, 1));
        fr.setFarmType("transplant");
        fr.setRemark("移栽番茄苗");
        fr.setOperatorUserId(9103L);
        when(farmRecordsMapper.selectList(any(Wrapper.class))).thenReturn(List.of(fr));

        CropOrganic cert = new CropOrganic();
        cert.setId(CROP_CERT_ID);
        cert.setCropCertNo("ORG-2026-001");
        cert.setCropCertCompany("中绿华夏有机食品认证中心");
        cert.setCropCertValid(LocalDate.of(2027, 1, 1));
        cert.setCropImagePreview("8001");
        when(cropOrganicMapper.selectById(CROP_CERT_ID)).thenReturn(cert);
        when(ossService.selectUrlByIds("8001")).thenReturn("http://oss/cert-8001.jpg");

        // 该地块历史种植：两条明细（一条有实际采摘日 → 算生长天数 / 一条仅计划采摘）
        PlantDetails d1 = new PlantDetails();
        d1.setId(70001L);
        d1.setPlotId(PLOT_ID);
        d1.setCropId(60001L);
        d1.setBeginActualdate(LocalDate.of(2026, 4, 1));
        d1.setBeginHarvestdate(LocalDate.of(2026, 6, 1));   // 实际采摘 → growthDays=61
        PlantDetails d2 = new PlantDetails();
        d2.setId(70002L);
        d2.setPlotId(PLOT_ID);
        d2.setCropId(60002L);
        d2.setBeginActualdate(LocalDate.of(2025, 9, 1));
        d2.setEarliestHarvestdate(LocalDate.of(2025, 11, 1)); // 无实际采摘 → 用计划
        when(plantDetailsMapper.selectList(any(Wrapper.class))).thenReturn(List.of(d1, d2));

        CropInfo c1 = new CropInfo();
        c1.setId(60001L);
        c1.setCropName("有机番茄");
        c1.setCropImagePreview("8101");
        CropInfo c2 = new CropInfo();
        c2.setId(60002L);
        c2.setCropName("有机黄瓜");
        when(cropInfoMapper.selectByIds(anyList())).thenReturn(List.of(c1, c2));
        when(ossService.selectUrlByIds("8101")).thenReturn("http://oss/crop-8101.jpg");

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        assertThat(vo).isNotNull();
        assertThat(vo.getCodeType()).isEqualTo("veg");
        // veg 专属填充
        assertThat(vo.getCrop()).isNotNull();
        assertThat(vo.getCrop().getName()).isEqualTo("有机番茄");
        // 产品块补 果蔬专属：生长天数 / 采摘日期 / 地块名
        assertThat(vo.getProduct().getGrowthDays()).isEqualTo(75);
        assertThat(vo.getProduct().getHarvestDate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(vo.getProduct().getPlotName()).isEqualTo("东区3号地块");
        assertThat(vo.getPlot().getPlotName()).isEqualTo("东区3号地块");
        assertThat(vo.getPlot().getZoneName()).isEqualTo("东片区");
        assertThat(vo.getPlot().getArea()).isEqualTo("2.5");
        assertThat(vo.getPlotRecords()).hasSize(1);
        assertThat(vo.getPlotRecords().get(0).getWorkType()).isEqualTo("transplant");
        assertThat(vo.getPlotRecords().get(0).getDetail()).isNull();
        assertThat(vo.getPlotRecords().get(0).getOperatorName()).isNull();
        assertThat(vo.getOrganicCerts()).hasSize(1);
        assertThat(vo.getOrganicCerts().get(0).getImageUrl()).isEqualTo("http://oss/cert-8001.jpg");
        assertThat(vo.getOrganicCerts().get(0).getCertNo()).isEqualTo("ORG-2026-001");
        // 该地块历史种植作物（与农事记录并存）
        assertThat(vo.getPlotCropHistory()).hasSize(2);
        assertThat(vo.getPlotCropHistory().get(0).getCropName()).isEqualTo("有机番茄");
        assertThat(vo.getPlotCropHistory().get(0).getGrowthDays()).isEqualTo(61); // 4/1 → 6/1
        assertThat(vo.getPlotCropHistory().get(0).getImageUrl()).isEqualTo("http://oss/crop-8101.jpg");
        assertThat(vo.getPlotCropHistory().get(1).getCropName()).isEqualTo("有机黄瓜");
        assertThat(vo.getPlotCropHistory().get(1).getEndDate()).isEqualTo(LocalDate.of(2025, 11, 1)); // 计划采摘兜底
        assertThat(vo.getPlotCropHistory().get(1).getImageUrl()).isNull();
        // pork 专属为 null
        assertThat(vo.getPig()).isNull();
        assertThat(vo.getGrowthRecords()).isNull();
        assertThat(vo.getPedigree()).isNull();
        assertThat(vo.getStore()).isNull();
    }

    @Test
    @DisplayName("veg 码：农事类型中文名按字典现取（甲方改名后跟着变），字典无此码 → null 交前端兜底")
    void getByProduceCode_veg_workTypeLabelFromDict() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        code.setHarvestDate(LocalDate.of(2026, 6, 1));
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        PlotInfo plot = new PlotInfo();
        plot.setId(PLOT_ID);
        when(plotInfoMapper.selectById(PLOT_ID)).thenReturn(plot);

        FarmRecords pest = new FarmRecords();
        pest.setId(1L);
        pest.setFarmDate(LocalDate.of(2026, 5, 2));
        pest.setFarmType("pest_control");
        FarmRecords unknown = new FarmRecords();
        unknown.setId(0L);
        unknown.setFarmDate(LocalDate.of(2026, 5, 2));
        unknown.setFarmType("legacy_code");
        when(farmRecordsMapper.selectList(any(Wrapper.class))).thenReturn(List.of(pest, unknown));

        tenantHelperMock.when(() -> TenantHelper.dynamic(anyString(), any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
        org.dromara.common.core.domain.dto.DictDataDTO d = new org.dromara.common.core.domain.dto.DictDataDTO();
        d.setDictValue("pest_control");
        d.setDictLabel("生物防治");
        when(dictService.getDictData("djs_farm_work_type")).thenReturn(List.of(d));

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        assertThat(vo.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkTypeLabel)
            .containsExactly("生物防治", null);
    }

    @Test
    @DisplayName("veg 码：图取缩略图优先 / 重量取打包实重 / 所属大区 / 时间轴 5 节点重构（去入库+毛菜，倒序）")
    void getByProduceCode_veg_processNodesAndWeightAndZone() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        code.setPlantDays(75);
        code.setHarvestDate(LocalDate.of(2026, 6, 1));
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);

        ProductInfo product = new ProductInfo();
        product.setId(PRODUCT_ID);
        product.setProductName("有机番茄");
        product.setProductSpec("1kg/盒");
        product.setProductThumb("7777");   // ① 缩略图优先
        product.setProductImg("9999");
        when(productInfoMapper.selectById(PRODUCT_ID)).thenReturn(product);
        when(ossService.selectUrlByIds("7777")).thenReturn("http://oss/thumb-7777.jpg");

        // 时间轴本身只有 1 条入库事件（6/4）——row62 起入库不再展示（被移除），产品生产改用打包节点
        TraceEvent inStock = event("in_stock", LocalDateTime.of(2026, 6, 4, 8, 0), 9103L);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of(inStock));
        when(traceUserNameMapper.selectUserNames(anyList())).thenReturn(List.of(
            Map.of("userId", 9103L, "nickName", "王五")));

        PlotInfo plot = new PlotInfo();
        plot.setId(PLOT_ID);
        plot.setPlotName("东区3号地块");
        plot.setPlotCode("东区3号地块");   // 追溯页地块编号取 plot_code（C 端「地块编号」列）
        plot.setPlotArea(new BigDecimal("2.50"));
        plot.setZoneId(ZONE_ID);
        when(plotInfoMapper.selectById(PLOT_ID)).thenReturn(plot);

        PlotZone zone = new PlotZone();
        zone.setId(ZONE_ID);
        zone.setZoneName("东片区");
        zone.setZoneBelong("东部");        // ③ 所属大区
        when(plotZoneMapper.selectById(ZONE_ID)).thenReturn(zone);

        // ④ 播种：种植记录 plant_date 3/15；采收 harvest_date（用 code.havest_date 6/1）
        PlantingRecord planting = new PlantingRecord();
        planting.setPlotId(PLOT_ID);
        planting.setProductId(PRODUCT_ID);
        planting.setPlantDate(java.sql.Date.valueOf(LocalDate.of(2026, 3, 15)));
        planting.setHarvestDate(java.sql.Date.valueOf(LocalDate.of(2026, 6, 1)));
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenReturn(planting);

        // ② + ④ 打包（产品生产）：实重 0.98kg / 打包时间 6/3
        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setProductWeight(new BigDecimal("0.98"));
        pack.setProduceTime(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 3, 9, 0)));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        assertThat(vo).isNotNull();
        // ① 图：缩略图优先
        assertThat(vo.getProduct().getImageUrl()).isEqualTo("http://oss/thumb-7777.jpg");
        // ② 重量：打包实重覆盖规格
        assertThat(vo.getProduct().getWeight()).isEqualTo("0.98");
        assertThat(vo.getProduct().getSpec()).isEqualTo("1kg/盒");
        // ③ 所属大区
        assertThat(vo.getPlot().getZoneBelong()).isEqualTo("东部");
        // ④ 时间轴 row62 重构：去入库、去毛菜处理 → 只留 种植(3/15) / 采摘(6/1) / 产品生产·打包(6/3)，倒序（最新在上）
        assertThat(vo.getTimeline()).hasSize(3);
        assertThat(vo.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent)
            .containsExactly("pack", "harvest", "sowing");
        // 倒序：相邻节点时间非升
        for (int i = 1; i < vo.getTimeline().size(); i++) {
            assertThat(vo.getTimeline().get(i).getTraceTime())
                .isBeforeOrEqualTo(vo.getTimeline().get(i - 1).getTraceTime());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void vegFarmRecordsFallBackToSowAndHarvestDatesWhenCycleMissing() {
        LocalDate sow = LocalDate.of(2026, 9, 1);
        LocalDate harvest = LocalDate.of(2026, 9, 15);
        stubVegFarmBatch(sow, harvest, harvest.plusDays(5));

        ArgumentCaptor<Wrapper<FarmRecords>> captor = ArgumentCaptor.forClass(Wrapper.class);
        when(farmRecordsMapper.selectList(captor.capture())).thenReturn(List.of(
            farm(10, "weed", sow), farm(11, "rotation", harvest), farm(12, "irrigation", harvest.plusDays(1))));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        var wrapper = (LambdaQueryWrapper<FarmRecords>) captor.getValue();
        assertThat(wrapper.getSqlSegment()).contains("farm_date >=", "farm_date <=");
        assertThat(wrapper.getParamNameValuePairs()).containsValue(sow).containsValue(harvest);
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType)
            .containsExactly("weed");
    }

    @Test
    void vegNonTransplantedCycleStartsAtPlantingAndEndsAtRotation() {
        LocalDate sow = LocalDate.of(2026, 7, 10);
        LocalDate timelineHarvest = LocalDate.of(2026, 8, 15);
        LocalDate harvestStart = timelineHarvest.minusDays(3);
        LocalDate batch = timelineHarvest.plusDays(1);
        stubVegFarmBatch(sow, timelineHarvest, batch);

        PublicTraceVo baseline = service.getByProduceCode(VEG_CODE);
        PlantDetails detail = new PlantDetails();
        detail.setId(11L);
        detail.setCropId(MATERIAL_ID);
        detail.setBeginActualdate(sow.minusDays(1));
        detail.setBeginHarvestdate(timelineHarvest.minusDays(1));
        LocalDate rotation = harvestStart.plusDays(10);
        when(farmCycles.findForHarvestBatch("1001", PLOT_ID, List.of(), batch)).thenReturn(
            new Cycle(detail, sow, null, sow.minusDays(2), rotation, List.of(
                farm(1, "tillage_break", sow.minusDays(1)), farm(2, "planting", sow),
                farm(3, "harvest_start", harvestStart), farm(4, "weed", harvestStart),
                farm(5, "pest_control", harvestStart.plusDays(1)), farm(6, "rotation", rotation),
                farm(7, "harvest", harvestStart), farm(8, "harvest_end", harvestStart),
                farm(9, "harvest_activity", harvestStart), farm(10, "irrigation", rotation),
                farm(11, "fertilize", rotation.plusDays(1)))));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType)
            .containsExactly("irrigation", "pest_control", "harvest_start", "weed", "planting");
        assertThat(result.getPlotRecords()).allSatisfy(row -> assertThat(row.getDetail()).isNull());
        assertThat(result.getTimeline()).usingRecursiveComparison().isEqualTo(baseline.getTimeline());
        assertThat(result.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceTime)
            .contains(sow.atStartOfDay(), timelineHarvest.atStartOfDay());
    }

    @Test
    void vegTransplantCycleUsesItsLinkedSowingAndTransplantDates() {
        LocalDate sow = LocalDate.of(2026, 5, 1);
        LocalDate transplant = sow.plusDays(12);
        LocalDate harvest = sow.plusDays(40);
        stubVegFarmBatch(transplant, harvest, harvest);
        FarmRecords sowing = farm(2, "sowing", sow);
        sowing.setPlantDetailId(11L);
        FarmRecords transplanting = farm(3, "transplanting", transplant);
        transplanting.setPlantDetailId(11L);
        stubVegCycle(transplant.plusDays(1), harvest, 0, List.of(
            farm(1, "tillage_break", sow.minusDays(1)), sowing, transplanting, farm(4, "harvest_start", harvest)));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(result.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent,
                PublicTraceVo.TimelineNode::getTraceTime)
            .containsExactly(tuple("pack", harvest.atTime(9, 0)), tuple("harvest", harvest.atStartOfDay()),
                tuple("transplanting", transplant.atStartOfDay()), tuple("seed_sow", sow.atStartOfDay()));
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType)
            .containsExactly("harvest_start", "transplanting", "sowing");
    }

    @Test
    void vegTransplantedSeedlingsUseNurseryStartAndDestinationPlanting() {
        LocalDate sow = LocalDate.of(2026, 5, 1);
        LocalDate transplant = sow.plusDays(14);
        LocalDate harvest = sow.plusDays(40);
        stubVegFarmBatch(transplant, harvest, harvest);
        FarmRecords planting = farm(3, "planting", transplant);
        planting.setPlantDetailId(11L);
        stubVegCycle(sow, harvest, 1, List.of(
            farm(1, "tillage_break", sow.minusDays(1)), farm(2, "tillage_prepare", sow.plusDays(2)),
            farm(5, "planting", sow.minusDays(2)), planting, farm(4, "harvest_start", harvest)));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(result.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent,
                PublicTraceVo.TimelineNode::getTraceTime)
            .containsExactly(tuple("pack", harvest.atTime(9, 0)), tuple("harvest", harvest.atStartOfDay()),
                tuple("transplanting", transplant.atStartOfDay()), tuple("seed_sow", sow.atStartOfDay()));
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType)
            .containsExactly("harvest_start", "planting", "tillage_prepare");
    }

    @Test
    void vegLegacyCycleWithoutPlantingOrSowingKeepsEarlierFarmRecords() {
        LocalDate begin = LocalDate.of(2026, 5, 15);
        LocalDate harvest = begin.plusDays(30);
        stubVegFarmBatch(begin.minusMonths(1), harvest, harvest);
        stubVegCycle(begin, harvest, 0, List.of(
            farm(1, "tillage_break", begin.minusDays(2)), farm(2, "harvest_start", harvest)));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(result.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent)
            .containsExactly("pack", "harvest", "sowing");
        assertThat(nodeTime(result, "sowing")).isEqualTo(begin.atStartOfDay());
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType)
            .containsExactly("harvest_start", "tillage_break");
    }

    @Test
    void vegLinkedSowingUsesDetailStartWhenTransplantRecordIsMissing() {
        LocalDate sow = LocalDate.of(2026, 5, 1);
        LocalDate transplant = sow.plusDays(14);
        LocalDate harvest = sow.plusDays(40);
        stubVegFarmBatch(transplant, harvest, harvest);
        FarmRecords sowing = farm(2, "sowing", sow);
        sowing.setPlantDetailId(11L);
        stubVegCycle(transplant, harvest, 0, List.of(
            farm(1, "sowing", sow.minusDays(1)), sowing, farm(3, "harvest_start", harvest)));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(result.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent,
                PublicTraceVo.TimelineNode::getTraceTime)
            .contains(tuple("transplanting", transplant.atStartOfDay()), tuple("seed_sow", sow.atStartOfDay()));
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getDate)
            .containsExactly(harvest, sow);
    }

    private PlantDetails stubVegCycle(LocalDate begin, LocalDate harvest, int transplantAdjusted, List<FarmRecords> records) {
        PlantDetails detail = new PlantDetails();
        detail.setId(11L);
        detail.setCropId(MATERIAL_ID);
        detail.setBeginActualdate(begin);
        detail.setTransplantAdjusted(transplantAdjusted);
        when(farmCycles.findForHarvestBatch("1001", PLOT_ID, List.of(), harvest)).thenReturn(
            new Cycle(detail, begin, null, begin, null, records));
        return detail;
    }

    @Test
    void vegHarvestInboundCropSelectsRapeWithoutFallingBackToPepperPlanting() {
        LocalDateTime harvest = LocalDateTime.of(2026, 12, 16, 11, 26);
        stubOverlappingPepperAndRape(harvest, harvest.plusMinutes(1), RAPE_CROP_ID);

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(result.getTimeline()).extracting(PublicTraceVo.TimelineNode::getTraceContent,
                PublicTraceVo.TimelineNode::getTraceTime)
            .containsExactly(tuple("pack", harvest.plusMinutes(1)), tuple("harvest", harvest),
                tuple("transplanting", LocalDate.of(2026, 11, 18).atStartOfDay()),
                tuple("seed_sow", LocalDate.of(2026, 11, 16).atStartOfDay()));
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType,
                PublicTraceVo.PlotRecordRow::getDate)
            .containsExactly(tuple("harvest_start", LocalDate.of(2026, 12, 16)),
                tuple("pest_control", LocalDate.of(2026, 12, 15)),
                tuple("pruning", LocalDate.of(2026, 12, 14)),
                tuple("weed", LocalDate.of(2026, 12, 13)),
                tuple("irrigation", LocalDate.of(2026, 12, 12)),
                tuple("water_fertilize", LocalDate.of(2026, 12, 11)),
                tuple("transplanting", LocalDate.of(2026, 11, 18)),
                tuple("sowing", LocalDate.of(2026, 11, 16)));
        for (AbstractWrapper<?, ?, ?> query : capturedPlantingQueries(4)) {
            assertThat(query.getTargetSql()).contains("crop_id IN (?)");
            assertThat(query.getParamNameValuePairs().values()).contains(RAPE_CROP_ID);
        }
        Mockito.verify(plantingRecordMapper, Mockito.never()).selectOutsourceSourceCropIds(any(), any(), any());
        Mockito.verifyNoInteractions(vegReceiveMapper, cropProductMapper);
    }

    @Test
    void vegLegacyInboundSelectsHarvestingPepperBeforeRapeStartsHarvesting() {
        LocalDateTime harvest = LocalDateTime.of(2026, 11, 28, 11, 26);
        stubOverlappingPepperAndRape(harvest, LocalDateTime.of(2026, 12, 16, 11, 27), null);

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(nodeTime(result, "sowing")).isEqualTo(LocalDate.of(2026, 8, 15).atStartOfDay());
        assertThat(nodeTime(result, "seed_sow")).isNull();
        assertThat(nodeTime(result, "transplanting")).isNull();
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType,
                PublicTraceVo.PlotRecordRow::getDate)
            .containsExactly(tuple("irrigation", LocalDate.of(2026, 12, 16)),
                tuple("fertilize", LocalDate.of(2026, 11, 15)),
                tuple("harvest_start", LocalDate.of(2026, 9, 4)),
                tuple("weed", LocalDate.of(2026, 8, 23)),
                tuple("planting", LocalDate.of(2026, 8, 15)));
    }

    @Test
    void vegLegacyDockInboundUsesReceiveCropAndExcludesOtherCropTeam() {
        LocalDateTime harvest = LocalDateTime.of(2026, 12, 16, 11, 26);
        StockFlow inbound = stubOverlappingPepperAndRape(harvest, harvest.plusMinutes(1), null);
        inbound.setFlowType("veg_receive_in");
        inbound.setFlowNo("VR2612160001");
        when(vegReceiveMapper.selectSelfCropIdByReceiveNo("1001", inbound.getFlowNo())).thenReturn(PEPPER_CROP_ID);

        PlantingRecord rapePlanting = new PlantingRecord();
        rapePlanting.setCropId(RAPE_CROP_ID);
        rapePlanting.setTeamName("油菜班组");
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenAnswer(invocation -> {
            LambdaQueryWrapper<?> query = invocation.getArgument(0);
            return query.getSqlSegment().contains("crop_id") ? null : rapePlanting;
        });

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(result.getTimeline()).extracting(PublicTraceVo.TimelineNode::getOperatorName)
            .doesNotContain("油菜班组");
        assertThat(nodeTime(result, "sowing")).isEqualTo(LocalDate.of(2026, 8, 15).atStartOfDay());
        assertThat(nodeTime(result, "seed_sow")).isNull();
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType,
                PublicTraceVo.PlotRecordRow::getDate)
            .contains(tuple("planting", LocalDate.of(2026, 8, 15)),
                tuple("harvest_start", LocalDate.of(2026, 9, 4)))
            .doesNotContain(tuple("harvest_start", harvest.toLocalDate()));
        Mockito.verifyNoInteractions(cropProductMapper);
    }

    @Test
    void vegLegacyDockInboundWithoutReceiveCropUsesMaterialProductConfiguration() {
        LocalDateTime harvest = LocalDateTime.of(2026, 12, 16, 11, 26);
        StockFlow inbound = stubOverlappingPepperAndRape(harvest, harvest.plusMinutes(1), null);
        inbound.setFlowType("veg_receive_in");
        inbound.setFlowNo("VR2612160002");
        when(vegReceiveMapper.selectSelfCropIdByReceiveNo("1001", inbound.getFlowNo())).thenReturn(null);
        when(cropProductMapper.selectCropIdsByProductId("1001", MATERIAL_ID)).thenReturn(List.of(PEPPER_CROP_ID));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(nodeTime(result, "sowing")).isEqualTo(LocalDate.of(2026, 8, 15).atStartOfDay());
        assertThat(nodeTime(result, "seed_sow")).isNull();
        Mockito.verify(vegReceiveMapper).selectSelfCropIdByReceiveNo("1001", inbound.getFlowNo());
    }

    @Test
    void vegLegacyStockInboundUsesAllConfiguredCropsToSelectLatestHarvestingCycle() {
        LocalDateTime harvest = LocalDateTime.of(2026, 12, 16, 11, 26);
        stubOverlappingPepperAndRape(harvest, harvest.plusMinutes(1), null);
        when(cropProductMapper.selectCropIdsByProductId("1001", MATERIAL_ID))
            .thenReturn(List.of(PEPPER_CROP_ID, RAPE_CROP_ID));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(nodeTime(result, "seed_sow")).isEqualTo(LocalDate.of(2026, 11, 16).atStartOfDay());
        assertThat(nodeTime(result, "transplanting")).isEqualTo(LocalDate.of(2026, 11, 18).atStartOfDay());
        for (AbstractWrapper<?, ?, ?> query : capturedPlantingQueries(4)) {
            assertThat(query.getTargetSql()).contains("crop_id IN (?,?)");
            assertThat(query.getParamNameValuePairs().values()).contains(PEPPER_CROP_ID, RAPE_CROP_ID);
        }
        Mockito.verifyNoInteractions(vegReceiveMapper);
    }

    @Test
    void vegDirectPlantingNodeUsesFarmDateWhenDetailWasEnteredOnAnotherDay() {
        LocalDate planting = LocalDate.of(2026, 8, 15);
        LocalDate harvest = LocalDate.of(2026, 9, 4);
        stubVegFarmBatch(planting, harvest, harvest);
        PlantDetails detail = stubVegCycle(planting, harvest, 0,
            List.of(farm(1, "planting", planting), farm(2, "harvest_start", harvest)));
        detail.setCreateTime(java.sql.Timestamp.valueOf(planting.plusDays(2).atTime(15, 12)));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(nodeTime(result, "sowing")).isEqualTo(planting.atStartOfDay());
        assertThat(result.getPlotRecords()).extracting(PublicTraceVo.PlotRecordRow::getWorkType,
                PublicTraceVo.PlotRecordRow::getDate)
            .contains(tuple("planting", planting));
    }

    @Test
    void vegDirectPlantingNodeKeepsEntryTimeOnFarmDate() {
        LocalDate planting = LocalDate.of(2026, 8, 15);
        LocalDate harvest = LocalDate.of(2026, 9, 4);
        stubVegFarmBatch(planting, harvest, harvest);
        PlantDetails detail = stubVegCycle(planting, harvest, 0,
            List.of(farm(1, "planting", planting), farm(2, "harvest_start", harvest)));
        detail.setCreateTime(java.sql.Timestamp.valueOf(planting.atTime(15, 12)));

        PublicTraceVo result = service.getByProduceCode(VEG_CODE);

        assertThat(nodeTime(result, "sowing")).isEqualTo(planting.atTime(15, 12));
    }

    private static final long PEPPER_CROP_ID = 601L;
    private static final long RAPE_CROP_ID = 602L;

    @SuppressWarnings("unchecked")
    private StockFlow stubOverlappingPepperAndRape(LocalDateTime harvest, LocalDateTime packTime, Long inboundCropId) {
        LocalDate pepperPlant = LocalDate.of(2026, 8, 15);
        LocalDate pepperHarvest = LocalDate.of(2026, 9, 4);
        LocalDate rapePlant = LocalDate.of(2026, 11, 18);
        LocalDate rapeHarvest = LocalDate.of(2026, 12, 16);
        PlantingRecord pepperPlanting = stubVegFarmBatch(pepperPlant, pepperHarvest, packTime.toLocalDate());
        pepperPlanting.setCropId(PEPPER_CROP_ID);
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenAnswer(invocation -> {
            LambdaQueryWrapper<PlantingRecord> query = invocation.getArgument(0);
            String sql = query.getSqlSegment();
            return sql.contains("product_id") || sql.contains("crop_id") ? null : pepperPlanting;
        });

        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        pack.setProduceTime(java.sql.Timestamp.valueOf(packTime));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);

        StockFlow pick = pickFlow(PICK_LOCATION_ID);
        pick.setFlowDate(java.sql.Timestamp.valueOf(harvest.plusSeconds(15)));
        StockFlow inbound = new StockFlow();
        inbound.setWarehouseId(PICK_LOCATION_ID);
        inbound.setProductId(MATERIAL_ID);
        inbound.setPlotId(PLOT_ID);
        inbound.setFlowType("veg_stock_in");
        inbound.setInoutType("IN");
        inbound.setFlowDate(java.sql.Timestamp.valueOf(harvest));
        inbound.setCropId(inboundCropId);
        when(stockFlowMapper.selectOne(any(Wrapper.class))).thenReturn(pick, inbound);

        PlantDetails pepper = cropDetail(1L, PEPPER_CROP_ID, pepperPlant, pepperHarvest);
        PlantDetails rape = cropDetail(2L, RAPE_CROP_ID, rapePlant, rapeHarvest);
        when(plantDetailsMapper.selectList(any(Wrapper.class))).thenReturn(List.of(rape, pepper));
        when(farmRecordsMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
            cropFarm(1, "planting", pepperPlant, pepper, true),
            cropFarm(2, "weed", LocalDate.of(2026, 8, 23), pepper, false),
            cropFarm(3, "harvest_start", pepperHarvest, pepper, false),
            cropFarm(4, "fertilize", LocalDate.of(2026, 11, 15), pepper, false),
            cropFarm(5, "sowing", rapePlant.minusDays(2), rape, true),
            cropFarm(6, "transplanting", rapePlant, rape, true),
            cropFarm(7, "water_fertilize", rapeHarvest.minusDays(5), rape, false),
            cropFarm(8, "irrigation", rapeHarvest.minusDays(4), rape, false),
            cropFarm(9, "weed", rapeHarvest.minusDays(3), rape, false),
            cropFarm(10, "pruning", rapeHarvest.minusDays(2), rape, false),
            cropFarm(11, "pest_control", rapeHarvest.minusDays(1), rape, false),
            cropFarm(12, "irrigation", rapeHarvest, pepper, false),
            cropFarm(13, "harvest_end", rapeHarvest, pepper, true),
            cropFarm(14, "rotation", rapeHarvest, pepper, true),
            cropFarm(15, "harvest_start", rapeHarvest, rape, false),
            cropFarm(16, "fertilize", rapeHarvest.plusDays(1), pepper, true)));
        service = traceService(new FarmCycleService(plantDetailsMapper, farmRecordsMapper));
        return inbound;
    }

    private PlantDetails cropDetail(long id, long cropId, LocalDate planting, LocalDate harvest) {
        PlantDetails detail = new PlantDetails();
        detail.setId(id);
        detail.setPlotId(PLOT_ID);
        detail.setCropId(cropId);
        detail.setBeginActualdate(planting);
        detail.setBeginHarvestdate(harvest);
        detail.setTransplantAdjusted(0);
        return detail;
    }

    private FarmRecords cropFarm(long id, String type, LocalDate date, PlantDetails detail, boolean linked) {
        FarmRecords row = farm(id, type, date);
        row.setPlotId(PLOT_ID);
        row.setCropId(detail.getCropId());
        if (linked) {
            row.setPlantDetailId(detail.getId());
        }
        return row;
    }

    private PlantingRecord stubVegFarmBatch(LocalDate sow, LocalDate harvest, LocalDate batch) {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setProduceTime(java.sql.Timestamp.valueOf(batch.atTime(9, 0)));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);
        PlantingRecord planting = new PlantingRecord();
        planting.setPlotId(PLOT_ID);
        planting.setCropId(MATERIAL_ID);
        planting.setPlantDate(java.sql.Date.valueOf(sow));
        planting.setHarvestDate(java.sql.Date.valueOf(harvest));
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenReturn(planting);
        return planting;
    }

    private FarmRecords farm(long id, String type, LocalDate date) {
        FarmRecords row = new FarmRecords();
        row.setId(id);
        row.setFarmType(type);
        row.setFarmDate(date);
        row.setRemark("工人备注");
        return row;
    }

    /** D-0119 第一步会先查一条生产领用出库流水拿库位；这里造那条。 */
    private static StockFlow pickFlow(Long locationId) {
        StockFlow pick = new StockFlow();
        pick.setProductId(MATERIAL_ID);
        pick.setPlotId(PLOT_ID);
        pick.setInoutType("OT");
        pick.setFlowType("prod_pick_out");
        pick.setWarehouseId(locationId);
        pick.setFlowDate(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 24, 8, 0)));
        return pick;
    }

    @Test
    @DisplayName("veg 采摘节点取「原材料领用库位」上本地块最近一次采摘入库（D-0119），压过种植记录那条整批共用的 data_date")
    void getByProduceCode_veg_harvestTakesLatestHarvestInbound() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        code.setHarvestDate(LocalDate.of(2026, 6, 1));
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        // 种植记录 data_date 是「该地块那批开始采摘」落库的时刻，整批共用 —— 旧口径会拿它当采摘时间
        PlantingRecord planting = new PlantingRecord();
        planting.setPlotId(PLOT_ID);
        planting.setPlantDate(java.sql.Date.valueOf(LocalDate.of(2026, 3, 15)));
        planting.setHarvestDate(java.sql.Date.valueOf(LocalDate.of(2026, 6, 1)));
        planting.setDataDate(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 1, 10, 13, 22)));
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenReturn(planting);

        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        pack.setProduceTime(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 25, 9, 0)));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);

        // 该原材料在领用库位上最近一次采摘入库：6/20 —— 比整批共用的 data_date(6/1) 晚，且贴近打包日
        StockFlow inbound = new StockFlow();
        inbound.setWarehouseId(PICK_LOCATION_ID);
        inbound.setProductId(MATERIAL_ID);
        inbound.setFlowType("veg_stock_in");
        inbound.setInoutType("IN");
        inbound.setFlowDate(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 20, 16, 40, 0)));
        when(stockFlowMapper.selectOne(any(Wrapper.class)))
            .thenReturn(pickFlow(PICK_LOCATION_ID), inbound);

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        PublicTraceVo.TimelineNode harvest = vo.getTimeline().stream()
            .filter(n -> "harvest".equals(n.getTraceContent())).findFirst().orElseThrow();
        assertThat(harvest.getTraceTime())
            .as("采摘时间必须来自采摘入库流水，不是种植记录那条整批共用的 data_date")
            .isEqualTo(LocalDateTime.of(2026, 6, 20, 16, 40, 0));
    }

    @Test
    @DisplayName("D-0119 入库查询同时绑「领用库位」与「本追溯码地块」：同库位混放多地块时不取别的地块那批")
    void harvestInboundQuery_keysOnPickLocationAndPlot() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        pack.setProduceTime(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 25, 9, 0)));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);
        when(stockFlowMapper.selectOne(any(Wrapper.class)))
            .thenReturn(pickFlow(PICK_LOCATION_ID), (StockFlow) null);

        service.getByProduceCode(VEG_CODE);

        ArgumentCaptor<Wrapper> cap = ArgumentCaptor.forClass(Wrapper.class);
        Mockito.verify(stockFlowMapper, Mockito.times(2)).selectOne(cap.capture());

        AbstractWrapper<?, ?, ?> pickW = (AbstractWrapper<?, ?, ?>) cap.getAllValues().get(0);
        pickW.getTargetSql();   // MP 条件值懒物化，不先取一次 SQL 段 paramNameValuePairs 是空的
        assertThat(pickW.getParamNameValuePairs().values())
            .as("第一步必须按「生产领用出库 + 本原材料」找那条领用流水")
            .contains("prod_pick_out", "OT", MATERIAL_ID);

        AbstractWrapper<?, ?, ?> inW = (AbstractWrapper<?, ?, ?>) cap.getAllValues().get(1);
        String inSql = inW.getTargetSql();
        assertThat(inSql)
            .as("第二步必须按库位查")
            .containsIgnoringCase("warehouse_id");
        assertThat(inSql)
            .as("第二步还必须按地块查 —— 甲方要采摘时间与页面上的地块编号一一对应（D-0119）")
            .containsIgnoringCase("plot_id");
        assertThat(inW.getParamNameValuePairs().values())
            .as("库位值必须就是领用流水上的那个，地块值必须就是本追溯码的地块")
            .contains(PICK_LOCATION_ID, PLOT_ID);
    }

    @Test
    @DisplayName("追溯码没有地块时入库查询不加地块条件 —— 无从一一对应，仍按库位取，而不是整段取不到")
    void harvestInboundQuery_codeWithoutPlot_keysOnPickLocationOnly() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        pack.setProduceTime(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 25, 9, 0)));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);
        StockFlow inbound = new StockFlow();
        inbound.setWarehouseId(PICK_LOCATION_ID);
        inbound.setProductId(MATERIAL_ID);
        inbound.setFlowType("veg_receive_in");
        inbound.setInoutType("IN");
        inbound.setFlowDate(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 18, 7, 30, 0)));
        when(stockFlowMapper.selectOne(any(Wrapper.class)))
            .thenReturn(pickFlow(PICK_LOCATION_ID), inbound);

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        ArgumentCaptor<Wrapper> cap = ArgumentCaptor.forClass(Wrapper.class);
        Mockito.verify(stockFlowMapper, Mockito.times(2)).selectOne(cap.capture());
        AbstractWrapper<?, ?, ?> inW = (AbstractWrapper<?, ?, ?>) cap.getAllValues().get(1);
        assertThat(inW.getTargetSql())
            .as("没有地块可对齐时不能拼出 plot_id 条件（拼成 plot_id = NULL 会整段查空）")
            .doesNotContainIgnoringCase("plot_id");
        PublicTraceVo.TimelineNode harvest = vo.getTimeline().stream()
            .filter(n -> "harvest".equals(n.getTraceContent())).findFirst().orElseThrow();
        assertThat(harvest.getTraceTime()).isEqualTo(LocalDateTime.of(2026, 6, 18, 7, 30, 0));
    }

    @Test
    @DisplayName("拿不到领用流水就不出采摘节点 —— 不许悄悄退回按地块取（两套口径混读会让同一格有两种来源）")
    void harvestInbound_noPickFlow_yieldsNoHarvestFromFlow() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        pack.setProduceTime(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 25, 9, 0)));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);
        when(stockFlowMapper.selectOne(any(Wrapper.class))).thenReturn(null);   // 领用流水查不到

        service.getByProduceCode(VEG_CODE);

        // 只查了第一步，没有第二步 —— 库位拿不到就地收手，不会再去按地块捞一条顶上
        Mockito.verify(stockFlowMapper, Mockito.times(1)).selectOne(any(Wrapper.class));
    }

    @Test
    @DisplayName("采摘入库必须限定在打包时刻之前 —— 否则 8 月打包的产品会顶上 9 月才发生的采摘，时间线倒挂")
    void harvestInboundQuery_isCappedAtPackTime() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        code.setHarvestDate(LocalDate.of(2026, 6, 1));
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        pack.setProduceTime(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 25, 9, 0)));
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);
        when(stockFlowMapper.selectOne(any(Wrapper.class)))
            .thenReturn(pickFlow(PICK_LOCATION_ID), (StockFlow) null);

        service.getByProduceCode(VEG_CODE);

        ArgumentCaptor<Wrapper> cap = ArgumentCaptor.forClass(Wrapper.class);
        Mockito.verify(stockFlowMapper, Mockito.times(2)).selectOne(cap.capture());
        AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) cap.getAllValues().get(1);
        String sql = w.getTargetSql();   // 懒物化，先取一次
        assertThat(sql)
            .as("必须有 flow_date 的上界谓词，否则采摘时间会跑到产品生产之后")
            .containsIgnoringCase("flow_date <=");
        assertThat(w.getParamNameValuePairs().values())
            .as("上界必须就是该产品的打包时刻")
            .contains(pack.getProduceTime());
    }

    @Test
    @DisplayName("采摘入库只认 veg_stock_in / veg_receive_in —— 生产退回入库混进来会把退货时间写成采摘时间")
    void harvestInboundQuery_onlyWhitelistsPickingInboundTypes() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        code.setHarvestDate(LocalDate.of(2026, 6, 1));
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);
        when(stockFlowMapper.selectOne(any(Wrapper.class)))
            .thenReturn(pickFlow(PICK_LOCATION_ID), (StockFlow) null);

        service.getByProduceCode(VEG_CODE);

        ArgumentCaptor<Wrapper> cap = ArgumentCaptor.forClass(Wrapper.class);
        Mockito.verify(stockFlowMapper, Mockito.times(2)).selectOne(cap.capture());
        AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) cap.getAllValues().get(1);
        w.getTargetSql();   // MP 的条件值是懒物化的，不先取一次 SQL 段 paramNameValuePairs 是空的
        Collection<Object> bound = w.getParamNameValuePairs().values();
        assertThat(bound)
            .as("白名单两类采摘入库必须都在绑定参数里")
            .contains("veg_stock_in", "veg_receive_in");
        assertThat(bound)
            .as("生产退回入库不是采摘 —— 它一旦进来，一次退货的时间就会被写成采摘时间")
            .doesNotContain("prod_return_in");
        assertThat(bound)
            .as("必须限定入库方向，否则会取到出库流水")
            .contains("IN");
        assertThat(bound)
            .as("必须按原材料产品收窄 —— 冷库是全场蔬菜共用的，不收窄就取到别的菜")
            .contains(MATERIAL_ID);
    }

    // ============================ 门店现场生码 ============================

    @Test
    @DisplayName("门店现场码：product_id 恒 NULL，产品信息从 remark 部位/重量回填 + 按部位名反查规格描述图")
    void getByProduceCode_porkOnsite_fillsProductFromRemark() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setProductId(null);                       // 现场生码不查产品主数据，恒 NULL
        code.setProductionCode("A2607310001");
        code.setPigEarNo(EAR_NO);
        code.setRemark("现场生码 部位=黑毛猪五花肉500g/份 重量=0.32kg");
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(null);   // 现场码无打包记录

        ProductInfo part = new ProductInfo();
        part.setProductName("黑毛猪五花肉500g/份");
        part.setProductSpec("500g/份");
        part.setProductDesc("肥瘦相间，红烧最佳");
        part.setProductThumb("9007");
        when(productInfoMapper.selectOne(any(Wrapper.class))).thenReturn(part);
        when(ossService.selectUrlByIds("9007")).thenReturn("http://oss/img-9007.jpg");

        PublicTraceVo vo = service.getByProduceCode(PORK_CODE);

        assertThat(vo).isNotNull();
        PublicTraceVo.ProductBlock p = vo.getProduct();
        assertThat(p.getName()).isEqualTo("黑毛猪五花肉500g/份");
        assertThat(p.getWeight()).isEqualTo("320g");             // 0.32kg 按克展示（同 row48 口径）
        assertThat(p.getSpec()).isEqualTo("500g/份");
        assertThat(p.getDescription()).isEqualTo("肥瘦相间，红烧最佳");
        assertThat(p.getImageUrl()).isEqualTo("http://oss/img-9007.jpg");
        assertThat(p.getProduceNo()).isEqualTo("A2607310001");
    }

    @Test
    @DisplayName("门店现场码：部位名未配成产品 → 只回填名称 + 重量，规格/图留空不造假")
    void getByProduceCode_porkOnsite_unknownPart_keepsSpecBlank() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setProductId(null);
        code.setPigEarNo(EAR_NO);
        code.setRemark("现场生码 部位=五花肉 重量=0.5kg");
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(productInfoMapper.selectOne(any(Wrapper.class))).thenReturn(null);   // 部位名查无产品

        PublicTraceVo.ProductBlock p = service.getByProduceCode(PORK_CODE).getProduct();

        assertThat(p.getName()).isEqualTo("五花肉");
        assertThat(p.getWeight()).isEqualTo("500g");
        assertThat(p.getSpec()).isNull();
        assertThat(p.getDescription()).isNull();
        assertThat(p.getImageUrl()).isNull();
    }

    @Test
    @DisplayName("门店现场码：按部位名反查产品的 WHERE 必含 belong_type=pork + 产品名 + 仅启用（停用产品不得顶掉在用的）")
    void getByProduceCode_porkOnsite_lookupFiltersTypeNameAndStatus() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setProductId(null);
        code.setPigEarNo(EAR_NO);
        code.setRemark("现场生码 部位=五花肉 重量=0.5kg");
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(productInfoMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        service.getByProduceCode(PORK_CODE);

        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        Mockito.verify(productInfoMapper).selectOne(captor.capture());
        Wrapper<?> w = captor.getValue();
        String sql = w.getTargetSql();
        Map<String, Object> params = ((LambdaQueryWrapper<ProductInfo>) w).getParamNameValuePairs();
        assertThat(sql).contains("belong_type").contains("product_name").contains("product_status");
        // 三个绑定值：pork / 解析出的部位名 / 启用态 0
        assertThat(params.values()).contains("pork", "五花肉", 0);
    }

    @Test
    @DisplayName("仓库流猪肉码（remark 非现场生码）：产品信息仍走 product_id 主数据，现场码回填不介入")
    void getByProduceCode_porkWarehouse_notTouchedByOnsiteFallback() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setProductId(PRODUCT_ID);
        code.setPigEarNo(EAR_NO);
        code.setRemark(null);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        ProductInfo product = new ProductInfo();
        product.setId(PRODUCT_ID);
        product.setProductName("猪肉·里脊");
        product.setProductSpec("500g/份");
        when(productInfoMapper.selectById(PRODUCT_ID)).thenReturn(product);

        PublicTraceVo.ProductBlock p = service.getByProduceCode(PORK_CODE).getProduct();

        assertThat(p.getName()).isEqualTo("猪肉·里脊");
        assertThat(p.getWeight()).isEqualTo("500g/份");   // 规格兜底，未被现场码逻辑改写
        // 现场码分支未触发 → 不按名反查产品
        Mockito.verify(productInfoMapper, Mockito.never()).selectOne(any(Wrapper.class));
    }

    @Test
    @DisplayName("猪肉屠宰日龄按首次接收日减真实生日，不取出栏日或今天")
    void porkAgeUsesReceptionDay() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setPigEarNo(EAR_NO);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        LocalDateTime marketDate = LocalDateTime.of(2026, 11, 4, 9, 0);
        when(traceEventMapper.selectList(any(Wrapper.class)))
            .thenReturn(List.of(event("marketing", marketDate, null)));
        Pig pig = new Pig();
        pig.setId(PIG_ID);
        pig.setBirthDate(LocalDate.of(2025, 11, 1));
        when(pigMapper.selectOne(any(Wrapper.class))).thenReturn(pig);
        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Shanghai");
        LocalDateTime receiveDate = LocalDateTime.of(2026, 11, 6, 0, 10);
        java.util.Date marketing = java.util.Date.from(marketDate.atZone(zone).toInstant());
        var reception = new org.dromara.djs.warehouse.cross.domain.vo.PigReceptionAgeVo();
        reception.setReceiveTime(java.util.Date.from(receiveDate.atZone(zone).toInstant()));
        reception.setBirthDate(LocalDate.of(2025, 11, 1));
        reception.setAgeDays(370);
        when(pigReceptionMapper.selectReceptionAge(EAR_NO, marketing)).thenReturn(reception);

        PublicTraceVo first = service.getByProduceCode(PORK_CODE);
        assertThat(first.getPig().getAgeDays()).isEqualTo(370);
        assertThat(first.getPig().getReceiveDate()).isEqualTo(receiveDate);
        assertThat(first.getPig().getBirthDate()).isEqualTo(LocalDate.of(2025, 11, 1));
        assertThat(first.getPig().getMarketDate()).isEqualTo(marketDate);

        when(pigReceptionMapper.selectReceptionAge(EAR_NO, marketing)).thenReturn(null);
        PublicTraceVo noReception = service.getByProduceCode(PORK_CODE);
        assertThat(noReception.getPig().getAgeDays()).isNull();
        assertThat(noReception.getPig().getReceiveDate()).isNull();

        reception.setBirthDate(null);
        reception.setAgeDays(null);
        when(pigReceptionMapper.selectReceptionAge(EAR_NO, marketing)).thenReturn(reception);
        PublicTraceVo noBirthday = service.getByProduceCode(PORK_CODE);
        assertThat(noBirthday.getPig().getAgeDays()).isNull();
        assertThat(noBirthday.getPig().getBirthDate()).isNull();
        assertThat(noBirthday.getPig().getReceiveDate()).isEqualTo(receiveDate);
    }

    @Test
    @DisplayName("公开追溯父母生日未知时不把引种时长当作日龄")
    void pedigreeDoesNotUseIntroductionDateAsBirthday() {
        TraceCode code = new TraceCode();
        code.setProduceCode(PORK_CODE);
        code.setCodeType("pork");
        code.setPigEarNo(EAR_NO);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        Pig pig = new Pig();
        pig.setId(PIG_ID);
        when(pigMapper.selectOne(any(Wrapper.class))).thenReturn(pig);
        PedigreeVo pedigree = new PedigreeVo();
        pedigree.setSirePigId(PIG_ID + 1);
        pedigree.setSireEarNo("SIRE-INTRO-ONLY");
        pedigree.setSireAgeDays(309);
        pedigree.setDamPigId(PIG_ID + 2);
        pedigree.setDamEarNo("DAM-INTRO-ONLY");
        pedigree.setDamAgeDays(309);
        pedigree.setDamParity(3);
        when(sowDetailService.queryPedigree(PIG_ID)).thenReturn(pedigree);
        Pig sire = new Pig();
        sire.setIntroduceDate(LocalDate.of(2026, 1, 1));
        Pig dam = new Pig();
        dam.setIntroduceDate(LocalDate.of(2026, 1, 1));
        when(pigMapper.selectById(PIG_ID + 1)).thenReturn(sire);
        when(pigMapper.selectById(PIG_ID + 2)).thenReturn(dam);

        PublicTraceVo.PedigreeBlock unknown = service.getByProduceCode(PORK_CODE).getPedigree();
        assertThat(unknown.getSireAgeDays()).isNull();
        assertThat(unknown.getDamAgeDays()).isNull();
        assertThat(unknown.getDamParity()).isEqualTo(3);

        dam.setBirthDate(LocalDate.of(2024, 6, 1));
        PublicTraceVo.PedigreeBlock partial = service.getByProduceCode(PORK_CODE).getPedigree();
        assertThat(partial.getSireAgeDays()).isNull();
        assertThat(partial.getDamAgeDays()).isEqualTo(309);
    }

    // ============================ 不存在 ============================

    @Test
    @DisplayName("追溯码不存在：返 null（controller 转友好响应）")
    void getByProduceCode_notFound_returnsNull() {
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        PublicTraceVo vo = service.getByProduceCode("T-bogus-code");
        assertThat(vo).isNull();
    }

    // ============================ 辅助 ============================

    private TraceEvent event(String content, LocalDateTime time, Long operatorId) {
        TraceEvent e = new TraceEvent();
        e.setProduceCode(PORK_CODE);
        e.setTraceContent(content);
        e.setTraceTime(time);
        e.setOperatorId(operatorId);
        return e;
    }

    // ============================ V7 row101：外购批次的种植记录 ============================

    private static final Long SOURCE_CROP_ID = 60001L;
    private static final Date OUTSOURCE_PACK_TIME =
        java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 25, 9, 0));

    /** 一张带地块的果蔬码 + 打包记录（原材料 = {@link #MATERIAL_ID}）；追溯码自身没有采摘日期。 */
    private void stubPackedVegCode() {
        TraceCode code = new TraceCode();
        code.setProduceCode(VEG_CODE);
        code.setCodeType("veg");
        code.setProductId(PRODUCT_ID);
        code.setPlotId(PLOT_ID);
        when(traceCodeMapper.selectOne(any(Wrapper.class))).thenReturn(code);
        when(traceEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        ProductProduction pack = new ProductProduction();
        pack.setTraceCode(VEG_CODE);
        pack.setMaterialId(MATERIAL_ID);
        pack.setProduceTime(OUTSOURCE_PACK_TIME);
        when(productProductionMapper.selectOne(any(Wrapper.class))).thenReturn(pack);
    }

    private static PlantingRecord sourcePlanting() {
        PlantingRecord planting = new PlantingRecord();
        planting.setPlotId(PLOT_ID);
        planting.setCropId(SOURCE_CROP_ID);
        planting.setPlantDate(java.sql.Date.valueOf(LocalDate.of(2026, 5, 10)));
        planting.setHarvestDate(java.sql.Date.valueOf(LocalDate.of(2026, 6, 5)));
        planting.setDataDate(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 5, 20, 59, 0)));
        return planting;
    }

    private static LocalDateTime nodeTime(PublicTraceVo vo, String content) {
        return vo.getTimeline().stream().filter(n -> content.equals(n.getTraceContent()))
            .map(PublicTraceVo.TimelineNode::getTraceTime).findFirst().orElse(null);
    }

    private List<AbstractWrapper<?, ?, ?>> capturedPlantingQueries(int times) {
        ArgumentCaptor<Wrapper> cap = ArgumentCaptor.forClass(Wrapper.class);
        Mockito.verify(plantingRecordMapper, Mockito.times(times)).selectOne(cap.capture());
        return cap.getAllValues().stream()
            .<AbstractWrapper<?, ?, ?>>map(w -> (AbstractWrapper<?, ?, ?>) w).toList();
    }

    /** 收窄之前的两条种植记录查询（精确按产品 → 退化按地块），逐字对照用。 */
    private static List<LambdaQueryWrapper<PlantingRecord>> unnarrowedQueries(LocalDate batchDate) {
        LambdaQueryWrapper<PlantingRecord> exact = new LambdaQueryWrapper<PlantingRecord>()
            .eq(PlantingRecord::getPlotId, PLOT_ID)
            .le(PlantingRecord::getHarvestDate, batchDate)
            .orderByDesc(PlantingRecord::getHarvestDate)
            .orderByDesc(PlantingRecord::getId)
            .last("limit 1")
            .eq(PlantingRecord::getProductId, PRODUCT_ID);
        LambdaQueryWrapper<PlantingRecord> byPlot = new LambdaQueryWrapper<PlantingRecord>()
            .eq(PlantingRecord::getPlotId, PLOT_ID)
            .le(PlantingRecord::getHarvestDate, batchDate)
            .orderByDesc(PlantingRecord::getHarvestDate)
            .orderByDesc(PlantingRecord::getId)
            .last("limit 1");
        return List.of(exact, byPlot);
    }

    private static void assertSameQueries(List<AbstractWrapper<?, ?, ?>> actual,
                                          List<LambdaQueryWrapper<PlantingRecord>> expected) {
        assertThat(actual).hasSameSizeAs(expected);
        for (int i = 0; i < expected.size(); i++) {
            assertThat(actual.get(i).getTargetSql()).isEqualTo(expected.get(i).getTargetSql());
            assertThat(actual.get(i).getParamNameValuePairs()).isEqualTo(expected.get(i).getParamNameValuePairs());
        }
    }

    @Test
    @DisplayName("V7 row101·外购批次（无采摘入库 + 本地块有外购入库）：种植记录限定在配置原料对应的作物里")
    void outsourceBatch_plantingNarrowedToSourceCrop() {
        stubPackedVegCode();
        when(stockFlowMapper.selectOne(any(Wrapper.class))).thenReturn(pickFlow(PICK_LOCATION_ID), (StockFlow) null);
        when(plantingRecordMapper.selectOutsourceSourceCropIds(MATERIAL_ID, PLOT_ID, OUTSOURCE_PACK_TIME))
            .thenReturn(List.of(SOURCE_CROP_ID));
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenReturn((PlantingRecord) null, sourcePlanting());

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        for (AbstractWrapper<?, ?, ?> w : capturedPlantingQueries(2)) {
            assertThat(w.getTargetSql()).contains("crop_id IN (?)");
            assertThat(w.getParamNameValuePairs().values()).contains(PLOT_ID, SOURCE_CROP_ID);
        }
        // 种植 / 采摘节点来自来源作物那一茬：种植日 + 开采时刻
        assertThat(nodeTime(vo, "sowing")).isEqualTo(LocalDateTime.of(2026, 5, 10, 0, 0));
        assertThat(nodeTime(vo, "harvest")).isEqualTo(LocalDateTime.of(2026, 6, 5, 20, 59, 0));
    }

    @Test
    @DisplayName("V7 row101·外购批次收窄后查不到种植记录：不回退去取别的作物，种植和采摘节点不显示")
    void outsourceBatch_noRecordForSourceCrop_noFallbackToOtherCrop() {
        stubPackedVegCode();
        when(stockFlowMapper.selectOne(any(Wrapper.class))).thenReturn(pickFlow(PICK_LOCATION_ID), (StockFlow) null);
        when(plantingRecordMapper.selectOutsourceSourceCropIds(MATERIAL_ID, PLOT_ID, OUTSOURCE_PACK_TIME))
            .thenReturn(List.of(SOURCE_CROP_ID));
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        // 按采摘日 / 按种植日各两条（精确产品 + 仅地块），条条带来源作物
        for (AbstractWrapper<?, ?, ?> w : capturedPlantingQueries(4)) {
            assertThat(w.getTargetSql()).contains("crop_id IN (?)");
        }
        assertThat(nodeTime(vo, "sowing")).isNull();
        assertThat(nodeTime(vo, "harvest")).isNull();
        assertThat(nodeTime(vo, "pack")).isNotNull();
    }

    @Test
    @DisplayName("V7 row101·有采摘入库的批次：不查外购来源，种植记录查询与收窄前逐字一致")
    void harvestedBatch_plantingQueryUnchanged() {
        stubPackedVegCode();
        StockFlow inbound = new StockFlow();
        inbound.setFlowDate(java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 6, 20, 16, 40, 0)));
        when(stockFlowMapper.selectOne(any(Wrapper.class))).thenReturn(pickFlow(PICK_LOCATION_ID), inbound);
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenReturn((PlantingRecord) null, sourcePlanting());

        PublicTraceVo vo = service.getByProduceCode(VEG_CODE);

        Mockito.verify(plantingRecordMapper, Mockito.never()).selectOutsourceSourceCropIds(any(), any(), any());
        assertSameQueries(capturedPlantingQueries(2), unnarrowedQueries(LocalDate.of(2026, 6, 20)));
        assertThat(nodeTime(vo, "harvest")).isEqualTo(LocalDateTime.of(2026, 6, 20, 16, 40, 0));
    }

    @Test
    @DisplayName("V7 row101·没有采摘入库但本地块也没有外购入库：种植记录查询与收窄前逐字一致")
    void noHarvestNoPurchase_plantingQueryUnchanged() {
        stubPackedVegCode();
        when(stockFlowMapper.selectOne(any(Wrapper.class))).thenReturn(pickFlow(PICK_LOCATION_ID), (StockFlow) null);
        when(plantingRecordMapper.selectOutsourceSourceCropIds(MATERIAL_ID, PLOT_ID, OUTSOURCE_PACK_TIME))
            .thenReturn(List.of());
        when(plantingRecordMapper.selectOne(any(Wrapper.class))).thenReturn((PlantingRecord) null, sourcePlanting());

        service.getByProduceCode(VEG_CODE);

        assertSameQueries(capturedPlantingQueries(2), unnarrowedQueries(LocalDate.of(2026, 6, 25)));
    }
}
