package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * R1884：长矛蓄力期间「副手盾」的被动格挡。
 *
 * <p>TLM 1.5.4 的枪械模式能一边举盾一边开枪，是因为枪械走模组自己的射击 API、**不占原版
 * 「使用物品」槽**，{@code MaidUseShieldTask} 就能用副手盾占住这个槽。长矛外模 的蓄力
 * 恰恰要占这个槽（{@code startUsingItem(MAIN_HAND)} + 钉住使用进度），所以原版
 * {@code isBlocking()} 在蓄力期间恒 false，盾举不起来、也挡不住。
 *
 * <p>这里不去抢槽位：长矛照常蓄力，副手的盾按原版口径做一次**被动格挡**——来源在正面、
 * 不是 {@code bypasses_shield} 时吃掉这一记，并按原版 {@code hurtCurrentlyUsedShield}
 * 扣盾耐久、播格挡音效。女仆与天使共用（天使本身就是 {@link EntityMaid}）。
 *
 * <p>R1886：口径按需求方逐档定：
 * <ul>
 *   <li><b>天使 · 玩家切磋</b>：1 段只在长矛冲锋期间；2~3 段不被动举盾（与老版本一致）；
 *       4~9 段整段。正面判定，每次命中 1/3 概率失效；</li>
 *   <li><b>天使 · 非切磋</b>：1 段冲锋期间 / 2 段非激流 / 3~9 段整段，全方位、不失效；</li>
 *   <li><b>女仆 · 长矛蓄力 / 长矛空袭</b>：副手有盾就时刻全方位被动举盾，不失效。</li>
 * </ul>
 * R1884 的旧口径是「长矛蓄力期间正面全免」，结果创造玩家拿普通剑 / 寰宇支配之剑平A
 * 完全打不到（事件在 {@code hurt} 之前就被取消），右键 AOE 因为没有来源坐标反而能打进去。
 * 现在 1~3 段不再被动免伤，平A 正常进 {@code hurt}。
 *
 * <p>1.20.1 的 {@code ItemCooldowns} 只在 {@code Player} 上，女仆侧没有冷却可查；Neo 树
 * （1.21.1）保留冷却判断。盾打碎后自然从副手消失，不影响口径。
 */
@Mod.EventBusSubscriber(modid = "promaid")
public final class SpearShieldGuard {

    /** 原版 {@code DamageTypeTags.BYPASSES_SHIELD}（按资源位置取，避免 SRG/Mojmap 名差异） */
    private static final TagKey<DamageType> BYPASSES_SHIELD = TagKey.m_203882_(
            Registries.f_268580_,
            new ResourceLocation("minecraft", "bypasses_shield"));

    /** 天使切磋 4 段起被动举盾的失效概率：1/3。 */
    private static final float DUEL_FAIL_CHANCE = 1.0F / 3.0F;

    /** 原版格挡音效 {@code minecraft:item.shield.block}（按注册名取，避免 SRG 字段名差异） */
    private static SoundEvent blockSound;
    private static boolean blockSoundProbed;

    private SpearShieldGuard() {
    }

    /** 盾诊断：每 20 拍最多一行，只对天使。 */
    private static long lastAngelDiagAt = Long.MIN_VALUE / 2L;

    @SubscribeEvent
    public static void onLivingAttack(LivingAttackEvent event) {
        try {
            if (event.isCanceled()) {
                return;
            }
            diag(event);
            if (tryBlock(event.getEntity(), event.getSource(), event.getAmount())) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearShieldGuard", ignored);
        }
    }

    /** 临时诊断：把每一道闸的结果打成一行，定位「盾渲染但不挡」。 */
    private static void diag(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof com.maidsmart.angel.EntityBulletAngel angel)
                || angel.m_9236_().f_46443_) {
            return;
        }
        long now = angel.m_9236_().m_46467_();
        if (now - lastAngelDiagAt < 20L) {
            return;
        }
        lastAngelDiagAt = now;
        try {
            boolean duel = com.maidsmart.angel.AngelRules.duelProtectionFor(angel);
            ShieldMode mode = shieldMode(angel);
            ItemStack off = angel.m_21206_();
            boolean canBlock = !off.m_41619_()
                    && off.canPerformAction(net.minecraftforge.common.ToolActions.SHIELD_BLOCK);
            boolean front = facesSource(angel, event.getSource());
            com.maidsmart.tool.PromaidLog.log("盾诊断",
                    "phase=" + angel.getPhase().index() + " duel=" + duel
                            + " mode=" + (mode == null ? "无" : mode.toString())
                            + " charge=" + SpearCoreCompat.isCharging(angel)
                            + " use=" + angel.m_6117_()
                            + " off=" + off.m_41720_()
                            + " canBlock=" + canBlock
                            + " front=" + front + " amount=" + event.getAmount());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearShieldGuard.diag", ignored);
        }
    }

    /**
     * 被动举盾的口径；{@code null} = 这一拍不被动举盾。
     * 客户端渲染也用同一条口径（只依赖已同步的阶段 / 切磋位）。
     */
    private static ShieldMode shieldMode(EntityMaid maid) {
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel) {
            boolean duel = com.maidsmart.angel.AngelRules.duelProtectionFor(angel);
            if (!passiveShieldUp(angel, duel)) {
                return null;
            }
            // 非切磋：全方位、不失效；切磋：正面、每次 1/3 失效
            return duel ? ShieldMode.DUEL : ShieldMode.OMNI;
        }
        // 女仆：长矛蓄力占着使用槽 / 长矛空袭链路，副手盾时刻全方位
        if (SpearCoreCompat.isCharging(maid) || SpearAirRaidBehavior.isActive(maid)) {
            return ShieldMode.OMNI;
        }
        return null;
    }

    /**
     * 被动举盾的判定：服务端格挡与客户端渲染共用。
     *
     * <p>「全程」按需求方口径拆开：
     * <ul>
     *   <li>1 段：只在长矛冲锋期间（{@code isUsingItem} + 主手矛）；</li>
     *   <li>2 段：非激流期间（原版旋转标志位 4 未置位）；</li>
     *   <li>3~9 段：整段全程；</li>
     *   <li>0 态不举。</li>
     * </ul>
     * 切磋期间另外收窄：1 段同「冲锋期间」；2~3 段不被动举盾；4~9 段整段。
     * 只依赖同步状态（使用物品标志 / 旋转标志 / 阶段 / 切磋位），客户端可安全调用。
     */
    public static boolean passiveShieldUp(com.maidsmart.angel.EntityBulletAngel angel, boolean duel) {
        int phase = angel.getPhase().index();
        if (phase <= 0) {
            return false;
        }
        if (duel) {
            if (phase == 1) {
                return spearCharge(angel);
            }
            return phase >= 4;
        }
        return switch (phase) {
            case 1 -> spearCharge(angel);
            case 2 -> !angel.m_21209_();
            default -> true;
        };
    }

    /** 1 段「冲锋期间」：长矛占着使用槽（客户端 useItem 未同步时回落主手，见 TLM 注释）。 */
    private static boolean spearCharge(com.maidsmart.angel.EntityBulletAngel angel) {
        return SpearCoreCompat.isChargingForAnimation(angel);
    }

    /** 长矛占着使用槽、副手持盾：这一记按举盾结算；返回 true = 已挡下（调用方取消伤害）。 */
    private static boolean tryBlock(LivingEntity victim, DamageSource source, float amount) {
        if (!(victim instanceof EntityMaid maid) || !maid.m_6084_() || amount <= 0.0F) {
            return false;
        }
        if (source == null || source.m_269533_(BYPASSES_SHIELD)) {
            return false;
        }
        // R1974：玩家切磋中被动盾不再替她吃弹射物伤害，箭矢/子弹正常命中。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && angel.isPlayerDuel() && isProjectileDamage(source)) {
            return false;
        }
        ShieldMode mode = shieldMode(maid);
        if (mode == null) {
            return false;
        }
        ItemStack shield = maid.m_21206_();
        if (shield.m_41619_() && maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            // R1886b：被动档要盾时副手可能是空的（自食把金苹果吃完，副手留空）——补一面不可破坏的盾
            net.minecraft.world.item.Item shieldItem =
                    ForgeRegistries.ITEMS.getValue(new ResourceLocation("maid_smart", "angel_shield"));
            if (shieldItem == null) {
                shieldItem = ForgeRegistries.ITEMS.getValue(new ResourceLocation("minecraft", "shield"));
            }
            if (shieldItem != null) {
                ItemStack given = new ItemStack(shieldItem);
                com.maidsmart.angel.AngelLoadout.makeUnbreakable(given);
                maid.m_21008_(net.minecraft.world.InteractionHand.OFF_HAND, given);
                shield = maid.m_21206_();
            }
        }
        if (shield.m_41619_()
                || !shield.canPerformAction(net.minecraftforge.common.ToolActions.SHIELD_BLOCK)) {
            return false;
        }
        if (mode.frontOnly && !facesSource(maid, source)) {
            return false;
        }
        // 切磋 4 段起：每次命中 1/3 概率失效，这一记原样进 hurt
        if (mode.mayFail && maid.m_217043_().m_188501_() < DUEL_FAIL_CHANCE) {
            com.maidsmart.tool.PromaidLog.log("长矛盾挡·失效",
                    com.maidsmart.tool.PromaidLog.nameOf(maid) + " 切磋被动盾失效，"
                            + String.format("%.1f", amount) + " 点伤害照常结算");
            return false;
        }
        // 原版 hurtCurrentlyUsedShield：格挡量 >= 3 才掉耐久（1 + floor(伤害)）
        if (amount >= 3.0F) {
            int wear = 1 + net.minecraft.util.Mth.m_14107_(amount);
            shield.m_41622_(wear, maid, s -> s.m_21166_(EquipmentSlot.OFFHAND));
        }
        SoundEvent sound = blockSound();
        if (sound != null) {
            maid.m_9236_().m_5594_(null, maid.m_20183_(),
                    sound, SoundSource.PLAYERS, 1.0F, 0.9F);
        }
        com.maidsmart.tool.PromaidLog.log("长矛盾挡",
                com.maidsmart.tool.PromaidLog.nameOf(maid) + " 被动盾挡下 "
                        + String.format("%.1f", amount) + " 点伤害");
        return true;
    }

    /** R1974：弹射物伤害判据（箭矢/三叉戟/模组子弹；与 AngelRules.isProjectile 同口径）。 */
    private static boolean isProjectileDamage(DamageSource source) {
        if (source == null) {
            return false;
        }
        net.minecraft.world.entity.Entity direct = source.m_7640_();
        return direct instanceof net.minecraft.world.entity.projectile.Projectile
                || (direct != null && !(direct instanceof LivingEntity)
                && direct.getClass().getSimpleName().contains("Bullet"));
    }

    /** 被动举盾口径：{@code frontOnly} 正面判定，{@code mayFail} 1/3 失效。 */
    private record ShieldMode(boolean frontOnly, boolean mayFail) {
        /** 非切磋天使 / 长矛女仆：全方位、不失效 */
        private static final ShieldMode OMNI = new ShieldMode(false, false);
        /** 切磋 4 段起：正面、1/3 失效 */
        private static final ShieldMode DUEL = new ShieldMode(true, true);
    }

    /** 原版 {@code isDamageSourceBlocked} 的正面判定：来源→她的水平向量与她的视线反向才算挡得住。 */
    private static boolean facesSource(LivingEntity maid, DamageSource source) {
        Vec3 from = sourcePosition(source);
        if (from == null) {
            return false;
        }
        Vec3 toEntity = new Vec3(maid.m_20185_() - from.f_82479_, 0.0D, maid.m_20189_() - from.f_82481_);
        if (toEntity.m_82553_() < 1.0E-6D) {
            return true; // 贴脸/同格：按正面算
        }
        // R1886c：用**身体朝向**而不是头部视线——四阶段飞行时她的头大多在看航线，
        // 头部判定会把从正面打来的平A全判成侧后。身体朝向的半球（180°）内都算正面，
        // 背后照常打穿；盾的「正面」语义保留，只是不再被飞行头部姿态带偏。
        double yaw = Math.toRadians(maid.m_146908_());
        Vec3 flatLook = new Vec3(-Math.sin(yaw), 0.0D, Math.cos(yaw));
        if (flatLook.m_82553_() < 1.0E-6D) {
            return true;
        }
        return toEntity.m_82541_().m_82526_(flatLook.m_82541_()) < 0.0D;
    }

    /**
     * 伤害来源坐标。
     *
     * <p>{@code DamageSource.m_7270_()} 只认来源坐标与直系实体：玩家平A（{@code player_attack}）
     * 两者都没有，返回 **null**。R1886 首版直接用它做正面判定，于是近战全部判成「不在正面」、
     * 一次都没挡——实机表现就是「盾渲染了但刀刀必中」。这里回落到造成者实体（玩家本人）的位置。
     */
    private static Vec3 sourcePosition(DamageSource source) {
        Vec3 from = source.m_7270_();
        if (from != null) {
            return from;
        }
        return source.m_7639_() != null ? source.m_7639_().m_20182_() : null;
    }

    private static SoundEvent blockSound() {
        if (!blockSoundProbed) {
            blockSoundProbed = true;
            blockSound = ForgeRegistries.SOUND_EVENTS.getValue(
                    new ResourceLocation("minecraft", "item.shield.block"));
        }
        return blockSound;
    }
}
