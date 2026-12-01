package com.maidsmart.client;

import com.maidsmart.angel.AngelSounds;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.sounds.SoundSource;

/**
 * 枪弹天使第 4 段 BGM 的一条声音实例：非 positional、跟随听者、可循环。
 *
 * <p>R1500：改走 RECORDS 声道，基准音量在构造时定死。
 * <p>R1511：按距离淡入淡出——引擎对可 tick 的声音每刻重读 {@code getVolume()}
 * 并推给声道（与「大运」BGM 同一条机制），远走时静音但**不停播**。
 */
public final class AngelBgmInstance extends SimpleSoundInstance implements TickableSoundInstance {

    private final float bgmVolume;
    /** R1511：距离淡出 × 开播淡入（0~1）；起播从 0 开始由 AngelBgm 逐刻写入 */
    private float fade;
    private boolean stopped;

    public AngelBgmInstance(float volume) {
        super(AngelSounds.bgm().m_11660_(), SoundSource.RECORDS, volume, 1.0F,
                SoundInstance.m_235150_(), true, 0, SoundInstance.Attenuation.NONE,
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

    @Override
    public float m_7769_() {
        return this.bgmVolume * this.fade;
    }

    @Override
    public boolean m_7784_() {
        return true;
    }

    @Override
    public void m_7788_() {
        // 源声音循环由 SoundEngine 负责，这里不需要逐刻做事
    }

    @Override
    public boolean m_7801_() {
        return this.stopped;
    }
}
