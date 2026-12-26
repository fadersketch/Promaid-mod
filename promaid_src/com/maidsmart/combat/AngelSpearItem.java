package com.maidsmart.combat;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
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

    /** 下界合金长矛档位。 */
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
    public static final UUID CHARGE_SPEED_ID = UUID.fromString("8e2f4b0a-2d55-4a7f-9a4e-0a6c1f3d7b21");
    public static final float HITBOX_MARGIN = 0.25F;
    public static final float HITBOX_MARGIN2 = 0.125F;
    public static final float MOB_FACTOR = 0.5F;

    private static final int CONTACT_COOLDOWN_TICKS = 10;
    private static final int CLEAN_EVERY = 256;

    /** 攻击者 → (目标 UUID → 上次命中 gameTime)，防止同一段蓄力/连点反复结算。 */
    private final Map<LivingEntity, Map<UUID, Long>> lastHit = new WeakHashMap<>();
    private int cleanCounter;

    public AngelSpearItem(Properties properties) {
        super(properties);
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
    public int m_8105_(ItemStack stack) {
        return Integer.MAX_VALUE;
    }

    @Override
    public UseAnim m_6164_(ItemStack stack) {
        // R2060：玩家端恢复 R2052 的自定义持握/蓄力动画；天使端由 AngelAnimatable.useKind 显式识别专武长矛。
        return UseAnim.NONE;
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (player.m_6144_()) {
            // R2063：潜行 + 右键切换穿行模式。
            boolean pass = AngelWeaponModes.toggleSpearPass(stack);
            if (!level.f_46443_) {
                AngelWeaponModes.broadcastModeSwitch(level, player, "spear", pass);
            }
            return InteractionResultHolder.m_19090_(stack);
        }
        if (player.m_36335_().m_41519_(this)) {
            return InteractionResultHolder.m_19098_(stack);
        }
        player.m_6672_(hand);
        playSound(level, player, SoundEvents.f_12520_);
        return InteractionResultHolder.m_19096_(stack);
    }

    @Override
    public void m_5929_(Level level, LivingEntity user, ItemStack stack, int remainingTicks) {
        if (level.f_46443_) {
            return;
        }
        if (user instanceof Player player && player.m_36335_().m_41519_(this)) {
            player.m_5810_();
            return;
        }
        int usedTicks = stack.m_41779_() - remainingTicks;
        if (usedTicks < DELAY_TICKS) {
            return;
        }
        Vec3 look = user.m_20154_();
        Vec3 hLook = horizontalLook(look);
        double attackerSpeed = hLook.m_82526_(getMotion(user));
        float needSpeed = user instanceof Player ? 1.0F : 0.2F;
        float baseDamage = (float) user.m_21133_(Attributes.f_22281_);
        boolean hitSomething = false;
        for (EntityHitResult hit : getHitEntitiesAlong(user, HITBOX_MARGIN)) {
            Entity target = hit.m_82443_();
            if (!(target instanceof LivingEntity living)) {
                continue;
            }
            if (recentlyStabbed(user, living)) {
                continue;
            }
            double targetSpeed = hLook.m_82526_(getMotion(living));
            double relativeSpeed = Math.max(0.0D, attackerSpeed - targetSpeed);
            // R2054：去掉按架矛时长递减的窗口，速度条件满足时一直有效。
            boolean canDismount = attackerSpeed >= 0.3D * needSpeed;
            boolean canKnockback = attackerSpeed >= 5.1D * needSpeed;
            boolean canDamage = relativeSpeed >= 4.6D * needSpeed;
            if (!canDismount && !canKnockback && !canDamage) {
                continue;
            }
            float damage = baseDamage + (float) Mth.m_14107_(relativeSpeed * DAMAGE_MULTIPLIER);
            DamageSource source = damageSource(level, user);
            boolean applied = stabAttack(user, stack, EquipmentSlot.MAINHAND, living,
                    damage, canDamage, canKnockback, canDismount, source);
            if (applied) {
                rememberStabbed(user, living);
                hitSomething = true;
            }
        }
        if (hitSomething) {
            level.m_7605_(user, (byte) 2);
            applySpearLunge(user);
        }
    }

    /** 左键戳刺（由事件层取消原版攻击后调用）。 */
    public boolean performStabAttack(LivingEntity attacker, ItemStack stack, EquipmentSlot slot, boolean playSound) {
        if (attacker.m_9236_().f_46443_ || stack.m_41619_() || stack.m_41720_() != this) {
            return false;
        }
        if (attacker instanceof Player player && !canPlayerPerformStab(player)) {
            return false;
        }
        Level level = attacker.m_9236_();
        float damage = (float) attacker.m_21133_(Attributes.f_22281_);
        DamageSource source = damageSource(level, attacker);
        if (playSound) {
            playSound(level, attacker, SoundEvents.f_12520_);
        }
        boolean hitSomething = false;
        for (EntityHitResult hit : getHitEntitiesAlong(attacker, HITBOX_MARGIN2)) {
            if (!(hit.m_82443_() instanceof LivingEntity living)) {
                continue;
            }
            if (recentlyStabbed(attacker, living)) {
                continue;
            }
            float finalDamage = damage + EnchantmentHelper.m_44833_(stack, living.m_6336_())
                    + AngelWeaponEnchants.intrinsicDamageBonus(stack, living);
            if (AngelWeaponModes.isSpearPass(stack)) {
                finalDamage *= SUNDER_DAMAGE_MULTIPLIER;
                finalDamage = AngelWeaponEnchants.applyBreachToPreArmorDamage(finalDamage,
                        living, AngelWeaponEnchants.level(stack, "breach"), SUNDER_BREACH_LEVEL);
            } else {
                finalDamage = AngelWeaponEnchants.applyBreachEffective(finalDamage, living, stack);
            }
            if (!living.m_6469_(source, finalDamage)) {
                continue;
            }
            if (attacker instanceof Player player) {
                stack.m_41640_(living, player);
                EnchantmentHelper.m_44823_(living, player);
            }
            AngelWeaponEnchants.applyMissingFireAspect(living, stack);
            stack.m_41622_(1, attacker, e -> e.m_21166_(slot));
            if (attacker instanceof Player player) {
                float knockback = 0.4F + (float) EnchantmentHelper.m_44894_(player)
                        + AngelWeaponEnchants.missingKnockback(stack);
                living.m_147240_(knockback,
                        Mth.m_14031_(player.m_146908_() * ((float) Math.PI / 180.0F)),
                        -Mth.m_14089_(player.m_146908_() * ((float) Math.PI / 180.0F)));
            }
            attacker.m_21335_(living);
            rememberStabbed(attacker, living);
            hitSomething = true;
        }
        if (hitSomething) {
            level.m_7605_(attacker, (byte) 2);
            playSound(level, attacker, SoundEvents.f_12514_);
        }
        // R2063：突进附魔口径——普通戳刺无论是否命中都会向前推进。
        applySpearLunge(attacker);
        return hitSomething;
    }

    /** R2063：内置突进——命中后沿视线水平前冲，沿用长矛附魔的饥饿门槛与消耗。 */
    private static void applySpearLunge(LivingEntity attacker) {
        if (attacker.m_20159_() || attacker.m_21255_() || attacker.m_20069_()) {
            return;
        }
        if (attacker instanceof Player player) {
            if (player.m_36324_().m_38702_() <= 7) {
                return;
            }
            player.m_36399_(4.0F);
        }
        Vec3 look = attacker.m_20154_();
        attacker.m_5997_(look.f_82479_ * AngelWeaponModes.SPEAR_LUNGE_POWER, 0.0D,
                look.f_82481_ * AngelWeaponModes.SPEAR_LUNGE_POWER);
        attacker.f_19864_ = true;
        if (attacker instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.f_8906_.m_9829_(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
    }

    public boolean canPlayerPerformStab(Player player) {
        return player.m_6084_() && !player.m_5833_()
                && !player.m_36335_().m_41519_(this)
                && player.m_36403_(0.0F) >= 0.95F;
    }

    private boolean stabAttack(LivingEntity attacker, ItemStack stack, EquipmentSlot slot, LivingEntity target,
                                float damage, boolean canDamage, boolean canKnockback, boolean canDismount,
                                DamageSource source) {
        Level level = attacker.m_9236_();
        float finalDamage = damage;
        boolean hitSomething = canKnockback;
        boolean damaged = false;
        if (canDamage) {
            finalDamage += EnchantmentHelper.m_44833_(stack, target.m_6336_())
                    + AngelWeaponEnchants.intrinsicDamageBonus(stack, target);
            if (AngelWeaponModes.isSpearPass(stack)) {
                finalDamage *= SUNDER_DAMAGE_MULTIPLIER;
                finalDamage = AngelWeaponEnchants.applyBreachToPreArmorDamage(finalDamage,
                        target, AngelWeaponEnchants.level(stack, "breach"), SUNDER_BREACH_LEVEL);
            } else {
                finalDamage = AngelWeaponEnchants.applyBreachEffective(finalDamage, target, stack);
            }
            damaged = target.m_6469_(source, finalDamage);
            hitSomething |= damaged;
            if (damaged) {
                if (attacker instanceof Player player) {
                    stack.m_41640_(target, player);
                    EnchantmentHelper.m_44823_(target, player);
                }
                AngelWeaponEnchants.applyMissingFireAspect(target, stack);
            }
        }
        if (canKnockback) {
            float knockback = 0.4F + (float) EnchantmentHelper.m_44894_(attacker)
                    + AngelWeaponEnchants.missingKnockback(stack);
            target.m_147240_(knockback,
                    Mth.m_14031_(attacker.m_146908_() * ((float) Math.PI / 180.0F)),
                    -Mth.m_14089_(attacker.m_146908_() * ((float) Math.PI / 180.0F)));
        }
        if (canDismount && target.m_20159_()) {
            hitSomething = true;
            target.m_8127_();
        }
        if (!hitSomething) {
            return false;
        }
        playSound(level, target, SoundEvents.f_12514_);
        attacker.m_21335_(target);
        stack.m_41622_(1, attacker, e -> e.m_21166_(slot));
        return true;
    }

    private static DamageSource damageSource(Level level, LivingEntity attacker) {
        DamageSources sources = level.m_269111_();
        return attacker instanceof Player player ? sources.m_269075_(player) : sources.m_269333_(attacker);
    }

    private static void playSound(Level level, Entity entity, net.minecraft.sounds.SoundEvent sound) {
        level.m_6263_(null, entity.m_20185_(), entity.m_20186_(), entity.m_20189_(),
                sound, SoundSource.PLAYERS, 1.0F, 1.0F);
    }

    /** R2074：架矛冲刺速度只看水平分量，俯仰角不再把冲刺速度判成 0。 */
    private static Vec3 horizontalLook(Vec3 look) {
        double h = Math.sqrt(look.f_82479_ * look.f_82479_ + look.f_82481_ * look.f_82481_);
        return h < 1.0E-5D ? new Vec3(0.0D, 0.0D, 1.0D)
                : new Vec3(look.f_82479_ / h, 0.0D, look.f_82481_ / h);
    }

    private static Vec3 getMotion(Entity entity) {
        Entity base = entity;
        if (!(entity instanceof Player) && entity.m_20202_() instanceof Player) {
            base = entity.m_20202_();
        }
        Vec3 motion = base.m_20184_().m_82490_(20.0D);
        if (base.m_20096_()) {
            motion = new Vec3(motion.f_82479_, 0.0D, motion.f_82481_);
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
            return player.m_7500_() ? PLAYER_MAX_CREATIVE_RANGE : PLAYER_MAX_RANGE;
        }
        return MAX_RANGE * MOB_FACTOR;
    }

    /**
     * R2052：服务器端每拍同步玩家蓄力/持矛冲锋移速（+25%，松开/收起即移除）。
     */
    public static void updateChargeSpeed(Player player) {
        if (player == null || player.m_9236_().f_46443_) {
            return;
        }
        net.minecraft.world.entity.ai.attributes.AttributeInstance speed =
                player.m_21051_(Attributes.f_22279_);
        if (speed == null) {
            return;
        }
        boolean using = player.m_6117_()
                && player.m_21211_().m_41720_() instanceof AngelSpearItem;
        boolean sprintingWithSpear = player.m_20142_()
                && (player.m_21205_().m_41720_() instanceof AngelSpearItem
                || player.m_21206_().m_41720_() instanceof AngelSpearItem);
        AttributeModifier existing = speed.m_22111_(CHARGE_SPEED_ID);
        if (using || sprintingWithSpear) {
            if (existing == null) {
                speed.m_22118_(new AttributeModifier(CHARGE_SPEED_ID,
                        "Angel spear charge speed", CHARGE_SPEED_BONUS,
                        AttributeModifier.Operation.MULTIPLY_TOTAL));
            }
        } else if (existing != null) {
            speed.m_22120_(CHARGE_SPEED_ID);
        }
    }

    private static List<EntityHitResult> getHitEntitiesAlong(LivingEntity user, float hitboxMargin) {
        Vec3 look = user.m_20154_();
        Vec3 eye = user.m_146892_();
        Vec3 start = eye.m_82549_(look.m_82490_(effectiveMinRange(user)));
        double speedBonus = user.m_20184_().m_82526_(horizontalLook(look));
        Vec3 end = eye.m_82549_(look.m_82490_(effectiveMaxRange(user) + Math.max(0.0D, speedBonus)));
        BlockHitResult blockHit = user.m_9236_().m_45547_(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, user));
        if (blockHit.m_6662_() != HitResult.Type.MISS) {
            end = blockHit.m_82450_();
        }
        AABB searchBox = AABB.m_165882_(start, hitboxMargin, hitboxMargin, hitboxMargin)
                .m_82369_(end.m_82546_(start)).m_82400_(1.0D);
        List<EntityHitResult> results = new ArrayList<>();
        for (Entity target : user.m_9236_().m_6249_(user, searchBox, e -> canHitEntity(user, e))) {
            AABB targetBox = target.m_20191_().m_82400_(hitboxMargin);
            if (targetBox.m_82390_(start)) {
                results.add(new EntityHitResult(target, start));
                continue;
            }
            Optional<Vec3> hit = targetBox.m_82371_(start, end);
            hit.ifPresent(vec -> results.add(new EntityHitResult(target, vec)));
        }
        results.sort(Comparator.comparingDouble(r -> r.m_82450_().m_82557_(start)));
        return results;
    }

    public static boolean canHitEntity(Entity attacker, Entity target) {
        if (!target.m_271807_() || !target.m_6084_() || target == attacker) {
            return false;
        }
        if (target == attacker.m_20202_() || attacker.m_20365_(target)) {
            return false;
        }
        if (attacker instanceof Player p1 && target instanceof Player p2 && !p1.m_7099_(p2)) {
            return false;
        }
        return hasLineOfSight(attacker, target);
    }

    public static boolean hasLineOfSight(Entity from, Entity to) {
        if (to.m_9236_() != from.m_9236_()) {
            return false;
        }
        Vec3 fromEye = from.m_146892_();
        Vec3 toCenter = to.m_20182_().m_82520_(0.0D, to.m_20206_() / 2.0F, 0.0D);
        BlockHitResult hit = from.m_9236_().m_45547_(new ClipContext(
                fromEye, toCenter, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, from));
        return hit.m_6662_() == HitResult.Type.MISS;
    }

    private boolean recentlyStabbed(LivingEntity attacker, LivingEntity target) {
        Map<UUID, Long> hits = lastHit.get(attacker);
        if (hits == null) {
            return false;
        }
        Long last = hits.get(target.m_20148_());
        if (last == null) {
            return false;
        }
        long now = attacker.m_9236_().m_46467_();
        return now - last < CONTACT_COOLDOWN_TICKS;
    }

    private void rememberStabbed(LivingEntity attacker, LivingEntity target) {
        if (++cleanCounter >= CLEAN_EVERY) {
            cleanCounter = 0;
            lastHit.clear();
        }
        lastHit.computeIfAbsent(attacker, k -> new java.util.HashMap<>())
                .put(target.m_20148_(), attacker.m_9236_().m_46467_());
    }

    @Override
    public boolean m_6777_(net.minecraft.world.level.block.state.BlockState state, Level level, BlockPos pos, Player player) {
        return !player.m_7500_();
    }

    @Override
    public boolean m_7579_(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        return true;
    }

    @Override
    public int m_6473_() {
        return 15;
    }

    @Override
    public boolean m_6832_(ItemStack toRepair, ItemStack repair) {
        return repair.m_41720_() == Items.f_42418_;
    }

    @Override
    public Multimap<Attribute, AttributeModifier> m_7167_(EquipmentSlot slot) {
        if (slot != EquipmentSlot.MAINHAND) {
            return super.m_7167_(slot);
        }
        ImmutableMultimap.Builder<Attribute, AttributeModifier> builder = ImmutableMultimap.builder();
        builder.put(Attributes.f_22281_, new AttributeModifier(f_41374_, "Weapon modifier",
                ATTACK_DAMAGE_BONUS, AttributeModifier.Operation.ADDITION));
        builder.put(Attributes.f_22283_, new AttributeModifier(f_41375_, "Weapon modifier",
                ATTACK_SPEED, AttributeModifier.Operation.ADDITION));
        return builder.build();
    }

    /** R2045：专武无耐久上限，仍允许附魔识别。 */
    @Override
    public boolean m_8120_(ItemStack stack) {
        return true;
    }

    @Override
    public boolean canApplyAtEnchantingTable(ItemStack stack,
                                            net.minecraft.world.item.enchantment.Enchantment enchantment) {
        return AngelWeaponEnchants.allowsEnchant(stack, enchantment);
    }

    @Override
    public boolean isBookEnchantable(ItemStack stack, ItemStack book) {
        return true;
    }

    /** R2079：特殊模式（破军穿行）呈现附魔光泽；普通模式保持无光泽。 */
    @Override
    public boolean m_5812_(ItemStack stack) {
        return AngelWeaponModes.isSpearPass(stack);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, java.util.List<Component> tooltip,
                        TooltipFlag flag) {
        super.m_7373_(stack, level, tooltip, flag);
        boolean pass = AngelWeaponModes.isSpearPass(stack);
        tooltip.add(Component.m_237115_(pass
                        ? "tooltip.maid_smart.angel_spear.mode_pass"
                        : "tooltip.maid_smart.angel_spear.mode_normal")
                .m_130940_(pass ? ChatFormatting.GOLD : ChatFormatting.GRAY));
    }

    /** R2049：服务器端每拍补满附魔，旧物品/指令给予也能到手满附魔。 */
    @Override
    public void m_6883_(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity,
                       int slot, boolean selected) {
        if (level != null && !level.f_46443_) {
            AngelWeaponEnchants.ensureFullEnchants(stack);
        }
        super.m_6883_(stack, level, entity, slot, selected);
    }
}
