package com.maidsmart.combat;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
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
import net.minecraft.world.item.Vanishable;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * R2043：内置移植重锤（宣判之锤 · 迦铎尔）。
 *
 * <p>对应 1.21.1 原版重锤的 1.20.1 移植：主手 5 点攻击加成、-3.4 攻速、500 耐久；
 * 下落超过 1.5 格时按原版三段公式追加伤害，命中后播放砸击音效、对 3.5 格内
 * 其他生物施加击退冲击波并清零坠落距离（坠落加成在 {@link AngelWeaponEvents} 结算）。
 */
public class AngelMaceItem extends Item implements Vanishable {

    public static final float ATTACK_DAMAGE = 5.0F;
    public static final float ATTACK_SPEED = -3.4F;
    public static final float SMASH_FALL_THRESHOLD = 1.5F;
    public static final double SMASH_KNOCKBACK_RADIUS = 3.5D;
    private static final double SMASH_KNOCKBACK_POWER = 0.7D;
    /** R2054：专武锤额外攻击距离，让近战判定更容易命中。 */
    public static final double MACE_REACH_BONUS = 1.5D;
    public static final UUID MACE_REACH_ID = UUID.fromString("6f2a4c1e-8b3d-4f5a-9c7e-1d2b3a4c5d6e");
    /** R2052/R2054：右击风暴技能冷却（5 秒）与起跳初速。 */
    public static final int STORM_COOLDOWN_TICKS = 100;
    public static final double STORM_LAUNCH_Y = 1.25D;

    private final Multimap<Attribute, AttributeModifier> defaultModifiers;

    public AngelMaceItem(Properties properties) {
        super(properties);
        ImmutableMultimap.Builder<Attribute, AttributeModifier> builder = ImmutableMultimap.builder();
        builder.put(Attributes.f_22281_, new AttributeModifier(f_41374_, "Weapon modifier",
                ATTACK_DAMAGE, AttributeModifier.Operation.ADDITION));
        builder.put(Attributes.f_22283_, new AttributeModifier(f_41375_, "Weapon modifier",
                ATTACK_SPEED, AttributeModifier.Operation.ADDITION));
        builder.put(net.minecraftforge.common.ForgeMod.ENTITY_REACH.get(),
                new AttributeModifier(MACE_REACH_ID, "Angel mace reach",
                        MACE_REACH_BONUS, AttributeModifier.Operation.ADDITION));
        this.defaultModifiers = builder.build();
    }

    /** 1.21.1 原版重锤下落加成三段（不封顶）。 */
    public static float fallBonus(float fall) {
        if (fall <= 3.0F) {
            return 4.0F * fall;
        }
        if (fall <= 8.0F) {
            return 12.0F + 2.0F * (fall - 3.0F);
        }
        return 22.0F + (fall - 8.0F);
    }

    public static boolean canSmashAttack(LivingEntity entity) {
        return entity.f_19789_ > SMASH_FALL_THRESHOLD && !entity.m_21255_();
    }

    /** R2052：玩家手持或攻击模式女仆手持专武重锤时免疫坠落伤害。 */
    public static boolean preventsFallDamage(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        boolean held = entity.m_21205_().m_41720_() instanceof AngelMaceItem
                || entity.m_21206_().m_41720_() instanceof AngelMaceItem;
        if (!held) {
            return false;
        }
        if (entity instanceof Player) {
            return true;
        }
        return entity instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                && com.maidsmart.task.MaidWorkTags.isAttackTask(maid);
    }

    /** R2052：右键在脚下生成风暴把自己顶起，3 秒冷却。 */
    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (player.m_6144_()) {
            // R2063：潜行 + 右键切换特殊模式，不触发风弹也不吃冷却。
            boolean special = AngelWeaponModes.toggleMaceSpecial(stack);
            if (!level.f_46443_) {
                AngelWeaponModes.broadcastModeSwitch(level, player, "mace", special);
            }
            return InteractionResultHolder.m_19090_(stack);
        }
        if (player.m_36335_().m_41519_(this)) {
            return InteractionResultHolder.m_19098_(stack);
        }
        if (!level.f_46443_ && level instanceof ServerLevel server) {
            launchStorm(server, player);
            player.m_36335_().m_41524_(this, AngelWeaponModes.maceStormCooldownTicks(stack));
        }
        return InteractionResultHolder.m_19096_(stack);
    }

    private static void launchStorm(ServerLevel level, Player player) {
        Vec3 v = player.m_20184_();
        double up = Math.max(v.f_82480_, STORM_LAUNCH_Y);
        player.m_20256_(new Vec3(v.f_82479_, up, v.f_82481_));
        player.f_19864_ = true;
        if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.f_8906_.m_9829_(
                    new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
        double x = player.m_20185_();
        double y = player.m_20186_();
        double z = player.m_20189_();
        for (int i = 0; i < 24; i++) {
            double a = Math.PI * 2.0D * i / 24.0D;
            double r = 0.45D + (i % 3) * 0.12D;
            com.maidsmart.angel.AngelVfx.send(level, com.maidsmart.angel.AngelParticles.GUST.get(),
                    x + Math.cos(a) * r, y + 0.08D, z + Math.sin(a) * r,
                    1, 0.02D, 0.02D, 0.02D, 0.01D);
        }
        com.maidsmart.angel.AngelVfx.send(level, com.maidsmart.angel.AngelParticles.GUST.get(),
                x, y + 0.25D, z, 10, 0.35D, 0.25D, 0.35D, 0.05D);
        com.maidsmart.angel.AngelVfx.send(level, net.minecraft.core.particles.ParticleTypes.f_123796_,
                x, y + 0.10D, z, 16, 0.55D, 0.10D, 0.55D, 0.04D);
        level.m_5594_(null, player.m_20183_(),
                MaidMaceSmashBehavior.trialSound("wind_charge", SoundEvents.f_12313_),
                SoundSource.PLAYERS, 1.0F, 0.9F);
    }

    @Override
    public boolean m_6777_(net.minecraft.world.level.block.state.BlockState state, Level level,
                           BlockPos pos, Player player) {
        return !player.m_7500_();
    }

    @Override
    public boolean m_7579_(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        float aoeFall = attacker == null ? 0.0F : attacker.f_19789_;
        boolean smash = attacker != null && canSmashAttack(attacker);
        boolean special = AngelWeaponModes.isMaceSpecial(stack);
        stack.m_41622_(1, attacker, user -> user.m_21166_(EquipmentSlot.MAINHAND));
        if (attacker != null && target != null
                && attacker.m_9236_() instanceof ServerLevel serverLevel) {
            if (smash && attacker instanceof Player player) {
                float fall = attacker.f_19789_;
                if (attacker.m_20096_()) {
                    serverLevel.m_6263_(null, attacker.m_20185_(), attacker.m_20186_(), attacker.m_20189_(),
                            SoundEvents.f_12316_, SoundSource.PLAYERS, 1.0F, 1.0F);
                } else {
                    serverLevel.m_6263_(null, attacker.m_20185_(), attacker.m_20186_(), attacker.m_20189_(),
                            SoundEvents.f_12313_, SoundSource.PLAYERS, 1.0F, 1.0F);
                }
                smashKnockback(serverLevel, player, target, fall);
                attacker.f_19789_ = 0.0F;
            }
            // R2065：特殊模式的风爆不再要求最低下落高度；普通模式仍只在砸击时触发。
            if (smash || special) {
                int windBurst = AngelWeaponEnchants.effectiveWindBurstLevel(stack);
                if (windBurst > 0) {
                    windBurstBounce(serverLevel, attacker, windBurst);
                }
            }
        }
        AngelWeaponEnchants.applyMissingFireAspect(target, stack);
        int missingKnockback = AngelWeaponEnchants.missingKnockback(stack);
        if (missingKnockback > 0 && attacker != null && target != null) {
            float yaw = attacker.m_146908_() * ((float) Math.PI / 180.0F);
            target.m_147240_(missingKnockback * 0.5F,
                    net.minecraft.util.Mth.m_14031_(yaw), -net.minecraft.util.Mth.m_14089_(yaw));
        }
        if (target != null && attacker != null
                && attacker.m_9236_() instanceof ServerLevel serverLevel
                && AngelWeaponModes.isMaceSpecial(stack)) {
            float aoe = (float) attacker.m_21133_(Attributes.f_22281_);
            if (attacker instanceof Player && aoeFall > SMASH_FALL_THRESHOLD
                    && !attacker.m_21255_()) {
                aoe += fallBonus(aoeFall);
                aoe += AngelWeaponEnchants.maceDensityTotalBonus(stack, aoeFall);
            }
            AngelWeaponModes.applyMaceAoe(serverLevel, attacker, target, stack, aoe);
        }
        return true;
    }

    /** 1.20.1 无原生风爆：专武砸击命中后按满级风爆把攻击者弹起。 */
    private static void windBurstBounce(ServerLevel level, LivingEntity attacker, int lv) {
        Vec3 v = attacker.m_20184_();
        double want = Math.min(1.8D, 1.0D + 0.2D * (lv - 1));
        double up = Math.max(Math.max(0.0D, v.f_82480_), want);
        attacker.m_20256_(new Vec3(v.f_82479_ * 0.3D, up, v.f_82481_ * 0.3D));
        attacker.f_19864_ = true;
        if (attacker instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.f_8906_.m_9829_(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(sp));
        }
        com.maidsmart.angel.AngelVfx.send(level, com.maidsmart.angel.AngelParticles.GUST.get(),
                attacker.m_20185_(), attacker.m_20186_() + 0.5D, attacker.m_20189_(),
                6, 0.4D, 0.3D, 0.4D, 0.1D);
        level.m_5594_(null, attacker.m_20183_(), SoundEvents.f_12313_,
                SoundSource.PLAYERS, 1.0F, 1.2F);
    }

    private static void smashKnockback(ServerLevel level, Player attacker, Entity center, float fall) {
        level.m_46796_(2013, center.m_20183_(), 750);
        double multiplier = fall > 5.0F ? 2.0D : 1.0D;
        for (LivingEntity target : level.m_45976_(LivingEntity.class,
                center.m_20191_().m_82400_(SMASH_KNOCKBACK_RADIUS))) {
            if (target.m_5833_() || target == attacker || target == center) {
                continue;
            }
            Vec3 offset = target.m_20182_().m_82546_(center.m_20182_());
            double length = offset.m_82553_();
            if (length <= 1.0E-4D || length > SMASH_KNOCKBACK_RADIUS) {
                continue;
            }
            double power = (SMASH_KNOCKBACK_RADIUS - length) * SMASH_KNOCKBACK_POWER
                    * multiplier * (1.0D - target.m_21133_(Attributes.f_22278_));
            if (power <= 0.0D) {
                continue;
            }
            Vec3 dir = offset.m_82490_(1.0D / length);
            target.m_5997_(dir.f_82479_ * power, 0.7D, dir.f_82481_ * power);
        }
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

    @Override
    public boolean m_5812_(ItemStack stack) {
        // R2079：特殊模式（风爆）呈现附魔光泽；普通模式保持无光泽。
        return AngelWeaponModes.isMaceSpecial(stack);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, java.util.List<Component> tooltip,
                        TooltipFlag flag) {
        super.m_7373_(stack, level, tooltip, flag);
        boolean special = AngelWeaponModes.isMaceSpecial(stack);
        tooltip.add(Component.m_237115_(special
                        ? "tooltip.maid_smart.angel_mace.mode_special"
                        : "tooltip.maid_smart.angel_mace.mode_normal")
                .m_130940_(special ? ChatFormatting.GOLD : ChatFormatting.GRAY));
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
