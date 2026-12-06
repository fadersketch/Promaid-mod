package com.maidsmart.client;

import com.maidsmart.angel.EntityBulletAngel;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.world.entity.Entity;

/**
 * R1802：和本地 hatmod 的音乐让位。
 *
 * <p>hatmod 的帽子 BGM / Teto 舞曲都只在客户端播放，主 mod 不编译依赖它；
 * 这里用反射读取它的运行时状态。只有「戴帽者 / Teto 本人在天使索敌范围（64 格）内，
 * 且那条音乐没有被静音、也没有停」才算正在播放。
 */
final class AngelMusicCompat {

    /** 与天使索敌口径一致：64 格。 */
    private static final double RANGE = 64.0D;
    /** 极低但非零的音量：让天使的音轨在让位期间仍留在引擎里，回来时能从原位置继续。 */
    static final float SILENT_VOLUME = 0.002F;

    private static boolean probed;
    private static boolean hatReady;
    private static boolean tetoReady;
    private static Field hatTracks;
    private static Field trackWearer;
    private static Field trackInstance;
    private static Method hatMuted;
    private static Field tetoTarget;
    private static Field tetoInstance;
    private static Method tetoMuted;
    private static Method stopped;

    private AngelMusicCompat() {
    }

    static boolean anyNearbyMusic(EntityBulletAngel angel) {
        if (angel == null || angel.m_9236_() == null || !angel.m_9236_().f_46443_) {
            return false;
        }
        probe();
        if (!hatReady && !tetoReady) {
            return false;
        }
        try {
            return (hatReady && hatNear(angel)) || (tetoReady && tetoNear(angel));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelMusicCompat.probe", t);
            return false;
        }
    }

    private static void probe() {
        if (probed) {
            return;
        }
        probed = true;
        try {
            stopped = SoundInstance.class.getMethod("m_7801_");
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelMusicCompat.stopped", t);
            stopped = null;
        }
        try {
            Class<?> player = Class.forName("com.hatmod.client.HatMusicPlayer");
            hatTracks = player.getDeclaredField("TRACKS");
            hatTracks.setAccessible(true);
            Class<?> track = Class.forName("com.hatmod.client.HatMusicPlayer$Track");
            trackWearer = track.getDeclaredField("wearer");
            trackWearer.setAccessible(true);
            trackInstance = track.getDeclaredField("instance");
            trackInstance.setAccessible(true);
            Class<?> instance = Class.forName("com.hatmod.client.HatMusicInstance");
            hatMuted = instance.getDeclaredMethod("isMuted");
            hatMuted.setAccessible(true);
            hatReady = true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelMusicCompat.hat", t);
            hatReady = false;
        }
        try {
            Class<?> teto = Class.forName("com.hatmod.client.TetoDanceMusic");
            tetoTarget = teto.getDeclaredField("target");
            tetoTarget.setAccessible(true);
            tetoInstance = teto.getDeclaredField("instance");
            tetoInstance.setAccessible(true);
            tetoMuted = teto.getMethod("muted");
            tetoReady = true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelMusicCompat.teto", t);
            tetoReady = false;
        }
    }

    private static boolean hatNear(EntityBulletAngel angel) throws Exception {
        Object value = hatTracks.get(null);
        if (!(value instanceof Map<?, ?> tracks)) {
            return false;
        }
        for (Object track : tracks.values()) {
            Object instance = trackInstance.get(track);
            if (instance == null || Boolean.TRUE.equals(hatMuted.invoke(instance))) {
                continue;
            }
            if (stopped != null && Boolean.TRUE.equals(stopped.invoke(instance))) {
                continue;
            }
            Object wearer = trackWearer.get(track);
            if (wearer instanceof Entity entity && near(entity, angel)) {
                return true;
            }
        }
        return false;
    }

    private static boolean tetoNear(EntityBulletAngel angel) throws Exception {
        if (tetoMuted != null && Boolean.TRUE.equals(tetoMuted.invoke(null))) {
            return false;
        }
        Object target = tetoTarget.get(null);
        if (!(target instanceof Entity entity) || !near(entity, angel)) {
            return false;
        }
        Object instance = tetoInstance.get(null);
        return instance == null || stopped == null
                || !Boolean.TRUE.equals(stopped.invoke(instance));
    }

    private static boolean near(Entity entity, EntityBulletAngel angel) {
        return entity != null && !entity.m_213877_() && entity.m_9236_() == angel.m_9236_()
                && entity.m_20275_(angel.m_20185_(), angel.m_20186_(), angel.m_20189_())
                <= RANGE * RANGE;
    }
}
