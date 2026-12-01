package com.maidsmart.client;

/**
 * R1777：天使主层的「TLM 基座」——把女仆框架 {@code AnimationRegister} 的优先级与判定语义
 * 抽成纯规则表，供 {@link AngelAnimatable} 在天使覆盖层之后调用。
 *
 * <p>只保留天使实际可达、且重构前已在用的状态：{@code attacked} / {@code swim} /
 * {@code swim_stand} / {@code jump} / {@code run} / {@code walk} / {@code sit} / {@code idle}。
 * {@code sleep}、{@code ladder_*}、{@code boat}/{@code chair}、joy 座位对本实体不可达；
 * {@code death} 由天使演出覆盖层（{@code angel_ascend}/{@code angel_duel_*}）独占。
 * 本轮不新增这些状态，保证 REFACTOR 不改变行为。
 *
 * <p>阈值与迟滞沿用 R1774 的现值：walk 0.03（已在走 0.012）、run 0.30（已在跑 0.24）、
 * swim 0.03（已在游 0.012）。本类无 Minecraft 依赖，两树逐字节一致。
 */
public final class TlmMaidPose {
    public static final String ATTACKED = "attacked";
    public static final String SWIM = "swim";
    public static final String SWIM_STAND = "swim_stand";
    public static final String JUMP = "jump";
    public static final String RUN = "run";
    public static final String WALK = "walk";
    public static final String SIT = "sit";
    public static final String IDLE = "idle";

    private TlmMaidPose() {
    }

    /**
     * 按女仆框架的优先级选基座姿势。
     *
     * @param attackedAllowed 受击姿势可用：站定、未入水、且未超过 R1494 的 20 拍上限
     * @param previous        上一拍主姿势（用于迟滞，不参与 clip 名比较以外的逻辑）
     */
    public static String select(boolean attackedAllowed, boolean inWater, boolean onGround,
                                boolean sitting, double speed, String previous) {
        if (attackedAllowed) {
            return ATTACKED;
        }
        if (inWater) {
            return swimClip(speed, previous);
        }
        if (!onGround) {
            return JUMP;
        }
        if (speed > runOn(previous)) {
            return RUN;
        }
        if (speed > walkOn(previous)) {
            return WALK;
        }
        if (sitting) {
            return SIT;
        }
        return IDLE;
    }

    /** 入水与展翼共用同一条 swim/swim_stand 迟滞。 */
    public static String swimClip(double speed, String previous) {
        return speed > swimOn(previous) ? SWIM : SWIM_STAND;
    }

    public static double walkOn(String previous) {
        return WALK.equals(previous) || RUN.equals(previous) ? 0.012D : 0.03D;
    }

    public static double runOn(String previous) {
        return RUN.equals(previous) ? 0.24D : 0.30D;
    }

    public static double swimOn(String previous) {
        return SWIM.equals(previous) ? 0.012D : 0.03D;
    }
}
