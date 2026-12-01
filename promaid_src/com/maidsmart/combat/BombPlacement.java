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
 * 放置弹药（TNT/床/锚/水晶）到目标位置（早期内部 从 MaidBombing 拆出）。
 * 
 * 包括空投选点、支撑面查找、第三方占用检查、按距离排序、
 * 被别的相位占位的排除，以及放置失败时的回滚与物品归还。
 */
public final class BombPlacement {
    private BombPlacement() {
    }

    static boolean stepBlock(ServerLevel level, EntityMaid maid, BlockPos targetPos, MaidBombing.Phase ph) {
        // R1684：被风灵击落期间只允许 TNT（已在飞的相位也不再放）；受潮期间禁用末影水晶/重生锚
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel gateAngel
                && (gateAngel.isStunned()
                || (gateAngel.isWet() && (ph.kind == MaidBombing.Kind.CRYSTAL
                        || ph.kind == MaidBombing.Kind.ANCHOR)))) {
            return false;
        }
        int anchorBurst = BombItems.boxBurstAnchor(maid); // 早期内部九百四十六：取第一枚前先算（否则首枚出库把计数减 1）
        ItemStack stack;
        if (ph.kind == MaidBombing.Kind.BED) {
            stack = BombItems.takeOneBed(maid);
        } else if (ph.kind == MaidBombing.Kind.CRYSTAL) {
            stack = BombItems.takeOne(maid, BombItems.has(maid, BombItems.ID_OBSIDIAN) ? BombItems.ID_OBSIDIAN : BombItems.ID_BEDROCK);
        } else {
            stack = BombItems.takeOne(maid, BombItems.ID_RESPAWN_ANCHOR);
        }
        if (stack.m_41619_()) {
            return false;
        }
        // 早期内部五百九十一【动作】：放置会把这 1 件消耗掉（place 内部 shrink）→ **先留快照**，
        // 拿它当"她手上正举着的那件东西"做动作（副手短暂亮一下，见 BombPose）
        ItemStack display = stack.m_41777_();
        display.m_41764_(1);
        ph.display = display;
        BlockPos spot = placeOnSupport(level, maid, targetPos, stack, ph.kind);
        if (spot == null) {
            BombItems.giveBack(maid, stack);
            MaidBombing.log(ph.kind.cn + " 放不下（目标脚边 4 邻 / 她正下方 16 格都没有带支撑的落点"
                    + (maid instanceof com.maidsmart.angel.EntityBulletAngel
                            ? " / 落点还要求在她手长 7 格内" : "")
                    + "）→ 本次放弃轰炸");
            return false;
        }
        ph.spot = spot;
        Block placed = placedBlockOf(level, spot, stack);
        Direction facing = maid.m_6350_();
        for (BlockPos p : new BlockPos[]{spot, spot.m_121945_(facing)}) {
            if (placed != null && level.m_8055_(p).m_60734_() == placed) {
                ph.placed.add(p);
                ph.placedBlock.add(placed);
                rememberPlaced(maid, p);
            }
        }
        // 早期内部九百四十六【压缩盒差异化·续】：盒子供弹 → 重生锚一次放多个。
        // 与黑曜石底座 / 末地水晶**完全复用同一套落点逻辑**（placeOnSupport / tryPlaceAll 的
        // 邻格 ring）——重生锚也是普通整块方块，能并排同时放下。
        if (ph.kind == MaidBombing.Kind.ANCHOR && anchorBurst > 1) {
            BlockPos maidFeetX = maid.m_20183_();
            BlockPos maidHeadX = maidFeetX.m_7494_();
            List<BlockPos> ring = new ArrayList<>(12);
            for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
                ring.add(spot.m_121945_(d));
            }
            for (Direction d1 : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
                for (Direction d2 : new Direction[]{Direction.EAST, Direction.WEST}) {
                    ring.add(spot.m_121945_(d1).m_121945_(d2));
                }
            }
            for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
                ring.add(spot.m_5484_(d, 2));
            }
            // R1778：并排放下的其余重生锚也必须落在她手长内
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
                ring.removeIf(p -> !withinMaidReach(maid, p));
            }
            sortByDistToMaid(ring, maid);
            int placedExtra = 0;
            for (int i = 1; i < anchorBurst; i++) {
                ItemStack anchorExtra = BombItems.takeOne(maid, BombItems.ID_RESPAWN_ANCHOR);
                if (anchorExtra.m_41619_()) {
                    break;
                }
                BlockPos sp2 = tryPlaceAll(level, maid, anchorExtra, ring, maidFeetX, maidHeadX);
                if (sp2 == null) {
                    BombItems.giveBack(maid, anchorExtra);
                    break;
                }
                Block b2 = placedBlockOf(level, sp2, anchorExtra);
                if (b2 != null) {
                    ph.placed.add(sp2);
                    ph.placedBlock.add(b2);
                    rememberPlaced(maid, sp2);
                    placedExtra++;
                }
            }
            if (placedExtra > 0) {
                MaidBombing.log("压缩盒供弹：重生锚一次放 " + (placedExtra + 1) + " 个（并排，同时起爆）");
            }
        }
        maid.m_6674_(InteractionHand.MAIN_HAND);
        BombConfig.pose(maid, ph.display, MaidBombing.BOMB_POSE_TICKS);
        MaidBombing.log(com.maidsmart.tool.PromaidLog.nameOf(maid) + " 放下 " + ph.kind.cn
                + " @" + spot.m_123341_() + "," + spot.m_123342_() + "," + spot.m_123343_());
        return true;
    }

    static boolean stepPayload(ServerLevel level, EntityMaid maid, MaidBombing.Phase ph, long gameTime) {
        BlockPos base = ph.spot;
        if (base == null) {
            return false;
        }
        // 早期内部九百四十五【压缩盒差异化】：先算盒子能供几枚水晶（必须在取第一枚之前算，
        // 否则第一枚从盒子出库会把计数减 1，多出的那几枚就算漏了）
        int crystalBurst = BombItems.boxBurstCrystal(maid);
        Entity spawned = null;
        int anchorCharged = 0; // 早期内部九百四十六：本次充能成功的重生锚个数（多放时逐枚登记各自一炸）
        if (ph.kind == MaidBombing.Kind.CRYSTAL) {
            // R1783：底座放下到生成水晶之间有 10 tick；底座被拆 / 被替换 / 失去下方支撑时
            // 直接开水晶就是凭空生成，必须放弃并回收。
            BlockState baseState = level.m_8055_(base);
            var baseId = ForgeRegistries.BLOCKS.getKey(baseState.m_60734_());
            String baseKey = baseId == null ? "" : baseId.toString();
            BlockPos baseSupport = base.m_7495_();
            if ((!BombItems.ID_OBSIDIAN.equals(baseKey) && !BombItems.ID_BEDROCK.equals(baseKey))
                    || !level.m_8055_(baseSupport).m_60783_(level, baseSupport, Direction.UP)) {
                MaidBombing.log("末地水晶底座已不在了或失去下方支撑 → 放弃并回收");
                return false;
            }
            // R1781：底座放下到生成水晶之间有 10 tick，天使可能已经飞离；水晶实体必须仍在
            // 7 格手长内。返回 false 让 MaidBombing.tick 走 rollback，把底座原物还她。
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel
                    && !withinMaidReach(maid, base, 1.0D)) {
                MaidBombing.log("末地水晶底座已超出她 7 格手长 → 放弃并回收底座");
                return false;
            }
            ItemStack crystal = BombItems.takeOne(maid, BombItems.ID_END_CRYSTAL);
            if (crystal.m_41619_()) {
                MaidBombing.log("末地水晶取不到 → 放弃轰炸");
                return false;
            }
            EndCrystal ec = new EndCrystal(level, base.m_123341_() + 0.5, base.m_123342_() + 1.0, base.m_123343_() + 0.5);
            // 原版"拿末地水晶物品放在黑曜石上"就是 setShowBottom(false)（EndCrystalItem 反编译实证），
            // 不是末地柱子上那种带底座的形态——按
            ec.m_31056_(false);
            if (!level.m_7967_(ec)) {
                MaidBombing.log("末地水晶生成失败 → 放弃轰炸");
                return false;
            }
            spawned = ec;
            // 起爆那一刻副手亮的是水晶（"好像真的打了一下末影水晶"）
            ph.display = crystal.m_41777_();
            ph.display.m_41764_(1);
            maid.m_6674_(InteractionHand.MAIN_HAND);
            BombConfig.pose(maid, ph.display, MaidBombing.BOMB_POSE_TICKS);
        } else if (ph.kind == MaidBombing.Kind.ANCHOR) {
            // ── 早期内部五百九十二：这一段的动作照需求
            // "攻击→副手换成重生锚，放置重生锚（摆臂）→副手换成萤石，拿一颗萤石充能（摆臂动画）
            //  →继续切换回飞行。0.5 秒后再挥一次手臂。正好对上重生锚自爆"
            // step 0 已经放好重生锚（副手举的是它，见 stepBlock）；这里换萤石、充能、摆臂，
            // 副手这一下亮的是萤石；ph.display 不覆盖，起爆那一刻亮的仍是重生锚。
            // 早期内部九百四十六【压缩盒差异化·续】：盒子供弹时并排放下了多个重生锚，这里的「充能」
            // 对**每个**各做一遍（各消耗 1 颗萤石）；萤石不够时把已充上的那几个照常起爆。
            ItemStack glow = ItemStack.f_41583_;
            List<BlockPos> anchors = ph.placed.isEmpty()
                    ? java.util.List.of(base) : new ArrayList<>(ph.placed);
            int charged = 0;
            for (BlockPos ap : anchors) {
                if (BombConfig.cfgAnchorNeedsGlowstone()) {
                    ItemStack g1 = BombItems.takeOne(maid, BombItems.ID_GLOWSTONE);
                    if (g1.m_41619_()) {
                        if (charged == 0) {
                            MaidBombing.log("萤石取不到（重生锚要有 1 级充能才会炸）→ 放弃轰炸");
                            return false;
                        }
                        MaidBombing.log("压缩盒供弹：萤石不够，只充了 " + charged + " 个重生锚");
                        break;
                    }
                    glow = g1;
                    BombConfig.pose(maid, glow, MaidBombing.BOMB_POSE_TICKS); // 副手这时换成的就是萤石
                }
                // 照原版 charge：音效 + 充能等级 +1（等级只决定"炸不炸"，1 级足够；< 4 只是防越界）
                try {
                    BlockState cur = level.m_8055_(ap);
                    if (cur.m_60734_() instanceof net.minecraft.world.level.block.RespawnAnchorBlock
                            && cur.m_61143_(net.minecraft.world.level.block.RespawnAnchorBlock.f_55833_) < 4) {
                        net.minecraft.world.level.block.RespawnAnchorBlock.m_269573_(maid, level, ap, cur);
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BombPlacement", ignored);
                }
                charged++;
            }
            anchorCharged = charged;
            maid.m_6674_(InteractionHand.MAIN_HAND);
            if (glow.m_41619_()) {
                BombConfig.pose(maid, ph.display, MaidBombing.BOMB_POSE_TICKS); // 没消耗萤石（开关关掉）→ 亮重生锚
            }
        }
        // 早期内部九百四十六【压缩盒差异化·续】：重生锚盒子供弹 → 每个并排锚各起一炸（同时）。
        // 共用同一份 placed 列表：removePlaced 只拆"还是那个方块"的格子，拆过就跳过，
        // 所以不会重复撤 / 重复还（重生锚那一炸本就由原版消耗方块，撤除只是兜底）。
        if (ph.kind == MaidBombing.Kind.ANCHOR && anchorCharged > 1) {
            for (int i = 1; i < anchorCharged; i++) {
                if (MaidBombing.PENDING.size() < MaidBombing.MAX_PENDING) {
                    MaidBombing.PENDING.add(new MaidBombing.Bomb(level, maid, null, ph.placed.get(i),
                            new ArrayList<>(ph.placed), new ArrayList<>(ph.placedBlock), ph.kind,
                            gameTime + BombConfig.cfgFuse(), ph.display, true));
                }
            }
        }
        // 早期内部九百四十五【压缩盒差异化】：盒子里存了末地水晶 → 同一底座上一次放多枚，一起起爆。
        // 多出来的这几枚**不带 placed 列表**——底座只由第一枚那一炸回收一次，绝不重复回收
        // （否则同一块黑曜石会被还 N 次 = 白送底座）。
        if (spawned != null && ph.kind == MaidBombing.Kind.CRYSTAL && crystalBurst > 1) {
            // 早期内部九百四十七：开发者口径——多出的水晶**叠在同一格**上（不再并排散开）。
            // 起爆时多炸落点完全重合，才是真正的「压缩爆炸」；原版末地水晶是实体，
            // 同格重叠不互相伤害（只有被攻击才炸），我们的起爆又是自定义那一炸、不走原版，
            // 所以叠放不会自爆、也不会漏炸。
            for (int i = 0; i < crystalBurst - 1; i++) {
                ItemStack extraCrystal = BombItems.takeOne(maid, BombItems.ID_END_CRYSTAL);
                if (extraCrystal.m_41619_()) {
                    break;
                }
                EndCrystal xc = new EndCrystal(level, base.m_123341_() + 0.5,
                        base.m_123342_() + 1.0, base.m_123343_() + 0.5);
                xc.m_31056_(false);
                if (!level.m_7967_(xc)) {
                    BombItems.giveBack(maid, extraCrystal);
                    break;
                }
                if (MaidBombing.PENDING.size() < MaidBombing.MAX_PENDING) {
                    MaidBombing.PENDING.add(new MaidBombing.Bomb(level, maid, xc, base, null, null, ph.kind,
                            gameTime + BombConfig.cfgFuse(), ph.display, true));
                }
            }
            MaidBombing.log("压缩盒供弹：末地水晶一次放 " + crystalBurst + " 枚（同一底座，一起起爆）");
        }
        // 【早期内部一千〇六十】压缩盒同一次放多枚：整批都按"burst"起爆——每一炸前清无敌帧，
        // 否则同 tick 的第二枚起全被原版受击无敌帧吞掉（五枚叠放只吃第一枚的伤害）。
        boolean burst = (ph.kind == MaidBombing.Kind.CRYSTAL && crystalBurst > 1)
                || (ph.kind == MaidBombing.Kind.ANCHOR && anchorCharged > 1);
        List<BlockPos> posList = ph.placed.isEmpty() ? null : new ArrayList<>(ph.placed);
        List<Block> blockList = ph.placedBlock.isEmpty() ? null : new ArrayList<>(ph.placedBlock);
        if (MaidBombing.PENDING.size() < MaidBombing.MAX_PENDING) {
            MaidBombing.PENDING.add(new MaidBombing.Bomb(level, maid, spawned, base, posList, blockList, ph.kind,
                    gameTime + BombConfig.cfgFuse(), ph.display, burst));
        }
        if (BombConfig.cfgPinkMark()) {
            if (spawned != null) {
                BombMarkNetworking.send(maid, 1, spawned.m_19879_(), null, BombConfig.cfgFuse() + 20);
            } else {
                BombMarkNetworking.send(maid, 0, 0, base, BombConfig.cfgFuse() + 20);
            }
        }
        MaidBombing.log(com.maidsmart.tool.PromaidLog.nameOf(maid) + " " + ph.kind.cn + " 就位，"
                + BombConfig.cfgFuse() + " tick 后起爆（威力 " + ph.kind.power + (ph.kind.fire ? "，带火" : "") + "）");
        return true;
    }

    static void rollback(ServerLevel level, MaidBombing.Phase ph) {
        removePlaced(level, ph.placed, ph.placedBlock, ph.maid, false);
        ph.placed.clear();
        ph.placedBlock.clear();
    }

    /**
     * 撤掉这一批"女仆放的方块"并按口径归还（床走抑制形状更新那一路，其余单体方块走
     * {@code removeBlock(pos,false)} 不掉落、再按方块 id 合成物品还她）。
     * {@code requireLoaded}：true = 只在**已加载**区块里动手，只要有一格在未加载区块就**整批不动**返回
     * false——旧版无条件读 {@code level.getBlockState(pos)} 会走 {@code getChunk(x,z,FULL,true)}：
     * 轻则 tick 里同步强制加载地形，重则加载失败抛 {@code IllegalStateException} 把回收条目一起带走。
     * 返回值 true = 处理完了 / false = 还没处理（区块没加载，调用方下一 tick 再试）；起爆与相位回滚仍传 false。
     */
    static boolean removePlaced(ServerLevel level, List<BlockPos> posList, List<Block> blockList,
                                EntityMaid returnTo, boolean requireLoaded) {
        if (level == null || posList == null || blockList == null) {
            return true; // 没东西可撤
        }
        if (requireLoaded) {
            for (BlockPos p : posList) {
                if (p != null && !level.m_46749_(p)) {
                    return false; // 还有格子躺在没加载的区块里 → 整批留着，下一 tick 再试
                }
            }
        }
        for (int i = 0; i < posList.size() && i < blockList.size(); i++) {
            BlockPos p = posList.get(i);
            Block want = blockList.get(i);
            BlockState st = level.m_8055_(p);
            if (st.m_60734_() != want) {
                continue; // 已经被别人换掉/炸掉 → 别动
            }
            if (st.m_60734_() instanceof BedBlock) {
                // 床是两格：带"抑制形状更新"的标志位拆，否则另一格会按原版逻辑掉一张床（白送材料）
                // 早期内部 修复：这里原写 Blocks.f_49990_，那是 **water**（1.20.1 SRG 实证；
                // 本工程 SelfPreservationBehavior 也拿它当水用）——于是女仆放的床一炸，
                // 原处留下的是一格水而不是空气（实测反馈："放床爆炸不产生火而是水"：
                // 水把那一格占了，原版点火的判据正是"那一格是空气"→ 火自然也点不着）。
                // 空气的 SRG 名是 f_50016_（同一份 Blocks 实证，本工程其余 30 余处都写它）。
                level.m_7731_(p, Blocks.f_50016_.m_49966_(), 2 | 16);
            } else {
                level.m_7471_(p, false); // 单体方块：removeBlock 不掉落
            }
            if (returnTo != null) {
                returnBlockItem(returnTo, want);
            }
        }
        return true;
    }

    private static void returnBlockItem(EntityMaid maid, Block block) {
        if (maid == null || block == null) {
            return;
        }
        try {
            ItemStack st = new ItemStack(block.m_5456_());
            if (st.m_41619_()) {
                return; // 没有对应物品（空气之类）→ 不还原
            }
            ItemStack left = net.minecraftforge.items.ItemHandlerHelper.insertItemStacked(
                    maid.getAvailableBackpackInv(), st, false);
            if (!left.m_41619_()) {
                maid.m_5552_(left, 0.5f); // 背包满 → 掉在她脚下（早期内部五百九十三）
                MaidBombing.log("回收的炸弹底座塞不进背包（背包满）→ 掉在她脚下");
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BombPlacement", ignored);
        }
    }

    private static final int AIR_SCAN_DROP = 16;

    private static BlockPos placeOnSupport(ServerLevel level, EntityMaid maid, BlockPos tp, ItemStack stack,
                                          MaidBombing.Kind kind) {
        BlockPos maidFeet = maid.m_20183_();
        BlockPos maidHead = maidFeet.m_7494_();
        // R1781：天使的三种放置类炸弹（末地水晶 / 重生锚 / 床）都只放在她自己的手长
        // （MaidReach.BASE = 7 格）内；水晶按实体生成点（底座 +1.0）复核，锚/床按方块中心
        // （+0.5）。TNT 是投掷物，不走这里。
        boolean reachLimited = (kind == MaidBombing.Kind.ANCHOR
                || kind == MaidBombing.Kind.CRYSTAL
                || kind == MaidBombing.Kind.BED)
                && maid instanceof com.maidsmart.angel.EntityBulletAngel;
        double reachY = kind == MaidBombing.Kind.CRYSTAL ? 1.0D : 0.5D;
        List<BlockPos> near = new ArrayList<>(4);
        for (Direction d : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            near.add(tp.m_121945_(d));
        }
        if (reachLimited) {
            near.removeIf(p -> !withinMaidReach(maid, p, reachY));
        }
        sortByDistToMaid(near, maid);
        List<BlockPos> below = new ArrayList<>(AIR_SCAN_DROP);
        for (int dy = 1; dy <= AIR_SCAN_DROP; dy++) {
            below.add(maidFeet.m_5484_(Direction.DOWN, dy));
        }
        if (reachLimited) {
            below.removeIf(p -> !withinMaidReach(maid, p, reachY));
        }
        BlockPos spot = tryPlaceAll(level, maid, stack, near, maidFeet, maidHead);
        if (spot != null) {
            return spot;
        }
        return tryPlaceAll(level, maid, stack, below, maidFeet, maidHead);
    }

    /** R1778：落点是否在女仆手长内；重生锚/床按方块中心，水晶按实体生成点（见下）。 */
    private static boolean withinMaidReach(EntityMaid maid, BlockPos p) {
        return withinMaidReach(maid, p, 0.5D);
    }

    /** R1781：按实际放置/生成点复核——锚/床在方块中心（+0.5），末地水晶实体在底座 +1.0。 */
    private static boolean withinMaidReach(EntityMaid maid, BlockPos p, double yOffset) {
        return com.maidsmart.angel.AngelRangeLimits.withinReach(
                p.m_123341_() + 0.5D - maid.m_20185_(),
                p.m_123342_() + yOffset - maid.m_20186_(),
                p.m_123343_() + 0.5D - maid.m_20189_());
    }

    private static void sortByDistToMaid(List<BlockPos> list, EntityMaid maid) {
        final double mx = maid.m_20185_();
        final double my = maid.m_20186_();
        final double mz = maid.m_20189_();
        list.sort(Comparator.comparingDouble(p -> {
            double dx = p.m_123341_() + 0.5 - mx;
            double dy = p.m_123342_() + 0.5 - my;
            double dz = p.m_123343_() + 0.5 - mz;
            return dx * dx + dy * dy + dz * dz;
        }));
    }

    private static BlockPos tryPlaceAll(ServerLevel level, EntityMaid maid, ItemStack stack, List<BlockPos> cand,
                                       BlockPos maidFeet, BlockPos maidHead) {
        for (BlockPos p : cand) {
            if (p.equals(maidFeet) || p.equals(maidHead)) {
                continue; // 别把自己埋了
            }
            if (ownPlacement(maid, p)) {
                continue; // 她**另一段**链路已经占了这一格（早期内部六百：三段并行时各占各的落点）
            }
            // R1783：落点必须有依附方块（和玩家放置一致）——下方不是结实面就跳过；
            // 不再有“空中强制放置 / 目标头顶那一格”的悬空兜底。
            BlockPos support = p.m_7495_();
            if (!level.m_8055_(support).m_60783_(level, support, Direction.UP)) {
                continue;
            }
            BlockHitResult hit = new BlockHitResult(new Vec3(p.m_123341_() + 0.5, p.m_123342_(), p.m_123343_() + 0.5),
                    Direction.UP, support, false);
            BlockPlaceContext ctx = new MaidPlaceContext(level, maid, InteractionHand.MAIN_HAND, stack, hit);
            try {
                InteractionResult r = ((BlockItem) stack.m_41720_()).m_40576_(ctx);
                if (r != null && r.m_19077_()) {
                    return ctx.m_8083_();
                }
                // 早期内部五百九十三【兜底强制放置】：原版 place() 会拒绝一些它认为不合法的
                // 落点——最典型的是"那一格里站着实体"（BlockItem.canPlace 里的 isUnobstructed），
                // 而我们的落点恰恰常常在**目标脚边**（反馈："重生锚还是放不下来"）。这里在它拒绝
                // 之后补一手：那一格确实**可替换**（空气 / 草 / 水…）且不是床（床是两格，强制单格
                // 会留下半张床）→ 直接 setBlock 放下去。只多做这一步，别的判定一概不动。
                if (level.m_8055_(p).m_60629_(ctx)) {
                    Block bi = ((BlockItem) stack.m_41720_()).m_40614_();
                    if (bi != null && !(bi instanceof BedBlock)
                            && level.m_7731_(p, bi.m_49966_(), 3)) {
                        MaidBombing.log("原版拒绝了落点，已强制放下（那一格站着实体或形状不合规）");
                        return p;
                    }
                }
            } catch (Throwable t) {
                MaidBombing.log("放置异常：" + t);
            }
        }
        return null;
    }

    /**
     * R1560：这一格是不是她自己的东西——任一炸弹链路预定的落点或已经放下的方块。
     * 破障清走廊时要跳过它：她的放置既不拆，也不进「战斗结束统一还原」的名单。
     */
    public static boolean ownPlacement(EntityMaid maid, BlockPos p) {
        try {
            EnumMap<MaidBombing.Kind, MaidBombing.Phase> map = MaidBombing.PHASE.get(maid.m_20148_());
            if (map == null || p == null) {
                return false;
            }
            for (MaidBombing.Phase ph : map.values()) {
                if (ph == null) {
                    continue;
                }
                if (p.equals(ph.spot) || ph.placed.contains(p)) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BombPlacement", ignored);
        }
        return false;
    }

    /** R1577：她放下过的方块（跨轰炸阶段保留）——PHASE 被清掉后破障仍要认得。 */
    private static final Map<UUID, java.util.Set<BlockPos>> PLACED_HISTORY = new HashMap<>();

    static void rememberPlaced(EntityMaid maid, BlockPos pos) {
        if (maid == null || pos == null) {
            return;
        }
        java.util.Set<BlockPos> set = PLACED_HISTORY.computeIfAbsent(
                maid.m_20148_(), k -> new java.util.LinkedHashSet<>());
        if (set.size() >= 512) {
            set.clear(); // 一场里放不了这么多；超了就是旧场次残留
        }
        set.add(pos.m_7949_());
    }

    /** R1577：破障用——她自己放下的方块一律不拆，也就不算「借过一下」。 */
    public static boolean ownBlock(EntityMaid maid, BlockPos pos) {
        if (maid == null || pos == null) {
            return false;
        }
        if (ownPlacement(maid, pos)) {
            return true;
        }
        java.util.Set<BlockPos> set = PLACED_HISTORY.get(maid.m_20148_());
        return set != null && set.contains(pos.m_7949_());
    }

    private static Block placedBlockOf(ServerLevel level, BlockPos spot, ItemStack stack) {
        try {
            if (stack.m_41720_() instanceof BlockItem bi) {
                return bi.m_40614_();
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("BombPlacement", ignored);
        }
        return level.m_8055_(spot).m_60734_();
    }

    private static final class MaidPlaceContext extends BlockPlaceContext {
        private final Entity placer;

        MaidPlaceContext(Level level, Entity placer, InteractionHand hand, ItemStack stack, BlockHitResult hit) {
            super(level, null, hand, stack, hit);
            this.placer = placer;
        }

        @Override
        public Direction m_8125_() {
            return this.placer.m_6350_();
        }

        @Override
        public float m_7074_() {
            return this.placer.m_146908_();
        }

        @Override
        public Direction m_7820_() {
            return Direction.m_122382_(this.placer)[0];
        }

        @Override
        public Direction m_151260_() {
            return Direction.m_175357_(this.placer, Direction.Axis.Y);
        }

        @Override
        public Direction[] m_6232_() {
            Direction[] dirs = Direction.m_122382_(this.placer);
            if (this.f_43628_) {
                return dirs;
            }
            Direction face = this.m_43719_().m_122424_();
            Direction[] out = dirs.clone();
            int i = 0;
            while (i < out.length && out[i] != face) {
                i++;
            }
            if (i > 0) {
                System.arraycopy(out, 0, out, 1, i);
                out[0] = face;
            }
            return out;
        }
    }
}
