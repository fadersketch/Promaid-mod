package com.maidsmart.angel;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * R1809：外模「自定义属性」写入拒绝（爱憎分明 / 可爱互动 / 同类模组）。
 *
 * <p>1.21.1 的「爱憎分明」把信任值/恐惧值放在 NeoForge 数据附件
 * {@code callresponse:emotion}、饥饿值放在 {@code callresponse:hunger}，再据此往
 * 最大生命/攻击力挂永久修改器；R1808 的屏蔽只认可爱互动自己的东西，看不到这些。
 * 这里按「外部写入一律不认」处理，每 tick 做三件事：
 * <ol>
 *   <li>数据附件：扫实体附件表，删掉命名空间不在白名单里的类型（含 callresponse 两个）；
 *       白名单只留原版、加载器、女仆框架、本模组与饰品栏。</li>
 *   <li>属性修改器：删掉来源命名空间不是白名单的「信任/饥饿/好感/恐惧」类修改器；
 *       装备与药水产生的常规修改器不动。</li>
 *   <li>持久化数据：删掉所有带命名空间的 {@code modid:key} 条目；本模组自己的键不带冒号。</li>
 * </ol>
 *
 * <p>附件表是 NeoForge 内部结构，用反射拿；模组未安装时只做属性/命名空间清理，
 * 不加载任何外模类到调用路径。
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
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private static boolean resolved;
    private static Field attachmentMap;
    private static Method removeData;
    private static Method attachmentKey;
    private static Object attachmentRegistry;

    private ExternalStatShield() {
    }

    /** 服务端每 tick：清外模附件、清状态类属性修改器、清外模命名空间数据。 */
    public static void tick(EntityMaid maid) {
        if (maid == null || maid.level().isClientSide) {
            return;
        }
        purgeForeignAttachments(maid);
        stripStatModifiers(maid);
        purgeNamespacedData(maid);
    }

    /** 删掉命名空间不在白名单里的数据附件（爱憎分明的信任/饥饿就在这里）。 */
    private static void purgeForeignAttachments(EntityMaid maid) {
        resolve();
        if (attachmentMap == null || removeData == null || attachmentKey == null) {
            return;
        }
        try {
            Object raw = attachmentMap.get(maid);
            if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
                return;
            }
            for (Object type : new ArrayList<>(map.keySet())) {
                Object id = attachmentKey.invoke(attachmentRegistry, type);
                if (!(id instanceof ResourceLocation loc)) {
                    continue;
                }
                if (ALLOWED_NS.contains(loc.getNamespace())) {
                    continue;
                }
                removeData.invoke(maid, type);
                logOnce("attach:" + loc, "拒绝外模数据附件 " + loc);
            }
        } catch (Throwable failed) {
            com.maidsmart.diag.Diag.swallow("ExternalStatShield.attach", failed);
        }
    }

    /** 删掉状态类属性修改器（按命名空间 + id 关键词判定，装备/药水的常规修改器不动）。 */
    private static void stripStatModifiers(EntityMaid maid) {
        try {
            for (AttributeInstance inst : maid.getAttributes().getSyncableAttributes()) {
                for (AttributeModifier mod : new ArrayList<>(inst.getModifiers())) {
                    ResourceLocation id = mod.id();
                    if (!foreignStatName(id.getNamespace(), id.getPath())) {
                        continue;
                    }
                    inst.removeModifier(id);
                    logOnce("mod:" + id, "拒绝外模属性修改器 " + id);
                }
            }
        } catch (Throwable failed) {
            com.maidsmart.diag.Diag.swallow("ExternalStatShield.attr", failed);
        }
    }

    private static boolean foreignStatName(String ns, String path) {
        if (ns == null || path == null) {
            return false;
        }
        if (ALLOWED_NS.contains(ns)) {
            return false;
        }
        if (STAT_NS.contains(ns)) {
            return true;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        for (String word : STAT_WORDS) {
            if (lower.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /** 删掉 {@code modid:key} 形式的持久化条目；本模组的不带冒号，女仆框架/加载器在白名单里。 */
    private static void purgeNamespacedData(EntityMaid maid) {
        CompoundTag data = maid.getPersistentData();
        for (String key : new ArrayList<>(data.getAllKeys())) {
            int colon = key.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String ns = key.substring(0, colon);
            if (ALLOWED_NS.contains(ns)) {
                continue;
            }
            data.remove(key);
            logOnce("nbt:" + ns, "拒绝外模持久化数据 " + key);
        }
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            Class<?> holder = Class.forName("net.neoforged.neoforge.attachment.AttachmentHolder");
            Class<?> type = Class.forName("net.neoforged.neoforge.attachment.AttachmentType");
            attachmentMap = holder.getDeclaredField("attachments");
            attachmentMap.setAccessible(true);
            removeData = holder.getMethod("removeData", type);
            Class<?> registries = Class.forName("net.neoforged.neoforge.registries.NeoForgeRegistries");
            attachmentRegistry = registries.getField("ATTACHMENT_TYPES").get(null);
            Class<?> registry = Class.forName("net.minecraft.core.Registry");
            attachmentKey = registry.getMethod("getKey", Object.class);
        } catch (Throwable absent) {
            com.maidsmart.diag.Diag.swallow("ExternalStatShield.resolve", absent);
            attachmentMap = null;
            removeData = null;
            attachmentKey = null;
            attachmentRegistry = null;
        }
    }

    private static void logOnce(String key, String message) {
        if (LOGGED.add(key)) {
            com.maidsmart.tool.PromaidLog.log("外模写入", message + "（仅记录一次）");
        }
    }
}
