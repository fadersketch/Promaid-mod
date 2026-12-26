package com.maidsmart.client;

import com.maidsmart.angel.AngelSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.sounds.SoundSource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

/**
 * 枪弹天使第 4 段 BGM 的一条声音实例（NeoForge 1.21.1）。
 *
 * <p>R1500：改走 RECORDS 声道，基准音量在构造时定死。
 * <p>R1511：按距离淡入淡出——引擎对可 tick 的声音每刻重读 {@link #getVolume()}
 * 并推给声道（与「大运」BGM 同一条机制），所以这里只需把「距离系数 × 开播淡入」
 * 乘进返回值，远走时静音但**不停播**，走回来接着响。
 * <p>R1939：歌词 arc 的时钟改为直接读 OpenAL 音源的真实播放进度（采样偏移 + 流式缓冲边界，
 * 按 44.1 kHz 换算成刻）；不再用「每 tick +1」的近似计时。OpenAL/反射不可用时自动退回原 tick 时钟。
 */
public final class AngelBgmInstance extends SimpleSoundInstance implements TickableSoundInstance {

    /** 已知音源：44.1 kHz 立体声 OGG，总采样数 7,039,633（159.628866 秒）。 */
    private static final int SAMPLE_RATE = 44_100;
    /** 流式缓冲每块 1 秒（Channel.BUFFER_DURATION_SECONDS = 1）。 */
    private static final long BUFFER_SAMPLES = SAMPLE_RATE;
    private static final long TRACK_SAMPLES = 7_039_633L;
    private static final long LAST_BUFFER_START =
            (TRACK_SAMPLES / BUFFER_SAMPLES) * BUFFER_SAMPLES;
    /** OpenAL 常量（不编译期依赖 LWJGL OpenAL，避免编译 classpath 变化）。 */
    private static final int AL_SOURCE_STATE = 0x1010;
    private static final int AL_PLAYING = 0x1012;
    private static final int AL_PAUSED = 0x1013;
    private static final int AL_SAMPLE_OFFSET = 0x1025;

    private static Method alGetSourcei;
    private static Field fSoundManagerEngine;
    private static Field fEngineMap;
    private static Field fHandleChannel;
    private static Field fChannelSource;
    private static boolean audioProbeDone;
    private static boolean audioProbeOk;

    private final float bgmVolume;
    /** R1511：距离淡出 × 开播淡入（0~1）；起播从 0 开始由 AngelBgm 逐刻写入 */
    private float fade;
    private boolean stopped;
    /** R1931：SoundEngine 每 tick 推进的近似刻（音频反射不可用时的兜底时钟）。 */
    private long positionTicks;
    /** R1939：OpenAL 音源 id（客户端 tick 里解析）。 */
    private int sourceId = -1;
    /** R1939：音频采样时钟状态。 */
    private long audioBaseSamples;
    private int lastAudioOffset = -1;
    private long lastQueryNanos;
    private long lastTotalSamples;
    private boolean audioCumulativeMode;

    public AngelBgmInstance(float volume) {
        super(AngelSounds.bgm().getLocation(), SoundSource.RECORDS, volume, 1.0F,
                SoundInstance.createUnseededRandom(), true, 0, SoundInstance.Attenuation.NONE,
                0.0D, 0.0D, 0.0D, true);
        this.bgmVolume = volume;
    }

    void stopNow() {
        this.stopped = true;
    }

    /** R1511：每刻由 {@link AngelBgm} 写入距离系数（0 = 听不见，1 = 满）。 */
    void setFade(float value) {
        this.fade = Math.max(0.0F, Math.min(1.0F, value));
    }

    /** R1515：当前淡化系数——字幕据此判断「已经听不见了」。 */
    float currentFade() {
        return this.fade;
    }

    /** R1925：歌词 arc 读取的播放刻（循环回卷后 0..LOOP_TICKS）。 */
    long positionTicks() {
        return AngelArcLyrics.LOOP_TICKS > 0
                ? this.positionTicks % AngelArcLyrics.LOOP_TICKS : this.positionTicks;
    }

    /** R1939：歌词 arc 直接读音频真实进度（刻，浮点）；不可用时回退 tick 时钟。 */
    double positionTicksPrecise() {
        if (this.sourceId < 0) {
            return fallbackTicks();
        }
        try {
            if (alGetSourcei == null) {
                return fallbackTicks();
            }
            int state = intCall(alGetSourcei.invoke(null, this.sourceId, AL_SOURCE_STATE), -1);
            if (state == AL_PAUSED) {
                // 暂停：时钟冻结在最后音频位置；恢复后从同一采样继续。
                this.lastQueryNanos = 0L;
                return this.lastTotalSamples > 0L
                        ? samplesToTicks(this.lastTotalSamples) : fallbackTicks();
            }
            if (state != AL_PLAYING) {
                this.lastQueryNanos = 0L;
                return fallbackTicks();
            }
            int offset = intCall(alGetSourcei.invoke(null, this.sourceId, AL_SAMPLE_OFFSET), -1);
            if (offset < 0) {
                return fallbackTicks();
            }
            long total = this.advanceAudioSamples(offset, System.nanoTime());
            this.lastTotalSamples = total;
            return samplesToTicks(total);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelBgmInstance.audioClock", t);
            return fallbackTicks();
        }
    }

    private double fallbackTicks() {
        return (double) this.positionTicks();
    }

    private static int intCall(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }

    /**
     * R1939：把 OpenAL 的缓冲内采样偏移换算成累计播放采样。
     *
     * <p>OpenAL 对排队流式缓冲的 offset 通常按当前缓冲计（每 1 秒回绕到 0）；
     * 这里按 159 个整秒缓冲 + 最后 0.628866 秒短缓冲的精确边界累计。
     * 若驱动给出的是整个队列内的累计偏移（会超过单缓冲长度），自动切到队列基准模式。
     */
    private long advanceAudioSamples(int offset, long now) {
        long dtSamples = 0L;
        if (this.lastQueryNanos > 0L && now > this.lastQueryNanos) {
            double dtSec = (now - this.lastQueryNanos) * 1.0E-9D;
            dtSamples = (long) Math.min(dtSec * SAMPLE_RATE, SAMPLE_RATE * 30.0D);
        }
        if (this.lastAudioOffset < 0) {
            this.lastAudioOffset = offset;
            this.lastQueryNanos = now;
            this.audioBaseSamples = 0L;
            return offset;
        }
        if (!this.audioCumulativeMode && offset > BUFFER_SAMPLES + 128L) {
            this.audioCumulativeMode = true;
            this.audioBaseSamples = Math.max(0L, this.lastTotalSamples - offset);
        }
        if (this.audioCumulativeMode) {
            if (offset < this.lastAudioOffset - 64) {
                // 已播完的缓冲被移出队列：offset 回落，基准补回等量采样与两次查询间流逝的采样。
                this.audioBaseSamples += (this.lastAudioOffset - offset) + dtSamples;
            }
            this.lastAudioOffset = offset;
            this.lastQueryNanos = now;
            return this.audioBaseSamples + offset;
        }
        long curLen = bufferLengthAt(this.audioBaseSamples);
        if (offset > curLen + 128L) {
            this.audioCumulativeMode = true;
            this.audioBaseSamples = Math.max(0L, this.lastTotalSamples - offset);
            this.lastAudioOffset = offset;
            this.lastQueryNanos = now;
            return this.audioBaseSamples + offset;
        }
        if (offset < this.lastAudioOffset - 128) {
            // 当前缓冲播完，OpenAL 切到下一块（或切到循环末尾的短缓冲）。
            this.audioBaseSamples = nextBoundary(this.audioBaseSamples);
            long expected = this.lastTotalSamples + dtSamples;
            int guard = 0;
            while (this.audioBaseSamples + offset + BUFFER_SAMPLES / 2L < expected
                    && guard++ < 4000) {
                this.audioBaseSamples = nextBoundary(this.audioBaseSamples);
            }
            curLen = bufferLengthAt(this.audioBaseSamples);
            if (offset > curLen) {
                offset = (int) curLen;
            }
            this.lastAudioOffset = offset;
            this.lastQueryNanos = now;
            return this.audioBaseSamples + offset;
        }
        if (offset < this.lastAudioOffset) {
            offset = this.lastAudioOffset; // 极小抖动 / 查询到缓冲末尾
        }
        this.lastAudioOffset = offset;
        this.lastQueryNanos = now;
        return this.audioBaseSamples + offset;
    }

    private static long bufferLengthAt(long base) {
        long pos = base % TRACK_SAMPLES;
        if (pos < 0L) {
            pos += TRACK_SAMPLES;
        }
        if (pos < LAST_BUFFER_START) {
            return BUFFER_SAMPLES;
        }
        return TRACK_SAMPLES - pos;
    }

    private static long nextBoundary(long base) {
        return base + bufferLengthAt(base);
    }

    private static double samplesToTicks(long totalSamples) {
        long wrapped = totalSamples % TRACK_SAMPLES;
        if (wrapped < 0L) {
            wrapped += TRACK_SAMPLES;
        }
        double loopTicks = AngelArcLyrics.LOOP_TICKS > 0
                ? AngelArcLyrics.LOOP_TICKS : 3193.0D;
        return wrapped * loopTicks / (double) TRACK_SAMPLES;
    }

    /** R1939：客户端 tick 里解析本声音实例对应的 OpenAL 音源（反射 SoundEngine 内部表）。 */
    private void resolveSourceIfNeeded() {
        if (this.sourceId >= 0 && (this.positionTicks & 63L) != 0L) {
            return;
        }
        probeAudio();
        if (!audioProbeOk) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            Object manager = mc.getSoundManager();
            if (manager == null) {
                return;
            }
            Object engine = fSoundManagerEngine.get(manager);
            if (engine == null) {
                return;
            }
            Object mapObj = fEngineMap.get(engine);
            if (!(mapObj instanceof Map<?, ?> map)) {
                return;
            }
            Object handle = map.get(this);
            if (handle == null) {
                return;
            }
            Object channel = fHandleChannel.get(handle);
            if (channel == null) {
                return;
            }
            Object src = fChannelSource.get(channel);
            if (src instanceof Number n && n.intValue() > 0) {
                this.sourceId = n.intValue();
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelBgmInstance.resolveSource", t);
        }
    }

    private static void probeAudio() {
        if (audioProbeDone) {
            return;
        }
        audioProbeDone = true;
        try {
            Class<?> al = Class.forName("org.lwjgl.openal.AL10");
            alGetSourcei = al.getMethod("alGetSourcei", int.class, int.class);
            fSoundManagerEngine = accessible(
                    net.minecraft.client.sounds.SoundManager.class, "soundEngine");
            fEngineMap = accessible(
                    net.minecraft.client.sounds.SoundEngine.class, "instanceToChannel");
            fHandleChannel = accessible(
                    net.minecraft.client.sounds.ChannelAccess.ChannelHandle.class, "channel");
            fChannelSource = accessible(
                    com.mojang.blaze3d.audio.Channel.class, "source");
            audioProbeOk = true;
        } catch (Throwable t) {
            audioProbeOk = false;
            com.maidsmart.diag.Diag.swallow("AngelBgmInstance.probeAudio", t);
        }
    }

    private static Field accessible(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void advanceClock() {
        // R1931：回退时钟——声音实例每被 SoundEngine tick 一次 +1。
        this.positionTicks++;
    }

    @Override
    public float getVolume() {
        return this.bgmVolume * this.fade;
    }

    @Override
    public boolean canStartSilent() {
        return true;
    }

    @Override
    public void tick() {
        // R1925：播放刻随声音实例推进；R1939：实际 arc 读 OpenAL 采样时钟，这里只留回退与音源解析。
        this.advanceClock();
        this.resolveSourceIfNeeded();
    }

    @Override
    public boolean isStopped() {
        return this.stopped;
    }
}
