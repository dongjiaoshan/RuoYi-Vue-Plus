package org.dromara.djs.breed.core.service.impl;

import lombok.RequiredArgsConstructor;
import org.dromara.djs.breed.core.service.AgeBucketing;
import org.dromara.djs.breed.core.service.IAgeBucketingService;
import org.dromara.djs.breed.production.domain.vo.FattenAgeStageVo;
import org.dromara.djs.breed.production.service.IFattenAgeStageService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 分档规则（客户 6/14、6/15 反馈；生产指标导出 D-0239 沿用）：
 * <ul>
 *   <li>仔猪：日龄 6 段 1-5/6-10/11-15/16-20/21-25/25日以上（0 日龄落第一段）。</li>
 *   <li>后备：按出生周龄 6 段 15周以下/16-20/21-25/26-30/31-35/36周以上，上界按「周数 × 7 + 6」天，整周内落同段。</li>
 *   <li>育肥：读后台「育肥日龄阶段配置」，n 个配置段 +「{末段截止}日以上」；不足首段起始的并入首段。配置为空时用默认 5 段。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class AgeBucketingServiceImpl implements IAgeBucketingService {

    private final IFattenAgeStageService fattenAgeStageService;

    @Override
    public AgeBucketing forPigType(String pigType) {
        if (PIGLET.equals(pigType)) {
            return new AgeBucketing(new String[]{"1-5日", "6-10日", "11-15日", "16-20日", "21-25日", "25日以上"},
                new long[]{5, 10, 15, 20, 25});
        }
        if (RESERVE.equals(pigType)) {
            return new AgeBucketing(new String[]{"15周以下", "16-20周", "21-25周", "26-30周", "31-35周", "36周以上"},
                new long[]{15 * 7 + 6, 20 * 7 + 6, 25 * 7 + 6, 30 * 7 + 6, 35 * 7 + 6});
        }
        if (FATTENING.equals(pigType)) {
            AgeBucketing fatten = fattening(fattenAgeStageService.queryList());
            if (fatten != null) {
                return fatten;
            }
        }
        return new AgeBucketing(new String[]{"0-30天", "31-60天", "61-90天", "91-180天", "180天以上"},
            new long[]{30, 60, 90, 180});
    }

    /** 由育肥日龄阶段配置构建分档；配置为空或全为无效行时返回 null。 */
    static AgeBucketing fattening(List<FattenAgeStageVo> stages) {
        if (stages == null || stages.isEmpty()) {
            return null;
        }
        List<FattenAgeStageVo> valid = new ArrayList<>();
        for (FattenAgeStageVo s : stages) {
            if (s.getStartAge() != null && s.getEndAge() != null && s.getEndAge() >= s.getStartAge()) {
                valid.add(s);
            }
        }
        if (valid.isEmpty()) {
            return null;
        }
        String[] labels = new String[valid.size() + 1];
        long[] upper = new long[valid.size()];
        for (int i = 0; i < valid.size(); i++) {
            labels[i] = valid.get(i).getStartAge() + "-" + valid.get(i).getEndAge() + "日";
            upper[i] = valid.get(i).getEndAge();
        }
        labels[valid.size()] = valid.get(valid.size() - 1).getEndAge() + "日以上";
        return new AgeBucketing(labels, upper);
    }
}
