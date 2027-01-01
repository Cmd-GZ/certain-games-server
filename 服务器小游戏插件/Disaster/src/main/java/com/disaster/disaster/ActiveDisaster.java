package com.disaster.disaster;

import com.hub.diagnostics.Failures;

/** 已经处于激活状态的一个灾难。 */
public record ActiveDisaster(Disaster disaster, DisasterDef def, DisasterContext context, long endsAtMs) {
    /** 正常过期、部分启动失败、房间提前关闭都回收同一批资源。 */
    public void close() {
        try {
            disaster.stop(context);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("Disaster.stop/" + def.id(), ex);
        } finally {
            context.cleanup();
        }
    }
}
