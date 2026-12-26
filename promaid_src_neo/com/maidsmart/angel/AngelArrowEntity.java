package com.maidsmart.angel;

import com.maidsmart.combat.AngelWeaponEnchants;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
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
import net.minecraft.world.entity.projectile.ProjectileDeflection;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * R2052：专武弓射出的自定义箭矢。
 *
 * <p>碰撞箱、伤害沿用普通箭矢；飞行速度由发射方按 2 倍赋予；
 * 无论命中与否、是否插入方块，最多存在 40 拍（2 秒）后自动清理。
 * R2054：普通模式的箭矢可开启自动追踪。
 * R2056：追踪算法照搬暮色森林 SeekerArrow。
 */
public class AngelArrowEntity extends AbstractArrow {

    public static final int MAX_LIFETIME_TICKS = 40;
    /** R2063：更大搜索范围 + 高转向系数，保证箭矢出膛即开始追踪。 */
    private static final double SEEK_DISTANCE = 28.0D;
    private static final double SEEK_TURN = 0.55D;

    private static final EntityDataAccessor<Integer> DATA_TARGET_ID =
            SynchedEntityData.defineId(AngelArrowEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> DATA_HOMING =
            SynchedEntityData.defineId(AngelArrowEntity.class, EntityDataSerializers.BOOLEAN);

    /** R2056：super.tick 期间让 isCritArrow 返回 false，压掉原版 CRIT 粒子；命中结算时临时放行暴击伤害。 */
    private boolean promaid$hideCritParticles;
    /** R2074：同一目标再次受伤的最短间隔（拍）；穿透/回旋期间允许反复造成伤害。 */
    private static final int REHIT_COOLDOWN_TICKS = 4;
    private final java.util.Map<Integer, Integer> promaid$lastHitTick = new java.util.HashMap<>();

    @Override
    public boolean isCritArrow() {
        return !this.promaid$hideCritParticles && super.isCritArrow();
    }

    public AngelArrowEntity(EntityType<? extends AngelArrowEntity> type, Level level) {
        super(type, level);
    }

    private AngelArrowEntity(EntityType<? extends AngelArrowEntity> type, LivingEntity shooter,
                             ServerLevel level, ItemStack pickup, ItemStack weapon) {
        super(type, shooter, level, pickup, weapon);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_TARGET_ID, -1);
        builder.define(DATA_HOMING, false);
    }

    /** R2054：普通模式专武弓箭矢自动追踪。 */
    public void setHoming(boolean homing) {
        this.getEntityData().set(DATA_HOMING, homing);
    }

    public boolean isHoming() {
        return this.getEntityData().get(DATA_HOMING);
    }

    /** 生成一支归属明确的自定义箭（尚未赋予速度）；武器附魔/穿透由原版构造器接管。 */
    public static AngelArrowEntity spawn(ServerLevel level, LivingEntity shooter,
                                         ItemStack ammo, ItemStack weapon) {
        ItemStack pickup = ammo == null || ammo.isEmpty()
                ? new ItemStack(Items.ARROW) : ammo.copyWithCount(1);
        return new AngelArrowEntity(AngelRegistry.ANGEL_ARROW.get(), shooter, level,
                pickup, weapon == null ? ItemStack.EMPTY : weapon);
    }

    /** R2056：从指定位置生成（弓所在位置），而不是原版构造器的眼高中央。 */
    public static AngelArrowEntity spawn(ServerLevel level, LivingEntity shooter,
                                         ItemStack ammo, ItemStack weapon,
                                         double x, double y, double z) {
        AngelArrowEntity arrow = spawn(level, shooter, ammo, weapon);
        arrow.setPos(x, y, z);
        return arrow;
    }

    /**
     * R2052/R2059：箭矢实体速度仍是普通箭的 2 倍（伤害按半速归一），但命中后不再减速、
     * 不再被实体/盾牌弹回，也不点燃目标；同一实体只结算一次并继续穿透飞行。
     */
    @Override
    protected void onHitEntity(EntityHitResult hit) {
        Entity entity = hit.getEntity();
        int nowTick = this.tickCount;
        Integer lastTick = this.promaid$lastHitTick.get(entity.getId());
        if (lastTick != null && nowTick - lastTick < REHIT_COOLDOWN_TICKS) {
            return;
        }
        this.promaid$lastHitTick.put(entity.getId(), nowTick);
        if (this.level().isClientSide) {
            return;
        }
        float speedHalf = (float) (this.getDeltaMovement().length() * 0.5D);
        double base = this.getBaseDamage();
        Entity owner = this.getOwner();
        DamageSource source = this.damageSources().arrow(this, owner != null ? owner : this);
        ItemStack weapon = this.getWeaponItem();
        if (weapon != null && !weapon.isEmpty() && this.level() instanceof ServerLevel server) {
            base = EnchantmentHelper.modifyDamage(server, weapon, entity, source, (float) base);
        }
        int damage = Mth.ceil(Mth.clamp((double) speedHalf * base,
                0.0D, 2147483647.0D));
        if (super.isCritArrow()) {
            long bonus = this.getRandom().nextInt(damage / 2 + 2);
            damage = (int) Math.min(bonus + (long) damage, 2147483647L);
        }
        if (owner instanceof LivingEntity livingOwner) {
            livingOwner.setLastHurtMob(entity);
        }
        boolean enderman = entity.getType() == EntityType.ENDERMAN;
        // R2075：穿透/散射箭矢每次实际命中前清掉受击无敌帧，避免同刻多箭与回穿被原版无敌帧吞掉。
        if (entity instanceof LivingEntity hitLiving) {
            hitLiving.invulnerableTime = 0;
        }
        if (entity.hurt(source, (float) damage)) {
            if (enderman) {
                return;
            }
            if (entity instanceof LivingEntity living) {
                this.doKnockback(living, source);
                this.doPostHurtEffects(living);
                int flameLevel = weapon == null ? 0 : AngelWeaponEnchants.level(weapon, "flame");
                if (flameLevel > 0) {
                    living.igniteForSeconds(5.0F * flameLevel);
                }
            }
            this.playSound(this.getHitGroundSoundEvent(), 1.0F,
                    1.2F / (this.getRandom().nextFloat() * 0.2F + 0.9F));
        }
    }

    /** R2059：专武箭矢视为满级穿透（盾牌格挡判定读取该值，>0 时不会挡下箭矢）。 */
    @Override
    public byte getPierceLevel() {
        return 127;
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        if (!super.canHitEntity(entity)) {
            return false;
        }
        Integer lastTick = this.promaid$lastHitTick.get(entity.getId());
        return lastTick == null || this.tickCount - lastTick >= REHIT_COOLDOWN_TICKS;
    }

    /** R2059：绕过实体的 deflection 偏折（盾反/特殊实体弹反），命中后只结算伤害并继续穿透。 */
    @Override
    protected ProjectileDeflection hitTargetOrDeflectSelf(HitResult hit) {
        if (hit.getType() == HitResult.Type.ENTITY) {
            this.onHit(hit);
            return ProjectileDeflection.NONE;
        }
        return super.hitTargetOrDeflectSelf(hit);
    }

    @Override
    public void tick() {
        if (this.isHoming() && !this.inGround && this.getDeltaMovement().lengthSqr() > 1.0E-4D) {
            if (!this.level().isClientSide) {
                this.updateHomingTarget();
            }
            this.steerHoming();
        }
        this.promaid$hideCritParticles = true;
        try {
            super.tick();
        } finally {
            this.promaid$hideCritParticles = false;
        }
        if (this.tickCount >= MAX_LIFETIME_TICKS) {
            this.discard();
        }
    }

    private Entity homingTarget() {
        int id = this.getEntityData().get(DATA_TARGET_ID);
        return id < 0 ? null : this.level().getEntity(id);
    }

    private void setHomingTarget(Entity target) {
        this.getEntityData().set(DATA_TARGET_ID, target == null ? -1 : target.getId());
    }

    private Vec3 vectorToTarget(Entity target) {
        return new Vec3(target.getX() - this.getX(),
                target.getY() + target.getEyeHeight() - this.getY(),
                target.getZ() - this.getZ());
    }

    /** R2063：出膛即扫描 28 格内可选目标，优先锁当前正在攻击主人的怪物。 */
    private void updateHomingTarget() {
        Entity target = this.homingTarget();
        if (target != null && (!target.isAlive() || target == this.getOwner())) {
            target = null;
            this.setHomingTarget(null);
        }
        if (target != null) {
            return;
        }
        Entity owner = this.getOwner();
        double x = this.getX();
        double y = this.getY();
        double z = this.getZ();
        AABB scan = new AABB(x - SEEK_DISTANCE, y - 10.0D, z - SEEK_DISTANCE,
                x + SEEK_DISTANCE, y + 14.0D, z + SEEK_DISTANCE);
        java.util.List<LivingEntity> candidates =
                this.level().getEntitiesOfClass(LivingEntity.class, scan);
        Vec3 motion = this.getDeltaMovement();
        Vec3 motionDir = motion.lengthSqr() > 1.0E-6D
                ? motion.normalize() : new Vec3(0.0D, 1.0D, 0.0D);
        LivingEntity best = null;
        double bestScore = -Double.MAX_VALUE;
        for (LivingEntity candidate : candidates) {
            if (candidate == owner || !candidate.isAlive()
                    || candidate.isSpectator() || !candidate.hasLineOfSight(this)) {
                continue;
            }
            if (owner != null && candidate instanceof TamableAnimal tamable
                    && tamable.getOwner() == owner) {
                continue;
            }
            double distSqr = this.distanceToSqr(candidate);
            if (distSqr > SEEK_DISTANCE * SEEK_DISTANCE || distSqr < 1.0E-4D) {
                continue;
            }
            if (candidate instanceof Monster monster && monster.getTarget() == owner) {
                this.setHomingTarget(candidate);
                return;
            }
            Vec3 to = this.vectorToTarget(candidate);
            double len = to.length();
            if (len < 1.0E-4D) {
                continue;
            }
            double dot = motionDir.dot(to.scale(1.0D / len));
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
        Vec3 motion = this.getDeltaMovement();
        double speed = motion.length();
        if (speed < 1.0E-4D) {
            return;
        }
        Vec3 to = this.vectorToTarget(target);
        double tLen = to.length();
        if (tLen < 1.0E-4D) {
            return;
        }
        Vec3 current = motion.scale(1.0D / speed);
        Vec3 desired = to.scale(1.0D / tLen);
        Vec3 next = current.scale(1.0D - SEEK_TURN).add(desired.scale(SEEK_TURN));
        if (next.lengthSqr() < 1.0E-6D) {
            return;
        }
        this.setDeltaMovement(next.normalize().scale(speed));
    }

    @Override
    protected ItemStack getDefaultPickupItem() {
        return new ItemStack(Items.ARROW);
    }
}
