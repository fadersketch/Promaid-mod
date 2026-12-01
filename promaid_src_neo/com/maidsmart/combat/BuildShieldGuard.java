package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.build.BlueprintBuildExecutor;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * 早期内部二百七十三（反馈："给处于建造模式的女仆时长为无限的抗性5效果，
 * 且取消受击事件以及其他怪物的仇恨。在建造模式解除以后这些机制去掉"）：
 * 建造护盾——建造任务（maid_smart:build）进行中的女仆：
 *  - 无限时长抗性提升 V（R1223 撤销：它会把"主人打她"也削成 0，事件层已足够）；
 *  - 受击取消：LivingIncomingDamageEvent 直接 cancel（主人除外；近战/箭矢/弹幕/爆炸/魔法全拦，
 *    虚空/窒息等不吃抗性的伤害也覆盖）；
 *  - 仇恨拦截：LivingChangeTargetEvent.setNewTarget(null)——Forge 在
 *    Mob.setTarget（setTarget）发此事件，怪物脑内传感器/行为每次重评估目标
 *    都经过它 → 任何生物（含敌对怪、其他女仆）永远不会把建造中的女仆锁定
 *    为目标，也顺带清掉已存在的旧仇恨（下次重评估被置空）。
 * 三机制（抗性已撤）全部【任务级判定】——切出建造任务立刻失效，无残留。
 */
@EventBusSubscriber(modid = "promaid")
public final class BuildShieldGuard {

    /** persistentData 标记：本系统给过无限抗性（切出建造时只移除我们给的，
     *  玩家自己叠加的其他抗性来源不动） */
    private static final String SHIELD_TAG = "maid_smart_build_shield";

    private BuildShieldGuard() {
    }

    /** 建造任务的 UID（与 {@link BlueprintBuildExecutor#isBuildingTask} 同一份口径） */
    private static final String BUILD_TASK_UID = "maid_smart:build";

    /**
     * 是否处于建造任务（与 tickBuildSit / BlueprintBuildExecutor 同口径）。护盾必须跟着**「她是建造
     * 女仆」这件事**走，不跟着"这一拍的任务字段"走：只认当前任务是不是建造的话，本模组「主动参战」把她
     * 切成 {@code 女仆框架:attack} 的那一瞬护盾就失效（抗性 V 被摘、受击取消不再拦），她成了
     * 穿建筑工衣服的普通战斗女仆（实测：参战 2 秒后被打死）。判定：处于本模组主动参战会话
     * （{@code COMBAT_ACTIVE_TAG}）且战前任务（{@code PREV_TASK_TAG}）就是建造 → 照样算建造中；战斗
     * 结束还原后标记被清，自动回到常规判定。
     */
    public static boolean isBuilding(EntityMaid maid) {
        if (maid == null || !maid.isAlive()) {
            return false;
        }
        if (BlueprintBuildExecutor.isBuildingTask(maid)) {
            return true;
        }
        try {
            net.minecraft.nbt.CompoundTag nbt =
                    ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData();
            // 【R1183】"战斗会话"这一支必须自校验：只认**真的自动指派**（ASSIGNED_TAG == 当前任务）。
            // 旧版只看 COMBAT_ACTIVE_TAG 这一个布尔——一旦它被某个中途退出/玩家接管的路径留在
            // 身上，这里就永远返回 true：她的伤害被无限取消、怪物也锁不到她（= 女仆无敌）。
            // isTaskAutoAssigned 顺便会把这类残留标记清掉（它就是为"卡在战斗态"写的自愈）。
            return nbt.getBoolean(AutoCombatSwitch.COMBAT_ACTIVE_TAG)
                    && AutoCombatSwitch.isTaskAutoAssigned(maid)
                    && BUILD_TASK_UID.equals(nbt.getString(AutoCombatSwitch.PREV_TASK_TAG));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BuildShieldGuard", ignored);
            return false;
        }
    }

    /** 早期内部二百七十四（反馈："建造模式屏蔽除了建造以外的其他所有系统信息
     *  系统消息及气泡"）：当前调用栈是否来自建造系统（com.maidsmart.build 包）——
     *  气泡来源判定（零侵入调用点）。调用栈开销小（气泡天然限频，频率低）。 */
    public static boolean fromBuildSystem() {
        StackTraceElement[] st = Thread.currentThread().getStackTrace();
        // index 0=getStackTrace 1=本方法 2=调用者——从 3 起扫真实调用链
        for (int i = 3; i < st.length; i++) {
            String cn = st[i].getClassName();
            if (cn != null && cn.startsWith("com.maidsmart.build.")) {
                return true;
            }
        }
        return false;
    }

    /** 早期内部二百七十四：建造女仆的【非建造来源】消息/气泡是否应静默。
     *  maid 由调用方传入（气泡 mixin 有 @Shadow maid，字幕点方法签名都有 maid）。 */
    public static boolean shouldMute(EntityMaid maid) {
        return isBuilding(maid) && !fromBuildSystem();
    }

    /** 受击取消：建造中的女仆免疫非主人伤害（主人的攻击照常结算） */
    @SubscribeEvent
    public static void onMaidHurt(LivingIncomingDamageEvent event) {
        try {
            if (!(event.getEntity() instanceof EntityMaid maid)) {
                return;
            }
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_BUILD_SHIELD.get() && isBuilding(maid)) {
                if (ownerAttack(maid, event.getSource())) {
                    return; // 【R1223】主人的攻击不吃建造护盾（反馈：有时突然打不中她）
                }
                event.setCanceled(true);
                return;
            }
            // 【R1183】自愈：身上还挂着"我们给的无限抗性"、人却已经不在建造 → 当场撤掉。
            // 旧版只在建造行为里维护（tickShield），行为一停（切任务/区块重载/魂符）效果就
            // 永久留在她身上，玩家看到的就是"女仆无敌"。tickShield 的 else 支正好做这件事。
            tickShield(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BuildShieldGuard", ignored);
        }
    }

    /** 仇恨拦截：任何生物试图锁定建造中的女仆为目标 → 目标置空 */
    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        try {
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_BUILD_SHIELD.get()
                    && event.getNewAboutToBeSetTarget() instanceof EntityMaid maid && isBuilding(maid)) {
                event.setNewAboutToBeSetTarget(null);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BuildShieldGuard", ignored);
        }
    }


    /** 【R1223】这一记是不是女仆的主人打的（只有主人的攻击能穿过建造护盾） */
    private static boolean ownerAttack(EntityMaid maid, net.minecraft.world.damagesource.DamageSource source) {
        try {
            if (source == null || maid == null) {
                return false;
            }
            return source.getEntity() instanceof net.minecraft.world.entity.player.Player p
                    && p == maid.getOwner();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("BuildShieldGuard", ignored);
            return false;
        }
    }

    /** 效果维护（由 MaidBuildBehavior.tickBuildSit 每 tick 调用，全 activity 覆盖）：
     *  建造中 → 撤掉旧版留下的无限抗性 V；切出建造 → 移除效果 + 清标记 */
    public static void tickShield(EntityMaid maid) {
        try {
            boolean building = isBuilding(maid)
                    && com.maidsmart.config.MaidSmartConfig.COMBAT_BUILD_SHIELD.get(); // 关时走 else 支撤掉已给的效果
            boolean marked = ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getBoolean(SHIELD_TAG);
            if (building) {
                // 【R1223】不再叠加无限抗性 V：受击已在事件层整条取消，而抗性 V 会把
                // "主人打她"也削成 0（反馈"有时候打不中"就是这一档）。旧存档给过的
                // 效果在这里撤掉，之后只靠事件层 + 仇恨拦截。
                if (marked) {
                    maid.removeEffect(MobEffects.DAMAGE_RESISTANCE);
                    ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().putBoolean(SHIELD_TAG, false);
                }
            } else if (marked) {
                ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().putBoolean(SHIELD_TAG, false);
                if (maid.hasEffect(MobEffects.DAMAGE_RESISTANCE)) {
                    maid.removeEffect(MobEffects.DAMAGE_RESISTANCE);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BuildShieldGuard", ignored);
        }
    }
}
