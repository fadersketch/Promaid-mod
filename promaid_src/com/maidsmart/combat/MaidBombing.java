package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.config.MaidSmartConfig;
import net.minecraftforge.items.IItemHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.FireChargeItem;
import net.minecraft.world.item.FlintAndSteelItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ── 需求原文 ──
 * "当包内同时存在黑耀石/基岩，末地水晶时，在空袭近战攻击打出后再次起飞之前加几步：放置一块
 * 黑耀石→在黑耀石上放置末地水晶。这个末地水晶固定 0.5 秒之后爆炸。如果判定下来方块和末地
 */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = "promaid")
public final class MaidBombing {

    private MaidBombing() {
    }

    /* ==================== 配置 ==================== */

    /* ==================== 物品（按注册名找，不写 SRG 字段名） ==================== */

    /* ==================== 状态 ==================== */

    /** 四类炸弹的爆炸参数（同一批原版反编译数字） */
    enum Kind {
        CRYSTAL("末地水晶", 6.0F, false),
        ANCHOR("重生锚", 5.0F, true),
        BED("床", 5.0F, true),
        TNT("TNT", 4.0F, false);

        final String cn;
        final float power;
        final boolean fire;

        Kind(String cn, float power, boolean fire) {
            this.cn = cn;
            this.power = power;
            this.fire = fire;
        }
    }

    /** 近战轰炸的分步相位（step 0 放方块 / step 1 放水晶或充能 → 交还链路） */
    static final class Phase {
        final Kind kind;
        final EntityMaid maid;
        /** 早期内部五百九十二：相位改由服务端 tick 统一驱动 → 自己记住维度与目标 */
        final ServerLevel level;
        final LivingEntity target;
        /**
         * 早期内部五百九十九【目标死了也把这一轮走完】：她这一轮要"贴在哪一格"放炸弹。
         *
         * 目标还活着时每拍刷新；目标一死就冻结在它最后站的那一格——收翅猛击常常就是致命一击，
         * 旧版一见 {@code !target.isAlive()} 就整段回滚，于是近战空袭**从来看不到她放重生锚**
         *（实测：`tryStartMelee=true` → 目标死 → 下一拍 `isBombing=false`、附近重生锚 0）。
         */
        BlockPos targetPos;
        final long start;
        int step;
        /** 上一步发生的时刻（gameTime）：用来在"放方块"与"挂水晶/充能"之间留可见间隔 */
        long stepAt;
        BlockPos spot;
        /** 这一步正在用的那件东西：副手短暂举起它做动作（{@link BombPose}） */
        ItemStack display;
        final List<BlockPos> placed = new ArrayList<>(2);
        final List<Block> placedBlock = new ArrayList<>(2);

        Phase(Kind kind, EntityMaid maid, ServerLevel level, LivingEntity target, long start) {
            this.kind = kind;
            this.maid = maid;
            this.level = level;
            this.target = target;
            this.targetPos = target == null ? null : target.m_20183_();
            this.start = start;
        }
    }

    /** 待起爆的一发 */
    static final class Bomb {
        final ServerLevel level;
        final EntityMaid maid;
        final Entity entity;
        final BlockPos pos;
        final List<BlockPos> placedPos;
        final List<Block> placedBlock;
        final Kind kind;
        final long due;
        /** 起爆那一刻副手要亮一下的那件东西（早期内部五百九十一："好像真的打了一下水晶/重生锚"） */
        final ItemStack display;
        /**
         * 【早期内部一千〇六十】压缩盒一次放多枚（同格叠放 / 并排重生锚）：
         * 同 tick 连炸会撞上原版受击无敌帧，第二炸起全被吞成 0 伤害。
         * 这一档在每一炸前清一次无敌帧，让每一枚按自己的威力结算。
         */
        final boolean burst;
        /**
         * 【早期内部一千〇六十一】本 tick 已由“批次预拆”主动 {@code discard} 的实体。
         * 预拆之后 {@code isAlive()} 必为 false，主循环不能把它当成“半路被 /kill”作废。
         */
        boolean disarmedForBatch;

        Bomb(ServerLevel level, EntityMaid maid, Entity entity, BlockPos pos,
             List<BlockPos> placedPos, List<Block> placedBlock, Kind kind, long due, ItemStack display) {
            this(level, maid, entity, pos, placedPos, placedBlock, kind, due, display, false);
        }

        Bomb(ServerLevel level, EntityMaid maid, Entity entity, BlockPos pos,
             List<BlockPos> placedPos, List<Block> placedBlock, Kind kind, long due, ItemStack display,
             boolean burst) {
            this.level = level;
            this.maid = maid;
            this.entity = entity;
            this.pos = pos;
            this.placedPos = placedPos;
            this.placedBlock = placedBlock;
            this.kind = kind;
            this.due = due;
            this.display = display;
            this.burst = burst;
        }
    }

    /**
     * 早期内部五百九十【追踪弹】：反馈「TNT 会朝着目标的方向飞行（只更改方向，速度不变）
     * 直到爆炸」——记住初速度大小，每 tick 把方向朝目标掰一点（所以是"拐弯"不是"加速"）。
     * 早期内部五百九十一改：只追 cfgTntTrackTicks（早期内部九百八十九起默认 20 tick = 1 秒）、每 tick
     * 最多转 {@link #TRACK_TURN_DEG} 度——旧版每 tick 硬掰到正指目标，反馈"太鬼畜"；现在是
     * 一小段平滑弧线，到点即撒手。
     * 早期内部九百八十九【物理体积】：这条记录不管追踪开关都登记（只要她还扔 TNT）——每 tick 用
     * 「上一 tick 位置 → 这一 tick 位置」扫掠线撞一遍路上的敌人，撞上就把引信归 1（当 tick 在
     * 接触点引爆）；旧版 TNT 沿弹道**穿过**敌人，近身/移动目标上"扔偏"很常见。
     */
    static final class Homing {
        final ServerLevel level;
        final PrimedTnt tnt;
        final LivingEntity target;
        /** 扔这一发的女仆（命中判定要用她的任务 / 敌我口径） */
        final EntityMaid maid;
        /** 初速度大小（格/tick）：每 tick 只改方向，这个值保持不变 */
        final double speed;
        /** 追踪截止时刻（gameTime）：到点就撒手（只停转向，不停止撞人监看） */
        final long until;
        /** 追踪总开关：false = 只做物理体积监看，不掰方向 */
        final boolean track;
        /** 这条监看的失效时刻：引信早该走完还没炸（区块卸载等）就作废，防表泄漏 */
        final long expire;
        /** 上一 tick 的位置：命中判定用的扫掠线段起点 */
        double lx;
        double ly;
        double lz;

        Homing(ServerLevel level, EntityMaid maid, PrimedTnt tnt, LivingEntity target, double speed,
               boolean track, long until, long expire) {
            this.level = level;
            this.maid = maid;
            this.tnt = tnt;
            this.target = target;
            this.speed = Math.max(0.2, speed);
            this.track = track;
            this.until = until;
            this.expire = expire;
            this.lx = tnt == null ? 0.0 : tnt.m_20185_();
            this.ly = tnt == null ? 0.0 : tnt.m_20186_();
            this.lz = tnt == null ? 0.0 : tnt.m_20187_();
        }
    }

    private static final List<Reclaim> RECLAIMS = new ArrayList<>();

    private static final class Reclaim {
        final ServerLevel level;
        /**
         * 回收进谁的背包（早期内部五百九十一：底座变成物品还给她）。**存 UUID、不存实体**：
         * 早期内部六百七十——旧版抓着 10 秒前那个 {@code 女仆基类} 引用，她若在这 10 秒里
         * 被卸载重载 / 收进魂符再放出（都是**另一个对象**），回收的物品就塞进一个已经不在
         * 世界里的旧对象里 = 凭空消失。现在每次回收按 UUID 重新解析（口径同
         * {@code PlacedBlockTracker.findMaid}）。null = 没记到人 → 那一块就地撤掉、不回背包。
         */
        final UUID maidId;
        final List<BlockPos> pos;
        final List<Block> block;
        final long due;
        /** "这一条还在等"只记一条日志（区块没加载 / 她不在世界里），不刷屏 */
        boolean noted;

        Reclaim(ServerLevel level, UUID maidId, List<BlockPos> pos, List<Block> block, long due) {
            this.level = level;
            this.maidId = maidId;
            this.pos = pos;
            this.block = block;
            this.due = due;
        }
    }

    /**
     * 排一次"到期回收"：延迟秒数取自配置（默认 10 秒）。0 = 起爆时立刻回收（旧行为）。
     *
     * 早期内部五百九十一：回收的**归属**变了——黑曜石/基岩底座不再是"直接抹掉"，
     * 而是变成物品**塞回女仆背包**（{@link #returnBlockItem}）；
     * 早期内部五百九十三：背包满时改为**掉在她脚下**（掉落物），与挖矿 / 搭路同一口径。
     */
    static void scheduleReclaim(ServerLevel level, EntityMaid maid, List<BlockPos> pos,
                                       List<Block> block) {
        if (level == null || pos == null || block == null || pos.isEmpty()) {
            return;
        }
        int seconds = Math.max(0, BombConfig.cfgReclaimSeconds());
        if (seconds <= 0) {
            BombPlacement.removePlaced(level, pos, block, maid, false);
            return;
        }
        if (maid == null) {
            // 早期内部六百七十：没记到人就不登记——回收的最后一步是"把方块变成物品还她"，
            // 没有她这一块**就地撤掉 = 材料凭空消失**（旧版这条路上是"方块留在世界里"）。
            // 宁可留着让人捡，也不静默吃掉。日志里说清楚，便于排查。
            log("底座回收没记到人（找不到她）→ 这一块留在世界里，不撤也不还");
            return;
        }
        if (RECLAIMS.size() >= MAX_RECLAIMS) {
            log("底座回收表已满（" + MAX_RECLAIMS + " 条）→ 这一块不再登记，它会留在世界里");
            return;
        }
        RECLAIMS.add(new Reclaim(level, maid.m_20148_(), pos, block,
                level.m_46467_() + seconds * 20L));
    }

    /**
     * 正在推进的轰炸相位：**女仆 → (链路 → 相位)**。
     * 水晶 → 重生锚 → 床 取第一个材料齐的——**只要她带着末地水晶，重生锚和床就永远轮不到**
     *（反馈原文："在女仆同时可以放 TNT 和末影水晶时，重生锚和床的链路会被吞掉。也就是说此时
     * 女仆只会扔 TNT 和放末影水晶，压根不会去放重生锚。我认为它的优先级应和放末影水晶是一样的。
     * 两者可以同时启动。"）。现在一条链路一个相位、各走各的步骤与间隔，
     * 同一次攻击里**材料齐的几段可以同时起手**（最多三段）。
     */
    static final Map<UUID, EnumMap<Kind, Phase>> PHASE = new HashMap<>();
    static final Map<UUID, Long> TNT_NEXT = new HashMap<>();
    /**
     * 早期内部九百九十五【三条链路分开 · 爆点静置】：上一发没落停之前不起手下一段 / 不追投 TNT
     *（女仆 UUID → 可释放时刻）——放置类起手记 +2 秒、TNT 离手记 +3 秒（引信 + 1 秒落停）。
     * 三炸不再同秒释放，避免"第一炸把目标掀翻、其余两段全部打空"。
     */
    static final Map<UUID, Long> SETTLE_NEXT = new HashMap<>();
    /** 放置类（水晶 / 重生锚 / 床）起手后的静置窗（tick） */
    static final long SETTLE_PLACE_TICKS = 40L;
    /** TNT 离手后的静置窗（tick）：引信 2 秒 + 1 秒落停 */
    static final long SETTLE_TNT_TICKS = 60L;
    /**
     * 早期内部五百九十二：整条轰炸链路的最短间隔下限（女仆 → 链路 → 下次可起手的 gameTime）。
     *
     * 早期内部六百：从"每只女仆一条"细化成"**每只女仆、每条链路各一条**"——三段并行之后，
     * 若还共用一条下限，先起手的把下限顶掉就等于又把其它两段吞了（正好是要修的那个毛病）。
     */
    private static final Map<UUID, EnumMap<Kind, Long>> BOMB_NEXT = new HashMap<>();
    static final List<Bomb> PENDING = new ArrayList<>();
    /** 早期内部五百九十：攻击链路收尾登记的「待投放」（女仆 UUID → 登记时刻） */
    static final Map<UUID, Long> TNT_ARMED = new HashMap<>();
    /** 追踪中的 TNT（引信期间每 tick 把方向掰向目标；只改方向、不改速度） */
    static final List<Homing> HOMING = new ArrayList<>();
    /** 「待投放」的有效期（tick）：挂这么久还没投出去就作废，免得留一发陈年老弹 */
    static final long ARMED_TIMEOUT = 200L;
    /** 早期内部五百九十一：追踪时每 tick 最多转这么多度（限转角 = 平滑弧线，不是瞬间折向） */
    private static final double TRACK_TURN_DEG = 5.0;
    /** 同上（弧度） */
    static final double TRACK_TURN_RAD = Math.toRadians(TRACK_TURN_DEG);
    /** 动作姿势：副手举起那件东西的时长（tick）——放置/充能/投掷 10（0.5 秒） */
    static final int BOMB_POSE_TICKS = 10;
    /** 动作姿势：起爆那一记挥臂的时长（tick） */
    static final int BLAST_POSE_TICKS = 8;
    /** 相位最长存活（tick）：超了当陈旧状态丢掉（防"打到一半目标没了"留下的尾巴） */
    private static final long PHASE_TIMEOUT = 100L;
    static final int MAX_PENDING = 256;
    /** 到期回收表上限（条，早期内部六百七十）：旧版与待起爆共用 {@link #MAX_PENDING}（256），
     *  满了就**静默丢弃**——那一块底座从此不回收、物品也不还她；而"她飞远、区块卸载"会让条目
     *  留得比较久。单给一档，并且溢出时说话（见 {@link #scheduleReclaim}）。 */
    static final int MAX_RECLAIMS = 1024;
    /** 待起爆列表里一条最长挂多久（tick）：跨过这个数还没炸（区块没加载等）就丢掉，防泄漏 */
    static final long BOMB_TIMEOUT = 1200L;

    /** 本轮结束/女仆消失时清掉相位（待起爆的那几发照旧自己炸，不跟着清） */
    public static void forget(UUID maidId) {
        if (maidId == null) {
            return;
        }
        rollbackPhase(maidId);
        TNT_NEXT.remove(maidId);
        BOMB_NEXT.remove(maidId);

        TNT_ARMED.remove(maidId);
        SETTLE_NEXT.remove(maidId);
        SKIP_DIAG.remove(maidId);
    }

    public static void clearAll() {
        PHASE.clear();
        TNT_NEXT.clear();
        BOMB_NEXT.clear();
        PENDING.clear();
        RECLAIMS.clear();

        TNT_ARMED.clear();
        SETTLE_NEXT.clear();
        HOMING.clear();
        SKIP_DIAG.clear();
        HINT_CD.clear(); // 早期内部五百九十四：气泡限频表（forget 不清它，见字段注释）
        HINT_LAST.clear();
        BombPose.clearAll(); // 早期内部五百九十一：动作姿势的表也一并清（尽量当场把原副手物品还回去）
        MaidTntBlastGuard.clearAll(); // 早期内部六百〇七：模组 TNT 的登记表（跨存档/重载不留死 id）
        combatScanTick = 0;
    }

    /**
     * 硬清某个女仆的相位：能还就把**已放下的方块原物还她**（照 rollback 的口径）。
     * 在世界里了（空袭行为每次收尾都走 forget，所以这个漏点相当常见）。
     */
    /**
     * 硬清某个女仆的相位：能还就把**已放下的方块原物还她**（照 rollback 的口径）。
     * 在世界里了（空袭行为每次收尾都走 forget，所以这个漏点相当常见）。
     */
    private static void rollbackPhase(UUID maidId) {
        EnumMap<Kind, Phase> map = PHASE.remove(maidId);
        if (map == null) {
            return;
        }
        for (Phase ph : map.values()) {
            if (ph != null && ph.level != null) {
                try {
                    BombPlacement.rollback(ph.level, ph);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
                }
            }
        }
    }

    /**
     * <ol>
     *   <li><b>先删条目、后干活</b>：{@code ri.remove()} 写在 {@code removePlaced} <b>之前</b>，
     *       而整段只有一个 try/catch。飞远之后那块底座所在的区块早已卸载（她的区块票跟着她
     *       本人飞走），{@code level.getBlockState(pos)} 于是走
     *       {@code Level.getChunkAt} → {@code getChunk(…, requireChunk=true)}（javap 实证：
     *       {@code LevelReader.m_46819_} 里就是 {@code iconst_1}）——轻则在 tick 里<b>同步强制 加载一片地形</b>，重则加载失败直接抛 {@code IllegalStateException} （{@code ServerChunkCache.m_8421_} 的失败分支 / "No chunk holder after ticket has been added"）。一旦抛了，条目已经没了 → 这一块<b>永久失收</b>、物品也回不到她背包； 同一次异常还会连带跳过<b>同一个 tick 后面的起爆处理</b>。</li> <li><b>抓着 10 秒前的实体引用</b>：见 {@link Reclaim#maidId}。</li> <li><b>登记表满了静默丢</b>：见 {@link #MAX_RECLAIMS}。</li> </ol> 现在的口径：<b>那块底座所在的区块还没加载 / 她不在世界里的任何维度 → 这一条留着、 下一 tick 再试</b>（不在 tick 里强制加载地形，也不把物品塞给一个已经不在世界里的旧 对象）；真的动手了才把条目撤掉；每条各自 try/catch，一条出问题不牵连同 tick 的起爆 与邻条。日志搜「底座回收再等等」/「回收底座」。
     */
    private static void tickReclaims() {
        for (Iterator<Reclaim> ri = RECLAIMS.iterator(); ri.hasNext(); ) {
            Reclaim r = ri.next();
            if (r.level == null) {
                ri.remove();
                continue;
            }
            long now;
            try {
                now = r.level.m_46467_();
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
                ri.remove(); // 关卡对象已经不可用，这一条没意义了
                continue;
            }
            if (now < r.due) {
                continue;
            }
            try {
                EntityMaid maid = findMaid(r.level, r.maidId);
                if (r.maidId != null && maid == null) {
                    noteWaiting(r, "她不在世界里的任何维度（魂符收起 / 区块卸载）→ 留着，等她回来再还她背包");
                    continue;
                }
                if (!BombPlacement.removePlaced(r.level, r.pos, r.block, maid, true)) {
                    noteWaiting(r, "那块底座所在的区块还没加载 → 留着，等它加载了再收（不在 tick 里强制加载地形）");
                    continue;
                }
                ri.remove();
                // 走到这里 maid 一定不是 null（上一条路已经拦掉"没记到人"），仍留一手防御
                String who = maid == null ? "世界（没记到人）"
                        : com.maidsmart.tool.PromaidLog.nameOf(maid) + " 的背包";
                log("回收底座 " + r.pos.size() + " 格 → 还回 " + who);
            } catch (Throwable t) {
                log("回收底座异常（这一条留到下一 tick 再试）：" + t);
            }
        }
    }

    /** "这一条还在等"只记一条日志（第一句已经把原因说清，够排查了；同一块底座不刷屏） */
    private static void noteWaiting(Reclaim r, String why) {
        if (!r.noted) {
            r.noted = true;
            log("底座回收再等等：" + why);
        }
    }

    /**
     * 早期内部六百七十：按 UUID 找这只女仆（先同一维度，再跨维度——她可能已经换了维度）。
     *
     * 口径同 {@code PlacedBlockTracker.findMaid}：<b>任何维度在线且活着即算</b>；找不到
     * （被魂符收起 / 区块卸载 / 已删除）返回 null，调用方据此把回收<b>留着</b>——绝不把
     * 物品塞给一个已经不在世界里的旧对象（那等于物品凭空消失）。
     */
    private static EntityMaid findMaid(ServerLevel level, UUID id) {
        if (level == null || id == null) {
            return null;
        }
        try {
            if (level.m_8791_(id) instanceof EntityMaid m && m.m_6084_()) {
                return m;
            }
            net.minecraft.server.MinecraftServer server = level.m_7654_();
            if (server != null) {
                for (ServerLevel lvl : server.m_129785_()) {
                    if (lvl == level) {
                        continue;
                    }
                    if (lvl.m_8791_(id) instanceof EntityMaid m2 && m2.m_6084_()) {
                        return m2;
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
        }
        return null;
    }

    /**
     * 早期内部六百七十【炸弹半路作废，底座也要还她】：把这一发已经放进世界的底座按口径收尾。
     * 起爆那一刻（{@link BombExplosion#detonate}）与"这一发作废"的那三条路共用这一份定义。
     * <b>那块已经放进世界的黑曜石就永远留在地上了</b>——既不回收、也不还她。
     * 口径照 detonate 那一处：水晶链路 → 登记到期回收（回她背包）；重生锚 / 床 → 直接撤掉
     * （它们自己那一炸就把方块消耗掉了，回背包等于放一次白拿一个重生锚）。
     */
    static void settleBase(Bomb b) {
        if (b == null || b.placedPos == null || b.placedBlock == null) {
            return;
        }
        if (b.kind == Kind.CRYSTAL) {
            scheduleReclaim(b.level, b.maid, b.placedPos, b.placedBlock);
        } else {
            BombPlacement.removePlaced(b.level, b.placedPos, b.placedBlock, null, false);
        }
    }

    static void log(String msg) {
        com.maidsmart.tool.PromaidLog.log("空袭轰炸", msg);
    }

    /* ==================== 近战轰炸：起手 ==================== */

    /**
     * 猛击命中之后调用（在 endSmash 之前）。true = 本 tick 起手成功、由轰炸相位接管；
     * 材料不齐 / 已在本段里 → false（原链路照旧：再次起飞）。
     *
     * 早期内部六百【三段并行】→ 早期内部九百九十五【三条链路分开】改口径：材料齐的多段不再
     * 同时起手——一拍只起最先就绪的一段（其余段等静置窗过去再在下一拍排队），三炸不再同秒
     * 释放（旧需求"两者可以同时启动"由本条取代：一炸把目标掀翻会让其余两段全部打空）。
     */
    public static boolean tryStartMelee(ServerLevel level, EntityMaid maid, LivingEntity target) {
        try {
            if (level == null || maid == null || target == null || !BombConfig.cfgAnyPlacement()) {
                return false;
            }
            // R1788：6~8 段临时切 1~3 段姿态或格挡停手期间不摆 TNT / 末地水晶 / 重生锚 / 床
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel styleAngel
                    && (styleAngel.isDuelStyleActive() || styleAngel.duelAttackPaused())) {
                return false;
            }
            // 【早期内部一千〇六十】重锤 + 风弹档：炸弹等这一记猛击**真的落地命中**之后再放。
            // 否则 TNT / 水晶会在她起跳途中把目标掀飞，重锤砸空。非重锤档不受影响。
            if (!MaidMaceSmashBehavior.bombingAllowed(maid)) {
                return false;
            }

            // 早期内部五百九十：傀儡模式（第三方玩法 Modular Golems 的「傀儡师」）期间
            // 不介入——轰炸也是本模组的战术，那个模式要的是原汁原味的傀儡装配玩法
            if (com.maidsmart.compat.MaidModeCompat.isSuspended(maid)) {
                return false;
            }

            // 早期内部六百六十一【扫帚模式：不放放置类战术】她骑在扫帚上，只有主手武器在打。
            // 放置那条链路（本方法 / BombTntTick 的战斗扫描 / 相位机）只看"任务是不是战斗类"，
            // 全程没有 isPassenger 判定——她飞在天上照样会起手放水晶/重生锚/床（源码实证）。
            // 手册里那句「扫帚模式下不能放 TNT / 末地水晶 / 重生锚 / 床」要成立，就必须真拦一道。
            // 判据在 MaidBroomKit.forbidsBombing（= 任务是扫帚模式），一处定义、三处调用。
            if (com.maidsmart.combat.MaidBroomKit.forbidsBombing(maid)) {
                return false;
            }
            // 早期内部七百四十七【投弹安全高度】：骑飞行载具（基洛夫等）时，先爬到
            // "比目标高 N 格"（默认 20）再起手放置链路（末地水晶 / 重生锚 / 床都是就地放的，
            // 贴地放等于把自己圈进爆心）。按住时直接返回 false —— 与"材料不齐"同一条出口，
            // 所以不写 BOMB_NEXT、不占冷却，下一拍她爬到位自然起手。
            // 非飞行载具 / 关掉这道闸 / 安全高度填 0 → 恒 false，行为与旧版一字不差。
            if (com.maidsmart.combat.MaidAirCombat.holdDropForStandoff(maid, target)) {
                return false;
            }
            UUID id = maid.m_20148_();
            long now = level.m_46467_();
            EnumMap<Kind, Phase> running = PHASE.get(id);
            if (running != null) {
                // 陈旧相位（超时）先丢掉：它自己那一轮已经不成立了
                for (Iterator<Phase> it = running.values().iterator(); it.hasNext(); ) {
                    Phase ph = it.next();
                    if (now - ph.start >= PHASE_TIMEOUT) {
                        it.remove();
                    }
                }
                if (running.isEmpty()) {
                    PHASE.remove(id);
                }
            }
            // 早期内部五百九十二【最短间隔】+ 早期内部六百【按段各算】：一次挥砍放一枚会在几秒内
            // 烧光她的材料，所以每段各有一条下限（默认 200 tick = 10 秒，面板「轰炸最短间隔」可调）。
            // 缺料那一下**不占用**间隔（没起手的段不写 BOMB_NEXT）。
            List<Kind> ready = readyKinds(level, maid, id, now, running);
            // R1823：7 格手长只限制黑曜石底座——只有末地水晶段（先放黑曜石）按目标距离
            // 起手；重生锚 / 床不再受这个距离限制。落点侧由 BombPlacement 复核底座。
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel reachAngel) {
                for (Kind placement : new Kind[]{Kind.CRYSTAL}) {
                    if (ready.contains(placement)
                            && !com.maidsmart.angel.AngelRangeLimits.withinReach(
                                    reachAngel.m_20185_() - target.m_20185_(),
                                    reachAngel.m_20186_() - target.m_20186_(),
                                    reachAngel.m_20189_() - target.m_20189_())) {
                        ready.remove(placement);
                    }
                }
            }
            if (ready.isEmpty()) {
                return false; // 一段都起不来：跳过（需求："判定没有就会直接跳过"）
            }
            EnumMap<Kind, Long> next = BOMB_NEXT.computeIfAbsent(id, k -> new EnumMap<>(Kind.class));
            boolean started = false;
            for (Kind kind : ready) {
                if (running != null && running.containsKey(kind)) {
                    continue; // 这一段还在飞，不重复起手
                }
                // 早期内部九百九十五【三条链路分开】：一拍只起一段（旧版 早期内部六百 是"材料齐的
                // 各段同时起手"）——起完这一段就停，其余段等静置窗（SETTLE_NEXT）过去再在
                // 下一拍排队；防止三炸同秒释放（一炸把目标掀翻、其余两段全部打空）。
                PHASE.computeIfAbsent(id, k -> new EnumMap<>(Kind.class))
                        .put(kind, new Phase(kind, maid, level, target, now));
                next.put(kind, now + BombConfig.cfgBombInterval());
                SETTLE_NEXT.put(id, now + SETTLE_PLACE_TICKS);
                started = true;
                break;
            }
            return started;
        } catch (Throwable t) {
            log("起手异常：" + t);
            return false;
        }
    }

    /**
     * 这一步可以起手的链路（顺序：水晶 → 重生锚 → 床；维度不合适的跳过那一段），
     * 并顺手把"没开成的原因"记进日志（重生锚那一段仍然照 早期内部五百九十四 的口径）。
     *
     * 早期内部六百：从"返回第一个"改成"返回全部可以起的"——{@code running} 里已经在飞的
     * 那几段由调用方排除，所以这里只判"材料 / 维度 / 间隔"。
     */
    private static List<Kind> readyKinds(ServerLevel level, EntityMaid maid, UUID id, long now,
                                         EnumMap<Kind, Phase> running) {
        List<Kind> out = new ArrayList<>(3);
        // 早期内部九百九十五【三条链路分开】：上一发还没落停（静置窗内）时不起手任何新段——
        // 静默返回（不落"轰炸跳过"诊断日志，这不是缺料）。
        Long settle = SETTLE_NEXT.get(id);
        if (settle != null && now < settle) {
            return out;
        }
        EnumMap<Kind, Long> next = BOMB_NEXT.get(id);
        // R1684：被风灵击落期间只允许 TNT（水晶/锚/床都不起手）；受潮期间禁用末影水晶/重生锚
        com.maidsmart.angel.EntityBulletAngel duelAngel =
                maid instanceof com.maidsmart.angel.EntityBulletAngel a ? a : null;
        boolean stunBlock = duelAngel != null && duelAngel.isStunned();
        boolean wetBlock = duelAngel != null && duelAngel.isWet();
        // ① 末地水晶（黑曜石 / 基岩底座）
        if (!stunBlock && !wetBlock && BombConfig.cfgCrystal()
                && BombItems.has(maid, BombItems.ID_END_CRYSTAL) && BombItems.has(maid, BombItems.ID_OBSIDIAN, BombItems.ID_BEDROCK)
                && !onCooldown(next, Kind.CRYSTAL, now)) {
            out.add(Kind.CRYSTAL);
        }
        // ② 重生锚（需要 1 颗萤石当引信；维度闸见 explodesHere）
        boolean anchorReady = !stunBlock && !wetBlock && BombConfig.cfgAnchor()
                && explodesHere(level, Kind.ANCHOR)
                && BombItems.has(maid, BombItems.ID_RESPAWN_ANCHOR)
                && (!BombConfig.cfgAnchorNeedsGlowstone() || BombItems.has(maid, BombItems.ID_GLOWSTONE));
        if (anchorReady && !onCooldown(next, Kind.ANCHOR, now)) {
            out.add(Kind.ANCHOR);
        } else if (BombConfig.cfgAnchor() && !anchorReady) {
            // ── 早期内部五百九十四【把原因说到玩家脸上】──
            // 第三次反馈"重生锚还是放不下来"，而实测日志（latest.log 搜「空袭轰炸」）里那一行写得
            // 明明白白：她带着重生锚、**缺萤石**。旧版这条原因只落在日志里（玩家不看日志就等于没有），
            // 而且床能顶上时**连日志都不会有**（diagSkip 只在"一条链路都开不了"时才跑）。
            // 现在不管后面是床顶上、还是整条链都没开成，只要重生锚这一段被跳过就记明原因。
            hintAnchorSkip(level, maid);
        }
        // ③ 床（同样走维度闸：主世界 = bedWorks 为 true = 不开放）
        if (!stunBlock && BombConfig.cfgBed() && explodesHere(level, Kind.BED) && BombItems.hasBed(maid)
                && !onCooldown(next, Kind.BED, now)) {
            out.add(Kind.BED);
        }
        if (out.isEmpty() && (running == null || running.isEmpty())) {
            // ── 早期内部五百九十一【为什么没放】：她带着材料却没起手 → 落一条限频日志
            //（latest.log 搜「轰炸跳过」），把"缺哪一件 / 哪条链路被维度闸关掉"写清楚
            //（反馈："重生锚还是放不了"——旧版这一路是**静默**返回 null，谁都看不出原因）
            diagSkip(level, maid);
        }
        return out;
    }

    /** 这一段是不是还在最短间隔里（没有记录 = 没起过 = 不冷却） */
    private static boolean onCooldown(EnumMap<Kind, Long> next, Kind kind, long now) {
        return next != null && now < next.getOrDefault(kind, 0L);
    }

    /** 缺料 / 维度闸诊断的限频表（女仆 → 上次落日志的 gameTime） */
    private static final Map<UUID, Long> SKIP_DIAG = new HashMap<>();

    /** 维度键（诊断用：告诉玩家"哪条链路在这个维度被闸掉了"） */
    private static String dimKey(ServerLevel level) {
        try {
            return String.valueOf(level.m_46472_().m_135782_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
            return "?";
        }
    }

    /** 材料齐但没有可用链路时的限频诊断（每 10 秒最多一条/女仆；她什么都没带就静默） */
    private static void diagSkip(ServerLevel level, EntityMaid maid) {
        try {
            boolean crystal = BombConfig.cfgCrystal() && BombItems.has(maid, BombItems.ID_END_CRYSTAL);
            boolean base = BombItems.has(maid, BombItems.ID_OBSIDIAN) || BombItems.has(maid, BombItems.ID_BEDROCK);
            boolean anchor = BombConfig.cfgAnchor() && BombItems.has(maid, BombItems.ID_RESPAWN_ANCHOR);
            boolean bed = BombConfig.cfgBed() && BombItems.hasBed(maid);
            if (!crystal && !anchor && !bed) {
                return; // 她什么都没带：正常跳过，不刷日志
            }
            long now = level.m_46467_();
            Long last = SKIP_DIAG.get(maid.m_20148_());
            if (last != null && now - last < 200L) {
                return;
            }
            SKIP_DIAG.put(maid.m_20148_(), now);
            StringBuilder sb = new StringBuilder();
            if (crystal || base) {
                sb.append("水晶链路缺").append(base ? "末地水晶" : "黑曜石/基岩").append("；");
            }
            if (anchor) {
                sb.append("重生锚：").append(!BombItems.has(maid, BombItems.ID_GLOWSTONE) && BombConfig.cfgAnchorNeedsGlowstone()
                        ? "缺萤石；"
                        : (anchorWorks(level) ? "本维度不炸（维度闸关，" + dimKey(level) + "）；" : "可选；"));
            }
            if (bed) {
                sb.append("床：").append(bedWorks(level)
                        ? "本维度不炸（维度闸关，" + dimKey(level) + "）；"
                        : "可选；");
                // 早期内部五百九十四：维度闸把床拦下（主世界用床）看着最像 bug，写下来
                if (bedWorks(level)) {
                    hint(level, maid, HINT_BED_DIM);
                }
            }
            // 早期内部五百九十四：重生锚那一段的原因（缺萤石 / 这个维度不炸）同样写下来
            if (BombConfig.cfgAnchor()) {
                hintAnchorSkip(level, maid);
            }
            log(com.maidsmart.tool.PromaidLog.nameOf(maid) + " 轰炸跳过（没有可用链路）：" + sb);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
        }
    }

    /* ============ 早期内部五百九十四起：把"为什么没用重生锚/床"写进日志（五百九十五撤掉气泡） ============ */

    /** 重生锚没开成的两种原因（同一句话不重复记，见 hint） */
    private static final String HINT_ANCHOR_DIM = "本维度重生锚不炸（维度闸）→ 换别的链路";
    private static final String HINT_ANCHOR_GLOW = "缺萤石（重生锚要充能 1 级才会炸）";
    /** 床没开成的原因（维度闸，主世界） */
    private static final String HINT_BED_DIM = "本维度床不炸（维度闸）→ 换别的链路";

    /**
     * 日志的限频（女仆 → 上次时间；女仆 → 上次记的那句）。
     *
     * 注意这两张表**不跟 {@link #forget} 一起清**：空袭行为每次收尾都会调 forget，
     * 一清 60 秒限频就形同虚设（每次轰炸都会再记一遍同一句）。只在 {@link #clearAll} 清。
     */
    private static final Map<UUID, Long> HINT_CD = new HashMap<>();
    private static final Map<UUID, String> HINT_LAST = new HashMap<>();

    /** 同一句话至少隔这么久才再记一次（tick，60 秒） */
    private static final long HINT_CD_TICKS = 1200L;

    /**
     * 重生锚：缺萤石；`——她确实带着重生锚，只是背包里没有那 1 颗萤石（原版 0 级充能右键不炸）。
     * 三种情况：
     * <ul>
     *   <li>她压根没带重生锚 → 什么都不记（不打扰）；</li>
     *   <li>这个维度原版重生锚不会炸（维度闸把它关了）→ 记明是维度的事、不是缺材料；</li>
     *   <li>缺 1 颗萤石 → 记明"往她背包里放 1 颗萤石就好"。</li> </ul> 链路是开着的时候**不记**（真的起手失败另有日志，见 stepBlock 的"放不下"）。
     */
    private static void hintAnchorSkip(ServerLevel level, EntityMaid maid) {
        if (level == null || maid == null || !BombItems.has(maid, BombItems.ID_RESPAWN_ANCHOR)) {
            return;
        }
        if (!explodesHere(level, Kind.ANCHOR)) {
            hint(level, maid, HINT_ANCHOR_DIM);
        } else if (BombConfig.cfgAnchorNeedsGlowstone() && !BombItems.has(maid, BombItems.ID_GLOWSTONE)) {
            hint(level, maid, HINT_ANCHOR_GLOW);
        }
    }

    /** 限频记一句（只进日志；同一句话 60 秒内不重复）。
     *  早期内部五百九十五【气泡删掉】：这一批（五百九十四）加的气泡按要求撤掉——
     *  原因只写日志（搜「轰炸链路没开成」）。 */
    private static void hint(ServerLevel level, EntityMaid maid, String said) {
        if (level == null || maid == null || said == null) {
            return;
        }
        try {
            UUID id = maid.m_20148_();
            long now = level.m_46467_();
            Long last = HINT_CD.get(id);
            if (last != null && now - last < HINT_CD_TICKS && said.equals(HINT_LAST.get(id))) {
                return;
            }
            HINT_CD.put(id, now);
            HINT_LAST.put(id, said);
            log(com.maidsmart.tool.PromaidLog.nameOf(maid) + " 轰炸链路没开成：" + said);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
        }
    }

    /** 下界=false、其余=true（原版 respawn_anchor_works）：重生锚在下界不炸，机制不生效 */
    private static boolean anchorWorks(ServerLevel level) {
        try {
            return net.minecraft.world.level.block.RespawnAnchorBlock.m_55850_(level);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
            return true;
        }
    }

    /**
     * 需求原文："重生锚和床判定收紧，因为其他模组会添加其他的维度。在其他的维度不会爆炸。
     * 必须要检测当前维度，有可以爆炸的代码，才会开放这条链路。"
     * 判据就是**原版 use() 里判断"要不要炸"的那两句**（javap 实证，两树同口径）：
     * <ul>
     *   <li>重生锚：{@link #anchorWorks}（= 维度类型的 respawnAnchorWorks）——**false 才炸**，
     *       下界为 true = 不炸；</li> <li>床：{@link #bedWorks}（= 维度类型的 bedWorks）——**false 才炸**，主世界为 true = 不炸。</li> </ul> 于是数据包 / 其他模组新增的维度只要把这两条写成"能用"，这两条链路就整段不开放—— 不会在"那个维度根本炸不了"的地方硬炸。任何异常一律当作"不能炸"（关链路）。 面板开关「维度闸」关掉 = 回到"只看材料、不看维度"。
     */
    private static boolean explodesHere(ServerLevel level, Kind kind) {
        if (level == null) {
            return false;
        }
        if (!BombConfig.cfgDimensionGuard()) {
            return true;
        }
        try {
            if (kind == Kind.ANCHOR) {
                return !anchorWorks(level);
            }
            if (kind == Kind.BED) {
                return !bedWorks(level);
            }
            return true; // 末地水晶不挑维度：原版哪儿都能放、哪儿都炸
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
            return false;
        }
    }

    /** 主世界=true、下界/末地=false（原版 bed_works）：床在主世界不炸，机制不生效 */
    private static boolean bedWorks(ServerLevel level) {
        try {
            return net.minecraft.world.level.block.BedBlock.m_49488_(level);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
            return true;
        }
    }

    /* ==================== 近战轰炸：分步执行 ==================== */

    /**
     * 轰炸相位推进一次。step 0 放方块；step 1 挂水晶 / 萤石充能 → 排好起爆时间并交还链路。
     *
     * 早期内部五百九十二：它不再由空袭行为调用，而是由 {@link #tickPhases}（服务端 tick）
     * 统一驱动——轰炸因此对所有攻击模式一视同仁（早期内部六百〇三起**远程空袭也算在内**，
     * 见 {@link #tickRangedTnt}）；旧版那道"远程空袭除外"的闸见 {@link #tickCombatTnt} 的注释。
     *
     * 早期内部六百：返回 {@link Result}，**不再自己从相位表里摘自己**——三段并行之后
     * 摘除与"这一段走完了要不要投 TNT"都由驱动器（{@link #tickPhases}）统一处理。
     */
    private enum Result {
        /** 还在这一段的中间（等间隔 / 等下一拍） */
        CONTINUE,
        /** 这一段走完了（已经排好起爆） */
        DONE,
        /** 这一段作废（放不下 / 超时 / 她被傀儡模式接管）——已放下的方块撤回她背包 */
        ABORT
    }

    private static Result tick(Phase ph) {
        if (ph == null || ph.level == null || ph.maid == null || !ph.maid.m_6084_()) {
            return Result.ABORT;
        }
        ServerLevel level = ph.level;
        EntityMaid maid = ph.maid;
        long gameTime = level.m_46467_();
        if (com.maidsmart.compat.MaidModeCompat.isSuspended(maid)) {
            BombPlacement.rollback(level, ph);
            return Result.ABORT;
        }
        // 早期内部六百六十一：扫帚模式不放放置类战术（她骑在扫帚上只能主手武器输出）。
        // 这一档管的是"相位已经在飞"的情况：她刚被换成扫帚模式时，在飞的那一段当场作废，
        // 已经放下的方块回滚进背包——否则手册里那句声明在切换的那几秒里会是假的。
        if (com.maidsmart.combat.MaidBroomKit.forbidsBombing(maid)) {
            BombPlacement.rollback(level, ph);
            return Result.ABORT;
        }
        // 【早期内部一千〇六十】重锤档：起跳一开始就作废在飞的相位，已放的底座原物还她；
        // 等这一跳落地砸中之后（SMASH_HIT 重新写上）才会再次起手。
        if (!MaidMaceSmashBehavior.bombingAllowed(maid)) {
            BombPlacement.rollback(level, ph);
            return Result.ABORT;
        }
        try {
            // 早期内部五百九十九【"近战空袭从不放重生锚"的根因】：旧版这一行目标是"死了/没了"
            // 就整段回滚 —— 而收翅猛击**常常就是致命一击**：起手那一 tick 之后目标马上就死了，
            // 于是相位在 step 0 之前被撤掉，玩家永远看不到她放重生锚（实测日志：
            // `C tryStartMelee=true isBombing=true` → 目标死 → 下一拍 `isBombing=false 附近重生锚=0`）。
            // 现在：目标死了**不中止**，改用"它最后站的那一格"把这一轮走完（炸弹落在原地），
            // 只有"从没拿到过目标位置"或超时才回滚。
            if (ph.targetPos == null || gameTime - ph.start > PHASE_TIMEOUT) {
                BombPlacement.rollback(level, ph);
                return Result.ABORT;
            }
            if (ph.target != null && ph.target.m_6084_()) {
                ph.targetPos = ph.target.m_20183_(); // 目标活着 → 跟着它走
            }
            if (ph.step == 0) {
                if (!BombPlacement.stepBlock(level, maid, ph.targetPos, ph)) {
                    return Result.ABORT; // 放不下：这一段放弃（其它段各走各的，不受影响）
                }
                ph.step = 1;
                ph.stepAt = gameTime;
                return Result.CONTINUE;
            }
            // 早期内部五百九十一【看得出间隔】：放下方块与"挂水晶 / 充能"之间留一段可见停顿——
            // 反馈："黑曜石和末地水晶几乎是同时放置的，根本看不出间隔"。默认 10 tick = 0.5 秒。
            if (gameTime - ph.stepAt < BombConfig.cfgPlaceGap()) {
                return Result.CONTINUE;
            }
            if (!BombPlacement.stepPayload(level, maid, ph, gameTime)) {
                BombPlacement.rollback(level, ph);
                return Result.ABORT;
            }
            return Result.DONE; // 交还链路：她接着放烟花起飞，0.5 秒后那边起爆
        } catch (Throwable t) {
            log("执行异常：" + t);
            BombPlacement.rollback(level, ph);
            return Result.ABORT;
        }
    }

    /**
     * 她这一轮是不是正在轰炸段里（三段里**任一段**还在飞就算）。
     *
     * 早期内部六百〇二：**它不再是"让位判据"**——飞行行为已经一眼都不看轰炸状态
     * （轰炸按需求改判为"附加链路"，不影响原链路的行动与飞行）。保留它是为了查询与排查日志
     * （"她现在在不在放炸弹"是一句有用的话）。
     */
    public static boolean isBombing(EntityMaid maid) {
        try {
            if (maid == null) {
                return false;
            }
            EnumMap<Kind, Phase> map = PHASE.get(maid.m_20148_());
            return map != null && !map.isEmpty();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
            return false;
        }
    }

    /**
     * 【早期内部一千〇六十】她名下还有炸弹没走完（放置相位 / 待起爆 / 追踪中的 TNT）。
     * 重锤猛击用这条让下一跳等炸弹先炸：否则目标被炸飞，下一记又砸空。
     * 【为什么不看 TNT_ARMED】那只是"下一发可以扔"的标记，真正扔出去才进 PENDING/HOMING；
     * 起跳期间轰炸链路本来就被 {@code bombingAllowed} 拦住，不存在"跳一半又扔一发"。
     */
    public static boolean hasLiveBomb(EntityMaid maid) {
        try {
            if (maid == null) {
                return false;
            }
            UUID id = maid.m_20148_();
            if (isBombing(maid)) {
                return true;
            }
            for (Bomb b : PENDING) {
                if (b != null && b.maid != null && id.equals(b.maid.m_20148_())) {
                    return true;
                }
            }
            for (Homing h : HOMING) {
                if (h != null && h.maid != null && id.equals(h.maid.m_20148_())) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
        }
        return false;
    }

    /**
     * 【R1279】她名下的炸弹里有没有「马上要炸」的那发（剩余 ≤ withinTicks）。
     * <p>重锤起跳以前一律等"炸弹全炸完"：一颗 TNT 引信 4 秒，于是每跳之间白站 4 秒
     * （反馈："落地之后要等好几秒才发下一发风弹"）。其实只要不在落地那一瞬被冲击波
     * 掀飞就行——只在引信快走完时让这一跳等几拍。
     */
    public static boolean bombAboutToBlow(EntityMaid maid, long gameTime, int withinTicks) {
        try {
            if (maid == null) {
                return false;
            }
            UUID id = maid.m_20148_();
            for (Bomb b : PENDING) {
                if (b != null && b.maid != null && id.equals(b.maid.m_20148_())
                        && b.due - gameTime <= withinTicks) {
                    return true;
                }
            }
            for (Homing h : HOMING) {
                if (h != null && h.maid != null && id.equals(h.maid.m_20148_())
                        && h.expire - gameTime <= withinTicks) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
        }
        return false;
    }

    /**
     * 早期内部五百九十二【相位的唯一驱动器】：每 tick 推一次所有活着的相位（在实体 tick 之前）。
     * 【为什么要改成全服驱动】旧版相位只由空袭行为在它的 tick 里推——于是"打完一记放炸弹"这件事
     * 只存在于飞行近战。需求要把它推广到所有攻击模式（早期内部六百〇三起连远程空袭也算，见
     * {@link #tickRangedTnt}），而地面近战 / 弓弩 / 三叉戟
     * / 弹幕 / 枪械 / 第三方战斗任务压根没有"空袭行为"这个东西，所以驱动器必须独立出来。
     * 相位表很小（只有正在放炸弹的那几只女仆），每 tick 遍历无压力。 **她的最后一段走完那一刻**才投 TNT（照旧"TNT 挂链路最末"，只是链路末端变成了 "所有能放的段都放完"）。
     */
    private static void tickPhases() {
        if (PHASE.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(PHASE.keySet())) {
            EnumMap<Kind, Phase> map = PHASE.get(id);
            if (map == null || map.isEmpty()) {
                PHASE.remove(id);
                continue;
            }
            EntityMaid maid = null;
            LivingEntity target = null;
            for (Phase ph : map.values()) {
                if (ph != null && ph.maid != null) {
                    maid = ph.maid;
                    target = ph.target;
                    break;
                }
            }
            try {
                boolean anyDone = false;
                for (Phase ph : new ArrayList<>(map.values())) {
                    if (ph == null || ph.level == null || ph.maid == null || !ph.maid.m_6084_()) {
                        if (ph != null && ph.level != null) {
                            BombPlacement.rollback(ph.level, ph); // 她没了：已放下的方块撤掉（不掉落）
                        }
                        if (ph != null) {
                            map.remove(ph.kind);
                        }
                        continue;
                    }
                    Result r = tick(ph);
                    if (r == Result.CONTINUE) {
                        continue;
                    }
                    map.remove(ph.kind);
                    if (r == Result.DONE) {
                        anyDone = true;
                    }
                }
                if (map.isEmpty()) {
                    PHASE.remove(id);
                    if (anyDone && maid != null && maid.m_6084_()) {
                        // 早期内部五百九十【TNT 挂链路最末】：所有段都放完了 = 这一次攻击链路收尾，
                        // TNT 挂在最后（有料就扔，缺料静默跳过；最短间隔只当下限，见 flushTnt）
                        BombTntTick.flushTnt(maid.m_9236_() instanceof ServerLevel sl ? sl : null, maid, target, id,
                                maid.m_9236_().m_46467_());
                    }
                }
            } catch (Throwable t) {
                log("相位推进异常：" + t);
                rollbackPhase(id);
                PHASE.remove(id);
            }
        }
    }

    /* ==================== 放置 ==================== */

    /* ==================== 远程空袭：投掷 TNT ==================== */
    /** 远程空袭盘旋期间的投掷入口（"女仆会在天上盘旋期间额外发射 tnt"）：调用点在{@code fireRanged} 之后 = 这一次开火打完，于是直接走"攻击 —— 实现见 BombTntTick.tickRangedTnt（早期内部 拆分）。 */
    public static void tickRangedTnt(ServerLevel level, EntityMaid maid, LivingEntity target, UUID id, long gameTime) {
        // 枪弹天使：第 4 段才开放爆炸物；复活演出期间也不投弹
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && (angel.getPhase().index() < 4 || angel.isReviving()
                        || angel.isDuelStyleActive() || angel.duelAttackPaused())) {
            return;
        }
        BombTntTick.tickRangedTnt(level, maid, target, id, gameTime);
    }

    /** 早期内部五百八十八【推广到所有有战斗标签的模式】：不再只在远程空袭的盘旋里扔 —— 实现见 BombTntTick.tickCombatTnt（早期内部 拆分）。 */
    public static void tickCombatTnt(ServerLevel level, EntityMaid maid) {
        // 枪弹天使：轰炸属于第 4 段，前 3 段不投弹（她身上一直带着压缩盒，不能提前起手）；
        // R1458 复活演出期间同样停火
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && (angel.getPhase().index() < 4 || angel.isReviving()
                        || angel.isDuelStyleActive() || angel.duelAttackPaused())) {
            return;
        }
        BombTntTick.tickCombatTnt(level, maid);
    }

    /* ==================== 早期内部五百九十：TNT 挂进攻击链路 ==================== */
    /** 【为什么要改】反馈原文：「投掷 TNT 这个功能最好是跟末影水晶一样放在攻击链条的某个部分，我的建议是适当的正常攻击链路走完之后加到最后 —— 实现见 BombTntTick.onAttackChainEnd（早期内部 拆分）。 */
    public static void onAttackChainEnd(ServerLevel level, EntityMaid maid, LivingEntity target) {
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && (angel.getPhase().index() < 4 || angel.isReviving()
                        || angel.isDuelStyleActive() || angel.duelAttackPaused())) {
            return;
        }
        BombTntTick.onAttackChainEnd(level, maid, target);
    }

    /* ==================== 早期内部六百〇五：放出"它自己的 TNT 形式" ==================== */

    /* ==================== 起爆 ==================== */

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onServerTick(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.START) {
            return; // START = 实体 tick 之前：原版 TNT 那一炸永远轮不到
        }
        try {
            // 早期内部五百八十九：到期回收（起爆后保留 10 秒的黑曜石/重生锚/床）
            // 早期内部五百九十：追踪弹每 tick 修正一次朝向（在实体 tick 之前）
            BombThrow.tickHoming();
            // 早期内部五百九十二：轰炸相位也由服务端统一驱动（所有攻击模式共用同一台机器）
            tickPhases();
            tickReclaims();
            // 【早期内部一千〇六十一】批次预拆：先把这个 tick 所有到期炸弹的实体全部 discard，
            // 再逐枚走本模组的自定义起爆。旧版按顺序逐枚炸：第一炸会把同格叠放的其余末地
            // 水晶 / TNT 实体炸死，它们的死亡爆炸绕过本模组（无探针、无友军豁免）；而重生锚
            // 是方块，不受这一炸影响，五枚全走自定义起爆——实测日志正是「五枚水晶只有一行
            // 起爆、五个重生锚五行约 250 伤害」，重生锚看起来“伤害远高”就是这么来的。
            for (Bomb b : PENDING) {
                if (b == null || b.level == null || b.entity == null || !b.entity.m_6084_()) {
                    continue;
                }
                long now = b.level.m_46467_();
                boolean due = b.entity instanceof PrimedTnt pt ? pt.m_32100_() <= 1 : now >= b.due;
                if (due) {
                    b.disarmedForBatch = true;
                    b.entity.m_142687_(Entity.RemovalReason.DISCARDED);
                }
            }
            Iterator<Bomb> it = PENDING.iterator();
            while (it.hasNext()) {
                Bomb b = it.next();
                // 【早期内部一千〇六十】女仆死了，已经放好的炸弹仍然要炸。
                // 旧版这里连 !maid.isAlive() 一起判：五枚叠放水晶的第一炸把她自己炸死之后，
                // 剩下四枚全被 settleBase + dropEntity 丢掉，目标只吃到一枚的伤害——
                // 这正是"五枚叠放看不出一百多伤害"的直接原因（见 R1060 日志证据）。
                if (b.level == null || b.maid == null) {
                    settleBase(b); // 早期内部：这一发作废，已经放进世界的那块底座也要还她
                    dropEntity(b);
                    it.remove();
                    continue;
                }
                if (b.entity != null && !b.entity.m_6084_() && !b.disarmedForBatch) {
                    settleBase(b); // 早期内部：同上——旧版这里只丢炸弹，黑曜石就永远留在地上
                    it.remove(); // 炸弹实体中途没了（被 /kill 之类）→ 这一发作废
                    continue;
                }
                long gameTime = b.level.m_46467_();
                boolean due;
                if (b.entity instanceof PrimedTnt pt) {
                    // TNT 以引信本身为判据：在本处理器（实体 tick 之前）取"引信 ≤ 1"，
                    // 于是原版那一下（会破坏方块）永远轮不到执行
                    due = pt.m_32100_() <= 1;
                } else {
                    due = gameTime >= b.due;
                }
                if (!due) {
                    if (gameTime > b.due + BOMB_TIMEOUT) {
                        // 迟迟炸不了（区块没加载等）→ 连同实体一起丢掉：**必须 discard**，
                        // 否则它将来会按原版自己炸（会破坏方块，与"不破坏方块"的默认口径冲突）
                        settleBase(b); // 早期内部：同上——这一发作废，底座不能白留在地上
                        dropEntity(b);
                        it.remove();
                    }
                    continue;
                }
                it.remove();
                BombExplosion.detonate(b);
            }
        } catch (Throwable t) {
            log("起爆异常：" + t);
        }
        // 早期内部五百八十八：战斗任务女仆的 TNT 投掷扫描（4 tick 一次；投掷本身有 ≥20 tick 冷却）
        if ((++combatScanTick % 2) == 0) {
            try {
                net.minecraft.server.MinecraftServer server = event.getServer();
                if (server != null) {
                    for (ServerLevel lvl : server.m_129785_()) {
                        for (Entity e : com.maidsmart.tool.MaidRoster.inAsEntities(lvl)) {
                            if (e instanceof EntityMaid m) {
                                tickCombatTnt(lvl, m);
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                log("战斗投掷扫描异常：" + t);
            }
        }
    }

    /** 战斗投掷扫描节流计数（tick） */
    private static int combatScanTick = 0;

    /** 放弃一发作废的炸弹：实体一起清掉（不能留着让它走原版爆炸） */
    private static void dropEntity(Bomb b) {
        try {
            if (b.entity != null && b.entity.m_6084_()) {
                b.entity.m_142687_(Entity.RemovalReason.DISCARDED);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidBombing", ignored);
        }
    }

}
