package com.maidsmart.combat;

import com.maidsmart.angel.AngelArrowEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * R2043：内置移植弓（圣咏之弓 · 瑟弥雅）。
 *
 * <p>直接继承原版 {@link BowItem}，射击、蓄力、箭矢附魔沿用原版行为；
 * 开弓三档模型属性由客户端 {@code ItemProperties} 注册（见 PromaidClientSetup）。
 * R2045：专武不可破坏、自带无限；连射模式（附魔光效标记）下长按持续沿视线发射无重力直线机枪箭。
 * R2054：潜行 + 右键切换模式并拦截拉弓；普通模式箭矢自动追踪；无需背包备箭即可射击。
 */
public class AngelBowItem extends BowItem {

    /** R2045：旧耐久值仅保留兼容，注册时由 UNBREAKABLE 组件保证不可破坏。 */
    public static final int DURABILITY = 384;
    /** R2059：专武弓统一蓄力时长（20 拍 = 1 秒，与女仆拉弓动画同长）。 */
    public static final int CHARGE_TICKS = 20;
    /** R2056：连射必须等玩家蓄力完成（20 拍）后才触发。 */
    public static final int RAPID_DELAY_TICKS = CHARGE_TICKS;
    public static final float RAPID_SPEED = 3.0F;
    /** R2052：专武弓射出的自定义箭矢飞行速度 ×2。 */
    public static final float ARROW_SPEED_MULTIPLIER = 2.0F;
    private static final String TAG_RAPID = "AngelRapid";
    /** R2049：服务器端标记，用于连射箭取消无敌帧与命中后收箭。 */
    public static final String TAG_RAPID_ARROW = "PromaidRapidArrow";

    public AngelBowItem(Properties properties) {
        super(properties);
    }

    /** 当前是否处于连射模式（物品自定义数据标记）。 */
    public static boolean isRapid(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            return data != null && data.copyTag().getBoolean(TAG_RAPID);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBowItem.isRapid", ignored);
            return false;
        }
    }

    public static void setRapid(ItemStack stack, boolean rapid) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        try {
            CustomData data = stack.get(DataComponents.CUSTOM_DATA);
            CompoundTag tag = data == null ? new CompoundTag() : data.copyTag();
            tag.putBoolean(TAG_RAPID, rapid);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBowItem.setRapid", ignored);
        }
    }

    public static boolean hasInfinity(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        for (Holder<Enchantment> holder : stack.getEnchantments().keySet()) {
            if (holder.is(Enchantments.INFINITY)) {
                return true;
            }
        }
        return false;
    }

    /** R2049：自带满附魔（含无限）；旧调用名保留。 */
    public static void ensureInfinity(ItemStack stack, HolderLookup.Provider registries) {
        AngelWeaponEnchants.ensureFullEnchants(stack, registries);
    }

    public static void markRapidArrow(AbstractArrow arrow) {
        if (arrow == null) {
            return;
        }
        try {
            ((net.minecraft.world.entity.Entity) arrow).getPersistentData().putBoolean(TAG_RAPID_ARROW, true);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBowItem.markRapidArrow", ignored);
        }
    }

    public static boolean isRapidArrow(AbstractArrow arrow) {
        if (arrow == null) {
            return false;
        }
        try {
            return ((net.minecraft.world.entity.Entity) arrow).getPersistentData().getBoolean(TAG_RAPID_ARROW);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBowItem.isRapidArrow", ignored);
            return false;
        }
    }

    public static void ensureInfinity(ItemStack stack, Level level) {
        if (level != null) {
            ensureInfinity(stack, level.registryAccess());
        }
    }

    /** R2052：普通蓄力射击改用自定义箭矢，附魔/穿透/拾取由原版箭矢构造器接管。 */
    @Override
    protected Projectile createProjectile(Level level, LivingEntity shooter, ItemStack weapon,
                                          ItemStack ammo, boolean crit) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return super.createProjectile(level, shooter, weapon, ammo, crit);
        }
        net.minecraft.world.phys.Vec3 origin = bowOrigin(shooter);
        AngelArrowEntity arrow = AngelArrowEntity.spawn(serverLevel, shooter, ammo, weapon,
                origin.x, origin.y, origin.z);
        arrow.setHoming(true);
        if (crit) {
            arrow.setCritArrow(true);
        }
        return arrow;
    }

    @Override
    protected void shootProjectile(LivingEntity shooter, Projectile projectile, int index,
                                   float velocity, float inaccuracy, float yawOffset,
                                   net.minecraft.world.entity.LivingEntity target) {
        Vec3 origin = bowOrigin(shooter);
        float[] aim = aimAngles(shooter, origin);
        Vec3 dir = aimDirection(aim[0], aim[1] + yawOffset);
        projectile.shoot(dir.x, dir.y, dir.z,
                velocity * ARROW_SPEED_MULTIPLIER, inaccuracy);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        AngelWeaponEnchants.ensureFullEnchants(stack, level);
        if (player.isShiftKeyDown()) {
            // R2054：潜行 + 右键只切换模式，拦截原版拉弓动作；非潜行才进入蓄力/连射。
            boolean rapid = !isRapid(stack);
            setRapid(stack, rapid);
            if (!level.isClientSide) {
                broadcastModeSwitch(level, player, rapid);
            }
            return InteractionResultHolder.success(stack);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void onUseTick(Level level, LivingEntity user, ItemStack stack, int remainingTicks) {
        if (!(level instanceof ServerLevel server) || !(user instanceof Player player) || !isRapid(stack)) {
            return;
        }
        int usedTicks = this.getUseDuration(stack, user) - remainingTicks;
        if (usedTicks < RAPID_DELAY_TICKS || getPowerForTime(usedTicks) < 1.0F) {
            return;
        }
        fireRapidArrow(server, player, stack);
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (!(entity instanceof Player player)) {
            return;
        }
        AngelWeaponEnchants.ensureFullEnchants(stack, level);
        if (isRapid(stack)) {
            return; // 连射模式按住时已经逐发发射，松手不再补一箭
        }
        int usedTicks = this.getUseDuration(stack, entity) - timeLeft;
        float power = getPowerForTime(usedTicks);
        if ((double) power < 0.1D) {
            return;
        }
        ItemStack ammo = player.getProjectile(stack);
        if (ammo.isEmpty()) {
            // R2054：专武弓不再需要箭袋里的箭，空手持弓也能射出普通箭。
            ammo = new ItemStack(Items.ARROW);
        }
        if (level instanceof ServerLevel server) {
            java.util.List<ItemStack> projectiles = draw(stack, ammo, player);
            if (!projectiles.isEmpty()) {
                ItemStack spreadAmmo = ammo.copy();
                this.shoot(server, player, player.getUsedItemHand(), stack, projectiles,
                        power * 3.0F, 1.0F, power == 1.0F, null);
                // R2074：普通模式额外扇形散射 4 箭，共 5 箭；不额外消耗弹药/耐久。
                for (float yawOffset : new float[]{-10.0F, -5.0F, 5.0F, 10.0F}) {
                    Projectile extra = this.createProjectile(server, player, stack,
                            spreadAmmo, power == 1.0F);
                    this.shootProjectile(player, extra, 1, power * 3.0F, 1.0F,
                            yawOffset, null);
                    if (extra instanceof AbstractArrow extraArrow) {
                        extraArrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
                    }
                    server.addFreshEntity(extra);
                }
            }
        }
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.0F,
                1.0F / (level.getRandom().nextFloat() * 0.4F + 1.2F) + power * 0.5F);
        player.awardStat(net.minecraft.stats.Stats.ITEM_USED.get(this));
    }


    /** R2056：专武弓箭矢从弓/右手位置出膛。 */
    public static Vec3 bowOrigin(LivingEntity shooter) {
        double yaw = Math.toRadians(shooter.getYRot());
        double fwdX = -Math.sin(yaw);
        double fwdZ = Math.cos(yaw);
        double rightX = -Math.cos(yaw);
        double rightZ = -Math.sin(yaw);
        return new Vec3(
                shooter.getX() + fwdX * 0.45D + rightX * 0.32D,
                shooter.getEyeY() - 0.18D,
                shooter.getZ() + fwdZ * 0.45D + rightZ * 0.32D);
    }

    /** R2056：从弓位置指向视线远点，保证偏移出膛后仍汇聚准星。 */
    public static float[] aimAngles(LivingEntity shooter, Vec3 origin) {
        Vec3 eye = new Vec3(shooter.getX(), shooter.getEyeY(), shooter.getZ());
        Vec3 look = shooter.getLookAngle();
        Vec3 aim = eye.add(look.scale(128.0D));
        Vec3 delta = aim.subtract(origin);
        double horiz = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0D);
        float pitch = (float) (-Math.toDegrees(Math.atan2(delta.y, horiz)));
        return new float[]{pitch, yaw};
    }

    public static Vec3 aimDirection(float pitch, float yaw) {
        double yr = Math.toRadians(yaw);
        double pr = Math.toRadians(pitch);
        return new Vec3(-Math.sin(yr) * Math.cos(pr), -Math.sin(pr),
                Math.cos(yr) * Math.cos(pr));
    }

    /** R2053：切换模式时给玩家 actionbar 提示、音效、粒子与挥手动画。 */
    private static void broadcastModeSwitch(Level level, Player player, boolean rapid) {
        player.displayClientMessage(Component.translatable(rapid
                ? "message.maid_smart.angel_bow.mode_rapid"
                : "message.maid_smart.angel_bow.mode_normal"), true);
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        server.playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP,
                SoundSource.PLAYERS, 1.0F, rapid ? 1.6F : 0.8F);
        double x = player.getX();
        double y = player.getY() + 0.95D;
        double z = player.getZ();
        for (int i = 0; i < 18; i++) {
            double a = Math.PI * 2.0D * i / 18.0D;
            server.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,
                    x + Math.cos(a) * 0.75D, y + (i % 2) * 0.12D,
                    z + Math.sin(a) * 0.75D, 1, 0.02D, 0.02D, 0.02D, 0.01D);
        }
        server.sendParticles(rapid
                        ? net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK
                        : net.minecraft.core.particles.ParticleTypes.CLOUD,
                x, y + 0.2D, z, rapid ? 14 : 10, 0.35D, 0.25D, 0.35D, 0.04D);
        // R2065：切换动画由客户端扩展接管，不再额外挥手。
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        // R2079：特殊模式（速射）呈现附魔光泽；普通模式保持无光泽。
        return isRapid(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context,
                                java.util.List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        boolean rapid = isRapid(stack);
        tooltip.add(Component.translatable(rapid
                ? "tooltip.maid_smart.angel_bow.mode_rapid"
                : "tooltip.maid_smart.angel_bow.mode_normal")
                .withStyle(rapid ? ChatFormatting.GOLD : ChatFormatting.GRAY));
        if (!hasInfinity(stack)) {
            tooltip.add(Component.translatable("enchantment.minecraft.infinity")
                    .withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity,
                              int slot, boolean selected) {
        if (level != null && !level.isClientSide) {
            AngelWeaponEnchants.ensureFullEnchants(stack, level);
        }
        super.inventoryTick(stack, level, entity, slot, selected);
    }

    /** 玩家连射：每拍一发，沿视线方向、无重力、零散布，音高与天使机枪箭同款抖动。 */
    private static void fireRapidArrow(ServerLevel level, Player player, ItemStack bow) {
        ItemStack ammo = player.getProjectile(bow);
        if (ammo.isEmpty()) {
            // R2054：连射同样不要求背包有箭。
            ammo = new ItemStack(Items.ARROW);
        }
        AngelWeaponEnchants.ensureFullEnchants(bow, level);
        Vec3 origin = bowOrigin(player);
        float[] aim = aimAngles(player, origin);
        Vec3 dir = aimDirection(aim[0], aim[1]);
        AngelArrowEntity arrow = AngelArrowEntity.spawn(level, player, ammo, bow,
                origin.x, origin.y, origin.z);
        arrow.shoot(dir.x, dir.y, dir.z, RAPID_SPEED * ARROW_SPEED_MULTIPLIER, 0.0F);
        arrow.setCritArrow(true);
        arrow.setNoGravity(true);
        arrow.setHoming(true);
        markRapidArrow(arrow);
        // 自带无限：不扣箭，也不允许捡回箭矢刷物品（与原版无限口径一致）。
        arrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
        level.addFreshEntity(arrow);
        float pitch = 1.0F / (level.getRandom().nextFloat() * 0.4F + 0.8F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.0F, pitch);
        player.swing(player.getUsedItemHand());
    }
}
