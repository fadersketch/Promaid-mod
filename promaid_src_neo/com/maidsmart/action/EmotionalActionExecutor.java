package com.maidsmart.action;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.network.message.SpawnParticlePackage;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.behavior.PositionTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import java.util.HashSet;
import java.util.Set;

/**
 * 情绪价值动作执行器（早期内部）：主动对话触发时，配合说话执行游戏内动作。
 *
 * 动作库（全部服务端、无瞬移、无凭空物品）：
 * - walkToOwner   ：走到主人身边（复用寻路，距离上限 32 格）
 * - lookAtOwner   ：看向主人
 * - heartParticles：向附近玩家播放心形粒子（主模组官方粒子消息）
 * - giveFoodToOwner：主人饥饿（<15）且背包有熟食时递上一个
 */
public final class EmotionalActionExecutor {
    /** 早期内部：「缺吃的」播报限频（按女仆记，60 秒一次；服务端单线程访问） */
    private static final java.util.Map<java.util.UUID, Long> NO_FOOD_ANNOUNCE = new java.util.HashMap<>();

    /**
     * 早期内部五百一十九：这个物品能不能作为【投喂食物】——通用判定 + 黑名单。
     * 【反馈】"女仆的喂食功能可以喂其他mod的食物吗？检测背包中是否有能够喂食的食物的时候
     * 有没有跳过模组食物？这个提醒是只判定原版食物吗，往女仆背包里塞一堆三明治疯狂跳没食物"
     * 【旧版问题】这里原本是 21 项**硬编码原版物品白名单**（{@code Set<ItemStack> FOODS}），
     * 按物品身份逐个比对 → 任何模组食物（三明治等）都不在内 → 背包塞满也判"没有食物"
     * → 疯狂播报"我背包里没有吃的了"。而 女仆框架 自己"女仆饿了吃"那条链 （{@code DefaultMaidHealSelfMeal.isHealMeal}，javap 实证）判据是 **"有食物属性 && 不在黑名单"**，从不看是不是原版——一个模组里两套食物哲学， 这正是本问题的根源。 【现口径】与 女仆框架 完全同口径：{@code 有 FoodProperties && 不在黑名单}。 任何注册了食物属性的物品（含模组三明治）都能喂；可吃但有害/浪费的用黑名单排除。 黑名单是配置项 {@code AID_FOOD_BLACKLIST}（面板「战斗与自保 → 贴身辅助」可改）， 默认放：腐肉/蜘蛛眼/毒马铃薯/河豚/紫颂果/可疑炖菜 + 全部生食 + **金苹果/附魔金苹果**（这两个刻意保留给"低血即时增益"路径 {@code MaidAidOwnerBehavior.useGoldenApple}，当普通食物喂掉是浪费）。 【与"能吃"的分工】本方法只回答"值得喂给她/主人吗"；真正喂食时的原版前提校验 （1.21.1 是 {@code DataComponents.FOOD} 组件）仍在 {@link #feedFoodDirect} 里，两者不冲突。
     */
    public static boolean isFeedableFood(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            // ① 通用判定：有食物属性组件（模组食物同样满足——这是本次放宽的核心）
            if (!stack.has(net.minecraft.core.component.DataComponents.FOOD)) {
                return false;
            }
            // ② 黑名单（配置项，完整注册名；留空 = 不排除任何食物）
            net.minecraft.resources.ResourceLocation key =
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key == null) {
                return false;
            }
            // 早期内部五百八十【剩余次数细分】：黑名单条目可以是裸 id（= 该物品**任意剩余次数**
            // 都不能喂，向后兼容）或 id#剩余次数（只禁某一档，例如"剩 1 次的破水壶别喂"）。
            for (String bad : com.maidsmart.config.MaidSmartConfig.AID_FOOD_BLACKLIST.get()) {
                if (com.maidsmart.action.ItemUses.matches(bad, stack)) {
                    return false;
                }
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("EmotionalActionExecutor", ignored);
            return false; // 任何判定异常一律视为"不可喂"（保守）
        }
    }

    private EmotionalActionExecutor() {
    }

    public static void walkToOwner(EntityMaid maid, ServerPlayer owner) {
        if (maid.distanceTo(owner) > 32.0f) {
            return;
        }
        BlockPos pos = owner.blockPosition();
        maid.getBrain().setMemory(MemoryModuleType.WALK_TARGET,
                new WalkTarget(new BlockPosTracker(pos), 1.0f, 2));
    }

    public static void lookAtOwner(EntityMaid maid, ServerPlayer owner) {
        maid.getBrain().setMemory(MemoryModuleType.LOOK_TARGET,
                new EntityTracker(owner, true));
    }

    public static void heartParticles(EntityMaid maid) {
        NetworkHandler.sendToNearby(maid, new SpawnParticlePackage(maid.getId(), SpawnParticlePackage.Type.HEART));
    }

    /** 主人饥饿时直接喂上一个熟食（早期内部：按"饱和度恢复量"选最优——
     *  nutrition × saturationModifier × 2.0，不再按背包槽位顺序；
     *  不再塞背包/手上（反馈："投喂食物应该跟本来就有的喂食功能一样是直接喂给
     *  主人饱食度，而不是塞在手上"）；
     *  饱食度 15~19 直接被拦，反馈："明明饱食度不满、阈值设了 20 却无法触发"）；
     *  手持食物（主手/副手）纳入选优——旧版只扫 maidInv 背包，肉排拿在手上时
     *  永远找不到（女仆框架 双手是独立 handsInvWrapper，getMaidInv 不含手部） */
    public static boolean giveFoodToOwner(EntityMaid maid, ServerPlayer owner) {
        // 早期内部：诊断日志——"饿了不喂"定位用（latest.log 搜 "aid feed"）
        org.slf4j.Logger log = com.mojang.logging.LogUtils.getLogger();
        int foodLevel = owner.getFoodData().getFoodLevel();
        if (foodLevel >= com.maidsmart.config.MaidSmartConfig.AID_FOOD_THRESHOLD.get()) {
            return false;
        }
        // R1824：精妙背包/旅行者背包里的食物也先搬进背包；手部由下面的主手/副手扫描单独处理
        com.maidsmart.tool.MaidExtraContainer.pull(maid, EmotionalActionExecutor::isFeedableFood, -1);
        IItemHandler maidInv = maid.getAvailableBackpackInv();
        int bestSlot = -1;
        double bestSat = -1.0;
        // 早期内部：手持食物参与选优（h=0 主手 getMainHandItem，h=1 副手 getOffhandItem；
        // 手部用 handSlot=-2/-3 表示（副手 -3 与"无手持"哨兵 -1 区分），选优后从手上 shrink）
        int handSlot = -1;
        ItemStack handItem = null;
        double handSat = -1.0;
        for (int h = 0; h < 2; h++) {
            ItemStack hs = h == 0 ? maid.getMainHandItem() : maid.getOffhandItem();
            if (hs.isEmpty()) {
                continue;
            }
            if (!isFeedableFood(hs)) {
                continue;
            }
            // 早期内部五百七十九：冷却中的食物跳过（遗物类食物自己不消耗，见 MaidMealBridge）
            if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(owner, hs)) {
                continue;
            }
            double sat = foodSaturation(hs, owner);
            if (sat > handSat) {
                handSat = sat;
                // 早期内部一百二十六：副手哨兵 -3（旧版 -1 与"无手持食物"哨兵同值
                // → 只有副手食物时被判成"没有"，误报"我背包里没有吃的了"）；handItem
                // 存【快照】而非活引用（同 tick 隐藏槽/换手会清空活引用 → 喂空气）
                handSlot = h == 0 ? -2 : -3;
                handItem = hs.copy();
            }
        }
        for (int i = 0; i < maidInv.getSlots(); i++) {
            ItemStack stack = maidInv.getStackInSlot(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (!isFeedableFood(stack)) {
                continue;
            }
            // 早期内部五百七十九：冷却中的食物跳过（同手持扫描）
            if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(owner, stack)) {
                continue;
            }
            double sat = foodSaturation(stack, owner);
            if (sat > bestSat) {
                bestSat = sat;
                bestSlot = i;
            }
        }
        if (bestSlot < 0 && handSlot == -1) {
            // 早期内部：缺吃的播报（手册承诺的功能，此前从未实现——反馈："没有食物
            // 的时候会播报缺吃的，但实际并不会播报"）+ 日志限频（旧版每 tick 刷屏：
            // 日志实证 08:03:44 起每 50ms 一条"背包与双手都无投喂食物"）
            long now = System.currentTimeMillis();
            Long last = NO_FOOD_ANNOUNCE.get(maid.getUUID());
            if (last == null || now - last >= 60_000L) {
                NO_FOOD_ANNOUNCE.put(maid.getUUID(), now);
                String maidName = maid.getDisplayName() != null ? maid.getDisplayName().getString() : "女仆";
                log.info("aid feed: maid={} owner={} foodLevel={} 黑名单={} 背包与双手都无投喂食物（已播报，60 秒限频）",
                        maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID().toString(),
                        owner.getDisplayName() != null ? owner.getDisplayName().getString() : "?",
                        foodLevel, com.maidsmart.config.MaidSmartConfig.AID_FOOD_BLACKLIST.get().size());
                maid.getChatBubbleManager().addTextChatBubble("主人您饿了吗？但我没吃的了……");
                // 早期内部二百七十四：建造女仆静默非建造字幕（气泡已由 mixin 拦）
                if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
                    owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                            "\u00a7e[maid_smart] " + maidName + "：主人您饿了吗？但我没吃的了……"));
                }
            }
            return false;
        }
        ItemStack toGive;
        if (handSlot != -1 && handSat >= bestSat) {
            // 手持食物最优（同饱食度优先用手上，不翻背包）——早期内部一百二十六：
            // handItem 是扫描时刻的【快照】；消耗前核对当前手上仍是同种食物
            //（防同 tick 手被隐藏槽/换手系统清空或替换）
            toGive = handItem;
            if (toGive.isEmpty()) {
                return false;
            }
            ItemStack liveHand = handSlot == -2 ? maid.getMainHandItem() : maid.getOffhandItem();
            if (liveHand.isEmpty() || !liveHand.is(toGive.getItem())) {
                return false;
            }
            // 早期内部五百七十九：**不再在这里 shrink** —— 把真栈交给 feedFoodDirect，
            // 由物品自己的 finishUsingItem 决定消耗几个（手搓扣一个会毁掉"吃完不消失"的遗物）
            toGive = liveHand;
        } else {
            // 同理：不再 extractItem(1)（提前摘走会让遗物类食物凭空消失），取槽位真栈
            toGive = maidInv.getStackInSlot(bestSlot);
            if (toGive.isEmpty()) {
                return false;
            }
        }
        if (!feedFoodDirect(maid, owner, toGive)) {
            // 失败 = 物品根本不能吃（无食物属性）：它一直在原处，什么都不用放回
            return false;
        }
        log.info("aid feed: maid={} owner={} foodLevel={} 阈值={} 喂了 {}",
                maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                owner.getDisplayName() != null ? owner.getDisplayName().getString() : "?",
                foodLevel, com.maidsmart.config.MaidSmartConfig.AID_FOOD_THRESHOLD.get(),
                toGive.getHoverName().getString());
        return true;
    }

    /** R1952：饰品栏门禁——仅当女仆饰品栏实际装备 touhou_little_maid_spell:fragrant_ingenuity
     *  时才允许触发「馥郁巧思」；背包/主人背包里未装备的饰品不算。 */
    private static boolean maidHasFragrantIngenuity(EntityMaid maid) {
        try {
            var baubles = maid.getMaidBauble();
            for (int i = 0; i < baubles.getSlots(); i++) {
                ItemStack s = baubles.getStackInSlot(i);
                if (s.isEmpty()) {
                    continue;
                }
                net.minecraft.resources.ResourceLocation id =
                        net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem());
                if (id != null && "touhou_little_maid_spell".equals(id.getNamespace())
                        && "fragrant_ingenuity".equals(id.getPath())) {
                    return true;
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EmotionalActionExecutor.fragrantBauble", t);
        }
        return false;
    }

    /** R1951：联动万法皆通「馥郁巧思」——女仆喂食/支援主人成功时调用 maidspell 的
     *  {@code FragrantIngenuityBauble.applyOwnerFeedBuff(EntityMaid, Player)}。
     *  全部走反射：未安装万法皆通/版本不符时安全跳过，不增加编译期依赖。 */
    public static void notifyOwnerFed(EntityMaid maid, ServerPlayer owner) {
        if (maid == null || owner == null) {
            return;
        }
        if (!maidHasFragrantIngenuity(maid)) {
            return;
        }
        try {
            java.lang.reflect.Method m = FRAGRANT_METHOD;
            if (m == null && !FRAGRANT_TRIED) {
                synchronized (EmotionalActionExecutor.class) {
                    m = FRAGRANT_METHOD;
                    if (m == null && !FRAGRANT_TRIED) {
                        FRAGRANT_TRIED = true;
                        try {
                            Class<?> cls = Class.forName(
                                    "com.github.yimeng261.maidspell.item.bauble.fragrantIngenuity.FragrantIngenuityBauble",
                                    false, EmotionalActionExecutor.class.getClassLoader());
                            m = cls.getMethod("applyOwnerFeedBuff",
                                    EntityMaid.class,
                                    net.minecraft.world.entity.player.Player.class);
                            m.setAccessible(true);
                            FRAGRANT_METHOD = m;
                        } catch (Throwable missing) {
                            FRAGRANT_METHOD = null;
                        }
                    }
                }
            }
            if (m != null) {
                m.invoke(null, maid, owner);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("EmotionalActionExecutor.fragrantIngenuity", t);
        }
    }

    private static volatile boolean FRAGRANT_TRIED;
    private static volatile java.lang.reflect.Method FRAGRANT_METHOD;

    /** 早期内部：直接喂食（原版喂食语义）——饱食度直接加到主人（FoodData.eat），
     *  特殊效果照原版食物属性生效：蜂蜜瓶额外解中毒 + 返还玻璃瓶；牛奶（无食物
     *  属性）由 MaidAidOwnerBehavior 负面解除分支单独处理（清全部效果 + 空桶）。
     *  喂食失败（无食物属性）返回 false，调用方退回物品。 */
    public static boolean feedFoodDirect(EntityMaid maid, ServerPlayer owner, ItemStack food) {
        try {
            net.minecraft.world.food.FoodProperties fp = food.get(net.minecraft.core.component.DataComponents.FOOD);
            if (fp == null) {
                return false;
            }
            if (!food.has(net.minecraft.core.component.DataComponents.FOOD)) { // isEdible——与女仆自己吃同样的前提校验
                return false;
            }
            // 早期内部：喂食动作（swing=swing，服务端调用自动广播给客户端显示）
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            // 早期内部三百四十八（反馈："有的时候会显示女仆给主人喂了空气的系统
            // 字样"）：食物名【进食前】读快照——eat（eat）会 shrink 栈，extractItem
            // 返回的是活引用，eat 后栈变空 → 空栈 getHoverName 返回原版 "Air"（中文
            // 环境显示"空气"）→ 系统字幕"女仆喂你吃了 空气"。姐妹链 feedSisterFood
            // 早就修过同款坑（"名字在进食前读"），主人链漏了。
            String foodName = food.getHoverName().getString();
            // 早期内部二百五十六（反馈："我要的喂食效果跟女仆自己吃食物效果应该
            // 一样"）：投喂改走 LivingEntity.eat（eat 完整路径）——与女仆自己
            // 吃食物完全一致：食物效果（addEatEffect 施加原版 FoodProperties 效果）、
            // 吃/喝音效（getEatingSound）、粒子全部由原版路径触发；移除上轮手搓的
            // eat(nutrition,satMod)+heal+手搓音效（与"自己吃"观感不一致）。
            // 注：1.20.1 的 mob eat 不触发 eat 粒子（粒子在 Player eat 路径），
            // 但食物效果/音效与女仆自己吃完全相同。
            // 普通食物（Item.finishUsingItem 默认实现）与旧版 eat() **完全等价**；而重写过 它的物品（例：奇异饰品「永恒牛排」= 吃副本 + 上冷却 + 原栈不消耗）才会按物品 自己的语义生效，不会被我们手搓的"扣一个"毁掉。 【必须先取 item 引用】进食后 food（活栈）可能变空，空栈 getItem() 是 AIR， 下面的蜂蜜分支就认不出来了。
            net.minecraft.world.item.Item fedItem = food.getItem();
            int consumed = com.maidsmart.combat.MaidMealBridge.eatByItemLogic(owner, food);
            // 系统提示喂了什么（getHoverName = getHoverName）
            // 早期内部二百七十四：建造女仆静默非建造字幕（气泡已由 mixin 拦）
            if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(maid)) {
                owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "\u00a7a[maid_smart] 女仆喂你吃了 " + foodName));
            }
            if (consumed > 0 && fedItem == net.minecraft.world.item.Items.HONEY_BOTTLE) { // honey_bottle
                owner.removeEffect(net.minecraft.world.effect.MobEffects.POISON); // 解中毒
                net.minecraft.world.item.Item bottle = net.minecraft.core.registries.BuiltInRegistries.ITEM
                        .get(net.minecraft.resources.ResourceLocation.parse("minecraft:glass_bottle"));
                if (bottle != null) {
                    ItemHandlerHelper.insertItemStacked(maid.getAvailableBackpackInv(), new ItemStack(bottle), false);
                }
            }
            notifyOwnerFed(maid, owner);
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("EmotionalActionExecutor", ignored);
            return false;
        }
    }

    /** 早期内部：食物饱和度恢复量（MC 公式：nutrition × saturationModifier × 2.0）——
     *  喂食优先级依据。getItem=getItem、m_41473_=Item.getFoodProperties()（无参，
     *  1.20.1 唯一存在的版本；女仆框架 字节码里调用的两参 getFoodProperties(ItemStack,
     *  LivingEntity) 在 1.20.1 不存在——运行时必静默失败，女仆框架 喂食失效的隐藏原因）、
     *  m_38744_=getNutrition、m_38745_=getSaturationModifier（javap/常量池实证） */
    public static double foodSaturation(ItemStack stack, net.minecraft.world.entity.LivingEntity entity) {
        try {
            net.minecraft.world.food.FoodProperties food = stack.get(net.minecraft.core.component.DataComponents.FOOD);
            if (food == null) {
                return 0.0;
            }
            return food.nutrition() * food.saturation() * 2.0;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("EmotionalActionExecutor", e); return 0.0;
        }
    }
}
