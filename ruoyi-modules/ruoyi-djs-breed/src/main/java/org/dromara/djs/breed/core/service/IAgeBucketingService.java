package org.dromara.djs.breed.core.service;

/** 各猪群的日龄 / 周龄分档（小程序库存分布与生产指标导出同源）。 */
public interface IAgeBucketingService {

    String PIGLET = "piglet";
    String RESERVE = "reserve";
    String FATTENING = "fattening";

    /** 仔猪、后备、育肥按各自规则分档，其他猪群用默认日龄分档。 */
    AgeBucketing forPigType(String pigType);
}
