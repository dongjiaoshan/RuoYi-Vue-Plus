package org.dromara.djs.plant.indicator.job;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.dromara.djs.common.job.DjsJobRegistry;
import org.dromara.djs.common.job.DjsJobRunner;
import org.dromara.djs.plant.indicator.service.FirstHarvestRemarkService;
import org.dromara.djs.plant.indicator.service.ProductionIndicatorService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

@Component
@RequiredArgsConstructor
public class FirstHarvestRemarkJob {

    private static final String JOB_NAME = "plant-first-harvest-remark";

    private final FirstHarvestRemarkService service;
    private final DjsJobRegistry registry;

    @PostConstruct
    public void register() {
        registry.register(JOB_NAME, service::refresh);
    }

    @Scheduled(cron = "0 35 0 * * ?", zone = ProductionIndicatorService.BUSINESS_ZONE)
    public void refresh() {
        LocalDate yesterday = LocalDate.now(ZoneId.of(ProductionIndicatorService.BUSINESS_ZONE)).minusDays(1);
        DjsJobRunner.runForDate(JOB_NAME, DjsJobRunner.DEFAULT_TENANT, yesterday,
            DjsJobRunner.TRIGGER_SCHEDULE, service::refresh);
    }
}
