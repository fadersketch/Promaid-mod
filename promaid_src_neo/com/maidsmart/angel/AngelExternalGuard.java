package com.maidsmart.angel;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * R1974：天使外模通用防御。
 *
 * <p>不依赖外模编译期类，也不靠取消右击事件：交互入口前置拦截外模道具；
 * 每拍清洗外模写在持久数据与同步数据里的控制状态；hurt / setHealth 层阻断铅毒处决。
 */
public final class AngelExternalGuard {
    private static final Set<String> ALLOWED_NAMESPACES =
            Set.of("maid_smart", "promaid", "minecraft");
    private static final Set<String> SCISSORS_KEYS = Set.of(
            "tlm_scissors_cut", "is_model_cut", "original_model_id", "is_tail_cut",
            "is_ear_cut", "cut_hurt_cd", "cut_say_cd");
    private static final String[][] SYNC_RESETS = {
            {"cn.blockforge.generated.touhoumaidbell.RopeData", "setBound"},
            {"cn.blockforge.generated.touhoumaidbell.TailData", "setTailCut"},
            {"cn.blockforge.winefox.extra.TailData", "setTailCut"}
    };
    private static final Map<String, Method> SYNC_METHODS = new HashMap<>();
    private static final Set<String> SYNC_MISSING = new HashSet<>();

    private AngelExternalGuard() {
    }

    /** R1974：Player.interactOn 入口的前置防火墙——外模道具对天使的右击在事件派发前就拒绝。 */
    public static boolean blockForeignInteraction(Player player, Entity target, InteractionHand hand) {
        if (player == null || target == null || hand == null
                || !(target instanceof EntityBulletAngel)) {
            return false;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) {
            return false;
        }
        return !ALLOWED_NAMESPACES.contains(id.getNamespace());
    }

    /** R1974：服务端每拍清理酒狐/外模留下的持久键、同步标志、药水、任务与 NoAI 状态。 */
    public static void tick(EntityBulletAngel angel) {
        if (angel == null || angel.level().isClientSide) {
            return;
        }
        try {
            CompoundTag tag = angel.getPersistentData();
            if (!hasExternalState(tag)) {
                return;
            }
            boolean hadLead = hasPrefix(tag, "TMBLead");
            boolean hadRope = tag.contains("TMBRopeBound") || tag.contains("TMBRopeTookNoAi");
            boolean hadTail = hasPrefix(tag, "TMBTail");
            String savedTask = tag.getString("TMBTailBegTask");
            if (tag.contains("TMBLeadOffhand")) {
                ItemStack saved = ItemStack.parseOptional(angel.registryAccess(),
                        tag.getCompound("TMBLeadOffhand"));
                if (angel.isUsingItem()) {
                    angel.stopUsingItem();
                }
                if (!saved.isEmpty()) {
                    angel.setItemInHand(InteractionHand.OFF_HAND, saved);
                }
            }
            resetWineFoxSynced(angel);
            if (hadTail) {
                angel.setBegging(false);
            }
            for (String key : new ArrayList<>(tag.getAllKeys())) {
                if (key.startsWith("TMB") || SCISSORS_KEYS.contains(key)) {
                    tag.remove(key);
                }
            }
            if (hadLead) {
                angel.removeEffect(MobEffects.WEAKNESS);
                angel.removeEffect(MobEffects.POISON);
                angel.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
                angel.removeEffect(MobEffects.CONFUSION);
            }
            if (hadRope) {
                angel.setNoAi(false);
            }
            if (savedTask != null && !savedTask.isEmpty()) {
                try {
                    ResourceLocation uid = ResourceLocation.tryParse(savedTask);
                    IMaidTask task = uid == null ? null : TaskManager.findTask(uid).orElse(null);
                    if (task != null && angel.getTask() != task) {
                        angel.setTask(task);
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelExternalGuard.task", t);
                }
            }
            if (angel.getPhase().combat()) {
                AngelLoadout.restorePhaseTask(angel);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelExternalGuard.tick", t);
        }
    }

    /** R1974：有 TMBLead* 键时拒绝外模无来源/处决级伤害（酒狐铅毒 kill 与慢性扣血）。 */
    public static boolean blocksExternalPoisonDamage(EntityBulletAngel angel, DamageSource source,
                                                     float amount) {
        if (angel == null || !hasPrefix(angel.getPersistentData(), "TMBLead")) {
            return false;
        }
        if (source == null) {
            return true;
        }
        boolean noAttacker = source.getEntity() == null && source.getDirectEntity() == null;
        return noAttacker || amount >= Float.MAX_VALUE * 0.5F;
    }

    /** R1974：有 TMBLead* 键时忽略非正写血（酒狐铅毒 kill 在 hurt 失败后的 setHealth(0) 兜底）。 */
    public static boolean blocksExternalPoisonHealth(EntityBulletAngel angel) {
        return angel != null && hasPrefix(angel.getPersistentData(), "TMBLead");
    }

    private static boolean hasExternalState(CompoundTag tag) {
        if (hasPrefix(tag, "TMB")) {
            return true;
        }
        for (String key : SCISSORS_KEYS) {
            if (tag.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPrefix(CompoundTag tag, String prefix) {
        for (String key : tag.getAllKeys()) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** R1974：复位酒狐同步标志（可选依赖，仅检测到外模持久键时才解析并调用）。 */
    private static void resetWineFoxSynced(EntityBulletAngel angel) {
        for (String[] spec : SYNC_RESETS) {
            String key = spec[0] + "#" + spec[1];
            if (SYNC_MISSING.contains(key)) {
                continue;
            }
            Method method = SYNC_METHODS.get(key);
            if (method == null) {
                try {
                    Class<?> cls = Class.forName(spec[0]);
                    method = cls.getMethod(spec[1], EntityMaid.class);
                    SYNC_METHODS.put(key, method);
                } catch (Throwable t) {
                    SYNC_MISSING.add(key);
                    com.maidsmart.diag.Diag.swallow("AngelExternalGuard.wfxSync", t);
                    continue;
                }
            }
            try {
                method.invoke(null, angel, Boolean.FALSE);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelExternalGuard.wfxSync", t);
            }
        }
    }
}
