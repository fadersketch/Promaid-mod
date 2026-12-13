package com.maidsmart.angel;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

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
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.getGameTime();
        CompoundTag data = data(player);
        long cooldown = data.getLong("cooldownUntil");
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
            data.putLong("cooldownUntil", now + COOLDOWN_TICKS);
            save(player, data);
            syncFeatherCooldown(player, COOLDOWN_TICKS);
            say(player, atReturn ? "chat.maid_smart.angel.martyrFeatherReturn"
                    : "chat.maid_smart.angel.martyrFeatherNoReturn");
            return true;
        }
        if (!level.dimension().equals(Level.OVERWORLD)) {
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
        if (data.getBoolean("ascending")) {
            // 再按一次 = 主动取消，不让 buff 把人一直往上带
            clearAscend(player, data);
            clearReturn(data);
            data.putLong("cooldownUntil", now);
            save(player, data);
            syncFeatherCooldown(player, 0);
            say(player, "chat.maid_smart.angel.martyrFeatherCancel");
            return true;
        }
        rememberReturn(player, data);
        data.putBoolean("ascending", true);
        data.putBoolean("flying", false);
        data.putDouble("lockX", player.getX());
        data.putDouble("lockY", player.getY());
        data.putDouble("lockZ", player.getZ());
        // 起手时若已经按着 Shift，先等松开再武装取消，避免刚起飞就被自己的蹲键打断
        data.putBoolean("shiftArmed", !player.isShiftKeyDown());
        long unfoldUntil = now + UNFOLD_TICKS;
        data.putLong("unfoldUntil", unfoldUntil);
        data.putLong("ascendUntil", unfoldUntil + ASCEND_TICKS);
        data.putLong("lastWait", now);
        data.putLong("cooldownUntil", now + COOLDOWN_TICKS);
        save(player, data);
        syncFeatherCooldown(player, COOLDOWN_TICKS);
        applyUnfold(player, UNFOLD_TICKS);
        com.maidsmart.tool.PromaidLog.log("殉道之羽", "开始展开 player="
                + player.getUUID() + " y=" + (int) player.getY());
        say(player, "chat.maid_smart.angel.martyrFeatherStart");
        return true;
    }

    /** 服务端每 tick 对每个在线玩家调用。 */
    public static void tick(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        CompoundTag data = data(player);
        long now = level.getGameTime();
        if (data.getBoolean("ascending")) {
            if (!player.isAlive() || !level.dimension().equals(Level.OVERWORLD)) {
                clearAscend(player, data);
                save(player, data);
                return;
            }
            long until = data.getLong("ascendUntil");
            long unfoldUntil = data.getLong("unfoldUntil");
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
            if (!data.getBoolean("shiftArmed")) {
                if (!player.isShiftKeyDown()) {
                    data.putBoolean("shiftArmed", true);
                    save(player, data);
                }
            } else if (player.isShiftKeyDown()) {
                clearAscend(player, data);
                save(player, data);
                say(player, "chat.maid_smart.angel.martyrFeatherCancel");
                return;
            }
            if (now < unfoldUntil) {
                enforceLock(player, data, true);
                if (player.getEffect(MobEffects.SLOW_FALLING) == null) {
                    applyUnfold(player, (int) Math.max(1L, unfoldUntil - now));
                }
                return;
            }
            if (!data.getBoolean("flying")) {
                data.putBoolean("flying", true);
                // R1874：升空期保留 slow_falling IX——客户端羽翼靠它保持展开；
                // 到 gate/取消时由 clearAscend 统一收掉并给落地缓降。
                applyUnfold(player, (int) Math.max(40L, until - now));
                applyLevitation(player, (int) Math.max(1L, until - now));
                save(player, data);
                com.maidsmart.tool.PromaidLog.log("殉道之羽", "开始升空 player="
                        + player.getUUID() + " y=" + (int) player.getY() + " until=" + until);
            }
            double gate = Math.min(ENTRY_Y, level.getMaxBuildHeight() - 12);
            // R1873：升空由服务端显式抬升，levitation 只负责客户端羽翼与手感；
            // 某些 1.21.1 环境里效果会被其它模组/状态抵消，不能再把位移押在它身上。
            if (player.getY() < gate) {
                double lx = data.contains("lockX") ? data.getDouble("lockX") : player.getX();
                double lz = data.contains("lockZ") ? data.getDouble("lockZ") : player.getZ();
                double ny = Math.min(gate, player.getY() + 0.5D);
                player.teleportTo(level, lx, ny, lz, player.getYRot(), player.getXRot());
                if (player.getEffect(MobEffects.LEVITATION) == null) {
                    applyLevitation(player, (int) Math.max(40L, until - now));
                }
                if (player.getEffect(MobEffects.SLOW_FALLING) == null) {
                    applyUnfold(player, 40); // R1874：客户端羽翼标记，缺失时续上
                }
                long lastLift = data.getLong("lastLift");
                if (now - lastLift >= 20L) {
                    data.putLong("lastLift", now);
                    save(player, data);
                    com.maidsmart.tool.PromaidLog.log("殉道之羽", "升空中 y="
                            + (int) player.getY() + " lev="
                            + (player.getEffect(MobEffects.LEVITATION) != null));
                }
            }
            if (player.getY() >= gate) {
                if (AngelAltar.enabledFor(level) && AngelAltar.isReady()
                        && AngelAltar.teleportToAltar(player)) {
                    clearAscend(player, data);
                    // 进坛只锁 1 秒，保证玩家能马上用羽毛返回；长 CD 只约束下一次起飞。
                    data.putLong("cooldownUntil", now + RETURN_COOLDOWN_TICKS);
                    save(player, data);
                    syncFeatherCooldown(player, RETURN_COOLDOWN_TICKS);
                    com.maidsmart.PromaidAdvancements.award(player, "altar_ascension");
                    return;
                }
                long lastWait = data.getLong("lastWait");
                if (now - lastWait >= WAIT_NOTICE_TICKS) {
                    data.putLong("lastWait", now);
                    save(player, data);
                    say(player, "chat.maid_smart.angel.martyrFeatherWaiting");
                    applyLevitation(player, (int) Math.max(40L, until - now));
                }
            }
            return;
        }
        // 参照天境：掉出本维度最低建筑高度就直接送回主世界，而不是继续自由落体。
        if (AngelAltar.isAltarDimension(level) && player.getY() <= level.getMinBuildHeight()) {
            returnToOverworld(player, data);
            data.putLong("cooldownUntil", now + RETURN_COOLDOWN_TICKS);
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
        if (data.getBoolean("ascending")) {
            clearAscend(player, data);
            save(player, data);
        }
    }

    /** 到达坛维度后收尾：去 levitation、给缓降、清摔落距离。 */
    public static void onArrive(ServerPlayer player) {
        player.removeEffect(MobEffects.LEVITATION);
        player.removeEffect(MobEffects.SLOW_FALLING);
        giveSlowFalling(player, SLOW_FALL_TICKS);
        player.fallDistance = 0.0F;
        player.setDeltaMovement(Vec3.ZERO);
    }

    /** 是否已经记录过返回点；刷怪蛋/指令路径用它判断要不要补记。 */
    public static boolean hasReturn(ServerPlayer player) {
        return data(player).getBoolean("hasReturn");
    }

    /** 刷怪蛋 / 指令进入坛维度前调用：记录当前所在位置作为来处。 */
    public static void rememberReturn(ServerPlayer player) {
        rememberReturn(player, data(player));
    }

    private static void rememberReturn(ServerPlayer player, CompoundTag data) {
        data.putBoolean("hasReturn", true);
        data.putString("returnDim", player.level().dimension().location().toString());
        data.putDouble("returnX", player.getX());
        data.putDouble("returnY", player.getY());
        data.putDouble("returnZ", player.getZ());
        data.putString("returnYaw", Float.toString(player.getYRot()));
        data.putString("returnPitch", Float.toString(player.getXRot()));
        save(player, data);
    }

    /**
     * 回到记录的来处；来处无效（维度删了/坐标越界）就回主世界出生点。
     *
     * @return true = 回到原记录点；false = 使用了出生点兜底
     */
    private static boolean returnToOverworld(ServerPlayer player, CompoundTag data) {
        if (data.getBoolean("hasReturn")) {
            String dim = data.getString("returnDim");
            double x = data.getDouble("returnX");
            double y = data.getDouble("returnY");
            double z = data.getDouble("returnZ");
            float yaw = parseFloat(data.getString("returnYaw"), player.getYRot());
            float pitch = parseFloat(data.getString("returnPitch"), player.getXRot());
            if (dim != null && !dim.isEmpty() && Math.abs(x) <= 30_000_000.0D
                    && Math.abs(z) <= 30_000_000.0D && y >= -128.0D && y <= 512.0D) {
                ResourceLocation id = ResourceLocation.tryParse(dim);
                if (id != null) {
                    ServerLevel target = player.getServer().getLevel(
                            ResourceKey.create(Registries.DIMENSION, id));
                    if (target != null && !AngelAltar.isAltarDimension(target)) {
                        target.getChunk(((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4);
                        player.teleportTo(target, x, y, z, yaw, pitch);
                        onArrive(player);
                        clearReturn(data);
                        return true;
                    }
                }
            }
        }
        ServerLevel overworld = player.getServer().overworld();
        BlockPos spawn = overworld.getSharedSpawnPos();
        overworld.getChunk(spawn.getX() >> 4, spawn.getZ() >> 4);
        player.teleportTo(overworld, spawn.getX() + 0.5D, spawn.getY() + 1.0D,
                spawn.getZ() + 0.5D, player.getYRot(), player.getXRot());
        onArrive(player);
        clearReturn(data);
        return false;
    }

    /** 当前是否是坛天使的在场切磋者（开场 / 战斗 / 复活都算）。 */
    private static boolean isDueling(ServerPlayer player) {
        EntityBulletAngel angel = EntityBulletAngel.findAnyAngel(player.level());
        return angel != null && angel.isDuelingPlayer(player);
    }

    /** R1844：使用期间锁住水平位置；展开期连高度一起锁，升空期只允许 levitation 抬高。 */
    private static void enforceLock(ServerPlayer player, CompoundTag data, boolean freezeY) {
        if (!data.contains("lockX")) {
            return;
        }
        double x = data.getDouble("lockX");
        double y = data.getDouble("lockY");
        double z = data.getDouble("lockZ");
        double dy = freezeY ? 0.0D : Math.max(0.0D, player.getDeltaMovement().y);
        player.setDeltaMovement(0.0D, dy, 0.0D);
        double ty = freezeY ? y : player.getY();
        // R1872：只在明显漂移时纠正。1.21.1 的 connection.teleport 每 tick 发一次会把
        // levitation 的位移反复盖掉（「翅膀展开了人不动」），软锁交给速度与缓慢 X。
        if (Math.abs(player.getX() - x) > 2.0D || Math.abs(player.getZ() - z) > 2.0D
                || (freezeY && Math.abs(player.getY() - y) > 2.0D)) {
            player.teleportTo((ServerLevel) player.level(), x, ty, z,
                    player.getYRot(), player.getXRot());
        }
        holdStill(player);
    }

    /** R1844：缓速 10 级，配合服务端位置纠正，让移动输入几乎推不动玩家。 */
    private static void holdStill(ServerPlayer player) {
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 8, 10,
                false, false, false));
    }

    /** R1844：从头顶上一格扫到世界最高处，任何非空气方块都不允许使用。 */
    private static boolean clearAbove(ServerLevel level, ServerPlayer player) {
        int x = Mth.floor(player.getX());
        int z = Mth.floor(player.getZ());
        int start = Mth.floor(player.getY()) + 2;
        for (int y = start; y < level.getMaxBuildHeight(); y++) {
            if (!level.getBlockState(new BlockPos(x, y, z)).isAir()) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNight(ServerLevel level) {
        long time = Math.floorMod(level.getDayTime(), 24000L);
        return time >= 13000L && time < 23000L;
    }

    private static void applyLevitation(ServerPlayer player, int ticks) {
        player.addEffect(new MobEffectInstance(MobEffects.LEVITATION, Math.max(1, ticks),
                LEVITATION_AMPLIFIER, false, false));
    }

    /** R1844：展开期的标记 buff——不抬人，只让客户端知道该画「展开中」的羽翼。 */
    private static void applyUnfold(ServerPlayer player, int ticks) {
        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, Math.max(1, ticks),
                UNFOLD_AMPLIFIER, false, false));
    }

    private static void giveSlowFalling(ServerPlayer player, int ticks) {
        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, ticks, 0, false, false));
    }

    private static void clearAscend(ServerPlayer player, CompoundTag data) {
        com.maidsmart.tool.PromaidLog.log("殉道之羽", "clearAscend y=" + (int) player.getY()
                + " flying=" + data.getBoolean("flying"));
        data.putBoolean("ascending", false);
        data.putBoolean("flying", false);
        data.putBoolean("shiftArmed", false);
        data.remove("lockX");
        data.remove("lockY");
        data.remove("lockZ");
        data.putLong("ascendUntil", 0L);
        data.putLong("unfoldUntil", 0L);
        data.putLong("lastWait", 0L);
        player.removeEffect(MobEffects.LEVITATION);
        player.removeEffect(MobEffects.SLOW_FALLING);
        giveSlowFalling(player, SLOW_FALL_TICKS);
        player.fallDistance = 0.0F;
    }

    private static void clearReturn(CompoundTag data) {
        data.putBoolean("hasReturn", false);
        data.putString("returnDim", "");
        data.putDouble("returnX", 0.0D);
        data.putDouble("returnY", 0.0D);
        data.putDouble("returnZ", 0.0D);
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
        // 走 Entity 的补丁方法，避免解析到 ServerPlayer 的 NeoForge 专属重载（check_loader_api）。
        CompoundTag root = ((net.minecraft.world.entity.Entity) player).getPersistentData();
        CompoundTag persisted = root.getCompound(PERSISTED);
        return persisted.getCompound(NODE);
    }

    private static void save(ServerPlayer player, CompoundTag data) {
        CompoundTag root = ((net.minecraft.world.entity.Entity) player).getPersistentData();
        CompoundTag persisted = root.getCompound(PERSISTED);
        persisted.put(NODE, data);
        root.put(PERSISTED, persisted);
    }

    private static void say(ServerPlayer player, String key) {
        player.displayClientMessage(Component.translatable(key), false);
    }

    /** R1847：把持久冷却同步到物品栏冷却覆盖层（盾牌破碎同款白条 + 倒计时）。 */
    private static void syncFeatherCooldown(ServerPlayer player, int ticks) {
        try {
            var cooldowns = player.getCooldowns();
            var item = com.maidsmart.ProMaidMod.MARTYR_FEATHER.get();
            cooldowns.removeCooldown(item);
            if (ticks > 0) {
                cooldowns.addCooldown(item, ticks);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelAltarPortal.syncFeatherCooldown", t);
        }
    }

}
