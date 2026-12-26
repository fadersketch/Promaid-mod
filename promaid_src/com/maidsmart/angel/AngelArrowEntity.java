package com.maidsmart.angel;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * R2052：专武弓射出的自定义箭矢。
 *
 * <p>碰撞箱、伤害沿用普通箭矢；飞行速度由发射方按 2 倍赋予；
 * 无论命中与否、是否插入方块，最多存在 40 拍（2 秒）后自动清理。
 * R2054：普通模式的箭矢可开启自动追踪。
 * R2056：追踪算法照搬暮色森林 SeekerArrow（目标扫描盒、粘滞目标、
 * 0.8 系数、30° 前向扇区、视线与同主人宠物过滤、0.045 上抬）。
 */
public class AngelArrowEntity extends AbstractArrow {

    public static final int MAX_LIFETIME_TICKS = 40;
    /** R2063：更大搜索范围 + 高转向系数，保证箭矢出膛即开始追踪。 */
    private static final double SEEK_DISTANCE = 28.0D;
    private static final double SEEK_TURN = 0.55D;

    private static final EntityDataAccessor<Integer> DATA_TARGET_ID =
            SynchedEntityData.m_135353_(AngelArrowEntity.class, EntityDataSerializers.f_135028_);
    private static final EntityDataAccessor<Boolean> DATA_HOMING =
            SynchedEntityData.m_135353_(AngelArrowEntity.class, EntityDataSerializers.f_135035_);

    private ItemStack pickupStack = new ItemStack(Items.f_42412_);
    /** R2056：super.tick 期间让 isCritArrow 返回 false，压掉原版 CRIT 粒子；命中结算时临时放行暴击伤害。 */
    private boolean promaid$hideCritParticles;
    /** R2074：同一目标再次受伤的最短间隔（拍）；穿透/回旋期间允许反复造成伤害。 */
    private static final int REHIT_COOLDOWN_TICKS = 4;
    private final java.util.Map<Integer, Integer> promaid$lastHitTick = new java.util.HashMap<>();
    /** R2063：火焰附魔等级（仅服务端命中结算使用）。 */
    private int promaid$flameLevel;

    @Override
    public boolean m_36792_() {
        return !this.promaid$hideCritParticles && super.m_36792_();
    }

    public AngelArrowEntity(EntityType<? extends AngelArrowEntity> type, Level level) {
        super(type, level);
        this.m_36781_(2.0D);
        this.m_36767_((byte) 127);
    }

    /** R2059：专武箭矢视为满级穿透（盾牌格挡判定读取该值，>0 时不会挡下箭矢）。 */
    @Override
    public byte m_36796_() {
        return 127;
    }

    @Override
    protected boolean m_5603_(Entity entity) {
        if (!super.m_5603_(entity)) {
            return false;
        }
        Integer lastTick = this.promaid$lastHitTick.get(entity.m_19879_());
        return lastTick == null || this.f_19797_ - lastTick >= REHIT_COOLDOWN_TICKS;
    }

    @Override
    protected void m_8097_() {
        super.m_8097_();
        this.m_20088_().m_135372_(DATA_TARGET_ID, -1);
        this.m_20088_().m_135372_(DATA_HOMING, false);
    }

    /** R2054：普通模式专武弓箭矢自动追踪。 */
    public void setHoming(boolean homing) {
        this.m_20088_().m_135381_(DATA_HOMING, homing);
    }

    public boolean isHoming() {
        return this.m_20088_().m_135370_(DATA_HOMING);
    }

    public void setFlameLevel(int level) {
        this.promaid$flameLevel = Math.max(0, level);
    }

    /** 在指定位置生成一支归属明确的自定义箭（尚未赋予速度）。 */
    public static AngelArrowEntity spawn(ServerLevel level, LivingEntity shooter,
                                         ItemStack ammo, double x, double y, double z) {
        AngelArrowEntity arrow = new AngelArrowEntity(AngelRegistry.ANGEL_ARROW.get(), level);
        arrow.m_6034_(x, y, z);
        arrow.m_5602_(shooter);
        arrow.pickupStack = pickupOf(ammo);
        return arrow;
    }

    private static ItemStack pickupOf(ItemStack ammo) {
        if (ammo == null || ammo.m_41619_()) {
            return new ItemStack(Items.f_42412_);
        }
        ItemStack copy = ammo.m_41777_();
        copy.m_41764_(1);
        return copy;
    }

    /**
     * R2052/R2059：箭矢实体速度仍是普通箭的 2 倍（伤害按半速归一），但命中后不再减速、
     * 不再被实体/盾牌弹回，也不点燃目标；同一实体只结算一次并继续穿透飞行。
     */
    @Override
    protected void m_5790_(EntityHitResult hit) {
        Entity entity = hit.m_82443_();
        int nowTick = this.f_19797_;
        Integer lastTick = this.promaid$lastHitTick.get(entity.m_19879_());
        if (lastTick != null && nowTick - lastTick < REHIT_COOLDOWN_TICKS) {
            return;
        }
        this.promaid$lastHitTick.put(entity.m_19879_(), nowTick);
        if (this.m_9236_().f_46443_) {
            return;
        }
        double speedHalf = this.m_20184_().m_82553_() * 0.5D;
        int damage = Mth.m_14165_(Mth.m_14008_(speedHalf * this.m_36789_(),
                0.0D, 2147483647.0D));
        if (super.m_36792_()) {
            long bonus = (long) this.f_19796_.m_188503_(damage / 2 + 2);
            damage = (int) Math.min(bonus + (long) damage, 2147483647L);
        }
        Entity owner = this.m_19749_();
        DamageSource source = owner == null
                ? this.m_269291_().m_269418_(this, this)
                : this.m_269291_().m_269418_(this, owner);
        if (owner instanceof LivingEntity livingOwner) {
            livingOwner.m_21335_(entity);
        }
        boolean enderman = entity.m_6095_() == EntityType.f_20566_;
        // R2075：穿透/散射箭矢每次实际命中前清掉受击无敌帧，避免同刻多箭与回穿被原版无敌帧吞掉。
        if (entity instanceof LivingEntity hitLiving) {
            hitLiving.f_19802_ = 0;
        }
        if (entity.m_6469_(source, (float) damage)) {
            if (enderman) {
                return;
            }
            if (entity instanceof LivingEntity living) {
                int punch = this.m_150123_();
                if (punch > 0) {
                    double resist = Math.max(0.0D,
                            1.0D - living.m_21133_(Attributes.f_22278_));
                    Vec3 knock = this.m_20184_().m_82542_(1.0D, 0.0D, 1.0D).m_82541_()
                            .m_82490_((double) punch * 0.6D * resist);
                    if (knock.m_82556_() > 0.0D) {
                        living.m_5997_(knock.f_82479_, 0.1D, knock.f_82481_);
                    }
                }
                if (this.promaid$flameLevel > 0) {
                    living.m_20254_(5 * this.promaid$flameLevel);
                }
                this.m_7761_(living);
            }
            this.m_5496_(this.m_36784_(), 1.0F,
                    1.2F / (this.f_19796_.m_188501_() * 0.2F + 0.9F));
        }
    }

    @Override
    public void m_8119_() {
        if (this.isHoming() && !this.f_36703_ && this.m_20184_().m_82556_() > 1.0E-4D) {
            if (!this.m_9236_().f_46443_) {
                this.updateHomingTarget();
            }
            this.steerHoming();
        }
        this.promaid$hideCritParticles = true;
        try {
            super.m_8119_();
        } finally {
            this.promaid$hideCritParticles = false;
        }
        if (this.f_19797_ >= MAX_LIFETIME_TICKS) {
            this.m_146870_();
        }
    }

    private Entity homingTarget() {
        int id = this.m_20088_().m_135370_(DATA_TARGET_ID);
        return id < 0 ? null : this.m_9236_().m_6815_(id);
    }

    private void setHomingTarget(Entity target) {
        this.m_20088_().m_135381_(DATA_TARGET_ID, target == null ? -1 : target.m_19879_());
    }

    private Vec3 vectorToTarget(Entity target) {
        return new Vec3(target.m_20185_() - this.m_20185_(),
                target.m_20186_() + target.m_20192_() - this.m_20186_(),
                target.m_20189_() - this.m_20189_());
    }

    /** R2063：出膛即扫描 28 格内可选目标，优先锁当前正在攻击主人的怪物。 */
    private void updateHomingTarget() {
        Entity target = this.homingTarget();
        if (target != null && (!target.m_6084_() || target == this.m_19749_())) {
            target = null;
            this.setHomingTarget(null);
        }
        if (target != null) {
            return;
        }
        Entity owner = this.m_19749_();
        double x = this.m_20185_();
        double y = this.m_20186_();
        double z = this.m_20189_();
        AABB scan = new AABB(x - SEEK_DISTANCE, y - 10.0D, z - SEEK_DISTANCE,
                x + SEEK_DISTANCE, y + 14.0D, z + SEEK_DISTANCE);
        java.util.List<LivingEntity> candidates =
                this.m_9236_().m_45976_(LivingEntity.class, scan);
        Vec3 motion = this.m_20184_();
        Vec3 motionDir = motion.m_82556_() > 1.0E-6D
                ? motion.m_82541_() : new Vec3(0.0D, 1.0D, 0.0D);
        LivingEntity best = null;
        double bestScore = -Double.MAX_VALUE;
        for (LivingEntity candidate : candidates) {
            if (candidate == owner || !candidate.m_6084_()
                    || candidate.m_5833_() || !candidate.m_142582_(this)) {
                continue;
            }
            if (owner != null && candidate instanceof TamableAnimal tamable
                    && tamable.m_269323_() == owner) {
                continue;
            }
            double distSqr = this.m_20280_(candidate);
            if (distSqr > SEEK_DISTANCE * SEEK_DISTANCE || distSqr < 1.0E-4D) {
                continue;
            }
            if (candidate instanceof Monster monster && monster.m_5448_() == owner) {
                this.setHomingTarget(candidate);
                return;
            }
            Vec3 to = this.vectorToTarget(candidate);
            double len = to.m_82553_();
            if (len < 1.0E-4D) {
                continue;
            }
            double dot = motionDir.m_82526_(to.m_82490_(1.0D / len));
            double score = dot - Math.sqrt(distSqr) / SEEK_DISTANCE;
            if (candidate instanceof Monster && !(candidate instanceof NeutralMob)) {
                score += 0.8D;
            }
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        if (best != null) {
            this.setHomingTarget(best);
        }
    }

    private void steerHoming() {
        Entity target = this.homingTarget();
        if (target == null) {
            return;
        }
        Vec3 motion = this.m_20184_();
        double speed = motion.m_82553_();
        if (speed < 1.0E-4D) {
            return;
        }
        Vec3 to = this.vectorToTarget(target);
        double tLen = to.m_82553_();
        if (tLen < 1.0E-4D) {
            return;
        }
        Vec3 current = motion.m_82490_(1.0D / speed);
        Vec3 desired = to.m_82490_(1.0D / tLen);
        Vec3 next = current.m_82490_(1.0D - SEEK_TURN)
                .m_82549_(desired.m_82490_(SEEK_TURN));
        if (next.m_82556_() < 1.0E-6D) {
            return;
        }
        this.m_20256_(next.m_82541_().m_82490_(speed));
    }

    @Override
    protected ItemStack m_7941_() {
        return this.pickupStack.m_41619_()
                ? new ItemStack(Items.f_42412_) : this.pickupStack.m_41777_();
    }
}
