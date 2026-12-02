package org.dromara.djs.common.export;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 指标注册表：各板块模块的 classpath:djs-export/&lt;板块&gt;.json。
 * 一行核对表指标或一项看板额外指标为一列，列名、单位、口径都从这里来。
 */
@Component
public class IndicatorRegistry {

    public record DomainColumns(String domain, List<IndicatorColumn> columns) {
    }

    private final Map<String, List<IndicatorColumn>> columns;

    public IndicatorRegistry() {
        this(load());
    }

    IndicatorRegistry(Map<String, List<IndicatorColumn>> columns) {
        this.columns = columns;
    }

    public List<IndicatorColumn> columns(String domain, ExportGranularity granularity) {
        return columns.getOrDefault(domain, List.of()).stream()
            .filter(column -> column.granularity() == granularity)
            .toList();
    }

    private static Map<String, List<IndicatorColumn>> load() {
        ObjectMapper json = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
        Map<String, List<IndicatorColumn>> loaded = new HashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath*:djs-export/*.json")) {
                try (InputStream in = resource.getInputStream()) {
                    DomainColumns domain = json.readValue(in, DomainColumns.class);
                    loaded.put(domain.domain(), List.copyOf(domain.columns()));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取指标注册表失败", e);
        }
        return loaded;
    }
}
