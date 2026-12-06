package com.maidsmart.command;

import com.maidsmart.angel.AngelAltar;
import com.maidsmart.tool.PromaidLog;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * R1813：殉道坛「封闭空腔」标定工具——代替专用 3D 编辑器的最小入口。
 *
 * <p>背景：建筑里有几个封闭结构，内部是真空腔，天使有时会陷进去出不来。把那些腔体填成玻璃后，
 * 她不会再掉进去；玻璃同时写进原生索引，清场不会把它当玩家方块铲掉。
 *
 * <pre>
 *   /maid_smart altar pos1 [x y z]   记下第一个角（不带坐标就用玩家脚下的方块）
 *   /maid_smart altar pos2 [x y z]   记下对角
 *   /maid_smart altar fill           把框选里的蓝图空气格全部填成玻璃（单次上限 65536 格）
 *   /maid_smart altar clear          撤销全部框选，玻璃还原成空气
 *   /maid_smart altar status         看当前框选与已录入的区域数
 * </pre>
 *
 * <p>坐标用世界坐标，自动裁剪到坛体范围内；记录写在存档根目录
 * {@code promaid_altar_sealed.txt}，重启后在原生索引建好时自动重放。
 * 服务端命令，需要权限等级 2。
 */
public final class MaidAltarSealCommand {

    /** 每个玩家各自保存一对角点；不落盘，重启后重新标即可。 */
    private static final Map<UUID, BlockPos[]> SELECTION = new HashMap<>();

    private MaidAltarSealCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.m_82127_("maid_smart")
                .requires(src -> src.m_6761_(2))
                .then(Commands.m_82127_("altar")
                        .then(Commands.m_82127_("pos1")
                                .executes(ctx -> mark(ctx.getSource(), true, null, false))
                                .then(Commands.m_82129_("x", IntegerArgumentType.integer())
                                        .then(Commands.m_82129_("y", IntegerArgumentType.integer())
                                                .then(Commands.m_82129_("z", IntegerArgumentType.integer())
                                                        .executes(ctx -> mark(ctx.getSource(), true, new BlockPos(
                                                                IntegerArgumentType.getInteger(ctx, "x"),
                                                                IntegerArgumentType.getInteger(ctx, "y"),
                                                                IntegerArgumentType.getInteger(ctx, "z")), false)))))
                                .then(Commands.m_82127_("local")
                                        .then(Commands.m_82129_("x", IntegerArgumentType.integer())
                                                .then(Commands.m_82129_("y", IntegerArgumentType.integer())
                                                        .then(Commands.m_82129_("z", IntegerArgumentType.integer())
                                                                .executes(ctx -> mark(ctx.getSource(), true, new BlockPos(
                                                                        IntegerArgumentType.getInteger(ctx, "x"),
                                                                        IntegerArgumentType.getInteger(ctx, "y"),
                                                                        IntegerArgumentType.getInteger(ctx, "z")), true)))))))
                        .then(Commands.m_82127_("pos2")
                                .executes(ctx -> mark(ctx.getSource(), false, null, false))
                                .then(Commands.m_82129_("x", IntegerArgumentType.integer())
                                        .then(Commands.m_82129_("y", IntegerArgumentType.integer())
                                                .then(Commands.m_82129_("z", IntegerArgumentType.integer())
                                                        .executes(ctx -> mark(ctx.getSource(), false, new BlockPos(
                                                                IntegerArgumentType.getInteger(ctx, "x"),
                                                                IntegerArgumentType.getInteger(ctx, "y"),
                                                                IntegerArgumentType.getInteger(ctx, "z")), false)))))
                                .then(Commands.m_82127_("local")
                                        .then(Commands.m_82129_("x", IntegerArgumentType.integer())
                                                .then(Commands.m_82129_("y", IntegerArgumentType.integer())
                                                        .then(Commands.m_82129_("z", IntegerArgumentType.integer())
                                                                .executes(ctx -> mark(ctx.getSource(), false, new BlockPos(
                                                                        IntegerArgumentType.getInteger(ctx, "x"),
                                                                        IntegerArgumentType.getInteger(ctx, "y"),
                                                                        IntegerArgumentType.getInteger(ctx, "z")), true)))))))
                        .then(Commands.m_82127_("scan").executes(ctx -> scan(ctx.getSource())))
                        .then(Commands.m_82127_("fill").executes(ctx -> fill(ctx.getSource())))
                        .then(Commands.m_82127_("clear").executes(ctx -> clear(ctx.getSource())))
                        .then(Commands.m_82127_("status").executes(ctx -> status(ctx.getSource())))));
    }

    private static int mark(CommandSourceStack src, boolean first, BlockPos explicit, boolean local) {
        ServerPlayer player;
        try {
            player = src.m_81375_();
        } catch (Exception e) {
            say(src, "只能玩家执行：请先进入世界。", false);
            return 0;
        }
        ServerLevel level = (ServerLevel) player.m_9236_();
        BlockPos pos;
        if (local) {
            if (explicit == null) {
                return 0;
            }
            pos = AngelAltar.localToWorld(explicit.m_123341_(), explicit.m_123342_(), explicit.m_123343_());
            if (pos == null) {
                say(src, "殉道坛尚未就位，无法换算局部坐标。", false);
                return 0;
            }
        } else {
            pos = explicit != null ? explicit : player.m_20183_();
        }
        if (!AngelAltar.inside(level, pos)) {
            say(src, "这个位置不在殉道坛范围内：" + fmt(pos), false);
            return 0;
        }
        BlockPos[] pair = SELECTION.computeIfAbsent(player.m_20148_(), id -> new BlockPos[2]);
        pair[first ? 0 : 1] = pos.m_7949_();
        say(src, (first ? "pos1 = " : "pos2 = ") + fmt(pos)
                + (pair[0] != null && pair[1] != null ? "，可以 /maid_smart altar fill" : ""), true);
        return 1;
    }

    private static int scan(CommandSourceStack src) {
        List<String> lines;
        try {
            lines = AngelAltar.sealScan(src.m_81372_());
        } catch (Exception e) {
            say(src, "当前维度没有就位的殉道坛。", false);
            return 0;
        }
        if (lines.isEmpty()) {
            say(src, "当前维度没有就位的殉道坛。", false);
            return 0;
        }
        for (String line : lines) {
            say(src, line, false);
        }
        return 1;
    }

    private static int fill(CommandSourceStack src) {
        ServerPlayer player;
        try {
            player = src.m_81375_();
        } catch (Exception e) {
            say(src, "只能玩家执行。", false);
            return 0;
        }
        BlockPos[] pair = SELECTION.get(player.m_20148_());
        if (pair == null || pair[0] == null || pair[1] == null) {
            say(src, "先用 pos1 / pos2 标两个对角。", false);
            return 0;
        }
        int placed = AngelAltar.sealFill((ServerLevel) player.m_9236_(),
                pair[0].m_123341_(), pair[0].m_123342_(), pair[0].m_123343_(),
                pair[1].m_123341_(), pair[1].m_123342_(), pair[1].m_123343_());
        if (placed == -1) {
            say(src, "当前维度没有就位的殉道坛，或原生索引尚未建好。", false);
            return 0;
        }
        if (placed == -2) {
            say(src, "框选太大（上限 65536 格），请分几次标。", false);
            return 0;
        }
        if (placed == -3) {
            say(src, "框选里有玩家，先离开再填。", false);
            return 0;
        }
        say(src, "已把框选内的蓝图空气格填成玻璃：" + placed + " 格。", true);
        PromaidLog.log("殉道坛", "altar fill 玩家=" + player.m_7755_().getString() + " placed=" + placed);
        return 1;
    }

    private static int clear(CommandSourceStack src) {
        ServerPlayer player;
        try {
            player = src.m_81375_();
        } catch (Exception e) {
            say(src, "只能玩家执行。", false);
            return 0;
        }
        int removed = AngelAltar.sealClear((ServerLevel) player.m_9236_());
        if (removed < 0) {
            say(src, "当前维度没有就位的殉道坛。", false);
            return 0;
        }
        SELECTION.remove(player.m_20148_());
        say(src, "已撤销全部封闭空腔框选，还原玻璃 " + removed + " 格。", true);
        return 1;
    }

    private static int status(CommandSourceStack src) {
        String sel = "（未选择或控制台）";
        try {
            ServerPlayer player = src.m_81375_();
            BlockPos[] pair = SELECTION.get(player.m_20148_());
            if (pair != null && pair[0] != null && pair[1] != null) {
                sel = fmt(pair[0]) + " -> " + fmt(pair[1]);
            }
        } catch (Exception ignored) {
            com.maidsmart.diag.Diag.swallow("MaidAltarSealCommand.status", ignored);
        }
        say(src, AngelAltar.sealStatus() + "；本次框选 " + sel, false);
        return 1;
    }

    private static String fmt(BlockPos pos) {
        return "[" + pos.m_123341_() + ", " + pos.m_123342_() + ", " + pos.m_123343_() + "]";
    }

    private static void say(CommandSourceStack src, String msg, boolean broadcast) {
        src.m_288197_(() -> Component.m_237113_(msg), broadcast);
        PromaidLog.log("殉道坛", msg);
    }
}
