package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.config.MaidSmartConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Explosion;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * ── 需求原文 ──
 * "mod的TNT也受我们的不破坏方块管辖。"
 */
@Mod.EventBusSubscriber(modid = "promaid")
public final class MaidTntBlastGuard {

    /** 一枚"我们放出去的模组 TNT"：是谁扔的 + 登记到什么时候 */
    private static final class Tracked {
        final EntityMaid maid;
        final long expireAt;

        Tracked(EntityMaid maid, long expireAt) {
            this.maid = maid;
            this.expireAt = expireAt;
        }
    }

    /**
     * 实体 id → 那一枚的登记。
     *
     * 【为什么带过期时间】这一枚会在引信到点时自己消失，我们没有可靠的"它炸了"回调；
     * 一张只增不减的表迟早攒出一堆死 id（而实体 id 会被复用，攒多了还可能误伤同 id 的新实体）。
     * 引信上限 200 tick（面板「投掷 TNT 的引信」的最大值），所以过期时间给到 400 tick——
     * 足够覆盖"扔出去 → 引信烧完 → 炸"的全程，又远短于 id 复用的时间尺度。
     */
    private static final Map<Integer, Tracked> TRACKED = new HashMap<>();
    /** 登记余量（tick）：见 {@link #TRACKED} 的注释 */
    public static final long TRACK_TTL = 400L;
    /** 惰性清理的节流（tick）与上次清理时刻 */
    private static final long SWEEP_INTERVAL = 100L;
    private static long lastSweep = Long.MIN_VALUE;
    /** 日志限频：同一只女仆至多 5 秒一条（这一炸是常态，不节流会把日志刷满） */
    private static final Map<String, Long> LOG_AT = new HashMap<>();
    private static final long LOG_INTERVAL = 100L;

    private MaidTntBlastGuard() {
    }

    /**
     * 记下"这一枚是我们放出去的模组 TNT"——由 {@code MaidBombing.primeTnt} 在放出
     * 模组自己的 TNT 实体时调用。
     *
     * @param tnt      刚放进世界的那一枚（模组自己的 TNT 实体，不是原版引信 TNT）
     * @param maid     扔它的女仆
     * @param expireAt 过期游戏刻（调用方给 {@code level.getGameTime() + TRACK_TTL}）
     */
    public static void rememberTnt(Entity tnt, EntityMaid maid, long expireAt) {
        if (tnt == null) {
            return;
        }
        try {
            TRACKED.put(tnt.m_19879_(), new Tracked(maid, expireAt));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
        }
    }

    /** 服务器停止 / 重载时清干净（与其它守卫的 clearAll 同口径） */
    public static void clearAll() {
        TRACKED.clear();
        LOG_AT.clear();
        lastSweep = Long.MIN_VALUE;
    }

    /**
     * 起爆前的最后一道闸：是她扔的模组 TNT、且「轰炸破坏方块」关着 → 把这一炸要拆的方块表清空。
     *
     * 实体伤害与击退一概不动（见类注释）；开关开着就直接放行（照它自己那一炸拆坑）。
     */
    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        try {
            if (event == null || event.getExplosion() == null) {
                return;
            }
            // R1618：星之魔女不吃天使的爆炸（没有决斗补丁时）——爆炸伤害在 Detonate 之后才结算
            try {
                if (!com.maidsmart.angel.AngelTargeting.duelPatchLoaded()) {
                    EntityMaid owner = ownerMaidOf(event.getExplosion());
                    net.minecraft.world.entity.Entity causer = null;
                    try {
                        causer = event.getExplosion().m_46077_().m_7639_();
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard.witchsrc", ignored);
                    }
                    if (owner instanceof com.maidsmart.angel.EntityBulletAngel
                            || causer instanceof com.maidsmart.angel.EntityBulletAngel) {
                        event.getAffectedEntities()
                                .removeIf(com.maidsmart.angel.AngelTargeting::isStarWitch);
                    }
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard.witch", ignored);
            }
            // 开关开着 = 交回给它自己（这正是"受我们的开关管辖"的另一半）
            if (MaidSmartConfig.COMBAT_BOMBING_BREAK_BLOCKS.get()) {
                return;
            }
            List<BlockPos> blocks = event.getAffectedBlocks();
            if (blocks == null || blocks.isEmpty()) {
                return;
            }
            Explosion ex = event.getExplosion();
            EntityMaid maid = ownerMaidOf(ex);
            if (maid == null) {
                return; // 不是她扔的 TNT：一概不碰
            }
            int n = blocks.size();
            blocks.clear(); // 活表（= getToBlow()）：清掉即"这一炸不拆方块"，伤害照旧
            log(maid, n, ex);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
        }
    }

    /**
     * 这一炸是不是"她扔的模组 TNT"——是就返回那位女仆，否则 null。
     * 两条判据见类注释；两条都要求直系来源是**引信 TNT 那一类**（不碰别的爆炸来源）。
     * 补一条（早期内部）：直系来源是 **TNT 矿车**时只认 {@link #rememberTnt} 登记过的那一辆
     *（她扔出去的矿车在 {@code BombThrow} 里登记；别人摆的矿车一概不碰，照常炸地形）。
     */
    private static EntityMaid ownerMaidOf(Explosion ex) {
        try {
            Entity direct = ex.m_253049_();    // getDirectSourceEntity
            if (direct instanceof net.minecraft.world.entity.vehicle.MinecartTNT) {
                // 【TNT 矿车那一支】只认我们自己亲手登记过的那一辆（见 rememberTnt）——矿车不改
                // 点火者、也没有间系可看（javap 实证：它那一炸的 source 传的就是它自己），所以
                // "别人摆的 TNT 矿车"一概不认，该炸地形照炸地形。
                return maidOfTnt(direct);
            }
            if (!(direct instanceof PrimedTnt)) {
                return null; // 只认 TNT（她扔的模组 TNT 也继承 PrimedTnt）
            }
            // ① 主人链（点火者就是女仆）+ ② 我们亲手登记过的那一枚
            EntityMaid mine = maidOfTnt(direct);
            if (mine != null) {
                return mine;
            }
            // 直系是 TNT 但两条都不中：再看一眼间系（个别模组把点火者放在别处）
            Entity indirect = ex.m_252906_();  // getIndirectSourceEntity
            return indirect instanceof EntityMaid m ? m : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
            return null;
        }
    }

    /**
     * 早期内部六百一十：**这一枚 TNT 是不是她放的** —— 是就返回那位女仆，否则 null。
     * 由 {@link #ownerMaidOf} 与主人/友军免伤（{@code FriendlyFireGuard.maidOfDamage}）共用：
     * 爆炸事件里我们拿得到 {@code Explosion}，而伤害事件里只有一枚**直接实体**，
     * 两边都要能把账算回她头上，所以这条判据必须是公开的、与 {@link #tracked} 的表同一份。
     * 判据与类注释那两条一致（只认 {@link PrimedTnt} 这一类；她扔出去的 TNT 矿车走登记表那一条）：
     * <ol> <li><b>主人链</b>：引信 TNT 自己记的点火者（原版 {@code PrimedTnt.getOwner()}， {@code Explosion.getIndirectSourceEntity()} 读的就是它）；</li> <li><b>我们亲手登记过的那一枚</b>：{@code MaidBombing.primeTnt} 放出模组自己的 TNT 时登记， 防的是"模组不把点火者写进爆炸/伤害源"那一类（这时前一条整段落空）。</li> </ol>
     */
    public static EntityMaid maidOfTnt(Entity tnt) {
        if (!(tnt instanceof PrimedTnt)
                && !(tnt instanceof net.minecraft.world.entity.vehicle.MinecartTNT)) {
            return null; // 其余爆炸来源一概不认（绝不对别人的爆炸动手）
        }
        try {
            net.minecraft.world.entity.LivingEntity owner =
                    tnt instanceof PrimedTnt primed ? primed.m_19749_() : null;
            if (owner instanceof EntityMaid m) {
                return m;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
        }
        // 矿车只走这一条：不是我们扔出去的那一辆 → null（我们放的一定登记过，见 rememberTnt）
        Tracked t = tracked(tnt);
        return t == null ? null : t.maid;
    }

    /** 这一枚是否还在"我们亲手放出去的模组 TNT"表里（顺手做过期清理） */
    private static Tracked tracked(Entity e) {
        try {
            long now = e.m_9236_() == null ? 0L : e.m_9236_().m_46467_();
            // 早期内部八百二十七补【整数溢出，与 MaidSpawnerTorchBehavior.digToolCacheAt 同一坑】：
            // lastSweep 的初值与复位值都是 Long.MIN_VALUE，而 now - Long.MIN_VALUE 会溢出成
            // 一个大负数、恒定 < SWEEP_INTERVAL —— 这条惰性清理**从来没执行过**（过期条目一直
            // 堆在 TRACKED 里，表只增不减）。归属判定本身还会查 expireAt，所以炸错不了，
            // 但表会白涨。初值必须显式判（口径同 MaidBuildBehavior 早期内部 / MaidChunkLoadManager）。
            if (lastSweep == Long.MIN_VALUE || now - lastSweep >= SWEEP_INTERVAL) {
                lastSweep = now;
                Iterator<Map.Entry<Integer, Tracked>> it = TRACKED.entrySet().iterator();
                while (it.hasNext()) {
                    if (it.next().getValue().expireAt < now) {
                        it.remove();
                    }
                }
            }
            Tracked t = TRACKED.get(e.m_19879_());
            return (t != null && t.expireAt >= now) ? t : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
            return null;
        }
    }

    /** 一条限频日志：说清"这一炸按不破坏方块处理了、别的一概没动"，并带上归因现场 */
    private static void log(EntityMaid maid, int n, Explosion ex) {
        try {
            long now = maid.m_9236_() == null ? 0L : maid.m_9236_().m_46467_();
            String who = com.maidsmart.tool.PromaidLog.nameOf(maid);
            Long last = LOG_AT.get(who);
            if (last != null && now - last < LOG_INTERVAL) {
                return;
            }
            LOG_AT.put(who, now);
            com.maidsmart.tool.PromaidLog.log("空袭轰炸", who
                    + " 她扔的 TNT/矿车那一炸按「不破坏方块」处理（清掉 " + n + " 个方块；"
                    + "威力与伤害照它自己的）；" + attribution(ex));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
        }
    }

    /**
     * 这一炸的**归因现场**（给日志用）：她到底认在哪一条上、伤害源又是怎么构造的。
     *
     * 为什么要有这一行：六百一十 定"主人/友军免伤"这一半时，`伤害源里谁是造成者` 决定了
     * {:@link FriendlyFireGuard} 能不能接住这一炸——而那件事**只能靠实机读出来**
     * （爆炸是模组自己 new 的，直系/间系/伤害源三者未必一致）。第一次跑实测就是靠这一行
     * 才看清：伤害源的造成者是那枚 TNT、不是她，所以旧的"造成者是女仆才免伤"接不住。
     */
    private static String attribution(Explosion ex) {
        try {
            net.minecraft.world.damagesource.DamageSource ds = ex.m_46077_();
            Entity cause = ds == null ? null : ds.m_7639_();   // getEntity（造成者）
            Entity direct = ds == null ? null : ds.m_7640_();  // getDirectEntity（直接实体）
            return "归因[直系=" + who(ex.m_253049_()) + " 间系=" + who(ex.m_252906_())
                    + " 伤害源{造成者=" + who(cause) + " 直接=" + who(direct)
                    + " 类型=" + (ds == null ? "无" : String.valueOf(ds.m_19385_())) + "}"
                    + " 我方登记=" + (tracked(ex.m_253049_()) != null) + "]";
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
            return "归因[读不到]";
        }
    }

    /** 日志里那个实体叫什么（女仆点名，其它给类名；空给"空"） */
    private static String who(Entity e) {
        try {
            if (e == null) {
                return "空";
            }
            if (e instanceof EntityMaid m) {
                return "女仆(" + com.maidsmart.tool.PromaidLog.nameOf(m) + ")";
            }
            return e.getClass().getSimpleName();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidTntBlastGuard", ignored);
            return "?";
        }
    }
}
