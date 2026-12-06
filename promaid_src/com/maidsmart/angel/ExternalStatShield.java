package com.maidsmart.angel;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * R1809：外模「自定义属性」写入拒绝（爱憎分明 / 可爱互动 / 同类模组）。
 *
 * <p>R1808 只清了可爱互动的动画、气泡、状态表与它自己的 NBT；信任值、饥饿值这类
 * 记录在别的模组自己的存储里（1.20.1 的「爱憎分明」是同步实体数据 + {@code MaidEmotions}
 * NBT + 两个属性修改器），R1808 的屏蔽看不到，于是它们仍能往天使身上写、并由这些数值
 * 反过来改她的最大生命/攻击力。这里按「外部写入一律不认」处理，每 tick 做三件事：
 * <ol>
 *   <li>持久化数据：删掉所有带命名空间的 {@code modid:key} 条目（保留本模组与
 *       女仆框架的命名空间）；本模组自己的键不带冒号，不受影响。</li>
 *   <li>属性修改器：删掉来源命名空间不是 {@code minecraft/forge/touhoulittlemaid/maid_smart}
 *       的「信任/饥饿/好感/恐惧」类修改器；不碰装备与药水产生的常规修改器。</li>
 *   <li>爱憎分明：反射调用它自己的 {@code resetToDefault}，把饥饿值固定回 50、清空
 *       {@code MaidEmotions} 并移除它刚挂上的两个修改器。</li>
 * </ol>
 *
 * <p>反射只在第一次见到该模组时解析并缓存；模组未安装时整段跳过，不进每 tick 的类查找。
 */
public final class ExternalStatShield {
    /** 允许保留的命名空间：原版、加载器、女仆框架、本模组、饰品栏。 */
    private static final Set<String> ALLOWED_NS = Set.of(
            "minecraft", "forge", "neoforge", "touhoulittlemaid", "maid_smart", "curios");
    /** 已知会写「好感/信任/饥饿」的模组命名空间。 */
    private static final Set<String> STAT_NS = Set.of("callresponse", "maid_cute_activity");
    /** 修改器 id / 名字里出现这些词就当成外模状态加成（不区分大小写）。 */
    private static final String[] STAT_WORDS = {
            "trust", "hunger", "fear", "emotion", "affection", "favor", "intimacy",
            "liking", "obedience", "sanity"
    };
    private static final float DEFAULT_HUNGER = 50.0F;
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private static boolean resolved;
    private static Method hungerGet;
    private static Method hungerReset;
    private static Method emotionReset;
    private static Field emotionKey;
    private static Method synchedGet;

    private ExternalStatShield() {
    }

    /** 服务端每 tick：清外模命名空间数据、清状态类属性修改器、把爱憎分明的数值按回默认。 */
    public static void tick(EntityMaid maid) {
        if (maid == null || maid.m_9236_().f_46443_) {
            return;
        }
        purgeNamespacedData(maid);
        stripStatModifiers(maid);
        resetLoveLoathe(maid);
    }

    /** 删掉 {@code modid:key} 形式的持久化条目；本模组的不带冒号，女仆框架/加载器在白名单里。 */
    private static void purgeNamespacedData(EntityMaid maid) {
        CompoundTag data = maid.getPersistentData();
        for (String key : new ArrayList<>(data.m_128431_())) {
            int colon = key.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String ns = key.substring(0, colon);
            if (ALLOWED_NS.contains(ns)) {
                continue;
            }
            data.m_128473_(key);
            logOnce("nbt:" + ns, "拒绝外模持久化数据 " + key);
        }
    }

    /** 删掉状态类属性修改器（按命名空间 + 名字关键词判定，装备/药水的常规修改器不动）。 */
    private static void stripStatModifiers(EntityMaid maid) {
        try {
            for (AttributeInstance inst : maid.m_21204_().m_22170_()) {
                for (AttributeModifier mod : new ArrayList<>(inst.m_22122_())) {
                    String name = mod.m_22214_();
                    if (!foreignStatName(name)) {
                        continue;
                    }
                    inst.m_22130_(mod);
                    logOnce("mod:" + name, "拒绝外模属性修改器 " + name);
                }
            }
        } catch (Throwable failed) {
            com.maidsmart.diag.Diag.swallow("ExternalStatShield.attr", failed);
        }
    }

    private static boolean foreignStatName(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        int sep = lower.indexOf(':');
        int dot = lower.indexOf('.');
        int cut = sep > 0 ? sep : dot;
        String ns = cut > 0 ? lower.substring(0, cut) : "";
        if (!ns.isEmpty() && ALLOWED_NS.contains(ns)) {
            return false;
        }
        if (STAT_NS.contains(ns)) {
            return true;
        }
        for (String word : STAT_WORDS) {
            if (lower.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 爱憎分明（1.20.1）：饥饿值在同步实体数据里，心情在 {@code MaidEmotions} NBT 里。
     * 只在值确实不是默认时才调它自己的 {@code resetToDefault}，避免每 tick 重复发包；
     * 它重置时会顺手刷新属性，所以随后由 {@link #stripStatModifiers} 把修饰器摘掉。
     */
    private static void resetLoveLoathe(EntityMaid maid) {
        resolveLoveLoathe();
        if (hungerGet != null && hungerReset != null) {
            try {
                Object value = hungerGet.invoke(null, maid);
                if (value instanceof Float f && Math.abs(f - DEFAULT_HUNGER) > 0.01F) {
                    hungerReset.invoke(null, maid);
                    logOnce("hunger", "把外模饥饿值按回 " + (int) DEFAULT_HUNGER);
                }
            } catch (Throwable failed) {
                com.maidsmart.diag.Diag.swallow("ExternalStatShield.hunger", failed);
            }
        }
        if (emotionReset != null && emotionKey != null && synchedGet != null) {
            try {
                Object tag = synchedGet.invoke(maid.m_20088_(), emotionKey.get(null));
                boolean empty = !(tag instanceof CompoundTag compound) || compound.m_128456_();
                if (!empty) {
                    emotionReset.invoke(null, maid);
                    logOnce("emotion", "清空外模信任/恐惧记录");
                }
            } catch (Throwable failed) {
                com.maidsmart.diag.Diag.swallow("ExternalStatShield.emotion", failed);
            }
        }
    }

    private static synchronized void resolveLoveLoathe() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            Class<?> hunger = Class.forName("com.github.JumDa5he.callresponse.compat.hunger.HungerData");
            Class<?> emotion = Class.forName("com.github.JumDa5he.callresponse.compat.emotion.EmotionData");
            hungerGet = hunger.getMethod("get", EntityMaid.class);
            hungerReset = hunger.getMethod("resetToDefault", EntityMaid.class);
            emotionReset = emotion.getMethod("resetToDefault", EntityMaid.class);
            emotionKey = emotion.getDeclaredField("EMOTION_KEY");
            emotionKey.setAccessible(true);
            Class<?> accessor = Class.forName("net.minecraft.network.syncher.EntityDataAccessor");
            synchedGet = Class.forName("net.minecraft.network.syncher.SynchedEntityData")
                    .getMethod("m_135370_", accessor);
        } catch (Throwable absent) {
            com.maidsmart.diag.Diag.swallow("ExternalStatShield.loveloathe", absent);
            hungerGet = null;
            hungerReset = null;
            emotionReset = null;
            emotionKey = null;
            synchedGet = null;
        }
    }

    private static void logOnce(String key, String message) {
        if (LOGGED.add(key)) {
            com.maidsmart.tool.PromaidLog.log("外模写入", message + "（仅记录一次）");
        }
    }
}
