package com.maidsmart.combat;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * R2043：内置移植长矛（破晓之矛 · 赫莱昂）。
 *
 * <p>不依赖外部长矛模组：右击架矛蓄力，蓄力窗口内按视线速度条件扫描并结算突刺、
 * 击落与击退；左键走 {@link AngelWeaponEvents} 的直线戳刺。数值沿用长矛移植版的
 * 下界合金档（耐久 2031、延迟 8 拍、伤害倍率 1.2、判定距离 4.5 × 0.5 生物系数）。
 */
public class AngelSpearItem extends Item {

    public static final int DURABILITY = 2031;
    public static final float ATTACK_DAMAGE_BONUS = 4.0F;
    public static final float ATTACK_DURATION = 1.15F;
    public static final float ATTACK_SPEED = 1.0F / ATTACK_DURATION - 4.0F;
    public static final float DAMAGE_MULTIPLIER = 1.2F;
    /** R2074：破军模式——戳刺伤害 ×1.25，并按 8 级破甲折算护甲前伤害。 */
    public static final float SUNDER_DAMAGE_MULTIPLIER = 1.25F;
    public static final int SUNDER_BREACH_LEVEL = 8;

    public static final int DELAY_TICKS = 8;
    public static final int DISMOUNT_END_TICKS = 58;
    public static final int KNOCKBACK_END_TICKS = 118;
    public static final int DAMAGE_END_TICKS = 183;

    public static final float MIN_RANGE = 2.0F;
    /** R2054：玩家戳刺从眼前 0 格起算，贴身目标也能命中。 */
    public static final float PLAYER_MIN_RANGE = 0.0F;
    public static final float MAX_RANGE = 4.5F;
    public static final float MIN_CREATIVE_RANGE = 2.0F;
    public static final float MAX_CREATIVE_RANGE = 6.5F;
    /** R2052：玩家手持专武长矛时攻击距离比普通长矛更远。 */
    public static final float PLAYER_MAX_RANGE = 7.0F;
    public static final float PLAYER_MAX_CREATIVE_RANGE = 9.0F;
    /** R2052：玩家蓄力冲锋时移动速度 ×1.25。 */
    public static final double CHARGE_SPEED_BONUS = 0.25D;
    public static final ResourceLocation CHARGE_SPEED_ID =
            ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_spear_charge_speed");
    public static final float HITBOX_MARGIN = 0.25F;
    public static final float HITBOX_MARGIN2 = 0.125F;
    public static final float MOB_FACTOR = 0.5F;

    private static final int CONTACT_COOLDOWN_TICKS = 10;
    private static final int CLEAN_EVERY = 256;

    private final Map<LivingEntity, Map<UUID, Long>> lastHit = new WeakHashMap<>();
    private int cleanCounter;

    public AngelSpearItem(Properties properties) {
        super(properties);
    }

    /** 注册时写入物品属性组件：攻击力、攻击速度与长矛额外触及距离。 */
    public static ItemAttributeModifiers createAttributes() {
        return ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE,
                        new AttributeModifier(Item.BASE_ATTACK_DAMAGE_ID, ATTACK_DAMAGE_BONUS,
                                AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED,
                        new AttributeModifier(Item.BASE_ATTACK_SPEED_ID, ATTACK_SPEED,
                                AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ENTITY_INTERACTION_RANGE,
                        new AttributeModifier(ResourceLocation.fromNamespaceAndPath("maid_smart", "angel_spear_range"),
                                1.5D, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .build();
    }

    /** 供战斗兼容层按反射读取（与移植长矛同名）。 */
    public int getDelayTicks() {
        return DELAY_TICKS;
    }

    /** 供战斗兼容层按反射读取（与移植长矛同名）。 */
    public int computeDamageUseDuration() {
        return DAMAGE_END_TICKS;
    }

    public float getDamageMultiplier() {
        return DAMAGE_MULTIPLIER;
    }

    public int getDismountEndTick() {
        return DISMOUNT_END_TICKS;
    }

    public int getKnockbackEndTick() {
        return KNOCKBACK_END_TICKS;
    }

    public int getDamageEndTick() {
        return DAMAGE_END_TICKS;
    }

    public float getMinRange() {
        return MIN_RANGE;
    }

    public float getMaxRange() {
        return MAX_RANGE;
    }

    public float getMobFactor() {
        return MOB_FACTOR;
    }

    public float getHitboxMargin() {
        return HITBOX_MARGIN;
    }

    public float getHitboxMargin2() {
        return HITBOX_MARGIN2;
    }

    /** R2052：第三人称长矛动画的前探距离。 */
    public float getForwardMovement() {
        return 0.38F;
    }

    /** R2054：架矛可无限维持，不受旧 183 拍窗口限制。 */
    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return Integer.MAX_VALUE;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        // R2060：玩家端恢复 R2052 的自定义持握/蓄力动画；天使端由 AngelAnimatable.useKind 显式识别专武长矛。
        return UseAnim.NONE;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            // R2063：潜行 + 右键切换穿行模式。
            boolean pass = AngelWeaponModes.toggleSpearPass(stack);
            if (!level.isClientSide) {
                AngelWeaponModes.broadcastModeSwitch(level, player, "spear", pass);
            }
            return InteractionResultHolder.success(stack);
        }
        if (player.getCooldowns().isOnCooldown(this)) {
            return InteractionResultHolder.fail(stack);
        }
        player.startUsingItem(hand);
        playSound(level, player, SoundEvents.TRIDENT_THROW.value());
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void onUseTick(Level level, LivingEntity user, ItemStack stack, int remainingTicks) {
        if (level.isClientSide || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (user instanceof Player player && player.getCooldowns().isOnCooldown(this)) {
            player.stopUsingItem();
            return;
        }
        int usedTicks = stack.getUseDuration(user) - remainingTicks;
        if (usedTicks < DELAY_TICKS) {
            return;
        }
        Vec3 look = user.getLookAngle();
        Vec3 hLook = horizontalLook(look);
        double attackerSpeed = hLook.dot(getMotion(user));
        float needSpeed = user instanceof Player ? 1.0F : 0.2F;
        float baseDamage = (float) user.getAttributeValue(Attributes.ATTACK_DAMAGE);
        boolean hitSomething = false;
        for (EntityHitResult hit : getHitEntitiesAlong(user, HITBOX_MARGIN)) {
            Entity target = hit.getEntity();
            if (!(target instanceof LivingEntity living)) {
                continue;
            }
            if (recentlyStabbed(user, living)) {
                continue;
            }
            double targetSpeed = hLook.dot(getMotion(living));
            double relativeSpeed = Math.max(0.0D, attackerSpeed - targetSpeed);
            // R2054：去掉按架矛时长递减的窗口，速度条件满足时一直有效。
            boolean canDismount = attackerSpeed >= 0.3D * needSpeed;
            boolean canKnockback = attackerSpeed >= 5.1D * needSpeed;
            boolean canDamage = relativeSpeed >= 4.6D * needSpeed;
            if (!canDismount && !canKnockback && !canDamage) {
                continue;
            }
            float damage = baseDamage + (float) Mth.floor(relativeSpeed * DAMAGE_MULTIPLIER);
            DamageSource source = damageSource(level, user);
            boolean applied = stabAttack(serverLevel, user, stack, EquipmentSlot.MAINHAND, living,
                    damage, canDamage, canKnockback, canDismount, source);
            if (applied) {
                rememberStabbed(user, living);
                hitSomething = true;
            }
        }
        if (hitSomething) {
            level.broadcastEntityEvent(user, (byte) 2);
            applySpearLunge(user);
        }
    }

    /** 左键戳刺（由事件层取消原版攻击后调用）。 */
    public boolean performStabAttack(LivingEntity attacker, ItemStack stack, EquipmentSlot slot, boolean playSound) {
        if (!(attacker.level() instanceof ServerLevel serverLevel) || stack.isEmpty() || stack.getItem() != this) {
            return false;
        }
        if (attacker instanceof Player player && !canPlayerPerformStab(player)) {
            return false;
        }
        float damage = (float) attacker.getAttributeValue(Attributes.ATTACK_DAMAGE);
        DamageSource source = damageSource(serverLevel, attacker);
        if (playSound) {
            playSound(serverLevel, attacker, SoundEvents.TRIDENT_THROW.value());
        }
        boolean hitSomething = false;
        for (EntityHitResult hit : getHitEntitiesAlong(attacker, HITBOX_MARGIN2)) {
            if (!(hit.getEntity() instanceof LivingEntity living)) {
                continue;
            }
            if (recentlyStabbed(attacker, living)) {
                continue;
            }
            float finalDamage = EnchantmentHelper.modifyDamage(serverLevel, stack, living, source, damage)
                    + AngelWeaponEnchants.intrinsicDamageBonus(stack, living);
            if (AngelWeaponModes.isSpearPass(stack)) {
                finalDamage *= SUNDER_DAMAGE_MULTIPLIER;
                finalDamage = AngelWeaponEnchants.applyBreachToPreArmorDamage(finalDamage,
                        living, AngelWeaponEnchants.level(stack, "breach"), SUNDER_BREACH_LEVEL);
            }
            if (!living.hurt(source, finalDamage)) {
                continue;
            }
            if (attacker instanceof Player player) {
                stack.hurtEnemy(living, player);
            }
            EnchantmentHelper.doPostAttackEffects(serverLevel, living, source);
            AngelWeaponEnchants.applyMissingFireAspect(living, stack);
            stack.hurtAndBreak(1, attacker, slot);
            float knockback = EnchantmentHelper.modifyKnockback(serverLevel, stack, living, source, 0.4F)
                    + AngelWeaponEnchants.missingKnockback(stack);
            living.knockback(knockback,
                    Mth.sin(attacker.getYRot() * ((float) Math.PI / 180.0F)),
                    -Mth.cos(attacker.getYRot() * ((float) Math.PI / 180.0F)));
            attacker.setDeltaMovement(attacker.getDeltaMovement().multiply(0.6D, 1.0D, 0.6D));
            attacker.setLastHurtMob(living);
            rememberStabbed(attacker, living);
            hitSomething = true;
        }
        if (hitSomething) {
            serverLevel.broadcastEntityEvent(attacker, (byte) 2);
            playSound(serverLevel, attacker, SoundEvents.TRIDENT_HIT);
        }
        // R2063：突进附魔口径——普通戳刺无论是否命中都会向前推进。
        applySpearLunge(attacker);
        return hitSomething;
    }

    /** R2063：内置突进——命中后沿视线水平前冲，沿用长矛附魔的饥饿门槛与消耗。 */
    private static void applySpearLunge(LivingEntity attacker) {
        if (attacker.isPassenger() || attacker.isFallFlying() || attacker.isInWater()) {
            return;
        }
        if (attacker instanceof Player player) {
            if (player.getFoodData().getFoodLevel() <= 7) {
                return;
            }
            player.causeFoodExhaustion(4.0F);
        }
        Vec3 look = attacker.getLookAngle();
        attacker.push(look.x * AngelWeaponModes.SPEAR_LUNGE_POWER, 0.0D,
                look.z * AngelWeaponModes.SPEAR_LUNGE_POWER);
        attacker.hurtMarked = true;
        if (attacker instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.connection.send(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
    }

    public boolean canPlayerPerformStab(Player player) {
        return player.isAlive() && !player.isSpectator()
                && !player.getCooldowns().isOnCooldown(this)
                && player.getAttackStrengthScale(0.0F) >= 0.95F;
    }

    private boolean stabAttack(ServerLevel serverLevel, LivingEntity attacker, ItemStack stack, EquipmentSlot slot,
                                LivingEntity target, float damage, boolean canDamage, boolean canKnockback,
                                boolean canDismount, DamageSource source) {
        float finalDamage = damage;
        boolean hitSomething = canKnockback;
        boolean damaged = false;
        if (canDamage) {
            finalDamage = EnchantmentHelper.modifyDamage(serverLevel, stack, target, source, finalDamage)
                    + AngelWeaponEnchants.intrinsicDamageBonus(stack, target);
            if (AngelWeaponModes.isSpearPass(stack)) {
                finalDamage *= SUNDER_DAMAGE_MULTIPLIER;
                finalDamage = AngelWeaponEnchants.applyBreachToPreArmorDamage(finalDamage,
                        target, AngelWeaponEnchants.level(stack, "breach"), SUNDER_BREACH_LEVEL);
            }
            damaged = target.hurt(source, finalDamage);
            hitSomething |= damaged;
            if (damaged) {
                if (attacker instanceof Player player) {
                    stack.hurtEnemy(target, player);
                }
                EnchantmentHelper.doPostAttackEffects(serverLevel, target, source);
                AngelWeaponEnchants.applyMissingFireAspect(target, stack);
            }
        }
        if (canKnockback) {
            float knockback = EnchantmentHelper.modifyKnockback(serverLevel, stack, target, source, 0.4F)
                    + AngelWeaponEnchants.missingKnockback(stack);
            target.knockback(knockback,
                    Mth.sin(attacker.getYRot() * ((float) Math.PI / 180.0F)),
                    -Mth.cos(attacker.getYRot() * ((float) Math.PI / 180.0F)));
            attacker.setDeltaMovement(attacker.getDeltaMovement().multiply(0.6D, 1.0D, 0.6D));
        }
        if (canDismount && target.isPassenger()) {
            hitSomething = true;
            target.stopRiding();
        }
        if (!hitSomething) {
            return false;
        }
        playSound(serverLevel, target, SoundEvents.TRIDENT_HIT);
        attacker.setLastHurtMob(target);
        stack.hurtAndBreak(1, attacker, slot);
        return true;
    }

    private static DamageSource damageSource(Level level, LivingEntity attacker) {
        DamageSources sources = level.damageSources();
        return attacker instanceof Player player ? sources.playerAttack(player) : sources.mobAttack(attacker);
    }

    private static void playSound(Level level, Entity entity, net.minecraft.sounds.SoundEvent sound) {
        level.playSound(null, entity.getX(), entity.getY(), entity.getZ(),
                sound, SoundSource.PLAYERS, 1.0F, 1.0F);
    }

    /** R2074：架矛冲刺速度只看水平分量，俯仰角不再把冲刺速度判成 0。 */
    private static Vec3 horizontalLook(Vec3 look) {
        double h = Math.sqrt(look.x * look.x + look.z * look.z);
        return h < 1.0E-5D ? new Vec3(0.0D, 0.0D, 1.0D)
                : new Vec3(look.x / h, 0.0D, look.z / h);
    }

    private static Vec3 getMotion(Entity entity) {
        Entity base = entity;
        if (!(entity instanceof Player) && entity.getVehicle() instanceof Player) {
            base = entity.getVehicle();
        }
        Vec3 motion = base.getDeltaMovement().scale(20.0D);
        if (base.onGround()) {
            motion = new Vec3(motion.x, 0.0D, motion.z);
        }
        return motion;
    }

    private static float effectiveMinRange(Entity entity) {
        if (entity instanceof Player) {
            return PLAYER_MIN_RANGE;
        }
        return MIN_RANGE * MOB_FACTOR;
    }

    private static float effectiveMaxRange(Entity entity) {
        if (entity instanceof Player player) {
            return player.isCreative() ? PLAYER_MAX_CREATIVE_RANGE : PLAYER_MAX_RANGE;
        }
        return MAX_RANGE * MOB_FACTOR;
    }

    /**
     * R2052：服务器端每拍同步玩家蓄力/持矛冲锋移速（+25%，松开/收起即移除）。
     */
    public static void updateChargeSpeed(Player player) {
        if (player == null || player.level().isClientSide()) {
            return;
        }
        net.minecraft.world.entity.ai.attributes.AttributeInstance speed =
                player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) {
            return;
        }
        boolean using = player.isUsingItem()
                && player.getUseItem().getItem() instanceof AngelSpearItem;
        boolean sprintingWithSpear = player.isSprinting()
                && (player.getMainHandItem().getItem() instanceof AngelSpearItem
                || player.getOffhandItem().getItem() instanceof AngelSpearItem);
        AttributeModifier existing = speed.getModifier(CHARGE_SPEED_ID);
        if (using || sprintingWithSpear) {
            if (existing == null) {
                speed.addTransientModifier(new AttributeModifier(CHARGE_SPEED_ID,
                        CHARGE_SPEED_BONUS, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        } else if (existing != null) {
            speed.removeModifier(CHARGE_SPEED_ID);
        }
    }

    private static List<EntityHitResult> getHitEntitiesAlong(LivingEntity user, float hitboxMargin) {
        Vec3 look = user.getLookAngle();
        Vec3 eye = user.getEyePosition();
        Vec3 start = eye.add(look.scale(effectiveMinRange(user)));
        double speedBonus = user.getDeltaMovement().dot(horizontalLook(look));
        Vec3 end = eye.add(look.scale(effectiveMaxRange(user) + Math.max(0.0D, speedBonus)));
        BlockHitResult blockHit = user.level().clip(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, user));
        if (blockHit.getType() != HitResult.Type.MISS) {
            end = blockHit.getLocation();
        }
        AABB searchBox = AABB.ofSize(start, hitboxMargin, hitboxMargin, hitboxMargin)
                .expandTowards(end.subtract(start)).inflate(1.0D);
        List<EntityHitResult> results = new ArrayList<>();
        for (Entity target : user.level().getEntities(user, searchBox, e -> canHitEntity(user, e))) {
            AABB targetBox = target.getBoundingBox().inflate(hitboxMargin);
            if (targetBox.contains(start)) {
                results.add(new EntityHitResult(target, start));
                continue;
            }
            Optional<Vec3> hit = targetBox.clip(start, end);
            hit.ifPresent(vec -> results.add(new EntityHitResult(target, vec)));
        }
        results.sort(Comparator.comparingDouble(r -> r.getLocation().distanceToSqr(start)));
        return results;
    }

    public static boolean canHitEntity(Entity attacker, Entity target) {
        if (!target.canBeHitByProjectile() || !target.isAlive() || target == attacker) {
            return false;
        }
        if (target == attacker.getVehicle() || attacker.isPassengerOfSameVehicle(target)) {
            return false;
        }
        if (attacker instanceof Player p1 && target instanceof Player p2 && !p1.canHarmPlayer(p2)) {
            return false;
        }
        return hasLineOfSight(attacker, target);
    }

    public static boolean hasLineOfSight(Entity from, Entity to) {
        if (to.level() != from.level()) {
            return false;
        }
        Vec3 fromEye = from.getEyePosition();
        Vec3 toCenter = to.position().add(0.0D, to.getBbHeight() / 2.0F, 0.0D);
        BlockHitResult hit = from.level().clip(new ClipContext(
                fromEye, toCenter, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, from));
        return hit.getType() == HitResult.Type.MISS;
    }

    private boolean recentlyStabbed(LivingEntity attacker, LivingEntity target) {
        Map<UUID, Long> hits = lastHit.get(attacker);
        if (hits == null) {
            return false;
        }
        Long last = hits.get(target.getUUID());
        if (last == null) {
            return false;
        }
        long now = attacker.level().getGameTime();
        return now - last < CONTACT_COOLDOWN_TICKS;
    }

    private void rememberStabbed(LivingEntity attacker, LivingEntity target) {
        if (++cleanCounter >= CLEAN_EVERY) {
            cleanCounter = 0;
            lastHit.clear();
        }
        lastHit.computeIfAbsent(attacker, k -> new java.util.HashMap<>())
                .put(target.getUUID(), attacker.level().getGameTime());
    }

    @Override
    public boolean canAttackBlock(net.minecraft.world.level.block.state.BlockState state, Level level,
                                  BlockPos pos, Player player) {
        return !player.isCreative();
    }

    @Override
    public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        return true;
    }

    @Override
    public int getEnchantmentValue() {
        return 15;
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        // R2079：特殊模式（破军穿行）呈现附魔光泽；普通模式保持无光泽。
        return AngelWeaponModes.isSpearPass(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                java.util.List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        boolean pass = AngelWeaponModes.isSpearPass(stack);
        tooltip.add(Component.translatable(pass
                        ? "tooltip.maid_smart.angel_spear.mode_pass"
                        : "tooltip.maid_smart.angel_spear.mode_normal")
                .withStyle(pass ? ChatFormatting.GOLD : ChatFormatting.GRAY));
    }

    @Override
    public boolean isValidRepairItem(ItemStack toRepair, ItemStack repair) {
        return repair.is(Items.NETHERITE_INGOT);
    }

    /** R2049：服务器端每拍补满附魔，旧物品/指令给予也能到手满附魔。 */
    @Override
    public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity,
                              int slot, boolean selected) {
        if (level != null && !level.isClientSide) {
            AngelWeaponEnchants.ensureFullEnchants(stack, level);
        }
        super.inventoryTick(stack, level, entity, slot, selected);
    }
}
