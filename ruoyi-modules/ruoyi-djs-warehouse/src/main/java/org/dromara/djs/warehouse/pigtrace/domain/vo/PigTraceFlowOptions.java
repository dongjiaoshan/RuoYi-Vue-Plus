package org.dromara.djs.warehouse.pigtrace.domain.vo;

import lombok.Data;

import java.util.List;

public record PigTraceFlowOptions(List<Option> locations, List<Option> outDests, List<Option> stores) {

    public record Option(String value, String label) {
    }

    @Data
    public static class Values {
        private String locationId;
        private String locationName;
        private String outDest;
        private String storeId;
        private String storeName;
    }
}
