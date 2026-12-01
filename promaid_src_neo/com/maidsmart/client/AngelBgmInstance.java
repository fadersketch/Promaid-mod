package com.maidsmart.client;

import com.maidsmart.angel.AngelSounds;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.sounds.SoundSource;

/**
 * 枪弹天使第 4 段 BGM 的一条声音实例（NeoForge 1.21.1）。
 *
 * <p>R1500：改走 RECORDS 声道，基准音量在构造时定死。
 * <p>R1511：按距离淡入淡出——引擎对可 tick 的声音每刻重读 {@link #getVolume()}
 * 并推给声道（与「大运」BGM 同一条机制），所以这里只需把「距离系数 × 开播淡入」
 * 乘进返回值，远走时静音但**不停播**，走回来接着响。
 */
public final class AngelBgmInstance extends SimpleSoundInstance implements TickableSoundInstance {

    private final float bgmVolume;
    /** R1511：距离淡出 × 开播淡入（0~1）；起播从 0 开始由 AngelBgm 逐刻写入 */
    private float fade;
    private boolean stopped;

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
        // 循环由 SoundEngine 负责，这里不需要逐刻做事
    }

    @Override
    public boolean isStopped() {
        return this.stopped;
    }
}
