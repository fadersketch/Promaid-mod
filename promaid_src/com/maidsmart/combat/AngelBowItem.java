package com.maidsmart.combat;

import com.maidsmart.angel.AngelArrowEntity;
import net.minecraft.ChatFormatting;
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
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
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

    /** R2045：旧耐久值仅保留兼容，注册时不再设置耐久上限。 */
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

    /** 当前是否处于连射模式（物品 NBT 标记）。 */
    public static boolean isRapid(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        CompoundTag tag = stack.m_41783_();
        return tag != null && tag.m_128471_(TAG_RAPID);
    }

    public static void setRapid(ItemStack stack, boolean rapid) {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        stack.m_41784_().m_128379_(TAG_RAPID, rapid);
    }

    public static boolean hasInfinity(ItemStack stack) {
        return stack != null && !stack.m_41619_()
                && EnchantmentHelper.m_44843_(Enchantments.f_44952_, stack) > 0;
    }

    /** R2049：自带满附魔（含无限）；旧调用名保留。 */
    public static void ensureInfinity(ItemStack stack) {
        AngelWeaponEnchants.ensureFullEnchants(stack);
    }

    public static void markRapidArrow(AbstractArrow arrow) {
        if (arrow == null) {
            return;
        }
        try {
            ((net.minecraft.world.entity.Entity) arrow).getPersistentData().m_128379_(TAG_RAPID_ARROW, true);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBowItem.markRapidArrow", ignored);
        }
    }

    public static boolean isRapidArrow(AbstractArrow arrow) {
        if (arrow == null) {
            return false;
        }
        try {
            return ((net.minecraft.world.entity.Entity) arrow).getPersistentData().m_128471_(TAG_RAPID_ARROW);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelBowItem.isRapidArrow", ignored);
            return false;
        }
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        AngelWeaponEnchants.ensureFullEnchants(stack);
        if (player.m_6144_()) {
            // R2054：潜行 + 右键只切换模式，拦截原版拉弓动作；非潜行才进入蓄力/连射。
            boolean rapid = !isRapid(stack);
            setRapid(stack, rapid);
            if (!level.f_46443_) {
                broadcastModeSwitch(level, player, rapid);
            }
            return InteractionResultHolder.m_19090_(stack);
        }
        player.m_6672_(hand);
        return InteractionResultHolder.m_19096_(stack);
    }

    @Override
    public void m_5929_(Level level, LivingEntity user, ItemStack stack, int remainingTicks) {
        if (level.f_46443_ || !(user instanceof Player player) || !isRapid(stack)) {
            return;
        }
        int usedTicks = this.m_8105_(stack) - remainingTicks;
        if (usedTicks < RAPID_DELAY_TICKS || m_40661_(usedTicks) < 1.0F) {
            return;
        }
        // 只走服务端生成箭矢；客户端负责使用动画与连射光效。
        if (level instanceof ServerLevel server) {
            fireRapidArrow(server, player, stack);
        }
    }

    @Override
    public void m_5551_(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (!(entity instanceof Player player)) {
            return;
        }
        AngelWeaponEnchants.ensureFullEnchants(stack);
        if (isRapid(stack)) {
            return; // 连射模式按住时已经逐发发射，松手不再补一箭
        }
        releaseNormalArrow(stack, level, player, timeLeft);
    }

    /** R2053：切换模式时给玩家 actionbar 提示、音效、粒子与挥手动画。 */
    private static void broadcastModeSwitch(Level level, Player player, boolean rapid) {
        player.m_5661_(Component.m_237115_(rapid
                ? "message.maid_smart.angel_bow.mode_rapid"
                : "message.maid_smart.angel_bow.mode_normal"), true);
        level.m_6263_(null, player.m_20185_(), player.m_20186_(), player.m_20189_(),
                SoundEvents.f_11871_, SoundSource.PLAYERS, 1.0F, rapid ? 1.6F : 0.8F);
        if (level instanceof ServerLevel server) {
            double x = player.m_20185_();
            double y = player.m_20186_() + 0.95D;
            double z = player.m_20189_();
            for (int i = 0; i < 18; i++) {
                double a = Math.PI * 2.0D * i / 18.0D;
                server.m_8767_(net.minecraft.core.particles.ParticleTypes.f_123810_,
                        x + Math.cos(a) * 0.75D, y + (i % 2) * 0.12D,
                        z + Math.sin(a) * 0.75D, 1, 0.02D, 0.02D, 0.02D, 0.01D);
            }
            server.m_8767_(rapid
                            ? net.minecraft.core.particles.ParticleTypes.f_175830_
                            : net.minecraft.core.particles.ParticleTypes.f_123796_,
                    x, y + 0.2D, z, rapid ? 14 : 10, 0.35D, 0.25D, 0.35D, 0.04D);
        }
        // R2065：切换动画由客户端扩展接管，不再额外挥手。
    }

    /**
     * R2052：普通蓄力射击改用自定义箭矢（速度 ×2、命中伤害与普通箭一致、最多存在 2 秒）。
     * 附魔、无限、创造拾取规则与原版 BowItem 保持一致。
     */
    private void releaseNormalArrow(ItemStack stack, Level level, Player player, int timeLeft) {
        boolean infinity = player.m_150110_().f_35937_
                || EnchantmentHelper.m_44843_(Enchantments.f_44952_, stack) > 0;
        ItemStack ammo = player.m_6298_(stack);
        boolean virtualAmmo = ammo.m_41619_();
        if (virtualAmmo) {
            // R2054：专武弓不再需要箭袋里的箭，空手持弓也能射出普通箭。
            ammo = new ItemStack(Items.f_42412_);
        }
        int usedTicks = this.m_8105_(stack) - timeLeft;
        float power = m_40661_(usedTicks);
        if ((double) power < 0.1) {
            return;
        }
        boolean creativeInfinity = virtualAmmo || (infinity && ammo.m_150930_(Items.f_42412_));
        if (!level.f_46443_) {
            Vec3 origin = bowOrigin(player);
            float[] aim = aimAngles(player, origin);
            // R2074：普通模式一次扇形散射 5 箭（±10°/±5°/0°）。
            float[] spread = {-10.0F, -5.0F, 0.0F, 5.0F, 10.0F};
            for (float yawOffset : spread) {
                AngelArrowEntity arrow = AngelArrowEntity.spawn((ServerLevel) level, player, ammo,
                        origin.f_82479_, origin.f_82480_, origin.f_82481_);
                arrow.m_37251_(player, aim[0], aim[1] + yawOffset, 0.0F,
                        power * 3.0F * ARROW_SPEED_MULTIPLIER, 1.0F);
                if (power == 1.0F) {
                    arrow.m_36762_(true);
                }
                arrow.setHoming(true);
                applyBowEnchants(arrow, stack, false);
                if (creativeInfinity || player.m_150110_().f_35937_
                        && (ammo.m_150930_(Items.f_42737_) || ammo.m_150930_(Items.f_42738_))) {
                    arrow.f_36705_ = AbstractArrow.Pickup.CREATIVE_ONLY;
                }
                level.m_7967_(arrow);
            }
            stack.m_41622_(1, player, p -> p.m_21190_(player.m_7655_()));
        }
        level.m_6263_(null, player.m_20185_(), player.m_20186_(), player.m_20189_(),
                SoundEvents.f_11687_, SoundSource.PLAYERS, 1.0F,
                1.0F / (level.m_213780_().m_188501_() * 0.4F + 1.2F) + power * 0.5F);
        if (!virtualAmmo && !creativeInfinity && !player.m_150110_().f_35937_) {
            ammo.m_41774_(1);
            if (ammo.m_41619_()) {
                player.m_150109_().m_36057_(ammo);
            }
        }
        player.m_36246_(net.minecraft.stats.Stats.f_12982_.m_12902_(this));
    }


    /** R2056：专武弓箭矢从弓/右手位置出膛。 */
    public static Vec3 bowOrigin(LivingEntity shooter) {
        double yaw = Math.toRadians(shooter.m_146908_());
        double fwdX = -Math.sin(yaw);
        double fwdZ = Math.cos(yaw);
        double rightX = -Math.cos(yaw);
        double rightZ = -Math.sin(yaw);
        return new Vec3(
                shooter.m_20185_() + fwdX * 0.45D + rightX * 0.32D,
                shooter.m_20188_() - 0.18D,
                shooter.m_20189_() + fwdZ * 0.45D + rightZ * 0.32D);
    }

    /** R2056：从弓位置指向视线远点，保证偏移出膛后仍汇聚准星。 */
    public static float[] aimAngles(LivingEntity shooter, Vec3 origin) {
        Vec3 eye = new Vec3(shooter.m_20185_(), shooter.m_20188_(), shooter.m_20189_());
        Vec3 look = shooter.m_20154_();
        Vec3 aim = eye.m_82549_(look.m_82490_(128.0D));
        Vec3 delta = aim.m_82546_(origin);
        double horiz = Math.sqrt(delta.f_82479_ * delta.f_82479_ + delta.f_82481_ * delta.f_82481_);
        float yaw = (float) (Math.toDegrees(Math.atan2(delta.f_82481_, delta.f_82479_)) - 90.0D);
        float pitch = (float) (-Math.toDegrees(Math.atan2(delta.f_82480_, horiz)));
        return new float[]{pitch, yaw};
    }

    public static Vec3 aimDirection(float pitch, float yaw) {
        double yr = Math.toRadians(yaw);
        double pr = Math.toRadians(pitch);
        return new Vec3(-Math.sin(yr) * Math.cos(pr), -Math.sin(pr),
                Math.cos(yr) * Math.cos(pr));
    }

    /** 原版弓的附魔结算（仅力量/冲击）；R2059 起不再附加火矢。 */
    public static void applyBowEnchants(AbstractArrow arrow, ItemStack bow, boolean intrinsic) {
        int power = EnchantmentHelper.m_44843_(Enchantments.f_44988_, bow);
        if (intrinsic) {
            power = Math.max(5, power);
        }
        if (power > 0) {
            arrow.m_36781_(arrow.m_36789_() + (double) power * 0.5D + 0.5D);
        }
        int punch = EnchantmentHelper.m_44843_(Enchantments.f_44989_, bow);
        if (intrinsic) {
            punch = Math.max(2, punch);
        }
        if (punch > 0) {
            arrow.m_36735_(punch);
        }
        if (arrow instanceof AngelArrowEntity angelArrow) {
            angelArrow.setFlameLevel(AngelWeaponEnchants.level(bow, "flame"));
        }
    }

    @Override
    public boolean m_5812_(ItemStack stack) {
        // R2079：特殊模式（速射）呈现附魔光泽；普通模式保持无光泽。
        return isRapid(stack);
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

    @Override
    public void m_7373_(ItemStack stack, Level level, java.util.List<Component> tooltip, TooltipFlag flag) {
        super.m_7373_(stack, level, tooltip, flag);
        boolean rapid = isRapid(stack);
        tooltip.add(Component.m_237115_(rapid
                ? "tooltip.maid_smart.angel_bow.mode_rapid"
                : "tooltip.maid_smart.angel_bow.mode_normal")
                .m_130940_(rapid ? ChatFormatting.GOLD : ChatFormatting.GRAY));
        if (!hasInfinity(stack)) {
            tooltip.add(Component.m_237115_("enchantment.minecraft.infinity").m_130940_(ChatFormatting.GRAY));
        }
    }

    @Override
    public boolean m_8120_(ItemStack stack) {
        return true;
    }

    @Override
    public void m_6883_(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity,
                       int slot, boolean selected) {
        if (level != null && !level.f_46443_) {
            AngelWeaponEnchants.ensureFullEnchants(stack);
        }
        super.m_6883_(stack, level, entity, slot, selected);
    }

    /** 玩家连射：每拍一发，沿视线方向、无重力、零散布，音高与天使机枪箭同款抖动。 */
    private static void fireRapidArrow(ServerLevel level, Player player, ItemStack bow) {
        ItemStack ammo = player.m_6298_(bow);
        if (ammo.m_41619_()) {
            // R2054：连射同样不要求背包有箭。
            ammo = new ItemStack(Items.f_42412_);
        }
        Vec3 origin = bowOrigin(player);
        float[] aim = aimAngles(player, origin);
        Vec3 dir = aimDirection(aim[0], aim[1]);
        AngelArrowEntity arrow = AngelArrowEntity.spawn(level, player, ammo,
                origin.f_82479_, origin.f_82480_, origin.f_82481_);
        arrow.m_6686_(dir.f_82479_, dir.f_82480_, dir.f_82481_,
                RAPID_SPEED * ARROW_SPEED_MULTIPLIER, 0.0F);
        arrow.m_36762_(true);
        arrow.m_20242_(true);
        arrow.setHoming(true);
        // R2049：内置满级力量/冲击/火矢；与物品上的实际附魔取最大值，不叠加两次。
        applyBowEnchants(arrow, bow, true);
        markRapidArrow(arrow);
        // 自带无限：不扣箭，也不允许捡回箭矢刷物品（与原版无限口径一致）。
        arrow.f_36705_ = AbstractArrow.Pickup.CREATIVE_ONLY;
        level.m_7967_(arrow);
        float pitch = 1.0F / (level.m_213780_().m_188501_() * 0.4F + 0.8F);
        level.m_5594_(null, player.m_20183_(), SoundEvents.f_11687_, SoundSource.PLAYERS, 1.0F, pitch);
        player.m_6674_(player.m_7655_());
    }
}
