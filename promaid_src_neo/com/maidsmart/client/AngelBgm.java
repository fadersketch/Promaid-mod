package com.maidsmart.client;

import java.util.List;

import com.maidsmart.angel.AngelStateNetworking;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/**
 * 枪弹天使第 4 段起的专属 BGM（客户端自行播放）。
 *
 * <p>R1500：专属曲改到 RECORDS 声道播，MUSIC 声道在整段战斗里压到 0。
 * 原版 SoundEngine 只在开播时读一次实例音量，之后改实例音量无效；旧版从 0 淡入
 * 等于整首静音。现在实例直接满音量，MUSIC 归零只负责压掉原版音乐。
 *
 * <p>复活最后 3 秒先把原版 MUSIC 淡到 0；复活完成立刻开播专属曲；退场 / 回 0 段时停曲
 * 并把 MUSIC 声道还给玩家设置。离开 128 格只静音不停曲——时间轴继续走，回来接着放；
 */
public final class AngelBgm {

    /** 复活结束前开始压低原版音乐的长度（刻）。 */
    private static final int PRE_FADE_TICKS = 60;
    /** 听者与天使的最大距离（格）：超过它静音（不停播）。 */
    private static final double RANGE = 176.0D;
    /** R1589：领域内最低音量——只要还在领域中，就一定听得见。 */
    private static final float MIN_IN_DOMAIN = 0.32F;
    /** R1589：出领域后再淡出这么久彻底静音（格）。 */
    private static final double OUT_FADE = 48.0D;
    /** R1511：这个距离内满音量，之外线性淡到 0。 */
    private static final double FULL_VOLUME_DIST = 32.0D;
    /** 重新找天使的间隔（刻）。 */
    private static final int SCAN_TICKS = 20;
    /** R1511：开播淡入时长（刻）。 */
    private static final int FADE_IN_TICKS = 40;

    private enum State { IDLE, PRE_FADE, PLAYING }

    private static State state = State.IDLE;
    private static int preLeft;
    private static int scanTimer;
    /** R1511：开播淡入进度（刻） */
    private static int fadeTicks;
    /** 本段开播以来的播放刻（歌词 arc 的时间轴；音源循环时跟着回卷） */
    private static long playTicks;
    /** R1824：上一次客户端 tick 的单调时钟（纳秒）——手册等界面暂停 tick 时用来补齐 BGM 时间轴。 */
    private static long lastTickNanos;
    /** R1578：战斗状态短暂缺失（走远回来重进追踪 / 客户端实体重建）的宽限拍数——
     *  满 3 秒才真的收曲，否则会被当成一场新战斗，音乐从头播。 */
    private static final int STOP_GRACE_TICKS = 60;
    private static int wantLostTicks;
    private static EntityBulletAngel angel;
    private static AngelBgmInstance sound;
    private static net.minecraft.client.multiplayer.ClientLevel lastLevel;
    /** R1555：守卫在场门——她 128 格内有天使就开守卫（每 20 拍扫一次，与 BGM 播放解耦）。 */
    private static boolean angelNear;
    private static int angelNearTimer;
    /** R1802：hatmod 的帽子 / Teto 正在附近放歌——让位静音，时间轴继续。 */
    private static boolean ducked;

    private AngelBgm() {
    }

    /** 客户端每刻调用（由 {@code PromaidClientSetup} 的 ClientTickEvent 转进来）。 */
    public static void onClientTick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            reset(mc);
            return;
        }
        // R1831：玩家死亡时立即收曲并把 MUSIC 声道还回去。单人死亡界面会暂停客户端 tick
        // （mc.isPaused() 分支提前 return），不先判死亡的话音乐会在死亡界面一直播下去。
        if (!mc.player.isAlive()) {
            reset(mc);
            return;
        }
        long nowNanos = System.nanoTime();
        long deltaNanos = lastTickNanos == 0L ? 0L : nowNanos - lastTickNanos;
        lastTickNanos = nowNanos;
        if (mc.isPaused()) {
            // R1824：手册/菜单暂停的是客户端 tick，声音仍在播——把暂停期间漏掉的拍数补上，
            // 关闭界面后 arc 不会停在开书那一刻。
            if (state == State.PLAYING && sound != null) {
                playTicks = advancePlayTicks(deltaNanos);
            }
            return; // 暂停：不推进淡出，也不判定是否退场
        }
        if (lastLevel != mc.level) {
            reset(mc);
            lastLevel = mc.level;
        }
        if (--scanTimer <= 0) {
            scanTimer = SCAN_TICKS;
        }
        if (angel == null || angel.isRemoved()) {
            angel = findNearest(mc);
        }
        boolean known = angel != null && !angel.isRemoved();
        boolean want = known && angel.getPhase().index() >= 4 && !angel.isDying();
        boolean reviving = known && angel.isReviving();
        ducked = known && AngelMusicCompat.anyNearbyMusic(angel);
        int left = angel == null ? 0
                : AngelStateNetworking.reviveTicksOf(angel.getId(), 0);
        switch (state) {
            case IDLE:
                if (want && !reviving) {
                    beginAtCompletion(mc);
                } else if (reviving && left > 0
                        && left <= PRE_FADE_TICKS && angel.getPhase().index() == 3) {
                    enterPreFade(mc, left);
                } else if (want && reviving && left > 0
                        && left <= PRE_FADE_TICKS) {
                    enterPreFade(mc, left); // 玩家中途进服：等本轮复活完成再开播
                }
                break;
            case PRE_FADE:
                if (angel == null || angel.isRemoved()) {
                    reset(mc);
                    break;
                }
                if (!reviving) {
                    if (want) {
                        beginAtCompletion(mc);
                    } else {
                        reset(mc);
                    }
                    break;
                }
                if (left > 0) {
                    preLeft = Math.min(preLeft, left);
                }
                if (preLeft > 0) {
                    preLeft--;
                }
                fadeWorldMusic(mc, preLeft / (float) PRE_FADE_TICKS);
                // R1765：预淡出阶段直接停掉原版曲目——只在真有曲目时停一次
                // （stopPlaying 每次给下一首 +100 拍调度，每刻都调会把原版音乐推迟数小时）
                if (mc.getMusicManager().isPlayingMusic(mc.getSituationalMusic())) {
                    mc.getMusicManager().stopPlaying();
                }
                break;
            case PLAYING:
                // R1534：走远不算战斗结束——只静音，时间轴继续走，回来接着放
                // R1578：状态短暂缺失（重进追踪 / 客户端实体重建）同样不算结束，宽限 3 秒。
                if (known && !want) {
                    if (++wantLostTicks >= STOP_GRACE_TICKS) {
                        reset(mc);
                        break;
                    }
                } else {
                    wantLostTicks = 0;
                }
                playTicks = advancePlayTicks(deltaNanos);
                // 玩家中途改音乐音量会把 MUSIC 拉回来，每刻再压一次
                mc.getSoundManager().updateSourceVolume(SoundSource.MUSIC, 0.0F);
                if (mc.getMusicManager().isPlayingMusic(mc.getSituationalMusic())) {
                    mc.getMusicManager().stopPlaying();
                }
                ensureSound(mc);
                if (sound != null) {
                    sound.setFade(nextFade(want, mc));
                }
                break;
            default:
                break;
        }
        // R1553：她的 BGM 在响 → 拦下跳鬼图生物的客户端恐怖层；大运 BGM 全体让位（无 Boss 时最高优先级）
        // R1555：守卫的门改成「她 128 格内在场」——不再要求 BGM 在播（0~3 段闲时同样守护）。
        // 实测教训：门挂在 isPlaying 上时守卫整段失效（跳脸都拦不住），哭声/贴脸音乐照常。
        if (--angelNearTimer <= 0) {
            angelNearTimer = 20;
            angelNear = !mc.level.getEntitiesOfClass(EntityBulletAngel.class,
                    mc.player.getBoundingBox().inflate(128.0D)).isEmpty();
        }
        boolean audible = isPlaying();
        DaYunMusicPlayer.setSuppressed(audible);
        // R1642：BGM 在响也要守——她走远（>128 格）时音乐仍响，旧门只认 angelNear 会漏掉。
        if (angelNear || audible) {
            tickGhostGuard(mc);
        }
    }

    /**
     * R1824：推进 BGM 时间轴。正常一刻一拍；两次 tick 间隔超过 100 ms（手册暂停 /
     * 客户端卡顿）时按真实时间补齐，保证 arc 与仍在播放的声音对齐。
     */
    private static long advancePlayTicks(long deltaNanos) {
        long add = 1L;
        if (deltaNanos > 100_000_000L) {
            add = Math.max(1L, Math.round(deltaNanos / 50_000_000.0D));
        }
        long next = playTicks + add;
        return AngelArcLyrics.LOOP_TICKS > 0 ? next % AngelArcLyrics.LOOP_TICKS : next;
    }

    /** R1511：距离系数 × 开播淡入。追踪不到 = 0；32 格内满，128 格外 0。 */
    private static float nextFade(boolean known, Minecraft mc) {
        if (fadeTicks < FADE_IN_TICKS) {
            fadeTicks++;
        }
        float fadeIn = fadeTicks / (float) FADE_IN_TICKS;
        if (ducked || !known) {
            // R1802：让位/离开视野时只压到近乎无声，不把音轨从引擎里撤掉。
            return AngelMusicCompat.SILENT_VOLUME;
        }
        double dist = Math.sqrt(angel.distanceToSqr(
                mc.player.getX(), mc.player.getY(), mc.player.getZ()));
        // R1589：领域里留一个底噪——墙内始终听得见，出墙 48 格才彻底静音。
        double domain = domainRadiusOf();
        float byDist;
        if (dist <= FULL_VOLUME_DIST) {
            byDist = 1.0F;
        // R1594：墙内与否按立方结界判定（轴向），角落不再被球面公式误判
        } else if (domainInsideCube(mc)) {
            double span = Math.max(1.0D, domain - FULL_VOLUME_DIST);
            byDist = (float) (1.0D - (1.0D - MIN_IN_DOMAIN)
                    * (dist - FULL_VOLUME_DIST) / span);
        } else {
            byDist = (float) Math.max(0.0D,
                    MIN_IN_DOMAIN * (1.0D - (dist - domain) / OUT_FADE));
        }
        return Math.max(AngelMusicCompat.SILENT_VOLUME, Math.min(fadeIn, byDist));
    }

    /** R1589：客户端缓存里的领域半径；还没收到包时按第 4 段起的老口径 128。 */
    private static double domainRadiusOf() {
        if (angel == null) {
            return 128.0D;
        }
        double[] d = AngelStateNetworking.domainOf(angel.getId());
        return d == null || d[3] < 1.0D ? 128.0D : d[3];
    }

    /** R1594：玩家是否在立方结界内；还没收到领域包时退回旧球面口径。 */
    private static boolean domainInsideCube(Minecraft mc) {
        if (angel == null) {
            return false;
        }
        double[] d = AngelStateNetworking.domainOf(angel.getId());
        if (d == null || d[3] < 1.0D) {
            double dist = Math.sqrt(angel.distanceToSqr(mc.player.getX(),
                    mc.player.getY(), mc.player.getZ()));
            return dist <= 128.0D;
        }
        double px = mc.player.getX();
        double py = mc.player.getY();
        double pz = mc.player.getZ();
        return Math.abs(px - d[0]) <= d[3] && Math.abs(py - d[1]) <= d[3]
                && Math.abs(pz - d[2]) <= d[3];
    }

    /** 进入复活末尾的原版音乐预淡出。 */
    private static void enterPreFade(Minecraft mc, int left) {
        state = State.PRE_FADE;
        preLeft = Math.min(PRE_FADE_TICKS, Math.max(1, left));
        com.maidsmart.tool.PromaidLog.log("BGM", "复活剩余 " + left
                + " 刻，开始淡出原版音乐（" + preLeft + " 刻）");
    }

    /** 复活完成那一拍：MUSIC 归零、专属曲以满音量在 RECORDS 声道开播。 */
    private static void beginAtCompletion(Minecraft mc) {
        playTicks = 0;
        fadeTicks = 0;
        wantLostTicks = 0;
        mc.getSoundManager().updateSourceVolume(SoundSource.MUSIC, 0.0F);
        start(mc);
        state = State.PLAYING;
        com.maidsmart.tool.PromaidLog.log("BGM", "复活完成 → 专属 BGM 开播");
    }

    private static void ensureSound(Minecraft mc) {
        if (sound == null || !mc.getSoundManager().isActive(sound)) {
            start(mc);
        }
    }

    private static void start(Minecraft mc) {
        sound = new AngelBgmInstance(bgmGain(mc));
        mc.getSoundManager().play(sound);
        // R1515：声音是被引擎丢掉后重建的（走远/切维度回来）——歌词轴必须跟着从头来，
        // 否则音乐从头放、字幕还停在上一次的位置。
        playTicks = 0;
    }

    /**
     * 专属曲走 RECORDS，音量按「音乐滑块 / 唱片滑块」折算，听感仍归音乐滑块管。
     * R1881：整合包常把「音乐」滑块设成 0 来关原版音乐；此时退回唱片滑块，
     * 否则 boss 曲会被一起静音（实测真菌整合包 soundCategory_music=0.0）。
     */
    private static float bgmGain(Minecraft mc) {
        float music = mc.options.getSoundSourceVolume(SoundSource.MUSIC);
        float recordsRaw = mc.options.getSoundSourceVolume(SoundSource.RECORDS);
        if (music <= 0.001F) {
            return Math.max(0.0F, Math.min(1.0F, recordsRaw));
        }
        float records = Math.max(0.05F, recordsRaw);
        return Math.max(0.0F, Math.min(1.0F, music / records));
    }

    /** 只压引擎里的 MUSIC 声道，不改玩家设置；倍数按玩家当前设定值算。 */
    private static void fadeWorldMusic(Minecraft mc, float factor) {
        float base = mc.options.getSoundSourceVolume(SoundSource.MUSIC);
        mc.getSoundManager().updateSourceVolume(SoundSource.MUSIC,
                base * Math.max(0.0F, Math.min(1.0F, factor)));
    }

    private static EntityBulletAngel findNearest(Minecraft mc) {
        List<EntityBulletAngel> list = mc.level.getEntitiesOfClass(EntityBulletAngel.class,
                mc.player.getBoundingBox().inflate(RANGE));
        EntityBulletAngel best = null;
        double bestDist = RANGE * RANGE;
        for (EntityBulletAngel candidate : list) {
            int phase = candidate.getPhase().index();
            if (candidate.isDying() || (phase < 4 && !(phase == 3 && candidate.isReviving()))) {
                continue;
            }
            double dist = candidate.distanceToSqr(mc.player.getX(), mc.player.getY(), mc.player.getZ());
            if (dist < bestDist) {
                bestDist = dist;
                best = candidate;
            }
        }
        return best;
    }

    /** 退出世界 / 切维度 / 没进世界：停声、恢复 MUSIC 声道、清状态。 */
    public static void clear() {
        reset(Minecraft.getInstance());
    }

    // ---------------- R1553：鬼图拦截（可选依赖，反射探针一次解析） ----------------

    private static Class<?> ghostMusicCls;
    private static java.lang.reflect.Field ghostNearField;
    /** R1642：对方的扫描计时——置大值后它不会再把 ghostNear 翻回 true（翻了就会 duck 我们）。 */
    private static java.lang.reflect.Field ghostScanTtlField;
    private static Class<?> ghostScareCls;
    private static java.lang.reflect.Field scareTicksField;
    private static boolean ghostProbeScanned;
    /** R1553：安抚台词的冷却（10 秒），避免拦截持续期间每拍刷屏。 */
    private static long ghostCalmOkUntil;

    private static void scanGhostProbe() {
        if (ghostProbeScanned) {
            return;
        }
        ghostProbeScanned = true;
        try {
            ghostMusicCls = Class.forName("cn.blockforge.generated.mod3bd0b4a0.GhostMusicClient");
            ghostNearField = ghostMusicCls.getDeclaredField("ghostNear");
            ghostNearField.setAccessible(true);
        } catch (Throwable t) {
            ghostMusicCls = null;
            com.maidsmart.diag.Diag.swallow("AngelBgm.ghostMusic", t);
        }
        if (ghostMusicCls != null) {
            try {
                ghostScanTtlField = ghostMusicCls.getDeclaredField("scanTtl");
                ghostScanTtlField.setAccessible(true);
            } catch (Throwable t) {
                ghostScanTtlField = null;
                com.maidsmart.diag.Diag.swallow("AngelBgm.ghostScanTtl", t);
            }
        }
        try {
            ghostScareCls = Class.forName("cn.blockforge.generated.mod3bd0b4a0.GhostLethalScareClient");
            scareTicksField = ghostScareCls.getDeclaredField("remainingTicks");
            scareTicksField.setAccessible(true);
        } catch (Throwable t) {
            ghostScareCls = null;
            com.maidsmart.diag.Diag.swallow("AngelBgm.ghostScare", t);
        }
    }

    /**
     * R1553：鬼图拦截——她的 BGM 在响时，把跳鬼图生物的客户端恐怖层整个按住：
     * 贴脸 BGM 禁言（让其自还原 MUSIC/RECORDS）并停掉音效、跳脸鬼图直接掐灭；
     * 拦到了就安抚一句。服务端定身由 tickHorrorPin 负责，这里只管画面与声音。
     */
    private static void tickGhostGuard(Minecraft mc) {
        scanGhostProbe();
        boolean intercepted = false;
        if (ghostNearField != null) {
            try {
                if (ghostNearField.getBoolean(null)) {
                    ghostNearField.setBoolean(null, false);
                    intercepted = true;
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelBgm.ghostNear", t);
            }
        }
        if (ghostScanTtlField != null) {
            try {
                // R1642：它的 onClientTick 每 10 拍重扫一次并自己把 ghostNear 写回 true，
                // 随后 beginDuck 会把 MUSIC / RECORDS 两个声道压到 0——我们的专属曲就在
                // RECORDS 上，听感就是「被怨灵 BGM 盖掉」。把扫描计时顶住，它就只走
                // stop + endDuck（把玩家音量原样还回去）。
                ghostScanTtlField.setInt(null, 40);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelBgm.ghostScanTtl", t);
            }
        }
        if (scareTicksField != null) {
            try {
                if (scareTicksField.getInt(null) > 0) {
                    scareTicksField.setInt(null, 0);
                    intercepted = true;
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelBgm.ghostScare.tick", t);
            }
        }
        if (mc.getSoundManager() != null) {
            mc.getSoundManager().stop(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                    "maid_dismemberment", "ghost_horror_music"), SoundSource.MASTER);
            mc.getSoundManager().stop(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                    "maid_dismemberment", "ghost_lethal_scare"), SoundSource.MASTER);
            // R1554：夜间哭声由服务端定向包驱动，定身拦不住——按注册名一并停（HOSTILE 声道）
            mc.getSoundManager().stop(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                    "maid_dismemberment", "ghost_cry_sobbing"), SoundSource.HOSTILE);
            mc.getSoundManager().stop(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                    "maid_dismemberment", "ghost_cry_wail"), SoundSource.HOSTILE);
        }
        if (intercepted) {
            if (mc.player != null && mc.level != null
                    && mc.level.getGameTime() >= ghostCalmOkUntil) {
                ghostCalmOkUntil = mc.level.getGameTime() + 200L;
                mc.player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "chat.maid_smart.angel.ghostCalm"), true);
            }
            com.maidsmart.tool.PromaidLog.log("BGM", "鬼图拦截：已掐灭跳脸画面与贴脸音乐，安抚玩家");
        }
    }

    /** 专属 BGM 正在播放吗（屏幕上方的歌词 arc 读这里）。R1515：听不见时字幕也要收。 */
    public static boolean isPlaying() {
        return state == State.PLAYING && !ducked
                && sound != null && sound.currentFade() > 0.02F;
    }

    /** 本段开播以来的播放刻（歌词 arc 的时间轴）。 */
    public static long playTicks() {
        return playTicks;
    }

    private static void reset(Minecraft mc) {
        if (sound != null) {
            if (mc != null) {
                mc.getSoundManager().stop(sound);
            }
            sound.stopNow();
            sound = null;
        }
        if (mc != null) {
            mc.getSoundManager().updateSourceVolume(SoundSource.MUSIC,
                    mc.options.getSoundSourceVolume(SoundSource.MUSIC));
        }
        state = State.IDLE;
        preLeft = 0;
        playTicks = 0;
        lastTickNanos = 0L;
        wantLostTicks = 0;
        fadeTicks = 0;
        ducked = false;
        angel = null;
        angelNear = false;
    }
}
