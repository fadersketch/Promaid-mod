package com.maidsmart.combat;

import com.maidsmart.angel.AngelArrowEntity;
import com.maidsmart.angel.AngelStateNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * R2063：任何生物手持专武（或专武弓箭矢）命中敌人后，在目标周围随机生成白莲特效。
 * R2065：专武锤命中改为在敌人脚下生成一朵技能同款大莲花（FX_STYLE_ANGEL_GARDEN_LOTUS）。
 */
public final class AngelWeaponHitEffects {

    /** R2065：专武锤脚下大莲花半径（格）。 */
    private static final double MACE_LOTUS_RADIUS = 3.0D;

    private AngelWeaponHitEffects() {
    }

    /** R2075：霜翼破限余伤补发时临时静默，避免同一枪重复生成多轮莲花。 */
    private static final ThreadLocal<Integer> SUPPRESS_DEPTH = ThreadLocal.withInitial(() -> 0);

    public static void withSuppressed(Runnable action) {
        SUPPRESS_DEPTH.set(SUPPRESS_DEPTH.get() + 1);
        try {
            action.run();
        } finally {
            int next = SUPPRESS_DEPTH.get() - 1;
            if (next <= 0) {
                SUPPRESS_DEPTH.remove();
            } else {
                SUPPRESS_DEPTH.set(next);
            }
        }
    }

    private static boolean suppressed() {
        return SUPPRESS_DEPTH.get() > 0;
    }

    public static void handleDamage(LivingEntity target, DamageSource source, float amount) {
        if (target == null || source == null || amount <= 0.0F || suppressed()) {
            return;
        }
        if (!(target.level() instanceof ServerLevel level)) {
            return;
        }
        Entity attacker = resolveAttacker(source);
        if (!(attacker instanceof LivingEntity livingAttacker) || attacker == target) {
            return;
        }
        if (isFriendly(livingAttacker, target)) {
            return;
        }
        RandomSource random = level.getRandom();
        if (holdsMace(livingAttacker)) {
            // R2065：专武锤命中改为在敌人脚下生成一朵大莲花（不随机散布）。
            double fxY = target.getY() + 0.85D;
            int seed = random.nextInt(Integer.MAX_VALUE);
            AngelStateNetworking.sendFxImpact(level, AngelStateNetworking.newFxId(),
                    target.getX(), fxY, target.getZ(), MACE_LOTUS_RADIUS,
                    AngelStateNetworking.FX_STYLE_ANGEL_GARDEN_LOTUS, seed);
            return;
        }
        int count = 1 + random.nextInt(3);
        for (int i = 0; i < count; i++) {
            double angle = random.nextFloat() * Math.PI * 2.0D;
            double radius = 0.35D + random.nextFloat() * 1.05D;
            double x = target.getX() + Math.cos(angle) * radius;
            double z = target.getZ() + Math.sin(angle) * radius;
            double y = target.getY() + 0.15D + random.nextFloat() * target.getBbHeight() * 0.65D;
            float size = 0.50F + random.nextFloat() * 0.24F;
            int seed = random.nextInt(Integer.MAX_VALUE);
            AngelStateNetworking.sendFxImpact(level, AngelStateNetworking.newFxId(),
                    x, y, z, size, AngelStateNetworking.FX_STYLE_ANGEL_ARROW_LOTUS, seed);
        }
    }

    /**
     * R2075：三叉戟突进路径改由客户端几何运动尾迹（AngelTrailClient）采样绘制，
     * 不再沿路径密集发送白莲冲击包；保留旧入口以兼容现有调用方与协议。
     */
    public static int spawnTridentLotusTrail(ServerLevel level,
                                             double x0, double y0, double z0,
                                             double x1, double y1, double z1,
                                             int patternIndex) {
        return patternIndex;
    }

    /** R2070：白莲落点优先投影到下方 4 格内的地面，悬空路径则略低于采样点。 */
    private static double lotusGroundY(ServerLevel level, double x, double sampleY, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int startY = (int) Math.floor(sampleY + 0.25D);
        for (int i = 0; i < 5; i++) {
            int y = startY - i;
            BlockPos pos = new BlockPos(bx, y, bz);
            BlockState state = level.getBlockState(pos);
            if (!state.isAir()) {
                return y + 1.04D;
            }
        }
        return sampleY - 0.45D;
    }

    private static Entity resolveAttacker(DamageSource source) {
        Entity direct = source.getDirectEntity();
        Entity causing = source.getEntity();
        if (direct instanceof AngelArrowEntity arrow) {
            Entity owner = arrow.getOwner();
            return owner instanceof LivingEntity ? owner : null;
        }
        // R2075：莲花只认“真正用专武造成伤害”：
        // 1) 本模组专武弓射出的 AngelArrowEntity 直接命中；
        // 2) 近战直伤：直接实体就是攻击者本人，且其主手正持专武。
        // 仅携带专武而用别的武器/投射物攻击、或副手持有专武，都不再触发。
        if (direct instanceof LivingEntity living && direct == causing
                && holdsAngelWeapon(living)) {
            return living;
        }
        return null;
    }

    /** R2075：只检查主手，避免副手挂专武也被当成“使用专武造成伤害”。 */
    public static boolean holdsAngelWeapon(LivingEntity entity) {
        return entity != null && AngelWeaponEnchants.isAngelWeapon(entity.getMainHandItem());
    }

    /** R2065/R2075：主手是否持有专武锤。 */
    public static boolean holdsMace(LivingEntity entity) {
        return entity != null && AngelWeaponEnchants.isMace(entity.getMainHandItem());
    }

    private static boolean isFriendly(LivingEntity attacker, LivingEntity target) {
        if (target instanceof TamableAnimal tamable && tamable.getOwner() == attacker) {
            return true;
        }
        if (attacker instanceof net.minecraft.world.entity.player.Player p1
                && target instanceof net.minecraft.world.entity.player.Player p2
                && !p1.canHarmPlayer(p2)) {
            return true;
        }
        return attacker instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                && FriendlyFireGuard.isFriendly(maid, target);
    }
}
