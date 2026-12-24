package org.dromara.djs.plant.crop.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import cn.hutool.core.util.StrUtil;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.djs.common.base.DjsBaseServiceImpl;
import org.dromara.djs.common.image.service.ImageUrlResolver;
import org.dromara.djs.plant.crop.domain.CropInfo;
import org.dromara.djs.plant.crop.domain.bo.CropInfoBo;
import org.dromara.djs.plant.crop.domain.query.CropInfoQuery;
import org.dromara.djs.plant.crop.domain.vo.CropFarmworkVo;
import org.dromara.djs.plant.crop.domain.vo.CropInfoVo;
import org.dromara.djs.plant.crop.domain.vo.CropPlantingRecordVo;
import org.dromara.djs.plant.crop.domain.vo.CropPlantingStatVo;
import org.dromara.djs.plant.crop.domain.vo.CropProductVo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.crop.mapper.CropProductMapper;
import org.dromara.djs.plant.crop.service.ICropInfoService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 作物 Service 实现（PLT-MD-001）。
 *
 * <p>删除前校验：D8 阶段 stub。t_plant_plant_plan / t_plant_pick_activity 在 D9+ 落地后启用。</p>
 *
 * @author djs
 * @since PLT-MD-001
 */
@Slf4j
@Service
public class CropInfoServiceImpl extends DjsBaseServiceImpl<CropInfoMapper, CropInfo> implements ICropInfoService {

    /**
     * 作物图分类键（作物无 belong_type，传固定值保持批量解析签名一致）。
     */
    private static final String CROP_BELONG_TYPE = "vegetable";

    private final ImageUrlResolver imageUrlResolver;
    private final CropProductMapper cropProductMapper;

    public CropInfoServiceImpl(CropInfoMapper baseMapper,
                               ImageUrlResolver imageUrlResolver,
                               CropProductMapper cropProductMapper) {
        super(baseMapper);
        this.imageUrlResolver = imageUrlResolver;
        this.cropProductMapper = cropProductMapper;
    }

    @Override
    public TableDataInfo<CropInfoVo> queryPageList(CropInfoQuery query, PageQuery pageQuery) {
        LambdaQueryWrapper<CropInfo> wrapper = buildQueryWrapper(query);
        Page<CropInfoVo> page = baseMapper.selectVoPage(pageQuery.build(), wrapper);
        fillImageUrls(page.getRecords());
        fillPlantingStats(page.getRecords());
        fillRelatedProductNames(page.getRecords());
        return TableDataInfo.build(page);
    }

    @Override
    public List<CropInfoVo> queryList(CropInfoQuery query) {
        List<CropInfoVo> list = baseMapper.selectVoList(buildQueryWrapper(query));
        fillImageUrls(list);
        fillRelatedProductNames(list);
        return list;
    }

    @Override
    public CropInfoVo queryById(Long id) {
        CropInfoVo vo = baseMapper.selectVoById(id);
        if (vo != null) {
            fillImageUrls(List.of(vo));
            fillRelatedProductNames(List.of(vo));
        }
        return vo;
    }

    @Override
    public int insertByBo(CropInfoBo bo) {
        CropInfo entity = toEntity(bo);
        if (entity == null) {
            throw new ServiceException("作物入参转换失败");
        }
        validateNeedsTransplant(entity.getNeedsTransplant());
        if (entity.getNeedsTransplant() == null) {
            entity.setNeedsTransplant(0);
        }
        // 作物图只来自「作物配置」表单手动上传；上传了则标记手动，不传留空（前端占位兜底）
        if (StrUtil.isNotBlank(entity.getImageOssId())) {
            entity.setImageSource(1);
        }
        return baseMapper.insert(entity);
    }

    @Override
    public int updateByBo(CropInfoBo bo) {
        if (bo.getId() == null) {
            throw new ServiceException("作物 ID 不能为空");
        }
        CropInfo exists = baseMapper.selectById(bo.getId());
        if (exists == null) {
            throw new ServiceException("作物不存在或已删除：" + bo.getId());
        }
        CropInfo entity = toEntity(bo);
        if (entity == null) {
            throw new ServiceException("作物入参转换失败");
        }
        validateNeedsTransplant(entity.getNeedsTransplant());
        // crop_code 不允许修改
        entity.setCropCode(exists.getCropCode());
        // 用户在编辑里改了图 → 标记手动（image_source=1）
        if (StrUtil.isNotBlank(entity.getImageOssId())
            && !entity.getImageOssId().equals(exists.getImageOssId())) {
            entity.setImageSource(1);
        }
        return baseMapper.updateById(entity);
    }

    @Override
    public int deleteWithValidByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        // D8 阶段 stub：t_plant_plant_plan / t_plant_pick_activity / t_plant_plant_details 0 行，
        // D9+ PLT-PLAN-001 / PLT-PICK-001 落地后启用：
        //   long active = planMapper.selectCount(... crop_id IN(ids) AND del_flag=0) + ...
        //   if (active > 0) throw new ServiceException("plant.crop.has_business_data");
        return softDelete(ids);
    }

    private void validateNeedsTransplant(Integer value) {
        if (value != null && value != 0 && value != 1) {
            throw new ServiceException("是否需要移栽只能填 0 或 1");
        }
    }

    protected CropInfo toEntity(CropInfoBo bo) {
        return MapstructUtils.convert(bo, CropInfo.class);
    }

    /**
     * 批量回填作物 imageUrl（IMG-LIB-001 4 层 resolver，禁 N+1）。作物 L2 兜底统一走 vegetable 默认图。
     */
    private void fillImageUrls(List<CropInfoVo> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        List<ImageUrlResolver.Item> items = new ArrayList<>(records.size());
        for (CropInfoVo vo : records) {
            items.add(new ImageUrlResolver.Item(vo.getImageOssId(), CROP_BELONG_TYPE));
        }
        List<String> urls = imageUrlResolver.resolveList(items);
        if (urls.size() != records.size()) {
            return;
        }
        for (int i = 0; i < records.size(); i++) {
            records.get(i).setImageUrl(urls.get(i));
        }
    }

    /**
     * 批量回填作物派生统计（历史种植次数 / 平均亩产 / 最大亩产，按 crop_id 聚合 t_plant_plant_details）。
     *
     * <p>一次性 IN 查询所有 cropId 的聚合行（禁 N+1）；无种植记录的作物兜底 0 / null。</p>
     */
    private void fillPlantingStats(List<CropInfoVo> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        List<Long> cropIds = records.stream()
            .map(CropInfoVo::getId)
            .filter(java.util.Objects::nonNull)
            .distinct()
            .collect(Collectors.toList());
        if (cropIds.isEmpty()) {
            return;
        }
        List<CropPlantingStatVo> stats = baseMapper.selectPlantingStats(cropIds);
        Map<Long, CropPlantingStatVo> statMap = stats.stream()
            .collect(Collectors.toMap(CropPlantingStatVo::getCropId, Function.identity(), (a, b) -> a));
        for (CropInfoVo vo : records) {
            CropPlantingStatVo stat = statMap.get(vo.getId());
            if (stat != null) {
                vo.setHistoryPlantCount(stat.getHistoryPlantCount());
                vo.setAvgYield(stat.getAvgYield());
                vo.setMaxYield(stat.getMaxYield());
            } else {
                vo.setHistoryPlantCount(0L);
            }
        }
    }

    /**
     * 批量回填关联产品名称：作物产品配置（t_plant_crop_product）里的产品名按配置顺序用「、」拼接，禁 N+1。
     *
     * <p>一次 IN 查完；产品已删的配置行 {@link CropProductMapper#selectByCropIds} 不返回。没配产品留 null。</p>
     */
    private void fillRelatedProductNames(List<CropInfoVo> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        List<Long> cropIds = records.stream()
            .map(CropInfoVo::getId)
            .filter(java.util.Objects::nonNull)
            .distinct()
            .collect(Collectors.toList());
        if (cropIds.isEmpty()) {
            return;
        }
        Map<Long, String> nameMap = cropProductMapper.selectByCropIds(cropIds).stream()
            .filter(cp -> cp.getProductName() != null)
            .collect(Collectors.groupingBy(CropProductVo::getCropId, java.util.LinkedHashMap::new,
                Collectors.mapping(CropProductVo::getProductName, Collectors.joining("、"))));
        for (CropInfoVo vo : records) {
            vo.setRelatedProductName(nameMap.get(vo.getId()));
        }
    }

    @Override
    public List<CropPlantingRecordVo> listPlantingByCrop(Long cropId) {
        if (cropId == null) {
            return new ArrayList<>();
        }
        return baseMapper.selectPlantingRecordsByCrop(cropId);
    }

    @Override
    public List<CropFarmworkVo> listFarmworkByCrop(Long cropId) {
        if (cropId == null) {
            return new ArrayList<>();
        }
        return baseMapper.selectFarmworkByCrop(cropId);
    }

    private LambdaQueryWrapper<CropInfo> buildQueryWrapper(CropInfoQuery query) {
        LambdaQueryWrapper<CropInfo> wrapper = new LambdaQueryWrapper<>();
        if (query == null) {
            return wrapper.orderByDesc(CropInfo::getUpdateTime).orderByDesc(CropInfo::getId);
        }
        Map<String, Object> params = query.getParams();
        Object beginTime = params == null ? null : params.get("beginTime");
        Object endTime = params == null ? null : params.get("endTime");
        wrapper.eq(StringUtils.isNotBlank(query.getCropCode()), CropInfo::getCropCode, query.getCropCode())
            .like(StringUtils.isNotBlank(query.getCropName()), CropInfo::getCropName, query.getCropName())
            .like(StringUtils.isNotBlank(query.getVarietyName()), CropInfo::getVarietyName, query.getVarietyName())
            .like(StringUtils.isNotBlank(query.getVarietyOrigin()), CropInfo::getVarietyOrigin, query.getVarietyOrigin())
            .like(StringUtils.isNotBlank(query.getCropFamily()), CropInfo::getCropFamily, query.getCropFamily())
            .like(StringUtils.isNotBlank(query.getCropGenus()), CropInfo::getCropGenus, query.getCropGenus())
            .like(StringUtils.isNotBlank(query.getPlantingSeason()), CropInfo::getPlantingSeason, query.getPlantingSeason())
            .eq(query.getUpdateBy() != null, CropInfo::getUpdateBy, query.getUpdateBy())
            .between(beginTime != null && endTime != null, CropInfo::getUpdateTime, beginTime, endTime);
        if (query.getHasOrganic() != null) {
            String existsSql = "EXISTS (SELECT 1 FROM t_plant_crop_organic_rel rel JOIN t_plant_crop_organic o ON o.id = rel.organic_id AND o.del_flag = '0' WHERE rel.crop_id = t_plant_crop_info.id AND rel.del_flag = '0')";
            if (query.getHasOrganic().intValue() == 1) {
                wrapper.apply(existsSql);
            } else if (query.getHasOrganic().intValue() == 2) {
                wrapper.apply("NOT " + existsSql);
            }
        }
        if (query.getOrganicWarning() != null) {
            String warnSql = "EXISTS (SELECT 1 FROM t_plant_crop_organic_rel rel JOIN t_plant_crop_organic o ON o.id = rel.organic_id AND o.del_flag = '0' AND o.is_warning = 1 WHERE rel.crop_id = t_plant_crop_info.id AND rel.del_flag = '0')";
            if (query.getOrganicWarning().intValue() == 1) {
                wrapper.apply(warnSql);
            } else if (query.getOrganicWarning().intValue() == 2) {
                wrapper.apply("NOT " + warnSql);
            }
        }
        wrapper.orderByDesc(CropInfo::getUpdateTime).orderByDesc(CropInfo::getId);
        return wrapper;
    }
}
