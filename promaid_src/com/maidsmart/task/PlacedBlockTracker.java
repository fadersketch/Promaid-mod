package com.maidsmart.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 旧机制的问题（反馈："垫脚方块收回背包这个机制有问题——女仆离得远方块就掉了，
 * 长途搭建场景必掉"）：回收时找【附近 8 格】的女仆塞背包，找不到就落地——长途
 * 搭建（搭路去远处的矿/树）到期时女仆早走远了，方块全部掉地上。
 * 新机制：
 * 1. 【绑定搭建者】：登记时记录放置女仆的 UUID；到期销毁时【不分远近】回收进她
 *    背包（同维度即可；她已在别的维度、或她已死亡这两件意外就地落地）；背包满才走
 *    落地流程（剩余掉落物 popResource）。
 * 2. 【魂符收回暂停计时】：女仆不在任何维度的实体列表（被魂符收回/区块卸载）时，
 *    她名下的方块【暂停倒计时】（每 tick 记录剩余寿命，重载后从剩余时间继续）；
 *    女仆回到世界后计时恢复。
 * 3. 女仆站在方块上仍刷新计时（早期内部十八同款保护，防脚下塌陷摔落）。
 * 4. 女仆永久消失（死亡/删除）→ 名下方块立即到期回收（不再有主人，别挂着）。
 * 四套搭方块表（挖矿/伐木/搭路/自保）共用本类，各自一个实例（寿命/销毁回调不同）。
 */
public final class PlacedBlockTracker {

    /** 单块追踪记录：剩余寿命（tick）+ 方块注册名 + 绑定女仆 UUID */
    public record Mark(long remainTicks, String blockId, java.util.UUID maidUuid) {
    }

    private final Map<ResourceKey<Level>, Map<BlockPos, Mark>> placed = new HashMap<>();
    /** 寿命（tick，从配置读——构造时传入当前配置值；expirePlaced 每次重读以支持运行时改配置） */
    private final java.util.function.LongSupplier lifetimeSupplier;
    /** 早期内部三百七十七：靠近刷新半径（水平，格）的平方。搭路/桥用 4.0
     *  （早期内部二百零七防摔口径）；战斗方块用 0.5（仅同柱刷新——女仆在自己
     *  塔边打架不该给塔续命，否则战斗方块在她身边永不消失） */
    private final double nearRadiusSq;
    /** 早期内部三百八十八：靠近刷新垂直带（格）。搭路/桥 6.0；战斗塔 12.0——
     *  旧值 ±6 够不到 8 格塔顶脚下方的塔底两格，长狙击期塔底方块寿命到
     *  期溶解、塔从底下烂掉（站得再稳也没了根基） */
    private final double nearVertBand;
    /** 早期内部四百二十二：主人（绑定女仆的主人）踩在上方也刷新寿命。
     *  早期内部四百二十五：四套搭方块实例（搭路/挖矿/伐木/自保）全部开启——玩家跟在女仆
     *  后面挖矿/伐木/爬塔时，踩着她垫的方块不会突然到期消失而踩空坠落。 */
    private final boolean refreshOnOwnerStand;

    public PlacedBlockTracker(java.util.function.LongSupplier lifetimeSupplier) {
        this(lifetimeSupplier, 4.0, 6.0, false);
    }

    public PlacedBlockTracker(java.util.function.LongSupplier lifetimeSupplier, double nearRadius) {
        this(lifetimeSupplier, nearRadius, 6.0, false);
    }

    public PlacedBlockTracker(java.util.function.LongSupplier lifetimeSupplier,
                              double nearRadius, double vertBand) {
        this(lifetimeSupplier, nearRadius, vertBand, false);
    }

    public PlacedBlockTracker(java.util.function.LongSupplier lifetimeSupplier,
                              double nearRadius, double vertBand, boolean refreshOnOwnerStand) {
        this.lifetimeSupplier = lifetimeSupplier;
        this.nearRadiusSq = nearRadius * nearRadius;
        this.nearVertBand = vertBand;
        this.refreshOnOwnerStand = refreshOnOwnerStand;
        ALL_INSTANCES.add(this); // 早期内部七十一：自动登记进全局表（供跨系统查询）
    }

    /** 登记一个搭方块（绑定放置女仆） */
    public void track(ServerLevel level, BlockPos pos, Block block, EntityMaid maid) {
        ResourceLocation key = ForgeRegistries.BLOCKS.getKey(block);
        placed.computeIfAbsent(level.m_46472_(), k -> new HashMap<>())
                .put(pos.m_7949_(), new Mark(lifetimeSupplier.getAsLong(),
                        key != null ? key.toString() : "", maid.m_20148_()));
        PlacedMarkNetworking.noteAdd(level, pos, key != null ? key.toString() : ""); // 早期内部一千〇六：金色描边同步（登记 + 预期方块 id）
    }

    /** 该位置是否是本追踪器登记的方块（挡路判定/防误挖用） */
    public boolean isPlaced(Level level, BlockPos pos) {
        Map<BlockPos, Mark> marks = placed.get(level.m_46472_());
        return marks != null && marks.containsKey(pos.m_7949_());
    }

    /** 早期内部七十一（反馈："伐木状态+搭路开着，女仆会砍自己搭路的方块"）：
     *  全部实例登记表——「是否女仆搭的方块」必须【跨系统】查询。旧版四套表各自为政，
     *  伐木只查伐木表 → 搭路垫的原木桥不在保护名单里；搭路选材又是"背包最多的
     *  可放置方块"（= 刚砍下的原木）→ 女仆把脚下的桥当树砍掉、自己摔下去。 */
    private static final java.util.List<PlacedBlockTracker> ALL_INSTANCES =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** 该位置是否是【任何系统】（挖矿/伐木/搭路/自保）登记的女仆搭方块——防误挖统一口径 */
    public static boolean isAnyPlaced(Level level, BlockPos pos) {
        for (PlacedBlockTracker t : ALL_INSTANCES) {
            if (t.isPlaced(level, pos)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 早期内部三百六十六：该位置登记的【方块注册名】（任意实例；未登记返回 null）。
     * 下塔拆块前的安全校验用——"当前方块 = 登记时的方块"才允许拆，
     * 玩家替换过的方块绝不碰（与到期销毁的 blockId 比对同口径）。
     */
    public static String trackedBlockId(Level level, BlockPos pos) {
        for (PlacedBlockTracker t : ALL_INSTANCES) {
            Map<BlockPos, Mark> marks = t.placed.get(level.m_46472_());
            if (marks != null) {
                Mark m = marks.get(pos.m_7949_());
                if (m != null) {
                    return m.blockId();
                }
            }
        }
        return null;
    }

    /** 早期内部三百六十六：移除单个登记（女仆主动拆掉自己的方块时调用——
     *  防残留条目在到期扫描里空转/被 nearBlock 刷新永久滞留） */
    public static void untrackAny(Level level, BlockPos pos) {
        boolean hit = false;
        for (PlacedBlockTracker t : ALL_INSTANCES) {
            Map<BlockPos, Mark> marks = t.placed.get(level.m_46472_());
            if (marks != null && marks.remove(pos.m_7949_()) != null) {
                hit = true;
            }
        }
        if (hit) {
            PlacedMarkNetworking.noteRemove(level, pos); // 早期内部一千〇六：描边同步（撤）
        }
    }

    /** 早期内部一千〇六：某维度当前全部描边点（跨实例去重；进服/换维度补发全量用） */
    public static java.util.List<BlockPos> snapshot(Level level) {
        java.util.Set<BlockPos> set = new java.util.LinkedHashSet<>();
        for (PlacedBlockTracker t : ALL_INSTANCES) {
            Map<BlockPos, Mark> m = t.placed.get(level.m_46472_());
            if (m != null) {
                set.addAll(m.keySet());
            }
        }
        return new java.util.ArrayList<>(set);
    }

    /**
     * 落地成掉落物。旧版女仆一死，她名下的方块在 {@link #expirePlaced} 里因
     * {@code owner == null}（findMaid 过滤 isAlive）而永久暂停计时——
     * "女仆突然死亡，垫的方块再也回收不了，一直留在原地"。
     * <p>为什么不塞回她背包：她本人已经死了，塞背包等于凭空把方块送进一个死人的
     * 存档，且掉落物本就该留在原地让玩家捡。所以这里统一 owner=null（destroyAndReclaim
     * 的落地分支：直接 popResource）。 <p>玩家替换过的方块照旧不碰（destroyAndReclaim 内部 blockId 比对）。 全部实例（挖矿/伐木/搭路/战斗搭高）一并清理——她死时这四张表可能都挂着。
     */
    public static void reclaimAllFor(net.minecraft.server.MinecraftServer server, java.util.UUID maidUuid) {
        if (server == null || maidUuid == null) {
            return;
        }
        for (PlacedBlockTracker t : ALL_INSTANCES) {
            for (ServerLevel level : server.m_129785_()) {
                Map<BlockPos, Mark> marks = t.placed.get(level.m_46472_());
                if (marks == null || marks.isEmpty()) {
                    continue;
                }
                Iterator<Map.Entry<BlockPos, Mark>> it = marks.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<BlockPos, Mark> e = it.next();
                    if (!maidUuid.equals(e.getValue().maidUuid())) {
                        continue;
                    }
                    it.remove();
                    destroyAndReclaim(level, e.getKey(), e.getValue(), null);
                }
            }
        }
    }

    /**
     * 每 tick 到期扫描。女仆站在上面 → 刷新剩余寿命；绑定女仆不在线 → 暂停倒计时；
     * 到期 → 销毁并回收进绑定女仆背包（同维度不分远近；跨维度/背包满落地）。
     */
    public void expirePlaced(net.minecraft.server.MinecraftServer server, long gameTime,
                             Predicate<BlockPos> stoodOnCheck) {
        long lifetime = lifetimeSupplier.getAsLong();
        for (ServerLevel level : server.m_129785_()) {
            Map<BlockPos, Mark> marks = placed.get(level.m_46472_());
            if (marks == null || marks.isEmpty()) {
                continue;
            }
            Iterator<Map.Entry<BlockPos, Mark>> it = marks.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<BlockPos, Mark> e = it.next();
                BlockPos pos = e.getKey();
                Mark mark = e.getValue();
                // 早期内部四十七：绑定女仆本人站上方块 → 恒刷新（她挖矿/伐木的"挖矿中"
                // 标记在空闲扫描期会短暂移除，但脚下还是自己的垫块——不刷新就塌）。
                // 谓词 stoodOnCheck 覆盖其他场景（同任务姐妹借踩/搭路任意踩）。
                EntityMaid owner = findMaid(server, mark.maidUuid());
                boolean ownerOn = owner != null && standsOn(owner, pos);
                // 女仆站在上面 → 刷新寿命（防脚下塌陷；早期内部十八同款）
                // 早期内部四百二十二：搭路实例额外——绑定女仆的【主人】踩在这块上也刷新
                //（主人踩着桥走，每踩一块就把该块 CD 补满；主人不走远桥就不会断）
                // 早期内部【主人同款刷新】需求原文："将主人站在方块上采用和女仆同款的刷新机制。"
                // 旧版主人只有"脚下那一格"这一条（masterOnBlock），站的位置略偏 / 站在
                // 1 格宽桥的边缘 / 刚走开半格，正在踩的那块就不再被刷新 → 寿命照走，
                // 站久了自己脚下的桥烂掉（反馈："似乎只是重置了一次时间，站太久还是会掉下去"）。
                // 现在主人与女仆共用同一套几何：站上去【或靠近刷新带内】都刷新。
                if (ownerOn || masterOnBlock(owner, level, pos) || masterNearBlock(owner, level, pos)
                        || stoodOnCheck.test(pos)) {
                    e.setValue(new Mark(lifetime, mark.blockId(), mark.maidUuid()));
                    continue;
                }
                // 早期内部二百零七（日志实证："从高处摔了下来" y=-60——女仆搭路贴上
                // 主人后被顶出/上浮离开自己铺的桥，离开的瞬间 3 秒寿命到期回收，她正
                // 悬在附近半空 → 脚下抽空坠落摔死）："站上面才延后"太窄——被自保/上浮/
                // 传送扰动离开的刹那她很可能还依赖这块桥。绑定女仆靠近（水平 ≤4 格、
                // 垂直差 ≤6 格）一律刷新寿命，等她真正走远（>4 格或高度差 >6）再回收。
                if (nearBlock(owner, pos)) {
                    e.setValue(new Mark(lifetime, mark.blockId(), mark.maidUuid()));
                    continue;
                }
                if (owner == null) {
                    // 绑定女仆不在线（魂符收回/区块卸载）→ 暂停倒计时（remainTicks 不减），
                    // 等她回到世界再从剩余时间继续。
                    // 【女仆死亡】不走这里——死亡由 ProMaidExtension 的 LivingDeathEvent
                    // 直接调 reclaimAllFor()，把该女仆名下所有方块立即销毁并落地成掉落物
                    //（见早期内部八百二十八），不会残留到"再也回收不了"。
                    continue;
                }
                long remain = mark.remainTicks() - 1;
                if (remain > 0) {
                    e.setValue(new Mark(remain, mark.blockId(), mark.maidUuid()));
                    continue;
                }
                // 到期：同维度内【不分远近】一律回收进绑定女仆背包（搭路跟随主人、远征
                // 搭建全程无损失，离得远也照收）；只有意外才落地——女仆死亡（走
                // reclaimAllFor，到不了这里）与跨维度，魂符收回/区块卸载不算意外。开关关掉一律落地。
                it.remove();
                boolean toMaid = owner.m_9236_() == level
                        && com.maidsmart.config.MaidSmartConfig.BRIDGE_RECLAIM_TO_MAID.get();
                destroyAndReclaim(level, pos, mark, toMaid ? owner : null);
            }
        }
    }

    /** 服务器停止/启动清场（残留方块立即销毁回收；绑定女仆不在线则落地） */
    public void clearAll(net.minecraft.server.MinecraftServer server) {
        for (ServerLevel level : server.m_129785_()) {
            Map<BlockPos, Mark> marks = placed.remove(level.m_46472_());
            if (marks == null) {
                continue;
            }
            for (Map.Entry<BlockPos, Mark> e : marks.entrySet()) {
                EntityMaid owner = findMaid(server, e.getValue().maidUuid());
                destroyAndReclaim(level, e.getKey(), e.getValue(), owner);
            }
        }
        placed.clear();
    }

    /** 跨维度找绑定女仆（同维度优先；任何维度在线即算）。
     *  server 引用由 expirePlaced/clearAll 的调用方透传（MinecraftServer 可拿全维度） */
    private static EntityMaid findMaid(net.minecraft.server.MinecraftServer server, java.util.UUID uuid) {
        for (ServerLevel lvl : server.m_129785_()) {
            net.minecraft.world.entity.Entity e = lvl.m_8791_(uuid);
            if (e instanceof EntityMaid m && m.m_6084_()) {
                return m;
            }
        }
        return null;
    }

    /**
     * 早期内部【女仆与主人共用】"正站在 pos 上"——脚下那一格就是 pos，或者脚在 pos 上面一格
     * （站在这块方块顶上）。旧版女仆/主人各写了一份同样的三行，现在合成一条，
     * 免得下次只改一边（本次的问题就出在两条判定不同款）。
     */
    private static boolean standsOn(net.minecraft.world.entity.Entity e, BlockPos pos) {
        if (e == null) {
            return false;
        }
        BlockPos feet = e.m_20183_();
        return feet.m_7949_().equals(pos) || feet.m_7918_(0, -1, 0).m_7949_().equals(pos);
    }

    /**
     * 早期内部二百零七：是否依赖该搭块——水平 ≤ 刷新半径、垂直差 ≤ 垂直带
     *  （站在上面/刚离开/悬在附近都算；真正走远或高度差拉开才放手回收）。
     *  早期内部三百七十七：半径参数化——桥类实例 4.0，战斗方块实例 0.5（同柱）。
     *  早期内部三百八十八：垂直带参数化——战斗塔 12.0（覆盖满配 12 格塔）。
     *  早期内部：入参从女仆放宽到任意活体——主人走的是同一条几何（blockedAtOwner 同款口径）。
     */
    private boolean nearBlock(net.minecraft.world.entity.Entity e, BlockPos pos) {
        if (e == null) {
            return false;
        }
        double dx = e.m_20185_() - (pos.m_123341_() + 0.5);
        double dz = e.m_20189_() - (pos.m_123343_() + 0.5);
        double dy = e.m_20186_() - (pos.m_123342_() + 0.5);
        return dx * dx + dz * dz <= this.nearRadiusSq && Math.abs(dy) <= this.nearVertBand;
    }

    /**
     * 早期内部四百二十二【搭路 CD·主人踩踏也重置】：绑定女仆的【主人】是否正踩在该方块上。
     * 仅在 refreshOnOwnerStand 的实例（四套全部开启）生效。
     * 女仆离线（owner == null）时本判定必然 false——但那种情况方块本来就暂停倒计时，
     * 不受影响。同维度才判（防另一维度的坐标巧合）。
     */
    private boolean masterOnBlock(EntityMaid maid, ServerLevel level, BlockPos pos) {
        net.minecraft.world.entity.LivingEntity master = masterOf(maid, level);
        return master != null && standsOn(master, pos);
    }

    /**
     * 就给这块续命，而不是只认"脚下那一格"。
     * 需求原文："将主人站在方块上采用和女仆同款的刷新机制。"
     * 女仆那一侧一直是「站在上面 **或** 靠近半径内」两条（早期内部二百零七防摔口径），
     * 主人只有前一条：他站在 1 格宽桥的边缘、或刚抬脚走到下一格、或站在桥头略偏的位置时，
     * 正在承重的那块已经不在"脚下/脚下一格"的严格口径里 → 计时继续走 → 3 秒后
     * 脚下抽空（反馈："站的时间太久还是会掉下去"）。同款之后，主人走在桥上 = 沿路的 桥体一路续命，真正走远（>半径或高度差超出）才开始回收。 只对 refreshOnOwnerStand 的实例生效；维度/存活/主人存在性与 masterOnBlock 同一套前置。
     */
    private boolean masterNearBlock(EntityMaid maid, ServerLevel level, BlockPos pos) {
        net.minecraft.world.entity.LivingEntity master = masterOf(maid, level);
        return master != null && nearBlock(master, pos);
    }

    /** 主人解析（两处共用）：refreshOnOwnerStand 关 / 女仆不在 / 主人不在同维度 → null */
    private net.minecraft.world.entity.LivingEntity masterOf(EntityMaid maid, ServerLevel level) {
        if (!this.refreshOnOwnerStand || maid == null) {
            return null;
        }
        net.minecraft.world.entity.LivingEntity master;
        try {
            master = maid.m_269323_(); // 绑定女仆的主人（玩家）
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PlacedBlockTracker", ignored);
            return null;
        }
        if (master == null || !master.m_6084_() || master.m_9236_() != level) {
            return null;
        }
        return master;
    }

    /**
     * 销毁一个到期方块并回收：owner 非 null → 掉落物全塞她背包（跨维度也能塞，
     * 由调用方按"同维度"决定传不传；背包满/塞不下 → 落地）；owner null → 落地。
     * 玩家替换过的方块不误破坏（blockId 比对，同旧口径）。
     */
    private static void destroyAndReclaim(ServerLevel level, BlockPos pos, Mark mark,
                                          EntityMaid owner) {
        PlacedMarkNetworking.noteRemove(level, pos); // 早期内部一千〇六：描边同步（撤——含"被玩家换过"这档）
        BlockState state = level.m_8055_(pos);
        if (state.m_60795_()) {
            return;
        }
        ResourceLocation cur = ForgeRegistries.BLOCKS.getKey(state.m_60734_());
        if (!mark.blockId().isEmpty() && cur != null && !mark.blockId().equals(cur.toString())) {
            return; // 玩家已替换，尊重改动
        }
        level.m_46796_(2001, pos, Block.m_49956_(state));
        java.util.List<ItemStack> drops = reclaimDrops(state, level, pos);
        // ---- 早期内部-dbg 探针（查完删掉） ----
        String __probeKey = owner == null ? "-" : ("maid." + owner.m_20148_());
        String __probeC0 = owner == null ? "-" : com.maidsmart.tool.MaidBuildBlockFilter.probeCounts(owner.getAvailableBackpackInv(), owner.getHandsInvWrapper());
        boolean handed = false;
        if (owner != null && !drops.isEmpty()) {
            try {
                // 跨维度回收：直接操作女仆背包（IItemHandler 与位置无关）
                // 早期内部【落点=她真正装得下的格子】——旧版塞 getMaidInv()（原始 36 格）：
                // 她的前 12/24 格一满，回收的方块就写进"背包等级之外"的格子，玩家界面里
                // 看不见（实测：小背包女仆收的 20 个铜锭躺在第 12 格）。现在按背包等级截。
                IItemHandler inv = owner.getAvailableBackpackInv();
                for (ItemStack stack : drops) {
                    if (stack.m_41619_()) {
                        continue;
                    }
                    ItemStack remain = net.minecraftforge.items.ItemHandlerHelper
                            .insertItemStacked(inv, stack, false);
                    if (!remain.m_41619_()) {
                        // 早期内部六百三十六：她自己的背包满了，先试她身上的"额外容器"
                        // （饰品栏里的精妙背包 / 旅行者背包，见 MaidExtraContainer）
                        remain = com.maidsmart.tool.MaidExtraContainer.overflow(owner, remain);
                    }
                    if (!remain.m_41619_()) {
                        // 背包满：落地（原版 popResource）
                        Block.m_49840_(level, pos, remain);
                    }
                }
                handed = true;
            } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("PlacedBlockTracker", ignored);
            }
        }
        if (!handed && !drops.isEmpty()) {
            for (ItemStack stack : drops) {
                Block.m_49840_(level, pos, stack);
            }
        }
        level.m_7731_(pos, net.minecraft.world.level.block.Blocks.f_50016_.m_49966_(), 3);
    }

    /**
     * 早期内部五百九十八【回收要"整体还她"，不能按挖掘掉落表打折】。
     * 旧版回收走 {@code Block.getDrops}——那是**挖掘口径**：萤石→萤石粉、草方块→泥土、
     * 石头→圆石、树叶→树苗/木棍、黏土→黏土球、矿石→原矿……可这些方块是女仆**从自己背包里
     * 拿出来垫的**（搭路 / 搭高 / 战斗垫脚 / 深井挖矿），她放下去的本来就是一件件"物品"，
     * 回收时理应把**那件物品**原样还她。反馈原文："回收方块的时候是整体回到女仆的背包，
     * 但是我发现在搭建萤石的时候会掉落萤石粉。" 现在：方块有对应物品（{@code Block.asItem()}，SRG m_5456_）就还 1 个该物品本身； 只有**没有物品形式**的方块（水/岩浆/火/红石线/耕地/茎这些）才回退原版掉落表 （红石线→红石粉之类本来就得靠掉落表，见 BlueprintLib.BLOCK_ITEM_OVERRIDES 同一口径）。 不会凭空生料：这些方块是女仆先扣了自己 1 个物品才放下去的，回收只是把它还回去。
     */
    public static java.util.List<ItemStack> reclaimDrops(BlockState state, ServerLevel level, BlockPos pos) {
        try {
            net.minecraft.world.item.Item item = state.m_60734_().m_5456_();
            if (item != null && item != net.minecraft.world.item.Items.f_41852_) {
                return java.util.List.of(new ItemStack(item));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PlacedBlockTracker", ignored);
        }
        return Block.m_49869_(state, level, pos, null);
    }

    /**
     * 旧实现用 levelEvent 3001 + Block.m_49956_(state)（Block id）——客户端
     * LevelEvent handler 对 3001 的附加数据按【BlockState id】走的是原版注释/
     * 事件路径，mod 环境下 id 与注册表错位会被解析成无关音效（玩家听成"咆哮"）。
     * 改为服务端直接 playSound：取方块自身 SoundType 的放置音效
     * （m_56777_ = getPlaceSound），音量/音调按原版 BlockItem 放置公式
     * （(volume+1)/2, pitch*0.8）——与玩家放方块完全一致。
     */
    public static void placeSound(net.minecraft.server.level.ServerLevel level,
                                  net.minecraft.core.BlockPos pos,
                                  net.minecraft.world.level.block.Block block) {
        net.minecraft.world.level.block.state.BlockState state = block.m_49966_();
        net.minecraft.world.level.block.SoundType st = state.m_60827_();
        level.m_5594_(null, pos, st.m_56777_(), net.minecraft.sounds.SoundSource.BLOCKS,
                (st.m_56773_() + 1.0f) / 2.0f, st.m_56774_() * 0.8f);
    }

    /** 兼容旧调用：某位置附近是否有活的女仆（旧 supportsAnyMiner/supportsBridger 判定保留用） */
    public static boolean anyMaidStanding(ServerLevel level, BlockPos pos,
                                          Predicate<EntityMaid> filter) {
        for (EntityMaid m : level.m_45976_(EntityMaid.class,
                new net.minecraft.world.phys.AABB(pos).m_82400_(2.0))) {
            if (!m.m_6084_() || !filter.test(m)) {
                continue;
            }
            BlockPos feet = m.m_20183_();
            if (feet.m_7949_().equals(pos) || feet.m_7918_(0, -1, 0).m_7949_().equals(pos)) {
                return true;
            }
        }
        return false;
    }
}
