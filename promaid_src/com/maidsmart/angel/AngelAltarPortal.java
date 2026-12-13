package com.maidsmart.angel;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * R1842：殉道之羽的升空 / 入坛 / 返回状态机（服务端）。
 * <p>主世界长夜露天右击：先花 3 秒在背后展开羽翼（缓慢下落 IX 只作客户端标记），
 * 展开完成后才挂 45 秒 levitation IX 升到 y≥250 入坛；展开或升空中按 Shift 取消。
 * 坛未成形时保持悬浮等待，超时缓降。坛内右击返回来处，切磋中拒绝；
 * 掉出坛维度最低建筑高度时参照天境直接送回主世界。
 * <p>状态放在 {@code PlayerPersisted.maid_smart_feather} 子表：死亡/跨维度保留，
 * 登出只清升空状态、保留返回点。
 */
public final class AngelAltarPortal {

    private static final int ASCEND_TICKS = 20 * 45;
    /** R1844：升空前先在原地展开羽翼的时长（3 秒）。 */
    private static final int UNFOLD_TICKS = 60;
    private static final int LEVITATION_AMPLIFIER = 9;
    /** 展开期的客户端标记：slow_falling IX（不会把人抬起来，客户端只认这个等级画羽翼）。 */
    private static final int UNFOLD_AMPLIFIER = 9;
    private static final int ENTRY_Y = 250;
    private static final int COOLDOWN_TICKS = 20 * 60;
    private static final int WAIT_NOTICE_TICKS = 40;
    private static final int SLOW_FALL_TICKS = 200;
    private static final int RETURN_COOLDOWN_TICKS = 20;

    private static final String PERSISTED = "PlayerPersisted";
    private static final String NODE = "maid_smart_feather";

    private AngelAltarPortal() {
    }

    /** 物品右击入口；返回是否已处理（当前总是处理，让客户端动作一致）。 */
    public static boolean use(ServerPlayer player) {
        if (player == null || !(player.m_9236_() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.m_46467_();
        CompoundTag data = data(player);
        long cooldown = data.m_128454_("cooldownUntil");
        if (cooldown > now) {
            say(player, "chat.maid_smart.angel.martyrFeatherCooldown");
            return true;
        }
        if (AngelAltar.isAltarDimension(level)) {
            if (isDueling(player)) {
                say(player, "chat.maid_smart.angel.martyrFeatherDuel");
                return true;
            }
            boolean atReturn = returnToOverworld(player, data);
            data.m_128356_("cooldownUntil", now + COOLDOWN_TICKS);
            save(player, data);
            syncFeatherCooldown(player, COOLDOWN_TICKS);
            say(player, atReturn ? "chat.maid_smart.angel.martyrFeatherReturn"
                    : "chat.maid_smart.angel.martyrFeatherNoReturn");
            return true;
        }
        if (!level.m_46472_().equals(Level.f_46428_)) {
            say(player, "chat.maid_smart.angel.martyrFeatherOverworld");
            return true;
        }
        if (!AngelAltar.enabledFor(level)) {
            say(player, "chat.maid_smart.angel.martyrFeatherDisabled");
            return true;
        }
        if (!isNight(level)) {
            say(player, "chat.maid_smart.angel.martyrFeatherNight");
            return true;
        }
        if (!clearAbove(level, player)) {
            say(player, "chat.maid_smart.angel.martyrFeatherSky");
            return true;
        }
        if (data.m_128471_("ascending")) {
            // 再按一次 = 主动取消，不让 buff 把人一直往上带
            clearAscend(player, data);
            clearReturn(data);
            data.m_128356_("cooldownUntil", now);
            save(player, data);
            syncFeatherCooldown(player, 0);
            say(player, "chat.maid_smart.angel.martyrFeatherCancel");
            return true;
        }
        rememberReturn(player, data);
        data.m_128379_("ascending", true);
        data.m_128379_("flying", false);
        data.m_128347_("lockX", player.m_20185_());
        data.m_128347_("lockY", player.m_20186_());
        data.m_128347_("lockZ", player.m_20189_());
        // 起手时若已经按着 Shift，先等松开再武装取消，避免刚起飞就被自己的蹲键打断
        data.m_128379_("shiftArmed", !player.m_6144_());
        long unfoldUntil = now + UNFOLD_TICKS;
        data.m_128356_("unfoldUntil", unfoldUntil);
        data.m_128356_("ascendUntil", unfoldUntil + ASCEND_TICKS);
        data.m_128356_("lastWait", now);
        data.m_128356_("cooldownUntil", now + COOLDOWN_TICKS);
        save(player, data);
        syncFeatherCooldown(player, COOLDOWN_TICKS);
        applyUnfold(player, UNFOLD_TICKS);
        com.maidsmart.tool.PromaidLog.log("殉道之羽", "开始展开 player="
                + player.m_20148_() + " y=" + (int) player.m_20186_());
        say(player, "chat.maid_smart.angel.martyrFeatherStart");
        return true;
    }

    /** 服务端每 tick 对每个在线玩家调用。 */
    public static void tick(ServerPlayer player) {
        if (player == null || !(player.m_9236_() instanceof ServerLevel level)) {
            return;
        }
        CompoundTag data = data(player);
        long now = level.m_46467_();
        if (data.m_128471_("ascending")) {
            if (!player.m_6084_() || !level.m_46472_().equals(Level.f_46428_)) {
                clearAscend(player, data);
                save(player, data);
                return;
            }
            long until = data.m_128454_("ascendUntil");
            long unfoldUntil = data.m_128454_("unfoldUntil");
            // R1872：旧存档/重启残留的展开时刻落在未来 5 分钟外 → 按超时收尾，避免永久锁在展开态
            if (unfoldUntil - now > 6000L) {
                clearAscend(player, data);
                clearReturn(data);
                save(player, data);
                com.maidsmart.tool.PromaidLog.log("殉道之羽", "展开时刻异常 "
                        + "now=" + now + " unfold=" + unfoldUntil + " → 取消");
                say(player, "chat.maid_smart.angel.martyrFeatherTimeout");
                return;
            }
            if (now > until) {
                clearAscend(player, data);
                clearReturn(data);
                save(player, data);
                say(player, "chat.maid_smart.angel.martyrFeatherTimeout");
                return;
            }
            // R1844：展开或升空中按 Shift 立即取消；展开期本来就没离地，升空期靠缓降落地。
            if (!data.m_128471_("shiftArmed")) {
                if (!player.m_6144_()) {
                    data.m_128379_("shiftArmed", true);
                    save(player, data);
                }
            } else if (player.m_6144_()) {
                clearAscend(player, data);
                save(player, data);
                say(player, "chat.maid_smart.angel.martyrFeatherCancel");
                return;
            }
            if (now < unfoldUntil) {
                enforceLock(player, data, true);
                MobEffect slow = effect("slow_falling");
                if (slow != null && !player.m_21023_(slow)) {
                    applyUnfold(player, (int) Math.max(1L, unfoldUntil - now));
                }
                return;
            }
            if (!data.m_128471_("flying")) {
                data.m_128379_("flying", true);
                // R1874：升空期保留 slow_falling IX——客户端羽翼靠它保持展开；
                // 到 gate/取消时由 clearAscend 统一收掉并给落地缓降。
                applyUnfold(player, (int) Math.max(40L, until - now));
                applyLevitation(player, (int) Math.max(1L, until - now));
                save(player, data);
                com.maidsmart.tool.PromaidLog.log("殉道之羽", "开始升空 player="
                        + player.m_20148_() + " y=" + (int) player.m_20186_()
                        + " until=" + until);
            }
            double gate = Math.min(ENTRY_Y, level.m_151558_() - 12);
            // R1873：升空由服务端显式抬升，levitation 只负责客户端羽翼与手感；
            // 某些 1.21.1 环境里效果会被其它模组/状态抵消，不能再把位移押在它身上。
            if (player.m_20186_() < gate) {
                double lx = data.m_128471_("lockX") ? data.m_128459_("lockX") : player.m_20185_();
                double lz = data.m_128471_("lockZ") ? data.m_128459_("lockZ") : player.m_20189_();
                double ny = Math.min(gate, player.m_20186_() + 0.5D);
                player.m_8999_(level, lx, ny, lz, player.m_146908_(), player.m_146909_());
                MobEffect lev = effect("levitation");
                if (lev != null && !player.m_21023_(lev)) {
                    applyLevitation(player, (int) Math.max(40L, until - now));
                }
                MobEffect fold = effect("slow_falling");
                if (fold != null && !player.m_21023_(fold)) {
                    applyUnfold(player, 40); // R1874：客户端羽翼标记，缺失时续上
                }
                long lastLift = data.m_128454_("lastLift");
                if (now - lastLift >= 20L) {
                    data.m_128356_("lastLift", now);
                    save(player, data);
                    com.maidsmart.tool.PromaidLog.log("殉道之羽", "升空中 y="
                            + (int) player.m_20186_() + " lev="
                            + (lev != null && player.m_21023_(lev)));
                }
            }
            if (player.m_20186_() >= gate) {
                if (AngelAltar.enabledFor(level) && AngelAltar.isReady()
                        && AngelAltar.teleportToAltar(player)) {
                    clearAscend(player, data);
                    // 进坛只锁 1 秒，保证玩家能马上用羽毛返回；长 CD 只约束下一次起飞。
                    data.m_128356_("cooldownUntil", now + RETURN_COOLDOWN_TICKS);
                    save(player, data);
                    syncFeatherCooldown(player, RETURN_COOLDOWN_TICKS);
                    com.maidsmart.PromaidAdvancements.award(player, "altar_ascension");
                    return;
                }
                long lastWait = data.m_128454_("lastWait");
                if (now - lastWait >= WAIT_NOTICE_TICKS) {
                    data.m_128356_("lastWait", now);
                    save(player, data);
                    say(player, "chat.maid_smart.angel.martyrFeatherWaiting");
                    applyLevitation(player, (int) Math.max(40L, until - now));
                }
            }
            return;
        }
        // 参照天境：掉出本维度最低建筑高度就直接送回主世界，而不是继续自由落体。
        if (AngelAltar.isAltarDimension(level) && player.m_20186_() <= level.m_141937_()) {
            returnToOverworld(player, data);
            data.m_128356_("cooldownUntil", now + RETURN_COOLDOWN_TICKS);
            save(player, data);
            syncFeatherCooldown(player, RETURN_COOLDOWN_TICKS);
            say(player, "chat.maid_smart.angel.martyrFeatherVoid");
        }
    }

    /** 登出：清升空与 buff，保留返回点（在坛维度下线还能回来）。 */
    public static void onLogout(ServerPlayer player) {
        if (player == null) {
            return;
        }
        CompoundTag data = data(player);
        if (data.m_128471_("ascending")) {
            clearAscend(player, data);
            save(player, data);
        }
    }

    /** 到达坛维度后收尾：去 levitation、给缓降、清摔落距离。 */
    public static void onArrive(ServerPlayer player) {
        removeEffect(player, "levitation");
        removeEffect(player, "slow_falling");
        giveSlowFalling(player, SLOW_FALL_TICKS);
        player.f_19789_ = 0.0F;
        player.m_20256_(Vec3.f_82478_);
    }

    /** 是否已经记录过返回点；刷怪蛋/指令路径用它判断要不要补记。 */
    public static boolean hasReturn(ServerPlayer player) {
        return data(player).m_128471_("hasReturn");
    }

    /** 刷怪蛋 / 指令进入坛维度前调用：记录当前所在位置作为来处。 */
    public static void rememberReturn(ServerPlayer player) {
        rememberReturn(player, data(player));
    }

    private static void rememberReturn(ServerPlayer player, CompoundTag data) {
        data.m_128379_("hasReturn", true);
        data.m_128359_("returnDim", player.m_9236_().m_46472_().m_135782_().toString());
        data.m_128347_("returnX", player.m_20185_());
        data.m_128347_("returnY", player.m_20186_());
        data.m_128347_("returnZ", player.m_20189_());
        data.m_128359_("returnYaw", Float.toString(player.m_146908_()));
        data.m_128359_("returnPitch", Float.toString(player.m_146909_()));
        save(player, data);
    }

    /**
     * 回到记录的来处；来处无效（维度删了/坐标越界）就回主世界出生点。
     *
     * @return true = 回到原记录点；false = 使用了出生点兜底
     */
    private static boolean returnToOverworld(ServerPlayer player, CompoundTag data) {
        if (data.m_128471_("hasReturn")) {
            String dim = data.m_128461_("returnDim");
            double x = data.m_128459_("returnX");
            double y = data.m_128459_("returnY");
            double z = data.m_128459_("returnZ");
            float yaw = parseFloat(data.m_128461_("returnYaw"), player.m_146908_());
            float pitch = parseFloat(data.m_128461_("returnPitch"), player.m_146909_());
            if (dim != null && !dim.isEmpty() && Math.abs(x) <= 30_000_000.0D
                    && Math.abs(z) <= 30_000_000.0D && y >= -128.0D && y <= 512.0D) {
                ResourceLocation id = ResourceLocation.m_135820_(dim);
                if (id != null) {
                    ServerLevel target = player.m_20194_().m_129880_(
                            net.minecraft.resources.ResourceKey.m_135785_(
                                    net.minecraft.core.registries.Registries.f_256858_, id));
                    if (target != null && !AngelAltar.isAltarDimension(target)) {
                        target.m_6325_(((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4);
                        player.m_8999_(target, x, y, z, yaw, pitch);
                        onArrive(player);
                        clearReturn(data);
                        return true;
                    }
                }
            }
        }
        ServerLevel overworld = player.m_20194_().m_129783_();
        BlockPos spawn = overworld.m_220360_();
        overworld.m_6325_(spawn.m_123341_() >> 4, spawn.m_123343_() >> 4);
        player.m_8999_(overworld, spawn.m_123341_() + 0.5D, spawn.m_123342_() + 1.0D,
                spawn.m_123343_() + 0.5D, player.m_146908_(), player.m_146909_());
        onArrive(player);
        clearReturn(data);
        return false;
    }

    /** 当前是否是坛天使的在场切磋者（开场 / 战斗 / 复活都算）。 */
    private static boolean isDueling(ServerPlayer player) {
        EntityBulletAngel angel = EntityBulletAngel.findAnyAngel(player.m_9236_());
        return angel != null && angel.isDuelingPlayer(player);
    }

    /** R1844：使用期间锁住水平位置；展开期连高度一起锁，升空期只允许 levitation 抬高。 */
    private static void enforceLock(ServerPlayer player, CompoundTag data, boolean freezeY) {
        if (!data.m_128471_("lockX")) {
            return;
        }
        double x = data.m_128459_("lockX");
        double y = data.m_128459_("lockY");
        double z = data.m_128459_("lockZ");
        double dy = freezeY ? 0.0D : Math.max(0.0D, player.m_20184_().f_82480_);
        player.m_20256_(new Vec3(0.0D, dy, 0.0D));
        double ty = freezeY ? y : player.m_20186_();
        // R1872：只在明显漂移时纠正。1.21.1 的 connection.teleport 每 tick 发一次会把
        // levitation 的位移反复盖掉（「翅膀展开了人不动」），软锁交给速度与缓慢 X。
        if (Math.abs(player.m_20185_() - x) > 2.0D || Math.abs(player.m_20189_() - z) > 2.0D
                || (freezeY && Math.abs(player.m_20186_() - y) > 2.0D)) {
            player.m_8999_((ServerLevel) player.m_9236_(), x, ty, z,
                    player.m_146908_(), player.m_146909_());
        }
        holdStill(player);
    }

    /** R1844：缓速 10 级，配合服务端位置纠正，让移动输入几乎推不动玩家。 */
    private static void holdStill(ServerPlayer player) {
        MobEffect slow = effect("slowness");
        if (slow != null) {
            player.m_7292_(new MobEffectInstance(slow, 8, 10, false, false, false));
        }
    }

    /** R1844：从头顶上一格扫到世界最高处，任何非空气方块都不允许使用。 */
    private static boolean clearAbove(ServerLevel level, ServerPlayer player) {
        int x = net.minecraft.util.Mth.m_14107_(player.m_20185_());
        int z = net.minecraft.util.Mth.m_14107_(player.m_20189_());
        int start = net.minecraft.util.Mth.m_14107_(player.m_20186_()) + 2;
        for (int y = start; y < level.m_151558_(); y++) {
            if (!level.m_8055_(new BlockPos(x, y, z)).m_60795_()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNight(ServerLevel level) {
        long time = Math.floorMod(level.m_46468_(), 24000L);
        return time >= 13000L && time < 23000L;
    }

    private static void applyLevitation(ServerPlayer player, int ticks) {
        MobEffect effect = effect("levitation");
        if (effect != null) {
            player.m_7292_(new MobEffectInstance(effect, Math.max(1, ticks),
                    LEVITATION_AMPLIFIER, false, false));
        }
    }

    /** R1844：展开期的标记 buff——不抬人，只让客户端知道该画「展开中」的羽翼。 */
    private static void applyUnfold(ServerPlayer player, int ticks) {
        MobEffect effect = effect("slow_falling");
        if (effect != null) {
            player.m_7292_(new MobEffectInstance(effect, Math.max(1, ticks),
                    UNFOLD_AMPLIFIER, false, false));
        }
    }

    private static void giveSlowFalling(ServerPlayer player, int ticks) {
        MobEffect effect = effect("slow_falling");
        if (effect != null) {
            player.m_7292_(new MobEffectInstance(effect, ticks, 0, false, false));
        }
    }

    private static void removeEffect(ServerPlayer player, String id) {
        MobEffect effect = effect(id);
        if (effect != null) {
            player.m_21195_(effect);
        }
    }

    private static MobEffect effect(String id) {
        return ForgeRegistries.MOB_EFFECTS.getValue(new ResourceLocation("minecraft", id));
    }

    private static void clearAscend(ServerPlayer player, CompoundTag data) {
        com.maidsmart.tool.PromaidLog.log("殉道之羽", "clearAscend y=" + (int) player.m_20186_()
                + " flying=" + data.m_128471_("flying"));
        data.m_128379_("ascending", false);
        data.m_128379_("flying", false);
        data.m_128379_("shiftArmed", false);
        data.m_128473_("lockX");
        data.m_128473_("lockY");
        data.m_128473_("lockZ");
        data.m_128356_("ascendUntil", 0L);
        data.m_128356_("unfoldUntil", 0L);
        data.m_128356_("lastWait", 0L);
        removeEffect(player, "levitation");
        removeEffect(player, "slow_falling");
        giveSlowFalling(player, SLOW_FALL_TICKS);
        player.f_19789_ = 0.0F;
    }

    private static void clearReturn(CompoundTag data) {
        data.m_128379_("hasReturn", false);
        data.m_128359_("returnDim", "");
        data.m_128347_("returnX", 0.0D);
        data.m_128347_("returnY", 0.0D);
        data.m_128347_("returnZ", 0.0D);
    }

    private static float parseFloat(String value, float fallback) {
        try {
            return Float.parseFloat(value);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltarPortal.parseFloat", t);
            return fallback;
        }
    }

    private static CompoundTag data(ServerPlayer player) {
        CompoundTag root = player.getPersistentData();
        CompoundTag persisted = root.m_128469_(PERSISTED);
        return persisted.m_128469_(NODE);
    }

    private static void save(ServerPlayer player, CompoundTag data) {
        CompoundTag root = player.getPersistentData();
        CompoundTag persisted = root.m_128469_(PERSISTED);
        persisted.m_128365_(NODE, data);
        root.m_128365_(PERSISTED, persisted);
    }

    private static void say(ServerPlayer player, String key) {
        player.m_213846_(Component.m_237115_(key));
    }

    /** R1847：把持久冷却同步到物品栏冷却覆盖层（盾牌破碎同款白条 + 倒计时）。 */
    private static void syncFeatherCooldown(ServerPlayer player, int ticks) {
        try {
            var cooldowns = player.m_36335_();
            var item = com.maidsmart.ProMaidMod.MARTYR_FEATHER.get();
            cooldowns.m_41527_(item);
            if (ticks > 0) {
                cooldowns.m_41524_(item, ticks);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltarPortal.syncFeatherCooldown", t);
        }
    }

}
