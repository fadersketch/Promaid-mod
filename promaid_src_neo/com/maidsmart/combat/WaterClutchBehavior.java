package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * 落地水（早期内部）：女仆的【被动生存技能】——与水桶是否在背包相关。
 * 落地雪（早期内部）：细雪桶版——与水的关键差异是【细雪不流动】：水可以提前放在
 * 稍高的位置自己流淌铺开接人（碰到的任何水都重置摔落），细雪只认实体真正
 * 落进去的那一格。因此雪不照抄水的双格逻辑——只在【落点平面】铺 1×1 雪垫让她
 * 全速落进去（绝不在高处拦她减速——出雪后剩下的路还是自由落体，照样摔），
 * 坠落途中每 tick 把雪垫补到她正下方（防击退/横移漂移错过落点）。
 * 【难度须知】：落地雪天生比落地水难、有小概率失败——细雪不流动、只认实体
 * 真正落进去的那一格，1×1 雪垫无容错，落点预测与实际落点之间只要差出一格
 * （击退、横移、判定与放置同 tick 的竞态、落点格非空气铺不进雪等）就是空摔；
 * 能否接住完全依赖坠落途中逐 tick 的落点追补。这是机制本身的固有上限，不做
 * 进一步优化（玩家徒手铺细雪也有同样的容错问题）。追求稳就给水桶（水会流动
 * 自己铺开，可靠性高一档）。
 * 细雪【下界不蒸发】补上落地水的盲区；两者都有桶时优先用水；细雪接触 7 秒 （140 tick）才开始冻伤，保持时长上限 100 tick（5 秒），在安全线内。 与自保（SelfPreservationBehavior）不同：自保是"进入危险状态"的主动状态机； 落地水不进任何状态、不触发逃跑/搭高，只是在【自由落体即将触地】的瞬间 往脚下放一滩水缓冲，落地后 1 秒（20 tick）自动收回。二者互不干扰—— 自保逃跑/搭高时从高处掉落同样会被落地水接住。 触发条件（全部满足才放水）： - 背包有【水桶】或【细雪桶】（早期内部 落地雪；水桶在下界不作钥匙——水会蒸发）——都没有不触发 - 正在下落（垂直速度 < 0）且未落地（onGround == false） - 坠落高度 ≥ 触发高度（默认 4 格）——只是【最小高度闸】，防小跳/走路误放 - 落在落点帧上：脚下 1~2 格内有地面（与重锤落地帧/空袭同一判据，早期内部八百五十三） - 脚下不是水（已经在水里不需要） 流程：有水桶（触发钥匙，不消耗）→ 在落点帧放水缓冲 → 保持时长（默认 5 tick）后收回（水方块移除， 水桶始终留在背包数量不变——玩家落地水也是"放下一瞬间并收回"）。 注册为 core 行为（优先级 240，低于自保 250）：任何 activity 都运行， 但只在"有水桶 + 坠落"时做动作，其余时间静默返回。
 */
public class WaterClutchBehavior extends Behavior<EntityMaid> {
    /** 早期内部：数值改从配置面板读取（combat 段）——保持时长 / 下探格数 */

    /**
     * 早期内部五百一十二：空袭落地缓冲的冷却（tick）。
     * 2 秒 = 40 tick——用户指定"给它内置一个 2 秒 cd"。只作用于**空袭分支**
     * （`isFlightAirborne`），不碰通用落地水的"收水后再放一次"语义。
     * 详见 {@link #flightClutchCd} 的根因说明。
     */
    private static final long FLIGHT_CLUTCH_CD = 40L;

    /**
     * 2 秒 = 40 tick（开发者口径：「使用落地水之后的两秒内不能搭路」）。
     * 【为什么需要它】落地水与搭路两个行为判据完全独立，而搭路的三条腿
     * （{@code tryAirBridgeStep} / {@code tryDiagStep} / {@code placeStep} / {@code tryDescendStep}）
     * 干的恰恰就是"在她脚边/脚下垫方块"——方块占掉落点，她踩在方块上照常吃摔落伤害
     * → 本次落地水（以及落地雪的雪垫）直接失效。搭路优先级 245 高于落地水 240，
     * 所以必须由搭路侧让路。
     */
    public static final long BRIDGE_GATE_TICKS = 40L;

    /** 搭路闸表：女仆 UUID → 最近一次放缓冲的 gameTime。LRU 上限 {@link #GATE_MAP_CAP}，
     *  防长存档里逐只女仆无限累积（只影响"刚放过缓冲"这一瞬，过期条目留着也无害）。 */
    private static final int GATE_MAP_CAP = 512;
    private static final java.util.Map<java.util.UUID, Long> LAST_CLUTCH =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<java.util.UUID, Long>(64, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                java.util.Map.Entry<java.util.UUID, Long> eldest) {
                            return size() > GATE_MAP_CAP;
                        }
                    });

    /** 记下"刚放过缓冲"（{@link #placeFluid} 里调；水与细雪都记——搭路垫块对两者同样是干扰） */
    public static void markClutch(EntityMaid maid, ServerLevel level) {
        try {
            LAST_CLUTCH.put(maid.getUUID(), level.getGameTime());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("WaterClutchBehavior", ignored);
            // 记账失败不影响落地水本身：最坏只是这一轮的搭路闸没生效
        }
    }

    /** 该女仆是否刚放过缓冲（搭路闸查询）：0 ≤ gameTime − 上次 < window 即真；时钟回退按不拦处理 */
    public static boolean clutchedWithin(EntityMaid maid, long gameTime, long window) {
        try {
            Long t = LAST_CLUTCH.get(maid.getUUID());
            return t != null && gameTime - t >= 0 && gameTime - t < window;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("WaterClutchBehavior", ignored);
            return false;
        }
    }

    /** 已放的缓冲方块（水=落点+所在格 2 处；细雪=落点平面 1×1 雪垫，追踪漂移会补块） */
    private final java.util.ArrayList<BlockPos> placedList = new java.util.ArrayList<>();
    /** 早期内部：本次放的是细雪（true）还是水（false）——收回时按类型移除 */
    private boolean placedSnow = false;
    /** 放水时的游戏 tick（用于 1 秒后收回） */
    private long placedTick = 0;
    /** 早期内部e：本次坠落是否已用过落地水（落地后重置——防止高塔坠落途中反复放水） */
    private boolean clutchedThisFall = false;
    /**
     * 【根因】空袭分支复用了 `clutchedThisFall`，但 `recoverFluid()` 结尾会把它重置为
     * false（那行是为【通用落地水】故意加的——"极高塔坠落时 1 秒水可能提前收，落地前
     * 最后一段若仍达标就再放一次接住"）。空袭里这个重置就变成了无限循环：
     * 保持期一到 → 标志清零 → 下一 tick 条件再次满足 → 又放一次 → 再清零……而
     * **细雪不是实心方块**（实体沉进雪里、`onGround` 一直不成立），于是她"落了地"
     * 仍在触发，雪花不停铺、行为槽一直被占 → **女仆无法起飞**（ 【修法】给空袭分支单独加一个 2 秒冷却（与通用分支解耦，不动它的"收水后再放"语义）： 触发时记 `gameTime + FLIGHT_CLUTCH_CD`，冷却内不再触发。2 秒也足够跨过 "落进雪/水 → onGround 尚未成立"的那几 tick 窗口，循环被彻底切断。
     */
    private long flightClutchCd = 0;
    /** R1461：雪垫刚因「她已落进雪里」而收回，落地前不再重铺——否则会收了又铺、永远落不了地。 */
    private boolean snowRecoveredUntilGround;
    /**
     * 【为什么需要它】水是**流体**，而 `LivingEntity.travel` 的第一个分支就是
     * `isInWater() → travelInWater(...)`——只要她还在水里，滑翔分支整个被顶掉：
     * 烟花推力几乎全被水阻尼吃掉，而且水里 `onGround()` 恒为 false，
     * 空袭"落脚再起飞"的支点判定也进不去。她于是站在自己刚放的水里"看着敌人不动"
     * （）。细雪不是流体、没这一层，
     * 所以过去只有落地水挡飞行。 【怎么用】这类缓冲只负责"接住这一下"：她一旦不再下坠（落进水里/踩到地面， 竖直速度回到 ≥0）就立刻收回——见主循环里的"接住了就收"分支。 通用（高塔坠落）那条路**不置位**，它的保持时长仍由配置 waterHold 决定，语义不变。
     */
    private boolean flightPlaced = false;
    /** 早期内部：上一 tick 的位置（传送突变检测——传送不会重置 fallDistance，
     *  且旧位置的水/本次坠落标志不跟着走；检测到突变立即清状态） */
    private BlockPos lastTickPos = null;

    /**
     * R1403：待回收表。行为实例会随大脑重建 / 女仆卸载 / 跨维度而消失，旧版只把
     * 坐标放在实例里，那一刻之后的收水就永远没人做了——实机表现就是"放下的落地水
     * 有时候不回收"。这里按女仆 UUID 再记一份（维度 + 坐标 + 绝对到期时间），
     * 由 {@link WaterClutchCleaner} 每 20 拍兜底扫一次；到期就按原维度把水/雪换成空气。
     */
    static final class Pending {
        final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim;
        final boolean snow;
        final java.util.List<BlockPos> pos = new java.util.ArrayList<>();
        final long expireAtMs;

        Pending(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dim,
                boolean snow, long expireAtMs) {
            this.dim = dim;
            this.snow = snow;
            this.expireAtMs = expireAtMs;
        }
    }

    private static final java.util.Map<java.util.UUID, Pending> PENDING =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** R1463：这只女仆是否有待回收的水/细雪（诊断与门禁用）。 */
    public static boolean isPending(EntityMaid maid) {
        return maid != null && PENDING.containsKey(maid.getUUID());
    }

    /** 把实例坐标同步进待回收表（放水、补雪垫后都调一次） */
    private static void track(EntityMaid maid, ServerLevel level, boolean snow) {
        PENDING.put(maid.getUUID(), new Pending(level.dimension(), snow,
                System.currentTimeMillis() + 10000L));
    }

    private static void trackPositions(EntityMaid maid, java.util.List<BlockPos> list) {
        Pending p = PENDING.get(maid.getUUID());
        if (p == null) {
            return;
        }
        for (BlockPos b : list) {
            if (!p.pos.contains(b)) {
                p.pos.add(b);
            }
        }
    }

    /** 服务端每 20 拍兜底：到期还没被行为收掉的，按记下的维度直接换成空气 */
    public static void sweep(net.minecraft.server.MinecraftServer server) {
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<java.util.UUID, Pending> e : PENDING.entrySet()) {
            Pending p = e.getValue();
            if (now < p.expireAtMs) {
                continue;
            }
            ServerLevel lvl = server.getLevel(p.dim);
            if (lvl != null) {
                Block fluid = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                        net.minecraft.resources.ResourceLocation.parse(
                                p.snow ? "minecraft:powder_snow" : "minecraft:water"));
                Block air = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                        net.minecraft.resources.ResourceLocation.parse("minecraft:air"));
                if (fluid != null && air != null) {
                    for (BlockPos pos : p.pos) {
                        if (lvl.getBlockState(pos).getBlock() == fluid) {
                            lvl.setBlock(pos, air.defaultBlockState(), 3);
                        }
                    }
                }
            }
            PENDING.remove(e.getKey());
        }
    }

    public WaterClutchBehavior() {
        super(java.util.Collections.emptyMap());
    }

    /** 始终可运行（被动检查）；具体动作由 tick 里的条件决定
     *  早期内部：落地水开关（combat.waterClutch）；早期内部：落地雪开关（combat.snowClutch） */
    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        if (maid == null || maid.isSleeping()) { return false; } // R2056：睡眠中不执行被动技能
        // 早期内部四百六十九：飞行作战不再豁免落地水/雪（用户要求"2 个模式下落地水/雪
        // 恢复照常"）。此前为"水雪浇在女仆与怪物之间干扰作战"而屏蔽；现在收翅猛击命中时
        // 已 resetFallDistance，落地水/雪只在真坠落时触发，正常作战不会误放。
        return com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_CLUTCH.get()
                || com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_CLUTCH.get();
    }

    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long gameTime) {
        if (maid == null || maid.isSleeping()) { return false; } // R2056：睡眠中不执行被动技能
        // TD-10：总开关也在 canStillUse 里问——两个开关都关掉时正在跑的这轮即刻停。
        return com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_CLUTCH.get()
                || com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_CLUTCH.get();
    }

    @Override
    protected void tick(ServerLevel level, EntityMaid maid, long gameTime) {
        if (maid == null || maid.isSleeping()) { return; } // R2056：睡眠中不执行被动技能
        // 早期内部：传送突变检测（必须放在收水检查【之前】）。
        // 自保传送（teleportHome/末影珍珠）/主人死亡传送/召回：MC 传送不重置
        // fallDistance，且旧位置的水（waterPos）和"本次坠落已用过"标志不跟着走——
        // 传送后女仆在新位置坠落时，旧逻辑会因 waterPos!=null / clutchedThisFall
        // 直接不触发 → 新位置高空坠落摔死（"落地水来不及释放"的根因）。
        // 两 tick 间位置突变 >6 格（普通移动/击退/摔落达不到）→ 视为传送：
        // 清旧水 + 允许重新触发 + 摔落距离归零（伤害重新计算）。
        BlockPos now = maid.blockPosition();
        if (this.lastTickPos != null && !this.lastTickPos.equals(now)) {
            int dx = this.lastTickPos.getX() - now.getX();
            int dy = this.lastTickPos.getY() - now.getY();
            int dz = this.lastTickPos.getZ() - now.getZ();
            if (dx * dx + dy * dy + dz * dz > 36.0) {
                this.recoverFluid(level, maid);
                this.clutchedThisFall = false;
                maid.fallDistance = 0.0f;
            }
        }
        this.lastTickPos = now;
        // R1462：重锤请求先消费，不能被上一块雪/水的维护 return 饿死。
        Float maceFall = com.maidsmart.combat.MaidMaceSmashBehavior.consumeForcedClutch(maid);
        if (maceFall != null && !this.placedList.isEmpty()) {
            this.recoverFluid(level, maid);
        }

        // 早期内部b：落地 → 立即重置"本次坠落已用过"（放在收水检查【之前】）。
        // 旧顺序：落地后的收水等待期（1 秒）内被 return 拦截，重置不执行——
        // 反馈"落地后几秒内放回原处再打下"测试第二次不触发的一部分原因。
        // 提前后：落地瞬间标志即清零，收水期一过（或落地即不再坠落）随时可再触发。
        if (maid.onGround()) {
            this.clutchedThisFall = false;
            this.snowRecoveredUntilGround = false;
        }
        // R1461：行为实例被大脑重建后 placedList 为空，但静态 PENDING 还记得上一块雪。
        // 她若正卡在那块雪里，这里按待回收表立刻收掉，不必等 10 秒兜底。
        Pending pending = PENDING.get(maid.getUUID());
        if (this.placedList.isEmpty() && !maid.onGround() && maceFall == null
                && pending != null && pending.snow) {
            BlockPos feet = maid.blockPosition();
            if (pending.pos.contains(feet) || pending.pos.contains(feet.below())) {
                this.placedSnow = true;
                this.recoverFluid(level, maid);
                maid.resetFallDistance();
                this.snowRecoveredUntilGround = true;
                this.clutchedThisFall = true;
                this.flightClutchCd = gameTime + FLIGHT_CLUTCH_CD;
                return;
            }
        }



        // 1. 缓冲维护期（早期内部 落地雪特有）：还在坠落且尚未进雪 → 每 tick 把雪垫
        //    补到她【当前预测落点】正下方。细雪不流动：被击退/横移漂移后落点会
        //    离开旧雪垫，不跟着补就是空摔。已进雪（脚下是细雪）/已落地/是水（会
        //    流动自己铺开）→ 不维护。补了新块则重置保持计时（防垫子刚铺就被收）。
        if (!this.placedList.isEmpty()) {
            // R1460：已经落进雪垫 → 立刻收掉。细雪不是实心方块，留着会让她 onGround 一直
            // 为 false，重锤跃起/落地判定与风暴链路全被卡住（实机就是「被雪卡住」）。
            if (this.placedSnow && this.touchingPlacedSnow(level, maid)) {
                this.recoverFluid(level, maid);
                maid.resetFallDistance();
                // R1461：刚收回的这块雪就是她落不下来的原因；落地前不许再铺，
                // 否则"收雪 → 下一拍又铺 → 再收"会无限循环，重锤永远起不了跳。
                this.snowRecoveredUntilGround = true;
                this.clutchedThisFall = true;
                this.flightClutchCd = gameTime + FLIGHT_CLUTCH_CD;
                return;
            }
            if (this.placedSnow
                    && !maid.onGround()
                    && maid.getDeltaMovement().y < 0
                    && !this.touchingPlacedSnow(level, maid)) {
                BlockPos land = this.findLandingPos(level, maid, true);
                if (land != null && this.ensureSnowPad(level, land)) {
                    this.placedTick = level.getGameTime();
                    trackPositions(maid, this.placedList);
                }
            }
            // 早期内部五百二十五【落地水阻拦飞行】：空袭/重锤落地帧放的**水**只负责
            // "接住这一下"——她一旦不再下坠（竖直速度回到 ≥0：要么落进水里被水阻尼停住、
            // 要么踩到地面）就**立刻**收回。详见 {@link #flightPlaced} 的根因说明。
            // 细雪不走这一支（它不是流体，不挡滑翔分支）；通用（高塔坠落）也不走（保持时长
            // 仍由配置 waterHold 决定，那是"极高塔补一次"语义的既有行为）。
            if (this.flightPlaced && !this.placedSnow
                    && maid.getDeltaMovement().y >= 0.0) {
                this.recoverFluid(level, maid);
                return;
            }
            // R1480：还在下坠就续期——雪垫/水刚铺 5 tick 就到期收回，她落到一半
            // 垫子没了会直接摔死。只有不再下坠（悬停/已接住/已落地）才让保持时长走完。
            if (!maid.onGround() && maid.getDeltaMovement().y < 0.0) {
                this.placedTick = level.getGameTime();
            }
            // 收回：HOLD_TICKS 到 → 移除全部缓冲方块（水或细雪，桶始终不消耗）；
            // 早期内部：保持时长水/雪各自独立（细雪上限 100 tick = 5 秒 < 冻伤线 140 tick——安全）
            int hold = this.placedSnow
                    ? com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_HOLD.get()
                    : com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_HOLD.get();
            if (gameTime - this.placedTick >= hold) {
                this.recoverFluid(level, maid);
            }
            return; // 缓冲等待期间不重新触发
        }
        // 早期内部（1.21.1 重锤）/ 早期内部四百四十二【重锤专属落地水】：
        // - 跃起全过程（isLeaping）：通用落地水/雪【完全让位】——提前放水会清零
        //   fallDistance，重锤下落加成全部丢失；旧版 suppressFallClutch 的"目标在
        //   范围内才抑制"半吊子状态已废弃。
        // - 落地帧（重锤行为结算完猛击后置位的 FORCED_CLUTCH）：在落点【强制】放
        //   一格水（有水桶）/细雪（只有细雪桶），不看 fallDistance 阈值与 suppress。
        //   此时猛击加成已算完，放水只负责让她落地不摔伤。
        // 消费必须无条件调用（否则开关全关时请求残留）。 `MaidMaceSmashBehavior.isAirborne`（= 跃起 **或** 空袭）当作一个整体， 于是空袭被当成"重锤跃起中"直接 return —— 空袭落地永远没有落地水/雪 （
        boolean maceLeap = com.maidsmart.combat.MaidMaceSmashBehavior.isLeaping(maid);
        boolean maceLanding = maceFall != null;
        // 注意顺序：maceLanding 必须【先于】maceLeap 判——重锤落地帧那一 tick 里
        // 行为已把自身从 LEAPING 摘掉、同时置位 FORCED_CLUTCH，两个标志会同时为真。
        if (maceLanding) {
            float maceFallDist = maceFall;
            boolean forcedWater = com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_CLUTCH.get()
                    && !this.isNether(level)
                    && this.hasItem(maid, "minecraft:water_bucket");
            boolean forcedSnow = !forcedWater
                    && com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_CLUTCH.get()
                    && this.hasItem(maid, "minecraft:powder_snow_bucket");
            if (forcedWater || forcedSnow) {
                if (forcedSnow && this.snowRecoveredUntilGround) {
                    return; // R1461：刚落进雪垫并收回，落地前不再铺
                }
                BlockPos maceLand = this.findLandingPos(level, maid, forcedSnow);
                // R1460：只在真摔的时候垫。普通风弹起跳只有 1.7 格落差，落地帧不再
                // 往脚下铺雪/水——旧版无条件强放，表现就是「高度很低也随地放桶」。
                double forcedMin = forcedSnow
                        ? (double) com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_FALL_DISTANCE.get()
                        : (double) com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_FALL_DISTANCE.get();
                // 早期内部五百二十五：这一帧也吃与空袭同一个内置 CD（用户要求"跟落地雪一样"）。
                // 重锤落地帧本来由 FORCED_CLUTCH"一次性消费"保证不重复，但跃起 → 落地 →
                // 立刻再跃起的连击（重锤每 3 秒一发、落地水保持 5 tick）会让水**连着放**，
                // 而她每次都要从水里重新起飞。加一道 2 秒闸门与空袭分支同口径。
                if (maceLand != null && maceFallDist >= (float) forcedMin
                        && gameTime >= this.flightClutchCd) {
                    this.clutchedThisFall = true;
                    this.flightClutchCd = gameTime + FLIGHT_CLUTCH_CD;
                    com.mojang.logging.LogUtils.getLogger().info(
                            "mace clutch trigger: maid={} snow={} fallDist={} land={}",
                            maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                            forcedSnow, String.format("%.1f", maceFallDist), maceLand);
                    this.placeFluid(level, maid, maceLand, forcedSnow, true);
                }
            }
            return;
        }
        if (maceLeap) {
            return; // 跃起中：一律不放，保住 fallDistance → 猛击加成
        }
        // 早期内部四百九十四【空袭落地缓冲——与重锤同款的"特殊落地水"】：
        // 空袭（近战空袭/远程空袭）常态是十几格高空盘旋与收翅俯冲，落地水/雪必须
        // 一直能接住，否则就是十几点伤害甚至摔死。这里照搬重锤落地帧的语义，但
        // 【落点帧由本行为自己判】——空袭没有"一次性跃起结束"这样的事件，改成看
        // "未落地 + 正在下坠 + 脚下 1~2 格内是地面"，即重锤 `isNearGround` 的同款判据。
        // 不看 fallDistance 阈值：滑翔把它钳在 ~1.0，按阈值判永远不触发（这也是旧版
        // 空袭接不住的原因之一）。
        if (com.maidsmart.combat.MaidFlightKit.isFlightAirborne(maid)) {
            if (!maid.onGround()
                    && maid.getDeltaMovement().y < 0
                    && !this.clutchedThisFall
                    && gameTime >= this.flightClutchCd) {
                boolean flightWater = com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_CLUTCH.get()
                        && !this.isNether(level)
                        && this.hasItem(maid, "minecraft:water_bucket");
                boolean flightSnow = !flightWater
                        && com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_CLUTCH.get()
                        && this.hasItem(maid, "minecraft:powder_snow_bucket");
                if (flightWater || flightSnow) {
                    if (flightSnow && this.snowRecoveredUntilGround) {
                        return; // R1461：刚落进雪垫并收回，落地前不再铺
                    }
                    BlockPos airLand = this.findLandingPos(level, maid, flightSnow);
                    // R1460：旧版这里只问「脚下 1~2 格有地」→ 离地一两格就放，正是
                    // 「高度很低也随地放桶」。改成按落点算真实落差，够触发高度才垫。
                    double flightMin = flightSnow
                            ? (double) com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_FALL_DISTANCE.get()
                            : (double) com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_FALL_DISTANCE.get();
                    double drop = airLand == null ? 0.0D
                            : maid.getY() - airLand.getY();
                    if (airLand != null && drop >= flightMin) {
                        this.clutchedThisFall = true;
                        this.flightClutchCd = gameTime + FLIGHT_CLUTCH_CD;
                        com.mojang.logging.LogUtils.getLogger().info(
                                "flight clutch trigger: maid={} snow={} fallDist={} land={}",
                                maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                                flightSnow, String.format("%.1f", maid.fallDistance), airLand);
                        this.placeFluid(level, maid, airLand, flightSnow, true);
                    }
                }
            }
            return; // 空袭期间不放通用落地水（保住 fallDistance）
        }
        // 2. 通用触发判定（早期内部八百五十三：与重锤落地帧/空袭同款落点帧）。
        //    旧版只看 `fallDistance >= 触发高度` + "下探窗口内有地面"：快落时单 tick
        //    位移超过那个窗口，地面要么还在窗口外、要么这一 tick 已经触地（fallDistance
        //    被原版清零），窗口一次都采不到 → 全程不放水（"触发不灵敏"的根因）。现在
        //    时机改问落点帧（未落地 + 正在下坠 + 脚下 1~2 格内有地面）——触地那一 tick
        //    必然成立；落差阈值降级成【最小坠落高度闸】（防小跳/走路误放）。
        //    早期内部：水桶只在非下界作钥匙；细雪桶任何维度都可；两者都有时优先水。
        boolean waterKey = com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_CLUTCH.get()
                && !this.isNether(level)
                && this.hasItem(maid, "minecraft:water_bucket");
        boolean snowKey = com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_CLUTCH.get()
                && this.hasItem(maid, "minecraft:powder_snow_bucket");
        if (!waterKey && !snowKey) {
            return;
        }
        boolean useSnow = snowKey && !waterKey; // 两者都有桶时优先用水（与下方 placeFluid 同口径）
        if (useSnow && this.snowRecoveredUntilGround) {
            return; // R1461：刚落进雪垫并收回，落地前不再铺
        }
        double minFall = useSnow
                ? (double) com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_FALL_DISTANCE.get()
                : (double) com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_FALL_DISTANCE.get();
        if (maid.fallDistance < (float) minFall // 最小坠落高度闸（不足 = 小跳/走路，不误放）
                || maid.onGround() // 已落地
                || maid.getDeltaMovement().y >= 0.0 // 不再下坠
                // 【R1286】不再等"脚下 1~2 格"（那时水/雪常常晚一拍，落地那 tick 已经结算掉血）。
                // 改成只要 findLandingPos 能在下探范围内找到落点就提前放，让水/雪先就位。
                || this.clutchedThisFall // 本次坠落已放过
                || gameTime < this.flightClutchCd) { // 2 秒闸（与空袭/重锤同一道）
            return;
        }
        BlockPos land = this.findLandingPos(level, maid, useSnow);
        if (land == null) {
            return;
        }
        this.clutchedThisFall = true;
        this.flightClutchCd = gameTime + FLIGHT_CLUTCH_CD;
        // 触发日志（早期内部十三加的定位手段）：放桶/放水各一条，latest.log 搜 "clutch"。
        com.mojang.logging.LogUtils.getLogger().info(
                "clutch trigger: maid={} snow={} fallDist={} hasWater={} hasSnow={} land={}",
                maid.getDisplayName() != null ? maid.getDisplayName().getString() : maid.getUUID(),
                useSnow,
                String.format("%.1f", maid.fallDistance),
                waterKey, snowKey, land);
        this.placeFluid(level, maid, land, !waterKey); // 有水钥匙用水；只有细雪钥匙 → 落地雪
    }

    /** 身上是否有指定物品（水桶/细雪桶通用——落地雪复用；含双手与额外容器） */
    private boolean hasItem(EntityMaid maid, String itemId) {
        Item item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse(itemId));
        if (item == null) {
            return false;
        }
        return com.maidsmart.tool.MaidExtraContainer.any(maid,
                s -> !s.isEmpty() && s.getItem() == item);
    }

    /** 下界判断（NETHER = the_nether——照 SelfPreservationBehavior 的实证写法，勿用 OVERWORLD） */
    private static boolean isNether(ServerLevel level) {
        return level.dimension() == net.minecraft.world.level.Level.NETHER;
    }

    /**
     * 脚下 1~2 格内有非空气方块 = 贴近地面。判据与
     * `MaidFlightCombatBehavior.isNearGround` / `MaidMaceSmashBehavior.isNearGround` 一致
     * （那两处是 private，这里照抄同一口径）。空袭落地缓冲用它代替 fallDistance 阈值：
     * 滑翔把 fallDistance 钳在 ~1.0，按阈值判永远不触发。
     */
    private boolean isNearGround(ServerLevel level, EntityMaid maid) {
        BlockPos p = maid.blockPosition();
        for (int i = 0; i <= 1; i++) {
            if (!level.getBlockState(p.below(i)).isAir()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 找"即将落地"的放水格：从脚下向下扫 LANDING_SCAN 格，
     * 第一个实心方块的上方格就是落地点（若该格是空气则返回）。
     * 早期内部g：加距离窗口——落水点必须在脚下 2~7 格之间（太近 <2 格来不及放水；
     * 太远 >7 格水先收回）。脚下已经是水 → 返回 null（在水里不需要落地水）。
     * 高速坠落瞬间）时第一个实心块是地面本身，其上方格是地面表面（实心）
     * → 永远 null → 不触发 → 摔死。d=1 时上方格即女仆脚格（空气）→ 能触发。 早期内部：下探格数水/雪各自独立（snow=true 用雪的下探格数，否则用水的）。
     */
    private BlockPos findLandingPos(ServerLevel level, EntityMaid maid, boolean snow) {
        Block waterBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("minecraft:water"));
        // R1460：雪的下探格数默认 2 时永远看不到 4 格落差之外的落点，导致「要么太晚
        // 贴地才放、要么根本不放」。落差闸改由触发高度负责，下探至少给到 5 格。
        int scan = snow
                ? Math.max(5, com.maidsmart.config.MaidSmartConfig.COMBAT_SNOW_LANDING_SCAN.get())
                : com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_LANDING_SCAN.get();
        BlockPos feet = maid.blockPosition();
        for (int d = 1; d <= Math.min(scan, 7); d++) {
            BlockPos check = feet.offset(0, -d, 0);
            BlockState state = level.getBlockState(check);
            if (state.isAir()) {
                continue; // 空气，继续向下
            }
            // 已在水/细雪里：不需要缓冲（落进去本身就会重置摔落距离）
            if (waterBlock != null && state.getBlock() == waterBlock) {
                return null;
            }
            Block snowBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                    net.minecraft.resources.ResourceLocation.parse("minecraft:powder_snow"));
            if (snowBlock != null && state.getBlock() == snowBlock) {
                return null;
            }
            // 遇到实心方块：它上方一格就是落水点（需是空气；d=1 时该格即女仆脚格）
            BlockPos above = check.offset(0, 1, 0);
            if (level.getBlockState(above).isAir()) {
                return above;
            }
            return null;
        }
        return null;
    }

    /**
     * 放缓冲（早期内部：水/雪分开处理——细雪不流动，不能照抄水的逻辑）。
     * - 水：早期内部h 双格——落点 + 女仆所在格（水会流动铺开，提前放稍高处也接得住；
     *   双格兜底速度太快穿过第一格的情况）。
     * - 细雪：只在【落点平面】铺 1×1 雪垫（早期内部一百四十五：3×3 → 1×1，
     *   落点格为空气才铺）——她全速落进雪垫里重置摔落距离。绝不在高处放雪拦她：
     *   细雪把她减速，出雪后剩下的路又是自由落体，摔落距离照样累积 → 反而摔死。 落点精度靠 1×1 精准（无容差）+ 坠落途中逐 tick 追补。 桶只是【触发钥匙】——不真正消耗、不变化背包；收回时直接移除方块。
     */
    private void placeFluid(ServerLevel level, EntityMaid maid, BlockPos pos, boolean snow) {
        this.placeFluid(level, maid, pos, snow, false);
    }

    /**
     * @param flightSource true = 空袭/重锤落地帧放的（这类缓冲"接住就收"，见 {@link #flightPlaced}）；
     *                     false = 通用高塔坠落放的（保持时长按配置 waterHold）
     */
    private void placeFluid(ServerLevel level, EntityMaid maid, BlockPos pos, boolean snow,
                            boolean flightSource) {
        this.flightPlaced = flightSource;
        track(maid, level, snow);
        if (snow) {
            this.placedSnow = true;
            this.ensureSnowPad(level, pos);
            maid.getChatBubbleManager().addTextChatBubble("落地雪！");
        } else {
            this.placedSnow = false;
            Block waterBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                    net.minecraft.resources.ResourceLocation.parse("minecraft:water"));
            if (waterBlock == null) {
                return;
            }
            // 第一格：落点
            level.setBlock(pos, waterBlock.defaultBlockState(), 3);
            this.placedList.add(pos.immutable());
            // 第二格：女仆所在格（若与落点不同且是空气才放——避免覆盖地面）
            BlockPos feetPos = maid.blockPosition();
            // 【R1286】提前 6 格放水时不要在她脚下再放一格——那会在半空里拉出一根水柱；
            // 只在已经贴近落点（≤2 格）时补这一格，兜住"速度太快穿过第一格"。
            if (!feetPos.equals(pos) && level.getBlockState(feetPos).isAir()
                    && maid.getY() - pos.getY() <= 2.0D) {
                level.setBlock(feetPos, waterBlock.defaultBlockState(), 3);
                this.placedList.add(feetPos.immutable());
            }
            maid.getChatBubbleManager().addTextChatBubble("落地水！");
        }
        this.placedTick = level.getGameTime();
        trackPositions(maid, this.placedList);
        // 早期内部八百五十七：记"刚放过缓冲"——搭路在 BRIDGE_GATE_TICKS 内不动作（见类的闸表说明）
        markClutch(maid, level);
    }

    /**
     * 落点平面 1×1 雪垫（早期内部一百四十五：3×3 → 1×1，只铺落点中心一格，
     * 需求）。幂等：本轮已铺过则返回 false——坠落途中的追补调用在中心格已铺
     * 时不再重置保持计时。返回是否真的铺了新块（铺了则调用方重置保持计时）。
     * 注意：落点格本身不是空气（地面凸起/花草上沿等）时这格铺不进雪——1×1 下
     * 无容错，本次坠落就是空摔（比 3×3 更容易失败，是机制固有代价，见类头
     * 【难度须知】；能接住完全靠坠落途中逐 tick 的落点追补）。
     */
    private boolean ensureSnowPad(ServerLevel level, BlockPos center) {
        Block snowBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("minecraft:powder_snow"));
        if (snowBlock == null) {
            return false;
        }
        if (!level.getBlockState(center).isAir()) {
            return false; // 落点格非空气铺不进雪
        }
        if (this.placedList.contains(center)) {
            return false; // 这一轮已铺过
        }
        level.setBlock(center, snowBlock.defaultBlockState(), 3);
        this.placedList.add(center.immutable());
        return true;
    }

    /** 女仆是否已在细雪里（所在格或脚下格是细雪——进了雪就不用再追补雪垫） */
    private boolean touchingPlacedSnow(ServerLevel level, EntityMaid maid) {
        Block snowBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("minecraft:powder_snow"));
        if (snowBlock == null) {
            return true; // 取不到方块按"已在雪"处理（不追补）
        }
        BlockPos feet = maid.blockPosition();
        return level.getBlockState(feet).getBlock() == snowBlock
                || level.getBlockState(feet.offset(0, -1, 0)).getBlock() == snowBlock;
    }

    /** 收回：按本次类型移除全部缓冲方块（水的双格/细雪的 1×1 雪垫；桶不消耗，无需还原） */
    private void recoverFluid(ServerLevel level, EntityMaid maid) {
        // R1403：实例列表 + 静态待回收表取并集——大脑重建后新实例没有坐标，但表里有；
        // 坐标按放水时记下的维度查（跨维度后 maid 当前维度已经不是那一维了）。
        Pending pending = PENDING.remove(maid.getUUID());
        java.util.List<BlockPos> all = new java.util.ArrayList<>(this.placedList);
        ServerLevel cur = level;
        if (pending != null) {
            for (BlockPos b : pending.pos) {
                if (!all.contains(b)) {
                    all.add(b);
                }
            }
            ServerLevel viaKey = level.getServer().getLevel(pending.dim);
            if (viaKey != null) {
                cur = viaKey;
            }
        }
        boolean snow = this.placedSnow || (pending != null && pending.snow);
        Block fluidBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse(snow ? "minecraft:powder_snow" : "minecraft:water"));
        Block airBlock = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("minecraft:air"));
        for (BlockPos p : all) {
            BlockState state = cur.getBlockState(p);
            if (fluidBlock != null && airBlock != null && state.getBlock() == fluidBlock) {
                // 移除缓冲方块：换成空气（与 sweep 同一注册表取值路径；中途被玩家
                // 替换成别方块的格子不动）
                cur.setBlock(p, airBlock.defaultBlockState(), 3);
            }
        }
        this.placedList.clear();
        // 早期内部e：收水后允许再放一次——极高塔坠落时 1 秒水可能提前收，
        // 落地前最后一段若速度仍达标则再放一次接住
        this.clutchedThisFall = false;
    }

    /**
     * 早期内部十六（审查 P1-3）：行为停止兜底回收。旧版没有 doStop——20 tick
     * 保持期内女仆被魂符收回/死亡/任务切换导致行为停止时，placedList 连同 brain
     * 一起丢弃 → 缓冲水（= 无限水）/细雪永久留在世界里。doStop 时把还没到期的
     * 缓冲方块立即收回（与正常到期同路径）。
     */
    @Override
    protected void stop(ServerLevel level, EntityMaid maid, long gameTime) {
        if (!this.placedList.isEmpty()) {
            this.recoverFluid(level, maid);
        }
        super.stop(level, maid, gameTime);
    }
}
