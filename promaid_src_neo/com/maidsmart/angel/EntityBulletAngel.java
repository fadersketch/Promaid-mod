package com.maidsmart.angel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;

/**
 * 枪弹天使（R1313 骨架 / R1314 外模 Boss式复活 + 战前仪式 / R1342 特殊女仆底座）。
 *
 * <p>R1342 起她是**真正的女仆**（继承 {@link 女仆基类}）：promaid 的全部 core 行为、
 * 女仆框架 的举盾 / 吃东西 / 落地水 / 索敌都会自动作用在她身上，不再手写一套战斗链路。
 * 每段只由 {@link AngelLoadout} 换主手与任务，其余全交给女仆自己的状态机。
 *
 * <p>然而她不是玩家的女仆：主人 UUID 是一个**固定哨兵**（没有对应账号，{@code getOwner()}
 * 恒 null），只为了让 {@code MaidScope.owned} 放行；跟随 / 传送 / 魂符 / 女仆列表全部自然空转。
 * 0 态（闲逛）完全无敌，玩家必须手持本模组物品右击三次触发战前对话才会开打；
 * 每段空血进入「外模 Boss式复活」：8 秒无敌、原地回血、把周围生物推开。
 */
public class EntityBulletAngel extends EntityMaid {

    /** 哨兵主人：只用来通过「已认领」判据，永远解析不到在线玩家 */
    public static final UUID SENTINEL_OWNER =
            UUID.fromString("4b756c6c-6574-416e-6765-6c0000000001");

    /** 相位序号：服务端权威；客户端由 {@link AngelStateNetworking} 同步 */
    private int phaseIndex;
    private boolean frostwingActive;
    /** R2044：实际远程发射序号（每次真实射出 +1；未命中同样计数，供逐发后坐动作识别）。 */
    private int rangedShotSeq;
    /** R1421：换段后的持续演出剩余拍数（80 拍，九段各有不同天象） */
    private int phaseFxTicks;
    private int phaseFxIndex;
    /** R1422：第 4 段翅膀的原地锚点（捕获后不再跟着实体移动） */
    private double wingFxX;
    private double wingFxY;
    private double wingFxZ;
    private double wingFxYaw;
    private boolean wingFxSet;
    /** R1421：第 4~9 段转场的真实 Display 道具（光翼/陨星/法阵/圣物/龙柱） */
    private AngelVfx.SetPiece phaseSetPiece;
    private static final int PHASE_FX_TICKS = 120;
    /** 是否在外模 Boss式复活：同上 */
    private boolean reviving;
    /** R1471：本拍是否放宽命中盒（每拍刷新一次，避免在 makeBoundingBox 里反复查相位） */
    private boolean wideHitbox;

    /** 白色发光标记：注册表取 `minecraft:glowing`（原版无队伍时就是白描边） */
    private static MobEffectInstance glowInstance() {
        var glow = BuiltInRegistries.MOB_EFFECT.get(ResourceLocation.fromNamespaceAndPath("minecraft", "glowing"));
        return glow == null ? null
                : new MobEffectInstance(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(glow), 60, 0, false, false);
    }

    @SuppressWarnings("unchecked")
    public EntityBulletAngel(EntityType<? extends EntityMaid> type, Level level) {
        // 女仆基类 的构造器只收 EntityType<女仆基类>；实体注册给的是本类型，运行时同一个对象
        super((EntityType<EntityMaid>) type, level);
        this.setPersistenceRequired();
        // R1357：她不捡地上的东西与经验（女仆框架 的拾取开关关掉，拾取入口也全部重写成空）
        this.setPickup(false);
        super.setOwnerUUID(SENTINEL_OWNER);
        super.setTame(false, false);
        // 空背包只有 6 格可用：先把大背包装上，后 30 格才对任务侧可见
        AngelLoadout.ensureBigBackpack(this);
    }

    private long ownerLockLogTick = Long.MIN_VALUE;

    private void enforceOwnerLock() {
        try {
            UUID rawOwner = super.getOwnerUUID();
            boolean rawTame = super.isTame();
            if (SENTINEL_OWNER.equals(rawOwner) && !rawTame) {
                return;
            }
            super.setOwnerUUID(SENTINEL_OWNER);
            if (rawTame) {
                super.setTame(false, false);
            }
            long now = this.tickCount;
            if (!this.level().isClientSide
                    && (this.ownerLockLogTick == Long.MIN_VALUE
                    || now - this.ownerLockLogTick >= 100L)) {
                this.ownerLockLogTick = now;
                com.maidsmart.tool.PromaidLog.log("枪弹天使",
                        "主人锁定 已恢复哨兵 owner=" + rawOwner + " tame=" + rawTame);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.enforceOwnerLock", t);
        }
    }

    private void logOwnerLockBlock(String action, UUID attempted) {
        try {
            long now = this.tickCount;
            if (!this.level().isClientSide
                    && (this.ownerLockLogTick == Long.MIN_VALUE
                    || now - this.ownerLockLogTick >= 100L)) {
                this.ownerLockLogTick = now;
                com.maidsmart.tool.PromaidLog.log("枪弹天使",
                        "主人锁定 拦截 " + action + " attempted=" + attempted);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.ownerLockLog", t);
        }
    }

    /** R2091：主人恒为哨兵、永不进入驯服态；外部 setOwner/tame 一律拒绝。 */
    @Override
    public UUID getOwnerUUID() {
        return SENTINEL_OWNER;
    }

    @Override
    public boolean isTame() {
        return false;
    }

    @Override
    public void setOwnerUUID(UUID owner) {
        if (owner != null && !SENTINEL_OWNER.equals(owner)) {
            this.logOwnerLockBlock("setOwnerUUID", owner);
        }
        super.setOwnerUUID(SENTINEL_OWNER);
    }

    @Override
    public void setTame(boolean tame, boolean sendTameEvent) {
        if (tame) {
            this.logOwnerLockBlock("setTame", null);
        }
        super.setTame(false, false);
    }

    @Override
    public void tame(Player player) {
        this.logOwnerLockBlock("tame", player == null ? null : player.getUUID());
        this.enforceOwnerLock();
    }

    /** R1471：战斗段在原碰撞箱外再放宽一圈——打中这圈也算打中她。 */
    @Override
    protected AABB makeBoundingBox() {
        AABB box = super.makeBoundingBox();
        if (!this.wideHitbox) {
            return box;
        }
        return box.inflate(0.8D, 0.0D, 0.8D).expandTowards(0.0D, 0.8D, 0.0D);
    }

    /**
     * 假女仆：接口上实现 {@link IMaid}（同权威血量 Boss），让 女仆框架 生态能按女仆对待她；
     * 但模型 id 用自己的，不报 旧模型——避免「针对女仆模型的」模组按模型名把她当成外模去改。
     */
    @Override
    public String getModelId() {
        return "maid_smart:bullet_angel";
    }

    /**
     * R1719：锁人形——任何外部模组 / 模型包想把她切成别的形态（YSM、狐狸等）都不接受。
     * <p>模型包里没有狐狸模型，切过去就只剩空气（低血量那一秒直接消失）。这里不轮询，而是在赋值
     * 入口直接拦：{@link #setModelId}、{@link #setIsYsmModel} 覆写成空操作，{@link #isYsmModel}
     * 恒为 false。这是本模组自己的实体行为，不碰任何外部模组的代码。
     */
    @Override
    public void setModelId(String modelId) {
        // 拒绝：她的模型只由 getModelId() 这个常量决定
    }

    @Override
    public void setIsYsmModel(boolean ysmModel) {
        // 拒绝：她永远不是 YSM 模型
    }

    @Override
    public boolean isYsmModel() {
        return false;
    }


    @Override
    public Mob asEntity() {
        return this;
    }

    /** R1575：待机坐姿由 {@link #tickIdleSit} 控制；其余时候仍然不让女仆任务把她按坐下。 */
    @Override
    public boolean isMaidInSittingPose() {
        return super.isMaidInSittingPose();
    }

    public static AttributeSupplier.Builder createAttributes() {
        // 以普通女仆的属性表为底板，只抬高血量、护甲与韧性；移速 / 攻击力 / 抗击退全部与女仆一致
        // 韧性 12 = 满配下界合金套（每件 +3）
        return EntityMaid.createAttributes()
                .add(Attributes.MAX_HEALTH, AngelRules.phaseHealth())
                .add(Attributes.ARMOR, AngelTuning.armor())
                .add(Attributes.ARMOR_TOUGHNESS, 12.0D);
    }

    /**
     * 她永远没有作息表（哨兵主人不存在）：战斗段强制 WORK，让 女仆框架 的脑启用任务行为
     * （索敌 / 空袭 / 攻击都挂在 WORK 活动上）；非战斗段回 IDLE。
     */
    @Override
    public net.minecraft.world.entity.schedule.Activity getScheduleDetail() {
        return this.getPhase().combat()
                ? net.minecraft.world.entity.schedule.Activity.WORK
                : net.minecraft.world.entity.schedule.Activity.IDLE;
    }

    /** R1788：1~3 段格挡奖励——玩家正面挡下 10 次后她停手 5 秒（100 拍）。 */
    public void registerDuelShieldBlock() {
        registerDuelShieldBlock(false);
    }

    /** R1931：forceDuel 供霜翼枪击的盾牌后门使用，即使关闭切磋保护配置也按切磋格挡计数。 */
    public void registerDuelShieldBlock(boolean forceDuel) {
        if (!AngelRules.duelProtectionFor(this) && !(forceDuel && this.isPlayerDuel())) {
            this.duelShieldBlocks = 0;
            this.shieldBreakStack = null;
            this.shieldBreakCount = 0;
            return;
        }
        int phase = this.getPhase().index();
        // R1788：1~3 段格挡奖励——连续挡 10 次停手 5 秒
        if (phase >= 1 && phase <= 3) {
            if (this.duelAttackPaused()) {
                return;
            }
            // R1878：计数按阶段重置——不再要求「周围没有其它活体」，女仆/宠物在场照常累计
            if (phase != this.duelShieldBlockPhase) {
                this.duelShieldBlockPhase = phase;
                this.duelShieldBlocks = 0;
            }
            if (++this.duelShieldBlocks < 10) {
                return;
            }
            this.duelShieldBlocks = 0;
            this.duelPauseUntil = this.tickCount + 100;
            // R1798：停手当拍中断正在吟唱的法术；不再清目标，索敌与走位继续
            com.maidsmart.combat.MaidSpellCastCompat.stopCasting(this);
            com.maidsmart.tool.PromaidLog.log("切磋·格挡",
                    com.maidsmart.tool.PromaidLog.nameOf(this)
                            + " 连续格挡 10 次 → 停手 5 秒（保持索敌/移动）");
            return;
        }
        // R1869 / R1870：6~9 段——这面盾挡下 100 次天使攻击就强制破盾 30 秒；
        // 破盾效果逐行照抄原版卫道士斧（物品冷却 + 停止举盾 + entityEvent 30）
        if (!AngelTuning.shieldBreakEnable()
                || phase < AngelTuning.shieldBreakPhaseMin()
                || phase > AngelTuning.shieldBreakPhaseMax()) {
            this.shieldBreakStack = null;
            this.shieldBreakCount = 0;
            return;
        }
        Player player = this.challengerPlayer();
        if (player == null || player.isSpectator() || player.isCreative() || this.duelAttackPaused()) {
            return;
        }
        ItemStack use = player.getMainHandItem();
        if (use.isEmpty() || !(use.getItem() instanceof net.minecraft.world.item.ShieldItem)
                || use.getItem() instanceof com.maidsmart.combat.AngelShieldItem
                || !player.isUsingItem() || AngelRules.shieldBroken(player, use)) {
            return;
        }
        if (use != this.shieldBreakStack) {
            this.shieldBreakStack = use;
            this.shieldBreakCount = 0;
        }
        if (++this.shieldBreakCount < AngelTuning.shieldBreakBlocks()) {
            return;
        }
        this.shieldBreakCount = 0;
        this.shieldBreakStack = null;
        if (this.level() instanceof ServerLevel server) {
            AngelRules.breakPlayerShield(server, player, use);
        }
    }

    /**
     * R1798：格挡奖励停手与第 2 段三叉戟攻击 CD 期间，只停攻击，不停移动与索敌。
     * <p>女仆攻击任务在「打不出伤害」时可能停在原地；这里按 10 拍补一次寻路与注视，
     * 目标在近战距离内则不动，避免贴脸推人。
     */
    private void tickDuelKeepMoving(ServerLevel server) {
        if (!this.isPlayerDuel() || this.getTarget() == null || !this.onGround()) {
            return;
        }
        int phase = this.getPhase().index();
        if (phase < 1 || phase > 3) {
            return;
        }
        boolean paused = this.duelAttackPaused();
        boolean cooldown = phase == 2
                && com.maidsmart.combat.MaidTridentSpinBehavior.duelCooldownActive(this);
        if (!paused && !cooldown) {
            return;
        }
        LivingEntity target = this.getTarget();
        this.getLookControl().setLookAt(target, 30.0F, 30.0F);
        if (target.distanceToSqr(this) <= 9.0D) {
            return;
        }
        if (this.tickCount % 10 == 0) {
            this.getNavigation().moveTo(target, 1.0D);
        }
    }

    /** R1788：格挡奖励的停手窗口。只由 1~3 段设置，所以 6~8 段不会误伤。 */
    public boolean duelAttackPaused() {
        return this.tickCount < this.duelPauseUntil;
    }

    /** R1788：6~8 段临时姿态；返回 2~3 时按该段的装备/任务/攻击输出。 */
    public int combatStylePhase() {
        // R1939：客户端用状态包同步的临时姿态段位；服务端用本地 duelStylePhase。
        if (this.level() != null && this.level().isClientSide()) {
            int synced = AngelStateNetworking.stylePhaseOf(this.getId());
            if (synced >= 1) {
                return synced;
            }
        }
        return this.duelStylePhase >= 1 ? this.duelStylePhase : this.getPhase().index();
    }

    public boolean isDuelStyleActive() {
        return this.duelStylePhase >= 1;
    }

    /** R2065：切磋 6~8 段天上飞行 30 秒（600 拍）；三叉戟攻击 10 秒（200 拍）。 */
    private static final int DUEL_STYLE_AIR_TICKS = 600;
    private static final int DUEL_STYLE_TRIDENT_TICKS = 200;

    /**
     * R1788：切磋 6~8 段在「正常段位」与「三叉戟姿态」之间切换。
     * R2065：飞行 30 秒（600 拍）→ 三叉戟 10 秒（200 拍）；到点时若仍在施法，
     * 先延后切换，直到当前这次施法（吟唱/前摇/收招）完成。
     * 姿态期间沿用 2~3 段的装备/任务/地面输出；龙卷风、浮游炮、鞘翅惩罚和爆炸物全部停摆。
     */
    private void tickDuelStyle(ServerLevel server) {
        int phase = this.getPhase().index();
        if (phase < 1 || phase > 3) {
            this.duelShieldBlocks = 0;
        }
        boolean window = AngelRules.duelProtectionFor(this)
                && phase >= 6 && phase <= 8
                && !this.dying && !this.farewell && !this.leaving
                && !this.isReviving() && !this.isIntro();
        if (!window) {
            if (this.duelStylePhase >= 1) {
                this.endDuelStyle(server);
            }
            this.duelStyleTicks = 0;
            return;
        }
        int limit = this.duelStylePhase >= 1
                ? DUEL_STYLE_TRIDENT_TICKS : DUEL_STYLE_AIR_TICKS;
        if (this.duelStyleTicks < Integer.MAX_VALUE) {
            this.duelStyleTicks++;
        }
        if (this.duelStyleTicks >= limit) {
            if (this.duelStyleCasting()) {
                if (this.duelStyleTicks == limit) {
                    com.maidsmart.tool.PromaidLog.log("切磋·姿态",
                            com.maidsmart.tool.PromaidLog.nameOf(this)
                                    + " 施法尚未结束，延后三叉戟切换（当前第 "
                                    + phase + " 段，等待施法完成）");
                }
            } else if (this.duelStylePhase >= 1) {
                this.endDuelStyle(server);
            } else {
                this.beginDuelStyle(server);
            }
        }
        // R1792：没有下地姿态的 6~8 段，永远不许贴到玩家 5 格内
        if (this.duelStylePhase < 1) {
            this.keepDuelDistance();
        }
    }

    /** R2065：是否处于施法期间（ISS 吟唱 / 技能动作窗口 / 原生施法蓄力）。 */
    private boolean duelStyleCasting() {
        return com.maidsmart.combat.MaidSpellCastCompat.isCasting(this)
                || com.maidsmart.angel.AngelSpellAnimations.isActive(this)
                || com.maidsmart.angel.AngelNativeSpells.isCasting(this);
    }

    /**
     * R1792：6~8 段正常飞行姿态与玩家保持至少 5 格。
     * 贴得太近就往反方向弹开，水平推开、保留她自己的高度与升降。
     */
    private void keepDuelDistance() {
        Player player = this.challengerPlayer();
        if (player == null || !player.isAlive()) {
            return;
        }
        double dx = this.getX() - player.getX();
        double dy = this.getY() - player.getY();
        double dz = this.getZ() - player.getZ();
        double distSq = dx * dx + dy * dy + dz * dz;
        if (distSq >= 25.0D) {
            return;
        }
        double dist = Math.sqrt(dx * dx + dz * dz);
        double nx;
        double nz;
        if (dist < 1.0E-4D) {
            // 正上方/正下方：沿她的反朝向推开，避免除零
            double yaw = Math.toRadians(this.getYRot());
            nx = -Math.sin(yaw);
            nz = Math.cos(yaw);
        } else {
            nx = dx / dist;
            nz = dz / dist;
        }
        // R1793：反向推开的同时给一点上抬，避免她贴着玩家头顶或地面横着滑走
        this.setPosInternal(this.getX() + nx * 0.45D, this.getY() + 0.25D,
                this.getZ() + nz * 0.45D);
        Vec3 motion = this.getDeltaMovement();
        this.setDeltaMovement(nx * 0.55D, Math.max(motion.y, 0.35D), nz * 0.55D);
        this.hasImpulse = true;
    }

    private void beginDuelStyle(ServerLevel server) {
        // R1793：落地姿态统一用三叉戟（第 2 段武器），不再在 2/3 段之间随机
        this.duelStylePhase = 2;
        this.duelStyleTicks = 0;
        com.maidsmart.combat.MaidBombing.forget(this.getUUID());
        com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
        // R1789：只换主手武器与攻击任务；龙卷风、饰品、狐火、落雷等全部保留
        AngelLoadout.applyStyleSwap(this, server, this.duelStylePhase);
        AngelTargeting.clear(this);
        com.maidsmart.tool.PromaidLog.log("切磋·姿态",
                com.maidsmart.tool.PromaidLog.nameOf(this) + " 6~8 段临时切到第 "
                        + this.duelStylePhase + " 段攻击方式 10 秒（下地，停用爆炸物）");
        // R1939：立即把临时姿态同步给客户端，别等下一轮 20 拍状态包才换姿势。
        AngelStateNetworking.send(this);
    }

    private void endDuelStyle(ServerLevel server) {
        int was = this.duelStylePhase;
        this.duelStylePhase = -1;
        this.duelStyleTicks = 0;
        if (!this.dying && !this.farewell && !this.leaving && this.getPhase().combat()) {
            int now = this.getPhase().index();
            // R1789：恢复 6~8 段武器/任务/鞘翅，同样不动背包与饰品
            AngelLoadout.restoreStyleSwap(this, server);
            if (now >= 4 && !this.tornadoFxSet) {
                this.spawnTornado();
            }
        }
        com.maidsmart.tool.PromaidLog.log("切磋·姿态",
                com.maidsmart.tool.PromaidLog.nameOf(this) + " 第 " + was
                        + " 段姿态结束，恢复第 " + this.getPhase().index() + " 段");
        // R1939：立即同步恢复后的实际阶段，客户端马上清掉临时姿态姿势。
        AngelStateNetworking.send(this);
    }

    /**
     * 索敌白名单：战斗段内可以打挑战者、挑战者名下的女仆/召唤物，以及一切敌对生物；
     * 战斗段外谁都不打（0 态中立）。必须整个接管——女仆框架 的 {@code 攻击任务接口.canAttack}
     * 明确拒绝一切 Player，而切磋就是打玩家。
     */
    @Override
    public boolean canAttack(LivingEntity target) {
        if (target == null || target == this || !target.isAlive()) {
            return false;
        }
        // R1798：格挡奖励停手窗口不再关掉 canAttack——女仆攻击任务要继续索敌/走位；
        // 真正的出手由 doHurtTarget、枪械/法术/轰炸各自停火。
        // R1619：星之魔女（无决斗补丁）不进入任何索敌——投掷 TNT / 重生锚 / 龙卷链路都由目标驱动
        if (AngelRules.isWitchImmune(target)) {
            return false;
        }
        // R1393：Teto / Khragg 永久排除——女仆框架 自己的索敌目标走这里，光在索敌器里排除不够
        if (AngelHatmod.isSpared(target)) {
            return false;
        }
        // R1544：恐怖生物不吃普通攻击——由定身链路单独处理
        if (AngelTargeting.isHorrorMob(target)) {
            return false;
        }
        // R1644：家具类物品实体（扫帚/椅子/箱子）不是战斗单位——切磋里别锁它们。
        if (AngelTargeting.isFurnitureEntity(target)) {
            return false;
        }
        if (!this.getPhase().combat()) {
            return false;
        }
        // R1375：已经被她定住、只留一血的目标不再算敌人——打下去也是 0 伤害
        if (this.isSpentTarget(target)) {
            return false;
        }
        // 只有玩家挑战这一条链路才会与玩家阵营为敌；
        // 非玩家触发（主动索敌 / 被偷袭）时玩家与友方单位永远不是敌人。
        boolean challenge = this.battleOrigin == 0;
        if (target instanceof Player player) {
            return challenge && this.isChallenger(player) && !player.isCreative() && !player.isSpectator();
        }
        if (this.isChallengerSide(target)) {
            return challenge;
        }
        // R1692：非切磋场次对玩家阵营绝对免战——玩家本人、玩家名下的女仆/宠物/召唤物
        // 即使打过她、进过威胁表，也永远不是目标（切磋场次才按挑战者阵营放行）。
        if (!challenge && isPlayerSide(target)) {
            return false;
        }
        // R1642：威胁表里的单位一律可打——旧版这一段写在「不是威胁」分支里，等于
        // 「刚挨了它一下 → 反而落回 女仆框架 判据被否」，实战就是打两下就停手。
        if (this.isThreat(target)) {
            return true;
        }
        // R1543/R1626：叛军 / 暴动 / 自由女仆用持久化标记表明敌对（不一定实现 Enemy），
        // 不论此刻是不是威胁都必须一致地算敌人。
        if (AngelTargeting.isRebelMaid(target)) {
            return true;
        }
        // R1457：复仇女仆（Love & Loathe 的 RevengeMaidEntity）是 女仆基类 + Enemy。
        if (isPlayerSide(target)) {
            return false;
        }
        if (target instanceof EntityMaid
                && !(target instanceof net.minecraft.world.entity.monster.Enemy)) {
            return false;
        }
        // R1866：TLM 的 EntityMaid.canAttack 会把判定交给当前任务的 IAttackTask#canAttack，
        // 而它只认 Enemy / DefaultMonsterType——phgirl 这类注册为 MONSTER、类却没有实现
        // Enemy 的脚本 Boss 会被一律否掉（风灵把她定住后，天使永远不攻击、目标也丢锁）。
        // 注册类别是 MONSTER 的一律按敌人处理；玩家阵营/受保护/已结算等前面的闸门仍然先生效。
        if (target.getType().getCategory() == net.minecraft.world.entity.MobCategory.MONSTER) {
            return true;
        }
        return super.canAttack(target);
    }

    /** R1855：本模组内部写目标时置位；战斗/坛内期间没有置位的外部写入一律拒绝。 */
    private boolean internalTargetWrite;

    /** R1855：战斗段或坛内锚定期间，她的目标由本模组做主。 */
    public boolean targetAuthorityLocked() {
        if (this.level() == null) {
            return false;
        }
        return this.getPhase().combat() || this.isAltarAnchored();
    }

    /** R1855：本模组写目标——绕过目标主权检查，但仍照常触发事件供兼容模组观察。 */
    public void setTargetInternal(LivingEntity target) {
        if (target != null && (AngelHatmod.isSpared(target) || AngelRules.isWitchImmune(target))) {
            return;
        }
        this.internalTargetWrite = true;
        try {
            super.setTarget(target);
        } finally {
            this.internalTargetWrite = false;
        }
    }

    /** R1855：内部写入标记——事件处理器用来区分本模组写入与外部写入。 */
    boolean isInternalTargetWrite() {
        return this.internalTargetWrite;
    }

    /** R1619：锁目标这一层也拦——外模任务会绕过 canAttack 直接 setTarget。 */
    @Override
    public void setTarget(LivingEntity target) {
        if (target != null && (AngelHatmod.isSpared(target) || AngelRules.isWitchImmune(target))) {
            return; // R1692：永不索敌表压过一切——外模任务也不能把目标写进来
        }
        if (!this.internalTargetWrite && this.targetAuthorityLocked()) {
            return; // R1855：战斗/坛内目标主权——外部模组不得改她的目标（含清空）
        }
        super.setTarget(target);
    }

    /**
     * 玩家阵营：玩家本人，或**玩家名下**的单位（女仆 / 宠物 / 召唤物）。枪弹天使自己不算。
     * <p>R1384：改 public——索敌器必须用同一条判据，否则会把玩家召唤的敌对 Boss
     * 当成野怪接战，然后被「玩家阵营不许参战」的闸门冻成一场谁也打不着谁的哑战。
     * <p>R1392：旧写法是「任何有主的单位」——召唤系仆从模组 的召唤物、护柱都是 {@code Owned}，
     * 主人是外模 Boss这类生物，结果全被当成玩家阵营：她只打外模 Boss本体，柱子和召唤物一概不打。
     * 现在只认同主人是**玩家**的。
     */
    public static boolean isPlayerSide(Entity entity) {
        if (entity instanceof Player) {
            return true;
        }
        if (entity instanceof EntityBulletAngel) {
            return false;
        }
        // R1393：顺着主人链往上找——「附庸的附庸」也是玩家阵营（玩家女仆再召唤的小家伙）
        Entity cursor = entity;
        for (int depth = 0; depth < 4 && cursor instanceof OwnableEntity ownable; depth++) {
            Entity owner = ownable.getOwner();
            if (owner == null || owner == cursor) {
                return false;
            }
            if (owner instanceof Player) {
                return true;
            }
            cursor = owner;
        }
        return false;
    }

    /**
     * R1386：外来的「把她按上什么东西」一律无效——船 / 坐垫 / 别家的扫帚与砍头台 / 各类
     * 强制骑乘机制，{@code startRiding} 在这里整体拦下；只有本模组自己的机制
     * （{@link AngelRidePermit} 放行窗口内：骑乘指挥棒、钓鱼坐垫、携载传送还原）照常。
     * 命中即回一句专属台词（服务端），坐下这一下直接失败。
     */
    @Override
    public boolean startRiding(Entity vehicle, boolean force) {
        if (!com.maidsmart.angel.AngelRidePermit.isAllowed()) {
            this.denyMechanic();
            return false;
        }
        return super.startRiding(vehicle, force);
    }

    /** R1386：也别让任何东西骑到她头上（玩家用武装拴绳上她的那条路走 force，不受这条影响） */
    @Override
    protected boolean canAddPassenger(Entity passenger) {
        return false;
    }

    /**
     * R1386：外来机制被检测到的统一出口——语音 5 秒冷却，多路命中不刷屏。
     * 客户端直接跳过（坐下否决在两端都生效，台词只服务端说）。
     */
    public void denyMechanic() {
        if (this.level().isClientSide) {
            return;
        }
        if (this.tickCount - this.mechanicDenyAt < 100) {
            return;
        }
        this.mechanicDenyAt = this.tickCount;
        this.sayPool("chat.maid_smart.angel.mechanic", 2);
    }

    // ---------------------------------------------------------------- 阶段与复活

    public AngelPhase getPhase() {
        if (this.level().isClientSide) {
            return AngelPhase.of(AngelStateNetworking.phaseOf(this.getId(), this.phaseIndex));
        }
        return AngelPhase.of(this.phaseIndex);
    }

    public boolean isFrostwingActive() {
        if (this.level().isClientSide) {
            return AngelStateNetworking.frostwingOf(this.getId());
        }
        return this.frostwingActive;
    }

    public void setFrostwingActive(boolean active) {
        this.frostwingActive = active;
    }

    /** R2044：服务端状态包读取的实际远程发射序号。 */
    public int rangedShotSeq() {
        return this.rangedShotSeq;
    }

    /** R2044：每次真实射出（寒霜翼或 7 段弓，不论是否命中）递增一次。 */
    public void bumpRangedShotSeq() {
        this.rangedShotSeq++;
    }

    public void setPhase(AngelPhase phase) {
        this.spellBookSyncDone = false;
        this.phaseIndex = phase.index();
        // R1867：回 0 态收场时清掉非切磋狐之梦焰的跨施法叠层。
        if (phase == AngelPhase.IDLE) {
            com.maidsmart.combat.MaidSpellCastCompat.clearFoxStacks(this.getUUID());
        }
        this.standFromIdleSit(); // R1793：进战斗段先起身，坛前坐姿不能带进切磋/战斗
        this.lastPhaseChangeTick = this.tickCount;
        if (!this.level().isClientSide) {
            // R1667：换段重建切磋机制点（第 6 段过载阀；其它段清空）
            AngelRules.onDuelPhase(this, phase.index());
            AngelStateNetworking.send(this);
            this.syncPhaseName();
        }
    }

    public boolean isReviving() {
        if (this.level().isClientSide) {
            return AngelStateNetworking.revivingOf(this.getId(), this.reviving);
        }
        return this.reviving;
    }

    /** R1668：风球压落——强制退出滑翔，原地坐下 10 秒（之后的冷却由机制层计时）。 */
    public void beginWindOrbStun() {
        this.beginDuelStun(200);
    }

    /** R1674：第 9 段「三火齐明」——同一个禁飞/禁 AI/坐下姿态，时长可调。 */
    public void beginDuelStun(int ticks) {
        this.orbStunTicks = Math.max(this.orbStunTicks, ticks);
        com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
        super.setNoAi(true);
        this.setNoGravity(false);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.getNavigation().stop();
        this.setTargetInternal(null);
        this.setNoGravity(true);
        // R1671：被风灵压落——不管离地多高都直接落到地面（旧版 12 格以外的还在半空坐着）
        if (this.level() instanceof ServerLevel server) {
            int gy = server.getHeight(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    net.minecraft.util.Mth.floor(this.getX()),
                    net.minecraft.util.Mth.floor(this.getZ()));
            this.setPosInternal(this.getX(), gy, this.getZ());
            this.rememberUnwindAnchor();
        }
        this.setPose(net.minecraft.world.entity.Pose.SITTING);
    }

    /** R1846：风灵连续命中——在剩余定身时间上叠加，再走一遍压落/坐姿。 */
    public void stackDuelStun(int ticks) {
        int total = Math.max(0, this.orbStunTicks) + Math.max(0, ticks);
        this.orbStunTicks = 0;
        this.beginDuelStun(total);
    }

    /** R1847：切磋拨钟是否正在进行——坛维度的默认黄昏保持逻辑据此让路。 */
    public boolean isDuelTimeActive() {
        return this.duelTimeActive;
    }

    /** R1868：坛维度独立钟的权威值——切磋期间由这只天使接管。 */
    public long duelTimeValue() {
        return this.duelTimeCurrent;
    }

    /** R1671 / R1684：受潮（药水箭 / 碰水 / 雨幕）——30 秒内不开枪、不扔 TNT、不摆水晶/重生锚。 */
    public void markWet() {
        if (this.level().isClientSide) {
            return;
        }
        boolean fresh = this.wetTicks <= 0;
        this.wetTicks = 600; // R1684：20 秒 → 30 秒；一直在水里就一直续，只在刚沾上时打日志
        if (fresh) {
            com.maidsmart.tool.PromaidLog.log("切磋机制", "受潮 → 30 秒内不开枪、不扔 TNT、不摆水晶/重生锚");
        }
    }

    public boolean isWet() {
        return this.wetTicks > 0;
    }

    /** R1677：被玩家打中 → 10 秒无法回血，并清空伤害吸收（黄心）。 */
    public void markNoHeal() {
        if (!this.level().isClientSide) {
            this.noHealTicks = 200;
            this.setAbsorptionAmount(0.0F);
        }
    }

    public boolean isNoHealing() {
        return this.noHealTicks > 0;
    }

    /** R1900：本次命中是否被单发限伤（默认 50）削过——伤害事件端据此跳过这一击的禁疗/抑回。 */
    public boolean hitCappedThisTick() {
        return this.pendingCapHit;
    }

    /** R2084：是否处于单发限伤触发后的 5 秒硬防护窗口（复活期同级的代码级免伤）。 */
    public boolean isCapGuarded() {
        return this.capGuardUntil > 0 && this.tickCount < this.capGuardUntil;
    }

    /** R2087：当前是否处于战斗态自定义受击无敌帧（0.3 秒独立窗口）。 */
    public boolean isCustomHitIFrameActive() {
        return this.customHitIFrameTicks > 0;
    }

    /**
     * R2087：放宽自定义受击无敌帧触发——正常结算、代码级攻击、外部写血/处决/移除/传送/
     * 位置速度篡改等任意战斗态攻击尝试都刷新 0.3 秒独立无敌窗口，并清零原版 20 拍无敌字段。
     */
    public void armCustomHitIFrame(String reason) {
        if (this.level() == null || this.level().isClientSide || !this.getPhase().combat()) {
            return;
        }
        boolean fresh = this.customHitIFrameTicks <= 0;
        this.customHitIFrameTicks = Math.max(this.customHitIFrameTicks, CUSTOM_HIT_IFRAME_TICKS);
        this.invulnerableTime = 0;
        if (fresh && this.tickCount - this.lastIFrameLogTick >= 20) {
            this.lastIFrameLogTick = this.tickCount;
            com.maidsmart.tool.PromaidLog.log("无敌帧", "触发 原因="
                    + (reason == null ? "hit" : reason) + " 拍=" + CUSTOM_HIT_IFRAME_TICKS
                    + " phase=" + this.getPhase().index() + " id=" + this.getId());
        }
    }

    private void armIFrameOnExternalHealthWrite(String reason) {
        if (this.level() == null || this.level().isClientSide
                || AngelGuard.isInternalHealthWrite()
                || this.inHurtPipeline || this.inActuallyHurt) {
            return;
        }
        this.armCustomHitIFrame(reason);
    }

    private void logCustomHitIFrameBlock(String reason) {
        if (this.tickCount - this.lastIFrameBlockLogTick < 40) {
            return;
        }
        this.lastIFrameBlockLogTick = this.tickCount;
        com.maidsmart.tool.PromaidLog.log("无敌帧", "拒绝 原因="
                + (reason == null ? "hit" : reason) + " 剩余=" + this.customHitIFrameTicks
                + " phase=" + this.getPhase().index() + " id=" + this.getId());
    }

    /** R1743：龙卷风拉回的补偿——解除 R1677 的禁疗（回血资格恢复，血量不回滚）。 */
    public void clearNoHeal() {
        if (!this.level().isClientSide) {
            this.noHealTicks = 0;
        }
    }

    /** R1745/R1775/R1837：离风眼太远被传送回风眼那一拍的补偿——
     * 5 秒抗性 V（窗口内不被玩家命中摘除）、解除 R1677 禁疗；100 拍内不重复触发。 */
    private void applyEyeReturnRelief() {
        if (this.tickCount < this.eyeReliefAt) {
            return;
        }
        this.eyeReliefAt = this.tickCount + 100L;
        this.eyeReliefUntil = this.tickCount + 100;
        // R1775：拉回补偿只给抗性与解除禁疗，不再补伤害吸收（黄心会与 R1677 的清吸收互相打架）
        // R1837：出界拉回补偿——总共 5 秒抗性 V（100 拍，amplifier 4 = V）
        this.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE, 100, 4,
                false, true));
        this.clearNoHeal();
    }

    /** R2029：上一次限伤拉回的时刻（拍）——高频 10000 连击不再每拍传送/清动画。 */
    private int capPullAtTick = -1000;

    /**
     * R1900：单发限伤（默认 50）被触发时的应对——给 5 秒抗性 V；本阶段有龙卷风就
     * 立刻拉回风眼，没有龙卷风（1~3 段或未生成）只保留抗性效果。这一击的禁疗由
     * 事件端按 {@link #hitCappedThisTick()} 跳过，这里不处理。
     * R2029：拉回/动作重建按 40 拍节流，且已在风眼附近时不再传送（防连续限伤每拍
     * resetPoseAfterTeleport + 全量 resync 把动画状态机反复清空）。
     */
    private void onDamageCapTriggered(DamageSource source) {
        if (this.level().isClientSide) {
            return;
        }
        if (!this.getPhase().combat() || this.isReviving() || this.dying
                || this.farewell || this.leaving || this.isIntro()) {
            return;
        }
        // R2084：单发限伤触发后 5 秒进入复活期同级的硬防护窗口（事件/管线/写血/传送全部拒绝）。
        this.capGuardUntil = this.tickCount + 100;
        // R2065：回退 R2060 的专武豁免——重锤/长矛/专武弓矢命中照样追加并刷新 5 秒抗性 V。
        this.eyeReliefUntil = this.tickCount + 100;
        this.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE, 100, 4,
                false, true));
        // R2072：每次触发都刷新护盾；客户端按位置替换旧罩，时长与 5 秒抗性 V 同步。
        if (this.level() instanceof ServerLevel capServer) {
            AngelStateNetworking.sendFxImpactFollow(capServer, AngelStateNetworking.newFxId(),
                    this.getId(),
                    this.getX(), this.getY() + this.getBbHeight() * 0.55D, this.getZ(),
                    1.75D, AngelStateNetworking.FX_STYLE_ANGEL_SHIELD,
                    7100 + this.tickCount);
        }
        if (!this.tornadoFxSet || !(this.level() instanceof ServerLevel server)) {
            com.maidsmart.tool.PromaidLog.log("限伤",
                    "单发上限触发 → 5 秒抗性 V（本阶段无龙卷，不传送）");
            return;
        }
        double capDx = this.getX() - this.tornadoFxX;
        double capDz = this.getZ() - this.tornadoFxZ;
        if (this.tickCount - this.capPullAtTick < 40 || capDx * capDx + capDz * capDz <= 4.0D) {
            return;
        }
        this.capPullAtTick = this.tickCount;
        this.permitTeleport(10);
        double trailX = this.getX();
        double trailY = this.getY() + this.getBbHeight() * 0.5D;
        double trailZ = this.getZ();
        this.teleportTo(this.tornadoFxX, this.tornadoFxY, this.tornadoFxZ);
        this.drawPullTrail(this.level(), trailX, trailY, trailZ,
                this.tornadoFxX, this.tornadoFxY + 1.0D, this.tornadoFxZ);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.resetFallDistance();
        this.resetPoseAfterTeleport();
        this.forceTeleportSync(server);
        com.maidsmart.command.MaidResyncCommand.scheduleAutoResync(this);
        com.maidsmart.tool.PromaidLog.log("限伤",
                "单发上限触发 → 传回龙卷风并获 5 秒抗性 V");
    }

    /** R1671：沉默——10 秒内不施法。 */
    public void markSilenced() {
        if (!this.level().isClientSide) {
            this.silenceTicks = 200;
            com.maidsmart.tool.PromaidLog.log("切磋机制", "沉默 → 10 秒内不施法");
        }
    }

    public boolean isSilenced() {
        return this.silenceTicks > 0;
    }

    /**
     * R1671：夺器——随机取走她一件饰品（没有就空栈），并从饰品栏移除。
     * R1695：梦云水晶不可夺——它是第 9 段的核心强度件，被拿走就完全超标。
     */
    public ItemStack stealRandomTrinket() {
        try {
            var baubles = this.getMaidBauble();
            java.util.List<Integer> used = new java.util.ArrayList<>();
            for (int i = 0; i < baubles.getSlots(); i++) {
                ItemStack stack = baubles.getStackInSlot(i);
                if (!stack.isEmpty() && !isDreamCatCrystal(stack)) {
                    used.add(i);
                }
            }
            if (used.isEmpty()) {
                com.maidsmart.tool.PromaidLog.log("切磋机制",
                        "夺器：饰品栏 0 件可夺（槽位 " + baubles.getSlots() + "）");
                return ItemStack.EMPTY;
            }
            int slot = used.get(this.getRandom().nextInt(used.size()));
            ItemStack stolen = baubles.getStackInSlot(slot).copy();
            baubles.setStackInSlot(slot, ItemStack.EMPTY);
            return stolen;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.stealTrinket", t);
            return ItemStack.EMPTY;
        }
    }

    /** R1713：这一拍是万法归一的自损——不走第 9 段的玩家双倍加成。 */
    private boolean unityDrainHit;

    /**
     * R1713：万法归一的自损——15 点按「玩家攻击」的伤害源走一遍 hurt。
     * <p>数值 17 点走完整条伤害管线（护甲 / 抗性 / 减伤照常）；
     * 被无敌帧吞掉的这一拍返回 false，由调用方稍后重试、不计次数。
     */
    public boolean unityDrainBy(Player player) {
        if (player == null || this.level().isClientSide
                || this.isReviving() || this.isIntro() || this.isDying()
                || this.farewell || this.leaving
                || !(this.level() instanceof ServerLevel server)) {
            return false;
        }
        net.minecraft.world.damagesource.DamageSource source = player.damageSources().playerAttack(player);
        // R1718：不再按 15 点补差额——她自己的护甲 / 抗性 / 减伤照常结算，
        // 原始值取 17 点（15 太低、37.5 三下就打死了）。
        try {
            return this.hurt(source, AngelTuning.skill(AngelTuning.counterDamage()));
        } finally {
            this.unityDrainHit = false;
        }
    }

    /**
     * R1779：终段单一倒计时走完——玩家正常切磋胜利：走她的败北演出（切磋倒地），
     * 不再传送回龙卷风播升天死亡。challenger 保留到 {@link #beginDying()} 发包之后，
     * 客户端才能按 duel 位选 angel_duel_fear_fall / angel_duel_fall；演出结束回零态。
     */
    public void beginUnityDefeat(Player player) {
        if (player == null || this.level().isClientSide || this.dying || this.farewell
                || this.leaving || this.isReviving()) {
            return;
        }
        Player online = this.challengerPlayer();
        Player winner = online != null ? online : player;
        // 先清「玩家 1 血留手」记录：演出期间不能再触发一次判胜收尾
        AngelRules.clearFloorGrace(this.challenger);
        com.maidsmart.tool.PromaidLog.log("切磋机制", "归一倒计时结束：判定玩家切磋胜利，"
                + "播切磋败北演出 player=" + winner.getScoreboardName());
        this.defeat(winner.damageSources().playerAttack(winner));
    }

    /** R1695：梦云水晶（万法皆通）——夺器不碰它。 */
    private static boolean isDreamCatCrystal(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (AngelAddonSupport.isFallbackDreamCatCrystal(stack)) {
            return true;
        }
        net.minecraft.resources.ResourceLocation id =
                BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && "touhou_little_maid_spell".equals(id.getNamespace())
                && "dream_cat_crystal".equals(id.getPath());
    }

    /** R1671：她此刻是否被幻化风灵定住（第 8 段夺器的前置条件）。 */
    public boolean isWindOrbStunned() {
        return this.orbStunTicks > 0;
    }

    /** R1674：她此刻是否处于定身（风灵压制 / 三火齐明）——定身时不开枪、不扔 TNT。 */
    public boolean isStunned() {
        return this.orbStunTicks > 0;
    }

    /** R1791：殉道坛生成路径不走 finalizeSpawn，这里补持久化/排班/落地姿势。 */
    public void prepareAltarSpawn() {
        this.setPersistenceRequired();
        this.setNoGravity(false);
        this.setSwimming(false);
        this.setPose(net.minecraft.world.entity.Pose.STANDING);
        this.ensureAllDaySchedule();
    }

    /** R1829：保险指令——把这只天使收手、回满血并钉回坛心。 */
    public void restoreAtAltar(double x, double y, double z) {
        this.resetToIdle();
        this.setPosInternal(x, y, z);
        this.rememberUnwindAnchor();
        this.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        this.setNoGravity(false);
        this.setPose(net.minecraft.world.entity.Pose.STANDING);
        this.applyAngelCore(this.getMaxHealth());
        this.prepareAltarSpawn();
        net.minecraft.nbt.CompoundTag tag = this.getPersistentData();
        tag.putBoolean("PromaidAltarAngel", true);
        tag.putDouble("PromaidAltarX", x);
        tag.putDouble("PromaidAltarY", y);
        tag.putDouble("PromaidAltarZ", z);
    }

    /** R1790：殉道坛中心生成的那只天使——0 态固定在中心。R1842：只认坛维度里的那只。 */
    public boolean isAltarAnchored() {
        net.minecraft.nbt.CompoundTag tag = this.getPersistentData();
        if (!tag.getBoolean("PromaidAltarAngel")) {
            return false;
        }
        if (this.level() instanceof ServerLevel server && AngelAltar.isAltarDimension(server)) {
            return true;
        }
        // 旧主世界坛天使：降为普通天使，并把残留标记压掉，避免它被当成新坛的锚定天使。
        if (!this.level().isClientSide) {
            tag.putBoolean("PromaidAltarAngel", false);
        }
        return false;
    }

    /** R1790：0 态每拍钉回结构中心；R1791 起不再无重力/每拍瞬移，避免悬空待机。 */
    private void tickAltarAnchor() {
        net.minecraft.nbt.CompoundTag tag = this.getPersistentData();
        double ax = tag.getDouble("PromaidAltarX");
        double ay = tag.getDouble("PromaidAltarY");
        double az = tag.getDouble("PromaidAltarZ");
        double[] anchor = AngelAltar.anchor();
        if (anchor != null) {
            ax = anchor[0];
            ay = anchor[1];
            az = anchor[2];
        }
        this.setNoGravity(false);
        double dy = this.getY() - ay;
        double dx = this.getX() - ax;
        double dz = this.getZ() - az;
        // R1797：只在明显偏离时整点送回；小幅离地交给物理落地。
        // 每拍钉死 Y 并清零速度会让 onGround 永远为 false，看上去就是卡在半空不动。
        if (dy > 0.5D) {
            this.setPosInternal(ax, ay, az);
            this.rememberUnwindAnchor();
        } else if (dx * dx + dz * dz > 0.25D) {
            this.setPosInternal(ax, this.getY(), az);
            this.rememberUnwindAnchor();
        }
        net.minecraft.world.phys.Vec3 motion = this.getDeltaMovement();
        // 每拍保留一个向下分量：原地站立时也要靠这一步碰撞把 onGround 置真，
        // 否则速度被清零后落地判定一直为假，客户端看上去就是悬在半空。
        this.setDeltaMovement(0.0D, Math.min(motion.y, -0.08D), 0.0D);
        this.getNavigation().stop();
        this.setTargetInternal(null);
        this.setSwimming(false);
        com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
        if (this.getPose() == net.minecraft.world.entity.Pose.SWIMMING
                || this.getPose() == net.minecraft.world.entity.Pose.FALL_FLYING
                || this.getPose() == net.minecraft.world.entity.Pose.DYING) {
            this.setPose(net.minecraft.world.entity.Pose.STANDING);
        }
    }

    /** R1791：殉道坛天使的切磋场次——允许先走正常败北演出，结束后由锚点送回。 */
    private boolean isAltarDuelFlow() {
        return this.isAltarAnchored() && this.challenger != null && this.battleOrigin == 0;
    }

    /** R1671：立刻解除风灵定身（夺器用）。R1780：解控后 3 秒禁自愈。 */
    public void clearWindOrbStun() {
        this.orbStunTicks = 0;
        this.postStunHealLockUntil = AngelRecoveryRules.postStunHealLockUntil(this.tickCount);
        this.setNoAi(false);
        this.setPose(net.minecraft.world.entity.Pose.STANDING);
    }

    /** R1780：定身刚结束的 3 秒内，自保行为不许进食/喝药，setHealth 也不接受涨血。 */
    public boolean isPostStunHealLocked() {
        return AngelRecoveryRules.postStunHealLocked(this.tickCount, this.postStunHealLockUntil);
    }

    // ---------------- R1713：百器共鸣的夺器浮游物 ----------------

    /** 一轮同时飘几件 / 多久一轮 / 一件最多飘多久 / 飘动范围（格）。 */
    private static final int STEAL_ORB_COUNT = 3;
    private static final long STEAL_ROUND_TICKS = 400L;
    /** R1779：夺器成功把她定住 3 秒（60 tick），复用风灵/切磋共用的定身机制。 */
    private static final int STEAL_STUN_TICKS = 60;
    private static final long STEAL_ORB_LIFE = 380L;
    private static final double STEAL_ORB_SPEED = 0.045D;
    private static final double STEAL_ORB_ROAM = 6.0D;
    private static final String TAG_STEAL_ORB = "PromaidAngelStealOrb";

    /** 一件飘在场上的展示件：ItemDisplay 负责画面，Interaction 负责右键命中。 */
    private static final class StealOrb {
        java.util.UUID displayId;
        java.util.UUID hitId;
        /** 0 = 饰品栏，1 = 背包（包里的补给）。 */
        int source;
        int slot;
        long bornAt;
        double x;
        double y;
        double z;
        /** 出生点：随机游走不许飘出自己的小圈子。 */
        double homeX;
        double homeZ;
        double dirX;
        double dirZ;
        long turnAt;
    }

    private final java.util.List<StealOrb> stealOrbs = new java.util.ArrayList<>();
    private long stealNextAt = -1L;

    /**
     * R1713：切磋第 8 段起，场上周期性飘出几件她的东西——右键抓取就是夺器。
     * <p>可飘的是她身上与包里的真件：饰品栏的饰品 + 背包里的补给（金苹果 / 药水 / 不死图腾 /
     * 烟花 / 箭 ……）。梦云水晶、压缩盒、枪械与弹药盒、各种武器一律不飘。
     * 一轮最多三件，抓走一件后其余的立刻消失，等下个周期。
     */
    public void tickStealOrbs() {
        if (this.level().isClientSide || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        long now = server.getGameTime();
        if (!AngelRules.duelProtectionFor(this) || this.getPhase().index() < 8
                || this.isDying() || this.isFarewell() || this.isReviving()) {
            this.clearStealOrbs(server);
            return;
        }
        for (java.util.Iterator<StealOrb> it = this.stealOrbs.iterator(); it.hasNext(); ) {
            StealOrb orb = it.next();
            Entity display = server.getEntity(orb.displayId);
            if (display == null || !display.isAlive() || now - orb.bornAt > STEAL_ORB_LIFE) {
                this.discardStealOrb(server, orb);
                it.remove();
            }
        }
        if (this.stealNextAt <= 0L) {
            this.stealNextAt = now + 80L;
        }
        if (this.stealOrbs.isEmpty() && now >= this.stealNextAt) {
            this.spawnStealOrbs(server, now);
        }
        for (int i = 0; i < this.stealOrbs.size(); i++) {
            StealOrb orb = this.stealOrbs.get(i);
            Entity display = server.getEntity(orb.displayId);
            if (display == null || !display.isAlive()) {
                continue;
            }
            // R1714：与风灵同款——在场上随机游走，不再绕着她转
            if (now >= orb.turnAt) {
                double turn = server.random.nextDouble() * Math.PI * 2.0D;
                orb.dirX = Math.cos(turn);
                orb.dirZ = Math.sin(turn);
                orb.turnAt = now + 20L + server.random.nextInt(40);
            }
            double nx = orb.x + orb.dirX * STEAL_ORB_SPEED;
            double nz = orb.z + orb.dirZ * STEAL_ORB_SPEED;
            double hx = nx - orb.homeX;
            double hz = nz - orb.homeZ;
            if (hx * hx + hz * hz > STEAL_ORB_ROAM * STEAL_ORB_ROAM) {
                // 飘出自己的小圈子就掉头
                orb.dirX = -orb.dirX;
                orb.dirZ = -orb.dirZ;
                nx = orb.x;
                nz = orb.z;
            }
            orb.x = nx;
            orb.z = nz;
            orb.y = this.stealGroundY(nx, nz) + 0.55D
                    + Math.sin((now + i * 17L) * 0.11D) * 0.18D;
            double x = orb.x;
            double y = orb.y;
            double z = orb.z;
            display.setPos(x, y, z);
            Entity hit = orb.hitId == null ? null : server.getEntity(orb.hitId);
            if (hit != null && hit.isAlive()) {
                hit.setPos(x, y, z);
            }
            if (now % 5L == 0L) {
                server.sendParticles(net.minecraft.core.particles.ParticleTypes.PORTAL,
                        x, y, z, 1, 0.08D, 0.08D, 0.08D, 0.0D);
            }
        }
    }

    private void spawnStealOrbs(ServerLevel server, long now) {
        // 重载 / 上一场残留：先把场上还挂着标记的旧件收掉，避免它们永远飘着
        net.minecraft.world.phys.AABB sweep = this.getBoundingBox().inflate(48.0D);
        for (net.minecraft.world.entity.Interaction stray
                : server.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, sweep)) {
            if (stray.getPersistentData().getBoolean(TAG_STEAL_ORB)) {
                stray.discard();
            }
        }
        for (Display.ItemDisplay stray
                : server.getEntitiesOfClass(Display.ItemDisplay.class, sweep)) {
            if (stray.getPersistentData().getBoolean(TAG_STEAL_ORB)) {
                stray.discard();
            }
        }
        // R1714：可飘的不只是饰品——她包里的补给（金苹果 / 药水 / 图腾 / 烟花 ……）也会飘
        java.util.List<int[]> pool = new java.util.ArrayList<>();
        try {
            var baubles = this.getMaidBauble();
            for (int i = 0; i < baubles.getSlots(); i++) {
                if (!isStealJunk(baubles.getStackInSlot(i))) {
                    pool.add(new int[] {0, i});
                }
            }
            var bag = this.getMaidInv();
            int base = bag instanceof com.maidsmart.box.CompressionBoxMaidInv box
                    ? box.baseSlots() : Math.min(bag.getSlots(), 64);
            for (int i = 0; i < base; i++) {
                if (!isStealJunk(bag.getStackInSlot(i))) {
                    pool.add(new int[] {1, i});
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.spawnStealOrbs", t);
        }
        if (pool.isEmpty()) {
            this.stealNextAt = now + 100L;
            return;
        }
        int count = Math.min(STEAL_ORB_COUNT, pool.size());
        java.util.List<double[]> chosen = new java.util.ArrayList<>();
        for (int k = 0; k < count; k++) {
            int[] pick = pool.remove(server.random.nextInt(pool.size()));
            ItemStack raw = this.stealStackAt(pick[0], pick[1]);
            if (raw.isEmpty()) {
                continue;
            }
            ItemStack shown = raw.copyWithCount(1);
            // R1714：刷新位置同风灵——她周围 12~20 格的地面随机撒点，彼此至少隔 4 格
            double x = this.getX();
            double z = this.getZ();
            for (int attempt = 0; attempt < 12; attempt++) {
                double a = server.random.nextDouble() * Math.PI * 2.0D;
                double r = 12.0D + server.random.nextDouble() * 8.0D;
                x = this.getX() + Math.cos(a) * r;
                z = this.getZ() + Math.sin(a) * r;
                boolean far = true;
                for (double[] picked : chosen) {
                    double ddx = x - picked[0];
                    double ddz = z - picked[1];
                    if (ddx * ddx + ddz * ddz < 16.0D) {
                        far = false;
                        break;
                    }
                }
                if (far) {
                    break;
                }
            }
            chosen.add(new double[] {x, z});
            double y = this.stealGroundY(x, z) + 0.55D;
            Entity display = this.spawnStealDisplay(server, shown, x, y, z);
            if (display == null) {
                continue;
            }
            StealOrb orb = new StealOrb();
            orb.source = pick[0];
            orb.slot = pick[1];
            orb.bornAt = now;
            orb.x = x;
            orb.y = y;
            orb.z = z;
            orb.homeX = x;
            orb.homeZ = z;
            orb.dirX = 0.0D;
            orb.dirZ = 0.0D;
            orb.turnAt = 0L;
            orb.displayId = display.getUUID();
            orb.hitId = this.spawnStealHit(server, x, y, z, orb.displayId);
            this.stealOrbs.add(orb);
        }
        this.stealNextAt = now + STEAL_ROUND_TICKS;
        Entity online = this.challenger == null ? null : server.getEntity(this.challenger);
        if (online instanceof Player p && p.isAlive()) {
            p.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "hint.maid_smart.angel.steal_spawn"), true);
        }
        com.maidsmart.tool.PromaidLog.log("切磋机制", "夺器浮游物 ×" + this.stealOrbs.size()
                + "（右键抓取，下一轮 " + (STEAL_ROUND_TICKS / 20L) + " 秒后）");
    }

    /** 地面高度（箱子 / 雪层这些实体方块之上）。 */
    private double stealGroundY(double x, double z) {
        try {
            return ((ServerLevel) this.level()).getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                        net.minecraft.util.Mth.floor(x), net.minecraft.util.Mth.floor(z));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.stealGroundY", t);
            return this.getY();
        }
    }

    private Entity spawnStealDisplay(ServerLevel server, ItemStack shown,
                                     double x, double y, double z) {
        Display.ItemDisplay item = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, server);
        item.getSlot(0).set(shown);
        CompoundTag displayTag = new CompoundTag();
        displayTag.put("item", shown.save(server.registryAccess()));
        displayTag.putString("item_display", "fixed");
        displayTag.putString("billboard", "center");
        displayTag.putInt("interpolation_duration", 2);
        displayTag.putInt("glow_color_override", 16777045);
        displayTag.putFloat("view_range", 16.0F);
        displayTag.putFloat("width", 1.0F);
        displayTag.putFloat("height", 1.0F);
        displayTag.putBoolean("NoGravity", true);
        displayTag.putBoolean("Invulnerable", true);
        displayTag.putBoolean("Glowing", true);
        item.load(displayTag);
        item.setGlowingTag(true);
        item.setPos(x, y, z);
        CompoundTag tag = ((Entity) item).getPersistentData();
        tag.putBoolean(TAG_STEAL_ORB, true);
        tag.putUUID("PromaidAngelStealOwner", this.getUUID());
        server.addFreshEntity(item);
        return item;
    }

    private java.util.UUID spawnStealHit(ServerLevel server, double x, double y, double z,
                                         java.util.UUID displayId) {
        net.minecraft.world.entity.Interaction hit =
                new net.minecraft.world.entity.Interaction(EntityType.INTERACTION, server);
        CompoundTag hitTag = new CompoundTag();
        hitTag.putFloat("width", 1.2F);
        hitTag.putFloat("height", 1.2F);
        hitTag.putBoolean("response", false);
        hit.load(hitTag);
        hit.setPos(x, y, z);
        CompoundTag data = ((Entity) hit).getPersistentData();
        data.putBoolean(TAG_STEAL_ORB, true);
        data.putUUID("PromaidAngelStealOwner", this.getUUID());
        data.putUUID("PromaidAngelStealDisplay", displayId);
        server.addFreshEntity(hit);
        return hit.getUUID();
    }

    /** R1713：右键了一件飘着的展示件 → 找到它的主人触发夺器。 */
    public static boolean tryGrabStealOrb(Player player, Entity target) {
        if (player == null || target == null || target.level().isClientSide()) {
            return false;
        }
        CompoundTag tag = target.getPersistentData();
        if (!tag.getBoolean(TAG_STEAL_ORB)) {
            return false;
        }
        if (!(target.level() instanceof ServerLevel server)) {
            return false;
        }
        java.util.UUID owner = tag.getUUID("PromaidAngelStealOwner");
        java.util.UUID shown = tag.getUUID("PromaidAngelStealDisplay");
        if (owner == null || shown == null) {
            return false;
        }
        if (server.getEntity(owner) instanceof EntityBulletAngel angel) {
            return angel.grabStealOrb(player, shown);
        }
        return false;
    }

    private boolean grabStealOrb(Player player, java.util.UUID displayId) {
        StealOrb found = null;
        for (StealOrb orb : this.stealOrbs) {
            if (displayId.equals(orb.displayId)) {
                found = orb;
                break;
            }
        }
        if (found == null || !(this.level() instanceof ServerLevel server)) {
            return false;
        }
        if (!AngelRules.duelProtectionFor(this) || this.getPhase().index() < 8
                || !this.guardsInDuel(player) || this.isDying() || this.isReviving()) {
            return true;
        }
        ItemStack stolen = this.takeStealItem(found.source, found.slot);
        if (stolen.isEmpty()) {
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "hint.maid_smart.angel.steal_empty"), true);
            com.maidsmart.tool.PromaidLog.log("切磋机制", "夺器：那一格已经空了");
        } else {
            this.markSilenced();
            this.clearWindOrbStun();
            // R1779：夺器成功定住 3 秒（旧版 1.5 秒）
            this.beginDuelStun(STEAL_STUN_TICKS);
            // R1766：夺器收益上调——30 秒 3 级主力增益，另附迅捷与急迫
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_BOOST, 600, 2, false, true));
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE, 600, 2, false, true));
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.ABSORPTION, 600, 3, false, true));
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.REGENERATION, 600, 1, false, true));
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED, 600, 1, false, true));
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.DIG_SPEED, 600, 1, false, true));
            player.heal(8.0F);
            // R1774：夺到的件直接进玩家背包；背包满则掉在脚下，绝不丢失。
            this.giveStolenItem(player, stolen);
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "hint.maid_smart.angel.steal", stolen.getHoverName()), true);
            com.maidsmart.tool.PromaidLog.log("切磋机制", "夺器 → " + stolen.getHoverName().getString()
                    + "（她立刻解控、10 秒内不施法）");
        }
        this.clearStealOrbs(server);
        this.stealNextAt = server.getGameTime() + STEAL_ROUND_TICKS;
        return true;
    }

    /** 这一格此刻拿来展示的物品（空格与不该飘的都给空栈）。 */
    private ItemStack stealStackAt(int source, int slot) {
        try {
            if (source == 0) {
                var baubles = this.getMaidBauble();
                if (slot < 0 || slot >= baubles.getSlots()) {
                    return ItemStack.EMPTY;
                }
                ItemStack stack = baubles.getStackInSlot(slot);
                return isStealJunk(stack) ? ItemStack.EMPTY : stack;
            }
            var bag = this.getMaidInv();
            if (slot < 0 || slot >= bag.getSlots()) {
                return ItemStack.EMPTY;
            }
            ItemStack stack = bag.getStackInSlot(slot);
            return isStealJunk(stack) ? ItemStack.EMPTY : stack;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.stealStackAt", t);
            return ItemStack.EMPTY;
        }
    }

    /** R1774：把夺到的件放进玩家背包；放不下就掉在玩家脚下，保证物品不丢。 */
    private void giveStolenItem(Player player, ItemStack stack) {
        ItemStack rest = stack.copy();
        if (!player.getInventory().add(rest) && !rest.isEmpty()) {
            player.drop(rest, false);
        }
    }

    /** 取走一件：饰品栏整格收走，背包只抽 1 件。 */
    private ItemStack takeStealItem(int source, int slot) {
        try {
            if (source == 0) {
                var baubles = this.getMaidBauble();
                if (slot < 0 || slot >= baubles.getSlots()) {
                    return ItemStack.EMPTY;
                }
                ItemStack stack = baubles.getStackInSlot(slot);
                if (stack.isEmpty() || isStealJunk(stack)) {
                    return ItemStack.EMPTY;
                }
                ItemStack out = stack.copy();
                baubles.setStackInSlot(slot, ItemStack.EMPTY);
                return out;
            }
            ItemStack out = this.getMaidInv().extractItem(slot, 1, false);
            if (isStealJunk(out)) {
                // 抽到的那一刻这一格变了：原样放回去
                if (!out.isEmpty()) {
                    this.getMaidInv().insertItem(slot, out, false);
                }
                return ItemStack.EMPTY;
            }
            return out;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.takeStealItem", t);
            return ItemStack.EMPTY;
        }
    }

    /**
     * R1714：不该飘的东西——梦云水晶、压缩盒、枪械 / 弹药盒（tacz 全系）、瓶类，
     * 以及任何看起来是武器的物品（刀剑 / 长矛 / 锤 / 三叉戟 / 弓弩）。
     */
    private static boolean isStealJunk(ItemStack stack) {
        if (stack == null || stack.isEmpty() || isDreamCatCrystal(stack)
                || AngelLoadout.isDisplayJunk(stack)) {
            return true;
        }
        if (com.maidsmart.box.CompressionBoxData.isBox(stack)) {
            return true;
        }
        if (com.maidsmart.combat.GunCompat.isAmmoBox(stack)) {
            return true;
        }
        if (stack.getItem() instanceof net.minecraft.world.item.ShieldItem) {
            return true; // R1721：盾是她自己的装备，不进夺器池
        }
        net.minecraft.resources.ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) {
            return false;
        }
        if ("tacz".equals(id.getNamespace())) {
            return true;
        }
        String path = id.getPath();
        if (path.contains("gun") || path.contains("ammo") || path.contains("bullet")
                || path.contains("magazine")) {
            return true;
        }
        String cls = stack.getItem().getClass().getName().toLowerCase(java.util.Locale.ROOT);
        return cls.contains("sword") || cls.contains("spear") || cls.contains("hammer")
                || cls.contains("trident") || cls.contains("bowitem")
                || cls.contains("crossbow") || cls.contains("gunitem");
    }

    /** 收掉场上所有浮游展示件（换段 / 退场 / 被抓住之后）。 */
    public void clearStealOrbs(ServerLevel server) {
        if (server == null) {
            return;
        }
        for (StealOrb orb : this.stealOrbs) {
            this.discardStealOrb(server, orb);
        }
        this.stealOrbs.clear();
    }

    private void discardStealOrb(ServerLevel server, StealOrb orb) {
        if (orb == null) {
            return;
        }
        Entity display = orb.displayId == null ? null : server.getEntity(orb.displayId);
        if (display != null && display.isAlive()) {
            display.discard();
        }
        Entity hit = orb.hitId == null ? null : server.getEntity(orb.hitId);
        if (hit != null && hit.isAlive()) {
            hit.discard();
        }
    }

    /** R1621 / R1662：7/8/9 段玩家承受她**物理**伤害的倍率（50% / 65% / 75% 减伤）。
     *  0.3/0.2/0.1 在满甲 + 回复下几乎是「不掉血」，实测反馈太软；魔法另有口径（不吃这段）。 */
    public float playerTakenScale() {
        if (!this.getPhase().combat()) {
            return 1.0F;
        }
        int p = this.getPhase().index();
        if (p >= 9) {
            return 0.25F;
        }
        return p == 8 ? 0.35F : (p == 7 ? 0.5F : 1.0F);
    }

    private void setReviving(boolean reviving) {
        // 复活被打断（退场 / 指令改态）时，别把绕体物品留在世界里
        if (this.reviving && !reviving && !this.level().isClientSide
                && this.level() instanceof ServerLevel server) {
            this.clearReviveOrbit(server);
            // R1642：正常复活结束保留浮游炮（下次 tick 会因「显示没了」重建，看着就是重播一遍）；
            // 只有退场 / 指令改态这种中途打断才收。
            if (!this.keepFunnelOnReviveEnd) {
                AngelArsenal.clearFunnelGuns(this, server);
            }
            this.keepFunnelOnReviveEnd = false;
        }
        this.reviving = reviving;
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
    }

    public boolean isIntro() {
        if (this.level().isClientSide) {
            return AngelStateNetworking.showPlaying(this.getId(),
                    AngelStateNetworking.STATE_INTRO,
                    AngelStateNetworking.SHOW_INTRO_MAX_MS);
        }
        return this.intro;
    }

    public boolean isDying() {
        if (this.level().isClientSide) {
            return AngelStateNetworking.showPlaying(this.getId(),
                    AngelStateNetworking.STATE_DYING,
                    AngelStateNetworking.SHOW_DYING_MAX_MS);
        }
        return this.guardDyingFlag();
    }

    /** R1419：正在主动送别（鞠躬）——不算死亡，状态单独一路同步。 */
    public boolean isFarewell() {
        if (this.level().isClientSide) {
            return AngelStateNetworking.showPlaying(this.getId(),
                    AngelStateNetworking.STATE_FAREWELL,
                    AngelStateNetworking.SHOW_FAREWELL_MAX_MS);
        }
        return this.guardFarewellFlag();
    }

    /** R1423：0 态被处决后的强制离场——自愈与送别逻辑看到它要让路。 */
    public boolean isLeaving() {
        return this.guardLeavingFlag();
    }

    /** R2002：本模组自己收尾（升天/送别/强制离场/清场）时置位，守卫据此放行。 */
    public boolean isSelfRemoving() {
        return this.guardSelfRemovingFlag();
    }

    /** R2006/R2024：原始状态位读取（守护/自愈专用；值保存在不可被外部布尔反射翻转的位掩码里）。 */
    public boolean guardDyingFlag() {
        return (this.promaidGuardBits & GUARD_DYING) != 0;
    }

    public boolean guardFarewellFlag() {
        return (this.promaidGuardBits & GUARD_FAREWELL) != 0;
    }

    public boolean guardLeavingFlag() {
        return (this.promaidGuardBits & GUARD_LEAVING) != 0;
    }

    public boolean guardSelfRemovingFlag() {
        return (this.promaidGuardBits & GUARD_SELF_REMOVING) != 0;
    }

    public boolean guardRestoreRemovedFlag() {
        return (this.promaidGuardBits & GUARD_RESTORE_REMOVED) != 0;
    }

    private void setGuardSelfRemoving(boolean value) {
        if (value) {
            this.promaidGuardBits |= GUARD_SELF_REMOVING;
        } else {
            this.promaidGuardBits &= ~GUARD_SELF_REMOVING;
        }
    }

    private void setGuardRestoreRemoved(boolean value) {
        if (value) {
            this.promaidGuardBits |= GUARD_RESTORE_REMOVED;
        } else {
            this.promaidGuardBits &= ~GUARD_RESTORE_REMOVED;
        }
    }

    private void setGuardDying(boolean value) {
        if (value) {
            this.promaidGuardBits |= GUARD_DYING;
        } else {
            this.promaidGuardBits &= ~GUARD_DYING;
        }
        this.dying = value;
    }

    private void setGuardFarewell(boolean value) {
        if (value) {
            this.promaidGuardBits |= GUARD_FAREWELL;
        } else {
            this.promaidGuardBits &= ~GUARD_FAREWELL;
        }
        this.farewell = value;
    }

    private void setGuardLeaving(boolean value) {
        if (value) {
            this.promaidGuardBits |= GUARD_LEAVING;
        } else {
            this.promaidGuardBits &= ~GUARD_LEAVING;
        }
        this.leaving = value;
    }

    /** R2024：外部直接改写 removalReason/绕过 setRemoved 时，把被强写的移除标记抹回未移除。 */
    public void guardClearRemovalReason() {
        if (this.level() != null && !this.level().isClientSide && this.isRemoved()) {
            this.unsetRemoved();
        }
    }

    public boolean guardRevivingFlag() {
        return this.reviving;
    }

    /** 给同步包读的状态枚举（服务端权威） */
    int serverState() {
        if (this.dying) {
            return AngelStateNetworking.STATE_DYING;
        }
        if (this.reviving) {
            return AngelStateNetworking.STATE_REVIVING;
        }
        if (this.farewell) {
            return AngelStateNetworking.STATE_FAREWELL;
        }
        return this.intro ? AngelStateNetworking.STATE_INTRO : AngelStateNetworking.STATE_NONE;
    }

    /** 供同步包读取（只服务端有意义） */
    int serverPhaseIndex() {
        return this.phaseIndex;
    }

    /** R1463：复活剩余刻数——BGM 客户端据此提前淡出原版音乐。 */
    int serverReviveTicks() {
        return this.reviving ? this.reviveTicks : 0;
    }

    /** R1938：复活绕体主环槽位数（含专武保留槽）；不在复活返回 0。 */
    int serverOrbitMainCount() {
        return this.reviving ? this.orbitMainCount : 0;
    }

    /** R1938：复活绕体专武槽位；不在复活或无专武槽返回 -1。 */
    int serverOrbitWeaponIndex() {
        return this.reviving ? this.orbitWeaponIndex : -1;
    }

    /** R1765：战斗冷却剩余刻——客户端冷却条用。 */
    int serverRestTicks() {
        return Math.max(0, this.combatCooldown);
    }

    /** R1766：第 9 段扣血链数据（已扣 ×1000 + 距下一次拍数）——客户端倒计时用。 */
    int serverUnityData() {
        return AngelRules.unitySyncData(this);
    }

    /** 供同步包读取（只服务端有意义） */
    boolean serverReviving() {
        return this.reviving;
    }

    /** 这一段还剩几条「不死图腾」：由 {@link AngelLoadout} 在换段时按段发放 */
    public int getTotems() {
        return this.totems;
    }

    public void setTotems(int totems) {
        this.totems = Math.max(0, totems);
    }

    // ---------------------------------------------------------------- 台词

    /** 40 格内播一句：所有台词共用这一个出口（R1575 起先进队列，每拍最多放一条） */
    private void say(String key) {
        if (this.level().isClientSide) {
            return;
        }
        this.voiceNearby(Component.translatable(key), 40.0D);
    }

    /** R1623：关键台词出口——转阶段 / 死亡 / 送别这类一次性节点不吃 2 秒总闸。 */
    private void sayForce(String key) {
        this.sayForce(key, VOICE_PRIO_FORCE);
    }

    /** R1783：带优先级的 force 出口——转阶段用 {@link #VOICE_PRIO_PHASE} 压过同拍的图腾台词。 */
    private void sayForce(String key, int priority) {
        if (this.level().isClientSide) {
            return;
        }
        this.voiceNearbyForce(Component.translatable(key), 40.0D, priority);
    }


    /**
     * R1636：当场说一句（不排队）——退场这类"同一拍就要消失"的路径专用。
     * 旧版 {@link #say} 只是入队，{@code removeSelf} 之后 {@code flushVoice} 再也不会跑，
     * 玩家永远看不到 0 阶段被移除的那句台词。
     */
    private void sayNow(String key) {
        if (this.level().isClientSide || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        net.minecraft.network.chat.Component line = angelSay(
                net.minecraft.network.chat.Component.translatable(key));
        for (Player player : server.players()) {
            if (player.distanceToSqr(this.getX(), this.getY(), this.getZ())
                    <= 40.0D * 40.0D) {
                player.sendSystemMessage(line);
            }
        }
    }

    /** R1750：语音优先级——同一拍攒下的候选只发优先级最高的那条（并列取先入队）。
     * 2 秒总闸已删：限频解决不了同拍多语音，明确优先级才是根治。 */
    private static final int VOICE_PRIO_NORMAL = 0;
    /** 交互反应（喂食 / 摸头 / 调侃）——盖过环境闲聊 */
    private static final int VOICE_PRIO_REACT = 20;
    /** 关键台词（开战 / 收手 / 结算 / 换段） */
    private static final int VOICE_PRIO_FORCE = 100;
    /** R1783：转阶段台词——同一拍里图腾触发与转阶段撞车时，转阶段必须赢。 */
    private static final int VOICE_PRIO_PHASE = 200;

    private static final class VoiceEntry {
        final int priority;
        final Runnable send;

        VoiceEntry(int priority, Runnable send) {
            this.priority = priority;
            this.send = send;
        }
    }

    private final java.util.List<VoiceEntry> voiceQueue = new java.util.ArrayList<>();
    private final java.util.List<VoiceEntry> voiceQueueForce = new java.util.ArrayList<>();

    /** R1583：排队一句必须说出口的台词。 */
    private void voiceSendForce(Player player, Component line) {
        this.voiceSendForce(player, line, VOICE_PRIO_FORCE);
    }

    private void voiceSendForce(Player player, Component line, int priority) {
        if (player == null || this.level().isClientSide || line == null) {
            return;
        }
        this.voiceQueueForce.add(new VoiceEntry(priority,
                () -> player.sendSystemMessage(angelSay(line))));
    }

    /** 排队一句「只给某个玩家」的台词；真正发送在 {@link #flushVoice()} */
    private void voiceSend(Player player, Component line) {
        this.voiceSend(player, line, VOICE_PRIO_NORMAL);
    }

    private void voiceSend(Player player, Component line, int priority) {
        if (player == null || this.level().isClientSide || line == null) {
            return;
        }
        this.voiceQueue.add(new VoiceEntry(priority,
                () -> player.sendSystemMessage(angelSay(line))));
    }

    /** 排队一句「给指定玩家列表」的台词 */
    private void voiceTargets(java.util.List<Player> targets, Component line) {
        this.voiceTargets(targets, line, VOICE_PRIO_NORMAL);
    }

    private void voiceTargets(java.util.List<Player> targets, Component line, int priority) {
        if (targets.isEmpty() || line == null || this.level().isClientSide) {
            return;
        }
        this.voiceQueue.add(new VoiceEntry(priority, () -> {
            for (Player player : targets) {
                player.sendSystemMessage(angelSay(line));
            }
        }));
    }

    /** R1583：排队一句「给指定玩家列表」的关键台词 */
    private void voiceTargetsForce(java.util.List<Player> targets, Component line) {
        this.voiceTargetsForce(targets, line, VOICE_PRIO_FORCE);
    }

    private void voiceTargetsForce(java.util.List<Player> targets, Component line, int priority) {
        if (targets.isEmpty() || line == null || this.level().isClientSide) {
            return;
        }
        this.voiceQueueForce.add(new VoiceEntry(priority, () -> {
            for (Player player : targets) {
                player.sendSystemMessage(angelSay(line));
            }
        }));
    }

    /** 排队一句「附近所有玩家」的台词（沿用 say 的 40 格口径） */
    private void voiceNearby(Component line, double range) {
        this.voiceNearby(line, range, VOICE_PRIO_NORMAL);
    }

    private void voiceNearby(Component line, double range, int priority) {
        if (this.level().isClientSide || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        // R1590：战斗段按领域播报——站得再远，只要在结界里就听得见
        if (this.domainSet && this.getPhase().combat()) {
            this.voiceTargets(this.domainAudience(server), line, priority);
            return;
        }
        double r2 = range * range;
        java.util.List<Player> targets = new java.util.ArrayList<>();
        for (Player player : server.players()) {
            if (player.distanceToSqr(this.getX(), this.getY(), this.getZ()) <= r2) {
                targets.add(player);
            }
        }
        this.voiceTargets(targets, line, priority);
    }

    /** R1583：40 格内播一句关键台词。 */
    private void voiceNearbyForce(Component line, double range) {
        this.voiceNearbyForce(line, range, null, VOICE_PRIO_FORCE);
    }

    /** R1783：带优先级的 40 格关键台词出口（转阶段用）。 */
    private void voiceNearbyForce(Component line, double range, int priority) {
        this.voiceNearbyForce(line, range, null, priority);
    }

    /**
     * R1779：关键台词按范围播报；{@code always} 非空时，无论距离/领域都保证送达
     * （切磋结束的败北台词要无条件发给挑战者）。
     */
    private void voiceNearbyForce(Component line, double range, Player always) {
        this.voiceNearbyForce(line, range, always, VOICE_PRIO_FORCE);
    }

    private void voiceNearbyForce(Component line, double range, Player always, int priority) {
        if (this.level().isClientSide || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        // R1590：关键台词同样按领域播报（开战 / 换段 / 收手）
        if (this.domainSet && this.getPhase().combat()) {
            java.util.List<Player> audience = this.domainAudience(server);
            if (always != null && always.isAlive() && !audience.contains(always)) {
                audience.add(always);
            }
            this.voiceTargetsForce(audience, line, priority);
            return;
        }
        double r2 = range * range;
        java.util.List<Player> targets = new java.util.ArrayList<>();
        for (Player player : server.players()) {
            if (player.distanceToSqr(this.getX(), this.getY(), this.getZ()) <= r2) {
                targets.add(player);
            }
        }
        if (always != null && always.isAlive() && !targets.contains(always)) {
            targets.add(always);
        }
        this.voiceTargetsForce(targets, line, priority);
    }

    /** R1779：挑战者在线的 Player（切磋结束台词无条件送达用）；不在线返回 null。 */
    private Player challengerPlayer() {
        if (this.challenger == null || !(this.level() instanceof ServerLevel server)) {
            return null;
        }
        return server.getServer().getPlayerList().getPlayer(this.challenger);
    }

    /** R1590：战斗台词在领域内全体播报——按「离领域中心」发，不按她的位置。 */
    private java.util.List<Player> domainAudience(ServerLevel server) {
        double r = this.domainRadius();
        java.util.List<Player> pick = new java.util.ArrayList<>();
        for (Player player : server.players()) {
            // R1594：立方结界——轴向判定，站得再远只要在墙内就听得见
            if (Math.abs(player.getX() - this.domainX) <= r
                    && Math.abs(player.getY() - this.domainY) <= r
                    && Math.abs(player.getZ() - this.domainZ) <= r) {
                pick.add(player);
            }
        }
        return pick;
    }

    /**
     * R1750：把这一拍攒下的候选按优先级挑一条发出——关键台词（开战 / 收手 / 结算）
     * 必胜；普通候选里交互反应（喂食 / 摸头）盖过环境闲聊；并列取先入队的一条。
     * 一次事件只会说其中一句。
     */
    private void flushVoice() {
        if (this.voiceQueue.isEmpty() && this.voiceQueueForce.isEmpty()) {
            return;
        }
        if (this.level().isClientSide) {
            this.voiceQueue.clear();
            this.voiceQueueForce.clear();
            return;
        }
        java.util.List<VoiceEntry> pool = this.voiceQueueForce.isEmpty()
                ? this.voiceQueue : this.voiceQueueForce;
        VoiceEntry best = pool.get(0);
        for (VoiceEntry entry : pool) {
            if (entry.priority > best.priority) {
                best = entry;
            }
        }
        this.voiceQueueForce.clear();
        this.voiceQueue.clear();
        best.send.run();
    }

    /**
     * R1568：天使台词统一渲染——粗体白字（普通白字与玩家聊天、系统提示混在一起分不清）。
     * 只作用于她那句台词本身；动作栏提示、指令反馈不走这里。
     */
    static net.minecraft.network.chat.Component angelSay(net.minecraft.network.chat.Component text) {
        if (text instanceof net.minecraft.network.chat.MutableComponent mutable) {
            return mutable.withStyle(net.minecraft.ChatFormatting.BOLD,
                    net.minecraft.ChatFormatting.WHITE);
        }
        return text;
    }

    /** R1697：看到女仆饰品堆太多时的吐槽（每场一次，由规则层触发）。 */
    void sayTrinketMock() {
        this.sayForce("chat.maid_smart.angel.trinketMock");
    }

    /** R1821：切磋里检测到无敌单位时的特殊台词（每场一次，由规则层触发）。 */
    void sayDuelInvincible() {
        this.sayForce("chat.maid_smart.angel.duelInvincible");
    }

    /** R1610：附属枪包专属台词——百器共鸣第一次浮游炮成阵时说（每场一次）。 */
    void sayAddonGunLine() {
        // R1642：当场说——重建那一拍同拍还有别的台词，排队会被随机挑一条 / 2 秒总闸吃掉。
        this.sayPoolNow("chat.maid_smart.angel.addonGun", 2);
    }

    boolean hasSaidAddonGun() {
        return this.addonGunSaid;
    }

    void markAddonGunSaid() {
        this.addonGunSaid = true;
    }

    /** R1552：J 键强制收手——非挑战链路（怪物先手/偷袭）的战斗也允许玩家按 J 解除。 */
    public boolean canForceStandDown() {
        return !this.dying && !this.farewell && !this.leaving
                && this.battleOrigin != 0 && (this.intro || this.getPhase().combat());
    }

    /** R1552：强制解除战斗状态——与「潜行右击叫回来」同一收尾。 */
    public void forceStandDown() {
        // R1583：收手台词不受 2 秒总闸限制
        this.sayPoolForce("chat.maid_smart.angel.mobStop", 3);
        this.resetToIdle();
    }

    /** 从 {@code prefix1..prefixN} 里按牌堆抽一句——R1555：洗牌逐抽、抽完才重洗，不再重复连抽 */
    private void sayPool(String prefix, int count) {
        // R1750：交互反应台词走 REACT 优先级——同拍盖过环境闲聊，但让位给关键台词
        this.voiceNearby(Component.translatable(
                prefix + this.drawDeck(prefix + "#" + count, count)), 40.0D, VOICE_PRIO_REACT);
    }

    /** R1583：抽一句关键台词（开战 / 收手），跳过 2 秒总闸。 */
    /** R1642：当场说一句池中台词——不排队，避免同拍随机与 2 秒总闸把这一句吃掉。 */
    private void sayPoolNow(String prefix, int count) {
        if (this.level().isClientSide || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        net.minecraft.network.chat.Component line = angelSay(
                net.minecraft.network.chat.Component.translatable(
                        prefix + this.drawDeck(prefix + "#" + count, count)));
        for (Player player : server.players()) {
            if (player.distanceToSqr(this.getX(), this.getY(), this.getZ())
                    <= 40.0D * 40.0D) {
                player.sendSystemMessage(line);
            }
        }
    }

    private void sayPoolForce(String prefix, int count) {
        if (this.level().isClientSide) {
            return;
        }
        this.voiceNearbyForce(Component.translatable(
                prefix + this.drawDeck(prefix + "#" + count, count)), 40.0D);
    }

    /**
     * R1574：牌堆抽取——和 Teto 同款的轮流顺序。抽完重洗，重洗后的第一张避开上一张，
     * 闲聊就不会连着重复；每个池子的牌堆互不干扰（键 = 池前缀 + 数量）。
     */
    private int drawDeck(String deckKey, int count) {
        List<Integer> deck = this.sayDecks.get(deckKey);
        if (deck == null || deck.isEmpty()) {
            deck = new ArrayList<>();
            for (int i = 1; i <= count; i++) {
                deck.add(i);
            }
            java.util.Collections.shuffle(deck, new java.util.Random());
            Integer last = this.deckLast.get(deckKey);
            int n = deck.size();
            if (last != null && n > 1 && deck.get(n - 1).intValue() == last.intValue()) {
                java.util.Collections.swap(deck, n - 1, 0);
            }
        }
        int pick = deck.remove(deck.size() - 1);
        this.sayDecks.put(deckKey, deck);
        this.deckLast.put(deckKey, pick);
        return pick;
    }

    /** R1555：带「每玩家每类」冷却的台词——主人反应类共用，防刷屏 */
    void sayCooled(Player player, String prefix, int count, String kind, long cooldown) {
        if (player == null || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        long now = server.getGameTime();
        var perPlayer = this.sayCooledAt.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
        Long last = perPlayer.get(kind);
        if (last != null && now - last < cooldown) {
            return;
        }
        perPlayer.put(kind, now);
        this.voiceSend(player, Component.translatable(
                prefix + this.drawDeck(prefix + "#" + count, count)));
    }

    /** R1765：右键闲聊的同一拍去重（双击交互事件）。 */
    private int lastChatClickTick = -1000;
    /** R1767：举盾自保——抬盾剩余拍数与下一次可再抬的时刻。 */
    private int shieldGuardTicks;
    private int nextShieldGuardAt;
    /** R1869：6~9 段破盾计数——这面盾挡下的天使攻击次数（换盾清零）。 */
    private ItemStack shieldBreakStack;
    private int shieldBreakCount;

    /** R1566：闲聊总闸——右键闲聊 / 聊天指令说说 / 主动反应共用同一冷却桶（每玩家）。 */
    public static final long DIALOGUE_CD = 100L;

    boolean dialogueGate(Player player, long cooldown) {
        if (player == null) {
            return false;
        }
        var perPlayer = this.sayCooledAt.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
        Long last = perPlayer.get("dialogue");
        long now = this.level().getGameTime();
        if (last != null && now - last < cooldown) {
            return false;
        }
        perPlayer.put("dialogue", now);
        return true;
    }

    /** R1555：同 {@link #sayCooled}，带格式化参数（凶手名等） */
    void sayCooledArgs(Player player, String key, String kind, long cooldown, Object... args) {
        if (player == null || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        long now = server.getGameTime();
        var perPlayer = this.sayCooledAt.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
        Long last = perPlayer.get(kind);
        if (last != null && now - last < cooldown) {
            return;
        }
        perPlayer.put(kind, now);
        this.voiceSend(player, Component.translatable(key, args));
    }

    /** R1555：心情档位——≤25 低落 / ≥75 开心 / 其余普通；读时惰性向 50 回归 */
    int moodTier() {
        this.regressMood();
        return this.angelMood <= 25 ? 0 : (this.angelMood >= 75 ? 2 : 1);
    }

    /** R1555：心情增减（钳制 0~100） */
    void addMood(int delta) {
        this.regressMood();
        this.angelMood = Math.max(0, Math.min(100, this.angelMood + delta));
    }

    /** R1555：每个游戏日向 50 回归 (50-值)/8，最多回算 64 天（对齐 hatmod 的做法） */
    private void regressMood() {
        if (!(this.level() instanceof ServerLevel server)) {
            return;
        }
        long day = server.getDayTime() / 24000L;
        if (this.moodRegenDay < 0L) {
            this.moodRegenDay = day;
            return;
        }
        long steps = Math.min(64L, day - this.moodRegenDay);
        if (steps <= 0L) {
            return;
        }
        this.moodRegenDay = day;
        for (long i = 0; i < steps; i++) {
            this.angelMood += (50 - this.angelMood) / 8;
        }
    }

    /**
     * R1791 / R1793：对齐星之魔女的坛前问候——
     * 25 格内首次见面的玩家触发独立初见池；100 格内有玩家时每 60 秒补一句日常闲聊。
     */
    private void tickAltarGreeting(ServerLevel server) {
        if (!this.isAltarAnchored() || this.getPhase().combat() || this.isReviving()
                || this.isIntro() || this.dying || this.farewell || this.leaving) {
            return;
        }
        boolean anyNear = false;
        for (Player player : server.players()) {
            if (player == null || !player.isAlive() || player.isSpectator()) {
                continue;
            }
            double distSq = this.distanceToSqr(player);
            if (distSq <= 10000.0D) {
                anyNear = true;
            }
            if (distSq <= 625.0D) {
                if (this.tryAltarFirstMeet(player)) {
                    this.altarNearPlayers.add(player.getUUID());
                    // R1813：初见也算一次「招呼」，同样吃一个游戏日的再次见面冷却，
                    // 避免刚听完 Win/Flee 台词、走出 30 格再回来就立刻接一句 MeetAgain。
                    this.altarAgainAt.put(player.getUUID(), server.getGameTime());
                    this.altarAmbientTicks = 1200;
                    return;
                }
                // 再次见面：离开 30 格后再回来，且距上次招呼满一个游戏日
                if (this.altarNearPlayers.add(player.getUUID())) {
                    long now = server.getGameTime();
                    Long last = this.altarAgainAt.get(player.getUUID());
                    if (last == null || now - last >= 24000L) {
                        this.altarAgainAt.put(player.getUUID(), now);
                        this.sayPoolForce("chat.maid_smart.angel.altarMeetAgain", 4);
                        this.altarAmbientTicks = 1200;
                    }
                }
            } else if (distSq > 900.0D) {
                this.altarNearPlayers.remove(player.getUUID());
            }
        }
        if (!anyNear) {
            this.altarAmbientTicks = 0;
            return;
        }
        if (this.altarAmbientTicks > 0) {
            this.altarAmbientTicks -= 10;
            return;
        }
        this.sayPool("chat.maid_smart.angel.fan", 4);
        this.altarAmbientTicks = 1200;
    }

    /**
     * R1791：殉道坛天使的初见——玩家第一次走近时用独立台词池。
     * <p>每位玩家只触发一次，记录写进玩家持久子表，跨死亡/重登保留。
     */
    private boolean tryAltarFirstMeet(Player player) {
        if (player == null || !this.isAltarAnchored() || this.getPhase().combat()
                || this.farewell || this.leaving || this.dying) {
            return false;
        }
        net.minecraft.nbt.CompoundTag root =
                ((net.minecraft.world.entity.Entity) player).getPersistentData();
        net.minecraft.nbt.CompoundTag persisted = root.getCompound("PlayerPersisted");
        if (persisted.getBoolean("maid_smart_altar_met")) {
            return false;
        }
        persisted.putBoolean("maid_smart_altar_met", true);
        root.put("PlayerPersisted", persisted);
        // R1807：跨存档记忆决定这一次用初见、重逢、败者还是逃跑者的台词
        AngelAltarMemory.Snapshot before = AngelAltarMemory.recordMeet(
                player.getUUID(), player.getScoreboardName());
        if (before.meets <= 0) {
            this.sayPoolForce("chat.maid_smart.angel.altarMeet", 3);
        } else if ("win".equals(before.last)) {
            // 最近一次是击败她
            this.sayPoolForce("chat.maid_smart.angel.altarRememberWin", 3);
        } else if ("flee".equals(before.last)) {
            // 最近一次是跑出坛外/脱战
            this.sayPoolForce("chat.maid_smart.angel.altarRememberFlee", 3);
        } else if (before.wins > 0) {
            // 旧记忆没有 last 字段，或最近一次是落败：回退到累计胜负
            this.sayPoolForce("chat.maid_smart.angel.altarRememberWin", 3);
        } else if (before.flees > 0) {
            this.sayPoolForce("chat.maid_smart.angel.altarRememberFlee", 3);
        } else {
            this.sayPoolForce("chat.maid_smart.angel.altarRemember", 4);
        }
        return true;
    }

    /** R1555：召唤/重逢问候——按久别、心情、熟度三层选池（玩家侧熟度存持久表） */
    void sayGreeting(Player player) {
        if (player == null) {
            return;
        }
        // R1800：殉道坛天使的初见由 altarMeet 独立池负责，不套用召唤问候
        if (this.isAltarAnchored()) {
            return;
        }
        // R1834：普通天使的跨存档记忆——召唤次数与上次结果写在安装目录，
        // 本存档的熟度计数仍沿用 PlayerPersisted，二者互不覆盖。
        AngelAltarMemory.Snapshot cross = this.level().isClientSide
                ? AngelAltarMemory.Snapshot.EMPTY
                : AngelAltarMemory.recordSummon(player.getUUID(), player.getScoreboardName());
        var root = ((Entity) player).getPersistentData();
        var persisted = root.getCompound("PlayerPersisted");
        int summons = persisted.getInt("maid_smart_angel_summons");
        long lastSummon = persisted.getLong("maid_smart_angel_last_summon");
        boolean newSave = false;
        if (lastSummon <= 0L) {
            newSave = true;
            // 新世界第一次召见她：只要安装目录里有过往历史，就按上次结果说重逢台词，
            // 不再从「初次见面」重新开始。
            if (hasCrossSaveHistory(cross)) {
                this.sayCrossSaveGreeting(cross);
                this.writeSummons(player, summons);
                return;
            }
        } else {
            long gap = System.currentTimeMillis() - lastSummon;
            if (gap >= 86400000L) {
                this.sayPool("chat.maid_smart.angel.greetGap", 2);
                this.writeSummons(player, summons);
                return;
            }
        }
        int tier = this.moodTier();
        if (tier == 0) {
            this.sayPool("chat.maid_smart.angel.greetUpset", 2);
        } else if (tier == 2) {
            this.sayPool("chat.maid_smart.angel.greetHappy", 2);
        } else if (newSave || summons <= 0) {
            // R1691：首次召唤——装了酒狐系列 / 爱憎分明时，用它们专属的开场白；
            // 这两句原本错放在切磋开场池里，现归位到「召唤出来的池子」。
            if (winefoxPresent()) {
                this.voiceNearbyForce(Component.translatable(
                        "chat.maid_smart.angel.startWinefox"), 40.0D);
            } else if (loveLoathePresent() && this.random.nextFloat() < 0.25F) {
                this.voiceNearbyForce(Component.translatable(
                        "chat.maid_smart.angel.startFateful"), 40.0D);
            } else {
                this.sayPool("chat.maid_smart.angel.greetFirst", 2);
            }
        } else if (summons == 1) {
            // R1692：彩蛋开场白也进入「再次见面」池——酒狐 1/4、爱憎分明 1/4。
            if (winefoxPresent() && this.random.nextFloat() < 0.25F) {
                this.voiceNearbyForce(Component.translatable(
                        "chat.maid_smart.angel.startWinefox"), 40.0D);
            } else if (loveLoathePresent() && this.random.nextFloat() < 0.25F) {
                this.voiceNearbyForce(Component.translatable(
                        "chat.maid_smart.angel.startFateful"), 40.0D);
            } else {
                this.sayPool("chat.maid_smart.angel.greetAgain", 2);
            }
        } else {
            this.sayPool("chat.maid_smart.angel.greetFrequent", 2);
        }
        this.writeSummons(player, summons);
    }

    /** R1834：安装目录记忆里是否有这位玩家的任何历史（旧文件可能只有胜负/逃跑）。 */
    private static boolean hasCrossSaveHistory(AngelAltarMemory.Snapshot s) {
        return s != null && (s.summons > 0 || s.meets > 0 || s.duels > 0
                || s.wins > 0 || s.losses > 0 || s.flees > 0);
    }

    /** R1834：普通天使在新世界被召唤——按最近一次切磋结果选跨存档重逢台词。 */
    private void sayCrossSaveGreeting(AngelAltarMemory.Snapshot before) {
        if ("win".equals(before.last)) {
            this.sayPoolForce("chat.maid_smart.angel.angelRememberWin", 3);
        } else if ("flee".equals(before.last)) {
            this.sayPoolForce("chat.maid_smart.angel.angelRememberFlee", 3);
        } else {
            this.sayPoolForce("chat.maid_smart.angel.angelRemember", 4);
        }
    }

    /** R1555：熟度计数 +1 与上次召唤时刻写回（持久子表，跨死亡保留） */
    private void writeSummons(Player player, int summons) {
        var persisted = ((Entity) player).getPersistentData().getCompound("PlayerPersisted");
        persisted.putInt("maid_smart_angel_summons", summons + 1);
        persisted.putLong("maid_smart_angel_last_summon", System.currentTimeMillis());
        ((Entity) player).getPersistentData().put("PlayerPersisted", persisted);
    }

    /** 只对某一个人说一句（切磋里的喊话只该挑战者听见） */
    private void sayTo(Player player, String prefix, int count) {
        if (player == null) {
            return;
        }
        this.voiceSend(player, Component.translatable(
                prefix + this.drawDeck(prefix + "#" + count, count)));
    }

    /**
     * 非玩家链路开战：记来源、锁目标、说该链路自己的开场白，**没有前摇**直接进第 1 段。
     * <p>R1357：两类非玩家来源各有一套语音池——
     * 主动索敌用 {@code mobStart}（「不请自来的客人」），被偷袭用 {@code ambush}（「连招呼都不打」）。
     * 这条链路里玩家与友方单位永远不是敌人（玩家也打不到她）。
     */
    private void beginHostileBattle(LivingEntity target, String pool, int count) {
        if (target == null || !target.isAlive() || target.isSpectator()) {
            return;
        }
        this.challenger = null;
        this.battleOrigin = 2;
        // R1842：敌对生物开战也先清一次坛内残留（每场一次，不再每 tick 扫）。
        if (this.isAltarAnchored() && this.level() instanceof ServerLevel purgeServer) {
            AngelAltar.purgeHostiles(purgeServer);
        }
        this.openDomain();
        this.lastCombatTick = this.tickCount;
        this.setTargetInternal(target);
        AngelTargeting.record(this, target);
        this.glowSeen.clear();
        if (pool != null) {
            this.sayPool(pool, count); // R1691：复仇台词已经说过时传 null，不再叠一句
        }
        this.enterPhase(1);
        this.speakPhaseLine();
    }

    /** 开场白按战斗来源分流：敌对生物 / 三次右击各有各的说法 */
    private String startPool() {
        return switch (this.battleOrigin) {
            case 2 -> "chat.maid_smart.angel.mobStart";
            default -> "chat.maid_smart.angel.intro";
        };
    }

    /**
     * R1585：装了酒狐系列（牧场 / 屠夫 / 酒狐 delight）任何一个，开场白换成固定的那句。
     * 只影响玩家右击三次发起的挑战；她主动索敌 / 被偷袭仍用各自的池子。
     */
    private static boolean winefoxPresent() {
        net.neoforged.fml.ModList mods = net.neoforged.fml.ModList.get();
        return mods.isLoaded("winefox_ranch")
                || mods.isLoaded("winefox_butcher")
                || mods.isLoaded("winefox_delight")
                || mods.isLoaded("maid_dismemberment");
    }

    /** R1598：装了 爱憎分明（Love & Loathing，modid=callresponse）→ 普通开场白概率替换。 */
    private static boolean loveLoathePresent() {
        return net.neoforged.fml.ModList.get().isLoaded("callresponse");
    }

    /** 闲话池：1~5 / 7~22；R1555：心情档追加专属句；R1574：牌堆轮流，不重复 */
    private String idleKey(Player player) {
        // R1800：殉道坛天使只有闲聊用独立池；其余台词与普通召唤共用
        if (this.isAltarAnchored()) {
            return "chat.maid_smart.angel.altar.idle" + this.drawDeck("altar#idle", 12);
        }
        int tier = this.moodTier();
        if (tier == 0 && this.random.nextFloat() < 0.25F) {
            return "chat.maid_smart.angel.moodLow" + this.drawDeck("moodLow#4", 4);
        }
        if (tier == 2 && this.random.nextFloat() < 0.25F) {
            return "chat.maid_smart.angel.moodHigh" + this.drawDeck("moodHigh#4", 4);
        }
        int idx = this.drawDeck("idle#plain", IDLE_PLAIN.length);
        return "chat.maid_smart.angel.idle" + IDLE_PLAIN[idx - 1];
    }

    // R1585：闲聊池扩到 21 条（1~5 / 7~22），牌堆轮完才重洗
    private static final int[] IDLE_PLAIN = {1, 2, 3, 4, 5, 7, 8, 9, 10, 11, 12,
            13, 14, 15, 16, 17, 18, 19, 20, 21, 22};

    /** R1802：切磋开始——从坛内当前的黄昏倒拨回早上（时间倒流），不顺着夜色绕到第二天。 */
    private void beginDuelTime(ServerLevel server) {
        // R1868：坛维度用自己的钟（0 日起算），不读主世界 dayTime，绝对天数也不跟主世界走。
        long now = AngelAltar.isAltarDimension(server)
                ? AngelAltar.altarDayTime(server) : server.getDayTime();
        long base = now - Math.floorMod(now, 24000L);
        // 坛维度非切磋时由独立钟钉在黄昏；从这里往 1000 递减，客户端看到黄昏倒流成白天。
        long start = AngelAltar.isAltarDimension(server) ? base + AngelAltar.ALTAR_DUSK : now;
        this.duelTimeActive = true;
        this.duelTimeRestoring = false;
        this.duelTimeStart = start;
        this.duelTimeCurrent = start;
        this.duelTimeFrom = start;
        this.duelTimeTo = base + 1000L;
        this.duelTimeTicks = 0;
        this.duelTimeTotal = 60;
        this.tickDuelTime(server);
    }

    /** R1802：每次复活期间把时间推到下一段的目标——3→4 到黄昏，4 段之后留在黑夜。 */
    private void beginReviveDuelTime(ServerLevel server, int nextPhase) {
        if (!this.duelTimeActive || this.duelTimeRestoring) {
            return;
        }
        long base = this.duelTimeStart - Math.floorMod(this.duelTimeStart, 24000L);
        this.duelTimeFrom = this.duelTimeCurrent;
        this.duelTimeTo = duelTimeTarget(base, nextPhase);
        this.duelTimeTicks = 0;
        this.duelTimeTotal = Math.max(1, AngelRules.REVIVE_TICKS);
    }

    /** R1802：最后一段败北——在倒地演出里把时间逐步拨回开战那一刻。 */
    private void beginRestoreDuelTime(ServerLevel server, int ticks) {
        if (!this.duelTimeActive) {
            return;
        }
        this.duelTimeFrom = this.duelTimeCurrent;
        this.duelTimeTo = this.duelTimeStart;
        this.duelTimeTicks = 0;
        this.duelTimeTotal = Math.max(1, ticks);
        this.duelTimeRestoring = true;
    }

    /** R1802：过渡期间线性拨钟，其余时间每拍写同一个值把时间钉住。 */
    private void tickDuelTime(ServerLevel server) {
        if (!this.duelTimeActive) {
            return;
        }
        if (this.duelTimeTicks < this.duelTimeTotal) {
            this.duelTimeTicks++;
            long span = this.duelTimeTo - this.duelTimeFrom;
            this.duelTimeCurrent = this.duelTimeFrom + Math.round(
                    span * (this.duelTimeTicks / (double) this.duelTimeTotal));
        } else {
            this.duelTimeCurrent = this.duelTimeTo;
        }
        server.setDayTime(this.duelTimeCurrent);
        // R1803：原版只在每 20 拍同步一次时间，过渡期会在客户端按秒跳；逐拍补发，
        // 与 ProjectE 时间洪流怀表「每拍小步拨钟」的连续感一致。
        // R1868：坛维度改由 AngelAltar 每拍发独立钟的专用包（客户端 tick 末尾写回），
        // 不再发原版时间包——原版那条 20 拍一次的主世界时间包压不住后到的。
        if (!AngelAltar.isAltarDimension(server)) {
            this.pushDuelTime(server);
        }
    }

    /** R1803：把当前切磋时间逐拍推给同一维度的玩家，消掉原版 20 拍一次的台阶。 */
    private void pushDuelTime(ServerLevel server) {
        if (server.getServer() == null) {
            return;
        }
        server.getServer().getPlayerList().broadcastAll(
                new ClientboundSetTimePacket(server.getGameTime(), this.duelTimeCurrent,
                        server.getGameRules().getBoolean(
                                net.minecraft.world.level.GameRules.RULE_DAYLIGHT)),
                server.dimension());
    }

    /** R1802：收场——无论演出有没有播完，都把时间落回开战那一刻并解除钉住。 */
    private void endDuelTime(ServerLevel server) {
        if (!this.duelTimeActive) {
            return;
        }
        this.duelTimeActive = false;
        this.duelTimeRestoring = false;
        this.duelTimeCurrent = this.duelTimeStart;
        server.setDayTime(this.duelTimeStart);
        this.pushDuelTime(server);
    }

    private static long duelTimeTarget(long base, int phase) {
        return switch (phase) {
            case 2 -> base + 4000L;
            case 3 -> base + 8000L;
            case 4 -> base + 12000L;
            case 5 -> base + 14000L;
            case 6 -> base + 16000L;
            case 7 -> base + 18000L;
            case 8 -> base + 20000L;
            case 9 -> base + 22000L;
            default -> base + 1000L;
        };
    }

    /** 第三次战前对话后由交互入口调用（玩家触发：有前摇，玩家及其友方单位是敌人） */
    public void challenge(Player player) {
        // R1730：结束战斗后 30 秒内不开新的一场——给一句提示，不再直接开战
        if (this.combatCooldown > 0) {
            this.voiceSendForce(player, Component.translatable(
                    "chat.maid_smart.angel.duelRest"));
            return;
        }
        this.challenger = player.getUUID();
        // R1854 / R1869：新的一场切磋从零开始计破盾次数
        this.shieldBreakStack = null;
        this.shieldBreakCount = 0;
        // R1842：清场从「每 tick」降为「每次开战一次」——维度里只有坛体，不再需要持续抹怪。
        if (this.isAltarAnchored() && this.level() instanceof ServerLevel purgeServer) {
            AngelAltar.purgeHostiles(purgeServer);
        }
        // R1821：新的一场切磋重置「已吐槽」标记（饰品 / 无敌单位各最多一次）
        AngelRules.resetDuelMocks(this);
        // R1660：新的一场切磋重新给一次「第一次压到 1 血留手」
        AngelRules.clearFloorGrace(player.getUUID());
        this.battleOrigin = 0;
        // R1834：普通天使的切磋也写跨存档记忆，不再只限坛天使
        if (!this.level().isClientSide) {
            AngelAltarMemory.recordDuel(player.getUUID());
        }
        if (this.level() instanceof ServerLevel timeServer) {
            this.beginDuelTime(timeServer);
        }
        this.openDomain();
        this.breakoutSaid = false;
        this.altarExitSaid = false;
        this.altarAirExitSince = -1L;
        this.duelMemoryRecorded = false;
        this.lastCombatTick = this.tickCount;
        this.setTargetInternal(player);
        this.beginIntro();
        // R1799：切磋开始——隐藏光源按复活次数逐步补满，结束时全部清掉
        if (this.isAltarAnchored() && this.level() instanceof ServerLevel altarServer) {
            AngelAltar.beginDuelLights(altarServer);
        }
    }

    /**
     * 开场：先摆一个亮相（客户端播 {@code pre_parallel0}），期间不动、不还手、仍然免伤；
     * 演出结束后才真正进入第 1 段并放开战斗。
     */
    public void beginIntro() {
        if (this.getPhase().combat() || this.intro || this.dying) {
            return;
        }
        this.intro = true;
        this.introTicks = AngelRules.INTRO_TICKS;
        this.idleTicks = 0;
        // 亮相期间 target 会被每拍清掉：先把开战目标存起来，亮相结束再放回去
        this.introTarget = this.getTarget();
        if (this.introTarget != null
                && (!this.introTarget.isAlive() || this.introTarget.isSpectator())) {
            this.introTarget = null;
        }
        this.applyAngelCore(this.getMaxHealth());
        this.getNavigation().stop();
        // R1410：mobStart 池有 4 条（intro 只有 3 条），按池子长度取，第 4 条不再躺尸
        // R1583：开战台词不受 2 秒总闸限制
        // R1691：酒狐 / 爱憎分明的彩蛋开场白只属于「召唤首次见面」，切磋开场回到普通池。
        this.sayPoolForce(this.startPool(), this.battleOrigin == 2 ? 4 : 3);
        if (this.level() instanceof ServerLevel server) {
            // R1440：新一场挑战 = 发光历史清零，第一段的东西重新亮一次
            this.glowSeen.clear();
            server.playSound(null, this.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                    SoundSource.PLAYERS, 0.9F, 0.7F);
            this.reviveRing(server, 3.0D);
            // 鞠躬期间把背包里的东西静态摆一圈，让玩家先看清这一场她带了什么
            this.spawnIntroShowcase(server);
        }
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
    }

    /** 头顶 2~5 格内有顶（任意一层是方块）+ 周围两圈至少 8 面是方块 → 认定「封闭空间」 */
    private boolean detectEnclosure(ServerLevel server) {
        BlockPos base = this.blockPosition();
        boolean ceiling = false;
        for (int dy = 2; dy <= 5; dy++) {
            if (!server.getBlockState(base.above(dy)).isAir()) {
                ceiling = true;
                break; // 找到天花板即可（旧版要求 2~4 全实心，正常房间永远判不出来）
            }
        }
        if (!ceiling) {
            return false;
        }
        int solid = 0;
        for (int dy = 0; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    if (!server.getBlockState(base.offset(dx, dy, dz)).isAir()) {
                        solid++;
                    }
                }
            }
        }
        return solid >= 8;
    }

    /** 除第 0、4 段外，每进一段判一次封闭；R1459 起破障改为第 5 段常驻，这里只记录判定结果。 */
    private void checkPhaseEnclosure(ServerLevel server) {
        int index = this.getPhase().index();
        if (index <= 0 || index == 4) {
            return;
        }
        if (!this.detectEnclosure(server)) {
            return;
        }
        boolean first = !this.breakout;
        if (first) {
            this.breakoutTicks = 0;
        }
        this.breakout = true;
        // R1459：破障台词只在第 5 段起第一次真的拆到方块时说，这里不再提示
    }

    private void tickIntro() {
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.getNavigation().stop();
        this.setTargetInternal(null);
        // R1403：鞠躬时脸朝玩家——过场姿势不能背对镜头
        // R1482：头/身体一起转（旧版只转头，YSM 外模下身体仍背对玩家）
        if (this.level() instanceof ServerLevel server) {
            this.facePoseTarget(server, 30.0F);
            this.lockPoseFacing();
            // R1444：入场动画——展示物逐拍从她体内升到环位
            this.tickIntroShowcaseEntrance(server);
        }
        if (this.level() instanceof ServerLevel server) {
            // R1406：死亡光柱倒放——开场鞠躬前摇用同一套粒子，从光里收回来
            float done = 1.0F - this.introTicks / (float) AngelRules.INTRO_TICKS;
            AngelVfx.introGather(server, this, done);
        }
        if (--this.introTicks <= 0) {
            if (this.level() instanceof ServerLevel server) {
                // R1444：鞠躬结束，背包展示逐拍沉回体内再移除（出场动画）
                this.beginIntroShowcaseExit();
            }
            LivingEntity keep = this.introTarget;
            this.introTarget = null;
            this.intro = false;
            this.enterPhase(1);
            // 亮相前锁定的目标（玩家或敌对生物）放回去，进第 1 段就直接接战
            if (keep != null && keep.isAlive() && !keep.isSpectator()) {
                this.setTargetInternal(keep);
            }
            this.speakPhaseLine();
            if (this.level() instanceof ServerLevel server) {
                // R1406：鞠躬结束，身体这才真正转过来
                this.facePoseTarget(server, 180.0F);
                this.lockPoseFacing();
                this.reviveRing(server, AngelRules.REVIVE_PUSH_RADIUS);
            }
        }
    }

    /**
     * R1403：过场姿势（鞠躬 / 复活）时把 yaw / 身体 / 头一起慢慢转向「该看的人」。
     * 优先挑战者（玩家），没有就 introTarget / phaseTarget，再没有就 32 格内最近的玩家。
     * R1406：headOnly = 只转头——鞠躬时身体不动，等动作结束再由调用方整身转过来。
     */
    private void facePoseTarget(ServerLevel server, float step) {
        this.facePoseTarget(server, step, false);
    }

    private void facePoseTarget(ServerLevel server, float step, boolean headOnly) {
        LivingEntity look = null;
        if (this.challenger != null) {
            net.minecraft.world.entity.Entity online = server.getEntity(this.challenger);
            if (online instanceof LivingEntity living && living.isAlive()) {
                look = living;
            }
        }
        if (look == null && this.introTarget != null && this.introTarget.isAlive()) {
            look = this.introTarget;
        }
        if (look == null && this.phaseTarget != null && this.phaseTarget.isAlive()) {
            look = this.phaseTarget;
        }
        if (look == null) {
            double best = 32.0D * 32.0D;
            for (net.minecraft.server.level.ServerPlayer player : server.players()) {
                if (player.isSpectator()) {
                    continue;
                }
                double d2 = player.distanceToSqr(this.getX(), this.getY(), this.getZ());
                if (d2 < best) {
                    best = d2;
                    look = player;
                }
            }
        }
        if (look == null) {
            return;
        }
        double dx = look.getX() - this.getX();
        double dz = look.getZ() - this.getZ();
        if (dx * dx + dz * dz < 1.0E-4) {
            return;
        }
        float want = (float) (Math.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F;
        if (headOnly) {
            float turnHead = net.minecraft.util.Mth.wrapDegrees(want - this.yHeadRot);
            turnHead = Math.max(-step, Math.min(step, turnHead));
            this.yHeadRot += turnHead;
            return;
        }
        float cur = this.getYRot();
        float turn = net.minecraft.util.Mth.wrapDegrees(want - cur);
        turn = Math.max(-step, Math.min(step, turn));
        this.setYRot(cur + turn);
        this.yBodyRot = cur + turn;
        this.yHeadRot = cur + turn;
    }

    /**
     * R1798：过场鞠躬/复活时把身体与头钉在同一朝向，并把上一拍朝向一起对齐。
     * <p>只写当前值会留下插值差；0 态注视/走动在鞠躬时写头，模型就会左右小幅乱动。
     */
    private void lockPoseFacing() {
        float yaw = this.getYRot();
        this.yBodyRot = yaw;
        this.yHeadRot = yaw;
        this.yBodyRotO = yaw;
        this.yHeadRotO = yaw;
        this.yRotO = yaw;
    }

    /** 0 态主动索敌：附近有敌对生物就锁定它、说「不请自来」那套词、**不摆亮相**直接进第 1 段 */
    private void tryAutoEngage() {
        if (!(this.level() instanceof ServerLevel server) || this.getPhase().combat()
                || this.intro || this.dying || this.combatCooldown > 0) {
            return;
        }
        // 只对敌对生物主动索敌：玩家走近不会自动开战，玩家要打就三次右击。
        // R1383：扫描口径直接套女仆索敌（发现 50 格 / 0.5 秒限频 / 视线门），
        // 不再自己写一个 16 格的 Monster 循环——那个半径太短，敌人退两步就"看不见"。
        LivingEntity mob = AngelTargeting.discover(this);
        if (mob != null) {
            this.beginHostileBattle(mob, "chat.maid_smart.angel.mobStart", 4);
        }
    }

    /**
     * R1383：挑战者还算"在场"吗——同维度、在线、活着、64 格内。
     * 不看游戏模式：创造 / 旁观之外也一样，只要能看见她就还在打。
     */
    private boolean challengerNearby() {
        if (this.challenger == null || !(this.level() instanceof ServerLevel server)) {
            return false;
        }
        net.minecraft.world.entity.Entity online = server.getPlayerByUUID(this.challenger);
        return online instanceof Player p && p.isAlive() && !p.isSpectator()
                && this.distanceToSqr(p.getX(), p.getY(), p.getZ()) <= 64.0D * 64.0D;
    }

    /**
     * R1806：切磋限定在殉道坛结构内。挑战者跑出结构 → 立即收场并喊「跑了？」，
     * 不再等 30 秒脱战判定；回到场内后重置，下一次再跑出去还会触发。
     * <p>R1836：被重锤/风暴垂直击飞到坛顶以上不算立刻逃跑，给 3 秒落回或飞回；
     * 超时仍未返回才按离场判负。水平出界、掉到坛底以下仍是立即离场。
     */
    private boolean challengerLeftAltar() {
        if (!this.isAltarDuelFlow() || !(this.level() instanceof ServerLevel server)) {
            return false;
        }
        // 坛体未加载/未就绪时无从判定范围，宁可不触发
        if (Double.isNaN(AngelAltar.ceilingY())) {
            return false;
        }
        Player player = this.challengerPlayer();
        if (player == null || !player.isAlive() || player.isSpectator()) {
            return false;
        }
        // R1842：跨维度传送（指令/传送门）后坐标可能恰好还在坛体范围内，不能算「还在场内」。
        if (!player.level().dimension().equals(server.dimension())) {
            return !this.altarExitSaid;
        }
        int arena = AngelAltar.duelArenaState(server, player.getX(), player.getY(),
                player.getZ());
        if (arena == AngelAltar.DUEL_ABOVE) {
            // R1836：被垂直击飞出坛顶不算立刻逃跑——给 3 秒落回/飞回，超时才判负
            long now = server.getGameTime();
            if (this.altarAirExitSince < 0L) {
                this.altarAirExitSince = now;
                com.maidsmart.tool.PromaidLog.log("切磋",
                        "挑战者被击飞出坛顶 → 3 秒内返回仍继续");
                return false;
            }
            if (now - this.altarAirExitSince < ALTAR_AIR_EXIT_GRACE_TICKS) {
                return false;
            }
            com.maidsmart.tool.PromaidLog.log("切磋",
                    "挑战者飞出坛顶超过 3 秒未返回 → 判负");
            return !this.altarExitSaid;
        }
        this.altarAirExitSince = -1L;
        if (arena == AngelAltar.DUEL_IN) {
            this.altarExitSaid = false;
            return false;
        }
        // 水平出界或掉到坛底以下：立即离场
        return !this.altarExitSaid;
    }

    /** R1806：挑战者跑出结构——喊「跑了？」并立即收场，不再等 30 秒脱战。 */
    private void stopDuelForAltarExit() {
        this.altarExitSaid = true;
        this.memoryDuelFlee(this.challenger);
        this.sayPool("chat.maid_smart.angel.fled", 1);
        com.maidsmart.tool.PromaidLog.log("切磋", "挑战者跑出殉道坛结构 → 逃跑语音并立即收场");
        this.endBattle();
    }

    /** R1807：跨存档切磋结果——一场只记一次，胜/负/逃跑先到先记。R1834：普通天使同样记录。 */
    private void memoryDuelWin(UUID id) {
        if (id == null || this.duelMemoryRecorded || this.level().isClientSide) {
            return;
        }
        this.duelMemoryRecorded = true;
        AngelAltarMemory.recordWin(id);
    }

    private void memoryDuelLoss(UUID id) {
        if (id == null || this.duelMemoryRecorded || this.level().isClientSide) {
            return;
        }
        this.duelMemoryRecorded = true;
        AngelAltarMemory.recordLoss(id);
    }

    private void memoryDuelFlee(UUID id) {
        if (id == null || this.duelMemoryRecorded || this.level().isClientSide) {
            return;
        }
        this.duelMemoryRecorded = true;
        AngelAltarMemory.recordFlee(id);
    }

    /**
     * R1385：来到不同维度时报到一次。她的世界是玩家召唤来的，跟着玩家跨维度走——
     * 每换一次维度说一句（dim1..3），读档落在同一维度则不重复。首次出现（lastDimension
     * 为空）只记录不说话：那句场合交给召唤台词。
     */
    private void tickDimensionLine() {
        ResourceLocation dim = this.level().dimension().location();
        if (this.lastDimension == null) {
            this.lastDimension = dim;
            return;
        }
        if (this.lastDimension.equals(dim)) {
            return;
        }
        this.lastDimension = dim;
        this.sayPool("chat.maid_smart.angel.dim", 3);
    }

    /**
     * R1383 / R1384 / R1388：看见 Teto 或 Khragg 的虚影——都不动手，各说各的话（Teto 10 分钟 / Khragg 1 分钟冷却；R1574 起首见即触发）。
     * <p>R1388：**0 态也扫**。原来只在战斗段里调，虚影站她旁边半天也不出一句；Khragg 的
     * AI 又只跟玩家较劲（{@code isAngryAt} 只认玩家），基本不会真打她，等于两处触发都够不着。
     * 现在只要在 32 格内看见就说（Khragg 常在后撤，半径比 Teto 放宽一档）。
     */
    private void tickTetoNotice() {
        if (this.tickCount % 100 != 0) {
            return;
        }
        // R1406：Teto 只是彩蛋——10 分钟才允许喊一次（原来 10 秒一次，太吵）
        if (this.tickCount - this.tetoTalkAt >= 12000) {
            LivingEntity teto = AngelHatmod.nearest(this, 24.0D, AngelHatmod::isTeto);
            if (teto != null) {
                this.tetoTalkAt = this.tickCount;
                this.sayPool("chat.maid_smart.angel.teto", 3);
                return;
            }
        }
        if (this.tickCount - this.khraggTalkAt >= 1200) {
            LivingEntity khragg = AngelHatmod.nearest(this, 32.0D, AngelHatmod::isKhragg);
            if (khragg != null) {
                this.khraggTalkAt = this.tickCount;
                this.sayPool("chat.maid_smart.angel.khragg", 1);
            }
        }
    }

    /**
     * R1383：0 态被 Teto 吸引。套女仆被蛋糕吸引那一套（TemptGoal）：走近、站住、
     * 转头看人；走路与站着都会自然带出 walk / idle 动画，不需要额外姿势。
     */
    private void tickTetoAdmire() {
        LivingEntity teto = AngelHatmod.nearest(this, 12.0D, AngelHatmod::isTeto);
        if (teto == null) {
            this.tetoAdmireTicks = 0;
            return;
        }
        this.tetoAdmireTicks++;
        double sqr = this.distanceToSqr(teto.getX(), teto.getY(), teto.getZ());
        if (sqr > 6.25D) {
            this.getNavigation().moveTo(teto.getX(), teto.getY(), teto.getZ(), 0.55D);
        } else {
            this.getNavigation().stop();
        }
        this.getLookControl().setLookAt(teto, 30.0F, 30.0F);
        if (this.tickCount - this.tetoTalkAt >= 12000) {
            this.tetoTalkAt = this.tickCount;
            this.sayPool("chat.maid_smart.angel.teto", 3);
        }
    }

    /**
     * 第 4 段起的滑翔兜底（只对天使生效）：
     * <ul>
     *   <li>丢目标时先把挑战者重新设为 target（她飞高后经常把玩家甩出索敌范围）；</li>
     *   <li>仍然没有目标：每拍收 18% 水平惯性并强制下沉，不再朝最后那个方向一直飞；</li>
     *   <li>比目标高 36 格以上：压住竖直速度，避免烟花一路把她顶到天上。</li>
     * </ul>
     */
    private void tickFlightGuard(ServerLevel server) {
        if (this.getPhase().index() < 4 || this.onGround() || !this.isFallFlying()) {
            this.airLostTicks = 0;
            return;
        }
        LivingEntity target = this.getTarget();
        if (target == null || !target.isAlive()) {
            target = null;
            if (this.challenger != null) {
                // R1666：走 duelTarget——挑战者切创造时它会换成他名下的单位
                LivingEntity pick = this.duelTarget();
                if (pick != null && this.distanceToSqr(pick) <= 128.0D * 128.0D) {
                    this.setTargetInternal(pick);
                    target = pick;
                }
            }
            // R1357：仍然没有目标就套用女仆自己的空袭索敌（FlightTargeting）
            if (target == null) {
                LivingEntity found = com.maidsmart.combat.FlightTargeting.resolve(this);
                if (found != null && found.isAlive()) {
                    this.setTargetInternal(found);
                    target = found;
                }
            }
        }
        Vec3 motion = this.getDeltaMovement();
        if (target == null) {
            this.airLostTicks++;
            this.getNavigation().stop();
            this.setDeltaMovement(motion.x * 0.82D, Math.min(motion.y, -0.08D), motion.z * 0.82D);
            return;
        }
        this.airLostTicks = 0;
        if (this.getY() - target.getY() > 36.0D) {
            this.setDeltaMovement(motion.x, Math.min(motion.y, -0.12D), motion.z);
        }
    }

    /**
     * R1382：她是「放出来就动手」的个体，排班只能是全天。女仆框架 的
     * MaidUpdateActivityFromSchedule 会按白班 / 夜班把她按回 REST——白班在夜里、
     * 夜班在白天都会站着不动。释放、读档、归位各校一次。
     */
    private void ensureAllDaySchedule() {
        if (this.level().isClientSide) {
            return;
        }
        if (this.getSchedule() != com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule.ALL) {
            this.setSchedule(com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.MaidSchedule.ALL);
        }
    }

    /** R1423：复活起飞锚点（4 段起先升半格，结束落回原位） */
    private double reviveBaseX;
    private double reviveBaseY;
    private double reviveBaseZ;
    /** 开场演出（权威血量 Boss式亮相，约 1.5 秒） */
    private boolean intro;
    /** R1561：从存档读出来的（不是本次生成）——一世界一只的闸门只拦新生成 */
    private boolean loadedFromDisk;
    /** R1863：读档后的第一拍补给检查——只在缺件/书单为空时重发本段装备 */
    private boolean loadoutPending;
    /** R1864：连续吟唱计数（每 20 拍 +20）——超过 10 秒视为法术模组卡住 */
    private int spellCastTicks;
    private int introTicks;
    /** 退场演出（死亡动作播完再消失） */
    private boolean dying;
    private int dyingTicks;
    /** R1419：玩家主动送别（鞠躬、说话、粒子消失；不算死亡） */
    private boolean farewell;
    private int farewellTicks;
    /** R1419：0 态被绕过 hurt 的手段强制处决——说完一句直接消失，无动作 */
    private boolean leaving;
    /**
     * R2024：生命周期守卫状态位（int 掩码；外部按 boolean/remove/dead 名字反射改字段碰不到）。
     * bit0=selfRemoving，bit1=restoreRemoved，bit2=dying，bit3=farewell，bit4=leaving。
     */
    private int promaidGuardBits;
    private static final int GUARD_SELF_REMOVING = 1;
    private static final int GUARD_RESTORE_REMOVED = 1 << 1;
    private static final int GUARD_DYING = 1 << 2;
    private static final int GUARD_FAREWELL = 1 << 3;
    private static final int GUARD_LEAVING = 1 << 4;
    /** R1419/R1420：复活绕体的真实物品实体（下一段装备样本；出体→环绕→回体） */
    private final List<UUID> reviveOrbitIds = new java.util.ArrayList<>();
    /** 【R1425】绕体物品的物品栈快照（与 reviveOrbitIds 同下标对齐）——外模把绕体
     *  打没/摘没时按同物品、同编号同拍重建，复活演出不再缺件（建模"打没"）。 */
    private final List<ItemStack> reviveOrbitStacks = new java.util.ArrayList<>();
    /** R1429：每一枚绕体物的环号（0 主环 / 1 法术书环），与 UUID 列表同下标。 */
    private final List<Integer> reviveOrbitRings = new java.util.ArrayList<>();
    /** R1440：每一枚绕体物是否发光（与 reviveOrbitIds 同下标）——只标本次新出现的物品。 */
    private final List<Boolean> reviveOrbitGlow = new java.util.ArrayList<>();
    /** R1440：已经亮过相的物品键。复活绕体只给本次新出现的物品上发光。 */
    private final java.util.Set<String> glowSeen = new java.util.HashSet<>();
    /** R1440：开场鞠躬期间静态展示背包物品的实体（鞠躬结束即收，不旋转、不收放） */
    private final List<UUID> introShowcaseIds = new java.util.ArrayList<>();
    /** R1444：与 introShowcaseIds 同下标的最终悬浮高度——入场动画从更低处升到这里 */
    private final List<Double> introShowcaseTargetY = new java.util.ArrayList<>();
    /** R1444：出场动画的剩余拍数（>0 时每拍下沉一格，走完再移除） */
    private int introExitTicks;
    /** R1938：主环槽位数（含为专武保留的槽；书/法术图标另计）——主环按这个数均分整圈。 */
    private int orbitMainCount;
    /** R1938：主环实际生成的物品数（书/图标槽位计算用，不受保留槽影响）。 */
    private int orbitMainItemCount;
    /** R1938：主环里为阿瓦契尔保留的槽位；-1 = 未保留专武槽。 */
    private int orbitWeaponIndex = -1;
    /** 读档后第一次服务端 tick 清理上一局遗留的绕体物品 */
    private boolean orbitPurged;
    /** 这一段的「不死图腾」条数：≥2 段每段一条，扣完才走复活换段 */
    private int totems;
    /** 是否因缺模组跳过过某一段（终局台词会改成「没使出全力」） */
    private boolean skippedPhase;
    /** 第 4 段起滑翔中连续丢目标的拍数（用于压住「一直朝一个方向飞」） */
    private int airLostTicks;
    /** 开战时检测到封闭空间：这场战斗里她会直接清掉挡路的方块 */
    private boolean breakout;
    /** R1453：本次破障已经持续多少拍——上限 200 拍，避免一场战斗把整片地形啃空。 */
    private int breakoutTicks;
    /** R1459 / R1560：第 5 段起拆掉的方块 → 战斗结束或她消失时统一放回（只存 State）。 */
    private final java.util.List<BrokenBlock> brokenBlocks = new java.util.ArrayList<>();
    /** R1459：这一场战斗是否已经说过「首次拆墙」的台词。 */
    private boolean breakoutSaid;
    private static final int BREAK_MIN_PHASE = 5;
    /** R1459：连续使用物品的拍数——超过 10 秒强制收手，防盾/矛蓄力卡死按住挥臂层。 */
    private int useItemHoldTicks;
    private static final int USE_ITEM_HOLD_LIMIT = 200;
    /** R1788：切磋 1~3 段连续正面格挡计数；满 10 次停手 5 秒。 */
    private int duelShieldBlocks;
    private int duelShieldBlockPhase = -1;
    private int duelPauseUntil;
    /** R1788/R2065：6~8 段飞行 30 秒 / 三叉戟攻击 10 秒循环；-1 = 正常。 */
    private int duelStylePhase = -1;
    private int duelStyleTicks;
    /** R2061/R2063：上一拍已同步的坠星落锤视觉状态（0/1/2），进入/离开当拍立即补发状态包。 */
    private int maceLeapStateSynced;
    /** R2063：切磋施法期间把实体世界位置钉在进入施法时的锚点。 */
    private boolean castPositionLocked;
    private double castAnchorX;
    private double castAnchorY;
    private double castAnchorZ;

    /** 一块待还原的方块：只记原位置与原状态（R1560 起不再按拍数到期）。 */
    private static final class BrokenBlock {
        final BlockPos pos;
        final BlockState state;

        BrokenBlock(BlockPos pos, BlockState state) {
            this.pos = pos;
            this.state = state;
        }
    }
    /** 亮相期间暂存的索敌目标（target 每拍会被清空，亮相结束再放回去） */
    private LivingEntity introTarget;

    private UUID challenger;
    /** R1806：切磋中挑战者跑出殉道坛结构时，「跑了？」只喊一次（回到场内再重置）。 */
    private boolean altarExitSaid;
    /** R1836：被重锤/风暴击飞出坛顶后开始计时的游戏时间；-1 表示当前不在高度宽限内。 */
    private long altarAirExitSince = -1L;
    /** R1836：飞出坛顶后允许返回的宽限——3 秒（60 游戏刻）。 */
    private static final long ALTAR_AIR_EXIT_GRACE_TICKS = 60L;
    /** R1807：本次切磋的跨存档结果只记一次（胜/负/逃跑先到先记）。 */
    private boolean duelMemoryRecorded;
    private int idleTicks;
    /** R1785：0 态「完全初始化」倒计时（60 拍 = 3 秒）。 */
    private int idleReinitTicks;
    /** R1785：完全初始化日志上限（避免每 3 秒刷屏）。 */
    private int idleReinitLogs;
    /** R1798：坛天使 0 态定期复位的日志上限。 */
    private int altarRecheckLogs;
    /** R1798：0 态无条件完全初始化的间隔计数（20 × 3 秒 = 60 秒）。 */
    private int idleFullReinitTicks;
    private int reviveTicks;
    private long calmHintTick;
    private int duelWonTick = -1;
    /** R1494：判胜后 2 秒内持续灭火——玩家站在火里也会被反复点燃 */
    private int duelExtinguishTicks;
    /** 判负收手后的静默期：期间不再因挨打重新开战，并周期性清仇恨 */
    private int combatCooldown;
    /** R1368：战斗中连续「离最近玩家太远」的拍数（折返传送用） */
    private int farTicks;
    /** R1368：一次折返传送后的冷却拍数 */
    /** R1368：一次折返传送后的冷却拍数（R1555 随行传送与聊天「回来」共用） */
    int tpCooldown;
    /**
     * R1623：她自己发起的传送放行窗口。R1505 在 moveTo 头把战斗段的瞬移整条吞掉
     * （为了挡石磨拖拽），连召回 / 回风眼 / 复活落位也一起吞了——实机表现就是
     * 「她只回话、不动」。放行窗口只覆盖我们自己发起的那几拍。
     */
    private int teleportPermitTicks;

    /** R1668：风球压制剩余拍数——期间禁飞、禁 AI、坐姿。 */
    private int orbStunTicks;

    /** R1671：受潮剩余拍数（药水箭 / 碰水）——期间不开枪、不扔 TNT。 */
    private int wetTicks;
    /** R1677：被玩家打中后的禁疗计时（10 秒）与上一拍血量（用来把回血拍回去）。 */
    private int noHealTicks;
    /** R1900：当前这次命中是否被单发限伤（默认 50）削过——仅本次伤害事件期间为真。 */
    private boolean pendingCapHit;
    private boolean externalZeroPending;
    private long externalZeroTick = -1L;
    /** R1780：风灵/夺器定身结束后的禁自愈截止拍（60 tick = 3 秒），防止 AI 一恢复就立刻进食喝药。 */
    private int postStunHealLockUntil;
    /** R1780：正在结算的原始伤害源；setHealth 非正数收口时交给 resolveLethal，保留击杀者判定。 */
    private DamageSource lethalHitSource;
    /** R1780：同拍致命结算去重——外模 setHealth(0)+die / hurt+remove 只算一次。 */
    private int lastLethalResolveTick = -1;
    /** R2022：最近一次玩家左键攻击她（AttackEntityEvent）的玩家与拍，供无来源神器直写血归回玩家路径。 */
    private UUID recentPlayerAttackId;
    private int recentPlayerAttackTick = -1;
    /** R1745：被传送回风眼补偿的再触发时刻（100 拍窗口 = 抗性 5 秒）。 */
    private long eyeReliefAt;
    /** R1837：拉回补偿抗性的保护截止拍——窗口内玩家命中不摘抗性，确保 5 秒 V 真正生效。 */
    private int eyeReliefUntil;
    /** R2084：单发限伤触发后的 5 秒硬防护截止拍（复活期同级的代码级免伤）。 */
    private int capGuardUntil;
    private float lastHealth;
    private boolean lastHealthSet;
    /** R2004：待反射的外部代码攻击载荷（原来源与原伤害量；<0 表示致死类代码攻击）。 */
    private DamageSource codeReflectSource;
    private float codeReflectAmount;
    /** R1671：沉默剩余拍数（反向符文圈 / 夺器 / 玩家法术命中）——期间不施法。 */
    private int silenceTicks;
    /** R1793：坛前闲聊冷却（10 拍一步；1200 = 60 秒），对齐星之魔女的 ambient 计时。 */
    private int altarAmbientTicks;
    /** 已在 25 格内打过招呼的玩家：离开 30 格后才算下一次“见面” */
    private final java.util.Set<java.util.UUID> altarNearPlayers = new java.util.HashSet<>();
    /** 每位玩家上次“再次见面”的游戏刻，避免反复进出刷台词 */
    private final java.util.Map<java.util.UUID, Long> altarAgainAt = new java.util.HashMap<>();

    /** R1623：放行接下来几拍的 moveTo（她自己发起的传送）。 */
    public void permitTeleport(int ticks) {
        this.teleportPermitTicks = Math.max(this.teleportPermitTicks, ticks);
    }

    /** R1623：当前是否处于自己的传送放行窗口。 */
    public boolean teleportPermitted() {
        return this.teleportPermitTicks > 0;
    }

    /** R1368：拴绳台词的冷却拍数 */
    private int leashTalkCooldown;
    private final Map<UUID, RetiredAlly> retiredAllies = new HashMap<>();
    private final Map<UUID, Integer> challengeClicks = new HashMap<>();
    private final Map<UUID, Long> lastFeedTick = new HashMap<>();
    /** R1579：喂食时临时拿在手里的那一口（手 + 到期收掉的拍数） */
    private InteractionHand feedHand;
    private int feedHandUntil;
    /** R1765：出生去重查过了吗（只查一次；重复实体自散） */
    private boolean spawnDedupChecked;
    /** R1766：鞘翅起飞宽限——上次起飞起 30 秒内不吃鞘翅惩罚 */
    private static final int ELYTRA_GRACE_TICKS = 600;
    private boolean challengerWasGliding;
    private long elytraGraceUntil;
    /** R1774：本次起飞是否已经报过「还剩 5 秒」——每次起飞重置，只提醒一次 */
    private boolean elytraWarned5s;
    /** R1775：挑战者上一拍是否已在风眼 128 格外——只在越界边沿触发一次回收/补偿。 */
    private boolean challengerWasOutsideEye;
    /** R1588：最近一次「天使自喂链路」接手的拍——守卫层据此判断别回收自己那一口 */
    private int selfFeedTick = -1000;
    /** R1753：上一口「飞天自食」的拍号（5 秒一口，见 tickAerialEat） */
    private long aerialEatAt = -1000L;
    private final Map<UUID, Long> lastGiftTick = new HashMap<>();
    /** R1555：台词牌堆（同池洗牌逐抽，抽完才重洗——防重复连抽） */
    private final Map<String, List<Integer>> sayDecks = new HashMap<>();
    /** R1574：每个牌堆上一次抽到的号——重洗后首抽避开它，防跨轮重复 */
    private final Map<String, Integer> deckLast = new HashMap<>();
    /** R1555：带冷却的台词（按玩家 → kind → 上次时刻） */
    private final Map<UUID, Map<String, Long>> sayCooledAt = new HashMap<>();
    /** R1750：喂食分类的「首见」记录已删——门类台词每次都出（见 offerFood） */
    /** R1555：心情（0~100，默认 50）——喂食 ±、被打 −8、每天向 50 回归；存档随身 */
    private int angelMood = 50;
    private long moodRegenDay = -1L;
    /** R1544：被天使按住的恐怖生物——UUID → 最后一次被按住的世界时间 */
    private static final Map<UUID, Long> HORROR_PINNED = new HashMap<>();
    /** R1378：被"管女仆"道具点到时的调侃冷却（同一个人 2 秒内不重复刷屏） */
    private final Map<UUID, Long> lastControlDenyTick = new HashMap<>();
    /** R1807：巴掌彩蛋单独计时——右键拒绝不再吃掉这一句。 */
    private final Map<UUID, Long> lastSlapTick = new HashMap<>();
    /** R1379：第 4 段起夜里的白光源（minecraft:light 光块，跟着她走） */
    private net.minecraft.core.BlockPos selfLightPos;
    /** R1379：第 2 段雷雨的原始天气快照（离开这一段时还回去） */
    private boolean stormOwned;
    private boolean stormWasRaining;
    private boolean stormWasThundering;
    /** R1377：刚跟她交互过的玩家（她要转头看人、原地站住几秒，算是对玩家的回应） */
    private UUID focusPlayer;
    private int focusTicks;
    /** R1435：送别期间要一直面向的那位玩家（UUID），鞠躬离场时身体也朝他。 */
    private UUID farewellPlayer;
    /** R1438：战斗结束时挑战者已死——记下 UUID，等她复活后再把天使传过去。 */
    /** R1435：受击诊断日志的上一次打印拍（10 拍限频）。 */
    private int lastDamageLogTick = -100;
    /** R1822：无敌来源伤害归零日志的上一次打印拍（2 秒限频）。 */
    private int lastInvincibleBlockLogTick = -100;
    /** R1883：创造玩家在切磋里打她的入口日志限频（40 拍）。 */
    private int lastCreativeDuelLogTick = -100;
    /** R2035：自定义受击无敌帧——0.3 秒（6 拍）内的后续伤害直接拒绝，独立于原版无敌字段。 */
    private static final int CUSTOM_HIT_IFRAME_TICKS = 6;
    /** R2035：自定义受击无敌帧剩余拍数（服务端权威，逐拍递减）。 */
    private int customHitIFrameTicks;
    /** R2087：无敌帧触发/拒绝诊断日志节流拍。 */
    private int lastIFrameLogTick = -1000;
    private int lastIFrameBlockLogTick = -1000;
    /** R1805：当前是否在 super.hurt 管线的同步调用里——直调 actuallyHurt 的外模入口不走这条。 */
    private boolean inHurtPipeline;
    /** R2002：是否在 super.actuallyHurt 同步调用里（外模直调 actuallyHurt 时的内部伤害管线标记）。 */
    private boolean inActuallyHurt;
    /** R1486：最近一次真正播放受击姿势的拍数（高频伤害霸体窗口）。 */
    private int lastHurtPoseTick = -1000;
    /** R1610：附属枪包台词只说一次（每场）。 */
    private boolean addonGunSaid;
    /** R1642：这一次 setReviving(false) 是「正常复活结束」——浮游炮别收，接着用。 */
    private boolean keepFunnelOnReviveEnd;
    /** R1486：两次受击姿势之间的最短间隔——连发子弹不会每发都把她按进受伤动作。 */
    private static final int HURT_POSE_TICKS = 30;
    /**
     * R1438：动态减伤——最近 3 秒的受击记录。连发枪械每吃一发叠一层减伤（上限 70%），
     * 低频高伤另有「单发最多 12% 最大生命」的上限，避免一把枪几秒刷掉好几个阶段。
     */
    private final java.util.ArrayDeque<long[]> recentDamage = new java.util.ArrayDeque<>();
    /**
     * R1380：每段姿势自检——"这一段该有的两件"（第 4 段起的鞘翅、本段主手武器）丢了就按本段补发。
     *
     * <p>姿势是客户端按「段位 + 手持 + 任务 + 滑翔」算出来的，任何一样被外部抹掉（别的模组换装、
     * 死亡清空、被收进魂符再放出来），玩家看到的就是"这一段的姿势不对"。换段本身由
     * {@code AngelAnimatable} 整层复位；这里管段内丢件，连续两次对不上才动手（避开换段当拍）。
     * 只补这两件——不动背包 / 饰品 / 补给盒，不会把玩家塞给她的东西清掉。
     */
    private void tickPhaseIntegrity(ServerLevel server) {
        this.ensureAllDaySchedule();
        // R1386：被动过手脚的机制在这里收回来——她还坐在别人的东西上、任务被外模换掉
        if (this.getVehicle() != null) {
            this.stopRiding();
            this.denyMechanic();
        }
        var expected = AngelLoadout.expectedTaskUid(this.combatStylePhase(),
                com.maidsmart.combat.SpearCoreCompat.isSpear(this.getMainHandItem()));
        var task = this.getTask();
        if (task == null || task.getUid() == null || !task.getUid().equals(expected)) {
            var found = TaskManager.findTask(expected);
            if (found.isPresent()) {
                this.setTask(found.get());
                this.denyMechanic();
            }
        }
        int phase = this.combatStylePhase();
        boolean elytra = phase < AngelRules.GLOW_PHASE
                || com.maidsmart.combat.MaidFlightKit.hasElytra(this);
        boolean hand = !this.getItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND).isEmpty()
                || AngelFrostwing.isActive(this);
        if (elytra && hand) {
            this.integrityFails = 0;
            return;
        }
        if (++this.integrityFails < 2) {
            return;
        }
        this.integrityFails = 0;
        com.maidsmart.angel.AngelLoadout.repairPoseParts(this, server);
        StringBuilder missing = new StringBuilder();
        if (!elytra) {
            missing.append("鞘翅");
        }
        if (!hand) {
            if (missing.length() > 0) {
                missing.append("、");
            }
            missing.append("主手武器");
        }
        com.maidsmart.tool.PromaidLog.log("阶段纠正",
                "第 " + phase + " 段姿势缺件（" + missing + "）→ 已按本段补发");
    }

    /** R1380：该飞却站着的连续次数（每 20 拍判一次）与修复日志节流 */
    private int groundedFlightTicks;
    private int flightFixLogAt = -1000;
    /** R1380：阶段自检——连续两次对不上才动手（避开换段当拍与临时换手） */
    private int integrityFails;
    /** R1383：这一段是被谁打进来的——目标丢了也先回落到她，别整场凉掉 */
    private LivingEntity phaseTarget;
    /** R1383：看见 Teto 说话 / 被她吸引的台词冷却拍；R1574：哨兵放到冷却之外，首见即说 */
    private int tetoTalkAt = -12000;
    /** R1384：看见 Khragg 虚影说话的台词冷却拍；R1574：首见即说 */
    private int khraggTalkAt = -1200;
    /** R1383：0 态被 Teto 吸引期间的拍数（用来停步、不打断其它交互） */
    private int tetoAdmireTicks;
    /** R1575：周围长时间没人 → 坐下歇着；玩家/敌人靠近或开战即起 */
    private boolean idleSit;
    private int idleNoPlayerTicks;
    /** R1385：上一次所在的维度——变了就说一句「换个世界了」（读档同维度不重说） */
    private ResourceLocation lastDimension;
    /** R1386：外来机制被取消时的台词冷却拍 */
    private int mechanicDenyAt = -1000;
    /** R1392：名称字段是否已写（固定值「薇尔缇娅，"枪弹天使"」，只写一次） */
    private boolean nameSynced;
    /** R1405：姿势自愈——上一拍位置（识别传送）与「空中静止」连续次数 */
    private double healLastX;
    private double healLastY;
    private double healLastZ;
    private boolean healHasLast;
    private int stillAirChecks;

    /** R1424：位置锚点——永爱之刃的 forceSetPos 绕过 setPos 直接写 position 字段把她搬到 -999；
     * 每拍记录最后一个正常位置，被搬走就按这里写回（自愈与客户端重建共用）。 */
    private double anchorX;
    private double anchorY;
    private double anchorZ;
    private boolean anchorSet;
    /** R2002/R2091：位置锚点判定外部强制位移的阈值；原 8 格过严会误伤合法 Boss 位移，改为 64 格判定恶意。 */
    private static final double UNWIND_ANCHOR_JUMP_SQR = 64.0D * 64.0D;

    /** R1470：最近一次被玩家阵营打中的 tick；5 秒内停止回血。 */
    private int lastPlayerHurtTick = -1000;
    /** R1470：最近一次换段 tick；换段/复活的满血不受抑回影响。 */
    private int lastPhaseChangeTick = -1000;

    /** R1445：龙卷风的锚点——第 4 段「天启羽化」召唤，高度固定，只在水平方向慢慢追她。 */
    private double tornadoFxX;
    private double tornadoFxY;
    private double tornadoFxZ;
    private boolean tornadoFxSet;
    /** R1445：龙卷生成后在原地停留的剩余拍数 */
    private int tornadoHoldTicks;
    /** R1445：下一轮齐射的倒计时 */
    private int tornadoFireCd;
    /** R1467：漏斗内逐拍旋转计数；达到阈值后甩出。 */
    private final Map<UUID, Integer> tornadoSpin = new HashMap<>();
    /** R1467：甩出后的免疫窗口，防止落地立刻又被卷起。 */
    private final Map<UUID, Long> tornadoFlingUntil = new HashMap<>();
    /** R1496 / R1528：被小龙卷锁住的目标——大龙卷在这段时间内不抢，并额外吃 100% 伤害（2 倍易伤） */
    private final Map<UUID, Long> miniHoldUntil = new HashMap<>();
    /** R1525 / R1528：卷在大龙卷漏斗里的敌人——易伤标记（她造成的伤害 ×2）。 */
    private final Map<UUID, Long> tornadoVulnUntil = new HashMap<>();
    /** R1480：最近一次记录过模式的段位（换段时打一行验收日志）。 */
    private int tornadoModeLogged = -1;
    /** R1457：龙卷风的两颗隐藏光源（底座 / 中段），夜里也看得清整只漏斗 */
    private net.minecraft.core.BlockPos tornadoLightBase;
    private net.minecraft.core.BlockPos tornadoLightMid;
    /**
     * R1458：龙卷风成形进度 0→1。天使复活期间从「上一段的规模」长到「这一段的规模」，
     * 复活结束正好长满——所以换段时不会再凭空冒出一只大漏斗。
     */
    private float tornadoGrow = 1.0F;
    /** R1485：她自己站在任一龙卷风影响范围内——粒子转白金色，并额外获得吸收与再生。 */
    private boolean tornadoEmpowered;
    /** R1485：共鸣状态翻面时打一行验收日志。 */
    private int tornadoEmpowerLogged = -1;
    /** R1486：百器共鸣的四只小龙卷——持续存在，在大龙卷 64 格内随机游走。 */
    private boolean miniTornadoesActive;
    private final double[] miniTornadoX = new double[4];
    private final double[] miniTornadoY = new double[4];
    private final double[] miniTornadoZ = new double[4];
    private final double[] miniHeading = new double[4];
    private final int[] miniHeadingTicks = new int[4];
    /** R1510：这只小龙卷上一拍是否驮着人——驮着就直奔大龙卷，到了再松手。 */
    private final boolean[] miniCarrying = new boolean[4];
    /** R1523：这一格小龙卷还在不在（一次性弹体，回巢即灭）。 */
    private final boolean[] miniAlive = new boolean[4];
    /** R1523：这一格已飞了多少拍——超时自动回巢。 */
    private final int[] miniLife = new int[4];
    /** R1523：大龙卷齐射计数——每 3 次发一轮小龙卷。 */
    private int tornadoVolleyCount;
    /** R1523：弹开冷却与推力（飞行中贴近敌人时用）。 */
    private int repelCd;
    private static final double REPEL_PUSH = 1.20D;
    private static final int REPEL_COOLDOWN = 8;
    /** R1483：客户端龙卷风取光缓存——粒子在夜间/洞穴里保持满亮。 */
    private static final int GLOW_SLOTS = 8;
    private static final int[] GLOW_ID = new int[GLOW_SLOTS];
    private static final double[] GLOW_X = new double[GLOW_SLOTS];
    private static final double[] GLOW_Y = new double[GLOW_SLOTS];
    private static final double[] GLOW_Z = new double[GLOW_SLOTS];
    private static final double[] GLOW_R2 = new double[GLOW_SLOTS];
    private static final double[] GLOW_TOP = new double[GLOW_SLOTS];
    private static final long[] GLOW_AT = new long[GLOW_SLOTS];
    private static volatile int glowCount;

    /** R1707：安全区 / 雨水圈用同一套满亮取光——单独一张表，一只天使最多挂 8 个圈。 */
    private static final int ZONE_GLOW_SLOTS = 20;
    private static final int[] ZGLOW_ID = new int[ZONE_GLOW_SLOTS];
    private static final double[] ZGLOW_X = new double[ZONE_GLOW_SLOTS];
    private static final double[] ZGLOW_Y = new double[ZONE_GLOW_SLOTS];
    private static final double[] ZGLOW_Z = new double[ZONE_GLOW_SLOTS];
    private static final double[] ZGLOW_R2 = new double[ZONE_GLOW_SLOTS];
    private static final double[] ZGLOW_TOP = new double[ZONE_GLOW_SLOTS];
    private static final long[] ZGLOW_AT = new long[ZONE_GLOW_SLOTS];
    private static volatile int zoneGlowCount;

    /** R1483：客户端每拍登记龙卷风柱；锚点清空或实体消失就退册。 */
    private void publishTornadoGlow() {
        net.minecraft.core.BlockPos p = this.syncedTornadoPos();
        int phase = Math.max(1, this.getPhase().index());
        if (p.equals(net.minecraft.core.BlockPos.ZERO) || this.isRemoved()) {
            releaseTornadoGlow(this.getId());
            return;
        }
        double radius = AngelVfx.tornadoFunnelRadius(phase) + 3.0D;
        publishTornadoGlow(this.getId(), p.getX() + 0.5D, p.getY() - 1.0D,
                p.getZ() + 0.5D, AngelVfx.tornadoHeight(phase) + 2.0D, radius);
    }

    private static void publishTornadoGlow(int id, double x, double y, double z,
            double height, double radius) {
        int slot = -1;
        for (int i = 0; i < GLOW_SLOTS; i++) {
            if (GLOW_ID[i] == id) {
                slot = i;
                break;
            }
            if (slot < 0 && GLOW_ID[i] == 0) {
                slot = i;
            }
        }
        if (slot < 0) {
            slot = 0;
        }
        GLOW_ID[slot] = id;
        GLOW_X[slot] = x;
        GLOW_Y[slot] = y;
        GLOW_Z[slot] = z;
        GLOW_R2[slot] = radius * radius;
        GLOW_TOP[slot] = height;
        GLOW_AT[slot] = System.nanoTime();
        if (glowCount <= slot) {
            glowCount = slot + 1;
        }
    }

    private static void releaseTornadoGlow(int id) {
        for (int i = 0; i < GLOW_SLOTS; i++) {
            if (GLOW_ID[i] == id) {
                GLOW_ID[i] = 0;
            }
        }
    }

    /**
     * R1707：客户端每拍把同步下来的安全区 / 雨水圈登记成满亮体积。
     * 旧槽先全撤——区域换位或消失时不能留一个旧光圈在原地。
     */
    private void publishZoneGlow() {
        double[][] areas = com.maidsmart.angel.AngelStateNetworking.glowAreasOf(this.getId());
        int base = this.getId() * 8;
        for (int i = 0; i < 8; i++) {
            releaseZoneGlow(base + i);
        }
        if (areas == null) {
            return;
        }
        int idx = 0;
        for (double[] area : areas) {
            if (idx >= 8) {
                break;
            }
            publishZoneGlow(base + idx, area[0], area[1], area[2], area[3], 12.0D);
            idx++;
        }
    }

    private static void publishZoneGlow(int id, double x, double y, double z,
                                        double radius, double height) {
        int slot = -1;
        long now = System.nanoTime();
        for (int i = 0; i < ZONE_GLOW_SLOTS; i++) {
            if (ZGLOW_ID[i] == id) {
                slot = i;
                break;
            }
            if (slot < 0 && (ZGLOW_ID[i] == 0 || now - ZGLOW_AT[i] > 5_000_000_000L)) {
                slot = i;
            }
        }
        if (slot < 0) {
            slot = 0;
        }
        ZGLOW_ID[slot] = id;
        ZGLOW_X[slot] = x;
        ZGLOW_Y[slot] = y;
        ZGLOW_Z[slot] = z;
        ZGLOW_R2[slot] = radius * radius;
        ZGLOW_TOP[slot] = height;
        ZGLOW_AT[slot] = now;
        if (zoneGlowCount <= slot) {
            zoneGlowCount = slot + 1;
        }
    }

    private static void releaseZoneGlow(int id) {
        for (int i = 0; i < ZONE_GLOW_SLOTS; i++) {
            if (ZGLOW_ID[i] == id) {
                ZGLOW_ID[i] = 0;
            }
        }
    }

    /**
     * R1483：粒子取光——落在活动龙卷风柱内按满亮渲染。
     * R1707：安全区 / 雨水圈同样算「满亮体积」，区域粒子不再随自然光照变暗。
     */
    public static boolean tornadoLitAt(double x, double y, double z) {
        return litIn(GLOW_ID, GLOW_X, GLOW_Y, GLOW_Z, GLOW_R2, GLOW_TOP, GLOW_AT,
                glowCount, x, y, z)
                || litIn(ZGLOW_ID, ZGLOW_X, ZGLOW_Y, ZGLOW_Z, ZGLOW_R2, ZGLOW_TOP,
                ZGLOW_AT, zoneGlowCount, x, y, z);
    }

    /** R1707：两张满亮表共用一份判定（龙卷风柱 / 安全区 / 雨水圈）。 */
    private static boolean litIn(int[] ids, double[] xs, double[] ys, double[] zs,
                                 double[] r2s, double[] tops, long[] ats, int count,
                                 double x, double y, double z) {
        int n = Math.min(count, ids.length);
        if (n == 0) {
            return false;
        }
        long now = System.nanoTime();
        for (int i = 0; i < n; i++) {
            if (ids[i] == 0 || now - ats[i] > 5_000_000_000L) {
                continue;
            }
            double dx = x - xs[i];
            double dz = z - zs[i];
            if (dx * dx + dz * dz > r2s[i]) {
                continue;
            }
            if (y >= ys[i] && y <= ys[i] + tops[i]) {
                return true;
            }
        }
        return false;
    }

    /** 战斗来源：0 = 玩家三次右击；2 = 非玩家（主动索敌敌对 / 被未知生物偷袭） */
    private int battleOrigin;
    /** R1858/R2024：restore/生成拦截清场状态已并入 promaidGuardBits（GUARD_RESTORE_REMOVED）。 */
    /** R1858：本段是否已让法术模组重扫过书单；换段/读档后重置。 */
    private boolean spellBookSyncDone;
    /** R1802：切磋时间控制——开始时间、当前强制时间、过渡区间。 */
    private boolean duelTimeActive;
    private boolean duelTimeRestoring;
    private long duelTimeStart;
    private long duelTimeCurrent;
    private long duelTimeFrom;
    private long duelTimeTo;
    private int duelTimeTicks;
    private int duelTimeTotal;
    /** R1879：切磋白心补给倒计时（0 = 本拍补；200 拍 = 10 秒）。 */
    private int duelAbsorbCooldown;
    /**
     * R1883：切磋场上是否有玩家阵营的非玩家单位（女仆 / 宠物 / 召唤物）。
     * 有它们时白心计时暂停，天使临时获得高额击退抗性 + 霸体；按 10 拍刷新。
     */
    private boolean duelAlliesPresent;
    private int duelAlliesScanAt = Integer.MIN_VALUE;
    private static final int DUEL_ALLIES_SCAN_INTERVAL = 10;
    /** R1883：霸体用的击退抗性修改器（瞬态，不落 NBT）。 */
    private static final net.minecraft.resources.ResourceLocation SUPER_ARMOR_ID =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                    "maid_smart", "angel_super_armor");
    private static final double SUPER_ARMOR_TARGET = 1.0D;
    /** 最近一次「还在打」的拍：有目标、打过人、挨过打都算；脱战判据用它 */
    private int lastCombatTick;
    /** R1388：「打了我的人」——UUID → 失效拍。30 秒内都算敌人（是不是原版敌对生物都行） */
    private final Map<UUID, Integer> threatUntil = new HashMap<>();
    private static final int THREAT_TICKS = 600;
    /** R1455：限伤后的最小单发伤害——只对「护甲/抗性后本来就 >=20」的伤害生效。 */
    private static final float MIN_HIT_DAMAGE = 20.0F;
    /** 上一次清理玩家友方单位仇恨的拍（伤害事件里别每一下都全图扫） */
    private int lastAllyClearTick;

    // R1818：喂食间隔整体收紧——普通食物 6 秒起、最低 2 秒；恶心食物 10 秒；金苹果 3 秒
    private static final int FEED_COOLDOWN = 120;
    private static final int GIFT_COOLDOWN = 400;
    /** R1377：玩家交互后的"回应"窗口（4 秒），期间转头看人 + 停步 */
    private static final int FOCUS_TICKS = 80;

    /** 被锁在场上的友方：只记锚点；原始状态与解锁逻辑统一放在 {@link AngelRules}（她死了也要能还原） */
    private static final class RetiredAlly {
        private final double x;
        private final double y;
        private final double z;

        private RetiredAlly(LivingEntity ally) {
            this.x = ally.getX();
            this.y = ally.getY();
            this.z = ally.getZ();
        }
    }

    /** R1423：施法前摇顶掉滑翔时给一点向上托力，使用结束立即停手。 */
    private void tickCastLift() {
        if (this.getPhase().index() < 4 || this.dying || this.isReviving()
                || !this.isUsingItem() || this.isFallFlying() || this.holdStillForCast()) {
            return;
        }
        this.setDeltaMovement(this.getDeltaMovement().x, Math.max(this.getDeltaMovement().y, 0.18D), this.getDeltaMovement().z);
    }

    /**
     * R1380：第 6 段起「该飞却站着」的兜底。
     *
     * <p>远程段（6~9）本来靠空袭行为自己点火起飞；实机出现过"整段站在地上放技能"的情况
     * （装备齐、有目标、就是不飞）。这里每 20 拍看一次：连续 3 秒还在地面 → 缺件就先补发，
     * 齐全就照空袭起跳那一套来（清导航 → 0.42 竖直冲量 → 滑翔位），空中只补滑翔位。
     * 日志 10 秒一条，便于实机核对是哪一段不飞。
     */
    private void tickFlightRelaunch(ServerLevel server) {
        int phase = this.getPhase().index();
        if (phase < AngelRules.RANGED_PHASE || this.dying || this.isReviving()) {
            this.groundedFlightTicks = 0;
            return;
        }
        // R1859：切磋 6~8 段的「临时下地姿态」本来就会摘掉鞘翅、清滑翔位（20 秒）。
        // 看门狗若把这当成缺件去补发 / 强推，就会把地面姿态顶回空中——两个机制互相打架。
        if (this.duelStylePhase >= 1) {
            this.groundedFlightTicks = 0;
            return;
        }
        // R1863：缺件原因落盘（限频；正常齐备时一行都不打）。
        String missingParts = com.maidsmart.combat.MaidFlightKit.missingParts(this);
        if (missingParts != null) {
            this.logFlightFix("装备不齐：" + missingParts);
        }
        LivingEntity target = this.getTarget();
        if (target == null || !target.isAlive() || this.isSpentTarget(target)) {
            target = null;
            if (this.challenger != null) {
                net.minecraft.world.entity.Entity online = server.getEntity(this.challenger);
                if (online instanceof Player p && p.isAlive() && !p.isSpectator()) {
                    this.setTargetInternal(p);
                    target = p;
                }
            }
        }
        // 已经在空中：滑翔位被清掉（落地那拍原版会清）就补上
        if (!this.onGround()) {
            this.groundedFlightTicks = 0;
            if (!this.isFallFlying()) {
                com.maidsmart.combat.MaidFlightKit.setGliding(this, true);
            }
            return;
        }
        if (target == null) {
            this.groundedFlightTicks = 0;
            return;
        }
        if (++this.groundedFlightTicks < 3) {
            return;
        }
        this.groundedFlightTicks = 0;
        String missing = com.maidsmart.combat.MaidFlightKit.missingParts(this);
        if (missing != null) {
            com.maidsmart.angel.AngelLoadout.repairPoseParts(this, server);
            this.logFlightFix("缺 " + missing + " → 已按本段补发");
            return;
        }
        this.getNavigation().stop();
        Vec3 motion = this.getDeltaMovement();
        this.setDeltaMovement(motion.x, 0.42D, motion.z);
        com.maidsmart.combat.MaidFlightKit.setGliding(this, true);
        this.logFlightFix("装备齐全却站了 3 秒 → 强制起跳滑翔");
    }

    private void logFlightFix(String why) {
        if (this.tickCount - this.flightFixLogAt < 200) {
            return;
        }
        this.flightFixLogAt = this.tickCount;
        com.maidsmart.tool.PromaidLog.log("起飞看门狗",
                "第 " + this.getPhase().index() + " 段" + why);
    }

    /**
     * R1459：使用物品状态卡死自愈——长矛蓄力 / 副手举盾 / 重锤起手若因中断没收到
     * {@code stopUsingItem}，女仆框架 的挥臂层会一直判「正在用」，模型看起来就定住了。
     * 连续使用超过 10 秒就强制收手（正常吃喝/蓄力都远小于这个值）。
     */
    private void tickStuckUse() {
        // R1461：副手盾牌的「使用」状态是 女仆框架 举盾任务留下的；天使不该举盾，
        // 这里每拍兜底收掉——吃东西结束时走的也是同一条 stopUsingItem 自愈链。
        if (this.isUsingItem() && this.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND
                && this.getOffhandItem().getItem() instanceof net.minecraft.world.item.ShieldItem) {
            this.resetActionPose();
        }
        if (!this.isUsingItem()) {
            this.useItemHoldTicks = 0;
            return;
        }
        if (++this.useItemHoldTicks <= USE_ITEM_HOLD_LIMIT) {
            return;
        }
        this.useItemHoldTicks = 0;
        this.stopUsingItem();
        com.maidsmart.tool.PromaidLog.log("姿势自愈",
                com.maidsmart.tool.PromaidLog.nameOf(this) + " 连续使用物品超过 10 秒 → 强制收手");
    }

    /** R1461：和吃东西结束同一条自愈链——停使用、清挥击位/挥臂计时。 */
    private void resetActionPose() {
        com.maidsmart.combat.MaidDrinkPose.stop(this);
        this.stopUsingItem();
        this.swinging = false;
        this.swingingArm = net.minecraft.world.InteractionHand.MAIN_HAND;
        this.swingTime = 0;
    }

    /**
     * R1405：传送 / 悬停残留的姿势自愈。
     * <p>传送（本模组的远距离折返、其它模组、指令）会把上一处的动作状态留在身上——使用位、
     * 挥击位、滑翔位与反重力都可能是旧的；客户端据此一直播 swim / use。这里按位移突变
     * 认出传送，清一次状态；再对「在空中、没滑翔、没速度、却还开着反重力」的悬停兜底，
     * 恢复重力让 onGround 重新成立。只修异常态，正常飞行每拍都会被飞行行为重新置位。
     */
    private void tickPoseSelfHeal() {
        double dx = this.getX() - this.healLastX;
        double dy = this.getY() - this.healLastY;
        double dz = this.getZ() - this.healLastZ;
        boolean jumped = this.healHasLast && dx * dx + dy * dy + dz * dz > 64.0D;
        this.healLastX = this.getX();
        this.healLastY = this.getY();
        this.healLastZ = this.getZ();
        this.healHasLast = true;
        if (jumped) {
            // R1435：位置瞬移（传送/折返）——记下瞬移前的滑翔/反重力/姿势，复测时对照
            this.poseDiag("jump");
            this.resetPoseAfterTeleport();
        }
        if (this.tickCount % 20 != 0) {
            return;
        }
        Vec3 motion = this.getDeltaMovement();
        double speedSqr = motion.x * motion.x + motion.y * motion.y + motion.z * motion.z;
        boolean stuckHover = !this.onGround() && !this.isInWater()
                && !com.maidsmart.combat.MaidFlightKit.isGliding(this)
                && this.isNoGravity() && speedSqr < 0.0025D;
        if (stuckHover && !this.isReviving() && !this.dying && !this.intro && !this.farewell) {
            if (++this.stillAirChecks >= 3) {
                this.stillAirChecks = 0;
                this.setNoGravity(false);
                com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
                com.maidsmart.tool.PromaidLog.log("天使",
                        "姿势自愈：空中悬停且未滑翔、无速度 → 恢复重力");
            }
        } else {
            this.stillAirChecks = 0;
        }
        if (this.onGround() && com.maidsmart.combat.MaidFlightKit.isGliding(this)) {
            // R1435：落地仍挂滑翔位——姿势卡死的典型形态，先记一笔再清
            this.poseDiag("gliding-on-ground");
            com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
        }
        if (this.onGround() && this.getPose() != net.minecraft.world.entity.Pose.STANDING
                && !this.idleSit && this.orbStunTicks <= 0
                && !this.dying && !this.isReviving() && !this.intro) {
            this.poseDiag("ground-pose-fix");
            this.setPose(net.minecraft.world.entity.Pose.STANDING);
        }
        // R1407/R1971：非战斗态（含 0 段）不允许残留滑翔位 / 反重力 / 非站立姿势——
        // 滑翔中结束战斗时，任何一条残留都会让客户端一直播 swim / 空中姿势。
        if (!this.getPhase().combat() && !this.isReviving() && !this.dying && !this.intro) {
            if (com.maidsmart.combat.MaidFlightKit.isGliding(this)) {
                com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
            }
            if (this.isNoGravity()) {
                this.setNoGravity(false);
            }
            if (this.getPose() != net.minecraft.world.entity.Pose.STANDING && !this.idleSit
                    && this.orbStunTicks <= 0) {
                this.poseDiag("phase0-pose-fix");
                this.setPose(net.minecraft.world.entity.Pose.STANDING);
            }
        }
    }

    /** 传送落点：把上一条位置残留的动作状态收干净（过场姿势除外） */
    /**
     * R1663：动作重建序号——每次传送 +1，随状态包下发。客户端发现序号变了就把
     * 九层动画缓存、位移采样、主姿势与受击计数整体重置（腿卡死时唯一可靠的复位点）。
     */
    private int animResetSeq;

    /** R2029：上一次因外部处决残留而通知客户端重建动作的时刻（拍）。 */
    private int lastExternalAnimResetTick = -1000;
    /** R2086：外部强搬位置被锚点拉回后，限频安排客户端实体重建的最后一次 tick。 */
    private int lastExternalPosResyncTick = -1000;

    /** R1663：当前动作重建序号（状态包用）。 */
    public int animResetSeq() {
        return this.animResetSeq;
    }

    /** R2029：外模处决/移除残留清理后，节流重建客户端九层动作（不传送、不重置位置）。 */
    private void rebuildClientActionAfterExternalTamper() {
        int now = this.tickCount;
        if (now - this.lastExternalAnimResetTick < 20) {
            return;
        }
        this.lastExternalAnimResetTick = now;
        this.animResetSeq++;
        this.resetActionPose();
        AngelStateNetworking.send(this);
    }

    private void resetPoseAfterTeleport() {
        this.poseDiag("reset-before");
        // R1663：告诉客户端「这是传送后的重建」——客户端把九层动画、位移采样与主姿势全部重来。
        // 长距离/换维度传送后客户端的行走动画时间轴可能已经停了（腿卡在 idle、人却在平移），
        // 只清服务端状态不够。
        this.animResetSeq++;
        this.resetActionPose();
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
        this.stillAirChecks = 0;
        this.getNavigation().stop();
        if (!this.isReviving() && !this.dying && !this.intro) {
            this.setNoGravity(false);
            // R1971：投降/战斗结束或传送时可能残留 SITTING/FALL_FLYING/SWIMMING，统一回正。
            this.setPose(net.minecraft.world.entity.Pose.STANDING);
        }
        this.poseDiag("reset-after");
    }

    /**
     * R1435：飞行/传送姿势诊断——传送前后、自愈触发、落地仍挂滑翔位时各写一行。
     * 下一轮复测「飞行传送回来姿势卡死」时，按日志里的 gliding/noGravity/pose 对照即可定位。
     */
    private void poseDiag(String where) {
        try {
            com.maidsmart.tool.PromaidLog.log("天使", "pose[" + where + "]"
                    + " phase=" + this.getPhase().index()
                    + " gliding=" + com.maidsmart.combat.MaidFlightKit.isGliding(this)
                    + " fallFlying=" + this.isFallFlying()
                    + " noGravity=" + this.isNoGravity()
                    + " onGround=" + this.onGround()
                    + " pose=" + this.getPose()
                    + " spin=" + this.isAutoSpinAttack()
                    + " speed=" + String.format(java.util.Locale.ROOT, "%.3f",
                    this.getDeltaMovement().length()));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelPoseDiag", ignored);
        }
    }

    /**
     * R1459/R1461：第 5 段起，只有**飞行中**才清航线走廊（无掉落、流体/容器/基岩不动），
     * 拆掉的方块整场战斗保持拆除，R1560 起改为战斗结束 / 她消失时统一放回；首次拆到时说一句。
     * 站地/跳起/坠落不拆，且任何情况下都不拆比自己脚底更低的方块。
     */
    private void tickBreakout(ServerLevel server) {
        if (this.getPhase().index() < BREAK_MIN_PHASE || !this.getPhase().combat()
                || this.isReviving() || this.dying || this.farewell || this.leaving) {
            return;
        }
        // R1461：只有真正飞起来（滑翔位）才破障——站地、跳起、坠落都不拆。
        // 旧版落地也每 5 拍清一圈，正是「把脚下方块拆掉、自己陷进地里」的来源。
        if (this.onGround() || !com.maidsmart.combat.MaidFlightKit.isGliding(this)) {
            return;
        }
        java.util.LinkedHashSet<BlockPos> targets = new java.util.LinkedHashSet<>();
        // R1460：飞行时把「她身位扫过的走廊」整条清出来（前方最多约 14 格），
        // 而不是只清脚下——方块再挡在航线上就直接拆掉，不再靠撞墙才发现。
        Vec3 dir = this.getDeltaMovement();
        double len = Math.sqrt(dir.x * dir.x + dir.y * dir.y + dir.z * dir.z);
        if (len < 0.08D) {
            dir = this.getLookAngle();
            len = Math.sqrt(dir.x * dir.x + dir.y * dir.y + dir.z * dir.z);
        }
        if (len > 1.0E-4D) {
            double reach = Math.min(14.0D, Math.max(4.0D, len * 4.0D + 2.0D));
            double half = this.getBbWidth() * 0.5D + 0.35D;
            double bodyH = Math.max(1.0D, this.getBbHeight() - 0.1D);
            for (double d = 0.0D; d <= reach; d += 0.75D) {
                double px = this.getX() + dir.x / len * d;
                double py = this.getY() + dir.y / len * d;
                double pz = this.getZ() + dir.z / len * d;
                int minX = (int) Math.floor(px - half);
                int maxX = (int) Math.floor(px + half);
                int minZ = (int) Math.floor(pz - half);
                int maxZ = (int) Math.floor(pz + half);
                int minY = (int) Math.floor(py + 0.05D);
                int maxY = (int) Math.floor(py + bodyH);
                for (int bx = minX; bx <= maxX; bx++) {
                    for (int bz = minZ; bz <= maxZ; bz++) {
                        for (int by = minY; by <= maxY; by++) {
                            targets.add(new BlockPos(bx, by, bz));
                        }
                    }
                }
            }
        }
        // R1621：挡在身前的若是她自己放的方块（炸弹底座 / 建筑登记），这一拍不破障、也不吭声
        if (this.ownBlockAhead(server, dir, len)) {
            return;
        }
        int broken = 0;
        for (BlockPos pos : targets) {
            if (broken >= 48) {
                break; // 单拍上限：真穿山时也不会一次拆掉整片
            }
            if (this.breakBlock(server, pos)) {
                broken++;
            }
        }
        if (broken > 0 && !this.breakoutSaid) {
            this.breakoutSaid = true;
            this.say("chat.maid_smart.angel.breakout");
        }
    }

    /** R1621：身前 2.2 格内第一块实心方块是不是她自己放的（炸弹底座 / 建筑登记）。 */
    private boolean ownBlockAhead(ServerLevel server, Vec3 dir, double len) {
        if (len <= 1.0E-4D) {
            return false;
        }
        for (double d = 0.8D; d <= 2.2D; d += 0.7D) {
            double px = this.getX() + dir.x / len * d;
            double pz = this.getZ() + dir.z / len * d;
            BlockPos pos = new BlockPos((int) Math.floor(px),
                    (int) Math.floor(this.getY() + 0.6D), (int) Math.floor(pz));
            if (server.getBlockState(pos).isAir()) {
                continue;
            }
            if (com.maidsmart.combat.BombPlacement.ownBlock(this, pos)
                    || com.maidsmart.task.PlacedBlockTracker.isAnyPlaced(server, pos)) {
                return true;
            }
        }
        return false;
    }

    /** R1459 / R1493：拆一块并登记 1 秒后的还原；流体、容器、不可破坏方块不动，黑曜石等高硬度照拆。 */
    private boolean breakBlock(ServerLevel server, BlockPos pos) {
        // R1709：手册开关「天使不拆方块」——整条破障路径直接停用，连登记都不进
        // R1792：殉道坛开启时默认等同打开这条，避免她把坛体掏出缺口
        if (com.maidsmart.config.MaidSmartConfig.MISC_ANGEL_NO_BLOCK_BREAK.get()
                || AngelAltar.enabledFor(server)) {
            return false;
        }
        // R1461：只拆与自己同高/更高的方块，绝不拆比自己低的——脚下方块一旦拆掉，
        // 她就会直接陷进地里，落地判定也永远不成立。
        int feetY = (int) Math.floor(this.getY() + 0.05D);
        if (pos.getY() < feetY) {
            return false;
        }
        if (!server.isLoaded(pos)) {
            return false;
        }
        BlockState state = server.getBlockState(pos);
        if (state.isAir()) {
            return false;
        }
        if (state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
            return false;
        }
        // 容器 / 方块实体不拆：还原只存 BlockState，存不下里面的东西
        if (server.getBlockEntity(pos) != null) {
            return false;
        }
        float hardness = state.getDestroySpeed(server, pos);
        if (hardness < 0.0F) {
            return false; // R1493：只拦基岩 / 命令方块等不可破坏方块；黑曜石(50)照拆
        }
        // R1560/R1577：她自己放下的东西（炸弹落点 / 已放方块）不拆、也不进还原名单；
        // ownBlock 会查跨阶段保留的登记表，轰炸结束后也认得出自己的底座。
        if (com.maidsmart.combat.BombPlacement.ownBlock(this, pos)) {
            return false;
        }
        if (!server.destroyBlock(pos, false)) {
            return false;
        }
        this.brokenBlocks.add(new BrokenBlock(pos.immutable(), state));
        // R1460：飞行扫走廊后单拍最多 48 块、20 拍回收，上限放到 2048 才装得下
        if (this.brokenBlocks.size() > 2048) {
            this.brokenBlocks.remove(0);
        }
        AngelVfx.send(server, ParticleTypes.POOF, pos.getX() + 0.5D, pos.getY() + 0.5D,
                pos.getZ() + 0.5D, 4, 0.2D, 0.2D, 0.2D, 0.02D);
        return true;
    }

    /**
     * R1459 / R1560：拆掉的方块整场战斗保持拆除，不再 1 秒放回；
     * 战斗结束（段位回 0）或她消失（死亡 / 送别 / 离场 / 被移除）时统一还原。
     */
    private void tickBrokenBlockRestore(ServerLevel server) {
        if (this.brokenBlocks.isEmpty()) {
            return;
        }
        boolean gone = this.dying || this.farewell || this.leaving || !this.isAlive();
        if (!gone && this.getPhase().combat()) {
            return; // 战斗期间：方块保持已拆状态
        }
        this.restoreBrokenBlocks(server, gone);
    }

    /** R1560：批量还原；有实体占着那一格就留到下一拍（force = 她已消失，直接放回）。 */
    private void restoreBrokenBlocks(ServerLevel server, boolean force) {
        int restored = 0;
        for (java.util.Iterator<BrokenBlock> it = this.brokenBlocks.iterator(); it.hasNext(); ) {
            BrokenBlock block = it.next();
            if (!server.isLoaded(block.pos)) {
                continue; // 区块没加载：留着，下一拍再试
            }
            if (!server.getBlockState(block.pos).isAir()) {
                it.remove(); // 已经有人在那里放了别的东西：不覆盖
                continue;
            }
            if (!force && !server.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                    new AABB(block.pos)).isEmpty()) {
                continue; // 有人站在这格：先不放，别把方块塞进身体
            }
            it.remove();
            try {
                server.setBlock(block.pos, block.state, 3);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelBreakRestore", ignored);
            }
            if (++restored >= 256) {
                return; // 单拍上限，避免战后一次性放回两千格卡主线程
            }
        }
    }

    public boolean isChallenger(Player player) {
        return this.challenger != null && this.challenger.equals(player.getUUID());
    }

    /** R1842：当前是否正在和这名玩家切磋（亮相 / 战斗 / 复活都算，结束/退场不算）。 */
    public boolean isDuelingPlayer(Player player) {
        if (player == null || this.challenger == null || !this.isChallenger(player)) {
            return false;
        }
        return this.battleOrigin == 0 && !this.dying && !this.farewell && !this.leaving
                && (this.isIntro() || this.getPhase().combat() || this.isReviving());
    }

    /** R1800：切磋坠落保护——挑战者本人，且在她 100×100×100（每轴 ±50 格）范围内。 */
    public boolean duelFallGuard(Player player) {
        if (this.dying || this.farewell || this.leaving) {
            return false;
        }
        if (this.battleOrigin != 0 || this.challenger == null || !this.isChallenger(player)) {
            return false;
        }
        return Math.abs(player.getX() - this.getX()) <= 50.0D
                && Math.abs(player.getY() - this.getY()) <= 50.0D
                && Math.abs(player.getZ() - this.getZ()) <= 50.0D;
    }

    /**
     * R1461：天使不参与 女仆框架 的原版举盾任务。她从第 3 段起副手常备盾，女仆框架 的
     * {@code MaidUseShieldTask} 只要目标进入 8 格就会 {@code startUsingItem(OFF_HAND)}，
     * 副手一直抬着、转阶段也不松手；这个使用槽位还会顶掉重锤链路的中途动作。
     * 盾仍留在副手（外观/伤害减免语义不变），只是不再主动举盾。
     * R1753：飞天（4 段起、离地）重新允许举盾（8 格内由 MaidUseShieldTask 触发，空中同样生效）；落地段维持 false。
     * 长矛在手时不举——蓄力与盾抢同一个使用槽（MaidCombatTacticsBehavior 同款口径）。
     */
    @Override
    public boolean canUseShield() {
        if (this.getPhase().combat() && this.getPhase().index() >= 4 && !this.onGround()
                && !com.maidsmart.combat.SpearCoreCompat.isSpear(this.getMainHandItem())) {
            return true;
        }
        return false;
    }

    /**
     * R1768：举盾自保改为「威胁驱动」——只在她真的可能挨打的时刻抬盾：
     * 刚挨了一记（后面多半还有连击）/ 近身敌人正在挥臂 / 敌人正举着弓弩三叉戟或枪在瞄准。
     * 抬盾 1.5~2.5 秒、间隔 2~4 秒；挡下的那一记走原版盾挡结算（自带盾挡音效与格挡动作）。
     */
    private void tickShieldGuard() {
        if (this.shieldGuardTicks > 0) {
            this.shieldGuardTicks--;
            if (this.shieldGuardTicks == 0 && this.isUsingItem()
                    && this.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND
                    && this.getUseItem().getItem()
                    instanceof net.minecraft.world.item.ShieldItem) {
                this.stopUsingItem();
            }
            return;
        }
        if (!this.getPhase().combat() || this.tickCount < this.nextShieldGuardAt) {
            return;
        }
        if (!(this.getOffhandItem().getItem() instanceof net.minecraft.world.item.ShieldItem)) {
            return;
        }
        if (this.isUsingItem()) {
            return;
        }
        boolean threat = this.hurtTime > 0;
        LivingEntity target = this.getTarget();
        if (target != null && target.isAlive()) {
            if (this.distanceToSqr(target) <= 36.0D
                    && (target.swinging || target.hurtTime > 0)) {
                threat = true;
            }
            ItemStack held = target.getMainHandItem();
            if (!threat && !held.isEmpty()
                    && (held.getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem
                    || held.getItem() instanceof net.minecraft.world.item.TridentItem
                    || com.maidsmart.combat.GunCompat.isGun(held))
                    && this.hasLineOfSight(target)) {
                threat = true;
            }
            if (!threat && target.isUsingItem() && this.hasLineOfSight(target)) {
                threat = true;
            }
        }
        if (!threat) {
            return;
        }
        this.startUsingItem(net.minecraft.world.InteractionHand.OFF_HAND);
        this.shieldGuardTicks = 30 + this.random.nextInt(20);
        this.nextShieldGuardAt = this.tickCount + 40 + this.random.nextInt(40);
    }

    /** R1434：这一场是不是玩家主动挑战（挑战者在场、战斗段内）——限伤只在这种场次生效。 */
    public boolean isPlayerDuel() {
        return this.battleOrigin == 0 && this.challenger != null && this.getPhase().combat();
    }

    /** R1883：创造玩家在玩家切磋里测试——跳过自定义动态减伤，避免普通武器被压到 0.5 看不见。 */
    private boolean creativeDuelAttacker(DamageSource source) {
        if (!this.isPlayerDuel() || source == null) {
            return false;
        }
        Entity e = damageSourceCause(source);
        return e instanceof Player p && p.isCreative();
    }

    /**
     * R1883：切磋场上是否还有玩家阵营的非玩家单位。玩家本人不算；天使自己与风灵不算；
     * 叛军女仆、家具、恐怖实体不算。按战斗领域半径（1~3 段 64、4 段起 128）扫。
     */
    private boolean hasDuelPlayerSideUnits() {
        if (!(this.level() instanceof ServerLevel level)) {
            return false;
        }
        double radius = this.combatArenaRadius();
        if (!(radius > 0.0D)) {
            radius = 64.0D;
        }
        net.minecraft.world.phys.AABB box = this.getBoundingBox().inflate(radius);
        for (LivingEntity other : level.getEntitiesOfClass(LivingEntity.class, box)) {
            if (other == this || other instanceof Player
                    || !other.isAlive() || other.isRemoved() || other.isSpectator()) {
                continue;
            }
            if (AngelTargeting.isFurnitureEntity(other)
                    || AngelTargeting.isHorrorMob(other)
                    || AngelTargeting.isRebelMaid(other)) {
                continue;
            }
            if (EntityBulletAngel.isPlayerSide(other)
                    || (other instanceof EntityMaid maid
                        && com.maidsmart.tool.MaidScope.owned(maid))
                    || (other instanceof net.minecraft.world.entity.TamableAnimal pet
                        && pet.isTame())) {
                return true;
            }
        }
        return false;
    }

    /** R1883：刷新「场上有玩家阵营单位」——切磋中每 10 拍一次，非切磋恒 false。 */
    private void tickDuelAllies() {
        if (!this.isPlayerDuel()) {
            if (this.duelAlliesPresent) {
                this.duelAlliesPresent = false;
                com.maidsmart.tool.PromaidLog.log("切磋盟友", "场上不再有玩家阵营单位 → 白心计时恢复、天使恢复普通击退抗性");
            }
            return;
        }
        int now = this.tickCount;
        if (this.duelAlliesScanAt != Integer.MIN_VALUE
                && now - this.duelAlliesScanAt < DUEL_ALLIES_SCAN_INTERVAL) {
            return;
        }
        this.duelAlliesScanAt = now;
        boolean present = this.hasDuelPlayerSideUnits();
        if (present != this.duelAlliesPresent) {
            this.duelAlliesPresent = present;
            com.maidsmart.tool.PromaidLog.log("切磋盟友", present
                    ? "场上出现玩家阵营单位（女仆/宠物/召唤物）→ 白心计时暂停，天使临时霸体"
                    : "场上只剩玩家 → 白心计时恢复，天使恢复普通击退抗性");
        }
    }

    /** R1883：当前是否处于霸体（非切磋常驻；切磋中有玩家阵营单位时生效）。 */
    public boolean hasSuperArmor() {
        return !this.isPlayerDuel() || this.duelAlliesPresent;
    }

    /**
     * R1883：霸体——非切磋常驻；切磋中只有玩家阵营单位在场时临时生效。
     * 用瞬态击退抗性修改器把有效值钳到 100%，不写 base、不落 NBT；火焰由每拍 clearFire 处理。
     */
    private void tickSuperArmor() {
        net.minecraft.world.entity.ai.attributes.AttributeInstance attr =
                this.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE);
        if (attr == null) {
            return;
        }
        boolean want = this.hasSuperArmor();
        net.minecraft.world.entity.ai.attributes.AttributeModifier ours =
                attr.getModifier(SUPER_ARMOR_ID);
        if (!want) {
            if (ours != null) {
                attr.removeModifier(SUPER_ARMOR_ID);
            }
            return;
        }
        double withoutOurs = attr.getValue() - (ours == null ? 0.0D : ours.amount());
        double amount = SUPER_ARMOR_TARGET - withoutOurs;
        if (ours != null && Math.abs(ours.amount() - amount) < 1.0E-7D) {
            return;
        }
        if (ours != null) {
            attr.removeModifier(SUPER_ARMOR_ID);
        }
        if (amount > 1.0E-7D) {
            attr.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    SUPER_ARMOR_ID, amount,
                    net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /** R1514：百器共鸣段 + 有目标 = 客户端画浮游炮红外弹道线，状态包加密到 5 拍。 */
    private boolean laserActive() {
        net.minecraft.world.entity.LivingEntity aim = this.getTarget();
        return aim != null && aim.isAlive() && !aim.isRemoved()
                && this.getPhase().combat()
                && this.getPhase().index() >= AngelRules.HALO_PHASE
                && !this.isReviving() && !this.dying
                && !this.isIntro() && !this.isFarewell()
                && !AngelRules.duelProtectionFor(this);
    }

    /** R1470：切磋中被玩家阵营打过后 5 秒内只挡小额回血（复活/换段满血照常）。
     *  R1780：风灵/夺器定身刚结束的 3 秒同样按禁疗处理，防止定身前吃下的再生在解控瞬间回血。 */
    public boolean isHealSuppressed() {
        // R1714：第 9 段（万法归一）全程禁疗——直接走「玩家打中她」同一条口径：
        // setHealth 层拒绝一切涨血写入，再生 / 瞬间治疗 / 龙卷风回复都写不进去。
        if (this.getPhase().index() >= AngelRules.LAST_PHASE
                && AngelRules.duelProtectionFor(this)) {
            return true;
        }
        if (this.isPostStunHealLocked()) {
            return true;
        }
        return this.isPlayerDuel() && this.tickCount - this.lastPlayerHurtTick < 100;
    }

    /** R1470：记录玩家命中，并清掉再生效果，避免边打边回。R1655：抗性提升一并去掉。 */
    public void notePlayerHurt() {
        this.lastPlayerHurtTick = this.tickCount;
        this.removeEffect(net.minecraft.world.effect.MobEffects.REGENERATION);
        // R1837：出界拉回补偿的 5 秒抗性 V 不在这里被摘掉；窗口结束后恢复原口径
        if (this.tickCount >= this.eyeReliefUntil) {
            this.removeEffect(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE);
        }
    }

    /** R1383：本阶段的"触发敌人"——索敌断了先回落她，再重新扫 */
    public LivingEntity phaseTarget() {
        return this.phaseTarget;
    }

    public void setPhaseTarget(LivingEntity target) {
        this.phaseTarget = target;
    }

    /**
     * 这一位是不是本场切磋的对手（挑战者本人，或挑战者名下的女仆/召唤物）。
     * <p>空袭索敌（{@code FlightTargeting} → {@code LiveThreat}）只认「原版 Enemy / 最近真的交过手」，
     * 而切磋对象是玩家：既不是 Enemy、第一击之前也没有伤害往来 → 目标恒为空，第 4 段的飞行行为
     * 根本不会启动（实机表现就是「拿着重锤站着不动、不起飞」）。这条判据给索敌补上「她是场景 Boss」。
     */
    public boolean isBattleTarget(LivingEntity entity) {
        if (!this.getPhase().combat() || this.battleOrigin != 0 || entity == null || entity == this
                || this.isSpentTarget(entity)) {
            return false; // 非玩家触发的战斗里，玩家阵营永远不是敌人；已定住的目标也不是
        }
        // R1644：家具类物品实体不是战斗单位——别锁成挑战者阵营。
        if (AngelTargeting.isFurnitureEntity(entity)) {
            return false;
        }
        if (entity instanceof Player player) {
            return this.isChallenger(player);
        }
        return this.isChallengerSide(entity);
    }

    /** 挑战者名下（或同主）的友方单位：开战后她也会主动打这些女仆/召唤物 */
    private boolean isChallengerSide(LivingEntity entity) {
        if (!this.getPhase().combat() || this.challenger == null || entity == this) {
            return false;
        }
        if (entity instanceof Player || !(entity instanceof OwnableEntity ownable)) {
            return false;
        }
        UUID owner = ownable.getOwnerUUID();
        return owner != null && owner.equals(this.challenger);
    }

    /**
     * R1375：已经被「定住」的目标——她打上去只会被留一血保护闸门吃掉，永远 0 伤害。
     *
     * <p>两条来源：① 本场里被她锁死并留一血的友方单位（{@code retiredAllies} / 全局
     * {@code AngelRules} 登记）；② 任何受留一血保护（玩家 / 有主单位）且血量已经落到
     * 生存下限的实体。对这两类目标，索敌、空袭与所有自定义伤害链一律视作「没有目标」。
     */
    public boolean isSpentTarget(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        UUID id = entity.getUUID();
        if (this.retiredAllies.containsKey(id) || AngelRules.isRetired(id)) {
            return true;
        }
        // R1660：切磋挑战者到了 1 血也不摘目标——她还要打出收尾一击，
        // 否则玩家永远停在 1 血、切磋永远结束不了。
        if (entity instanceof Player player && this.isPlayerDuel() && this.isChallenger(player)) {
            return false;
        }
        return AngelRules.isProtected(entity)
                && entity.getHealth() <= AngelRules.SURVIVAL_FLOOR + 0.05F;
    }

    /**
     * R1388：刚刚**真的掉了血**的这一位记成敌人（30 秒）。0 态与「非玩家触发」两场里，
     * 是不是原版敌对生物都无所谓——她只认「打我的人」。R1389：有主单位也算（反叛女仆）。
     * 只有 Teto / Khragg 不记。
     */
    public void markThreat(Entity attacker) {
        if (attacker == null || attacker == this || attacker.level() != this.level()) {
            return;
        }
        if (AngelHatmod.isSparedSource(attacker)) {
            return; // R1693：永不索敌表（含其投射物/召唤物）压过记仇
        }
        if (EntityBulletAngel.isPlayerSide(attacker) && !this.isPlayerDuel()) {
            return; // R1692：非切磋不记玩家阵营（含玩家名下的女仆/宠物/召唤物）
        }
        if (this.threatUntil.size() > 16) {
            this.threatUntil.values().removeIf(until -> this.tickCount > until);
        }
        this.threatUntil.put(attacker.getUUID(), this.tickCount + THREAT_TICKS);
    }


    /**
     * R1636：某个单位对玩家造成 ≥1 伤害 / 打死玩家 —— 无条件记成敌人，并当场回一句。
     * 不走 2 秒总闸、不限频（玩家挨打这件事本身就该立刻有反应）；玩家本人不进名单。
     */
    public void notePlayerAttacker(net.minecraft.world.entity.Entity attacker, Player victim,
                                   boolean lethal) {
        if (attacker == null || attacker == this || attacker == victim
                || attacker instanceof Player) {
            return;
        }
        // R1692：永不索敌表与玩家阵营都不算「伤害玩家的敌人」——不记仇、不说复仇台词。
        if (AngelHatmod.isSparedSource(attacker) || EntityBulletAngel.isPlayerSide(attacker)) {
            return;
        }
        this.markThreat(attacker);
        if (this.level().isClientSide) {
            return;
        }
        // R1691：台词不是空话——同 tick 就锁人/开战（细节见 avengeAttacker）。
        this.avengeAttacker(attacker);
        if (victim == null) {
            return;
        }
        net.minecraft.network.chat.Component line = net.minecraft.network.chat.Component.translatable(
                lethal ? "chat.maid_smart.angel.avenge2" : "chat.maid_smart.angel.avenge1",
                attacker.getDisplayName());
        victim.sendSystemMessage(angelSay(line));
    }

    /** R1691：复仇台词已经说过就真的动手——0 态无前摇进战，战斗中就立刻改锁这个人。 */
    private void avengeAttacker(net.minecraft.world.entity.Entity attacker) {
        if (!(attacker instanceof LivingEntity foe) || foe == this || !foe.isAlive()
                || foe.isSpectator() || this.level() != foe.level()
                || this.isReviving() || this.intro || this.dying || this.farewell) {
            return;
        }
        if (AngelHatmod.isSpared(foe) || EntityBulletAngel.isPlayerSide(foe)) {
            return; // R1693：白名单（含其投射物）与玩家阵营永远不因复仇开战
        }
        if (this.distanceToSqr(foe) > AngelTargeting.DISCOVER * AngelTargeting.DISCOVER) {
            return; // 听得到（512 格）但够不着：只留台词，别原地开战
        }
        this.markThreat(foe);
        if (this.getPhase().combat()) {
            AngelTargeting.hurry(this);
            AngelTargeting.resolve(this);
            return;
        }
        this.combatCooldown = 0;
        this.beginHostileBattle(foe, null, 0);
    }

    /** R1388：这一位最近 30 秒内对她造成过实伤害 */
    public boolean isThreat(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        Integer until = this.threatUntil.get(entity.getUUID());
        return until != null && this.tickCount <= until;
    }

    /**
     * R1454：威胁表里距离最近、仍然有效的「打我的人」。
     * <p>玩家挑战这一场里，旧版永远优先锁挑战者本人；复仇女仆 / 反叛女仆贴上来打她时，
     * 本体不还手、只有龙卷风在打，观感很怪。这里给「真的打过她的人」一条最高优先级通道。
     */
    public LivingEntity nearestThreat(double maxDistSqr) {
        if (!(this.level() instanceof ServerLevel server) || this.threatUntil.isEmpty()) {
            return null;
        }
        LivingEntity best = null;
        double bestD = maxDistSqr;
        for (java.util.Map.Entry<UUID, Integer> entry : this.threatUntil.entrySet()) {
            if (this.tickCount > entry.getValue()) {
                continue;
            }
            Entity online = server.getEntity(entry.getKey());
            if (!(online instanceof LivingEntity living) || living == this || !living.isAlive()) {
                continue;
            }
            double d = this.distanceToSqr(living);
            if (d <= bestD) {
                bestD = d;
                best = living;
            }
        }
        return best;
    }

    /** R1388：玩家挑战这一场里优先级最高的目标——挑战者本人（没开战 / 不在线就是 null） */
    public LivingEntity duelTarget() {
        if (this.battleOrigin != 0 || this.challenger == null
                || !(this.level() instanceof ServerLevel server)) {
            return null;
        }
        Entity online = server.getEntity(this.challenger);
        if (online instanceof Player player && player.isAlive() && !player.isSpectator()) {
            // R1666：切磋保护——挑战者切创造就把锁敌丢掉，改打他名下的单位；切回生存自动恢复
            if (!AngelRules.duelProtectionFor(this) || !player.isCreative()) {
                return player;
            }
        }
        return AngelRules.duelProtectionFor(this) ? this.nearestChallengerServant(server) : null;
    }

    /** R1666：挑战者切创造时的替补目标——最近的、挑战者名下的非玩家单位（128 格内）。 */
    private LivingEntity nearestChallengerServant(ServerLevel server) {
        LivingEntity best = null;
        double bestSqr = 128.0D * 128.0D;
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class,
                this.getBoundingBox().inflate(128.0D))) {
            if (e == this || !e.isAlive() || e instanceof Player
                    || !this.isChallengerSide(e) || this.isSpentTarget(e)
                    || AngelRules.isDuelInvincible(e)) {
                continue;
            }
            double d = this.distanceToSqr(e);
            if (d < bestSqr) {
                bestSqr = d;
                best = e;
            }
        }
        return best;
    }

    public void enterPhase(int index) {
        // R1812：从非战斗态进入战斗段 = 这一场真的开打，先把身上的负面药水与外部控制洗掉
        boolean wasCombat = this.getPhase().combat();
        if (!wasCombat && index >= 1 && this.level() instanceof net.minecraft.server.level.ServerLevel entryServer) {
            this.purgeCombatDebuffs(entryServer);
        }
        this.resetActionPose();
        this.setPhase(AngelPhase.of(index));
        // R1439：这一段的原版替代套也算「行装不全」，终局台词沿用 notFull 口径
        if (AngelLoadout.isFallback(index)) {
            this.skippedPhase = true;
        }
        this.idleTicks = 0;
        // R1377：进战斗段就结束"回应玩家"的窗口（开打了就别再盯着刚聊天的那个人）
        this.focusTicks = 0;
        this.focusPlayer = null;
        this.lastCombatTick = this.tickCount;
        // R1383：进段时把"打进来的人"记成阶段敌人，之后目标丢了先回落她
        if (this.getTarget() != null) {
            AngelTargeting.record(this, this.getTarget());
        }
        this.applyAngelCore(this.getMaxHealth());
        this.syncPhaseGlow();
        if (!this.getPhase().combat()) {
            return;
        }
        // 换段 = 换主手 + 换 女仆框架 任务；之后的一切都交给女仆自己的 core 行为
        if (this.level() instanceof ServerLevel server) {
            AngelLoadout.apply(this, server, this.getPhase().index());
            this.clearPhaseSetPiece();
            this.clearWingFx();
            // R1445：第 4 段「天启羽化」起才召唤龙卷风炮台；之后跨段常驻，回 0 态 / 升天才收
            if (this.getPhase().index() >= 4 && !this.tornadoFxSet) {
                this.spawnTornado();
            }
            this.checkPhaseEnclosure(server);
            // R1402：换段演出（扩散环 / 光柱 / 龙吟，段位越高越隆重）
            AngelVfx.phaseBurst(server, this, this.getPhase().index());
            this.phaseFxIndex = this.getPhase().index();
            this.phaseFxTicks = PHASE_FX_TICKS;
        }
    }

    /** R1422：第 4 段翅膀锚点——只在转场开始时捕获一次，之后原地渲染。 */
    boolean hasWingFx() {
        return this.wingFxSet;
    }

    void captureWingFx(double x, double y, double z, double yaw) {
        this.wingFxX = x;
        this.wingFxY = y;
        this.wingFxZ = z;
        this.wingFxYaw = yaw;
        this.wingFxSet = true;
    }

    double wingFxX() {
        return this.wingFxX;
    }

    double wingFxY() {
        return this.wingFxY;
    }

    double wingFxZ() {
        return this.wingFxZ;
    }

    double wingFxYaw() {
        return this.wingFxYaw;
    }

    void clearWingFx() {
        this.wingFxSet = false;
    }

    boolean hasTornadoFx() {
        return this.tornadoFxSet;
    }

    /** R1458：0 = 刚要成形（上一段规模），1 = 本段完全长成。 */
    float tornadoGrow() {
        return this.tornadoFxSet ? Math.max(0.0F, Math.min(1.0F, this.tornadoGrow)) : 1.0F;
    }

    /** R1485：她自己站在风里 → 漏斗粒子用白金色（服务端渲染，客户端不读这个状态）。 */
    boolean isTornadoEmpowered() {
        return this.tornadoEmpowered;
    }

    void captureTornadoFx(double x, double y, double z) {
        this.tornadoFxX = x;
        this.tornadoFxY = y;
        this.tornadoFxZ = z;
        this.tornadoFxSet = true;
        if (!this.level().isClientSide) {
            // R1494：锚点改走 AngelStateNetworking 小包，不再占同步数据槽位
            AngelStateNetworking.send(this);
        }
    }

    /** R1494：服务端当前锚点（没有龙卷风就是 ZERO），给状态包用。 */
    net.minecraft.core.BlockPos serverTornadoPos() {
        return this.tornadoFxSet
                ? net.minecraft.core.BlockPos.containing(this.tornadoFxX, this.tornadoFxY,
                        this.tornadoFxZ)
                : net.minecraft.core.BlockPos.ZERO;
    }

    /** R1494：客户端读龙卷风锚点（ZERO = 无）。 */
    public net.minecraft.core.BlockPos syncedTornadoPos() {
        return AngelStateNetworking.tornadoOf(this.getId());
    }

    /** R1483 / R1489：水平位移超过 64 格才搬龙卷风；短距传送/走位不搬。 */
    private static final double TORNADO_FOLLOW_SQR = 4096.0D;

    private void maybeMoveTornadoToAngel(double oldX, double oldZ) {
        // R1801：坛天使的龙卷风固定在生成点，任何位移都不搬
        if (this.isAltarAnchored()) {
            return;
        }
        // R1666：切磋保护——风眼定桩，普通走位/小传送不搬；
        // R1765：超过 64 格的大传送（含召回）照样把风眼一起搬过来
        double dx = this.getX() - oldX;
        double dz = this.getZ() - oldZ;
        if (this.tornadoFxSet && dx * dx + dz * dz > TORNADO_FOLLOW_SQR) {
            this.moveTornadoToAngel();
        }
    }

    /** R1483：传送后把龙卷风锚点搬到新位置，高度重新取地面。 */
    private void moveTornadoToAngel() {
        if (!this.tornadoFxSet || this.level().isClientSide) {
            return;
        }
        double x = this.getX();
        double z = this.getZ();
        double y = this.getY();
        if (this.level() instanceof ServerLevel server) {
            int ground = server.getHeight(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                    (int) Math.floor(x), (int) Math.floor(z));
            y = Math.min(y, ground + 0.02D);
        }
        double oldX = this.tornadoFxX;
        double oldY = this.tornadoFxY;
        double oldZ = this.tornadoFxZ;
        this.captureTornadoFx(x, y, z);
        this.shiftMiniTornadoes(x - oldX, y - oldY, z - oldZ);
        this.tornadoHoldTicks = 0;
    }

    /** R1489：大龙卷跟随传送时，四只小龙卷按同一位移一起搬，保持相对队形。 */
    private void shiftMiniTornadoes(double dx, double dy, double dz) {
        if (!this.miniTornadoesActive) {
            return;
        }
        for (int i = 0; i < 4; i++) {
            this.miniTornadoX[i] += dx;
            this.miniTornadoY[i] += dy;
            this.miniTornadoZ[i] += dz;
        }
    }

    double tornadoFxX() {
        return this.tornadoFxX;
    }

    double tornadoFxY() {
        return this.tornadoFxY;
    }

    double tornadoFxZ() {
        return this.tornadoFxZ;
    }

    void clearTornadoFx() {
        this.tornadoFxSet = false;
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
        this.tornadoModeLogged = -1;
        this.tornadoEmpowered = false;
        this.tornadoEmpowerLogged = -1;
        this.miniTornadoesActive = false;
        this.tornadoVolleyCount = 0;
        for (int i = 0; i < 4; i++) {
            this.miniHeadingTicks[i] = 0;
            this.miniCarrying[i] = false;
            this.miniAlive[i] = false;
            this.miniLife[i] = 0;
        }
        this.tornadoGrow = 1.0F;
        this.tornadoHoldTicks = 0;
        this.tornadoFireCd = 0;
        this.tornadoSpin.clear();
        this.tornadoFlingUntil.clear();
        this.miniHoldUntil.clear();
        this.tornadoVulnUntil.clear();
        if (this.level() instanceof ServerLevel server) {
            this.clearTornadoLight(server);
        }
        AngelVfx.clearTornadoShells(this.getUUID());
    }

    /** R1483：不再给龙卷风铺隐藏光源；只清理旧存档/旧版本留下的方块。 */
    private void tickTornadoLight(ServerLevel server, int phase) {
        this.clearTornadoLight(server);
    }

    private void clearTornadoLight(ServerLevel server) {
        if (this.tornadoLightBase != null) {
            com.maidsmart.tool.MaidHeldLight.clearExternal(server, this.tornadoLightBase);
            this.tornadoLightBase = null;
        }
        if (this.tornadoLightMid != null) {
            com.maidsmart.tool.MaidHeldLight.clearExternal(server, this.tornadoLightMid);
            this.tornadoLightMid = null;
        }
    }

    /**
     * R1445：第 4 段「天启羽化」召唤龙卷风炮台。高度在召唤时定死（取脚下地面）。
     * R1601：风眼是吸附中心——所有阶段把敌人拉向风眼底；终段升降限幅 75 格。
     */
    void spawnTornado() {
        if (this.duelAttackPaused()) {
            return; // R1789：格挡停手期间不展开龙卷风；6~8 段姿态保留龙卷风
        }
        // R1679：切磋里已经定桩的风眼不再搬家（复活 / 换段都不动）
        if (this.tornadoFxSet && AngelRules.duelProtectionFor(this)) {
            return;
        }
        double x = this.getX();
        double y = this.getY();
        double z = this.getZ();
        // R1801：殉道坛天使的龙卷风固定在坛心生成点，不随她走位搬家
        if (this.isAltarAnchored()) {
            double[] anchor = AngelAltar.anchor();
            if (anchor != null) {
                x = anchor[0];
                y = anchor[1];
                z = anchor[2];
            }
        }
        if (this.level() instanceof ServerLevel server) {
            int ground = server.getHeight(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                    (int) Math.floor(x), (int) Math.floor(z));
            y = Math.min(y, ground + 0.02D);
        }
        this.captureTornadoFx(x, y, z);
        this.tornadoGrow = 1.0F;
        this.tornadoHoldTicks = AngelRules.TORNADO_HOLD_TICKS;
        this.tornadoFireCd = 40;
    }

    /**
     * R1620：把星之魔女从「目标位 + 大脑记忆」里彻底清掉。
     * 投弹 / TNT / 龙卷齐射读的都是这两处；光拦 canAttack 不够（任务还会落回自己的判据）。
     */
    private void purgeWitchTargets() {
        if (this.level().isClientSide || AngelTargeting.duelPatchLoaded()) {
            return;
        }
        LivingEntity target = this.getTarget();
        if (target != null && AngelTargeting.isStarWitch(target)) {
            this.setTargetInternal(null);
            if (this.tickCount % 40 == 0) {
                com.maidsmart.tool.PromaidLog.log("魔女", "目标位锁着魔女 → 已清空 target");
            }
        }
        try {
            boolean held = this.getBrain().getMemory(
                            net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET)
                    .map(AngelTargeting::isStarWitch).orElse(false);
            if (held) {
                this.getBrain().eraseMemory(
                        net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET);
                if (this.tickCount % 40 == 0) {
                    com.maidsmart.tool.PromaidLog.log("魔女", "大脑 ATTACK_TARGET 锁着魔女 → 已抹掉记忆");
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBulletAngel.witchPurge", ignored);
        }
    }

    /**
     * R1445：龙卷风的游戏逻辑（每拍，服务端）——原地 5 秒后只在水平方向以潜行速度追她；
     * 周期性向锁敌射程内的敌人齐射粒子炮弹。R1601：所有阶段统一吸附——半径 100 从
     * 四面八方把敌人拉向风眼底，越远吸力越强。
     * 粒子与炮弹结算在 {@link AngelVfx#tornadoTick}。
     */
    void tickTornadoField(ServerLevel server) {
        if (!this.tornadoFxSet || this.dying || this.farewell || this.leaving
                || this.duelAttackPaused()) {
            return;
        }
        int phase = Math.max(1, this.getPhase().index());
        this.tickTornadoLight(server, phase);
        // R1458：复活期间龙卷风只做「长个儿」——从上一段规模长到下一段规模，
        // 卷人 / 齐射 / 炮弹全部停摆，别在换段演出里继续打人。
        if (this.isReviving()) {
            this.tornadoGrow = Math.max(0.0F, Math.min(1.0F,
                    1.0F - this.reviveTicks / (float) AngelRules.REVIVE_TICKS));
            this.tornadoEmpowered = false;
            return;
        }
        this.tornadoGrow = 1.0F;
        if (this.tornadoHoldTicks > 0) {
            this.tornadoHoldTicks--;
        } else if (!AngelRules.duelProtectionFor(this) && !this.isAltarAnchored()) {
            // R1666：切磋保护——风眼定桩，不再追着她跑（玩家可以走出风区）
            double dx = this.getX() - this.tornadoFxX;
            double dz = this.getZ() - this.tornadoFxZ;
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d > 2.0D) {
                double step = Math.min(d, AngelRules.TORNADO_MOVE_SPEED);
                double k = step / Math.max(d, 1.0E-4D);
                this.tornadoFxX += dx * k;
                this.tornadoFxZ += dz * k;
            }
        }
        // R1604：风眼平滑跟随期间每 10 拍补一次锚点同步——吸附范围球（客户端）跟着风眼走
        if (this.tickCount % 10L == 0L) {
            this.captureTornadoFx(this.tornadoFxX, this.tornadoFxY, this.tornadoFxZ);
        }
        // R1605：空战高度天花板——天使与玩家名下的空袭女仆都不能飞出吸附球上方，
        // 越飞越高在这里每拍压回球内（吸附名单对玩家名下单位天然豁免，这里补位）
        double capY = this.tornadoFxY + TORNADO_PULL_RADIUS;
        Vec3 selfV = this.getDeltaMovement();
        if (this.getY() > capY && selfV.y > 0.0D) {
            this.setDeltaMovement(selfV.x, 0.0D, selfV.z);
        }
        AABB capBox = new AABB(this.tornadoFxX - TORNADO_PULL_RADIUS, capY - 8.0D,
                this.tornadoFxZ - TORNADO_PULL_RADIUS, this.tornadoFxX + TORNADO_PULL_RADIUS,
                capY + 320.0D, this.tornadoFxZ + TORNADO_PULL_RADIUS);
        for (com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid pm
                : server.getEntitiesOfClass(com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid.class,
                capBox, e -> true)) {
            if (pm == this || !pm.isAlive() || !isPlayerSide(pm) || pm.getY() <= capY) {
                continue;
            }
            Vec3 v = pm.getDeltaMovement();
            if (v.y > 0.0D) {
                pm.setDeltaMovement(v.x, 0.0D, v.z);
            }
        }
        if (this.miniTornadoesActive) {
            this.tickMiniTornadoes(server, phase);
        }
        if (--this.tornadoFireCd <= 0) {
            int interval = AngelVfx.tornadoVolleyInterval(phase);
            this.tornadoFireCd = interval;
            this.fireTornadoVolley(server, phase);
            // R1523：每 3 次齐射发射四只小龙卷
            this.tornadoVolleyCount++;
            if (phase >= AngelVfx.MINI_TORNADO_PHASE && this.tornadoVolleyCount % 3 == 0
                    && !this.miniTornadoesActive) {
                this.spawnMiniTornadoes();
            }
        }
        // R1618：她自己离风眼 >128 格也每拍收回（不只依赖 move 回调与 tick 尾部）
        this.teleportSelfIfOutsideSphere();
        this.tickTornadoEmpowerment(phase);
        // R1602：全阶段统一吸附；卷起段（6+）原有卷起/旋转/甩出照旧——吸附只在漏斗外补位
        this.tickTornadoSuction(server, phase);
        // R2112：飞天自食移到主 tick（第 4 段起常驻，不依赖龙卷风是否在场）
        if (!isPullOnlyTornadoPhase(phase)) {
            this.tickTornadoLift(server, phase);
        }
        // R1486：主漏斗也能把弹射物卷停（玩家子弹与她自己的子弹除外）
        this.tickTornadoProjectiles(server, this.tornadoFxX, this.tornadoFxY, this.tornadoFxZ,
                AngelVfx.tornadoPullRadius(phase), AngelVfx.tornadoFunnelRadius(phase),
                AngelVfx.tornadoHeight(phase));
    }

    /** R1485：每拍判定她自己是否在风里；在风里才续吸收 II / 再生 II，离开后 6 秒自然结束。 */
    private void tickTornadoEmpowerment(int phase) {
        boolean on = this.computeTornadoEmpowered(phase);
        int state = on ? 1 : 0;
        if (this.tornadoEmpowerLogged != state) {
            this.tornadoEmpowerLogged = state;
            com.maidsmart.tool.PromaidLog.log("龙卷风", "共鸣=" + (on ? "白金色" : "粉蓝")
                    + " absorb=" + this.getAbsorptionAmount() + " hp=" + this.getHealth());
        }
        this.tornadoEmpowered = on;
        if (!on) {
            return;
        }
        // R1815：在风里就清自身负面（护佑面）；每拍只清 HARMFUL，不动禁疗状态
        com.maidsmart.combat.TornadoSuppression.clearHarmful(this);
        if (this.tickCount % 20 != 0) {
            return;
        }
        this.addEffect(new MobEffectInstance(
                net.minecraft.world.effect.MobEffects.ABSORPTION, 120, 1, false, true));
        this.addEffect(new MobEffectInstance(
                net.minecraft.world.effect.MobEffects.REGENERATION, 120, 1, false, true));
    }

    /** R1485 / R1489：只有她自己进入主漏斗才转白金色、才吃 buff；小龙卷不参与。 */
    private boolean computeTornadoEmpowered(int phase) {
        double radius = AngelVfx.tornadoFunnelRadius(phase) + 1.5D;
        double height = AngelVfx.tornadoHeight(phase) + 2.0D;
        return insideTornado(this, this.tornadoFxX, this.tornadoFxY, this.tornadoFxZ,
                radius, height);
    }

    private static boolean insideTornado(LivingEntity e, double x, double y, double z,
                                         double radius, double height) {
        double dx = e.getX() - x;
        double dz = e.getZ() - z;
        double py = e.getY();
        return dx * dx + dz * dz <= radius * radius && py >= y - 1.0D && py <= y + height;
    }

    /** R1486：百器共鸣后四只小龙卷持续存在——在大龙卷 64 格内随机游走，速度约大龙卷的 3 倍。 */
        /** R1523：大龙卷每 3 次齐射发射四只小龙卷——一次性弹体，回到大龙卷即消失。 */
    private void spawnMiniTornadoes() {
        this.miniTornadoesActive = true;
        for (int i = 0; i < 4; i++) {
            this.miniTornadoX[i] = this.tornadoFxX + AngelVfx.miniOffsetX(i);
            this.miniTornadoY[i] = this.tornadoFxY;
            this.miniTornadoZ[i] = this.tornadoFxZ + AngelVfx.miniOffsetZ(i);
            this.miniHeading[i] = Math.atan2(this.miniTornadoZ[i] - this.tornadoFxZ,
                    this.miniTornadoX[i] - this.tornadoFxX);
            this.miniAlive[i] = true;
            this.miniLife[i] = 0;
            this.miniCarrying[i] = false;
        }
        com.maidsmart.tool.PromaidLog.log("龙卷风", "齐射：四只小龙卷发射");
    }

    /**
     * R1523：小龙卷改为大龙卷的弹体——先追击非玩家敌人，捕到后驮回大龙卷；
     * 没有目标或超出寿命就自行回巢；回到大龙卷（松手结算伤害）后消失。
     */
    private void tickMiniTornadoes(ServerLevel server, int phase) {
        double radius = AngelVfx.miniTornadoFunnelRadius(phase);
        double height = AngelVfx.miniTornadoHeight(phase);
        int alive = 0;
        for (int i = 0; i < 4; i++) {
            if (!this.miniAlive[i]) {
                continue;
            }
            if (++this.miniLife[i] > AngelVfx.MINI_LIFE_TICKS) {
                this.miniAlive[i] = false;
                continue;
            }
            boolean homing = this.miniCarrying[i];
            LivingEntity chase = homing ? null : this.nearestMiniTarget(server, i);
            double homeX = this.miniTornadoX[i] - this.tornadoFxX;
            double homeZ = this.miniTornadoZ[i] - this.tornadoFxZ;
            double homeD = Math.sqrt(homeX * homeX + homeZ * homeZ);
            // R1524：没有敌人时先向外飞一段，不然一出生就回巢，看起来像没发射
            boolean outbound = chase == null && !homing
                    && this.miniLife[i] < AngelVfx.MINI_OUT_TICKS
                    && homeD < AngelVfx.MINI_OUT_RADIUS;
            if (chase != null) {
                double tx = chase.getX() - this.miniTornadoX[i];
                double tz = chase.getZ() - this.miniTornadoZ[i];
                if (Math.abs(tx) + Math.abs(tz) > 1.0E-4D) {
                    this.miniHeading[i] = Math.atan2(tz, tx);
                }
            } else if (!outbound) {
                double tx = this.tornadoFxX - this.miniTornadoX[i];
                double tz = this.tornadoFxZ - this.miniTornadoZ[i];
                if (Math.abs(tx) + Math.abs(tz) > 1.0E-4D) {
                    this.miniHeading[i] = Math.atan2(tz, tx);
                }
            }
            boolean returning = chase == null && !outbound;
            double speed = returning ? AngelVfx.MINI_HOME_SPEED : AngelVfx.MINI_TORNADO_SPEED;
            this.miniTornadoX[i] += Math.cos(this.miniHeading[i]) * speed;
            this.miniTornadoZ[i] += Math.sin(this.miniHeading[i]) * speed;
            this.miniTornadoY[i] = this.tornadoFxY;
            double dx = this.miniTornadoX[i] - this.tornadoFxX;
            double dz = this.miniTornadoZ[i] - this.tornadoFxZ;
            double d = Math.sqrt(dx * dx + dz * dz);
            boolean release = d <= AngelVfx.MINI_RELEASE_DIST;
            int caught = this.miniTornadoBurn(server, this.miniTornadoX[i], this.miniTornadoY[i],
                    this.miniTornadoZ[i], radius, height, this.miniHeading[i], speed, release);
            this.miniCarrying[i] = caught > 0 && !release;
            if (release) {
                this.miniAlive[i] = false;
                continue;
            }
            this.tickTornadoProjectiles(server, this.miniTornadoX[i], this.miniTornadoY[i],
                    this.miniTornadoZ[i], radius + 3.0D, radius, height);
            alive++;
        }
        if (alive == 0) {
            this.miniTornadoesActive = false;
        }
    }

    /** R1523：小龙卷追击范围内的最近合法目标——玩家永远不在名单里。 */
    private LivingEntity nearestMiniTarget(ServerLevel server, int i) {
        double cx = this.miniTornadoX[i];
        double cy = this.miniTornadoY[i];
        double cz = this.miniTornadoZ[i];
        double r = AngelVfx.MINI_CHASE_RADIUS;
        AABB box = new AABB(cx - r, cy - 12.0D, cz - r, cx + r, cy + 12.0D, cz + r);
        LivingEntity best = null;
        double bestD = r * r;
        for (LivingEntity entity : server.getEntitiesOfClass(LivingEntity.class, box)) {
            if (!this.isTornadoTarget(entity)) {
                continue;
            }
            double d = entity.distanceToSqr(cx, cy, cz);
            if (d <= bestD) {
                bestD = d;
                best = entity;
            }
        }
        return best;
    }

    /** R1523：这一格小龙卷还在不在——渲染按它跳过已回巢的弹体。 */
    boolean miniTornadoAlive(int i) {
        return this.miniAlive[i];
    }

    /**
     * R1504：狐之梦火帧伤——每拍对圈内名单单位结算 1 点并点燃（清无敌帧）。
     * R1507：圈内单位吃「随行速度」并被 miniHoldUntil 锁住，期间不吃大龙卷吸附。
     * R1510：驮着人时加速回大龙卷；{@code release} 时只结算伤害、松手交给大龙卷。
     *
     * @return 本拍圈内捕捉到的目标数
     */
    private int miniTornadoBurn(ServerLevel server, double cx, double cy, double cz,
                                double radius, double height, double heading,
                                double carrySpeed, boolean release) {
        int caught = 0;
        double boxR = radius + 1.0D;
        AABB box = new AABB(cx - boxR, cy - 2.0D, cz - boxR,
                cx + boxR, cy + height + 2.0D, cz + boxR);
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, box)) {
            if (!this.isTornadoTarget(e)) {
                continue;
            }
            double dx = e.getX() - cx;
            double dz = e.getZ() - cz;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            boolean vertical = e.getY() >= cy - 1.0D && e.getY() <= cy + height + 2.0D;
            if (horiz > radius || !vertical) {
                continue;
            }
            caught++;
            e.setRemainingFireTicks(60); // 燃烧 3 秒
            e.invulnerableTime = 0;
            e.hurt(AngelRules.foxDreamFire(server, this),
                    AngelTuning.skill(AngelTuning.foxfireDamage()));
            // R1815：小龙卷每拍狐火刷新 5 秒禁疗
            com.maidsmart.combat.TornadoSuppression.apply(e);
            if (e instanceof Mob mob) {
                mob.getNavigation().stop(); // 随行期间停寻路，免得它跟风较劲
            }
            if (release) {
                // R1510：到大龙卷旁边了——松手，让大龙卷的吸附/卷起接管
                this.miniHoldUntil.remove(e.getUUID());
                continue;
            }
            // R1525：不再沿飞行方向推——向小龙卷中心吸附并卷起，敌人被“打包”随它回巢
            double angle = Math.atan2(dz, dx) + 0.42D;
            double orbitR = Math.max(0.6D, Math.min(radius - 0.3D, horiz * 0.92D));
            double mvx = Math.cos(heading) * carrySpeed;
            double mvz = Math.sin(heading) * carrySpeed;
            double vy = e.getY() < cy + height - 0.8D ? 0.16D : 0.02D;
            e.setDeltaMovement(new Vec3(
                    (Math.cos(angle) * orbitR - dx) * 0.55D + mvx, vy,
                    (Math.sin(angle) * orbitR - dz) * 0.55D + mvz));
            e.hasImpulse = true;
            this.miniHoldUntil.put(e.getUUID(), this.tickCount + 10L);
        }
        return caught;
    }

    /** R1486：弹射物也像生物一样被卷起来——玩家子弹、她自己的子弹与魔女的攻击除外。 */
    private void tickTornadoProjectiles(ServerLevel server, double cx, double cy, double cz,
                                        double catchRadius, double funnelRadius, double height) {
        double boxR = catchRadius + 1.0D;
        AABB box = new AABB(cx - boxR, cy - 2.0D, cz - boxR, cx + boxR,
                cy + height + 2.0D, cz + boxR);
        for (net.minecraft.world.entity.projectile.Projectile p
                : server.getEntitiesOfClass(net.minecraft.world.entity.projectile.Projectile.class,
                box)) {
            if (!p.isAlive() || p.isRemoved()) {
                continue;
            }
            Entity owner = p.getOwner();
            if (owner == this || owner instanceof EntityBulletAngel
                    || AngelHatmod.isHatmodMob(p) || AngelHatmod.isHatmodMob(owner)
                    || (owner instanceof LivingEntity living
                        && (AngelRules.isProtected(living) || AngelRules.isWitchImmune(living)))) {
                // 玩家阵营（含玩家本人/其女仆）、她自己的子弹不拦；
                // R1786：魔女不在龙卷名单里，她打出的弹体也不该被卷走（白名单要覆盖弹体）。
                continue;
            }
            double dx = cx - p.getX();
            double dz = cz - p.getZ();
            double horiz = Math.sqrt(dx * dx + dz * dz);
            double py = p.getY();
            if (horiz > catchRadius || py < cy - 1.0D || py > cy + height + 1.0D) {
                continue;
            }
            double angle = Math.atan2(dz, dx) + 0.42D;
            double orbitR = Math.max(0.6D,
                    Math.min(Math.max(0.8D, funnelRadius - 0.3D), horiz * 0.92D));
            double mx = Math.cos(angle) * orbitR - dx;
            double mz = Math.sin(angle) * orbitR - dz;
            double vy = py < cy + height - 0.8D ? 0.18D : 0.02D;
            p.setDeltaMovement(mx * 0.55D, vy, mz * 0.55D);
            p.hurtMarked = true;
        }
    }

    /** R1486：小龙卷是否已出现（渲染与共鸣判定都读这个）。 */
    boolean hasMiniTornadoes() {
        if (!this.miniTornadoesActive) {
            return false;
        }
        for (boolean alive : this.miniAlive) {
            if (alive) {
                return true;
            }
        }
        return false;
    }

    double miniTornadoX(int i) {
        return this.miniTornadoX[i];
    }

    double miniTornadoY(int i) {
        return this.miniTornadoY[i];
    }

    double miniTornadoZ(int i) {
        return this.miniTornadoZ[i];
    }

    /**
     * R1451：八方齐射——一次 8 颗。有敌人时 8 发全部锁敌（按距离从近到远，
     * 超过 8 个取最近 8 个；不足 8 个循环瞄准）；没有敌人时才回到固定 8 向空放，
     * 落点照样 AOE。
     */
    private void fireTornadoVolley(ServerLevel server, int phase) {
        // R1539：发射音在齐射起点响一次（火球），不再每颗炮弹各响一次
        AngelVfx.tornadoVolleySound(server, this);
        double range = AngelVfx.tornadoRange(phase);
        // R1765：鞘翅惩罚——挑战者滑翔时齐射射程扩到 128 格，直取他的当前位置
        Player glider = this.challenger == null ? null
                : server.getServer().getPlayerList().getPlayer(this.challenger);
        boolean elytraChase = glider != null && glider.isAlive()
                && AngelRules.elytraPunished(glider)
                && !this.elytraGraceActive();
        if (elytraChase) {
            range = Math.max(range, 128.0D);
        }
        double r2 = range * range;
        double cy = this.tornadoFxY + 1.0D;
        AABB box = new AABB(this.tornadoFxX - range, this.tornadoFxY - 8.0D,
                this.tornadoFxZ - range, this.tornadoFxX + range,
                this.tornadoFxY + AngelVfx.tornadoHeight(phase) + 8.0D,
                this.tornadoFxZ + range);
        List<LivingEntity> targets = new ArrayList<>();
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, box)) {
            if (this.isAngelAttackTarget(e)
                    && e.distanceToSqr(this.tornadoFxX, cy, this.tornadoFxZ) <= r2) {
                targets.add(e);
            }
        }
        targets.sort(java.util.Comparator.comparingDouble(
                e -> e.distanceToSqr(this.tornadoFxX, cy, this.tornadoFxZ)));
        if (!targets.isEmpty()) {
            int n = Math.min(8, targets.size());
            for (int i = 0; i < 8; i++) {
                LivingEntity aim = targets.get(i % n);
                double dx = aim.getX() - this.tornadoFxX;
                double dz = aim.getZ() - this.tornadoFxZ;
                AngelVfx.fireTornadoShell(server, this, aim, dx, dz, phase);
            }
            return;
        }
        for (int i = 0; i < 8; i++) {
            double center = Math.PI * 2.0D * i / 8.0D;
            AngelVfx.fireTornadoShell(server, this, null, Math.cos(center), Math.sin(center),
                    phase);
        }
    }

    /**
     * R1601：所有阶段统一吸附——从四面八方把目标拉向风眼底（水平+竖直三向），
     * 半径 100 全段一致；离得越远吸力越强（近处 0.06、100 格处 0.40 格/拍）。
     * 玩家与天使本体不进名单（isTornadoTarget 口径不变）。
     */
    private void tickTornadoSuction(ServerLevel server, int phase) {
        if (this.tornadoModeLogged != phase) {
            this.tornadoModeLogged = phase;
            com.maidsmart.tool.PromaidLog.log("龙卷风", "phase=" + phase + " 统一吸附");
        }
        double funnel = AngelVfx.tornadoFunnelRadius(phase);
        double height = AngelVfx.tornadoHeight(phase);
        double baseX = this.tornadoFxX;
        double baseY = this.tornadoFxY;
        double baseZ = this.tornadoFxZ;
        if (this.tickCount % 40 == 0) {
            int total = 0;
            int cand = 0;
            int exempt = 0;
            int highCount = 0;
            java.util.List<String> sample = new java.util.ArrayList<>();
            AABB wide = new AABB(baseX - 256.0D, baseY - 120.0D, baseZ - 256.0D,
                    baseX + 256.0D, baseY + 512.0D, baseZ + 256.0D);
            for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, wide)) {
                total++;
                boolean ok = this.isTornadoTarget(e);
                boolean ex = isSuctionExempt(e);
                double d = Math.sqrt(Math.pow(e.getX() - baseX, 2.0D)
                        + Math.pow(e.getY() - baseY, 2.0D)
                        + Math.pow(e.getZ() - baseZ, 2.0D));
                if (ok && !ex) {
                    cand++;
                    if (d > TORNADO_PULL_RADIUS) {
                        highCount++;
                    }
                }
                if (ex) {
                    exempt++;
                }
                if (sample.size() < 4) {
                    sample.add(e.getClass().getSimpleName() + "(d=" + (int) d
                            + ",dy=" + (int) (e.getY() - baseY)
                            + ",target=" + ok + ",exempt=" + ex + ")");
                }
            }
            com.maidsmart.tool.PromaidLog.log("吸附诊断", "phase=" + phase
                    + " 眼Y=" + (int) baseY + " 范围内=" + total + " 合格=" + cand
                    + " 豁免=" + exempt + " 高位=" + highCount + " 样本=" + sample);
        }
        // R1618：吸附球上沿再抬 200 格——鞘翅飞到风眼上方百格以外也要进名单
        AABB box = new AABB(baseX - TORNADO_PULL_RADIUS, baseY - TORNADO_PULL_RADIUS,
                baseZ - TORNADO_PULL_RADIUS, baseX + TORNADO_PULL_RADIUS,
                baseY + TORNADO_PULL_RADIUS + 512.0D, baseZ + TORNADO_PULL_RADIUS);
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, box)) {
            if (!this.isTornadoTarget(e) || this.isMiniHeld(e)) {
                continue; // R1507：小龙卷驮着的不吸——两套力会互相抢速度
            }
            // R1602：被动生物 / 未激怒中立 / teto / Khragg / 唐嘉琦 不进吸附
            if (isSuctionExempt(e)) {
                continue;
            }
            double dx = baseX - e.getX();
            double dy = baseY - e.getY();
            double dz = baseZ - e.getZ();
            double dist = Math.max(1.0E-4D, Math.sqrt(dx * dx + dy * dy + dz * dz));
            // R1618：高空目标放宽到球外 200 格——下面走位置牵引，纯速度会被飞行 AI 每拍覆盖
            boolean high = e.getY() > baseY + TORNADO_PULL_RADIUS;
            if (dist < 0.35D || dist > TORNADO_PULL_RADIUS + (high ? 512.0D : 0.0D)) {
                continue;
            }
            // R1525：进漏斗才有易伤标记（吸附半径是另一回事）
            double horiz = Math.sqrt(dx * dx + dz * dz);
            if (horiz <= funnel && e.getY() >= baseY - 1.0D
                    && e.getY() <= baseY + height) {
                this.tornadoVulnUntil.put(e.getUUID(), this.tickCount + 5L);
                // R1815：大漏斗接触每 20 拍挂禁疗
                if (this.tickCount % 20 == 0) {
                    com.maidsmart.combat.TornadoSuppression.apply(e);
                }
            }
            // R1601：越远吸力越强
            double pull = 0.06D + Math.min(1.0D, dist / TORNADO_PULL_RADIUS) * 0.34D;
            if (e instanceof Mob mob) {
                mob.getNavigation().stop();
            }
            double ux = dx / dist;
            double uy = dy / dist;
            double uz = dz / dist;
            if (high) {
                // R1618：位置牵引——越远拽得越狠；竖直再放大，先拽回风眼高度
                double step = Math.min(4.0D, 0.4D + (dist - TORNADO_PULL_RADIUS) * 0.05D);
                e.setPos(e.getX() + ux * step,
                        e.getY() + uy * step * 1.8D, e.getZ() + uz * step);
                e.setDeltaMovement(0.0D, Math.min(e.getDeltaMovement().y, -0.12D), 0.0D);
                continue;
            }
            e.setDeltaMovement(ux * pull, uy * pull, uz * pull);
        }
    }

    /**
     * R1722：鞘翅惩罚——切磋里穿鞘翅（含鞘翅胸甲）的挑战者被龙卷风「拖」向风眼，并吃狐火。
     * <p>刻意**不并进普通单位的吸附 / 卷起链路**：玩家不进 tornadoSpin、miniHoldUntil、易伤标记，
     * 也不会被抬起来——只在他自己的速度上叠一点向风眼的加速度，滑翔照旧成立，只是被拖着走。
     * 判据每拍现读（{@link AngelRules#elytraPunished}），脱下鞘翅立刻停止。
     */
    /** R1766：鞘翅起飞宽限是否生效（每次起飞 30 秒自由时间）。 */
    boolean elytraGraceActive() {
        return this.tickCount < this.elytraGraceUntil;
    }


    /** R1766：跟踪挑战者的起飞沿——false→true 的那一拍发放 30 秒宽限。 */
    private void tickElytraGrace(ServerLevel server) {
        if (!this.isPlayerDuel() || this.dying || this.farewell || this.leaving
                || this.challenger == null) {
            this.challengerWasGliding = false;
            this.elytraWarned5s = false;
            return;
        }
        Player player = server.getServer().getPlayerList().getPlayer(this.challenger);
        if (player == null || !player.isAlive()) {
            return;
        }
        boolean gliding = player.isFallFlying();
        if (gliding && !this.challengerWasGliding) {
            this.elytraGraceUntil = this.tickCount + ELYTRA_GRACE_TICKS;
            this.elytraWarned5s = false;
            // R1774：每次起飞都在聊天栏提示风压逼近（不是 actionbar；宽限期内也会发）
            if (AngelRules.duelProtection()) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "hint.maid_smart.angel.elytra_wind"), false);
            }
        }
        // R1774：宽限只剩 5 秒（100 拍）时红字提醒一次；落地或重新起飞会重置这一口
        long remaining = this.elytraGraceUntil - this.tickCount;
        if (gliding && !this.elytraWarned5s && remaining > 0 && remaining <= 100
                && AngelRules.duelProtection()) {
            this.elytraWarned5s = true;
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                            "hint.maid_smart.angel.elytra_wind_5s")
                    .withStyle(net.minecraft.ChatFormatting.RED), false);
        }
        this.challengerWasGliding = gliding;
    }





    private void tickElytraPunish(ServerLevel server, int phase) {
        if (phase < 4 || !this.isPlayerDuel() || this.dying || this.farewell || this.leaving
                || this.challenger == null) {
            return;
        }
        Player player = server.getServer().getPlayerList().getPlayer(this.challenger);
        if (player == null || !player.isAlive() || player.isSpectator()
                || !AngelRules.elytraPunished(player)) {
            return;
        }
        // R1766：起飞宽限期内不惩罚（吸附 / 火球 / 雷电 / 陨石全停）
        if (this.elytraGraceActive()) {
            return;
        }
        // R1774：切磋里龙卷风定桩，玩家追着她飞远后旧版按龙卷风锚点判半径，
        // 惩罚几乎只在第 4 段出现。第 5 段起风压跟着她走（以她当前位置为风眼），
        // 第 4 段仍拖向龙卷风；龙卷风不在场时也退回她自身，保证后段照常生效。
        boolean windFollowsAngel = !this.isAltarAnchored()
                && (phase >= 5 || !this.tornadoFxSet);
        double cx = windFollowsAngel ? this.getX() : this.tornadoFxX;
        double cy = windFollowsAngel ? this.getY() : this.tornadoFxY;
        double cz = windFollowsAngel ? this.getZ() : this.tornadoFxZ;
        double height = AngelVfx.tornadoHeight(phase);
        // R1765：鞘翅惩罚加重——吸附半径保底 128 格，128 格内始终有吸力
        double pullRadius = Math.max(AngelVfx.tornadoPullRadius(phase), 128.0D);
        double dx = cx - player.getX();
        double dz = cz - player.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        // R1730：出吸附半径就不再吸（R1765：鞘翅的半径保底 128 格，外缘仍有保底吸力）
        if (horiz < 0.8D || horiz > pullRadius) {
            return;
        }
        // R1730：越**近**吸得越狠——贴着风眼最狠，向外线性衰减；
        // R1765：外缘不再降到 0——保底 0.25 格/拍，128 格内都拽得住
        double pull = 0.30D * (1.0D - Math.min(1.0D, horiz / Math.max(1.0D, pullRadius)))
                + 0.25D;
        // R1723：吸引=在原有速度上**加**一个朝风眼的矢量，不覆盖、不衰减——
        // 与空袭女仆被吸附时的口径一致：速度还在，只是被拽偏
        Vec3 v = player.getDeltaMovement();
        player.setDeltaMovement(v.x + dx / horiz * pull, v.y, v.z + dz / horiz * pull);
        syncMotion(player);
        // R1765：雷电每轮劈他当前所在位置（含空中），陨石全程动态索敌——保证命中率
        if (this.tickCount % 40 == 0) {
            AngelVfx.elytraBolt(server, this, player);
        }
        if (this.tickCount % 72 == 0) {
            AngelVfx.spawnTrackingMeteor(server, this, player);
        }
        // 狐火：进到火圈（漏斗半径内、风眼以上）每 20 拍一小口，并点燃 3 秒
        if (horiz <= AngelVfx.tornadoFunnelRadius(phase)
                && player.getY() >= cy - 1.0D
                && player.getY() <= cy + height
                && this.tickCount % 20 == 0) {
            // R1735：切磋里她收手——已经留到 1 血的挑战者不再点火：火焰跳伤是原版无主伤害，
            // 闸门认不出来，留手之后被自己点的火烧死就等于没留手。
            if (player.getHealth() > AngelRules.SURVIVAL_FLOOR + 0.05F) {
                player.setRemainingFireTicks(60);
            }
            // R1735：狐火归因到她——1 血闸门认得出这一口，死亡文案也会带名字。
            player.hurt(AngelRules.foxDreamFireOf(server, this),
                    AngelTuning.skill(AngelTuning.foxfireDamage()));
        }
    }

    /** R1722：玩家的速度改动必须补一个 motion 包，否则客户端下一拍按自己的速度结算回去。 */
    private static void syncMotion(LivingEntity e) {
        if (e instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.connection.send(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
    }

    /** R1753 / R1881：飞天（4 段起、离地）续航——血量低于六成时每 5 秒吃一口背包食物，
     * 回血量按原版营养值，食物自带效果照常应用；不再有金苹果 40 点的自定义大口。 */
    private void tickAerialEat(ServerLevel server, int phase) {
        if (!this.getPhase().combat() || phase < 4
                || this.isReviving() || this.isIntro() || this.dying
                || this.farewell || this.leaving || this.onGround()
                || this.isUsingItem() || this.isHealSuppressed()) {
            return;
        }
        // R2112：严格以内部权柄血量为准；外部模组可给 getHealth() 注入同步偏移，
        // 不能拿被污染的返回值当回血基数（否则会被算成 0 血，回血反而把权柄压到 4）。
        float coreNow = AngelGuard.coreHealth(this);
        if (!Float.isFinite(coreNow) || coreNow < 0.0F) {
            coreNow = this.getHealth();
        }
        if (!Float.isFinite(coreNow) || coreNow < 0.0F) {
            coreNow = 0.0F;
        }
        if (this.tickCount - this.aerialEatAt < 100L
                || coreNow > this.getMaxHealth() * 0.6F) {
            return;
        }
        net.neoforged.neoforge.items.ItemStackHandler bag = this.getMaidInv();
        if (bag == null) {
            return;
        }
        int bestSlot = -1;
        boolean bestGolden = false;
        int bestNutrition = -1;
        net.minecraft.world.food.FoodProperties bestProps = null;
        for (int i = 0; i < bag.getSlots(); i++) {
            ItemStack stack = bag.getStackInSlot(i);
            if (stack.isEmpty() || !stack.has(net.minecraft.core.component.DataComponents.FOOD)) {
                continue;
            }
            net.minecraft.world.food.FoodProperties props =
                    stack.get(net.minecraft.core.component.DataComponents.FOOD);
            int nutrition = props == null ? 0 : props.nutrition();
            String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            boolean golden = "golden_apple".equals(path)
                    || "enchanted_golden_apple".equals(path);
            if (golden || nutrition > bestNutrition) {
                bestSlot = i;
                bestGolden = golden;
                bestNutrition = nutrition;
                bestProps = props;
                if (golden) {
                    break;
                }
            }
        }
        if (bestSlot < 0) {
            return;
        }
        ItemStack stack = bag.getStackInSlot(bestSlot);
        bag.setStackInSlot(bestSlot,
                stack.getCount() > 1 ? stack.copyWithCount(stack.getCount() - 1) : ItemStack.EMPTY);
        float beforeHeal = AngelGuard.coreHealth(this);
        if (!Float.isFinite(beforeHeal) || beforeHeal < 0.0F) {
            beforeHeal = coreNow;
        }
        // R1881：原版食物口径——营养值就是回血量，金苹果/附魔金苹果只额外给它们本来的
        // 吸收/再生效果，不再用 40 点自定义治疗。
        // R2112：只允许把权柄血量抬高，绝不因外部 getHealth 偏移读出的低值反向下调。
        float heal = Math.max(0, bestNutrition);
        float targetCore = Math.max(beforeHeal, Math.min(this.getMaxHealth(), beforeHeal + heal));
        this.applyFoodEffects(bestProps);
        this.applyAngelCore(targetCore);
        AngelGuard.scrubExternalHealthOffset(this);
        float afterHeal = AngelGuard.coreHealth(this);
        if (!Float.isFinite(afterHeal)) {
            afterHeal = targetCore;
        }
        this.aerialEatAt = this.tickCount;
        com.maidsmart.tool.PromaidLog.log("飞天自食", "第 " + phase + " 段吃"
                + (bestGolden ? "金苹果" : "食物") + " 回 "
                + (afterHeal - beforeHeal) + " 点（营养 " + bestNutrition
                + "，权柄 " + beforeHeal + "→" + afterHeal
                + "，返回=" + this.getHealth() + "，5 秒一口）");
        AngelVfx.send(server, ParticleTypes.TOTEM_OF_UNDYING, this.getX(), this.getY() + 1.2D,
                this.getZ(), 8, 0.45D, 0.4D, 0.45D, 0.02D);
    }

    /** R1881：按原版概率应用食物自带效果（金苹果的吸收/再生走这里，不再手写治疗量）。 */
    private void applyFoodEffects(net.minecraft.world.food.FoodProperties props) {
        if (props == null) {
            return;
        }
        for (var possible : props.effects()) {
            if (this.random.nextFloat() < possible.probability()) {
                this.addEffect(new MobEffectInstance(possible.effect()));
            }
        }
    }

    /** R1602：吸附豁免——被动生物 / 未激怒的中立生物 / teto / Khragg / 唐嘉琦。 */
    private static boolean isSuctionExempt(LivingEntity e) {
        net.minecraft.world.entity.MobCategory cat = e.getType().getCategory();
        // R1618：女仆不按「被动生物」豁免——她们不是动物（Teto / Khragg / 唐嘉琦 仍在下面豁免）
        boolean maid = e instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
        if (!maid && (cat == net.minecraft.world.entity.MobCategory.CREATURE
                || cat == net.minecraft.world.entity.MobCategory.AMBIENT
                || cat == net.minecraft.world.entity.MobCategory.AXOLOTLS
                || cat == net.minecraft.world.entity.MobCategory.UNDERGROUND_WATER_CREATURE
                || cat == net.minecraft.world.entity.MobCategory.WATER_CREATURE
                || cat == net.minecraft.world.entity.MobCategory.WATER_AMBIENT
                || cat == net.minecraft.world.entity.MobCategory.MISC)) {
            return true;
        }
        if (e instanceof net.minecraft.world.entity.NeutralMob
                && ((net.minecraft.world.entity.NeutralMob) e).getRemainingPersistentAngerTime() <= 0) {
            return true;
        }
        if (AngelHatmod.isTeto(e) || AngelHatmod.isKhragg(e)) {
            return true;
        }
        // R1881：hatmod 全部生物都不吃吸附
        if (AngelHatmod.isHatmodMob(e)) {
            return true;
        }
        return e.getName().getString().contains("唐嘉琦");
    }

    /** R1467 / R1480：坠星之罚(3)、天启羽化(4) 与炼狱烽烟(5) 的龙卷风只吸附，不卷起。 */
    static boolean isPullOnlyTornadoPhase(int phase) {
        return phase == 3 || phase == 4 || phase == 5;
    }

    /** R1496：目标是否正被小龙卷锁住——大龙卷让位，她的伤害额外 +25%。 */
    boolean isMiniHeld(LivingEntity e) {
        if (e == null) {
            return false;
        }
        UUID id = e.getUUID();
        Long until = this.miniHoldUntil.get(id);
        if (until == null) {
            return false;
        }
        if (until < this.tickCount) {
            this.miniHoldUntil.remove(id);
            return false;
        }
        return true;
    }

    /** R1525：这只敌人是否卷在大龙卷漏斗里——易伤标记，她的伤害 ×1.25。 */
    boolean isTornadoMarked(LivingEntity e) {
        if (e == null) {
            return false;
        }
        UUID vid = e.getUUID();
        Long until = this.tornadoVulnUntil.get(vid);
        if (until == null) {
            return false;
        }
        if (until < this.tickCount) {
            this.tornadoVulnUntil.remove(vid);
            return false;
        }
        return true;
    }


    /** R1467：其余阶段的卷起/旋转/甩出，沿用 R1444/R1458 口径。 */
    private void tickTornadoLift(ServerLevel server, int phase) {
        this.liftAt(server, phase, this.tornadoFxX, this.tornadoFxY, this.tornadoFxZ,
                AngelVfx.tornadoFunnelRadius(phase), AngelVfx.tornadoHeight(phase),
                AngelVfx.tornadoPullRadius(phase));
    }

    /** R1615：这只单位在不在鞘翅滑翔——读共享标志位 7（服务端/客户端一致，不限女仆）。 */
    private static boolean gliding(LivingEntity e) {
        if (e == null) {
            return false;
        }
        try {
            return ((com.maidsmart.mixin.EntityFlagInvoker) (Object) e)
                    .promaid$getSharedFlag(7);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.gliding", ignored);
            return false;
        }
    }

    private void pullToward(LivingEntity e, int phase, double horiz, boolean vertical,
                            double cx, double cy, double cz, double height, double pullRadius) {
        // R1644：吸附效果对玩家一律无效（连续吸力与风眼传送同一口径）；
        // R1722：鞘翅惩罚不走这条普通单位链路（见 tickElytraPunish），玩家在这里仍一律豁免
        if (e instanceof Player || !vertical || horiz > pullRadius || horiz < 0.35D) {
            return;
        }
        // R1884：hatmod 全部生物硬豁免——即使上游名单漏了也不许在这里被拉走
        if (AngelHatmod.isHatmodMob(e)) {
            return;
        }
        double dx = cx - e.getX();
        double dz = cz - e.getZ();
        double d = Math.max(1.0E-4D, Math.sqrt(dx * dx + dz * dz));
        // R1458：越靠外越轻，整段是「缓慢拉过去」而不是瞬间吸进门；
        // p4 约 0.06~0.12 格/拍，p9 约 0.09~0.15 格/拍。
        // R1615：鞘翅滑翔者吃 2 倍水平吸力——0.1 格/拍的旧值拦不住 0.8 格/拍的滑翔速度。
        boolean glider = gliding(e);
        double pull = 0.06D + (1.0D - Math.min(1.0D, horiz / pullRadius)) * 0.06D
                + Math.max(0, phase - 4) * 0.004D;
        if (glider) {
            pull *= 2.0D;
        }
        // R1616：高于风眼的单位再加一档水平吸力——从上方斜着拽进漏斗，而不是原地往下砸
        if (e.getY() > cy + height) {
            pull *= 1.5D;
        }
        if (e instanceof Mob mob) {
            mob.getNavigation().stop();
        }
        {
            // R1477：只吸附，不许被别的推力顺势抛起来——竖直分量封顶 +0.06
            // R1615：竖直吸附——高于风眼就往下拽（滑翔者更狠），低于风眼轻托回来。
            // 旧版竖直只封顶 +0.06，滑翔女仆从上方/下方穿过时竖直方向零阻力。
            double vy = Math.min(e.getDeltaMovement().y, glider ? 0.02D : 0.06D);
            double dy = e.getY() - (cy + height * 0.35D);
            if (dy > 0.0D) {
                // R1616：高度差越大拽得越狠，上不封顶——去掉 0.18 / 0.35 的封顶；
                // 二次项保证「高出风眼几十格」的滑翔者也会被肉眼可见地砸下来。
                double down = (glider ? 0.04D : 0.02D)
                        + dy * (glider ? 0.06D : 0.04D)
                        + dy * dy * (glider ? 0.0008D : 0.0005D);
                vy = Math.min(vy, -down);
            } else if (dy < -1.0D) {
                vy = Math.max(vy, Math.min(0.06D, -dy * 0.008D));
            }
            e.setDeltaMovement(dx / d * pull, vy, dz / d * pull);
        }
        if (e instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.connection.send(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
    }

    /** R1486：主漏斗的卷起/旋出——中心、半径、高度全部由调用方给。 */
    private void liftAt(ServerLevel server, int phase, double cx, double cy, double cz,
                        double radius, double height, double pullRadius) {
        double boxR = Math.max(radius, pullRadius) + 1.0D;
        // R1615 / R1616：扫描盒上沿加到 +128——鞘翅滑翔者从风眼上方飞过也要能被竖直吸回来
        AABB box = new AABB(cx - boxR, cy - 16.0D, cz - boxR, cx + boxR,
                cy + height + 128.0D, cz + boxR);
        int spinLimit = 40 + Math.max(0, phase - 4) * 6;
        long now = this.tickCount;
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, box)) {
            if (!this.isTornadoTarget(e)) {
                this.tornadoSpin.remove(e.getUUID());
                continue;
            }
            // R1507：正被小龙卷驮着的单位不吃大龙卷卷起/吸附——两套力会互相抢速度
            if (this.isMiniHeld(e)) {
                this.tornadoSpin.remove(e.getUUID());
                continue;
            }
            Long flingUntil = this.tornadoFlingUntil.get(e.getUUID());
            if (flingUntil != null) {
                this.tornadoSpin.remove(e.getUUID());
                if (now < flingUntil) {
                    continue;
                }
                this.tornadoFlingUntil.remove(e.getUUID());
            }
            double dx = e.getX() - cx;
            double dz = e.getZ() - cz;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            boolean vertical = e.getY() >= cy - 1.0D
                    && e.getY() <= cy + height + 2.0D;
            if (!vertical || horiz > radius) {
                this.tornadoSpin.remove(e.getUUID());
                // R1615 / R1616：竖直吸附带加高——滑翔者上方 +128，普通单位 +48
                double upBand = height + (gliding(e) ? 128.0D : 48.0D);
                boolean wide = e.getY() >= cy - 16.0D && e.getY() <= cy + upBand;
                this.pullToward(e, phase, horiz, wide, cx, cy, cz, height, pullRadius);
                continue;
            }
            // 漏斗内：周期性虚弱/反胃 + 易伤标记 + 螺旋卷起，转满 spinLimit 就甩出
            if (this.tickCount % 20 == 0) {
                // R1815：漏斗卷起接触也挂禁疗（保护目标仍不挂负面）
                if (!AngelRules.isProtected(e)) {
                    this.tornadoEffect(e, "weakness", 100, 0);
                    this.tornadoEffect(e, "nausea", 120, 0);
                }
                com.maidsmart.combat.TornadoSuppression.apply(e);
            }
            int spins = this.tornadoSpin.getOrDefault(e.getUUID(), 0) + 1;
            this.tornadoSpin.put(e.getUUID(), spins);
            this.tornadoVulnUntil.put(e.getUUID(), this.tickCount + 5L);
            double angle = Math.atan2(dz, dx) + 0.42D;
            double speed = Math.max(0.6D, Math.min(radius - 0.3D, horiz * 0.92D));
            double mx = Math.cos(angle) * speed - dx;
            double mz = Math.sin(angle) * speed - dz;
            if (e instanceof Mob mob) {
                mob.getNavigation().stop();
            }
            double vy = e.getY() < cy + height - 0.8D ? 0.22D : 0.02D;
            e.setDeltaMovement(mx * 0.55D, vy, mz * 0.55D);
            if (e instanceof net.minecraft.server.level.ServerPlayer sp) {
                sp.connection.send(
                        new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
            }
            if (spins >= spinLimit) {
                // R1444：甩出——清速度让它掉出漏斗，45 拍内不重复结算
                // R1666：切磋保护改成径向狠甩（水平 1.15 + 竖直 0.55），目标有机会脱离风区
                if (AngelRules.duelProtectionFor(this)) {
                    double out = Math.max(1.0E-4D, horiz);
                    e.setDeltaMovement(dx / out * 1.15D, 0.55D, dz / out * 1.15D);
                } else {
                    e.setDeltaMovement(0.0D, -0.08D, 0.0D);
                }
                e.hurtMarked = true;
                this.tornadoFlingUntil.put(e.getUUID(), now + 45L);
                if (this.tornadoFlingUntil.size() > 512) {
                    this.tornadoFlingUntil.values().removeIf(until -> until < now);
                }
                if (e instanceof net.minecraft.server.level.ServerPlayer sp) {
                    sp.connection.send(
                            new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
                }
                this.tornadoSpin.remove(e.getUUID());
            }
        }
    }

    /**
     * R1723：她的**攻击**名单——鞘翅惩罚期间，穿鞘翅 / 滑翔中的挑战者也是可打目标：
     * 炮弹齐射、陨石、圣域 / 凝滞都会点名他并造成伤害。
     * <p>与 {@link #isTornadoTarget} 分开：吸附 / 卷起这类**物理**链路仍只认普通单位，
     * 玩家只吃 {@link #tickElytraPunish} 的轻拖，不会被覆盖速度、被抬起或被甩飞。
     */
    boolean isAngelAttackTarget(LivingEntity e) {
        return this.isTornadoTarget(e) || this.isElytraPunishedTarget(e);
    }

    /** R1723：切磋里穿鞘翅 / 滑翔中的挑战者——判据每拍现读，脱下鞘翅即失效。 */
    private boolean isElytraPunishedTarget(LivingEntity e) {
        return this.isPlayerDuel() && this.getPhase().combat()
                && e instanceof Player player && !player.isSpectator()
                && AngelRules.elytraPunished(player);
    }

    /**
     * R1445：龙卷风能打谁。
     * <p>R1459：玩家与玩家名下单位一律不碰——即使切磋场次也不吸卷/命中挑战者本人；
     * 切磋里只认「挑战者阵营里的非玩家单位」，普通场次只认敌对生物。
     */
    boolean isTornadoTarget(LivingEntity entity) {
        if (entity == null || entity == this || !entity.isAlive() || entity.isSpectator()) {
            return false;
        }
        // R1498：天使（含幻影）永远不进龙卷/火焰/陨石名单
        if (entity instanceof EntityBulletAngel) {
            return false;
        }
        // R1679：风灵是她的召唤物，不进龙卷/吸附名单
        if (entity instanceof AngelRegistry.WindSpirit) {
            return false;
        }
        // R1528：权威血量 Boss 同样不进名单——弹幕/吸附都不找她
        if (AngelTargeting.isStarWitch(entity)) {
            return false;
        }
        if (AngelHatmod.isSpared(entity)) {
            return false;
        }
        // R1881：hatmod 全部生物——龙卷风吸附/卷起/风眼传送都不碰
        if (AngelHatmod.isHatmodMob(entity)) {
            return false;
        }
        // R1544：恐怖生物不进龙卷/陨石名单——定身链路只负责按住，不卷走
        if (AngelTargeting.isHorrorMob(entity)) {
            return false;
        }
        // R1644：家具类物品实体（扫帚/椅子/箱子）不卷。
        if (AngelTargeting.isFurnitureEntity(entity)) {
            return false;
        }
        // R1644：弓弩组的隐形骷髅是自己人——龙卷/陨石/火焰都不碰。
        if (((Entity) entity).getPersistentData().getBoolean("PromaidAngelFunnel")) {
            return false;
        }
    if (!this.getPhase().combat()) {
        return false;
    }
    // R1472：已经被定住（留一血）的目标不再进龙卷风/陨石名单，省得白打
    if (this.isSpentTarget(entity)) {
        return false;
    }
    // R1470：玩家本人永远不吃龙卷风/炮弹；切磋里额外锁挑战者的友方生物，
    // 非切磋仍只锁敌对生物——两者差别仅在名单里有没有友方单位。
    if (entity instanceof Player) {
        return false;
    }
        if (this.isPlayerDuel() && this.isChallengerSide(entity)) {
            return true;
        }
        // R1543：叛军 / 暴动女仆即使有主也进龙卷/陨石名单，否则本体锁了却打不动
        if (AngelTargeting.isRebelMaid(entity)) {
            return true;
        }
        if (isPlayerSide(entity)) {
            return false;
        }
        // R1452：与天使本体索敌同一口径——不只认 Monster，也认原版 Enemy（外模 Boss召唤的仆从、
        // 黑曜石巨猪这类不自带 Monster 继承的敌对单位），护柱与打过她的单位同样算；
        // 最后再兜一层注册分类 MONSTER，覆盖既不继承 Monster 也不实现 Enemy 的模组怪。
        return AngelTargeting.hostile(this, entity)
                || entity.getType().getCategory() == net.minecraft.world.entity.MobCategory.MONSTER;
    }

    private void tornadoEffect(LivingEntity target, String path, int ticks, int amplifier) {
        var effect = BuiltInRegistries.MOB_EFFECT.get(
                ResourceLocation.fromNamespaceAndPath("minecraft", path));
        if (effect != null) {
            target.addEffect(new MobEffectInstance(
                    BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect), ticks, amplifier, false, false));
        }
    }

    /** R2002：把当前位置直接记为锚点（仅本模组内部大位移后使用）。 */
    private void rememberUnwindAnchor() {
        this.anchorX = this.getX();
        this.anchorY = this.getY();
        this.anchorZ = this.getZ();
        this.anchorSet = true;
    }

    /** R2002：-999 哨兵，或服务端无放行窗口时的任意大跳（外部传送/字段改写）。 */
    private boolean unwindAnchorBroken(double x, double y, double z) {
        if (x <= -900.0D && y <= -900.0D && z <= -900.0D) {
            return true;
        }
        // R2006：外模「移除/放逐」常见手段是把实体搬到 (1e9,0,0) 或世界外；
        // 无论是否在复活/演出中都必须按锚点拉回。
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) > 3.0E7D || Math.abs(z) > 3.0E7D
                || y < -2048.0D || y > 1.0E6D) {
            return true;
        }
        if (this.level().isClientSide) {
            return false;
        }
        if (this.teleportPermitted() || this.reviving || this.isIntro()
                || this.dying || this.farewell || this.leaving
                || this.isRestoreRemoved() || this.isSelfRemoving()) {
            return false;
        }
        double dx = x - this.anchorX;
        double dy = y - this.anchorY;
        double dz = z - this.anchorZ;
        return dx * dx + dy * dy + dz * dz > UNWIND_ANCHOR_JUMP_SQR;
    }

    /** R1424/R2002：每拍维护位置锚点（双端）——正常记录，-999 或外部大跳按锚点写回。 */
    private void tickUnwindAnchor() {
        double x = this.getX();
        double y = this.getY();
        double z = this.getZ();
        if (this.anchorSet && this.unwindAnchorBroken(x, y, z)) {
            this.setPosInternal(this.anchorX, this.anchorY, this.anchorZ);
            this.setDeltaMovement(Vec3.ZERO);
            if (!this.level().isClientSide) {
                AngelGuard.logPositionRestore(this, x, y, z);
                this.scheduleExternalPositionResync();
            }
            return;
        }
        if (this.level().isClientSide) {
            this.rememberUnwindAnchor();
            return;
        }
        if (this.isRestoreRemoved() || this.isSelfRemoving()
                || this.guardDyingFlag() || this.guardFarewellFlag() || this.guardLeavingFlag()) {
            return;
        }
        this.rememberUnwindAnchor();
    }

    /** R1424/R2002：被字段改写搬到 -999 或外部传送后按锚点写回（服务端自愈与客户端重建共用）。 */
    public void unwindRestore() {
        if (!this.anchorSet) {
            return;
        }
        double x = this.getX();
        double y = this.getY();
        double z = this.getZ();
        if (!this.unwindAnchorBroken(x, y, z)) {
            return;
        }
        boolean sentinel = x <= -900.0D && y <= -900.0D && z <= -900.0D;
        this.setPosInternal(this.anchorX, this.anchorY, this.anchorZ);
        this.setDeltaMovement(Vec3.ZERO);
        if (!this.level().isClientSide) {
            if (!sentinel) {
                AngelGuard.logPositionRestore(this, x, y, z);
            }
            this.scheduleExternalPositionResync();
        }
    }

    /** 外模 Boss式复活：8 秒无敌、原地回血、推开周围生物；发光标记全程挂在身上 */
    private void beginRevive() {
        if (this.isReviving() || this.dying || this.farewell || this.leaving) {
            return;
        }
        this.capGuardUntil = 0;
        // R1687：被风灵定住时血条清空进入下一段复活——定身当场解除，
        // 否则 NoAI / 坐姿会带进复活演出，她坐着不动、起不来。
        this.clearWindOrbStun();
        this.freezeProbe("beginRevive-in", true);
        this.reviveTicks = AngelRules.REVIVE_TICKS;
        if (this.level() instanceof ServerLevel timeServer) {
            this.beginReviveDuelTime(timeServer, this.nextPhaseIndex());
        }
        // R1596：本次复活的扩圈聚拢还没做
        this.domainGrowGathered = false;
        this.setReviving(true);
        // R1799：每复活一次，把坛内贴面灯的目标提高 1/7（进第 8/9 段补满）
        if (this.isAltarAnchored() && this.battleOrigin == 0 && this.challenger != null) {
            AngelAltar.beginReviveLights(this.nextPhaseIndex());
        }
        this.reviveBaseX = this.getX();
        this.reviveBaseY = this.getY();
        this.reviveBaseZ = this.getZ();
        // R1422：秒杀武器可能已经把她设成隐身；复活开始先恢复可见。
        this.setInvisible(false);
        // R1383：被谁打到换段，就把谁记成下一段的敌人——换段时目标常已被打空，
        // 新段一开始索敌还要等半秒冷却，观感就是"换段后发呆"。
        LivingEntity killer = this.getTarget();
        if (killer == null || !killer.isAlive()) {
            killer = this.getLastHurtByMob();
        }
        AngelTargeting.record(this, killer);
        // R1368：复活演出期间清空全部装备（主手/副手/四甲）——加特林、长矛、鞘翅全卸下，
        // 姿势自然回到初始 idle；新段装备由 finishRevive → enterPhase → AngelLoadout.apply 重发
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            this.setItemSlot(slot, ItemStack.EMPTY);
        }
        // R1780：换段复活是新一段；致命一击走完整管线后写下的 10 秒禁疗不继承到新段。
        this.clearNoHeal();
        // R1552：复活瞬间血量回满——复活期间全程无敌，不再靠 1 血吊着
        this.applyAngelCore(this.getMaxHealth());
        // R1376：进复活就把「使用中 / 挥击中」收干净——否则 use / swing 覆盖层会一直压着主层，
        // 每进一次复活都带着上一段的姿势转圈
        this.resetActionPose();
        // R1460：清掉重锤跃起/落地缓冲请求——否则 brain 里的猛击状态会带进复活演出，
        // 持续改速度、发强制放桶，看起来就是「血量归 0 复活也卡死」。
        com.maidsmart.combat.MaidMaceSmashBehavior.forget(this.getUUID());
        // R1463：天启羽化阶段受击进复活时，空战行为/滑翔/装备托管都要一起停，
        // 否则飞行任务会继续驱动她，复活演出被卡住。
        com.maidsmart.combat.MaidFlightCombatBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidFlightFollowBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidSelfPropelledWings.clear(this);
        com.maidsmart.combat.MaidRiptideBoost.clear(this);
        com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
        this.setNoGravity(true);
        this.applyReviveGlow();
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.getNavigation().stop();
        this.setTargetInternal(null);
        // R1357：这一段的台词改在「开始复活」时说（原本是复活结束进下一段才说）
        this.speakPhaseLine(this.nextPhaseIndex());
        // 复活期间每拍在 tickRevive 里停导航 + 清零速度；不能用 setNoAi（会连本 tick 一起停掉）
        this.clearPhaseSetPiece();
        this.phaseFxTicks = 0;
        if (this.level() instanceof ServerLevel server) {
            // R1440：鞠躬被复活/退场打断时，静态展示也一起收
            this.clearIntroShowcase(server);
            // R1467：第一段倒下 = 本场第一次复活；清掉旧场次/旧存档的发光历史，
            // 让首轮环绕把整包预览都按「新增」亮一次。
            if (this.getPhase().index() <= 1) {
                this.glowSeen.clear();
            }
            // R1419/R1420：下一段要带的装备样本，以真实物品实体从体内浮出、绕体、回体
            this.spawnReviveOrbit(server);
            // R1421：下一段是雷暴段时，复活期间就把雨和雷提前降下来
            if (this.nextPhaseIndex() == 2) {
                this.startStormForRevive(server);
            }
            // R1458：龙卷风从这一拍开始「长个儿」，到复活结束时正好长成下一段的规模；
            // 换段演出期间它不卷人、不齐射，已经飞出去的炮弹也一起收掉。
            if (this.nextPhaseIndex() >= 4) {
                if (!this.tornadoFxSet) {
                    this.spawnTornado();
                }
                this.tornadoGrow = 0.0F;
                AngelVfx.clearTornadoShells(this.getUUID());
            }
            AngelVfx.reviveBlast(server, this);
            // R1361：每次复活（= 每进一段）周边特效再加一层
            int tier = Math.min(this.getPhase().index(), AngelRules.LAST_PHASE);
            // R1407：第一次复活（第 1 段倒下）把粒子压到最低，先让玩家看清祈祷动作
            boolean first = tier <= 1;
            double spread = first ? 1.6D : 2.5D + tier * 0.15D;
            AngelVfx.send(server, ParticleTypes.END_ROD, this.getX(), this.getY() + 1.0D,
                    this.getZ(), first ? 40 : 120 + tier * 30, spread, 1.2D,
                    spread, first ? 0.12D : 0.22D);
            // R1419：复活开始由 AngelVfx.reviveBlast 补一炸（仅粒子 / 音效，不伤人不改地形）；光柱与扩散环照旧。
            server.playSound(null, this.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                    SoundSource.PLAYERS, 1.2F, 0.6F);
            int rings = first ? 2 : 3 + tier;
            for (int i = 0; i < rings; i++) {
                this.shockRing(server, 3.0D + i * 3.0D, 0.1D + i * 0.3D, first ? 24 : 40 - i * 2);
            }
            this.reviveRing(server, AngelRules.REVIVE_PUSH_RADIUS, first ? 16 : 32 + tier * 4);
            // R1577：开场一次性 2.4 的强推力，玩家一定被弹开
            this.repelNearby(server, 2.4D);
            // R1402：复活开场（白闪 + 低吼），后续每拍由 reviveTick 叠层
            AngelVfx.reviveStart(server, this);
        }
        this.freezeProbe("beginRevive-out", true);
    }

    /** 图腾顶命：按原版图腾结算（回到 1 血 + 吸收/再生/抗火），这一下不死也不换段 */
    private void consumeTotem() {
        this.totems--;
        // R1780：致命一击走完整管线后会先写 10 秒禁疗 / 5 秒玩家抑回；图腾是第二条命，
        // 先清掉这两条，图腾自己的再生才不会被同一次命中留下的禁疗吞掉。
        this.clearNoHeal();
        this.lastPlayerHurtTick = -1000;
        this.postStunHealLockUntil = 0;
        this.applyAngelCore(1.0F);
        // R1780：图腾后的短无敌（1 秒）——外模直接 setHealth(0) 不经过 hurt 时也能挡住同拍第二入口。
        if (this.invulnerableTime < 20) {
            this.invulnerableTime = 20;
        }
        for (MobEffectInstance effect : java.util.List.copyOf(this.getActiveEffects())) {
            if (effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                this.removeEffect(effect.getEffect());
            }
        }
        // 原版 totem_of_undying 的三条效果：吸收 II 5s、再生 II 45s、抗火 I 40s
        this.applyTotemEffect("absorption", 100, 1);
        this.applyTotemEffect("regeneration", 900, 1);
        this.applyTotemEffect("fire_resistance", 800, 0);
        if (this.level() instanceof ServerLevel server) {
            AngelVfx.send(server, ParticleTypes.TOTEM_OF_UNDYING, this.getX(), this.getY() + 1.0D,
                    this.getZ(), 40, 0.6D, 1.0D, 0.6D, 0.08D);
            // R1361：图腾顶命放原版图腾音效（之前是末影人传送音）
            server.playSound(null, this.blockPosition(), SoundEvents.TOTEM_USE,
                    SoundSource.PLAYERS, 1.0F, 1.0F);
        }
        this.sayPoolForce("chat.maid_smart.angel.totem", 2); // R1623：图腾顶命是一次性节点
    }

    /** 原版图腾效果（BuiltInRegistries 取，NeoForge 侧 effect 是 Holder） */
    private void applyTotemEffect(String id, int ticks, int amplifier) {
        var effect = BuiltInRegistries.MOB_EFFECT.get(
                ResourceLocation.fromNamespaceAndPath("minecraft", id));
        if (effect != null) {
            this.addEffect(new MobEffectInstance(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect),
                    ticks, amplifier, false, true));
        }
    }

    private void finishRevive() {
        this.freezeProbe("finishRevive-in", true);
        this.resetActionPose();
        // R1642：复活期间浮游炮已经从背后张开到位了，结束时保留它们（不重建、不重播）。
        this.keepFunnelOnReviveEnd = true;
        this.setReviving(false);
        this.setNoGravity(false);
        this.setNoAi(false);
        this.clearReviveGlow();
        // R1439：缺附属的段不再跳过——换成原版替代套继续打，台词也换一套。
        int next = Math.min(AngelRules.LAST_PHASE, this.getPhase().index() + 1);
        if (AngelLoadout.isFallback(next)) {
            this.skippedPhase = true;
        }
        this.setPhase(AngelPhase.of(next));
        this.applyAngelCore(this.getMaxHealth());
        this.syncPhaseGlow();
        this.idleTicks = 0;
        this.lastCombatTick = this.tickCount;
        // R1383：新段马上回到刚才那一位身上（beginRevive 记的阶段敌人），别空着等冷却
        if (AngelTargeting.keepable(this, this.phaseTarget)) {
            AngelTargeting.write(this, this.phaseTarget);
        }
        if (this.level() instanceof ServerLevel server) {
            // R1840：坛天使前 3 段（1→2、2→3）复活完成回出生点，避免复活后卡进坛体
            if (this.isAltarAnchored() && this.getPhase().index() >= 2
                    && this.getPhase().index() <= 3) {
                this.teleportToAltarSpawn(server);
            }
            // R1419/R1420：复活完成瞬间再炸一次；绕体装备先收回体内，再随爆炸散去
            this.clearReviveOrbit(server);
            int burstTier = Math.min(this.getPhase().index(), AngelRules.LAST_PHASE);
            AngelVfx.reviveAmbientBurst(server, this, burstTier);
            AngelVfx.reviveBlast(server, this);
            // 换段 = 收回上一段发的全部补给，再按这一段重发一遍
            AngelLoadout.apply(this, server, this.getPhase().index());
            this.clearPhaseSetPiece();
            this.clearWingFx();
            // R1445：第 4 段「天启羽化」起才召唤龙卷风炮台；之后跨段常驻，回 0 态 / 升天才收
            if (this.getPhase().index() >= 4 && !this.tornadoFxSet) {
                this.spawnTornado();
            }
            // R1458：复活结束 = 本段龙卷风刚好长满
            this.tornadoGrow = 1.0F;
            // R1606：天启羽化（第 4 段）起的复活完成——她与 30 格内生物瞬移回风眼（TP 级）
            if (this.getPhase().index() >= 4 && this.hasTornadoFx()) {
                this.teleportToTornadoEye(server);
            }
            this.checkPhaseEnclosure(server);
            this.phaseFxIndex = this.getPhase().index();
            this.phaseFxTicks = PHASE_FX_TICKS;
            AngelVfx.send(server, ParticleTypes.END_ROD, this.getX(), this.getY() + 1.0D,
                    this.getZ(), 90, 2.0D, 1.4D, 2.0D, 0.18D);
            // R1419：结束这一炸由 reviveBlast 负责，环形冲击保留
            this.shockRing(server, 3.0D, 0.2D, 36);
            this.shockRing(server, 7.0D, 0.5D, 28);
        }
        // R1357：段位台词已经在 beginRevive 说过，这里不再重复
        this.freezeProbe("finishRevive-out", true);
    }

    /** R1840：坛天使前 3 段转阶段复活完成 → 回坛心出生点，避免复活后卡在坛体/方块里。 */
    private void teleportToAltarSpawn(ServerLevel server) {
        double[] anchor = AngelAltar.anchor();
        if (anchor == null) {
            return;
        }
        this.permitTeleport(10);
        this.teleportTo(anchor[0], anchor[1], anchor[2]);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.resetFallDistance();
        this.resetPoseAfterTeleport();
        this.getNavigation().stop();
        this.forceTeleportSync(server);
        com.maidsmart.command.MaidResyncCommand.scheduleAutoResync(this);
        com.maidsmart.tool.PromaidLog.log("切磋", "坛天使转阶段复活完成 → 回到出生点 "
                + (int) anchor[0] + "/" + (int) anchor[1] + "/" + (int) anchor[2]);
    }

    /**
     * R1606~R1609：天启羽化起，复活完成 = 整场拉回风眼（TP 级瞬移，不是拉扯）。
     * <p>候选 = 风眼半径 100 格内 ∪ 天使半径 100 格内，两边取并集（按实体去重）；
     * R1644：玩家不再被拉回风眼——龙卷风的吸附/传送对玩家一律无效。
     * 她自己落在风眼正中，其余单位均匀落在离风眼 12~15 格的一圈上——免得一落地就被卷起吸死。
     * 每个被传单位两端都放传送粒子；玩家额外有末影人传送音；风眼再补一圈 END_ROD。
     */
    private void teleportToTornadoEye(ServerLevel server) {
        double ex = this.tornadoFxX;
        double ey = this.tornadoFxY;
        double ez = this.tornadoFxZ;
        double r = TORNADO_PULL_RADIUS;
        double r2 = r * r;
        double eyeDist = Math.sqrt(Math.pow(this.getX() - ex, 2.0D)
                + Math.pow(this.getY() - ey, 2.0D)
                + Math.pow(this.getZ() - ez, 2.0D));
        // R1609：两边并集——风眼 100 格内 ∪ 天使 100 格内（LinkedHashMap 去重，保持顺序）
        java.util.LinkedHashMap<Integer, LivingEntity> picks = new java.util.LinkedHashMap<>();
        AABB selfBox = this.getBoundingBox().inflate(r);
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, selfBox, e -> true)) {
            // R1644：玩家不参与风眼传送（自身盒）
            // R1881：hatmod 生物也不参与
            if (e != this && !(e instanceof Player) && !AngelHatmod.isHatmodMob(e)
                    && e.isAlive() && e.distanceToSqr(this) <= r2) {
                picks.put(e.getId(), e);
            }
        }
        AABB eyeBox = new AABB(ex - r, ey - r, ez - r, ex + r, ey + r, ez + r);
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, eyeBox, e -> true)) {
            // R1644：玩家不参与风眼传送（风眼盒）
            // R1881：hatmod 生物也不参与
            if (e != this && !(e instanceof Player) && !AngelHatmod.isHatmodMob(e)
                    && e.isAlive() && e.distanceToSqr(ex, ey, ez) <= r2) {
                picks.put(e.getId(), e);
            }
        }
        int count = picks.size();
        int moved = 0;
        int skipped = 0;
        for (LivingEntity e : picks.values()) {
            // R1623：豁免只看「离龙卷风风眼」——25 格内留在原地（原来 15.5）；
            // 只是站在天使旁边、离风眼远的单位照常无条件传送。
            if (e.distanceToSqr(ex, ey, ez) <= 25.0D * 25.0D) {
                skipped++;
                continue;
            }
            double ang = Math.PI * 2.0D * moved / Math.max(1, count)
                    + this.random.nextDouble() * 0.35D;
            double ring = 12.0D + this.random.nextDouble() * 3.0D;
            double tx = ex + Math.cos(ang) * ring;
            double tz = ez + Math.sin(ang) * ring;
            double ox = e.getX();
            double oy = e.getY();
            double oz = e.getZ();
            e.teleportTo(tx, ey, tz);
            e.setDeltaMovement(0.0D, 0.0D, 0.0D);
            e.resetFallDistance();
            if (e instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid pm) {
                com.maidsmart.combat.MaidFlightCombatBehavior.forget(pm.getUUID());
                com.maidsmart.combat.MaidMaceSmashBehavior.forget(pm.getUUID());
            }
            // R1608：所有被传单位两端都放传送粒子——旁观者也能看见「谁被卷走了」
            AngelVfx.send(server, ParticleTypes.PORTAL, ox, oy + 1.0D, oz,
                    24, 0.4D, 0.7D, 0.4D, 0.18D);
            AngelVfx.send(server, ParticleTypes.REVERSE_PORTAL, tx, ey + 1.0D, tz,
                    36, 0.8D, 0.9D, 0.8D, 0.35D);
            // R1644：玩家已经在候选里被排掉，这段传送音/提示一并删除。
            moved++;
        }
        this.permitTeleport(10); // R1623：复活完成 TP 回风眼
        this.teleportTo(ex, ey, ez);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.resetFallDistance();
        // R1618：她自己也要真的落位——位置包强推，飞行 AI 下一拍才可能再次接管
        this.forceTeleportSync(server);
        // R1608：风眼一圈 END_ROD + 一声传送音——哪怕只有她自己在范围内也看得见
        AngelVfx.send(server, ParticleTypes.END_ROD, ex, ey + 0.6D, ez,
                72, 13.0D, 0.5D, 13.0D, 0.02D);
        server.playSound(null, net.minecraft.core.BlockPos.containing(ex, ey, ez),
                SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 1.0F, 0.55F);
        com.maidsmart.tool.PromaidLog.log("天使复活", "天启羽化起复活完成：TP 回风眼 "
                + (moved + 1) + " 个单位（风眼∪天使各 100 格，她距风眼 "
                + Math.round(eyeDist * 10.0D) / 10.0D + " 格，其余落离眼 12~15 格）");
    }

    /** 每进一段说一句该段的话；同一段有两种说法，随机挑一句 */
    private void speakPhaseLine() {
        this.speakPhaseLine(this.getPhase().index());
    }

    private void speakPhaseLine(int index) {
        int line = Math.max(1, Math.min(AngelRules.LAST_PHASE, index));
        // R1623：段位台词是转阶段节点，走 force 出口——不被上一段/战斗里的闲聊闸吞掉
        // R1406：非玩家开战走另一套台词——没有切磋的礼数，语气也不一样
        if (this.battleOrigin != 0) {
            this.sayForce("chat.maid_smart.angel.phaseH" + line, VOICE_PRIO_PHASE);
            return;
        }
        // R1439：缺附属的段说「替代套」台词（弩），不再说「使不出来」
        if (AngelLoadout.isFallback(line)) {
            String alt = "chat.maid_smart.angel.phase" + line + "alt";
            this.sayForce(this.random.nextInt(2) == 0 ? alt : alt + "b", VOICE_PRIO_PHASE);
            return;
        }
        String base = "chat.maid_smart.angel.phase" + line;
        this.sayForce(this.random.nextInt(2) == 0 ? base : base + "b", VOICE_PRIO_PHASE);
    }

    /** 复活之后会进的那一段（R1439：9 段都有替代套，不再跳段） */
    private int nextPhaseIndex() {
        return Math.min(AngelRules.LAST_PHASE, this.getPhase().index() + 1);
    }

    /** 复活期间的白描边（发光），退场 / 回 0 段时摘掉 */
    private void applyReviveGlow() {
        this.applyGlow(AngelRules.REVIVE_TICKS + 40);
    }

    /**
     * R1544：恐怖生物压制——定在原地、强制持久化、只触发一次台词。
     * 只按类名识别，不依赖外部类加载；每 5 拍扫一次，成本可接受。
     * R1554：扫描半径 48 → 76——覆盖哭声带（50）/ 恐怖音乐带（64）与凝视者出生点
     * （目击者 72 格窗 + 死亡点 ±4）的包络，别让定身圈比它们的威胁圈短。
     * R1561：定住满 5 秒后放光点、升天消失，并给附近玩家一条「被救赎了」的系统提示。
     */
    private void tickHorrorPin(ServerLevel server) {
        long now = server.getGameTime();
        // R1644：定身圈跟着领域半径走——第 4 段起领域 128，她飞到边缘时旧 76 格圈
        // 会把已定住的怨灵丢下，救赎计时清零重来，玩家永远等不到「被救赎了」。
        double pinRange = Math.max(76.0D, arenaRadius(this.getPhase().index()));
        // R1645：只扫她周围会漏——怨灵追的是玩家，她飞到领域另一头时玩家身边的
        // 怨灵已在圈外，5 秒计时永远走不完。改成「她周围 ∪ 她 256 格内玩家周围」。
        java.util.Map<UUID, Mob> found = new java.util.LinkedHashMap<>();
        for (Mob mob : server.getEntitiesOfClass(Mob.class,
                this.getBoundingBox().inflate(pinRange))) {
            if (AngelTargeting.isHorrorMob(mob) && mob.isAlive() && !mob.isRemoved()) {
                found.putIfAbsent(mob.getUUID(), mob);
            }
        }
        for (net.minecraft.server.level.ServerPlayer player : server.players()) {
            if (player.isSpectator() || this.distanceToSqr(player) > 256.0D * 256.0D) {
                continue;
            }
            for (Mob mob : server.getEntitiesOfClass(Mob.class,
                    player.getBoundingBox().inflate(48.0D))) {
                if (AngelTargeting.isHorrorMob(mob) && mob.isAlive() && !mob.isRemoved()) {
                    found.putIfAbsent(mob.getUUID(), mob);
                }
            }
        }
        for (Mob mob : found.values()) {
            CompoundTag tag = ((Entity) mob).getPersistentData();
            if (!tag.getBoolean("PromaidAngelPin")) {
                tag.putBoolean("PromaidAngelPin", true);
                tag.putDouble("PromaidAngelPinX", mob.getX());
                tag.putDouble("PromaidAngelPinY", mob.getY());
                tag.putDouble("PromaidAngelPinZ", mob.getZ());
                tag.putLong("PromaidAngelPinAt", now);
                com.maidsmart.tool.PromaidLog.log("怨灵定身", "开始 id=" + mob.getId()
                        + " 名称=" + mob.getDisplayName().getString()
                        + " 距天使=" + String.format(java.util.Locale.ROOT, "%.1f",
                        Math.sqrt(this.distanceToSqr(mob))));
            }
            double x = tag.getDouble("PromaidAngelPinX");
            double y = tag.getDouble("PromaidAngelPinY");
            double z = tag.getDouble("PromaidAngelPinZ");
            long redeemAt = tag.getLong("PromaidAngelRedeemAt");
            // R1561：5 秒后开始升天，40 拍（2 秒）内抬升并冒光点，然后消失
            if (redeemAt > 0L) {
                if (now - redeemAt >= 40L) {
                    this.finishRedeem(server, mob);
                    continue;
                }
                mob.setNoAi(true);
                mob.setPersistenceRequired();
                mob.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                mob.setPos(x, mob.getY() + 0.6D, z);
                AngelVfx.send(server, ParticleTypes.END_ROD, mob.getX(),
                        mob.getY() + 0.6D, mob.getZ(), 6, 0.15D, 0.5D, 0.15D, 0.01D);
                HORROR_PINNED.put(mob.getUUID(), now);
                continue;
            }
            mob.setNoAi(true);
            mob.setPersistenceRequired();
            mob.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            if (mob.distanceToSqr(x, y, z) > 0.0025D) {
                mob.setPos(x, y, z);
            }
            HORROR_PINNED.put(mob.getUUID(), now);
            if (!tag.getBoolean("PromaidAngelPinSaid")) {
                tag.putBoolean("PromaidAngelPinSaid", true);
                // R1555：按住它时玩家就在身边 → 说安抚；没人看见才对那东西说驱散句
                boolean witnessNear = false;
                for (net.minecraft.server.level.ServerPlayer witness : server.players()) {
                    // R1645：以「有人看见这只怨灵」为准——她可能正在远处扫到玩家身边的它
                    if (!witness.isSpectator() && witness.distanceToSqr(mob) <= 16.0D * 16.0D) {
                        witnessNear = true;
                        break;
                    }
                }
                // R1624：安抚/驱散都是一次性节点，不吃 2 秒总闸（战斗里说满别的话会被吞）
                if (witnessNear) {
                    this.sayForce("chat.maid_smart.angel.ghostCalm");
                } else {
                    this.sayForce("chat.maid_smart.angel.ghost1");
                }
            }
            long pinAt = tag.getLong("PromaidAngelPinAt");
            if (pinAt > 0L && now - pinAt >= 100L) {
                tag.putLong("PromaidAngelRedeemAt", now);
                // R1644：升天一开始就报「被救赎了」——等 40 拍收尾时怨灵可能已被外模移除，
                // 那句提示就永远发不出来（旧版只在 finishRedeem 发）。
                this.announceRedeem(server, mob);
                AngelVfx.send(server, ParticleTypes.END_ROD, mob.getX(),
                        mob.getY() + 1.0D, mob.getZ(), 20, 0.4D, 0.8D, 0.4D, 0.03D);
                AngelVfx.send(server, ParticleTypes.TOTEM_OF_UNDYING, mob.getX(),
                        mob.getY() + 0.8D, mob.getZ(), 12, 0.3D, 0.6D, 0.3D, 0.02D);
            }
        }
    }

    /** R1644：给 64 格内玩家发「被救赎了」；每只怨灵只发一次（升天一开始就发）。 */
    private void announceRedeem(ServerLevel server, Mob mob) {
        CompoundTag tag = ((Entity) mob).getPersistentData();
        if (tag.getBoolean("PromaidAngelRedeemSaid")) {
            return;
        }
        tag.putBoolean("PromaidAngelRedeemSaid", true);
        Component line = Component.translatable("chat.maid_smart.angel.ghostRedeemed",
                mob.getDisplayName());
        int heard = 0;
        for (net.minecraft.server.level.ServerPlayer player : server.players()) {
            if (!player.isSpectator() && player.distanceToSqr(mob) <= 64.0D * 64.0D) {
                player.sendSystemMessage(angelSay(line));
                heard++;
            }
        }
        com.maidsmart.tool.PromaidLog.log("怨灵救赎", "升天开始 id=" + mob.getId()
                + " 名称=" + mob.getDisplayName().getString() + " 送达=" + heard
                + " phase=" + this.getPhase().index());
    }

    /** R1561：升天收尾——最后一次光爆、通知附近玩家「被救赎了」，然后移除。 */
    private void finishRedeem(ServerLevel server, Mob mob) {
        AngelVfx.send(server, ParticleTypes.END_ROD, mob.getX(),
                mob.getY() + 1.2D, mob.getZ(), 40, 0.5D, 1.4D, 0.5D, 0.06D);
        AngelVfx.send(server, ParticleTypes.TOTEM_OF_UNDYING, mob.getX(),
                mob.getY() + 1.0D, mob.getZ(), 18, 0.4D, 0.8D, 0.4D, 0.03D);
        this.announceRedeem(server, mob); // R1644：升天开始时已经报过；这里是存档兜底
        HORROR_PINNED.remove(mob.getUUID());
        mob.discard();
    }

    /** R1544：天使离开 / 死亡后 2 秒，解除定身并清掉锚点；由全局 tick 调用。 */
    static void tickHorrorPins(ServerLevel server) {
        if (HORROR_PINNED.isEmpty() || server.getGameTime() % 20L != 0L) {
            return;
        }
        long now = server.getGameTime();
        java.util.Iterator<Map.Entry<UUID, Long>> it = HORROR_PINNED.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> entry = it.next();
            if (now - entry.getValue() <= 40L) {
                continue;
            }
            Entity entity = server.getEntity(entry.getKey());
            if (entity instanceof Mob mob && mob.isAlive()) {
                mob.setNoAi(false);
                CompoundTag tag = ((Entity) mob).getPersistentData();
                tag.remove("PromaidAngelPin");
                tag.remove("PromaidAngelPinX");
                tag.remove("PromaidAngelPinY");
                tag.remove("PromaidAngelPinZ");
                tag.remove("PromaidAngelPinSaid");
                tag.remove("PromaidAngelPinAt");
                tag.remove("PromaidAngelRedeemAt");
                tag.remove("PromaidAngelRedeemSaid");
            }
            it.remove();
        }
    }

    // ---------------- R1554：怨灵守卫服务端层（可选依赖，反射一次解析） ----------------

    /** R1554：怨灵处决队列（私有静态表）的反射缓存；没装模组全跳过。 */
    private static Class<?> ghostLethalCls;
    private static java.lang.reflect.Field ghostPendingField;
    private static boolean ghostLethalScanned;
    /** R1554：狐怨 debuff 的注册表缓存（公开注册名，不走反射）。 */
    private static net.minecraft.core.Holder<MobEffect> grudgeEffect;

    /**
     * R1554：她 128 格内的玩家受怨灵守卫——待处决队列直接拆掉（对方的处决走
     * 「受击 + 活人兜底写血」两段，兜底绕过事件层，只能在队列层拆），
     * 狐怨 debuff 持续摘除。每 5 拍随定身扫描一起走。
     */
    private void tickGhostGuardServer(ServerLevel server) {
        if (!ghostLethalScanned) {
            ghostLethalScanned = true;
            try {
                ghostLethalCls = Class.forName("cn.blockforge.generated.mod3bd0b4a0.GhostLethalDeaths");
                ghostPendingField = ghostLethalCls.getDeclaredField("PENDING");
                ghostPendingField.setAccessible(true);
            } catch (Throwable t) {
                ghostLethalCls = null;
                com.maidsmart.diag.Diag.swallow("EntityBulletAngel.ghostLethal", t);
            }
        }
        java.util.Map<?, ?> pending = null;
        if (ghostPendingField != null) {
            try {
                pending = (java.util.Map<?, ?>) ghostPendingField.get(null);
            } catch (Throwable t) {
                pending = null;
                com.maidsmart.diag.Diag.swallow("EntityBulletAngel.ghostPending", t);
            }
        }
        if (grudgeEffect == null) {
            MobEffect effect = BuiltInRegistries.MOB_EFFECT.get(
                    ResourceLocation.fromNamespaceAndPath("maid_dismemberment", "kitsune_grudge"));
            if (effect != null) {
                grudgeEffect = BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect);
            }
        }
        double radiusSq = 128.0D * 128.0D;
        for (net.minecraft.server.level.ServerPlayer player : server.players()) {
            if (player.distanceToSqr(this) > radiusSq) {
                continue;
            }
            if (pending != null) {
                pending.remove(player.getUUID());
            }
            if (grudgeEffect != null && player.hasEffect(grudgeEffect)) {
                player.removeEffect(grudgeEffect);
            }
        }
    }

    /**
     * R1375 / R1379：战斗段全程挂发光描边。玩家看到的"黄色光标"其实是
     * {@code MaidGlowGoldMixin} 给所有发光女仆统一上的金边——她是女仆的子类，同样被染。
     * R1379 把天使从那条金色规则里豁免出去（见 mixin），这里照常挂发光，描边就回到原版白。
     * R1510：挑战状态（战斗段）从第 1 段起就始终标记自身，不再等第 4 段；描边改红色。
     */
    private void syncPhaseGlow() {
        boolean want = this.isAlive() && !this.dying && !this.isReviving()
                && this.getPhase().combat();
        if (want) {
            // R1616：改成每拍检查、缺了才补——TLM 保护饰品吃到魔法伤害会
            // removeAllEffects()，把发光描边一起清掉；20 拍才续一次时终段看起来就是「红标记没了」。
            if (!this.hasGlow()) {
                this.applyGlow(60);
            }
            return;
        }
        if (!this.isReviving()) {
            this.clearReviveGlow();
        }
    }

    /**
     * R1392：名称字段固定为「薇尔缇娅，"枪弹天使"」——就是实体类型名本身（Jade 等读取的就是它），
     * 不再按段改写 CustomName。阶段名只放在血条上，由客户端 {@code AngelBossHud} 按段取。
     */
    private void syncPhaseName() {
        if (this.level().isClientSide || this.nameSynced) {
            return;
        }
        this.nameSynced = true;
        this.setCustomName(Component.translatable("entity.maid_smart.bullet_angel"));
    }

    /** 挂发光；{@code ticks < 0} = 无限时长 */
    private void applyGlow(int ticks) {
        var glow = BuiltInRegistries.MOB_EFFECT.get(
                ResourceLocation.fromNamespaceAndPath("minecraft", "glowing"));
        if (glow != null) {
            this.addEffect(new MobEffectInstance(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(glow),
                    ticks, 0, false, false));
        }
    }

    private void clearReviveGlow() {
        var glow = BuiltInRegistries.MOB_EFFECT.get(
                ResourceLocation.fromNamespaceAndPath("minecraft", "glowing"));
        if (glow != null) {
            this.removeEffect(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(glow));
        }
    }

    /** R1616：身上还有没有发光效果——描边续期的判据。 */
    private boolean hasGlow() {
        var glow = BuiltInRegistries.MOB_EFFECT.get(
                ResourceLocation.fromNamespaceAndPath("minecraft", "glowing"));
        return glow != null && this.hasEffect(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(glow));
    }

    /**
     * R1379：第 2 段（激流）把**整个维度**切成雷雨，离开这一段 / 退场 / 回 0 态时还回原来的天气。
     * <p>每秒续一次 200 拍：无论这一场打多久，雷雨都跟着这一段走；天气是世界状态
     * （原版 {@code /weather} 同一口径），所以全服所有玩家都会看到。
     */
    /** R1421：雷暴段的“预演”——复活期间先下雨打雷，进入第 2 段后由 syncPhaseWeather 接管。 */
    private void startStormForRevive(ServerLevel server) {
        if (!this.stormOwned) {
            this.stormOwned = true;
            this.stormWasRaining = server.isRaining();
            this.stormWasThundering = server.isThundering();
        }
        server.setWeatherParameters(0, 400, true, true);
    }

    private void syncPhaseWeather(ServerLevel server) {
        boolean want = this.isAlive() && !this.dying
                && this.getPhase().combat() && this.getPhase().index() == 2;
        if (!want) {
            this.restoreWeather(server);
            return;
        }
        if (!this.stormOwned) {
            this.stormOwned = true;
            this.stormWasRaining = server.isRaining();
            this.stormWasThundering = server.isThundering();
        }
        server.setWeatherParameters(0, 200, true, false); // 只下雨，不再打雷/落雷
    }

    /** 把第 2 段抢来的天气还回去（原来是雷雨 → 雷雨，下雨 → 下雨，晴 → 放晴） */
    private void restoreWeather(ServerLevel server) {
        if (!this.stormOwned) {
            return;
        }
        this.stormOwned = false;
        if (this.stormWasThundering) {
            server.setWeatherParameters(0, 12000, true, true);
        } else if (this.stormWasRaining) {
            server.setWeatherParameters(0, 12000, true, false);
        } else {
            server.setWeatherParameters(12000, 0, false, false);
        }
    }

    /**
     * R1482：不再往脚下放隐形光源方块（时隐时现、还会被光照更新吃掉）。
     * 自身亮度改由客户端 {@code AngelLightClient} + {@code LevelBrightnessMixin} 处理；
     * 这里只负责把旧存档/旧版本留下的光块清掉。
     */
    private void tickSelfLight(ServerLevel server) {
        this.clearSelfLight(server);
    }

    private void clearSelfLight(ServerLevel server) {
        if (this.selfLightPos != null) {
            com.maidsmart.tool.MaidHeldLight.clearExternal(server, this.selfLightPos);
            this.selfLightPos = null;
        }
    }

    /** R1379：被移除（退场收尾 / 区块卸载 / 收魂）时把光块与天气都收拾干净 */
    @Override
    public void remove(Entity.RemovalReason reason) {
        boolean external = reason == Entity.RemovalReason.KILLED
                || reason == Entity.RemovalReason.DISCARDED;
        // R1463：外模移除留栈——卡死时能直接看到是谁在 discard 她。
        if (external && !this.level().isClientSide
                && this.tickCount - this.removeProbeAt >= 20) {
            this.removeProbeAt = this.tickCount;
            com.maidsmart.tool.PromaidLog.log("天使移除", "reason=" + reason
                    + " id=" + this.getId() + " uuid=" + this.getUUID()
                    + " phase=" + this.getPhase().index() + " rev=" + this.isReviving()
                    + "/" + this.reviveTicks + " dying=" + this.dying
                    + " selfRemoving=" + this.isSelfRemoving()
                    + " removed=" + this.isRemoved() + " 栈=" + probeStack());
            this.freezeProbe("remove-" + reason, true);
        }
        // R2024：KILLED/DISCARDED、未放行换维度，以及受保护存活天使的伪 UNLOADED 全部交给统一守卫；
        // 自收尾/永久离场（selfRemoving/restoreRemoved 位）由 isRemovalProtected 放行。
        if (!this.level().isClientSide && AngelGuard.blockRemoval(this, reason)) {
            return;
        }
        if (!this.level().isClientSide) {
            // R1679：她离场时风灵立刻收走，不留场
            AngelRules.clearDuelMechanics(this);
        }
        this.dropDome();
        if (this.level() instanceof ServerLevel server) {
            this.clearReviveOrbit(server);
            AngelArsenal.clearFunnelGuns(this, server);
            this.clearSelfLight(server);
            this.restoreWeather(server);
            // R1560：她消失 = 这场战斗的破障方块统一放回（不等下一拍，实体移除后不再 tick）
            this.restoreBrokenBlocks(server, true);
        }
        super.remove(reason);
        if (!this.level().isClientSide && this.isSelfRemoving()) {
            this.setGuardRestoreRemoved(true);
        }
        if (!this.level().isClientSide && (reason == Entity.RemovalReason.UNLOADED_TO_CHUNK
                || reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER
                || reason == Entity.RemovalReason.CHANGED_DIMENSION)) {
            com.maidsmart.angel.AngelUnwindHeal.forget(this);
        }
    }

    /** R1428：她自己的收尾走这里，绕开上面那道外模拦截。 */
    private void removeSelf(Entity.RemovalReason reason) {
        // R1722：战斗段里不许「人直接没了」——非演出、非收尾的移除一律拦下，回零态并留一行日志。
        // 关掉切磋保护后出现的「打着打着消失」就走这一类路径；日志带调用栈，下次能直接定位。
        if (!this.level().isClientSide && this.getPhase().combat()
                && !this.guardDyingFlag() && !this.guardFarewellFlag() && !this.guardLeavingFlag()
                && !this.isSelfRemoving()) {
            com.maidsmart.tool.PromaidLog.log("天使移除", "战斗段内拦下移除 reason=" + reason
                    + " phase=" + this.getPhase().index() + " 栈=" + probeStack());
            this.resetToIdle();
            return;
        }
        // R2002：本模组主动收尾先从自愈登记退册，防止同拍/下一拍被 addFreshEntity 复活。
        com.maidsmart.angel.AngelUnwindHeal.forget(this);
        // R1600：她彻底退场 → 寻回档案同步清空，档案不指向已消失的她
        this.clearLocator();
        // R1593：走的这一支会绕过 remove() 重写，屏障必须在这里也拆
        this.dropDome();
        // R1562：退场掉落——第一次（且只有一次）掉一张随机《未知的书稿》
        this.dropNamelessChapterOnce();
        // R1447：退场/死亡前先把本段行装收干净——法术书挂在 饰品栏外模 书格或背包兜底位，
        // 不清掉会随实体移除掉出来。clear饰品栏外模Book + clearKits 都在 standDown 里。
        AngelLoadout.standDown(this);
        this.setGuardSelfRemoving(true);
        try {
            super.remove(reason);
            // R2002：真正退场后永久退册，自愈不得再把旧对象拉回来。
            this.setGuardRestoreRemoved(true);
        } finally {
            this.setGuardSelfRemoving(false);
        }
    }

    /**
     * R1562：退场时掉一张随机《未知的书稿》。R1564：整张存档只掉一次（世界级标记）。
     * <p>R1628：标记改挂主世界存储——{@code getDataStorage()} 是维度级
     * （DimensionDataStorage），在下界/末地退场会各写各的标记，跨维度退场能绕过
     * 「只掉一次」；对齐 AngelLocator 已有的存档级口径 {@code server.overworld()}。
     */
    private void dropNamelessChapterOnce() {
        if (!(this.level() instanceof ServerLevel server) || this.isRemoved()) {
            return;
        }
        ServerLevel store = server.getServer().overworld();
        if (store == null) {
            return;
        }
        ChapterDropFlag flag = store.getDataStorage().computeIfAbsent(
                new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                        ChapterDropFlag::new, ChapterDropFlag::load, null),
                ChapterDropFlag.NAME);
        if (flag.dropped) {
            return;
        }
        flag.dropped = true;
        flag.setDirty();
        ItemStack stack = com.maidsmart.ProMaidMod.namelessChapterStack(
                1 + this.random.nextInt(com.maidsmart.ProMaidMod.NAMELESS_CHAPTER_COUNT));
        if (!stack.isEmpty()) {
            this.spawnAtLocation(stack);
        }
    }

    /** R1428/R2003/R2024：把处决残留的「已移除 / 0 血 / 死亡字段 / 隐身/重力/静音」一起抹平，供登记自愈调用。 */
    public void unwindHealState() {
        if (this.level() == null || this.level().isClientSide()) {
            return;
        }
        // R2024：先把被外模反射翻写的生命周期布尔字段拉回权威位，避免同拍误走退场/死亡分支。
        this.dying = this.guardDyingFlag();
        this.farewell = this.guardFarewellFlag();
        this.leaving = this.guardLeavingFlag();
        boolean removed = this.isRemoved();
        boolean deathFields = this.dead || this.deathTime > 0
                || this.getPose() == net.minecraft.world.entity.Pose.DYING;
        if (removed) {
            this.recordCodeAttackReflection(null, null, -1.0F);
            AngelGuard.noteExternalRemovalTamper(this, "removed=" + this.getRemovalReason());
            this.armCustomHitIFrame("removed");
            this.unsetRemoved();
        }
        this.reconcileVitalCore();
        this.sanitizeMovementAfterExternalTamper();
        super.setInvisible(false);
        if (this.hurtTime > 20) {
            this.hurtTime = 0;
        }
        if (!this.guardDyingFlag() && !this.guardFarewellFlag() && !this.guardLeavingFlag()
                && !this.reviving && !this.intro) {
            if (this.isNoGravity()) {
                this.setNoGravity(false);
            }
            if (this.isSilent()) {
                this.setSilent(false);
            }
        }
        // R2029：被外部移除或写入死亡字段时已把状态拉回，补一次节流的客户端动作重建。
        if (removed || deathFields) {
            this.rebuildClientActionAfterExternalTamper();
        }
    }

    /** 这一位是不是本场玩家挑战的当事人（挑战者本人或他名下的单位） */
    public boolean guardsInDuel(LivingEntity entity) {
        if (!this.getPhase().combat() || this.battleOrigin != 0 || entity == null) {
            return false;
        }
        if (entity instanceof Player player) {
            return this.isChallenger(player);
        }
        return this.isChallengerSide(entity);
    }

    /** 一场仗自己结束了：按来源说一句收场白，再回 0 态 */
    private void endBattle() {
        switch (this.battleOrigin) {
            case 2 -> this.sayPool("chat.maid_smart.angel.mobEnd", 3);
            default -> {
                // 玩家三次右击开的那场：胜负由 endDuel / defeat 结算，这里不抢话
            }
        }
        this.resetToIdle();
    }

    private void resetToIdle() {
        // R1821：切磋结束——下一场重新获得「饰品 / 无敌单位」各一次吐槽机会
        AngelRules.resetDuelMocks(this);
        UUID duelChallenger = this.challenger;
        Player duelPlayer = this.challengerPlayer();
        if (this.level() instanceof ServerLevel timeServer) {
            this.endDuelTime(timeServer);
        }
        // R1799：切磋结束——补的隐藏光源全部清掉，回到稀疏底光
        if (this.isAltarAnchored() && this.level() instanceof ServerLevel altarServer) {
            AngelAltar.endDuelLights(altarServer);
        }
        // R1794：战斗收场再清一次坛内非原生方块与液体
        if (this.isAltarAnchored() && this.level() instanceof ServerLevel sweepServer
                && (this.getPhase().combat() || this.battleOrigin != 0)) {
            AngelAltar.sweepNonNative(sweepServer);
        }
        // R1741：收场先硬停法术——只 forget 空战状态停不住 maidspell 的连发段（邪术冲击波）
        com.maidsmart.combat.MaidSpellCastCompat.stopCasting(this);
        this.closeDomain();
        // R1751：一场打完连发减伤窗口当场清空——不把上一场的受击节奏带进下一场
        this.recentDamage.clear();
        // R2035：新一场不带上一场残留的自定义受击无敌帧。
        this.customHitIFrameTicks = 0;
        // R2084：新一场不继承上一场的 5 秒硬防护窗口。
        this.capGuardUntil = 0;
        AngelArsenal.standDown(this);
        AngelLoadout.standDown(this);
        // R1480：回 0 态把终局吃下的吸收/再生/抗性/法术 buff 一并清掉，
        // 否则第二场从第 1 段就带着第九段的强度，难度会陡然翻倍。
        int cleared = 0;
        for (MobEffectInstance effect : java.util.List.copyOf(this.getActiveEffects())) {
            this.removeEffect(effect.getEffect());
            cleared++;
        }
        // R1500：再抹一遍，防止 standDown 回调里刚续上的效果漏网
        this.removeAllEffects();
        this.enforceIdleHealth();
        var baubles = this.getMaidBauble();
        int left = 0;
        for (int i = 0; i < baubles.getSlots(); i++) {
            if (!baubles.getStackInSlot(i).isEmpty()) {
                left++;
            }
        }
        com.maidsmart.tool.PromaidLog.log("天使回零", "清空效果 " + cleared
                + " 条，剩余饰品 " + left + " 件");
        // R1460：收场/退场同样清掉重锤跃起与落地缓冲，避免跨场次残留把下一场卡住。
        com.maidsmart.combat.MaidMaceSmashBehavior.forget(this.getUUID());
        com.maidsmart.combat.SpearAirRaidBehavior.forget(this.getUUID());
        // R1722：空中被击败回零态——空战/跟随/推进/滑翔的静态状态一并作废，
        // 否则空战任务还把她吊在半空，客户端一直播下坠（jump）动作。
        com.maidsmart.combat.MaidFlightCombatBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidFlightFollowBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidSelfPropelledWings.clear(this);
        com.maidsmart.combat.MaidRiptideBoost.clear(this);
        this.elytraEggSaid = false;
        this.ensureAllDaySchedule();
        this.setReviving(false);
        this.clearReviveGlow();
        this.clearWingFx();
        this.clearTornadoFx();
        this.setNoGravity(false);
        this.setNoAi(false);
        // R1407：收场时把滑翔位 / 使用位 / 速度 / 姿势一并清掉——在滑翔中结束战斗
        // 时旧版会留着第 7 位标志，客户端一直判「在滑翔」，回 0 段也趴着。
        // R1938：回零同时递增 animResetSeq，让客户端把 9 段残留的飞行/持枪层与行走时间轴整体重建。
        this.resetPoseAfterTeleport();
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        // R1727：不再用「缓降」把人托在半空（缓降会把姿势卡成悬空 / 游泳）——
        // 坠落伤害已永久免疫（causeFallDamage），这里只抹掉坠落距离，让她自己落下去。
        this.resetFallDistance();
        com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
        // R1971：飞行中投降/收场可能留下 FALL_FLYING/SITTING/SWIMMING，这里统一回正。
        this.setPose(net.minecraft.world.entity.Pose.STANDING);
        // R1958：先把死亡/亮相/临时姿态/挑战者/战斗来源清干净再发包——旧版先发状态包再清，
        // 客户端可能收到带 dying/duel/style 的残留状态，死亡收场后会一直停在上一个姿势。
        this.setGuardDying(false);
        this.intro = false;
        this.duelStylePhase = -1;
        this.duelStyleTicks = 0;
        this.challenger = null;
        this.battleOrigin = 0;
        this.setPhase(AngelPhase.IDLE);
        this.applyAngelCore(this.getMaxHealth());
        this.setTargetInternal(null);
        this.getNavigation().stop();
        this.idleTicks = 0;
        this.idleReinitTicks = 0;
        this.duelWonTick = -1;
        // R1668：回零态一并解掉风球压制
        this.orbStunTicks = 0;
        // R1660：切磋结束，清掉「第一次压到 1 血留手」的记录
        AngelRules.clearFloorGrace(duelChallenger);
        // R1879：切磋结束拿走补给白心，金苹果/夺器的吸收保留
        AngelRules.clearDuelAbsorption(duelPlayer);
        this.shieldBreakStack = null;
        this.shieldBreakCount = 0;
        this.challenger = null;
        this.totems = 0;
        this.skippedPhase = false;
        this.intro = false;
        this.clearPhaseSetPiece();
        this.phaseFxTicks = 0;
        this.introTarget = null;
        this.glowSeen.clear();
        // R1383：阶段敌人与索敌节流一起收掉；0 态重新开始
        this.phaseTarget = null;
        // R1388：威胁表也一起清——回 0 态之后谁都不该再被记恨
        this.threatUntil.clear();
        this.tetoAdmireTicks = 0;
        AngelTargeting.forget(this.getUUID());
        // R1441：brain 里的 ATTACK_TARGET / LOOK_TARGET 不会被 setTarget(null) 清掉，
        // 0 段战术/动画还会接着把它当目标（回 0 后仍挥臂）。这里把索敌记忆一并抹掉。
        com.maidsmart.combat.FlightTargeting.forgetAndErase(this);
        this.setGuardDying(false);
        this.breakout = false;
        this.breakoutSaid = false;
        if (this.level() instanceof ServerLevel server) {
            this.clearIntroShowcase(server);
            this.releaseRetiredAllies(server);
            // 回到 0 态：被锁单位恢复自由，同时清掉它们对天使的仇恨
            this.clearCombatAggro(server);
            // R1379：白光源与第 2 段的雷雨一并收掉
            this.clearSelfLight(server);
            this.restoreWeather(server);
        }
        this.challengeClicks.clear();
        this.focusTicks = 0;
        this.focusPlayer = null;
        for (var perPlayer : this.sayCooledAt.values()) {
            perPlayer.remove("dialogue");
        }
        this.lastFeedTick.clear();
        this.lastGiftTick.clear();
        this.lastControlDenyTick.clear();
        this.lastSlapTick.clear();
        this.battleOrigin = 0;
        this.lastCombatTick = this.tickCount;
        // R1730：恢复结束战斗后的 30 秒静默期（旧版口径）——刚收手的她不再被立刻拖进
        // 新的一场；三连右击会得到「让我缓一缓」，怪物先手也不会立刻触发开战。
        this.combatCooldown = AngelRules.COMBAT_REST_TICKS;
        // R1790：切磋被击败回 0 态 → 殉道坛天使回到结构中心
        if (this.isAltarAnchored()) {
            this.tickAltarAnchor();
        }
        // R1971：最终状态包发出前再次确认姿势已复位，避免客户端收到残留飞行/坐姿。
        this.setPose(net.minecraft.world.entity.Pose.STANDING);
        // R1958：收尾全部完成后再补一枪状态包，保证客户端拿到干净的 0 态 / 无死亡 / 无挑战者。
        if (this.level() instanceof ServerLevel) {
            AngelStateNetworking.send(this);
        }
    }

    /**
     * R1798：0 态是否真的有动作残留，需要重建。
     * <p>旧版每 3 秒无条件重发重建指令，会把正常的走路/待机动画反复归零；
     * 现在只有死亡位、使用位、挥击位、非站立姿势或滑翔位残留时才重建，
     * 另外每 60 秒做一次无条件兜底。
     */
    private boolean idlePoseDirty() {
        return this.dead || this.deathTime > 0 || this.isUsingItem() || this.swinging
                || this.getPose() != net.minecraft.world.entity.Pose.STANDING
                || com.maidsmart.combat.MaidFlightKit.isGliding(this);
    }

    /**
     * R1785：0 态每 3 秒「完全初始化」一次。
     * <p>把上一场/上一段可能残留的动作位、死亡位、脑内目标、各战斗链的跨实例缓存与
     * 整副 AI 脑全部重建；客户端靠 {@code animResetSeq} 重建九层动画。只在非战斗段执行，
     * 不碰血量、效果与背包——「恢复 0 态也卡动作」时这是唯一可靠的复位点。
     */
    private void reinitializeIdleState() {
        if (this.getPhase().combat() || this.isReviving() || this.dying
                || this.farewell || this.leaving) {
            return;
        }
        boolean dirty = this.dead || this.deathTime > 0 || this.isUsingItem()
                || this.swinging || this.getPose() != net.minecraft.world.entity.Pose.STANDING
                || com.maidsmart.combat.MaidFlightKit.isGliding(this);
        // 动作层：animResetSeq++（客户端九层重建）、停使用/清挥击/清滑翔/反重力/速度/寻路
        this.resetPoseAfterTeleport();
        // 死亡/受击残留：直接写回活人状态
        this.dead = false;
        this.deathTime = 0;
        this.hurtTime = 0;
        // R1798：姿势残留不分类别，统一回 STANDING；有玩家在 32 格内时连 TLM 坐姿一起清。
        // 之前只清 DYING/SWIMMING，坐到一半的姿势会一直挂着，看起来就是「只会平移」。
        this.setPose(net.minecraft.world.entity.Pose.STANDING);
        if (this.level() instanceof ServerLevel nearServer
                && this.idlePlayer(nearServer, 3.0D) != null) {
            this.standFromIdleSit();
        }
        // 目标与脑记忆
        this.setTargetInternal(null);
        this.setLastHurtMob(null);
        AngelTargeting.clear(this);
        com.maidsmart.combat.FlightTargeting.forgetAndErase(this);
        // 各战斗链按 UUID 保存的静态状态
        com.maidsmart.combat.MaidMaceSmashBehavior.forget(this.getUUID());
        com.maidsmart.combat.SpearAirRaidBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidFlightCombatBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidFlightFollowBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidSelfPropelledWings.clear(this);
        com.maidsmart.combat.MaidRiptideBoost.clear(this);
        com.maidsmart.combat.SpearCoreCompat.stopCharge(this);
        com.maidsmart.combat.MaidSpellCastCompat.stopCasting(this);
        // 女仆框架自己的动画残留
        this.setSwingingArms(false);
        this.stopRouletteAnim();
        // 整副 AI 脑重建：行为实例与任务状态全部丢弃重来
        if (this.level() instanceof ServerLevel server) {
            this.refreshBrain(server);
            // R1785：状态包带上新的 animResetSeq，客户端才会重建九层动画
            com.maidsmart.angel.AngelStateNetworking.send(this);
        }
        this.setTargetInternal(null);
        this.setLastHurtMob(null);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        if ((dirty || this.idleReinitLogs == 0) && this.idleReinitLogs++ < 5) {
            com.maidsmart.tool.PromaidLog.log("天使重初始化",
                    com.maidsmart.tool.PromaidLog.nameOf(this)
                            + " 0 态完全初始化（动作/脑/战斗链缓存已重建）");
        }
    }

    /**
     * R1798：坛天使 0 态每 10 秒重新放置一次。
     * <p>殉道坛开启时她杀不掉，动作层一旦卡死玩家没有别的复位手段。这里周期清坐姿、
     * 回正姿势/反重力/游泳位，大幅偏离锚点时搬回中心，并重发状态包让客户端重建九层动画；
     * 有玩家在 32 格内才做，无人时的坐姿待机不被拉起来。
     */
    private void altarIdleRecheck() {
        if (!this.isAltarAnchored() || this.getPhase().index() != 0 || this.isIntro()
                || this.isReviving() || this.dying || this.farewell || this.leaving) {
            return;
        }
        if (!(this.level() instanceof ServerLevel server)
                || this.idlePlayer(server, 32.0D) == null) {
            return;
        }
        this.standFromIdleSit();
        this.setPose(net.minecraft.world.entity.Pose.STANDING);
        this.setNoGravity(false);
        this.setSwimming(false);
        double[] anchor = AngelAltar.anchor();
        if (anchor != null) {
            double dx = this.getX() - anchor[0];
            double dy = this.getY() - anchor[1];
            double dz = this.getZ() - anchor[2];
            // 只在大幅偏离（被推走 / 卡进别处）时搬回中心；正常注视走近 3 格不打断
            if (dx * dx + dz * dz > 64.0D || Math.abs(dy) > 2.0D) {
                this.permitTeleport(10);
                this.teleportTo(anchor[0], anchor[1], anchor[2]);
            }
        }
        this.resetPoseAfterTeleport();
        com.maidsmart.angel.AngelStateNetworking.send(this);
        if (this.altarRecheckLogs++ < 5) {
            com.maidsmart.tool.PromaidLog.log("殉道坛",
                    "0 态定期复位（动作层/坐姿/锚点）");
        }
    }

    /**
     * R1500：0 态把血量上限钉回 100。
     * <p>外部等级 / 饰品 / 雷击会把 MAX_HEALTH 的 base 或 modifier 改高，脱战后
     * 不该留在她身上；上限回 100 后再把当前血量压回上限。
     */
    private void enforceIdleHealth() {
        this.enforceLockedMaxHealth();
    }

    /**
     * R2035：锁定最大生命值——每拍清掉外部 MAX_HEALTH 修改器并把基础值钉回本模组配置的
     * 每段血量；数值保持原配置不变，只阻止外部把上限改高/改低。
     */
    private void enforceLockedMaxHealth() {
        if (this.level() == null || this.level().isClientSide()) {
            return;
        }
        var attr = this.getAttribute(Attributes.MAX_HEALTH);
        if (attr == null) {
            return;
        }
        float locked = lockedMaxHealth();
        if (attr.getBaseValue() != locked || !attr.getModifiers().isEmpty()) {
            attr.removeModifiers();
            attr.setBaseValue(locked);
        }
        if (this.getHealth() > locked) {
            this.applyAngelCore(locked);
        }
    }

    /**
     * R2035：固定最大生命口径；数值保持现有配置不变。
     * 公开给 {@code com.maidsmart.mixin.AngelMaxHealthLockMixin} 在血量与属性查询入口调用。
     */
    public static float lockedMaxHealth() {
        return Math.max(1.0F, AngelRules.phaseHealth());
    }

    // ---------------------------------------------------------------- 右击：闲话 / 三次战前对话

    /**
     * R1408：把「别的模组替她喂食」留下的东西原样收回。
     * <p>喂食类外模一系的 {@code 喂食入口} 在 {@code EntityInteract} 里往她空着的手
     * 塞一份食物副本、调 {@code startUsingItem}，然后把事件取消——玩家的"递吃的"被它吃掉，
     * 她还会一直做进食动作。事件层（{@code AngelFeedGuard}）在 LOWEST 把交互交回
     * {@link #mobInteract} 之前先调这里，清掉那份副本并停掉使用态。
     */
    public void reclaimStolenFeed() {
        if (this.level().isClientSide) {
            return;
        }
        ItemStack use = this.getUseItem();
        if (use.isEmpty() || !use.has(net.minecraft.core.component.DataComponents.FOOD)) {
            return;
        }
        InteractionHand hand = this.getUsedItemHand();
        this.stopUsingItem();
        this.setItemInHand(hand, ItemStack.EMPTY);
    }

    /**
     * R1588：这一口已经由天使自己的喂食链路接管（食物进手 / 进食动作已开始）。
     * {@link AngelFeedGuard} 据此跳过回收与「交回交互」，否则动作会当场被打断。
     */
    public boolean isFeedingBite() {
        return this.feedHand != null
                || (this.selfFeedTick >= 0 && this.tickCount - this.selfFeedTick <= 1);
    }

    /** R1779：这一口是否在副手（随状态包下发；客户端据此选 use_offhand:eat / use_mainhand:eat）。 */
    public boolean isFeedingOffhand() {
        return this.feedHand == InteractionHand.OFF_HAND;
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (AngelRules.SILENT) {
            return InteractionResult.PASS;
        }
        // R2060：战斗段右击放行给手中物品（重锤风暴 / 弓 / 长矛架矛），
        // 否则准星落在天使身上时右键会被交互吞掉，表现为“不在 CD 却触发不了”。
        if (this.getPhase().combat()) {
            return InteractionResult.PASS;
        }
        if (this.level().isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (this.farewell) {
            return InteractionResult.SUCCESS;
        }
        // R1750：2 秒语音闸已删——限频解决不了同拍多语音，改为优先级排队（flushVoice），
        // 交互每次都有反馈；刷屏由各台词池自己的冷却与牌堆兜底
        // R1377：非战斗时任何交互（闲聊 / 递吃的 / 递花 / 三次前摇）都算"叫了她一声"——
        // 她先把头转向玩家、原地站住几秒再回到自己的事。
        this.focusOn(player);
        if (isModItem(player.getMainHandItem())) {
            int clicks = this.challengeClicks.merge(player.getUUID(), 1, Integer::sum);
            if (clicks <= 2) {
                String prefix = player.isCreative() ? "chat.maid_smart.angel.preTease"
                        : "chat.maid_smart.angel.pre";
                // R1584：开战三连击是唯一例外——前两句也不吃 2 秒总闸
                this.voiceSendForce(player, Component.translatable(
                        prefix + clicks));
            }
            if (clicks >= 3) {
                this.challengeClicks.remove(player.getUUID());
                // R1496：1 血及以下不许开战——留 1 血的闸门会让她第一刀就判胜
                if (player.getHealth() <= 1.0F) {
                    this.voiceSendForce(player,
                        Component.translatable("chat.maid_smart.angel.tooWeak"));
                    return InteractionResult.SUCCESS;
                }
                this.challenge(player);
            }
        } else {
            if (!this.intro && !this.dying
                    && (this.tryOfferFood(player) || this.tryOfferGift(player))) {
                return InteractionResult.SUCCESS;
            }
            // R1765：右键闲聊不再吃冷却——同一拍只认一次（双击交互事件去重）
            if (this.lastChatClickTick != this.tickCount) {
                this.lastChatClickTick = this.tickCount;
                if (player.isShiftKeyDown()) {
                    this.voiceSend(player, Component.translatable(
                            "chat.maid_smart.angel.pat" + this.drawDeck("pat#3", 3)));
                } else {
                    this.voiceSend(player, Component.translatable(
                            player.isCreative()
                                    ? "chat.maid_smart.angel.idleCreative"
                                    : this.idleKey(player)));
                }
            }
        }
        return InteractionResult.SUCCESS;
    }

    /** R1377：交互即"回应"——转头看玩家、停下脚步（窗口 {@link #FOCUS_TICKS} 拍） */
    private void focusOn(Player player) {
        if (player == null) {
            return;
        }
        this.focusPlayer = player.getUUID();
        this.focusTicks = FOCUS_TICKS;
        this.getNavigation().stop();
        this.getLookControl().setLookAt(player, 40.0F, 40.0F);
    }

    // ---------------------------------------------------------------- R1627：0 态「被注视」

    /** 准星射线判定盒外扩（格）：有效碰撞箱略放宽一点，十字丝才好对准 */
    private static final double STARE_HITBOX_PAD = 0.35D;
    /** 注视判定半径（格） */
    private static final double STARE_RANGE = 48.0D;
    /** 注视累计阈值（拍）＝ 3 秒的「长时间」 */
    private static final int STARE_TICKS = 60;
    /** R1644：连看 7 秒（140 拍）→ 她主动朝玩家走近 */
    private static final int STARE_APPROACH_TICKS = 140;
    /** R1644：走近后停在离玩家 3 格处（平方） */
    private static final double STARE_STOP_SQR = 9.0D;
    /** R1644：走近速度（与 Teto 吸引同档） */
    private static final double STARE_WALK_SPEED = 0.55D;

    /** 每位玩家的连续注视累计（拍）——目光移开即清零 */
    private final Map<UUID, Integer> stareAccum = new HashMap<>();
    /** R1644：注视满 7 秒后开始走近的那位玩家；目光移开即清 */
    private UUID stareWalkPlayer;

    /**
     * R1627：被玩家长时间注视 → 停下来转头看人。准星射线命中她的有效碰撞箱
     * （外扩 0.35 格）且连看 3 秒才触发；期间每拍 focusOn 续窗——停步、转头、
     * 身体转向玩家；目光移开走 tickPlayerFocus 的自然收尾（几秒后恢复漫游）。
     * <p>R1629：被 Teto 吸引期间整段让位——她继续被吸引，不转头看玩家。
     */
    private void tickPlayerStare(ServerLevel server) {
        if (this.getPhase().index() != 0 || this.isReviving() || this.isIntro()
                || this.dying || this.farewell || this.leaving
                || this.tetoAdmireTicks != 0) {
            this.stareAccum.clear();
            return;
        }
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        Player best = null;
        int bestTicks = 0;
        double bestDist = Double.MAX_VALUE;
        for (Player player : server.players()) {
            seen.add(player.getUUID());
            if (player.isSpectator() || !player.isAlive()) {
                this.stareAccum.remove(player.getUUID());
                continue;
            }
            double dist = player.distanceToSqr(this);
            if (!this.isWatchingCrosshair(player, dist)) {
                this.stareAccum.remove(player.getUUID());
                continue;
            }
            int ticks = this.stareAccum.merge(player.getUUID(), 1, Integer::sum);
            if (ticks >= STARE_TICKS && (best == null || ticks > bestTicks
                    || (ticks == bestTicks && dist < bestDist))) {
                best = player;
                bestTicks = ticks;
                bestDist = dist;
            }
        }
        this.stareAccum.keySet().retainAll(seen);
        if (best != null) {
            this.focusOn(best);
            // R1644：连看满 7 秒 → 记下走近目标（她会走到 3 格处停下）
            if (bestTicks >= STARE_APPROACH_TICKS) {
                this.stareWalkPlayer = best.getUUID();
            }
        }
    }

    /**
     * R1644：被注视满 7 秒后，她朝玩家走过来，停在 3 格远处；目光移开就作罢。
     * 调用点排在 tickPlayerFocus 之后——那里先把寻路停掉，这里再写入走近路径。
     */
    private boolean tickStareWalk(ServerLevel server) {
        if (this.stareWalkPlayer == null) {
            return false;
        }
        Entity online = server.getEntity(this.stareWalkPlayer);
        if (!(online instanceof Player player) || !player.isAlive()
                || player.isSpectator() || this.getPhase().index() != 0
                || this.isReviving() || this.isIntro()
                || this.dying || this.farewell || this.leaving) {
            this.stareWalkPlayer = null;
            return false;
        }
        if (!this.isWatchingCrosshair(player, player.distanceToSqr(this))) {
            this.stareWalkPlayer = null;
            this.getNavigation().stop();
            return false;
        }
        this.getLookControl().setLookAt(player, 40.0F, 40.0F);
        if (this.distanceToSqr(player.getX(), player.getY(),
                player.getZ()) > STARE_STOP_SQR) {
            this.getNavigation().moveTo(player.getX(),
                    player.getY(), player.getZ(), STARE_WALK_SPEED);
        } else {
            this.getNavigation().stop();
        }
        return true;
    }

    /** R1627/R1662：这位玩家的准星此刻是否对着她——按**视线夹角**判定，不再要求准星
     *  精确压在她的小碰撞箱上。近距离（≤5 格）约 25°，远处约 15°；隔墙不再拦。 */
    private boolean isWatchingCrosshair(Player player, double dist) {
        if (dist > STARE_RANGE * STARE_RANGE) {
            return false;
        }
        Vec3 eye = player.getEyePosition();
        double tx = this.getX() - eye.x;
        double ty = this.getY() + this.getBbHeight() * 0.5D - eye.y;
        double tz = this.getZ() - eye.z;
        double len = Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (len < 1.0E-4D) {
            return true;
        }
        double cos = player.getViewVector(1.0F).dot(new Vec3(tx / len, ty / len, tz / len));
        double limit = len <= 5.0D ? 0.90D : 0.965D;
        return cos >= limit;
    }

    /** R1592：不管在不在战斗段，先收手再送别——给 /maid_smart angel leave 用。 */
    public boolean forceFarewell(Player player) {
        if (player == null || this.isReviving() || this.farewell || this.leaving) {
            return false;
        }
        // 殉道坛天使不接受送别：指令与聊天都不能让她离开世界
        if (this.isAltarAnchored()) {
            return false;
        }
        if (this.dying) {
            // 卡在死亡演出（区块没 tick 等）时直接清场，别再让她挡住新召唤
            this.dropDome();
            this.removeSelf(Entity.RemovalReason.DISCARDED);
            return true;
        }
        if (this.getPhase().combat() || this.intro) {
            this.resetToIdle();
        }
        this.beginFarewell(player);
        return this.farewell || this.leaving;
    }

    /** R1419：玩家主动送别——鞠躬、说话、粒子消失；不算死亡，也不掉东西。R1423 起公开给 J 键复用。 */
    public void beginFarewell(Player player) {
        if (this.farewell || this.dying || this.isReviving() || this.getPhase().combat()) {
            return;
        }
        // 殉道坛天使不接受送别：任何送别入口都不生效
        if (this.isAltarAnchored()) {
            return;
        }
        this.setGuardFarewell(true);
        this.farewellTicks = AngelRules.FAREWELL_TICKS;
        this.farewellPlayer = player.getUUID();
        this.intro = false;
        this.introTicks = 0;
        this.getNavigation().stop();
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.setTargetInternal(null);
        this.focusOn(player);
        this.sayPoolForce("chat.maid_smart.angel.farewell", 3); // R1623：送别只此一次
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
    }

    /** R1419：送别期间停步、面向玩家；时间到就粒子散场（不走死亡流程）。 */
    private void tickFarewell() {
        this.getNavigation().stop();
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        if (this.level() instanceof ServerLevel server) {
            // R1435：鞠躬离场时身体也转向玩家（不能只转头）
            this.faceFarewellPlayer(server);
            if (this.farewellTicks % 10 == 0) {
                AngelVfx.farewellTick(server, this);
            }
        }
        if (--this.farewellTicks <= 0) {
            if (this.level() instanceof ServerLevel server) {
                this.releaseRetiredAllies(server);
                AngelVfx.farewellEnd(server, this);
            }
            this.removeSelf(Entity.RemovalReason.DISCARDED);
        }
    }

    /** R1435：把身体/头一起对着送别玩家，逐拍写一次（防止 AI 或惯性把朝向带走）。 */
    private void faceFarewellPlayer(ServerLevel server) {
        if (this.farewellPlayer == null) {
            return;
        }
        Entity target = server.getEntity(this.farewellPlayer);
        if (!(target instanceof Player player) || !player.isAlive()) {
            return;
        }
        double dx = player.getX() - this.getX();
        double dz = player.getZ() - this.getZ();
        if (dx * dx + dz * dz < 1.0E-4D) {
            return;
        }
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx))) - 90.0F;
        this.setYRot(yaw);
        this.yBodyRot = yaw;
        this.yHeadRot = yaw;
    }

    /**
     * R1419：0 态被绕过 hurt 的秒杀手段（直接写血 / 直接 die / remove）强制处决——
     * 她不进任何阶段，说完一句就散：只有粒子，没有动作，不算死亡。
     */
    private void forcedLeave() {
        if (this.leaving || this.dying || this.farewell || this.isReviving()) {
            return;
        }
        // R1791：殉道坛天使没有 0 态逃逸/散场——回原位而不是离开世界
        if (this.isAltarAnchored()) {
            this.resetToIdle();
            return;
        }
        this.setGuardLeaving(true);
        // R1636：这一句必须当场发——下一行就 removeSelf，排队版本永远发不出去
        this.sayNow("chat.maid_smart.angel.forcedLeave");
        if (this.level() instanceof ServerLevel server) {
            this.releaseRetiredAllies(server);
            AngelVfx.forcedLeave(server, this);
        }
        this.removeSelf(Entity.RemovalReason.DISCARDED);
    }

    /**
     * R1377：把"回应玩家"的窗口往前推一拍：还在窗口里就停步 + 一直看着他。
     *
     * @return 这一拍是不是正在"回应"（是的话 0 态的空闲漫游与自动索敌都让位）
     */
    private boolean tickPlayerFocus() {
        if (this.focusTicks <= 0) {
            return false;
        }
        if (--this.focusTicks <= 0 || this.focusPlayer == null
                || !(this.level() instanceof ServerLevel server)) {
            this.focusTicks = 0;
            this.focusPlayer = null;
            return false;
        }
        Entity entity = server.getEntity(this.focusPlayer);
        if (!(entity instanceof Player player) || !player.isAlive()) {
            this.focusTicks = 0;
            this.focusPlayer = null;
            return false;
        }
        this.getNavigation().stop();
        this.getLookControl().setLookAt(player, 40.0F, 40.0F);
        return true;
    }

    /**
     * R1378：有人拿别的模组的"管女仆"道具点她——{@link AngelRules#denyMaidControl} 已经
     * 把这次交互取消了，这里按那件道具**本来想干什么**回一句，让他知道找错人了。
     */
    public void denyControl(Player player, ResourceLocation itemId) {
        if (player == null || itemId == null || this.level().isClientSide) {
            return;
        }
        // R1580：战斗期间右击一律静默——外模道具照旧拦下，但一个字都不说
        if (this.getPhase().combat()) {
            return;
        }
        long now = this.level().getGameTime();
        Long last = this.lastControlDenyTick.get(player.getUUID());
        if (last != null && now - last < 40L) {
            return;
        }
        this.lastControlDenyTick.put(player.getUUID(), now);
        this.voiceSend(player, Component.translatable(controlDenyKey(itemId)));
    }

    /** 道具用途 → 台词：派遣 / 狩猎 / 游荡算"想给我派活"，情绪 / 好感 / 贺卡算"想收买我" */
    private static String controlDenyKey(ResourceLocation id) {
        if ("maid_cute_activity".equals(id.getNamespace())) {
            // R1382：巴掌这类"逗女仆玩"的东西，换来的是这一句
            return "palm".equals(id.getPath())
                    ? "chat.maid_smart.angel.deny.notOrdinary"
                    : "chat.maid_smart.angel.deny.cute";
        }
        return switch (id.getPath()) {
            case "dispatch_book", "hunt_order", "wandering_maid_book" ->
                    "chat.maid_smart.angel.deny.task";
            case "emotion_book", "disposable_favorability_tool_add", "birthday_card" ->
                    "chat.maid_smart.angel.deny.mood";
            case "free_photo", "disguise_item" -> "chat.maid_smart.angel.deny.photo";
            // R1382：其余模组的东西不再细分，统一一句
            default -> "callresponse".equals(id.getNamespace())
                    ? "chat.maid_smart.angel.deny.generic"
                    : "chat.maid_smart.angel.deny.notOrdinary";
        };
    }

    /**
     * 非战斗时递吃的（R1408 分档 + R1409 补两条；R1555 按 hatmod 的做法重做）：
     * ① 满血照常收下给再生 II 当"饭后甜点"；② 蛋糕（带 FOOD 组件）单独认、按顶饱档处理；
     * ③ R1555：分类台词（甜/肉/鱼/果/蔬粮 各一套，首见才说）+ 「难吃的」档 + 心情 ±2/−3；
     * ④ R1544 曾整体关闭喂食链路，R1555 随重做重开。口径：回复量与冷却按食物价值走，
     * 冷却中只说一句、不扣物品；难吃档冷却 600 拍。
     */
    private boolean tryOfferFood(Player player) {
        if (this.getPhase().combat()) {
            return false;
        }
        ItemStack food = player.getMainHandItem();
        if (!isCakeItem(food) && !food.has(net.minecraft.core.component.DataComponents.FOOD)) {
            food = player.getOffhandItem();
        }
        if (!isCakeItem(food) && !food.has(net.minecraft.core.component.DataComponents.FOOD)) {
            return false;
        }
        return this.offerFood(player, food, false);
    }

    /**
     * R1621：蛋糕独立喂食链路——只认 minecraft:cake 的注册名，全程不读 FoodProperties，
     * 避免被「蛋糕可食用」这类 mixin 改成玩家自己吃 / 右键放蛋糕。
     */
    public boolean feedCake(Player player) {
        if (player == null || this.level().isClientSide || this.getPhase().combat()
                || this.isReviving() || this.intro || this.dying || this.farewell) {
            return false;
        }
        ItemStack held = player.getMainHandItem();
        if (!isCakeItem(held)) {
            held = player.getOffhandItem();
        }
        if (!isCakeItem(held)) {
            return false;
        }
        this.selfFeedTick = this.tickCount;
        return this.offerFood(player, held, true);
    }

    /**
     * R1579：天使专属喂食链路（与「生活调味料：酒狐萝贝」同款交互）：
     * 主手食物右击 → 先递一份进她手里播进食动作 → 再按营养结算。
     * 由 AngelRules 的高优先级监听调用，抢在喂食类外模之前接管这次右键。
     */
    public boolean feedFrom(Player player, ItemStack food) {
        if (player == null || food == null || food.isEmpty() || this.level().isClientSide) {
            return false;
        }
        if (this.getPhase().combat() || this.isReviving() || this.intro
                || this.dying || this.farewell) {
            return false;
        }
        if (!isCakeItem(food) && !food.has(net.minecraft.core.component.DataComponents.FOOD)) {
            return false;
        }
        this.selfFeedTick = this.tickCount;
        return this.offerFood(player, food, true);
    }

    private boolean offerFood(Player player, ItemStack food, boolean animate) {
        long now = this.level().getGameTime();
        boolean cake = isCakeItem(food);
        net.minecraft.world.food.FoodProperties props =
                cake ? null : food.get(net.minecraft.core.component.DataComponents.FOOD);
        int nutrition = cake ? 14 : (props == null ? 0 : props.nutrition());
        boolean golden = false;
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(food.getItem());
        String path = key == null ? "" : key.getPath();
        if (!cake) {
            golden = "golden_apple".equals(path) || "enchanted_golden_apple".equals(path);
        }
        String category = foodCategory(path);
        // 越顶饱的东西冷却越短（金苹果固定最短），低档零食吊不住胃口；难吃的 600 拍
        int cooldown = "Strange".equals(category) ? 200
                : (golden ? 60 : Math.max(40, FEED_COOLDOWN - nutrition * 10));
        Long last = this.lastFeedTick.get(player.getUUID());
        if (last != null) {
            if (last == now) {
                // R1691：同 tick 的第二个右键入口（EntityInteractSpecific + EntityInteract）
                // 静默吞掉——否则第一次投喂会立刻落进冷却，错播「现在吃不下」。
                return true;
            }
            if (now - last < cooldown) {
                this.sayPool("chat.maid_smart.angel.foodWait", 2);
                return true;
            }
        }
        // R1579：先把这一口的副本留出来（缩完再 copy 会拿到空栈）
        ItemStack bite = animate ? food.copyWithCount(1) : ItemStack.EMPTY;
        food.shrink(1);
        this.lastFeedTick.put(player.getUUID(), now);
        if (animate) {
            this.holdBite(bite);
        }
        this.addMood("Strange".equals(category) ? -3 : 2);
        this.blessFeeder(player, cake, category, nutrition, path);
        if (this.getHealth() >= this.getMaxHealth()) {
            // R1409：满血也收——给一小段再生 II（粒子看得见），台词换"饭后甜点"
            var regen = BuiltInRegistries.MOB_EFFECT.get(
                    ResourceLocation.fromNamespaceAndPath("minecraft", "regeneration"));
            if (regen != null) {
                this.addEffect(new MobEffectInstance(
                        BuiltInRegistries.MOB_EFFECT.wrapAsHolder(regen), 120, 1, false, true));
            }
            // R1438：满血也吃得下——给一圈"饭后甜点"粒子，让玩家看得出喂成功了
            if (this.level() instanceof ServerLevel server) {
                AngelVfx.send(server, ParticleTypes.TOTEM_OF_UNDYING, this.getX(), this.getY() + 1.2D,
                        this.getZ(), 10, 0.45D, 0.4D, 0.45D, 0.02D);
                AngelVfx.send(server, ParticleTypes.END_ROD, this.getX(), this.getY() + 1.0D,
                        this.getZ(), 6, 0.3D, 0.4D, 0.3D, 0.01D);
            }
            // R1817：满血时也要按门类出专属句——腐肉/蜘蛛眼不能退化成普通"吃饱"台词
            if (cake) {
                this.sayPool("chat.maid_smart.angel.foodCake", 2);
            } else if ("Strange".equals(category)) {
                this.sayPool("chat.maid_smart.angel.foodStrange", 2);
            } else {
                this.sayPool("chat.maid_smart.angel.food", 4);
            }
            return true;
        }
        // R1881：与原版食物同口径——营养值即回血量，金苹果的吸收/再生由 FoodProperties 自带。
        float heal = Math.max(0, nutrition);
        float coreFeed = AngelGuard.coreHealth(this);
        if (!Float.isFinite(coreFeed) || coreFeed < 0.0F) {
            coreFeed = this.getHealth();
        }
        if (!Float.isFinite(coreFeed) || coreFeed < 0.0F) {
            coreFeed = 0.0F;
        }
        this.applyFoodEffects(props);
        this.applyAngelCore(Math.max(coreFeed, Math.min(this.getMaxHealth(), coreFeed + heal)));
        if (cake) {
            this.sayPool("chat.maid_smart.angel.foodCake", 2);
            return true;
        }
        if (golden) {
            this.sayPool("chat.maid_smart.angel.foodGolden", 2);
            return true;
        }
        if (nutrition <= 2 && !"Strange".equals(category)) {
            this.sayPool("chat.maid_smart.angel.foodPoor", 2);
            return true;
        }
        // R1750：分类台词不再只说「首见」——每次喂都按门类出专属句（牌堆保证不连重复）
        // R1561：蔬粮档没有保留文案，直接并进普通进食池；其余分类按剩余条数抽
        int catCount = category == null || "Veggie".equals(category) ? 0
                : ("Fruit".equals(category) || "Strange".equals(category)) ? 2 : 1;
        if (catCount == 0) {
            this.sayPool("chat.maid_smart.angel.food", 4);
        } else {
            this.sayPool("chat.maid_smart.angel.food" + category, catCount);
        }
        return true;
    }

    /**
     * R1799：喂食回礼——贵重食物回馈「食物本身没有的成对效果」，持续时间也拉长；
     * 普通食物按门类回一段与食物不重复的增益。只在一次成功投喂后结算。
     */
    private void blessFeeder(Player player, boolean cake, String category,
                             int nutrition, String path) {
        if (player == null || !(this.level() instanceof ServerLevel blessServer)) {
            return;
        }
        java.util.List<net.minecraft.world.effect.MobEffectInstance> gifts =
                new java.util.ArrayList<>();
        java.util.List<String> giftIds = new java.util.ArrayList<>();
        if ("enchanted_golden_apple".equals(path)) {
            // 附魔金苹果：回馈力量 II + 迅捷 II（食物给的是吸收/再生/抗性/抗火，全不重复），4 分钟
            addGift(gifts, giftIds, "strength", 4800, 1);
            addGift(gifts, giftIds, "speed", 4800, 1);
        } else if ("golden_apple".equals(path)) {
            addGift(gifts, giftIds, "resistance", 2400, 1);
            addGift(gifts, giftIds, "speed", 2400, 1);
        } else if ("golden_carrot".equals(path)) {
            addGift(gifts, giftIds, "night_vision", 3600, 0);
            addGift(gifts, giftIds, "speed", 2400, 0);
        } else if ("glistering_melon_slice".equals(path)) {
            addGift(gifts, giftIds, "health_boost", 3600, 1);
            addGift(gifts, giftIds, "regeneration", 1200, 1);
        } else if ("rabbit_stew".equals(path)) {
            addGift(gifts, giftIds, "jump_boost", 2400, 1);
            addGift(gifts, giftIds, "speed", 2400, 0);
        } else if ("honey_bottle".equals(path)) {
            addGift(gifts, giftIds, "regeneration", 1800, 1);
            addGift(gifts, giftIds, "speed", 1800, 0);
        } else if (cake) {
            addGift(gifts, giftIds, "regeneration", 1200, 0);
            addGift(gifts, giftIds, "saturation", 400, 1);
        } else if ("Sweet".equals(category)) {
            addGift(gifts, giftIds, "speed", 2400, 1);
        } else if ("Meat".equals(category)) {
            addGift(gifts, giftIds, "strength", 2400, 1);
        } else if ("Fish".equals(category)) {
            addGift(gifts, giftIds, "water_breathing", 3600, 0);
            addGift(gifts, giftIds, "dolphins_grace", 1800, 0);
        } else if ("Fruit".equals(category)) {
            addGift(gifts, giftIds, "regeneration", 1800, 1);
        } else if ("Veggie".equals(category)) {
            addGift(gifts, giftIds, "resistance", 2400, 1);
        } else if ("Strange".equals(category)) {
            addGift(gifts, giftIds, "unluck", 1200, 0);
        } else {
            addGift(gifts, giftIds, "saturation", 60 + Math.max(0, nutrition) * 8, 0);
        }
        if (gifts.isEmpty()) {
            return;
        }
        net.minecraft.network.chat.Component names = null;
        for (int i = 0; i < gifts.size(); i++) {
            player.addEffect(gifts.get(i));
            net.minecraft.network.chat.Component name =
                    net.minecraft.network.chat.Component.translatable(
                            "effect.minecraft." + giftIds.get(i));
            names = names == null ? name
                    : net.minecraft.network.chat.Component.translatable(
                            "chat.maid_smart.angel.blessJoin", names, name);
        }
        if (names != null) {
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.bless", names), true);
        }
        AngelVfx.send(blessServer, net.minecraft.core.particles.ParticleTypes.TOTEM_OF_UNDYING,
                player.getX(), player.getY() + 1.0D, player.getZ(),
                8, 0.35D, 0.5D, 0.35D, 0.02D);
    }

    private static void addGift(java.util.List<net.minecraft.world.effect.MobEffectInstance> gifts,
                                java.util.List<String> giftIds,
                                String effect, int ticks, int amp) {
        net.minecraft.world.effect.MobEffect reg = BuiltInRegistries.MOB_EFFECT.get(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("minecraft", effect));
        if (reg != null && ticks > 0) {
            gifts.add(new net.minecraft.world.effect.MobEffectInstance(
                    BuiltInRegistries.MOB_EFFECT.wrapAsHolder(reg), ticks, amp, false, true));
            giftIds.add(effect);
        }
    }
    /**
     * R1579：把这一口放进她空着的手并开始进食动作；40 拍后自动收掉，
     * 避免食物一直挂在手上。两手都占着时不演动作（效果照常结算）。
     */
    private void holdBite(ItemStack bite) {
        if (bite.isEmpty()) {
            return;
        }
        this.clearFeedHand();
        InteractionHand hand = this.getItemInHand(InteractionHand.MAIN_HAND).isEmpty()
                ? InteractionHand.MAIN_HAND
                : (this.getItemInHand(InteractionHand.OFF_HAND).isEmpty()
                        ? InteractionHand.OFF_HAND : null);
        if (hand == null) {
            return;
        }
        this.feedHand = hand;
        this.feedHandUntil = this.tickCount + 40;
        this.setItemInHand(hand, bite);
        // R1774：立即推一次状态包，客户端不必等 20 拍的周期包就能切进食动作。
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
        // R1773：只要这一口本身可食用就开进食动作。1.21.1 的蛋糕由数据组件补 FOOD，
        // UseAnim 自然是 EAT；旧版一律跳过蛋糕，再靠手动 swing 伪装进食，客户端只会播 swing_hand。
        if (bite.has(net.minecraft.core.component.DataComponents.FOOD)) {
            this.startUsingItem(hand);
        }
    }

    /**
     * R1721：把「女仆框架」记忆在隐藏格里的手持物收进她自己的背包。
     * <p>吃饭 / 憋气任务先把副手那件（她的盾）塞进隐藏格 0；下一次再记忆时若隐藏格非空，
     * 就把旧的那件**直接丢在她脚下**——玩家"打着打着"捡到一面满附魔盾就是这么来的。
     * 这里每 10 拍把隐藏格清到背包：槽空着，那一下掉落永远不会发生；物品仍在（进包，
     * 塞不下就留在隐藏格，绝不丢）。盾牌不参与夺器池（见 isStealJunk），所以不会从包里漏出去。
     */
    private void drainHiddenHandMemory() {
        if (this.level().isClientSide) {
            return;
        }
        try {
            net.neoforged.neoforge.items.ItemStackHandler hide = this.getHideInv();
            net.neoforged.neoforge.items.ItemStackHandler bag = this.getMaidInv();
            if (hide == null || bag == null) {
                return;
            }
            for (int h = 0; h < hide.getSlots(); h++) {
                ItemStack st = hide.getStackInSlot(h);
                if (st.isEmpty()) {
                    continue;
                }
                ItemStack rest = st.copy();
                for (int i = 0; i < bag.getSlots() && !rest.isEmpty(); i++) {
                    rest = bag.insertItem(i, rest, false);
                }
                // R1753：塞不进背包的部分直接弃置——留在隐藏格会被女仆框架丢到她脚下
                //（玩家捡到满附魔盾的来源）；她的装备由 loadout 统一补给
                hide.setStackInSlot(h, ItemStack.EMPTY);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBulletAngel", ignored);
        }
    }

    /** R1722：鞘翅彩蛋——切磋里玩家穿着鞘翅 / 正在滑翔对付她，她说一句。
     *  真正的惩罚不在这里：见 {@link #tickElytraPunish}，脱下鞘翅即解除。 */
    private void tickElytraEgg() {
        if (this.elytraEggSaid || this.level().isClientSide || !this.isPlayerDuel()
                || !this.getPhase().combat() || this.dying || this.isReviving()
                || this.farewell || this.leaving
                || !(this.level() instanceof ServerLevel server)) {
            return;
        }
        Player player = this.challenger == null ? null
                : server.getServer().getPlayerList().getPlayer(this.challenger);
        if (player == null || !player.isAlive()
                || !AngelRules.elytraPunished(player)
                || this.distanceTo(player) > 32.0D) {
            return;
        }
        this.elytraEggSaid = true;
        this.voiceNearbyForce(net.minecraft.network.chat.Component.translatable(
                "chat.maid_smart.angel.elytraEgg" + (1 + this.random.nextInt(2))), 60.0D);
    }

    /** R1579：收掉喂食时临时拿在手里的那一口。 */
    private void clearFeedHand() {
        if (this.feedHand == null) {
            return;
        }
        if (this.isUsingItem()) {
            this.stopUsingItem();
        }
        ItemStack held = this.getItemInHand(this.feedHand);
        // R1765：蛋糕没有 FOOD 成分，原来清不掉——蛋糕一并按喂食口收掉
        if (!held.isEmpty() && (held.has(net.minecraft.core.component.DataComponents.FOOD)
                || isCakeItem(held))) {
            this.setItemInHand(this.feedHand, ItemStack.EMPTY);
        }
        this.feedHand = null;
        this.feedHandUntil = 0;
        // R1774：收手立刻推一次状态包，客户端下一拍回主层。
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
    }

    /** R1555：物品注册路径 → 喂食分类（对齐 hatmod 的关键词表；bread 并进蔬粮档） */
    private static String foodCategory(String path) {
        if (path.isEmpty()) {
            return null;
        }
        if (hasAny(path, "rotten", "spider_eye", "pufferfish", "chorus", "poisonous", "suspicious")) {
            return "Strange";
        }
        if (hasAny(path, "cake", "cookie", "pie", "honey", "candy", "chocolate", "jam", "sugar")) {
            return "Sweet";
        }
        if (hasAny(path, "beef", "pork", "mutton", "chicken", "rabbit", "steak", "meat", "ham", "sausage")) {
            return "Meat";
        }
        if (hasAny(path, "cod", "salmon", "fish", "squid", "shrimp")) {
            return "Fish";
        }
        if (hasAny(path, "apple", "berry", "melon", "grape", "peach", "pear", "orange", "cherry", "fruit")) {
            return "Fruit";
        }
        if (hasAny(path, "bread", "bun", "noodle", "dumpling", "toast", "carrot", "potato", "beetroot",
                "kelp", "cabbage", "tomato", "onion", "mushroom", "wheat", "rice")) {
            return "Veggie";
        }
        return null;
    }

    /** R1555：路径关键词任一命中即 true */
    private static boolean hasAny(String path, String... words) {
        for (String word : words) {
            if (path.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /** R1409：可爱互动的巴掌——伤害闸门照旧归零，回应从"找错人"换成专属的一句；60 拍内不重复 */
    public void slapReaction(Player player) {
        if (player == null || this.level().isClientSide) {
            return;
        }
        if (this.getPhase().combat()) {
            return; // R1580：战斗期间同样不吭声
        }
        long now = this.level().getGameTime();
        Long last = this.lastSlapTick.get(player.getUUID());
        if (last != null && now - last < 60L) {
            return;
        }
        this.lastSlapTick.put(player.getUUID(), now);
        this.sayPool("chat.maid_smart.angel.palm", 3);
    }

    /** R1413：被玩家想摸头 / 抱抱——她只认 Khragg，而 Khragg 不在。一律拒绝，只回一句 */
    public void cuddleReaction() {
        if (this.level().isClientSide) {
            return;
        }
        this.sayPool("chat.maid_smart.angel.pat", 3);
    }

    /** R1409：可爱互动（maid_cute_activity）的"手掌"——那记能扇飞女仆的巴掌 */
    public static boolean isSlapItem(ResourceLocation id) {
        return id != null && "maid_cute_activity".equals(id.getNamespace())
                && "palm".equals(id.getPath());
    }

    /** R1807：主手是否拿着可爱互动的巴掌（0 态伤害被提前吃掉时也要能触发彩蛋）。 */
    private static boolean holdsSlapItem(Player player) {
        if (player == null) {
            return false;
        }
        ItemStack stack = player.getMainHandItem();
        return !stack.isEmpty() && isSlapItem(
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    /** R1409：原版蛋糕（整块，右键她时按"顶饱档"处理） */
    private static boolean isCakeItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && "minecraft".equals(id.getNamespace())
                && "cake".equals(id.getPath());
    }

    /** R1409：主手或副手拿着能吃的东西（战斗中递吃的给专属回应用） */
    private static boolean holdsEdible(Player player) {
        return player.getMainHandItem().has(net.minecraft.core.component.DataComponents.FOOD)
                || player.getOffhandItem().has(net.minecraft.core.component.DataComponents.FOOD);
    }

    /** 非战斗时递花：消耗 1 朵，给玩家 8 秒再生，30 秒一次 */
    private boolean tryOfferGift(Player player) {
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof net.minecraft.world.item.BlockItem blockItem)
                || !(blockItem.getBlock() instanceof net.minecraft.world.level.block.FlowerBlock)) {
            return false;
        }
        long now = this.level().getGameTime();
        Long last = this.lastGiftTick.get(player.getUUID());
        if (last != null && now - last < GIFT_COOLDOWN) {
            this.sayPool("chat.maid_smart.angel.giftWait", 2);
            return true;
        }
        stack.shrink(1);
        this.lastGiftTick.put(player.getUUID(), now);
        var effect = BuiltInRegistries.MOB_EFFECT.get(
                ResourceLocation.fromNamespaceAndPath("minecraft", "regeneration"));
        if (effect != null) {
            player.addEffect(new MobEffectInstance(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect),
                    160, 0, false, true));
        }
        this.sayPool("chat.maid_smart.angel.flower", 3);
        return true;
    }

    private static boolean isModItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && "maid_smart".equals(id.getNamespace());
    }

    // ---------------------------------------------------------------- 受击与终局

    /**
     * R1388：「打了我的人」只认**实伤害**。挂在 actuallyHurt（护甲 / 抗性算完之后）上，
     * 打空、被挡、免疫的都不记；真的掉了血才把来源记进威胁表。
     */
    @Override
    protected void actuallyHurt(DamageSource source, float amount) {
        this.noteExtremeExternalAttacker(source, amount);
        // R2084：5 秒硬防护（以及复活/开场/退场期）内拒绝外模直调 actuallyHurt。
        if (this.isCapGuarded()) {
            if (!this.level().isClientSide()) {
                Entity capCause = damageSourceCause(source);
                if (capCause != null && !(capCause instanceof net.minecraft.world.entity.player.Player)
                        && !isPlayerSide(capCause)) {
                    AngelGuard.noteAggressor(this, capCause);
                }
                if (!Float.isFinite(amount) || amount < 0.0F) {
                    AngelGuard.noteExternalCodeTamper(this, "capGuard=" + amount, capCause);
                } else {
                    AngelGuard.noteExternalTamper(this, "capGuard=" + amount, capCause);
                }
                this.reconcileVitalCore(false);
            }
            return;
        }
        if (!this.inHurtPipeline && (this.reviving || this.isIntro() || this.dying
                || this.farewell || this.leaving)) {
            if (!this.level().isClientSide()) {
                this.reconcileVitalCore(false);
            }
            return;
        }
        boolean externalCode = !this.inHurtPipeline && !this.inActuallyHurt
                && this.isExternalCodeAttack(source, amount);
        // R2087：外模直调 actuallyHurt 也先判自定义无敌帧（含代码级攻击），窗口内直接拒绝。
        if (!this.inHurtPipeline && !this.inActuallyHurt && this.getPhase().combat()
                && this.customHitIFrameTicks > 0 && (amount > 0.0F || externalCode)) {
            this.logCustomHitIFrameBlock(externalCode ? "codeAttack" : "hit");
            if (externalCode) {
                this.handleExternalCodeAttack(source, amount, "iframeCode=" + amount);
            }
            return;
        }
        // R2003：外部绕过 hurt 直调 actuallyHurt 的强力代码攻击：0 态回满，战斗态补回并反击。
        if (externalCode) {
            this.handleExternalCodeAttack(source, amount, "actuallyHurt=" + amount);
            return;
        }
        // R1830：0 态防御按「复活期」口径——外模绕过 hurt 直调 actuallyHurt 时也不掉血；
        // 来源是敌意单位就照常记仇并直接进第 1 段（否则会出现「被打了不还手」）。
        if (!this.getPhase().combat() && !this.reviving && !this.isIntro()
                && !this.dying && !this.farewell && !this.leaving) {
            Entity cause = damageSourceCause(source);
            if (cause instanceof LivingEntity attacker
                    && !(attacker instanceof net.minecraft.world.entity.player.Player)
                    && !isPlayerSide(attacker)
                    && !AngelHatmod.isSparedSource(attacker)) {
                this.markThreat(attacker);
                this.beginHostileBattle(attacker, "chat.maid_smart.angel.ambush", 1);
            }
            this.applyAngelCore(this.getMaxHealth());
            return;
        }
        // R2087：外模直调 actuallyHurt 的无敌帧判定已提前到代码攻击处理之前（见上）。
        AngelPhase phaseBefore = this.getPhase();
        float before = this.getHealth();
        // R1455：这里拿到的是护甲/抗性之后的伤害。先做动态限伤，再给最小伤害保底：
        // 只有「限伤前就 >=20」的伤害才吃 20 保底；本来就被防具压到 20 以下的照旧。
        float afterDefense = amount;
        // R1900：这一击是否触发单发限伤（默认 50）——hurt 入口已记录；直调 actuallyHurt 时补判
        boolean capHit = this.pendingCapHit;
        if (!this.creativeDuelAttacker(source)) {
            if (afterDefense > AngelRules.maxHitDamage()) {
                capHit = true;
            }
            amount = this.dynamicDamageReduction(amount);
        }
        if (afterDefense >= MIN_HIT_DAMAGE && amount < MIN_HIT_DAMAGE
                && this.getHealth() > MIN_HIT_DAMAGE) {
            amount = MIN_HIT_DAMAGE;
        }
        // R1780：把本次伤害源带到 setHealth 的非正数收口，图腾/换段/败北都能拿到击杀者，
        // 不再像旧致命分支那样跳过整条原版管线。
        if (capHit && amount > 0.0F) {
            this.pendingCapHit = true; // R1900：本次伤害事件按限伤命中处理，跳过禁疗/抑回
        }
        this.lethalHitSource = source;
        this.inActuallyHurt = true;
        try {
            super.actuallyHurt(source, amount);
        } finally {
            this.inActuallyHurt = false;
            this.lethalHitSource = null;
            if (!this.inHurtPipeline) {
                this.pendingCapHit = false;
            }
        }
        if (capHit && amount > 0.0F) {
            this.onDamageCapTriggered(source);
        }
        // R1884：和 hurt-diag 配对打一行「结算后」——一眼看出这一击到底掉了多少血、
        // 以及当时是不是举着盾（实机排查「创造玩家打不动」用）。
        if (this.isPlayerDuel() && this.lastDamageLogTick == this.tickCount) {
            com.maidsmart.tool.PromaidLog.log("天使", "hurt-out phase=" + this.getPhase().index()
                    + " before=" + before + " amount=" + amount
                    + " hp=" + this.getHealth()
                    + " use=" + this.isUsingItem()
                    + " shield=" + (this.getUseItem().getItem()
                    instanceof net.minecraft.world.item.ShieldItem));
        }
        // R2087：命中结算后进入自定义受击无敌帧（6 拍 = 0.3 秒），原版无敌字段清零；
        // 统一走 armCustomHitIFrame 以便记录触发日志。
        if (amount > 0.0F && (this.getPhase().combat() || phaseBefore.combat())) {
            this.armCustomHitIFrame("hit");
            this.invulnerableTime = 0;
        }
        if (this.getHealth() < before) {
            Entity attacker = damageSourceCause(source);
            this.markThreat(attacker);
            // R1394：挨打当场把目标锁回打她的人（不看视线、不等 0.5 秒扫描节流）
            if (this.getPhase().combat() && this.battleOrigin != 0
                    && !this.duelAttackPaused()
                    && attacker instanceof LivingEntity living
                    && AngelTargeting.hostile(this, living)
                    && this.getTarget() != living) {
                AngelTargeting.hurry(this);
                AngelTargeting.write(this, living);
            }
        }
    }

    /**
     * R1408：雪球 / 鸡蛋——雪球对非烈焰人固定 0 伤害，鸡蛋同样只当"玩闹"。
     * 它们不该被当成"有人动手"：既不开战，也不进威胁表，连击退/受击音效都不给。
     */
    private static boolean isHarmlessThrow(DamageSource source) {
        Entity direct = source == null ? null : source.getDirectEntity();
        return direct instanceof net.minecraft.world.entity.projectile.Snowball
                || direct instanceof net.minecraft.world.entity.projectile.ThrownEgg;
    }

    /**
     * R1727：她永久免疫坠落伤害——不再靠「缓降」托住自己（缓降会把姿势卡在悬空 / 游泳）。
     * 空中结束战斗就正常落下去，落地不掉血。
     */
    @Override
    public boolean causeFallDamage(float fallDistance, float damageMultiplier,
                                   DamageSource source) {
        return false;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (AngelRules.SILENT) {
            return false;
        }
        this.noteExtremeExternalAttacker(source, amount);
        // R2084：单发限伤触发后的 5 秒硬防护——任何来源的直接/事件伤害一律拒绝。
        if (this.isCapGuarded()) {
            return false;
        }
        // R1727：摔落免伤——与 1.20.1 同一口径（causeFallDamage 之外再兜一层直接 hurt）
        if (source != null && "fall".equals(source.getMsgId())) {
            this.resetFallDistance();
            return false;
        }
        // R1753：鞘翅撞墙（fly_into_wall）同口径免疫——第 4 段俯冲未命中撞墙这一下
        // 不属于坠落伤害，旧版照样结算，满血也会被自己的俯冲速度撞死。
        // R1803：伤害类型的 message_id 两版都是 camelCase「flyIntoWall」，旧写法 snake_case 从未命中
        if (source != null && "flyIntoWall".equals(source.getMsgId())) {
            this.resetFallDistance();
            return false;
        }
        // R1974：酒狐铅毒等外模无来源慢性伤害/处决伤害直接拒绝。
        if (AngelExternalGuard.blocksExternalPoisonDamage(this, source, amount)) {
            this.armCustomHitIFrame("externalPoison");
            return false;
        }
        if (this.level().isClientSide || this.reviving || this.isIntro() || this.dying
                || this.farewell || this.leaving) {
            return false;
        }
        boolean externalCode = this.isExternalCodeAttack(source, amount);
        // R2087：自定义无敌帧放宽到代码级攻击与任意战斗态伤害尝试；窗口内一律拒绝，
        // 代码级攻击仍补记反射以便窗口结束后反击。
        if (this.getPhase().combat() && this.customHitIFrameTicks > 0
                && (amount > 0.0F || externalCode)) {
            this.logCustomHitIFrameBlock(externalCode ? "codeAttack" : "hit");
            if (externalCode) {
                this.handleExternalCodeAttack(source, amount, "iframeCode=" + amount);
            }
            return false;
        }
        // R2003：非玩家强力代码攻击（极端数值/近期外部改写后的攻击）直接无视/补回并反击。
        if (externalCode) {
            this.handleExternalCodeAttack(source, amount, "hurt=" + amount);
            return false;
        }
        if (AngelRules.isLethalExecutionSource(source)) {
            this.armCustomHitIFrame("lethalExecution");
            return false;
        }
        // R1822：切磋里无敌单位打她——在 hurt 入口直接拒绝，先于任何事件补回/取消复位链
        if (AngelRules.invincibleDuelSource(this, source)) {
            if (this.tickCount - this.lastInvincibleBlockLogTick >= 40) {
                this.lastInvincibleBlockLogTick = this.tickCount;
                Entity blocked = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
                com.maidsmart.tool.PromaidLog.log("切磋机制",
                        "无敌来源伤害已归零 cause="
                                + (blocked == null ? "null" : blocked.getName().getString())
                                + " direct=" + (source.getDirectEntity() == null
                                ? "null" : source.getDirectEntity().getName().getString()));
            }
            return false;
        }
        // R2087：无敌帧判定已提前到代码攻击处理之前（见上）。
        // R1619：神明加护——神谕窗前 1200 拍完全无敌，之后受击后 30 拍短无敌挡连击。
        // R1408：雪球 / 鸡蛋这种**零伤害**的玩闹投掷物，不接、不记仇、更不当作开战信号。
        // 女仆打雪仗时雪球误中她，旧版会走「未知生物动手 = 非玩家链路开战」，
        // 随手把那位女仆记进威胁表——一场雪仗最后变成她追着把人家打死。
        if (amount <= 0.0F && isHarmlessThrow(source)) {
            return false;
        }
        // R1621：0 段完全不接雷电（弧光十字的雷暴来源）——原版雷电伤害没有直系实体，
        // 旧判据靠 LightningBolt 永远对不上。开战后照常结算，雷电可以正常锁她。
        Entity boltDirect = source.getDirectEntity();
        String boltType = source.getMsgId();
        if (this.getPhase().index() == 0
                && (boltDirect instanceof net.minecraft.world.entity.LightningBolt
                        || "lightning_bolt".equals(boltType)
                        || boltType.contains("lightning"))) {
            if (this.tickCount % 40 == 0) {
                com.maidsmart.tool.PromaidLog.log("弧光", "0 段忽略雷电 类型=" + boltType
                        + " 直系=" + (boltDirect == null ? "无"
                                : boltDirect.getClass().getSimpleName()));
            }
            return false;
        }
        // R1507：枪械伤害第一结算——枪械外模 实体来源（子弹/榴弹）先扣 80%，
        // 再走致命判定、护甲、动态限伤等后续流程；受击诊断里看到的就是结算后的值
        if (AngelRules.isGunDamage(source)) {
            amount *= AngelTuning.gunDamageTake();
        }
        // 这一记伤害算谁头上：玩家本人/玩家阵营优先，其余优先造成者再退回直接实体
        Entity cause = damageSourceCause(source);
        // R1389：只认**玩家本人**免伤。有主的单位（反叛女仆 / 被策反的宠物 / 召唤物）
        // 打她一律照常掉血——它们已经不是在「帮玩家站场」，而是实打实打她的人。
        boolean byPlayer = cause instanceof Player;
        Player sourcePlayer = playerDamageSource(source);
        if (sourcePlayer != null) {
            this.notePlayerAttackContext(sourcePlayer);
        }
        if (cause != null && !byPlayer && !isPlayerSide(cause)) {
            AngelGuard.noteAggressor(this, cause);
        }
        // R1883：创造玩家切磋测试——入口留一行，方便分辨「没进 hurt」与「进来后被后续闸吃掉」。
        if (byPlayer && cause instanceof Player creative && creative.isCreative()
                && this.isPlayerDuel()
                && this.tickCount - this.lastCreativeDuelLogTick >= 40) {
            this.lastCreativeDuelLogTick = this.tickCount;
            com.maidsmart.tool.PromaidLog.log("创造切磋",
                    "创造玩家伤害进入 hurt phase=" + this.getPhase().index()
                            + " amount=" + amount);
        }
        // R1697：女仆饰品超过 7 件——她挨这名女仆的伤害每多一件少 10%，最多完全免疫
        if (cause instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid messy
                && AngelRules.duelProtectionFor(this) && isPlayerSide(messy)) {
            amount *= AngelRules.maidDealtKeep(messy);
            if (amount <= 0.0F) {
                return false;
            }
        }
        // R1435：受击诊断——限伤/枪械免伤复测时，这一行能看出伤害到底有没有进来（10 拍限频）
        if (amount > 0.0F && this.lastDamageLogTick + 10 <= this.tickCount) {
            this.lastDamageLogTick = this.tickCount;
            com.maidsmart.tool.PromaidLog.log("天使", "hurt-diag phase=" + this.getPhase().index()
                    + " amount=" + amount + " byPlayer=" + byPlayer
                    + " cause=" + (source.getEntity() == null ? "null" : source.getEntity().getName().getString())
                    + " direct=" + (source.getDirectEntity() == null ? "null"
                    : source.getDirectEntity().getName().getString())
                    + " hp=" + this.getHealth()
                    + " use=" + this.isUsingItem()
                    + " shield=" + (this.getUseItem().getItem()
                    instanceof net.minecraft.world.item.ShieldItem));
        }

        if (!this.getPhase().combat()) {
            // R1692：0 态对玩家阵营绝对保护——玩家本人与玩家名下的女仆/宠物/召唤物
            // 打她不掉血、不记仇、不开战；哪怕这一下在数值上致命，也只把血回满。
            if (byPlayer || isPlayerSide(cause)) {
                // R1807：0 态这一下如果是可爱互动的巴掌，先把专属台词说出来再吃掉伤害
                if (cause instanceof Player attacker && holdsSlapItem(attacker)) {
                    this.slapReaction(attacker);
                }
                this.cancelPlayerSideDamage(cause);
                this.applyAngelCore(this.getMaxHealth());
                return false;
            }
            if (this.combatCooldown > 0) {
                return false;
            }
            // 未知生物动手 = 非玩家链路开战：**没有前摇**，直接第 1 段；这一下当作开战信号吃掉
            if (cause instanceof LivingEntity attacker) {
                // R1383：Teto 打她不算开战——她只会"咦"一声，这一下也不吃
                if (AngelHatmod.isTeto(attacker)) {
                    if (this.tickCount - this.tetoTalkAt >= 60) {
                        this.tetoTalkAt = this.tickCount;
                        this.sayPool("chat.maid_smart.angel.teto", 3);
                    }
                    return false;
                }
                // R1384：Khragg 的虚影动了手也不算开战——那是她主人的影子，她不还手
                if (AngelHatmod.isKhragg(attacker)) {
                    if (this.tickCount - this.khraggTalkAt >= 600) {
                        this.khraggTalkAt = this.tickCount;
                        this.sayPool("chat.maid_smart.angel.khragg", 1);
                    }
                    return false;
                }
                // R1693：永不索敌表（星之魔女 / 唐嘉琪 / Teto / Khragg，含其投射物）
                // 打她也不还手、不进战、不出声。
                if (AngelHatmod.isSparedSource(attacker)) {
                    return false;
                }
                // R1389：开战这一下被「吃掉」不会掉血，但这一位就是敌人——先记进威胁表，
                // 否则她锁着的是一个 canAttack 不认的 女仆基类 / 有主单位，又是站着挨打
                this.markThreat(attacker);
                // R1830：0 态开战这一下按「复活期防御」处理——照常进第 1 段并反击，
                // 但这一下不掉血；此后的战斗段再按正常减伤结算。
                this.beginHostileBattle(attacker, "chat.maid_smart.angel.ambush", 1);
                this.applyAngelCore(this.getMaxHealth());
                return false;
            }
            // 环境伤害（火 / 岩浆 / 摔落）在 0 态无效，也不进入战斗
            // R1419：无来源的致命伤害硬打 0 态——她不再站着挨打，留下一句就走
            if (amount >= this.getHealth()) {
                this.forcedLeave();
                return true;
            }
            return false;
        }

        // 战斗态：非玩家触发的作战里，玩家本人依旧打不到她（伤害事件直接取消）
        if (this.battleOrigin != 0 && byPlayer) {
            this.cancelPlayerSideDamage(cause);
            return false;
        }

        // R1789：旧第 9 段玩家翻倍退役；只有被风灵击落/压制时玩家伤害 ×1.5
        if (this.battleOrigin == 0 && byPlayer && !this.unityDrainHit
                && this.isWindOrbStunned()) {
            amount *= 1.5F;
        }
        if (AngelRules.isLethalWeaponSource(source)) {
            amount = Math.min(amount, 1.0F);
        }
        // R1839/R2014：1.21.1 的 TLM actuallyHurt 会重新读取 DamageContainer 的原始伤害，
        // 我们在 actuallyHurt 里的动态限伤会被它整个绕开（实机：寰宇支配之剑右击
        // 10000 直写进容器）。在 hurt 入口先把单发压到 50，让容器一开始就是
        // 限伤后的值；法术伤害同口径，不再豁免（动态减伤也照常计算）。
        this.pendingCapHit = false;
        float cap = AngelRules.maxHitDamage();
        if (amount > cap) {
            // R1900：超过单发上限被削 → 本次命中按限伤命中处理（免禁疗 + 抗性/拉回）
            this.pendingCapHit = true;
        }
        amount = Math.min(amount, cap);

        // R1438：连发武器动态减伤 + 单发上限——R1455 改到 actuallyHurt 里做（见 actuallyHurt），
        // 这样能拿到「护甲/抗性之后」的数值，给最小伤害保底。
        // R1388：非玩家触发的这一场只按「30 秒无目标」结束——挨打本身不续命（真有敌人时
        // 威胁表会把她重新变成目标，计时自然续上）
        if (this.battleOrigin == 0) {
            this.lastCombatTick = this.tickCount;
        }
        // R1780：致命判定不再用「护甲前的 raw 伤害 >= 当前血量」——那会在 50 血挨 60 raw 时
        // 直接吃图腾并把她压到 1 血，护甲/附魔/吸收/动态限伤/伤害事件/饰品全都没算。
        // 现在一律走 super.hurt：原版管线真的把血打到 0，才由 setHealth 收口到图腾/换段/败北。
        // R1486：高频伤害霸体——霸体窗口内照常掉血，但不重置受击姿势/硬直
        boolean poseOk = this.tickCount - this.lastHurtPoseTick >= HURT_POSE_TICKS;
        if (poseOk) {
            this.lastHurtPoseTick = this.tickCount;
        }
        boolean hurt;
        this.inHurtPipeline = true;
        try {
            // R2035：自定义无敌帧接管受击间隔，先清掉原版无敌字段避免它拦截 0.3 秒后的下一击。
            this.invulnerableTime = 0;
            hurt = super.hurt(source, amount);
        } finally {
            this.inHurtPipeline = false;
            this.pendingCapHit = false;
        }
        if (hurt && !poseOk) {
            this.hurtTime = 0;
            this.hurtDuration = 0;
        }
        if (hurt) {
            // R2035：原版 hurt 返回后会写回 20 拍无敌；清空，只保留自定义 6 拍无敌帧。
            this.invulnerableTime = 0;
        }
        return hurt;
    }

    /** R1486：客户端同步的受击姿势也走同一霸体窗口——连发命中不会每发都切 attacked。 */
    @Override
    public void handleEntityEvent(byte id) {
        if (id == 2 && this.level().isClientSide) {
            if (this.tickCount - this.lastHurtPoseTick < HURT_POSE_TICKS) {
                return;
            }
            this.lastHurtPoseTick = this.tickCount;
        }
        super.handleEntityEvent(id);
    }

    /**
     * R1438：动态减伤（参考限伤 Boss式「越打越硬」）。
     * <p>最近 60 拍内每多挨一下叠 15% 减伤（上限 99%，R1803 由 8%/70% 加强）；单发先压到 50（R1722）。
     * 结果：连发枪械从第 2 发起明显衰减，低频高伤（狙击/爆炸）也吃不穿一整段。
     * R2014：法术伤害与物理伤害同口径，不再豁免动态减伤。
     */
    private float dynamicDamageReduction(float amount) {
        try {
            long now = this.tickCount;
            while (!this.recentDamage.isEmpty()
                    && now - this.recentDamage.peekFirst()[0] > AngelTuning.dynamicReductionWindowTicks()) {
                this.recentDamage.pollFirst();
            }
            int hits = this.recentDamage.size();
            float dr = Math.min(AngelTuning.dynamicReductionMax(),
                    hits * AngelTuning.dynamicReductionPerHit());
            float singleCap = AngelRules.maxHitDamage();
            float reduced = Math.min(amount, singleCap) * (1.0F - dr);
            this.recentDamage.addLast(new long[]{now, Math.round(amount * 1000.0F)});
            if (this.recentDamage.size() > 64) {
                this.recentDamage.pollFirst();
            }
            return Math.max(AngelTuning.dynamicReductionMinDamage(), reduced);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelRules", ignored);
            return amount;
        }
    }

    /**
     * R1418：致命结算只写一处——图腾 → 换段 → 终局。
     * <p>正常伤害走 {@link #hurt(DamageSource, float)}；但「寰宇支配之剑」这类武器与部分
     * 模组的处决技会**绕过 hurt**，直接 {@code setHealth(getHealth() - 伤害)} 或直接 {@code die()}。
     * 这些路径不经过致命一击分支，旧版会把人一次抹掉，图腾与换段都来不及走。
     */
    private void resolveLethal(DamageSource source) {
        this.externalZeroPending = false;
        // R2084：5 秒硬防护窗口内任何致命收口都不推进。
        if (this.isCapGuarded()) {
            return;
        }
        // R1421：复活/退场/终局期间再来一次「致命」不能继续推段——永爱之刃这类
        // 连续 remove / 写血会把 2~9 段台词一口气全推出来。
        if (this.isReviving() || this.dying || this.farewell || this.leaving) {
            return;
        }
        // R1791：殉道坛天使在非切磋场次没有真正的致命/逃逸——直接回原位
        if (this.isAltarAnchored() && !this.isAltarDuelFlow()) {
            this.resetToIdle();
            return;
        }
        // R1780：外模常见「先 setHealth(0) 再 die()」或 hurt + remove；同一拍只结算一次，
        // 否则图腾刚顶掉一条命，第二个入口又把她判进换段/败北，看起来就像图腾没生效。
        if (this.lastLethalResolveTick == this.tickCount) {
            return;
        }
        this.lastLethalResolveTick = this.tickCount;
        if (this.getPhase().index() >= 2 && this.totems > 0) {
            this.consumeTotem();
        } else if (this.getPhase().index() >= AngelRules.LAST_PHASE) {
            this.defeat(source);
        } else {
            this.beginRevive();
        }
    }

    /** R2003：服务端返回权柄血量；客户端只信同步值。 */
    @Override
    public float getHealth() {
        if (this.level() != null && !this.level().isClientSide()) {
            AngelGuard.scrubExternalHealthOffset(this);
            float effective = AngelGuard.serverVital(this.getId(), this.getUUID());
            if (!Float.isNaN(effective)) {
                return effective;
            }
            float max = Math.max(1.0F, this.getMaxHealth());
            float raw = AngelGuard.readRawHealth(this);
            if (Float.isNaN(raw)) {
                // R2007：同步血量项被摘掉时不再调用 super（会空指针），用权柄血/上限兜底。
                float core = AngelGuard.coreHealth(this);
                raw = (Float.isFinite(core) && core > 0.0F) ? Math.min(core, max) : max;
            }
            float seed = (!Float.isFinite(raw) || raw <= 0.0F) ? max : Math.min(raw, max);
            AngelGuard.seedServerVital(this.getId(), this.getUUID(), seed);
            return seed;
        }
        float clientRaw = AngelGuard.readRawHealth(this);
        // R2095：客户端血量读取不得调用 isDying()/isFarewell()——外部按方法名注入的
        // 核改会把这两个方法接回 getHealth，形成 getHealth↔isDying 无限递归；直接读同步演出态。
        boolean playingDying = AngelStateNetworking.showPlaying(this.getId(),
                AngelStateNetworking.STATE_DYING,
                AngelStateNetworking.SHOW_DYING_MAX_MS);
        boolean playingFarewell = AngelStateNetworking.showPlaying(this.getId(),
                AngelStateNetworking.STATE_FAREWELL,
                AngelStateNetworking.SHOW_FAREWELL_MAX_MS);
        if (Float.isFinite(clientRaw) && clientRaw > 0.0F
                && !playingDying && !playingFarewell) {
            return clientRaw;
        }
        return super.getHealth();
    }

    /**
     * R2035：自定义血量口径的生死判定——受保护且权柄血量 > 0 时，不受外部改写后的
     * 原版血量/死亡字段影响，按存活处理。
     */
    @Override
    public boolean isDeadOrDying() {
        if (this.guardedCustomAlive()) {
            return false;
        }
        return super.isDeadOrDying();
    }

    @Override
    public boolean isAlive() {
        if (this.guardedCustomAlive()) {
            return true;
        }
        return super.isAlive();
    }

    private boolean guardedCustomAlive() {
        if (this.level() == null || this.level().isClientSide() || !AngelGuard.isProtected(this)) {
            return false;
        }
        float core = AngelGuard.coreHealth(this);
        if (!Float.isFinite(core)) {
            core = AngelGuard.serverVital(this.getId(), this.getUUID());
        }
        return Float.isFinite(core) && core > 0.0F;
    }

    /** R2002/R2003：受控内部写血——直接写同步血量并同步权柄，供混入器识别内部来源。 */
    private void writeAngelCoreRaw(float health) {
        if (!Float.isFinite(health)) {
            return;
        }
        float max = Math.max(1.0F, this.getMaxHealth());
        health = Math.max(0.0F, Math.min(health, max));
        if (this.level() != null && !this.level().isClientSide()) {
            AngelGuard.setVital(this, health);
        }
        AngelGuard.beginInternalHealth();
        try {
            boolean ready = AngelGuard.ensureHealthData(this, health);
            if (ready) {
                super.setHealth(health);
                if (this.level() != null && !this.level().isClientSide()) {
                    float raw = AngelGuard.readRawHealth(this);
                    if (!Float.isFinite(raw) || Math.abs(raw - health) > 0.001F) {
                        AngelGuard.writeRawHealth(this, health);
                    }
                }
            }
        } finally {
            AngelGuard.endInternalHealth();
        }
    }

    /** R2002/R2003：本模组内部写血入口（阶段/复活/图腾/自愈/上限修正），绕开外部写血防火墙。 */
    void applyAngelCore(float health) {
        if (Float.isNaN(health)) {
            return;
        }
        AngelGuard.beginInternalHealth();
        try {
            this.setHealth(health);
        } finally {
            AngelGuard.endInternalHealth();
        }
    }

    /** R2003：把权柄表与同步血量/死亡字段拉回一致；返回是否发现并修复了外部改写。 */
    private boolean reconcileVitalCore() {
        return this.reconcileVitalCore(true);
    }

    /**
     * R2006：repairOnly=true 用于外部字节码改写过的 setHealth/hurt 调用栈内部，
     * 只修复权柄/原始血量/死亡字段，绝不校准返回偏移（此时外部注入的偏移可能被其自身临时归零，
     * 校准会把补偿算错并逐次累积）；完整校准只在每拍开头/自愈等安全调用点执行。
     */
    private boolean reconcileVitalCore(boolean calibrateBias) {
        if (this.level() == null || this.level().isClientSide()) {
            return false;
        }
        if (this.isRestoreRemoved() || this.isSelfRemoving()
                || this.guardDyingFlag() || this.guardFarewellFlag() || this.guardLeavingFlag()) {
            return false;
        }
        boolean tampered = false;
        float max = Math.max(1.0F, this.getMaxHealth());
        float raw = AngelGuard.readRawHealth(this);
        float core = AngelGuard.coreHealth(this);
        if (Float.isNaN(core) || !Float.isFinite(core) || core <= 0.0F) {
            if (!this.getPhase().combat() || !Float.isFinite(raw) || raw <= 0.0F) {
                core = max;
            } else {
                core = Math.min(max, raw);
            }
            AngelGuard.setVital(this, core);
        }
        if (!this.getPhase().combat() && !this.reviving) {
            if (core != max) {
                core = max;
                AngelGuard.setVital(this, core);
                tampered = true;
            }
        }
        if (core > max) {
            core = max;
            AngelGuard.setVital(this, core);
            tampered = true;
        }
        if (!Float.isFinite(raw) || Math.abs(raw - core) > 0.001F) {
            if (!Float.isFinite(raw)) {
                this.recordCodeAttackReflection(null, null, -1.0F);
            } else if (raw < core - 0.001F) {
                this.recordCodeAttackReflection(null, null, core - raw);
            }
            if (Float.isFinite(raw) && raw > core + 0.001F) {
                AngelGuard.notePassiveTamper(this, "raw=" + raw + " core=" + core);
            } else {
                if (!Float.isFinite(raw) || raw <= 0.0F) {
                    AngelGuard.noteExternalCodeTamper(this, "raw=" + raw + " core=" + core, null);
                } else {
                    AngelGuard.noteExternalTamper(this, "raw=" + raw + " core=" + core, null);
                }
                this.armCustomHitIFrame("vitalRaw");
            }
            this.writeAngelCoreRaw(core);
            tampered = true;
        }
        if (calibrateBias) {
            // R2006：外部返回值偏移优先定位并归零同步偏移字段；识别不了再用线性补偿兜底并立刻验证。
            float reported = this.getHealth();
            if (!Float.isFinite(reported) && AngelGuard.sanitizeNonFiniteSyncedData(this)) {
                this.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalCodeTamper(this, "syncedNonFinite", null);
                this.armCustomHitIFrame("vitalSynced");
                tampered = true;
                reported = this.getHealth();
            }
            float beforeBias = AngelGuard.returnBias(this);
            if (Float.isFinite(reported)) {
                float offset = reported - core - beforeBias;
                if (Math.abs(offset) > 0.001F) {
                    if (AngelGuard.clearExternalSyncedDelta(this, offset)) {
                        this.recordCodeAttackReflection(null, null, Math.max(0.0F, Math.abs(offset)));
                        if (offset >= 0.0F) {
                            AngelGuard.notePassiveTamper(this,
                                    "healthOffset=" + offset + " core=" + core);
                        } else {
                            AngelGuard.noteExternalTamper(this,
                                    "healthOffset=" + offset + " core=" + core, null);
                            this.armCustomHitIFrame("vitalOffset");
                        }
                        float verified = this.getHealth();
                        float currentBias = AngelGuard.returnBias(this);
                        if (!Float.isFinite(verified) || Math.abs(verified - core) > 0.01F) {
                            float candidate = currentBias + (core - verified);
                            if (Float.isFinite(candidate) && Math.abs(candidate) <= 1.0E6F) {
                                AngelGuard.setReturnBias(this, candidate);
                                float check = this.getHealth();
                                if (!Float.isFinite(check) || Math.abs(check - core) > 0.01F) {
                                    AngelGuard.setReturnBias(this, currentBias);
                                }
                            }
                        }
                        tampered = true;
                    } else {
                        float candidate = beforeBias + (core - reported);
                        if (Float.isFinite(candidate) && Math.abs(candidate) <= 1.0E6F) {
                            AngelGuard.setReturnBias(this, candidate);
                            float verified = this.getHealth();
                            if (!Float.isFinite(verified) || Math.abs(verified - core) > 0.01F) {
                                AngelGuard.setReturnBias(this, beforeBias);
                            }
                        }
                        if (reported >= core) {
                            AngelGuard.notePassiveTamper(this,
                                    "reported=" + reported + " core=" + core);
                        } else {
                            AngelGuard.noteExternalTamper(this,
                                    "reported=" + reported + " core=" + core, null);
                            this.armCustomHitIFrame("vitalReported");
                        }
                        tampered = true;
                    }
                } else if (Math.abs(beforeBias) > 0.001F) {
                    AngelGuard.setReturnBias(this, 0.0F);
                    float verified = this.getHealth();
                    if (!Float.isFinite(verified) || Math.abs(verified - core) > 0.01F) {
                        float candidate = core - verified;
                        if (Float.isFinite(candidate) && Math.abs(candidate) <= 1.0E6F) {
                            AngelGuard.setReturnBias(this, candidate);
                        } else {
                            AngelGuard.setReturnBias(this, beforeBias);
                        }
                    }
                }
            } else {
                AngelGuard.noteExternalTamper(this, "reported=" + reported + " core=" + core, null);
                this.armCustomHitIFrame("vitalReported");
                tampered = true;
            }
        }
        if (this.dead || this.deathTime > 0
                || this.getPose() == net.minecraft.world.entity.Pose.DYING) {
            this.dead = false;
            this.deathTime = 0;
            if (this.getPose() == net.minecraft.world.entity.Pose.DYING) {
                this.setPose(net.minecraft.world.entity.Pose.STANDING);
            }
            this.recordCodeAttackReflection(null, null, -1.0F);
            AngelGuard.noteExternalRemovalTamper(this, "deadFields");
            this.armCustomHitIFrame("deadFields");
            tampered = true;
        }
        if (tampered) {
            this.lastHealth = core;
            this.lastHealthSet = true;
        }
        return tampered;
    }

    /**
     * R2022：记录玩家正在左键攻击她——某些神器绕过 hurt 直接 setHealth / 写同步血量，
     * 没有 DamageSource 可判玩家；由 AttackEntityEvent 在同一拍留下上下文。
     */
    public void notePlayerAttackContext(Player player) {
        if (player == null || this.level() == null || this.level().isClientSide()) {
            return;
        }
        this.recentPlayerAttackId = player.getUUID();
        this.recentPlayerAttackTick = this.tickCount;
    }

    private boolean hasRecentPlayerAttackContext() {
        if (this.recentPlayerAttackId == null || this.level() == null
                || this.level().isClientSide()) {
            return false;
        }
        int age = this.tickCount - this.recentPlayerAttackTick;
        if (age != 0) {
            this.recentPlayerAttackId = null;
            return false;
        }
        return true;
    }

    /**
     * R2022：玩家神器绕过 hurt 直接写血时按玩家路径收口——0 态触发特殊离场（逃跑），
     * 战斗态走图腾 / 换段 / 败北结算。处理后清掉上下文，避免同拍后续写血重复触发。
     */
    public boolean handlePlayerArtifactLethalWrite() {
        // R2084：5 秒硬防护窗口内连玩家神器直写血也按无效处理。
        if (this.isCapGuarded()) {
            return true;
        }
        if (this.level() == null || this.level().isClientSide()
                || !AngelGuard.isProtected(this) || !this.hasRecentPlayerAttackContext()) {
            return false;
        }
        UUID attackerId = this.recentPlayerAttackId;
        this.recentPlayerAttackId = null;
        this.recentPlayerAttackTick = -1;
        Player attacker = this.level() instanceof ServerLevel server
                && attackerId != null && server.getEntity(attackerId) instanceof Player player
                ? player : null;
        boolean combat = this.getPhase().combat();
        com.maidsmart.tool.PromaidLog.log("天使", "玩家神器直写血→"
                + (combat ? "战斗致命结算" : "0态强制离场")
                + " phase=" + this.getPhase().index()
                + (attacker == null ? "" : " player=" + attacker.getScoreboardName()));
        if (!combat) {
            this.forcedLeave();
            return true;
        }
        DamageSource source = attacker == null
                ? null : attacker.damageSources().playerAttack(attacker);
        this.resolveLethal(source);
        return true;
    }

    /** R2004：登记一次外部代码攻击的反射载荷（来源可空；amount<=0 或非有限表示致死类攻击）。 */
    public void recordCodeAttackReflection(Entity attacker, DamageSource source, float amount) {
        if (attacker != null && !(attacker instanceof Player) && !isPlayerSide(attacker)) {
            AngelGuard.noteAggressor(this, attacker);
        }
        float normalized = (!Float.isFinite(amount) || amount <= 0.0F) ? -1.0F : amount;
        if (this.codeReflectAmount == 0.0F) {
            this.codeReflectAmount = normalized;
            this.codeReflectSource = source;
        } else if (this.codeReflectAmount > 0.0F) {
            if (normalized < 0.0F || normalized > this.codeReflectAmount) {
                this.codeReflectAmount = normalized;
                if (source != null) {
                    this.codeReflectSource = source;
                }
            }
        } else if (this.codeReflectSource == null && source != null) {
            this.codeReflectSource = source;
        }
    }

    /** R2004：清空待反射载荷。 */
    public void clearCodeAttackReflection() {
        this.codeReflectSource = null;
        this.codeReflectAmount = 0.0F;
    }

    /** R2109：记录非玩家极端致死攻击者（≥1e9），仅作后续恶意写血/列表清理的归因线索。 */
    private void noteExtremeExternalAttacker(DamageSource source, float amount) {
        if (this.level() == null || this.level().isClientSide()) {
            return;
        }
        if (amount < AngelGuard.EXTREME_LETHAL_DAMAGE) {
            return;
        }
        Entity cause = damageSourceCause(source);
        if (cause != null && !(cause instanceof Player) && !isPlayerSide(cause)) {
            AngelGuard.noteExtremeAggressor(this, cause);
        }
    }

    /** R2003/R2004：外部强力代码攻击判据（极端数值、非有限值或近期外部改写后的攻击）。 */
    private boolean isExternalCodeAttack(DamageSource source, float amount) {
        if (this.level() == null || this.level().isClientSide()) {
            return false;
        }
        Entity cause = damageSourceCause(source);
        if (cause instanceof Player || isPlayerSide(cause)) {
            return false;
        }
        // R2105：只把非有限/负数当代码攻击；普通高额有限伤害（如 Boss 的 2.147e9）不再自动反击。
        return !Float.isFinite(amount) || amount < 0.0F;
    }

    /** R2003/R2004：外部代码攻击处理：0 态回满；战斗态补回权柄并按原伤害/致死量原路反射。 */
    private void handleExternalCodeAttack(DamageSource source, float amount, String what) {
        Entity cause = damageSourceCause(source);
        if (cause != null && !(cause instanceof Player) && !isPlayerSide(cause)) {
            AngelGuard.noteAggressor(this, cause);
        }
        this.recordCodeAttackReflection(cause, source, amount);
        AngelGuard.noteExternalCodeTamper(this, what, cause);
        this.armCustomHitIFrame("codeAttack");
        this.reconcileVitalCore(false);
        if (this.getPhase().combat() && this.level() instanceof ServerLevel server) {
            this.processExternalRetaliation(server);
        }
    }

    /**
     * R2108：仅处理真正的代码级攻击（非有限/负伤害、致死级外部写血）；普通有限 Boss 攻击、
     * 传送/位置/移除等被动拦截只清 pending，不自动处决。命中后把记录的攻击者交给
     * AngelSpellSchool.retaliateCodeAttack，由 AngelPunishment 清血库、强删实体并清理引用目标的静态宿主。
     */
    public void processExternalRetaliation(ServerLevel server) {
        boolean pending = AngelGuard.hasPendingRetaliation(this);
        boolean codeAttack = pending && AngelGuard.hasPendingCodeAttack(this);
        String reason = codeAttack ? AngelGuard.codeAttackReason(this) : null;
        UUID attackerId = codeAttack ? AngelGuard.takePendingRetaliation(this) : null;
        AngelGuard.clearPendingRetaliation(this);
        this.clearCodeAttackReflection();
        if (!codeAttack) {
            return;
        }
        if (!this.getPhase().combat() || server == null || this.level() != server) {
            com.maidsmart.tool.PromaidLog.log("天使反击", "忽略：非战斗态或维度不符 原因=" + reason);
            return;
        }
        LivingEntity target = null;
        boolean fallback = false;
        if (attackerId != null) {
            Entity found = server.getEntity(attackerId);
            if (found instanceof LivingEntity lv && this.isValidRetaliationTarget(lv)) {
                target = lv;
            }
        }
        if (target == null) {
            // R2112：恶意副作用没有直接攻击者时，依次回退最近伤害来源、当前目标、64 格内敌对单位。
            fallback = true;
            LivingEntity last = this.getLastHurtByMob();
            if (this.isValidRetaliationTarget(last)) {
                target = last;
            } else {
                LivingEntity current = this.getTarget();
                if (this.isValidRetaliationTarget(current)) {
                    target = current;
                } else {
                    target = this.findNearbyExternalAggressor(server);
                }
            }
        }
        if (target == null) {
            com.maidsmart.tool.PromaidLog.log("天使反击", "忽略：无有效攻击者 原因=" + reason);
            return;
        }
        UUID claimId = target.getUUID();
        if (!AngelGuard.claimRetaliation(this, claimId)) {
            return;
        }
        String why = reason == null || reason.isBlank() ? "外部代码攻击" : reason;
        com.maidsmart.combat.AngelSpellSchool.retaliateCodeAttack(this, target, why);
        com.maidsmart.tool.PromaidLog.log("天使反击", "目标=" + target.getName().getString()
                + "#" + target.getId() + " 处决=致死 原因=" + why
                + (fallback ? " 归因=回退" : "")
                + " 结果=hp=" + target.getHealth() + " alive=" + target.isAlive()
                + " removed=" + target.isRemoved());
    }
    private boolean isValidRetaliationTarget(LivingEntity target) {
        return target != null && target != this && target.level() == this.level()
                && target.isAlive() && !target.isSpectator()
                && !(target instanceof Player) && !isPlayerSide(target)
                && !(target instanceof EntityBulletAngel)
                && !AngelHatmod.isSparedSource(target);
    }

    private LivingEntity findNearbyExternalAggressor(ServerLevel server) {
        AABB box = this.getBoundingBox().inflate(64.0D);
        LivingEntity best = null;
        double bestSqr = Double.MAX_VALUE;
        for (LivingEntity candidate : server.getEntitiesOfClass(LivingEntity.class, box)) {
            if (!this.isValidRetaliationTarget(candidate)) {
                continue;
            }
            boolean hostile = candidate instanceof net.minecraft.world.entity.monster.Enemy
                    || (candidate instanceof Mob mob && mob.getTarget() == this);
            if (!hostile) {
                continue;
            }
            double dist = candidate.distanceToSqr(this);
            if (dist < bestSqr) {
                bestSqr = dist;
                best = candidate;
            }
        }
        return best;
    }

    @Override
    public void setHealth(float health) {
        // R2084：5 秒硬防护窗口内拒绝一切外部直接写血（含玩家神器直写）。
        if (!this.level().isClientSide() && !AngelGuard.isInternalHealthWrite()
                && !this.inHurtPipeline && !this.inActuallyHurt && this.isCapGuarded()) {
            // R2112：硬防护窗口内也记录恶意的非有限/负/零写血；玩家神器走玩家上下文，不计代码攻击。
            boolean lethal = !Float.isFinite(health) || health <= 0.0F;
            if (lethal && !this.hasRecentPlayerAttackContext()) {
                this.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalCodeTamper(this, "capGuardSetHealth=" + health, null);
                if (this.getPhase().combat() && this.level() instanceof ServerLevel server) {
                    this.processExternalRetaliation(server);
                }
            }
            this.reconcileVitalCore(false);
            return;
        }
        // R2022：玩家神器（如寰宇支配之剑）绕过 hurt 直写负血/0 血——有本拍玩家攻击上下文时
        // 不按外部代码拦截，交回玩家路径：0 态特殊离场，战斗态图腾/换段/败北。
        if (!this.level().isClientSide() && !AngelGuard.isInternalHealthWrite()
                && !this.inHurtPipeline && !this.inActuallyHurt
                && (!Float.isFinite(health) || health <= 0.0F)
                && this.handlePlayerArtifactLethalWrite()) {
            return;
        }
        if (Float.isNaN(health)) {
            if (!this.level().isClientSide && !AngelGuard.isInternalHealthWrite()) {
                this.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalCodeTamper(this, "setHealth=NaN", null);
                if (this.getPhase().combat() && this.level() instanceof ServerLevel server) {
                    this.processExternalRetaliation(server);
                }
            }
            this.armIFrameOnExternalHealthWrite("healthNonFinite");
            return;
        }
        if (health == Float.NEGATIVE_INFINITY) {
            health = -Float.MAX_VALUE;
        }
        if (!Float.isFinite(health)) {
            if (!this.level().isClientSide && !AngelGuard.isInternalHealthWrite()) {
                this.recordCodeAttackReflection(null, null, -1.0F);
                AngelGuard.noteExternalCodeTamper(this, "setHealth=" + health, null);
                if (this.getPhase().combat() && this.level() instanceof ServerLevel server) {
                    this.processExternalRetaliation(server);
                }
            }
            this.armIFrameOnExternalHealthWrite("healthNonFinite");
            return;
        }
        if (!this.level().isClientSide && !AngelGuard.isInternalHealthWrite()
                && !this.inHurtPipeline && !this.inActuallyHurt
                && AngelGuard.shouldBlockExternalHealthWrite(this, health)) {
            if (!Float.isFinite(health) || health <= 0.0F) {
                AngelGuard.noteExternalCodeTamper(this, "setHealth=" + health, null);
            } else {
                AngelGuard.noteExternalTamper(this, "setHealth=" + health, null);
            }
            this.reconcileVitalCore(false);
            if (this.getPhase().combat() && this.level() instanceof ServerLevel server) {
                this.processExternalRetaliation(server);
            }
            return;
        }
        if (health <= 0.0F && AngelExternalGuard.blocksExternalPoisonHealth(this)) {
            return;
        }
        if (health > 0.0F) {
            if (this.getPhase().index() >= AngelRules.LAST_PHASE
                    && AngelRules.duelProtectionFor(this)
                    && health > this.getMaxHealth()) {
                health = this.getMaxHealth();
            }
            boolean phaseHeal = this.tickCount - this.lastPhaseChangeTick <= 2;
            if (!this.reviving && !phaseHeal && this.isHealSuppressed()
                    && health > 1.0F && health > this.getHealth()
                    && health <= this.getMaxHealth()) {
                return;
            }
            this.writeAngelCoreRaw(health);
            return;
        }
        if (this.level().isClientSide) {
            return;
        }
        if (this.reviving || this.dying || this.farewell || this.leaving) {
            return;
        }
        if (!this.getPhase().combat()) {
            this.forcedLeave();
            return;
        }
        if (this.lethalHitSource == null) {
            this.externalZeroPending = true;
            this.externalZeroTick = this.tickCount;
            return;
        }
        this.externalZeroPending = false;
        this.resolveLethal(this.lethalHitSource);
    }

    /**
     * R1475 / R2002：看门狗——外部直接改写 dead / deathTime / 0 血时只还原合法生命与死亡标记，
     * 不把外部写入当成换段/败北推进；真正的致命只走 hurt/actuallyHurt 伤害管线。
     */
    private void restoreAfterExternalDeathExecution() {
        if (this.dying || this.farewell || this.leaving
                || this.isRestoreRemoved() || this.isSelfRemoving()) {
            return;
        }
        // R2029：外模可能绕过 remove 直接写 removed/removalReason；先清掉移除标记再恢复其余状态。
        if (this.isRemoved()) {
            AngelGuard.noteExternalRemovalTamper(this, "removed=" + this.getRemovalReason());
            this.armCustomHitIFrame("removed");
            this.unsetRemoved();
        }
        float max = Math.max(1.0F, this.getMaxHealth());
        float restored;
        if (!this.getPhase().combat()) {
            restored = max;
        } else {
            float core = AngelGuard.coreHealth(this);
            if (Float.isNaN(core) || !Float.isFinite(core) || core <= 0.0F) {
                restored = this.lastHealthSet && this.lastHealth > 0.0F
                        ? this.lastHealth : max;
            } else {
                restored = core;
            }
        }
        restored = Math.max(1.0F, Math.min(restored, max));
        this.dead = false;
        this.deathTime = 0;
        if (this.getPose() == net.minecraft.world.entity.Pose.DYING) {
            this.setPose(net.minecraft.world.entity.Pose.STANDING);
        }
        // R2029：把外模处决残留的可见性/声音/重力/受击计时一起还原，避免动作层被压住。
        super.setInvisible(false);
        this.hurtTime = 0;
        if (!this.reviving && !this.intro) {
            if (this.isNoGravity()) {
                this.setNoGravity(false);
            }
            if (this.isSilent()) {
                this.setSilent(false);
            }
        }
        this.writeAngelCoreRaw(restored);
        this.clearExternalHealthDrift();
        this.lastHealth = restored;
        this.lastHealthSet = true;
        this.hurtMarked = true;
        AngelGuard.logForcedDeathRestore(this, restored);
        this.rebuildClientActionAfterExternalTamper();
    }

    /** R2006：安全调用点清理外部核心模组注入的同步血量偏移，避免返回血与外部存活判定被持续拖偏。 */
    private void clearExternalHealthDrift() {
        if (this.level() == null || this.level().isClientSide()) {
            return;
        }
        float reported = this.getHealth();
        if (!Float.isFinite(reported)) {
            return;
        }
        float core = AngelGuard.coreHealth(this);
        if (!Float.isFinite(core)) {
            core = reported;
        }
        float bias = AngelGuard.returnBias(this);
        float offset = reported - core - bias;
        if (Math.abs(offset) > 0.001F && AngelGuard.clearExternalSyncedDelta(this, offset)) {
            if (offset >= 0.0F) {
                AngelGuard.notePassiveTamper(this, "healthOffset=" + offset);
            } else {
                AngelGuard.noteExternalTamper(this, "healthOffset=" + offset, null);
                this.armCustomHitIFrame("healthOffset");
            }
        }
    }

    private void guardForcedDeath() {
        if (this.dying || this.farewell || this.leaving || this.isRemoved()
                || this.isRestoreRemoved() || this.isSelfRemoving()) {
            return;
        }
        float raw = AngelGuard.readRawHealth(this);
        boolean badRaw = !Float.isFinite(raw) || raw <= 0.0F;
        boolean badFlags = this.dead || this.deathTime > 0
                || this.getPose() == net.minecraft.world.entity.Pose.DYING;
        if (!badFlags && !badRaw) {
            return;
        }
        this.recordCodeAttackReflection(null, null, -1.0F);
        AngelGuard.noteExternalRemovalTamper(this, "deathFields");
        this.armCustomHitIFrame("deadFields");
        this.restoreAfterExternalDeathExecution();
    }

    /**
     * R1565：女仆肢解（maid_dismemberment）痕迹每拍清空。
     * <p>她们的爆头判定是「md_headshot 标签 OR maid_headshot 效果」——效果是无限时长的
     * 挂锚（R1528 的 40 拍擦标签够不着它），锁死链 20~32 拍内就会写 0 血调 die()。
     * 这里三刀全断：maid_dismemberment 命名空间的效果全清、md_* 标签全清、
     * 断腿移速修正按命名空间摘除（1.21 起修正改用 ResourceLocation 记账）。
     * 事件层与 die() 的收口见 AngelRules / {@link #die}。
     */
    public void scrubDismemberState() {
        if (this.level().isClientSide) {
            return;
        }
        try {
            java.util.List<net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>> doomed =
                    new java.util.ArrayList<>();
            for (net.minecraft.world.effect.MobEffectInstance inst : this.getActiveEffects()) {
                net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect = inst.getEffect();
                ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                        .getKey(effect.value());
                if (id != null && "maid_dismemberment".equals(id.getNamespace())) {
                    doomed.add(effect);
                }
            }
            for (net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect : doomed) {
                this.removeEffect(effect);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
        try {
            CompoundTag data = this.getPersistentData();
            for (String key : new java.util.ArrayList<>(data.getAllKeys())) {
                if (key.startsWith("md_")) {
                    data.remove(key);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
        try {
            net.minecraft.world.entity.ai.attributes.AttributeInstance speed =
                    this.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
            if (speed != null) {
                for (net.minecraft.world.entity.ai.attributes.AttributeModifier mod
                        : new java.util.ArrayList<>(speed.getModifiers())) {
                    if (mod.id() != null && "maid_dismemberment".equals(mod.id().getNamespace())) {
                        speed.removeModifier(mod.id());
                    }
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
    }

    /** R1528：女仆身份防火墙——外模挂的实体标签与持久化数据一律清除（女仆链路全不认）。
     *  只保留本模组前缀；女仆机制的 mixin 无从拦截，但它们落在她身上的痕迹会在这里被抹掉。 */
    private void scrubForeignTags() {
        for (String tag : new java.util.ArrayList<>(this.getTags())) {
            if (!tag.startsWith("maid_smart") && !tag.startsWith("promaid") && !tag.startsWith("Promaid")) {
                this.removeTag(tag);
            }
        }
        CompoundTag data = this.getPersistentData();
        for (String key : new java.util.ArrayList<>(data.getAllKeys())) {
            if (!key.startsWith("maid_smart") && !key.startsWith("promaid") && !key.startsWith("Promaid")) {
                data.remove(key);
            }
        }
    }

    /** 她这一下真的打出去了 = 攻击链还在，脱战计时重算（空袭期间不打也会因有目标而续命） */
    @Override
    public boolean doHurtTarget(Entity target) {
        // R1788：格挡奖励窗口内连兜底近战也不出手
        if (this.duelAttackPaused()) {
            return false;
        }
        // R1773：切磋二阶段的 3 秒硬间隔内，任何兜底近战路径（自保反击等）也不许出手
        if (this.isPlayerDuel() && this.getPhase() == AngelPhase.RIPTIDE
                && com.maidsmart.combat.MaidTridentSpinBehavior.duelCooldownActive(this)) {
            return false;
        }
        boolean hit = super.doHurtTarget(target);
        // R1388：只有玩家挑战这一场才用「打出去过」续命；非玩家场按「30 秒无目标」算
        if (hit && this.battleOrigin == 0) {
            this.lastCombatTick = this.tickCount;
        }
        return hit;
    }

    /** 玩家阵营打了她：取消这一记，顺手清掉附近友方单位对她的仇恨（10 拍最多扫一次） */
    private void cancelPlayerSideDamage(Entity cause) {
        if (cause instanceof Player player) {
            long now = this.level().getGameTime();
            if (now - this.calmHintTick > 100L) {
                this.calmHintTick = now;
                this.voiceSend(player,
                Component.translatable("chat.maid_smart.angel.calm"));
            }
            // R1555：0 态被玩家动手——心情掉 8（对齐 hatmod：自己人下手最伤感情）
            this.addMood(-8);
        }
        if (this.level() instanceof ServerLevel server
                && this.tickCount - this.lastAllyClearTick >= 10) {
            this.lastAllyClearTick = this.tickCount;
            this.clearAllyAggro(server);
        }
    }

    /** Kill 是单独的后门：任何阶段都不推段，直接用 kill 台词退场消失 */
    @Override
    public void kill() {
        // R1790：殉道坛天使被 kill 也回中心重置
        if (!this.level().isClientSide && this.isAltarAnchored()) {
            this.resetToIdle();
            return;
        }
        // R1456：和「神器」分开——{@code kill()} 不参与图腾 / 换段结算。
        // 阶段内、鞠躬、复活期间被 Kill 都直接走 kill 台词 + 升天消失；
        // 其它绕过 hurt 的处决（setHealth(0) / die() / remove(KILLED)）仍按原本的
        // 「0 态消失、战斗态下一段」处理，见 resolveLethal。
        if (!this.level().isClientSide
                && (this.dying || this.farewell || this.leaving)) {
            return;
        }
        AngelArsenal.standDown(this);
        if (this.level() instanceof ServerLevel server) {
            server.playSound(null, this.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS,
                    1.0F, 0.6F);
            Component line = Component.translatable("chat.maid_smart.angel.kill");
            this.voiceNearbyForce(line, 90.0D); // R1623：击杀/败亡台词不吃 2 秒总闸
            this.clearCombatAggro(server);
            this.releaseRetiredAllies(server);
        }
        this.beginDying();
    }

    /**
     * R1422：永爱之刃在 hurt/die 之后还会补 setInvisible(true)、remove(KILLED)、
     * onClientRemoval() 与 setPos(-999,-999,-999)。复活期间这些收尾会把天使藏起来再挪走，
     * 观感就是被直接秒杀；这里一并拦掉。
     */
    @Override
    public void setInvisible(boolean invisible) {
        if (invisible && (this.isReviving() || this.dying || this.leaving
                || this.farewell || this.getPhase().combat())) {
            return;
        }
        super.setInvisible(invisible);
    }

    @Override
    public void setPos(double x, double y, double z) {
        if (!this.level().isClientSide() && !AngelGuard.isInternalPositionWrite()
                && this.blockMaliciousPosition(x, y, z)) {
            return;
        }
        double oldX = this.getX();
        double oldZ = this.getZ();
        if ((this.isReviving() || this.getPhase().combat())
                && x <= -900.0D && y <= -900.0D && z <= -900.0D) {
            return;
        }
        super.setPos(x, y, z);
        // R1483：水平位移超过 30 格才把龙卷风锚点搬过去
        this.maybeMoveTornadoToAngel(oldX, oldZ);
    }

    /** R2084：拒绝外部非有限/越界/哨兵/超锚点跳变的 setPos，并立即登记篡改与反击。 */
    private boolean blockMaliciousPosition(double x, double y, double z) {
        boolean finite = Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
        boolean outOfWorld = !finite
                || Math.abs(x) > 3.0E7D || Math.abs(z) > 3.0E7D
                || y < -2048.0D || y > 1.0E6D
                || (x <= -900.0D && y <= -900.0D && z <= -900.0D);
        boolean jumped = false;
        if (!outOfWorld && this.anchorSet && !this.teleportPermitted()
                && !this.isRestoreRemoved() && !this.isSelfRemoving()) {
            double dx = x - this.anchorX;
            double dy = y - this.anchorY;
            double dz = z - this.anchorZ;
            jumped = dx * dx + dy * dy + dz * dz > UNWIND_ANCHOR_JUMP_SQR;
        }
        if (!outOfWorld && !jumped) {
            return false;
        }
        if (!this.isRestoreRemoved() && !this.isSelfRemoving()) {
            AngelGuard.logPositionBlocked(this, x, y, z);
        }
        return true;
    }

    /** R2084：本模组内部位置写入——绕开外部 setPos 拦截，只给锚点/演出/传送路径用。 */
    private void setPosInternal(double x, double y, double z) {
        AngelGuard.beginInternalPosition();
        try {
            this.setPos(x, y, z);
        } finally {
            AngelGuard.endInternalPosition();
        }
    }

    /** R2084：拒绝外部写入非有限/极端速度（外模 Infinity 速度链同样拦下）。 */
    private boolean blockMaliciousVelocity(net.minecraft.world.phys.Vec3 motion) {
        if (motion == null) {
            return true;
        }
        return !Double.isFinite(motion.x) || !Double.isFinite(motion.y)
                || !Double.isFinite(motion.z)
                || Math.abs(motion.x) > 1.0E4D
                || Math.abs(motion.y) > 1.0E4D
                || Math.abs(motion.z) > 1.0E4D;
    }

    /** R2086：外模直接写 deltaMovement 字段（绕过 setDeltaMovement）时的每拍兜底。 */
    private void sanitizeMovementAfterExternalTamper() {
        if (this.level() == null || this.level().isClientSide) {
            return;
        }
        net.minecraft.world.phys.Vec3 motion = this.getDeltaMovement();
        if (motion != null && !this.blockMaliciousVelocity(motion)) {
            return;
        }
        net.minecraft.world.phys.Vec3 bad = motion == null ? net.minecraft.world.phys.Vec3.ZERO : motion;
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        AngelGuard.logVelocityBlocked(this, bad.x, bad.y, bad.z);
    }

    /** R2086：外部字段搬运被锚点拉回后，限频安排客户端实体重建，避免客户端停在异常坐标。 */
    private void scheduleExternalPositionResync() {
        if (this.level() == null || this.level().isClientSide) {
            return;
        }
        if (this.tickCount - this.lastExternalPosResyncTick < 40) {
            return;
        }
        this.lastExternalPosResyncTick = this.tickCount;
        com.maidsmart.command.MaidResyncCommand.scheduleForcedResync(this);
    }

    @Override
    public void setDeltaMovement(net.minecraft.world.phys.Vec3 motion) {
        if (!this.level().isClientSide() && this.blockMaliciousVelocity(motion)) {
            AngelGuard.logVelocityBlocked(this,
                    motion == null ? Double.NaN : motion.x,
                    motion == null ? Double.NaN : motion.y,
                    motion == null ? Double.NaN : motion.z);
            super.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            return;
        }
        super.setDeltaMovement(motion);
    }

    @Override
    public void setDeltaMovement(double x, double y, double z) {
        if (!this.level().isClientSide() && this.blockMaliciousVelocity(
                new net.minecraft.world.phys.Vec3(x, y, z))) {
            AngelGuard.logVelocityBlocked(this, x, y, z);
            super.setDeltaMovement(0.0D, 0.0D, 0.0D);
            return;
        }
        super.setDeltaMovement(x, y, z);
    }

    @Override
    public void onClientRemoval() {
        if (this.isReviving() || (this.getPhase().combat() && !this.dying)) {
            return;
        }
        releaseTornadoGlow(this.getId());
        super.onClientRemoval();
    }

    /**
     * R1376：走原版 {@code die()} 的死亡路径（寰宇支配之剑这类直接把血打到 0 的伤害）也要解锁。
     * 她自己的终局是 {@code beginDying} + {@code DISCARDED}，但绕不过这一条的伤害会进这里；
     * 不在这里放人，被锁的单位就永远醒不过来。掉落链已在 {@code dropEquipment} /
     * {@code dropCustomDeathLoot} 掐空。
     * <p>R1418：战斗态被直接 {@code die()} 仍按图腾 / 换段 / 终局结算，不跳过阶段；
     * R1419：0 态则留下一句直接走（不算死亡）；登场、复活、退场与送别期间才走原版。
     */
    /** R2007：伤害来源中的玩家本人（causing / direct 任一为 Player 都算玩家伤害）。 */
    private static Player playerDamageSource(DamageSource source) {
        if (source == null) {
            return null;
        }
        if (source.getEntity() instanceof Player player) {
            return player;
        }
        if (source.getDirectEntity() instanceof Player player) {
            return player;
        }
        return null;
    }

    /**
     * R2007：玩家神器可能把玩家放在 directEntity、把目标放在 causingEntity（例如永爱之刃），
     * 必须检查两个字段；玩家本人或玩家阵营来源都按玩家路径放行。
     */
    private static boolean isPlayerDamageSource(DamageSource source) {
        if (source == null) {
            return false;
        }
        Entity causing = source.getEntity();
        Entity direct = source.getDirectEntity();
        return causing instanceof Player || direct instanceof Player
                || isPlayerSide(causing) || isPlayerSide(direct);
    }

    /** R2007：伤害归因实体——优先玩家本人/玩家阵营，避免反向 DamageSource 把玩家攻击当成外部代码攻击。 */
    private static Entity damageSourceCause(DamageSource source) {
        if (source == null) {
            return null;
        }
        Entity causing = source.getEntity();
        Entity direct = source.getDirectEntity();
        if (causing instanceof Player || isPlayerSide(causing)) {
            return causing;
        }
        if (direct instanceof Player || isPlayerSide(direct)) {
            return direct;
        }
        return causing != null ? causing : direct;
    }

    @Override
    public void die(DamageSource source) {
        // R2084：5 秒硬防护窗口内拒绝外部直接 die()。
        if (!this.level().isClientSide() && this.isCapGuarded()) {
            this.reconcileVitalCore(false);
            return;
        }
        // R1790：殉道坛天使没有真正的死亡——直接清空状态回中心；R1791 切磋场次放行败北演出
        if (!this.level().isClientSide && this.isAltarAnchored() && !this.isAltarDuelFlow()) {
            this.resetToIdle();
            return;
        }
        // R2002/R2003：非玩家外部直接 die()（绕过伤害管线的处决调用）不再消失或推段——
        // 0 态回满，非 0 态补回权柄并原路反击；真实伤害管线与玩家来源保留既有结算。
        boolean noCause = source == null
                || (source.getEntity() == null && source.getDirectEntity() == null);
        if (!this.level().isClientSide
                && AngelGuard.isRemovalProtected(this) && !isPlayerDamageSource(source)
                && (noCause
                    || (!this.inHurtPipeline && !this.inActuallyHurt && this.lethalHitSource == null))) {
            // R2103：不再用 recentTamper 把真实伤害管线里的致命一击误判成外部 die() 处决。
            Entity src = damageSourceCause(source);
            if (src != null && !(src instanceof Player) && !isPlayerSide(src)) {
                AngelGuard.noteAggressor(this, src);
            }
            this.recordCodeAttackReflection(src, source, -1.0F);
            AngelGuard.noteExternalCodeTamper(this, "die", src);
            AngelGuard.logDeathBlocked(this, src == null ? "无来源" : src.getName().getString());
            if (!this.dying && !this.farewell && !this.leaving) {
                this.restoreAfterExternalDeathExecution();
                // R2029：外部处决链会以 deathTime > 0 作 reallyDead() 短路条件；同一次调用内先置 20，
                // 阻止其继续 remove/hardKill/广播删除包，下一拍 reconcileVitalCore 再清回 0。
                if (!this.isRestoreRemoved() && !this.isSelfRemoving()) {
                    this.deathTime = Math.max(this.deathTime, 20);
                }
            } else {
                // R2086：死亡/送别/离场演出期间也不允许外模用直接 die() 推进或抹掉；只清掉被强写的移除标记。
                this.guardClearRemovalReason();
            }
            if (this.getPhase().combat() && this.level() instanceof ServerLevel server) {
                this.processExternalRetaliation(server);
            }
            return;
        }
        // R1565：进门先清女仆肢解痕迹（爆头效果锚 + md_* 标签 + 断腿移速修正）
        this.scrubDismemberState();
        if (!this.level().isClientSide) {
            if (this.externalZeroPending && AngelRules.isLethalWeaponSource(source)) {
                this.externalZeroPending = false;
                com.maidsmart.tool.PromaidLog.log("限伤", "挡下致命武器处决");
                return;
            }
            // R1605：排查"终段突然死亡"——每一次真 die() 的来源与当时状态都留一行
            com.maidsmart.tool.PromaidLog.log("天使die", "类型=" + source.getMsgId()
                    + " 致死者=" + (source.getEntity() == null ? "无"
                            : source.getEntity().getName().getString() + "/"
                                    + source.getEntity().getClass().getSimpleName())
                    + " 段=" + this.getPhase().index() + " 血=" + this.getHealth()
                    + " dying=" + this.dying + " farewell=" + this.farewell
                    + " leaving=" + this.leaving + " rev=" + this.isReviving()
                    + " selfRemoving=" + this.isSelfRemoving());
            if (this.leaving || this.farewell) {
                return;
            }
            // R1460：复活期间外部直接 die() 同样无视（神器打复活仍然无效）；kill() 后门保留
            if (this.isReviving()) {
                return;
            }
            if (!this.dying) {
                if (this.getPhase().combat()) {
                    if (this.getHealth() <= 0.0F) {
                        // 有些处决先写 0 血再调 die：先抬回 1 血，换段 / 终局才有活人可结算
                        this.applyAngelCore(1.0F);
                    }
                    this.resolveLethal(source);
                } else {
                    // R1419：0 态被直接 die——不按死亡走，留下一句就散
                    this.forcedLeave();
                }
                return;
            }
        }
        if (this.level() instanceof ServerLevel server) {
            this.releaseRetiredAllies(server);
        }
        // R1620：真死这一支先收行装——Curios 的死亡掉落早于退场动画，晚一步法术书就掉出来了
        AngelLoadout.standDown(this);
        this.dropNamelessChapterOnce();
        super.die(source);
    }

    /** 终局：夸一句（或调侃），然后直接消失——没有死亡动画、没有掉落 */
    /** R1881：击败时 50% 掉落战斗 BGM 唱片；终局只结算一次。 */
    private void maybeDropBgmDisc() {
        if (this.random.nextFloat() >= 0.5F) {
            return;
        }
        this.spawnAtLocation(new ItemStack(com.maidsmart.ProMaidMod.ANGEL_BGM_DISC.get()));
        com.maidsmart.tool.PromaidLog.log("天使掉落", "战斗 BGM 唱片 ×1");
    }

    private void defeat(DamageSource source) {
        // R1790：殉道坛天使的终局 = 清空状态回中心；R1791 切磋场次先走正常败北
        if (!this.level().isClientSide && this.isAltarAnchored() && !this.isAltarDuelFlow()) {
            this.resetToIdle();
            return;
        }
        AngelArsenal.standDown(this);
        if (this.level() instanceof ServerLevel server) {
            this.releaseRetiredAllies(server);
            Player killer = playerDamageSource(source);
            boolean cheap = killer == null || killer.isCreative();
            // R1406：非玩家开战的终局也有自己的一套，不共用切磋的「夸一句 / 调侃」
            Component line;
            if (this.battleOrigin != 0) {
                line = Component.translatable("chat.maid_smart.angel.defeatH"
                        + (1 + this.random.nextInt(2)));
            } else {
                // 跳过过某一段（缺模组）：她没使出全力，终局台词单独一套
                String defeatKey = this.skippedPhase
                        ? "chat.maid_smart.angel.defeat.notFull1"
                        : (cheap ? "chat.maid_smart.angel.defeat.tease"
                                : "chat.maid_smart.angel.defeat.praise");
                line = Component.translatable(defeatKey);
            }
            // R1722：反复击败彩蛋——单一存档记败北次数，第 2 次起换这一套台词
            if (AngelRules.duelProtectionFor(this)) {
                int defeats = this.noteDuelDefeat(server);
                this.memoryDuelWin(this.challenger);
                if (defeats >= 2) {
                    line = repeatDefeatLine(defeats);
                }
            }
            // R1623：击杀/败亡台词不吃 2 秒总闸；R1779：切磋败北台词无条件送达挑战者
            this.voiceNearbyForce(line, 90.0D, this.challengerPlayer());
        }
        if (!this.dying) {
            this.maybeDropBgmDisc();
        }
        this.beginDying();
    }

    /**
     * 退场：不再瞬间消失，先播完 {@code death} 动作（{@link AngelRules#DYING_TICKS} 拍），
     * 期间无重力、无敌、不动；客户端读状态 3 播死亡动画。
     */
    private void beginDying() {
        // R1790：殉道坛天使不进入升天流程；R1791 切磋败北仍播完倒地演出再回中心
        if (!this.level().isClientSide && this.isAltarAnchored() && !this.isAltarDuelFlow()) {
            this.resetToIdle();
            return;
        }
        if (this.dying) {
            return;
        }
        this.capGuardUntil = 0;
        // R1741：倒下 / 退场同样硬停法术，别让她在演出里继续放连发
        com.maidsmart.combat.MaidSpellCastCompat.stopCasting(this);
        // R1687：切磋败北是「向后跌坐 + 挠头」，不再升天——升天特效与上浮全部跳过
        // R1699：整套摔倒→挠头→拍灰→起身动画 5.4 秒，切磋场次单独延长演出时长
        boolean duelDefeat = AngelRules.duelProtectionFor(this);
        this.setGuardDying(true);
        this.dyingTicks = duelDefeat ? AngelRules.duelFallTicks() : AngelRules.DYING_TICKS;
        if (this.level() instanceof ServerLevel timeServer
                && this.battleOrigin == 0 && this.challenger != null
                && this.getPhase().index() >= AngelRules.LAST_PHASE) {
            this.beginRestoreDuelTime(timeServer, this.dyingTicks);
        }
        // R1667：死亡演出不再保留切磋机制点
        AngelRules.clearDuelMechanics(this);
        // R1687：被风灵定住时进入死亡也要当场解除定身（NoAI + 坐姿）
        this.clearWindOrbStun();
        this.intro = false;
        this.reviving = false;
        this.clearPhaseSetPiece();
        this.clearWingFx();
        this.clearTornadoFx();
        this.phaseFxTicks = 0;
        this.clearReviveGlow();
        // R1379：退场先收白光源与第 2 段雷雨（别把天气留在世界里）
        if (this.level() instanceof ServerLevel server) {
            this.clearReviveOrbit(server);
            this.clearIntroShowcase(server);
            AngelArsenal.clearFunnelGuns(this, server);
            this.clearSelfLight(server);
            this.restoreWeather(server);
            if (duelDefeat) {
                // R1687：坐姿动画从脚边开始——先落回地面，悬空会看起来像在飘
                int gy = server.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        net.minecraft.util.Mth.floor(this.getX()),
                        net.minecraft.util.Mth.floor(this.getZ()));
                this.setPosInternal(this.getX(), gy, this.getZ());
            } else {
                // R1402：升天开始（白闪 + 低吼），不再是倒地
                AngelVfx.ascendStart(server, this);
            }
        }
        this.breakout = false;
        this.setInvulnerable(true);
        this.setNoGravity(true);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.getNavigation().stop();
        this.setTargetInternal(null);
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
    }

    private void tickDying() {
        // R1687：切磋败北原地跌坐、不上浮；非切磋仍是缓慢升天
        // R1779：终段倒计时结束已改走败北演出（challenger 保留到发包），不再有升天退场分支
        boolean duelDefeat = AngelRules.duelProtectionFor(this);
        if (duelDefeat) {
            this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        } else {
            // R1449：死亡后以漂浮速度缓慢上升，60 拍约 2.4 格，直到消散
            this.setDeltaMovement(0.0D, 0.04D, 0.0D);
        }
        this.getNavigation().stop();
        this.setTargetInternal(null);
        if (!duelDefeat && this.level() instanceof ServerLevel server) {
            // R1402：升天螺旋（动画负责姿态，粒子负责「被光柱接走」）
            AngelVfx.ascendTick(server, this, this.dyingTicks, AngelRules.DYING_TICKS);
        }
        if (--this.dyingTicks <= 0) {
            if (!duelDefeat && this.level() instanceof ServerLevel server) {
                AngelVfx.ascendEnd(server, this);
            }
            // R1666：切磋保护——被打败不消失：播完倒地动画回零态，并把饰品全部清空
            if (AngelRules.duelProtectionFor(this)) {
                // R1730：先**无条件**退出死亡态，再跑收尾——resetToIdle 里任何一步抛异常，
                // 客户端都会被留在 HOLD 的倒地最后一帧上（「姿势卡死在倒地」的成因）。
                // 死亡态一退、状态包先行，客户端立刻回 idle；收尾再抛也不影响姿势。
                this.setGuardDying(false);
                this.dyingTicks = 0;
                this.setInvulnerable(false);
                this.setNoGravity(false);
                this.setDeltaMovement(Vec3.ZERO);
                this.setPose(net.minecraft.world.entity.Pose.STANDING);
                if (!this.level().isClientSide) {
                    AngelStateNetworking.send(this);
                }
                try {
                    // R1720：切磋不再真死（R1666 改成回零态），死亡/退场那两支的退场掉落要在这里补
                    this.dropNamelessChapterOnce();
                    this.resetToIdle();
                    // R1727：空中败北直接落回地面——坠落免伤，不再缓降、也不再强制传送落地。
                    AngelLoadout.clearTrinkets(this);
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("天使回零", t);
                }
                if (!this.level().isClientSide) {
                    AngelStateNetworking.send(this);
                }
                return;
            }
            this.removeSelf(Entity.RemovalReason.DISCARDED);
        }
    }

    // ---------------------------------------------------------------- 切磋判负：玩家只剩一滴血

    /** 由 {@link AngelRules} 的伤害闸门调用：把挑战者真正打到 1 血时收手判胜 */
    public void markDuelWon(LivingEntity victim) {
        if (this.duelWonTick >= 0 || !(victim instanceof Player player) || player.isCreative()) {
            return;
        }
        if (this.challenger != null && !this.isChallenger(player)) {
            return;
        }
        // R1741：判胜即收手——这一拍就把吟唱与连发段停掉
        com.maidsmart.combat.MaidSpellCastCompat.stopCasting(this);
        this.duelWonTick = this.tickCount;
        this.memoryDuelLoss(this.challenger);
        // R1488：判胜奖励——挑战者抗性提升 V 10 秒，并熄灭身上的火
        player.addEffect(new MobEffectInstance(
                net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE, 200, 4, false, true));
        player.clearFire();
        this.duelExtinguishTicks = 40;
    }

    /** 收手：响铃 + 台词 + 清女仆与其它单位对她的仇恨 + 清切磋残留，然后回 0 态 */
    private void endDuel() {
        this.endDuel("chat.maid_smart.angel.duelWin");
    }

    /**
     * R1436：挑战者意外死亡（不是被 1 血闸门判负，而是坠落/岩浆/第三方杀死）——
     * 战斗立即收场，并按「挑战者倒下」的台词结束，不让她在原地空等 30 秒。
     */
    public void onChallengerFallen(Player player) {
        if (this.dying || this.farewell || this.leaving || this.isReviving()) {
            return;
        }
        // R1958：创造模式 /kill 等死亡同样必须收场——旧版跳过创造模式会让战斗段永远挂着。
        if (this.battleOrigin != 0 || this.challenger == null || !this.isChallenger(player)) {
            return;
        }
        if (!this.getPhase().combat() && !this.intro && !this.isReviving()) {
            return;
        }
        this.memoryDuelLoss(player.getUUID());
        this.endDuel("chat.maid_smart.angel.duelFallen");
    }

    /**
     * R2105：挑战者被清除（/kill、虚空/出界、外部移除或离线）——放宽逃逸判定：
     * 说逃逸语音，并按收场流程写血回满（endBattle → resetToIdle → applyAngelCore(max)）。
     */
    public void onChallengerCleared(Player player) {
        if (this.dying || this.farewell || this.leaving || this.isReviving()) {
            return;
        }
        if (this.battleOrigin != 0 || this.challenger == null) {
            return;
        }
        if (player != null && !this.isChallenger(player)) {
            return;
        }
        if (!this.getPhase().combat() && !this.intro) {
            return;
        }
        this.altarExitSaid = true;
        this.memoryDuelFlee(this.challenger);
        this.sayPool("chat.maid_smart.angel.fled", 1);
        com.maidsmart.tool.PromaidLog.log("切磋", "挑战者被清除 → 逃逸语音并收场"
                + (player == null ? "" : " player=" + player.getUUID()));
        this.endBattle();
    }

    /** R1800：切磋中在保护范围遭遇致命坠落——直接按「挑战者倒下」判负收场（复活期间同样收场）。 */
    public void onChallengerFall(Player player) {
        if (this.dying || this.farewell || this.leaving) {
            return;
        }
        if (this.battleOrigin != 0 || this.challenger == null || !this.isChallenger(player)) {
            return;
        }
        if (!this.getPhase().combat() && !this.intro) {
            return;
        }
        this.memoryDuelLoss(player.getUUID());
        this.endDuel("chat.maid_smart.angel.duelFallen");
    }

    /** 收手台词按前缀分流（R1367：玩家主动投降时说 duelSurrender）；R1575：不再自动归位。 */
    private void endDuel(String chatKey) {
        LivingEntity loser = this.getTarget();
        this.duelWonTick = -1;
        if (this.level() instanceof ServerLevel server) {
            server.playSound(null, this.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS,
                    1.0F, 1.0F);
            // R1561：投降池只剩两句，其余战果池仍是三句
            int count = chatKey.endsWith("duelSurrender") ? 2 : 3;
            Component line = Component.translatable(
                    chatKey + this.drawDeck(chatKey + "#" + count, count));
            // R1583：战斗结算台词不受 2 秒总闸限制
            this.voiceNearbyForce(line, 90.0D);
            this.clearCombatAggro(server);
            if (loser instanceof Player player) {
                this.clearDuelHazards(player);
            }
        }
        this.resetToIdle();
    }


    /**
     * R1515：传送落点高度——优先贴着玩家当前高度，脚/头两格都空才用；平台、洞穴、
     * 半空都不会再钻到地形下面（旧版只按地表高度，玩家站高处时她会落到地底下，
     * 表现为「有台词但人没过来」）。都不行再退回地表高度。
     */
    private double teleportY(ServerLevel server, Player player, double x, double z) {
        double base = player.getY();
        for (int up = 0; up <= 3; up++) {
            net.minecraft.core.BlockPos pos = net.minecraft.core.BlockPos.containing(x, base + up, z);
            if (server.getBlockState(pos).isAir()
                    && server.getBlockState(pos.above()).isAir()) {
                return base + up;
            }
        }
        return server.getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                (int) Math.floor(x), (int) Math.floor(z));
    }


    /**
     * R1367：玩家主动投降。只在「玩家挑战这一场」里可触发——挑战者本人 + 未退场 +
     * 战斗进行中（含开场亮相）；旁观者和非玩家触发的战斗一律不认。
     */
    public boolean canSurrender(Player player) {
        if (this.dying || player == null) {
            return false;
        }
        if (!this.intro && !this.getPhase().combat()) {
            return false;
        }
        // R1858：非玩家挑战（主动索敌 / 被生物开战）也允许在场玩家按 J 叫停；
        // 重进存档后 battleOrigin 已随 NBT 保留，不会再被误当成 0。
        if (this.battleOrigin != 0 || this.challenger == null) {
            return player.level() == this.level() && this.distanceToSqr(player) <= 64.0D * 64.0D;
        }
        return this.isChallenger(player);
    }

    /** 触发投降：清残留，再按认输收尾（铃 + 台词 + 回 0 态） */
    public void surrender(Player player) {
        if (!this.canSurrender(player)) {
            return;
        }
        if (this.level() instanceof ServerLevel server) {
            this.clearDuelHazards(player);
        }
        if (this.battleOrigin == 0 && this.challenger != null) {
            this.memoryDuelLoss(player.getUUID());
        }
        this.endDuel("chat.maid_smart.angel.duelSurrender");
        // R1730：投降同样吃 30 秒静默期（endDuel → resetToIdle 里统一设置），
        // 「她收手」与「结束战斗」是同一件事，不再给投降开小灶。
    }


    /**
     * R1575：0 态 32 格内 30 秒没有玩家就坐下，坐下后停止移动；
     * 玩家必须贴身（3 格内）或 24 格内出现敌对生物才起身。战斗 / 演出 / 复活 / 骑乘一律不坐。
     */
    private void tickIdleSit(ServerLevel server) {
        boolean canSit = this.getPhase().index() == 0 && !this.isReviving() && !this.isIntro()
                && !this.dying && !this.farewell && !this.leaving && !this.dollHeld
                && !this.domainSet && !this.isPassenger()
                // R1589：只在地面坐下——空中坐姿会原地悬停，看上去永远卡在空中
                && this.onGround()
                && !(this.isLeashed() && this.getLeashHolder() instanceof Player);
        if (!canSit) {
            this.standFromIdleSit();
            this.idleNoPlayerTicks = 0;
            return;
        }
        boolean playerNear = this.idlePlayer(server, this.idleSit ? IDLE_WAKE_DIST : 32.0D) != null;
        boolean enemyNear = this.hostileWithin(server, 24.0D);
        if (this.idleSit) {
            if (playerNear || enemyNear) {
                this.standFromIdleSit();
                this.idleNoPlayerTicks = 0;
            } else {
                this.getNavigation().stop();
                Vec3 motion = this.getDeltaMovement();
                this.setDeltaMovement(0.0D, motion.y, 0.0D);
                this.setInSittingPose(true);
            }
            return;
        }
        if (playerNear || enemyNear) {
            this.idleNoPlayerTicks = 0;
            return;
        }
        if (++this.idleNoPlayerTicks >= IDLE_SIT_TICKS) {
            this.idleNoPlayerTicks = 0;
            this.idleSit = true;
            this.setInSittingPose(true);
            this.getNavigation().stop();
            Vec3 motion = this.getDeltaMovement();
            this.setDeltaMovement(0.0D, motion.y, 0.0D);
        }
    }

    private void standFromIdleSit() {
        if (!this.idleSit) {
            return;
        }
        this.idleSit = false;
        this.setInSittingPose(false);
    }

    private Player idlePlayer(ServerLevel server, double range) {
        double best = range * range;
        Player pick = null;
        for (Player player : server.players()) {
            if (!player.isAlive() || player.isSpectator()) {
                continue;
            }
            double d = player.distanceToSqr(this.getX(), this.getY(), this.getZ());
            if (d <= best) {
                best = d;
                pick = player;
            }
        }
        return pick;
    }

    private boolean hostileWithin(ServerLevel server, double range) {
        AABB box = this.getBoundingBox().inflate(range);
        for (LivingEntity e : server.getEntitiesOfClass(LivingEntity.class, box, x -> x instanceof net.minecraft.world.entity.monster.Enemy)) {
            if (e != this && e.isAlive() && !e.isSpectator() && !AngelHatmod.isSpared(e)) {
                return true;
            }
        }
        return false;
    }

    private static final int IDLE_SIT_TICKS = 600;
    /** R1576：坐姿只在玩家真正贴身后才解除（原 16 格太远，路过也会被叫起） */
    private static final double IDLE_WAKE_DIST = 3.0D;

    /**
     * R1555：传送到玩家身边的随机环带（静默跟随档与聊天「天使回来」、复活反应共用）：
     * 音效 + 粒子 + 收姿势，龙卷风一起搬；不带台词，调用方自己决定说什么。
     */
    void teleportBeside(ServerLevel server, Player pick, double radius) {
        double oldX = this.getX();
        double oldZ = this.getZ();
        double ang = this.random.nextDouble() * Math.PI * 2.0D;
        double x = pick.getX() + Math.cos(ang) * radius;
        double z = pick.getZ() + Math.sin(ang) * radius;
        double y = this.teleportY(server, pick, x, z);
        server.playSound(null, this.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                SoundSource.PLAYERS, 1.0F, 1.0F);
        AngelVfx.send(server, ParticleTypes.END_ROD, this.getX(), this.getY() + 1.0D,
                this.getZ(), 40, 0.4D, 1.0D, 0.4D, 0.06D);
        this.permitTeleport(10); // R1623：自己发起的传送，绕过战斗段的外来拖拽闸
        this.teleportTo(x, y, z);
        this.maybeMoveTornadoToAngel(oldX, oldZ);
        this.resetPoseAfterTeleport();
        server.playSound(null, this.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                SoundSource.PLAYERS, 1.0F, 1.0F);
        AngelVfx.send(server, ParticleTypes.END_ROD, x, y + 1.0D, z, 40, 0.4D, 1.0D, 0.4D, 0.06D);
        this.getNavigation().stop();
    }

    /** R1575：把天使召唤到指定玩家身边（跨维度先换维度）；只给指令入口用。 */
    public void summonTo(Player player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        // R1623：召回后 200 拍内不回风眼，并放行她自己的 moveTo（战斗中也照传）
        this.tpCooldown = AngelRules.TELEPORT_COOLDOWN;
        this.permitTeleport(10);
        if (this.level() != level) {
            this.teleportTo(level, player.getX(), player.getY(), player.getZ(),
                    java.util.Collections.emptySet(), player.getYRot(), player.getXRot());
        }
        if (this.level() instanceof ServerLevel here) {
            this.teleportBeside(here, player, 2.5D);
            // R1596：指令召唤落位兜底——别让「叫到身边」悬在半空
            this.settleToGround(here);
            // R1765：召回（含跨维度）把风眼一起搬过来——短距落位测不出大位移
            this.moveTornadoToAngel();
        }
    }

    /** R1555：聊天「天使说说」——就地对说话人抽一句闲聊（含心情追加句）。R1767：不再吃冷却 */
    public void chatTalk(Player player) {
        this.voiceSend(player, Component.translatable(this.idleKey(player)));
    }

    /**
     * R1368：拴绳对天使放开。原版口径 = 「未被拴住且不是怪物」，女仆那层又限主人；
     * 天使的主人本来就是哨兵 UUID，这里改成「没拴着就行」，退场演出中除外。
     * （1.21.1 的判据已经不带玩家参数，走 {@code Leashable} 接口。）
     */
    @Override
    public boolean canBeLeashed() {
        return !AngelRules.SILENT && !this.isLeashed() && !this.dying;
    }

    /** R1368：被拴上那一刻说话（服务端）。她只当是你的癖好：不挣、不打断，600 拍内不重复。 */
    @Override
    public void setLeashedTo(Entity holder, boolean sendPacket) {
        super.setLeashedTo(holder, sendPacket);
        if (!this.level().isClientSide && holder instanceof Player && this.leashTalkCooldown <= 0) {
            this.sayPool("chat.maid_smart.angel.leash", 3);
            this.leashTalkCooldown = 600;
        }
    }

    /** 同权威血量 Boss：128 格内正在恨她的生物全部解除目标（女仆走 Brain 记忆） */
    private void clearCombatAggro(ServerLevel server) {
        for (Mob mob : server.getEntitiesOfClass(Mob.class, this.getBoundingBox().inflate(128.0D))) {
            if (mob == this || (mob.getTarget() != this && mob.getLastHurtByMob() != this)) {
                continue;
            }
            mob.setTarget(null);
            mob.setLastHurtByMob(null);
            mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.PATH);
            mob.getNavigation().stop();
        }
    }

    /**
     * R1357：只清**玩家友方单位**对她的仇恨（女仆 / 宠物 / 召唤物），不动野外敌对生物。
     * 0 态与「非玩家触发」的战斗里每 20 拍扫一次，保证玩家阵营永远进不了战斗。
     */
    private void clearAllyAggro(ServerLevel server) {
        for (Mob mob : server.getEntitiesOfClass(Mob.class,
                this.getBoundingBox().inflate(AngelRules.FOLLOW_RANGE))) {
            if (mob == this || !isPlayerSide(mob)
                    || AngelTargeting.isRebelMaid(mob)) {
                continue; // R1389：叛军/暴动女仆不清；R1692：普通玩家单位即使记过仇也照样清
            }
            if (mob.getTarget() != this && mob.getLastHurtByMob() != this) {
                continue;
            }
            mob.setTarget(null);
            mob.setLastHurtByMob(null);
            mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.PATH);
            mob.getNavigation().stop();
        }
    }

    /** 同权威血量 Boss：灭掉玩家身上切磋留下的火与负面效果 */
    private void clearDuelHazards(Player player) {
        clearHazards(player);
        // R1884：切磋结束把挑战者一方的女仆/宠物一起清干净——龙卷禁疗、虚弱/反胃/
        // 缓慢这些是天使给的，收场后不该继续挂着（用户实机反馈：女仆一直保持负面状态）。
        if (!(this.level() instanceof ServerLevel server)) {
            return;
        }
        double radius = Math.max(64.0D, this.combatArenaRadius());
        for (LivingEntity ally : server.getEntitiesOfClass(LivingEntity.class,
                this.getBoundingBox().inflate(radius))) {
            if (ally == this || ally == player || ally instanceof Player || !ally.isAlive()) {
                continue;
            }
            if (!isChallengerSide(ally)) {
                continue;
            }
            clearHazards(ally);
        }
    }

    /** R1884：收场清火 + 摘禁疗 + 清全部负面药水。 */
    private static void clearHazards(LivingEntity entity) {
        entity.clearFire();
        com.maidsmart.combat.TornadoSuppression.clear(entity);
        for (MobEffectInstance effect : java.util.List.copyOf(entity.getActiveEffects())) {
            if (effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                entity.removeEffect(effect.getEffect());
            }
        }
    }

    // ---------------------------------------------------------------- 友方「锁在原地」（权威血量 Boss同款）

    /**
     * 友方被打到 1 血：原地锁死、无敌、退出战斗，并播一句台词。
     * <p>R1357：只管**玩家挑战这一场**里挑战者名下的单位；非玩家触发的战斗里玩家阵营
     * 根本不会参战（伤害事件被取消、仇恨被清），没必要也不应该去冻别人。
     */
    private void checkAllyDefeat(ServerLevel server) {
        if (this.battleOrigin != 0 || this.challenger == null) {
            return;
        }
        for (LivingEntity ally : server.getEntitiesOfClass(LivingEntity.class,
                this.getBoundingBox().inflate(AngelRules.FOLLOW_RANGE))) {
            if (ally == this || ally instanceof Player || !ally.isAlive()) {
                continue;
            }
            // R1697：永不索敌白名单不吃「留一血后定住」
            if (AngelHatmod.isSparedSource(ally)) {
                continue;
            }
            if (!this.isChallengerSide(ally) || this.retiredAllies.containsKey(ally.getUUID())
                    // R1701：第 9 段已经锁住的，不再重拍快照（会把冻结状态写成快照）
                    || AngelRules.isRetired(ally.getUUID())) {
                continue;
            }
            // 浮点减法可能留下 1.0000001，不能只判 <= 1.0
            if (ally.getHealth() <= AngelRules.SURVIVAL_FLOOR + 0.05F) {
                this.retireAlly(ally);
            }
        }
    }

    private void retireAlly(LivingEntity ally) {
        this.retiredAllies.put(ally.getUUID(), new RetiredAlly(ally));
        AngelRules.markRetired(ally, this.getUUID());
        com.maidsmart.tool.PromaidLog.log("枪弹天使", "锁住友方 "
                + ally.getName().getString() + " 血量=" + ally.getHealth());
        this.freezeAlly(ally);
        this.notifyAllyRetired(ally);
        if (this.getTarget() == ally) {
            this.setTargetInternal(null);
            // R1521：定住友方后立刻把挑战者捡回来，别留 0.5~1 秒的无目标空档
            AngelTargeting.hurry(this);
            AngelTargeting.resolve(this);
        }
    }

    /** 锁死：1 血、无敌、无重力、零速度、清目标与攻击记忆。
     *  R1701：第 9 段全场定身也走这一份，公开给 {@link AngelRules} 复用。 */
    public void freezeAlly(LivingEntity ally) {
        ally.setHealth(AngelRules.SURVIVAL_FLOOR);
        ally.setInvulnerable(true);
        ally.setNoGravity(true);
        ally.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        ally.setLastHurtByMob(null);
        MobEffectInstance glow = glowInstance();
        if (glow != null) {
            ally.addEffect(glow);
        }
        if (ally instanceof Mob mob) {
            mob.setNoAi(true); // 关掉 AI：光清目标挡不住 女仆框架 的 Brain 下一拍重新索敌
            mob.setTarget(null);
            mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.LOOK_TARGET);
            mob.getBrain().eraseMemory(MemoryModuleType.PATH);
            mob.getNavigation().stop();
        }
    }

    /**
     * R1586：友方被定住要通知它的主人——直接发到主人客户端，不进语音队列，
     * 所以既不吃 2 秒总闸，也不受 40 格距离限制。
     */
    private void notifyAllyRetired(LivingEntity ally) {
        if (ally == null || this.level().isClientSide
                || !(ally instanceof OwnableEntity ownable)) {
            return;
        }
        if (ownable.getOwner() instanceof Player player) {
            player.sendSystemMessage(angelSay(Component.translatable(
                    "chat.maid_smart.angel.allyRetired", ally.getName())));
        }
    }

    /** 每拍把锁住的友方重新钉回锚点 */
    private void tickRetiredAllies(ServerLevel server) {
        if (this.retiredAllies.isEmpty()) {
            return;
        }
        // R1376：锁定前提是「天使存活且处于战斗段」；不满足就全部解锁
        if (!this.isAlive() || this.dying || !this.getPhase().combat()) {
            this.releaseRetiredAllies(server);
            return;
        }
        var iterator = this.retiredAllies.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            // 已经按「天使不再战斗」被看门狗解开的：本地也抹掉，别在战区重新把人家锁上
            if (!AngelRules.isRetired(entry.getKey())) {
                iterator.remove();
                continue;
            }
            Entity entity = server.getEntity(entry.getKey());
            if (!(entity instanceof LivingEntity ally)) {
                continue; // 区块没加载：先留着记录，等它加载（或看门狗按前提解锁）
            }
            if (!ally.isAlive()) {
                AngelRules.unmarkRetired(ally);
                iterator.remove();
                continue;
            }
            RetiredAlly state = entry.getValue();
            this.freezeAlly(ally);
            if (ally.position().distanceToSqr(state.x, state.y, state.z) > 0.05D) {
                ally.setPos(state.x, state.y, state.z);
            }
        }
    }

    /**
     * R1523：不再钳接近速度——旧版对任意距离都把朝目标的接近速度压到 0.35 格/拍，
     * 第 6 段整段飞行看起来像悬停。现在只在飞行中贴到目标 6 格内时，把自己沿
     * 背离方向弹开；其余时间她按自己的飞行速度走。
     */
    private void tickRangedRepel() {
        if (this.repelCd > 0) {
            this.repelCd--;
            return;
        }
        if (!this.isFallFlying() || this.getPhase().index() < AngelRules.RANGED_PHASE) {
            return;
        }
        LivingEntity target = this.getTarget();
        if (target == null || !target.isAlive() || this.isSpentTarget(target)) {
            return;
        }
        double dx = this.getX() - target.getX();
        double dz = this.getZ() - target.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d >= AngelRules.RANGED_STANDOFF) {
            return;
        }
        double nx;
        double nz;
        if (d < 1.0E-4D) {
            double a = this.getRandom().nextDouble() * Math.PI * 2.0D;
            nx = Math.cos(a);
            nz = Math.sin(a);
        } else {
            nx = dx / d;
            nz = dz / d;
        }
        Vec3 motion = this.getDeltaMovement();
        this.setDeltaMovement(nx * REPEL_PUSH, Math.max(motion.y, 0.16D), nz * REPEL_PUSH);
        this.repelCd = REPEL_COOLDOWN;
    }

    /**
     * 战斗结束：把锁住的友方还原。还原逻辑与快照统一在 {@link AngelRules#releaseRetired}，
     * 看门狗（{@link AngelRules#onLevelTick}）走的是同一份——天使被打死 / 被卸载时也能解锁。
     */
    private void releaseRetiredAllies(ServerLevel server) {
        for (var entry : this.retiredAllies.entrySet()) {
            AngelRules.releaseRetired(server, entry.getKey());
        }
        this.retiredAllies.clear();
    }

    // ---------------------------------------------------------------- 每 tick 服务端逻辑

    private int freezeProbeAt = -1000;
    private int removeProbeAt = -1000;

    /** R1463：卡死定位探针——阶段/复活计数/速度/装备/重锤/空战状态一屏打全。 */
    private void freezeProbe(String stage, boolean force) {
        if (this.level().isClientSide) {
            return;
        }
        try {
            int now = this.tickCount;
            if (!force && now - this.freezeProbeAt < 200) {
                return;
            }
            this.freezeProbeAt = now;
            String task = this.getTask() == null || this.getTask().getUid() == null
                    ? "无" : this.getTask().getUid().toString();
            String target = this.getTarget() == null ? "无"
                    : this.getTarget().getType() + "#" + this.getTarget().getId();
            String main = this.getMainHandItem().isEmpty() ? "空"
                    : this.getMainHandItem().getCount() + "x" + this.getMainHandItem().getItem();
            String off = this.getOffhandItem().isEmpty() ? "空"
                    : this.getOffhandItem().getCount() + "x" + this.getOffhandItem().getItem();
            String chest = this.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty()
                    ? "空" : this.getItemBySlot(
                    net.minecraft.world.entity.EquipmentSlot.CHEST).getItem().toString();
            com.maidsmart.tool.PromaidLog.log("天使卡死", stage
                    + " t=" + now + " phase=" + this.getPhase().index()
                    + " next=" + this.nextPhaseIndex()
                    + " rev=" + this.isReviving() + "/" + this.reviveTicks
                    + " intro=" + this.intro + " dying=" + this.dying
                    + " bye=" + this.farewell + " leave=" + this.leaving
                    + " hp=" + this.getHealth() + "/" + this.getMaxHealth()
                    + " pos=" + fmt3(this.getX(), this.getY(), this.getZ())
                    + " vel=" + fmt3(this.getDeltaMovement().x, this.getDeltaMovement().y,
                    this.getDeltaMovement().z)
                    + " ground=" + this.onGround()
                    + " glide=" + com.maidsmart.combat.MaidFlightKit.isGliding(this)
                    + " leap=" + com.maidsmart.combat.MaidMaceSmashBehavior.isLeaping(this)
                    + " flight=" + com.maidsmart.combat.MaidFlightCombatBehavior.isEngaged(this)
                    + " self=" + com.maidsmart.combat.SelfPreservationBehavior.isSelfPreserving(this)
                    + " water=" + com.maidsmart.combat.WaterClutchBehavior.isPending(this)
                    + " seat=" + this.isPassenger()
                    + " task=" + task + " target=" + target
                    + " main=" + main + " off=" + off + " chest=" + chest);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.freezeProbe", ignored);
        }
    }

    private static String fmt3(double x, double y, double z) {
        return String.format(java.util.Locale.ROOT, "%.2f/%.2f/%.2f", x, y, z);
    }

    /** R1463：外模移除时带栈，直接看出是谁在 discard 她。 */
    private static String probeStack() {
        StackTraceElement[] st = new Throwable().getStackTrace();
        StringBuilder sb = new StringBuilder();
        for (int i = 2; i < st.length && i < 14; i++) {
            sb.append("\n    at ").append(st[i]);
        }
        return sb.toString();
    }

    private boolean noAiBlockedLogged;

    /** R1465：外模（旧模型 的 wounded）会关她的 AI；天使拒绝 NoAI，并摘掉该标签。 */
    @Override
    public void setNoAi(boolean noAi) {
        if (noAi) {
            if (this.getTags().contains("wounded")) {
                this.removeTag("wounded");
            }
            if (!this.noAiBlockedLogged) {
                this.noAiBlockedLogged = true;
                com.maidsmart.tool.PromaidLog.log("天使NoAI", "已拦截 setNoAi(true) id="
                        + this.getId() + " uuid=" + this.getUUID()
                        + " phase=" + this.getPhase().index() + " rev=" + this.isReviving()
                        + " tags=" + this.getTags() + " 栈=" + probeStack());
            }
            return;
        }
        super.setNoAi(false);
    }

    /** R1522：切磋领域（开战位置为中心，128 格）。 */
    private static final double DUEL_DOMAIN = 128.0D;
    /** R1577：她的活动边界比可见球面再收 5 格（客户端插值拖后 3 拍，贴线拦会被看成飞出结界） */
    private static final double DOMAIN_WALL_INSET = 5.0D;
    /** R1589：领域 = 本段活动半径：1~3 段 64，第 4 段「天启羽化」起 128。 */
    private static final double ARENA_EARLY = 64.0D;
    private static final double ARENA_LATE = 128.0D;
    /** R1589：领域长大的窗口——复活最后 3 秒（与 BGM 预淡出同一段）。 */
    private static final int DOMAIN_GROW_TICKS = 60;
    /** R1589：脱战后缓降的剩余拍数（落地前免疫坠落伤害）。 */
    private int softLandTicks;
    /** R1722：本场切磋是否已经说过鞘翅彩蛋（回零态时复位）。 */
    private boolean elytraEggSaid;
    /** R1590：上一拍收尾的位置——用来抓「tick 结束之后谁又把她搬走了」。 */
    private double domEndX;
    private double domEndY;
    private double domEndZ;
    private boolean domEndSet;

    private boolean domainSet;
    /** R1577：本场战斗的领域锚点是否已取过——中途补开领域时不再改中心 */
    private boolean domainAnchored;
    /** R1577：连续贴墙拍数；满 20 拍往中心内推一次，免得一直顶着墙像卡死 */
    private int domainPinnedTicks;
    private double domainX;
    private double domainY;
    private double domainZ;

    /** R1730：寻回档案归属（避免重复打同一行日志） */
    private java.util.UUID locatorKeptFor;
    /** R1730：一世界一只的裁定已完成（不再反复检查） */
    private boolean oneAngelDecided;
    /** R1874：首拍把 UUID/维度/坐标登记进 AngelPresence（restore 与补生成都靠它）。 */
    private boolean presenceTracked;
    /** R1730：拦截提示限频（60 拍内同一条只播一次） */
    private static long spawnBlockedSaidAt = -1000L;
    /** R1519：第 4 段起无目标满这么多拍（20 拍 = 1 秒）才转向风眼。 */
    private static final int TORNADO_RETURN_TICKS = 20;
    private int noTargetTicks;

    /** R1730：已加载实体里的另一只她（只看已加载，不碰区块——入世界事件里不许加载区块）。 */
    static EntityBulletAngel otherLoadedAngel(EntityBulletAngel self) {
        try {
            if (!(self.level() instanceof ServerLevel level) || level.getServer() == null) {
                return null;
            }
            // R1842：坛天使只和同维度（坛维度）的另一只互斥；旧主世界坛天使不阻止新坛生成。
            boolean altarSpawn = self.isAltarAnchored();
            for (ServerLevel other : level.getServer().getAllLevels()) {
                for (EntityBulletAngel angel : other.getEntities(
                        net.minecraft.world.level.entity.EntityTypeTest.forClass(EntityBulletAngel.class),
                        e -> true)) {
                    // R1624：退场中的她也算「已存在」——退场中放新召唤出过双天使 bug（R1592 口径废除）
                    if (angel != self && angel.isAlive()) {
                        if (!altarSpawn || other == level) {
                            return angel;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
        return null;
    }

    /** R1730：世界里「另一只」她——已加载的另一只优先；没有就按寻回档案把区块拉起来找。 */
    private EntityBulletAngel otherAngelInWorld() {
        EntityBulletAngel loaded = otherLoadedAngel(this);
        if (loaded != null) {
            return loaded;
        }
        if (!(this.level() instanceof ServerLevel level)) {
            return null;
        }
        return recordedAngel(level);
    }

    /**
     * R1730：按寻回档案把她捞出来——档案记的维度 + 区块同步拉起，按 UUID 找。
     * 区块是这一拍刚拉起来的话，读档实体要等本拍末尾才进世界，那就返回 null
     * （首拍闸会原地等几拍，别急着判她没了）。
     */
    static EntityBulletAngel recordedAngel(ServerLevel here) {
        try {
            var server = here.getServer();
            if (server == null) {
                return null;
            }
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            if (rec == null || rec.dim == null || rec.uuid == null) {
                return null;
            }
            for (ServerLevel level : server.getAllLevels()) {
                if (!rec.dim.equals(level.dimension().location().toString())) {
                    continue;
                }
                level.getChunk(((int) rec.x) >> 4, ((int) rec.z) >> 4);
                net.minecraft.world.entity.Entity found = level.getEntity(rec.uuid);
                return found instanceof EntityBulletAngel angel && angel.isAlive() ? angel : null;
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
        return null;
    }

    /** R1730：寻回档案里记的她的 UUID（只读存档，不加载区块）。 */
    static java.util.UUID recordedUuid(ServerLevel here) {
        try {
            var server = here.getServer();
            if (server == null) {
                return null;
            }
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            return rec == null ? null : rec.uuid;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
            return null;
        }
    }

    /** R1730：档案落空 → 清掉，下次召唤不再被挡。 */
    static void clearRecordedAngel(ServerLevel here) {
        try {
            var server = here.getServer();
            if (server == null) {
                return;
            }
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            if (rec != null && (rec.dim != null || rec.uuid != null)) {
                rec.dim = null;
                rec.uuid = null;
                rec.setDirty();
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
    }

    /** R1882：寻回档案是否还指着坛维度里的一只她（只读，不加载区块）。 */
    static boolean recordedAngelInAltar(net.minecraft.server.MinecraftServer server) {
        if (server == null) {
            return false;
        }
        try {
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            return rec != null && rec.uuid != null
                    && AngelAltar.DIMENSION_ID.toString().equals(rec.dim);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.recordedAngelInAltar", t);
            return false;
        }
    }

    /**
     * R1882：等待窗口结束后，寻回档案若还指着坛维度里一只已经找不到的她，清掉。
     * 不清的话，新补生成的那只 {@code noteLocator} 会认为档案属于别人而拒绝登记，
     * 档案就永远停在失效 UUID 上。只清坛维度，旧主世界天使的档案不动。
     */
    static void clearRecordedAngelIfAltar(net.minecraft.server.MinecraftServer server) {
        if (server == null) {
            return;
        }
        try {
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            if (rec != null && rec.uuid != null
                    && AngelAltar.DIMENSION_ID.toString().equals(rec.dim)) {
                rec.dim = null;
                rec.uuid = null;
                rec.setDirty();
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.clearRecordedAngelIfAltar", t);
        }
    }

    /**
     * R1730：另一只在世且离所有玩家 >128 格 → 把她召回最近的玩家身边（档案同步更新），
     * 本次召唤作废；还有人在她身边 → 不动她，只作废本次召唤。
     * 旧版 R1582 是把远处的她**删掉**给新召唤让位——她那场打不完的战斗状态就这么被弄丢的。
     */
    private boolean recallAngelIfFar(EntityBulletAngel other) {
        if (!(this.level() instanceof ServerLevel level)) {
            return false;
        }
        if (nearestPlayerDistSqr((ServerLevel) other.level(), other) <= 128.0D * 128.0D) {
            return false;
        }
        Player target = this.nearestPlayerToSelf();
        if (target == null) {
            target = other.nearestPlayerToSelf();
        }
        if (target == null) {
            return false;
        }
        other.summonTo(target);
        other.noteLocator();
        other.notifySpawnSummoned();
        return true;
    }

    /**
     * R1730：读档副本若与在世的另一只并存，下一拍让她退场（档案主优先）。
     * 入世界事件里 discard 是世界写操作——NeoForge 文档明说会死锁，且读档实体
     * 取消不掉 → 每拍重新触发一次，表现就是提示刷屏。所以排到下一拍再动手。
     */
    void deferSpawnBlockedDiscard(ServerLevel level) {
        var server = level.getServer();
        if (server == null) {
            return;
        }
        server.execute(() -> {
            try {
                if (!this.isAlive() || this.isRemoved()
                        || !(this.level() instanceof ServerLevel here)) {
                    return;
                }
                EntityBulletAngel other = otherLoadedAngel(this);
                if (other == null) {
                    return; // 没有第二只：不是重复
                }
                java.util.UUID owner = recordedUuid(here);
                if (owner != null && owner.equals(this.getUUID())) {
                    return; // 我是档案主：留下的是我
                }
                if (owner == null && this.getUUID().compareTo(other.getUUID()) < 0) {
                    return; // 没有档案：UUID 小的那只留下
                }
                com.maidsmart.tool.PromaidLog.log("枪弹天使",
                        "读档重复 → 已让她退场（档案主优先，保留 id=" + other.getId() + "）");
                this.discardAsSpawnBlocked();
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
            }
        });
    }


    /**
     * R1644：未加载区块里放下的第二只会随区块加载复活——首拍闸只拦「新生成」，
     * 读档进来的副本（loadedFromDisk=true）不走那条路。这里定期收一次：
     * 多只同时在场时只留一只（优先留离玩家最近、不在退场中的那只）。
     */
    private void sweepDuplicateAngels() {
        if (!(this.level() instanceof ServerLevel here) || this.level().isClientSide) {
            return;
        }
        var server = here.getServer();
        if (server == null) {
            return;
        }
        java.util.List<EntityBulletAngel> all = new java.util.ArrayList<>();
        // R1842：坛天使与旧主世界天使允许并存——坛天使只收坛维度内的重复；
        // 旧天使也不许跨维度把新坛天使收掉。
        boolean altarSweep = this.isAltarAnchored();
        for (ServerLevel other : server.getAllLevels()) {
            if (altarSweep && other != here) {
                continue;
            }
            for (Entity entity : other.getAllEntities()) {
                if (entity instanceof EntityBulletAngel angel
                        && angel.isAlive() && !angel.isRemoved()
                        && (altarSweep || !AngelAltar.isAltarDimension(other))) {
                    all.add(angel);
                }
            }
        }
        if (all.size() <= 1) {
            return;
        }
        // R1730：档案主优先——重复收拢只收非档案主的那只，档案主不再被误收
        java.util.UUID recordOwner = this.level() instanceof ServerLevel sweepLevel
                ? recordedUuid(sweepLevel) : null;
        all.sort((a, b) -> {
            boolean ao = recordOwner != null && recordOwner.equals(a.getUUID());
            boolean bo = recordOwner != null && recordOwner.equals(b.getUUID());
            if (ao != bo) {
                return ao ? -1 : 1;
            }
            boolean ae = a.dying || a.farewell || a.leaving;
            boolean be = b.dying || b.farewell || b.leaving;
            if (ae != be) {
                return ae ? 1 : -1;
            }
            double ad = nearestPlayerDistSqr((ServerLevel) a.level(), a);
            double bd = nearestPlayerDistSqr((ServerLevel) b.level(), b);
            if (ad != bd) {
                return ad < bd ? -1 : 1;
            }
            return a.getUUID().compareTo(b.getUUID());
        });
        EntityBulletAngel keeper = all.get(0);
        for (EntityBulletAngel angel : all) {
            if (angel == keeper) {
                continue;
            }
            angel.setGuardSelfRemoving(true);
            try {
                angel.discard();
            } finally {
                angel.setGuardSelfRemoving(false);
            }
            com.maidsmart.angel.AngelUnwindHeal.forget(angel);
            com.maidsmart.tool.PromaidLog.log("枪弹天使", "多只天使在场 → 收掉重复的一只（保留 id="
                    + keeper.getId() + " uuid=" + keeper.getUUID()
                    + "，移除 id=" + angel.getId() + " uuid=" + angel.getUUID()
                    + " phase=" + angel.getPhase().index() + "）");
        }
    }

    /** R1581：她到最近活玩家的距离平方（没有玩家 = 无穷大）。 */
    private static double nearestPlayerDistSqr(ServerLevel level, Entity angel) {
        double best = Double.MAX_VALUE;
        for (Player player : level.players()) {
            if (!player.isAlive()) {
                continue;
            }
            best = Math.min(best, player.distanceToSqr(
                    angel.getX(), angel.getY(), angel.getZ()));
        }
        return best;
    }

    /** R1561：世界里是否已有更早存在的天使（实体 id 更小）；只用于拦本次新生成。 */
    /** R1830：保险恢复专用强制移除——绕过 remove() 的外模拦截与自愈登记。 */
    public void forceRemoveForRestore() {
        this.setGuardSelfRemoving(true);
        this.setGuardRestoreRemoved(true);
        try {
            com.maidsmart.angel.AngelUnwindHeal.forget(this);
            this.clearLocator();
            this.discard();
        } finally {
            this.setGuardSelfRemoving(false);
        }
    }

    /** R1858：已由 restore / 生成拦截永久清场——自愈逻辑必须放行，不能再登记回世界。 */
    public boolean isRestoreRemoved() {
        return this.guardRestoreRemovedFlag();
    }

    /** R1564：生成拦截专用退场——静默消失，绝不触发 forcedLeave 语音/掉书那条拦截链。 */
    public void discardAsSpawnBlocked() {
        this.setGuardSelfRemoving(true);
        this.setGuardRestoreRemoved(true);
        try {
            com.maidsmart.angel.AngelUnwindHeal.forget(this);
            this.discard();
        } finally {
            this.setGuardSelfRemoving(false);
        }
    }

    /** R1600：刷怪蛋把在世的她召回身边时广播一句。 */
    private void notifySpawnSummoned() {
        try {
            if (this.level() instanceof ServerLevel level) {
                var line = net.minecraft.network.chat.Component.translatable(
                        "chat.maid_smart.angel.spawnSummoned");
                for (Player player : level.players()) {
                    player.displayClientMessage(line, false);
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
    }

    /** R1600：离这次生成点最近的活玩家（任意距离）——刷怪蛋召回的对象。 */
    private Player nearestPlayerToSelf() {
        Player best = null;
        double bestSqr = Double.MAX_VALUE;
        if (this.level() instanceof ServerLevel level) {
            for (Player player : level.players()) {
                if (!player.isAlive() || player.isSpectator()) {
                    continue;
                }
                double d = player.distanceToSqr(this.getX(), this.getY(), this.getZ());
                if (d < bestSqr) {
                    bestSqr = d;
                    best = player;
                }
            }
        }
        return best;
    }

    /** R1600：把她的位置写进寻回档案（存档持久化；区块卸载了也能按图索骥）。 */
    void noteLocator() {
        try {
            if (!(this.level() instanceof ServerLevel level)
                    || this.isRemoved() || this.dying || this.farewell || this.leaving) {
                return;
            }
            var server = level.getServer();
            if (server == null) {
                return;
            }
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            // R1730：档案属于另一只她 → 不抢。抢了就等于把「世界只有一只」的唯一凭证
            // 改写成后来的这只，原来那只从此查无此人——双天使的根源之一。
            if (rec.uuid != null && !rec.uuid.equals(this.getUUID())) {
                if (!rec.uuid.equals(this.locatorKeptFor)) {
                    this.locatorKeptFor = rec.uuid;
                    com.maidsmart.tool.PromaidLog.log("枪弹天使",
                            "寻回档案属于另一只她（uuid=" + rec.uuid + "），不去覆盖");
                }
                return;
            }
            rec.dim = level.dimension().location().toString();
            rec.uuid = this.getUUID();
            rec.x = this.getX();
            rec.y = this.getY();
            rec.z = this.getZ();
            rec.setDirty();
            AngelPresence.track(level, this);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
    }

    /** R1600：她彻底退场 → 清空寻回档案，档案不会指向已消失的她。 */
    void clearLocator() {
        try {
            if (!(this.level() instanceof ServerLevel level)) {
                return;
            }
            var server = level.getServer();
            if (server == null) {
                return;
            }
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            rec.dim = null;
            rec.uuid = null;
            rec.setDirty();
            AngelPresence.forget(server, this.getUUID());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
    }

    /**
     * R1600：全域寻回（三层兜底，任何情况下都能找到她）——
     * ① 全维度已加载实体扫描（±3.0E7 大盒）；② 查寻回档案 → 同步加载她所在区块 →
     * 按 UUID 把她捞回来。返回在世且未在退场的她；找不到返回 null。
     */
    /** R1765：场上另一只活体天使（排除自己与 dying/farewell/leaving）。 */
    private EntityBulletAngel findOtherLiveAngel() {
        if (!(this.level() instanceof ServerLevel here)) {
            return null;
        }
        var server = here.getServer();
        if (server == null) {
            return null;
        }
        EntityBulletAngel best = null;
        for (ServerLevel level : server.getAllLevels()) {
            for (net.minecraft.world.entity.Entity e : level.getAllEntities()) {
                if (e == this || !(e instanceof EntityBulletAngel angel)
                        || !angel.isAlive() || angel.dying || angel.farewell
                        || angel.leaving) {
                    continue;
                }
                if (best == null || angel.tickCount > best.tickCount
                        || (angel.tickCount == best.tickCount
                        && angel.getUUID().compareTo(best.getUUID()) < 0)) {
                    best = angel;
                }
            }
        }
        return best;
    }

    /** R1765：档案里记着的那只还活着吗——活着那只不在加载区时用它认重。 */
    private EntityBulletAngel recordedOtherAngel(ServerLevel here) {
        try {
            java.util.UUID recorded = recordedUuid(here);
            if (recorded == null || recorded.equals(this.getUUID())) {
                return null;
            }
            EntityBulletAngel located = recordedAngel(here);
            if (located != null && located != this && located.isAlive()
                    && !located.dying && !located.farewell && !located.leaving) {
                return located;
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.recordedOtherAngel", t);
        }
        return null;
    }

    /**
     * R1830：保险恢复前清场——无论她活着、退场中还是档案里还记着，全部移除，
     * 再由 {@code AngelAltar.restoreAngel} 在坛心重新生成一只。
     */
    public static int removeAll(net.minecraft.world.level.Level any) {
        int removed = 0;
        try {
            if (!(any instanceof ServerLevel here)) {
                return 0;
            }
            var server = here.getServer();
            if (server == null) {
                return 0;
            }
            // R1857：直接扫每个维度的实体表，不再依赖 MaidRoster 的 20 拍缓存——
            // 同一秒内连续 restore 时，旧缓存看不到刚生成的那只，会留下重复天使。
            for (ServerLevel level : server.getAllLevels()) {
                for (EntityBulletAngel angel : level.getEntities(
                        net.minecraft.world.level.entity.EntityTypeTest.forClass(EntityBulletAngel.class),
                        e -> true)) {
                    if (!angel.isRemoved()) {
                        angel.forceRemoveForRestore();
                        removed++;
                    }
                }
            }
            // R1874：按在场档案逐条加载区块再摘一次——未加载区块里的重复也能清掉
            removed += AngelPresence.removeAll(server);
            ServerLevel store = server.overworld();
            if (store != null) {
                AngelLocator rec = store.getDataStorage().computeIfAbsent(
                        new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                                AngelLocator::new, AngelLocator::load, null),
                        AngelLocator.NAME);
                rec.dim = null;
                rec.uuid = null;
                rec.setDirty();
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel.removeAll", t);
        }
        return removed;
    }

    public static EntityBulletAngel findAnyAngel(net.minecraft.world.level.Level any) {
        try {
            if (!(any instanceof ServerLevel here)) {
                return null;
            }
            var server = here.getServer();
            if (server == null) {
                return null;
            }
            // R1842：优先找坛维度里的那只，避免旧主世界坛天使抢到 restore / 召唤 / 切磋入口。
            ServerLevel altar = AngelAltar.altarLevel(server);
            if (altar != null) {
                for (net.minecraft.world.entity.Entity e : altar.getAllEntities()) {
                    if (e instanceof EntityBulletAngel angel
                            && angel.isAlive() && !angel.dying && !angel.farewell
                            && !angel.leaving) {
                        return angel;
                    }
                }
            }
            for (ServerLevel level : server.getAllLevels()) {
                // R1755：getAllEntities 直取——巨型 AABB 的分块查询在 1.21.1 会漏实体
                for (net.minecraft.world.entity.Entity e : level.getAllEntities()) {
                    if (e instanceof EntityBulletAngel angel
                            && angel.isAlive() && !angel.dying && !angel.farewell
                            && !angel.leaving) {
                        return angel;
                    }
                }
            }
            AngelLocator rec = server.overworld().getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AngelLocator::new, AngelLocator::load, null),
                    AngelLocator.NAME);
            if (rec == null || rec.dim == null || rec.uuid == null) {
                return null;
            }
            // R1730：档案捞取统一走 recordedAngel（区块同步拉起 + 按 UUID 找）
            EntityBulletAngel located = recordedAngel(here);
            if (located != null && !located.dying && !located.farewell && !located.leaving) {
                com.maidsmart.tool.PromaidLog.log("枪弹天使",
                        "寻回档案生效：区块已同步加载，按 UUID 找回了她");
                return located;
            }
            return null;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
            return null;
        }
    }

    /**
     * R1624：退场中的她（死亡动画 / 送别 / 升天离场）——生成闸门把她们也算「已存在」。
     * R1592 曾让位给新召唤，实机出过双天使 bug；本轮改回「正在退场不允许生成」。
     */
    public static EntityBulletAngel findDepartingAngel(net.minecraft.world.level.Level any) {
        try {
            if (!(any instanceof ServerLevel here)) {
                return null;
            }
            var server = here.getServer();
            if (server == null) {
                return null;
            }
            for (ServerLevel level : server.getAllLevels()) {
                // R1755：getAllEntities 直取——巨型 AABB 的分块查询在 1.21.1 会漏实体
                for (net.minecraft.world.entity.Entity e : level.getAllEntities()) {
                    if (e instanceof EntityBulletAngel angel
                            && angel.isAlive() && (angel.dying || angel.farewell
                            || angel.leaving)) {
                        return angel;
                    }
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
            return null;
        }
        return null;
    }

    /** R1600：寻回档案——她最近的位置写进世界存档（嵌套 SavedData，不新增文件）。 */
    public static final class AngelLocator extends net.minecraft.world.level.saveddata.SavedData {
        public static final String NAME = "promaid_angel_locator";
        private String dim = null;
        private java.util.UUID uuid = null;
        private double x;
        private double y;
        private double z;

        public static AngelLocator load(CompoundTag tag,
                                        net.minecraft.core.HolderLookup.Provider provider) {
            AngelLocator rec = new AngelLocator();
            if (tag.contains("dim")) {
                rec.dim = tag.getString("dim");
            }
            if (tag.hasUUID("uuid")) {
                rec.uuid = tag.getUUID("uuid");
            }
            rec.x = tag.getDouble("x");
            rec.y = tag.getDouble("y");
            rec.z = tag.getDouble("z");
            return rec;
        }

        @Override
        public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider provider) {
            if (this.dim != null) {
                tag.putString("dim", this.dim);
            }
            if (this.uuid != null) {
                tag.putUUID("uuid", this.uuid);
            }
            tag.putDouble("x", this.x);
            tag.putDouble("y", this.y);
            tag.putDouble("z", this.z);
            return tag;
        }
    }

    /** R1564：《未知的书稿》掉落的世界级"已掉过"标记——整张存档只掉一张（跨再召唤）。 */
    /** R1722：「反复击败」彩蛋的单一存档计数（存档级，跨召唤/跨维度都算同一份）。 */
    public static final class DuelDefeatFlag extends net.minecraft.world.level.saveddata.SavedData {
        public static final String NAME = "promaid_angel_duel_defeats";
        private int count;

        public static DuelDefeatFlag load(CompoundTag tag,
                                          net.minecraft.core.HolderLookup.Provider provider) {
            DuelDefeatFlag flag = new DuelDefeatFlag();
            flag.count = tag.getInt("count");
            return flag;
        }

        @Override
        public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider provider) {
            tag.putInt("count", this.count);
            return tag;
        }
    }

    /** R1722：记一次切磋败北并返回累计次数（只认玩家挑战场次）。 */
    private int noteDuelDefeat(ServerLevel server) {
        try {
            ServerLevel store = server.getServer().overworld();
            if (store == null) {
                return 0;
            }
            DuelDefeatFlag flag = store.getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            DuelDefeatFlag::new, DuelDefeatFlag::load, null),
                    DuelDefeatFlag.NAME);
            flag.count++;
            flag.setDirty();
            return flag.count;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBulletAngel", ignored);
            return 0;
        }
    }

    /** R1722：反复击败的彩蛋台词——次数分四档，越打越熟。 */
    private static net.minecraft.network.chat.Component repeatDefeatLine(int defeats) {
        String key;
        if (defeats <= 2) {
            key = "chat.maid_smart.angel.repeatDefeat1";
        } else if (defeats == 3) {
            key = "chat.maid_smart.angel.repeatDefeat2";
        } else if (defeats <= 6) {
            key = "chat.maid_smart.angel.repeatDefeat3";
        } else {
            key = "chat.maid_smart.angel.repeatDefeat4";
        }
        return net.minecraft.network.chat.Component.translatable(key);
    }


    public static final class ChapterDropFlag extends net.minecraft.world.level.saveddata.SavedData {
        public static final String NAME = "promaid_angel_chapter_drop";
        private boolean dropped;

        public static ChapterDropFlag load(CompoundTag tag,
                                           net.minecraft.core.HolderLookup.Provider provider) {
            ChapterDropFlag flag = new ChapterDropFlag();
            flag.dropped = tag.getBoolean("dropped");
            return flag;
        }

        @Override
        public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider provider) {
            tag.putBoolean("dropped", this.dropped);
            return tag;
        }
    }

    /** R1730：拦截提示限频——异常循环里每次拦截都广播一句，玩家端就会被反复刷屏。 */
    private static void broadcastSpawnBlocked(net.minecraft.world.level.Level level, String key) {
        try {
            if (!(level instanceof ServerLevel server) || server.getServer() == null) {
                return;
            }
            long now = server.getGameTime();
            if (now - spawnBlockedSaidAt < 60L) {
                return;
            }
            spawnBlockedSaidAt = now;
            net.minecraft.network.chat.Component line =
                    net.minecraft.network.chat.Component.translatable(key);
            for (Player player : server.players()) {
                player.displayClientMessage(line, false);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EntityBulletAngel", t);
        }
    }

    /** R1563b：join 守卫用的提示入口——实体尚未入世界，用事件带来的 level 广播。 */
    public void notifySpawnBlockedOnJoin(net.minecraft.world.level.Level level) {
        broadcastSpawnBlocked(level, "chat.maid_smart.angel.spawnBlocked");
    }

    /** R1563b：拦截生成时给客户端提示——玩家能看懂"为什么叫不出来"。 */
    private void notifySpawnBlocked(boolean recalled) {
        broadcastSpawnBlocked(this.level(), recalled
                ? "chat.maid_smart.angel.spawnRecalled"
                : "chat.maid_smart.angel.spawnBlocked");
    }

    private static boolean enderResolved;
    private static Class<?> enderChainClass;

    /** R1812：奥术锁链实体类（铁魔法可选依赖）——只解析一次；没装就是 null。 */
    private static synchronized Class<?> enderChainClass() {
        if (!enderResolved) {
            enderResolved = true;
            try {
                enderChainClass = Class.forName(
                        "io.redspace.ironsspellbooks.entity.spells.ender_chain.EnderChain");
            } catch (Throwable absent) {
                com.maidsmart.diag.Diag.swallow("AngelCombatPurge.chain", absent);
            }
        }
        return enderChainClass;
    }

    private static java.lang.reflect.Method enderVictim;

    private static java.lang.reflect.Method ENDER_VICTIM() throws Exception {
        if (enderVictim == null) {
            enderVictim = enderChainClass().getMethod("getVictim");
            enderVictim.setAccessible(true);
        }
        return enderVictim;
    }

    /** R1812：进入战斗先洗掉自身所有负面药水与外部控制（铁魔法的奥术锁链等）。 */
    private void purgeCombatDebuffs(ServerLevel server) {
        // ① 负面药水：只删 HARMFUL，正面增益（本模组自己挂的）保留
        for (net.minecraft.world.effect.MobEffectInstance inst
                : new java.util.ArrayList<>(this.getActiveEffects())) {
            if (inst.getEffect().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL) {
                this.removeEffect(inst.getEffect());
            }
        }
        // ② 外部控制实体：奥术锁链（EnderChain）以「受害者是她」为准，直接抹掉
        Class<?> chain = enderChainClass();
        if (chain == null) {
            return;
        }
        for (net.minecraft.world.entity.Entity e
                : server.getEntitiesOfClass(net.minecraft.world.entity.Entity.class,
                        this.getBoundingBox().inflate(24.0D))) {
            if (!chain.isInstance(e)) {
                continue;
            }
            try {
                if (ENDER_VICTIM().invoke(e) == this) {
                    e.discard();
                }
            } catch (Throwable failed) {
                com.maidsmart.diag.Diag.swallow("AngelCombatPurge", failed);
            }
        }
    }

    /** R2045：技能动作/施法期间原地停步：不接收位移、不推进导航。 */
    private boolean holdStillForCast() {
        return this.level() instanceof net.minecraft.server.level.ServerLevel
                && com.maidsmart.angel.AngelRules.duelProtectionFor(this)
                && com.maidsmart.angel.AngelSpellAnimations.isActive(this);
    }

    @Override
    public void travel(net.minecraft.world.phys.Vec3 travelVector) {
        if (this.holdStillForCast()) {
            this.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            return;
        }
        super.travel(travelVector);
    }

    @Override
    public void tick() {
        if (!this.level().isClientSide) {
            this.enforceOwnerLock();
            if (this.holdStillForCast()) {
                if (!this.castPositionLocked) {
                    this.castPositionLocked = true;
                    this.castAnchorX = this.getX();
                    this.castAnchorY = this.getY();
                    this.castAnchorZ = this.getZ();
                }
                this.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                this.fallDistance = 0.0F;
                this.getNavigation().stop();
            } else {
                this.castPositionLocked = false;
            }
            // R2035：自定义受击无敌帧逐拍递减；锁定最大生命值并清掉外部 MAX_HEALTH 改动。
            if (this.customHitIFrameTicks > 0) {
                this.customHitIFrameTicks--;
            }
            this.enforceLockedMaxHealth();
            // R2006：先调和权柄血量并清理外部同步偏移，再恢复位移、报到并保持原区块票。
            this.reconcileVitalCore();
            this.unwindRestore();
            com.maidsmart.angel.AngelUnwindHeal.track(this);
            if (this.level() instanceof ServerLevel vitalServer) {
                this.processExternalRetaliation(vitalServer);
            }
            // R1807：外模写入屏蔽——必须在 super.tick（女仆 MaidTickEvent）之前清一次
            MaidCuteActivityShield.tick(this);
            ExternalStatShield.tick(this);
            AngelExternalGuard.tick(this);
            if (this.isPlayerDuel()) {
                AngelLoadout.stripDuelProjectileProtect(this);
            }
            if (this.isFrostwingActive()) {
                AngelFrostwing.tick(this, this.level().getGameTime());
            }
            // R1812：切磋期间每 5 秒清一次坛内新增方块/液体（不再只在开战与收场）
            if (this.isAltarAnchored() && this.getPhase().combat()
                    && this.level() instanceof net.minecraft.server.level.ServerLevel purgeServer
                    && purgeServer.getGameTime() % 100L == 0L) {
                AngelAltar.sweepNonNative(purgeServer);
            }
            // R1623：传送放行窗口与召回后的回风眼静默期都按拍递减
            if (this.teleportPermitTicks > 0) {
                this.teleportPermitTicks--;
            }
            if (this.tpCooldown > 0) {
                this.tpCooldown--;
            }
            if (this.level() instanceof ServerLevel timeServer) {
                this.tickDuelTime(timeServer);
            }
            // R1883：玩家阵营单位在场时白心计时暂停；天使同时进入临时霸体。
            this.tickDuelAllies();
            this.tickSuperArmor();
            // R1938：切磋每 10 秒给挑战者补白心（1~4 段 2.5 颗/5 点，5~9 段 5 颗/10 点；独立于金苹果/夺器的吸收）
            if (this.isPlayerDuel()) {
                Player heartPlayer = this.challengerPlayer();
                if (heartPlayer != null && !heartPlayer.isSpectator() && !heartPlayer.isCreative()) {
                    if (this.duelAlliesPresent) {
                        // R1883：场上有玩家阵营单位 → 计时冻结，本拍不补也不走表。
                    } else if (this.duelAbsorbCooldown > 0) {
                        this.duelAbsorbCooldown--;
                    } else {
                        AngelRules.grantDuelAbsorption(heartPlayer, this.getPhase().index());
                        this.duelAbsorbCooldown = AngelTuning.duelAbsorbIntervalTicks();
                    }
                }
            } else if (this.duelAbsorbCooldown != 0) {
                this.duelAbsorbCooldown = 0;
            }
            // R1765：出生去重——场上已经有另一只活体天使（刷怪蛋重复召唤 / 存档
            // 重复载入）时，后到的那只自散，同一时刻全场只有一只
            if (!this.spawnDedupChecked) {
                this.spawnDedupChecked = true;
                EntityBulletAngel other = this.findOtherLiveAngel();
                boolean locatedOnly = false;
                if (other == null && this.level() instanceof ServerLevel here) {
                    // R1765：活着的那只不在加载区时按档案认（先只读 UUID，真有别的才拉区块）
                    other = this.recordedOtherAngel(here);
                    locatedOnly = other != null;
                }
                if (other != null && (locatedOnly
                        || other.tickCount > this.tickCount
                        || (other.tickCount == this.tickCount
                        && other.getUUID().compareTo(this.getUUID()) < 0))) {
                    com.maidsmart.tool.PromaidLog.log("枪弹天使",
                            "场上已有天使，重复召唤的自散");
                    this.discardAsSpawnBlocked();
                    return;
                }
            }
            // R1465：NBT/外模残留的 NoAI 每拍清零；天使的 AI 必须常开
            if (this.isNoAi() && this.orbStunTicks <= 0) {
                super.setNoAi(false);
            }
            // R1707：时刻自己灭火——与跳进水里同一口径（clearFire），别人看不到她身上着火
            if (this.getRemainingFireTicks() > 0) {
                this.clearFire();
            }
            // R1721：每 10 拍清一次「女仆框架」记在隐藏格里的手持物——槽空着，下一次进食
            // 记忆就不再把它丢在她脚下（玩家捡到满附魔盾的来源）
            if (this.tickCount % 10 == 0) {
                this.drainHiddenHandMemory();
                this.tickElytraEgg();
            }
            // R1671：受潮 / 沉默计时
            if (this.wetTicks > 0) {
                this.wetTicks--;
            }
            if (this.silenceTicks > 0) {
                this.silenceTicks--;
            }
            // R1677：禁疗——期间任何回血都被拍回上一拍血量（再生效果也直接摘掉）
            if (this.noHealTicks > 0) {
                this.noHealTicks--;
                this.removeEffect(net.minecraft.world.effect.MobEffects.REGENERATION);
                if (this.lastHealthSet && AngelRules.duelProtectionFor(this)
                        && this.getHealth() > this.lastHealth + 0.01F) {
                    this.applyAngelCore(this.lastHealth);
                }
            }
            // R1697：第 9 段时刻监听——任何时刻超过当前上限的血量，每拍削回上限
            if (this.getPhase().index() >= AngelRules.LAST_PHASE
                    && AngelRules.duelProtectionFor(this)
                    && this.getHealth() > this.getMaxHealth()) {
                this.applyAngelCore(this.getMaxHealth());
            }
            this.lastHealth = this.getHealth();
            this.lastHealthSet = true;
            // R1668：风球压制——禁飞禁 AI、原地坐下；结束自动恢复
            if (this.orbStunTicks > 0) {
                this.orbStunTicks--;
                this.setDeltaMovement(0.0D, 0.0D, 0.0D);
                this.getNavigation().stop();
                this.setPose(net.minecraft.world.entity.Pose.SITTING);
                if (this.orbStunTicks <= 0) {
                    this.setNoAi(false);
                    this.setPose(net.minecraft.world.entity.Pose.STANDING);
                    // R1780：定身自然到期同样进入 3 秒禁自愈窗——AI 一恢复就吃金苹果/喝药，
                    // 会把玩家在定身窗口打掉的血量几秒内补回去。
                    this.postStunHealLockUntil = AngelRecoveryRules.postStunHealLockUntil(this.tickCount);
                }
            }
            // R1668：切磋机制点（风球）
            AngelRules.tickDuelMechanics(this);
            // R1561/R1730：一世界一只——档案里的她才算数。区块卸载后她就从已加载实体里
            // 消失，旧版判据（只扫已加载）会漏掉她，第二只就这么混进来的。
            // 档案里的她要等本拍末尾的实体装载才进世界，所以给到 40 拍核对窗口：
            // 核到 → 把她召回（离所有玩家 >128 格）或作废本次召唤；40 拍还落空 →
            // 档案过期，清掉，本次召唤成立。
            if (!this.loadedFromDisk && !this.oneAngelDecided
                    && this.level() instanceof ServerLevel gateLevel) {
                java.util.UUID recordOwner = recordedUuid(gateLevel);
                if (recordOwner != null && !recordOwner.equals(this.getUUID())) {
                    if (this.tickCount >= 40) {
                        this.oneAngelDecided = true;
                        clearRecordedAngel(gateLevel);
                        com.maidsmart.tool.PromaidLog.log("枪弹天使",
                                "寻回档案 40 拍落空 → 判定过期已清档，本次召唤成立");
                    } else {
                        EntityBulletAngel other = this.otherAngelInWorld();
                        if (other == null) {
                            // 档案里的她还没进世界：原地冻住等她（马上会从区块里装载出来）
                            this.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                            this.getNavigation().stop();
                            return;
                        }
                        this.oneAngelDecided = true;
                        boolean recalled = this.recallAngelIfFar(other);
                        com.maidsmart.tool.PromaidLog.log("枪弹天使", recalled
                                ? "一世界一只：已把远处的她召回，本次召唤作废"
                                : "一世界一只：档案里已有她，本次召唤作废");
                        this.notifySpawnBlocked(recalled);
                        this.discardAsSpawnBlocked();
                        return;
                    }
                } else {
                    this.oneAngelDecided = true;
                }
            }
            // R1644：读档副本不走首拍闸——每 100 拍错开扫一次，多只只留一只（档案主优先）。
            if (this.tickCount % 100 == this.getId() % 100) {
                this.sweepDuplicateAngels();
            }
            // R1600：寻回档案——每 100 拍把她的位置写进存档，区块卸载了也能按图索骥找回
            if (this.tickCount % 100L == 0L) {
                this.noteLocator();
            }
            // R1874：进入世界首拍登记在场档案；restore/补生成先查这张表
            if (!this.presenceTracked && this.level() instanceof ServerLevel presenceLevel) {
                this.presenceTracked = true;
                AngelPresence.track(presenceLevel, this);
            }
            // R1505：娃娃拖拽写在 LevelTickEvent.END（我们这拍之后）——非 0 段在物理前撤回
            // R1511：判据改成公开的 和平判据，查询有节流（每 10 拍一次）
            if (this.tickCount % 10 == 0) {
                this.dollHeld = ExternalControl.dollHolds(this);
            }
            if (this.dollHeld && this.getPhase().index() >= 1 && this.selfMotion != null) {
                this.setDeltaMovement(this.selfMotion);
                this.getNavigation().stop();
            }
            com.maidsmart.angel.AngelUnwindHeal.track(this);
            // R1620：每拍把魔女从目标位/记忆里清掉（投弹、TNT、龙卷链路读这两处）
            this.purgeWitchTargets();
            // R1620：离风眼 128 格每拍收回——不依赖领域/龙卷回调是否跑到
            this.teleportSelfIfOutsideSphere();
            if (this.tickCount % 5 == 0) {
                this.tickHorrorPin((ServerLevel) this.level());
                this.tickGhostGuardServer((ServerLevel) this.level());
            }
            // R1515：customServerAiStep 在个别状态（终段飞行等）不派发时发光会断——
            // 实体 tick 一定在跑，这里补续期；R1616 起每拍对一次，饰品清掉当拍就补回。
            this.syncPhaseGlow();
            this.freezeProbe("tick-in", false);
            // R1590：上一拍结束之后又被谁摆到结界外（骑乘 / 外模传送 / 高速位移）——
            // 先记一笔是谁搬的，再收回来，别让 AI 从界外继续跑
            this.domainAfterTickProbe();
            this.teleportSelfIfOutsideSphere();
        }
        super.tick();
        if (!this.level().isClientSide) {
            // R1807：super.tick 里外模刚写完的动画/气泡/状态，再擦一遍
            MaidCuteActivityShield.tick(this);
            ExternalStatShield.tick(this);
            AngelExternalGuard.tick(this);
        }
        // R1790：殉道坛天使 0 态钉在结构中心
        if (!this.level().isClientSide && this.isAltarAnchored()
                && !this.getPhase().combat() && !this.isReviving() && !this.isIntro()
                && !this.dying && !this.farewell && !this.leaving) {
            this.tickAltarAnchor();
            if (this.tickCount % 10 == 0 && this.level() instanceof ServerLevel altarServer) {
                this.tickAltarGreeting(altarServer);
            }
        }
        // R1575：待机坐姿每拍保持，坐下期间不允许导航走动
        if (!this.level().isClientSide && this.idleSit) {
            if (!this.isInSittingPose()) {
                this.setInSittingPose(true);
            }
            this.getNavigation().stop();
        }
        // R1471：姿势切换会重算碰撞箱，这里每拍按放宽后的口径写回一次
        this.wideHitbox = this.getPhase().combat();
        if (this.wideHitbox) {
            this.setBoundingBox(this.makeBoundingBox());
        }
        if (!this.level().isClientSide) {
            // R1465：复活推进放在实体 tick；NoAI/脑被关掉时也能走完
            // R1731：复活链路的异常不许让 reviving 卡死——计数走完就无条件退出复活态
            // 再重试一次收尾（同倒地的口径：先退态、状态包先行，收尾再抛也不影响姿势）。
            if (this.isReviving() && !this.dying) {
                if (this.reviveTicks <= 0) {
                    this.setReviving(false);
                    this.setNoGravity(false);
                    this.setDeltaMovement(0.0D, 0.0D, 0.0D);
                    this.setPose(net.minecraft.world.entity.Pose.STANDING);
                    try {
                        this.finishRevive();
                    } catch (Throwable t) {
                        com.maidsmart.diag.Diag.swallow("天使复活收尾", t);
                    }
                } else {
                    try {
                        this.tickRevive();
                    } catch (Throwable t) {
                        com.maidsmart.diag.Diag.swallow("天使复活", t);
                    }
                }
            }
            // R1773：进食表现交给原版 use 链（startUsingItem → updateUsingItem 的
            // 咀嚼音/碎屑）；不再手动 swing 伪造，否则客户端会选到 swing_hand。
            // R1579：喂食那一口的临时手持到期收掉
            if (this.feedHandUntil > 0 && this.tickCount >= this.feedHandUntil) {
                this.clearFeedHand();
            }
            if (this.externalZeroPending && this.tickCount > this.externalZeroTick) {
                this.externalZeroPending = false;
                if (!this.isReviving() && !this.dying && !this.farewell && !this.leaving
                        && this.getPhase().combat()) {
                    this.resolveLethal(null);
                }
            }
            // R2002：每拍末尾复核位置锚点（含 AI 未运行的定身态）；再清外部致死字段。
            this.tickUnwindAnchor();
            // R1475：被外模写死时抬回活人；R2002 起只还原生命/死亡标记，不推进阶段。
            this.guardForcedDeath();
            // R1565：女仆肢解的爆头/断腿痕迹每拍清空（效果是无限时长挂锚，40 拍擦标签够不着）
            this.scrubDismemberState();
            // R1528：女仆身份防火墙——外模塞进持久化数据的标签/状态定时清空
            if (this.tickCount % 40L == 0L) {
                this.scrubForeignTags();
            }
            // R1841：第 3 段目标已锁定但还在重锤起跳距离外——主动压上去，别原地抽搐
            this.tickPhase3CloseIn();
            // R1519：128 格玩家锚 / 第 4 段回风暴 / 风暴顶高度上限
            if (this.level() instanceof ServerLevel leashServer) {
                this.tickMovementLeash(leashServer);
                this.tickDomain(leashServer);
                this.tickDomainShell(leashServer);
                this.tickFinalPressure(leashServer);
                this.tickIdleSettle(leashServer);
                if (this.tickCount % 10 == 0) {
                    this.tickIdleSit(leashServer);
                }
            }
            // R1514：红外瞄准线要跟手——有目标时 5 拍推一次，其余仍 20 拍
            // R1920：霜翼激活且有目标时也按 5 拍刷新瞄准点，枪身能跟上移动目标。
            // R2061：重锤跃起期间逐拍同步上升/下落状态，进入/离开跃起当拍立即补发。
            int leapVisual = AngelStateNetworking.leapVisualState(this);
            boolean leapVisualChanged = leapVisual != this.maceLeapStateSynced;
            this.maceLeapStateSynced = leapVisual;
            if (leapVisual > 0 || leapVisualChanged
                    || this.tickCount % ((this.laserActive()
                    || (this.isFrostwingActive() && this.getTarget() != null)) ? 5 : 20) == 0) {
                AngelStateNetworking.send(this);
            }
            // R1505：这一拍自己的末速度先存档，供下拍把娃娃注入的分量撤回去；再走外部拖拽对抗
            this.selfMotion = this.getDeltaMovement();
            // R1511：记下这一拍的合法目标——DollPeace 清目标后按它补回
            LivingEntity live = this.getTarget();
            if (live != null && live.isAlive() && live.level() == this.level()) {
                this.dollTarget = live;
            }
            this.tickExternalControl();
            this.flushVoice();
            this.domainMarkTickEnd();
            if (this.castPositionLocked) {
                if (this.holdStillForCast()) {
                    this.setPosInternal(this.castAnchorX, this.castAnchorY, this.castAnchorZ);
                    this.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                    this.fallDistance = 0.0F;
                    this.getNavigation().stop();
                } else {
                    this.castPositionLocked = false;
                }
            }
            this.freezeProbe("tick-out", false);
        } else {
            // R1483：客户端登记龙卷风柱，粒子取光用
            this.publishTornadoGlow();
            // R1707：安全区 / 雨水圈也走同一套满亮取光
            this.publishZoneGlow();
        }
    }

    /**
     * R1519：两条移动约束——每拍服务端跑。R1575 起不再自动拉回玩家身边；
     * 第 4 段起风暴已生成、且连续 1 秒没有目标时，导航指向风眼并补一记水平速度；
     * 重新锁到目标立即放弃（「被索敌抑制」）。
     * 高度超过风暴顶 +128 格时传回风眼，y 取较小值，避免钉在顶上看不见。
     */
    /** R1841：第 3 段重锤起跳的物理可达距离；超出这段就先用导航压上去。 */
    private static final double PHASE3_LEAP_RANGE = 20.0D;

    /**
     * R1841：第 3 段「目标已锁定但还没贴近」——旧口径只等玩家走进 7 格手长，
     * 玩家在锁敌范围内但没贴脸时她站在原地看着，直到玩家靠近才起跳。
     * 这里在 20 格（这一跳物理可达）之外持续补导航，让她主动压上去；
     * 20 格以内交给 MaidMaceSmashBehavior 的起跳猛击。
     */
    private void tickPhase3CloseIn() {
        if (this.dying || this.farewell || this.leaving || this.isReviving() || this.isIntro()) {
            return;
        }
        if (!this.getPhase().combat() || this.getPhase().index() != 3) {
            return;
        }
        LivingEntity locked = this.getTarget();
        if (locked == null || !locked.isAlive() || !this.onGround()) {
            return;
        }
        if (this.distanceTo(locked) <= PHASE3_LEAP_RANGE) {
            return;
        }
        if (this.tickCount % 5 == 0) {
            this.getNavigation().moveTo(locked, 1.0D);
        }
        this.getLookControl().setLookAt(locked, 30.0F, 30.0F);
    }

    private void tickMovementLeash(ServerLevel server) {
        if (this.dying || this.farewell || this.leaving || this.isReviving()
                || this.isIntro() || !this.getPhase().combat()) {
            this.noTargetTicks = 0;
            return;
        }
        int phase = this.getPhase().index();
        if (phase < 4 || !this.tornadoFxSet) {
            this.noTargetTicks = 0;
            return;
        }
        double top = this.tornadoFxY + AngelVfx.tornadoHeight(phase);
        if (this.getY() > top + 128.0D) {
            this.permitTeleport(10);
            this.teleportTo(this.tornadoFxX, Math.min(this.getY(), top), this.tornadoFxZ);
            this.resetPoseAfterTeleport();
            return;
        }
        if (this.getTarget() != null) {
            this.noTargetTicks = 0;
            return;
        }
        if (++this.noTargetTicks < TORNADO_RETURN_TICKS || this.tickCount % 10 != 0) {
            return;
        }
        double dx = this.tornadoFxX - this.getX();
        double dz = this.tornadoFxZ - this.getZ();
        double d = Math.sqrt(dx * dx + dz * dz);
        if (d <= 6.0D) {
            return;
        }
        this.getNavigation().moveTo(this.tornadoFxX, top, this.tornadoFxZ, 1.2D);
        double vy = Math.max(-0.08D, Math.min(0.08D, (top - this.getY()) * 0.02D));
        this.setDeltaMovement(this.getDeltaMovement()
                .add(new Vec3(dx / d * 0.12D, vy, dz / d * 0.12D)));
    }

    // ---------------------------------------------------------------- R1522：切磋领域

    /** 开战：以她此刻的位置为中心展开领域。 */
    private void openDomain() {
        // R1794：正式开战先清掉坛内玩家新增方块与液体
        if (this.isAltarAnchored() && this.level() instanceof ServerLevel sweepServer) {
            AngelAltar.sweepNonNative(sweepServer);
        }
        this.standFromIdleSit();
        // R1577：只有本场第一次展开才重新取中心——中途补开领域沿用原锚点，
        // 否则墙会在战斗里突然挪走，画出来的球和实际范围就对不上。
        boolean reanchor = !this.domainAnchored;
        this.domainSet = true;
        if (reanchor) {
            this.domainX = this.getX();
            this.domainY = this.getY();
            this.domainZ = this.getZ();
            this.domainAnchored = true;
            // R1597：新一场战斗，「神明的力量」对话机会重置
            this.crystalSaid = false;
        }
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
        com.maidsmart.tool.PromaidLog.log("领域", (reanchor ? "展开 半径=" : "补开(沿用锚点) 半径=")
                + (int) this.domainRadius()
                + " 中心=" + (int) this.domainX + "," + (int) this.domainY
                + "," + (int) this.domainZ);
    }

    private void closeDomain() {
        this.dropDome();
        if (this.domainSet) {
            com.maidsmart.tool.PromaidLog.log("领域", "收起");
        }
        this.domainSet = false;
        this.domainAnchored = false;
        if (!this.level().isClientSide) {
            AngelStateNetworking.send(this);
        }
    }

    // ---------------------------------------------------------------- R1591：领域屏障

    /** R1591：每拍铺 / 拆的屏障方块数——128 半径的球壳十几万个，分几十拍铺完。 */
    private static final int DOME_PER_TICK = 2000;
    /** R1591：还没拆完的壳按世界排队——她没了 / 读档了也要接着拆干净。 */
    private static final java.util.Map<ServerLevel, it.unimi.dsi.fastutil.longs.LongArrayList>
            DOME_CLEANUP = new java.util.IdentityHashMap<>();
    /** R1591：正在维持屏障的她（破坏事件按这张表拦）。 */
    private static final java.util.Set<EntityBulletAngel> DOME_OWNERS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet domePlaced =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private final it.unimi.dsi.fastutil.longs.LongArrayList domeTodo =
            new it.unimi.dsi.fastutil.longs.LongArrayList();
    private final it.unimi.dsi.fastutil.longs.LongArrayList domeRemove =
            new it.unimi.dsi.fastutil.longs.LongArrayList();
    private double domeRadius = -1.0D;
    private boolean domeRestoreChecked;

    /** R1591：坐标压成 long（26/26/12，与原版 BlockPos 同款编码）。 */
    private static long domeKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    private static net.minecraft.core.BlockPos domePos(long key) {
        return new net.minecraft.core.BlockPos((int) (key >> 38),
                (int) (key << 52 >> 52), (int) (key << 26 >> 38));
    }

    /** R1591：屏障方块（原版 barrier）——注册表取，避开 SRG 字段名。 */
    private static net.minecraft.world.level.block.Block domeBarrier() {
        return net.minecraft.world.level.block.Blocks.BARRIER;
    }

    /**
     * R1591：球壳坐标——块心到球心距离落在 [r-0.5, r+0.5] 的那一层。
     * 只扫壳，不扫整个球：每层先算环带的内外半径，直接取两段 z，复杂度是表面积。
     */
    private static void buildDomeGeometry(double cx, double cy, double cz, double r,
                                          it.unimi.dsi.fastutil.longs.LongArrayList out) {
        double outer = (r + 0.5D) * (r + 0.5D);
        double inner = Math.max(0.0D, (r - 0.5D) * (r - 0.5D));
        int minY = (int) Math.floor(cy - r - 0.5D);
        int maxY = (int) Math.ceil(cy + r + 0.5D);
        for (int by = minY; by <= maxY; by++) {
            double dy = by + 0.5D - cy;
            double out2 = outer - dy * dy;
            if (out2 <= 0.0D) {
                continue;
            }
            double hOut = Math.sqrt(out2);
            double in2 = inner - dy * dy;
            double hIn = in2 > 0.0D ? Math.sqrt(in2) : 0.0D;
            int minX = (int) Math.floor(cx - hOut - 0.5D);
            int maxX = (int) Math.ceil(cx + hOut + 0.5D);
            for (int bx = minX; bx <= maxX; bx++) {
                double dx = bx + 0.5D - cx;
                double zOut2 = hOut * hOut - dx * dx;
                if (zOut2 <= 0.0D) {
                    continue;
                }
                double zOut = Math.sqrt(zOut2);
                double zIn2 = hIn * hIn - dx * dx;
                double zIn = zIn2 > 0.0D ? Math.sqrt(zIn2) : 0.0D;
                // R1592：端点必须按「格心」取整（ceil 下界 / floor 上界），
                // 旧版用 floor/ceil 会多吃一圈，格子数整整翻倍（128 半径 41 万）
                int z0 = (int) Math.ceil(cz - zOut - 0.5D);
                int z1 = (int) Math.floor(cz - zIn - 0.5D);
                for (int bz = z0; bz <= z1; bz++) {
                    out.add(domeKey(bx, by, bz));
                }
                z0 = (int) Math.ceil(cz + zIn - 0.5D);
                z1 = (int) Math.floor(cz + zOut - 0.5D);
                for (int bz = z0; bz <= z1; bz++) {
                    out.add(domeKey(bx, by, bz));
                }
            }
        }
    }

    /** R1591：收领域 / 她退场——已铺的壳移交给世界队列慢慢拆。 */
    private void dropDome() {
        DOME_OWNERS.remove(this);
        this.domeTodo.clear();
        if (this.domeRadius > 0.0D) {
            this.getPersistentData().remove("PromaidDomeR");
        }
        this.domeRadius = -1.0D;
        if (this.level() instanceof ServerLevel server
                && (!this.domePlaced.isEmpty() || !this.domeRemove.isEmpty())) {
            it.unimi.dsi.fastutil.longs.LongArrayList q = DOME_CLEANUP.computeIfAbsent(
                    server, k -> new it.unimi.dsi.fastutil.longs.LongArrayList());
            q.addAll(this.domeRemove);
            q.addAll(this.domePlaced);
        }
        this.domeRemove.clear();
        this.domePlaced.clear();
    }

    // ---------------------------------------------------------------- R1593：终段压制

    /** R1612：终段托管饰品的持久化键——写进她的 PersistentData，跨存档保留。 */
    private static final String VERDICT_ESCROW_KEY = "PromaidVerdictEscrow";

    /** R1597：终段裁决——每 5 秒禁一件非梦云水晶饰品；水晶女仆触发一次特殊对话。 */
    private void tickFinalPressure(ServerLevel server) {
        if (this.getPhase().index() < AngelRules.LAST_PHASE || !this.domainSet
                || this.dying || this.farewell || this.leaving || this.isReviving()) {
            // R1612：裁决收场（死亡演出 / 送别 / 退场）→ 托管中的饰品原位归还
            if (this.dying || this.farewell || this.leaving) {
                this.returnVerdictEscrow(server);
            }
            return;
        }
        long since = (long) this.tickCount - this.lastPhaseChangeTick;
        // R1597：终段每秒问一次「领域里有没有带梦云水晶的女仆」，问到就说一次
        if (!this.crystalSaid && this.tickCount % 20L == 0L) {
            this.sayIfCrystalMaid(server);
        }
        // R1616：不再禁用 / 夺取女仆饰品——终段压制只保留龙卷风跟随与梦云水晶对话
        if (since % 5L == 0L) {
            this.chaseTornadoVertically();
        }
    }

    /** R1597：终段发现「带梦云水晶的女仆」→ 说一次特殊对话（每场一次）。 */
    private void sayIfCrystalMaid(ServerLevel server) {
        double r = this.domainRadius();
        net.minecraft.world.phys.AABB box = this.getBoundingBox().inflate(r);
        for (com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                : server.getEntitiesOfClass(com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid.class,
                box, e -> true)) {
            if (maid == this || !maid.isAlive()
                    || Math.abs(maid.getX() - this.domainX) > r
                    || Math.abs(maid.getY() - this.domainY) > r
                    || Math.abs(maid.getZ() - this.domainZ) > r) {
                continue;
            }
            if (isDreamCrystalMaid(maid)) {
                this.crystalSaid = true;
                this.voiceNearbyForce(Component.translatable(
                        "chat.maid_smart.angel.crystal"), 40.0D);
                return;
            }
        }
    }

    /** R1597：饰品槽里是否带梦云水晶。 */
    static boolean isDreamCrystalMaid(
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        var baubles = maid.getMaidBauble();
        for (int i = 0; i < baubles.getSlots(); i++) {
            if (isDreamCrystal(baubles.getStackInSlot(i))) {
                return true;
            }
        }
        return false;
    }

    /** R1597：梦云水晶 = maidspell 的 touhou_little_maid_spell:dream_cat_crystal。 */
    static boolean isDreamCrystal(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        if (AngelAddonSupport.isFallbackDreamCatCrystal(stack)) {
            return true;
        }
        net.minecraft.resources.ResourceLocation id =
                net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && "touhou_little_maid_spell".equals(id.getNamespace())
                && "dream_cat_crystal".equals(id.getPath());
    }

    /** R1612：终段裁决收场——托管中的饰品原位归还；槽位被占就塞回她背包，再不行掉在原地。 */
    private void returnVerdictEscrow(ServerLevel server) {
        var tag = this.getPersistentData();
        if (!tag.contains(VERDICT_ESCROW_KEY)) {
            return;
        }
        net.minecraft.nbt.ListTag escrow = tag.getList(VERDICT_ESCROW_KEY, 10);
        int given = 0;
        for (net.minecraft.nbt.Tag item : escrow) {
            if (!(item instanceof net.minecraft.nbt.CompoundTag entry)) {
                continue;
            }
            java.util.UUID maidId = null;
            try {
                maidId = java.util.UUID.fromString(entry.getString("Maid"));
            } catch (IllegalArgumentException ignored) {
                com.maidsmart.diag.Diag.swallow("EntityBulletAngel.escrow", ignored);
            }
            ItemStack stack = ItemStack.parseOptional(this.registryAccess(),
                    entry.getCompound("Item"));
            if (stack.isEmpty()) {
                continue;
            }
            int slot = entry.getInt("Slot");
            net.minecraft.world.entity.Entity found =
                    maidId == null ? null : server.getEntity(maidId);
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid =
                    found instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid m
                            && m.isAlive() ? m : null;
            if (maid != null) {
                var baubles = maid.getMaidBauble();
                if (slot >= 0 && slot < baubles.getSlots()
                        && baubles.getStackInSlot(slot).isEmpty()) {
                    baubles.setStackInSlot(slot, stack);
                    given++;
                    continue;
                }
                ItemStack rest = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(
                        maid.getAvailableBackpackInv(), stack.copy(), false);
                if (rest.isEmpty()) {
                    given++;
                    continue;
                }
                stack = rest;
            }
            double dx = maid != null ? maid.getX() : this.getX();
            double dy = (maid != null ? maid.getY() : this.getY()) + 0.3D;
            double dz = maid != null ? maid.getZ() : this.getZ();
            net.minecraft.world.entity.item.ItemEntity drop =
                    new net.minecraft.world.entity.item.ItemEntity(server, dx, dy, dz, stack);
            server.addFreshEntity(drop);
            given++;
        }
        tag.remove(VERDICT_ESCROW_KEY);
        if (given > 0) {
            com.maidsmart.tool.PromaidLog.log("终段裁决",
                    "裁决收场 → 托管饰品归还 " + given + " 件（原槽位优先，塞不下掉在原地）");
        }
    }

    /** R1597：终段裁决是否生效——最终阶段、领域开着、没在过场演出。 */
    public static boolean finalVerdictOf(EntityBulletAngel angel) {
        return angel != null && !angel.isDying() && !angel.isFarewell() && !angel.isLeaving()
                && !angel.isReviving() && angel.hasDomain()
                && angel.getPhase().index() >= AngelRules.LAST_PHASE;
    }

    /** R1593：终段龙卷风也能从高度上向天使靠拢，不再只跟水平位置。 */
    private void chaseTornadoVertically() {
        // R1679：切磋里风眼始终定桩，连高度都不许动
        if (!this.tornadoFxSet || AngelRules.duelProtectionFor(this)) {
            return;
        }
        double dx = this.getX() - this.tornadoFxX;
        double dy = this.getY() - this.tornadoFxY;
        double dz = this.getZ() - this.tornadoFxZ;
        if (dx * dx + dy * dy + dz * dz < 36.0D) {
            return;
        }
        double oldX = this.tornadoFxX;
        double oldY = this.tornadoFxY;
        double oldZ = this.tornadoFxZ;
        // R1601：终段升降限幅——风眼最多升/降 75 格（以领域锚点为基准）
        double ny = oldY + Math.max(-0.35D, Math.min(0.35D, dy * 0.08D));
        ny = Math.max(this.domainY - TORNADO_VERT_LIMIT,
                Math.min(this.domainY + TORNADO_VERT_LIMIT, ny));
        this.captureTornadoFx(oldX + dx * 0.08D, ny, oldZ + dz * 0.08D);
        this.shiftMiniTornadoes(this.tornadoFxX - oldX, this.tornadoFxY - oldY,
                this.tornadoFxZ - oldZ);
    }

    /** R1593：旧存档残留的领域屏障会把出生点封死——先把身边 3x3x3 的 barrier 清掉。 */
    private void clearSpawnBarriers() {
        if (!(this.level() instanceof ServerLevel server)) {
            return;
        }
        net.minecraft.world.level.block.Block barrier = domeBarrier();
        if (barrier == null) {
            return;
        }
        net.minecraft.core.BlockPos base = this.blockPosition();
        for (int dy = -1; dy <= 2; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    net.minecraft.core.BlockPos pos = base.offset(dx, dy, dz);
                    if (server.isLoaded(pos)
                            && server.getBlockState(pos).getBlock() == barrier) {
                        server.setBlock(pos,
                                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
        }
    }

    /** R1594：结界改立方、不再铺屏障——本拍只负责把历史残留的壳拆干净。 */
    private void tickDomainShell(ServerLevel server) {
        if (!this.domeRestoreChecked) {
            this.domeRestoreChecked = true;
            this.restoreStaleDome(server);
        }
        if (!this.domainSet) {
            this.dropDome();
            return;
        }
        net.minecraft.world.level.block.Block barrier = domeBarrier();
        if (barrier == null) {
            return;
        }
        int budget = DOME_PER_TICK;
        while (budget > 0 && !this.domeRemove.isEmpty()) {
            long key = this.domeRemove.removeLong(this.domeRemove.size() - 1);
            budget--;
            if (this.domePlaced.remove(key)) {
                this.clearDomeBlock(server, key, barrier);
            }
        }
    }

    /** R1594：连续空中且无下落速度的拍数（落位看门狗用）。 */
    private int airIdleTicks;
    /** R1596：落位日志节流。 */
    private long settleLogAt;
    /** R1601/R1604：吸附半径全段统一 100 格；客户端的吸附范围球按它画。 */
    public static final double TORNADO_PULL_RADIUS = 100.0D;
    /** R1601：出界半径全段固定 128 格（离开风眼即传回）。 */
    private static final double TORNADO_EYE_RETURN = 128.0D;
    /** R1801：殉道坛天使的回收半径；R1803 回退到与普通天使一致的 128 格（越顶另算）。 */
    private static final double TORNADO_EYE_RETURN_ALTAR = 128.0D;
    /** R1601：终段风眼升降限幅（以领域锚点为基准）。 */
    private static final double TORNADO_VERT_LIMIT = 75.0D;

    /**
     * R1594：落位扫描——从脚下往下找第一个「不是空气也不是屏障」的方块，落到它上面。
     * 旧屏障壳、悬空的出生点、读档悬停，全都靠这一条兜底；屏障不算地面（要穿到真地面）。
     */
    private void settleToGround(ServerLevel server) {
        if (server == null) {
            return;
        }
        net.minecraft.world.level.block.Block barrier = domeBarrier();
        net.minecraft.core.BlockPos base = this.blockPosition();
        for (int down = 0; down <= 32; down++) {
            net.minecraft.core.BlockPos pos = base.below(down);
            if (!server.isLoaded(pos)) {
                return; // 区块没加载：不动，等下一轮
            }
            net.minecraft.world.level.block.state.BlockState state = server.getBlockState(pos);
            if (state.isAir()
                    || (barrier != null && state.getBlock() == barrier)) {
                continue; // 空气与屏障壳都不算地面
            }
            // R1797：按碰撞箱顶面落位，不能一律 y+1——台阶/楼梯/玻璃板只占半格，
            // 按整格算会把她放在离地半格处，落地判定永远 false，锚点再钉住就成了永久悬空。
            net.minecraft.world.phys.shapes.VoxelShape shape =
                    state.getCollisionShape(server, pos);
            if (shape.isEmpty()) {
                continue; // 隐形灯等无碰撞方块不算地面
            }
            double y = pos.getY() + shape.max(net.minecraft.core.Direction.Axis.Y);
            if (y < this.getY() - 0.01D) {
                double oldY = this.getY();
                this.permitTeleport(10);
                this.teleportTo(this.getX(), y, this.getZ());
                this.setDeltaMovement(0.0D, 0.0D, 0.0D);
                this.resetFallDistance();
                this.resetPoseAfterTeleport();
                if (this.tickCount - this.settleLogAt >= 20) {
                    this.settleLogAt = this.tickCount;
                    com.maidsmart.tool.PromaidLog.log("落点自愈",
                            "悬空 → 落到脚下 y=" + (int) y + "（原 y=" + (int) oldY
                                    + " noGravity=" + this.isNoGravity() + " glide="
                                    + com.maidsmart.combat.MaidFlightKit.isGliding(this) + "）");
                }
            }
            return;
        }
        // 32 格内没有地面：只恢复重力，让她自己掉
        if (this.isNoGravity()) {
            this.setNoGravity(false);
        }
        com.maidsmart.combat.MaidFlightKit.setGliding(this, false);
    }

    /** R1596：0 态悬停看门狗——生成 / 读档后卡在空中 3 秒就落位；站立残速也算卡住。 */
    private void tickIdleSettle(ServerLevel server) {
        if (this.getPhase().combat() || this.isReviving() || this.dying
                || this.farewell || this.leaving || this.isIntro()) {
            this.airIdleTicks = 0;
            return;
        }
        if (this.onGround() || this.isInWater()) {
            this.airIdleTicks = 0;
            return;
        }
        Vec3 motion = this.getDeltaMovement();
        double horiz = Math.sqrt(motion.x * motion.x
                + motion.z * motion.z);
        // R1596：被按在半空时她带着「站立残速 -0.08」，旧判定（<-0.05 算下落）会永远放行；
        // 真下落（缓降 -0.12~ -0.45）与走动照旧放行。
        if (motion.y < -0.12D || horiz > 0.05D) {
            this.airIdleTicks = 0;
            return;
        }
        // R1596：刚召唤 3 秒内就悬着（魂符/指令召唤不一定走 finalizeSpawn 落位）→ 立刻落位
        if (this.tickCount <= 60L && motion.y > -0.12D && motion.y < 0.08D) {
            this.settleToGround(server);
            return;
        }
        if (++this.airIdleTicks < 60) {
            return;
        }
        this.airIdleTicks = 0;
        this.settleToGround(server);
        com.maidsmart.tool.PromaidLog.log("落点自愈", "0 态悬停 3 秒 → 已落位（vy="
                + (int) (motion.y * 1000.0D) + "‰ noGravity=" + this.isNoGravity()
                + " glide=" + com.maidsmart.combat.MaidFlightKit.isGliding(this) + "）");
    }

    /** R1591：拆一格（只拆自己铺的 barrier）。 */
    private void clearDomeBlock(ServerLevel server, long key,
                                net.minecraft.world.level.block.Block barrier) {
        net.minecraft.core.BlockPos pos = domePos(key);
        if (!server.isLoaded(pos)) {
            return;
        }
        if (server.getBlockState(pos).getBlock() == barrier) {
            server.setBlock(pos,
                    net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /** R1591：上次没来得及拆的壳（崩溃 / 强退）——按存档里的中心与半径排队拆掉。 */
    private void restoreStaleDome(ServerLevel server) {
        var tag = this.getPersistentData();
        if (!tag.contains("PromaidDomeR")) {
            return;
        }
        double r = tag.getDouble("PromaidDomeR");
        if (r > 0.5D) {
            it.unimi.dsi.fastutil.longs.LongArrayList geo =
                    new it.unimi.dsi.fastutil.longs.LongArrayList();
            buildDomeGeometry(tag.getDouble("PromaidDomeX"),
                    tag.getDouble("PromaidDomeY"),
                    tag.getDouble("PromaidDomeZ"), r, geo);
            DOME_CLEANUP.computeIfAbsent(server,
                    k -> new it.unimi.dsi.fastutil.longs.LongArrayList()).addAll(geo);
            com.maidsmart.tool.PromaidLog.log("领域", "发现上次没拆的屏障 → 排队拆除 半径="
                    + (int) r);
        }
        tag.remove("PromaidDomeR");
    }

    /** R1591：世界每拍把拆除队列推进一点——她不 tick 了也能拆干净。 */
    static void drainDomeCleanup(ServerLevel level) {
        it.unimi.dsi.fastutil.longs.LongArrayList q = DOME_CLEANUP.get(level);
        if (q == null || q.isEmpty()) {
            DOME_CLEANUP.remove(level);
            return;
        }
        net.minecraft.world.level.block.Block barrier = domeBarrier();
        int n = Math.min(DOME_PER_TICK, q.size());
        for (int i = 0; i < n; i++) {
            long key = q.removeLong(q.size() - 1);
            net.minecraft.core.BlockPos pos = domePos(key);
            if (!level.isLoaded(pos)) {
                continue;
            }
            if (barrier != null && level.getBlockState(pos).getBlock() == barrier) {
                level.setBlock(pos,
                        net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
            }
        }
        if (q.isEmpty()) {
            DOME_CLEANUP.remove(level);
        }
    }

    /** R1523：领域是否展开 / 中心与半径——客户端渲染球面用（走状态包同步）。 */
    boolean hasDomain() {
        return this.domainSet;
    }

    double domainCenterX() {
        return this.domainX;
    }

    double domainCenterY() {
        return this.domainY;
    }

    double domainCenterZ() {
        return this.domainZ;
    }


    /**
     * R1527/R1577：空气墙对她自己也生效——贴到球面就拦回内侧，绝不停在外面。
     * 墙比画出来的球面再收 {@link #DOMAIN_WALL_INSET} 格，高速飞行时也不会被看成飞出去。
     */
    /**
     * R1590：位置层硬闸——她所有的位移最终都会走 {@code move}，每走完一次就按领域收一次；
     * 旧版只在 tick 尾部收，被外模 / 骑乘 / 高速飞行绕过去就再也追不回来。
     */
    @Override
    public void move(net.minecraft.world.entity.MoverType type, Vec3 motion) {
        super.move(type, motion);
        if (!this.level().isClientSide) {
            this.teleportSelfIfOutsideSphere();
        }
    }

    /** R1590：收尾记位置；下一拍开头比一次。 */
    private void domainMarkTickEnd() {
        if (!this.domainSet) {
            this.domEndSet = false;
            return;
        }
        this.domEndX = this.getX();
        this.domEndY = this.getY();
        this.domEndZ = this.getZ();
        this.domEndSet = true;
    }

    /**
     * R1590：tick 收尾之后位置又变了——领域钳制失效的真正来源。
     * 骑乘按鞍位摆位、外模传送、别处的 setPos 都会在这里现形。
     */
    private void domainAfterTickProbe() {
        if (!this.domEndSet || !this.domainSet) {
            return;
        }
        double dx = this.getX() - this.domEndX;
        double dy = this.getY() - this.domEndY;
        double dz = this.getZ() - this.domEndZ;
        double moved = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (moved < 1.0D) {
            return;
        }
        if (this.tickCount - this.domainBounceAt < 40) {
            return;
        }
        this.domainBounceAt = this.tickCount;
        double ox = this.getX() - this.domainX;
        double oy = this.getY() - this.domainY;
        double oz = this.getZ() - this.domainZ;
        com.maidsmart.tool.PromaidLog.log("领域", "拍外位移 " + (int) moved
                + " 格（tick 结束后被搬）距心=" + (int) Math.sqrt(ox * ox + oy * oy + oz * oz)
                + " 乘客=" + this.isPassenger() + " 阶段=" + this.getPhase().index());
    }

    /** R1775：切磋挑战者是否已跑出风眼 128 格（与天使自身越界同一条回收线）。 */
    private boolean challengerOutsideEye(double eyeX, double eyeY, double eyeZ) {
        if (!this.isPlayerDuel() || this.challenger == null
                || !(this.level() instanceof ServerLevel server)) {
            return false;
        }
        Player player = server.getServer().getPlayerList().getPlayer(this.challenger);
        if (player == null || !player.isAlive() || player.isSpectator()) {
            return false;
        }
        if (!player.level().dimension().equals(server.dimension())) {
            return false;
        }
        double dx = player.getX() - eyeX;
        double dy = player.getY() - eyeY;
        double dz = player.getZ() - eyeZ;
        double r = this.isAltarAnchored() ? TORNADO_EYE_RETURN_ALTAR : TORNADO_EYE_RETURN;
        return dx * dx + dy * dy + dz * dz > r * r;
    }

    /** R1598：她跑出球形领域 → 立刻传回领域中心（阻挡墙暂时下线，只剩这条回收线）。 */
    private void teleportSelfIfOutsideSphere() {
        // R1620：领域或龙卷风任一在场就判——旧版只认领域，空战段可能整段不跑
        if ((!this.domainSet && !this.tornadoFxSet) || this.dying || this.farewell
                || this.leaving || this.isReviving() || this.isIntro()) {
            this.challengerWasOutsideEye = false;
            return;
        }
        // R1601：风眼=龙卷风锚点（没龙卷风时退回领域中心）；离开风眼 128 格立刻传回
        double eyeX = this.tornadoFxSet ? this.tornadoFxX : this.domainX;
        double eyeY = this.tornadoFxSet ? this.tornadoFxY : this.domainY;
        double eyeZ = this.tornadoFxSet ? this.tornadoFxZ : this.domainZ;
        // R1775：玩家跑出同一条 128 格回收线也要立刻把她拉回风眼；只在越界边沿触发一次
        boolean playerOutside = this.challengerOutsideEye(eyeX, eyeY, eyeZ);
        boolean playerJustOut = playerOutside && !this.challengerWasOutsideEye;
        this.challengerWasOutsideEye = playerOutside;
        // R1803：殉道坛天使不得飞出建筑——高出结构顶面时即使还在 128 格内也拉回风眼
        double ceiling = AngelAltar.ceilingY();
        boolean aboveRoof = this.isAltarAnchored() && !Double.isNaN(ceiling)
                && this.getY() > ceiling;
        // R1841：飞出坛体（水平越界 / 掉到坛底以下）同样算越界——立刻拉回风眼并给补偿，
        // 不再等她离风眼 128 格。anchor() 非空才判界，坛未加载时不误触发。
        boolean outsideAltar = false;
        if (this.isAltarAnchored() && this.level() instanceof ServerLevel altarLevel
                && AngelAltar.anchor() != null) {
            int arena = AngelAltar.duelArenaState(altarLevel, this.getX(), this.getY(), this.getZ());
            outsideAltar = arena == AngelAltar.DUEL_OUT_LEFT || arena == AngelAltar.DUEL_BELOW;
        }
        // R1623：召回后的静默期不回风眼——否则刚叫到玩家身边就被扯回去（看起来就是「只回答不传送」）
        // R1775：玩家自己越界的那一拍不受静默期保护，必须当场回收
        // R1841：坛体越界也不受静默期保护
        if (this.tpCooldown > 0 && !playerJustOut && !aboveRoof && !outsideAltar) {
            return;
        }
        double dx = this.getX() - eyeX;
        double dy = this.getY() - eyeY;
        double dz = this.getZ() - eyeZ;
        double r = this.isAltarAnchored() ? TORNADO_EYE_RETURN_ALTAR : TORNADO_EYE_RETURN;
        double d2 = dx * dx + dy * dy + dz * dz;
        if (d2 <= r * r && !playerJustOut && !aboveRoof && !outsideAltar) {
            if (this.tickCount % 100 == 0) {
                com.maidsmart.tool.PromaidLog.log("风眼", "界内 距眼=" + (int) Math.sqrt(d2)
                        + "/" + (int) r + " 源=" + (this.tornadoFxSet ? "龙卷" : "领域"));
            }
            return;
        }
        if (aboveRoof) {
            com.maidsmart.tool.PromaidLog.log("风眼", "坛顶越界 y=" + (int) this.getY()
                    + " > 顶=" + (int) ceiling + " → 拉回");
        } else if (outsideAltar) {
            com.maidsmart.tool.PromaidLog.log("风眼", "飞出坛体 x=" + (int) this.getX()
                    + " y=" + (int) this.getY() + " z=" + (int) this.getZ()
                    + " → 立刻拉回");
        }
        this.permitTeleport(10); // R1623：自己回风眼也要过战斗段的 moveTo 闸
        // R1707：拉回传送的路径——离开点 → 风眼铺一串末影粒子，别看起来像凭空消失
        double trailX = this.getX();
        double trailY = this.getY() + this.getBbHeight() * 0.5D;
        double trailZ = this.getZ();
        this.teleportTo(eyeX, eyeY, eyeZ);
        this.drawPullTrail(this.level(), trailX, trailY, trailZ, eyeX, eyeY + 1.0D, eyeZ);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.resetFallDistance();
        this.resetPoseAfterTeleport();
        // R1745/R1775/R1837：被拉回风眼那一拍给补偿——5 秒抗性 V / 解禁疗（不再补伤害吸收）
        // 抗性在 5 秒窗口内不会被玩家命中摘除（notePlayerHurt 保护），确保这份补偿真正生效
        this.applyEyeReturnRelief();
        if (this.level() instanceof ServerLevel level) {
            this.forceTeleportSync(level);
            // R1622：远距传送按「tp 强传」走——和指令/魂符同一条重同步，补属性表与追踪
            com.maidsmart.command.MaidResyncCommand.scheduleAutoResync(this);
        }
        this.logDomainBounce(Math.sqrt(d2), playerJustOut);
    }

    /**
     * R1707：龙卷风拉回传送的末影粒子线——从离开点沿直线铺到风眼，
     * 让玩家看得出「她是被一条线拽回去的」。最多 64 段，128 格召回也不会刷爆。
     */
    private void drawPullTrail(net.minecraft.world.level.Level level,
                               double sx, double sy, double sz,
                               double ex, double ey, double ez) {
        if (!(level instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        double dx = ex - sx;
        double dy = ey - sy;
        double dz = ez - sz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 0.5D) {
            return;
        }
        int steps = (int) Math.max(8.0D, Math.min(64.0D, dist / 1.2D));
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            com.maidsmart.angel.AngelVfx.send(server,
                    net.minecraft.core.particles.ParticleTypes.PORTAL,
                    sx + dx * t, sy + dy * t, sz + dz * t, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
    }

    /** R1577：出界日志 2 秒最多一条。 */
    private void logDomainBounce(double d, boolean playerOutside) {
        if (this.tickCount - this.domainBounceAt >= 40) {
            this.domainBounceAt = this.tickCount;
            com.maidsmart.tool.PromaidLog.log("风眼", "出界→传回风眼 距眼=" + (int) d
                    + " 源=" + (this.tornadoFxSet ? "龙卷" : "领域")
                    + " 原因=" + (playerOutside ? "玩家越界" : "自身越界")
                    + " 位置=" + (int) this.getX() + "," + (int) this.getY()
                    + "," + (int) this.getZ());
        }
    }

    /** R1618：大位移后主动推一记原版传送包——只等 ServerEntity 的下一次位置包，客户端会慢半拍。 */
    private void forceTeleportSync(ServerLevel server) {
        try {
            net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket packet =
                    new net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket(this);
            for (net.minecraft.server.level.ServerPlayer player : server.players()) {
                player.connection.send(packet);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EntityBulletAngel.tpSync", ignored);
        }
    }

    /** R1596：扩圈（进入空战阶段）前，把领域内的玩家与单位收到领域中心。 */
    private void gatherForDomainGrow(ServerLevel server) {
        this.domainGrowGathered = true;
        double r = arenaRadius(this.getPhase().index());
        double r2 = r * r;
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                this.domainX - r - 2.0D, this.domainY - r - 2.0D, this.domainZ - r - 2.0D,
                this.domainX + r + 2.0D, this.domainY + r + 2.0D, this.domainZ + r + 2.0D);
        int moved = 0;
        java.util.Set<java.util.UUID> movedIds = new java.util.HashSet<>();
        for (LivingEntity entity : server.getEntitiesOfClass(LivingEntity.class, box, e -> true)) {
            if (entity == this || !entity.isAlive() || entity.isSpectator()) {
                continue;
            }
            // R1636：龙卷风/领域聚拢不再传送玩家（只搬女仆与生物）
            if (entity instanceof Player) {
                continue;
            }
            double dx = entity.getX() - this.domainX;
            double dy = entity.getY() - this.domainY;
            double dz = entity.getZ() - this.domainZ;
            if (dx * dx + dy * dy + dz * dz > r2) {
                continue;
            }
            double ang = this.random.nextFloat() * Math.PI * 2.0D;
            double off = 1.5D + this.random.nextFloat() * 1.5D;
            entity.teleportTo(this.domainX + Math.cos(ang) * off, this.domainY,
                    this.domainZ + Math.sin(ang) * off);
            entity.setDeltaMovement(0.0D, 0.0D, 0.0D);
            entity.resetFallDistance();
            if (entity instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid pm) {
                movedIds.add(pm.getUUID());
            }
            if (entity instanceof Player player) {
                player.displayClientMessage(Component.translatable(
                        "chat.maid_smart.angel.teleport_eye"), false);
            }
            moved++;
        }
        // R1605：被传走的空战单位（含她自己）的飞行状态全部作废——行为层还拿着
        // 传送前的位置/距离时，天使会在原地干等（"卡住"）。
        com.maidsmart.combat.MaidFlightCombatBehavior.forget(this.getUUID());
        com.maidsmart.combat.MaidMaceSmashBehavior.forget(this.getUUID());
        for (java.util.UUID movedId : movedIds) {
            com.maidsmart.combat.MaidFlightCombatBehavior.forget(movedId);
            com.maidsmart.combat.MaidMaceSmashBehavior.forget(movedId);
        }
        com.maidsmart.tool.PromaidLog.log("领域", "扩圈聚拢：收 " + moved + " 个单位到领域中心");
    }

    /** R1533：过载节奏——进段先歇 5 秒；8 段开 5 秒（10 秒一轮），9 段开 10 秒（15 秒一轮）。 */
    private static final long OD_WAIT = 100L;
    private static final long OD_ON_P8 = 100L;
    private static final long OD_ON_P9 = 200L;
    private long domainBounceAt = -1000;
    /** R1596：本次复活的扩圈聚拢是否已做（进入空战阶段前收人）。 */
    private boolean domainGrowGathered;
    /** R1597：终段「神明的力量」对话每场一次。 */
    private boolean crystalSaid;

    /**
     * R1527/R1533：浮游炮过载——第 8 段起进入，按换段时刻计时：
     * 8 段歇 5 秒、开 5 秒循环；R1549：神明加护下第 9 段永久开启；R1550：没有加护仍按歇 5 开 10。
     */
    public boolean isOverdrive() {
        if (this.duelAttackPaused()) {
            return false; // R1789：格挡停手期间浮游炮停火；6~8 段姿态保留
        }
        int phase = this.getPhase().index();
        if (phase < AngelRules.HALO_PHASE || this.dying || this.farewell) {
            return false;
        }
        long since = (long) this.tickCount - this.lastPhaseChangeTick;
        if (since < 0L) {
            return false;
        }
        long on = phase >= 9 ? OD_ON_P9 : OD_ON_P8;
        return since % (OD_WAIT + on) >= OD_WAIT;
    }

    /** R1589：本段活动半径——领域与索敌共用这一个口径。 */
    static double arenaRadius(int phase) {
        // R1591：0 段也要给半径——三次右击开战是 phase=0 时就展开领域，
        // 返回 0 会让球面退化成「往球心吸」，玩家一开战就被吸到她脚下。
        return phase >= 4 ? ARENA_LATE : ARENA_EARLY;
    }

    double arenaRadius() {
        return arenaRadius(this.getPhase().index());
    }

    /**
     * R1862：索敌用战斗领域半径——按段位取 {@link #arenaRadius(int)}，不要求已有目标。
     * <p>活动圈在目标为空时会退回常态半径（天使常态 -1 / home 圈），
     * 而索敌必须先过活动圈——目标空 → 圈失效 → 永远拿不到目标。
     * @return 战斗段领域半径；非战斗段 -1（调用方退回女仆框架口径）
     */
    public double combatArenaRadius() {
        return this.getPhase().combat() ? arenaRadius(this.getPhase().index()) : -1.0D;
    }

    /**
     * R1589：领域半径跟段位走——1~3 段 64，第 4 段起 128；
     * 第 3 段复活进第 4 段时，最后 3 秒把球从 64 撑到 128。
     */
    double domainRadius() {
        int phase = this.getPhase().index();
        double base = arenaRadius(phase);
        if (!this.isReviving() || this.dying) {
            return base;
        }
        int next = Math.min(AngelRules.LAST_PHASE, phase + 1);
        double target = arenaRadius(next);
        if (target <= base || this.reviveTicks >= DOMAIN_GROW_TICKS) {
            return base;
        }
        double grow = (DOMAIN_GROW_TICKS - this.reviveTicks) / (double) DOMAIN_GROW_TICKS;
        return base + (target - base) * Math.min(1.0D, Math.max(0.0D, grow));
    }

    /**
     * R1522：每 5 拍把越界单位沿半径推回球面，并抹掉朝外的速度分量——空气墙。
     * 观战玩家（非挑战者）及其友方单位可以自由进出；挑战者本人、她的幻影、
     * 野生生物与投掷物一律关在里面。
     */
    private void tickDomain(ServerLevel server) {
        if (this.dying || this.farewell || this.leaving || this.isRemoved()
                ) {
            if (this.domainSet) {
                this.closeDomain();
            }
            return;
        }
        // R1577：战斗中领域必须在场——存档回载 / 被外模清掉后补开；
        // 补开沿用本场锚点，所以球面（客户端画的那层）和墙永远是同一个位置。
        if (!this.domainSet) {
            if (!this.getPhase().combat()) {
                return;
            }
            this.openDomain();
        }
        // R1598：阻挡墙暂时下线——她自己跑出球形领域就立刻传回中心（其余照旧）
        this.teleportSelfIfOutsideSphere();
        double r = this.domainRadius();
        // R1596：扩圈（进入空战阶段）前，把领域内的玩家与单位先聚到领域中心
        if (!this.domainGrowGathered && this.isReviving() && !this.dying
                && this.reviveTicks <= DOMAIN_GROW_TICKS) {
            int growNext = Math.min(AngelRules.LAST_PHASE, this.getPhase().index() + 1);
            if (arenaRadius(growNext) > arenaRadius(this.getPhase().index())) {
                this.gatherForDomainGrow(server);
            }
        }
        // R1598：通用阻挡墙暂时下线——领域只剩渲染、扩圈聚拢与对她的回收线
    }

    /** 观战玩家（非挑战者）与他名下的女仆/宠物：领域不拦。
     *  R1552：非挑战战斗（怪物先手/偷袭，没有挑战者）里领域同样拦人——玩家与有主单位都不豁免。 */
    private boolean domainExempt(Entity entity) {
        if (entity instanceof EntityBulletAngel) {
            return false;
        }
        if (this.challenger == null) {
            return false;
        }
        if (entity instanceof Player player) {
            return !this.isChallenger(player);
        }
        if (entity instanceof OwnableEntity ownable) {
            UUID owner = ownable.getOwnerUUID();
            return owner != null && !owner.equals(this.challenger);
        }
        return false;
    }

    /** R1527：挑战者阵营——挑战者本人、她自己、挑战者名下的单位；过载弹对它守规矩。 */
    boolean isChallengerSide(Entity entity) {
        if (entity == this) {
            return true;
        }
        if (entity instanceof Player player) {
            return this.isChallenger(player);
        }
        if (entity instanceof OwnableEntity ownable) {
            UUID owner = ownable.getOwnerUUID();
            return owner != null && owner.equals(this.challenger);
        }
        return false;
    }

    // ---------------------------------------------------------------- R1505：外部拖拽对抗

    /** 娃娃外模 娃娃：这一拍是否还在往她身上写移速/寻路（娃娃 50 格内）。 */
    private boolean dollHeld;
    private boolean dollSaid;
    private long dollFreeAt = -10_000L;
    /** R1511：上一拍的合法目标——DollPeace 在实体 tick 前清目标，战斗段按它补回。 */
    private LivingEntity dollTarget;
    /** 物品外模石磨：绑定中（每拍 moveTo 拖着绕磨盘转）。 */
    private boolean millstoneSaid;
    private long millFreeAt = -10_000L;
    /** mixin 嗅探：最近一次外来 moveTo 的拍号。 */
    private long lastExternalMoveAt = -10_000L;
    private long nextMillScan;
    /** 上一拍自己收尾时的末速度——娃娃的注入分量靠它撤回。 */
    private Vec3 selfMotion;

    /** mixin 嗅探点：任何外来的 moveTo（石磨每拍拖拽 / 别的模组传送）都会打一拍信号。 */
    public void noteExternalMove() {
        if (!this.level().isClientSide) {
            this.lastExternalMoveAt = this.tickCount;
        }
    }

    /**
     * R1507：俯冲失效诊断（每 10 拍、只在战斗态空中打）——把她的**真实姿态**与
     * 两条空袭链路的接管状态放同一条日志里对账：长矛链写的 pitch 与这里读到的
     * getXRot() 不一致，就是「头被谁抹平」的直接证据；spear/general/tactics 三个
     * 布尔说明这一拍究竟谁在开。
     */
    private void probeDiveDiagnostics(ServerLevel server) {
        if (!this.getPhase().combat() || this.onGround() || this.isReviving()
                || this.isIntro() || this.dying || this.farewell) {
            return;
        }
        if (this.tickCount % 10 != 0) {
            return;
        }
        LivingEntity target = this.getTarget();
        if (target == null) {
            return;
        }
        double dy = target.getY() - this.getY();
        double dxh = target.getX() - this.getX();
        double dzh = target.getZ() - this.getZ();
        double hdist = Math.sqrt(dxh * dxh + dzh * dzh);
        Vec3 v = this.getDeltaMovement();
        double spd = v.length();
        com.maidsmart.tool.PromaidLog.log("天使俯冲",
                "phase=" + this.getPhase().index()
                        + " glid=" + com.maidsmart.combat.MaidFlightKit.isGliding(this)
                        + " pitch=" + String.format(java.util.Locale.ROOT, "%.0f", this.getXRot())
                        + " dy=" + String.format(java.util.Locale.ROOT, "%.1f", dy)
                        + " hdist=" + String.format(java.util.Locale.ROOT, "%.1f", hdist)
                        + " speed=" + String.format(java.util.Locale.ROOT, "%.2f", spd)
                        + " spear=" + com.maidsmart.combat.SpearAirRaidBehavior.isActive(this)
                        + " general=" + com.maidsmart.combat.MaidFlightCombatBehavior.isEngaged(this)
                        + " tactics=" + com.maidsmart.combat.MaidCombatTacticsBehavior.isActive(this)
                        + " " + com.maidsmart.combat.MaidFlightCombatBehavior.probeState(this,
                        server.getGameTime())
                        + " tgt=" + target.getId());
    }

    /**
     * R1511：娃娃外模 的 DollPeace 在实体 tick 前清掉她的目标（娃娃 50 格内，她或目标
     * 任一都算）。战斗段在事件尾部按上一拍的合法目标补回；目标已死 / 跨维度 / 超 64 格不补。
     */
    void restoreDollClearedTarget() {
        if (!this.getPhase().combat() || this.isReviving() || this.dying
                || this.farewell || this.intro) {
            return;
        }
        LivingEntity want = this.dollTarget;
        if (want == null || !want.isAlive() || want.level() != this.level()
                || this.distanceToSqr(want) > 64.0D * 64.0D) {
            return;
        }
        if (this.getTarget() == want) {
            return;
        }
        this.setTargetInternal(want);
        this.getBrain().setMemory(
                net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET, want);
    }

    private void tickExternalControl() {
        int phase = this.getPhase().index();
        long now = this.tickCount;
        if (!(this.level() instanceof ServerLevel server)) {
            return;
        }
        // 石磨：最近被 moveTo 过才扫描（省 BE 查询）；非 0 段按他们自己的受击路径松开，0 段说一次台词
        if (this.lastExternalMoveAt >= 0 && now - this.lastExternalMoveAt <= 80L
                && now >= this.nextMillScan) {
            this.nextMillScan = now + 10L;
            Object be = ExternalControl.boundMillstone(this, server);
            boolean held = be != null;
            if (held) {
                if (phase >= 1) {
                    ExternalControl.releaseMillstone(this, server, be);
                } else if (!this.millstoneSaid) {
                    this.millstoneSaid = true;
                    this.say("chat.maid_smart.angel.millstone");
                }
            }
            if (!held) {
                this.millFreeAt = now;
            }
            if (this.millstoneSaid && !held && now - this.millFreeAt > 200L) {
                this.millstoneSaid = false; // 离开磨盘一阵子后允许下一次
            }
        }
        // 娃娃：0 段被拉进圈子说一次；非 0 段在拍首已把注入撤回
        if (this.dollHeld && phase == 0 && !this.dollSaid) {
            this.dollSaid = true;
            this.say("chat.maid_smart.angel.dollCalm");
        }
        if (!this.dollHeld) {
            this.dollFreeAt = now;
        }
        if (this.dollSaid && !this.dollHeld && now - this.dollFreeAt > 200L) {
            this.dollSaid = false;
        }
    }

    /**
     * R1505：两个可选依赖的探针——娃娃外模 的娃娃控制表与物品外模的石磨绑定，
     * 都没有公开 API，全走反射；缓存 Method/Field，不进每拍的重路径。
     */
    private static final class ExternalControl {
        private static boolean triedDoll;
        private static java.lang.reflect.Method dollNearest;
        private static boolean triedMill;
        private static Class<?> millCls;
        private static java.lang.reflect.Method millBound;
        private static java.lang.reflect.Method millUnbind;
        private static java.lang.reflect.Method millCache;
        private static java.lang.reflect.Method millRot;

        /**
         * R1511：娃娃外模 的「和平」半径——娃娃 50 格内，**她或她的目标**任一被罩住就算。
         * 旧版读私有表 {@code DollAttraction.控制表}；改读公开的
         * {@code 娃娃方块实体.和平判据(level, pos, 50)}，与他们的判据同口径，
         * 也解释「目标在娃娃旁边也会被清目标」。
         */
        static boolean dollHolds(EntityBulletAngel angel) {
            if (!triedDoll) {
                triedDoll = true;
                try {
                    dollNearest = Class.forName("com.friendswine.DollBlockEntity")
                            .getMethod("nearestActive", net.minecraft.world.level.Level.class,
                                    Vec3.class, double.class);
                } catch (Throwable t) {
                    dollNearest = null;
                }
            }
            if (dollNearest == null) {
                return false;
            }
            try {
                if (dollNearest.invoke(null, angel.level(), angel.position(), 50.0D) != null) {
                    return true;
                }
                LivingEntity target = angel.getTarget();
                return target != null && dollNearest.invoke(null, angel.level(),
                        target.position(), 50.0D) != null;
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelExternalControl.doll", t);
                return false;
            }
        }

        /** 找到绑着她的石磨（±5/±2，同他们自己受击解绑事件的扫描口径）。 */
        static Object boundMillstone(EntityBulletAngel angel, ServerLevel server) {
            if (!triedMill) {
                triedMill = true;
                try {
                    millCls = Class.forName("com.github.ysbbbbbb.kaleidoscopecookery"
                            + ".blockentity.kitchen.MillstoneBlockEntity");
                    millBound = millCls.getMethod("isBoundTo", LivingEntity.class);
                    millUnbind = millCls.getMethod("unbindEntity");
                    millCache = millCls.getMethod("setCacheRot", float.class);
                    millRot = millCls.getMethod("getRotation", Level.class, float.class);
                } catch (Throwable t) {
                    millCls = null;
                }
            }
            if (millCls == null) {
                return null;
            }
            BlockPos origin = angel.blockPosition();
            for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-5, -2, -5),
                    origin.offset(5, 2, 5))) {
                try {
                    Object be = server.getBlockEntity(pos);
                    if (be != null && millCls.isInstance(be)
                            && (Boolean) millBound.invoke(be, angel)) {
                        return be;
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelExternalControl.scan", ignored);
                }
            }
            return null;
        }

        /** 按他们自己的受击解绑路径把石磨松开（战斗段用；0 段保留玩法）。 */
        static void releaseMillstone(EntityBulletAngel angel, ServerLevel server, Object be) {
            try {
                millUnbind.invoke(be);
                millCache.invoke(be, (Float) millRot.invoke(be, server, 0.0F));
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelExternalControl.release", t);
            }
        }
    }

    @Override
    protected void customServerAiStep() {
        boolean reviving = !this.level().isClientSide && this.isReviving();
        if (!reviving) {
            super.customServerAiStep();
        }
        if (AngelRules.SILENT) {
            return;
        }
        // R1424：位置锚点（双端）——记录正常位置；被 forceSetPos 搬到 -999 就原地写回
        this.tickUnwindAnchor();
        if (this.level().isClientSide) {
            com.maidsmart.client.AngelUnwindHealClient.track(this);
            return;
        }
        // R1442：全程抗火（含 0 段/送别/升天）——每 40 拍续一次，窗口 200 拍；
        // 走注册表取效果，避开 SRG 字段名。隐藏粒子，不靠喝药。
        if (this.tickCount % 40 == 0) {
            var fireRes = BuiltInRegistries.MOB_EFFECT.get(
                    ResourceLocation.fromNamespaceAndPath("minecraft", "fire_resistance"));
            if (fireRes != null) {
                this.addEffect(new MobEffectInstance(
                        BuiltInRegistries.MOB_EFFECT.wrapAsHolder(fireRes), 200, 0, false, false));
            }
        }
        // R1445：龙卷风炮台 tick——第 4 段起常驻（读档后按当前段位补召唤）。
        // 水平跟随、齐射、卷人都在实体侧；粒子与炮弹结算在 AngelVfx。
        if (this.level() instanceof ServerLevel tornadoServer) {
            // R1788/R2065：6~8 段每 30 秒切 10 秒三叉戟姿态（下地、不用爆炸物；施法中延后）
            this.tickDuelStyle(tornadoServer);
            if (!this.tornadoFxSet && !this.dying && !this.farewell && !this.leaving
                    && !this.duelAttackPaused() && this.getPhase().index() >= 4) {
                this.spawnTornado();
            }
            if (this.tornadoFxSet && !this.duelAttackPaused()) {
                this.tickTornadoField(tornadoServer);
                AngelVfx.tornadoTick(tornadoServer, this);
            }
            // R1774：鞘翅宽限 / 惩罚独立于龙卷风是否在场——第 4 段起每拍跑，
            // 第 5 段起风压以她自身为锚点，后段同样生效（复活/出场演出期间停）。
            int elytraPhase = this.getPhase().index();
            if (elytraPhase >= 4 && !this.duelAttackPaused()
                    && !this.isReviving() && !this.isIntro()) {
                this.tickElytraGrace(tornadoServer);
                this.tickElytraPunish(tornadoServer, elytraPhase);
            }
            // R2112：飞天续航不再挂在龙卷风场上——4 段起每拍独立检查（离地、低血、5 秒一口）。
            this.tickAerialEat(tornadoServer, elytraPhase);
        }
        // R1444：开场展示的出场动画（鞠躬结束后逐拍沉回体内再移除）
        if (this.level() instanceof ServerLevel exitServer && this.introExitTicks > 0) {
            this.tickIntroShowcaseExit(exitServer);
        }
        // R1423：把自己挂进自愈登记表——永爱之刃的处决不走 remove()，而是直接把她从
        // 区块存储里摘掉；她还在实体 tick 里照常跑，登记表就是自愈的入口。
        AngelUnwindHeal.track(this);
        if (!this.orbitPurged && !this.isReviving() && this.level() instanceof ServerLevel server) {
            this.orbitPurged = true;
            this.purgeOrphanOrbit(server);
        }
        // R1405：传送 / 悬停残留的姿势与状态自愈（任何来源的传送都认）
        this.tickPoseSelfHeal();
        // R1459：使用物品状态卡死自愈（长矛/盾/重锤段「动作卡住」的兜底）
        if (!this.level().isClientSide) {
            this.tickStuckUse();
        }
        if (this.level() instanceof ServerLevel restoreServer) {
            // R1459：拆掉的方块 1 秒后放回；死亡 / 退场时立即放回
            this.tickBrokenBlockRestore(restoreServer);
        }
        // R1494：判胜后的灭火窗口——站火里 / 被后续火焰重新点燃也能压住
        // R1735：切磋里她收手——挑战者被留到 1 血后同样每拍灭火：火焰跳伤是原版无主伤害，
        // 闸门认不出来，不压住就会出现「刚留手就被自己点的火烧死」。
        if (!this.level().isClientSide) {
            if (this.duelExtinguishTicks > 0) {
                this.duelExtinguishTicks--;
            }
            if (this.challenger != null && this.level() instanceof ServerLevel extServer) {
                for (Player player : extServer.players()) {
                    if (player.getUUID().equals(this.challenger) && player.isAlive()
                            && (this.duelExtinguishTicks > 0
                            || (this.isPlayerDuel()
                            && player.getHealth() <= AngelRules.SURVIVAL_FLOOR + 0.05F))) {
                        player.clearFire();
                        break;
                    }
                }
            }
        }
        if (this.duelWonTick >= 0) {
            if (this.tickCount - this.duelWonTick >= 1) {
                this.endDuel();
            }
            return;
        }
        if (this.dying) {
            // R1730：退场链路里的任何异常都不许打断 tick——否则 dying 永远不退、姿势定格
            try {
                this.tickDying();
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("天使退场", t);
            }
            return;
        }
        if (this.farewell) {
            // R1731：送别链路的异常不许让 farewell 卡死——卡死会连生成闸门一起堵死
            // （退场中的她被「一世界一只」算作在世）。计数走完就强制散场，同倒地口径。
            if (this.farewellTicks <= 0) {
                this.setGuardFarewell(false);
                try {
                    if (this.level() instanceof ServerLevel server) {
                        this.releaseRetiredAllies(server);
                        AngelVfx.farewellEnd(server, this);
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("天使送别收尾", t);
                }
                this.removeSelf(Entity.RemovalReason.DISCARDED);
                return;
            }
            try {
                this.tickFarewell();
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("天使送别", t);
            }
            return;
        }
        // R1375：第 4 段起全程白色发光标记（复活 / 亮相期间也保持；退场时由 beginDying 摘掉）
        // R1616：描边每拍补齐（饰品清效果当拍就回），名称仍 20 拍对一次
        this.syncPhaseGlow();
        if (this.tickCount % 20 == 0) {
            // R1390：读档 / 复活等绕过 setPhase 的路径兜底，头顶名称跟着段走
            this.syncPhaseName();
        }
        if (this.intro) {
            // R2105：亮相期间挑战者被清除/移除/离线——按逃逸收场（逃逸语音 + 写血回满）。
            if (this.battleOrigin == 0 && this.challenger != null) {
                Player onlineIntro = this.challengerPlayer();
                if (onlineIntro == null || onlineIntro.isRemoved()) {
                    this.onChallengerCleared(onlineIntro);
                    return;
                }
            }
            // R1806：亮相期间挑战者跑出结构也立即收场
            if (this.battleOrigin == 0 && this.challengerLeftAltar()) {
                this.stopDuelForAltarExit();
                return;
            }
            // R1731：亮相链路的异常不许让 intro 卡死——她会被永远钉在鞠躬上开不了战。
            if (this.introTicks <= 0) {
                // 计数已走完但收尾卡住 → 无条件退出亮相态再重试一次收尾（同倒地口径）
                this.intro = false;
                try {
                    if (this.level() instanceof ServerLevel server) {
                        this.beginIntroShowcaseExit();
                    }
                    LivingEntity keep = this.introTarget;
                    this.introTarget = null;
                    this.enterPhase(1);
                    if (keep != null && keep.isAlive() && !keep.isSpectator()) {
                        this.setTargetInternal(keep);
                    }
                    this.speakPhaseLine();
                    if (this.level() instanceof ServerLevel server) {
                        this.facePoseTarget(server, 180.0F);
                        this.reviveRing(server, AngelRules.REVIVE_PUSH_RADIUS);
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("天使亮相收尾", t);
                }
                return;
            }
            try {
                this.tickIntro();
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("天使亮相", t);
            }
            return;
        }
        if (this.level() instanceof ServerLevel server && !this.dying && !this.farewell) {
            // R1504：身侧浮游炮——复活进场动画也要在复活期间驱动（下面复活态提前 return）
            if (!this.duelAttackPaused()) {
                AngelArsenal.tickHaloGuns(this, server);
            }
            // R1610：坐上别人的东西立刻下来——0 态也拦（爱憎分明「公主抱」笼捕、外模座椅）
            if (this.getVehicle() != null) {
                this.stopRiding();
            }
            // R1507：俯冲失效诊断——真实姿态与两条空袭链路的接管状态对账（每 10 拍一条）
            this.probeDiveDiagnostics(server);
        }
        if (this.isReviving()) {
            return; // 计数/演出由 tick() 驱动，本拍不再跑战斗逻辑
        }
        // R1421：换段后的 80 拍持续天象（不阻塞 AI，只发特效/音效）
        if (this.phaseFxTicks > 0 && this.level() instanceof ServerLevel fxServer) {
            int elapsed = PHASE_FX_TICKS - this.phaseFxTicks;
            AngelVfx.phaseFxTick(fxServer, this, this.phaseFxIndex, elapsed, PHASE_FX_TICKS);
            this.phaseFxTicks--;
        }
        if (this.combatCooldown > 0) {
            this.combatCooldown--;
        }
        if (this.leashTalkCooldown > 0) {
            this.leashTalkCooldown--;
        }
        // R1385：换维度报到一次（读档同维度不重说）
        this.tickDimensionLine();
        // R1388：Teto / Khragg 的招呼**0 态也看**（原来只在战斗段里扫，虚影站旁边半天没词）
        this.tickTetoNotice();
        if (this.getPhase().combat()) {
            // 背包补给（烟花/风弹/苹果…）；战斗本身由女仆 brain 里的 promaid core 行为接管
            if (this.level() instanceof ServerLevel server) {
                // 挑战者名下的单位留一血就锁在原地（只有玩家挑战这一场才有）
                this.checkAllyDefeat(server);
                this.tickRetiredAllies(server);
                // R1379：第 2 段把整个维度切成雷雨；离开这一段/退场/回 0 态时还回去
                if (this.tickCount % 20 == 0) {
                    this.syncPhaseWeather(server);
                }
                // R1379：第 4 段起夜里自己发白光（15 级白光源跟着她走）
                if (this.tickCount % 5 == 0) {
                    this.tickSelfLight(server);
                }
                // R1380：每段姿势自检 + 「该飞却站着」的兜底（每 20 拍一次）
                if (this.tickCount % 20 == 0) {
                    // R1863：读档时 setPhase 不重发装备——缺件/书单为空就按本段补发一次。
                    if (this.loadoutPending) {
                        this.loadoutPending = false;
                        int loadedPhase = this.getPhase().index();
                        if (loadedPhase >= 4) {
                            String missing = com.maidsmart.combat.MaidFlightKit.missingParts(this);
                            int books = loadedPhase >= 7
                                    ? com.maidsmart.combat.MaidSpellCastCompat.spellBookCount(this) : -1;
                            if (missing != null || books == 0) {
                                AngelLoadout.apply(this, server, loadedPhase);
                                com.maidsmart.tool.PromaidLog.log("读档补发",
                                        "phase=" + loadedPhase + " 缺=" + missing + " 书单=" + books);
                            }
                        }
                    }
                    this.tickPhaseIntegrity(server);
                    this.tickFlightRelaunch(server);
                    // R1958：吟唱看门狗——法术模组偶尔把 isCasting 卡在 true（动画停在
                    // long_cast、后续 castSpell 全被吞）。两个大招蓄力 10 秒（200 tick），
                    // 看门狗必须高于蓄力时长；超过 20 秒还在吟唱才强制收尾（旧 200 tick 正好打断大招）。
                    if (com.maidsmart.combat.MaidSpellCastCompat.isCasting(this)) {
                        this.spellCastTicks += 20;
                        if (this.spellCastTicks >= 400) {
                            this.spellCastTicks = 0;
                            String stuckSpell = com.maidsmart.combat.MaidSpellCastCompat
                                    .castingSpellId(this);
                            boolean reset = com.maidsmart.combat.MaidSpellCastCompat
                                    .hardResetCast(this);
                            boolean still = com.maidsmart.combat.MaidSpellCastCompat.isCasting(this);
                            com.maidsmart.tool.PromaidLog.log("法术看门狗",
                                    "吟唱超过 20 秒未结束：法术=" + stuckSpell
                                            + " 重置=" + (reset ? "是" : "否")
                                            + " 重置后仍在吟唱=" + (still ? "是" : "否")
                                            + "（书单=" + com.maidsmart.combat.MaidSpellCastCompat
                                            .spellBookCount(this) + "）");
                        }
                    } else {
                        this.spellCastTicks = 0;
                    }
                    // R1444：远程段主手对表——8/9 段的枪被外物换成书时当场换回
                    AngelLoadout.reassertWeapon(this, server);
                    // R1767：战斗中补给——烟花打空她就再也飞不起来
                    AngelLoadout.restockCombatSupplies(this);
                    // R1860：长期作战不让任何有耐久的装备被打坏
                    AngelLoadout.sweepUnbreakable(this);
                }
                // 第 4 段起：飞高后丢目标不再朝一个方向一直飘
                this.tickFlightGuard(server);
                // R1798：格挡奖励停手 / 第 2 段攻击 CD 期间只停攻击，继续追人与看人
                this.tickDuelKeepMoving(server);
                // R1423：施法/放置前摇顶掉滑翔时给一点向上托力
                this.tickCastLift();
                // R2061：切磋保护开启且玩家切磋时，施法期间持续面向施法方向
                com.maidsmart.angel.AngelSpellAnimations.applyDuelCastFacing(this);
                // R1402：段位特效（越往后越华丽：羽翼拖尾 / 龙息环 / 传送门）
                AngelVfx.tickAura(server, this);
                // R1422：第 2 段落雷 / 第 5 段陨石在整段内持续，只伤敌对生物
                AngelVfx.phaseHazardTick(server, this);
                // R1459：第 5 段起常驻的小范围破障（2×2×2，1 秒后还原）
                if (!this.duelAttackPaused()) {
                    this.tickBreakout(server);
                }
                // R1523：不再钳速度——飞行中贴到敌人 6 格内时把自己弹开
                this.tickRangedRepel();
                // R1767：举盾自保（副手有盾、目标贴身时抬一小会儿）
                this.tickShieldGuard();
                // R1854：玩家切磋中赖盾太久 → 强制破当前盾
                // R1858：第 6 段起让法术模组重扫一次书单（直写 Curios 不触发它的装备事件）
                if (!this.spellBookSyncDone && this.getPhase().index() >= 6) {
                    this.spellBookSyncDone = true;
                    com.maidsmart.combat.MaidSpellCastCompat.refreshSpellBooks(this);
                }
                // R1692：非玩家触发的战斗里玩家阵营依旧不许参战（每 10 拍清一次仇恨）
                if (this.battleOrigin != 0 && this.tickCount % 10 == 0) {
                    this.clearAllyAggro(server);
                }
            }
            // R1383 / R1384：Teto 与 Khragg 的虚影永远不是敌人——真被写成目标也当场甩掉
            if (AngelHatmod.isSpared(this.getTarget())) {
                AngelTargeting.clear(this);
            }
            // R1383：战斗中每 10 拍对齐一次索敌（女仆口径：发现 50 / 维持 128 / 0.5 秒限频）
            if (this.tickCount % 10 == 0) {
                AngelTargeting.resolve(this);
            }
            // R1375：已经定住 / 只留一血的目标不再当敌人——立刻掉目标，别追着打空气
            LivingEntity engaged = this.getTarget();
            if (engaged != null && this.isSpentTarget(engaged)) {
                AngelTargeting.clear(this);
                // R1521：清掉定住目标后立刻重扫——切磋里下一拍就该回到玩家身上
                AngelTargeting.hurry(this);
                AngelTargeting.resolve(this);
            }
            // R1394：脱手看护——非 0 段只要手上没目标就立刻再找一次（不等 0.5 秒节流）。
            // 实机：外模 Boss二阶段传送/隔柱之后锁一丢，她就站着挨打；这条保证每秒都有一次重锁。
            if (this.tickCount % 20 == 0 && this.getTarget() == null) {
                AngelTargeting.hurry(this);
                AngelTargeting.resolve(this);
            }
            // R1388：有目标就算还在打。玩家挑战这一场另外由「打出去过 / 挨过打」续命；
            // 非玩家触发的这一场只认目标，30 秒没有目标就收手。
            if (this.getTarget() != null) {
                this.lastCombatTick = this.tickCount;
            }
            // R1958：挑战者死亡/旁观（含创造模式 /kill）——当拍收场，不让战斗姿势一直挂着。
            if (this.battleOrigin == 0 && this.challenger != null && !this.dying
                    && !this.farewell && !this.leaving && !this.isReviving()) {
                Player online = this.challengerPlayer();
                if (online == null || online.isRemoved()) {
                    // R2105：挑战者被清除/移除/离线 → 按逃逸收场（fled 语音 + 写血回满）。
                    this.onChallengerCleared(online);
                } else if (!online.isAlive() || online.isSpectator()) {
                    this.onChallengerFallen(online);
                }
            }
            // R1383：玩家挑战里挑战者一直在旁边就不算脱战（任何游戏模式都一样）；
            // 真走了才按 30 秒收手，并留一句「跑了？」。
            if (this.battleOrigin == 0 && this.challengerNearby()) {
                this.lastCombatTick = this.tickCount;
            }
            // R1806：挑战者跑出殉道坛结构——立刻喊「跑了？」并收场，不等 30 秒脱战
            if (this.battleOrigin == 0 && this.challengerLeftAltar()) {
                this.stopDuelForAltarExit();
            } else if (this.tickCount - this.lastCombatTick >= AngelRules.IDLE_RESET_TICKS) {
                if (this.battleOrigin == 0) {
                    this.memoryDuelFlee(this.challenger);
                    this.sayPool("chat.maid_smart.angel.fled", 1);
                }
                this.endBattle();
            }
        } else {
            this.idleTicks = 0;
            // R1785：0 态每 3 秒完全初始化一次——动作层、死亡位、脑目标、战斗链静态状态
            // 与整副 AI 脑全部重建，修「卡动作后回 0 态也恢复不了」。
            if (++this.idleReinitTicks >= 60) {
                this.idleReinitTicks = 0;
                // R1798：只有真的残留才重建；每 60 秒再做一次无条件兜底。
                // 旧版每 3 秒无条件 resetAllLayers，会把走路/待机动画反复归零。
                if (this.idlePoseDirty() || ++this.idleFullReinitTicks >= 20) {
                    this.idleFullReinitTicks = 0;
                    this.reinitializeIdleState();
                }
            }
            // R1798：坛天使 0 态每 10 秒重新放置一次（有玩家在附近时）
            if (this.tickCount % 200 == 0) {
                this.altarIdleRecheck();
            }
            // R1500：0 态每 20 拍把上限钉回 100，防外部模组重新加回来
            if (this.tickCount % 20 == 0) {
                this.enforceIdleHealth();
            }
            // 0 态完全中立：左键只是打不动她，不会还手、也不会被拖进战斗
            this.setTargetInternal(null);
            // R1798：鞠躬/复活/送别期间 0 态注视与走动一律让位——否则它们会改头/身体朝向，
            // 看起来就是鞠躬时乱动、不朝玩家。
            boolean posing = this.isIntro() || this.isReviving() || this.dying
                    || this.farewell || this.leaving;
            // R1627：被玩家长时间注视（准星对准有效碰撞箱 3 秒）→ 停步转头看人，0 态专属
            if (!posing && this.level() instanceof ServerLevel stareServer) {
                this.tickPlayerStare(stareServer);
            }
            // R1377：正在"回应"玩家（刚聊过 / 刚递过东西）→ 停步 + 转头看人，空闲漫游让位
            boolean answering = !posing && this.tickPlayerFocus();
            if (!posing && this.level() instanceof ServerLevel idleServer) {
                // R1644：被连看 7 秒 → 走近玩家，停在 3 格（排在停步之后写寻路）
                this.tickStareWalk(idleServer);
                // R1692：0 态玩家单位的仇恨近乎每拍清（0.2 秒一次），索敌仍按 0.5 秒
                if (this.tickCount % 4 == 0) {
                    this.clearAllyAggro(idleServer);
                }
                // R1383：被 Teto 吸引——先跟过去看人，别同时开战
                if (!answering) {
                    this.tickTetoAdmire();
                }
                // R1388：0.5 秒一次（与女仆索敌同频）——「立即发台词、无前摇进第 1 段」
                if (!answering && this.tetoAdmireTicks == 0 && this.tickCount % 10 == 0) {
                    this.tryAutoEngage();
                }
            }
            // 0 态的闲聊：每 60 秒自言自语一句（只留日常，不再讲身世）
            // R1793：坛天使改走 tickAltarGreeting 的“靠近后 60 秒”计时，避免双重闲话
            if (!this.isAltarAnchored() && this.tickCount % 1200 == 0) {
                this.sayPool("chat.maid_smart.angel.fan", 4);
            }
            if (this.combatCooldown > 0 && this.level() instanceof ServerLevel idleServer
                    && this.tickCount % 20 == 0) {
                // 判负后的静默期：让仍在恨她的女仆/单位掉仇恨，避免再次触发
                this.clearCombatAggro(idleServer);
            }
        }
    }

    /**
     * R1449：复活上浮高度 = 翅膀阶段，最多 3 格。
     * p4 长出第一对主翼 → 1 格；p5 加 b 翼 → 2 格；p7 加 c 翼 → 3 格；之前没翅膀不起飞。
     */
    private static int wingFlightHeight(int phase) {
        if (phase >= 7) {
            return 3;
        }
        if (phase >= 5) {
            return 2;
        }
        if (phase >= 4) {
            return 1;
        }
        return 0;
    }

    /**
     * R1458：复活上浮曲线——先升到最高点（38%），在顶点悬停约 1.8 秒（38%~60%），
     * 再缓缓落回。旧版 sin(π·fly) 到顶立刻下行，实机看像被弹了一下。
     */
    private static double reviveLift(float fly) {
        double f = Math.max(0.0D, Math.min(1.0D, fly));
        final double riseEnd = 0.38D;
        final double holdEnd = 0.60D;
        if (f <= riseEnd) {
            double t = f / riseEnd;
            return t * t * (3.0D - 2.0D * t);
        }
        if (f <= holdEnd) {
            return 1.0D;
        }
        double t = (f - holdEnd) / (1.0D - holdEnd);
        double s = 1.0D - t;
        return s * s * (3.0D - 2.0D * s);
    }

    private void tickRevive() {
        this.freezeProbe("revive-in", false);
        this.setNoGravity(true);
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        // R1466：复活期间锁死 X/Z/Y 锚点，只保留 4 段起的上浮曲线；
        // 对齐 1.21.1 的「完全不动」，外模推挤/碰撞不再把她带偏。
        float fly = 1.0F - this.reviveTicks / (float) AngelRules.REVIVE_TICKS;
        double lift = 0.0D;
        if (this.getPhase().index() >= 4) {
            // R1449：上浮高度 = 翅膀阶段（0~3 格）：p4 第一对 1 格、p5 第二对 2 格、p7 第三对 3 格
            double peak = wingFlightHeight(this.getPhase().index());
            // R1458：升 → 顶点悬停 → 缓落，不再到顶就立刻往下掉
            lift = peak * reviveLift(fly);
        }
        this.setPosInternal(this.reviveBaseX, this.reviveBaseY + lift, this.reviveBaseZ);
        this.getNavigation().stop();
        // R1402：整段不再原地旋转——姿态交给 angel_revive（蜷身→抬头→展臂→升起）
        float max = this.getMaxHealth();
        float coreNow = AngelGuard.coreHealth(this);
        if (!Float.isFinite(coreNow) || coreNow < 0.0F) {
            coreNow = this.getHealth();
        }
        if (!Float.isFinite(coreNow) || coreNow < 0.0F) {
            coreNow = 0.0F;
        }
        this.applyAngelCore(Math.min(max, Math.max(1.0F, coreNow + max / AngelRules.REVIVE_TICKS)));
        if (this.level() instanceof ServerLevel server) {
            // R1403：复活演出也面向挑战者，别背对镜头
            this.facePoseTarget(server, 6.0F);
            // R1799：复活期间均匀补灯，补灯量随段位提高
            if (this.isAltarAnchored() && this.battleOrigin == 0 && this.challenger != null) {
                AngelAltar.tickDuelLights(server, this.reviveTicks, AngelRules.REVIVE_TICKS);
            }
            // R1361：复活特效随段位递增（第几段复活就叠几层）
            int tier = Math.min(this.getPhase().index(), AngelRules.LAST_PHASE);
            // R1407：第一次复活先让动作看得清——粒子减半、只留两条螺旋、不竖光柱
            boolean first = tier <= 1;
            AngelVfx.reviveTick(server, this, tier);
            // R1419/R1420：下一段装备绕体——真实物品实体从体内浮出、环绕，最后几秒收回体内
            float orbitProgress = 1.0F - this.reviveTicks / (float) AngelRules.REVIVE_TICKS;
            this.tickReviveOrbit(server, orbitProgress);
            // R1420：空气里绕着她上升的外围粒子（数量随段位增长），近身粒子相应减量
            AngelVfx.reviveAmbient(server, this, tier, orbitProgress);
            // R1420：复活后半段透出下一段的“预兆”，让玩家能看出要来的特色
            AngelVfx.reviveOmen(server, this, this.nextPhaseIndex(), orbitProgress);
            // R1421：下一段是雷暴段——复活期间就有无伤害的落雷
            if (this.nextPhaseIndex() == 2 && this.tickCount % 20 == 0) {
                AngelVfx.harmlessBolt(server, this);
            }
            if (this.tickCount % 10 == 0) {
                AngelVfx.send(server, ParticleTypes.END_ROD, this.getX(), this.getY() + 0.9D,
                        this.getZ(), first ? 3 : 6 + tier * 2, 1.2D, 1.0D, 1.2D, 0.04D);
            }
            // 螺旋上升的双臂光带 + 每 20 拍一层向外扩散的冲击环 + 直上天顶的光柱
            this.reviveSpiral(server, first ? 1 : 1 + tier / 2);
            if (this.tickCount % 20 == 0) {
                this.reviveRing(server, AngelRules.REVIVE_PUSH_RADIUS, first ? 12 : 20 + tier * 2);
            }
            if (this.tickCount % 20 == 0) {
                double grow = 2.0D + (AngelRules.REVIVE_TICKS - this.reviveTicks) * 0.05D;
                this.shockRing(server, grow, 0.15D, first ? 20 : 28 + tier * 3);
                if (!first) {
                    this.reviveBeam(server);
                }
                // R1419：复活期间只保留绕体与光柱；爆炸只在开始 / 结束各一次
            }
            // R1589：领域在复活后期长大——10 拍推一次状态，客户端球面跟着撑开
            // R1938：5 段起复活绕体含阿瓦契尔，逐拍同步复活刻数/主环槽位给客户端平滑渲染。
            if (this.getPhase().index() >= 5
                    || (this.reviveTicks % 10 == 0 && this.domainRadius() > this.arenaRadius())) {
                AngelStateNetworking.send(this);
            }
            // R1577：之后每拍维持 0.9（带 35% 下限），站在圈边也会被推
            this.repelNearby(server, 0.9D);
            if (this.reviveTicks % 20 == 0) {
                server.playSound(null, this.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                        SoundSource.PLAYERS, 0.5F, 1.4F);
            }
        }
        if (--this.reviveTicks <= 0) {
            this.finishRevive();
        }
        this.freezeProbe("revive-out", false);
    }

    /**
     * R1420：把下一段要用的装备样本做成真实 ItemEntity——从她体内浮出、绕体旋转，
     * 最后 20% 的进度里收回体内。物品不可拾取、无重力、无敌、无限寿命，结束由
     * {@link #clearReviveOrbit(ServerLevel)} 统一收掉。
     */
    private void spawnReviveOrbit(ServerLevel server) {
        this.clearReviveOrbit(server);
        List<ItemStack> all = AngelLoadout.preview(server, this.nextPhaseIndex(), this.getUUID());
        if (all == null || all.isEmpty()) {
            return;
        }
        // R1422：累计展示——之前段位展示过的继续绕体，最后一段与上一段保持一致。
        List<ItemStack> items = new java.util.ArrayList<>();
        for (ItemStack stack : all) {
            if (stack != null && !stack.isEmpty()) {
                items.add(stack);
            }
        }
        if (items.isEmpty()) {
            return;
        }
        // R1480：固定按“下一段新增”名单点亮，不再依赖上一场鞠躬展示过什么。
        java.util.Set<String> highlights =
                AngelLoadout.phaseHighlights(server, this.nextPhaseIndex(), this.getUUID());
        // R1938：霜翼专武阿瓦契尔不是物品（不进 preview），在它本该出现的槽位（1~5 段累计物品之后）
        // 预留一个空槽；主环物品从该槽起顺延一位，客户端按同一槽位/件数渲染阿瓦契尔。
        int weaponSlot = -1;
        // R1967：7 阶段（含非切磋）持弓不走霜翼空槽，由 preview 里的弓占位。
        if (AngelLoadout.usesFrostwing(this.nextPhaseIndex())
                && !AngelLoadout.usesPhase7Bow(this.nextPhaseIndex())) {
            List<ItemStack> base = AngelLoadout.preview(server, 5, this.getUUID());
            int baseCount = base == null ? 0 : base.size();
            weaponSlot = Math.max(0, Math.min(items.size(), baseCount));
        }
        this.orbitMainItemCount = items.size();
        this.orbitWeaponIndex = weaponSlot;
        this.orbitMainCount = items.size() + (weaponSlot >= 0 ? 1 : 0);
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            this.spawnOrbitDisplay(server, stack, i, 0, highlights);
        }
        // R1429：法术书单独开一个环
        ItemStack book = AngelLoadout.previewSpellbook(this.nextPhaseIndex());
        if (!book.isEmpty()) {
            this.spawnOrbitDisplay(server, book, items.size(), 1, highlights);
            // R1430：书里的十二式也拿出来转——最内圈是法术图标
            int total = com.maidsmart.combat.MaidSpellBookKit.LATE_SPELLS.length;
            for (int i = 0; i < total; i++) {
                ItemStack icon = new ItemStack(com.maidsmart.ProMaidMod.SPELL_ICON.get());
                icon.set(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA,
                        new net.minecraft.world.item.component.CustomModelData(i + 1));
                this.spawnOrbitDisplay(server, icon, items.size() + 1 + i, 2, highlights);
            }
        }
    }

    /**
     * 【R1425】造一枚绕体展示物本体（spawn 与被打没后的同拍重建共用同一份造型参数，
     * 不做任何登记——列表簿记由调用方负责）。R1421：ItemDisplay 走公共 load(NBT)
     * 通道配置显示参数（1.21.1 的 setBillboard / setTransformation 等是私有方法）。
     */
    private Display.ItemDisplay createOrbitDisplay(ServerLevel server, ItemStack stack, int index,
                                                   int ring, boolean glowing) {
        double cx = this.getX();
        double cy = this.getY() + 1.05D;
        double cz = this.getZ();
        Display.ItemDisplay item = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, server);
        ItemStack shown = stack.copy();
        item.getSlot(0).set(shown);
        CompoundTag displayTag = new CompoundTag();
        displayTag.put("item", shown.save(server.registryAccess()));
        displayTag.putString("item_display", "ground");
        displayTag.putString("billboard", "center");
        displayTag.putInt("interpolation_duration", 2);
        // R1444：发光描边（「新增高亮」光标）改黄色，比默认白边醒目
        // R1444 / R1450：发光描边（「新增高亮」光标）——0xFFFF55 亮黄，不是默认白边
        displayTag.putInt("glow_color_override", 16777045);
        // R1466：绕体环半径最大约 6 格，view_range 必须盖住整圈，否则远端物品不渲染
        displayTag.putFloat("view_range", 16.0F);
        displayTag.putFloat("width", 0.8F);
        displayTag.putFloat("height", 0.8F);
        displayTag.putBoolean("NoGravity", true);
        displayTag.putBoolean("Invulnerable", true);
        displayTag.putBoolean("Glowing", glowing);
        item.load(displayTag);
        item.setGlowingTag(glowing);
        item.setPos(cx, cy, cz);
        CompoundTag tag = ((Entity) item).getPersistentData();
        tag.putBoolean("PromaidAngelOrbit", true);
        tag.putUUID("PromaidAngelOrbitOwner", this.getUUID());
        tag.putInt("PromaidAngelOrbitIndex", index);
        tag.putInt("PromaidAngelOrbitRing", ring);
        server.addFreshEntity(item);
        return item;
    }

    /** 首次生成：创建 + 追加登记（reviveOrbitIds / reviveOrbitStacks 同步入列）。 */
    private void spawnOrbitDisplay(ServerLevel server, ItemStack stack, int index, int ring,
                                   java.util.Set<String> highlights) {
        // R1700：绕体出口最后一道闸——瓶子类永不落地成 ItemDisplay
        if (AngelLoadout.isDisplayJunk(stack)) {
            return;
        }
        String key = glowKey(stack);
        boolean glowing = highlights.contains(key);
        this.glowSeen.add(key); // R1480：仅留档，发光不再看历史
        Display.ItemDisplay item = this.createOrbitDisplay(server, stack, index, ring, glowing);
        this.reviveOrbitIds.add(item.getUUID());
        this.reviveOrbitStacks.add(stack.copy());
        this.reviveOrbitRings.add(ring);
        this.reviveOrbitGlow.add(glowing);
    }

    /**
     * 【R1425】绕体物品被外模打没/摘没（永爱之刃的 kill 不吃 Invulnerable、手术摘除
     * 更绕开所有实体方法）→ 按同物品、同编号同拍重建一枚，UUID 原位替换，环绕序号
     * 与摆位循环完全不变。永爱之刃把复活演出打缺件就是"假死"观感的来源之一，这里
     * 保证环绕物永远在。
     */
    private Display.ItemDisplay respawnOrbitDisplay(ServerLevel server, int index) {
        if (index < 0 || index >= this.reviveOrbitStacks.size()
                || index >= this.reviveOrbitIds.size()) {
            return null;
        }
        ItemStack stack = this.reviveOrbitStacks.get(index);
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        int ring = index < this.reviveOrbitRings.size() ? this.reviveOrbitRings.get(index) : 0;
        boolean glowing = index < this.reviveOrbitGlow.size() && this.reviveOrbitGlow.get(index);
        Display.ItemDisplay item = this.createOrbitDisplay(server, stack, index, ring, glowing);
        this.reviveOrbitIds.set(index, item.getUUID());
        this.reviveOrbitStacks.set(index, stack.copy());
        return item;
    }

    /** R1440：物品身份键——R1480 起统一走 {@link AngelLoadout#itemKey}。 */
    private static String glowKey(ItemStack stack) {
        return AngelLoadout.itemKey(stack);
    }

    /**
     * R1440：开场鞠躬期间的背包展示——按背包里真实存在的物品摆一到两圈静态图标。
     * 不旋转、不从体内浮出、不收回，鞠躬结束由 {@link #clearIntroShowcase(ServerLevel)} 一次收掉。
     * 只在玩家挑战（有鞠躬）时调用；敌对生物偷袭没有这段演出，也就没有展示。
     */
    private void spawnIntroShowcase(ServerLevel server) {
        this.clearIntroShowcase(server);
        java.util.List<ItemStack> stacks = new java.util.ArrayList<>();
        // R1441：鞠躬时还停在 0 段，真实背包里没有本场装备（enterPhase(1) 才发），
        // 所以展示的是第 1 段的预览清单；取不到再退回真实背包。
        java.util.List<ItemStack> preview = AngelLoadout.preview(server, 1, this.getUUID());
        if (preview != null) {
            for (ItemStack stack : preview) {
                if (stack != null && !stack.isEmpty() && stacks.size() < 20) {
                    stacks.add(stack.copy());
                }
            }
        }
        ItemStack book = AngelLoadout.previewSpellbook(1);
        if (book != null && !book.isEmpty() && stacks.size() < 20) {
            stacks.add(book.copy());
        }
        if (stacks.isEmpty()) {
            var bag = this.getMaidInv();
            int base = bag instanceof com.maidsmart.box.CompressionBoxMaidInv box
                    ? box.baseSlots() : bag.getSlots();
            for (int i = 0; i < base && i < bag.getSlots() && stacks.size() < 20; i++) {
                ItemStack stack = bag.getStackInSlot(i);
                if (!stack.isEmpty() && !AngelLoadout.isDisplayJunk(stack)) {
                    stacks.add(stack.copy());
                }
            }
        }
        if (stacks.isEmpty()) {
            return;
        }
        double cx = this.getX();
        double cy = this.getY() + 1.15D;
        double cz = this.getZ();
        int n = stacks.size();
        // R1452：鞠躬展示全部放在同一个环上（之前超过 10 件会拆成内外两圈）
        double radius = 2.05D;
        for (int i = 0; i < n; i++) {
            double a = Math.PI * 2.0D * i / n - Math.PI / 2.0D;
            this.spawnIntroDisplay(server, stacks.get(i),
                    cx + Math.cos(a) * radius,
                    cy,
                    cz + Math.sin(a) * radius);
        }
    }

    /** R1444：开场展示的单个静态图标（不发光，和复活绕体的「新增高亮」区分开）。
     * 生成时先沉在最终位置下方，由入场动画逐拍「浮」到环位，不再凭空出现。 */
    private void spawnIntroDisplay(ServerLevel server, ItemStack stack, double x, double y, double z) {
        // R1700：鞠躬展示同样拦瓶子
        if (AngelLoadout.isDisplayJunk(stack)) {
            return;
        }
        Display.ItemDisplay item = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, server);
        ItemStack shown = stack.copy();
        // R1466：鞠躬展示只是静态预览，不写入 glowSeen；第一次复活仍按新增物品全亮
        item.getSlot(0).set(shown);
        CompoundTag displayTag = new CompoundTag();
        displayTag.put("item", shown.save(server.registryAccess()));
        displayTag.putString("item_display", "ground");
        displayTag.putString("billboard", "center");
        displayTag.putInt("interpolation_duration", 2);
        displayTag.putFloat("view_range", 8.0F);
        displayTag.putFloat("width", 0.75F);
        displayTag.putFloat("height", 0.75F);
        displayTag.putBoolean("NoGravity", true);
        displayTag.putBoolean("Invulnerable", true);
        item.load(displayTag);
        item.setPos(x, y - 0.7D, z);
        CompoundTag tag = ((Entity) item).getPersistentData();
        tag.putBoolean("PromaidAngelIntroShowcase", true);
        tag.putUUID("PromaidAngelIntroOwner", this.getUUID());
        server.addFreshEntity(item);
        this.introShowcaseIds.add(item.getUUID());
        this.introShowcaseTargetY.add(y);
    }

    /** R1444：入场动画——鞠躬开始后逐拍把展示物从体内升到环位（每拍 0.06，≈12 拍走完）。 */
    private void tickIntroShowcaseEntrance(ServerLevel server) {
        if (this.introExitTicks > 0) {
            return;
        }
        for (int i = 0; i < this.introShowcaseIds.size() && i < this.introShowcaseTargetY.size(); i++) {
            Entity entity = server.getEntity(this.introShowcaseIds.get(i));
            if (!(entity instanceof Display.ItemDisplay item) || !item.isAlive()) {
                continue;
            }
            double target = this.introShowcaseTargetY.get(i);
            if (item.getY() < target - 0.01D) {
                item.setPos(item.getX(), Math.min(target, item.getY() + 0.06D), item.getZ());
            }
        }
    }

    /** R1444：出场动画——鞠躬结束后逐拍沉回体内，走完再移除，不再凭空消失。 */
    private void beginIntroShowcaseExit() {
        if (this.introShowcaseIds.isEmpty()) {
            return;
        }
        this.introExitTicks = 10;
    }

    private void tickIntroShowcaseExit(ServerLevel server) {
        if (this.introExitTicks <= 0) {
            return;
        }
        for (UUID id : this.introShowcaseIds) {
            Entity entity = server.getEntity(id);
            if (entity instanceof Display.ItemDisplay item && item.isAlive()) {
                item.setPos(item.getX(), item.getY() - 0.07D, item.getZ());
            }
        }
        if (--this.introExitTicks <= 0) {
            this.clearIntroShowcase(server);
        }
    }

    /** R1440：收掉开场展示（被复活退场打断 / 回 0 态；正常出场走 beginIntroShowcaseExit）。 */
    private void clearIntroShowcase(ServerLevel server) {
        if (this.introShowcaseIds.isEmpty() && this.introExitTicks <= 0) {
            return;
        }
        for (UUID id : this.introShowcaseIds) {
            Entity entity = server.getEntity(id);
            if (entity instanceof Display.ItemDisplay item && item.isAlive()) {
                item.discard();
            }
        }
        this.introShowcaseIds.clear();
        this.introShowcaseTargetY.clear();
        this.introExitTicks = 0;
    }

    /** 逐拍摆位：0~18% 从体内浮出，18%~80% 环绕，80%~100% 收束回体内。 */
    private void tickReviveOrbit(ServerLevel server, float progress) {
        if (this.reviveOrbitIds.isEmpty()) {
            return;
        }
        int n = this.reviveOrbitIds.size();
        float p = Math.max(0.0F, Math.min(1.0F, progress));
        double emerge = smoothStep(p / 0.18F);
        double gather = smoothStep((p - 0.80F) / 0.20F);
        // R1431：主环只按主环自己的件数均分整圈——书与图标各占自己的环，不再从主环切走
        // 一段角度；半径随件数增长（每件约 0.055 格弧长），后两段几十件也不会挤在一堆。
        int mainCount = this.orbitMainCount > 0 ? this.orbitMainCount : n;
        int mainItemCount = this.orbitMainItemCount > 0 ? this.orbitMainItemCount : n;
        int iconCount = com.maidsmart.combat.MaidSpellBookKit.LATE_SPELLS.length;
        // R1466：第 9 段多出 21 件万法饰品，环半径随件数放大，避免图标重叠
        double orbitRadius = Math.min(8.0D, 2.50D + mainCount * 0.085D);
        double radius = (0.05D + (orbitRadius - 0.05D) * emerge) * (1.0D - gather);
        double cx = this.getX();
        double base = this.getY() + 1.05D;
        double cz = this.getZ();
        double spin = p * Math.PI * 4.0D;
        for (int i = 0; i < n; i++) {
            Entity entity = server.getEntity(this.reviveOrbitIds.get(i));
            // 【R1425】绕体被外模打没/摘没 → 同拍按原物品原编号重建（含 -999 搬移的
            // 残骸：下面 setPos 会把位置写回环绕轨道），演出不再缺件。
            Display.ItemDisplay item = (entity instanceof Display.ItemDisplay found && found.isAlive())
                    ? found : this.respawnOrbitDisplay(server, i);
            if (item == null) {
                continue;
            }
            // R1429：法术书环——内圈、反向转、更高
            if (item.getPersistentData().getInt("PromaidAngelOrbitRing") == 1) {
                double bookAngle = -spin * 1.7D;
                // R1467：法术书环抬到头顶以上，半径收进光翼内缘，避免挡翅膀
                double bookRadius = 1.55D * emerge * (1.0D - gather);
                double bookY = base + 1.55D + Math.sin(p * Math.PI * 2.0D) * 0.18D;
                item.setPos(cx + Math.cos(bookAngle) * bookRadius, bookY,
                        cz + Math.sin(bookAngle) * bookRadius);
                continue;
            }
            // R1430/R1431：法术图标环——最内圈、转得更快，按环内序号均分一整圈
            if (item.getPersistentData().getInt("PromaidAngelOrbitRing") == 2) {
                int slot = Math.max(0, i - mainItemCount - 1);
                double iconAngle = -spin * 2.2D
                        + slot * (Math.PI * 2.0D / Math.max(1, iconCount));
                double iconRadius = 1.15D * emerge * (1.0D - gather);
                // R1467：法术图标环也抬到头顶以上
                double iconY = base + 1.05D
                        + Math.sin(p * Math.PI * 2.0D + slot * 0.5D) * 0.12D;
                item.setPos(cx + Math.cos(iconAngle) * iconRadius, iconY,
                        cz + Math.sin(iconAngle) * iconRadius);
                continue;
            }
            int mainSlot = i;
            if (this.orbitWeaponIndex >= 0 && i >= this.orbitWeaponIndex) {
                mainSlot = i + 1;
            }
            double a = spin + mainSlot * (Math.PI * 2.0D / Math.max(1, mainCount));
            double y = base + Math.sin(p * Math.PI * 2.0D + mainSlot * 0.35D)
                    * 0.18D * (1.0D - gather) + gather * 0.20D;
            item.setPos(cx + Math.cos(a) * radius, y, cz + Math.sin(a) * radius);
        }
        if (p >= 1.0F) {
            this.clearReviveOrbit(server);
        }
    }

    /** 收掉全部绕体物品；每个物品消失处留一点白光，配合复活开始/结束的爆炸。 */

    /** R1421：转场结束 / 复活 / 退场 / 摘实体时统一收掉舞台道具，绝不留到下一次。 */
    private void clearPhaseSetPiece() {
        if (this.phaseSetPiece != null) {
            this.phaseSetPiece.clear();
            this.phaseSetPiece = null;
        }
    }

    private void clearReviveOrbit(ServerLevel server) {
        // R1938：主环槽位数据与实体列表同进同出；即使列表为空也要复位，防止残留旧槽位。
        this.orbitMainCount = 0;
        this.orbitMainItemCount = 0;
        this.orbitWeaponIndex = -1;
        if (this.reviveOrbitIds.isEmpty()) {
            return;
        }
        for (UUID id : this.reviveOrbitIds) {
            Entity entity = server.getEntity(id);
            if (entity instanceof Display.ItemDisplay item && item.isAlive()) {
                AngelVfx.send(server, ParticleTypes.END_ROD, item.getX(), item.getY(),
                        item.getZ(), 3, 0.08D, 0.08D, 0.08D, 0.02D);
                item.discard();
            }
        }
        this.reviveOrbitIds.clear();
        this.reviveOrbitStacks.clear(); // 【R1425】物品栈快照与 UUID 列表同进同出
        this.reviveOrbitRings.clear();
        this.reviveOrbitGlow.clear();
    }

    /** 读档/重进时把上一局没来得及收的绕体物品清掉（只认自己的 UUID）。 */
    private void purgeOrphanOrbit(ServerLevel server) {
        List<Display.ItemDisplay> items = server.getEntitiesOfClass(Display.ItemDisplay.class,
                this.getBoundingBox().inflate(32.0D));
        for (Display.ItemDisplay item : items) {
            CompoundTag tag = ((Entity) item).getPersistentData();
            boolean orbit = tag.getBoolean("PromaidAngelOrbit")
                    && this.getUUID().equals(tag.getUUID("PromaidAngelOrbitOwner"));
            // R1440：开场静态展示同属舞台道具，读档/重进也要一起清
            boolean showcase = tag.getBoolean("PromaidAngelIntroShowcase")
                    && this.getUUID().equals(tag.getUUID("PromaidAngelIntroOwner"));
            // R1504：浮游炮展示枪同属舞台道具（读档后 HALO 状态为空，同一拍会重建）
            boolean funnel = tag.getBoolean("PromaidAngelFunnel")
                    && this.getUUID().equals(tag.getUUID("PromaidAngelFunnelOwner"));
            if (orbit || showcase || funnel) {
                item.discard();
            }
        }
        // R1645：弓弩组的隐形 ArmorStand（以及旧版残留的骷髅）按同一标记回收；
        // 读档后 HALO 状态为空，同一拍会重建，不 live 的一律清掉。
        for (LivingEntity holder : server.getEntitiesOfClass(LivingEntity.class,
                this.getBoundingBox().inflate(32.0D))) {
            CompoundTag tag = ((Entity) holder).getPersistentData();
            if (tag.getBoolean("PromaidAngelFunnel")
                    && this.getUUID().equals(tag.getUUID("PromaidAngelFunnelOwner"))
                    && !AngelArsenal.isLiveFunnel(this, holder.getUUID())) {
                holder.discard();
            }
        }
    }

    private static double smoothStep(float t) {
        float c = Math.max(0.0F, Math.min(1.0F, t));
        return c * c * (3.0F - 2.0F * c);
    }

    /** 复活期间每 10 拍来一圈末影粒子，把结界范围画出来（半径与真实推力一致） */
    private void reviveRing(ServerLevel server, double radius) {
        this.reviveRing(server, radius, 32);
    }

    private void reviveRing(ServerLevel server, double radius, int points) {
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2.0D * i / points;
            AngelVfx.send(server, ParticleTypes.END_ROD,
                    this.getX() + Math.cos(angle) * radius, this.getY() + 0.2D,
                    this.getZ() + Math.sin(angle) * radius, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
    }

    /** 一圈水平冲击波：越往外越细（外模 Boss式复活的多层扩散环） */
    private void shockRing(ServerLevel server, double radius, double yOff, int points) {
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2.0D * i / points;
            double x = this.getX() + Math.cos(angle) * radius;
            double z = this.getZ() + Math.sin(angle) * radius;
            AngelVfx.send(server, ParticleTypes.END_ROD, x, this.getY() + yOff, z,
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
            if (i % 2 == 0) {
                AngelVfx.send(server, ParticleTypes.CLOUD, x, this.getY() + yOff, z,
                        1, 0.02D, 0.01D, 0.02D, 0.0D);
            }
        }
    }

    /** 双螺旋：两条末影光带绕着她向上卷（复活期间的「外模 Boss感」主要来自它） */
    private void reviveSpiral(ServerLevel server, int arms) {
        double t = (AngelRules.REVIVE_TICKS - this.reviveTicks) * 0.16D;
        double height = ((AngelRules.REVIVE_TICKS - this.reviveTicks) % 80) / 80.0D * 2.8D;
        double radius = 1.1D + Math.sin(t) * 0.25D;
        for (int arm = 0; arm < arms; arm++) {
            double angle = t + arm * (Math.PI * 2.0D / arms);
            AngelVfx.send(server, ParticleTypes.END_ROD,
                    this.getX() + Math.cos(angle) * radius,
                    this.getY() + 0.25D + height,
                    this.getZ() + Math.sin(angle) * radius,
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
    }

    /** 直上天顶的光柱（每 20 拍一根，配合冲击环把复活范围标出来） */
    private void reviveBeam(ServerLevel server) {
        for (int i = 0; i < 14; i++) {
            AngelVfx.send(server, ParticleTypes.END_ROD, this.getX(),
                    this.getY() + 0.2D + i * 0.75D, this.getZ(),
                    1, 0.04D, 0.0D, 0.04D, 0.0D);
        }
    }

    /**
     * 外模 Boss同款「结界」：把圈内单位往外推。
     * R1577：推力保留 35% 下限——旧版贴边时趋近 0，玩家站在 11 格像没被推；
     * 复活开场用 2.4 一次性弹开，之后每拍维持 0.9。
     */
    private void repelNearby(ServerLevel server, double strength) {
        double radius = AngelRules.REVIVE_PUSH_RADIUS;
        for (Entity other : server.getEntitiesOfClass(Entity.class,
                this.getBoundingBox().inflate(radius))) {
            if (other == this) {
                continue;
            }
            double dx = other.getX() - this.getX();
            double dz = other.getZ() - this.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist >= radius) {
                continue;
            }
            if (dist < 0.01D) {
                dx = 0.5D;
                dz = 0.0D;
                dist = 0.5D;
            }
            double push = strength * Math.max(0.35D, 1.0D - dist / radius);
            Vec3 motion = other.getDeltaMovement();
            // 竖直分量原样保留：只往圈外推，不往上抛
            other.setDeltaMovement(new Vec3(dx / dist * push, motion.y, dz / dist * push));
            // hasImpulse / hurtMarked：后者让服务端把速度包发给玩家
            other.hasImpulse = true;
            other.hurtMarked = true;
        }
    }

    // ---------------------------------------------------------------- 生成 / 持久化 / 掉落

    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty,
                                        MobSpawnType type, SpawnGroupData data) {
        // R1561/R1600：一世界一只 + 全域寻回——64/128 的找回死区不复存在：
        // 档案/已加载里她还在世 → 空闲就把她召到生成点最近的玩家身边（本次生成作废）；
        // 她正在战斗/演出/复活 → 拦下本次生成提示；R1624：正在退场（farewell/leaving/dying）
        // 也不放行——退场中再放一只出过双天使 bug，一律等她退完再召。
        if (!this.level().isClientSide) {
            EntityBulletAngel existing = findAnyAngel(this.level());
            if (existing != null && existing != this) {
                // R1635：召回无条件成立（用户口径：玩家的传送请求一律答应）——战斗 / 演出 /
                // 复活中也把她叫过来，不再回「无法再召唤第二只」那句拒绝。R1622 的聊天召回
                // 已经是这条口径，刷怪蛋与 /summon 走的是同一段，现在一并统一。
                Player nearest = this.nearestPlayerToSelf();
                if (nearest != null) {
                    existing.summonTo(nearest);
                }
                existing.noteLocator();
                com.maidsmart.tool.PromaidLog.log("枪弹天使", "一世界一只：已把在世的她召回玩家身边");
                existing.notifySpawnSummoned();
                this.discardAsSpawnBlocked();
                return data;
            }
            // R1624：她正在退场也不放行——与上面的战斗拦截同一口径，退完再召
            EntityBulletAngel departing = findDepartingAngel(this.level());
            if (departing != null) {
                com.maidsmart.tool.PromaidLog.log("枪弹天使",
                        "一世界一只：她正在退场，本次生成作废（退完再召）");
                departing.notifySpawnBlocked(false);
                this.discardAsSpawnBlocked();
                return data;
            }
        }
        this.setPersistenceRequired();
        // R1593：旧存档的屏障壳可能正好罩着出生点
        this.clearSpawnBarriers();
        // R1594：生成即落位——别让第一次出现就悬在半空
        if (this.level() instanceof ServerLevel spawnLevel) {
            this.settleToGround(spawnLevel);
        }
        this.applyAngelCore(this.getMaxHealth());
        AngelLoadout.ensureBigBackpack(this);
        // R1555：问候按熟度/久别/心情选——就近玩家当「重逢对象」，没人看见才说通用召唤句
        Player greetTarget = null;
        double greetBest = Double.MAX_VALUE;
        if (this.level() instanceof ServerLevel greetLevel) {
            for (Player player : greetLevel.players()) {
                if (!player.isAlive() || player.isSpectator()) {
                    continue;
                }
                double dist = player.distanceToSqr(this.getX(), this.getY(), this.getZ());
                if (dist < greetBest) {
                    greetBest = dist;
                    greetTarget = player;
                }
            }
        }
        if (greetTarget != null && greetBest <= 32.0D * 32.0D) {
            this.sayGreeting(greetTarget);
        }
        SpawnGroupData result = super.finalizeSpawn(level, difficulty, type, data);
        // 排班要压在上面的 super 之后：女仆框架 生成时会自己写一份默认白班
        this.ensureAllDaySchedule();
        return result;
    }

    /** 她不捡地上的东西与经验：女仆框架 的四条拾取入口全部重写成空 */
    @Override
    public boolean pickupItem(net.minecraft.world.entity.item.ItemEntity entity, boolean simulate) {
        return false;
    }

    @Override
    public void pickupXPOrb(net.minecraft.world.entity.ExperienceOrb orb) {
        // 不吸经验
    }

    @Override
    public boolean pickupArrow(net.minecraft.world.entity.projectile.AbstractArrow arrow, boolean simulate) {
        return false;
    }

    @Override
    public boolean canPickup(Entity entity, boolean simulate) {
        return false;
    }

    @Override
    public boolean canPickup(Entity entity) {
        return false;
    }

    /** 她不播语音包：环境 / 受击 / 死亡三条默认声音全部静音（自己的台词走聊天栏） */
    @Override
    protected net.minecraft.sounds.SoundEvent getAmbientSound() {
        return null;
    }

    @Override
    protected net.minecraft.sounds.SoundEvent getHurtSound(DamageSource source) {
        return null;
    }

    @Override
    protected net.minecraft.sounds.SoundEvent getDeathSound() {
        return null;
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    /**
     * R1375：不掉墓碑。女仆框架 的 {@code 女仆基类} 把 {@code dropEquipment()} 整条换成了
     * 「生成女仆墓碑、把背包/饰品/胶卷塞进去」，而天使的主人是哨兵 UUID，这个分支对她恒成立。
     * 被「寰宇支配之剑」这类绕过本类受击闸门、直接走 {@code LivingEntity.die()} 的伤害打死时，
     * 原地就会刷出一块墓碑。她的退场本来就是「没有战利品、没有掉落」，这里把整条掉落链掐掉。
     */
    @Override
    protected void dropEquipment() {
    }

    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean recentlyHit) {
        // 打死没有奖励，也不掉装备
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        if (!this.level().isClientSide && this.tickCount > 0) {
            this.skipExternalLiveReload();
            return;
        }
        super.readAdditionalSaveData(tag);
        this.loadedFromDisk = true;
        // R2091：读档/外部写入一律锁回哨兵主人与非驯服态，避免鞭子等模组改写主人。
        this.enforceOwnerLock();
        // 女仆框架 读档时若 NBT 里没有 MaidBackpackType 会回落成空背包（只有 6 格），这里补回大背包
        AngelLoadout.ensureBigBackpack(this);
        this.setPhase(AngelPhase.of(tag.getInt("AngelPhase")));
        this.frostwingActive = tag.getBoolean("AngelFrostwing");
        // R1863：读档时 setPhase 不重发本段装备——第一拍巡检发现缺件/书单为空就补发一次。
        this.loadoutPending = true;
        // R1555：心情与回归锚点随身
        this.angelMood = Math.max(0, Math.min(100, tag.getInt("AngelMood")));
        this.moodRegenDay = tag.getLong("AngelMoodDay");
        this.totems = tag.getInt("AngelTotems");
        this.skippedPhase = tag.getBoolean("AngelSkipped");
        this.breakout = tag.getBoolean("AngelBreakout");
        String uuid = tag.getString("AngelChallenger");
        this.challenger = uuid.isEmpty() ? null : UUID.fromString(uuid);
        this.battleOrigin = tag.getInt("AngelBattleOrigin");
        this.domainSet = tag.getBoolean("AngelDomain");
        if (this.domainSet) {
            this.domainX = tag.getDouble("AngelDomainX");
            this.domainY = tag.getDouble("AngelDomainY");
            this.domainZ = tag.getDouble("AngelDomainZ");
        }
        this.domainAnchored = this.domainSet;
        // R1379：光块位置与天气原样一并落盘——区块卸载 / 重启时若丢了这两份，
        // 那颗 15 级光块就永远留在世界里，抢来的雷雨也不会还回去。
        if (tag.contains("AngelLightY")) {
            this.selfLightPos = new net.minecraft.core.BlockPos(tag.getInt("AngelLightX"),
                    tag.getInt("AngelLightY"), tag.getInt("AngelLightZ"));
        }
        // R1457：龙卷风的两颗隐藏光源也要在重进存档时撤掉，否则会留在旧位置。
        this.tornadoLightBase = null;
        this.tornadoLightMid = null;
        if (this.level() instanceof ServerLevel lightServer) {
            for (String key : new String[]{"AngelTornadoLightB", "AngelTornadoLightM"}) {
                if (tag.contains(key + "Y")) {
                    com.maidsmart.tool.MaidHeldLight.clearExternal(lightServer,
                            new net.minecraft.core.BlockPos(tag.getInt(key + "X"),
                                    tag.getInt(key + "Y"), tag.getInt(key + "Z")));
                }
            }
        }
        this.stormOwned = tag.getBoolean("AngelStormOwned");
        this.stormWasRaining = tag.getBoolean("AngelStormRain");
        this.stormWasThundering = tag.getBoolean("AngelStormThunder");
        // R1385：维度台词用——读档落在同维度不重复报到
        String dim = tag.getString("AngelDim");
        this.lastDimension = dim.isEmpty() ? null : ResourceLocation.parse(dim);
        // R1440：发光历史随实体落盘——区块卸载/重进后，旧物品仍然不会重新发光
        this.glowSeen.clear();
        var glowList = tag.getList("AngelGlowSeen", 8);
        for (int i = 0; i < glowList.size(); i++) {
            this.glowSeen.add(glowList.getString(i));
        }
        this.ensureAllDaySchedule();
    }

    /** R2007：外部模组对已存活实体回灌 NBT 时，不覆盖当前战斗/复活/死亡状态，只确保同步血量项可用。 */
    private void skipExternalLiveReload() {
        float max = Math.max(1.0F, this.getMaxHealth());
        float core = AngelGuard.coreHealth(this);
        float safe = (Float.isFinite(core) && core > 0.0F) ? Math.min(core, max) : max;
        if (!AngelGuard.ensureHealthData(this, safe)) {
            AngelGuard.writeRawHealth(this, safe);
        }
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("AngelPhase", this.getPhase().index());
        tag.putBoolean("AngelFrostwing", this.frostwingActive);
        tag.putInt("AngelTotems", this.totems);
        // R1555：心情与回归锚点随身
        tag.putInt("AngelMood", this.angelMood);
        tag.putLong("AngelMoodDay", this.moodRegenDay);
        tag.putBoolean("AngelSkipped", this.skippedPhase);
        tag.putBoolean("AngelBreakout", this.breakout);
        tag.putString("AngelChallenger", this.challenger == null ? "" : this.challenger.toString());
        // R1858：战斗来源随存档走——否则自动索敌的战斗重进后被当成 0（玩家挑战），J 键失效。
        tag.putInt("AngelBattleOrigin", this.battleOrigin);
        tag.putBoolean("AngelDomain", this.domainSet);
        if (this.domainSet) {
            tag.putDouble("AngelDomainX", this.domainX);
            tag.putDouble("AngelDomainY", this.domainY);
            tag.putDouble("AngelDomainZ", this.domainZ);
        }
        if (this.selfLightPos != null) {
            tag.putInt("AngelLightX", this.selfLightPos.getX());
            tag.putInt("AngelLightY", this.selfLightPos.getY());
            tag.putInt("AngelLightZ", this.selfLightPos.getZ());
        }
        if (this.tornadoLightBase != null) {
            tag.putInt("AngelTornadoLightBX", this.tornadoLightBase.getX());
            tag.putInt("AngelTornadoLightBY", this.tornadoLightBase.getY());
            tag.putInt("AngelTornadoLightBZ", this.tornadoLightBase.getZ());
        }
        if (this.tornadoLightMid != null) {
            tag.putInt("AngelTornadoLightMX", this.tornadoLightMid.getX());
            tag.putInt("AngelTornadoLightMY", this.tornadoLightMid.getY());
            tag.putInt("AngelTornadoLightMZ", this.tornadoLightMid.getZ());
        }
        tag.putBoolean("AngelStormOwned", this.stormOwned);
        tag.putBoolean("AngelStormRain", this.stormWasRaining);
        tag.putBoolean("AngelStormThunder", this.stormWasThundering);
        tag.putString("AngelDim", this.lastDimension == null ? "" : this.lastDimension.toString());
        var glowList = new net.minecraft.nbt.ListTag();
        for (String key : this.glowSeen) {
            glowList.add(net.minecraft.nbt.StringTag.valueOf(key));
        }
        tag.put("AngelGlowSeen", glowList);
    }
}
