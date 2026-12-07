package org.dromara.djs.plant.farm.service;

import lombok.RequiredArgsConstructor;
import org.dromara.djs.common.encoder.BizCodeType;
import org.dromara.djs.common.encoder.IBizCodeGenerator;
import org.dromara.djs.plant.crop.domain.CropInfo;
import org.dromara.djs.plant.crop.mapper.CropInfoMapper;
import org.dromara.djs.plant.farm.domain.FarmRecords;
import org.dromara.djs.plant.plot.domain.PlotInfo;
import org.dromara.djs.plant.plot.mapper.PlotInfoMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 手工农事与种植、采摘流程共用的基础字段和编号。 */
@Component
@RequiredArgsConstructor
public class FarmRecordFields {

    private final IBizCodeGenerator codes;
    private final PlotInfoMapper plots;
    private final CropInfoMapper crops;

    public void populate(FarmRecords r, String farmType, Long plotId, Long cropId, Long plantId,
                         Long farmBy, LocalDate farmDate, String proofOssIds, String remark) {
        populate(r, codes.generate(BizCodeType.FARM_RECORD_NO, Map.of()), farmType,
            plotId, cropId, plantId, farmBy, farmDate, proofOssIds, remark);
    }

    public List<String> allocateRecordNos(int count) {
        return count == 0 ? List.of() : codes.generateBatch(BizCodeType.FARM_RECORD_NO, Map.of(), count);
    }

    public void populate(FarmRecords r, String recordNo, String farmType, Long plotId, Long cropId, Long plantId,
                         Long farmBy, LocalDate farmDate, String proofOssIds, String remark) {
        r.setRecordNo(recordNo);
        r.setFarmType(farmType);
        r.setPlotId(plotId);
        r.setCropId(cropId);
        r.setPlantId(plantId);
        r.setFarmBy(farmBy);
        r.setFarmDate(farmDate);
        r.setProofOssIds(proofOssIds);
        r.setRemark(remark);

        // 冗余 plot_type
        if (plotId != null) {
            PlotInfo plot = plots.selectById(plotId);
            if (plot != null) {
                r.setPlotType(plot.getPlotStatus());
            }
        }
        // 冗余 crop_name
        if (cropId != null) {
            CropInfo crop = crops.selectById(cropId);
            if (crop != null) {
                r.setCropName(crop.getCropName());
            }
        }
        r.setIsWarning(2);
    }
}
