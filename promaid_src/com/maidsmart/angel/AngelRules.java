package com.maidsmart.angel;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * 枪弹天使的全局规则常量 + 「留一血」与「复活无条件击退」的闸门。
 */
public final class AngelRules {
    /**
     * 兼容性总闸：启动参数加 {@code -Dpromaid.angel.silent=true} 后，枪弹天使完全静默
     * （不 tick、不交互、不受伤害），相当于这个 boss 不存在。给「针对女仆模型的」类模组冲突时的逃生阀。
     */
    public static final boolean SILENT = Boolean.getBoolean("promaid.angel.silent");

    /** 最后一段（第 7 段） */
    public static final int LAST_PHASE = 9;
    /** 被动：伤害来源超过这个距离（格）就拒绝结算，逼玩家进入坛内近身作战。 */
    private static final double ANGEL_DAMAGE_RANGE = 30.0D;
    /**
     * R1803：满伤内圈——照灾变 {@code LLibrary_Boss_Monster} 的公式
     * （{@code maxLimit = RangeLimit * 1.5}），上限 30 格时内圈为 20 格；
     * 20~30 格线性衰减，30 格外直接拒绝。
     */
    private static final double ANGEL_DAMAGE_FULL_RANGE = ANGEL_DAMAGE_RANGE / 1.5D;
    /** R1510：浮游炮只在「百器共鸣」阶段出场（第 8 段起，含终段万法归一）。 */
    public static final int HALO_PHASE = 8;
    /** R1503：浮游炮可选的默认 枪械外模 枪，客户端图标与服务端子弹共用这一份。 */
    public static final String[] HALO_GUNS = {
            "ak47", "m4a1", "hk416d", "m16a4", "ai_awp", "m107",
            // R1648：加特林退出浮游炮池——它的枪口朝向在盔甲架上不成立，
            // 1200 RPM 也最重；她手里的默认武器仍是加特林。
            "m870", "hk_mp5a5", "m249", "p90", "ump45",
            "scar_h", "sks_tactical", "qbz_95", "m700", "spas_12", "mk14"
    };
    /** R1503：六把浮游炮的站位（格，模型图层空间；左右各三，上下错开）。 */
    public static final float[] FUNNEL_X = {-1.15F, 1.15F, -1.00F, 1.00F, -1.00F, 1.00F};
    public static final float[] FUNNEL_Y = {1.35F, 1.35F, 1.70F, 1.70F, 1.00F, 1.00F};
    public static final float[] FUNNEL_Z = {0.10F, 0.10F, 0.18F, 0.18F, 0.18F, 0.18F};
    /** R1503：女仆框架 渲染器对图层姿态的宽高缩放；服务端算世界枪口要乘回去。 */
    public static final float FUNNEL_SCALE = 0.70F;
    /** R1854：破盾压力只在第 6~9 段生效（加特林 / 法术 / 饰品 / 终焉）。 */
    public static final int SHIELD_BREAK_PHASE_MIN = 6;
    public static final int SHIELD_BREAK_PHASE_MAX = 9;
    /** R1869：这面盾挡下天使 100 次攻击后强制破盾（改为按次数，不再按举盾时间）。 */
    public static final int SHIELD_BREAK_BLOCKS = 100;
    /** R1870：破盾后物品冷却多久（30 秒；原版卫道士斧是 100 拍，只是时间不同）。 */
    public static final int SHIELD_BROKEN_TICKS = 600;

    /** R1504：自定义伤害类型「狐之梦火」——小龙卷路径帧伤用（data/maid_smart/damage_type/）。 */
    private static Object foxFireOwner;
    private static DamageSource foxFireSource;

    /**
     * R1507：天使对枪械的减免系数——枪械外模 来源伤害第一结算先乘它（0.2 = 扣掉 80%），
     * 之后再走护甲 / 动态限伤等后续流程。
     */
    public static final float GUN_DAMAGE_TAKE = 0.20F;

    /** R1507：伤害来源是否 枪械外模 实体（子弹 / 榴弹 / 载具炮塔）——枪械第一结算的判据。 */
    public static boolean isGunDamage(DamageSource source) {
        if (source == null) {
            return false;
        }
        return isTaczEntity(source.m_7640_()) || isTaczEntity(source.m_7639_());
    }

    /** 类名前缀判 枪械外模 实体——不引编译依赖，也不吃 SRG / 官方映射差异。 */
    private static boolean isTaczEntity(Entity e) {
        return e != null && e.getClass().getName().startsWith("com.tacz.");
    }

    /** 取「狐之梦火」伤害源；类型 JSON 没加载时退回原版火（in_fire），再退归到天使名下。 */
    public static DamageSource foxDreamFire(ServerLevel level, EntityBulletAngel angel) {
        var access = level.m_9598_();
        if (access == foxFireOwner && foxFireSource != null) {
            return foxFireSource;
        }
        try {
            var registry = access.m_175515_(net.minecraft.core.registries.Registries.f_268580_);
            DamageSource found = null;
            DamageSource fallback = null;
            for (var holder : registry.m_203611_().toList()) {
                var key = holder.m_203543_();
                if (key.isEmpty()) {
                    continue;
                }
                String ns = key.get().m_135782_().m_135827_();
                String path = key.get().m_135782_().m_135815_();
                if ("maid_smart".equals(ns) && "fox_dream_fire".equals(path)) {
                    found = new DamageSource(holder);
                } else if ("minecraft".equals(ns) && "in_fire".equals(path)) {
                    fallback = new DamageSource(holder);
                }
            }
            foxFireOwner = access;
            foxFireSource = found != null ? found : fallback;
            // R1507：伤害类型走哪条路只打一次——小龙卷帧伤手感不对先对这条日志
            com.maidsmart.tool.PromaidLog.log("狐之梦火", found != null
                    ? "类型=maid_smart:fox_dream_fire（自定义）"
                    : "类型=minecraft:in_fire（回退：自定义伤害类型没加载）");
            return foxFireSource;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.foxDreamFire", t);
            // R1507：退到天使近战伤害的兜底也留痕
            com.maidsmart.tool.PromaidLog.log("狐之梦火", "解析异常，退天使近战：" + t);
            return angel.m_269291_().m_269333_(angel);
        }
    }
    /** 每段基础血量 */
    public static final float PHASE_HEALTH = 100.0F;
    /** R1466：单次受到伤害的上限——动态减伤照旧，但最高只按 50 点结算（R1722：70 → 50）。 */
    public static final float MAX_HIT_DAMAGE = 50.0F;
    /** 基础护甲（其它加成另算） */
    public static final double BASE_ARMOR = 30.0D;
    /** 索敌半径（同普通女仆 64） */
    public static final double FOLLOW_RANGE = 64.0D; // 同普通女仆
    /** 30 秒既没有目标、也没有任何攻击链（打过人 / 挨过打）→ 回到 0 态满血 */
    public static final int IDLE_RESET_TICKS = 600;
    /** R1730：一场战斗结束后的 30 秒静默期——期间不开新的一场（三连挑战给提示、怪物先手不触发） */
    public static final int COMBAT_REST_TICKS = 600;
    /** 复活无敌时长（8 秒，外模 Boss同款：期间原地回血、推开周围生物） */
    public static final int REVIVE_TICKS = 160;
    /** R1419：玩家主动送别的鞠躬时长（2.5 秒，够她把话说完再散） */
    public static final int FAREWELL_TICKS = 50;
    /** 切磋时玩家血量的下限（同权威血量 Boss：留一滴血，打到就判负） */
    public static final float SURVIVAL_FLOOR = 1.0F;
    /**
     * R1622：友方收尾窗口——女仆只剩这么点血时，她这一击直接落到 1 血。
     * 护甲 / 保护附魔 / 保护饰品会把最后一击削成 0.x，血量卡在 3 点上下永远到不了 1，
     * 「击败并定住」的 checkAllyDefeat 也就永远不触发，挑战打不完。
     */
    public static final float FINISH_ALLY_WINDOW = 5.0F;
    /**
     * R1660 / R1659：切磋「第一次被压到 1 血」只是留手，同一场里第二次压到 1 血才判负。
     * 这样满血/半血不会被一发重击直接判负，也不会因为回复 buff 把血量拉回去、
     * 让切磋永远打不完（旧版症状：始终至少剩一丝血、永远无法被击败）。
     */
    private static final java.util.Set<java.util.UUID> FLOOR_ONCE =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** R1733：每个玩家上一次「压到 1 血」的拍——同一拍内只判一次，补写不再重复算第二次留手。 */
    private static final java.util.Map<java.util.UUID, Long> FLOOR_AT =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1868：同一轮连击的留手窗口（40 拍 = 2 秒）；以第一次落 1 血为锚点，不被后续命中续期。 */
    private static final long FLOOR_BURST_TICKS = 40L;
    /**
     * R1661：连续枪击反馈的节流（玩家 UUID → 上次补动画的游戏刻）。
     * 原版 hurt 在无敌帧里会直接吞掉后续子弹，动画只会出第一发；这里在入口事件
     * （先于无敌帧判定）按弹丸计，每 2 拍至少补一次受击动画/音效。
     */
    private static final java.util.Map<java.util.UUID, Long> GUN_FX_AT =
            new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * R1434 / R1436：玩家挑战期间，普通伤害单次最多扣掉 25% 最大生命；
     * R1658：爆炸也归普通伤害（不再走 90% 重击上限，避免满血被一发炸到判负）。
     */
    public static final float DUEL_DAMAGE_CAP_RATE = 0.25F;
    /** R1483：长矛/重锤这类线性重击的单发上限（90% 最大生命）。 */
    public static final float DUEL_HEAVY_CAP_RATE = 0.90F;
    /** R1438 / R1658：非重击类型的最小伤害；爆炸与子弹同为 5 点。 */
    public static final float MIN_DAMAGE_EXPLOSION = 5.0F;
    public static final float MIN_DAMAGE_BULLET = 5.0F;
    public static final float MIN_DAMAGE_MAGIC = 5.0F;
    public static final float MIN_DAMAGE_DEFAULT = 8.0F;
    /** R1438：长矛/重锤线性叠加武器——直接给玩家 30% 减伤，不参与最小伤害补足。 */
    public static final float LINEAR_WEAPON_REDUCTION = 0.30F;
    /** R1483：爆炸/枪械对非玩家阵营按她的攻击力属性缩放（饰品/装备加成都在属性里），上限 3×。 */
    public static final float PVE_ACCESSORY_CAP = 3.0F;
    /** 复活期间无条件击退半径（格） */
    public static final double REVIVE_PUSH_RADIUS = 12.0D;
    /** 结界推力（格/拍，按距离衰减到 0；只给水平分量，每拍重写、不叠加） */
    public static final double REVIVE_PUSH = 0.9D;
    /** 开场亮相时长（1.5 秒，权威血量 Boss式）：期间不动、免伤、不还手 */
    public static final int INTRO_TICKS = 30;
    /** 退场：3 秒升天（R1402 起不再是倒地，动画 angel_ascend 播完再消失） */
    public static final int DYING_TICKS = 60;
    /** R1700：星之魔女同款 death——5 秒（倒地定格）。 */
    public static final int DUEL_FALL_TICKS_WITCH = 100;
    /** R1702：更多动画 fear_retreat_fall（被手打退摔倒）——1.5 秒动画 + 3 秒保持最后姿势，共 4.5 秒。 */
    public static final int DUEL_FALL_TICKS_PUSH = 90;

    /** R1702：切磋败北演出时长，跟手册里的死亡动作选择走。 */
    public static int duelFallTicks() {
        return com.maidsmart.config.MaidSmartConfig.MISC_ANGEL_DUEL_DEATH_STAR_WITCH.get()
                ? DUEL_FALL_TICKS_WITCH : DUEL_FALL_TICKS_PUSH;
    }
    /** 0 态主动索敌半径：这个距离内有可切磋的玩家就自己进第 1 段 */
    public static final double AUTO_ENGAGE_RANGE = 16.0D;
    /** R1375：第 4 段起全程挂白色发光标记（原版 glowing，无队伍即白描边） */
    public static final int GLOW_PHASE = 4;
    /** R1376：远程段从第几段开始（这一段起她不该再往目标身上贴） */
    public static final int RANGED_PHASE = 6;
    /** R1376：远程段（第 6 段起）不允许贴脸：这个距离以内一律往外让 */
    public static final double RANGED_STANDOFF = 6.0D;
    /** R1376：远程段朝目标方向的最大接近速度（格/拍）——位移法术的冲刺也压不过它 */
    public static final double RANGED_APPROACH_CAP = 0.35D;
    /** R1445：龙卷风生成后在原地停留的时长（5 秒），之后开始水平追天使（高度不变） */
    public static final int TORNADO_HOLD_TICKS = 100;
    /** R1445：龙卷风追天使的水平速度（格/拍，≈潜行速度） */
    public static final double TORNADO_MOVE_SPEED = 0.065D;

    /* ---------------- 第 1 段：长矛冲刺（节奏照抄女仆长矛模块） ---------------- */
    /** 接敌：7 格内开始架矛（同女仆 ENGAGE_RANGE） */
    public static final double SPEAR_ENGAGE_DIST = 7.0D;
    public static final double SPEAR_ENGAGE_SQR = 49.0D;
    /** 贴脸 5 格内没有助跑距离：先后跳拉开（同女仆 MIN_APPROACH_SQR） */
    public static final double SPEAR_MIN_APPROACH_SQR = 25.0D;
    /** 冲锋/后撤速度（同女仆 RAM_SPEED） */
    public static final float SPEAR_SPEED = 1.4F;
    /** 后撤拉到 9 格（同女仆 RETREAT_DIST） */
    public static final double SPEAR_RETREAT_DIST = 9.0D;
    public static final int SPEAR_RETREAT_MAX_TICKS = 100;
    /** 一轮冲锋最长 100 拍（同女仆 MAX_CHARGE_TICKS） */
    public static final int SPEAR_MAX_CHARGE_TICKS = 100;
    /** 到 7 格开出伤害窗口后的最短冲刺拍数（同女仆 HOLD_TICKS） */
    public static final int SPEAR_HOLD_TICKS = 16;
    /** 贴身顶住最多 6 拍（同女仆 PRESSED_MAX_TICKS） */
    public static final int SPEAR_PRESSED_MAX_TICKS = 6;
    /** 后跳后的锁定期（同女仆 HOP_LOCK_TICKS） */
    public static final int SPEAR_HOP_LOCK_TICKS = 40;
    /** 24 格外脱战（同女仆 REENGAGE_RANGE） */
    public static final double SPEAR_REENGAGE_DIST = 24.0D;

    /* ---------------- 战斗中补给：附魔金苹果 ---------------- */
    /** 血量低于这个比例就吃一颗 */
    /** 同 女仆框架 MaidHealSelfTask：缺 2 点血就吃（不再用百分比阈值 + 长冷却） */
    public static final float HEAL_MISSING_HEALTH = 2.0F;
    /** 长矛后撤段的举盾窗口（tick） */
    public static final int SHIELD_RETREAT_TICKS = 10;
    /** 一颗的进食拍数 */
    public static final int HEAL_TICKS = 32;
    /** 一颗回复的最大生命比例 */
    public static final float HEAL_RATIO = 0.35F;
    /** 两颗之间的冷却 */
    public static final int HEAL_COOLDOWN = 400;


    /* ---------------- 第 3 段：空中长矛（照 SpearAirRaidBehavior） ---------------- */
    public static final int AIR_TAKEOFF_DELAY = 10;
    public static final int AIR_TAKEOFF_WAIT_MAX = 60;
    public static final double AIR_PHANTOM_SPEED_MIN = 1.2D;
    public static final double AIR_PHANTOM_SPEED_MAX = 2.8D;
    public static final double AIR_MIN_PHANTOM_SPEED = 0.8D;
    public static final double AIR_ANCHOR_MIN = 16.0D;
    public static final double AIR_ANCHOR_SPAN = 16.0D;
    public static final double AIR_RADIUS_MIN = 4.0D;
    public static final double AIR_RADIUS_SPAN = 8.0D;
    public static final double AIR_HEIGHT_BASE = -4.0D;
    public static final double AIR_HEIGHT_SPAN = 9.0D;
    public static final int AIR_HEIGHT_TICKS = 350;
    public static final int AIR_RADIUS_TICKS = 250;
    public static final int AIR_ANGLE_TICKS = 450;
    public static final int AIR_FIRST_SWEEP_TICKS = 6;
    public static final int AIR_CLIMB_TIMEOUT_TICKS = 80;
    public static final double AIR_MIN_SWEEP_CLIMB = 6.0D;
    public static final int AIR_SWEEP_MAX_TICKS = 100;
    public static final int AIR_POST_TICKS = 20;
    public static final double AIR_BOOST_RANGE = 20.0D;
    public static final double AIR_DIVE_BOOST_SCALE = 1.4D;
    public static final double AIR_CIRCLE_SPEED = 1.2D;
    public static final double AIR_SWOOP_SPEED = 1.8D;
    public static final double AIR_ABORT_DIST = 128.0D;
    public static final double AIR_HIT_INFLATE = 0.2D;
    public static final double AIR_PATH_INFLATE = 1.0D;

    /* ---------------- 落地水 ---------------- */
    /** 下落超过这个格数就准备落地水 */
    public static final float WATER_CLUTCH_FALL = 4.0F;
    /** 水保留的拍数（够她落地） */
    public static final int WATER_CLUTCH_TICKS = 5;
    /** 提前下探格数（手册默认 6，代码上限 7） */
    public static final int WATER_CLUTCH_SCAN = 6;
    /** 放水后 2 秒内不再放（手册 FLIGHT_CLUTCH_CD） */
    public static final long WATER_CLUTCH_CD = 40L;

    /* ---------------- 第 2 段：重锤 + 风弹 ---------------- */
    /** 起手（举锤）拍数 */
    public static final int MACE_WINDUP_TICKS = 0;
    /** 8 格内起跳 */
    public static final double MACE_LEAP_RANGE = 7.0D;
    /** 起跳垂直初速（同女仆 JUMP_UP_WIND） */
    public static final double MACE_JUMP_UP = 1.7D;
    /** 落点命中半径（同女仆 4 格） */
    public static final double MACE_HIT_RADIUS = 4.0D;
    /** 空中最长 5 秒（同女仆 MAX_AIR_TICKS） */
    public static final int MACE_AIR_MAX_TICKS = 100;
    /** 风弹无限供给，但一段最多连跳 2 次 */
    public static final int MACE_BOUNCE_MAX = 2;
    /** 风弹弹起的竖直初速（同女仆 BOUNCE_UP） */
    public static final double MACE_BOUNCE_UP = 1.0D;
    /** 落地收招冷却（2 秒） */
    public static final int MACE_RECOVER_TICKS = 40;

    private AngelRules() {
    }

    /**
     * R1478：Forge 的原版 hurt 会先把原始伤害写进 lastHurt，再做无敌帧差分；
     * 旧的最终限伤发生在这之后，连续攻击会被差分压成约 1 点。这里把切磋强度限伤前置，
     * 只认天使打玩家/玩家阵营；盾牌、友军、留 1 血和判胜仍由原有链路处理。
     */
    public static float capDuelIncomingDamage(LivingEntity target, DamageSource source, float amount) {
        try {
            if (SILENT || target == null || source == null || amount <= 0.0F
                    || target.m_9236_().f_46443_) {
                return amount;
            }
            EntityBulletAngel angel = attributedAngel(source);
            // R1722：她点的 TNT 若没被归因（红石/火焰引爆后 owner 丢失），切磋里同样按她的
            // 伤害限伤，否则一发原版爆炸就能把玩家秒了（实机反馈的「爆炸物伤害异常」）。
            if (angel == null && target instanceof Player && isExplosionDamage(damagePath(source))) {
                angel = nearestDuelAngel(target);
            }
            if (angel == null || !angel.isPlayerDuel() || !isProtected(target)) {
                return amount;
            }
            if (target instanceof Player player && shieldBlocksAngelMelee(player, source)) {
                return amount;
            }
            boolean linear = isLinearWeapon(angel, source);
            boolean heavy = linear;
            float single = duelCapAmount(target, heavy);
            // R1484：入口限伤收敛到一处，出手前预算与伤害层复核共用同一口径
            float result = duelEntryAmount(angel, target, source, amount);
            if (target instanceof Player player) {
                float lastHurt = 0.0F;
                try {
                    lastHurt = ((com.maidsmart.mixin.LivingEntitySpinAccessor) (Object) player)
                            .promaid$getLastHurt();
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
                }
                com.maidsmart.tool.PromaidLog.log("天使打玩家", "stage=PRE before=" + amount
                        + " after=" + result + " hp=" + player.m_21223_()
                        + " absorb=" + player.m_6103_()
                        + " armor=" + player.m_21133_(
                        net.minecraft.world.entity.ai.attributes.Attributes.f_22276_)
                        + " invuln=" + player.f_19802_ + " lastHurt=" + lastHurt
                        + " single=" + single + " linear=" + linear);
                if (result > 0.0F) {
                    DUEL_CAPPED.put(player.m_20148_(), result);
                }
            }
            return result;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
            return amount;
        }
    }

    /**
     * 切磋：天使造成的伤害最多把玩家/其友方单位打到 1 血（同权威血量 Boss）。
     * 只认「来源实体是天使」；真的把挑战者打到 1 血时通知她收手。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST,
            receiveCanceled = true)
    public static void onLivingDamage(LivingDamageEvent event) {
        LivingEntity target = event.getEntity();
        DamageSource source = event.getSource();
        // R2084：限伤触发后的 5 秒硬防护窗口——复活期同级，事件层直接取消一切来袭伤害
        if (target instanceof EntityBulletAngel guardAngel && guardAngel.isCapGuarded()) {
            event.setAmount(0.0F);
            event.setCanceled(true);
            return;
        }
        // R1821：切磋里无敌单位打她——整条伤害归零并取消，复位链也不接手
        if (target instanceof EntityBulletAngel duelTarget
                && invincibleDuelSource(duelTarget, source)) {
            event.setAmount(0.0F);
            event.setCanceled(true);
            return;
        }
        // R1693：非切磋场次，她没有资格伤害玩家阵营——玩家与其女仆/宠物/召唤物
        // 即使被她放的爆炸/火焰/弹幕扫到，伤害也一律归零。
        EntityBulletAngel nonDuelSource = attributedAngel(source);
        if (nonDuelSource != null && !nonDuelSource.isPlayerDuel()
                && EntityBulletAngel.isPlayerSide(target)) {
            event.setAmount(0.0F);
            return;
        }
        // R1671：药水箭命中她 → 受潮（20 秒不开枪、不扔 TNT）
        if (target instanceof EntityBulletAngel wetAngel
                && source.m_7640_()
                instanceof net.minecraft.world.entity.projectile.Arrow tippedArrow
                && tippedArrow.m_36889_() > 0) {
            wetAngel.markWet();
        }
        // R1470：玩家举盾挡住长矛/三叉戟/R1656 重锤——整条伤害归零
        // R1659：正面重锤已交回原版，这里只处理本模组代挡的那几种
        if (target instanceof Player player && shieldBlocksAngelMelee(player, source)
                && manualShieldBlock(player, source)) {
            event.setAmount(0.0F);
            long now = player.m_9236_().m_46467_();
            DUEL_NULLIFIED.put(player.m_20148_(), now);
            EntityBulletAngel blockAngel = shieldAngel(player, source);
            if (blockAngel != null
                    && !Long.valueOf(now).equals(SHIELD_COUNT_AT.get(player.m_20148_()))) {
                blockAngel.registerDuelShieldBlock();
                SHIELD_COUNT_AT.put(player.m_20148_(), now);
            }
            return;
        }
        // R1670：第 5 段安全区域——她打向站在区域里的玩家，这一记被区域吃掉（并记一次区域耐久）
        if (target instanceof Player zonePlayer && event.getAmount() > 0.0F) {
            EntityBulletAngel zoneAngel = attributedAngel(source);
            if (zoneAngel != null && duelProtectionFor(zoneAngel)
                    && shieldZoneBlocks(zoneAngel, zonePlayer)) {
                event.setAmount(0.0F);
                event.setCanceled(true);
                DUEL_NULLIFIED.put(zonePlayer.m_20148_(), zonePlayer.m_9236_().m_46467_());
                return;
            }
        }
        // R1483：最高优先级先记下护甲/吸收后的红心伤害；之后被第三方取消也能按这个值复位
        if (target instanceof Player player && event.getAmount() > 0.0F) {
            EntityBulletAngel capture = attributedAngel(source);
            if (capture != null && capture.isPlayerDuel()) {
                DUEL_RED_HEART.put(player.m_20148_(), event.getAmount());
                DUEL_RED_READY.add(player.m_20148_());
            }
        }
        // R1478：结算层同样复位第三方对切磋目标的取消。
        if (target instanceof Player player && event.isCanceled()) {
            EntityBulletAngel angel = attributedAngel(source);
            if (angel != null && angel.isPlayerDuel()) {
                event.setCanceled(false);
                com.maidsmart.tool.PromaidLog.log("天使打玩家", "stage=DAMAGE_FIX amount="
                        + event.getAmount() + " hp=" + player.m_21223_()
                        + " absorb=" + player.m_6103_());
            }
        }
        // R1496：切磋里挑战者名下的女仆——龙卷/火焰弹/天降火焰被第三方取消时补回
        // R1626：野生女仆（自由/反叛军/暴动）被外模取消也补回——只认天使来源的伤害
        if (event.isCanceled() && target instanceof EntityMaid) {
            EntityBulletAngel maidAngel = attributedAngel(source);
            if (maidAngel != null && (maidAngel.isBattleTarget(target)
                    || AngelTargeting.isRebelMaid(target)
                    || maidAngel.m_5448_() == target)) {
                event.setCanceled(false);
                if (event.getAmount() <= 0.0F) {
                    event.setAmount(1.0F);
                }
            }
        }
        if (event.isCanceled()) {
            return; // 仍被第三方取消：保持旧行为，不进入留 1 血/判胜/标记
        }
        // R1474：抑回只认挑战者本人——玩家名下的女仆/召唤物打她不再续抑回窗口
        if (target instanceof EntityBulletAngel victim && event.getAmount() > 0.0F) {
            Entity attacker = source.m_7639_() != null ? source.m_7639_() : source.m_7640_();
            if (attacker instanceof Player challenger && victim.isChallenger(challenger)
                    && !victim.hitCappedThisTick()) {
                // R1900：这一击触发了单发限伤 → 不给禁疗/抑回（抗性与拉回由天使侧处理）
                victim.notePlayerHurt();
            }
        }
        // R1377：已经被她锁住的单位是**真无敌**——不管哪一路伤害（别的怪、别的玩家、
        // 她自己的爆炸、第三方模组的杀招）都不许再动这 1 血。留一血的闸只管"会不会被打死"，
        // 这里直接不许掉血，才不会出现"锁住了但血量还在往下走、最后一刀带走"。
        if (isRetired(target.m_20148_())) {
            event.setAmount(0.0F);
            return;
        }
        // R1383 / R1384：她是 Teto 的听众、Khragg 的虚影她也不动手——她打出去的任何伤害
        // 落到这两类 hatmod 实体身上都归零（含她放的 TNT）
        if (AngelHatmod.isSpared(target) && attributedAngel(source) != null) {
            event.setAmount(0.0F);
            return;
        }
        // R1382：巴掌这类"平A型"外模道具，哪怕对面无视事件取消也留不下一滴血
        if (target instanceof EntityBulletAngel victim && source.m_7639_() instanceof Player attacker) {
            ResourceLocation prank = heldId(attacker);
            if (prank != null && PRANK_NAMESPACES.contains(prank.m_135827_())) {
                event.setAmount(0.0F);
                // R1409：巴掌走专属台词，其余"逗女仆"道具维持原调侃
                if (EntityBulletAngel.isSlapItem(prank)) {
                    victim.slapReaction(attacker);
                } else {
                    victim.denyControl(attacker, prank);
                }
                return;
            }
        }
        EntityBulletAngel angel = attributedAngel(source);
        if (angel != null && target instanceof Player player) {
            com.maidsmart.tool.PromaidLog.log("天使打玩家", "stage=DAMAGE amount=" + event.getAmount()
                    + " hp=" + player.m_21223_() + " absorb=" + player.m_6103_()
                    + " invuln=" + player.f_19802_ + " canceled=" + event.isCanceled()
                    + " duel=" + angel.isPlayerDuel());
            // R1660：举着盾还吃到伤害——把朝向判定结果写出来，下一次实机就能定位
            if (shieldRaised(player)) {
                com.maidsmart.tool.PromaidLog.log("盾牌", "检查 path=" + damagePath(source)
                        + " amount=" + event.getAmount() + " 正上方="
                        + overheadSource(player, source) + " 可挡="
                        + shieldBlocksAngelMelee(player, source));
            }
        }
        // 【R1397】她打中的目标：挂发光标记 + 命中点炸一圈白色烟花粒子（一次伤害一次）
        if (angel != null && event.getAmount() > 0.0F && target != angel) {
            markHit(angel, target);
        }
        // R1496 / R1528：被小龙卷锁住或卷在大龙卷里的目标吃 100% 增伤（2 倍易伤）
        // R1722：玩家不吃这一条——鞘翅惩罚只吸人 + 狐火，风眼双倍易伤会把切磋一拍打死
        if (angel != null && event.getAmount() > 0.0F && target != angel
                && !(target instanceof Player)
                && (angel.isMiniHeld(target) || angel.isTornadoMarked(target))) {
            event.setAmount(event.getAmount() * 2.0F);
        }
        // R1483：爆炸/枪械原本不吃饰品加成——按她的攻击力属性（含饰品/装备）缩放，只对非玩家阵营
        if (angel != null && event.getAmount() > 0.0F && !isProtected(target)) {
            float scale = accessoryAttackScale(angel);
            if (isAccessorylessSource(source) && scale > 1.001F) {
                float before = event.getAmount();
                event.setAmount(before * scale);
                com.maidsmart.tool.PromaidLog.log("天使增伤", "stage=PVE_ACCESSORY type="
                        + damagePath(source) + " before=" + before
                        + " after=" + event.getAmount() + " scale=" + scale
                        + " target=" + target.m_20148_());
            }
        }
        // R1408：「友方单位永远打不死」优先于「先打过她的人照常伤害」。
        // 旧顺序先看 isThreat：被雪球误伤、被别的模组策反过一瞬、或者干脆就是被定住的
        // 友方女仆，只要进过一次威胁表，1 血闸门就被整段跳过——她可以一刀把人家打死。
        // 现在玩家阵营的单位（玩家 / 任何有主单位）一律只留 1 血；到 1 血后
        // EntityBulletAngel#isSpentTarget 会把它从目标表里摘掉，不会出现"追着打空气"。
        if (angel != null && isProtected(target)) {
            // R1434 / R1436 / R1438：玩家挑战期限伤——
            // ① 默认单次最多 25% 最大生命；被削过的伤害再补到该攻击类型的最小值
            //    （防她「让得太厉害」，连枪械都能打出一点有效伤害）；
            // ② 自然结算本来就更低（高防御）则不补，说明她这一下确实不够重；
            // ③ 长矛/重锤这类线性叠加武器改为直接 30% 减伤，不参与最小伤害。
            float raw = event.getAmount();
            // R1833：把这一击的「护甲前原始值」留给 LOWEST 层。1 血时 HIGHEST 会把数值压成 0，
            // 如果这里再被 duelFinalAmount 削成 0，终层就分不清「真命中」和「0 伤害玩闹」了。
            if (raw > 0.0F && target instanceof Player rawTarget && angel.isPlayerDuel()) {
                DUEL_PENDING_RAW.put(rawTarget.m_20148_(), raw);
            }
            // R1478：正常路径已在 hurt 入口前置限伤；这里按护甲后数值再兜底一次。
            // R1484：口径统一走 duelFinalAmount——重击只压上限，其余被削过才补最小值。
            if (angel.isPlayerDuel()) {
                event.setAmount(duelFinalAmount(angel, target, source, raw));
            }
            // 她打出来的伤害：最多把玩家 / 友方单位留到 1 血
            float hpBeforeCap = target.m_21223_();
            float max = Math.max(0.0F, hpBeforeCap - SURVIVAL_FLOOR);
            // R1622：友方收尾——护甲削过以后这一击可能只掉 0.x，血量卡在 3 点左右永远到不了 1。
            // 进了收尾窗口就直接落到 1 血（仍然不致死），定住事件才有的可判。
            boolean finishAlly = !(target instanceof Player) && max > 0.0F
                    && max <= FINISH_ALLY_WINDOW && angel.isBattleTarget(target);
            // R1833：判据用原始值而不是 duelFinalAmount 之后的值——3 段长矛等链路会把
            // 1 血上的数值削成 0，旧判据因此整段跳过留手/判负。
            if (raw > 0.0F && (raw >= max || finishAlly)) {
                event.setAmount(max);
                if (finishAlly) {
                    com.maidsmart.tool.PromaidLog.log("友方收尾", "target=" + target.m_20148_()
                            + " hp=" + (max + SURVIVAL_FLOOR) + " -> " + SURVIVAL_FLOOR);
                }
                // R1660：这一击在护甲后仍然压到 1 血——第一次留手，同一场第二次判负；
                // 已经站在 1 血上再挨一下也直接判负
                // R1868：黄心/金苹果吸收先吃这一下——按吸收后的真实红心判断，吸住了就不记留手。
                if (target instanceof Player playerCap) {
                    float afterAbsorb = hpBeforeCap
                            - Math.max(0.0F, max - playerCap.m_6103_());
                    if (afterAbsorb <= SURVIVAL_FLOOR + 0.05F) {
                        finishIfFloored(angel, target, hpBeforeCap);
                    }
                }
            }
            // R1482：记下扣完吸收后的红心伤害，供 LOWEST 复位与重锤落地核对
            if (target instanceof Player player && angel.isPlayerDuel()) {
                if (event.getAmount() > 0.0F) {
                    DUEL_RED_HEART.put(player.m_20148_(), event.getAmount());
                    DUEL_RED_READY.add(player.m_20148_());
                } else {
                    DUEL_RED_HEART.remove(player.m_20148_());
                    DUEL_RED_READY.remove(player.m_20148_());
                }
            }
            // R1660：枪械/法术等伤害落地后补受击动画——原版在无击退或结算层补写的
            // 链路上不发 ClientboundHurtAnimationPacket，客户端只剩血条变化
            if (target instanceof Player player && event.getAmount() > 0.0F) {
                player.m_269405_(angel.m_20185_() - player.m_20185_(),
                        angel.m_20189_() - player.m_20189_());
            }
            return;
        }
        if (angel != null && angel.isThreat(target)) {
            return;
        }
        // R1389：非「玩家阵营」的威胁（野怪 / 无主召唤物）照常伤害——它们不吃 1 血闸门。
        // R1357：挑战期间挑战者名下的单位**任何来源**都打不死——先留 1 血被锁死，
        // 不让 女仆框架 走死亡/回收魂符那条路（权威血量 Boss同款）。
        if (target instanceof EntityBulletAngel || !(target instanceof OwnableEntity)) {
            return;
        }
        float max = Math.max(0.0F, target.m_21223_() - SURVIVAL_FLOOR);
        if (event.getAmount() > max) {
            EntityBulletAngel guard = challengeGuard(target);
            if (guard != null) {
                event.setAmount(max);
            }
        }
    }

    /**
     * R1436：挑战者意外死亡（坠落 / 岩浆 / 第三方生物 / 其它模组）——战斗立即收场并说一句，
     * 不再等她 30 秒无目标自己脱战。只认「玩家挑战」这一场里的挑战者本人。
     */
    @SubscribeEvent
    public static void onChallengerDeath(
            net.minecraftforge.event.entity.living.LivingDeathEvent event) {
        // R1958：创造模式 /kill 死亡同样触发挑战者倒下收场，避免战斗段与姿势永久残留。
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        try {
            // R2105：/kill（genericKill）、虚空/出界等“清除”伤害按逃逸收场（逃逸语音 + 写血回满）。
            boolean cleared = isClearDamage(event.getSource());
            for (EntityBulletAngel angel : player.m_9236_().m_45976_(EntityBulletAngel.class,
                    player.m_20191_().m_82400_(256.0D))) {
                if (cleared) {
                    angel.onChallengerCleared(player);
                } else {
                    angel.onChallengerFallen(player);
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /** R2105：识别玩家被“清除”的伤害类型（/kill 的 genericKill、虚空 outOfWorld、出界 outsideBorder）。 */
    private static boolean isClearDamage(net.minecraft.world.damagesource.DamageSource source) {
        if (source == null) {
            return false;
        }
        try {
            String msg = source.m_269415_().f_268677_();
            return "genericKill".equals(msg) || "outOfWorld".equals(msg)
                    || "outsideBorder".equals(msg);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.clearDamage", t);
            return false;
        }
    }

    /**
     * R1800：切磋中在天使 100×100×100 保护范围内摔死——只留 1 血，改走「挑战者倒下」收场，
     * 不真的摔死。保护范围外、非切磋场次照旧。
     */
    @SubscribeEvent
    public static void onChallengerFall(
            net.minecraftforge.event.entity.living.LivingDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.m_7500_()) {
            return;
        }
        net.minecraft.world.damagesource.DamageSource source = event.getSource();
        if (!"fall".equals(source.m_269415_().f_268677_())) {
            return;
        }
        // 切磋的 1 血闸门会先把致命伤害压到「当前血量 - 1」；这里按“压到 1 血”也算致命来判。
        if (event.getAmount() < player.m_21223_() - 1.0F) {
            return;
        }
        try {
            for (EntityBulletAngel angel : player.m_9236_().m_45976_(EntityBulletAngel.class,
                    player.m_20191_().m_82400_(80.0D))) {
                if (!angel.duelFallGuard(player)) {
                    continue;
                }
                event.setAmount(Math.max(0.0F, player.m_21223_() - 1.0F));
                angel.onChallengerFall(player);
                return;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /** R1438 / R1483：长矛/重锤这类线性叠加武器（直接给玩家百分比减伤）。 */
    private static boolean isLinearWeapon(EntityBulletAngel angel, DamageSource source) {
        String path = damagePath(source);
        // R1662：魔法类伤害永远不是重击（她手里拿着重锤施法也一样）
        if (isMagicSource(source)) {
            return false;
        }
        // R1483：爆炸/弹丸/床锚伤害不是重击——拿着重锤引爆也不能走重击口径
        if (isExplosionDamage(path) || path.contains("bullet") || path.contains("gun")
                || isProjectile(source)) {
            return false;
        }
        try {
            ItemStack held = angel.m_21205_();
            var key = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(held.m_41720_());
            String heldPath = key == null ? "" : key.m_135815_();
            // 1.20.1 没有 MaceItem（重锤是 1.21 的），按注册名认
            if (heldPath.contains("mace") || heldPath.contains("hammer")
                    || com.maidsmart.combat.SpearCoreCompat.isSpear(held)) {
                return true;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
        return path.contains("spear") || path.contains("mace");
    }

    /** R1483：爆炸类伤害（含重生锚/床的 bad_respawn_point）。 */
    private static boolean isExplosionDamage(String path) {
        return path.contains("explosion") || path.contains("explosive") || path.contains("tnt")
                || path.contains("bad_respawn_point");
    }

    /** R1438 / R1662：魔法类伤害分类——切磋/输出侧仍不吃 7/8/9 段物理减伤（星之魔女口径）；
     *  R2014 起天使自身受击不再凭此豁免单发上限与动态减伤。 */
    public static boolean isMagicSource(DamageSource source) {
        String path = damagePath(source);
        return path.contains("magic") || path.contains("spell") || path.contains("wither");
    }

    /** R1438：按攻击类型取最小伤害；只有被限伤削过的伤害才会被补到这个值。 */
    private static float minDamageFor(DamageSource source) {
        String path = damagePath(source);
        if (isExplosionDamage(path)) {
            return MIN_DAMAGE_EXPLOSION;
        }
        if (path.contains("bullet") || path.contains("gun") || isProjectile(source)) {
            return MIN_DAMAGE_BULLET;
        }
        if (path.contains("magic") || path.contains("spell") || path.contains("wither")) {
            return MIN_DAMAGE_MAGIC;
        }
        return MIN_DAMAGE_DEFAULT;
    }

    /** 切磋里她对友方单位的单发上限：按目标最大生命比例；玩家本人不走这条。 */
    public static float duelCapAmount(LivingEntity target, boolean heavy) {
        if (target == null) {
            return AngelTuning.maxHitDamage();
        }
        float rate = heavy ? DUEL_HEAVY_CAP_RATE : DUEL_DAMAGE_CAP_RATE;
        return (float) (target.m_21233_() * rate);
    }

    /** R1877：天使每段血量（配置读取，异常回退旧常量）。 */
    public static float phaseHealth() {
        return AngelTuning.health();
    }

    /** R1877：单发限伤（配置读取，异常回退旧常量）。 */
    public static float maxHitDamage() {
        return AngelTuning.maxHitDamage();
    }

    /**
     * R1684：切磋里她对女仆的伤害倍率——饰品栏每带一件饰品少 10 个百分点；
     * R1697：减伤可以跌破 0（带得越多她打得越疼）；梦云水晶不再直接清零，而是扣 70 个百分点的减伤。
     * R1713：基础减伤从 70% 降到 50%——女仆空饰品栏挨打明显更疼。
     * 其它仆从固定 0.3，不走这里。
     */
    private static float maidDamageKeep(
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        try {
            com.github.tartaricacid.touhoulittlemaid.inventory.handler.BaubleItemHandler baubles =
                    maid.getMaidBauble();
            int trinkets = 0;
            boolean dream = false;
            for (int i = 0; i < baubles.getSlots(); i++) {
                net.minecraft.world.item.ItemStack stack = baubles.getStackInSlot(i);
                if (stack.m_41619_()) {
                    continue;
                }
                if (EntityBulletAngel.isDreamCrystal(stack)) {
                    // R1697：梦云水晶只扣 70 个百分点的减伤，不参与「每件少 10 点」的计数
                    dream = true;
                    continue;
                }
                trinkets++;
            }
            float reduction = 0.50F - 0.10F * trinkets;
            if (dream) {
                reduction -= 0.70F;
            }
            return 1.0F - reduction;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.maidDamageKeep", t);
            return 0.5F;
        }
    }

    /** R1697：女仆饰品栏的件数（空槽不算；梦云水晶也算一件）。 */
    private static int maidTrinketCount(
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        try {
            com.github.tartaricacid.touhoulittlemaid.inventory.handler.BaubleItemHandler baubles =
                    maid.getMaidBauble();
            int count = 0;
            for (int i = 0; i < baubles.getSlots(); i++) {
                if (!baubles.getStackInSlot(i).m_41619_()) {
                    count++;
                }
            }
            return count;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.maidTrinketCount", t);
            return 0;
        }
    }

    /**
     * R1697：她挨女仆的伤害——饰品超过 7 件后，每多一件再少 10%。
     * R1713：从第一件饰品起就有 30% 的基础减伤（7 件以内也照吃），
     * 于是 7 件 = 0.7、10 件 = 0.4、13 件 = 0.1、14 件起完全免伤。
     * 只用于「女仆 → 天使」方向，与她对女仆的减伤是两套口径。
     */
    public static float maidDealtKeep(
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        int over = Math.max(0, maidTrinketCount(maid) - 7);
        return Math.max(0.0F, 1.0F - (0.30F + 0.10F * over));
    }

    /**
     * R1821 / R1822：切磋里的无敌单位——原版无敌标志、TLM「替身地藏」词条，或本场已经
     * 识别过的无敌单位。只用于玩家主动挑战的切磋；非切磋场次仍走原有逻辑。
     * R1823：创造/旁观玩家可以照常打伤她；他们的原版无敌标志不算切磋无敌。
     */
    public static boolean isDuelInvincible(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        try {
            // R1881：创造/旁观永远不算切磋无敌——即使 UUID 曾进过名单，也只豁免这一层
            if (isCreativeSpectator(entity)) {
                return false;
            }
            if (DUEL_INVINCIBLE.contains(entity.m_20148_())) {
                return true;
            }
            if (entity.m_20147_()) {
                return true;
            }
            if (entity instanceof EntityMaid maid) {
                // R1845：无法破坏的绀珠之药——ExtraLifeBauble 每次致死只 hurtAndBreak(1)，
                // Unbreakable 让这次扣耐久直接空转，于是她可以无限复活。
                return maid.getIsInvulnerable() || hasUnbreakableElixir(maid);
            }
            return false;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.isDuelInvincible", t);
            return false;
        }
    }

    /**
     * R1845：饰品栏里的「无法破坏」绀珠之药。只有装在饰品栏才会被 女仆框架 的
     * ExtraLifeBauble 结算；放在背包里不生效，不按无敌算。
     * 绀珠之药本身不可堆叠，Unbreakable 只能来自外部编辑/NBT，正好对应「永远打不碎」。
     */
    private static boolean hasUnbreakableElixir(EntityMaid maid) {
        try {
            var bauble = maid.getMaidBauble();
            for (int i = 0; i < bauble.getSlots(); i++) {
                ItemStack stack = bauble.getStackInSlot(i);
                if (stack.m_41619_()) {
                    continue;
                }
                if (!ULTRAMARINE_ELIXIR.equals(
                        ForgeRegistries.ITEMS.getKey(stack.m_41720_()))) {
                    continue;
                }
                CompoundTag tag = stack.m_41783_();
                if (tag != null && tag.m_128471_("Unbreakable")) {
                    return true;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.hasUnbreakableElixir", t);
        }
        return false;
    }

    /** R1823：创造/旁观玩家——不按无敌免伤，但仍触发那一次无敌单位语音。 */
    private static boolean isCreativeSpectator(Entity entity) {
        return entity instanceof Player player && (player.m_7500_() || player.m_5833_());
    }

    /** R1822：来源实体本身、或它发射的弹体主人是切磋无敌单位。 */
    private static boolean invincibleSourceEntity(Entity entity, EntityBulletAngel angel) {
        if (entity == null || entity == angel) {
            return false;
        }
        if (entity instanceof LivingEntity living && isDuelInvincible(living)) {
            return true;
        }
        if (entity instanceof net.minecraft.world.entity.projectile.Projectile projectile) {
            Entity owner = projectile.m_19749_();
            return owner instanceof LivingEntity living
                    && living != angel && isDuelInvincible(living);
        }
        return false;
    }

    /** R1821 / R1822：这一下是否来自切磋里的无敌单位——不能打伤她，也不许被复位链补回。 */
    public static boolean invincibleDuelSource(EntityBulletAngel angel, DamageSource source) {
        if (angel == null || !angel.isPlayerDuel() || source == null) {
            return false;
        }
        // 直接实体与造成者都要查：弹体可能是独立的活体召唤物，真正的无敌主人挂在 owner 上
        return invincibleSourceEntity(source.m_7640_(), angel)
                || invincibleSourceEntity(source.m_7639_(), angel);
    }

    /** R1697 / R1821：饰品超 7 件、出现无敌单位时各吐槽一次（每场最多一次）。 */
    private static void maybeMockDuelHoard(EntityBulletAngel angel,
                                           net.minecraft.server.level.ServerLevel server) {
        boolean trinketOpen = !TRINKET_MOCKED.contains(angel.m_20148_());
        boolean invincibleOpen = !INVINCIBLE_MOCKED.contains(angel.m_20148_());
        // R1823：语音说过之后仍要继续扫——后出现的真无敌单位还要进本场锁
        for (LivingEntity unit : server.m_45976_(LivingEntity.class,
                angel.m_20191_().m_82400_(32.0D))) {
            if (unit == angel || !unit.m_6084_() || !EntityBulletAngel.isPlayerSide(unit)) {
                continue;
            }
            boolean trulyInvincible = isDuelInvincible(unit);
            if (trulyInvincible) {
                // R1822：一旦确认，本场都按无敌单位处理——词条短暂消失也不接它的伤害
                DUEL_INVINCIBLE.add(unit.m_20148_());
            }
            // R1823：创造/旁观玩家不免疫伤害，但和真无敌单位一样触发那一次语音
            if (invincibleOpen && (trulyInvincible || isCreativeSpectator(unit))) {
                INVINCIBLE_MOCKED.add(angel.m_20148_());
                angel.sayDuelInvincible();
                com.maidsmart.tool.PromaidLog.log("切磋机制",
                        "检测到无敌单位 → 特殊语音一次 target=" + unit.m_20148_());
                invincibleOpen = false;
            }
            if (trinketOpen && unit instanceof EntityMaid maid && maidTrinketCount(maid) > 7) {
                TRINKET_MOCKED.add(angel.m_20148_());
                angel.sayTrinketMock();
                com.maidsmart.tool.PromaidLog.log("切磋机制", "女仆饰品超过 7 件 → 吐槽一次");
                trinketOpen = false;
            }
        }
    }

    /** R1484：hurt 入口限伤——先按段位减伤，再压单发上限；爆炸与普通伤害同口径。 */
    private static float duelEntryAmount(EntityBulletAngel angel, LivingEntity target,
                                          DamageSource source, float amount) {
        // R1666/R1671/R1683：切磋保护——她对玩家的伤害全阶段统一打 3 折（70% 减伤），
        // 后续段位不再另行叠加别的减伤。
        // R1726：玩家这一档**不再有单发上限、也不再有最小伤害**：算完减伤就直接结算，
        // 后面那些 25% / 90% 上限与「补到最小值」全部只作用于她的友方单位。
        // R1732：常驻 70% 减伤取消——减免**只留在枪械**上（TACZ 弹体/榴弹/炮塔），
        // 重锤 / 长矛 / 爆炸物 / 近战 / 法术全部全额结算；1 血留手闸门照常兜底判负。
        if (target instanceof Player && duelProtectionFor(angel)) {
            // R1765：前 5 段常驻 50% 减伤（法术同样吃）；枪械维持 30% 档（不叠加）
            if (isGunDamage(source)) {
                return amount * 0.3F;
            }
            if (angel.getPhase().index() >= 1 && angel.getPhase().index() <= 5) {
                amount *= 0.5F;
            }
            return amount;
        }
        if (duelProtectionFor(angel)
                && target instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
            // R1684：对女仆动态减伤——基础 70%，每带一件饰品少 10 个百分点，梦云水晶直接免减伤
            amount *= maidDamageKeep(maid);
        } else if (duelProtectionFor(angel) && EntityBulletAngel.isPlayerSide(target)) {
            // R1684：其它仆从固定 70% 减伤
            amount *= 0.3F;
        }
        // R1664：法术不吃段位物理减伤；本模组的法术补伤原样放行，她的法术弹仍压 25% 上限
        if (isMagicSource(source)) {
            return source.m_7640_() == angel ? amount
                    : Math.min(amount, duelCapAmount(target, false));
        }
        boolean linear = isLinearWeapon(angel, source);
        boolean heavy = linear;
        // R1671/R1683：切磋里玩家只吃上面那条统一的 70% 减伤，不再叠段位倍率
        float scaled = target instanceof Player && !isMagicSource(source)
                && !angel.isPlayerDuel() ? amount * angel.playerTakenScale() : amount;
        float single = duelCapAmount(target, heavy);
        if (linear) {
            return Math.min(scaled * (1.0F - LINEAR_WEAPON_REDUCTION), single);
        }
        if (scaled > single) {
            return Math.min(scaled, Math.max(single, minDamageFor(source)));
        }
        return scaled;
    }

    /** R1484：Damage 层复核——入口已经减伤/限伤，这里只再压一次上限与最小伤害。 */
    private static float duelFinalAmount(EntityBulletAngel angel, LivingEntity target,
                                          DamageSource source, float amount) {
        // R1726：切磋里对玩家没有单发上限、也没有最小伤害——入口那 70% 就是全部口径，
        // 这里原样放行（护甲 / 附魔 / 黄心仍由原版结算）。
        if (target instanceof Player && duelProtectionFor(angel)) {
            return amount;
        }
        // R1664：本模组的法术补伤（直接实体是她本人）已控好量，不再二次压上限
        if (isMagicSource(source) && source.m_7640_() == angel) {
            return amount;
        }
        boolean linear = isLinearWeapon(angel, source);
        boolean heavy = linear;
        float single = duelCapAmount(target, heavy);
        float out;
        if (linear) {
            out = Math.min(amount, single);
        } else if (amount > single) {
            out = Math.min(amount, Math.max(single, minDamageFor(source)));
        } else {
            out = amount;
        }
        return out;
    }

    /** R1483：爆炸/弹丸/枪械伤害（这些不吃天使的饰品加成）。 */
    private static boolean isAccessorylessSource(DamageSource source) {
        String path = damagePath(source);
        return isExplosionDamage(path) || path.contains("bullet") || path.contains("gun")
                || isProjectile(source);
    }

    /** R1483：按她当前攻击力 / 基础攻击力算饰品与装备加成，上限 3×；没有加成返回 1。 */
    private static float accessoryAttackScale(EntityBulletAngel angel) {
        try {
            var instance = angel.m_21051_(
                    net.minecraft.world.entity.ai.attributes.Attributes.f_22281_);
            if (instance == null) {
                return 1.0F;
            }
            double base = instance.m_22115_();
            double now = angel.m_21133_(
                    net.minecraft.world.entity.ai.attributes.Attributes.f_22281_);
            if (base <= 0.0D || now <= base) {
                return 1.0F;
            }
            return Math.min(PVE_ACCESSORY_CAP, (float) (now / base));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
            return 1.0F;
        }
    }

    /** R1616：过载直伤的饰品 / 装备加成（与 R1483 同一口径，上限 3×）。 */
    public static float overdriveScale(EntityBulletAngel angel) {
        return accessoryAttackScale(angel);
    }

    /** 伤害类型的注册名 path（失败返回空串）。 */
    private static String damagePath(DamageSource source) {
        try {
            return source.m_269150_().m_203543_()
                    .map(key -> key.m_135782_().m_135815_()).orElse("");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
            return "";
        }
    }

    /** R2093：枪伤 / 过载走深层写血与清帧，不受星之魔女白名单拦截。 */
    private static boolean isGunOrOverdriveSource(DamageSource source) {
        String path = damagePath(source);
        return "avachiel".equals(path) || "overload_true".equals(path)
                || "overload".equals(path);
    }

    public static boolean isAngelDamageSource(DamageSource source) {
        return attributedAngel(source) != null;
    }

    /**
     * R2015：天使来源伤害是否豁免受击者护甲耐久。
     * <p>只拦护甲栏扣耐久（Forge 在 LivingEntity.getDamageAfterArmorAbsorb 的
     * hurtArmor 调用点、Neo 在 ArmorHurtEvent），不影响护甲减伤、附魔、伤害事件，
     * 也不处理盾牌耐久。判断复用 {@link #attributedAngel(DamageSource)}，覆盖本体、
     * 弹体、TNT 与浮游炮归因；玩家施放的卷轴仍是玩家来源，不在此列。
     */
    public static boolean sparesArmorDurability(DamageSource source) {
        if (source == null) {
            return false;
        }
        try {
            return isAngelDamageSource(source);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules.sparesArmorDurability", ignored);
            return false;
        }
    }

    public static boolean isLethalItem(ItemStack stack) {
        return isLethalId(lethalItemId(stack));
    }

    public static boolean isLethalExecutionSource(DamageSource source) {
        return source != null
                && source.getClass().getName().startsWith("heckerpowered.lethal.");
    }

    private static boolean isLethalId(ResourceLocation id) {
        return id != null && "lethal".equals(id.m_135827_());
    }

    private static boolean isLethalEntity(Entity entity) {
        if (entity == null) {
            return false;
        }
        return isLethalId(ForgeRegistries.ENTITY_TYPES.getKey(entity.m_6095_()));
    }

    private static boolean isLethalHolder(Entity entity) {
        if (!(entity instanceof Player player)) {
            return false;
        }
        return isLethalId(lethalItemId(player.m_21205_()))
                || isLethalId(lethalItemId(player.m_21206_()));
    }

    private static ResourceLocation lethalItemId(ItemStack stack) {
        return stack == null || stack.m_41619_() ? null
                : ForgeRegistries.ITEMS.getKey(stack.m_41720_());
    }

    public static boolean isLethalWeaponSource(DamageSource source) {
        if (source == null) {
            return false;
        }
        if (isLethalExecutionSource(source)) {
            return true;
        }
        try {
            if (isLethalEntity(source.m_7640_()) || isLethalEntity(source.m_7639_())
                    || isLethalHolder(source.m_7640_()) || isLethalHolder(source.m_7639_())) {
                return true;
            }
            ResourceLocation typeId = source.m_269150_().m_203543_()
                    .map(key -> key.m_135782_()).orElse(null);
            if (isLethalId(typeId)) {
                return true;
            }
            return "outOfWorld".equals(source.m_19385_())
                    && source.m_7639_() instanceof Player;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
            return false;
        }
    }

    /** 弹丸类伤害（枪械外模/载具外模的子弹往往只把弹丸写进直接实体）。 */
    private static boolean isProjectile(DamageSource source) {
        try {
            net.minecraft.world.entity.Entity direct = source.m_7640_();
            // R1489：天使自己的类名就带 Bullet，近战直接命中不能被当成弹丸；
            // 只认非生物实体里的子弹类。
            return direct instanceof net.minecraft.world.entity.projectile.Projectile
                    || (direct != null
                    && !(direct instanceof net.minecraft.world.entity.LivingEntity)
                    && direct.getClass().getSimpleName().contains("Bullet"));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
            return false;
        }
    }

    /** 命中标记的发光时长（tick）= 10 秒；每次命中刷新 */
    private static final int HIT_GLOW_TICKS = 200;

    /**
     * 【R1397】天使击中敌人后的反馈：目标挂 10 秒发光（原版无队伍时就是白描边），
     * 并在命中点炸一圈白色烟花粒子。两条都是纯表现，任何异常直接吞（绝不影响伤害）。
     */
    private static void markHit(EntityBulletAngel angel, LivingEntity target) {
        if (target instanceof Player) {
            return; // R1528：不碰玩家——发光与命中特效一概不上
        }
        try {
            net.minecraft.world.effect.MobEffect glow = ForgeRegistries.MOB_EFFECTS
                    .getValue(new ResourceLocation("minecraft", "glowing"));
            if (glow != null) {
                target.m_7292_(new MobEffectInstance(glow, HIT_GLOW_TICKS, 0, false, false));
            }
            if (angel.m_9236_() instanceof ServerLevel level) {
                net.minecraft.core.particles.SimpleParticleType firework =
                        (net.minecraft.core.particles.SimpleParticleType) ForgeRegistries.PARTICLE_TYPES
                                .getValue(new ResourceLocation("minecraft", "firework"));
                if (firework != null) {
                    AngelVfx.send(level, firework, target.m_20185_(),
                            target.m_20186_() + target.m_20206_() * 0.6D, target.m_20189_(),
                            12, 0.25D, 0.2D, 0.25D, 0.02D);
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /**
     * R1387 / R1389：女仆框架 的「有主女仆免疫枪械」对枪弹天使无效。
     * <p>实机（反编译 女仆框架 实证）：枪械外模 / swarfare 兼容监听 MaidHurtEvent，女仆有主人且
     * 伤害源是子弹 → 整条取消，伤害归零。她的主人本来就是哨兵 UUID，等于整场
     * 枪械全哑。这里在 LOWEST（最后跑）把她的取消状态复位；万一归零仍然发生在
     * LivingHurtEvent 上（监听顺序打架），把 MaidHurtEvent 里的原值在
     * {@link #onLivingHurt} 里补回去——两层保险，反叛女仆的枪也走得通。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onMaidHurt(com.github.tartaricacid.touhoulittlemaid.api.event.MaidHurtEvent event) {
        if (event.getMaid() instanceof EntityBulletAngel angel && event.isCanceled()) {
            event.setCanceled(false);
            if (event.getAmount() > 0.0F) {
                BULLET_DAMAGE.put(angel.m_20148_(), event.getAmount());
            }
        } else if (event.isCanceled()) {
            // R1544 / R1626：叛军/暴动/自由女仆不吃「有主女仆免疫枪械」与附属的姐妹保护——
            // 否则天使锁得住却打不出伤害；只放行天使来源，玩家/野怪的伤害口径不动。
            // R1644：切磋里挑战者名下的女仆同样放行——枪械外模 的「有主女仆免疫枪械」
            // 在 1.20.1 把她的枪火整条吞掉，1.21.1 没有这层闸所以正常。
            EntityBulletAngel shooter = attributedAngel(event.getSource());
            if (shooter != null && (AngelTargeting.isRebelMaid(event.getMaid())
                    || shooter.guardsInDuel(event.getMaid()))) {
                if (event.getAmount() > 0.0F) {
                    BULLET_DAMAGE.put(event.getMaid().m_20148_(), event.getAmount());
                }
                event.setCanceled(false);
            }
        }
    }

    /** R1969：隐藏机制——玩家速度超过该阈值（格/tick）时闪避天使枪械/霜翼枪子弹。 */
    public static final double BULLET_DODGE_SPEED = 0.70D;
    private static final java.util.Map<java.util.UUID, Long> DODGE_FX_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean bulletDodged(Player player) {
        if (player == null || player.m_9236_().f_46443_ || !player.m_6084_()
                || player.m_5833_()) {
            return false;
        }
        net.minecraft.world.phys.Vec3 v = player.m_20184_();
        return v.m_82556_() >= BULLET_DODGE_SPEED * BULLET_DODGE_SPEED;
    }

    private static boolean isAngelBulletDamage(DamageSource source) {
        if (source == null) {
            return false;
        }
        net.minecraft.world.entity.Entity direct = source.m_7640_();
        if (direct instanceof net.minecraft.world.entity.projectile.AbstractArrow
                || direct instanceof net.minecraft.world.entity.projectile.ThrownTrident) {
            return false;
        }
        String path = damagePath(source);
        String cls = direct != null ? direct.getClass().getName() : "";
        boolean bullet = path.contains("bullet") || path.contains("gun")
                || isGunDamage(source)
                || cls.startsWith("com.tacz.")
                || cls.startsWith("com.atsuishio.superbwarfare.");
        if (!bullet) {
            return false;
        }
        if (attributedAngel(source) != null
                || source.m_7639_() instanceof EntityBulletAngel) {
            return true;
        }
        return direct instanceof net.minecraft.world.entity.projectile.Projectile p
                && p.m_19749_() instanceof EntityBulletAngel;
    }

    public static void bulletDodgeFx(Player player) {
        try {
            if (player == null || !(player.m_9236_() instanceof ServerLevel level)) {
                return;
            }
            long now = level.m_46467_();
            java.util.UUID id = player.m_20148_();
            Long last = DODGE_FX_AT.get(id);
            if (last != null && now - last < 2L) {
                return;
            }
            if (DODGE_FX_AT.size() > 128) {
                DODGE_FX_AT.clear();
            }
            DODGE_FX_AT.put(id, now);
            double x = player.m_20185_();
            double y = player.m_20186_() + player.m_20206_() * 0.58D;
            double z = player.m_20189_();
            net.minecraft.core.particles.SimpleParticleType cloud =
                    (net.minecraft.core.particles.SimpleParticleType) ForgeRegistries.PARTICLE_TYPES
                            .getValue(new ResourceLocation("minecraft", "cloud"));
            if (cloud != null) {
                AngelVfx.send(level, cloud, x, y, z, 4, 0.18D, 0.16D, 0.18D, 0.02D);
            }
            var sound = ForgeRegistries.SOUND_EVENTS.getValue(
                    new ResourceLocation("minecraft", "entity.player.attack.sweep"));
            if (sound != null) {
                level.m_5594_(null, player.m_20183_(), sound,
                        net.minecraft.sounds.SoundSource.PLAYERS, 0.22F, 1.65F);
            }
            com.maidsmart.tool.PromaidLog.log("子弹闪避",
                    "target=" + player.m_20148_()
                            + " speed=" + String.format(java.util.Locale.ROOT, "%.2f",
                            player.m_20184_().m_82553_()));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.bulletDodgeFx", t);
        }
    }

    /**
     * R2034：浮游炮的隐形枪架（ArmorStand，带 PromaidAngelFunnel 标记）是她的演出机架，
     * 不能吃任何伤害。旧版被法术/横扫打掉后整组重建，顺带清空浮游炮冷却与开火节拍。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onFunnelStandImmune(
            net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        try {
            LivingEntity target = event.getEntity();
            if (target != null
                    && ((net.minecraft.world.entity.Entity) target)
                    .getPersistentData().m_128471_("PromaidAngelFunnel")) {
                event.setCanceled(true);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.funnelImmune", t);
        }
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAngelBulletDodge(
            net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        try {
            if (!(event.getEntity() instanceof Player player)
                    || player.m_9236_().f_46443_ || !player.m_6084_()) {
                return;
            }
            if (!isAngelBulletDamage(event.getSource()) || !bulletDodged(player)) {
                return;
            }
            event.setCanceled(true);
            bulletDodgeFx(player);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.bulletDodge", t);
        }
    }

    /**
     * R1661：连续枪击反馈（Forge 口径）。弹丸每命中一次都在 LivingAttackEvent 里补一次
     * 受击动画与轻量受伤音（2 拍节流）——原版 hurt 在 20 拍无敌帧内会吞掉后续子弹，
     * 速射看起来像「血条自己在掉」。格挡中的命中不补。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAngelBulletHurtFx(
            net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        try {
            if (!(event.getEntity() instanceof Player player) || player.m_9236_().f_46443_
                    || !player.m_6084_()) {
                return;
            }
            DamageSource source = event.getSource();
            String path = damagePath(source);
            if (!isProjectile(source) && !path.contains("bullet") && !path.contains("gun")) {
                return;
            }
            EntityBulletAngel angel = attributedAngel(source);
            if (angel == null || shieldBlocksAngelMelee(player, source)) {
                return;
            }
            long now = player.m_9236_().m_46467_();
            java.util.UUID id = player.m_20148_();
            Long last = GUN_FX_AT.get(id);
            if (last != null && now - last < 2L) {
                return;
            }
            if (GUN_FX_AT.size() > 128) {
                GUN_FX_AT.clear();
            }
            GUN_FX_AT.put(id, now);
            player.m_269405_(angel.m_20185_() - player.m_20185_(),
                    angel.m_20189_() - player.m_20189_());
            var hurtSound = ForgeRegistries.SOUND_EVENTS.getValue(
                    new ResourceLocation("minecraft", "entity.player.hurt"));
            if (hurtSound != null) {
                player.m_9236_().m_5594_(null, player.m_20183_(), hurtSound,
                        net.minecraft.sounds.SoundSource.PLAYERS, 0.55F,
                        1.1F + player.m_217043_().m_188501_() * 0.15F);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.bulletHurtFx", t);
        }
    }

    /**
     * R1967：机枪箭——非切磋 7 阶段持弓射出的箭每发命中都清空目标无敌帧；
     * 否则 5 拍一发的箭会被原版 20 拍无敌帧吞掉四分之三。玩家阵营不吃这条
     * （非切磋对玩家侧伤害本就归零）。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onMachineGunArrowHit(
            net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        try {
            LivingEntity target = event.getEntity();
            if (target.m_9236_().f_46443_) {
                return;
            }
            DamageSource source = event.getSource();
            if (!(source.m_7640_()
                    instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow)) {
                return;
            }
            // R2049：玩家/女仆连射箭（标记）同样每发清无敌帧，避免后续箭被原版无敌帧吞掉。
            if (com.maidsmart.combat.AngelBowItem.isRapidArrow(arrow)) {
                target.f_19802_ = 0;
                return;
            }
            if (target instanceof Player || EntityBulletAngel.isPlayerSide(target)) {
                return;
            }
            EntityBulletAngel angel = attributedAngel(source);
            if (angel == null || !AngelLoadout.usesMachineGunBow(angel, angel.getPhase().index())) {
                return;
            }
            target.f_19802_ = 0;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.machineGunArrowHit", t);
        }
    }

    /** R1470/R1472/R1660：玩家举盾挡住天使的近战——统一由本模组代挡，音效/耐久/反推齐全。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onShieldBlockAngelMelee(
            net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof Player player)) {
            return;
        }
        // R1671：第 5 段安全区域——整条事件取消，玩家连受击反馈都不该有
        if (zoneAbsorbsAngelHit(player, event.getSource())) {
            DUEL_NULLIFIED.put(player.m_20148_(), player.m_9236_().m_46467_());
            event.setCanceled(true);
            return;
        }
        if (shieldBlocksAngelMelee(player, event.getSource())
                && manualShieldBlock(player, event.getSource())) {
            if (manualShieldBlocksAngelMelee(player, event.getSource())) {
                forceShieldBlock(player, shieldAngel(player, event.getSource()), event.getAmount());
            } else {
                // R2106：携带守望之盾的正面代挡（无需手持举盾）。
                forceCarriedShieldBlock(player, shieldAngel(player, event.getSource()),
                        event.getAmount(), false);
            }
            event.setCanceled(true);
        }
    }

    /**
     * R1854：锁定期盾不再提供原版减伤。本模组的 {@code shieldBlocksAngelMelee} 已经拒绝它，
     * 但原版还会按「正在使用盾」再减一次；这里把这一记的格挡量归零，伤害直接落进去。
     */
    @SubscribeEvent
    public static void onShieldBlockBroken(
            net.minecraftforge.event.entity.living.ShieldBlockEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !shieldBroken(player, player.m_21211_())) {
            return;
        }
        EntityBulletAngel angel = shieldAngel(player, event.getDamageSource());
        if (angel == null || !duelProtectionFor(angel)) {
            return;
        }
        event.setBlockedDamage(0.0F);
        event.setShieldTakesDamage(false);
    }

    /** R1658：正面判定仍由 shieldBlocksAngelMelee 的 shieldFaces 把关；R1660：天使的近战
     *  一律由本模组代挡——原版对「正上方」无解，也不能保证音效/耐久一定出现。 */
    private static boolean manualShieldBlock(Player player, DamageSource source) {
        return true;
    }

    /** R1658：来袭者几乎在正上方/正下方（水平距离 < 0.2 格）——原版水平判定会漏掉。 */
    private static boolean overheadSource(Player player, DamageSource source) {
        Entity src = source.m_7640_() != null ? source.m_7640_() : source.m_7639_();
        if (src == null) {
            return false;
        }
        double dx = src.m_20185_() - player.m_20185_();
        double dz = src.m_20189_() - player.m_20189_();
        return dx * dx + dz * dz < 0.04D;
    }

    /**
     * R1471/R1472：投掷三叉戟撞到举盾的玩家——弹体当场收掉，并把她弹开一次。
     * 伤害链路的取消挡不住弹体本身，这里在命中当场把三叉戟收掉。
     */
    @SubscribeEvent
    public static void onAngelTridentHitShield(
            net.minecraftforge.event.entity.ProjectileImpactEvent event) {
        try {
            if (!(event.getProjectile()
                    instanceof net.minecraft.world.entity.projectile.ThrownTrident trident)
                    || !(event.getRayTraceResult()
                    instanceof net.minecraft.world.phys.EntityHitResult hit)
                    || !(hit.m_82443_() instanceof Player player)) {
                return;
            }
            boolean manual = shieldRaised(player);
            boolean carried = !manual
                    && com.maidsmart.combat.AngelShieldItem.hasCarriedAegis(player);
            if (!(trident.m_19749_() instanceof EntityBulletAngel angel)
                    || (!manual && !carried)
                    || !shieldFaces(player, trident.m_20185_(), trident.m_20186_(),
                            trident.m_20189_())) {
                return;
            }
            event.setImpactResult(net.minecraftforge.event.entity.ProjectileImpactEvent.ImpactResult
                    .STOP_AT_CURRENT_NO_DAMAGE);
            if (manual) {
                forceShieldBlock(player, angel, 8.0F);
            } else {
                forceCarriedShieldBlock(player, angel, 8.0F, false);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /** R1878：原版盾 + 任何声明 SHIELD_BLOCK 能力的其它模组盾。 */
    private static boolean isShield(ItemStack stack) {
        return stack != null && !stack.m_41619_()
                && (stack.m_41720_() instanceof net.minecraft.world.item.ShieldItem
                || stack.canPerformAction(net.minecraftforge.common.ToolActions.SHIELD_BLOCK));
    }

    /**
     * R1854 / R1870：这面盾是否处于破盾冷却。和原版卫道士斧完全一致——走
     * {@code ItemCooldowns}（物品类型冷却），冷却期间物品栏显示原版冷却遮罩、无法举盾。
     */
    public static boolean shieldBroken(Player player, ItemStack stack) {
        if (player == null || stack == null || stack.m_41619_()
                || !isShield(stack)) {
            return false;
        }
        // R2106：守望之盾·萨赫利尔永远不会被禁用/破盾。
        if (stack.m_41720_() instanceof com.maidsmart.combat.AngelShieldItem) {
            return false;
        }
        return player.m_36335_().m_41519_(stack.m_41720_());
    }

    /**
     * R1854 / R1870：强制破当前盾。逐行照抄原版 {@code Player#disableShield} 的落地效果
     * （物品冷却 + 停止举盾 + 广播 entityEvent 30），只把原版的 100 拍换成 30 秒。
     *
     * <p>原版卫道士斧的随机判定（0.25 + 抢夺效率×0.05，冲刺 +0.75）不照搬——需求是
     * 「挡下 100 次必定破盾」，次数已经承担了触发判定；这里只复刻破盾本身的观感与状态。
     */
    public static boolean breakPlayerShield(ServerLevel level, Player player, ItemStack shield) {
        if (level == null || player == null || shield == null || shield.m_41619_()
                || !isShield(shield)) {
            return false;
        }
        // R2106：守望之盾·萨赫利尔不可被禁用/破盾（天使 100 次破盾与卫道士劈盾均无效）。
        if (shield.m_41720_() instanceof com.maidsmart.combat.AngelShieldItem) {
            return false;
        }
        player.m_36335_().m_41524_(shield.m_41720_(), AngelTuning.shieldBreakCooldownTicks());
        player.m_5810_();
        level.m_7605_(player, (byte) 30);
        player.m_5661_(net.minecraft.network.chat.Component.m_237110_(
                "chat.maid_smart.angel.shieldBreak"), true);
        com.maidsmart.tool.PromaidLog.log("盾牌", "这面盾挡下 " + AngelTuning.shieldBreakBlocks()
                + " 次攻击 → 破盾，锁 " + (AngelTuning.shieldBreakCooldownTicks() / 20) + " 秒");
        return true;
    }

    /** R1471：玩家正抬着盾。 */
    private static boolean shieldRaised(Player player) {
        if (player == null || !player.m_6117_()) {
            return false;
        }
        ItemStack use = player.m_21211_();
        return !use.m_41619_() && isShield(use)
                && !shieldBroken(player, use);
    }

    /**
     * R1931：霜翼狙击的直伤走 setHealth，不经过原版受击事件；这里给盾牌补一条后门：
     * 切磋中举着有效盾牌时整发枪击被盾牌吃下，并按切磋格挡计 1 点耐久与格挡次数。
     */
    public static boolean blockFrostwingWithShield(Player player, EntityBulletAngel angel, float amount) {
        if (player == null || angel == null || player.m_9236_().f_46443_) {
            return false;
        }
        if (!angel.isPlayerDuel()) {
            return false;
        }
        if (shieldRaised(player)) {
            forceShieldBlock(player, angel, amount, true);
            return true;
        }
        // R2106：携带守望之盾的正面代挡（无需手持举盾）。
        ItemStack carried = com.maidsmart.combat.AngelShieldItem.findCarriedAegis(player);
        if (carried.m_41619_()) {
            return false;
        }
        if (!shieldFaces(player, angel.m_20185_(),
                angel.m_20186_() + angel.m_20206_() * 0.5D, angel.m_20189_())) {
            return false;
        }
        forceCarriedShieldBlock(player, angel, amount, true);
        return true;
    }

    /**
     * R2106：守望之盾·萨赫利尔「通用被动」——卫道士斧等禁盾手段对这面盾不生效。
     * 玩家正在举这面盾，或携带处于守望模式（默认）的这面盾时返回 true。
     */
    public static boolean shieldDisableImmune(Player player) {
        if (player == null) {
            return false;
        }
        try {
            if (player.m_6117_()) {
                // 正在举的若是普通盾，原版禁盾照常生效；只保护守望之盾本身。
                return com.maidsmart.combat.AngelShieldItem
                        .isAngelShield(player.m_21211_());
            }
            return com.maidsmart.combat.AngelShieldItem.hasCarriedAegis(player);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules.shieldDisableImmune", ignored);
            return false;
        }
    }

    /**
     * R2106：守望之盾·萨赫利尔携带守望模式的代挡入口（由 {@code AngelShieldGuard} 调用）。
     * 规则同原版盾：只挡正面、不挡 {@code bypasses_shield}、不挡穿透箭；手动举盾时交给既有链路。
     */
    public static boolean tryBlockWithCarriedShield(Player player, DamageSource source, float amount) {
        try {
            if (player == null || source == null || player.m_9236_().f_46443_
                    || amount <= 0.0F || !player.m_6084_()) {
                return false;
            }
            if (shieldRaised(player)) {
                return false;
            }
            if (source.m_269533_(BYPASSES_SHIELD_TAG) || isPiercingArrow(source)) {
                return false;
            }
            ItemStack carried = com.maidsmart.combat.AngelShieldItem.findCarriedAegis(player);
            if (carried.m_41619_()) {
                return false;
            }
            net.minecraft.world.phys.Vec3 from = damageSourcePosition(source);
            if (from == null || !shieldFaces(player, from.f_82479_, from.f_82480_, from.f_82481_)) {
                return false;
            }
            EntityBulletAngel angel = shieldAngel(player, source);
            boolean duel = angel != null && duelProtectionFor(angel);
            if (angel != null && !duel) {
                String path = damagePath(source);
                if (isMagicSource(source) || isExplosionDamage(path)
                        || path.contains("bullet") || path.contains("gun") || isProjectile(source)) {
                    return false;
                }
            }
            Entity attacker = angel != null ? angel : shieldDirect(source);
            forceCarriedShieldBlock(player, attacker, amount, duel);
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules.tryBlockWithCarriedShield", ignored);
            return false;
        }
    }

    /** R2106：携带守望之盾代挡的格挡表现（无耐久/无冷却/不可破）。 */
    private static void forceCarriedShieldBlock(Player player, Entity attacker, float amount,
                                                boolean forceDuel) {
        if (player == null || player.m_9236_().f_46443_) {
            return;
        }
        ItemStack carried = com.maidsmart.combat.AngelShieldItem.findCarriedAegis(player);
        if (carried.m_41619_()) {
            return;
        }
        // 原版格挡广播 entityEvent 29（客户端播 item.shield.block）。
        player.m_9236_().m_7605_(player, (byte) 29);
        if (player.m_9236_() instanceof net.minecraft.server.level.ServerLevel server) {
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_175830_,
                    player.m_20185_(), player.m_20186_() + 1.1D, player.m_20189_(),
                    8, 0.35D, 0.25D, 0.35D, 0.02D);
        }
        boolean duel = forceDuel
                || (attacker instanceof EntityBulletAngel duelAngel && duelProtectionFor(duelAngel));
        if (duel) {
            DUEL_NULLIFIED.put(player.m_20148_(), player.m_9236_().m_46467_());
            if (attacker instanceof EntityBulletAngel shieldAngel) {
                shieldAngel.registerDuelShieldBlock(forceDuel);
                SHIELD_COUNT_AT.put(player.m_20148_(), player.m_9236_().m_46467_());
            }
        }
        // 格挡动作可见反馈。
        player.m_6674_(net.minecraft.world.InteractionHand.MAIN_HAND);
        com.maidsmart.tool.PromaidLog.log("盾牌", "守望之盾携带代挡 amount=" + amount
                + " 切磋=" + duel + " 物=angel_shield");
        if (attacker instanceof LivingEntity living && living.m_6084_()) {
            double dx = living.m_20185_() - player.m_20185_();
            double dz = living.m_20189_() - player.m_20189_();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len > 1.0E-4D) {
                living.m_147240_(0.5D, dx / len, dz / len);
                player.m_147240_(0.4D, dx / len, dz / len);
            }
        }
    }

    private static final net.minecraft.tags.TagKey<DamageType> BYPASSES_SHIELD_TAG =
            net.minecraft.tags.TagKey.m_203882_(net.minecraft.core.registries.Registries.f_268580_,
                    new ResourceLocation("minecraft", "bypasses_shield"));

    private static boolean isPiercingArrow(DamageSource source) {
        return source != null
                && source.m_7640_() instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow
                && arrow.m_36796_() > 0;
    }

    private static net.minecraft.world.phys.Vec3 damageSourcePosition(DamageSource source) {
        if (source == null) {
            return null;
        }
        net.minecraft.world.phys.Vec3 from = source.m_7270_();
        if (from != null) {
            return from;
        }
        Entity e = source.m_7639_() != null ? source.m_7639_() : source.m_7640_();
        return e != null ? e.m_20182_() : null;
    }

    /** R1472 / R1658：按原版口径演一次盾牌格挡——客户端音效、耐久、双方反推。 */
    private static void forceShieldBlock(Player player, Entity attacker, float amount) {
        forceShieldBlock(player, attacker, amount, false);
    }

    private static void forceShieldBlock(Player player, Entity attacker, float amount, boolean forceDuel) {
        if (player == null || player.m_9236_().f_46443_) {
            return;
        }
        if (shieldBroken(player, player.m_21211_())) {
            return;
        }
        // 原版格挡会广播 entityEvent 29（客户端播 item.shield.block），这里不要再额外 playSound
        player.m_9236_().m_7605_(player, (byte) 29);
        // R1665：原版没有单独的格挡动作，补一圈电火花让「架开」看得见
        if (player.m_9236_() instanceof net.minecraft.server.level.ServerLevel server) {
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_175830_,
                    player.m_20185_(), player.m_20186_() + 1.1D, player.m_20189_(),
                    8, 0.35D, 0.25D, 0.35D, 0.02D);
        }
        ItemStack use = player.m_21211_();
        int before = use.m_41619_() ? 0 : use.m_41773_();
        int max = use.m_41619_() ? 0 : use.m_41776_();
        // R1666：切磋保护——挡下她的任何一击都只扣 1 点耐久（不再按伤害数值扣、也不再要求 >=3）
        boolean duel = forceDuel
                || (attacker instanceof EntityBulletAngel duelAngel && duelProtectionFor(duelAngel));
        if (duel) {
            // R1669：记下这一拍是正面挡下的——settleDuelDamage 不许再按缺口把伤害补写回来
            DUEL_NULLIFIED.put(player.m_20148_(), player.m_9236_().m_46467_());
            // R1788：1~3 段格挡奖励计数（满 10 次由实体侧停手 5 秒）
            if (attacker instanceof EntityBulletAngel shieldAngel) {
                shieldAngel.registerDuelShieldBlock(forceDuel);
                SHIELD_COUNT_AT.put(player.m_20148_(), player.m_9236_().m_46467_());
            }
        }
        if (!use.m_41619_() && (duel || amount >= 3.0F)) {
            int dmg = duel ? 1 : (1 + net.minecraft.util.Mth.m_14143_(amount));
            var hand = player.m_7655_();
            ItemStack current = use;
            use.m_41622_(dmg, player, p -> {
                p.m_21166_(hand == net.minecraft.world.InteractionHand.MAIN_HAND
                        ? net.minecraft.world.entity.EquipmentSlot.MAINHAND
                        : net.minecraft.world.entity.EquipmentSlot.OFFHAND);
                if (player.m_21211_() == current) {
                    player.m_21253_(); // 盾碎：收掉使用状态（原版同款）
                }
            });
        }
        // R1661/R1665：耐久补偿——Unbreaking 掷出「这一记不掉耐久」时至少扣 1 点。
        // 不用 isDamageableItem（Unbreakable 也会被算成不可损，日志里看不到原因）；
        // 直接看最大耐久 + Unbreakable NBT，并把原因写进日志。
        ItemStack after = player.m_21211_();
        boolean unbreakable = !after.m_41619_() && after.m_41783_() != null
                && after.m_41783_().m_128471_("Unbreakable");
        if (!after.m_41619_() && after.m_41776_() > 0 && !unbreakable
                && after.m_41773_() <= before) {
            int forced = Math.min(Math.max(0, after.m_41776_() - 1), before + 1);
            if (forced > before) {
                after.m_41721_(forced);
            }
        }
        // R1661：格挡动作——盾牌不在攻击位，用一次摆臂让「架开」这件事有可见反馈
        player.m_6674_(player.m_7655_());
        // R1660/R1665：格挡诊断——耐久与不可损原因都写出来
        com.maidsmart.tool.PromaidLog.log("盾牌", "代挡 amount=" + amount
                + " 耐久=" + before + "->" + (player.m_21211_().m_41619_()
                ? "碎" : String.valueOf(player.m_21211_().m_41773_()))
                + "/" + max + " 不可破=" + unbreakable + " 切磋=" + duel + " 举盾=" + player.m_6117_()
                + " 物=" + (after.m_41619_() ? "空"
                : net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(after.m_41720_())));
        if (attacker instanceof LivingEntity living && living.m_6084_()) {
            double dx = living.m_20185_() - player.m_20185_();
            double dz = living.m_20189_() - player.m_20189_();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len > 1.0E-4D) {
                living.m_147240_(0.5D, dx / len, dz / len);
                player.m_147240_(0.4D, dx / len, dz / len);
            }
        }
    }

    /** R1658：盾牌只挡正面；R1669：改成 3D 视角锥——她从天而降俯冲时也算正面，
     *  不再因为「抬头时水平朝向分量接近 0、正负号随机」而漏挡。 */
    private static boolean shieldFaces(Player player, double sx, double sy, double sz) {
        double dx = sx - player.m_20185_();
        double dy = sy - (player.m_20186_() + player.m_20206_() * 0.6D);
        double dz = sz - player.m_20189_();
        net.minecraft.world.phys.Vec3 look = player.m_20252_(1.0F);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.05D) {
            return true;
        }
        // R1878：面向 = 前方半球。2.5 格内不挑角度；再远按 3D 前方 / 水平前方判定，
        // 不再用 60° 窄锥——抬头、低头、贴身擦过都算挡住。
        double h2 = dx * dx + dz * dz;
        if (h2 < 6.25D) {
            return true;
        }
        double dot = (look.f_82479_ * dx + look.f_82480_ * dy + look.f_82481_ * dz) / len;
        if (dot >= 0.0D) {
            return true;
        }
        return look.f_82479_ * dx + look.f_82481_ * dz > 0.0D;
    }

    /**
     * R1670：这一记会不会被举盾正面挡下。行为类在强制补伤之前共用同一个判据——
     * 「伤害事件被盾取消 → 强制补伤又把它打回来」是第 5 段越挡越痛的另一半原因。
     */
    public static boolean shieldBlocksFor(Player player, Entity attacker) {
        if (player == null || attacker == null || player.m_9236_().f_46443_) {
            return false;
        }
        if (!(attacker instanceof EntityBulletAngel angel) || !duelProtectionFor(angel)) {
            return false;
        }
        boolean protectedNow = shieldRaised(player)
                || com.maidsmart.combat.AngelShieldItem.hasCarriedAegis(player);
        return protectedNow
                && shieldFaces(player, attacker.m_20185_(),
                attacker.m_20186_() + attacker.m_20206_() * 0.5D, attacker.m_20189_());
    }

    /** R1670：行为类短路时补一次格挡表现（音效 / 耐久 / 反推），同一玩家 5 拍最多一次。 */
    public static void playDuelShieldBlock(Player player, Entity attacker) {
        if (player == null || attacker == null || player.m_9236_().f_46443_) {
            return;
        }
        long now = player.m_9236_().m_46467_();
        Long last = SHIELD_FX_AT.get(player.m_20148_());
        if (last != null && now - last < 5L) {
            return;
        }
        SHIELD_FX_AT.put(player.m_20148_(), now);
        if (shieldRaised(player)) {
            forceShieldBlock(player, attacker, 8.0F);
        } else if (com.maidsmart.combat.AngelShieldItem.hasCarriedAegis(player)) {
            forceCarriedShieldBlock(player, attacker, 8.0F, false);
        }
    }

    /** R1664：法术伤害源——优先星之魔女同款 {@code irons_spellbooks:ender_magic}，
     *  缺这个模组时退回原版魔法。 */
    /** R1735：给玩家的狐火——同一个伤害类型，但归因到她：1 血闸门认得出这一口，
     *  真要致死时死亡文案也带名字（不再是无主的「烧成了灰烬」）。 */
    static DamageSource foxDreamFireOf(ServerLevel level, EntityBulletAngel angel) {
        try {
            var key = net.minecraft.resources.ResourceKey.m_135785_(
                    net.minecraft.core.registries.Registries.f_268580_,
                    new net.minecraft.resources.ResourceLocation("maid_smart", "fox_dream_fire"));
            var holder = level.m_9598_()
                    .m_175515_(net.minecraft.core.registries.Registries.f_268580_)
                    .m_203636_(key).orElse(null);
            if (holder != null) {
                return new DamageSource(holder, angel, angel);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.foxDreamFireOf", t);
        }
        return foxDreamFire(level, angel);
    }

    static DamageSource magicSource(EntityBulletAngel angel) {
        try {
            var key = net.minecraft.resources.ResourceKey.m_135785_(
                    net.minecraft.core.registries.Registries.f_268580_,
                    new ResourceLocation("irons_spellbooks", "ender_magic"));
            var holder = angel.m_9236_().m_9598_()
                    .m_175515_(net.minecraft.core.registries.Registries.f_268580_)
                    .m_203636_(key).orElse(null);
            if (holder != null) {
                return new DamageSource(holder, angel, angel);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.magicSource", t);
        }
        return angel.m_269291_().m_269104_(angel, angel);
    }

    /** R1762/R2093：过载两半伤害类型——普通半 maid_smart:overload（护甲/附魔/效果照常）
     *  与绝对半 maid_smart:overload_true（穿过护甲/效果/附魔）；两半都在受击前清目标
     *  无敌帧并登记 bypasses_cooldown，创造保护照常；类型缺失时兜底普通攻击伤。 */
    public static DamageSource overloadSource(EntityBulletAngel angel, boolean absolute) {
        try {
            var key = net.minecraft.resources.ResourceKey.m_135785_(
                    net.minecraft.core.registries.Registries.f_268580_,
                    new ResourceLocation("maid_smart",
                            absolute ? "overload_true" : "overload"));
            var holder = angel.m_9236_().m_9598_()
                    .m_175515_(net.minecraft.core.registries.Registries.f_268580_)
                    .m_203636_(key).orElse(null);
            if (holder != null) {
                return new DamageSource(holder, angel, angel);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.overloadSource", t);
        }
        return angel.m_269291_().m_269333_(angel);
    }

    /** R2092：阿瓦契尔/霜翼专用最高档伤害源：穿透护甲/抗性/附魔、冷却、无敌帧与护盾。 */
    public static DamageSource avachielSource(LivingEntity attacker) {
        if (attacker == null) {
            return null;
        }
        try {
            var key = net.minecraft.resources.ResourceKey.m_135785_(
                    net.minecraft.core.registries.Registries.f_268580_,
                    new ResourceLocation("maid_smart", "avachiel"));
            var holder = attacker.m_9236_().m_9598_()
                    .m_175515_(net.minecraft.core.registries.Registries.f_268580_)
                    .m_203636_(key).orElse(null);
            if (holder != null) {
                return new DamageSource(holder, attacker, attacker);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.avachielSource", t);
        }
        return attacker.m_269291_().m_269333_(attacker);
    }

    /** R2095：给伤害源换一个临时箭直接来源，让依赖直接实体类型的远程判定走正常受击入口。 */
    private static DamageSource projectileSource(LivingEntity attacker, LivingEntity target,
                                                 String typePath) {
        if (attacker == null) {
            return null;
        }
        try {
            var key = net.minecraft.resources.ResourceKey.m_135785_(
                    net.minecraft.core.registries.Registries.f_268580_,
                    new ResourceLocation("maid_smart", typePath));
            var holder = attacker.m_9236_().m_9598_()
                    .m_175515_(net.minecraft.core.registries.Registries.f_268580_)
                    .m_203636_(key).orElse(null);
            if (holder != null) {
                Entity direct = null;
                try {
                    direct = net.minecraft.world.entity.EntityType.f_20548_.m_20615_(attacker.m_9236_());
                    if (direct != null) {
                        double tx = target == null ? attacker.m_20185_() : target.m_20185_();
                        double ty = target == null ? attacker.m_20186_()
                                : target.m_20186_() + target.m_20206_() * 0.5D;
                        double tz = target == null ? attacker.m_20189_() : target.m_20189_();
                        direct.m_6034_(tx, ty, tz);
                        if (direct instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow) {
                            arrow.m_5602_(attacker);
                        }
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelRules.projectileDirect", t);
                }
                return new DamageSource(holder, direct != null ? direct : attacker, attacker);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.projectileSource", t);
        }
        return null;
    }

    /** R2095：阿瓦契尔枪伤受击管线兜底源（直接来源为临时箭，攻击者仍归天使/玩家）。 */
    public static DamageSource avachielProjectileSource(LivingEntity attacker, LivingEntity target) {
        DamageSource source = projectileSource(attacker, target, "avachiel");
        return source != null ? source : avachielSource(attacker);
    }

    /** R2095：过载受击管线源（保持 overload/overload_true 类型，仅把直接来源换成临时箭）。 */
    public static DamageSource overloadProjectileSource(EntityBulletAngel angel, boolean absolute,
                                                        LivingEntity target) {
        DamageSource source = projectileSource(angel, target,
                absolute ? "overload_true" : "overload");
        return source != null ? source : overloadSource(angel, absolute);
    }

    /** R1763：终局死界式随机类型池——普通半每发从原版伤害类型里随机抽一种
     * （指令 / 虚空 / 边界除外）；按 registryAccess 缓存。 */
    private static Object odPoolOwner;
    private static final java.util.List<net.minecraft.core.Holder<net.minecraft.world.damagesource.DamageType>>
            OD_POOL = new java.util.ArrayList<>();

    public static DamageSource overloadRandomSource(EntityBulletAngel angel) {
        try {
            var access = angel.m_9236_().m_9598_();
            if (access != odPoolOwner || OD_POOL.isEmpty()) {
                OD_POOL.clear();
                var registry = access.m_175515_(
                        net.minecraft.core.registries.Registries.f_268580_);
                for (var holder : registry.m_203611_().toList()) {
                    String id = holder.m_203543_()
                            .map(key -> key.m_135782_().toString()).orElse("");
                    if (!id.startsWith("minecraft:")) {
                        continue;
                    }
                    String path = id.substring("minecraft:".length());
                    if (path.equals("generic_kill") || path.equals("out_of_world")
                            || path.equals("outside_border")) {
                        continue;
                    }
                    OD_POOL.add(holder);
                }
                odPoolOwner = access;
            }
            if (!OD_POOL.isEmpty()) {
                var type = OD_POOL.get(angel.m_9236_().f_46441_.m_188503_(OD_POOL.size()));
                return new DamageSource(type, angel, angel);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.overloadRandomSource", t);
        }
        return angel.m_269291_().m_269333_(angel);
    }

    /** R1552/R1586：复活、开场鞠躬期间无敌——在事件层取消一切指向她的受击，
     * 其它模组的监听器也看不到这一次（与复活同一份口径）。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST,
            receiveCanceled = true)
    public static void onReviveInvulnerable(LivingAttackEvent event) {
        if (event.getEntity() instanceof EntityBulletAngel angel
                && (angel.isReviving() || angel.isIntro() || angel.isCapGuarded())) {
            event.setCanceled(true);
        }
    }

    /** R1554：怨灵守卫——她 128 格内的玩家，怨灵类生物造成的一切受击在事件层取消
     *  （挡住普通击打；待处决队列由 tickGhostGuardServer 每拍拆掉，处决兜底写血绕不过事件层）。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onHorrorGuard(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer victim)
                || victim.m_9236_().f_46443_) {
            return;
        }
        DamageSource source = event.getSource();
        if (!AngelTargeting.isHorrorMob(source.m_7639_())
                && !AngelTargeting.isHorrorMob(source.m_7640_())) {
            return;
        }
        if (!victim.m_9236_().m_45976_(EntityBulletAngel.class,
                victim.m_20191_().m_82400_(128.0D)).isEmpty()) {
            event.setCanceled(true);
        }
    }

    // ---------------- R1555：非战斗交互（对齐 hatmod Teto 的交互体系） ----------------

    private static final java.util.Set<String> CHAT_COME = java.util.Set.of(
            "天使来", "天使过来", "天使回来", "天使到这来", "天使到这", "天使传送",
            "来吧天使", "过来天使", "天使come", "天使comehere", "angelcome",
            // R1601：语义对齐——更多口语召回说法（包含匹配后按需补词）
            "天使快回来", "天使到我身边", "天使回我身边", "召唤天使");
    private static final java.util.Set<String> CHAT_BYE = java.util.Set.of(
            "天使走开", "天使离开", "天使再见", "天使拜拜", "天使滚",
            "天使别跟着我", "天使回去", "天使bye", "天使byebye", "angelbye", "天使goaway",
            // R1568：口语也要带「天使」前缀——多人服里裸的「再见」不能吃掉别人的正常聊天
            "天使你走吧", "天使你离开吧");
    private static final java.util.Set<String> CHAT_TALK = java.util.Set.of(
            "天使说说", "天使说两句", "天使聊天", "和天使聊天", "跟天使说话", "天使talk", "天使chat");
    /** R1601：她在哪——报坐标不传送 */
    private static final java.util.Set<String> CHAT_WHERE = java.util.Set.of(
            "天使在哪", "天使你在哪", "天使在哪里", "天使去哪了", "天使where", "angelwhere");

    /** R1555：聊天短语归一化——小写、去全部空白（含全角）、去尾部标点 */
    private static String normalizeChat(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.toLowerCase().replaceAll("\\s+", "")
                .replaceAll("[。，！？!?,.;~～…、]+$", "");
    }

    /** R1601：全域对话——她再远/区块卸载也能被一句话叫动（R1600 的 findAnyAngel 链路）。 */
    private static EntityBulletAngel nearestChatAngel(net.minecraft.server.level.ServerPlayer player) {
        return EntityBulletAngel.findAnyAngel(player.m_9236_());
    }

    /** R1601：语义对齐——短语集合改为「包含」匹配（仍要求带「天使/angel」指向词）。 */
    private static boolean matchChat(String text, java.util.Set<String> words) {
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** R1601：维度名——只挑常用三界，其余回退注册路径。 */
    private static String niceDimName(net.minecraft.world.level.Level level) {
        String path = level.m_46472_().m_135782_().m_135815_();
        if (path.equals("overworld")) {
            return "主世界";
        }
        if (path.equals("the_nether")) {
            return "下界";
        }
        if (path.equals("the_end")) {
            return "末地";
        }
        return path;
    }

    /** R1555：聊天指令——「天使回来 / 在哪 / 走开 / 说说」；命中即取消消息、回一句 */
    @SubscribeEvent
    public static void onAngelChat(net.minecraftforge.event.ServerChatEvent event) {
        String text = normalizeChat(event.getRawText());
        if (text.isEmpty()) {
            return;
        }
        net.minecraft.server.level.ServerPlayer player = event.getPlayer();
        if (!(player.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        EntityBulletAngel angel = nearestChatAngel(player);
        if (angel == null) {
            return;
        }
        // R1601：语义对齐——集合改「包含」匹配；新增 where（报坐标）
        String action = matchChat(text, CHAT_COME) ? "come"
                : matchChat(text, CHAT_BYE) ? "bye"
                : matchChat(text, CHAT_WHERE) ? "where"
                : matchChat(text, CHAT_TALK) ? "talk" : null;
        if (action == null) {
            return;
        }
        event.setCanceled(true);
        // R1767：语音不再吃 2 秒总闸——每一条聊天指令都给回应
        boolean combat = angel.getPhase().index() != 0;
        switch (action) {
            case "come" -> {
                // R1622：召回不再拒绝——战斗中也照传（用户口径：玩家可以无条件召回）
                // R1601：跨维度全域召回——与刷怪蛋同一条链（summonTo 自带落位）
                angel.tpCooldown = AngelRules.TELEPORT_COOLDOWN;
                angel.summonTo(player);
                angel.sayCooled(player, "chat.maid_smart.angel.chatCome", 1, "chat_come", 0L);
            }
            case "where" -> {
                // R1601：报坐标——她把当前维度与位置说给说话人（不传送）
                angel.sayCooledArgs(player, "chat.maid_smart.angel.chatWhere", "chat_where", 0L,
                        niceDimName(angel.m_9236_()),
                        (int) Math.floor(angel.m_20185_()),
                        (int) Math.floor(angel.m_20186_()),
                        (int) Math.floor(angel.m_20189_()));
            }
            case "bye" -> {
                // 殉道坛天使不会离开世界：聊天送别不生效
                if (angel.isAltarAnchored()) {
                    angel.sayCooledArgs(player, "chat.maid_smart.angel.altarStay", "chat_altar_stay", 0L);
                    return;
                }
                if (combat) {
                    angel.sayCooled(player, "chat.maid_smart.angel.chatBusy", 2, "chat_busy", 0L);
                    return;
                }
                angel.sayCooled(player, "chat.maid_smart.angel.chatBye", 1, "chat_bye", 0L);
                angel.beginFarewell(player);
            }
            default -> angel.chatTalk(player);
        }
    }

    /** R1597/R1598：终段裁决——女仆承伤 ×10；玩家与友方单位 ×0.2；其余生物照旧。 */
    @SubscribeEvent
    public static void onFinalVerdictDamage(LivingHurtEvent event) {
        EntityBulletAngel angel = attributedAngel(event.getSource());
        if (angel == null
                || event.getEntity() == angel
                || !EntityBulletAngel.finalVerdictOf(angel)) {
            return;
        }
        // R1598：×0.2 只对玩家与友方（玩家阵营）单位；其它生物不缩放
        if (event.getEntity() instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid) {
            event.setAmount(event.getAmount() * 10.0F);
        } else if (EntityBulletAngel.isPlayerSide(event.getEntity())) {
            event.setAmount(event.getAmount() * 0.2F);
        }
    }

    /** R1555：主人受重击（≥8 点）——0 态的她在 32 格内会说一句（每玩家 200 拍冷却） */
    @SubscribeEvent
    public static void onOwnerHurt(LivingHurtEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer victim)
                || event.getAmount() < 8.0F || victim.m_9236_().f_46443_ || victim.m_7500_()) {
            return;
        }
        for (EntityBulletAngel angel : victim.m_9236_().m_45976_(EntityBulletAngel.class,
                victim.m_20191_().m_82400_(32.0D))) {
            if (angel.getPhase().index() != 0) {
                continue;
            }
            if (angel.dialogueGate(victim, EntityBulletAngel.DIALOGUE_CD)) {
                angel.sayCooled(victim, "chat.maid_smart.angel.ownerHurt", 2, "owner_hurt", 200L);
            }
            break;
        }
    }

    /** R1555：玩家死亡——48 格内的她按死因说一句（每玩家 60 拍冷却） */
    @SubscribeEvent
    public static void onOwnerDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer victim)
                || victim.m_9236_().f_46443_ || victim.m_7500_()) {
            return;
        }
        // R1561：击杀过玩家的生物进她的永久可索敌名单（玩家自己不算）
        if (event.getSource().m_7639_() instanceof LivingEntity killer
                && !(killer instanceof Player) && killer != victim) {
            AngelTargeting.notePlayerKiller(killer);
        }
        String prefix;
        Object[] args = new Object[0];
        String msg = event.getSource().m_19385_();
        if (msg.equals("outOfWorld")) {
            prefix = "chat.maid_smart.angel.ownerDieVoid";
        } else if (event.getSource().m_269533_(DamageTypeTags.f_268549_)) {
            prefix = "chat.maid_smart.angel.ownerDieFall";
        } else if (event.getSource().m_269533_(DamageTypeTags.f_268745_)) {
            prefix = "chat.maid_smart.angel.ownerDieFire";
        } else if (event.getSource().m_269533_(DamageTypeTags.f_268581_)) {
            prefix = "chat.maid_smart.angel.ownerDieDrown";
        } else if (event.getSource().m_269533_(DamageTypeTags.f_268725_)) {
            prefix = "chat.maid_smart.angel.ownerDieBoom";
        } else if (event.getSource().m_7639_() instanceof LivingEntity killer) {
            for (EntityBulletAngel angel : victim.m_9236_().m_45976_(EntityBulletAngel.class,
                    victim.m_20191_().m_82400_(48.0D))) {
                angel.sayCooledArgs(victim, "chat.maid_smart.angel.ownerDieMob"
                                + (1 + victim.m_217043_().m_188503_(2)),
                        "owner_die", 60L, killer.m_20078_());
                break;
            }
            return;
        } else {
            prefix = "chat.maid_smart.angel.ownerDieFall";
        }
        // R1561：爆炸死只剩一句
        int count = prefix.endsWith("ownerDieBoom") ? 1 : 2;
        for (EntityBulletAngel angel : victim.m_9236_().m_45976_(EntityBulletAngel.class,
                victim.m_20191_().m_82400_(48.0D))) {
            angel.sayCooledArgs(victim, prefix + (1 + victim.m_217043_().m_188503_(count)),
                    "owner_die", 60L, args);
            break;
        }
    }


    // R1636：神明加护不再兜命——死了就是死了。旧版在 LivingDeathEvent 里无条件取消死亡并
    // 回 75% 血 / 1 血（「神谕重临」），现在是真正的致命伤，直接走死亡结算。


    /**
     * R1636：玩家被任何非玩家单位打到（≥1 点）——无条件把出手者记成敌人并当场回一句。
     * 玩家死亡走另一句（{@link #onPlayerDeathByUnit}）。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onPlayerHurtByUnit(net.minecraftforge.event.entity.living.LivingHurtEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getAmount() < 1.0F
                || player.m_9236_().f_46443_) {
            return;
        }
        // R1644：她自己的矛/枪打中玩家不算「别人打了玩家」——旧版把弹体记进威胁表
        // 还说复仇台词，观感就是「她伤到玩家后把自己列入索敌」。
        if (attributedAngel(event.getSource()) != null) {
            return;
        }
        notifyPlayerAttacker(player, event.getSource().m_7639_(), false);
    }

    /** R1636：玩家死亡——出手者无条件记成敌人，另一句台词。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onPlayerDeathByUnit(
            net.minecraftforge.event.entity.living.LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.m_9236_().f_46443_) {
            return;
        }
        // R1644：她自己的致命一击同理，不记仇、不说复仇台词。
        if (attributedAngel(event.getSource()) != null) {
            return;
        }
        notifyPlayerAttacker(player, event.getSource().m_7639_(), true);
    }

    /** 全维度（同世界）天使都记这一笔；同世界通常只有她一只。 */
    private static void notifyPlayerAttacker(Player player, net.minecraft.world.entity.Entity attacker,
                                             boolean lethal) {
        if (!(attacker instanceof LivingEntity living) || living == player
                || attacker instanceof Player) {
            return;
        }
        // R1644：任何天使（含幻影/弹体归因到的她）都不进复仇名单。
        if (living instanceof EntityBulletAngel) {
            return;
        }
        if (!(player.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        for (EntityBulletAngel angel : server.m_45976_(EntityBulletAngel.class,
                player.m_20191_().m_82400_(512.0D))) {
            angel.notePlayerAttacker(living, player, lethal);
        }
    }

    /** R1621：7/8/9 段压力档——玩家吃 70%/80%/90% 减伤；8/9 段玩家对她是 3/5 倍伤害。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onPhasePressure(
            net.minecraftforge.event.entity.living.LivingDamageEvent event) {
        if (event.isCanceled() || event.getAmount() <= 0.0F) {
            return;
        }
        LivingEntity victim = event.getEntity();
        if (victim instanceof Player) {
            EntityBulletAngel angel = attributedAngel(event.getSource());
            // R1658：切磋伤害已在入口按段位减伤——这里只补非切磋场次，避免叠乘
            // R1664：法术不吃这段物理减伤
            if (angel != null && !angel.isPlayerDuel() && !isMagicSource(event.getSource())) {
                float scale = angel.playerTakenScale();
                if (scale < 1.0F) {
                    event.setAmount(event.getAmount() * scale);
                }
            }
            return;
        }
        if (victim instanceof EntityBulletAngel angel) {
            boolean playerDealt = event.getSource().m_7639_() instanceof Player;
            // R1742：鞘翅滑翔中的玩家打她 → 伤害减半（俯冲游走打法，与爆炸减半同一档）
            boolean playerGliding = event.getSource().m_7639_()
                    instanceof net.minecraft.world.entity.player.Player glider
                    && glider.m_21255_();
            // R1736：玩家一方对天使的爆炸伤害减半。1.20.1 的 TNT / 末地水晶 / 重生锚爆炸不记
            // 点火者（爆源的因是 null），所以切磋里凡不是她自己的爆炸，都按挑战者打出来的算。
            boolean playerExplosion = isExplosionDamage(damagePath(event.getSource()))
                    && attributedAngel(event.getSource()) == null
                    && (playerDealt || angel.isPlayerDuel());
            // R1766 / R1793：禁忌咒言——她被玩家的法术打中 → 立刻打断施法、清掉场上法术，
            // 接下来 10 秒不能施法。不再限制第 7 段/切磋，任何段位与 0 态都生效。
            if (playerDealt && isMagicSource(event.getSource())) {
                boolean fresh = !angel.isSilenced();
                angel.markSilenced();
                com.maidsmart.combat.MaidSpellCastCompat.stopCasting(angel);
                int cleared = com.maidsmart.combat.MaidSpellCastCompat.clearAngelSpells(angel);
                if (cleared > 0) {
                    com.maidsmart.tool.PromaidLog.log("切磋机制",
                            "法术命中：清除场上法术实体 " + cleared + " 个");
                }
                if (fresh && event.getSource().m_7639_() instanceof Player caster) {
                    caster.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                            "hint.maid_smart.angel.spell_break"), true);
                }
            }
            if (!playerDealt && !playerExplosion) {
                if (isLethalWeaponSource(event.getSource())) {
                    event.setAmount(1.0F);
                }
                return;
            }
            // R1765：玩家对她的增伤机制全部删除（旧的风灵定身窗口加成 / 夺器叠层 /
            // 翻倍上限一并退役）——玩家按自己的基础输出打她
            float mult = 1.0F;
            if (angel.isPlayerDuel()) {
                // R1677：被玩家打中 → 10 秒无法回血、黄心清空
                // R1743：鞘翅滑翔玩家的攻击不触发禁疗——滑翔打她已有减半与轻拖两道惩罚
                // R1900：触发单发限伤的命中也不给禁疗
                if (!playerGliding && !angel.hitCappedThisTick()) {
                    angel.markNoHeal();
                }
            }
            // R1736：爆炸只结算一半——放在段位倍率与切磋翻倍上限之后乘
            if (playerExplosion) {
                mult *= 0.5F;
            }
            // R1742：滑翔减半也放在最后乘（与爆炸减半可叠加：滑翔玩家引爆的爆炸 1/4）
            if (playerGliding) {
                mult *= 0.5F;
            }
            // R1765：最后阶段不再有 99% 全类型免伤——玩家可以正面打穿
            if (Math.abs(mult - 1.0F) > 1.0E-4F) {
                event.setAmount(event.getAmount() * mult);
            }
            if (isLethalWeaponSource(event.getSource())) {
                event.setAmount(1.0F);
            }
        }
    }

    /** R1654/R1785：1.20.1 的万法皆通会在 hurt 与 setHealth 两层拦下天使重锤对女仆的伤害。
     *  <p>注入口径：关掉友伤还原后释放该女仆的守卫 floor，直接写血量同步数据——绕过
     *  {@code LivingEntity.setHealth} 的 onSetHealth 闸与 {@code MaidDamageProcessor} 判定；
     *  死亡结算也留在同一窗口内，避免 {@code shouldBlockDeath} 按旧 floor 抬血。
     *  R1655：floor &gt; 0（切磋名单里的女仆）只写到 1 血，死亡留给 checkAllyDefeat 定住。
     *  R1787：同一注入通道扩展到重锤平A、空袭飞砸、龙卷炮弹/落雷/狐火等所有天使打女仆的路径。 */
    private static java.lang.reflect.Field MAIDSPELL_FRIENDLY_FIELD;
    private static java.lang.reflect.Method MAIDSPELL_ATTEMPT;
    /** 1.8.x~1.9.3：官方旁路 {@code MaidHealthWriteGuard.runBypassing(Runnable)}。 */
    private static java.lang.reflect.Method MAIDSPELL_BYPASS;
    /** 1.9.4 起：{@code MaidHealthWriteGuard.write(EntityMaid, EntityDataAccessor, float, boolean)}。 */
    private static java.lang.reflect.Method MAIDSPELL_WRITE;
    private static boolean maidspellFriendlyScanned;

    public static boolean forceMaidMaceDamage(LivingEntity target,
                                              net.minecraft.world.damagesource.DamageSource source,
                                              float hpBefore, float amount, float floor) {
        return forceMaidDamage(target, source, hpBefore, amount, floor, false, "重锤·女仆");
    }

    /**
     * R1787：1.20.1 对女仆的通用伤害注入——重锤平A、空袭飞砸、龙卷炮弹/落雷/狐火共用。
     * <p>只在调用方确认「原版通道没能改变血量」时调用，避免二次扣血。先按原版护甲公式折算
     * （{@code bypassArmor} 或伤害类型带 {@code bypasses_armor} 时跳过），再直接写血量同步数据。
     */
    public static boolean forceMaidDamage(LivingEntity target,
                                          net.minecraft.world.damagesource.DamageSource source,
                                          float hpBefore, float amount, float floor,
                                          boolean bypassArmor, String label) {
        if (!(target instanceof EntityMaid maid) || amount <= 0.0F) {
            return false;
        }
        try {
            float dealt;
            boolean bypass = bypassArmor || (source != null
                    && source.m_269533_(net.minecraft.tags.DamageTypeTags.f_268490_));
            if (bypass) {
                dealt = amount;
            } else {
                float armor = (float) target.m_21133_(
                        net.minecraft.world.entity.ai.attributes.Attributes.f_22276_);
                float tough = (float) target.m_21133_(
                        net.minecraft.world.entity.ai.attributes.Attributes.f_22278_);
                dealt = net.minecraft.world.damagesource.CombatRules.m_19272_(
                        amount, armor, tough);
                if (dealt <= 0.01F) {
                    dealt = amount;
                }
            }
            float after = Math.max(Math.max(0.0F, floor), hpBefore - dealt);
            if (after >= target.m_21223_() - 0.01F) {
                return false;
            }
            boolean restore = setMaidspellFriendly(false);
            boolean wrote = false;
            try {
                // 先让上一次命中记下的 floor 失效，否则写血当场会被抬回旧值
                if (MAIDSPELL_ATTEMPT != null) {
                    MAIDSPELL_ATTEMPT.invoke(null, target, source);
                }
                wrote = injectMaidHealth(maid, after);
                if (!wrote) {
                    // 旁路不可用（未装万法皆通/反射缺失）时退回 setHealth 通道
                    Runnable write = () -> target.m_21153_(after);
                    if (MAIDSPELL_BYPASS != null) {
                        MAIDSPELL_BYPASS.invoke(null, write);
                    } else {
                        write.run();
                    }
                    wrote = target.m_21223_() <= after + 0.01F;
                }
                if (after <= 0.0F && target.m_21223_() <= 0.01F) {
                    // 仍在「友伤还原关闭」窗口内：死亡闸不会按旧 floor 把血抬回来
                    target.m_6667_(source);
                }
            } finally {
                setMaidspellFriendly(restore);
            }
            com.maidsmart.tool.PromaidLog.log(label, "注入伤害 target="
                    + com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " " + hpBefore + "->" + target.m_21223_() + " 期望=" + after
                    + " 伤害=" + dealt + " 写入=" + wrote);
            return target.m_21223_() < hpBefore - 0.01F;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.forceMaidDamage", t);
            return false;
        }
    }

    /** R1787：天使打女仆时的留血下限——切磋当事人/玩家阵营留 1 血，其余可致死。 */
    public static float maidDamageFloor(EntityBulletAngel angel, LivingEntity target) {
        return angel != null && (angel.guardsInDuel(target) || isProtected(target))
                ? SURVIVAL_FLOOR : 0.0F;
    }

    /** R1785：直接写女仆的血量同步数据——绕开 setHealth 的 onSetHealth 闸。 */
    private static boolean injectMaidHealth(EntityMaid maid, float health) {
        Object accessor = AngelGuard.healthAccessor();
        if (!(accessor instanceof net.minecraft.network.syncher.EntityDataAccessor<?> key)) {
            return false;
        }
        net.minecraft.network.syncher.SynchedEntityData data = maid.m_20088_();
        Runnable write = () -> writeHealthData(data, key, health);
        try {
            if (MAIDSPELL_WRITE != null) {
                // 1.9.4+：写闸新增了 permits/consume 检查，直接 data.set 会被拦；
                // 官方公开入口 write 会带着授权标记落地。保留它对灵魂书保护的判断。
                MAIDSPELL_WRITE.invoke(null, maid, key, Float.valueOf(health), Boolean.TRUE);
            } else if (MAIDSPELL_BYPASS != null) {
                // 1.8.x~1.9.3：旧版官方旁路。
                MAIDSPELL_BYPASS.invoke(null, write);
            } else {
                write.run();
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.injectMaidHealth", t);
            return false;
        }
        return maid.m_21223_() <= health + 0.01F;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void writeHealthData(net.minecraft.network.syncher.SynchedEntityData data,
                                        net.minecraft.network.syncher.EntityDataAccessor<?> key,
                                        float health) {
        data.m_276349_((net.minecraft.network.syncher.EntityDataAccessor) key,
                Float.valueOf(health), true);
    }

    private static boolean setMaidspellFriendly(boolean value) {
        if (!maidspellFriendlyScanned) {
            maidspellFriendlyScanned = true;
            // 三个探针各自解析：1.9.4 删掉了 runBypassing，若继续放在同一个 try 里，
            // 它一失败会把仍然可用的 FriendlyDamageHealthGuard / Config 一起清空。
            try {
                Class<?> cfg = Class.forName("com.github.yimeng261.maidspell.Config");
                MAIDSPELL_FRIENDLY_FIELD = cfg.getField("powerfulFriendlyFireProtection");
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelRules.maidspell.config", t);
                MAIDSPELL_FRIENDLY_FIELD = null;
            }
            try {
                MAIDSPELL_ATTEMPT = Class.forName(
                        "com.github.yimeng261.maidspell.utils.FriendlyDamageHealthGuard")
                        .getMethod("onDamageAttempt", LivingEntity.class,
                                net.minecraft.world.damagesource.DamageSource.class);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelRules.maidspell.friendly", t);
                MAIDSPELL_ATTEMPT = null;
            }
            try {
                // R1654b：直接写血还要过它自己的 SynchedEntityData 写血闸。
                // 1.9.3 及以前是 runBypassing(Runnable)；1.9.4 起改为 write(maid, accessor, health, force)。
                Class<?> guard = Class.forName(
                        "com.github.yimeng261.maidspell.utils.MaidHealthWriteGuard");
                try {
                    MAIDSPELL_BYPASS = guard.getMethod("runBypassing", Runnable.class);
                } catch (NoSuchMethodException ignored) {
                    MAIDSPELL_BYPASS = null;
                }
                try {
                    MAIDSPELL_WRITE = guard.getMethod("write",
                            EntityMaid.class,
                            net.minecraft.network.syncher.EntityDataAccessor.class,
                            float.class, boolean.class);
                } catch (NoSuchMethodException ignored) {
                    MAIDSPELL_WRITE = null;
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelRules.maidspell.write", t);
                MAIDSPELL_BYPASS = null;
                MAIDSPELL_WRITE = null;
            }
        }
        if (MAIDSPELL_FRIENDLY_FIELD == null) {
            return false;
        }
        try {
            boolean was = MAIDSPELL_FRIENDLY_FIELD.getBoolean(null);
            MAIDSPELL_FRIENDLY_FIELD.setBoolean(null, value);
            return was;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.maidspell.friendly.set", t);
            return false;
        }
    }

    /** R1653：TLM 的 MaidAttackEvent 被取消时，EntityMaid.hurt 会直接 return true
     *  （不扣血）。外模的「女仆打姐妹」闸正是在这一层拦的，Forge 事件层根本看不到；
     *  她正在打的目标 / 自由女仆 / 切磋名单里的女仆，把取消复位。 */
    private static final java.util.Map<java.util.UUID, Long> MAID_ATTACK_FIX_AT =
            new java.util.HashMap<>();

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST,
            receiveCanceled = true)
    public static void onMaidAttackEvent(
            com.github.tartaricacid.touhoulittlemaid.api.event.MaidAttackEvent event) {
        try {
            if (!event.isCanceled()) {
                return;
            }
            // R1884：玩家打天使被 MaidAttackEvent 取消（女仆框架/枪械外模的「有主女仆免疫枪械」
            // 等）——伤害在进 hurt 之前就没了，创造与生存都一样。这里只对天使复位玩家来源，
            // 普通女仆的友伤保护不动；0 态/非玩家开战等仍由天使自己的 hurt 闸门处理。
            if (event.getMaid() instanceof EntityBulletAngel playerTarget
                    && playerSourced(event.getSource())) {
                event.setCanceled(false);
                long now = playerTarget.m_9236_().m_46467_();
                Long last = MAID_ATTACK_FIX_AT.get(playerTarget.m_20148_());
                if (last == null || now - last > 20L) {
                    MAID_ATTACK_FIX_AT.put(playerTarget.m_20148_(), now);
                    com.maidsmart.tool.PromaidLog.log("玩家打天使",
                            "玩家攻击天使的 MaidAttackEvent 取消已复位");
                }
                return;
            }
            EntityMaid victim = event.getMaid();
            EntityBulletAngel angel = attributedAngel(event.getSource());
            if (angel == null || victim == null) {
                return;
            }
            if (angel.m_5448_() != victim && !AngelTargeting.isRebelMaid(victim)
                    && !angel.guardsInDuel(victim)) {
                return;
            }
            event.setCanceled(false);
            java.util.UUID id = victim.m_20148_();
            long now = victim.m_9236_().m_46467_();
            Long last = MAID_ATTACK_FIX_AT.get(id);
            if (last == null || now - last > 20L) {
                MAID_ATTACK_FIX_AT.put(id, now);
                com.maidsmart.tool.PromaidLog.log("天使打女仆",
                        "MaidAttackEvent 取消已复位 target="
                                + com.maidsmart.tool.PromaidLog.nameOf(victim));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.maidAttackEvent", t);
        }
    }

    /** R1884：伤害来源是否是玩家本人，或玩家发射的弹体。 */
    private static boolean playerSourced(net.minecraft.world.damagesource.DamageSource source) {
        if (source == null) {
            return false;
        }
        if (source.m_7639_() instanceof Player) {
            return true;
        }
        return source.m_7640_() instanceof net.minecraft.world.entity.projectile.Projectile projectile
                && projectile.m_19749_() instanceof Player;
    }

    /** R1389：补回被 女仆框架 枪械免疫归零的那一记（同一次事件分发内配对，用完即删） */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST,
            receiveCanceled = true)
    public static void onLivingHurt(LivingHurtEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim instanceof EntityBulletAngel codeAngel) {
            Entity src = event.getSource() == null ? null
                    : (event.getSource().m_7639_() != null
                    ? event.getSource().m_7639_() : event.getSource().m_7640_());
            if (src instanceof LivingEntity attacker
                    && !(attacker instanceof net.minecraft.world.entity.player.Player)
                    && !EntityBulletAngel.isPlayerSide(attacker)) {
                AngelGuard.noteAggressor(codeAngel, attacker);
                // R2108：外模会绕过 hurt 直接投递 LivingHurtEvent 并写血；只有非有限/负伤害
                // 才登记为代码级攻击，普通有限 Boss 伤害照常只记攻击者。
                float incoming = event.getAmount();
                if (incoming >= AngelGuard.EXTREME_LETHAL_DAMAGE) {
                    AngelGuard.noteExtremeAggressor(codeAngel, attacker);
                }
                if (!Float.isFinite(incoming) || incoming < 0.0F) {
                    AngelGuard.noteExternalCodeTamper(codeAngel, "hurt=" + incoming, attacker);
                }
            }
        }
        // R2084：5 秒硬防护 / 复活 / 开场期间直接吞掉伤害事件，第三方也无法补回
        if (victim instanceof EntityBulletAngel guardedAngel
                && (guardedAngel.isCapGuarded() || guardedAngel.isReviving()
                        || guardedAngel.isIntro())) {
            event.setAmount(0.0F);
            event.setCanceled(true);
            return;
        }
        // R1821：切磋里无敌单位打她——Hurt 入口就归零，不进入后续补伤/留血
        if (victim instanceof EntityBulletAngel duelVictim
                && invincibleDuelSource(duelVictim, event.getSource())) {
            BULLET_DAMAGE.remove(duelVictim.m_20148_());
            event.setAmount(0.0F);
            event.setCanceled(true);
            return;
        }
        // R1693：非切磋场次同样兜一层——她造成的伤害绝不留到玩家阵营身上。
        EntityBulletAngel nonDuelHurt = attributedAngel(event.getSource());
        if (nonDuelHurt != null && !nonDuelHurt.isPlayerDuel()
                && EntityBulletAngel.isPlayerSide(victim)) {
            event.setAmount(0.0F);
            return;
        }
        if (event.getEntity() instanceof Player player) {
            // R1828：安全区必须在 Hurt 入口就吃掉整条伤害——LivingDamageEvent 已经是扣完黄心之后，
            // 只在那里归零会出现「红心不掉、黄心照掉」。这里先取消，原版根本不会进入吸收结算。
            if (zoneAbsorbsAngelHit(player, event.getSource())) {
                event.setAmount(0.0F);
                event.setCanceled(true);
                DUEL_NULLIFIED.put(player.m_20148_(), player.m_9236_().m_46467_());
                return;
            }
            // R1879：盾牌/安全区优先；白心放到本方法末尾，等第三方取消复位之后再吃这一击
            EntityBulletAngel hitBy = attributedAngel(event.getSource());
            Float capped = DUEL_CAPPED.remove(player.m_20148_());
            if (hitBy != null) {
                // R1519：无尽套四件齐——不补回、不补写红心
                if (playerDamageImmune(player)) {
                    DUEL_CAPPED.remove(player.m_20148_());
                    DUEL_RED_HEART.remove(player.m_20148_());
                    DUEL_RED_READY.remove(player.m_20148_());
                    return;
                }
                float before = event.getAmount();
                boolean canceledBefore = event.isCanceled();
                boolean fixed = false;
                // R1478：第三方（护符/护甲/决斗补丁）会把整条 Hurt 取消或归零；切磋目标补回。
                if (hitBy.isPlayerDuel()
                        && !shieldBlocksAngelMelee(player, event.getSource())
                        && !zoneAbsorbsAngelHit(player, event.getSource())) {
                    if (event.isCanceled()) {
                        event.setCanceled(false);
                        fixed = true;
                    }
                    if (event.getAmount() <= 0.0F && capped != null && capped > 0.0F) {
                        // R1658：入口限伤已含段位减伤，这里原样补回，避免再次缩放
                        event.setAmount(capped);
                        fixed = true;
                    }
                }
                float lastHurt = 0.0F;
                try {
                    lastHurt = ((com.maidsmart.mixin.LivingEntitySpinAccessor) (Object) player)
                            .promaid$getLastHurt();
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
                }
                com.maidsmart.tool.PromaidLog.log("天使打玩家", "stage=HURT amount=" + before
                        + " after=" + event.getAmount() + " hp=" + player.m_21223_()
                        + " absorb=" + player.m_6103_() + " invuln=" + player.f_19802_
                        + " lastHurt=" + lastHurt + " duel=" + hitBy.isPlayerDuel()
                        + " canceled=" + canceledBefore + " fixed=" + fixed);
            }
        }
        if (event.getEntity() instanceof EntityBulletAngel angel) {
            // R1803：距离衰减只在这里落一次（远距拒绝由 LivingAttackEvent 与本方法兜底）；
            // 20~30 格按灾变曲线缩放，避免与其它监听器重复相乘。
            float scale = angelDistanceScale(angel, event.getSource());
            if (scale <= 0.0F) {
                event.setCanceled(true);
                event.setAmount(0.0F);
                return;
            }
            Float amount = BULLET_DAMAGE.remove(angel.m_20148_());
            if (amount != null && amount > 0.0F && event.getAmount() <= 0.0F) {
                event.setAmount(amount);
            }
            if (scale < 1.0F && event.getAmount() > 0.0F) {
                event.setAmount(event.getAmount() * scale);
            }
            return;
        }
        // R1544：叛军/暴动女仆——枪械免疫取消后若仍有监听器归零，补回原值
        Float rebelAmount = BULLET_DAMAGE.remove(event.getEntity().m_20148_());
        if (rebelAmount != null && rebelAmount > 0.0F) {
            if (event.getAmount() <= 0.0F) {
                event.setAmount(rebelAmount);
            }
            if (event.isCanceled()) {
                event.setCanceled(false);
            }
        }
        // R1626：野生女仆（自由/反叛军/暴动）在 Hurt 层被外模整单取消——补回。
        // winefox delight 的「有主女仆打姐妹」闸把天使（哨兵主人）的矛/枪全吞了：
        // 天使是带主人的女仆，打自由女仆正好命中那条取消。只认天使来源的伤害。
        // R1644：同一条闸也吞「切磋里天使 → 挑战者名下女仆」的伤害——1.21.1 没装
        // winefox 所以正常，1.20.1 的女仆因此成了无敌单位。
        if (event.isCanceled() && event.getEntity() instanceof EntityMaid hitMaid) {
            EntityBulletAngel maidAngel = attributedAngel(event.getSource());
            if (maidAngel != null && (AngelTargeting.isRebelMaid(hitMaid)
                    || maidAngel.guardsInDuel(hitMaid)
                    || maidAngel.m_5448_() == hitMaid)) {
                event.setCanceled(false);
                if (event.getAmount() <= 0.0F) {
                    event.setAmount(1.0F);
                }
            }
        }
        // R1436：反方向——天使的枪打到玩家，若被其它监听器取消，这里把取消状态复位
        if (event.getEntity() instanceof Player player && event.isCanceled()) {
            EntityBulletAngel angel = attributedAngel(event.getSource());
            if (angel != null && angel.isPlayerDuel()
                    && !shieldBlocksAngelMelee(player, event.getSource())) {
                event.setCanceled(false);
            }
        }
        // R1880：白心放在所有第三方取消复位之后，避免事件先被取消时白心完全不扣。
        if (event.getEntity() instanceof Player player
                && player instanceof net.minecraft.server.level.ServerPlayer whitePlayer
                && DuelWhiteHearts.absorbHurt(whitePlayer, event)) {
            DUEL_RED_HEART.remove(player.m_20148_());
            DUEL_RED_READY.remove(player.m_20148_());
            DUEL_PENDING_RAW.remove(player.m_20148_());
        }
    }

    /**
     * R1482：结算链最后一道复位。第三方（护甲/护符/决斗补丁）会在我们之后把
     * LivingDamageEvent 取消或归零，红心伤害就整段消失；这里按已算出的数值补回。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST,
            receiveCanceled = true)
    public static void onLivingDamageFinal(LivingDamageEvent event) {
        try {
            // R2084：硬防护 / 复活 / 开场期不接受任何取消复位或数值补回
            if (event.getEntity() instanceof EntityBulletAngel guardedAngel
                    && (guardedAngel.isCapGuarded() || guardedAngel.isReviving()
                            || guardedAngel.isIntro())) {
                event.setCanceled(true);
                event.setAmount(0.0F);
                return;
            }
            if (!(event.getEntity() instanceof Player player)) {
                return;
            }
            EntityBulletAngel angel = attributedAngel(event.getSource());
            if (angel == null || !angel.isPlayerDuel()) {
                return;
            }
            // R1833：HIGHEST 在 1 血时会把 event 数值压成 0；3 段链路再经 duelFinalAmount
            // 可能连原始值都拿不到。这里读同一事件里存下的原始命中值，专门判断「1 血上又挨了一下」。
            Float rawHit = DUEL_PENDING_RAW.remove(player.m_20148_());
            // R1519：无尽套四件齐——不把被取消的 Damage 复位
            if (playerDamageImmune(player)) {
                DUEL_RED_HEART.remove(player.m_20148_());
                DUEL_RED_READY.remove(player.m_20148_());
                return;
            }
            if (shieldBlocksAngelMelee(player, event.getSource())
                    || zoneAbsorbsAngelHit(player, event.getSource())) {
                DUEL_RED_HEART.remove(player.m_20148_());
                DUEL_RED_READY.remove(player.m_20148_());
                return;
            }
            Float intended = DUEL_RED_HEART.get(player.m_20148_());
            float incoming = event.getAmount();
            if ((event.isCanceled() || event.getAmount() <= 0.0F)
                    && intended != null && intended > 0.0F) {
                event.setCanceled(false);
                event.setAmount(intended);
                incoming = intended;
                DUEL_RED_READY.add(player.m_20148_());
            }
            // R1831：第三方 LOWEST 监听器会把我们已压到「当前血量 - 1」的数值再抬回去
            // （实机：19 → 33，满血 20 被一锤打到 0）。最后一道统一再压一次：切磋里
            // 天使的任何一击都不许把挑战者打到 1 血以下。Damage 层数值已扣过吸收，这里只算红心。
            float floorMax = Math.max(0.0F, player.m_21223_() - SURVIVAL_FLOOR);
            if (event.getAmount() > floorMax) {
                event.setAmount(floorMax);
            }
            // R1832：已经站在 1 血上又被她命中——HIGHEST 那一道在 1 血时会把数值压成 0，
            // 第三方再改写/取消时判负容易漏掉，实机表现为「永远停在 1 血、不判负」。
            // R1833：3 段地面链路（长矛/重锤平A）在这里 event 数值常为 0，改用 HIGHEST 存下的
            // 原始命中值判断；4 段空袭链路本来就能触发，两条路径统一口径。
            // 同拍多次命中由 finishIfFloored 的 FLOOR_AT 去重。
            boolean effectiveHit = incoming > 0.0F || (rawHit != null && rawHit > 0.0F);
            if (effectiveHit && player.m_21223_() <= SURVIVAL_FLOOR + 0.05F) {
                finishIfFloored(angel, player, player.m_21223_());
            }
            if (event.getAmount() > 0.0F) {
                DUEL_RED_HEART.put(player.m_20148_(), event.getAmount());
                DUEL_RED_READY.add(player.m_20148_());
            } else {
                DUEL_RED_HEART.remove(player.m_20148_());
                DUEL_RED_READY.remove(player.m_20148_());
            }
            com.maidsmart.tool.PromaidLog.log("天使打玩家", "stage=DAMAGE_FINAL amount="
                    + event.getAmount() + " hp=" + player.m_21223_()
                    + " absorb=" + player.m_6103_() + " canceled=" + event.isCanceled()
                    + " intended=" + intended + " raw=" + rawHit);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /**
     * R1484：切磋伤害专用落地结算。hurt 返回后核对「应扣红心」与「实际掉血」，缺多少直接补写多少。
     * Damage 事件没走到时按出手前预算补算，并照原版顺序先扣吸收。只服务枪弹天使打玩家的切磋，
     * 普通女仆的攻击不会经过这里；留 1 血与判胜仍按原口径。
     */
    public static boolean settleDuelDamage(EntityBulletAngel angel, Player player,
                                            net.minecraft.world.damagesource.DamageSource source,
                                            float absBefore, float hpBefore, boolean hit) {
        try {
            if (angel == null || player == null || !angel.isPlayerDuel()
                    || player.m_9236_().f_46443_ || player.m_21224_()) {
                return false;
            }
            // R1519：无尽套四件齐——落地也不补写，直接把预算丢掉
            if (playerDamageImmune(player)) {
                DUEL_RED_HEART.remove(player.m_20148_());
                DUEL_RED_READY.remove(player.m_20148_());
                return false;
            }
            Float pending = DUEL_RED_HEART.remove(player.m_20148_());
            boolean fromDamage = DUEL_RED_READY.remove(player.m_20148_());
            Long shieldedAt = DUEL_NULLIFIED.remove(player.m_20148_());
            if (shieldedAt != null
                    && player.m_9236_().m_46467_() - shieldedAt <= 5L) {
                return false; // R1669：这一拍是正面举盾挡下的，原版没掉血就不补写
            }
            if (pending == null || pending <= 0.0F) {
                return false;
            }
            if (!hit && (player.m_5833_() || player.m_7500_() || player.m_6117_())) {
                return false; // 旁观/创造/举盾格挡：原版本来就不吃这一下
            }
            float absAfter = player.m_6103_();
            float hpAfter = player.m_21223_();
            float yellow = Math.max(0.0F, absBefore - absAfter);
            float intendedRed;
            if (fromDamage) {
                // Damage 层数值已经是扣过吸收的红心部分；再补扣吸收会扣两遍
                intendedRed = pending;
            } else {
                // 连 Damage 事件都没走到：原版没扣吸收，这里按原版顺序补扣
                yellow = Math.min(absAfter, pending);
                if (yellow > 0.001F) {
                    player.m_7911_(Math.max(0.0F, absAfter - yellow));
                }
                intendedRed = Math.max(0.0F, pending - yellow);
            }
            float lost = Math.max(0.0F, hpBefore - hpAfter);
            // R1586：正面举盾挡下的那一记 hurt 也返回 true，但红心/黄心都没动——
            // 不能把它当「被第三方取消」再补写回去，否则举盾照样被判负。
            if (lost <= 0.01F && yellow <= 0.01F && player.m_6117_()
                    && player.m_21211_().m_41720_()
                    instanceof net.minecraft.world.item.ShieldItem) {
                return false;
            }
            float shortfall = intendedRed - lost;
            if (shortfall <= 0.01F) {
                return false;
            }
            // R1725：不再直接写血——setHealth 会绕过护甲 / 附魔 / 保护饰品 / 其它模组的减伤，
            // 观感就是「凭空掉血、超模」。补的这一记改走普通伤害：整条保护链照常；
            // 若它又被第三方整条吞掉，就不补了（宁可少打一点，也不再手写红心）。
            int savedInvuln = player.f_19802_;
            player.f_19802_ = 0; // 同一拍刚挨过一下：不清帧这次 hurt 会被原版直接吞掉
            try {
                player.m_6469_(source == null ? angel.m_269291_().m_269333_(angel) : source,
                        shortfall);
            } finally {
                player.f_19802_ = Math.max(player.f_19802_, savedInvuln);
            }
            com.maidsmart.tool.PromaidLog.log("天使打玩家", "stage=DUEL_SETTLE ready="
                    + fromDamage + " pending=" + pending + " yellow=" + yellow
                    + " hp=" + hpBefore + "->" + player.m_21223_() + " hit=" + hit
                    + " forced=" + shortfall);
            // R1660：结算把玩家压到 1 血——第一次留手，同一场第二次判负
            if (player.m_21223_() <= SURVIVAL_FLOOR) {
                finishIfFloored(angel, player, hpBefore);
            }
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
            return false;
        }
    }

    /** R1482：重锤出手前清掉上一拍的残留，避免把别的攻击的数值带进来。 */
    public static void clearPendingDuelDamage(Player player) {
        if (player != null) {
            DUEL_RED_HEART.remove(player.m_20148_());
            DUEL_RED_READY.remove(player.m_20148_());
            DUEL_NULLIFIED.remove(player.m_20148_());
        }
    }

    /**
     * R1660：这一记把玩家压到了 1 血——第一次留手，同一场第二次才判负；已在 1 血上再挨也判负。
     *
     * <p>R1868：同一轮连击只算一次。枪械扫射/多段爆炸/法术雨能在 1 秒内把玩家清空到 1、
     * 被套装拉回、再清空一次；窗口以**第一次**落 1 血为锚点、不被后续命中续期。
     * 窗口内从 1 血以上再落 1 血只算同一轮，窗口外仍是第二次判负；
     * 回血不重置计数（否则治疗/套装可以无限刷新留手）。
     */
    private static void finishIfFloored(EntityBulletAngel angel, LivingEntity target, float hpBefore) {
        if (!(target instanceof Player player) || angel == null) {
            return;
        }
        // R1835：必须用游戏时间 m_46467_（只增），不能用 m_46468_（世界时间/昼时）——
        // 切磋期间 dueltime 把昼时钉在每段目标值上，同一段内昼时不变，去重会把整段判负都吃掉。
        long now = angel.m_9236_().m_46467_();
        Long last = FLOOR_AT.get(player.m_20148_());
        // R1733：同一拍只判一次——落地结算的补写把玩家压到 1 血时，那一记自己也会走到这里。
        if (last != null && last == now) {
            return;
        }
        // R1868：同一轮连击里从 1 血以上再被压到 1 血，不重复消耗留手；站在 1 血上挨打
        // 仍按原口径立即判负（already 分支不走这里）。
        boolean already = hpBefore <= SURVIVAL_FLOOR + 0.05F;
        if (!already && last != null && now - last <= FLOOR_BURST_TICKS) {
            com.maidsmart.tool.PromaidLog.log("切磋判负", "hpBefore=" + hpBefore
                    + " 同一轮连击（距上次 " + (now - last) + " 拍）→ 不重复计数");
            return;
        }
        FLOOR_AT.put(player.m_20148_(), now);
        boolean second = !FLOOR_ONCE.add(player.m_20148_());
        boolean judged = already || second;
        com.maidsmart.tool.PromaidLog.log("切磋判负", "hpBefore=" + hpBefore
                + " 已在1血=" + already + " 第二次留手=" + second
                + " → " + (judged ? "判负" : "留手"));
        if (judged) {
            angel.markDuelWon(player);
        }
    }

    /** R1660：新的一场切磋重新给一次「留手」机会。 */
    public static void clearFloorGrace(java.util.UUID player) {
        if (player != null) {
            FLOOR_ONCE.remove(player);
            FLOOR_AT.remove(player);
            DUEL_PENDING_RAW.remove(player);
        }
    }

    /** R1879：切磋每 10 秒补白心；R1938 起 1~4 段 2.5 颗（5 点）、5~9 段 5 颗（10 点）。 */
    public static final int DUEL_ABSORB_INTERVAL = 200;
    /** R1938：1~4 段：2.5 颗白心（5 点）。 */
    public static final float DUEL_ABSORB_POINTS = 5.0F;
    /** R1938：5~9 段：5 颗白心（10 点）。 */
    public static final float DUEL_ABSORB_POINTS_LATE = 10.0F;
    /** R1883：从第 5 段起白心加量（第 4 段仍 5 点 / 2.5 颗）。 */
    public static final int DUEL_ABSORB_LATE_PHASE = 5;

    /** R1938：这个阶段每轮补到多少点白心：1~4 段 5 点，5~9 段 10 点。 */
    public static float duelAbsorbTarget(int phase) {
        return phase >= AngelTuning.duelAbsorbLatePhase()
                ? AngelTuning.duelAbsorbPointsLate() : AngelTuning.duelAbsorbPoints();
    }

    /**
     * R1879：补齐切磋白心。白心是独立于原版 absorption 的自定义层（见 {@link DuelWhiteHearts}），
     * 金苹果/夺器的吸收完全不动；上一轮没耗尽就补齐到本轮额定值，耗尽了就重新给满。
     */
    public static void grantDuelAbsorption(Player player, int phase) {
        DuelWhiteHearts.grant(player, duelAbsorbTarget(phase), phase);
    }

    /** R1879：切磋结束拿走全部白心，金苹果/夺器的吸收原样保留。 */
    public static void clearDuelAbsorption(Player player) {
        DuelWhiteHearts.clear(player);
    }

    /** R1666：切磋保护总开关（手册 → ⚙ 模组详细配置 → 交互与杂项）。读不到按默认开。 */
    public static boolean duelProtection() {
        try {
            return com.maidsmart.config.MaidSmartConfig.MISC_ANGEL_DUEL_PROTECTION.get();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.duelProtection", t);
            return true;
        }
    }

    /** R1666：这一场是否吃切磋保护——只在玩家主动挑战的战斗段内，且开关打开。 */
    public static boolean duelProtectionFor(EntityBulletAngel angel) {
        return angel != null && angel.isPlayerDuel() && duelProtection();
    }

    /**
     * R1726：鞘翅惩罚判据——**开始滑翔才算**，站着穿着鞘翅不惩罚。
     * <p>滑翔位由共享标志同步，原版鞘翅 / 鞘翅胸甲 / 任何能滑翔的模组翅膀都成立；
     * 落地收翅的下一拍即失效；旁观与创造不算。
     */
    public static boolean elytraPunished(Player player) {
        return player != null && !player.m_5833_() && !player.m_7500_()
                && player.m_21255_();
    }

    /** R1666：第 4/5 段切磋命中收窄系数（重锤 / 长矛），其它段与场次返回 1。 */
    public static float duelMeleeRangeScale(EntityBulletAngel angel) {
        if (angel == null || !duelProtectionFor(angel)) {
            return 1.0F;
        }
        int phase = angel.getPhase().index();
        return phase == 4 || phase == 5 ? 0.7F : 1.0F;
    }

    /** R1666：玩家此刻跑得比她快 = 这一记躲开（只算切磋第 4/5 段，按水平速度比）。 */
    public static boolean duelSpeedDodged(EntityBulletAngel angel, LivingEntity target) {
        if (angel == null || !(target instanceof Player player)
                || !duelProtectionFor(angel)) {
            return false;
        }
        int phase = angel.getPhase().index();
        if (phase != 4 && phase != 5) {
            return false;
        }
        double pv = horizontalSpeed(player.m_20184_());
        double av = horizontalSpeed(angel.m_20184_());
        return pv > av + 0.03D;
    }

    /** R1666：水平速度（只用 Vec3 的三个坐标，两树同一份实现）。 */
    private static double horizontalSpeed(net.minecraft.world.phys.Vec3 v) {
        return v == null ? 0.0D : Math.sqrt(v.f_82479_ * v.f_82479_ + v.f_82481_ * v.f_82481_);
    }

    /**
     * R1483：hurt 被第三方整条拦下（连 LivingDamageEvent 都不发）时，按同一口径预算红心伤害；
     * R1484：预算先走入口限伤、再按玩家护甲折算，落地结算仍能补写，不再出现「打中了但红心不动」。
     */
    public static void planDuelDamage(EntityBulletAngel angel, Player player,
                                      DamageSource source, float raw) {
        try {
            if (angel == null || player == null || source == null || raw <= 0.0F
                    || player.m_9236_().f_46443_ || !angel.isPlayerDuel()) {
                return;
            }
            // R1519：无尽套四件齐——不预算，也不给落地结算留数
            if (playerDamageImmune(player)) {
                DUEL_RED_HEART.remove(player.m_20148_());
                DUEL_RED_READY.remove(player.m_20148_());
                return;
            }
            float entry = duelEntryAmount(angel, player, source, raw);
            float armor = (float) player.m_21133_(
                    net.minecraft.world.entity.ai.attributes.Attributes.f_22276_);
            float tough = (float) player.m_21133_(
                    net.minecraft.world.entity.ai.attributes.Attributes.f_22278_);
            float afterArmor = isMagicSource(source) ? entry
                    : net.minecraft.world.damagesource.CombatRules.m_19272_(
                    entry, armor, tough);
            DUEL_RED_HEART.put(player.m_20148_(),
                    duelFinalAmount(angel, player, source, afterArmor));
            DUEL_RED_READY.remove(player.m_20148_());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /** R1436：受伤链最上游的同款复位（部分模组只取消 LivingAttackEvent，不走到 Hurt）。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST,
            receiveCanceled = true)
    public static void onAngelShotAtPlayer(
            net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        try {
            // R1496：切磋里挑战者名下的女仆——攻击层被第三方取消时也补回
            // R1626：野生女仆同口径（只认天使来源）
            if (event.isCanceled() && event.getEntity() instanceof EntityMaid maid) {
                EntityBulletAngel maidAngel = attributedAngel(event.getSource());
                if (maidAngel != null && (maidAngel.isBattleTarget(maid)
                        || AngelTargeting.isRebelMaid(maid)
                        || maidAngel.m_5448_() == maid)) {
                    event.setCanceled(false);
                }
                return;
            }
            if (!(event.getEntity() instanceof Player player) || !event.isCanceled()) {
                return;
            }
            // R1519：无尽套四件齐——它的取消就是免疫，不接手
            if (playerDamageImmune(player)) {
                return;
            }
            EntityBulletAngel angel = attributedAngel(event.getSource());
            if (angel != null && angel.isPlayerDuel()
                    && !shieldBlocksAngelMelee(player, event.getSource())) {
                event.setCanceled(false);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /** R1389：MaidHurtEvent 里的原始伤害（实体 UUID → 数值），只在同一次伤害分发里用 */
    private static final java.util.Map<java.util.UUID, Float> BULLET_DAMAGE =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1478：hurt 入口限伤后的数值；Hurt 事件被第三方取消/归零时用它补回。 */
    private static final java.util.Map<java.util.UUID, Float> DUEL_CAPPED =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1833：Damage 层见到的原始命中值（压到 1 血之前），供 LOWEST 判断「1 血上又挨了一下」。 */
    private static final java.util.Map<java.util.UUID, Float> DUEL_PENDING_RAW =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1482：本轮重锤结算里应扣的红心伤害（扣完吸收后），落地时核对。 */
    private static final java.util.Map<java.util.UUID, Float> DUEL_RED_HEART =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1484：这个红心值是不是 Damage 层记下的（true = 吸收已由原版扣过）。 */
    private static final java.util.Set<java.util.UUID> DUEL_RED_READY =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** R1669/R1670：这一拍被她挡下 / 被安全区域吃掉——落地结算不许再按缺口补写回去。 */
    private static final java.util.Map<java.util.UUID, Long> DUEL_NULLIFIED =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1670：行为类补格挡表现（forceShieldBlock）的节流。 */
    /** R1878：同一拍只记一次格挡计数（LivingAttack 与 LivingDamage 双入口去重）。 */
    private static final java.util.Map<java.util.UUID, Long> SHIELD_COUNT_AT =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> SHIELD_FX_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * R1519：玩家侧的「完全免伤」——无尽套四件齐（Re-Avaritia 的 infinity_* 甲）。
     * <p>那套甲在 {@code LivingHurtEvent} 里整条取消伤害；切磋的补写/复位不能再把它接回来，
     * 否则穿着无尽套也会被天使打掉血。只认四件齐（与它自己的 isInfinite 同口径）。
     */
    private static boolean playerDamageImmune(Player player) {
        if (player == null) {
            return false;
        }
        // R1578：只认创造 / 旁观——`isInvulnerable()` 会被任何模组（如永爱之刃的护身）
        // 设成 true，拿它当免伤会让切磋里所有补伤逻辑整段跳过，冷兵器阶段完全打不动玩家。
        if (player.m_7500_() || player.m_5833_()) {
            return true;
        }
        int pieces = 0;
        for (net.minecraft.world.entity.EquipmentSlot slot : new net.minecraft.world.entity.EquipmentSlot[]{
                net.minecraft.world.entity.EquipmentSlot.HEAD,
                net.minecraft.world.entity.EquipmentSlot.CHEST,
                net.minecraft.world.entity.EquipmentSlot.LEGS,
                net.minecraft.world.entity.EquipmentSlot.FEET}) {
            ItemStack stack = player.m_6844_(slot);
            if (stack.m_41619_()) {
                return false;
            }
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
            if (id == null || !"avaritia".equals(id.m_135827_())
                    || !id.m_135815_().startsWith("infinity_")) {
                return false;
            }
            pieces++;
        }
        return pieces == 4;
    }

    /** R1722：挑战者附近正在切磋的她（爆炸归因丢失时的兜底）。 */
    private static EntityBulletAngel nearestDuelAngel(LivingEntity target) {
        try {
            if (!(target instanceof Player player)
                    || !(player.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
                return null;
            }
            EntityBulletAngel best = null;
            double bestDist = Double.MAX_VALUE;
            for (EntityBulletAngel a : server.m_45976_(EntityBulletAngel.class,
                    player.m_20191_().m_82400_(64.0D))) {
                if (a == null || !a.m_6084_() || !a.isPlayerDuel() || !a.isChallenger(player)) {
                    continue;
                }
                double d = a.m_20270_(player);
                if (d < bestDist) {
                    bestDist = d;
                    best = a;
                }
            }
            return best;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules.nearestDuelAngel", ignored);
            return null;
        }
    }

    /**
     * R1377：这一记伤害**算不算她打的**。三级归因（越靠前越可靠）：
     * ① 造成者就是她（近战 / 横扫 / 法术 / 本模组炸弹 —— 炸弹的伤害源本来就归因给她）；
     * ② 直接实体是她放的 TNT / TNT 矿车（{@link com.maidsmart.combat.MaidTntBlastGuard#maidOfTnt}
     * 走"引信 TNT 记的点火者 + 我们亲手登记过的那一枚"）。
     * <p>补 ② 是因为第三方模组炸出来的那一枚未必把点火者写进伤害源：那时造成者是空的或就是
     * 那枚 TNT，只认 ① 会把"她炸死的友方"当成意外死亡——既不锁 1 血、也不会被定住。
     */
    private static EntityBulletAngel attributedAngel(DamageSource source) {
        if (source == null) {
            return null;
        }
        if (source.m_7639_() instanceof EntityBulletAngel angel) {
            return angel;
        }
        if (source.m_7640_() instanceof EntityBulletAngel angel) {
            return angel;
        }
        Entity direct = source.m_7640_();
        Entity owner = com.maidsmart.combat.MaidTntBlastGuard
                .maidOfTnt(direct != null ? direct : source.m_7639_());
        if (owner instanceof EntityBulletAngel angel) {
            return angel;
        }
        // R1645f/R2076：浮游炮的枪架/弓架打出的伤害归因回天使
        Entity shooter = source.m_7639_() != null ? source.m_7639_() : direct;
        EntityBulletAngel funnelAngel = funnelOwner(shooter);
        if (funnelAngel != null) {
            return funnelAngel;
        }
        return null;
    }

    /** R2076：浮游炮枪架（ArmorStand）归因到背后的枪弹天使。 */
    public static EntityBulletAngel funnelOwner(Entity shooter) {
        if (shooter == null
                || !shooter.getPersistentData().m_128471_("PromaidAngelFunnelShooter")
                || !(shooter.m_9236_() instanceof ServerLevel level)) {
            return null;
        }
        java.util.UUID ownerId = shooter.getPersistentData()
                .m_128342_("PromaidAngelFunnelOwner");
        Entity found = ownerId == null ? null : level.m_8791_(ownerId);
        return found instanceof EntityBulletAngel angel ? angel : null;
    }

    /**
     * R1615：星之魔女白名单——没有「天使魔女决斗补丁」时，她的一切攻击都不伤魔女。
     * 索敌一侧 R1528 已经排除（hostile / isTornadoTarget 都不认她），这里补伤害面：
     * 近战横扫、枪械流弹、圣火齐射的 TNT（走 MaidTntBlastGuard 归因）全部在这里拦下。
     * 装了 angel_witch_duel 补丁就整段让位——决斗照补丁那一套打。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onWitchWhitelist(LivingHurtEvent event) {
        if (AngelTargeting.isStarWitch(event.getEntity())
                && !AngelTargeting.duelPatchLoaded()
                && attributedAngel(event.getSource()) != null
                && !isGunOrOverdriveSource(event.getSource())) {
            event.setCanceled(true);
        }
    }

    /**
     * R1786：白名单上移到受击最上游——{@link LivingHurtEvent} 只拦伤害，挡不住法术弹体的
     * 命中回调、击退与附加效果。这里整段取消，魔女连「被命中」都不算；她的弹体另由
     * {@link #onAngelProjectilePassWitch} 跳过，不会挡在弹道上。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onWitchAttackWhitelist(LivingAttackEvent event) {
        if (isWitchImmune(event.getEntity())
                && attributedAngel(event.getSource()) != null
                && !isGunOrOverdriveSource(event.getSource())) {
            event.setCanceled(true);
        }
    }

    /**
     * R1786：她自己的弹体（法术 / 箭矢 / 三叉戟 / 浮游炮）撞到魔女时直接跳过她，
     * 不结算命中、不爆炸、不消失。ISS 与 {@code AbstractArrow} 都把取消视为
     * 「忽略这个实体、继续飞」，所以这里只取消、不写 {@code ImpactResult}，
     * 避免弹体停在原地或提前落地。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAngelProjectilePassWitch(
            net.minecraftforge.event.entity.ProjectileImpactEvent event) {
        try {
            if (!(event.getRayTraceResult()
                    instanceof net.minecraft.world.phys.EntityHitResult hit)
                    || !isWitchImmune(hit.m_82443_())) {
                return;
            }
            if (angelProjectile(event.getProjectile())
                    && !((net.minecraft.world.entity.Entity) event.getProjectile())
                    .getPersistentData().m_128471_("PromaidAngelFunnelOverdrive")) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /**
     * R1972：天使射出的箭矢命中敌人或方块时，在落点留下白莲。
     * 箭矢归属取 Owner；三叉戟与其余实体的箭不处理；已取消/改写的命中结果不补特效。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onAngelArrowImpact(
            net.minecraftforge.event.entity.ProjectileImpactEvent event) {
        try {
            // R2049：连射箭撞方块直接收掉，不再插在方块里停留。
            if (event.getProjectile()
                    instanceof net.minecraft.world.entity.projectile.AbstractArrow rapid
                    && com.maidsmart.combat.AngelBowItem.isRapidArrow(rapid)
                    && event.getRayTraceResult()
                    instanceof net.minecraft.world.phys.BlockHitResult) {
                event.setImpactResult(net.minecraftforge.event.entity.ProjectileImpactEvent
                        .ImpactResult.STOP_AT_CURRENT_NO_DAMAGE);
                rapid.m_146870_();
                return;
            }
            if (event.isCanceled()
                    || event.getImpactResult()
                    != net.minecraftforge.event.entity.ProjectileImpactEvent.ImpactResult.DEFAULT) {
                return;
            }
            if (!(event.getProjectile()
                    instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow)
                    || arrow instanceof net.minecraft.world.entity.projectile.ThrownTrident) {
                return;
            }
            if (!(arrow.m_9236_() instanceof ServerLevel server)) {
                return;
            }
            if (!(arrow.m_19749_() instanceof EntityBulletAngel angel)) {
                return;
            }
            net.minecraft.world.phys.HitResult hit = event.getRayTraceResult();
            if (hit == null) {
                return;
            }
            net.minecraft.world.phys.Vec3 pos = hit.m_82450_();
            if (pos == null) {
                return;
            }
            double radius = AngelLoadout.usesMachineGunBow(angel, angel.getPhase().index())
                    ? 0.62D : 0.78D;
            int seed = arrow.m_19879_() * 31 + (int) (server.m_46467_() & 0xFFFFL);
            AngelStateNetworking.sendFxImpact(server, AngelStateNetworking.newFxId(),
                    pos.f_82479_, pos.f_82480_, pos.f_82481_, radius,
                    AngelStateNetworking.FX_STYLE_ANGEL_ARROW_LOTUS, seed);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules.angelArrowImpact", ignored);
        }
    }

    /** R1786：弹体是否归天使（本人 / 浮游炮枪架）。 */
    private static boolean angelProjectile(
            net.minecraft.world.entity.projectile.Projectile projectile) {
        if (projectile == null) {
            return false;
        }
        Entity owner = projectile.m_19749_();
        if (owner instanceof EntityBulletAngel) {
            return true;
        }
        return owner != null
                && owner.getPersistentData().m_128471_("PromaidAngelFunnelShooter");
    }

    /** R1618：星之魔女在没装决斗补丁时完全免疫天使的一切伤害（爆炸 / 直伤 / 过载）。 */
    public static boolean isWitchImmune(net.minecraft.world.entity.Entity entity) {
        return entity != null && AngelTargeting.isStarWitch(entity)
                && !AngelTargeting.duelPatchLoaded();
    }

    /** R2106：手动举盾或携带守望之盾（正面）任一成立即视为挡住天使攻击。 */
    private static boolean shieldBlocksAngelMelee(Player player, DamageSource source) {
        return manualShieldBlocksAngelMelee(player, source)
                || carriedShieldBlocksAngelMelee(player, source);
    }

    /** R2106：携带守望之盾·萨赫利尔的正面格挡判定（不改变手动举盾的原有口径）。 */
    private static boolean carriedShieldBlocksAngelMelee(Player player, DamageSource source) {
        if (player == null || source == null || player.m_9236_().f_46443_) {
            return false;
        }
        ItemStack carried = com.maidsmart.combat.AngelShieldItem.findCarriedAegis(player);
        if (carried.m_41619_()) {
            return false;
        }
        EntityBulletAngel angel = shieldAngel(player, source);
        if (angel == null) {
            return false;
        }
        net.minecraft.world.phys.Vec3 from = damageSourcePosition(source);
        if (from == null || !shieldFaces(player, from.f_82479_, from.f_82480_, from.f_82481_)) {
            return false;
        }
        if (duelProtectionFor(angel)) {
            return true;
        }
        String path = damagePath(source);
        return !(isMagicSource(source) || isExplosionDamage(path)
                || path.contains("bullet") || path.contains("gun") || isProjectile(source));
    }

    /** R1470：玩家举盾正面挡住天使的长矛/三叉戟；R1656：重锤也能挡；R1658：必须面朝来袭方向。 */
    private static boolean manualShieldBlocksAngelMelee(Player player, DamageSource source) {
        if (player == null || source == null || !player.m_6117_()) {
            return false;
        }
        ItemStack use = player.m_21211_();
        if (use.m_41619_() || !(isShield(use))
                || shieldBroken(player, use)) {
            return false;
        }
        // R1669/R1671：先归因到她；切磋里**举盾即挡**，不再看朝向——
        // 她空袭速度太快，命中结算时往往已经擦身而过，按位置判正面会随机漏挡
        EntityBulletAngel angel = shieldAngel(player, source);
        if (angel != null && duelProtectionFor(angel)) {
            Entity src = shieldDirect(source);
            return src == null || src == angel
                    || shieldFaces(player, src.m_20185_(),
                    src.m_20186_() + src.m_20206_() * 0.5D, src.m_20189_());
        }
        Entity src = shieldDirect(source);
        if (src != null && !shieldFaces(player, src.m_20185_(),
                src.m_20186_() + src.m_20206_() * 0.5D, src.m_20189_())) {
            return false;
        }
        if (angel == null) {
            return false;
        }
        // R1666：切磋保护——面朝她就挡得下她的全部攻击（法术 / 爆炸 / 枪弹也算），不再按类型排除
        if (duelProtectionFor(angel)) {
            return true;
        }
        // R1665：法术、爆炸、枪弹、飞行中的投射物不归盾挡；其余**她名下的近战**
        // （近身直伤、长矛/三叉戟命中、自定义 spear 类伤害）一律可挡。
        String path = damagePath(source);
        if (isMagicSource(source) || isExplosionDamage(path)
                || path.contains("bullet") || path.contains("gun") || isProjectile(source)) {
            return false;
        }
        return true;
    }

    /** 这一击的直接实体（没有就用造成者）。 */
    private static Entity shieldDirect(DamageSource source) {
        return source.m_7640_() != null ? source.m_7640_() : source.m_7639_();
    }

    /**
     * R1669：这一击归因到她。切磋里长矛/外模直伤常常只把弹体写进直接实体、拿不到造成者，
     * 用「正在和这个玩家切磋的天使」兜底——但只对弹体/长矛类放行，
     * 免得把她以外来源的伤害也一并算成盾能挡的。
     */
    private static EntityBulletAngel shieldAngel(Player player, DamageSource source) {
        EntityBulletAngel angel = attributedAngel(source);
        if (angel != null || player == null) {
            return angel;
        }
        Entity direct = shieldDirect(source);
        boolean spearish = damagePath(source).contains("spear");
        if (direct == null || (!spearish && direct instanceof LivingEntity)) {
            return null;
        }
        return challengeGuard(player);
    }

    /** 附近正在和玩家切磋、且这一位属于挑战者阵营的天使（没有就 null） */
    private static EntityBulletAngel challengeGuard(LivingEntity target) {
        if (!(target.m_9236_() instanceof net.minecraft.server.level.ServerLevel level)) {
            return null;
        }
        for (EntityBulletAngel angel : level.m_45976_(EntityBulletAngel.class,
                target.m_20191_().m_82400_(128.0D))) {
            if (angel.guardsInDuel(target)) {
                return angel;
            }
        }
        return null;
    }

    /**
     * 受「留一血」保护的：玩家，以及任何有主（其它玩家名下）的友方单位。
     * <p>枪弹天使自己**不在**保护名单里：她的主人是哨兵 UUID，别的天使会把她当成「有主友方」，
     * 在她复活后 1 血时把她冻住（无敌 + 关 AI，永远醒不过来）。两个刷怪蛋同时在场时就是死锁。
     */
    public static boolean isProtected(LivingEntity entity) {
        // R1393：与索敌共用同一条「玩家阵营」判据（含主人链：附庸的附庸也算玩家名下）；
        // 枪弹天使自己在里面被特判为 false。
        // R1543：叛军 / 暴动女仆例外——她们有主也是敌人，不能吃「留一血」冻结。
        // R1697：永不索敌白名单连「留一血 → 定住」都不吃。
        return !AngelTargeting.isRebelMaid(entity) && !AngelHatmod.isSparedSource(entity)
                && EntityBulletAngel.isPlayerSide(entity);
    }

    /** 被锁住的单位：主人右击也无法收回/交互（权威血量 Boss同款） */
    private static final java.util.Set<java.util.UUID> RETIRED_IDS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * R1376：被锁单位的原始状态。留档放在这里、而不是只放在天使实体上——解锁的前提是
     * 「天使还活着且处在战斗段」，而天使被打死 / 被卸载时她自己那份记录也一起没了。
     * 只记在实体上就会出现「她死了，被锁的单位永远醒不过来」。
     */
    public static final class RetiredSnapshot {
        final java.util.UUID owner;
        final boolean invulnerable;
        final boolean noGravity;
        final boolean glowing;
        final boolean noAi;
        final boolean sitting;
        final boolean entityInvulnerable;
        final IMaidTask task;

        private RetiredSnapshot(LivingEntity ally, java.util.UUID owner) {
            this.owner = owner;
            this.invulnerable = ally.m_20147_();
            this.noGravity = ally.m_20068_();
            this.glowing = hasGlow(ally);
            this.noAi = ally instanceof Mob mob && mob.m_21525_();
            this.sitting = ally instanceof TamableAnimal tamable && tamable.m_21825_();
            this.entityInvulnerable = ally instanceof EntityMaid maid && maid.getIsInvulnerable();
            this.task = ally instanceof EntityMaid maid ? maid.getTask() : null;
        }

        /** R1503：读回随实体存档落盘的冻结快照（重启后内存表已空）。 */
        private RetiredSnapshot(CompoundTag tag) {
            this.owner = tag.m_128342_(TAG_OWNER);
            this.invulnerable = tag.m_128403_(TAG_INVULNERABLE);
            this.noGravity = tag.m_128403_(TAG_NO_GRAVITY);
            this.glowing = tag.m_128403_(TAG_GLOWING);
            this.noAi = tag.m_128403_(TAG_NO_AI);
            this.sitting = tag.m_128403_(TAG_SITTING);
            this.entityInvulnerable = tag.m_128403_(TAG_MAID_INVULNERABLE);
            String uid = tag.m_128461_(TAG_TASK);
            IMaidTask found = null;
            if (!uid.isEmpty()) {
                ResourceLocation rl = ResourceLocation.m_135820_(uid);
                if (rl != null) {
                    found = TaskManager.findTask(rl).orElse(null);
                }
            }
            this.task = found;
        }

        private void write(CompoundTag tag) {
            tag.m_128379_(TAG_RETIRED, true);
            tag.m_128362_(TAG_OWNER, owner);
            tag.m_128379_(TAG_INVULNERABLE, invulnerable);
            tag.m_128379_(TAG_NO_GRAVITY, noGravity);
            tag.m_128379_(TAG_GLOWING, glowing);
            tag.m_128379_(TAG_NO_AI, noAi);
            tag.m_128379_(TAG_SITTING, sitting);
            tag.m_128379_(TAG_MAID_INVULNERABLE, entityInvulnerable);
            tag.m_128359_(TAG_TASK,
                    task == null || task.getUid() == null ? "" : task.getUid().toString());
        }

        private static RetiredSnapshot fromTag(CompoundTag tag) {
            if (!tag.m_128403_(TAG_RETIRED)) {
                return null;
            }
            return new RetiredSnapshot(tag);
        }
    }

    /** R1503：冻结快照随实体存档走，避免退出重进后内存表丢失、女仆永久 noAI。 */
    private static final String TAG_RETIRED = "PromaidAngelRetired";
    private static final String TAG_OWNER = "PromaidAngelRetiredOwner";
    private static final String TAG_INVULNERABLE = "PromaidAngelRetiredInvulnerable";
    private static final String TAG_NO_GRAVITY = "PromaidAngelRetiredNoGravity";
    private static final String TAG_GLOWING = "PromaidAngelRetiredGlowing";
    private static final String TAG_NO_AI = "PromaidAngelRetiredNoAi";
    private static final String TAG_SITTING = "PromaidAngelRetiredSitting";
    private static final String TAG_MAID_INVULNERABLE = "PromaidAngelRetiredMaidInvulnerable";
    private static final String TAG_TASK = "PromaidAngelRetiredTask";

    private static final java.util.Map<java.util.UUID, RetiredSnapshot> RETIRED =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static void markRetired(LivingEntity ally, java.util.UUID owner) {
        if (ally == null) {
            return;
        }
        RetiredSnapshot state = new RetiredSnapshot(ally, owner);
        RETIRED.put(ally.m_20148_(), state);
        RETIRED_IDS.add(ally.m_20148_());
        state.write(dataOf(ally));
    }

    private static CompoundTag dataOf(LivingEntity ally) {
        return ((net.minecraftforge.common.extensions.IForgeEntity) ally).getPersistentData();
    }

    public static void unmarkRetired(java.util.UUID id) {
        if (id != null) {
            RETIRED_IDS.remove(id);
            RETIRED.remove(id);
        }
    }

    /** R1503：单位死亡/移除时连同存档标记一起清掉，避免复活/复制的实体带着旧锁回来。 */
    public static void unmarkRetired(LivingEntity ally) {
        if (ally == null) {
            return;
        }
        unmarkRetired(ally.m_20148_());
        dataOf(ally).m_128379_(TAG_RETIRED, false);
    }

    /** 是否被天使「定住」（留一血 + 无敌 + 关 AI）；锁住期间她对它视为不存在 */
    public static boolean isRetired(java.util.UUID id) {
        return id != null && RETIRED_IDS.contains(id);
    }

    /** 立即还原一只被锁单位：天使本体与看门狗共用这一份还原逻辑 */
    public static void releaseRetired(ServerLevel level, java.util.UUID id) {
        if (level == null) {
            return;
        }
        Entity entity = level.m_8791_(id);
        RetiredSnapshot state = RETIRED.get(id);
        if (state == null && entity instanceof LivingEntity living) {
            // R1503：重启后内存表已空，快照从实体存档里读回再还原
            state = RetiredSnapshot.fromTag(dataOf(living));
            if (state != null) {
                RETIRED.put(id, state);
                RETIRED_IDS.add(id);
            }
        }
        if (state == null) {
            return;
        }
        if (!(entity instanceof LivingEntity ally)) {
            // 区块还没加载：记录留着，等它加载后再还原（提前删记录 = 它永远醒不过来）
            return;
        }
        RETIRED.remove(id);
        RETIRED_IDS.remove(id);
        ally.m_20331_(state.invulnerable);
        ally.m_20242_(state.noGravity);
        if (ally instanceof EntityMaid maid && !maid.m_20159_()) {
            // R1504：飞行中被锁的快照会带 noGravity=true，解锁后飞行管理不再接管 → 永久悬空
            maid.m_20242_(false);
        }
        if (ally instanceof EntityMaid maid) {
            maid.setEntityInvulnerable(state.entityInvulnerable);
            if (state.task != null) {
                maid.setTask(state.task);
            }
        }
        if (ally instanceof TamableAnimal tamable) {
            tamable.m_21837_(state.sitting);
        }
        if (ally instanceof Mob mob) {
            mob.m_21557_(state.noAi);
        }
        if (!state.glowing) {
            var glow = ForgeRegistries.MOB_EFFECTS.getValue(
                    new ResourceLocation("minecraft", "glowing"));
            if (glow != null) {
                ally.m_21195_(glow);
            }
        }
        dataOf(ally).m_128379_(TAG_RETIRED, false);
    }

    /**
     * R1503：实体入世界时恢复冻结快照——退出重进后 {@link #RETIRED} 是空的，
     * 不恢复就没有任何路径去还原 noAI / 无敌 / 无重力，女仆会永久卡死。
     * 旧版本留下的「1 血 + 无敌 + 无重力 + 关 AI」没有快照，按特征直接解冻。
     */
    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel)) {
            return;
        }
        if (event.getEntity() instanceof EntityBulletAngel angel) {
            // R1561：一世界一只；R1730：处置改成事件安全版——
            // ① 新生成时已加载的另一只在世 → **取消事件**（实体根本不入世界）。
            //    旧版在事件里 discard 是世界写操作：Forge 文档明说会死锁，且
            //    读档实体取消不掉 → 每拍重触发一次提示，表现就是「双天使 + 刷屏」。
            // ② 读档副本与在世的另一只并存 → 下一拍退场（档案主优先），不在事件里动手。
            // ③ 档案里的她还没加载 → 放行，交给首拍闸（会等区块装载）。
            if (!event.loadedFromDisk() && anotherAngelAlive(angel)) {
                event.setCanceled(true);
                com.maidsmart.tool.PromaidLog.log("枪弹天使",
                        "一世界一只：本次生成作废（事件已取消）");
                angel.notifySpawnBlockedOnJoin(event.getLevel());
                return;
            }
            if (event.loadedFromDisk()) {
                angel.deferSpawnBlockedDiscard((ServerLevel) event.getLevel());
            }
            return;
        }
        if (!(event.getEntity() instanceof Mob mob)) {
            return;
        }
        CompoundTag tag = dataOf(mob);
        // R1953：风灵/玩家风灵定身持久标签——重载后静态表已清空，按定身前原始状态恢复 AI，防止永久 NoAI。
        if (tag.m_128471_("PromaidWildPinNoAi")) {
            mob.m_21557_(tag.m_128471_("PromaidWildPinWasNoAi"));
            tag.m_128473_("PromaidWildPinNoAi");
            tag.m_128473_("PromaidWildPinWasNoAi");
        }
        if (tag.m_128471_("PromaidSpellPinNoAi")) {
            mob.m_21557_(tag.m_128471_("PromaidSpellPinWasNoAi"));
            tag.m_128473_("PromaidSpellPinNoAi");
            tag.m_128473_("PromaidSpellPinWasNoAi");
        }
        // R1561：击杀过玩家的标记从持久数据补回内存表
        AngelTargeting.restorePlayerKiller(mob);
        // R1544：重启后没有天使在场就解除上一轮的定身，避免幽灵永远卡住
        if (tag.m_128471_("PromaidAngelPin")) {
            ServerLevel level = (ServerLevel) event.getLevel();
            if (level.m_45976_(EntityBulletAngel.class, mob.m_20191_().m_82400_(64.0D)).isEmpty()) {
                mob.m_21557_(false);
                tag.m_128473_("PromaidAngelPin");
                tag.m_128473_("PromaidAngelPinX");
                tag.m_128473_("PromaidAngelPinY");
                tag.m_128473_("PromaidAngelPinZ");
                tag.m_128473_("PromaidAngelPinSaid");
                tag.m_128473_("PromaidAngelPinAt");
                tag.m_128473_("PromaidAngelRedeemAt");
            }
        }
        RetiredSnapshot state = RetiredSnapshot.fromTag(tag);
        if (state != null) {
            RETIRED.put(mob.m_20148_(), state);
            RETIRED_IDS.add(mob.m_20148_());
            return;
        }
        recoverLegacyFreeze(mob);
    }

    /** R1561：世界里是否已有另一只存活的天使（入世界闸门用；只看已加载实体）。 */
    private static boolean anotherAngelAlive(EntityBulletAngel self) {
        return EntityBulletAngel.otherLoadedAngel(self) != null;
    }

    /** 旧档没有 R1503 快照：按冻结特征解冻，避免升级后仍永久卡死。 */
    private static void recoverLegacyFreeze(Mob mob) {
        if (!(mob instanceof EntityMaid maid) || !maid.m_6084_()) {
            return;
        }
        if (maid.m_21223_() > SURVIVAL_FLOOR + 0.05F) {
            return;
        }
        if (!mob.m_20147_() || !mob.m_20068_() || !mob.m_21525_()) {
            return;
        }
        mob.m_21557_(false);
        mob.m_20242_(false);
        mob.m_20331_(false);
        if (mob instanceof TamableAnimal tamable) {
            tamable.m_21837_(false);
        }
        maid.setEntityInvulnerable(false);
        maid.setTask(TaskManager.getIdleTask());
        com.maidsmart.tool.PromaidLog.log("枪弹天使", "解冻旧档遗留的定住女仆 "
                + maid.m_7755_() + "（无 R1503 快照）");
    }

    /**
     * R1376：解锁看门狗——每 20 拍复核一次「天使还活着、还在战斗段」。
     * 天使死了 / 被卸载 / 回 0 态 / 退场，锁立刻解除，不留永远醒不过来的单位。
     */
    /** R1790：殉道坛范围内不自然刷怪；R1850 放行刷怪蛋/指令/召唤等手动来源。 */
    @SubscribeEvent
    public static void onAltarCheckSpawn(
            net.minecraftforge.event.entity.living.MobSpawnEvent.FinalizeSpawn event) {
        if (!(event.getLevel() instanceof ServerLevel level)
                || !AngelAltar.inside(level, event.getX(), event.getY(), event.getZ())) {
            return;
        }
        net.minecraft.world.entity.MobSpawnType type = event.getSpawnType();
        if (type == net.minecraft.world.entity.MobSpawnType.SPAWN_EGG
                || type == net.minecraft.world.entity.MobSpawnType.COMMAND
                || type == net.minecraft.world.entity.MobSpawnType.MOB_SUMMONED
                || type == net.minecraft.world.entity.MobSpawnType.DISPENSER
                || type == net.minecraft.world.entity.MobSpawnType.BUCKET
                || type == net.minecraft.world.entity.MobSpawnType.BREEDING
                || type == net.minecraft.world.entity.MobSpawnType.CONVERSION
                || type == net.minecraft.world.entity.MobSpawnType.TRIGGERED
                || type == net.minecraft.world.entity.MobSpawnType.EVENT) {
            return;
        }
        event.setSpawnCancelled(true);
    }

    /** R1790：殉道坛开启后，非殉道坛来源的天使不允许加入世界（含 /summon 与刷怪蛋兜底）。 */
    @SubscribeEvent
    public static void onAngelJoinLevel(net.minecraftforge.event.entity.EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel level)
                || !AngelAltar.enabledFor(level)) {
            return; // 区块加载的既有天使保持原样，老存档不受影响
        }
        if (event.getEntity() instanceof EntityBulletAngel angel && !angel.isAltarAnchored()) {
            event.setCanceled(true);
        }
    }

    /** R1794：殉道坛原生方块不可破坏——玩家/模组直接破坏。 */
    @SubscribeEvent
    public static void onAltarBreak(net.minecraftforge.event.level.BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level && AngelAltar.enabledFor(level)) {
            if (AngelAltar.isNative(level, event.getPos())) {
                event.setCanceled(true);
            } else {
                AngelAltar.unmarkForeign(event.getPos());
            }
        }
    }

    /** R1801/R1804：坛内不允许替换原生方块；新放的外来方块先标记，开战/收场统一清掉。 */
    @SubscribeEvent
    public static void onAltarPlace(net.minecraftforge.event.level.BlockEvent.EntityPlaceEvent event) {
        if (event.getLevel() instanceof ServerLevel level && AngelAltar.enabledFor(level)
                && AngelAltar.inside(level, event.getPos())) {
            // R1804：目标格当前是原生非空气方块 → 直接拒绝，不再「先替换后补回」
            if (AngelAltar.isNative(level, event.getPos())
                    && !level.m_8055_(event.getPos()).m_60795_()) {
                event.setCanceled(true);
                return;
            }
            AngelAltar.markForeign(event.getPos());
        }
    }

    /** R1804：坛内任意位置都不接受液体——水/岩浆连边界都进不来，原生花草不会被冲掉。 */
    @SubscribeEvent
    public static void onAltarFluidPlace(net.minecraftforge.event.level.BlockEvent.FluidPlaceBlockEvent event) {
        if (event.getLevel() instanceof ServerLevel level && AngelAltar.enabledFor(level)
                && AngelAltar.inside(level, event.getPos())) {
            event.setCanceled(true);
        }
    }

    /** R1794：殉道坛原生方块不受爆炸破坏。 */
    @SubscribeEvent
    public static void onAltarExplode(net.minecraftforge.event.level.ExplosionEvent.Detonate event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !AngelAltar.enabledFor(level)) {
            return;
        }
        event.getAffectedBlocks().removeIf(pos -> AngelAltar.isNative(level, pos));
    }

    /** R1794：生物（末影人/凋灵等）也不能拆原生坛体。 */
    @SubscribeEvent
    public static void onAltarMobBreak(
            net.minecraftforge.event.entity.living.LivingDestroyBlockEvent event) {
        if (event.getEntity().m_9236_() instanceof ServerLevel level && AngelAltar.enabledFor(level)
                && AngelAltar.isNative(level, event.getPos())) {
            event.setCanceled(true);
        }
    }

    /** R1804：活塞不能推动/破坏原生坛体——本体、推动面或推动路径命中原生方块就取消。 */
    @SubscribeEvent
    public static void onAltarPiston(net.minecraftforge.event.level.PistonEvent.Pre event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !AngelAltar.enabledFor(level)) {
            return;
        }
        net.minecraft.core.BlockPos base = event.getPos();
        net.minecraft.core.Direction dir = event.getDirection();
        if (AngelAltar.isNative(level, base) || AngelAltar.isNative(level, event.getFaceOffsetPos())) {
            event.setCanceled(true);
            return;
        }
        for (int i = 1; i <= 13; i++) {
            if (AngelAltar.isNative(level, base.m_5484_(dir, i))) {
                event.setCanceled(true);
                return;
            }
        }
    }

    /** R1801/R1804：坛内任意位置都不能用桶（水/岩浆/细雪），从源头堵住液体。 */
    @SubscribeEvent
    public static void onAltarBucket(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel() instanceof ServerLevel level && AngelAltar.enabledFor(level)
                && event.getItemStack().m_41720_()
                instanceof net.minecraft.world.item.BucketItem
                && AngelAltar.inside(level, event.getPos())) {
            event.setCanceled(true);
        }
    }

    /**
     * R1869：坛维度加载后换上自己的 {@code levelData}（同 The Aether 的 AetherLevelData）。
     * 必须在关卡开始 tick 之前完成；LevelEvent.Load 正好在这个时点。
     */
    @SubscribeEvent
    public static void onAltarLevelLoad(net.minecraftforge.event.level.LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level) {
            AngelAltar.installIndependentTime(level);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            // R1842：坛内已无持续刷怪压力——清场改到每次开战一次（challenge / beginHostileBattle）。
            return;
        }
        if (event.level instanceof ServerLevel domeLevel) {
            releaseWildPins(domeLevel.m_46467_()); // R1953：全局释放到期风灵定身，不依赖天使 tick
            EntityBulletAngel.tickHorrorPins(domeLevel);
            EntityBulletAngel.drainDomeCleanup(domeLevel);
            AngelAltar.onLevelTick(domeLevel);
            AngelPunishment.onLevelTick(domeLevel);
            AngelPercentLedger.tickServer(domeLevel); // R2105：枪伤百分比账本跨拍补送
            com.maidsmart.diag.SyncDiag.tickServer(domeLevel); // R2102 诊断：旁观实体/同步血量变化
        }
        if (RETIRED.isEmpty()) {
            return;
        }
        if (!(event.level instanceof ServerLevel level)) {
            return;
        }
        if (level.m_46467_() % 20L != 0L) {
            return;
        }
        for (java.util.UUID id : RETIRED.keySet()) {
            RetiredSnapshot state = RETIRED.get(id);
            if (state == null) {
                continue;
            }
            Entity owner = level.m_8791_(state.owner);
            boolean keep = owner instanceof EntityBulletAngel angel
                    && angel.m_6084_() && !angel.isDying() && angel.getPhase().combat();
            if (!keep) {
                releaseRetired(level, id);
            }
        }
    }

    /**
     * R1511：娃娃外模 的「娃娃和平」——娃娃 50 格内会清掉她的目标、驳回她造成的伤害。
     * 他们的处理器在默认优先级，这里在事件尾部把针对天使（战斗段）的取消重新驳回。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onDollPeaceTarget(
            net.minecraftforge.event.entity.living.LivingChangeTargetEvent event) {
        if (!event.isCanceled()) {
            return;
        }
        if (event.getEntity() instanceof EntityBulletAngel angel && angel.getPhase().combat()) {
            event.setCanceled(false);
        }
    }

    /** R1855：同一条目标变更事件里，HIGHEST 记下天使原本要设的目标。 */
    private static final ThreadLocal<LivingEntity> ANGEL_TARGET_REQUEST = new ThreadLocal<>();

    /**
     * R1855：战斗/坛内目标主权。HIGHEST 记下请求目标；LOWEST 时：
     * - 不是本模组内部写入 → 取消（rebelai 的 setNewTarget(null)、brain 的 BEHAVIOR_TARGET 都进不来）；
     * - 内部写入被外部模组清成 null → 补回原目标（Forge 的 StartAttacking 不判空会崩服）。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAngelTargetRequest(
            net.minecraftforge.event.entity.living.LivingChangeTargetEvent event) {
        if (event.getEntity() instanceof EntityBulletAngel) {
            ANGEL_TARGET_REQUEST.set(event.getNewTarget());
        }
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onAngelTargetAuthority(
            net.minecraftforge.event.entity.living.LivingChangeTargetEvent event) {
        if (!(event.getEntity() instanceof EntityBulletAngel angel)) {
            return;
        }
        LivingEntity requested = ANGEL_TARGET_REQUEST.get();
        ANGEL_TARGET_REQUEST.remove();
        if (angel.targetAuthorityLocked() && !angel.isInternalTargetWrite()) {
            event.setCanceled(true);
            return;
        }
        if (event.getNewTarget() == null && requested != null) {
            event.setNewTarget(requested);
        }
    }

    /** R1855：本模组自己的目标写入入口——天使走内部通道，其他女仆保持原样。 */
    public static void setTargetAuthorized(net.minecraft.world.entity.Mob mob, LivingEntity target) {
        if (mob instanceof EntityBulletAngel angel) {
            angel.setTargetInternal(target);
        } else {
            mob.m_6710_(target);
        }
    }


    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onDollPeaceAttack(
            net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        if (!event.isCanceled()) {
            return;
        }
        if (event.getSource().m_7639_() instanceof EntityBulletAngel angel
                && angel.getPhase().combat()) {
            event.setCanceled(false);
        }
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onDollPeaceTick(
            net.minecraftforge.event.entity.living.LivingEvent.LivingTickEvent event) {
        if (event.getEntity() instanceof EntityBulletAngel angel) {
            angel.restoreDollClearedTarget();
        }
    }

    private static boolean hasGlow(LivingEntity entity) {
        var glow = ForgeRegistries.MOB_EFFECTS.getValue(new ResourceLocation("minecraft", "glowing"));
        if (glow == null) {
            return false;
        }
        for (MobEffectInstance instance : entity.m_21220_()) {
            if (instance.m_19544_() == glow) {
                return true;
            }
        }
        return false;
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (EntityBulletAngel.tryGrabStealOrb(event.getEntity(), event.getTarget())) {
            event.setCanceled(true);
            return;
        }
        if (event.getTarget() instanceof LivingEntity living && RETIRED_IDS.contains(living.m_20148_())) {
            event.setCanceled(true);
            return;
        }
        if (denyMaidControl(event.getEntity(), event.getTarget(), event.getItemStack())) {
            event.setCanceled(true);
        }
    }

    /** R1378：精准命中入口（EntityInteractSpecific 先于 EntityInteract 触发，两处都要拦） */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (EntityBulletAngel.tryGrabStealOrb(event.getEntity(), event.getTarget())) {
            event.setCanceled(true);
            return;
        }
        if (event.getTarget() instanceof LivingEntity living && RETIRED_IDS.contains(living.m_20148_())) {
            event.setCanceled(true);
            return;
        }
        if (denyMaidControl(event.getEntity(), event.getTarget(), event.getItemStack())) {
            event.setCanceled(true);
        }
    }


    /**
     * R1579：天使专属喂食链路——抢在「喂食抢答型」外模（生活调味料：酒狐萝贝）之前
     * 接管右键：她只走自己这一条，外模那套通用喂食不会再抢走这次交互。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAngelFeed(PlayerInteractEvent.EntityInteract event) {
        if (event.isCanceled()) {
            return; // 已被前面的链路处理（退场 / 不收外模道具）
        }
        if (feedAngel(event.getEntity(), event.getTarget(), event.getItemStack())) {
            event.setCanceled(true);
        }
    }

    /** R1579：精准命中入口同样接管（它先于 EntityInteract 触发）。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAngelFeedSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (event.isCanceled()) {
            return;
        }
        if (feedAngel(event.getEntity(), event.getTarget(), event.getItemStack())) {
            event.setCanceled(true);
        }
    }

    /** R1579：真正喂一口；true = 这次右键已经被天使链路消费掉。 */
    private static boolean feedAngel(Player player, Entity target, ItemStack stack) {
        if (!(target instanceof EntityBulletAngel angel) || player == null
                || stack == null || stack.m_41619_()) {
            return false;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        if (id == null || !OUR_NAMESPACES.contains(id.m_135827_())) {
            return false; // 外模食物仍走「不接别人的东西」那条拒绝链路
        }
        // R1621：蛋糕先走独立链路——只看注册名，不读 FoodProperties / 不被蛋糕 mixin 影响
        if ("minecraft".equals(id.m_135827_()) && "cake".equals(id.m_135815_())) {
            angel.feedCake(player);
            return true;
        }
        boolean food = stack.m_41614_()
                || ("minecraft".equals(id.m_135827_()) && "cake".equals(id.m_135815_()));
        if (!food) {
            return false;
        }
        angel.feedFrom(player, stack);
        // R1580：能喂的东西一律归天使链路——战斗 / 演出里也只是静默吞掉这次右键，
        // 外模的通用喂食（酒狐萝贝那类）别想在战斗里往她嘴里塞东西。
        return true;
    }

    /** R1382 / R1528：允许落到她身上的物品命名空间——本模组与原版之外的东西一律不接 */
    private static final java.util.Set<String> OUR_NAMESPACES =
            java.util.Set.of("maid_smart", "promaid", "minecraft");

    /** R1382：拿来"逗女仆"的外模道具命名空间——它们不走右键，走一记平A（比如巴掌） */
    private static final java.util.Set<String> PRANK_NAMESPACES =
            java.util.Set.of("maid_cute_activity", "callresponse");

    /**
     * R1378 / R1382：别的模组想拿道具碰她——派活、收买、拍照、逗弄——一律 return false。
     * 她的任务 / 情绪 / 行为由本模组接管，被改走会直接拆掉这一场；成立的交互顺手调侃一句
     * （见 {@link EntityBulletAngel#denyControl}）。
     *
     * @return 这一次交互该不该取消
     */
    private static boolean denyMaidControl(Player player, Entity target, ItemStack stack) {
        if (!(target instanceof EntityBulletAngel angel) || stack == null || stack.m_41619_()) {
            return false;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        // R1528：女仆身份防火墙——除本模组与原版外，任何道具一律不得对她右键操作；
        // 针对女仆链路的东西（扫帚/笼子/巴掌之流）全不认，挂上的标签状态每 40 拍清一次
        if (id == null || OUR_NAMESPACES.contains(id.m_135827_())) {
            return false;
        }
        // R1807：巴掌右键只取消交互（长按拖动也不接），台词留给真正拍下去的伤害
        if (EntityBulletAngel.isSlapItem(id)) {
            return true;
        }
        angel.denyControl(player, id);
        return true;
    }

    /** R1382：手上一件物品的 id（空手 / 未登记返回 null） */
    private static ResourceLocation heldId(Player player) {
        ItemStack stack = player.m_21205_();
        return stack.m_41619_() ? null : ForgeRegistries.ITEMS.getKey(stack.m_41720_());
    }

    /**
     * R1382：扇耳光那类"拿女仆开玩笑"的道具不走右键，而是当成一次近战。
     * 对她挥下去直接取消，并回一句 {@code deny.notOrdinary}；
     * 普通武器（原版 / 别的模组的枪刀）照旧能打——那是在拆这一场，不是在逗她。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAttackEntity(net.minecraftforge.event.entity.player.AttackEntityEvent event) {
        if (!(event.getTarget() instanceof EntityBulletAngel angel)) {
            return;
        }
        // R2022：记录本拍玩家左键上下文，供无视 hurt 直写血的神器归回玩家路径。
        if (!angel.m_9236_().f_46443_) {
            angel.notePlayerAttackContext(event.getEntity());
        }
        ResourceLocation id = heldId(event.getEntity());
        if (id == null || !PRANK_NAMESPACES.contains(id.m_135827_())) {
            return;
        }
        event.setCanceled(true);
        // R1409：巴掌走专属台词，其余"逗女仆"道具维持原调侃
        if (EntityBulletAngel.isSlapItem(id)) {
            angel.slapReaction(event.getEntity());
        } else {
            angel.denyControl(event.getEntity(), id);
        }
    }

    /* ---------------- R1368：距离折返传送 ---------------- */
    /** 战斗中超过这个格数（对最近玩家）就算「太远」 */
    public static final double TELEPORT_FAR_DIST = 64.0D;
    /** 持续这么拍仍太远就传送（约 5 秒） */
    public static final int TELEPORT_FAR_TICKS = 100;
    /** 一次传送后的冷却（防来回抖动） */
    public static final int TELEPORT_COOLDOWN = 200;
    /** 传送落点的水平环带：最近 5 格、再随机 0~4 格 */
    public static final double TELEPORT_OFFSET_MIN = 5.0D;
    public static final double TELEPORT_OFFSET_SPAN = 4.0D;

    /* ---------------- R1555：0 态随行（等效原版女仆跟随） ---------------- */
    /** 距玩家超过这个格数就开走（原版 FollowOwnerGoal 的 START_DISTANCE） */
    public static final double IDLE_FOLLOW_START = 12.0D;
    /** 距玩家不超过这个格数就收步（原版 FollowOwnerGoal 的 STOP_DISTANCE） */
    public static final double IDLE_FOLLOW_STOP = 2.0D;
    /** 距玩家超过这个格数直接传送过去（原版 FollowOwnerGoal 的 TELEPORT_DISTANCE） */
    public static final double IDLE_FOLLOW_TELEPORT = 24.0D;

    /**
     * R1474：「终焉类外模」（终焉类外模）的攻击不走 hurt，而是在它自己的
     * actuallyHurt 里直接写血，我们的致命结算根本没被调用，人就真的死了。
     * 这里挂它的 Pre 事件：只截「这一下会打死她」的那一次，取消后交回图腾/换段/复活。
     */
    public static void registerExternalLethalCompat() {
        try {
            Class<?> type = Class.forName("com.mega.uom.event.entity.CatchActuallyHurt0Event$Pre");
            @SuppressWarnings("unchecked")
            Class<? extends net.minecraftforge.eventbus.api.Event> eventType =
                    (Class<? extends net.minecraftforge.eventbus.api.Event>) type;
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                    net.minecraftforge.eventbus.api.EventPriority.HIGHEST, false, eventType,
                    AngelRules::onExternalActuallyHurt);
        } catch (Throwable ignored) {
            // 没装那个模组就是 ClassNotFound，属于正常
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    private static void onExternalActuallyHurt(net.minecraftforge.eventbus.api.Event event) {
        try {
            Class<?> cls = event.getClass();
            Object entity = cls.getMethod("getEntity").invoke(event);
            if (!(entity instanceof EntityBulletAngel angel)) {
                return;
            }
            Object raw = cls.getMethod("getSource").invoke(event);
            float amount = (Float) cls.getMethod("getAmount").invoke(event);
            event.setCanceled(true);
            angel.externalHurt(raw instanceof DamageSource ds ? ds : null, amount);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /* ---------------- R1482：终焉技的血量偏移 / 禁疗 ---------------- */
    /** 缓存 实体工具类#血量偏移写入；探测过一次就不再找类。 */
    private static java.lang.reflect.Method FE_SET_DELTA;
    private static boolean FE_DELTA_PROBED;

    /**
     * R1482：终焉类外模 的终焉技用负 health delta 压血，每过一段就累加、每 100 拍才
     * 衰减 1 点；复活期间不清零，治疗写进去也被 delta 压回 0，表现为「无法复活」。
     * 反射调它自己的 {@code 血量偏移写入(entity, 0)}；没装该模组时静默跳过。
     */
    public static void clearExternalHealthDelta(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        try {
            if (!FE_DELTA_PROBED) {
                FE_DELTA_PROBED = true;
                try {
                    Class<?> cls = Class.forName("com.mega.uom.util.entity.EntityASMUtil");
                    FE_SET_DELTA = cls.getMethod("setHealthDelta",
                            LivingEntity.class, float.class);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
                }
            }
            if (FE_SET_DELTA != null) {
                FE_SET_DELTA.invoke(null, entity, 0.0F);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /** R1610：附属枪包枪械全名缓存（null = 未探测；空数组 = 无附属包 / 未装 TACZ）。 */
    private static volatile String[] ADDON_GUN_IDS;

    /** R1642：按命名空间分组（包 → 枪 id 列表）——浮游炮先保证每个包至少一把。 */
    private static volatile java.util.Map<String, java.util.List<String>> ADDON_BY_PACK =
            java.util.Map.of();

    /** R1610：附属枪包数量（不同命名空间）。 */
    private static volatile int ADDON_PACK_COUNT;
    /** R1637：上一次探测的时刻（毫秒）——空结果允许 5 秒后重探。 */
    private static volatile long ADDON_PROBED_AT = Long.MIN_VALUE;
    private static volatile String ADDON_LAST_LOG = "";

    /**
     * R1610：探一次附属枪包——TACZ 注册的全部枪里，命名空间不是 tacz 的就是附属包的。
     * 走反射（TACZ 缺席 / 版本差异都吞掉），结果整场缓存；枪包是安装期固定的。
     */
    /** R2015：服务器启动时记录附属探测画像（缺哪个、走哪套内置替代）。 */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onServerStartedAddonProbe(
            net.minecraftforge.event.server.ServerStartedEvent event) {
        AngelAddonSupport.logProfile();
    }

    public static void probeAddonGuns() {
        String[] cached = ADDON_GUN_IDS;
        // R1637：空结果允许重探（TACZ 的枪械索引在服务端启动早期可能还没加载完）；
        // 有结果就永久缓存，不再每段重复扫描。重探 5 秒一次，避免每拍反射。
        if (cached != null && (cached.length > 0
                || System.currentTimeMillis() - ADDON_PROBED_AT < 5000L)) {
            return;
        }
        synchronized (AngelRules.class) {
            cached = ADDON_GUN_IDS;
            if (cached != null && (cached.length > 0
                    || System.currentTimeMillis() - ADDON_PROBED_AT < 5000L)) {
                return;
            }
            java.util.List<String> ids = new java.util.ArrayList<>();
            java.util.Set<String> packs = new java.util.HashSet<>();
            java.util.Map<String, java.util.List<String>> byPack = new java.util.TreeMap<>();
            // R1637：判据仍是"命名空间 != tacz"——tacz 命名空间 = 内置枪包（自带 70 把），
            // 第三方枪包（arknights / mpworld / …）各有自己的命名空间，改按"不在默认表"认
            // 会把 52 把内置枪也算成附属枪。
            try {
                Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
                Object set = api.getMethod("getAllCommonGunIndex").invoke(null);
                // R1645：附属池里也有刀/近战（如 mpworld:qwhdknife2，弹速 0）——浮游炮打不出
                // 东西，还会让玩家觉得「不全是枪」。按枪自己的 BulletData.speed 过滤。
                java.lang.reflect.Method getBullet = null;
                java.lang.reflect.Method getSpeed = null;
                try {
                    Class<?> idxCls = Class.forName("com.tacz.guns.resource.index.CommonGunIndex");
                    Class<?> bulletCls = Class.forName("com.tacz.guns.resource.pojo.data.gun.BulletData");
                    getBullet = idxCls.getMethod("getBulletData");
                    getSpeed = bulletCls.getMethod("getSpeed");
                } catch (Throwable ignored) {
                    // R1645：过滤只是优化——TACZ 版本对不上时退回不过滤，别把整池判死
                    com.maidsmart.diag.Diag.swallow("AngelRules.probeAddonGuns.filter", ignored);
                }
                int skipped = 0;
                for (Object entry : (java.util.Set<?>) set) {
                    if (!(entry instanceof java.util.Map.Entry<?, ?> e)) {
                        continue;
                    }
                    Object key = e.getKey();
                    if (!(key instanceof ResourceLocation rl) || "tacz".equals(rl.m_135827_())) {
                        continue;
                    }
                    float speed = 1.0F;
                    if (getBullet != null && getSpeed != null) {
                        speed = 0.0F;
                        try {
                            Object bullet = getBullet.invoke(e.getValue());
                            speed = ((Number) getSpeed.invoke(bullet)).floatValue();
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow("AngelRules.probeAddonGuns.speed", ignored);
                        }
                    }
                    if (speed <= 0.01F) {
                        skipped++;
                        continue;
                    }
                    ids.add(rl.toString());
                    packs.add(rl.m_135827_());
                    byPack.computeIfAbsent(rl.m_135827_(),
                            k -> new java.util.ArrayList<>()).add(rl.toString());
                }
                String probeMsg = "附属枪包探测：包数=" + packs.size()
                        + " 附属枪=" + ids.size() + " 跳过近战=" + skipped
                        + (packs.isEmpty() ? "" : "（" + String.join(", ", packs) + "）");
                if (!probeMsg.equals(ADDON_LAST_LOG)) {
                    ADDON_LAST_LOG = probeMsg;
                    com.maidsmart.tool.PromaidLog.log("浮游炮", probeMsg);
                }
            } catch (Throwable t) {
                String probeMsg = "附属枪包探测：未装 TACZ 或反射失败 → 无附属枪：" + t;
                if (!probeMsg.equals(ADDON_LAST_LOG)) {
                    ADDON_LAST_LOG = probeMsg;
                    com.maidsmart.tool.PromaidLog.log("浮游炮", probeMsg);
                }
            }
            ADDON_PROBED_AT = System.currentTimeMillis();
            ADDON_GUN_IDS = ids.toArray(new String[0]);
            ADDON_BY_PACK = byPack;
            ADDON_PACK_COUNT = packs.size();
        }
    }

    /** R1610：附属枪包数量（0 = 没装附属包，浮游炮维持原样）。 */
    public static int addonPackCount() {
        probeAddonGuns();
        return ADDON_PACK_COUNT;
    }

    /** R1502：这一轮枪环属于哪一段——复活中按「正要进入的段」算。 */
    public static int haloRoundPhase(EntityBulletAngel angel) {
        int phase = angel.getPhase().index();
        return angel.isReviving() ? Math.min(LAST_PHASE, phase + 1) : phase;
    }


    /**
     * R1502 / R2029：按实体 UUID 与轮次洗牌取六把浮游炮；客户端与服务端必须走同一份。
     * <p>R2029 恢复 R1642/R1643 的附属枪包联动：有附属枪包时浮游炮优先用附属枪
     * （附属枪 ≥ 6 时六把全部来自附属包，每包保底占一位；包数 > 6 按洗牌后包序取前 6 个包），
     * 附属枪不足 6 把时全部用上再用内置池补齐；无附属枪包时使用内置池。
     * TACZ 附属枪包只影响这里，主手武器始终是专武霜翼（7 段满配弓）。
     */
    public static String[] haloGuns(java.util.UUID id, int roundPhase) {
        probeAddonGuns();
        long seed = id.getMostSignificantBits() ^ id.getLeastSignificantBits()
                ^ (roundPhase * 0x9E3779B97F4A7C15L);
        java.util.Random rng = new java.util.Random(seed);
        java.util.List<String> builtin = new java.util.ArrayList<>(
                java.util.Arrays.asList(HALO_GUNS));
        java.util.Collections.shuffle(builtin, rng);
        String[] addonIds = ADDON_GUN_IDS;
        if (addonIds == null || addonIds.length == 0) {
            return builtin.subList(0, 6).toArray(new String[0]);
        }
        java.util.List<String> allAddon = new java.util.ArrayList<>(
                java.util.Arrays.asList(addonIds));
        java.util.Collections.sort(allAddon);
        java.util.Collections.shuffle(allAddon, rng);
        java.util.List<String> picked = new java.util.ArrayList<>();
        if (allAddon.size() >= 6) {
            java.util.Map<String, java.util.List<String>> byPack = ADDON_BY_PACK;
            java.util.List<String> packs = new java.util.ArrayList<>(byPack.keySet());
            java.util.Collections.sort(packs);
            java.util.Collections.shuffle(packs, rng);
            int guaranteed = Math.min(6, packs.size());
            for (int i = 0; i < guaranteed; i++) {
                java.util.List<String> guns = new java.util.ArrayList<>(byPack.get(packs.get(i)));
                java.util.Collections.sort(guns);
                java.util.Collections.shuffle(guns, rng);
                for (String gunId : guns) {
                    if (!picked.contains(gunId)) {
                        picked.add(gunId);
                        break;
                    }
                }
            }
            for (String gunId : allAddon) {
                if (picked.size() >= 6) {
                    break;
                }
                if (!picked.contains(gunId)) {
                    picked.add(gunId);
                }
            }
        } else {
            for (String gunId : allAddon) {
                if (picked.size() >= 6) {
                    break;
                }
                if (!picked.contains(gunId)) {
                    picked.add(gunId);
                }
            }
            for (String gunId : builtin) {
                if (picked.size() >= 6) {
                    break;
                }
                if (!picked.contains(gunId)) {
                    picked.add(gunId);
                }
            }
        }
        for (String gunId : builtin) {
            if (picked.size() >= 6) {
                break;
            }
            if (!picked.contains(gunId)) {
                picked.add(gunId);
            }
        }
        return picked.subList(0, 6).toArray(new String[0]);
    }

    /**
     * R1482：终焉技横扫会给范围内所有生物挂「禁疗」，治疗写入被按比例缩放。
     * 复活演出期间按注册名摘掉它，结束/换段后再让外部效果自然生效。
     */
    public static void stripExternalHealBlock(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        try {
            for (net.minecraft.world.effect.MobEffectInstance inst
                    : java.util.List.copyOf(angel.m_21220_())) {
                ResourceLocation id = ForgeRegistries.MOB_EFFECTS.getKey(inst.m_19544_());
                if (id != null && "fantasy_ending".equals(id.m_135827_())
                        && id.m_135815_().contains("ban_healing")) {
                    angel.m_21195_(inst.m_19544_());
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /**
     * R1801/R1803：伤害来源距离倍率——直接实体优先，弹射物回退到发射者。
     * <p>照灾变 {@code LLibrary_Boss_Monster#hurt}：20 格内满伤；20~30 格按
     * {@code (30 - d) / (30 - 20)} 线性衰减；30 格及以上为 0（拒绝）。
     * 没有来源实体（环境伤害）时返回 1，不参与距离判定。
     */
    private static float angelDistanceScale(EntityBulletAngel angel, DamageSource source) {
        if (source == null) {
            return 1.0F;
        }
        Entity attacker = source.m_7639_();
        if (attacker == null || attacker == angel) {
            attacker = source.m_7640_();
        }
        if (attacker == null || attacker == angel) {
            return 1.0F;
        }
        // R1884：玩家切磋的挑战者本人不吃 30 格远程保护——她飞高之后玩家照样打得到
        // （实机：创造玩家只有在她被风灵打下来、距离近了才打得动）。狙击保护仍对
        // 非挑战者来源（野怪/第三方炮台/别的玩家）生效。
        if (angel.isPlayerDuel() && attacker instanceof Player challenger
                && angel.isChallenger(challenger)) {
            return 1.0F;
        }
        double dx = attacker.m_20185_() - angel.m_20185_();
        double dy = attacker.m_20186_() - angel.m_20186_();
        double dz = attacker.m_20189_() - angel.m_20189_();
        double distSqr = dx * dx + dy * dy + dz * dz;
        double range = AngelTuning.rangedProtectionRange();
        double full = Math.min(range, AngelTuning.rangedProtectionFullRange());
        if (distSqr >= range * range) {
            return 0.0F;
        }
        if (distSqr <= full * full) {
            return 1.0F;
        }
        double dist = Math.sqrt(distSqr);
        return (float) ((range - dist) / (range - full));
    }

    /** R1801：伤害来源是否离她太远（倍率为 0）。 */
    private static boolean angelDamageTooFar(EntityBulletAngel angel, DamageSource source) {
        return angelDistanceScale(angel, source) <= 0.0F;
    }

    /** R1801：远距伤害直接拒绝——参考灾变的 boss 被动，狙击/远程炮台打不进来。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onAngelFarDamage(net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        if (event.getEntity() instanceof EntityBulletAngel angel) {
            // R1821：切磋里无敌单位打她——攻击入口就取消
            if (invincibleDuelSource(angel, event.getSource())) {
                event.setCanceled(true);
                return;
            }
            if (angelDamageTooFar(angel, event.getSource())) {
                event.setCanceled(true);
            }
        }
    }

    @net.minecraftforge.eventbus.api.SubscribeEvent(
            priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST, receiveCanceled = true)
    public static void onAngelHurtUncancel(net.minecraftforge.event.entity.living.LivingHurtEvent event) {
        if (event.getEntity() instanceof EntityBulletAngel angel) {
            // R2084：5 秒硬防护 / 复活 / 开场期不接受任何取消复位或补回
            if (angel.isCapGuarded() || angel.isReviving() || angel.isIntro()) {
                event.setCanceled(true);
                event.setAmount(0.0F);
                return;
            }
            // R1821：无敌单位造成的伤害不接受任何「取消复位」链路的补回
            if (invincibleDuelSource(angel, event.getSource())) {
                event.setCanceled(true);
                event.setAmount(0.0F);
                return;
            }
            // R1801：远距伤害不接受任何「取消复位」链路的补回
            if (angelDamageTooFar(angel, event.getSource())) {
                event.setCanceled(true);
                event.setAmount(0.0F);
                return;
            }
            if (event.isCanceled()) {
                event.setCanceled(false);
            }
            angel.scrubDismemberState();
        }
    }

    private static boolean taczGuardHooked;
    /** R2076：TACZ 枪伤 Pre 公开 API 反射句柄（只改事件公开字段，不触碰第三方内部状态）。 */
    private static boolean taczPreResolved;
    private static java.lang.reflect.Method taczPreGetBase;
    private static java.lang.reflect.Method taczPreSetBase;
    private static java.lang.reflect.Method taczPreGetHurt;
    private static java.lang.reflect.Method taczPreGetAttacker;
    private static java.lang.reflect.Method taczPreGetBullet;
    private static java.lang.reflect.Method taczPreSetDamageSource;
    private static Object taczPartNonAp;
    private static Object taczPartAp;

    private static boolean resolveTaczPreApi() {
        if (taczPreResolved) {
            return taczPreGetBase != null && taczPreSetBase != null
                    && taczPreGetHurt != null && taczPreGetAttacker != null
                    && taczPreGetBullet != null && taczPreSetDamageSource != null
                    && taczPartNonAp != null && taczPartAp != null;
        }
        taczPreResolved = true;
        try {
            Class<?> pre = Class.forName(
                    "com.tacz.guns.api.event.common.EntityHurtByGunEvent$Pre");
            Class<?> part = Class.forName(
                    "com.tacz.guns.api.event.common.GunDamageSourcePart");
            taczPreGetBase = taczMethod(pre, "getBaseAmount");
            taczPreSetBase = taczMethod(pre, "setBaseAmount", float.class);
            taczPreGetHurt = taczMethod(pre, "getHurtEntity");
            taczPreGetAttacker = taczMethod(pre, "getAttacker");
            taczPreGetBullet = taczMethod(pre, "getBullet");
            taczPreSetDamageSource = taczMethod(pre, "setDamageSource",
                    part, DamageSource.class);
            for (Object value : part.getEnumConstants()) {
                String name = String.valueOf(value);
                if ("NON_ARMOR_PIERCING".equals(name)) {
                    taczPartNonAp = value;
                } else if ("ARMOR_PIERCING".equals(name)) {
                    taczPartAp = value;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules.taczPre", ignored);
        }
        return taczPreGetBase != null && taczPreSetBase != null
                && taczPreGetHurt != null && taczPreGetAttacker != null
                && taczPreGetBullet != null && taczPreSetDamageSource != null
                && taczPartNonAp != null && taczPartAp != null;
    }

    private static java.lang.reflect.Method taczMethod(Class<?> owner, String name,
                                                        Class<?>... args) throws NoSuchMethodException {
        return owner.getMethod(name, args);
    }

    /**
     * R1565：TACZ（永恒枪械工坊）的 EntityHurtByGunEvent$Pre 守门——装了 TACZ 才挂。
     * 她们把自己的监听挂 HIGHEST 取消枪伤+引爆爆头链；我们在 LOWEST 还原。
     */
    public static void hookTaczGunGuard() {
        if (taczGuardHooked) {
            return;
        }
        taczGuardHooked = true;
        try {
            Class<?> eventClass = Class.forName(
                    "com.tacz.guns.api.event.common.EntityHurtByGunEvent$Pre");
            if (!net.minecraftforge.eventbus.api.Event.class.isAssignableFrom(eventClass)) {
                return;
            }
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                    net.minecraftforge.eventbus.api.EventPriority.LOWEST, true,
                    (Class<? extends net.minecraftforge.eventbus.api.Event>) eventClass,
                    AngelRules::onTaczPreUncancel);
            // R1612：过载也加持她本人手中的枪械——Post（伤害已结算）补一发过载必中直伤
            Class<?> postClass = Class.forName(
                    "com.tacz.guns.api.event.common.EntityHurtByGunEvent$Post");
            if (net.minecraftforge.eventbus.api.Event.class.isAssignableFrom(postClass)) {
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                        net.minecraftforge.eventbus.api.EventPriority.NORMAL, true,
                        (Class<? extends net.minecraftforge.eventbus.api.Event>) postClass,
                        AngelRules::onTaczPostOverdrive);
            }
        } catch (Throwable ignored) {
            // 没装 TACZ 就是 ClassNotFound，属于正常
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    private static void onTaczPreUncancel(net.minecraftforge.eventbus.api.Event event) {
        try {
            if (!resolveTaczPreApi()) {
                return;
            }
            Object hurt = taczPreGetHurt.invoke(event);
            if (hurt instanceof EntityBulletAngel angel) {
                if (event.isCanceled()) {
                    event.setCanceled(false);
                }
                angel.scrubDismemberState();
            }
            if (event.isCanceled()) {
                return;
            }
            applyFunnelOverdrive(event);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    /** R2076：过载浮游炮实弹——提高基础伤害、把伤害源替换为过载类型，并排队一段附加伤害。 */
    private static void applyFunnelOverdrive(Object event) {
        if (!resolveTaczPreApi()) {
            return;
        }
        try {
            Object hurt = taczPreGetHurt.invoke(event);
            Object attacker = taczPreGetAttacker.invoke(event);
            if (!(hurt instanceof LivingEntity target)
                    || !(attacker instanceof Entity attackerEntity)) {
                return;
            }
            if (attackerEntity instanceof EntityBulletAngel own) {
                if (own.isOverdrive()
                        && !(target instanceof net.minecraft.world.entity.player.Player)) {
                    AngelForceHealth.clearDamageFrames(target);
                    Object bullet = taczPreGetBullet.invoke(event);
                    if (bullet instanceof Entity b) {
                        b.getPersistentData().m_128379_("PromaidAngelFunnelOverdrive", true);
                    }
                }
                return;
            }
            EntityBulletAngel angel = funnelOwner(attackerEntity);
            if (angel == null || !angel.isOverdrive()
                    || target == angel || !target.m_6084_()
                    || !(angel.m_9236_() instanceof ServerLevel server)) {
                return;
            }
            AngelForceHealth.clearDamageFrames(target);
            Object bullet = taczPreGetBullet.invoke(event);
            if (bullet instanceof Entity b) {
                CompoundTag pd = b.getPersistentData();
                pd.m_128379_("PromaidAngelFunnelBullet", true);
                pd.m_128379_("PromaidAngelFunnelOverdrive", true);
            }
            Object baseObj = taczPreGetBase.invoke(event);
            float base = baseObj instanceof Number n ? n.floatValue() : 0.0F;
            if (base <= 0.0F || Float.isNaN(base) || Float.isInfinite(base)) {
                return;
            }
            float boosted = base * AngelArsenal.overdriveBulletMultiplier();
            taczPreSetBase.invoke(event, boosted);
            DamageSource odSource = AngelTuning.trueDamage()
                    ? overloadSource(angel, true) : overloadSource(angel, false);
            taczPreSetDamageSource.invoke(event, taczPartNonAp, odSource);
            taczPreSetDamageSource.invoke(event, taczPartAp, odSource);
            AngelArsenal.queueFunnelOverdriveBonus(angel, server, target,
                    AngelArsenal.overdriveBulletBonus(boosted));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules.funnelOverdrive", ignored);
        }
    }

    /** R1612/R2076：过载加持她本人手中的枪械——Post 阶段排队一段附加伤害。
     *  浮游炮实弹已在 Pre 阶段按枪架归因强化并打 PromaidAngelFunnelBullet 记号，这里跳过。 */
    private static void onTaczPostOverdrive(net.minecraftforge.eventbus.api.Event event) {
        try {
            if (!resolveTaczPreApi()) {
                return;
            }
            Object shooter = taczPreGetAttacker.invoke(event);
            if (!(shooter instanceof EntityBulletAngel angel) || !angel.isOverdrive()) {
                return;
            }
            Object bullet = taczPreGetBullet.invoke(event);
            if (bullet instanceof net.minecraft.world.entity.Entity b
                    && b.getPersistentData().m_128471_("PromaidAngelFunnelBullet")) {
                return;
            }
            Object victim = taczPreGetHurt.invoke(event);
            if (!(victim instanceof LivingEntity target) || target == angel
                    || !(angel.m_9236_() instanceof ServerLevel server)) {
                return;
            }
            com.maidsmart.angel.AngelArsenal.overdriveGunBonus(angel, server, target);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
        }
    }

    // ================= R1668/R1670：切磋机制点（风灵 / 第 5 段安全区域） =================

    /** 远程打这么多下，风灵倒戈。 */
    private static final int ORB_HITS_TO_TURN = 3;
    /** R1670：一轮一批；倒戈一个，其余当场全部消失。R1747：每轮固定只刷 3 只，不再多刷。 */
    private static final int ORB_MIN = 3;
    private static final int ORB_MAX = 3;
    /** R1694：每 20 秒换一轮——上一轮没苏醒的整批收走，再随机刷一批新的。 */
    private static final long ORB_ROUND = 400L;
    /** R1710：切磋最后一阶段——15 秒一轮。R1747：风灵不再多刷三只。 */
    private static final int ORB_EXTRA_FINAL = 0;
    private static final long ORB_ROUND_FINAL = 300L;
    /** R1694：未苏醒的风灵随机挑几只朝玩家缓慢飘，逼近到这个距离就停下。 */
    private static final double ORB_DRIFT_STOP = 4.0D;
    /** R1698：0.055 太慢——20 秒一轮都到不了玩家身边，改成 0.18 格/拍。 */
    private static final double ORB_DRIFT_SPEED = 0.18D;

    /** 风灵：玩家碰到会受伤；远程打它几下就会倒戈，追着天使把她压到地面坐 5 秒。 */
    private static final class DuelOrb {
        com.maidsmart.angel.AngelRegistry.WindSpirit body;
        int state;
        int hits;
        /** state=1（苏醒）结束的时刻：播完 wake 就转追击。 */
        long wakeUntil;
        /** R1683：同一拍同一个人只记一次（近战事件 / hurt / 弹体事件会重复触发）。 */
        long lastHitTick;
        java.util.UUID lastHitWho;
        /** R1694：这一只是否被挑中朝玩家缓慢飘（未苏醒时起作用）。 */
        boolean drift;
    }

    private static final java.util.Map<java.util.UUID, java.util.List<DuelOrb>> DUEL_ORBS =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> ORB_READY_AT = new java.util.HashMap<>();
    /** R1694：下一轮风灵刷新时间（每 20 秒整批换新）。 */
    private static final java.util.Map<java.util.UUID, Long> ORB_ROUND_AT = new java.util.HashMap<>();
    /** R1697：本场已经说过「饰品太多」的吐槽（每场一次）。 */
    private static final java.util.Set<java.util.UUID> TRINKET_MOCKED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** R1821：本场已经说过「无敌单位」的台词（每场一次）。 */
    private static final java.util.Set<java.util.UUID> INVINCIBLE_MOCKED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** R1822：本场已确认的无敌单位；整场锁死，避免无敌词条短暂消失时又吃伤害。 */
    private static final java.util.Set<java.util.UUID> DUEL_INVINCIBLE =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** R1845：女仆框架 的绀珠之药（ExtraLifeBauble）；配合 Unbreakable = 无限复活。 */
    private static final ResourceLocation ULTRAMARINE_ELIXIR =
            new ResourceLocation("touhou_little_maid", "ultramarine_orb_elixir");
    private static final java.util.Map<java.util.UUID, Long> ORB_CONTACT_AT = new java.util.HashMap<>();

    /** R1670：第 5 段安全区域——她打六次才会被戳破，TNT 扔上去直接反弹。 */
    private static final int ZONE_COUNT = 3;
    private static final int ZONE_HITS = 6;
    /** R1695：保护圈半径放大到 6 格（原来 4 格）。 */
    private static final double ZONE_RADIUS = 6.0D;
    /** R1695：保护圈与雨幕圈至少隔这么远——两个半径之外再留 9 格净空。 */
    private static final double ZONE_RAIN_GAP = 20.0D;
    private static final long ZONE_READY_DELAY = 100L;
    /** R1671：不管有没有用完，每 30 秒换一批位置重刷。 */
    private static final long ZONE_REFRESH = 600L;
    /** R1694：第 6 段起区域在刷新时就启动——保护立即生效，10 秒后自己消失。 */
    private static final long ZONE_LIFE = 200L;
    /** R1710：切磋最后一阶段——安全区多两处、15 秒刷新一轮。 */
    private static final int ZONE_EXTRA_FINAL = 2;
    private static final long ZONE_REFRESH_FINAL = 300L;
    private static final String TAG_ZONE_BOUNCED = "PromaidZoneBounced";

    /** R1707：安全区 / 雨水圈粒子取光的半径——圈半径再放 2 格余量。 */
    public static double zoneGlowRadius() {
        return ZONE_RADIUS + 2.0D;
    }

    public static double rainGlowRadius() {
        return RAIN_RADIUS + 2.0D;
    }

    /**
     * R1707：给状态包用——这一只天使当前的安全区与雨水圈中心。
     * 每行 {类型 0=安全区 / 1=雨水圈, x, y, z}；没有就是空表。
     * 客户端拿这些中心登记「满亮体积」，区域粒子在夜里也自带亮度（与龙卷风同一套取光）。
     */
    public static java.util.List<double[]> glowAreaCenters(EntityBulletAngel angel) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        if (angel == null) {
            return out;
        }
        java.util.List<SafeZone> zones = DUEL_ZONES.get(angel.m_20148_());
        if (zones != null) {
            for (SafeZone zone : zones) {
                if (out.size() >= 5) {
                    break;
                }
                out.add(new double[] {0.0D, zone.x, zone.y, zone.z});
            }
        }
        java.util.List<RainRing> rains = DUEL_RAINS.get(angel.m_20148_());
        if (rains != null && !rains.isEmpty()) {
            RainRing ring = rains.get(0);
            out.add(new double[] {1.0D, ring.x, ring.y, ring.z});
        }
        return out;
    }


    /** R1766：给状态包用——[0] = 距下一批安全区刷新的拍数（-1 = 没在计时），
     *  之后按 glowAreaCenters 的安全区顺序给出每圈的剩余耐久。 */
    public static int[] zoneStatusData(EntityBulletAngel angel) {
        if (angel == null) {
            return new int[] {-1};
        }
        long now = angel.m_9236_().m_46467_();
        java.util.List<SafeZone> zones = DUEL_ZONES.get(angel.m_20148_());
        Long refreshAt = ZONE_REFRESH_AT.get(angel.m_20148_());
        int count = zones == null ? 0 : Math.min(5, zones.size());
        int[] out = new int[1 + count];
        out[0] = refreshAt == null ? -1
                : (int) Math.max(0L, Math.min(60000L, refreshAt - now));
        // R1768：第 5 段次数盾给剩余耐久；第 6 段起时间保护圈——激活给剩余拍数，没激活给 -1
        boolean hitShield = angel.getPhase().index() == 5;
        for (int i = 0; i < count; i++) {
            SafeZone zone = zones.get(i);
            if (hitShield) {
                out[1 + i] = zone.dead ? 0 : Math.max(0, ZONE_HITS - zone.hits);
            } else {
                out[1 + i] = zone.absorbUntil > 0L && zone.absorbUntil > now
                        ? (int) Math.min(60000L, zone.absorbUntil - now)
                        : -1;
            }
        }
        return out;
    }


    private static final class SafeZone {
        double x;
        double y;
        double z;
        int hits;
        /** R1694：第 6 段起在刷新那一刻就记下到期时间，不再等玩家站进来。 */
        long absorbUntil;
        /** R1694：这一批是否按时间生效（第 6 段起），生效期间不看玩家站位。 */
        boolean timed;
        /** R1681：本拍已经吃满耐久，等下一拍统一删除（保证同一拍的后续伤害链路也吃掉）。 */
        boolean dead;
    }

    private static final java.util.Map<java.util.UUID, java.util.List<SafeZone>> DUEL_ZONES =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> ZONE_READY_AT = new java.util.HashMap<>();
    /** R1671：下一次整批换位重刷的时间。 */
    private static final java.util.Map<java.util.UUID, Long> ZONE_REFRESH_AT = new java.util.HashMap<>();
    /** 区域吃伤害的节流：同一玩家 1 秒最多算 1 次「戳」，免得一串连击瞬间破区。 */
    private static final java.util.Map<java.util.UUID, Long> ZONE_HIT_AT = new java.util.HashMap<>();

    /** R1668：换段时清掉上一段的风灵 / 安全区域（下一段重新计时随机刷新）。 */
    public static void onDuelPhase(EntityBulletAngel angel, int phase) {
        clearDuelMechanics(angel);
        if (angel == null || !duelProtectionFor(angel)
                || !(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        if (phase >= 6 && phase <= 8) {
            // R2065：切磋保护开启时，进入 6~8 段立刻把她的全部法术强制推入冷却（不再满额开场）。
            com.maidsmart.angel.AngelNativeSpells.forceAllOnCooldown(angel);
            int forced = com.maidsmart.combat.MaidSpellCastCompat.forceAngelSpellsOnCooldown(angel);
            com.maidsmart.tool.PromaidLog.log("切磋·法术",
                    com.maidsmart.tool.PromaidLog.nameOf(angel) + " 进入第 " + phase
                            + " 段：法术全部进入冷却（ISS 写入 " + forced + " 条）");
        }
        if (phase >= 4) {
            ORB_READY_AT.put(angel.m_20148_(), now + 200L);
        }
        if (phase >= 5) {
            ZONE_READY_AT.put(angel.m_20148_(), now + ZONE_READY_DELAY);
        }
        if (phase == 9) {
            // R1680：最后一段没有新仪式——只提醒用前面学到的机制
            Player p = nearestDuelPlayer(server, angel, angel.m_20185_(),
                    angel.m_20186_(), angel.m_20189_(), 64.0D);
            if (p != null) {
                p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.last_phase_hint"), true);
            }
        }
    }

    /** R1682：场上是否还残留切磋机制状态（非切磋分支只在这一刻做一次清理）。 */
    private static boolean hasDuelState(EntityBulletAngel angel) {
        java.util.UUID id = angel.m_20148_();
        return DUEL_ORBS.containsKey(id) || DUEL_ZONES.containsKey(id)
                || DUEL_RAINS.containsKey(id)
                || DUEL_RITES.containsKey(id)
                || DUEL_FINALE.containsKey(id) || DUEL_FROZEN.containsKey(id)
                || RAIN_WATER.containsKey(id);
    }

    /** R1685：战斗状态跟踪——战斗结束的那一拍立刻扫一遍残留风灵。 */
    private static final java.util.Set<java.util.UUID> SPIRIT_COMBAT =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** R1738：玩家法术召出来的风灵——天使的残留清理与倒戈计数都不碰它们。 */
    private static final java.util.Set<com.maidsmart.angel.AngelRegistry.WindSpirit>
            PLAYER_CAST_SPIRITS = java.util.Collections.newSetFromMap(
                    new java.util.IdentityHashMap<>());

    /** R1738：登记一只玩家法术召出的风灵。 */
    public static void markPlayerCastSpirit(com.maidsmart.angel.AngelRegistry.WindSpirit spirit) {
        if (spirit != null) {
            PLAYER_CAST_SPIRITS.add(spirit);
        }
    }

    /** R1738：注销一只玩家法术召出的风灵（风灵消散时调用）。 */
    public static void unmarkPlayerCastSpirit(com.maidsmart.angel.AngelRegistry.WindSpirit spirit) {
        if (spirit != null) {
            PLAYER_CAST_SPIRITS.remove(spirit);
        }
    }

    /** R1738：这只风灵是不是玩家法术召出来的。 */
    public static boolean isPlayerCastSpirit(net.minecraft.world.entity.Entity entity) {
        return entity != null && PLAYER_CAST_SPIRITS.contains(entity);
    }

    /** R1738：关服 / 换世界时清空登记表。 */
    public static void clearPlayerCastSpirits() {
        PLAYER_CAST_SPIRITS.clear();
        WILD_PINNED.clear();
        WILD_ORBS.clear();
        WILD_READY_AT.clear();
    }

    /**
     * R1685：把 128 格内**没有登记**的风灵全部收走。
     * 旧版本每拍重召/断线重连会留下孤儿实体：打一下就碎、也不提供任何机制，
     * 战斗结束后还会挂在场上清不掉。
     */
    public static void sweepOrphanSpirits(EntityBulletAngel angel) {
        if (angel == null
                || !(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        java.util.Set<com.maidsmart.angel.AngelRegistry.WindSpirit> tracked =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (java.util.List<DuelOrb> orbs : DUEL_ORBS.values()) {
            for (DuelOrb orb : orbs) {
                if (orb.body != null) {
                    tracked.add(orb.body);
                }
            }
        }
        for (java.util.List<DuelOrb> orbs : WILD_ORBS.values()) {
            for (DuelOrb orb : orbs) {
                if (orb.body != null) {
                    tracked.add(orb.body);
                }
            }
        }
        int removed = 0;
        for (com.maidsmart.angel.AngelRegistry.WindSpirit spirit
                : server.m_45976_(com.maidsmart.angel.AngelRegistry.WindSpirit.class,
                        angel.m_20191_().m_82400_(128.0D))) {
            if (!tracked.contains(spirit) && !isPlayerCastSpirit(spirit)) {
                spirit.m_146870_();
                removed++;
            }
        }
        if (removed > 0) {
            com.maidsmart.tool.PromaidLog.log("切磋机制", "清理残留风灵 ×" + removed);
        }
    }

    /** R1686：同一轮只剩一只已启动的风灵，其余（含没登记的残留）一律收走。 */
    private static void dismissStraySpirits(net.minecraft.server.level.ServerLevel server,
                                            com.maidsmart.angel.AngelRegistry.WindSpirit keep) {
        if (keep == null) {
            return;
        }
        int removed = 0;
        for (com.maidsmart.angel.AngelRegistry.WindSpirit spirit
                : server.m_45976_(com.maidsmart.angel.AngelRegistry.WindSpirit.class,
                        keep.m_20191_().m_82400_(64.0D))) {
            if (spirit != keep && !isPlayerCastSpirit(spirit)) {
                spirit.m_146870_();
                removed++;
            }
        }
        if (removed > 0) {
            com.maidsmart.tool.PromaidLog.log("切磋机制", "启动后清理其余风灵 ×" + removed);
        }
    }

    /** R1668：每拍推进风灵（第 4 段起）与安全区域（第 5 段），切磋保护下。 */
    public static void tickDuelMechanics(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        // R1685：残留风灵清理——战斗结束的下一拍立刻清；战斗中每 5 秒补扫一次
        if (angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel sweepServer) {
            if (angel.getPhase().combat()) {
                SPIRIT_COMBAT.add(angel.m_20148_());
                if (sweepServer.m_46467_() % 100L == 0L) {
                    sweepOrphanSpirits(angel);
                }
            } else if (SPIRIT_COMBAT.remove(angel.m_20148_())) {
                sweepOrphanSpirits(angel);
            }
        }
        // R1671：受潮——碰水就一直续（药水箭在弹体命中事件里另外挂）；
        // R1765：不再因下雨受潮——只认真正的水
        // R1677：受潮只在切磋里成立，非切磋不挂
        if (duelProtectionFor(angel) && angel.m_20069_()) {
            boolean wasWet = angel.isWet();
            angel.markWet();
            if (!wasWet && angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server) {
                Player p = nearestDuelPlayer(server, angel, angel.m_20185_(),
                        angel.m_20186_(), angel.m_20189_(), 48.0D);
                if (p != null) {
                    p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                            "hint.maid_smart.angel.wet"), true);
                }
            }
        }
        // R1679：非切磋她也会召风灵（立刻苏醒追敌方生物）；战斗一结束就收走
        if (!angel.getPhase().combat() || angel.isDying() || angel.isFarewell()) {
            clearDuelMechanics(angel);
            return;
        }
        if (!duelProtectionFor(angel)) {
            // R1682：非切磋分支只推进野风灵，清一次残留的切磋机制后直接返回。
            // 不能每拍都调 clearDuelMechanics——它内部的 clearWildOrbs 会把风灵的
            // 240 拍冷却一起删掉，于是每拍「召唤 → 立刻收走」。客户端收到满屏
            // 生成/移除包，看起来就是一具停在原地的风灵（假死）。
            if (hasDuelState(angel)) {
                clearDuelMechanics(angel);
            }
            // R1716：风灵的登场段位也与切磋对齐——第 4 段起才有
            if (angel.getPhase().index() < 4) {
                clearWildOrbs(angel);
                return;
            }
            tickWildOrbs(angel);
            return;
        }
        // R1697 / R1821：索敌范围内女仆饰品超 7 件、或有无敌单位 → 每场各说一次
        if (angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel mockServer
                && mockServer.m_46467_() % 40L == 0L) {
            maybeMockDuelHoard(angel, mockServer);
        }
        if (angel.isReviving() || angel.getPhase().index() < 4) {
            clearDuelMechanics(angel);
            return;
        }
        tickDuelOrbs(angel);
        int phase = angel.getPhase().index();
        // R1677：第 5 段往后机制累加——第 5 段的区域、第 6 段的雨幕、第 7 段的风柱都会一直留着
        if (phase >= 5) {
            tickDuelZones(angel);
        }
        if (phase >= 6) {
            tickDuelRains(angel);
        }
        if (phase >= 8) {
            // R1713：百器共鸣的夺器浮游物（场上飘展示件，右键抓取）
            angel.tickStealOrbs();
        }
        if (phase == 9) {
            // R1779：最后一段 = 单一 72 秒倒计时（不扣血）+ 三处随机圣火
            tickUnityFinale(angel);
            tickUnityFreeze(angel);
            tickUnityBless(angel);
            // R1710：最后一阶段给场上的玩家加速
            tickDuelFinalSpeed(angel);
        }
    }

    public static void clearDuelMechanics(EntityBulletAngel angel) {
        clearDuelMechanics(angel, false);
    }

    /** R1821：切磋开始/结束时清空「已吐槽」标记——换段、复活、清机制都不再重置。 */
    public static void resetDuelMocks(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        TRINKET_MOCKED.remove(angel.m_20148_());
        INVINCIBLE_MOCKED.remove(angel.m_20148_());
        // 一世界一只天使；收场时连同本场锁定的无敌单位一起释放
        DUEL_INVINCIBLE.clear();
    }

    /**
     * R1695：keepUnity = true 时保留第 9 段的「归一衰减」——风灵命中只清机制，
     * 不能顺手把她的生命上限还原（旧版命中一次就把上限补回原值）。
     */
    private static void clearDuelMechanics(EntityBulletAngel angel, boolean keepUnity) {
        if (angel == null) {
            return;
        }
        java.util.List<DuelOrb> orbs = DUEL_ORBS.remove(angel.m_20148_());
        if (orbs != null) {
            for (DuelOrb orb : orbs) {
                if (orb.body != null) {
                    orb.body.m_146870_();
                }
            }
        }
        DUEL_ZONES.remove(angel.m_20148_());
        DUEL_RAINS.remove(angel.m_20148_());
        RAIN_REFRESH_AT.remove(angel.m_20148_());
        RAIN_WHO.remove(angel.m_20148_());
        RAIN_SINCE.remove(angel.m_20148_());
        net.minecraft.core.BlockPos leftWater = RAIN_WATER.remove(angel.m_20148_());
        RAIN_WATER_UNTIL.remove(angel.m_20148_());
        if (leftWater != null
                && angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel leftServer
                && isWater(leftServer.m_8055_(leftWater))) {
            net.minecraft.world.level.block.state.BlockState air = blockState("air");
            if (air != null) {
                leftServer.m_7731_(leftWater, air, 3);
            }
        }
        DUEL_RITES.remove(angel.m_20148_());
        UNITY_BLESS_AT.remove(angel.m_20148_());
        if (!keepUnity) {
            clearUnityFinale(angel);
        }
        clearWildOrbs(angel);
        releaseDuelSide(angel);
        ORB_READY_AT.remove(angel.m_20148_());
        ORB_ROUND_AT.remove(angel.m_20148_());
        angel.clearStealOrbs(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel stealServer
                ? stealServer : null);
        ZONE_READY_AT.remove(angel.m_20148_());
        ZONE_REFRESH_AT.remove(angel.m_20148_());
    }

    /**
     * R1668：有东西打中风灵时调用。风灵不吃伤害，只记次数；玩家打够 3 下就倒戈。
     * R1670：一个倒戈，其余风灵当场全部消失。
     * @return true = 命中的确实是风灵（调用方要取消这次攻击）
     */
    public static boolean hitDuelOrb(net.minecraft.world.entity.Entity hit,
                                     net.minecraft.world.entity.Entity attacker) {
        if (!(hit instanceof com.maidsmart.angel.AngelRegistry.WindSpirit stand)) {
            return false;
        }
        for (java.util.Map.Entry<java.util.UUID, java.util.List<DuelOrb>> entry
                : DUEL_ORBS.entrySet()) {
            java.util.List<DuelOrb> orbs = entry.getValue();
            for (DuelOrb orb : orbs) {
                if (orb.body != stand) {
                    continue;
                }
                if (orb.state != 0 || !(attacker instanceof Player player)) {
                    return true;
                }
                net.minecraft.server.level.ServerLevel server =
                        (net.minecraft.server.level.ServerLevel) stand.m_9236_();
                if (!(server.m_8791_(entry.getKey()) instanceof EntityBulletAngel angel)
                        || !angel.guardsInDuel(player)) {
                    return true;
                }
                // R1683：同一拍同一个人只记一次——近战事件、hurt、弹体事件可能同时到
                if (orbHitThrottled(orb, player, server.m_46467_())) {
                    return true;
                }
                orb.hits++;
                server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123797_,
                        stand.m_20185_(), stand.m_20186_() + 0.8D, stand.m_20189_(), 8,
                        0.3D, 0.3D, 0.3D, 0.05D);
                // 被攻击方向推开一点：打中了要有看得见的反应
                double ax = stand.m_20185_() - attacker.m_20185_();
                double az = stand.m_20189_() - attacker.m_20189_();
                double al = Math.sqrt(ax * ax + az * az);
                if (al > 1.0E-3D) {
                    stand.m_6034_(stand.m_20185_() + ax / al * 0.3D, stand.m_20186_(),
                            stand.m_20189_() + az / al * 0.3D);
                }
                if (orb.hits >= ORB_HITS_TO_TURN) {
                    orb.state = 1;
                    orb.wakeUntil = server.m_46467_() + 40L;
                    orb.body.setSpiritState(1); // R1672：播苏醒动画
                    // R1670：一个被激活 → 其余风灵当场消失
                    for (DuelOrb other : orbs) {
                        if (other != orb && other.body != null) {
                            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123796_,
                                    other.body.m_20185_(), other.body.m_20186_() + 0.6D,
                                    other.body.m_20189_(), 12, 0.4D, 0.4D, 0.4D, 0.03D);
                            other.body.m_146870_();
                        }
                    }
                    orbs.clear();
                    orbs.add(orb);
                    player.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                            "hint.maid_smart.angel.orb_turn"), true);
                    com.maidsmart.tool.PromaidLog.log("切磋机制", "风灵倒戈 → 其余全部消失");
                } else {
                    player.m_5661_(net.minecraft.network.chat.Component.m_237110_(
                            "hint.maid_smart.angel.orb_hit_count",
                            ORB_HITS_TO_TURN - orb.hits), true);
                }
                return true;
            }
        }
        return false;
    }

    /** R1683：同一拍同一个人只算一次（近战事件 / hurt / 弹体事件会重复触发）。 */
    private static boolean orbHitThrottled(DuelOrb orb, Player player, long now) {
        if (orb.lastHitTick == now && player.m_20148_().equals(orb.lastHitWho)) {
            return true;
        }
        orb.lastHitTick = now;
        orb.lastHitWho = player.m_20148_();
        return false;
    }

    /**
     * R1683：风灵被玩家打中——近战、弓弩、枪械子弹都算（都经过实体 {@code hurt}）。
     * 切磋里计入倒戈次数；非切磋的野风灵打 3 下直接驱散，不再无敌挂在场上清不动。
     * 非玩家来源的伤害仍然被 {@code WindSpirit#hurt} 直接吞掉。
     */
    public static void playerHitSpirit(net.minecraft.world.entity.Entity hit, Player player) {
        if (!(hit instanceof com.maidsmart.angel.AngelRegistry.WindSpirit stand)
                || player == null
                || !(stand.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        if (isPlayerCastSpirit(stand)) {
            return; // R1738：玩家自己法术召的风灵不参与倒戈 / 驱散计数
        }
        if (hitDuelOrb(stand, player)) {
            return;
        }
        long now = server.m_46467_();
        java.util.UUID key = null;
        java.util.List<DuelOrb> owner = null;
        DuelOrb orb = null;
        for (java.util.Map.Entry<java.util.UUID, java.util.List<DuelOrb>> entry
                : WILD_ORBS.entrySet()) {
            for (DuelOrb candidate : entry.getValue()) {
                if (candidate.body == stand) {
                    key = entry.getKey();
                    owner = entry.getValue();
                    orb = candidate;
                    break;
                }
            }
            if (orb != null) {
                break;
            }
        }
        if (orb == null) {
            // 没有登记的残留风灵：直接收掉，避免无敌实体留场
            stand.m_146870_();
            return;
        }
        if (orbHitThrottled(orb, player, now)) {
            return;
        }
        orb.hits++;
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123797_,
                stand.m_20185_(), stand.m_20186_() + 0.8D, stand.m_20189_(), 8,
                0.3D, 0.3D, 0.3D, 0.05D);
        if (orb.hits < ORB_HITS_TO_TURN) {
            player.m_5661_(net.minecraft.network.chat.Component.m_237110_(
                    "hint.maid_smart.angel.wild_orb_hit", ORB_HITS_TO_TURN - orb.hits), true);
            return;
        }
        stand.m_146870_();
        if (owner != null) {
            owner.remove(orb);
            if (owner.isEmpty()) {
                WILD_ORBS.remove(key);
            }
        }
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123796_,
                stand.m_20185_(), stand.m_20186_() + 0.6D, stand.m_20189_(), 16,
                0.4D, 0.4D, 0.4D, 0.03D);
        player.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                "hint.maid_smart.angel.wild_orb_clear"), true);
        com.maidsmart.tool.PromaidLog.log("切磋机制", "野风灵被玩家驱散");
    }

    /**
     * R1669：风灵的命中计数入口（近战 / 弓箭 / 投掷物）。
     * R1683：枪械子弹也经过实体 hurt 计入（见 {@link #playerHitSpirit}），同一拍会去重。
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onDuelOrbAttack(
            net.minecraftforge.event.entity.player.AttackEntityEvent event) {
        if (hitDuelOrb(event.getTarget(), event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onDuelOrbProjectile(
            net.minecraftforge.event.entity.ProjectileImpactEvent event) {
        if (event.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult hit) {
            net.minecraft.world.entity.Entity projectile = event.getProjectile();
            // R1676：受潮改在弹体命中这一层判——切磋里伤害事件可能先被取消，
            // 原来挂在 LivingDamageEvent 上的药水箭判定经常根本轮不到
            wetFromProjectile(hit.m_82443_(), projectile);
            // R1679：风灵的唤醒只认弓弩/投掷物这类玩家攻击，枪械子弹不算
            if (projectile instanceof net.minecraft.world.entity.projectile.AbstractArrow
                    || projectile instanceof net.minecraft.world.entity.projectile.Snowball
                    || projectile instanceof net.minecraft.world.entity.projectile.ThrownPotion) {
                hitDuelOrb(hit.m_82443_(), event.getProjectile().m_19749_());
            }
        }
    }

    /** R1676：药水箭 / 水瓶砸中她 → 受潮 20 秒（不开枪、不扔 TNT）。 */
    private static void wetFromProjectile(net.minecraft.world.entity.Entity hit,
                                          net.minecraft.world.entity.Entity projectile) {
        try {
            if (!(hit instanceof EntityBulletAngel angel) || angel.m_9236_().f_46443_
                    || !duelProtectionFor(angel)) {
                return;
            }
            boolean wet = false;
            if (projectile instanceof net.minecraft.world.entity.projectile.Arrow arrow) {
                wet = arrow.m_36889_() > 0;
            } else if (projectile instanceof net.minecraft.world.entity.projectile.ThrownPotion) {
                // R1676：被任何药水瓶砸中都算沾水（药水箭走上面那条）
                wet = true;
            }
            if (!wet) {
                return;
            }
            boolean was = angel.isWet();
            angel.markWet();
            if (!was && angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server) {
                Player p = nearestDuelPlayer(server, angel, angel.m_20185_(),
                        angel.m_20186_(), angel.m_20189_(), 48.0D);
                if (p != null) {
                    p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                            "hint.maid_smart.angel.wet"), true);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.wetFromProjectile", t);
        }
    }

    private static void tickDuelOrbs(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        java.util.List<DuelOrb> orbs = DUEL_ORBS.get(angel.m_20148_());
        if (orbs != null) {
            // R1686：掉出列表的风灵也要真的收走（旧版只从列表里删，实体留在原地僵住）
            orbs.removeIf(o -> {
                if (o.body == null) {
                    return true;
                }
                if (!o.body.m_6084_()) {
                    o.body.m_146870_();
                    return true;
                }
                return false;
            });
            if (orbs.isEmpty()) {
                DUEL_ORBS.remove(angel.m_20148_());
                orbs = null;
            }
        }
        if (orbs == null) {
            if (now < ORB_READY_AT.getOrDefault(angel.m_20148_(), 0L)) {
                return;
            }
            // R1686：重新布风灵前先把上一轮漏下的全部收走
            sweepOrphanSpirits(angel);
            orbs = spawnDuelOrbs(angel, server, now);
            DUEL_ORBS.put(angel.m_20148_(), orbs);
            ORB_ROUND_AT.put(angel.m_20148_(), now + orbRoundTicks(angel));
        } else if (now >= ORB_ROUND_AT.getOrDefault(angel.m_20148_(), now + orbRoundTicks(angel))
                && !anyOrbTurned(orbs)) {
            // R1694：每 20 秒换一轮——不管玩家打没打，上一轮没苏醒的整批收走再刷新的；
            // 已经苏醒/正在追她的那一只留着，换轮不再打扰它。
            for (DuelOrb orb : orbs) {
                if (orb.body != null) {
                    orb.body.m_146870_();
                }
            }
            orbs.clear();
            orbs.addAll(spawnDuelOrbs(angel, server, now));
            ORB_ROUND_AT.put(angel.m_20148_(), now + orbRoundTicks(angel));
            com.maidsmart.tool.PromaidLog.log("切磋机制", "风灵换轮（未苏醒的整批收走）");
        }
        DuelOrb turned = null;
        for (DuelOrb orb : orbs) {
            if (orb.state == 1 && now >= orb.wakeUntil) {
                orb.state = 2;
                orb.body.setSpiritState(2); // 苏醒播完 → 追击
            }
            if (orb.state != 0) {
                turned = orb;
                break;
            }
        }
        if (turned != null) {
            // R1686：一只启动后，同一轮其余风灵（含没登记的）全部收走，不再僵在原地
            dismissStraySpirits(server, turned.body);
        }
        if (turned == null || turned.state == 1) {
            for (DuelOrb orb : orbs) {
                tickOrbDrift(angel, orb, server, now);
                tickOrbHostile(angel, orb, server, now);
            }
            return;
        }
        // 倒戈：追着天使跑
        double dx = angel.m_20185_() - turned.body.m_20185_();
        double dy = angel.m_20186_() + angel.m_20206_() * 0.5D - turned.body.m_20186_();
        double dz = angel.m_20189_() - turned.body.m_20189_();
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (d > 3.0D) {
            // R1676：与 Neo 树对齐——追击速度沿用 2.4 格/拍
            double step = Math.min(d, 2.4D);
            turned.body.m_6034_(turned.body.m_20185_() + dx / d * step,
                    turned.body.m_20186_() + dy / d * step,
                    turned.body.m_20189_() + dz / d * step);
            // R1676：追击时面朝天使（模型按身体朝向转）
            float yaw = (float) (Math.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
            turned.body.m_146922_(yaw);
            turned.body.m_5618_(yaw);
            turned.body.m_5616_(yaw);
            return;
        }
        // R1695：保留归一衰减——风灵命中不能把第 9 段已经压下去的生命上限补回来。
        clearDuelMechanics(angel, true);
        ORB_READY_AT.put(angel.m_20148_(), now + 100L + 600L);
        angel.beginWindOrbStun();
        // R1679：风灵撞上她 → 一记强制伤害（不只是定身）
        angel.m_6469_(angel.m_269291_().m_269425_(), AngelTuning.orbSelfDamage());
        // R1676：命中天使 → 蓝色烟花特效（烟花 + 灵魂火 + 末地烛）
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123815_,
                angel.m_20185_(), angel.m_20186_() + 1.0D, angel.m_20189_(), 70,
                0.9D, 0.7D, 0.9D, 0.16D);
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123745_,
                angel.m_20185_(), angel.m_20186_() + 0.9D, angel.m_20189_(), 40,
                0.7D, 0.6D, 0.7D, 0.06D);
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123810_,
                angel.m_20185_(), angel.m_20186_() + 1.2D, angel.m_20189_(), 24,
                0.5D, 0.5D, 0.5D, 0.05D);
        Player p = nearestDuelPlayer(server, angel,
                angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 32.0D);
        if (p != null) {
            p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                    "hint.maid_smart.angel.orb_hit"), true);
        }
        com.maidsmart.tool.PromaidLog.log("切磋机制", "风灵命中 → 天使坐下 10 秒");
    }

    /** R1694：这一轮里是否已经有风灵被唤醒（苏醒/追击）——有就不换轮。 */
    private static boolean anyOrbTurned(java.util.List<DuelOrb> orbs) {
        for (DuelOrb orb : orbs) {
            if (orb.state != 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * R1694：未苏醒的风灵不再钉死在出生点——被挑中的那几只朝挑战者缓慢飘过来，
     * 靠近到 4 格就停住，继续等玩家打醒。
     */
    private static void tickOrbDrift(EntityBulletAngel angel, DuelOrb orb,
                                     net.minecraft.server.level.ServerLevel server, long now) {
        if (!orb.drift || orb.state != 0 || orb.body == null || !orb.body.m_6084_()) {
            return;
        }
        Player p = nearestDuelPlayer(server, angel, orb.body.m_20185_(),
                orb.body.m_20186_(), orb.body.m_20189_(), 32.0D);
        if (p == null) {
            return;
        }
        double dx = p.m_20185_() - orb.body.m_20185_();
        double dz = p.m_20189_() - orb.body.m_20189_();
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d <= ORB_DRIFT_STOP || d < 1.0E-3D) {
            return;
        }
        double step = Math.min(d - ORB_DRIFT_STOP, ORB_DRIFT_SPEED);
        double nx = orb.body.m_20185_() + dx / d * step;
        double nz = orb.body.m_20189_() + dz / d * step;
        double ny = server.m_6924_(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                net.minecraft.util.Mth.m_14107_(nx), net.minecraft.util.Mth.m_14107_(nz)) + 2.0D;
        orb.body.m_6034_(nx, orb.body.m_20186_(), nz);
        // 浮动基准跟着地形走，免得飘到坡上时还按出生点的高度浮
        orb.body.setBobBase(ny);
        float yaw = (float) (Math.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
        orb.body.m_146922_(yaw);
        orb.body.m_5618_(yaw);
        orb.body.m_5616_(yaw);
    }

    /** 敌对风灵：持续冒白烟 + 贴身吃 3 点魔法伤害并击退（每人 1 秒一次）。 */
    private static void tickOrbHostile(EntityBulletAngel angel, DuelOrb orb,
                                       net.minecraft.server.level.ServerLevel server, long now) {
        if (orb.body == null || !orb.body.m_6084_()) {
            return;
        }
        for (Player p : server.m_45976_(Player.class,
                orb.body.m_20191_().m_82400_(1.6D))) {
            if (!p.m_6084_() || !angel.guardsInDuel(p)) {
                continue;
            }
            if (now - ORB_CONTACT_AT.getOrDefault(p.m_20148_(), 0L) < 20L) {
                continue;
            }
            ORB_CONTACT_AT.put(p.m_20148_(), now);
            // R1734：风灵这一口必须归因到她。旧版用的是无主的 magic 伤害源，两个后果：
            // ① 死亡信息只剩「被魔法杀死了」，玩家看不出是谁打的；
            // ② 1 血留手闸门靠 attributedAngel(来源) 认人，无主伤害绕过闸门——
            //    已经被留手到 1 血的玩家被风灵蹭一下就是真死，而不是判负。
            p.m_6469_(p.m_269291_().m_269104_(orb.body, angel),
                    AngelTuning.skill(AngelTuning.orbDamage()));
            p.m_147240_(0.6D, orb.body.m_20185_() - p.m_20185_(),
                    orb.body.m_20189_() - p.m_20189_());
        }
    }

    /** R1694：一次刷 3~5 个风灵，在她周围 12~20 格内随机撒点（只保证彼此不挤在一起）。 */
    private static java.util.List<DuelOrb> spawnDuelOrbs(EntityBulletAngel angel,
                                                         net.minecraft.server.level.ServerLevel server,
                                                         long now) {
        int count = (angel.getPhase().index() >= LAST_PHASE ? ORB_EXTRA_FINAL : 0)
                + ORB_MIN + server.f_46441_.m_188503_(ORB_MAX - ORB_MIN + 1);
        java.util.List<DuelOrb> list = new java.util.ArrayList<>();
        double[] xs = new double[count];
        double[] zs = new double[count];
        for (int i = 0; i < count; i++) {
            // R1694：全场随机，掷 12 次总有一个离前面几只够远的落点
            double x = angel.m_20185_();
            double z = angel.m_20189_();
            for (int attempt = 0; attempt < 12; attempt++) {
                double a = server.f_46441_.m_188500_() * Math.PI * 2.0D;
                double r = 12.0D + server.f_46441_.m_188500_() * 8.0D;
                x = angel.m_20185_() + Math.cos(a) * r;
                z = angel.m_20189_() + Math.sin(a) * r;
                boolean far = true;
                for (int j = 0; j < i; j++) {
                    double ddx = x - xs[j];
                    double ddz = z - zs[j];
                    if (ddx * ddx + ddz * ddz < 16.0D) {
                        far = false;
                        break;
                    }
                }
                if (far) {
                    break;
                }
            }
            xs[i] = x;
            zs[i] = z;
            list.add(spawnDuelOrb(angel, server, x, z));
        }
        Player p = nearestDuelPlayer(server, angel,
                angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 32.0D);
        if (p != null) {
            p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                    "hint.maid_smart.angel.orb_spawn"), true);
        }
        com.maidsmart.tool.PromaidLog.log("切磋机制", "风灵刷新 ×" + count + "（随机撒点）");
        return list;
    }

    private static DuelOrb spawnDuelOrb(EntityBulletAngel angel,
                                        net.minecraft.server.level.ServerLevel server,
                                        double x, double z) {
        double y = server.m_6924_(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                net.minecraft.util.Mth.m_14107_(x), net.minecraft.util.Mth.m_14107_(z)) + 2.0D;
        DuelOrb orb = new DuelOrb();
        // R1672：换成带专属模型的风灵实体（沉睡 / 苏醒 / 追击三段动画）
        orb.body = new com.maidsmart.angel.AngelRegistry.WindSpirit(server, x, y, z);
        orb.body.setSpiritState(0);
        // R1715：把本轮存活时长写进同步字段——客户端的渐隐正好在换轮那一刻透明
        orb.body.setFadeTicks((int) orbRoundTicks(angel));
        // R1694：随机挑一半朝玩家缓慢飘，另一半留在原地等打
        orb.drift = server.f_46441_.m_188501_() < 0.5F;
        server.m_7967_(orb.body);
        return orb;
    }

    // ---------------- R1670：第 5 段安全区域 ----------------


    /** R1710：切磋最后一阶段（第 9 段 + 切磋保护生效）——风灵 / 安全区加码、玩家加速。 */
    private static boolean finalDuelPhase(EntityBulletAngel angel) {
        return angel != null && angel.getPhase().index() == 9 && duelProtectionFor(angel);
    }

    private static int zoneTargetCount(EntityBulletAngel angel) {
        return ZONE_COUNT + (finalDuelPhase(angel) ? ZONE_EXTRA_FINAL : 0);
    }

    private static long zoneRefreshTicks(EntityBulletAngel angel) {
        return finalDuelPhase(angel) ? ZONE_REFRESH_FINAL : ZONE_REFRESH;
    }

    private static long orbRoundTicks(EntityBulletAngel angel) {
        return angel.getPhase().index() >= LAST_PHASE ? ORB_ROUND_FINAL : ORB_ROUND;
    }

    /** R1710：场上的玩家在这一段拿到速度 II——20 拍续一次，离开这段 3 秒后自然到期。 */
    private static void tickDuelFinalSpeed(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server) || !finalDuelPhase(angel)) {
            return;
        }
        if (server.m_46467_() % 20L != 0L) {
            return;
        }
        for (Player p : server.m_45976_(Player.class, angel.m_20191_().m_82400_(64.0D))) {
            if (!p.m_6084_() || p.m_5833_()) {
                continue;
            }
            p.m_7292_(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.f_19596_, 60, 1, false, false, true));
        }
    }

    /** 每拍维持区域表现（光环 + 光柱），并把她扔进区域的 TNT 弹回去。 */
    private static void tickDuelZones(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        java.util.List<SafeZone> zones = DUEL_ZONES.get(angel.m_20148_());
        if (zones == null) {
            Long readyAt = ZONE_READY_AT.get(angel.m_20148_());
            // R1676：复活/换段后可能丢了待刷计时——第 5 段在场就补一次，避免再也不刷
            if (readyAt == null) {
                readyAt = now + 40L;
                ZONE_READY_AT.put(angel.m_20148_(), readyAt);
            }
            if (now < readyAt) {
                return;
            }
            // R1710：最后一阶段一次多刷两处
            zones = spawnDuelZones(angel, server, zoneTargetCount(angel));
            DUEL_ZONES.put(angel.m_20148_(), zones);
            ZONE_REFRESH_AT.put(angel.m_20148_(), now + zoneRefreshTicks(angel));
        } else if (now >= ZONE_REFRESH_AT.getOrDefault(angel.m_20148_(), now)) {
            // R1671/R1676：整批换位置重刷（计时丢了也照刷）
            // R1710：已经激活（还在 10 秒保护期）的区域不换位——由它自己的到期接管，
            // 这里只把缺口补到本段应有的数量。
            int target = zoneTargetCount(angel);
            java.util.List<SafeZone> kept = new java.util.ArrayList<>();
            double oldX = zones.isEmpty() ? 0.0D : zones.get(0).x;
            double oldZ = zones.isEmpty() ? 0.0D : zones.get(0).z;
            for (SafeZone zone : zones) {
                if (kept.size() >= target) {
                    break;
                }
                if (zone.timed && !zone.dead && now < zone.absorbUntil) {
                    kept.add(zone);
                }
            }
            int keptCount = kept.size();
            zones.clear();
            zones.addAll(kept);
            if (keptCount < target) {
                zones.addAll(spawnDuelZones(angel, server, target - keptCount));
            }
            ZONE_REFRESH_AT.put(angel.m_20148_(), now + zoneRefreshTicks(angel));
            com.maidsmart.tool.PromaidLog.log("切磋机制", "安全区域刷新（保留已激活 "
                    + keptCount + " / 新 " + (target - keptCount) + "，旧 "
                    + String.format(java.util.Locale.ROOT, "%.0f/%.0f", oldX, oldZ) + "）");
        }
        // R1681：失效的区域直接删（时间到 / 吃满耐久），不再留在地上
        // R1694：第 6 段起 10 秒一到自己消失，不看玩家有没有站在里面
        boolean timedExpired = false;
        for (java.util.Iterator<SafeZone> it = zones.iterator(); it.hasNext(); ) {
            SafeZone zone = it.next();
            if (zone.dead || (zone.absorbUntil > 0L && now >= zone.absorbUntil)) {
                if (zone.timed) {
                    timedExpired = true;
                }
                it.remove();
            }
        }
        if (timedExpired && zones.isEmpty()) {
            Player p = nearestDuelPlayer(server, angel,
                    angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 48.0D);
            if (p != null) {
                p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.zone_timed_end"), true);
            }
            com.maidsmart.tool.PromaidLog.log("切磋机制", "安全区域 10 秒到期（自动消失）");
        }
        for (SafeZone zone : zones) {
            if (now % 2L == 0L) {
                drawZoneRing(server, zone, now);
            }
            bounceZoneTnt(angel, zone, server);
        }
        // R1684：安全区内重生锚/水晶的爆炸冲量大幅衰减（上冲尤其）
        dampZoneLaunch(server, zones, now);
    }

    /** R1684：安全区里爆炸级上冲的封顶值（普通跳跃 0.42 不受影响）。 */
    private static final double ZONE_MAX_LAUNCH = 0.45D;

    /**
     * R1684：爆炸速度是直接写进 motion 的，不走 LivingKnockBackEvent，所以在这里按速度收口。
     * 站在生效安全区里、竖直速度超过普通跳跃时：横向压到 30%，上冲压到封顶值的 40%。
     */
    private static void dampZoneLaunch(ServerLevel server, java.util.List<SafeZone> zones, long now) {
        if (zones.isEmpty()) {
            return;
        }
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (SafeZone zone : zones) {
            minX = Math.min(minX, zone.x);
            maxX = Math.max(maxX, zone.x);
            minY = Math.min(minY, zone.y);
            maxY = Math.max(maxY, zone.y);
            minZ = Math.min(minZ, zone.z);
            maxZ = Math.max(maxZ, zone.z);
        }
        for (Player p : server.m_45976_(Player.class,
                new net.minecraft.world.phys.AABB(minX - ZONE_RADIUS, minY - 4.0D,
                        minZ - ZONE_RADIUS, maxX + ZONE_RADIUS, maxY + 6.0D,
                        maxZ + ZONE_RADIUS))) {
            if (!p.m_6084_() || !inZoneList(p, zones, now)) {
                continue;
            }
            net.minecraft.world.phys.Vec3 mv = p.m_20184_();
            // 上冲超过普通跳跃，或横向被炸出正常移动速度（>0.9 格/拍）→ 都压下来
            if (mv.f_82480_ <= ZONE_MAX_LAUNCH
                    && mv.f_82479_ * mv.f_82479_ + mv.f_82481_ * mv.f_82481_ <= 0.81D) {
                continue;
            }
            p.m_20334_(mv.f_82479_ * 0.3D, ZONE_MAX_LAUNCH * 0.4D, mv.f_82481_ * 0.3D);
            if (p instanceof net.minecraft.server.level.ServerPlayer sp) {
                sp.f_8906_.m_9829_(new net.minecraft.network.protocol.game
                        .ClientboundSetEntityMotionPacket(sp));
            }
        }
    }

    /** R1684：玩家是否处在这批仍生效的安全区保护里。 */
    private static boolean inZoneList(Player player, java.util.List<SafeZone> zones, long now) {
        for (SafeZone zone : zones) {
            if (zone.dead) {
                continue;
            }
            double dx = player.m_20185_() - zone.x;
            double dz = player.m_20189_() - zone.z;
            double dy = player.m_20186_() - zone.y;
            if (dx * dx + dz * dz > ZONE_RADIUS * ZONE_RADIUS || dy < -2.5D || dy > 4.0D) {
                continue;
            }
            // R1767 / R1823：时间保护圈站进来就起 10 秒计时；次数盾看剩余耐久
            if (zone.timed) {
                if (zone.absorbUntil == 0L) {
                    zone.absorbUntil = now + ZONE_LIFE;
                }
                if (now < zone.absorbUntil) {
                    return true;
                }
                continue;
            }
            if (zone.hits < ZONE_HITS) {
                return true;
            }
        }
        return false;
    }

    /** R1670：场上随机出现 3 处安全区域（地面 +1，围绕她在 6~14 格）。 */
    private static java.util.List<SafeZone> spawnDuelZones(EntityBulletAngel angel,
                                                           net.minecraft.server.level.ServerLevel server, int count) {
        java.util.List<SafeZone> list = new java.util.ArrayList<>();
        double base = server.f_46441_.m_188500_() * Math.PI * 2.0D;
        long now = server.m_46467_();
        // R1766：保护区一律站位生效——不再「刷出来就开始 10 秒倒计时」
        for (int i = 0; i < count; i++) {
            // R1671：固定 120° 均分只加小幅抖动，三个区域必然分开
            double a = 0.0D;
            double r = 0.0D;
            double x = 0.0D;
            double z = 0.0D;
            // R1695：圈变大、离她更远，还要跟雨幕圈拉开距离——掷 16 次挑个够远的落点
            for (int tries = 0; tries < 16; tries++) {
                a = base + Math.PI * 2.0D * i / count
                        + (server.f_46441_.m_188500_() - 0.5D) * 0.35D;
                r = 14.0D + Math.min(i, 2) * 3.0D + server.f_46441_.m_188500_() * 3.0D;
                x = angel.m_20185_() + Math.cos(a) * r;
                z = angel.m_20189_() + Math.sin(a) * r;
                if (farFromRains(angel, x, z, ZONE_RAIN_GAP)) {
                    break;
                }
            }
            double y = server.m_6924_(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                    net.minecraft.util.Mth.m_14107_(x), net.minecraft.util.Mth.m_14107_(z)) + 1.0D;
            SafeZone zone = new SafeZone();
            zone.x = x;
            zone.y = y;
            zone.z = z;
            // R1767：第 6 段起是时间保护圈——玩家第一次站进来才开始 10 秒计时，不扣耐久
            zone.timed = angel.getPhase().index() >= 6;
            list.add(zone);
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123748_,
                    x, y + 1.0D, z, 30, 1.0D, 1.0D, 1.0D, 0.02D);
        }
        Player p = nearestDuelPlayer(server, angel,
                angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 32.0D);
        if (p != null) {
            // R1767：第 5 段是次数盾；第 6 段起是时间保护圈——提示分开
            p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                    angel.getPhase().index() == 5
                            ? "hint.maid_smart.angel.zone_spawn"
                            : "hint.maid_smart.angel.zone_spawn_time"), true);
        }
        com.maidsmart.tool.PromaidLog.log("切磋机制", "安全区域刷新 ×" + count + "（"
                + (zoneRefreshTicks(angel) / 20L) + " 秒后换位）");
        return list;
    }

    /** R1710/R1828：已激活（还在 10 秒保护期）的区域用青色尘粒子——不再用金黄，避免和龙卷风混淆。 */
    private static final net.minecraft.core.particles.ParticleOptions ZONE_DUST_ACTIVE =
            new net.minecraft.core.particles.DustParticleOptions(
                    new org.joml.Vector3f(0.15F, 0.90F, 1.0F), 1.45F);

    /**
     * R1713/R1828：次数安全圈（第 5/6 段的耐久圈）随受击次数变淡：粒子从绿星换成尘粒子，
     * 颜色一档档往青色走（0 次最绿、6 次接近激活态的青），配合 drawZoneRing 的疏密。
     * 终点从金黄改成青色：龙卷风本身是黄色，保护区不能再跟它撞色。
     */
    private static final net.minecraft.core.particles.ParticleOptions[] ZONE_DUST_HITS =
            zoneDustByHits();

    private static net.minecraft.core.particles.ParticleOptions[] zoneDustByHits() {
        net.minecraft.core.particles.ParticleOptions[] out =
                new net.minecraft.core.particles.ParticleOptions[ZONE_HITS + 1];
        for (int i = 0; i <= ZONE_HITS; i++) {
            float t = i / (float) ZONE_HITS;
            float r = 0.45F - 0.30F * t;
            float g = 1.0F - 0.10F * t;
            float b = 0.45F + 0.55F * t;
            out[i] = new net.minecraft.core.particles.DustParticleOptions(
                    new org.joml.Vector3f(r, g, b), 1.35F);
        }
        return out;
    }

    private static net.minecraft.core.particles.ParticleOptions zoneParticle(SafeZone zone, long now) {
        if (zone.timed && !zone.dead && now < zone.absorbUntil) {
            return ZONE_DUST_ACTIVE;
        }
        int hits = Math.max(0, Math.min(ZONE_HITS, zone.hits));
        return ZONE_DUST_HITS[hits];
    }

    private static void drawZoneRing(net.minecraft.server.level.ServerLevel server,
                                     SafeZone zone, long now) {
        net.minecraft.core.particles.ParticleOptions particle = zoneParticle(zone, now);
        // R1810：保护圈加密提亮——轮廓点数 24 → 36（受击每下少 4 点，最低 12），
        // 每点叠 2 颗粒子；尘粒尺寸同时加大，夜间/远处也能看清整圆圈。
        int points = zone.timed ? 36 : Math.max(12, 36 - zone.hits * 4);
        for (int i = 0; i < points; i++) {
            double a = (i / (double) points) * Math.PI * 2.0D + (now % 40L) * 0.04D;
            server.m_8767_(particle,
                    zone.x + Math.cos(a) * ZONE_RADIUS, zone.y + 0.15D,
                    zone.z + Math.sin(a) * ZONE_RADIUS, 2, 0.02D, 0.01D, 0.02D, 0.0D);
        }
        server.m_8767_(particle,
                zone.x, zone.y + 1.2D, zone.z, 4, 0.25D, 0.9D, 0.25D, 0.01D);
    }

    /** R1823：这处安全区里是否有活着的玩家（旁观者不算）——有玩家才弹 TNT。 */
    private static boolean zoneHasPlayer(net.minecraft.server.level.ServerLevel server, SafeZone zone) {
        double radius2 = ZONE_RADIUS * ZONE_RADIUS;
        for (Player p : server.m_45976_(Player.class, new net.minecraft.world.phys.AABB(
                zone.x - ZONE_RADIUS, zone.y - 2.5D, zone.z - ZONE_RADIUS,
                zone.x + ZONE_RADIUS, zone.y + 4.0D, zone.z + ZONE_RADIUS))) {
            if (!p.m_6084_() || p.m_5833_()) {
                continue;
            }
            double dx = p.m_20185_() - zone.x;
            double dz = p.m_20189_() - zone.z;
            double dy = p.m_20186_() - zone.y;
            if (dx * dx + dz * dz <= radius2 && dy >= -2.5D && dy <= 4.0D) {
                return true;
            }
        }
        return false;
    }

    /** R1670：她扔向区域的 TNT 直接反弹（反向速度 + 重新点火），不吃区域耐久。 */
    private static void bounceZoneTnt(EntityBulletAngel angel, SafeZone zone,
                                      net.minecraft.server.level.ServerLevel server) {
        // R1823：圈里没有玩家 → 不弹；保护圈只在保护人时拦她扔进来的 TNT
        if (!zoneHasPlayer(server, zone)) {
            return;
        }
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                zone.x - ZONE_RADIUS, zone.y - 1.0D, zone.z - ZONE_RADIUS,
                zone.x + ZONE_RADIUS, zone.y + 3.0D, zone.z + ZONE_RADIUS);
        for (net.minecraft.world.entity.item.PrimedTnt tnt
                : server.m_45976_(net.minecraft.world.entity.item.PrimedTnt.class, box)) {
            if (tnt.getPersistentData().m_128471_(TAG_ZONE_BOUNCED)) {
                continue;
            }
            if (com.maidsmart.combat.MaidTntBlastGuard.maidOfTnt(tnt) != angel) {
                continue;
            }
            tnt.getPersistentData().m_128379_(TAG_ZONE_BOUNCED, true);
            net.minecraft.world.phys.Vec3 v = tnt.m_20184_();
            tnt.m_20334_(-v.f_82479_ * 1.4D, Math.max(0.45D, Math.abs(v.f_82480_) + 0.35D),
                    -v.f_82481_ * 1.4D);
            tnt.m_32085_(60);
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123748_,
                    tnt.m_20185_(), tnt.m_20186_() + 0.5D, tnt.m_20189_(), 16,
                    0.4D, 0.4D, 0.4D, 0.05D);
            Player p = nearestDuelPlayer(server, angel,
                    tnt.m_20185_(), tnt.m_20186_(), tnt.m_20189_(), 24.0D);
            if (p != null) {
                p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.zone_bounce"), true);
            }
            com.maidsmart.tool.PromaidLog.log("切磋机制", "TNT 撞上安全区域 → 反弹");
        }
    }

    // ---------------- R1679：非切磋的风灵——立刻苏醒、追敌方生物、附带定身 ----------------

    private static final java.util.Map<java.util.UUID, java.util.List<DuelOrb>> WILD_ORBS =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> WILD_READY_AT =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, PinnedMob> WILD_PINNED =
            new java.util.HashMap<>();

    private static final class PinnedMob {
        net.minecraft.world.entity.LivingEntity body;
        boolean noAi;
        long until;
    }

    /**
     * R1716：非切磋：她也会召风灵——数量 / 撒点 / 换轮与切磋同一条函数，只有效果不同：
     * 一出来就醒，追最近的敌方生物，撞上后定身 4 秒。一只命中只收走这一只，其余继续。
     */
    private static void tickWildOrbs(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        releaseWildPins(now);
        java.util.List<DuelOrb> orbs = WILD_ORBS.get(angel.m_20148_());
        if (orbs != null) {
            orbs.removeIf(o -> {
                if (o.body == null) {
                    return true;
                }
                if (!o.body.m_6084_()) {
                    o.body.m_146870_();
                    return true;
                }
                if (now >= o.wakeUntil) {
                    o.body.m_146870_();
                    return true;
                }
                return false;
            });
            if (orbs.isEmpty()) {
                WILD_ORBS.remove(angel.m_20148_());
                orbs = null;
            }
        }
        if (orbs == null) {
            if (now < WILD_READY_AT.getOrDefault(angel.m_20148_(), 0L)) {
                return;
            }
            if (nearestWildFoe(angel, server) == null) {
                return;
            }
            sweepOrphanSpirits(angel);
            orbs = spawnWildOrbs(angel, server, now);
            WILD_ORBS.put(angel.m_20148_(), orbs);
            WILD_READY_AT.put(angel.m_20148_(), now + orbRoundTicks(angel));
        }
        net.minecraft.world.entity.LivingEntity foe = nearestWildFoe(angel, server);
        if (foe == null) {
            return;
        }
        java.util.List<DuelOrb> spent = new java.util.ArrayList<>();
        for (DuelOrb orb : orbs) {
            if (orb.body == null || !orb.body.m_6084_()) {
                continue;
            }
            double dx = foe.m_20185_() - orb.body.m_20185_();
            double dy = foe.m_20186_() + foe.m_20206_() * 0.5D - orb.body.m_20186_();
            double dz = foe.m_20189_() - orb.body.m_20189_();
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d > 2.5D) {
                double step = Math.min(d, 2.4D);
                orb.body.m_6034_(orb.body.m_20185_() + dx / d * step,
                        orb.body.m_20186_() + dy / d * step,
                        orb.body.m_20189_() + dz / d * step);
                float yaw = (float) (Math.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
                orb.body.m_146922_(yaw);
                orb.body.m_5618_(yaw);
                orb.body.m_5616_(yaw);
                continue;
            }
            foe.m_6469_(foe.m_269291_().m_269425_(),
                    AngelTuning.skill(AngelTuning.wildOrbDamage()));
            if (foe instanceof net.minecraft.world.entity.Mob mob) {
                pinWildMob(mob, now);
                // R1861：风灵已经贴脸确认的敌人，直接锁给她——新锁定的视线门不能把
                // 「风灵能穿墙找到、她隔墙看不见」的目标挡在外面。
                if (angel.m_6779_(foe)) {
                    com.maidsmart.combat.FlightTargeting.forceLock(angel, foe);
                }
            }
            orb.body.m_146870_();
            spent.add(orb);
        }
        if (!spent.isEmpty()) {
            orbs.removeAll(spent);
            if (orbs.isEmpty()) {
                WILD_ORBS.remove(angel.m_20148_());
            }
            com.maidsmart.tool.PromaidLog.log("切磋机制", "风灵命中敌方生物 → 定身 4 秒");
        }
    }

    /** R1716：非切磋的风灵——数量 / 撒点与切磋同一条函数，生成后立刻苏醒。 */
    private static java.util.List<DuelOrb> spawnWildOrbs(EntityBulletAngel angel,
                                                         ServerLevel server, long now) {
        java.util.List<DuelOrb> list = spawnDuelOrbs(angel, server, now);
        long round = orbRoundTicks(angel);
        for (DuelOrb orb : list) {
            if (orb.body == null) {
                continue;
            }
            orb.drift = false;
            orb.wakeUntil = now + round;
            orb.body.setSpiritState(2);
        }
        com.maidsmart.tool.PromaidLog.log("切磋机制", "风灵：召唤 ×" + list.size()
                + "（非切磋，立刻苏醒）");
        return list;
    }

    private static net.minecraft.world.entity.LivingEntity nearestWildFoe(
            EntityBulletAngel angel, net.minecraft.server.level.ServerLevel server) {
        net.minecraft.world.entity.LivingEntity held = angel.m_5448_();
        if (held != null && held.m_6084_() && !(held instanceof Player)
                && held.m_20270_(angel) <= 1024.0D) {
            return held;
        }
        net.minecraft.world.entity.LivingEntity best = null;
        double bestSqr = 32.0D * 32.0D;
        for (net.minecraft.world.entity.monster.Monster mob : server.m_45976_(
                net.minecraft.world.entity.monster.Monster.class,
                angel.m_20191_().m_82400_(32.0D))) {
            if (!mob.m_6084_() || AngelTargeting.isStarWitch(mob)) {
                continue;
            }
            double sqr = mob.m_20270_(angel);
            if (sqr <= bestSqr) {
                bestSqr = sqr;
                best = mob;
            }
        }
        return best;
    }

    /** R1953：风灵定身——重复命中保留首次进入定身前的 noAi 并按剩余时间叠加，写持久标签供重载恢复。 */
    private static void pinWildMob(net.minecraft.world.entity.Mob mob, long now) {
        PinnedMob prev = WILD_PINNED.get(mob.m_20148_());
        boolean originalNoAi = prev != null ? prev.noAi : mob.m_21525_();
        long until = (prev != null && prev.until > now ? prev.until : now) + 80L;
        if (prev == null) {
            CompoundTag tag = dataOf(mob);
            tag.m_128379_("PromaidWildPinNoAi", true);
            tag.m_128379_("PromaidWildPinWasNoAi", originalNoAi);
        }
        PinnedMob pinned = new PinnedMob();
        pinned.body = mob;
        pinned.noAi = originalNoAi;
        pinned.until = until;
        WILD_PINNED.put(mob.m_20148_(), pinned);
        mob.m_21557_(true);
        mob.m_20334_(0.0D, 0.0D, 0.0D);
    }

    private static void releaseWildPins(long now) {
        java.util.Iterator<java.util.Map.Entry<java.util.UUID, PinnedMob>> it =
                WILD_PINNED.entrySet().iterator();
        while (it.hasNext()) {
            PinnedMob pinned = it.next().getValue();
            boolean expired = pinned.body == null || !pinned.body.m_6084_() || now >= pinned.until;
            if (!expired) {
                continue;
            }
            if (pinned.body instanceof net.minecraft.world.entity.Mob mob) {
                if (mob.m_6084_()) {
                    mob.m_21557_(pinned.noAi);
                }
                CompoundTag tag = dataOf(mob);
                tag.m_128473_("PromaidWildPinNoAi");
                tag.m_128473_("PromaidWildPinWasNoAi");
            }
            it.remove();
        }
    }

    /** 战斗结束 / 退场：风灵立刻收走，不留场。 */
    private static void clearWildOrbs(EntityBulletAngel angel) {
        java.util.List<DuelOrb> orbs = WILD_ORBS.remove(angel.m_20148_());
        if (orbs != null) {
            for (DuelOrb orb : orbs) {
                if (orb.body != null) {
                    orb.body.m_146870_();
                }
            }
        }
        WILD_READY_AT.remove(angel.m_20148_());
    }

    // ---------------- R1677：第 6 段「雨幕」——深蓝圈里站住 → 头顶落水 ----------------

    /** 深蓝圈：站 2 秒 → 她被钉住 1 秒、头顶落一格水（会自然消失），配合受潮让武器失效。 */
    private static final int RAIN_COUNT = 3;
    /** R1695：雨幕圈半径放大到 5 格（原来 3 格）。 */
    private static final double RAIN_RADIUS = 5.0D;
    private static final long RAIN_CHANNEL = 40L;
    private static final long RAIN_REFRESH = 600L;
    private static final long RAIN_COOLDOWN = 200L;
    private static final long RAIN_WATER_TICKS = 40L;

    private static final class RainRing {
        double x;
        double y;
        double z;
        long coolUntil;
        /** R1681：下一次随机游走的时刻。 */
        long nextMove;
    }

    private static final java.util.Map<java.util.UUID, java.util.List<RainRing>> DUEL_RAINS =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> RAIN_REFRESH_AT =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, java.util.UUID> RAIN_WHO =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> RAIN_SINCE =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, net.minecraft.core.BlockPos> RAIN_WATER =
            new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> RAIN_WATER_UNTIL =
            new java.util.HashMap<>();
    /** R1677：第 6 段起随机 3 个深蓝圈；站满 2 秒触发落水。 */
    private static void tickDuelRains(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        // R1679：刷新节奏与安全区错开——进段后先等 15 秒再出第一批
        Long next = RAIN_REFRESH_AT.get(angel.m_20148_());
        if (next == null) {
            RAIN_REFRESH_AT.put(angel.m_20148_(), now + 300L);
            return;
        }
        java.util.List<RainRing> rings = DUEL_RAINS.get(angel.m_20148_());
        if (rings == null || now >= next) {
            rings = spawnDuelRains(angel, server);
            DUEL_RAINS.put(angel.m_20148_(), rings);
            RAIN_REFRESH_AT.put(angel.m_20148_(), now + RAIN_REFRESH);
        }
        // 落水回收：只收自己放的那格，且仍然是水才收
        Long until = RAIN_WATER_UNTIL.get(angel.m_20148_());
        if (until != null && now >= until) {
            net.minecraft.core.BlockPos pos = RAIN_WATER.remove(angel.m_20148_());
            RAIN_WATER_UNTIL.remove(angel.m_20148_());
            if (pos != null && isWater(server.m_8055_(pos))) {
                net.minecraft.world.level.block.state.BlockState air = blockState("air");
                if (air != null) {
                    server.m_7731_(pos, air, 3);
                }
            }
        }
        // R1681：雨圈在场上随机游走（20~40 拍挪一步，保持 5~24 格、避开安全区）
        for (RainRing ring : rings) {
            if (now < ring.nextMove) {
                continue;
            }
            ring.nextMove = now + 20L + server.f_46441_.m_188503_(20);
            double a = server.f_46441_.m_188500_() * Math.PI * 2.0D;
            double step = 0.8D + server.f_46441_.m_188500_() * 1.2D;
            double nx = ring.x + Math.cos(a) * step;
            double nz = ring.z + Math.sin(a) * step;
            double ddx = nx - angel.m_20185_();
            double ddz = nz - angel.m_20189_();
            double d = Math.sqrt(ddx * ddx + ddz * ddz);
            // R1695：游走范围跟着放大，且始终跟保护圈保持 20 格净空
            if (d < 8.0D || d > 28.0D || !farFromZones(angel, nx, nz, ZONE_RAIN_GAP)) {
                continue;
            }
            ring.x = nx;
            ring.z = nz;
            ring.y = server.m_6924_(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                    net.minecraft.util.Mth.m_14107_(nx), net.minecraft.util.Mth.m_14107_(nz)) + 1.0D;
        }
        if (now % 4L == 0L) {
            for (RainRing ring : rings) {
                drawRainRing(server, ring, now);
            }
        }
        // 站圈：同一个人连续站满 2 秒
        RainRing hot = null;
        Player who = null;
        for (RainRing ring : rings) {
            if (now < ring.coolUntil) {
                continue;
            }
            for (Player p : server.m_45976_(Player.class,
                    new net.minecraft.world.phys.AABB(ring.x - RAIN_RADIUS, ring.y - 2.0D,
                            ring.z - RAIN_RADIUS, ring.x + RAIN_RADIUS, ring.y + 3.0D,
                            ring.z + RAIN_RADIUS))) {
                double dx = p.m_20185_() - ring.x;
                double dz = p.m_20189_() - ring.z;
                if (p.m_6084_() && angel.guardsInDuel(p)
                        && dx * dx + dz * dz <= RAIN_RADIUS * RAIN_RADIUS) {
                    hot = ring;
                    who = p;
                    break;
                }
            }
            if (hot != null) {
                break;
            }
        }
        java.util.UUID prev = RAIN_WHO.get(angel.m_20148_());
        Long since = RAIN_SINCE.get(angel.m_20148_());
        if (hot == null || who == null) {
            RAIN_WHO.remove(angel.m_20148_());
            RAIN_SINCE.remove(angel.m_20148_());
            return;
        }
        if (prev == null || !prev.equals(who.m_20148_()) || since == null) {
            RAIN_WHO.put(angel.m_20148_(), who.m_20148_());
            RAIN_SINCE.put(angel.m_20148_(), now);
            return;
        }
        if (now - since < RAIN_CHANNEL) {
            return;
        }
        // 触发：定住 1 秒 + 头顶落水 + 受潮；用掉就消失，不留在场上
        rings.remove(hot);
        RAIN_WHO.remove(angel.m_20148_());
        RAIN_SINCE.remove(angel.m_20148_());
        angel.beginDuelStun(20);
        angel.markWet();
        dropHeadWater(angel, server, now);
        who.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                "hint.maid_smart.angel.rain_trigger"), true);
        com.maidsmart.tool.PromaidLog.log("切磋机制", "雨幕：她被钉住 1 秒并淋湿");
    }

    private static java.util.List<RainRing> spawnDuelRains(EntityBulletAngel angel,
                                                           net.minecraft.server.level.ServerLevel server) {
        java.util.List<RainRing> list = new java.util.ArrayList<>();
        double base = server.f_46441_.m_188500_() * Math.PI * 2.0D;
        for (int i = 0; i < RAIN_COUNT; i++) {
            double a = 0.0D;
            double r = 0.0D;
            double x = 0.0D;
            double z = 0.0D;
            // R1695：位置和安全区拉得更开——离任何一处安全区至少 20 格
            for (int tries = 0; tries < 16; tries++) {
                a = base + Math.PI * 2.0D * i / RAIN_COUNT
                        + (server.f_46441_.m_188500_() - 0.5D) * 0.5D;
                r = 12.0D + server.f_46441_.m_188500_() * 12.0D;
                x = angel.m_20185_() + Math.cos(a) * r;
                z = angel.m_20189_() + Math.sin(a) * r;
                if (farFromZones(angel, x, z, ZONE_RAIN_GAP)) {
                    break;
                }
            }
            double y = server.m_6924_(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                    net.minecraft.util.Mth.m_14107_(x), net.minecraft.util.Mth.m_14107_(z)) + 1.0D;
            RainRing ring = new RainRing();
            ring.x = x;
            ring.y = y;
            ring.z = z;
            list.add(ring);
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123804_,
                    x, y + 10.0D, z, 120, 2.6D, 2.0D, 2.6D, 0.2D);
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123803_,
                    x, y + 1.0D, z, 20, 2.0D, 0.3D, 2.0D, 0.02D);
        }
        Player p = nearestDuelPlayer(server, angel,
                angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 48.0D);
        if (p != null) {
            p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                    "hint.maid_smart.angel.rain_spawn"), true);
        }
        com.maidsmart.tool.PromaidLog.log("切磋机制", "雨幕：深蓝圈刷新 ×" + RAIN_COUNT);
        return list;
    }

    /** R1679：这处雨圈和现有安全区是否拉得开（避免两套圈叠在一起）。 */
    private static boolean farFromZones(EntityBulletAngel angel, double x, double z, double min) {
        java.util.List<SafeZone> zones = DUEL_ZONES.get(angel.m_20148_());
        if (zones == null) {
            return true;
        }
        double minSqr = min * min;
        for (SafeZone zone : zones) {
            double dx = x - zone.x;
            double dz = z - zone.z;
            if (dx * dx + dz * dz < minSqr) {
                return false;
            }
        }
        return true;
    }

    /** R1695：这处保护圈和现有雨幕圈是否拉得开（反向检查，让两套圈互不重叠）。 */
    private static boolean farFromRains(EntityBulletAngel angel, double x, double z, double min) {
        java.util.List<RainRing> rains = DUEL_RAINS.get(angel.m_20148_());
        if (rains == null) {
            return true;
        }
        double minSqr = min * min;
        for (RainRing ring : rains) {
            double dx = x - ring.x;
            double dz = z - ring.z;
            if (dx * dx + dz * dz < minSqr) {
                return false;
            }
        }
        return true;
    }

    private static void drawRainRing(net.minecraft.server.level.ServerLevel server,
                                     RainRing ring, long now) {
        // R1680：雨幕要看得出来——双层水柱 + 地面水花
        for (int layer = 0; layer < 3; layer++) {
            double r = RAIN_RADIUS * (0.35D + layer * 0.32D);
            int points = 36;
            for (int i = 0; i < points; i++) {
                double a = (i / (double) points) * Math.PI * 2.0D
                        - (now % 80L) * 0.035D + layer * 0.4D;
                server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123804_,
                        ring.x + Math.cos(a) * r, ring.y + 9.0D,
                        ring.z + Math.sin(a) * r, 2, 0.0D, 0.0D, 0.0D, 0.55D);
            }
        }
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123803_,
                ring.x, ring.y + 1.0D, ring.z, 8, RAIN_RADIUS * 0.7D, 0.4D,
                RAIN_RADIUS * 0.7D, 0.02D);
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123804_,
                ring.x, ring.y + 4.0D, ring.z, 10, 0.6D, 2.0D, 0.6D, 0.6D);
    }

    /** 头顶放一格水（只放在空气里，2 秒后自动收走）。 */
    private static void dropHeadWater(EntityBulletAngel angel,
                                      net.minecraft.server.level.ServerLevel server, long now) {
        net.minecraft.world.level.block.state.BlockState water = blockState("water");
        if (water == null) {
            return;
        }
        net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(
                net.minecraft.util.Mth.m_14107_(angel.m_20185_()),
                net.minecraft.util.Mth.m_14107_(
                        angel.m_20186_() + angel.m_20206_() + 0.3D),
                net.minecraft.util.Mth.m_14107_(angel.m_20189_()));
        if (!server.m_8055_(pos).m_60795_()) {
            return;
        }
        server.m_7731_(pos, water, 3);
        RAIN_WATER.put(angel.m_20148_(), pos);
        RAIN_WATER_UNTIL.put(angel.m_20148_(), now + RAIN_WATER_TICKS);
    }

    private static boolean isWater(net.minecraft.world.level.block.state.BlockState state) {
        net.minecraft.world.level.block.state.BlockState water = blockState("water");
        return water != null && state.m_60734_() == water.m_60734_();
    }

    private static net.minecraft.world.level.block.state.BlockState blockState(String path) {
        try {
            net.minecraft.world.level.block.Block block =
                    net.minecraftforge.registries.ForgeRegistries.BLOCKS.getValue(
                            new net.minecraft.resources.ResourceLocation("minecraft", path));
            return block == null ? null : block.m_49966_();
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelRules.blockState", t);
            return null;
        }
    }

    // ---------------- R1685：第 9 段「归一馈赠」——每 30 秒自动 buff ----------------

    private static final long UNITY_BLESS_INTERVAL = 600L;
    private static final java.util.Map<java.util.UUID, Long> UNITY_BLESS_AT = new java.util.HashMap<>();

    /** 每 30 秒给仍在切磋的挑战者发抗性 III（12 秒）+ 再生 III（8 秒）。 */
    private static void tickUnityBless(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        Long next = UNITY_BLESS_AT.get(angel.m_20148_());
        if (next == null) {
            UNITY_BLESS_AT.put(angel.m_20148_(), now + UNITY_BLESS_INTERVAL);
            return;
        }
        if (now < next) {
            return;
        }
        UNITY_BLESS_AT.put(angel.m_20148_(), now + UNITY_BLESS_INTERVAL);
        net.minecraft.world.phys.AABB area = new net.minecraft.world.phys.AABB(
                angel.m_20185_() - 128.0D, angel.m_20186_() - 128.0D, angel.m_20189_() - 128.0D,
                angel.m_20185_() + 128.0D, angel.m_20186_() + 128.0D, angel.m_20189_() + 128.0D);
        boolean any = false;
        for (Player p : server.m_45976_(Player.class, area)) {
            if (p.m_6084_() && angel.guardsInDuel(p)) {
                blessWithHolyFire(p);
                any = true;
            }
        }
        if (any) {
            com.maidsmart.tool.PromaidLog.log("切磋机制", "归一馈赠：抗性 III + 再生 III（30 秒一次）");
        }
    }

    /** R1685：归一馈赠——抗性提升 III（12 秒）+ 生命恢复 III（8 秒）。 */
    private static void blessWithHolyFire(Player player) {
        if (player == null || player.m_9236_().f_46443_) {
            return;
        }
        player.m_7292_(new net.minecraft.world.effect.MobEffectInstance(
                net.minecraft.world.effect.MobEffects.f_19606_, 240, 2, false, true));
        player.m_7292_(new net.minecraft.world.effect.MobEffectInstance(
                net.minecraft.world.effect.MobEffects.f_19605_, 160, 2, false, true));
        if (player.m_9236_() instanceof ServerLevel server) {
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123745_,
                    player.m_20185_(), player.m_20186_() + 1.0D, player.m_20189_(), 20,
                    0.4D, 0.8D, 0.4D, 0.02D);
        }
    }

    /** R1685：最后一段每 100 拍检查龙卷风 128 格内的玩家阵营单位，有就定住。 */
    private static void tickUnityFreeze(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof ServerLevel server)
                || server.m_46467_() % 100L != 0L) {
            return;
        }
        double cx = angel.m_20185_();
        double cy = angel.m_20186_();
        double cz = angel.m_20189_();
        if (angel.hasTornadoFx()) {
            cx = angel.tornadoFxX();
            cy = angel.tornadoFxY();
            cz = angel.tornadoFxZ();
        }
        freezeDuelSideAround(angel, server, cx, cy, cz, 128.0D);
    }

    /** R1680：安全区里对击退（含爆炸击飞）的抗性——她被炸飞的距离会小很多。 */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGH)
    public static void onDuelZoneKnockback(
            net.minecraftforge.event.entity.living.LivingKnockBackEvent event) {
        // R1883：霸体期间连事件级击退也直接取消（属性只挡原版击退强度）。
        if (event.getEntity() instanceof EntityBulletAngel angel
                && !angel.m_9236_().f_46443_ && angel.hasSuperArmor()) {
            event.setCanceled(true);
            return;
        }
        if (!(event.getEntity() instanceof Player player) || player.m_9236_().f_46443_) {
            return;
        }
        if (inActiveZone(player)) {
            event.setStrength(event.getStrength() * 0.15F);
        }
    }

    /** 玩家是否站在一处仍然生效的安全区里（第 5 段按耐久，第 6 段起按时间）。 */
    private static boolean inActiveZone(Player player) {
        long now = player.m_9236_().m_46467_();
        for (java.util.List<SafeZone> zones : DUEL_ZONES.values()) {
            for (SafeZone zone : zones) {
                if (zone.dead) {
                    continue;
                }
                double dx = player.m_20185_() - zone.x;
                double dz = player.m_20189_() - zone.z;
                double dy = player.m_20186_() - zone.y;
                if (dx * dx + dz * dz > ZONE_RADIUS * ZONE_RADIUS
                        || dy < -2.5D || dy > 4.0D) {
                    continue;
                }
                // R1767 / R1823：时间保护圈「站进来就开始 10 秒计时」——爆炸豁免与击退
                // 衰减走同一个入口，不能等到第一次挨打才启动。
                if (zone.timed) {
                    if (zone.absorbUntil == 0L) {
                        zone.absorbUntil = now + ZONE_LIFE;
                    }
                    if (now < zone.absorbUntil) {
                        return true;
                    }
                    continue;
                }
                if (zone.hits < ZONE_HITS) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------- R1707：第 9 段「归一倒计时」 ----------------

    /**
     * R1779：第 9 段改成**单一 72 秒倒计时**（原为 9×8 秒步进）。不再扣血；
     * 走完由 {@link EntityBulletAngel#beginUnityDefeat(Player)} 走切磋败北演出，
     * 按玩家正常切磋胜利结算（不再升天退场）。
     */
    private static final long UNITY_FINALE_TICKS = 1440L;

    /** R1766：给状态包用——第 9 段倒计时剩余拍数；0 = 没在链上。 */
    public static int unitySyncData(EntityBulletAngel angel) {
        UnityFinale finale = angel == null ? null : DUEL_FINALE.get(angel.m_20148_());
        if (finale == null) {
            return 0;
        }
        long now = angel.m_9236_().m_46467_();
        return (int) Math.max(0L, Math.min(AngelTuning.unityFinaleTicks(), finale.endsAt - now));
    }


    private static final class UnityFinale {
        long endsAt;
    }

    private static final java.util.Map<java.util.UUID, UnityFinale> DUEL_FINALE =
            new java.util.HashMap<>();

    /**
     * R1811：终段倒计时只认挑战者本人，不再按 64 格距离找。
     * <p>旧逻辑每拍用 {@code nearestDuelPlayer(..., 64)} 找最近玩家；终段她可以飞到 75 格高，
     * 玩家在地面时三维距离轻易超过 64，查找返回 null → 每拍 {@code endsAt += 20}，
     * HUD 上就是「倒计时突然不动」。现在先按 UUID 找挑战者（同维度、活着、非旁观），
     * 只有挑战者真的不在场时才保留原来的「顺延一拍」兜底。
     */
    private static Player duelChallenger(net.minecraft.server.level.ServerLevel server,
                                         EntityBulletAngel angel) {
        for (Player p : server.m_6907_()) {
            if (p.m_6084_() && !p.m_5833_() && angel.isChallenger(p)) {
                return p;
            }
        }
        return null;
    }

    private static void tickUnityFinale(EntityBulletAngel angel) {
        if (angel == null || !duelProtectionFor(angel) || angel.isDying()
                || angel.getPhase().index() != 9
                || !(angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        UnityFinale finale = DUEL_FINALE.get(angel.m_20148_());
        if (finale == null) {
            finale = new UnityFinale();
            finale.endsAt = now + AngelTuning.unityFinaleTicks();
            DUEL_FINALE.put(angel.m_20148_(), finale);
            Player p = duelChallenger(server, angel);
            if (p == null) {
                p = nearestDuelPlayer(server, angel, angel.m_20185_(),
                        angel.m_20186_(), angel.m_20189_(), 64.0D);
            }
            if (p != null) {
                p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.unity_start"), true);
            }
            com.maidsmart.tool.PromaidLog.log("切磋机制", "万法归一：单一倒计时 "
                    + (AngelTuning.unityFinaleTicks() / 20) + " 秒，不扣血；走完播切磋败北");
        }
        Player p = duelChallenger(server, angel);
        if (p == null) {
            p = nearestDuelPlayer(server, angel, angel.m_20185_(),
                    angel.m_20186_(), angel.m_20189_(), 64.0D);
        }
        if (p == null) {
            // 场上没人：整体顺延一拍，不空走倒计时
            finale.endsAt += 20L;
            return;
        }
        if (now < finale.endsAt) {
            return;
        }
        // R1779：倒计时走完 → 玩家正常切磋胜利：走她的败北演出（切磋倒地），不再升天退场
        angel.beginUnityDefeat(p);
    }

    /** 换段 / 退场：丢掉倒计时记录。 */
    private static void clearUnityFinale(EntityBulletAngel angel) {
        DUEL_FINALE.remove(angel.m_20148_());
    }

    // ---------------- R1673：第 9 段 万法归一（1v1 归一仪式） ----------------

    /** 归一仪式：间隔 / 起手时长 / 站圈多久算打断 / 破绽窗口 / 法阵半径。 */
    private static final long RITE_INTERVAL = 360L;
    private static final long RITE_INTERVAL_ENRAGED = 180L;
    private static final long RITE_CHANNEL = 120L;
    private static final long RITE_BREAK_AFTER = 20L;
    private static final long RITE_EXPOSE = 120L;
    private static final double RITE_RADIUS = 3.0D;

    private static final class DuelRite {
        long nextAt;
        long channelEnd;
        long insideSince;
        int stacks;
    }

    private static final java.util.Map<java.util.UUID, DuelRite> DUEL_RITES = new java.util.HashMap<>();

    /** 被「万法归一」定住的仆从：记下原状态，退场时逐一还原。 */
    private static final class FrozenUnit {
        net.minecraft.world.entity.LivingEntity unit;
        boolean noAi;
        boolean invulnerable;
    }

    private static final java.util.Map<java.util.UUID, java.util.List<FrozenUnit>> DUEL_FROZEN =
            new java.util.HashMap<>();

    /**
     * R1673 / R1685：第 9 段把龙卷风周边的玩家阵营单位定住——这一关只允许玩家与她 1 对 1。
     * R1685 改为增量扫描：每 100 拍补一次，新闯进来的也会被定住，已经在册的不重复处理。
     */
    private static void freezeDuelSide(EntityBulletAngel angel, ServerLevel server) {
        freezeDuelSideAround(angel, server, angel.m_20185_(), angel.m_20186_(),
                angel.m_20189_(), 100.0D);
    }

    private static void freezeDuelSideAround(EntityBulletAngel angel, ServerLevel server,
                                             double cx, double cy, double cz, double radius) {
        java.util.List<FrozenUnit> frozen = DUEL_FROZEN.computeIfAbsent(
                angel.m_20148_(), k -> new java.util.ArrayList<>());
        java.util.Set<java.util.UUID> known = new java.util.HashSet<>();
        for (FrozenUnit f : frozen) {
            if (f.unit != null) {
                known.add(f.unit.m_20148_());
            }
        }
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                cx - radius, cy - radius, cz - radius,
                cx + radius, cy + radius, cz + radius);
        int added = 0;
        for (net.minecraft.world.entity.LivingEntity unit
                : server.m_45976_(net.minecraft.world.entity.LivingEntity.class, box)) {
            if (unit == angel || unit instanceof Player || !unit.m_6084_()
                    || !EntityBulletAngel.isPlayerSide(unit) || known.contains(unit.m_20148_())
                    // R1701：已经被 1 血定身锁住的，别再拍一次快照（会把已冻结状态写成快照）
                    || isRetired(unit.m_20148_())
                    // R1695：永不索敌白名单（星之魔女 / Teto / Khragg / 唐嘉琪）不吃定身
                    // R1697：「留一血后定住」同样免疫
                    || AngelHatmod.isSparedSource(unit)) {
                continue;
            }
            FrozenUnit f = new FrozenUnit();
            f.unit = unit;
            f.noAi = unit instanceof net.minecraft.world.entity.Mob mob && mob.m_21525_();
            f.invulnerable = unit.m_20147_();
            // R1701：完全复用「友方被打到 1 血」的定身——先落快照，再走 freezeAlly，
            // 不再自己写一份「关 AI + 无敌」的简化版。
            markRetired(unit, angel.m_20148_());
            angel.freezeAlly(unit);
            frozen.add(f);
            added++;
        }
        if (added == 0) {
            return;
        }
        Player p = nearestDuelPlayer(server, angel,
                angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 48.0D);
        if (p != null) {
            p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                    "hint.maid_smart.angel.rite_lock"), true);
        }
        com.maidsmart.tool.PromaidLog.log("切磋机制", "万法归一：定住仆从 ×" + added);
    }

    /** 解除定身：恢复原来的 NoAI / 无敌状态。 */
    private static void releaseDuelSide(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        java.util.List<FrozenUnit> frozen = DUEL_FROZEN.remove(angel.m_20148_());
        if (frozen == null) {
            return;
        }
        boolean clearedAny = false;
        net.minecraft.server.level.ServerLevel level =
                angel.m_9236_() instanceof net.minecraft.server.level.ServerLevel sl ? sl : null;
        for (FrozenUnit f : frozen) {
            if (f.unit == null) {
                continue;
            }
            clearedAny = true;
            if (level != null) {
                // R1701：与 1 血定身共用同一份还原（任务 / 坐下 / 无敌 / 无重力 / 发光）
                releaseRetired(level, f.unit.m_20148_());
            } else if (f.unit.m_6084_()) {
                if (f.unit instanceof net.minecraft.world.entity.Mob mob) {
                    mob.m_21557_(f.noAi);
                    mob.m_6710_(null);
                    mob.m_6703_(null);
                }
                f.unit.m_20331_(f.invulnerable);
            }
        }
        if (clearedAny && angel.m_6084_()) {
            angel.setTargetInternal(null);
            angel.m_6703_(null);
        }
    }

    /** R1673：归一仪式——起手 → 站圈打断（破绽窗口）或完成（全场一击 + 增伤层数）。 */
    private static void tickDuelRite(EntityBulletAngel angel) {
        if (!(angel.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        long now = server.m_46467_();
        freezeDuelSide(angel, server);
        DuelRite rite = DUEL_RITES.computeIfAbsent(angel.m_20148_(), k -> new DuelRite());
        boolean enraged = angel.m_21223_() <= angel.m_21233_() * 0.4F;
        if (rite.nextAt == 0L) {
            rite.nextAt = now + 60L;
        }
        if (rite.channelEnd == 0L && now >= rite.nextAt) {
            rite.channelEnd = now + RITE_CHANNEL;
            rite.insideSince = 0L;
            Player p = nearestDuelPlayer(server, angel,
                    angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 48.0D);
            if (p != null) {
                p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.rite_start"), true);
            }
            com.maidsmart.tool.PromaidLog.log("切磋机制", "万法归一：起手（站进法阵可打断）");
        }
        if (rite.channelEnd == 0L) {
            return;
        }
        if (now % 2L == 0L) {
            drawRiteRing(server, angel, now);
        }
        boolean inside = false;
        for (Player p : server.m_45976_(Player.class,
                angel.m_20191_().m_82400_(RITE_RADIUS))) {
            double dx = p.m_20185_() - angel.m_20185_();
            double dz = p.m_20189_() - angel.m_20189_();
            if (p.m_6084_() && angel.guardsInDuel(p)
                    && dx * dx + dz * dz <= RITE_RADIUS * RITE_RADIUS) {
                inside = true;
                break;
            }
        }
        if (!inside) {
            rite.insideSince = 0L;
        } else if (rite.insideSince == 0L) {
            rite.insideSince = now;
        }
        if (rite.insideSince > 0L && now - rite.insideSince >= RITE_BREAK_AFTER) {
            // 打断：跪坐 10 秒（她不能控场，这就是玩家的窗口）
            rite.channelEnd = 0L;
            rite.insideSince = 0L;
            rite.nextAt = now + (enraged ? RITE_INTERVAL_ENRAGED : RITE_INTERVAL);
            angel.beginWindOrbStun();
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123796_,
                    angel.m_20185_(), angel.m_20186_() + 1.0D, angel.m_20189_(), 40,
                    1.0D, 0.8D, 1.0D, 0.06D);
            Player p = nearestDuelPlayer(server, angel,
                    angel.m_20185_(), angel.m_20186_(), angel.m_20189_(), 48.0D);
            if (p != null) {
                p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.rite_break"), true);
            }
            com.maidsmart.tool.PromaidLog.log("切磋机制", "万法归一：被打断 → 6 秒破绽");
            return;
        }
        if (now >= rite.channelEnd) {
            // 仪式完成：全场一击 + 增伤层数（最多 3 层）
            rite.channelEnd = 0L;
            rite.insideSince = 0L;
            rite.stacks = Math.min(3, rite.stacks + 1);
            rite.nextAt = now + (enraged ? RITE_INTERVAL_ENRAGED : RITE_INTERVAL);
            for (Player p : server.m_45976_(Player.class,
                    angel.m_20191_().m_82400_(48.0D))) {
                if (!p.m_6084_() || !angel.guardsInDuel(p)) {
                    continue;
                }
                p.m_6469_(p.m_269291_().m_269425_(),
                        Math.min(24.0F, p.m_21233_() * 0.3F));
                p.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.rite_done"), true);
            }
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123796_,
                    angel.m_20185_(), angel.m_20186_() + 1.0D, angel.m_20189_(), 80,
                    3.0D, 1.5D, 3.0D, 0.1D);
            com.maidsmart.tool.PromaidLog.log("切磋机制",
                    "万法归一：仪式完成（层数 " + rite.stacks + "）");
        }
    }

    private static void drawRiteRing(ServerLevel server, EntityBulletAngel angel, long now) {
        for (int i = 0; i < 32; i++) {
            double a = (i / 32.0D) * Math.PI * 2.0D + (now % 80L) * 0.03D;
            server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123796_,
                    angel.m_20185_() + Math.cos(a) * RITE_RADIUS, angel.m_20186_() + 0.1D,
                    angel.m_20189_() + Math.sin(a) * RITE_RADIUS, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
        server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123797_,
                angel.m_20185_(), angel.m_20186_() + 0.4D, angel.m_20189_(), 4, 1.0D, 0.2D, 1.0D, 0.02D);
    }

    // ---------------- R1713：第 8 段夺器改为场上的浮游展示件 ----------------
    // 旧的「风灵定身 + 右键她」链路已删：夺器入口在 EntityBulletAngel.tryGrabStealOrb，
    // 右键飘在场上的展示件即可，剩下的效果（封法 10 秒 / 踉跄 / 玩家增益）与原来一致。

    /**
     * R1670：这一记打向站在安全区域里的玩家——由区域吃掉，并记一次「戳」。
     * 同一玩家 1 秒最多算 1 次，避免多段连击瞬间破区。
     * R1694：第 6 段起改为「刷新即生效」的整段时间保护，不再看玩家站在哪。
     * @return true = 被区域吸收（调用方要把伤害归零）
     */
    private static boolean shieldZoneBlocks(EntityBulletAngel angel, Player player) {
        java.util.List<SafeZone> zones = DUEL_ZONES.get(angel.m_20148_());
        if (zones == null || zones.isEmpty()) {
            return false;
        }
        long now = player.m_9236_().m_46467_();
        // R1766：保护区一律站位生效——玩家不在圈内就谈不上「被保护」，
        // 耐久自然也不会在玩家没进去时被消耗
        for (int i = zones.size() - 1; i >= 0; i--) {
            SafeZone zone = zones.get(i);
            double dx = player.m_20185_() - zone.x;
            double dz = player.m_20189_() - zone.z;
            double dy = player.m_20186_() - zone.y;
            if (dx * dx + dz * dz > ZONE_RADIUS * ZONE_RADIUS
                    || dy < -1.5D || dy > 3.0D) {
                continue;
            }
            if (zone.dead) {
                continue;
            }
            if (zone.timed) {
                // R1767：时间保护圈——站进来的那一拍开始计 10 秒，全程吸收伤害、不扣耐久
                if (zone.absorbUntil == 0L) {
                    zone.absorbUntil = now + ZONE_LIFE;
                }
                if (now < zone.absorbUntil) {
                    return true;
                }
                continue;
            }
            Long last = ZONE_HIT_AT.get(player.m_20148_());
            if (last != null && now - last < 20L) {
                return true;
            }
            ZONE_HIT_AT.put(player.m_20148_(), now);
            zone.hits++;
            player.m_5661_(net.minecraft.network.chat.Component.m_237110_(
                    "hint.maid_smart.angel.zone_hit",
                    Math.min(ZONE_HITS, zone.hits)), true);
            if (zone.hits >= ZONE_HITS) {
                // R1681：先标记、下一拍统一删；同一拍的第二条伤害链路还能被吃掉
                zone.dead = true;
                if (player.m_9236_() instanceof net.minecraft.server.level.ServerLevel server) {
                    server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123748_,
                            zone.x, zone.y + 1.0D, zone.z, 40,
                            1.2D, 1.0D, 1.2D, 0.05D);
                }
                player.m_5661_(net.minecraft.network.chat.Component.m_237115_(
                        "hint.maid_smart.angel.zone_break"), true);
                com.maidsmart.tool.PromaidLog.log("切磋机制",
                        "安全区域被戳破（剩余 " + zones.size() + "）");
            }
            return true;
        }
        return false;
    }

    /**
     * R1670：这一记打向站在安全区域里的玩家（第 5 段）——补伤 / 复位链必须一起让路，
     * 否则「区域吃掉 → 复位链又按预算补回来」就是越挡越痛的另一半。
     */
    private static boolean zoneAbsorbsAngelHit(Player player, DamageSource source) {
        if (player == null || source == null) {
            return false;
        }
        EntityBulletAngel angel = attributedAngel(source);
        if (angel != null && duelProtectionFor(angel) && shieldZoneBlocks(angel, player)) {
            return true;
        }
        // R1681：末影水晶 / 重生锚 / TNT 的爆炸不一定归因到她——安全区一律吃掉
        String msgId = source.m_19385_();
        boolean explosion = msgId != null
                && (msgId.contains("explosion") || "bad_respawn_point".equals(msgId));
        return explosion && inActiveZone(player);
    }


    public static boolean directDuelZoneBlocks(EntityBulletAngel angel, Player player) {
        return angel != null && player != null
                && duelProtectionFor(angel) && shieldZoneBlocks(angel, player);
    }

    public static void directDuelFloor(EntityBulletAngel angel, Player player, float hpBefore) {
        finishIfFloored(angel, player, hpBefore);
    }

    private static Player nearestDuelPlayer(net.minecraft.server.level.ServerLevel server,
                                            EntityBulletAngel angel,
                                            double x, double y, double z, double range) {
        Player best = null;
        double bestSqr = range * range;
        for (Player p : server.m_45976_(Player.class,
                new net.minecraft.world.phys.AABB(x - range, y - range, z - range,
                        x + range, y + range, z + range))) {
            if (!p.m_6084_() || !angel.guardsInDuel(p)) {
                continue;
            }
            double d = p.m_20275_(x, y, z);
            if (d < bestSqr) {
                bestSqr = d;
                best = p;
            }
        }
        return best;
    }
}
