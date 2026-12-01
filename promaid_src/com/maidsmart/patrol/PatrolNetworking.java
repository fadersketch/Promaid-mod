package com.maidsmart.patrol;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * <p>包一览（**数据读写全在服务端**，客户端 Screen 只管显示与收集操作）：
 * <ul>
 *   <li>{@link OpenPatrolPacket}（S2C）：打开/刷新界面——带上整本书 + 服务端算好的几何校验。</li>
 *   <li>{@link MaidListPacket}（S2C）：附近自家女仆名单（{uuid, 名字, 绑定的轨道id}）。</li>
 *   <li>{@link MarkingStatePacket}（S2C）：标记态（预览据此高亮 + 画橡皮筋牵引线）。</li>
 *   <li>{@link BookOpPacket}（C2S）：新建/删除/改名/选中/删末点/清空轨道（**所有改书动作**）。</li>
 *   <li>{@link BindMaidPacket}（C2S）：把某只女仆绑到某条轨道（routeId 空 = 解绑）。</li>
 *   <li>{@link StartMarkingPacket}（C2S）：开始/结束标记（中键打点的总闸）。</li>
 *   <li>{@link MarkPatrolPointPacket}（C2S）：标记态下打一个标记（**坐标由服务端按玩家自己的
 *       位置取**，不信客户端发来的坐标——这样"打点=你站的地方"这条规格不可能被伪造）。</li>
 *   <li>{@link ConnectPatrolPacket}（C2S）：把首尾接成闭环（真查一遍净空，失败就报原因）。</li>
 *   <li>{@link RequestPatrolPacket}（C2S）：界面开着时定时拉一版（只回几何，不重跑净空）。</li>
 * </ul> <p>【安全】【服务端铁律】带 {@code Screen} 的代码一律在客户端专类（{@code PatrolChartScreen}）， 这里的 handle 里只做 {@code ctx.enqueueWork} + 数据读写；开屏由一个纯客户端 lambda 完成。 <p>只对**自己的**物品生效（校验玩家手上那一格就是巡逻航图）。标记坐标由**服务端**取玩家 自己的位置（空中/地面都行），客户端从不发坐标；打点与改书都**不**跑净空校验， 「连接」也只卡几何——挡路方块降级为提示（早期内部.2，见 {@link PatrolValidation}）。
 */
public final class PatrolNetworking {

    private static final String PROTOCOL = "1";
    /** 1.20.1（Forge）通道：与 {@code ScheduleNetworking} 同款 SimpleChannel */
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("maid_smart", "patrol"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private PatrolNetworking() {
    }

    /** 由 {@code ProMaidMod} 构造期调用（Forge 没有 NeoForge 那套 RegisterPayloadHandlersEvent） */
    public static void register() {
        CHANNEL.registerMessage(0, OpenPatrolPacket.class,
                OpenPatrolPacket::encode, OpenPatrolPacket::decode, OpenPatrolPacket::handle);
        CHANNEL.registerMessage(1, MarkPatrolPointPacket.class,
                MarkPatrolPointPacket::encode, MarkPatrolPointPacket::decode, MarkPatrolPointPacket::handle);
        CHANNEL.registerMessage(2, StartMarkingPacket.class,
                StartMarkingPacket::encode, StartMarkingPacket::decode, StartMarkingPacket::handle);
        CHANNEL.registerMessage(3, MarkingStatePacket.class,
                MarkingStatePacket::encode, MarkingStatePacket::decode, MarkingStatePacket::handle);
        CHANNEL.registerMessage(4, ConnectPatrolPacket.class,
                ConnectPatrolPacket::encode, ConnectPatrolPacket::decode, ConnectPatrolPacket::handle);
        CHANNEL.registerMessage(5, RequestPatrolPacket.class,
                RequestPatrolPacket::encode, RequestPatrolPacket::decode, RequestPatrolPacket::handle);
        CHANNEL.registerMessage(6, BookOpPacket.class,
                BookOpPacket::encode, BookOpPacket::decode, BookOpPacket::handle);
        CHANNEL.registerMessage(7, BindMaidPacket.class,
                BindMaidPacket::encode, BindMaidPacket::decode, BindMaidPacket::handle);
        CHANNEL.registerMessage(8, MaidListPacket.class,
                MaidListPacket::encode, MaidListPacket::decode, MaidListPacket::handle);
        CHANNEL.registerMessage(9, FlyToTargetPacket.class,
                FlyToTargetPacket::encode, FlyToTargetPacket::decode, FlyToTargetPacket::handle);
        CHANNEL.registerMessage(10, TempTargetPacket.class,
                TempTargetPacket::encode, TempTargetPacket::decode, TempTargetPacket::handle);
        CHANNEL.registerMessage(11, TempTargetStatePacket.class,
                TempTargetStatePacket::encode, TempTargetStatePacket::decode, TempTargetStatePacket::handle);
        CHANNEL.registerMessage(12, FlightTrackPacket.class,
                FlightTrackPacket::encode, FlightTrackPacket::decode, FlightTrackPacket::handle);
        // 右击女仆的飞行指令面板：S2C 打开 + C2S 飞往目标点
        CHANNEL.registerMessage(13, OpenMaidFlightPacket.class,
                OpenMaidFlightPacket::encode, OpenMaidFlightPacket::decode, OpenMaidFlightPacket::handle);
        CHANNEL.registerMessage(14, FlyMaidToTargetPacket.class,
                FlyMaidToTargetPacket::encode, FlyMaidToTargetPacket::decode, FlyMaidToTargetPacket::handle);
    }

    /* ==================== C2S：书操作（新建/删除/改名/选中） ==================== */

    /**
     * 早期内部【巡逻航图 · 书架操作】
     *
     * <p>动作：{@code create}（新建一条空轨道并选中）/ {@code delete}（删一条）/
     * {@code rename}（改名）/ {@code select}（切换当前编辑的那条）/
     * {@code delpoint}（删这条轨道的最后一个标记）/ {@code delat}（删第 N 个，N 走 text）/
     * {@code clear}（清空这条轨道的全部标记）。
     *
     * <p>【为什么合并成一个包而不是拆开】它们全是"改这本书"的同族小动作、字段也高度重合
     * （都要带 offHand + id），拆开只是多几份样板。动作字符串走 {@code writeUtf}。
     */
    public static class BookOpPacket {

        public final boolean offHand;
        public final String op;
        public final String id;
        public final String text;

        public BookOpPacket(boolean offHand, String op, String id, String text) {
            this.offHand = offHand;
            this.op = op == null ? "" : op;
            this.id = id == null ? "" : id;
            this.text = text == null ? "" : text;
        }

        public static void encode(BookOpPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
            buf.m_130072_(p.op, 16);
            buf.m_130072_(p.id, 64);
            buf.m_130072_(p.text, 256);
        }

        public static BookOpPacket decode(FriendlyByteBuf buf) {
            return new BookOpPacket(buf.readBoolean(), buf.m_130136_(16), buf.m_130136_(64), buf.m_130136_(256));
        }

        public static void handle(BookOpPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null) {
                    return;
                }
                ItemStack stack = editableChart(player, p.offHand);
                if (stack == null) {
                    return;
                }
                PatrolBook book = PatrolChartData.readBook(stack);
                switch (p.op) {
                    case "create" -> {
                        PatrolRoute r = book.create();
                        if (r == null) {
                            player.m_213846_(Component.m_237113_(
                                    "§c一本航图最多 " + PatrolBook.MAX_ROUTES + " 条轨道"));
                            return;
                        }
                        r.setClearance(PatrolCommand.defaultClearance());
                        PatrolChartData.writeBook(stack, book);
                        player.m_213846_(Component.m_237113_("§a已新建一条轨道「"
                                + r.displayName() + "」——进它的管理页点「开始标记」，再拿中键打点"));
                    }
                    case "delete" -> {
                        PatrolRoute gone = book.remove(p.id);
                        if (gone == null) {
                            return;
                        }
                        PatrolChartData.writeBook(stack, book);
                        // 【早期内部七百九十八】删轨道 = 连她脑子里那份深拷一起作废（
                        // 女仆还在沿它飞）。① 记进全服"已删除账本"（她不在已加载区块也能在下次被读到
                        // 时自行作废）；② 当场把已加载、绑着这条的立刻解绑，她马上回默认状态。
                        int cut = PatrolRevocation.revokeAndUnbind(player.m_9236_().m_7654_(), gone.id());
                        player.m_213846_(Component.m_237113_("§e已删除轨道「"
                                + gone.displayName() + "」"
                                + (cut > 0
                                   ? "§7（同时解除了 " + cut + " 只女仆对它的绑定，她们回到默认状态）"
                                   : "§7（绑定着它的女仆也会一并作废——不在场 / 未加载的，"
                                     + "等她下次被读到时自动解除）")));
                    }
                    case "rename" -> {
                        PatrolRoute r = book.byId(p.id);
                        if (r == null) {
                            return;
                        }
                        r.setName(p.text);
                        PatrolChartData.writeBook(stack, book);
                        player.m_213846_(Component.m_237113_("§a已改名为「" + r.displayName() + "」"));
                    }
                    case "select" -> {
                        if (!book.select(p.id)) {
                            return;
                        }
                        PatrolChartData.writeBook(stack, book);
                    }
                    // 【早期内部.1】删除标记改成服务端动作。
                    // 原来客户端本地改完再整本 SavePatrolPacket 写回——那条路要求客户端那份镜像
                    // 与服务端一致；一旦包的载荷有问题（见 sendBookOnly 的诊断），本地那份就会把
                    // 服务端的数据整本覆盖掉。改成"客户端只发意图"，镜像是从物品读回来的，不会打架。
                    // 早期内部.2：delpoint = 删最后一个；delat = 删第 N 个（"标记管理"页里逐条删）。
                    case "delpoint" -> {
                        PatrolRoute r = book.byId(p.id);
                        if (r == null || r.size() == 0) {
                            return;
                        }
                        r.removeAt(r.size() - 1);
                        PatrolChartData.writeBook(stack, book);
                        player.m_213846_(Component.m_237113_("§e「" + r.displayName()
                                + "」已删掉最后一个标记（还剩 " + r.size() + " 个）"));
                    }
                    case "delat" -> {
                        PatrolRoute r = book.byId(p.id);
                        if (r == null) {
                            return;
                        }
                        int idx = -1;
                        try {
                            idx = Integer.parseInt(p.text.trim());
                        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
                        }
                        if (idx < 0 || idx >= r.size()) {
                            return;
                        }
                        r.removeAt(idx);
                        PatrolChartData.writeBook(stack, book);
                        player.m_213846_(Component.m_237113_("§e「" + r.displayName()
                                + "」已删掉第 " + (idx + 1) + " 个标记（还剩 " + r.size() + " 个）"));
                    }
                    // 【R1127】标记管理页把第 N 个标记设为 / 取消减速点。
                    case "slowat" -> {
                        PatrolRoute r = book.byId(p.id);
                        if (r == null) {
                            return;
                        }
                        int idx = -1;
                        try {
                            idx = Integer.parseInt(p.text.trim());
                        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
                        }
                        if (idx < 0 || idx >= r.size()) {
                            return;
                        }
                        boolean slow = r.toggleSlow(idx);
                        PatrolChartData.writeBook(stack, book);
                        // 【R1128】绑定是深拷：改书不会自动落到女仆身上，必须同步一份。
                        int synced = PatrolChartData.syncSlowToBound(
                                player.m_9236_().m_7654_(), r.id(), idx, slow);
                        // 【R1151】范围与倍率文案跟着配置走：默认 5 → 10×10×10、0.1 → ×0.1
                        int size = (int) Math.round(PatrolFlight.slowHalf() * 2.0);
                        player.m_213846_(Component.m_237113_(slow
                                ? "§6已把「" + r.displayName() + "」第 " + (idx + 1)
                                  + " 个标记设为减速点（周围 " + size + "×" + size + "×" + size
                                  + " 内巡逻速度 ×" + PatrolFlight.slowScale()
                                  + (synced > 0 ? "，已同步 " + synced + " 只女仆" : "") + "）"
                                : "§7已取消「" + r.displayName() + "」第 " + (idx + 1)
                                  + " 个标记的减速点"));
                    }
                    case "clear" -> {
                        PatrolRoute r = book.byId(p.id);
                        if (r == null) {
                            return;
                        }
                        r.clear();
                        PatrolChartData.writeBook(stack, book);
                        player.m_213846_(Component.m_237113_(
                                "§e已清空「" + r.displayName() + "」的全部标记"));
                    }
                    // 【R1113】独立目标点：与轨道同一套"客户端只发意图、服务端改书"口径
                    case "tdelete" -> {
                        PatrolTarget gone = book.removeTarget(p.id);
                        if (gone == null) {
                            return;
                        }
                        PatrolChartData.writeBook(stack, book);
                        player.m_213846_(Component.m_237113_(
                                "§e已删除目标点「" + gone.displayName() + "」"));
                    }
                    case "trename" -> {
                        PatrolTarget t = book.targetById(p.id);
                        if (t == null) {
                            return;
                        }
                        t.setName(p.text);
                        PatrolChartData.writeBook(stack, book);
                        player.m_213846_(Component.m_237113_(
                                "§a目标点已改名为「" + t.displayName() + "」"));
                    }
                    default -> {
                        return;
                    }
                }
                // 改完统一回推一版（含女仆名单，因为删除/改选中都可能影响"哪些女仆在用"的显示）
                sendBook(player, stack, p.offHand, false);
            });
        }

    }

    /* ==================== S2C：女仆名单 ==================== */

    /**
     * 早期内部：把"当前有哪些女仆在用这本航图的哪条轨道"发给客户端（界面里的女仆名单用）。
     *
     * <p>只报**这位玩家自己的**女仆（与排班表 {@code ScheduleNetworking.openFor} 同口径），
     * 并带上"她绑的是哪条 id"——界面据此显示"这条轨道被谁用着"，也让玩家在名单里
     * **直接绑定/解绑**。
     *
     * <p>字段：每行 {uuid, 名字, 绑定的轨道id（空=没绑）}，都是字符串。
     */
    public static class MaidListPacket {

        public final boolean offHand;
        public final List<String[]> rows;

        public MaidListPacket(boolean offHand, List<String[]> rows) {
            this.offHand = offHand;
            this.rows = rows;
        }

        public static void encode(MaidListPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
            buf.m_130130_(p.rows.size());
            for (String[] row : p.rows) {
                buf.m_130072_(row.length > 0 ? row[0] : "", 64);
                buf.m_130072_(row.length > 1 ? row[1] : "", 128);
                buf.m_130072_(row.length > 2 ? row[2] : "", 64);
            }
        }

        public static MaidListPacket decode(FriendlyByteBuf buf) {
            // 【顺序必须与 encode 一字不差】encode 是 bool → varint → rows；这里上一版写成
            // varint → rows → bool，第一次真发包就报 "found 57 bytes extra whilst reading
            // packet clientbound/minecraft:custom_payload"（字段整体错位 1 字节 + 剩余）。
            boolean offHand = buf.readBoolean();
            int n = buf.m_130242_();
            List<String[]> rows = new ArrayList<>(Math.max(0, Math.min(n, 256)));
            for (int i = 0; i < n && i < 256; i++) {
                rows.add(new String[]{buf.m_130136_(64), buf.m_130136_(128), buf.m_130136_(64)});
            }
            return new MaidListPacket(offHand, rows);
        }

        public static void handle(MaidListPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            if (ctx.get().getDirection()
                    != net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT) {
                return;
            }
            ctx.get().enqueueWork(() -> com.maidsmart.client.PromaidClientSetup.updatePatrolMaids(p));
        }

    }

    /* ==================== C2S：女仆绑定 / 解绑（界面里点） ==================== */

    /**
     * 早期内部【界面内绑定/解绑】——「跟建造模式的女仆管理同款，
     * 可以将女仆绑到某个区块。」
     *
     * <p>旧版解绑只能"潜行 + 右键女仆"，那个手势既不显眼、又踩了两个坑（服务端两条交互入口
     * 只挂了一条；{@code isCrouching} 读的是 Pose、与包里的 shift 位差一拍）。现在改成**在界面里点**：
     * 轨道管理页每行一个「绑定 / 解绑」按钮，动作走这个包——与手册的建造"绑定到区块"完全是同一套。
     *
     * @param maidUuid 目标女仆；{@code routeId} 为空 = 解绑，非空 = 绑到那条轨道（必须是本书里已闭环的那条）
     */
    public static class BindMaidPacket {

        public final boolean offHand;
        public final String maidUuid;
        public final String routeId;

        public BindMaidPacket(boolean offHand, String maidUuid, String routeId) {
            this.offHand = offHand;
            this.maidUuid = maidUuid == null ? "" : maidUuid;
            this.routeId = routeId == null ? "" : routeId;
        }

        public static void encode(BindMaidPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
            buf.m_130072_(p.maidUuid, 64);
            buf.m_130072_(p.routeId, 64);
        }

        public static BindMaidPacket decode(FriendlyByteBuf buf) {
            return new BindMaidPacket(buf.readBoolean(), buf.m_130136_(64), buf.m_130136_(64));
        }

        public static void handle(BindMaidPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null) {
                    return;
                }
                ItemStack stack = editableChart(player, p.offHand);
                if (stack == null) {
                    return;
                }
                com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid =
                        findOwnMaid(player, p.maidUuid);
                if (maid == null) {
                    player.m_213846_(Component.m_237113_("§c找不到那只女仆（不在附近 / 不是你的）"));
                    return;
                }
                // 解绑
                if (p.routeId.isEmpty()) {
                    boolean had = PatrolChartData.bound(maid);
                    PatrolChartData.unbind(maid);
                    PatrolFlight.forget(maid);
                    player.m_213846_(Component.m_237113_(had
                            ? "§e✦ §f已给 §b" + com.maidsmart.tool.PromaidLog.nameOf(maid)
                              + " §f解除巡逻轨道——她回到扫帚模式原本的平时行为"
                            : "§7这只女仆本来就没绑巡逻轨道"));
                    sendBook(player, stack, p.offHand, false);
                    return;
                }
                // 绑定
                PatrolBook book = PatrolChartData.readBook(stack);
                PatrolRoute route = book.byId(p.routeId);
                if (route == null) {
                    player.m_213846_(Component.m_237113_("§c那条轨道已经不在这本航图里了"));
                    return;
                }
                if (route.size() < PatrolRoute.MIN_POINTS || !route.closed()) {
                    // 【早期内部.3：强制绑定，门禁降级为提醒】原来这两条是"不绑"的硬拦；按玩家要求
                    // （「连接方面就不要再加入门禁了，强制连接，后果由玩家自己负责。原来那些门禁
                    // 可以作为一个提醒」）改成照绑 + 提醒。注意：她会不会真的飞仍由 PatrolFlight.effective
                    // 判（≥3 点且闭环才生效）——数据先落到她身上，玩家补完点/连接后自然生效。
                    player.m_213846_(Component.m_237113_(route.closed()
                            ? "§e⚠ 「" + route.displayName() + "」只有 " + route.size()
                              + " 个标记（少于 " + PatrolRoute.MIN_POINTS
                              + " 个围不成环）——按你说的先绑上了，但这样她起飞不了"
                            : "§e⚠ 「" + route.displayName() + "」还没连成闭环——按你说的先绑上了，"
                              + "点「连接」之后她才会开始巡逻"));
                }
                PatrolGeometry.Report rep = PatrolValidation.geometryOnly(route);
                if (!PatrolChartData.bind(maid, route)) {
                    player.m_213846_(Component.m_237113_("§c绑定失败（写入实体数据出错，看日志）"));
                    return;
                }
                PatrolFlight.forget(maid);
                player.m_213846_(Component.m_237113_("§a✦ 已把「" + route.displayName() + "」交给 §b"
                        + com.maidsmart.tool.PromaidLog.nameOf(maid) + "§a：" + route.describe()));
                // 原来的几何/半径门禁 → ⚠ 提醒（见 PatrolValidation.warnings）；放在"已交给"之后，
                // 免得玩家把提醒误读成"没绑上"
                for (String line : PatrolValidation.warnings(rep)) {
                    if (route.size() >= PatrolRoute.MIN_POINTS && route.closed()) {
                        player.m_213846_(Component.m_237113_(line));
                    }
                }
                if (!PatrolCommand.radiusAllowed(rep.radius())) {
                    player.m_213846_(Component.m_237113_(String.format(
                            "§e⚠ 轨道半径 %.0f 格超过上限（config: combat.patrol.maxRadius）"
                                    + "——已按你的要求绑上；超远航线她不一定能一直跟得上",
                            rep.radius())));
                }
                String missing = missingFor(maid);
                if (missing != null) {
                    player.m_213846_(Component.m_237113_("§e还差一步才会开始巡逻：" + missing));
                }
                sendBook(player, stack, p.offHand, false);
            });
        }

    }

    /**
     * 巡逻要生效还差什么（可读文本；null = 齐了）。只报告、不阻止绑定——
     * 判据与 {@code PatrolFlight.effective} 一一对应。
     */
    private static String missingFor(com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        StringBuilder sb = new StringBuilder();
        // R1116：判据与 PatrolFlight.effective 同步——驾驶飞行载具（R1114）与扫帚同权；
        // home 只看标志位，不再要求限制圈心（只开 home 没画圈的玩家同样在巡逻）。
        if (!com.maidsmart.combat.MaidBroomKit.isBroomTask(maid)
                && !com.maidsmart.patrol.PatrolFlight.onFlyingVehicle(maid)) {
            sb.append("把她的任务切成「扫帚模式」或让她驾驶飞行载具");
        }
        if (!maid.isHomeModeEnable()
                && !com.maidsmart.patrol.PatrolFlight.onFlyingVehicle(maid)) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append("开启她的「在家模式」（巡逻替代的就是守家盘旋；驾驶飞行载具时可免）");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 按 uuid 找**这位玩家的**自家女仆（找不到 / 不是他的 → null） */
    private static com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid findOwnMaid(
            ServerPlayer player, String uuid) {
        try {
            java.util.UUID id = java.util.UUID.fromString(uuid);
            for (var m : ownMaids(player)) {
                if (id.equals(m.m_20148_())) {
                    return m;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
        return null;
    }

    /** 维度扫描用的巨箱（只取**已加载**区块里的实体，未加载的本来也不该被界面管） */
    private static final net.minecraft.world.phys.AABB WHOLE_DIMENSION =
            new net.minecraft.world.phys.AABB(-3.0E7, -2048.0, -3.0E7, 3.0E7, 2048.0, 3.0E7);

    /**
     * 这位玩家**自己的、活着的**女仆（按"离玩家近→远"排）。
     *
     * <p>【早期内部：从 64 格放宽到整个维度】
     *
     * 结果"她在家门口、我站在航图边上"就绑不上。轨道是写在**她身上**的，人在哪都不影响，
     * 所以这里跟手册同口径：全维度、只筛"自己的 + 活着"。
     */
    private static List<com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid> ownMaids(
            ServerPlayer player) {
        try {
            // R1755：不再用 ±3000 万格的巨型 AABB 走实体分块查询——1.21.1 的分块存储
            // 对这种跨 20 万区块的查询会漏实体（粉丝实测：超平坦、女仆就在身边，
            // 航图里一只都扫不到）。改为直接遍历本维度的全部已加载实体，
            // 同口径只筛「自己的 + 活着」；归属判定加 UUID 兜底。
            List<com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid> maids =
                    new ArrayList<>();
            for (com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid m
                    : com.maidsmart.tool.MaidRoster.in(player.m_9236_().m_7654_(),
                            (net.minecraft.server.level.ServerLevel) player.m_9236_())) {
                if (m.m_6084_() && isOwnMaid(m, player)) {
                    maids.add(m);
                }
            }
            maids.sort(java.util.Comparator
                    .comparingDouble((com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid m)
                            -> m.m_20280_(player))
                    .thenComparing(m -> com.maidsmart.tool.PromaidLog.nameOf(m)));
            com.maidsmart.tool.PromaidLog.log("巡逻航图", "全维度女仆扫描：本维度 "
                    + maids.size() + " 只自己的女仆（"
                    + player.m_6302_() + "）");
            return maids;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
            return new ArrayList<>();
        }
    }

    /** R1755：归属判定——直接引用比不中时用 UUID 兜底（getOwner 解析不到也不会认错主人）。 */
    private static boolean isOwnMaid(
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid,
            ServerPlayer player) {
        if (maid.m_269323_() == player) {
            return true;
        }
        try {
            java.util.UUID ownerId = maid.m_21805_();
            return ownerId != null && ownerId.equals(player.m_20148_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
            return false;
        }
    }

    /* ==================== 服务端：统一的"回推一版界面数据" ==================== */

    /**
     * 把这本书的当前状态 + 女仆名单发给玩家（{@code open=true} 时客户端会开屏）。
     *
     * <p>所有**玩家动作**触发的改书（打开、保存、连接、书操作、打点、绑定）都走这一个出口——
     * 口径只有一处，免得出现"改了数据但界面没刷新"。它带一份女仆名单（那是一次全维度实体扫描，
     * 只在玩家动作时做；0.5 秒一次的定时刷新走 {@link #sendBookOnly}，不带）。
     */
    public static void sendBook(ServerPlayer player, ItemStack stack, boolean offHand, boolean open) {
        try {
            sendBookOnly(player, stack, offHand, open);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new MaidListPacket(offHand, collectOwnMaids(player)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /**
     * 只回"书 + 校验"，**不带女仆名单**——给界面每 0.5 秒的定时刷新用。
     *
     * <p>【为什么单独拆出来】女仆名单要扫全维度自己的女仆（见 {@link #ownMaids}），
     * 每 0.5 秒扫一次没必要：名单只在"玩家自己绑定/解绑"或"女仆进出已加载区块"时才会变，
     * 而前者本来就会推一版带名单的。
     */
    public static void sendBookOnly(ServerPlayer player, ItemStack stack, boolean offHand, boolean open) {
        try {
            // 【只在开屏（右键）时留痕】0.5 秒一次的定时刷新不记，免得把 latest.log 刷满
            if (open) {
                diagSrv(player, stack, "sendBookOnly open=true offHand=" + offHand);
            }
            PatrolBook book = PatrolChartData.readBook(stack);
            PatrolRoute sel = book.selected();
            // 【早期内部.2 界面只报几何】净空已不是门槛，界面里也就不再显示"有方块挡路"这类提示
            // （）。净空只在点「连接」那一下回一句黄字提醒，
            // 以及 /maid_smart broom_patrol status 里查。
            PatrolGeometry.Report rep = PatrolValidation.geometryOnly(sel);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenPatrolPacket(
                    open, offHand, book.save(),
                    new ArrayList<>(rep.problems()), new ArrayList<>(rep.notes()),
                    rep.length(), rep.seconds(),
                    findEligibleMaid(player) != null, dimensionOf(player)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /* ==================== 「飞过去」：同行/拴绳状态识别 ==================== */

    /** 玩家所在维度 id（与目标点里存的那一份同一口径） */
    private static String dimensionOf(ServerPlayer player) {
        try {
            return player.m_9236_().m_46472_().m_135782_().toString();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
            return "";
        }
    }

    /** 这一下「飞过去」该由哪只女仆执行——只有四种"她载着玩家"的状态才算：
     * 同乘扫帚 / 同乘飞行载具且女仆在驾驶位 / 武装拴绳挂在空袭女仆下 / 挂在扫帚女仆下。
     * 武装拴绳**已绑但还没起飞**（牵绳档）也认：R1116 玩家要的正是"绑住她再点飞过去"。
     * 不满足 = 界面里不出现「飞过去」。 */
    public static com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid findEligibleMaid(
            ServerPlayer player) {
        try {
            net.minecraft.world.entity.Entity vehicle = player.m_20202_();
            if (vehicle != null) {
                // 扫帚：两种座位都认（玩家驾驶 / 女仆驾驶）
                if (vehicle instanceof com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom) {
                    for (net.minecraft.world.entity.Entity p : vehicle.m_20197_()) {
                        if (p instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                                && maid.m_269323_() == player && !maid.isHomeModeEnable()) {
                            return maid;
                        }
                    }
                } else if (com.maidsmart.combat.MaidMountCompat.isFlyingVehicle(vehicle)) {
                    // 飞行载具只认"女仆在驾驶位（0 号座）、玩家坐副驾"——玩家自己开的时候
                    // 方向盘在玩家手里，RideBindManager 会整段让位，点了也不会飞。
                    net.minecraft.world.entity.Entity first = vehicle.m_146895_();
                    if (first instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid
                            && maid.m_269323_() == player && !maid.isHomeModeEnable()) {
                        return maid;
                    }
                }
            }
            for (com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid : ownMaids(player)) {
                // 【R1118】守家（home）的女仆只读：航图里不出现「飞过去」。
                if (maid.isHomeModeEnable()) {
                    continue;
                }
                // 【R1116·点5】用 tetheredPlayer（牵绳档也算）：空袭女仆还没起飞时
                // 玩家已经被绳子绑住了她，这一趟「飞过去」正是让她起飞、把下面的人拖走。
                if (com.maidsmart.combat.GunnerTetherManager.tetheredPlayer(maid) != player) {
                    continue;
                }
                // 【R1118】不再要求任务模式是扫帚/空袭/骑载具：拴绳能绑任何任务模式，
                // 「飞过去」就认同一条链路。没有鞘翅/推进剂时由飞行链路自己报"还差什么"。
                return maid;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
        return null;
    }

    /**
     * 严格归属（多人的最后一道闸）：只有女仆的**主人本人**能让她执行航图指令。
     *
     * <p>{@link #findEligibleMaid} 已经只从"自己的女仆 / 自己同乘或拴着的女仆"里挑，这里再按
     * {@code getOwner() == player} 复核一次——防同乘玩家（B 坐 A 的女仆开的飞机副驾）在
     * 以后改动或新增链路时被误当成"可指挥者"。
     */
    private static boolean ownedBy(ServerPlayer player,
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        try {
            return maid != null && maid.m_269323_() == player;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
            return false;
        }
    }

    /**
     * 【R1124】「飞过去」前置条件：返回 null = 她能飞；否则返回给玩家的具体原因。
     * 只判"她这身装备 / 这辆车能不能飞"，关系判断仍由 {@link #findEligibleMaid} 负责。
     */
    public static String flyBlockedReason(
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid) {
        try {
            net.minecraft.world.entity.Entity mount = maid.m_20202_();
            if (mount instanceof com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom) {
                // 扫帚只会被"扫帚模式"的自己驱动；换任务后它不会自己飞。
                // R1125：玩家驾驶 + 女仆同乘（原版 女仆框架 扫帚）也放行——「飞过去」期间由她接管。
                if (com.maidsmart.combat.MaidBroomKit.isBroomTask(maid)) {
                    return null;
                }
                if (((com.github.tartaricacid.touhoulittlemaid.entity.item.EntityBroom) mount).m_6688_() instanceof net.minecraft.world.entity.player.Player) {
                    return null;
                }
                return "她的任务不是扫帚模式，扫帚不会起飞";
            }
            if (mount != null && com.maidsmart.combat.MaidMountCompat.isFlyingVehicle(mount)) {
                return com.maidsmart.combat.MaidMountCompat.flightOutOfFuel(mount)
                        ? "载具没电了，先给它充电" : null;
            }
            if (mount != null) {
                return "她正被载具载着，先让她下车再飞";
            }
            // 没有载具：看扫帚（自己召唤）或鞘翅两条路，任一条齐了就能飞。
            boolean canBroom = com.maidsmart.combat.MaidBroomKit.isBroomTask(maid)
                    && com.maidsmart.combat.MaidBroomKit.isModeActive(maid);
            boolean canElytra = com.maidsmart.combat.MaidFlightKit.hasElytra(maid)
                    && com.maidsmart.combat.MaidFlightKit.hasFlightPropellant(maid);
            if (canBroom || canElytra) {
                return null;
            }
            java.util.List<String> missing = new java.util.ArrayList<>();
            if (com.maidsmart.combat.MaidBroomKit.isBroomTask(maid)) {
                String broomMissing = com.maidsmart.combat.MaidBroomKit.missingParts(maid);
                if (broomMissing != null) {
                    missing.add(broomMissing);
                }
            }
            if (!com.maidsmart.combat.MaidFlightKit.hasElytra(maid)) {
                missing.add("可用鞘翅");
            }
            if (!com.maidsmart.combat.MaidFlightKit.hasFlightPropellant(maid)) {
                missing.add("烟花火箭/孔雀羽扇/位移法术");
            }
            return missing.isEmpty() ? "没有可用的飞行方式"
                    : "缺少 " + String.join("、", missing);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
            return null; // 探测异常不拦（交回飞行链路自己报"还差什么"）
        }
    }

    /**
     * 按 UUID 在玩家附近找自己的女仆。右击面板是"对着某一只"打开的，之后几拍她可能被吹偏，
     * 所以给 64 格窗；找不到 = 她跑远了/换维度了，指令作废。
     */
    static com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maidById(
            ServerPlayer player, String id) {
        try {
            if (player == null || id == null || id.isEmpty()) {
                return null;
            }
            java.util.UUID u = java.util.UUID.fromString(id);
            for (com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid m
                    : player.m_9236_().m_6443_(
                    com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid.class,
                    player.m_20191_().m_82377_(64.0, 64.0, 64.0),
                    x -> x.m_20148_().equals(u))) {
                return m;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
        return null;
    }

    /**
     * 取消这一轮瞄准。从"右击女仆"面板进来的（绑定了女仆）还要把**这一趟飞行指令**一起解除，
     * 也就是玩家口径的"右击解除打标和运作状态"；从航图里直接进的临时目标保持旧口径（只退模式）。
     */
    private static void cancelAim(ServerPlayer player) {
        try {
            java.util.UUID bound = PatrolMarking.boundMaid(player);
            if (bound != null) {
                com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid =
                        maidById(player, bound.toString());
                if (maid != null) {
                    PatrolTempTarget.clearForMaid(maid, "玩家取消", false);
                    MaidTravelTarget.cancel(maid, "玩家取消");
                    player.m_213846_(Component.m_237113_(
                            "§7已解除临时目标与飞行指令（" + com.maidsmart.tool.PromaidLog.nameOf(maid) + "）"));
                }
            } else {
                player.m_213846_(Component.m_237113_("§7已取消设置临时目标点。"));
            }
            PatrolMarking.stop(player);
            sendMarking(player, false, "");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /** 准星方块 → 书里的普通目标点（红色菱形）；放完不退出，可连续放置 */
    private static void lockBookTarget(ServerPlayer player, ItemStack stack, TempTargetPacket p) {
        try {
            double dx = player.m_20185_() - (p.x + 0.5);
            double dy = player.m_20186_() - (p.y + 0.5);
            double dz = player.m_20189_() - (p.z + 0.5);
            double range = p.op == TempTargetPacket.OP_LOCK_MAP
                    ? TempTargetPacket.MAP_LOCK_RANGE
                    : com.maidsmart.build.IndexStoneService.LOCK_RANGE;
            if (dx * dx + dy * dy + dz * dz > range * range) {
                player.m_213846_(Component.m_237113_("§c这一格太远了，走近一点再按中键。"));
                return;
            }
            Vec3 at = new Vec3(p.x + 0.5, p.y + 0.5, p.z + 0.5);
            PatrolBook book = PatrolChartData.readBook(stack);
            PatrolTarget t = book.addTarget(at, dimensionOf(player));
            if (t == null) {
                player.m_213846_(Component.m_237113_(
                        "§c目标点已满（上限 " + PatrolBook.MAX_TARGETS + " 个），先去目标点页删几个"));
                return;
            }
            PatrolChartData.sign(stack, player);
            PatrolChartData.writeBook(stack, book);
            sendBook(player, stack, false, false);
            player.m_213846_(Component.m_237113_(String.format(
                    "§c◆ 目标点「%s」已记录 (%.1f, %.1f, %.1f)（共 %d 个）",
                    t.displayName(), at.f_82479_, at.f_82480_, at.f_82481_,
                    book.targets().size())));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /** 右击女仆：把"这只女仆的飞行指令面板"发给主人（条件与原因一起带上，界面只负责显示） */
    public static void openMaidFlight(ServerPlayer player,
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid,
            InteractionHand hand) {
        try {
            if (player == null || maid == null) {
                return;
            }
            ItemStack stack = player.m_21120_(hand);
            if (stack == null || stack.m_41619_() || !PatrolChartKit.isChart(stack)) {
                return;
            }
            String blocked = flyBlockedReason(maid);
            PatrolBook book = PatrolChartData.readBook(stack);
            boolean offHand = hand == InteractionHand.OFF_HAND;
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new OpenMaidFlightPacket(maid.m_20148_().toString(),
                            com.maidsmart.tool.PromaidLog.nameOf(maid),
                            blocked == null, blocked == null ? "" : blocked,
                            offHand, book.save(), dimensionOf(player)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /**
     * 这位玩家自己的女仆 → {uuid, 显示名, 绑定的轨道id}。
     *
     * <p>【口径】全维度、自己的、活着的（见 {@link #ownMaids}）——与手册的"建造/女仆管理"那套同源，
     * 因为轨道的正门就是"进轨道管理页把女仆绑上去"。上限 {@code MaidListPacket} 的编码里卡 256 行。
     */
    private static List<String[]> collectOwnMaids(ServerPlayer player) {
        List<String[]> out = new ArrayList<>();
        try {
            for (var m : ownMaids(player)) {
                if (out.size() >= 256) {
                    break;
                }
                PatrolRoute bound = PatrolChartData.readMaid(m);
                out.add(new String[]{m.m_20148_().toString(),
                        com.maidsmart.tool.PromaidLog.nameOf(m),
                        bound == null ? "" : bound.id()});
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
        return out;
    }

    /* ==================== S2C：打开界面 ==================== */

    /** 服务端：把整本航图 + 校验发给玩家，客户端据此开屏 */
    public static void openFor(ServerPlayer player, InteractionHand hand) {
        try {
            ItemStack stack = player.m_21120_(hand);
            boolean offHand = hand == InteractionHand.OFF_HAND;
            // 旧档迁移的落点：如果这本书还是 早期内部 的单条结构，readBook 已经把它包成第一条；
            // 这里顺手写回一次，玩家下次打开就不用再迁（幂等）。
            PatrolBook book = PatrolChartData.readBook(stack);
            PatrolChartData.writeBook(stack, book);
            PatrolChartData.refreshMarked(stack); // 【R1129】旧版打过点的书补"用过"标志
            // 【早期内部】右键回到界面 = 标记这一段结束（
            //
            boolean wasMarking = PatrolMarking.active(player);
            String markId = PatrolMarking.routeId(player);
            sendBook(player, stack, offHand, true);
            if (wasMarking) {
                PatrolMarking.stop(player);
                sendMarking(player, false, "");
                if (PatrolMarking.TARGET_MODE.equals(markId)) {
                    player.m_213846_(Component.m_237113_(
                            "§7目标点标记已结束——进「目标点管理」可以改名/删除，或选「飞过去」"));
                } else if (!markId.isEmpty()) {
                    player.m_213846_(Component.m_237113_(
                            "§7标记已结束——点「§a连接§7」把首尾接成闭环，通过后这条轨道才能用"));
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /** S2C：打开（open=true）或刷新（open=false）轨道编辑界面（带整本书） */
    public static class OpenPatrolPacket {

        /**
         * true = 请求开屏（玩家右键物品）；false = 只是刷新（界面开着时定时拉取/书操作后的回推）。
         *
         * <p>【为什么这个字段是必须的】旧版没有它、客户端恒按"开屏"处理，于是玩家按 ESC 关掉
         * 界面之后，**上一次请求的响应（1~2 拍后到）会把编辑器重新弹出来**——新屏又每 10 拍
         * 请求一次，变成"关不掉"。刷新必须与开屏在协议上可区分。
         */
        public final boolean open;
        public final boolean offHand;
        /** 整本书（多条轨道 + 当前选中）—— 早期内部 起不再只发单条 */
        public final net.minecraft.nbt.CompoundTag book;
        public final List<String> problems;
        public final List<String> notes;
        public final double length;
        public final double seconds;
        /** 玩家此刻是否与自己的女仆同行/被拴着（决定「飞过去」是否出现） */
        public final boolean canFlyToTarget;
        /** 玩家所在维度（界面拿它与目标点维度比较，跨维度按钮变暗） */
        public final String playerDim;

        public OpenPatrolPacket(boolean open, boolean offHand, net.minecraft.nbt.CompoundTag book,
                                List<String> problems, List<String> notes,
                                double length, double seconds,
                                boolean canFlyToTarget, String playerDim) {
            this.open = open;
            this.offHand = offHand;
            this.book = book;
            this.problems = problems;
            this.notes = notes;
            this.length = length;
            this.seconds = seconds;
            this.canFlyToTarget = canFlyToTarget;
            this.playerDim = playerDim == null ? "" : playerDim;
        }

        public static void encode(OpenPatrolPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.open);
            buf.writeBoolean(p.offHand);
            buf.m_130079_(p.book);
            writeList(buf, p.problems);
            writeList(buf, p.notes);
            buf.writeDouble(p.length);
            buf.writeDouble(p.seconds);
            buf.writeBoolean(p.canFlyToTarget);
            buf.m_130072_(p.playerDim, 128);
        }

        public static OpenPatrolPacket decode(FriendlyByteBuf buf) {
            return new OpenPatrolPacket(buf.readBoolean(), buf.readBoolean(), buf.m_130260_(),
                    readList(buf), readList(buf), buf.readDouble(), buf.readDouble(),
                    buf.readBoolean(), buf.m_130136_(128));
        }

        public static void handle(OpenPatrolPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            if (ctx.get().getDirection()
                    != net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT) {
                return;
            }
            ctx.get().enqueueWork(() -> com.maidsmart.client.PromaidClientSetup.openPatrolScreen(p));
        }

    }

    /* ==================== C2S：保存（早期内部.1 已删除） ==================== */
    //
    // 【为什么删掉 SavePatrolPacket】它原本让客户端"本地改完标记 → 整本写回"。
    // 那条路的前提是"客户端那份镜像和服务端一致"；一旦包的载荷有问题（玩家实测就是这种：
    // 服务端推来的书是空的），客户端就会拿一份**空书**整本覆盖服务端物品，把数据抹掉。
    // 现在删几个标记/清空都走 {@link BookOpPacket} 的 delpoint/clear——客户端只发意图，
    // 数据只由服务端从物品读→改→写，镜像再由物品同步回来。少一条能抹数据的路径。

    /* ==================== C2S：开始 / 结束标记 ==================== */

    /**
     * 早期内部【开始标记 / 结束标记】——
     * 「在这个轨道上面，可以点击按钮"开始标记"。开始标记之后玩家会暂时退出那个界面，系统也会提示玩家，
     * 这个时候可以开始进行标记了，点击鼠标中键进行标记。注意，如果你没有点击这个开始标记这个方式，
     * 那么你使用中键是没有任何用处的。」
     *
     * <p>所以中键打点的"总闸"在这里：开 = 写 {@link PatrolMarking}，并回一条怎么打点的提示；
     * 关 = 清掉。打点包自己再查一次（见 {@link MarkPatrolPointPacket}），两道判据同源。
     */
    public static class StartMarkingPacket {

        public final boolean offHand;
        public final String routeId;
        public final boolean start;

        public StartMarkingPacket(boolean offHand, String routeId, boolean start) {
            this.offHand = offHand;
            this.routeId = routeId == null ? "" : routeId;
            this.start = start;
        }

        public static void encode(StartMarkingPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
            buf.m_130072_(p.routeId, 64);
            buf.writeBoolean(p.start);
        }

        public static StartMarkingPacket decode(FriendlyByteBuf buf) {
            return new StartMarkingPacket(buf.readBoolean(), buf.m_130136_(64), buf.readBoolean());
        }

        public static void handle(StartMarkingPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null) {
                    return;
                }
                if (!p.start) {
                    PatrolMarking.stop(player);
                    sendMarking(player, false, "");
                    player.m_213846_(Component.m_237113_("§e已结束标记。"));
                    return;
                }
                // 【打标只认主手】副手拿着航图不算：打标要的是"此刻手上这件东西"——
                // 切到别的东西就当暂时放下（客户端不再发中键包），切回航图接着用。
                ItemStack stack = heldChart(player, false);
                if (stack == null) {
                    PatrolMarking.stop(player);
                    sendMarking(player, false, "");
                    player.m_213846_(Component.m_237113_(
                            "§c打标要把巡逻航图拿在主手——副手不算，标记未开始"));
                    return;
                }
                final boolean off = false;
                if (!PatrolChartData.canUse(stack, player)) {
                    // R1130：标记态是"玩家自己的状态"，不绑航图——换手拿别人的书也能走到这里。
                    PatrolMarking.stop(player);
                    sendMarking(player, false, "");
                    player.m_213846_(Component.m_237113_("§c这本航图署的不是你的名字，不能在上面标记"));
                    return;
                }
                PatrolBook book = PatrolChartData.readBook(stack);
                // 【R1113】目标点标记：不依赖任何轨道，每按一次中键新增一个独立目标点
                if (PatrolMarking.TARGET_MODE.equals(p.routeId)) {
                    PatrolMarking.start(player, PatrolMarking.TARGET_MODE);
                    sendMarking(player, true, PatrolMarking.TARGET_MODE);
                    player.m_213846_(Component.m_237113_(
                            "§c✦ 开始标记目标点——退出界面后按 §e鼠标中键§c 记录一个红色目标点"));
                    player.m_213846_(Component.m_237113_(
                            "§7可以连续按；再右键航图回来就能在「目标点管理」里看到，并选「飞过去」"));
                    sendBook(player, stack, false, false);
                    return;
                }
                PatrolRoute route = book.byId(p.routeId);
                if (route == null) {
                    route = book.selected();
                }
                if (route == null) {
                    PatrolMarking.stop(player);
                    sendMarking(player, false, "");
                    player.m_213846_(Component.m_237113_(
                            "§c这本航图里还没有轨道——先在界面里点「＋ 创建一个轨道」"));
                    return;
                }
                // 选中它：之后"当前选中那条"（连接）都跟着它，不会因为别处点过一下就跑掉
                book.select(route.id());
                if (route.size() == 0) {
                    route.setClearance(PatrolCommand.defaultClearance());
                }
                PatrolChartData.writeBook(stack, book);
                PatrolMarking.start(player, route.id());
                sendMarking(player, true, route.id());
                player.m_213846_(Component.m_237113_(
                        "§a✦ 开始标记「" + route.displayName() + "」——你现在可以退出界面去飞了"));
                player.m_213846_(Component.m_237113_(
                        "§f手持航图、飞到位置上，按 §e鼠标中键§f 打一个标记（§7不用潜行§f）"));
                player.m_213846_(Component.m_237113_(
                        "§7打够了：§e再次右键空气§7 回到界面，点「§a连接§7」把首尾接成闭环"));
                sendBook(player, stack, false, false);
            });
        }

    }

    /* ==================== S2C：标记态（客户端预览据此高亮 + 画牵引线） ==================== */

    public static class MarkingStatePacket {

        public final boolean marking;
        public final String routeId;

        public MarkingStatePacket(boolean marking, String routeId) {
            this.marking = marking;
            this.routeId = routeId == null ? "" : routeId;
        }

        public static void encode(MarkingStatePacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.marking);
            buf.m_130072_(p.routeId, 64);
        }

        public static MarkingStatePacket decode(FriendlyByteBuf buf) {
            return new MarkingStatePacket(buf.readBoolean(), buf.m_130136_(64));
        }

        public static void handle(MarkingStatePacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            if (ctx.get().getDirection()
                    != net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT) {
                return;
            }
            ctx.get().enqueueWork(() -> com.maidsmart.client.PromaidClientSetup.updatePatrolMarking(p));
        }

    }

    /** 服务端：把标记态发给这位玩家（客户端预览用） */
    private static void sendMarking(ServerPlayer player, boolean marking, String routeId) {
        try {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new MarkingStatePacket(marking, routeId));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /**
     * 【R1182】外部原因强制结束标记态（武装拴绳断链、解除挂载等）——状态机与客户端
     * 的高亮/瞄准一起收，别把玩家留在"还在打标"的界面上。
     *
     * <p>只做减法：本来没在标记就一个字都不动（不会凭空给谁发一句提示）。
     * 与 {@code openFor} 里"右键回到界面 = 标记结束"同一套收尾（{@link PatrolMarking#stop}
     * + {@link #sendMarking}），口径只有这一处。
     */
    public static void stopMarking(ServerPlayer player, String why) {
        try {
            if (player == null || !PatrolMarking.active(player)) {
                return;
            }
            PatrolMarking.stop(player);
            sendMarking(player, false, "");
            player.m_213846_(Component.m_237113_(
                    "§7标记模式已结束（" + (why == null || why.isEmpty() ? "状态已解除" : why) + "）"));
            com.maidsmart.tool.PromaidLog.log("巡逻航图", "标记强制结束("
                    + (why == null ? "" : why) + ")：玩家=" + player.m_7755_().getString());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /* ==================== C2S：打点（仅标记态） ==================== */

    /**
     * 早期内部【中键打点】——
     * 「应该改成直接拿着此物品进行中键的时候就算标记一个标记。」+「如果你没有点击这个开始标记
     * 这个方式，那么你使用中键是没有任何用处的。」
     *
     * <p>早期内部.2：一度按玩家意见加过"必须站在地面上"这道闸；随后玩家实测反馈
     * 「玩家在空中使用鼠标中键进行标记还是没用的」——拦住的正是这道闸。现已**撤掉**：
     * 拿着航图 + 处于标记态，空中地面都能记（高度原样记下）。也不再要求潜行，
     * 并且**不看 {@code onGround}**（骑扫帚时那个位本来就不可靠：乘客的 onGround 是从车辆那边
     * 继承/滞后的，站在地上骑扫帚也会读成空中，反之亦然）。
     *
     * <p>⇒ 两道闸：<b>① 必须先"开始标记"</b>（{@link PatrolMarking}）；<b>② 手持航图</b>。
     * 点直接落到"开始标记时那一条"轨道上，不会跑到别的轨道去。坐标由服务端取玩家自己的位置
     * （"打点 = 你此刻的位置"这条规格不可能被伪造）。
     */
    public static class MarkPatrolPointPacket {

        public MarkPatrolPointPacket() {
        }

        public static void encode(MarkPatrolPointPacket p, FriendlyByteBuf buf) {
        }

        public static MarkPatrolPointPacket decode(FriendlyByteBuf buf) {
            return new MarkPatrolPointPacket();
        }

        public static void handle(MarkPatrolPointPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null) {
                    return;
                }
                // 【第一道闸：标记态】没点过「开始标记」→ 中键没有任何用处（只回一句怎么开始）
                if (!PatrolMarking.active(player)) {
                    player.m_213846_(Component.m_237113_(
                            "§7现在不在标记状态——右键航图进去，在轨道管理里点「§a开始标记§7」后再按中键"));
                    return;
                }
                // 【打标只认主手】主手不是这本能改的航图 → 静默忽略这一次，**不结束标记态**：
                // 玩家把东西切走了就当暂时放下，切回来中键照旧；也不发提示（切物品不是错误）。
                ItemStack stack = heldChart(player, false);
                if (stack == null || !PatrolChartData.canUse(stack, player)) {
                    return;
                }
                // 每次真的收到打点包都留一行（日志搜「巡逻航图」）——空中打点曾被误判过，
                // 有这一行就能一眼看出"包到没到、落点在哪、当时是不是骑着扫帚"。
                try {
                    com.maidsmart.tool.PromaidLog.log("巡逻航图", "srv 收到打点包 主手"
                            + " onGround=" + player.m_20096_()
                            + " riding=" + (player.m_20202_() == null ? "否"
                                    : player.m_20202_().m_6095_().toString())
                            + " pos=" + String.format("%.1f,%.1f,%.1f",
                                    player.m_20185_(), player.m_20186_(), player.m_20189_()));
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
                }
                PatrolBook book = PatrolChartData.readBook(stack);
                String rid = PatrolMarking.routeId(player);
                // 临时目标模式：收集方式是"对准方块按中键"，中键包本身不带坐标
                if (PatrolMarking.TEMP_TARGET_MODE.equals(rid)) {
                    player.m_213846_(Component.m_237113_(
                            "§7设置临时目标请对准方块按 §e鼠标中键§7（绿色光柱/方块/菱形 → 金色）；§e右键§7 退出"));
                    return;
                }
                // 【R1113】目标点模式：一次中键 = 新增一个目标点（不碰任何轨道）
                if (PatrolMarking.TARGET_MODE.equals(rid)) {
                    Vec3 at = new Vec3(player.m_20185_(), player.m_20186_(), player.m_20189_());
                    PatrolTarget t = book.addTarget(at, dimensionOf(player));
                    if (t == null) {
                        player.m_213846_(Component.m_237113_(
                                "§c目标点已满（上限 " + PatrolBook.MAX_TARGETS
                                        + " 个），先去「目标点管理」删几个"));
                        return;
                    }
                    PatrolChartData.sign(stack, player); // 【R1129】第一个有效标记 = 署名
                    PatrolChartData.writeBook(stack, book);
                    player.m_213846_(Component.m_237113_(String.format(
                            "§c◆ 目标点「%s」已记录 (%.1f, %.1f, %.1f)",
                            t.displayName(), at.f_82479_, at.f_82480_, at.f_82481_)));
                    sendBook(player, stack, false, false);
                    return;
                }
                PatrolRoute route = rid.isEmpty() ? book.selected() : book.byId(rid);
                if (route == null) {
                    // 这条轨道在标记途中被删了 → 干净收尾
                    PatrolMarking.stop(player);
                    sendMarking(player, false, "");
                    player.m_213846_(Component.m_237113_("§c正在标记的那条轨道已经不在这本航图里了，标记已结束"));
                    return;
                }
                // 坐标由服务端取玩家自己的位置——"打点 = 你站的地方"这条规格不可能被伪造
                Vec3 at = new Vec3(player.m_20185_(), player.m_20186_(), player.m_20189_());
                if (route.size() == 0) {
                    route.setClearance(PatrolCommand.defaultClearance());
                }
                if (!route.add(at)) {
                    player.m_213846_(Component.m_237113_(
                            "§c「" + route.displayName() + "」的标记已满（上限 "
                                    + PatrolRoute.MAX_POINTS + " 个），先删几个或新建一条"));
                    return;
                }
                String rname = route.displayName();
                int n = route.size();
                boolean closedNow = route.closed();
                PatrolChartData.sign(stack, player); // 【R1129】第一个有效标记 = 署名
                PatrolChartData.writeItem(stack, route);
                PatrolGeometry.Report rep = PatrolGeometry.geometryReport(route);
                String tail = closedNow ? "" : "§7（加点后闭环失效，打完了记得点「连接」）";
                player.m_213846_(Component.m_237113_(String.format(
                        "§a✦ 「%s」第 %d 个标记已记录 (%.1f, %.1f, %.1f) %s%s",
                        rname, n, at.f_82479_, at.f_82480_, at.f_82481_, tail,
                        rep.problems().isEmpty() ? "" : " §e｜" + rep.problems().get(0))));
                sendBook(player, stack, false, false);
            });
        }

    }

    /* ==================== C2S：连接（闭环 + 障碍校验） ==================== */

    /**
     * 「连接」按钮：把首尾接成闭环。
     *
     * <p>【早期内部.3：强制连接，门禁降级为提醒】
     *
     * 把 {@code closed} 置真；点数不够 / 坡度太陡 / 自交 / 半径超限都只是事后念一句 ⚠（见 handle）。
     * 净空（挡路方块）从 早期内部.2 起就只提示了，飞的时候 {@link PatrolAdapt} 抬一抬、
     * {@code MaidBroomDrive.steerTo} 脱困与危险绕行再兜一道。
     */
    public static class ConnectPatrolPacket {

        public final boolean offHand;
        public final boolean disconnect;
        /** 哪条轨道（早期内部：一本航图里可能有好几条） */
        public final String id;

        public ConnectPatrolPacket(boolean offHand, boolean disconnect, String id) {
            this.offHand = offHand;
            this.disconnect = disconnect;
            this.id = id == null ? "" : id;
        }

        public static void encode(ConnectPatrolPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
            buf.writeBoolean(p.disconnect);
            buf.m_130072_(p.id, 64);
        }

        public static ConnectPatrolPacket decode(FriendlyByteBuf buf) {
            return new ConnectPatrolPacket(buf.readBoolean(), buf.readBoolean(), buf.m_130136_(64));
        }

        public static void handle(ConnectPatrolPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null) {
                    return;
                }
                ItemStack stack = editableChart(player, p.offHand);
                if (stack == null) {
                    return;
                }
                PatrolBook book = PatrolChartData.readBook(stack);
                PatrolRoute route = book.byId(p.id);
                if (route == null) {
                    player.m_213846_(Component.m_237113_("§c那条轨道已经不在这本航图里了"));
                    return;
                }
                if (p.disconnect) {
                    route.setClosed(false);
                    PatrolChartData.writeBook(stack, book);
                    player.m_213846_(Component.m_237113_("§e已断开「"
                            + route.displayName() + "」的闭环（她不会再按这条轨道巡逻）"));
                    sendBook(player, stack, p.offHand, false);
                    return;
                }
                // 【早期内部.3：连接强制，不再有门槛】
                //
                // ⇒ 标记不够 / 坡度太陡 / 自交 / 半径超限 一律**照连不误**：原来的每一项判据在下面
                //   逐条念成 ⚠ 提醒。能不能飞由她自己兜底（PatrolAdapt 抬升 + steerTo 脱困/绕行）。
                if (!route.viable()) {
                    // 点数不够连"环"都围不出来（PatrolFlight.effective 也会因此不生效），
                    // 但按玩家要求**不拦**——连上、提醒，飞不飞得起来由玩家自己负责。
                    player.m_213846_(Component.m_237113_(
                            "§e⚠ 「" + route.displayName() + "」的标记不够 " + PatrolRoute.MIN_POINTS
                                    + " 个，围不成一个环——按你说的先连上了，但这样她起飞不了"));
                }
                route.setClosed(true);
                // 【早期内部.3「连接时让线避开方块」】就地把整条线烘一遍：每个标记该往哪挪算出来
                // 存进 lift（不改 points——玩家打的记号还在原地）。三维避让：先抬、抬不动往
                // 四边挪、四面堵着才往下沉（
                //
                double lifted = PatrolAdapt.refine(player.m_9236_(), route, PatrolAdapt.MAX_LIFT);
                PatrolGeometry.Report rep = PatrolValidation.geometryOnly(route);
                PatrolChartData.writeBook(stack, book);
                player.m_213846_(Component.m_237113_(String.format(
                        "§a✔ 「%s」已连接：一圈 %.0f 格、按扫帚全速约 %.0f 秒",
                        route.displayName(), rep.length(), rep.seconds())));
                if (lifted > 0.03) {
                    player.m_213846_(Component.m_237113_(String.format(
                            "§b✦ 已把航线绕开挡路的方块：最多一处挪了 %.0f 格（标记本身没动，"
                                    + "挪的是她实际飞的那条线）", lifted)));
                }
                // 原来的门禁 → 现在的提醒（⚠ 黄色，不拦任何东西）。
                // 点数不足那条上面已经念过（geometryReport 此时只回那一句），不重复。
                if (route.viable()) {
                    for (String line : PatrolValidation.warnings(rep)) {
                        player.m_213846_(Component.m_237113_(line));
                    }
                }
                if (!PatrolCommand.radiusAllowed(rep.radius())) {
                    player.m_213846_(Component.m_237113_(String.format(
                            "§e⚠ 轨道半径 %.0f 格超过上限（config: combat.patrol.maxRadius，0=不限）"
                                    + "——已按你的要求连上；超远航线她不一定能一直跟得上", rep.radius())));
                }
                // 净空**只提示、不拦**：连上了也能飞——PatrolAdapt 抬一抬、她的脱困与危险绕行兜底
                try {
                    List<Vec3> poly = PatrolCurve.polyline(route.points(), true, 0.35);
                    PatrolClearance.Result cres = PatrolClearance.check(player.m_9236_(), poly, route.clearance());
                    if (!cres.ok()) {
                        PatrolClearance.Hit h = cres.hits().get(0);
                        player.m_213846_(Component.m_237113_(String.format(
                                "§e⚠ 沿航线查到 %d 处可能有方块挡路（第一处在 %.0f, %.0f, %.0f 是 %s）"
                                        + "——不影响连接，飞的时候她自己会绕开/抬升",
                                cres.hits().size(), h.pos().f_82479_, h.pos().f_82480_, h.pos().f_82481_, h.block())));
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
                }
                sendBook(player, stack, p.offHand, false);
            });
        }

    }

    /* ==================== C2S：请求刷新 ==================== */

    /**
     * 编辑界面每 0.5 秒拉一次（见 {@code PatrolChartScreen.tick}）——"打开/保存"时才推是
     * 不够的：玩家可能在界面开着的时候别处改了轨道。这是只读请求，服务端按 {@code offHand}
     * 找手上那格、原样回一版 {@link OpenPatrolPacket}。
     */
    public static class RequestPatrolPacket {

        public final boolean offHand;

        public RequestPatrolPacket(boolean offHand) {
            this.offHand = offHand;
        }

        public static void encode(RequestPatrolPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
        }

        public static RequestPatrolPacket decode(FriendlyByteBuf buf) {
            return new RequestPatrolPacket(buf.readBoolean());
        }

        public static void handle(RequestPatrolPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                ServerPlayer player = ctx.get().getSender();
                if (player == null) {
                    return;
                }
                ItemStack stack = heldChart(player, p.offHand);
                if (stack == null) {
                    stack = heldChart(player, !p.offHand);
                }
                if (stack == null) {
                    return; // 航图不在手上了（收起来了）→ 不回；界面下一拍自己再问
                }
                if (!PatrolChartData.canUse(stack, player)) {
                    return; // R1130：别人的航图连刷新都不回（改包也读不到内容）
                }
                // 【只回几何，不重跑净空、也不带女仆名单】净空要逐点扫方块（一条 128 格半径的轨道
                // 是数万次 getCollisionShape），女仆名单要扫全维度实体——而这里每 0.5 秒被问一次，
                // 两样都太贵。定时刷新只要"列表/时长/几何问题"跟着变；真正的净空裁决发生在点「连接」
                // 时与界面里点「绑定」时，名单只在玩家动作时推（见 sendBook vs sendBookOnly）。
                sendBookOnly(player, stack, p.offHand, false);
            });
        }

    }

    /* ==================== 小工具 ==================== */

    /** 玩家手上那一格是不是巡逻航图（不是就返回 null） */
    /* ==================== C2S：飞向目标点 ==================== */

    /**
     * 巡逻航图 → 目标点管理 →「飞过去」。
     *
     * <p>服务端做三件事：① 目标必须还在这本航图里、且与玩家同维度；② 玩家此刻必须真的
     * 与自己的女仆同行/被拴着（{@link #findEligibleMaid}）；③ 把坐标写进
     * {@link MaidTravelTarget}，三条飞行链路（扫帚 / 直升机 / 飞行跟随）各自在"跟随主人"
     * 的入口处消费它。客户端不传坐标，只传目标 id——坐标以服务端物品里的那一份为准。
     */
    public static class FlyToTargetPacket {

        public final boolean offHand;
        public final String targetId;

        public FlyToTargetPacket(boolean offHand, String targetId) {
            this.offHand = offHand;
            this.targetId = targetId == null ? "" : targetId;
        }

        public static void encode(FlyToTargetPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
            buf.m_130072_(p.targetId, 64);
        }

        public static FlyToTargetPacket decode(FriendlyByteBuf buf) {
            return new FlyToTargetPacket(buf.readBoolean(), buf.m_130136_(64));
        }

        public static void handle(FlyToTargetPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                try {
                    ServerPlayer player = ctx.get().getSender();
                    if (player == null) {
                        return;
                    }
                    ItemStack stack = editableChart(player, p.offHand);
                    if (stack == null) {
                        return;
                    }
                    PatrolTarget t = PatrolChartData.readBook(stack).targetById(p.targetId);
                    if (t == null) {
                        player.m_213846_(Component.m_237113_("§c这个目标点已经不在这本航图里了"));
                        return;
                    }
                    String dim = dimensionOf(player);
                    if (!t.dimension().isEmpty() && !t.dimension().equals(dim)) {
                        player.m_213846_(Component.m_237113_(
                                "§c目标点在其他维度（" + t.dimension() + "），飞不过去"));
                        return;
                    }
                    com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid =
                            findEligibleMaid(player);
                    if (maid == null) {
                        player.m_213846_(Component.m_237113_(
                                "§c现在没有可执行的女仆——要和她同乘扫帚/直升机，"
                                        + "或用武装拴绳把自己拴在能飞的女仆下面"));
                        return;
                    }
                    if (!ownedBy(player, maid)) {
                        // 多人防护：同乘玩家（副驾）绝不能指挥别人家的女仆
                        player.m_213846_(Component.m_237113_(
                                "§c她不是你的女仆——航图指令只有主人本人能下"));
                        return;
                    }
                    // 【R1124】她能飞吗：没有鞘翅/推进剂、没有扫帚、载具没电都直接告诉玩家，
                    // 不再"点了没反应"。
                    String blocked = flyBlockedReason(maid);
                    if (blocked != null) {
                        com.maidsmart.tool.PromaidLog.log("飞过去",
                                com.maidsmart.tool.PromaidLog.nameOf(maid) + " 拒绝起飞：" + blocked);
                        player.m_213846_(Component.m_237113_(
                                "§c" + com.maidsmart.tool.PromaidLog.nameOf(maid)
                                        + " 不能飞过去：" + blocked));
                        return;
                    }
                    // 换目标 = 上一趟作废（玩家口径：中途切换目标，临时目标点消失）
                    PatrolTempTarget.clearForPlayer(player, "切换到其它目标点");
                    MaidTravelTarget.set(maid, t.pos());
                    player.m_213846_(Component.m_237113_(String.format(
                            "§a✈ %s 开始飞往目标点「%s」(%.1f, %.1f, %.1f)",
                            com.maidsmart.tool.PromaidLog.nameOf(maid), t.displayName(),
                            t.x(), t.y(), t.z())));
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
                }
            });
        }
    }

    /* ==================== C2S / S2C：金色临时目标点 ==================== */

    /**
     * 目标点栏的「设置临时目标」——op = 开始瞄方块 / 锁定一次 / 取消。
     *
     * <p>坐标由客户端长射线命中后给出（与指标石同一条路、同样的 512 格上限）；服务端照旧把
     * "能不能飞"再判一遍：关系（{@link #findEligibleMaid}）与装备（{@link #flyBlockedReason}）。
     * 锁定成功 = 唯一一个临时目标 + 立刻 {@link MaidTravelTarget#set}，客户端随后画金色菱形。
     */
    public static class TempTargetPacket {

        public static final int OP_START = 0;
        public static final int OP_LOCK = 1;
        public static final int OP_CANCEL = 2;
        /** R1638：从 Xaero 世界地图取的点——不按准星 512 格限，改按地图取点上限。 */
        public static final int OP_LOCK_MAP = 3;
        /** R1638：地图取点距离上限（格）——地图能看多远就允许多远，仍留一道防呆。 */
        public static final double MAP_LOCK_RANGE = 4096.0D;

        /** 目标做成什么：金色临时目标（立刻起飞）/ 写进书里的普通目标点（红色菱形） */
        public static final int MODE_TEMP = 0;
        public static final int MODE_BOOK = 1;

        public final boolean offHand;
        public final int op;
        /** START 才有意义；LOCK/CANCEL 传 0（服务端记得这一轮是什么模式） */
        public final int mode;
        /** START 才有意义：从"右击女仆"面板进来时指定女仆；空 = 自动找同行/拴着的 */
        public final String maidId;
        public final int x;
        public final int y;
        public final int z;

        public TempTargetPacket(boolean offHand, int op, int x, int y, int z) {
            this(offHand, op, MODE_TEMP, "", x, y, z);
        }

        public TempTargetPacket(boolean offHand, int op, int mode, String maidId,
                                int x, int y, int z) {
            this.offHand = offHand;
            this.op = op;
            this.mode = mode;
            this.maidId = maidId == null ? "" : maidId;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public static void encode(TempTargetPacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.offHand);
            buf.writeByte(p.op);
            buf.writeByte(p.mode);
            buf.m_130072_(p.maidId, 48);
            buf.writeInt(p.x);
            buf.writeInt(p.y);
            buf.writeInt(p.z);
        }

        public static TempTargetPacket decode(FriendlyByteBuf buf) {
            return new TempTargetPacket(buf.readBoolean(), buf.readByte(),
                    buf.readByte(), buf.m_130136_(48),
                    buf.readInt(), buf.readInt(), buf.readInt());
        }

        public static void handle(TempTargetPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                try {
                    ServerPlayer player = ctx.get().getSender();
                    if (player == null) {
                        return;
                    }
                    if (p.op == OP_CANCEL) {
                        cancelAim(player);
                        return;
                    }
                    // 【打标只认主手】START 是进入打标态的入口，副手不算；LOCK 在切走物品时静默忽略
                    // （标记态保留，切回航图继续）。
                    ItemStack stack = heldChart(player, false);
                    if (stack == null || !PatrolChartData.canUse(stack, player)) {
                        if (p.op == OP_START) {
                            PatrolMarking.stop(player);
                            sendMarking(player, false, "");
                            player.m_213846_(Component.m_237113_(
                                    "§c打标要把巡逻航图拿在主手——副手不算"));
                        }
                        return;
                    }
                    if (p.op == OP_START) {
                        if (p.mode == MODE_BOOK) {
                            // 普通目标点（准星方块）：与临时目标同一个手势，产物写进书里，不绑定女仆
                            PatrolMarking.bind(player, null);
                            PatrolMarking.start(player, PatrolMarking.BLOCK_TARGET_MODE);
                            sendMarking(player, true, PatrolMarking.BLOCK_TARGET_MODE);
                            player.m_213846_(Component.m_237113_(
                                    "§a✦ 开始放置目标点——对准方块按 §e鼠标中键§a 锁定（绿色光柱）"));
                            player.m_213846_(Component.m_237113_(
                                    "§7可以连着放；§e右键§7 退出（再右键航图回界面）"));
                            return;
                        }
                        com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid =
                                p.maidId.isEmpty() ? findEligibleMaid(player)
                                        : maidById(player, p.maidId);
                        if (maid == null) {
                            PatrolMarking.stop(player);
                            sendMarking(player, false, "");
                            player.m_213846_(Component.m_237113_(
                                    "§c现在没有可执行的女仆——要和她同乘扫帚/直升机，"
                                            + "或用武装拴绳把自己拴在能飞的女仆下面"));
                            return;
                        }
                        if (!ownedBy(player, maid)) {
                            PatrolMarking.stop(player);
                            sendMarking(player, false, "");
                            player.m_213846_(Component.m_237113_(
                                    "§c她不是你的女仆——航图指令只有主人本人能下"));
                            return;
                        }
                        String blocked = flyBlockedReason(maid);
                        if (blocked != null) {
                            PatrolMarking.stop(player);
                            sendMarking(player, false, "");
                            player.m_213846_(Component.m_237113_(
                                    "§c" + com.maidsmart.tool.PromaidLog.nameOf(maid)
                                            + " 不能飞过去：" + blocked));
                            return;
                        }
                        PatrolMarking.bind(player, maid.m_20148_());
                        PatrolMarking.start(player, PatrolMarking.TEMP_TARGET_MODE);
                        sendMarking(player, true, PatrolMarking.TEMP_TARGET_MODE);
                        player.m_213846_(Component.m_237113_(
                                "§a✦ 开始设置临时目标点——对准方块按 §e鼠标中键§a 锁定"
                                        + "（绿色光柱 / 方块 / 菱形），锁定后变金色、她立刻起飞"));
                        player.m_213846_(Component.m_237113_(
                                "§7设完不会退出：可以接着按中键换一个（永远只有 1 个）；"
                                        + "§e右键§7 = 退出这个模式（再右键航图回界面）"));
                        player.m_213846_(Component.m_237113_(
                                "§7打标只认§e主手§7那本航图——切到别的东西时中键无效，切回来继续"));
                        return;
                    }
                    if (p.op != OP_LOCK && p.op != OP_LOCK_MAP) {
                        return;
                    }
                    String rid = PatrolMarking.routeId(player);
                    if (PatrolMarking.BLOCK_TARGET_MODE.equals(rid)) {
                        lockBookTarget(player, stack, p);
                        return;
                    }
                    if (!PatrolMarking.TEMP_TARGET_MODE.equals(rid)) {
                        player.m_213846_(Component.m_237113_(
                                "§7当前不在设置临时目标的状态——回航图重新点「设置临时目标」"));
                        return;
                    }
                    // 与指标石同一个距离口径（客户端长射线也是这个上限）；
                    // R1638：从 Xaero 地图取的点走 OP_LOCK_MAP，改用地图取点上限。
                    double dx = player.m_20185_() - (p.x + 0.5);
                    double dy = player.m_20186_() - (p.y + 0.5);
                    double dz = player.m_20189_() - (p.z + 0.5);
                    double range = p.op == OP_LOCK_MAP
                            ? MAP_LOCK_RANGE
                            : com.maidsmart.build.IndexStoneService.LOCK_RANGE;
                    if (dx * dx + dy * dy + dz * dz > range * range) {
                        // 太远不结束模式：走近再按一次中键即可
                        player.m_213846_(Component.m_237113_("§c这一格太远了，走近一点再按中键。"));
                        return;
                    }
                    java.util.UUID bound = PatrolMarking.boundMaid(player);
                    com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid =
                            bound == null ? findEligibleMaid(player)
                                    : maidById(player, bound.toString());
                    if (maid == null) {
                        PatrolMarking.stop(player);
                        sendMarking(player, false, "");
                        player.m_213846_(Component.m_237113_(
                                "§c已经不在可飞行的状态（不再同行/拴绳），临时目标未设置。"));
                        return;
                    }
                    if (!ownedBy(player, maid)) {
                        PatrolMarking.stop(player);
                        sendMarking(player, false, "");
                        player.m_213846_(Component.m_237113_(
                                "§c她不是你的女仆——航图指令只有主人本人能下，临时目标未设置。"));
                        return;
                    }
                    String blocked = flyBlockedReason(maid);
                    if (blocked != null) {
                        PatrolMarking.stop(player);
                        sendMarking(player, false, "");
                        player.m_213846_(Component.m_237113_(
                                "§c" + com.maidsmart.tool.PromaidLog.nameOf(maid)
                                        + " 不能飞过去：" + blocked));
                        return;
                    }
                    Vec3 at = new Vec3(p.x + 0.5, p.y + 0.5, p.z + 0.5);
                    PatrolTempTarget.set(player, maid, at, dimensionOf(player));
                    MaidTravelTarget.set(maid, at);
                    // 设完**不退出**打标态：玩家可以接着按中键换一个（临时目标永远只有 1 个），
                    // 想收手就自己右键（OP_CANCEL）。
                    player.m_213846_(Component.m_237113_(String.format(
                            "§6◆ 临时目标点已设置 (%.1f, %.1f, %.1f)——%s 立刻起飞（金色标记）",
                            at.f_82479_, at.f_82480_, at.f_82481_,
                            com.maidsmart.tool.PromaidLog.nameOf(maid))));
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
                }
            });
        }
    }

    /* ==================== 右击女仆：飞行指令面板 ==================== */

    /**
     * S2C：打开"这只女仆的飞行指令面板"。
     *
     * <p>整本书一起发过去（与 {@link OpenPatrolPacket} 同一份 {@code book.save()}），界面直接列
     * 目标点；{@code canFly=false} 时界面只显示原因、所有「飞过去」变暗。
     */
    public static class OpenMaidFlightPacket {

        public final String maidId;
        public final String maidName;
        public final boolean canFly;
        public final String reason;
        public final boolean offHand;
        public final net.minecraft.nbt.CompoundTag book;
        public final String playerDim;

        public OpenMaidFlightPacket(String maidId, String maidName, boolean canFly, String reason,
                                    boolean offHand, net.minecraft.nbt.CompoundTag book,
                                    String playerDim) {
            this.maidId = maidId == null ? "" : maidId;
            this.maidName = maidName == null ? "" : maidName;
            this.canFly = canFly;
            this.reason = reason == null ? "" : reason;
            this.offHand = offHand;
            this.book = book;
            this.playerDim = playerDim == null ? "" : playerDim;
        }

        public static void encode(OpenMaidFlightPacket p, FriendlyByteBuf buf) {
            buf.m_130072_(p.maidId, 48);
            buf.m_130072_(p.maidName, 128);
            buf.writeBoolean(p.canFly);
            buf.m_130072_(p.reason, 256);
            buf.writeBoolean(p.offHand);
            buf.m_130079_(p.book);
            buf.m_130072_(p.playerDim, 128);
        }

        public static OpenMaidFlightPacket decode(FriendlyByteBuf buf) {
            return new OpenMaidFlightPacket(buf.m_130136_(48), buf.m_130136_(128),
                    buf.readBoolean(), buf.m_130136_(256), buf.readBoolean(),
                    buf.m_130260_(), buf.m_130136_(128));
        }

        public static void handle(OpenMaidFlightPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            if (ctx.get().getDirection()
                    != net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT) {
                return;
            }
            ctx.get().enqueueWork(
                    () -> com.maidsmart.client.PromaidClientSetup.openMaidFlightScreen(p));
        }
    }

    /** C2S：让面板上指定的那只女仆飞往书里的某个目标点 */
    public static class FlyMaidToTargetPacket {

        public final String maidId;
        public final String targetId;
        public final boolean offHand;

        public FlyMaidToTargetPacket(String maidId, String targetId, boolean offHand) {
            this.maidId = maidId == null ? "" : maidId;
            this.targetId = targetId == null ? "" : targetId;
            this.offHand = offHand;
        }

        public static void encode(FlyMaidToTargetPacket p, FriendlyByteBuf buf) {
            buf.m_130072_(p.maidId, 48);
            buf.m_130072_(p.targetId, 64);
            buf.writeBoolean(p.offHand);
        }

        public static FlyMaidToTargetPacket decode(FriendlyByteBuf buf) {
            return new FlyMaidToTargetPacket(buf.m_130136_(48), buf.m_130136_(64),
                    buf.readBoolean());
        }

        public static void handle(FlyMaidToTargetPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            ctx.get().enqueueWork(() -> {
                try {
                    ServerPlayer player = ctx.get().getSender();
                    if (player == null) {
                        return;
                    }
                    ItemStack stack = editableChart(player, p.offHand);
                    if (stack == null) {
                        return;
                    }
                    PatrolTarget t = PatrolChartData.readBook(stack).targetById(p.targetId);
                    if (t == null) {
                        player.m_213846_(Component.m_237113_("§c这个目标点已经不在这本航图里了"));
                        return;
                    }
                    String dim = dimensionOf(player);
                    if (!t.dimension().isEmpty() && !t.dimension().equals(dim)) {
                        player.m_213846_(Component.m_237113_(
                                "§c目标点在其他维度（" + t.dimension() + "），飞不过去"));
                        return;
                    }
                    com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid =
                            maidById(player, p.maidId);
                    if (maid == null) {
                        player.m_213846_(Component.m_237113_(
                                "§c找不到那只女仆了——走到她旁边再右键一次航图"));
                        return;
                    }
                    if (!ownedBy(player, maid)) {
                        player.m_213846_(Component.m_237113_(
                                "§c她不是你的女仆——航图指令只有主人本人能下"));
                        return;
                    }
                    String blocked = flyBlockedReason(maid);
                    if (blocked != null) {
                        player.m_213846_(Component.m_237113_(
                                "§c" + com.maidsmart.tool.PromaidLog.nameOf(maid)
                                        + " 不能飞过去：" + blocked));
                        return;
                    }
                    PatrolTempTarget.clearForPlayer(player, "切换到其它目标点");
                    MaidTravelTarget.set(maid, t.pos());
                    player.m_213846_(Component.m_237113_(String.format(
                            "§a✈ %s 开始飞往目标点「%s」(%.1f, %.1f, %.1f)",
                            com.maidsmart.tool.PromaidLog.nameOf(maid), t.displayName(),
                            t.x(), t.y(), t.z())));
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
                }
            });
        }
    }

    /** S2C：临时目标的当前状态（{@code active=false} 表示这个玩家已经没有金色标记了）。 */
    public static class TempTargetStatePacket {

        public final boolean active;
        public final int x;
        public final int y;
        public final int z;
        public final String dimension;

        public TempTargetStatePacket(boolean active, int x, int y, int z, String dimension) {
            this.active = active;
            this.x = x;
            this.y = y;
            this.z = z;
            this.dimension = dimension == null ? "" : dimension;
        }

        public static void encode(TempTargetStatePacket p, FriendlyByteBuf buf) {
            buf.writeBoolean(p.active);
            buf.writeInt(p.x);
            buf.writeInt(p.y);
            buf.writeInt(p.z);
            buf.m_130072_(p.dimension, 128);
        }

        public static TempTargetStatePacket decode(FriendlyByteBuf buf) {
            return new TempTargetStatePacket(buf.readBoolean(),
                    buf.readInt(), buf.readInt(), buf.readInt(), buf.m_130136_(128));
        }

        public static void handle(TempTargetStatePacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            if (ctx.get().getDirection()
                    != net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT) {
                return;
            }
            ctx.get().enqueueWork(() ->
                    com.maidsmart.client.PromaidClientSetup.updatePatrolTempTarget(p));
        }
    }

    /** 服务端：把这个玩家的临时目标状态发给他的客户端（没有就发 active=false）。 */
    public static void sendTempTargetState(ServerPlayer player) {
        try {
            if (player == null) {
                return;
            }
            Vec3 pos = PatrolTempTarget.posFor(player);
            String dim = PatrolTempTarget.dimFor(player);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new TempTargetStatePacket(pos != null,
                            pos == null ? 0 : (int) Math.floor(pos.f_82479_),
                            pos == null ? 0 : (int) Math.floor(pos.f_82480_),
                            pos == null ? 0 : (int) Math.floor(pos.f_82481_),
                            dim));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    private static ItemStack heldChart(ServerPlayer player, boolean offHand) {
        try {
            ItemStack s = offHand ? player.m_21206_() : player.m_21205_();
            return PatrolChartKit.isChart(s) ? s : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
            return null;
        }
    }

    /**
     * 手上那本**能改**的航图（R1130）：先认包里说的那只手，再认另一只；署了别人名字的一律当没有。
     * <p>【为什么界面进不去还要这一道】C2S 包是客户端能自己构造的——右键被拦只是界面上的门面，
     * 改书 / 绑定 / 打点 / 连接 / 飞过去这几条链路的真正入口在这里。未署名（还没打过标记）的
     * 航图谁都能用；有了 owner 之后，只有原作者能通过。
     */
    private static ItemStack editableChart(ServerPlayer player, boolean offHand) {
        ItemStack s = heldChart(player, offHand);
        if (s == null) {
            s = heldChart(player, !offHand);
        }
        if (s == null) {
            player.m_213846_(Component.m_237113_("§c巡逻航图不在手上"));
            return null;
        }
        if (!PatrolChartData.canUse(s, player)) {
            String owner = PatrolChartData.ownerName(s);
            player.m_213846_(Component.m_237113_("§c这本航图署的是"
                    + (owner.isEmpty() ? "别人" : "「" + owner + "」")
                    + "的名字，只有原作者能改"));
            return null;
        }
        return s;
    }

    /**
     * 手上那格航图在不在副手：{@code FALSE} = 主手、{@code TRUE} = 副手、{@code null} = 手上没有。
     * 回推界面/打点都要带上这个位（不然玩家把航图拿在左手时，回推的 offHand 会不对、界面认不出自己那一份）。
     */
    private static Boolean chartOffHand(ServerPlayer player) {
        if (heldChart(player, false) != null) {
            return Boolean.FALSE;
        }
        if (heldChart(player, true) != null) {
            return Boolean.TRUE;
        }
        return null;
    }

    /**
     * 服务端诊断：把"我这次要发出去的那本书到底是从哪件物品、读到什么"记下来。
     * <p>【为什么需要】玩家实测遇到"服务端推过来的书是空的（routes=0），而客户端手上的航图里
     * 明明有 7 条"——两边读的是同一套代码，所以必须把服务端**看到的那件物品**原样记下来
     * （是不是手里那一格、CUSTOM_DATA 里有哪些键、有没有书根标签），才判得出是谁的问题。
     * 日志搜「巡逻航图」。
     */
    /** 1.20.1：物品 NBT 走 getTag()（可能为 null）——给诊断打印一个空标签兜底 */
    private static net.minecraft.nbt.CompoundTag tagOf(ItemStack s) {
        net.minecraft.nbt.CompoundTag t = s == null ? null : s.m_41783_();
        return t == null ? new net.minecraft.nbt.CompoundTag() : t;
    }

    private static void diagSrv(ServerPlayer player, ItemStack stack, String where) {
        try {
            net.minecraft.nbt.CompoundTag t = tagOf(stack);
            net.minecraft.nbt.CompoundTag mainT = tagOf(player.m_21205_());
            net.minecraft.nbt.CompoundTag offT = tagOf(player.m_21206_());
            com.maidsmart.tool.PromaidLog.log("巡逻航图", "srv " + where
                    + " item=" + net.minecraft.core.registries.BuiltInRegistries.f_257033_.m_7981_(stack.m_41720_())
                    + " count=" + stack.m_41613_()
                    + " isMainHand=" + (stack == player.m_21205_())
                    + " isOffHand=" + (stack == player.m_21206_())
                    + " keys=" + t.m_128431_()
                    + " hasBook=" + t.m_128425_(PatrolBook.TAG_ROOT, net.minecraft.nbt.Tag.f_178203_)
                    + " hasLegacy=" + t.m_128425_(PatrolBook.TAG_LEGACY_SINGLE, net.minecraft.nbt.Tag.f_178203_)
                    + " readRoutes=" + PatrolChartData.readBook(stack).size()
                    + " ｜ mainKeys=" + mainT.m_128431_()
                    + " mainReadRoutes=" + PatrolChartData.readBook(player.m_21205_()).size()
                    + " ｜ offKeys=" + offT.m_128431_()
                    + " offReadRoutes=" + PatrolChartData.readBook(player.m_21206_()).size());
        } catch (Throwable t) {
            com.maidsmart.tool.PromaidLog.log("巡逻航图", "diagSrv 异常: " + t);
        }
    }

    // 【早期内部.1 删掉了 sanitize / COORD_LIMIT】那一套是防"客户端伪造坐标/点数"的——但客户端
    // 压根不再往服务端发坐标、也不整本写回了：标记坐标由服务端取玩家自己的位置，点数上限由
    // PatrolRoute.add 挡。留着只会是死代码。

    /** 写字符串列表——**上限与 {@link #readList} 严格一致（都是 64）**，否则超长的一方会多发字节、
     *  对端读不完 → "packet was larger than I expected"。 */
    private static void writeList(FriendlyByteBuf buf, List<String> list) {
        int n = list == null ? 0 : Math.min(list.size(), 64);
        buf.m_130130_(n);
        for (int i = 0; i < n; i++) {
            String s = list.get(i);
            buf.m_130072_(s == null ? "" : s, 512);
        }
    }

    private static List<String> readList(FriendlyByteBuf buf) {
        int n = buf.m_130242_();
        List<String> out = new ArrayList<>(Math.max(0, Math.min(n, 64)));
        for (int i = 0; i < n && i < 64; i++) {
            out.add(buf.m_130136_(512));
        }
        return out;
    }

    /* ==================== R1166：飞行绕行轨道可视化（S2C） ==================== */

    /** 把这只女仆的绕行轨道发给她的主人（clear=true = 擦掉）。只发主人，别的玩家不受影响。 */
    public static void sendFlightTrack(com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid,
                                       List<Vec3> pts, int idx, boolean clear) {
        try {
            if (maid == null) {
                return;
            }
            if (!(maid.m_269323_() instanceof ServerPlayer owner)) {
                return;
            }
            List<Vec3> copy = clear || pts == null ? List.of() : new ArrayList<>(pts);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> owner),
                    new FlightTrackPacket(maid.m_20148_(), idx, clear, copy));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("PatrolNetworking", ignored);
        }
    }

    /** 调试可视化：一条折线 + 每个节点的框（当前节点黄色、终点绿色） */
    public static class FlightTrackPacket {

        public final java.util.UUID maid;
        public final int idx;
        public final boolean clear;
        public final List<Vec3> pts;

        public FlightTrackPacket(java.util.UUID maid, int idx, boolean clear, List<Vec3> pts) {
            this.maid = maid;
            this.idx = idx;
            this.clear = clear;
            this.pts = pts == null ? new ArrayList<>() : pts;
        }

        public static void encode(FlightTrackPacket p, FriendlyByteBuf buf) {
            buf.writeLong(p.maid.getMostSignificantBits());
            buf.writeLong(p.maid.getLeastSignificantBits());
            buf.writeInt(p.idx);
            buf.writeBoolean(p.clear);
            int n = Math.min(p.pts.size(), 512);
            buf.m_130130_(n);
            for (int i = 0; i < n; i++) {
                Vec3 v = p.pts.get(i);
                buf.writeDouble(v.f_82479_);
                buf.writeDouble(v.f_82480_);
                buf.writeDouble(v.f_82481_);
            }
        }

        public static FlightTrackPacket decode(FriendlyByteBuf buf) {
            java.util.UUID id = new java.util.UUID(buf.readLong(), buf.readLong());
            int idx = buf.readInt();
            boolean clear = buf.readBoolean();
            int n = Math.max(0, Math.min(buf.m_130242_(), 512));
            List<Vec3> pts = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                pts.add(new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()));
            }
            return new FlightTrackPacket(id, idx, clear, pts);
        }

        public static void handle(FlightTrackPacket p, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().setPacketHandled(true);
            if (ctx.get().getDirection()
                    != net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT) {
                return;
            }
            ctx.get().enqueueWork(() ->
                    com.maidsmart.client.PromaidClientSetup.updateFlightTrack(p));
        }
    }
}
