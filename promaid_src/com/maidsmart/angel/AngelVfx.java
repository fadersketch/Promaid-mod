package com.maidsmart.angel;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.math.Transformation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import org.joml.Vector3f;

/**
 * R1402 / R1403：枪弹天使的分段特效与过场演出（越往后越华丽）。
 *
 * <p>视觉母题是末影龙死亡时的光柱：白色光柱 + 扩散环 + 白闪，不用龙息、不用龙吼。
 * 三档叠加：一、常驻光环（每段都有，数量随段位增长）；二、第 4 段起羽翼拖尾；
 * 三、第 6 段起周期性竖起光柱，第 8 段再加传送门粒子。换段、复活、退场各有一套
 * 一次性演出。全部只发粒子 / 播音效，不改伤害、不改判定。
 */
public final class AngelVfx {

    /** R1421：每一段复活的主色（白 + 这抹淡色）；索引 = 目标段位 − 1。 */
    private static final float[][] REVIVE_ACCENT = {
            {0.72F, 0.86F, 1.00F}, {0.62F, 0.93F, 0.98F}, {0.62F, 1.00F, 0.88F},
            {0.80F, 0.74F, 1.00F}, {1.00F, 0.76F, 0.90F}, {1.00F, 0.82F, 0.78F},
            {0.90F, 0.74F, 1.00F}, {1.00F, 0.92F, 0.68F}, {1.00F, 0.96F, 0.80F}};

    /** R1486：本阶段血条主色（与客户端 AngelBossHud 的逐段染色同源）。 */
    private static final float[][] PHASE_BAR_TINTS = {
            {0.749F, 0.847F, 0.949F}, {0.663F, 0.831F, 0.941F}, {0.663F, 0.902F, 0.863F},
            {0.776F, 0.745F, 0.937F}, {0.847F, 0.682F, 0.918F}, {0.937F, 0.706F, 0.839F},
            {0.902F, 0.651F, 0.831F}, {0.875F, 0.784F, 0.961F}, {1.0F, 0.930F, 0.760F}};

    public static float[] phaseBarColor(int phase) {
        return PHASE_BAR_TINTS[Math.max(0, Math.min(PHASE_BAR_TINTS.length - 1, phase - 1))];
    }

    // R1421：粒子 / 音效别名——转场编排只写“母题”，不直接绑 SRG 字段，方便两树同构。
    private static final ParticleOptions P_END_ROD = ParticleTypes.f_123810_;
    private static final ParticleOptions P_ENCHANT = ParticleTypes.f_123809_;
    private static final ParticleOptions P_HIT = ParticleTypes.f_123808_;
    private static final ParticleOptions P_FLAME = ParticleTypes.f_123744_;
    private static final ParticleOptions P_SOUL = ParticleTypes.f_123745_;
    private static final ParticleOptions P_CLOUD = ParticleTypes.f_123796_;
    private static final ParticleOptions P_SMOKE = ParticleTypes.f_123755_;
    private static final ParticleOptions P_SPARK = ParticleTypes.f_175830_;
    private static final ParticleOptions P_WITCH = ParticleTypes.f_123771_;
    private static final ParticleOptions P_PORTAL = ParticleTypes.f_123760_;
    private static final ParticleOptions P_REVERSE = ParticleTypes.f_123789_;
    private static final ParticleOptions P_TOTEM = ParticleTypes.f_123767_;
    private static final ParticleOptions P_BREATH = ParticleTypes.f_123799_;
    private static final ParticleOptions P_FLASH = ParticleTypes.f_123747_;
    private static final ParticleOptions P_EXPLOSION = ParticleTypes.f_123813_;
    private static final ParticleOptions P_EXPLOSION_EMITTER = ParticleTypes.f_123812_;
    private static final ParticleOptions P_SONIC = ParticleTypes.f_235902_;
    /** R1429：白金落雷——淡金尘埃 + 末影光，替换原来的火焰橙。 */
    private static final ParticleOptions P_PLATINUM =
            new DustParticleOptions(new Vector3f(1.00F, 0.93F, 0.72F), 1.15F);
    /** R1433：金色落雷——饱和金尘，比白金更暖更亮，整条闪电路径都用它。 */
    private static final ParticleOptions P_GOLD =
            new DustParticleOptions(new Vector3f(1.00F, 0.78F, 0.18F), 1.70F);

    private static final SoundEvent S_TRIDENT = SoundEvents.f_12520_;
    private static final SoundEvent S_THUNDER = SoundEvents.f_12090_;
    private static final SoundEvent S_PORTAL = SoundEvents.f_11860_;
    private static final SoundEvent S_BEACON_ON = SoundEvents.f_11736_;
    private static final SoundEvent S_BEACON_OFF = SoundEvents.f_11738_;
    private static final SoundEvent S_BEACON_SELECT = SoundEvents.f_11739_;
    private static final SoundEvent S_CROSSBOW = SoundEvents.f_11847_;
    private static final SoundEvent S_FIREBALL = SoundEvents.f_11705_;
    private static final SoundEvent S_EXPLODE = SoundEvents.f_11913_;
    private static final SoundEvent S_TOTEM = SoundEvents.f_12513_;

    private AngelVfx() {
    }

    /**
     * R1507：统一粒子出口——逐玩家强制发送（m_8624_ 的 longDistance=true）。
     * 旧版走 m_8767_ 广播，服务端对每个玩家都有 32 格裁剪，远处的天使光柱 / 龙卷风
     * 全都看不见；现在对 128 格内的每个玩家强制发包，绕过裁剪。
     */
    public static void send(ServerLevel level, ParticleOptions type, double x, double y, double z,
                            int count, double dx, double dy, double dz, double speed) {
        int n = scaledCount(count, level);
        if (n <= 0) {
            // R1624：整批被百分比缩没时直接不发——0 颗在原版会被客户端当成定向单颗
            return;
        }
        for (net.minecraft.server.level.ServerPlayer p : level.m_6907_()) {
            if (p.m_20275_(x, y, z) > SEND_RANGE_SQR) {
                continue;
            }
            level.m_8624_(p, type, true, x, y, z, n, dx, dy, dz, speed);
        }
    }

    /** R1507：强制发送半径（格）的平方——128 格外的玩家不再收包（太远也看不见）。 */
    private static final double SEND_RANGE_SQR = 128.0D * 128.0D;

    /**
     * R1528：按客户端百分比缩放粒子数（5~100%，配置默认 50；专用服未加载客户端配置 = 100）。
     * R1624：单颗粒子也吃百分比——龙卷风的细螺旋/亮带全是 count=1 的 streak，旧版直接放行，
     * 「天使粒子百分比」对龙卷风毫无效果；现在按概率整颗丢弃，密度随百分比同步下降。
     */
    private static int scaledCount(int count, ServerLevel level) {
        if (count <= 0) {
            return 0;
        }
        int pct = 100;
        try {
            if (com.maidsmart.config.MaidSmartConfig.clientConfigLoaded()) {
                pct = com.maidsmart.config.MaidSmartConfig.angelParticlePercent();
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.percent", ignored);
        }
        if (pct >= 100) {
            return count;
        }
        if (count == 1) {
            return level.f_46441_.m_188500_() * 100.0D < pct ? 1 : 0;
        }
        return Math.max(1, (int) Math.round(count * pct / 100.0D));
    }

    private static ParticleOptions accent(int tier) {
        int i = Math.max(0, Math.min(REVIVE_ACCENT.length - 1, tier - 1));
        float[] c = REVIVE_ACCENT[i];
        return new DustParticleOptions(new Vector3f(c[0], c[1], c[2]), 1.1F);
    }


    // R1421：舞台道具的跨版本小工具——两棵树的 SetPiece 编排保持同一份写法。
    private static Display.ItemDisplay newItemDisplay(ServerLevel level) {
        return new Display.ItemDisplay(EntityType.f_268643_, level);
    }

    private static Display.BlockDisplay newBlockDisplay(ServerLevel level) {
        return new Display.BlockDisplay(EntityType.f_268573_, level);
    }

    private static Display.TextDisplay newTextDisplay(ServerLevel level) {
        return new Display.TextDisplay(EntityType.f_268607_, level);
    }

    private static ItemStack stackOf(String id) {
        return new ItemStack(BuiltInRegistries.f_257033_.m_7745_(new ResourceLocation(id)));
    }

    private static BlockState blockOf(String id) {
        return BuiltInRegistries.f_256975_.m_7745_(new ResourceLocation(id)).m_49966_();
    }

    private static void putTag(CompoundTag tag, String key, Tag value) {
        tag.m_128365_(key, value);
    }

    private static void putString(CompoundTag tag, String key, String value) {
        tag.m_128359_(key, value);
    }

    private static void putInt(CompoundTag tag, String key, int value) {
        tag.m_128405_(key, value);
    }

    private static void putFloat(CompoundTag tag, String key, float value) {
        tag.m_128350_(key, value);
    }

    private static void putBool(CompoundTag tag, String key, boolean value) {
        tag.m_128379_(key, value);
    }

    private static void putByte(CompoundTag tag, String key, byte value) {
        tag.m_128344_(key, value);
    }

    private static void loadDisplay(Display display, CompoundTag tag) {
        display.m_20258_(tag);
    }

    private static void spawnEntity(ServerLevel level, Entity entity) {
        level.m_7967_(entity);
    }

    private static void placeEntity(Entity entity, double x, double y, double z,
                                    float yaw, float pitch) {
        entity.m_6034_(x, y, z);
        entity.m_146922_(yaw);
        entity.m_146926_(pitch);
    }

    private static void discardEntity(Entity entity) {
        entity.m_146870_();
    }

    private static boolean isAlive(Entity entity) {
        return entity.m_6084_();
    }

    private static void itemStack(Display.ItemDisplay display, ItemStack stack) {
        display.m_141942_(0).m_142104_(stack);
    }

    private static CompoundTag blockStateTag(BlockState state) {
        return NbtUtils.m_129202_(state);
    }

    private static Tag scaleTag(float sx, float sy, float sz) {
        Transformation transformation = new Transformation(new Vector3f(0.0F, 0.0F, 0.0F),
                new Quaternionf(), new Vector3f(sx, sy, sz), new Quaternionf());
        return Transformation.f_268620_.encodeStart(NbtOps.f_128958_, transformation)
                .result().orElse(new CompoundTag());
    }

    private static double ex(Entity entity) {
        return entity.m_20185_();
    }

    private static double ey(Entity entity) {
        return entity.m_20186_();
    }

    private static double ez(Entity entity) {
        return entity.m_20189_();
    }

    private static float eyaw(Entity entity) {
        return entity.m_146908_();
    }

    /** 战斗中每拍调一次；内部按段位限频。 */
    public static void tickAura(ServerLevel level, EntityBulletAngel angel) {
        try {
            int tier = Math.min(angel.getPhase().index(), AngelRules.LAST_PHASE);
            if (tier <= 0) {
                return;
            }
            long t = level.m_46467_();
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            // R1434：战斗期间整体降密，避免粒子糊住目标；复活期间不限制。
            int dense = angel.isReviving() ? 1 : 3;
            if (t % (4L * dense) == 0L) {
                send(level, ParticleTypes.f_123810_, x, y + 1.0D, z,
                        1 + tier / 3, 0.7D, 1.0D, 0.7D, 0.01D);
            }
            if (tier >= 2 && t % (6L * dense) == 0L) {
                send(level, ParticleTypes.f_175830_, x, y + 1.2D, z,
                        1 + tier / 4, 0.5D, 0.6D, 0.5D, 0.02D);
            }
            // R1432：第 1 段不再有周身特效；枪影只留第 2 段
            if (tier == 2 && t % dense == 0L) {
                combatAttackAura(level, angel, t, tier, x, y, z);
            }
            if (tier >= 4 && t % (3L * dense) == 0L) {
                wingTrail(level, angel, tier);
            }
            if (tier >= 6 && t % (40L * dense) == 0L) {
                // 末影龙死亡式光柱：周期性从脚下竖起一根 22~28 格的白色光柱
                beam(level, angel, 0.55D, 10 + tier * 2, 6 + tier);
            }
            if (tier >= 8 && t % (10L * dense) == 0L) {
                send(level, ParticleTypes.f_123760_, x, y + 0.8D, z,
                        3, 0.5D, 1.2D, 0.5D, 0.01D);
                send(level, ParticleTypes.f_123789_, x, y + 0.8D, z,
                        2, 0.4D, 1.0D, 0.4D, 0.01D);
            }
            // R1434：飞行时头顶竖一根金色信标光柱（战斗降密时同样限频，复活不限制）
            if (flying(angel) && t % (5L * dense) == 0L) {
                flyingBeacon(level, angel);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.tickAura", ignored);
        }
    }

    /** R1434：她是不是正在飞——滑翔位 / 无重力 / 滑翔羽翼任一成立且未落地。 */
    private static boolean flying(EntityBulletAngel angel) {
        if (angel.m_20096_()) {
            return false;
        }
        if (angel.m_20161_() || angel.m_20069_()) {
            return true;
        }
        try {
            return com.maidsmart.combat.MaidFlightKit.isGliding(angel);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.flying", ignored);
            return false;
        }
    }

    /** R1434：头顶金色信标光柱——从头顶向上约 24 格的一列金色尘，加一圈底部光晕。 */
    private static void flyingBeacon(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double z = angel.m_20189_();
            double head = angel.m_20186_() + angel.m_20206_() + 0.45D;
            for (int i = 0; i < 24; i++) {
                double h = i * 1.0D;
                double spread = 0.10D + h * 0.004D;
                send(level, P_GOLD, x, head + h, z, 1, spread, 0.04D, spread, 0.0D);
            }
            send(level, P_GOLD, x, head + 0.2D, z, 8, 0.30D, 0.12D, 0.30D, 0.02D);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.flyingBeacon", ignored);
        }
    }

    /** R1432：只剩第 2 段二臂枪影；第 1 段贴身特效整段删除。 */
    private static void combatAttackAura(ServerLevel level, EntityBulletAngel angel,
                                         long t, int tier, double x, double y, double z) {
        if (t % 3L != 0L) {
            return;
        }
        double spin = t * 0.42D;
        int arms = 2;
        int points = 4;
        for (int arm = 0; arm < arms; arm++) {
            for (int i = 0; i < points; i++) {
                double h = i / (double) (points - 1);
                double radius = 0.55D + h * 1.15D;
                double a = spin + arm * Math.PI + h * 1.1D;
                streak(level, P_HIT,
                        x + Math.cos(a) * radius, y + 0.3D + h * 2.1D,
                        z + Math.sin(a) * radius, 0.02D);
            }
        }
    }

    /** 第 4 段起：三对羽翼外侧的拖尾；第 7 段起更亮、更密。 */
    private static void wingTrail(ServerLevel level, EntityBulletAngel angel, int tier) {        double yaw = Math.toRadians(angel.m_146908_());
        double fx = Math.cos(yaw);
        double fz = Math.sin(yaw);
        double sx = -fz;
        double sz = fx;
        double y = angel.m_20186_() + 1.35D;
        var type = tier >= 7 ? ParticleTypes.f_123809_ : ParticleTypes.f_123810_;
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 1; i <= 3; i++) {
                double spread = 0.85D + i * 0.45D;
                double bx = angel.m_20185_() + sx * side * spread - fx * (0.35D + i * 0.12D);
                double bz = angel.m_20189_() + sz * side * spread - fz * (0.35D + i * 0.12D);
                send(level, type, bx, y + (3 - i) * 0.18D, bz, 1, 0.0D, -0.01D, 0.0D, 0.0D);
            }
        }
    }

    /**
     * 换段：每一段有自己的“起手式”，不再共用同一圈扩散环。
     * 长矛 / 雷暴 / 疾风 / 羽化 / 俯冲 / 弹幕 / 法术 / 圣物 / 终焉，各配一种形状、粒子与音色。
     */
    public static void phaseBurst(ServerLevel level, EntityBulletAngel angel, int index) {
        try {
            int tier = Math.min(Math.max(index, 1), AngelRules.LAST_PHASE);
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            var look = angel.m_20154_();
            double fx = look.f_82479_;
            double fz = look.f_82481_;
            double len = Math.sqrt(fx * fx + fz * fz);
            if (len < 1.0E-4D) {
                fx = 0.0D;
                fz = 1.0D;
            } else {
                fx /= len;
                fz /= len;
            }
            double sx = -fz;
            double sz = fx;
            switch (tier) {
                case 1 -> {
                    // 长矛：正前方一条笔直的白线，枪尖先到
                    for (int i = 0; i < 20; i++) {
                        double d = 1.2D + i * 0.38D;
                        streak(level, i % 3 == 0 ? ParticleTypes.f_123808_ : ParticleTypes.f_123810_,
                                x + fx * d, y + 1.15D, z + fz * d, 0.04D);
                    }
                    // 枪尖十字：四条短光刃在 8 格处交叉，像枪尖撕开空气
                    for (int k = 0; k < 4; k++) {
                        double aa = k * Math.PI / 2.0D;
                        for (int j = 0; j < 8; j++) {
                            double rr = 1.0D + j * 0.5D;
                            streak(level, ParticleTypes.f_123808_,
                                    x + fx * 8.0D + Math.cos(aa) * rr,
                                    y + 1.15D + Math.sin(aa) * rr,
                                    z + fz * 8.0D + Math.sin(aa) * rr, 0.02D);
                        }
                    }
                    sound(level, angel, SoundEvents.f_12520_, 0.9F, 1.2F);
                }
                case 2 -> {
                    // 雷暴段的收尾：只留低云，复活完成后不再落雷
                    send(level, ParticleTypes.f_123755_, x, y + 10.0D, z,
                            14, 4.5D, 0.8D, 4.5D, 0.01D);
                }
                case 3 -> {
                    // 疾风：四臂水平旋涡向外展开，脚边不留光柱
                    for (int arm = 0; arm < 4; arm++) {
                        for (int i = 0; i < 16; i++) {
                            double a = arm * Math.PI / 2.0D + i * 0.34D;
                            double r = 1.0D + i * 0.32D;
                            streak(level, ParticleTypes.f_123796_,
                                    x + Math.cos(a) * r, y + 0.85D + Math.sin(i * 0.5D) * 0.45D,
                                    z + Math.sin(a) * r, 0.02D);
                        }
                    }
                    // 四道贴地风刃向外甩出，脚边不压环
                    for (int arm = 0; arm < 4; arm++) {
                        double aa = arm * Math.PI / 2.0D + Math.PI / 4.0D;
                        for (int i = 0; i < 10; i++) {
                            double rr = 1.2D + i * 0.55D;
                            streak(level, ParticleTypes.f_123796_,
                                    x + Math.cos(aa) * rr, y + 0.45D,
                                    z + Math.sin(aa) * rr, 0.02D);
                        }
                    }
                    sound(level, angel, SoundEvents.f_11860_, 0.6F, 1.6F);
                }
                case 4 -> {
                    // 羽化：六翼向两侧一层层张开，翼骨用末影光描出来
                    for (int side = -1; side <= 1; side += 2) {
                        for (int i = 0; i < 22; i++) {
                            double r = 0.9D + i * 0.20D;
                            double yy = y + 1.25D + Math.sin(i / 22.0D * Math.PI) * 1.15D;
                            streak(level, i % 4 == 0 ? ParticleTypes.f_175830_ : ParticleTypes.f_123810_,
                                    x + sx * side * r, yy, z + sz * side * r, 0.02D);
                        }
                    }
                    // 每侧再补一排向下的羽尖，强调“六翼一层层张开”
                    for (int side = -1; side <= 1; side += 2) {
                        for (int i = 0; i < 10; i++) {
                            double dd = 2.0D + i * 0.35D;
                            streak(level, ParticleTypes.f_175830_,
                                    x + sx * side * dd, y + 3.2D - i * 0.18D,
                                    z + sz * side * dd, 0.02D);
                        }
                    }
                    sound(level, angel, SoundEvents.f_11739_, 0.75F, 1.1F);
                }
                case 5 -> {
                    // 俯冲：从高空斜着砸下来的一道光痕，落点再炸开
                    for (int i = 0; i < 26; i++) {
                        double h = 10.0D - i * 0.40D;
                        double d = 1.5D + i * 0.12D;
                        streak(level, ParticleTypes.f_123745_,
                                x + fx * d + jitter(level, 0.35D), y + h,
                                z + fz * d + jitter(level, 0.35D), 0.02D);
                    }
                    send(level, ParticleTypes.f_123813_, x + fx * 4.0D, y + 0.25D, z + fz * 4.0D,
                            2, 0.4D, 0.2D, 0.4D, 0.0D);
                    // 落点四周抛洒碎屑，替代通用扩散环
                    for (int i = 0; i < 28; i++) {
                        double aa = Math.PI * 2.0D * i / 28.0D;
                        double rr = 2.0D + (i % 4) * 1.1D;
                        streak(level, i % 3 == 0 ? ParticleTypes.f_123755_ : ParticleTypes.f_123744_,
                                x + fx * 4.0D + Math.cos(aa) * rr, y + 0.25D + (i % 3) * 0.35D,
                                z + fz * 4.0D + Math.sin(aa) * rr, 0.04D);
                    }
                    // R1424：龙的低吼太吵，羽化起手式只留炸响。
                    sound(level, angel, SoundEvents.f_11913_, 0.4F, 1.3F);
                }
                case 6 -> {
                    // 弹幕：正前方扇形火线，枪口先亮一下
                    for (int i = 0; i < 30; i++) {
                        double a = Math.atan2(fz, fx) + (level.f_46441_.m_188500_() - 0.5D) * 0.8D;
                        double d = 1.0D + i * 0.17D;
                        streak(level, i % 2 == 0 ? ParticleTypes.f_123744_ : ParticleTypes.f_123808_,
                                x + Math.cos(a) * d, y + 1.25D + jitter(level, 0.28D),
                                z + Math.sin(a) * d, 0.03D);
                    }
                    send(level, ParticleTypes.f_123755_, x, y + 1.2D, z,
                            6, 0.3D, 0.3D, 0.3D, 0.02D);
                    sound(level, angel, SoundEvents.f_11847_, 0.9F, 0.9F);
                    sound(level, angel, SoundEvents.f_11913_, 0.25F, 1.8F);
                }
                case 7 -> {
                    // 法术：双螺旋附魔光向上缠，脚下留一圈传送门
                    for (int arm = 0; arm < 2; arm++) {
                        for (int i = 0; i < 26; i++) {
                            double a = arm * Math.PI + i * 0.42D;
                            double r = 1.7D - i * 0.035D;
                            streak(level, i % 3 == 0 ? ParticleTypes.f_123771_ : ParticleTypes.f_123809_,
                                    x + Math.cos(a) * r, y + 0.3D + i * 0.15D,
                                    z + Math.sin(a) * r, 0.02D);
                        }
                    }
                    send(level, ParticleTypes.f_123760_, x, y + 1.2D, z,
                            8, 1.2D, 1.4D, 1.2D, 0.02D);
                    sound(level, angel, SoundEvents.f_11739_, 0.6F, 1.45F);
                    sound(level, angel, SoundEvents.f_11860_, 0.45F, 1.8F);
                }
                case 8 -> {
                    // 圣物：图腾金环一层套一层，头顶再压一圈光环
                    ring(level, angel, 2.6D, 0.25D, 48);
                    ring(level, angel, 4.2D, 0.7D, 40);
                    send(level, ParticleTypes.f_123767_, x, y + 1.2D, z,
                            24, 1.0D, 1.2D, 1.0D, 0.08D);
                    send(level, ParticleTypes.f_123810_, x, y + 2.2D, z,
                            30, 2.2D, 0.5D, 2.2D, 0.05D);
                    sound(level, angel, SoundEvents.f_12513_, 0.8F, 1.0F);
                    sound(level, angel, SoundEvents.f_11736_, 0.6F, 1.2F);
                }
                default -> dragonBurst(level, angel, 4);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.phaseBurst", ignored);
        }
    }

    /** R1421 / R1455：复活预兆的无伤害落雷——同样走原版折线渲染（纯视觉子类），染金并静音。 */
    public static void harmlessBolt(ServerLevel level, EntityBulletAngel angel) {
        try {
            double a = level.f_46441_.m_188500_() * Math.PI * 2.0D;
            double r = 4.0D + level.f_46441_.m_188500_() * 6.0D;
            harmlessBoltAt(level, angel.m_20185_() + Math.cos(a) * r, angel.m_20186_(),
                    angel.m_20189_() + Math.sin(a) * r);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.harmlessBolt", ignored);
        }
    }

    /**
     * R1455：金色闪电——生成真正的原版 {@link net.minecraft.world.entity.LightningBolt}
     * （纯视觉子类），外形完全走原版折线渲染；客户端染金、雷声由 Mixin 静音。
     * 落点只保留一圈金尘，不再用粒子拼折线。
     */
    public static void harmlessBoltAt(ServerLevel level, double x, double y, double z) {
        AngelLightningBolt bolt = new AngelLightningBolt(AngelRegistry.GOLD_LIGHTNING.get(), level);
        bolt.m_6034_(x, y, z);
        level.m_7967_(bolt);
        send(level, P_GOLD, x, y + 0.2D, z, 24, 0.7D, 0.10D, 0.7D, 0.03D);
    }

    /** R1765：鞘翅惩罚——落雷劈到目标当前脚下（飞行目标按它的高度），他本人也吃一口。 */
    public static void elytraBolt(ServerLevel level, EntityBulletAngel angel,
                                  LivingEntity target) {
        int ground = target.m_20096_()
                ? floorBelow(level, target.m_20185_(), target.m_20186_(), target.m_20189_())
                : (int) Math.floor(target.m_20186_());
        harmlessBoltAt(level, target.m_20185_(), ground, target.m_20189_());
        // R1765：落雷的伤害只由下面这圈 AOE 结算一次（目标本人也在圈里），
        // 不再另行补一刀魔法伤——否则一发雷打两份
        hurtHostiles(level, angel, target.m_20185_(), ground + 0.5D, target.m_20189_(),
                4.5D, AngelTuning.skill(AngelTuning.lightningDamage()));
    }

    /** R1740：玩家龙卷风——她非切磋漏斗的同一套螺旋（眼位与阶段由法术给）。 */
    public static void playerTornado(ServerLevel level, double x, double y, double z,
                                     double phase, boolean empowered) {
        long t = level.m_46467_();
        int ip = (int) Math.ceil(phase);
        double base = tornadoBaseRadius(phase);
        double top = tornadoFunnelRadius(phase);
        double height = tornadoHeight(phase);
        double spin = t * 0.025D;
        // R1742：施法者站进漏斗 → 白金共鸣（她 R1485 的白金漏斗），否则粉蓝
        ParticleOptions low = empowered
                ? new DustParticleOptions(new Vector3f(0.92F, 0.94F, 0.98F), 1.05F)
                : new DustParticleOptions(new Vector3f(0.58F, 0.78F, 1.00F), 1.05F);
        ParticleOptions core = empowered
                ? new DustParticleOptions(new Vector3f(1.00F, 0.98F, 0.90F), 0.95F)
                : new DustParticleOptions(new Vector3f(0.78F, 0.88F, 1.00F), 0.95F);
        ParticleOptions edge = empowered
                ? new DustParticleOptions(new Vector3f(1.00F, 0.84F, 0.45F), 1.45F)
                : new DustParticleOptions(new Vector3f(1.00F, 0.68F, 0.88F), 1.45F);
        int points = (int) (120 + phase * 55);
        int bodyEvery = ip >= 8 ? 3 : ip >= 6 ? 4 : 5;
        if (t % bodyEvery == 0L) {
            for (int i = 0; i < points; i++) {
                double u = i / (double) (points - 1);
                double h = Math.pow(u, 0.78D);
                double r = base + Math.pow(h, 0.85D) * (top - base);
                double a = spin + h * Math.PI * 8.0D;
                streak(level, h < 0.25D ? low : core,
                        x + Math.cos(a) * r, y + 0.12D + h * height,
                        z + Math.sin(a) * r, 0.010D);
            }
        }
        if (phase >= 6 && t % bodyEvery == 0L) {
            int n = 30 + (int) Math.max(0.0D, phase - 6.0D) * 10;
            double lh = height * 0.55D;
            for (int i = 0; i < n; i++) {
                double h = i / (double) (n - 1);
                double rr = base + Math.pow(h, 0.85D) * (top * 1.02D - base);
                double a = -spin * 1.7D - h * Math.PI * 6.0D;
                send(level, edge, x + Math.cos(a) * rr, y + 0.12D + lh * h,
                        z + Math.sin(a) * rr, 1, 0.02D, 0.01D, 0.02D, 0.01D);
            }
        }
        int cycle = 240 + (int) Math.max(0.0D, phase - 4.0D) * 150;
        double head = (t % cycle) / (double) cycle * (points - 1);
        int ribbon = 70 + (int) Math.max(0.0D, phase - 4.0D) * 45;
        for (int k = 0; k <= ribbon; k++) {
            double idx = head - k;
            if (idx <= 0.0D) {
                break;
            }
            double u = idx / (points - 1);
            double h = Math.pow(u, 0.78D);
            double r = base + Math.pow(h, 0.85D) * (top - base);
            double a = spin + h * Math.PI * 8.0D;
            double px = x + Math.cos(a) * r;
            double py = y + 0.12D + h * height;
            double pz = z + Math.sin(a) * r;
            if (k == 0) {
                send(level, P_END_ROD, px, py, pz, 2 + (int) Math.max(0.0D, phase - 4.0D),
                        0.06D, 0.06D, 0.06D, 0.0D);
                streak(level, edge, px, py, pz, 0.02D);
            } else if (k < 12) {
                streak(level, edge, px, py, pz, 0.012D);
            } else {
                streak(level, core, px, py, pz, 0.010D);
            }
        }
        if (t % bodyEvery == 0L) {
            int cap = 12 + (int) Math.max(0.0D, phase - 4.0D) * 3;
            for (int i = 0; i < cap; i++) {
                double a = spin * 0.7D + Math.PI * 2.0D * i / cap;
                double r = top * (0.55D + (i % 3) * 0.15D);
                send(level, P_CLOUD, x + Math.cos(a) * r, y + height + 0.25D,
                        z + Math.sin(a) * r, 1, 0.08D, 0.02D, 0.08D, 0.01D);
            }
        }
        double groundR = 0.6D + base * 1.4D;
        int groundCount = 18 + (int) Math.max(0.0D, phase - 4.0D) * 6;
        for (int i = 0; i < groundCount; i++) {
            double a = Math.PI * 2.0D * i / groundCount + spin * 1.35D;
            double r = groundR + (i % 3) * 0.4D;
            send(level, i % 3 == 0 ? P_CLOUD : low,
                    x + Math.cos(a) * r, y + 0.08D, z + Math.sin(a) * r,
                    1, 0.04D, 0.01D, 0.04D, 0.01D);
        }
    }

    /** R1740：玩家小龙卷的粒子——她小龙卷的缩小版螺旋。 */
    public static void playerMiniTornado(ServerLevel level, double x, double y, double z,
                                         double phase) {
        long t = level.m_46467_();
        double base = Math.max(0.2D, tornadoBaseRadius(phase) * 0.35D);
        double top = miniTornadoFunnelRadius(phase);
        double height = miniTornadoHeight(phase);
        double spin = t * 0.12D;
        int points = 36;
        for (int i = 0; i < points; i++) {
            double u = i / (double) (points - 1);
            double h = Math.pow(u, 0.8D);
            double r = base + Math.pow(h, 0.85D) * (top - base);
            double a = spin + h * Math.PI * 6.0D;
            send(level, i % 4 == 0 ? P_END_ROD : P_CLOUD,
                    x + Math.cos(a) * r, y + 0.1D + h * height,
                    z + Math.sin(a) * r, 1, 0.02D, 0.01D, 0.02D, 0.01D);
        }
    }

    /** R1740：玩家陨星下落时的拖尾——照她陨星的三层壳与尾焰。 */
    public static void playerMeteorTrail(ServerLevel level, double x, double y, double z,
                                         long age) {
        for (int layer = 0; layer < 3; layer++) {
            double rr = 0.32D + layer * 0.27D;
            for (int i = 0; i < 18; i++) {
                double theta = i * 2.399D + age * 0.10D + layer * 0.7D;
                double phi = ((i % 7) - 3) * 0.30D + layer * 0.18D;
                double px = Math.cos(theta) * Math.cos(phi) * rr;
                double py = Math.sin(phi) * rr;
                double pz = Math.sin(theta) * Math.cos(phi) * rr;
                streak(level, i % 3 == 0 ? P_SOUL : P_FLAME,
                        x + px, y + py, z + pz, 0.015D);
            }
        }
        for (int i = 0; i < 8; i++) {
            double bt = i / 7.0D;
            streak(level, i % 2 == 0 ? P_FLAME : P_SMOKE,
                    x + (1.0D - bt) * 1.8D, y + (1.0D - bt) * 4.0D,
                    z + (1.0D - bt) * 1.8D, 0.04D);
        }
    }

    /** R1740：玩家陨星砸地——她陨星同款白闪 / 爆炸云 / 火焰壳 / 冲击环。 */
    public static void playerMeteorImpact(ServerLevel level, double x, double y, double z) {
        send(level, P_FLASH, x, y + 0.3D, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        send(level, P_EXPLOSION_EMITTER, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        send(level, P_EXPLOSION, x, y, z, 10, 0.8D, 0.4D, 0.8D, 0.0D);
        send(level, P_FLAME, x, y + 0.2D, z, 70, 3.8D, 1.1D, 3.8D, 0.50D);
        send(level, P_SOUL, x, y + 0.3D, z, 30, 2.6D, 0.9D, 2.6D, 0.35D);
        send(level, P_SMOKE, x, y + 0.3D, z, 26, 2.4D, 1.0D, 2.4D, 0.20D);
        send(level, P_TOTEM, x, y + 0.4D, z, 20, 1.8D, 0.8D, 1.8D, 0.25D);
        shockwave(level, x, y, z, 0.8D, 0.55D);
    }

    /** R1740：玩家炮弹的尾焰。 */
    public static void playerShellTrail(ServerLevel level, double sx, double sy, double sz,
                                         double ex, double ey, double ez, double t) {
        for (int i = 1; i <= 5; i++) {
            double bt = Math.max(0.0D, t - i * 0.05D);
            streak(level, P_FLAME, sx + (ex - sx) * bt, sy + (ey - sy) * bt,
                    sz + (ez - sz) * bt, 0.012D);
        }
    }

    /** R1740：玩家炮弹的落点爆点。 */
    public static void playerShellBurst(ServerLevel level, double x, double y, double z,
                                        double radius) {
        int ring = 14;
        for (int i = 0; i < ring; i++) {
            double a = Math.PI * 2.0D * i / ring;
            send(level, P_FLAME, x + Math.cos(a) * radius * 0.42D, y + 0.10D,
                    z + Math.sin(a) * radius * 0.42D, 1, 0.02D, 0.02D, 0.02D, 0.02D);
        }
        send(level, P_FLAME, x, y + 0.12D, z, 10, radius * 0.22D, 0.22D,
                radius * 0.22D, 0.02D);
        send(level, P_END_ROD, x, y + 0.35D, z, 10, radius * 0.32D, 0.22D,
                radius * 0.32D, 0.04D);
    }

    /** R1738：玩家版龙卷风的漏斗粒子——底窄顶宽的一圈螺旋，云 + 末地烛。 */
    public static void skillTornado(ServerLevel level, double x, double y, double z, int age) {
        for (int i = 0; i < 6; i++) {
            double t = (age * 0.02D + i / 6.0D) % 1.0D;
            double radius = 0.7D + t * 3.2D;
            double a = age * 0.35D + i * 1.047D + t * 5.0D;
            send(level, i % 2 == 0 ? P_END_ROD : P_CLOUD,
                    x + Math.cos(a) * radius, y + 0.2D + t * 8.5D,
                    z + Math.sin(a) * radius, 1, 0.02D, 0.02D, 0.02D, 0.0D);
        }
    }

    /** R1738：龙卷风收束——风眼处一圈云散开。 */
    public static void skillTornadoPoof(ServerLevel level, double x, double y, double z) {
        send(level, P_CLOUD, x, y + 1.0D, z, 24, 2.6D, 1.2D, 2.6D, 0.04D);
        send(level, P_END_ROD, x, y + 2.0D, z, 10, 1.4D, 1.0D, 1.4D, 0.02D);
    }

    /** R1738：天火下落中的拖尾。 */
    public static void skillFireTrail(ServerLevel level, double x, double y, double z) {
        send(level, P_FLAME, x, y, z, 3, 0.18D, 0.18D, 0.18D, 0.01D);
        send(level, P_SMOKE, x, y, z, 1, 0.10D, 0.10D, 0.10D, 0.005D);
    }

    /** R1738：天火砸地——一圈火舌 + 烟。 */
    public static void skillFireImpact(ServerLevel level, double x, double y, double z) {
        send(level, P_EXPLOSION, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        send(level, P_FLAME, x, y + 0.2D, z, 40, 1.2D, 0.6D, 1.2D, 0.04D);
        send(level, P_SMOKE, x, y + 0.4D, z, 18, 1.0D, 0.5D, 1.0D, 0.02D);
    }

    /** R1738：风灵咬中目标——一小团魂火。 */
    public static void skillSpiritBite(ServerLevel level, double x, double y, double z) {
        send(level, P_SOUL, x, y, z, 12, 0.35D, 0.35D, 0.35D, 0.03D);
        send(level, P_END_ROD, x, y, z, 4, 0.2D, 0.2D, 0.2D, 0.01D);
    }

    /** R1423：第 2 段落雷 / 第 5 段陨石在整段内持续；R1445 起龙卷风改由实体侧独立 tick。 */
    public static void phaseHazardTick(ServerLevel level, EntityBulletAngel angel) {
        if (angel.duelAttackPaused()) {
            return; // R1788：格挡奖励停手窗口内连落雷/陨石一起停
        }
        try {
            // R1789：6~8 段临时姿态只换攻击方式，落雷/陨石仍按当前段位持续
            int phase = angel.getPhase().index();
            // R1423：雷暴与陨石解锁后一直持续到脱战（phase 只决定是否已经解锁）。
            // R1429：锁敌落雷从每 16 拍降到每 80 拍（4 秒一发）。
            // R1434：战斗期间再大幅降频（落雷 12 秒、陨石 3.6 秒），复活期间保持原节奏。
            boolean reviving = angel.isReviving();
            int boltEvery = reviving ? 80 : 240;
            int meteorEvery = reviving ? 18 : 72;
            if (phase >= 2 && angel.f_19797_ % boltEvery == 0) {
                stormHazard(level, angel);
            }
            if (phase >= 5 && angel.f_19797_ % meteorEvery == 0) {
                spawnMeteor(level, angel);
            }
            // R1445：龙卷风改由实体侧 tornadoTick 驱动（第 4 段起）
            tickMeteors(level, angel);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.phaseHazardTick", ignored);
        }
    }

    /** 一次雷击：自定义粒子闪电只做视觉；伤害单独结算，只打 Monster。 */
    private static void stormHazard(ServerLevel level, EntityBulletAngel angel) {
        Monster target = nearestHostile(level, angel, 28.0D);
        double x;
        double z;
        if (target != null) {
            x = target.m_20185_();
            z = target.m_20189_();
        } else {
            double a = level.f_46441_.m_188500_() * Math.PI * 2.0D;
            double r = 6.0D + level.f_46441_.m_188500_() * 9.0D;
            x = angel.m_20185_() + Math.cos(a) * r;
            z = angel.m_20189_() + Math.sin(a) * r;
        }
        // R1460：室内时 Heightmap 给的是屋顶，雷会落在屋顶上、屋里目标反而打不到。
        // 锁敌雷按目标脚下找地板，随机雷按她自己脚下找地板；飞行目标直接用它的高度。
        int ground;
        if (target != null && !target.m_20096_()) {
            ground = (int) Math.floor(target.m_20186_());
        } else if (target != null) {
            ground = floorBelow(level, target.m_20185_(), target.m_20186_(), target.m_20189_());
        } else {
            ground = floorBelow(level, x, angel.m_20186_(), z);
        }
        harmlessBoltAt(level, x, ground, z);
        hurtHostiles(level, angel, x, ground + 0.5D, z, 4.5D,
                AngelTuning.skill(AngelTuning.lightningDamage()));
    }

    /**
     * R1460：从 fromY 往下的第一块「有碰撞」的方块，返回其可站立表面的 Y。
     * <p>室内封闭环境里 {@code getHeight(MOTION_BLOCKING)} 拿到的是屋顶高度——
     * 落雷和陨石全砸在屋顶上，屋里的目标永远吃不到。这里改成从目标/她自己所在
     * 高度往下找地板，屋顶不会再截断。
     */
    private static int floorBelow(ServerLevel level, double x, double fromY, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int start = (int) Math.floor(fromY);
        int min = level.m_141937_() + 1;
        for (int y = start; y >= min; y--) {
            BlockPos probe = new BlockPos(bx, y, bz);
            BlockState st = level.m_8055_(probe);
            if (st.m_60795_()) {
                continue;
            }
            if (!st.m_60812_(level, probe).m_83281_()) {
                return y + 1;
            }
        }
        return level.m_6924_(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, bx, bz);
    }

    /** 最近的敌对生物（R1459：只认天使名单内的非玩家单位，玩家阵营的召唤物不打）。 */
    private static Monster nearestHostile(ServerLevel level, EntityBulletAngel angel, double radius) {
        double x = angel.m_20185_();
        double y = angel.m_20186_();
        double z = angel.m_20189_();
        AABB box = new AABB(x - radius, y - radius, z - radius,
                x + radius, y + radius, z + radius);
        Monster best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Monster mob : level.m_45976_(Monster.class, box)) {
            if (!angel.isAngelAttackTarget(mob)) {
                continue;
            }
            double d = mob.m_20275_(x, y, z);
            if (d < bestDistance) {
                bestDistance = d;
                best = mob;
            }
        }
        return best;
    }

    /** R1470：陨石锁敌——敌对生物照常，切磋里也锁挑战者的友方生物；玩家本人不在名单。 */
    private static LivingEntity nearestTornadoTarget(ServerLevel level, EntityBulletAngel angel,
                                                     double radius) {
        double x = angel.m_20185_();
        double y = angel.m_20186_();
        double z = angel.m_20189_();
        AABB box = new AABB(x - radius, y - radius, z - radius,
                x + radius, y + radius, z + radius);
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (LivingEntity e : level.m_45976_(LivingEntity.class, box)) {
            if (!angel.isAngelAttackTarget(e)) {
                continue;
            }
            double d = e.m_20275_(x, y, z);
            if (d < bestDistance) {
                bestDistance = d;
                best = e;
            }
        }
        return best;
    }

    private static final List<MeteorState> METEORS = new ArrayList<>();
    private static final int METEOR_FALL_TICKS = 22;

    /** R1422：向外飞散的冲击环——用带初速度的粒子做“会动的炸开”，不是一闪就没。 */
    private static void shockwave(ServerLevel level, double x, double y, double z,
                                  double radius, double speed) {
        int ring = 48;
        for (int i = 0; i < ring; i++) {
            double a = Math.PI * 2.0D * i / ring;
            send(level, i % 3 == 0 ? P_TOTEM : P_END_ROD,
                    x + Math.cos(a) * radius, y + 0.25D, z + Math.sin(a) * radius,
                    0, Math.cos(a) * speed, 0.06D, Math.sin(a) * speed, 1.0D);
        }
        int dome = 28;
        for (int i = 0; i < dome; i++) {
            double a = Math.PI * 2.0D * i / dome;
            double vy = 0.30D + (i % 5) * 0.10D;
            double out = speed * (0.55D + (i % 3) * 0.15D);
            send(level, i % 2 == 0 ? P_ENCHANT : P_END_ROD,
                    x + Math.cos(a) * radius * 0.7D, y + 0.35D,
                    z + Math.sin(a) * radius * 0.7D,
                    0, Math.cos(a) * out, vy, Math.sin(a) * out, 1.0D);
        }
    }

    /** R1423：每轮一颗锁敌 + 一颗随机。锁敌的那颗以目标的高度为基准——飞行怪也在打击范围内。 */
    private static void spawnMeteor(ServerLevel level, EntityBulletAngel angel) {
        long now = level.m_46467_();
        METEORS.removeIf(m -> now - m.startTick > 240L);
        LivingEntity target = nearestTornadoTarget(level, angel, 32.0D);
        if (target != null) {
            // R1460：落点直接取目标脚下——不再读 Heightmap，室内目标不会被屋顶截断；
            // 飞行目标按它自己的高度炸开。
            double impactY = target.m_20186_() + 0.55D;
            addMeteor(level, angel, target.m_20185_(), target.m_20189_(), impactY, impactY + 18.0D, now);
        }
        double a = level.f_46441_.m_188500_() * Math.PI * 2.0D;
        double r = 5.0D + level.f_46441_.m_188500_() * 10.0D;
        double rx = angel.m_20185_() + Math.cos(a) * r;
        double rz = angel.m_20189_() + Math.sin(a) * r;
        // R1460：随机陨石也从她自己所在高度往下找地板——封闭空间里能落进屋里
        int rGround = floorBelow(level, rx, angel.m_20186_(), rz);
        addMeteor(level, angel, rx, rz, rGround + 0.55D, rGround + 34.0D, now);
    }

    /** 登记一颗陨石（上限 16 颗：锁敌 + 随机一起下也不会堆积） */
    private static void addMeteor(ServerLevel level, EntityBulletAngel angel,
                                  double x, double z, double impactY, double topY, long now) {
        METEORS.add(new MeteorState(level, angel.m_20148_(), x, impactY, z, topY, now));
        if (METEORS.size() > 16) {
            METEORS.remove(0);
        }
    }

    /** R1765：鞘翅惩罚——全程动态索敌的陨星：下落期间每拍跟着目标调整落点。 */
    public static void spawnTrackingMeteor(ServerLevel level, EntityBulletAngel angel,
                                           LivingEntity target) {
        if (!target.m_6084_() || target.m_5833_()) {
            return;
        }
        long now = level.m_46467_();
        double impactY = target.m_20186_() + 0.55D;
        MeteorState m = new MeteorState(level, angel.m_20148_(),
                target.m_20185_(), target.m_20189_(), impactY, impactY + 18.0D, now);
        m.trackId = target.m_19879_();
        METEORS.add(m);
        if (METEORS.size() > 16) {
            METEORS.remove(0);
        }
    }

    private static void tickMeteors(ServerLevel level, EntityBulletAngel angel) {
        long now = level.m_46467_();
        for (java.util.Iterator<MeteorState> it = METEORS.iterator(); it.hasNext(); ) {
            MeteorState m = it.next();
            if (m.level != level) {
                if (now - m.startTick > 200L) {
                    it.remove();
                }
                continue;
            }
            // R1765：动态索敌——下落期间每拍把落点跟着目标当前位置调整
            if (m.trackId >= 0) {
                net.minecraft.world.entity.Entity tracked = level.m_6815_(m.trackId);
                if (tracked instanceof LivingEntity living && living.m_6084_()
                        && !living.m_213877_()) {
                    m.x = living.m_20185_();
                    m.z = living.m_20189_();
                    m.y = living.m_20186_() + 0.55D;
                } else {
                    m.trackId = -1;
                }
            }
            long age = now - m.startTick;
            double t = Math.min(1.0D, age / (double) METEOR_FALL_TICKS);
            double my = m.y + (m.topY - m.y) * (1.0D - t);
            if (t < 1.0D && age > 2 && meteorHit(level, angel, m.x, my, m.z)) {
                meteorImpact(level, angel, m.x, my, m.z);
                it.remove();
                continue;
            }
            if (t < 1.0D) {
                for (int layer = 0; layer < 3; layer++) {
                    double rr = 0.32D + layer * 0.27D;
                    for (int i = 0; i < 18; i++) {
                        double theta = i * 2.399D + age * 0.10D + layer * 0.7D;
                        double phi = ((i % 7) - 3) * 0.30D + layer * 0.18D;
                        double px = Math.cos(theta) * Math.cos(phi) * rr;
                        double py = Math.sin(phi) * rr;
                        double pz = Math.sin(theta) * Math.cos(phi) * rr;
                        streak(level, i % 3 == 0 ? P_SOUL : P_FLAME,
                                m.x + px, my + py, m.z + pz, 0.015D);
                    }
                }
                for (int i = 0; i < 8; i++) {
                    double bt = i / 7.0D;
                    streak(level, i % 2 == 0 ? P_FLAME : P_SMOKE,
                            m.x + (1.0D - bt) * 1.8D, my + (1.0D - bt) * 4.0D,
                            m.z + (1.0D - bt) * 1.8D, 0.04D);
                }
            } else if (age == METEOR_FALL_TICKS && !m.impacted) {
                meteorImpact(level, angel, m.x, m.y, m.z);
                m.impacted = true;
            } else if (age > METEOR_FALL_TICKS && age % 5 == 0) {
                send(level, P_SMOKE, m.x, m.y + 0.4D, m.z, 2, 0.6D, 0.2D, 0.6D, 0.02D);
            }
            if (age > METEOR_FALL_TICKS + 30L) {
                it.remove();
            }
        }
    }

    /** 陨石碰到第一个目标就在那里炸（玩家本人永远不触发；切磋里的友方生物算目标）。 */
    private static boolean meteorHit(ServerLevel level, EntityBulletAngel angel,
                                     double x, double y, double z) {
        AABB box = new AABB(x - 1.4D, y - 1.4D, z - 1.4D,
                x + 1.4D, y + 1.4D, z + 1.4D);
        for (LivingEntity hit : level.m_45976_(LivingEntity.class, box)) {
            if (hit.m_6084_() && !AngelHatmod.isSpared(hit)
                    && angel.isAngelAttackTarget(hit)) {
                return true;
            }
        }
        return false;
    }

    /** 陨石落点/命中点的炸开：白闪、爆炸云、火焰壳层、冲击环与敌对生物伤害。 */
    private static void meteorImpact(ServerLevel level, EntityBulletAngel angel,
                                     double x, double y, double z) {
        send(level, P_FLASH, x, y + 0.3D, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        send(level, P_EXPLOSION_EMITTER, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        send(level, P_EXPLOSION, x, y, z, 10, 0.8D, 0.4D, 0.8D, 0.0D);
        send(level, P_FLAME, x, y + 0.2D, z, 70, 3.8D, 1.1D, 3.8D, 0.50D);
        send(level, P_SOUL, x, y + 0.3D, z, 30, 2.6D, 0.9D, 2.6D, 0.35D);
        send(level, P_SMOKE, x, y + 0.3D, z, 26, 2.4D, 1.0D, 2.4D, 0.20D);
        send(level, P_TOTEM, x, y + 0.4D, z, 20, 1.8D, 0.8D, 1.8D, 0.25D);
        sound(level, angel, S_EXPLODE, 0.85F, 0.78F);
        hurtHostiles(level, angel, x, y + 0.4D, z, 4.5D,
                AngelTuning.skill(AngelTuning.meteorDamage()));
        shockwave(level, x, y, z, 0.8D, 0.55D);
    }

    /** R1470：按龙卷风名单结算；玩家本人不吃，切磋里挑战者的友方生物只吃限伤。 */
    private static void hurtHostiles(ServerLevel level, EntityBulletAngel angel,
                                     double x, double y, double z, double radius, float damage) {
        AABB box = new AABB(x - radius, y - radius, z - radius,
                x + radius, y + radius, z + radius);
        for (LivingEntity mob : level.m_45976_(LivingEntity.class, box)) {
            // R1459：闪电/陨石与龙卷风同一份名单——玩家阵营的召唤物不吃
            if (!angel.isAngelAttackTarget(mob)) {
                continue;
            }
            // R1470：玩家带的友方生物只吃限伤，不再叠直接写血与灼烧
            boolean friendly = AngelRules.isProtected(mob);
            // R1423/R1632：魔法伤害 + 等量直接写血 + 5 秒灼烧，AOE 只打 Monster。
            // R1433：伤害来源改记在天使头上（mobAttack），死亡信息/仇恨/掉落都算她的。
            net.minecraft.world.damagesource.DamageSource source =
                    angel.m_269291_().m_269333_(angel);
            float hpBefore = mob.m_21223_();
            mob.m_6469_(source, damage);
            // R1787：1.20.1 万法皆通会吞掉女仆的血量写入——落雷/陨石/龙卷 AOE 对女仆
            // 走注入；魔法段按护甲折算，直接写血的那一份按真伤补。
            boolean maidBlocked = mob instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                    && mob.m_6084_() && mob.m_21223_() >= hpBefore - 0.01F;
            if (maidBlocked) {
                float floor = AngelRules.maidDamageFloor(angel, mob);
                AngelRules.forceMaidDamage(mob, source, hpBefore, damage, floor,
                        false, "龙卷·女仆");
                if (!friendly && mob.m_6084_()) {
                    AngelRules.forceMaidDamage(mob, source, mob.m_21223_(), damage, floor,
                            true, "龙卷·女仆");
                }
            } else if (!friendly && mob.m_6084_()) {
                mob.m_21153_(Math.max(0.0F, mob.m_21223_() - damage));
            }
            if (!friendly && mob.m_6084_()) {
                mob.m_7311_(100);
            }
        }
    }

    /** 一颗正在下落的陨石（只在服务端用；不落盘、不参与同步）。topY = 起落高度，锁敌的按目标高度算。 */
    private static final class MeteorState {
        final ServerLevel level;
        final UUID owner;
        /** R1765：x/y/z 改可变——动态索敌的陨星每拍跟着目标调整落点 */
        double x;
        double y;
        double z;
        final double topY;
        final long startTick;
        boolean impacted;
        /** R1765：动态索敌的实体 id（-1 = 落点固定） */
        int trackId = -1;

        MeteorState(ServerLevel level, UUID owner, double x, double y, double z, double topY,
                    long startTick) {
            this.level = level;
            this.owner = owner;
            this.x = x;
            this.y = y;
            this.z = z;
            this.topY = topY;
            this.startTick = startTick;
        }
    }

    /** R1421：末影龙死亡同款光柱——白闪 + 64 格粗柱 + 双环 + 龙息 + 龙鸣。 */
    public static void dragonPillar(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            send(level, ParticleTypes.f_123747_, x, y + 1.2D, z,
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
            send(level, ParticleTypes.f_123810_, x, y + 1.2D, z,
                    80, 2.5D, 2.0D, 2.5D, 0.12D);
            beam(level, angel, 2.1D, 64.0D, 22);
            ring(level, angel, 3.4D, 0.3D, 48);
            ring(level, angel, 7.0D, 0.8D, 36);
            send(level, ParticleTypes.f_123799_, x, y + 1.6D, z,
                    34, 2.6D, 1.0D, 2.6D, 0.04D);
            // R1424：末影龙死亡音效太吵，龙陨只留画面不出声。
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.dragonPillar", ignored);
        }
    }

    private static void streak(ServerLevel level, ParticleOptions type,
                               double x, double y, double z, double spread) {
        send(level, type, x, y, z, 1, spread, 0.0D, spread, 0.0D);
    }

    private static double jitter(ServerLevel level, double amount) {
        return (level.f_46441_.m_188500_() - 0.5D) * 2.0D * amount;
    }

    private static void sound(ServerLevel level, EntityBulletAngel angel, SoundEvent sound,
                              float volume, float pitch) {
        level.m_5594_(null, angel.m_20183_(), sound, SoundSource.PLAYERS, volume, pitch);
    }

    /**
     * R1421：换段后的 120 拍（6 秒）持续天象。九段各有独立的大场面：
     * 贯星枪 / 雷暴 / 风域 / 六翼 / 陨星 / 弹幕 / 秘仪 / 圣物 / 龙陨。
     * 唯一共同点是绕体粒子（由 tickAura / reviveAmbient 负责），转场本身不共用模板。
     */
    public static void phaseFxTick(ServerLevel level, EntityBulletAngel angel, int index,
                                   int elapsed, int total) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            var look = angel.m_20154_();
            double fx = look.f_82479_;
            double fz = look.f_82481_;
            double len = Math.sqrt(fx * fx + fz * fz);
            if (len < 1.0E-4D) {
                fx = 0.0D;
                fz = 1.0D;
            } else {
                fx /= len;
                fz /= len;
            }
            phaseFxRun(level, angel, x, y, z, fx, fz, index, elapsed);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.phaseFxTick", ignored);
        }
    }

    /** 换段编排的公共入口：把朝向归一化后交给各段专属的大场面。 */
    private static void phaseFxRun(ServerLevel level, EntityBulletAngel angel, double x, double y,
                                   double z, double fx, double fz, int index, int elapsed) {
        int tier = Math.min(Math.max(index, 1), AngelRules.LAST_PHASE);
        switch (tier) {
            case 1 -> spearTransition(level, angel, x, y, z, elapsed);
            case 2 -> stormTransition(level, angel, x, y, z, elapsed);
            case 3 -> windTransition(level, angel, x, y, z, elapsed);
            case 4 -> {
                if (!angel.hasWingFx()) {
                    angel.captureWingFx(x, y, z, eyaw(angel));
                }
                wingTransition(level, angel, angel.wingFxX(), angel.wingFxY(),
                        angel.wingFxZ(), angel.wingFxYaw(), elapsed);
            }
            case 5 -> meteorTransition(level, angel, x, y, z, elapsed);
            case 6 -> bulletTransition(level, angel, x, y, z, elapsed);
            case 7 -> runeTransition(level, angel, x, y, z, elapsed);
            case 8 -> relicTransition(level, angel, x, y, z, elapsed);
            default -> finaleTransition(level, angel, x, y, z, elapsed);
        }
    }

    /** 第 1 段·贯星枪：起手式由 {@link #phaseBurst} 放一次；整段只留贴身光带，不再连放枪痕。 */
    private static void spearTransition(ServerLevel level, EntityBulletAngel angel,
                                        double x, double y, double z, int elapsed) {
        // R1427：六秒转场的大场面收掉，减光害
    }

    /** 第 2 段·雷暴：进场压一层低云就够；雷由 {@link #phaseHazardTick} 每 16 拍落。 */
    private static void stormTransition(ServerLevel level, EntityBulletAngel angel,
                                        double x, double y, double z, int elapsed) {
        if (elapsed != 0) {
            return;
        }
        for (int i = 0; i < 48; i++) {
            double a = Math.PI * 2.0D * i / 48.0D;
            double r = 4.5D + (i % 7) * 0.9D;
            send(level, i % 2 == 0 ? P_SMOKE : P_CLOUD,
                    x + Math.cos(a) * r, y + 12.5D + (i % 5) * 0.45D,
                    z + Math.sin(a) * r, 1, 0.25D, 0.02D, 0.25D, 0.02D);
        }
    }

    /** 第 3 段·风域：转场只放一层贴地风环——龙卷风本体要到第 4 段「天启羽化」才召唤。 */
    private static void windTransition(ServerLevel level, EntityBulletAngel angel,
                                       double x, double y, double z, int elapsed) {
        if (elapsed % 2 != 0) {
            return;
        }
        double spin = elapsed * 0.22D;
        for (int i = 0; i < 26; i++) {
            double a = Math.PI * 2.0D * i / 26.0D + spin;
            double r = 2.4D + (i % 4) * 0.5D;
            streak(level, i % 4 == 0 ? P_END_ROD : P_CLOUD,
                    x + Math.cos(a) * r, y + 0.25D + (i % 3) * 0.12D,
                    z + Math.sin(a) * r, 0.02D);
        }
        if (elapsed % 20 == 0) {
            sound(level, angel, S_PORTAL, 0.25F, 1.7F);
        }
    }

    /* ---------------- R1446：天启羽化后的龙卷风炮台 ---------------- */

    /** 漏斗高度：随阶段明显增高（p4 ≈16.8，p9 ≈27.8）；真正变慢的是粒子的爬升速度。 */
    public static double tornadoHeight(int phase) {
        return tornadoHeight((double) phase);
    }

    /** R1458：连续阶段版本——复活期间从上一段平滑长到下一段。 */
    public static double tornadoHeight(double phase) {
        return 8.0D + Math.max(1.0D, phase) * 2.2D;
    }

    /** 漏斗顶部半径：阶段越高越宽（p4 ≈6.4，p9 ≈13.2）。 */
    public static double tornadoFunnelRadius(int phase) {
        return tornadoFunnelRadius((double) phase);
    }

    public static double tornadoFunnelRadius(double phase) {
        return 1.0D + Math.max(1.0D, phase) * 1.35D;
    }

    /** 漏斗底部半径：p4 只有 0.30，之后每段 +0.45，整只漏斗一起变粗。 */
    public static double tornadoBaseRadius(int phase) {
        return tornadoBaseRadius((double) phase);
    }

    public static double tornadoBaseRadius(double phase) {
        return 0.30D + Math.max(0.0D, phase - 4.0D) * 0.45D;
    }

    /** R1485：百器共鸣阶段从大龙卷按十字方向分出的四只小龙卷。 */
    public static final int MINI_TORNADO_PHASE = 8;
    public static final double MINI_TORNADO_OFFSET = 8.0D;
    /** R1504：小龙卷只在大龙卷附近 30 格内游走（不再 64 格乱窜）。 */
    public static final double MINI_TORNADO_WANDER_RADIUS = 30.0D;
    /** R1504：小龙卷巡游速度（格/拍）——不再卷人，改高速掠过扫路径。 */
    public static final double MINI_TORNADO_SPEED = 0.55D;
    /** R1507：被卷中的单位吃到的「随行速度」（格/拍）——方向同小龙卷、略慢于它：
     *  风把人驮着走一段（吃满帧伤），随后自然被风甩在后头，不会出现永控。 */
    public static final double MINI_CARRY_SPEED = 0.44D;
    /** R1510：小龙卷捕到人后直奔大龙卷的速度（格/拍）——比游荡快，随身驮着的人
     *  也按这个速度带走，敌人才会跟它一起到大龙卷。 */
    public static final double MINI_HOME_SPEED = 0.90D;
    /** R1510：小龙卷把敌人交还大龙卷的距离（格，水平）——进到风眼附近就松手。 */
    public static final double MINI_RELEASE_DIST = 2.5D;
    /** R1523：小龙卷寿命（拍）——超时自动回巢消失。 */
    public static final int MINI_LIFE_TICKS = 400;
    /** R1523：小龙卷的追击半径（格）。 */
    public static final double MINI_CHASE_RADIUS = 48.0D;
    /** R1524：没有敌人时先向外飞这么多拍再回巢——保证看得见发射过程。 */
    public static final int MINI_OUT_TICKS = 80;
    /** R1524：向外飞的边界（格）——到了就折返。 */
    public static final double MINI_OUT_RADIUS = 40.0D;

    public static double miniTornadoHeight(double phase) {
        // R1489：小龙卷再收一圈，明显低于大龙卷
        return tornadoHeight(phase) * 0.22D;
    }

    public static double miniTornadoFunnelRadius(double phase) {
        return Math.max(0.9D, tornadoFunnelRadius(phase) * 0.24D);
    }

    /** 十字方向：+X、-X、+Z、-Z（渲染与影响范围共用同一组偏移）。 */
    public static double miniOffsetX(int i) {
        return i == 0 ? MINI_TORNADO_OFFSET : i == 1 ? -MINI_TORNADO_OFFSET : 0.0D;
    }

    public static double miniOffsetZ(int i) {
        return i == 2 ? MINI_TORNADO_OFFSET : i == 3 ? -MINI_TORNADO_OFFSET : 0.0D;
    }

    /** 圈外吸附半径：R1459 起 p4 = 10 格，之后每段 +10（p9 = 60），只吸自己名单里的非玩家单位。 */
    public static double tornadoPullRadius(int phase) {
        return tornadoPullRadius((double) phase);
    }

    public static double tornadoPullRadius(double phase) {
        return 10.0D + Math.max(0.0D, phase - 4.0D) * 10.0D;
    }

    /**
     * R1458：龙卷风当前的「连续阶段」——平时就是本段段号；复活期间从上一段
     * 线性长到下一段（3→4、4→5 … 8→9），所以漏斗是在复活过程里一点点变大的。
     */
    public static double tornadoGrowPhase(EntityBulletAngel angel) {
        double p = Math.max(1, angel.getPhase().index());
        if (angel.isReviving()) {
            p += Math.max(0.0F, Math.min(1.0F, angel.tornadoGrow()));
        }
        return p;
    }

    /** 炮台锁定与开火射程——沿用旧版吸附半径（p4 ≈40，p9 55）。 */
    public static double tornadoRange(int phase) {
        return Math.min(55.0D, 26.0D + Math.max(1, phase) * 3.6D);
    }

    /** 两轮齐射的间隔：p4 约 3 秒，p9 约 1.5 秒——阶段越高打得越勤。 */
    public static int tornadoVolleyInterval(int phase) {
        return Math.max(24, 84 - Math.max(1, phase) * 6);
    }

    /**
     * R1445：龙卷风整场 tick——漏斗粒子 + 炮弹飞行。炮台的索敌 / 齐射 / 卷人都在实体侧
     * （{@code tickTornadoField}），这里只负责表现与命中结算。
     */
    public static void tornadoTick(ServerLevel level, EntityBulletAngel angel) {
        if (!angel.hasTornadoFx()) {
            return;
        }
        windFunnel(level, angel);
        tickTornadoShells(level, angel);
    }

    /**
     * 龙卷本体：一条真正「螺旋上升」的主线。
     * <p>主体是每 4 拍补一遍的细螺旋（4 圈、暗、只管轮廓）；另有一条 1.5 圈长的亮带，
     * 每拍沿同一条螺旋从底部爬到顶部——看起来就是粒子被风卷着往上走，而不是一圈圈叠环。
     * 高度随阶段增长，半径随阶段变粗；采样指数 0.78 让底部稀疏、顶部密集。
     */
    private static void windFunnel(ServerLevel level, EntityBulletAngel angel) {
        if (!angel.hasTornadoFx()) {
            angel.captureTornadoFx(angel.m_20185_(), angel.m_20186_(), angel.m_20189_());
            return;
        }
        long t = level.m_46467_();
        double x = angel.tornadoFxX();
        double y = angel.tornadoFxY();
        double z = angel.tornadoFxZ();
        // R1458：用连续阶段绘制——复活期间漏斗随 tornadoGrow 从上一段长到下一段
        double phase = tornadoGrowPhase(angel);
        int ip = (int) Math.ceil(phase);
        double base = tornadoBaseRadius(phase);
        double top = tornadoFunnelRadius(phase);
        double height = tornadoHeight(phase);
        double spin = t * 0.025D;
        // R1457：阶段越高，粒子更粗、更密、更多层——p4 与 p9 一眼能看出是两只不同规模的龙卷。
        float thick = 1.0F + (float) Math.max(0.0D, phase - 4.0D) * 0.12F;
        // R1451：粉蓝配色——主体是浅粉蓝，亮带偏粉，贴地环混一点云白
        // R1485：有玩家站在影响范围内时整只漏斗转白金色（白主体 + 金色核 + 浅金亮带）
        boolean empowered = angel.isTornadoEmpowered();
        ParticleOptions low = new DustParticleOptions(empowered
                ? new Vector3f(0.97F, 0.96F, 0.90F)
                : new Vector3f(0.58F, 0.78F, 1.00F), 1.05F * thick);
        ParticleOptions core = new DustParticleOptions(empowered
                ? new Vector3f(1.00F, 0.84F, 0.30F)
                : new Vector3f(0.78F, 0.88F, 1.00F), 0.95F * thick);
        ParticleOptions edge = new DustParticleOptions(empowered
                ? new Vector3f(1.00F, 0.93F, 0.62F)
                : new Vector3f(1.00F, 0.68F, 0.88F), 1.45F * thick);
        // R1450/R1457：采样点随阶段从 340 拉到 615；高段主体每 3 拍补绘一次
        int points = (int) (120 + phase * 55);
        int bodyEvery = ip >= 8 ? 3 : ip >= 6 ? 4 : 5;
        // 主体细螺旋：每 4~5 拍补一遍，暗且细，避免多份拷贝糊成一圈圈的环
        if (t % bodyEvery == 0L) {
            for (int i = 0; i < points; i++) {
                double u = i / (double) (points - 1);
                double h = Math.pow(u, 0.78D);
                double r = base + Math.pow(h, 0.85D) * (top - base);
                double a = spin + h * Math.PI * 8.0D;
                streak(level, h < 0.25D ? low : core,
                        x + Math.cos(a) * r, y + 0.12D + h * height,
                        z + Math.sin(a) * r, 0.010D);
            }
        }
        // R1457：第 6 段起多一层反向旋转的「风墙」，第 8 段再叠第二层——高段明显更厚
        if (phase >= 6 && t % bodyEvery == 0L) {
            int layers = ip >= 8 ? 2 : 1;
            for (int layer = 0; layer < layers; layer++) {
                int n = 30 + (int) Math.max(0.0D, phase - 6.0D) * 10 + layer * 12;
                double lh = height * (layer == 0 ? 0.55D : 0.82D);
                for (int i = 0; i < n; i++) {
                    double h = i / (double) (n - 1);
                    double rr = base + Math.pow(h, 0.85D) * (top * (1.02D + layer * 0.10D) - base);
                    double a = -spin * 1.7D - h * Math.PI * 6.0D + layer * 1.3D;
                    send(level, layer == 0 ? edge : core,
                            x + Math.cos(a) * rr, y + 0.12D + lh * h + layer * 0.18D,
                            z + Math.sin(a) * rr, 1, 0.02D, 0.01D, 0.02D, 0.01D);
                }
            }
        }
        // 上升光带：阶段越高爬得越慢（p4 约 1.2 格/秒 → p9 约 0.2 格/秒），
        // 带子也越长——同一批粒子在画面里滞留的时间明显更久
        int cycle = 240 + (int) Math.max(0.0D, phase - 4.0D) * 150;
        double head = (t % cycle) / (double) cycle * (points - 1);
        int ribbon = 70 + (int) Math.max(0.0D, phase - 4.0D) * 45;
        for (int k = 0; k <= ribbon; k++) {
            double idx = head - k;
            if (idx <= 0.0D) {
                break;
            }
            double u = idx / (points - 1);
            double h = Math.pow(u, 0.78D);
            double r = base + Math.pow(h, 0.85D) * (top - base);
            double a = spin + h * Math.PI * 8.0D;
            double px = x + Math.cos(a) * r;
            double py = y + 0.12D + h * height;
            double pz = z + Math.sin(a) * r;
            if (k == 0) {
                send(level, P_END_ROD, px, py, pz,
                        2 + (int) Math.max(0.0D, phase - 4.0D),
                        0.06D, 0.06D, 0.06D, 0.0D);
                streak(level, edge, px, py, pz, 0.02D);
            } else if (k < 12) {
                streak(level, edge, px, py, pz, 0.012D);
            } else {
                streak(level, core, px, py, pz, 0.010D);
            }
        }
        // 顶端云盖（阶段越高越厚）
        if (t % bodyEvery == 0L) {
            int cap = 12 + (int) Math.max(0.0D, phase - 4.0D) * 3;
            for (int i = 0; i < cap; i++) {
                double a = spin * 0.7D + Math.PI * 2.0D * i / cap;
                double r = top * (0.55D + (i % 3) * 0.15D);
                send(level, P_CLOUD, x + Math.cos(a) * r, y + height + 0.25D,
                        z + Math.sin(a) * r, 1, 0.08D, 0.02D, 0.08D, 0.01D);
            }
        }
        // R1454：第 6 段起，周期性在中段甩一圈金色火花，越往后越密
        if (phase >= 6) {
            int sparkEvery = 18 - (int) (phase - 6.0D) * 2;
            if (t % sparkEvery == 0L) {
                int sparks = 8 + (int) (phase - 6.0D) * 3;
                double midH = height * 0.55D;
                double midR = base + Math.pow(midH / height, 0.85D) * (top - base);
                for (int i = 0; i < sparks; i++) {
                    double a = spin * 1.4D + Math.PI * 2.0D * i / sparks;
                    send(level, P_END_ROD, x + Math.cos(a) * midR, y + 0.12D + midH,
                            z + Math.sin(a) * midR, 1, 0.05D, 0.02D, 0.05D, 0.01D);
                }
            }
        }
        // 贴地尘环：每拍都在，底座看起来是「贴着地面卷」；底座半径与粒子数都随阶段变宽
        double groundR = 0.6D + base * 1.4D;
        int groundCount = 18 + (int) Math.max(0.0D, phase - 4.0D) * 6;
        for (int i = 0; i < groundCount; i++) {
            double a = Math.PI * 2.0D * i / groundCount + spin * 1.35D;
            double r = groundR + (i % 3) * 0.4D;
            send(level, i % 3 == 0 ? P_CLOUD : low,
                    x + Math.cos(a) * r, y + 0.08D, z + Math.sin(a) * r,
                    1, 0.04D, 0.01D, 0.04D, 0.01D);
        }
        // R1458：第 9 段「双龙卷」——外圈再套一只更大、反向旋转的漏斗。
        // p8→p9 的复活期间随 tornadoGrow 渐渐显形，长满后与内圈反向咬合。
        double outerFade = Math.min(1.0D, Math.max(0.0D, phase - 8.0D));
        if (outerFade > 0.02D && t % bodyEvery == 0L) {
            double oBase = base * 1.55D + 0.35D;
            double oTop = top * 1.34D + 1.4D;
            double oHeight = height * 1.16D;
            int oPoints = Math.max(2, (int) (points * 0.72D * outerFade));
            for (int i = 0; i < oPoints; i++) {
                double u = i / (double) (oPoints - 1);
                double h = Math.pow(u, 0.82D);
                double r = oBase + Math.pow(h, 0.88D) * (oTop - oBase);
                // 负号 = 与内圈反向；再乘 1.9 让两圈的转速差一眼可见
                double a = -spin * 1.9D - h * Math.PI * 7.0D + 0.8D;
                send(level, i % 5 == 0 ? edge : low,
                        x + Math.cos(a) * r, y + 0.04D + h * oHeight,
                        z + Math.sin(a) * r, 1, 0.02D, 0.01D, 0.02D, 0.01D);
            }
            // 外圈的反向亮带：转动方向一眼可辨
            int oRibbon = Math.max(2, 26 + (int) Math.max(0.0D, phase - 4.0D) * 8);
            int oCycle = cycle + 90;
            double oHead = (t % oCycle) / (double) oCycle * (oPoints - 1);
            for (int k = 0; k < oRibbon; k++) {
                double idx = oHead - k;
                if (idx <= 0.0D) {
                    break;
                }
                double u = idx / (oPoints - 1);
                double h = Math.pow(u, 0.82D);
                double r = oBase + Math.pow(h, 0.88D) * (oTop - oBase);
                double a = -spin * 1.9D - h * Math.PI * 7.0D + 0.8D;
                streak(level, k < 8 ? edge : core,
                        x + Math.cos(a) * r, y + 0.04D + h * oHeight,
                        z + Math.sin(a) * r, 0.012D);
            }
            // 外圈贴地尘环，让「双龙卷」的底盘也看得出来
            int oGround = 16 + (int) Math.max(0.0D, phase - 4.0D) * 4;
            for (int i = 0; i < oGround; i++) {
                double a = -spin * 1.35D + Math.PI * 2.0D * i / oGround;
                double r = oBase + 1.1D + (i % 3) * 0.5D;
                send(level, i % 3 == 0 ? P_CLOUD : edge,
                        x + Math.cos(a) * r, y + 0.06D, z + Math.sin(a) * r,
                        1, 0.05D, 0.01D, 0.05D, 0.01D);
            }
        }
        // R1485/R1486：百器共鸣后四只小龙卷持续存在，位置由实体侧随机游走
        if (angel.hasMiniTornadoes()) {
            miniFunnels(level, angel, t, phase);
        }
    }

    /**
     * R1485：四只小龙卷——各自跟随实体侧记录的游走坐标；几何与影响范围共用
     * {@link #miniTornadoHeight}/{@link #miniTornadoFunnelRadius}，改一处两端同步。
     */
    private static void miniFunnels(ServerLevel level, EntityBulletAngel angel, long t,
                                    double phase) {
        double height = miniTornadoHeight(phase);
        double base = Math.max(0.12D, tornadoBaseRadius(phase) * 0.36D);
        double top = miniTornadoFunnelRadius(phase);
        double spin = t * 0.031D;
        int points = 48;
        // R1489：小龙卷固定初始粉蓝三色，不跟着主漏斗的共鸣换色，也不吃 buff
        ParticleOptions low = new DustParticleOptions(
                new Vector3f(0.58F, 0.78F, 1.00F), 1.05F);
        ParticleOptions core = new DustParticleOptions(
                new Vector3f(0.78F, 0.88F, 1.00F), 0.95F);
        ParticleOptions edge = new DustParticleOptions(
                new Vector3f(1.00F, 0.68F, 0.88F), 1.45F);
        for (int dir = 0; dir < 4; dir++) {
            if (!angel.miniTornadoAlive(dir)) {
                continue;
            }
            double cx = angel.miniTornadoX(dir);
            double y = angel.miniTornadoY(dir);
            double cz = angel.miniTornadoZ(dir);
            // 贴地小尘环
            for (int i = 0; i < 10; i++) {
                double a = Math.PI * 2.0D * i / 10.0D - spin * 1.3D;
                double r = 0.5D + base * 1.4D + (i % 3) * 0.3D;
                send(level, i % 3 == 0 ? P_CLOUD : low,
                        cx + Math.cos(a) * r, y + 0.08D, cz + Math.sin(a) * r,
                        1, 0.03D, 0.01D, 0.03D, 0.01D);
            }
            // 主体细螺旋：反向旋转，4 拍补一遍
            if (t % 4L == 0L) {
                for (int i = 0; i < points; i++) {
                    double u = i / (double) (points - 1);
                    double h = Math.pow(u, 0.80D);
                    double r = base + Math.pow(h, 0.85D) * (top - base);
                    double a = -spin - h * Math.PI * 7.0D;
                    streak(level, h < 0.3D ? low : core,
                            cx + Math.cos(a) * r, y + 0.12D + h * height,
                            cz + Math.sin(a) * r, 0.008D);
                }
            }
            // 上升亮带（短、慢，跟主体的反向螺旋错开）
            int cycle = 150;
            double head = (t % cycle) / (double) cycle * (points - 1);
            for (int k = 0; k < 24; k++) {
                double idx = head - k;
                if (idx <= 0.0D) {
                    break;
                }
                double u = idx / (points - 1);
                double h = Math.pow(u, 0.80D);
                double r = base + Math.pow(h, 0.85D) * (top - base);
                double a = -spin - h * Math.PI * 7.0D;
                streak(level, k < 6 ? edge : core,
                        cx + Math.cos(a) * r, y + 0.12D + h * height,
                        cz + Math.sin(a) * r, 0.010D);
            }
            // 小云盖
            if (t % 4L == 0L) {
                for (int i = 0; i < 4; i++) {
                    double a = spin + Math.PI * 2.0D * i / 4.0D;
                    double r = top * 0.6D;
                    send(level, P_CLOUD, cx + Math.cos(a) * r, y + height + 0.2D,
                            cz + Math.sin(a) * r, 1, 0.06D, 0.02D, 0.06D, 0.01D);
                }
            }
        }
    }

    /* ---------------- R1448：八向 AOE 粒子炮弹（任意非虚空伤害类型 + 火焰） ---------------- */

    private static final List<TornadoShell> SHELLS = new ArrayList<>();

    private static Object shellTypeOwner;
    private static List<Holder<DamageType>> shellTypes = List.of();

    /**
     * 可用的原版伤害类型：注册表里的全部类型，去掉虚空（out_of_world）、
     * 世界边界（outside_border）与 /kill（generic_kill）。
     */
    private static List<Holder<DamageType>> shellDamageTypes(ServerLevel level) {
        var access = level.m_9598_();
        if (access == shellTypeOwner && !shellTypes.isEmpty()) {
            return shellTypes;
        }
        List<Holder<DamageType>> list = new ArrayList<>();
        var registry = access.m_175515_(net.minecraft.core.registries.Registries.f_268580_);
        for (var holder : registry.m_203611_().toList()) {
            String path = holder.m_203543_()
                    .map(key -> key.m_135782_().m_135815_()).orElse("");
            if (path.equals("out_of_world") || path.equals("outside_border")
                    || path.equals("generic_kill")) {
                continue;
            }
            list.add(holder);
        }
        shellTypeOwner = access;
        shellTypes = list;
        return list;
    }

    /** R1757：龙卷炮弹的类型池收紧到原版——只抽命名空间 minecraft 的类型
     * （指令 / 虚空 / 边界除外），不再抽到模组伤害类型；按 registryAccess 缓存。 */
    private static Object shellVanillaOwner;
    private static List<Holder<DamageType>> shellVanillaTypesCache = List.of();

    private static List<Holder<DamageType>> shellVanillaTypes(ServerLevel level) {
        var access = level.m_9598_();
        if (access == shellVanillaOwner && !shellVanillaTypesCache.isEmpty()) {
            return shellVanillaTypesCache;
        }
        List<Holder<DamageType>> list = new ArrayList<>();
        var registry = access.m_175515_(net.minecraft.core.registries.Registries.f_268580_);
        for (var holder : registry.m_203611_().toList()) {
            String id = holder.m_203543_()
                    .map(key -> key.m_135782_().toString()).orElse("");
            if (!id.startsWith("minecraft:")) {
                continue;
            }
            String path = id.substring("minecraft:".length());
            if (path.equals("out_of_world") || path.equals("outside_border")
                    || path.equals("generic_kill")) {
                continue;
            }
            list.add(holder);
        }
        shellVanillaOwner = access;
        shellVanillaTypesCache = list;
        return list;
    }

    /** 一颗在飞的炮弹：直线飞向发射瞬间锁定的落点，落点 AOE 结算。 */
    private static final class TornadoShell {
        final ServerLevel level;
        final EntityBulletAngel angel;
        final double sx;
        final double sy;
        final double sz;
        final double ex;
        final double ey;
        final double ez;
        final int phase;
        final Holder<DamageType> damageType;
        final int flightTicks;
        final long startTick;

        TornadoShell(ServerLevel level, EntityBulletAngel angel,
                     double sx, double sy, double sz,
                     double ex, double ey, double ez,
                     int phase, Holder<DamageType> damageType,
                     int flightTicks, long startTick) {
            this.level = level;
            this.angel = angel;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.ex = ex;
            this.ey = ey;
            this.ez = ez;
            this.phase = phase;
            this.damageType = damageType;
            this.flightTicks = flightTicks;
            this.startTick = startTick;
        }
    }

    /** AOE 半径：p4 ≈4.8，p9 ≈8.9。 */
    public static double tornadoShellRadius(int phase) {
        return 1.2D + Math.max(1, phase) * 0.85D;
    }

    /**
     * 朝一个扇区方向发射一颗粒子炮弹。{@code target} 非空时落点取它发射瞬间的位置，
     * 之后不再追踪（直线弹）；为空时沿扇区方向打到射程尽头。
     * 伤害类型从原版伤害类型里随机抽一种（指令 / 虚空 / 边界除外）；弹体统一用火焰粒子表现。
     */
    public static void fireTornadoShell(ServerLevel level, EntityBulletAngel angel,
                                        LivingEntity target, double dirX, double dirZ,
                                        int phase) {
        // R1757：炮弹类型池收紧到原版——随机原版伤害类型中的任何一种（指令 / 虚空 / 边界除外）
        List<Holder<DamageType>> types = shellVanillaTypes(level);
        Holder<DamageType> type = types.get(level.f_46441_.m_188503_(types.size()));
        double len = Math.sqrt(dirX * dirX + dirZ * dirZ);
        if (len < 1.0E-4D) {
            dirX = 1.0D;
            dirZ = 0.0D;
            len = 1.0D;
        }
        double ux = dirX / len;
        double uz = dirZ / len;
        // R1447：从漏斗正中间（半高处）发射，不再从侧面边缘甩出
        double sx = angel.tornadoFxX();
        double sy = angel.tornadoFxY() + tornadoHeight(phase) * 0.5D;
        double sz = angel.tornadoFxZ();
        double ex;
        double ey;
        double ez;
        int flight;
        if (target != null && target.m_6084_() && !target.m_5833_()) {
            ex = target.m_20185_();
            ey = target.m_20186_() + target.m_20206_() * 0.5D;
            ez = target.m_20189_();
            double d = Math.sqrt((ex - sx) * (ex - sx) + (ey - sy) * (ey - sy)
                    + (ez - sz) * (ez - sz));
            // R1765：鞘翅目标——炮弹速度大幅增加（约 5 格/拍），滑翔也甩不开
            boolean glideTarget = target instanceof net.minecraft.world.entity.player.Player glide
                    && AngelRules.elytraPunished(glide)
                    && !angel.elytraGraceActive();
            flight = glideTarget
                    ? Math.max(2, Math.min(16, (int) Math.ceil(d / 5.0D)))
                    : Math.max(4, Math.min(20, (int) Math.ceil(d / 1.5D)));
        } else {
            double range = tornadoRange(phase);
            ex = sx + ux * range;
            ey = sy;
            ez = sz + uz * range;
            flight = Math.max(8, Math.min(30, (int) Math.ceil(range / 1.5D)));
        }
        long now = level.m_46467_();
        SHELLS.add(new TornadoShell(level, angel, sx, sy, sz, ex, ey, ez,
                phase, type, flight, now));
        // 兜底清扫：发射端被移除（区块卸载等）时不会有人再 tick 这些弹，按年龄收掉
        SHELLS.removeIf(x -> now - x.startTick > 150L);
        if (SHELLS.size() > 64) {
            SHELLS.remove(0);
        }
        for (int i = 0; i < 10; i++) {
            double a = Math.PI * 2.0D * i / 10.0D;
            send(level, P_FLAME, sx + Math.cos(a) * 0.40D, sy + Math.sin(a) * 0.40D,
                    sz + Math.sin(a * 2.0D) * 0.22D, 1, 0.03D, 0.03D, 0.03D, 0.01D);
        }
        send(level, P_FLAME, sx, sy, sz, 5, 0.14D, 0.14D, 0.14D, 0.02D);
    }

    /** R1539：齐射发射音改用火球（烈焰人）。每轮齐射只响一次，避免 8 颗炮弹各响一遍叠成噪音。 */
    public static void tornadoVolleySound(ServerLevel level, EntityBulletAngel angel) {
        sound(level, angel, S_FIREBALL, 0.85F, 1.0F);
    }

    /** 龙卷风被收掉时把属于她的在飞炮弹一起清掉。 */
    public static void clearTornadoShells(UUID owner) {
        SHELLS.removeIf(s -> s.angel.m_20148_().equals(owner));
    }

    /** R1454：被卷在漏斗里的单位每 10 拍吃 1 点随机非虚空伤害（归属天使，切磋限伤照常）。 */
    public static void tornadoSpinDot(ServerLevel level, EntityBulletAngel angel,
                                      LivingEntity target) {
        List<Holder<DamageType>> types = shellDamageTypes(level);
        if (types.isEmpty()) {
            return;
        }
        Holder<DamageType> type = types.get(level.f_46441_.m_188503_(types.size()));
        target.m_6469_(new DamageSource(type, angel, angel),
                AngelTuning.skill(AngelTuning.tornadoDamage()));
        // R1859：接触即禁疗——伤害被脚本 Boss 取消也要挂上。
        com.maidsmart.combat.TornadoSuppression.apply(target);
    }

    private static void tickTornadoShells(ServerLevel level, EntityBulletAngel angel) {
        long now = level.m_46467_();
        // R1458：炮弹命中会走一次真实伤害，目标反伤 / 天使当场倒下都可能重入
        // （复活开场会 clearTornadoShells）。所以先拍快照再逐个处理，绝不在原表上迭代。
        java.util.List<TornadoShell> snapshot = new java.util.ArrayList<>(SHELLS);
        for (TornadoShell s : snapshot) {
            if (!SHELLS.contains(s)) {
                continue;
            }
            if (s.level != level || !s.angel.m_20148_().equals(angel.m_20148_())) {
                continue;
            }
            if (now - s.startTick > s.flightTicks + 20L) {
                SHELLS.remove(s);
                continue;
            }
            double t = Math.min(1.0D, (now - s.startTick) / (double) s.flightTicks);
            double px = s.sx + (s.ex - s.sx) * t;
            double py = s.sy + (s.ey - s.sy) * t;
            double pz = s.sz + (s.ez - s.sz) * t;
            // 直线弹：撞到有碰撞体积的方块就在落点炸开，玩家可以靠掩体挡
            // R1459：不能只看 isAir——龙卷风的隐藏光源、草、火把都没有碰撞，
            // 炮弹从半高处发射时正好穿过它们，会被误判成「撞墙」而当场哑火。
            BlockPos shellPos = BlockPos.m_274561_(px, py, pz);
            if (!level.m_8055_(shellPos).m_60812_(level, shellPos).m_83281_()) {
                SHELLS.remove(s);
                shellImpact(level, s, px, py, pz);
                continue;
            }
            for (int i = 1; i <= 5; i++) {
                double bt = Math.max(0.0D, t - i * 0.05D);
                streak(level, P_FLAME,
                        s.sx + (s.ex - s.sx) * bt,
                        s.sy + (s.ey - s.sy) * bt,
                        s.sz + (s.ez - s.sz) * bt, 0.012D);
            }
            send(level, P_FLAME, px, py, pz, 4, 0.08D, 0.08D, 0.08D, 0.01D);
            if (t >= 1.0D) {
                SHELLS.remove(s);
                shellImpact(level, s, px, py, pz);
            }
        }
    }

    /** 落点 AOE：对半径内所有有效目标结算同一份伤害（类型由炮弹决定）。 */
    private static void shellImpact(ServerLevel level, TornadoShell s, double x, double y, double z) {
        double radius = tornadoShellRadius(s.phase);
        // R1458：落点不再做爆炸效果——只留一小圈火焰冲击与几点末影火星，避免「炮弹像 TNT」。
        // 仍然全是粒子，不改方块、不产生爆炸伤害；结算只走下面的 isTornadoTarget 名单。
        int ring = 14;
        for (int i = 0; i < ring; i++) {
            double a = Math.PI * 2.0D * i / ring;
            send(level, P_FLAME, x + Math.cos(a) * radius * 0.42D, y + 0.10D,
                    z + Math.sin(a) * radius * 0.42D, 1, 0.02D, 0.02D, 0.02D, 0.02D);
        }
        send(level, P_FLAME, x, y + 0.12D, z, 10, radius * 0.22D, 0.22D, radius * 0.22D, 0.02D);
        send(level, P_END_ROD, x, y + 0.35D, z, 10, radius * 0.32D, 0.22D, radius * 0.32D, 0.04D);
        AABB box = new AABB(x - radius, y - radius, z - radius,
                x + radius, y + radius, z + radius);
        // R1473：坠星之罚/炼狱烽烟只吸附——炮弹不再附带原版受击击退（0.4 上抛）
        // R1666：切磋保护——炮弹固定 10 点魔法伤害，不再连击递增
        boolean duel = AngelRules.duelProtectionFor(s.angel);
        DamageSource source = duel
                ? AngelRules.magicSource(s.angel)
                : (EntityBulletAngel.isPullOnlyTornadoPhase(s.phase)
                ? new DamageSource(s.damageType, null, s.angel)
                : new DamageSource(s.damageType, s.angel, s.angel));
        for (LivingEntity e : level.m_45976_(LivingEntity.class, box)) {
            // R1457：友伤硬闸——爆点再大也只打 isTornadoTarget 认的敌人，自己与友军直接跳过
            if (e == s.angel || com.maidsmart.combat.FriendlyFireGuard.isFriendly(s.angel, e)
                    || !s.angel.isAngelAttackTarget(e)) {
                continue;
            }
            if (e.m_20275_(x, y, z) > radius * radius) {
                continue;
            }
            // R1859：禁疗按「接触」结算，不再要求 hurt 返回 true。脚本 Boss（新生心智等）
            // 会在 LivingAttackEvent 里取消伤害并直接 setHealth 回满，按命中结算就永远挂不上。
            com.maidsmart.combat.TornadoSuppression.apply(e);
            // R1877：炮弹基础伤害走配置（默认 10），再乘技能总倍率
            float damage = AngelTuning.skill(AngelTuning.shellDamage());
            float hpBefore = e.m_21223_();
            boolean hit = e.m_6469_(source, damage);
            // R1787：1.20.1 万法皆通会吞掉女仆的血量写入——龙卷炮弹对女仆走注入
            if (e instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                    && e.m_6084_() && !e.m_5833_()
                    && e.m_21223_() >= hpBefore - 0.01F) {
                hit |= AngelRules.forceMaidDamage(e, source, hpBefore, damage,
                        AngelRules.maidDamageFloor(s.angel, e), false, "炮弹·女仆");
            }
            if (hit && !AngelRules.isProtected(e)) {
                applyShellEffect(e, s.phase);
            }
        }
    }

    /** 阶段专属弹效：p5 点燃 / p6 缓速 / p7 虚弱 / p8 反胃 / p9 全部。 */
    private static void applyShellEffect(LivingEntity target, int phase) {
        if (phase >= 9) {
            target.m_20254_(4);
            shellEffect(target, "slowness", 60, 1);
            shellEffect(target, "weakness", 60, 0);
        } else if (phase >= 8) {
            shellEffect(target, "nausea", 100, 0);
        } else if (phase >= 7) {
            shellEffect(target, "weakness", 80, 0);
        } else if (phase >= 6) {
            shellEffect(target, "slowness", 80, 0);
        } else if (phase >= 5) {
            target.m_20254_(3);
        }
    }

    private static void shellEffect(LivingEntity target, String path, int ticks, int amplifier) {
        if (target instanceof net.minecraft.world.entity.player.Player) {
            return; // R1528：玩家不吃段位副效果
        }
        var effect = net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS
                .getValue(new ResourceLocation("minecraft", path));
        if (effect != null) {
            target.m_7292_(new MobEffectInstance(effect, ticks, amplifier, false, false));
        }
    }

    /** 第 4 段·六翼：光环 + 左右各一只原地扇动的翅膀；锚点在转场开始时冻结。 */
    private static void wingTransition(ServerLevel level, EntityBulletAngel angel,
                                       double x, double y, double z, double yawDeg, int elapsed) {
        double yaw = Math.toRadians(yawDeg);
        double fx = -Math.sin(yaw);
        double fz = Math.cos(yaw);
        double rx = -fz;
        double rz = fx;
        double haloRadius = 3.2D;
        int haloSteps = 40;
        int drawn = Math.min(haloSteps, (elapsed + 1) * haloSteps / 40);
        for (int i = 0; i < drawn; i++) {
            double a = -Math.PI / 2.0D + Math.PI * 2.0D * i / haloSteps;
            // R1424：天启羽化整体转白——光环只留白粒子
            // R1425：光环也只用白色粒子（末影光），且整体抬到半空。
            send(level, P_END_ROD,
                    x + Math.cos(a) * haloRadius,
                    y + 5.2D + Math.sin(a * 2.0D) * 0.05D,
                    z + Math.sin(a) * haloRadius, 1, 0.0D, 0.01D, 0.0D, 0.0D);
        }
        if (elapsed % 2 == 0) {
            double fade = elapsed < 80 ? 1.0D : Math.max(0.0D, (120 - elapsed) / 40.0D);
            int points = Math.max(10, (int) (34 * fade));
            // R1425：白色粒子叠三层同扇；整对翅膀抬到半空（y+3.6），左右从更远处分开。
            double flap = Math.sin(elapsed * 0.24D);
            for (int side = -1; side <= 1; side += 2) {
                for (int layer = 0; layer < 3; layer++) {
                    for (int i = 0; i < points; i++) {
                        double t = i / (double) (points - 1);
                        double span = 1.7D + t * 7.0D;
                        double lift = Math.sin(t * Math.PI) * 1.9D;
                        double up = lift + flap * (0.25D + t * 0.95D) - layer * 0.10D;
                        double fwd = -0.25D - t * 1.0D - flap * 0.22D - layer * 0.08D;
                        streak(level, P_END_ROD,
                                x + rx * side * (span + layer * 0.18D) + fx * fwd,
                                y + 3.6D + up,
                                z + rz * side * (span + layer * 0.18D) + fz * fwd, 0.012D);
                    }
                }
            }
        }
        if (elapsed == 0 || elapsed == 60) {
            sound(level, angel, S_BEACON_ON, 0.7F, 1.1F);
        }
    }

    /** 第 5 段·陨星：不再只放三颗脚本陨石，整段由 phaseHazardTick 持续落星。 */
    private static void meteorTransition(ServerLevel level, EntityBulletAngel angel,
                                         double x, double y, double z, int elapsed) {
        if (elapsed == 0) {
            send(level, P_FLASH, x, y + 1.0D, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            ring(level, angel, 7.0D, 0.22D, 32);
            send(level, P_SMOKE, x, y + 0.4D, z, 18, 2.6D, 0.5D, 2.6D, 0.05D);
            sound(level, angel, S_EXPLODE, 0.55F, 0.62F);
        }
        if (elapsed % 8 == 0) {
            send(level, P_FLAME, x, y + 0.35D, z, 6, 3.0D, 0.2D, 3.0D, 0.03D);
        }
    }

    /** 第 6 段·弹幕：四臂各三根粒子棒，整体绕她旋转；比上一版稀一半。 */
    private static void bulletTransition(ServerLevel level, EntityBulletAngel angel,
                                         double x, double y, double z, int elapsed) {
        if (elapsed % 2 == 0) {
            for (int arm = 0; arm < 4; arm++) {
                double base = arm * Math.PI / 2.0D + elapsed * 0.08D;
                for (int rod = 0; rod < 3; rod++) {
                    double radius = 1.5D + rod * 1.25D;
                    for (int j = 0; j < 4; j++) {
                        double a = base + j * 0.07D;
                        double rr = radius + j * 0.20D;
                        streak(level, j % 2 == 0 ? P_FLAME : P_HIT,
                                x + Math.cos(a) * rr, y + 1.2D + rod * 0.30D,
                                z + Math.sin(a) * rr, 0.02D);
                    }
                }
            }
        }
        if (elapsed % 16 == 0) {
            for (int i = 0; i < 24; i++) {
                double a = Math.PI * 2.0D * i / 24.0D + elapsed * 0.03D;
                send(level, i % 3 == 0 ? P_HIT : P_FLAME,
                        x + Math.cos(a) * 1.2D, y + 1.3D,
                        z + Math.sin(a) * 1.2D, 1, 0.0D, 0.0D, 0.0D, 0.50D);
            }
            send(level, P_SMOKE, x, y + 1.25D, z, 3, 0.25D, 0.25D, 0.25D, 0.02D);
            sound(level, angel, S_CROSSBOW, 0.55F, 1.0F);
        }
    }

    /** 第 7 段·秘仪：三环、八辐条与双螺旋保留，但点数减半，留出呼吸感。 */
    private static void runeTransition(ServerLevel level, EntityBulletAngel angel,
                                       double x, double y, double z, int elapsed) {
        if (elapsed % 2 != 0) {
            return;
        }
        double spin = elapsed * 0.04D;
        for (int ring = 0; ring < 3; ring++) {
            double radius = 7.6D - ring * 2.2D;
            int points = 22 - ring * 4;
            for (int i = 0; i < points; i++) {
                double a = Math.PI * 2.0D * i / points + spin * (ring + 1);
                ParticleOptions type = ring == 0 ? P_WITCH
                        : (i % 3 == 0 ? P_ENCHANT : P_PORTAL);
                streak(level, type, x + Math.cos(a) * radius,
                        y + 0.10D + ring * 0.05D, z + Math.sin(a) * radius, 0.01D);
            }
        }
        for (int spoke = 0; spoke < 8; spoke++) {
            double a = spoke * Math.PI / 4.0D - spin;
            for (int i = 0; i < 7; i++) {
                double rr = 0.9D + i * 0.80D;
                streak(level, i % 4 == 0 ? P_SPARK : P_WITCH,
                        x + Math.cos(a) * rr, y + 0.15D,
                        z + Math.sin(a) * rr, 0.01D);
            }
        }
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI / 3.0D + spin * 2.0D;
            send(level, P_ENCHANT, x + Math.cos(a) * 6.4D, y + 1.0D,
                    z + Math.sin(a) * 6.4D, 1, 0.15D, 0.15D, 0.15D, 0.02D);
        }
        if (elapsed % 6 == 0) {
            for (int arm = 0; arm < 2; arm++) {
                for (int i = 0; i < 12; i++) {
                    double a = arm * Math.PI + i * 0.48D + elapsed * 0.08D;
                    double rr = 2.4D - i * 0.03D;
                    streak(level, i % 3 == 0 ? P_PORTAL : P_ENCHANT,
                            x + Math.cos(a) * rr, y + 0.5D + i * 0.65D,
                            z + Math.sin(a) * rr, 0.02D);
                }
            }
        }
        if (elapsed == 0) {
            sound(level, angel, S_BEACON_SELECT, 0.65F, 1.3F);
            sound(level, angel, S_PORTAL, 0.45F, 1.7F);
        }
    }

    /** 第 8 段·圣物：三重金环、八根光柱与冠冕保留，粒子密度减半。 */
    private static void relicTransition(ServerLevel level, EntityBulletAngel angel,
                                        double x, double y, double z, int elapsed) {
        if (elapsed % 2 != 0) {
            return;
        }
        double pulse = 1.0D + Math.sin(elapsed * 0.2D) * 0.06D;
        for (int ring = 0; ring < 3; ring++) {
            double radius = (4.6D - ring * 1.1D) * pulse;
            double height = 0.5D + ring * 2.0D;
            for (int i = 0; i < 24; i++) {
                double a = Math.PI * 2.0D * i / 24.0D + elapsed * 0.03D * (ring + 1);
                streak(level, i % 4 == 0 ? P_END_ROD : P_TOTEM,
                        x + Math.cos(a) * radius, y + height,
                        z + Math.sin(a) * radius, 0.01D);
            }
        }
        if (elapsed % 6 == 0) {
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4.0D;
                for (int j = 0; j < 8; j++) {
                    double h = 0.5D + j * 1.35D;
                    streak(level, j % 3 == 0 ? P_END_ROD : P_TOTEM,
                            x + Math.cos(a) * 5.2D, y + h,
                            z + Math.sin(a) * 5.2D, 0.01D);
                }
            }
        }
        if (elapsed % 2 == 0) {
            double crownY = y + 5.7D + Math.sin(elapsed * 0.12D) * 0.15D;
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI * 2.0D / 8.0D + elapsed * 0.05D;
                send(level, i % 2 == 0 ? P_TOTEM : P_ENCHANT,
                        x + Math.cos(a) * 1.4D, crownY,
                        z + Math.sin(a) * 1.4D, 1, 0.0D, 0.01D, 0.0D, 0.0D);
            }
        }
        if (elapsed == 0) {
            sound(level, angel, S_TOTEM, 0.8F, 0.95F);
            sound(level, angel, S_BEACON_ON, 0.6F, 1.15F);
        }
    }

    /** 第 9 段·龙陨：白核 + 粉紫放射光束，照末影龙死亡那一幕。 */
    private static void dragonBurst(ServerLevel level, EntityBulletAngel angel, int strength) {
        double x = ex(angel);
        double y = ey(angel) + 1.3D;
        double z = ez(angel);
        send(level, P_FLASH, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        send(level, P_END_ROD, x, y, z, 50 + strength * 15, 1.6D, 1.6D, 1.6D, 0.40D);
        send(level, P_TOTEM, x, y, z, 18 + strength * 5, 1.2D, 1.2D, 1.2D, 0.25D);
        int rays = 20 + strength * 4;
        for (int r = 0; r < rays; r++) {
            double theta = r * 2.399963D;
            double phi = (r % 9 - 4) * 0.18D + 0.4D;
            double dx = Math.cos(theta) * Math.cos(phi);
            double dy = Math.sin(phi);
            double dz = Math.sin(theta) * Math.cos(phi);
            int length = 24 + (r % 5) * 7;
            ParticleOptions ray = r % 3 == 0 ? P_END_ROD
                    : new DustParticleOptions(new Vector3f(1.0F, 0.34F, 0.86F), 1.8F);
            for (int i = 2; i < length; i += 2) {
                streak(level, ray, x + dx * i, y + dy * i, z + dz * i, 0.02D);
            }
        }
        send(level, P_SONIC, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        // R1434：死亡/终局不再播末影龙死亡音效
    }

    /** 第 9 段·终局：多次白核放射，110 拍收成最后一次白闪。 */
    private static void finaleTransition(ServerLevel level, EntityBulletAngel angel,
                                         double x, double y, double z, int elapsed) {
        if (elapsed == 0 || elapsed == 24 || elapsed == 48 || elapsed == 72 || elapsed == 96) {
            dragonBurst(level, angel, elapsed == 0 ? 4 : 3);
        }
        if (elapsed % 4 == 0) {
            send(level, P_END_ROD, x, y + 1.3D, z, 3, 0.6D, 0.6D, 0.6D, 0.02D);
        }
        if (elapsed == 112) {
            send(level, P_FLASH, x, y + 1.2D, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            send(level, P_END_ROD, x, y + 1.2D, z, 120, 3.0D, 3.0D, 3.0D, 0.40D);
            sound(level, angel, S_EXPLODE, 0.8F, 0.6F);
        }
    }

    /** 复活开始：白闪 + 光柱 + 末地门开启声（旋转交给动画，实体本身不再转）。 */
    public static void reviveStart(ServerLevel level, EntityBulletAngel angel) {
        try {
            ring(level, angel, 2.5D, 0.2D, 48);
            send(level, ParticleTypes.f_123747_, angel.m_20185_(), angel.m_20186_() + 1.0D,
                    angel.m_20189_(), 1, 0.0D, 0.0D, 0.0D, 0.0D);
            beam(level, angel, 1.0D, 26.0D, 12);
            level.m_5594_(null, angel.m_20183_(), SoundEvents.f_11860_, SoundSource.PLAYERS, 0.55F, 1.3F);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.reviveStart", ignored);
        }
    }

    /** 复活期间每拍：段位越高，光柱脉冲与传送门越多；近身粒子刻意收少一些。 */
    public static void reviveTick(ServerLevel level, EntityBulletAngel angel, int tier) {
        try {
            long t = level.m_46467_();
            if (tier >= 4 && t % 20L == 0L) {
                beam(level, angel, 0.7D, 14.0D + tier * 2.0D, 8 + tier / 2);
            }
            if (tier >= 6 && t % 20L == 0L) {
                send(level, ParticleTypes.f_123760_, angel.m_20185_(), angel.m_20186_() + 1.0D,
                        angel.m_20189_(), 2, 0.8D, 1.2D, 0.8D, 0.03D);
                send(level, ParticleTypes.f_123789_, angel.m_20185_(), angel.m_20186_() + 0.6D,
                        angel.m_20189_(), 1, 0.6D, 0.8D, 0.6D, 0.02D);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.reviveTick", ignored);
        }
    }

    /**
     * R1419：复活开始 / 完成各炸一次——只看效果，不生成爆炸实体，不改地形也不伤人。
     */
    public static void reviveBlast(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_() + 1.0D;
            double z = angel.m_20189_();
            send(level, ParticleTypes.f_123812_, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            send(level, ParticleTypes.f_123813_, x, y, z, 12, 0.9D, 0.6D, 0.9D, 0.0D);
            send(level, ParticleTypes.f_123747_, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            send(level, ParticleTypes.f_123810_, x, y, z, 90, 1.4D, 1.2D, 1.4D, 0.38D);
            send(level, ParticleTypes.f_123767_, x, y, z, 30, 1.1D, 1.0D, 1.1D, 0.24D);
            send(level, ParticleTypes.f_123809_, x, y, z, 24, 1.6D, 1.0D, 1.6D, 0.12D);
            ring(level, angel, 3.0D, 0.25D, 36);
            send(level, P_SONIC, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            shockwave(level, x, y, z, 1.1D, 0.62D);
            level.m_5594_(null, angel.m_20183_(), SoundEvents.f_11913_, SoundSource.PLAYERS,
                    0.9F, 0.85F);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.reviveBlast", ignored);
        }
    }

    /**
     * R1420：复活完成瞬间，把外围那圈“空气里的粒子”向外炸开——它们不是凭空消失，
     * 而是从 4~8 格处四散冲出，和体内的爆炸一起收住整段演出。
     */
    public static void reviveAmbientBurst(ServerLevel level, EntityBulletAngel angel, int tier) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            int count = 28 + tier * 6;
            double ring = 3.6D + tier * 0.25D;
            for (int i = 0; i < count; i++) {
                double a = Math.PI * 2.0D * i / count + (level.f_46441_.m_188500_() - 0.5D) * 0.18D;
                double r = ring + (i % 8) * 0.55D + level.f_46441_.m_188500_() * 0.25D;
                double yy = y + 0.2D + level.f_46441_.m_188500_() * 2.8D;
                var type = i % 3 == 0 ? accent(tier) : ParticleTypes.f_123810_;
                send(level, type, x + Math.cos(a) * r, yy, z + Math.sin(a) * r,
                        1, 0.05D, 0.05D, 0.05D, 0.42D);
                if (tier >= 5 && i % 5 == 0) {
                    send(level, ParticleTypes.f_123760_,
                            x + Math.cos(a) * (r + 0.8D), yy + 0.3D, z + Math.sin(a) * (r + 0.8D),
                            1, 0.05D, 0.05D, 0.05D, 0.30D);
                }
                if (tier >= 7 && i % 7 == 0) {
                    send(level, ParticleTypes.f_175830_,
                            x + Math.cos(a) * (r - 0.9D), yy + 0.6D, z + Math.sin(a) * (r - 0.9D),
                            1, 0.04D, 0.04D, 0.04D, 0.36D);
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.reviveAmbientBurst", ignored);
        }
    }

    /**
     * R1420：复活期间空气里的外围粒子——不再贴着她堆，而是在 4~10 格半径内缓慢上升、
     * 绕圈；段位越高，圈数与粒子数越多。让“复活”看起来像整片空气在回应她。
     */
    public static void reviveAmbient(ServerLevel level, EntityBulletAngel angel, int tier, float progress) {
        try {
            long t = level.m_46467_();
            if (t % 4L != 0L) {
                return;
            }
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            int rings = Math.min(6, 2 + tier);
            int count = 10 + tier * 5;
            ParticleOptions accentParticle = accent(tier);
            // R1486：绕体粒子掺入真金与本阶段血条色；段位越高金色占比越高，封顶 50%
            ParticleOptions goldParticle = new DustParticleOptions(
                    new Vector3f(1.00F, 0.76F, 0.12F), 1.2F);
            float[] barColor = phaseBarColor(tier);
            ParticleOptions barParticle = new DustParticleOptions(
                    new Vector3f(barColor[0], barColor[1], barColor[2]), 1.1F);
            float goldShare = Math.min(0.5F, tier * 0.06F);
            for (int i = 0; i < count; i++) {
                double a = t * 0.018D + i * (Math.PI * 2.0D / count);
                double r = 4.0D + (i % rings) * (1.0D + tier * 0.10D);
                double rise = (t * 0.03D + i * 0.37D) % 6.5D;
                double yy = y + 0.2D + rise;
                double roll = (i * 0.61803398875D + t * 0.017D) % 1.0D;
                ParticleOptions pick;
                if (roll < goldShare) {
                    pick = goldParticle;
                } else if (roll < goldShare + 0.25D) {
                    pick = barParticle;
                } else {
                    pick = i % 3 == 0 ? accentParticle : ParticleTypes.f_123810_;
                }
                streak(level, pick, x + Math.cos(a) * r, yy, z + Math.sin(a) * r, 0.01D);
                if (tier >= 4 && i % 5 == 0) {
                    streak(level, ParticleTypes.f_123760_,
                            x + Math.cos(a + 0.4D) * (r + 0.8D), yy + 0.4D,
                            z + Math.sin(a + 0.4D) * (r + 0.8D), 0.02D);
                }
                if (tier >= 7 && i % 7 == 0) {
                    streak(level, ParticleTypes.f_175830_,
                            x + Math.cos(a - 0.5D) * (r - 0.9D), yy + 0.8D,
                            z + Math.sin(a - 0.5D) * (r - 0.9D), 0.02D);
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.reviveAmbient", ignored);
        }
    }

    /**
     * R1420：复活后半段透出“下一段的预兆”——不同段用不同母题，远远一看就知道
     * 她起身之后要拿什么、要放什么。只在最后 45% 出现，避免抢掉复活本身的留白。
     */
    public static void reviveOmen(ServerLevel level, EntityBulletAngel angel, int nextPhase, float progress) {
        try {
            if (progress < 0.55F || level.m_46467_() % 10L != 0L) {
                return;
            }
            reviveOmenRun(level, angel, angel.m_20185_(), angel.m_20186_(), angel.m_20189_(),
                    nextPhase, progress, level.m_46467_());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.reviveOmen", ignored);
        }
    }

    /** 复活后半段的“下一段预兆”：每一段都先把大场面的轮廓立起来，转身即可接上正片。 */
    private static void reviveOmenRun(ServerLevel level, EntityBulletAngel angel, double x,
                                      double y, double z, int nextPhase, float progress, long time) {
        int tier = Math.max(1, Math.min(AngelRules.LAST_PHASE, nextPhase));
        double grow = Math.min(1.0D, (progress - 0.55F) / 0.45F);
        double r = 3.0D + grow * 2.0D;
        switch (tier) {
            case 1 -> {
                for (int volley = 0; volley < 3; volley++) {
                    double a = time * 0.04D + volley * Math.PI * 2.0D / 3.0D;
                    for (int i = 0; i < 20; i++) {
                        double d = 1.2D + i * 0.55D;
                        streak(level, i % 3 == 0 ? P_HIT : P_END_ROD,
                                x + Math.cos(a) * d, y + 1.1D + (i % 2) * 0.1D,
                                z + Math.sin(a) * d, 0.01D);
                    }
                }
            }
            case 2 -> {
                for (int i = 0; i < 48; i++) {
                    double a = Math.PI * 2.0D * i / 48.0D + time * 0.01D;
                    double rr = 4.0D + grow * 4.0D + (i % 4) * 0.7D;
                    send(level, i % 2 == 0 ? P_SMOKE : P_CLOUD,
                            x + Math.cos(a) * rr, y + 9.0D + grow * 3.0D + (i % 3) * 0.5D,
                            z + Math.sin(a) * rr, 1, 0.2D, 0.02D, 0.2D, 0.02D);
                }
                for (int i = 0; i < 12; i++) {
                    double a = i * 2.399D + time * 0.03D;
                    streak(level, P_SPARK, x + Math.cos(a) * (2.0D + i * 0.35D),
                            y + 0.3D + i * 0.55D, z + Math.sin(a) * (2.0D + i * 0.35D), 0.02D);
                }
            }
            case 3 -> {
                for (int arm = 0; arm < 4; arm++) {
                    for (int i = 0; i < 12; i++) {
                        double h = i / 12.0D;
                        double a = arm * Math.PI / 2.0D + h * 6.0D + time * 0.12D;
                        double rr = 1.0D + h * (2.0D + grow * 3.0D);
                        streak(level, i % 3 == 0 ? P_SPARK : P_CLOUD,
                                x + Math.cos(a) * rr, y + 0.4D + h * 10.0D,
                                z + Math.sin(a) * rr, 0.02D);
                    }
                }
            }
            case 4 -> {
                for (int side = -1; side <= 1; side += 2) {
                    for (int wing = 0; wing < 3; wing++) {
                        for (int i = 0; i < 14; i++) {
                            double t = i / 13.0D;
                            double d = (2.0D + grow * 5.0D) * t;
                            streak(level, i % 3 == 0 ? P_HIT : P_END_ROD,
                                    x + side * d,
                                    y + 1.0D + wing * 0.7D
                                            + Math.sin(t * Math.PI) * (1.6D - wing * 0.3D),
                                    z + side * d * 0.18D, 0.02D);
                        }
                    }
                }
            }
            case 5 -> {
                for (int m = 0; m < 3; m++) {
                    double a = m * Math.PI * 2.0D / 3.0D + time * 0.02D;
                    double mx = x + Math.cos(a) * (3.0D + m * 2.0D);
                    double mz = z + Math.sin(a) * (3.0D + m * 2.0D);
                    for (int i = 0; i < 18; i++) {
                        double t = i / 17.0D;
                        streak(level, i % 3 == 0 ? P_SOUL : P_FLAME,
                                mx + (1.0D - t) * 3.0D,
                                y + 4.0D + (1.0D - t) * (8.0D + grow * 8.0D),
                                mz + (1.0D - t) * 3.0D, 0.02D);
                    }
                }
            }
            case 6 -> {
                for (int wave = 0; wave < 3; wave++) {
                    for (int i = 0; i < 30; i++) {
                        double a = Math.PI * 2.0D * i / 30.0D + wave * 0.21D + time * 0.03D;
                        double rr = r + wave * 1.4D;
                        streak(level, wave % 2 == 0 ? P_FLAME : P_HIT,
                                x + Math.cos(a) * rr, y + 1.2D, z + Math.sin(a) * rr, 0.02D);
                    }
                }
            }
            case 7 -> {
                for (int ring = 0; ring < 3; ring++) {
                    double rr = (3.0D + grow * 4.0D) * (1.0D - ring * 0.22D);
                    for (int i = 0; i < 36; i++) {
                        double a = Math.PI * 2.0D * i / 36.0D + ring * 0.4D + time * 0.04D;
                        streak(level, i % 3 == 0 ? P_ENCHANT : P_WITCH,
                                x + Math.cos(a) * rr, y + 0.3D + ring * 0.35D,
                                z + Math.sin(a) * rr, 0.01D);
                    }
                }
                for (int arm = 0; arm < 2; arm++) {
                    for (int i = 0; i < 16; i++) {
                        double a = arm * Math.PI + i * 0.4D + time * 0.05D;
                        streak(level, P_PORTAL, x + Math.cos(a) * 2.2D,
                                y + 0.5D + i * 0.45D, z + Math.sin(a) * 2.2D, 0.02D);
                    }
                }
            }
            case 8 -> {
                for (int ring = 0; ring < 3; ring++) {
                    double rr = 2.0D + ring * 1.6D + grow * 1.5D;
                    for (int i = 0; i < 36; i++) {
                        double a = Math.PI * 2.0D * i / 36.0D + time * 0.02D * (ring + 1);
                        streak(level, i % 4 == 0 ? P_END_ROD : P_TOTEM,
                                x + Math.cos(a) * rr, y + 0.5D + ring * 1.6D,
                                z + Math.sin(a) * rr, 0.01D);
                    }
                }
                send(level, P_TOTEM, x, y + 3.0D, z, 10, 1.6D, 0.4D, 1.6D, 0.04D);
            }
            default -> {
                // 8→9：先把末影龙死亡光柱立起来，再让八向龙息扫过来
                if (grow > 0.55D) {
                    for (int i = 0; i < 48; i++) {
                        double a = Math.PI * 2.0D * i / 48.0D;
                        send(level, P_END_ROD, x + Math.cos(a) * (5.0D + grow * 3.0D),
                                y + 0.4D + grow * 3.0D,
                                z + Math.sin(a) * (5.0D + grow * 3.0D),
                                1, 0.05D, 0.0D, 0.05D, 0.15D);
                    }
                }
                for (int dir = 0; dir < 8; dir++) {
                    double a = dir * Math.PI / 4.0D + time * 0.02D;
                    for (int i = 0; i < 10; i++) {
                        double d = 2.0D + i * 0.8D;
                        streak(level, i % 3 == 0 ? P_BREATH : P_END_ROD,
                                x + Math.cos(a) * d,
                                y + 1.8D + grow * 1.5D + (i % 2) * 0.15D,
                                z + Math.sin(a) * d, 0.02D);
                    }
                }
                if (time % 40L == 0L) {
                    dragonBurst(level, angel, 2);
                }
            }
        }
    }


    /**
     * R1421：用真实 Display 实体搭出的舞台道具——光翼、陨星、螺旋火线、法阵、圣物与龙柱。
     * 不再是粒子拼形状；每个部件都会跟随/围绕她，转场结束统一 discard。
     */
    public static final class SetPiece {
        private final int phase;
        private final List<Part> parts = new ArrayList<>();
        private boolean cleared;
        private EntityBulletAngel owner;

        private SetPiece(int phase) {
            this.phase = phase;
        }

        public static SetPiece create(ServerLevel level, EntityBulletAngel angel, int phase) {
            SetPiece piece = new SetPiece(phase);
            piece.owner = angel;
            try {
                switch (phase) {
                    case 4 -> piece.buildWings(level, angel);
                    case 5 -> piece.buildMeteors(level);
                    case 6 -> piece.buildBullets(level);
                    case 7 -> piece.buildCircle(level, angel);
                    case 8 -> piece.buildRelics(level, angel);
                    case 9 -> piece.buildPillar(level, angel);
                    default -> {
                    }
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelVfx.SetPiece.create", ignored);
            }
            return piece.parts.isEmpty() ? null : piece;
        }

        public void tick(ServerLevel level, EntityBulletAngel angel, int elapsed) {
            if (this.cleared) {
                return;
            }
            try {
                float yaw = eyaw(angel);
                double rad = Math.toRadians(yaw);
                double fx = -Math.sin(rad);
                double fz = Math.cos(rad);
                double rx = -fz;
                double rz = fx;
                for (Part part : this.parts) {
                    part.tick(angel, elapsed, yaw, rx, rz, fx, fz);
                }
                if (this.phase == 5 && (elapsed == 18 || elapsed == 54 || elapsed == 90)) {
                    sound(level, angel, S_EXPLODE, 0.8F, 0.8F);
                }
                if (this.phase == 6 && elapsed % 12 == 0) {
                    sound(level, angel, S_CROSSBOW, 0.7F, 1.0F);
                }
                if (this.phase == 9 && elapsed == 60) {
                    // R1434：末影龙死亡音效已移除
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelVfx.SetPiece.tick", ignored);
            }
        }

        public void clear() {
            if (this.cleared) {
                return;
            }
            this.cleared = true;
            for (Part part : this.parts) {
                if (isAlive(part.entity)) {
                    discardEntity(part.entity);
                }
            }
            this.parts.clear();
        }

        /** 三对光翼：每层一只鞘翅模型，向两侧展开；头顶再压一圈光环。 */
        private void buildWings(ServerLevel level, EntityBulletAngel angel) {
            for (int side = -1; side <= 1; side += 2) {
                for (int layer = 0; layer < 3; layer++) {
                    Display.ItemDisplay wing = newItemDisplay(level);
                    loadDisplay(wing, displayTag(2.8F, 2.8F, 2.8F, false, -1));
                    itemStack(wing, stackOf("minecraft:elytra"));
                    this.add(level, wing, side * (2.0D + layer * 0.9D),
                            2.2D + layer * 0.7D, -0.15D,
                            side * (52.0F + layer * 5.0F), -12.0F,
                            0, 0.0D, 0.0F, 0);
                }
            }
            Display.TextDisplay halo = newTextDisplay(level);
            // R1470：光环改纯白并放大一圈，像真正的天使光环
            loadDisplay(halo, textTag("○", "#FFFFFF", 3.8F, 3.8F, 1.0F));
            this.add(level, halo, 0.0D, 4.1D, 0.0D, 0.0F, 0.0F, 0, 0.0D, 0.0F, 0);
            sound(level, angel, S_BEACON_ON, 0.8F, 1.1F);
        }

        /** 三颗陨星：真实岩浆块从高空落到三个方向，落点保留焦黑块。 */
        private void buildMeteors(ServerLevel level) {
            for (int i = 0; i < 3; i++) {
                Display.BlockDisplay meteor = newBlockDisplay(level);
                CompoundTag tag = displayTag(1.7F, 1.7F, 1.7F, false, 0xFFFFA23A);
                putTag(tag, "block_state", blockStateTag(blockOf("minecraft:magma_block")));
                loadDisplay(meteor, tag);
                double angle = Math.toRadians(i * 120.0D + 30.0D);
                this.add(level, meteor, Math.cos(angle) * 6.0D, 0.0D,
                        Math.sin(angle) * 6.0D, 0.0F, 0.0F, 2, 0.0D, 0.0F, i * 36);
            }
        }

        /** 六臂螺旋火线：每臂五根真实烈焰棒，绕着她旋转并逐层升高。 */
        private void buildBullets(ServerLevel level) {
            for (int arm = 0; arm < 6; arm++) {
                for (int i = 0; i < 5; i++) {
                    Display.ItemDisplay rod = newItemDisplay(level);
                    loadDisplay(rod, displayTag(0.35F, 0.35F, 2.1F, false, 0xFFFF7A00));
                    itemStack(rod, stackOf("minecraft:blaze_rod"));
                    this.add(level, rod, 0.0D, 1.2D + i * 0.32D, 0.0D,
                            arm * 60.0F + i * 7.0F, 18.0F,
                            1, 1.5D + i * 0.95D, 0.16F, 0);
                }
            }
        }

        /** 地面三层法阵 + 八条辐条 + 八枚旋转符文。 */
        private void buildCircle(ServerLevel level, EntityBulletAngel angel) {
            float[] radii = {7.0F, 4.5F, 2.5F};
            float[] heights = {0.06F, 0.10F, 0.14F};
            for (int i = 0; i < 3; i++) {
                Display.TextDisplay ring = newTextDisplay(level);
                loadDisplay(ring, textTag("○", "#C9A6FF", radii[i], radii[i], 1.0F));
                this.add(level, ring, 0.0D, heights[i], 0.0D, 0.0F, 90.0F,
                        0, 0.0D, 0.0F, 0);
            }
            for (int i = 0; i < 8; i++) {
                Display.BlockDisplay spoke = newBlockDisplay(level);
                CompoundTag tag = displayTag(0.12F, 0.12F, 7.2F, false, 0xFFC9A6FF);
                putTag(tag, "block_state", blockStateTag(blockOf("minecraft:end_rod")));
                loadDisplay(spoke, tag);
                this.add(level, spoke, 0.0D, 0.12D, 0.0D, i * 45.0F, 90.0F,
                        0, 0.0D, 0.0F, 0);
            }
            for (int i = 0; i < 8; i++) {
                Display.TextDisplay rune = newTextDisplay(level);
                CompoundTag tag = textTag("◇", "#E6D4FF", 1.4F, 1.4F, 1.0F);
                putString(tag, "billboard", "center");
                loadDisplay(rune, tag);
                this.add(level, rune, 0.0D, 1.0D, 0.0D, i * 45.0F, 0.0F,
                        1, 6.2D, 0.012F, 0);
            }
            sound(level, angel, S_BEACON_SELECT, 0.7F, 1.3F);
            sound(level, angel, S_PORTAL, 0.5F, 1.7F);
        }

        /** 三重金环 + 八根圣物光柱 + 头顶冠冕。 */
        private void buildRelics(ServerLevel level, EntityBulletAngel angel) {
            float[] radii = {4.6F, 3.3F, 2.2F};
            float[] heights = {0.5F, 3.0F, 5.5F};
            for (int i = 0; i < 3; i++) {
                Display.TextDisplay ring = newTextDisplay(level);
                loadDisplay(ring, textTag("○", "#FFD77A", radii[i], radii[i], 1.0F));
                this.add(level, ring, 0.0D, heights[i], 0.0D, 0.0F, 90.0F,
                        0, 0.0D, 0.0F, 0);
            }
            for (int i = 0; i < 8; i++) {
                Display.BlockDisplay beam = newBlockDisplay(level);
                CompoundTag tag = displayTag(0.35F, 11.0F, 0.35F, false, 0xFFFFD77A);
                putTag(tag, "block_state", blockStateTag(blockOf("minecraft:end_rod")));
                loadDisplay(beam, tag);
                double angle = Math.toRadians(i * 45.0D);
                this.add(level, beam, Math.cos(angle) * 5.2D, 5.5D,
                        Math.sin(angle) * 5.2D, 0.0F, 0.0F, 0, 0.0D, 0.0F, 0);
            }
            Display.ItemDisplay crown = newItemDisplay(level);
            loadDisplay(crown, displayTag(1.7F, 1.7F, 1.7F, false, 0xFFFFD77A));
            itemStack(crown, stackOf("minecraft:golden_helmet"));
            this.add(level, crown, 0.0D, 5.8D, 0.0D, 0.0F, 0.0F, 0, 0.0D, 0.0F, 0);
            sound(level, angel, S_TOTEM, 0.9F, 0.95F);
            sound(level, angel, S_BEACON_ON, 0.7F, 1.15F);
        }

        /** 龙陨：一根真实的 64 格末地烛光柱 + 三圈白色冲击环。 */
        private void buildPillar(ServerLevel level, EntityBulletAngel angel) {
            Display.BlockDisplay pillar = newBlockDisplay(level);
            CompoundTag tag = displayTag(3.0F, 64.0F, 3.0F, false, 0xFFFFF4D6);
            putTag(tag, "block_state", blockStateTag(blockOf("minecraft:end_rod")));
            loadDisplay(pillar, tag);
            this.add(level, pillar, 0.0D, 32.0D, 0.0D, 0.0F, 0.0F, 0, 0.0D, 0.0F, 0);
            float[] heights = {1.0F, 21.0F, 41.0F};
            for (float height : heights) {
                Display.TextDisplay ring = newTextDisplay(level);
                loadDisplay(ring, textTag("○", "#FFFFFF", 8.0F, 8.0F, 1.0F));
                this.add(level, ring, 0.0D, height, 0.0D, 0.0F, 90.0F,
                        0, 0.0D, 0.0F, 0);
            }
            // R1434：末影龙死亡音效已移除
            send(level, P_FLASH, ex(angel), ey(angel) + 1.2D, ez(angel),
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
        }

        private void add(ServerLevel level, Entity entity, double ox, double oy, double oz,
                         float yawOff, float pitch, int kind, double radius, float spin,
                         int start) {
            if (this.owner != null) {
                placeEntity(entity, ex(this.owner), ey(this.owner), ez(this.owner), 0.0F, 0.0F);
            }
            this.parts.add(new Part(entity, ox, oy, oz, yawOff, pitch, kind, radius, spin, start));
            spawnEntity(level, entity);
        }

        private static CompoundTag displayTag(float sx, float sy, float sz,
                                              boolean billboard, int glow) {
            CompoundTag tag = new CompoundTag();
            putTag(tag, "transformation", scaleTag(sx, sy, sz));
            putString(tag, "billboard", billboard ? "center" : "fixed");
            putInt(tag, "glow_color_override", glow);
            putBool(tag, "Glowing", true);
            putFloat(tag, "view_range", 8.0F);
            putFloat(tag, "width", Math.max(4.0F, sx * 1.2F));
            putFloat(tag, "height", Math.max(4.0F, sy * 1.2F));
            return tag;
        }

        private static CompoundTag textTag(String text, String color,
                                           float sx, float sy, float sz) {
            CompoundTag tag = displayTag(sx, sy, sz, false, 0xFFFFFFFF);
            putString(tag, "text", "{\"text\":\"" + text + "\",\"color\":\"" + color
                    + "\"}");
            putInt(tag, "line_width", 200);
            putInt(tag, "background", 0);
            putByte(tag, "text_opacity", (byte) -1);
            putBool(tag, "shadow", true);
            putBool(tag, "see_through", true);
            putBool(tag, "default_background", false);
            putString(tag, "alignment", "center");
            return tag;
        }

        private static final class Part {
            final Entity entity;
            final double ox;
            final double oy;
            final double oz;
            final float yawOff;
            final float pitch;
            final int kind;
            final double radius;
            final float spin;
            final int start;

            Part(Entity entity, double ox, double oy, double oz, float yawOff, float pitch,
                 int kind, double radius, float spin, int start) {
                this.entity = entity;
                this.ox = ox;
                this.oy = oy;
                this.oz = oz;
                this.yawOff = yawOff;
                this.pitch = pitch;
                this.kind = kind;
                this.radius = radius;
                this.spin = spin;
                this.start = start;
            }

            void tick(EntityBulletAngel angel, int elapsed, float yaw,
                      double rx, double rz, double fx, double fz) {
                double ax = ex(angel);
                double ay = ey(angel);
                double az = ez(angel);
                if (this.kind == 1) {
                    double angle = Math.toRadians(this.yawOff) + elapsed * this.spin;
                    placeEntity(this.entity, ax + Math.cos(angle) * this.radius,
                            ay + this.oy, az + Math.sin(angle) * this.radius,
                            (float) Math.toDegrees(angle) + 90.0F, this.pitch);
                } else if (this.kind == 2) {
                    double t = Math.max(0.0D,
                            Math.min(1.0D, (elapsed - this.start) / 18.0D));
                    double height = 32.0D * (1.0D - t) + 0.4D;
                    placeEntity(this.entity, ax + rx * this.ox + fx * this.oz,
                            ay + height, az + rz * this.ox + fz * this.oz, yaw, this.pitch);
                } else {
                    placeEntity(this.entity, ax + rx * this.ox + fx * this.oz,
                            ay + this.oy, az + rz * this.ox + fz * this.oz,
                            yaw + this.yawOff, this.pitch);
                }
            }
        }
    }

    private static void ringOf(ServerLevel level, double cx, double cy, double cz,
                               double radius, int points, ParticleOptions type) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2.0D * i / points;
            streak(level, type, cx + Math.cos(a) * radius, cy, cz + Math.sin(a) * radius, 0.0D);
        }
    }

    /** R1419：主动送别——鞠躬时身边缓慢上升的一圈白光。 */
    public static void farewellTick(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double z = angel.m_20189_();
            double base = angel.m_20186_() + 0.2D;
            long t = level.m_46467_();
            for (int i = 0; i < 12; i++) {
                double a = Math.PI * 2.0D * i / 12.0D + t * 0.03D;
                send(level, ParticleTypes.f_123810_, x + Math.cos(a) * 1.3D,
                        base + (t % 30) * 0.05D, z + Math.sin(a) * 1.3D,
                        1, 0.0D, 0.02D, 0.0D, 0.0D);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.farewellTick", ignored);
        }
    }

    /** R1419：主动送别收尾——白闪 + 一圈扩散的白光，随后人消失。 */
    public static void farewellEnd(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_() + 0.9D;
            double z = angel.m_20189_();
            send(level, ParticleTypes.f_123747_, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            send(level, ParticleTypes.f_123810_, x, y, z, 48, 1.2D, 0.9D, 1.2D, 0.12D);
            send(level, ParticleTypes.f_123760_, x, y, z, 20, 0.8D, 0.8D, 0.8D, 0.03D);
            ring(level, angel, 2.2D, 0.35D, 40);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.farewellEnd", ignored);
        }
    }

    /** R1419：0 态被绕过 hurt 的手段强制处决——只有粒子，没有动作，说完就走。 */
    public static void forcedLeave(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_() + 1.0D;
            double z = angel.m_20189_();
            send(level, ParticleTypes.f_123812_, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            send(level, ParticleTypes.f_123813_, x, y, z, 6, 0.5D, 0.4D, 0.5D, 0.0D);
            send(level, ParticleTypes.f_123747_, x, y, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            send(level, ParticleTypes.f_123810_, x, y, z, 30, 1.0D, 1.0D, 1.0D, 0.12D);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.forcedLeave", ignored);
        }
    }

    /** 退场开始：白闪 + 贴地光环，不再瞬间竖起 60 格光柱。 */
    public static void ascendStart(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            send(level, ParticleTypes.f_123747_, x, y + 1.0D, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            ring(level, angel, 2.4D, 0.2D, 48);
            send(level, ParticleTypes.f_123810_, x, y + 0.2D, z,
                    30, 1.2D, 0.25D, 1.2D, 0.01D);
            level.m_5594_(null, angel.m_20183_(), SoundEvents.f_11860_,
                    SoundSource.PLAYERS, 0.8F, 0.9F);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.ascendStart", ignored);
        }
    }

    /** 退场期间：贴身的慢速上升粒子 + R1433 补回的「被光柱接走」升天粒子柱。 */
    public static void ascendTick(ServerLevel level, EntityBulletAngel angel, int left, int total) {
        try {
            double progress = 1.0D - left / (double) Math.max(1, total);
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            double radius = 1.0D - progress * 0.45D;
            for (int arm = 0; arm < 4; arm++) {
                double a = progress * 2.6D + arm * (Math.PI / 2.0D);
                send(level, arm % 2 == 0 ? ParticleTypes.f_123810_ : ParticleTypes.f_123745_,
                        x + Math.cos(a) * radius, y + 0.25D + progress * 1.6D,
                        z + Math.sin(a) * radius, 0,
                        Math.cos(a) * 0.008D, 0.032D, Math.sin(a) * 0.008D, 1.0D);
            }
            if (progress > 0.65D) {
                send(level, ParticleTypes.f_123809_, x, y + 0.6D + progress, z,
                        1, 0.4D, 0.5D, 0.4D, 0.008D);
            }
            // R1433：升天柱——从脚边一路向上长到约 46 格，粒子自带向上速度
            int slots = (int) ((6.0D + progress * 40.0D) / 1.6D);
            for (int i = 0; i < slots; i++) {
                double hh = 0.6D + i * 1.6D;
                double taper = 0.60D * (1.0D - hh / 52.0D) + 0.10D;
                send(level, i % 3 == 0 ? ParticleTypes.f_123745_ : ParticleTypes.f_123810_,
                        x, y + hh, z, 1, taper, taper * 0.4D, taper, 0.02D);
            }
            // 两条反向螺旋向上，给出明确的「被接引升空」轨迹
            for (int j = 0; j < 8; j++) {
                double up = 2.0D + j * 4.0D + progress * 8.0D;
                double ang = progress * 6.0D + j * 0.9D;
                double rr = 0.80D - j * 0.05D;
                send(level, ParticleTypes.f_123810_, x + Math.cos(ang) * rr, y + up,
                        z + Math.sin(ang) * rr, 0,
                        Math.cos(ang) * 0.012D, 0.18D, Math.sin(ang) * 0.012D, 1.0D);
                send(level, ParticleTypes.f_123745_, x - Math.cos(ang) * rr, y + up + 2.0D,
                        z - Math.sin(ang) * rr, 0,
                        -Math.cos(ang) * 0.012D, 0.18D, -Math.sin(ang) * 0.012D, 1.0D);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.ascendTick", ignored);
        }
    }

    /** 退场最后一拍：主体留在原地慢慢散开，R1433 另把一大束粒子真正甩上高空。 */
    public static void ascendEnd(ServerLevel level, EntityBulletAngel angel) {
        try {
            double x = angel.m_20185_();
            double y = angel.m_20186_();
            double z = angel.m_20189_();
            send(level, ParticleTypes.f_123747_, x, y + 1.2D, z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            for (int i = 0; i < 110; i++) {
                double a = level.f_46441_.m_188500_() * Math.PI * 2.0D;
                double r = level.f_46441_.m_188500_() * 1.6D;
                double vy = 0.12D + level.f_46441_.m_188500_() * 0.48D;
                send(level, i % 4 == 0 ? ParticleTypes.f_123745_ : ParticleTypes.f_123810_,
                        x + Math.cos(a) * r, y + 0.2D + level.f_46441_.m_188500_() * 0.5D,
                        z + Math.sin(a) * r, 0,
                        Math.cos(a) * 0.010D, vy, Math.sin(a) * 0.010D, 1.0D);
            }
            // R1433：48 格高的上升粒子柱 + 两圈快速上升的金色余晖
            for (int i = 0; i < 34; i++) {
                double hh = 1.0D + i * 1.5D;
                double taper = 0.55D * (1.0D - hh / 54.0D) + 0.08D;
                send(level, i % 3 == 0 ? ParticleTypes.f_123745_ : ParticleTypes.f_123810_,
                        x, y + hh, z, 1, taper, taper * 0.6D, taper, 0.42D);
            }
            for (int i = 0; i < 26; i++) {
                double a = i * (Math.PI * 2.0D / 13.0D);
                double rr = 1.1D + (i % 2) * 0.45D;
                send(level, ParticleTypes.f_123810_,
                        x + Math.cos(a) * rr, y + 1.0D + (i / 2) * 1.1D,
                        z + Math.sin(a) * rr, 0,
                        Math.cos(a) * 0.02D, 0.55D, Math.sin(a) * 0.02D, 1.0D);
            }
            ring(level, angel, 3.0D, 0.35D, 24);
            level.m_5594_(null, angel.m_20183_(), SoundEvents.f_11738_,
                    SoundSource.PLAYERS, 0.8F, 0.7F);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.ascendEnd", ignored);
        }
    }

    /** R1406：开场鞠躬前摇——把退场光柱倒放：光从天顶收回她身上，最后收成一点。 */
    public static void introGather(ServerLevel level, EntityBulletAngel angel, float progress) {
        try {
            float p = Math.max(0.0F, Math.min(1.0F, progress));
            double cx = angel.m_20185_();
            double cz = angel.m_20189_();
            double base = angel.m_20186_() + 0.1D;
            double height = 56.0D * (1.0D - p) + 4.0D;
            double radius = 1.8D - p * 1.3D;
            for (int layer = 0; layer < 8; layer++) {
                double h = height * layer / 8.0D;
                for (int i = 0; i < 10; i++) {
                    double a = Math.PI * 2.0D * i / 10.0D + p * 1.6D;
                    send(level, ParticleTypes.f_123810_,
                            cx + Math.cos(a) * radius * (0.6D + layer * 0.05D), base + h,
                            cz + Math.sin(a) * radius * (0.6D + layer * 0.05D),
                            1, 0.0D, -0.02D, 0.0D, 0.0D);
                }
            }
            if (p < 0.06F) {
                ring(level, angel, 3.2D, 0.5D, 40);
                send(level, ParticleTypes.f_123747_, cx, base + 1.0D, cz, 1,
                        0.0D, 0.0D, 0.0D, 0.0D);
            }
            if (p > 0.92F) {
                ring(level, angel, 1.2D, 0.25D, 24);
                send(level, ParticleTypes.f_123747_, cx, base + 1.0D, cz, 1,
                        0.0D, 0.0D, 0.0D, 0.0D);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelVfx.introGather", ignored);
        }
    }

    /** 一根竖直白色光柱：radius 格粗、height 格高，由 END_ROD 点列组成。 */
    private static void beam(ServerLevel level, EntityBulletAngel angel, double radius,
                             double height, int points) {
        double cx = angel.m_20185_();
        double cz = angel.m_20189_();
        double base = angel.m_20186_() + 0.1D;
        for (int layer = 0; layer < 8; layer++) {
            double h = height * layer / 8.0D;
            for (int i = 0; i < points; i++) {
                double a = Math.PI * 2.0D * i / points + layer * 0.35D;
                send(level, ParticleTypes.f_123810_, cx + Math.cos(a) * radius * (0.6D + layer * 0.05D),
                        base + h, cz + Math.sin(a) * radius * (0.6D + layer * 0.05D),
                        1, 0.0D, 0.06D, 0.0D, 0.0D);
            }
        }
    }

    private static void ring(ServerLevel level, EntityBulletAngel angel, double radius, double yOff,
                             int points) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2.0D * i / points;
            send(level, ParticleTypes.f_123810_, angel.m_20185_() + Math.cos(a) * radius,
                    angel.m_20186_() + yOff, angel.m_20189_() + Math.sin(a) * radius,
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
        }
    }
}

