package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 然后在主人的出生点复活。也是 60 秒的 CD。"
 * 机制（对齐 女仆框架 原版死亡→墓碑→取回链路，但免去手动拾取）：
 * 1. 女仆死亡时 女仆框架 会创建墓碑并 post MaidTombstoneEvent——本类监听该事件，
 *    把【女仆完整存档 NBT】（saveWithoutId，与魂符/女仆框架 取回同源）连同主人 UUID、
 *    到期刻、墓碑 UUID 快照进 SavedData 持久化（防重启/区块卸载丢失）；
 * 2. 延迟到期（默认 60 秒）→ 自动让墓碑消失（discard，走 女仆框架 的 remove 钩子同步
 *    清理 MaidWorldData 的墓碑记录）→ 在【主人重生点】复活女仆（床/重生锚，无则
 *    主世界出生点；复用 MasterDeathTeleportHandler 的解析与安全落点）。
 * 复活实现与 女仆框架 的"魂符释放"同构：new 女仆基类(level) → load(nbt) →
 * 设 UUID/血量 → setPos(落点) → level.addFreshEntity。背包/饰品/任务/模型等全部原样恢复。
 * 主人不在线：等待主人上线后再复活（墓碑保留），不丢女仆。
 */
public final class MaidAutoResurrect {

    private static final String DATA_NAME = "maid_smart_auto_resurrect";

    /**
     * 【早期内部七百九十九】#33 未决墓碑清理的等待上限（2 分钟）。区块拉成 FULL 是同步的，
     * 但"从磁盘读出来的实体"要等下一拍的 {@code PersistentEntitySectionManager.tick()}
     * 才灌进可见实体表——正常一两拍就好；给到 2 分钟是兜底（维度正在卸载、IOWorker 卡住
     * 这类极端情况），到点就放弃这一条并在日志里说清楚，不做无限期保载。
     */
    private static final long CLEANUP_TIMEOUT_TICKS = 20L * 120L;

    /**
     * 【早期内部九百二十四】复活连续失败上限（默认 12 次 × 5 秒 ≈ 60 秒）。到点就放弃这条登记、
     * 如实播报——旧版失败后每 5 秒把 {@code dueTick} 推回 {@code now+100}，排班表/HUD 于是永远
     * 显示"复活中·剩 5 秒"、她永远回不来（玩家报的"倒计时结束又刷回 5 秒、反复刷新、永远无法复活"）。
     */
    private static final int MAX_RESURRECT_RETRIES = 12;

    /** 【早期内部七百九十九】墓碑删除结果：删掉了，或确证已不存在 —— 可以继续复活 */
    private static final int TOMBSTONE_GONE = 1;
    /** 【早期内部七百九十九】那格区块的实体还在异步载入（loadingInbox 未抽干）—— 这一拍删不掉，下一拍再试 */
    private static final int TOMBSTONE_LOADING = 0;
    /** 【早期内部七百九十九】登记表里根本没有这条（旧存档没记 id / 已被玩家取走）—— 没有可重试的目标 */
    private static final int TOMBSTONE_NO_TARGET = -1;

    /** 待复活快照 */
    private static final class Pending {
        final CompoundTag maidNbt;
        final UUID ownerId;
        long dueTick;
        UUID tombstoneId;
        /** 【R1281】这次自动复活的总秒数（HUD 进度条的分母）；0 = 未知（黎明模式）。 */
        final long totalSec;
        /** 早期内部四百二十一：显示名——HUD 倒计时按名字列出（旧存档无此字段时回退"女仆"） */
        final String maidName;
        /**
         * 【早期内部七百九十九】首次"墓碑还没删掉、正在等异步实体载入"的 gameTime（0 = 还没开始）。
         * 只用来给这段等待封顶（{@link #CLEANUP_TIMEOUT_TICKS}），不落盘：重启后重头计时，
         * 顶多多载一块碑的区块两分钟，无副作用。
         */
        long cleanupSince;
        /** 【早期内部九百二十四】连续失败计数（不落盘，重启清零）——给"复活一直失败"封顶，见 {@link #MAX_RESURRECT_RETRIES} */
        int retries;

        Pending(CompoundTag maidNbt, UUID ownerId, long dueTick, UUID tombstoneId, String maidName,
                long totalSec) {
            this.maidNbt = maidNbt;
            this.ownerId = ownerId;
            this.dueTick = dueTick;
            this.tombstoneId = tombstoneId;
            this.maidName = maidName == null ? "" : maidName;
            this.totalSec = totalSec;
        }
    }

    /** 【R1281】死亡这一刻的总秒数（HUD 进度条分母）：延迟模式取配置，黎明模式未知给 0。 */
    private static long hudTotalSeconds() {
        int mode = com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_TIMING.get();
        return mode == 0
                ? Math.max(1L, Math.max(1,
                com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_DELAY_SECONDS.get()))
                : 0L;
    }

    private MaidAutoResurrect() {
    }

    // ================== 死亡捕获 ==================

    /** 死亡瞬间快照（MaidDeathEvent 在 die 早期、背包尚未被转移到墓碑之前 post） */
    private static final java.util.Map<UUID, CompoundTag> DEATH_NBT = new ConcurrentHashMap<>();

    @SubscribeEvent
    public static void onMaidDeath(com.github.tartaricacid.touhoulittlemaid.api.event.MaidDeathEvent event) {
        // 早期内部六百九十九：死者的"最后出现位置"登记立刻作废（无条件，不受下方开关影响）
        // ——她下一站是主人重生点，不是原地；留着只会让一键集合对死亡点白挂 15 秒强载票
        // 然后报「没能等到」（正是玩家报的"一键召回显示无法召回"的来源之一）。
        try {
            com.maidsmart.follow.MaidChunkLoadManager.forgetMaid(event.getMaid().getUUID());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
        }
        if (!com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_ENABLE.get()) {
            return;
        }
        EntityMaid maid = event.getMaid();
        try {
            // R1463：枪弹天使走自己的复活链，不参与女仆自动复活/墓碑。
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
                return;
            }
            if (maid.level().isClientSide() || maid.getOwner() == null) {
                return;
            }
            // 早期内部七百一十七【issue #32：主人/玩家经验暴涨（一次 150 级）】。
            // 【根因】女仆框架 的女仆是"永远掉经验"实体：{@code 女仆基类.isAlwaysExperienceDropper()}
            // 恒 true、{@code getBaseExperienceReward()} 返回 {@code getExperience()}——也就是她
            // **累积的全部女仆经验**（挖矿/打怪一路攒下来的，可以很大）。于是她一死，
            // {@code LivingEntity.dropExperience} 就把这一整笔按 2477/球拆成一堆经验球撒在她
            // 倒地的地方。而本类马上又用死亡快照（含 {@code MaidExperience}）把她**原样复活**——
            // 她的经验一点没少，可地上那堆球还在：谁站在旁边谁就白捡一份。 玩家口径正好对上：「每次女仆死了重生之后就会出现一次经验暴涨」「像是和某个数值 成比例」（比例 = 她累积的女仆经验）。 【修法】自动复活开着时（= 我们本来就会把她的经验原样还她），让这一笔**根本不掉**： 原版现成的闸 {@code LivingEntity.skipDropExperience()}（1.21.1 官方名，javap 实证； {@code dropExperience} 的第一句就是 {@code !wasExperienceConsumed()}）。 时机安全：女仆框架 的 {@code 女仆基类.die} 先 post {@code MaidDeathEvent}（本处理器 在这一刻取快照），之后才调 {@code super.die → dropAllDeathLoot → dropExperience} （字节码实证），所以这里置闸一定早于掉落判定。 关掉自动复活时一个字不动（走 女仆框架 原版：掉球、不复活）——不改变既有语义。
            maid.skipDropExperience(); // 这一死不再把她的女仆经验撒成球
            CompoundTag nbt = new CompoundTag();
            maid.saveWithoutId(nbt); // 此时背包/饰品完整
            DEATH_NBT.put(maid.getUUID(), nbt);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
        }
    }

    @SubscribeEvent
    public static void onTombstone(com.github.tartaricacid.touhoulittlemaid.api.event.MaidTombstoneEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_ENABLE.get()) {
            return;
        }
        EntityMaid maid = event.getMaid();
        EntityTombstone tombstone = event.getTombstone();
        try {
            // R1463：枪弹天使走自己的复活链，不参与女仆自动复活/墓碑。
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
                return;
            }
            if (maid.level().isClientSide() || !(maid.level() instanceof ServerLevel level)) {
                return;
            }
            net.minecraft.world.entity.LivingEntity owner = maid.getOwner();
            if (owner == null) {
                return;
            }
            UUID maidId = maid.getUUID();
            CompoundTag nbt = DEATH_NBT.remove(maidId);
            if (nbt == null || nbt.isEmpty()) {
                nbt = new CompoundTag();
                maid.saveWithoutId(nbt);
            }
            long due = computeDueTick(level);
            // 早期内部五百四十六【去掉内置 CD（原"死亡循环断路器"）】：反馈"系统消息写着
            // 再过 60 秒再触发一次复活，但实际一直被卡住、复活不了"。
            // 那个断路器是 早期内部四百一十六 加的硬编码退避（死亡→复活→又死 → 推迟 60 秒，
            // 连续则 120/240/480/600 秒封顶）。它制造的问题比解决的多：
            // ①它的提示语承诺"60 秒后再试"，而退避是翻倍的 —— 玩家看到的就是"卡住"；
            // ②它把"复活点不安全"这个真问题掩盖成了"等一会就好"。
            // 现在直接删掉退避（不再是 CD），改由 resurrect() 侧从根上处理：
            // **重生点不可用就强制落在主人所在位置**（见那里的注释）。
            Pending p = new Pending(nbt, owner.getUUID(), due,
                    tombstone != null ? tombstone.getUUID() : null,
                    com.maidsmart.tool.PromaidLog.nameOf(maid), hudTotalSeconds());
            // 早期内部四百二十六【不再清空墓碑】：旧版把墓碑容器清空（防复制），导致右键墓碑
            // 什么也拿不到、墓碑直接消失——看起来像"点击墓碑复活没了"。现在墓碑物品原样
            // 早期内部四百三十八：右键墓碑【不再立即复活】——按 女仆框架 原版归还物品，同时取消
            // 这次待复活登记（见 cancelPendingOnTombstoneClick）；关闭自动复活时纯原版。
            MinecraftServer server = level.getServer();
            store(server != null ? server.overworld() : level).put(maidId, p);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
        }
    }

    /**
     * 早期内部四百二十六：计算到期时刻（统一 gameTime 口径——旧版登记用 getGameTime、
     * 检查用 getTickCount，老存档里前者远大于后者，now>=due 永不成立 = "自动复活不触发"）。
     * 时机取自配置：0 = 延迟 N 秒；1 = 次日黎明（dayTime%24000==1，照驯养革新宠物床）。
     */
    private static long computeDueTick(ServerLevel level) {
        long nowGame = level.getGameTime();
        int mode = com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_TIMING.get();
        if (mode == 1) {
            long into = ((level.getDayTime() % 24000L) + 24000L) % 24000L;
            long delta = (1L - into + 24000L) % 24000L;
            if (delta <= 0L) {
                delta = 24000L;
            }
            return nowGame + delta;
        }
        return nowGame + Math.max(1,
                com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_DELAY_SECONDS.get()) * 20L;
    }

    // ================== 到期复活 ==================

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (!com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_ENABLE.get()) {
            // 早期内部四百二十六：关掉 = 纯 女仆框架 原版——丢弃待复活表（墓碑物品仍在，
            // 玩家右键仍是原版"归还物品"），避免"关掉后又打开"对已取回的墓碑重复复活。
            MinecraftServer s0 = ServerLifecycleHooks.getCurrentServer();
            if (s0 != null) {
                AutoResurrectStore d0 = store(s0.overworld());
                if (d0 != null && !d0.isEmpty()) {
                    d0.clear();
                }
            }
            // 早期内部五百四十六：断路器已移除（见 onTombstone 的注释）——关掉再打开时
            // 不再有任何退避状态需要清理。
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        ServerLevel overworld = server.overworld();
        AutoResurrectStore data = store(overworld);
        if (data == null || data.isEmpty()) {
            return;
        }
        // 早期内部四百二十六：now 改用【世界游戏时间】——与登记 due 同源
        long now = overworld != null ? overworld.getGameTime() : server.getTickCount();
        List<UUID> dueIds = new ArrayList<>();
        for (java.util.Map.Entry<UUID, Pending> e : data.entries()) {
            if (now >= e.getValue().dueTick) {
                dueIds.add(e.getKey());
            }
        }
        if (dueIds.isEmpty()) {
            return;
        }
        for (UUID maidId : dueIds) {
            Pending p = data.get(maidId);
            if (p == null) {
                continue;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(p.ownerId);
            if (owner == null) {
                continue; // 主人不在线——墓碑保留，等她回来再复活
            }
            try {
                // 【早期内部七百九十九·#33 根因】先删墓碑再复活，而删除可能"这一拍删不掉"——
                // 墓碑所在区块的实体是**异步**从磁盘读出来的（见 discardTombstoneViaRegistry
                // 的注释），getChunk 回来的当拍 getEntity 必然为空。这时要**继续等**，
                // 不能当成删成功直接往下走：旧版根本不看删除结果，一复活就把待复活登记摘掉，
                // 下一拍再也不会来删——墓碑连同全套物品永久留下
                // （玩家下界那十几块碑就是这么攒出来的）。
                int tomb = removeTombstone(server, p);
                if (tomb == TOMBSTONE_LOADING) {
                    // 还没删掉（区块实体在异步载入）→ 先不复活，下一拍重试。等多久封顶由
                    // CLEANUP_TIMEOUT_TICKS 决定，超时就放弃等待、照常复活（宁可留一块碑，
                    // 也不能为了删碑把她一直吊着不复活）。
                    if (p.cleanupSince == 0L) {
                        p.cleanupSince = now;
                    }
                    if (now - p.cleanupSince < CLEANUP_TIMEOUT_TICKS) {
                        p.dueTick = now + 10L; // 半秒后重试（那时 loadingInbox 早该抽干了）
                        continue; // 静默重试（每 10 tick 一次，不刷日志）
                    }
                    com.maidsmart.tool.PromaidLog.log("自动复活",
                            p.maidName + " 的墓碑等待异步载入超时（已等 "
                                    + (CLEANUP_TIMEOUT_TICKS / 20L)
                                    + " 秒）→ 放弃本次等待，照常复活；那块墓碑可能残留在原地");
                }
                // 复用原 UUID——记忆/灵魂目录按 UUID 索引，换 UUID 会丢记忆
                if (resurrect(server, owner, p, maidId)) {
                    p.retries = 0;
                    data.remove(maidId);
                } else if (++p.retries >= MAX_RESURRECT_RETRIES) {
                    // 早期内部九百二十四：连续失败到上限 → 别再无限重排（旧版每 5 秒把 dueTick 推回
                    // now+100 → 永远"剩 5 秒"、永远回不来）。早期内部九百二十五 补齐了真根因（同 UUID 被
                    // 占着）与清尸路径，走到这里的只剩极端情形（占位者所在区块还没加载出来），
                    // 于是放弃这条登记、如实播报，并把玩家真正能做的事说清楚。
                    com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                            + " 自动复活连续失败 " + p.retries + " 次（她的 UUID 一直被占着、又定位不到占位者）→ 放弃本次自动复活");
                    try {
                        owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                "\u00a7c\u2726 \u00a7f你的女仆 \u00a7b" + p.maidName
                                        + "\u00a7f 自动复活多次失败，已放弃本次复活（她的 UUID 一直被占用）。"
                                        + "\u00a77重进存档后再让她死一次通常就正常了。"), false);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                    }
                    data.remove(maidId);
                } else {
                    // 复活失败：推迟 5 秒重试，不丢快照（到 MAX_RESURRECT_RETRIES 次即放弃，见上）
                    com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                            + " 复活尝试失败（第 " + p.retries + " 次）→ 5 秒后重试");
                    p.dueTick = now + 100L;
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                if (++p.retries >= MAX_RESURRECT_RETRIES) {
                    com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                            + " 复活抛异常 " + p.retries + " 次 → 放弃本次自动复活（她的 UUID 一直被占用）");
                    data.remove(maidId);
                } else {
                    p.dueTick = now + 100L;
                }
            }
        }
    }

    /**
     * 删除墓碑实体（所有维度找同名 UUID）——先扫全维度已加载实体表，都没有再回退到
     * 女仆框架 登记表定位（见 {@link #discardTombstoneViaRegistry}）。
     * <p>早期内部七百五十【墓碑"躲过一次清除"的根因修复】——
     * 「墓碑所在区块没有加载所以躲掉了一次清除吧」。旧版只在**已加载的实体表**里找墓碑
     * （{@code lvl.getEntity(uuid)}）。而 {@code PersistentEntitySectionManager} 反编译实证：
     * 区块没加载时实体根本不在实体表里，{@code getEntity} 恒返回 null —— 于是「她在别的 世界死亡 → 玩家也离开/死在别处 → 墓碑那块区块没加载 → 自动复活照常触发」这一串走 下来，<b>墓碑一次都没被删掉</b>：它连同【全套背包物品 + 胶片】留在原地（玩家看到的 症状），而且本类复活时又从死亡快照恢复了**同一套背包** ⇒ 一份物品两处存在。 <p>【修法】找不到墓碑时，去 女仆框架 自己的墓碑登记表（{@code MaidWorldData}，女仆框架 在 {@code addTombstones} 里连【维度 + 坐标】一起记着）查它的位置，把那格区块 **同步加载**出来再删——与复活侧"先把重生点区块载到 FULL 再放人"同一个口径。 删除走实体自己的 {@code discard}，女仆框架 的 remove 钩子会顺手清登记表，不留脏记录。 @return {@link #TOMBSTONE_GONE}（删了/确证不在，可继续复活）、 {@link #TOMBSTONE_LOADING}（还删不掉——区块实体在异步载入，调用方应推迟复活）、 {@link #TOMBSTONE_NO_TARGET}（登记表里没这条，没有可重试的目标）。 调用方于是照常复活并摘掉登记，墓碑从此无人过问。
     */
    private static int removeTombstone(MinecraftServer server, Pending p) {
        if (p.tombstoneId == null) {
            return TOMBSTONE_NO_TARGET; // 没记墓碑 id（旧存档）——没有要删的东西
        }
        for (ServerLevel lvl : server.getAllLevels()) {
            net.minecraft.world.entity.Entity e = lvl.getEntity(p.tombstoneId);
            if (e instanceof EntityTombstone ts) {
                ts.discard(); // → 女仆框架 remove 钩子清 MaidWorldData
                return TOMBSTONE_GONE;
            }
        }
        // 全维度实体表都没有 → 大概率是"墓碑所在区块没加载"。按 女仆框架 登记表定位并加载。
        int viaRegistry = discardTombstoneViaRegistry(server, p);
        if (viaRegistry == TOMBSTONE_NO_TARGET) {
            com.maidsmart.tool.PromaidLog.log("自动复活",
                    "墓碑既不在实体表、也不在 TLM 登记表里（可能已被玩家取走/世界损坏）——本次跳过删除");
        }
        return viaRegistry;
    }

    /**
     * 按 女仆框架 的墓碑登记表（{@code MaidWorldData.getTombstones(ownerId)}）找到这块墓碑的
     * 【维度 + 坐标】，同步加载那格区块后把它删掉。
     * <p>【早期内部七百九十九：更正 早期内部七百六十三·点1 的一段错误推断】旧注释断言「33 级 ticket
     * 让该格实体当场 TRACKED，所以 {@code getChunk} 之后同 tick 就能取到，顺延没有意义」——
     * 这个结论是**错的**，也是 #33 一直修不掉的根因。真实链路（字节码实证）：
     * <ul> <li>{@code getChunkFutureMainThread} 在 {@code load=true} 时按 {@code ChunkLevel.byStatus(FULL)} = 33 加 ticket，阻塞到**区块** FULL——这只保证 区块本体就绪；</li> <li>实体是**另一条异步链**：区块可见性转非 HIDDEN 时 {@code PersistentEntitySectionManager.updateChunkStatus} → {@code ensureChunkQueuedForLoad} → {@code requestChunkLoad} 向 {@code IOWorker} 要那格实体，结果进 {@code loadingInbox}（一个 {@code Queue}）；</li> <li>{@code loadingInbox} **只在** {@code PersistentEntitySectionManager.tick()} 里的 {@code processPendingLoads()} 被抽干，而该方法由 {@code ServerLevel.tick} 调用， <b>不在 {@code getChunk} 的调用栈上</b>；{@code areEntitiesLoaded(long)} 读的 {@code chunkLoadStatuses} 也只有 {@code processPendingLoads} 会写成 LOADED；</li> <li>所以「这句 getChunk 之后同 tick 的 {@code getEntity}」**必然为空**，与"她还在不在" 毫无关系。旧版把这个空读成"她真的不在了"，把登记表唯一那条指针删了——墓碑从此 无人过问（反馈日志原文「墓碑登记表有记录但实体已不存在 → 已清掉这条登记」）。</li> </ul> <p>【现在的口径】区分两种"取不到"：{@code areEntitiesLoaded} 为 false = 还在异步载入， 返回 false 让调用方**推迟复活、下一拍再删**（保留登记表指针）；为 true 才敢断定 她真的不在了，这时才清脏登记。 <p>仍然正确的是：唯一能让它"存在却够不到"的另一种情形是<b>维度串对不上</b> （下面那条显式日志）——那不是时序问题，重试也救不了，所以只把话说清楚。 @return true = 已删掉 / 确证不存在（该格实体已载入）；false = 这拍还没载入完，可重试
     */
    private static int discardTombstoneViaRegistry(MinecraftServer server, Pending p) {
        try {
            ServerLevel any = server.overworld();
            com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData data =
                    com.github.tartaricacid.touhoulittlemaid.world.data.MaidWorldData.get(any);
            java.util.List<com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo> list =
                    data == null ? null : data.getTombstones(p.ownerId);
            if (list == null || list.isEmpty()) {
                return TOMBSTONE_NO_TARGET;
            }
            com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo hit = null;
            for (com.github.tartaricacid.touhoulittlemaid.world.data.MaidInfo info : list) {
                if (p.tombstoneId.equals(info.getEntityId())) {
                    hit = info;
                    break;
                }
            }
            if (hit == null) {
                return TOMBSTONE_NO_TARGET;
            }
            net.minecraft.core.BlockPos pos = hit.getChunkPos();
            boolean matchedLevel = false;
            for (ServerLevel lvl : server.getAllLevels()) {
                if (!lvl.dimension().location().toString().equals(hit.getDimension())) {
                    continue;
                }
                matchedLevel = true;
                // 同步加载它那一格区块（required 语义）——她死亡后区块早卸载了，
                // 不加载出来 getEntity 永远找不到它。
                // 【早期内部七百九十九·根因修正】旧版这段注释断言"33 级 ticket 让该格实体
                // 当场 TRACKED，同 tick 就能取到"——**这是错的**。字节码实证：
                // ①{@code ChunkLevel.byStatus(FULL)=33} 的 ticket 只保证**区块**到达 FULL，
                //   并把该格标成非 HIDDEN（{@code updateChunkStatus} → {@code ensureChunkQueuedForLoad}
                //   → 向磁盘发起实体读取，进 {@code loadingInbox} 队列）；
                // ②而 {@code loadingInbox} 只在 {@code PersistentEntitySectionManager.tick()} 里被抽干（{@code processPendingLoads}），该方法由 {@code ServerLevel.tick} 调用——**不在** {@code getChunk} 的调用栈上； ③{@code areEntitiesLoaded(long)} 读的 {@code chunkLoadStatuses} 也只有 {@code processPendingLoads} 会写成 LOADED。 所以这句 getChunk 之后**同 tick** {@code getEntity} 必然为空——旧版却把 这个"空"当成"她真的不在了"，反手把登记表里**唯一那条指针**删掉 （list.removeIf + setDirty）。指针一丢，下一轮连找都无从找起，墓碑就 永久留在原地（连同全套背包+胶片）——正是反馈 #33 的日志原文 「墓碑登记表有记录但实体已不存在 → 已清掉这条登记」。
                lvl.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
                net.minecraft.world.entity.Entity e = lvl.getEntity(p.tombstoneId);
                if (e instanceof EntityTombstone ts) {
                    ts.discard(); // → 女仆框架 remove 钩子清 MaidWorldData
                    com.maidsmart.tool.PromaidLog.log("自动复活",
                            "墓碑所在区块原未加载，已按登记表（" + hit.getDimension() + " "
                                    + pos.getX() + "," + pos.getY() + "," + pos.getZ()
                                    + "）同步载入后删除");
                    return TOMBSTONE_GONE;
                }
                // 取不到——只有两种情况，必须先分清是"还没读出来"还是"真的不在了"。
                // 【早期内部七百九十九】判据用 areEntitiesLoaded：它等价于"这格的磁盘实体
                // 已经灌进实体表"（见上）。为 false = 还在 loadingInbox 里排着队，
                // **绝不能**动登记表——留到下一拍再试。为 true 才敢断定她真的不在了，
                // 这时才清掉那条脏登记（保留原有自洁语义）。
                if (!lvl.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(
                        pos.getX() >> 4, pos.getZ() >> 4))) {
                    return TOMBSTONE_LOADING;
                }
                // 区块载进来了、实体也读出来了，她还是不在 → 真的不在了，清掉这条脏登记，
                // 免得排班表里留一个幽灵墓碑
                try {
                    list.removeIf(i -> p.tombstoneId.equals(i.getEntityId()));
                    data.setDirty();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                }
                com.maidsmart.tool.PromaidLog.log("自动复活",
                        "墓碑登记表有记录但实体已不存在（该格实体已确证载入）→ 已清掉这条登记（"
                                + hit.getDimension() + "）");
                return TOMBSTONE_GONE;
            }
            if (!matchedLevel) {
                // 【早期内部七百六十三·点1】登记表那条记的维度在本服务器上没有对应维度 —— 这时
                // 我们连区块都不会去加载，墓碑自然永远删不掉。旧版会把它并进"既不在实体表、
                // 也不在登记表里"那句日志，指向错误的方向；这里单独点名，便于一眼定位
                // （女仆框架 换过维度 id / 世界被删过 / 存档来自另一套模组配置）。
                com.maidsmart.tool.PromaidLog.log("自动复活",
                        "墓碑登记表记的维度（" + hit.getDimension() + "）在本服务器上没有对应维度"
                                + "→ 无法定位那格区块，这块墓碑不会被删除；坐标 "
                                + pos.getX() + "," + pos.getY() + "," + pos.getZ());
                return TOMBSTONE_NO_TARGET; // 维度不存在 = 没有可重试的目标
            }
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", t); // 【早期内部七百六十三·点1】把这条也点出来：加载/读取过程中真的抛了异常（区块读不出来、
            // 维度正在卸载等）时旧版是彻底静默的 —— 与"维度串对不上"同属"存在却够不到"的少数
            // 情形，值得留一行。本方法每次复活只走一次，不会刷屏。
            com.maidsmart.tool.PromaidLog.log("自动复活", "按登记表删除墓碑时出错：" + t);
        }
        return TOMBSTONE_NO_TARGET;
    }

    private static boolean resurrect(MinecraftServer server, ServerPlayer owner, Pending p, UUID maidId) {
        // 重生点解析（复用死亡传送的口径：床/重生锚校验）
        ServerLevel dest = server.getLevel(owner.getRespawnDimension());
        net.minecraft.core.BlockPos respawn = owner.getRespawnPosition();
        boolean respawnUsable = dest != null && respawn != null
                && com.maidsmart.protect.MasterDeathTeleportHandler.isRespawnPointValid(dest, respawn);
        double[] safe;
        boolean forced;
        if (respawnUsable) {
            // 早期内部六百九十九【先把重生点区块同步加载到 FULL，再算落点、再放人】：
            // PersistentEntitySectionManager 反编译实证——往【未加载区块】addFreshEntity
            // 的实体不在实体表里（区块可见性默认 HIDDEN，不可达就不 startTracking），
            // 要等区块异步载完才"现身"；而 5 秒持票对账可能在载完之前扫不到她、把
            // ensureTicketNow 刚挂的票撤掉 → 区块放弃加载 → 她【永远】不进实体表：
            // 排班表不显示她、getEntity 找不到她、一键集合召不回（
            // respawnLanding 的落点计算从此也看得到真实地形。
            dest.getChunk(respawn.getX() >> 4, respawn.getZ() >> 4);
            // 早期内部【复活原地摔死根因修复】：落点改用原版等效站位——床/重生锚走
            // findStandUpPosition（与玩家复活站的那一格完全一致），而不是自己柱状扫描。
            // 旧版的 findSafeLanding 高度上下界取反（getHeight 当成最低建筑高度），
            // 扫描循环全空 → 兜底返回 y≈386 的天空 → 女仆一放出来就自由落体摔死。
            safe = com.maidsmart.protect.MasterDeathTeleportHandler.respawnLanding(dest, respawn);
            forced = false;
        } else {
            // ── 早期内部五百四十六【重生点不可用 → 强制落在主人所在位置】──
            // 反馈原文："自动复活触发以后发现女仆没有合适的复活点。明面上系统消息写的是
            // 再过 60 秒之后再触发一次复活，但是实际上会被卡住无法复活。"
            // 【旧版为什么是"卡住"】这里原本退回【主世界出生点】。出生点往往是另一个
            // 坐标（甚至另一个维度）的荒郊：女仆落在那儿可能立刻又死，于是 早期内部四百一十六
            // 的"死亡循环断路器"把复活一再推迟（60→120→…→600 秒），玩家看到的就是
            // "说要等 60 秒，然后一直不来"。
            // 【现在的口径】重生点不可用（床被拆 / 重生锚没电 / 维度不允许 / 从没设过 /spawnpoint）→ 直接落在【主人当前所在位置】，**强制生效、不看地块** （主人在高空、岩浆边、水底也照落）。理由：主人站的地方 = 玩家自己站的 地方，是这颗星球上最不会让她"一放出来又死一次"的落点；这也是"复活到她 该在的人身边"这个功能的本意。 主人在线的判定由调用方保证（主人不在线时整条复活都会跳过、墓碑保留）。
            dest = owner.level() instanceof ServerLevel own ? own : server.overworld();
            if (dest == null) {
                return false;
            }
            safe = new double[]{owner.getX(), owner.getY(), owner.getZ()};
            forced = true;
        }
        EntityMaid maid = new EntityMaid(dest);
        // 早期内部：死亡快照先清洗再 load——存档里带着"坠落中"的状态（FallDistance/
        // 下坠速度），不清就会"落地前先扣一次摔落伤害"；同时清死亡计时/受击计时，
        // 保证她以干净状态出现（原版复活等价）。
        com.maidsmart.protect.MasterDeathTeleportHandler.sanitizeDeathState(p.maidNbt);
        maid.load(p.maidNbt);
        maid.setUUID(maidId); // 复用原 UUID——记忆/灵魂目录按 UUID 索引
        // 早期内部九百二十五：先把【她死亡时的坐标】记下来（load 出来的 NBT 就带着它，下一句 setPos 会盖掉）
        // ——一具"死了却没被原版清掉"的死体就停在那个位置，查重/清尸要用它（见 findMaidAnywhere）。
        double deathX = maid.getX();
        double deathY = maid.getY();
        double deathZ = maid.getZ();
        maid.setPos(safe[0], safe[1], safe[2]);
        float max = Math.max(1.0f, maid.getMaxHealth());
        float ratio = (float) (double) com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_HEALTH_RATIO.get();
        maid.setHealth(Math.max(1.0f, max * ratio));
        maid.setAirSupply(20);
        maid.setTicksFrozen(0);
        com.maidsmart.protect.MasterDeathTeleportHandler.cleanseAfterRevive(maid);
        // R1825：空袭状态被击杀后，死亡快照带着滑翔/悬空姿势；新造出来的这只必须
        // 在放回世界前先复位姿势与滑翔标志，否则她复活后原地悬空、永远落不下来。
        com.maidsmart.protect.MasterDeathTeleportHandler.resetFlightPoseAfterRevive(maid);
        // 早期内部九百二十五【真根因：一具「卡住的死体」占着她的 UUID】。复活走的是 addFreshEntity，只要那个
        // UUID 还挂在这一维度的实体登记表里就必然失败，并打一行「UUID of added entity already exists」
        // （PersistentEntitySectionManager.addEntityUuid 反编译实证）。占位者两种都要处理：①她其实已被别
        // 的路径放回世界 → 别再重复造人、摘登记；②**她死的那一刻所在区块掉出了 entity-ticking（玩家同
        // 一瞬也死了、或走远了都会发生）→ 原版死体清理（LivingEntity.tickDeath → remove）永远跑不到 →
        // 那具尸体就一直占着 UUID**。②正是玩家报的「倒计时结束又刷回 5 秒、反复刷新、永远无法复活」：
        // 旧版每 5 秒重排 dueTick 却从没看过挡住 add 的是谁（九百二十四 只认 isAlive()，尸体不算「活的」）。
        // 现在两种都收：活的摘登记；死的当场清掉（discard 同步走 Callback.onRemove → UUID 立刻释放），本拍继续放人。
        EntityMaid blocker = findMaidAnywhere(server, maidId, maid, deathX, deathY, deathZ);
        if (blocker != null) {
            if (!blocker.isAlive()) {
                try {
                    blocker.discard(); // 卡住的死体：清掉，把 UUID 解放出来
                    com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                            + " 有一具死体卡住了她的 UUID（所在区块不 tick，原版清理跑不到）→ 已清掉，本拍继续放人");
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                }
            } else {
                try {
                    float max0 = Math.max(1.0f, blocker.getMaxHealth());
                    float ratio0 = (float) (double) com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_HEALTH_RATIO.get();
                    if (blocker.getHealth() < max0 * ratio0) {
                        blocker.setHealth(Math.max(1.0f, max0 * ratio0));
                    }
                    com.maidsmart.protect.MasterDeathTeleportHandler.cleanseAfterRevive(blocker);
                    // 她已经活着：顺手补一枪"客户端重建"与"脚下补票"——旧口径只治疗不清洗/不补包，
                    // 幽灵状态（服务端有她、客户端没有）就留下来了，玩家一样看不见她。
                    com.maidsmart.command.MaidResyncCommand.scheduleForcedResync(blocker);
                    com.maidsmart.follow.MaidChunkLoadManager.ensureTicketNow(blocker);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                }
                com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                        + " 其实已经在世界里（同 UUID）→ 这条登记是重复的，直接摘掉、不重复造人");
                return true;
            }
        }
        if (!dest.addFreshEntity(maid)) {
            com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                    + " 造人被拒：同 UUID 还挂在这一维度的登记表上，但既不在追踪表、也不在她死亡点附近"
                    + "（多半在没加载的区块里）→ 5 秒后重试");
            return false;
        }
        // 早期内部六百九十七【复活后补包】：复活用的是"同 UUID、新实体 id"，
        // 而法术模组在离场时会让客户端删掉没带锚核的女仆的实体（日志实证见
        // MaidResyncCommand.scheduleForcedResync 的注释）——早期内部五百九十六 又规定"新实体
        // 不补包"，于是没人把她补回来，玩家看到的就是"建模被卡掉、幽灵状态"。
        // 这里登记三枪强制补包，把客户端那只实体重新建出来（数据/属性/装备/饰品全量）。
        com.maidsmart.command.MaidResyncCommand.scheduleForcedResync(maid);
        // 早期内部六百九十八【复活落点立刻补区块票】：她是在**重生点**醒来的，那儿多半不在主人
        // 当前的 tick 范围里；而持票表每 5 秒才重新对账一次——中间这段她落在"没票的区块"里，
        // 服务端不 tick 她、原版也不会把她同步给客户端（就是玩家看到的"复活之后建模被卡掉"）。
        // 这里当场把票挪到她脚下，5 秒的窗口直接抹掉。
        com.maidsmart.follow.MaidChunkLoadManager.ensureTicketNow(maid);
        // 复活提示：女仆自己的话语气泡 + 主人的系统消息（带名字，不怕气泡被错过）
        String name = com.maidsmart.tool.PromaidLog.nameOf(maid);
        maid.getChatBubbleManager().addTextChatBubble("主人，我回来啦！让你担心了～");
        // 早期内部五百四十六：措辞按实际落点分流——旧版无论落在哪都写"正在主人重生点等你"，
        // 而重生点不可用时她其实是在主人身边（甚至另一个维度），玩家照着提示去找会扑空。
        owner.sendSystemMessage(net.minecraft.network.chat.Component.literal(forced
                ? "\u00a7e\u2726 \u00a7f你的女仆 \u00a7b" + name
                        + "\u00a7f 的重生点不可用（床被拆/重生锚没电/维度不允许），"
                        + "\u00a7e已直接在你所在的位置复活\u00a7f。"
                : "\u00a7e\u2726 \u00a7f你的女仆 \u00a7b" + name
                        + "\u00a7f 已复活，正在主人重生点等你。"));
        com.maidsmart.tool.PromaidLog.log("自动复活", name + (forced
                ? " 的重生点不可用 → 已在主人所在位置强制复活"
                : " 已在主人重生点复活")
                // 早期内部六百九十七：把新实体的网络 id 写进日志——"复活后客户端被拆"那一场
                // 就是靠 "id 6→10260" 这条线串起来的，以后一条 grep 就够。
                + "（新实体 id " + maid.getId() + "）");
        return true;
    }

    private static AutoResurrectStore store(ServerLevel level) {
        if (level == null) {
            return null;
        }
        return AutoResurrectStore.get(level);
    }

    /** 早期内部九百二十五：按 UUID 找那只「占着她 UUID」的女仆——活的、死的、以及不在追踪表里的都要找到。
     *
     * <p>为什么不能只用 {@code getEntity(UUID)}（九百二十四 的口径）：它读的是【可见实体索引】（{@code LevelEntityGetterAdapter.get(UUID) → EntityLookup}），只覆盖「正在被追踪」的实体。实测那局她死在半空、玩家同一刻也死了 → 她那格区块掉出 entity-ticking（只剩 FULL）→ 死体既不再被 tick（原版 tickDeath 清理跑不到）、也不再出现在可见实体索引里，可它**仍然在区块实体表（sectionStorage）里占着那个 UUID** —— 于是复活永远被拒、倒计时永远刷回 5 秒。
     *
     * <p>{@code getEntitiesOfClass(类, AABB)} 走的是 AABB → sectionStorage 这条链（反编译实证），连「区块已加载但没被追踪」的实体也捞得到；尸体不会移动，用她死亡坐标附近一个 128 格的盒子就够，并且把全部维度都扫一遍（防她死在别的维度）。
     */
    private static EntityMaid findMaidAnywhere(MinecraftServer server, UUID id, EntityMaid exclude,
                                               double x, double y, double z) {
        try {
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    x - 128.0, y - 128.0, z - 128.0, x + 128.0, y + 128.0, z + 128.0);
            for (ServerLevel lvl : server.getAllLevels()) {
                net.minecraft.world.entity.Entity direct = lvl.getEntity(id);
                if (direct instanceof EntityMaid m && m != exclude) {
                    return m; // 追踪表里就有（最常见：她已经被别的路径放回世界了）
                }
                for (EntityMaid m : lvl.getEntitiesOfClass(EntityMaid.class, box)) {
                    if (m != exclude && id.equals(m.getUUID())) {
                        return m; // 区块实体表里捞到的（含"已加载但不被追踪"的那具死体）
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
        }
        return null;
    }

    // ================== 早期内部六百九十九：待复活查询接口（排班表/一键召回用） ==================
    //
    //
    // 死亡→复活的 60 秒窗口里她不是实体——排班表查不到、召回找不到、播报只会说
    // "没能等到"。这组只读接口让排班表照常列她（「✚ 复活中」行），
    // 召回/集合的播报从"失败"变成"她什么时候回来"。

    /** 她（按 UUID）是否还在等自动复活 */
    public static boolean isPendingResurrect(UUID maidId) {
        if (maidId == null) {
            return false;
        }
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            AutoResurrectStore data = store(server == null ? null : server.overworld());
            return data != null && data.get(maidId) != null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
            return false;
        }
    }

    /** 某主人的全部待复活女仆 UUID（排班表列「复活中」行、一键集合报数用） */
    public static java.util.List<UUID> pendingIdsOwnedBy(UUID ownerId) {
        java.util.List<UUID> out = new ArrayList<>();
        if (ownerId == null) {
            return out;
        }
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            AutoResurrectStore data = store(server == null ? null : server.overworld());
            if (data == null) {
                return out;
            }
            for (java.util.Map.Entry<UUID, Pending> e : data.entries()) {
                if (ownerId.equals(e.getValue().ownerId)) {
                    out.add(e.getKey());
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
        }
        return out;
    }

    /** 待复活女仆的名字（列表行显示；旧存档无名字时回退「女仆」） */
    public static String pendingName(UUID maidId) {
        if (maidId == null) {
            return "女仆";
        }
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            AutoResurrectStore data = store(server == null ? null : server.overworld());
            Pending p = data == null ? null : data.get(maidId);
            return p == null || p.maidName == null || p.maidName.isEmpty() ? "女仆" : p.maidName;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
            return "女仆";
        }
    }

    /** 距自动复活还剩多少秒（取不到时返回 -1） */
    public static int pendingRemainSeconds(UUID maidId) {
        if (maidId == null) {
            return -1;
        }
        try {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            AutoResurrectStore data = store(server == null ? null : server.overworld());
            Pending p = data == null ? null : data.get(maidId);
            ServerLevel ow = server == null ? null : server.overworld();
            if (p == null || ow == null) {
                return -1;
            }
            return (int) Math.max(0L, (p.dueTick - ow.getGameTime() + 19L) / 20L);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
            return -1;
        }
    }

    // ================== HUD 查询（早期内部四百二十一） ==================

    /**
     * 早期内部四百二十一【冷却可视化】：HUD 用——该主人名下正在等待自动复活的女仆。
     * 返回每项 {女仆显示名, 剩余秒, 总秒}；无待复活返回空表。
     * 倒计时口径与 onServerTick 的到期判定同源（server.getTickCount()）。
     */
    public static java.util.List<String[]> hudReviveEntries(MinecraftServer server, UUID ownerId) {
        java.util.List<String[]> out = new ArrayList<>();
        if (server == null || ownerId == null
                || !com.maidsmart.config.MaidSmartConfig.MISC_COOLDOWN_HUD.get()) {
            return out;
        }
        AutoResurrectStore data = store(server.overworld());
        if (data == null || data.isEmpty()) {
            return out;
        }
        // 早期内部四百二十六：now 用世界游戏时间（与 due 同源）；总秒按当前时机模式给
        ServerLevel ow = server.overworld();
        long now = ow != null ? ow.getGameTime() : server.getTickCount();
        int mode = com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_TIMING.get();
        // 【R1281】分母用登记时记下的那次总时长；老存档没记才回退到当前配置。
        long configTotalSec = mode == 0
                ? Math.max(1L, Math.max(1, com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_DELAY_SECONDS.get()))
                : 0L;
        for (java.util.Map.Entry<UUID, Pending> e : data.entries()) {
            Pending p = e.getValue();
            if (!ownerId.equals(p.ownerId)) {
                continue;
            }
            long totalSec = p.totalSec > 0L ? p.totalSec : configTotalSec;
            long remainTicks = Math.max(0L, p.dueTick - now);
            long remainSec = (remainTicks + 19L) / 20L;
            if (totalSec > 0 && remainSec > totalSec) {
                remainSec = totalSec;
            }
            String name = p.maidName == null || p.maidName.isEmpty() ? "女仆" : p.maidName;
            out.add(new String[]{name, String.valueOf(remainSec), String.valueOf(totalSec)});
        }
        return out;
    }

    // ================== 墓碑右键：原版交互 + 取消自动复活（早期内部四百三十八） ==================

    /**
     * 应当改为：自动复活开始以后右击墓碑仍然跟原版一致，同时取消复活事件」）。
     * 右键墓碑【不再当场复活】——松开手，行为与 女仆框架 原版完全一致（归还墓碑里的物品等），
     * 只是把这块墓碑对应的【待复活登记】移除：玩家既然选择手动处理，就不再自动把她拉
     * 回来，复活冷却因此恢复意义。只有墓碑所属主人本人的主手右键才会取消（防他人误触）；
     * 未登记 / 非主人 → 什么都不做，纯原版。
     */
    public static boolean cancelPendingOnTombstoneClick(MinecraftServer server, ServerPlayer player,
                                                        UUID tombstoneId) {
        if (server == null || player == null || tombstoneId == null
                || !com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_ENABLE.get()) {
            return false;
        }
        AutoResurrectStore data = store(server.overworld());
        if (data == null || data.isEmpty()) {
            return false;
        }
        UUID maidId = null;
        Pending found = null;
        for (java.util.Map.Entry<UUID, Pending> e : data.entries()) {
            Pending p = e.getValue();
            if (tombstoneId.equals(p.tombstoneId) && player.getUUID().equals(p.ownerId)) {
                maidId = e.getKey();
                found = p;
                break;
            }
        }
        if (maidId == null) {
            return false;
        }
        data.remove(maidId);
        String name = found.maidName == null || found.maidName.isEmpty() ? "女仆" : found.maidName;
        com.maidsmart.tool.PromaidLog.log("自动复活",
                name + " 右键墓碑 → 取消本次自动复活（墓碑按原版归还物品）");
        return true;
    }

    // ================== 持久化 ==================

    public static final class AutoResurrectStore extends net.minecraft.world.level.saveddata.SavedData {
        private final ConcurrentHashMap<UUID, Pending> pending = new ConcurrentHashMap<>();

        public AutoResurrectStore() {
        }

        public AutoResurrectStore(CompoundTag tag) {
            net.minecraft.nbt.ListTag list = tag.getList("pending", 10);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag c = list.getCompound(i);
                try {
                    UUID maidId = c.getUUID("maid");
                    CompoundTag nbt = c.getCompound("nbt");
                    UUID ownerId = c.getUUID("owner");
                    long due = c.getLong("due");
                    UUID tomb = c.contains("tomb") ? c.getUUID("tomb") : null;
                    String name = c.contains("name") ? c.getString("name") : "";
                    long total = c.contains("total") ? c.getLong("total") : 0L;
                    if (maidId != null && nbt != null && !nbt.isEmpty() && ownerId != null) {
                        pending.put(maidId, new Pending(nbt, ownerId, due, tomb, name, total));
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                }
            }
        }

        public static AutoResurrectStore get(ServerLevel level) {
            return level.getDataStorage().computeIfAbsent(
                    new net.minecraft.world.level.saveddata.SavedData.Factory<>(
                            AutoResurrectStore::new,
                            (t, registries) -> new AutoResurrectStore(t),
                            net.minecraft.util.datafix.DataFixTypes.SAVED_DATA_RANDOM_SEQUENCES),
                    DATA_NAME);
        }

        public void put(UUID maidId, Pending p) {
            pending.put(maidId, p);
            setDirty();
        }

        public Pending get(UUID maidId) {
            return pending.get(maidId);
        }

        public void remove(UUID maidId) {
            if (pending.remove(maidId) != null) {
                setDirty();
            }
        }

        public boolean isEmpty() {
            return pending.isEmpty();
        }

        /** 早期内部四百二十六：关掉自动复活时丢弃全部待复活快照（墓碑物品仍在，走原版右键取回）。 */
        public void clear() {
            if (!pending.isEmpty()) {
                pending.clear();
                setDirty();
            }
        }

        public java.util.Set<java.util.Map.Entry<UUID, Pending>> entries() {
            return pending.entrySet();
        }

        @Override
        public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
            net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
            for (java.util.Map.Entry<UUID, Pending> e : pending.entrySet()) {
                CompoundTag c = new CompoundTag();
                c.putUUID("maid", e.getKey());
                c.put("nbt", e.getValue().maidNbt);
                c.putUUID("owner", e.getValue().ownerId);
                c.putLong("due", e.getValue().dueTick);
                c.putLong("total", e.getValue().totalSec);
                c.putString("name", e.getValue().maidName);
                if (e.getValue().tombstoneId != null) {
                    c.putUUID("tomb", e.getValue().tombstoneId);
                }
                list.add(c);
            }
            tag.put("pending", list);
            return tag;
        }
    }
}
