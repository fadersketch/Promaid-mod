package com.maidsmart.angel;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.maidsmart.combat.MaidMaceSmashBehavior;
import com.maidsmart.combat.MaidReach;
import com.maidsmart.combat.SpearCoreCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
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
        LivingEntity target = angel.getTarget();
        if (target == null || !target.isAlive()) {
            forget(angel.getUUID());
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
            angel.setNoGravity(false);
            if (phase == 3) {
                equipElytra(angel);
            } else {
                dropElytra(angel);
                setGliding(angel, false);
            }
            equip(angel, server, phase);
            com.maidsmart.tool.PromaidLog.log("枪弹天使", "链路换段 phase=" + phase
                    + " 主手=" + angel.getMainHandItem().getItem());
        }
        face(angel, target);
        if (state.shieldTicks > 0) {
            state.shieldTicks--;
        }
        tickShield(angel, server, target, state, phase);
        if (state.healTicks > 0) {
            tickHeal(angel, server, target, state);
            return;
        }
        if (angel.getMaxHealth() - angel.getHealth() >= AngelRules.HEAL_MISSING_HEALTH) {
            state.healTicks = AngelRules.HEAL_TICKS;
            angel.getNavigation().stop();
            angel.setItemInHand(InteractionHand.OFF_HAND, stackOf("minecraft", "enchanted_golden_apple"));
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
        angel.getNavigation().stop();
        if (state.healTicks % 8 == 0) {
            SoundEvent eat = sound("entity.generic.eat");
            if (eat != null) {
                server.playSound(null, angel.blockPosition(), eat, SoundSource.PLAYERS, 1.0F, 1.0F);
            }
            AngelVfx.send(server, ParticleTypes.END_ROD, angel.getX(),
                    angel.getY() + 1.2D, angel.getZ(), 4, 0.25D, 0.15D, 0.25D, 0.02D);
        }
        if (--state.healTicks <= 0) {
            applyAppleEffects(angel);
            angel.releaseUsingItem();
            equip(angel, server, angel.getPhase().index());
        }
    }

    /** 附魔金苹果的效果（借注册表取效果，避开字段名） */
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
        var effect = BuiltInRegistries.MOB_EFFECT.get(ResourceLocation.fromNamespaceAndPath("minecraft", path));
        if (effect != null) {
            angel.addEffect(new MobEffectInstance(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect),
                    ticks, amplifier));
        }
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static SoundEvent sound(String path) {
        return BuiltInRegistries.SOUND_EVENT.get(ResourceLocation.fromNamespaceAndPath("minecraft", path));
    }

    // ---------------------------------------------------------------- 第 1 段：长矛（照女仆长矛作战状态机）

    private static void tickSpear(EntityBulletAngel angel, ServerLevel server,
                                   LivingEntity target, State state) {
        double distSqr = angel.distanceToSqr(target.getX(), target.getY(), target.getZ());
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
                angel.getNavigation().stop();
                state.spearPhase = 1;
                state.chargeTicks = 0;
                state.pressedTicks = 0;
                state.windowForced = false;
                state.reclaimFails = 0;
                state.chargeStartHp = target.getHealth();
                com.maidsmart.tool.PromaidLog.log("枪弹天使", "长矛：架矛冲锋 dist="
                        + fmt(Math.sqrt(distSqr)) + " 目标血=" + target.getHealth());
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
                    + " 窗口=" + state.windowForced + " 目标血=" + target.getHealth());
        }
        state.chargeTicks++;
        boolean hit = target.getHealth() < state.chargeStartHp;
        if (hit || state.chargeTicks > AngelRules.SPEAR_MAX_CHARGE_TICKS) {
            endSpearCharge(angel, state);
            return;
        }
        if (!SpearCoreCompat.isCharging(angel)) {
            if (SpearCoreCompat.claimCharge(angel)) {
                state.chargeTicks = 0;
                state.pressedTicks = 0;
                state.windowForced = false;
                state.chargeStartHp = target.getHealth();
            } else if (++state.reclaimFails > 3) {
                endSpearCharge(angel, state);
                return;
            }
        } else {
            state.reclaimFails = 0;
        }
        double inner = SpearCoreCompat.reach(angel.getMainHandItem());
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
            Vec3 motion = angel.getDeltaMovement();
            double ax = target.getX() - angel.getX();
            double az = target.getZ() - angel.getZ();
            if (motion.x * ax + motion.z * az < 0.0D) {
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
        double dx = angel.getX() - target.getX();
        double dz = angel.getZ() - target.getZ();
        double len = Math.max(0.01D, Math.sqrt(dx * dx + dz * dz));
        angel.setDeltaMovement(new Vec3(dx / len * 1.10D, 0.55D, dz / len * 1.10D));
        angel.hurtMarked = true;
        state.spearPhase = 0;
        state.hopCooldown = AngelRules.SPEAR_HOP_LOCK_TICKS;
        state.shieldTicks = AngelRules.SHIELD_RETREAT_TICKS;
    }

    /** 追击：直线压上去（同女仆 chase） */
    private static void chase(EntityBulletAngel angel, LivingEntity target) {
        angel.getNavigation().moveTo(target.getX(), target.getY(), target.getZ(), 1.0D);
    }

    /** 冲锋：移动控制指向目标前导点（同女仆 ram；她已经有明显速度时不插手） */
    private static void ram(EntityBulletAngel angel, LivingEntity target) {
        Vec3 motion = angel.getDeltaMovement();
        if (Math.sqrt(motion.x * motion.x + motion.z * motion.z) > 0.5D) {
            return;
        }
        angel.getNavigation().stop();
        double dx = target.getX() - angel.getX();
        double dz = target.getZ() - angel.getZ();
        double len = Math.max(0.01D, Math.sqrt(dx * dx + dz * dz));
        double lead = len > 3.0D ? 1.5D : 0.0D;
        angel.getMoveControl().setWantedPosition(target.getX() + dx / len * lead, angel.getY(),
                target.getZ() + dz / len * lead, AngelRules.SPEAR_SPEED);
    }

    // ---------------------------------------------------------------- 第 2 段：重锤 + 风弹（照女仆 MaidMaceSmashBehavior）

    private static void tickMace(EntityBulletAngel angel, ServerLevel server,
                                  LivingEntity target, State state) {
        if (state.stage == 0) {
            double dist = Math.sqrt(angel.distanceToSqr(target.getX(), target.getY(), target.getZ()));
            if (!angel.onGround() || dist > AngelRules.MACE_LEAP_RANGE) {
                chase(angel, target);
                return;
            }
            angel.getNavigation().stop();
            state.stage = 1;
            state.ticks = 0;
            state.bounces = 0;
            state.leapPeakY = angel.getY();
            // 同女仆：风弹起跳 1.7；起跳当拍就把水平速度交给 steerAir
            angel.setDeltaMovement(new Vec3(0.0D, AngelRules.MACE_JUMP_UP, 0.0D));
            angel.hurtMarked = true;
            steerAir(angel, target);
            server.playSound(null, angel.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                    SoundSource.PLAYERS, 0.8F, 0.7F);
            return;
        }
        state.ticks++;
        state.leapPeakY = Math.max(state.leapPeakY, angel.getY());
        steerAir(angel, target);
        if (state.ticks < 3) {
            return;
        }
        // 同女仆：竖直速度向下且脚下有地 = 落点帧；否则继续在空中追
        boolean aboutToLand = angel.getDeltaMovement().y < 0.0D && isNearGround(server, angel);
        if (!angel.onGround() && !aboutToLand && state.ticks < AngelRules.MACE_AIR_MAX_TICKS) {
            return;
        }
        LivingEntity victim = nearestVictim(angel);
        // 同女仆空袭后门：按「本轮最高点 → 当前」结算落差
        // R1728：封顶 8 格（与 maceFallBonus / forcedFallDistance 同一口径）
        float forcedFall = (float) Math.min(8.0D,
                Math.max(angel.fallDistance, state.leapPeakY - angel.getY()));
        boolean smashed = victim != null && smash(angel, server, victim, forcedFall);
        if (smashed && victim != null && angel.canAttack(victim)) {
            angel.setTargetInternal(victim); // 同女仆 lockTarget
        }
        int windBurst = MaidMaceSmashBehavior.windBurstLevel(angel.getMainHandItem());
        // R1778：对齐原版猛击口径——本轮实际落差超过 1.5 格才弹跳并铺风团
        //（MaceItem.canSmashAttack 同款）；低于这个高度只留近战伤害与落地音效
        boolean smashReached = AngelRangeLimits.canSmash(forcedFall);
        if (smashed && windBurst > 0 && smashReached) {
            state.bounces++;
            Vec3 motion = angel.getDeltaMovement();
            double want = AngelRules.MACE_BOUNCE_UP + 0.2D * (windBurst - 1);
            angel.setDeltaMovement(new Vec3(motion.x, Math.max(motion.y, want), motion.z));
            angel.hurtMarked = true;
            state.ticks = 0;
            state.leapPeakY = angel.getY();
            windBurst(server, angel);
            steerAir(angel, target);
            return;
        }
        state.stage = 0;
        state.ticks = 0;
        state.cooldown = 20;
        angel.resetFallDistance();
    }

    /** 落点附近最近的活敌人（同女仆 nearestVictim，4 格） */
    private static LivingEntity nearestVictim(EntityBulletAngel angel) {
        LivingEntity best = null;
        double bestSqr = AngelRules.MACE_HIT_RADIUS * AngelRules.MACE_HIT_RADIUS;
        for (LivingEntity candidate : angel.level().getEntitiesOfClass(LivingEntity.class,
                angel.getBoundingBox().inflate(AngelRules.MACE_HIT_RADIUS),
                e -> e != angel && e.isAlive())) {
            double sqr = angel.distanceToSqr(candidate);
            if (sqr < bestSqr) {
                bestSqr = sqr;
                best = candidate;
            }
        }
        return best;
    }

    /** 同女仆 isNearGround：脚下 0~1 格有非空气方块 */
    private static boolean isNearGround(ServerLevel server, EntityBulletAngel angel) {
        BlockPos base = angel.blockPosition();
        for (int i = 0; i <= 1; i++) {
            BlockPos probe = new BlockPos(base.getX(), base.getY() + i, base.getZ());
            if (!server.getBlockState(probe).isAir()) {
                return true;
            }
        }
        return false;
    }

    /** 空中每拍把水平速度重写成「朝目标、按剩余距离给量」（同女仆 steerAir） */
    private static void steerAir(EntityBulletAngel angel, LivingEntity target) {
        Vec3 motion = angel.getDeltaMovement();
        double dx = target.getX() - angel.getX();
        double dz = target.getZ() - angel.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal <= 0.30D) {
            return;
        }
        double want = Math.min(0.85D, horizontal * 0.25D);
        angel.setDeltaMovement(dx / horizontal * want, motion.y, dz / horizontal * want);
        angel.hurtMarked = true;
    }

    /** 同女仆时机举盾：近战 8 格、远程 15 格且有视线；长矛只在后撤段举，蓄力/吃喝时不抢槽位 */
    private static void tickShield(EntityBulletAngel angel, ServerLevel server, LivingEntity target,
                                   State state, int phase) {
        boolean raising = angel.isUsingItem()
                && angel.getUseItem().getItem() instanceof net.minecraft.world.item.ShieldItem;
        if (phase == 3 || angel.isUsingItem() || !wantShield(angel, target, state, phase)) {
            if (raising) {
                angel.releaseUsingItem();
            }
            return;
        }
        if (!raising) {
            angel.setItemInHand(InteractionHand.OFF_HAND, shieldStack(server));
            angel.startUsingItem(InteractionHand.OFF_HAND);
        }
    }

    private static boolean wantShield(EntityBulletAngel angel, LivingEntity target,
                                      State state, int phase) {
        if (phase == 1) {
            return state.shieldTicks > 0;
        }
        double dist = angel.distanceTo(target);
        if (isRangedAttacker(target)) {
            return dist < 15.0D && com.maidsmart.combat.SelfPreservationBehavior.hasSight(angel, target);
        }
        return dist < 8.0D;
    }

    private static boolean isRangedAttacker(LivingEntity target) {
        if (target instanceof net.minecraft.world.entity.monster.RangedAttackMob) {
            return true;
        }
        for (ItemStack stack : new ItemStack[]{target.getMainHandItem(), target.getOffhandItem()}) {
            Item item = stack.getItem();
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
        double distSqr = angel.distanceToSqr(target.getX(), target.getY(), target.getZ());
        if (distSqr > 9.0D) {
            angel.getNavigation().moveTo(target.getX(), target.getY(), target.getZ(), 1.0D);
            return;
        }
        angel.getNavigation().stop();
        if (state.meleeCd > 0) {
            state.meleeCd--;
            return;
        }
        state.meleeCd = 20;
        angel.swing(InteractionHand.MAIN_HAND);
        meleeHit(angel, server, target, false);
    }

    /** 落地那一下：走女仆 hitOne 同一套（附魔增伤 + 重锤落差 + 击退 + 附魔后效） */
    private static boolean smash(EntityBulletAngel angel, ServerLevel server, LivingEntity target,
                                 float forcedFall) {
        angel.swing(InteractionHand.MAIN_HAND);
        if (!target.isAlive()) {
            return false;
        }
        boolean hit = meleeHit(angel, server, target, true, forcedFall);
        if (hit && MaidMaceSmashBehavior.windBurstLevel(angel.getMainHandItem()) > 0) {
            // 同女仆：风暴爆炸以她为圆心，被砸这个只留小幅击退，人留在脚下
            Vec3 tv = target.getDeltaMovement();
            double h2 = Math.sqrt(tv.x * tv.x + tv.z * tv.z);
            double h = Math.min(h2, 0.45D);
            double ky = Math.min(tv.y, 0.30D);
            if (h2 > h || tv.y > ky) {
                double k = h2 > 1.0E-4D ? h / h2 : 0.0D;
                target.setDeltaMovement(tv.x * k, ky, tv.z * k);
                target.hurtMarked = true;
            }
        }
        angel.resetFallDistance();
        return hit;
    }

    /**
     * 女仆 {@code MaidFlightCombatBehavior.hitOne} 的同一套结算（1.21.1 口径）：
     * 基础攻击力 → {@code modifyDamage}（锋利/亡灵/节肢）→（重锤落差 / 其余武器空中暴击 ×1.5）→
     * 长矛速度增伤 → 强制命中 → 附魔后效 + 击退。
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
        ItemStack weapon = angel.getMainHandItem();
        DamageSource source = angel.damageSources().mobAttack(angel);
        float damage = (float) angel.getAttributeValue(Attributes.ATTACK_DAMAGE);
        damage = net.minecraft.world.item.enchantment.EnchantmentHelper.modifyDamage(
                server, weapon, target, source, damage);
        boolean critical = false;
        float realFall = angel.fallDistance;
        if (maceSmash) {
            if (forcedFall > 0.0F) {
                angel.fallDistance = Math.max(forcedFall, angel.fallDistance);
            }
            damage += weapon.getItem().getAttackDamageBonus(target, damage, source);
            angel.fallDistance = realFall;
        } else if (isCriticalHit(angel)) {
            damage *= 1.5F;
            critical = true;
        }
        if (!maceSmash && SpearCoreCompat.isSpear(weapon)) {
            damage += SpearCoreCompat.speedDamageBonus(angel, target, weapon);
        }
        damage *= AngelTuning.damageMultiplier() * AngelTuning.meleeDamageMultiplier();
        boolean hit = target.hurt(source, damage);
        // R1558：玩家吃她的伤害要有无敌帧——只对非玩家保留「清帧重打」的必中口径
        if (!hit && !(target instanceof net.minecraft.world.entity.player.Player)
                && target.invulnerableTime > 0) {
            target.invulnerableTime = 0;
            hit = target.hurt(source, damage);
        }
        if (!hit) {
            return false;
        }
        // R1778：风爆的高度门槛交给原版谓词（doPostAttackEffects 内 wind_burst 读 fallDistance > 1.5）；
        // 这里不再按目标距离二次抑制，低于 1.5 格时原版自然不触发风爆
        net.minecraft.world.item.enchantment.EnchantmentHelper.doPostAttackEffects(
                server, target, source);
        float knockback = net.minecraft.world.item.enchantment.EnchantmentHelper.modifyKnockback(
                server, weapon, target, source, 0.0F);
        if (knockback > 0.0F) {
            double kx = Mth.sin(angel.getYRot() * ((float) Math.PI / 180.0F));
            double kz = -Mth.cos(angel.getYRot() * ((float) Math.PI / 180.0F));
            target.knockback(knockback * 0.5, kx, kz);
            angel.setDeltaMovement(angel.getDeltaMovement().multiply(0.6D, 1.0D, 0.6D));
        }
        if (maceSmash && !(target instanceof net.minecraft.world.entity.player.Player)) {
            server.levelEvent(LevelEvent.PARTICLES_SMASH_ATTACK, target.getOnPos(), 750);
            SoundEvent smashSound = angel.onGround()
                    ? (angel.fallDistance > 5.0F
                            ? SoundEvents.MACE_SMASH_GROUND_HEAVY : SoundEvents.MACE_SMASH_GROUND)
                    : SoundEvents.MACE_SMASH_AIR;
            server.playSound(null, target.getX(), target.getY(), target.getZ(), smashSound,
                    SoundSource.PLAYERS, 1.0F, 1.0F);
        } else if (critical) {
            AngelVfx.send(server, ParticleTypes.CRIT, target.getX(),
                    target.getY() + target.getBbHeight() * 0.6D, target.getZ(),
                    12, 0.3D, 0.2D, 0.3D, 0.2D);
            server.playSound(null, target.getX(), target.getY(), target.getZ(),
                    SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 1.0F, 1.0F);
        }
        return true;
    }

    /** 原版 Player.attack 的暴击条件（同女仆 isCriticalHit） */
    private static boolean isCriticalHit(EntityBulletAngel angel) {
        return angel.fallDistance > 0.0F
                && !angel.onGround()
                && !angel.onClimbable()
                && !angel.isInWater()
                && !angel.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS)
                && !angel.isPassenger()
                && !angel.isSprinting();
    }

    /** 收招期间回到 9 格外，别贴脸站着挨打 */
    private static void reposition(EntityBulletAngel angel, LivingEntity target) {
        double dx = angel.getX() - target.getX();
        double dz = angel.getZ() - target.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len >= AngelRules.SPEAR_RETREAT_DIST || len < 0.01D) {
            return;
        }
        angel.getNavigation().moveTo(target.getX() + dx / len * AngelRules.SPEAR_RETREAT_DIST,
                angel.getY(), target.getZ() + dz / len * AngelRules.SPEAR_RETREAT_DIST, 1.1D);
    }

    private static void face(EntityBulletAngel angel, LivingEntity target) {
        double dx = target.getX() - angel.getX();
        double dz = target.getZ() - angel.getZ();
        float yaw = (float) (Math.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        angel.setYRot(yaw);
        angel.yBodyRot = yaw;
        angel.getLookControl().setLookAt(target, 30.0F, 30.0F);
    }

    /** 风弹弹起的一圈风粒 + 音效（她随身带无限风弹，这一下不扣物品） */
    private static void windBurst(ServerLevel server, EntityBulletAngel angel) {
        AngelVfx.send(server, ParticleTypes.GUST, angel.getX(), angel.getY() + 0.3D,
                angel.getZ(), 24, 1.2D, 0.4D, 1.2D, 0.25D);
        server.playSound(null, angel.getX(), angel.getY(), angel.getZ(),
                SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 1.0F, 1.6F);
    }

    /** 换段即换武器：1 段长矛，2/4 段重锤，其余仍持锤；副手每段都是盾 */
    private static void equip(EntityBulletAngel angel, ServerLevel server, int phase) {
        switch (phase) {
            case 1 -> {
                angel.setItemInHand(InteractionHand.MAIN_HAND, spearStack(server));
                angel.setItemInHand(InteractionHand.OFF_HAND, shieldStack(server));
            }
            case 2, 4 -> {
                angel.setItemInHand(InteractionHand.MAIN_HAND, maceStack(server));
                angel.setItemInHand(InteractionHand.OFF_HAND, shieldStack(server));
            }
            default -> {
                angel.setItemInHand(InteractionHand.MAIN_HAND, maceStack(server));
                angel.setItemInHand(InteractionHand.OFF_HAND, shieldStack(server));
            }
        }
    }

    /** 长矛优先取长矛核心注册表里最强的一把，没装就退原版三叉戟 */
    private static ItemStack spearStack(ServerLevel server) {
        ItemStack spear = SpearCoreCompat.iconStack();
        if (!spear.isEmpty()) {
            return enchanted(spear.copy(), server);
        }
        return enchanted(stackOf("minecraft", "trident"), server);
    }

    private static ItemStack maceStack(ServerLevel server) {
        ItemStack mace = stackOf("minecraft", "mace");
        return enchanted(mace.isEmpty() ? stackOf("minecraft", "netherite_axe") : mace, server);
    }

    /** 每个阶段副手都带盾（R2106：换成守望之盾·萨赫利尔，满附魔：耐久/经验修补/荆棘） */
    private static ItemStack shieldStack(ServerLevel server) {
        ItemStack shield = stackOf("maid_smart", "angel_shield");
        if (shield.isEmpty()) {
            shield = stackOf("minecraft", "shield");
        }
        return enchanted(shield, server);
    }

    /** 满附魔表：按注册名取，哪个版本有就加哪个（没有的自动跳过） */
    private static final String[][] MAX_ENCHANTS = {
            {"sharpness", "5"}, {"smite", "5"}, {"bane_of_arthropods", "5"},
            {"looting", "3"}, {"fire_aspect", "2"}, {"knockback", "2"},
            {"sweeping_edge", "3"}, {"unbreaking", "3"}, {"mending", "1"},
            {"density", "5"}, {"breach", "4"}, {"wind_burst", "3"},
            {"impaling", "5"}, {"loyalty", "3"}, {"channeling", "1"}, {"piercing", "4"},
            {"thorns", "3"}};

    /** 1.21.1 的附魔是数据驱动的，只能从世界的注册表里取 */
    private static ItemStack enchanted(ItemStack stack, ServerLevel server) {
        if (stack.isEmpty() || server == null) {
            return stack;
        }
        var registry = server.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
        for (String[] entry : MAX_ENCHANTS) {
            var holder = registry.getHolder(ResourceKey.create(Registries.ENCHANTMENT,
                    ResourceLocation.fromNamespaceAndPath("minecraft", entry[0])));
            if (holder.isEmpty()) {
                holder = registry.getHolder(ResourceKey.create(Registries.ENCHANTMENT,
                        ResourceLocation.fromNamespaceAndPath("trials", entry[0])));
            }
            holder.ifPresent(enchantment -> stack.enchant(enchantment, Integer.parseInt(entry[1])));
        }
        return stack;
    }

    private static ItemStack stackOf(String namespace, String path) {
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(namespace, path));
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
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
                    + " t=" + state.airTicks + " y=" + fmt(angel.getY())
                    + " dist=" + fmt(Math.sqrt(angel.distanceToSqr(target.getX(),
                    target.getY(), target.getZ())))
                    + " spd=" + fmt(angel.getDeltaMovement().length())
                    + " glide=" + isGliding(angel)
                    + " use=" + angel.isUsingItem()
                    + " 蓄力=" + SpearCoreCompat.isCharging(angel)
                    + " 目标血=" + fmt(target.getHealth()));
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

    private static void airTakeoff(EntityBulletAngel angel, ServerLevel server,
                                   LivingEntity target, State state) {
        if (state.airTicks == AngelRules.AIR_TAKEOFF_DELAY) {
            face(angel, target);
            angel.setXRot(-55.0F);
            setGliding(angel, true);
            airPush(state, 1.0D, true);
            com.maidsmart.tool.PromaidLog.log("空袭探针", "点火起飞 glide=" + isGliding(angel));
        }
        if (state.airTicks <= AngelRules.AIR_TAKEOFF_DELAY) {
            return;
        }
        state.airPeak = Math.max(state.airPeak, angel.getDeltaMovement().length());
        setGliding(angel, true);
        if ((!angel.onGround() && state.airPeak >= AngelRules.AIR_MIN_PHANTOM_SPEED)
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
        var rnd = angel.getRandom();
        state.airRadius = AngelRules.AIR_RADIUS_MIN + rnd.nextFloat() * AngelRules.AIR_RADIUS_SPAN;
        state.airHeight = AngelRules.AIR_HEIGHT_BASE + rnd.nextFloat() * AngelRules.AIR_HEIGHT_SPAN;
        state.airClockwise = rnd.nextBoolean() ? 1.0D : -1.0D;
        state.airAngle = rnd.nextFloat() * Math.PI * 2.0D;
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
                + target.getRandom().nextInt((int) AngelRules.AIR_ANCHOR_SPAN));
        state.airAnchorX = target.getX();
        state.airAnchorZ = target.getZ();
        state.airAnchorY = Math.max(server.getSeaLevel() + 1.0D, target.getY() + up);
    }

    private static void selectNextAirPoint(State state) {
        state.airAngle += state.airClockwise * Math.toRadians(15.0D);
        state.airMoveX = state.airAnchorX + state.airRadius * Math.cos(state.airAngle);
        state.airMoveY = state.airAnchorY + AngelRules.AIR_HEIGHT_BASE + state.airHeight;
        state.airMoveZ = state.airAnchorZ + state.airRadius * Math.sin(state.airAngle);
    }

    private static void airCircle(EntityBulletAngel angel, ServerLevel server,
                                  LivingEntity target, State state) {
        if (angel.distanceToSqr(target.getX(), target.getY(), target.getZ())
                > AngelRules.AIR_ABORT_DIST * AngelRules.AIR_ABORT_DIST) {
            refreshAirAnchor(server, target, state);
            state.airTicks = 0;
            state.airSweepTicks = AngelRules.AIR_FIRST_SWEEP_TICKS;
            return;
        }
        var rnd = angel.getRandom();
        if (rnd.nextInt(AngelRules.AIR_HEIGHT_TICKS) == 0) {
            state.airHeight = AngelRules.AIR_HEIGHT_BASE
                    + rnd.nextFloat() * AngelRules.AIR_HEIGHT_SPAN;
        }
        if (rnd.nextInt(AngelRules.AIR_RADIUS_TICKS) == 0) {
            state.airRadius += 1.0D;
            if (state.airRadius > AngelRules.AIR_RADIUS_MIN + AngelRules.AIR_RADIUS_SPAN) {
                state.airRadius = AngelRules.AIR_RADIUS_MIN;
                state.airClockwise = -state.airClockwise;
            }
        }
        if (rnd.nextInt(AngelRules.AIR_ANGLE_TICKS) == 0) {
            state.airAngle = rnd.nextFloat() * Math.PI * 2.0D;
            selectNextAirPoint(state);
        }
        double ddx = state.airMoveX - angel.getX();
        double ddy = state.airMoveY - angel.getY();
        double ddz = state.airMoveZ - angel.getZ();
        if (ddx * ddx + ddy * ddy + ddz * ddz < 4.0D) {
            selectNextAirPoint(state);
        }
        if (state.airMoveY < angel.getY() - 1.0D && solidAt(server, angel, -1.0D)) {
            state.airHeight = Math.max(1.0D, state.airHeight);
            selectNextAirPoint(state);
        }
        if (state.airMoveY > angel.getY() + 1.0D && solidAt(server, angel, 2.0D)) {
            state.airHeight = Math.min(-1.0D, state.airHeight);
            selectNextAirPoint(state);
        }
        airPhantomFly(angel, state.airMoveX, state.airMoveY, state.airMoveZ, state.airSpeed);
        boolean highEnough = angel.getY() >= target.getY() + AngelRules.AIR_MIN_SWEEP_CLIMB;
        if (!highEnough && state.airTicks < AngelRules.AIR_CLIMB_TIMEOUT_TICKS) {
            return;
        }
        if (--state.airSweepTicks > 0) {
            return;
        }
        enterAirSwoop(angel, target, state);
    }

    private static boolean solidAt(ServerLevel server, EntityBulletAngel angel, double dy) {
        return !server.getBlockState(BlockPos.containing(angel.getX(), angel.getY() + dy,
                angel.getZ())).isAir();
    }

    private static void enterAirSwoop(EntityBulletAngel angel, LivingEntity target, State state) {
        state.airPhase = 2;
        state.airTicks = 0;
        state.airSwoopTicks = 0;
        state.boosted = false;
        boolean charging = SpearCoreCompat.claimCharge(angel);
        com.maidsmart.tool.PromaidLog.log("空袭探针", "环绕结束 → 俯冲 dist="
                + fmt(Math.sqrt(angel.distanceToSqr(target.getX(), target.getY(),
                target.getZ()))) + " 架矛=" + charging);
    }

    private static void airSwoop(EntityBulletAngel angel, ServerLevel server,
                                 LivingEntity target, State state) {
        state.airSwoopTicks++;
        boolean window = SpearCoreCompat.openDamageWindow(angel);
        double tx = target.getX();
        double ty = target.getY(0.5D);
        double tz = target.getZ();
        double dist = Math.sqrt(angel.distanceToSqr(tx, ty, tz));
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
        if (angel.onGround()) {
            abortAirDive(angel, server, target, state, "俯冲触地未命中");
            return;
        }
        if (angel.horizontalCollision || angel.hurtTime > 0) {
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
        return target.getBoundingBox().inflate(AngelRules.AIR_HIT_INFLATE)
                .intersects(angel.getBoundingBox().inflate(AngelRules.AIR_HIT_INFLATE));
    }

    private static boolean airPathHit(EntityBulletAngel angel, ServerLevel server,
                                      LivingEntity target, State state) {
        if (state.airHasPrev
                && new net.minecraft.world.phys.AABB(
                new Vec3(state.airPrevX, state.airPrevY, state.airPrevZ),
                new Vec3(angel.getX(), angel.getY() + angel.getBbHeight(), angel.getZ()))
                .inflate(AngelRules.AIR_PATH_INFLATE).intersects(target.getBoundingBox())) {
            airLanceHit(angel, server, target, state, "路径扫掠");
            return true;
        }
        state.airPrevX = angel.getX();
        state.airPrevY = angel.getY();
        state.airPrevZ = angel.getZ();
        state.airHasPrev = true;
        return false;
    }

    private static void airLanceHit(EntityBulletAngel angel, ServerLevel server,
                                    LivingEntity target, State state, String source) {
        float before = target.getHealth();
        angel.swing(InteractionHand.MAIN_HAND);
        boolean hit = meleeHit(angel, server, target, false);
        com.maidsmart.tool.PromaidLog.log("空袭命中", "来源=" + source
                + " 命中=" + hit + " 伤害=" + fmt(before - target.getHealth())
                + " 目标血=" + fmt(target.getHealth())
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
        if (angel.onGround() || state.airTicks >= AngelRules.AIR_POST_TICKS) {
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
        double dx = px - angel.getX();
        double dy = py - angel.getY();
        double dz = pz - angel.getZ();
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
        float curYaw = angel.getYRot() + 90.0F;
        float delta = Mth.wrapDegrees(Mth.wrapDegrees(targetYaw) - Mth.wrapDegrees(curYaw));
        delta = Math.max(-4.0F, Math.min(4.0F, delta));
        float newYaw = curYaw + delta - 90.0F;
        float phantomPitch = (float) -Math.toDegrees(Math.atan2(-dy, distH));
        angel.setYRot(newYaw);
        angel.setXRot(-phantomPitch);
        angel.yBodyRot = newYaw;
        double yawRad = Math.toRadians(newYaw + 90.0F);
        double sinPitch = Math.sin(Math.toRadians(phantomPitch));
        double vx = speed * Math.cos(yawRad) * Math.abs(dx / dist3);
        double vz = speed * Math.sin(yawRad) * Math.abs(dz / dist3);
        double vy = speed * sinPitch * Math.abs(dy / dist3);
        Vec3 cur = angel.getDeltaMovement();
        angel.setDeltaMovement(
                cur.x + (vx - cur.x) * 0.2D,
                cur.y + (vy - cur.y) * 0.2D,
                cur.z + (vz - cur.z) * 0.2D);
        angel.hurtMarked = true;
    }

    private static void airSteer(EntityBulletAngel angel, double px, double py, double pz,
                                 double speed, double k) {
        double dx = px - angel.getX();
        double dy = py - (angel.getY() + angel.getBbHeight() * 0.5D);
        double dz = pz - angel.getZ();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist <= 1.0E-4D) {
            return;
        }
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = horiz <= 1.0E-4D
                ? (dy > 0.0D ? -90.0F : 90.0F)
                : (float) (-Math.toDegrees(Math.atan2(dy, horiz)));
        angel.setYRot(yaw);
        angel.setXRot(pitch);
        angel.yBodyRot = yaw;
        Vec3 cur = angel.getDeltaMovement();
        double vx = dx / dist * speed;
        double vy = dy / dist * speed;
        double vz = dz / dist * speed;
        angel.setDeltaMovement(
                cur.x + (vx - cur.x) * k,
                cur.y + (vy - cur.y) * k,
                cur.z + (vz - cur.z) * k);
        angel.hurtMarked = true;
    }

    private static void airLevelOut(EntityBulletAngel angel) {
        Vec3 dm = angel.getDeltaMovement();
        double h = Math.sqrt(dm.x * dm.x + dm.z * dm.z);
        float yaw = h > 0.03D
                ? (float) Math.toDegrees(Math.atan2(dm.z, dm.x)) - 90.0F
                : angel.getYRot();
        angel.setYRot(yaw);
        angel.setXRot(0.0F);
        angel.yBodyRot = yaw;
    }

    /* ---------------- 虚拟鞘翅 / 隐形烟花 ---------------- */

    private static void equipElytra(EntityBulletAngel angel) {
        ItemStack elytra = stackOf("minecraft", "elytra");
        ELYTRAS.put(angel.getUUID(), elytra);
        angel.setItemSlot(EquipmentSlot.CHEST, elytra);
    }

    private static void keepElytra(EntityBulletAngel angel) {
        ItemStack elytra = ELYTRAS.get(angel.getUUID());
        if (elytra != null) {
            elytra.setDamageValue(0);
        }
    }

    private static void dropElytra(EntityBulletAngel angel) {
        ELYTRAS.remove(angel.getUUID());
        angel.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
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
        Vec3 look = angel.getLookAngle();
        Vec3 v = angel.getDeltaMovement();
        double add = 0.85D * state.fireScale;
        angel.setDeltaMovement(
                v.x * 0.5D + look.x * add,
                v.y * 0.5D + look.y * add,
                v.z * 0.5D + look.z * add);
        angel.hurtMarked = true;
    }

    // ---------------------------------------------- 落地水（照 WaterClutchBehavior）

    /**
     * 同女仆落地水：有水桶（天使无限）+ 坠落 ≥4 格 + 未落地 + 正在下坠 + 本次坠落没放过，
     * 就在「下探 6 格找到的落点上方」提前铺水，落点+脚格最多两格；保持 5 拍后收回。
     * 空袭档不看落差（滑翔把 fallDistance 钳在 ~1），只看「未落地 + 下坠 + 脚下 1~2 格有地」，
     * 并在不再下坠时立刻收水（水会打断滑翔）。
     */
    public static void tickWaterClutch(EntityBulletAngel angel, ServerLevel server) {
        State state = state(angel);
        long now = server.getGameTime();
        if (!state.waterPositions.isEmpty()) {
            if (now - state.waterTick >= AngelRules.WATER_CLUTCH_TICKS) {
                recoverWater(server, state);
            }
            return;
        }
        if (angel.onGround()) {
            state.clutchedThisFall = false;
        }
        if (angel.isReviving() || angel.isInWater() || state.stage == 1) {
            return; // 跃起中让位，保住 fallDistance 给猛击
        }
        Vec3 motion = angel.getDeltaMovement();
        if (state.clutchedThisFall || now < state.clutchCd || motion.y >= 0.0D) {
            return;
        }
        if (angel.getPhase().index() == 3) {
            if (angel.onGround() || !isNearGround(server, angel)) {
                return;
            }
            BlockPos airLand = findLandingPos(server, angel);
            if (airLand != null) {
                placeWater(server, angel, state, airLand);
            }
            return;
        }
        if (angel.fallDistance < AngelRules.WATER_CLUTCH_FALL || angel.onGround()) {
            return;
        }
        BlockPos land = findLandingPos(server, angel);
        if (land != null) {
            placeWater(server, angel, state, land);
        }
    }

    /** 同女仆 findLandingPos：脚下向下扫 6 格，第一个实心方块的上方格就是落点 */
    private static BlockPos findLandingPos(ServerLevel server, EntityBulletAngel angel) {
        BlockState water = blockState("water");
        BlockPos feet = angel.blockPosition();
        int scan = Math.min(AngelRules.WATER_CLUTCH_SCAN, 7);
        for (int d = 1; d <= scan; d++) {
            BlockPos check = feet.below(d);
            BlockState state = server.getBlockState(check);
            if (state.isAir()) {
                continue;
            }
            if (water != null && state.getBlock() == water.getBlock()) {
                return null; // 已经在水里
            }
            BlockPos above = check.above();
            return server.getBlockState(above).isAir() ? above : null;
        }
        return null;
    }

    /** 同女仆 placeFluid：落点一格 + 脚格（距落点 ≤2 格且是空气才补） */
    private static void placeWater(ServerLevel server, EntityBulletAngel angel, State state,
                                   BlockPos pos) {
        BlockState water = blockState("water");
        if (water == null) {
            return;
        }
        state.clutchedThisFall = true;
        state.clutchCd = server.getGameTime() + AngelRules.WATER_CLUTCH_CD;
        state.waterPositions.clear();
        server.setBlock(pos, water, 3);
        state.waterPositions.add(pos.immutable());
        BlockPos feet = angel.blockPosition();
        if (!feet.equals(pos) && server.getBlockState(feet).isAir()
                && angel.getY() - pos.getY() <= 2.0D) {
            server.setBlock(feet, water, 3);
            state.waterPositions.add(feet.immutable());
        }
        state.waterTick = server.getGameTime();
    }

    /** 同女仆 recoverFluid：只收回仍是水的格子；收完允许下一次坠落再放 */
    private static void recoverWater(ServerLevel server, State state) {
        BlockState water = blockState("water");
        BlockState air = blockState("air");
        if (water != null && air != null) {
            for (BlockPos p : state.waterPositions) {
                if (server.getBlockState(p).getBlock() == water.getBlock()) {
                    server.setBlock(p, air, 3);
                }
            }
        }
        state.waterPositions.clear();
        state.clutchedThisFall = false;
    }

    private static BlockState blockState(String path) {
        Block block = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("minecraft", path));
        return block == null ? null : block.defaultBlockState();
    }

    // ---------------------------------------------------------------- 生命周期

    private static State state(EntityBulletAngel angel) {
        State state = STATES.get(angel.getUUID());
        if (state == null) {
            state = new State();
            STATES.put(angel.getUUID(), state);
        }
        return state;
    }

    /** 收手 / 退场：丢掉手里的虚拟武器，清掉链路状态 */
    public static void standDown(EntityBulletAngel angel) {
        // R1511：先清浮游炮——HaloGuns.clear 要从 HALO 取 state 才能 discard 展示实体；
        // 旧顺序先 removeState 把表项删了，六把枪就永远留在世界里。
        if (angel.level() instanceof ServerLevel server) {
            HaloGuns.clear(angel, server);
        }
        removeState(angel.getUUID());
        angel.setNoGravity(false);
        setGliding(angel, false);
        dropElytra(angel);
        angel.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        angel.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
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
        HaloGuns.HaloState state = HALO.get(angel.getUUID());
        return state != null && state.displays.contains(id);
    }

    /** 服务端停止时清空整表 */
    public static void clearAll() {
        STATES.clear();
        HALO.clear();
        HaloGuns.OD_QUEUE.clear();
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

    /** R2076：过载实弹强化倍率（AngelRules 的 TACZ Pre 监听读取）。 */
    public static float overdriveBulletMultiplier() {
        return HaloGuns.OVERDRIVE_BULLET_MULT;
    }

    /** R2076：过载实弹附加伤害（按强化后的单发基础伤害折算，带单发上限）。 */
    public static float overdriveBulletBonus(float boostedBase) {
        return HaloGuns.overdriveBulletBonus(boostedBase);
    }

    /** R2076：浮游炮实弹过载命中——附加伤害入队，由逐拍队列可靠补发。 */
    public static void queueFunnelOverdriveBonus(EntityBulletAngel angel, ServerLevel server,
                                                 LivingEntity target, float amount) {
        HaloGuns.queueOverdriveBonus(angel, server, target, amount);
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
        /** R1645e：这把枪一次击发的弹丸数。 */
        private static java.lang.reflect.Method getBulletAmount;
        /** R1647：枪自己的射速（GunData.getRoundsPerMinute）——决定浮游炮击发间隔。 */
        private static java.lang.reflect.Method getRpm;
        /** R2076：枪架通过公开 IGunOperator API 开火（与女仆枪械 API 同一套调用）。 */
        private static java.lang.reflect.Method opFrom;
        private static java.lang.reflect.Method opSetCache;
        private static java.lang.reflect.Method opInitial;
        private static java.lang.reflect.Method opAim;
        private static java.lang.reflect.Method opShoot;
        private static java.lang.reflect.Method opDraw;
        private static java.lang.reflect.Method opBolt;
        private static java.lang.reflect.Method opGetSynAim;
        private static java.lang.reflect.Method opGetSynBolting;
        private static java.lang.reflect.Method getAmmoAmount;
        private static java.lang.reflect.Method getFireModeSet;
        /** R1645/R2076：枪自己的附件缓存（公开构造+eval），初始化枪架时交给 updateCacheProperty。 */
        private static java.lang.reflect.Constructor<?> cacheCtor;
        private static java.lang.reflect.Method cacheEval;
        private static java.lang.reflect.Method igunOrNull;
        private static java.lang.reflect.Method allowAttachment;
        private static java.lang.reflect.Method installAttachment;
        /** R1509：1.21.1 的 枪械外模（1.1.8）installAttachment 多一个 HolderLookup.Provider。 */
        private static boolean installNeedsProvider;
        private static java.lang.reflect.Method iattOrNull;
        private static java.lang.reflect.Method setAttachmentId;

        /** R1632：缺 枪械外模 时的替代炮种——弓用拉弓、弩用装填，各按自己的间隔射箭。 */
        private static final int KIND_GUN = 0;
        private static final int KIND_BOW = 1;
        private static final int KIND_CROSSBOW = 2;

        private static final class HaloGun {
            final String id;
            final int slot;
            /** R2076：与枪架主手同一份 ItemStack（含枪架标记与完整弹药/开火模式 NBT）。 */
            ItemStack stack;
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
            /** R2076：实弹管线日志只记一次。 */
            boolean realShotLogged;
            boolean realFailLogged;
            boolean realBoltLogged;
            boolean realAmmoLogged;
            boolean realDrawLogged;
            /** R2076：枪自身弹匣上限与开火模式（取自 GunData）。 */
            int maxAmmo = 30;
            String fireMode = "AUTO";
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
            /** R2076：过载进场/退场闪光边沿。 */
            boolean odVisualOn;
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
                getAmmoAmount = gunDataCls.getMethod("getAmmoAmount");
                getFireModeSet = gunDataCls.getMethod("getFireModeSet");
                // R2076：枪架以公开 IGunOperator API（initialData/aim/shoot/draw/bolt）驱动，
                // 不再读写 TACZ 内部 ShooterDataHolder 字段。
                try {
                    Class<?> opCls = Class.forName("com.tacz.guns.api.entity.IGunOperator");
                    Class<?> cacheCls = Class.forName(
                            "com.tacz.guns.resource.modifier.AttachmentCacheProperty");
                    opFrom = opCls.getMethod("fromLivingEntity", LivingEntity.class);
                    opSetCache = opCls.getMethod("updateCacheProperty", cacheCls);
                    cacheCtor = cacheCls.getConstructor();
                    cacheEval = cacheCls.getMethod("eval", ItemStack.class, gunDataCls);
                    opInitial = opCls.getMethod("initialData");
                    opAim = opCls.getMethod("aim", boolean.class);
                    opShoot = opCls.getMethod("shoot",
                            java.util.function.Supplier.class, java.util.function.Supplier.class);
                    opDraw = opCls.getMethod("draw", java.util.function.Supplier.class);
                    opBolt = opCls.getMethod("bolt");
                    opGetSynAim = opCls.getMethod("getSynAimingProgress");
                    opGetSynBolting = opCls.getMethod("getSynIsBolting");
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.cacheApi", ignored);
                }
                Class<?> igunCls = Class.forName("com.tacz.guns.api.item.IGun");
                igunOrNull = igunCls.getMethod("getIGunOrNull", ItemStack.class);
                // R1645：子弹实体的展示 id 必须走枪自己的（皮肤/展示包），不能拿 GunId 顶。
                try {
                    getDisplayId = igunCls.getMethod("getGunDisplayId", ItemStack.class);
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.displayId", ignored);
                }
                allowAttachment = igunCls.getMethod("allowAttachment", ItemStack.class, ItemStack.class);
                // R1509：枪械外模 1.21.1（1.1.8）的签名是 installAttachment(HolderLookup.Provider,
                // 枪, 挂件)——旧代码按 1.20.1 的两参取方法，整条 ensure 失败，浮游炮一把都建不出来。
                // 挂件只影响外观：取不到就跳过安装，别拖垮 ensure。
                try {
                    installAttachment = igunCls.getMethod("installAttachment",
                            net.minecraft.core.HolderLookup.Provider.class,
                            ItemStack.class, ItemStack.class);
                    installNeedsProvider = true;
                } catch (Throwable noInstall) {
                    installAttachment = null;
                    com.maidsmart.tool.PromaidLog.log("浮游炮",
                            "挂件安装接口不可用（跳过挂件，枪照常上场）：" + noInstall);
                    com.maidsmart.diag.Diag.swallow(
                            "AngelArsenal.HaloGuns.install", noInstall);
                }
                Class<?> iattCls = Class.forName("com.tacz.guns.api.item.IAttachment");
                iattOrNull = iattCls.getMethod("getIAttachmentOrNull", ItemStack.class);
                setAttachmentId = iattCls.getMethod("setAttachmentId", ItemStack.class,
                        ResourceLocation.class);
                gunItem = BuiltInRegistries.ITEM.get(
                        ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun"));
                attachmentItem = BuiltInRegistries.ITEM.get(
                        ResourceLocation.fromNamespaceAndPath("tacz", "attachment"));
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
            boolean tacz = ensure();
            if (AngelRules.duelProtectionFor(angel)) {
                clear(angel, server);
                return;
            }
            int round = AngelRules.haloRoundPhase(angel);
            if (round < AngelRules.HALO_PHASE
                    || angel.isDying() || angel.isFarewell() || angel.isIntro()) {
                clear(angel, server);
                return;
            }
            UUID id = angel.getUUID();
            HaloState state = HALO.get(id);
            if (state == null) {
                state = new HaloState();
                HALO.put(id, state);
            }
            boolean bowMode = !tacz;
            if (state.round != round || state.bowMode != bowMode
                    || state.displays.size() != state.guns.size()
                    || broken(server, state)
                    || (state.guns.isEmpty() && server.getGameTime() >= state.retryAt)) {
                if (bowMode) {
                    rebuildBows(angel, server, state, round);
                } else {
                    rebuild(angel, server, state, round);
                }
            }
            position(server, angel, state);
            if (angel.isReviving()) {
                return;
            }
            LivingEntity target = angel.getTarget();
            long now = server.getGameTime();
            if (target == null || !target.isAlive()) {
                processOverdriveQueue(angel, server, now);
                return;
            }
            if (angel.isWet()) {
                return;
            }
            if (angel.isStunned()) {
                return;
            }
            if (angel.duelAttackPaused()) {
                return;
            }
            if (state.bowMode) {
                tickBows(angel, server, target, state, now);
                return;
            }
            boolean od = angel.isOverdrive();
            if (od != state.odVisualOn) {
                state.odVisualOn = od;
                if (od) {
                    for (int i = 0; i < state.displays.size(); i++) {
                        net.minecraft.world.entity.decoration.ArmorStand mount =
                                display(server, state, i);
                        if (mount != null) {
                            AngelVfx.send(server, OVERDRIVE_FLASH, mount.getX(),
                                    mount.getEyeY() - 0.1D, mount.getZ(), 14,
                                    0.14D, 0.14D, 0.14D, 0.45D);
                        }
                    }
                }
            }
            if (od && now % 100L == 0L) {
                for (int i = 0; i < state.displays.size(); i++) {
                    net.minecraft.world.entity.decoration.ArmorStand item =
                            display(server, state, i);
                    if (item != null) {
                        AngelVfx.send(server, OVERDRIVE_FLASH, item.getX(),
                                item.getY(), item.getZ(), 10,
                                0.12D, 0.12D, 0.12D, 0.35D);
                    }
                }
            }
            processOverdriveQueue(angel, server, now);
            tickGuns(angel, server, target, state, od);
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
            Entity entity = server.getEntity(state.displays.get(slot));
            if (entity instanceof net.minecraft.world.entity.decoration.ArmorStand stand
                    && stand.isAlive() && !stand.isRemoved()) {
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
                if (!(EntityType.ARMOR_STAND.create(server)
                        instanceof net.minecraft.world.entity.decoration.ArmorStand stand)) {
                    return null;
                }
                CompoundTag tag = new CompoundTag();
                tag.putBoolean("NoGravity", true);
                tag.putBoolean("Invulnerable", true);
                tag.putBoolean("Invisible", true);
                tag.putBoolean("Silent", true);
                tag.putBoolean("PersistenceRequired", true);
                tag.putBoolean("Marker", true);
                tag.putBoolean("ShowArms", true);
                // R1648：无底板 + 显式 Invisible——避免客户端偶发渲染出骨架。
                tag.putBoolean("NoBasePlate", true);
                stand.load(tag);
                stand.setSilent(true);
                stand.setInvisible(true);
                stand.moveTo(angel.getX(), angel.getY() + 1.15D, angel.getZ());
                CompoundTag data = ((Entity) stand).getPersistentData();
                data.putBoolean("PromaidAngelFunnel", true);
                data.putUUID("PromaidAngelFunnelOwner", angel.getUUID());
                data.putInt("PromaidAngelFunnelSlot", slot);
                // R1645f：枪架打出的伤害要归因回天使（切磋限伤 / 星之魔女白名单）
                data.putBoolean("PromaidAngelFunnelShooter", true);
                if (!server.addFreshEntity(stand)) {
                    stand.discard();
                    return null;
                }
                // R2076：枪架主手与 HaloGun.stack 共用同一份 ItemStack，装备后走公开 API 初始化射手。
                stand.setItemSlot(EquipmentSlot.MAINHAND, funnelShown(angel, gun.stack));
                if (gun.kind == KIND_GUN) {
                    ItemStack held = stand.getMainHandItem();
                    if (held != null && !held.isEmpty()) {
                        gun.stack = held;
                    }
                    initShooter(stand, gun);
                }
                com.maidsmart.tool.PromaidLog.log("浮游炮",
                        (gun.kind == KIND_GUN ? "枪架生成 slot=" : "弓架生成 slot=") + slot
                                + " 枪=" + gun.id + " uuid=" + stand.getUUID());
                return stand.getUUID();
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
            state.retryAt = server.getGameTime() + 40L;
            state.spawnTick = server.getGameTime();
            state.gunNext = new long[FUNNEL_COUNT];
            String[] gunIds = AngelRules.haloGuns(angel.getUUID(), round);
            for (int slot = 0; slot < gunIds.length && slot < FUNNEL_COUNT; slot++) {
                HaloGun gun = build(gunIds[slot], slot, server);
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
                    angel.getX(), angel.getY(), angel.getZ()) + ")");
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
            state.retryAt = server.getGameTime() + 40L;
            state.spawnTick = server.getGameTime();
            java.util.List<ItemStack> found = rangedCandidates(angel);
            for (int slot = 0; slot < FUNNEL_COUNT; slot++) {
                ItemStack stack = found.isEmpty()
                        ? defaultRanged(server) : found.get(slot % found.size()).copy();
                int kind = stack.getItem() instanceof net.minecraft.world.item.CrossbowItem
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
            pool.add(angel.getItemInHand(InteractionHand.MAIN_HAND));
            pool.add(angel.getItemInHand(InteractionHand.OFF_HAND));
            var bag = angel.getMaidInv();
            for (int i = 0; i < bag.getSlots(); i++) {
                pool.add(bag.getStackInSlot(i));
            }
            for (ItemStack s : pool) {
                if (s.isEmpty() || !(s.getItem() instanceof net.minecraft.world.item.BowItem
                        || s.getItem() instanceof net.minecraft.world.item.CrossbowItem)) {
                    continue;
                }
                if (seen.add(s.getItem().toString()) && out.size() < FUNNEL_COUNT) {
                    out.add(s.copy());
                }
            }
            return out;
        }

        /** 一件弓弩都没有时的兜底：附魔弓（纯展示 + 射箭，不占她的真实物品）。 */
        private static ItemStack defaultRanged(ServerLevel server) {
            ItemStack bow = new ItemStack(net.minecraft.world.item.Items.BOW);
            return enchanted(bow, server);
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
                            archer.setItemSlot(EquipmentSlot.MAINHAND,
                                    funnelShown(angel, drawStack(gun)));
                        } else {
                            archer.startUsingItem(InteractionHand.MAIN_HAND);
                        }
                    }
                    continue;
                }
                if (now < state.drawEnd[i]) {
                    continue;
                }
                state.drawEnd[i] = 0L;
                state.shotNext[i] = now + (crossbow ? 14L : 22L);
                archer.releaseUsingItem();
                if (crossbow) {
                    archer.setItemSlot(EquipmentSlot.MAINHAND, funnelShown(angel, gun.stack));
                }
                shootArrow(angel, server, archer, gun, target);
            }
        }

        /** 拉弓/上膛那一刻的展示物品：弩带一支上膛箭（原版 charged 模型），弓原样。 */
        private static ItemStack drawStack(HaloGun gun) {
            if (gun.kind != KIND_CROSSBOW) {
                return gun.stack;
            }
            ItemStack drawn = gun.stack.copy();
            drawn.set(DataComponents.CHARGED_PROJECTILES,
                    net.minecraft.world.item.component.ChargedProjectiles.of(
                            new ItemStack(net.minecraft.world.item.Items.ARROW)));
            return drawn;
        }

        /** R1632：浮游炮射箭——弹体按原版弓弩口径，不过载、也不消耗背包里的箭。 */
        private static void shootArrow(EntityBulletAngel angel, ServerLevel server,
                                       net.minecraft.world.entity.decoration.ArmorStand archer,
                                       HaloGun gun, LivingEntity target) {
            try {
                ItemStack ammo = new ItemStack(net.minecraft.world.item.Items.ARROW);
                if (!(ammo.getItem() instanceof net.minecraft.world.item.ArrowItem arrowItem)) {
                    return;
                }
                boolean customBow = com.maidsmart.angel.AngelAddonSupport.isCustomAngelBow(gun.stack);
                double mx;
                double my;
                double mz;
                if (customBow) {
                    // R2056：专武弓从弓/手定位出膛，而不是固定在高处的架子中心
                    net.minecraft.world.phys.Vec3 origin =
                            com.maidsmart.combat.AngelBowItem.bowOrigin(archer);
                    mx = origin.x;
                    my = origin.y;
                    mz = origin.z;
                } else {
                    mx = archer.getX();
                    my = archer.getY() + 1.45D;
                    mz = archer.getZ();
                }
                double dx = target.getX() - mx;
                double dy = target.getY() + target.getEyeHeight() * 0.6D - my;
                double dz = target.getZ() - mz;
                double horiz = Math.sqrt(dx * dx + dz * dz);
                net.minecraft.world.entity.projectile.AbstractArrow arrow = customBow
                        ? com.maidsmart.angel.AngelArrowEntity.spawn(server, angel, ammo, gun.stack)
                        : arrowItem.createArrow(server, ammo, angel, gun.stack);
                arrow.setPos(mx, my, mz);
                arrow.setBaseDamage(4.0D);
                arrow.setCritArrow(true);
                arrow.pickup =
                        net.minecraft.world.entity.projectile.AbstractArrow.Pickup.DISALLOWED;
                arrow.shoot(dx, dy + horiz * 0.05D, dz,
                        customBow ? 2.6F * com.maidsmart.combat.AngelBowItem.ARROW_SPEED_MULTIPLIER : 2.6F,
                        0.6F);
                if (customBow && arrow instanceof com.maidsmart.angel.AngelArrowEntity customArrow) {
                    customArrow.setHoming(true);
                }
                server.addFreshEntity(arrow);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.shootArrow", t);
            }
        }

        /** R1632：展示物品统一带描边标记（ItemDisplay 只同步物品，persistentData 不下发）。 */
        private static ItemStack funnelShown(EntityBulletAngel angel, ItemStack base) {
            ItemStack shown = base.copy();
            CompoundTag mark = shown.getOrDefault(DataComponents.CUSTOM_DATA,
                    CustomData.EMPTY).copyTag();
            mark.putBoolean("PromaidAngelFunnel", true);
            mark.putInt("PromaidAngelFunnelOwnerId", angel.getId());
            shown.set(DataComponents.CUSTOM_DATA, CustomData.of(mark));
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
            long now = server.getGameTime();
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
            double yaw = Math.toRadians(angel.getYRot());
            double fwdX = -Math.sin(yaw);
            double fwdZ = Math.cos(yaw);
            double rightX = Math.cos(yaw);
            double rightZ = Math.sin(yaw);
            double cx = angel.getX() - fwdX * RING_BACK;
            double cz = angel.getZ() - fwdZ * RING_BACK;
            double cy = angel.getY() + RING_Y;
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
                double sx = angel.getX() - fwdX * 0.35D + rightX * radial * 0.12D;
                double sz = angel.getZ() - fwdZ * 0.35D + rightZ * radial * 0.12D;
                double sy = angel.getY() + 1.55D + up * 0.12D;
                double px = sx + (tx - sx) * fly;
                double py = sy + (ty - sy) * fly;
                double pz = sz + (tz - sz) * fly;
                // R1645f：枪位与弓位统一是隐形 ArmorStand 机架——都朝目标举臂。
                // 枪架手里握的就是这把枪，开火时由它自己走 TACZ 的射手管线。
                net.minecraft.world.entity.decoration.ArmorStand mount =
                        (net.minecraft.world.entity.decoration.ArmorStand) holder;
                mount.setPos(px, py, pz);
                mount.setDeltaMovement(Vec3.ZERO);
                LivingEntity t = angel.getTarget();
                float yawDeg = angel.getYRot();
                float pitchDeg = 0.0F;
                if (t != null && t.isAlive()) {
                    double dx = t.getX() - px;
                    double dz = t.getZ() - pz;
                    yawDeg = (float) (Math.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
                    double dy = t.getY() + t.getBbHeight() * 0.6D - (py + 1.2D);
                    pitchDeg = (float) (-Math.toDegrees(Math.atan2(dy,
                            Math.sqrt(dx * dx + dz * dz))));
                }
                // R1652：枪握在右手，视觉重心比骨架中心偏一侧——沿瞄准方向的右法线反推，
                // 让「枪」而不是看不见的骨架左右对称；同时每拍重申隐形/无底板。
                double mountYaw = Math.toRadians(yawDeg);
                mount.setPos(px + Math.cos(mountYaw) * 0.25D, py,
                        pz + Math.sin(mountYaw) * 0.25D);
                mount.setInvisible(true);
                mount.setNoBasePlate(true);
                mount.setYRot(yawDeg);
                mount.setXRot(pitchDeg);
                mount.setYBodyRot(yawDeg); // 同时写体/头朝向
                // 右臂前伸瞄准：弓按原版拉弓角，枪水平举枪随俯仰
                mount.setRightArmPose(new net.minecraft.core.Rotations(
                        (state.bowMode ? -90.0F : -80.0F) + pitchDeg, 0.0F, 0.0F));
                // R1513：环上光标——挑战红焰、平常白光；每 5 拍补一次，描边不生效也看得见
                if (now % 5L == 0L) {
                    AngelVfx.send(server, duel ? ParticleTypes.FLAME : ParticleTypes.END_ROD,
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
            HaloState state = HALO.remove(angel.getUUID());
            OD_QUEUE.remove(angel.getUUID());
            if (state != null) {
                discard(state, server);
            }
        }

        private static void discard(HaloState state, ServerLevel server) {
            for (int i = 0; i < state.displays.size(); i++) {
                Entity holder = server.getEntity(state.displays.get(i));
                if (holder != null) {
                    holder.discard();
                }
            }
        }

        /** R1610：附属枪包的枪 id 是全名（ns:path）；默认包兼容旧写法（裸 path = tacz:）。 */
        private static ResourceLocation fullGunId(String id) {
            return id.indexOf(':') >= 0
                    ? ResourceLocation.parse(id)
                    : ResourceLocation.fromNamespaceAndPath("tacz", id);
        }

        private static HaloGun build(String id, int slot, ServerLevel server) {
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
                String fireMode = "AUTO";
                if (getFireModeSet != null) {
                    try {
                        Object setObj = getFireModeSet.invoke(gunData);
                        if (setObj instanceof java.util.List<?> modes && !modes.isEmpty()) {
                            String first = String.valueOf(modes.get(0));
                            if (!"UNKNOWN".equals(first)) {
                                fireMode = first;
                            }
                        }
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.fireMode", ignored);
                    }
                }
                int maxAmmo = 30;
                if (getAmmoAmount != null) {
                    try {
                        maxAmmo = Math.max(1,
                                ((Number) getAmmoAmount.invoke(gunData)).intValue());
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.ammoAmount", ignored);
                    }
                }
                ItemStack stack = new ItemStack(gunItem);
                CompoundTag tag = new CompoundTag();
                tag.putString("GunId", gunId.toString());
                tag.putString("GunFireMode", fireMode);
                tag.putBoolean("HasBulletInBarrel", true);
                tag.putInt("GunCurrentAmmoCount", maxAmmo);
                tag.putInt("DummyAmmo", 9999);
                tag.putInt("MaxDummyAmmo", 9999);
                stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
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
                        setAttachmentId.invoke(ia, att,
                                ResourceLocation.fromNamespaceAndPath("tacz", attachment));
                        if ((boolean) allowAttachment.invoke(igun, stack, att)) {
                            if (installAttachment != null) {
                                if (installNeedsProvider) {
                                    installAttachment.invoke(igun, server.registryAccess(), stack, att);
                                } else {
                                    installAttachment.invoke(igun, stack, att);
                                }
                            }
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
                        + " 模式=" + fireMode + " 弹匣=" + maxAmmo
                        + " 射速≈" + rpm + "/分 间隔=" + fireInterval + "拍"
                        + " 缓存=" + (cache != null));
                HaloGun built = new HaloGun(id, slot, stack, gunData, bulletData, ammoId,
                        displayId, speed, cache, pellets, fireInterval, KIND_GUN);
                built.fireMode = fireMode;
                built.maxAmmo = maxAmmo;
                return built;
            } catch (Throwable t) {
                // R1507：建栈失败详情（枪 id + 异常），别让 Diag 静默吞掉定位线索
                com.maidsmart.tool.PromaidLog.log("浮游炮",
                        "build 异常 枪=" + id + "：" + t);
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.build", t);
                return null;
            }
        }

        /** R2076：过载实弹——伤害×1.5、真伤类型，并按强化后基础伤害 25% 追加过载伤害（单发上限 30）。 */
        private static final float OVERDRIVE_BULLET_MULT = 1.5F;
        private static final float OVERDRIVE_BULLET_BONUS_FRACTION = 0.25F;
        private static final float OVERDRIVE_BONUS_CAP = 30.0F;
        private static final long OVERDRIVE_QUEUE_TICKS = 40L;
        private static final java.util.Map<UUID, java.util.List<OverdriveHit>> OD_QUEUE =
                new java.util.HashMap<>();

        private static final class OverdriveHit {
            final LivingEntity target;
            final UUID targetId;
            float remaining;
            long expireTick;

            OverdriveHit(LivingEntity target, float remaining, long expireTick) {
                this.target = target;
                this.targetId = target.getUUID();
                this.remaining = remaining;
                this.expireTick = expireTick;
            }
        }

        private static float overdriveBulletBonus(float boostedBase) {
            if (boostedBase <= 0.0F) {
                return 0.0F;
            }
            return Math.min(OVERDRIVE_BONUS_CAP,
                    boostedBase * OVERDRIVE_BULLET_BONUS_FRACTION);
        }

        /** R1527：过载附加伤害射程（格）。 */
        private static final double OVERDRIVE_RANGE = 64.0D;
        private static final DustParticleOptions OVERDRIVE_FLASH =
                new DustParticleOptions(new Vector3f(1.0F, 0.2F, 0.2F), 2.2F);

        /** R1616：附伤证据日志节流（每只天使 5 秒最多一条）。 */
        private static final java.util.Map<UUID, Long> OD_LOG_AT = new java.util.HashMap<>();

        private static void logOverdriveBreak(ServerLevel server, EntityBulletAngel angel,
                                              LivingEntity target, float amount,
                                              float before, String path) {
            try {
                UUID id = angel.getUUID();
                long now = server.getGameTime();
                Long last = OD_LOG_AT.get(id);
                if (last != null && now - last < 100L) {
                    return;
                }
                OD_LOG_AT.put(id, now);
                com.maidsmart.tool.PromaidLog.log("过载附伤",
                        "target=" + target.getType() + " amount=" + amount
                                + " before=" + before + " after=" + target.getHealth()
                                + " path=" + path);
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.overdrive.log", ignored);
            }
        }

        /**
         * R2076：过载附加伤害不再直接连打两次 hurt（会被限伤/受击窗口吞掉），
         * 统一入队由 processOverdriveQueue 逐拍补发。保留 R1527/R1616 的基础值与饰品加成口径。
         */
        private static void overdriveShot(EntityBulletAngel angel, ServerLevel server,
                                          LivingEntity target) {
            if (target == null || !target.isAlive()
                    || target.isRemoved()
                    || angel.distanceTo(target) > OVERDRIVE_RANGE
                    || !angel.hasLineOfSight(target)) {
                return;
            }
            float amount = AngelTuning.skill(AngelTuning.overdriveDamage())
                    * AngelRules.overdriveScale(angel);
            queueOverdriveBonus(angel, server, target, amount);
        }

        static void queueOverdriveBonus(EntityBulletAngel angel, ServerLevel server,
                                        LivingEntity target, float amount) {
            if (angel == null || server == null || target == null
                    || !target.isAlive() || amount <= 0.01F
                    || target == angel) {
                return;
            }
            long now = server.getGameTime();
            UUID id = angel.getUUID();
            UUID targetId = target.getUUID();
            java.util.List<OverdriveHit> queue = OD_QUEUE.computeIfAbsent(id,
                    k -> new java.util.ArrayList<>());
            for (OverdriveHit hit : queue) {
                if (targetId.equals(hit.targetId)) {
                    hit.remaining += amount;
                    hit.expireTick = Math.max(hit.expireTick, now + OVERDRIVE_QUEUE_TICKS);
                    return;
                }
            }
            queue.add(new OverdriveHit(target, amount, now + OVERDRIVE_QUEUE_TICKS));
        }

        /** R2076：逐拍补发过载附加伤害；遇限伤/受击窗口挡住时下一拍重试，直到补完或超时。 */
        private static void processOverdriveQueue(EntityBulletAngel angel, ServerLevel server,
                                                  long now) {
            UUID angelId = angel.getUUID();
            java.util.List<OverdriveHit> queue = OD_QUEUE.get(angelId);
            if (queue == null || queue.isEmpty()) {
                return;
            }
            java.util.Iterator<OverdriveHit> it = queue.iterator();
            while (it.hasNext()) {
                OverdriveHit hit = it.next();
                LivingEntity target = hit.target;
                if (target == null || !target.isAlive()
                        || target.isSpectator()
                        || target.level() != angel.level() || now > hit.expireTick) {
                    it.remove();
                    continue;
                }
                float before = target.getHealth();
                if (before <= 0.0F) {
                    it.remove();
                    continue;
                }
                final float remaining = hit.remaining;
                final DamageSource source;
                if (target instanceof net.minecraft.world.entity.player.Player) {
                    source = AngelTuning.trueDamage()
                            ? AngelRules.overloadSource(angel, true)
                            : AngelRules.overloadSource(angel, false);
                } else {
                    source = AngelTuning.trueDamage()
                            ? AngelRules.overloadProjectileSource(angel, true, target)
                            : AngelRules.overloadProjectileSource(angel, false, target);
                }
                final float[] lostHolder = {0.0F};
                com.maidsmart.combat.AngelWeaponHitEffects.withSuppressed(() -> {
                    float b0 = target.getHealth();
                    Object probe0 = AngelForceHealth.pipelineProbe(target);
                    AngelForceHealth.clearDamageFrames(target);
                    try {
                        target.hurt(source, remaining);
                    } catch (Throwable t) {
                        com.maidsmart.diag.Diag.swallow(
                                "AngelArsenal.HaloGuns.overdriveHurt", t);
                    }
                    float healthLost = Math.max(0.0F, b0 - target.getHealth());
                    lostHolder[0] = Math.max(healthLost,
                            AngelForceHealth.pipelineProbeLoss(target, probe0));
                });
                float lost = lostHolder[0];
                if (lost > 0.001F) {
                    hit.remaining -= lost;
                    logOverdriveBreak(server, angel, target, remaining, before, "queued_true");
                    AngelVfx.send(server, ParticleTypes.CRIT, target.getX(),
                            target.getY() + target.getBbHeight() * 0.5D, target.getZ(),
                            6, 0.2D, 0.2D, 0.2D, 0.9D);
                    if (hit.remaining <= 0.01F || !target.isAlive()) {
                        it.remove();
                    }
                }
            }
            if (queue.isEmpty()) {
                OD_QUEUE.remove(angelId);
            }
        }

        /** R2076：枪架无限弹——持续补满弹匣与背包弹；弹膛/拉栓交给 TACZ 自己管。 */
        private static void refill(HaloGun gun) {
            if (gun == null || gun.stack == null || gun.stack.isEmpty()) {
                return;
            }
            CustomData data = gun.stack.get(DataComponents.CUSTOM_DATA);
            CompoundTag tag = data == null ? new CompoundTag() : data.copyTag();
            tag.putInt("GunCurrentAmmoCount", Math.max(1, gun.maxAmmo));
            tag.putInt("DummyAmmo", 9999);
            tag.putInt("MaxDummyAmmo", 9999);
            if (!tag.contains("GunFireMode", 8)) {
                tag.putString("GunFireMode", gun.fireMode);
            }
            gun.stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }

        /** R2076：用公开 IGunOperator API 初始化枪架射手（currentGunItem/currentGunId/附件缓存）。 */
        private static void initShooter(net.minecraft.world.entity.decoration.ArmorStand mount,
                                        HaloGun gun) {
            if (opFrom == null || opInitial == null || mount == null || gun == null
                    || gun.kind != KIND_GUN) {
                return;
            }
            try {
                Object op = opFrom.invoke(null, mount);
                if (op == null) {
                    return;
                }
                opInitial.invoke(op);
                if (gun.cache != null && opSetCache != null) {
                    opSetCache.invoke(op, gun.cache);
                }
                if (opAim != null) {
                    opAim.invoke(op, true);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.initShooter", t);
            }
        }

        /** R2076：六把枪架各自按自身 RPM/开火模式/弹丸数走 TACZ 真实开火管线。 */
        private static void tickGuns(EntityBulletAngel angel, ServerLevel server,
                                     LivingEntity target, HaloState state, boolean od) {
            for (int i = 0; i < state.guns.size() && i < state.displays.size(); i++) {
                net.minecraft.world.entity.decoration.ArmorStand mount =
                        display(server, state, i);
                if (mount == null) {
                    continue;
                }
                tickGun(angel, server, target, state.guns.get(i), mount, od);
            }
        }

        private static void tickGun(EntityBulletAngel angel, ServerLevel server,
                                    LivingEntity target, HaloGun gun,
                                    net.minecraft.world.entity.decoration.ArmorStand mount,
                                    boolean od) {
            if (opFrom == null || opShoot == null || opAim == null) {
                return;
            }
            try {
                ItemStack held = mount.getMainHandItem();
                if (held == null || held.isEmpty()) {
                    mount.setItemSlot(EquipmentSlot.MAINHAND,
                            funnelShown(angel, gun.stack));
                    held = mount.getMainHandItem();
                    if (held == null || held.isEmpty()) {
                        return;
                    }
                    gun.stack = held;
                    initShooter(mount, gun);
                } else if (gun.stack != held) {
                    gun.stack = held;
                }
                refill(gun);
                Object op = opFrom.invoke(null, mount);
                if (op == null) {
                    return;
                }
                opAim.invoke(op, true);
                double ox = mount.getX();
                double oy = mount.getEyeY() - 0.1D;
                double oz = mount.getZ();
                double ax = target.getX();
                double ay = target.getY() + target.getBbHeight() * (od ? 0.90D : 0.55D);
                double az = target.getZ();
                double speed = gun.speed > 0.0F ? gun.speed / 20.0D : 1.0D;
                double rawDist = Math.sqrt((ax - ox) * (ax - ox)
                        + (ay - oy) * (ay - oy) + (az - oz) * (az - oz));
                double flight = Math.min(20.0D, rawDist / Math.max(0.5D, speed));
                Vec3 tv = target.getDeltaMovement();
                double leadX = tv.x * flight * 0.90D;
                double leadY = tv.y * flight * 0.55D;
                double leadZ = tv.z * flight * 0.90D;
                double leadSq = leadX * leadX + leadY * leadY + leadZ * leadZ;
                if (leadSq > 16.0D) {
                    double sc = 4.0D / Math.sqrt(leadSq);
                    leadX *= sc;
                    leadY *= sc;
                    leadZ *= sc;
                }
                ax += leadX;
                ay += leadY;
                az += leadZ;
                double dx = ax - ox;
                double dy = ay - oy;
                double dz = az - oz;
                float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
                float pitch = (float) (-Math.toDegrees(Math.atan2(dy,
                        Math.sqrt(dx * dx + dz * dz))));
                mount.setYRot(yaw);
                mount.setXRot(pitch);
                mount.setYHeadRot(yaw);
                final float aimYaw = yaw;
                final float aimPitch = pitch;
                java.util.function.Supplier<Float> pitchSup = () -> aimPitch;
                java.util.function.Supplier<Float> yawSup = () -> aimYaw;
                Object result = opShoot.invoke(op, pitchSup, yawSup);
                String name = String.valueOf(result);
                if ("SUCCESS".equals(name)) {
                    if (!gun.realShotLogged) {
                        gun.realShotLogged = true;
                        com.maidsmart.tool.PromaidLog.log("浮游炮",
                                "实弹开火 枪=" + gun.id + " 模式=" + gun.fireMode
                                        + " 弹丸=" + gun.pellets + " 弹匣=" + gun.maxAmmo
                                        + " 结果=" + name);
                    }
                    if (od) {
                        AngelVfx.send(server, OVERDRIVE_FLASH, ox, oy, oz,
                                3, 0.05D, 0.05D, 0.05D, 0.25D);
                    }
                } else if ("NEED_BOLT".equals(name)) {
                    if (opBolt != null) {
                        opBolt.invoke(op);
                    }
                    if (!gun.realBoltLogged) {
                        gun.realBoltLogged = true;
                        com.maidsmart.tool.PromaidLog.log("浮游炮",
                                "实弹拉栓 枪=" + gun.id + " 结果=" + name);
                    }
                } else if ("NO_AMMO".equals(name)) {
                    refill(gun);
                    if (!gun.realAmmoLogged) {
                        gun.realAmmoLogged = true;
                        com.maidsmart.tool.PromaidLog.log("浮游炮",
                                "实弹缺弹 枪=" + gun.id + " 结果=" + name
                                        + " 弹量=" + gun.maxAmmo);
                    }
                } else if ("NOT_DRAW".equals(name) || "NOT_GUN".equals(name)
                        || "ID_NOT_EXIST".equals(name)) {
                    if (opInitial != null) {
                        opInitial.invoke(op);
                    }
                    if (opDraw != null) {
                        java.util.function.Supplier<ItemStack> supply = mount::getMainHandItem;
                        opDraw.invoke(op, supply);
                    }
                    if (!gun.realDrawLogged) {
                        gun.realDrawLogged = true;
                        com.maidsmart.tool.PromaidLog.log("浮游炮",
                                "实弹未就绪 枪=" + gun.id + " 结果=" + name);
                    }
                } else if ("COOL_DOWN".equals(name) || "IS_BOLTING".equals(name)
                        || "IS_DRAWING".equals(name) || "IS_RELOADING".equals(name)
                        || "IS_MELEE".equals(name) || "IS_SPRINTING".equals(name)
                        || "OVERHEATED".equals(name) || "NETWORK_FAIL".equals(name)
                        || "FORGE_EVENT_CANCEL".equals(name)) {
                    // 冷却/拉栓/抽枪等状态机门禁，下一拍继续
                } else if (!gun.realFailLogged) {
                    gun.realFailLogged = true;
                    com.maidsmart.tool.PromaidLog.log("浮游炮",
                            "实弹未开火 枪=" + gun.id + " 结果=" + name);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelArsenal.HaloGuns.tickGun", t);
                if (!gun.realFailLogged) {
                    gun.realFailLogged = true;
                    com.maidsmart.tool.PromaidLog.log("浮游炮",
                            "实弹异常 枪=" + gun.id + "：" + t);
                }
            }
        }
    }
}
