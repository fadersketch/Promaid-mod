package com.maidsmart.angel;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.maidsmart.combat.MaidMaceSmashBehavior;
import com.maidsmart.combat.MaidReach;
import com.maidsmart.combat.SpearCoreCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import org.joml.Vector2d;
import org.joml.Vector3f;

/**
 * 枪弹天使的七段攻击链路 —— R1322 先接第 1 段（长矛冲刺）与第 2 段（重锤 + 风弹）。
 *
 * <p>她不是女仆，挂不上 {@code Behavior<女仆基类>}，所以这里只做一层薄壳：
 * 长矛的蓄力/伤害窗口整套复用 {@link SpearCoreCompat}（长矛核心自己的 onUseTick），
 * 重锤的落差加成复用 {@link MaidMaceSmashBehavior#maceFallBonus(float)}；
 * 只有「怎么走、什么时候收招」这套节奏由本类驱动。第 3~7 段还没接线，仍交给原版近战。
 */
public final class AngelArsenal {

    private static final Map<UUID, State> STATES = new HashMap<>();
    /** R1502：枪环外挂枪的每轮状态（六把满配枪 + 下一次齐射拍）。 */
    private static final Map<UUID, HaloGuns.HaloState> HALO = new HashMap<>();

    /** 一段链路：phase 换了就重来；stage 0 起手/接近，1 冲刺或腾空；cooldown 收招 */
    private static final class State {
        int phase = -1;
        int stage;
        int ticks;
        int cooldown;
        int bounces;
        int healTicks;
        int healCooldown;
        final java.util.List<BlockPos> waterPositions = new java.util.ArrayList<>();
        long waterTick;
        boolean clutchedThisFall;
        long clutchCd;
        int spearPhase;
        int chargeTicks;
        float chargeStartHp;
        int pressedTicks;
        boolean windowForced;
        int reclaimFails;
        int fleeTicks;
        int hopCooldown;
        int probeCd;
        double leapPeakY;
        int meleeCd;
        int shieldTicks;
        int airPhase;
        int airTicks;
        int airSweepTicks;
        int airSwoopTicks;
        double airSpeed;
        double airPeak;
        boolean boosted;
        int fireTicks;
        double fireScale;
        boolean fireAssist;
        double airAngle;
        double airRadius;
        double airHeight;
        double airClockwise = 1.0D;
        double airAnchorX;
        double airAnchorY;
        double airAnchorZ;
        double airMoveX;
        double airMoveY;
        double airMoveZ;
        double airPrevX;
        double airPrevY;
        double airPrevZ;
        boolean airHasPrev;
        int airProbeCd;
    }

    private AngelArsenal() {
    }

    /** 每拍由实体在战斗分支里调用（复活/收手期间不调） */
    public static void tick(EntityBulletAngel angel, ServerLevel server) {
        LivingEntity target = angel.m_5448_();
        if (target == null || !target.m_6084_()) {
            forget(angel.m_20148_());
            return;
        }
        State state = state(angel);
        int phase = angel.getPhase().index();
        if (state.phase != phase) {
            state.phase = phase;
            state.stage = 0;
            state.ticks = 0;
            state.cooldown = 0;
            state.bounces = 0;
            state.spearPhase = 0;
            state.probeCd = 0;
            angel.m_20242_(false);
            if (phase == 3) {
                equipElytra(angel);
            } else {
                dropElytra(angel);
                setGliding(angel, false);
            }
            equip(angel, phase);
            com.maidsmart.tool.PromaidLog.log("枪弹天使", "链路换段 phase=" + phase
                    + " 主手=" + angel.m_21205_().m_41720_());
        }
        face(angel, target);
        if (state.shieldTicks > 0) {
            state.shieldTicks--;
        }
        tickShield(angel, target, state, phase);
        if (state.healTicks > 0) {
            tickHeal(angel, server, target, state);
            return;
        }
        if (angel.m_21233_() - angel.m_21223_() >= AngelRules.HEAL_MISSING_HEALTH) {
            state.healTicks = AngelRules.HEAL_TICKS;
            angel.m_21573_().m_26573_();
            angel.m_21008_(InteractionHand.OFF_HAND, stackOf("minecraft", "enchanted_golden_apple"));
            return;
        }
        if (state.cooldown > 0) {
            state.cooldown--;
            // 同女仆：重锤冷却期间她的普通近战仍在打，不是站着等
            if (phase == 2) {
                tickMelee(angel, server, target, state);
            } else {
                reposition(angel, target);
            }
            return;
        }
        if (phase == 1) {
            tickSpear(angel, server, target, state);
        } else if (phase == 2) {
            tickMace(angel, server, target, state);
        } else if (phase == 3) {
            tickAirSpear(angel, server, target, state);
        }
        // 4~7 段未接线：这里不跑任何通用回退，避免干扰各段状态机
    }

    /** 战斗中吃附魔金苹果：停手 1.6 秒，边吃边回血，吃完给吸收/再生/抗性 */
    private static void tickHeal(EntityBulletAngel angel, ServerLevel server,
                                  LivingEntity target, State state) {
        face(angel, target);
        angel.m_21573_().m_26573_();
        if (state.healTicks % 8 == 0) {
            SoundEvent eat = sound("entity.generic.eat");
            if (eat != null) {
                server.m_5594_(null, angel.m_20183_(), eat, SoundSource.PLAYERS, 1.0F, 1.0F);
            }
            AngelVfx.send(server, ParticleTypes.f_123810_, angel.m_20185_(),
                    angel.m_20186_() + 1.2D, angel.m_20189_(), 4, 0.25D, 0.15D, 0.25D, 0.02D);
        }
        if (--state.healTicks <= 0) {
            applyAppleEffects(angel);
            angel.m_5810_();
            equip(angel, angel.getPhase().index());
        }
    }

    /** 附魔金苹果的效果（借注册表取效果，避开 SRG 字段名） */
    private static void applyAppleEffects(EntityBulletAngel angel) {
        // R1780：原版附魔金苹果为再生 II 20 秒；旧版误写成 V 级 30 秒，解控后回血过猛。
        addEffect(angel, "absorption", 2400, 3);
        addEffect(angel, "regeneration",
                AngelRecoveryRules.ENCHANTED_GOLDEN_APPLE_REGEN_TICKS,
                AngelRecoveryRules.GOLDEN_APPLE_REGEN_AMPLIFIER);
        addEffect(angel, "resistance", 6000, 0);
        addEffect(angel, "fire_resistance", 6000, 0);
    }

    private static void addEffect(EntityBulletAngel angel, String path, int ticks, int amplifier) {
        var effect = ForgeRegistries.MOB_EFFECTS.getValue(new ResourceLocation("minecraft", path));
        if (effect != null) {
            angel.m_7292_(new MobEffectInstance(effect, ticks, amplifier));
        }
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static SoundEvent sound(String path) {
        return ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation("minecraft", path));
    }

    // ---------------------------------------------------------------- 第 1 段：长矛（照女仆长矛作战状态机）

    private static void tickSpear(EntityBulletAngel angel, ServerLevel server,
                                   LivingEntity target, State state) {
        double distSqr = angel.m_20275_(target.m_20185_(), target.m_20186_(), target.m_20189_());
        if (distSqr > AngelRules.SPEAR_REENGAGE_DIST * AngelRules.SPEAR_REENGAGE_DIST) {
            state.spearPhase = 0;
            chase(angel, target);
            return;
        }
        if (state.hopCooldown > 0) {
            state.hopCooldown--;
        }
        if (state.spearPhase == 0) {
            // 接近：7 格外先追；5 格内贴脸没有助跑距离，先后跳拉开（同女仆）
            if (distSqr > AngelRules.SPEAR_ENGAGE_SQR) {
                chase(angel, target);
                return;
            }
            if (distSqr < AngelRules.SPEAR_MIN_APPROACH_SQR && state.hopCooldown <= 0) {
                state.spearPhase = 2;
                state.fleeTicks = 0;
                state.hopCooldown = AngelRules.SPEAR_HOP_LOCK_TICKS;
                return;
            }
            if (SpearCoreCompat.claimCharge(angel)) {
                angel.m_21573_().m_26573_();
                state.spearPhase = 1;
                state.chargeTicks = 0;
                state.pressedTicks = 0;
                state.windowForced = false;
                state.reclaimFails = 0;
                state.chargeStartHp = target.m_21223_();
                com.maidsmart.tool.PromaidLog.log("枪弹天使", "长矛：架矛冲锋 dist="
                        + fmt(Math.sqrt(distSqr)) + " 目标血=" + target.m_21223_());
            } else {
                chase(angel, target);
            }
            return;
        }
        if (state.spearPhase == 1) {
            tickSpearCharge(angel, target, distSqr, state);
            return;
        }
        tickSpearRetreat(angel, target, distSqr, state);
    }

    private static void tickSpearCharge(EntityBulletAngel angel, LivingEntity target,
                                         double distSqr, State state) {
        if (--state.probeCd <= 0) {
            state.probeCd = 20;
            com.maidsmart.tool.PromaidLog.log("枪弹天使", "长矛探针 dist=" + fmt(Math.sqrt(distSqr))
                    + " 拍=" + state.chargeTicks + " 蓄力=" + SpearCoreCompat.isCharging(angel)
                    + " 窗口=" + state.windowForced + " 目标血=" + target.m_21223_());
        }
        state.chargeTicks++;
        boolean hit = target.m_21223_() < state.chargeStartHp;
        if (hit || state.chargeTicks > AngelRules.SPEAR_MAX_CHARGE_TICKS) {
            endSpearCharge(angel, state);
            return;
        }
        if (!SpearCoreCompat.isCharging(angel)) {
            if (SpearCoreCompat.claimCharge(angel)) {
                state.chargeTicks = 0;
                state.pressedTicks = 0;
                state.windowForced = false;
                state.chargeStartHp = target.m_21223_();
            } else if (++state.reclaimFails > 3) {
                endSpearCharge(angel, state);
                return;
            }
        } else {
            state.reclaimFails = 0;
        }
        double inner = SpearCoreCompat.reach(angel.m_21205_());
        if (!state.windowForced) {
            if (distSqr <= MaidReach.BASE * MaidReach.BASE && SpearCoreCompat.openDamageWindow(angel)) {
                state.windowForced = true;
            }
        } else if (distSqr > inner * inner) {
            SpearCoreCompat.openDamageWindow(angel);
        }
        boolean inRange = distSqr <= inner * inner || state.chargeTicks >= AngelRules.SPEAR_HOLD_TICKS;
        if (!inRange) {
            chase(angel, target);
            return;
        }
        if (distSqr < 2.0D && ++state.pressedTicks > AngelRules.SPEAR_PRESSED_MAX_TICKS) {
            endSpearCharge(angel, state);
            return;
        }
        // 贴身还在往外走 = 已经冲过身位，收矛后撤，否则下一拍会原地 180° 拧
        if (distSqr < 2.56D) {
            Vec3 motion = angel.m_20184_();
            double ax = target.m_20185_() - angel.m_20185_();
            double az = target.m_20189_() - angel.m_20189_();
            if (motion.f_82479_ * ax + motion.f_82481_ * az < 0.0D) {
                endSpearCharge(angel, state);
                return;
            }
        }
        ram(angel, target);
    }

    private static void endSpearCharge(EntityBulletAngel angel, State state) {
        SpearCoreCompat.stopCharge(angel);
        state.spearPhase = 2;
        state.fleeTicks = 0;
        state.pressedTicks = 0;
        state.reclaimFails = 0;
        state.windowForced = false;
        com.maidsmart.tool.PromaidLog.log("枪弹天使", "长矛：收矛后撤");
    }

    /** 后撤 = 朝背离方向「蹬一次」（同女仆 HOP_H/HOP_V：水平 1.10、垂直 0.55），随后立刻回接近段 */
    private static void tickSpearRetreat(EntityBulletAngel angel, LivingEntity target,
                                          double distSqr, State state) {
        double dx = angel.m_20185_() - target.m_20185_();
        double dz = angel.m_20189_() - target.m_20189_();
        double len = Math.max(0.01D, Math.sqrt(dx * dx + dz * dz));
        angel.m_20256_(new Vec3(dx / len * 1.10D, 0.55D, dz / len * 1.10D));
        angel.f_19864_ = true;
        state.spearPhase = 0;
        state.hopCooldown = AngelRules.SPEAR_HOP_LOCK_TICKS;
        state.shieldTicks = AngelRules.SHIELD_RETREAT_TICKS;
    }

    /** 追击：直线压上去（同女仆 chase） */
    private static void chase(EntityBulletAngel angel, LivingEntity target) {
        angel.m_21573_().m_26519_(target.m_20185_(), target.m_20186_(), target.m_20189_(), 1.0D);
    }

    /** 冲锋：移动控制指向目标前导点（同女仆 ram；她已经有明显速度时不插手） */
    private static void ram(EntityBulletAngel angel, LivingEntity target) {
        Vec3 motion = angel.m_20184_();
        if (Math.sqrt(motion.f_82479_ * motion.f_82479_ + motion.f_82481_ * motion.f_82481_) > 0.5D) {
            return;
        }
        angel.m_21573_().m_26573_();
        double dx = target.m_20185_() - angel.m_20185_();
        double dz = target.m_20189_() - angel.m_20189_();
        double len = Math.max(0.01D, Math.sqrt(dx * dx + dz * dz));
        double lead = len > 3.0D ? 1.5D : 0.0D;
        angel.m_21566_().m_6849_(target.m_20185_() + dx / len * lead, angel.m_20186_(),
                target.m_20189_() + dz / len * lead, AngelRules.SPEAR_SPEED);
    }

    // ---------------------------------------------------------------- 第 2 段：重锤 + 风弹（照女仆 MaidMaceSmashBehavior）

    private static void tickMace(EntityBulletAngel angel, ServerLevel server,
                                  LivingEntity target, State state) {
        if (state.stage == 0) {
            double dist = Math.sqrt(angel.m_20275_(target.m_20185_(), target.m_20186_(), target.m_20189_()));
            if (!angel.m_20096_() || dist > AngelRules.MACE_LEAP_RANGE) {
                chase(angel, target);
                return;
            }
            angel.m_21573_().m_26573_();
            state.stage = 1;
            state.ticks = 0;
            state.bounces = 0;
            state.leapPeakY = angel.m_20186_();
            // 同女仆：风弹起跳 1.7；起跳当拍就把水平速度交给 steerAir
            angel.m_20256_(new Vec3(0.0D, AngelRules.MACE_JUMP_UP, 0.0D));
            angel.f_19864_ = true;
            steerAir(angel, target);
            server.m_5594_(null, angel.m_20183_(), SoundEvents.f_11852_, SoundSource.PLAYERS, 0.8F, 0.7F);
            return;
        }
        state.ticks++;
        state.leapPeakY = Math.max(state.leapPeakY, angel.m_20186_());
        steerAir(angel, target);
        if (state.ticks < 3) {
            return;
        }
        // 同女仆：竖直速度向下且脚下有地 = 落点帧；否则继续在空中追
        boolean aboutToLand = angel.m_20184_().f_82480_ < 0.0D && isNearGround(server, angel);
        if (!angel.m_20096_() && !aboutToLand && state.ticks < AngelRules.MACE_AIR_MAX_TICKS) {
            return;
        }
        LivingEntity victim = nearestVictim(angel);
        // 同女仆空袭后门：按「本轮最高点 → 当前」结算落差，而不是只看最后几拍
        // R1728：封顶 8 格（与 maceFallBonus / forcedFallDistance 同一口径）
        float forcedFall = (float) Math.min(8.0D,
                Math.max(angel.f_19789_, state.leapPeakY - angel.m_20186_()));
        boolean smashed = victim != null && smash(angel, server, victim, forcedFall);
        if (smashed && victim != null && angel.m_6779_(victim)) {
            angel.setTargetInternal(victim); // 同女仆 lockTarget：下一跳朝真正砸中的那个
        }
        int windBurst = MaidMaceSmashBehavior.windBurstLevel(angel.m_21205_());
        // R1778：对齐原版猛击口径——本轮实际落差超过 1.5 格才弹跳并铺风团
        //（MaceItem.canSmashAttack 同款）；低于这个高度只留近战伤害与落地音效
        boolean smashReached = AngelRangeLimits.canSmash(forcedFall);
        if (smashed && windBurst > 0 && smashReached) {
            state.bounces++;
            Vec3 motion = angel.m_20184_();
            double want = AngelRules.MACE_BOUNCE_UP + 0.2D * (windBurst - 1);
            angel.m_20256_(new Vec3(motion.f_82479_, Math.max(motion.f_82480_, want), motion.f_82481_));
            angel.f_19864_ = true;
            state.ticks = 0;
            state.leapPeakY = angel.m_20186_();
            windBurst(server, angel);
            steerAir(angel, target);
            return;
        }
        state.stage = 0;
        state.ticks = 0;
        state.cooldown = 20;
        angel.m_183634_();
    }

    /** 落点附近最近的活敌人（同女仆 nearestVictim，4 格） */
    private static LivingEntity nearestVictim(EntityBulletAngel angel) {
        LivingEntity best = null;
        double bestSqr = AngelRules.MACE_HIT_RADIUS * AngelRules.MACE_HIT_RADIUS;
        for (LivingEntity candidate : angel.m_9236_().m_6443_(LivingEntity.class,
                angel.m_20191_().m_82400_(AngelRules.MACE_HIT_RADIUS),
                e -> e != angel && e.m_6084_())) {
            double sqr = angel.m_20280_(candidate);
            if (sqr < bestSqr) {
                bestSqr = sqr;
                best = candidate;
            }
        }
        return best;
    }

    /** 同女仆 isNearGround：脚下 0~1 格有非空气方块 */
    private static boolean isNearGround(ServerLevel server, EntityBulletAngel angel) {
        for (int i = 0; i <= 1; i++) {
            BlockPos probe = new BlockPos(angel.m_20183_().m_123341_(),
                    angel.m_20183_().m_123342_() + i, angel.m_20183_().m_123343_());
            if (!server.m_8055_(probe).m_60795_()) {
                return true;
            }
        }
        return false;
    }

    /** 空中每拍把水平速度重写成「朝目标、按剩余距离给量」（同女仆 steerAir） */
    private static void steerAir(EntityBulletAngel angel, LivingEntity target) {
        Vec3 motion = angel.m_20184_();
        double dx = target.m_20185_() - angel.m_20185_();
        double dz = target.m_20189_() - angel.m_20189_();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal <= 0.30D) {
            return;
        }
        double want = Math.min(0.85D, horizontal * 0.25D);
        angel.m_20256_(new Vec3(dx / horizontal * want, motion.f_82480_, dz / horizontal * want));
        angel.f_19864_ = true;
    }

    /** 同女仆时机举盾：近战 8 格、远程 15 格且有视线；长矛只在后撤段举，蓄力/吃喝时不抢槽位 */
    private static void tickShield(EntityBulletAngel angel, LivingEntity target,
                                   State state, int phase) {
        boolean raising = angel.m_6117_()
                && angel.m_21211_().m_41720_() instanceof net.minecraft.world.item.ShieldItem;
        if (phase == 3 || angel.m_6117_() || !wantShield(angel, target, state, phase)) {
            if (raising) {
                angel.m_5810_();
            }
            return;
        }
        if (!raising) {
            angel.m_21008_(InteractionHand.OFF_HAND, shieldStack());
            angel.m_6672_(InteractionHand.OFF_HAND);
        }
    }

    private static boolean wantShield(EntityBulletAngel angel, LivingEntity target,
                                      State state, int phase) {
        if (phase == 1) {
            return state.shieldTicks > 0;
        }
        double dist = angel.m_20270_(target);
        if (isRangedAttacker(target)) {
            return dist < 15.0D && com.maidsmart.combat.SelfPreservationBehavior.hasSight(angel, target);
        }
        return dist < 8.0D;
    }

    private static boolean isRangedAttacker(LivingEntity target) {
        if (target instanceof net.minecraft.world.entity.monster.RangedAttackMob) {
            return true;
        }
        for (ItemStack stack : new ItemStack[]{target.m_21205_(), target.m_21206_()}) {
            Item item = stack.m_41720_();
            if (item instanceof net.minecraft.world.item.ProjectileWeaponItem
                    || item instanceof net.minecraft.world.item.TridentItem
                    || com.maidsmart.combat.GunCompat.isGun(stack)) {
                return true;
            }
        }
        return false;
    }

    /** 非起跳段：跟普通女仆一样平A（3 格内 20 拍一刀），冷却期也照打 */
    private static void tickMelee(EntityBulletAngel angel, ServerLevel server,
                                  LivingEntity target, State state) {
        double distSqr = angel.m_20275_(target.m_20185_(), target.m_20186_(), target.m_20189_());
        if (distSqr > 9.0D) {
            angel.m_21573_().m_26519_(target.m_20185_(), target.m_20186_(), target.m_20189_(), 1.0D);
            return;
        }
        angel.m_21573_().m_26573_();
        if (state.meleeCd > 0) {
            state.meleeCd--;
            return;
        }
        state.meleeCd = 20;
        angel.m_6674_(InteractionHand.MAIN_HAND);
        meleeHit(angel, server, target, false);
    }

    /** 落地那一下：走女仆 hitOne 同一套（附魔增伤 + 重锤落差 + 击退 + 附魔后效） */
    private static boolean smash(EntityBulletAngel angel, ServerLevel server, LivingEntity target,
                                 float forcedFall) {
        angel.m_6674_(InteractionHand.MAIN_HAND);
        if (!target.m_6084_()) {
            return false;
        }
        boolean hit = meleeHit(angel, server, target, true, forcedFall);
        if (hit && MaidMaceSmashBehavior.windBurstLevel(angel.m_21205_()) > 0) {
            // 同女仆：风暴爆炸以她为圆心，被砸这个只留小幅击退，人留在脚下
            Vec3 tv = target.m_20184_();
            double h2 = Math.sqrt(tv.f_82479_ * tv.f_82479_ + tv.f_82481_ * tv.f_82481_);
            double h = Math.min(h2, 0.45D);
            double ky = Math.min(tv.f_82480_, 0.30D);
            if (h2 > h || tv.f_82480_ > ky) {
                double k = h2 > 1.0E-4D ? h / h2 : 0.0D;
                target.m_20256_(new Vec3(tv.f_82479_ * k, ky, tv.f_82481_ * k));
                target.f_19864_ = true;
            }
        }
        return hit;
    }

    /**
     * 女仆 {@code MaidFlightCombatBehavior.hitOne} 的同一套结算：
     * 基础攻击力 → 附魔增伤 →（重锤落差 / 其余武器空中暴击 ×1.5）→ 长矛速度增伤 →
     * 强制命中 → 击退（属性 + 击退附魔，×0.5）→ 火焰附加 → 附魔后效。
     */
    private static boolean meleeHit(EntityBulletAngel angel, ServerLevel server,
                                    LivingEntity target, boolean maceSmash) {
        return meleeHit(angel, server, target, maceSmash, 0.0F);
    }

    private static boolean meleeHit(EntityBulletAngel angel, ServerLevel server,
                                    LivingEntity target, boolean maceSmash, float forcedFall) {
        if (angel.duelAttackPaused()) {
            return false; // R1788：格挡奖励停手窗口
        }
        ItemStack weapon = angel.m_21205_();
        float damage = (float) angel.m_21133_(Attributes.f_22281_);
        damage += net.minecraft.world.item.enchantment.EnchantmentHelper.m_44833_(
                weapon, target.m_6336_());
        boolean critical = false;
        if (maceSmash) {
            float fall = forcedFall > 0.0F ? forcedFall : angel.f_19789_;
            damage += MaidMaceSmashBehavior.maceFallBonus(fall);
        } else if (isCriticalHit(angel)) {
            damage *= 1.5F;
            critical = true;
        }
        if (!maceSmash && SpearCoreCompat.isSpear(weapon)) {
            damage += SpearCoreCompat.speedDamageBonus(angel, target, weapon);
        }
        var source = angel.m_269291_().m_269333_(angel);
        damage *= AngelTuning.damageMultiplier() * AngelTuning.meleeDamageMultiplier();
        float hpBefore = target.m_21223_();
        boolean hit = target.m_6469_(source, damage);
        // R1558：玩家吃她的伤害要有无敌帧——只对非玩家保留「清帧重打」的必中口径
        if (!hit && !(target instanceof Player) && target.f_19802_ > 0) {
            // 平A 刚打中时目标还在无敌帧里：清掉再结算一次，保证「链路出手就一定打到」
            target.f_19802_ = 0;
            hit = target.m_6469_(source, damage);
        }
        // R1787：1.20.1 万法皆通会吞掉女仆的血量写入——她的近战链（含重锤平A）对女仆走注入
        if (target instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                && target.m_6084_() && !target.m_5833_() && angel.m_6779_(target)
                && target.m_21223_() >= hpBefore - 0.01F) {
            hit |= com.maidsmart.angel.AngelRules.forceMaidDamage(target, source,
                    hpBefore, damage,
                    com.maidsmart.angel.AngelRules.maidDamageFloor(angel, target),
                    false, "近战·女仆");
        }
        if (!hit) {
            return false;
        }
        double dx = target.m_20185_() - angel.m_20185_();
        double dz = target.m_20189_() - angel.m_20189_();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len > 0.01D) {
            float knockback = (float) angel.m_21133_(Attributes.f_22282_);
            try {
                knockback += (float) net.minecraft.world.item.enchantment.EnchantmentHelper.m_44894_(angel);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.knockback", ignored);
            }
            target.m_147240_(knockback * 0.5F, dx / len, dz / len);
            angel.m_20256_(angel.m_20184_().m_82542_(0.6D, 1.0D, 0.6D));
        }
        int fire = net.minecraft.world.item.enchantment.EnchantmentHelper.m_44914_(angel);
        if (fire > 0 && !target.m_6060_()) {
            target.m_20254_(fire * 4);
        }
        net.minecraft.world.item.enchantment.EnchantmentHelper.m_44823_(target, angel);
        if (maceSmash) {
            smashBurst(server, target);
        } else if (critical) {
            critBurst(server, target);
        }
        return true;
    }

    /** 原版 Player.attack 的暴击条件（同女仆 isCriticalHit） */
    private static boolean isCriticalHit(EntityBulletAngel angel) {
        return angel.f_19789_ > 0.0F
                && !angel.m_20096_()
                && !angel.m_6147_()
                && !angel.m_20069_()
                && !angel.m_21023_(net.minecraft.world.effect.MobEffects.f_19610_)
                && !angel.m_20159_()
                && !angel.m_20142_();
    }

    private static void smashBurst(ServerLevel server, LivingEntity target) {
        if (target instanceof net.minecraft.world.entity.player.Player) {
            return; // R1528：命中玩家的粒子一概免了
        }
        AngelVfx.send(server, ParticleTypes.f_123796_, target.m_20185_(), target.m_20186_() + 0.2D,
                target.m_20189_(), 8, 1.5D, 0.15D, 1.5D, 0.0D);
        AngelVfx.send(server, ParticleTypes.f_123813_, target.m_20185_(), target.m_20186_() + 0.2D,
                target.m_20189_(), 4, 1.8D, 0.15D, 1.8D, 0.0D);
        SoundEvent smash = sound("entity.mace.smash_ground");
        if (smash != null) {
            server.m_5594_(null, target.m_20183_(), smash, SoundSource.PLAYERS, 1.0F, 1.0F);
        }
    }

    private static void critBurst(ServerLevel server, LivingEntity target) {
        if (target instanceof net.minecraft.world.entity.player.Player) {
            return; // R1528：命中玩家的粒子一概免了（暴击）
        }
        AngelVfx.send(server, ParticleTypes.f_123813_, target.m_20185_(),
                target.m_20186_() + target.m_20206_() * 0.6D, target.m_20189_(),
                12, 0.3D, 0.2D, 0.3D, 0.2D);
        SoundEvent crit = sound("entity.player.attack.crit");
        if (crit != null) {
            server.m_5594_(null, target.m_20183_(), crit, SoundSource.PLAYERS, 1.0F, 1.0F);
        }
    }

    /** 收招期间回到 9 格外，别贴脸站着挨打 */
    private static void reposition(EntityBulletAngel angel, LivingEntity target) {
        double dx = angel.m_20185_() - target.m_20185_();
        double dz = angel.m_20189_() - target.m_20189_();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len >= AngelRules.SPEAR_RETREAT_DIST || len < 0.01D) {
            return;
        }
        angel.m_21573_().m_26519_(target.m_20185_() + dx / len * AngelRules.SPEAR_RETREAT_DIST,
                angel.m_20186_(), target.m_20189_() + dz / len * AngelRules.SPEAR_RETREAT_DIST, 1.1D);
    }

    private static void face(EntityBulletAngel angel, LivingEntity target) {
        double dx = target.m_20185_() - angel.m_20185_();
        double dz = target.m_20189_() - angel.m_20189_();
        float yaw = (float) (Math.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        angel.m_146922_(yaw);
        angel.f_20883_ = yaw;
        angel.m_21563_().m_24960_(target, 30.0F, 30.0F);
    }

    /** 风弹弹起的一圈风粒 + 音效（她随身带无限风弹，这一下不扣物品） */
    private static void windBurst(ServerLevel server, EntityBulletAngel angel) {
        AngelVfx.send(server, ParticleTypes.f_123810_, angel.m_20185_(), angel.m_20186_() + 0.3D,
                angel.m_20189_(), 24, 1.2D, 0.4D, 1.2D, 0.25D);
        server.m_5594_(null, angel.m_20183_(), SoundEvents.f_11852_, SoundSource.PLAYERS,
                1.0F, 1.6F);
    }

    /** 换段即换武器：1 段长矛，2/4 段重锤，其余仍持锤；副手每段都是盾 */
    private static void equip(EntityBulletAngel angel, int phase) {
        switch (phase) {
            case 1 -> {
                angel.m_21008_(InteractionHand.MAIN_HAND, spearStack());
                angel.m_21008_(InteractionHand.OFF_HAND, shieldStack());
            }
            case 2, 4 -> {
                angel.m_21008_(InteractionHand.MAIN_HAND, maceStack());
                angel.m_21008_(InteractionHand.OFF_HAND, shieldStack());
            }
            default -> {
                angel.m_21008_(InteractionHand.MAIN_HAND, maceStack());
                angel.m_21008_(InteractionHand.OFF_HAND, shieldStack());
            }
        }
    }

    /** 长矛优先取长矛核心注册表里最强的一把，没装就退原版三叉戟 */
    private static ItemStack spearStack() {
        ItemStack spear = SpearCoreCompat.iconStack();
        if (!spear.m_41619_()) {
            return enchanted(spear.m_41777_());
        }
        return enchanted(stackOf("minecraft", "trident"));
    }

    private static ItemStack maceStack() {
        ItemStack mace = stackOf("minecraft", "mace");
        return enchanted(mace.m_41619_() ? stackOf("minecraft", "netherite_axe") : mace);
    }

    /** 每个阶段副手都带盾（满附魔：耐久/经验修补/荆棘） */
    private static ItemStack shieldStack() {
        return enchanted(stackOf("minecraft", "shield"));
    }

    /** 满附魔表：按注册名取，哪个版本有就加哪个（没有的自动跳过） */
    private static final String[][] MAX_ENCHANTS = {
            {"sharpness", "5"}, {"smite", "5"}, {"bane_of_arthropods", "5"},
            {"looting", "3"}, {"fire_aspect", "2"}, {"knockback", "2"},
            {"sweeping_edge", "3"}, {"unbreaking", "3"}, {"mending", "1"},
            {"density", "5"}, {"breach", "4"}, {"wind_burst", "3"},
            {"impaling", "5"}, {"loyalty", "3"}, {"channeling", "1"}, {"piercing", "4"},
            {"thorns", "3"}};

    private static ItemStack enchanted(ItemStack stack) {
        if (stack.m_41619_()) {
            return stack;
        }
        for (String[] entry : MAX_ENCHANTS) {
            net.minecraft.world.item.enchantment.Enchantment enchantment =
                    ForgeRegistries.ENCHANTMENTS.getValue(new ResourceLocation("minecraft", entry[0]));
            if (enchantment == null) {
                enchantment = ForgeRegistries.ENCHANTMENTS.getValue(new ResourceLocation("trials", entry[0]));
            }
            if (enchantment != null) {
                stack.m_41663_(enchantment, Integer.parseInt(entry[1]));
            }
        }
        return stack;
    }

    private static ItemStack stackOf(String namespace, String path) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(namespace, path));
        return item == null ? ItemStack.f_41583_ : new ItemStack(item);
    }

    private static BlockState blockState(String namespace, String path) {
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(namespace, path));
        return block == null ? null : block.m_49966_();
    }

    // ------------------------------ 第 3 段：空中长矛（照 SpearAirRaidBehavior + 探针）

    private static final Map<UUID, ItemStack> ELYTRAS = new HashMap<>();

    private static void tickAirSpear(EntityBulletAngel angel, ServerLevel server,
                                     LivingEntity target, State state) {
        state.airTicks++;
        keepElytra(angel);
        tickAirPush(angel, state);
        if (--state.airProbeCd <= 0) {
            state.airProbeCd = 10;
            com.maidsmart.tool.PromaidLog.log("空袭探针", "ph=" + state.airPhase
                    + " t=" + state.airTicks + " y=" + fmt(angel.m_20186_())
                    + " dist=" + fmt(Math.sqrt(angel.m_20275_(target.m_20185_(),
                    target.m_20186_(), target.m_20189_())))
                    + " spd=" + fmt(angel.m_20184_().m_82556_())
                    + " glide=" + isGliding(angel)
                    + " use=" + angel.m_6117_()
                    + " 蓄力=" + SpearCoreCompat.isCharging(angel)
                    + " 目标血=" + fmt(target.m_21223_()));
        }
        if (state.airPhase == 0) {
            airTakeoff(angel, server, target, state);
            return;
        }
        if (state.airPhase == 3) {
            airPost(angel, server, target, state);
            return;
        }
        if (state.airPhase == 1) {
            airCircle(angel, server, target, state);
            return;
        }
        airSwoop(angel, server, target, state);
    }

    /** 起飞窗：点一枚带兜底的烟花，离地且速度够才接管 */
    private static void airTakeoff(EntityBulletAngel angel, ServerLevel server,
                                   LivingEntity target, State state) {
        if (state.airTicks == AngelRules.AIR_TAKEOFF_DELAY) {
            face(angel, target);
            angel.m_146926_(-55.0F);
            setGliding(angel, true);
            airPush(state, 1.0D, true);
            com.maidsmart.tool.PromaidLog.log("空袭探针", "点火起飞 glide=" + isGliding(angel));
        }
        if (state.airTicks <= AngelRules.AIR_TAKEOFF_DELAY) {
            return;
        }
        state.airPeak = Math.max(state.airPeak, angel.m_20184_().m_82556_());
        setGliding(angel, true);
        if ((!angel.m_20096_() && state.airPeak >= AngelRules.AIR_MIN_PHANTOM_SPEED)
                || state.airTicks > AngelRules.AIR_TAKEOFF_WAIT_MAX) {
            state.airSpeed = Math.min(AngelRules.AIR_PHANTOM_SPEED_MAX,
                    Math.max(AngelRules.AIR_PHANTOM_SPEED_MIN, state.airPeak));
            setupAirCircle(server, angel, target, state);
            com.maidsmart.tool.PromaidLog.log("空袭探针", "幻翼态接管 speed="
                    + fmt(state.airSpeed) + " peak=" + fmt(state.airPeak));
        }
    }

    private static void setupAirCircle(ServerLevel server, EntityBulletAngel angel,
                                       LivingEntity target, State state) {
        var rnd = angel.m_217043_();
        state.airRadius = AngelRules.AIR_RADIUS_MIN + rnd.m_188501_() * AngelRules.AIR_RADIUS_SPAN;
        state.airHeight = AngelRules.AIR_HEIGHT_BASE + rnd.m_188501_() * AngelRules.AIR_HEIGHT_SPAN;
        state.airClockwise = rnd.m_188499_() ? 1.0D : -1.0D;
        state.airAngle = rnd.m_188501_() * Math.PI * 2.0D;
        refreshAirAnchor(server, target, state);
        selectNextAirPoint(state);
        state.airPhase = 1;
        state.airTicks = 0;
        state.airSweepTicks = AngelRules.AIR_FIRST_SWEEP_TICKS;
        state.boosted = false;
        state.airHasPrev = false;
    }

    private static void refreshAirAnchor(ServerLevel server, LivingEntity target, State state) {
        int up = (int) (AngelRules.AIR_ANCHOR_MIN
                + target.m_217043_().m_188503_((int) AngelRules.AIR_ANCHOR_SPAN));
        state.airAnchorX = target.m_20185_();
        state.airAnchorZ = target.m_20189_();
        state.airAnchorY = Math.max(server.m_5736_() + 1.0D, target.m_20186_() + up);
    }

    private static void selectNextAirPoint(State state) {
        state.airAngle += state.airClockwise * Math.toRadians(15.0D);
        state.airMoveX = state.airAnchorX + state.airRadius * Math.cos(state.airAngle);
        state.airMoveY = state.airAnchorY + AngelRules.AIR_HEIGHT_BASE + state.airHeight;
        state.airMoveZ = state.airAnchorZ + state.airRadius * Math.sin(state.airAngle);
    }

    private static void airCircle(EntityBulletAngel angel, ServerLevel server,
                                  LivingEntity target, State state) {
        if (angel.m_20275_(target.m_20185_(), target.m_20186_(), target.m_20189_())
                > AngelRules.AIR_ABORT_DIST * AngelRules.AIR_ABORT_DIST) {
            refreshAirAnchor(server, target, state);
            state.airTicks = 0;
            state.airSweepTicks = AngelRules.AIR_FIRST_SWEEP_TICKS;
            return;
        }
        var rnd = angel.m_217043_();
        if (rnd.m_188503_(AngelRules.AIR_HEIGHT_TICKS) == 0) {
            state.airHeight = AngelRules.AIR_HEIGHT_BASE
                    + rnd.m_188501_() * AngelRules.AIR_HEIGHT_SPAN;
        }
        if (rnd.m_188503_(AngelRules.AIR_RADIUS_TICKS) == 0) {
            state.airRadius += 1.0D;
            if (state.airRadius > AngelRules.AIR_RADIUS_MIN + AngelRules.AIR_RADIUS_SPAN) {
                state.airRadius = AngelRules.AIR_RADIUS_MIN;
                state.airClockwise = -state.airClockwise;
            }
        }
        if (rnd.m_188503_(AngelRules.AIR_ANGLE_TICKS) == 0) {
            state.airAngle = rnd.m_188501_() * Math.PI * 2.0D;
            selectNextAirPoint(state);
        }
        double ddx = state.airMoveX - angel.m_20185_();
        double ddy = state.airMoveY - angel.m_20186_();
        double ddz = state.airMoveZ - angel.m_20189_();
        if (ddx * ddx + ddy * ddy + ddz * ddz < 4.0D) {
            selectNextAirPoint(state);
        }
        if (state.airMoveY < angel.m_20186_() - 1.0D && solidAt(server, angel, -1.0D)) {
            state.airHeight = Math.max(1.0D, state.airHeight);
            selectNextAirPoint(state);
        }
        if (state.airMoveY > angel.m_20186_() + 1.0D && solidAt(server, angel, 2.0D)) {
            state.airHeight = Math.min(-1.0D, state.airHeight);
            selectNextAirPoint(state);
        }
        airPhantomFly(angel, state.airMoveX, state.airMoveY, state.airMoveZ, state.airSpeed);
        boolean highEnough = angel.m_20186_() >= target.m_20186_() + AngelRules.AIR_MIN_SWEEP_CLIMB;
        if (!highEnough && state.airTicks < AngelRules.AIR_CLIMB_TIMEOUT_TICKS) {
            return;
        }
        if (--state.airSweepTicks > 0) {
            return;
        }
        enterAirSwoop(angel, target, state);
    }

    private static boolean solidAt(ServerLevel server, EntityBulletAngel angel, double dy) {
        return !server.m_8055_(BlockPos.m_274561_(angel.m_20185_(),
                angel.m_20186_() + dy, angel.m_20189_())).m_60795_();
    }

    private static void enterAirSwoop(EntityBulletAngel angel, LivingEntity target, State state) {
        state.airPhase = 2;
        state.airTicks = 0;
        state.airSwoopTicks = 0;
        state.boosted = false;
        boolean charging = SpearCoreCompat.claimCharge(angel);
        com.maidsmart.tool.PromaidLog.log("空袭探针", "环绕结束 → 俯冲 dist="
                + fmt(Math.sqrt(angel.m_20275_(target.m_20185_(), target.m_20186_(),
                target.m_20189_()))) + " 架矛=" + charging);
    }

    private static void airSwoop(EntityBulletAngel angel, ServerLevel server,
                                 LivingEntity target, State state) {
        state.airSwoopTicks++;
        boolean window = SpearCoreCompat.openDamageWindow(angel);
        double tx = target.m_20185_();
        double ty = target.m_20227_(0.5D);
        double tz = target.m_20189_();
        double dist = Math.sqrt(angel.m_20275_(tx, ty, tz));
        if (!state.boosted && dist <= AngelRules.AIR_BOOST_RANGE) {
            state.boosted = true;
            face(angel, target);
            airPush(state, AngelRules.AIR_DIVE_BOOST_SCALE, false);
            com.maidsmart.tool.PromaidLog.log("空袭探针", "冲锋前补烟花 dist=" + fmt(dist)
                    + " 窗口=" + window);
        }
        if (airHit(angel, target)) {
            airLanceHit(angel, server, target, state, "包围盒");
            return;
        }
        if (angel.m_20096_()) {
            abortAirDive(angel, server, target, state, "俯冲触地未命中");
            return;
        }
        if (angel.f_19862_ || angel.f_20916_ > 0) {
            abortAirDive(angel, server, target, state, "俯冲擦墙/受击");
            return;
        }
        airSteer(angel, tx, ty, tz, AngelRules.AIR_SWOOP_SPEED, 0.5D);
        if (airHit(angel, target)) {
            airLanceHit(angel, server, target, state, "包围盒2");
            return;
        }
        if (airPathHit(angel, server, target, state)) {
            return;
        }
        if (state.airSwoopTicks > AngelRules.AIR_SWEEP_MAX_TICKS) {
            abortAirDive(angel, server, target, state, "俯冲超时");
        }
    }

    private static boolean airHit(EntityBulletAngel angel, LivingEntity target) {
        return target.m_20191_().m_82400_(AngelRules.AIR_HIT_INFLATE)
                .m_82381_(angel.m_20191_().m_82400_(AngelRules.AIR_HIT_INFLATE));
    }

    private static boolean airPathHit(EntityBulletAngel angel, ServerLevel server,
                                      LivingEntity target, State state) {
        if (state.airHasPrev
                && new AABB(new Vec3(state.airPrevX, state.airPrevY, state.airPrevZ),
                new Vec3(angel.m_20185_(), angel.m_20186_() + angel.m_20206_(), angel.m_20189_()))
                .m_82400_(AngelRules.AIR_PATH_INFLATE).m_82381_(target.m_20191_())) {
            airLanceHit(angel, server, target, state, "路径扫掠");
            return true;
        }
        state.airPrevX = angel.m_20185_();
        state.airPrevY = angel.m_20186_();
        state.airPrevZ = angel.m_20189_();
        state.airHasPrev = true;
        return false;
    }

    private static void airLanceHit(EntityBulletAngel angel, ServerLevel server,
                                    LivingEntity target, State state, String source) {
        float before = target.m_21223_();
        angel.m_6674_(InteractionHand.MAIN_HAND);
        boolean hit = meleeHit(angel, server, target, false);
        com.maidsmart.tool.PromaidLog.log("空袭命中", "来源=" + source
                + " 命中=" + hit + " 伤害=" + fmt(before - target.m_21223_())
                + " 目标血=" + fmt(target.m_21223_())
                + " 蓄力=" + SpearCoreCompat.isCharging(angel));
        enterAirPost(angel, state);
    }

    private static void enterAirPost(EntityBulletAngel angel, State state) {
        state.airPhase = 3;
        state.airTicks = 0;
        airLevelOut(angel);
        com.maidsmart.tool.PromaidLog.log("空袭探针", "命中后惯性平飞");
    }

    private static void airPost(EntityBulletAngel angel, ServerLevel server,
                                LivingEntity target, State state) {
        airLevelOut(angel);
        if (airPathHit(angel, server, target, state)) {
            return;
        }
        if (angel.m_20096_() || state.airTicks >= AngelRules.AIR_POST_TICKS) {
            setupAirCircle(server, angel, target, state);
        }
    }

    private static void abortAirDive(EntityBulletAngel angel, ServerLevel server,
                                     LivingEntity target, State state, String reason) {
        com.maidsmart.tool.PromaidLog.log("空袭探针", reason + " → 回环绕");
        refreshAirAnchor(server, target, state);
        state.airPhase = 1;
        state.airTicks = 0;
        state.airSweepTicks = AngelRules.AIR_FIRST_SWEEP_TICKS;
        state.boosted = false;
    }

    private static void airPhantomFly(EntityBulletAngel angel, double px, double py, double pz,
                                      double speed) {
        double dx = px - angel.m_20185_();
        double dy = py - angel.m_20186_();
        double dz = pz - angel.m_20189_();
        double distH = Math.sqrt(dx * dx + dz * dz);
        if (Math.abs(distH) <= 1.0E-5D) {
            return;
        }
        double shrink = 1.0D - Math.abs(dy * 0.7D) / distH;
        dx *= shrink;
        dz *= shrink;
        distH = Math.sqrt(dx * dx + dz * dz);
        double dist3 = Math.sqrt(dx * dx + dz * dz + dy * dy);
        if (dist3 <= 1.0E-5D) {
            return;
        }
        float targetYaw = (float) Math.toDegrees(Math.atan2(dz, dx));
        float curYaw = angel.m_146908_() + 90.0F;
        float delta = Mth.m_14177_(Mth.m_14177_(targetYaw) - Mth.m_14177_(curYaw));
        delta = Math.max(-4.0F, Math.min(4.0F, delta));
        float newYaw = curYaw + delta - 90.0F;
        float phantomPitch = (float) -Math.toDegrees(Math.atan2(-dy, distH));
        angel.m_146922_(newYaw);
        angel.m_146926_(-phantomPitch);
        angel.f_20883_ = newYaw;
        double yawRad = Math.toRadians(newYaw + 90.0F);
        double sinPitch = Math.sin(Math.toRadians(phantomPitch));
        double vx = speed * Math.cos(yawRad) * Math.abs(dx / dist3);
        double vz = speed * Math.sin(yawRad) * Math.abs(dz / dist3);
        double vy = speed * sinPitch * Math.abs(dy / dist3);
        Vec3 cur = angel.m_20184_();
        angel.m_20256_(new Vec3(
                cur.f_82479_ + (vx - cur.f_82479_) * 0.2D,
                cur.f_82480_ + (vy - cur.f_82480_) * 0.2D,
                cur.f_82481_ + (vz - cur.f_82481_) * 0.2D));
        angel.f_19864_ = true;
    }

    private static void airSteer(EntityBulletAngel angel, double px, double py, double pz,
                                 double speed, double k) {
        double dx = px - angel.m_20185_();
        double dy = py - (angel.m_20186_() + angel.m_20206_() * 0.5D);
        double dz = pz - angel.m_20189_();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist <= 1.0E-4D) {
            return;
        }
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = horiz <= 1.0E-4D
                ? (dy > 0.0D ? -90.0F : 90.0F)
                : (float) (-Math.toDegrees(Math.atan2(dy, horiz)));
        angel.m_146922_(yaw);
        angel.m_146926_(pitch);
        angel.f_20883_ = yaw;
        Vec3 cur = angel.m_20184_();
        double vx = dx / dist * speed;
        double vy = dy / dist * speed;
        double vz = dz / dist * speed;
        angel.m_20256_(new Vec3(
                cur.f_82479_ + (vx - cur.f_82479_) * k,
                cur.f_82480_ + (vy - cur.f_82480_) * k,
                cur.f_82481_ + (vz - cur.f_82481_) * k));
        angel.f_19864_ = true;
    }

    private static void airLevelOut(EntityBulletAngel angel) {
        Vec3 dm = angel.m_20184_();
        double h = Math.sqrt(dm.f_82479_ * dm.f_82479_ + dm.f_82481_ * dm.f_82481_);
        float yaw = h > 0.03D
                ? (float) Math.toDegrees(Math.atan2(dm.f_82481_, dm.f_82479_)) - 90.0F
                : angel.m_146908_();
        angel.m_146922_(yaw);
        angel.m_146926_(0.0F);
        angel.f_20883_ = yaw;
    }

    /* ---------------- 虚拟鞘翅 / 隐形烟花 ---------------- */

    private static void equipElytra(EntityBulletAngel angel) {
        ItemStack elytra = stackOf("minecraft", "elytra");
        ELYTRAS.put(angel.m_20148_(), elytra);
        angel.m_8061_(net.minecraft.world.entity.EquipmentSlot.CHEST, elytra);
    }

    private static void keepElytra(EntityBulletAngel angel) {
        ItemStack elytra = ELYTRAS.get(angel.m_20148_());
        if (elytra != null) {
            elytra.m_41721_(0);
        }
    }

    private static void dropElytra(EntityBulletAngel angel) {
        ELYTRAS.remove(angel.m_20148_());
        angel.m_8061_(net.minecraft.world.entity.EquipmentSlot.CHEST, ItemStack.f_41583_);
    }

    private static void setGliding(EntityBulletAngel angel, boolean gliding) {
        try {
            ((com.maidsmart.mixin.EntityFlagInvoker) (Object) angel)
                    .promaid$setSharedFlag(7, gliding);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelArsenal.glide", ignored);
        }
    }

    private static boolean isGliding(EntityBulletAngel angel) {
        try {
            return ((com.maidsmart.mixin.EntityFlagInvoker) (Object) angel)
                    .promaid$getSharedFlag(7);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelArsenal.glide", ignored);
            return false;
        }
    }

    private static void airPush(State state, double scale, boolean assist) {
        state.fireTicks = 40;
        state.fireScale = scale;
        state.fireAssist = assist;
    }

    private static void tickAirPush(EntityBulletAngel angel, State state) {
        if (state.fireTicks <= 0) {
            return;
        }
        boolean assistNow = state.fireAssist && state.fireTicks > 32;
        state.fireTicks--;
        if (!isGliding(angel) && !assistNow) {
            return;
        }
        Vec3 look = angel.m_20154_();
        Vec3 v = angel.m_20184_();
        double add = 0.85D * state.fireScale;
        angel.m_20256_(new Vec3(
                v.f_82479_ * 0.5D + look.f_82479_ * add,
                v.f_82480_ * 0.5D + look.f_82480_ * add,
                v.f_82481_ * 0.5D + look.f_82481_ * add));
        angel.f_19864_ = true;
    }

    // ---------------------------------------------- 落地水（照 WaterClutchBehavior）

    /**
     * 同女仆落地水：有水桶（天使无限）+ 坠落 ≥4 格 + 未落地 + 正在下坠 + 本次坠落没放过，
     * 就在「下探 6 格找到的落点上方」提前铺水（水会自己铺开），落点+脚格最多两格；
     * 保持 5 拍后收回，桶不消耗。空袭档不看落差（滑翔把 fallDistance 钳在 ~1），
     * 只看「未落地 + 下坠 + 脚下 1~2 格有地」，并在不再下坠时立刻收水（水会打断滑翔）。
     */
    public static void tickWaterClutch(EntityBulletAngel angel, ServerLevel server) {
        State state = state(angel);
        long now = server.m_46467_();
        if (!state.waterPositions.isEmpty()) {
            if (now - state.waterTick >= AngelRules.WATER_CLUTCH_TICKS) {
                recoverWater(server, state);
            }
            return;
        }
        if (angel.m_20096_()) {
            state.clutchedThisFall = false;
        }
        if (angel.isReviving() || angel.m_20069_() || state.stage == 1) {
            return; // 跃起中让位，保住 fallDistance 给猛击
        }
        Vec3 motion = angel.m_20184_();
        if (state.clutchedThisFall || now < state.clutchCd || motion.f_82480_ >= 0.0D) {
            return;
        }
        if (angel.getPhase().index() == 3) {
            if (angel.m_20096_() || !isNearGround(server, angel)) {
                return;
            }
            BlockPos airLand = findLandingPos(server, angel);
            if (airLand != null) {
                placeWater(server, angel, state, airLand);
            }
            return;
        }
        if (angel.f_19789_ < AngelRules.WATER_CLUTCH_FALL || angel.m_20096_()) {
            return;
        }
        BlockPos land = findLandingPos(server, angel);
        if (land != null) {
            placeWater(server, angel, state, land);
        }
    }

    /** 同女仆 findLandingPos：脚下向下扫 6 格，第一个实心方块的上方格就是落点 */
    private static BlockPos findLandingPos(ServerLevel server, EntityBulletAngel angel) {
        BlockState water = blockState("minecraft", "water");
        BlockPos feet = angel.m_20183_();
        int scan = Math.min(AngelRules.WATER_CLUTCH_SCAN, 7);
        for (int d = 1; d <= scan; d++) {
            BlockPos check = feet.m_6630_(d);
            BlockState state = server.m_8055_(check);
            if (state.m_60795_()) {
                continue;
            }
            if (water != null && state.m_60734_() == water.m_60734_()) {
                return null; // 已经在水里
            }
            BlockPos above = check.m_6625_(1);
            return server.m_8055_(above).m_60795_() ? above : null;
        }
        return null;
    }

    /** 同女仆 placeFluid：落点一格 + 脚格（距落点 ≤2 格且是空气才补） */
    private static void placeWater(ServerLevel server, EntityBulletAngel angel, State state,
                                   BlockPos pos) {
        BlockState water = blockState("minecraft", "water");
        if (water == null) {
            return;
        }
        state.clutchedThisFall = true;
        state.clutchCd = server.m_46467_() + AngelRules.WATER_CLUTCH_CD;
        state.waterPositions.clear();
        server.m_7731_(pos, water, 3);
        state.waterPositions.add(pos.m_7949_());
        BlockPos feet = angel.m_20183_();
        if (!feet.equals(pos) && server.m_8055_(feet).m_60795_()
                && angel.m_20186_() - pos.m_123342_() <= 2.0D) {
            server.m_7731_(feet, water, 3);
            state.waterPositions.add(feet.m_7949_());
        }
        state.waterTick = server.m_46467_();
    }

    /** 同女仆 recoverFluid：只收回仍是水的格子；收完允许下一次坠落再放 */
    private static void recoverWater(ServerLevel server, State state) {
        BlockState water = blockState("minecraft", "water");
        BlockState air = blockState("minecraft", "air");
        if (water != null && air != null) {
            for (BlockPos p : state.waterPositions) {
                if (server.m_8055_(p).m_60734_() == water.m_60734_()) {
                    server.m_7731_(p, air, 3);
                }
            }
        }
        state.waterPositions.clear();
        state.clutchedThisFall = false;
    }

    private static State state(EntityBulletAngel angel) {
        State state = STATES.get(angel.m_20148_());
        if (state == null) {
            state = new State();
            STATES.put(angel.m_20148_(), state);
        }
        return state;
    }

    /** 收手 / 退场：丢掉手里的虚拟武器，清掉链路状态 */
    public static void standDown(EntityBulletAngel angel) {
        // R1511：先清浮游炮——HaloGuns.clear 要从 HALO 取 state 才能 discard 展示实体；
        // 旧顺序先 removeState 把表项删了，六把枪就永远留在世界里。
        if (angel.m_9236_() instanceof ServerLevel server) {
            HaloGuns.clear(angel, server);
        }
        removeState(angel.m_20148_());
        angel.m_20242_(false);
        setGliding(angel, false);
        dropElytra(angel);
        angel.m_21008_(InteractionHand.MAIN_HAND, ItemStack.f_41583_);
        angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
    }

    public static void forget(UUID id) {
        removeState(id);
    }

    private static void removeState(UUID id) {
        if (id != null) {
            STATES.remove(id);
            HALO.remove(id);
        }
    }

    /** R1507：整个战斗段（1~9）每拍由实体调用；没装 枪械外模 时静默跳过。 */
    public static void tickHaloGuns(EntityBulletAngel angel, ServerLevel server) {
        HaloGuns.tick(angel, server);
    }

    /** R1504：战斗结束 / 退场 / 回 0 态——六把浮游炮展示实体一并收掉。 */
    public static void clearFunnelGuns(EntityBulletAngel angel, ServerLevel server) {
        HaloGuns.clear(angel, server);
    }

    /** R1644：这只 UUID 是不是当前登记在册的浮游炮持有者（读档清理时别误删刚重建的）。 */
    static boolean isLiveFunnel(EntityBulletAngel angel, java.util.UUID id) {
        HaloGuns.HaloState state = HALO.get(angel.m_20148_());
        return state != null && state.displays.contains(id);
    }

    /** 服务端停止时清空整表 */
    public static void clearAll() {
        STATES.clear();
        HALO.clear();
    }

    /** R1502：枪环外挂枪——六把满配枪、每 20 拍齐射一轮，子弹走 枪械外模 自身的弹道。 */
    /** R1612：她本人手中的枪械（TACZ 命中）也吃过载——与浮游炮共用同一组普通/绝对两半直伤。 */
    public static void overdriveGunBonus(EntityBulletAngel angel, ServerLevel server,
                                         LivingEntity target) {
        try {
            HaloGuns.overdriveShot(angel, server, target);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelArsenal.overdriveGun", t);
        }
    }

    private static final class HaloGuns {

        /** 每类只装兼容的；枪械外模 的 allowAttachment 会拒绝不匹配的枪。 */
        private static final String[] ATTACHMENTS = {
                "scope_acog_ta31", "scope_standard_8x", "sight_552", "scope_hamr",
                "scope_lpvo_1_6", "muzzle_silencer_phantom_s1",
                "muzzle_compensator_trident", "muzzle_brake_cyclone_d2",
                "stock_tactical_ar", "stock_moe", "stock_militech_b5",
                "grip_vertical_talon", "grip_rk6", "grip_cobra",
                "laser_peq15", "laser_compact",
                "extended_mag_3", "light_extended_mag_3",
                "sniper_extended_mag_3", "shotgun_extended_mag_3"
        };

        private static boolean tried;
        private static boolean ready;
        private static Item gunItem;
        private static Item attachmentItem;
        private static java.lang.reflect.Method getIndex;
        private static java.lang.reflect.Method getGunData;
        private static java.lang.reflect.Method getBulletData;
        private static java.lang.reflect.Method getAmmoId;
        private static java.lang.reflect.Method getDisplayId;
        private static java.lang.reflect.Method getSpeed;
        /** R1645e：这把枪一次击发的弹丸数，以及霰弹伤害分摊入口。 */
        private static java.lang.reflect.Method getBulletAmount;
        private static java.lang.reflect.Method shotgunSpread;
        /** R1645f：首弹实测伤害（EntityKineticBullet.getDamage(Vec3)）。 */
        private static java.lang.reflect.Method getDamage;
        /** R1647：枪自己的射速（GunData.getRoundsPerMinute）——决定浮游炮击发间隔。 */
        private static java.lang.reflect.Method getRpm;
        /** R1645f：枪架自己走 TACZ 开火管线——IGunOperator.shoot + 数据持有者。 */
        private static java.lang.reflect.Method opShoot;
        private static java.lang.reflect.Method opGetData;
        private static java.lang.reflect.Field holderBase;
        private static java.lang.reflect.Field holderShoot;
        private static java.lang.reflect.Field holderDraw;
        private static java.lang.reflect.Field holderCache;
        private static java.lang.reflect.Field holderGun;
        private static java.lang.reflect.Field holderReload;
        private static java.lang.reflect.Field holderBolting;
        private static java.lang.reflect.Field holderSprint;
        /** R1648：GunScriptGuard 要求 currentGunId 非空，否则直接 UNKNOWN_FAIL。 */
        private static java.lang.reflect.Field holderGunId;
        private static java.lang.reflect.Field holderFailed;
        /** R1645：射手缓存桥——构造子弹时临时换上这把枪自己的 AttachmentCacheProperty。 */
        private static java.lang.reflect.Method opFrom;
        private static java.lang.reflect.Method opGetCache;
        private static java.lang.reflect.Method opSetCache;
        private static java.lang.reflect.Constructor<?> cacheCtor;
        private static java.lang.reflect.Method cacheEval;
        private static java.lang.reflect.Method igunOrNull;
        private static java.lang.reflect.Method allowAttachment;
        private static java.lang.reflect.Method installAttachment;
        private static java.lang.reflect.Method iattOrNull;
        private static java.lang.reflect.Method setAttachmentId;
        private static java.lang.reflect.Method shoot;
        private static java.lang.reflect.Constructor<?> bulletCtor;

        /** R1632：缺 枪械外模 时的替代炮种——弓用拉弓、弩用装填，各按自己的间隔射箭。 */
        private static final int KIND_GUN = 0;
        private static final int KIND_BOW = 1;
        private static final int KIND_CROSSBOW = 2;

        private static final class HaloGun {
            final String id;
            final int slot;
            final ItemStack stack;
            final Object gunData;
            final Object bulletData;
            final ResourceLocation ammoId;
            /** R1645：枪自己的展示 id（皮肤/展示包）；null = 让 TACZ 按 GunId 取默认。 */
            final ResourceLocation displayId;
            final float speed;
            /** R1645：这把枪自己的附件缓存（伤害/穿甲/爆头）；null = 建不出来，退回旧行为。 */
            final Object cache;
            /** R1645e：一次击发的弹丸数（BulletData.bulletAmount，至少 1）。 */
            final int pellets;
            /** R1647：按这把枪的射速算出的击发间隔（拍，至少 3）。 */
            final int fireInterval;
            /** R1645f：首弹伤害 / 实弹管线结果只记一次。 */
            boolean damageLogged;
            boolean realShotLogged;
            boolean realFailLogged;
            final int kind;

            HaloGun(String id, int slot, ItemStack stack, Object gunData, Object bulletData,
                    ResourceLocation ammoId, ResourceLocation displayId, float speed,
                    Object cache, int pellets, int fireInterval, int kind) {
                this.id = id;
                this.slot = slot;
                this.stack = stack;
                this.gunData = gunData;
                this.bulletData = bulletData;
                this.ammoId = ammoId;
                this.displayId = displayId;
                this.speed = speed;
                this.cache = cache;
                this.pellets = pellets;
                this.fireInterval = fireInterval;
                this.kind = kind;
            }
        }

        private static final class HaloState {
            int round = -1;
            final java.util.List<HaloGun> guns = new java.util.ArrayList<>();
            /** R1504：六把枪的真实展示实体（复活期间物品展示同款 ItemDisplay）。 */
            final java.util.List<UUID> displays = new java.util.ArrayList<>();
            long nextShot;
            /** R1529：每把枪自己的破甲弹节拍（下标对齐 guns；0 = 未排）。 */
            long[] odNext = new long[0];
            /** R1647：每把枪自己的下一次击发时刻（按该枪射速排程）。 */
            long[] gunNext = new long[0];
            /** R1504：空表重试节流——枪械外模 索引没就绪时别每拍白跑一遍 build。 */
            long retryAt;
            /** R1507：本组枪的生成时刻——非复活重建也按它走 3 秒浮出动画。 */
            long spawnTick;
            /** R1632：这一组是弓/弩替代（缺 枪械外模）。 */
            boolean bowMode;
            /** R1632：每把弓弩的下一次发射时刻（下标对齐 guns）。 */
            long[] shotNext = new long[0];
            /** R1632：每把弓弩拉满弓的时刻（0 = 没在拉）。 */
            long[] drawEnd = new long[0];
        }

        private static boolean ensure() {
            if (tried) {
                return ready;
            }
            tried = true;
            try {
                Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
                getIndex = api.getMethod("getCommonGunIndex", ResourceLocation.class);
                Class<?> indexCls = Class.forName("com.tacz.guns.resource.index.CommonGunIndex");
                getGunData = indexCls.getMethod("getGunData");
                getBulletData = indexCls.getMethod("getBulletData");
                Class<?> gunDataCls = Class.forName("com.tacz.guns.resource.pojo.data.gun.GunData");
                Class<?> bulletDataCls = Class.forName("com.tacz.guns.resource.pojo.data.gun.BulletData");
                getAmmoId = gunDataCls.getMethod("getAmmoId");
                getSpeed = bulletDataCls.getMethod("getSpeed");
                getRpm = gunDataCls.getMethod("getRoundsPerMinute");
                getBulletAmount = bulletDataCls.getMethod("getBulletAmount");
                // R1645：子弹伤害/穿甲/爆头倍率取自射手的附件缓存——她不持那把枪时
                // 是 null 或别人的枪。给每把浮游炮建自己的缓存，发射时临时换上。
                try {
                    Class<?> opCls = Class.forName("com.tacz.guns.api.entity.IGunOperator");
                    Class<?> cacheCls = Class.forName(
                            "com.tacz.guns.resource.modifier.AttachmentCacheProperty");
                    opFrom = opCls.getMethod("fromLivingEntity", LivingEntity.class);
                    opGetCache = opCls.getMethod("getCacheProperty");
                    opSetCache = opCls.getMethod("updateCacheProperty", cacheCls);
                    cacheCtor = cacheCls.getConstructor();
                    cacheEval = cacheCls.getMethod("eval", ItemStack.class, gunDataCls);
                    // R1645f：枪架就是「另一个射手」——让它走 IGunOperator.shoot 的
                    // 完整管线（枪口焰/音效/散射/弹丸数），而不是只从它旁边手搓子弹。
                    opShoot = opCls.getMethod("shoot",
                            java.util.function.Supplier.class, java.util.function.Supplier.class);
                    opGetData = opCls.getMethod("getDataHolder");
                    Class<?> holderCls = Class.forName(
                            "com.tacz.guns.entity.shooter.ShooterDataHolder");
                    holderBase = holderCls.getField("baseTimestamp");
                    holderShoot = holderCls.getField("shootTimestamp");
                    holderDraw = holderCls.getField("drawTimestamp");
                    holderCache = holderCls.getField("cacheProperty");
                    holderGun = holderCls.getField("currentGunItem");
                    holderReload = holderCls.getField("reloadStateType");
                    holderBolting = holderCls.getField("isBolting");
                    holderSprint = holderCls.getField("sprintTimeS");
                    holderGunId = holderCls.getField("currentGunId");
                    holderFailed = holderCls.getField("gunScriptFailed");
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.cacheApi", ignored);
                }
                Class<?> bulletCls = Class.forName("com.tacz.guns.entity.EntityKineticBullet");
                shoot = bulletCls.getMethod("shoot", double.class, double.class,
                        float.class, Vector2d.class);
                // R1645e：弹丸数按枪自己的 bullet_amount 复刻；霰弹伤害按弹丸数摊开。
                shotgunSpread = bulletCls.getMethod("applyShotgunDamageSpread", int.class);
                // R1645f：首弹实测伤害（验收「浮游炮是否真的在打伤害」）。
                getDamage = bulletCls.getMethod("getDamage", Vec3.class);
                bulletCtor = bulletCls.getConstructor(Level.class, LivingEntity.class,
                        ItemStack.class, ResourceLocation.class, ResourceLocation.class,
                        ResourceLocation.class, boolean.class, gunDataCls, bulletDataCls);
                Class<?> igunCls = Class.forName("com.tacz.guns.api.item.IGun");
                igunOrNull = igunCls.getMethod("getIGunOrNull", ItemStack.class);
                // R1645：子弹实体的展示 id 必须走枪自己的（皮肤/展示包），不能拿 GunId 顶。
                try {
                    getDisplayId = igunCls.getMethod("getGunDisplayId", ItemStack.class);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.displayId", ignored);
                }
                allowAttachment = igunCls.getMethod("allowAttachment", ItemStack.class, ItemStack.class);
                installAttachment = igunCls.getMethod("installAttachment", ItemStack.class, ItemStack.class);
                Class<?> iattCls = Class.forName("com.tacz.guns.api.item.IAttachment");
                iattOrNull = iattCls.getMethod("getIAttachmentOrNull", ItemStack.class);
                setAttachmentId = iattCls.getMethod("setAttachmentId", ItemStack.class,
                        ResourceLocation.class);
                gunItem = ForgeRegistries.ITEMS.getValue(
                        new ResourceLocation("tacz", "modern_kinetic_gun"));
                attachmentItem = ForgeRegistries.ITEMS.getValue(
                        new ResourceLocation("tacz", "attachment"));
                ready = gunItem != null && attachmentItem != null;
            } catch (Throwable t) {
                // R1507：ensure 失败只打一次原因——枪械外模 没装 / API 对不上时一眼定位
                com.maidsmart.tool.PromaidLog.log("浮游炮",
                        "ensure 失败（TACZ 没装或接口对不上）：" + t);
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.ensure", t);
                ready = false;
            }
            return ready;
        }

        static void tick(EntityBulletAngel angel, ServerLevel server) {
            // R1632：没装 枪械外模 不再整组消失——改用她手上/背包里的弓弩当浮游炮
            boolean tacz = ensure();
            // R1666：切磋保护——装了枪械外模时整组浮游炮不出场（没装时弓弩替代保留）
            if (tacz && AngelRules.duelProtectionFor(angel)) {
                clear(angel, server);
                return;
            }
            int round = AngelRules.haloRoundPhase(angel);
            // R1510：只在「百器共鸣」阶段出场（第 8 段起，终段万法归一也保留）；
            // 复活进入第 8 段时按 next 段算，从背后浮出、复活结束正好到位（见 position）。
            if (round < AngelRules.HALO_PHASE
                    || angel.isDying() || angel.isFarewell() || angel.isIntro()) {
                clear(angel, server);
                return;
            }
            UUID id = angel.m_20148_();
            HaloState state = HALO.get(id);
            if (state == null) {
                state = new HaloState();
                HALO.put(id, state);
            }
            boolean bowMode = !tacz;
            if (state.round != round || state.bowMode != bowMode
                    || state.displays.size() != state.guns.size()
                    || broken(server, state)
                    || (state.guns.isEmpty() && server.m_46467_() >= state.retryAt)) {
                if (bowMode) {
                    rebuildBows(angel, server, state, round);
                } else {
                    rebuild(angel, server, state, round);
                }
            }
            position(server, angel, state);
            if (angel.isReviving()) {
                // 复活一结束立刻补上第一轮
                java.util.Arrays.fill(state.gunNext, 0L);
                return;
            }
            LivingEntity target = angel.m_5448_();
            long now = server.m_46467_();
            if (target == null || !target.m_6084_()) {
                return;
            }
            // R1671：受潮——枪还挂在身侧，但打不响
            if (angel.isWet()) {
                return;
            }
            // R1674：被圣火压落 / 风灵压制的定身期间同样打不响
            if (angel.isStunned()) {
                return;
            }
            // R1798：格挡奖励停手窗口——浮游炮也停火，但枪仍跟着她移动
            if (angel.duelAttackPaused()) {
                return;
            }
            // R1632：弓弩替代组按各自的拉弓/装填间隔射箭，不过载（过载只属于枪械）
            if (state.bowMode) {
                tickBows(angel, server, target, state, now);
                return;
            }
            // R1529：过载——每把枪按自己的节奏额外发射高频破甲弹（真弹 + 直伤），与齐射节拍无关
            if (angel.isOverdrive() && state.odNext.length < state.guns.size()) {
                state.odNext = new long[Math.max(FUNNEL_COUNT, state.guns.size())];
            }
            if (angel.isOverdrive()) {
                for (int i = 0; i < state.guns.size() && i < state.displays.size()
                        && i < state.odNext.length; i++) {
                    if (state.odNext[i] == 0L) {
                        state.odNext[i] = now + 2L + i * 2L;
                    } else if (now >= state.odNext[i]) {
                        state.odNext[i] = now + OD_GUN_INTERVAL + (i % 3) * 2L;
                        // R1647：过载只保留每把枪的必中破甲直伤——额外泼真弹是卡顿主因，
                        // 普通弹幕交给每把枪自己的射速排程。
                        overdriveShot(angel, server, target);
                    }
                }
            }
            // R1527：过载点火脉冲——每 5 秒整点给六把枪一记红色爆闪
            if (angel.isOverdrive() && now % 100L == 0L) {
                for (int i = 0; i < state.displays.size(); i++) {
                    net.minecraft.world.entity.decoration.ArmorStand item =
                            display(server, state, i);
                    if (item != null) {
                        AngelVfx.send(server, OVERDRIVE_FLASH, item.m_20185_(),
                                item.m_20186_(), item.m_20189_(), 10,
                                0.12D, 0.12D, 0.12D, 0.35D);
                    }
                }
            }
            if (state.gunNext.length < state.guns.size()) {
                state.gunNext = new long[state.guns.size()];
            }
            // R1647：每把枪按自己的射速单独击发——一次一下扳机，间隔取自枪的 RPM。
            for (int i = 0; i < state.guns.size() && i < state.displays.size()
                    && i < state.gunNext.length; i++) {
                if (now < state.gunNext[i]) {
                    continue;
                }
                net.minecraft.world.entity.decoration.ArmorStand mount =
                        display(server, state, i);
                if (mount == null) {
                    continue;
                }
                HaloGun gun = state.guns.get(i);
                int shot = realFire(mount, gun, target, state.gunNext[i] == 0L);
                if (shot == 2) {
                    continue; // TACZ 还在冷却：下一拍再看，不算失败
                }
                if (shot == 0) {
                    fire(angel, server, target, gun, mount, i, 1);
                }
                state.gunNext[i] = now + Math.max(2L, gun.fireInterval);
            }
        }

        private static final int FUNNEL_COUNT = 6;
        /** R1513：背后竖环——环心在她背后 1.05 格、复活法术上方，半径 1.15。 */
        private static final double RING_BACK = 1.05D;
        private static final double RING_Y = 2.15D;
        private static final double RING_R = 1.15D;
        private static final double ORBIT_Y = 1.15D;
        private static final double MID_Y = 1.45D;
        private static final double HIGH_Y = 1.75D;

        private static double funnelY(int slot) {
            return slot < 2 ? MID_Y : slot < 4 ? HIGH_Y : ORBIT_Y;
        }

        private static boolean broken(ServerLevel server, HaloState state) {
            for (int i = 0; i < state.displays.size(); i++) {
                // R1645f：枪架与弓架都是 ArmorStand，统一按机架判活。
                if (archer(server, state, i) == null) {
                    return true;
                }
            }
            return false;
        }

        /** R1645f：枪位与弓位统一认隐形 ArmorStand 机架（Marker = 零判定盒）。 */
        private static net.minecraft.world.entity.decoration.ArmorStand display(
                ServerLevel server, HaloState state, int slot) {
            return archer(server, state, slot);
        }

        /** R1645：弓弩组的持有者——隐形 ArmorStand 弓架（Marker = 零碰撞，弹体穿过）。 */
        private static net.minecraft.world.entity.decoration.ArmorStand archer(
                ServerLevel server, HaloState state, int slot) {
            if (slot < 0 || slot >= state.displays.size()) {
                return null;
            }
            Entity entity = server.m_8791_(state.displays.get(slot));
            if (entity instanceof net.minecraft.world.entity.decoration.ArmorStand stand
                    && stand.m_6084_() && !stand.m_213877_()) {
                return stand;
            }
            return null;
        }

        /**
         * R1645：弓弩组用隐形 ArmorStand 当「弓架」——Marker 是 0×0 判定盒，
         * 子弹/箭直接穿过去、点不到、也不进任何敌意索敌；Invisible 只藏身体，
         * 手里的弓照样渲染，ShowArms 给弓一个可挂的手臂。
         */
        private static UUID spawnArcher(EntityBulletAngel angel, ServerLevel server,
                                        HaloGun gun, int slot) {
            try {
                net.minecraft.world.entity.EntityType<?> type =
                        net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getValue(
                                new ResourceLocation("minecraft", "armor_stand"));
                if (type == null) {
                    return null;
                }
                Entity created = type.m_20615_(server);
                if (!(created instanceof net.minecraft.world.entity.decoration.ArmorStand stand)) {
                    if (created != null) {
                        created.m_146870_();
                    }
                    return null;
                }
                CompoundTag tag = new CompoundTag();
                tag.m_128379_("NoGravity", true);
                tag.m_128379_("Invulnerable", true);
                tag.m_128379_("Invisible", true);
                tag.m_128379_("Silent", true);
                tag.m_128379_("PersistenceRequired", true);
                tag.m_128379_("Marker", true);
                tag.m_128379_("ShowArms", true);
                // R1648：显式无底板 + 再写一次 Invisible——只靠 load() 偶发会漏，
                // 客户端就会闪出骨架模型。
                tag.m_128379_("NoBasePlate", true);
                stand.m_20258_(tag);
                stand.m_20282_(true);
                stand.m_20242_(true);

                stand.m_6034_(angel.m_20185_(), angel.m_20186_() + 1.15D, angel.m_20189_());
                CompoundTag data = ((Entity) stand).getPersistentData();
                data.m_128379_("PromaidAngelFunnel", true);
                data.m_128362_("PromaidAngelFunnelOwner", angel.m_20148_());
                data.m_128405_("PromaidAngelFunnelSlot", slot);
                // R1645f：枪架打出的伤害要归因回天使（切磋限伤 / 星之魔女白名单）
                data.m_128379_("PromaidAngelFunnelShooter", true);
                if (!server.m_7967_(stand)) {
                    stand.m_146870_();
                    return null;
                }
                // 装备在入服后再写一次：首次同步可能覆盖 load() 里的手部
                stand.m_8061_(EquipmentSlot.MAINHAND, funnelShown(angel, gun.stack));
                com.maidsmart.tool.PromaidLog.log("浮游炮",
                        (gun.kind == KIND_GUN ? "枪架生成 slot=" : "弓架生成 slot=") + slot
                                + " 枪=" + gun.id + " uuid=" + stand.m_20148_());
                return stand.m_20148_();
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.spawnArcher", t);
                return null;
            }
        }

        private static void rebuild(EntityBulletAngel angel, ServerLevel server,
                                    HaloState state, int round) {
            discard(state, server);
            state.round = round;
            state.bowMode = false;
            state.guns.clear();
            state.displays.clear();
            state.retryAt = server.m_46467_() + 40L;
            state.spawnTick = server.m_46467_();
            state.gunNext = new long[FUNNEL_COUNT];
            String[] gunIds = AngelRules.haloGuns(angel.m_20148_(), round);
            for (int slot = 0; slot < gunIds.length && slot < FUNNEL_COUNT; slot++) {
                HaloGun gun = build(gunIds[slot], slot);
                if (gun == null) {
                    // R1507：哪一把没建出来留痕（索引缺 id / 反射失败都在 build 里打详情）
                    com.maidsmart.tool.PromaidLog.log("浮游炮",
                            "build 返回 null：slot=" + slot + " 枪=" + gunIds[slot]);
                    continue;
                }
                state.guns.add(gun);
                state.displays.add(spawn(angel, server, gun, slot));
            }
            // R1610：附属枪包在场——浮游炮第一次成阵时说专属台词（每场一次）
            if (AngelRules.addonPackCount() > 0 && !angel.hasSaidAddonGun()) {
                angel.markAddonGunSaid();
                angel.sayAddonGunLine();
            }
            // R1507：重建小结——枪数、显示实体数、位姿一次看全，够定位「贴图没了」
            com.maidsmart.tool.PromaidLog.log("浮游炮", "重建 round=" + round
                    + " 枪数=" + state.guns.size() + "/" + gunIds.length
                    + " 显示=" + state.displays.size()
                    + " ids=" + java.util.Arrays.toString(gunIds)
                    + " 位置=(" + String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f",
                    angel.m_20185_(), angel.m_20186_(), angel.m_20189_()) + ")");
        }

        // ---------------------------------------------------------------- R1632：弓弩替代组

        /** R1632：没装 枪械外模 时，从她手上/背包里挑弓弩当浮游炮；一件都没有就补一把附魔弓。 */
        private static void rebuildBows(EntityBulletAngel angel, ServerLevel server,
                                        HaloState state, int round) {
            discard(state, server);
            state.round = round;
            state.bowMode = true;
            state.guns.clear();
            state.displays.clear();
            state.retryAt = server.m_46467_() + 40L;
            state.spawnTick = server.m_46467_();
            java.util.List<ItemStack> found = rangedCandidates(angel);
            for (int slot = 0; slot < FUNNEL_COUNT; slot++) {
                ItemStack stack = found.isEmpty()
                        ? defaultRanged(server) : found.get(slot % found.size()).m_41777_();
                int kind = stack.m_41720_() instanceof net.minecraft.world.item.CrossbowItem
                        ? KIND_CROSSBOW : KIND_BOW;
                HaloGun gun = new HaloGun("bow:" + slot, slot, stack, null, null, null,
                        null, 3.0F, null, 1, 0, kind);
                state.guns.add(gun);
                state.displays.add(spawnArcher(angel, server, gun, slot));
            }
            state.shotNext = new long[FUNNEL_COUNT];
            state.drawEnd = new long[FUNNEL_COUNT];
            state.odNext = new long[0];
            state.gunNext = new long[0];
            com.maidsmart.tool.PromaidLog.log("浮游炮", "弓弩替代成阵 round=" + round
                    + " 枪数=" + state.guns.size()
                    + " 来源=" + (found.isEmpty() ? "默认弓" : found.size() + " 件弓弩"));
        }

        /** 手上/背包里的弓弩（同一种只记一件，最多六件）。 */
        private static java.util.List<ItemStack> rangedCandidates(EntityBulletAngel angel) {
            java.util.List<ItemStack> out = new java.util.ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            java.util.List<ItemStack> pool = new java.util.ArrayList<>();
            pool.add(angel.m_21120_(InteractionHand.MAIN_HAND));
            pool.add(angel.m_21206_());
            var bag = angel.getMaidInv();
            for (int i = 0; i < bag.getSlots(); i++) {
                pool.add(bag.getStackInSlot(i));
            }
            for (ItemStack s : pool) {
                if (s.m_41619_() || !(s.m_41720_() instanceof net.minecraft.world.item.BowItem
                        || s.m_41720_() instanceof net.minecraft.world.item.CrossbowItem)) {
                    continue;
                }
                if (seen.add(s.m_41720_().toString()) && out.size() < FUNNEL_COUNT) {
                    out.add(s.m_41777_());
                }
            }
            return out;
        }

        /** 按注册名取物品（Items 里的箭/弓都是 SRG 字段名，这里走注册表更稳） */
        private static Item itemById(String path) {
            return net.minecraftforge.registries.ForgeRegistries.ITEMS.getValue(
                    new ResourceLocation("minecraft", path));
        }

        /** 一件弓弩都没有时的兜底：附魔弓（纯展示 + 射箭，不占她的真实物品）。 */
        private static ItemStack defaultRanged(ServerLevel server) {
            ItemStack bow = new ItemStack(itemById("bow"));
            return enchanted(bow);
        }

        /**
         * R1632/R1645：弓弩组每拍——到点让隐形弓架进入原版 useItem（客户端播拉弓），
         * 拉满射一支箭；弩仍走上膛外观。
         */
        private static void tickBows(EntityBulletAngel angel, ServerLevel server,
                                     LivingEntity target, HaloState state, long now) {
            if (state.shotNext.length < state.guns.size()) {
                state.shotNext = new long[state.guns.size()];
                state.drawEnd = new long[state.guns.size()];
            }
            for (int i = 0; i < state.guns.size() && i < state.displays.size(); i++) {
                net.minecraft.world.entity.decoration.ArmorStand archer =
                        archer(server, state, i);
                if (archer == null) {
                    continue;
                }
                HaloGun gun = state.guns.get(i);
                boolean crossbow = gun.kind == KIND_CROSSBOW;
                if (state.drawEnd[i] == 0L) {
                    if (state.shotNext[i] == 0L) {
                        state.shotNext[i] = now + 10L + i * 3L;
                    } else if (now >= state.shotNext[i]) {
                        // 弓给 20 拍把模型拉满；弩只换上膛外观
                        state.drawEnd[i] = now + (crossbow ? 6L : 20L);
                        if (crossbow) {
                            archer.m_8061_(EquipmentSlot.MAINHAND,
                                    funnelShown(angel, drawStack(gun)));
                        } else {
                            archer.m_6672_(InteractionHand.MAIN_HAND);
                        }
                    }
                    continue;
                }
                if (now < state.drawEnd[i]) {
                    continue;
                }
                state.drawEnd[i] = 0L;
                state.shotNext[i] = now + (crossbow ? 14L : 22L);
                archer.m_5810_();
                if (crossbow) {
                    archer.m_8061_(EquipmentSlot.MAINHAND, funnelShown(angel, gun.stack));
                }
                shootArrow(angel, server, archer, gun, target);
            }
        }

        /** 拉弓/上膛那一刻的展示物品：弩带上膛标记（原版 charged 模型），弓原样。 */
        private static ItemStack drawStack(HaloGun gun) {
            if (gun.kind != KIND_CROSSBOW) {
                return gun.stack;
            }
            ItemStack drawn = gun.stack.m_41777_();
            drawn.m_41784_().m_128379_("Charged", true);
            return drawn;
        }

        /** R1632：浮游炮射箭——弹体按原版弓弩口径，不过载、也不消耗背包里的箭。 */
        private static void shootArrow(EntityBulletAngel angel, ServerLevel server,
                                       net.minecraft.world.entity.decoration.ArmorStand archer,
                                       HaloGun gun, LivingEntity target) {
            try {
                ItemStack ammo = new ItemStack(itemById("arrow"));
                if (!(ammo.m_41720_() instanceof net.minecraft.world.item.ArrowItem arrowItem)) {
                    return;
                }
                net.minecraft.world.entity.projectile.AbstractArrow arrow =
                        arrowItem.m_6394_(server, ammo, angel);
                double mx = archer.m_20185_();
                double my = archer.m_20186_() + 1.45D;
                double mz = archer.m_20189_();
                double dx = target.m_20185_() - mx;
                double dy = target.m_20186_() + target.m_20206_() * 0.6D - my;
                double dz = target.m_20189_() - mz;
                double horiz = Math.sqrt(dx * dx + dz * dz);
                arrow.m_6034_(mx, my, mz);
                arrow.m_36781_(4.0D);
                arrow.m_36762_(true);
                arrow.f_36705_ =
                        net.minecraft.world.entity.projectile.AbstractArrow.Pickup.DISALLOWED;
                arrow.m_6686_(dx, dy + horiz * 0.05D, dz, 2.6F, 0.6F);
                server.m_7967_(arrow);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.shootArrow", t);
            }
        }

        /** R1632：展示物品统一带描边标记（ItemDisplay 只同步物品，persistentData 不下发）。 */
        private static ItemStack funnelShown(EntityBulletAngel angel, ItemStack base) {
            ItemStack shown = base.m_41777_();
            shown.m_41784_().m_128379_("PromaidAngelFunnel", true);
            shown.m_41784_().m_128405_("PromaidAngelFunnelOwnerId", angel.m_19879_());
            return shown;
        }

        /** 六把枪以真实 ItemDisplay 生成（复活期间物品展示同款），先停在体内等浮出动画。 */
        private static UUID spawn(EntityBulletAngel angel, ServerLevel server,
                                  HaloGun gun, int slot) {
            // R1645f：枪不再悬空展示——和弓架同一类隐形 ArmorStand，手里握着这把枪。
            // 它是真正扣扳机的「生物」，开火走 TACZ 自己的射手管线。
            return spawnArcher(angel, server, gun, slot);
        }

        /** 每拍摆位：复活进场 / 换段重建时从她背后浮出到**后上方的竖环**。
         *  R1513：六把枪在背后竖直平面里按 60° 均分（不再是背后一条直线），
         *  环心在背后 1.05 格、复活法术上方，半径 1.15。 */
        private static void position(ServerLevel server, EntityBulletAngel angel, HaloState state) {
            long now = server.m_46467_();
            float progress;
            if (angel.isReviving()) {
                int left = angel.serverReviveTicks();
                progress = 1.0F - left / (float) AngelRules.REVIVE_TICKS;
                progress = Math.max(0.0F, Math.min(1.0F, progress));
            } else {
                progress = Math.max(0.0F, Math.min(1.0F,
                        (now - state.spawnTick) / 60.0F));
            }
            // 她自己的前向/右向（MC yaw：前 = (-sin, cos)，右 = (cos, sin)）
            double yaw = Math.toRadians(angel.m_146908_());
            double fwdX = -Math.sin(yaw);
            double fwdZ = Math.cos(yaw);
            double rightX = Math.cos(yaw);
            double rightZ = Math.sin(yaw);
            double cx = angel.m_20185_() - fwdX * RING_BACK;
            double cz = angel.m_20189_() - fwdZ * RING_BACK;
            double cy = angel.m_20186_() + RING_Y;
            boolean duel = angel.isPlayerDuel();
            for (int i = 0; i < state.displays.size(); i++) {
                Entity holder = display(server, state, i);
                if (holder == null) {
                    continue;
                }
                float fly = smooth(Math.max(0.0F, Math.min(1.0F,
                        (progress - 0.05F - i * 0.012F) / 0.75F)));
                // 120° 起每把 +60°：左右各两把、上两把，正面看是环，且不会被身体挡住
                double ang = Math.toRadians(120.0D + i * 60.0D);
                double radial = Math.cos(ang) * RING_R;
                double up = Math.sin(ang) * RING_R;
                double bob = Math.sin(now * 0.075D + i * 1.05D) * 0.05D * fly;
                double tx = cx + rightX * radial;
                double tz = cz + rightZ * radial;
                double ty = cy + up + bob;
                // 出膛点：背后脊柱附近，沿各自径向浮出
                double sx = angel.m_20185_() - fwdX * 0.35D + rightX * radial * 0.12D;
                double sz = angel.m_20189_() - fwdZ * 0.35D + rightZ * radial * 0.12D;
                double sy = angel.m_20186_() + 1.55D + up * 0.12D;
                double px = sx + (tx - sx) * fly;
                double py = sy + (ty - sy) * fly;
                double pz = sz + (tz - sz) * fly;
                // R1645f：枪位与弓位统一是隐形 ArmorStand 机架——都朝目标举臂。
                // 枪架手里握的就是这把枪，开火时由它自己走 TACZ 的射手管线。
                net.minecraft.world.entity.decoration.ArmorStand mount =
                        (net.minecraft.world.entity.decoration.ArmorStand) holder;
                mount.m_6034_(px, py, pz);
                mount.m_20256_(Vec3.f_82478_);
                LivingEntity t = angel.m_5448_();
                float yawDeg = angel.m_146908_();
                float pitchDeg = 0.0F;
                if (t != null && t.m_6084_()) {
                    double dx = t.m_20185_() - px;
                    double dz = t.m_20189_() - pz;
                    yawDeg = (float) (Math.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
                    double dy = t.m_20186_() + t.m_20206_() * 0.6D - (py + 1.2D);
                    pitchDeg = (float) (-Math.toDegrees(Math.atan2(dy,
                            Math.sqrt(dx * dx + dz * dz))));
                }
                // R1652：枪握在右手，视觉重心比骨架中心偏一侧——沿瞄准方向的右法线反推，
                // 让「枪」而不是看不见的骨架左右对称；同时每拍重申隐形/无底板。
                double mountYaw = Math.toRadians(yawDeg);
                mount.m_6034_(px + Math.cos(mountYaw) * 0.25D, py,
                        pz + Math.sin(mountYaw) * 0.25D);
                mount.m_20282_(true);
                mount.m_31675_(true);
                mount.m_146922_(yawDeg);
                mount.m_5616_(yawDeg); // 同时写体/头朝向
                mount.m_146926_(pitchDeg);
                // 右臂前伸瞄准：弓按原版拉弓角，枪水平举枪随俯仰
                mount.m_31628_(new net.minecraft.core.Rotations(
                        (state.bowMode ? -90.0F : -80.0F) + pitchDeg, 0.0F, 0.0F));
                // R1513：环上光标——挑战红焰、平常白光；每 5 拍补一次，描边不生效也看得见
                if (now % 5L == 0L) {
                    AngelVfx.send(server, duel ? ParticleTypes.f_123744_ : ParticleTypes.f_123810_,
                            px, py, pz, 1, 0.06D, 0.06D, 0.06D, 0.0D);
                }
            }
        }

        private static float smooth(float x) {
            float t = Math.max(0.0F, Math.min(1.0F, x));
            return t * t * (3.0F - 2.0F * t);
        }

        /** 战斗结束 / 退场 / 回 0 态：六把展示枪一并收掉。 */
        public static void clear(EntityBulletAngel angel, ServerLevel server) {
            HaloState state = HALO.remove(angel.m_20148_());
            if (state != null) {
                discard(state, server);
            }
        }

        private static void discard(HaloState state, ServerLevel server) {
            for (int i = 0; i < state.displays.size(); i++) {
                Entity holder = server.m_8791_(state.displays.get(i));
                if (holder != null) {
                    holder.m_142687_(Entity.RemovalReason.DISCARDED);
                }
            }
        }

        /** R1610：附属枪包的枪 id 是全名（ns:path）；默认包兼容旧写法（裸 path = tacz:）。 */
        private static ResourceLocation fullGunId(String id) {
            return id.indexOf(':') >= 0
                    ? new ResourceLocation(id)
                    : new ResourceLocation("tacz", id);
        }

        private static HaloGun build(String id, int slot) {
            try {
                ResourceLocation gunId = fullGunId(id);
                Object opt = getIndex.invoke(null, gunId);
                Object idx = opt instanceof java.util.Optional<?> o ? o.orElse(null) : null;
                if (idx == null) {
                    // R1507：枪械外模 索引里没有这把枪——id 写错 / 数据包没加载
                    com.maidsmart.tool.PromaidLog.log("浮游炮",
                            "TACZ 索引缺枪 id=" + id);
                    return null;
                }
                Object gunData = getGunData.invoke(idx);
                Object bulletData = getBulletData.invoke(idx);
                ResourceLocation ammoId = (ResourceLocation) getAmmoId.invoke(gunData);
                float speed = ((Number) getSpeed.invoke(bulletData)).floatValue();
                int pellets = 1;
                if (getBulletAmount != null) {
                    try {
                        pellets = Math.max(1,
                                ((Number) getBulletAmount.invoke(bulletData)).intValue());
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.pellets", ignored);
                    }
                }
                // R1645：刀/近战（弹速 0，如 mpworld:qwhdknife2）与无弹药的枪浮游炮打不出
                // 东西，还会被当成「不是枪」——跳过这一位，别占环。
                if (ammoId == null || speed <= 0.01F) {
                    com.maidsmart.tool.PromaidLog.log("浮游炮", "跳过不可射枪 id=" + id
                            + " 弹药=" + ammoId + " 初速=" + speed);
                    return null;
                }
                ItemStack stack = new ItemStack(gunItem);
                var tag = stack.m_41784_();
                tag.m_128359_("GunId", gunId.toString());
                tag.m_128379_("HasBulletInBarrel", true);
                tag.m_128405_("DummyAmmo", 9999);
                tag.m_128405_("MaxDummyAmmo", 9999);
                Object igun = igunOrNull.invoke(null, stack);
                if (igun == null) {
                    return null;
                }
                ResourceLocation displayId = null;
                if (getDisplayId != null) {
                    try {
                        displayId = (ResourceLocation) getDisplayId.invoke(igun, stack);
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.displayId", ignored);
                    }
                }
                for (String attachment : ATTACHMENTS) {
                    try {
                        ItemStack att = new ItemStack(attachmentItem);
                        Object ia = iattOrNull.invoke(null, att);
                        if (ia == null) {
                            continue;
                        }
                        setAttachmentId.invoke(ia, att, new ResourceLocation("tacz", attachment));
                        if ((boolean) allowAttachment.invoke(igun, stack, att)) {
                            installAttachment.invoke(igun, stack, att);
                        }
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.attach", ignored);
                    }
                }
                Object cache = null;
                if (cacheCtor != null && cacheEval != null) {
                    try {
                        cache = cacheCtor.newInstance();
                        cacheEval.invoke(cache, stack, gunData);
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.cache", ignored);
                        cache = null;
                    }
                }
                // R1647：射速按枪自己的 RPM 折算成拍（20 拍/秒），至少 3 拍——
                // 加特林那种极端 RPM 也不至于每拍都泼弹。
                int rpm = 600;
                if (getRpm != null) {
                    try {
                        rpm = Math.max(1, ((Number) getRpm.invoke(gunData)).intValue());
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.rpm", ignored);
                    }
                }
                int fireInterval = Math.max(2, (int) Math.round(1200.0D / rpm));
                com.maidsmart.tool.PromaidLog.log("浮游炮", "枪=" + id + " 弹药=" + ammoId
                        + " 展示=" + displayId + " 初速=" + speed + " 弹丸=" + pellets
                        + " 射速≈" + rpm + "/分 间隔=" + fireInterval + "拍"
                        + " 缓存=" + (cache != null));
                return new HaloGun(id, slot, stack, gunData, bulletData, ammoId, displayId, speed,
                        cache, pellets, fireInterval, KIND_GUN);
            } catch (Throwable t) {
                // R1507：建栈失败详情（枪 id + 异常），别让 Diag 静默吞掉定位线索
                com.maidsmart.tool.PromaidLog.log("浮游炮",
                        "build 异常 枪=" + id + "：" + t);
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.build", t);
                return null;
            }
        }

        /** R1527：过载单发直伤与射程——过载期每轮齐射对目标追加一发必中弹。
         *  R1616：基础 10 点，再乘她的饰品 / 装备攻击力加成（上限 3×）。 */
        private static final float OVERDRIVE_HIT = 10.0F;
        private static final double OVERDRIVE_RANGE = 64.0D;
        private static final DustParticleOptions OVERDRIVE_FLASH =
                new DustParticleOptions(new Vector3f(1.0F, 0.2F, 0.2F), 2.2F);
        private static final DustParticleOptions OVERDRIVE_TRACER =
                new DustParticleOptions(new Vector3f(1.0F, 0.2F, 0.2F), 1.0F);

        /** R1529：破甲弹节拍基准（拍）——按枪位错开成 6/8/10 三种节奏，起手再错 2 拍。 */
        private static final long OD_GUN_INTERVAL = 6L;

        /** R1616：破甲证据日志节流（每只天使 5 秒最多一条）。 */
        private static final java.util.Map<java.util.UUID, Long> OD_LOG_AT =
                new java.util.HashMap<>();

        /** R1616：破甲生效证据——写清这条路、目标、扣除前后血量。 */
        private static void logOverdriveBreak(ServerLevel server, EntityBulletAngel angel,
                                              LivingEntity target, float amount,
                                              float before, String path) {
            try {
                java.util.UUID id = angel.m_20148_();
                long now = server.m_46467_();
                Long last = OD_LOG_AT.get(id);
                if (last != null && now - last < 100L) {
                    return;
                }
                OD_LOG_AT.put(id, now);
                com.maidsmart.tool.PromaidLog.log("过载破甲",
                        "target=" + target.m_6095_() + " amount=" + amount
                                + " before=" + before + " after=" + target.m_21223_()
                                + " path=" + path);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.overdrive.log", ignored);
            }
        }

        /**
         * R1529：过载破甲弹的直伤段——R1763 起按终局死界的真实结构：每发一半
         * 随机原版类型（走 hurt）、一半 maid_smart:overload_true（bypasses_cooldown +
         * 三张 bypass 标签，等价于结界里的直调 actuallyHurt）；伤害吃她的
         * 饰品 / 装备加成（上限 3×）。
         */
        private static void overdriveShot(EntityBulletAngel angel, ServerLevel server,
                                          LivingEntity target) {
            if (target == null || !target.m_6084_() || target.m_213877_()
                    || angel.m_20270_(target) > OVERDRIVE_RANGE
                    || !angel.m_142582_(target)) {
                return;
            }
            if (AngelRules.isWitchImmune(target)) {
                return; // R1618：决斗补丁之外，过载也不碰星之魔女
            }
            float amount = AngelTuning.skill(AngelTuning.overdriveDamage()) * AngelRules.overdriveScale(angel);
            // R1763：按终局死界的通用结构重做——
            // 原版每拍遍历一整套伤害类型：一半走 hurt、一半直接 actuallyHurt 无视
            // 无敌帧；这里对应为两半各半伤害：普通半随机抽一种原版类型走 hurt，
            // 绝对半 maid_smart:overload_true 挂 bypasses_cooldown + 三张 bypass 标签
            // （等价于直调 actuallyHurt），每发必落；创造与无敌保护照常
            DamageSource normalSrc = AngelRules.overloadRandomSource(angel);
            DamageSource trueSrc = AngelTuning.trueDamage()
                    ? AngelRules.overloadSource(angel, true) : normalSrc;
            float half = amount * 0.5F;
            float before = target.m_21223_();
            boolean normalLanded = target.m_6469_(normalSrc, half);
            boolean trueLanded = target.m_6469_(trueSrc, half);
            // R1787：1.20.1 万法皆通会吞掉女仆的血量写入——过载破甲弹两半都走注入
            if (target instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                    && target.m_6084_() && !target.m_5833_() && angel.m_6779_(target)
                    && target.m_21223_() >= before - 0.01F) {
                float floor = com.maidsmart.angel.AngelRules.maidDamageFloor(angel, target);
                com.maidsmart.angel.AngelRules.forceMaidDamage(target, normalSrc, before,
                        half, floor, false, "过载·女仆");
                com.maidsmart.angel.AngelRules.forceMaidDamage(target, trueSrc,
                        target.m_21223_(), half, floor, true, "过载·女仆");
            }
            String path = (normalLanded ? "normal" : "") + (trueLanded ? "+true" : "");
            logOverdriveBreak(server, angel, target, amount, before,
                    path.isEmpty() ? "none" : path);
            if (before - target.m_21223_() <= 0.01F) {
                return;
            }
            AngelVfx.send(server, ParticleTypes.f_123808_, target.m_20185_(),
                    target.m_20186_() + target.m_20206_() * 0.5D, target.m_20189_(),
                    6, 0.2D, 0.2D, 0.2D, 0.9D);
        }

        /** R1645f：枪架的弹仓每发补满——浮游炮不需要装填。 */
        private static void refill(HaloGun gun) {
            CompoundTag tag = gun.stack.m_41784_();
            tag.m_128379_("HasBulletInBarrel", true);
            tag.m_128405_("DummyAmmo", 9999);
            tag.m_128405_("MaxDummyAmmo", 9999);
        }

        /**
         * R1645f：枪架自己走 TACZ 的 IGunOperator.shoot——和女仆/玩家同一条管线，
         * 枪口焰、音效、弹丸数、散射全部由枪包决定；失败才退回手搓弹体。
         */
        private static int realFire(net.minecraft.world.entity.decoration.ArmorStand mount,
                                    HaloGun gun, LivingEntity target, boolean resetCooldown) {
            if (opShoot == null || opFrom == null || opGetData == null) {
                return 0;
            }
            try {
                double dx = target.m_20185_() - mount.m_20185_();
                double dz = target.m_20189_() - mount.m_20189_();
                double dy = target.m_20186_() + target.m_20206_() * 0.55D
                        - (mount.m_20186_() + 1.2D);
                final float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
                final float pitch = (float) (-Math.toDegrees(Math.atan2(dy,
                        Math.sqrt(dx * dx + dz * dz))));
                mount.m_146922_(yaw);
                mount.m_146926_(pitch);
                mount.m_5616_(yaw);
                Object operator = opFrom.invoke(null, mount);
                Object holder = opGetData.invoke(operator);
                if (holderBase != null) {
                    holderBase.setLong(holder, System.nanoTime() / 1_000_000L);
                }
                if (holderDraw != null) {
                    holderDraw.setLong(holder, -1L);
                }
                if (holderCache != null && gun.cache != null) {
                    holderCache.set(holder, gun.cache);
                }
                if (holderReload != null) {
                    try {
                        for (Object state : holderReload.getType().getEnumConstants()) {
                            if ("NOT_RELOADING".equals(String.valueOf(state))) {
                                holderReload.set(holder, state);
                                break;
                            }
                        }
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow(
                                "AngelArsenal.HaloGuns.realFire.reload", ignored);
                    }
                }
                if (holderBolting != null) {
                    holderBolting.setBoolean(holder, false);
                }
                if (holderSprint != null) {
                    holderSprint.setFloat(holder, 0.0F);
                }
                if (holderGunId != null) {
                    // R1648：TACZ 的 GunScriptGuard 先看 currentGunId 是否为 null，
                    // 为空就直接返回 UNKNOWN_FAIL——上一版所有枪都卡在这一步。
                    holderGunId.set(holder, fullGunId(gun.id));
                }
                if (resetCooldown && holderFailed != null) {
                    holderFailed.setBoolean(holder, false);
                }
                java.util.function.Supplier<Float> pitchSup = () -> pitch;
                java.util.function.Supplier<Float> yawSup = () -> yaw;
                refill(gun);
                mount.m_8061_(EquipmentSlot.MAINHAND, gun.stack);
                if (holderGun != null) {
                    holderGun.set(holder,
                            (java.util.function.Supplier<ItemStack>) mount::m_21205_);
                }
                if (resetCooldown && holderShoot != null) {
                    // 只在本枪第一次开火时清冷却；之后由 TACZ 自己记射速
                    holderShoot.setLong(holder, -1L);
                }
                Object result = opShoot.invoke(operator, pitchSup, yawSup);
                String name = String.valueOf(result);
                if ("SUCCESS".equals(name)) {
                    if (!gun.realShotLogged) {
                        gun.realShotLogged = true;
                        com.maidsmart.tool.PromaidLog.log("浮游炮", "实弹管线 枪=" + gun.id
                                + " 结果=" + name + " 弹丸=" + gun.pellets);
                    }
                    return 1;
                }
                if ("COOL_DOWN".equals(name)) {
                    return 2;
                }
                if (!gun.realFailLogged) {
                    gun.realFailLogged = true;
                    com.maidsmart.tool.PromaidLog.log("浮游炮",
                            "实弹管线未开火 枪=" + gun.id + " 结果=" + name
                                    + " → 手搓弹体");
                }
                return 0;
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.realFire", t);
                if (!gun.realFailLogged) {
                    gun.realFailLogged = true;
                    com.maidsmart.tool.PromaidLog.log("浮游炮",
                            "实弹管线异常 枪=" + gun.id + "：" + t);
                }
                return 0;
            }
        }

        /** R1510：一次出膛 {@code shots} 发（三连发带散布），枪口只闪一次。 */
        private static void fire(EntityBulletAngel angel, ServerLevel server,
                                 LivingEntity target, HaloGun gun,
                                 net.minecraft.world.entity.decoration.ArmorStand item,
                                 int index, int shots) {
            try {
                ResourceLocation gunId = fullGunId(gun.id);
                Object gunData = gun.gunData;
                Object bulletData = gun.bulletData;
                ResourceLocation ammoId = gun.ammoId;
                float speed = gun.speed;
                double mx;
                double my;
                double mz;
                if (item != null) {
                    // 展示实体就在场上：直接从枪的当前位置出弹
                    mx = item.m_20185_();
                    my = item.m_20186_();
                    mz = item.m_20189_();
                } else {
                    double yawRad = Math.toRadians(angel.m_146908_());
                    double rx = -Math.cos(yawRad);
                    double rz = -Math.sin(yawRad);
                    double bx = Math.sin(yawRad);
                    double bz = -Math.cos(yawRad);
                    int slot = Math.max(0, Math.min(AngelRules.FUNNEL_X.length - 1, index));
                    double sx = AngelRules.FUNNEL_X[slot] * AngelRules.FUNNEL_SCALE;
                    double sy = AngelRules.FUNNEL_Y[slot] * AngelRules.FUNNEL_SCALE;
                    double sz = AngelRules.FUNNEL_Z[slot] * AngelRules.FUNNEL_SCALE;
                    mx = angel.m_20185_() + rx * sx + bx * sz;
                    my = angel.m_20186_() + sy;
                    mz = angel.m_20189_() + rz * sx + bz * sz;
                }
                boolean od = angel.isOverdrive();
                AngelVfx.send(server, od ? OVERDRIVE_FLASH : ParticleTypes.f_123747_,
                        mx, my, mz, 1, 0.0D, 0.0D, 0.0D, 0.0D);
                double ax = target.m_20185_();
                // R1549：过载弹道直接锁头——瞄准点从胸口提到头部（眼高）
                double ay = target.m_20186_() + target.m_20206_() * (od ? 1.0D : 0.55D);
                double az = target.m_20189_();
                double dx = ax - mx;
                double dy = ay - my;
                double dz = az - mz;
                // R1513：枪口焰 + 朝目标方向的曳光——远看也能看出六把枪在泼弹雨
                double len = Math.max(0.001D, Math.sqrt(dx * dx + dy * dy + dz * dz));
                double ux = dx / len;
                double uy = dy / len;
                double uz = dz / len;
                if (od) {
                    // R1527：过载——枪口焰与曳光全转红
                    AngelVfx.send(server, OVERDRIVE_TRACER, mx, my, mz,
                            6, ux * 0.26D, uy * 0.26D, uz * 0.26D, 1.3D);
                    AngelVfx.send(server, OVERDRIVE_TRACER, mx, my, mz,
                            4, ux * 0.18D, uy * 0.18D, uz * 0.18D, 0.8D);
                    AngelVfx.send(server, OVERDRIVE_TRACER, mx + ux * 1.7D,
                            my + uy * 1.7D, mz + uz * 1.7D,
                            4, ux * 0.34D, uy * 0.34D, uz * 0.34D, 1.8D);
                } else {
                // R1645：普通子弹交给枪包自己的弹体，只留一小簇枪口火星——白色长曳光
                // 会被玩家当成「不是这把枪的子弹」。
                // R1645f：多弹丸枪的枪口焰按弹丸数放大，散射一眼看得出来
                double flash = gun.pellets > 1 ? 0.2D : 0.08D;
                AngelVfx.send(server, ParticleTypes.f_123810_, mx, my, mz,
                        gun.pellets > 1 ? 6 : 2, ux * flash, uy * flash, uz * flash, 0.4D);
                }
                double horiz = Math.sqrt(dx * dx + dz * dz);
                float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
                float pitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));
                // R1645：构造这几发子弹时临时换上这把枪自己的缓存——
                // 伤害表、穿甲、爆头倍率、击退都从它取；构造完立刻还原，避免污染她手上的枪。
                Object operator = null;
                Object previousCache = null;
                boolean cacheSwapped = false;
                if (gun.cache != null && opFrom != null && opGetCache != null
                        && opSetCache != null) {
                    try {
                        operator = opFrom.invoke(null, angel);
                        previousCache = opGetCache.invoke(operator);
                        opSetCache.invoke(operator, gun.cache);
                        cacheSwapped = true;
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow(
                                "AngelArsenal.HaloGuns.cacheSwap", ignored);
                    }
                }
                try {
                // R1645e：每次击发按这把枪自己的弹丸数复刻；浮游炮的三连发节奏由 shots 保留。
                int count = Math.max(1, shots) * Math.max(1, gun.pellets);
                for (int n = 0; n < count; n++) {
                    // 散布：偏航 ±0.9°、俯仰 ±0.7°，速度 ±3%——弹道散开，才有弹雨观感
                    // R1645f：多弹丸枪（未照耀的荣光 40 发等）不再挤在 ±0.9° 里——
                    // 按弹丸数把散布开成扇面，远看才认得出是散射武器。
                    float spreadDeg = gun.pellets > 1
                            ? Math.min(14.0F, 2.0F + gun.pellets * 0.28F) : 0.9F;
                    float jitterYaw = (angel.m_217043_().m_188501_() - 0.5F)
                            * 2.0F * spreadDeg;
                    float jitterPitch = (angel.m_217043_().m_188501_() - 0.5F)
                            * (gun.pellets > 1 ? spreadDeg * 1.4F : 1.4F);
                    float v = speed * (0.97F + angel.m_217043_().m_188501_() * 0.06F);
                    // R1645：展示 id 用枪自己的；不再把所有子弹标成曳光（TACZ 的通用曳光
                    // 模型会盖掉枪包自己的弹体，看着就像"不是这把枪的子弹"）。
                    Object bullet = bulletCtor.newInstance(server, angel, gun.stack, ammoId,
                            gunId, gun.displayId, false, gunData, bulletData);
                    if (bullet instanceof Entity entity) {
                        // R1645e：霰弹分摊——每发伤害 × 1/pellets，总伤害仍是一次击发的量
                        if (gun.pellets > 1 && shotgunSpread != null) {
                            try {
                                shotgunSpread.invoke(bullet, gun.pellets);
                            } catch (Throwable ignored) {
                                com.maidsmart.diag.Diag.swallow(
                                        "AngelArsenal.HaloGuns.pelletSpread", ignored);
                            }
                        }
                        entity.m_6034_(mx, my, mz);
                        // R1645f：首弹实测伤害——验收「浮游炮是否真的打出了伤害」
                        if (!gun.damageLogged && getDamage != null) {
                            try {
                                Object dealt = getDamage.invoke(bullet, new Vec3(mx, my, mz));
                                gun.damageLogged = true;
                                com.maidsmart.tool.PromaidLog.log("浮游炮",
                                        "首弹伤害 枪=" + gun.id + " 弹丸=" + gun.pellets
                                                + " 单发=" + dealt + " 目标="
                                                + target.m_20148_());
                            } catch (Throwable ignored) {
                                com.maidsmart.diag.Diag.swallow(
                                        "AngelArsenal.HaloGuns.getDamage", ignored);
                            }
                        }
                        // R1612：给浮游炮的弹做记号——过载枪械加成（TACZ Post）不重复吃这一份
                        entity.getPersistentData().m_128379_("PromaidAngelFunnelBullet", true);
                        shoot.invoke(bullet, pitch + jitterPitch, yaw + jitterYaw, v,
                                new Vector2d(0.0D, 0.0D));
                        server.m_7967_(entity);
                    }
                }
                } finally {
                    if (cacheSwapped) {
                        try {
                            opSetCache.invoke(operator, previousCache);
                        } catch (Throwable ignored) {
                            com.maidsmart.diag.Diag.swallow(
                                    "AngelArsenal.HaloGuns.cacheRestore", ignored);
                        }
                    }
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.fire", t);
            }
        }
    }
}
