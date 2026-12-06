package com.maidsmart.protect;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.UUID;

/**
 * 主人死亡强制传送（早期内部c）：主人死亡瞬间，所有属于该主人的女仆
 * 【无条件、立即】传送回主人身边。
 * 其他维度（下界床/末地重生锚）→ 目标维度一起解析，女仆跨维度传送。
 * 无重生点/维度异常 → 退主世界出生点。
 * 【已加载区块】里的女仆——女仆在远处未加载区块时根本找不到，传送静默失效
 * （实测 04:47:19 苦力怕炸死，女仆在远处 → 无播报无传送 → "其他女仆全部消失"）。
 * 现在维护【女仆追踪表】（EntityJoinLevelEvent 注册 / EntityLeaveWorldEvent 标记
 * 卸载 / ServerTick 每 5 秒刷新已加载女仆位置）：
 * - 已加载女仆 → 直接传送；
 * - 未加载女仆 → 【强制加载其所在区块】→ 传送 → 解除强制加载。
 * 与自保的 teleportHome 不同——那是"威胁消失后、检查周围无怪才传"的安全传送；
 * 本处理器【不受战斗判定影响】：不走冷却、不检查威胁/距离/范围、不依赖 LLM 开关。
 * 主人死亡是最高优先级事件，女仆必须立刻赶到重生点。 女仆不参与死亡传送与复活保险拉取（早期内部七十八确立的"看家的女仆不响应任何 传送"语义此前漏盖了本处理器——复测 home 女仆仍被拽走）。战斗类女仆 （跟随/护卫）照常无条件赶往重生点。
 */
public class MasterDeathTeleportHandler {

    /** 女仆追踪表（maidUuid → 最后已知状态）——死亡传送对未加载女仆也能定位 */
    private record MaidTrack(UUID ownerUuid, net.minecraft.resources.ResourceKey<Level> dim,
                             double x, double y, double z, boolean loaded) {
    }

    private static final java.util.Map<UUID, MaidTrack> MAID_TRACK =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 位置刷新节流（每 100 tick = 5 秒更新一次已加载女仆坐标） */
    private int trackTick = 0;

    @SubscribeEvent
    public void onMaidJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof EntityMaid maid)) {
            return;
        }
        try {
            var owner = maid.getOwner();
            if (owner == null) {
                return;
            }
            MAID_TRACK.put(maid.getUUID(), new MaidTrack(owner.getUUID(),
                    maid.level().dimension(), maid.getX(), maid.getY(), maid.getZ(), true));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
        }
    }

    @SubscribeEvent
    public void onMaidLeave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof EntityMaid maid)) {
            return;
        }
        // 早期内部.audit:实体【永久移除】(死亡/解雇/discard)→ 彻底删除追踪条目
        // ——旧版只标记未加载,死亡女仆的条目永远残留,主人每次死亡都要
        // 白白强制加载一次其"遗照坐标"的区块。区块卸载(isRemoved=false)
        // 才走"保留最后坐标、标记未加载"路径。
        if (maid.isRemoved()) {
            MAID_TRACK.remove(maid.getUUID());
            return;
        }
        MaidTrack t = MAID_TRACK.get(maid.getUUID());
        if (t != null) {
            // 保留最后坐标，只标记未加载
            MAID_TRACK.put(maid.getUUID(), new MaidTrack(t.ownerUuid(), t.dim(),
                    maid.getX(), maid.getY(), maid.getZ(), false));
        }
    }

    @SubscribeEvent
    public void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
if (++this.trackTick < 100) {
            return;
        }
        this.trackTick = 0;
        // 刷新已加载女仆的位置（只更新 loaded 项；卸载项保留旧坐标）
        // 直接遍历所有已加载女仆更新坐标
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            // 早期内部八百三十九：来源改 MaidRoster（只收女仆、按 20 tick 复用）——这段本来就只要
            // 已加载女仆；零女仆时不再白扫整张实体表
            for (EntityMaid maid : com.maidsmart.tool.MaidRoster.in(server, level)) {
                MaidTrack t = MAID_TRACK.get(maid.getUUID());
                if (t != null) {
                    MAID_TRACK.put(maid.getUUID(), new MaidTrack(t.ownerUuid(),
                            level.dimension(), maid.getX(), maid.getY(), maid.getZ(), true));
                }
            }
        }
    }

    @SubscribeEvent
    public void onPlayerDeath(LivingDeathEvent event) {
        // 早期内部：主人死亡传送开关（配置面板 combat.masterDeathTeleport）
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_MASTER_DEATH_TELEPORT.get()) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 早期内部【图腾救活不传】:不死图腾触发时,某些环境(如 charmofundying
        // 不死图腾槽位/部分 mod 的顺序)会先触发 LivingDeathEvent 再图腾复活——
        // 死亡传送若立即执行,会把女仆传到【重生点】(主人实际没死、离坠落现场
        // 很远)→ "女仆凭空消失"(实测:触发手中图腾,聊天框"丈夫我赶紧赶到
        // 你身边",女仆消失)。改为登记后校验:【下一服务端 tick 末】玩家若已被
        // 图腾救活(活着)→ 跳过传送;真死(仍 dead/血量 0)→ 才执行。
        // tick T 的实体阶段,同 tick END 立刻查,modded 图腾若在 T+1 才复活
        // (先 post 事件、后复活)仍会误传。现在记录登记 tick,严格等 ≥1 tick 后才校验执行。
        PENDING_DEATHS.put(player.getUUID(), ServerLifecycleHooks.getCurrentServer() != null
                ? ServerLifecycleHooks.getCurrentServer().getTickCount() : 0L);
    }

    /** 早期内部:待校验的玩家死亡(uuid → 登记 tick)——下一 tick 末执行真传送 */
    private static final java.util.Map<UUID, Long> PENDING_DEATHS =
            new java.util.concurrent.ConcurrentHashMap<>();

    @SubscribeEvent
    public void onSettlePendingDeaths(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
if (PENDING_DEATHS.isEmpty()) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            PENDING_DEATHS.clear();
            return;
        }
        long now = server.getTickCount();
        for (java.util.Iterator<java.util.Map.Entry<UUID, Long>> it =
                PENDING_DEATHS.entrySet().iterator(); it.hasNext(); ) {
            java.util.Map.Entry<UUID, Long> entry = it.next();
            UUID ownerId = entry.getKey();
            if (now < entry.getValue() + 1L) {
                continue; // 登记未满 1 tick:留到下一轮再校验(真·下一 tick)
            }
            it.remove();
            ServerPlayer player = null;
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (sp.getUUID().equals(ownerId)) {
                    player = sp;
                    break;
                }
            }
            if (player == null) {
                continue; // 玩家已离线/已移除——不传送
            }
            // 图腾救活场景:玩家下一 tick 活着(hp > 0 且未 dead)→ 跳过传送,
            // 女仆留在身边;真死 → 执行死亡传送
            if (player.isDeadOrDying() || player.getHealth() <= 0.0f) {
                doDeathTeleport(server, player);
            }
        }
    }

    /** 实际执行死亡传送(目标 = 玩家重生点,全女仆传送) */
    private void doDeathTeleport(MinecraftServer server, ServerPlayer player) {
        UUID ownerId = player.getUUID();
        // 早期内部一百一十【根因修复】：旧版用 player.getLastDeathLocation() 解析目标，
        // javap 反编译证实该 SRG 名 = getLastDeathLocation()（getfield lastDeathLocation，
        // 死亡位置字段），根本不是重生点 → 女仆全被传到主人【上一次死亡地点】！
        // 重生点字段在 1.20.1 位于 ServerPlayer：getRespawnPosition()=getRespawnPosition(BlockPos)、
        // getRespawnDimension()=getRespawnDimension(ResourceKey<Level>)（均 javap 字节码验证）。
        // 无重生点（从未睡过床/维度失效）→ 主世界出生点兜底。
        ServerLevel targetLevel = server.getLevel(player.getRespawnDimension()); // 重生维度
        double tx = 0;
        double ty = 0;
        double tz = 0;
        net.minecraft.core.BlockPos respawnPos = player.getRespawnPosition(); // 重生点方块坐标
        // 被占/重生锚空充能时仍存旧坐标（原版只在复活流程才清空）——直接传送会把
        // 女仆送到"床原来的位置"，而玩家实际复活在世界出生点，两处分离（此前仅靠
        // 复活保险纠偏，且旧床位置离实际复活点 64 格内时保险还会跳过）。加原版
        // 同款校验（镜像 Player.findRespawnPositionAndUseSpawnBlock，m_36130_
        // javap 实证）：重生点方块必须是【床】（维度允许睡觉 + 床边能站起）或
        // 【充能重生锚】（charges>0 + 维度允许重生锚，下界 true）；不是 → 直接
        // 主世界出生点兜底，第一次传送就瞄准正确位置，不依赖保险纠偏。
        if (targetLevel != null && respawnPos != null && isRespawnPointValid(targetLevel, respawnPos)) {
            tx = respawnPos.getX() + 0.5;
            ty = respawnPos.getY();
            tz = respawnPos.getZ() + 0.5;
        } else {
            targetLevel = server.getLevel(Level.OVERWORLD); // OVERWORLD
            net.minecraft.core.BlockPos spawn = targetLevel.getSharedSpawnPos(); // getSharedSpawnPos
            tx = spawn.getX() + 0.5;
            ty = spawn.getY();
            tz = spawn.getZ() + 0.5;
        }
        final ServerLevel dest = targetLevel;
        final double fx = tx;
        final double fy = ty;
        final double fz = tz;
        // 早期内部：安全落点——重生点是床/出生点【方块坐标】，女仆直接传过去会
        // 卡进方块/墙里（1.8 格高的身体被塞进 1 格空间 → 实体剔除/模型卡没，
        // 实测"传过去之后女仆消失了、只有一只真的在身边"）。在目标柱子上找
        // 脚下可站立 + 头顶有空间的位置；找不到退回原坐标（上方 +1）。
        final double[] safe = findSafeLanding(dest, fx, fy, fz);
        // 早期内部：只让【离目标最近的】女仆播报"马上赶到你身边"——旧版每只女仆
        // 各喊一遍（实测 4 只女仆死亡瞬间 4 条消息刷屏）
        EntityMaid closest = null;
        double closestDist = Double.MAX_VALUE;
        // 遍历所有维度（getAllLevels = getAllLevels）已加载女仆
        for (ServerLevel level : server.getAllLevels()) {
            java.util.List<? extends EntityMaid> maids = level.getEntities(
                    net.minecraft.world.level.entity.EntityTypeTest.forClass(EntityMaid.class), m -> true);
            for (EntityMaid maid : maids) {
                if (!maid.isTame() || !maid.isAlive()) {
                    continue;
                }
                UUID maidOwner = maid.getOwner() != null ? maid.getOwner().getUUID() : null;
                if (maidOwner == null || !maidOwner.equals(ownerId)) {
                    continue;
                }
                // 早期内部八十三：保持原位三态（home/坐姿/骑乘）不传也不参与播报
                if (shouldStayPut(maid)) {
                    continue;
                }
                // 记录最近者（用【传送前】距离，避免全传后坐标相同分不出）
                double d = maid.position().distanceTo(player.position());
                if (d < closestDist) {
                    closestDist = d;
                    closest = maid;
                }
                teleportMaid(maid, level, dest, safe, player);
            }
        }
        // 早期内部：追踪表里的【未加载】女仆（区块卸载/距离过远）——强制加载其
        // 所在区块后传送（旧版直接漏掉 → "其他女仆全部消失"）
        for (java.util.Map.Entry<UUID, MaidTrack> e : MAID_TRACK.entrySet()) {
            MaidTrack t = e.getValue();
            if (t == null || !t.ownerUuid().equals(ownerId) || t.loaded()) {
                continue; // 已加载的在上面处理过；只处理未加载的
            }
            ServerLevel maidLevel = server.getLevel(t.dim());
            if (maidLevel == null) {
                continue;
            }
            try {
                int cx = net.minecraft.util.Mth.floor(t.x()) >> 4;
                int cz = net.minecraft.util.Mth.floor(t.z()) >> 4;
                maidLevel.getChunk(cx, cz); // getChunk：同步加载区块（required 语义）
                EntityMaid maid = (EntityMaid) maidLevel.getEntity(e.getKey()); // getEntity
                if (maid != null) {
                    // 更新追踪为已加载（位置以实体为准）
                    MAID_TRACK.put(e.getKey(), new MaidTrack(t.ownerUuid(), t.dim(),
                            maid.getX(), maid.getY(), maid.getZ(), true));
                    // 早期内部八十三：保持原位三态（home/坐姿/骑乘）不传
                    if (shouldStayPut(maid)) {
                        continue;
                    }
                    double d = maid.position().distanceTo(player.position());
                    if (d < closestDist) {
                        closestDist = d;
                        closest = maid;
                    }
                    teleportMaid(maid, maidLevel, dest, safe, player);
                } else {
                    // 早期内部.audit:强制加载后实体仍不在=已死亡/被移除——清条目,
                    // 防止之后每次主人都死都白加载这个区块
                    MAID_TRACK.remove(e.getKey());
                }
            } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
            }
        }
        if (closest != null) {
            // 早期内部二百七十四：建造女仆静默非建造气泡（只拦最近这只的播报）
            if (!com.maidsmart.combat.BuildShieldGuard.shouldMute(closest)) {
                closest.getChatBubbleManager().addTextChatBubble("主人……我马上赶到你身边！");
            }
        }
    }

    /**
     * 均应传送至重生点；仅坐姿（玩家明确停放）和骑乘中（强拽脱离载具）豁免。
     * 早期内部三百四十九【口径反转】（反馈："排班女仆不应触发死亡传送"）：
     * 排班中的女仆（含排班自动 home 的守家女仆）重新纳入豁免——她们驻守在
     * 排班锚点（农场/熔炉/看家），主人死亡把守家女仆全部拽到重生点 = 守家
     * 空窗。想召回走排班表「传送到我身边」（先关她的排班，与一键集合同口径）。
     * 上面那次反转只把**排班**女仆纳回了豁免，**普通 Home 模式**（玩家 GUI 里 手动开 home，没走排班表）仍会被拽。报告：「农场工作、Home 模式的女仆， 玩家死亡复活后立即被传到身边，之后一直保持 Home 却停在复活点不再离开」。 根因是拽走之后的**死锁**：她被传到 home 圈外 → 女仆框架 的回家走位被 {@code SchedulePosTickMixin} 对"干活中女仆"整段 cancel、我们自己的 home 巡逻/工作驱动又明确跳过非战斗工作（农场）→ 她既回不去、也够不到 圈外的作物 → 原地呆站。对照：同一份代码里**所有其它传送链路** （{@code MaidChunkLoadManager} 的 summon/pull/rescue）早就统一豁免 {@code isHomeModeEnable() && !isBuildingMaid}，只有本处理器没跟上。 现在对齐同一条口径：home（非建造）女仆 = 玩家明确停放，死亡也不拽。 建造女仆仍照旧可拽（建造强制 home，但它属"可召回"那一类）。
     */
    private static boolean shouldStayPut(EntityMaid maid) {
        // 【早期内部七百二十四】悬空鞍位（龙）：她**不是乘客**、isPassenger 认不出她——
        // 单独判一次，免得主人死亡传送/归位把她从龙背鞍位上拽下来。
        // 【早期内部七百二十六·点1】判据放宽到 isSpecialMountRider（龙 + 载具外模载具）：
        //  主人死亡归位是**自动传送**，特殊载具上一律不生效（
        //
        if (maid.isMaidInSittingPose() || maid.isPassenger()
                || com.maidsmart.combat.RideBindManager.isSpecialMountRider(maid)) {
            return true;
        }
        // 早期内部七百一十七：home（非建造）与其它传送链路同口径豁免
        // 早期内部八百零三【口径补齐】：建造女仆不再借 home 压制 女仆框架 跟随之后，
        // 旧版"建造可拽"这一条会把工地上的她当场拽到重生点（建造就地白费）。改口径：
        // 主人死亡归位属【非玩家意愿的自动传送】，建造/指标石临时搭建中的女仆一并让位
        // （见 MaidBuildBehavior.homeInert）。玩家仍可手动一键集合 / 排班表召回。
        try {
            if (maid.isHomeModeEnable() && !com.maidsmart.build.BlueprintBuildExecutor.isBuildingTask(maid)) {
                return true;
            }
            if (com.maidsmart.build.MaidBuildBehavior.homeInert(maid)) {
                return true;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
        }
        try {
            return com.maidsmart.schedule.ScheduleData.isOn(maid);
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", t); return false;
        }
    }

    /** 传送单只女仆（同维度 setPos / 跨维度 teleportTo + 清摔落/速度） */
    private static void teleportMaid(EntityMaid maid, ServerLevel from, ServerLevel dest,
                                     double[] safe, ServerPlayer player) {
        if (from == dest) {
            maid.setPos(safe[0], safe[1], safe[2]);
        } else {
            maid.teleportTo(dest, safe[0], safe[1], safe[2], java.util.Collections.emptySet(),
                    player.getYRot(), player.getXRot()); // getYRot/getXRot
        }
        // 早期内部：传送不重置 fallDistance——不清零的话主人若在悬空/高处，
        // 女仆传过去立即坠落会带着旧累计摔落距离 → 1 格落地也摔伤
        maid.fallDistance = 0.0f;
        // 早期内部：清速度——传送后残留的移动向量会让女仆继续飘/冲进地形
        maid.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO); // Vec3.ZERO
        // 早期内部七百一十七【issue #27】：传送后下一 tick 补一枪属性表包
        //（客户端血上限只来自那一包；不重建实体，见 MaidResyncCommand.scheduleAttributeResend）
        com.maidsmart.command.MaidResyncCommand.scheduleAttributeResend(maid);
    }

    /**
     * 早期内部：重生后保险传送——死亡传送万一漏传（异常/未加载/玩家秒点重生等极端情况），
     * 主人重生时把仍在远处的女仆拉到身边。
     * 早期内部一百零八【根因修复】：旧版 onPlayerRespawn 只搜索同一维度
     * （level.getEntitiesOfClass），跨维度女仆永远不会被拉——"死亡传送不生效"的真正根因。
     * 修复：改用 MAID_TRACK 遍历所有维度的女仆（与 doDeathTeleport 同口径），
     * 已加载的直接传送，未加载的强制加载后传送。
     */
    @SubscribeEvent
    public void onPlayerRespawn(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerRespawnEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_MASTER_DEATH_TELEPORT.get()) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return;
        }
        UUID ownerId = player.getUUID();
        // 早期内部一百一十：保险路径同样改用 ServerPlayer 重生点访问器
        // （getRespawnPosition=getRespawnPosition / getRespawnDimension=getRespawnDimension），不依赖
        // 重生事件触发时玩家当前坐标（时机不可靠）；无重生点 → 玩家当前位置兜底。
        ServerLevel targetLevel = server.getLevel(player.getRespawnDimension());
        double[] spot;
        net.minecraft.core.BlockPos rp = player.getRespawnPosition();
        if (targetLevel != null && rp != null) {
            spot = findSafeLanding(targetLevel, rp.getX() + 0.5, rp.getY(), rp.getZ() + 0.5);
        } else {
            targetLevel = level;
            spot = findSafeLanding(level, player.getX(), player.getY(), player.getZ());
        }
        // 早期内部一百零八：用 MAID_TRACK 遍历所有维度——与 doDeathTeleport 同口径
        for (java.util.Map.Entry<UUID, MaidTrack> e : MAID_TRACK.entrySet()) {
            MaidTrack t = e.getValue();
            if (t == null || !t.ownerUuid().equals(ownerId)) {
                continue;
            }
            ServerLevel maidLevel = server.getLevel(t.dim());
            if (maidLevel == null) {
                continue;
            }
            try {
                // 已加载女仆：直接传送
                EntityMaid maid = (EntityMaid) maidLevel.getEntity(e.getKey());
                if (maid != null && maid.isTame() && maid.isAlive()) {
                    if (shouldStayPut(maid)) {
                        continue;
                    }
                    if (maid.position().distanceTo(player.position()) <= 64.0) {
                        continue; // 已在身边
                    }
                    teleportMaid(maid, maidLevel, targetLevel, spot, player);
                } else if (maid == null) {
                    // 未加载女仆：强制加载后传送
                    int cx = net.minecraft.util.Mth.floor(t.x()) >> 4;
                    int cz = net.minecraft.util.Mth.floor(t.z()) >> 4;
                    maidLevel.getChunk(cx, cz);
                    maid = (EntityMaid) maidLevel.getEntity(e.getKey());
                    if (maid != null && maid.isTame() && maid.isAlive()) {
                        if (shouldStayPut(maid)) {
                            continue;
                        }
                        MAID_TRACK.put(e.getKey(), new MaidTrack(t.ownerUuid(), t.dim(),
                                maid.getX(), maid.getY(), maid.getZ(), true));
                        teleportMaid(maid, maidLevel, targetLevel, spot, player);
                    } else {
                        MAID_TRACK.remove(e.getKey());
                    }
                }
            } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
            }
        }
    }

    /**
     * findRespawnPositionAndUseSpawnBlock，m_36130_ javap 实证）：
     * - 床：维度允许睡觉（BedBlock.canSetSpawn = canSetSpawn → dimensionType.bedWorks）
     *   且床边能站起（BedBlock.findStandUpPosition = findStandUpPosition 返回非空）；
     * - 重生锚：充能 > 0（RespawnAnchorBlock.CHARGE = CHARGES）且维度允许重生锚
     *   （RespawnAnchorBlock.canSetSpawn → dimensionType.respawnAnchorWorks，下界 true）。
     * 两者都不是（/spawnpoint 空地、床被拆、锚空电、维度不允许）→ false， 调用方走主世界出生点兜底——与玩家实际复活点一致，女仆传过去就能汇合。
     */
    public static boolean isRespawnPointValid(ServerLevel level, net.minecraft.core.BlockPos pos) {
        try {
            net.minecraft.world.level.block.state.BlockState st = level.getBlockState(pos);
            net.minecraft.world.level.block.Block b = st.getBlock();
            if (b instanceof net.minecraft.world.level.block.RespawnAnchorBlock) {
                return st.getValue(net.minecraft.world.level.block.RespawnAnchorBlock.CHARGE) > 0
                        && net.minecraft.world.level.block.RespawnAnchorBlock.canSetSpawn(level);
            }
            if (b instanceof net.minecraft.world.level.block.BedBlock) {
                if (!net.minecraft.world.level.block.BedBlock.canSetSpawn(level)) {
                    return false; // 维度不允许睡觉（下界/末地床无效）
                }
                return net.minecraft.world.level.block.BedBlock.findStandUpPosition(
                        net.minecraft.world.entity.EntityType.PLAYER, level, pos,
                        st.getValue(net.minecraft.world.level.block.BedBlock.FACING), 0.0f).isPresent();
            }
            return false;
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
            return false;
        }
    }

    /**
     * 女仆的死亡存档是【死亡那一刻】的实体 NBT，里面带着：坠落距离 FallDistance、
     * 下坠速度 Motion、着火剩余 Fire、死亡计时 DeathTime、受击计时 HurtTime。
     * 直接 load 出来的话，她会以"还在下坠/还在着火/还在濒死"的状态出现——落地的
     * 第一 tick 就再吃一次摔落伤害，摔死又触发自动收符，形成死循环。
     * 这些键对应原版 load 时的默认值（0 / 空），删掉即可回到干净状态。
     */
    public static void sanitizeDeathState(net.minecraft.nbt.CompoundTag nbt) {
        if (nbt == null) {
            return;
        }
        try {
            for (String k : new String[]{"FallDistance", "Motion", "Fire",
                    "DeathTime", "HurtTime", "HurtByTimestamp",
                    // R1825：空袭/滑翔中死亡时，快照会带 FallFlying、NoGravity 与姿势；
                    // 直接 load 会让她复活后仍保持滑翔/悬空，永远落不下来。
                    "FallFlying", "NoGravity", "Pose"}) {
                nbt.remove(k);
            }
            nbt.putFloat("FallDistance", 0.0f);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
        }
    }

    /**
     * 早期内部：复活血洗完——清死亡/受击/坠落状态、清着火、清负面效果，并给一段
     * 短效抗性提升。这是"复活后立刻又摔死"的第二道保险（第一道是落点修正）：
     * 即便落点因地形被改动而不理想，这两秒内她也不会被摔伤/烧死/中毒致死，
     * 玩家有时间发现并处理。
     */
    public static void cleanseAfterRevive(net.minecraft.world.entity.LivingEntity maid) {
        try {
            maid.fallDistance = 0.0f;
            maid.deathTime = 0;
            maid.hurtTime = 0;
            maid.hurtDuration = 0;
            maid.invulnerableTime = 20; // 1 秒硬直免疫，防落地首 tick 吃伤
            maid.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            maid.clearFire();
            // 清全部负面效果（中毒/凋零/燃烧/缓慢等）
            for (net.minecraft.world.effect.MobEffectInstance ei
                    : new java.util.ArrayList<>(maid.getActiveEffects())) {
                if (ei != null && ei.getEffect().value().getCategory()
                        == net.minecraft.world.effect.MobEffectCategory.HARMFUL) {
                    maid.removeEffect(ei.getEffect());
                }
            }
            // 抗性提升 V + 抗火，各 2 秒（复活保护窗口）
            maid.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE, 40, 4));
            maid.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 40, 0));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
        }
    }

    /**
     * R1825：空袭/滑翔姿势复位——**只对刚按死亡快照造出来的新女仆调用**。
     * 死亡快照会带 FallFlying/NoGravity/Pose（见 {@link #sanitizeDeathState}），load 后
     * 实体标志位与姿势可能仍按旧状态重建；这里再压回站立，并清空她的空袭静态状态
     * （滑翔标志 + 空袭行为表），否则她复活后原地悬空、永远落不下来。
     * 与 {@link #cleanseAfterRevive} 分开：后者也会被「其实还活着」的 blocker 调用，
     * 不能把一只正在空袭的活女仆强行按到地上。
     */
    public static void resetFlightPoseAfterRevive(net.minecraft.world.entity.LivingEntity maid) {
        try {
            maid.setNoGravity(false);
            maid.setPose(net.minecraft.world.entity.Pose.STANDING);
            if (maid instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid mm) {
                com.maidsmart.combat.MaidFlightKit.setGliding(mm, false);
                com.maidsmart.combat.MaidFlightCombatBehavior.forget(mm.getUUID());
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
        }
    }

    /**
     * 早期内部【复活原地摔死根因修复】：原版等效落点——床/重生锚用原版
     * findStandUpPosition 算出的精确站位（与玩家复活站的地方一模一样），
     * 其余情况退回 findSafeLanding 的柱状扫描。
     * 为什么必须有这个：findSafeLanding 只能保证"两格净空、脚下有面"，它不保证
     * 落点【在重生点方块旁边】。床是两格宽的方块，站在床上方 1 格时脚下是床——
     * 看着能站，实际上一旦床被判定为不可站立就会掉进下一格；而 findSafeLanding 的"向下贴地"循环会一路把她放到地面，与原版复活位置差出半张床的距离。 原版玩家复活走的就是 findStandUpPosition（床边一圈扫描 + 碰撞校验）， 直接复用才能保证"女仆落在主人复活时站的那一格"。
     */
    public static double[] respawnLanding(ServerLevel level, net.minecraft.core.BlockPos respawn) {
        try {
            net.minecraft.world.level.block.state.BlockState st = level.getBlockState(respawn);
            net.minecraft.world.level.block.Block b = st.getBlock();
            if (b instanceof net.minecraft.world.level.block.RespawnAnchorBlock) {
                java.util.Optional<net.minecraft.world.phys.Vec3> p =
                        net.minecraft.world.level.block.RespawnAnchorBlock.findStandUpPosition(
                                net.minecraft.world.entity.EntityType.PLAYER, level, respawn);
                if (p.isPresent()) {
                    net.minecraft.world.phys.Vec3 v = p.get();
                    return new double[]{v.x, v.y, v.z};
                }
            } else if (b instanceof net.minecraft.world.level.block.BedBlock) {
                java.util.Optional<net.minecraft.world.phys.Vec3> p =
                        net.minecraft.world.level.block.BedBlock.findStandUpPosition(
                                net.minecraft.world.entity.EntityType.PLAYER, level, respawn,
                                st.getValue(net.minecraft.world.level.block.BedBlock.FACING), 0.0f);
                if (p.isPresent()) {
                    net.minecraft.world.phys.Vec3 v = p.get();
                    return new double[]{v.x, v.y, v.z};
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MasterDeathTeleportHandler", ignored);
        }
        return findSafeLanding(level, respawn.getX() + 0.5, respawn.getY(), respawn.getZ() + 0.5);
    }

    /**
     * 早期内部：在 (tx, ty, tz) 所在柱子上找安全落点——从 ty 起向上扫描最多 24 格，
     * 找第一个【脚部 + 头部都是空气】的位置（女仆 1.8 格身高需要两格净空，否则
     * 卡进方块 → 实体剔除/模型卡没，"传过去女仆消失"的根因）。
     * 早期内部：找到空气格后【继续向下走到地面】再落——旧版直接落在第一个空气格
     * 上，若重生点上方有树/高台，女仆落在树顶/高台再坠落（"落地水"刷屏 + 落点
     * 看起来不对）；现在贴地落，无坠落无位移。
     */
    public static double[] findSafeLanding(ServerLevel level, double tx, double ty, double tz) {
        int x = net.minecraft.util.Mth.floor(tx); // floor
        int z = net.minecraft.util.Mth.floor(tz);
        // 早期内部八十（反馈 bug："主人下界死亡后女仆被传到基岩层上面"）：下界
        // y=127 是一整层基岩天花板——旧版从重生点向上扫第一处两格净空，若重生点
        // 柱子上方被实体方块一路封到天花板（封闭基地/埋在地下的重生锚），第一处
        // 露天空间就是基岩层上方；随后"向下贴地"又被基岩挡住 → 稳落基岩顶。
        // 修复：①下界搜索上限压到 y≤124（天花板之下全部排除，重生锚本身在屋顶
        // 上也照此办理）；②向上找不到时从重生点向【下】继续扫（地下空腔/基地
        // 内部）；③都无果才退回原坐标上方一格。
        boolean netherCeiling = "the_nether".equals(level.dimension().location().getPath());
        int minY = level.getMinBuildHeight() + 1;  // 本维度最低可站层
        int limitUp = level.getMaxBuildHeight() - 3; // 留出头顶净空
        if (netherCeiling) {
            limitUp = Math.min(limitUp, 124);
        }
        int startY = Math.max(minY, net.minecraft.util.Mth.floor(ty));
        int airY = -1;
        for (int y = startY; y <= limitUp; y++) {
            if (level.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).isAir()   // 脚部空气
                    && level.getBlockState(new net.minecraft.core.BlockPos(x, y + 1, z)).isAir()) { // 头部空气
                airY = y;
                break;
            }
        }
        if (airY < 0) {
            // 向上无果 → 从重生点向【下】扫（早期内部八十：地下空腔/基地内部兜底）
            for (int y = Math.min(startY - 1, limitUp); y >= minY; y--) {
                if (level.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).isAir()
                        && level.getBlockState(new net.minecraft.core.BlockPos(x, y + 1, z)).isAir()) {
                    airY = y;
                    break;
                }
            }
        }
        if (airY < 0) {
            return new double[]{tx, startY + 1.0, tz}; // 兜底：密闭空间原坐标上方 1 格
        }
        // 从空气格向下走到地面（下方是空气就继续下移；贴地才落，不悬空不坠落）
        int groundY = airY;
        while (groundY > level.getMinBuildHeight() + 1
                && level.getBlockState(new net.minecraft.core.BlockPos(x, groundY - 1, z)).isAir()) {
            groundY--;
        }
        return new double[]{tx, groundY + 0.5, tz};
    }
}
