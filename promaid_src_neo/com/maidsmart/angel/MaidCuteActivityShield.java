package com.maidsmart.angel;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.nbt.CompoundTag;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * R1807：可爱互动（maid_cute_activity）等女仆链路外模的写入屏蔽。
 *
 * <p>{@link EntityBulletAngel} 仍然继承 女仆框架 的 {@code EntityMaid}，所以外模的
 * {@code MaidTickEvent} 监听、动画 ID、聊天气泡与持久化数据都会落到她身上。这里在每个
 * tick 前后把已知外模留下的运行态擦掉：
 * <ul>
 *   <li>动画 ID：外模的自定义动作一律 ≥100，清回 0；坛天使的动作由本模组自己的动画层驱动。</li>
 *   <li>聊天气泡：外模直接塞进 TLM 气泡表的「好疼…」之类，一律清空。</li>
 *   <li>持久化：{@code maid_cute_activity:*} 每 tick 删除，不跨存档保留。</li>
 *   <li>状态表：反射清掉该 UUID / 实体 ID 在可爱互动各处理器里的状态（巴掌、长按拖拽、逃命等）。</li>
 *   <li>属性：把最大生命 / 护甲 / 韧性基值钉回坛天使的值，当前生命不超过 100。</li>
 * </ul>
 * <p>反射只读类名与 Map 泛型键；模组未安装时直接跳过，不加载任何外模类到调用路径。
 */
public final class MaidCuteActivityShield {
    private static final String MOD_PACKAGE = "cn.autoforged.maid_cute_activity.";
    private static final String NBT_PREFIX = "maid_cute_activity";
    private static final float MAX_HEALTH = 100.0F;
    private static final double BASE_ARMOR = 30.0D;
    private static final double BASE_TOUGHNESS = 12.0D;

    /** 这些处理器的静态 Map 里存着「这只女仆正在被外模怎么摆弄」。 */
    private static final String[] HANDLERS = {
            "WbhurtHandler", "SlapHandler", "RaomingHandler", "LostStateHandler",
            "MaidStatsHandler", "FoxTotemHandler", "FleeHandler", "MercyHandler",
            "BegFoodHandler", "CompanionHandler", "EatTogetherHandler", "FoodGuardHandler",
            "PullearHandler", "PullwbHandler", "LaowuPoseHandler", "HangMaidHandler",
            "HangTypeHandler", "AfraidWeaponHandler", "FlattenHandler", "SleepWithYouHandler",
            "TailPullInteractionHandler", "MaidBellHandler", "MoreDanceHandler",
            "MoreExpressionHandler", "ComfortOwnerHandler", "LonelinessHandler",
            "ChokeHandler", "BrushHandler"
    };

    private static boolean resolved;
    private static Field[] uuidMaps = new Field[0];
    private static Field[] entityIdMaps = new Field[0];
    private static Class<?> wbhurtClass;
    /** 可爱互动的长按拖拽单独处理：<6 拍松手是巴掌（保留），≥6 拍才激活拖拽（清掉）。 */
    private static Field wbhurtStates;
    private static Field wbhurtActive;
    private static Field wbhurtStart;

    private MaidCuteActivityShield() {
    }

    /** 每 tick 调用：清掉外模状态、气泡与自定义动画，并把属性基值钉回去。 */
    public static void tick(EntityMaid maid) {
        if (maid == null || maid.level().isClientSide) {
            return;
        }
        // 动画：本模组的坛天使走自己的动画层；外模自定义动作一律 ≥100
        if (maid.animationId >= 100) {
            maid.animationId = 0;
            maid.animationRecordTime = System.currentTimeMillis();
            maid.shouldReset = true;
        }
        // 持久化数据：外模键不留在她身上
        CompoundTag data = maid.getPersistentData();
        for (String key : new ArrayList<>(data.getAllKeys())) {
            if (key.startsWith(NBT_PREFIX)) {
                data.remove(key);
            }
        }
        // 聊天气泡：外模的台词气泡不进她的头顶
        var bubbles = maid.getChatBubbleManager().getChatBubbleDataCollection();
        if (bubbles.size() > 0) {
            // R1839：不要原地 clear——Netty 可能正拿着同一份集合同步编码，移除键后
            // encode 读到 null 会抛 EncoderException 直接把连接打掉。换一份新的空集合，
            // 旧集合留给已排队的 set_entity_data 读完。
            maid.getEntityData().set(
                    com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid
                            .getChatBubbleKey(),
                    new com.github.tartaricacid.touhoulittlemaid.entity.chatbubble
                            .ChatBubbleDataCollection(
                            new it.unimi.dsi.fastutil.longs.Long2ObjectAVLTreeMap<>()));
        }
        // 运行态：反射清掉各处理器里属于她的条目
        resolve();
        UUID uuid = maid.getUUID();
        for (Field field : uuidMaps) {
            remove(field, uuid);
        }
        int entityId = maid.getId();
        for (Field field : entityIdMaps) {
            remove(field, entityId);
        }
        clearWbhurt(uuid, maid.level().getGameTime());
        // 属性：外模改基值也只认坛天使这一份
        var maxHealth = maid.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
        float targetHealth = AngelTuning.health();
        if (maxHealth != null) {
            if (Math.abs(maxHealth.getBaseValue() - targetHealth) > 0.01D) {
                maxHealth.setBaseValue(targetHealth);
            }
            if (maid.getHealth() > targetHealth) {
                if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel) {
                    angel.applyAngelCore(targetHealth);
                } else {
                    maid.setHealth(targetHealth);
                }
            }
        }
        var armor = maid.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR);
        double targetArmor = AngelTuning.armor();
        if (armor != null && Math.abs(armor.getBaseValue() - targetArmor) > 0.01D) {
            armor.setBaseValue(targetArmor);
        }
        var toughness = maid.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS);
        if (toughness != null && Math.abs(toughness.getBaseValue() - BASE_TOUGHNESS) > 0.01D) {
            toughness.setBaseValue(BASE_TOUGHNESS);
        }
    }

    private static void remove(Field field, Object key) {
        try {
            Object value = field.get(null);
            if (value instanceof Map<?, ?> map) {
                map.remove(key);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCuteActivityShield.remove", ignored);
        }
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        List<Field> uuids = new ArrayList<>();
        List<Field> ids = new ArrayList<>();
        for (String simpleName : HANDLERS) {
            Class<?> type;
            try {
                type = Class.forName(MOD_PACKAGE + simpleName);
            } catch (Throwable absent) {
                com.maidsmart.diag.Diag.swallow("MaidCuteActivityShield.class", absent);
                continue; // 模组未安装 / 该类不存在
            }
            try {
                if ("WbhurtHandler".equals(simpleName)) {
                    wbhurtClass = type;
                    continue; // 长按拖拽的状态表按 active/startTick 单独清，不能整表删
                }
                for (Field field : type.getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())
                            || !Map.class.isAssignableFrom(field.getType())) {
                        continue;
                    }
                    Type generic = field.getGenericType();
                    if (!(generic instanceof ParameterizedType parameterized)
                            || parameterized.getActualTypeArguments().length == 0) {
                        continue;
                    }
                    String keyType = parameterized.getActualTypeArguments()[0].getTypeName();
                    if ("java.util.UUID".equals(keyType)) {
                        field.setAccessible(true);
                        uuids.add(field);
                    } else if ("java.lang.Integer".equals(keyType)) {
                        field.setAccessible(true);
                        ids.add(field);
                    }
                }
            } catch (Throwable failed) {
                PromaidLog.log("可爱互动屏蔽", "扫描 " + simpleName + " 状态表失败：" + failed);
            }
        }
        uuidMaps = uuids.toArray(new Field[0]);
        entityIdMaps = ids.toArray(new Field[0]);
        resolveWbhurt();
    }

    private static void resolveWbhurt() {
        try {
            if (wbhurtClass == null) {
                return;
            }
            wbhurtStates = wbhurtClass.getDeclaredField("STATES");
            wbhurtStates.setAccessible(true);
            Type generic = wbhurtStates.getGenericType();
            if (!(generic instanceof ParameterizedType parameterized)
                    || parameterized.getActualTypeArguments().length < 2
                    || !(parameterized.getActualTypeArguments()[1] instanceof Class<?> state)) {
                return;
            }
            wbhurtActive = state.getDeclaredField("active");
            wbhurtActive.setAccessible(true);
            wbhurtStart = state.getDeclaredField("startTick");
            wbhurtStart.setAccessible(true);
        } catch (Throwable absent) {
            com.maidsmart.diag.Diag.swallow("MaidCuteActivityShield.wbhurt", absent);
        }
    }

    /** 长按 ≥6 拍才进入拖拽；在那之前清掉，短按松手的巴掌仍然保留。 */
    private static void clearWbhurt(UUID id, long gameTime) {
        if (wbhurtStates == null || wbhurtActive == null || wbhurtStart == null) {
            return;
        }
        try {
            Object value = wbhurtStates.get(null);
            if (!(value instanceof Map<?, ?> map)) {
                return;
            }
            Object state = map.get(id);
            if (state == null) {
                return;
            }
            if (wbhurtActive.getBoolean(state) || gameTime - wbhurtStart.getLong(state) >= 6L) {
                map.remove(id);
            }
        } catch (Throwable failed) {
            com.maidsmart.diag.Diag.swallow("MaidCuteActivityShield.wbhurt", failed);
        }
    }
}
