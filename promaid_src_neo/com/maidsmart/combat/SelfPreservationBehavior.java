package com.maidsmart.combat;

import com.maidsmart.angel.AngelRecoveryRules;
import com.maidsmart.angel.AngelVfx;
import com.maidsmart.angel.EntityBulletAngel;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.task.PlacedBlockTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 自保行为（早期内部）——纯规则实现，零 LLM 延迟。
 * 覆盖范围：不再限定战斗任务——女仆在【任何状态】下（战斗/挖矿/做饭/
 * 跟随/待命/睡觉）血量过低且附近存在威胁时，停止当前一切行为转入自保。
 * 优先级：注册为 core 行为优先级 250。女仆框架 自身 core 行为最高为 99
 * （女仆大脑.registerCoreGoals 反编译证据：ClearSleep=99、Pickup=10、
 * FollowOwner=3、Panic/Await=1），250 保证自保是全部行为里最高的，
 * 跟随/任务/恐慌全部被压制，不会被任何状态"吃掉"。
 * 状态机（早期内部三百六十三定稿——核心思想：残血尽可能保命，恢复后赶紧回去支援）：
 * - 进入：HP < 30% 且 12 格内存在威胁（当前攻击目标 或 最近敌对怪物），
 *   或环境危险（岩浆/着火/溺水/卡头）——上升沿触发
 * - 自保手段（承诺窗口制）：
 *   1. 回血：药水/金苹果/食物阶梯——瞬时动作，随时插队不打断当前策略
 *   2. 搭高：贴身围殴时往脚下垫方块，垫到安全高度（默认 5 格）即停 → 塔顶守势（安心回血 + 战术并行反击），血回安全线即下塔归位。 【仅在包里有回血资源时可选】（早期内部三百六十五——塔的唯一意义是安全 回血，没得回血垫塔纯属干耗，从根上不给这个选项） 3. 小幅走位：朝威胁侧后方挪 2~3 格拉开身位（12 tick 承诺窗口）—— 不再远程逃跑/突围（临阵脱逃观感），攻击目标不清、保持战斗姿态 4. 珍珠/水桶/药水buff/贴脸反击：危急时刻的瞬时/爆发手段 移动类策略（搭高/走位）执行到位或承诺期结束才重新评估；环境危险永远 最高优先抢占。 - 退出（需连续 20 tick 稳定窗口，防抖）： - HP ≥ 安全回归线（safeReturnRatio，默认 0.7，早期内部三百六十四改回）且 无环境危险 → 解除（威胁还在也退——恢复即支援，战斗交还战术、工作 交还任务；滞回带 30~70：重新进场要跌回 30% 以下，不会抖动） - 完全安全（无威胁+无环境危险）持续 threatGoneExit（默认 20 秒）→ 解除【无论血量】（安全这么久危机就算结束；带伤回归，再被打回触发线 会重新进入——回血资源耗尽也不会永久滞留） - 传送两时机（早期内部三百六十三~三百六十五）： A. 保命兜底：泡岩浆 / 血 <15% / 弹尽粮绝；搭高进行中与走位承诺期不传 （危急/岩浆除外）；成功传送后走完整冷却（teleportCooldown，默认 30 秒），一场遭遇战最多被接走一次。 B. 恢复后归位支援：解除自保时威胁已散且离主人远 → 传回主人身边。 恢复中不提前接走。 - 下塔（早期内部三百七十三）：专用拆块下塔机制删除（实用性不如直接传送）—— 塔顶状态在退出/围困时直接清空：威胁已散 → 传送归位（直接传送下来）； 交战中 → 任务/战术 AI 自然下塔（3~5 格坠落有落地水兜底）。 自保期间不修改任务/跟随/待命设置，解除后 Brain 自动恢复低优先级行为， 女仆回到自保前正在做的事（战斗→重新索敌、挖矿→继续挖、跟随→继续跟）。
 */
public class SelfPreservationBehavior extends Behavior<EntityMaid> {
    /**
     * 自保标记（persistentData）：女仆框架 的 跟随任务 在自保期间
     * 读到该标记会拒绝启动，从而禁止"低血逃跑时被传送回主人身边送死"。
     */
    public static final String PRESERVE_TAG = "maid_smart_preserving";

    /** 早期内部三百八十九：自保会话是否激活中——垫高狙击查此让位（进入自保 →
     *  垫高状态立即解除，移动/逃生全部交还自保；canUse 也查它防重新进入） */
    public static boolean isSelfPreserving(EntityMaid maid) {
        try {
            return ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getBoolean(PRESERVE_TAG);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /** 早期内部：自保诊断日志（latest.log 搜 self preserve 定位触发/退出/传送） */
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /**
     * 旧设计：自保（搭高/翻墙/搭桥/封头盖帽/岩浆垫高）搭的方块【永久留下】——
     * 玩家当初选择不清理。现改为与挖矿/伐木/搭路同款的打标签机制：
     * - 60 秒后自然消失（战斗方块战斗用，打完仗战场该清干净——比挖矿的 10 秒长， 因为战斗节奏多变，女仆可能还要在塔上待一阵） - 女仆可以直接破坏自己搭的战斗方块（挡路就拆——实际战斗多变，防止女仆 自己搭了个死路还逃不出去） - bridge.reclaimToMaid 开关（垫脚方块回收进背包）同样覆盖这里的回收 - 玩家替换过的方块不误破坏（blockId 比对，与挖矿/搭路同口径）
     */
    /**
     * 战斗方块登记（放置点统一调用）
     */
    static final PlacedBlockTracker COMBAT_TRACKER = new PlacedBlockTracker(
            () -> com.maidsmart.config.MaidSmartConfig.COMBAT_PLACED_LIFETIME.get() * 20L,
            0.5, // 早期内部三百七十七：靠近刷新仅同柱（0.5 格）——她离开塔后 30 秒必回收
            12.0, // 早期内部三百八十八：垂直带 12——8~12 格塔底的方块也要在塔上狙击期间续命
            true); // 早期内部四百二十五：主人踩在上面也刷新（跟着上塔/踩塔边不踩空）

    private static void trackCombatPlaced(EntityMaid maid, BlockPos pos, Block block) {
        if (!(maid.level() instanceof ServerLevel sl)) {
            return;
        }
        COMBAT_TRACKER.track(sl, pos, block, maid);
    }

    /** 早期内部三百六十六：跨模块登记战斗方块公共入口（高地狙击的塔用同一张表：
     *  30 秒寿命 + 女仆站上刷新 + 安全下塔逐格回收） */
    public static void registerCombatBlock(EntityMaid maid, BlockPos pos, Block block) {
        trackCombatPlaced(maid, pos, block);
    }

    /** 该位置是否是女仆搭的战斗方块（早期内部七十一起跨系统统一查询——战斗墙也不被
     *  挖矿/伐木当矿石/开路块误拆） */
    public static boolean isCombatPlaced(net.minecraft.world.level.Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel sl)) {
            return false;
        }
        return PlacedBlockTracker.isAnyPlaced(sl, pos);
    }

    /**
     * 早期内部五百五十：搭高被拒原因诊断（限频 5 秒/女仆，运行日志搜「自保搭高」）。
     *
     * 早期内部四百四十三当初把"取料失败"的气泡在悬空时静默了，本意是不误报"没材料"，
     * 副作用是**搭高整条堵死时一个字都不留**——四百九十八那次收紧就是这么把自保
     * 搭高掐死的：围殴中她一跳就判悬空 → 取料返回 null → 不搭、不吭声、挨打到死。
     * 这里补一行限频日志把"为什么没搭成"落到运行日志里，下一场早期内部一眼可判。
     */
    private static final java.util.Map<java.util.UUID, Long> BUILD_REFUSE_SINCE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void logBuildRefused(EntityMaid maid, String reason) {
        try {
            long now = maid.level().getGameTime();
            Long last = BUILD_REFUSE_SINCE.get(maid.getUUID());
            if (last != null && now - last < 100L) { // 5 秒
                return;
            }
            BUILD_REFUSE_SINCE.put(maid.getUUID(), now);
            com.maidsmart.tool.PromaidLog.log("自保搭高",
                    com.maidsmart.tool.PromaidLog.nameOf(maid) + " 这次没搭成：" + reason);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /**
     * 战斗方块到期销毁（ProMaidExtension 每 tick 调；60 秒）。
     * 早期内部四十二：改走 PlacedBlockTracker（绑定搭建者/魂符暂停）。
     */
    public static void expireCombatPlaced(net.minecraft.server.MinecraftServer server, long gameTime) {
        COMBAT_TRACKER.expirePlaced(server, gameTime,
                pos -> anyMaidStanding(server, pos));
    }

    /** 任意维度的存活女仆站在该位置（跨维度判定；早期内部四十二） */
    private static boolean anyMaidStanding(net.minecraft.server.MinecraftServer server, BlockPos pos) {
        for (ServerLevel lvl : server.getAllLevels()) {
            if (PlacedBlockTracker.anyMaidStanding(lvl, pos, m -> true)) {
                return true;
            }
        }
        return false;
    }

    /** 服务器停止清场（残留战斗方块立即回收）
     *  早期内部四十二：改走 PlacedBlockTracker.clearAll */
    public static void clearCombatPlaced(net.minecraft.server.MinecraftServer server) {
        COMBAT_TRACKER.clearAll(server);
    }

    /** 销毁一个战斗方块：早期内部四十二后由 PlacedBlockTracker 内部处理（无调用者保留） */
    @SuppressWarnings("unused")
    private static void destroyCombatMarked(ServerLevel level, BlockPos pos, String blockId) {
        var state = level.getBlockState(pos);
        if (state.isAir()) {
            return;
        }
        net.minecraft.resources.ResourceLocation cur = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (!blockId.isEmpty() && cur != null && !blockId.equals(cur.toString())) {
            return; // 玩家已替换，尊重改动
        }
        level.levelEvent(2001, pos, net.minecraft.world.level.block.Block.getId(state));
        if (com.maidsmart.config.MaidSmartConfig.BRIDGE_RECLAIM_TO_MAID.get()) {
            java.util.List<net.minecraft.world.item.ItemStack> drops =
                    net.minecraft.world.level.block.Block.getDrops(state, level, pos, null);
            EntityMaid nearest = com.maidsmart.task.BridgeUpBehavior.findNearestMaidPublic(level, pos);
            boolean handed = false;
            if (nearest != null && !drops.isEmpty()) {
                try {
                    net.neoforged.neoforge.items.wrapper.CombinedInvWrapper inv = nearest.getAvailableInv(true);
                    for (net.minecraft.world.item.ItemStack stack : drops) {
                        if (stack.isEmpty()) {
                            continue;
                        }
                        net.minecraft.world.item.ItemStack remain = net.neoforged.neoforge.items.ItemHandlerHelper
                                .insertItemStacked(inv, stack, false);
                        if (!remain.isEmpty()) {
                            net.minecraft.world.level.block.Block.popResource(level, pos, remain);
                        }
                    }
                    handed = true;
                } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
                }
            }
            if (!handed && !drops.isEmpty()) {
                for (net.minecraft.world.item.ItemStack stack : drops) {
                    net.minecraft.world.level.block.Block.popResource(level, pos, stack);
                }
            }
        } else {
            net.minecraft.world.level.block.Block.dropResources(state, level, pos, level.getBlockEntity(pos));
        }
        level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
    }

    /**
     * 早期内部：最近攻击者记录（女仆 UUID → 攻击者）。
     *
     * 背景：findThreat 原版只认"当前攻击目标 + 原版 Monster 类"——其他 mod 的
     * 敌对生物若不继承 Monster（自定义基类），或中立生物反咬/PVP，女仆被打
     * 也检测不到威胁，自保不触发。这里用 LivingIncomingDamageEvent 记录 5 秒内的攻击者，
     * 无论什么类都算威胁（配合原版视野/距离判定）。
     */
    private record AttackerRecord(int entityId, long gameTick,
                                  net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim) {
    }

    private static final java.util.Map<java.util.UUID, AttackerRecord> LAST_ATTACKERS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /* ===================== 早期内部六百四十七：窒息伤害台账 ===================== */

    /**
     * 「我卡住了，快喘不过气了！」的播报台账——累计【真的吃到的窒息次数】。
     * 用户口径（早期内部六百四十七
     * 且形状够实）就播报——她挤过窄缝、被自己/别人放的方块顶一下、上下坡抬头都能
     * 瞬时命中这个几何条件，**一点血都没掉也照样喊"喘不过气"**；再叠加"每次自保
     * 会话进场都会重置播报标记"（{@code sessionEnter} 里 {@code announcedEnv=false}），
     * 就成了"老不停说自己窒息了"。 现在改成：**先记账、再开口**——只有 {@code in_wall}（原版窒息伤害，见 {@code data/minecraft/damage_type/in_wall.json}，1.20.1 与 1.21.1 都是 {@code "message_id": "inWall"}）命中次数达到门槛（默认 4 次）才播报。原版活体是"每 tick 卡在 可窒息方块里吃 1 点"（{@code LivingEntity.baseTick} 实证），所以真被闷住时很快就能到门槛；反过来，几何命中但没掉血就一个字都不说。 <p>【早期内部七百九十九·issue #30 五修：账本改成"滚动窗口 + 记账里带'喊过没有'”】 <ol> <li><b>累计不随时间回落</b>：窗口内的"新账"是 `旧账 + 本次伤害`，只要她一直卡着， 总量就单调往上涨（2937 点）；</li> <li><b>"喊过没有"是会话字段</b>（{@code announcedSuffocate}），会被 {@code sessionEnter} 清成 false，而判据读的是静态台账 → 自保会话每重进一次就能再喊一次。</li> </ol> 现在：①账本按**滑动窗口**算——只把"窗口内"那些伤害点加起来（每个伤害点带自己的 tick， 旧的自动过期），于是"一直卡着"的读数稳定在窗口内的真实累计，而不是无限增长； ②"喊过没有"（{@code announced}）存进记账本身，复位条件只有一个——**窗口内一点伤害都没有了** （真的不卡了），会话怎么重进都不影响。
     */
    private static final java.util.Map<java.util.UUID, SuffocateLedger> SUFFOCATE_DAMAGE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 台账窗口（tick，5 秒）——超过这么久没有新的窒息伤害就当清零 */
    private static final long SUFFOCATE_WINDOW_TICKS = 100L;

    /** 诊断日志限频（tick，30 秒/女仆） */
    private static final long SUFFOCATE_DIAG_INTERVAL = 600L;

    /**
     * 单只女仆的窒息记账（R1149：由"伤害点数"改为"命中次数"）。
     *
     * <p>{@code hits} = 窗口内每次 in_wall 的计数（tick → 该 tick 的次数）；累计即"窗口内吃了几次"，
     * 旧点按 {@link #SUFFOCATE_WINDOW_TICKS} 过期。{@code announced} = 这一阵是否已经喊过，
     * 只在窗口内计数全部过期（她真的不卡了）时复位。
     */
    private static final class SuffocateLedger {
        final java.util.TreeMap<Long, Integer> hits = new java.util.TreeMap<>();
        boolean announced = false;

        /** 丢掉窗口外的点，返回窗口内的命中次数 */
        int countSince(long now) {
            hits.headMap(now - SUFFOCATE_WINDOW_TICKS, false).clear();
            int n = 0;
            for (int v : hits.values()) {
                n += v;
            }
            return n;
        }

        boolean empty() {
            return hits.isEmpty();
        }
    }

    private static final java.util.Map<java.util.UUID, Long> SUFFOCATE_DIAG_SINCE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 早期内部一千〇八：横移脱出日志节流（每女仆 5 秒一条） */
    private static final java.util.Map<java.util.UUID, Long> SHIFT_LOG_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 原版 in_wall 的 message_id（跨版本一致）；顺手兼容 snake_case 写法 */
    private static boolean isSuffocateMsgId(String msgId) {
        return msgId != null && "inwall".equals(
                msgId.toLowerCase(java.util.Locale.ROOT).replace("_", ""));
    }

    /** 最近 5 秒内吃到的窒息次数（滚动窗口；没吃过 / 全部过期 → 0） */
    private static int recentSuffocateHits(EntityMaid maid) {
        SuffocateLedger led = SUFFOCATE_DAMAGE.get(maid.getUUID());
        if (led == null) {
            return 0;
        }
        int n = led.countSince(maid.level().getGameTime());
        if (led.empty()) {
            SUFFOCATE_DAMAGE.remove(maid.getUUID());
            return 0;
        }
        return n;
    }

    /** 诊断日志限频（30 秒/女仆）——返回 true = 这一轮该落日志 */
    private static boolean suffocateDiagDue(EntityMaid maid, long now) {
        Long last = SUFFOCATE_DIAG_SINCE.get(maid.getUUID());
        if (last != null && now - last < SUFFOCATE_DIAG_INTERVAL) {
            return false;
        }
        SUFFOCATE_DIAG_SINCE.put(maid.getUUID(), now);
        return true;
    }

    /** 早期内部：女仆被攻击 → 记录攻击者（5 秒内视为威胁）。主人误伤不记。 */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onMaidHurt(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof EntityMaid maid)) {
            return;
        }
        // 早期内部：坐下时受伤 → 立刻站起来（任何来源：怪物/环境/玩家）。
        // 站起来后自然脱离"坐下锁移动"判定——锁只作用于安然坐着时，受伤起身
        // 即恢复战术/自保/逃生的完整移动能力；环境伤害（岩浆每秒 4 血）也走
        // LivingIncomingDamageEvent，坐着被烫会立即起身逃生
        if (maid.isMaidInSittingPose()) {
            maid.setInSittingPose(false);
        }
        // 早期内部三百九十八【伤害类型日志】：latest.log 搜 [maidhurt] —— 记录
        // 伤害类型（msgId）/来源实体/伤害量/位置，确定"摔下来所受伤害类型"
        //（fall=摔落、inFire/onFire/lava=燃烧、arrow=箭、explosion=爆炸、
        //  mob/player=攻击）与坠落轨迹日志（[snipe] 轨迹）对照。
        try {
            net.minecraft.world.damagesource.DamageSource src0 = event.getSource();
            if (src0 != null) {
                String type = src0.getMsgId();
                String extra = "";
                try {
                    if (src0.scalesWithDifficulty()) {
                        extra = " [弹射物]";
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
                }
                net.minecraft.world.entity.Entity srcEnt = src0.getDirectEntity();
                String srcName = srcEnt == null ? "无来源实体"
                        : (srcEnt.getDisplayName() != null && !srcEnt.getDisplayName().getString().isEmpty()
                                ? srcEnt.getDisplayName().getString()
                                : srcEnt.getClass().getSimpleName());
                com.mojang.logging.LogUtils.getLogger().info(String.format(
                        "[maidhurt] %s: 类型=%s%s 来源=%s 伤害=%.1f 位置=(%.1f,%.1f,%.1f) y=%d",
                        maid.getDisplayName() != null && !maid.getDisplayName().getString().isEmpty()
                                ? maid.getDisplayName().getString() : maid.getUUID().toString(),
                        type, extra, srcName,
                        event.getAmount(),
                        maid.getX(), maid.getY(), maid.getZ(),
                        maid.blockPosition().getY()));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        // 早期内部六百四十七：窒息伤害入账（「我卡住了，快喘不过气了！」的播报门槛，
        // 见 SUFFOCATE_DAMAGE 的注释）——只记真的走伤害结算的 in_wall，不记几何判定
        // 早期内部七百九十九：改为**滚动窗口记账**（每个伤害点带自己的 tick，旧点过期）
        try {
            net.minecraft.world.damagesource.DamageSource srcS = event.getSource();
            if (srcS != null && isSuffocateMsgId(srcS.getMsgId())) {
                long nowS = maid.level().getGameTime();
                java.util.UUID idS = maid.getUUID();
                SuffocateLedger led = SUFFOCATE_DAMAGE.computeIfAbsent(idS, k -> new SuffocateLedger());
                led.countSince(nowS); // 先清掉窗口外的旧点（同一 tick 多次结算也安全）
                // 同一 tick 可能有多笔 in_wall 结算 → 累加次数（R1149：按次数，不按伤害点数）
                led.hits.merge(nowS, 1, Integer::sum);
                if (SUFFOCATE_DAMAGE.size() > 256) {
                    SUFFOCATE_DAMAGE.entrySet().removeIf(e -> {
                        e.getValue().countSince(nowS);
                        return e.getValue().empty();
                    });
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        net.minecraft.world.damagesource.DamageSource src = event.getSource();
        if (src == null || !(src.getEntity() instanceof LivingEntity attacker)) {
            return; // 自然伤害/无来源伤害不记（走环境逃生分支）
        }
        if (attacker == maid) {
            return; // 反伤/自伤不算
        }
        LivingEntity owner = maid.getOwner();
        if (owner != null && owner == attacker) {
            return; // 主人误伤不记（防"主人挥剑女仆逃跑 5 秒"）
        }
        long now = maid.level().getGameTime();
        LAST_ATTACKERS.put(maid.getUUID(),
                new AttackerRecord(attacker.getId(), now, maid.level().dimension()));
        // 顺手清理过期（超 256 条才清，成本可忽略）
        if (LAST_ATTACKERS.size() > 256) {
            LAST_ATTACKERS.entrySet().removeIf(e -> e.getValue().gameTick() < now - 1200L);
        }
    }

    /** 早期内部：公开查询 5 秒内最近攻击过女仆的存活生物（smart_attack 工具用） */
    public static LivingEntity recentAttacker(EntityMaid maid) {
        AttackerRecord rec = LAST_ATTACKERS.get(maid.getUUID());
        if (rec == null) {
            return null;
        }
        long now = maid.level().getGameTime();
        if (now - rec.gameTick() >= 100L || !rec.dim().equals(maid.level().dimension())) {
            return null;
        }
        net.minecraft.world.entity.Entity e = ((ServerLevel) maid.level()).getEntity(rec.entityId());
        if (e instanceof LivingEntity lv && lv.isAlive()) {
            return lv;
        }
        return null;
    }

    /** 早期内部：以下自保数值全部从配置面板读取（combat 段，玩家可调） */
    private static float safeReturnRatio() {
        return (float) (double) com.maidsmart.config.MaidSmartConfig.COMBAT_SAFE_RETURN_RATIO.get();
    }

    /** 近距离判定（持续这个距离内视为"被近身难以逃脱"） */
    private static double closeDistance() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_CLOSE_DISTANCE.get();
    }

    /** 早期内部：搭高上限（至多向上搭多少个方块，不再按近战/远程划分） */
    private static int pillarMax() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_PILLAR_MAX.get();
    }

    private static int healCooldown() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_HEAL_COOLDOWN.get();
    }

    /**
     * 搭方块节奏（早期内部：原"近战 4 tick / 远程 3 tick"面板项已删除，统一 4 tick
     * ≈ 0.2 秒/块——太快实体来不及被顶起会窒息；配合 buildUp 的实际头顶空气检查，
     * 彻底防窒息）
     */
    private static int buildCooldown() {
        return 4;
    }

    /** 威胁扫描间隔（tick）：AABB 查询有成本 */
    private static int threatScanInterval() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_THREAT_SCAN.get();
    }

    private static float fleeSpeed() {
        return (float) (double) com.maidsmart.config.MaidSmartConfig.COMBAT_FLEE_SPEED.get();
    }

    /** 卡住判定：窗口内位移低于阈值视为卡住（借鉴 numen UnstuckDetector） */
    private static int stuckWindow() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_STUCK_WINDOW.get();
    }

    private static double stuckThreshold() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_STUCK_THRESHOLD.get();
    }

    /** 威胁消失超过该时长 → 传送回主人身边 */
    private static int threatGoneExit() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_THREAT_GONE_EXIT.get();
    }
    /** 早期内部：末影珍珠逃生阈值（早期内部：血 <30% 且威胁 <8 格——放宽触发，
     *  珍珠是真正脱身手段，优先级高于搭高/进食，避免"一直搭方块吃东西却脱不了身"）
     *  早期内部f：数值改从配置面板读取（combat 段，玩家可调） */
    private static float pearlThreshold() {
        return (float) (double) com.maidsmart.config.MaidSmartConfig.COMBAT_PEARL_RATIO.get();
    }

    private static double pearlThreatDist() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_PEARL_DIST.get();
    }

    /** 早期内部：珍珠逃生冷却（早期内部f：默认 100 tick = 5 秒，从配置面板读取） */
    private static int pearlCooldown() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_PEARL_COOLDOWN.get();
    }
    /** 早期内部：传送回家冷却（默认 1200 tick = 60 秒，防"传回家又被打→又传"循环） */
    private static int teleportCooldown() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_TELEPORT_COOLDOWN.get();
    }
    /** 早期内部：传送安全判定半径（自己/主人身边此半径内无可见怪物才传；默认 4，原写死 6） */
    private static double teleportSafeRadius() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_TELEPORT_SAFE_RADIUS.get();
    }

    /** 早期内部：瞬间类自救动作间隔（蜂蜜/金苹果短 CD，默认 40 tick = 2 秒）——
     *  早期内部g7：持续型药水不再用它（按药水种类记 CD = 药水时长） */
    private static int potionCooldown() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_POTION_COOLDOWN.get();
    }

    /** 早期内部：头顶警示粒子间隔（默认 60 tick = 3 秒） */
    private static int alertCooldown() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_ALERT_COOLDOWN.get();
    }

    /** 早期内部：策略播报间隔（默认 200 tick = 10 秒，防刷屏） */
    private static int announceCooldown() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_ANNOUNCE_COOLDOWN.get();
    }
    /** 早期内部：危险方块（逃跑/落点避让）
     *  早期内部八百二十一：补 soul_campfire——灵魂营火与营火同款（每 tick 直接
     *  火焰伤害、不点燃她），内部硬表原来只有普通营火，落点/逃生目标筛选会把灵魂营火
     *  当"安全格"。 */
    private static final String[] DANGER_BLOCKS = {
            "minecraft:lava", "minecraft:fire", "minecraft:magma_block",
            "minecraft:cactus", "minecraft:sweet_berry_bush",
            "minecraft:campfire", "minecraft:soul_campfire"
    };

    /** 治疗食物（早期内部：金苹果/附魔金苹果已移出——不作为常规食物吃，
     *  走 useGoldenApple 即时增益道具路径，与药水同级） */
    private static final String[] HEAL_FOODS = {
            "minecraft:cooked_beef", "minecraft:cooked_porkchop", "minecraft:cooked_chicken",
            "minecraft:cooked_mutton", "minecraft:cooked_rabbit", "minecraft:cooked_cod",
            "minecraft:cooked_salmon", "minecraft:bread", "minecraft:apple"
    };

    // 早期内部：搭方块不再限白名单——takeBuildBlock 动态取"背包里数量最多的安全实心方块"
    //（任何 BlockItem + 完整碰撞形状 + 非下落/非 TNT/非伤害方块），旧 BUILD_BLOCKS 已删除

    private int healCooldown = 0;
    private int buildCooldown = 0;
    private int scanCooldown = 0;
    /** 缓存的威胁实体（每 THREAT_SCAN_INTERVAL tick 刷新一次） */
    private LivingEntity cachedThreat = null;
    /** 卡住检测（借鉴 numen UnstuckDetector）：连续 STUCK_WINDOW tick 位移 < 阈值 */
    private double lastStuckX = 0;
    private double lastStuckZ = 0;
    private int stuckTicks = 0;
    /** 威胁已消失的连续 tick 数（早期内部；早期内部 退出机制改为血≥70%/传送成功，此字段已弃用） */
    private int threatGoneTicks = 0;
    /** 早期内部：连续近身 tick 数（被近身难以逃脱 → 搭高） */
    private int closeTicks = 0;
    /** 早期内部：垫高起始地面 y（用于计算当前垫高高度） */
    private int pillarBaseY = -1;
    /** 早期内部八百二十：搭高时记住的**敌方 Y**（Integer.MIN_VALUE = 无记忆）。
     *  findThreat 按三维距离 &lt; threatDistance 判威胁，她垫高超过该距离后威胁会
     *  "消失"；用开搭时记住的敌方高度继续算目标高度，才能一直爬到"高于敌人 30 格"。 */
    private int pillarThreatY = Integer.MIN_VALUE;
    /** 早期内部一千〇二十七：受伤后的威胁记忆——被监守者声波这类**远程攻击**打中时，
     *  三维距离可能已经超过威胁扫描圈，findThreat 会判"无威胁"；但只要还在挨打，
     *  搭高就必须继续。这个计数按 tick 衰减（200 = 10 秒），期间用最后攻击者的
     *  高度继续算搭高目标，并允许重启已经中断的强制搭高。 */
    private int hurtMemoryTicks = 0;
    /** 强制搭高的连续放块失败计数：放块失败往往只是"还在被顶起/头顶一时被堵"，
     *  不该一次失败就退出；只有真的没方块或连续失败太久才结束。 */
    private int pillarFailTicks = 0;
    /** 早期内部：珍珠逃生冷却计数 */
    private int pearlCooldown = 0;
    /** 早期内部：上次传送时间（游戏 tick，冷却防循环） */
    private long lastTeleportTime = -1200;
    /** 早期内部三百六十二：上次【成功】传送时间——成功后走完整冷却（teleportCooldown，
     *  默认 600=30 秒），一场遭遇战最多被接走一次；失败重试仍固定 5 秒实时性 */
    private long lastTeleportSuccessTime = -100000;
    /** 早期内部三百六十三：完全安全计时——无威胁且无环境危险（累计），
     *  持续 threatGoneExit（默认 20 秒）即解除自保（无论血量——安全这么久
     *  危机就算结束，带伤回归工作/支援，再被打回触发线会重新进入） */
    private int noThreatTicks = 0;
    /** 早期内部三百六十四：塔顶无回血资源围困计时——已到安全高度、威胁扎营、
     *  包里无任何回血资源（累计 10 秒 → 下塔再战，不再接回家） */
    private int heallessSiegeTicks = 0;
    /** 早期内部五百五十一：本场自保的决策快照是否已记录（首 tick 锁定威胁时写一次） */
    private boolean loggedDecision = false;
    /** 早期内部三百六十五：塔顶无回血资源围困播报（每场一次；三百七十三改为
     *  撤到主人身边——下塔拆方块机制已删除） */
    private boolean announcedDescend = false;
    /** 早期内部三百七十【钉柱】：垫高期间的柱心坐标——垫方块靠"脚下放块把人
     *  顶起"，女仆框架 攻击寻路/击退会让人每 tick 横向漂移、顶起瞬间被横向弹出
     *  半柱（"垫两块就摔下来反复循环"的根因）。velocity 锁不够（寻路下一
     *  tick 又走），必须直接把人钉回柱心。 */
    private double pillarLockX = 0;
    private double pillarLockZ = 0;
    private boolean pillarLocked = false;
    /** 早期内部三百七十二【搭路 walkOn 同款】：垫块后的"站上去"推送状态——
     *  持续给垂直速度直到站上目标格（12 tick 超时），站稳才垫下一块 */
    private int walkOnTicks = 0;
    private double walkOnY = 0;
    /** 早期内部："我回到主人身边了"播报限频（60 秒）——传送冷却 5 秒时反复连传
     *  连喊（实测 02:07-02:11 每 5~25 秒喊一次），播报单独冷却避免刷屏 */
    private long lastHomeAnnounceTick = -1200;
    /** 早期内部：绕路尝试计数（卡住先绕路，绕不开再搭高） */
    private int detourTicks = 0;
    /** 早期内部：药水尝试间隔 */
    /** 早期内部g7【按药水种类记 CD】：key = 药水注册名（minecraft:long_swiftness
     *  等，经 {@link #potionKey} 归一——long_/strong_ 前缀与形态不计）或固定名
     *  （honey/milk）。同种药水 CD = 该药水最长效果时长，CD 内【同种不再喝、
     *  其他种照喝】；瞬间治疗短 CD（40 tick）可连喝。
     *  旧版单一 potionCooldown：喝一种药水后所有药水都不能喝（浪费）
     *  （早期内部六百一十九的 javap/grep 实证），着火连吃那是这么来的。金苹果现在不在
     *  这张表里：它走 {@link #goldenAppleReady} / {@link #markGoldenAppleUsed} 的 持久化冷却（吃它和着火吃它两条路共用一条门）。为什么不并回来：本表是 **实例字段**，而脑重建（切任务/排班切段/战斗参战）会连冷却一起丢掉， 偏偏"她正烧着"就是切任务的时刻（详见 GOLDEN_APPLE_CD_TAG 的注释）。 */
    private final java.util.Map<String, Long> potionCds = new java.util.HashMap<>();
    /** 【R1251】常驻增益药水扫描节流（每 20 tick 查一次附近威胁） */
    private int combatBuffScanCd = 0;

    private boolean potionReady(String key, long now) {
        Long t2 = this.potionCds.get(key);
        if (t2 == null) {
            return true;
        }
        if (now < t2) {
            return false;
        }
        this.potionCds.remove(key); // 过期条目懒清理，防 Map 膨胀
        return true;
    }

    private void markPotionUsed(String key, long now, int cd) {
        this.potionCds.put(key, now + Math.max(40, cd));
    }

    /* ==================== 金苹果自己的冷却（早期内部六百一十九） ==================== */

    /**
     * ── 反馈原文（GitHub issue #17）──
     * "女仆一旦着火，背包里的金苹果会在几秒内被全部吃完（一整组、几十个，瞬间清空）……
     *  定位：是 {@code eatGoldenAppleForFire()} 的冷却检查失效。"
     */
    private static final String GOLDEN_APPLE_CD_TAG = "maid_smart_golden_apple_cd";

    /** 金苹果现在能不能吃（冷却没过 = 不能） */
    private static boolean goldenAppleReady(EntityMaid maid) {
        try {
            long now = maid.level().getGameTime();
            return maid.getPersistentData().getLong(GOLDEN_APPLE_CD_TAG) <= now;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return true;
        }
    }

    /** 吃下一个金苹果：记一笔"到某某 tick 之前都不许再吃"（CD = 它自己给的效果时长） */
    private static void markGoldenAppleUsed(EntityMaid maid, boolean enchanted) {
        try {
            long now = maid.level().getGameTime();
            maid.getPersistentData().putLong(GOLDEN_APPLE_CD_TAG, now + (enchanted ? 6000L : 2400L));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /**
     * 金苹果冷却还剩多少 tick（0 = 没在冷却：没吃过或已过期）。
     *
     * 只给诊断用（{@code /maid_smart combat check} 把这一行打进日志，test_apple619.py
     * 在"点着烧一段"之后断言它 &gt; 0——修好前这个键根本不存在，永远是 0）。
     */
    public static long goldenAppleCdTicksLeft(EntityMaid maid) {
        try {
            long until = maid.getPersistentData().getLong(GOLDEN_APPLE_CD_TAG);
            return Math.max(0L, until - maid.level().getGameTime());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return 0L;
        }
    }

    /** 药水【效果种类】key（如 minecraft:swiftness）——"同一种药水" CD 的 key。
     *  早期内部g9：long_/strong_ 前缀与形态（饮用/喷溅/滞留）不计——同效果不同
     *  变体视为同种（否则普通/延长/喷溅/滞留抗火各是一个 key，跳岩浆会把每种
     *  变体各投/喝一瓶，实测"多扔了不少药水"） */
    private static String potionKey(ItemStack stack) {
        try {
            net.minecraft.world.item.alchemy.Potion potion =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (potion == null) {
                return effectKeyFallback(stack);
            }
            net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.POTION.getKey(potion);
            if (key == null) {
                return effectKeyFallback(stack);
            }
            String id = key.toString(); // minecraft:long_swiftness
            int dot = id.indexOf(':');
            String ns = dot >= 0 ? id.substring(0, dot + 1) : "minecraft:";
            String base = dot >= 0 ? id.substring(dot + 1) : id;
            if (base.startsWith("long_")) {
                base = base.substring(5);
            }
            if (base.startsWith("strong_")) {
                base = base.substring(7);
            }
            return ns + base; // minecraft:swiftness
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return effectKeyFallback(stack);
        }
    }

    /** 【R1254】没有 Potion 对象/注册名时的兜底键：按效果集合造键。
     *  以前一律 "unknown"，所有这类药水共用一条 CD——喝过一瓶，其余全被挡。 */
    private static String effectKeyFallback(ItemStack stack) {
        java.util.List<String> fx = new java.util.ArrayList<>();
        for (net.minecraft.world.effect.MobEffectInstance e : potionEffectsOf(stack)) {
            net.minecraft.resources.ResourceLocation id =
                    net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getKey(e.getEffect().value());
            fx.add((id == null ? "?" : id.toString()) + "#" + e.getAmplifier());
        }
        java.util.Collections.sort(fx);
        return "fx:" + String.join(";", fx);
    }


    /** 早期内部：头顶警示粒子间隔 */
    private int alertCooldown = 0;
    /** 早期内部：策略播报冷却 */
    private int announceCooldown = 0;
    private boolean announcedNoMaterial = false;
    /** 早期内部：连续被近身计数（≥2 触发"击退+强制搭高"） */
    private int grappleTicks = 0;
    /** 早期内部：强制搭高状态（连续两次被近身后进入，持续往上垫、不逃跑，防自己掉下去） */
    private boolean forcedPillar = false;
    /** 早期内部：搭方块中途的窒息封头尝试预算（每场最多 3 次 = 6 块，防耗尽背包） */
    private int suffocateBudget = 0;
    /** 早期内部：近身回击冷却（tick）——被贴脸时直接挥刀反击，纯逃跑永远脱不了困 */
    private int meleeCooldown = 0;
    /** 早期内部：是否已播报过"情况不妙"（扫到第一个威胁才播报——无威胁的低血
     *  自保 = 安静回血/回家，避免"传送回家→又进场"循环刷矛盾提示） */
    private boolean announcedThreat = false;
    /** 早期内部：本次自保是否已播报过环境提示（岩浆/溺水/卡墙，每场一次） */
    private boolean announcedEnv = false;
    /**
     * <p>【为什么推倒重来】v717 那版把根因写成"被岩浆那枚共用闩（{@code announcedEnv}）挡死"，
     * 那是**推测**——反馈者（#30）从头到尾没提岩浆，他复现的是"垫脚方块把自己卡住、一直吃窒息
     * 伤害"。按代码事实，岩浆在**没泡岩浆**时压根不参与：{@code announcedEnv} 与
     * {@code lavaContext} 在他那种场景下本来就不会置位，所以那个根因站不住。真正的结构性 问题是：这句播报**长在自保会话里**（{@code environmentalEscape} 的第 4 档），于是它同时 受三件与"卡住"无关的事摆布—— <ol> <li>会话得先激活；</li> <li>得走到第 4 档（前面岩浆/着火/溺水任何一档 {@code return} 掉就轮不到它）；</li> <li>会话给了让位窗口（{@code envGiveUpTick}）时那 5 秒整条 {@code environmentalEscape} 都不跑。</li> </ol> 而反馈者要的只是一件事：**真被闷住就说话**。 <p>现在把它提成**常驻轻量检查**（与 {@code tickCureNegativeEffects} 同一层，会话内外都跑）： 只看"最近 5 秒累计吃到的 in_wall 伤害到没到门槛"，与岩浆/会话/让位窗口全部无关。 一阵不卡了（台账清零）就复位，下一回被卡还能再喊——不是"一生一次"。 <p>【早期内部七百九十九·issue #30 五修：这个字段已删除】旧版"喊过没有"是**行为实例字段** （{@code announcedSuffocate}），会被 {@code sessionEnter} 无条件清成 false。可它的判据 （{@code recentSuffocateDamage}）读的是**静态**台账——于是形成这样一条回路：她还卡着 → 台账 99 点 → 自保会话因别的原因重进（危险态起伏 / 大脑重建 / 切任务）→ 标记被清 → 下一拍立刻**再喊一次**。反馈者日志里那串 `99.0 → 107.0 → 113.0 → 2937.0` 的重复播报就是它。 现在"喊过没有"跟着**台账**走（存在 {@link SuffocateLedger#announced} 里），只在台账真的 清零时复位——会话怎么重进都不影响，同一阵被闷住只说一次。
     */
    /** 早期内部：本次自保是否已播报过"包里什么都没有，我没招了！救救我！"
     *  （岩浆/着火链路全失败提示，每场一次） */
    private boolean announcedNoResource = false;
    /** 早期内部：本场自保是否成功用过任一自救资源（垫块/水桶/珍珠/抗火/金苹果/
     *  灭火器）——链路全失败时播报"我没招了"用 */
    private boolean resourceUsed = false;
    /** 早期内部：环境逃生链路（岩浆 300 > 着火 280 > 自保 250）全失败时间戳——
     *  全失败后 5 秒（100 tick）内恢复正常状态、判断丢给其他链路（自保战斗/
     *  传送/战术/任务），5 秒后仍危险再试环境逃生（防永久摆烂） */
    private long envGiveUpTick = -1000;
    /** 早期内部：临时放水位置与放置时刻（击退垫水/岩浆灭火；早期内部 起 3 秒后收回，
     *  水桶不消耗） */
    private net.minecraft.core.BlockPos waterPos = null;
    private long waterPlacedTick = 0;
    /** 早期内部：附近岩浆感知（bug 3）——每 10 tick 扫一次半径 3（含流动岩浆），
     *  提前绕开而非踩进去才反应；cachedFleeSpot = 避让目标（离岩浆 ≥4 格安全点） */
    private int lavaScanCooldown = 0;
    private net.minecraft.core.BlockPos cachedNearLava = null;
    private net.minecraft.core.BlockPos cachedFleeSpot = null;
    /** 早期内部：连续处于岩浆内的 tick 数（tick 每 tick 维护）——"安静走出"
     *  只对浅接触有效，超过 1.5 秒（30 tick，早期内部：原 3 秒实测太长）还在
     *  岩浆里说明走不出去（安全格被岩浆隔断/在对岸），必须转主分支 2（垫方块/
     *  倒水/抗火/珍珠） */
    private int walkOutTimer = 0;
    /** 早期内部：最后泡在岩浆里的游戏 tick——垫高脱离后 30 tick 内仍视为"岩浆
     *  上下文"（卡墙播报保护用：垫高瞬间位移滞后 headInSolid 误报，不该播"卡住"） */
    private long lastInLavaTick = -1000;
    /** 早期内部 临时诊断：Brain 运行行为日志节流（latest.log 搜 "brain-run"） */
    private long diagTick = -1;
    /** 早期内部三百六十三：走位承诺窗口——strafeDisengage 选定的目标点保持
     *  12 tick（0.6 秒），走完这几步再重新评估方向（治每 tick 变向乱跳） */
    private int fleeDirCooldown = 0;
    private double fleeTargetX = 0;
    private double fleeTargetZ = 0;
    /** 早期内部（轻量级自保，落地水格式）：保命会话是否激活（环境危险或低血 <30%
     *  的上升沿进入，血 ≥70% 且环境安全后结束）——会话进出由 tick 维护，
     *  行为本身常驻（canUse 只查开关） */
    private boolean sessionActive = false;
    /** 本场自保是否由低血触发（false = 环境触发）——退出归位传送归「低血·传送」管 */
    private boolean sessionFromLowHp = false;
    /** 火焰瞬时自救重试间隔（tick） */
    private long fireRescueCd = 0L;
    private long lastFireRescueLog = -100000L;
    /** 早期内部：会话退出稳定窗口（tick）——满足退出条件后先观察 20 tick（1 秒），
     *  防 danger 短暂消失（浅岩浆接触/移动卡墙抖动）就退出、下一 tick 又进入的
     *  频繁进出（日志实证 07:22 两次 self preserve start 间隔仅 0.5 秒） */
    private int exitStableTicks = 0;

    /**
     * 早期内部（轻量级自保）：移动接管协调——自保【正在执行移动类保命动作】
     * （濒死垫高/逃跑 或 环境逃生导航）的女仆集合。core 行为并行（Brain 按
     * 优先级逐个运行所有 canUse 的行为），自保 250 先 tick 后战术 230 也会 tick；
     * 若战术此时也控制移动（走位/跳劈），会与自保的垫高/逃跑互相覆盖。战术
     * tick 开头查此集合：自保在保命移动 → 本 tick 让位。瞬时动作（喝药/金苹果/
     * 传送）不进此集合——那些与战斗不冲突。
     */
    private static final java.util.Set<java.util.UUID> MOVING_SURVIVE =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 早期内部八百二十一：站上伤害方块后的「脱离再判定限流」——UUID → 到期 gameTime。
     *  本行为是【单一共享实例】（core 250 注册一个），故按女仆 UUID 记账，不用实例字段。
     *  与 DangerEscapeHandler 同款思路：她可能每 tick 都被伤害刷新 hurtTime，脱离动作后
     *  给一小段窗口让她真的走出去；窗口过后若仍站在伤害方块上（没走出去/又走回来）就再救。
     *  到期即从表中移除，不留账。 */
    private static final java.util.Map<java.util.UUID, Long> DAMAGE_CELL_HOLD =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 早期内部：伤害方块脱离的再次判定间隔（tick）——15 = 0.75 秒，够走一格 */
    private static final long DAMAGE_CELL_RETRY = 15L;

    /** 战术（MaidCombatTacticsBehavior）协调用：女仆是否正在自保的移动保命动作中 */
    public static boolean isMovingToSurvive(EntityMaid maid) {
        return MOVING_SURVIVE.contains(maid.getUUID());
    }

    public SelfPreservationBehavior() {
        super(java.util.Collections.emptyMap());
    }

    private static float hpRatio(EntityMaid maid) {
        return maid.getHealth() / Math.max(1.0f, maid.getMaxHealth());
    }

    /* ---------------- 自保分闸（环境 / 低血 / 各动作） ---------------- */

    /** 环境自保总闸（TOML 键 selfPreserve，兼容旧配置） */
    private static boolean envEnabled() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE.get();
    }

    /** 低血自保总闸（默认关） */
    private static boolean lowHpEnabled() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_LOW_HP.get();
    }

    private static boolean envLava() {
        return envEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_ENV_LAVA.get();
    }

    private static boolean envFireRescue() {
        return envEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_ENV_FIRE_RESCUE.get();
    }

    private static boolean envFirePanic() {
        return envEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_ENV_FIRE_PANIC.get();
    }

    private static boolean envDrown() {
        return envEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_ENV_DROWN.get();
    }

    private static boolean envSuffocate() {
        return envEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_ENV_SUFFOCATE.get();
    }

    private static boolean envDamageCellEnabled() {
        return envEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_ENV_DAMAGE_CELL.get();
    }

    private static boolean lowHpHeal() {
        return lowHpEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_LOW_HP_HEAL.get();
    }

    private static boolean lowHpPillar() {
        return lowHpEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_LOW_HP_PILLAR.get();
    }

    private static boolean lowHpFlee() {
        return lowHpEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_LOW_HP_FLEE.get();
    }

    private static boolean lowHpTeleport() {
        return lowHpEnabled() && com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_LOW_HP_TELEPORT.get();
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        // 早期内部（轻量级自保，落地水格式）：常驻检查器——canUse 只查开关，
        // 是否真正需要保命由 tick 每 tick 内部判定（环境危险/低血），
        // 不需要时零干预（不占用任何行为、不干扰战斗/任务/战术）
        // 早期内部：飞行作战的豁免【不放在这里】——canUse 返回 false 会让行为根本不
        // 启动（setTask→refreshBrain 后新实例永不 tick），那样 tick 里的
        // PRESERVE_TAG 残留清理就永远跑不到。豁免统一放 tick（行为常驻、每 tick
        // 都能清理）。
        return envEnabled() || lowHpEnabled();
    }

    /** 早期内部：致命环境危险（岩浆）——任何血量立即逃生
     *  早期内部：抗火豁免——喝了抗火药水后泡岩浆不掉血也不点燃，不算致命；
     *  （"身上有抗火效果还是惊慌失措逃跑"的根因：岩浆分支不受豁免）
     *  早期内部一百五十三：女仆框架 火焰保护饰品同豁免——饰品在受伤时给抗火+灭火剂，
     *  泡岩浆不该惊慌 */
    private boolean envDangerCritical(EntityMaid maid) {
        return envLava() && maid.isInLava() && !fireProof(maid); // 岩浆开关 + isInLava 且无抗火且无火焰保护饰品
    }

    /** 早期内部：软环境危险（着火 / 溺水 / 卡墙窒息）——85% 血量以下才逃。
     *  身体中心判定在狭窄地下地形被尸壳推挤/半身卡进方块时误报，导致高血量
     * （95%）也反复触发自保（日志 "self preserve start hp=95%" 刷屏、搭方块
     *  刚放 1-2 块就被打断的根因之一）。
     *  true）也不掉血，不该再惊慌失措/疯狂逃窜（实测："服用抗火药水后
     *  仍然处于惊慌失措状态"）；等火自然灭即可。
     *  自己免疫对应伤害（火焰=受伤给抗火+灭火剂；溺水=空气自动补满），
     *  佩戴时对应情境不再算软危险。 */
    private boolean envDangerSoft(EntityMaid maid) {
        boolean drownProtected = com.maidsmart.config.MaidSmartConfig.COMBAT_DROWN_PROTECT_BAUBLE.get()
                && hasDrownProtectBauble(maid);
        // 着火默认只走「瞬时自救」，不进入自保会话；只有「火焰惊慌」打开才把着火算作环境危险。
        return (envFirePanic() && maid.isOnFire() && !fireProof(maid))
                || (envDrown() && maid.isInWater() && maid.getAirSupply() < 60 && !drownProtected)
                || (envSuffocate() && this.headInSolid(maid))
                || (envDamageCellEnabled() && this.envDamageCell(maid));
    }

    /** 早期内部八百二十一：她是否【正站在伤害方块上】——配置危险表里、且不属于
     *  「小接触伤害」家族的那一类。
     *  <p>【为什么单开一项】营火/灵魂营火每 tick、岩浆块每次踩踏都直接造成伤害，但
     *  【都不会点燃她】——{@code isOnFire()} 恒为 false，所以既进不了上面的「着火」项，
     *  也不是岩浆（{@code envDangerCritical} 不认）。旧版这种格子她只会站着持续掉血、
     *  不主动跑开（"站在营火上反应迟钝"的根因）。这里按【配置危险表】判站立格/脚下一格，
     *  凡是表里、又不是仙人掌/甜浆果丛/石笋/凋零玫瑰这类「接触一下、走位即脱开」的小伤害，
     *  一律算软危险——所以以后往表里新增任何「踩上去掉血」的方块都自动被兜住（通用）。 <p>【为什么不误伤小伤害】早期内部 的设计约定：仙人掌/浆果丛这类接触伤害不该触发 整套逃跑流程（她本来就在正常走路时被蹭一下）。{@link #SOFT_CONTACT_DAMAGE} 把 这四类排除在外，行为与旧版一致。 */
    private boolean envDamageCell(EntityMaid maid) {
        // 早期内部九百三十八【抗火 / 火焰保护饰品豁免】：站营火 / 岩浆块上挨的也是**火伤**，抗火效果或
        //   火焰保护饰品在身时她根本不掉血——旧版这一项没跟岩浆 / 着火那两项一样做豁免，于是
        //   "有抗火还惊慌逃跑"。这里补上同一道豁免。
        if (fireImmune(maid)) {
            return false;
        }
        net.minecraft.world.level.Level level = maid.level();
        BlockPos feet = maid.blockPosition();
        return this.damageCellAt(level, feet)
                || this.damageCellAt(level, feet.offset(0, -1, 0));
    }

    private boolean damageCellAt(net.minecraft.world.level.Level level, BlockPos p) {
        net.minecraft.world.level.block.Block b = level.getBlockState(p).getBlock();
        net.minecraft.resources.ResourceLocation key =
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b);
        if (key == null || SOFT_CONTACT_DAMAGE.contains(key.toString())) {
            return false; // 未注册 / 小接触伤害家族 → 不算（见 envDamageCell 注释）
        }
        return com.maidsmart.tool.DangerBlocks.isDanger(b); // 必须仍在【配置危险表】里
    }

    /** 早期内部：走位即可脱开的「小接触伤害」家族——不触发整套逃跑（早期内部 设计约定） */
    private static final java.util.Set<String> SOFT_CONTACT_DAMAGE = java.util.Set.of(
            "minecraft:cactus", "minecraft:sweet_berry_bush",
            "minecraft:pointed_dripstone", "minecraft:wither_rose");

    /**
     * 火焰伤害但不点燃她"的格子，让她【主动走开】；走不出去就瞬移到最近安全格。
     * <p>【为什么需要这条兜底】DangerEscapeHandler（险境脱离）已在每 0.5 秒做同样的
     * 事情，但它①受总开关 dangerEscape 控制、②8 格内找不到安全格就静默放弃、③坐姿/
     * 骑乘/自保中让位。自保这条兜底不依赖那个开关（由 COMBAT_SELF_PRESERVE 控制），
     * 且用半径 8 的寻路点 + 半径 6 的瞬移点两级尝试，能覆盖"四面皆险"的极端场合。
     * <p>【节奏】本行为是单一共享实例，按 UUID 记 {@link #DAMAGE_CELL_HOLD} 限流： 一次脱离动作后给 {@link #DAMAGE_CELL_RETRY} 个 tick 让她真走出去；窗口过后若仍 站在伤害方块上就再救一次。到期即从表中移除，不留账。
     */
    private void escapeDamageCell(EntityMaid maid) {
        java.util.UUID id = maid.getUUID();
        long now = maid.level().getGameTime();
        Long until = DAMAGE_CELL_HOLD.get(id);
        if (until != null && now < until) {
            return; // 刚救过 → 给她走出火面的时间
        }
        // 1) 先试"走开"：寻路到最近的安全可站立点（自身/头顶空气、脚下实心、
        //    不在危险表）——不瞬移，观感自然，也不会与寻路避让打架（避让本就把
        //    危险格判不可通行，这里给的是安全终点）
        BlockPos walk = this.findSafeSpot(maid);
        if (walk != null && maid.getNavigation().moveTo(walk.getX() + 0.5,
                walk.getY(), walk.getZ() + 0.5, 1.0f)) {
            // 走动脱险期间置 MOVING_SURVIVE，让战术 230 这一 tick 别抢移动
            MOVING_SURVIVE.add(id);
            DAMAGE_CELL_HOLD.put(id, now + DAMAGE_CELL_RETRY);
            this.announcedDamageCell(maid);
            return;
        }
        // 2) 走不出去（被围/无合法落点）→ 瞬移到半径 8 的最近安全格，脱离火面
        BlockPos safe = this.findBlockBy(maid, 8, (level, p) -> {
            if (!level.getBlockState(p).isAir() || !level.getBlockState(p.offset(0, 1, 0)).isAir()) {
                return false; // 站立位/头顶必须空气（排除火/岩浆本身，防活埋）
            }
            BlockPos below = p.offset(0, -1, 0);
            BlockState belowSt = level.getBlockState(below);
            if (!belowSt.isRedstoneConductor(level, below) || isLavaBlock(belowSt.getBlock())) {
                return false; // 脚下实心且非岩浆（与 findSafeSpot 同口径）
            }
            return !this.hasDangerAt(level, p);
        });
        if (safe == null) {
            DAMAGE_CELL_HOLD.put(id, now + DAMAGE_CELL_RETRY); // 无处可去 → 冷却后再看
            return;
        }
        maid.teleportTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5);
        maid.fallDistance = 0.0f; // 脱离时不继承摔落距离
        maid.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        if (maid.isOnFire()) {
            maid.clearFire();
        }
        MOVING_SURVIVE.add(id);
        DAMAGE_CELL_HOLD.put(id, now + DAMAGE_CELL_RETRY);
        this.announcedDamageCell(maid);
    }

    /** 早期内部：站上伤害方块的提示（每场自保一次，与 announcedEnv 同款限频；返回是否刚播报） */
    private boolean announcedDamageCell(EntityMaid maid) {
        if (this.announcedEnv) {
            return false;
        }
        this.announcedEnv = true;
        maid.getChatBubbleManager().addTextChatBubble("这里烫！我走开点！");
        return true;
    }

    /** 早期内部：读配置面板（combat 段） */
    private static float enterRatio() {
        return (float) (double) com.maidsmart.config.MaidSmartConfig.COMBAT_ENTER_RATIO.get();
    }

    private static float exitRatio() {
        return (float) (double) com.maidsmart.config.MaidSmartConfig.COMBAT_EXIT_RATIO.get();
    }

    private static int threatDistance() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_THREAT_DISTANCE.get();
    }

    /** 早期内部：搭高安全高度（补完目标，默认 5）——与落地水触发高度配对：
     *  垫到 5 格跳下，fallDistance 到落地水阈值（3.0）时离地还有约 2 格，
     *  稳定触发落地水（水减速怪物的小配合） */
    private static int safePillarHeight() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_PILLAR_SAFE_HEIGHT.get();
    }

    /** 早期内部八百二十：搭高时高于敌方的格数（默认 30）——对策监守者/远程 Boss */
    private static int pillarAboveEnemy() {
        return com.maidsmart.config.MaidSmartConfig.COMBAT_PILLAR_ABOVE_ENEMY.get();
    }

    /**
     * <p>旧口径是固定值 {@link #safePillarHeight}（默认 5 格）——
     * **爬到比敌人高 {@link #pillarAboveEnemy} 格（默认 30）**：
     * <pre>目标 = (敌人 Y + aboveEnemy) - 塔基 Y</pre>
     * <p>三道护栏：
     * <ol>
     *   <li><b>搭高中记住敌方 Y</b>（{@link #pillarThreatY}）：{@code findThreat} 是按 <b>三维距离</b> &lt; {@code threatDistance}（默认 12 格）判威胁的——她一旦垫高到 12 格以上，竖直距离本身就超阈值 → 威胁被判"消失" → 只改目标高度她会停在 12 格。 因此搭高期间用开搭时记住的敌方 Y 继续算目标，直爬到目标高度为止；威胁已散 （无记忆）才回落兜底；</li> <li><b>无威胁 / 无记忆</b> → 回落绝对兜底 {@link #safePillarHeight} （威胁已散时的搭高惯性补完不该为了一个不存在的敌人一路爬上去）；</li> <li><b>封顶</b>：绝不超过 {@link #pillarMax}（默认 30，可调 5~64）——这是玩家 在面板上给的总上限，目标口径改了也不能绕开它。</li> </ol> <p>返回值恒 ≥ 1（至少垫一格，避免威胁恰好与自己同高时算出 0 导致"永不搭高"）。
     */
    private int pillarTargetHeight(EntityMaid maid, LivingEntity threat) {
        int base = Math.max(1, safePillarHeight());
        try {
            int enemyY;
            if (threat != null) {
                enemyY = (int) Math.floor(threat.getY());
                this.pillarThreatY = enemyY; // 见时刷新记忆（敌人也可能移动/上坡）
            } else if (this.pillarThreatY != Integer.MIN_VALUE
                    && (this.pillarBaseY >= 0 || this.hurtMemoryTicks > 0)) {
                enemyY = this.pillarThreatY; // 搭高中威胁因高度差掉出扫描圈 → 用记忆继续爬
            } else {
                return base; // 真无威胁（无记忆）→ 旧口径兜底
            }
            // 【量纲必须与调用方一致】调用方比的是「已爬高度 = 当前Y − 塔基Y」，
            // 所以目标也要以**塔基**为原点：目标高度 = (敌方Y + aboveEnemy) − 塔基Y。
            // 塔基还没定（第一块还没放）→ 用当前 Y 当原点（此时"已爬高度"恒为 0，
            // 任何 ≥1 的目标都会让她先起步）。
            int origin = this.pillarBaseY >= 0 ? this.pillarBaseY : (int) Math.floor(maid.getY());
            int want = enemyY + pillarAboveEnemy() - origin;
            // 至少不低于兜底高度；再按玩家的总上限封顶
            want = Math.max(want, base);
            return Math.max(1, Math.min(want, pillarMax()));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return base; // 判定异常 → 按旧口径安全高度走
        }
    }

    @Override
    protected void start(ServerLevel level, EntityMaid maid, long gameTime) {
        // 早期内部（轻量级自保，落地水格式）：行为常驻（canUse 只查开关），
        // 本方法只在行为生命周期开头执行一次；真正的"会话进场"动作由
        // tick 的 sessionEnter（低血/环境危险的上升沿）执行
    }

    /**
     * 早期内部：会话进场（低血 <30% 或环境危险的上升沿）——重置会话字段 +
     * 清一次残留目标 + 松弓 + 图腾 + 诊断日志。常驻检查器下这就是原"触发自保"
     * 的进场动作（每次真正需要保命时执行一次）。
     */
    private void sessionEnter(EntityMaid maid) {
        this.healCooldown = 0;
        this.buildCooldown = 0;
        this.scanCooldown = 0;
        this.stuckTicks = 0;
        this.cachedThreat = null;
        this.closeTicks = 0;
        this.pillarBaseY = -1;
        this.forcedPillar = false;
        this.pillarThreatY = Integer.MIN_VALUE; // 早期内部八百二十：新会话清敌方高度记忆
        this.hurtMemoryTicks = 0;
        this.pillarFailTicks = 0;
        this.grappleTicks = 0;
        this.suffocateBudget = 3; // 早期内部：每场自保会话 3 次窒息封头尝试
        this.announceCooldown = 0;
        this.meleeCooldown = 0;
        this.announcedThreat = false;
        this.announcedEnv = false;
        // 早期内部：新会话清掉"刚救过伤害方块"的限流账，避免上一场的窗口残留
        DAMAGE_CELL_HOLD.remove(maid.getUUID());
        // 早期内部七百九十九：announcedSuffocate 已移入静态账本（SuffocateLedger.announced），
        // 不再随会话进场复位——否则自保会话每重进一次就会把"我卡住了"再喊一遍。
        this.announcedNoMaterial = false;
        this.announcedNoResource = false;
        this.resourceUsed = false;
        this.envGiveUpTick = -1000;
        this.exitStableTicks = 0;
        this.noThreatTicks = 0;
        this.heallessSiegeTicks = 0;
        this.loggedDecision = false;
        this.announcedDescend = false;
        this.pillarLocked = false;
        this.walkOnTicks = 0;
        this.waterPos = null;
        this.waterPlacedTick = 0;
        this.lavaScanCooldown = 0;
        this.cachedNearLava = null;
        this.cachedFleeSpot = null;
        this.walkOutTimer = 0;
        // 进场清一次残留攻击目标（轻量化后保命期间不再每 tick 清——目标保留，
        // 战术 230 并行战斗，"边打边保命"）
        com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, null);
        maid.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET); // 清 WALK_TARGET 残留
        // 早期内部：强制松开弓/弩/一切使用中的物品（拉弓状态会干扰保命动作）
        maid.stopUsingItem();
        // 早期内部：把背包里的不死图腾放进饰品栏（有空槽才放；配合
        // MaidBaubleTotemMixin 死亡时从饰品栏触发复活）
        this.tryEquipBaubleTotem(maid);
        // 早期内部：触发诊断日志（latest.log 搜 "self preserve start"）
        net.minecraft.world.item.Item handItem = maid.getMainHandItem().getItem();
        String weaponName = handItem == null ? "empty"
                : net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(handItem).toString();
        LOGGER.info("self preserve start: maid={} hp={}% weapon={}",
                maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                String.format("%.0f", this.hpRatio(maid) * 100.0f), weaponName);
    }

    /**
     * 早期内部：自保触发时尝试把不死图腾放入饰品栏（女仆框架 BaubleItemHandler，30 格）。
     * - 饰品栏里已有图腾 → 不动
     * - 有空槽 → 从背包取 1 个图腾放入（setStackInSlot 直写，绕过 bauble 物品校验——
     *   原版图腾不是注册 bauble，insertItem 会拒绝）
     * - 饰品栏满 → 不放（不覆盖已有饰品）
     */
    private void tryEquipBaubleTotem(EntityMaid maid) {
        try {
            com.github.tartaricacid.touhoulittlemaid.inventory.handler.BaubleItemHandler bauble =
                    maid.getMaidBauble();
            for (int i = 0; i < bauble.getSlots(); i++) {
                if (bauble.getStackInSlot(i).is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)) {
                    return; // 已有图腾（TOTEM_OF_UNDYING）
                }
            }
            int empty = -1;
            for (int i = 0; i < bauble.getSlots(); i++) {
                if (bauble.getStackInSlot(i).isEmpty()) {
                    empty = i;
                    break;
                }
            }
            if (empty < 0) {
                return; // 饰品栏满了 → 不放
            }
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (s.isEmpty() || !s.is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)) {
                    continue;
                }
                ItemStack taken = inv.extractItem(i, 1, false);
                if (!taken.isEmpty()) {
                    bauble.setStackInSlot(empty, taken);
                }
                return;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /**
     * 早期内部：近身反击分发——主手是投射武器（弓/弩）→ 贴脸直接放箭；
     * 近战/三叉戟 → 直接挥砍（doHurtTarget，三叉戟戳有 7 点伤害，横扫走 女仆框架 逻辑）。
     * 早期内部：御币（弹幕武器）优先于弓/弩判定——御币是 ProjectileWeaponItem
     * 子类，但攻击方式是射弹幕（DanmakuShoot），不是射箭。
     */
    private boolean counterAttack(EntityMaid maid, LivingEntity threat) {
        if (FriendlyFireGuard.isFriendly(maid, threat)) {
            return false; // 主人/友方不做任何形式的反击（御币弹幕/贴脸射箭/近战）
        }
        // 早期内部五百零五【隔墙挥空】：本方法是自保所有"直接出手"的统一收口
        // （御币弹幕 / 贴脸射箭 / 近战挥砍都从这里走），旧版没有视线判定。
        // 上游 findThreat 查了 hasSight，但"着火兜底"那条走的是
        // findNearestThreatNearby（只判 PerceptionManager.isThreat + 距离，
        // **没有视线**）→ 墙后的怪也能让她隔墙挥刀。放在收口处最省事：
        // 一处判定覆盖全部三个分支与两个调用点。
        // 与 女仆框架 原生近战同口径（它出手前必过 nearestVisibleLivingEntities.contains
        // → Sensing.hasLineOfSight，原版女仆隔墙本来就打不到）。
        if (!hasSight(maid, threat)) {
            return false; // 看不见 → 不出手（不算"反击成功"，调用方不消耗冷却）
        }
        ItemStack main = maid.getMainHandItem();
        if (com.github.tartaricacid.touhoulittlemaid.item.ItemHakureiGohei.isGohei(main)) {
            return this.goheiDanmaku(maid, threat);
        }
        if (main.getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem) {
            return this.shootPointBlank(maid, threat);
        }
        return maid.doHurtTarget(threat);
    }

    /**
     * 一致的射击流程（随机颜色/弹型 + 瞄准射击）。伤害/速度/精度公式照抄
     * TaskDanmakuAttack 字节码实证：
     * - 伤害 = 攻击力属性 × (power+1.2)，power=1.0（满蓄）→ ×2.2
     * - 速度 = 0.3×(power+1)×(1+急速附魔) + clamp(距离/40-0.4, 0, 2.4)（无附魔简化）
     * - 精度 = (1 - clamp(距离/100, 0, 0.8)) / 5（aimedShot 瞄准分支同款）
     * - 无重力弹幕；迟钝/末影人附魔简化不读（贴脸自救，基础伤害已够）
     */
    private boolean goheiDanmaku(EntityMaid maid, LivingEntity threat) {
        try {
            net.minecraft.world.level.Level level = maid.level();
            double dist = maid.distanceTo(threat);
            float atk = 2.0f;
            net.minecraft.world.entity.ai.attributes.AttributeInstance ai =
                    maid.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
            if (ai != null) {
                atk = (float) ai.getBaseValue();
            }
            float damage = atk * 2.2f;
            float velocity = 0.6f + net.minecraft.util.Mth.clamp(
                    (float) (dist / 40.0 - 0.4), 0.0f, 2.4f);
            float inaccuracy = (1.0f - net.minecraft.util.Mth.clamp(
                    (float) (dist / 100.0), 0.0f, 0.8f)) / 5.0f;
            com.github.tartaricacid.touhoulittlemaid.entity.projectile.DanmakuShoot.create()
                    .setWorld(level)
                    .setThrower(maid)
                    .setTarget(threat)
                    .setRandomColor()
                    .setRandomType()
                    .setDamage(damage)
                    .setGravity(0.0f)
                    .setVelocity(velocity)
                    .setHurtEnderman(false)
                    .setInaccuracy(inaccuracy)
                    .setImpedingLevel(0)
                    .aimedShot();
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /**
     * 早期内部：贴脸放箭——原版箭矢实体直射威胁（不模拟拉弓/装填，贴脸自救简化）。
     * 消耗背包 1 根箭（普通/药水/光灵箭均可，ArrowItem 子类都算）；背包没箭则不射
     * （继续逃跑）。箭矢伤害/命中走原版流程（普通箭基础 2 点）。
     */
    private boolean shootPointBlank(EntityMaid maid, LivingEntity threat) {
        try {
            ItemStack arrowStack = this.takeArrow(maid);
            if (arrowStack.isEmpty() || !(arrowStack.getItem() instanceof net.minecraft.world.item.ArrowItem ai)) {
                return false; // 背包没箭 → 不射（继续逃跑）
            }
            net.minecraft.world.level.Level level = maid.level();
            net.minecraft.world.entity.projectile.AbstractArrow arrow = ai.createArrow(level, arrowStack, maid, maid.getMainHandItem());
            arrow.setOwner(maid); // setOwner
            // 瞄准威胁胸口（原版 Mob 射击同款：目标中心 + 高度 30%）
            double dx = threat.getX() - maid.getX();
            double dy = threat.getY() + threat.getBbHeight() * 0.3
                    - (maid.getY() + maid.getBbHeight() * 0.5);
            double dz = threat.getZ() - maid.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            arrow.shoot(dx, dy + dist * 0.08, dz, 1.6f, 1.0f); // shoot（1.6 速，贴脸必中）
            level.addFreshEntity(arrow);
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND, true); // 挥臂
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /** 从背包取 1 根箭（普通/药水/光灵）；没有返回空栈。
     *  早期内部一千〇三【额外容器】：她自己背包没有箭时，请 女仆框架 把 1 支箭从精妙背包/
     *  旅行者背包搬进她自己的背包，再取一遍（先判背包、再判额外容器，与空袭取箭同口径）。 */
    private ItemStack takeArrow(EntityMaid maid) {
        ItemStack own = this.takeArrowOwn(maid);
        if (!own.isEmpty()) {
            return own;
        }
        if (com.maidsmart.tool.MaidExtraContainer.pull(maid,
                s -> !s.isEmpty() && s.getItem() instanceof net.minecraft.world.item.ArrowItem, 1)) {
            return this.takeArrowOwn(maid);
        }
        return ItemStack.EMPTY;
    }

    /** 她自己背包里取 1 根箭——{@link #takeArrow} 的"额外容器搬进来后再扫一遍"复用这一份 */
    private ItemStack takeArrowOwn(EntityMaid maid) {
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack s = inv.getStackInSlot(i);
            if (s.isEmpty() || !(s.getItem() instanceof net.minecraft.world.item.ArrowItem)) {
                continue;
            }
            ItemStack taken = inv.extractItem(i, 1, false);
            if (!taken.isEmpty()) {
                return taken;
            }
        }
        return ItemStack.EMPTY;
    }

    @Override
    protected void tick(ServerLevel level, EntityMaid maid, long gameTime) {
        // 早期内部：临时放水到点回收【必须在会话提前 return 之前】——放水救完人
        // 会话往往立即结束（危险消失），旧位置在会话 return 之后 → 水永远留在
        // 地图上（"放下的水一直不消失"的根因）
        this.tickRecoverWater(maid);
        // 早期内部：飞行作战（近战/远战）下【不触发自保】——
        // 需求："2 种飞行作战状态下不触发自保"。飞行模式自己负责索敌/攻击/换装，
        // 且滑翔方向=视线方向，自保的传送/垫高/放水/逃跑链路会把她从空中拽下来、
        // 打断烟花推进与盘旋（与 AutoCombatSwitch 里"飞行任务自主战斗不介入"同一口径）。
        // 硬闸：不但不进会话，已经在会话里的（切飞行任务前触发的）也立刻安静退出——
        // 否则 PRESERVE_TAG 残留会让排班/参战/搭方块永久让位。放在岩浆扫描之前：
        // 空中不需要岩浆避让，顺带省掉方块扫描。
        // 只拦"自保会话"，不放宽真实伤害：飞行中照样掉血/被击落，只是不再由自保接管。 而本行为整条链路都是为"两条腿站在地上"的她写的（垫高/逃跑/瞬移到主人身边/ setPos 微调 23 处）。乘客的位置由扫帚每 tick 覆写（Entity.rideTick 里 "先 tick 她自己、再 positionRider 按回鞍位"），于是自保把她往东挪、扫帚把她 拉回来，每 tick 重演一次——玩家看到的「乘坐扫帚时反复被拉回」有它一份； 更糟的是 teleportTo(...) 会直接 unRide() 把她从扫帚上踹下来。 判定与飞行那一条同源（MaidBroomKit.isBroomAirborne = 扫帚任务 + 正骑着）。
        boolean airborne = com.maidsmart.combat.MaidFlightKit.isFlightTask(maid)
                || com.maidsmart.combat.MaidBroomKit.isBroomAirborne(maid)
                // 【R1143】长矛空袭不是"飞行任务"（挂在攻击任务下），单独认一次：
                // 否则自保会在她俯冲时接管移动（搭高/逃跑/传送），把空袭整趟拽散。
                || com.maidsmart.combat.SpearAirRaidBehavior.isActive(maid);
        if (airborne) {
            // 无条件清标记：飞行/骑扫帚时 PRESERVE_TAG 永远不该为 true——
            // 既覆盖"刚切进来还带着会话"的上升沿，也覆盖"重载后 sessionActive
            // 归零、标记残留在存档里"的情况（那种情况下方会话外自愈分支跑不到，
            // 不在这里清就会永久让位排班/参战/搭方块）。
            boolean hadSession = this.sessionActive;
            net.minecraft.nbt.CompoundTag tag =
                    ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData();
            boolean hadTag = tag.getBoolean(PRESERVE_TAG);
            if (hadSession || hadTag) {
                this.sessionActive = false;
                this.exitStableTicks = 0;
                this.noThreatTicks = 0;
                this.pillarBaseY = -1;
                this.forcedPillar = false;
                this.pillarThreatY = Integer.MIN_VALUE; // 早期内部八百二十：切飞行终止自保 → 清敌方高度记忆
                this.walkOnTicks = 0;
                this.pillarLocked = false;
                tag.putBoolean(PRESERVE_TAG, false);
                MOVING_SURVIVE.remove(maid.getUUID());
                com.maidsmart.tool.PromaidLog.log("自保",
                        com.maidsmart.tool.PromaidLog.nameOf(maid) + " 切飞行/骑扫帚 → 自保中止（空中不触发自保）");
            }
            // 会话外的常驻轻量逻辑照常保留：负面效果自清（喝蜂蜜/牛奶解毒）
            this.tickCureNegativeEffects(maid);
            // 【R1143】空中只做"入口即生效"的自用药：治疗药水 / 金苹果 / 增益药水。
            // 不碰移动、搭高、传送与逃跑——那会把滑翔和空袭从空中拽下来。
            this.tickAirborneSelfMedication(maid);
            // 【早期内部七百六十二·issue #30 收尾】这条早退原来排在 checkSuffocateAnnounce 之前，
            // 于是"飞行/骑扫帚中"她即使真被闷住也一个字不说。窒息播报与自保会话本来就无关
            // （判据只有"近 5 秒累计吃到的 in_wall 伤害过没过 4 点"），这里一并常驻。
            this.checkSuffocateAnnounce(maid);
            return;
        }
        // 火焰瞬时自救（火焰惊慌关掉时的保护）：只灭火/放水/珍珠，不改变她正在做的事。
        this.tickFireRescue(maid);
        // 早期内部：附近岩浆感知（bug 3）——半径 3 内任何岩浆（含流动）即视为
        // 危险，提前绕开；10 tick 节流防每 tick 全量方块扫描
        if (envLava()) {
            if (this.lavaScanCooldown-- <= 0) {
                this.lavaScanCooldown = 10;
                this.cachedNearLava = this.findNearbyLava(maid);
                this.cachedFleeSpot = this.cachedNearLava == null ? null
                        : this.fleeLavaSpot(maid, this.cachedNearLava);
            }
        } else {
            this.cachedNearLava = null;
            this.cachedFleeSpot = null;
            this.lavaScanCooldown = 0;
        }
        // 早期内部：岩浆接触计时——连续在岩浆内的 tick 累计，脱离即归零。
        // walk-out 分支据此判定"1.5 秒没走出去"→ 转主分支 2（不把时间耗在
        // 明明走不出去的裸奔上）。早期内部：顺带记录最后泡岩浆的 tick（卡墙
        // 播报保护用）
        this.walkOutTimer = maid.isInLava() ? this.walkOutTimer + 1 : 0;
        if (maid.isInLava()) {
            this.lastInLavaTick = maid.level().getGameTime();
        }
        // ===== 早期内部（轻量级自保，落地水格式）：常驻检查器——会话进出维护 =====
        // 早期内部：附近岩浆不再进危险态——避让降级为仅移动层修正
        // （avoidLavaMovement，会话外）：只改移动方向/速度，不打断建造/跟随/
        // 插火把等其他行为（"岩浆湖附近常驻危险态"的根因）。真正泡进岩浆
        // （envDangerCritical）或着火/溺水/卡墙（envDangerSoft）才进自保会话。
        boolean danger = this.envDangerCritical(maid) || this.envDangerSoft(maid);
        float ratio = this.hpRatio(maid);
        // 「低血·垫高」关掉时先清搭高状态，避免塔位/锁移动残留到本 tick 的后续分支。
        if (!lowHpPillar()) {
            this.forcedPillar = false;
            this.pillarBaseY = -1;
            this.pillarLocked = false;
            this.walkOnTicks = 0;
        }
        // 早期内部：坐下锁移动——"坐下但仍然在移动"的来源是 promaid 自己的
        // 行为不检查坐下姿势（战术 230 走位/后撤、避让 150 逃离——女仆框架 自己的
        // 跟随/逃跑/游泳都检查 isMaidInSittingPose）。每 tick 判定：坐下且无环境
        // 危险 → 清导航/寻路目标/速度，任何来源都动不了她（危险时例外：岩浆/着火
        // 必须站起来逃命，不锁；早期内部：坐下受伤会立刻站起来，站起来后自然
        // 不再走这个判定——锁只作用于"安然坐着"的状态）
        // 让她待着别动"。可她**骑在坐骑上**时的坐姿**不是玩家下的指令**，是**我们自己
        // 每拍替她压上去的**（早期内部七百二十五 setSitting，为了让她用坐姿模型贴鞍）。 于是这把锁会**每拍把她的导航 stop() 掉**（{@code PathNavigation.stop()} 只 清 {@code path} → {@code isDone()} 为真 → 读不到目标点），她的战斗走位再也 活不过一拍——正是「骑上马之后不会用迂回走位」，也是 749~754 那几层补丁怎么 补都不对的总根源（它们读的就是这条导航）。这里把骑乘女仆排除在锁外： 她的坐姿由骑乘链路负责，移动由她自己的导航负责，两者互不干扰。
        boolean sitting = maid.isMaidInSittingPose()
                && !com.maidsmart.combat.RideBindManager.isRideRider(maid);
        if (sitting && !danger) {
            maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET); // 清 WALK_TARGET
            maid.getNavigation().stop();                          // navigation.stop()
            // 早期内部：只清水平速度、保留垂直(y)——旧版整速度清零导致坐姿女仆
            // 下落时重力每 tick 被抹掉、永远加不起速度 → "一直坐着缓慢下落"
            // （还顺带免疫摔落伤害,坐姿被架空成缓降模式）。与 MaidStationaryMixin
            // 早期内部c 同款教训:保留 y 才能正常下落/上浮/落地(水中不溺水)。
            net.minecraft.world.phys.Vec3 v = maid.getDeltaMovement();
            maid.setDeltaMovement(new net.minecraft.world.phys.Vec3(0.0, v.y, 0.0));
        }
        // 早期内部：负面效果自清——【会话外也生效】：旧版蜂蜜瓶检查在会话主流程
        // 内（下方 sessionActive return 之后），满血中毒（血未低到触发自保、无
        // 环境危险）时会话不激活 → 提前 return → 蜂蜜瓶永远不会喝（反馈："女仆
        // 面对中毒竟然不用蜂蜜瓶"）。蜂蜜解毒 + 牛奶清负面提升为常驻轻量逻辑
        //（每 tick 只查效果状态，有负面效果才扫背包），与自保会话完全解耦
        this.tickCureNegativeEffects(maid);
        // 早期内部七百一十八【issue #30】：窒息播报同样提为常驻轻量检查——真吃到
        // in_wall 伤害到门槛就开口，不再受"会话是否激活/是否轮到卡墙档/让位窗口"摆布。
        this.checkSuffocateAnnounce(maid);
        // 【R1251】增益药水是常驻轻量逻辑：只要附近有威胁就喝，不等「自保会话」激活。
        // 会话的闸只认「环境危险 / 血量 < 30%」，正常血量交战压根走不到后面的分支——
        // 这就是「她只喂主人、自己不喝」的根因（投喂是另一条独立行为，不受这道闸影响）。
        this.tickCombatBuff(maid);
        if (!this.sessionActive) {
            boolean lowHpCrisis = lowHpEnabled() && ratio < enterRatio()
                    && (lowHpHeal() || lowHpPillar() || lowHpFlee() || lowHpTeleport());
            if (danger || lowHpCrisis) {
                this.sessionActive = true;
                this.sessionFromLowHp = !danger;
                this.sessionEnter(maid); // 上升沿：重置会话字段/图腾/日志
            }
        }
        if (!this.sessionActive) {
            // 早期内部九十三：残留自保标记自愈——会话中区块卸载/服务器崩溃/
            // 魂符收放会把 PRESERVE_TAG=true 写进存档，重载后 sessionActive（内存）
            // 归零，健康安全的女仆不会再进会话，标记永远没人清 → 排班调度、主动
            // 战斗参战、搭方块、险境脱离对这只女仆永久让位。会话外发现"带着标记
            // 但血量健康且环境安全"即清掉（不满足条件时下方本就会重进会话并重新
            // 置位，无竞态）
            // 排班有的女仆就是应用不到"）：自愈条件从 exitRatio（70%）放宽到
            // enterRatio（30%）——进入自保要血 <30%，血在 30%~70% 之间且无危险时 会话不进、标记残留且永不清理（自愈条件 70% 永远够不到）= 批量应用/ 排班/参战永久跳过。血 ≥30% 且无危险 = 不需要自保 = 标记是残留，清掉。
            if (((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getBoolean(PRESERVE_TAG) && !danger && ratio >= enterRatio()) {
                ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().putBoolean(PRESERVE_TAG, false);
                MOVING_SURVIVE.remove(maid.getUUID());
                // 早期内部九十四：运行日志——自愈属罕见高价值事件，必记
                com.maidsmart.tool.PromaidLog.log("自保",
                        com.maidsmart.tool.PromaidLog.nameOf(maid) + " 残留自保标记自愈（区块卸载/崩溃残留已清除）");
            }
            // 早期内部三百七十三：下塔拆方块机制删除——塔顶状态在退出/围困时直接
            // 清空（传送归位或任务 AI 自然下塔），这里只负责 MOVING_SURVIVE 收尾
            MOVING_SURVIVE.remove(maid.getUUID());
            // 早期内部：会话外岩浆避让——仅移动层修正（正走向岩浆才改道），
            // 零其他干预（不碰目标/移动/任何行为，战术/任务照常）
            if (envLava()) {
                this.avoidLavaMovement(maid);
            }
            return;
        }
        // 早期内部：会话内也做移动层避让——被僵尸追着走位/移动时方向可能踩
        // 岩浆，同样改道离岩浆最远安全点；环境危险（泡岩浆/着火）
        // 由下方 environmentalEscape 接管，avoidLavaMovement 内部已排除岩浆中
        if (envLava()) {
            this.avoidLavaMovement(maid);
        }
        // 冷却递减 + 威胁扫描提前——退出条件要用威胁状态（早期内部三百六十二）
        if (this.healCooldown > 0) {
            this.healCooldown--;
        }
        if (this.buildCooldown > 0) {
            this.buildCooldown--;
        }
        if (this.pearlCooldown > 0) {
            this.pearlCooldown--;
        }
        if (this.meleeCooldown > 0) {
            this.meleeCooldown--;
        }
        if (this.scanCooldown-- <= 0) {
            this.scanCooldown = threatScanInterval();
            this.cachedThreat = this.findThreat(maid);
        }
        LivingEntity threat = this.cachedThreat;
        // 早期内部一千〇二十七：远程攻击（监守者声波、弓箭、法术）会在扫描圈外命中她。
        // 只看 findThreat 时，她一垫高（竖直距离 > 12）就会判"无威胁"，塔修到一半就停；
        // 再挨打也不会重新触发。这里在受伤时记住攻击者，10 秒内把他继续当威胁用。
        if (this.hurtMemoryTicks > 0) {
            this.hurtMemoryTicks--;
        }
        LivingEntity hurtBy = maid.getLastHurtByMob();
        if (maid.hurtTime > 0 && hurtBy != null && hurtBy != maid
                && hurtBy.isAlive() && hurtBy.level() == maid.level()
                && com.maidsmart.dialogue.PerceptionManager.isThreat(hurtBy, maid)) {
            this.pillarThreatY = (int) Math.floor(hurtBy.getY());
            this.hurtMemoryTicks = 200;
            if (threat == null && maid.distanceTo(hurtBy) <= 48.0) {
                threat = hurtBy;
            }
        }
        // 早期内部五百五十一【决策快照】：本场第一次锁定威胁时记一行——把"为什么没搭高"
        // 一次说清（距威胁 / 回血资源 / 可搭方块 / 血量），运行日志搜「自保诊断」。
        // 起因：早期内部五百五十那轮只能看到"她没搭"，看不出卡在哪一道门槛上。
        if (!this.loggedDecision && threat != null) {
            this.loggedDecision = true;
            String heal = this.healResourceId(maid);
            com.maidsmart.tool.PromaidLog.log("自保诊断",
                    com.maidsmart.tool.PromaidLog.nameOf(maid)
                            + " 血 " + Math.round(ratio * 100.0f) + "%"
                            + " 距威胁 " + String.format(java.util.Locale.ROOT, "%.1f", maid.distanceTo(threat)) + " 格"
                            + "（贴身线 " + String.format(java.util.Locale.ROOT, "%.1f", closeDistance()) + " 格）"
                            + " | 回血资源=" + (heal == null ? "无" : heal)
                            + " 可搭方块=" + (this.hasBuildBlock(maid) ? "有" : "无"));
        }
        // 早期内部三百六十三：完全安全计时——无威胁且无环境危险（累计），持续
        // threatGoneExit（默认 20 秒）即解除自保（无论血量）
        if (threat == null && !danger) {
            this.noThreatTicks++;
        } else {
            this.noThreatTicks = 0;
        }
        // 早期内部三百六十四：塔顶无回血资源围困计时——已垫到安全高度、威胁仍在
        // 扎营、包里又没有任何回血资源（药水/金苹果/食物，hasHealResource 无
        // 副作用探测）→ 在塔上干耗没有任何意义
        boolean atSafeHeight = this.pillarBaseY >= 0 && !this.forcedPillar
                && maid.blockPosition().getY() - this.pillarBaseY >= pillarTargetHeight(maid, threat);
        if (threat != null && atSafeHeight && !this.hasHealResource(maid)) {
            this.heallessSiegeTicks++;
        } else {
            this.heallessSiegeTicks = 0;
        }
        // 早期内部三百九十（反馈：自保模式禁止传送，玩家日程表手动传送除外）：
        // 围困传送整体停用——自保期间不再把她传回主人身边，本地逃生接管
        //（珍珠/药水/走位/搭高/反击）。只清计数防无限累积，不清搭高状态
        //（没传送就不该放弃塔位）。解除自保的归位传送不受影响（会话结束才发）。
        if (this.heallessSiegeTicks >= 200) {
            this.heallessSiegeTicks = 0;
            // 早期内部五百五十二：这里保持原样（早期内部三百九十停用围困传送后就是"只清计数"）。
            // 五百五十一 曾让它真的下塔，已回退——塔位状态由会话退出线统一处理。
        }
        // 早期内部三百六十三【会话退出线】：① 血 ≥ 70% 且无环境危险 → 解除（恢复即支援）；
        // ② 完全安全持续 threatGoneExit（默认 20 秒）→ 解除；两线都过 20 tick 稳定窗口。
        // 早期内部一千〇二十七：只要最近还在挨打（hurtMemoryTicks > 0），即使血已回到 70%
        // 也先不退出——否则远程 Boss 每次把她打回 70% 以上就会踢出会话，塔再也接不上。
        boolean exitCrisis = (ratio >= safeReturnRatio() && !danger && this.hurtMemoryTicks == 0)
                || (this.noThreatTicks >= threatGoneExit() && !danger);
        if (exitCrisis) {
            if (this.exitStableTicks < 20) {
                this.exitStableTicks++;
            } else {
                this.sessionActive = false;
                ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().putBoolean(PRESERVE_TAG, false);
                MOVING_SURVIVE.remove(maid.getUUID());
                // 早期内部三百七十三：人在塔上时直接清搭高状态——威胁已散走下方
                // 的传送归位（直接传送下来），交战中由任务/战术 AI 自然下塔
                this.pillarBaseY = -1;
                this.forcedPillar = false;
                this.pillarThreatY = Integer.MIN_VALUE; // 早期内部八百二十：退出会话清敌方高度记忆
                this.walkOnTicks = 0;
                this.pillarLocked = false;
                // 早期内部三百七十八（要求）：解除自保 → 立刻传送回主人身边一次
                //（不再要求威胁已散——恢复即支援，交火中也撤出战场回到主人身边；
                // 绕过传送冷却闸，安全护栏全保留：主人活着/不在看家模式/主人身边
                // 有合法落点/已在 5 格内则不传）
                // 低血触发时归位传送受「低血·传送」控制；环境触发保持原有的退出归位。
                if (!this.sessionFromLowHp || lowHpTeleport()) {
                    this.teleportHomeOnExit(maid, true);
                }
                this.sessionFromLowHp = false;
                return;
            }
        } else {
            this.exitStableTicks = 0; // 仍危险/血不够 → 重置稳定计数
        }
        ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().putBoolean(PRESERVE_TAG, true);
        // 早期内部三百六十九【垫高期间锁移动】（反馈："垫高这个行为开始后就不应
        // 再移动了"）——垫方块靠"脚下放块把人顶起"，边走边垫必然走偏、顶起
        // 瞬间偏离柱心摔下来（"才垫两块就掉下来"的根因）。锁移动 = 清寻路
        // 目标 + 停导航 + 清水平速度；保留垂直（顶起/下落靠垂直位移，坐姿锁
        // 早期内部 同款教训）。塔顶站桩期间同样锁住（守势不该自己溜下塔）。
        // 战术（230）经 moving 标记同步让位。
        boolean pillaring = this.forcedPillar || this.pillarBaseY >= 0;
        if (pillaring) {
            // 早期内部三百七十：钉柱——首次锁柱记当前列中心；之后每 tick 把人钉回
            // 柱心（≤1 格内强拉，超 1 格 = 已被击飞离柱，解锁交回重评估）。
            maid.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            maid.getNavigation().stop();
            if (!this.pillarLocked) {
                this.pillarLockX = Math.floor(maid.getX()) + 0.5;
                this.pillarLockZ = Math.floor(maid.getZ()) + 0.5;
                this.pillarLocked = true;
            }
            double dxc = maid.getX() - this.pillarLockX;
            double dzc = maid.getZ() - this.pillarLockZ;
            if (dxc * dxc + dzc * dzc <= 1.0) {
                maid.setPos(this.pillarLockX, maid.getY(), this.pillarLockZ);
            } else {
                this.pillarLocked = false; // 被打飞离柱 → 解锁（branch 会重置塔基）
            }
            net.minecraft.world.phys.Vec3 v = maid.getDeltaMovement();
            maid.setDeltaMovement(new net.minecraft.world.phys.Vec3(0.0, v.y, 0.0));
            // 早期内部三百七十二【搭路 walkOn 同款】：垫块后持续推送直到站上目标格
            //（每 tick 重给垂直速度 0.42，12 tick 超时）——被击退打断也会继续推，
            // 与搭路 beginWalkOn/walkOn 段完全一致
            if (this.walkOnTicks > 0) {
                this.walkOnTicks--;
                if (maid.getY() >= this.walkOnY - 0.05) {
                    this.walkOnTicks = 0; // 站上目标格
                } else {
                    net.minecraft.world.phys.Vec3 vw = maid.getDeltaMovement();
                    maid.setDeltaMovement(new net.minecraft.world.phys.Vec3(0.0,
                            Math.max(vw.y, 0.42), 0.0));
                }
            }
        } else {
            this.pillarLocked = false;
        }
        // 移动接管协调：濒死有威胁 / 环境危险 / 坐下 / 垫高中 → 战术（230）本 tick 让位
        //（自保正在执行垫高/逃跑/环境逃生导航/坐下锁定，战术的走位/跳劈会互相覆盖移动）
        // 早期内部：sitting 并入——坐下时战术恒让位（配合上面每 tick 清移动，
        // 根治"坐下仍移动"：战术不清目标会下一 tick 又拉起她走）
        boolean moving = danger || sitting || (threat != null && ratio < 0.3f)
                || pillaring;
        if (moving) {
            MOVING_SURVIVE.add(maid.getUUID());
        } else {
            MOVING_SURVIVE.remove(maid.getUUID());
        }
        // 早期内部（轻量级自保）：不再每 tick 清攻击意图——core 行为之间本就
        // 并行（Brain 按优先级逐个运行所有 canUse 的行为），清目标 + 断 sensor/
        // StartAttacking 只会让战术（230）拿不到目标 → "只逃不打"。现在目标
        // 正常存在：自保（250）只做保命动作，战术（230）同 tick 并行战斗——
        // "边打边保命"。仅进场（sessionEnter）清一次残留旧目标。
        // 没珍珠还被围殴）三种情况才传；恢复中（30%~45%）不提前接走——原地
        // 回血，回到安全回归线由退出线收场（威胁已散时顺带触发归位传送）。
        // 搭高进行中/走位承诺期不传（危急/岩浆除外）。
        if (lowHpTeleport()) {
            this.tryTeleportFallback(maid, threat, ratio, danger);
        }
        // 早期内部：搭方块边缘保护——搭高进行中每 tick 钳制位置（照搬玩家潜行
        // 防掉落效果，移速不变）：防止女仆移速过快时冲出垫方块边缘飞出去
        //（挖矿 早期内部 pillarGuard 同款机制；环境逃生分支内显式调用）
        if (this.forcedPillar || this.pillarBaseY >= 0) {
            this.edgeGuard(maid);
        }
        // 早期内部：每 tick 防窒息兜底——半身卡进方块立即强制上移到方块顶面之上
        //（搭方块后实体位移滞后/放偏时，头顶检查拦不住横向卡入，必须直接改位置）
        this.antiSuffocate(maid);
        // 早期内部：扫到第一个威胁才播报"情况不妙"（每场自保一次）——
        // 无威胁的低血自保安静回血/回家，不喊话
        // 早期内部三百六十三：文案改为周旋（不再"撤退"——逃跑已删除，走位保持战斗）
        if (!this.announcedThreat && this.cachedThreat != null && canFlee(maid)) {
            this.announcedThreat = true;
            maid.getChatBubbleManager().addTextChatBubble("情况不妙，我小心周旋！");
        }
        // 早期内部：头顶警示粒子（让主人一眼发现她在危险中）
        this.spawnAlert(maid);
        // 早期内部（轻量级自保）：环境致命/软危险【优先于战斗】——岩浆/着火/溺水/
        // 窒息在任何威胁状态下都先保命（自然伤害比怪物更急，之前只在无威胁分支
        // 处理，岩浆里被怪打会"边打边烧"）。环境逃生接管移动，战术经
        // isMovingToSurvive 让位。
        // 早期内部（判定阶梯）：环境逃生 300 岩浆 > 280 着火 > 270 溺水 > 260 卡墙
        // > 自保 250——前级判定必须有结果（成功 return / 全失败让位）后才轮到后级；
        // 环境逃生全部做出判断后才进行其他判断（自保战斗/传送/战术/任务）。
        if (danger) {
            long nowGt = maid.level().getGameTime();
            if (nowGt - this.envGiveUpTick >= 100) {
                this.environmentalEscape(maid);
                this.edgeGuard(maid);
                return;
            }
            // 早期内部：环境链路已全失败（5 秒让位窗口内）——恢复正常状态，
            // 判断丢给其他链路（大概率触发自保 250 的战斗/传送/搭高，但不是
            // 直接锁定在自保）；giveUpMovement 仅保留无物品的保命移动兜底
            // （泡岩浆→游向岸边 / 着火→朝主人走）
            this.giveUpMovement(maid);
            // 不 return：继续主流程，其他链路接管
        }
        if (threat == null) {
            // 早期内部：搭高惯性——本次自保已开始搭高时威胁丢失不立即中断，
            // 继续垫到安全高度（safePillarHeight，早期内部 起配置化）再停。
            // 地下怪贴墙/绕墙时 hasSight 视线判定让威胁 5 tick 级抖动，
            // "搭两块就停→被围殴打下来"（搭方块积极性下降的直接原因之一）
            if (lowHpPillar() && this.pillarBaseY >= 0) {
                int icy = maid.blockPosition().getY();
                if (icy <= this.pillarBaseY) {
                    this.pillarBaseY = -1;
                }
                int ih = this.pillarBaseY >= 0 ? icy - this.pillarBaseY : 0;
                // 早期内部八百二十：目标高度改用 pillarTargetHeight（无威胁时回落兜底安全高度）
                if (ih < pillarTargetHeight(maid, null)) {
                    if (this.buildCooldown <= 0) {
                        if (this.buildUp(maid)) {
                            this.pillarFailTicks = 0;
                            this.buildCooldown = buildCooldown();
                            return;
                        }
                        if (!this.hasBuildBlock(maid)) {
                            this.forcedPillar = false; // 真没方块 → 结束强制搭高
                            this.pillarBaseY = -1;
                        } else {
                            // 放块瞬态失败（还在被顶起/头顶一时被堵）→ 等半拍重试，
                            // 不要一次失败就把塔丢下。
                            this.pillarFailTicks++;
                            this.buildCooldown = Math.max(1, buildCooldown() / 2);
                        }
                    }
                } else {
                    this.forcedPillar = false; // 已到安全高度，安心回血
                }
            }
            // 早期内部：无生物威胁但环境危险 → 环境逃生（早期内部 已提前到上方
            // 统一判定，任何威胁状态下都优先保命；这里不再重复）
            // 无威胁：安心回血（早期内部：进食只在无威胁/安全距离，不再被围殴还一直吃）
            // 早期内部：回血资源阶梯（前一档失败才下一档，缺物品各档内部提示）：
            // 增益药水(再生省瓶) → 治疗药水(瞬间) → 金苹果(珍贵最后) → 食物(饱食)
            if (lowHpHeal()) {
                this.tryHealLadder(maid);
            }
            // 早期内部：传送已在 tick 开头实时判定（自保取消只有血≥70% / 传送成功两种）
            return; // 原地进食回血
        }
        double dist = maid.distanceTo(threat);
        // 「低血·垫高」关掉时清掉搭高状态，避免沿用上一场/上一 tick 的塔位继续锁移动。
        if (!lowHpPillar()) {
            this.forcedPillar = false;
            this.pillarBaseY = -1;
            this.pillarLocked = false;
            this.walkOnTicks = 0;
        }
        // 早期内部（轻量级自保）：非濒死（血≥30%）→ 只做瞬时保命动作——喝药/
        // 金苹果 + 搭高惯性补完，移动与战斗交给战术（230）并行处理：
        // "边打边保命"，自保不再长期霸占移动/逃跑（与落地水同构：需要时插一个
        // 动作，不需要时零干预）。濒死（血<30%）才进入下方全套保命移动分支。
        if (this.hpRatio(maid) >= 0.3f) {
            // 早期内部：威胁中即时回血阶梯（治疗药水 → 金苹果，不打断战斗/搭高）
            if (lowHpHeal()) {
                this.tryInstantHeal(maid);
            }
            // 早期内部一千〇二十七：受到攻击就把中断的塔接上——远程攻击往往不在贴身线内，
            // 旧逻辑只有"连续两次被近身"才会 triggerPillarBurst，于是垫到一半被声波
            // 打断后就再也不动了。
            if (lowHpPillar() && this.hurtMemoryTicks > 0 && threat != null && !this.forcedPillar) {
                if (this.pillarBaseY < 0) {
                    this.pillarBaseY = maid.blockPosition().getY();
                }
                this.forcedPillar = true;
                this.pillarFailTicks = 0;
            }
            // 搭高惯性：已搭到一半 → 补到安全高度（safePillarHeight），防"搭一半丢下"
            if (lowHpPillar() && this.pillarBaseY >= 0) {
                int pcy = maid.blockPosition().getY();
                if (pcy <= this.pillarBaseY) {
                    this.pillarBaseY = -1;
                }
                int ph = this.pillarBaseY >= 0 ? pcy - this.pillarBaseY : 0;
                if (ph < pillarTargetHeight(maid, threat) && this.buildCooldown <= 0 && this.buildUp(maid)) {
                    this.buildCooldown = buildCooldown();
                } else if (ph < pillarTargetHeight(maid, threat) && this.buildCooldown <= 0
                        && !this.hasBuildBlock(maid)) {
                    this.forcedPillar = false; // 真没方块了，停手
                }
            }
            return; // 其余交给战术（230 同 tick 并行战斗）
        }
        // 早期内部：濒死喝药——贴脸分支前先即时回血（治疗药水是即时动作，
        // 不打断搭方块/反击）。原逻辑回血只在无威胁/8 格外，贴脸被尸壳群殴时
        // 永远轮不到喝药（"饿死/被围殴血量见底也不喝治疗药水"的自保断点）
        // 早期内部：统一走即时回血阶梯（治疗药水 → 金苹果）
        if (lowHpHeal()) {
            this.tryInstantHeal(maid);
        }
        // 早期内部：近身回击——敌人贴脸（<2.5 格）时直接还手，任何策略
        // （逃跑/搭高/珍珠/围壁）之前优先处理：直接调 doHurtTarget（doHurtTarget，
        // 含横扫），不写 brain 目标（自保每 tick 清 ATTACK_TARGET 的机制不变，
        // 反击完继续原策略——纯逃跑永远脱不了困，边跑边打才能拉开身位）
        // 早期内部：远程武器（弓/弩）贴脸时不再用武器敲（敲一下几乎没伤害），
        // 改为直接放箭（消耗背包箭矢，无箭不射）；近战/三叉戟维持挥砍
        if (lowHpFlee() && dist < 2.5 && this.meleeCooldown <= 0) {
            if (this.counterAttack(maid, threat)) {
                this.meleeCooldown = 12; // ≈ 玩家平A节奏（攻击完 0.6 秒再还手）
            }
        }
        // 早期内部：搭高上限/节奏统一（不再按敌人近战/远程划分）
        int maxPillar = pillarMax();
        int buildCd = buildCooldown();

        /* ============ 自保技能优先级链（早期内部 整理）============
         * 1. 珍珠逃生：血 <30% 且威胁 <8 格 → 扔珍珠瞬移（真正脱身，最高优先）
         * 2. 连续近身爆发：连续 2 次被近身 → 击退周围敌人 + 强制搭高
         * 3. 强制搭高：爆发后持续垫高（防窒息检查），期间不逃跑（防掉下去）
         * 4. 被近身搭高：垫到安全高度（4 块，早期内部 统一）后站桩等
         * 5. 逃跑：威胁 4~12 格 → 隐身/迅捷药水 + 反方向撤离
         * 6. 回血：威胁在 8 格外（相对安全）顺带回血
         * 7. 卡住兜底：逃跑中长时间没位移 → 垫台阶翻越 ==================================================== */

        // 1. 珍珠逃生（脱身 > 拖延：血 30% 以下且威胁贴身，立即瞬移）
        // 早期内部：已搭高（pillarBaseY/forcedPillar——高处已安全）不再扔珍珠
        //（日志实证：搭高到安全位置后仍扔珍珠，反馈）
        if (lowHpTeleport() && this.hpRatio(maid) < pearlThreshold() && dist < pearlThreatDist()
                && !this.forcedPillar && this.pillarBaseY < 0) {
            if (this.pearlEscape(maid, threat)) {
                return; // 已瞬移走，下 tick 重新评估
            }
        }
        // 2. 连续两次被近身 → 击退周围敌人 + 强制搭高
        //    早期内部三百六十五：无回血资源不搭高（塔的唯一意义是安全回血）→ 走位周旋。
        //    早期内部五百五十一曾把这条门槛改成"按材料判"，早期内部五百五十二**回退**：
        //    没得回血爬上去确实没意义，门槛就该是回血资源；当时之所以"看着像这块的锅"，
        //    是因为【回血资源的判定太窄】（只认一小撮原版食物，金胡萝卜都不认）——
        //    该修的是判定，不是门槛（见 hasHealResource）。
        if (dist < closeDistance()) {
            if (!this.forcedPillar) {
                this.grappleTicks++;
                if (this.grappleTicks >= 2) {
                    this.grappleTicks = 0;
                    if (this.hasHealResource(maid) && lowHpPillar()) {
                        this.triggerPillarBurst(maid);
                    } else if (lowHpFlee() && !this.standingOnOwnTower(maid)) {
                        // 早期内部三百六十七：塔顶不爆发走位（同 branch 4 守卫）
                        this.strafeDisengage(maid, threat);
                    }
                }
            }
        } else {
            this.grappleTicks = 0;
        }
        // 早期内部一千〇二十七：远程攻击打断搭高后，只要还在挨打就重新接上强制搭高
        //（不再依赖"连续两次被近身"——监守者/远程 Boss 永远不会走到贴身线里）。
        if (lowHpPillar() && !this.forcedPillar && this.hurtMemoryTicks > 0 && threat != null) {
            if (this.pillarBaseY < 0) {
                this.pillarBaseY = maid.blockPosition().getY();
            }
            this.forcedPillar = true;
            this.pillarFailTicks = 0;
        }
        // 3. 强制搭高模式：持续往上垫，期间【不逃跑】（防"搭高了又自己掉下去"）
        if (this.forcedPillar && lowHpPillar()) {
            int fy = maid.blockPosition().getY();
            if (this.pillarBaseY >= 0 && fy <= this.pillarBaseY) {
                this.pillarBaseY = -1;
            }
            int fh = this.pillarBaseY >= 0 ? fy - this.pillarBaseY : 0;
            if (fh >= maxPillar) {
                // 早期内部：搭到顶 → 站在最高处等威胁消失（原"糊脸"已删除——
                // 30 格时怪物早丢索敌，封头无意义；窒息封头改为搭方块中途触发）
                this.buildCooldown = buildCd;
            } else if (this.buildCooldown <= 0) {
                if (this.buildUp(maid)) {
                    this.pillarFailTicks = 0;
                    this.buildCooldown = buildCd;
                    // 早期内部：搭方块中途的额外判定——威胁还贴在脚下时顺手窒息封头
                    this.trySuffocateDuringBuild(maid, threat);
                } else if (!this.hasBuildBlock(maid)) {
                    this.forcedPillar = false; // 真没方块 → 结束强制
                } else {
                    // 放块失败往往只是"还在被顶起/头顶一时被堵"：给几次重试机会，
                    // 一次失败就退出正是"垫 5 格就站住不动"的来源。
                    this.pillarFailTicks++;
                    this.buildCooldown = Math.max(1, buildCd / 2);
                    if (this.pillarFailTicks > 40) {
                        this.forcedPillar = false;
                        this.pillarFailTicks = 0;
                    }
                }
            }
            return; // 强制搭高期间不做其他动作
        }
        // 4. 被近身：垫到安全高度后站桩（不再无脑一直搭）
        //    食物，hasHealResource 无副作用探测）→ 搭高【不再是可选项目】——
        //    塔的唯一意义是安全回血，没得回血垫塔纯属干耗（还会白白消耗方块、
        //    挡路 60 秒）。此时被近身 = 小幅走位周旋 + 贴脸反击（上方已跑），
        //    珍珠/危急传送兜底不变。
        //    判是错的，已回退）；要修的是 hasHealResource 认不出模组食物/金胡萝卜
        //    这件事——"包里明明有食物，却判成没有"。 */
        int currentY = maid.blockPosition().getY();
        if (this.pillarBaseY >= 0 && currentY <= this.pillarBaseY) {
            this.pillarBaseY = -1;
        }
        int pillarHeight = this.pillarBaseY >= 0 ? currentY - this.pillarBaseY : 0;
        // 早期内部：安全高度统一（早期内部 起配置化——默认 5，与落地水触发
        // 高度配对：垫到 5 格跳下稳定触发落地水，水减速怪物）
        // 早期内部八百二十：被近身时的搭高目标改为「高于敌人 pillarAboveEnemy 格
        //（默认 30）」——旧口径固定 5 格，面对监守者/远程 Boss 毫无还手之力还会
        // 被打到；新口径含 pillarMax 封顶，无威胁时回落安全高度（见 pillarTargetHeight）
        int safePillar = pillarTargetHeight(maid, threat);
        if (dist < closeDistance()) {
            if (!this.hasHealResource(maid)) {
                // 早期内部三百六十七：人站在自己塔顶（脚下方块是登记的战斗方块）
                // 时不走位——走位会把人从塔边拽下去摔伤；塔顶是安全点，原地
                // 站桩（贴脸反击在上方已跑，战术并行），没资源也等下塔机制
                if (lowHpFlee() && !this.standingOnOwnTower(maid)) {
                    this.strafeDisengage(maid, threat);
                }
                return;
            }
            if (lowHpPillar() && pillarHeight < safePillar) {
                if (this.buildCooldown <= 0) {
                    if (this.buildUp(maid)) {
                        if (this.pillarBaseY < 0) {
                            this.pillarBaseY = currentY;
                        }
                        this.buildCooldown = buildCd;
                        // 早期内部：搭方块中途的额外判定——威胁贴脸时顺手窒息封头
                        //（怪物还在近身范围成功率最高，纯被动无气泡）
                        this.trySuffocateDuringBuild(maid, threat);
                    } else if (this.bridgeStep(maid, threat)) {
                        this.buildCooldown = buildCd;
                    } else {
                        // 早期内部三百六十三：无搭方块材料 → 播报 + 小幅走位拉身位
                        //（不再突围逃跑——保持战斗姿态边打边挪）
                        this.announceNoMaterial(maid);
                        this.strafeDisengage(maid, threat);
                    }
                }
            }
            // 已垫到安全高度：塔顶守势（站高处回血，威胁变化交给珍珠/反击/战术）
            return;
        }
        // 5. 有威胁但离得远（4~12 格）：增益药水 + 小幅走位拉开身位 + 前方阻挡垫台阶
        if (dist < threatDistance()) {
            // 早期内部：通用增益药水（不再硬编码隐身/迅捷两种；再生/力量/抗火等都能喝）
            // 早期内部g7：CD 按药水种类内部自管（= 药水时长）——CD 内同种不喝、
            // 其他种照喝；瞬间效果短 CD
            if (lowHpHeal()) {
                this.useBeneficialPotion(maid, MaidSupportPolicy.Ctx.BUFF);
            }
            if (lowHpPillar() && this.buildCooldown <= 0 && this.bridgeStep(maid, threat)) {
                this.buildCooldown = buildCd;
            }
            // 早期内部三百六十三：逃跑删除——小幅走位（不拉开距离临阵脱逃，
            // 攻击目标不清、战术 230 继续并行战斗）
            if (lowHpFlee()) {
                this.strafeDisengage(maid, threat);
            }
            // 6. 威胁在 8 格外（相对安全）：顺带回血（贴身时不"一直吃"）
            if (dist > 8.0) {
                // 早期内部：相对安全距离 → 完整回血阶梯（增益→治疗→金苹果→食物）
                if (lowHpHeal()) {
                    this.tryHealLadder(maid);
                }
            }
            return;
        }
        // 7. 卡住兜底：走位中长时间没位移 → 垫路铺台阶
        if (lowHpPillar()) {
            this.trackStuck(maid);
            if (this.stuckTicks >= stuckWindow()) {
                if (this.bridgeStep(maid, threat)) {
                    this.stuckTicks = 0;
                }
            }
        }
    }

    /** 早期内部：材料不足播报（10 秒最多一次；早期内部三百六十三文案改为周旋） */
    private void announceNoMaterial(EntityMaid maid) {
        if (this.announceCooldown-- > 0 || this.announcedNoMaterial) {
            return;
        }
        // 早期内部四百四十三：悬空禁搭导致的"取料失败"不是真的没材料——静默，
        // 否则会误报"背包里没有搭方块的材料"
        if (com.maidsmart.tool.MaidPlaceGuard.blocked(maid)) {
            return;
        }
        this.announcedNoMaterial = true;
        this.announceCooldown = announceCooldown();
        maid.getChatBubbleManager().addTextChatBubble(
                "背包里没有搭方块的材料（圆石/泥土/石头等），我小心周旋！");
    }

    /** 早期内部：自救资源全失败播报（每场一次）——岩浆/着火链路走到底仍无解时，
     *  明确告诉主人"我没招了"，然后交回自保机制（物理移动兜底/朝主人走）
     *  早期内部：文本修正——旧"包里什么都没有"误导（女仆包里明明有水桶/草方块
     *  也说"什么都没有"，实际含义是"本场自救手段（垫块/水桶/珍珠/抗火/金苹果）
     *  全部失败"），改为"自救手段都用尽了" */
    private void announceNoResource(EntityMaid maid) {
        if (this.announcedNoResource) {
            return;
        }
        this.announcedNoResource = true;
        maid.getChatBubbleManager().addTextChatBubble("自救手段都用尽了，我没招了！救救我！");
    }

    /**
     * 临阵脱逃，应该小幅度原地走位，但仍然保持战斗姿态"）：
     * - 朝威胁侧后方挪 2~3 格（不再 8 格突围/反方向撤离——不脱离交战圈）；
     * - 8 方向打分：怪物少 + 偏离威胁方向 + 路径无岩浆（保留下来的安全要素）；
     * - 承诺窗口 12 tick（0.6 秒）走完这几步再重新评估——不每 tick 变向；
     * - 攻击目标不清（战术 230 并行继续打）、贴脸反击冷却独立运行——
     *   走位是战斗姿态下的拉开身位，不是逃离战场。 threat 允许为 null（着火兜底）——无威胁时只按怪物密度选方向。
     */
    private void strafeDisengage(EntityMaid maid, LivingEntity threat) {
        // 承诺窗口：走完当前这几步再重新评估
        if (this.fleeDirCooldown > 0) {
            this.fleeDirCooldown--;
            maid.getNavigation().moveTo(this.fleeTargetX,
                    maid.blockPosition().getY(), this.fleeTargetZ, fleeSpeed());
            return;
        }
        int[] dir = disengageDir(maid, threat);
        int bestDx = dir[0];
        int bestDz = dir[1];
        if (bestDx == 0 && bestDz == 0) {
            return; // 八方皆险（围死）——原地站桩硬撑，交给反击/搭高/传送
        }
        int tx = (int) maid.getX() + bestDx * 2;
        int tz = (int) maid.getZ() + bestDz * 2;
        this.fleeDirCooldown = 12; // 0.6 秒承诺窗口（走完这几步再评估）
        this.fleeTargetX = tx;
        this.fleeTargetZ = tz;
        // 早期内部十七：走位方向被【自己搭的战斗方块】挡住 → 直接拆掉它。
        this.breakBlockingCombatBlocks(maid, bestDx, bestDz);
        maid.getNavigation().moveTo(tx, maid.blockPosition().getY(), tz, fleeSpeed());
    }

    /**
     * 八方向脱战评分（自保「临阵脱逃」与远程风筝共用）：挑一个「怪少、路径上没有岩浆、
     * 尽量背离威胁」的方向。返回 {@code {dx, dz}}，各取 -1/0/1；{@code {0,0}} = 八方皆险。
     * 纯函数、不读写行为实例状态，所以两条链路可以共用同一套判断。
     */
    public static int[] disengageDir(EntityMaid maid, LivingEntity threat) {
        int bestDx = 0;
        int bestDz = 0;
        double bestScore = -1.0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                BlockPos probe = maid.blockPosition().offset(dx * 3, 0, dz * 3);
                // 路径上（1~3 格）有岩浆 → 直接排除该方向
                boolean lavaPath = false;
                for (int s = 1; s <= 3; s++) {
                    BlockPos p = maid.blockPosition().offset(dx * s, 0, dz * s);
                    if (maid.level().isLoaded(p)
                            && isLavaBlock(maid.level().getBlockState(p).getBlock())) {
                        lavaPath = true;
                        break;
                    }
                }
                if (lavaPath) {
                    continue;
                }
                // 早期内部：威胁 = 敌对生物 + 对女仆/主人带仇恨的中立生物（isThreat）
                int monsters = maid.level().getEntitiesOfClass(Mob.class,
                        new net.minecraft.world.phys.AABB(probe).inflate(3.0),
                        m -> m instanceof LivingEntity && com.maidsmart.dialogue.PerceptionManager.isThreat((LivingEntity) m, maid)).size();
                // 怪物越少分越高；有威胁时优先偏离威胁方向作为平局加分
                double score = 20.0 - monsters * 5.0;
                double dot = 0;
                if (threat != null) {
                    dot = (dx * (maid.getX() - threat.getX())
                            + dz * (maid.getZ() - threat.getZ())) / 8.0;
                }
                if (score > bestScore || (score == bestScore && dot > 0)) {
                    bestScore = score;
                    bestDx = dx;
                    bestDz = dz;
                }
            }
        }
        return new int[] { bestDx, bestDz };
    }

    /**
     * 早期内部十七：拆掉逃跑方向上挡路的【自己搭的战斗方块】（身体+头部高度，
     * 前方 1~2 格）。只拆 COMBAT_PLACED 表里登记过的（自然地形/玩家建筑绝不碰）；
     * 拆除掉落走 reclaimToMaid 口径（开着进背包，否则落地）。返回 true = 拆了东西。
     */
    private boolean breakBlockingCombatBlocks(EntityMaid maid, int dx, int dz) {
        boolean broke = false;
        try {
            if (!(maid.level() instanceof ServerLevel sl)) {
                return false;
            }
            int y = maid.blockPosition().getY();
            for (int s = 1; s <= 2; s++) {
                int bx = (int) Math.floor(maid.getX()) + dx * s;
                int bz = (int) Math.floor(maid.getZ()) + dz * s;
                for (int dy = 0; dy <= 1; dy++) { // 脚部+头部
                    BlockPos p = new BlockPos(bx, y + dy, bz);
                    if (!isCombatPlaced(sl, p)) {
                        continue;
                    }
                    var state = sl.getBlockState(p);
                    if (state.isAir()) {
                        continue;
                    }
                    sl.levelEvent(2001, p, net.minecraft.world.level.block.Block.getId(state));
                    if (com.maidsmart.config.MaidSmartConfig.BRIDGE_RECLAIM_TO_MAID.get()) {
                        // 早期内部五百九十八：回收口径统一走 PlacedBlockTracker.reclaimDrops
                        // （自己放下去的方块整体还她——萤石不再变萤石粉，见该方法注释）
                        java.util.List<net.minecraft.world.item.ItemStack> drops =
                                com.maidsmart.task.PlacedBlockTracker.reclaimDrops(state, sl, p);
                        EntityMaid nearest = com.maidsmart.task.BridgeUpBehavior.findNearestMaidPublic(sl, p);
                        boolean handed = false;
                        if (nearest != null && !drops.isEmpty()) {
                            try {
                                net.neoforged.neoforge.items.wrapper.CombinedInvWrapper inv = nearest.getAvailableInv(true);
                                for (net.minecraft.world.item.ItemStack stack : drops) {
                                    if (stack.isEmpty()) {
                                        continue;
                                    }
                                    net.minecraft.world.item.ItemStack remain =
                                            net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, stack, false);
                                    if (!remain.isEmpty()) {
                                        net.minecraft.world.level.block.Block.popResource(sl, p, remain);
                                    }
                                }
                                handed = true;
                            } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
                            }
                        }
                        if (!handed && !drops.isEmpty()) {
                            for (net.minecraft.world.item.ItemStack stack : drops) {
                                net.minecraft.world.level.block.Block.popResource(sl, p, stack);
                            }
                        }
                    } else {
                        net.minecraft.world.level.block.Block.dropResources(state, sl, p, sl.getBlockEntity(p));
                    }
                    sl.setBlock(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    // 从追踪表移除（已物理拆除）——早期内部四十二：PlacedBlockTracker
                    // 无公开 remove；物理已拆除后到期扫描会因方块非空校验跳过（destroy
                    // 前有 state.isAir 检查），表内残留条目由 clearAll/到期流程自然清理
                    broke = true;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return broke;
    }

    /**
     * 逃跑路径预判（早期内部 保留给 bridgeStep 内部使用场景，此处不再直接调用）。
     * 前方 2 格非空（墙）即视为需要搭台阶翻越——已由 bridgeStep 的情况 A 覆盖。
     */

    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long gameTime) {
        // 早期内部（轻量级自保，落地水格式）：常驻检查器永不停止——会话进出
        // 由 tick 内部维护（sessionActive + PRESERVE_TAG），非会话 tick 零干预
        // TD-10：总开关也在 canStillUse 里问——关掉开关即刻停（环境/低血两个总闸都关才停）。
        return envEnabled() || lowHpEnabled();
    }

    /** 两个总闸都关掉时行为被停用：把会话标记与搭高状态一起清掉，避免永久让位排班/参战。 */
    @Override
    protected void stop(ServerLevel level, EntityMaid maid, long gameTime) {
        try {
            this.sessionActive = false;
            this.sessionFromLowHp = false;
            ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData()
                    .putBoolean(PRESERVE_TAG, false);
            MOVING_SURVIVE.remove(maid.getUUID());
            this.pillarBaseY = -1;
            this.forcedPillar = false;
            this.pillarThreatY = Integer.MIN_VALUE;
            this.pillarLocked = false;
            this.walkOnTicks = 0;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        super.stop(level, maid, gameTime);
    }

    /**
     * 早期内部：退出自保（血恢复）时传送回主人身边。
     * 早期内部：按玩家确认——血机制解除自保后的【第一件事】就是定位主人并传送过去：
     * 只要不在主人 5 格内就传送（无论远近、无论主人身边是否有怪——血已恢复到 70%，
     * 传过去帮忙/护卫主人，不再自己慢慢走回去）；仅保留传送冷却防反复连传。
     */
    private void teleportHomeOnExit(EntityMaid maid, boolean ignoreCooldown) {
        try {
            // 【R1118】航图「飞过去」期间不归位：传送会打断这一趟，也可能 unRide 甩下绳子上的玩家
            if (com.maidsmart.patrol.MaidTravelTarget.active(maid)) {
                return;
            }
            LivingEntity owner = maid.getOwner();
            if (owner == null) {
                return;
            }
            // 早期内部八十三：主人已死亡（尸体停在死亡地点等待重生）不传——
            // 旧版会把自保结束的女仆直接拽到主人尸体旁（反馈实测"女仆传到了
            // 死亡地点而不是重生点"的元凶）；home 看家钉死同样不传。
            // 复活后由跟随/一键集合链路自然归队。
            // 早期内部八百零三：建造/指标石临时搭建中一并让位（属非玩家意愿的自动传送，
            // 会把她从工地拽走；见 MaidBuildBehavior.homeInert）。
            if (!owner.isAlive() || maid.isHomeModeEnable()
                    || com.maidsmart.build.MaidBuildBehavior.homeInert(maid)) {
                return;
            }
            // 早期内部七百一十八【issue #31】：她自己坐下/蹲着（玩家明确停放）时不传。
            if (shouldSkipTeleportForParked(maid)) {
                return;
            }
            // 早期内部八百五十八【交战中不把她拽走】：退出自保的归位传送旧口径是
            // "不在主人 5 格内就传"（无论有没有怪）——战斗里血量一上一下就被反复传送
            // 回主人身边，反馈"距离稍微拉远就回传主人，频率很高"，而且这一传会打断
            // 她正在打的跳劈。战斗交还给战术：有活的非友方目标就不传；目标消失/脱战后
            // 下一次退出照常归位（原"恢复即支援"语义在真正脱战时不变）。
            if (FriendlyFireGuard.isEngaged(maid)) {
                return;
            }
            double dx = maid.getX() - owner.getX();
            double dz = maid.getZ() - owner.getZ();
            if (dx * dx + dz * dz < 25.0) {
                return; // 已在主人 5 格内（就在身边，不用传）
            }
            long now = maid.level().getGameTime();
            // 早期内部三百六十二：同 teleportHome——尝试间隔 5 秒 + 成功后完整冷却，
            // 退出传送与自保传送共用一套防连传闸。
            // 早期内部三百七十八：解除自保的归位传送是每场一次的收尾动作 →
            // ignoreCooldown=true 绕过双冷却闸（否则上一场传送的 30 秒长冷却
            // 会把"解除即归位"静默吞掉）；会话已结束不存在连传，防连传闸
            // 仍护着会话内的保命传送。
            if (!ignoreCooldown) {
                if (now - this.lastTeleportTime < 100) {
                    return;
                }
                if (now - this.lastTeleportSuccessTime < teleportCooldown()) {
                    return;
                }
            }
            // 早期内部二百零五（反馈："女仆会无条件传送，不管主人周围是否有合法方块。
            // 玩家飞到高空中女仆传送直接摔死了"）：旧版 setPos(owner.x,owner.y,owner.z)
            // 直传主人【坐标】——主人飞行/悬空（创造飞行、鞘翅、站平台边缘）时女仆被
            // 扔进半空直接坠落摔死。复用拉回/跨维跟随同款安全落点判定：主人身边 16 格
            // 内（下 16/上 12 + 水平环 r≤3）找到可站立格才传；找不到（主人悬空/虚空边缘）
            // → 本次不传，等她落地后由跟随/拉回链路自然归队——宁可她走回来，不冒险。
            if (!(owner.level() instanceof net.minecraft.server.level.ServerLevel ownerLevel)) {
                return;
            }
            net.minecraft.core.BlockPos stand = com.maidsmart.follow.MaidChunkLoadManager
                    .findStandNear(ownerLevel,
                            new net.minecraft.core.BlockPos((int) Math.floor(owner.getX()),
                                    (int) Math.floor(owner.getY()),
                                    (int) Math.floor(owner.getZ())));
            if (stand == null) {
                LOGGER.info("self preserve exit teleport skipped (no stand near owner): maid={} ownerY={}",
                        maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                        String.format("%.1f", owner.getY()));
                return;
            }
            // 早期内部四百四十二：重锤跃起中禁止自保归位传送——她可能正跳向目标，
            // 被拽回主人身边 = 猛击白跳（反馈："重锤空中状态禁止传送"）。
            // 跃起最长 5 秒（MAX_AIR_TICKS）自动收尾，下一 tick 就恢复正常。
            if (MaidMaceSmashBehavior.isAirborne(maid)) {
                return;
            }
            maid.teleportTo(ownerLevel, stand.getX() + 0.5, stand.getY(),
                    stand.getZ() + 0.5, java.util.Collections.emptySet(),
                    owner.getYRot(), owner.getXRot());
            maid.fallDistance = 0.0f;
            this.lastTeleportTime = now;
            this.lastTeleportSuccessTime = now; // 早期内部三百六十二：成功传送记长冷却
            // 早期内部七百一十七【issue #27】：跨维传送后补属性表包（客户端血上限只来自那一包）
            com.maidsmart.command.MaidResyncCommand.scheduleAttributeResend(maid);
            // 早期内部：播报 60 秒限频——5 秒传送冷却会反复触发"回到身边"播报刷屏
            if (now - this.lastHomeAnnounceTick >= 1200) {
                this.lastHomeAnnounceTick = now;
                maid.getChatBubbleManager().addTextChatBubble("我回到主人身边了，先缓缓……");
            }
            LOGGER.info("self preserve exit teleport: maid={} -> owner dist={}",
                    maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                    String.format("%.1f", Math.sqrt(dx * dx + dz * dz)));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /** 吃背包里的治疗食物（真实进食：食物效果+声音+粒子） */
    private boolean eatHealingFood(EntityMaid maid) {
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack stack = inv.getStackInSlot(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (!this.isHealFood(stack.getItem())) {
                continue;
            }
            // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
            if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
            ItemStack taken = inv.extractItem(i, 1, false);
            if (taken.isEmpty()) {
                continue;
            }
            // 早期内部五百七十九：冷却中的食物跳过（遗物类食物自己不消耗，见 MaidMealBridge）
            if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(maid, taken)) {
                net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, taken, false);
                continue;
            }
            // 真实进食：应用食物属性（金苹果=吸收+再生，熟食=饱食）
            // 早期内部五百七十九：改走**物品自己的 finishUsingItem**（普通食物与旧版 eat() 等价，
            // "吃完不消失"的遗物类不会被手搓消耗毁掉）；没被消耗就放回背包并继续找下一种
            if (com.maidsmart.combat.MaidMealBridge.eatByItemLogic(maid, taken) == 0) {
                net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, taken, false);
                continue;
            }
            return true;
        }
        // 治疗食物兜底：只扫 HEAL_FOODS（金苹果等珍贵资源走 useGoldenApple 专档）
        return false;
    }

    /** 早期内部：回血资源阶梯（无威胁/威胁 8 格外安全距离，前一档失败才下一档）——
     *  增益药水(再生持续回血省瓶) → 治疗药水(瞬间) → 金苹果/附魔金苹果(珍贵资源最后)
     *  → 食物(饱食)。每档缺物品由各档方法内部提示（治疗/金苹果/食物），
     *  与岩浆/着火"阶梯判定"同思想：前级有结果（成功/失败）才轮到下一档。 */
    private void tryHealLadder(EntityMaid maid) {
        if (angelPostStunHealLocked(maid)) {
            return; // R1780：定身刚解控的 3 秒内不进食/喝药，避免把定身窗口的伤害一口补回去
        }
        if (this.hpRatio(maid) >= 0.5f) {
            return; // 血量够，不喝
        }
        // 早期内部g7【CD 规则】：CD 按药水种类记（= 药水时长）——CD 内同种不喝、
        // 其他种照喝；瞬间治疗短 CD 可连喝。各喝药方法内部自管 CD。
        if (this.useBeneficialPotion(maid, MaidSupportPolicy.Ctx.HEAL) < 0
                && !this.useHealingPotion(maid)
                && !this.useGoldenApple(maid)
                && this.healCooldown <= 0 && this.eatHealingFood(maid)) {
            this.healCooldown = healCooldown();
        }
    }

    /** 早期内部：威胁中的即时回血阶梯（不打断搭方块/反击）——治疗药水 → 金苹果
     * （被围殴时只做即时动作，不吃食物/增益——回血慢的档留给安全距离） */
    private void tryInstantHeal(EntityMaid maid) {
        if (angelPostStunHealLocked(maid)) {
            return; // R1780：定身刚解控的 3 秒内不进食/喝药
        }
        if (this.hpRatio(maid) < 0.5f) {
            // 早期内部g7：CD 内部自管（治疗短 CD 可连喝、金苹果短 CD）
            if (!this.useHealingPotion(maid)) {
                this.useGoldenApple(maid);
            }
        }
    }

    /** R1780：风灵/夺器定身刚结束的 3 秒内，天使不自愈——否则解控瞬间一口金苹果/药水
     *  会把定身窗口打掉的血量直接补回去。 */
    private static boolean angelPostStunHealLocked(EntityMaid maid) {
        return maid instanceof EntityBulletAngel angel && angel.isPostStunHealLocked();
    }

    /**
     * 【R1251】交战时自己喝增益药水（常驻，与自保会话解耦）。
     * <p>附近有真正敌对的目标、或脑里有攻击目标时，按种类喝力量/迅捷/再生；
     * 喝药不占移动、不打断攻击，同种 CD 等于药水时长；每 20 tick 扫一次。
     */
    private void tickCombatBuff(EntityMaid maid) {
        if (!lowHpHeal()) {
            return;
        }
        if (this.combatBuffScanCd-- > 0) {
            return;
        }
        this.combatBuffScanCd = 20;
        try {
            boolean threatened = maid.getTarget() != null || !maid.level().getEntitiesOfClass(
                    net.minecraft.world.entity.Mob.class, maid.getBoundingBox().inflate(12.0D),
                    m -> m.isAlive() && com.maidsmart.dialogue.PerceptionManager.isThreat(m, maid)).isEmpty();
            if (!threatened) {
                return;
            }
            this.useBeneficialPotion(maid, MaidSupportPolicy.Ctx.BUFF);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            // 跑在女仆主 tick 里：任何异常都不能抛穿
        }
    }

    private void tickAirborneSelfMedication(EntityMaid maid) {
        if (angelPostStunHealLocked(maid)) {
            return; // R1780：定身刚解控的 3 秒内不走空中补血/增益
        }
        if (!lowHpHeal()) {
            return;
        }
        float hp = this.hpRatio(maid);
        if (hp < 0.5f) {
            if (!this.useHealingPotion(maid) && !this.useGoldenApple(maid)
                    && this.healCooldown <= 0 && this.eatHealingFood(maid)) {
                this.healCooldown = healCooldown();
            }
            return; // 先补血，下一拍再考虑增益
        }
        LivingEntity target = maid.getTarget();
        if (target == null) {
            // 空袭/飞行链路把目标写在 brain 的 ATTACK_TARGET，实体层 target 不一定有
            target = maid.getBrain().getMemory(
                    net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET).orElse(null);
        }
        if (target != null && target.isAlive()) {
            this.useBeneficialPotion(maid, MaidSupportPolicy.Ctx.BUFF);
            return;
        }
        // 【R1252】还没锁定目标但刚挨过打（5 秒内）——飞行中也先把增益喝上
        AttackerRecord rec = LAST_ATTACKERS.get(maid.getUUID());
        if (rec != null && maid.level().getGameTime() - rec.gameTick() < 100L) {
            this.useBeneficialPotion(maid, MaidSupportPolicy.Ctx.BUFF);
        }
    }

    /** 是否治疗食物：比对 HEAL_FOODS 注册名清单 */
    private boolean isHealFood(Item item) {
        for (String id : HEAL_FOODS) {
            Item candidate = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
            if (candidate != null && candidate == item) {
                return true;
            }
        }
        return false;
    }

    /** 找威胁：优先当前攻击目标，其次最近攻击者，最后最近的敌对怪物（12 格内且可见） */
    private LivingEntity findThreat(EntityMaid maid) {
        LivingEntity target = maid.getTarget();
        if (target != null && target.isAlive() && maid.distanceTo(target) < threatDistance()
                && this.hasSight(maid, target)) {
            return target;
        }
        // 早期内部：最近攻击者（LivingIncomingDamageEvent 记录）——覆盖其他 mod 的
        // 非 Monster 类敌对生物 / 中立反咬 / PVP，5 秒窗口内视为威胁
        AttackerRecord rec = LAST_ATTACKERS.get(maid.getUUID());
        if (rec != null) {
            long now = maid.level().getGameTime();
            if (now - rec.gameTick() < 100L && rec.dim().equals(maid.level().dimension())) {
                net.minecraft.world.entity.Entity e = ((ServerLevel) maid.level()).getEntity(rec.entityId());
                if (e instanceof LivingEntity lv && lv.isAlive()
                        && maid.distanceTo(lv) < threatDistance() && this.hasSight(maid, lv)) {
                    return lv;
                }
                if (e == null || !e.isAlive()) {
                    LAST_ATTACKERS.remove(maid.getUUID()); // 攻击者已死/消失 → 清记录
                }
            } else if (now - rec.gameTick() >= 100L) {
                LAST_ATTACKERS.remove(maid.getUUID()); // 窗口过期 → 清记录
            }
        }
        // 早期内部：威胁扫描从"敌对怪物"扩大为"所有对女仆/主人携带仇恨的生物"
        // （中立反咬/主人被攻击的生物也算，getTarget 判定是 O(1) 字段读，先过滤
        // 再做昂贵的 hasSight raycast，性能不受影响）；Monster 兜底保证不漏判
        List<Mob> mobs = maid.level().getEntitiesOfClass(Mob.class, maid.getBoundingBox().inflate(threatDistance()),
                m -> m.isAlive());
        LivingEntity nearest = null;
        double minDist = Double.MAX_VALUE;
        for (Mob mob : mobs) {
            if (!com.maidsmart.dialogue.PerceptionManager.isThreat(mob, maid)) {
                continue;
            }
            // 早期内部：隔墙/被遮挡的怪不算威胁（避免隔墙恐慌）
            if (!this.hasSight(maid, mob)) {
                continue;
            }
            double dist = maid.distanceTo(mob);
            if (dist < minDist) {
                minDist = dist;
                nearest = mob;
            }
        }
        return nearest;
    }

    /** 早期内部：贴脸（radius 格内）最近的威胁实体——着火分支反击兜底用。
     *  与 findThreat 不同：不要求视线（贴脸默认看得见），只认紧贴身周的
     *  敌对/仇恨生物（isThreat），找不到返回 null */
    private LivingEntity findNearestThreatNearby(EntityMaid maid, double radius) {
        try {
            net.minecraft.world.level.Level level = maid.level();
            LivingEntity best = null;
            double bestDist = Double.MAX_VALUE;
            for (net.minecraft.world.entity.LivingEntity e : level.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class,
                    maid.getBoundingBox().inflate(radius),
                    m -> m != maid && m.isAlive()
                            && com.maidsmart.dialogue.PerceptionManager.isThreat(m, maid))) {
                double d = maid.distanceTo(e);
                if (d < bestDist) {
                    bestDist = d;
                    best = e;
                }
            }
            return best;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return null;
        }
    }

    /**
     * 早期内部：以某个实体（女仆/主人）为中心、圆半径 radius 内是否【可见】的威胁。
     * 与 findThreat 的可见性判定一致（raycast 隔墙不算）——用于传送回主人的
     * 安全闸：主人身边无可见威胁才放行传送。
     * 早期内部：威胁 = 敌对生物 + 对女仆/主人带仇恨的中立生物（isThreat）。
     */
    private static boolean anyVisibleMonsterAround(LivingEntity center, double radius) {
        List<Mob> mobs = center.level().getEntitiesOfClass(Mob.class,
                center.getBoundingBox().inflate(radius), m -> m.isAlive());
        for (Mob mob : mobs) {
            // 早期内部三百四十六（反馈："只要是 target=主人/女仆的都会被额外
            // 列入威胁"）：主人侧判定并入行为化口径——center 是主人（非女仆）时
            // 旧版只认 Monster 类型，发狂的狼/魔改生物站在主人身边时传送安全闸
            // 恒放行（传过去又被咬）。锁定 center 的任意 Mob 都算威胁。
            boolean threat;
            if (center instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
                threat = com.maidsmart.dialogue.PerceptionManager.isThreat(mob, maid);
            } else {
                threat = mob instanceof Monster || isTargetingCenter(mob, center);
            }
            if (!threat) {
                continue;
            }
            if (!SelfPreservationBehavior.hasSight(center, mob)) {
                continue; // 隔墙/被遮挡的不算（与威胁判定一致）
            }
            return true;
        }
        return false;
    }

    /** 早期内部三百四十六：center（主人）侧的行为化威胁——mob 正在锁定
     *  center 本人或 center 的任意女仆（getTarget 判定，不看类型接口） */
    private static boolean isTargetingCenter(Mob mob, LivingEntity center) {
        try {
            if (mob instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid) {
                return false; // 女仆之间不打
            }
            LivingEntity t = mob.getTarget(); // getTarget
            if (t == null) {
                return false;
            }
            if (t == center) {
                return true;
            }
            return t instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid tm
                    && tm.getOwner() == center;
        } catch (Throwable ex) {
             com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ex); return false;
        }
    }

    /**
     * <p>早期内部八百零五【穿墙锁敌】：这里就是全局唯一的视线收口——全模组 15 处索敌/出手
     * 判定都走这一条。戴着「大运」在飞的女仆，如果直线上挡路的方块**她本来就会撞开**
     * （{@link com.maidsmart.accessory.DaYunBreaker#canPhaseThrough}：硬度在阈值内、非容器），
     * 那这道视线就算通——见 {@link com.maidsmart.accessory.DaYunWallPhase}。
     * 撞不开的（基岩/屏障/黑曜石/自家箱子）照样挡住。
     * <p>**只放宽实体版，不放宽坐标版**：坐标版唯一的调用方是飞行跟随的"起飞前有没有山挡着"， 那道门禁防的是贴着山壁顶，与锁敌无关，跟着放宽反而会让她一头扎进山里。
     */
    public static boolean hasSight(LivingEntity from, LivingEntity other) {
        try {
            net.minecraft.world.phys.Vec3 feet = other.position();
            double h = Math.max(0.4D, other.getBbHeight());
            // R1363：只测一个「脚下 +1.2」的旧口径对矮个子目标不友好——从高空俯视时那条射线
            // 常常擦着它的头顶/脚边过去。脚踝、身体中心、眼睛三个点任一通畅就算看得见。
            for (double dy : new double[]{0.2D, h * 0.5D, Math.min(1.62D, h - 0.1D)}) {
                if (sightRay(from, feet.add(0.0D, dy, 0.0D))) {
                    return true;
                }
            }
            net.minecraft.world.phys.Vec3 to = feet.add(0.0D, h * 0.5D, 0.0D);
            return com.maidsmart.accessory.DaYunWallPhase.active(from)
                    && com.maidsmart.accessory.DaYunWallPhase.canSeeThrough(from, to);
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", e); return true;
        }
    }

    /**
     * 【为什么要它】飞行跟随的"坐标档"（{@code /maid_smart elytra_goto <x> <y> <z>}，取自
     * 粉丝 外模作者 的「鞘翅赶路」分支）要追的是**一个坐标**，没有实体可以传给上面那条
     * 重载。行为里"起飞前先看有没有方块挡住"这道门禁是必须留的（不然她会贴着山壁一直顶），
     * 所以把判定抽成坐标版，两条重载共用同一份实现——**不允许各写一份 raycast**，
     * 否则"实体档能飞、坐标档不能飞"这种分裂迟早出现（本仓踩过同类）。
     * 口径与实体版逐字一致：眼高 +1.2 → 眼高 +1.2，只挡 COLLIDER 方块、不看流体。
     */
    public static boolean hasSight(LivingEntity from, net.minecraft.world.phys.Vec3 to) {
        return sightRay(from, to.add(0.0D, 1.2D, 0.0D));
    }

    /** 唯一的一份 raycast：起点 = 她的脚 +1.2（胸口），只挡 COLLIDER 方块、不看流体 */
    private static boolean sightRay(LivingEntity from, net.minecraft.world.phys.Vec3 to) {
        try {
            net.minecraft.world.level.ClipContext ctx = new net.minecraft.world.level.ClipContext(
                    from.position().add(0.0, 1.2, 0.0),
                    to,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, from);
            net.minecraft.world.phys.BlockHitResult hit = from.level().clip(ctx);
            return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", e); return true;
        }
    }

    /** 早期内部：某格（及脚下）是否危险方块
     *  早期内部：改用 getKey 注册名比较——不再依赖 net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue
     *  （疑似偶发返回 null 导致岩浆/火等危险方块不被识别，逃跑时径直走进岩浆） */
    private boolean hasDangerAt(net.minecraft.world.level.Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        BlockState below = level.getBlockState(pos.offset(0, -1, 0));
        return isDangerBlock(state.getBlock()) || isDangerBlock(below.getBlock());
    }

    /** 早期内部：是否为危险方块（注册名比较，不查 getValue） */
    private static boolean isDangerBlock(net.minecraft.world.level.block.Block b) {
        net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b);
        if (key == null) {
            return false;
        }
        String id = key.toString();
        for (String d : DANGER_BLOCKS) {
            if (id.equals(d)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 早期内部：搭方块边缘保护——照搬玩家潜行防掉落效果（挖矿 pillarGuard 同款）：
     * 脚下是实心支撑时，把实体中心钳制到支撑方块中心的 ±(0.5 - 碰撞箱半宽) 内。
     * 只钳位置、不改速度（移速不变），防止搭高/逃跑移速过快时冲出方块边缘飞出去。
     */
    private void edgeGuard(EntityMaid maid) {
        BlockPos feet = maid.blockPosition();
        BlockPos under = feet.offset(0, -1, 0);
        BlockPos support = null;
        if (maid.level().getBlockState(under).isRedstoneConductor(maid.level(), under)) {
            support = under;
        } else {
            // 早期内部：脚下悬空 → 查 4 个斜下对角支撑（从垫块边缘滑落瞬间仍被
            // 钳住——旧版脚下无支撑直接 return，"搭方块中途防跌落没生效"的根因：
            // 滑出边缘那一刻脚下已无支撑，edgeGuard 立即失效，人就掉下去了）
            for (int dx = -1; dx <= 1 && support == null; dx += 2) {
                for (int dz = -1; dz <= 1 && support == null; dz += 2) {
                    BlockPos diag = feet.offset(dx, -1, dz);
                    if (maid.level().getBlockState(diag).isRedstoneConductor(maid.level(), diag)) {
                        support = diag;
                    }
                }
            }
            if (support == null) {
                return; // 完全无支撑（真悬空）→ 不管
            }
        }
        double halfW = maid.getBbWidth() / 2.0;
        double limit = Math.max(0.05, 0.5 - halfW);
        double cx = support.getX() + 0.5;
        double cz = support.getZ() + 0.5;
        double x = maid.getX();
        double z = maid.getZ();
        double nx = Math.max(cx - limit, Math.min(cx + limit, x));
        double nz = Math.max(cz - limit, Math.min(cz + limit, z));
        if (nx != x || nz != z) {
            maid.setPos(nx, maid.getY(), nz);
        }
    }

    /** 早期内部：身体中心是否卡进实心满块（窒息判定，antiSuffocate / envDangerSoft 共用） */
    private static boolean bodyInSolid(EntityMaid maid) {
        net.minecraft.world.phys.AABB box = maid.getBoundingBox();
        double cy = box.minY + (box.maxY - box.minY) * 0.5; // 身体中心高度（半身）
        BlockPos mid = new BlockPos((int) Math.floor(maid.getX()),
                (int) Math.floor(cy), (int) Math.floor(maid.getZ()));
        BlockState st = maid.level().getBlockState(mid);
        return !st.isAir() && st.isRedstoneConductor(maid.level(), mid);
    }

    /** 早期内部：头部中心是否卡进实心满块（真正窒息判定——envDangerSoft 用）。
     *  与 bodyInSolid 的区别：只卡下半身（被推挤进墙/半身在方块里）不算窒息，
     *  不会误触发整场自保；antiSuffocate 兜底仍用 bodyInSolid（挪位置无害） */
    private static boolean headInSolid(EntityMaid maid) {
        net.minecraft.world.phys.AABB box = maid.getBoundingBox();
        double hy = box.minY + (box.maxY - box.minY) * 0.9; // 头部高度
        BlockPos head = new BlockPos((int) Math.floor(maid.getX()),
                (int) Math.floor(hy), (int) Math.floor(maid.getZ()));
        BlockState st = maid.level().getBlockState(head);
        return !st.isAir() && st.isRedstoneConductor(maid.level(), head);
    }

    /** 早期内部：背包是否有水桶（仅判定不消耗——与落地水一致）。
     *  早期内部b：也查【主手/副手】——主人把水桶"给"女仆时可能装备在手上
     *  （实测"给了水桶但不用水灭火"的一半原因：水桶在手不在背包）
     *  早期内部：改用 getKey 注册名比较——不再依赖 net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue
     *  （疑似 getValue 偶发返回 null 导致"主手 water_bucket 却说没招了"）；
     *  getKey 从 Item 实例直接映射注册名，已注册物品必非 null，更可靠 */
    private boolean hasWaterBucket(EntityMaid maid) {
        // 双手 / 背包（含压缩盒）/ 额外容器（精妙背包、旅行者背包）一起看。
        return com.maidsmart.tool.MaidExtraContainer.any(maid,
                SelfPreservationBehavior::isWaterBucketItem);
    }

    /** 早期内部：是否为水桶（注册名比较，不查 getValue） */
    private static boolean isWaterBucketItem(net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
        return key != null && "minecraft:water_bucket".equals(key.toString());
    }

    /** 早期内部：临时放水（击退搭高缓冲 / 岩浆灭火 / 着火灭火）——自身格可替换
     *  则放自身格，否则放上方格；3 秒后由 tickRecoverWater 收回，水桶不消耗
     *  （与落地水一致）。
     *  标志，canOcclude()（1 参 canBeReplaced）对岩浆/水恒为 false；旧版只认
     *  canOcclude() → 没垫方块时站在岩浆里"自身格 + 上方格都是岩浆"判定不可放 →
     *  永远倒不出水（"包里有水桶却不自救"的根因）。现在空气 / 可替换 / 液体
     *  都允许倒水——直接用水替换脚下的岩浆。
     *  头顶被实心堵住的场景：上方 2 格放水，水流下来淋到身上灭火）。 */
    private boolean canPourWaterAt(net.minecraft.world.level.Level level, BlockPos pos) {
        BlockState st = level.getBlockState(pos);
        // 早期内部：canOcclude（0 参）是 isSolid（有碰撞），不是 canBeReplaced！
        // 旧版 `st.isAir() || st.canOcclude()` 把实心方块当"可替换"（植物/火把
        // isSolid=false 反而判不可倒）→ 岩浆自救方向反了。非实心（空气/植物/
        // 火把位/岩浆/水）都可被水替换，直接 !isSolid 覆盖全部。
        return !st.canOcclude();
    }

    /** 早期内部：放水成功日志节流（每女仆 10 秒一次，防每 tick 刷屏） */
    private static final java.util.Map<String, Long> WATER_LOG_CD =
            new java.util.concurrent.ConcurrentHashMap<>();

    private void placeClutchWater(EntityMaid maid) {
        try {
            // 早期内部b【着火不用水桶修复】：旧水未收回时【先收旧再放新】——
            // 岩浆分支放的水在岩浆那边（waterPos != null），着火分支直接跳过 →
            // 火一直烧（"逃出岩浆后乱跑不灭火"的根因之一）。灭火需要水在
            // 自己脚下，旧水位置不对就立即收掉重放。
            if (this.waterPos != null) {
                this.recoverWaterNow(maid);
            }
            net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) maid.level();
            // 早期内部：原版静态引用（不依赖 Forge 注册表 getValue）
            net.minecraft.world.level.block.Block water = net.minecraft.world.level.block.Blocks.WATER;
            BlockPos pos = maid.blockPosition();
            // 早期内部一百四十六：下界彻底不用水（
            //
            // 在下界只是看起来在乱放水：水瞬间蒸发、灭火无效。恢复 早期内部 设计：
            // 下界跳过水桶，流转抗火/末影珍珠/逃跑。此守卫是双保险——调用侧
            // （fireBucketStep）已加 !isNether，这里再拦一道防未来调用点遗漏。
            if (isNether(maid)) {
                return;
            }
            // 早期内部：位置候选链——自身 → 上方 1 → 上方 2（屋檐下头顶被堵的
            // 场景上方 2 格放水，水流下来淋到身上）
            // 早期内部：头顶优先（玩家规范"在自己头顶位置生成一滩水"）——
            // 上方 1 → 自身 → 上方 2（屋檐下头顶被堵的场景上方 2 格放水兜底）
            for (int up : new int[]{1, 0, 2}) {
                BlockPos cand = pos.offset(0, up, 0);
                if (this.canPourWaterAt(level, cand)) {
                    level.setBlock(cand, water.defaultBlockState(), 3);
                    this.waterPos = cand;
                    this.waterPlacedTick = level.getGameTime();
                    // 早期内部：放水成功诊断（节流 10 秒）——确认放水真的执行了
                    long gt2 = level.getGameTime();
                    Long lastLog = WATER_LOG_CD.get(maid.getUUID().toString());
                    if (lastLog == null || gt2 - lastLog > 200) {
                        WATER_LOG_CD.put(maid.getUUID().toString(), gt2);
                        LOGGER.info("placeClutchWater ok: maid={} waterAt={}",
                                maid.getDisplayName() != null ? maid.getDisplayName().getString() : "?",
                                cand);
                    }
                    return;
                }
            }
            // 早期内部：放水失败诊断——候选格（上1/自身/上2）全不可放水时的
            // 具体状态，定位"有水桶却放不出水"的根因
            LOGGER.info("placeClutchWater fail: maid={} y={} up1={} self={} up2={}",
                    maid.getDisplayName() != null ? maid.getDisplayName().getString() : "?",
                    pos.getY(),
                    this.canPourWaterAt(level, pos.offset(0, 1, 0)),
                    this.canPourWaterAt(level, pos),
                    this.canPourWaterAt(level, pos.offset(0, 2, 0)));
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", e); // 早期内部：放水异常诊断（不再静默吞）
            LOGGER.info("placeClutchWater error: {} {}",
                    e.getClass().getSimpleName(),
                    e.getMessage() != null ? e.getMessage() : "");
        }
    }

    /** 早期内部b：立即收回当前的水（若该位置还是水）——placeClutchWater 重放前用 */
    private void recoverWaterNow(EntityMaid maid) {
        if (this.waterPos == null) {
            return;
        }
        try {
            net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) maid.level();
            // 早期内部：原版静态引用（不依赖 Forge 注册表 getValue）
            net.minecraft.world.level.block.Block water = net.minecraft.world.level.block.Blocks.WATER;
            net.minecraft.world.level.block.Block air = net.minecraft.world.level.block.Blocks.AIR;
            BlockState st = level.getBlockState(this.waterPos);
            if (water != null && st.getBlock() == water) {
                level.setBlock(this.waterPos,
                        air != null ? air.defaultBlockState() : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        this.waterPos = null;
    }

    /** 早期内部：每 tick 检查——临时放水满 3 秒（60 tick）收回（早期内部：1 秒 → 3 秒，
     *  反馈"放下的水应该 3 秒后自动消失"） */
    private void tickRecoverWater(EntityMaid maid) {
        if (this.waterPos == null) {
            return;
        }
        try {
            if (maid.level().getGameTime() - this.waterPlacedTick < 60) {
                return;
            }
            net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) maid.level();
            // 早期内部：原版静态引用（不依赖 Forge 注册表 getValue）
            net.minecraft.world.level.block.Block water = net.minecraft.world.level.block.Blocks.WATER;
            net.minecraft.world.level.block.Block air = net.minecraft.world.level.block.Blocks.AIR;
            BlockState st = level.getBlockState(this.waterPos);
            if (water != null && st.getBlock() == water) {
                level.setBlock(this.waterPos,
                        air != null ? air.defaultBlockState() : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
            }
            this.waterPos = null;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /**
     * 早期内部 防窒息兜底（早期内部一千〇八 起头也管）：每 tick 检测"身体中心"或
     * "头部中心"所在格是否为实心满块——是则说明她卡进了方块（搭方块后位移滞后 /
     * 放偏 / 被推挤 / 活塞把方块推到头格），直接改位置把人挪出去。
     * {@link #escapeSuffocation} 是共享实现：自保、挖矿、伐木、搭路四条链路都调它。
     */
    private void antiSuffocate(EntityMaid maid) {
        escapeSuffocation(maid);
    }

    /** 早期内部一千〇八（issue #41）：头/身卡进方块时的脱出动作。
     *  旧版只看身体中心——头格被方块压住时身体中心仍在空气，一点反应都没有，
     *  只能一直吃 in_wall 伤害（反馈："头部所在格被方块压窒息后没能触发窒息保护"）。
     *  现在：① 头/身任一格命中就出手；② 只有脚下格实心、头顶空着时先抬到方块顶面
     *  （早期内部一千〇一十，见 {@code liftOntoFeetBlock}）；③ 其余情况横移一格到能放下
     *  整只碰撞箱的列（头顶被压时继续往上顶只会顶进那个方块）；④ 横移无路、且身体
     *  中心确实在实心块里，才退回旧版"顶到方块顶面"。 */
    public static void escapeSuffocation(EntityMaid maid) {
        try {
            if (maid == null || maid.level().isClientSide()) {
                return;
            }
            boolean body = bodyInSolid(maid);
            boolean head = headInSolid(maid);
            if (!body && !head) {
                return; // 半身/头都不在实心块里（楼梯台阶不算卡住）
            }
            if (body && !head && liftOntoFeetBlock(maid)) {
                return;
            }
            if (shiftOutOfSolid(maid)) {
                long now = maid.level().getGameTime();
                Long last = SHIFT_LOG_AT.get(maid.getUUID());
                if (last == null || now - last >= 100L) {
                    SHIFT_LOG_AT.put(maid.getUUID(), now);
                    com.maidsmart.tool.PromaidLog.log("窒息", com.maidsmart.tool.PromaidLog.nameOf(maid)
                            + " 头部/身体卡进方块，已横移一格脱出");
                }
                return;
            }
            if (body) {
                net.minecraft.world.phys.AABB box = maid.getBoundingBox();
                double cy = box.minY + (box.maxY - box.minY) * 0.5;
                BlockPos mid = new BlockPos((int) Math.floor(maid.getX()),
                        (int) Math.floor(cy), (int) Math.floor(maid.getZ()));
                double top = mid.getY() + 1.0;
                if (top > box.minY + 0.01) {
                    maid.setPos(maid.getX(), top + 0.02, maid.getZ());
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /** 早期内部一千〇一十：脚下格实心、头格是空气——先抬到脚下那块方块顶面，不要横移。
     *  <p>这是"垫方块把自己垫起来"的中间态：{@code pillarUpStep} 把方块放进她脚下那一格，
     *  原版顶起生效前（或被本兜底抢先看到）她的身体中心就在实心块里。旧版一律先横移，
     *  于是每一行"朝挡路块搭高"后 1 秒内必跟一条"已横移一格脱出"，人从柱子上被挪开、
     *  永远升不上去，4 分钟净高度零变化 = 实机里定住不动的观感。抬升本来就是
     *  垫块要的效果，且一次抬升（脚格变空气）就脱出。
     *  <p>头格或脚上方第二格实心、或有岩浆 → false，交回横移/顶面兜底（低矮洞里的
     *  垫高本来就该失败，横移是唯一出路）。 */
    private static boolean liftOntoFeetBlock(EntityMaid maid) {
        net.minecraft.world.level.Level level = maid.level();
        BlockPos feet = maid.blockPosition();
        BlockPos above = feet.offset(0, 1, 0);
        BlockPos above2 = feet.offset(0, 2, 0);
        if (suffocates(level, above) || suffocates(level, above2)
                || lavaAt(level, above) || lavaAt(level, above2)) {
            return false;
        }
        maid.setPos(maid.getX(), feet.getY() + 1.0, maid.getZ());
        return true;
    }

    /** 早期内部一千〇八：找同高度相邻的一列，整只碰撞箱放得下就挪过去（先找有落脚点的）。 */
    private static boolean shiftOutOfSolid(EntityMaid maid) {
        net.minecraft.world.level.Level level = maid.level();
        BlockPos feet = maid.blockPosition();
        int headDy = Math.max(1, (int) Math.floor(
                maid.getBoundingBox().maxY - maid.getBoundingBox().minY));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int pass = 0; pass < 2; pass++) {
            for (int[] d : dirs) {
                BlockPos nf = new BlockPos(feet.getX() + d[0], feet.getY(), feet.getZ() + d[1]);
                if (suffocates(level, nf) || suffocates(level, nf.offset(0, headDy, 0))
                        || lavaAt(level, nf) || lavaAt(level, nf.offset(0, headDy, 0))) {
                    continue;
                }
                if (pass == 0 && !suffocates(level, nf.offset(0, -1, 0))) {
                    continue; // 优先挑脚下有实心落脚点的，避免挪出去就掉
                }
                maid.setPos(nf.getX() + 0.5, maid.getY(), nf.getZ() + 0.5);
                return true;
            }
        }
        return false;
    }

    /** 早期内部一千〇八：该格是否会闷住她（isSuffocating 的实心满块；空气/水/火把/树叶不算） */
    private static boolean suffocates(net.minecraft.world.level.Level level, BlockPos pos) {
        net.minecraft.world.level.block.state.BlockState st = level.getBlockState(pos);
        return !st.isAir() && st.isSuffocating(level, pos);
    }

    /** 早期内部一千〇八：该格是否岩浆（横移脱出时不能把人挪进岩浆） */
    private static boolean lavaAt(net.minecraft.world.level.Level level, BlockPos pos) {
        return level.getBlockState(pos).getFluidState()
                .is(net.minecraft.tags.FluidTags.LAVA);
    }

    /* ============ 早期内部：环境逃生（自然伤害 / 无来源伤害） ============ */

    /** 早期内部：环境逃生链路全失败后的【无物品保命移动】——泡岩浆 → 游向最近
     *  岸边（findLavaEdge）；着火 → 朝主人正常速度走（可收魂符/救火，不逃跑）。
     *  早期内部：溺水/卡墙也纳入让位兜底（溺水继续上浮找空气、卡墙 antiSuffocate
     *  顶出）——"全失败恢复正常状态"后仍保留最低限度的保命移动。
     *  只改移动方向，不做任何物品判定（自救判断已交给其他链路）。 */
    private void giveUpMovement(EntityMaid maid) {
        if (maid.isInLava() && !fireProof(maid)) {
            BlockPos edge = this.findLavaEdge(maid);
            if (edge != null) {
                maid.getNavigation().moveTo(edge.getX() + 0.5,
                        edge.getY(), edge.getZ() + 0.5, 1.0f);
            }
            return;
        }
        if (maid.isOnFire() && !fireProof(maid)) {
            LivingEntity owner = maid.getOwner();
            if (owner != null && owner.isAlive()) {
                double odx = owner.getX() - maid.getX();
                double odz = owner.getZ() - maid.getZ();
                if (odx * odx + odz * odz > 4.0) { // 已贴身边就不用走，让主人收
                    maid.getNavigation().moveTo(owner.getX(), owner.getY(), owner.getZ(), 1.0f);
                }
            }
            return;
        }
        if (maid.isInWater() && maid.getAirSupply() < 60) {
            // 溺水兜底：继续上浮 + 找空气/岸边（与溺水分支同动作，无物品）
            maid.setDeltaMovement(maid.getDeltaMovement().add(0.0, 0.28, 0.0));
            BlockPos air = this.findAirSpot(maid);
            if (air != null) {
                maid.getNavigation().moveTo(air.getX() + 0.5, air.getY(), air.getZ() + 0.5, 1.0f);
            } else {
                BlockPos shore = this.findShore(maid);
                if (shore != null) {
                    maid.getNavigation().moveTo(shore.getX() + 0.5, shore.getY(), shore.getZ() + 0.5, 1.0f);
                }
            }
            return;
        }
        if (this.headInSolid(maid)) {
            this.antiSuffocate(maid); // 卡墙兜底：强制顶出
        }
    }

    /**
     * 火焰瞬时自救（「火焰惊慌」关掉时的保护层）：
     * 只做灭火器 → 水桶 → 末影珍珠这三类瞬时动作，不导航、不停任务、不进自保会话。
     * 火焰惊慌打开时由 {@link #environmentalEscape} 接管，这里不重复执行。
     */
    private void tickFireRescue(EntityMaid maid) {
        try {
            if (!envFireRescue() || envFirePanic()) {
                return;
            }
            if (!maid.isOnFire() || fireProof(maid) || maid.isInWater()) {
                return;
            }
            long now = maid.level().getGameTime();
            if (now < this.fireRescueCd) {
                return;
            }
            this.fireRescueCd = now + 20L; // 1 秒重试；放水/珍珠各自还有自己的冷却
            String what = null;
            if (this.extinguishSelf(maid)) {
                what = "灭火器";
            } else if (!isNether(maid)
                    && com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_BUCKET_LAVA.get()
                    && this.hasWaterBucket(maid)) {
                this.placeClutchWater(maid);
                if (this.waterPos != null) {
                    what = "水桶";
                }
            }
            if (what == null && this.pearlEscapeFromLava(maid)) {
                what = "末影珍珠";
            }
            if (what != null && now - this.lastFireRescueLog >= 100L) {
                this.lastFireRescueLog = now;
                com.maidsmart.tool.PromaidLog.log("自保",
                        com.maidsmart.tool.PromaidLog.nameOf(maid) + " 火焰自救（" + what + "）");
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /** 环境逃生主流程（tick 调用；早期内部 起任何威胁状态下都先执行）。
     *  早期内部 环境逃生阶梯（前级判定有结果后才轮到后级）：
     *    300 岩浆 → 280 着火 → 270 溺水 → 260 卡墙 → 避让（移动层）
     *  岩浆/着火带资源链，全失败 → envGiveUpTick 让位恢复正常状态；
     *  溺水/卡墙每 tick 有移动结果（导航/antiSuffocate），不引入让位；
     *  避让只绕行，排在所有"正在掉血"的逃生之后。 */
    private void environmentalEscape(EntityMaid maid) {
        // 1. 岩浆：触发=进入岩浆，解除=脱离岩浆（早期内部 重写链路）
        //    逃生链：安静走出(1.5s) → 垫方块脱离液面 → 水桶 → 末影珍珠 →
        //          抗火药水 → 金苹果/附魔金苹果 → 物理岸边兜底。
        //    身上已有抗火 → 整条链路直接否定、恢复正常（哪怕走了一半）。
        //    职责分离：本链路只管"脱离岩浆"；身上的火交给下方着火分支处理。
        //（早期内部：改用 isInLava = isInLava——旧 isInWaterOrRain 是 isInWaterOrLava，
        //  站水里也会误进岩浆逃生）
        if (envLava() && maid.isInLava()) {
            // 早期内部：抗火 / 火焰保护饰品随时断开——免疫时岩浆无害，链路否定恢复正常
            if (fireProof(maid)) {
                return;
            }
            BlockPos safe = this.findSafeSpot(maid);
            // 早期内部：能直接走出来（旁边就有实心安全地面）→ 安静走出去——
            // 不播报"掉进岩浆里了！我垫上来！"也不垫方块。旧版只要脚碰到岩浆
            // 流体（isInLava 对浅接触也为 true）就播报+垫高，明明走出去更优，
            // 却没方块时又垫不了（"被烫了只会喊垫上来"的笑话）
            // 早期内部：加时限 + 低血门槛——"安静走出"只对浅接触有效；连续 1.5 秒
            // （30 tick，早期内部：原 3 秒实测太长）还没走出岩浆，说明安全格在对岸/
            // 被隔断，裸奔风险太大；血量已很低（<40%）时也不赌步行，直接转下一步
            if (safe != null && this.walkOutTimer <= 30 && this.hpRatio(maid) >= 0.4f) {
                maid.getNavigation().moveTo(safe.getX() + 0.5,
                        safe.getY(), safe.getZ() + 0.5, 1.0f);
                return;
            }
            // 深陷（找不到安全地面）/ 超时 / 低血 → 垫方块脱离液面
            // 早期内部：岩浆提示（每场一次；自动走系统消息 TTS 朗读）
            if (!this.announcedEnv) {
                this.announcedEnv = true;
                maid.getChatBubbleManager().addTextChatBubble("掉进岩浆里了！我垫上来！");
                // 早期内部b：逃生资源诊断（一次/场）——下次测试直接看出哪项缺失
                try {
                    boolean hasPearl = false;
                    boolean hasFirePot = false;
                    int buildBlocks = 0;
                    net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
                    for (int i = 0; i < inv.getSlots(); i++) {
                        ItemStack s = inv.getStackInSlot(i);
                        if (s.isEmpty()) {
                            continue;
                        }
                        if (s.getItem() == net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                                net.minecraft.resources.ResourceLocation.parse("minecraft:ender_pearl"))) {
                            hasPearl = true;
                        }
                        if (isFireResistPotion(s)) {
                            hasFirePot = true;
                        }
                        if (com.maidsmart.tool.MaidBuildBlockFilter.isUsableBuildBlock(
                                net.minecraft.world.level.block.Block.byItem(s.getItem()),
                                maid.level(), maid.blockPosition())) { // 早期内部七：统一过滤
                            buildBlocks += s.getCount();
                        }
                    }
                    LOGGER.info("lava escape resources: maid={} dim={} bucket={} blocks={} fireResistPot={} pearl={} hp={}%",
                            maid.getDisplayName() != null ? maid.getDisplayName().getString() : "?",
                            maid.level().dimension().location().getPath(),
                            this.hasWaterBucket(maid), buildBlocks, hasFirePot, hasPearl,
                            String.format("%.0f", this.hpRatio(maid) * 100.0f));
                } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
                }
            }
            // 早期内部：垫方块在第二步（玩家规范）——垫成功 = 脱离液面 = 本链路
            // 成功，下一 tick 自然进入着火分支处理身上的火；还在岩浆才轮到水桶等
            // 资源手段（buildCooldown 由 tick 顶部统一递减，这里只置冷却）
            if (this.buildCooldown <= 0) {
                if (this.lavaStepUp(maid)) {
                    this.buildCooldown = 10;
                }
            }
            if (!maid.isInLava()) {
                return; // 已脱离液面——宣布脱离岩浆，成功，交给着火分支灭火
            }
            // 仍在岩浆：水桶 → 末影珍珠 → 抗火药水 → 金苹果/附魔金苹果。
            // 早期内部：统一顺序不分维度（地狱放水瞬间蒸发由 placeWaterOnLava
            // 内部跳过，自然流转到珍珠/抗火）。抗火判定带"将过期"检查（剩余
            // <30 秒视为没有，提前续杯）
            if (!this.placeWaterOnLava(maid)) {
                if (!this.pearlEscapeFromLava(maid) && !hasFireResist(maid)) {
                    if (!this.drinkFireResistPotion(maid)) {
                        this.throwFireResistPotion(maid);
                    }
                }
                if (!hasFireResist(maid)) {
                    this.eatGoldenAppleForFire(maid);
                }
            }
            // 早期内部：链路全失败（任一资源手段都没成功）→ 播报"我没招了"，
            // 交回自保机制（下面 findLavaEdge 物理移动兜底继续游向岸边，不站桩）
            // 早期内部：记录让位时间戳——5 秒内恢复正常状态、判断丢给其他链路
            //（自保战斗/传送/战术），5 秒后仍危险再试环境逃生
            if (!this.resourceUsed) {
                this.announceNoResource(maid);
                this.envGiveUpTick = maid.level().getGameTime();
            }
            // 早期内部【女仆烧死修复】：资源手段全失败后的【物理逃离兜底】——
            // 背包空（没水桶/方块/药水/珍珠）且附近没水时，前面所有手段都失败，
            // 旧版直接 return = 站在岩浆里等死（实测新召唤空背包女仆掉岩浆 4 秒
            // 烧死）。这里持续导航到最近的非岩浆岸边（半径 12），哪怕游得慢，
            // 也绝不会原地站着烧死。
            BlockPos edge = this.findLavaEdge(maid);
            if (edge != null) {
                maid.getNavigation().moveTo(edge.getX() + 0.5,
                        edge.getY(), edge.getZ() + 0.5, 1.0f);
            }
            return;
        }
        // 2. 着火：灭火器 > 水桶（头顶放水）> 跑向水坑 > 末影珍珠 > 抗火药水
        //  > 金苹果/附魔金苹果 → 全失败则本链路失败，交回自保机制（贴脸反击/
        //  朝主人走，不逃跑）。
        //（早期内部：旧顺序"灭火器 > 找自然水 > 水桶"——附近有河就先傻跑向河、
        //  身上水桶反而不用的根因；水桶水是便宜资源，原地倒水立即灭火最优先；
        //  留给无水解救（岩浆深陷）的场合；地狱放水瞬间蒸发 → 跳过水桶/自然水，
        //  直接抗火或逃跑；
        //  抗火→金苹果；全失败交回自保； （"着火后跳入水坑和用末影珍珠都没有了"：珍珠此前只在岩浆链路））
        if (envFirePanic() && maid.isOnFire()) {
            // 早期内部：抗火 / 火焰保护饰品随时断开——火不伤人，等自然灭即可（isOnFire 仍 true）
            // 早期内部一百五十三：火焰保护饰品——火焰伤害由饰品扛（受伤时给
            // 15 秒抗火 + 喷灭火剂），不需要惊慌灭火/找水/往主人身边跑。早期内部九百三十九：
            // 这一档与上面那条收口成同一判据 fireProof（两条本就是一个语义）。
            if (fireProof(maid)) {
                return;
            }
            // 「着火自救」只管瞬时资源动作；关掉后只保留惊慌走位/反击。
            boolean fireRescue = envFireRescue();
            if (fireRescue && this.extinguishSelf(maid)) {
                return;
            }
            // 水桶优先（非地狱）：头顶放水灭火，不用跑去找河
            // 早期内部一百四十六：下界跳过水桶步（水瞬间蒸发，灭火无效；玩家
            // 反馈"女仆在下界还会使用落地水"）——流转抗火/末影珍珠/逃跑
            boolean fireBucketStep = fireRescue && !isNether(maid)
                    && com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_BUCKET_LAVA.get()
                    && this.hasWaterBucket(maid);
            if (fireBucketStep) {
                this.placeClutchWater(maid);
                if (this.waterPos != null) {
                    this.resourceUsed = true; // 早期内部：倒水成功 = 自救资源
                    return; // 倒水成功——水淋在头顶/身上，灭火
                }
                // 早期内部：进了水桶步但放水失败——placeClutchWater 已打 fail 诊断
                // 早期内部：调用侧诊断——placeClutchWater 内部成功时会设置 waterPos，
                // 这里仍为 null 说明内部静默失败（fail/error 日志应已打）；若内部
                // 成功但这里读不到，则是字段/实例问题
                LOGGER.info("fire bucket step: placeClutchWater returned, waterPos={}",
                        this.waterPos);
            } else if (!isNether(maid)) {
                // 早期内部：没进水桶步的诊断——配置/水桶判定哪个没满足
                LOGGER.info("fire bucket step skipped: cfg={} hasBucket={}",
                        com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_BUCKET_LAVA.get(),
                        this.hasWaterBucket(maid));
            }
            // 早期内部：找自然水（半径 12，0 成本立即灭火）→ 导航过去跳进水里
            if (fireRescue && !isNether(maid)) {
                BlockPos water = this.findWater(maid);
                if (water != null) {
                    this.resourceUsed = true; // 早期内部：找到水源 = 自救资源
                    double wx = water.getX() + 0.5;
                    double wz = water.getZ() + 0.5;
                    double dx = wx - maid.getX();
                    double dz = wz - maid.getZ();
                    double distSq = dx * dx + dz * dz;
                    // 早期内部：女仆是陆地生物，寻路器默认避水——导航到水面格只会
                    // 走到水边就停（反馈："着火了却在水边下不去，难道女仆对水有恐惧？
                    // "——不是恐惧，是寻路不下水）。
                    // 早期内部：近水直接【传送入水】——旧版(288)给水平+垂直速度"冲进去"
                    // 在岸沿高一格/悬空边缘时反复小跳悬空进不了水（反馈："一直悬空在
                    // 半空中，没有办法跳下去"）。传送到水源格内部直接泡水灭火
                    if (distSq < 6.25) {
                        maid.moveTo(wx, water.getY(), wz,
                                maid.getYRot(), maid.getXRot());
                        maid.fallDistance = 0.0f; // 清摔落距离
                    } else {
                        maid.getNavigation().moveTo(wx, water.getY(), wz, 1.0f);
                    }
                    return;
                }
            }
            // 早期内部：末影珍珠逃生——灭火/找水失败后瞬移脱离火源区域
            //（pearlEscapeFromLava 找半径 12 安全落点，落点排除岩浆/火等危险方块；
            //  成功设 resourceUsed，不触发"我没招了"）
            if (fireRescue && this.pearlEscapeFromLava(maid)) {
                return;
            }
            // 早期内部：抗火药水（饮用直接喝、喷溅/滞留扔自己脚下）——8 分钟免疫
            // 早期内部：已有抗火效果（岩浆分支喝过/刚扔过）→ 跳过，不重复浪费
            if (fireRescue && !hasFireResist(maid)) {
                if (this.drinkFireResistPotion(maid)) {
                    return;
                }
                if (this.throwFireResistPotion(maid)) {
                    return;
                }
            }
            // 早期内部：金苹果/附魔金苹果兜底（珍贵资源，仅自保模式吃）——附魔
            // 金苹果自带 5 分钟抗火（+吸收/再生/抗性），是着火最后的免疫手段；
            // 普通金苹果（吸收+再生）撑血等火自然灭
            if (fireRescue && !hasFireResist(maid)) {
                if (this.eatGoldenAppleForFire(maid)) {
                    return;
                }
            }
            // 早期内部：灭火链路全失败 → 播报"我没招了"，交回自保机制（下面
            // 贴脸反击/朝主人走——恢复成正常状态，其他链路取而代之）
            // 早期内部：记录让位时间戳（同岩浆链路，5 秒窗口）
            // 早期内部：高血量(≥60%)着火时灭火失败【不喊救命也不设让位窗口】——
            // 火约 15 秒自然灭顶多掉 15 血，100% 血不会死；安静朝主人走/反击即可，
            // 不惊动主人（日志实证 hp=95%/75% 掉岩浆爬出后 0.1 秒喊"我没招了"）
            if (fireRescue && !this.resourceUsed && this.hpRatio(maid) < 0.6f) {
                this.announceNoResource(maid);
                this.envGiveUpTick = maid.level().getGameTime();
                // 早期内部：灭火链路全失败诊断（每场一次，对齐 lava escape resources）
                // ——直接看出 hasWaterBucket 修复后是否命中、getValue 是否异常
                try {
                    String hand = "?";
                    net.minecraft.resources.ResourceLocation hk = net.minecraft.core.registries.BuiltInRegistries.ITEM
                            .getKey(maid.getMainHandItem().getItem());
                    if (hk != null) {
                        hand = hk.toString();
                    }
                    net.minecraft.world.item.Item wb = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                            net.minecraft.resources.ResourceLocation.parse("minecraft:water_bucket"));
                    LOGGER.info("fire escape resources: maid={} hand={} bucket(getKey)={} getValueNotNull={} fireResist={}",
                            maid.getDisplayName() != null ? maid.getDisplayName().getString() : "?",
                            hand, this.hasWaterBucket(maid), wb != null, hasFireResist(maid));
                } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
                }
            }
            // 早期内部：灭火手段全失败后的贴脸反击兜底——延续"边打边保命"：
            // 纯逃跑永远脱不了困，火自然灭（约 15 秒）前被怪追着打不还手，
            // 低血可能被打死。怪贴脸（<2.5 格）且反击冷却好 → 顺手还手
            // （御币弹幕/弓弩点射/近战挥砍），反击后下 tick 继续跑（12 tick 冷却
            // 就是"打一下→跑一步"的节奏）
            LivingEntity nearThreat = this.findNearestThreatNearby(maid, 2.5);
            if (nearThreat != null && this.meleeCooldown <= 0
                    && this.counterAttack(maid, nearThreat)) {
                this.meleeCooldown = 12;
                return;
            }
            // 早期内部c【着火不要乱跑】：兜底从"朝怪物最少方向逃窜"改为
            // 【朝主人方向正常速度走】——①主人可以把着火的女仆收进魂符，
            // 逃窜太快根本收不到；②正常速度（1.0，不用 flee 高速），不影响主人
            // 操作；③无主人/主人不在身边 → 原地站着等火自然灭（15 秒）也比
            // 乱跑强（跑进水里/岩浆/怪堆更糟）
            LivingEntity owner = maid.getOwner();
            if (owner != null && owner.isAlive()) {
                double odx = owner.getX() - maid.getX();
                double odz = owner.getZ() - maid.getZ();
                if (odx * odx + odz * odz > 4.0) { // 已贴身边就不用走，让主人收
                    maid.getNavigation().moveTo(owner.getX(), owner.getY(), owner.getZ(), 1.0f);
                }
            }
            return;
        }
        // 3. 溺水：朝上方空气格游（导航上浮为主，速度辅助为辅——moveControl
        //    tick 会覆盖 velocity 的 y，但导航目标在上方时会持续向上游）
        //（早期内部：isInWater = isInWater，旧 isInLava 实为 isInLava）
        // 早期内部（环境逃生阶梯）：300 岩浆 > 280 着火 > 270 溺水 > 260 卡墙 >
        // 避让（仅移动层，最不紧急）——溺水掉血比卡墙急，排前；避让只是预防性
        // 绕行，放在所有"正在掉血"的逃生之后（前级有结果才轮到后级）
        if (envDrown() && maid.isInWater() && maid.getAirSupply() < 60) {
            // 早期内部一百五十四：溺水保护饰品——溺水伤害由饰品免疫 + 空气
            // 自动补满，不需要上浮/喝水肺（反馈："女仆装备溺水保护时仍然会表示
            // 自己溺水向上浮"；饰品每次溺水伤害触发时把空气回满）
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_DROWN_PROTECT_BAUBLE.get()
                    && hasDrownProtectBauble(maid)) {
                return;
            }
            // 早期内部：溺水提示（每场一次）
            if (!this.announcedEnv) {
                this.announcedEnv = true;
                maid.getChatBubbleManager().addTextChatBubble("溺水了！我游上去！");
            }
            // 早期内部g7：快窒息 → 尝试喝水肺药水（饮用型优先，喷溅/滞留扔云；
            // CD 按药水种类内部自管 = 药水时长——水肺期间同种不再喝）
            if (this.drinkPotionWithEffect(maid, "minecraft:water_breathing") < 0) {
                this.splashPotionWithEffect(maid, "minecraft:water_breathing");
            }
            maid.setDeltaMovement(maid.getDeltaMovement().add(0.0, 0.28, 0.0)); // 上浮辅助
            BlockPos air = this.findAirSpot(maid); // 水面/附近空气格（半径 4 含上方）
            if (air != null) {
                maid.getNavigation().moveTo(air.getX() + 0.5, air.getY(), air.getZ() + 0.5, 1.0f);
                return;
            }
            BlockPos shore = this.findShore(maid);
            if (shore != null) {
                maid.getNavigation().moveTo(shore.getX() + 0.5, shore.getY(), shore.getZ() + 0.5, 1.0f);
            }
            return;
        }
        // 4. 卡墙窒息：最近空气格；找不到靠 antiSuffocate 强制上移兜底
        // 早期内部：岩浆上下文保护——30 tick 内泡过岩浆（垫高脱离瞬间位移滞后
        // headInSolid 误报，"被岩浆烫到却说被卡住了"的根因）→ 静默兜底不播报
        // 早期内部：窗口 30 → 100 tick（5 秒）
        // 早期内部七百一十八【issue #30 重做】：这句播报**已从本条逃生链路里搬走**，
        // 提到常驻轻量检查（{@code checkSuffocateAnnounce}）——它长在这里时会被"会话是否激活 /
        // 是否走到第 4 档 / 让位窗口"三件与"卡住"无关的事摆布，真被闷住也可能一个字都不说。
        // 这里只保留【挪位置/顶出】这个保命动作，下方 findAirSpot / antiSuffocate 一字未改。
        if (envSuffocate()) {
            BlockPos air = this.findAirSpot(maid);
            if (air != null) {
                maid.getNavigation().moveTo(air.getX() + 0.5, air.getY(), air.getZ() + 0.5, 1.0f);
            } else {
                this.antiSuffocate(maid);
            }
        }
        // 5. 岩浆避让（早期内部，bug 3）：没陷进去但附近有岩浆（含流动）→ 提前
        //    绕开（"面前一格岩浆也有逃跑的迹象"）。早期内部 移到最后——避让只是
        //    预防性绕行不直接掉血，所有"正在掉血"的逃生（岩浆/着火/溺水/卡墙）
        //    判定有结果后才轮到它。
        //    早期内部：有抗火 / 火焰保护饰品时跳过避让——岩浆无害，绕行是浪费
        //    （地狱常驻岩浆，免疫时就该正常行走而不是永远绕路）
        if (envLava() && this.cachedNearLava != null && !fireProof(maid)) {
            // 早期内部：避让提示（每场一次；自动走系统消息 TTS 朗读）
            if (!this.announcedEnv) {
                this.announcedEnv = true;
                maid.getChatBubbleManager().addTextChatBubble("附近有岩浆，我绕开走！");
            }
            if (this.cachedFleeSpot != null) {
                maid.getNavigation().moveTo(this.cachedFleeSpot.getX() + 0.5,
                        this.cachedFleeSpot.getY(), this.cachedFleeSpot.getZ() + 0.5, 1.0f);
            }
            return;
        }
        // 6. 早期内部八百二十一【站在伤害方块上的脱离兜底】——营火/灵魂营火/岩浆块
        //    这类"每 tick 直接造成伤害、却不点燃她"的格子，上面的岩浆/着火/溺水/卡墙四条
        //    链路都不认；必须排在最后、且放在本方法**内**——因为 danger=true 时调用方
        //    environmentalEscape 后会直接 return，写在调用方那句之后永远跑不到。见方法注释。
        if (envDamageCellEnabled() && this.envDamageCell(maid)) {
            this.escapeDamageCell(maid);
        }
    }

    /** 早期内部：当前维度是否地狱——地狱放水瞬间蒸发，水桶/自然水判定全部跳过
     *  （防做无用功：岩浆里放水、着火找河都是白费）。
     *  早期内部【重大修复】：OVERWORLD 是 OVERWORLD（"overworld"），NETHER 是
     *  NETHER（"the_nether"）——旧代码拿 OVERWORLD 当 NETHER 比，主世界女仆被
     *  误判成"地狱"→ 水桶步/找水坑永远跳过 → "包里明明有水桶却不用水"（新存档
     *  不喜欢放水、着火不跳水坑的根因）。改回 NETHER。 */
    private static boolean isNether(EntityMaid maid) {
        return maid.level().dimension() == net.minecraft.world.level.Level.NETHER;
    }

    /** 早期内部：岩浆逃生——水桶放在【最近的岩浆格上方一格】，水流下渗冷却
     *  脚下岩浆（源变黑曜石/玄武岩），深陷时比垫自己脚下更直接。3 秒后由
     *  tickRecoverWater 收回，水桶不消耗（与落地水一致）。
     *  早期内部一百四十六：地狱跳过（水瞬间蒸发；早期内部 曾放开下界尝试，
     *  ——恢复 早期内部 的地狱跳过，
     * 岩浆链流转抗火/末影珍珠/垫方块）。
     *  返回 false = 没放成（没桶/已有一摊水/地狱/找不到岩浆） */
    private boolean placeWaterOnLava(EntityMaid maid) {
        try {
            if (this.waterPos != null
                    || !com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_BUCKET_LAVA.get()
                    || !this.hasWaterBucket(maid)
                    || isNether(maid)) {
                return false;
            }
            BlockPos lava = this.findNearbyLava(maid);
            if (lava == null) {
                return false;
            }
            net.minecraft.server.level.ServerLevel level =
                    (net.minecraft.server.level.ServerLevel) maid.level();
            BlockPos target = lava.offset(0, 1, 0); // 最近岩浆格上方一格
            // 早期内部：上方放不了（岩浆在封闭空间/脚下隔了垫块）→ 直接替换
            // 岩浆自身格（液体可被水替换）——水流替换岩浆源 = 冷却为黑曜石，更直接
            if (!this.canPourWaterAt(level, target)) {
                target = lava;
            }
            if (!this.canPourWaterAt(level, target)) {
                return false;
            }
            // 早期内部：原版静态引用（不依赖 Forge 注册表 getValue）
            net.minecraft.world.level.block.Block water = net.minecraft.world.level.block.Blocks.WATER;
            level.setBlock(target, water.defaultBlockState(), 3);
            this.waterPos = target;
            this.waterPlacedTick = level.getGameTime();
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            this.resourceUsed = true; // 早期内部：用过自救资源，链路不算全失败
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /** 早期内部：岩浆逃生——末影珍珠：半径 12 内找安全落点（自身非岩浆、脚下实心
     *  可站、站立位 + 头顶 2 格空气防活埋、无危险方块），瞬移过去脱离岩浆。
     *  没有威胁目标，落点用安全格扫描而非"反威胁方向"。 */
    private boolean pearlEscapeFromLava(EntityMaid maid) {
        if (this.pearlCooldown > 0) {
            return false;
        }
        IItemHandler inv = maid.getAvailableBackpackInv();
        net.minecraft.world.item.Item pearlItem = net.minecraft.core.registries.BuiltInRegistries.ITEM
                .get(ResourceLocation.parse("minecraft:ender_pearl"));
        int slot = -1;
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack s = inv.getStackInSlot(i);
            if (!s.isEmpty() && pearlItem != null && s.getItem() == pearlItem) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            return false; // 没有珍珠
        }
        BlockPos land = this.findBlockBy(maid, 12, (level, p) -> {
            if (isLavaBlock(level.getBlockState(p).getBlock())) {
                return false; // 落点不能是岩浆
            }
            BlockPos below = p.offset(0, -1, 0);
            BlockState belowSt = level.getBlockState(below);
            if (isLavaBlock(belowSt.getBlock()) || !belowSt.isRedstoneConductor(level, below)) {
                return false; // 脚下岩浆/不实心
            }
            if (!level.getBlockState(p).isAir()
                    || !level.getBlockState(p.offset(0, 1, 0)).isAir()
                    || !level.getBlockState(p.offset(0, 2, 0)).isAir()) {
                return false; // 站立位/头顶被堵，瞬移过去会活埋
            }
            return !this.hasDangerAt(level, p);
        });
        if (land == null) {
            return false; // 附近没有安全落点
        }
        net.minecraft.server.level.ServerLevel level =
                (net.minecraft.server.level.ServerLevel) maid.level();
        inv.extractItem(slot, 1, false);
        // 早期内部：投掷原版末影珍珠（紫色轨迹 + 落地传送特效），不再直接瞬移
        if (!this.throwPearlTo(maid, level,
                land.getX() + 0.5, land.getY() + 0.5, land.getZ() + 0.5)) {
            // 投掷失败（异常兜底）→ 直接瞬移，保证逃生不失效
            maid.setPos(land.getX() + 0.5, land.getY() + 0.0, land.getZ() + 0.5);
            maid.fallDistance = 0.0f; // 珍珠瞬移落地不继承摔落距离
        }
        this.resourceUsed = true; // 早期内部：珍珠逃生成功 = 自救资源
        this.pearlCooldown = pearlCooldown();
        return true;
    }

    /** 早期内部：投掷原版末影珍珠（原版特效）——生成 ThrownEnderpearl 实体瞄准落点
     *  抛物线飞出（紫色投掷轨迹），命中地面后由原版逻辑把女仆传送过去（落地紫色
     *  爆炸粒子 + 音效；非玩家投掷者只 teleportTo + resetFallDistance，不受伤害）。
     *  不再直接 setPos 瞬移（旧版只有末影人音效、特效不明显）。
     *  返回是否成功生成投掷物（失败由调用方兜底直接瞬移，保证逃生不失效）。 */
    private boolean throwPearlTo(EntityMaid maid, net.minecraft.server.level.ServerLevel level,
                                 double tx, double ty, double tz) {
        try {
            net.minecraft.world.entity.projectile.ThrownEnderpearl pearl =
                    new net.minecraft.world.entity.projectile.ThrownEnderpearl(level, maid);
            // 从女仆眼睛高度投出（朝向无关，珍珠按速度方向飞行）
            pearl.setPos(maid.getX(), maid.getEyeY() + 1.0, maid.getZ());
            double dx = tx - maid.getX();
            double dy = ty - (maid.getEyeY() + 1.0);
            double dz = tz - maid.getZ();
            double hDist = Math.sqrt(dx * dx + dz * dz);
            double vh = 1.8; // 水平速度（每 tick 格，≈原版珍珠，略快减少逃生等待）
            double t = Math.max(hDist / vh, 0.4); // 飞行 tick 数
            double g = 0.03; // 珍珠重力（每 tick²，原版 ThrowableItemProjectile）
            double vy = (dy + 0.5 * g * t * t) / t; // 垂直初速：命中目标格所需的抛物线
            double vx = hDist < 0.01 ? 0.0 : dx / hDist * vh;
            double vz = hDist < 0.01 ? 0.0 : dz / hDist * vh;
            pearl.setDeltaMovement(new net.minecraft.world.phys.Vec3(vx, vy, vz));
            level.addFreshEntity(pearl);
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /** 早期内部：身上是否已有抗火效果（喝/扔抗火前检查——已有 8 分钟免疫时
     *  再喝/扔就是浪费一瓶药水）。
     *  早期内部：剩余 <30 秒（600 tick）视为【没有】——泡岩浆时效果 30 秒内
     *  就会过期，等过期了才判定会多掉 30 秒的血；提前续杯无空档。 */
    private static boolean hasFireResist(EntityMaid maid) {
        return hasFireResistAtLeast(maid, 600); // 续杯门槛：见上方注释
    }

    /** 早期内部九百三十九：身上还带着抗火效果（不看剩余多久）——"烫不疼她"用。
     *  与 {@link #hasFireResist} 的 ≥30 秒门槛分开：要不要续杯看余量，免不免疼只看有没有。 */
    private static boolean hasFireResistNow(EntityMaid maid) {
        return hasFireResistAtLeast(maid, 1);
    }

    /** 早期内部九百三十九：火对她是"无害且短期内持续"的吗——抗火药水（剩余 ≥30 秒）或 女仆框架
     *  火焰保护饰品。但凡"要不要为火逃跑 / 灭火 / 绕开岩浆"的判定都走这条（收口，替代各处
     *  手写的 hasFireResist + hasFireProtectBauble 两份）；只看"这一 tick 烫不疼"的地方
     *  （站在伤害方块上 / 飞行烫伤脱困）用 {@link #fireImmune}。 */
    private static boolean fireProof(EntityMaid maid) {
        return hasFireResist(maid)
                || (com.maidsmart.config.MaidSmartConfig.COMBAT_FIRE_PROTECT_BAUBLE.get()
                        && hasFireProtectBauble(maid));
    }

    /** 抗火效果判定：剩余 ≥ {@code minTicks} 才算命中（饮用 / 喷溅 / 滞留通用） */
    private static boolean hasFireResistAtLeast(EntityMaid maid, int minTicks) {
        for (net.minecraft.world.effect.MobEffectInstance eff : maid.getActiveEffects()) {
            net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                    .getKey(eff.getEffect().value());
            if (key != null && "minecraft:fire_resistance".equals(key.toString())
                    && eff.getDuration() >= minTicks) {
                return true;
            }
        }
        return false;
    }

    /** 早期内部一百五十三：饰品栏（女仆框架 BaubleItemHandler，30 格）是否佩戴了
     *  指定饰品。女仆框架 保护饰品（火焰/溺水等）只有放进饰品栏才生效，背包/手里
     *  不算；饰品在槽里即视为佩戴（女仆框架 受伤触发时会给抗火/补空气，破损也照常
     *  触发——不细究耐久度）。 */
    private static boolean hasBaubleItem(EntityMaid maid, String registryName) {
        try {
            com.github.tartaricacid.touhoulittlemaid.inventory.handler.BaubleItemHandler bauble =
                    maid.getMaidBauble();
            for (int i = 0; i < bauble.getSlots(); i++) {
                ItemStack s = bauble.getStackInSlot(i);
                if (s.isEmpty()) {
                    continue;
                }
                net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem());
                if (key != null && registryName.equals(key.toString())) {
                    return true;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    private static boolean hasFireProtectBauble(EntityMaid maid) {
        return hasBaubleItem(maid, "touhou_little_maid:fire_protect_bauble");
    }

    /**
     * 【早期内部七百一十一】她此刻**烫不疼**吗——抗火药水（只要还在生效）或 女仆框架 火焰保护饰品。
     *
     * <p>从 {@code hasFireResistNow} / {@code hasFireProtectBauble} 收口成一条**对外**判据，
     * 给「烫伤脱困」（{@link MaidHeatEscape}）与「险境脱离」（危险全来自热源那种格子）用：
     * 泡在岩浆里但两样占其一的她**本来就不掉血**，不该被当成"正被烫到"而惊慌传送。
     * 不看余量——{@code hasFireResist} 那道 ≥30 秒只管续杯（见 {@link #fireProof}）；早期内部九百三十九：有抗火仍被传送，就是卡在这道门槛上。
     */
    public static boolean fireImmune(EntityMaid maid) {
        try {
            return hasFireResistNow(maid)
                    || (com.maidsmart.config.MaidSmartConfig.COMBAT_FIRE_PROTECT_BAUBLE.get()
                            && hasFireProtectBauble(maid));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false; // 判不出来当"会疼"——宁可多救一次，也不让她在岩浆里白挨
        }
    }

    private static boolean hasDrownProtectBauble(EntityMaid maid) {
        return hasBaubleItem(maid, "touhou_little_maid:drown_protect_bauble");
    }

    /** 早期内部一百五十五：是否有保命物品——饰品栏的绀珠之药（女仆框架
     *  ExtraLifeBauble，死亡复活）/不死图腾（UndyingTotemBauble）+ 双手/背包里的
     *  不死图腾（MaidBaubleTotemMixin 致死时会从这些位置消耗）。有保命物品时她
     *  不会轻易死，配合 COMBAT_FLEE_WITH_SAVE_ITEM 决定是否还逃跑。
     *  早期内部一百九十六：改 public——女仆框架 原生 PanicTask 的惊慌逃跑与传送系统
     *  （跨维跟随/同维拉回）的守卫共用同一份判定，保证口径一致。 */
    public static boolean hasDeathSaveItem(EntityMaid maid) {
        if (hasBaubleItem(maid, "touhou_little_maid:ultramarine_orb_elixir")
                || hasBaubleItem(maid, "minecraft:totem_of_undying")) {
            return true;
        }
        try {
            ItemStack main = maid.getMainHandItem();
            if (!main.isEmpty() && main.getItem() == net.minecraft.world.item.Items.TOTEM_OF_UNDYING) {
                return true;
            }
            ItemStack off = maid.getOffhandItem();
            if (!off.isEmpty() && off.getItem() == net.minecraft.world.item.Items.TOTEM_OF_UNDYING) {
                return true;
            }
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (!s.isEmpty() && s.getItem() == net.minecraft.world.item.Items.TOTEM_OF_UNDYING) {
                    return true;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /** 早期内部一百五十五：是否允许逃跑——有保命物品且开关关闭时不逃
     *  （她死不了，继续战斗/垫高/治疗，不丢下工作）；开关开启或没有保命物品
     *  则照常逃跑。
     *  早期内部一百九十六：改 public——PanicGatingMixin（女仆框架 原生惊慌）共用。 */
    public static boolean canFlee(EntityMaid maid) {
        return !hasDeathSaveItem(maid)
                || com.maidsmart.config.MaidSmartConfig.COMBAT_FLEE_WITH_SAVE_ITEM.get();
    }

    /** 早期内部：喝饮用型抗火药水（自己喝掉、返还空瓶）——掉岩浆/着火的免疫手段，
     *  8 分钟抗火。背包无饮用型抗火返回 false */
    /**
     * 【R1278】女仆自己喝药水时的"喝"表现：播放原版喝下音效，并把瓶子在她手里亮一下。
     * <p>以前只有一记挥臂：没有声音、手上也看不到瓶子，玩家只看到血量/效果突然变了。
     * 瓶子用 {@link com.maidsmart.combat.BombPose} 的"客户端展示件"口径（服务端槽位不动）。
     */
    private static void drinkFx(EntityMaid maid, ItemStack used) {
        try {
            // 【R1281】原版喝药是"持续影响"：瓶子举满 32 拍、每 4 拍一声。
            // 时长直接读这件物品自己的使用时长（药水/牛奶 32、蜂蜜 40），对不上才退回 32。
            int ticks = 32;
            if (used != null && !used.isEmpty()) {
                ticks = Math.max(16, Math.min(48, used.getUseDuration(maid)));
                com.maidsmart.combat.BombPose.show(maid, used.copy(), ticks);
            }
            com.maidsmart.combat.MaidDrinkFx.start(maid, ticks);
            // R1377：同一个窗口里把「正在喝」的客户端旗标打上——女仆框架 的 use_offhand:drink
            // 与天使自己的 usePredicate 都只认 isUsingItem()，而本条链路是立即结算的
            com.maidsmart.combat.MaidDrinkPose.start(maid, used, ticks);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    private boolean drinkFireResistPotion(EntityMaid maid) {
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.PotionItem)) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                if (!isFireResistPotion(stack)) {
                    continue;
                }
                inv.extractItem(i, 1, false);
                this.giveBottle(maid); // 喝药留空玻璃瓶（与玩家一致）
                applyEffectTo(maid, "minecraft:fire_resistance", 9600, 0);
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
                this.resourceUsed = true; // 早期内部：用过自救资源
                LOGGER.info("self drink: potion={} hp={}%",
                        potionKey(stack),
                        String.format("%.0f", this.hpRatio(maid) * 100.0f));
                return true;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /** 早期内部：扔喷溅/滞留型抗火药水（低抛落在自己脚下溅射，灭火/免疫岩浆）。
     *  背包无匹配药水返回 false
     *  早期内部：不再投掷——直接在自己位置生成 AreaEffectCloud（范围云）：
     *  旧版 ThrownPotion 低抛投掷实测"不会留下范围云/溅射"（投掷物理不确定：
     *  药水穿过/卡住/速度太慢），直接生成云 100% 生效——云 tick 时对半径内
     *  实体（含自己）施加抗火药水效果，与滞留药水同机制 */
    private boolean throwFireResistPotion(EntityMaid maid) {
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                boolean splash = item instanceof net.minecraft.world.item.SplashPotionItem
                        || item instanceof net.minecraft.world.item.LingeringPotionItem;
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                if (!splash || !isFireResistPotion(stack)) {
                    continue;
                }
                net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) maid.level();
                net.minecraft.world.entity.AreaEffectCloud cloud =
                        new net.minecraft.world.entity.AreaEffectCloud(level,
                                maid.getX(), maid.getEyeY(), maid.getZ());
                cloud.setPotionContents(new net.minecraft.world.item.alchemy.PotionContents(com.maidsmart.brew.PotionCompat.holderOf(stack))); // setPotion
                cloud.setRadius(4.0f);   // setRadius：4 格溅射范围（旧版误写 setRadiusOnUse=setRadiusOnFall，半径从未变大）
                cloud.setWaitTime(10);     // setWaitTime：0.5 秒后开始生效（旧版 setDuration 恰是 setWaitTime，碰巧正确）
                cloud.setDuration(600);    // setDuration：30 秒（旧版 m_19714_ 实为 setColor，写法错误成暗色云）
                cloud.setOwner(maid);   // setOwner
                level.addFreshEntity(cloud);
                inv.extractItem(i, 1, false);
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
                this.resourceUsed = true; // 早期内部：用过自救资源
                return true;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /** 抗火药水判定（饮用/喷溅/滞留通用——Potion 注册名 fire_resistance/long_fire_resistance） */
    private static boolean isFireResistPotion(ItemStack stack) {
        try {
            net.minecraft.world.item.alchemy.Potion potion =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (potion == null) {
                return false;
            }
            net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.POTION.getKey(potion);
            if (key == null) {
                return false;
            }
            String id = key.toString();
            return "minecraft:fire_resistance".equals(id) || "minecraft:long_fire_resistance".equals(id);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /** 早期内部：岩浆/着火最后兜底——吃金苹果/附魔金苹果（珍贵资源，仅自保模式
     *  调用；常规食物名单外）。附魔金苹果优先（吸收 III + 再生 IV + 抗火 5 分钟 +
     *  抗性——直接免疫岩浆）；普通金苹果（吸收 + 再生）撑血游出。返回 false = 没有。 */
    private boolean eatGoldenAppleForFire(EntityMaid maid) {
        try {
            // 早期内部六百一十九：冷却门放在最前面——连着吃会吃到背包空（见 markGoldenAppleUsed 的说明）
            if (!goldenAppleReady(maid)) {
                return false;
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：自己背包里没有金苹果 →
            // 先请 女仆框架 从精妙背包/旅行者背包搬一个进来（pull 先扫她自己的背包，有就什么都不做）
            com.maidsmart.tool.MaidExtraContainer.pull(maid, SelfPreservationBehavior::isGoldenAppleStack, 1);
            net.neoforged.neoforge.items.IItemHandler inv = maid.getAvailableBackpackInv();
            int slot = -1;
            boolean enchanted = false;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                if (item == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE) { // enchanted_golden_apple
                    slot = i;
                    enchanted = true;
                    break; // 附魔金苹果效果最强，直接选
                }
                if (item == net.minecraft.world.item.Items.GOLDEN_APPLE && slot < 0) { // golden_apple
                    slot = i;
                }
            }
            if (slot < 0) {
                return false;
            }
            ItemStack taken = inv.extractItem(slot, 1, false);
            if (taken.isEmpty()) {
                return false;
            }
            // 早期内部b：真实进食（eat）——走原版食物属性：附魔金苹果 =
            // 吸收 IV + 再生 II + 抗火 5 分钟 + 抗性；普通金苹果 = 吸收 I + 再生。
            // 不再手动 applyEffectTo（效果数值与原版一致，还加饱食——极端饥饿
            // 场景当食物吃也正确）
            // 早期内部五百七十九：冷却中的物品不重复触发；改走**物品自己的 finishUsingItem**
            // （普通食物/金苹果与旧版 eat() 等价，"吃完不消失"的遗物类不会被手搓消耗毁掉）
            if (com.maidsmart.combat.MaidMealBridge.onFeedCooldown(maid, taken)
                    || com.maidsmart.combat.MaidMealBridge.eatByItemLogic(maid, taken) == 0) {
                net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(inv, taken, false);
                return false;
            }
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            // 早期内部六百一十九：吃完记冷却（= 它自己给的效果时长），否则下一个 tick 又是一颗
            markGoldenAppleUsed(maid, enchanted);
            this.resourceUsed = true; // 早期内部：用过自救资源
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /** 给目标施加效果（注册表取效果，避开 SRG 字段名；addEffect=addEffect） */
    private static void applyEffectTo(net.minecraft.world.entity.LivingEntity target,
                                      String effectId, int duration, int amplifier) {
        try {
            net.minecraft.world.effect.MobEffect effect = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                    .get(ResourceLocation.parse(effectId));
            if (effect != null) {
                target.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect), duration, amplifier));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /** 岩浆专用垫高：身体格是液体（岩浆/水，可被替换）→ 放方块把自己顶出液面。
     *  与 buildUp 的区别：不查头顶空气（液体不窒息，只查实心） */
    private boolean lavaStepUp(EntityMaid maid) {
        BlockPos pos = maid.blockPosition();
        BlockState st = maid.level().getBlockState(pos);
        if (st.isRedstoneConductor(maid.level(), pos)) {
            return false; // 身体格已是实心（防御，不该发生）
        }
        // 早期内部五百三十六：目标格被主人碰撞箱占着就不搭
        // （防把主人痊住/盖头）——在取料前拦，不浪费方块
        if (com.maidsmart.tool.MaidPlaceGuard.blockedAtOwner(maid, pos)) {
            return false;
        }
        Block block = this.takeBuildBlock(maid);
        if (block == null) {
            return false;
        }
        maid.level().setBlock(pos, block.defaultBlockState(), 3);
        trackCombatPlaced(maid, pos, block); // 早期内部十七：战斗方块登记（60 秒自清）
        this.resourceUsed = true; // 早期内部：垫块成功 = 自救资源
        return true;
    }

    /** 灭火器灭火（女仆框架 灭火器：在自己位置生成灭火 agent 灭身上的火） */
    private boolean extinguishSelf(EntityMaid maid) {
        net.minecraft.world.item.Item ext =
                com.github.tartaricacid.touhoulittlemaid.init.InitItems.EXTINGUISHER.get();
        if (ext == null) {
            return false;
        }
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack s = inv.getStackInSlot(i);
            if (s.isEmpty() || s.getItem() != ext) {
                continue;
            }
            inv.extractItem(i, 1, false);
            maid.level().addFreshEntity(new com.github.tartaricacid.touhoulittlemaid.entity.item.EntityExtinguishingAgent(
                    maid.level(), maid.position()));
            this.resourceUsed = true; // 早期内部：灭火器成功 = 自救资源
            return true;
        }
        return false;
    }

    /** 方块扫描（半径内找满足条件的最近格；dy ±3） */
    private interface BlockCheck {
        boolean test(net.minecraft.world.level.Level level, BlockPos pos);
    }

    private BlockPos findBlockBy(EntityMaid maid, int radius, BlockCheck check) {
        BlockPos pos = maid.blockPosition();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dy = -3; dy <= 3; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = pos.offset(dx, dy, dz);
                    // 早期内部：区块加载检查——Server thread 上 getBlockState 未加载
                    // 区块会触发区块加载并等待自己的任务队列 → 自锁卡死（FarmSweepMixin
                    // 线程 dump 实证同款问题）；扫描一律只碰已加载区块
                    if (!maid.level().isLoaded(p)) {
                        continue;
                    }
                    if (!check.test(maid.level(), p)) {
                        continue;
                    }
                    double d = dx * dx + dz * dz + dy * dy * 0.25; // 水平距离为主，垂直轻微加权
                    if (d < bestDist) {
                        bestDist = d;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    private static boolean isWaterBlock(net.minecraft.world.level.block.Block b) {
        net.minecraft.resources.ResourceLocation key =
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b);
        return key != null && "minecraft:water".equals(key.toString());
    }

    private static boolean isLavaBlock(net.minecraft.world.level.block.Block b) {
        net.minecraft.resources.ResourceLocation key =
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b);
        return key != null && "minecraft:lava".equals(key.toString());
    }

    /** 着火逃生：最近水源（半径 12，覆盖静态/流动水；要求视线无遮挡、上方有身位空间） */
    private BlockPos findWater(EntityMaid maid) {
        return this.findBlockBy(maid, 12, (level, p) ->
                isWaterBlock(level.getBlockState(p).getBlock()) && waterAccessible(maid, level, p));
    }

    /**
     * 这格水是不是真的能去：从眼睛到水面中心不能被实心方块挡住。
     *
     * <p>旧版只按距离找水，选中隔墙的水后，2.5 格内会直接 {@code moveTo} 传送进水——
     * 实机就是"着火后穿墙进水里卡死"。视线判定把隔墙/隔地板的水排除；同时要求
     * 水上方一格不是实心方块，避免传进 1 格高的水窝后头顶被堵住。
     */
    private static boolean waterAccessible(EntityMaid maid, net.minecraft.world.level.Level level, BlockPos p) {
        try {
            if (!level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()) {
                return false;
            }
            net.minecraft.world.phys.Vec3 eye = maid.getEyePosition();
            net.minecraft.world.phys.Vec3 target =
                    new net.minecraft.world.phys.Vec3(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5);
            BlockHitResult hit = level.clip(new ClipContext(eye, target,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, maid));
            return hit.getType() == HitResult.Type.MISS;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /** 早期内部：会话外岩浆避让（仅影响移动方向及速度，不影响其他行为）——
     *  附近有岩浆且无抗火时：若女仆当前水平移动方向 3 格内会踩进岩浆格，
     *  改道离岩浆最远的安全点（cachedFleeSpot，找不到则不动）；方向干净则
     *  完全不干预——建造/跟随/插火把照常，不再进危险态、不打断任何行为。
     *  <p>【早期内部七百〇四：探的格子改对了——脚底那一层 + 她的整个身位】
     *  「对于岩浆这种危险环境的判定，可能需要把女仆自身的碰撞伤害算进去。尽可能的让她规避岩浆。」
     *  之上"的空气格。而岩浆是**流体方块**，贴着地面那一层；她站在地面上时脚下那格才是岩浆面，
     *  眼高那格是空气 → **恒判干净**，于是这个避让对"贴着地走/走进浅岩浆"几乎完全失效 （这就是"自己寻路时对危险环境的判定也有点问题，有的时候还是会踩上去"的根因）。 现在改成探**脚底那一层**（{@code floor(getY())}，与 {@link com.maidsmart.tool.DangerBlocks} 的站立格口径一致：本体格 + 脚下一格），并按她的碰撞箱宽度横扩（0.6 宽 → ±1 格）， 所以她"擦着岩浆边缘走"时也会被判到。 */
    private void avoidLavaMovement(EntityMaid maid) {
        if (this.cachedNearLava == null || fireProof(maid) || maid.isInLava()) {
            return;
        }
        net.minecraft.world.phys.Vec3 vel = maid.getDeltaMovement();
        double hSpeed = Math.sqrt(vel.x * vel.x + vel.z * vel.z);
        if (hSpeed < 0.05) {
            return; // 没在移动，不干预
        }
        double hx = vel.x / hSpeed;
        double hz = vel.z / hSpeed;
        net.minecraft.world.level.Level level = maid.level();
        // 【早期内部七百〇四】脚底那一层（不是眼高）+ 按碰撞箱横扩——见方法注释
        int feetY = (int) Math.floor(maid.getY());
        int rad = com.maidsmart.tool.DangerBlocks.boxRadius(maid.getBbWidth());
        for (int step = 1; step <= 3; step++) {
            BlockPos p = new BlockPos((int) Math.floor(maid.getX() + hx * step),
                    feetY,
                    (int) Math.floor(maid.getZ() + hz * step));
            if (!level.isLoaded(p)) {
                return; // 出了已加载区块就不预判
            }
            if (com.maidsmart.tool.DangerBlocks.cellDangerousBoxed(
                    level, p.getX(), p.getY(), p.getZ(), rad)) {
                // 再往前走会踩进危险格 → 改道离岩浆最远的安全点（仅移动）
                if (this.cachedFleeSpot != null) {
                    maid.getNavigation().moveTo(this.cachedFleeSpot.getX() + 0.5,
                            this.cachedFleeSpot.getY(), this.cachedFleeSpot.getZ() + 0.5, 1.0f);
                }
                return;
            }
        }
    }

    /** 早期内部（bug 3）：附近岩浆感知——半径内最近的岩浆方块（静态/流动都是
     *  minecraft:lava 块，一次覆盖）。dy ±2：垫高脱险后脚下隔一层垫块（y-1 是
     *  方块、y-2 才是岩浆）仍能感知 → 走"附近岩浆绕开"而不是误判卡墙。
     *  早期内部：感知半径主世界扩到 5 格（提前预警绕行岩浆湖——"感知岩浆能力
     *  约等于没有"的根因：3 格内发现时已经快踩进去了）；地狱收窄到 3 格
     *  （地狱岩浆遍地，半径 5 会让女仆永远"附近有岩浆"常驻危险态，无法工作）。
     *  返回 null = 附近没有岩浆。 */
    private BlockPos findNearbyLava(EntityMaid maid) {
        BlockPos pos = maid.blockPosition();
        int radius = isNether(maid) ? 3 : 5; // 早期内部：维度感知半径
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = pos.offset(dx, dy, dz);
                    // 早期内部：区块加载检查（同 findBlockBy）
                    if (!maid.level().isLoaded(p)) {
                        continue;
                    }
                    if (isLavaBlock(maid.level().getBlockState(p).getBlock())) {
                        double d = dx * dx + dz * dz + dy * dy * 0.25;
                        if (d < bestDist) {
                            bestDist = d;
                            best = p;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** 早期内部（bug 3）：岩浆避让目标——离岩浆 ≥4 格、自身非岩浆、脚下实心、
     *  无危险方块的安全站立点。找不到返回 null = 原地不动，绝不往岩浆方向走。
     *  早期内部：从"最近安全点"改为【离岩浆最远】的安全点（半径 8 内）——
     *  旧版选最近点会沿岩浆边缘"贴边走"甚至回头（感知半径 5 后更容易发生）；
     *  选最远点 = 持续远离岩浆，单调脱离威胁区。 */
    private BlockPos fleeLavaSpot(EntityMaid maid, BlockPos lava) {
        BlockPos pos = maid.blockPosition();
        net.minecraft.world.level.Level level = maid.level();
        BlockPos best = null;
        double bestDist = -1.0;
        for (int dy = -3; dy <= 3; dy++) {
            for (int dx = -8; dx <= 8; dx++) {
                for (int dz = -8; dz <= 8; dz++) {
                    BlockPos p = pos.offset(dx, dy, dz);
                    if (!level.isLoaded(p)) {
                        continue;
                    }
                    if (isLavaBlock(level.getBlockState(p).getBlock())) {
                        continue;
                    }
                    BlockPos below = p.offset(0, -1, 0);
                    BlockState belowSt = level.getBlockState(below);
                    if (isLavaBlock(belowSt.getBlock()) || !belowSt.isRedstoneConductor(level, below)) {
                        continue; // 脚下岩浆/不实心
                    }
                    int dx2 = p.getX() - lava.getX();
                    int dz2 = p.getZ() - lava.getZ();
                    double distFromLava = dx2 * dx2 + dz2 * dz2;
                    if (distFromLava < 16.0) {
                        continue; // 离岩浆 <4 格不算安全
                    }
                    if (this.hasDangerAt(level, p)) {
                        continue;
                    }
                    if (distFromLava > bestDist) {
                        bestDist = distFromLava;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    /** 岩浆逃生：最近安全格——自身非岩浆、脚下实心、无危险方块（半径 6） */
    private BlockPos findSafeSpot(EntityMaid maid) {
        return this.findBlockBy(maid, 6, (level, p) -> {
            if (isLavaBlock(level.getBlockState(p).getBlock())) {
                return false;
            }
            BlockPos below = p.offset(0, -1, 0);
            BlockState belowSt = level.getBlockState(below);
            if (isLavaBlock(belowSt.getBlock()) || !belowSt.isRedstoneConductor(level, below)) {
                return false; // 脚下岩浆/不实心
            }
            return !this.hasDangerAt(level, p);
        });
    }

    /** 早期内部：岩浆物理逃离目标——半径 12 内最近的非岩浆可站立格（岸边/高台）。
     *  与 findSafeSpot 的区别：半径更大（12 vs 6）+ 专用于资源手段全失败后的
     *  持续导航兜底（背包空的女仆掉岩浆，靠这个游回岸边，不再原地等死）。 */
    private BlockPos findLavaEdge(EntityMaid maid) {
        return this.findBlockBy(maid, 12, (level, p) -> {
            if (isLavaBlock(level.getBlockState(p).getBlock())) {
                return false;
            }
            BlockPos below = p.offset(0, -1, 0);
            BlockState belowSt = level.getBlockState(below);
            if (isLavaBlock(belowSt.getBlock()) || !belowSt.isRedstoneConductor(level, below)) {
                return false; // 脚下岩浆/不实心
            }
            return !this.hasDangerAt(level, p);
        });
    }

    /** 溺水逃生：最近岸边——自身非水、脚下实心（半径 10） */
    private BlockPos findShore(EntityMaid maid) {
        return this.findBlockBy(maid, 10, (level, p) -> {
            if (isWaterBlock(level.getBlockState(p).getBlock())) {
                return false;
            }
            BlockPos below = p.offset(0, -1, 0);
            return level.getBlockState(below).isRedstoneConductor(level, below);
        });
    }

    /** 窒息逃生：最近双格空气（半径 4） */
    private BlockPos findAirSpot(EntityMaid maid) {
        return this.findBlockBy(maid, 4, (level, p) -> level.getBlockState(p).isAir()
                && level.getBlockState(p.offset(0, 1, 0)).isAir());
    }

    /**
     * 垂直垫高（早期内部 重写）：像僵尸搭方块一样往自己所在格放方块，被顶起一格——
     * 这才是"真搭高"（旧版只往脚下悬空处垫，地面战斗永不触发）。
     * （碰撞盒顶面，含移动中的真实位置）上方必须空旷——确保女仆永远是
     * 所在位置"最上面的方块"之上的实体，不会被自己搭的方块夹住窒息。
     * 不夹人）；脚下是实心地面（平地）才放所在格把自己顶起。配合 antiSuffocate
     * 每 tick 兜底，搭高基本不再窒息。
     */
    private boolean buildUp(EntityMaid maid) {
        // 早期内部三百七十二【搭路模式同款】："还没站上上一块（walkOn 推送中）
        // → 本 tick 等待"（返回 true = 垫高动作进行中，不算失败/材料不足）
        if (this.walkOnTicks > 0) {
            return true;
        }
        BlockPos pos = maid.blockPosition();
        // 早期内部一千〇八（issue #41）：放置格一律取脚下那一格（早期内部九百五十八 挖矿/伐木同款）。
        // 旧版"脚下不是空气就垫 pos+1"在红石粉/雪层/水里会把方块直接放进她的上半身甚至
        // 头格——顶起稍有滞后就是自己把自己闷住（反馈："头部所在格被方块压窒息"）。
        // 脚下格有不可覆盖的方块（非空气非流体）时不垫：不拆红石/火把，也绝不往身上放。
        BlockPos place = pos;
        net.minecraft.world.level.block.state.BlockState feet =
                maid.level().getBlockState(pos);
        if (!feet.isAir() && feet.getFluidState().isEmpty()) {
            logBuildRefused(maid, "脚下格有不可覆盖的方块");
            return false;
        }
        if (feet.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)) {
            logBuildRefused(maid, "脚下格是岩浆");
            return false;
        }
        // 防窒息：只拦会真正闷住她的实心满块（isSuffocating）——水/火把/树叶等
        // 可穿过的格子不再误拦（旧版严格 isAir 在红石/装饰上方永远搭不上去）
        if (suffocates(maid.level(), place.offset(0, 1, 0))
                || suffocates(maid.level(), place.offset(0, 2, 0))) {
            logBuildRefused(maid, "放置格/头顶 2 格有实心方块（防窒息拦下）");
            return false;
        }
        // 早期内部：女仆实际头顶（bounding box 顶面）上方必须无实心块——
        // 快速连续搭高时实体位移滞后，blockPosition 检查不够，必须按真实位置判定
        double headY = maid.getBoundingBox().max(net.minecraft.core.Direction.Axis.Y);
        BlockPos headPos = new BlockPos((int) maid.getX(), (int) (headY + 0.05), (int) maid.getZ());
        if (suffocates(maid.level(), headPos)
                || suffocates(maid.level(), headPos.offset(0, 1, 0))) {
            logBuildRefused(maid, "实际头顶被堵（正在被顶起/贴天花板）");
            return false; // 实际头顶被堵（正在被顶起中）→ 等站稳再垫，防窒息
        }
        // 早期内部五百三十六：目标格被主人碰撞箱占着就不搭
        // （防把主人痊住/盖头）——在取料前拦，不浪费方块
        if (com.maidsmart.tool.MaidPlaceGuard.blockedAtOwner(maid, place)) {
            logBuildRefused(maid, "目标格被主人碰撞箱占着");
            return false;
        }
        Block block = this.takeBuildBlock(maid);
        if (block == null) {
            logBuildRefused(maid, com.maidsmart.tool.MaidPlaceGuard.blocked(maid)
                    ? "悬空禁搭（脚下无地 / 滑翔飞行中）"
                    : "背包里没有能搭的方块");
            return false;
        }
        maid.level().setBlock(place, block.defaultBlockState(), 3);
        trackCombatPlaced(maid, place, block); // 早期内部十七：战斗方块登记（30 秒自清）
        // 早期内部三十七：搭方块摆臂动画 + 放置音效（搭路模式同款）
        maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        if (maid.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            com.maidsmart.task.PlacedBlockTracker.placeSound(sl, place, block);
        }
        // 早期内部三百七十二【搭路模式同款·beginWalkOn】：登记"站上去"目标并给
        // 首次推力——后续由钉柱段的 walkOn 持续推送直到站上目标格（12 tick
        // 超时），与搭路 beginWalkOn/walkOn 完全一致
        this.walkOnY = place.getY() + 1.0;
        this.walkOnTicks = 12;
        net.minecraft.world.phys.Vec3 cur = maid.getDeltaMovement();
        maid.setDeltaMovement(new net.minecraft.world.phys.Vec3(0.0,
                Math.max(cur.y, 0.42), 0.0));
        return true;
    }

    /**
     * 早期内部：连续两次被近身 → 击退周围所有敌人（无伤害，仅击退）+
     * 起步搭高 1 块，并进入强制搭高状态（持续往上垫、不逃跑）。
     * 旧版同一 tick 连放 3 层——实体来不及被顶起 → 自己窒息。改为只放 1 块
     * 起步，后续由强制搭高状态按安全节奏（BUILD_COOLDOWN）继续，效果仍是快速上高。
     */
    private void triggerPillarBurst(EntityMaid maid) {
        this.forcedPillar = true;
        // 1. 击退周围 5 格敌人（无伤害）
        this.pushBackNearby(maid);
        // 早期内部：删除击退搭高垫水（旧 早期内部 水桶垫水缓冲——实测严重
        // 影响向上搭高节奏：脚下放水+1 秒后收回的收放循环拖慢垫高，删除）
        // 2. 起步搭高 1 块（防窒息：不在同一 tick 连放多层）
        if (this.pillarBaseY < 0) {
            this.pillarBaseY = maid.blockPosition().getY();
        }
        if (!this.buildUp(maid)) {
            this.forcedPillar = false; // 起步失败（头顶被堵/没材料）→ 不进入强制搭高
        }
        this.buildCooldown = 3;
    }

    /** 早期内部：击退女仆周围 5 格的所有敌人（无伤害，仅击退，从女仆位置向外推）
     *  早期内部：威胁 = 敌对生物 + 对女仆/主人带仇恨的中立生物（isThreat） */
    private void pushBackNearby(EntityMaid maid) {
        List<Mob> nearby = maid.level().getEntitiesOfClass(Mob.class,
                maid.getBoundingBox().inflate(5.0),
                m -> m instanceof LivingEntity && com.maidsmart.dialogue.PerceptionManager.isThreat((LivingEntity) m, maid));
        for (Mob m : nearby) {
            double dx = m.getX() - maid.getX();
            double dz = m.getZ() - maid.getZ();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len < 0.01) {
                continue; // 完全重叠：跳过
            }
            m.knockback(0.5, dx / len, dz / len); // 小力度击退（无伤害）
        }
    }

    /** 卡住检测（借鉴 numen UnstuckDetector 的滑动窗口思想，简化为连续计数） */
    private void trackStuck(EntityMaid maid) {
        double x = maid.getX();
        double z = maid.getZ();
        double dx = x - this.lastStuckX;
        double dz = z - this.lastStuckZ;
        if (dx * dx + dz * dz < stuckThreshold() * stuckThreshold()) {
            this.stuckTicks++;
        } else {
            this.stuckTicks = 0;
            this.lastStuckX = x;
            this.lastStuckZ = z;
        }
    }

    /**
     * 搭方块翻越（早期内部，借鉴 EpicSiege/战斗动画外模僵尸"搭方块追人"的逆向逃生版）：
     * 逃跑方向前方 2 格有墙 → 垫自己与墙之间的脚下形成上升台阶（连续垫，
     * 她走上台阶再垫下一级，阶梯式翻墙）；前方脚下悬空（断崖）→ 垫前方脚下搭桥。
     * 只垫"该垫"的位置，不破坏任何方块。
     */
    private boolean bridgeStep(EntityMaid maid, LivingEntity threat) {
        double dx = maid.getX() - threat.getX();
        double dz = maid.getZ() - threat.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.01) {
            return false;
        }
        int y = maid.blockPosition().getY();
        int tx1 = (int) Math.floor(maid.getX() + dx / len);
        int tz1 = (int) Math.floor(maid.getZ() + dz / len);
        int tx2 = (int) Math.floor(maid.getX() + dx / len * 2.0);
        int tz2 = (int) Math.floor(maid.getZ() + dz / len * 2.0);
        // 情况 A：前方 2 格是【实心满块】墙（早期内部：树叶/高草/水等非实心不算墙，
        // 防止"只喜欢原地平搭"乱垫浪费方块）→ 垫前方 1 格脚下，形成上升台阶
        BlockPos wallPos = new BlockPos(tx2, y, tz2);
        if (maid.level().getBlockState(wallPos).isRedstoneConductor(maid.level(), wallPos)) {
            BlockPos step = new BlockPos(tx1, y - 1, tz1);
            if (maid.level().getBlockState(step).isAir()
                    && maid.level().getBlockState(new BlockPos(tx1, y, tz1)).isAir()) {
                return this.placeBlock(maid, step);
            }
            return false;
        }
        // 情况 B：前方 1 格脚下悬空（断崖/缺口）→ 垫前方脚下搭桥
        BlockPos gap = new BlockPos(tx1, y - 1, tz1);
        if (maid.level().getBlockState(gap).isAir()
                && maid.level().getBlockState(new BlockPos(tx1, y, tz1)).isAir()) {
            return this.placeBlock(maid, gap);
        }
        return false;
    }

    /** 放一块搭方块（背包数量最多的优先，早期内部） */
    private boolean placeBlock(EntityMaid maid, BlockPos pos) {
        // 早期内部五百三十六：目标格被主人碰撞箱占着就不搭
        // （防把主人痊住/盖头）——在取料前拦，不浪费方块
        if (com.maidsmart.tool.MaidPlaceGuard.blockedAtOwner(maid, pos)) {
            return false;
        }
        Block block = this.takeBuildBlock(maid);
        if (block == null) {
            return false;
        }
        maid.level().setBlock(pos, block.defaultBlockState(), 3);
        trackCombatPlaced(maid, pos, block); // 早期内部十七：战斗方块登记（60 秒自清）
        return true;
    }

    /**
     * 它的【眼睛格】（脚底+1，MC 窒息判定即头部所在格）放方块封头 + 头顶盖帽，
     * 尝试让它窒息。纯被动机制，无任何气泡。
     * 设计要点（替代旧 早期内部 "搭完后糊脸"——旧版等搭到顶/安全高度才操作，
     * 30 格时怪物早丢索敌，封头无意义）：
     * - 只在搭方块（buildUp）成功之后调用，与搭高共享 buildCooldown（4 tick），
     *   形成"搭一块 → 封一次头 → 再搭一块"的交替节奏； - 眼睛格已实心 → 直接返回（已封住/已被地形挡住），不重复烧方块； - 身高 <1.4 的低矮怪（蜘蛛 0.9）跳过——眼睛在自身格内，单方块封不住； - 每场自保会话最多 3 次尝试（suffocateBudget，start 重置），防耗尽背包； - 方块永久留下（玩家选择，不自动清理）。
     */
    private void trySuffocateDuringBuild(EntityMaid maid, LivingEntity threat) {
        try {
            if (this.suffocateBudget <= 0) {
                return;
            }
            if (threat == null || !threat.isAlive()) {
                return;
            }
            double bb = threat.getBoundingBox().max(net.minecraft.core.Direction.Axis.Y);
            double eyeY = threat.getEyeY(); // getEyeY
            if (eyeY - bb < 1.4) {
                return; // 低矮怪：眼睛格在自身格内，单方块封不住
            }
            BlockPos foot = threat.blockPosition();
            BlockPos eyeCap = foot.offset(0, 1, 0);
            if (!maid.level().getBlockState(eyeCap).isAir()) {
                return; // 眼睛格已实心 → 已封住/已被堵，跳过
            }
            // 早期内部五百三十六：目标格被主人碰撞箱占着就不搭
            // （防把主人痊住/盖头）——在取料前拦，不浪费方块
            if (com.maidsmart.tool.MaidPlaceGuard.blockedAtOwner(maid, eyeCap)) {
                return;
            }
            Block block = this.takeBuildBlock(maid);
            if (block == null) {
                return;
            }
            this.suffocateBudget--;
            maid.level().setBlock(eyeCap, block.defaultBlockState(), 3); // 头封块（窒息判定格）
            trackCombatPlaced(maid, eyeCap, block); // 早期内部十七：战斗方块登记（60 秒自清）
            // 盖帽块：脚底 + ceil(身高)（如僵尸 +2），空气才放；取不到跳过（头封块已挡视线）
            int headH = (int) Math.ceil(threat.getBbHeight());
            BlockPos cap = foot.offset(0, headH, 0);
            if (!cap.equals(eyeCap) && maid.level().getBlockState(cap).isAir()) {
                // 早期内部五百三十六：目标格被主人碰撞箱占着就不搭
                // （防把主人痊住/盖头）——在取料前拦，不浪费方块
                if (com.maidsmart.tool.MaidPlaceGuard.blockedAtOwner(maid, cap)) {
                    return;
                }
                Block capBlock = this.takeBuildBlock(maid);
                if (capBlock != null) {
                    maid.level().setBlock(cap, capBlock.defaultBlockState(), 3);
                    trackCombatPlaced(maid, cap, capBlock); // 早期内部十七：战斗方块登记
                }
            }
            // 与搭高共享冷却：本次调用不重置（buildUp 成功后已置 buildCd），
            // 下一轮 4 tick 后照常搭高/封头交替
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /**
     * A. 保命兜底（本方法，会话内）：
     * ① 泡岩浆（环境致命）——传送是比任何自救都快的脱身手段；
     * ② 血量危急（<15%）——保命第一，打断搭高/走位也值得；
     * ③ 弹尽粮绝——有威胁、血 <30%、无搭方块材料且无珍珠（走位拉不开
     *    死局，再耗下去会死，交给主人身边更安全）。
     *（heallessSiegeTicks → startDescend）。恢复中不提前接走。 B. 恢复后归位支援：解除自保 → teleportHomeOnExit（退出分支内调用， 主人死亡等安全护栏保留）。"残血保命、恢复支援"各归各位。 策略承诺窗口：搭高进行中（forcedPillar / pillarBaseY 未到安全高度）或 走位承诺期内（fleeDirCooldown > 0）不传送——选定策略就执行完，不半路 拽走；危急（②）与岩浆（①）例外，保命优先于承诺。
     */
    private void tryTeleportFallback(EntityMaid maid, LivingEntity threat, float ratio, boolean danger) {
        boolean lavaNow = this.envDangerCritical(maid);
        boolean critical = ratio < 0.15f;
        boolean desperate = threat != null && ratio < 0.3f && !this.hasLocalEscape(maid);
        // 早期内部三百六十五：塔顶无回血资源被围困不再是传送条件——改为下塔接着打
        boolean wantTeleport = lavaNow || critical || desperate;
        if (!wantTeleport) {
            return;
        }
        boolean pillarBuilding = this.forcedPillar
                || (this.pillarBaseY >= 0
                    && maid.blockPosition().getY() - this.pillarBaseY < pillarTargetHeight(maid, threat));
        if ((pillarBuilding || this.fleeDirCooldown > 0) && !critical && !lavaNow) {
            return; // 承诺窗口：搭高/走位执行中不换招
        }
        this.teleportHome(maid);
    }

    /** 早期内部三百六十五：下塔播报（每场一次，走策略播报冷却） */
    private void announceDescend(EntityMaid maid) {
        if (this.announceCooldown-- > 0 || this.announcedDescend) {
            return;
        }
        this.announcedDescend = true;
        this.announceCooldown = announceCooldown();
        maid.getChatBubbleManager().addTextChatBubble("包里没有回血的东西了，我先撤到你身边！");
    }

    /**
     * 早期内部三百六十三：本地逃生资源探测（无副作用）——
     * ① 背包里有可用垫脚方块（MaidBuildBlockFilter.hasBuildBlock，只查不扣）；
     * ② 背包里有末影珍珠。
     * 走位拉身位不需要资源（永远算不上"弹尽粮绝"），不计入。
     * 两者皆无 = 真正弹尽粮绝，传送兜底才有意义。
     */
    private boolean hasLocalEscape(EntityMaid maid) {
        try {
            if (com.maidsmart.tool.MaidBuildBlockFilter.hasBuildBlock(
                    com.maidsmart.tool.MaidBuildBlockFilter.view(maid.getAvailableBackpackInv()),
                    maid.level(), maid.blockPosition())) {
                return true;
            }
            net.minecraft.world.item.Item pearl = net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .get(ResourceLocation.parse("minecraft:ender_pearl"));
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (!s.isEmpty() && pearl != null && s.getItem() == pearl) {
                    return true;
                }
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：自己背包里没有垫脚方块/末影珍珠 →
            // 再看精妙背包/旅行者背包（只读探针）。这条决定"要不要走传送兜底"，口径放宽才不会
            // 出现"精妙背包里一堆方块却判定弹尽粮绝、直接传送回来"。
            if (com.maidsmart.tool.MaidExtraContainer.contains(maid,
                    s -> com.maidsmart.tool.MaidBuildBlockFilter.isUsableBuildStack(s, null, null))) {
                return true;
            }
            if (pearl != null && com.maidsmart.tool.MaidExtraContainer.contains(maid, s -> s.getItem() == pearl)) {
                return true;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /**
     * 早期内部三百六十七：是否站在自己塔顶——脚下/脚下第二格是登记过的战斗方块
     * （脚下一格是下落瞬间/半格顶起状态的容错）。塔顶禁止走位（防止把人从
     * 塔边拽下去），站桩交给反击/守势/下塔机制。
     */
    private boolean standingOnOwnTower(EntityMaid maid) {
        try {
            BlockPos feet = maid.blockPosition();
            return PlacedBlockTracker.trackedBlockId(maid.level(), feet.offset(0, -1, 0)) != null
                    || PlacedBlockTracker.trackedBlockId(maid.level(), feet.offset(0, -2, 0)) != null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /**
     * 早期内部五百五十一：搭高的**材料**门槛——背包里有没有能搭的方块（无副作用探测）。
     *
     * 与 hasHealResource 分开：回血资源决定"上去以后干什么"（塔顶守势回血 or 待
     * 一会儿就下来），材料才决定"能不能搭"。旧版把前者当成了后者的前置
     * （早期内部三百六十五），于是"包里一堆方块、没带药"的女仆被围殴时一块都不搭。
     */
    private boolean hasBuildBlock(EntityMaid maid) {
        try {
            if (com.maidsmart.tool.MaidBuildBlockFilter.hasBuildBlock(
                    com.maidsmart.tool.MaidBuildBlockFilter.view(maid.getAvailableBackpackInv()),
                    maid.level(), maid.blockPosition())) {
                return true;
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：自己背包没有 → 再看精妙背包/
            // 旅行者背包（只读探针，不搬动物品；真取料时由 takeBuildBlock 里的 pull 搬进来）。
            // 这个门禁必须跟着放宽——否则"背包空、精妙背包里一堆方块"的女仆连试都不试。
            return com.maidsmart.tool.MaidExtraContainer.contains(maid,
                    s -> com.maidsmart.tool.MaidBuildBlockFilter.isUsableBuildStack(s, null, null));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /**
     * 治疗/再生/增益都算"能帮到自己"）/ 金苹果 / 治疗食物（HEAL_FOODS 名单）。
     * 全无 = 塔顶守势没有意义（自然回血都保证不了），围困 10 秒传送兜底。
     * 于是"包里明明有食物（金胡萝卜、各种模组料理）却判成没有" → 被围殴时一块不搭
     * （早期内部五百五十一 之所以绕道去改门槛，就是被这个假阴性带偏的）。
     * 现在改成与投喂系统【同一个口径】——{@link com.maidsmart.action.EmotionalActionExecutor#isFeedableFood}
     * （= 女仆框架 自己的 {@code DefaultMaidHealSelfMeal.isHealMeal} 口径：有食物属性组件且不在 投喂黑名单里），任何"能吃的东西"都算回血资源；金苹果走上面那条单独判定 （它被投喂黑名单刻意排除，但作为回血资源必须算）。
     */
    private boolean hasHealResource(EntityMaid maid) {
        return healResourceId(maid) != null;
    }

    /** 早期内部五百五十二：回血资源探测的"证据"版——返回第一个被认出来的物品注册名，
     *  没有则 null。自保诊断日志会把它写出来（"回血资源=minecraft:golden_carrot"），
     *  以后再出现"她怎么不搭"就能一眼看出判定有没有认错。 */
    private String healResourceId(EntityMaid maid) {
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                String id = healResourceName(inv.getStackInSlot(i));
                if (id != null) {
                    return id;
                }
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：自己背包里没有 → 再看精妙背包/
            // 旅行者背包（只读探针）。返回一句人话而不是注册名——这个方法同时是日志里的
            // "回血资源=…"证据，写成"（精妙背包/旅行者背包）"比编一个假 id 诚实。
            if (com.maidsmart.tool.MaidExtraContainer.contains(maid, s -> healResourceName(s) != null)) {
                return "（精妙背包/旅行者背包）";
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return null;
    }

    /**
     * 早期内部六百三十九：金苹果/附魔金苹果——"着火吃"（{@link #eatGoldenAppleForFire}）与
     * "低血吃"（{@link #useGoldenApple}）两条消耗路径、以及"从精妙背包取物"的谓词共用这一份判定
     * （口径分叉是本模组吃过亏的地方）。
     */
    private static boolean isGoldenAppleStack(ItemStack s) {
        if (s == null || s.isEmpty() || s.getItem() == null) {
            return false;
        }
        return s.getItem() == net.minecraft.world.item.Items.GOLDEN_APPLE    // golden_apple
                || s.getItem() == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE; // enchanted_golden_apple
    }

    /**
     * 单件物品算不算"回血资源"（返回它被认出来的注册名，不算则 null）——
     * 早期内部六百三十九：从 {@link #healResourceId} 抽出来，好让"她自己背包"
     * 与"精妙背包/旅行者背包"两条判定**共用同一份口径**（口径分叉是本模组吃过亏的地方）。
     */
    private static String healResourceName(ItemStack s) {
        if (s == null || s.isEmpty() || s.getItem() == null) {
            return null;
        }
        net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem());
        if (key == null) {
            return null;
        }
        String id = key.toString();
        if (s.getItem() instanceof net.minecraft.world.item.PotionItem) {
            return id;
        }
        if (id.equals("minecraft:golden_apple")
                || id.equals("minecraft:enchanted_golden_apple")) {
            return id;
        }
        // 早期内部五百五十二：通用食物判定（模组食物/金胡萝卜等同样算）
        if (com.maidsmart.action.EmotionalActionExecutor.isFeedableFood(s)) {
            return id;
        }
        for (String food : HEAL_FOODS) {
            if (id.equals(food)) {
                return id;
            }
        }
        return null;
    }

    /**
     * 主人主动 TP 女仆不受影响（不走 teleportToOwner）。
     * 撤销自己身边判定：被怪追着跑时自己身边永远有怪 → 永远不传（反馈
     * "怪一直在追导致无法传送"）。现只确认【主人身边】安全即可传送（防 "传回主人身边送死"）；传送成功 → 立即结束自保。 失败（主人身边有怪/无落点）重试间隔固定 5 秒；【成功】传送后走完整 teleportCooldown（默认 600=30 秒）——一场遭遇战最多被接走一次，根治 "传回家→跑回去→再传回家"的连传循环。
     */
    /**
     * <p>反馈者 原版传送早就豁免了（{@code MaidTeleportPreserveMixin} 里 {@code isMaidInSittingPose() || isShiftKeyDown()} 那道闸），但**我们自己**的自保传送没查，于是坐/蹲着也会被拉走。 这里补上同一道闸，两条自保传送路径（{@link #teleportHome} / {@link #teleportHomeOnExit}） 共用。开关 {@code combat.teleportExemptSitting} 默认开；关掉 = 旧行为。 <p>【为什么不是"禁止她站起来"】受伤时 {@code onMaidHurt} 本来就会让她起身（早期内部）， 起身后这个判据自然为假、传送恢复——玩家要的"停下就别动"与"挨打要能逃"两者不冲突。
     */
    private static boolean shouldSkipTeleportForParked(EntityMaid maid) {
        try {
            if (!com.maidsmart.config.MaidSmartConfig.COMBAT_TELEPORT_EXEMPT_SITTING.get()) {
                return false; // 开关关掉 → 旧行为
            }
            // 【早期内部七百六十二·补"乘客"这一态】原来只判坐姿/蹲下，漏了 **isPassenger()**——
            // 而 女仆框架 的椅子（EntityChair）/坐垫（EntitySit）让女仆变成的是"乘客"，不是坐姿、
            // 也不是蹲下（本仓库 MaidPlaceGuard / MaidRideKit 的注释都写明了这一点）。于是
            // "坐在玩家给的坐垫上干活"的女仆残血时仍会被自保归位拽走——正是 issue #31 那句
            // "坐垫/骑乘/蹲下 = 玩家明确停放"里唯一没兑现的一档。
            // 本模块对 女仆框架 原版传送的豁免（MaidTeleportPreserveMixin）本来就有 isPassenger()，
            // 这里补齐即与它同口径；她若真想起身，受伤时 onMaidHurt 会清坐姿、判据自然为假。
            if (maid.isMaidInSittingPose() || maid.isShiftKeyDown() || maid.isPassenger()) {
                return true; // 坐姿 / 蹲下（Shift）/ 乘客（女仆框架 坐垫·椅子、原版船车、坐骑…）
            }
            // 【早期内部七百二十一】被骑乘指挥棒绑上的骑乘女仆同理：她此刻是**乘客**，位置由坐骑
            // 每 tick 覆写（rideTick → positionRider），而自保的 teleport 内部会先 stopRiding()
            // 把她从坐骑上踹下来——实机日志实证：绑上龙之后她吃到 inWall 伤害 → 自保启动
            // （hp=99% 也启动）→ exit teleport → 她离开龙背。完整口径见 1.20.1 树同名方法。
            //
            // 【早期内部七百二十六·点1】统一到 isSpecialMountRider（= 棒绑的任何坐骑 + 载具外模载具 +
            //  龙类外模龙）：特殊载具上"一切自动传送都不生效"，而自保的逃生 teleport 正是自动传送的
            //  一种。判据只有一处，将来漏判也只会漏在这一格。
            return com.maidsmart.combat.RideBindManager.isSpecialMountRider(maid)
                    || com.maidsmart.combat.RideBindManager.isRideRider(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    private void teleportHome(EntityMaid maid) {
        // 【R1118】航图「飞过去」期间不归位：传送会打断这一趟，也可能 unRide 甩下绳子上的玩家
        if (com.maidsmart.patrol.MaidTravelTarget.active(maid)) {
            return;
        }
        // 早期内部三百九十（反馈：自保模式禁止传送，玩家日程表手动传送除外）：
        // 自保会话期间一切自保逃生传送停用（岩浆/血量危急/弹尽粮绝兜底也
        // 不传）——本地逃生（珍珠/药水/走位/搭高/反击）接管；玩家日程表
        // 召唤走 ScheduleNetworking 通道不受影响；解除归位传送在会话结束
        //（标记清除）后才发，不受此限
        if (isSelfPreserving(maid)) {
            return;
        }
        long now = maid.level().getGameTime();
        if (now - this.lastTeleportTime < 100) {
            return; // 尝试间隔 5 秒（失败重试的实时性）
        }
        if (now - this.lastTeleportSuccessTime < teleportCooldown()) {
            return; // 成功传送后的长冷却（默认 30 秒）
        }
        LivingEntity owner = maid.getOwner();
        if (owner == null) {
            return;
        }
        // 早期内部八十三：主人已死亡（尸体停在死亡地点等待重生）不传——
        // 旧版会把自保中的女仆直接拽到主人尸体旁（反馈实测"女仆传到了死亡
        // 地点而不是重生点"的元凶）；home 看家钉死同样不传。
        // 早期内部八百零三：建造/指标石临时搭建中一并让位（见 homeInert）。
        if (!owner.isAlive() || maid.isHomeModeEnable()
                || com.maidsmart.build.MaidBuildBehavior.homeInert(maid)) {
            return;
        }
        // 早期内部七百一十八【issue #31】：她自己坐下/蹲着（玩家明确停放）时不传。
        if (shouldSkipTeleportForParked(maid)) {
            return;
        }
        double dx = maid.getX() - owner.getX();
        double dz = maid.getZ() - owner.getZ();
        if (dx * dx + dz * dz < 25.0) {
            return; // 已在主人 5 格内，不用传
        }
        // 早期内部：半径从写死 6 改为配置（teleportSafeRadius，默认 4）——反馈
        // 6 格太宽松（远处怪物也算不安全，导致一直不传），4 格更贴身合理
        double sr = teleportSafeRadius();
        // 早期内部：只判定主人身边安全即可传送（自己身边有怪不再拦截——被追时
        // 自己身边永远有怪，双判定会导致永远传不回去）
        if (this.anyVisibleMonsterAround(owner, sr)) {
            return; // 主人身边不安全，本轮不传
        }
        // 早期内部二百零五：安全落点闸——主人飞行/悬空时直传坐标 = 半空坠落摔死
        // （退出传送同款根因）；无落点本轮不传，落地后自然归队
        if (!(owner.level() instanceof net.minecraft.server.level.ServerLevel ownerLevel)) {
            return;
        }
        net.minecraft.core.BlockPos stand = com.maidsmart.follow.MaidChunkLoadManager
                .findStandNear(ownerLevel,
                        new net.minecraft.core.BlockPos((int) Math.floor(owner.getX()),
                                (int) Math.floor(owner.getY()),
                                (int) Math.floor(owner.getZ())));
        if (stand == null) {
            LOGGER.info("self preserve teleport skipped (no stand near owner): maid={} ownerY={}",
                    maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                    String.format("%.1f", owner.getY()));
            return;
        }
        // 主人身边已验证安全 → 传到安全落脚点（早期内部：传送不再结束保命会话——
        // 会话由 tick 维护；传回后血若仍低会继续回血/警戒，血恢复且环境安全后自然结束）
        // 早期内部四百四十二：重锤跃起中禁止自保归位传送（同上——空中禁传送）
        if (MaidMaceSmashBehavior.isAirborne(maid)) {
            return;
        }
        maid.teleportTo(ownerLevel, stand.getX() + 0.5, stand.getY(),
                stand.getZ() + 0.5, java.util.Collections.emptySet(),
                owner.getYRot(), owner.getXRot());
        maid.fallDistance = 0.0f;
        this.lastTeleportTime = now;
        this.lastTeleportSuccessTime = now; // 早期内部三百六十二：成功传送记长冷却
        // 早期内部七百一十七【issue #27】：跨维传送后补属性表包（客户端血上限只来自那一包）
        com.maidsmart.command.MaidResyncCommand.scheduleAttributeResend(maid);
        // 早期内部：真传送成功播报（不暗示"绝对安全"，与可能紧接着的"情况不妙"
        // 语义连贯："撤了" → "回到主人身边"）
        // 早期内部：播报 60 秒限频——传送冷却 5 秒时会反复连传连喊（实测刷屏）
        if (now - this.lastHomeAnnounceTick >= 1200) {
            this.lastHomeAnnounceTick = now;
            maid.getChatBubbleManager().addTextChatBubble("我回到主人身边了，先缓缓……");
        }
    }

    /** 早期内部：末影珍珠逃生——致命时刻（血<20% 且威胁贴身）扔珍珠瞬移走 */
    private boolean pearlEscape(EntityMaid maid, LivingEntity threat) {
        if (this.pearlCooldown > 0) {
            return false;
        }
        IItemHandler inv = maid.getAvailableBackpackInv();
        net.minecraft.world.item.Item pearlItem = net.minecraft.core.registries.BuiltInRegistries.ITEM
                .get(ResourceLocation.parse("minecraft:ender_pearl"));
        int slot = -1;
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack s = inv.getStackInSlot(i);
            if (!s.isEmpty() && pearlItem != null && s.getItem() == pearlItem) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            return false;
        }
        // 落点：反威胁方向 16 格
        double dx = maid.getX() - threat.getX();
        double dz = maid.getZ() - threat.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.01) {
            return false;
        }
        int tx = (int) Math.floor(maid.getX() + dx / len * 16.0);
        int tz = (int) Math.floor(maid.getZ() + dz / len * 16.0);
        net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) maid.level();
        // 找该列的地面（从当前高度向下找到第一个实心格）
        int ty = maid.blockPosition().getY();
        while (ty > 0 && level.getBlockState(new BlockPos(tx, ty, tz)).isAir()) {
            ty--;
        }
        if (this.hasDangerAt(level, new BlockPos(tx, ty, tz))) {
            return false; // 落点危险（岩浆等），不扔
        }
        // 早期内部【珍珠落点安全判定（治活埋/卡墙）】：落点不是简单"有地面"就够。 珍珠瞬移是直接 setPos——落点上下被实心方块夹住 / 头顶封死会窒息或卡墙。 守卫：脚下是实心可站（防落入岩浆/深渊）+ 站立位与头顶 ≥2 格空气（防窒息）。
        BlockPos standPos = new BlockPos(tx, ty + 1, tz); // 站立格
        BlockPos belowPos = new BlockPos(tx, ty, tz); // 脚下格
        if (!level.getBlockState(belowPos).isAir() // 脚下是实心（非空）
                || !level.getBlockState(standPos).isAir() // 站立格是空气
                || !level.getBlockState(standPos.offset(0, 1, 0)).isAir() // 头顶 1 格空气
                || !level.getBlockState(standPos.offset(0, 2, 0)).isAir()) { // 头顶 2 格空气
            return false; // 落点会被活埋/卡墙 → 不扔（治旧版 stuck）
        }
        inv.extractItem(slot, 1, false);
        // 早期内部：投掷原版末影珍珠（紫色轨迹 + 落地传送特效），不再直接瞬移
        if (!this.throwPearlTo(maid, level, tx + 0.5, standPos.getY() + 0.5, tz + 0.5)) {
            // 投掷失败（异常兜底）→ 直接瞬移
            maid.setPos(tx + 0.5, standPos.getY() + 0.0, tz + 0.5);
            // 早期内部：传送不重置 fallDistance——珍珠逃生落地瞬间摔落距离归零，
            // 避免从战斗地点带过去的累计伤害（落地水突变检测也有兜底）
            maid.fallDistance = 0.0f;
        }
        this.pearlCooldown = pearlCooldown();
        return true;
    }

    /** 早期内部：喝治疗药水（Instant Health 直接回血）；没有返回 false */
    private boolean useHealingPotion(EntityMaid maid) {
        IItemHandler inv = maid.getAvailableBackpackInv();
        for (int i = -2; i < inv.getSlots(); i++) {
            ItemStack stack = potionSlot(maid, inv, i);
            if (stack.isEmpty()) {
                continue;
            }
            Item item = stack.getItem();
            // 早期内部：饮用/喷溅/滞留治疗药水都算（旧版只认饮用型 PotionItem）
            boolean isPotion = item instanceof net.minecraft.world.item.PotionItem
                    || item instanceof net.minecraft.world.item.SplashPotionItem
                    || item instanceof net.minecraft.world.item.LingeringPotionItem;
            if (!isPotion) {
                continue;
            }
            net.minecraft.world.item.alchemy.Potion potion =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (potion == null) {
                continue;
            }
            net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.POTION.getKey(potion);
            if (key == null) {
                continue;
            }
            // 治疗 I（healing）= 4 点，治疗 II（strong_healing）= 8 点（与玩家喝药一致）
            float heal;
            if ("minecraft:healing".equals(key.toString())) {
                heal = 4.0f;
            } else if ("minecraft:strong_healing".equals(key.toString())) {
                heal = 8.0f;
            } else {
                continue;
            }
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
            ItemStack shown = stack.copy();
            consumePotion(maid, inv, i);
            maid.heal(heal);
            this.giveBottle(maid);
            // 【R1253】喝药动作：摆臂 + 副手把这瓶药水举一下（原先只有效果、没有任何动作）
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
            com.maidsmart.combat.BombPose.showGated(maid, shown); // 早期内部：喝药留空玻璃瓶（原版逻辑）
            LOGGER.info("self drink: potion={} hp={}%",
                    potionKey(stack),
                    String.format("%.0f", this.hpRatio(maid) * 100.0f));
            // 早期内部g7：瞬间治疗短 CD（40 tick ≈ 2 秒可连喝）——规则
            // "除瞬间治疗外其他药水 CD = 时长"
            this.markPotionUsed(potionKey(stack), maid.level().getGameTime(), 40);
            return true;
        }
        return false;
    }

    /** 早期内部：消耗药水后返还空玻璃瓶（与玩家喝药一致，不"凭空消失"） */
    private void giveBottle(EntityMaid maid) {
        net.minecraft.world.item.Item bottle = net.minecraft.core.registries.BuiltInRegistries.ITEM
                .get(ResourceLocation.parse("minecraft:glass_bottle"));
        if (bottle != null) {
            ItemHandlerHelper.insertItemStacked(maid.getAvailableBackpackInv(), new ItemStack(bottle), false);
        }
    }

    /**
     * 早期内部g：通用喝【饮用型】药水——背包找含指定效果 id 的药水，喝掉返还
     * 空瓶、施加全部效果。返回该药水最长效果时长（tick，作 CD；瞬间效果短 CD）；
     * 没喝到返回 -1。（溺水喝水肺 / 其他情境药水复用）
     */
    private int drinkPotionWithEffect(EntityMaid maid, String effectId) {
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.PotionItem)) {
                    continue;
                }
                net.minecraft.world.item.alchemy.Potion potion =
                        com.maidsmart.brew.PotionCompat.of(stack);
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                if (potion == null || !potionHasEffect(potion, effectId)) {
                    continue;
                }
                inv.extractItem(i, 1, false);
                this.giveBottle(maid);
                LOGGER.info("self drink: potion={} hp={}%",
                        potionKey(stack),
                        String.format("%.0f", this.hpRatio(maid) * 100.0f));
                int maxDur = 0;
                // 早期内部二百五十九：旧版用 PotionUtils.m_43571_ 只读 自定义弹药效果
                //（标准药水效果在 Potion 注册表，读了恒空 → 女仆喝标准药水无效果）；
                // 改用 potionEffectsOf（Potion 字段 + 自定义弹药效果 合并）。
                for (net.minecraft.world.effect.MobEffectInstance e :
                        potionEffectsOf(stack)) {
                    maid.addEffect(new net.minecraft.world.effect.MobEffectInstance(e));
                    maxDur = Math.max(maxDur, e.getDuration());
                }
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
                this.resourceUsed = true;
                // 早期内部g7：按药水种类记 CD（= 该药水最长时长；瞬间效果短 CD）
                this.markPotionUsed(potionKey(stack), maid.level().getGameTime(), maxDur > 0 ? maxDur : 40);
                return Math.max(40, Math.min(maxDur > 0 ? maxDur : 40, 12000));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return -1;
    }

    /**
     * 早期内部g：扔【喷溅/滞留型】药水——在自己位置生成 AreaEffectCloud 施加
     * 效果（与抗火云同机制）。返回最长效果时长（CD）；没找到返回 -1。
     */
    private int splashPotionWithEffect(EntityMaid maid, String effectId) {
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                boolean splash = item instanceof net.minecraft.world.item.SplashPotionItem
                        || item instanceof net.minecraft.world.item.LingeringPotionItem;
                if (!splash) {
                    continue;
                }
                net.minecraft.world.item.alchemy.Potion potion =
                        com.maidsmart.brew.PotionCompat.of(stack);
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                if (potion == null || !potionHasEffect(potion, effectId)) {
                    continue;
                }
                net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) maid.level();
                net.minecraft.world.entity.AreaEffectCloud cloud =
                        new net.minecraft.world.entity.AreaEffectCloud(level,
                                maid.getX(), maid.getEyeY(), maid.getZ());
                cloud.setPotionContents(new net.minecraft.world.item.alchemy.PotionContents(net.minecraft.core.registries.BuiltInRegistries.POTION.wrapAsHolder(potion)));   // setPotion
                cloud.setRadius(4.0f);     // setRadius（旧版误写 setRadiusOnUse=setRadiusOnFall）
                cloud.setWaitTime(10);       // setWaitTime（旧版 setDuration 恰是 setWaitTime，碰巧正确）
                cloud.setDuration(600);      // setDuration：30 秒云（旧版 m_19714_ 实为 setColor，误用）
                cloud.setOwner(maid);     // setOwner
                level.addFreshEntity(cloud);
                inv.extractItem(i, 1, false);
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
                this.resourceUsed = true;
                LOGGER.info("self drink: potion={} hp={}%",
                        potionKey(stack),
                        String.format("%.0f", this.hpRatio(maid) * 100.0f));
                int maxDur = 0;
                for (net.minecraft.world.effect.MobEffectInstance e : potion.getEffects()) {
                    maxDur = Math.max(maxDur, e.getDuration());
                }
                // 早期内部g7：按药水种类记 CD（= 该药水最长时长；瞬间效果短 CD）
                this.markPotionUsed(potionKey(stack), level.getGameTime(), maxDur > 0 ? maxDur : 40);
                return Math.max(40, Math.min(maxDur > 0 ? maxDur : 40, 12000));
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return -1;
    }

    /** 早期内部二百五十三/二百五十九：药水效果完整读取——Potion 字段效果
     *  （Potion.getEffects，标准药水的效果所在）+ 自定义弹药效果（NBT 自定义效果）
     *  合并。PotionUtils.m_43571_ 只读后者，单独用它效果恒为空。 */
    /** 【R1253】取药水栈：i = -1 主手、-2 副手，其余是背包槽——手上那瓶也算喝得掉 */
    private static ItemStack potionSlot(EntityMaid maid, IItemHandler inv, int i) {
        if (i == -1) {
            return maid.getMainHandItem();
        }
        if (i == -2) {
            return maid.getOffhandItem();
        }
        return inv.getStackInSlot(i);
    }

    /** 【R1253】消耗一瓶：手上直接减一，背包走 extractItem */
    private static void consumePotion(EntityMaid maid, IItemHandler inv, int i) {
        if (i >= 0) {
            inv.extractItem(i, 1, false);
            return;
        }
        ItemStack hand = i == -1 ? maid.getMainHandItem() : maid.getOffhandItem();
        hand.shrink(1);
    }

    private static java.util.List<net.minecraft.world.effect.MobEffectInstance>
    potionEffectsOf(ItemStack stack) {
        java.util.List<net.minecraft.world.effect.MobEffectInstance> out =
                new java.util.ArrayList<>();
        try {
            net.minecraft.world.item.alchemy.Potion p =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (p != null) {
                out.addAll(p.getEffects());
            }
            out.addAll(com.maidsmart.brew.PotionCompat.customEffects(stack));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return out;
    }

    /** 早期内部g：药水是否含指定效果（按注册名，如 minecraft:water_breathing） */
    private static boolean potionHasEffect(net.minecraft.world.item.alchemy.Potion potion, String effectId) {
        try {
            for (net.minecraft.world.effect.MobEffectInstance e : potion.getEffects()) {
                net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect = e.getEffect();
                if (effect == null) {
                    continue;
                }
                net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getKey(effect.value());
                if (key != null && effectId.equals(key.toString())) {
                    return true;
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /**
     * 早期内部g：中毒时喝蜂蜜瓶——原版蜂蜜瓶清除中毒效果 + 恢复 6 饥饿；
     * 这里手动模拟（清除中毒 + 少量回血支撑），喝完留玻璃瓶。没有返回 false。
     */
    private boolean drinkHoneyForPoison(EntityMaid maid) {
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || stack.getItem() != net.minecraft.world.item.Items.HONEY_BOTTLE) {
                    continue; // honey_bottle
                }
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                inv.extractItem(i, 1, false);
                this.giveBottle(maid); // 喝完留玻璃瓶（原版一致）
                maid.removeEffect(net.minecraft.world.effect.MobEffects.POISON); // removeEffect(POISON)
                maid.heal(3.0f);    // 回 1.5 心（近似原版饥饿→饱和恢复）
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
                this.resourceUsed = true;
                return true;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /**
     * 早期内部：负面效果自清（会话内外常驻，见 tick 调用点）——
     * (1) 中毒 → 蜂蜜瓶（精准解毒 + 回血 + 留玻璃瓶；蜂蜜只清中毒，不误伤增益）；
     * (2) 蜂蜜已喝/CD 中/无蜂蜜 → 若自身【无增益效果】且【有负面效果】→ 喝牛奶
     * 清全部效果（牛奶清所有——有增益时喝会把增益也清掉，所以前提是"只有负面
     * buff"）。蜂蜜与牛奶各自独立 CD（potionReady("honey"/"milk")）。
     */
    private void tickCureNegativeEffects(EntityMaid maid) {
        long nowTick = maid.level().getGameTime();
        if (this.potionReady("honey", nowTick)
                && maid.hasEffect(net.minecraft.world.effect.MobEffects.POISON) // hasEffect(POISON)
                && this.drinkHoneyForPoison(maid)) {
            this.markPotionUsed("honey", nowTick, potionCooldown());
            return;
        }
        if (this.potionReady("milk", nowTick)
                && this.hasOnlyNegativeEffects(maid)
                && this.drinkMilkBucket(maid)) {
            this.markPotionUsed("milk", nowTick, potionCooldown());
        }
    }

    /**
     * <p>【为什么从环境逃生链路里搬出来】那句"我卡住了，快喘不过气了！"原先长在
     * {@code environmentalEscape} 的第 4 档（卡墙），于是它同时受三件与"卡住"无关的事摆布：
     * ① 自保会话得先激活；② 得轮到第 4 档（前面岩浆/着火/溺水任何一档 return 掉就轮不到，
     * 尤其"附近有岩浆就绕开"那一档只要半径 3 内有岩浆就抢先 return）；③ 会话进过让位窗口
     * （{@code envGiveUpTick}）时那 5 秒整条逃生链路都不跑。反馈者（#30）报的正是"被自己垫的
     * 方块闷住、又掉血又吃东西、始终不提示"——他要的只是一件事：**真被闷住就说话**。 <p>所以搬到这里：常驻轻量检查（与 {@code tickCureNegativeEffects} 同层，会话内外都跑）， 判据只有一个——**最近 5 秒累计吃到的 in_wall 伤害过没过门槛**。挪位置/顶出那个保命动作 仍留在逃生链路里（那条只管动作、不管提示）。 <p>【为什么不是"一生一次"】"喊过没有"这个状态存在**静态账本**里（{@link SuffocateLedger#announced}）， 只在窗口内伤害点**全部过期**（她真的不卡了）时复位——同一阵里她若又卡住，还能再喊一次； 喊过之后若持续被闷着（伤害一直在窗口内），就只说那一次，不刷屏。 <p>【早期内部七百九十九·issue #30 五修】旧版把"喊过没有"放在行为字段 {@code announcedSuffocate} 上，而 {@code sessionEnter} 每次都清它——可判据读的是静态台账，于是自保会话每重进一次就 能再喊一次（反馈者日志里 `99 → 107 → 113 → 2937` 的重复播报）。现在它跟着账本走， 与自保会话完全解耦。
     */
    private void checkSuffocateAnnounce(EntityMaid maid) {
        int hits = recentSuffocateHits(maid);
        int need = com.maidsmart.config.MaidSmartConfig.COMBAT_SUFFOCATE_HITS.get();
        if (hits <= 0) {
            // 窗口内一次都没有了（她真的不卡了）→ 账本里复位，下一回卡住还能再喊
            SuffocateLedger led = SUFFOCATE_DAMAGE.get(maid.getUUID());
            if (led != null) {
                led.announced = false;
            }
            return;
        }
        if (hits < need) {
            // 正在吃、但还没到门槛 → 低频诊断（30 秒/女仆），对账用
            if (suffocateDiagDue(maid, maid.level().getGameTime())) {
                com.maidsmart.tool.PromaidLog.log("窒息", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " 最近 5 秒吃到 " + hits + " 次窒息，未到门槛 " + need + " 次 → 未播报");
            }
            return;
        }
        SuffocateLedger led = SUFFOCATE_DAMAGE.computeIfAbsent(maid.getUUID(), k -> new SuffocateLedger());
        if (led.announced) {
            return; // 这一阵已经喊过，别刷屏
        }
        led.announced = true;
        maid.getChatBubbleManager().addTextChatBubble("我卡住了，快喘不过气了！");
        // 【R1149】到次数就传送：找 8 格内最近的真正安全格（空气 + 实心脚下 + 不在危险表）
        boolean warped = false;
        if (com.maidsmart.config.MaidSmartConfig.COMBAT_SELF_PRESERVE_ENV_SUFFOCATE.get()) {
            warped = com.maidsmart.protect.DangerEscapeHandler.escapeSuffocation(maid);
        }
        com.maidsmart.tool.PromaidLog.log("窒息", com.maidsmart.tool.PromaidLog.nameOf(maid)
                + " 最近 5 秒吃到 " + hits + " 次窒息（in_wall，门槛 " + need
                + " 次）→ 播报" + (warped ? " + 传送到附近安全格" : "（未传送：开关关闭或 8 格内无安全格）"));
    }

    /** 早期内部：是否"无增益 + 有负面"——牛奶前提（牛奶清全部效果，
     *  有增益时喝 = 把增益也清掉；中性效果如发光不参与判定）。
     *  早期内部一百五十二：MISC_MILK_FEED_WITH_BUFF 开启时忽略增益——
     *  很多装备/饰品带永久增益，旧版永远不满足"无增益"→ 中毒/凋零也不解 */
    private static boolean hasOnlyNegativeEffects(EntityMaid maid) {
        boolean hasHarmful = false;
        boolean buffGate = com.maidsmart.config.MaidSmartConfig.MISC_MILK_FEED_WITH_BUFF.get();
        for (net.minecraft.world.effect.MobEffectInstance ei : maid.getActiveEffects()) {
            net.minecraft.world.effect.MobEffectCategory cat = ei.getEffect().value().getCategory();
            if (cat == net.minecraft.world.effect.MobEffectCategory.BENEFICIAL) {
                if (!buffGate) {
                    return false; // 有增益 → 不喝牛奶（开关开启时照喝）
                }
                continue;
            }
            if (cat == net.minecraft.world.effect.MobEffectCategory.HARMFUL) {
                hasHarmful = true;
            }
        }
        return hasHarmful;
    }

    /** 早期内部：喝牛奶桶——消耗 1 桶、清全部效果、返还空桶（原版一致） */
    private boolean drinkMilkBucket(EntityMaid maid) {
        try {
            IItemHandler inv = maid.getAvailableBackpackInv();
            net.minecraft.world.item.Item milk = net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .get(ResourceLocation.parse("minecraft:milk_bucket"));
            if (milk == null) {
                return false;
            }
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || stack.getItem() != milk) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.COUNTER)) {
                    continue;
                }
                inv.extractItem(i, 1, false);
                // 清全部效果（原版牛奶语义 removeAllEffects）
                java.util.List<net.minecraft.world.effect.MobEffectInstance> effects =
                        new java.util.ArrayList<>(maid.getActiveEffects());
                for (net.minecraft.world.effect.MobEffectInstance ei : effects) {
                    maid.removeEffect(ei.getEffect());
                }
                this.giveBucket(maid); // 喝完返还空桶（原版一致）
                maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
                this.resourceUsed = true;
                LOGGER.info("self drink: milk_bucket hp={}% cleared={}",
                        String.format("%.0f", this.hpRatio(maid) * 100.0f), effects.size());
                return true;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
        return false;
    }

    /** 早期内部：返还空桶（喝牛奶桶后——原版喝完变空桶） */
    private void giveBucket(EntityMaid maid) {
        net.minecraft.world.item.Item bucket = net.minecraft.core.registries.BuiltInRegistries.ITEM
                .get(ResourceLocation.parse("minecraft:bucket"));
        if (bucket != null) {
            ItemHandlerHelper.insertItemStacked(maid.getAvailableBackpackInv(), new ItemStack(bucket), false);
        }
    }

    /**
     * 早期内部：金苹果/附魔金苹果——【不作为常规食物吃】（已移出 HEAL_FOODS），
     * 像药水一样即时使用：消耗 1 个，给自己施加原版金苹果效果（吸收+再生；
     * 附魔金苹果额外抗性/抗火）。附魔金苹果优先（效果更强）。没有返回 false。
     */
    private boolean useGoldenApple(EntityMaid maid) {
        try {
            // 早期内部六百一十九：同一条冷却门（本树这条路上原先漏了这一步——着火那条路有，
            // 低血这条没有 → "只有金苹果"时会连吃；本树这次补齐，与 forge 树一致）
            if (!goldenAppleReady(maid)) {
                return false;
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：自己背包里没有金苹果 →
            // 先请 女仆框架 从精妙背包/旅行者背包搬一个进来（pull 先扫她自己的背包，有就什么都不做）
            com.maidsmart.tool.MaidExtraContainer.pull(maid, SelfPreservationBehavior::isGoldenAppleStack, 1);
            IItemHandler inv = maid.getAvailableBackpackInv();
            int bestSlot = -1;
            boolean enchanted = false;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, MaidSupportPolicy.Ctx.HEAL)) {
                    continue;
                }
                net.minecraft.world.item.Item item = stack.getItem();
                if (item == net.minecraft.world.item.Items.ENCHANTED_GOLDEN_APPLE) { // enchanted_golden_apple
                    bestSlot = i;
                    enchanted = true;
                    break; // 附魔金苹果效果最强，直接选
                }
                if (item == net.minecraft.world.item.Items.GOLDEN_APPLE && bestSlot < 0) { // golden_apple
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return false;
            }
            inv.extractItem(bestSlot, 1, false);
            applyGoldenAppleEffects(maid, enchanted);
            // 早期内部六百一十九：旧版这里写 potionCds 的"金苹果短 CD（40 tick，可连吃）"，
            // 但没有任何地方读那个键（死写）——改成两条路共用的持久化冷却（= 效果时长）
            markGoldenAppleUsed(maid, enchanted);
            return true;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
            return false;
        }
    }

    /** 施加原版金苹果效果（R1780：附魔金苹果再生回到原版 II 20 秒；addEffect=addEffect） */
    private static void applyGoldenAppleEffects(net.minecraft.world.entity.LivingEntity target, boolean enchanted) {
        try {
            net.minecraft.world.effect.MobEffect absorption = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                    .get(ResourceLocation.parse("minecraft:absorption"));
            net.minecraft.world.effect.MobEffect regen = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                    .get(ResourceLocation.parse("minecraft:regeneration"));
            if (absorption != null) {
                target.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.wrapAsHolder(absorption), 2400, enchanted ? 3 : 0));
            }
            if (regen != null) {
                target.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.wrapAsHolder(regen),
                            AngelRecoveryRules.regenTicks(enchanted),
                            AngelRecoveryRules.regenAmplifier(enchanted)));
            }
            if (enchanted) {
                net.minecraft.world.effect.MobEffect res = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                        .get(ResourceLocation.parse("minecraft:damage_resistance"));
                net.minecraft.world.effect.MobEffect fire = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                        .get(ResourceLocation.parse("minecraft:fire_resistance"));
                if (res != null) {
                    target.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.wrapAsHolder(res), 6000, 0));
                }
                if (fire != null) {
                    target.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.wrapAsHolder(fire), 6000, 0));
                }
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /**
     * 早期内部：喝任意【增益药水】——不再硬编码两种。
     * 扫描背包，饮用/喷溅/滞留药水都算；取药水的实际效果（PotionUtils），
     * 只要含增益效果（再生/迅捷/力量/抗火/隐身/夜视/跳跃/伤害吸收/生命提升）就喝，
     * 自动适配延长版（long_*）/II级（strong_*）；喝掉后按原效果施加 + 返还空瓶。
     * 早期内部g【CD 规则】：返回该药水最长效果时长（tick）作 CD（瞬间效果短 CD）；
     * 没喝到返回 -1。
     */
    private int useBeneficialPotion(EntityMaid maid, MaidSupportPolicy.Ctx ctx) {
        long nowTick = maid.level().getGameTime();
        IItemHandler inv = maid.getAvailableBackpackInv();
        // 早期内部g8：第一遍【只找饮用型】——喷溅/滞留型效果时长只有饮用型的
        // 1/2~1/4，同样一瓶药水吃滞留型纯浪费（旧版按槽位顺序取第一瓶，可能
        // 先吃到滞留型）；没有饮用型才用喷溅/滞留兜底
        int r = this.drinkBeneficialPass(maid, inv, nowTick, true, ctx);
        if (r >= 0) {
            return r;
        }
        return this.drinkBeneficialPass(maid, inv, nowTick, false, ctx);
    }

    /** 喝增益药水的一遍扫描：drinkOnly=true 只认饮用型（PotionItem），false 只认
     *  喷溅/滞留型。同种 CD 门 + 增益判定都在内部；找到即喝，返回 CD（没喝到 -1） */
    private int drinkBeneficialPass(EntityMaid maid, IItemHandler inv, long nowTick, boolean drinkOnly, MaidSupportPolicy.Ctx ctx) {
        for (int i = -2; i < inv.getSlots(); i++) {
            ItemStack stack = potionSlot(maid, inv, i);
            if (stack.isEmpty()) {
                continue;
            }
            Item item = stack.getItem();
            boolean isDrink = item instanceof net.minecraft.world.item.PotionItem;
            boolean isSplash = item instanceof net.minecraft.world.item.SplashPotionItem
                    || item instanceof net.minecraft.world.item.LingeringPotionItem;
            if (drinkOnly ? !isDrink : !isSplash) {
                continue;
            }
            net.minecraft.world.item.alchemy.Potion potion =
                    com.maidsmart.brew.PotionCompat.of(stack);
            if (potion == null) {
                continue;
            }
            // 早期内部g7：同种药水 CD 内跳过（CD = 该药水时长；其他种照喝）
            if (!this.potionReady(potionKey(stack), nowTick)) {
                continue;
            }
            java.util.List<net.minecraft.world.effect.MobEffectInstance> effects = potion.getEffects();
            if (effects == null || effects.isEmpty()) {
                continue;
            }
            // 该药水是否含增益效果（任一效果是增益且非瞬间治疗——治疗走 useHealingPotion）
            boolean beneficial = false;
            for (net.minecraft.world.effect.MobEffectInstance ei : effects) {
                net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect = ei.getEffect();
                if (effect == null) {
                    continue;
                }
                // 瞬间治疗（healing）走 useHealingPotion 精确回血；其余增益效果（再生/迅捷/
                // 力量/隐身/跳跃/伤害吸收/生命提升）这里统一喝（抗火/水肺/夜视是情境药水，
                // 由专项分支按情境喝，见 isSituational）
                net.minecraft.resources.ResourceLocation eid = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getKey(effect.value());
                boolean isHealing = eid != null
                        && ("minecraft:healing".equals(eid.toString())
                        || "minecraft:strong_healing".equals(eid.toString()));
                // 早期内部g8【情境药水不通用喝】：水肺/夜视/抗火/跳跃是"情境药水"
                // （溺水喝水肺、着火喝抗火由 drinkPotionWithEffect/着火分支专项喝；
                // 跳跃只在搭高/跑酷有用），被僵尸打时不该浪费——旧版把一切
                // BENEFICIAL 效果都当增益喝，实测"没溺水被僵尸打却在喝水肺"
                boolean isSituational = eid != null
                        && ("minecraft:water_breathing".equals(eid.toString())
                        || "minecraft:night_vision".equals(eid.toString())
                        || "minecraft:fire_resistance".equals(eid.toString())
                        || "minecraft:jump_boost".equals(eid.toString()));
                // 早期内部d 修复：isInstantenous() 基类恒返回 false（不是 isBeneficial）——
                // 旧判断永远 false → 增益药水全被跳过（"仍不喝再生/迅捷"的根因）。
                // 改用 category 判断：getCategory() == MobEffectCategory.BENEFICIAL
                boolean isBeneficial = effect.value().getCategory() == net.minecraft.world.effect.MobEffectCategory.BENEFICIAL;
                if (isBeneficial && !isHealing && !isSituational) {
                    beneficial = true;
                    break;
                }
            }
                // 早期内部八百一十七：支援物品分类表门禁（女仆自己用；女仆非亡灵 → 通用表）
                if (!MaidSupportPolicy.allowSelf(stack, ctx)) {
                    continue;
                }
            if (!beneficial) {
                continue;
            }
            // 喝掉：从背包取 1 瓶，施加全部效果（原版喝药逻辑），返还空玻璃瓶
            ItemStack shown = stack.copy();
            consumePotion(maid, inv, i);
            this.giveBottle(maid);
            // 【R1253】喝药动作：摆臂 + 副手把这瓶药水举一下（原先只有效果、没有任何动作）
            maid.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                drinkFx(maid, stack);
            com.maidsmart.combat.BombPose.showGated(maid, shown);
            // 早期内部g9：自喝日志（latest.log 搜 "self drink"，排查浪费）
            LOGGER.info("self drink: potion={} hp={}%",
                    potionKey(stack),
                    String.format("%.0f", this.hpRatio(maid) * 100.0f));
            int maxDur = 0;
            for (net.minecraft.world.effect.MobEffectInstance ei : effects) {
                // 延长版/II级自带 duration/amplifier，用拷贝构造器原样施加
                maid.addEffect(new net.minecraft.world.effect.MobEffectInstance(ei));
                maxDur = Math.max(maxDur, ei.getDuration());
            }
            // 早期内部g7【CD = 药水种类】= 最长效果时长（上限 10 分钟防呆）——
            // CD 内同种不再喝，其他种照喝；瞬间效果短 CD
            this.markPotionUsed(potionKey(stack), nowTick, maxDur > 0 ? maxDur : 40);
            return Math.max(40, Math.min(maxDur > 0 ? maxDur : 40, 12000));
        }
        return -1;
    }

    /** 早期内部：头顶愤怒警示粒子（红色气雾，让主人一眼发现她在危险中） */
    private void spawnAlert(EntityMaid maid) {
        if (this.alertCooldown-- > 0) {
            return;
        }
        this.alertCooldown = alertCooldown();
        try {
            net.minecraft.core.particles.SimpleParticleType angry =
                    (net.minecraft.core.particles.SimpleParticleType) net.minecraft.core.registries.BuiltInRegistries.PARTICLE_TYPE
                            .get(ResourceLocation.parse("minecraft:angry_villager"));
            if (angry != null && maid.level() instanceof ServerLevel level) {
                AngelVfx.send(level, angry, maid.getX(), maid.getY() + 2.2, maid.getZ(),
                        4, 0.2, 0.3, 0.2, 0.0);
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SelfPreservationBehavior", ignored);
        }
    }

    /**
     * 早期内部：优先取背包中数量最多的【安全可搭方块】。
     * 旧版限定 8 种白名单（圆石/泥土/石头…）→ 背包没圆石就完全拿不到材料、不搭方块。
     * 现在动态扫描：任何 BlockItem 对应的实心完整方块（非下落/非 TNT/非伤害方块）
     * 都可用于搭高，数量最多的先取（不浪费稀有方块）。
     */
    private Block takeBuildBlock(EntityMaid maid) {
        // 早期内部四百四十三：悬空/坠落中禁搭方块（含重锤跃起）——统一闸口，返回
        // null 让所有搭高/搭路调用点自然放弃本次放置（不消耗方块、不动世界）
        if (com.maidsmart.tool.MaidPlaceGuard.blocked(maid)) {
            return null;
        }
        // 早期内部七：选材统一走 MaidBuildBlockFilter——火把等无碰撞方块、
        // 可替换方块（草/雪片）一律不再入选（旧 isSafeBuildBlock 的本地逻辑
        // 并入工具类，本类保留壳调用）。返回 Block（自保内部用 Block 放置）。
        // 早期内部六百三十九【先判背包，再判精妙背包】：自己背包里没有可用垫脚方块 →
        // 先请 女仆框架 从精妙背包/旅行者背包搬一组进来（pull 先扫她自己的背包，找到就什么都不做）
        com.maidsmart.tool.MaidExtraContainer.pull(maid,
                s -> com.maidsmart.tool.MaidBuildBlockFilter.isUsableBuildStack(s, null, null), -1);
        net.minecraft.world.item.Item item = com.maidsmart.tool.MaidBuildBlockFilter
                .takeBuildBlock(maid.getAvailableBackpackInv(), maid.level(), maid.blockPosition());
        if (item == null) {
            return null;
        }
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item));
    }

    /**
     * 早期内部：该方块能否用于搭高——实心完整碰撞形状、非下落（沙/砾石/铁砧）、
     * 非 TNT、非会伤害女仆的方块（仙人掌/岩浆块/甜浆果/营火）。
     * 早期内部七：此判定已并入公共工具类 MaidBuildBlockFilter（额外补了
     * 【无碰撞形状】与【REPLACEABLE tag】两道闸，火把/花/草/雪片全拦）——
     * 本方法保留委托调用（类内其他引用不改签名）。
     */
    private boolean isSafeBuildBlock(EntityMaid maid, Block block) {
        return com.maidsmart.tool.MaidBuildBlockFilter.isUsableBuildBlock(
                block, maid.level(), maid.blockPosition());
    }
}
