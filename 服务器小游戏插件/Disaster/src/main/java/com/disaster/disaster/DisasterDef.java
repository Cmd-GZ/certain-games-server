package com.disaster.disaster;

import java.util.Set;

/** 灾难定义（静态元数据，来自代码 + config.yml 覆盖）。 */
public record DisasterDef(
        String id,
        String display,
        int defaultDurationSeconds,
        int defaultWeight,
        boolean partyOnly,
        Set<String> incompatible
) {

    public static DisasterDef of(String id, String display, int duration, int weight, String... incompatible) {
        return new DisasterDef(id, display, duration, weight, false, Set.of(incompatible));
    }

    public static DisasterDef party(String id, String display, int duration, int weight, String... incompatible) {
        return new DisasterDef(id, display, duration, weight, true, Set.of(incompatible));
    }
}
