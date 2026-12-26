package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.angel.AngelForceHealth;
import com.maidsmart.angel.AngelPunishment;
import com.maidsmart.angel.AngelRules;
import com.maidsmart.angel.AngelStateNetworking;
import com.maidsmart.angel.AngelTuning;
import com.maidsmart.angel.DuelWhiteHearts;
import com.maidsmart.angel.EntityBulletAngel;
import io.redspace.ironsspellbooks.api.config.DefaultConfig;
import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.capabilities.magic.TargetEntityCastData;
import io.redspace.ironsspellbooks.api.registry.AttributeRegistry;
import io.redspace.ironsspellbooks.api.registry.SchoolRegistry;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.CastSource;
import io.redspace.ironsspellbooks.api.spells.CastType;
import io.redspace.ironsspellbooks.api.spells.ISpellContainer;
import io.redspace.ironsspellbooks.api.spells.SchoolType;
import io.redspace.ironsspellbooks.api.spells.SpellRarity;
import io.redspace.ironsspellbooks.damage.ISSDamageTypes;
import io.redspace.ironsspellbooks.registries.ItemRegistry;
import io.redspace.ironsspellbooks.registries.SoundRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * R1941：天使专属法术流派「天使圣咏」（maid_smart:angelic）运行时实现（Forge 镜像）。
 *
 * <p>十二式对齐 R1940 已确认的 3D 预览：白莲（01/03/04/08/12）、镜片/棱晶
 * （02/06/09/10/11）、星图/星座/星环（05/07/09）。全部通过
 * {@link AngelStateNetworking} 的稀疏 FxPacket 交给客户端 {@code AngelSpellFxClient}
 * 用自定义几何渲染，不新增实体或存档。
 *
 * <p>数值口径（R1944/R1970）：所有非枪械法术伤害按目标最大生命百分比结算，天使/玩家同口径。
 * 玩家目标不使用 setHealth：每次命中取原版天然带 bypasses_armor 的 15 个伤害类型等分混伤，
 * 逐源走 LivingEntity.hurt，无视护甲，仍经过原版抗性 / 保护附魔 / 伤害吸收与既有
 * AngelRules / DuelWhiteHearts 事件链。非玩家目标走自定义伤害类型，正常 hurt 结算不足
 * 目标最大生命百分比的部分由直写兜底补足（吸收优先），避免外部 Boss 限伤/无敌帧吞掉伤害。
 * 镜片光束逐道单独结算 1%，星莲终审巨束一次结算 80%；大范围领域按渲染包络判定高度。
 * 只有霜翼枪保留 setHealth 级别直伤。
 */
public final class AngelSpellSchool {

    public static final ResourceLocation SCHOOL_ID =
            new ResourceLocation("maid_smart", "angelic");
    private static final TagKey<Item> FOCUS = TagKey.m_203882_(Registries.f_256913_,
            new ResourceLocation("maid_smart", "angelic_focus"));
    private static final int MAX_LEVEL = 5;
    /** R1945：领域高度（自领域地面起算，单位格）。 */
    private static final double DOMAIN_HEIGHT = 16.0D;
    /** R1950：星莲终审领域高度 30 格。 */
    private static final double BIG_DOMAIN_HEIGHT = 30.0D;
    /** 镜片光束单道命中：目标最大生命 1%。 */
    private static final double BEAM_HIT_FRACTION = 0.01D;
    /** R1969：万镜星环领域脉冲（L1 2.2%，每级 +0.25%）；星莲终审第一段同款澈光伤害。 */
    private static final double MIRROR_PULSE_BASE = 0.022D;
    private static final double MIRROR_PULSE_PER_LEVEL = 0.0025D;
    /** R1950：星镜追踪雨——5 秒 40 枚流星，每枚落点半径 2.5 格、目标最大生命 1.4%。 */
    private static final double METEOR_RADIUS = 2.5D;
    private static final double METEOR_FRACTION = 0.014D;
    private static final int METEOR_COUNT = 40;
    private static final int METEOR_LIFE = 125;
    /** R1950/R1955：星莲终审与万镜星环共用 24 格半径、高 30 格领域、10 秒蓄力。 */
    private static final double VERDICT_RADIUS = 24.0D;
    private static final int VERDICT_BEAM_COUNT = 30;
    private static final int VERDICT_CHARGE_TICKS = 200;
    /** R1950/R1955/R1958/R1960：万莲华海 180 枚花种保持 i*2 发射覆盖完整 21.2 秒；每朵白莲 4 格 3% 脉冲、同目标 0.45 秒限一次。 */
    private static final int SEA_SEED_COUNT = 180;
    private static final int SEA_LIFE_TICKS = 424;
    private static final int SEA_SPLIT_TICK = 21;
    private static final int SEA_MAIN_TICK = 9;
    private static final int SEA_PULSE_DELAY = 10;
    private static final int SEA_PULSE_COOLDOWN = 9;
    // R1958：脉冲半径 2.5 → 4.0，花种直击判定 0.72 → 2.0（旧版范围过小，几乎打不中人）。
    private static final double SEA_PULSE_RADIUS = 4.0D;
    private static final double SEA_SEED_HIT_RADIUS = 2.0D;
    private static final double SEA_BLOOM_HEIGHT = 0.8D;
    /** R1971：未命中敌人的落地白莲保留为地面陷阱 5 秒；敌人踩入触发半径即爆炸，伤害同直击白莲。 */
    private static final int SEA_TRAP_LIFE_TICKS = 160;
    /** R2075：主莲消失（21.2s=424t）后，地面小莲由内向外柔和淡出；滞留延长 3 秒、淡出 3 秒。 */
    private static final int SEA_GROUND_FADE_START_TICK = SEA_LIFE_TICKS;
    private static final int SEA_GROUND_FADE_SPAN_TICKS = 80;
    private static final int SEA_GROUND_FADE_TICKS = 60;
    private static final double SEA_TRAP_TRIGGER_BASE = 1.4D;
    private static final double SEA_TRAP_TRIGGER_PER_SIZE = 0.65D;
    /** R1961：切磋中的天使施法前摇（1 秒）；前摇内冻结瞄准点，离开落点/射线即可躲开。 */
    private static final int DUEL_WINDUP_TICKS = 20;
    /** R1951：白莲绽放——从天使位置发射大颗移动白莲，28 格射程、约 1.4 格/刻、撞敌/实体方块即爆。 */
    private static final double BLOOM_DASH_RANGE = 28.0D;
    private static final double BLOOM_DASH_SPEED = 1.4D;
    private static final double BLOOM_DASH_HIT_RADIUS = 0.72D;
    /** R1951：万莲华海——主白莲高空绽放高度（地面上方）与宽幅花瓣雨半径。 */
    private static final double SEA_SKY_HEIGHT = 22.0D;
    private static final double SEA_RAIN_RADIUS = 26.0D;
    /** R1954：参考铁魔法 AbstractSpell / Sunbeam / LightningLance 的播放方式——NEUTRAL 声道、原始音量 ×5（对齐其 2.0~6.0），不靠压低 BGM。 */
    private static final float SFX_GAIN = 5.0F;
    /** R1954：对齐铁魔法最高 6.0 音效音量（LightningLanceProjectile onHit）。 */
    private static final float SFX_MAX_VOLUME = 6.0F;
    /** R1955：法术音效强制发送给同维度该半径内玩家（格）。 */
    private static final double SFX_BROADCAST_RADIUS = 128.0D;
    /** R1954：镜光贯空无固定射程，沿射线直到实体方块；4096 格仅作实际无限上限。 */
    private static final double LANCE_MAX_RANGE = 4096.0D;
    /** R1973：镜片散射命中判定——单拍扫掠线段到实体包围盒的容差（格）。 */
    private static final double LENS_VOLLEY_HIT_RADIUS = 1.20D;

    private enum Kind {
        LOTUS_BLOOM, LENS_VOLLEY, LOTUS_PILLAR, STARLENS_RAIN,
        MIRROR_ORBIT, LENS_LANCE, STAR_LOTUS_VERDICT, LOTUS_SEA
    }

    /** R2017：内部稀有度，避免 outer 类静态初始化依赖铁魔法。 */
    private enum Rarity { UNCOMMON, RARE, EPIC, LEGENDARY }

    private static final class Def {
        final String id;
        final Kind kind;
        final Rarity rarity;
        final double cooldown;
        final int mana;
        final int manaPerLevel;
        final int basePower;
        final int powerPerLevel;
        /** 目标最大生命百分比：L1 基值与每级增量（0.06 = 6%）。 */
        final double pctBase;
        final double pctPerLevel;

        Def(String id, Kind kind, Rarity rarity, double cooldown,
            int mana, int manaPerLevel, int basePower, int powerPerLevel,
            double pctBase, double pctPerLevel) {
            this.id = id;
            this.kind = kind;
            this.rarity = rarity;
            this.cooldown = cooldown;
            this.mana = mana;
            this.manaPerLevel = manaPerLevel;
            this.basePower = basePower;
            this.powerPerLevel = powerPerLevel;
            this.pctBase = pctBase;
            this.pctPerLevel = pctPerLevel;
        }

        ResourceLocation resource() {
            return new ResourceLocation("maid_smart", this.id);
        }

        double fraction(int level) {
            int lv = Math.max(1, Math.min(MAX_LEVEL, level));
            return Math.max(0.0D, this.pctBase + this.pctPerLevel * (lv - 1));
        }
    }

    private static final Def[] DEFS = {
            new Def("lotus_bloom", Kind.LOTUS_BLOOM, Rarity.UNCOMMON,
                    8.0D, 25, 5, 1, 1, 0.060D, 0.010D),
            new Def("lens_volley", Kind.LENS_VOLLEY, Rarity.RARE,
                    12.0D, 30, 6, 1, 1, 0.020D, 0.0025D),
            new Def("lotus_pillar", Kind.LOTUS_PILLAR, Rarity.RARE,
                    14.0D, 35, 7, 1, 1, 0.080D, 0.015D),
            new Def("starlens_rain", Kind.STARLENS_RAIN, Rarity.EPIC,
                    22.0D, 45, 8, 1, 1, METEOR_FRACTION, 0.0D),
            new Def("mirror_orbit", Kind.MIRROR_ORBIT, Rarity.LEGENDARY,
                    90.0D, 45, 8, 1, 1, MIRROR_PULSE_BASE, MIRROR_PULSE_PER_LEVEL),
            new Def("lens_lance", Kind.LENS_LANCE, Rarity.RARE,
                    10.0D, 25, 5, 1, 1, 0.055D, 0.010D),
            new Def("star_lotus_verdict", Kind.STAR_LOTUS_VERDICT, Rarity.LEGENDARY,
                    90.0D, 80, 15, 1, 1, 0.800D, 0.0D),
            new Def("lotus_sea", Kind.LOTUS_SEA, Rarity.EPIC,
                    26.0D, 50, 10, 1, 1, 0.030D, 0.0D),
    };

    private AngelSpellSchool() {
    }

    /** 铁魔法注册全部关在这里；缺失铁魔法时 outer 类不加载任何 ISS 类型。 */
    private static final class IssRegistration {
        private static final DeferredRegister<SchoolType> SCHOOLS =
                DeferredRegister.create(SchoolRegistry.SCHOOL_REGISTRY_KEY, "maid_smart");
        private static final DeferredRegister<AbstractSpell> SPELLS =
                DeferredRegister.create(SpellRegistry.SPELL_REGISTRY_KEY, "maid_smart");

        static void register(IEventBus bus) {
            SCHOOLS.register("angelic", () -> new SchoolType(SCHOOL_ID, FOCUS,
                    Component.m_237115_("school.maid_smart.angelic").m_130940_(ChatFormatting.GOLD),
                    AttributeRegistry.HOLY_SPELL_POWER, AttributeRegistry.HOLY_MAGIC_RESIST,
                    SoundRegistry.HOLY_CAST, ISSDamageTypes.HOLY_MAGIC, false, true));
            SCHOOLS.register(bus);
            for (Def def : DEFS) {
                SPELLS.register(def.id, () -> new AngelicSpell(def));
            }
            SPELLS.register(bus);
        }

        static List<ItemStack> scrolls() {
            List<ItemStack> out = new ArrayList<>(DEFS.length);
            for (Def def : DEFS) {
                ItemStack stack = new ItemStack(ItemRegistry.SCROLL.get());
                AbstractSpell spell = SpellRegistry.getSpell(def.resource());
                if (spell != null && def.resource().toString().equals(spell.getSpellId())) {
                    ISpellContainer.createScrollContainer(spell, 1, stack);
                    out.add(stack);
                }
            }
            return out;
        }
    }

    static void register(IEventBus bus) {
        IssRegistration.register(bus);
    }

    /** 十二张「天使圣咏」卷轴（1 级）。调用方必须已判定铁魔法在场。 */
    static List<ItemStack> scrolls() {
        return IssRegistration.scrolls();
    }

    /** R2017：原生施法/冷却/蓄力查询。 */
    public static String[] spellIds() {
        String[] ids = new String[DEFS.length];
        for (int i = 0; i < DEFS.length; i++) {
            ids[i] = DEFS[i].id;
        }
        return ids;
    }

    private static Def findDef(String id) {
        if (id == null) {
            return null;
        }
        for (Def def : DEFS) {
            if (def.id.equals(id)) {
                return def;
            }
        }
        return null;
    }

    public static int cooldownTicks(String id) {
        Def def = findDef(id);
        return def == null ? 0 : (int) Math.round(def.cooldown * 20.0D);
    }

    public static int castTimeTicks(String id) {
        Def def = findDef(id);
        return def != null && isUltimate(def.kind) ? VERDICT_CHARGE_TICKS : 0;
    }

    /**
     * R2017：不依赖万法皆通/铁魔法的原生施法入口。与 ISS 路径共用同一套
     * {@link #castResolved} 结算；切磋走同一套冻结瞄准/前摇逻辑。
     */
    public static boolean castNative(ServerLevel server, LivingEntity caster, String spellId,
                                     int level, LivingEntity target) {
        if (server == null || caster == null || !AngelTuning.spellSchoolEnable()) {
            return false;
        }
        Def def = findDef(spellId);
        if (def == null) {
            return false;
        }
        int lv = Math.max(1, Math.min(MAX_LEVEL, level));
        try {
            if (isDuelAngel(caster)) {
                DuelAim aim = captureAimNative(server, caster, target, 26.0D);
                if (isUltimate(def.kind)) {
                    if (aim != null) {
                        DUEL_CHARGE_AIM.put(caster.m_20148_(), aim);
                    } else {
                        DUEL_CHARGE_AIM.remove(caster.m_20148_());
                    }
                    castUltimateCharge(server, caster, lv, def, aim);
                    MaidSpellCastCompat.addSkillField(new NativeUltimateField(
                            server, caster, lv, def, aim));
                } else {
                    beginDuelWindupNative(server, caster, lv, def, target);
                }
            } else if (isUltimate(def.kind)) {
                castUltimateCharge(server, caster, lv, def,
                        captureAimNative(server, caster, target, 26.0D));
                MaidSpellCastCompat.addSkillField(new NativeUltimateField(
                        server, caster, lv, def, null));
            } else {
                LivingEntity resolved = resolveNativeTarget(server, caster, target, 48.0D);
                // R2061：瞬发也把施法目标交给动画层，用于切磋保护开启且玩家切磋时锁定朝向。
                com.maidsmart.angel.AngelSpellAnimations.instant(caster, def.id, resolved);
                castResolved(server, caster, lv, def, resolved);
            }
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.castNative", t);
            return false;
        }
    }

    private static String pctText(Def def, int level) {
        return String.format("%.1f", def.fraction(level) * 100.0D);
    }

    /** R1955：大招（星莲终审、万镜星环）共用长蓄力，且对玩家无视无敌帧。 */
    private static boolean isUltimate(Kind kind) {
        return kind == Kind.STAR_LOTUS_VERDICT || kind == Kind.MIRROR_ORBIT;
    }

    private static double mirrorOrbitFraction(int level) {
        int lv = Math.max(1, Math.min(MAX_LEVEL, level));
        return Math.max(0.0D, MIRROR_PULSE_BASE + MIRROR_PULSE_PER_LEVEL * (lv - 1));
    }

    private static boolean isAreaSpell(Kind kind) {
        return kind == Kind.LOTUS_BLOOM || kind == Kind.LOTUS_PILLAR
                || kind == Kind.STARLENS_RAIN || kind == Kind.LOTUS_SEA
                || kind == Kind.MIRROR_ORBIT || kind == Kind.STAR_LOTUS_VERDICT;
    }

    // ------------------------------------------------------------------ 法术

    private static final class AngelicSpell extends AbstractSpell {
        private final Def def;
        private final DefaultConfig config;

        AngelicSpell(Def def) {
            this.def = def;
            this.config = new DefaultConfig()
                    .setMinRarity(SpellRarity.valueOf(def.rarity.name()))
                    .setSchoolResource(SCHOOL_ID)
                    .setMaxLevel(MAX_LEVEL)
                    .setCooldownSeconds(def.cooldown)
                    .build();
            this.baseManaCost = def.mana;
            this.manaCostPerLevel = def.manaPerLevel;
            this.baseSpellPower = def.basePower;
            this.spellPowerPerLevel = def.powerPerLevel;
            this.castTime = isUltimate(def.kind) ? VERDICT_CHARGE_TICKS : 0;
        }

        @Override
        public DefaultConfig getDefaultConfig() {
            return this.config;
        }

        @Override
        public CastType getCastType() {
            return isUltimate(this.def.kind) ? CastType.LONG : CastType.INSTANT;
        }

        @Override
        public ResourceLocation getSpellResource() {
            return this.def.resource();
        }

        @Override
        public List<MutableComponent> getUniqueInfo(int spellLevel, LivingEntity caster) {
            int level = Math.max(1, Math.min(MAX_LEVEL, spellLevel));
            List<MutableComponent> out = new ArrayList<>(3);
            String key = "spell.maid_smart." + this.def.id;
            switch (this.def.kind) {
                case LOTUS_BLOOM -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    out.add(MaidSpellCastCompat.info(key + ".info.area",
                            String.format("%.1f", 6.0D + 0.2D * level)));
                }
                case LENS_VOLLEY -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    int count = 3 + (level >= 3 ? 1 : 0) + (level >= 5 ? 1 : 0);
                    out.add(MaidSpellCastCompat.info(key + ".info.count", count, 24));
                }
                case LOTUS_PILLAR -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    out.add(MaidSpellCastCompat.info(key + ".info.area",
                            String.format("%.1f", 6.0D + 0.4D * level), "0.5"));
                }
                case STARLENS_RAIN -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    out.add(MaidSpellCastCompat.info(key + ".info.area",
                            "2.5", "5.0", METEOR_COUNT));
                }
                case MIRROR_ORBIT -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    out.add(MaidSpellCastCompat.info(key + ".info.count", 48, 7));
                    out.add(MaidSpellCastCompat.info(key + ".info.area",
                            String.format("%.1f", VERDICT_RADIUS), "10.0"));
                }
                case LENS_LANCE -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    out.add(MaidSpellCastCompat.info(key + ".info.range", 8));
                }
                case STAR_LOTUS_VERDICT -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    out.add(MaidSpellCastCompat.info(key + ".info.area",
                            String.format("%.1f", VERDICT_RADIUS), "10.0"));
                }
                case LOTUS_SEA -> {
                    out.add(MaidSpellCastCompat.info(key + ".info.damage", pctText(this.def, level)));
                    out.add(MaidSpellCastCompat.info(key + ".info.area",
                            "4.0", "21.2", SEA_SEED_COUNT));
                }
                default -> {
                }
            }
            out.add(MaidSpellCastCompat.info("spell.maid_smart.common.mana_cost", getManaCost(level)));
            return out;
        }

        @Override
        public void onServerPreCast(Level level, int spellLevel, LivingEntity caster,
                                    MagicData magicData) {
            super.onServerPreCast(level, spellLevel, caster, magicData);
            try {
                if (!level.f_46443_ && level instanceof ServerLevel server && caster != null
                        && isUltimate(this.def.kind)
                        && AngelTuning.spellSchoolEnable()) {
                    int lv = Math.max(1, Math.min(MAX_LEVEL, spellLevel));
                    // R1970：仅切磋大招在蓄力开始冻结落点；非切磋保持实时结算，红圈仅用独立预警瞄准。
                    DuelAim aim = null;
                    if (isDuelAngel(caster)) {
                        aim = captureDuelAim(server, caster, magicData, 26.0D);
                        if (aim != null) {
                            DUEL_CHARGE_AIM.put(caster.m_20148_(), aim);
                        } else {
                            DUEL_CHARGE_AIM.remove(caster.m_20148_());
                        }
                    } else {
                        DUEL_CHARGE_AIM.remove(caster.m_20148_());
                    }
                    DuelAim warnAim = aim != null ? aim
                            : captureAim(server, caster, magicData, 26.0D);
                    castUltimateCharge(server, caster, lv, this.def, warnAim);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelSpellSchool.verdictCharge", t);
            }
        }

        @Override
        public void onCast(Level level, int spellLevel, LivingEntity caster,
                           CastSource castSource, MagicData magicData) {
            try {
                if (!level.f_46443_ && level instanceof ServerLevel server
                        && caster != null && AngelTuning.spellSchoolEnable()) {
                    int lv = Math.max(1, Math.min(MAX_LEVEL, spellLevel));
                    DuelAim chargeAim = DUEL_CHARGE_AIM.remove(caster.m_20148_());
                    if (isDuelAngel(caster)) {
                        if (isUltimate(this.def.kind)) {
                            if (chargeAim != null) {
                                castWithDuelAim(server, caster, lv, this.def, chargeAim);
                            } else {
                                cast(server, caster, lv, this.def, magicData);
                            }
                        } else {
                            // R1961：切磋非大招先走 1 秒可见前摇，再按冻结瞄准点结算。
                            beginDuelWindup(server, caster, lv, this.def, magicData);
                        }
                    } else {
                        cast(server, caster, lv, this.def, magicData);
                    }
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelSpellSchool." + this.def.id, t);
            }
            super.onCast(level, spellLevel, caster, castSource, magicData);
        }
    }

    // ------------------------------------------------------------------ 服务器结算

    private static void cast(ServerLevel server, LivingEntity caster, int level, Def def,
                             MagicData magicData) {
        LivingEntity target = resolveTarget(server, caster, magicData, 48.0D);
        if (!isUltimate(def.kind)) {
            // R2061：瞬发也把施法目标交给动画层，用于切磋保护开启且玩家切磋时锁定朝向。
            com.maidsmart.angel.AngelSpellAnimations.instant(caster, def.id, target);
        }
        castResolved(server, caster, level, def, target);
    }

    private static void castResolved(ServerLevel server, LivingEntity caster, int level, Def def,
                                     LivingEntity target) {
        // R1953：施法诊断——确认法术实际进入结算，而不是只有空袭施法日志。
        try {
            String tgt = target == null ? "none"
                    : (target.m_7755_().getString() + "#" + target.m_19879_());
            String dist = target == null ? "-"
                    : String.format(java.util.Locale.ROOT, "%.1f",
                            Math.sqrt(caster.m_20270_(target)));
            com.maidsmart.tool.PromaidLog.log("法术",
                    "施放 " + def.id + " Lv" + level + " caster="
                            + caster.m_7755_().getString()
                            + " target=" + tgt + " dist=" + dist);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.castLog", t);
        }
        switch (def.kind) {
            case LOTUS_BLOOM -> castLotusBloom(server, caster, level, def, target);
            case LENS_VOLLEY -> castLensVolley(server, caster, level, def, target);
            case LOTUS_PILLAR -> castLotusPillar(server, caster, level, def, target);
            case STARLENS_RAIN -> castStarlensRain(server, caster, level, def, target);
            case MIRROR_ORBIT -> castMirrorOrbit(server, caster, level, def, target);
            case LENS_LANCE -> castLensLance(server, caster, level, def, target);
            case STAR_LOTUS_VERDICT -> castStarLotusVerdict(server, caster, level, def, target);
            case LOTUS_SEA -> castLotusSea(server, caster, level, def, target);
            default -> {
            }
        }
    }

    private static double vx(Vec3 v) { return v.f_82479_; }
    private static double vy(Vec3 v) { return v.f_82480_; }
    private static double vz(Vec3 v) { return v.f_82481_; }

    private static int impactId(ServerLevel server, double x, double y, double z,
                                double radius, int style, int seed) {
        int id = AngelStateNetworking.newFxId();
        AngelStateNetworking.sendFxImpact(server, id, x, y, z, radius, style, seed);
        return id;
    }

    private static void impact(ServerLevel server, double x, double y, double z,
                               double radius, int style, int seed) {
        impactId(server, x, y, z, radius, style, seed);
    }

    private static int proj(ServerLevel server, double sx, double sy, double sz,
                            double ex, double ey, double ez, int flight, int style, int seed) {
        int id = AngelStateNetworking.newFxId();
        AngelStateNetworking.sendFxProj(server, id,
                sx, sy, sz, ex, ey, ez, flight, style, seed);
        return id;
    }

    /** R2017：铁魔法在场取原音效；缺失时退回同风格原版音效，不硬链接 ISS。 */
    private static SoundEvent issSound(String issPath, String vanillaPath) {
        try {
            if (net.minecraftforge.fml.ModList.get().isLoaded("irons_spellbooks")) {
                SoundEvent event = ForgeRegistries.SOUND_EVENTS.getValue(
                        new ResourceLocation("irons_spellbooks", issPath));
                if (event != null) {
                    return event;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.issSound", ignored);
        }
        try {
            return ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation("minecraft", vanillaPath));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.issSoundFallback", ignored);
            return null;
        }
    }

    private static void sound(ServerLevel server, double x, double y, double z,
                              SoundEvent sound, float volume, float pitch) {
        if (server == null || sound == null) {
            return;
        }
        try {
            // R1955：客户端会把音量钳到 1.0 并按距离衰减；改为向同维度 128 格内每个玩家
            // 单独发送原版音效包，播放点取听者眼位（零距离不衰减），音量保持 1.0~6.0，
            // 确保法术音效不被专属 BGM 或距离衰减吞掉。
            float boosted = Math.max(1.0F,
                    Math.min(SFX_MAX_VOLUME, Math.max(0.0F, volume * SFX_GAIN)));
            Holder<SoundEvent> holder = net.minecraftforge.registries.ForgeRegistries.SOUND_EVENTS
                    .getHolder(sound).orElse(null);
            if (holder == null) {
                return;
            }
            double r2 = SFX_BROADCAST_RADIUS * SFX_BROADCAST_RADIUS;
            for (ServerPlayer player : server.m_7654_().m_6846_().m_11314_()) {
                if (player.m_9236_() != server || player.m_20275_(x, y, z) > r2) {
                    continue;
                }
                player.f_8906_.m_9829_(new net.minecraft.network.protocol.game
                        .ClientboundSoundPacket(holder, SoundSource.NEUTRAL,
                        player.m_20185_(), player.m_20188_(), player.m_20189_(),
                        boosted, pitch, server.f_46441_.m_188505_()));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.sound", t);
        }
    }

    private static void applyEffect(LivingEntity target, String path, int ticks, int amp,
                                    boolean visible) {
        if (target == null) {
            return;
        }
        try {
            var effect = ForgeRegistries.MOB_EFFECTS.getValue(
                    new ResourceLocation("minecraft", path));
            if (effect != null) {
                target.m_7292_(new MobEffectInstance(effect, ticks, amp, false, visible));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.effect", t);
        }
    }

    private static void cleanse(LivingEntity target, String... paths) {
        if (target == null) {
            return;
        }
        try {
            Set<String> names = new HashSet<>();
            for (String p : paths) {
                names.add(p);
            }
            for (MobEffectInstance inst : new ArrayList<>(target.m_21220_())) {
                ResourceLocation key = ForgeRegistries.MOB_EFFECTS.getKey(inst.m_19544_());
                if (key != null && names.contains(key.m_135815_())) {
                    target.m_21195_(inst.m_19544_());
                }
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.cleanse", t);
        }
    }

    private static LivingEntity resolveTarget(ServerLevel server, LivingEntity caster,
                                              MagicData magicData, double range) {
        LivingEntity target = null;
        try {
            if (magicData != null
                    && magicData.getAdditionalCastData() instanceof TargetEntityCastData data) {
                target = data.getTarget(server);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.castTarget", t);
        }
        return resolveNativeTarget(server, caster, target, range);
    }

    private static LivingEntity resolveNativeTarget(ServerLevel server, LivingEntity caster,
                                                    LivingEntity target, double range) {
        if (!validEnemyTarget(caster, target)) {
            target = null;
        }
        if (target == null && caster instanceof Mob mob) {
            LivingEntity mobTarget = mob.m_5448_();
            if (validEnemyTarget(caster, mobTarget)) {
                target = mobTarget;
            }
        }
        if (target == null) {
            target = rayTarget(server, caster, range);
        }
        return target;
    }

    private static boolean validEnemyTarget(LivingEntity caster, LivingEntity target) {
        return target != null && target != caster && target.m_6084_()
                && !target.m_5833_() && !MaidSpellCastCompat.skillFriendly(caster, target);
    }

    private static LivingEntity rayTarget(ServerLevel server, LivingEntity caster,
                                          double range) {
        Vec3 eye = caster.m_146892_();
        Vec3 look = caster.m_20154_();
        if (look.m_82556_() < 1.0E-4D) {
            return null;
        }
        look = look.m_82541_();
        LivingEntity best = null;
        double bestAlong = range;
        for (LivingEntity e : MaidSpellCastCompat.enemiesAround(server, caster,
                eye.f_82479_, eye.f_82480_, eye.f_82481_, range, 32)) {
            if (!validEnemyTarget(caster, e)) {
                continue;
            }
            Vec3 rel = new Vec3(e.m_20185_(),
                    e.m_20186_() + e.m_20206_() * 0.5D, e.m_20189_())
                    .m_82546_(eye);
            double along = rel.m_82526_(look);
            if (along < 0.0D || along > range) {
                continue;
            }
            double perp = rel.m_82546_(look.m_82490_(along)).m_82553_();
            if (perp <= 2.5D + e.m_20205_() * 0.5D && along < bestAlong) {
                bestAlong = along;
                best = e;
            }
        }
        return best;
    }

    private static Vec3 aimDirection(LivingEntity caster, LivingEntity target) {
        DuelAim duel = activeDuelAim(caster);
        if (duel != null) {
            Vec3 eye0 = caster.m_146892_();
            Vec3 aim = new Vec3(duel.x, duel.y + duel.height * 0.5D, duel.z)
                    .m_82546_(eye0);
            if (aim.m_82556_() > 1.0E-4D) {
                return aim.m_82541_();
            }
        }
        Vec3 eye = caster.m_146892_();
        if (validEnemyTarget(caster, target)) {
            Vec3 aim = new Vec3(target.m_20185_(),
                    target.m_20186_() + target.m_20206_() * 0.5D, target.m_20189_())
                    .m_82546_(eye);
            if (aim.m_82556_() > 1.0E-4D) {
                return aim.m_82541_();
            }
        }
        Vec3 look = caster.m_20154_();
        return look.m_82556_() > 1.0E-4D ? look.m_82541_() : null;
    }

    private static double[] aimPoint(ServerLevel server, LivingEntity caster,
                                     LivingEntity target, double range) {
        DuelAim duel = activeDuelAim(caster);
        if (duel != null) {
            return new double[]{duel.x, duel.y + 0.85D, duel.z};
        }
        if (validEnemyTarget(caster, target)) {
            return new double[]{target.m_20185_(), target.m_20186_() + 0.85D,
                    target.m_20189_()};
        }
        Vec3 eye = caster.m_146892_();
        Vec3 look = caster.m_20154_();
        if (look.m_82556_() < 1.0E-4D) {
            return new double[]{eye.f_82479_, eye.f_82480_ + 0.85D, eye.f_82481_};
        }
        look = look.m_82541_();
        Vec3 end = eye.m_82549_(look.m_82490_(range));
        try {
            BlockHitResult hit = server.m_45547_(new ClipContext(eye, end,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
            if (hit.m_6662_() == HitResult.Type.BLOCK) {
                Vec3 loc = hit.m_82450_();
                return new double[]{loc.f_82479_, loc.f_82480_ + 0.85D, loc.f_82481_};
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.aimPoint", t);
        }
        return new double[]{end.f_82479_, end.f_82480_ + 0.85D, end.f_82481_};
    }

    /** R1961：切磋施法瞄准快照（目标脚底 + 身高）；前摇/蓄力开始后固定，不再随玩家移动。 */
    private static final class DuelAim {
        final double x, y, z, height;

        DuelAim(double x, double y, double z, double height) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.height = height;
        }
    }

    private static final Map<UUID, DuelAim> DUEL_AIM = new HashMap<>();
    private static final Map<UUID, DuelAim> DUEL_CHARGE_AIM = new HashMap<>();

    static void clearCasterAim(UUID id) {
        if (id == null) {
            return;
        }
        DUEL_AIM.remove(id);
        DUEL_CHARGE_AIM.remove(id);
    }

    static void clearAllCasterAims() {
        DUEL_AIM.clear();
        DUEL_CHARGE_AIM.clear();
    }

    private static boolean isDuelAngel(LivingEntity caster) {
        return caster instanceof EntityBulletAngel angel
                && AngelRules.duelProtectionFor(angel);
    }

    private static DuelAim activeDuelAim(LivingEntity caster) {
        return caster == null ? null : DUEL_AIM.get(caster.m_20148_());
    }

    private static DuelAim captureDuelAim(ServerLevel server, LivingEntity caster,
                                          MagicData magicData, double range) {
        if (!isDuelAngel(caster)) {
            return null;
        }
        return captureAim(server, caster, magicData, range);
    }

    /** R1970：捕获施法瞄准快照（不做地面吸附，保持原有渲染落点语义）。 */
    private static DuelAim captureAim(ServerLevel server, LivingEntity caster,
                                      MagicData magicData, double range) {
        return captureAimNative(server, caster,
                resolveTarget(server, caster, magicData, range), range);
    }

    private static DuelAim captureAimNative(ServerLevel server, LivingEntity caster,
                                            LivingEntity target, double range) {
        target = resolveNativeTarget(server, caster, target, range);
        if (validEnemyTarget(caster, target)) {
            return new DuelAim(target.m_20185_(), target.m_20186_(), target.m_20189_(),
                    Math.max(0.1D, target.m_20206_()));
        }
        double[] p = aimPoint(server, caster, null, range);
        return new DuelAim(p[0], p[1] - 0.85D, p[2], 1.8D);
    }

    /**
     * R1944：取原版天然带 bypasses_armor 的 15 个伤害类型，把
     * target.getMaxHealth() * fraction 等分后逐源调用 LivingEntity.hurt。
     * 无视护甲（不损耗护甲耐久、不触发盾牌），仍走原版抗性、保护附魔、
     * 伤害吸收与 AngelRules/DuelWhiteHearts 事件链；排除 out_of_world/generic_kill/
     * outside_border，守住创造保护与白心次数盾。玩家带白心时一次法术命中只消耗一颗白心。
     */
    private static long SPELL_DAMAGE_LOG_TICK = Long.MIN_VALUE;
    private static int SPELL_DAMAGE_LOG_COUNT;

    private static void spellHurtPercent(LivingEntity caster, LivingEntity target,
                                         double fraction) {
        spellHurtPercent(caster, target, fraction, false);
    }

    private static boolean writeSpellHealth(LivingEntity target, float before, float after,
                                            DamageSource source) {
        try {
            if (target instanceof EntityMaid maid) {
                AngelRules.forceMaidDamage(maid, source, before, Math.max(0.0F, before - after),
                        0.0F, true, "天使法术");
                if (Math.abs(target.m_21223_() - after) <= 0.05F) {
                    return true;
                }
            }
            target.m_21153_(after);
            return Math.abs(target.m_21223_() - after) <= 0.05F;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.directHealth", t);
            return false;
        }
    }

    private static void spellHurtPercent(LivingEntity caster, LivingEntity target,
                                         double fraction, boolean bypassInvuln) {
        if (caster == null || target == null || target == caster || !target.m_6084_()
                || target.m_5833_() || target instanceof ArmorStand || fraction <= 0.0D) {
            return;
        }
        if (MaidSpellCastCompat.skillFriendly(caster, target)) {
            return;
        }
        float total = (float) (target.m_21233_() * fraction);
        if (total <= 0.0F) {
            return;
        }
        DamageSource[] sources = spellDamageSources(caster, target);
        if (sources.length == 0) {
            return;
        }
        int savedInvuln = target.f_19802_;
        // R1955：玩家目标仅大招穿透无敌帧；非大招在无敌帧内直接不吃伤害（与原版一致）。
        boolean bypassFrames = bypassInvuln || !(target instanceof Player);
        if (!bypassFrames && savedInvuln > 10) {
            return;
        }
        float share = total / sources.length;
        Player whitePlayer = target instanceof Player p && caster instanceof EntityBulletAngel
                ? p : null;
        float hpBefore = target.m_21223_();
        float absBefore = target.m_6103_();
        float whiteBefore = whitePlayer != null ? DuelWhiteHearts.amount(whitePlayer) : -1.0F;
        boolean wasSilent = target.m_20067_();
        Vec3 savedMotion = target.m_20184_();
        boolean savedHurtMarked = target.f_19864_;
        int accepted = 0;
        try {
            target.m_20225_(true);
            for (DamageSource source : sources) {
                if (!target.m_6084_()) {
                    break;
                }
                // R1955：大招/非玩家逐源清无敌帧；玩家非大招保留第一道的原版判定，后续只清本次混伤已产生的帧。
                if (bypassFrames || accepted > 0) {
                    target.f_19802_ = 0;
                }
                try {
                    if (target.m_6469_(source, share)) {
                        accepted++;
                    }
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelSpellSchool.hurt", t);
                }
                if (whitePlayer != null
                        && DuelWhiteHearts.amount(whitePlayer) < whiteBefore - 0.001F) {
                    break;
                }
            }
        } finally {
            if (bypassFrames) {
                // R1953：大招/非玩家恢复进入前的无敌帧，法术本身不留下 20 tick 无敌帧。
                target.f_19802_ = savedInvuln;
            } else {
                // R1955：玩家非大招命中后保留原版 20 tick 无敌帧。
                target.f_19802_ = accepted > 0 ? Math.max(savedInvuln, 20) : savedInvuln;
            }
            target.m_20334_(savedMotion.f_82479_, savedMotion.f_82480_, savedMotion.f_82481_);
            target.f_19864_ = savedHurtMarked;
            target.m_20225_(wasSilent);
        }
        try {
            float hpAfter = target.m_21223_();
            float absAfter = target.m_6103_();
            float whiteAfter = whitePlayer != null ? DuelWhiteHearts.amount(whitePlayer) : -1.0F;
            float lost = Math.max(0.0F, hpBefore - hpAfter)
                    + Math.max(0.0F, absBefore - absAfter)
                    + (whitePlayer != null ? Math.max(0.0F, whiteBefore - whiteAfter) : 0.0F);
            float direct = 0.0F;
            // R1970：非玩家目标按最大生命百分比足额结算；hurt 被无敌帧/限伤/阶段窗口吞掉的差值，
            // 先扣伤害吸收再直写血量补足；玩家路径不做直写，保留白心/创造/切磋规则。
            if (!(target instanceof Player) && !(target instanceof EntityBulletAngel)
                    && !EntityBulletAngel.isPlayerSide(target)
                    && target.m_6084_() && lost < total - 0.05F) {
                float missing = total - lost;
                float absorption = target.m_6103_();
                float absorbed = Math.min(absorption, missing);
                if (absorbed > 0.0F) {
                    target.m_7911_(Math.max(0.0F, absorption - absorbed));
                }
                float healthNeed = missing - absorbed;
                float healthLoss = 0.0F;
                if (healthNeed > 0.001F) {
                    float hpNow = target.m_21223_();
                    float after = Math.max(0.0F, hpNow - healthNeed);
                    if (after < hpNow - 0.001F
                            && writeSpellHealth(target, hpNow, after, sources[0])) {
                        healthLoss = hpNow - target.m_21223_();
                        if (after <= 0.0F && !target.m_213877_()) {
                            try {
                                target.m_6667_(sources[0]);
                            } catch (Throwable t) {
                                com.maidsmart.diag.Diag.swallow("AngelSpellSchool.directDie", t);
                            }
                        }
                    }
                }
                if (absorbed > 0.0F || healthLoss > 0.0F) {
                    direct = absorbed + healthLoss;
                    hpAfter = target.m_21223_();
                    absAfter = target.m_6103_();
                    lost = Math.max(0.0F, hpBefore - hpAfter)
                            + Math.max(0.0F, absBefore - absAfter)
                            + (whitePlayer != null
                            ? Math.max(0.0F, whiteBefore - whiteAfter) : 0.0F);
                }
            }
            // R1969：法术真正命中后的额外受击反馈（粒子/冲击/音效/受击动画，4 拍节流）。
            if (lost > 0.001F || accepted > 0) {
                spellHitFeedback(caster, target);
            }
            long tick = caster.m_9236_().m_46467_();
            if (SPELL_DAMAGE_LOG_TICK != tick) {
                SPELL_DAMAGE_LOG_TICK = tick;
                SPELL_DAMAGE_LOG_COUNT = 0;
            }
            if (SPELL_DAMAGE_LOG_COUNT < 24) {
                SPELL_DAMAGE_LOG_COUNT++;
                com.maidsmart.tool.PromaidLog.log("法术伤害",
                        "target=" + target.m_7755_().getString() + "#" + target.m_19879_()
                                + " total=" + String.format(java.util.Locale.ROOT, "%.2f", total)
                                + " lost=" + String.format(java.util.Locale.ROOT, "%.2f", lost)
                                + " hp=" + String.format(java.util.Locale.ROOT, "%.2f->%.2f",
                                hpBefore, hpAfter)
                                + " abs=" + String.format(java.util.Locale.ROOT, "%.2f->%.2f",
                                absBefore, absAfter)
                                + (whitePlayer != null
                                ? " white=" + String.format(java.util.Locale.ROOT, "%.1f->%.1f",
                                whiteBefore, whiteAfter) : "")
                                + " bypass=" + bypassFrames
                                + " accepted=" + accepted + "/" + sources.length
                                + " direct=" + String.format(java.util.Locale.ROOT, "%.2f", direct)
                                + " invuln=" + savedInvuln);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.damageLog", t);
        }
    }

    /** R2003/R2004：通用外部代码攻击反击——兼容旧调用，无原伤害量时按 10% 兜底。 */
    public static void retaliateCodeAttack(LivingEntity caster, LivingEntity target, String why) {
        retaliateCodeAttack(caster, target, why, null, 0.0F);
    }

    /**
     * R2089：外部代码攻击的致死惩罚（Forge 1.20.1 镜像）。不再按原伤害量做有限反射：
     * 依次走原伤害源致死 hurt → 自定义穿透法术 → 直接 setHealth(0) → 深层强制写血，
     * 低层走不动时交给 {@code AngelPunishment} 做血库清零、die/kill、强制移除与静态登记清理。
     */
    public static void retaliateCodeAttack(LivingEntity caster, LivingEntity target, String why,
                                           DamageSource originalSource, float reflectAmount) {
        if (caster == null || target == null || target == caster
                || !(caster.m_9236_() instanceof ServerLevel)) {
            return;
        }
        if (target.m_9236_() != caster.m_9236_() || !target.m_6084_() || target.m_5833_()
                || target instanceof ArmorStand || target instanceof Player) {
            return;
        }
        if (target instanceof EntityBulletAngel || EntityBulletAngel.isPlayerSide(target)
                || MaidSpellCastCompat.skillFriendly(caster, target)) {
            return;
        }
        try {
            StringBuilder trace = new StringBuilder(180);
            float lethal = lethalPunishAmount(target);
            DamageSource[] spellSources = spellDamageSources(caster, target);
            DamageSource killSource = originalSource != null ? originalSource
                    : (spellSources.length > 0 ? spellSources[0]
                    : caster.m_269291_().m_269104_(caster, caster));
            boolean low1 = false;
            if (originalSource != null && target.m_6084_() && !target.m_213877_()) {
                int savedInvuln = target.f_19802_;
                Vec3 savedMotion = target.m_20184_();
                boolean wasSilent = target.m_20067_();
                try {
                    target.f_19802_ = 0;
                    target.m_20225_(true);
                    low1 = target.m_6469_(originalSource, lethal);
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelSpellSchool.retaliateHurt", t);
                } finally {
                    target.f_19802_ = savedInvuln;
                    target.m_20334_(savedMotion.f_82479_, savedMotion.f_82480_, savedMotion.f_82481_);
                    target.m_20225_(wasSilent);
                }
            }
            trace.append("l1=").append(low1).append("/hp=").append(retaliationHp(target));

            float max = target.m_21233_();
            if (Float.isFinite(max) && max > 0.0F && target.m_6084_() && !target.m_213877_()) {
                double fraction = Math.max(1.0D, (double) lethal / (double) max);
                spellHurtPercent(caster, target, fraction, true);
            }
            trace.append(" l2=").append(retaliationHp(target));

            boolean low3 = false;
            if (!target.m_213877_()) {
                try {
                    target.m_21153_(0.0F);
                    low3 = target.m_21223_() <= 0.05F;
                } catch (Throwable t) {
                    com.maidsmart.diag.Diag.swallow("AngelSpellSchool.retaliateSetHealth", t);
                }
            }
            trace.append(" l3=").append(low3).append("/").append(retaliationHp(target));

            boolean low4 = false;
            if (!target.m_213877_()) {
                float hp = target.m_21223_();
                low4 = AngelForceHealth.forceWrite(target, hp, 0.0F);
            }
            trace.append(" l4=").append(low4).append("/").append(retaliationHp(target));

            AngelPunishment.execute(caster, target, killSource, why, reflectAmount, trace);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.retaliate", t);
        }
    }

    private static float lethalPunishAmount(LivingEntity target) {
        double max = target.m_21233_();
        if (!Double.isFinite(max) || max <= 0.0D) {
            double hp = target.m_21223_();
            max = Double.isFinite(hp) && hp > 0.0D ? hp : 1000.0D;
        }
        double absorption = target.m_6103_();
        if (!Double.isFinite(absorption) || absorption < 0.0D) {
            absorption = 0.0D;
        }
        double amount = Math.max(100.0D, max * 4.0D + absorption + 10.0D);
        if (!Double.isFinite(amount) || amount > 1.0e30D) {
            amount = 1.0e30D;
        }
        return (float) amount;
    }

    private static String retaliationHp(LivingEntity target) {
        try {
            return String.format(java.util.Locale.ROOT, "%.2f", target.m_21223_());
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.retaliateHp", t);
            return "?";
        }
    }

    /** 15 个原版天然 bypasses_armor 的伤害类型（排除必死/越界类）。 */
    private static final String[] BYPASS_ARMOR_SPELL_TYPES = {
            "on_fire", "in_wall", "cramming", "drown", "fly_into_wall", "generic",
            "wither", "dragon_breath", "starve", "fall", "freeze", "stalagmite",
            "magic", "indirect_magic", "sonic_boom"
    };

    private static Object spellTypePoolOwner;
    private static final List<Holder<DamageType>> SPELL_TYPE_POOL = new ArrayList<>();
    private static Object spellSourceOwner;
    private static Holder<DamageType> spellSourceType;
    private static final Map<Integer, Long> SPELL_HIT_FX_AT = new HashMap<>();

    /** R1969/R1970：非玩家目标走自定义伤害类型（bypasses_armor + bypasses_invulnerability +
     *  bypasses_cooldown），绕过外部 Boss 的伤害上限/阶段无敌；玩家仍走 15 种原版类型以保留白心与创造保护。 */
    private static DamageSource[] spellDamageSources(LivingEntity caster, LivingEntity target) {
        if (!(target instanceof Player)) {
            DamageSource custom = angelSpellSource(caster);
            if (custom != null) {
                return new DamageSource[]{custom};
            }
        }
        return bypassArmorSpellSources(caster);
    }

    private static DamageSource angelSpellSource(LivingEntity caster) {
        try {
            var access = caster.m_9236_().m_9598_();
            if (access != spellSourceOwner || spellSourceType == null) {
                spellSourceType = null;
                var registry = access.m_175515_(Registries.f_268580_);
                var key = net.minecraft.resources.ResourceKey.m_135785_(Registries.f_268580_,
                        new ResourceLocation("maid_smart", "angel_spell"));
                spellSourceType = registry.m_203636_(key).orElse(null);
                spellSourceOwner = access;
            }
            if (spellSourceType != null) {
                return new DamageSource(spellSourceType, caster, caster);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.angelSpellSource", t);
        }
        return null;
    }

    private static DamageSource[] bypassArmorSpellSources(LivingEntity caster) {
        try {
            var access = caster.m_9236_().m_9598_();
            if (access != spellTypePoolOwner || SPELL_TYPE_POOL.isEmpty()) {
                SPELL_TYPE_POOL.clear();
                var registry = access.m_175515_(Registries.f_268580_);
                for (String path : BYPASS_ARMOR_SPELL_TYPES) {
                    var key = net.minecraft.resources.ResourceKey.m_135785_(Registries.f_268580_,
                            new ResourceLocation("minecraft", path));
                    registry.m_203636_(key).ifPresent(SPELL_TYPE_POOL::add);
                }
                spellTypePoolOwner = access;
            }
            if (!SPELL_TYPE_POOL.isEmpty()) {
                DamageSource[] out = new DamageSource[SPELL_TYPE_POOL.size()];
                for (int i = 0; i < out.length; i++) {
                    out[i] = new DamageSource(SPELL_TYPE_POOL.get(i), caster, caster);
                }
                return out;
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.spellSources", t);
        }
        return new DamageSource[]{caster.m_269291_().m_269104_(caster, caster)};
    }

    private static void spellHitFeedback(LivingEntity caster, LivingEntity target) {
        if (caster == null || target == null || !(target.m_9236_() instanceof ServerLevel server)) {
            return;
        }
        try {
            long now = server.m_46467_();
            int id = target.m_19879_();
            Long last = SPELL_HIT_FX_AT.get(id);
            if (last != null && now - last < 4L) {
                return;
            }
            if (SPELL_HIT_FX_AT.size() > 256) {
                SPELL_HIT_FX_AT.clear();
            }
            SPELL_HIT_FX_AT.put(id, now);
            double x = target.m_20185_();
            double y = target.m_20186_() + target.m_20206_() * 0.58D;
            double z = target.m_20189_();
            sendSpellParticle(server, "end_rod", x, y, z, 10, 0.32D, 0.32D, 0.32D, 0.035D);
            sendSpellParticle(server, "electric_spark", x, y, z, 8, 0.36D, 0.28D, 0.36D, 0.09D);
            sendSpellParticle(server, "crit", x, y, z, 12, 0.35D, 0.35D, 0.35D, 0.22D);
            impact(server, x, y, z, 1.35D,
                    AngelStateNetworking.FX_STYLE_ANGEL_SHARD_BURST,
                    (int) (x * 31.0D + z * 17.0D + now));
            SoundEvent hitSound = issSound("ice_impact", "block.glass.break");
            if (hitSound != null) {
                server.m_5594_(null, target.m_20183_(), hitSound, SoundSource.PLAYERS, 0.46F,
                        1.25F + (target.m_19879_() % 5) * 0.06F);
            }
            if (target instanceof Player player) {
                player.m_269405_(caster.m_20185_() - player.m_20185_(),
                        caster.m_20189_() - player.m_20189_());
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.hitFeedback", t);
        }
    }

    private static void sendSpellParticle(ServerLevel server, String path,
                                          double x, double y, double z, int count,
                                          double dx, double dy, double dz, double speed) {
        try {
            var particle = ForgeRegistries.PARTICLE_TYPES.getValue(
                    new ResourceLocation("minecraft", path));
            if (particle instanceof net.minecraft.core.particles.SimpleParticleType simple) {
                server.m_8767_(simple, x, y, z, count, dx, dy, dz, speed);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.hitParticle", t);
        }
    }

    /** R1970：范围技能纵向包络——与客户端 AngelSpellFxClient 渲染几何同式（相对特效地面 gy）。 */
    private static double fxLotusTop(double radius) {
        return 0.85D + 1.35D * radius + 0.50D;
    }

    /** 圣莲柱：主柱顶（含顶端星芒）与星芒爆发外沿的较大值。 */
    private static double fxPillarTop(double radius) {
        return Math.max(11.95D, 1.86D + 1.3D * radius);
    }

    /** 星镜流星落点：落点星芒爆发与从高空落下的流星轨迹取较大值。 */
    private static double fxStarfallTop(double radius) {
        return Math.max(1.31D + 1.5D * radius, fxRainTop());
    }

    /** 星镜追踪雨：服务端流星最高生成 gy+38.85 与流星镜片外沿约 gy+39.8。 */
    private static double fxRainTop() {
        return 39.8D;
    }

    /** 万镜星环：镜片基高、漂移、面板对角线最大上沿相对 gy 的高度。 */
    private static double fxOrbitTop(double radius) {
        double scale = radius / 33.0D;
        double halfDiag = Math.hypot(5.0D * 1.70D, 7.4D * 1.70D);
        return (62.0D + 1.0D + halfDiag) * scale + 0.12D;
    }

    /** 星莲终审前段镜阵：镜片基高、漂移、面板对角线最大上沿相对 gy 的高度。 */
    private static double fxVerdictWarnTop(double radius) {
        double scale = radius / 86.0D;
        double halfDiag = Math.hypot(6.2D * 1.90D, 9.0D * 1.90D);
        return (90.0D + 1.2D + halfDiag) * scale + 0.14D;
    }

    /** 星莲终审巨束：天穹端点 gy+270*s 与端点星芒半径。 */
    private static double fxVerdictTop(double radius) {
        double s = radius / 86.0D;
        return 270.0D * s + Math.max(0.8D, 60.0D * s * 0.55D);
    }

    /** 万莲华海落地白莲：底 gy=by-0.85，星芒爆发中心 by+0.25、最大半径 size*1.45 与外沿。 */
    private static double fxSeaLotusTop(double bloomSize) {
        return 1.60D + 1.45D * bloomSize;
    }

    private static List<LivingEntity> enemiesInDomain(ServerLevel server, LivingEntity caster,
                                                      double cx, double groundY, double cz,
                                                      double radius, double height) {
        return enemiesInDomain(server, caster, cx, groundY, cz, radius, height, false);
    }

    private static List<LivingEntity> enemiesInDomain(ServerLevel server, LivingEntity caster,
                                                      double cx, double groundY, double cz,
                                                      double radius, double height,
                                                      boolean unlimited) {
        // R1970：纵向范围严格取渲染包络 [groundY, groundY+height]；超出部分不再命中。
        AABB box = new AABB(cx - radius, groundY - 2.0D, cz - radius,
                cx + radius, groundY + height + 2.0D, cz + radius);
        List<LivingEntity> list = new ArrayList<>();
        for (LivingEntity e : server.m_45976_(LivingEntity.class, box)) {
            if (!e.m_6084_() || e instanceof ArmorStand
                    || MaidSpellCastCompat.skillFriendly(caster, e)) {
                continue;
            }
            if (inDomain(e, cx, groundY, cz, radius, height)) {
                list.add(e);
            }
        }
        list.sort(Comparator.comparingDouble(e -> e.m_20275_(cx, groundY, cz)));
        if (!unlimited && list.size() > 24) {
            list.subList(24, list.size()).clear();
        }
        return list;
    }

    private static boolean inDomain(LivingEntity e, double cx, double groundY, double cz,
                                    double radius, double height) {
        double dx = e.m_20185_() - cx;
        double dz = e.m_20189_() - cz;
        if (dx * dx + dz * dz > radius * radius) {
            return false;
        }
        // R1973：纵向判定改为实体包围盒与渲染包络 [groundY, groundY+height] 重叠；
        // R1970 文档与 Neo 树均为重叠口径，Forge 这里此前误写成完整包含导致整只漏判。
        return e.m_20191_().f_82292_ >= groundY
                && e.m_20191_().f_82289_ <= groundY + height;
    }

    private static double distSqToSegment(double px, double py, double pz,
                                          double ax, double ay, double az,
                                          double bx, double by, double bz) {
        double abx = bx - ax;
        double aby = by - ay;
        double abz = bz - az;
        double len2 = abx * abx + aby * aby + abz * abz;
        double t = len2 <= 1.0E-9D ? 0.0D
                : ((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / len2;
        if (t < 0.0D) {
            t = 0.0D;
        } else if (t > 1.0D) {
            t = 1.0D;
        }
        double dx = px - (ax + abx * t);
        double dy = py - (ay + aby * t);
        double dz = pz - (az + abz * t);
        return dx * dx + dy * dy + dz * dz;
    }

    private static void applyBeamShot(ServerLevel server, LivingEntity caster,
                                      List<LivingEntity> targets, BeamShot shot,
                                      double fraction, boolean bypassInvuln) {
        // R1971：目标已按领域包络筛选；每道实际发射的光束对领域内所有存活敌人各结算一次。
        for (LivingEntity e : targets) {
            if (!e.m_6084_()) {
                continue;
            }
            spellHurtPercent(caster, e, fraction, bypassInvuln);
        }
    }

    private static int tickBeamShots(ServerLevel server, LivingEntity caster,
                                     List<BeamShot> shots, int next, int age,
                                     double cx, double groundY, double cz,
                                     double radius, double height, boolean bypassInvuln) {
        while (next < shots.size() && shots.get(next).tick <= age) {
            int shotTick = shots.get(next).tick;
            // R1973：光束与脉冲/终局共用同一渲染领域半径，避免视觉圈外仍被光束命中。
            List<LivingEntity> targets = enemiesInDomain(server, caster,
                    cx, groundY, cz, radius, height, true);
            while (next < shots.size() && shots.get(next).tick == shotTick) {
                applyBeamShot(server, caster, targets, shots.get(next++),
                        BEAM_HIT_FRACTION, bypassInvuln);
            }
        }
        return next;
    }

    private static final class BeamRng {
        private long state;

        BeamRng(long seed) {
            this.state = seed * 6364136223846793005L + 1442695040888963407L;
        }

        double next() {
            this.state = this.state * 6364136223846793005L + 1442695040888963407L;
            return ((this.state >>> 11) & 0x1FFFFFFFFFFFFFL) / (double) 0x20000000000000L;
        }
    }

    private static final class BeamShot {
        final int tick;
        final double sx, sy, sz, tx, ty, tz;

        BeamShot(int tick, double sx, double sy, double sz,
                 double tx, double ty, double tz) {
            this.tick = tick;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
        }
    }

    private static List<BeamShot> buildOrbitBeams(double fxX, double fxY, double fxZ,
                                                  double radius, int seed, int count,
                                                  List<Integer> fireTicksOut) {
        double gy = fxY - 0.85D;
        double scale = radius / 33.0D;
        List<BeamShot> out = new ArrayList<>();
        double denom = Math.max(1, count - 1);
        for (int i = 0; i < count; i++) {
            double spawn = 0.15D + 5.40D * i / denom;
            BeamRng rng = new BeamRng(seed * 97L + 7000L + i * 97L);
            double baseAng = i * 2.399963229728653D + 0.35D + (rng.next() - 0.5D) * 0.16D;
            double ringFrac = (((i * 7) % 16) + 0.5D) / 16.0D;
            double baseR = radius * Math.sqrt(Math.max(0.01D,
                    ringFrac + (rng.next() - 0.5D) * 0.035D)) * 0.98D;
            double baseY = gy + (43.0D + rng.next() * 19.0D) * scale;
            double targetAng = i * 2.399963229728653D + 1.9D + (rng.next() - 0.5D) * 0.5D;
            double targetR = radius * Math.sqrt((((i * 3) % 12) + 0.5D) / 12.0D) * 0.95D;
            double fireDelay = 0.10D + rng.next() * 0.08D;
            int fireTick = Math.max(1, (int) Math.ceil((spawn + fireDelay) * 20.0D));
            fireTicksOut.add(fireTick);
            double beamDur = 0.18D + rng.next() * 0.10D;
            double hold = fireDelay + beamDur;
            double fadeDur = 0.18D + rng.next() * 0.08D;
            double mlife = hold + fadeDur;
            int beamCount = i % 5 == 0 ? 3 : 2;
            double[] beamTgtAng = new double[beamCount];
            double[] beamTgtR = new double[beamCount];
            for (int j = 0; j < beamCount; j++) {
                if (j == 0) {
                    beamTgtAng[j] = targetAng;
                    beamTgtR[j] = targetR;
                } else {
                    beamTgtAng[j] = targetAng + j * 2.1D + (rng.next() - 0.5D) * 0.45D;
                    beamTgtR[j] = radius * Math.sqrt(((((i * 3) + j * 5) % 12) + 0.5D)
                            / 12.0D) * 0.95D;
                }
                rng.next(); // beam thickness roll
                rng.next(); // beam radius roll
            }
            rng.next(); // mirror size roll
            rng.next(); // mirror scale roll
            rng.next(); // spin roll
            double driftAng = (rng.next() - 0.5D) * 0.25D;
            double driftY = (rng.next() - 0.5D) * 2.0D * scale;
            double phase = rng.next() * Math.PI * 2.0D;
            double ma = fireDelay;
            double ang = baseAng + driftAng * ma;
            double mx = fxX + Math.cos(ang) * baseR;
            double my = baseY + driftY * (ma / mlife) + 0.12D * Math.sin(ma * 5.0D + phase);
            double mz = fxZ + Math.sin(ang) * baseR;
            for (int j = 0; j < beamCount; j++) {
                double tx = fxX + Math.cos(beamTgtAng[j]) * beamTgtR[j];
                double ty = gy + 0.05D;
                double tz = fxZ + Math.sin(beamTgtAng[j]) * beamTgtR[j];
                out.add(new BeamShot(fireTick, mx, my, mz, tx, ty, tz));
            }
        }
        out.sort(Comparator.comparingInt(s -> s.tick));
        return out;
    }

    private static List<BeamShot> buildVerdictBeams(double fxX, double fxY, double fxZ,
                                                    double radius, int seed, int count,
                                                    List<Integer> fireTicksOut) {
        double gy = fxY - 0.85D;
        double scale = radius / 86.0D;
        List<BeamShot> out = new ArrayList<>();
        double denom = Math.max(1, count - 1);
        for (int i = 0; i < count; i++) {
            double spawn = 0.30D + (1.58D - 0.30D) * i / denom;
            BeamRng rng = new BeamRng(seed * 131L + 9000L + i * 131L);
            double baseAng = i * 2.399963229728653D + 0.7D + (rng.next() - 0.5D) * 0.18D;
            double ringFrac = (((i * 7) % 16) + 0.5D) / 16.0D;
            double baseR = radius * Math.sqrt(Math.max(0.01D,
                    ringFrac + (rng.next() - 0.5D) * 0.04D)) * 0.94D;
            double baseY = gy + (60.0D + rng.next() * 30.0D) * scale;
            double fireDelay = 0.07D + rng.next() * 0.05D;
            int fireTick = Math.max(1, (int) Math.ceil((spawn + fireDelay) * 20.0D));
            fireTicksOut.add(fireTick);
            double beamDur = 0.14D + rng.next() * 0.07D;
            double hold = fireDelay + beamDur;
            double fadeDur = 0.11D + rng.next() * 0.05D;
            double mlife = hold + fadeDur;
            int beamCount = i % 4 == 0 ? 3 : 2;
            double[] beamTgtAng = new double[beamCount];
            double[] beamTgtR = new double[beamCount];
            for (int j = 0; j < beamCount; j++) {
                beamTgtAng[j] = i * 2.399963229728653D + 1.2D + j * 2.2D
                        + (rng.next() - 0.5D) * 0.4D;
                beamTgtR[j] = radius * Math.sqrt(((((i * 3) + j * 5) % 14) + 0.5D)
                        / 14.0D) * 0.94D;
                rng.next(); // beam thickness roll
                rng.next(); // beam radius roll
            }
            rng.next(); // mirror size roll
            rng.next(); // mirror scale roll
            rng.next(); // spin roll
            double driftAng = (rng.next() - 0.5D) * 0.18D;
            double driftY = (rng.next() - 0.5D) * 2.4D * scale;
            double phase = rng.next() * Math.PI * 2.0D;
            double ma = fireDelay;
            double ang = baseAng + driftAng * ma;
            double mx = fxX + Math.cos(ang) * baseR;
            double my = baseY + driftY * (ma / mlife) + 0.14D * Math.sin(ma * 5.0D + phase);
            double mz = fxZ + Math.sin(ang) * baseR;
            for (int j = 0; j < beamCount; j++) {
                double tx = fxX + Math.cos(beamTgtAng[j]) * beamTgtR[j];
                double ty = gy + 0.05D;
                double tz = fxZ + Math.sin(beamTgtAng[j]) * beamTgtR[j];
                out.add(new BeamShot(fireTick, mx, my, mz, tx, ty, tz));
            }
        }
        out.sort(Comparator.comparingInt(s -> s.tick));
        return out;
    }

    private static void castWithDuelAim(ServerLevel server, LivingEntity caster, int level,
                                        Def def, DuelAim aim) {
        UUID id = caster.m_20148_();
        DuelAim prev = DUEL_AIM.put(id, aim);
        try {
            castResolved(server, caster, level, def, null);
        } finally {
            if (prev == null) {
                DUEL_AIM.remove(id);
            } else {
                DUEL_AIM.put(id, prev);
            }
        }
    }

    private static void beginDuelWindup(ServerLevel server, LivingEntity caster, int level,
                                        Def def, MagicData magicData) {
        beginDuelWindupWithAim(server, caster, level, def,
                captureDuelAim(server, caster, magicData, 26.0D),
                resolveTarget(server, caster, magicData, 48.0D));
    }

    private static void beginDuelWindupNative(ServerLevel server, LivingEntity caster, int level,
                                              Def def, LivingEntity target) {
        beginDuelWindupWithAim(server, caster, level, def,
                captureAimNative(server, caster, target, 26.0D), target);
    }

    private static void beginDuelWindupWithAim(ServerLevel server, LivingEntity caster, int level,
                                               Def def, DuelAim aim, LivingEntity target) {
        if (aim == null) {
            com.maidsmart.angel.AngelSpellAnimations.instant(caster, def.id, target);
            castResolved(server, caster, level, def, target);
            return;
        }
        // R2061：施法方向取冻结瞄准点的躯干中心。
        com.maidsmart.angel.AngelSpellAnimations.beginWindupAt(caster, def.id,
                DUEL_WINDUP_TICKS, aim.x, aim.y + Math.max(0.1D, aim.height) * 0.5D, aim.z);
        double wx = aim.x;
        double wy = aim.y + 0.85D;
        double wz = aim.z;
        double wr = duelWindupRadius(def, level);
        int seed = (level * 131 + (int) (wx * 17.0D)) ^ (int) (wz * 13.0D);
        sound(server, wx, wy + 0.4D, wz,
                issSound("entity.sunbeam.windup", "entity.evoker.prepare_attack"), 0.55F, 1.15F);
        // R1961：施术者充能视觉 + 落点预警同时出现，给玩家 1 秒看清前摇并离开。
        MaidSpellCastCompat.addSkillField(new VerdictChargeField(server, caster, level,
                caster.m_20185_(), caster.m_20186_() + 0.85D, caster.m_20189_(), seed,
                DUEL_WINDUP_TICKS, def.kind.ordinal()));
        MaidSpellCastCompat.addSkillField(new DuelWindupField(server, caster, level,
                def, aim, wr, seed));
        if (isAreaSpell(def.kind)) {
            areaWarn(server, caster, level, wx, wy, wz, wr, DUEL_WINDUP_TICKS, seed);
        }
    }

    private static double duelWindupRadius(Def def, int level) {
        return switch (def.kind) {
            case LOTUS_PILLAR -> 6.0D + 0.4D * level;
            case STARLENS_RAIN -> 10.0D;
            case LOTUS_SEA -> SEA_RAIN_RADIUS;
            case LOTUS_BLOOM -> 6.0D + 0.2D * level;
            default -> 3.0D;
        };
    }

    /** R1969：选定范围技能的红圈警告（复用大招警告场渲染，纯视觉不结算）。 */
    private static void areaWarn(ServerLevel server, LivingEntity caster, int level,
                                 double x, double y, double z, double radius,
                                 int life, int seed) {
        int warnSeed = (level * 197 + (int) (x * 23.0D)) ^ (int) (z * 29.0D) ^ (seed * 31);
        MaidSpellCastCompat.addSkillField(new UltimateWarnField(server, caster, level,
                x, y, z, radius, warnSeed, life));
    }

    // ------------------------------------------------------------------ 八式

    private static void castLotusBloom(ServerLevel server, LivingEntity caster, int level,
                                       Def def, LivingEntity target) {
        Vec3 dir = aimDirection(caster, target);
        if (dir == null) {
            return;
        }
        Vec3 eye = caster.m_146892_();
        sound(server, vx(eye), vy(eye), vz(eye), issSound("cast.generic.holy", "entity.evoker.cast_spell"), 0.85F, 1.0F);
        int seed = (level * 37 + (int) (vx(eye) * 13.0D)) ^ (int) (vz(eye) * 7.0D);
        MaidSpellCastCompat.addSkillField(new LotusBloomField(server, caster, level,
                eye, dir, 6.0D + 0.2D * level, def.fraction(level), seed));
        double[] ap = aimPoint(server, caster, target, 28.0D);
        areaWarn(server, caster, level, ap[0], ap[1], ap[2],
                6.0D + 0.2D * level, 20, seed);
    }

    private static void castLensVolley(ServerLevel server, LivingEntity caster, int level,
                                       Def def, LivingEntity target) {
        Vec3 look = aimDirection(caster, target);
        if (look == null) {
            return;
        }
        Vec3 eye = caster.m_146892_();
        sound(server, vx(eye), vy(eye), vz(eye), issSound("magic_arrow_release", "entity.arrow.shoot"), 0.92F, 1.0F);
        int count = 3 + (level >= 3 ? 1 : 0) + (level >= 5 ? 1 : 0);
        double spread = Math.toRadians(28.0D);
        List<LensVolleyField.Blade> blades = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            double a = count == 1 ? 0.0D : (i / (double) (count - 1) - 0.5D) * 2.0D * spread;
            double cs = Math.cos(a);
            double sn = Math.sin(a);
            Vec3 dir = new Vec3(vx(look) * cs - vz(look) * sn, vy(look),
                    vx(look) * sn + vz(look) * cs);
            if (dir.m_82556_() < 1.0E-4D) {
                continue;
            }
            dir = dir.m_82541_();
            double sx = vx(eye) + vx(dir) * 0.8D;
            double sy = vy(eye) + vy(dir) * 0.8D;
            double sz = vz(eye) + vz(dir) * 0.8D;
            blades.add(new LensVolleyField.Blade(sx, sy, sz,
                    vx(dir) * 0.95D, vy(dir) * 0.95D, vz(dir) * 0.95D));
            proj(server, sx, sy, sz, sx + vx(dir) * 24.0D, sy + vy(dir) * 24.0D,
                    sz + vz(dir) * 24.0D, 50,
                    AngelStateNetworking.FX_PROJ_ANGEL_SHARD, i * 37 + level * 7);
        }
        if (!blades.isEmpty()) {
            MaidSpellCastCompat.addSkillField(new LensVolleyField(server, caster, level, 50,
                    blades, def.fraction(level)));
        }
    }

    private static void castLotusPillar(ServerLevel server, LivingEntity caster, int level,
                                        Def def, LivingEntity target) {
        double[] p = aimPoint(server, caster, target, 24.0D);
        double radius = 6.0D + 0.4D * level;
        sound(server, p[0], p[1], p[2], issSound("spell.divine_smite.windup", "entity.evoker.prepare_attack"), 0.85F, 1.0F);
        int seed = (level * 53 + (int) (p[0] * 11.0D)) ^ (int) (p[2] * 5.0D);
        MaidSpellCastCompat.addSkillField(new DelayedSpellField(server, caster, level,
                p[0], p[1], p[2], radius, 10, def.fraction(level),
                AngelStateNetworking.FX_STYLE_ANGEL_PILLAR, seed,
                AngelStateNetworking.FX_FIELD_ANGEL_PILLAR_WARN));
        areaWarn(server, caster, level, p[0], p[1], p[2], radius, 12, seed);
    }

    private static void castStarlensRain(ServerLevel server, LivingEntity caster, int level,
                                         Def def, LivingEntity target) {
        double[] p = aimPoint(server, caster, target, 26.0D);
        int seed = (level * 67 + (int) (p[0] * 19.0D)) ^ (int) (p[2] * 13.0D);
        sound(server, caster.m_20185_(), caster.m_20186_() + 1.0D, caster.m_20189_(),
                issSound("spell.guiding_bolt.cast", "entity.evoker.cast_spell"), 0.90F, 1.0F);
        MaidSpellCastCompat.addSkillField(new StarlensRainField(server, caster, level,
                p[0], p[1], p[2], def.fraction(level), seed,
                activeDuelAim(caster) == null));
        areaWarn(server, caster, level, p[0], p[1], p[2], 10.0D, 25, seed);
    }

    private static void castMirrorOrbit(ServerLevel server, LivingEntity caster, int level,
                                        Def def, LivingEntity target) {
        double[] p = aimPoint(server, caster, target, 26.0D);
        // R1970：恢复原有落点语义，不做地面吸附，保持万镜星环渲染位置不变。
        // R1955：万镜星环升格大招，范围与星莲终审一致（半径 24 格、领域高 30 格）。
        double radius = VERDICT_RADIUS;
        int seed = (level * 83 + (int) (p[0] * 17.0D)) ^ (int) (p[2] * 11.0D);
        sound(server, caster.m_20185_(), caster.m_20186_() + 1.0D, caster.m_20189_(),
                issSound("spell.telekinesis.cast", "entity.evoker.cast_spell"), 0.85F, 1.0F);
        MaidSpellCastCompat.addSkillField(new MirrorOrbitField(server, caster, level, 140,
                p[0], p[1], p[2], radius, 48, def.fraction(level), seed));
    }

    private static void castLensLance(ServerLevel server, LivingEntity caster, int level,
                                      Def def, LivingEntity target) {
        Vec3 eye = caster.m_146892_();
        sound(server, vx(eye), vy(eye), vz(eye), issSound("lightning_lance_cast", "entity.lightning_bolt.thunder"), 0.92F, 1.0F);
        Vec3 dir = aimDirection(caster, target);
        if (dir == null) {
            return;
        }
        // R1974：镜光贯空只沿已加载区块裁剪，避免 4096 格 server.clip 同步加载/生成区块。
        Vec3 end = eye.m_82549_(dir.m_82490_(LANCE_MAX_RANGE));
        double loadedRange = loadedLanceRange(server, eye, dir, LANCE_MAX_RANGE);
        double scanRange = loadedRange;
        try {
            Vec3 clipEnd = eye.m_82549_(dir.m_82490_(loadedRange));
            BlockHitResult hitRes = server.m_45547_(new ClipContext(eye, clipEnd,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
            if (hitRes.m_6662_() == HitResult.Type.BLOCK) {
                end = hitRes.m_82450_();
                scanRange = Math.max(0.0D, end.m_82554_(eye));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.lensLanceClip", t);
        }
        double range = Math.max(0.0D, scanRange);
        // R1974：仅扫描已加载射线段沿线的 AABB，替代全维度实体快照。
        List<LivingEntity> targets = new ArrayList<>();
        if (range > 0.0D) {
            Vec3 scanEnd = eye.m_82549_(dir.m_82490_(range));
            AABB box = new AABB(
                    Math.min(eye.f_82479_, scanEnd.f_82479_) - 8.0D,
                    Math.min(eye.f_82480_, scanEnd.f_82480_) - 8.0D,
                    Math.min(eye.f_82481_, scanEnd.f_82481_) - 8.0D,
                    Math.max(eye.f_82479_, scanEnd.f_82479_) + 8.0D,
                    Math.max(eye.f_82480_, scanEnd.f_82480_) + 8.0D,
                    Math.max(eye.f_82481_, scanEnd.f_82481_) + 8.0D);
            for (LivingEntity e : server.m_45976_(LivingEntity.class, box)) {
                if (!e.m_6084_() || MaidSpellCastCompat.skillFriendly(caster, e)) {
                    continue;
                }
                Vec3 rel = new Vec3(e.m_20185_(), e.m_20186_() + e.m_20206_() * 0.5D, e.m_20189_())
                        .m_82546_(eye);
                double along = rel.m_82526_(dir);
                if (along < 0.0D || along > range) {
                    continue;
                }
                double perp = rel.m_82546_(dir.m_82490_(along)).m_82553_();
                if (perp > 2.2D + e.m_20205_() * 0.5D) {
                    continue;
                }
                targets.add(e);
            }
        }
        targets.sort(Comparator.comparingDouble(e -> new Vec3(e.m_20185_(),
                e.m_20186_() + e.m_20206_() * 0.5D, e.m_20189_())
                .m_82546_(eye).m_82526_(dir)));
        int hit = 0;
        for (LivingEntity e : targets) {
            spellHurtPercent(caster, e, def.fraction(level));
            hit++;
            if (hit >= 8) {
                break;
            }
        }
        int seed = level * 97 + (int) (vx(eye) * 13.0D);
        // R1953/R1954：只保留一道单向长激光，末端为实体方块碰撞点（或 4096 格上限）。
        proj(server, vx(eye), vy(eye), vz(eye), vx(end), vy(end), vz(end), 8,
                AngelStateNetworking.FX_PROJ_ANGEL_LANCE, seed);
    }

    /** R1974：沿射线按区块网格 DDA 求连续已加载区段长度，遇到未加载区块立即截断。 */
    private static double loadedLanceRange(ServerLevel server, Vec3 eye, Vec3 dir,
                                           double maxRange) {
        int cx = ((int) Math.floor(eye.f_82479_)) >> 4;
        int cz = ((int) Math.floor(eye.f_82481_)) >> 4;
        int by = (int) Math.floor(eye.f_82480_);
        if (!server.m_46749_(new BlockPos(cx << 4, by, cz << 4))) {
            return 0.0D;
        }
        double dx = dir.f_82479_;
        double dz = dir.f_82481_;
        if (Math.abs(dx) < 1.0E-9D && Math.abs(dz) < 1.0E-9D) {
            return maxRange;
        }
        int stepX = dx > 0.0D ? 1 : (dx < 0.0D ? -1 : 0);
        int stepZ = dz > 0.0D ? 1 : (dz < 0.0D ? -1 : 0);
        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY
                : ((stepX > 0 ? ((cx + 1) << 4) : (cx << 4)) - eye.f_82479_) / dx;
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : ((stepZ > 0 ? ((cz + 1) << 4) : (cz << 4)) - eye.f_82481_) / dz;
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : 16.0D / Math.abs(dx);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : 16.0D / Math.abs(dz);
        while (true) {
            double next;
            if (tMaxX < tMaxZ) {
                next = tMaxX;
                tMaxX += tDeltaX;
                cx += stepX;
            } else {
                next = tMaxZ;
                tMaxZ += tDeltaZ;
                cz += stepZ;
            }
            if (next >= maxRange) {
                return maxRange;
            }
            int entryY = (int) Math.floor(eye.f_82480_ + dir.f_82480_ * next);
            if (!server.m_46749_(new BlockPos(cx << 4, entryY, cz << 4))) {
                return Math.max(0.0D, next - 1.0E-4D);
            }
        }
    }

    private static void castUltimateCharge(ServerLevel server, LivingEntity caster,
                                           int level, Def def, DuelAim aim) {
        // R1955：星莲终审/万镜星环共用 10 秒蓄力（星镜核心与镜环在施术者身前汇聚）。
        if (aim != null) {
            // R2061：大招蓄力方向同样取冻结/预警瞄准点的躯干中心。
            com.maidsmart.angel.AngelSpellAnimations.beginWindupAt(caster, def.id,
                    VERDICT_CHARGE_TICKS, aim.x, aim.y + Math.max(0.1D, aim.height) * 0.5D, aim.z);
        } else {
            com.maidsmart.angel.AngelSpellAnimations.beginWindup(caster, def.id, VERDICT_CHARGE_TICKS);
        }
        double cx = caster.m_20185_();
        double cy = caster.m_20186_() + 0.85D;
        double cz = caster.m_20189_();
        int seed = (level * 101 + (int) (cx * 19.0D)) ^ (int) (cz * 11.0D);
        sound(server, cx, cy + 1.0D, cz, issSound("entity.sunbeam.windup", "entity.evoker.prepare_attack"), 0.88F, 1.0F);
        MaidSpellCastCompat.addSkillField(new VerdictChargeField(server, caster, level,
                cx, cy, cz, seed, VERDICT_CHARGE_TICKS, def.kind.ordinal()));
        // R1970：大招蓄力开始显示红色警告圈（切磋用冻结落点，非切磋用独立预警瞄准）。
        if (aim != null) {
            areaWarn(server, caster, level, aim.x, aim.y + 0.85D, aim.z,
                    VERDICT_RADIUS, VERDICT_CHARGE_TICKS, 0);
        }
    }

    private static void castStarLotusVerdict(ServerLevel server, LivingEntity caster, int level,
                                             Def def, LivingEntity target) {
        double[] p = aimPoint(server, caster, target, 26.0D);
        // R1970：恢复原有落点语义，不做地面吸附，保持星莲终审渲染位置不变。
        int seed = (level * 101 + (int) (p[0] * 19.0D)) ^ (int) (p[2] * 11.0D);
        sound(server, p[0], p[1], p[2], issSound("spell.divine_smite.cast", "entity.evoker.cast_spell"), 0.58F, 1.0F);
        MaidSpellCastCompat.addSkillField(new StarLotusVerdictField(server, caster, level,
                p[0], p[1], p[2], mirrorOrbitFraction(level), def.fraction(level), seed));
    }

    private static void castLotusSea(ServerLevel server, LivingEntity caster, int level,
                                     Def def, LivingEntity target) {
        double[] p = aimPoint(server, caster, target, 26.0D);
        int seed = (level * 107 + (int) (p[0] * 23.0D)) ^ (int) (p[2] * 17.0D);
        Vec3 eye = caster.m_146892_();
        double groundY = p[1] - 0.85D;
        double mx = p[0];
        double my = groundY + SEA_SKY_HEIGHT;
        double mz = p[2];
        sound(server, vx(eye), vy(eye), vz(eye), issSound("cast.generic.holy", "entity.evoker.cast_spell"), 0.82F, 1.0F);
        sound(server, vx(eye), vy(eye), vz(eye), issSound("entity.fiery_dagger.throw", "entity.blaze.shoot"), 0.30F, 0.96F);
        proj(server, vx(eye), vy(eye), vz(eye), mx, my, mz, 14,
                AngelStateNetworking.FX_PROJ_ANGEL_SEED, seed);
        MaidSpellCastCompat.addSkillField(new LotusSeaField(server, caster, level,
                mx, my, mz, groundY, def.fraction(level), seed));
        areaWarn(server, caster, level, p[0], p[1], p[2], SEA_RAIN_RADIUS, 30, seed);
    }

    // ------------------------------------------------------------------ 技能场

    // ------------------------------------------------------------------ 技能场

    private abstract static class AngelField extends MaidSpellCastCompat.SkillField {
        final int fxId = AngelStateNetworking.newFxId();
        final int fieldType;
        double fxX, fxY, fxZ, fxA, fxB, fxC;
        int fxTick;
        int fxFlags;
        int fxSeed = 17;

        AngelField(ServerLevel level, LivingEntity caster, int power, int life, int fieldType) {
            super(level, caster, power, life);
            this.fieldType = fieldType;
        }

        void setFx(double x, double y, double z, double a, double b, double c) {
            this.fxX = x;
            this.fxY = y;
            this.fxZ = z;
            this.fxA = a;
            this.fxB = b;
            this.fxC = c;
        }

        /** R2074：默认不跟随；需要平滑跟随施术者的场（如星莲终审蓄力）覆写返回实体 id。 */
        int fxFollowEntityId() {
            return 0;
        }

        @Override
        void tick(ServerLevel server) {
            tickField(server);
            if (this.fieldType >= 0 && (this.fxTick++ % this.fxSyncPeriod()) == 0
                    && !this.done) {
                AngelStateNetworking.sendFxField(server, this.fxId, this.fieldType,
                        this.fxX, this.fxY, this.fxZ, this.fxA, this.fxB, this.fxC,
                        this.fxFlags, this.fxSeed, this.fxFollowEntityId());
            }
        }

        int fxSyncPeriod() {
            return 4;
        }

        abstract void tickField(ServerLevel server);

        @Override
        void end(ServerLevel server) {
            if (this.fieldType >= 0) {
                AngelStateNetworking.sendFxEnd(server, this.fxId,
                        this.fxX, this.fxY, this.fxZ, this.fieldType, 0.0D);
            }
        }
    }

    private static final class DuelWindupField extends AngelField {
        private final Def def;
        private final DuelAim aim;
        private final int spellLevel;
        private boolean fired;

        DuelWindupField(ServerLevel level, LivingEntity caster, int power, Def def,
                        DuelAim aim, double warnRadius, int seed) {
            super(level, caster, power, DUEL_WINDUP_TICKS,
                    AngelStateNetworking.FX_FIELD_ANGEL_PILLAR_WARN);
            this.def = def;
            this.aim = aim;
            this.spellLevel = Math.max(1, Math.min(MAX_LEVEL, power));
            this.fxSeed = seed;
            this.fxFlags = (def.kind.ordinal() & 0xF) << 8;
            setFx(aim.x, aim.y + 0.85D, aim.z, warnRadius, 0.0D, DUEL_WINDUP_TICKS);
        }

        @Override
        void tickField(ServerLevel server) {
            setFx(this.fxX, this.fxY, this.fxZ, this.fxA, this.age, this.fxC);
            if (this.fired || this.age < this.life) {
                return;
            }
            this.fired = true;
            if (!this.caster.m_6084_() || this.caster.m_5833_() || !isDuelAngel(this.caster)) {
                com.maidsmart.angel.AngelSpellAnimations.clear(this.caster);
                this.done = true;
                return;
            }
            if (this.caster instanceof EntityBulletAngel angel && angel.isSilenced()) {
                com.maidsmart.angel.AngelSpellAnimations.clear(this.caster);
                this.done = true;
                return;
            }
            castWithDuelAim(server, this.caster, this.spellLevel, this.def, this.aim);
            this.done = true;
        }
    }

    /** R2017：原生施法的 10 秒大招蓄力延迟结算场。 */
    private static final class NativeUltimateField extends AngelField {
        private final Def def;
        private final DuelAim aim;
        private final int spellLevel;
        private boolean fired;

        NativeUltimateField(ServerLevel level, LivingEntity caster, int power, Def def,
                            DuelAim aim) {
            super(level, caster, power, VERDICT_CHARGE_TICKS, -1);
            this.def = def;
            this.aim = aim;
            this.spellLevel = Math.max(1, Math.min(MAX_LEVEL, power));
        }

        @Override
        void tickField(ServerLevel server) {
            if (this.fired || this.age < this.life) {
                return;
            }
            this.fired = true;
            if (!this.caster.m_6084_() || this.caster.m_5833_()) {
                com.maidsmart.angel.AngelSpellAnimations.clear(this.caster);
                this.done = true;
                return;
            }
            if (this.caster instanceof EntityBulletAngel angel && angel.isSilenced()) {
                com.maidsmart.angel.AngelSpellAnimations.clear(this.caster);
                this.done = true;
                return;
            }
            if (this.aim != null) {
                if (!isDuelAngel(this.caster)) {
                    com.maidsmart.angel.AngelSpellAnimations.clear(this.caster);
                    this.done = true;
                    return;
                }
                castWithDuelAim(server, this.caster, this.spellLevel, this.def, this.aim);
            } else {
                castResolved(server, this.caster, this.spellLevel, this.def,
                        resolveNativeTarget(server, this.caster, null, 48.0D));
            }
            this.done = true;
        }
    }

    private static final class DelayedSpellField extends AngelField {
        private final double radius;
        private final int delay;
        private final double fraction;
        private final int style;
        private final int seed;
        private boolean fired;

        DelayedSpellField(ServerLevel level, LivingEntity caster, int power,
                          double x, double y, double z, double radius, int delay,
                          double fraction, int style, int seed, int fieldType) {
            super(level, caster, power, Math.max(delay, 1), fieldType);
            this.radius = radius;
            this.delay = delay;
            this.fraction = fraction;
            this.style = style;
            this.seed = seed;
            this.fxSeed = seed;
            this.fxFlags = (2 & 0xF) << 8;
            setFx(x, y, z, radius, 0.0D, delay);
        }

        @Override
        void tickField(ServerLevel server) {
            setFx(this.fxX, this.fxY, this.fxZ, this.radius, this.age, this.delay);
            if (this.fired || this.age < this.delay) {
                return;
            }
            this.fired = true;
            for (LivingEntity e : enemiesInDomain(server, this.caster,
                    this.fxX, this.fxY - 0.85D, this.fxZ, this.radius,
                    fxPillarTop(this.radius))) {
                spellHurtPercent(this.caster, e, this.fraction);
            }
            if (this.style == AngelStateNetworking.FX_STYLE_ANGEL_LOTUS) {
                sound(server, this.fxX, this.fxY, this.fxZ,
                        issSound("entity.generic.arcane_impact", "entity.generic.explode"), 0.90F, 1.0F);
            } else if (this.style == AngelStateNetworking.FX_STYLE_ANGEL_PILLAR) {
                sound(server, this.fxX, this.fxY, this.fxZ,
                        issSound("spell.divine_smite.cast", "entity.evoker.cast_spell"), 0.95F, 1.0F);
            }
            impact(server, this.fxX, this.fxY, this.fxZ, this.radius, this.style, this.seed);
            this.done = true;
        }
    }

    private static final class StarlensRainField extends AngelField {
        private static final class Meteor {
            final int launchTick;
            final int flightTicks;
            final double fallbackX, fallbackY, fallbackZ;
            boolean launched;
            boolean impacted;
            LivingEntity target;

            Meteor(int launchTick, int flightTicks, double fx, double fy, double fz) {
                this.launchTick = launchTick;
                this.flightTicks = flightTicks;
                this.fallbackX = fx;
                this.fallbackY = fy;
                this.fallbackZ = fz;
            }
        }

        private final double centerX, centerY, centerZ;
        private final double fraction;
        private final boolean trackTargets;
        private final Meteor[] meteors = new Meteor[METEOR_COUNT];

        StarlensRainField(ServerLevel level, LivingEntity caster, int power,
                          double x, double y, double z, double fraction, int seed,
                          boolean trackTargets) {
            super(level, caster, power, METEOR_LIFE, AngelStateNetworking.FX_FIELD_ANGEL_RAIN);
            this.centerX = x;
            this.centerZ = z;
            this.fraction = fraction;
            this.trackTargets = trackTargets;
            this.fxSeed = seed;
            // R1960：流星领域中心落到真实地面——目标/瞄准点在高处时不再让雨幕停在半空。
            double groundY = groundYAt(level, caster, x, z, y, y - 0.85D);
            this.centerY = groundY + 0.85D;
            double probeY = y;
            for (int i = 0; i < METEOR_COUNT; i++) {
                BeamRng rng = new BeamRng(seed * 131L + 9100L + i * 97L);
                int launchTick = 1 + (int) Math.round(i * 2.45D);
                int flight = 12 + (int) (rng.next() * 4.0D);
                double ang = i * 2.399963229728653D + 0.4D + (rng.next() - 0.5D) * 0.3D;
                double rad = 9.0D * Math.sqrt((((i * 5) % 13) + 0.5D) / 13.0D);
                double fx = x + Math.cos(ang) * rad;
                double fz = z + Math.sin(ang) * rad;
                double fy = groundYAt(level, caster, fx, fz, probeY, groundY) + 0.85D;
                this.meteors[i] = new Meteor(launchTick, flight, fx, fy, fz);
            }
            setFx(this.centerX, this.centerY, this.centerZ, 10.0D, 0.0D, METEOR_LIFE);
        }

        @Override
        void tickField(ServerLevel server) {
            setFx(this.centerX, this.centerY, this.centerZ, 10.0D, this.age, METEOR_LIFE);
            for (int i = 0; i < METEOR_COUNT; i++) {
                Meteor m = this.meteors[i];
                if (!m.launched && this.age >= m.launchTick) {
                    m.launched = true;
                    if (this.trackTargets) {
                        List<LivingEntity> candidates = enemiesInDomain(server, this.caster,
                                this.centerX, this.centerY - 0.85D, this.centerZ,
                                24.0D, fxRainTop());
                        if (!candidates.isEmpty()) {
                            m.target = candidates.get(i % candidates.size());
                        }
                    }
                    double px = m.fallbackX;
                    double py = m.fallbackY;
                    double pz = m.fallbackZ;
                    if (this.trackTargets && m.target != null && m.target.m_6084_()) {
                        px = m.target.m_20185_();
                        py = m.target.m_20186_() + 0.85D;
                        pz = m.target.m_20189_();
                    }
                    // R1960：落点下探到真实地面，流星不再在目标所在的高空提前炸开。
                    py = groundYAt(server, this.caster, px, pz, py, py - 0.85D) + 0.85D;
                    double sx = px + (i % 3 - 1) * 1.2D;
                    double sy = py + 30.0D + (i % 5) * 2.0D;
                    double sz = pz + (i % 5 - 2) * 0.9D;
                    proj(server, sx, sy, sz, px, py, pz, m.flightTicks,
                            AngelStateNetworking.FX_PROJ_ANGEL_METEOR,
                            this.fxSeed + i * 37 + 3);
                }
                if (m.launched && !m.impacted && this.age >= m.launchTick + m.flightTicks) {
                    m.impacted = true;
                    double ix = m.fallbackX;
                    double iy = m.fallbackY;
                    double iz = m.fallbackZ;
                    if (this.trackTargets && m.target != null && m.target.m_6084_()) {
                        ix = m.target.m_20185_();
                        iy = m.target.m_20186_() + 0.85D;
                        iz = m.target.m_20189_();
                    }
                    // R1960：落点特效与伤害判定统一落到实际地面高度。
                    iy = groundYAt(server, this.caster, ix, iz, iy, iy - 0.85D) + 0.85D;
                    impact(server, ix, iy, iz, METEOR_RADIUS,
                            AngelStateNetworking.FX_STYLE_ANGEL_STARFALL,
                            this.fxSeed + i * 53 + 11);
                    if (i % 3 == 0) {
                        sound(server, ix, iy + 0.5D, iz, issSound("entity.guiding_bolt.impact", "entity.lightning_bolt.impact"),
                                0.36F, 0.92F + (i % 5) * 0.04F);
                    }
                    for (LivingEntity e : enemiesInDomain(server, this.caster,
                            ix, iy - 0.85D, iz, METEOR_RADIUS,
                            fxStarfallTop(METEOR_RADIUS))) {
                        spellHurtPercent(this.caster, e, this.fraction);
                    }
                }
            }
        }
    }

    private static final class MirrorOrbitField extends AngelField {
        private final double x, y, z;
        private final double radius;
        private final double fraction;
        private final int count;
        private final int seed;
        private final double groundY;
        private final List<BeamShot> beamShots;
        private final List<Integer> fireTicks = new ArrayList<>();
        private int nextBeamShot;
        private int nextFireSound;

        MirrorOrbitField(ServerLevel level, LivingEntity caster, int power, int life,
                         double x, double y, double z, double radius, int count,
                         double fraction, int seed) {
            super(level, caster, power, life, AngelStateNetworking.FX_FIELD_ANGEL_ORBIT);
            this.x = x;
            this.y = y;
            this.z = z;
            this.radius = radius;
            this.count = Math.max(1, count);
            this.fraction = fraction;
            this.seed = seed;
            this.fxSeed = seed;
            this.groundY = y - 0.85D;
            this.beamShots = buildOrbitBeams(x, y, z, radius, seed, this.count, this.fireTicks);
            setFx(x, y, z, radius, this.count, life);
        }

        @Override
        void tickField(ServerLevel server) {
            setFx(this.x, this.y, this.z, this.radius, this.count, this.life);
            double top = fxOrbitTop(this.radius);
            this.nextBeamShot = tickBeamShots(server, this.caster, this.beamShots,
                    this.nextBeamShot, this.age, this.x, this.groundY, this.z,
                    this.radius, top, true);
            while (this.nextFireSound < this.fireTicks.size()
                    && this.fireTicks.get(this.nextFireSound) <= this.age) {
                int idx = this.nextFireSound++;
                sound(server, this.x, this.y + 1.0D, this.z,
                        issSound("spell.arcane_shackle.charge", "entity.lightning_bolt.thunder"),
                        0.13F + (idx % 3) * 0.02F,
                        1.24F + (idx % 7) * 0.06F);
            }
            if (this.age < 10 || this.age > 110 || (this.age - 10) % 20 != 0) {
                return;
            }
            for (LivingEntity e : enemiesInDomain(server, this.caster,
                    this.x, this.groundY, this.z, this.radius, top, true)) {
                spellHurtPercent(this.caster, e, this.fraction, true);
            }
        }
    }

    private static final class StarLotusVerdictField extends AngelField {
        private final double radius;
        private final double stageOneFraction;
        private final double fraction;
        private final int seed;
        private final double groundY;
        private final List<BeamShot> beamShots;
        private final List<Integer> fireTicks = new ArrayList<>();
        private int nextBeamShot;
        private int nextFireSound;
        private boolean beamCastSound;
        private boolean fired;

        StarLotusVerdictField(ServerLevel level, LivingEntity caster, int power,
                              double x, double y, double z,
                              double stageOneFraction, double fraction, int seed) {
            super(level, caster, power, 44, AngelStateNetworking.FX_FIELD_ANGEL_VERDICT_WARN);
            this.radius = VERDICT_RADIUS;
            this.stageOneFraction = stageOneFraction;
            this.fraction = fraction;
            this.seed = seed;
            this.fxSeed = seed;
            this.groundY = y - 0.85D;
            this.beamShots = buildVerdictBeams(x, y, z, this.radius, seed,
                    VERDICT_BEAM_COUNT, this.fireTicks);
            setFx(x, y, z, this.radius, 0.0D, 44);
        }

        @Override
        void tickField(ServerLevel server) {
            setFx(this.fxX, this.fxY, this.fxZ, this.radius, this.age, this.life);
            double warnTop = fxVerdictWarnTop(this.radius);
            this.nextBeamShot = tickBeamShots(server, this.caster, this.beamShots,
                    this.nextBeamShot, this.age, this.fxX, this.groundY, this.fxZ,
                    this.radius, warnTop, true);
            while (this.nextFireSound < this.fireTicks.size()
                    && this.fireTicks.get(this.nextFireSound) <= this.age) {
                int idx = this.nextFireSound++;
                sound(server, this.fxX, this.fxY + 1.0D, this.fxZ,
                        issSound("spell.arcane_shackle.charge", "entity.lightning_bolt.thunder"),
                        0.085F + (idx % 3) * 0.02F,
                        1.45F + (idx % 7) * 0.06F);
            }
            if (!this.beamCastSound && this.age >= 11) {
                this.beamCastSound = true;
                sound(server, this.fxX, this.fxY + 1.0D, this.fxZ,
                        issSound("lightning_lance_cast", "entity.lightning_bolt.thunder"), 0.26F, 1.05F);
            }
            // R1969/R1970：第 1 段「澈光」——与万镜星环同款的领域脉冲（渲染包络内、无视无敌帧）。
            if (this.age >= 10 && this.age < this.life && (this.age - 10) % 20 == 0) {
                for (LivingEntity e : enemiesInDomain(server, this.caster,
                        this.fxX, this.groundY, this.fxZ, this.radius, warnTop, true)) {
                    spellHurtPercent(this.caster, e, this.stageOneFraction, true);
                }
            }
            if (this.fired || this.age < this.life) {
                return;
            }
            this.fired = true;
            for (LivingEntity e : enemiesInDomain(server, this.caster,
                    this.fxX, this.groundY, this.fxZ, this.radius,
                    fxVerdictTop(this.radius), true)) {
                spellHurtPercent(this.caster, e, this.fraction, true);
            }
            impact(server, this.fxX, this.fxY, this.fxZ, this.radius,
                    AngelStateNetworking.FX_STYLE_ANGEL_VERDICT, this.seed);
            sound(server, this.fxX, this.fxY, this.fxZ,
                    issSound("entity.sunbeam.impact", "entity.generic.explode"), 1.0F, 1.0F);
            this.done = true;
        }
    }

    private static final class VerdictChargeField extends AngelField {
        VerdictChargeField(ServerLevel level, LivingEntity caster, int power,
                           double x, double y, double z, int seed) {
            this(level, caster, power, x, y, z, seed, VERDICT_CHARGE_TICKS, 0);
        }

        VerdictChargeField(ServerLevel level, LivingEntity caster, int power,
                           double x, double y, double z, int seed, int lifeTicks) {
            this(level, caster, power, x, y, z, seed, lifeTicks, 0);
        }

        VerdictChargeField(ServerLevel level, LivingEntity caster, int power,
                           double x, double y, double z, int seed, int lifeTicks,
                           int kindOrdinal) {
            super(level, caster, power, Math.max(1, lifeTicks),
                    AngelStateNetworking.FX_FIELD_ANGEL_VERDICT_CHARGE);
            this.fxSeed = seed;
            this.fxFlags = (kindOrdinal & 0xF) << 8;
            setFx(x, y, z, 1.0D, 0.0D, Math.max(1, lifeTicks));
        }

        @Override
        int fxSyncPeriod() {
            return 1;
        }

        @Override
        int fxFollowEntityId() {
            return this.caster.m_19879_();
        }

        @Override
        void tickField(ServerLevel server) {
            // R1974/R2074：蓄力特效跟随施术者；客户端按实体插值逐帧平滑。
            double cx = this.caster.m_20185_();
            double cy = this.caster.m_20186_() + 0.85D;
            double cz = this.caster.m_20189_();
            setFx(cx, cy, cz, 1.0D, this.age, this.life);
            if (this.age == 30 || this.age == 130) {
                sound(server, cx, cy + 1.0D, cz,
                        issSound("entity.sunbeam.windup", "entity.evoker.prepare_attack"), 0.72F, 1.02F);
            }
        }
    }

    /** R1969：选定范围技能/大招的红色警告圈（纯视觉，不结算）。 */
    private static final class UltimateWarnField extends AngelField {
        UltimateWarnField(ServerLevel level, LivingEntity caster, int power,
                          double x, double y, double z, double radius, int seed) {
            this(level, caster, power, x, y, z, radius, seed, VERDICT_CHARGE_TICKS);
        }

        UltimateWarnField(ServerLevel level, LivingEntity caster, int power,
                          double x, double y, double z, double radius, int seed,
                          int lifeTicks) {
            super(level, caster, power, Math.max(1, lifeTicks),
                    AngelStateNetworking.FX_FIELD_ANGEL_ULTIMATE_WARN);
            this.fxSeed = seed;
            setFx(x, y, z, radius, 0.0D, Math.max(1, lifeTicks));
        }

        @Override
        void tickField(ServerLevel server) {
            setFx(this.fxX, this.fxY, this.fxZ, this.fxA, this.age, this.life);
        }
    }

    private static final class LotusBloomField extends MaidSpellCastCompat.SkillField {
        private final double sx, sy, sz, dx, dy, dz;
        private final double radius, fraction;
        private final int seed, fxId;
        private boolean exploded;

        LotusBloomField(ServerLevel level, LivingEntity caster, int power,
                        Vec3 eye, Vec3 dir, double radius, double fraction, int seed) {
            super(level, caster, power,
                    (int) Math.ceil(BLOOM_DASH_RANGE / BLOOM_DASH_SPEED) + 2);
            this.sx = vx(eye);
            this.sy = vy(eye);
            this.sz = vz(eye);
            this.dx = vx(dir);
            this.dy = vy(dir);
            this.dz = vz(dir);
            this.radius = radius;
            this.fraction = fraction;
            this.seed = seed;
            int flight = (int) Math.ceil(BLOOM_DASH_RANGE / BLOOM_DASH_SPEED);
            this.fxId = proj(level, vx(eye), vy(eye), vz(eye),
                    vx(eye) + vx(dir) * BLOOM_DASH_RANGE,
                    vy(eye) + vy(dir) * BLOOM_DASH_RANGE,
                    vz(eye) + vz(dir) * BLOOM_DASH_RANGE,
                    flight, AngelStateNetworking.FX_PROJ_ANGEL_LOTUS, seed);
        }

        @Override
        void tick(ServerLevel server) {
            if (this.exploded) {
                return;
            }
            double prevDist = Math.max(0.0D, (this.age - 1) * BLOOM_DASH_SPEED);
            double curDist = Math.min(BLOOM_DASH_RANGE, this.age * BLOOM_DASH_SPEED);
            Vec3 prev = new Vec3(this.sx + this.dx * prevDist,
                    this.sy + this.dy * prevDist, this.sz + this.dz * prevDist);
            Vec3 cur = new Vec3(this.sx + this.dx * curDist,
                    this.sy + this.dy * curDist, this.sz + this.dz * curDist);
            double abx = vx(cur) - vx(prev);
            double aby = vy(cur) - vy(prev);
            double abz = vz(cur) - vz(prev);
            double len2 = abx * abx + aby * aby + abz * abz;
            double bestEnemyT = 2.0D;
            LivingEntity hitEnemy = null;
            AABB box = new AABB(
                    Math.min(vx(prev), vx(cur)) - 1.6D, Math.min(vy(prev), vy(cur)) - 1.6D,
                    Math.min(vz(prev), vz(cur)) - 1.6D,
                    Math.max(vx(prev), vx(cur)) + 1.6D, Math.max(vy(prev), vy(cur)) + 1.6D,
                    Math.max(vz(prev), vz(cur)) + 1.6D);
            for (LivingEntity e : server.m_45976_(LivingEntity.class, box)) {
                if (e == this.caster || !e.m_6084_() || e.m_5833_()
                        || MaidSpellCastCompat.skillFriendly(this.caster, e)) {
                    continue;
                }
                double ex = e.m_20185_();
                double ey = e.m_20186_() + e.m_20206_() * 0.5D;
                double ez = e.m_20189_();
                double t = len2 <= 1.0E-9D ? 0.0D
                        : ((ex - vx(prev)) * abx + (ey - vy(prev)) * aby
                        + (ez - vz(prev)) * abz) / len2;
                if (t < 0.0D || t > 1.0D || t >= bestEnemyT) {
                    continue;
                }
                double px = vx(prev) + abx * t;
                double py = vy(prev) + aby * t;
                double pz = vz(prev) + abz * t;
                double dx = ex - px;
                double dy = ey - py;
                double dz = ez - pz;
                double hitR = BLOOM_DASH_HIT_RADIUS + e.m_20205_() * 0.5D;
                if (dx * dx + dy * dy + dz * dz <= hitR * hitR) {
                    bestEnemyT = t;
                    hitEnemy = e;
                }
            }
            double blockT = 2.0D;
            Vec3 blockHit = null;
            try {
                BlockHitResult bhr = server.m_45547_(new ClipContext(prev, cur,
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this.caster));
                if (bhr.m_6662_() == HitResult.Type.BLOCK) {
                    blockHit = bhr.m_82450_();
                    blockT = len2 <= 1.0E-9D ? 0.0D
                            : ((vx(blockHit) - vx(prev)) * abx + (vy(blockHit) - vy(prev)) * aby
                            + (vz(blockHit) - vz(prev)) * abz) / len2;
                    blockT = Math.max(0.0D, Math.min(1.0D, blockT));
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelSpellSchool.bloomClip", t);
            }
            if (hitEnemy != null && blockT > bestEnemyT) {
                explode(server, hitEnemy.m_20185_(),
                        hitEnemy.m_20186_() + hitEnemy.m_20206_() * 0.55D + 0.35D,
                        hitEnemy.m_20189_());
                return;
            }
            if (blockHit != null) {
                explode(server, vx(blockHit), vy(blockHit) + 0.10D, vz(blockHit));
                return;
            }
            if (curDist >= BLOOM_DASH_RANGE) {
                explode(server, vx(cur), vy(cur), vz(cur));
            }
        }

        private void explode(ServerLevel server, double x, double y, double z) {
            if (this.exploded) {
                return;
            }
            this.exploded = true;
            this.done = true;
            AngelStateNetworking.sendFxEnd(server, this.fxId, x, y, z, 0, 0.0D);
            impact(server, x, y, z, this.radius,
                    AngelStateNetworking.FX_STYLE_ANGEL_LOTUS, this.seed);
            sound(server, x, y, z, issSound("entity.generic.arcane_impact", "entity.generic.explode"), 0.95F, 1.0F);
            for (LivingEntity e : enemiesInDomain(server, this.caster,
                    x, y - 0.85D, z, this.radius, fxLotusTop(this.radius))) {
                spellHurtPercent(this.caster, e, this.fraction);
            }
        }
    }

    /** R1960：从 fromY 向下探到世界最低建筑高度；只有探测失败才回退 fallbackY。 */
    private static double groundYAt(ServerLevel server, LivingEntity caster,
                                    double x, double z, double fromY, double fallbackY) {
        try {
            // R1958/R1960：只探 16 格会在落差更大时落空，花种/流星就会在原来的高度提前绽开。
            BlockHitResult hit = server.m_45547_(new ClipContext(
                    new Vec3(x, fromY, z), new Vec3(x, server.m_141937_() - 4.0D, z),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
            if (hit.m_6662_() == HitResult.Type.BLOCK) {
                return vy(hit.m_82450_());
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelSpellSchool.groundY", t);
        }
        return fallbackY;
    }

    private static Vec3 seaGroundPoint(ServerLevel server, LivingEntity caster,
                                       double x, double z, double fromY, double fallbackY) {
        return new Vec3(x, groundYAt(server, caster, x, z, fromY, fallbackY)
                + SEA_BLOOM_HEIGHT, z);
    }

    /** R1961：万莲华海种子抛洒曲线——从主莲随机方向/抬升抛出，按二次贝塞尔弧线落到落点。 */
    private static Vec3 seaSeedPoint(double sx, double sy, double sz,
                                     double ex, double ey, double ez,
                                     double u, int seed) {
        double dx = ex - sx;
        double dz = ez - sz;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double side = (seed & 1) == 0 ? 1.0D : -1.0D;
        double bend = side * (0.08D * horiz + 1.2D + ((seed >>> 2) & 3) * 0.7D);
        double px = horiz > 1.0E-4D ? -dz / horiz : Math.cos(seed * 0.7D);
        double pz = horiz > 1.0E-4D ? dx / horiz : Math.sin(seed * 0.7D);
        double lift = -0.4D + ((seed >>> 4) & 3) * 0.7D;
        double cx = sx + dx * 0.62D + px * bend;
        double cy = sy + lift;
        double cz = sz + dz * 0.62D + pz * bend;
        double om = 1.0D - u;
        double a = om * om;
        double b = 2.0D * om * u;
        double c = u * u;
        return new Vec3(a * sx + b * cx + c * ex,
                a * sy + b * cy + c * ey,
                a * sz + b * cz + c * ez);
    }

    private static final class LotusSeaField extends AngelField {
        private static final class Seed {
            final int launchTick;
            final int flightTicks;
            final double sx, sy, sz, ex, ey, ez;
            boolean launched;
            boolean ended;

            Seed(int launchTick, int flightTicks, double sx, double sy, double sz,
                 double ex, double ey, double ez) {
                this.launchTick = launchTick;
                this.flightTicks = flightTicks;
                this.sx = sx; this.sy = sy; this.sz = sz;
                this.ex = ex; this.ey = ey; this.ez = ez;
            }
        }

        private static final class Bloom {
            final double x, y, z;
            final int pulseTick;
            final double size;
            final int fxSeed;
            final boolean trap;
            final int trapImpactId;
            final int fadeStartTick;
            final int expireTick;
            boolean pulseDone;

            Bloom(double x, double y, double z, int pulseTick, double size,
                  int fxSeed, boolean trap, int trapImpactId,
                  int fadeStartTick, int expireTick) {
                this.x = x; this.y = y; this.z = z;
                this.pulseTick = pulseTick;
                this.size = size;
                this.fxSeed = fxSeed;
                this.trap = trap;
                this.trapImpactId = trapImpactId;
                this.fadeStartTick = fadeStartTick;
                this.expireTick = expireTick;
            }
        }

        private final double mainX, mainY, mainZ, groundY, fraction;
        private final int seed;
        private final Seed[] seeds = new Seed[SEA_SEED_COUNT];
        private final List<Bloom> blooms = new ArrayList<>();
        private final Map<Integer, Integer> lastPulse = new HashMap<>();
        private boolean mainBloomed;
        private boolean split;
        private int bloomCount;
        private int collisionHits;

        LotusSeaField(ServerLevel level, LivingEntity caster, int power,
                      double mainX, double mainY, double mainZ, double groundY,
                      double fraction, int seed) {
            super(level, caster, power, SEA_LIFE_TICKS + SEA_TRAP_LIFE_TICKS,
                    AngelStateNetworking.FX_FIELD_ANGEL_SEA_SKY);
            this.mainX = mainX;
            this.mainY = mainY;
            this.mainZ = mainZ;
            this.groundY = groundY;
            this.fraction = fraction;
            this.seed = seed;
            setFx(mainX, groundY + 0.85D, mainZ, SEA_SKY_HEIGHT, 0.0D, SEA_LIFE_TICKS);
            for (int i = 0; i < SEA_SEED_COUNT; i++) {
                BeamRng rng = new BeamRng(seed * 197L + 8100L + i * 131L);
                double ang = i * 2.399963229728653D + 0.55D
                        + (rng.next() - 0.5D) * 0.18D;
                double radial = SEA_RAIN_RADIUS
                        * Math.sqrt((i + 0.5D) / SEA_SEED_COUNT)
                        + (rng.next() - 0.5D) * 2.4D;
                radial = Math.max(0.0D, Math.min(SEA_RAIN_RADIUS, radial));
                double sxAng = rng.next() * Math.PI * 2.0D;
                double sRad = 0.4D + rng.next() * 2.2D;
                int flight = 18 + (int) (rng.next() * 10.0D);
                double tx = mainX + Math.cos(ang) * radial;
                double tz = mainZ + Math.sin(ang) * radial;
                Vec3 end = seaGroundPoint(level, caster, tx, tz, mainY + 1.0D, groundY);
                this.seeds[i] = new Seed(SEA_SPLIT_TICK + i * 2, flight,
                        mainX + Math.cos(sxAng) * sRad,
                        mainY - 0.4D - rng.next() * 1.2D,
                        mainZ + Math.sin(sxAng) * sRad,
                        vx(end), vy(end), vz(end));
            }
        }

        @Override
        void tickField(ServerLevel server) {
            setFx(this.mainX, this.groundY + 0.85D, this.mainZ,
                    SEA_SKY_HEIGHT, this.age, SEA_LIFE_TICKS);
            if (!this.mainBloomed && this.age >= SEA_MAIN_TICK) {
                this.mainBloomed = true;
                sound(server, this.mainX, this.mainY, this.mainZ,
                        issSound("entity.generic.arcane_impact", "entity.generic.explode"), 0.82F, 1.0F);
            }
            if (!this.split && this.age >= SEA_SPLIT_TICK) {
                this.split = true;
                sound(server, this.mainX, this.mainY + 0.5D, this.mainZ,
                        issSound("magic_spell_reverse_3", "entity.evoker.cast_spell"), 0.72F, 1.0F);
            }
            for (int i = 0; i < SEA_SEED_COUNT; i++) {
                Seed s = this.seeds[i];
                if (!s.launched) {
                    if (this.age >= s.launchTick) {
                        s.launched = true;
                        proj(server, s.sx, s.sy, s.sz, s.ex, s.ey, s.ez, s.flightTicks,
                                AngelStateNetworking.FX_PROJ_ANGEL_PETAL,
                                this.seed + i * 41 + 5);
                        sound(server, s.sx, s.sy, s.sz,
                                issSound("entity.fiery_dagger.throw", "entity.blaze.shoot"),
                                0.22F + (i % 3) * 0.03F,
                                1.18F + (i % 5) * 0.07F);
                    }
                } else if (!s.ended) {
                    int elapsed = this.age - s.launchTick;
                    if (elapsed <= 0) {
                        continue;
                    }
                    double u = Math.min(1.0D, elapsed / (double) s.flightTicks);
                    double uPrev = Math.max(0.0D,
                            (elapsed - 1) / (double) s.flightTicks);
                    int fxSeed = this.seed + i * 41 + 5;
                    Vec3 prev = seaSeedPoint(s.sx, s.sy, s.sz, s.ex, s.ey, s.ez,
                            uPrev, fxSeed);
                    Vec3 cur = seaSeedPoint(s.sx, s.sy, s.sz, s.ex, s.ey, s.ez,
                            u, fxSeed);
                    if (resolveSeaSeedHit(server, prev, cur)) {
                        s.ended = true;
                    } else if (u >= 1.0D) {
                        s.ended = true;
                        spawnBloom(server, s.ex, s.ey, s.ez, 1.15D, true);
                    }
                }
            }
            if (!this.blooms.isEmpty()) {
                boolean anyTrap = false;
                double trapMinX = Double.MAX_VALUE;
                double trapMaxX = -Double.MAX_VALUE;
                double trapMinY = Double.MAX_VALUE;
                double trapMaxY = -Double.MAX_VALUE;
                double trapMinZ = Double.MAX_VALUE;
                double trapMaxZ = -Double.MAX_VALUE;
                for (Bloom b : this.blooms) {
                    if (!b.trap) {
                        continue;
                    }
                    anyTrap = true;
                    double bottom = b.y - 0.85D;
                    double top = bottom + fxSeaLotusTop(b.size);
                    if (b.x < trapMinX) {
                        trapMinX = b.x;
                    }
                    if (b.x > trapMaxX) {
                        trapMaxX = b.x;
                    }
                    if (bottom < trapMinY) {
                        trapMinY = bottom;
                    }
                    if (top > trapMaxY) {
                        trapMaxY = top;
                    }
                    if (b.z < trapMinZ) {
                        trapMinZ = b.z;
                    }
                    if (b.z > trapMaxZ) {
                        trapMaxZ = b.z;
                    }
                }
                List<LivingEntity> trapTargets = anyTrap
                        ? seaTrapCandidates(server, trapMinX, trapMaxX,
                        trapMinY, trapMaxY, trapMinZ, trapMaxZ) : null;
                Iterator<Bloom> it = this.blooms.iterator();
                while (it.hasNext()) {
                    Bloom b = it.next();
                    if (b.trap) {
                        if (this.age >= b.expireTick) {
                            AngelStateNetworking.sendFxEnd(server, b.trapImpactId,
                                    b.x, b.y, b.z, 0, 0.0D);
                            it.remove();
                        } else if (trapTriggered(b, trapTargets)) {
                            it.remove();
                            explodeSeaTrap(server, b);
                        }
                    } else if (!b.pulseDone && this.age >= b.pulseTick) {
                        b.pulseDone = true;
                        applySeaPulse(server, b);
                    }
                }
            }
        }

        private List<LivingEntity> seaTrapCandidates(ServerLevel server,
                                                     double minX, double maxX,
                                                     double minY, double maxY,
                                                     double minZ, double maxZ) {
            // R1975：按实际陷阱包围范围取候选；施术者/友方/盔甲架不触发陷阱，与 damageSeaArea 同口径。
            AABB box = new AABB(minX - 4.0D, minY - 3.0D, minZ - 4.0D,
                    maxX + 4.0D, maxY + 3.0D, maxZ + 4.0D);
            List<LivingEntity> out = new ArrayList<>();
            for (LivingEntity e : server.m_45976_(LivingEntity.class, box)) {
                if (e == this.caster || !e.m_6084_() || e.m_5833_()
                        || e instanceof ArmorStand
                        || MaidSpellCastCompat.skillFriendly(this.caster, e)) {
                    continue;
                }
                out.add(e);
            }
            return out;
        }

        private boolean trapTriggered(Bloom b, List<LivingEntity> targets) {
            if (targets == null || targets.isEmpty()) {
                return false;
            }
            double bottomY = b.y - 0.85D - 0.10D;
            double topY = b.y - 0.85D + fxSeaLotusTop(b.size) + 0.10D;
            double triggerR = SEA_TRAP_TRIGGER_BASE + SEA_TRAP_TRIGGER_PER_SIZE * b.size;
            double triggerR2 = triggerR * triggerR;
            for (LivingEntity e : targets) {
                if (e == this.caster || !e.m_6084_() || e.m_5833_()
                        || e instanceof ArmorStand
                        || MaidSpellCastCompat.skillFriendly(this.caster, e)) {
                    continue;
                }
                double dx = e.m_20185_() - b.x;
                double dz = e.m_20189_() - b.z;
                if (dx * dx + dz * dz > triggerR2) {
                    continue;
                }
                AABB eb = e.m_20191_();
                if (eb.f_82289_ > topY || eb.f_82292_ < bottomY) {
                    continue;
                }
                return true;
            }
            return false;
        }

        private boolean resolveSeaSeedHit(ServerLevel server, Vec3 prev, Vec3 cur) {
            double abx = vx(cur) - vx(prev);
            double aby = vy(cur) - vy(prev);
            double abz = vz(cur) - vz(prev);
            double len2 = abx * abx + aby * aby + abz * abz;
            double bestEnemyT = 2.0D;
            LivingEntity hitEnemy = null;
            // R1958：直击判定半径提高到 2 格，包围盒同步放宽。
            AABB box = new AABB(
                    Math.min(vx(prev), vx(cur)) - 2.6D, Math.min(vy(prev), vy(cur)) - 2.6D,
                    Math.min(vz(prev), vz(cur)) - 2.6D,
                    Math.max(vx(prev), vx(cur)) + 2.6D, Math.max(vy(prev), vy(cur)) + 2.6D,
                    Math.max(vz(prev), vz(cur)) + 2.6D);
            for (LivingEntity e : server.m_45976_(LivingEntity.class, box)) {
                if (e == this.caster || !e.m_6084_() || e.m_5833_()
                        || MaidSpellCastCompat.skillFriendly(this.caster, e)) {
                    continue;
                }
                double ex = e.m_20185_();
                double ey = e.m_20186_() + e.m_20206_() * 0.5D;
                double ez = e.m_20189_();
                double t = len2 <= 1.0E-9D ? 0.0D
                        : ((ex - vx(prev)) * abx + (ey - vy(prev)) * aby
                        + (ez - vz(prev)) * abz) / len2;
                if (t < 0.0D || t > 1.0D || t >= bestEnemyT) {
                    continue;
                }
                double px = vx(prev) + abx * t;
                double py = vy(prev) + aby * t;
                double pz = vz(prev) + abz * t;
                double dx = ex - px;
                double dy = ey - py;
                double dz = ez - pz;
                double hitR = SEA_SEED_HIT_RADIUS + e.m_20205_() * 0.5D;
                if (dx * dx + dy * dy + dz * dz <= hitR * hitR) {
                    bestEnemyT = t;
                    hitEnemy = e;
                }
            }
            double blockT = 2.0D;
            Vec3 blockHit = null;
            try {
                BlockHitResult bhr = server.m_45547_(new ClipContext(prev, cur,
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this.caster));
                if (bhr.m_6662_() == HitResult.Type.BLOCK) {
                    blockHit = bhr.m_82450_();
                    blockT = len2 <= 1.0E-9D ? 0.0D
                            : ((vx(blockHit) - vx(prev)) * abx + (vy(blockHit) - vy(prev)) * aby
                            + (vz(blockHit) - vz(prev)) * abz) / len2;
                    blockT = Math.max(0.0D, Math.min(1.0D, blockT));
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("AngelSpellSchool.seaClip", t);
            }
            if (hitEnemy != null && blockT > bestEnemyT) {
                double bx = hitEnemy.m_20185_();
                double by = hitEnemy.m_20186_() + hitEnemy.m_20206_() * 0.55D + 0.4D;
                double bz = hitEnemy.m_20189_();
                spawnBloom(server, bx, by, bz, 1.25D, false);
                onSeaCollisionSound(server, bx, by, bz);
                return true;
            }
            if (blockHit != null) {
                double bx = vx(blockHit);
                double by = vy(blockHit) + SEA_BLOOM_HEIGHT;
                double bz = vz(blockHit);
                spawnBloom(server, bx, by, bz, 1.15D, true);
                onSeaCollisionSound(server, bx, by, bz);
                return true;
            }
            return false;
        }

        private void onSeaCollisionSound(ServerLevel server, double x, double y, double z) {
            this.collisionHits++;
            if (this.collisionHits % 4 == 1) {
                sound(server, x, y, z, issSound("ice_impact", "block.glass.break"),
                        0.26F, 1.10F + (this.collisionHits % 3) * 0.04F);
            }
        }

        private void spawnBloom(ServerLevel server, double bx, double by, double bz,
                                double size, boolean trap) {
            // R1965：落地白莲大小逐朵随机（0.75~1.40 倍基础尺寸），错落有致；
            // 场次 seed + 序号确定性随机，同一片花海可复现。
            BeamRng sizeRng = new BeamRng(
                    this.seed * 7919L + this.bloomCount * 6151L + 37L);
            double bloomSize = size * (0.75D + 0.65D * sizeRng.next());
            int fxSeed = this.seed + this.bloomCount * 53 + 7;
            if (trap) {
                // R2074：地面小莲在主莲存在期间不自然消失；主莲消失后从内圈到外圈依次淡出。
                double rdx = bx - this.mainX;
                double rdz = bz - this.mainZ;
                double radial = Math.sqrt(rdx * rdx + rdz * rdz) / SEA_RAIN_RADIUS;
                radial = Math.max(0.0D, Math.min(1.0D, radial));
                int fadeStart = SEA_GROUND_FADE_START_TICK
                        + (int) Math.floor(radial * SEA_GROUND_FADE_SPAN_TICKS);
                int expireTick = Math.min(this.life,
                        fadeStart + SEA_GROUND_FADE_TICKS);
                // R2081：客户端 ImpactFx 的 age 从生成时刻起算，必须下发相对时长与相对淡出起点；
                // 之前下发的是法术绝对 age，导致主莲消失时服务端 FX_END 直接移除小莲，看不到淡出。
                double fadeDelaySec = Math.max(0.0D, (fadeStart - this.age) / 20.0D);
                double lifeSec = Math.max(0.05D, (expireTick - this.age) / 20.0D);
                if (fadeDelaySec > lifeSec - 0.05D) {
                    fadeDelaySec = Math.max(0.0D, lifeSec - 0.05D);
                }
                int trapId = AngelStateNetworking.newFxId();
                AngelStateNetworking.sendFxImpactTimed(server, trapId, bx, by, bz,
                        bloomSize, AngelStateNetworking.FX_STYLE_ANGEL_SEA_TRAP,
                        fxSeed, lifeSec, fadeDelaySec);
                this.blooms.add(new Bloom(bx, by, bz, Integer.MAX_VALUE, bloomSize,
                        fxSeed, true, trapId, fadeStart, expireTick));
            } else {
                this.blooms.add(new Bloom(bx, by, bz, this.age + SEA_PULSE_DELAY, bloomSize,
                        fxSeed, false, 0, 0, 0));
                impact(server, bx, by, bz, bloomSize,
                        AngelStateNetworking.FX_STYLE_ANGEL_SEA_LOTUS, fxSeed);
            }
            this.bloomCount++;
            if (this.bloomCount % 5 == 0) {
                sound(server, bx, by, bz, issSound("magic_spell_reverse_3", "entity.evoker.cast_spell"),
                        0.20F, 1.04F + (this.bloomCount % 5) * 0.04F);
            }
        }

        private void applySeaPulse(ServerLevel server, Bloom b) {
            damageSeaArea(server, b, true);
        }

        private void explodeSeaTrap(ServerLevel server, Bloom b) {
            AngelStateNetworking.sendFxEnd(server, b.trapImpactId,
                    b.x, b.y, b.z, 0, 0.0D);
            double fxRadius = Math.max(1.9D, b.size * 1.6D);
            impact(server, b.x, b.y, b.z, fxRadius,
                    AngelStateNetworking.FX_STYLE_ANGEL_SEA_LOTUS, b.fxSeed);
            sound(server, b.x, b.y, b.z, issSound("ice_impact", "block.glass.break"), 0.72F, 1.03F);
            damageSeaArea(server, b, false);
        }

        private void damageSeaArea(ServerLevel server, Bloom b, boolean cooldown) {
            // R1970/R1971：纵向范围取该朵白莲渲染底/顶，与客户端 FX_STYLE_ANGEL_SEA_LOTUS 一致。
            double bottomY = b.y - 0.85D;
            double topY = bottomY + fxSeaLotusTop(b.size);
            AABB box = new AABB(
                    b.x - SEA_PULSE_RADIUS, bottomY - 2.0D, b.z - SEA_PULSE_RADIUS,
                    b.x + SEA_PULSE_RADIUS, topY + 2.0D, b.z + SEA_PULSE_RADIUS);
            for (LivingEntity e : server.m_45976_(LivingEntity.class, box)) {
                if (e == this.caster || !e.m_6084_() || e.m_5833_()
                        || e instanceof ArmorStand
                        || MaidSpellCastCompat.skillFriendly(this.caster, e)) {
                    continue;
                }
                double dx = e.m_20185_() - b.x;
                double dz = e.m_20189_() - b.z;
                if (dx * dx + dz * dz > SEA_PULSE_RADIUS * SEA_PULSE_RADIUS) {
                    continue;
                }
                AABB eb = e.m_20191_();
                if (eb.f_82289_ > topY || eb.f_82292_ < bottomY) {
                    continue;
                }
                if (cooldown) {
                    int last = this.lastPulse.getOrDefault(e.m_19879_(), Integer.MIN_VALUE / 2);
                    if (this.age - last < SEA_PULSE_COOLDOWN) {
                        continue;
                    }
                    this.lastPulse.put(e.m_19879_(), this.age);
                }
                spellHurtPercent(this.caster, e, this.fraction, !cooldown);
            }
        }

        @Override
        void end(ServerLevel server) {
            for (Bloom b : this.blooms) {
                if (b.trap) {
                    AngelStateNetworking.sendFxEnd(server, b.trapImpactId,
                            b.x, b.y, b.z, 0, 0.0D);
                }
            }
            this.blooms.clear();
            super.end(server);
        }
    }
    private static final class LensVolleyField extends MaidSpellCastCompat.SkillField {
        static final class Blade {
            double x, y, z;
            final double vx, vy, vz;
            boolean dead;

            Blade(double x, double y, double z, double vx, double vy, double vz) {
                this.x = x;
                this.y = y;
                this.z = z;
                this.vx = vx;
                this.vy = vy;
                this.vz = vz;
            }
        }

        private final List<Blade> blades;
        private final double fraction;

        LensVolleyField(ServerLevel level, LivingEntity caster, int power, int life,
                        List<Blade> blades, double fraction) {
            super(level, caster, power, life);
            this.blades = blades;
            this.fraction = fraction;
        }

        @Override
        void tick(ServerLevel server) {
            for (Blade b : this.blades) {
                if (b.dead) {
                    continue;
                }
                double prevX = b.x;
                double prevY = b.y;
                double prevZ = b.z;
                b.x += b.vx * 0.5D;
                b.y += b.vy * 0.5D;
                b.z += b.vz * 0.5D;
                if (b.y < server.m_141937_() - 4 || b.y > server.m_141928_() + 4) {
                    b.dead = true;
                    continue;
                }
                LivingEntity hit = findLensHit(server, this.caster,
                        prevX, prevY, prevZ, b.x, b.y, b.z);
                if (hit != null) {
                    spellHurtPercent(this.caster, hit, this.fraction);
                    impact(server, b.x, b.y, b.z, 2.0D,
                            AngelStateNetworking.FX_STYLE_ANGEL_SHARD_BURST,
                            this.age + (int) (b.x * 7));
                    sound(server, b.x, b.y, b.z, issSound("ice_impact", "block.glass.break"),
                            0.38F + (this.age % 3) * 0.05F,
                            1.0F + (this.age % 3) * 0.07F);
                    b.dead = true;
                }
            }
            if (this.blades.stream().allMatch(b -> b.dead)) {
                this.done = true;
            }
        }

        private static LivingEntity findLensHit(ServerLevel server, LivingEntity caster,
                                                double ax, double ay, double az,
                                                double bx, double by, double bz) {
            double r = LENS_VOLLEY_HIT_RADIUS;
            AABB box = new AABB(
                    Math.min(ax, bx) - r, Math.min(ay, by) - r, Math.min(az, bz) - r,
                    Math.max(ax, bx) + r, Math.max(ay, by) + r, Math.max(az, bz) + r);
            LivingEntity best = null;
            double bestDist = r * r;
            for (LivingEntity e : server.m_45976_(
                LivingEntity.class, box)) {
                if (!e.m_6084_() || e instanceof ArmorStand
                        || MaidSpellCastCompat.skillFriendly(caster, e)) {
                    continue;
                }
                double d = bladeBoxDistSq(ax, ay, az, bx, by, bz, e.m_20191_());
                if (d <= bestDist) {
                    bestDist = d;
                    best = e;
                }
            }
            return best;
        }

        /** R1973：镜片单拍扫掠线段到实体包围盒的最近距离平方（5 点采样，步长 0.475×0.25 格）。 */
        private static double bladeBoxDistSq(double ax, double ay, double az,
                                             double bx, double by, double bz, AABB box) {
            double best = Double.MAX_VALUE;
            for (int i = 0; i <= 4; i++) {
                double t = i / 4.0D;
                double x = ax + (bx - ax) * t;
                double y = ay + (by - ay) * t;
                double z = az + (bz - az) * t;
                double dx = x < box.f_82288_ ? box.f_82288_ - x
                        : (x > box.f_82291_ ? x - box.f_82291_ : 0.0D);
                double dy = y < box.f_82289_ ? box.f_82289_ - y
                        : (y > box.f_82292_ ? y - box.f_82292_ : 0.0D);
                double dz = z < box.f_82290_ ? box.f_82290_ - z
                        : (z > box.f_82293_ ? z - box.f_82293_ : 0.0D);
                double d = dx * dx + dy * dy + dz * dz;
                if (d < best) {
                    best = d;
                }
            }
            return best;
        }
    }
}
