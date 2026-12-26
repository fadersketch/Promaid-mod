package com.maidsmart.angel;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;

/**
 * R2044：空中施法动作服务端状态与双树共用的片段名映射。
 *
 * <p>服务端只记录“哪一个圣咏、第几次施法、视觉时间轴走到哪一拍”，
 * 客户端按自身武器（圣咏之弓 / 霜翼）选择对应的持弓或持枪片段。
 * 前摇 / 蓄力开始时从片段 0 拍起播；瞬发直接从释放拍起播；收招后按时长自然结束。
 */
public final class AngelSpellAnimations {

    public static final int NONE = 0;
    private static final int TAIL_TICKS = 18;
    private static final int NON_ULTIMATE_WINDUP = 20;
    private static final int ULTIMATE_CHARGE = 200;
    private static final int NON_ULTIMATE_DURATION = 38;
    private static final int ULTIMATE_DURATION = 218;

    /** 与 R2028 审片片号同序：1..8。 */
    private static final String[] NAMES = {
            "lotus_bloom", "lens_volley", "lotus_pillar", "starlens_rain",
            "lens_lance", "lotus_sea", "mirror_orbit", "star_lotus_verdict"
    };

    private static final Map<String, Integer> IDS = new ConcurrentHashMap<>();
    private static final Map<UUID, State> ACTIVE = new ConcurrentHashMap<>();
    private static final AtomicInteger SERIAL = new AtomicInteger();

    static {
        for (int i = 0; i < NAMES.length; i++) {
            IDS.put(NAMES[i], i + 1);
            IDS.put("maid_smart:" + NAMES[i], i + 1);
        }
    }

    private static final class State {
        final int spell;
        final int serial;
        final long visualStart;
        final long end;
        /** R2061：施法方向参考点（世界坐标；NaN = 无参考点，回退施法起始朝向）。 */
        final double faceX;
        final double faceY;
        final double faceZ;
        final float fallbackYaw;
        final float fallbackPitch;

        State(int spell, int serial, long visualStart, long end,
              double faceX, double faceY, double faceZ,
              float fallbackYaw, float fallbackPitch) {
            this.spell = spell;
            this.serial = serial;
            this.visualStart = visualStart;
            this.end = end;
            this.faceX = faceX;
            this.faceY = faceY;
            this.faceZ = faceZ;
            this.fallbackYaw = fallbackYaw;
            this.fallbackPitch = fallbackPitch;
        }
    }

    private AngelSpellAnimations() {
    }

    /** 把法术 id（带不带命名空间均可）映射到 1..8；未知返回 0。 */
    public static int indexOf(String spellId) {
        if (spellId == null) {
            return NONE;
        }
        Integer id = IDS.get(spellId);
        if (id == null && spellId.indexOf(':') >= 0) {
            id = IDS.get(spellId.substring(spellId.indexOf(':') + 1));
        }
        return id == null ? NONE : id;
    }

    public static boolean isUltimate(int spell) {
        return spell == 7 || spell == 8;
    }

    public static int peakTick(int spell) {
        return isUltimate(spell) ? ULTIMATE_CHARGE : NON_ULTIMATE_WINDUP;
    }

    public static int durationTicks(int spell) {
        return isUltimate(spell) ? ULTIMATE_DURATION : NON_ULTIMATE_DURATION;
    }

    /** 客户端片段名：例如 flight_lotus_bloom_bow / flight_mirror_orbit_gun。 */
    public static String flightClip(int spell, boolean bow) {
        if (spell < 1 || spell > NAMES.length) {
            return null;
        }
        return "flight_" + NAMES[spell - 1] + (bow ? "_bow" : "_gun");
    }

    /** R2061：切磋保护开启且玩家切磋时的悬空施法片段名（R2026 会话 8 段）。 */
    public static String seraphClip(int spell) {
        if (spell < 1 || spell > NAMES.length) {
            return null;
        }
        return "seraph_" + NAMES[spell - 1];
    }

    /** 非瞬发前摇（切磋 20 拍）或大招蓄力（200 拍）开始。 */
    public static void beginWindup(LivingEntity caster, String spellId, int windupTicks) {
        beginWindupAt(caster, spellId, windupTicks, Double.NaN, Double.NaN, Double.NaN);
    }

    /** R2061：带施法方向参考点的前摇/蓄力开始（供切磋保护开启且玩家切磋时锁定朝向）。 */
    public static void beginWindupAt(LivingEntity caster, String spellId, int windupTicks,
                                     double faceX, double faceY, double faceZ) {
        if (!(caster instanceof EntityBulletAngel angel) || !(angel.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        int spell = indexOf(spellId);
        if (spell == NONE) {
            return;
        }
        long now = server.m_46467_();
        int peak = peakTick(spell);
        int ticks = Math.max(0, windupTicks);
        // 视觉轴在释放拍对齐峰顶：前摇开始时从 0 拍起，若传入窗口与标准峰顶不同则平移起始刻度。
        long visualStart = now + ticks - peak;
        State state = new State(spell, SERIAL.incrementAndGet(), visualStart, now + ticks + TAIL_TICKS,
                faceX, faceY, faceZ, angel.m_146908_(), angel.m_146909_());
        ACTIVE.put(angel.m_20148_(), state);
        AngelStateNetworking.send(angel);
    }

    /** 瞬发：服务端立刻结算，视觉轴直接跳到释放拍，再播收招。 */
    public static void instant(LivingEntity caster, String spellId) {
        instantAt(caster, spellId, Double.NaN, Double.NaN, Double.NaN);
    }

    /** R2061：带施法目标的瞬发（朝向参考取目标躯干中心）。 */
    public static void instant(LivingEntity caster, String spellId, LivingEntity target) {
        if (target != null) {
            instantAt(caster, spellId, target.m_20185_(),
                    target.m_20186_() + target.m_20206_() * 0.5D, target.m_20189_());
        } else {
            instant(caster, spellId);
        }
    }

    /** R2061：带施法方向参考点的瞬发。 */
    public static void instantAt(LivingEntity caster, String spellId,
                                 double faceX, double faceY, double faceZ) {
        if (!(caster instanceof EntityBulletAngel angel) || !(angel.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        int spell = indexOf(spellId);
        if (spell == NONE) {
            return;
        }
        long now = server.m_46467_();
        long visualStart = now - peakTick(spell);
        State state = new State(spell, SERIAL.incrementAndGet(), visualStart, now + TAIL_TICKS,
                faceX, faceY, faceZ, angel.m_146908_(), angel.m_146909_());
        ACTIVE.put(angel.m_20148_(), state);
        AngelStateNetworking.send(angel);
    }

    /** 取消当前施法动作（打断、换段、死亡、退场等）。 */
    public static void clear(LivingEntity caster) {
        if (!(caster instanceof EntityBulletAngel angel)
                || !(angel.m_9236_() instanceof ServerLevel)) {
            return;
        }
        if (ACTIVE.remove(angel.m_20148_()) != null) {
            AngelStateNetworking.send(angel);
        }
    }

    public static void clear(UUID caster) {
        if (caster != null) {
            ACTIVE.remove(caster);
        }
    }

    /** R2045：是否仍处于技能施法动作窗口（前摇/释放/收招；已过期视为结束）。 */
    public static boolean isActive(EntityBulletAngel angel) {
        if (angel == null) {
            return false;
        }
        State state = ACTIVE.get(angel.m_20148_());
        if (state == null) {
            return false;
        }
        long now = angel.m_9236_().m_46467_();
        if (now > state.end) {
            ACTIVE.remove(angel.m_20148_(), state);
            return false;
        }
        return true;
    }

    /** 给状态包读取的当前快照：{法术 1..8, 施法序号, 已过视觉拍数}。 */
    public static int[] snapshot(EntityBulletAngel angel, long now) {
        if (angel == null) {
            return new int[] {NONE, 0, 0};
        }
        State state = ACTIVE.get(angel.m_20148_());
        if (state == null) {
            return new int[] {NONE, 0, 0};
        }
        if (now > state.end) {
            ACTIVE.remove(angel.m_20148_(), state);
            return new int[] {NONE, 0, 0};
        }
        int duration = durationTicks(state.spell);
        int elapsed = (int) Math.max(0L, Math.min(duration, now - state.visualStart));
        return new int[] {state.spell, state.serial, elapsed};
    }

    /**
     * R2061：切磋保护开启且玩家处于玩家切磋模式时，施法动作窗口内持续面向施法方向
     * （服务端逐拍调用，写入实体/头/体朝向）。保护关闭、非玩家切磋或施法窗口结束时不做任何事。
     */
    public static void applyDuelCastFacing(EntityBulletAngel angel) {
        if (angel == null || !angel.isPlayerDuel() || !AngelRules.duelProtection()) {
            return;
        }
        State state = ACTIVE.get(angel.m_20148_());
        if (state == null) {
            return;
        }
        long now = angel.m_9236_().m_46467_();
        if (now > state.end) {
            ACTIVE.remove(angel.m_20148_(), state);
            return;
        }
        float yaw = state.fallbackYaw;
        float pitch = state.fallbackPitch;
        if (!Double.isNaN(state.faceX) && !Double.isNaN(state.faceY) && !Double.isNaN(state.faceZ)) {
            double dx = state.faceX - angel.m_20185_();
            double dy = state.faceY - angel.m_20188_();
            double dz = state.faceZ - angel.m_20189_();
            double flat = Math.sqrt(dx * dx + dz * dz);
            if (flat > 1.0E-4D || Math.abs(dy) > 1.0E-4D) {
                yaw = (float) (Math.toDegrees(Math.atan2(dz, dx))) - 90.0F;
                pitch = (float) (-Math.toDegrees(Math.atan2(dy, flat)));
            }
        }
        angel.m_146922_(yaw);
        angel.m_146926_(pitch);
        angel.f_19859_ = yaw;
        angel.f_19860_ = pitch;
        angel.m_5616_(yaw);
        angel.m_5618_(yaw);
    }

    public static void clearAll() {
        ACTIVE.clear();
    }
}
