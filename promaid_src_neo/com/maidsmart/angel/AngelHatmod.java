package com.maidsmart.angel;

import java.util.function.Predicate;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

/**
 * R1383 / R1384：hatmod 的两个实体与枪弹天使的关系。
 *
 * <p>① 后室 Teto（{@code backrooms_teto}）：她是 Teto 的听众——战时不对 Teto 出手、
 * 也不吃 Teto 的伤害；闲时像女仆被蛋糕吸引那样跟过去看，说一句「Teto？」。
 * ② Khragg（她的前主人在 hatmod 里的生成物，R1384）：那只是一道虚影——她不会去攻击，
 * 被它打了也不开战，遇见时说一句自己的话（{@code chat.maid_smart.angel.khragg1..3}）。
 *
 * <p>判定一律用**类名前缀**而不是注册名或编译期依赖：装没装 hatmod 都能跑，
 * 两个加载器共用同一份代码，也不会把对方拖进 classpath。
 */
public final class AngelHatmod {

    /** hatmod 的 Teto 实体类名（含内部类的点号前缀，子类一并算） */
    public static final String TETO_PREFIX = "com.hatmod.Teto";
    /** hatmod 的 Khragg（虚影）实体类名 */
    public static final String KHRAGG_PREFIX = "com.hatmod.Khragg";

    private AngelHatmod() {
    }

    /** 这一只（或它的子类）是不是后室 Teto */
    public static boolean isTeto(Entity entity) {
        return of(entity, TETO_PREFIX);
    }

    /** 这一只是不是 Khragg 的虚影 */
    public static boolean isKhragg(Entity entity) {
        return of(entity, KHRAGG_PREFIX);
    }

    /** hatmod 的唐嘉琪（含白色形态）类名前缀 */
    public static final String TANGJIAQI_PREFIX = "com.hatmod.TangJiaqi";
    /** 星之魔女 Boss 的类名标记（MagicalWinefoxBossEntity） */
    public static final String STAR_WITCH_MARK = "MagicalWinefoxBossEntity";

    /**
     * 星之魔女：按类名 / 注册名识别，不依赖外部类加载。
     * <p>R1841：万法皆通的星之魔女在两个加载器、以及 Boss/女仆两种形态下类名并不完全一致，
     * 只认 {@code MagicalWinefoxBossEntity} 会漏。这里补上注册名里的 {@code stellar_witch}
     * （Boss 的实体 id 就是 {@code touhou_little_maid_spell:stellar_witch}）。她免疫 discard，
     * 但反复注销仍会让她的 Boss 状态机异常，所以殉道坛的注销清单必须先认出她。
     */
    public static boolean isStarWitch(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (entity.getClass().getName().contains(STAR_WITCH_MARK)) {
            return true;
        }
        try {
            net.minecraft.resources.ResourceLocation id =
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            return id != null && id.getPath().contains("stellar_witch");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelHatmod.isStarWitch", ignored);
            return false;
        }
    }

    /** 唐嘉琪（含 TangJiaqiWhite）。 */
    public static boolean isTangJiaqi(Entity entity) {
        return of(entity, TANGJIAQI_PREFIX);
    }

    /**
     * R1692：她永不出手、也永不锁定的白名单——Teto、Khragg（虚影）、星之魔女、唐嘉琪。
     * 优先级压过「伤害玩家后记仇」：这几类即使打了玩家/打了她，也不进威胁表、不触发复仇开战。
     */
    public static boolean isSpared(Entity entity) {
        return isTeto(entity) || isKhragg(entity) || isStarWitch(entity) || isTangJiaqi(entity);
    }

    /** R1884：hatmod「脑蚀」收编的原版生物标签（{@code BrainrotMinions.MINION_TAG}） */
    public static final String BRAINROT_MINION_TAG = "hatmod_brainrot_minion";

    /**
     * R1881 / R1884：hatmod 的全部生物（不只白名单那四类）——龙卷风吸附/卷起/风眼传送一律豁免。
     *
     * <p>三种来源都要认，装没装 hatmod 都能跑：
     * ① 类名包 {@code com.hatmod.}（Teto/Khragg/唐嘉琪/HatSummon 等自定义实体）；
     * ② 实体注册命名空间 {@code hatmod}（注册名兜底）；
     * ③ {@code hatmod_brainrot_minion} 标签——{@code BrainrotMinions} 把原版史莱姆/蠹虫直接收编，
     * 类名和注册名都还是 {@code minecraft}，只有这个标签能认出来。
     */
    public static boolean isHatmodMob(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (entity.getClass().getName().startsWith("com.hatmod.")) {
            return true;
        }
        if (entity.getTags().contains(BRAINROT_MINION_TAG)) {
            return true;
        }
        try {
            net.minecraft.resources.ResourceLocation id =
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            return id != null && "hatmod".equals(id.getNamespace());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelHatmod.isHatmodMob", ignored);
            return false;
        }
    }

    /**
     * R1693：连「它放出来的东西」一起认——弹射物 / 召唤物顺着主人链最多找 4 层。
     * 星之魔女 / 唐嘉琪 / Teto / Khragg 本人或其投射物都不触发复仇、也不被锁定。
     */
    public static boolean isSparedSource(Entity entity) {
        Entity cursor = entity;
        for (int depth = 0; depth < 4 && cursor != null; depth++) {
            if (isSpared(cursor)) {
                return true;
            }
            Entity next = null;
            if (cursor instanceof net.minecraft.world.entity.projectile.Projectile projectile) {
                next = projectile.getOwner();
            } else if (cursor instanceof net.minecraft.world.entity.OwnableEntity ownable) {
                next = ownable.getOwner();
            }
            if (next == null || next == cursor) {
                break;
            }
            cursor = next;
        }
        return false;
    }

    private static boolean of(Entity entity, String prefix) {
        return entity != null && entity.getClass().getName().startsWith(prefix);
    }

    /** 活着的、同维度、命中 {@code filter} 的最近一只；{@code range} 内没有就返回 null */
    public static LivingEntity nearest(EntityBulletAngel angel, double range, Predicate<Entity> filter) {
        if (angel == null) {
            return null;
        }
        AABB box = angel.getBoundingBox().inflate(range);
        LivingEntity best = null;
        double bestSqr = range * range;
        for (LivingEntity candidate : angel.level().getEntitiesOfClass(LivingEntity.class, box,
                filter::test)) {
            if (!candidate.isAlive()) {
                continue;
            }
            double sqr = angel.distanceToSqr(candidate);
            if (sqr <= bestSqr) {
                bestSqr = sqr;
                best = candidate;
            }
        }
        return best;
    }
}
