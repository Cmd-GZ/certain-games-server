package com.disaster.disaster;

/** 一个灾难实例。每次被抽到时创建一个新对象，start/pulse/stop 都只服务这一轮激活。 */
public interface Disaster {

    DisasterDef def();

    /** 灾难降临：广播、生成实体、申请世界改动都可以在这里做。 */
    void start(DisasterContext ctx);

    /** 每秒调用一次，直到持续时长到期或对局结束。 */
    void pulse(DisasterContext ctx);

    /** 只放额外收尾（实体、药水、重力、缩放由 ctx.cleanup() 统一处理）。 */
    default void stop(DisasterContext ctx) {
    }
}
