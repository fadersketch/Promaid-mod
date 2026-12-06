package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.item.EntityTombstone;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 然后在主人的出生点复活。也是 60 秒的 CD。"
 * 机制（对齐 女仆框架 原版死亡→墓碑→取回链路，但免去手动拾取）：
 * 1. 女仆死亡时（女仆框架 的 女仆基类.die 会 post MaidDeathEvent，随后 dropEquipment
 *    创建墓碑并 post MaidTombstoneEvent）——本类监听 MaidTombstoneEvent 抓住墓碑，
 *    把【女仆完整存档 NBT】（m_20240_ saveWithoutId，与魂符/女仆框架 取回同源）快照进
 *    SavedData 持久化（防重启/区块卸载丢失）；
 * 2. 延迟到期（默认 60 秒）→ 自动让【墓碑消失】（discard，走 女仆框架 的 remove 钩子
 *    同步清理 MaidWorldData 的墓碑记录）→ 在【主人重生点】复活女仆
 *    （床/重生锚，无则主世界出生点；复用 MasterDeathTeleportHandler 的解析与安全落点）。
 * 复活实现与 女仆框架 的"魂符释放"完全同构：新建 女仆基类(level) → load(nbt) →
 * 设 UUID/血量 → moveTo 落点 → level.addFreshEntity。这样背包/饰品/任务/模型/
 * 记忆等全部原样回来（NBT 就是她死亡瞬间的完整存档）。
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

    /** 待复活快照：女仆 UUID → 死亡时的完整 NBT + 主人 UUID + 到期游戏刻 + 墓碑 UUID */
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

    /**
     * R1516：枪弹天使的死亡快照不能进女仆复活链。
     * <p>旧版把这种快照 {@code new 女仆基类 + load} 出来，得到一只同名普通女仆——
     * flashfur 击杀后「天使变成普通女仆、还弹复活提示」就是这条路径。快照里带
     * {@code AngelPhase}（{@code EntityBulletAngel#saveAdditional}）或实体 id，两个都认。
     */
    private static boolean angelSnapshot(CompoundTag nbt) {
        return nbt != null && (nbt.m_128441_("AngelPhase")
                || "maid_smart:bullet_angel".equals(nbt.m_128461_("id")));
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
            com.maidsmart.follow.MaidChunkLoadManager.forgetMaid(event.getMaid().m_20148_());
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
            if (maid.m_9236_().f_46443_ || maid.m_269323_() == null) {
                return; // 客户端 / 无主女仆
            }
            // 早期内部七百一十七【issue #32：主人/玩家经验暴涨（一次 150 级）】。
            // 【根因】女仆框架 的女仆是"永远掉经验"实体：{@code 女仆基类.isAlwaysExperienceDropper()}
            // 恒 true、{@code getBaseExperienceReward()} 返回 {@code getExperience()}——也就是她
            // **累积的全部女仆经验**（挖矿/打怪一路攒下来的，可以很大）。于是她一死，
            // {@code LivingEntity.dropExperience} 就把这一整笔按 2477/球拆成一堆经验球撒在她
            // 倒地的地方。而本类马上又用死亡快照（含 {@code MaidExperience}）把她**原样复活**——
            // 她的经验一点没少，可地上那堆球还在：谁站在旁边谁就白捡一份。 玩家口径正好对上：「每次女仆死了重生之后就会出现一次经验暴涨」「像是和某个数值 成比例」（比例 = 她累积的女仆经验）。 【修法】自动复活开着时（= 我们本来就会把她的经验原样还她），让这一笔**根本不掉**： 原版现成的闸 {@code LivingEntity.skipDropExperience()}（1.20.1 SRG {@code m_217045_}， javap 实证；{@code dropExperience} 的第一句就是 {@code !wasExperienceConsumed()}）。 时机安全：女仆框架 的 {@code 女仆基类.die} 先 post {@code MaidDeathEvent}（本处理器 在这一刻取快照），之后才调 {@code super.die → dropAllDeathLoot → dropExperience} （字节码实证），所以这里置闸一定早于掉落判定。 关掉自动复活时一个字不动（走 女仆框架 原版：掉球、不复活）——不改变既有语义。
            maid.m_217045_(); // skipDropExperience：这一死不再把她的女仆经验撒成球
            CompoundTag nbt = new CompoundTag();
            maid.m_20240_(nbt); // saveWithoutId：此时背包/饰品完整
            // R1516：天使快照不留在死亡缓存里（后面的墓碑事件也不该再登记）
            if (!angelSnapshot(nbt)) {
                DEATH_NBT.put(maid.m_20148_(), nbt);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
        }
    }

    /** 女仆框架 创建墓碑后触发（女仆基类.dropEquipment 内 post，此时背包已搬进墓碑）——
     *  取死亡瞬间的快照 + 墓碑引用，排入待复活表 */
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
            if (maid.m_9236_().f_46443_ || !(maid.m_9236_() instanceof ServerLevel level)) {
                return;
            }
            net.minecraft.world.entity.LivingEntity owner = maid.m_269323_();
            if (owner == null) {
                return; // 无主女仆不自动复活（无重生点可去）
            }
            UUID maidId = maid.m_20148_();
            // 优先用死亡瞬间快照（背包完整）；缺失则退回当前存档
            CompoundTag nbt = DEATH_NBT.remove(maidId);
            if (nbt == null || nbt.m_128456_()) {
                nbt = new CompoundTag();
                maid.m_20240_(nbt);
            }
            // R1516：天使快照即使挂在女仆身上也不登记（防旧档/外模复制品）
            if (angelSnapshot(nbt)) {
                com.maidsmart.tool.PromaidLog.log("自动复活",
                        com.maidsmart.tool.PromaidLog.nameOf(maid) + " 的死亡快照属于枪弹天使 → 不登记女仆复活");
                return;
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
            Pending p = new Pending(nbt, owner.m_20148_(), due,
                    tombstone != null ? tombstone.m_20148_() : null,
                    com.maidsmart.tool.PromaidLog.nameOf(maid), hudTotalSeconds());
            // 早期内部四百二十六【不再清空墓碑】：旧版把墓碑容器清空（防复制），导致右键墓碑
            // 什么也拿不到、墓碑直接消失——看起来像"点击墓碑复活没了"。现在墓碑物品原样
            // 早期内部四百三十八：右键墓碑【不再立即复活】——按 女仆框架 原版归还物品，同时取消
            // 这次待复活登记（见 cancelPendingOnTombstoneClick）；关闭自动复活时纯原版。
            // 统一写主世界表（跨维度共享；读取端也只读主世界表）
            MinecraftServer server = level.m_7654_();
            ServerLevel overworld = server != null ? server.m_129880_(Level.f_46428_) : level;
            store(overworld).put(maidId, p);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
        }
    }

    /**
     * 早期内部四百二十六：计算到期时刻（统一 gameTime 口径——旧版登记用 getGameTime、
     * 检查用 getTickCount，老存档里前者远大于后者，now>=due 永不成立 = "自动复活不触发"）。
     * 时机取自配置：0 = 延迟 N 秒；1 = 次日黎明（dayTime%24000==1，照驯养革新宠物床）。
     */
    private static long computeDueTick(ServerLevel level) {
        long nowGame = level.m_46467_();
        int mode = com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_TIMING.get();
        if (mode == 1) {
            long into = ((level.m_8044_() % 24000L) + 24000L) % 24000L; // 当前白天时间
            long delta = (1L - into + 24000L) % 24000L;                  // 距下一个"黎明(时刻1)"
            if (delta <= 0L) {
                delta = 24000L; // 正好死在黎明这一 tick → 顺延到第二天
            }
            return nowGame + delta;
        }
        return nowGame + Math.max(1,
                com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_DELAY_SECONDS.get()) * 20L;
    }

    // ================== 到期复活 ==================

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (!com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_ENABLE.get()) {
            // 早期内部四百二十六：关掉 = 纯 女仆框架 原版——丢弃待复活表（墓碑物品仍在，
            // 玩家右键仍是原版"归还物品"），避免"关掉后又打开"对已被取回的墓碑重复复活。
            MinecraftServer s0 = ServerLifecycleHooks.getCurrentServer();
            if (s0 != null) {
                AutoResurrectStore d0 = store(s0.m_129880_(Level.f_46428_));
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
        // 待复活表跨维度共享（存在主世界 SavedData）
        ServerLevel overworld = server.m_129880_(Level.f_46428_);
        AutoResurrectStore data = store(overworld);
        if (data == null || data.isEmpty()) {
            return;
        }
        // 早期内部四百二十六：now 改用【世界游戏时间】——与登记 due 同源（旧版用 tickCount，
        // 老存档 gameTime 远大于 tickCount，now>=due 永不成立）
        long now = overworld != null ? overworld.m_46467_() : server.m_129921_();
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
            // R1516：老版本存下来的天使快照——当场摘掉，别再造一只普通女仆出来
            if (angelSnapshot(p.maidNbt)) {
                com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                        + " 的待复活快照属于枪弹天使 → 摘掉这条登记（不复活成普通女仆）");
                data.remove(maidId);
                continue;
            }
            ServerPlayer owner = server.m_6846_().m_11259_(p.ownerId);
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
                        owner.m_5661_(net.minecraft.network.chat.Component.m_237113_(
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
     * @return {@link #TOMBSTONE_GONE}（删了/确证不在，可继续复活）、
     *         {@link #TOMBSTONE_LOADING}（还删不掉——区块实体在异步载入，调用方应推迟复活）、
     *         {@link #TOMBSTONE_NO_TARGET}（登记表里没这条，没有可重试的目标）。
     *         调用方于是照常复活并摘掉登记，墓碑从此无人过问。
     */
    private static int removeTombstone(MinecraftServer server, Pending p) {
        if (p.tombstoneId == null) {
            return TOMBSTONE_NO_TARGET; // 没记墓碑 id（旧存档）——没有要删的东西
        }
        for (ServerLevel lvl : server.m_129785_()) {
            net.minecraft.world.entity.Entity e = lvl.m_8791_(p.tombstoneId);
            if (e instanceof EntityTombstone ts) {
                ts.m_146870_(); // discard → 女仆框架 remove 钩子清 MaidWorldData
                return TOMBSTONE_GONE;
            }
        }
        // ★ 早期内部七百五十【墓碑所在区块没加载 → getEntity 永远找不到它】——
        //   旧版只扫已加载实体表，于是「她在别的世界死亡、玩家也走了、墓碑那块区块没加载」
        //   这一串走下来墓碑从没被删（连同全套物品+胶片留着，且复活又恢复了同一套背包）。
        //   这里退回 女仆框架 自己的登记表（记着维度+坐标）定位、同步载入后删。
        int viaRegistry = discardTombstoneViaRegistry(server, p);
        if (viaRegistry == TOMBSTONE_NO_TARGET) {
            com.maidsmart.tool.PromaidLog.log("自动复活",
                    "墓碑既不在实体表、也不在 TLM 登记表里（可能已被玩家取走/世界损坏）——本次跳过删除");
        }
        return viaRegistry;
    }

    /**
     * 按 女仆框架 墓碑登记表定位并删除（同 1.21.1 版口径；两树同一条 早期内部七百五十）。
     * 。
     * <p>【早期内部七百九十九：更正 早期内部七百六十三·点1 的一段错误推断】旧注释断言「33 级 ticket
     * 让该格实体当场 TRACKED，所以 {@code m_6325_} 之后同 tick 就能取到，顺延没有意义」——
     * 这个结论是**错的**，也是 #33 一直修不掉的根因。真实链路（字节码实证）：
     * <ul> <li>{@code getChunkFutureMainThread} 在 {@code load=true} 时按 {@code ChunkLevel.byStatus(FULL)} = 33 加 ticket，阻塞到**区块** FULL——这只保证 区块本体就绪；</li> <li>实体是**另一条异步链**：区块可见性转非 HIDDEN 时 {@code PersistentEntitySectionManager.updateChunkStatus} → {@code ensureChunkQueuedForLoad} → {@code requestChunkLoad} 向 {@code IOWorker} 要那格实体，结果进 {@code loadingInbox}（一个 {@code Queue}）；</li> <li>{@code loadingInbox} **只在** {@code PersistentEntitySectionManager.tick()} 里的 {@code processPendingLoads()} 被抽干，该方法由 {@code ServerLevel.tick} 调用， <b>不在 {@code m_6325_} 的调用栈上</b>；{@code m_143319_(long)}（areEntitiesLoaded） 读的 {@code chunkLoadStatuses} 也只有 {@code processPendingLoads} 会写成 LOADED；</li> <li>所以「这句 m_6325_ 之后同 tick 的 {@code m_8791_}」**必然为空**，与"她还在不在" 毫无关系。旧版把这个空读成"她真的不在了"，把登记表唯一那条指针删了——墓碑从此 无人过问（反馈日志原文「墓碑登记表有记录但实体已不存在 → 已清掉这条登记」）。</li> </ul> <p>【现在的口径】区分两种"取不到"：{@code m_143319_} 为 false = 还在异步载入， 返回 {@link #TOMBSTONE_LOADING} 让调用方**推迟复活、下一拍再删**（保留登记表指针）； 为 true 才敢断定她真的不在了，这时才清脏登记。 @return {@link #TOMBSTONE_GONE} / {@link #TOMBSTONE_LOADING} / {@link #TOMBSTONE_NO_TARGET}
     */
    private static int discardTombstoneViaRegistry(MinecraftServer server, Pending p) {
        try {
            ServerLevel any = server.m_129880_(Level.f_46428_);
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
            for (ServerLevel lvl : server.m_129785_()) {
                if (!lvl.m_46472_().m_135782_().toString().equals(hit.getDimension())) {
                    continue;
                }
                matchedLevel = true;
                lvl.m_6325_(pos.m_123341_() >> 4, pos.m_123343_() >> 4); // 同步载入那格区块
                net.minecraft.world.entity.Entity e = lvl.m_8791_(p.tombstoneId);
                if (e instanceof EntityTombstone ts) {
                    ts.m_146870_();
                    com.maidsmart.tool.PromaidLog.log("自动复活",
                            "墓碑所在区块原未加载，已按登记表（" + hit.getDimension() + " "
                                    + pos.m_123341_() + "," + pos.m_123342_() + "," + pos.m_123343_()
                                    + "）同步载入后删除");
                    return TOMBSTONE_GONE;
                }
                // 【早期内部七百九十九】取不到 ≠ 她真的不在了：区块本体虽已 FULL，但这格的
                // 磁盘实体还在 loadingInbox 里排队（见方法头注释）。m_143319_(long) 为 false
                // = 还没灌进实体表 → 绝不能动登记表，留到下一拍再试；为 true 才敢断定
                // 她真的不在了，这时才清那条脏登记。
                if (!lvl.m_143319_(net.minecraft.world.level.ChunkPos.m_45589_(
                        pos.m_123341_() >> 4, pos.m_123343_() >> 4))) {
                    return TOMBSTONE_LOADING;
                }
                // 区块载进来了、实体也读出来了，她还是不在 → 真的不在了，清掉脏登记
                try {
                    list.removeIf(i -> p.tombstoneId.equals(i.getEntityId()));
                    data.m_77762_();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                }
                com.maidsmart.tool.PromaidLog.log("自动复活",
                        "墓碑登记表有记录但实体已不存在（该格实体已确证载入）→ 已清掉这条登记（"
                                + hit.getDimension() + "）");
                return TOMBSTONE_GONE;
            }
            if (!matchedLevel) {
                // 【早期内部七百六十三·点1】登记表那条记的维度在本服务器上没有对应维度 —— 这时连
                // 区块都不会去加载，墓碑自然永远删不掉。旧版会把它并进"既不在实体表、也不在
                // 登记表里"那句日志，指向错误的方向；这里单独点名，便于一眼定位。
                com.maidsmart.tool.PromaidLog.log("自动复活",
                        "墓碑登记表记的维度（" + hit.getDimension() + "）在本服务器上没有对应维度"
                                + "→ 无法定位那格区块，这块墓碑不会被删除；坐标 "
                                + pos.m_123341_() + "," + pos.m_123342_() + "," + pos.m_123343_());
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

    /** 在主人重生点复活女仆（与 女仆框架 魂符释放同构：new + load + 落点 + addFreshEntity） */
    private static boolean resurrect(MinecraftServer server, ServerPlayer owner, Pending p, UUID maidId) {
        // R1516：天使快照一律不复活（兜底，正常路径已在调用前摘掉）
        if (angelSnapshot(p.maidNbt)) {
            com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                    + " 是枪弹天使的快照 → 不按女仆复活");
            return false;
        }
        // 重生点解析（复用死亡传送的口径：床/重生锚校验）
        ServerLevel dest = server.m_129880_(owner.m_8963_());
        net.minecraft.core.BlockPos respawn = owner.m_8961_();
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
            dest.m_6325_(respawn.m_123341_() >> 4, respawn.m_123343_() >> 4);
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
            dest = owner.m_9236_() instanceof ServerLevel own
                    ? own : server.m_129880_(Level.f_46428_);
            if (dest == null) {
                return false;
            }
            safe = new double[]{owner.m_20185_(), owner.m_20186_(), owner.m_20189_()};
            forced = true;
        }
        EntityMaid maid = new EntityMaid(dest);
        // 早期内部：死亡快照先清洗再 load——存档里带着"坠落中"的状态（FallDistance/
        // 下坠速度），不清就会"落地前先扣一次摔落伤害"；同时清死亡计时/受击计时，
        // 保证她以干净状态出现（原版复活等价）。
        com.maidsmart.protect.MasterDeathTeleportHandler.sanitizeDeathState(p.maidNbt);
        maid.m_20258_(p.maidNbt); // load：完整恢复背包/饰品/任务/模型
        maid.m_20084_(maidId); // 复用原 UUID——记忆/灵魂目录按 UUID 索引
        // 早期内部九百二十五：先把【她死亡时的坐标】记下来（load 出来的 NBT 就带着它，下一句 setPos 会盖掉）
        // ——一具"死了却没被原版清掉"的死体就停在那个位置，查重/清尸要用它（见 findMaidAnywhere）。
        double deathX = maid.m_20185_();
        double deathY = maid.m_20186_();
        double deathZ = maid.m_20189_();
        maid.m_6034_(safe[0], safe[1], safe[2]);
        // 血量：死亡存档里 Health=0，必须重置，否则复活即死
        float max = Math.max(1.0f, maid.m_21233_());
        float ratio = (float) (double) com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_HEALTH_RATIO.get();
        maid.m_21153_(Math.max(1.0f, max * ratio));
        maid.m_146917_(20); // ticksFrozen 清零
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
            if (!blocker.m_6084_()) {
                try {
                    blocker.m_146870_(); // 卡住的死体：清掉，把 UUID 解放出来
                    com.maidsmart.tool.PromaidLog.log("自动复活", p.maidName
                            + " 有一具死体卡住了她的 UUID（所在区块不 tick，原版清理跑不到）→ 已清掉，本拍继续放人");
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                }
            } else {
                try {
                    float max0 = Math.max(1.0f, blocker.m_21233_());
                    float ratio0 = (float) (double) com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_HEALTH_RATIO.get();
                    if (blocker.m_21223_() < max0 * ratio0) {
                        blocker.m_21153_(Math.max(1.0f, max0 * ratio0));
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
        if (!dest.m_7967_(maid)) {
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
        owner.m_5661_(net.minecraft.network.chat.Component.m_237113_(forced
                ? "\u00a7e\u2726 \u00a7f你的女仆 \u00a7b" + name
                        + "\u00a7f 的重生点不可用（床被拆/重生锚没电/维度不允许），"
                        + "\u00a7e已直接在你所在的位置复活\u00a7f。"
                : "\u00a7e\u2726 \u00a7f你的女仆 \u00a7b" + name
                        + "\u00a7f 已复活，正在主人重生点等你。"), false);
        com.maidsmart.tool.PromaidLog.log("自动复活", name + (forced
                ? " 的重生点不可用 → 已在主人所在位置强制复活"
                : " 已在主人重生点复活")
                // 早期内部六百九十七：把新实体的网络 id 写进日志——"复活后客户端被拆"那一场
                // 就是靠 "id 6→10260" 这条线串起来的，以后一条 grep 就够。
                + "（新实体 id " + maid.m_19879_() + "）");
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
            for (ServerLevel lvl : server.m_129785_()) {
                net.minecraft.world.entity.Entity direct = lvl.m_8791_(id);
                if (direct instanceof EntityMaid m && m != exclude) {
                    return m; // 追踪表里就有（最常见：她已经被别的路径放回世界了）
                }
                for (EntityMaid m : lvl.m_45976_(EntityMaid.class, box)) {
                    if (m != exclude && id.equals(m.m_20148_())) {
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
            AutoResurrectStore data = store(server == null ? null : server.m_129783_());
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
            AutoResurrectStore data = store(server == null ? null : server.m_129783_());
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
            AutoResurrectStore data = store(server == null ? null : server.m_129783_());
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
            AutoResurrectStore data = store(server == null ? null : server.m_129783_());
            Pending p = data == null ? null : data.get(maidId);
            ServerLevel ow = server == null ? null : server.m_129783_();
            if (p == null || ow == null) {
                return -1;
            }
            return (int) Math.max(0L, (p.dueTick - ow.m_46467_() + 19L) / 20L);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
            return -1;
        }
    }

    // ================== HUD 查询（早期内部四百二十一） ==================

    /**
     * 早期内部四百二十一【冷却可视化】：HUD 用——该主人名下正在等待自动复活的女仆。
     * 返回每项 {女仆显示名, 剩余秒, 总秒}；无待复活返回空表。
     * 复用踢人用的同一份 SavedData，倒计时口径与 onServerTick 的到期判定一致
     * （server.getTickCount()，见下方注释）。
     */
    public static java.util.List<String[]> hudReviveEntries(net.minecraft.server.MinecraftServer server,
                                                            java.util.UUID ownerId) {
        java.util.List<String[]> out = new ArrayList<>();
        if (server == null || ownerId == null
                || !com.maidsmart.config.MaidSmartConfig.MISC_COOLDOWN_HUD.get()) {
            return out;
        }
        // 与 tick 判定同源：待复活表统一存主世界
        ServerLevel ow = server.m_129880_(Level.f_46428_);
        AutoResurrectStore data = store(ow);
        if (data == null || data.isEmpty()) {
            return out;
        }
        // 早期内部四百二十六：now 用世界游戏时间（与 due 同源）；总秒按当前时机模式给
        long now = ow != null ? ow.m_46467_() : server.m_129921_();
        int mode = com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_TIMING.get();
        // 延迟模式：总秒 = 配置延迟（用于进度条/夹紧）；黎明模式：总秒未知，给 0（HUD 不做夹紧）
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
            long remainSec = (remainTicks + 19L) / 20L; // 向上取整，0 只在到期瞬间出现
            if (totalSec > 0 && remainSec > totalSec) {
                remainSec = totalSec; // 异常情形：显示不超过配置上限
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
        AutoResurrectStore data = store(server.m_129880_(Level.f_46428_));
        if (data == null || data.isEmpty()) {
            return false;
        }
        UUID maidId = null;
        Pending found = null;
        for (java.util.Map.Entry<UUID, Pending> e : data.entries()) {
            Pending p = e.getValue();
            if (tombstoneId.equals(p.tombstoneId) && player.m_20148_().equals(p.ownerId)) {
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

    /** 待复活快照的 SavedData（存主世界，跨维度共享） */
    public static final class AutoResurrectStore extends net.minecraft.world.level.saveddata.SavedData {
        private final ConcurrentHashMap<UUID, Pending> pending = new ConcurrentHashMap<>();

        public AutoResurrectStore() {
        }

        public AutoResurrectStore(CompoundTag tag) {
            net.minecraft.nbt.ListTag list = tag.m_128437_("pending", 10);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag c = list.m_128728_(i);
                try {
                    UUID maidId = c.m_128342_("maid");
                    CompoundTag nbt = c.m_128469_("nbt");
                    UUID ownerId = c.m_128342_("owner");
                    long due = c.m_128454_("due");
                    UUID tomb = c.m_128403_("tomb") ? c.m_128342_("tomb") : null;
                    String name = c.m_128403_("name") ? c.m_128461_("name") : "";
                    long total = c.m_128403_("total") ? c.m_128454_("total") : 0L;
                    if (maidId != null && nbt != null && ownerId != null
                            && !angelSnapshot(nbt)) {
                        pending.put(maidId, new Pending(nbt, ownerId, due, tomb, name, total));
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidAutoResurrect", ignored);
                }
            }
        }

        public static AutoResurrectStore get(ServerLevel level) {
            return level.m_8895_().m_164861_(AutoResurrectStore::new, AutoResurrectStore::new, DATA_NAME);
        }

        public void put(UUID maidId, Pending p) {
            pending.put(maidId, p);
            m_77762_();
        }

        public Pending get(UUID maidId) {
            return pending.get(maidId);
        }

        public void remove(UUID maidId) {
            if (pending.remove(maidId) != null) {
                m_77762_();
            }
        }

        public boolean isEmpty() {
            return pending.isEmpty();
        }

        /** 早期内部四百二十六：关掉自动复活时丢弃全部待复活快照（墓碑物品仍在，走原版右键取回）。 */
        public void clear() {
            if (!pending.isEmpty()) {
                pending.clear();
                m_77762_();
            }
        }

        public java.util.Set<java.util.Map.Entry<UUID, Pending>> entries() {
            return pending.entrySet();
        }

        @Override
        public CompoundTag m_7176_(CompoundTag tag) {
            net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
            for (java.util.Map.Entry<UUID, Pending> e : pending.entrySet()) {
                CompoundTag c = new CompoundTag();
                c.m_128362_("maid", e.getKey());
                c.m_128365_("nbt", e.getValue().maidNbt);
                c.m_128362_("owner", e.getValue().ownerId);
                c.m_128356_("due", e.getValue().dueTick);
                c.m_128356_("total", e.getValue().totalSec);
                c.m_128359_("name", e.getValue().maidName);
                if (e.getValue().tombstoneId != null) {
                    c.m_128362_("tomb", e.getValue().tombstoneId);
                }
                list.add(c);
            }
            tag.m_128365_("pending", list);
            return tag;        }
    }
}
