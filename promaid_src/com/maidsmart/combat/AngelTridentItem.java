package com.maidsmart.combat;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import com.maidsmart.angel.AngelParticles;
import com.maidsmart.angel.AngelVfx;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * R2065：第四件天使专武「逆潮之戟 · 涅瑞尔」（Nereus）。R2066 更名。
 *
 * <p>底子是激流三叉戟：继承 {@link TridentItem} 的三叉戟近战/投掷物品口径，
 * 额外附加天使专武满附魔与触及距离。特殊能力：激流突进无需雨天或水域、没有冷却；
 * 潜行 + 右键切换「潮汐模式」，右键即时无冷却突进（不需要蓄力），并获得海豚的恩惠、
 * 水下呼吸与灭火。普通模式仍可长按右键蓄力后松开触发激流突进，同样无冷却、无需雨天。
 */
public class AngelTridentItem extends TridentItem {

    public static final int DURABILITY = 2031;
    public static final float ATTACK_DAMAGE_BONUS = 8.0F;
    public static final float ATTACK_SPEED = -2.9F;
    public static final double TRIDENT_REACH_BONUS = 1.5D;
    public static final UUID TRIDENT_REACH_ID = UUID.fromString("1a7c5e92-4b3f-4d6a-9f2e-7c8b9a0d1e2f");
    public static final int THROW_THRESHOLD = 10;
    public static final int SPIN_TICKS = 20;
    public static final int TIDE_SPIN_TICKS = 26;
    public static final float TIDE_POWER_MULTIPLIER = 1.25F;
    public static final int TIDE_DOLPHIN_TICKS = 100;
    public static final int TIDE_BREATH_TICKS = 120;

    private final Multimap<Attribute, AttributeModifier> defaultModifiers;

    /** R2070：玩家激流突进期间的白莲路径状态（WeakHashMap 随玩家离线自动清理）。 */
    private static final Map<Player, TrailState> PLAYER_TRAILS = new WeakHashMap<>();

    private static final class TrailState {
        double lastX, lastY, lastZ;
        int ticksLeft;
        int patternIndex;

        TrailState(double x, double y, double z, int ticks) {
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
            this.ticksLeft = ticks;
        }
    }

    public AngelTridentItem(Properties properties) {
        super(properties);
        ImmutableMultimap.Builder<Attribute, AttributeModifier> builder = ImmutableMultimap.builder();
        builder.put(Attributes.f_22281_, new AttributeModifier(f_41374_, "Weapon modifier",
                ATTACK_DAMAGE_BONUS, AttributeModifier.Operation.ADDITION));
        builder.put(Attributes.f_22283_, new AttributeModifier(f_41375_, "Weapon modifier",
                ATTACK_SPEED, AttributeModifier.Operation.ADDITION));
        builder.put(net.minecraftforge.common.ForgeMod.ENTITY_REACH.get(),
                new AttributeModifier(TRIDENT_REACH_ID, "Angel trident reach",
                        TRIDENT_REACH_BONUS, AttributeModifier.Operation.ADDITION));
        this.defaultModifiers = builder.build();
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (player.m_6144_()) {
            boolean tide = AngelWeaponModes.toggleTridentTide(stack);
            if (!level.f_46443_) {
                AngelWeaponModes.broadcastModeSwitch(level, player, "trident", tide);
            }
            return InteractionResultHolder.m_19090_(stack);
        }
        if (AngelWeaponModes.isTridentTide(stack)) {
            // 潮汐模式：右键立即无冷却突进，不要求雨天/水域，也不进入蓄力。
            if (!level.f_46443_ && level instanceof ServerLevel server) {
                launchRiptide(server, player, stack, true);
            }
            return InteractionResultHolder.m_19096_(stack);
        }
        // 普通模式：右键蓄力（≥10 拍松开触发激流突进）；不走原版雨天/水域门槛。
        player.m_6672_(hand);
        return InteractionResultHolder.m_19096_(stack);
    }

    @Override
    public void m_5551_(ItemStack stack, Level level, LivingEntity user, int remainingTicks) {
        if (!(user instanceof Player player)) {
            return;
        }
        int usedTicks = m_8105_(stack) - remainingTicks;
        if (usedTicks < THROW_THRESHOLD) {
            return;
        }
        if (!level.f_46443_ && level instanceof ServerLevel server) {
            // 无冷却、无需雨天/水域：松开即激流突进（不投掷三叉戟、不加冷却）。
            launchRiptide(server, player, stack, AngelWeaponModes.isTridentTide(stack));
        }
    }

    @Override
    public int m_8105_(ItemStack stack) {
        return 72000;
    }

    @Override
    public UseAnim m_6164_(ItemStack stack) {
        return UseAnim.SPEAR;
    }

    /** 激流突进：不检查天气/水域/冷却；潮汐模式威力 ×1.25、旋转时间更长并附加潮汐祝福。 */
    private static void launchRiptide(ServerLevel level, Player player, ItemStack stack, boolean tide) {
        if (player.m_5833_() || player.m_20159_() || player.m_21255_()) {
            return;
        }
        int lvl = Math.max(3, Math.max(0, AngelWeaponEnchants.level(stack, "riptide")));
        float power = 3.0F * (1.0F + lvl) / 4.0F;
        if (tide) {
            power *= TIDE_POWER_MULTIPLIER;
        }
        Vec3 look = player.m_20154_().m_82541_();
        player.m_5997_(look.f_82479_ * power, look.f_82480_ * power, look.f_82481_ * power);
        player.f_19864_ = true;
        if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.f_8906_.m_9829_(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
        int spinTicks = tide ? TIDE_SPIN_TICKS : SPIN_TICKS;
        player.m_204079_(spinTicks);
        PLAYER_TRAILS.put(player, new TrailState(player.m_20185_(), player.m_20186_(),
                player.m_20189_(), spinTicks + 2));
        if (player.m_20096_()) {
            player.m_6478_(MoverType.SELF, new Vec3(0.0D, 1.1999999284744263D, 0.0D));
        }
        SoundEvent sound = lvl >= 3 ? SoundEvents.f_12519_
                : (lvl == 2 ? SoundEvents.f_12518_ : SoundEvents.f_12517_);
        level.m_6263_(null, player.m_20185_(), player.m_20186_(), player.m_20189_(),
                sound, SoundSource.PLAYERS, 1.0F, tide ? 1.15F : 1.0F);
        double x = player.m_20185_();
        double y = player.m_20186_();
        double z = player.m_20189_();
        int ring = tide ? 32 : 20;
        for (int i = 0; i < ring; i++) {
            double a = Math.PI * 2.0D * i / ring;
            double r = (tide ? 1.05D : 0.8D) + (i % 3) * 0.10D;
            AngelVfx.send(level, AngelParticles.GUST.get(),
                    x + Math.cos(a) * r, y + 0.15D, z + Math.sin(a) * r,
                    1, 0.04D, 0.02D, 0.04D, 0.02D);
        }
        AngelVfx.send(level, ParticleTypes.f_123796_, x, y + 0.25D, z,
                tide ? 24 : 14, 0.55D, 0.25D, 0.55D, 0.06D);
        AngelVfx.send(level, ParticleTypes.f_123810_, x, y + 0.65D, z,
                tide ? 16 : 8, 0.35D, 0.35D, 0.35D, 0.06D);
        if (tide) {
            player.m_20095_();
            applyEffect(player, "dolphins_grace", TIDE_DOLPHIN_TICKS, 0);
            applyEffect(player, "water_breathing", TIDE_BREATH_TICKS, 0);
        }
    }

    /** R2070：服务端每 tick 推进玩家三叉戟激流路径白莲小路。 */
    public static void tickPlayerTrail(Player player) {
        if (player == null || !(player.m_9236_() instanceof ServerLevel level)
                || level.f_46443_) {
            return;
        }
        TrailState trail = PLAYER_TRAILS.get(player);
        if (trail == null) {
            return;
        }
        if (!player.m_6084_() || !player.m_21209_() || --trail.ticksLeft <= 0) {
            PLAYER_TRAILS.remove(player);
            return;
        }
        double x = player.m_20185_();
        double y = player.m_20186_();
        double z = player.m_20189_();
        double dx = x - trail.lastX;
        double dy = y - trail.lastY;
        double dz = z - trail.lastZ;
        if (dx * dx + dy * dy + dz * dz >= 0.02D) {
            trail.patternIndex = AngelWeaponHitEffects.spawnTridentLotusTrail(level,
                    trail.lastX, trail.lastY, trail.lastZ, x, y, z,
                    trail.patternIndex);
            trail.lastX = x;
            trail.lastY = y;
            trail.lastZ = z;
        }
    }

    private static void applyEffect(Player player, String id, int ticks, int amplifier) {
        MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(new ResourceLocation("minecraft", id));
        if (effect != null) {
            player.m_7292_(new MobEffectInstance(effect, ticks, amplifier, false, true));
        }
    }

    @Override
    public boolean m_7579_(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        stack.m_41622_(1, attacker, user -> user.m_21166_(EquipmentSlot.MAINHAND));
        AngelWeaponEnchants.applyMissingFireAspect(target, stack);
        int missingKnockback = AngelWeaponEnchants.missingKnockback(stack);
        if (missingKnockback > 0 && attacker != null && target != null) {
            float yaw = attacker.m_146908_() * ((float) Math.PI / 180.0F);
            target.m_147240_(missingKnockback * 0.5F,
                    net.minecraft.util.Mth.m_14031_(yaw), -net.minecraft.util.Mth.m_14089_(yaw));
        }
        return true;
    }

    @Override
    public Multimap<Attribute, AttributeModifier> m_7167_(EquipmentSlot slot) {
        return slot == EquipmentSlot.MAINHAND ? defaultModifiers : super.m_7167_(slot);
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

    @Override
    public boolean m_5812_(ItemStack stack) {
        // R2079：特殊模式（潮汐）呈现附魔光泽；普通模式保持无光泽。
        return AngelWeaponModes.isTridentTide(stack);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, java.util.List<Component> tooltip,
                        TooltipFlag flag) {
        super.m_7373_(stack, level, tooltip, flag);
        boolean tide = AngelWeaponModes.isTridentTide(stack);
        tooltip.add(Component.m_237115_(tide
                        ? "tooltip.maid_smart.angel_trident.mode_tide"
                        : "tooltip.maid_smart.angel_trident.mode_normal")
                .m_130940_(tide ? ChatFormatting.AQUA : ChatFormatting.GRAY));
    }

    @Override
    public void m_6883_(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        if (level != null && !level.f_46443_) {
            AngelWeaponEnchants.ensureFullEnchants(stack);
        }
        super.m_6883_(stack, level, entity, slot, selected);
    }
}
