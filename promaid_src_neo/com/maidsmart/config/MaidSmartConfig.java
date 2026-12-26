package com.maidsmart.config;

import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;

/**
 * Promaid 全模组配置（早期内部，COMMON——客户端/服务端都可读）。
 * 6 个 section：build（建造）/ mine（挖矿）/ memory（AI 记忆）/ dialogue（对话提示）/
 * combat（战斗自保）/ misc（杂项）。
 * 所有项带 .translation("config.promaid.*")，配置面板（PromaidConfigScreen）按 key 显示中文。
 * 面板保存时 SPEC.save() 写 config/promaid-common.toml；运行时 .set() 热更新（内存立即生效）。
 */
public final class MaidSmartConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    private static final ModConfigSpec.Builder INTERNAL = new ModConfigSpec.Builder();
    /** R1528：客户端专属配置（专用服务器不加载本节）——天使粒子百分比。 */
    private static final ModConfigSpec.Builder CLIENT = new ModConfigSpec.Builder();
    public static final ModConfigSpec CLIENT_SPEC;
    public static final ModConfigSpec.IntValue ANGEL_PARTICLE_PERCENT;

    // ================= 建造 =================
    public static final ModConfigSpec.ConfigValue<String> BUILD_SPEED_TIER;
    public static final ModConfigSpec.BooleanValue BUILD_TURBO;
/** 早期内部五百五十七：建造默认速度迁移标记（内部，一次性） */
public static final ModConfigSpec.BooleanValue BUILD_SPEED_MIGRATED;
/** 早期内部五百六十二：排班活动半径默认迁移标记（内部，一次性） */
public static final ModConfigSpec.BooleanValue SCHEDULE_RANGE_MIGRATED;
/** 早期内部六百二十：散步速度倍率默认迁移标记（0.7 → 0.4，内部，一次性） */
public static final ModConfigSpec.BooleanValue STROLL_SPEED_MIGRATED;
/** 早期内部六百八十二：扫帚接敌爬升高度默认迁移标记（10 → 15，内部，一次性） */
    public static final ModConfigSpec.BooleanValue BROOM_CLIMB_MIGRATED;
    /** 【早期内部六百八十六】接敌爬升高度默认 15 → 12 的一次性迁移标记 */
    public static final ModConfigSpec.BooleanValue BROOM_CLIMB_12_MIGRATED;
    /** 【早期内部八百八十二·TD-08】巡逻总开关从撞键的 broom.enable 拆到 broom.patrolEnable 的一次性迁移标记 */
    public static final ModConfigSpec.BooleanValue PATROL_ENABLE_MIGRATED;
    /**
     * 【早期内部七百二十七·点1】骑飞行载具的 airAlt 语义变更迁移标记（"爬到敌上 15 格" → "离地 3 格"）。
     *
     * <p>语义变了，而老档 toml 里存着的是旧默认 15——不迁的话她会离地 15 格悬停（玩家要的是 3）。
     * 判据与扫帚那两次同款：**只有还停在旧默认 15 的档**才搬到 3，玩家自己调过的别的值一律不碰。
     */
    public static final ModConfigSpec.BooleanValue AIR_ALT_MIGRATED;
    /**
     * 【早期内部七百二十八】盘旋半径默认 6 → 4 的一次性迁移标记。
     *
     * <p>727 那份 jar 已经部署到过 1.21.1 实例，玩家档里可能落下 `orbitRadius = 6`（727 的默认）。
     * 728 收到 4——不迁的话"缩小绕圈半径"对老档不生效。判据与前几次同款：**只有还停在
     * 旧默认 6 的档**才搬到 4，玩家自己调过的值一律不碰。
     */
    public static final ModConfigSpec.BooleanValue ORBIT_RADIUS_MIGRATED;
    /**
     * 【早期内部九百八十九】TNT 追踪时长默认 10 → 20（0.5 秒 → 1 秒）的一次性迁移标记。
     *
     * <p>老档 toml 里存着 10（早期内部五百九十一 留下的默认），不迁的话"追踪久一点、别再扔偏"
     * 对老档不生效。判据与前几次同款：**只有还停在旧默认 10 的档**才搬到 20。
     */
    public static final ModConfigSpec.BooleanValue TNT_TRACK_20_MIGRATED;
/** 早期内部六百八十一：默认值修复迁移标记（把 679 误当默认的 12 项搬回真默认；内部，一次性） */
public static final ModConfigSpec.BooleanValue DEFAULT_REPAIR_MIGRATED;
    /** R1125：自动收集默认关闭 → 开启的迁移标记（内部，一次性） */
    public static final ModConfigSpec.BooleanValue AUTO_COLLECT_ON_MIGRATED;
    public static final ModConfigSpec.IntValue BUILD_GLOBAL_QUOTA;
    public static final ModConfigSpec.IntValue BUILD_MAX_FORCE_CHUNKS;
    public static final ModConfigSpec.IntValue BUILD_MAX_BLOCKS;
    public static final ModConfigSpec.IntValue BUILD_MAX_RANGE;
    public static final ModConfigSpec.IntValue BUILD_MAX_HEIGHT;
    public static final ModConfigSpec.IntValue BUILD_DESIGN_MAX_BLOCKS;
    public static final ModConfigSpec.IntValue BUILD_STRUCTURE_MAX_BLOCKS;
    public static final ModConfigSpec.IntValue BUILD_MAX_MAIDS;
    public static final ModConfigSpec.BooleanValue BUILD_ORIGIN_PLAYER;
    /** 早期内部：指标石（临时蓝图制作器）总开关 */
    public static final ModConfigSpec.BooleanValue BUILD_INDEX_STONE;
    /**
     * 早期内部八百零三：建造不强制 home 模式 + 禁非玩家意愿的自动传送（默认开）。
     * <p>详见 {@code MaidBuildBehavior.homeInert} 与 {@code start/stop} 的注释。
     */
    public static final ModConfigSpec.BooleanValue BUILD_NO_FORCE_HOME;
    /** 【R1217】图纸实体落位上限（0 = 不放） */
    public static final ModConfigSpec.IntValue BUILD_MAX_ENTITIES;
    /** 【R1217】保留图纸内的容器内容与装备（默认开） */
    public static final ModConfigSpec.BooleanValue BUILD_KEEP_BLUEPRINT_CONTENTS;
/** 早期内部五百八十五（issue #15）：图纸流体保留档位 auto/always/never */
public static final ModConfigSpec.ConfigValue<String> BUILD_KEEP_FLUIDS;
/** 早期内部五百八十六（issue #14）：缺料同类宽松档位 off/machine/always */
public static final ModConfigSpec.ConfigValue<String> BUILD_LOOSE_MATERIALS;
// 早期内部：TNT 点火保护期（秒）——建造期/完工激活期/宽限期压制一切 TNT 点火
public static final ModConfigSpec.IntValue BUILD_TNT_IGNITION_GRACE;
/** 【R1215】完工校验：逐格比对终态，只修和图纸不一致的格子（默认开，不再整片重放） */
public static final ModConfigSpec.BooleanValue BUILD_SNAP_FINISH;
/** 早期内部八十二：蓝图投影预览——区块显示时叠加半透明幽灵方块轮廓（确认朝向/形状） */
public static final ModConfigSpec.BooleanValue BUILD_PROJECTION;
/** 早期内部五百五十三③：建造缺料时从区块内容器取料 */
public static final ModConfigSpec.BooleanValue BUILD_FETCH_FROM_CHESTS;
/** 早期内部五百五十三③：取料扫描在区块外再外扩的格数 */
public static final ModConfigSpec.IntValue BUILD_CHEST_SEARCH_MARGIN;
/** 早期内部五百五十三③：每趟每格容器取多少个 */
public static final ModConfigSpec.IntValue BUILD_CHEST_FETCH_PER_TAKE;
/** 早期内部五百五十三③：两趟取料之间的最短间隔（tick） */
public static final ModConfigSpec.IntValue BUILD_CHEST_FETCH_COOLDOWN;
    // 早期内部：缺料自动替代（先同族后自定义；按高度分类的三张自定义表）
    public static final ModConfigSpec.BooleanValue BUILD_ALT_ENABLED;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BUILD_ALT_SLABS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BUILD_ALT_BLOCKS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BUILD_ALT_TALLS;
    /** 早期内部：横两格（床）替代品表 */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BUILD_ALT_WIDES;
    /** 早期内部：无碰撞方块替代品表 */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BUILD_ALT_NOCLIPS;
    /** 早期内部：以下把模组其余硬编码数值全部纳入面板（要求"所有数值都可调"） */
    public static final ModConfigSpec.IntValue BUILD_STALL_INTERVAL;
    public static final ModConfigSpec.IntValue BUILD_LOOKAHEAD;
    public static final ModConfigSpec.IntValue BUILD_DEFERRED_SCAN_CAP;
    public static final ModConfigSpec.IntValue BUILD_STRUCTURE_MAX_VOLUME;

    // ================= 饰品「大运」（早期内部八百零四） =================
    /** 总开关：鞘翅飞行中 5×5×5 开路（女仆空袭 / 玩家 饰品栏外模 佩戴） */
    public static final ModConfigSpec.BooleanValue DAYUN_ENABLE;
    /** 玩家侧开关（自己 饰品栏外模 戴着「大运」，滑翔时同样开路） */
    public static final ModConfigSpec.BooleanValue DAYUN_PLAYER_ENABLE;
    /** 硬度上限：只清硬度 < 此值的方块（默认 50 = 黑曜石，即"硬度≥黑曜石不清"） */
    public static final ModConfigSpec.DoubleValue DAYUN_MAX_HARDNESS;
    /** 容器安全：带方块实体的一律跳过（不掉自家箱子） */
    public static final ModConfigSpec.BooleanValue DAYUN_SKIP_CONTAINERS;
    /** 是否掉落（关 = 直接消失，纯清场） */
    public static final ModConfigSpec.BooleanValue DAYUN_DROP_ITEMS;
    /** 破坏时是否播放原版「方块被破坏」粒子+音效（早期内部八百一十，默认开） */
    public static final ModConfigSpec.BooleanValue DAYUN_BREAK_PARTICLES;
    /** 【R1105】破坏粒子/音效每 tick 上限开关（默认开） */
    public static final ModConfigSpec.BooleanValue DAYUN_PARTICLE_LIMIT;
    /** 【R1105】每 tick 最多触发多少次破坏粒子/音效（默认 16） */
    public static final ModConfigSpec.IntValue DAYUN_PARTICLE_CAP;
    /** 单 tick 破坏上限（性能闸） */
    public static final ModConfigSpec.IntValue DAYUN_MAX_PER_TICK;
    /** 早期内部八百一十三：破坏范围（立方体边长，格）——5 = 5×5×5，偶数自动进一位 */
    public static final ModConfigSpec.IntValue DAYUN_RANGE;

    // ---- 早期内部八百零五：BGM 与穿墙锁敌 ----
    /** 佩戴「大运」鞘翅飞行时播放的 BGM 曲目（1 或 2；0 = 关） */
    public static final ModConfigSpec.IntValue DAYUN_BGM;
    /** 女仆佩戴「大运」后是否可穿墙锁敌（不可破坏的方块不穿） */
    public static final ModConfigSpec.BooleanValue DAYUN_WALL_PHASE;
    /** 佩戴「大运」者鞘翅滑翔时免疫冲撞伤害（原版 fly_into_wall） */
    public static final ModConfigSpec.BooleanValue DAYUN_NO_WALL_DAMAGE;

    // ---- 早期内部九百〇六：撞击（伤害 + 击飞按速度） ----
    /** 撞击伤害开关（默认开，随 DIY 关） */
    public static final ModConfigSpec.BooleanValue DAYUN_SMASH;
    /** 撞击伤害·每格速度（与鞘翅同款速度伤害取较高者，上限 40） */
    public static final ModConfigSpec.DoubleValue DAYUN_SMASH_DAMAGE;
    /** 撞击击飞·每格速度（以佩戴者为圆心的 TNT 式径向击飞，上限 16） */
    public static final ModConfigSpec.DoubleValue DAYUN_SMASH_KNOCKBACK;
    public static final ModConfigSpec.BooleanValue DAYUN_FLIGHT_SPEED;
    public static final ModConfigSpec.BooleanValue DAYUN_FLIGHT_SPEED_UNCAPPED;
    public static final ModConfigSpec.DoubleValue DAYUN_FLIGHT_SPEED_GAIN;

    // ================= 挖矿 =================
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MINE_ORE_VALUES;
    /** 早期内部b：额外可挖穿方块（障碍物名单，path 名如 oak_log；面板挖矿-障碍物管理） */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MINE_BREAKABLES;
    /** 早期内部：已取消挖穿的内置障碍物（排除名单，path 名如 stone；默认空=全开） */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MINE_DISABLED_BREAKABLES;
    public static final ModConfigSpec.IntValue MINE_SEARCH_RADIUS;
    public static final ModConfigSpec.IntValue MINE_DOWN_RANGE;
    public static final ModConfigSpec.IntValue MINE_UP_RANGE;
    public static final ModConfigSpec.IntValue MINE_BREAK_BUDGET;
    public static final ModConfigSpec.DoubleValue MINE_SPEED_FACTOR;
    public static final ModConfigSpec.DoubleValue MINE_MOVE_SPEED;
    public static final ModConfigSpec.IntValue MINE_JUNK_KEEP;
    public static final ModConfigSpec.IntValue MINE_PLACED_LIFETIME;
    public static final ModConfigSpec.BooleanValue MINE_SOFT_NO_DURABILITY;
    public static final ModConfigSpec.BooleanValue MINE_PILLAR_GUARD;
    public static final ModConfigSpec.BooleanValue MINE_HARD_BLOCK_REPORT;
    // 早期内部：挖矿剩余数值（锚点/超时/距离/节奏/播报）
    // 早期内部：透视感知开关（默认关——关闭后仅发现视线无阻的矿物，见 hasClearSight）
    public static final ModConfigSpec.BooleanValue MINE_SEEK_THROUGH_WALLS;
    public static final ModConfigSpec.IntValue MINE_ANCHOR_TIMEOUT;
    public static final ModConfigSpec.IntValue MINE_RELOCATE_THROTTLE;
    public static final ModConfigSpec.DoubleValue MINE_REACH;
    public static final ModConfigSpec.IntValue MINE_PILLAR_COOLDOWN;
    public static final ModConfigSpec.IntValue MINE_JUNK_CHECK_INTERVAL;
    public static final ModConfigSpec.IntValue MINE_SKIP_REPORT_INTERVAL;
    /** 早期内部九百七十七：挖矿/伐木确认无目标后的静默闲逛时长（秒）——见 MaidWorkBehavior.startIdlePause */
    public static final ModConfigSpec.IntValue MINE_NO_TARGET_PAUSE;
    // 早期内部：进阶挖矿——连锁采集 / 自动收集（自动收集默认开启）
    public static final ModConfigSpec.BooleanValue MINE_CHAIN_MINING;
    public static final ModConfigSpec.BooleanValue MINE_AUTO_COLLECT;
    public static final ModConfigSpec.IntValue MINE_HARD_TIMEOUT;
    // 早期内部：连锁采集数量上限
    public static final ModConfigSpec.IntValue MINE_CHAIN_LIMIT;
    /** 早期内部七百一十七【issue #29】：连锁采集每块都消耗耐久（默认关=整串只扣 1 点） */
    public static final ModConfigSpec.BooleanValue MINE_CHAIN_FULL_DURABILITY;
    // 早期内部一百五十六：骑乘中禁止搭方块（扫帚上挖矿不再垫方块）
    public static final ModConfigSpec.BooleanValue MINE_RIDE_NO_PILLAR;
    /** R1115：挖矿/伐木搭方块总开关（默认开）——见 {@code MaidWorkBehavior#takeBuildBlock} */
    public static final ModConfigSpec.BooleanValue MINE_PILLAR_ENABLED;
    /** 早期内部八百六十九【没镐不启动，对齐参考 mod 官方流程图】：手+背包一把镐都没有时挖矿任务不启动 */
    public static final ModConfigSpec.BooleanValue MINE_REQUIRE_PICK;

    // ================= 伐木（早期内部，克隆挖矿；障碍物两名单与挖矿共享） =================
    public static final ModConfigSpec.ConfigValue<List<? extends String>> WOOD_VALUES;
    public static final ModConfigSpec.IntValue WOOD_SEARCH_RADIUS;
    public static final ModConfigSpec.IntValue WOOD_DOWN_RANGE;
    public static final ModConfigSpec.IntValue WOOD_UP_RANGE;
    public static final ModConfigSpec.IntValue WOOD_BREAK_BUDGET;
    public static final ModConfigSpec.DoubleValue WOOD_SPEED_FACTOR;
    public static final ModConfigSpec.DoubleValue WOOD_MOVE_SPEED;
    public static final ModConfigSpec.IntValue WOOD_JUNK_KEEP;
    public static final ModConfigSpec.IntValue WOOD_PLACED_LIFETIME;
    public static final ModConfigSpec.BooleanValue WOOD_SOFT_NO_DURABILITY;
    public static final ModConfigSpec.BooleanValue WOOD_PILLAR_GUARD;
    public static final ModConfigSpec.BooleanValue WOOD_HARD_BLOCK_REPORT;
    public static final ModConfigSpec.BooleanValue WOOD_SEEK_THROUGH_WALLS;
    public static final ModConfigSpec.IntValue WOOD_ANCHOR_TIMEOUT;
    public static final ModConfigSpec.IntValue WOOD_RELOCATE_THROTTLE;
    public static final ModConfigSpec.DoubleValue WOOD_REACH;
    public static final ModConfigSpec.IntValue WOOD_PILLAR_COOLDOWN;
    public static final ModConfigSpec.IntValue WOOD_JUNK_CHECK_INTERVAL;
    public static final ModConfigSpec.IntValue WOOD_SKIP_REPORT_INTERVAL;
    public static final ModConfigSpec.BooleanValue WOOD_CHAIN_MINING;
    public static final ModConfigSpec.BooleanValue WOOD_AUTO_COLLECT;
    public static final ModConfigSpec.BooleanValue WOOD_NO_PICKUP;
    public static final ModConfigSpec.IntValue WOOD_HARD_TIMEOUT;
    public static final ModConfigSpec.IntValue WOOD_CHAIN_LIMIT;
    public static final ModConfigSpec.BooleanValue WOOD_LEAVES_CLEAR;
    /** 早期内部二百二十八/二百二十九：随手种树总开关（伐木面板可调，默认开） */
    public static final ModConfigSpec.BooleanValue WOOD_PLANT_SAPLING_ENABLED;
    /** 早期内部二百二十八：随手种树冷却（伐木面板可调，默认 100 tick = 5 秒） */
    public static final ModConfigSpec.IntValue WOOD_PLANT_SAPLING_COOLDOWN;

    // ================= Promaid AI 总开关 =================
    /** Promaid 全部 AI 功能的总开关（女仆框架 自带 AI 与其他模组不受影响；R1876 起默认关） */
    public static final ModConfigSpec.BooleanValue AI_ENABLE;
    /** R1876：AI 总开关默认开 → 关的一次性迁移标记（内部，一次性） */
    public static final ModConfigSpec.BooleanValue AI_ENABLE_OFF_MIGRATED;
    /** R1880：白心数值默认调整（4~9 段 16→20、补给 300→200 tick）的一次性迁移标记（内部）。 */
    public static final ModConfigSpec.BooleanValue ANGEL_WHITE_HEART_TUNING_MIGRATED;
    /** R1883：第 4 段白心改回 10 点（加量起始段 4→5）的一次性迁移标记（内部）。 */
    public static final ModConfigSpec.BooleanValue ANGEL_DUEL_PHASE4_MIGRATED;
    /** R1938：默认白心减半（10→5 点、20→10 点）的一次性迁移标记（内部）。 */
    public static final ModConfigSpec.BooleanValue ANGEL_DUEL_ABSORB_HALVED_MIGRATED;

    // ================= 天使数值（R1877） =================
    public static final ModConfigSpec.DoubleValue ANGEL_HEALTH;
    public static final ModConfigSpec.DoubleValue ANGEL_ARMOR;
    public static final ModConfigSpec.DoubleValue ANGEL_MAX_HIT_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_DYNAMIC_REDUCTION_PER_HIT;
    public static final ModConfigSpec.DoubleValue ANGEL_DYNAMIC_REDUCTION_MAX;
    public static final ModConfigSpec.IntValue ANGEL_DYNAMIC_REDUCTION_WINDOW_TICKS;
    public static final ModConfigSpec.DoubleValue ANGEL_DYNAMIC_REDUCTION_MIN_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_RANGED_PROTECTION_RANGE;
    public static final ModConfigSpec.DoubleValue ANGEL_RANGED_PROTECTION_FULL_RANGE;
    public static final ModConfigSpec.DoubleValue ANGEL_GUN_DAMAGE_TAKE;
    public static final ModConfigSpec.BooleanValue ANGEL_TRUE_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_DAMAGE_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue ANGEL_MELEE_DAMAGE_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_DAMAGE_MULTIPLIER;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_METEOR_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_SHELL_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_TORNADO_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_OVERDRIVE_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_FOXFIRE_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_ORB_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_WILD_ORB_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_LIGHTNING_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_COUNTER_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SKILL_ORB_SELF_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_ANGEL_TORNADO_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_PLAYER_TORNADO_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_ANGEL_METEOR_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_PLAYER_METEOR_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_ANGEL_LIGHTNING_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_PLAYER_LIGHTNING_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_ANGEL_WIND_SPIRIT_DAMAGE;
    public static final ModConfigSpec.DoubleValue ANGEL_SPELL_PLAYER_WIND_SPIRIT_DAMAGE;
    public static final ModConfigSpec.BooleanValue ANGEL_DUEL_ABSORB_ENABLE;
    public static final ModConfigSpec.DoubleValue ANGEL_DUEL_ABSORB_POINTS;
    public static final ModConfigSpec.DoubleValue ANGEL_DUEL_ABSORB_POINTS_LATE;
    public static final ModConfigSpec.IntValue ANGEL_DUEL_ABSORB_LATE_PHASE;
    public static final ModConfigSpec.IntValue ANGEL_DUEL_ABSORB_INTERVAL_TICKS;
    public static final ModConfigSpec.BooleanValue ANGEL_SHIELD_BREAK_ENABLE;
    public static final ModConfigSpec.IntValue ANGEL_SHIELD_BREAK_PHASE_MIN;
    public static final ModConfigSpec.IntValue ANGEL_SHIELD_BREAK_PHASE_MAX;
    public static final ModConfigSpec.IntValue ANGEL_SHIELD_BREAK_BLOCKS;
    public static final ModConfigSpec.IntValue ANGEL_SHIELD_BREAK_COOLDOWN_TICKS;
    public static final ModConfigSpec.IntValue ANGEL_UNITY_FINALE_TICKS;
    public static final ModConfigSpec.BooleanValue ANGEL_SPELL_SCHOOL_ENABLE;

    // ================= AI 记忆 =================
    public static final ModConfigSpec.BooleanValue MEMORY_ENABLE;
    public static final ModConfigSpec.IntValue MEMORY_EXTRACT_THRESHOLD;
    public static final ModConfigSpec.IntValue MEMORY_MAX_ENTRIES;
    public static final ModConfigSpec.IntValue MEMORY_PROMPT_TOP_N;
    public static final ModConfigSpec.IntValue MEMORY_MAX_MESSAGE_CHARS;
    /** R1049：记忆长度默认值整体上调的一次性迁移标记（内部） */
    public static final ModConfigSpec.BooleanValue MEMORY_LENGTH_MIGRATED;
    // 早期内部：记忆子功能精准开关（接更强 agent 时可单独关闭让位）
    public static final ModConfigSpec.BooleanValue MEMORY_RELATION_INJECT;
    public static final ModConfigSpec.BooleanValue MEMORY_CONFLICT_OVERRIDE;
    public static final ModConfigSpec.BooleanValue MEMORY_CORE_FOLD;
    public static final ModConfigSpec.BooleanValue MEMORY_WORKING_NOTE;
    /**
     * 早期内部【未完成的事】（默认开，移植自 法术类 的事件「终止」标记）：
     * 提取时给"明显还没完"的事件打 {@code open:1}，本项控制把这批事件单独注入对话
     * （渲染成「她记挂着的事」那一段）——她才能主动接上"上次那件事怎么样了"。
     */
    public static final ModConfigSpec.BooleanValue MEMORY_OPEN_EVENTS;
    // 早期内部：记忆剩余数值（调度/投影/超时/检索/衰减）
    public static final ModConfigSpec.IntValue MEMORY_SCAN_INTERVAL;
    public static final ModConfigSpec.IntValue MEMORY_PROJECTION_CHARS;
    public static final ModConfigSpec.IntValue MEMORY_EXTRACT_TIMEOUT_MIN;
    public static final ModConfigSpec.DoubleValue MEMORY_RRF_K;
    public static final ModConfigSpec.IntValue MEMORY_DECAY_DAYS;
    public static final ModConfigSpec.IntValue MEMORY_DECAY_SALIENCE;
    // 早期内部：记忆防抖写盘（主动会话记忆主题注入已废弃，见 早期内部）
    public static final ModConfigSpec.BooleanValue MEMORY_LAZY_SAVE;
    // 早期内部：记忆维护周期（定期固化/衰减/关系置信度衰减/error_mark 传播）
    public static final ModConfigSpec.IntValue MEMORY_MAINTENANCE_MIN;
    public static final ModConfigSpec.IntValue MEMORY_RELATION_DECAY_DAYS;
    // 早期内部：记忆独立 API（留空 = 跟随 女仆框架 女仆当前 LLM 站点配置）
    public static final ModConfigSpec.ConfigValue<String> MEMORY_API_URL;
    public static final ModConfigSpec.ConfigValue<String> MEMORY_API_KEY;
    public static final ModConfigSpec.ConfigValue<String> MEMORY_API_MODEL;
    /** 多级记忆索引（日/3日/周/月日记式摘要，移植自 法术类 MemoryArchiver） */
    public static final ModConfigSpec.BooleanValue MEMORY_INDEX_ENABLE;
    /** 睡一觉自动处理：玩家睡醒后强制归档当日记忆（生成日级日记索引 + 短期→长期转移） */
    public static final ModConfigSpec.BooleanValue MEMORY_INDEX_ON_SLEEP;
    /** 会话收尾归档：玩家登出（真人睡觉/结束一天）时收尾当日记忆，下次进游戏补完成 */
    public static final ModConfigSpec.BooleanValue MEMORY_INDEX_ON_LOGOUT;
    /** 月级索引按重要度保留的最大事件数 */
    public static final ModConfigSpec.IntValue MEMORY_INDEX_MONTH_TOP_N;
    /** 单次索引喂给 LLM 的事件数上限（超出按重要度裁剪——上下文长度管理） */
    public static final ModConfigSpec.IntValue MEMORY_INDEX_MAX_EVENTS;
    /** 短期→长期转移阈值（游戏日）：关联簇内全部段落超过该年龄才整簇转移 */
    public static final ModConfigSpec.IntValue MEMORY_SHORT_TERM_DAYS;
    // 早期内部：记忆升级（借鉴 maidsoulcore）——情绪快照 / 人格种子 / 每日关心点 / 双 agent 提取
    public static final ModConfigSpec.BooleanValue MEMORY_AFFECT_SNAPSHOT;
    public static final ModConfigSpec.BooleanValue MEMORY_PERSONA;
    public static final ModConfigSpec.BooleanValue MEMORY_CARE_POINTS;
    public static final ModConfigSpec.BooleanValue MEMORY_DUAL_AGENT;
    // 早期内部：人设统一（女仆框架 已有人设时人格块降级为补充）
    public static final ModConfigSpec.BooleanValue MEMORY_PERSONA_UNIFY;
    // ===== 早期内部八百二十九c：移植 maidsoulcore v3 检索能力 =====
    public static final ModConfigSpec.BooleanValue MEMORY_RECALL_GATE;
    public static final ModConfigSpec.IntValue MEMORY_RECALL_MIN_INTERVAL;
    public static final ModConfigSpec.IntValue MEMORY_RECALL_MIN_MESSAGES;
    public static final ModConfigSpec.IntValue MEMORY_RECALL_CACHE_TTL;
    public static final ModConfigSpec.BooleanValue MEMORY_GRAPH_ENABLE;
    public static final ModConfigSpec.IntValue MEMORY_GRAPH_HOPS;
    public static final ModConfigSpec.BooleanValue MEMORY_TEMPORAL_ENABLE;
    public static final ModConfigSpec.BooleanValue MEMORY_PROFILE_ITEMS;
    public static final ModConfigSpec.BooleanValue MEMORY_SNAPSHOT_ENABLE;
    public static final ModConfigSpec.IntValue MEMORY_SNAPSHOT_EVERY_N;
    public static final ModConfigSpec.BooleanValue MEMORY_CONTINUITY_ENABLE;
    public static final ModConfigSpec.BooleanValue MEMORY_EVENT_POLICY;
    public static final ModConfigSpec.BooleanValue MEMORY_AUDIT_ENABLE;
    public static final ModConfigSpec.BooleanValue MEMORY_VECTOR_ENABLE;
    public static final ModConfigSpec.ConfigValue<String> MEMORY_EMBED_URL;
    public static final ModConfigSpec.ConfigValue<String> MEMORY_EMBED_KEY;
    public static final ModConfigSpec.ConfigValue<String> MEMORY_EMBED_MODEL;
    public static final ModConfigSpec.IntValue MEMORY_EMBED_DIM;
    public static final ModConfigSpec.IntValue MEMORY_EMBED_TIMEOUT_MS;
    public static final ModConfigSpec.IntValue MEMORY_EMBED_BATCH;

    // ================= 对话与提示 =================
    public static final ModConfigSpec.BooleanValue DIALOGUE_ENABLE;
    public static final ModConfigSpec.BooleanValue DIALOGUE_STATUS_REPORTER;
    public static final ModConfigSpec.IntValue DIALOGUE_REPORT_INTERVAL;
    public static final ModConfigSpec.IntValue DIALOGUE_REPORT_RADIUS;
    public static final ModConfigSpec.BooleanValue DIALOGUE_PROACTIVE;
    public static final ModConfigSpec.IntValue DIALOGUE_PROACTIVE_COOLDOWN;
    public static final ModConfigSpec.IntValue DIALOGUE_PROACTIVE_DAILY;
    // 早期内部一百九十四：击杀邀功对话开关（默认关——反馈击杀日志时刻刷屏）
    public static final ModConfigSpec.BooleanValue DIALOGUE_PROACTIVE_KILL;
    public static final ModConfigSpec.BooleanValue DIALOGUE_AUTONOMOUS;
    public static final ModConfigSpec.IntValue DIALOGUE_AUTONOMOUS_COOLDOWN;
    public static final ModConfigSpec.IntValue DIALOGUE_AUTONOMOUS_DAILY;
    public static final ModConfigSpec.IntValue DIALOGUE_API_DAILY_LIMIT;
    // 早期内部：对话/自主决策剩余数值
    public static final ModConfigSpec.IntValue DIALOGUE_REPORT_CHECK;
    public static final ModConfigSpec.IntValue DIALOGUE_PROACTIVE_SCAN;
    public static final ModConfigSpec.IntValue DIALOGUE_PROACTIVE_LOW_HP;
    public static final ModConfigSpec.IntValue DIALOGUE_PROACTIVE_EVENT_CD;
    public static final ModConfigSpec.IntValue DIALOGUE_AUTO_SCAN;
    public static final ModConfigSpec.IntValue DIALOGUE_AUTO_OWNER_RANGE;
    public static final ModConfigSpec.IntValue DIALOGUE_AUTO_DAY_START;
    public static final ModConfigSpec.IntValue DIALOGUE_AUTO_DAY_END;
    // 早期内部：主动对话 7 阶段状态机配置
    public static final ModConfigSpec.IntValue DIALOGUE_PROACTIVE_MAX_REPLIES;
    public static final ModConfigSpec.IntValue DIALOGUE_PROACTIVE_IDLE_MIN;
    public static final ModConfigSpec.BooleanValue DIALOGUE_REPLY_FEEDBACK;
    public static final ModConfigSpec.IntValue DIALOGUE_TOPIC_BACKOFF_MIN;
    // 对话输出语言（留空/auto = 跟随玩家客户端语言，默认；非空才强制）
    public static final ModConfigSpec.ConfigValue<String> DIALOGUE_OUTPUT_LANGUAGE;
    /** 【R1179】自定义对话：女仆对玩家的称呼（默认「主人」） */
    public static final ModConfigSpec.ConfigValue<String> DIALOGUE_ADDRESS;
    // 早期内部b：对话输出语言检测（LLM 回复非设定语言时丢弃并提示）
    public static final ModConfigSpec.BooleanValue DIALOGUE_LANG_CHECK;
    // 早期内部：感知（快照对比检测）
    public static final ModConfigSpec.BooleanValue PERCEPTION_ENABLE;
    public static final ModConfigSpec.BooleanValue PERCEPTION_HOSTILE;
    public static final ModConfigSpec.BooleanValue PERCEPTION_OWNER;
    public static final ModConfigSpec.BooleanValue PERCEPTION_WEATHER;
    // 早期内部：感知数值（扫描/限频/阈值/注视角度）
    public static final ModConfigSpec.IntValue PERCEPTION_SCAN_INTERVAL;
    public static final ModConfigSpec.IntValue PERCEPTION_EVENT_COOLDOWN;
    /** 早期内部：敌对感知显示单独限频（秒）——检测照常，仅显示降频 */
    public static final ModConfigSpec.IntValue PERCEPTION_HOSTILE_SHOW_COOLDOWN;
    public static final ModConfigSpec.IntValue PERCEPTION_OWNER_LOW_HEALTH;
    public static final ModConfigSpec.IntValue PERCEPTION_LOOK_TICKS;
    public static final ModConfigSpec.DoubleValue PERCEPTION_LOOK_ENTER_DEG;
    public static final ModConfigSpec.DoubleValue PERCEPTION_LOOK_EXIT_DEG;
    /** 早期内部八百二十五："主人一直在看着我…"语音/气泡的【每只女仆】触发间隔（秒） */
    public static final ModConfigSpec.IntValue PERCEPTION_LOOK_COOLDOWN;
    // 早期内部：情绪（PAD 情绪层）
    public static final ModConfigSpec.BooleanValue AFFECT_ENABLE;
    public static final ModConfigSpec.BooleanValue AFFECT_INJECT;
    // 早期内部：情绪静默恢复间隔
    public static final ModConfigSpec.IntValue AFFECT_RECOVER_INTERVAL;
    // 早期内部：AI 工具
    public static final ModConfigSpec.BooleanValue AITOOLS_ENABLE;
    public static final ModConfigSpec.BooleanValue TOOL_REMEMBER;
    public static final ModConfigSpec.BooleanValue TOOL_WORKING_NOTE;
    // 早期内部：新 AI 工具（帮主人做事）
    public static final ModConfigSpec.BooleanValue TOOL_CRAFT;
    public static final ModConfigSpec.BooleanValue TOOL_PLACE;
    // 早期内部：感知查询工具（先查后做：look_around/terrain/build_site/inspect/scanblock/scanentity）
    public static final ModConfigSpec.BooleanValue TOOL_PERCEPTION;
    // 早期内部：工作清单注入（query_todo/build_need：任务计划与缺料查询闭环）
    public static final ModConfigSpec.BooleanValue TOOL_WORK_LIST;
    // 早期内部：查看主人物品栏工具（只读查询主人背包）
    public static final ModConfigSpec.BooleanValue TOOL_OWNER_INVENTORY;
    // 早期内部五百七十八：指挥三件套（切任务 / 空袭 / 工位）+ 状态自检
    public static final ModConfigSpec.BooleanValue TOOL_SWITCH_TASK;
    public static final ModConfigSpec.BooleanValue TOOL_AIR_RAID;
    public static final ModConfigSpec.BooleanValue TOOL_WORK_AREA;
    public static final ModConfigSpec.BooleanValue TOOL_READINESS;

    // ================= 战斗与自保 =================
    /** 环境自保总闸（旧字段名沿用：TOML 键 selfPreserve 兼容旧配置） */
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE;
    /** 低血自保总闸（默认关） */
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_LOW_HP;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_LOW_HP_HEAL;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_LOW_HP_PILLAR;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_LOW_HP_FLEE;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_LOW_HP_TELEPORT;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_ENV_LAVA;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_ENV_FIRE_RESCUE;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_ENV_FIRE_PANIC;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_ENV_DROWN;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_ENV_SUFFOCATE;
    public static final ModConfigSpec.IntValue COMBAT_SUFFOCATE_HITS;
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_PRESERVE_ENV_DAMAGE_CELL;
    public static final ModConfigSpec.DoubleValue COMBAT_ENTER_RATIO;
    public static final ModConfigSpec.DoubleValue COMBAT_EXIT_RATIO;
    public static final ModConfigSpec.IntValue COMBAT_THREAT_DISTANCE;
    public static final ModConfigSpec.BooleanValue COMBAT_WATER_CLUTCH;
    public static final ModConfigSpec.DoubleValue COMBAT_WATER_FALL_DISTANCE;
    public static final ModConfigSpec.BooleanValue COMBAT_MASTER_DEATH_TELEPORT;
    /** 早期内部f：末影珍珠逃生三数值（冷却/触发血量/威胁距离——面板可调） */
    public static final ModConfigSpec.IntValue COMBAT_PEARL_COOLDOWN;
    public static final ModConfigSpec.DoubleValue COMBAT_PEARL_RATIO;
    public static final ModConfigSpec.DoubleValue COMBAT_PEARL_DIST;
    // 早期内部：主动切换战斗模式（主人受攻击 → 附近女仆立即切战斗，威胁消失还原）
    public static final ModConfigSpec.BooleanValue COMBAT_AUTO_SWITCH;
    /** 【R1179】保守式索敌：攻击类任务只反击"正在打我们"的目标（默认关） */
    public static final ModConfigSpec.BooleanValue COMBAT_CONSERVATIVE_TARGETING;
    // 早期内部八百四十：平A横扫（含"跳劈不横扫"那一半）——原先没有配置项，只在 mixin 里硬问 isDiy
    public static final ModConfigSpec.BooleanValue COMBAT_SWEEP_ALWAYS;
    // 早期内部八百四十：类型闸对"正在打我方"的生物让位（给类型判不出威胁的模组生物用）
    public static final ModConfigSpec.BooleanValue COMBAT_ATTACK_THOSE_ATTACKING_US;
    public static final ModConfigSpec.IntValue COMBAT_AUTO_SWITCH_RADIUS;
    public static final ModConfigSpec.DoubleValue COMBAT_AUTO_SWITCH_VANILLA_WEIGHT;
    public static final ModConfigSpec.DoubleValue COMBAT_AUTO_SWITCH_MOD_WEIGHT;
    // 早期内部三百七十九：模组任务参与自主切换（模组物品背书 / 可全关）
    public static final ModConfigSpec.BooleanValue COMBAT_AUTO_SWITCH_ALLOW_MOD_TASKS;
    /** 早期内部六百二十一：战斗模式分类表（uid=近战/远程/不参与）——分类 + 参与权 */
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> COMBAT_TASK_MODES;
    /** 早期内部六百二十一：模组任务优先（池内有模组专属任务时原版通用任务整体让位） */
    public static final ModConfigSpec.BooleanValue COMBAT_VANILLA_YIELD_TO_MOD;
    // 早期内部六百二十五：法术装备判定的附属 provider 忽略表（拔刀剑/弹幕这类
    // "本身就是武器"的 provider 不算她会用法术——见 MaidSpellCompat.spellProviderOf）
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> COMBAT_SPELL_GEAR_IGNORE;
    // 早期内部五十八：近战/远程偏好权重（两者皆可用时选池倾向 + 战中换战术开关量）
    public static final ModConfigSpec.IntValue COMBAT_PREF_MELEE_WEIGHT;
    public static final ModConfigSpec.IntValue COMBAT_PREF_RANGED_WEIGHT;
    // 早期内部六十一（借鉴 女仆框架-法术类 防抖三件套）：战中换战术最短持有/反向窗口/反向冷却
    public static final ModConfigSpec.IntValue COMBAT_TACTIC_HOLD_TICKS;
    public static final ModConfigSpec.IntValue COMBAT_REVERSE_WINDOW_TICKS;
    public static final ModConfigSpec.IntValue COMBAT_REVERSE_COOLDOWN_TICKS;
    // 早期内部六十七：空手（无任何攻击物品）不参战
    public static final ModConfigSpec.BooleanValue COMBAT_UNARMED_SKIP;
    // 早期内部六十一：战斗还原后排班宽限（防威胁闪烁导致的反复切换）
    public static final ModConfigSpec.IntValue MISC_SCHEDULE_RESTORE_GRACE;
    // 早期内部六十一（借鉴 女仆框架-法术类 预算制探测）：伐木/挖矿全量扫描每 tick 预算
    public static final ModConfigSpec.IntValue WOOD_SCAN_BUDGET;
    public static final ModConfigSpec.IntValue MINE_SCAN_BUDGET;
    /** 早期内部七十三：默认可挖矿表（原版全家桶 + 两条矿物标签行，价值统一 300）——抽成常量供
     *  配置迁移复用（旧档的空表/缺铜表在加载时按此补齐；见 ProMaidMod.onConfigLoad）。
     *  必须声明在 static{} 块之前（块内的 defineList 要引用它） */
    public static final java.util.List<String> DEFAULT_ORE_VALUES = java.util.List.of(
            "minecraft:gold_ore=300", "minecraft:deepslate_gold_ore=300",
            "minecraft:coal_ore=300", "minecraft:deepslate_coal_ore=300",
            "minecraft:iron_ore=300", "minecraft:deepslate_iron_ore=300",
            "minecraft:copper_ore=300", "minecraft:deepslate_copper_ore=300",
            "minecraft:diamond_ore=300", "minecraft:deepslate_diamond_ore=300",
            "minecraft:lapis_ore=300", "minecraft:deepslate_lapis_ore=300",
            "minecraft:emerald_ore=300", "minecraft:deepslate_emerald_ore=300",
            "minecraft:redstone_ore=300", "minecraft:deepslate_redstone_ore=300",
            "minecraft:nether_gold_ore=300", "minecraft:nether_quartz_ore=300",
            "minecraft:ancient_debris=300",
            // 早期内部九百九十九：表尾两条是**标签行**（`#` 开头 = 整条方块标签一起进表）——装了
            // 模组矿也默认算矿，不必逐块添加；不存在的标签恒不命中，什么都不影响。
            "#forge:ores=300", "#c:ores=300");
    /** 早期内部九百九十九：矿表/木材表"标签行"默认迁移（默认那两对）是否已执行；一次性，内部。 */
    public static final ModConfigSpec.BooleanValue MINE_WOOD_TAGLINES_MIGRATED;
    public static final ModConfigSpec.BooleanValue COMBAT_AUTO_SWITCH_RESTORE;
    public static final ModConfigSpec.IntValue COMBAT_AUTO_SWITCH_RESTORE_DELAY;
    public static final ModConfigSpec.IntValue COMBAT_AUTO_SWITCH_RESTORE_THREAT_DIST;
    /** 早期内部八十四：战斗僵局逃逸——威胁够不着时不再无限续杯安全计时 */
    public static final ModConfigSpec.IntValue COMBAT_AUTO_SWITCH_STALE;
    /** 早期内部八十五：动态威胁圈——最近伤害来源在扩展窗口内则圈自动放大包含它 */
    public static final ModConfigSpec.IntValue COMBAT_AUTO_SWITCH_EXPAND;
    /** 早期内部六百一十九：战斗时临时扩圈（home 模式的工作范围圈，见 CombatWorkRange） */
    public static final ModConfigSpec.IntValue COMBAT_WORK_RANGE;
    /** 早期内部九百九十三【接管走位】：开 = 战斗链路走位独占只在"她自己接上敌 / 本模组驱动器在开她"时咬住；
     *  关 = 战斗状态下不干涉她的走位与移动（战术/追怪全体停手，喂目标与补刀照常）。 */
    public static final ModConfigSpec.BooleanValue COMBAT_TAKE_OVER_MOVEMENT;
    /** 早期内部八百二十三：参战时把 女仆框架 作息临时切「全天」（默认开）——夜里白班女仆处于 REST、
     *  WORK 攻击行为不 tick，"切了任务却站着不动"；切成 ALL 让她真出手，威胁消失后随任务一起复原。 */
    public static final ModConfigSpec.BooleanValue COMBAT_FORCE_ALL_SCHEDULE;
    /** 早期内部六百六十三【援护半径】——借自别人改过的 女仆框架 1.5.3 的 MaidCombatRange：
     *  ① 她没有目标时优先打「主人最近的仇人」（最近打主人的人 → 主人最近打的人，5 秒窗口）；
     *  ② 目标离她和主人都超过这个半径就松手（不再追已经跑掉的怪）。0 = 两条一起关。 */
    public static final ModConfigSpec.IntValue COMBAT_ASSIST_RADIUS;

    // ---- 早期内部「扫帚模式」----
    /** 扫帚模式总开关（默认开）。关掉 = 该任务整段不激活，她原地待命并报缺件 */
    public static final ModConfigSpec.BooleanValue COMBAT_BROOM_ENABLE;
    /** 战斗盘旋时的站立距离（格）。数值口径见 {@code com.maidsmart.combat.MaidBroomDrive} */
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_RANGE;
    /** 【早期内部六百九十三】锁敌后离敌的最远距离（格）。数值口径见 MaidBroomDrive.orbitMaxCfg */
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_ORBIT_MAX;
    /** 【早期内部七百零一】锁敌后离敌的最小距离（格）。数值口径见 MaidBroomDrive.MIN_STANDOFF 那段 */
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_MIN_STANDOFF;
    /** 悬停高度（格，相对目标脚底）。数值口径见 {@code com.maidsmart.combat.MaidBroomDrive} */
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_HOVER;
    /**
     * 【早期内部六百八十二】接敌爬升高度（格，相对敌人脚底，默认 15）：「遇到敌人先爬到它上方几格」
     * ——这一个数字同时**决定这一场遭遇的盘旋高度**（爬完就一直保持在那儿打）。
     *
     *
     */
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_CLIMB;
    /** 平时（没有敌人）是否悬停跟随主人 */
    public static final ModConfigSpec.BooleanValue COMBAT_BROOM_FOLLOW;
    /** 是否受「守家/工作区」活动范围约束（关掉 = 自由飞，会跟主人越界） */
    public static final ModConfigSpec.BooleanValue COMBAT_BROOM_CLAMP_HOME;
    /**
     * 时，她巡逻的目标高度 = **她脚下那块地之上这么多格**。
     * <p>旧版这一档不存在（高度取"扫帚当前高度"），而起飞相位只抬 1 格 → 她整场守家都贴着地面飞。
     * <p>为什么与「接敌爬升高度」分开：那个数是**相对敌人**（没有敌人时根本不存在那个参照物），
     * 这个数是**离地**，两个参照系不同。头顶有天花板时由 {@code MaidBroomDrive.safeY} 自动压低到
     * 放得下的最高一格，一格都放不下就留在原高度（不会为了够这个数一直往上顶）。
     * <p>【早期内部六百九十二：这个数是"上限"不是"每拍重算的加数"】 地面**时（虚空 / 她比地形高 24 格以上）目标高度取"这场巡逻的高度记忆"，只降不升； 脱困取格也不许爬过目标高度 +3 格。详见 {@code MaidBroomDrive.homeOrbitPoint} / {@code ESCAPE_UP_MAX} 那两段因果。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_HOME_ALT;
    /** 早期内部六百六十四【扫帚模式自己的跟随距离】——此前直接复用「飞行跟随」那一对
     *  （），现在扫帚模式有
     *  自己的一对，面板「移动与行为 → 扫帚模式」里可调；[flightFollow] 那一对只管飞行跟随。 */
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_FOLLOW_START;
    public static final ModConfigSpec.DoubleValue COMBAT_BROOM_FOLLOW_END;
    /** 卡墙脱困（默认开）：朝目标直飞被方块顶住（原地不动 ≥ 0.6 秒）→ 先飘到最近的空气格再续链路 */
    public static final ModConfigSpec.BooleanValue COMBAT_BROOM_UNSTICK;
    /** 早期内部六百九十八【扫帚待命落地】（默认开）：没目标也没在跟主人跑那一档降回地面待命，
     *  不再原地悬停在半空（关掉 = 旧行为：原地悬停） */
    public static final ModConfigSpec.BooleanValue COMBAT_BROOM_IDLE_LAND;
    /**
     * 所以「飞太高」也算）就立刻**连人带扫帚**传送回主人身边。0 = 关闭。
     * 与「空袭牵引绳」（{@code COMBAT_FLIGHT_RECALL_DISTANCE}）同源同口径：都是
     * 「她自己走了回不来」的兜底；区别只在她还骑着一把扫帚——所以这一条走
     * {@code MaidChunkLoadManager.recallBroomRider}（**把扫帚一起搬**），
     * 而不是普通女仆那条传送。完整口径见 {@code com.maidsmart.combat.MaidBroomRecall}。
     * <p>【早期内部六百九十二】守家（home）时**参照点与落点都是她的工作区圈心**，不是主人： ——守家的语义是"待在家里"，主人走多远都不该把她拽走；"飞太远回不来"照旧兜住，拉回家 （走 {@code recallBroomRiderTo}，扫帚照旧一起搬）。
     */
    public static final ModConfigSpec.IntValue COMBAT_BROOM_RECALL_DISTANCE;
    /** 飞行绕路（默认开）：直线被方块挡住时先算一条绕行折线，再让她沿折线飞；算不出就照旧直飞 */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_PATH;

    // ---- 早期内部「巡逻航迹」----
    /**
     * 【早期内部】巡逻航迹总开关（默认开）：扫帚模式 + 在家模式下，若她身上绑了一条**已连接（闭环）**
     * 的航迹，她就沿这条航迹巡逻，**替代**原本"沿工作范围那个圈盘旋"的守家行为。
     * <p>
     * <p>关掉 = 整条功能不生效：绑了的航迹留在她身上但不起作用，扫帚模式回到原本的守家盘旋
     * （一个字节不变）。接敌档不受影响（有敌人照旧先接敌）。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_PATROL_ENABLE;
    /**
     * 【早期内部】新建航迹的**默认净空半径**（格，默认 1.5，0.5~6.0）：打点时每条采样线周围要留出
     * 这么多空隙，编辑器用它与 {@link #COMBAT_PATROL_ENABLE} 一起判"连接"能不能成。
     *
     * <p>它同时是"自邻近"那项报警的阈值来源（两条非相邻航线贴得比 2× 本值还近就提醒）。
     * 每条航迹自己存一份（打点当时的默认值），改这一项只影响**之后新建**的航迹。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_PATROL_CLEARANCE;
    /**
     * 【早期内部】巡逻航迹的最大水平半径（格，默认 128，16~512）：绑定/连接时航迹的水平包围盒半径
     * 超过它就直接拒绝——防玩家画一条横跨几百格的航线，她飞到玩家找不着、也超出每只女仆
     * 2 区块区块票能覆盖的范围。0 = 不限制（不推荐）。
     */
    public static final ModConfigSpec.IntValue COMBAT_PATROL_MAX_RADIUS;
    /** 【R1151】减速点影响半径（格，1.0~16.0；默认 5 = 10×10×10）。 */
    public static final ModConfigSpec.DoubleValue COMBAT_PATROL_SLOW_HALF;
    /** 【R1151】减速区内的速度倍率（0.05~1.0；默认 0.1 = 1/10）。 */
    public static final ModConfigSpec.DoubleValue COMBAT_PATROL_SLOW_SCALE;

    // ---- 早期内部七百〇三「接敌机动」----
    /**
     * （环绕 / 蛇形 / 高悠悠 / 脱离再进 / 8 字横切，见 {@code com.maidsmart.combat.CombatManeuver}），
     * 而不是所有女仆都只会绕圈。关掉 = 退回旧行为（永远环绕，但半径/旋向/快慢的随机照旧）。
     * <p>
     */
    public static final ModConfigSpec.BooleanValue COMBAT_MANEUVER_ENABLE;
    /**
     * 【早期内部七百〇三】高悠悠的高度波幅度（格，默认 4，0~16）：「高悠悠」这一种机动在玩家设的
     * 基础盘旋高度**之上**再多爬这么多格，并且**高处转得慢、低处转得快**（速度换高度）。
     *
     * <p>0 = 这一档退化成普通环绕（高度不再波动）。它只会把高度**加**上去，绝不会压到基准高度
     * 以下——玩家那条「基础比敌人高多少格这一点还是要的」在任何机动下都成立。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_MANEUVER_YOYO_AMP;
    /**
     * （近战 / 远程）这边原本**一点分离机制都没有**——远程空袭的盘旋半径虽已各自随机（六百九十三），
     * 但相位没有错开；近战空袭"背离敌人抬头爬升"那 1.5 秒是**同一条直线**。
     * <p>打开后：① 远程空袭的盘旋半径各自带一份**稳定的偏置**；② 近战空袭的爬升方位各自偏
     * 十几度（俯冲瞄准一个字不改，偏置只作用在不需要精度的爬升段）。
     * 关掉 = 旧行为（她们可能叠在一条线上，敌人一条射线串两只）。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_AIR_SEPARATION;
    /** 【早期内部七百〇三】空袭防叠罗汉的**半径偏置强度**（格，默认 2.0，0~8）：
     *  远程空袭每只女仆的盘旋半径各自加减这么多格——它只是把她们的圈叉开，仍然落在
     *  「离敌最近距离」与「离敌最远距离」之间（那条硬上界由调用方夹取，本值改不动它）。 */
    public static final ModConfigSpec.DoubleValue COMBAT_AIR_SEPARATION_RADIUS;

    // ---- 早期内部「武装拴绳」----
    /** 总开关（默认开）：关掉 = 右击女仆不再触发挂载，绳子渲染也不画 */
    public static final ModConfigSpec.BooleanValue COMBAT_TETHER_ENABLE;
    /** 悬挂距离（格）：玩家脚底 = 女仆脚底 − 这个值；mixin positionRider 定位用 */
    public static final ModConfigSpec.DoubleValue COMBAT_TETHER_HANG;
    /** 【早期内部六百七十三】绑定玩家第一人称下女仆模型的透明度（1.0 = 关掉半透明，照旧不透明） */
    public static final ModConfigSpec.DoubleValue COMBAT_TETHER_GHOST_ALPHA;
    /** 【早期内部六百七十五】"被拴绳选中（还没起飞）"时的金色描边标记开关（默认开）。关掉 = 不发光、
     *  也不写标记位；不影响挂载本身。 */
    public static final ModConfigSpec.BooleanValue COMBAT_TETHER_GLOW_MARK;
    /** 【早期内部六百七十五】扫帚档的额外下沉（格，默认 0.3）：扫帚模式下她骑在扫帚上，扫帚模型
     *  本来就比她的脚底更低，所以在「悬挂距离」之上再往下让这么多，才不跟扫帚建模重叠。 */
    public static final ModConfigSpec.DoubleValue COMBAT_TETHER_BROOM_EXTRA;
    /** 【早期内部六百七十六】二号位重锤猛击（默认开，**1.21.1 专属**：1.20.1 没有重锤，那边没有这一项）。
     *  开 = 吊在她下方时，玩家自己手里的重锤按"她这一段俯冲的下落高度"吃下落加成（见
     *  {@code GunnerTetherManager.consumeRideFall} + {@code PlayerMaceRideFallMixin}）。 */
    public static final ModConfigSpec.BooleanValue COMBAT_TETHER_MACE_SMASH;
    /** 【早期内部六百七十七】"拉扯"开关（默认开）：绳子绷紧时像原版拴绳一样把她拽过来。
     *  关掉 = 绳子只画不使劲（她已经有的跟随链路照旧，只是没有那记额外的拉力）。 */
    public static final ModConfigSpec.BooleanValue COMBAT_TETHER_PULL;

    /** 【早期内部六百八十七】二号位·悬挂时的"拴绳操控方向"（默认开，**仅空袭档**）。
     *  挂在她下面时，若她**此刻没有目标**（丢锁敌 / 本来就没敌人），把手里那根武装拴绳
     *  举着看哪儿她就往哪儿飞（水平跟你的朝向、高低跟你的俯仰）——她一口气蹿上天之后
     *  玩家不再是"一点办法都没有"。详细口径见 {@code MaidFlightFollowBehavior.maidsmart$tetherHold}。 */
    public static final ModConfigSpec.BooleanValue COMBAT_TETHER_LEASH_STEER;

    // ---- 早期内部·原版生物骑乘（配置面板：移动与行为 → 骑乘指挥棒）----
    /** 总开关（默认开）：关掉 = 骑乘指挥棒不再绑定/上鞍，坐骑也照原版自由行动 */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_ENABLE;
    /** 早期内部八百六十二：骑马追击目标（默认开，随 DIY 关） */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_PURSUE_TARGET;
    /** 早期内部八百六十三：绑定飞行载具后的启动时间（秒，0 = 关闭；随 DIY 置 0） */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_STARTUP_SECONDS;
    /** 跟随停下距离（格，默认 5.0）：骑在坐骑上跟主人走时，离主人这么近就不再往前 */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_FOLLOW_DIST;
    /** 速度总倍率（默认 1.0）：乘在"载具速度与女仆速度取最大"之上 */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_SPEED_SCALE;
    /**
     * 早期内部七百一十七【家具类坐骑黑名单】。列在这里的实体类型被当作"家具"：
     * 女仆坐在上面时，本模组**所有**骑乘改动（指挥棒绑定 / 驱动 / 连坐骑传送 / 闲逛抑制）
     * 一律不生效——它们只是"能坐的家具"，不是本链路意义上的坐骑。
     */
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> COMBAT_RIDE_FURNITURE_BLACKLIST;
    /**
     * 早期内部【骑乘指挥棒·模组坐骑通解通法】。让女仆能骑并驾驶第三方模组的载具/坐骑：
     * 载具外模的载具（processInput 位掩码驱动）与龙类外模的龙（flightManager 飞行目标驱动），
     * 普通版与社区版共用一条路径。默认开。见 {@code MaidMountCompat}。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_MOD_MOUNTS;
    /** 骑模组载具/龙时要不要顺手替她开火（默认开）。 */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_MOD_MOUNT_FIRE;
    /**
     * 早期内部【骑乘指挥棒·无鞍可骑仆从后门】。让女仆能骑那些**不需要鞍、原版靠"交互即上鞍"
     * 才能骑**的模组仆从——诡厄巫法的红石巨兽/熊/劫掠兽/蜘蛛系，以及同一接口的整合包仆从
     * （如诡厄灾变的下界合金巨兽仆从）。判据 = **是 Mob + 原版 {@code PlayerRideable} 标记
     * 或诡厄 {@code IAutoRideable} + 不能装鞍**；默认开。见 {@code MaidRideKit.isNoSaddleRideable}。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_NO_SADDLE_PETS;
    /**
     * 早期内部七百七十【模组仆从坐骑：单独一个区间】。对"无鞍可骑模组仆从"这一类
     * （诡厄巫法/诡厄灾变的红石巨兽、下界合金巨兽仆从这一族）：女仆坐上去**只赋速度**，其余行动
     * 逻辑全归它自己的 AI（它自带 targetSelector 锁敌 + goalSelector 巡逻/接近/全部技能）。
     * 默认开。home 模式例外（不接管 = 它自己的 goal 全停 = 坐骑停住）。见
     * {@code MaidRideKit.servantAutoEnabled} / {@code reopenRiddenCombatGoals}。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_SERVANT_AUTO;
    /**
     * 早期内部七百七十【模组仆从坐骑·伤害转移】。女仆骑着"无鞍可骑模组仆从"时，
     * 她受到的伤害转给身下的仆从（同源打到它身上）。默认开。环境自伤（虚空/卡墙/挤压/撞墙）
     * 不转移。见 {@code ServantMountDamageTransfer}。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_SERVANT_TRANSFER;
    /**
     * 早期内部七百二十【骑乘指挥棒·独占右击】。手持骑乘指挥棒时是否吞掉原本的实体右击
     * （含 interactAt）。默认开 = 拿棍子骑不上龙/车。完整口径见 1.20.1 树同名字段。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_BATON_EXCLUSIVE;
    /**
     * 【早期内部七百二十七·点1】骑飞行载具时**悬停 + 同高空盘旋**（默认开）。见
     * {@code MaidMountCompat.driveFlight} 与 {@code MaidAirCombat}。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_AIR_COMBAT;
    /**
     * 【早期内部七百二十七·点1 + 七百二十八】**跟随**时的悬停高度（**离地**格数，默认 3）。
     * 骑上飞行载具就进入悬停，**没有敌人**时高度按"她脚下的地面 + 这个数"保持。
     *
     * <p>【只作用于跟随】玩家 728 补正
     *
     * 高度改由 {@link #COMBAT_RIDE_FIGHT_ALT} 管（比敌人高多少格）。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_AIR_ALT;
    /**
     * <p>玩家 728 补正
     * ——七百二十七 误把"离地三格"也套到了接敌上（把 726 那套"爬到敌上 15 格"整段删了），
     * 这里拆出独立旋钮还原：**跟随 = 离地 N 格（低空）**、**接敌 = 敌上 M 格（高位俯射）**。
     * <p>【与 726 的区别】数值都是"敌上 15"，但 726 是把它写进**俯仰**（机头压向目标方向），
     * 敌人一旦比她低很多就把机头压向地面 → 越飞越低；本版把它写进**目标点高度**、由总距
     * 升到位（见 {@code MaidAirCombat.orbitPoint}），姿态不再决定高度。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_FIGHT_ALT;
    /**
     * 【早期内部七百二十七·点1 + 七百二十八】盘旋半径（格，默认 4）。骑飞行载具接敌时绕着敌人
     * 转的圈有多大；比扫帚那套（`combat.broom.range`/`orbitMax`，默认 8~10 还会被机动放大）
     * 单独一个旋钮。玩家两条+「同时缩小绕圈的半径」——所以默认比
     * 七百二十七 的 6 再收紧到 4。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_ORBIT_RADIUS;
    /** 【早期内部七百二十六·点6】骑载具时女仆自己把对得上的子弹搬进载具弹药容器（默认开） */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_AMMO_FEED;
    /**
     * <p>
     * <p>基洛夫的武器就是往下丢的航空炸弹（载具外模 里那颗 42 格半径的大家伙）——贴地投弹等于
     * 把自己也圈进爆心。所以本项定一个"比目标高多少格才允许投弹"的安全高度：她先把机身上升
     * 到这个高度、再松弹。默认 20 格（玩家给的数），0 = 关掉这道闸（照旧想投就投）。
     * <p>只在**飞行载具**上生效，且这一档属于"骑飞行载具·悬停与盘旋"（{@link #COMBAT_RIDE_AIR_COMBAT}
     * 关掉时整条悬停/盘旋链路不激活，本闸也不生效——否则她既不会爬升、又永远不许投弹）。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_BOMB_STANDOFF;
    /**
     * 【早期内部九百八十五】固定翼（滑翔式）载具的**额外加高**（格，默认 60）——滑翔类载具
     * （A-10 / AC-130H / Ju-87 / KV-16 / 汤姆6）的盘旋高度 = 参照物高度（跟随 = 主人 Y +
     * 悬停高度；接敌 = 敌人 Y + 接敌高度）**再抬本项**，地形净空线也一起抬。见
     * {@code MaidMountCompat.aircraftAltBonus}。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_RIDE_FIXEDWING_ALT_BONUS;
    /**
     * 【早期内部九百九十八】拟真降落（固定翼，含汤姆6，R1071 起默认开）——开 = 跑道条带选址 + 对准进近 +
     * 下滑道 + 复飞的拟真链路；关 = 上一个版本的降落方式（"最平点"那条链路，见
     * {@code MaidMountCompat.aircraftHomeLandingLegacy}）。两种方式共有的部分：电量见底
     * 照常安全降落、接地后清 crash 标记并停住。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIDE_REALISTIC_LANDING;
    /** 早期内部九百九十八：滑翔类盘旋加高默认 30 → 60 的一次性迁移标记（只搬还停在 30 的档）。 */
    public static final ModConfigSpec.BooleanValue FIXEDWING_ALT_60_MIGRATED;

/**
 * 【早期内部九百八十五】骑乘指挥棒·光标（金色描边，默认开）——绑定/选中时给女仆与坐骑打的那道
 * **原版发光标记**（同光灵箭的渲染）。关掉后不再点亮；已经亮着的会在 5 秒内被清扫链熄掉（只熄灯，链路与留痕一个不动）。
 * 见 {@code RideBindManager.batonMarkOn}。
 */
public static final ModConfigSpec.BooleanValue COMBAT_RIDE_BATON_MARK;

    /**
     * <p>反馈者
     * <p>坐下（{@code isMaidInSittingPose}）与蹲下（{@code isShiftKeyDown}）是玩家**明确把她
     * 停放**在那儿的动作——本模组的原版传送拦截（{@code MaidTeleportPreserveMixin}）已经豁免
     * 这两种姿势，但我们**自己**的自保归位传送（{@code teleportHome} / {@code teleportHomeOnExit}）
     * 没查，于是她会带着坐姿瞬移到主人身边。这个开关补上同一道闸。
     * <p>【早期内部七百六十二·补"乘客"这一态】除坐姿/蹲下外，**坐在 女仆框架 椅子/坐垫上（乘客）**也算 玩家明确停放——女仆框架 的 {@code EntityChair}/{@code EntitySit} 让女仆变成的是乘客而不是坐姿， 原来这一档漏判，于是"坐在玩家给的坐垫上干活"的女仆残血时仍会被拽走（issue #31 那句 "坐垫/骑乘/蹲下 = 玩家明确停放"里唯一没兑现的一档）。现在判据与 {@code MaidTeleportPreserveMixin} 完全同口径：坐姿 / 蹲下 / 乘客。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_TELEPORT_EXEMPT_SITTING;
    /**
     * 早期内部八百三十五：女仆框架 原版「离主人过远自动传送 / 跟随启动」的豁免总闸。
     *
     * <p>管住 {@code MaidTeleportPreserveMixin} 与 {@code FollowPreserveMixin} 里所有"不拉她"的分支
     * （自保逃跑中 / 坐姿 / 蹲下 / 乘客 / 特殊坐骑 / 滑翔 / 扫帚 / 建造 / 搭路 / 主人已死亡）。
     * 关掉 = 一条都不拦，女仆框架 原版照拉（DIY 预设会关掉）。
     */
    public static final ModConfigSpec.BooleanValue TLM_TELEPORT_EXEMPT;

    // ---- 早期内部「防刷怪：发现刷怪笼就插火把」----
    /** 总开关（默认开）。关掉 = 整条链路不启动（她不会为了刷怪笼改变行程） */
    public static final ModConfigSpec.BooleanValue COMBAT_SPAWNER_TORCH_ENABLE;
    /** 刷怪笼的搜索半径（格）。数值与判据见 {@code com.maidsmart.combat.MaidSpawnerTorchBehavior} */
    public static final ModConfigSpec.DoubleValue COMBAT_SPAWNER_TORCH_RADIUS;
    /** 早期内部六百六十四【"优先"落到走位所有权上】——
     *  发现刷怪笼先放下手上的活去拆它：这段时间她的走位独占（取消 WALK_TARGET、掐掉挖矿/伐木直连寻路）。 */
    public static final ModConfigSpec.BooleanValue COMBAT_SPAWNER_TORCH_PRIORITY;
    /** 早期内部八百二十二【拆刷怪笼】——整包刷怪笼无视光照（custom_spawn_rules），插火把压不住：
     *  默认开 = 发现就拆；
     *  关掉 = 回到旧的插火把链路（火把降为可选）。 */
    public static final ModConfigSpec.BooleanValue COMBAT_SPAWNER_BREAK;
    /** 早期内部八百二十二：拆除是否要求带镐（默认开）。只影响**速度**——镐约 4~15 刻、徒手约 25 秒
     *  （刷怪笼本身无掉落物，故不设"收掉落"项）。 */
    public static final ModConfigSpec.BooleanValue COMBAT_SPAWNER_BREAK_PICKAXE;
    /** 早期内部八百三十 / 八百三十b【只在真在刷怪时才拆 + 空笼子 / 和平生物笼子不拆】——
     *  关掉 = 不看它有没有在刷怪、也不看笼子刷的是什么；
     *  回到旧的"见到就拆"（隔墙不拆仍恒生效）。判据见 MaidSpawnerTorchBehavior.spawnSkipReason。 */
    public static final ModConfigSpec.BooleanValue COMBAT_SPAWNER_BREAK_ACTIVE_ONLY;
    /** 早期内部八百四十五【拆除黑名单】——名单里的刷怪笼**任何情况下都不拆**，不再看"在不在刷怪"。
     *  判据见 MaidSpawnerTorchBehavior.breakBlacklistHit。 */
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> COMBAT_SPAWNER_BREAK_BLACKLIST;

    // ================= 搭路（早期内部，主人在上方时垫方块靠近，默认关） =================
    public static final ModConfigSpec.BooleanValue BRIDGE_ENABLED;
public static final ModConfigSpec.IntValue BRIDGE_MAX_DIST;
public static final ModConfigSpec.IntValue BRIDGE_AIR_MAX_DIST;
    public static final ModConfigSpec.IntValue BRIDGE_MIN_DY;
    /** 【R1188】水平搭路门槛：水平差 ≥ 此值才铺平桥（0 = 不限） */
    public static final ModConfigSpec.IntValue BRIDGE_MIN_FLAT_H;
    /** 【R1188】下搭门槛：主人低于女仆 ≥ 此值才走下行台阶（0 = 不限，默认不限） */
    public static final ModConfigSpec.IntValue BRIDGE_MIN_DOWN_DY;
    public static final ModConfigSpec.IntValue BRIDGE_MIN_RADIUS;
    /** 【R1543】搭路启动/收手距离：启动看 startDist，启动后进到 stopDist 才收手 */
    public static final ModConfigSpec.DoubleValue BRIDGE_START_DIST;
    public static final ModConfigSpec.DoubleValue BRIDGE_STOP_DIST;
    // 早期内部一百八十七（反馈："水平距离搭建方块有没有启动要求呢？结合实际情况，加个启动要求"）
    public static final ModConfigSpec.DoubleValue BRIDGE_START_H_DIST;
    public static final ModConfigSpec.IntValue BRIDGE_THREAT_DIST;
    public static final ModConfigSpec.IntValue BRIDGE_STEP_COOLDOWN;
    public static final ModConfigSpec.IntValue BRIDGE_PLACED_LIFETIME;
public static final ModConfigSpec.BooleanValue BRIDGE_RECLAIM_TO_MAID;
    /**
     * 早期内部六百八十【搭方块禁用名单·总开关】——
     *
     * 天然方块表里的方块搭（**模组方块一律默认禁**，想放开去面板里点一下）；关 = 除了显式
     * 禁用名单（{@link #BRIDGE_BUILD_FORBIDDEN}）以外都放行。
     */
    public static final ModConfigSpec.BooleanValue BRIDGE_BUILD_ONLY_NATURAL;
    /** 早期内部六百八十：显式禁用名单（完整注册名）——面板上「红框✖」的那些。 */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BRIDGE_BUILD_FORBIDDEN;
    /** 早期内部六百八十：放宽名单（完整注册名）——面板上被玩家取消勾选的例外（含模组方块）。 */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BRIDGE_BUILD_ALLOWED;
/**
 * 口径来自作者
 * 所以它们是**搭路这一档的替代路径**：条件满足时她直接起飞，条件不满足时搭路那条老链路一字不动。
 * 逻辑见 {@code com.maidsmart.combat.MaidFlightFollowBehavior}。
 * 早期内部六百一十一 改了三处：① 燃料口径并入孔雀羽扇（与空袭一致）；② 收手距离 4 → 15 格
 * 且不再"抬头泄速"（自然滑翔，与"空袭把怪打死之后"同一套）；③ 外观与空袭同款（游泳展翅姿态 /
 * 鞘翅翅膀 / 俯冲前倾，判据从"飞行任务"放宽成"飞行任务或正在滑翔"）。 进到收手半径内**解除烟花给的推进矢量**、触发判定**推广到所有任务模式**（两个空袭任务 **未接敌**时也照飞，不再"看见空袭任务就跳过"）、威胁出现当场解除本趟链路（与搭路同口径）。 "能飞的道具"从两选一（烟花 / 羽扇）扩成**三选一**（加"能上天的位移法术"，判据与空袭三件套的 第三条**同一份定义**：{@code MaidFlightKit.hasFlightPropellant}），推进顺序 = 扇子 → 烟花 → **位移法术**（与空袭**起飞**同序："有烟花先走烟花链路、没有才用位移法术"——带烟花的存档手感与 烧料节奏一字不变）。法术那一支复用空袭的「位移法术·起飞/补高」开关（{@code flightDashClimb}）， **没有新增配置项**。 <ol> <li><b>起手半径默认 5 → 25 格</b>（用户 <li><b>收手半径独立成一个配置</b>（{@code endDist}，默认 5 格）——旧版收手半径是"起手减 1" 推导出来的，现在两个球各管各的（用户 <li><b>从 {@code [bridge]} 搬到自己的 {@code [flightFollow]} 小节</b>（用户 <b>老配置里 {@code [bridge]} 那几行不再生效</b>（NeoForge 不会替你搬），重新打开一次即可。</li> </ol>
 */
public static final ModConfigSpec.BooleanValue FLIGHT_FOLLOW_ENABLED;
/** 飞行跟随起手距离（格，默认 25；早期内部六百一十五 由 5 改大）：主人比她远这么多格（3D）才起飞追——更近就走路/搭路，犯不上烧烟花。收手半径见 {@link #FLIGHT_FOLLOW_END_DIST} */
public static final ModConfigSpec.DoubleValue FLIGHT_FOLLOW_DIST;
/** 飞行跟随收手距离（格，默认 5；早期内部六百一十五 新增）：主人进到这么近就中断本趟并解除推进矢量——与起手半径是两个不同的球（默认 25 进 / 5 出，中间 20 格迟滞） */
public static final ModConfigSpec.DoubleValue FLIGHT_FOLLOW_END_DIST;
/** 飞行跟随是否消耗飞行物（默认开）：统一控制烟花火箭数量、激流三叉戟耐久、鞘翅耐久；关 = 这一趟只要求背包里有可飞道具，不产生任何损耗 */
public static final ModConfigSpec.BooleanValue FLIGHT_FOLLOW_CONSUME;
/** 【R1202】加速跟随：飞行跟随途中距离拉开时更频繁地补推（烟花/羽扇/三叉戟）。 */
public static final ModConfigSpec.BooleanValue FLIGHT_FOLLOW_BOOST;
/** 压缩盒·放进女仆背包时是否算她背包的延伸（默认开；关 = 只当普通收纳道具用，她的取物代码看不见盒子里的东西） */
public static final ModConfigSpec.BooleanValue COMPRESSION_BOX_MAID_EXTENSION;
/** 压缩盒每格上限（默认 114514 = 用户点名的那个数；范围 64~1000000——低于 64 会让「一格顶一叠」这件事失去意义，故下限锁 64） */
public static final ModConfigSpec.IntValue COMPRESSION_BOX_MAX_STACK;
// 早期内部六百四十五：这里原本是两个配置项——「禁入带附魔的物品」开关
//（COMPRESSION_BOX_REFUSE_ENCHANTED）与「禁入清单」（COMPRESSION_BOX_REFUSE_LIST）。
// 两者已删除：附魔物品**一律禁入**（判据写死在 CompressionBoxFilter，配置不再参与），
// 老配置文件里残留的 refuseEnchanted / refuseList 两行不再被读取。
/** 早期内部十七：战斗搭方块（自保搭高/翻墙/搭桥/封头盖帽）清理时间（秒，默认 60） */
public static final ModConfigSpec.IntValue COMBAT_PLACED_LIFETIME;
    // 早期内部：自保/落地水/避让剩余数值（原硬编码常量全部面板化）
    public static final ModConfigSpec.DoubleValue COMBAT_SAFE_RETURN_RATIO;
    public static final ModConfigSpec.DoubleValue COMBAT_CLOSE_DISTANCE;
    // 早期内部：近战/远程搭高上限合并为唯一"至多向上搭多少个方块"（不再按敌人类别划分）
    public static final ModConfigSpec.IntValue COMBAT_PILLAR_MAX;
    public static final ModConfigSpec.IntValue COMBAT_HEAL_COOLDOWN;
    public static final ModConfigSpec.IntValue COMBAT_THREAT_SCAN;
    public static final ModConfigSpec.DoubleValue COMBAT_FLEE_SPEED;
    public static final ModConfigSpec.IntValue COMBAT_STUCK_WINDOW;
    public static final ModConfigSpec.DoubleValue COMBAT_STUCK_THRESHOLD;
    public static final ModConfigSpec.IntValue COMBAT_THREAT_GONE_EXIT;
    public static final ModConfigSpec.IntValue COMBAT_TELEPORT_COOLDOWN;
    /** 早期内部：自保传送双判定安全半径（自己/主人身边此半径内无怪物才传，默认 4） */
    public static final ModConfigSpec.DoubleValue COMBAT_TELEPORT_SAFE_RADIUS;
    public static final ModConfigSpec.IntValue COMBAT_POTION_COOLDOWN;
    public static final ModConfigSpec.IntValue COMBAT_ALERT_COOLDOWN;
    public static final ModConfigSpec.IntValue COMBAT_ANNOUNCE_COOLDOWN;
    public static final ModConfigSpec.IntValue COMBAT_WATER_HOLD;
    public static final ModConfigSpec.IntValue COMBAT_WATER_LANDING_SCAN;
    /** 早期内部：落地雪（细雪桶版落地水——下界也能用） */
    public static final ModConfigSpec.BooleanValue COMBAT_SNOW_CLUTCH;
    // 早期内部：落地雪的独立数值——旧版只借用水的触发高度/保持时长/下探格数，
    // 面板里只有水的项、雪的调不了；现在两项各自可调
    public static final ModConfigSpec.DoubleValue COMBAT_SNOW_FALL_DISTANCE;
    public static final ModConfigSpec.IntValue COMBAT_SNOW_HOLD;
    public static final ModConfigSpec.IntValue COMBAT_SNOW_LANDING_SCAN;
    // 早期内部：单兵作战战术（替代已删除的 早期内部 战斗协同——PVP 式走位/拉扯/时机格挡）
    public static final ModConfigSpec.BooleanValue COMBAT_TACTICS;
    public static final ModConfigSpec.BooleanValue COMBAT_TACTICS_MELEE;
    public static final ModConfigSpec.BooleanValue COMBAT_TACTICS_RANGED;
    public static final ModConfigSpec.BooleanValue COMBAT_TACTICS_SHIELD;
    public static final ModConfigSpec.DoubleValue COMBAT_TACTICS_ORBIT_RADIUS;
    public static final ModConfigSpec.DoubleValue COMBAT_TACTICS_KITE_RANGE;
    /** 【R1192】远程风筝手感：最小距离 / 后退速度 / 落点保持 / 卡住兜底 / 身位余量 / 身位时长 / 方向承诺 */
    public static final ModConfigSpec.DoubleValue COMBAT_KITE_MIN_DIST;
    public static final ModConfigSpec.DoubleValue COMBAT_KITE_SPEED;
    public static final ModConfigSpec.IntValue COMBAT_KITE_STALL_TICKS;
    public static final ModConfigSpec.DoubleValue COMBAT_KITE_STANDOFF_MARGIN;
    public static final ModConfigSpec.IntValue COMBAT_KITE_STANDOFF_TICKS;
    public static final ModConfigSpec.IntValue COMBAT_KITE_COMMIT_TICKS;
    /** 【R1195】远程自弹（禁止火把式）：总开关 / 半径 / 冷却 / 水平速度 / 抬升 */
    public static final ModConfigSpec.BooleanValue COMBAT_PUSH_AWAY_ENABLE;
    public static final ModConfigSpec.IntValue COMBAT_PUSH_AWAY_RADIUS;
    public static final ModConfigSpec.IntValue COMBAT_PUSH_AWAY_COOLDOWN;
    public static final ModConfigSpec.DoubleValue COMBAT_PUSH_AWAY_STRENGTH;
    public static final ModConfigSpec.DoubleValue COMBAT_PUSH_AWAY_UP;
    // 早期内部：近战贴脸后退（被敌人贴进 2 格内主动后退拉开，女仆手长 3 格仍能挥砍）
    public static final ModConfigSpec.BooleanValue COMBAT_TACTICS_MELEE_KITE;
    // 早期内部（1.21.1 专属）：重锤猛击（女仆持重锤跳起猛砸，参考 vanilla_mob_remake 僵尸用重锤）
    public static final ModConfigSpec.BooleanValue COMBAT_MACE_SMASH;
    public static final ModConfigSpec.BooleanValue COMBAT_MACE_WIND_CHARGE;
    public static final ModConfigSpec.IntValue COMBAT_MACE_COOLDOWN;
    public static final ModConfigSpec.IntValue COMBAT_MACE_TRIGGER_RANGE;
    // 早期内部（1.21.1 专属）：飞行作战——鞘翅 + 重锤 + 烟花三件齐备才激活的新作战模式
    // （照搬 JerotesWarehouse「类玩家单位穿鞘翅用长矛」那套：滑翔 + 烟花推进 + 下落猛砸）
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_MODE;
    /** 早期内部四百六十九：飞行作战时免疫"鞘翅撞墙伤害"（默认开，属生存与复活分区） */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_NO_WALL_DAMAGE;
    /**
     * 早期内部四百九十四：空袭时免疫【摔落伤害】（**默认关**，属生存与复活分区）。
     *
     * 默认关是有意的：空袭的落地水/雪本身就能接住（见 WaterClutchBehavior 的空袭
     * 落地缓冲分支），这条是"即使没桶/没接住也不摔死"的硬保险。用户明确要求默认关。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_NO_FALL_DAMAGE;
    /**
     * 早期内部六百九十六：飞行时也把危险方块（岩浆/火/岩浆块…）当"不可靠近"。
     * 危险表与判据复用地面的 {@code misc.dangerBlocks} + {@code DangerBlocks}，本项只是
     * 飞行这一侧的开关；详见 {@code MaidFlightHazardGuard} 的类注释。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_DANGER_AVOID;
    /**
     * 泡进岩浆/着火了 → 立刻传送到最近的空气格（骑扫帚时连人带扫帚一起搬）。
     * <p>与"飞行危险环境避让"（{@link #COMBAT_FLIGHT_DANGER_AVOID}）是**两层**：那一条是
     * **预测式**（还没进去就绕开/抬平），本项是**已经在里面了就出来**。为什么飞行一侧原先
     * 一条逃生都没有：地面那套危险方块处理把"乘客"整类豁免掉了，而扫帚模式的女仆永远是乘客。
     * 详见 {@code MaidHeatEscape} 的类注释。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_HEAT_ESCAPE;
    /**
     * <p>
     * <p>关闭 = 旧行为（只在飞行任务/滑翔时画、且一律原版贴图）。贴图解析见 {@code MaidWingSkins}
     * （三段式：先反射模组自己的公开取值口 → 再查静态表 → 退回原版）。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_WING_RENDER;
    /**
     * **YSM 模型**时，她滑翔期间**不再叠画我们那一对翅膀**——让位给 YSM 模型自己那一对。
     * <p>为什么只有滑翔期间让位：YSM 里只有 {@code 21_saint} 那一件模型把「翅膀骨」的显隐
     * 挂在 {@code ysm.has_elytra}（原版鞘翅判定）上、且是滑翔才张开；{@code 09_hailuo} 的
     * {@code Elytra} 骨平时 {@code scale:0} 隐藏。二者都只在滑翔时露出来，所以站着/走路时我们画的
     * 折叠翅膀**不会**和 YSM 打架——只有滑翔那一段会两对翅膀叠在一起。本项只在滑翔那一刻让位，
     * 站着/走路照旧由我们画（YSM 模型此时没有翅膀），两头都不漏。 <p>关闭 = 旧行为（滑翔时也照画，YSM 模型自身有翅膀时就是两对叠画）。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_WING_YSM_YIELD;
    /**
     * 需求原文："能不能想办法把玩家一的代码套到女仆身上呢？当处于攻击模式/近战空袭且
     * 手中的武器为激流三叉戟时调用。"
     * 激流三叉戟时，"她的攻击"就是朝目标冲过去旋转一击（10 格内直接发起、旋转 20 tick、
     * 撞到就结算一次伤害），原本的普通挥砍由这条链路取代。默认开——这是"激流三叉戟"
     * 这个附魔存在的意义，关掉等于把她手里的激流三叉戟降级成普通三叉戟。
     */
    public static final ModConfigSpec.BooleanValue RIPTIDE_DASH_ENABLE;
    /**
     * 【R1228】主手激流三叉戟 + 攻击模式时，禁掉平A与跳劈，全部换成旋转冲刺。
     * 默认开——那一记平A/跳劈本来就会被旋转突进替换，起不了手时继续挥砍只会让
     * 「激流是一个位移手段」这件事看不出来。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_RIPTIDE_DASH_ONLY;
    /**
     * 攻击模式下主手「长矛核心」长矛时，把每一次普通挥砍换成持续冲锋：
     * 10 格内自动举矛、朝向目标积累相对速度，蓄力中断立即续上，目标离开就收矛。
     * 伤害/疲劳/击落坐骑全部由长矛模组自己的 onUseTick 结算，默认开。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_SPEAR_CHARGE;
    /**
     * 长矛空袭独立链路（像重锤猛击一样单开）：主手长矛 + 近战空袭时，
     * 先借用通用空袭的起飞方式，0.5 秒后由 {@link com.maidsmart.combat.SpearAirRaidBehavior}
     * 切换成幻翼的攻击方式与状态机（环绕 → 俯冲 → 长矛冲锋 → 惯性平飞 → 循环）。默认开。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_SPEAR_AIR_RAID;
    /**
     * ＋"而且三叉戟没有减少矢量的相关措施。"＋（第二版改完之后）"实测下来，起飞的时候女仆还是
     * 会飞的特别高……还是会轻松飞出100格。"＋（设计决定）"将激流三叉戟在起飞/俯冲/飞行突进的
     * 链路改为拟真烟花……数值跟玩家在水中使用三叉戟（还要判定附魔等级）一致。"
     * 【结论：力度照玩家在水里那一记、再整体 ×1.3，不打折；形状走烟花】力度 = 原版
     * {@code 3.0×(1+等级)/4 × 1.3}（I 1.75 / II 2.625 / III 3.5 格/tick，判附魔等级），按**玩家在水里的
     * 阻力 ×0.80/tick** 递减——行程（按递推式逐 tick 累加）I 7.6 / II 12.5 / III 17.3 格， 与玩家在水里放同一把三叉戟同量级。本项默认 **1.0**（一分不打折）：六百四十二 实测"照搬玩家 那一记偏慢（激流三甚至比俯冲自己飞还慢）"，所以**基线本身已经乘了 1.3**，本项是在那个基线 **之上**再乘；逐 tick 的推进形状（烟花式递推、竖直也一起管、整份可删）见 {@code MaidRiptideBoost}。 【为什么上一版按"雨里"算还是不对】六百四十 照的是"玩家在**雨**里那一记"（空气阻力 0.91 → 行程 17/25/33 格），而且只压**水平**速度——竖直分量没人管，而鞘翅滑翔对竖直几乎不衰减 （×0.98/tick），于是起飞就是"一路窜高"。六百四十一 起：数值换成"**水里**那一记"、 形状换成烟花（每 tick 把整个速度矢量钉在视线方向上），两个毛病一起治。 【什么时候调小 / 调大】想更省更稳（只拿它当"轻推一把"、或嫌耐久掉得快）往 0.1 调； 想回到原版那一记的手感调到 {@code 1 / 1.3 ≈ 0.77}；还想更猛可以往 2.0 调（上限）。 调到最小仍是原版力度的十分之一，不会变成"没有推力"。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_RIPTIDE_FLIGHT_SCALE;
    /**
     * 【R1227】激流突进的**起手距离**（格）：旧版写死 6 格——怪一退就再也冲不出去，而且撞到目标
     * 就地急停（位移 = 目标距离），读起来是"贴脸顶一下"，不像玩家那一记激流。本项只管"多远还能
     * 起手"，起手时机仍是她的攻击时机；位移由 {@code MaidTridentSpinBehavior} 的转向与穿出动量决定。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_RIPTIDE_DASH_RANGE;
    /**
     * 需求原文："加完模组之后有两种鞘翅不需要烟花也可以起飞。我觉得需要做相关的兼容，
     * 如果装配了这些物品，相当于同时满足了烟花以及推进物品的要求。"
     * 开 = 胸甲槽穿着「自推鞘翅」（见 {@link #COMBAT_SELF_WINGS_ITEMS}）的女仆：
     * ① 它算作推进剂（缺件提示 / 空袭激活 / 飞行跟随启动全部放行，**不需要烟花**）；
     * ② 我们替她施加那件鞘翅自己的推力（模组的推力只挂在玩家事件上，女仆收不到）。
     * 关 = 这一类物品退回"只是件会滑翔的胸甲"，空袭仍照旧要烟花/羽扇/法术/激流。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_SELF_WINGS;
    /**
     * 早期内部七百一十【自推鞘翅】·资格物品表。
     *
     * 默认 = 真正"不靠烟花也能飞"的那 8 件（翅膀外模之翼空域系 6 件 + 召唤术外模+ 两件）。
     * 两种写法：`modid:item`、`#命名空间:标签`。**注意只认胸甲槽**——原版滑翔闸门只认胸甲槽
     * 那一件，背包里有、胸甲不穿，她根本滑不起来（判据与"能滑翔"必须同口径）。
     */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> COMBAT_SELF_WINGS_ITEMS;
    /**
     * 早期内部七百一十【自推鞘翅】·推力倍数（默认 1.0，范围 0.2~3.0）。
     *
     * 乘在"沿视线那一份"上（{@code v ← v×gain + 视线×(add×本项)}）。1.0 = 照抄各件自己的数值。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_SELF_WINGS_SCALE;
    /**
     * 早期内部五百三十五：弩是否可以用**普通烟花**（无爆炸组件）当弹药（默认开）。
     *
     * 默认开 = 任意烟花都能当弩弹药，与原版 `CrossbowItem` 的弹药谓词一致
     * （玩家拿一叠普通烟花配弩照样能射）。
     * 关掉 = 只有**攻击性烟花**（合成时放了烟火之星、带 `Explosions` 的那种）才当弹药，
     * 普通烟花留着当飞行燃料，绝不被弩烧掉。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_CROSSBOW_PLAIN_FIREWORK;
    /**
     * 早期内部五百零三：远程空袭的**近身弹开**（默认开）。
     *
     * 需求："周围三格内出现怪物时女仆被弹开（强制加一个远离怪物的速度矢量），
     * 防止远程攻击时还往敌人身上飞、下落途中被贴脸打死。女仆自己被弹开更平衡，
     * 弹开敌人太超模（也保证狭小空间内敌人仍有命中的可能）。"
     */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_RANGED_PUSH;
    /**
     * 需求原文："空袭期间加个机制，如果以自身为圆心，半径100格范围内没有发现主人。
     * 立即执行一次传送到主人身边（等效拿排班表的传送）。防止女仆飞太高把目标打死后，
     * 自己回不来。"
     * 只在"她确实在空中"时生效（地面上交给同维度拉回那套更保守的规则）；距离按 3D 算，
     * 所以"飞太高"本身也会触发。完整口径见 {@code com.maidsmart.combat.MaidFlightRecall}。
     * <p>【早期内部六百九十二】守家（home）时**参照点与落点都是她的工作区圈心**，不是主人： ——守家的语义是"待在家里"，主人走多远都不该把她拽走；"飞太远回不来"照旧兜住，拉回家。
     */
    public static final ModConfigSpec.IntValue COMBAT_FLIGHT_RECALL_DISTANCE;
    /**
     * 需求原文："女仆能使用近战/远程空袭的默认武器（近战：鞘翅+重锤，远程：鞘翅+弓/枪械）
     * 的同时进行法术释放。"
     * 这是**叠加层**：不新增任务、不占武器位、不改三件套激活口径。女仆身上（背包 /
     * 饰品栏 / 主手任一）有法术书时，空袭途中会按 {@link #COMBAT_FLIGHT_SPELL_CAST_INTERVAL}
     * 的节奏向她当前的空袭目标发起一次施法；法术书放在**饰品栏**完全可用（法术模组
     * 自己的 ISpellContainer 扫描覆盖 curios，不看主手）。 需要装《女仆框架：权威血量》（女仆框架_spell）——没装时本项无任何效果 （软兼容，反射适配层见 {@code com.maidsmart.combat.MaidSpellCastCompat}）。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_SPELL_CAST;
    /**
     * 早期内部（2026-09-18）：空袭期间两次施法之间的最短间隔（tick，默认 20 = 1 秒）。
     *
     * 法术模组自己管吟唱/冷却，"放哪个法术"也是它随机挑（跳过冷却中与黑名单里的），
     * 这一项只管**我们这边的发起节奏**：不设间隔会让她在目标上方的那几 tick 里连续
     * 秒放法术，武器反而成了陪衬，与"用武器打的同时顺带放法术"的需求不符。
     */
    public static final ModConfigSpec.IntValue COMBAT_FLIGHT_SPELL_CAST_INTERVAL;
    /**
     * 早期内部（2026-09-18）：空袭期间的施法距离（格，默认 24）。
     *
     * 默认值刻意与法术模组自己的 {@code Config.maxSpellRange}（=24）对齐——它的任务行为
     * 用的就是这个上限。我们直连 provider 时它不替我们拦距离，所以这里自己判（3D 距离：
     * 空袭是立体作战，敌人在斜上方 20 格时水平距离早就出界）。
     */
    public static final ModConfigSpec.DoubleValue COMBAT_FLIGHT_SPELL_CAST_RANGE;
    /**
     * 需求：① 位移类法术用于**飞行加速**；② 用于**平地起飞**（来自法术模组作者转达的
     * 【为什么要分两类】ISS 里两类位移法术的**冲量方向**不同，行为逻辑因此也不同：
     * - 「升腾」`法术外模:ascension`：`motion = 视线水平分量 + (0,5,0)` —— 给**向上**初速；
     * - 「烈焰冲锋」`法术外模:burning_dash`：`forward.multiply(3,1,3).normalize().add(0,.25,0)`——
     *   **沿视线**冲刺，而且**垂直分量被保留**（水平只放大 3 倍），站在地上时还会先把她抬高 1.5 格。
     *   也就是说：**抬头瞄着放烈焰冲锋 = 也能起飞**（实测仰角 62° 时冲量 Y ≈ 0.98 格/tick）。 因此本组配置分成： - {@link #COMBAT_FLIGHT_DASH_CLIMB_SPELLS}「提供高度」：用于**起飞**与**补高**——施法前把她的 俯仰摆到抬头（并清掉法术模组那份施法目标，否则它施法前会把朝向拧平）； - {@link #COMBAT_FLIGHT_DASH_BOOST_SPELLS}「提供速度」：用于**飞行加速**——对着目标冲， 让法术模组自己的朝向逻辑生效即可。 一个法术可以**同时出现在两张表里**（烈焰冲锋默认就是这样：既顶得起人、也能在空中续速）。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_DASH_CLIMB;
    /** 早期内部五百七十二：「提供速度」那一类是否启用（默认开）——飞行途中对着目标冲刺续速 */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_DASH_BOOST;
    /** 早期内部五百七十二：「提供高度」的法术表（用于起飞与补高） */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> COMBAT_FLIGHT_DASH_CLIMB_SPELLS;
    /** 早期内部五百七十二：「提供速度」的法术表（用于飞行加速） */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> COMBAT_FLIGHT_DASH_BOOST_SPELLS;
    /**
     * 早期内部五百七十二：两次位移法术之间的最短间隔（tick，默认 40 = 2 秒）。
     * 这是我们这边的节流下限；会不会把法术模组自己的冷却压短见
     * {@link #COMBAT_FLIGHT_DASH_RESPECT_COOLDOWN}。
     */
    public static final ModConfigSpec.IntValue COMBAT_FLIGHT_DASH_INTERVAL;
    /**
     * 【口径：起飞不设限、加速照旧】"提供高度"（起飞/补高）**始终不受法术自身冷却约束**——
     * 只按 {@link #COMBAT_FLIGHT_DASH_INTERVAL} 的节奏放。依据有两条：
     * ① 本模组对**位移手段**一向是"让女仆比玩家宽松"：激流三叉戟那一套就是
     *   **忽略原版"必须在水中/雨中"的限制**（玩家做不到、女仆能做）；
     * ② "平地起飞"这个需求本身要求她**没有烟花也能持续飞**——若起飞也卡法术冷却，
     *   升腾 15 秒一记只能把她抬约 6 格、随后缓降（实测），需求就等于没满足。 本项管的是"提供速度"那一类（飞行加速）：开启时写回冷却取 `max(空袭位移间隔, 法术自身冷却)`（例：烈焰冲锋 10 秒），不会让空中冲刺比玩家更频繁； 关掉则那一类也完全按空袭间隔来。
     */
    public static final ModConfigSpec.BooleanValue COMBAT_FLIGHT_DASH_BOOST_RESPECT_COOLDOWN;

    // ================= 空袭数值（早期内部五百八十一：原来全是 MaidFlightCombatBehavior 里的硬编码常量，现在全部可调；配置面板：战斗与自保 → 空袭数值） =================
    /** 起飞段时长·近战（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_LAUNCH_TICKS_MELEE;
    /** 起飞段时长·远程（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_LAUNCH_TICKS_RANGED;
    /** 起飞仰角·近战（正切值）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_LAUNCH_CLIMB_TAN_MELEE;
    /** 起飞仰角·远程（正切值）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_LAUNCH_CLIMB_TAN_RANGED;
    /** 起飞触发距离（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_LAUNCH_RANGE;
    /** 占位高度容差（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_ALTITUDE_TOLERANCE;

    /** 起跳等待上限（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_JUMP_TICKS;
    /** 烟花最小间隔（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_FIREWORK_COOLDOWN;
    /** 羽扇最小间隔（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_FAN_COOLDOWN;
    /** 收翅俯冲触发距离（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_SMASH_RANGE;
    /** 猛击命中判定距离（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_SMASH_HIT_RANGE;
    /** 范围强制命中半径（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_FORCED_HIT_RADIUS;
    /** 猛击下落加成门槛（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_SMASH_MIN_FALL;
    /** 猛击段最长（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_SMASH_MAX_TICKS;
    /** 长矛空袭·幻翼态：起飞后多久接管（tick，默认 10 = 0.5 秒） */
    public static final ModConfigSpec.IntValue AIR_RAID_SPEAR_RECOVER_TICKS;
    /** 长矛空袭·幻翼态：单次俯冲最长 tick */
    public static final ModConfigSpec.IntValue AIR_RAID_SPEAR_MAX_TICKS;
    /** 长矛空袭·幻翼态：进入冲锋前补一记烟花加速的距离（格） */
    public static final ModConfigSpec.DoubleValue AIR_RAID_SPEAR_PASS_RANGE;
    /** 长矛空袭·幻翼态：命中后惯性平飞时长（tick，默认 20 = 1 秒） */
    public static final ModConfigSpec.IntValue AIR_RAID_SPEAR_BOOST_INTERVAL;
    /** 长矛空袭·幻翼态：速度每 tick 衰减比例（0.001 = 0.1%） */
    public static final ModConfigSpec.DoubleValue AIR_RAID_SPEAR_DECAY_PER_TICK_MIGRATED;
    /** 长矛空袭·幻翼态：累计最大衰减比例（0.5 = 50%） */
    public static final ModConfigSpec.DoubleValue AIR_RAID_SPEAR_MAX_DECAY;
    /** 俯仰限幅·抬头（度）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_MAX_PITCH_UP;
    /** 俯仰限幅·低头（度）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_MAX_PITCH_DOWN;
    /** 盘旋半径（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_ORBIT_RADIUS;
    /** 【早期内部六百九十三】锁敌后离敌的最远距离（格）。数值口径见 MaidFlightCombatBehavior.orbitMaxCfg */
    public static final ModConfigSpec.DoubleValue AIR_RAID_ORBIT_MAX;
    /** 【早期内部七百〇四】空袭离敌最小距离（格）——盘旋半径硬下限 + 近战俯冲前的拉开门槛。见 MaidFlightCombatBehavior.airMinStandoffCfg */
    public static final ModConfigSpec.DoubleValue AIR_RAID_MIN_STANDOFF;
    /** 【早期内部七百〇六】空袭离敌最低高度（格）——远程空袭盘旋的硬地板。见 MaidFlightCombatBehavior.airMinAboveHeightCfg */
    public static final ModConfigSpec.DoubleValue AIR_RAID_MIN_ABOVE_HEIGHT;
    /** 期望盘旋高度（目标上方格数）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_HOLD_HEIGHT;
    /** 高度修正增益。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_HOLD_GAIN;
    /** 高度修正偏置（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_HOLD_BIAS;
    /** 掉高容差（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_BOOST_DROP;
    /** 盘旋抬头上限（度）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_ORBIT_UP_MAX;
    /** 盘旋低头上限（度）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_ORBIT_DOWN_MAX;
    /** 掉高补推间隔（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_RANGED_BOOST_INTERVAL;
    /** 补推抬头窗口（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_RANGED_BOOST_AIM_TICKS;
    /** 补推仰角（度）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_BOOST_PITCH;
    /** 远程开火基础间隔（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_RANGED_SHOT_COOLDOWN;
    /** 远程射程（格，弓弩）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_ATTACK_RANGE;
    /** 【早期内部六百八十二】空袭·有效开火距离（格；0 = 不限）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_FIRE_RANGE;
    /** 弹开触发半径（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_PUSH_RADIUS_MIGRATED;
    /** 弹开水平速度。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_PUSH_SPEED_MIGRATED;
    /** 弹开抬升速度。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_RANGED_PUSH_UP_MIGRATED;
    /** 弹开保持（tick）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.IntValue AIR_RAID_RANGED_PUSH_TICKS;
    /** 冲刺最小距离（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_DASH_BOOST_MIN_RANGE;
    /** 冲刺最大距离（格）。数值口径见 {@code com.maidsmart.combat.MaidFlightCombatBehavior} 里的同名访问器 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_DASH_BOOST_MAX_RANGE;
    /** 早期内部六百〇六：俯冲段冲刺加速总开关（默认开） */
    public static final ModConfigSpec.BooleanValue AIR_RAID_DIVE_BOOST;
    /** 早期内部六百〇六：俯冲段两次加速之间的最短间隔（tick，默认 30） */
    public static final ModConfigSpec.IntValue AIR_RAID_DIVE_BOOST_INTERVAL;
    /** 早期内部六百〇六：俯冲段加速的最近距离（格，默认 5） */
    public static final ModConfigSpec.DoubleValue AIR_RAID_DIVE_BOOST_MIN_RANGE;
    /** 早期内部六百〇六：俯冲段加速的最远距离（格，默认 40） */
    public static final ModConfigSpec.DoubleValue AIR_RAID_DIVE_BOOST_MAX_RANGE;
    /** 早期内部六百〇六：俯冲段一口加速补多少速度（格/tick，默认 0.55） */
    public static final ModConfigSpec.DoubleValue AIR_RAID_DIVE_BOOST_IMPULSE;
    /** 早期内部六百〇六：俯冲段是否把烟花当加速手段（默认开） */
    public static final ModConfigSpec.BooleanValue AIR_RAID_DIVE_BOOST_FIREWORK;
    /** 俯冲段冲刺·烟花力度倍数（默认 1.4，早期内部六百一十五 新增）：俯冲时那一枚挂载烟花的推力系数 × 它（原版不动点 1.7 倍视线 → 1.7×倍数）；1.0 = 完全照原版，不额外消耗烟花 */
    public static final ModConfigSpec.DoubleValue AIR_RAID_DIVE_BOOST_FIREWORK_SCALE;
    /** 早期内部六百〇六：俯冲段是否把羽扇当加速手段（默认关——原式那份竖直升力会把俯冲顶成平飞） */
    public static final ModConfigSpec.BooleanValue AIR_RAID_DIVE_BOOST_FAN;
    /** 俯冲段冲刺·用激流三叉戟（默认开，早期内部六百三十四）：方向不变（她此刻的视线 = 朝下扎），力度照原版矢量 */
    public static final ModConfigSpec.BooleanValue AIR_RAID_DIVE_BOOST_RIPTIDE;
    /** 掉高补推·用激流三叉戟（默认开，早期内部六百三十四）：**先把机头抬到补推仰角**再沿视线推原版矢量——PvP 玩家的"激流抬升" */
    public static final ModConfigSpec.BooleanValue AIR_RAID_RANGED_BOOST_RIPTIDE;
    // ================= 空袭轰炸（早期内部五百八十七：近战空袭打完放炸弹 + 远程空袭投掷 TNT。
    //   配置面板：战斗与自保 → 空袭数值 → ⑦ 轰炸；口径与反编译实证见 com.maidsmart.combat.MaidBombing） =================
    /** 近战空袭轰炸总开关（默认开） */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_ENABLE;
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_END_CRYSTAL;
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_RESPAWN_ANCHOR;
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_BED;
    /** 远程空袭投掷 TNT（默认开） */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_TNT;
    /** 起爆延迟（tick，默认 10 = 0.5 秒） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_FUSE;
    /** 投掷 TNT 的引信（tick，默认 40 = 2 秒） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_TNT_FUSE;
    /** 投掷 TNT 的间隔（tick，默认 120 = 6 秒） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_TNT_INTERVAL;
    /** 投掷初速（格/tick，默认 0.9） */
    public static final ModConfigSpec.DoubleValue COMBAT_BOMBING_TNT_SPEED;
    /** 爆炸是否破坏方块（默认关） */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_BREAK_BLOCKS;
    /** 爆炸是否伤到主人/友军（默认关） */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_HURT_FRIENDLY;
    /** 女仆放置物的淡粉色标记（默认开，纯客户端渲染） */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_PINK_MARK;
    /** 投掷索敌半径（格，默认 12） */
    public static final ModConfigSpec.DoubleValue COMBAT_BOMBING_TNT_RANGE;
    /** 残血连投阈值（默认 0.7） */
    public static final ModConfigSpec.DoubleValue COMBAT_BOMBING_TNT_BURST_RATIO;
    /** 连投最多几发（默认 3） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_TNT_BURST_COUNT;
    /** 炸弹底座回收延迟（秒，默认 10；0 = 起爆即回收） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_RECLAIM_SECONDS;
    /** 方块与『挂水晶 / 充能』之间的可见间隔（tick，默认 10 = 0.5 秒；早期内部五百九十一） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_PLACE_GAP;
    /** 维度闸（默认开；早期内部五百九十一）：只在原版会爆炸的维度开放重生锚 / 床链路 */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_DIMENSION_GUARD;
    /** TNT 追踪（默认开，早期内部五百九十：只改方向、速度不变） */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_TNT_TRACK;
    /** TNT 追踪时长（tick，默认 10 = 0.5 秒；早期内部五百九十一，0 = 不追踪） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_TNT_TRACK_TICKS;
    /** 重生锚是否需要萤石（默认 true = 原版口径；早期内部五百九十二回到"要一颗"） */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_ANCHOR_NEEDS_GLOWSTONE;
    /** 整条轰炸链路的最短间隔（tick，默认 200 = 10 秒；早期内部五百九十二） */
    public static final ModConfigSpec.IntValue COMBAT_BOMBING_BOMB_INTERVAL;
    /** 动作表现总开关（默认开；早期内部五百九十四）：放置 / 充能 / 投掷时副手亮一下 */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_POSE;
    /** 爆炸火焰改粉色（默认开；早期内部五百九十七）：重生锚 / 床那一炸生成的火换成粉色火 */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_PINK_FIRE;
    /** 粉色火焰是否渲染（默认开；早期内部五百九十七）：关 = 火还在（按下面那条决定伤不伤人）但不画出来 */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_FIRE_RENDER;
    /** 火焰伤害保护（默认开；早期内部五百九十七）：玩家与女仆免疫这种火的点燃与掉血 */
    public static final ModConfigSpec.BooleanValue COMBAT_BOMBING_FIRE_PROTECT;
    /** 第三方玩法模式黑名单（默认开；早期内部五百九十起：傀儡装配「傀儡师」禁止自主切入；早期内部九百九十二加 真正的力量「拔刀剑模式」/ 战斗动画外模联动「战斗模式」——可切入、切入后让位） */
    public static final ModConfigSpec.BooleanValue COMPAT_PUPPET_BLACKLIST;
    /** 【R1227】让位名单的自填部分（一行一条 `uid` 或 `uid=显示名`，支持 `命名空间:*`）—— 给"没被内置名单收录、但同样自带一整套战斗玩法"的模组任务留的口子 */
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> COMPAT_YIELD_TASKS;

    // 早期内部四百零二：低血量自动回魂符（参考 maid_survival——受致死伤害且无保命
    // 物品时，把女仆收进主人背包的空魂符，免去神龛复活；冷却防反复收放）
    public static final ModConfigSpec.BooleanValue SOUL_SPELL_ENABLE;
    public static final ModConfigSpec.BooleanValue SOUL_SPELL_LETHAL_GUARD;
    public static final ModConfigSpec.DoubleValue SOUL_SPELL_OWNER_RADIUS;
    public static final ModConfigSpec.IntValue SOUL_SPELL_COOLDOWN_SECONDS;
    // 早期内部四百一十六：女仆自动复活（死亡后墓碑到期消失，在主人重生点复活）
    public static final ModConfigSpec.BooleanValue AUTO_RESURRECT_ENABLE;
    public static final ModConfigSpec.IntValue AUTO_RESURRECT_DELAY_SECONDS;
    public static final ModConfigSpec.DoubleValue AUTO_RESURRECT_HEALTH_RATIO;
    // 早期内部四百二十六：复活时机（0 = 延迟秒后复活；1 = 次日黎明复活，照驯养革新宠物床）
    public static final ModConfigSpec.IntValue AUTO_RESURRECT_TIMING;
    // 早期内部：水桶垫水（岩浆逃生——放水 1 秒后收回，水桶不消耗；击退搭高垫水
    // 早期内部 已删除）
    public static final ModConfigSpec.BooleanValue COMBAT_WATER_BUCKET_LAVA;
    // 早期内部：搭高安全高度（补完目标，与落地水触发高度配合）
    public static final ModConfigSpec.IntValue COMBAT_PILLAR_SAFE_HEIGHT;
    // 早期内部八百二十：搭高目标高度改为"高于敌人多少格"（对抗远程 Boss/监守者）
    public static final ModConfigSpec.IntValue COMBAT_PILLAR_ABOVE_ENEMY;
    // 早期内部一百五十三/一百五十四：女仆框架 保护饰品识别（火焰/溺水）——佩戴时对应环境危险不再惊慌
    public static final ModConfigSpec.BooleanValue COMBAT_FIRE_PROTECT_BAUBLE;
    public static final ModConfigSpec.BooleanValue COMBAT_DROWN_PROTECT_BAUBLE;
    // 早期内部一百五十五：保命物品（绀珠之药/不死图腾）下是否保留逃跑
    public static final ModConfigSpec.BooleanValue COMBAT_FLEE_WITH_SAVE_ITEM;

    // 早期内部：被动技能（玩家贴身辅助）阈值——喂食/治疗/插火把/共享盾牌/图腾
    public static final ModConfigSpec.BooleanValue AID_OWNER_ENABLE;
    // 早期内部：女仆之间互相支援（同主人、16 格内的姐妹低血/着火时投药水/喂食）
    public static final ModConfigSpec.BooleanValue AID_MAID_MUTUAL;
    // 早期内部七百七十一：支援范围扩大到其他友方单位（主人的其他宠物 / 同主人的
    // 诡厄仆从等——判据 = OwnableEntity 且主人 UUID 相同；只给药水/金苹果/牛奶蜂蜜）
    public static final ModConfigSpec.BooleanValue AID_FRIENDLY_UNITS;
    // 早期内部八百一十七：是否支援亡灵单位（僵尸/骷髅仆从、凋灵系等 isInvertedHealAndHarm 生物）——
    // 关掉 = 支援链跳过一切亡灵目标（不改两张分类表，只是不再对亡灵动手）
    public static final ModConfigSpec.BooleanValue AID_UNDEAD_UNITS;
    public static final ModConfigSpec.IntValue AID_FOOD_THRESHOLD;
    // 早期内部五百一十九：投喂食物黑名单（通用判定 + 黑名单）
    public static final ModConfigSpec.ConfigValue<List<? extends String>> AID_FOOD_BLACKLIST;
    // 早期内部八百一十七：支援物品两张表（通用 / 亡灵）——条目 = 「键=分类」（对策/增益/回复/禁用）
    public static final ModConfigSpec.ConfigValue<List<? extends String>> AID_SUPPORT_CATEGORY;
    /** 早期内部八百一十七：亡灵支援表——对亡灵（生死颠倒）单独一张，因为治疗药水对亡灵是扣血 */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> AID_SUPPORT_CATEGORY_UNDEAD;
    // 早期内部八百一十七（续）：女仆【自己】用药水/吃食物是否也共用上面两张支援分类表
    // （默认开——与「支援女仆」同一份白名单；关掉 = 自用退回旧行为，不看这两张表）
    public static final ModConfigSpec.BooleanValue AID_SELF_USE;
    // 早期内部五百七十一：喂水（软联动「口渴」口渴模组 Was Taken，modid=thirst）——判定位点 =
    // 主人口渴值。模组不在场时这两项【不注册】（保持 null，配置文件与面板都不出现；
    // 需求原文："如果没有装这个模组，那么此配置项目不会出现"）
    public static final ModConfigSpec.IntValue AID_THIRST_THRESHOLD;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> AID_DRINK_WHITELIST;
    /**
     * 早期内部五百七十六【喂水最低水质】（0-3，默认 2 = 可接受的）：喂水时**装水容器**必须达到这个
     * 水质等级（口渴模组自己的四档：0 肮脏 / 1 有点脏 / 2 可接受的 / 3 纯净）。
     *
     * 反馈："口渴模组对水的品质是有要求的，如果女仆给玩家喂脏水那么反而会耽误玩家。"
     * 只对"装水容器"生效（果汁/牛奶这类没有水质概念的饮品不受影响）；0 = 脏水也喂。
     */
    public static final ModConfigSpec.IntValue AID_DRINK_MIN_PURITY;
    public static final ModConfigSpec.DoubleValue AID_HEALTH_THRESHOLD;
    public static final ModConfigSpec.BooleanValue TORCH_PLACER_ENABLE;
    // 早期内部六十二：女仆着火不传主人
    public static final ModConfigSpec.BooleanValue MAID_FIRE_GUARD;
    public static final ModConfigSpec.IntValue TORCH_DARK_THRESHOLD;
    public static final ModConfigSpec.BooleanValue SHIELD_SHARE_ENABLE;
    /** 【R1191】共享盾牌：触发阈值（%）、距离（格）、冷却（tick，按主人计） */
    public static final ModConfigSpec.IntValue SHIELD_SHARE_MIN_DURA;
    public static final ModConfigSpec.IntValue SHIELD_SHARE_DIST;
    public static final ModConfigSpec.IntValue SHIELD_SHARE_COOLDOWN;
    /** 【R1194】换盾取材：允许从精妙/旅行者背包取；换盾时是否冒气泡 */
    public static final ModConfigSpec.BooleanValue SHIELD_SHARE_EXTRA;
    public static final ModConfigSpec.BooleanValue SHIELD_SHARE_BUBBLE;
    /** 【R1194】不死图腾拆成两条：救主人 / 女仆互救（含各自搜索距离） */
    public static final ModConfigSpec.BooleanValue TOTEM_SHARE_OWNER;
    public static final ModConfigSpec.BooleanValue TOTEM_SHARE_MAID;
    public static final ModConfigSpec.IntValue TOTEM_SHARE_OWNER_DIST;
    public static final ModConfigSpec.IntValue TOTEM_SHARE_MAID_DIST;
    // 早期内部：玩家对女仆伤害策略（0=女仆框架原版÷5封顶2 / 1=完全免疫 / 2=无限制 / 3=有上限）
    public static final ModConfigSpec.IntValue PLAYER_DAMAGE_MODE;
    public static final ModConfigSpec.DoubleValue PLAYER_DAMAGE_MAID_CAP;

    // ================= 杂项 =================
    public static final ModConfigSpec.IntValue MISC_COOK_RADIUS;
    public static final ModConfigSpec.IntValue MISC_BREW_RADIUS;
    public static final ModConfigSpec.IntValue MISC_PROCESS_COOLDOWN;
    // 早期内部一百五十七：熔炉兼容矿物类可烧制物（带矿物/原料标签且有熔炉配方）
    public static final ModConfigSpec.BooleanValue MISC_COOK_SMELT_ORES;
    // 早期内部一百八十二：通用可烧制物回退（有熔炉配方且非装备类即喂，装备类永不熔）
    public static final ModConfigSpec.BooleanValue MISC_COOK_SMELT_ANY;
    // 早期内部一百八十三（反馈："增加女仆散步的频率和速度"）：散步行为开关组
    public static final ModConfigSpec.BooleanValue MISC_STROLL_ENABLED;
    public static final ModConfigSpec.IntValue MISC_STROLL_INTERVAL;
    public static final ModConfigSpec.IntValue MISC_STROLL_RADIUS;
    public static final ModConfigSpec.DoubleValue MISC_STROLL_SPEED;
    // 早期内部四百一十八（反馈："让女仆床和玩家床的代码互通。女仆和玩家可以互相使用对方的床"）
    public static final ModConfigSpec.BooleanValue MISC_BED_INTEROP;
    // 早期内部四百二十一：冷却可视化 HUD（女仆复活倒计时 / 回魂符冷却显示在玩家屏幕上）
    public static final ModConfigSpec.BooleanValue MISC_COOLDOWN_HUD;
    // 早期内部四百四十三：悬空禁搭方块（自保搭高/搭路/挖矿垫脚/伐木垫脚统一闸口）
    public static final ModConfigSpec.BooleanValue MISC_NO_PLACE_IN_AIR;
    // 早期内部五百三十六：不得搭在主人身上（目标格被主人碰撞箱占着就不搭——
    // 防把主人挤住/卡住；覆盖四个自主搭块模块 + 插火把 + smart_place + 蓝图/碑石建造）
    public static final ModConfigSpec.BooleanValue MISC_NO_PLACE_ON_OWNER;
    // 早期内部四百四十八：蛋糕"可食用"特性开关（默认开——关掉后蛋糕不再是可吃物品）
    public static final ModConfigSpec.BooleanValue MISC_CAKE_EDIBLE;
    // 早期内部一百五十八：兼容高炉与烟熏炉（烟熏炉按烟熏配方喂生食、高炉按高炉配方喂矿石/粗金属）
    public static final ModConfigSpec.BooleanValue MISC_COOK_SMOKER_BLAST;
    // 【R1101】熔炉等价族：方块不是熔炉类、方块实体却继承原版熔炉的模组炉
    public static final ModConfigSpec.BooleanValue MISC_COOK_FURNACE_FAMILY;
    // 【R1101】营火/灵魂营火烹饪（摆食材→烧好捡回，绝不站火格）
    public static final ModConfigSpec.BooleanValue MISC_COOK_CAMPFIRE;
    // 早期内部三百：烧木材开关（默认关——木材类默认黑名单不烧，勾选后才烧）
    public static final ModConfigSpec.BooleanValue MISC_COOK_BURN_WOOD;
    // 早期内部六百五十二：烧制清单——四张面板可编辑的名单（默认全空 = 行为与旧版一字不变）
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MISC_COOK_SMELT_ALLOW;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MISC_COOK_SMELT_DENY;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MISC_COOK_FUEL_ALLOW;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MISC_COOK_FUEL_DENY;
    // 早期内部三百一十一：宰杀任务阈值（同种牲畜超过此数才杀，默认 5）
    public static final ModConfigSpec.IntValue MISC_SLAUGHTER_COUNT;
    // 早期内部三百一十八：宰杀扫描半径（默认 16，旧版硬编码 5×5 扫不到远处牲畜）
    public static final ModConfigSpec.IntValue MISC_SLAUGHTER_RADIUS;
    public static final ModConfigSpec.IntValue MISC_BUBBLE_LIMIT_MS;
    /** 【R1109】本模组加入的气泡与系统消息总开关（关 = 全部静默，不含原版/别的模组） */
    public static final ModConfigSpec.BooleanValue MISC_PROMAID_HINTS;
    /** 【R1146】右击叫醒睡着的女仆（默认开）。 */
    public static final ModConfigSpec.BooleanValue MISC_RIGHT_CLICK_WAKE;
    public static final ModConfigSpec.BooleanValue MISC_SCHEDULE_BUBBLE_ENABLED;
    public static final ModConfigSpec.DoubleValue MISC_SCHEDULE_BUBBLE_RADIUS;
    public static final ModConfigSpec.BooleanValue MISC_PICKUP_PRIORITY;
    /** 早期内部八百三十五：拾取目标按价值重排（原版低价值物品降权排后；DIY 预设会关掉） */
    public static final ModConfigSpec.BooleanValue MISC_PICKUP_VALUE_REORDER;
    // 早期内部：烹饪/酿造垂直搜索范围（早期内部 整理任务已删除，仅烹饪/酿造使用）
    public static final ModConfigSpec.IntValue MISC_VERTICAL_RANGE;
    // 早期内部：酿造自动下料（true=自动两阶段酿药 / false=只维持：补燃料+收成品，
    // 不主动下料——配合 LLM 指令指定目标药水）
    public static final ModConfigSpec.BooleanValue MISC_BREW_AUTO;
    // 早期内部：女仆框架 原生任务通用呆滞修复（总开关）
    public static final ModConfigSpec.BooleanValue MISC_NATIVE_TASK_SMOOTH;
    // 早期内部：干活不被打断（吃饭/偷吃/恐慌/切班拉回，总开关）
    public static final ModConfigSpec.BooleanValue MISC_WORK_UNINTERRUPTED;
    // 早期内部：产出型任务专项增强（农场连收连种 / 钓鱼主动找水带坐垫）
    public static final ModConfigSpec.BooleanValue MISC_PRODUCE_TASK_ENHANCE;
    // 早期内部：跟随女仆跨维度传送（主人换维度后 5 秒内传送到主人身边）
public static final ModConfigSpec.BooleanValue MISC_DIMENSION_FOLLOW;
    public static final ModConfigSpec.BooleanValue MISC_MAID_CHUNK_LOAD;
    // 早期内部一百三十四：同维度远距拉回（跨区块传送的补丁——女仆框架 只拉"非home
    // 非工作"的跟随女仆且传送可能静默失败，这里补统一兜底）
    public static final ModConfigSpec.BooleanValue MISC_MAID_SAME_DIM_PULL;
    public static final ModConfigSpec.IntValue MISC_MAID_SAME_DIM_DIST;
    // 早期内部一百八十八（反馈："传送机制不检测 Y 轴。女仆搭得太高不会自己传送下来"）
    public static final ModConfigSpec.IntValue MISC_MAID_SAME_DIM_VERTICAL;
    /**
     * <p>远距离传送后"女仆在服务端活着、客户端却看不见她"的根因是**客户端插值被冻住**：
     * 大跳变让客户端走 {@code Entity.lerpTo(目标, 3 步)}，第一步落点恰好是起终点的 1/3；
     * 若那个落点在客户端没加载的区块里，实体就脱离 tick 列表、插值永久冻结在 1/3，
     * 她所在 section 未编译 → 模型与碰撞箱一起消失（服务端一切正常、还能打怪搭路）。
     * <p>开启后：{@code ServerEntity.sendChanges} 检测到位置基线大跳变时拦下传送包，
     * 改用"删+生成"让客户端整个重建（坐标一次到位、不经插值），并在 1 秒后再补一枪 （那时传送已生效，生成包才带玩家身边的新坐标）。机制与上游开源项目 2415564388/maidsync（MIT）一致。
     */
    public static final ModConfigSpec.BooleanValue MISC_MAID_TELEPORT_REBUILD;
    /** R1380：金色描边只给"本模组物品打的光"（见 MaidGlowGoldMixin） */
    public static final ModConfigSpec.BooleanValue MISC_GOLD_OUTLINE;
    /** 早期内部七十九：受困救援（下界基岩顶/虚空自动传回主人身边） */
    public static final ModConfigSpec.BooleanValue MISC_MAID_RESCUE;
    // 早期内部一百五十一：跟随收紧（每 tick 重断言跟随目标，平常跟随在 4 格内）
    public static final ModConfigSpec.BooleanValue MISC_FOLLOW_TIGHTEN;
    // 早期内部八百一十四：干活时把移速压回 0 好感档（战斗/空闲保持原样）
    public static final ModConfigSpec.BooleanValue MISC_WORK_SPEED_LEVEL0;
    // 早期内部八百一十五：干活时闲逛不出圈（跟随模式也给一个圈，防"以极高速度满地图窜"）
    public static final ModConfigSpec.BooleanValue MISC_WORK_STAY_IN_CIRCLE;
    // 早期内部八百一十五：河童的罗盘优先（排班/建造不覆盖玩家用罗盘画的圈）
    public static final ModConfigSpec.BooleanValue MISC_COMPASS_PRIORITY;
    // 早期内部八百一十六：非战斗模式下女仆移速硬上限（不许比玩家快）
    public static final ModConfigSpec.BooleanValue MISC_NONCOMBAT_SPEED_CAP;
    public static final ModConfigSpec.DoubleValue MISC_NONCOMBAT_MAX_SPEED;
    // 早期内部一百五十二：有增益也喂牛奶（很多装备/饰品带永久增益，旧版"无增益才喝"导致中毒/凋零也不解）
    public static final ModConfigSpec.BooleanValue MISC_MILK_FEED_WITH_BUFF;
    /** 早期内部八十九：寻路危险方块避让（女仆寻路绕开岩浆/火等） */
    public static final ModConfigSpec.BooleanValue MISC_DANGER_AVOID;
    /** 早期内部八十九：危险方块表（注册名列表，可增删） */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MISC_DANGER_BLOCKS;
    /** 早期内部九十：险境脱离——已身处危险方块上时自动挪到最近安全格 */
    public static final ModConfigSpec.BooleanValue MISC_DANGER_ESCAPE;
    /** 早期内部八百二十一：营火/灵魂营火补进默认危险表的一次性迁移标记（内部） */
    public static final ModConfigSpec.BooleanValue DANGER_CAMPFIRE_MIGRATED;
    /** R1130：营火烹饪开关「旧默认关 → 现默认开」的一次性迁移标记（内部） */
    public static final ModConfigSpec.BooleanValue COOK_CAMPFIRE_MIGRATED;
    // 早期内部九十四：运行日志总开关（游戏目录/logs/promaid.log）
    public static final ModConfigSpec.BooleanValue MISC_LOG_ENABLED;
    /**
     * 早期内部八百三十五：当前预设模式（{@code default} / {@code diy}）。
     *
     * <p>只记录"上一次点的是哪个模式"，供手册首页「DIY / 默认模式」页与配置面板显示；切模式的实际动作在
     * {@code com.maidsmart.config.MaidConfigPreset}。DIY = 全模组不介入女仆行为（像 女仆框架 原版）。
     */
    public static final ModConfigSpec.ConfigValue<String> MISC_PRESET_MODE;
    // 早期内部：农场连锁收获 / 收获物自动收集（默认关闭）
    public static final ModConfigSpec.BooleanValue MISC_CHAIN_HARVEST;
    public static final ModConfigSpec.BooleanValue MISC_AUTO_COLLECT;
    /** 早期内部六百三十六【精妙背包适配】：自己的背包满了之后，再试她身上的"额外容器"
     *  （饰品栏里的精妙背包 / 旅行者背包，女仆框架 的 compat.extracontainer 体系，见
     *  {@code com.maidsmart.tool.MaidExtraContainer}）——默认开 */
    public static final ModConfigSpec.BooleanValue MISC_BACKPACK_OVERFLOW;
    /** 存储外模（存储外模）存储联动总开关——**默认关**（会真实搬动物品，且依赖第三方存储模组） */
    public static final ModConfigSpec.BooleanValue MISC_BD_STORAGE;
    /* ---------------- 早期内部六百七十三：仿创造飞行（给"创造飞行类物品"的女仆版） ---------------- */

    /** 仿创造飞行总开关（默认关，可选功能） */
    public static final ModConfigSpec.BooleanValue MISC_FREE_FLIGHT;
    /** 资格物品表：命中的物品让她能飞（支持 #命名空间:标签） */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MISC_FREE_FLIGHT_ITEMS;
    /** 资格效果表：命中的药水效果让她能飞 */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> MISC_FREE_FLIGHT_EFFECTS;
    /** 通用启发式：她的重力属性 ≈ 0 也算资格（覆盖任何"重力归零"型来源） */
    public static final ModConfigSpec.BooleanValue MISC_FREE_FLIGHT_GRAVITY;
    /** 滑翔时改用模型自己的鞘翅动画（默认关 = 沿用作者的游泳动画） */
    public static final ModConfigSpec.BooleanValue MISC_DIVE_ANIM;

    public static final ModConfigSpec.BooleanValue MISC_SPEAR_CHARGE_ANIM;

    public static final ModConfigSpec.BooleanValue MISC_GLIDE_ELYTRA_ANIM;
    /** R1666：切磋保护（默认开）——只在玩家主动挑战的场次里生效的一整套平衡削弱 */
    public static final ModConfigSpec.BooleanValue MISC_ANGEL_DUEL_PROTECTION;
    /** R1702：切磋败北死亡动作——true = 星之魔女 death，false = 更多动画 death_fall（被推倒） */
    public static final ModConfigSpec.BooleanValue MISC_ANGEL_DUEL_DEATH_STAR_WITCH;
    /** R1709：天使不拆方块（默认关）——飞行走廊的破障整段停用 */
    public static final ModConfigSpec.BooleanValue MISC_ANGEL_NO_BLOCK_BREAK;
    /** R1849：殉道坛生成开关（默认关）——关闭时不加载/不生成坛维度，殉道之羽只给提示。 */
    public static final ModConfigSpec.BooleanValue MISC_ANGEL_ALTAR;
    /** R1791/R1844：殉道坛天使生成点与玩家传送点的三轴偏移（相对坛心地面 / 生成点），默认值即旧版落点。 */
    public static final ModConfigSpec.DoubleValue MISC_ALTAR_SPAWN_X;
    public static final ModConfigSpec.DoubleValue MISC_ALTAR_SPAWN_Y;
    public static final ModConfigSpec.DoubleValue MISC_ALTAR_SPAWN_Z;
    public static final ModConfigSpec.DoubleValue MISC_ALTAR_TELEPORT_X;
    public static final ModConfigSpec.DoubleValue MISC_ALTAR_TELEPORT_Y;
    public static final ModConfigSpec.DoubleValue MISC_ALTAR_TELEPORT_Z;
    /** R1712：装了 Sodium / Iris 这类模组时，核心 RenderType 的叠加层是否照常显示（默认开） */
    public static final ModConfigSpec.BooleanValue MISC_OVERLAY_UNDER_SHADERS;
    /** 【R1194】滑翔时套游泳姿态（默认开）；关 = 完全按 女仆框架 原版的空中姿态 */
    public static final ModConfigSpec.BooleanValue MISC_GLIDE_SWIM;
    /** 多人服务器：配置以服务端为准（默认关；开启后全服以服务端那一份为准，非 OP 只读，仅 OP 可改） */
    public static final ModConfigSpec.BooleanValue MISC_SERVER_FORCED_CONFIG;
    /** 智能待命（默认开）：主人停下就落地站到脚边，而不是一直悬着 */
    public static final ModConfigSpec.BooleanValue MISC_FREE_FLIGHT_IDLE;
    /** 主人静止多少秒后落地待命（默认 3） */
    public static final ModConfigSpec.IntValue MISC_FREE_FLIGHT_IDLE_SECONDS;
    /** 落地待命的贴近距离（格，默认 2）——交互（喂食/摸头）需要她在 3 格内 */
    public static final ModConfigSpec.IntValue MISC_FREE_FLIGHT_NEAR_DIST;
    /** 【早期内部六百八十八】仿创造飞行·走路的活也交给飞（默认开）：够远 / 要上下的走位改成飞过去 */
    public static final ModConfigSpec.BooleanValue MISC_FREE_FLIGHT_TRAVEL;
    /** 【早期内部六百八十八】仿创造飞行·超过这么远就改飞（格，默认 8） */
    public static final ModConfigSpec.DoubleValue MISC_FREE_FLIGHT_TRAVEL_DIST;
    // 早期内部：农场连锁收获数量上限
    public static final ModConfigSpec.IntValue MISC_CHAIN_HARVEST_LIMIT;
    /** 早期内部二百三十四：女仆手持光源发实光（隐藏光块跟随）总开关 */
    public static final ModConfigSpec.BooleanValue MISC_HELD_LIGHT_ENABLED;
    // 早期内部：农场批量种植 / 上限（与连锁收获同格式）
    public static final ModConfigSpec.BooleanValue MISC_BATCH_PLANT;
    public static final ModConfigSpec.IntValue MISC_BATCH_PLANT_LIMIT;
    // 早期内部三百五十二：树苗骨粉催熟（伐木女仆背包有骨粉时对身边树苗催熟）
    public static final ModConfigSpec.BooleanValue MISC_MAID_BONEMEAL_SAPLING;
    // 早期内部三百五十五：农场作物骨粉催熟（农场女仆背包有骨粉时对身边未成熟作物催熟）
    public static final ModConfigSpec.BooleanValue MISC_MAID_BONEMEAL_FARM;
    /** 【R1691】骨粉催熟作物黑名单：名单里的方块农场女仆不再用骨粉催熟（默认空 = 全部可催）。 */
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> MISC_MAID_BONEMEAL_CROP_BLACKLIST;
    // 早期内部：排班表系统全局开关（关闭后排班调度器停摆——已保存的日程保留，重开恢复）
    public static final ModConfigSpec.BooleanValue MISC_SCHEDULE_ENABLED;
    // 早期内部一百三十三：排班切换三件套（可用性检测 / 反向抑制）
    public static final ModConfigSpec.BooleanValue MISC_SCHEDULE_AVAILABILITY_CHECK;
    public static final ModConfigSpec.IntValue MISC_SCHEDULE_REVERSE_WINDOW_TICKS;
    public static final ModConfigSpec.IntValue MISC_SCHEDULE_REVERSE_THRESHOLD;
    public static final ModConfigSpec.IntValue MISC_SCHEDULE_REVERSE_COOLDOWN_TICKS;
    // 早期内部一百七十六（移植 女仆框架-法术类 MaidSwitchState.canSwitchNormally）：排班最短持有期
    public static final ModConfigSpec.IntValue MISC_SCHEDULE_MIN_HOLD_TICKS;
    // 早期内部一百七十六（移植 女仆框架-法术类 FORCE_BRAIN_REFRESH_ON_STUCK）：切段后大脑自愈
    public static final ModConfigSpec.BooleanValue MISC_SCHEDULE_FORCE_BRAIN_REFRESH;
    // 早期内部一百八十三（反馈："排班状态下增大活动的范围"）：排班/home 模式活动半径下限
    public static final ModConfigSpec.IntValue SCHEDULE_ACTIVITY_RANGE;
    /** 早期内部八百三十五：排班活动半径是否作为下限生效（关 = 完全用 女仆框架 自己的半径；DIY 预设会关掉） */
    public static final ModConfigSpec.BooleanValue MISC_SCHEDULE_RANGE_FLOOR;

    // ================= 语音（早期内部） =================
    public static final ModConfigSpec.DoubleValue TTS_VOLUME_MULTIPLIER;
    public static final ModConfigSpec.BooleanValue TTS_SYSTEM_ENABLED;
    public static final ModConfigSpec.IntValue TTS_SYSTEM_COOLDOWN_S;
    public static final ModConfigSpec.BooleanValue TTS_VOICE_PACK_ENABLED;
    public static final ModConfigSpec.IntValue TTS_CACHE_MAX_FILES;
    // 早期内部四百二十：内置日语语音包（随 jar 分发、最高优先级、可调音量/间隔/压原生）
    public static final ModConfigSpec.BooleanValue TTS_JAR_PACK_ENABLED;
    public static final ModConfigSpec.DoubleValue TTS_JAR_PACK_VOLUME;
    public static final ModConfigSpec.IntValue TTS_JAR_PACK_MIN_INTERVAL_S;
    public static final ModConfigSpec.BooleanValue TTS_JAR_PACK_MUTE_NATIVE;

    // ================= 早期内部八百五十九：改行为的介入补开关（默认开 · 随 DIY 关） =================
    public static final ModConfigSpec.BooleanValue COMBAT_FRIENDLY_FIRE_GUARD;
    public static final ModConfigSpec.BooleanValue COMBAT_PET_IMMUNITY;
    public static final ModConfigSpec.BooleanValue COMBAT_BUILD_SHIELD;
    public static final ModConfigSpec.BooleanValue COMBAT_HOE_NOT_WEAPON;
    public static final ModConfigSpec.BooleanValue MISC_FARMLAND_GUARD;
    public static final ModConfigSpec.BooleanValue MISC_TOOL_AUTO_EQUIP;
    public static final ModConfigSpec.BooleanValue MISC_BAUBLE_TOTEM;
    public static final ModConfigSpec.BooleanValue MISC_ORB_JOIN;
    public static final ModConfigSpec.BooleanValue MISC_EQUIP_RESCUE;
    public static final ModConfigSpec.BooleanValue MISC_WORK_TELEPORT_HOLD;
    public static final ModConfigSpec.BooleanValue MISC_HOME_MOVEMENT;
    public static final ModConfigSpec.BooleanValue MISC_STATIONARY_LOCK;
    /** 早期内部一千〇六【女仆放置方块的金色描边】：描边 + 空手潜行右键强制回收共用一条（默认开 · 纯客户端渲染 + 服务端交互闸） */
    public static final ModConfigSpec.BooleanValue MISC_PLACED_GOLD_MARK;
    public static final ModConfigSpec.BooleanValue MISC_FISHING_CHAIR;
    /** 早期内部九百九十三【接管总闸】：钓鱼 / 农场两个玩法的魔改总闸（默认开 · 随 DIY 关）——关 = 该玩法完全按 女仆框架 原版 */
    public static final ModConfigSpec.BooleanValue MISC_TAKE_OVER_FISHING;
    public static final ModConfigSpec.BooleanValue MISC_TAKE_OVER_FARM;
    public static final ModConfigSpec.BooleanValue MISC_DRIVEN_NO_STROLL;
    public static final ModConfigSpec.BooleanValue BUILD_AREA_PROTECTION;
    public static final ModConfigSpec.BooleanValue BUILD_FORCE_WORK_ACTIVITY;
    /** 【R1079】整合包作者用：按 id / 文件名禁用的蓝图（内置 + 外部）。 */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> BUILD_DISABLED_BLUEPRINTS;
    /** 【R1079】进入存档时是否发开局手册（首次发放）。 */
    public static final ModConfigSpec.BooleanValue MISC_GIVE_STARTER_BOOKS;
    /** 【R1079】手册是否显示配置入口（指南/配置拆分）。 */
    public static final ModConfigSpec.BooleanValue MISC_BOOK_CONFIG_ACCESS;
    /** 【R1198】成就（原版进度「身怀百技」一栏）是否授予。 */
    public static final ModConfigSpec.BooleanValue MISC_ACHIEVEMENTS;
    public static final ModConfigSpec.BooleanValue DIALOGUE_PROMPT_SITTING_WORK;

    // ================= R1225「女仆保养」：经验修补 + 等价交换修复护符（默认开 · DIY 不关） =================
    /** 经验修补读她自己那条经验条（每 20 tick 一次） */
    public static final ModConfigSpec.BooleanValue MISC_MAID_MENDING;
    /** 每次最多花她自己几点经验修装备 */
    public static final ModConfigSpec.IntValue MISC_MAID_MENDING_RATE;
    /** 分经验的女仆搜索半径（格） */
    public static final ModConfigSpec.DoubleValue MISC_MAID_MENDING_RADIUS;
    /** 每次拾取最多分出多少百分比的经验（0 = 不扣主人经验） */
    public static final ModConfigSpec.IntValue MISC_MAID_MENDING_SHARE;
    /** 修复护符（projecte:repair_talisman）在女仆身上也生效 */
    public static final ModConfigSpec.BooleanValue MISC_MAID_REPAIR_TALISMAN;
    /** 修复护符的修补间隔（tick） */
    public static final ModConfigSpec.IntValue MISC_MAID_REPAIR_TALISMAN_TICKS;
    /** 修复护符是否连背包一起修 */
    public static final ModConfigSpec.BooleanValue MISC_MAID_REPAIR_TALISMAN_BACKPACK;

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec INTERNAL_SPEC;

    static {
        // ---- 建造 ----
        BUILDER.comment("建造系统设置").translation("config.promaid.build").push("build");
        BUILD_SPEED_TIER = BUILDER.comment("建造速度档位：x1 / x1.5 / x3")
                .translation("config.promaid.build.speedTier")
                .define("speedTier", "x1",
                        o -> o instanceof String s && (s.equals("x1") || s.equals("x1.5") || s.equals("x3")));
        // 早期内部五百五十七：极速模式默认由【开】改【关】——旧默认下所有新档一上来就是
        // "吃满服务器上限"（1427 块/秒），既看不出建造过程也白烧性能；默认回到 ×1。
        BUILD_TURBO = BUILDER.comment("极速模式（吃满服务器上限，性能风险）")
                .translation("config.promaid.build.turbo").define("turbo", false);
        // 早期内部五百五十七：迁移标记（内部，一次性）——上面这条默认值改了以后，
        // 老存档的 toml 里已经写着 turbo = true（那是旧默认，不是玩家选的），只凭值分不出来；
        // 所以用这个标记把"迁移只做一次"钉死：跑过之后玩家再手动打开极速就不会被改回去。
        BUILD_SPEED_MIGRATED = INTERNAL.comment("内部标记：建造默认速度迁移（极速→关、x1.5→x1）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.build.speedMigrated").define("speedMigrated", false);
        // 早期内部五百六十二：同款一次性标记——scheduleActivityRange 旧默认 32 写在
        // 老档 toml 里，只凭值分不出"旧默认"和"玩家就要 32"，用标记钉死只迁一次
        SCHEDULE_RANGE_MIGRATED = INTERNAL.comment("内部标记：排班活动半径默认迁移（32→12）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.misc.scheduleRangeMigrated").define("scheduleRangeMigrated", false);
        // 早期内部六百二十：散步速度倍率默认 0.7 → 0.4。
        // 【为什么用一次性标记，而不是"值 == 0.7 就迁"】老档 toml 里都写着 0.7，只凭值分不出
        // "旧默认留下的"和"玩家自己就要 0.7"——用标记钉死只迁一次，之后玩家想写回 0.7 随便写。
        STROLL_SPEED_MIGRATED = INTERNAL.comment("内部标记：散步速度倍率默认迁移（0.7→0.4）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.misc.strollSpeedMigrated").define("strollSpeedMigrated", false);
        // 早期内部六百八十一：679 那批「把玩家实例当前值写成默认值」已撤回，声明值
        // 恢复成真默认。但撤回只改"声明"——Forge/NeoForge 不会替你改老 toml 里已经写着的值；
        // 而客户端 config 目录在本机只有管理员可写，模组没法直接改文件。让游戏自己搬一次最干净。
        // 只搬"值恰好还停在 679 那批值上"的键（玩家自己调成别的值的一律不动），标记落盘后永不再碰。
        DEFAULT_REPAIR_MIGRATED = INTERNAL.comment("内部标记：默认值修复迁移（把误当默认的 12 项搬回真默认）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.misc.defaultRepairMigrated").define("defaultRepairMigrated", false);
        // R1125：挖矿/伐木自动收集默认关闭 → 开启。老 toml 里写着 false 的按旧默认迁一次；
        // 标记落盘后玩家再手动关掉不会被重新打开（与前面几次默认迁移同一套一次性口径）。
        AUTO_COLLECT_ON_MIGRATED = INTERNAL.comment("内部标记：自动收集默认开启迁移（挖矿/伐木 autoCollect false→true）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.mine.autoCollectMigrated").define("autoCollectMigrated", false);
        // 【R1215】注释纠偏：极速档（TURBO）实际按【每 tick】累加配额（350 ≈ 7000 块/秒），
        // TPS<13 才自动减半——此前注释写"每秒"是误导，实际口径以本注释为准。
        BUILD_GLOBAL_QUOTA = BUILDER.comment("全局放置配额（极速档每 tick 女仆均分该值上限，性能敏感）")
                .translation("config.promaid.build.globalQuota")
                .defineInRange("globalQuota", 350, 50, 1500);
        BUILD_MAX_FORCE_CHUNKS = BUILDER.comment("建造区强制加载区块上限")
                .translation("config.promaid.build.maxForceChunks")
                .defineInRange("maxForceChunks", 1024, 64, 8192);
        BUILD_MAX_BLOCKS = BUILDER.comment("LLM 蓝图最大方块数（上限放开到 50 万——构建链统一支持 50 万块级建筑）")
                .translation("config.promaid.build.maxBlocks").defineInRange("maxBlocks", 200, 16, 500000);
        BUILD_MAX_RANGE = BUILDER.comment("LLM 蓝图平面范围（±）")
                .translation("config.promaid.build.maxRange").defineInRange("maxRange", 12, 4, 64);
        BUILD_MAX_HEIGHT = BUILDER.comment("LLM 蓝图高度上限（默认由 8 提到 32——8 格高连一棵 20 格高的树都放不下，是「图纸设计出来后存不成蓝图」的直接原因之一；smart_build 现场 JSON 用，smart_design 自绘蓝图不受此限）")
                .translation("config.promaid.build.maxHeight").defineInRange("maxHeight", 32, 2, 64);
        BUILD_DESIGN_MAX_BLOCKS = BUILDER.comment("AI 子 Agent 设计蓝图方块上限（默认与上限放开到 50 万——构建链统一支持 50 万块级建筑）")
                .translation("config.promaid.build.designMaxBlocks").defineInRange("designMaxBlocks", 500000, 100, 500000);
        BUILD_STRUCTURE_MAX_BLOCKS = BUILDER.comment("结构文件蓝图方块上限（100万是服务器负担）")
                .translation("config.promaid.build.structureMaxBlocks")
                .defineInRange("structureMaxBlocks", 1000000, 10000, 4000000);
        BUILD_MAX_MAIDS = BUILDER.comment("身怀百技手册女仆管理列表上限")
                .translation("config.promaid.build.maxMaids").defineInRange("maxMaids", 30, 8, 64);
        BUILD_ORIGIN_PLAYER = BUILDER.comment("建造地点基准：true=玩家脚下（默认），false=女仆脚下")
                .translation("config.promaid.build.originPlayer").define("originPlayer", true);
        // 早期内部：指标石（临时蓝图制作器）——右击方块锁定（绿→红）→ 右击女仆绑定
        // → 两点之间的空气格组成临时蓝图，女仆立刻用背包/主人背包里数量最多的
        // 可搭方块逐格填充（材料不固定，搭路同款取材规则）
        BUILD_INDEX_STONE = BUILDER.comment("指标石（默认开）：手持指标石右击方块锁定（绿→红，可锁很远）→ 右击你的女仆绑定 → 从女仆所在格到锁定格之间的空气方块组成临时蓝图，她立刻从自己背包（不够从你背包）取材料逐格填充，材料不固定（数量最多者优先、必须有碰撞）。关闭后指标石退化为普通物品")
                .translation("config.promaid.build.indexStone").define("indexStone", true);
        // 早期内部八百零三：建造不强制 home + 禁非玩家意愿的自动传送（默认开）。
        // 【为什么】旧版进建造就强制 home 来压制 女仆框架 跟随；但 home 在 女仆框架 里是复用原版
        // 「限制圈」的开关（hasRestriction 恒真、圈心取 SchedulePos 锚点、出圈传送/走回），
        // 而建造只置 home 不配锚点 → 圈心落在原点，把排班/召回/救援/区块保载/主人死亡传送
        // 整条链路拖进互相打架（玩家实测的冲突根源）。现在改由「不强制 home + 在源头拦住
        // 各处自动传送」达成同一目的（女仆框架 跟随瞬移早已单独拦下 + activity 钉在 WORK +
        // 移动源头锁）。关掉本项 = 整体回退 早期内部 旧行为（强制 home、自动传送照吃）。
        BUILD_NO_FORCE_HOME = BUILDER.comment("建造不强制 home（默认开）：建造/指标石临时搭建期间不再把她切成守家（home）模式，改为在源头拦下各处【非玩家意愿】的自动传送（TLM 跟随瞬移 / 同维远距拉回 / 跨维自动跟随 / 主人死亡归位 / 自保归位），她安心留在工地；一键集合、排班表「传送到我身边」、受困救援、建造自己的瞬移照常可用。关 = 建造强制 home、自动传送照吃")
                .translation("config.promaid.build.noForceHome").define("noForceHome", true);
        // 【R1217】图纸实体：落位上限 + 容器/装备内容开关
        BUILD_MAX_ENTITIES = BUILDER.comment("图纸实体落位上限（默认 256）：矿车/船/盔甲架一次建造最多放多少个；0 = 不放。")
                .translation("config.promaid.build.maxEntities").defineInRange("maxEntities", 256, 0, 4096);
        BUILD_KEEP_BLUEPRINT_CONTENTS = BUILDER.comment("保留图纸内的容器内容与装备（默认开）\n\n"
                + "【开】箱子/桶/箱子矿车里的物品、盔甲架的装备按图纸还原（保真）。\n\n"
                + "【关】只放空容器/空手盔甲架——防「图纸白送资源」。")
                .translation("config.promaid.build.keepBlueprintContents")
                .define("keepBlueprintContents", true);
        // 早期内部五百八十五（issue #15）：流体保留判据——旧版只看文件名关键词，
        // 玩家改个文件名（或图纸本来就不含关键词的刷石机/熔炉组）就从"能跑"变"坏的"，
        // 而且剥离时完全静默（建好了机器一动不动、没有日志没有提示）。
        BUILD_KEEP_FLUIDS = BUILDER.comment("图纸流体保留（水/岩浆）：auto = 机器图纸保留（文件名含机器关键词，或图纸里有 >=3 种红石机器件）、普通建筑剥离；always = 任何图纸都按图纸建水/岩浆；never = 一律剥离。剥离时会在日志与建造开始时写明剥掉了多少格，并提示怎么改成保留。普通建筑保留流体有淹水/岩浆事故风险，默认 auto")
                .translation("config.promaid.build.keepFluids")
                .define("keepFluids", "auto",
                        o -> o instanceof String s && (s.equals("auto")
                                || s.equals("always") || s.equals("never")));
        // 早期内部五百八十六（issue #14）：缺料同类宽松——建筑要外观严格，机器只要功能
        BUILD_LOOSE_MATERIALS = BUILDER.comment("缺料同类宽松：off = 只认同族表（外观优先）；machine = 只对机器蓝图放宽（机器里告示牌/树叶/羊毛/染色玻璃只是功能件）；always = 所有图纸都放宽。放宽范围：任意告示牌↔任意告示牌、任意树叶↔任意树叶、任意羊毛/地毯↔同类型、任意染色玻璃/玻璃板↔同类型（颜色/树种不再严格）")
                .translation("config.promaid.build.looseMaterials")
                .define("looseMaterials", "machine",
                        o -> o instanceof String s && (s.equals("off")
                                || s.equals("machine") || s.equals("always")));
        // 早期内部：TNT 点火保护期（秒）——建造期/完工激活期/宽限期内压制一切 TNT
        // 点火（放置/活塞推动/邻居更新），防"刚建好炸膛"（天机屠龙炮：观察者→活塞
        // 推 TNT 链在完工瞬间触发）；完工点火结算只点燃邻接带电的 TNT（轰炸机当场
        // 启动），期满后机器按正常红石逻辑点火。0 = 关闭保护（回到 1.5.328 行为）
        BUILD_TNT_IGNITION_GRACE = BUILDER.comment("TNT 点火保护期（秒，默认 120）：建造期+完工激活期+宽限期内压制一切 TNT 点火（放置/活塞推动/邻居更新），防机器'刚建好炸膛'（天机屠龙炮等观察者→活塞推 TNT 的机器）；完工点火结算只点燃邻接带电的 TNT（轰炸机当场启动），期满后机器按正常红石逻辑点火。0 = 关闭保护")
                .translation("config.promaid.build.tntIgnitionGrace").defineInRange("tntIgnitionGrace", 120, 0, 3600);
        // 【R1215】完工校验——逐格比对，只修和图纸不一致的格子（不再清空重放）
        BUILD_SNAP_FINISH = BUILDER.comment("完工校验（默认开）：建造完成后逐格比对终态，只把和图纸不一致的格子改回图纸状态（等价族替代过的格子放行）——不再整片清空重放，大图纸也照做；建造顺序留下的中间态由「惰性放置 + 计划刻冻结」在源头避免。关 = 不校验")
                .translation("config.promaid.build.snapFinish").define("snapFinish", true);
        // 早期内部八十二：蓝图投影——只有区块框不好确认建筑朝向/形状
        BUILD_PROJECTION = BUILDER.comment("蓝图投影预览：「区块显示」与建造中区块叠加半透明幽灵方块轮廓（外壳抽稀采样，确认建筑朝向/形状）；关闭则只显示区块框")
                .translation("config.promaid.build.projection").define("projection", true);
        // 早期内部五百五十三③：区块内容器取料
        BUILD_FETCH_FROM_CHESTS = BUILDER.comment("从箱子取材料（默认开）：建造缺料时，女仆会去**建造区块内**的箱子/桶/潜影箱取该材料（走过去 + 开箱动画），取完回工地继续盖")
                .translation("config.promaid.build.fetchFromChests").define("fetchFromChests", true);
        BUILD_CHEST_SEARCH_MARGIN = BUILDER.comment("取料扫描外扩（格，默认 4）：在建造区块边界外再向外找几格的容器；0 = 只扫区块本身")
                .translation("config.promaid.build.chestSearchMargin")
                .defineInRange("chestSearchMargin", 4, 0, 16);
        BUILD_CHEST_FETCH_PER_TAKE = BUILDER.comment("每趟每格容器取多少（个，默认 8）")
                .translation("config.promaid.build.chestFetchPerTake")
                .defineInRange("chestFetchPerTake", 8, 1, 64);
        BUILD_CHEST_FETCH_COOLDOWN = BUILDER.comment("取料冷却（tick，默认 60）：一趟取完回工地后，至少隔这么久才会再去取下一次（防箱子被锁/取不到时来回跑）")
                .translation("config.promaid.build.chestFetchCooldown")
                .defineInRange("chestFetchCooldown", 60, 10, 1200);
        // 早期内部：缺料自动替代（先同族后自定义；按高度分类的三张自定义表）
        BUILD_ALT_ENABLED = BUILDER.comment("缺料自动替代开关：目标方块没有时，先找同族（木板/原木/石砖等等价族），再按高度分类（半格/一格/两格）用自定义替代表")
                .translation("config.promaid.build.altEnabled").define("altEnabled", true);
        BUILD_ALT_SLABS = BUILDER.comment("半格高替代品（台阶类方块缺料时按序使用，填完整注册名如 minecraft:oak_slab）")
                .translation("config.promaid.build.altSlabs")
                .defineList("altSlabs", List.of("minecraft:oak_slab"), o -> o instanceof String s && !s.isEmpty());
        BUILD_ALT_BLOCKS = BUILDER.comment("一格高替代品（整方块缺料时按序使用，填完整注册名如 minecraft:stone_bricks）")
                .translation("config.promaid.build.altBlocks")
                .defineList("altBlocks", List.of("minecraft:oak_planks"), o -> o instanceof String s && !s.isEmpty());
        BUILD_ALT_TALLS = BUILDER.comment("两格高替代品（门/双植物等缺料时按序使用，填完整注册名如 minecraft:oak_door）")
                .translation("config.promaid.build.altTalls")
                .defineList("altTalls", List.of("minecraft:oak_door"), o -> o instanceof String s && !s.isEmpty());
        // 早期内部：两格再分竖/横 + 无碰撞方块单独表（反馈："横着高的两格和竖着的两格不一样；无碰撞方块单独画一个区"）
        BUILD_ALT_WIDES = BUILDER.comment("横两格替代品（床等宽 2 格方块缺料时按序使用，填完整注册名如 minecraft:red_bed）")
                .translation("config.promaid.build.altWides")
                .defineList("altWides", List.of("minecraft:white_bed"), o -> o instanceof String s && !s.isEmpty());
        BUILD_ALT_NOCLIPS = BUILDER.comment("无碰撞替代品（花/火把/地毯等无碰撞箱方块缺料时按序使用，填完整注册名如 minecraft:oak_sapling）")
                .translation("config.promaid.build.altNoClips")
                .defineList("altNoClips", List.of("minecraft:torch"), o -> o instanceof String s && !s.isEmpty());
        BUILD_STALL_INTERVAL = BUILDER.comment("卡住/放置节流（tick，建不动时重试间隔）")
                .translation("config.promaid.build.stallInterval")
                .defineInRange("stallInterval", 20, 4, 100);
        BUILD_LOOKAHEAD = BUILDER.comment("单轮扫描步数上限（建造计划每轮最多推进的步骤）")
                .translation("config.promaid.build.lookahead")
                .defineInRange("lookahead", 512, 64, 4096);
        BUILD_DEFERRED_SCAN_CAP = BUILDER.comment("延后步骤轮询上限（每轮检查的延后步骤数）")
                .translation("config.promaid.build.deferredScanCap")
                .defineInRange("deferredScanCap", 256, 32, 2048);
        BUILD_STRUCTURE_MAX_VOLUME = BUILDER.comment("结构文件体积上限（宽×高×长，超限拒绝加载）")
                .translation("config.promaid.build.structureMaxVolume")
                .defineInRange("structureMaxVolume", 16777216, 100000, 67108864);
        // 早期内部八百五十九：建造区保护 / 强制工作时段——随 DIY 关
        BUILD_AREA_PROTECTION = BUILDER.comment("建造区保护（默认开）：建造计划进行中，图纸区域内的随机刻度暂停（草不传播、作物不长）、下落方块重力冻结（沙砾悬空保持）、流体静止（水/岩浆不流动、不外溢）、蓝图树叶永不衰减、TNT 点火被压制（放完就炸、活塞推炸）。关闭 = 完全回原版物理与随机刻度（建造中的沙砾会崩落、水会漫流、蓝图树叶会掉）")
                .translation("config.promaid.build.areaProtection").define("areaProtection", true);
        BUILD_FORCE_WORK_ACTIVITY = BUILDER.comment("建造任务强制工作时段（默认开）：她的任务是本模组建造时，把大脑活动钉在 WORK（休息/睡觉时段也照建——否则建造行为根本不被评估，她会站着不动）。关闭 = 完全按作息表切活动（休息时段不再建造）")
                .translation("config.promaid.build.forceWorkActivity").define("forceWorkActivity", true);
        // 【R1079】整合包作者用：按 id / 文件名禁用不符合主题的预置蓝图。
        BUILD_DISABLED_BLUEPRINTS = BUILDER.comment("禁用的蓝图（默认空）：按 id 或文件名填写，逗号分隔、大小写不敏感，可带 .nbt/.snbt/.litematic/.schem 后缀。命中的蓝图不会出现在手册目录，也不能被建造（含 AI 下单）；内置与外部蓝图都适用。整合包作者可用它移除不符合主题的预置内容。手动删除 blueprints 目录里的文件同样有效（见手册说明）")
                .translation("config.promaid.build.disabledBlueprints")
                .defineList("disabledBlueprints", List.of(), o -> o instanceof String s && !s.isEmpty());
        BUILDER.pop();

        // ---- 饰品「大运」（早期内部八百零四） ----
        BUILDER.comment("饰品「大运」设置").translation("config.promaid.accessory").push("accessory");
        DAYUN_ENABLE = BUILDER.comment("「大运」总开关（默认开）：鞘翅飞行途中，直接击毁自身周边 5×5×5 内除「硬度≥黑曜石」与「硬度<0」之外的一切方块（基岩/屏障之类硬物与任何带方块实体的容器一律不动）。女仆把它放进饰品栏后【只在空袭模式】生效；玩家自己戴（Curios 饰品栏）则滑翔即生效")
                .translation("config.promaid.accessory.daYun.enable").define("daYunEnable", true);
        DAYUN_PLAYER_ENABLE = BUILDER.comment("「大运」玩家侧（默认开）：玩家自己把「大运」放进 Curios 饰品栏后，鞘翅滑翔时同样开路。需要装 Curios；没装则这一档静默不生效（物品与女仆侧不受影响）")
                .translation("config.promaid.accessory.daYun.playerEnable").define("daYunPlayerEnable", true);
        DAYUN_MAX_HARDNESS = BUILDER.comment("「大运」硬度上限（默认 50 = 黑曜石）：只清【硬度 < 此值】的方块。50 即「硬度大于等于黑曜石不清」；基岩/屏障等硬度为 -1 的一律不清。调大可清黑曜石（51），调小则只清软方块（如 3 = 只清不超过深板岩）")
                .translation("config.promaid.accessory.daYun.maxHardness")
                .defineInRange("daYunMaxHardness", 50.0d, 0.0d, 100.0d);
        DAYUN_SKIP_CONTAINERS = BUILDER.comment("「大运」跳过容器（默认开）：带方块实体的方块（箱子/熔炉/漏斗/潜影盒/刷怪笼…）整个不破坏——否则一路飞过去会把自家仓库炸成满地战利品。关 = 容器也照破（里面的东西全掉出来）")
                .translation("config.promaid.accessory.daYun.skipContainers").define("daYunSkipContainers", true);
        DAYUN_DROP_ITEMS = BUILDER.comment("「大运」破坏后掉落（默认开）：按原版战利品表正常掉落（与原版挖掘一致）。关 = 方块直接消失、不产生任何物品（纯清场，性能最好但挖掉的资源也没了）")
                .translation("config.promaid.accessory.daYun.dropItems").define("daYunDropItems", true);
        DAYUN_BREAK_PARTICLES = BUILDER.comment("「大运」破坏粒子（默认开）：破坏方块时喷该方块自己的碎屑并播破坏音（与原版挖掘完全一致）。关 = 方块静静消失，没有粒子也没有声音——嫌一路飞过去碎屑太多、或想省一点客户端开销时关掉")
                .translation("config.promaid.accessory.daYun.breakParticles").define("daYunBreakParticles", true);
        DAYUN_PARTICLE_LIMIT = BUILDER.comment("「大运」粒子量限制（默认开）：每 tick 只给前 N 格发破坏粒子+音效（N 见下一条，默认 16），超出的格子照常破坏、照常掉落，只是不再喷碎屑——高速成片犁地时最省客户端开销。关 = 每破一格都喷，不做任何上限")
                .translation("config.promaid.accessory.daYun.particleLimit").define("daYunParticleLimit", true);
        DAYUN_PARTICLE_CAP = BUILDER.comment("「大运」每 tick 粒子格数（默认 16，范围 1~256）：配合上一条生效——每 tick 最多让多少格喷破坏粒子+播破坏音。方块照样全破、战利品照样全掉，只是视觉/听觉上取前 N 格。调到 64+ 基本等于不限制")
                .translation("config.promaid.accessory.daYun.particleCap")
                .defineInRange("daYunParticleCap", 16, 1, 256);
        DAYUN_MAX_PER_TICK = BUILDER.comment("「大运」单 tick 破坏上限（默认 64）：每 tick 最多清多少格，超出的下一 tick 继续。飞行速度很快时可调大，但服务器负担随之上升")
                .translation("config.promaid.accessory.daYun.maxPerTick")
                .defineInRange("daYunMaxPerTick", 64, 1, 512);
        DAYUN_RANGE = BUILDER.comment("「大运」破坏范围（默认 5，范围 1~15）：以她/他所站的那一格为中心，清掉【此数 × 此数 × 此数】的**立方体**里的方块。\n\n【怎么理解这个数】填 5 = 前后左右上下各 2 格 = 5×5×5（125 格，原版口径）；填 3 = 各 1 格 = 3×3×3（27 格，贴身穿行最不容易误伤）；填 9 = 各 4 格 = 9×9×9（729 格，一条很宽的隧道）；填 15 = 各 7 格 = 15×15×15（3375 格，几乎是在「犁地」）。\n\n【偶数会被自动进一位】填 4 实际按 5 生效、填 8 实际按 9——因为以「所站格」为中心时，只有奇数边长才能前后/左右/上下对称。界面里填的数不会被改写，只是生效范围按进一位算。\n\n【注意性能】范围每翻一倍，每 tick 要检查的格子数按立方增长（空中的格子不消耗破坏预算、也不掉落，只是要「看一眼」）。调到 11 以上建议同时把「单 tick 破坏上限」也调大，否则一 tick 只能清几十格、跟不上飞行的速度会觉得「后面漏了一串」。服务端单人建议不超过 9。\n\n【前瞻段同样放大】沿速度方向提前清的那几段用的也是这个边长——所以调大之后「撞墙顿挫」的消解距离也跟着变长。；飞得越快实际边长越大（以 1.5 格/tick 为 1 倍，最多 ×3、边长封顶 31），每 tick 预算按倍数平方放大")
                .translation("config.promaid.accessory.daYun.range")
                .defineInRange("daYunRange", 5, 1, 15);
        DAYUN_BGM = BUILDER.comment("佩戴「大运」鞘翅飞行时播放的 BGM（默认 1，可选 1 或 2）：玩家与女仆都按这一条播；**1 = 天真的橡皮DJ，2 = Tom Tom**；200 格内听得见，同一处只留最后响起的那条（播放机制照搬 hatmod）。0 = 关掉 BGM")
                .translation("config.promaid.accessory.daYun.bgm")
                .defineInRange("daYunBgm", 1, 0, 2);
        DAYUN_WALL_PHASE = BUILDER.comment("「大运」穿墙锁敌（默认关）：女仆佩戴「大运」时，可以隔着**可破坏的**方块锁定敌人（等于认定前方墙自己会铲掉）。硬度 ≥ 上限或 < 0 的方块（基岩/黑曜石/屏障）仍然不穿——她看得见也不会锁。只在女仆侧生效")
                .translation("config.promaid.accessory.daYun.wallPhase")
                .define("daYunWallPhase", false);
        DAYUN_NO_WALL_DAMAGE = BUILDER.comment("「大运」免疫冲撞（默认开）：佩戴者（玩家戴 Curios / 女仆戴 TLM 饰品栏）鞘翅滑翔中撞到方块，免疫原版「撞墙」伤害。关掉 = 照原版结算，飞得越快撞得越疼。与飞行作战那条「免疫撞击」是两道独立闸：这条只认「戴着大运」，那条只认「女仆在飞任务」")
                .translation("config.promaid.accessory.daYun.noWallDamage")
                .define("daYunNoWallDamage", true);
        // ---- 早期内部九百〇六：撞击（破坏范围内的非友方单位，按这一刻的速度吃伤害 + 被击飞） ----
        DAYUN_SMASH = BUILDER.comment("「大运」撞击伤害（默认开）：佩戴者鞘翅滑翔中，**破坏范围内**（与开路同一片地方、同一段前瞻）的非友方单位会被撞到——伤害按**这一刻的速度**结算（取「速度 × 每格伤害」与「鞘翅同款 (速度×10−3)」两者较高者，飞得越快打得越狠），击飞则像 TNT 一样**以佩戴者为圆心向外炸开**。速度低于 0.4 格/tick（几乎悬停）不结算。主人 / 同主女仆 / 自己的宠物 / 友军一律不撞")
                .translation("config.promaid.accessory.daYun.smash").define("daYunSmash", true);
        DAYUN_SMASH_DAMAGE = BUILDER.comment("「大运」撞击伤害·倍率（默认 5.0）：维特鲁姆公式 = max(60 × rel², 60) × 1.55^层数 × (此值 / 5.0)，rel = 当前速度 ÷ 原版鞘翅巡航 1.5 格/tick。速度翻倍伤害 ×4；飞得越快、叠层越多越疼。设 0 = 只击飞、不掉血")
                .translation("config.promaid.accessory.daYun.smashDamage")
                .defineInRange("daYunSmashDamage", 5.0d, 0.0d, 40.0d);
        DAYUN_SMASH_KNOCKBACK = BUILDER.comment("「大运」撞击击飞·倍率（默认 4.0）：击飞 = min((2.6 + 4.0 × rel × 此值/4.0) × 1.55^层数, 96)，rel = 当前速度 ÷ 1.5。方向以佩戴者为圆心朝目标径向炸开，越近越狠并带上抛分量。设 0 = 只掉血、不击飞")
                .translation("config.promaid.accessory.daYun.smashKnockback")
                .defineInRange("daYunSmashKnockback", 4.0d, 0.0d, 16.0d);
        DAYUN_FLIGHT_SPEED = BUILDER.comment("「大运」越飞越快（默认开）：戴在身上用鞘翅滑翔时，人会顺着你面朝的方向越飞越快——飞得越久越快，落地或收起鞘翅就重置。关掉 = 速度跟原版一样，只保留撞人的伤害与击飞")
                .translation("config.promaid.accessory.daYun.flightSpeed").define("daYunFlightSpeed", true);
        DAYUN_FLIGHT_SPEED_UNCAPPED = BUILDER.comment("「大运」取消速度上限（默认关）：关着 = 最快到原版鞘翅的 3 倍就不再加速，安全、不容易冲进还没加载的地形。打开 = 不设上限，速度会一直涨下去——很快很爽，但区块加载可能跟不上，请谨慎开启")
                .translation("config.promaid.accessory.daYun.flightSpeedUncapped")
                .define("daYunFlightSpeedUncapped", false);
        DAYUN_FLIGHT_SPEED_GAIN = BUILDER.comment("「大运」每秒加速（默认 0.5）：每飞 1 秒，速度就往上限再推 0.5 倍。默认大约 4 秒到 3 倍；调 1.0 约 2 秒，调 0.2 约 10 秒。填 0 = 不加速")
                .translation("config.promaid.accessory.daYun.flightSpeedGain")
                .defineInRange("daYunFlightSpeedGain", 0.5d, 0.0d, 5.0d);
        BUILDER.pop();

        // ---- 挖矿 ----
        BUILDER.comment("挖矿设置").translation("config.promaid.mine").push("mine");
        MINE_ORE_VALUES = BUILDER.comment("可挖掘方块表（自定义矿表）：每项 方块注册名=价值，如 minecraft:mod_ore=300；适配其他 mod 的矿石。**这张表就是唯一依据**：不在表里的方块一律不算矿；面板上点方块图标加入、点右上角小叉移出。行首写 # 命名空间:标签 = **整条方块标签一起进表**（默认表尾两条就是矿物标签，带矿物标签的模组矿石默认算矿；把标签覆盖的方块点小叉移出时，标签行会自动展开成逐块行，移出精确到那一块）；行首的 ! 仍被接受但已无意义（不进表 = 不挖）")
                .translation("config.promaid.mine.oreValues")
                .defineList("oreValues", DEFAULT_ORE_VALUES,
                        o -> o instanceof String s && (s.startsWith("!") ? s.length() > 1 : s.contains("=")));
        MINE_BREAKABLES = BUILDER.comment("额外可挖穿方块（障碍物名单，path 名如 oak_log——女仆挖矿遇到会挖穿而非当硬挡路报点弃置）")
                .translation("config.promaid.mine.breakables")
                .defineList("extraBreakables", List.of(),
                        o -> o instanceof String s && !s.isEmpty());
        MINE_DISABLED_BREAKABLES = BUILDER.comment("已取消挖穿的障碍物（排除名单，path 名如 spruce_log）：内置自然软方块（原木/菌柄/竹/蘑菇/南瓜/西瓜/冰/珊瑚等）默认在此名单 → 女仆默认不挖穿树木植被，被其挡住的矿报点弃置而非硬挖；在面板「障碍物」页勾选它们可恢复挖穿。石头/泥土/沙等矿洞常见方块不在此列，默认可挖穿")
                .translation("config.promaid.mine.disabledBreakables")
                .defineList("disabledBreakables", List.of(
                        "oak_log", "spruce_log", "birch_log", "jungle_log", "acacia_log",
                        "dark_oak_log", "mangrove_log", "cherry_log",
                        "crimson_stem", "warped_stem", "bamboo_block",
                        "stripped_oak_log", "stripped_spruce_log", "stripped_birch_log",
                        "stripped_jungle_log", "stripped_acacia_log", "stripped_dark_oak_log",
                        "stripped_mangrove_log", "stripped_cherry_log",
                        "stripped_crimson_stem", "stripped_warped_stem",
                        "brown_mushroom_block", "red_mushroom_block", "mushroom_stem",
                        "pumpkin", "melon", "ice", "packed_ice",
                        "tube_coral_block", "brain_coral_block", "bubble_coral_block",
                        "fire_coral_block", "horn_coral_block",
                        "dead_tube_coral_block", "dead_brain_coral_block",
                        "dead_bubble_coral_block", "dead_fire_coral_block", "dead_horn_coral_block"),
                        o -> o instanceof String s && !s.isEmpty());
        MINE_SEARCH_RADIUS = BUILDER.comment("矿物检索半径（水平）")
                .translation("config.promaid.mine.searchRadius").defineInRange("searchRadius", 48, 8, 64);
        MINE_DOWN_RANGE = BUILDER.comment("垂直向下搜索范围")
                .translation("config.promaid.mine.downRange").defineInRange("downRange", 12, 4, 48);
        MINE_UP_RANGE = BUILDER.comment("垂直向上搜索范围")
                .translation("config.promaid.mine.upRange").defineInRange("upRange", 24, 4, 64);
        // 早期内部七十二（反馈："矿洞里一直往下打洞"）：预算重新计入实心
        // 可开路方块（石头/泥土），曾把默认从 22 降为 6；二百零六 按玩家当前配置
        // 同步回 22（玩家实值）
        MINE_BREAK_BUDGET = BUILDER.comment("穿透预算（默认 22）：选矿时统计女仆到矿之间要穿过多少层实心方块（含石头/泥土等可开路的），超过预算的矿不选——走近了会重新评估；调大=更爱穿墙打隧道，调小=只挑眼前暴露的矿")
                .translation("config.promaid.mine.breakBudget").defineInRange("breakBudget", 22, 0, 64);
        MINE_SPEED_FACTOR = BUILDER.comment("挖矿速度系数（1.0=玩家速度，1.2=快20%）")
                .translation("config.promaid.mine.speedFactor")
                .defineInRange("speedFactor", 1.2, 0.5, 3.0);
        MINE_MOVE_SPEED = BUILDER.comment("发现矿物后的移动速度（0.6 = TLM 伐木任务同款移速（IFarmTask 同款 0.6f），走路观感自然）")
                .translation("config.promaid.mine.moveSpeed")
                .defineInRange("moveSpeed", 0.6, 0.2, 1.5);
        MINE_JUNK_KEEP = BUILDER.comment("废石保留量（每种超出销毁）")
                .translation("config.promaid.mine.junkKeep").defineInRange("junkKeep", 32, 4, 128);
        MINE_PLACED_LIFETIME = BUILDER.comment("搭方块自动清理时间（秒）")
                .translation("config.promaid.mine.placedLifetime").defineInRange("placedLifetime", 5, 3, 60);
        // 早期内部二十七：默认开启——软方块（徒手可挖）不磨损镐，与伐木一致。
        // 早期内部 曾改 false（反馈"挖矿不消耗耐久"），早期内部二十七按新需求改回。
        MINE_SOFT_NO_DURABILITY = BUILDER.comment("软方块（徒手可挖）开路不消耗镐耐久（默认开——与伐木一致）")
                .translation("config.promaid.mine.softNoDurability").define("softNoDurability", true);
        MINE_PILLAR_GUARD = BUILDER.comment("搭方块防掉落（潜行效果，速度不变）")
                .translation("config.promaid.mine.pillarGuard").define("pillarGuard", true);
        MINE_HARD_BLOCK_REPORT = BUILDER.comment("硬挡路（箱子/机器等）报点弃置该矿")
                .translation("config.promaid.mine.hardBlockReport").define("hardBlockReport", true);
        MINE_SEEK_THROUGH_WALLS = BUILDER.comment("智能挖矿（默认开）：女仆会自己感知并尝试挖矿，不再只挖表层的——她能发现视线被方块挡住的矿物并挖通开路；关闭 = 像玩家一样只发现视线无阻的矿物（除水/岩浆外任何方块都挡视线，被挡的矿不可见、不报点，也不隔墙挖穿）；已经看得见的矿，身前有可挖障碍物照常挖穿开路")
                .translation("config.promaid.mine.seekThroughWalls").define("seekThroughWalls", true);
        MINE_ANCHOR_TIMEOUT = BUILDER.comment("锚点出框超时（tick，出框超过此时长重埋锚点）")
                .translation("config.promaid.mine.anchorTimeout")
                .defineInRange("anchorTimeout", 200, 40, 1200);
        MINE_RELOCATE_THROTTLE = BUILDER.comment("重定位节流（tick，防边界抖动）")
                .translation("config.promaid.mine.relocateThrottle")
                .defineInRange("relocateThrottle", 20, 4, 200);
        MINE_REACH = BUILDER.comment("挖掘/捡拾距离（格）")
                .translation("config.promaid.mine.reach")
                .defineInRange("reach", 4.5, 2.0, 8.0);
        MINE_PILLAR_COOLDOWN = BUILDER.comment("搭方块冷却（tick，垫脚下/搭路节奏）")
                .translation("config.promaid.mine.pillarCooldown")
                .defineInRange("pillarCooldown", 4, 1, 20);
        // 早期内部一百五十六：骑乘中禁止搭方块（扫帚上挖矿不再垫方块）
        MINE_RIDE_NO_PILLAR = BUILDER.comment("骑乘/坐下中禁止搭方块（默认开；对**所有**搭方块行为生效）：女仆骑乘中（扫帚等载具、TLM 的椅子）**或坐下**时，挖矿垫脚 / 伐木垫脚 / 搭路 / 自保搭高全部不再放方块——这两种形态下她根本挪不动，垫方块只会留一堆残渣；关闭 = 骑乘/坐下也照常搭。蓝图建造与指标石建造不受影响（她本来就是坐着施工的）")
                .translation("config.promaid.mine.rideNoPillar").define("rideNoPillar", true);
        MINE_PILLAR_ENABLED = BUILDER.comment("挖矿/伐木搭方块（默认开）：关掉后挖矿与伐木都不再垫脚/搭桥/垫台阶去够高处的矿或树，只走已有的路、够不着就换目标；搭路与自保搭高不受影响。适合不想让女仆在世界里留下任何临时方块的存档")
                .translation("config.promaid.mine.pillarEnabled").define("pillarEnabled", true);
        MINE_JUNK_CHECK_INTERVAL = BUILDER.comment("废石清理检查间隔（tick）")
                .translation("config.promaid.mine.junkCheckInterval")
                .defineInRange("junkCheckInterval", 100, 20, 400);
        // 早期内部六十一（借鉴 女仆框架-法术类 预算制探测）：全量扫描分帧执行
        MINE_SCAN_BUDGET = BUILDER.comment("挖矿扫描预算（格/tick，默认 4096）：全量扫描矿框改为分帧执行——每 tick 最多检查这么多格，剩余下 tick 继续（扫完前女仆短暂无目标）；调小更不卡服但找矿变慢，调大找矿快但单 tick 尖峰高")
                .translation("config.promaid.mine.scanBudget").defineInRange("scanBudget", 4096, 256, 65536);
        MINE_SKIP_REPORT_INTERVAL = BUILDER.comment("跳过矿/捡不到掉落播报间隔（tick，防刷屏）")
                .translation("config.promaid.mine.skipReportInterval")
                .defineInRange("skipReportInterval", 600, 100, 2400);
        // 早期内部九百七十七【无目标静默闲逛】：挖矿/伐木确认这片没有目标的那一刻起，整条工作链路
        // 暂停这么久——不扫描、不播报，走路交回空闲那一套；到时自动恢复并重新检索一次。
        MINE_NO_TARGET_PAUSE = BUILDER.comment("无目标静默闲逛时长（秒，挖矿与伐木共用）：确认这片区域没有目标时，她先按空闲走路逛这么久（期间不扫描、不播报），到时自动恢复并重新检索一次；0 = 关闭该静默")
                .translation("config.promaid.mine.noTargetPause")
                .defineInRange("noTargetPause", 10, 0, 120);
        // 早期内部：进阶挖矿——连锁采集 / 自动收集（自动收集默认开启；连锁采集
        // 二百零六 按玩家当前配置同步为默认开）
        MINE_CHAIN_MINING = BUILDER.comment("连锁采集（默认开）：挖矿时自动连锁挖掘相连的同族矿石——矿脉一次挖完")
                .translation("config.promaid.mine.chainMining").define("chainMining", true);
        MINE_AUTO_COLLECT = BUILDER.comment("自动收集（挖掘掉落物直接进女仆背包，不进世界；背包放不下才落地）")
                .translation("config.promaid.mine.autoCollect").define("autoCollect", true);
        MINE_HARD_TIMEOUT = BUILDER.comment("单块矿石硬超时（秒，默认 60）：同一个目标连续这么久还没挖掉——哪怕她一直在走位、一直在挖——也放弃它，效果与播报同「这块我够不到」；0 = 关闭")
                .translation("config.promaid.mine.hardTimeout")
                .defineInRange("hardTimeout", 60, 0, 600);
        // 早期内部：连锁采集数量上限可自定义
        MINE_CHAIN_LIMIT = BUILDER.comment("连锁采集上限（块）：一次连锁挖掘的最大方块数（默认 16）")
                .translation("config.promaid.mine.chainLimit").defineInRange("chainLimit", 16, 4, 64);
        // 早期内部七百一十七【issue #29：连锁采集耐久只扣一次】：
        // 玩家报告"女仆挖同样多的矿，镐子消耗极少"，正是这条历史设计——连锁那
        // {@code chainLimit} 块（默认最多 16 块）全部只由目标矿扣 1 点耐久
        //（见 {@code MineBehavior.chainBreakAll} 的注释"镐耐久只扣目标矿一次"）。
        // 这里给一个开关：打开后连锁破坏的**每一块**都扣 1 点，贴近手工挖矿的手感。
        // 默认关 = 保留历史行为（不改变现玩家的手感与工具寿命）。
        MINE_CHAIN_FULL_DURABILITY = BUILDER.comment("连锁采集每块都消耗耐久（默认关）：关闭时整串连锁只扣 1 点耐久（历史行为）；开启后连锁破坏的每一块都扣 1 点，更贴近手工挖矿，但镐子会明显更快磨损")
                .translation("config.promaid.mine.chainFullDurability")
                .define("chainFullDurability", false);
        // 早期内部八百六十九（对齐参考 mod 官方流程图「身上有镐子吗」这一条）：没镐不启动——
        // 手与背包（含精妙/旅行者背包）一把镐都没有时挖矿任务不启动、只气泡提示。默认开、随 DIY 关。
        //（同批的「锁定期间持续重挑」已在早期内部九百二十七删掉：锁上就一路推进，不再每 5 秒换目标。）
        MINE_REQUIRE_PICK = BUILDER.comment("没镐不启动（默认开）：主手与背包（含精妙/旅行者背包）里一把镐都没有时，挖矿任务不启动，她只气泡提示先备一把镐子；关闭 = 照常启动、走到矿前才报挖不动")
                .translation("config.promaid.mine.requirePick").define("requirePick", true);
        BUILDER.pop();

        // ---- 伐木（早期内部：克隆挖矿架构；障碍物名单与挖矿共享 extraBreakables/disabledBreakables） ----
        BUILDER.comment("伐木设置").translation("config.promaid.wood").push("wood");
        WOOD_VALUES = BUILDER.comment("可砍伐木材表：每项 方块注册名=价值，如 minecraft:oak_log=300。**这张表就是唯一依据**：不在表里的方块一律不算木材；面板上点方块图标加入、点右上角小叉移出。行首写 # 命名空间:标签 = **整条方块标签一起进表**（默认表尾两条就是木材标签，打了标签的模组原木自动算木材；把标签覆盖的方块点小叉移出时，标签行会自动展开成逐块行，移出精确到那一块）；行首的 ! 仍被接受但已无意义（不进表 = 不砍）")
                .translation("config.promaid.wood.values")
                .defineList("woodValues", List.of(
                                "minecraft:oak_log=300", "minecraft:spruce_log=300", "minecraft:birch_log=300",
                                "minecraft:jungle_log=300", "minecraft:acacia_log=300", "minecraft:dark_oak_log=300",
                                "minecraft:mangrove_log=300", "minecraft:cherry_log=300",
                                "minecraft:crimson_stem=300", "minecraft:warped_stem=300",
                                "minecraft:bamboo_block=300",
                                "minecraft:stripped_oak_log=300", "minecraft:stripped_spruce_log=300",
                                "minecraft:stripped_birch_log=300", "minecraft:stripped_jungle_log=300",
                                "minecraft:stripped_acacia_log=300", "minecraft:stripped_dark_oak_log=300",
                                "minecraft:stripped_mangrove_log=300", "minecraft:stripped_cherry_log=300",
                                "minecraft:stripped_crimson_stem=300", "minecraft:stripped_warped_stem=300",
                                // 早期内部九百九十九：表尾两条是标签行（同矿表）——打了原版木材
                                // 标签的模组原木默认也砍；不存在的标签恒不命中。
                                "#minecraft:logs=300", "#minecraft:bamboo_blocks=300"),
                        // 早期内部九百八十：只写 `id=价值` 了；仍接受旧版的 `!id` 行（历史存档里还留着，
                        // 解析时按"不进表 = 不挖/不砍"处理）——直接拒绝会让整份配置文件校验失败。
                        o -> o instanceof String s && (s.startsWith("!") ? s.length() > 1 : s.contains("=")));
        WOOD_SEARCH_RADIUS = BUILDER.comment("木材检索半径（水平）")
                .translation("config.promaid.wood.searchRadius").defineInRange("searchRadius", 48, 8, 64);
        WOOD_DOWN_RANGE = BUILDER.comment("垂直向下搜索范围（格）——树在地表，默认只往下看 4 格")
                .translation("config.promaid.wood.downRange").defineInRange("downRange", 4, 1, 32);
        WOOD_UP_RANGE = BUILDER.comment("垂直向上搜索范围（格）——树冠/巨型蘑菇很高，默认 24")
                .translation("config.promaid.wood.upRange").defineInRange("upRange", 24, 4, 64);
        WOOD_BREAK_BUDGET = BUILDER.comment("穿透预算（允许挖开多少层不可开路挡路方块）——与挖矿共享障碍物名单")
                .translation("config.promaid.wood.breakBudget").defineInRange("breakBudget", 22, 0, 64);
        WOOD_SPEED_FACTOR = BUILDER.comment("砍伐速度系数（1.0=玩家速度，1.2=快20%）")
                .translation("config.promaid.wood.speedFactor").defineInRange("speedFactor", 1.2, 0.5, 3.0);
        WOOD_MOVE_SPEED = BUILDER.comment("接近木材速度倍率（0.6→0.3——伐木移速至少快一倍，观感像狂奔；0.3 = 挖矿同款基础的一半，悠闲走向下一棵树）")
                .translation("config.promaid.wood.moveSpeed").defineInRange("moveSpeed", 0.3, 0.2, 1.5);
        WOOD_JUNK_KEEP = BUILDER.comment("废石保留量——砍树途中挖穿泥土/石头产生的废石每种保留几组")
                .translation("config.promaid.wood.junkKeep").defineInRange("junkKeep", 32, 4, 128);
        WOOD_PLACED_LIFETIME = BUILDER.comment("搭方块清理时间（秒）")
                .translation("config.promaid.wood.placedLifetime").defineInRange("placedLifetime", 5, 3, 60);
        WOOD_SOFT_NO_DURABILITY = BUILDER.comment("软方块（徒手可挖）开路不消耗斧耐久")
                .translation("config.promaid.wood.softNoDurability").define("softNoDurability", true);
        WOOD_PILLAR_GUARD = BUILDER.comment("搭方块防掉落（潜行效果，速度不变）")
                .translation("config.promaid.wood.pillarGuard").define("pillarGuard", true);
        WOOD_HARD_BLOCK_REPORT = BUILDER.comment("硬挡路（箱子/机器等）报点弃置该木材")
                .translation("config.promaid.wood.hardBlockReport").define("hardBlockReport", true);
        // 早期内部四十一（反馈："隔墙找木材视线感知默认打开——增加容错率"）：
        // 树木天然被树冠/地形遮挡，关着容错率太低（玩家反感"找不到树"）
        WOOD_SEEK_THROUGH_WALLS = BUILDER.comment("透视感知（隔墙找木材，默认开）——开启后女仆能发现视线被方块挡住的木材并挖通开路；关闭则像玩家一样只发现视线无阻的木材（树叶不挡视线）")
                .translation("config.promaid.wood.seekThroughWalls").define("seekThroughWalls", true);
        WOOD_ANCHOR_TIMEOUT = BUILDER.comment("锚点出框超时（tick）")
                .translation("config.promaid.wood.anchorTimeout").defineInRange("anchorTimeout", 200, 40, 1200);
        WOOD_RELOCATE_THROTTLE = BUILDER.comment("重定位节流（tick，防边界抖动）")
                .translation("config.promaid.wood.relocateThrottle").defineInRange("relocateThrottle", 20, 4, 200);
        WOOD_REACH = BUILDER.comment("砍伐距离（格）")
                .translation("config.promaid.wood.reach").defineInRange("reach", 4.5, 2.0, 8.0);
        WOOD_PILLAR_COOLDOWN = BUILDER.comment("搭方块冷却（tick，垫脚下/搭路节奏）")
                .translation("config.promaid.wood.pillarCooldown")
                // 早期内部五十四：4→2；早期内部二百一十五：默认回到 4——连续高速垫块
                // 容易失足摔死，与搭路节奏（4 tick）统一，只比玩家手速略快一点点
                .defineInRange("pillarCooldown", 4, 1, 20);
        // 早期内部二百二十八（反馈："种树 CD 差不多五秒左右，可以在伐木面板调"）：
        // 随手种树——独立模块（MaidPlanting），触发 = 伐木模式（伐木行为每 20 tick 调起）
        // 早期内部二百二十九（反馈："是否能够种树也是有个开关的，默认开启"）：总开关
        WOOD_PLANT_SAPLING_ENABLED = BUILDER.comment("随手种树（默认开）：她手上有树苗、附近（半径 6 格）有可种土块时随手种一棵（触发 = 伐木模式，独立模块）；关闭 = 只砍树不种树（树苗留在背包/地上）")
                .translation("config.promaid.wood.plantSaplingEnabled").define("plantSaplingEnabled", true);
        WOOD_PLANT_SAPLING_COOLDOWN = BUILDER.comment("补种树苗冷却（tick，默认 100≈5 秒）：她手上有树苗、附近（半径 6 格）有可种土块时随手种一棵，两次种植最短间隔；调小种得更勤（树苗消耗也更快）")
                .translation("config.promaid.wood.plantSaplingCooldown").defineInRange("plantSaplingCooldown", 100, 20, 600);
        WOOD_JUNK_CHECK_INTERVAL = BUILDER.comment("废石清理检查间隔（tick）")
                .translation("config.promaid.wood.junkCheckInterval").defineInRange("junkCheckInterval", 100, 20, 400);
        // 早期内部六十一（借鉴 女仆框架-法术类 预算制探测）：全量扫描分帧执行
        WOOD_SCAN_BUDGET = BUILDER.comment("伐木扫描预算（格/tick，默认 4096）：全量扫描木材框改为分帧执行——每 tick 最多检查这么多格，剩余下 tick 继续（扫完前女仆短暂无目标）；调小更不卡服但找树变慢，调大找树快但单 tick 尖峰高")
                .translation("config.promaid.wood.scanBudget").defineInRange("scanBudget", 4096, 256, 65536);
        WOOD_SKIP_REPORT_INTERVAL = BUILDER.comment("跳过木材/被挡住播报间隔（tick，防刷屏）")
                .translation("config.promaid.wood.skipReportInterval").defineInRange("skipReportInterval", 600, 100, 2400);
    WOOD_CHAIN_MINING = BUILDER.comment("连锁砍伐（同一棵树的相连木材一次砍完——树干天然相连，默认开启）")
            .translation("config.promaid.wood.chainMining").define("chainMining", true);
        WOOD_AUTO_COLLECT = BUILDER.comment("自动收集（砍伐掉落物直接进女仆背包，不进世界）")
                .translation("config.promaid.wood.autoCollect").define("autoCollect", true);
        WOOD_NO_PICKUP = BUILDER.comment("伐木中禁止拾取掉落物（默认开）：砍树期间不掉头去捡地上的东西（掉落物由伐木流程即时回收）；关闭 = 干活时也照常去捡")
                .translation("config.promaid.wood.noPickup").define("noPickup", true);
        WOOD_HARD_TIMEOUT = BUILDER.comment("单棵树木硬超时（秒，默认 60）：同一棵树连续这么久还没砍倒——哪怕她一直在走位、一直在砍——也放弃它，效果与播报同「这块我够不到」；0 = 关闭")
                .translation("config.promaid.wood.hardTimeout")
                .defineInRange("hardTimeout", 60, 0, 600);
        WOOD_CHAIN_LIMIT = BUILDER.comment("连锁砍伐上限（块）：一次连锁砍伐的最大方块数")
                .translation("config.promaid.wood.chainLimit").defineInRange("chainLimit", 16, 4, 64);
        WOOD_LEAVES_CLEAR = BUILDER.comment("树冠清理（默认开）：砍掉一段树干时，顺手清掉那一段周围（水平 3 格、向上 6 格内）连着的树叶——跟着砍树逐层推进，不会一次性把整棵树冠清掉；她走路被树冠卡住时，也会清掉身边 3×3×3 的树叶。掉落物/树苗直接进背包（树叶不清会挂着挡视线还慢慢掉东西）。关闭则只砍树干、树叶靠自然衰减")
                .translation("config.promaid.wood.leavesClear").define("leavesClear", true);
        BUILDER.pop();

        // ---- Promaid AI 总开关 ----
        BUILDER.comment("Promaid AI 设置").translation("config.promaid.ai").push("ai");
        AI_ENABLE = BUILDER.comment("Promaid AI 总开关（默认关）：开启 = 本模组自己的主动对话、自主决策、AI 记忆提取/注入/检索、AI 工具、语言翻译等全部启用；关闭 = 全部停手，不影响 TLM 自带 AI 对话、TTS 或其他模组。下方各分项设置保留。")
                .translation("config.promaid.ai.enable").define("enable", false);
        // R1876：只改声明默认值对老 toml 无效（里面已写着旧默认 true）；用一次性标记把老档搬成关。
        // 标记落盘后玩家再手动打开不会被反复关（与营火烹饪等默认迁移同一套口径）。
        AI_ENABLE_OFF_MIGRATED = INTERNAL.comment("内部标记：AI 总开关默认改关迁移（true→false）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.ai.enableOffMigrated").define("aiEnableOffMigrated", false);
        BUILDER.pop();

        // ---- 天使数值（R1877）----
        BUILDER.comment("天使数值（R1877：整合包可调；默认值与当前行为一致）")
                .translation("config.promaid.angel").push("angel");
        ANGEL_HEALTH = BUILDER.comment("天使每段血量（默认 100）：改后新生成/换段的天使使用新上限")
                .translation("config.promaid.angel.health")
                .defineInRange("health", 100.0D, 1.0D, 100000.0D);
        ANGEL_ARMOR = BUILDER.comment("天使基础护甲（默认 30）：护甲属性，其它加成另算")
                .translation("config.promaid.angel.armor")
                .defineInRange("armor", 30.0D, 0.0D, 10000.0D);
        ANGEL_MAX_HIT_DAMAGE = BUILDER.comment("天使单次受到伤害上限（默认 50）：动态减伤后再按此值封顶；百分比伤害关闭时也用它")
                .translation("config.promaid.angel.maxHitDamage")
                .defineInRange("maxHitDamage", 50.0D, 0.0D, 100000.0D);
        ANGEL_DYNAMIC_REDUCTION_PER_HIT = BUILDER.comment("动态减伤：窗口内每多挨一下叠多少（默认 0.15 = 15%）")
                .translation("config.promaid.angel.dynamicReductionPerHit")
                .defineInRange("dynamicReductionPerHit", 0.15D, 0.0D, 1.0D);
        ANGEL_DYNAMIC_REDUCTION_MAX = BUILDER.comment("动态减伤上限（默认 0.99 = 99%）")
                .translation("config.promaid.angel.dynamicReductionMax")
                .defineInRange("dynamicReductionMax", 0.99D, 0.0D, 1.0D);
        ANGEL_DYNAMIC_REDUCTION_WINDOW_TICKS = BUILDER.comment("动态减伤窗口（tick，默认 60 = 3 秒）：只统计最近这么多拍内的受击")
                .translation("config.promaid.angel.dynamicReductionWindowTicks")
                .defineInRange("dynamicReductionWindowTicks", 60, 1, 1200);
        ANGEL_DYNAMIC_REDUCTION_MIN_DAMAGE = BUILDER.comment("动态减伤后的最低单发伤害（默认 0.5）：防止连发被压到 0")
                .translation("config.promaid.angel.dynamicReductionMinDamage")
                .defineInRange("dynamicReductionMinDamage", 0.5D, 0.0D, 1000.0D);
        ANGEL_RANGED_PROTECTION_RANGE = BUILDER.comment("远程保护距离（格，默认 30）：来源超过这个距离的伤害直接拒绝")
                .translation("config.promaid.angel.rangedProtectionRange")
                .defineInRange("rangedProtectionRange", 30.0D, 1.0D, 256.0D);
        ANGEL_RANGED_PROTECTION_FULL_RANGE = BUILDER.comment("远程保护满伤距离（格，默认 20）：这个距离内不衰减，之外线性衰减到 0")
                .translation("config.promaid.angel.rangedProtectionFullRange")
                .defineInRange("rangedProtectionFullRange", 20.0D, 0.0D, 256.0D);
        ANGEL_GUN_DAMAGE_TAKE = BUILDER.comment("枪械伤害承伤倍率（默认 0.20 = 只吃 20%）")
                .translation("config.promaid.angel.gunDamageTake")
                .defineInRange("gunDamageTake", 0.20D, 0.0D, 1.0D);
        ANGEL_TRUE_DAMAGE = BUILDER.comment("过载真伤半（默认开）：开 = 使用 maid_smart:overload_true（绕过护甲/效果/附魔）；关 = 两半都走普通伤害源")
                .translation("config.promaid.angel.trueDamage").define("trueDamage", true);
        ANGEL_DAMAGE_MULTIPLIER = BUILDER.comment("天使全局输出倍率（默认 1.0）")
                .translation("config.promaid.angel.damageMultiplier")
                .defineInRange("damageMultiplier", 1.0D, 0.0D, 100.0D);
        ANGEL_MELEE_DAMAGE_MULTIPLIER = BUILDER.comment("天使近战伤害倍率（默认 1.0）")
                .translation("config.promaid.angel.meleeDamageMultiplier")
                .defineInRange("meleeDamageMultiplier", 1.0D, 0.0D, 100.0D);
        ANGEL_SKILL_DAMAGE_MULTIPLIER = BUILDER.comment("天使技能伤害总倍率（默认 1.0）：乘在各技能基础伤害上")
                .translation("config.promaid.angel.skillDamageMultiplier")
                .defineInRange("skillDamageMultiplier", 1.0D, 0.0D, 100.0D);
        ANGEL_SKILL_METEOR_DAMAGE = BUILDER.comment("陨石/落雷 AOE 基础伤害（默认 10）")
                .translation("config.promaid.angel.skillMeteorDamage")
                .defineInRange("skillMeteorDamage", 10.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_SHELL_DAMAGE = BUILDER.comment("龙卷炮弹基础伤害（默认 10）")
                .translation("config.promaid.angel.skillShellDamage")
                .defineInRange("skillShellDamage", 10.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_TORNADO_DAMAGE = BUILDER.comment("龙卷风每 10 拍持续伤害（默认 1）")
                .translation("config.promaid.angel.skillTornadoDamage")
                .defineInRange("skillTornadoDamage", 1.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_OVERDRIVE_DAMAGE = BUILDER.comment("过载破甲弹基础伤害（默认 10，再乘饰品加成与技能倍率）")
                .translation("config.promaid.angel.skillOverdriveDamage")
                .defineInRange("skillOverdriveDamage", 10.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_FOXFIRE_DAMAGE = BUILDER.comment("狐之梦火每跳基础伤害（默认 1）")
                .translation("config.promaid.angel.skillFoxfireDamage")
                .defineInRange("skillFoxfireDamage", 1.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_ORB_DAMAGE = BUILDER.comment("切磋风灵贴身伤害基础值（默认 3）")
                .translation("config.promaid.angel.skillOrbDamage")
                .defineInRange("skillOrbDamage", 3.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_WILD_ORB_DAMAGE = BUILDER.comment("野风灵撞击伤害基础值（默认 6）")
                .translation("config.promaid.angel.skillWildOrbDamage")
                .defineInRange("skillWildOrbDamage", 6.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_LIGHTNING_DAMAGE = BUILDER.comment("天使落雷/风爆基础伤害（默认 10）")
                .translation("config.promaid.angel.skillLightningDamage")
                .defineInRange("skillLightningDamage", 10.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_COUNTER_DAMAGE = BUILDER.comment("0 态反击基础伤害（默认 17）")
                .translation("config.promaid.angel.skillCounterDamage")
                .defineInRange("skillCounterDamage", 17.0D, 0.0D, 10000.0D);
        ANGEL_SKILL_ORB_SELF_DAMAGE = BUILDER.comment("风灵撞上天使时对她的伤害（默认 15）")
                .translation("config.promaid.angel.skillOrbSelfDamage")
                .defineInRange("skillOrbSelfDamage", 15.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_ANGEL_TORNADO_DAMAGE = BUILDER.comment("天使施放龙卷风：炮弹基础伤害（默认 10）")
                .translation("config.promaid.angel.spellAngelTornadoDamage")
                .defineInRange("spellAngelTornadoDamage", 10.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_PLAYER_TORNADO_DAMAGE = BUILDER.comment("玩家施放龙卷风：炮弹基础伤害（默认 10）")
                .translation("config.promaid.angel.spellPlayerTornadoDamage")
                .defineInRange("spellPlayerTornadoDamage", 10.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_ANGEL_METEOR_DAMAGE = BUILDER.comment("天使施放天降火焰：单颗基础伤害（默认 2）")
                .translation("config.promaid.angel.spellAngelMeteorDamage")
                .defineInRange("spellAngelMeteorDamage", 2.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_PLAYER_METEOR_DAMAGE = BUILDER.comment("玩家施放天降火焰：单颗基础伤害（默认 2）")
                .translation("config.promaid.angel.spellPlayerMeteorDamage")
                .defineInRange("spellPlayerMeteorDamage", 2.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_ANGEL_LIGHTNING_DAMAGE = BUILDER.comment("天使施放落雷：基础伤害（默认 14）")
                .translation("config.promaid.angel.spellAngelLightningDamage")
                .defineInRange("spellAngelLightningDamage", 14.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_PLAYER_LIGHTNING_DAMAGE = BUILDER.comment("玩家施放落雷：基础伤害（默认 14）")
                .translation("config.promaid.angel.spellPlayerLightningDamage")
                .defineInRange("spellPlayerLightningDamage", 14.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_ANGEL_WIND_SPIRIT_DAMAGE = BUILDER.comment("天使施放风灵：基础伤害（默认 5，再加卷轴等级）")
                .translation("config.promaid.angel.spellAngelWindSpiritDamage")
                .defineInRange("spellAngelWindSpiritDamage", 5.0D, 0.0D, 10000.0D);
        ANGEL_SPELL_PLAYER_WIND_SPIRIT_DAMAGE = BUILDER.comment("玩家施放风灵：基础伤害（默认 5，再加卷轴等级）")
                .translation("config.promaid.angel.spellPlayerWindSpiritDamage")
                .defineInRange("spellPlayerWindSpiritDamage", 5.0D, 0.0D, 10000.0D);
        ANGEL_DUEL_ABSORB_ENABLE = BUILDER.comment("切磋白心开关（默认开）：每轮给挑战者补自定义白心；白心存在时为霸体且不附着火焰")
                .translation("config.promaid.angel.duelAbsorbEnable").define("duelAbsorbEnable", true);
        ANGEL_DUEL_ABSORB_POINTS = BUILDER.comment("切磋白心：1~4 段每轮补到多少点（默认 5 = 2.5 颗；1 颗 = 2 点）")
                .translation("config.promaid.angel.duelAbsorbPoints")
                .defineInRange("duelAbsorbPoints", 5.0D, 0.0D, 100000.0D);
        ANGEL_DUEL_ABSORB_POINTS_LATE = BUILDER.comment("切磋白心：5~9 段每轮补到多少点（默认 10 = 5 颗；第 4 段仍为 5 点）")
                .translation("config.promaid.angel.duelAbsorbPointsLate")
                .defineInRange("duelAbsorbPointsLate", 10.0D, 0.0D, 100000.0D);
        ANGEL_DUEL_ABSORB_LATE_PHASE = BUILDER.comment("切磋白心：从第几段开始用加量档（默认 5：前 4 段 5 点，5~9 段 10 点）")
                .translation("config.promaid.angel.duelAbsorbLatePhase")
                .defineInRange("duelAbsorbLatePhase", 5, 0, 100000);
        ANGEL_DUEL_ABSORB_INTERVAL_TICKS = BUILDER.comment("切磋白心补给间隔（tick，默认 200 = 10 秒）")
                .translation("config.promaid.angel.duelAbsorbIntervalTicks")
                .defineInRange("duelAbsorbIntervalTicks", 200, 0, 100000);
        ANGEL_WHITE_HEART_TUNING_MIGRATED = INTERNAL.comment("内部标记：白心数值默认调整迁移（4~9 段 16→20 点、加量起始段 6→4、补给 300→200 tick）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.angel.whiteHeartTuningMigrated").define("whiteHeartTuningMigrated", false);
        ANGEL_DUEL_PHASE4_MIGRATED = INTERNAL.comment("内部标记：第 4 段白心改回 10 点（加量起始段 4→5）迁移是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.angel.duelPhase4Migrated").define("duelPhase4Migrated", false);
        ANGEL_DUEL_ABSORB_HALVED_MIGRATED = INTERNAL.comment("内部标记：默认白心减半迁移（10→5 点、20→10 点）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.angel.duelAbsorbHalvedMigrated").define("duelAbsorbHalvedMigrated", false);
        ANGEL_SHIELD_BREAK_ENABLE = BUILDER.comment("切磋破盾开关（默认开）：6~9 段同一面盾挡下额定次数后强制破盾")
                .translation("config.promaid.angel.shieldBreakEnable").define("shieldBreakEnable", true);
        ANGEL_SHIELD_BREAK_PHASE_MIN = BUILDER.comment("切磋破盾：起始段（默认 6）")
                .translation("config.promaid.angel.shieldBreakPhaseMin")
                .defineInRange("shieldBreakPhaseMin", 6, 0, 100000);
        ANGEL_SHIELD_BREAK_PHASE_MAX = BUILDER.comment("切磋破盾：结束段（默认 9）")
                .translation("config.promaid.angel.shieldBreakPhaseMax")
                .defineInRange("shieldBreakPhaseMax", 9, 0, 100000);
        ANGEL_SHIELD_BREAK_BLOCKS = BUILDER.comment("切磋破盾：同一面盾挡下多少次攻击后破盾（默认 100）")
                .translation("config.promaid.angel.shieldBreakBlocks")
                .defineInRange("shieldBreakBlocks", 100, 0, 100000);
        ANGEL_SHIELD_BREAK_COOLDOWN_TICKS = BUILDER.comment("切磋破盾：破盾后的物品冷却（tick，默认 600 = 30 秒）")
                .translation("config.promaid.angel.shieldBreakCooldownTicks")
                .defineInRange("shieldBreakCooldownTicks", 600, 0, 100000);
        ANGEL_UNITY_FINALE_TICKS = BUILDER.comment("第 9 段万法归一终段倒计时（tick，默认 1440 = 72 秒；不扣血，走完判胜）")
                .translation("config.promaid.angel.unityFinaleTicks")
                .defineInRange("unityFinaleTicks", 1440, 0, 100000);
        ANGEL_SPELL_SCHOOL_ENABLE = BUILDER.comment("天使圣咏流派（默认开）：开 = 后段法术书铭刻十二式天使圣咏、创造栏给十二张卷轴；关 = 退回旧十二式借用表")
                .translation("config.promaid.angel.spellSchoolEnable")
                .define("spellSchoolEnable", true);
        BUILDER.pop();

        // ---- AI 记忆 ----
        BUILDER.comment("AI 记忆设置").translation("config.promaid.memory").push("memory");
        MEMORY_ENABLE = BUILDER.comment("AI 记忆系统全局开关（per-maid 可覆盖）")
                .translation("config.promaid.memory.enable").define("enable", true);
        MEMORY_EXTRACT_THRESHOLD = BUILDER.comment("攒满多少条新对话触发一次 LLM 提取")
                .translation("config.promaid.memory.extractThreshold")
                // 早期内部：12 → 8——旧默认偏高，日常短聊（几句寒暄）永远攒不满 → "记忆没反应"感
                .defineInRange("extractThreshold", 8, 4, 64);
        MEMORY_MAX_ENTRIES = BUILDER.comment("记忆段落上限（超出淘汰低重要度）")
                .translation("config.promaid.memory.maxEntries").defineInRange("maxEntries", 128, 16, 512);
        MEMORY_PROMPT_TOP_N = BUILDER.comment("注入对话的相关记忆条数")
                .translation("config.promaid.memory.promptTopN").defineInRange("promptTopN", 5, 1, 10);
        MEMORY_MAX_MESSAGE_CHARS = BUILDER.comment("提取时每条对话消息最大字符数")
                .translation("config.promaid.memory.maxMessageChars")
                .defineInRange("maxMessageChars", 600, 50, 2000);
        // 早期内部：记忆子功能精准开关（接更强 agent 时可单独关闭让位）
        MEMORY_RELATION_INJECT = BUILDER.comment("关系三元组注入对话（主人-喜欢-红茶）")
                .translation("config.promaid.memory.relationInject").define("relationInject", true);
        MEMORY_CONFLICT_OVERRIDE = BUILDER.comment("冲突覆盖（新记忆高重要度覆盖旧记忆）")
                .translation("config.promaid.memory.conflictOverride").define("conflictOverride", true);
        MEMORY_CORE_FOLD = BUILDER.comment("摘要折叠（核心记忆常驻+扩展按需）")
                .translation("config.promaid.memory.coreFold").define("coreFold", true);
        MEMORY_WORKING_NOTE = BUILDER.comment("工作笔记（跨对话任务状态注入）")
                .translation("config.promaid.memory.workingNote").define("workingNote", true);
        // 早期内部：未完成的事——移植自 法术类 的事件「终止:0」标记
        MEMORY_OPEN_EVENTS = BUILDER.comment("未完成的事（默认开，移植自 Sphantosis）：提取时给「主人说要去做某事 / 在等一个结果 / 计划还没落地」这类事件打上 open:1 标记，注入对话时渲染成「她记挂着的事」那一段——女仆才能主动接上「上次那件事怎么样了」，而不是干等主人自己再提。只取最近 2 条，宁缺毋滥（提取时拿不准一律不标）。关掉 = 提取仍照常，只是不再单独注入这一段")
                .translation("config.promaid.memory.openEvents").define("openEvents", true);
        MEMORY_SCAN_INTERVAL = BUILDER.comment("记忆调度扫描间隔（秒）")
                .translation("config.promaid.memory.scanInterval")
                .defineInRange("scanInterval", 20, 5, 120);
        MEMORY_PROJECTION_CHARS = BUILDER.comment("注入对话的记忆投影字符上限")
                .translation("config.promaid.memory.projectionChars")
                .defineInRange("projectionChars", 1200, 200, 4000);
        MEMORY_EXTRACT_TIMEOUT_MIN = BUILDER.comment("LLM 提取超时（分钟，超时允许重试）")
                .translation("config.promaid.memory.extractTimeoutMin")
                .defineInRange("extractTimeoutMin", 5, 1, 30);
        MEMORY_RRF_K = BUILDER.comment("检索融合参数（RRF k，越大越平均）")
                .translation("config.promaid.memory.rrfK")
                .defineInRange("rrfK", 60.0, 10.0, 200.0);
        MEMORY_DECAY_DAYS = BUILDER.comment("记忆衰减周期（天，未访问且重要度低删除）")
                .translation("config.promaid.memory.decayDays")
                .defineInRange("decayDays", 30, 1, 180);
        MEMORY_DECAY_SALIENCE = BUILDER.comment("衰减保留重要度（低于此值的非永久记忆可能被删）")
                .translation("config.promaid.memory.decaySalience")
                .defineInRange("decaySalience", 3, 1, 10);
        // 早期内部：记忆防抖写盘——写盘延迟合并（默认 20 秒一次批量写），
        // 避免每次写入/检索都全量重写 6 个 jsonl（多女仆时是服务端 IO 热点）
        MEMORY_LAZY_SAVE = BUILDER.comment("防抖写盘（内存累积后按 scanInterval 批量落盘，减少磁盘 IO）")
                .translation("config.promaid.memory.lazySave").define("lazySave", true);
        // 早期内部：记忆维护周期——之前 prune 只挂在写入路径上，老记忆永远不衰减；
        // 现在由调度器每 N 分钟跑一次 runMaintenance（固化/年龄衰减/访问半衰/关系置信度衰减/error_mark 传播）
        MEMORY_MAINTENANCE_MIN = BUILDER.comment("记忆维护周期（分钟，定期固化重要记忆、衰减陈旧记忆、降旧关系置信度）")
                .translation("config.promaid.memory.maintenanceMin")
                .defineInRange("maintenanceMin", 10, 1, 120);
        MEMORY_RELATION_DECAY_DAYS = BUILDER.comment("关系置信度衰减周期（天，非永久关系 N 天未被强化则置信度×0.85，低到 0.15 变 inactive）")
                .translation("config.promaid.memory.relationDecayDays")
                .defineInRange("relationDecayDays", 60, 7, 365);
        // 早期内部：记忆独立 API 绑定——填写格式同 女仆框架（OpenAI 兼容 地址/密钥/模型）；
        // 全部留空 = 跟随 女仆框架 女仆当前 LLM 站点；任一填写则该项用自定义值，其余仍跟随 女仆框架
        MEMORY_API_URL = BUILDER.comment("记忆 API 地址（OpenAI 兼容 chat/completions 端点，留空 = 跟随 TLM）")
                .translation("config.promaid.memory.apiUrl").define("apiUrl", "");
        MEMORY_API_KEY = BUILDER.comment("记忆 API 密钥（填了自定义地址时只认这里，留空 = 不发送密钥；地址留空时才跟随 TLM；明文存 config/promaid-common.toml，与 TLM sites/llm.json 一致）")
                .translation("config.promaid.memory.apiKey").define("apiKey", "");
        MEMORY_API_MODEL = BUILDER.comment("记忆 API 模型（留空 = 跟随 TLM 女仆当前模型）")
                .translation("config.promaid.memory.apiModel").define("apiModel", "");
        // 多级记忆索引（移植自 法术类 MemoryArchiver / memory_index_db）：
        // 跨日/周/月边界与玩家睡醒时自动生成日/3日/周/月四级日记式摘要索引，
        // 永久归档供对话检索（query_memory_index 工具 + 召回路 + 投影注入）
        MEMORY_INDEX_ENABLE = BUILDER.comment("多级记忆索引（日/3日/周/月日记式摘要，跨边界与睡醒自动生成，移植自 Sphantosis）")
                .translation("config.promaid.memory.indexEnable").define("indexEnable", true);
        MEMORY_INDEX_ON_SLEEP = BUILDER.comment("睡一觉自动处理（玩家睡醒后生成当日记忆日记 + 短期记忆整簇转长期）")
                .translation("config.promaid.memory.indexOnSleep").define("indexOnSleep", true);
        MEMORY_INDEX_ON_LOGOUT = BUILDER.comment("会话收尾归档（玩家登出=真人结束一天，收尾当日记忆；单人关服竞态由下次进游戏自动补完成）")
                .translation("config.promaid.memory.indexOnLogout").define("indexOnLogout", true);
        MEMORY_INDEX_MONTH_TOP_N = BUILDER.comment("月级索引保留事件数（按重要度排序保留的最多事件数）")
                .translation("config.promaid.memory.indexMonthTopN")
                .defineInRange("indexMonthTopN", 20, 5, 100);
        MEMORY_INDEX_MAX_EVENTS = BUILDER.comment("单次索引事件上限（跨度内事件过多时按重要度裁剪再生成日记——控制摘要上下文长度）")
                .translation("config.promaid.memory.indexMaxEvents")
                .defineInRange("indexMaxEvents", 40, 10, 200);
        MEMORY_SHORT_TERM_DAYS = BUILDER.comment("短期→长期转移阈值（游戏日，关联簇全部段落超过该年龄才整簇转移）")
                .translation("config.promaid.memory.shortTermDays")
                .defineInRange("shortTermDays", 3, 1, 30);
        // 早期内部：记忆升级（借鉴 maidsoulcore AffectEngine/CharacterPackage/DailyMemoryConsolidator）
        MEMORY_AFFECT_SNAPSHOT = BUILDER.comment("情绪快照写入记忆（每条新记忆附带当时 PAD 情绪，供回看/分析；旧记忆不受影响）")
                .translation("config.promaid.memory.affectSnapshot").define("affectSnapshot", true);
        MEMORY_PERSONA = BUILDER.comment("人格种子注入（每女仆 persona.properties + traits.properties + core_memories.jsonl 只读投影——人设与聊天记忆分离，聊天不改写人格；首次自动生成默认模板）")
                .translation("config.promaid.memory.persona").define("persona", true);
        MEMORY_CARE_POINTS = BUILDER.comment("每日关心点（每日回顾附上'下次该怎么对主人'的行动建议——从情绪残留/边界/风格推导，主动会话自动复用）")
                .translation("config.promaid.memory.carePoints").define("carePoints", true);
        MEMORY_DUAL_AGENT = BUILDER.comment("双 agent 提取（摘要与事实/事件分两次独立 LLM 调用，更聚焦互不阻塞；关 = 单次合并提取省 token）")
                .translation("config.promaid.memory.dualAgent").define("dualAgent", true);
        MEMORY_PERSONA_UNIFY = BUILDER.comment("人设统一（TLM 原版已有人设时，人格种子块降级为补充——只补人格参数/核心记忆，不再重复身份，冲突以 TLM 设定为准；关 = 双人设并存）")
                .translation("config.promaid.memory.personaUnify").define("personaUnify", true);
        // ===== 早期内部八百二十九c：移植 maidsoulcore v3 检索能力（默认取便宜的、稳的） =====
        MEMORY_RECALL_GATE = BUILDER.comment("记忆召回闸门（移植自 MemoryRecallGate）：不必每轮都按完整口径投影——无新消息、未到最小间隔且话题未变时走精简投影省 token；显式回忆线索（记得/上次/之前）强制放行")
                .translation("config.promaid.memory.recallGate").define("recallGate", true);
        MEMORY_RECALL_MIN_INTERVAL = BUILDER.comment("召回最小间隔（秒）：两次完整召回之间至少隔这么久")
                .translation("config.promaid.memory.recallMinInterval").defineInRange("recallMinInterval", 45, 0, 3600);
        MEMORY_RECALL_MIN_MESSAGES = BUILDER.comment("触发重召回所需的最少新增消息数")
                .translation("config.promaid.memory.recallMinMessages").defineInRange("recallMinMessages", 2, 0, 64);
        MEMORY_RECALL_CACHE_TTL = BUILDER.comment("召回缓存有效期（秒）")
                .translation("config.promaid.memory.recallCacheTtl").defineInRange("recallCacheTtl", 120, 0, 86400);
        MEMORY_GRAPH_ENABLE = BUILDER.comment("关系图多跳召回（移植自 MemoryGraphStore）：query 命中实体后按 maxHops 跳传播，能答'主人的朋友是谁'这类多跳问题；关 = 回退一跳词面匹配")
                .translation("config.promaid.memory.graphEnable").define("graphEnable", true);
        MEMORY_GRAPH_HOPS = BUILDER.comment("关系图最大跳数（1=只含直接命中）")
                .translation("config.promaid.memory.graphHops").defineInRange("graphHops", 2, 1, 4);
        MEMORY_TEMPORAL_ENABLE = BUILDER.comment("时间路召回（移植自 MinecraftTimeQuery）：把'昨天/上周/N天前'解析成游戏日窗口按时距检索")
                .translation("config.promaid.memory.temporalEnable").define("temporalEnable", true);
        MEMORY_PROFILE_ITEMS = BUILDER.comment("结构化画像条目（移植自 UserProfile$ProfileItem）：主人画像拆成 category|key|置信度 的可去重条目并注入")
                .translation("config.promaid.memory.profileItems").define("profileItems", true);
        MEMORY_SNAPSHOT_ENABLE = BUILDER.comment("记忆快照（移植自 MemorySnapshotStore）：女仆第一人称'心里话'（≤400字），常驻注入提供情绪连续性")
                .translation("config.promaid.memory.snapshotEnable").define("snapshotEnable", true);
        MEMORY_SNAPSHOT_EVERY_N = BUILDER.comment("每 N 次摘要刷新/生成一次记忆快照")
                .translation("config.promaid.memory.snapshotEveryN").defineInRange("snapshotEveryN", 3, 1, 50);
        MEMORY_CONTINUITY_ENABLE = BUILDER.comment("续写队列（移植自 ConversationContinuityStore）：发提取请求前把这批对话落盘，回调成功才摘除——关服重启不丢未总结的对话")
                .translation("config.promaid.memory.continuityEnable").define("continuityEnable", true);
        MEMORY_EVENT_POLICY = BUILDER.comment("世界事件策略（移植自 WorldEventMemoryPolicy）：过滤原版背景噪音事件、抬升危险/承诺类事件重要度")
                .translation("config.promaid.memory.eventPolicy").define("eventPolicy", true);
        MEMORY_AUDIT_ENABLE = BUILDER.comment("记忆审计（移植自 MemoryV3Store 审计元数据）：纠错/删除写 audit_log.jsonl，排查'记忆怎么变了'有据可查")
                .translation("config.promaid.memory.auditEnable").define("auditEnable", true);
        MEMORY_VECTOR_ENABLE = BUILDER.comment("向量语义检索（移植自 MemoryVectorIndex/HttpEmbeddingClient）：默认关——需自备 OpenAI 兼容 embeddings 端点，配好后 '我们上次挖的那个矿' 这类同义改写也能召回")
                .translation("config.promaid.memory.vectorEnable").define("vectorEnable", false);
        MEMORY_EMBED_URL = BUILDER.comment("embeddings 端点（OpenAI 兼容，如 https://api.siliconflow.cn/v1/embeddings）")
                .translation("config.promaid.memory.embedUrl").define("embedUrl", "");
        MEMORY_EMBED_KEY = BUILDER.comment("embeddings 密钥")
                .translation("config.promaid.memory.embedKey").define("embedKey", "");
        MEMORY_EMBED_MODEL = BUILDER.comment("embeddings 模型名（如 BAAI/bge-m3）")
                .translation("config.promaid.memory.embedModel").define("embedModel", "");
        MEMORY_EMBED_DIM = BUILDER.comment("向量维度（0=不校验；模型维度不一致会自动跳过不崩）")
                .translation("config.promaid.memory.embedDim").defineInRange("embedDim", 1024, 0, 8192);
        MEMORY_EMBED_TIMEOUT_MS = BUILDER.comment("embeddings 请求超时（毫秒）")
                .translation("config.promaid.memory.embedTimeout").defineInRange("embedTimeout", 5000, 500, 60000);
        MEMORY_EMBED_BATCH = BUILDER.comment("embeddings 单批文本数上限")
                .translation("config.promaid.memory.embedBatch").defineInRange("embedBatch", 16, 1, 128);
        BUILDER.pop();

        // ---- 感知（早期内部 新段：借鉴 maidsoulcore 感知变化检测）----
        BUILDER.comment("感知设置（快照对比检测变化，纯规则气泡播报）")
                .translation("config.promaid.perception").push("perception");
        PERCEPTION_ENABLE = BUILDER.comment("感知变化检测总开关")
                .translation("config.promaid.perception.enable").define("enable", true);
        PERCEPTION_HOSTILE = BUILDER.comment("敌对检测（出现/接近/消失）")
                .translation("config.promaid.perception.hostile").define("hostile", true);
        PERCEPTION_OWNER = BUILDER.comment("主人检测（受伤/血量低/看向女仆）")
                .translation("config.promaid.perception.owner").define("owner", true);
        PERCEPTION_WEATHER = BUILDER.comment("天气变化检测")
                .translation("config.promaid.perception.weather").define("weather", true);
        PERCEPTION_SCAN_INTERVAL = BUILDER.comment("快照扫描间隔（tick）")
                .translation("config.promaid.perception.scanInterval")
                .defineInRange("scanInterval", 20, 5, 100);
        PERCEPTION_EVENT_COOLDOWN = BUILDER.comment("同类事件播报限频（秒，非敌对事件用）")
                .translation("config.promaid.perception.eventCooldown")
                .defineInRange("eventCooldown", 30, 5, 300);
        PERCEPTION_HOSTILE_SHOW_COOLDOWN = BUILDER.comment("敌对感知显示限频（秒，默认 300 = 5 分钟一条）：只限「有敌人靠近了」这一条语音/气泡的显示间隔（感知检测照常，只是显示大大降频）。「附近的敌人都清掉了」单独走上面那条『感知事件限频』（默认 30 秒）——两条各算各的，靠近播过之后清敌语音不再被吞（此前三条敌袭语音共用一个 300 秒限频）")
                .translation("config.promaid.perception.hostileShowCooldown")
                .defineInRange("hostileShowCooldown", 300, 60, 3600);
        PERCEPTION_OWNER_LOW_HEALTH = BUILDER.comment("主人血量低阈值（%）")
                .translation("config.promaid.perception.ownerLowHealth")
                .defineInRange("ownerLowHealth", 30, 10, 90);
        PERCEPTION_LOOK_TICKS = BUILDER.comment("主人持续注视判定时长（秒）")
                .translation("config.promaid.perception.lookTicks")
                .defineInRange("lookTicks", 3, 1, 30);
        PERCEPTION_LOOK_ENTER_DEG = BUILDER.comment("看向进入角度（度）")
                .translation("config.promaid.perception.lookEnterDeg")
                .defineInRange("lookEnterDeg", 35.0, 10.0, 80.0);
        PERCEPTION_LOOK_EXIT_DEG = BUILDER.comment("看向退出角度（度）")
                .translation("config.promaid.perception.lookExitDeg")
                .defineInRange("lookExitDeg", 55.0, 20.0, 90.0);
        // 早期内部八百二十五：这条播报带语音（owner_looking.ogg），玩家要求每只女仆 1800 秒
        // （30 分钟）最多一次——独立于 30 秒的同类事件限频，按女仆各自计时
        PERCEPTION_LOOK_COOLDOWN = BUILDER.comment("「主人一直在看着我…」触发间隔（秒，每只女仆各自计时；默认 1800 = 30 分钟）")
                .translation("config.promaid.perception.lookCooldown")
                .defineInRange("lookCooldown", 1800, 5, 86400);
        BUILDER.pop();

        // ---- 情绪（早期内部 新段：PAD 情绪层）----
        BUILDER.comment("情绪设置（PAD 情绪层，独立于 TLM 好感等既有数值）")
                .translation("config.promaid.affect").push("affect");
        AFFECT_ENABLE = BUILDER.comment("PAD 情绪层总开关（事件驱动+落盘）")
                .translation("config.promaid.affect.enable").define("enable", true);
        AFFECT_INJECT = BUILDER.comment("情绪注入对话上下文（ai_affect）")
                .translation("config.promaid.affect.inject").define("inject", true);
        AFFECT_RECOVER_INTERVAL = BUILDER.comment("情绪静默恢复间隔（秒，无事件时情绪值缓慢回归）")
                .translation("config.promaid.affect.recoverInterval")
                .defineInRange("recoverInterval", 20, 5, 300);
        BUILDER.pop();

        // ---- AI 工具（早期内部 新段：LLM 工具精准开关）----
        BUILDER.comment("AI 工具设置（LLM 对话中可调用的增强工具）")
                .translation("config.promaid.aitools").push("aitools");
        AITOOLS_ENABLE = BUILDER.comment("Promaid AI 工具总开关（默认开）：只影响本模组登记的 AI 工具，不影响 TLM 自带 AI 对话、TTS 或其他模组；关闭 = 模型不再调用本模组工具（记忆、笔记、任务等），下方各工具勾选保留。")
                .translation("config.promaid.aitools.enable").define("enable", true);
        TOOL_REMEMBER = BUILDER.comment("remember 工具（LLM 主动写记忆，\"记住…\"）")
                .translation("config.promaid.aitools.remember").define("remember", true);
        TOOL_WORKING_NOTE = BUILDER.comment("working_note 工具（跨对话任务笔记）")
                .translation("config.promaid.aitools.workingNote").define("workingNote", true);
        // 早期内部：新 AI 工具——帮主人做事的两个"双手"工具
        TOOL_CRAFT = BUILDER.comment("smart_craft 工具（按配方合成——从自己背包取材料，成品交给主人）")
                .translation("config.promaid.aitools.craft").define("craft", true);
        TOOL_PLACE = BUILDER.comment("smart_place 工具（从背包取出方块放到指定位置）")
                .translation("config.promaid.aitools.place").define("place", true);
        // 早期内部：感知查询工具——先查后做（移植 PatchouliAI 查询工具集）
        TOOL_PERCEPTION = BUILDER.comment("perception_query 工具（look_around/terrain/build_site/inspect/scanblock/scanentity——建造前先探查环境，降低超时）")
                .translation("config.promaid.aitools.perception").define("perception", true);
        // 早期内部：工作清单注入——查询-行动闭环（任务计划 + 材料缺口）
        TOOL_WORK_LIST = BUILDER.comment("work_list 工具（query_todo/build_need——当前任务清单与建造材料缺口查询，杜绝'先生成清单再开工'的重复轮次）")
                .translation("config.promaid.aitools.workList").define("workList", true);
        // 早期内部：查看主人物品栏工具（只读查询主人背包内容）
        TOOL_OWNER_INVENTORY = BUILDER.comment("smart_owner_inventory 工具（查看主人背包里有什么——只读查询，不修改物品）")
                .translation("config.promaid.aitools.ownerInventory").define("ownerInventory", true);
        // 早期内部五百七十八：指挥三件套 + 状态自检（让模型能真正换模式/起飞/定工位/先查后做）
        TOOL_SWITCH_TASK = BUILDER.comment("smart_switch_task 工具（切换任务/工作模式——TLM 原生 + 本模组任务全可切，支持空袭/挖矿/砍树/建造/攻击/待命等中文别名；排班中的女仆拒绝外部指派）")
                .translation("config.promaid.aitools.switchTask").define("switchTask", true);
        TOOL_AIR_RAID = BUILDER.comment("smart_air_raid 工具（起飞空袭/停止空袭——可指定近战或远程、锁定目标，并回报\"缺不缺件\"）")
                .translation("config.promaid.aitools.airRaid").define("airRaid", true);
        TOOL_WORK_AREA = BUILDER.comment("smart_work_area 工具（把工作区设到此处并驻守 / 解除驻守恢复跟随 / 查看锚点——写的就是 TLM 那份 SchedulePos 排班锚点）")
                .translation("config.promaid.aitools.workArea").define("workArea", true);
        TOOL_READINESS = BUILDER.comment("smart_readiness 工具（只读自检——空袭三件套/弹药/驻守/排班/工作锚点/血量，让模型\"先查后做\"）")
                .translation("config.promaid.aitools.readiness").define("readiness", true);
        BUILDER.pop();

        // ---- 对话与提示 ----
        BUILDER.comment("对话与提示设置").translation("config.promaid.dialogue").push("dialogue");
        DIALOGUE_ENABLE = BUILDER.comment("对话与播报总开关（默认开）：关闭 = 工作状态播报、主动搭话等对话行为整体停手；下方各分项设置保留。")
                .translation("config.promaid.dialogue.enable").define("enable", true);
        DIALOGUE_STATUS_REPORTER = BUILDER.comment("工作状态播报（女仆卡住时气泡解释原因）")
                .translation("config.promaid.dialogue.statusReporter").define("statusReporter", true);
        DIALOGUE_REPORT_INTERVAL = BUILDER.comment("工作播报间隔（秒，默认 10）：女仆卡住时气泡播报的最短间隔，防刷屏")
                .translation("config.promaid.dialogue.reportInterval").defineInRange("reportInterval", 10, 3, 120);
        DIALOGUE_REPORT_RADIUS = BUILDER.comment("工作播报扫描范围")
                .translation("config.promaid.dialogue.reportRadius").defineInRange("reportRadius", 32, 8, 128);
        DIALOGUE_PROACTIVE = BUILDER.comment("主动对话（关心/夜晚/好感等主动开口）")
                .translation("config.promaid.dialogue.proactive").define("proactive", true);
        DIALOGUE_PROACTIVE_COOLDOWN = BUILDER.comment("两次主动发言最小间隔（分钟）")
                .translation("config.promaid.dialogue.proactiveCooldown").defineInRange("proactiveCooldown", 4, 1, 60);
        DIALOGUE_PROACTIVE_DAILY = BUILDER.comment("主动对话日上限（次，控 token 成本；4 → 12——7 阶段状态机需要更多发言额度）")
                .translation("config.promaid.dialogue.proactiveDaily").defineInRange("proactiveDaily", 12, 0, 50);
        // 早期内部一百九十四（反馈："有一些击杀日志时刻显示在我的屏幕上。能去掉吗？"）
        DIALOGUE_PROACTIVE_KILL = BUILDER.comment("击杀邀功对话（默认关）：女仆击杀敌人（主人 16 格内）后主动向主人邀功的 LLM 对话气泡——战斗频繁时击杀就冒一次（时刻刷屏很吵）；开启即恢复")
                .translation("config.promaid.dialogue.proactiveKill").define("proactiveKill", false);
        DIALOGUE_AUTONOMOUS = BUILDER.comment("自主决策（女仆自己换任务干活）")
                .translation("config.promaid.dialogue.autonomous").define("autonomous", true);
        DIALOGUE_AUTONOMOUS_COOLDOWN = BUILDER.comment("自主决策冷却（分钟）")
                .translation("config.promaid.dialogue.autonomousCooldown").defineInRange("autonomousCooldown", 10, 1, 120);
        DIALOGUE_AUTONOMOUS_DAILY = BUILDER.comment("自主决策日上限（次）")
                .translation("config.promaid.dialogue.autonomousDaily").defineInRange("autonomousDaily", 10, 0, 50);
        DIALOGUE_API_DAILY_LIMIT = BUILDER.comment("所有女仆每日主动 LLM 调用总量上限（token 成本；主动对话 / 自主决策 / 记忆提取 / 记忆归档，0 = 不限）")
                .translation("config.promaid.dialogue.apiDailyLimit").defineInRange("apiDailyLimit", 40, 0, 400);
        DIALOGUE_REPORT_CHECK = BUILDER.comment("工作播报检查间隔（tick）")
                .translation("config.promaid.dialogue.reportCheck")
                .defineInRange("reportCheck", 20, 4, 200);
        DIALOGUE_PROACTIVE_SCAN = BUILDER.comment("主动对话周期扫描间隔（秒）")
                .translation("config.promaid.dialogue.proactiveScan")
                .defineInRange("proactiveScan", 20, 5, 300);
        DIALOGUE_PROACTIVE_LOW_HP = BUILDER.comment("主动关心主人低血阈值（%）")
                .translation("config.promaid.dialogue.proactiveLowHp")
                .defineInRange("proactiveLowHp", 30, 10, 90);
        DIALOGUE_PROACTIVE_EVENT_CD = BUILDER.comment("主动对话事件驱动冷却（秒，重伤/死亡等紧急事件）")
                .translation("config.promaid.dialogue.proactiveEventCd")
                .defineInRange("proactiveEventCd", 30, 5, 300);
        DIALOGUE_AUTO_SCAN = BUILDER.comment("自主决策检查间隔（秒）")
                .translation("config.promaid.dialogue.autoScan")
                .defineInRange("autoScan", 60, 10, 600);
        DIALOGUE_AUTO_OWNER_RANGE = BUILDER.comment("自主决策触发主人范围")
                .translation("config.promaid.dialogue.autoOwnerRange")
                .defineInRange("autoOwnerRange", 16, 4, 64);
        DIALOGUE_AUTO_DAY_START = BUILDER.comment("自主决策工作开始时刻（游戏 tick）")
                .translation("config.promaid.dialogue.autoDayStart")
                .defineInRange("autoDayStart", 1000, 0, 23000);
        DIALOGUE_AUTO_DAY_END = BUILDER.comment("自主决策工作结束时刻（游戏 tick）")
                .translation("config.promaid.dialogue.autoDayEnd")
                .defineInRange("autoDayEnd", 13000, 0, 24000);
        // 早期内部：主动对话 7 阶段状态机（对齐 maidsoulcore ProactiveStage）
        DIALOGUE_PROACTIVE_MAX_REPLIES = BUILDER.comment("每轮主动会话最多发言次数（7 阶段不会一次性全喷——主人一次互动周期内最多主动发 N 次，之后进入空闲）")
                .translation("config.promaid.dialogue.maxReplies")
                .defineInRange("maxReplies", 4, 1, 7);
        DIALOGUE_PROACTIVE_IDLE_MIN = BUILDER.comment("主动对话空闲重启（分钟，一轮跑完/被打断后主人 N 分钟没互动才重启新周期）")
                .translation("config.promaid.dialogue.proactiveIdleMin")
                .defineInRange("proactiveIdleMin", 60, 5, 600);
        DIALOGUE_REPLY_FEEDBACK = BUILDER.comment("回复反馈学习（主人说'别说了/好烦'→ 记 error_mark 停止该话题；说'谢谢/说得对'→ 记忆强化；真沉默计时也靠它）")
                .translation("config.promaid.dialogue.replyFeedback").define("replyFeedback", true);
        DIALOGUE_TOPIC_BACKOFF_MIN = BUILDER.comment("话题冷却（分钟，被主人否定的主动话题 N 分钟内不再提起）")
                .translation("config.promaid.dialogue.topicBackoffMin")
                .defineInRange("topicBackoffMin", 60, 5, 600);
        // 早期内部：对话输出语言强制——原版机制按 Minecraft 客户端语言要求 LLM 输出
        //（每次对话写入女仆 ChatLanguage，"突然变日语"= 客户端语言/女仆设置是日语）。
        // 留空 / auto = 跟随玩家客户端语言（默认）；填 zh_cn/en_us 等才强制该语言
        DIALOGUE_OUTPUT_LANGUAGE = BUILDER.comment("对话输出语言（默认 auto = 跟随玩家客户端语言；填 zh_cn/en_us/ja_jp 等才强制对应语言）")
                .translation("config.promaid.dialogue.outputLanguage").define("outputLanguage", "auto");
        // 【R1179】自定义对话：称呼（默认「主人」）——显示层把「主人」/「Master」换成它
        DIALOGUE_ADDRESS = BUILDER.comment("女仆对玩家的称呼（默认「主人」）：本模组所有系统文本里的「主人」会换成它（中英文都生效）。深度逐条重写在配置面板「AI 与对话 → 自定义对话」里。")
                .translation("config.promaid.dialogue.address").define("address", "主人");
        // 早期内部b：输出语言二次检测——LLM 回复落地时检查文字是否为设定语言，
        // 不符（日文/英文混入）则丢弃并提示（日志搜 "lang check" 看原文）
        DIALOGUE_LANG_CHECK = BUILDER.comment("对话输出语言检测（LLM 回复非设定语言时【内嵌翻译】成目标语言再显示）")
                .translation("config.promaid.dialogue.langCheck").define("langCheck", true);
        // 早期内部八百五十九：对话提示词追加「坐姿工作」段——随 DIY 关
        DIALOGUE_PROMPT_SITTING_WORK = BUILDER.comment("对话提示词·坐姿工作说明（默认开）：给 LLM 的系统提示词追加一段说明——她坐着干活时别说「要先站起来」。关闭 = 不加这段")
                .translation("config.promaid.dialogue.promptSittingWork").define("promptSittingWork", true);
        BUILDER.pop();

        // ---- 战斗与自保 ----
        BUILDER.comment("战斗与自保设置").translation("config.promaid.combat").push("combat");
        COMBAT_SELF_PRESERVE = BUILDER.comment("环境自保（岩浆/着火/溺水/窒息/伤害方块）：遇到这些环境危险时插保命动作；细项见下方「环境·」。关闭 = 环境危险不再触发自保，低血自保仍按自己的开关工作。")
                .translation("config.promaid.combat.selfPreserve").define("selfPreserve", true);
        COMBAT_SELF_PRESERVE_ENV_LAVA = BUILDER.comment("环境·岩浆逃生：泡进岩浆时依次尝试走出/垫高/放水/末影珍珠/抗火；关闭 = 岩浆不再触发这套逃生（飞行中的「烫伤脱困」仍按自己的开关工作）。")
                .translation("config.promaid.combat.selfPreserveEnvLava").define("selfPreserveEnvLava", true);
        COMBAT_SELF_PRESERVE_ENV_FIRE_RESCUE = BUILDER.comment("环境·着火自救（默认开）：着火时用灭火器、水桶浇水或末影珍珠脱离；这些是瞬时动作，不改变她正在做的事。关闭 = 着火只保留抗火/火焰保护饰品的被动免疫。")
                .translation("config.promaid.combat.selfPreserveEnvFireRescue").define("selfPreserveEnvFireRescue", true);
        COMBAT_SELF_PRESERVE_ENV_FIRE_PANIC = BUILDER.comment("环境·火焰惊慌（默认关）：着火时进入自保会话，停下工作、跑向水源或主人。关闭 = 女仆行为不变，只执行上面的瞬时着火自救。")
                .translation("config.promaid.combat.selfPreserveEnvFirePanic").define("selfPreserveEnvFirePanic", false);
        COMBAT_SELF_PRESERVE_ENV_DROWN = BUILDER.comment("环境·溺水自救：氧气不足时上浮、找空气格、喝水肺；关闭 = 不再主动上浮（溺水保护饰品仍有效）。")
                .translation("config.promaid.combat.selfPreserveEnvDrown").define("selfPreserveEnvDrown", true);
        COMBAT_SELF_PRESERVE_ENV_SUFFOCATE = BUILDER.comment("环境·窒息脱困：头卡进方块时找最近空气格并挪过去；关闭 = 不再主动找空气（硬性防卡墙位移仍保留）。")
                .translation("config.promaid.combat.selfPreserveEnvSuffocate").define("selfPreserveEnvSuffocate", true);
        COMBAT_SUFFOCATE_HITS = BUILDER.comment("环境·窒息次数门槛（默认 4，范围 1~20）：最近 5 秒内真的吃到几次 in_wall 窒息伤害就触发窒息自保（播报 + 传送到附近安全格）；按次数不按伤害点数，1 = 第一次窒息就触发。")
                .translation("config.promaid.combat.suffocateHits")
                .defineInRange("suffocateHits", 4, 1, 20);
        COMBAT_SELF_PRESERVE_ENV_DAMAGE_CELL = BUILDER.comment("环境·伤害方块脱离：站在营火/岩浆块等伤害方块上时走开或短距传送；关闭 = 不再主动离开（伤害照常结算）。")
                .translation("config.promaid.combat.selfPreserveEnvDamageCell").define("selfPreserveEnvDamageCell", true);
        COMBAT_SELF_PRESERVE_LOW_HP = BUILDER.comment("低血自保（默认开）：血量低于「触发血量」时插保命动作；细项见下方「低血·」。关闭 = 低血不主动自保，环境自保仍按自己的开关工作。")
                .translation("config.promaid.combat.selfPreserveLowHp").define("selfPreserveLowHp", true);
        COMBAT_SELF_PRESERVE_LOW_HP_HEAL = BUILDER.comment("低血·喝药/进食（默认开）：治疗药水、再生/增益药水、金苹果、食物回血；关闭 = 低血时不主动使用回血物品。")
                .translation("config.promaid.combat.selfPreserveLowHpHeal").define("selfPreserveLowHpHeal", true);
        COMBAT_SELF_PRESERVE_LOW_HP_PILLAR = BUILDER.comment("低血·垫高（默认关）：被近身或远程打断时垫方块到安全高度；关闭 = 低血时不搭高，仍可走位/传送。")
                .translation("config.promaid.combat.selfPreserveLowHpPillar").define("selfPreserveLowHpPillar", false);
        COMBAT_SELF_PRESERVE_LOW_HP_FLEE = BUILDER.comment("低血·逃跑/周旋（默认关）：走位拉开身位、卡住时垫台阶翻越，并保留贴脸反击；关闭 = 低血时不主动走位，站定战斗。")
                .translation("config.promaid.combat.selfPreserveLowHpFlee").define("selfPreserveLowHpFlee", false);
        COMBAT_SELF_PRESERVE_LOW_HP_TELEPORT = BUILDER.comment("低血·传送（默认关）：末影珍珠逃生、危急传送、解除自保后的归位传送；关闭 = 低血时不用珍珠/不自动传回主人。")
                .translation("config.promaid.combat.selfPreserveLowHpTeleport").define("selfPreserveLowHpTeleport", false);
        COMBAT_ENTER_RATIO = BUILDER.comment("自保触发血量（0-1）")
                .translation("config.promaid.combat.enterRatio").defineInRange("enterRatio", 0.3, 0.05, 1.0);
        // 早期内部：默认 0.60→0.70——血量恢复到 70% 及以上无条件解除自保
        // 早期内部三百六十二：另加"威胁消失 + 血 ≥ safeReturnRatio（0.45）即解除"，
        // 治旧版 30%~70% 灰区里 tag 不清、女仆脱险后仍被各系统让位的干耗
        COMBAT_EXIT_RATIO = BUILDER.comment("自保绝对解除血量（0-1，默认 0.7：血量到此无条件解除自保；另一解除线 = 威胁消失且血量恢复到安全回归血量 safeReturnRatio）")
                .translation("config.promaid.combat.exitRatio").defineInRange("exitRatio", 0.7, 0.1, 1.0);
        COMBAT_THREAT_DISTANCE = BUILDER.comment("威胁感知距离")
                .translation("config.promaid.combat.threatDistance").defineInRange("threatDistance", 12, 4, 32);
        COMBAT_WATER_CLUTCH = BUILDER.comment("落地水（有水桶+坠落自动放水缓冲）")
                .translation("config.promaid.combat.waterClutch").define("waterClutch", true);
        COMBAT_WATER_FALL_DISTANCE = BUILDER.comment("落地水触发高度（格，默认 4）：坠落超过此值才放水——它是最小高度闸（防小跳/走路误放）；真正的放水时机是即将落地那一瞬（与重锤/空袭同款落点帧）")
                .translation("config.promaid.combat.waterFallDistance").defineInRange("waterFallDistance", 4.0, 2.0, 20.0);
        // 早期内部：水桶垫水——岩浆逃生时放水灭火（1 秒后收回）
        COMBAT_WATER_BUCKET_LAVA = BUILDER.comment("岩浆逃生放水（垫高后周围无水源且包里有水桶 → 在自己垫的方块上放水灭火，1 秒后收回；岩浆源可能变黑曜石）")
                .translation("config.promaid.combat.waterBucketLava").define("waterBucketLava", true);
        COMBAT_MASTER_DEATH_TELEPORT = BUILDER.comment("主人死亡强制传送（无视战斗/距离）")
                .translation("config.promaid.combat.masterDeathTeleport").define("masterDeathTeleport", true);
        COMBAT_PEARL_COOLDOWN = BUILDER.comment("末影珍珠逃生冷却（tick，20=1 秒；默认 100=5 秒）")
                .translation("config.promaid.combat.pearlCooldown")
                .defineInRange("pearlCooldown", 100, 20, 1200);
        COMBAT_PEARL_RATIO = BUILDER.comment("末影珍珠逃生触发血量（0-1，低于此值且威胁贴身才扔）")
                .translation("config.promaid.combat.pearlRatio")
                .defineInRange("pearlRatio", 0.3, 0.05, 0.5);
        COMBAT_PEARL_DIST = BUILDER.comment("末影珍珠逃生威胁距离（威胁小于此格数才扔珍珠）")
                .translation("config.promaid.combat.pearlDist")
                .defineInRange("pearlDist", 8.0, 2.0, 16.0);
        // 早期内部三百六十四：默认 0.45→0.70（反馈："低血量和解除线差距太小，改回
        // 70%"——残血自保要真回血才归位）；塔顶没回血资源被围困另有 10 秒接回兜底
        COMBAT_SAFE_RETURN_RATIO = BUILDER.comment("安全回归血量（0-1，默认 0.7：血量恢复到此线即解除自保回归工作/战斗——威胁还在也解除，战斗交还战术；触发血量 0.3 与本线之间为滞回防抖带）")
                .translation("config.promaid.combat.safeReturnRatio")
                .defineInRange("safeReturnRatio", 0.7, 0.2, 0.9);
        COMBAT_CLOSE_DISTANCE = BUILDER.comment("贴身距离（格，低于此值判定被近身）")
                .translation("config.promaid.combat.closeDistance")
                .defineInRange("closeDistance", 4.0, 2.0, 8.0);
    // 早期内部：原"近战搭高上限（默认10）/远程搭高上限（默认30）"合并为唯一
    // 控制项"至多向上搭多少个方块"，默认 30，不再按敌人近战/远程划分
    COMBAT_PILLAR_MAX = BUILDER.comment("至多向上搭多少个方块（格）")
            .translation("config.promaid.combat.pillarMax")
            .defineInRange("pillarMax", 30, 5, 64);
    // 早期内部：搭高安全高度（补完目标）——默认 5：搭高惯性/补完垫到 5 格后跳下，
    // fallDistance 到落地水阈值（默认 3.0）时离地还有约 2 格放水窗口，稳定触发落地水
    //（水减速怪物的小配合；旧写死 4 太临界，触发时已贴近地面放水来不及）
    COMBAT_PILLAR_SAFE_HEIGHT = BUILDER.comment("搭高安全高度（格，默认 5）：搭高惯性/补完垫到的高度——调高可配合落地水触发高度（跳下稳定触发落地水减速怪物），调低则更快下柱")
            .translation("config.promaid.combat.pillarSafeHeight")
            .defineInRange("pillarSafeHeight", 5, 2, 12);
    // 早期内部八百二十：搭高目标 = 敌人 Y + 本值（默认 30）——对策监守者/远程 Boss。
    // 旧口径只垫到"自身基点 + pillarSafeHeight（5 格）"，面对远程毫无还手之力还会被打到；
    // 现在爬到她比敌人高 30 格（大多数远程 Boss 的射程/视线够不着，且远超其索敌高度）。
    // 上限仍由 pillarMax（默认 30，可调 5~64）封顶；无威胁时回落到 pillarSafeHeight 兜底。
    COMBAT_PILLAR_ABOVE_ENEMY = BUILDER.comment("搭高时高于敌方的格数（默认 30）：爬到她比敌人高这么多格——对策监守者/远程 Boss 的核心参数；上限受「至多向上搭多少个方块」封顶，无威胁时回落到「搭高安全高度」")
            .translation("config.promaid.combat.pillarAboveEnemy")
            .defineInRange("pillarAboveEnemy", 30, 2, 64);
    COMBAT_HEAL_COOLDOWN = BUILDER.comment("治疗食物冷却（tick）")
                .translation("config.promaid.combat.healCooldown")
                .defineInRange("healCooldown", 40, 10, 200);
        COMBAT_THREAT_SCAN = BUILDER.comment("威胁扫描间隔（tick）")
                .translation("config.promaid.combat.threatScan")
                .defineInRange("threatScan", 5, 1, 40);
        // 早期内部三百六十三：逃跑删除——本项现供自保小幅走位（拉开身位）使用
        // 早期内部八百二十八：默认 1.4 → 1.0（，
        // 要求本 mod 不再给女仆额外速度加成）。1.0 = 不额外加速（走位仍按基础速度进行，
        // 只是不再乘 1.4）；想要原来的"更快拉开身位"手感，可在面板把它调回 1.4。
        COMBAT_FLEE_SPEED = BUILDER.comment("走位速度倍率（自保小幅走位拉开身位的移动加成，1.0=正常、不额外加速）")
                .translation("config.promaid.combat.fleeSpeed")
                .defineInRange("fleeSpeed", 1.0, 0.8, 3.0);
        // 早期内部一百五十三：女仆框架 火焰保护饰品识别
        COMBAT_FIRE_PROTECT_BAUBLE = BUILDER.comment("火焰保护饰品识别（默认开）：女仆饰品栏佩戴 TLM 火焰保护饰品（火焰伤害免疫+受伤时给 15 秒抗火并喷灭火剂）时，着火/泡岩浆不再惊慌灭火/找水/往主人身边跑——饰品自己会处理；关闭 = 着火照常走灭火链路")
                .translation("config.promaid.combat.fireProtectBauble").define("fireProtectBauble", true);
        // 早期内部一百五十四：女仆框架 溺水保护饰品识别
        COMBAT_DROWN_PROTECT_BAUBLE = BUILDER.comment("溺水保护饰品识别（默认开）：女仆饰品栏佩戴 TLM 溺水保护饰品（溺水伤害免疫+空气自动补满）时，泡水不再喊\"溺水\"上浮找空气/喝水肺——饰品每 tick 自己补空气；关闭 = 照常上浮")
                .translation("config.promaid.combat.drownProtectBauble").define("drownProtectBauble", true);
        // 早期内部一百五十五；早期内部三百六十三：自保逃跑删除，本项现只管
        // 女仆框架 原生惊慌（PanicGatingMixin）与"情况不妙"播报
        COMBAT_FLEE_WITH_SAVE_ITEM = BUILDER.comment("保命物品下允许惊慌（默认关）：女仆携带保命物品（TLM 绀珠之药=ExtraLifeBauble 死亡复活 / 不死图腾）时是否还惊慌逃窜/喊\"情况不妙\"——默认关 = 不惊慌不喊话（她死不了，继续战斗/垫高/治疗）；开 = 照常。注：自保自身的走位/搭高不受此开关影响")
                .translation("config.promaid.combat.fleeWithSaveItem").define("fleeWithSaveItem", false);
        // 早期内部四百零二：低血量自动回魂符（参考 maid_survival-1.9.5 MaidSoulSpellGuard）
        // 早期内部四百零三：触发口径收紧——仅致死伤害且无保命物品时收符（低血量不触发，
        // 否则自保的喝药/搭高/珍珠全成小丑；有绀珠之药/不死图腾让保命物品生效）
        SOUL_SPELL_ENABLE = BUILDER.comment("致死伤害自动回魂符（默认开）：女仆【死亡瞬间】自动收进主人背包里的空魂符（TLM 魂符）——免去神龛复活；与致死伤害保护相互独立，是绕过伤害事件的路（直接改血/处决技/kill 等）把她真打死了的兜底；主人需同维度且在半径内、背包有空魂符；成功收符后进入冷却，期间不再触发；魂符右键释放时冷却写回女仆，防收放循环")
                .translation("config.promaid.combat.soulSpellEnable").define("soulSpellEnable", true);
        SOUL_SPELL_LETHAL_GUARD = BUILDER.comment("致死伤害保护（默认开）：女仆受到一击必杀的伤害且没有保命物品（绀珠之药/不死图腾）时【立即取消伤害并收魂符】——比死亡快一步；与致死伤害自动回魂符相互独立：关掉它只走死亡链路，两个都开时伤害通常先被它挡下")
                .translation("config.promaid.combat.soulSpellLethalGuard").define("soulSpellLethalGuard", true);
        SOUL_SPELL_OWNER_RADIUS = BUILDER.comment("主人收符半径（格，默认 24）：女仆与主人距离超过此值不自动收符（太远收不了，魂符在主人背包）")
                .translation("config.promaid.combat.soulSpellOwnerRadius")
                .defineInRange("soulSpellOwnerRadius", 24.0, 1.0, 256.0);
        SOUL_SPELL_COOLDOWN_SECONDS = BUILDER.comment("收符冷却（秒，默认 60）：收符后冷却期内不再触发（防\"放出即死→又收又放\"抖振）——冷却从【释放时刻】重新起算")
                .translation("config.promaid.combat.soulSpellCooldownSeconds")
                .defineInRange("soulSpellCooldownSeconds", 60, 0, 86400);
        // 早期内部四百一十六：女仆自动复活（反馈："女仆死亡后 60 秒那个墓碑就会自己消失掉，
        // 然后在主人的出生点复活，也是 60 秒的 CD"）
        AUTO_RESURRECT_ENABLE = BUILDER.comment("女仆自动复活（默认开）：女仆死亡后墓碑在延迟时间到期时自动消失，女仆在主人重生点（床/重生锚）按比例复活——不再需要手动去墓碑处取回；**重生点不可用**（床被拆/重生锚没电/维度不允许/从没设过）时直接在**主人所在位置**复活（强制生效、不看地形，主人在高空/岩浆边也照落）；关掉恢复 TLM 原版死亡流程")
                .translation("config.promaid.combat.autoResurrectEnable").define("autoResurrectEnable", true);
        AUTO_RESURRECT_DELAY_SECONDS = BUILDER.comment("复活延迟（秒，默认 60）：死亡后墓碑存在这么久才自动消失并复活女仆（也是墓碑存在的时长）")
                .translation("config.promaid.combat.autoResurrectDelaySeconds")
                .defineInRange("autoResurrectDelaySeconds", 60, 1, 86400);
        AUTO_RESURRECT_HEALTH_RATIO = BUILDER.comment("复活血量比（默认 1.0 = 满血）：复活时女仆恢复的血量比例（0.35 = 35%）")
                .translation("config.promaid.combat.autoResurrectHealthRatio")
                .defineInRange("autoResurrectHealthRatio", 1.0, 0.05, 1.0);
        // 早期内部四百二十六：复活时机（照驯养革新宠物床：0=延迟秒；1=次日黎明 dayTime≈1）
        AUTO_RESURRECT_TIMING = BUILDER.comment("复活时机（0 = 延迟秒后复活，用上面的「复活延迟（秒）」；1 = 次日黎明复活，照驯养革新宠物床 dayTime 到 1 才复活）：两种都保留——右键墓碑可随时立即复活，不受本项影响")
                .translation("config.promaid.combat.autoResurrectTiming")
                .defineInRange("autoResurrectTiming", 0, 0, 1);
        COMBAT_STUCK_WINDOW = BUILDER.comment("卡住判定窗口（tick）")
                .translation("config.promaid.combat.stuckWindow")
                .defineInRange("stuckWindow", 20, 5, 100);
        COMBAT_STUCK_THRESHOLD = BUILDER.comment("卡住位移阈值（格）")
                .translation("config.promaid.combat.stuckThreshold")
                .defineInRange("stuckThreshold", 0.3, 0.05, 1.0);
        COMBAT_THREAT_GONE_EXIT = BUILDER.comment("威胁消失退出时长（tick，400=20 秒：威胁消失后观察 20 秒确认安全才结束自保/传回主人身边）")
                .translation("config.promaid.combat.threatGoneExit")
                .defineInRange("threatGoneExit", 400, 40, 1200);
        // 早期内部三百六十二：语义重定义——本项 = 【成功】传送后的冷却（默认 600=30 秒，
        // 一场遭遇战最多被接走一次，根治"传回→跑回去→再传"连传循环）；
        // 传送失败（主人身边有怪/无落点）的重试间隔固定 5 秒，不随本项
        COMBAT_TELEPORT_COOLDOWN = BUILDER.comment("传送回家成功冷却（tick，默认 600 = 30 秒：成功传送后此冷却内不再传，一场遭遇战最多被接走一次；传送失败 5 秒后即重试，不随本项）")
                .translation("config.promaid.combat.teleportCooldown")
                .defineInRange("teleportCooldown", 600, 100, 6000);
        // 早期内部：只判主人身边；早期内部：默认 5 格（防远程怪；传回主人身边后
        // 主人可直接拿魂符收起来绝对安全，判定不需要太大）
        COMBAT_TELEPORT_SAFE_RADIUS = BUILDER.comment("传送安全判定半径（格，主人身边此半径内无可见怪物才传送回主人，默认 5）")
                .translation("config.promaid.combat.teleportSafeRadius")
                .defineInRange("teleportSafeRadius", 5.0, 2.0, 8.0);
        COMBAT_POTION_COOLDOWN = BUILDER.comment("药水尝试间隔（tick）")
                .translation("config.promaid.combat.potionCooldown")
                .defineInRange("potionCooldown", 40, 10, 200);
        COMBAT_ALERT_COOLDOWN = BUILDER.comment("头顶警示粒子间隔（tick）")
                .translation("config.promaid.combat.alertCooldown")
                .defineInRange("alertCooldown", 60, 10, 300);
        COMBAT_ANNOUNCE_COOLDOWN = BUILDER.comment("策略播报间隔（tick，防刷屏）")
                .translation("config.promaid.combat.announceCooldown")
                .defineInRange("announceCooldown", 200, 40, 600);
        COMBAT_WATER_HOLD = BUILDER.comment("落地水保持时长（tick）")
                .translation("config.promaid.combat.waterHold")
                .defineInRange("waterHold", 5, 5, 100);
        COMBAT_WATER_LANDING_SCAN = BUILDER.comment("落地水下探格数（提前放水检测：越大越早放，水先铺开再接人；代码上限 7）")
                .translation("config.promaid.combat.waterLandingScan")
                .defineInRange("waterLandingScan", 6, 2, 16);
        // 早期内部：落地雪——细雪桶版落地水（下界水会蒸发细雪不会；细雪接触 7 秒才开始
        // 冻伤，保持时长上限 100 tick 远低于冻伤线 140 tick）
        COMBAT_SNOW_CLUTCH = BUILDER.comment("落地雪（细雪桶版落地水，默认开）：高空坠落时在【落点平面】铺 1×1 细雪垫接住她并收回（桶不消耗）——细雪不流动、落点必须正好是雪：1×1 无容错，能否接住全靠坠落途中逐 tick 跟着落点补垫（落点预测偏一格即空摔，追求稳请用水桶）；绝不在高处拦她减速（出雪后剩下的路照样摔）；下界也能用（水会瞬间蒸发、细雪不会）；触发高度/保持时长/下探格数各自独立可调（见下方三项），两者都有桶时优先用水")
                .translation("config.promaid.combat.snowClutch").define("snowClutch", true);
        // 早期内部：落地雪独立数值（旧版借用水的三项；默认与落地水一致，保持旧行为）
        COMBAT_SNOW_FALL_DISTANCE = BUILDER.comment("落地雪触发高度（格，默认 4）：累计坠落超过此值才铺雪垫——它是最小高度闸（防小跳/走路误放）；真正的铺雪时机是即将落地那一瞬（与重锤/空袭同款落点帧）")
                .translation("config.promaid.combat.snowFallDistance").defineInRange("snowFallDistance", 4.0, 2.0, 20.0);
        COMBAT_SNOW_HOLD = BUILDER.comment("落地雪保持时长（tick，默认 5）：铺出的细雪保留多久后收回（上限 100 tick = 5 秒 < 细雪冻伤线 140 tick——安全）")
                .translation("config.promaid.combat.snowHold")
                .defineInRange("snowHold", 5, 5, 100);
        COMBAT_SNOW_LANDING_SCAN = BUILDER.comment("落地雪下探格数（默认 2）：提前向下探测几格判断要不要铺雪垫（防高空误放）")
                .translation("config.promaid.combat.snowLandingScan")
                .defineInRange("snowLandingScan", 6, 2, 16);
        // 早期内部：单兵作战战术（早期内部 战斗协同已删除——协同不如单兵 PVP 操作感）
        COMBAT_TACTICS = BUILDER.comment("单兵作战战术（绕圈走位/打退拉扯/距离控制/时机举盾——PVP 式战斗）")
                .translation("config.promaid.combat.tactics").define("tactics", true);
        COMBAT_TACTICS_MELEE = BUILDER.comment("近战战术（贴脸绕圈、打一刀退一步、跳劈接近）")
                .translation("config.promaid.combat.tacticsMelee").define("tacticsMelee", true);
        COMBAT_TACTICS_RANGED = BUILDER.comment("远程战术（保持理想射程、横移绕圈风筝）")
                .translation("config.promaid.combat.tacticsRanged").define("tacticsRanged", true);
        // 早期内部四百零一：高地狙击已整体移除（定夺）——配置项一并删除
        COMBAT_TACTICS_SHIELD = BUILDER.comment("时机举盾（攻击冷却间隙举盾格挡、攻防交替；替代原版一直举盾）")
                .translation("config.promaid.combat.tacticsShield").define("tacticsShield", true);
        COMBAT_TACTICS_ORBIT_RADIUS = BUILDER.comment("绕圈半径（格）：近战贴脸绕圈 / 远程横移的圆周半径")
                .translation("config.promaid.combat.tacticsOrbitRadius")
                .defineInRange("tacticsOrbitRadius", 2.2, 1.2, 4.0);
        COMBAT_TACTICS_KITE_RANGE = BUILDER.comment("远程理想射程倍率（0.6 = 保持在最大射程 60% 的距离放风筝）")
                .translation("config.promaid.combat.tacticsKiteRange")
                .defineInRange("tacticsKiteRange", 0.6, 0.3, 0.9);
        COMBAT_KITE_MIN_DIST = BUILDER.comment("远程风筝·最小距离（格，默认 7）：任何远程武器都至少保持这么远——三叉戟/弩的射程小，按倍率算出来只有 4.8~6 格，等于贴脸放风筝")
                .translation("config.promaid.combat.kiteMinDist")
                .defineInRange("kiteMinDist", 7.0, 3.0, 32.0);
        COMBAT_KITE_SPEED = BUILDER.comment("远程风筝·后退速度（倍率，默认 1.35）：只作用于「太近 → 后退」这一段，追兵与女仆同速时 1.0 会原地踏步")
                .translation("config.promaid.combat.kiteSpeed")
                .defineInRange("kiteSpeed", 1.35, 1.0, 3.0);
        COMBAT_KITE_STALL_TICKS = BUILDER.comment("远程风筝·卡住兜底（tick，默认 10）：后退落点路径已结束却还没挪开，超过这么久就直接连线移动")
                .translation("config.promaid.combat.kiteStallTicks")
                .defineInRange("kiteStallTicks", 10, 1, 80);
        COMBAT_KITE_STANDOFF_MARGIN = BUILDER.comment("远程风筝·身位余量（格，默认 3）：拉开后多守住的这段距离——后退落点与绕圈半径都按「理想射程 + 本值」算，避免刚拉开又走回去")
                .translation("config.promaid.combat.kiteStandoffMargin")
                .defineInRange("kiteStandoffMargin", 3.0, 0.0, 12.0);
        COMBAT_KITE_STANDOFF_TICKS = BUILDER.comment("远程风筝·身位保持（tick，默认 60 = 3 秒）：每次后退重新计满，期间按拉开后的半径绕圈")
                .translation("config.promaid.combat.kiteStandoffTicks")
                .defineInRange("kiteStandoffTicks", 60, 0, 400);
        COMBAT_KITE_COMMIT_TICKS = BUILDER.comment("远程风筝·方向承诺（tick，默认 12 ≈ 0.6 秒）：后退落点保持这么久再重算，避免每 tick 换点导致路径进度清零")
                .translation("config.promaid.combat.kiteCommitTicks")
                .defineInRange("kiteCommitTicks", 12, 1, 100);
        COMBAT_PUSH_AWAY_ENABLE = BUILDER.comment("远程自弹（禁止火把式，默认开）：敌人进圈时把女仆自己朝背离方向弹开——远程战术与远程空袭共用；只弹自己，不弹敌人")
                .translation("config.promaid.combat.pushAwayEnable").define("pushAwayEnable", true);
        COMBAT_PUSH_AWAY_RADIUS = BUILDER.comment("远程自弹触发半径（格，默认 8，3~16）：敌人进到这个距离内才弹")
                .translation("config.promaid.combat.pushAwayRadius").defineInRange("pushAwayRadius", 8, 3, 16);
        COMBAT_PUSH_AWAY_COOLDOWN = BUILDER.comment("远程自弹冷却（tick，默认 40 = 2 秒）：两次弹开之间的最短间隔")
                .translation("config.promaid.combat.pushAwayCooldown").defineInRange("pushAwayCooldown", 40, 20, 200);
        COMBAT_PUSH_AWAY_STRENGTH = BUILDER.comment("远程自弹水平速度（默认 0.8，0.2~2.0）：弹开瞬间给她的水平速度")
                .translation("config.promaid.combat.pushAwayStrength").defineInRange("pushAwayStrength", 0.8, 0.2, 2.0);
        COMBAT_PUSH_AWAY_UP = BUILDER.comment("远程自弹抬升速度（默认 0.35，0~1.0）：弹开时同时抬一点高度，脱离近战竖直包线")
                .translation("config.promaid.combat.pushAwayUp").defineInRange("pushAwayUp", 0.35, 0.0, 1.0);
        // 早期内部：近战贴脸后退——反馈："战斗状态且非自保状态下,即使是近战武器也应该
        // 尝试与敌人稍微拉开距离,而不是贴身搏斗……周围两格内有敌人时会自己往后退远离"
        COMBAT_TACTICS_MELEE_KITE = BUILDER.comment("近战贴脸后退（敌人贴进 2 格内主动后退拉开距离，女仆手长 3 格仍能挥砍）")
                .translation("config.promaid.combat.tacticsMeleeKite").define("tacticsMeleeKite", true);
        // 早期内部（1.21.1 专属）：重锤猛击——参考 vanilla_mob_remake 的 ZombieMaceAttackGoal
        COMBAT_MACE_SMASH = BUILDER.comment("重锤猛击（1.21.1 专属，默认开）：女仆主手持有重锤【且背包有风弹】时，贴近目标后朝其起跳、在下落中猛砸（参考僵尸用重锤——落得越高伤害越高，最高 +22 以上）；贴地命中后清零坠落距离（不会摔伤，也不会触发落地水）。关闭 = 重锤只当普通近战武器平砍")
                .translation("config.promaid.combat.maceSmash").define("maceSmash", true);
        COMBAT_MACE_WIND_CHARGE = BUILDER.comment("重锤·必须消耗风弹（默认开）：只有同时持有重锤与风弹、并消耗 1 枚风弹时才起跳猛击（起跳初速 1.7）；没有风弹就按原版正常持锤平砍、不起飞。关闭本项 = 不消耗风弹也能自由起跳（不推荐）")
                .translation("config.promaid.combat.maceWindCharge").define("maceWindCharge", true);
        COMBAT_MACE_COOLDOWN = BUILDER.comment("重锤猛击冷却（tick，默认 20 = 1 秒，从落地开始算）：两次猛击之间的最短间隔")
                .translation("config.promaid.combat.maceCooldown").defineInRange("maceCooldown", 20, 5, 400);
        COMBAT_MACE_TRIGGER_RANGE = BUILDER.comment("重锤猛击触发距离（格，默认 7 = 她的手长，范围 1~7，只会更近）：敌人进入她的攻击距离内就用风弹起跳砸落，空中会朝目标补位移尽量落在它头上；想只在贴脸时起跳就调小。")
                .translation("config.promaid.combat.maceTriggerRange").defineInRange("maceTriggerRange", 7, 1, 7);
        // 早期内部（1.21.1 专属）：飞行作战（鞘翅 + 重锤 + 烟花三件齐备才激活）
        // 早期内部八百五十四：改名为「空袭·总开关」并挪到面板「空袭数值」页第一条（原来叫
        // 「飞行作战」、藏在「主动参战」页；DIY 玩家按"空袭"找不到它，而扫帚页第一条就是总开关）
        COMBAT_FLIGHT_MODE = BUILDER.comment("空袭·总开关（飞行作战 1.21.1 专属，默认开）：新的作战模式（图标=鞘翅），女仆身上【鞘翅 + 重锤 + 烟花火箭】三件齐备时激活——进入后自己在胸甲穿鞘翅、主手换重锤（烟花不必拿在手上，副手留给你放盾牌/食物），照搬 JerotesWarehouse「类玩家单位穿鞘翅用长矛」那一套：目标升空/自身坠落时张开鞘翅滑翔、用烟花火箭推进接近，到目标上方后收翅俯冲用重锤猛砸（重锤下落加成要求不在滑翔状态，所以必须先收翅），落地后仍有烟花则继续起飞。三件缺任意一件 = 模式不激活，行为表现与普通攻击模式一致（地面近战）。本模式【不响应自主切换】。关闭 = 近战空袭与远程空袭两个任务完全不工作；DIY 模式会关掉它，想只把空袭开回来就打开这一条")
                .translation("config.promaid.combat.flightMode").define("flightMode", true);
        // 早期内部四百六十九：飞行作战免疫"鞘翅撞击伤害"（用户指定"开个后门"，默认开）
        COMBAT_FLIGHT_NO_WALL_DAMAGE = BUILDER.comment("飞行作战免疫鞘翅撞击伤害（默认开）：女仆在飞行作战滑翔中撞到方块不再受到 fly_into_wall 伤害——高速滑翔撞墙在飞行链路里很容易发生，一撞就掉血会打断连招；关闭则恢复原版撞击伤害")
                .translation("config.promaid.combat.flightNoWallDamage").define("flightNoWallDamage", true);
        // 早期内部四百九十四：空袭免疫摔落伤害
        // 早期内部五百二十六：**默认关 → 默认开**（用户实测后回头要求"飞行的摔落免疫还是默认开吧"）。
        // 理由：空袭链路本身是"高空盘旋 + 收翅俯冲"，落地缓冲（水/雪）只是兜底，
        // 而兜底失败（背包没桶 / 落点被占 / 被打断 / 水里滑翔分支被顶掉）代价是十几点伤害甚至摔死，
        // 她只有 20 血——那属于"机制没接住"，不该由玩家承担。想按原版吃摔伤随时可关。
        COMBAT_FLIGHT_NO_FALL_DAMAGE = BUILDER.comment("空袭免疫摔落伤害（默认开）：开启后两种空袭模式（近战空袭/远程空袭）下的女仆完全不受摔落伤害——空袭常态是高空盘旋与收翅俯冲，落地水/雪万一没接住（背包没桶、落点被占、被打断）就是十几点伤害甚至摔死；开启本项即彻底免摔。关闭 = 恢复按落地水/雪（与重锤同款特殊落地缓冲）保护")
                .translation("config.promaid.combat.flightNoFallDamage").define("flightNoFallDamage", true);
        // 早期内部六百九十六：飞行时也把危险方块当"不可靠近"（
        // MaidFlightHazardGuard 的类注释）。危险表与判据与地面那套**同一份**（misc.dangerBlocks
        // + DangerBlocks.cellDangerous），本项只是"飞行这一侧要不要看它"的开关。
        COMBAT_FLIGHT_DANGER_AVOID = BUILDER.comment("飞行危险环境避让（默认开）：扫帚模式 / 空袭 / 飞行跟随的**飞行途中**，把危险方块表（misc.dangerBlocks：岩浆/火/岩浆块/仙人掌等）视为不可靠近——① 掠过的航段会穿进危险格时自动侧向绕开（绕不开就抬升爬过去），② 滑翔下沉到危险格上方时把竖直速度抬平、不往格里沉。**攻击动作不受影响**（空袭的收翅俯冲/俯冲推助推照旧朝目标冲）。关闭 = 飞行完全不看危险方块")
                .translation("config.promaid.combat.flightDangerAvoid").define("flightDangerAvoid", true);
        // 早期内部七百一十一【烫伤脱困】：她**真的**被烫到（泡岩浆/着火）就立刻传送出去。
        // 与上面那条「飞行危险环境避让」是两层——那条预测式（还没进去就绕开），这条是
        // 已经在里面了就出来。为什么飞行一侧原先一条逃生都没有：地面的危险方块处理把
        // "乘客"整类豁免（扫帚模式的女仆永远是乘客）。详见 MaidHeatEscape 的类注释。
        COMBAT_HEAT_ESCAPE = BUILDER.comment("烫伤脱困（默认开）：扫帚模式 / 空袭 / 飞行跟随途中，女仆**真的**泡进岩浆或被点着时，立刻（本 tick 内）传送到最近的空气格——骑扫帚时【连人带扫帚一起搬】（与「扫帚牵引绳」同一段搬运代码，直接传她会被从扫帚上踹下来）。\n\n【与「飞行危险环境避让」是两层】那一条是**预测式**：她还没进去时侧向绕开 / 抬平不往格里沉；本项是**已经在里面了就出来**——被击退、被地形挤、烟花推偏都可能让她真贴上去，光靠预测挡不住。\n\n【为什么飞行一侧原先一条逃生都没有】地面的危险方块处理（险境脱离）明确豁免了「乘客」：扫帚模式的女仆**永远**是乘客（她骑的就是扫帚），空袭/飞行跟随又整天在空中——于是这三个模式里一条逃生都没有。\n\n【判据用原版那一个】isInLava / isOnFire，正是「这一 tick 原版要不要烧她」——与「窒息脱困用 isInWall」同源。泡在水里不算（水会浇灭火）；烫不疼的不算（抗火药水 / TLM 火焰保护饰品，那两样本就是泡岩浆不掉血）。\n\n【传送而非飘过去】岩浆每秒 4 点、她只有 20 血——等不起扫帚那种有时长的转向脱困，所以直接传送（清摔落 / 清速度）。落点 = 最近的、她放得下的空气格（站立格 + 头顶格都空气，且自身/脚下不是危险方块）；一圈都找不到就退一步只要能容下她（先脱离流体最重要）。1 秒冷却防抖。日志搜「烫伤脱困」。\n\n关闭 = 飞行中不再有这道保命传送（只剩预测式避让）")
                .translation("config.promaid.combat.heatEscape").define("heatEscape", true);
        // 早期内部七百一十一 + 七百一十三【鞘翅渲染】：所有模式都画 + 用那件鞘翅自己的外观。
        COMBAT_WING_RENDER = BUILDER.comment("鞘翅外观（默认开）：开启后两件事一起做——\n\n【① 所有模式下渲染】女仆只要胸甲槽穿着能滑翔的装备（原版鞘翅，或任何自称 canElytraFly 的模组滑翔装备，含鞘翅胸甲这类“滑翔护甲”）就画那一对翅膀：站着挖矿 / 走路 / 跟随 / 空闲时背上都有一对**折叠**的翅膀，飞起来（滑翔）才张开——与原版玩家「穿着鞘翅背上就有翅膀」完全同款。\n\n【② 用那件鞘翅自己的外观·三段式解析】① 先反射模组**已经公开**的取值口——只要这件物品有 getType() 且其返回对象有返回 ResourceLocation 的 getTexture()（伊卡洛斯之翼就是这样：getType().getTexture()/getTextureReversed()），或物品自身公开了 getElytraTexture(...)，就直接采信，**不写死任何类名**（该模组日后新增翅膀物品零改动即可画对）；② 问不到再查 MaidWingSkins 的静态表（只收“贴图藏在私有图层里、没有公开取值口”的模组：神秘遗物+）；③ 仍认不出退回原版 textures/entity/elytra.png——不会画错，只是外观是原版的。\n\n【为什么不能“完全不认识任何模组也画对”】NeoForge 的 IClientItemExtensions 里根本没有“告诉我你的鞘翅贴图”这个钩子，没有共享 API 就没有万能解。三段式是能达到的最通用形态：已支持模组零适配，新模组要么恰好符合第 ① 档的鸭子类型、要么加一条解析规则。\n\n【与「自推鞘翅」是两件事】能不能自己飞由「自推鞘翅·资格物品表」管；长什么样由本项这套解析器管——一件普通鞘翅（羽毛系）也能有自己的外观，只是它不会自推。\n\n关闭 = 只在飞行任务/滑翔时画、且一律原版贴图")
                .translation("config.promaid.combat.wingRender").define("wingRender", true);
        // 早期内部【鞘翅渲染·YSM 让位】：装了 YSM 且女仆用 YSM 模型时，滑翔期间不叠画我们的翅膀。
        COMBAT_WING_YSM_YIELD = BUILDER.comment("鞘翅外观·YSM 让位（默认开）：装了「是，史蒂夫模型」（YSM）且这只女仆用的是 **YSM 模型**时，她**滑翔期间**不再叠画我们那一对翅膀，让位给 YSM 模型自己那一对。\n\n【为什么只让滑翔这一档】YSM 内置模型里只有两件的翅膀与鞘翅有关：`21_saint` 把翅膀骨的显隐挂在 `ysm.has_elytra`（只认原版鞘翅）上、滑翔才张开；`09_hailuo` 的 `Elytra` 骨平时 `scale:0` 藏起来。也就是说**站着/走路时 YSM 模型背上没有翅膀**——那一档照旧由我们画（否则 YSM 模型下站着就没翅膀了），只有滑翔那一段两边都有、会叠在一起。本项就在那一刻让位。\n\n【对原版鞘翅才需要】YSM 只认 `minecraft:elytra`，我们支持的模组滑翔装备（伊卡洛斯之翼 / 神秘遗物+ / 自带外观的鞘翅胸甲）YSM 一律不认——那些滑翔时照旧由我们画，本项不介入。\n\n【关了会怎样】滑翔时我们和 YSM 各画一对，若该 YSM 模型自身有翅膀就是两对重叠（`21_saint` / `09_hailuo` 这类）。")
                .translation("config.promaid.combat.wingYsmYield").define("wingYsmYield", true);
        // 早期内部五百三十四：激流三叉戟的旋转突进（用户点名"把玩家的代码套到女仆身上"）
        // 早期内部五百三十八：从"偶尔多打一下"改成"她的攻击就是旋转冲击"——
        // 触发距离 5 → 10 格（原来 III 级 3 格/tick 只要 2 tick 就撞上，旋转根本看不见）、
        // 突进期间每 tick 顶住标志位（撞人不再提前收招，20 tick 完整放完）、持戟时普通挥砍
        // 被这条链路取代（女仆框架 原生近战不再出手）。
        RIPTIDE_DASH_ENABLE = BUILDER.comment("激流三叉戟旋转冲击（默认开）：攻击模式 / 空袭下主手拿着【激流】三叉戟时，**她原本那一记普通挥砍会被换成旋转冲击**——近身 4 格内替换（地面要站在地上；空袭的**收翅俯冲那一记在空中也替换**：那一下本来就在空中、实战价值更大），旋转 16 tick（与玩家同款：平躺 + 高速自转），撞到谁就结算一次伤害（攻击力 + 附魔，同一目标每次突进只打一下；空中旋转期间不自我摔伤）；触发时机就是她的攻击时机，走路、索敌、排班等一律不变。默认开——这才是激流这个附魔存在的意义；关闭 = 激流三叉戟只当普通三叉戟挥砍")
                .translation("config.promaid.combat.riptideDash").define("riptideDash", true);
        // R1228：只打旋转冲刺——主手激流三叉戟 + 攻击模式时，平A与跳劈整段让位。
        COMBAT_RIPTIDE_DASH_ONLY = BUILDER.comment("激流三叉戟·只打冲刺（默认开）：主手是【激流】三叉戟、"
                + "且处在攻击模式时，禁用普通平A与跳劈，全部换成旋转冲刺——起不了手的那一拍（收招硬直里 / 空中 / "
                + "超出突进距离）就空过，等下一次，不再退回去挥砍。关 = 起不了手时照常平A与跳劈。")
                .translation("config.promaid.combat.riptideDashOnly")
                .define("riptideDashOnly", true);
        // 早期内部一千〇二十：攻击模式的长矛套用既有"先打后撤"链路——发现敌人→举矛冲锋→
        // 造成伤害后按原方向再冲 1 秒→折返跑出范围→压回去再冲。全程不收矛（巅峰冲锋）。
        COMBAT_SPEAR_CHARGE = BUILDER.comment("长矛核心·攻击模式冲锋（默认开）：攻击模式下主手持「长矛核心」长矛时，**普通挥砍整记取消**，改为持续举矛冲锋——目标进 10 格自动举矛并追近；**造成伤害后**按当前冲锋方向再保持 1 秒，随后折返快速跑出接敌范围，再压回去发起下一次冲锋。全程保持蓄力（长矛自己到时限收手也立刻续上），后撤段同样可以擦到追击的敌人；伤害严格按相对速度结算，蓄力久了会依次失去击落坐骑、击退（长矛品质越高进入越快），骑乘时追击速度 ×2、后撤更远。目标死亡/离开 24 格脱战半径、切任务或关闭开关才收矛；关闭 = 长矛照旧当普通近战武器一下一下戳")
                .translation("config.promaid.combat.spearCharge").define("spearCharge", true);
        // 早期内部一千〇二十二【长矛空袭独立链路】：像重锤猛击一样单开——自己的配置页、自己的行为类。
        // 关掉 = 长矛在空袭里退回普通近战武器（通用空袭的收翅猛击），不再走水平贯穿。
        COMBAT_SPEAR_AIR_RAID = BUILDER.comment("长矛核心·空袭独立链路（默认开）：近战空袭主手持长矛时，先按**通用近战空袭**的方式起飞（烟花/羽扇/激流/自推鞘翅，消耗照旧），0.5 秒后整体切换成**幻翼的攻击方式与状态机**——环绕目标上方，随后俯冲；把幻翼的平A换成**长矛冲锋**（存在烟花时在冲锋前再消耗 1 枚加速）。进入幻翼态的那一拍写入「起飞后 0.5 秒的实际速度」，之后每 tick 衰减 0.1%、最多衰减 50%。命中后解除幻翼态，保持水平惯性冲锋 1 秒（撞到敌人仍按长矛结算），随后解除飞行；有敌人则回到链路开头重新起飞。壮丽鞘翅/孔雀羽扇等可飞行物只作启用条件，不额外影响。全程保持长矛蓄力，伤害由长矛自己的 onUseTick 结算。关闭 = 长矛按普通近战武器走通用空袭链路")
                .translation("config.promaid.combat.spearAirRaid").define("spearAirRaid", true);
        // 早期内部六百四十一 / 六百四十二：激流推进剂的力度倍数（
        // 特别高（配合重锤弹射起跳时轻松 100 格）→ 设计决定"改为拟真烟花，数值跟玩家在水中使用
        // 三叉戟（还要判定附魔等级）一致"）。结论：力度照搬玩家在**水里**那一记（默认 1.0 不打折）、
        // 形状走烟花式递推（竖直也一起管）——推导见字段声明处与 MaidRiptideBoost 的类文档。
        // 早期内部六百四十二：实测"激流三甚至还没有俯冲飞行自己飞得快，缺乏实战价值"，于是把
        // **力度**整体 ×1.3（基线写死在 MaidRiptideBoost.PLAY_SCALE，本项在那个基线之上再乘），
        // 语义从"折扣"改成"倍数"、范围放宽到 0.1~2.0。
        COMBAT_RIPTIDE_FLIGHT_SCALE = BUILDER.comment("激流三叉戟·推进剂力度倍数（默认 1.0 = 不打折，范围 0.1~2.0）：用激流三叉戟当【推进剂】时（起飞 / 飞行跟随补推 / 空袭的掉高抬升与俯冲冲刺），力度 = 原版 `3.0×(1+等级)/4` × **1.0**（= 玩家在雨里那一记，基数为 3.5） × 本项（判附魔等级：I 1.75 / II 2.625 / III 3.5 格/tick）。\n\n【行为形状走烟花】推进剂不是「一次性冲量」，而是像挂载烟花那样**每 tick 把整个速度矢量**往「视线 × 当前力度」上拉（`v = 视线 × 力度`，与原版挂载烟花同形）——所以**竖直分量也归推进管**（只压水平时竖直没人管，起飞就会一路窜高）。\n\n【数值取水里的那一记】当前力度按**空中的阻力 ×0.91/tick** 递减，掉到滑翔常态（0.35 格/tick）即收手。行程按递推式逐 tick 累加：I ≈ 17 格 / II ≈ 26 格 / III ≈ 34 格（闭式 力度 ÷ (1 − 0.80) = 9.75 / 14.6 / 19.5 是理想上限）。原版照搬玩家那一记（III 级 12.9 格）偏慢——「激流三甚至还没有俯冲飞行自己飞得快」——所以基线取 1.0 就是玩家那一记。\n\n【什么时候调小 / 调大】想更省更稳往 0.1 调；想更猛可以往 2.0 调。0.1 仍是原版力度的十分之一。\n\n【只管推进剂】近战那一记「朝目标的旋转冲击」（combat.riptideDash）照旧用原版矢量，不受本项影响")
                .translation("config.promaid.combat.riptideFlightScale").defineInRange("riptideFlightScale", 1.0, 0.1, 2.0);
        // R1227：激流突进的起手距离（旧版写死 6 格）+ 位移口径（转向 + 穿出）见
        // MaidTridentSpinBehavior；本项只调"多远还能起手"。
        COMBAT_RIPTIDE_DASH_RANGE = BUILDER.comment("激流突进·起手距离（格，默认 10，范围 2~32）：持激流三叉戟时，目标在这个距离内、且到了她本该挥砍的那一拍，就把那一记换成旋转冲击。\n\n【为什么放宽】以前写死 6 格：怪退半步就不再触发，加上撞到目标就地急停（位移只有目标到她的那几格），实战里像「贴脸顶一下」，没有玩家那一记激流的手感。现在起手距离放宽，位移也改成「朝目标持续修正方向 + 越过目标后顺势穿出一小段」，读起来才是一次真正的突进。\n\n【为什么不会重演「从十格开外一路冲过去」】起手时机仍然是**她的攻击时机**（TLM 近战那一记 / 空袭的地面近战与收翅俯冲），本项只放开「这一拍允不允许冲」，不会让她主动从远处跑过来起手。\n\n【调小 / 调大】想让她更贴脸才出手往 2~4 调；想让空袭俯冲更早就接上往 16~32 调。")
                .translation("config.promaid.combat.riptideDashRange")
                .defineInRange("riptideDashRange", 10.0, 2.0, 32.0);
        // 早期内部七百一十【自推鞘翅】：不靠烟花也能飞的那一类模组鞘翅（三件套的"推进剂"
        // 再多一条腿）。默认表 = 翅膀外模之翼空域系 6 件 + 召唤术外模+ 两件（逐条反编译确认它们
        // 自己会推玩家；羽毛系/纸翼/魔法翼只是普通鞘翅，**没列**）。推力由本模组替她施加
        // （模组的推力只挂在 PlayerTickEvent 上，女仆收不到），公式与数值逐条照抄各件自己。
        COMBAT_SELF_WINGS = BUILDER.comment("自推鞘翅（默认开）：胸甲槽穿着这一类模组鞘翅的女仆，**不需要烟花**就能起飞/巡航——它们同时算作「推进剂」（缺件提示、空袭激活、飞行跟随启动全部放行），并由本模组替她施加那件鞘翅自己的推力。默认认这几件（都是「自己会推玩家」的那一类：伊卡洛斯之翼的**空域系**羽翼 ikaros/nymph/astraea/chaos/hiyori/melan_wings，与神秘遗物+ 的 majestic_elytra/chaos_elytra；伊卡洛斯的羽毛系/纸翼/魔法翼只是普通鞘翅，**不在表里**）。\n\n【为什么需要本模组替她推】这些模组的自推逻辑全部挂在 PlayerTickEvent / instanceof ServerPlayer 上，**女仆不是玩家、一点推力都收不到**——只「认物品」的结果是她展开滑翔后一路往下沉。\n\n【1.20.1 说明】那边的神秘遗物（EnigmaticLegacy / enigmaticaddons）把 canElytraFly 写死了 instanceof Player，**女仆连滑翔都做不到**，所以本功能实际在 1.21.1 生效；表填了也不会误判成「她能飞」。\n\n关闭 = 这类物品退回「只是件会滑翔的胸甲」，空袭照旧要烟花/羽扇/位移法术/激流三叉戟。")
                .translation("config.promaid.combat.selfWings").define("selfWings", true);
        COMBAT_SELF_WINGS_ITEMS = BUILDER.comment("自推鞘翅·资格物品表（默认见上）：一行/逗号一条物品 id（modid:item），也认 #命名空间:标签 的标签写法。**只认胸甲槽**——原版滑翔闸门只认胸甲槽那一件，背包里有而她没穿，她根本滑不起来（判定必须与「能滑翔」同口径）。认不出具体型号的物品走通用推力模型（v←v×0.5 + 视线×0.5），所以以后再加同类鞘翅只要往这里填一行 id、不需要改代码")
                .translation("config.promaid.combat.selfWingsItems")
                .defineList("selfWingsItems",
                        List.of("locusazzurro_icaruswings:ikaros_wings",
                                "locusazzurro_icaruswings:nymph_wings",
                                "locusazzurro_icaruswings:astraea_wings",
                                "locusazzurro_icaruswings:chaos_wings",
                                "locusazzurro_icaruswings:hiyori_wings",
                                "locusazzurro_icaruswings:melan_wings",
                                "enigmaticlegacyplus:majestic_elytra",
                                "enigmaticlegacyplus:chaos_elytra"),
                        o -> o instanceof String s && !s.isBlank());
        COMBAT_SELF_WINGS_SCALE = BUILDER.comment("自推鞘翅·推力倍数（默认 1.0，范围 0.2~3.0）：乘在「沿视线那一份」上（v←v×gain + 视线×(add×本项)）。1.0 = 照抄各件自己的数值（伊卡洛斯空域系 6 件与神秘遗物+ 两件，逐条反编译抄来，各不相同：最慢约 0.70、最快约 2.20 格/tick 巡航）。调小 = 推得慢更省、调大 = 更快更远，巡航速度随之线性变化。\n\n【只管这一条腿】烟花 / 孔雀羽扇 / 位移法术 / 激流三叉戟那几条腿的数值不受本项影响")
                .translation("config.promaid.combat.selfWingsScale").defineInRange("selfWingsScale", 1.0, 0.2, 3.0);
        // 早期内部五百三十五：普通烟花能否当弩弹药（用户要求"加一下开关"）
        // 早期内部五百三十七：默认改为【关】。用户实测"烟花火箭竟然一点伤害都没有"，
        // 取证结论：这不是版本差异、也不是他哪里出错，而是原版机制——`FireworkRocketEntity`
        // 的爆炸结算只认 `Fireworks.Explosions`（1.20.1 `m_37087_`、1.21.1
        // `dealExplosionDamage`）：空则伤害恒为 0，只冒烟（`hasExplosion` 同样为假，
        // 连撞方块的爆炸都不触发）。所以普通烟花当弹药 = 白烧一枚飞行燃料。
        COMBAT_CROSSBOW_PLAIN_FIREWORK = BUILDER.comment("弩可用普通烟花当弹药（默认关）：普通烟花火箭（合成时没放烟火之星）在原版任何版本都是【0 伤害】——反编译 FireworkRocketEntity 的爆炸结算：伤害 = 5 + 2×爆炸条目数，而爆炸条目为空时整段早退，只冒烟不掉血。拿它当弩弹药等于白烧一枚飞行燃料，所以默认关：只有带烟火之星的【攻击性烟花】才当弩弹药，普通烟花一律留给飞行推进用。打开 = 与原版玩家的弹药判据一致（原版 CrossbowItem 不看有没有爆炸组件），普通烟花也会被打出去（仍然 0 伤害）。两种情况下都会优先挑威力大的（合成用烟火之星多的）")
                .translation("config.promaid.combat.crossbowPlainFirework").define("crossbowPlainFirework", false);
        // 早期内部五百零三：远程空袭近身弹开（用户指定，默认开）
        COMBAT_FLIGHT_RANGED_PUSH = BUILDER.comment("远程空袭近身弹开（默认开）：怪物贴到 3 格内时，女仆会被施加一个【远离怪物】的速度矢量并保持 1.5 秒，防止她在远程攻击时仍往敌人身上飞、下落途中被贴脸打死。只弹开女仆自己、不弹开怪物——她脱离的同时也就离开了输出位，且在狭小空间（墙角/洞穴）里跑不掉，所以敌人仍有命中机会。关闭 = 贴着怪物盘旋")
                .translation("config.promaid.combat.flightRangedPush").define("flightRangedPush", true);
        // 早期内部五百四十七：空袭牵引绳（用户指定半径 100 格，0 = 关闭）
        COMBAT_FLIGHT_RECALL_DISTANCE = BUILDER.comment("空袭牵引绳（格，默认 100，0=关闭）：空袭期间以女仆为圆心、半径这么大范围内【找不到参照点】（3D 距离，水平+竖直一起算）时，立刻把她传送回去——与排班表的人工传送同一条链路（强制生效、无视地块、可以空中传送）。防的是「她放烟花冲上天、打完目标后主人早已不在脚下，自己回不来」。参照点是【非守家=主人；守家(home)=她的工作区圈心】（守家时主人走多远都不再把她拽走，拉回来的是家/岗位）。只在【她确实在空中】时生效：落回地面后交给同维度拉回那套更保守的规则（48 格，且守家/坐姿/干活都有豁免）；主人跨维度时也不抢——那一路由跨维度跟随在本轮攻击结束后处理（立刻抢会打断扑击）。触发时会给她主人发一条系统消息（10 秒最多一条）。")
                .translation("config.promaid.combat.flightRecallDistance")
                .defineInRange("flightRecallDistance", 100, 0, 1000);
        // 早期内部（2026-09-18）：空袭·法术层（需求："用空袭的默认武器的同时进行法术释放"）
        COMBAT_FLIGHT_SPELL_CAST = BUILDER.comment("空袭顺带施法（默认开，需装《车万女仆：万法皆通》touhou_little_maid_spell）：女仆在近战空袭 / 远程空袭途中，除了用默认武器打，还会向当前目标顺带释放法术——法术书放在背包或饰品栏即可（法术模组自己扫背包与 curios，不看主手，所以不占武器位）。施法时机只挑「本来就该面向目标」的两个相位（远战盘旋开火前、近战已在目标上方准备俯冲时）：法术模组在吟唱期间每 tick 把女仆朝向拧向目标，而鞘翅滑翔的转向力来自视线方向，挑这两个时机才不会被抢朝向（爬升段要求背离敌人抬头吃烟花推力、收翅俯冲那一记是致命一击，这两段刻意不施法）。没装法术模组时本项无任何效果。关闭 = 空袭只用手上的武器")
                .translation("config.promaid.combat.flightSpellCast").define("flightSpellCast", true);
        COMBAT_FLIGHT_SPELL_CAST_INTERVAL = BUILDER.comment("空袭施法间隔（tick，默认 20 = 1 秒）：两次发起施法之间的最短间隔。法术模组自己管吟唱时长、法术冷却与「放哪个法术」（随机挑一个不在冷却、不在黑名单的），这一项只管发起节奏——调小 = 法术放得更密、武器退居其次；调大 = 武器为主、法术为辅")
                .translation("config.promaid.combat.flightSpellCastInterval")
                .defineInRange("flightSpellCastInterval", 20, 5, 200);
        // 早期内部五百七十二：位移法术分两类——"提供高度"（起飞/补高）与"提供速度"（飞行加速）
        COMBAT_FLIGHT_DASH_CLIMB = BUILDER.comment("空袭·位移法术【提供高度】（默认开，需装《车万女仆：万法皆通》+ 对应法术）：用于**平地起飞**与**补高**——朝向**完全照抄烟花**（A 方案）：起飞/爬升用烟花那一套（地面目标＝背离敌人＋抬头，目标高出 10 格以上才朝目标爬），并清掉法术模组那份施法目标（否则它施法前会把朝向拧平）。默认表里放了【升腾】irons_spellbooks:ascension（原生的向上冲量）与【烈焰冲锋】irons_spellbooks:burning_dash（沿视线冲刺、垂直分量保留，所以抬头瞄着放同样能起飞——只带这一个也能上天）。没有烟花/羽扇时，它也是空袭模式能否激活的那件「推进剂」")
                .translation("config.promaid.combat.flightDashClimb").define("flightDashClimb", true);
        COMBAT_FLIGHT_DASH_BOOST = BUILDER.comment("空袭·位移法术【提供速度】（默认开，需装《车万女仆：万法皆通》+ 对应法术）：在盘旋的**掉高窗口**里（与烟花同窗口、同朝向：抬头 45° 朝目标）冲一口给速度续命（鞘翅掉速就是掉高度）——窗口之外不再放，否则等于当着敌人的面从盘旋圈上切进去。这一类只负责「在空中加速」，不参与起飞判定、也不参与维持高度；默认表里是【烈焰冲锋】irons_spellbooks:burning_dash")
                .translation("config.promaid.combat.flightDashBoost").define("flightDashBoost", true);
        COMBAT_FLIGHT_DASH_CLIMB_SPELLS = BUILDER.comment("【提供高度】的法术表（填完整法术 id）：用于起飞与补高；一个法术可以同时出现在两张表里。默认 ascension + burning_dash（后者抬头瞄着放也能顶人起来，这样「只带烈焰冲锋」的女仆同样能平地起飞）。id 写错时表现是【这张表里排第一的法术永远不生效】——挑法术前会校验一遍，认不出的在 logs/promaid.log 里报一条「法术兼容 … 认不出来，已被跳过」（同一个 id 只报一次；最常见的原因是少写复数 s，ISS 的命名空间是 irons_spellbooks:）")
                .translation("config.promaid.combat.flightDashClimbSpells")
                .defineList("flightDashClimbSpells",
                        List.of("irons_spellbooks:ascension", "irons_spellbooks:burning_dash"),
                        o -> o instanceof String s && !s.isEmpty());
        COMBAT_FLIGHT_DASH_BOOST_SPELLS = BUILDER.comment("【提供速度】的法术表（填完整法术 id）：用于飞行加速。默认只有 burning_dash；要加别的冲刺类法术往这里加（例如把某些瞬移/突进法术也当加速用）。id 写错的诊断与上面那张表同款（认不出的会报一条「法术兼容」日志）")
                .translation("config.promaid.combat.flightDashBoostSpells")
                .defineList("flightDashBoostSpells",
                        List.of("irons_spellbooks:burning_dash"),
                        o -> o instanceof String s && !s.isEmpty());
        COMBAT_FLIGHT_DASH_INTERVAL = BUILDER.comment("位移法术间隔（tick，默认 40 = 2 秒）：两次起飞/冲刺/补高之间的最短间隔（我们这边的节流下限）。搭配下面那条「尊重法术自身冷却」一起看——默认下真实间隔取两者较大值")
                .translation("config.promaid.combat.flightDashInterval")
                .defineInRange("flightDashInterval", 40, 10, 600);
        COMBAT_FLIGHT_DASH_BOOST_RESPECT_COOLDOWN = BUILDER.comment("位移法术·【提供速度】尊重法术自身冷却（默认开）：只管空中冲刺那一类——开启时写回冷却取 max(空袭位移间隔, 法术自身冷却)（例：烈焰冲锋原版 10 秒），她不会比玩家更频繁；关掉则那一类也完全按上面的间隔来。\n\n注意【提供高度】（起飞/补高）**始终不受法术自身冷却约束**、只按上面的间隔放——依据是本模组对位移手段一向让女仆比玩家宽松（激流三叉戟就是忽略原版「必须在水中/雨中」的限制），而且「平地起飞」本身就要求她没烟花也能持续飞：若这里也卡冷却，升腾 15 秒一记只抬约 6 格后缓降，需求等于没满足")
                .translation("config.promaid.combat.flightDashBoostRespectCooldown")
                .define("flightDashBoostRespectCooldown", true);
        COMBAT_FLIGHT_SPELL_CAST_RANGE = BUILDER.comment("空袭施法距离（格，默认 24）：空袭中只在目标进入这个 3D 距离内才发起施法。默认 24 与法术模组自己的 maxSpellRange 一致（它的任务行为用的就是这个上限）；调大可让她在更远处起手（法术飞行途中还能命中），调小 = 只有贴近了才放法术")
                .translation("config.promaid.combat.flightSpellCastRange")
                .defineInRange("flightSpellCastRange", 24.0, 4.0, 64.0);
        // 早期内部：玩家贴身辅助（被动技能，非工作状态——女仆随时照看主人）
        AID_OWNER_ENABLE = BUILDER.comment("自动投喂/治疗主人（被动：主人饿/血低自动喂食或投掷治疗药水）")
                .translation("config.promaid.combat.aidOwnerEnable").define("aidOwnerEnable", true);
        // 早期内部：女仆互助开关——同主人、16 格内的姐妹低血/着火/负面效果时，
        // 从自己背包取药水/食物支援她（默认开；只影响女仆↔女仆，主人链不受影响）
        AID_MAID_MUTUAL = BUILDER.comment("女仆之间互相支援（默认开）：同主人、16 格内的其他女仆低血/着火/中毒时，自动投药水/金苹果/喂食支援她（与支援主人同一套方案）；关闭 = 女仆只管主人、不互相支援")
                .translation("config.promaid.combat.aidMaidMutual").define("aidMaidMutual", true);
        // 早期内部七百七十一：支援范围扩大到其他友方单位——主人的其他宠物
        //（原版 TamableAnimal/AbstractHorse）、同主人的模组仆从（如诡厄 IOwned/Owned）
        // 等凡归属同一主人的可拥有单位。它们没有饥饿值，只给药水/金苹果/牛奶蜂蜜，
        // 不喂普通食物、不给不死图腾。判据见 MaidAidOwnerBehavior.aidFriendlyUnits。
        AID_FRIENDLY_UNITS = BUILDER.comment("支援其他友方单位（默认开）：主人的其他宠物（狼/猫/马等）与同主人的模组仆从（诡厄巫法红石巨兽等）低血/着火/中毒时，自动投药水、金苹果、牛奶蜂蜜支援它们（判据 = 归属同一主人）。它们没有饥饿值，所以不喂普通食物、不给不死图腾；关闭 = 只支援主人与女仆")
                .translation("config.promaid.combat.aidFriendlyUnits").define("aidFriendlyUnits", true);
        // 早期内部八百一十七（）：是否支援亡灵单位。
        // 亡灵（僵尸/骷髅仆从、凋灵系等）在支援里是「生死颠倒」的一类——治疗药水对它们是扣血、
        // 伤害药水才是回血（见 MaidSupportPolicy 的亡灵档与 MaidAidOwnerBehavior.isInvertedHeal）。
        // 关掉 = 支援链完全跳过亡灵目标（两张分类表原样保留，只是不再对亡灵动手）。
        AID_UNDEAD_UNITS = BUILDER.comment("支援亡灵单位（默认开）：对亡灵类友军/同主女仆（僵尸/骷髅仆从、"
                + "凋灵系等「生死颠倒」生物——治疗药水对它们反而扣血、伤害药水才是回血）"
                + "自动换用亡灵专属池（伤害药水 + 走后门金苹果），并播专属语音「我知道这在对你有用！」；"
                + "关闭 = 支援链完全跳过亡灵目标（两张支援分类表原样保留）。"
                + "\n\n【与「支援其他友方单位」的区别】那一项管「非主人、非女仆的友军要不要支援」，"
                + "本项管「亡灵这一类要不要支援」——两者独立，都开才支援亡灵友军。")
                .translation("config.promaid.combat.aidUndeadUnits").define("aidUndeadUnits", true);
        // 早期内部八百一十七（续）：
        //
        // 支援分类表（她给主人/姐妹投什么，就是她自己能喝什么，一份白名单管两头）。
        // 关掉 = 自用退回旧行为：不看两张表，仍按「效果/硬编码治疗食物名单 + 投喂黑名单」。
        AID_SELF_USE = BUILDER.comment("自用也走支援表（默认开）：女仆【自己】喝药水/吃食物时，也按「支援物品分类」那两张表（通用 / 亡灵）判定——与「支援女仆」同一份白名单：标「禁用」的药水她自己也绝不喝，标「回复」的只在低血时喝，标「对策」的只在对应处境喝，标「增益」的只在战局助战时喝。\n\n【注意】女仆自己不是亡灵生物（她不会被治疗药水伤到），所以她自用一律走「通用」表，与「亡灵支援表」无关。\n\n关闭 = 自用不看这两张表，仍按效果自动挑 + 治疗食物名单。")
                .translation("config.promaid.combat.aidSelfUse").define("aidSelfUse", true);
        // 早期内部：范围上限 18 → 20——旧版注释写"0-20"但 defineInRange 上限 18：
        // 面板填 20 被 Forge 静默钳制回 18（输入框显示 20、实际生效 18），
        // 饱食度 18~19 时永远不喂（反馈："那个修改按键要真实有效"——测试调 20
        // 只为确认"只要不满就喂"）
        AID_FOOD_THRESHOLD = BUILDER.comment("投喂触发饱食度（4-20：主人饱食度低于此值自动喂食；20=只要不满就喂）")
                .translation("config.promaid.combat.aidFoodThreshold").defineInRange("aidFoodThreshold", 12, 4, 20);
        // 早期内部五百一十九（反馈："女仆的喂食功能可以喂其他mod的食物吗？检测背包中是否有能够
        // 喂食的食物的时候有没有跳过模组食物？这个提醒是只判定原版食物吗，往女仆背包里塞一堆三明治
        // 疯狂跳没食物"）：投喂判定从【21 项硬编码原版白名单】改为【通用判定 + 黑名单】——
        // 与 女仆框架 自己的 DefaultMaidHealSelfMeal.isHealMeal 同口径（"有 FoodProperties 且不在
        // 黑名单"），模组食物（三明治等）现在也能喂，可吃但有害的用本黑名单排除。
        // 默认黑名单 = 腐肉/蜘蛛眼/毒马铃薯/河豚/紫颂果/可疑炖菜 + 全部生食 + 金苹果/附魔金苹果
        //（金苹果系列刻意留给"低血即时增益"路径 useGoldenApple）。
        // 于是被通用判定当成普通食物，喂下去等于给女仆挂【不祥之兆】（袭击/试炼触发条件）。 玩家喂她是为了回饱食度，不该顺手给她上一层负面标记，故默认拉黑。
        AID_FOOD_BLACKLIST = BUILDER.comment("投喂食物黑名单（完整注册名，逗号分隔；留空 = 只按\"能吃\"判定，所有食物可喂）。\n\n【剩余次数细分】能喂好几次的物品（水壶这类耐久容器）可以按剩余次数分开禁：条目写成「完整注册名#剩余次数」（例：mod:water_canteen#1 = 只剩 1 次的别喂），不带 # 的裸注册名 = 该物品**任意剩余次数**都不能喂（旧配置语义不变）。")
                .translation("config.promaid.combat.aidFoodBlacklist")
                .defineList("aidFoodBlacklist", java.util.List.of(
                        "minecraft:rotten_flesh",
                        "minecraft:spider_eye",
                        "minecraft:poisonous_potato",
                        "minecraft:pufferfish",
                        "minecraft:chorus_fruit",
                        "minecraft:suspicious_stew",
                        "minecraft:beef",
                        "minecraft:porkchop",
                        "minecraft:chicken",
                        "minecraft:mutton",
                        "minecraft:rabbit",
                        "minecraft:cod",
                        "minecraft:salmon",
                        "minecraft:tropical_fish",
                        "minecraft:golden_apple",
                        "minecraft:enchanted_golden_apple",
                        "minecraft:ominous_bottle"), o -> o instanceof String s && !s.isEmpty());
        // ── 早期内部八百一十七：支援物品两张表（通用 / 亡灵）──
        //
        //
        // 这两张是【黑名单】（与「投喂食物」同款：不勾 = 列入黑名单），留空 = 不排除任何支援物品
        // → 与本功能引入前逐字节一致。记账键：药水 = 物品id|药水id（裸物品 id = 该形态所有药水）；
        // 其它物品 = 物品id（耐久容器可带 #剩余次数）。
        AID_SUPPORT_CATEGORY = BUILDER.comment("通用支援品分类表（条目 = 「键=分类」，逗号分隔；留空 = 所有支援品按效果自动推断）。"
                + "\n\n【管什么】女仆【非亡灵】目标（主人 / 同主女仆 / 友军单位）投喂与投掷的消耗品——"
                + "药水（饮用/喷溅/滞留）、金苹果/附魔金苹果、牛奶桶、蜂蜜瓶，以及自带效果的普通食物"
                + "（腐肉/蜘蛛眼/河豚/生鸡肉/可疑炖菜等）。普通无效果食物不在这里，由「投喂食物勾选」管。"
                + "\n\n【四类分类】counter = 对策性（只在对应处境/负面效果出现时才用：抗火=着火时、水肺=溺水时、"
                + "牛奶/蜂蜜=有负面效果时）；buff = 增益性（战局一开始（附近有威胁）就能用，可给自己/主人/其他友军，"
                + "不等低血也不等 debuff）；heal = 生命回复性（只在目标血量低于「治疗触发血量」时才用，"
                + "见 combat.aidHealthThreshold，默认 0.3）；off = 禁用。"
                + "\n未在表中列出的物品 = 按效果自动推断（治疗/再生→回复；抗火/水肺/牛奶/蜂蜜→对策；"
                + "力量/迅捷/跳跃/夜视/抗性/生命提升/吸收等→增益；毒/凋零/即时伤害等有害效果→禁用）。"
                + "\n\n【条目写法】药水 = 「物品id|药水id=分类」（例：minecraft:splash_potion|minecraft:healing=heal；"
                + "裸物品 id = 该形态所有药水）；其它物品 = 「物品id=分类」，耐久容器可带「#剩余次数」。"
                + "\n\n【面板】战斗与自保 → 贴身辅助 → 「支援物品分类」，点图标循环切换 自动·对策·增益·回复·禁用。")
                .translation("config.promaid.combat.aidSupportCategory")
                .defineList("aidSupportCategory", java.util.List.of(),
                        o -> o instanceof String s && !s.isEmpty());
        AID_SUPPORT_CATEGORY_UNDEAD = BUILDER.comment("亡灵支援品分类表（条目 = 「键=分类」，逗号分隔；留空 = 按效果自动推断）。"
                + "\n\n【为什么要单独一张】本模组对亡灵（僵尸/骷髅仆从、凋灵系 isInvertedHealAndHarm）有一条「生死颠倒」后门："
                + "治疗药水对亡灵是【扣血】、伤害药水才是【回血】、再生会被原版拒收。亡灵链自动换池"
                + "（用伤害药水 + 走后门的金苹果），本表就是让你单独把关这个池子："
                + "默认推断会把 minecraft:instant_health 判为【禁用】、minecraft:instant_damage 判为【回复】、minecraft:regeneration 也判为【禁用】（亡灵免疫再生，原版拒收）。"
                + "\n\n【分类与写法】同「通用支援品分类表」（counter/buff/heal/off）。")
                .translation("config.promaid.combat.aidSupportCategoryUndead")
                .defineList("aidSupportCategoryUndead", java.util.List.of(),
                        o -> o instanceof String s && !s.isEmpty());
        // ── 早期内部五百七十一：喂水配置（软联动「口渴」口渴模组 Was Taken）——
        // 构建期判定：模组在 → 注册；不在 → 保持 null。面板（贴身辅助小节）同步按
        // 口渴模组Compat.available() 条件渲染，toml 里也不会出现这两项。
        if (thirstModLoaded()) {
            AID_THIRST_THRESHOLD = BUILDER.comment("投喂触发口渴度（4-20：主人口渴值低于此值自动喂水；需装「口渴」Thirst Was Taken。判定位点 = 口渴值，效果与玩家自己喝一致——模组的口渴/纯度结算与玻璃瓶等容器返还都走原版喝的路径）")
                    .translation("config.promaid.combat.aidThirstThreshold").defineInRange("aidThirstThreshold", 15, 4, 20);
            AID_DRINK_MIN_PURITY = BUILDER.comment("喂水最低水质（0-3，默认 2=可接受的）：喂水时【装水容器】必须达到这个水质等级——口渴模组自己的四档：0 肮脏 / 1 有点脏 / 2 可接受的 / 3 纯净。脏水反而会耽误玩家，所以默认只喂可接受的及以上；只对装水容器生效（果汁/牛奶这类没有水质概念的饮品不受影响）；填 0 = 脏水也喂")
                .translation("config.promaid.combat.aidDrinkMinPurity")
                .defineInRange("aidDrinkMinPurity", 2, 0, 3);
        AID_DRINK_WHITELIST = BUILDER.comment("喂水白名单（完整注册名，逗号分隔）：只喂名单里、且「口渴」模组认识（能回口渴值）的饮品——其他 mod 的装水容器把注册名加进来即可；minecraft:potion 只认纯净水（水瓶），其它药水永不喂；留空 = 不喂水。默认：水瓶、陶碗水。\n\n【剩余次数细分】能喝好几次的容器（水壶这类）可以按剩余次数分开允许：条目写成「完整注册名#剩余次数」（例：mod:water_canteen#4 = 只喂满的那个），不带 # 的裸注册名 = 该物品**任意剩余次数**都算命中（旧配置语义不变）")
                    .translation("config.promaid.combat.aidDrinkWhitelist")
                    .defineList("aidDrinkWhitelist", java.util.List.of(
                            "minecraft:potion",
                            "thirst:terracotta_water_bowl"), o -> o instanceof String s && !s.isEmpty());
        } else {
            AID_THIRST_THRESHOLD = null;
            AID_DRINK_WHITELIST = null;
            AID_DRINK_MIN_PURITY = null;
        }
        AID_HEALTH_THRESHOLD = BUILDER.comment("治疗触发血量（0.1-1：主人血量低于此比例自动治疗；1=掉血就治）")
                .translation("config.promaid.combat.aidHealthThreshold").defineInRange("aidHealthThreshold", 0.3, 0.1, 1.0);
        TORCH_PLACER_ENABLE = BUILDER.comment("被动插火把（主人周围黑暗自动插火把照明）")
                .translation("config.promaid.combat.torchPlacerEnable").define("torchPlacerEnable", true);
        // 早期内部六十二：女仆着火不传主人（攻击路径取消 + 接触路径自动灭火）
        MAID_FIRE_GUARD = BUILDER.comment("女仆着火不传主人（默认开）：燃烧的女仆贴着主人时不会把火烧到主人身上——她烧她的，主人不点火；主人自己站火里/岩浆里则不干预")
                .translation("config.promaid.combat.maidFireGuard").define("maidFireGuard", true);
        TORCH_DARK_THRESHOLD = BUILDER.comment("插火把亮度阈值（0-15：主人脚下亮度低于此值自动插火把）")
                .translation("config.promaid.combat.torchDarkThreshold").defineInRange("torchDarkThreshold", 7, 4, 12);
        SHIELD_SHARE_ENABLE = BUILDER.comment("共享盾牌（主人手里这面快报废时，用自己背包里的盾和它交换——不往主人背包另塞）")
                .translation("config.promaid.combat.shieldShareEnable").define("shieldShareEnable", true);
        SHIELD_SHARE_MIN_DURA = BUILDER.comment("共享盾牌触发阈值（剩余耐久点数，默认 1）：主人手里这面盾只剩这么多点耐久时才换——调高会更早换，1 = 撑到快报废")
                .translation("config.promaid.combat.shieldShareMinDurability").defineInRange("shieldShareMinDurability", 1, 1, 100);
        SHIELD_SHARE_DIST = BUILDER.comment("共享盾牌距离（格，默认 8）：主人在此范围内才交换盾牌")
                .translation("config.promaid.combat.shieldShareDist").defineInRange("shieldShareDist", 8, 3, 32);
        SHIELD_SHARE_COOLDOWN = BUILDER.comment("共享盾牌冷却（tick，默认 100 = 5 秒，按主人计）：换过一次后这段时间内谁都不再换")
                .translation("config.promaid.combat.shieldShareCooldown").defineInRange("shieldShareCooldown", 100, 20, 1200);
        SHIELD_SHARE_EXTRA = BUILDER.comment("共享盾牌·允许额外容器（默认开）：女仆自己背包没有更好的盾时，从精妙背包/旅行者背包取一面再换")
                .translation("config.promaid.combat.shieldShareExtra").define("shieldShareExtra", true);
        SHIELD_SHARE_BUBBLE = BUILDER.comment("共享盾牌·提示气泡（默认开）：换盾成功时她说一句；关闭 = 只换盾不出声")
                .translation("config.promaid.combat.shieldShareBubble").define("shieldShareBubble", true);
        TOTEM_SHARE_OWNER = BUILDER.comment("不死图腾·救主人（默认开）：主人致命伤时，女仆背包/饰品栏的图腾优先救主人，特效同原版")
                .translation("config.promaid.combat.totemShareOwner").define("totemShareOwner", true);
        TOTEM_SHARE_MAID = BUILDER.comment("不死图腾·女仆互救（默认开）：女仆自己的图腾用完后，同主人的其他女仆可把图腾让给她，真实消耗")
                .translation("config.promaid.combat.totemShareMaid").define("totemShareMaid", true);
        TOTEM_SHARE_OWNER_DIST = BUILDER.comment("不死图腾·救主人搜索距离（格，默认 32）：主人在这个范围内才找女仆的图腾")
                .translation("config.promaid.combat.totemShareOwnerDist").defineInRange("totemShareOwnerDist", 32, 4, 64);
        TOTEM_SHARE_MAID_DIST = BUILDER.comment("不死图腾·女仆互救搜索距离（格，默认 16）：同伴女仆在这个范围内才会让出图腾")
                .translation("config.promaid.combat.totemShareMaidDist").defineInRange("totemShareMaidDist", 16, 4, 64);
        // 早期内部：玩家对女仆伤害模式——女仆框架 原版是"主人攻击 ÷5 封顶 2 点"（原版剑
        // 看起来打不到、高伤武器（如更好的战斗）能打出 2 点），玩家可自选策略
        // 早期内部h：defineInRange 上限 3 → 4——旧版面板第 5 档"仅一点伤害"（值 4）
        // 超出范围保存不进去（货不对板：mixin 支持 0~4 但配置只收 0~3）
        PLAYER_DAMAGE_MODE = BUILDER.comment("玩家对女仆伤害模式（只对攻击者自己的女仆生效；0=TLM原版压制÷5封顶2点、1=玩家伤害完全免疫、2=玩家伤害无限制、3=玩家伤害有上限（比例见 playerDamageMaidCap）、4=仅受到一点伤害（单次上限1点，被打有反馈但不疼））")
                .translation("config.promaid.combat.playerDamageMode").defineInRange("playerDamageMode", 4, 0, 4);
        PLAYER_DAMAGE_MAID_CAP = BUILDER.comment("玩家伤害上限比例（0-1：模式 3 时单次伤害 = 女仆最大生命 × 此比例；默认 0.1 = 10%）")
                .translation("config.promaid.combat.playerDamageMaidCap").defineInRange("playerDamageMaidCap", 0.1, 0.01, 0.5);
        // 早期内部：主动切换战斗模式——主人被敌对生物攻击时，附近非自保女仆无论什么任务
        // 都立即切战斗（枪械优先，其余按背包武器随机），威胁消失后自动还原原任务
        COMBAT_AUTO_SWITCH = BUILDER.comment("主动切换战斗模式（主人被敌对生物攻击时，附近女仆无论什么任务都立即切战斗保护主人；默认开启）")
                .translation("config.promaid.combat.autoSwitch").define("autoSwitch", true);
        // 【R1179】保守式索敌：攻击类任务只打"正在打她/主人"的目标，不主动开战
        COMBAT_CONSERVATIVE_TARGETING = BUILDER.comment("保守式索敌（默认关）：开启后，她处于攻击类任务（IAttackTask：近战/弓/弩等）时只攻击『正在打她或主人』的目标（护主与自卫照旧），不再主动索敌攻击附近敌对生物。")
                .translation("config.promaid.combat.conservativeTargeting").define("conservativeTargeting", false);
        COMBAT_AUTO_SWITCH_RADIUS = BUILDER.comment("主动切战斗响应半径（格）：主人受伤或开火时，此半径内的女仆才会响应切换")
                .translation("config.promaid.combat.autoSwitchRadius").defineInRange("autoSwitchRadius", 16, 4, 64);
        // 早期内部二十一：武器权重可配置（原版/模组各一条）——选战斗任务时
        // 加权随机：模组任务默认 2.0（优先）、原版五件套默认 1.0（降半但不排除）。
        // 例：背包有法书+铁剑 → 法术:近战 = 2:1 ≈ 67%:33%；想五五开就把两条都设 1。
        COMBAT_AUTO_SWITCH_MOD_WEIGHT = BUILDER.comment("模组武器权重（选战斗任务时的加权随机权重，默认 2.0）：模组攻击任务（万法皆通/史诗战斗/真正的力量/枪械等）普遍更强故默认优先；与原版权重成比例决定被选概率")
                .translation("config.promaid.combat.autoSwitchModWeight").defineInRange("autoSwitchModWeight", 2.0, 0.1, 10.0);
        COMBAT_AUTO_SWITCH_VANILLA_WEIGHT = BUILDER.comment("原版武器权重（默认 1.0）：原版五件套（近战/弓/弩/三叉戟/弹幕）的加权随机权重——设 0.5=更少选原版，设 2=与模组平起平坐")
                .translation("config.promaid.combat.autoSwitchVanillaWeight").defineInRange("autoSwitchVanillaWeight", 1.0, 0.1, 10.0);
        // 早期内部三百七十九（反馈："为啥自主战斗老喜欢切换到魔法？明明我只给了
        // 原版武器"）：权威血量的魔法任务 isWeapon 恒 true（javap 反汇编实证）——
        // 背包里任何物品都被认作它的武器，模组任务凭空进候选池 + 模组让位规则
        // （早期内部一百八十一）把原版任务挤掉 → 只给原版武器也会被切去魔法。
        COMBAT_AUTO_SWITCH_ALLOW_MOD_TASKS = BUILDER.comment("模组任务参与自主切换（默认开）：开 = 模组攻击任务（万法皆通魔法/史诗战斗/拔刀剑等）在女仆持有【非原版物品】时才参与切换；关 = 自主战斗只用原版任务（近战/弓/弩/三叉戟/弹幕/枪械），模组任务一律不自动切入")
                .translation("config.promaid.combat.autoSwitchAllowModTasks").define("autoSwitchAllowModTasks", true);
        // 早期内部六百二十一（反馈原文："可以配置哪些模式属于近战或者远程，然后确认
        // 这些模式哪些参与自主切换，目前是默认都能参与，模组优先。有人认为这个逻辑太
        // 笼统了"）：把「谁能参与、算近战还是远程」从写死的推断改成一张**逐任务的表**。
        // 一行一条「任务UID=近战/远程/不参与」（也认中文写法），UID 用
        // /maid_smart combat modes 抄。表里没写 = 照旧：内置推断（UID 关键词 + 命名空间）
        // 定近远，既有的参与门（模组物品背书/枪械弹药/法术装备/黑名单）照常拦。
        // 表里点名写死的：①分类以表为准（进近战池还是远程池）②写「不参与」= 自主参战
        // 与战中换战术都永不选它 ③不再被下面那条「模组任务优先」整体让位挤掉 （玩家点名优先于自动让位）。空表 = 与旧版一字不差的行为。
        COMBAT_TASK_MODES = BUILDER.comment("战斗模式分类表（默认空 = 全部按内置规则参与）：一行一条「任务UID=近战/远程/不参与」，逗号或换行分隔，例如 touhou_little_maid:gun_attack=远程, maidspell:spell_combat_melee=近战, some_mod:weird_task=不参与。\n\n不写 = 按内置规则推断近远、既有参与门照常拦；写了 = 分类以表为准，写「不参与」的任务自主参战与战中换战术都永不选它。\n\nUID 从 /maid_smart combat modes 抄（那条命令把当前所有攻击类任务、内置算什么、表里写了什么、参不参与列成一张表）。表里点名的任务不受「模组任务优先让位」影响——你点名的优先。")
                .translation("config.promaid.combat.taskModes")
                .defineList("taskModes", java.util.List.of(), o -> o instanceof String s && !s.isBlank());
        // 早期内部六百二十一：把早期内部一百八十一的「模组任务优先」做成开关
        //（旧行为默认开）——有人觉得"池里有模组任务就把原版通用任务整体踢掉"太笼统，
        // 关掉即纯按权重随机（原版/模组两条权重照旧生效）。
        COMBAT_VANILLA_YIELD_TO_MOD = BUILDER.comment("模组任务优先让位（默认开）：开 = 候选池里只要有模组专属攻击任务，原版通用五件套（近战/弓/弩/三叉戟/弹幕）就整体让位（拔刀剑同时被原版攻击任务认作武器时，1:2 权重随机会有 1/3 概率落到原版攻击上）；关 = 不整体让位，原版与模组同池纯按权重随机。\n\n「战斗模式分类表」里点名写过的任务两条路都不受本项影响（点名优先）。")
                .translation("config.promaid.combat.vanillaYieldToMod").define("vanillaYieldToMod", true);
        // 早期内部六百二十五（反馈："包里没有法术书却仍然显示法术类的切换选项…而那个
        // 自主战斗切到法术是真的"）：附属把"法术装备"的定义交给各前置附属的 provider，
        // 其中两个认的"法术装备"**本身就是武器**——拔刀剑（slashblade：item instanceof
        // ItemSlashBlade）与妖怪归乡的弹幕/激光/符卡（youkaishomecoming；女仆框架 原版任务里
        // 就有 danmaku_attack），两者在 女仆框架 侧都已有专属战斗模式。旧口径等于"背包里有把
        // 拔刀剑＝她带着法术书"→ 法术任务进候选池 + 让位规则挤掉原版任务 → 她就被切去法术。
        COMBAT_SPELL_GEAR_IGNORE = BUILDER.comment("法术装备忽略表（默认 slashblade, youkaishomecoming）：万法皆通判断「她会不会用法术」时，会逐个问各前置附属的 provider「这件物品算不算法术书」，而其中两个 provider 认的「法术装备」本身就是武器/投掷物——slashblade 认拔刀剑、youkaishomecoming 认弹幕/激光/符卡，它们在 TLM 侧都已有专属战斗模式。列在这里 = 这些物品不再算「她会用法术」：只拿了拔刀剑的女仆不会被自主战斗切进法术模式（你仍可以在 TLM 面板手动把她切过去——本模组从不拦手动切换）。写 provider id（= 对应前置模组的 modId：irons_spellbooks / ars_nouveau / ebwizardry / goety / mna / psi / slashblade / youkaishomecoming），逗号或空白分隔；留空 = 旧口径（附属说什么就是什么）。\n\nlatest.log 搜 combat pools：池里有法术任务时会附一行 spellGear=，直接点名是哪件东西放行的（形如 slashblade:slashblade:slashblade，或 addon-data = 附属数据里存着她的法术书）。")
                .translation("config.promaid.combat.spellGearIgnore")
                .defineList("spellGearIgnore", java.util.List.of("slashblade", "youkaishomecoming"), o -> o instanceof String s && !s.isBlank());
        // 早期内部五十八：近战/远程偏好权重——两者皆可用（近战远程任务池都有候选）
        // 且敌人在近身距离（≤5 格）时按权重随机选池；同时是战中换战术（早期内部五十七）
        // 的开关量：某类权重 0 = 永不主动选/切向该类
        COMBAT_PREF_MELEE_WEIGHT = BUILDER.comment("近战偏好权重（默认 3）：近战远程武器都有、敌人在近身距离（≤5 格）时按 近战:远程 权重随机选——3 配远程 1 ≈ 75% 选近战；设 0 = 永不主动选近战（战中也不会切近战，近身只靠反击击退）")
                .translation("config.promaid.combat.prefMeleeWeight").defineInRange("prefMeleeWeight", 3, 0, 10);
        COMBAT_PREF_RANGED_WEIGHT = BUILDER.comment("远程偏好权重（默认 1）：近战远程武器都有、敌人在近身距离（≤5 格）时按 近战:远程 权重随机选——调大则近身也更倾向保持远程输出；设 0 = 永不主动选远程（战中也不会切远程）")
                .translation("config.promaid.combat.prefRangedWeight").defineInRange("prefRangedWeight", 1, 0, 10);
        // 早期内部六十一（借鉴 女仆框架-法术类 防抖三件套）：战中换战术稳定机制
        COMBAT_TACTIC_HOLD_TICKS = BUILDER.comment("战中换战术最短持有（tick，默认 40=2 秒）：近远程切换后至少持有这么久才允许再次评估换战术——防敌人在门槛距离徘徊时频繁换任务重建 brain；0 = 不限制")
                .translation("config.promaid.combat.tacticHoldTicks").defineInRange("tacticHoldTicks", 40, 0, 600);
        COMBAT_REVERSE_WINDOW_TICKS = BUILDER.comment("战中反向切换窗口（tick，默认 100=5 秒）：换战术后在此窗口内又想换回上一个战术，视为来回横跳")
                .translation("config.promaid.combat.reverseWindowTicks").defineInRange("reverseWindowTicks", 100, 20, 600);
        COMBAT_REVERSE_COOLDOWN_TICKS = BUILDER.comment("战中反向切换冷却（tick，默认 200=10 秒）：横跳被判定后进入冷却，期间不再换战术（保持当前战术硬打）——0 = 关闭反向抑制")
                .translation("config.promaid.combat.reverseCooldownTicks").defineInRange("reverseCooldownTicks", 200, 0, 1200);
        // 早期内部六十七（反馈："手上完全没有攻击性物品的女仆，就不应该触发自主战斗"）
        COMBAT_UNARMED_SKIP = BUILDER.comment("空手不参战（默认开）：背包和主手都没有任何攻击任务认可的武器（剑/弓/枪械/模组武器等）的女仆，不触发自主战斗、维持原任务继续干活；关闭 = 没有武器也空手近战兜底")
                .translation("config.promaid.combat.unarmedSkip").define("unarmedSkip", true);
        // 早期内部二十：枪械优先开关已删除——附属生态（权威血量/战斗动画外模/真正的
        // 力量等）加入后模组攻击任务与枪械等价，改为任务池加权随机（原版武器降半权）
        COMBAT_AUTO_SWITCH_RESTORE = BUILDER.comment("战斗结束自动还原（威胁消失一段时间后切回战斗前的原任务；关闭则保持战斗模式直到玩家手动切换）")
                .translation("config.promaid.combat.autoSwitchRestore").define("autoSwitchRestore", true);
        COMBAT_AUTO_SWITCH_RESTORE_DELAY = BUILDER.comment("战斗结束还原延迟（tick，200=10 秒）：威胁消失后持续安全这么久才切回原任务")
                .translation("config.promaid.combat.autoSwitchRestoreDelay").defineInRange("autoSwitchRestoreDelay", 200, 60, 3600);
        COMBAT_FORCE_ALL_SCHEDULE = BUILDER.comment("参战时把作息临时切「全天」（默认开）：TLM 的攻击任务行为全部挂在 WORK 活动下，而当前活动由 TLM 自家作息按时间映射——夜里白班女仆处于 REST（睡觉），WORK 不活动 → 自主战斗把任务切了、她却站在那不动。打开后参战瞬间把作息换成「全天」（WORK 常驻），她才会真的起身还手；威胁消失后随任务一起复原（默认 200 tick = 10 秒安全期后）。关掉 = 作息原样，夜里可能只切任务不出手。\n\n【不影响】开了排班书的女仆本就不参与自主战斗（参战上游整体让位），此条对她无效。")
                .translation("config.promaid.combat.forceAllSchedule").define("forceAllSchedule", true);
        COMBAT_AUTO_SWITCH_RESTORE_THREAT_DIST = BUILDER.comment("还原判定威胁半径（格，默认 8）：女仆周围此范围内无敌对生物才算\"威胁消失\"、开始还原计时——独立于响应半径（远处怪不该让女仆一直卡在战斗里回不了岗）；战斗中玩家手动换的任务不会被还原翻回去")
                .translation("config.promaid.combat.autoSwitchRestoreThreatDist").defineInRange("autoSwitchRestoreThreatDist", 8, 2, 32);
        // 早期内部八十四：僵局逃逸——够不着的敌对生物不再让女仆永远卡在战斗任务
        COMBAT_AUTO_SWITCH_STALE = BUILDER.comment("战斗僵局逃逸（秒，默认 60）：威胁仍在还原半径内、但女仆与敌对生物超过这么久没有任何伤害往来（怪卡墙后/玻璃后/传送门里/飞行绕圈等杀不掉也够不着的死局）→ 不再无限等待，按正常安全计时切回原任务；latest.log 搜 auto-combat stale 可查是哪种怪卡住的。0 = 关闭（可能永远卡在战斗任务）")
                .translation("config.promaid.combat.autoSwitchStaleSeconds").defineInRange("autoSwitchStaleSeconds", 60, 0, 3600);
        // 早期内部八十五：动态威胁圈——远程风筝怪不再引发"还原又中箭"反复横跳
        COMBAT_AUTO_SWITCH_EXPAND = BUILDER.comment("动态威胁圈（秒，默认 10）：最近伤害过女仆的敌对生物即使站在还原半径（8 格）之外，只要它还活着、距离不超过 32 格、且这个时间内有过接触，还原判定的威胁圈就自动放大把它包含进来——被远程怪压着打期间保持战斗态还击，不再'刚还原又中箭反复横跳'；怪死/走远/超窗后圈回落。0 = 关闭（只用固定半径）")
                .translation("config.promaid.combat.autoSwitchThreatExpandSeconds").defineInRange("autoSwitchThreatExpandSeconds", 10, 0, 120);
        // 早期内部六百一十九（反馈："近战战斗时由于超出工作范围而被传送回来，然后就这么
        // 来回循环"）：home 模式的工作范围圈在接战期间临时放大到这个值——女仆框架 的
        // SchedulePos.tick 每 40 tick 一次"超出 (int)半径 + 4 格就直接传送回工位"，
        // 追怪的近战女仆被反复拽回原地，仗永远打不完（见 CombatWorkRange 的根因）
        COMBAT_WORK_RANGE = BUILDER.comment("战斗时临时扩圈（格，默认 15，0 = 关闭）：排班/在家模式（home）下女仆的「工作范围」圈在她接战期间临时放大到这个半径——TLM 原版每 40 tick 检查一次「离圈心超过 (半径+4) 格就直接传送回工位」，追怪的近战女仆因此被反复拽回去（追出去→传送回来→再追出去）；本项取 max(本值, 当前半径) 生效，战斗结束自动落回正常的工作范围（威胁消失 / 目标清掉 / 挨打后 5 秒）。想让她追得更远就调大（8~512）")
                .translation("config.promaid.combat.combatWorkRange").defineInRange("combatWorkRange", 15, 0, 512);
        COMBAT_ASSIST_RADIUS = BUILDER.comment("援护半径（格，默认 16，0 = 关闭；借自别人改过的 TLM 1.5.3）：两条一起管——①【援护】她的战斗任务没有目标时，优先把「主人最近的仇人」（最近打主人的人，其次主人最近打的人，都只在 5 秒窗口内）当成目标去帮；②【撒手】她的目标离她**和**主人都超过这个半径时松开目标（追一个已经跑掉的怪正是「追出去→被圈拽回来」的循环源头）。援护对象必须过完整合法性链：她的任务认它是敌人 + 非友军 + 看得见（隔着墙不写目标）+ 在她工作圈内；工作圈随「战斗时临时扩圈」一起放大。0 = 两条一起关（0~64）")
                .translation("config.promaid.combat.assistRadius").defineInRange("assistRadius", 16, 0, 64);
        // 早期内部九百九十一【接敌才接管】：战斗任务在没有敌人时把一切行为还给 女仆框架 原版
        //（跟随模式跟主人、home 模式在家闲逛）；只有接敌（她自己有攻击目标）或本模组的
        // 战斗驱动器真在开她时，链路走位独占才咬住。
        COMBAT_TAKE_OVER_MOVEMENT = BUILDER.comment("接管走位（默认开）：开 = 战斗任务的女仆只有「她自己接上敌」（脑里/身上有活着的攻击目标）或本模组的战斗驱动器正在开她（战术/自保/喂目标/扫帚/空袭/自由飞）时，才由本模组的战斗链路接管她的走位与移动——敌人一清立即交还；没有敌人时行为完全按 TLM 原版来（跟随模式就跟着主人、守家模式在家按自己的节奏活动）。关闭 = 战斗状态下她的走位与移动完全按 TLM 原版来：本模组不再安排战术接近/绕后/跳劈、也不再兜底追怪（喂目标和原地补刀照常；自保/空袭/扫帚等自有功能与「时机举盾」不受影响）")
                .translation("config.promaid.combat.takeOverMovement").define("takeOverMovement", true);
        // 早期内部八百四十：这两条原先只在 mixin 里硬问 isDiy（没有配置项）——开发者要求落成开关
        COMBAT_SWEEP_ALWAYS = BUILDER.comment("平A必横扫（默认开）：她每次平A都触发横扫之刃（没带该附魔时按 50% 攻击力倍率结算），跳劈（真·空中攻击）保持单体暴击不横扫——TLM 原版只在带横扫之刃附魔时才横扫，所以开着的手感与玩家一致。关闭 = 回 TLM 原版（只有带附魔才横扫，空中照扫）")
                .translation("config.promaid.combat.sweepAlways").define("sweepAlways", true);
        COMBAT_ATTACK_THOSE_ATTACKING_US = BUILDER.comment("反击类型判不出的攻击者（默认开）：正在打她/主人、或刚打过我们这一边的生物，即使它的类型在 TLM 的闸门里算「中立/友方」也当敌人打（给 ALEX 的生物这类「扑上来咬人、类型却判不出威胁」的模组生物用；只在它真的在攻击我们的 5 秒窗口内成立，主人/同主女仆/友军照旧不碰）。关闭 = 回 TLM 原版类型闸")
                .translation("config.promaid.combat.attackThoseAttackingUs").define("attackThoseAttackingUs", true);
        // 早期内部八百五十九：免伤总闸 / 宠物免伤 / 建造护盾 / 锄头择物——随 DIY 关
        COMBAT_FRIENDLY_FIRE_GUARD = BUILDER.comment("主人/友军/玩家免伤总闸（默认开）：女仆绝不对主人、同主女仆、友军造成任何伤害（近战/横扫/箭矢/法术/她扔的炸弹/枪械弹丸全覆盖，三层伤害事件都取消并每 2 秒清掉这类仇恨）。其他玩家的伤害跟随「玩家间伤害」(PvP) 游戏规则同步开关：PvP 关着 = 女仆也不能打任何玩家（流弹/爆炸命中队友一并取消）；PvP 开着 = 与主人同队的队友仍免伤。关闭 = 完全回原版伤害关系（主人/友军/玩家照常可能被她打到）")
                .translation("config.promaid.combat.friendlyFireGuard").define("friendlyFireGuard", true);
        COMBAT_PET_IMMUNITY = BUILDER.comment("玩家宠物 / 友方单位免伤（默认开）：名字含「玩家宠物」「主人的宠物」或以「MaidNoAttack」开头、以及任何玩家名下的可驯服宠物 / 模组召唤物 / 女仆（OwnableEntity 有 owner），女仆不对其造成任何伤害并清除这类仇恨。自己与同队队友的单位一律免伤；PvP 关闭时其他玩家的单位也免伤；PvP 开启且不同队按原版可交战。关闭 = 完全回原版（她照常攻击宠物）")
                .translation("config.promaid.combat.petImmunity").define("petImmunity", true);
        COMBAT_BUILD_SHIELD = BUILDER.comment("建造护盾（默认开）：本模组建造任务进行中的女仆免疫“非主人”的一切伤害、任何生物不能把她选为目标；主人的攻击照常结算（反馈“有时候打不中她”）。关闭 = 完全回原版（建造中的她照常被怪打、会被锁定）")
                .translation("config.promaid.combat.buildShield").define("buildShield", true);
        COMBAT_HOE_NOT_WEAPON = BUILDER.comment("锄头不算武器（默认开）：TLM 只要主手物品带攻击属性就当成武器，而锄头带攻击属性 → 她会拿锄头去打架。开着 = 任何锄头都不算武器（不参战、不被自动装备）；关闭 = 回 TLM 原版判定")
                .translation("config.promaid.combat.hoeNotWeapon").define("hoeNotWeapon", true);
        BUILDER.pop();

        // ---- R1225「女仆保养」（配置面板：系统与杂项 → 女仆保养）----
        // 两种「原版只认玩家」的修补手段：经验修补（Player 拾取经验时才跑）、等价交换修复护符
        // （inventoryTick 里第一道闸就是 entity instanceof Player）。女仆两头都不沾，所以补一份。
        // 属于新功能（新能力，不是改动 女仆框架 既有行为）→ 前缀 maidRepair. 进 DIY_KEEP_PREFIX。
        BUILDER.comment("女仆保养（配置面板：系统与杂项 → 女仆保养）")
                .translation("config.promaid.maidRepair").push("maidRepair");
        MISC_MAID_MENDING = BUILDER.comment("经验修补对女仆生效（默认开）：原版 TLM 只在女仆捡到经验球的那一刻，用球里的经验修一件随机装备——攒在她自己经验条里的经验从不参与修补。打开后每 20 tick（1 秒）从她自己的经验条里取经验修装备：1 点经验修 2 点耐久（原版比例），修的是主手 / 副手 / 四件护甲 / 饰品栏上带「经验修补」且掉过耐久的物品。关闭 = 只用原版那一刻")
                .translation("config.promaid.maidRepair.mending").define("mending", true);
        MISC_MAID_MENDING_RATE = BUILDER.comment("经验修补速度（点/次，默认 1）：每 20 tick 最多花她自己几点经验修装备（1 点 = 2 点耐久）。调到 5 = 每秒最多 10 点耐久；调大修得更快、她的经验条掉得也更快")
                .translation("config.promaid.maidRepair.mendingRate")
                .defineInRange("mendingRate", 1, 1, 100);
        MISC_MAID_MENDING_RADIUS = BUILDER.comment("主人补给半径（格，默认 16）：只有这个半径内、主人自己名下的女仆才吃得到「分给女仆的经验」那一份（她自己的经验条不受半径限制）")
                .translation("config.promaid.maidRepair.mendingRadius")
                .defineInRange("mendingRadius", 16.0, 2.0, 64.0);
        MISC_MAID_MENDING_SHARE = BUILDER.comment("分给女仆的经验比例（%，默认 0 = 不扣主人经验）：她自己的经验条不够时，是否再从主人拾取的经验里补给她——最多拿这一次拾取的这么多（多只女仆共用一份，从左到右依次修），只扣真的修掉的那部分。0 = 完全不用主人的经验（默认）；100 = 主人这次拾取的经验全给女仆")
                .translation("config.promaid.maidRepair.mendingShare")
                .defineInRange("mendingShare", 0, 0, 100);
        MISC_MAID_REPAIR_TALISMAN = BUILDER.comment("修复护符对女仆生效（默认开）：她的主手 / 副手 / 背包 / 饰品栏，以及额外容器（装在饰品栏里的精妙背包 / 旅行者背包）里只要有「等价交换」的修复护符（projecte:repair_talisman），就按护符自己的节奏替她修补身上与背包里的可修物品——每次每件 1 点耐久，与原版玩家身上完全一致。没装等价交换 / 她身上没有护符时什么都不发生。关闭 = 回原版：护符只认玩家背包")
                .translation("config.promaid.maidRepair.talisman").define("talisman", true);
        MISC_MAID_REPAIR_TALISMAN_TICKS = BUILDER.comment("修复护符修补间隔（tick，默认 20 = 1 秒）：与等价交换自己的默认节奏一致（ProjectE 配置里也是 20）。调大 = 更慢更省，调小 = 更快")
                .translation("config.promaid.maidRepair.talismanTicks")
                .defineInRange("talismanTicks", 20, 1, 1200);
        MISC_MAID_REPAIR_TALISMAN_BACKPACK = BUILDER.comment("修复护符也修背包（默认开）：开 = 连她背包里的物品一起修（与原版玩家「整份背包都修」同口径）；关 = 只修主手/副手/四件护甲，背包与饰品栏里的东西不动")
                .translation("config.promaid.maidRepair.talismanBackpack").define("talismanBackpack", true);
        BUILDER.pop();

        // ---- 早期内部「扫帚模式」（配置面板：战斗与自保 → 扫帚模式）----
        // 新功能：女仆取出扫帚放出来骑上飞起来，用远程武器打（开火链路整条复用远程空袭）。
        // 默认值刻意"装上就是能用的样子"：总开关开、盘旋 8 格、悬停 2 格、接敌爬升 15 格（早期内部六百八十二）、
        // 平时跟随主人、受活动范围约束（守家女仆不会为了跟主人越界）。
        BUILDER.comment("扫帚模式（配置面板：战斗与自保 → 扫帚模式）").translation("config.promaid.broom").push("broom");
        COMBAT_BROOM_ENABLE = BUILDER.comment("扫帚模式总开关（默认开）：女仆取出扫帚、在脚下放一把并骑上去飞起来，用**远程武器**打（开火链路与远程空袭完全同一套）。关掉它 = 这个任务整段不激活，她原地待命并在头顶报缺件。\n\n【飞行顺序】骑上 → **原地往上抬 1 格悬停**（头顶被顶住就地悬停）→ 没敌人时按下面那条【跟随主人】飞 → 遇到敌人先**向上爬 8 格**（顶住就就地悬停）→ 再绕着敌人盘旋开火。两个高度是代码里的常量（RISE_BLOCKS / CLIMB_BLOCKS）。\n\n【移动速度照搬原版】速度、阻尼、无输入时的衰减全部取自 TLM 给玩家驾驶写的 PlayerBroomControl：水平上限 0.75 格/tick、竖直 0.30（原版跳跃键那一档是 0.5，这里刻意收一半），**只慢不快**\n\n【两条修正】①「坐上去之后原地左右乱晃、被反复拉回、不上升」的根因是**客户端也在驱动扫帚**，与服务端的「取走即清」意图队列抢同一份数据（原版 travelRidden 是从 isControlledByLocalInstance 那一侧才施加位移的，我们漏了这道闸）；现在只让服务端驱动。②她坐在椅子/别的载具上时原来的 startRiding 恒失败（原版要求「当前不是乘客」），现在走 force 骑乘把她换过来。\n\n【排查留痕】日志搜「扫帚模式」和「扫帚接管」：取出扫帚骑上（这把是我们放的）、扫帚接管（服务端真的开始驱动）、爬升到位 与 头顶被顶住（带起止高度与「整段只抬了几格」）、想飞却没骑上扫帚（骑不上时不再静默）。你自己骑在这把扫帚上时她只开火、不接管飞行，日志写「玩家在驾驶这把扫帚」")
                .translation("config.promaid.broom.enable").define("enable", true);
        COMBAT_BROOM_RANGE = BUILDER.comment("战斗盘旋的站立距离（格，默认 8）：她绕着目标转圈时保持的水平距离。原版凋灵是近战 boss，它的距离只有「碰撞箱大小」（贴脸）；她拿的是远程武器，必须把距离拉开才有输出窗口（1~32）\n\n【这个数现在是「区间的近端」而不是固定值】接敌后她的盘旋半径在这个数与下面「离敌最远距离」之间**随机缓动**（每只女仆各不相同、每 4 秒重掷一次），所以两只一起上也不会落在同一个圆上被一条射线串到。实际区间 = [min(最远距离, 本值 × 0.75), 最远距离]")
                .translation("config.promaid.broom.range").defineInRange("range", 8.0, 1.0, 32.0);
        COMBAT_BROOM_ORBIT_MAX = BUILDER.comment("锁敌之后离敌的最远距离（格，默认 10，1~48）：她绕着目标打的时候**不会被拉出这个半径之外**（越过它径向修正会加倍往回带）。\n\n它同时是随机环绕区间的**顶点**——盘旋半径在 [min(本值, 站立距离 × 0.75), 本值] 里缓动。默认 10 = 站立距离 8 的 1.25 倍，所以均值仍落在 8 上，只是半径会在 6~10 之间飘、每只女仆还不一样。\n\n调小它 = 把她整体拉近并收紧随机范围（越近越容易被近战摸到，但越不容易被\"串\"）；调大它 = 允许她在更宽的一圈里机动（远程更安全，但枪械命中率会随距离下降）。日志搜「随机环绕」看每一轮实际抽到的半径与旋向")
                .translation("config.promaid.broom.orbitMax").defineInRange("orbitMax", 10.0, 1.0, 48.0);
        COMBAT_BROOM_MIN_STANDOFF = BUILDER.comment("锁敌之后离敌的**最小距离**（格，默认 6，1~32）：接敌后她绕圈时**绝不会**比这个距离更近——近战怪摸不到她，才有稳定的远程输出窗口。\n\n【它管什么】盘旋半径的**近端**取 max(基础盘旋距离 × 0.75, 本值)：随机环绕只发生在这条线之外；这条下限独立存在，不受「离敌最远距离」拖动。\n\n【怎么调】调大 = 她离得更远、更安全，但枪械/弹道的命中率会随距离下降、也可能超出某些武器的射程；调小 = 更贴脸（1 格会让她几乎贴着怪，不建议）。近端被本值顶到超过「离敌最远距离」时以「离敌最远距离」为准（区间不会倒挂）。")
                .translation("config.promaid.broom.minStandoff").defineInRange("minStandoff", 6.0, 1.0, 32.0);
        COMBAT_BROOM_HOVER = BUILDER.comment("悬停高度（格，默认 2，相对目标脚底）：她比目标高出的格数。调太高会够不到地面怪（弹道与射程都会跟着变苛刻），0 = 与目标同高（0~16）")
                .translation("config.promaid.broom.hover").defineInRange("hover", 2.0, 0.0, 16.0);
        COMBAT_BROOM_CLIMB = BUILDER.comment("接敌爬升高度（格，默认 12，2~32）：遇到敌人时先爬到**它上方**这么多格，再开始绕着它盘旋。这一个数字同时决定**这一场遭遇的盘旋高度**（爬完就一直保持在那个高度打，打完/丢目标才作废），所以它既是\"爬多高\"也是\"在敌上多高打\"。\n\n【会和别的数字打架吗】不会：盘旋那一条（上面「悬停高度」）只在\"这一场遭遇还没爬完\"时兜底，爬到位那一刻就用爬升的实际高度覆盖它。头顶被方块顶住时按**实际抬到的高度**记（但绝不低于「悬停高度」），所以低天花板地形不会为了够 12 格一直往上顶。")
                .translation("config.promaid.broom.climb").defineInRange("climb", 12.0, 2.0, 32.0);
        COMBAT_BROOM_FOLLOW = BUILDER.comment("平时（没有敌人时）跟随主人（默认开）：她悬停在主人身边（水平约 3.5 格、高 2 格）跟着飞；关掉则原地悬停待命，只在接敌时才动。\n\n【要不要起飞去跟，判定与「飞行跟随」同款】直接复用飞行跟随那一对【起手距离 / 收手距离】（默认 25 / 5，见 [flightFollow] 小节）：主人远过起手距离才飞过去，进到收手距离内就停下悬停——中间那段是迟滞带，避免她在阈值上「动一下停一下」。想更黏人就调小起手距离（那一条同时管飞行跟随，两边口径只有一处）。\n\n【与飞行跟随的区别只剩谁来飞】那边要鞘翅 + 烟花且默认关（会烧料、磨耐久）；这边是扫帚、没有耐久，所以默认开")
                .translation("config.promaid.broom.follow").define("follow", true);
        COMBAT_BROOM_CLAMP_HOME = BUILDER.comment("受「守家/工作区」活动范围约束 + 沿工作范围盘旋（默认开）：她骑上扫帚后 TLM 自身的范围约束整条失效（她是乘客，canBrainMoving 为 false），所以「守家」这件事由本模组自己把关——① 平时（没有敌人）她**沿着「工作范围」那个圈的边缘慢慢盘旋巡逻**，直到接敌，而不是跟着主人跑；② 所有飞行目标点都夹进活动范围内，敌人在圈外就不追。关掉 = 自由飞：平时跟主人、为了追怪/跟主人可以越界")
                .translation("config.promaid.broom.clampHome").define("clampHome", true);
        COMBAT_BROOM_HOME_ALT = BUILDER.comment("守家盘旋高度（格，离地，默认 8，1~32）：开着「守家时绕工作范围盘旋」时，她巡逻的目标高度 = **她脚下那块地之上这么多格**。想要的高度被天花板顶住就取放得下的最高一格，一格都放不下就留在原高度（绝不硬顶）。\n\n【这个数是\"巡逻高度\"，躲建筑只是暂时偏离】躲建筑时只暂时调整高度，之后要回到这场巡逻的启动高度、越躲越高是不允许的。两处配套：① 脚下**找不到地面**时（虚空 / 她比地形高出 24 格以上）目标高度取\"这场巡逻的高度记忆\"，**只降不升**；② 卡墙脱困挑空气格时也**不许超过目标高度 +3 格**。\n\n【为什么不复用「接敌爬升高度」】那个数是\"相对敌人\"（没有敌人时根本没有那个参照物），这个数是\"离地\"，两个参照系不同；合成一个数只会让其中一边永远不对。\n\n【只影响哪一档】只影响**守家巡逻**（平时没有敌人、且工作在范围内）；接敌照旧走「接敌爬升高度」，跟主人照旧是\"主人上方 2 格\"（同样过了那道安全高度判据）。")
                .translation("config.promaid.broom.homeAlt").defineInRange("homeAlt", 8.0, 1.0, 32.0);
        COMBAT_BROOM_FOLLOW_START = BUILDER.comment("扫帚·跟随起手距离（格，默认 6，2~128）：主人比她远过这个 3D 距离，她（平时没有敌人时）才飞过去跟；更近就原地悬停——扫帚没有耐久，但\"主人挪一步她也动一下\"看着烦，所以留一条迟滞。这一对**只管扫帚模式**（「移动与行为 → 飞行跟随」那一对只管鞘翅飞行跟随，两边互不影响）\n\n【默认 6 是这么定的】扫帚不烧料、不磨耐久、撞了也能靠「卡墙脱困」钻出来，所以不需要鞘翅那条 25 格的远距离迟滞——默认 **6** 就是贴着你飞（她的跟随点本身在你身后 3.5 格、高 2 格）。**旧存档里写死的值优先**，想跟着新默认走就把这两行改掉或删掉重开。\n\n【刻意不加\"视线被挡就不起飞\"那道判定】鞘翅那条的退路是**改走路**，而扫帚链路没有这条退路（加了她只会在墙后原地悬停、而你越走越远）；\"被挡住\"已经有解：下面的「卡墙脱困」会先飘到最近的空气格再续链路。")
                .translation("config.promaid.broom.followStart").defineInRange("followStart", 6.0, 2.0, 128.0);
        COMBAT_BROOM_FOLLOW_END = BUILDER.comment("扫帚·跟随收手距离（格，默认 3，1~64）：主人进到这么近（3D 距离）就中断这一趟、原地悬停。**必须比起手距离小**——写成大于等于起手距离时她会\"一起飞就收手\"、一次都飞不起来，所以本模组会自动把它压到「起手距离 − 1」以内（面板/日志里生效的那个值才是实际值）\n\n【默认 5 → 3】跟起手距离一起改（6 / 3 这一对的本意是\"一直贴着你飞\"：她的跟随点在你身后 3.5 格、高 2 格，3D 距离约 4.0 格，所以进不到 3 格以内 = 一直跟着；你停下来她才悬停在你旁边）。")
                .translation("config.promaid.broom.followEnd").defineInRange("followEnd", 3.0, 1.0, 64.0);
        COMBAT_BROOM_UNSTICK = BUILDER.comment("卡墙脱困（默认开）：她朝目标直飞、被方块顶住原地不动超过 0.6 秒时，**先飘到最近的空气格**（只挑让她离目标更近、且上下两格都空的那个），到了再接着飞原来的链路。关掉 = 一直顶着墙飞。日志搜「扫帚卡墙」")
                .translation("config.promaid.broom.unstick").define("unstick", true);
        COMBAT_BROOM_IDLE_LAND = BUILDER.comment("扫帚待命落地（默认开）：扫帚模式里\"没有敌人、也没在跟主人这一趟\"那一档（起飞抬 1 格之后、打完一仗之后、主人在别的维度/跟随关着时）**降回地面待命**，而不是原地挂在半空。做法：顺着她脚下探地（最多 24 格），找到就降到\"地面之上 1.6 格\"；**探不到地就照旧原地悬停，绝不往下扎**（虚空 / 她比地形高出 24 格以上）；已经贴地时也照旧悬停（不再上下抖）。**接敌与跟随一个字都不受影响**（那两档在它前面）；主人自己飞在天上时也不落地（那时贴着他悬停才是对的）。关掉 = 原地悬停，可能一直挂在半空。日志搜「待命 → 降回地面」")
                .translation("config.promaid.broom.idleLand").define("idleLand", true);

        COMBAT_BROOM_RECALL_DISTANCE = BUILDER.comment("扫帚牵引绳（格，默认 100，0=关闭）：她骑在扫帚上离【参照点】超过这么多格（3D 距离算，所以「飞太高」本身也会触发）就立刻把**她和扫帚一起**传送回参照点，免得飞太远回不来。0 = 关闭。参照点是【非守家=你；守家(home)=她的工作区圈心】（守家时你走多远都不再把她拽走，拉回来的是家/岗位）。与「空袭牵引绳」同一套口径，只是这条会把扫帚一起搬过来（落地后她仍骑在原扫帚上）；她已经落地时不管（那种近距离交给「同维度远距拉回」那套更保守的规则）\n\n【巡逻航迹】她正沿巡逻轨道飞时，这条牵引绳**整体不生效**——巡逻期间不做任何距离判据；口径与「巡逻跳过工作圈夹取」同源（都问 PatrolFlight.effective）。")
                .translation("config.promaid.broom.recallDistance").defineInRange("recallDistance", 100, 0, 10000);
        COMBAT_FLIGHT_PATH = BUILDER.comment("飞行绕路寻路（默认开，扫帚 / 直升机）：点「飞过去」后若从她到目标点的直线被方块挡住，先按她的身位（扫帚 0.6×1.5、直升机更宽）在三维里找一条绕得过去的路，再拆成几个拐点逐段喂给现有的飞行驱动。直线本来就通时一个节点都不算，行为与原来完全一致。\n\n【管哪几种】只接「航图 → 飞过去」这条显式命令（含玩家同乘扫帚时由她代驾那一趟），覆盖扫帚、直升机与鞘翅。扫帚/直升机按拐点逐段飞；鞘翅有速度/俯仰物理，不要求贴着折线，只按「到点即前往下一个节点」推进（捕获半径更大）。巡逻航迹、接敌、跟随一个字节不改。\n\n【算不出来怎么办】照旧按直线飞，并在聊天栏告诉她主人「找不到绕得过去的路」；日志搜「飞行绕路」。搜索有 2 万节点与 60 毫秒双预算，不会把服务器卡住。\n\n【已知边界】危险方块（岩浆/火）不参与寻路判定，仍由飞行链路原有的「危险避让」每拍兜底；未加载的区块按可通行处理，免得远处的目标被误判成无路。")
                .translation("config.promaid.broom.flightPath").define("flightPath", true);
        // ---- 早期内部「巡逻航迹」（配置面板：物品 → 巡逻航图；R1149 从扫帚页独立）----
        COMBAT_PATROL_ENABLE = BUILDER.comment("巡逻航迹总开关（默认开）：扫帚模式 **+ 在家模式** 下，若她身上绑了一条**已连接（闭环）**的航迹，她就沿那条航迹飞，**替代**原本「沿工作范围那个圈盘旋」的守家行为。\n\n【怎么用】拿「巡逻航图」（纸 + 指南针 + 墨囊）：**右键**开界面 → 点「＋ 创建一个轨道」→ 进它的管理页把女仆绑上、点「开始标记」→ 退出界面后**鼠标中键**（不用潜行；空中地面都行）在你站/飞的位置记一个标记 → 再**右键**回界面点「连接」把首尾接成闭环。**连接没有任何门槛**（原来的点数/坡度/自交/半径/挡路方块判据全部只作为 ⚠ 提醒，触犯了也照样连上，后果由玩家自己负责）。然后她的任务切成「扫帚模式」、开着在家模式即可；巡逻期间她**不受扫帚牵引绳影响**。\n\n【敌人怎么办】有敌人时**仍然先接敌**（爬升 → 绕圈/轰炸），敌人消失后自己回到航迹——这是相位顺序白捡的，不需要额外配置。\n\n【为什么与 home 绑在一起】巡逻相当于替代了原来 home 模式下的守家盘旋，所以只对 home 模式下的扫帚模式女仆生效。关掉这一项 = 绑了的航迹不起作用，扫帚模式回到原本的守家盘旋。\n\n【删掉轨道会怎样】删掉一条轨道 = **绑着它的女仆一并作废、回到默认状态**（回到原本的守家盘旋 / 跟随 / 悬停），不用你一只只手动解绑；她此刻不在场（区块未加载）也不要紧，等她下次被载入时同样自行失效（作废是**落盘**的：删一条轨道会在全服记一笔 id，见 PatrolRevocation）。\n\n【排查】日志搜「扫帚巡逻」；命令 /maid_smart broom_patrol status 看生效与否。")
                .translation("config.promaid.patrol.enable").define("patrolEnable", true);
        COMBAT_PATROL_CLEARANCE = BUILDER.comment("新建航迹的默认净空半径（格，默认 1.5，0.5~6.0）：航迹每个采样点周围要留出这么多空隙——「连接」时沿曲线密采样逐点查方块，有阻挡或危险方块（岩浆/火/仙人掌…）只给一句**黄色提示**（**不再**导致连接失败，飞的时候她会让一让）。它同时是「两段航线贴太近」那项提醒的阈值来源（贴得比 2× 本值还近就提醒）。\n\n每条航迹自己存一份（打点当时的值），改这一项只影响**之后新建**的航迹。调大 = 更早开始抬升（空中走廊更宽），调小 = 更贴着障碍走。\n\n【为什么还要查障碍】查的是**曲线上**的密采样点，不是只看标记：两个标记本身都在空气里，它们之间完全可能穿进山体。查到只提示，不作为门槛——交给女仆自己的寻路去绕。")
                .translation("config.promaid.patrol.clearance").defineInRange("clearance", 1.5, 0.5, 6.0);
        COMBAT_PATROL_MAX_RADIUS = BUILDER.comment("巡逻航迹最大水平半径（格，默认 128，16~512，0=不限制）：连接/绑定时航迹的水平包围盒半径超过它**只给一句提醒**（不再拒绝——强制连接，后果由玩家自己负责，原来那些门禁只作为提醒）。它原来的用途是防一条横跨几百格的航线让她飞出你找得着的范围（每只女仆自带 2 区块、随她移动的区块票，不预载整条航迹）——现在超限的后果由玩家自己承担。")
                .translation("config.promaid.patrol.maxRadius").defineInRange("maxRadius", 128, 0, 512);
        COMBAT_PATROL_SLOW_HALF = BUILDER.comment("减速区半径（格，默认 5.0，1.0~16.0）：在「轨道管理 → 标记管理」里把某个标记设为减速点后，她飞进以该点为中心、三轴各 ±本值 的立方体就减速。默认 5 = 10×10×10；调大 = 减速带更宽（例如 8 = 16×16×16），调小 = 只在点附近收一下。改这一项对已有轨道立即生效（不写入轨道存档），正在巡逻的女仆下一拍就按新范围判定。只在「绑了这条轨道 + 正在巡逻」时计算；接敌、跟随、鞘翅飞行都不减速。世界里的琥珀色范围框按本值实时绘制。")
                .translation("config.promaid.patrol.slowHalf").defineInRange("slowHalf", 5.0, 1.0, 16.0);
        COMBAT_PATROL_SLOW_SCALE = BUILDER.comment("减速程度（速度倍率，默认 0.1，0.05~1.0）：进减速区后巡航速度乘以本值。默认 0.1 = 降到十分之一；0.5 = 只减一半；1.0 = 不减速（范围框还在，但等于关掉减速效果）。改这一项立即生效——正在减速区里巡逻的女仆下一拍就按新值走，不需要重新绑定或重进世界；不写入轨道存档。只在「绑了这条轨道 + 正在巡逻」时计算；接敌、跟随、鞘翅飞行都不减速。")
                .translation("config.promaid.patrol.slowScale").defineInRange("slowScale", 0.1, 0.05, 1.0);
        // 早期内部六百八十二：上面「接敌爬升高度」默认 10 → 15 的一次性迁移标记。
        // 【为什么用标记，而不是"值 == 10 就迁"】老档 toml 里都写着 10，只凭值分不出
        // "旧默认留下的"和"玩家自己就要 10"——用标记钉死只迁一次，之后玩家想写回 10 随便写。
        BROOM_CLIMB_MIGRATED = INTERNAL.comment("内部标记：扫帚接敌爬升高度默认迁移（10→15）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.broom.climbMigrated").define("climbMigrated", false);
        // 早期内部六百八十六：同一项**第二次**改默认（15 → 12）的一次性标记。
        // 【为什么必须换一个新标记】上面那个在老档里早就落盘为 true（都迁过一回了），复用它
        // 等于"已经迁过了" → 一个字节都不会动。判据与 682 同款：**只有还停在旧默认 15 的档**才搬，
        // 玩家自己调过的值一律不碰。
        BROOM_CLIMB_12_MIGRATED = INTERNAL.comment("内部标记：扫帚接敌爬升高度默认迁移（15→12）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.broom.climb12Migrated").define("climb12Migrated", false);
        // TD-08（早期内部八百八十二）：巡逻总开关原先 `.define("enable")` 与扫帚总开关**撞同一个 TOML 路径
        // broom.enable**——NeoForge 同 Forge，后定义者覆盖前者，两个控件实为同一个值（check_preset 的
        // WARN 就是它）。现拆到 broom.patrolEnable；老档在 ProMaidMod 的迁移里把撞键那个值原样搬过来。
        PATROL_ENABLE_MIGRATED = INTERNAL.comment("内部标记：巡逻总开关从撞键的 broom.enable 拆到 broom.patrolEnable 是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.patrol.enableMigrated").define("patrolEnableMigrated", false);
        // 【早期内部七百二十七·点1】airAlt 语义变更（"爬到敌上 15 格" → "离地 3 格"）的一次性迁移标记。
        // 见字段声明处；判据同扫帚那两次：只有还停在旧默认 15 的档才搬。
        AIR_ALT_MIGRATED = INTERNAL.comment("内部标记：骑飞行载具的悬停高度语义变更迁移（离敌 15→离地 3）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.ride.airAltMigrated").define("airAltMigrated", false);
        ORBIT_RADIUS_MIGRATED = INTERNAL.comment("内部标记：骑飞行载具盘旋半径默认迁移（6→4）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.ride.orbitRadiusMigrated").define("orbitRadiusMigrated", false);
        // 【早期内部九百八十九】TNT 追踪时长默认 10 → 20（0.5 秒 → 1 秒）：老档里留着 10 的档要搬
        // （"追踪时间不够、TNT 扔偏"）。判据同款：只搬**还停在旧默认 10** 的档，自己调过的不碰。
        TNT_TRACK_20_MIGRATED = INTERNAL.comment("内部标记：TNT 追踪时长默认迁移（10→20）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.bombing.tntTrack20Migrated").define("tntTrack20Migrated", false);
        // 【早期内部九百九十九】矿表/木材表补"标签行"（`#forge:ores` / `#c:ores` / `#minecraft:logs` /
        // `#minecraft:bamboo_blocks`）：老 toml 里只有逐块名单，带标签的模组矿 / 模组原木不认识。
        // 只补默认那两对；表里已有任何 `#` 行的档一概不动。
        MINE_WOOD_TAGLINES_MIGRATED = INTERNAL.comment("内部标记：矿表/木材表补标签行（默认那两对）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.mine.tableTaglinesMigrated").define("tableTaglinesMigrated", false);
        // 【早期内部九百九十八】滑翔类盘旋加高默认 30 → 60：老档 toml 里落着 30（上一版默认）——
        // 不迁的话"默认 60"对老档不生效。只搬**还停在 30** 的档，自己调过的不碰。
        FIXEDWING_ALT_60_MIGRATED = INTERNAL.comment("内部标记：滑翔类盘旋加高默认迁移（30→60）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.ride.fixedWingAlt60Migrated").define("fixedWingAlt60Migrated", false);
        // R1049：记忆长度默认值整体上调（段落上限 64→128、注入条数 3→5、单条消息 200→600、
        // 投影上限 600→1200）。老 toml 里写着旧默认，只改声明对老档无效，故用一次性标记迁一次；
        // 只搬**还停在旧默认**的键，玩家自己调过的一律不碰。
        MEMORY_LENGTH_MIGRATED = INTERNAL.comment("内部标记：记忆长度默认值上调（64→128、3→5、200→600、600→1200）是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.memory.lengthMigrated").define("memoryLengthMigrated", false);
        BUILDER.pop();

        // ---- 早期内部七百〇三「接敌机动」（配置面板：战斗与自保 → 接敌机动）----
        //
        //
        //
        //
        //
        // 单独成段（不塞进 [broom] / [airRaid]）：它管的是**两条链路共有**的一件事
        // （扫帚接敌 + 鞘翅空袭），塞进任一边都会让另一边的人找不到。
        BUILDER.comment("接敌机动（配置面板：战斗与自保 → 接敌机动）").translation("config.promaid.maneuver").push("maneuver");
        COMBAT_MANEUVER_ENABLE = BUILDER.comment("接敌机动·总开关（默认开）：接敌后每只女仆**每场遭遇各抽一种飞行方式**，而不是所有女仆都只会绕圈。\n\n【五种机动（参考现代空战战术命名）】① 环绕（基线与并列第一，占 24%——半径/旋向/快慢照旧由随机环绕那套管，而且**旋向每 8 秒会随机掉头**，见下）；② 蛇形 WEAVE（24%：一边绕一边径向进出 ±22%，敌人算不准她下一拍在几格外）；③ 高悠悠 YOYO（18%：高度做慢波、**高处转得慢低处转得快**——真实 yo-yo 拿速度换高度那一套）；④ 脱离再进 EXTEND（17%：周期性拉到最外圈再切回来，\"输出\"与\"退出去喘一口\"交替，最省血）；⑤ 8 字横切 FIGURE8（17%：每隔 4 秒翻一次旋向，在敌人正面来回横穿）。\n\n【每 20 秒换一种】同一场遭遇里每满 20 秒重抽一次，且**保证与上一段不同**——避免长时间打 boss 时一直用同一种。\n\n【环绕的旋向每 8 秒随机掉头】每 8 秒对半概率决定\"继续原方向 / 翻过来\"；掉头只改角速度符号、位置连续（不是瞬移）。\n\n【抽签是稳定的】由「女仆 UUID + 这是她第几场遭遇」派生：同一份存档重放出来还是同一种，而她**下一场会换一种**（不是一辈子只打一种）；同场多只女仆各抽各的，所以不会再出现\"一群人在转同一个圈\"。\n\n【两条硬保证】① 高度只加不减——「基础比敌人高多少格」在任何机动下都成立（高悠悠只会更高）；② 半径倍率与角速度倍率都在 ±20% 以内，而且最终的半径仍由调用方夹进 [离敌最近距离, 离敌最远距离]，所以\"随机\"绝不会变成\"越飞越远\"或\"贴脸\"。\n\n关掉 = 永远环绕（半径 / 旋向 / 快慢的随机照旧保留）。日志搜「接敌机动」看每只女仆抽到了哪一种")
                .translation("config.promaid.maneuver.enable").define("enable", true);
        COMBAT_MANEUVER_YOYO_AMP = BUILDER.comment("高悠悠高度幅度（格，默认 4，0~16）：「高悠悠」这一种机动在**你设的基础盘旋高度之上**再多爬这么多格（0 = 这一档退化成普通环绕）。\n\n【它绝不会把她压到基准高度以下】幅度是**加**在基础高度上的（0~幅度 的慢波），所以「基础比敌人高多少格」这条口径一个字节不动。配套的角速度关系也照真实物理：波峰（最高处）转得最慢（0.75 倍），波谷回到原速——那是拿速度换高度")
                .translation("config.promaid.maneuver.yoyoAmp").defineInRange("yoyoAmp", 4.0, 0.0, 16.0);
        COMBAT_AIR_SEPARATION = BUILDER.comment("空袭·空中防叠罗汉（默认开）：多只女仆同时接同一个敌人时，鞘翅空袭（近战 / 远程）原本**一点分离机制都没有**——远程空袭的盘旋半径虽已各自随机，但起点没有错开；近战空袭更直接：\"背离敌人抬头爬升\"那 1.5 秒她们飞的是**同一条直线**。\n\n【打开后做两件事】① 远程空袭的盘旋半径各自带一份**稳定的偏置**；② 近战空袭的**爬升方位**各自偏十几度——俯冲那一记的瞄准一个字不改（偏置只作用在不需要精度的爬升段）。\n\n【与扫帚那条的关系】扫帚链路本来就有一套（相位错开 + 邻近互斥），这一条是**补上鞘翅这边缺的那一半**。关掉 = 她们可能叠在一条线上，敌人一条射线串两只。")
                .translation("config.promaid.airSeparation").define("airSeparation", true);
        COMBAT_AIR_SEPARATION_RADIUS = BUILDER.comment("空袭·半径偏置强度（格，默认 2.0，0~8）：空袭防叠罗汉给每只女仆的盘旋半径各自加减这么多格——它只把她们的圈叉开，最终半径仍夹在「离敌最近距离」与「离敌最远距离」之间（那条硬上界由调用方夹取，本值改不动它）。0 = 半径不错开（只保留近战爬升方位的错开）")
                .translation("config.promaid.airSeparationRadius").defineInRange("airSeparationRadius", 2.0, 0.0, 8.0);
        BUILDER.pop();

        // ---- 早期内部「武装拴绳」（配置面板：战斗与自保 → 扫帚模式板块末尾）----
        // ---- 早期内部「武装拴绳」（配置面板：移动与行为 → 武装拴绳（二号位）；早期内部六百七十五 起
        //      从「扫帚模式」那一页里独立出来成板块——
        //
        BUILDER.comment("武装拴绳（直升机二号位；配置面板：移动与行为 → 武装拴绳（二号位））").translation("config.promaid.tether").push("tether");
        COMBAT_TETHER_ENABLE = BUILDER.comment("武装拴绳总开关（默认开）：手持武装拴绳右击【飞行中的】女仆，把自己挂到她下方（像武装直升机的二号位枪手；**在扫帚上右击她 = 换到二号位**，绑定态右击 = 坐回扫帚驾驶位）——她照常飞、照常用远程武器开火，你也一样；再右击一次（或按潜跳）解除。**地面不再自动解除**（「绳子不会自己断」）；**她不替你定高度、也不替你定座位**（拴着的时候她只原地悬停、一个高度数字都不写，接敌照旧；她站在地上时改成水平拉开并肩站，不再和你建模重叠）；只有落水超过 0.6 秒会把你放下（溺水是致命的）；解除瞬间人在空中给 5 秒摔伤豁免；挂着时卡墙/挤墙伤全免。\n\n【也能拴到骑乘的载具上】她此刻骑着直升机 / 龙 / 陆行坐骑等载具时：①同样能拴上（右击她本人、或右键她骑的那台载具都认）；②吊挂的**锚点是那台载具**（吊在直升机下面才是二号位，吊在坐在机舱里的她下面会被机壳夹住）；③**不占载具的驾驶位**——玩家仍是「她本人」的乘客，载具怎么飞、谁在开，一个字节都不改；④玩家本来也坐在那台载具上时，抓一下绳子就先下载具、再吊到她下面。\n\n【规则】只认主人；一只女仆同时只挂一人；扫帚模式必须她已经飞在空中（地面挂着会把人拖进地里），空袭模式（flight_combat / flight_ranged）随时可挂；绑定后**空袭不再改她的高度**（她照常自己爬升/俯冲，绳子只负责把你吊在下面），扫帚仍是原地悬停（不再绕着你转圈），接敌照旧；挂着期间你和女仆同款免摔落/卡墙/挤墙/撞墙伤。她本人对你的伤害本来就被「主人/友军免伤总闸」拦着，挂多紧都不会被她自己打中。\n\n【其他细节】①坐在扫帚上右击能正确切到绑定模式（换座态准星前方没有实体，右击走的是 RightClickItem）；②空袭档多一档**牵绳**——绑定空袭模式的女仆时她还没起飞就**先不挂人**，你自由活动、她跟着走（原版拴绳观感），她真起飞才把你挂到二号位，落地满 2 秒再放下来；③挂在下面时被她的模型挡视野 → 改成**渲染层面**解决：只对你（挂着的那位）+第一人称把她画成半透明，透明度见下一项。\n\n【二号位开火】挂着时照常射击（弓/弩/枪械都行）——她打她的目标，你打你瞄的，各自独立。合成：拴绳 + 铁锭×2。日志搜「武装拴绳」")
                .translation("config.promaid.tether.enable").define("enable", true);
        COMBAT_TETHER_LEASH_STEER = BUILDER.comment("二号位·悬挂时用武装拴绳操控方向（默认开，仅空袭档）：挂在她下方时，若她此刻没有目标（丢锁敌、或本来就没敌人），把手里那根武装拴绳举着——**你看哪儿她就往哪儿飞**（水平跟你的朝向、高低跟你的俯仰，抬头=爬升、低头=下降）。\n\n【为什么要有它】\"有的时候玩家行为再加上女仆自身的冲锋行为等各方面叠加，会导致女仆一口气直接飞到天上300多格。然后导致女仆飞在空中直接失去索敌，而玩家只能任由其在空中自由滑行，一点办法都没有。扫帚模式可以因为玩家可以接管扫帚而进行补救。\"——扫帚能接管是因为玩家骑在扫帚上，空袭档的补救手段就是这条：把绳子当操纵杆。\n\n【边界】只在**她没目标**时生效（有敌人时方向归她的空袭链路，绳子不抢手）；只在空袭档生效（扫帚档玩家本来就在驾驶位）；**必须手持武装拴绳**（不在手上 = 只悬停，不会误触）。")
                .translation("config.promaid.combat.tetherLeashSteer").define("tetherLeashSteer", true);
        COMBAT_TETHER_HANG = BUILDER.comment("悬挂距离（格，默认 2.6，0.5~6.0）：玩家脚底到女仆脚底的垂直距离，也就是那根「不会断」的绳子的长度（**她站在地上/贴着地形时改成「水平拉开这么远」**——平时待命没有起飞时，两个建模并排站着会完全重叠，像被拴着伴走）。默认 2.6 = 她的脚底高过你的视线（眼高约 1.62 格），前方视野让开；调小 = 人贴在她身上（1.8 以下两个碰撞箱会重叠），调大 = 吊得更低（更像吊机）。定位是平滑滑变的，不会上下横跳")
                .translation("config.promaid.tether.hang").defineInRange("hang", 2.6, 0.5, 6.0);
        COMBAT_TETHER_GHOST_ALPHA = BUILDER.comment("【第一人称下的透明度】（默认 0.1，0.0~1.0；**设 1.0 = 关掉这个功能**，照旧不透明）。\n\n【生效范围有两档】① **你挂着的那只女仆**（吊在她下面 / 骑着她，空袭档与扫帚档都算）；② **你骑的那把扫帚本体**（自己驾驶扫帚时扫帚模型就在视野里；吊在骑扫帚的女仆下面时也算）。都只对**你的第一人称**生效（第三人称、别的玩家、别人骑别的女仆/扫帚一律不动）。实现是把她的渲染类型换成原版「幽灵渲染」那一档（itemEntityTranslucentCull，同贴图）+ 顶点 alpha 乘这个系数——只压 alpha 没用，cutout 那一档**根本没开混合**。她的模型本体与各图层一起变半透明，绳子照旧画。纯客户端，服务端不用改；异常时按不透明走，绝不因为渲染崩游戏")
                .translation("config.promaid.tether.ghostAlpha").defineInRange("ghostAlpha", 0.1, 0.0, 1.0);
        COMBAT_TETHER_GLOW_MARK = BUILDER.comment("【金色描边标记】（默认开）。\n\n用的是原版自己的「发光标记」（写共享标志位，同光灵箭、穿墙可见的描边），描边颜色由客户端改成金色；只对**牵绳档**（她还没起飞、你牵着走）生效，她**正式起飞**（挂到二号位）那一刻就撤掉。\n\n【为什么要有这个开关】它会让女仆发光，联机/录像时可能有人不想要这一层；关掉 = 完全不发光（连标记位都不写），挂载本身一切照旧。\n\n【魂符收放的残留已修】收进魂符再放出来时，这个标记（连同发光位）会跟着女仆的 NBT 一起被保存、但拴绳关系不会——于是会出现\"边框还在、效果却没了\"。现在女仆**重新入世界**（魂符放出的最后一步 / 区块重载 / 跨维度）就会当场清掉残留标记，见 GunnerTetherManager.onMaidJoin。")
                .translation("config.promaid.tether.glowMark").define("glowMark", true);
        COMBAT_TETHER_BROOM_EXTRA = BUILDER.comment("【扫帚档的额外下沉】（格，默认 0.3，0.0~2.0）。\n\n扫帚模式下她是**骑在扫帚上**的，而扫帚模型比她的脚底还低——只按「悬挂距离」吊在你下面时，你的人和扫帚会叠在一起。这一项就是在悬挂距离之上**再往下让这么多**（只在扫帚档生效：任务在扫帚模式、或她此刻正骑着世界里的扫帚）。0 = 关掉这个补偿。")
                .translation("config.promaid.tether.broomExtra").defineInRange("broomExtra", 0.3, 0.0, 2.0);
        COMBAT_TETHER_MACE_SMASH = BUILDER.comment("【二号位重锤猛击】（默认开，**1.21.1 专属**：重锤是 1.21 才有的东西，1.20.1 那边没有这一项）。\n\n【为什么原来吃不到】重锤的下落加成全部读 fallDistance 这一个字段（MaceItem.canSmashAttack = fallDistance > 1.5 && !isFallFlying()，伤害再按 4f / 12+2(f-3) / 22+(f-8) 三段算），而这个字段只在 Entity.move → Entity.checkFallDamage 里累加——**乘客不走 move**（rideTick 先清零速度，再由载具的 positionRider 直接 setPos，我们的悬挂定位也是这么做的），所以吊在她下面的你 fallDistance 恒为 0，一锤都砸不出猛击。\n\n【只对空袭那一档生效】**近战空袭驮着你俯冲时照旧按下落算**，而**扫帚档一个字都不记**——扫帚是运输、不是俯冲，挂着扫帚平飞慢慢降两三格不该换来一记猛击。扫帚档也不会打「重锤门 玩家=」那一行。\n\n【现在怎么算】既然动的是她，就按**你的实际下降**替你记一份：她这一段俯冲下落了多少格，你的这一锤就按多少格算（原版那套音效、周围击退、增伤全都会自己跑通）。一次下落只换一锤（取用即清零，同原版猛击成功后 resetFallDistance）；悬停/慢降不计（单次 2 tick 采样下降不足 0.2 格 = 0.1 格/tick 就把累计钳回 1.0，免得悬停时的漂移也攒出超重击）；她落地 = 清零。\n\n关掉 = 完全恢复原版（挂着时砸不出猛击）。")
                .translation("config.promaid.tether.maceSmash").define("maceSmash", true);
        COMBAT_TETHER_PULL = BUILDER.comment("【拉扯】绳子绷紧时像原版拴绳一样把女仆拽过来（默认开）。\n\n【照搬的是原版拴绳自己那套分档】原版的拴绳力学只有三档（1.21.1 Leashable.tickLeash / 1.20.1 PathfinderMob.customServerAiStep，两版字面量一模一样）：距离 > 10 格**直接撒手掉拴绳**、> 6 格朝持有者来一记冲量、2~6 格**走到离持有者 2 格处**。我们的绳子\"不会断\"，所以第一档改成\"继续拉\"（走远了她自己的牵引绳会把连人带扫帚传回来）；生效的是后两档：> 6 格照抄原版那一记 0.4·方向² 的冲量，2~6 格用\"朝主人的速度上限\"（= 原版 followLeashSpeed 的口径：走到离你 2 格为止）代替原版的寻路——原版那里每 tick 会重新算一条 A* 路径，女仆一多就是服务器灾难，我们只补速度、不碰导航。\n\n【生效范围】只有**牵绳档**（她还没起飞、你牵着她在走）——那一档你**不是**她的乘客、能自由走动，绳子才受得上力。悬挂档（你已经吊在她身下）由原版骑乘定位刚性控制，不参与拉扯。\n\n【怎么关】关掉 = 绳子只画不使劲（她自己的跟随链路照旧工作，只是没有那记额外的拉力）。")
                .translation("config.promaid.tether.pull").define("pull", true);
        BUILDER.pop();

        // ---- 早期内部「原版生物骑乘」：骑乘指挥棒（配置面板：移动与行为 → 骑乘指挥棒）----
        //
        //
        //
        //
        BUILDER.comment("骑乘指挥棒·原版生物骑乘（配置面板：移动与行为 → 骑乘指挥棒）")
                .translation("config.promaid.ride").push("ride");
        COMBAT_RIDE_ENABLE = BUILDER.comment("原版生物骑乘总开关（默认开）：手持**骑乘指挥棒**右击一只**已上鞍**的坐骑绑定、再右击自己的女仆（或反过来，顺序随意）→ 她坐上去，此后**跟着主人走**（走到离你 5 格就停）。潜行+右击就下来。\n\n【套的就是原版僵尸骑鸡那套】上鞍走 startRiding(force)（跳过原版两道门），驱动走**坐骑自己的寻路**——原版 LivingEntity.aiStep 只在「第一乘客是玩家」时才走 travelRidden，而马/猪/炽足兽/骆驼的 getControllingPassenger() 也**只认玩家**，所以女仆当乘客时它们走的是**普通 travel**、导航照常推着它走。我们只把目的地（主人的位置 / 她本来要去的地方）喂进它自己的 PathNavigation，上下坡/绕障/跳跃/原版动画全部由它自己处理——这就是「降级偷懒」。\n\n【可骑乘 = 能力探测，不写死 id】原版马/驴/骡/骷髅马/僵尸马、猪、炽足兽、骆驼都实现 Saddleable（javap 全量扫描实证），且都要**已上鞍**；模组生物只要也实现这个接口、已上鞍，零适配即可骑。\n\n【速度】坐骑与女仆的最大速度取最大值——换算成喂给坐骑寻路的倍率（max(坐骑,女仆) / 坐骑，因为寻路的 speed 参数是倍率、会乘上坐骑自己的移动速度属性）。\n\n【她骑着的时候照常战斗】TLM 在她是乘客时自动把大脑切到 RIDE_*（判据 isPassenger()），女仆自己那条链路不受影响。关闭 = 指挥棒不再绑定，坐骑照原版自由行动")
                .translation("config.promaid.ride.enable").define("enable", true);
        COMBAT_RIDE_FOLLOW_DIST = BUILDER.comment("跟随停下距离（格，默认 5.0，1.0~16.0）：骑着坐骑跟主人走时，离主人**水平距离**在这个数以内就不再给它下移动目标——不然它会顶着主人来回蹭（坐骑转身半径大，贴太近会绕着主人打转）。调到 2~3 = 几乎贴着走；调到 8 以上 = 远远跟着（适合大坐骑）")
                .translation("config.promaid.ride.followDist").defineInRange("followDist", 5.0, 1.0, 16.0);
        COMBAT_RIDE_SPEED_SCALE = BUILDER.comment("速度总倍率（默认 1.0，0.2~3.0）：乘在「坐骑速度与女仆速度取最大 × 1.25」之上。1.0 = 那句原话的 1.25 倍；嫌慢（比如骑驴/猪跟着跑跟不上）可以调到 1.5~2.0；嫌快（复杂地形上容易被甩下去）往 0.5 调。它不会突破载具自己的寻路安全上限，只是把目标速度按比例缩放")
                .translation("config.promaid.ride.speedScale").defineInRange("speedScale", 1.0, 0.2, 3.0);
        COMBAT_RIDE_PURSUE_TARGET = BUILDER.comment("骑马追击目标（默认开）：她骑着原版坐骑接敌、而目标超出她的战术接战范围（8 格）时（战术这会儿不接管走位），由坐骑朝她的攻击目标走过去，进到近身距离即停。关掉 = 超出接敌范围就原地等，直到主人离得远才动一下（「打一下就罚站」）")
                .translation("config.promaid.ride.pursueTarget").define("pursueTarget", true);
        COMBAT_RIDE_STARTUP_SECONDS = BUILDER.comment("绑定飞行载具后的启动时间（秒，默认 3.0，0 = 关闭）：她骑上飞机/直升机这类**飞行载具**后，先有这一段「引擎起、车不动」的时间——本模组这段时间内不喂任何移动（**起飞与接敌都压后**），让玩家来得及上机。3.0 左右即够；调 0 = 立即可起飞")
                .translation("config.promaid.ride.startupDelaySeconds")
                .defineInRange("startupDelaySeconds", 3.0, 0.0, 10.0);
        // 早期内部七百一十七【家具类坐骑黑名单】——
        //
        //
        // 默认两项 = 女仆框架 自带的椅子与坐垫。模组家具只要在这里填一行实体类型 id 即可，代码不用动。
        COMBAT_RIDE_FURNITURE_BLACKLIST = BUILDER.comment("家具类坐骑黑名单（女仆坐上去时，本模组所有骑乘改动一律不生效）：一行/逗号一条实体类型 id（modid:entity）。默认 = TLM 自带的椅子 chair 与坐垫 sit——它们只是「能坐的家具」，不该被当成可驾车/可传送的坐骑。她正坐在黑名单里的家具上时：骑乘指挥棒不绑她、驱动不喂目标、传送不「连坐骑一起搬」（走原版乘客规则）、也不抑制载具闲逛")
                .translation("config.promaid.ride.furnitureBlacklist")
                .defineList("furnitureBlacklist",
                        java.util.List.of("touhou_little_maid:chair", "touhou_little_maid:sit"),
                        o -> o instanceof String s && !s.isBlank());
        // 早期内部七百一十九【模组坐骑通解通法】——
        //
        //
        // 做法：把"怎么开"抽象成可插拔驱动（MaidMountCompat），按载具类型派发；两家模组全程反射、
        // 编译期不依赖；普通版/社区版按类名探测、同一套方法名驱动（反编译实证成员名逐字相同）。
        COMBAT_RIDE_MOD_MOUNTS = BUILDER.comment("模组坐骑兼容（默认开）：让女仆能骑并**驾驶**第三方模组的载具/坐骑——当前支持【卓越前线（Superb Warfare）的载具】与【冰火传说（含社区版）的龙】。\n\n【为什么不能用一条通用判据】原版兽（马/猪/骆驼）能被本模组驱动，是因为原版对「女仆当乘客」走的是普通 travel + 寻路；而这两类模组载具**根本不走原版那一套**：卓越前线的座驾不是 Saddleable、也没有 PathNavigation，它自己实现了一套 processInput(short) 位掩码 + 分引擎（地面/履带/船/直升机/固定翼/飞艇）的驾驶模型；冰火传说的龙既不是 Saddleable、也没有鞍，骑乘只由「驯服 + 主人 + 阶段>2」决定，飞行由一个独立的 IafDragonFlightManager 驱动。\n\n【通解 = 可插拔驱动】探测到载具类型 → 派给对应驱动，每个驱动只把同一个「意图」（去某点 / 停下 / 攻击某目标）翻译成那个模组自己的 API：卓越前线走 processInput 位掩码（直升机前=加总距、固定翼改俯仰、飞艇用上下位升降，按引擎类型分流）+ 直接写偏航；冰火传说的龙走 flightManager.setFlightTarget（女仆骑龙时 getControllingPassenger 只认玩家 → 恒为 null → 龙自己每 tick 跟着飞行目标跑，升降/俯仰全归它自己的飞行逻辑）。\n\n【攻击】卓越前线的载具基类**本来就内置**「Mob 乘客有目标就自动瞄准开火」，所以女仆坐进武器位、把目标交给她自己即可；冰火传说的龙要显式触发吐息。开关见下一项。\n\n【普通版 vs 社区版】反编译三个 jar 对照：结构相同、只有包名不同（普通版 com.github.alexthe666.iceandfire，社区版 com.iafenvoy.iceandfire；1.21.1 上类名多了 Entity 后缀），承载骑乘/飞行/攻击的成员名四份 jar 逐字相同 → 一条代码路径通吃。\n\n【全程反射】没装 / 换版本 / 改包名 → 整条链路不激活，一个字节都不碰原版。关闭 = 只认原版 Saddleable 兽，模组载具/龙一律按原版规则（她坐上去但没人驾驶）")
                .translation("config.promaid.ride.modMounts").define("modMounts", true);
        COMBAT_RIDE_MOD_MOUNT_FIRE = BUILDER.comment("模组坐骑·代她开火（默认开）：把她 brain 里的攻击目标交给坐骑去打——① 卓越前线载具走它自己内置的「Mob 乘客有目标就自动瞄准开火」链路；② 冰火传说龙走吐息（strike + riderShootFire，以她为控制者）；③ **其余任何 Mob 坐骑**走通用兜底：无条件把她的目标写到它的 target 上，让它自己那套目标 AI 用它自己的攻击方式打（无攻击 AI 的坐骑写了也无副作用）。关闭 = 她照常驾驶，但坐骑不开火（你自己开）。只在她被骑乘指挥棒绑定时生效，原版/别的模组让她坐上去的场合一次都不会碰")
                .translation("config.promaid.ride.modMountFire").define("modMountFire", true);
        // 【无鞍可骑仆从后门】
        //
        //
        // 或诡厄自己的 IAutoRideable，**不是** Saddleable——原版是"主人空手右击一下就骑上去"，
        // 全程没有鞍这一环。而我们的 isRideableMount 只认 Saddleable && isSaddled → 整类被挡。
        // 判据（默认自动、不写死 id）：是 Mob + 声明了 PlayerRideable 或 IAutoRideable + **不能装鞍**。
        // 最后一条必须留着——否则没上鞍的原版马/骆驼会被这条规则"绕过"上鞍闸，变成凭空可骑。
        COMBAT_RIDE_NO_SADDLE_PETS = BUILDER.comment("无鞍可骑仆从（默认开）：让女仆能骑那些**不需要鞍**、原版靠「主人空手右击一下就骑上去」的模组仆从——比如诡厄巫法的红石巨兽/熊/劫掠兽/蜘蛛系，以及套用同一套代码的整合包仆从（如诡厄灾变的下界合金巨兽仆从）。\n\n【根因】这些仆从实现的是原版 PlayerRideable（**一个没有任何方法的空标记接口**）或诡厄自己的 IAutoRideable，**不是** Saddleable，也从来没有鞍这一环；而本模组原来只认「已上鞍的 Saddleable」，于是它们整类骑不了、还会回一句「它不是能上鞍的坐骑～」。\n\n【判据，不写死任何实体 id】是 Mob + 声明了 PlayerRideable 或 IAutoRideable + **不能装鞍**。最后一条是关键：没上鞍的原版马/骆驼仍然走「先给它装上鞍」那道闸，不会被这条规则绕过。\n\n【怎么骑】与原版兽完全相同：拿骑乘指挥棒先右击那只仆从、再右击女仆（先坐骑后女仆）。骑上之后走的是「她自己的移动逻辑」那一档，跟随/作战与其他陆地坐骑一致。\n\n关闭 = 只认已上鞍的 Saddleable 坐骑，这些仆从一律照原版（女仆骑不上去）")
                .translation("config.promaid.ride.noSaddlePets").define("noSaddlePets", true);
        COMBAT_RIDE_SERVANT_AUTO = BUILDER.comment("模组仆从坐骑·单独区间（默认开）：对**无鞍可骑的模组仆从**（诡厄巫法/诡厄灾变的红石巨兽、下界合金巨兽仆从这一族），女仆坐上去**只赋予它自己的速度**，其余行动逻辑**全部换成仆从自己的 AI**——它自带的 lock-on（SummonTargetGoal/ServantHurtByTargetGoal）自主锁敌、自带的巡逻/接近/技能 goal 自己跑；本模组不再喂走位、不再写目标、不再替它出招。\n\n【为什么】这类仆从自带一整套战斗 AI，原先我们替它写目标/替它带路/替它出招，反而与它自己的 AI 打架（技能一放招就僵在原地、远程拉开距离就彻底哑火）。玩家定档：只赋速度、其余归它自己。\n\n【home 模式例外】女仆开 home 模式时不接管（它自己的 goal 全停 = 坐骑停住）——这是所有坐骑通用的例外。\n\n【范围】判据只在「无鞍可骑模组仆从」上；原版马/骆驼、卓越前线载具、冰火传说龙、别的模组生物、通用骑乘逻辑一律不受影响。")
                .translation("config.promaid.ride.servantAuto").define("servantAuto", true);
        COMBAT_RIDE_SERVANT_TRANSFER = BUILDER.comment("模组仆从坐骑·伤害转移（默认开）：女仆骑着**无鞍可骑模组仆从**时，她受到的伤害**转给身下的仆从**（同源打到它身上，仇恨也顺势落到它身上）。\n\n【不转移】环境自伤（虚空 outOfWorld / 卡墙 inWall / 挤压 cramming / 撞墙 flyIntoWall）不转移——它们是每拍重复的伤害、且她与坐骑通常在同一处，转了只会一起被挤死。其余（近战/弹射物/爆炸/火/岩浆/毒…）一律转移。\n\n【范围】判据只在「我们棍子绑的女仆正骑着的无鞍可骑模组仆从」上；其余任何实体受伤一律不受影响。")
                .translation("config.promaid.ride.servantTransfer").define("servantTransfer", true);
        // 早期内部七百二十【点2：骑乘指挥棒独占右击】——
        //
        //
        // 部位实体，它们会把右击转发给龙本体（反编译实证）。本档 = 手持棍子时这一下实体右击一律
        // 由棍子吃掉（含 interactAt）。完整口径见 1.20.1 树同名字段的注释。
        COMBAT_RIDE_BATON_EXCLUSIVE = BUILDER.comment("骑乘指挥棒·独占右击（默认开）：手持**骑乘指挥棒**时，右击任何实体都由棍子吃掉，不再触发那个实体原本的右击效果——最直接的一条就是「拿棍子骑不上龙/车子」。\n\n【为什么要专门开这一档】冰火传说的龙是**多部件实体**：准星常常打中的是它的翅膀/尾巴/头，那些是独立的小实体，会把这一下右击**转发给龙本体**，龙本体收到就让你骑上去。只认「目标本身是不是能骑的坐骑」时，看到一块“部位”就会放行 → 转发 → 你就骑上去了。本档把整条路堵死：只要手里是骑乘指挥棒，这一下右击一律归棍子。\n\n【也管 interactAt】客户端对实体右击是「先 interactAt、没被消费才 interact」，两个入口都拦掉才叫“不触发原本的右击效果”。\n\n【关掉】只有我们认得出的目标（女仆 / 已上鞍坐骑 / 模组载具·龙 / 家具扫帚）才由棍子接管，对着别的实体挥棍子仍然放行。")
                .translation("config.promaid.ride.batonExclusive").define("batonExclusive", true);
        // 早期内部七百二十七·点1【骑飞行载具：上机即悬停、盘旋同高空】——
        // "女仆似乎不会让直升机悬停。而且在打精英敌人进行绕圈的时候，总是范围绕的特别大，而且
        //  高度很低。导致实际的命中率非常堪忧。最好是采用跟扫帚一样的机制，骑上直升机之后就进入
        //  悬停状态，离地三格左右。随后的盘旋也是悬停在同一高度盘旋。"
        // 根因（反编译 helicopterEngine 实证）：直升机高度只有两条路——总距（前进/后退位）与悬停开关。
        // 七百二十六 只把"爬到敌上 15 格"写进总距，一旦敌人比她低（实机日志 高差=-24），俯仰把机头
        // 压向地面 → 贴地飞；而且半径直接借扫帚那套（8~10 格 + 机动倍率放大）→ 圈特别大。
        // 本档改成：绑上就置**悬停**并用总距把高度锁在"脚下地面 + N 格"，盘旋半径单独一个旋钮， 全程保持这个高度（高度差进死区就不动总距），不再有"爬到敌上"那一段。
        COMBAT_RIDE_AIR_COMBAT = BUILDER.comment("骑飞行载具时的悬停与低空盘旋（默认开）：女仆驾驶**飞行载具**（卓越前线的武装直升机 / 固定翼）时——① 一绑上就进入**悬停**状态，用总距把机身稳在「她脚下的地面 + 下一项那个格数」；② 接敌时绕着敌人盘旋射击，**全程保持这同一个高度**（不会再爬高、也不会再贴地），盘旋半径见「盘旋半径」那一项。\n\n【为什么这么改】飞行载具的航向/俯仰走**鼠标通道**、高度只靠**总距 + 悬停开关**。把高度写进俯仰时，敌人一旦在她脚下，机头就会被压向地面、越飞越低；盘旋半径若直接借扫帚那套（8~10 格还会被机动放大）又会圈大、命中率差。所以这里改成**离地固定高度悬停 + 独立的小半径盘旋**，高度改由目标点高度决定。\n\n关闭 = 飞行载具只当成会飞的跟随载具，不做悬停/高度锁定，接敌仍按爬升那一套。地面载具（坦克/装甲车）不受本档影响，它们照旧贴地跟着主人、用车上的炮塔打。")
                .translation("config.promaid.ride.airCombat").define("airCombat", true);
        COMBAT_RIDE_AIR_ALT = BUILDER.comment("**跟随**时的悬停高度（**离地**格数，默认 3，1~20）：骑上飞行载具后、**没有敌人**时，机身稳定在「她脚下的地面 + 这么多格」。\n\n【只作用于跟随】**接敌（有敌人）时**这一项不生效，那时改由「接敌高度」那一项管（比敌人高多少格）。头顶被方块/天花板顶住时按实际能到的高度悬停，绝不硬顶。")
                .translation("config.promaid.ride.airAlt")
                .defineInRange("airAlt", 3.0, 1.0, 20.0);
        COMBAT_RIDE_FIGHT_ALT = BUILDER.comment("**接敌**时的爬升高度（比敌人高多少格，默认 15，3~40）：骑飞行载具**有敌人**时，机身升到敌人**上方**这么多格再开始盘旋俯射。\n\n【与跟随高度的分工】「悬停高度」只管没敌人时的低空跟随（离地 3 格）；这一项只管接敌时的站位（敌上 15 格）。两者互不影响。\n\n【怎么实现】数值写进**目标点高度**、用总距升到位，姿态不再决定高度，所以她能真正稳在敌上方（把高度写进俯仰时，敌人一旦在她脚下很多，机头就被压向地面、越飞越低）。")
                .translation("config.promaid.ride.fightAlt")
                .defineInRange("fightAlt", 15.0, 3.0, 40.0);
        COMBAT_RIDE_ORBIT_RADIUS = BUILDER.comment("盘旋半径（格，默认 4，2~24）：骑飞行载具接敌时，绕着敌人转的圈有多大。\n\n【为什么单独一个旋钮】扫帚那套半径是 `combat.broom.range` / `orbitMax`（默认 8~10，还会被接敌机动放大到更远），对直升机来说绕得特别大；所以这里单独一项，默认 4，且不被任何机动倍率放大。\n\n越小 = 贴得越近、绕得越紧（命中率高但更容易挨打）；越大 = 越安全但绕得松散。")
                .translation("config.promaid.ride.orbitRadius")
                .defineInRange("orbitRadius", 4.0, 2.0, 24.0);
        // 早期内部七百二十六·点6【女仆自己往载具里装弹】——
        //
        // 根因：车的枪弹从 getAmmoSupplier() = 车自己的**容器**里取（Capabilities.ItemHandler.ENTITY
        // → VehicleContainerHandler，反编译 ModCapabilities 实证）；她背包里的子弹在**她**身上，
        // 车根本看不见。本档把她背包里"这车这把枪对得上的子弹"搬进车的容器。
        COMBAT_RIDE_AMMO_FEED = BUILDER.comment("骑载具时替她装弹（默认开）：女仆驾驶卓越前线的载具时，如果**她背包里有这辆车需要的子弹**，她会把子弹搬进**载具自己的弹药容器**里——车的枪弹是从车容器取的，她背包里的子弹车看不见，她身上带再多弹也打不响。\n\n搬的是什么：只搬**这辆车当前武器实际吃的那种子弹**（从车里那门枪的弹药配置读出来），对不上的子弹一件不动。每 0.5 秒检查一次、按需搬，绝不一次全倒进去。\n\n关闭 = 不搬（你想手动装弹就关掉它）。只在她被骑乘指挥棒绑定时生效。")
                .translation("config.promaid.ride.ammoFeed")
                .define("ammoFeed", true);
        // 早期内部七百四十七【投弹安全高度：基洛夫先爬升再投弹】——
        // "女仆在乘坐基洛夫空艇时，如果要进行投放炸药，那么要先自己向上飞 20 格，防止被炸到。"
        // 基洛夫的武器是往下丢的航空炸弹（载具外模 里那颗 42 格半径的大家伙），贴地投弹等于把自己
        // 也圈进爆心。本项 = "比目标高多少格才允许投弹"，默认 20（玩家给的数），0 = 关掉这道闸。
        COMBAT_RIDE_BOMB_STANDOFF = BUILDER.comment("投弹安全高度（格，默认 20，0~64）：女仆驾驶**飞行载具**（尤其基洛夫空艇）准备对地投弹时，先把机身升到**比目标高这么多格**、再松弹\n\n【为什么需要】基洛夫的武器是往下丢的航空炸弹，爆炸半径极大（SWB 里那颗 Bor-57 是 42 格）；贴地投弹等于把她自己也圈进爆心。本项就是那道「先拉高再丢」的闸：\n\n【怎么生效】她骑飞行载具、有攻击目标时，机身高度会被抬到「目标 + 本项格数」（与「接敌升到敌上」同一条总距/liftSpeed 通道，不用新的一档控制）；**没到位就不投弹**，到位了才照常投。\n\n【0 = 关掉】填 0 = 不做这道闸，想投就投（贴地俯冲投弹也照投，后果自负）。\n\n【只作用于飞行载具】地面载具（坦克/装甲车）不受影响。且这一档属于「骑飞行载具·悬停与盘旋」，那一项关掉时本闸也不生效。")
                .translation("config.promaid.ride.bombStandoff")
                .defineInRange("bombStandoff", 20.0, 0.0, 64.0);

        // 早期内部九百八十五【滑翔式载具的盘旋高度交出来】——固定翼那一档从 781/782 起就有一个
        // 代码里写死的"额外加高 30 格"（玩家当时要求"盘旋高度再提 15 格"两次，最后落在 30），
        // 但面板上一直没有这一项：滑翔式载具飞多高只能改代码。现在它就是这一页的旋钮。
        COMBAT_RIDE_FIXEDWING_ALT_BONUS = BUILDER.comment("固定翼（滑翔式）额外加高（格，默认 60，0~80）：滑翔类载具（A-10 / AC-130H / Ju-87 / KV-16 / 汤姆6）的盘旋高度 = 参照物高度 + 本项。\n\n【参照物是谁】跟随（没敌人）= 主人脚下 + 「悬停高度」；接敌 = 敌人脚下 + 「接敌高度」。本项是**再往上抬**的那一档，所以实际高度 = 二者之和 + 本项。\n\n【地形净空也一起抬】固定翼巡航有一条“前方地形净空线”（前瞻约 160 拍的路，按最高地形 + 14 格算），本项**同时**加在这条线上——否则超平坦地形上真正管着她的是这条线，只抬目标点等于没抬。\n\n调小 = 飞得低、看得清地面（但山头/建筑一抬头就要拉起来）；调大 = 更安全、轰炸更省心；0 = 只按「悬停高度 / 接敌高度」飞。")
                .translation("config.promaid.ride.fixedWingAltBonus")
                .defineInRange("fixedWingAltBonus", 60.0, 0.0, 80.0);
        // 早期内部【拟真降落：R1071 起默认开】——固定翼降落走"跑道条带 + 进场航线 + 下滑道"；
        // 上一个版本是"选一块平地 → 朝它压高度 → 近地接地"。两个都留、由这一项选。
        COMBAT_RIDE_REALISTIC_LANDING = BUILDER.comment("拟真降落（默认开）：开 = 固定翼（含汤姆6）降落走**拟真**那条链路——先在跑道圈里规划一条能落下去的跑道（八向条带选落差最小的，挑不出就原地盘旋等下一轮），再「对准进近 → 沿下滑道下降 → 触地前压平轻接地」，一条航道两分钟都进不了场才拉黑换一条。关 = **上一个版本的降落方式**（选一块够平的地面当落点，朝它压高度，进到近地高度就压平机翼、轻接地）。两种方式共有的部分：电量见底照常安全降落、接地后清 crash 标记并停住。")
                .translation("config.promaid.ride.realisticLanding").define("realisticLanding", true);
        // 早期内部九百八十五【骑乘指挥棒：光标渲染开关】——「被绑定以后会出现光标」是原生需求，
        // 但金色描边有人不想要（挂机时满屏发光、与别的模组描边叠加），所以把它交成一个总闸。
        COMBAT_RIDE_BATON_MARK = BUILDER.comment("骑乘指挥棒·光标（默认开）：绑定成功、或“待选中”选中时，在**女仆与坐骑身上**打一道**原版发光标记**——同光灵箭那条渲染（金色描边），隔老远也能看出这一对是哪一对。\n\n【关掉会怎样】① 之后**不再点亮**任何新光标；② **已经亮着的**会在 5 秒内被清扫链自动熄掉；③ 链路本身、绑定留痕、选中与配对流程**一概不受影响**（那三样与“发光”是分开记的），解绑与收魂符照旧会熄灯。\n\n【为什么有人要关】挂机时满屏金色描边晃眼，或与别的模组的发光/描边叠加；关掉只影响“看不看得见”，不影响任何骑乘行为。")
                .translation("config.promaid.ride.batonMark")
                .define("batonMark", true);
        BUILDER.pop();
        // 早期内部七百一十八【issue #31】：坐/蹲着的女仆不被自保归位传送拉走。
        // 与 MaidTeleportPreserveMixin 那道"原版传送豁免坐/蹲"同口径——那条管 女仆框架 原版的
        // teleportToOwner，这条管我们自己的自保传送（teleportHome / teleportHomeOnExit）。
        COMBAT_TELEPORT_EXEMPT_SITTING = BUILDER.comment("坐下的女仆不被自保传送拉走（默认开）：她坐下（TLM 坐姿）或蹲下（Shift）时，自保的\"回到主人身边\"归位传送不再把她拉走——这两种姿势是玩家明确把她停放在那儿的动作，本模组对 TLM 原版传送早就豁免了，这里给我们自己的自保传送补上同一道闸。关掉 = 坐着的残血女仆也会被自保传送回主人身边。她自己站起来（含受伤起身）后自然恢复传送能力")
                .translation("config.promaid.teleportExemptSitting")
                .define("teleportExemptSitting", true);
        // 早期内部八百三十五：女仆框架 原版传送/跟随的豁免总闸（面板：战斗与自保 → 传送与逃生）。
        // 与上面那条同族，但那条只管我们自己的自保传送，这条管 女仆框架 原版那条。
        TLM_TELEPORT_EXEMPT = BUILDER.comment("TLM 瞬移/跟随豁免（默认开）：女仆处于【自保逃跑中 / 坐下或蹲下 / 骑乘或坐着载具 / 骑特殊坐骑 / 鞘翅滑翔中 / 骑扫帚腾空中 / 建造任务中 / 搭路中 / 主人已死亡】这些状态时，TLM 原版的「离主人过远自动传送回来」与跟随启动一律不生效——这些状态要么是玩家明确把她停放在那儿，要么是本模组自己的功能正在用她。关掉 = 完全回到 TLM 原版：她被拉回主人身边（包括从扫帚 / 坐骑背上 / 坐垫上被拽下来），主人死亡期间也会被传送到尸体旁")
                .translation("config.promaid.tlmTeleportExempt")
                .define("tlmTeleportExempt", true);

        // ---- 早期内部「防刷怪：发现刷怪笼就插火把」（配置面板：战斗与自保 → 防刷怪插火把）----
        //
        //
        //
        // 判据与"为什么光就够了"整段写在 MaidSpawnerTorchBehavior 的类注释里。
        BUILDER.comment("防刷怪：发现刷怪笼就去插火把（配置面板：战斗与自保 → 防刷怪插火把）")
                .translation("config.promaid.spawnerTorch").push("spawnerTorch");
        COMBAT_SPAWNER_TORCH_ENABLE = BUILDER.comment("总开关（默认开）：她扫到自己附近有刷怪笼、且身上/背包里有能当灯的东西（火把/灵魂火把/灯笼/萤石/海晶灯/蛙明灯/南瓜灯/末地烛/篝火…判据是**放下之后方块自身发光 ≥ 8**）时，会走过去在刷怪笼紧挨着的格子里放一个，把它哑掉。\n\n【为什么发光 ≥ 8 就够】原版刷怪笼生成要求目标位置亮度 ≤ 7（Monster.isDarkEnoughToSpawn），而它的生成区是以自己为中心的 8×3×8、光照每格 -1——一个发光 14 的火把放在它身上/旁边，整个生成区最远那格也还有 10，全部在门限之上。红石火把只有 7，不够，所以不在清单里。\n\n【不碰的情况】① 刷怪笼落在她「在家模式/工作区」圈里（河童的罗盘标记的那一片）——那可能是你故意留的刷怪塔，一律不动；② 她手上一件灯都没有；③ 她正在打架/自保/骑乘/坐着/睡觉。\n\n【她会插哪儿】优先插在**刷怪笼顶上**（原话「在刷怪笼上插火把」），站不住就退到它同层的东南西北四邻、再退到四邻的上一层；九个位置全占满才放过它。\n\n【日志】搜「刷怪笼」：发现 / 放下 / 在工作区里不插 / 走了 20 秒没够到 / 九个位置都放不了")
                .translation("config.promaid.spawnerTorch.enable").define("enable", true);
        COMBAT_SPAWNER_TORCH_RADIUS = BUILDER.comment("搜索半径（格，默认 12，4~32）：她每隔 4 秒在自己周围这个水平半径、上下各 4 格里找一次刷怪笼（只找最近的这一个）。调大能提前发现远处的，但每次扫描要读的方块数按半径平方涨——12 已经覆盖一般地下矿道/地牢的视野，没必要太大")
                .translation("config.promaid.spawnerTorch.radius").defineInRange("radius", 12.0, 4.0, 32.0);
        COMBAT_SPAWNER_TORCH_PRIORITY = BUILDER.comment("优先去插（默认开）：发现刷怪笼之后，她**放下手上的活**先把它哑掉——这段时间她的走位独占（取消 MoveToTargetSink 的 WALK_TARGET 执行、并掐掉挖矿/伐木等驱动发起的直连寻路），走过去插上再回去干活。关掉 = 她照旧会去插，但**不抢走位**：正在挖矿/伐木时那几条驱动会一路把她按在工位上（\"没能实现\"多半就是这一条）。打架/自保/骑乘/坐着时这条闸自动让位（战斗永远优先）")
                .translation("config.promaid.spawnerTorch.priority").define("priority", true);
        COMBAT_SPAWNER_BREAK = BUILDER.comment("发现刷怪笼直接**拆掉**（默认开）：整合包里绝大多数刷怪笼无视光照（带 custom_spawn_rules，生成不再看亮度），火把压不住——她走过去用镐把刷怪笼挖掉，才是真正断刷怪。\n\n【为什么拆除优先级高于战斗】模组刷怪笼一刷怪她就会被写攻击目标、被切去打架，「永远没有拆刷怪笼的机会」。本开关打开后：正在拆刷怪笼的女仆**不被自动参战切走**（钉住），够得着的怪由原地反击兜底（不追怪），血量跌破自保线时自保(250)接管逃跑/回血、拆除让位。三级顺序：自保 > 拆刷怪笼 > 战斗。拆除最多持续 20 秒（超时放下），不会永久锁死战斗。\n\n【关掉】= 回到旧的「插火把」链路（见上面两项；火把降为可选）。\n\n【不碰的情况】仍同插火把：刷怪笼落在她「在家模式/工作区」圈里一律不动（那可能是你故意留的刷怪塔），以及她在自保中时不动。另有三道修正：**没在刷怪的 / 空笼子 / 只刷牛羊猪这类和平生物的不拆**（见下面「只在真在刷怪时才拆」）；其中**空笼子与只刷和平生物的笼子另有一道独立的「拆除黑名单」硬保证**（下面那一项，默认含 empty / benign）——**任何情况下都不拆**，连「只在真在刷怪时才拆」关掉也照样生效；以及**她与刷怪笼之间隔着方块（看不见）的不拆**（这一条恒生效）。\n\n【日志】搜「刷怪笼」：发现 → 过去拆 / 拆掉了 / 没带镐放过 / 20 秒没够到。")
                .translation("config.promaid.spawnerTorch.breakSpawner").define("breakSpawner", true);
        COMBAT_SPAWNER_BREAK_PICKAXE = BUILDER.comment("拆除刷怪笼要求带镐（默认开）：只影响**速度**——正确的镐约 4~15 刻（0.2~0.75 秒）拆完；徒手按原版公式慢 3.3 倍、约 25 秒，中途极易被刷出来的怪打断（所以默认要求带镐）。没有镐时她会从背包/精妙背包自动换一把上来；一件都没有就先放过（不做这条链）。刷怪笼本身**没有掉落物**（空掉宝表），镐不影响产物、只影响快慢。")
                .translation("config.promaid.spawnerTorch.breakRequirePickaxe").define("breakRequirePickaxe", true);
        COMBAT_SPAWNER_BREAK_ACTIVE_ONLY = BUILDER.comment("只在刷怪笼**真的在刷怪**时才拆（默认开）：打开后，**现在没在刷怪**的刷怪笼一律不碰（留着给你收走 / 改造 / 当刷怪塔材料）；只有它**此刻确实在刷怪**才动手。\n\n【怎么判“在刷怪”】① 刷怪笼周围 12 格内确实有敌对生物在游荡（这是跨版本、跨模组都稳的信号：不管原版还是无视光照的模组刷怪笼，只要在出货，周围就会有怪）；或者 ② 有玩家在 16 格内（原版刷怪笼的激活半径）**且**它没被光照压住（光照已经压住的 = 现在没在刷，不拆）。\n\n【空笼子 / 只刷和平生物的不拆】原版刷怪笼要刷什么写在方块实体 NBT 里，读得出来就**只认会刷敌对生物的**：**空笼子**（没设任何刷怪数据，永远刷不出东西）不拆；**只刷牛羊猪这类和平生物**的笼子（动物 / 村民 / 鱼…）不拆——它不构成威胁，往往正是你要留着刷动物或收走的。刷敌对生物（僵尸 / 骷髅 / 爬行者…）才拆；**刷怪表读不出来时按「在出货」处理（拆）**，不再当成「和平生物」——整合包会把刷怪表放在自己的键下（如 custom_spawn_rules），只按固定键名读会漏。\n\n【空笼子 / 只刷和平生物另有独立硬保证】这两类笼子默认也在「拆除黑名单」（下一项，默认 empty,benign）里 → **任何情况下都不拆**：黑名单压在本条的所有判据之前，所以哪怕它旁边正好有敌对生物在游荡、或本条被关掉，也不拆。想让「读不出刷怪表的模组笼子」也一起留，把 unreadable 加进黑名单。\n\n【同一批修正的另一条：隔墙不拆】只一条判据——**她与刷怪笼之间只要还挡着方块，就当没看见**（放下这一只、进冷却）：不加计时、不绕路、不退让，就这一条。判据与自保 / 飞行那几条视线检查同口径（眼睛 → 刷怪笼中心打一发射线，第一个命中的方块必须就是它本身）。这一条**恒生效**，不受本开关影响。\n\n【关掉】= 回到旧的「见到就拆」（不看它有没有在刷怪、也不看笼子刷的是什么）；**隔墙不拆**这条仍恒生效。\n\n【日志】搜「刷怪笼」：不拆时会**各自成句**说清是哪一种——「现在没在出货（…）」/「它的刷怪数据里只有和平生物」/「它的刷怪数据是空的」，句尾还附「读到 entity.id = […]」；扫到却被墙挡住的写「扫到 N 个刷怪笼，但都与她之间隔着方块」。")
                .translation("config.promaid.spawnerTorch.breakOnlyWhenActive").define("breakOnlyWhenActive", true);
        COMBAT_SPAWNER_BREAK_BLACKLIST = BUILDER.comment("拆除黑名单（永不拆的刷怪笼，默认 empty,benign）：写进这里的东西，**不管它此刻在不在刷怪、旁边有没有敌对生物**，她一律不拆（这一条压在所有判定之前，把「只在真在刷怪时才拆」关掉也照样生效）。名单里可以写四种：\n\n· empty —— 空笼子：读得出方块实体、但里面一个刷怪数据都没配（永远刷不出东西）。这类笼子往往正是你要收走 / 当装饰的；\n· benign —— 只刷和平生物的笼子（牛羊猪 / 村民 / 鱼…）：不构成威胁，往往是你留着刷动物的；\n· unreadable —— 刷怪数据读不出来（没有方块实体、或 NBT 读失败）的笼子；默认**不在**名单里（读不出时按「在出货」处理，宁可多拆不可漏拆），需要连模组笼子一起留就自己写进来；\n· 一个实体注册名，如 minecraft:zombie（也可只写 zombie）——笼子的刷怪表里有它就命中，用来专门留住某一种怪。\n\n写空 = 这份名单不生效（回到只看「只在真在刷怪时才拆」的行为）。日志搜「刷怪笼」：命中时写「在黑名单里（命中的那条）→ 永不拆」")
                .translation("config.promaid.spawnerTorch.breakBlacklist")
                .defineList("breakBlacklist", java.util.List.of("empty", "benign"),
                        o -> o instanceof String s && !s.isEmpty());
        BUILDER.pop();

        // ---- 空袭数值（早期内部五百八十一）----
        // 需求原文：「关于空袭等各项数值也要有一个详细的配置面板，在模组详细配置。」
        // 这 30 多项原本是 MaidFlightCombatBehavior 里的硬编码常量（起飞时长/仰角/俯冲判定/
        // 盘旋半径/期望高度/补推窗口/开火射程/弹开强度/冲刺距离……），现在逐项搬进配置，
        // **默认值与原常量一字未改**（不改行为，只是把旋钮交给玩家）。面板：战斗与自保 → 空袭数值。
        BUILDER.comment("空袭各项数值（配置面板：战斗与自保 → 空袭数值）").translation("config.promaid.airRaid").push("airRaid");
        AIR_RAID_LAUNCH_TICKS_MELEE = BUILDER.comment("起飞段时长·近战（tick，默认 30 = 1.5 秒）：放烟花后维持「背离敌人 + 抬头」朝向的时长。近战靠这一段把高度拉起来（贴地滑翔位会被清掉），所以比远程长")
                .translation("config.promaid.airRaid.launchTicksMelee")
                .defineInRange("launchTicksMelee", 30, 5, 200);
        AIR_RAID_LAUNCH_TICKS_RANGED = BUILDER.comment("起飞段时长·远程（tick，默认 20 = 1 秒）：远战只求悬停高度、不吃俯冲，故比近战短（爬太高反而够不到地面敌人）")
                .translation("config.promaid.airRaid.launchTicksRanged")
                .defineInRange("launchTicksRanged", 20, 5, 200);
        AIR_RAID_LAUNCH_CLIMB_TAN_MELEE = BUILDER.comment("起飞仰角正切·近战（默认 1.88 ≈ 62°）：1 = 45°、1.88 ≈ 62°、2.75 ≈ 70°。仰角过低她一放烟花就往目标方向压头，几 tick 内贴地、滑翔位被清掉即摔")
                .translation("config.promaid.airRaid.launchClimbTanMelee")
                .defineInRange("launchClimbTanMelee", 1.88, 0.0, 10.0);
        AIR_RAID_LAUNCH_CLIMB_TAN_RANGED = BUILDER.comment("起飞仰角正切·远程（默认 1.0 = 45°）：远战起飞只要够悬停，平飞一段更早进入盘旋")
                .translation("config.promaid.airRaid.launchClimbTanRanged")
                .defineInRange("launchClimbTanRanged", 1.0, 0.0, 10.0);
        AIR_RAID_LAUNCH_RANGE = BUILDER.comment("地面重新起飞的最大水平距离（格，默认 20）：太远就先跑过去再起飞，避免「越炸越远」；只按水平距离算，比她高很多的敌人不受这条限制")
                .translation("config.promaid.airRaid.launchRange")
                .defineInRange("launchRange", 20.0, 0.0, 64.0);
        AIR_RAID_ALTITUDE_TOLERANCE = BUILDER.comment("占位高度容差（格，默认 10）：她比目标低不超过这么多格就视为已占位、直接走原链路（近战俯冲 / 远程盘旋）；同时也是起飞朝向的判据（容差内起飞走「背离 + 抬头」）")
                .translation("config.promaid.airRaid.altitudeTolerance")
                .defineInRange("altitudeTolerance", 10.0, 0.0, 64.0);
        AIR_RAID_JUMP_TICKS = BUILDER.comment("起跳等待上限（tick，默认 3）：先跳一下离地、下一 tick 再放烟花才吃得到推力；这么久还没离地（低矮空间）就放弃本轮")
                .translation("config.promaid.airRaid.jumpTicks")
                .defineInRange("jumpTicks", 3, 0, 20);
        AIR_RAID_FIREWORK_COOLDOWN = BUILDER.comment("烟花最小间隔（tick，默认 30 = 1.5 秒）：两次点火之间的最短间隔")
                .translation("config.promaid.airRaid.fireworkCooldown")
                .defineInRange("fireworkCooldown", 30, 0, 400);
        AIR_RAID_FAN_COOLDOWN = BUILDER.comment("羽扇最小间隔（tick，默认 20 = 1 秒，与原版 getUseDuration 一致）：两次挥扇之间的最短间隔")
                .translation("config.promaid.airRaid.fanCooldown")
                .defineInRange("fanCooldown", 20, 0, 400);
        AIR_RAID_SMASH_RANGE = BUILDER.comment("收翅俯冲触发距离（格，默认 3.5）：水平距离进入此值即取消滑翔、收翅自由落体俯冲")
                .translation("config.promaid.airRaid.smashRange")
                .defineInRange("smashRange", 3.5, 0.5, 32.0);
        AIR_RAID_SMASH_HIT_RANGE = BUILDER.comment("猛击命中判定距离（格，默认 4.0）：按「点到本 tick 位移线段」算距离，俯冲 1~2 格/tick 也不会整段穿过去")
                .translation("config.promaid.airRaid.smashHitRange")
                .defineInRange("smashHitRange", 4.0, 0.5, 32.0);
        AIR_RAID_FORCED_HIT_RADIUS = BUILDER.comment("范围强制命中半径（格，默认 2.5）：身边这个范围内的其他合法敌对目标也会被结算一次猛击（俯冲时判定框经常判不到贴身怪）")
                .translation("config.promaid.airRaid.forcedHitRadius")
                .defineInRange("forcedHitRadius", 2.5, 0.0, 16.0);
        AIR_RAID_SMASH_MIN_FALL = BUILDER.comment("猛击下落加成门槛（格，默认 1.5）：重锤下落加成要求 fallDistance > 1.5（恰好等于 1.5 时加成仍为 0），写回时取比这个值大一点")
                .translation("config.promaid.airRaid.smashMinFall")
                .defineInRange("smashMinFall", 1.5, 0.0, 20.0);
        AIR_RAID_SMASH_MAX_TICKS = BUILDER.comment("猛击段最长（tick，默认 20 = 1 秒）：超时按打空收尾（不摔伤、切回滑翔）")
                .translation("config.promaid.airRaid.smashMaxTicks")
                .defineInRange("smashMaxTicks", 20, 1, 200);
        AIR_RAID_SPEAR_RECOVER_TICKS = BUILDER.comment("长矛空袭·幻翼态接管延迟（tick，默认 10 = 0.5 秒）：先用通用近战空袭的起飞方式（烟花/羽扇/激流/自推鞘翅，消耗照旧）起飞，0.5 秒后整体切换到幻翼的攻击方式与状态机。0 = 起飞当拍就切换")
                .translation("config.promaid.airRaid.spearRecoverTicks")
                .defineInRange("spearRecoverTicks", 10, 0, 100);
        AIR_RAID_SPEAR_MAX_TICKS = BUILDER.comment("长矛空袭·单次俯冲最长（tick，默认 100 = 5 秒）：幻翼态一次 SWOOP 超过这个时长仍未撞上，就提前结束并进入惯性平飞，避免绕着目标无限追")
                .translation("config.promaid.airRaid.spearMaxTicks")
                .defineInRange("spearMaxTicks", 100, 20, 400);
        AIR_RAID_SPEAR_PASS_RANGE = BUILDER.comment("长矛空袭·冲锋前加速距离（格，默认 20，6~48）：幻翼俯冲进入这个距离时，如果身上还有烟花火箭，消耗 1 枚再补一次加速（没有烟花/只有羽扇或自推鞘翅时不补）。")
                .translation("config.promaid.airRaid.spearPassRange")
                .defineInRange("spearPassRange", 20.0, 6.0, 48.0);
        AIR_RAID_SPEAR_BOOST_INTERVAL = BUILDER.comment("长矛空袭·惯性平飞时长（tick，默认 20 = 1 秒）：长矛命中后解除幻翼态、顺着惯性保持水平冲锋继续飞；撞到敌人仍按长矛结算，1 秒后解除飞行（有敌人则回到链路开头重新起飞）。")
                .translation("config.promaid.airRaid.spearBoostInterval")
                .defineInRange("spearBoostInterval", 20, 5, 60);
        AIR_RAID_SPEAR_DECAY_PER_TICK_MIGRATED = BUILDER.comment("长矛空袭·幻翼态速度衰减（历史键，R1083 起已取消：整轮保持进入幻翼态时的速度，本键不再生效，仅保留以兼容旧配置文件）")
                .translation("config.promaid.airRaid.spearDecayPerTick")
                .defineInRange("spearDecayPerTick", 0.0, 0.0, 0.1);
        AIR_RAID_SPEAR_MAX_DECAY = BUILDER.comment("长矛空袭·幻翼态速度下限（0~0.9，默认 0.5）：进入幻翼态时的速度乘 (1 - 本值) 就是本轮最低速度——调大掉速更多、更早收油，调小则保持更快")
                .translation("config.promaid.airRaid.spearMaxDecay")
                .defineInRange("spearMaxDecay", 0.0, 0.0, 0.9);
        AIR_RAID_MAX_PITCH_UP = BUILDER.comment("阶段二俯仰限幅·抬头（度，默认 55）：飞向目标时抬头不超过这个角度")
                .translation("config.promaid.airRaid.maxPitchUp")
                .defineInRange("maxPitchUp", 55.0, 0.0, 89.0);
        AIR_RAID_MAX_PITCH_DOWN = BUILDER.comment("阶段二俯仰限幅·低头（度，默认 70）：飞向目标时低头不超过这个角度（90 = 垂直扎下去）")
                .translation("config.promaid.airRaid.maxPitchDown")
                .defineInRange("maxPitchDown", 70.0, 0.0, 89.0);
        AIR_RAID_ORBIT_RADIUS = BUILDER.comment("远程空袭的盘旋半径（格，默认 10）：以目标为圆心维持的水平距离，靠径向修正拉回圈上\n\n【这个数现在是「区间的近端」而不是固定值】接敌后她的盘旋半径在这个数与下面「离敌最远距离」之间**随机缓动**（每只女仆各不相同、每 4 秒重掷一次），并额外按 UUID 决定旋向（一半顺时针一半逆时针）——所有女仆同一个圆、同一个旋向时，敌人一条射线就能串到对面那只。实际区间 = [min(最远距离, 本值 × 0.75), 最远距离]")
                .translation("config.promaid.airRaid.orbitRadius")
                .defineInRange("orbitRadius", 10.0, 2.0, 48.0);
        AIR_RAID_ORBIT_MAX = BUILDER.comment("锁敌之后离敌的最远距离（格，默认 12，2~64）：远程空袭盘旋时**不会被拉出这个半径之外**——越过它径向修正的增益从 0.5 提到 1.0（双倍往回带），所以\"随机环绕\"不会变成\"越飞越远\"。\n\n它同时是随机环绕区间的**顶点**——盘旋半径在 [min(本值, 盘旋半径 × 0.75), 本值] 里缓动。默认 12 = 盘旋半径 10 的 1.2 倍，所以均值仍落在 10 附近。\n\n注意它**不是**「有效开火距离」：开火那一道门是 airRaid.rangedFireRange（默认 24，超出就不扣扳机、先盘旋拉近），本值只决定\"她绕在哪一圈上\"，一般应当小于等于开火距离。日志搜「随机环绕」看每一轮实际抽到的半径与旋向")
                .translation("config.promaid.airRaid.orbitMax")
                .defineInRange("orbitMax", 12.0, 2.0, 64.0);
        AIR_RAID_MIN_STANDOFF = BUILDER.comment("空袭·离敌最小距离（格，默认 6.0，0~32；0 = 关闭）：「拉开距离」在空袭这边的落地。\n\n【它管三件事】① **远程空袭盘旋半径的硬下限**——盘旋半径的区间近端取 max(盘旋半径 × 0.75, 本值)，所以她绕的那个圈**绝不会**比这条线更近；② **近战空袭的\"先把距离拉开再俯冲\"**——已占好高度但水平距离还没拉开到这条线时，先背离敌人平飞一小段（不俯冲），拉开了才压低机头；③ 同一条线也兜住\"被贴脸\"：贴身怪把她推到这条线以内时，她不会继续压着敌人绕。\n\n【怎么调】调大 = 她离得更远、更安全，但枪械/弹道命中率会随距离下降、也可能超出某些武器射程（一般应当 ≤「有效开火距离」airRaid.rangedFireRange）；调小 = 更贴脸。**近战那一档不会因此打不中**：这条线只作用在\"俯冲之前\"那一段，俯冲一旦开始，瞄准与命中判定一个字不改。被本值顶到超过「离敌最远距离」时以后者为准（区间不会倒挂）。日志搜「拉开距离」")
                .translation("config.promaid.airRaid.minStandoff")
                .defineInRange("minStandoff", 6.0, 0.0, 32.0);
        AIR_RAID_MIN_ABOVE_HEIGHT = BUILDER.comment("空袭·离敌最低高度（格，默认 8.0，0~64；0 = 关闭）：**远程空袭盘旋时的硬地板**——她与目标的**高度差**任何时候都不得低于本值。\n\n【为什么需要】只有软回正时，俯仰有死区、滑翔每 tick 都在掉高、而\"掉高补推\"有 5 秒冷却——三段叠加的结果是高度会持续锯齿，偶尔探到 8 格以下、甚至只剩一两格。\n\n【本值怎么管】它是一条**硬地板**，与上面那条软回正并存、优先级更高：只要高度差低于本值，就把盘旋俯仰**直接钉成最大抬头**（不管误差算出来的角度是多少），于是她立刻转入爬升、绝不会继续往下滑；同时把\"掉高补推\"的触发门槛也提到本值（低于它就算掉高，不必等掉出 10 格带），冷却一好就补推。\n\n【怎么调】调大 = 她更贴着\"始终比敌人高这么多\"、更安全、但更费燃料（补推更频繁）；0 = 关掉地板（软回正 + 5 秒补推）。默认 8 与「期望盘旋高度 10」配成\"目标带 10、地板 8\"——正常时在 10 附近飘，最坏也不低于 8。日志搜「高度地板」")
                .translation("config.promaid.airRaid.minAboveHeight")
                .defineInRange("minAboveHeight", 8.0, 0.0, 64.0);
        AIR_RAID_RANGED_HOLD_HEIGHT = BUILDER.comment("期望盘旋高度（目标上方格数，默认 10）：低于这条高度带就补推——远程空袭的核心是「脚不沾地」，由 3.5 提到 10")
                .translation("config.promaid.airRaid.rangedHoldHeight")
                .defineInRange("rangedHoldHeight", 10.0, 0.0, 64.0);
        AIR_RAID_RANGED_HOLD_GAIN = BUILDER.comment("高度修正增益（默认 5.0）：高度误差 → 俯仰角度的比例系数，越大越急着回到期望高度")
                .translation("config.promaid.airRaid.rangedHoldGain")
                .defineInRange("rangedHoldGain", 5.0, 0.0, 50.0);
        AIR_RAID_RANGED_HOLD_BIAS = BUILDER.comment("高度修正偏置（格，默认 1.0）：给高度误差加一点正偏置，让她略微偏高于期望高度（留余量）")
                .translation("config.promaid.airRaid.rangedHoldBias")
                .defineInRange("rangedHoldBias", 1.0, -20.0, 20.0);
        AIR_RAID_RANGED_BOOST_DROP = BUILDER.comment("掉高容差（格，默认 0.5）：掉出期望高度带这么多格就补一口推（法术 / 激流三叉戟 / 扇子 / 烟花），由 3.0 收到 0.5")
                .translation("config.promaid.airRaid.rangedBoostDrop")
                .defineInRange("rangedBoostDrop", 0.5, 0.0, 20.0);
        AIR_RAID_RANGED_ORBIT_UP_MAX = BUILDER.comment("盘旋抬头上限（度，默认 45）：高度修正抬头时的角度上限")
                .translation("config.promaid.airRaid.rangedOrbitUpMax")
                .defineInRange("rangedOrbitUpMax", 45.0, 0.0, 89.0);
        AIR_RAID_RANGED_ORBIT_DOWN_MAX = BUILDER.comment("盘旋低头上限（度，默认 35）：高度修正低头时的角度上限（低头会掉速掉高，所以比抬头上限小）")
                .translation("config.promaid.airRaid.rangedOrbitDownMax")
                .defineInRange("rangedOrbitDownMax", 35.0, 0.0, 89.0);
        AIR_RAID_RANGED_BOOST_INTERVAL = BUILDER.comment("掉高补推间隔（tick，默认 100 = 5 秒）：两次补推（法术 / 激流三叉戟 / 扇子 / 烟花）之间的最短间隔")
                .translation("config.promaid.airRaid.rangedBoostInterval")
                .defineInRange("rangedBoostInterval", 100, 0, 1200);
        AIR_RAID_RANGED_BOOST_AIM_TICKS = BUILDER.comment("补推抬头窗口（tick，默认 10 = 0.5 秒）：补推成功后就按「抬头朝目标」维持这么久，把推力吃满才会回到盘旋朝向")
                .translation("config.promaid.airRaid.rangedBoostAimTicks")
                .defineInRange("rangedBoostAimTicks", 10, 1, 100);
        AIR_RAID_RANGED_BOOST_PITCH = BUILDER.comment("补推仰角（度，默认 -45 = 抬头 45°）：掉高窗口里朝目标抬头的角度（法术 / 激流三叉戟 / 扇子 / 烟花共用同一口径）")
                .translation("config.promaid.airRaid.rangedBoostPitch")
                .defineInRange("rangedBoostPitch", -45.0, -89.0, 0.0);
        AIR_RAID_RANGED_SHOT_COOLDOWN = BUILDER.comment("远程开火基础间隔（tick，默认 20 = 1 秒）：弓弩的基础射击间隔；快速装填附魔会按比例缩短（最低 4 tick、不超过本值）")
                .translation("config.promaid.airRaid.rangedShotCooldown")
                .defineInRange("rangedShotCooldown", 20, 1, 200);
        AIR_RAID_RANGED_ATTACK_RANGE = BUILDER.comment("远程射程（格，默认 24）：弓弩的 3D 距离射程（枪械用枪械模组自己的射程）；也是远程空袭锁敌的上限")
                .translation("config.promaid.airRaid.rangedAttackRange")
                .defineInRange("rangedAttackRange", 24.0, 4.0, 64.0);
        // 【早期内部六百八十二】空袭·有效开火距离：**只有在这个距离以内才扣扳机**。
        // 反馈原文："远程空袭状态下……女仆在此状态下飞的太远后打枪的准度特别的低。而且似乎某些
        // 行为会阻止女仆开枪。女仆开枪的频率相比于正常的枪械模式要低了很多。"
        // 【为什么不改锁敌】锁敌半径是玩家在 早期内部五百一十三 点名要的 50 格（FlightTargeting.RANGE），
        // 它是"看不看得见她该打的怪"；这里管的是**打得到才算数**——两者是两件事，各留各的口径。
        // 【为什么默认与弓弩射程同一个数】枪械自己的射程（GunCompat.gunMaxRange，现场日志里是 48）
        // 比弓弩的 24 大一倍，于是她在 40+ 格外一路点射：枪械外模 的子弹是**有飞行时间的实体**，
        // 40 格外打一个一直在动的 boss 基本打不中，实测日志里那一段全是"距敌 39.14 / 43.89 格"。 默认取 24 = 和「远程射程」同一个量级（女仆框架 自家枪械任务的中距离带也在这一档）， 超出就不扣扳机、让盘旋的径向修正把她拉回圈上（盘旋半径默认 10）再打。 弓弩那一档本来就只有 24，所以**默认对弓弩一字未改**。0 = 关掉这条门（用武器自己的射程）。
        AIR_RAID_RANGED_FIRE_RANGE = BUILDER.comment("空袭·有效开火距离（格，默认 24，0 = 不限）：只有在她到目标的 3D 距离小于这一条时才扣扳机。\n\n【为什么要有它】枪械模组自己的射程（现场 48 格）比弓弩的 24 大一倍，于是会在 40 格开外一路点射——子弹是有飞行时间的实体，打一直在动的敌人基本打不中，玩家看到的是「打得很远、准度极低」。超出这条距离她**不开火**，改为继续盘旋（盘旋的径向修正会把她拉回半径 10 的圈上）再打。\n\n【锁敌没变】50 格索敌是「看不看得见该打的怪」，这条只管「打得到才算数」。\n\n0 = 关掉这条门（回到「用武器自己的射程」的旧口径）。弓弩的射程本来就是 24，所以默认值对弓弩一字未改。")
                .translation("config.promaid.airRaid.rangedFireRange")
                .defineInRange("rangedFireRange", 24.0, 0.0, 128.0);
        AIR_RAID_RANGED_PUSH_RADIUS_MIGRATED = BUILDER.comment("弹开触发半径（格，默认 3）：怪物贴到这么近就触发「近身弹开」（开关在落地缓冲那页）")
                .translation("config.promaid.airRaid.rangedPushRadius")
                .defineInRange("rangedPushRadius", 3.0, 0.0, 16.0);
        AIR_RAID_RANGED_PUSH_SPEED_MIGRATED = BUILDER.comment("弹开水平速度（默认 0.55）：弹开时施加的、远离威胁方向的水平速度大小")
                .translation("config.promaid.airRaid.rangedPushSpeed")
                .defineInRange("rangedPushSpeed", 0.55, 0.0, 5.0);
        AIR_RAID_RANGED_PUSH_UP_MIGRATED = BUILDER.comment("弹开抬升速度（默认 0.25）：弹开时同时给一点上升速度，避免弹开途中继续下坠")
                .translation("config.promaid.airRaid.rangedPushUp")
                .defineInRange("rangedPushUp", 0.25, 0.0, 5.0);
        AIR_RAID_RANGED_PUSH_TICKS = BUILDER.comment("弹开保持（tick，默认 30 = 1.5 秒）：弹开速度持续施加这么久")
                .translation("config.promaid.airRaid.rangedPushTicks")
                .defineInRange("rangedPushTicks", 30, 0, 200);
        AIR_RAID_DASH_BOOST_MIN_RANGE = BUILDER.comment("【提供速度】位移法术的最小施放距离（格，默认 6）：目标太近就不冲（会直接冲过头/扎进敌人身上）")
                .translation("config.promaid.airRaid.dashBoostMinRange")
                .defineInRange("dashBoostMinRange", 6.0, 0.0, 64.0);
        AIR_RAID_DASH_BOOST_MAX_RANGE = BUILDER.comment("【提供速度】位移法术的最大施放距离（格，默认 28）：目标太远也不冲（冲刺是加速手段、不是位移追击）")
                .translation("config.promaid.airRaid.dashBoostMaxRange")
                .defineInRange("dashBoostMaxRange", 28.0, 0.0, 128.0);
        // ---- 早期内部六百〇六：俯冲段冲刺加速 ----
        // 【机制实证】两条飞行加速手段**都在滑翔时生效**（javap：原版 FireworkRocketEntity 的
        // 推力分支、暮色 PeacockFanItem 的滑翔分支，开头都是 `if (isFallFlying())`）。用户说的
        // "向下朝着敌人俯冲"= 阶段二那一段（滑翔中、朝目标压低机头扎下去）——所以烟花在那里
        // **点得着**（推力沿视线 = 朝着敌人，方向不变）；扇子的推力则带 +1.25 竖直升力，
        // 会把俯冲顶成平飞，所以扇子这一路只借动作与消耗。
        AIR_RAID_DIVE_BOOST = BUILDER.comment("俯冲段冲刺加速（默认开）：近战空袭【朝目标压低机头、一路滑翔扎下去】那一段（= 用户说的「向下朝着敌人俯冲」）按节奏补一口推进，**方向不变**（方向 = 她此刻的朝向 = 朝着敌人）——目的：缩短一轮「起飞→俯冲」的周期 = 提高周期 DPS。\n\n【为什么以前没有】这一段只有一处位移法术的冲刺，烟花与扇子都不参与；而烟花其实在这段**点得着**（滑翔中，原版推力沿视线生效，方向天然不变）。现在把四者收进同一条链路排序：法术 → 激流三叉戟 → 烟花 → 羽扇（见面板下三条）")
                .translation("config.promaid.airRaid.diveBoost").define("diveBoost", true);
        AIR_RAID_DIVE_BOOST_INTERVAL = BUILDER.comment("俯冲段冲刺间隔（tick，默认 30 = 1.5 秒）：两次冲刺之间的最短间隔（与烟花冷却同量级）。俯冲段本身只有 1 秒上下，所以一轮通常吃得到一口；调小 = 一轮能吃几口、冲得更猛（更费烟花）")
                .translation("config.promaid.airRaid.diveBoostInterval").defineInRange("diveBoostInterval", 30, 5, 600);
        AIR_RAID_DIVE_BOOST_MIN_RANGE = BUILDER.comment("俯冲段冲刺·最近距离（格，默认 5）：比这更近就不冲——已经贴脸了，再冲会直接穿过目标（而且再两 tick 就进收翅猛击段了）")
                .translation("config.promaid.airRaid.diveBoostMinRange").defineInRange("diveBoostMinRange", 5.0, 0.0, 64.0);
        AIR_RAID_DIVE_BOOST_MAX_RANGE = BUILDER.comment("俯冲段冲刺·最远距离（格，默认 40）：比这更远就不冲（那是「还没到位」，该走的链路是爬升/盘旋）。默认 40 覆盖「从高空扑到地面」的常见落差")
                .translation("config.promaid.airRaid.diveBoostMaxRange").defineInRange("diveBoostMaxRange", 40.0, 0.0, 128.0);
        AIR_RAID_DIVE_BOOST_IMPULSE = BUILDER.comment("俯冲段冲刺·一口补多少速度（格/tick，默认 0.55）：**只在羽扇那一路用到**——烟花与法术各有自己的冲量（原版推力 / 法术自己的公式），这里是借扇子动作时由本模组补的那一口（方向不变、只加大小），所以刻意不含任何竖直升力。调大 = 冲得更狠")
                .translation("config.promaid.airRaid.diveBoostImpulse").defineInRange("diveBoostImpulse", 0.55, 0.05, 3.0);
        AIR_RAID_DIVE_BOOST_FIREWORK = BUILDER.comment("俯冲段冲刺·用烟花（默认开）：俯冲途中真的点一枚挂载烟花——**消耗 1 枚**，推力由原版给（滑翔中生效、沿视线 = 朝着敌人，方向不变），并照旧让副手亮一下烟花模型、放点火音效")
                .translation("config.promaid.airRaid.diveBoostFirework").define("diveBoostFirework", true);
        AIR_RAID_DIVE_BOOST_FIREWORK_SCALE = BUILDER.comment("俯冲段冲刺·烟花力度倍数（默认 1.4）：\n\n【这一条到底乘的是什么】原版挂载烟花每 tick 做的是 v = v×0.5 + 视线×0.85（`look×0.1 + (look×1.5 − v)×0.5`），即**把速度往「1.7 倍视线」这个不动点上拉**。本模组给俯冲段点的那一枚挂载烟花**额外补一份沿视线的推力**，大小 = 0.85 ×(倍数 − 1)，于是不动点从 1.7 变成 1.7×倍数——默认 1.4 就是「俯冲时那枚烟花把速度拉到 2.38 倍视线」，而不是只把速度改得快一点。\n\n【为什么不是「多发一枚」】要的是「这一枚更狠」，不是「烧得更快」：倍数只改推力大小，**不额外消耗烟花**（仍然一发一枚）。范围 1.0~3.0：1.0 = 完全照原版，调大 = 俯冲更猛。\n\n【只影响俯冲那一段】起飞/爬升/盘旋用的是原版烟花（倍数 1.0），行为一字未改。")
                .translation("config.promaid.airRaid.diveBoostFireworkScale").defineInRange("diveBoostFireworkScale", 1.4, 1.0, 3.0);
        AIR_RAID_DIVE_BOOST_FAN = BUILDER.comment("俯冲段冲刺·用羽扇（默认关）：挥一次扇子换一口加速——挥臂动作 / 音效 / 扇风盒推开贴脸怪 / 原版扣耐久全部照旧，但**不用它那一式推力**（它自带 +1.25 竖直升力、还会把速度往视线×2 收敛，在朝下扎的俯冲里等于把她顶成平飞——这正是「孔雀羽扇好像不行」的由来）。速度改由本模组按「俯冲段冲刺·一口速度」给，方向不变。\n\n【燃料优先级】法术 → 激流三叉戟 → 烟花 → 羽扇：法术不消耗物资、激流只扣三叉戟耐久，两者都在烟花（真的要烧掉一枚）之前")
                .translation("config.promaid.airRaid.diveBoostFan").define("diveBoostFan", false);
        AIR_RAID_DIVE_BOOST_RIPTIDE = BUILDER.comment("俯冲段冲刺·用激流三叉戟（默认开）：俯冲途中挥一次激流三叉戟换一口加速——**方向不变**（那一段她的视线已经被钉在敌人身上，所以这一口天然是「朝下扎得更快」），力度照原版 `3.0 × (1 + 激流等级) / 4` 再整体 ×1.3（I 1.75 / II 2.625 / III 3.5 格/tick），动作也是原版那一记（旋转 20 tick + 按等级的音效），只扣 1 点耐久、**不消耗任何物资**。\n\n【为什么排在烟花之前】烟花是消耗品、这一条只扣耐久，所以有激流三叉戟时先用它，把玩家的烟花省下来。\n\n【总开关】`combat.riptideDash`（激流三叉戟旋转突进）关掉时，这一条也一起退回")
                .translation("config.promaid.airRaid.diveBoostRiptide").define("diveBoostRiptide", true);
        AIR_RAID_RANGED_BOOST_RIPTIDE = BUILDER.comment("掉高补推·用激流三叉戟（默认开）：远程空袭盘旋中掉出高度带时，**先把机头抬到「补推仰角」再沿视线推**原版那一口——这就是 PvP 玩家用激流「向上抬升飞行」的做法（原版激流的方向就是视线，抬头才升得起来）。仰角与其他补推手段共用 `rangedBoostPitch`（默认 -45°，抬头 45°），并照旧开同一个抬头窗口。\n\n【为什么不能照搬起飞那一记】盘旋期她的视线是「绕圈切线」（faceOrbit 摆的），沿它推只在圈上窜一下、抬不起来——所以这一路必须自己摆机头，这也是它单独写一套的原因（见 MaidRiptideBoost）。\n\n【总开关】`combat.riptideDash` 关掉时，这一条也一起退回")
                .translation("config.promaid.airRaid.rangedBoostRiptide").define("rangedBoostRiptide", true);
        BUILDER.pop();

        // ---- 空袭轰炸（早期内部五百八十七）----
        // 需求原文："当包内同时存在黑耀石/基岩，末地水晶时，在空袭近战攻击打出后再次起飞之前
        // 加几步……远程空袭加一个投掷 TNT 的机制……上述提到的爆炸效果，默认不对玩家造成伤害
        // 以及击飞，同时不破坏方块。但都可以在手册内部调试。"
        // 反编译实证：重生锚那一炸是写死的 5.0F，与萤石充能等级无关（充能只决定"炸不炸"），
        // 所以重生锚链路只要 1 颗萤石；末地水晶 6.0F、床 5.0F、TNT 4.0F，详见 MaidBombing。
        BUILDER.comment("空袭轰炸（配置面板：战斗与自保 → 空袭数值 → ⑦ 轰炸）")
                .translation("config.promaid.bombing").push("bombing");
        COMBAT_BOMBING_ENABLE = BUILDER.comment("轰炸总开关（默认开）：关闭 = 末地水晶 / 重生锚 / 床 / TNT 四条链路全部停手；下方各子开关的勾选保留。")
                .translation("config.promaid.bombing.enable").define("enable", true);
        COMBAT_BOMBING_END_CRYSTAL = BUILDER.comment("末地水晶炸弹（默认开）：打完一记之后，背包有末地水晶与黑曜石/基岩时，在目标脚边放底座并挂水晶；关闭 = 不再放水晶。")
                .translation("config.promaid.bombing.endCrystal").define("endCrystal", true);
        COMBAT_BOMBING_RESPAWN_ANCHOR = BUILDER.comment("重生锚炸弹（默认开）：背包有重生锚时放下并充能 1 级（需要萤石、且当前维度重生锚会爆炸）；关闭 = 不再放重生锚。")
                .translation("config.promaid.bombing.respawnAnchor").define("respawnAnchor", true);
        COMBAT_BOMBING_BED = BUILDER.comment("床炸弹（默认开）：背包有床、且当前维度床会爆炸时，朝目标放下；关闭 = 不再放床。")
                .translation("config.promaid.bombing.bed").define("bed", true);
        COMBAT_BOMBING_TNT = BUILDER.comment("TNT 投掷（默认开）：所有战斗任务（近战 / 弓弩 / 三叉戟 / 弹幕 / 枪械 / 飞行战斗 / 第三方战斗任务）在打完一记之后，朝最近的敌人扔 TNT；需要 TNT 与点火料（类打火石优先，其次类火焰弹）。注册名带 tnt 或方块继承 TntBlock 的都算 TNT，认出来哪一件就放它自己那一枚。防误伤：主人与友军绝不作为目标，本模组炸弹的伤害与击飞对主人/友军/她自己都不生效。")
                .translation("config.promaid.bombing.tnt").define("tnt", true);
        COMBAT_BOMBING_FUSE = BUILDER.comment("起爆延迟（tick，默认 10 = 0.5 秒）：放下炸弹之后多久响；这半秒留作动作间隔（她自己免疫自己炸弹的伤害与击飞）。")
                .translation("config.promaid.bombing.fuse").defineInRange("fuse", 10, 1, 200);
        COMBAT_BOMBING_TNT_FUSE = BUILDER.comment("投掷 TNT 的引信（tick，默认 40 = 2 秒）：扔出去到爆炸的时间，调小 = 落地即炸更准、调大 = 更容易被躲开")
                .translation("config.promaid.bombing.tntFuse").defineInRange("tntFuse", 40, 10, 200);
        COMBAT_BOMBING_TNT_INTERVAL = BUILDER.comment("投掷 TNT 的最短间隔（tick，默认 200 = 10 秒）：TNT 已改成【攻击链路末段】投放——她打完一记（近战猛击命中 / 远程开火 / 任意战斗任务攻击冷却刚写入）之后才扔，这条间隔只是两次投放之间的下限，不再是驱动本身。调小 = 打得更凶更费 TNT；老配置里还是 120 / 40 的会在启动时自动迁移到 200")
                .translation("config.promaid.bombing.tntInterval").defineInRange("tntInterval", 200, 10, 1200);
        COMBAT_BOMBING_TNT_SPEED = BUILDER.comment("投掷初速（格/tick，默认 0.9）：水平方向的速度，调大 = 飞得更快更直、调小 = 抛物线更明显")
                .translation("config.promaid.bombing.tntSpeed").defineInRange("tntSpeed", 0.9, 0.1, 3.0);
        COMBAT_BOMBING_BREAK_BLOCKS = BUILDER.comment("轰炸破坏方块（默认关）：关 = 只炸伤害与击退、不动地形（ExplosionInteraction.NONE）；开 = 原版爆炸，照原样炸出坑。**模组自己的 TNT 也归这条管**：她扔出去的模组 TNT（例如等价交换的爆破新星）威力与带不带火仍归它自己，但「破不破方块」跟着这条开关走——关着时那一炸也一个方块都不拆（只收走地形权限；伤害那一半见下面那条「伤到主人/友军」，那一炸同样认得出是她放的）。注意女仆自己放的那几块无论开关都不会留在世界里：黑曜石/基岩到期回收进她背包（背包满落地），重生锚/床起爆即被它们自己那一炸消耗掉")
                .translation("config.promaid.bombing.breakBlocks").define("breakBlocks", false);
        COMBAT_BOMBING_HURT_FRIENDLY = BUILDER.comment("轰炸伤到主人/友军（默认关）：关 = 爆炸归因给女仆，主人与同主女仆既不掉血也不被震（与重锤风爆同一套风免）；开 = 完全不归因的原版爆炸，主人/友军照掉血照被炸飞，女仆自己也吃自己那一发。**她自己扔的模组 TNT（例如等价交换的爆破新星）也归这条管**：关着时那一炸同样认得出是她放的、主人/友军一格血不掉；开着才照它自己的口径来")
                .translation("config.promaid.bombing.hurtFriendly").define("hurtFriendly", false);
        COMBAT_BOMBING_TNT_RANGE = BUILDER.comment("投掷索敌半径（格，默认 12）：战斗任务下她自动找这么近的敌人扔 TNT——照《女仆生存》那套 12 格索敌；调小 = 只贴脸扔，调大 = 主动远投")
                .translation("config.promaid.bombing.tntRange")
                .defineInRange("tntRange", 12.0, 2.0, 64.0);
        COMBAT_BOMBING_TNT_BURST_RATIO = BUILDER.comment("残血连投阈值（默认 0.7 = 七成血以下）：血量比例降到这条线以下时，一次投掷改成连投数发（《女仆生存》的『低血量爆发』思路）")
                .translation("config.promaid.bombing.tntBurstRatio")
                .defineInRange("tntBurstRatio", 0.7, 0.0, 1.0);
        COMBAT_BOMBING_TNT_BURST_COUNT = BUILDER.comment("连投最多几发（默认 3）：残血时一次投出的上限（每发各消耗 1 个 TNT 与 1 份点火料——打火石掉 1 点耐久，烈焰弹消耗 1 个）；1 = 关掉连投")
                .translation("config.promaid.bombing.tntBurstCount")
                .defineInRange("tntBurstCount", 3, 1, 16);
        COMBAT_BOMBING_RECLAIM_SECONDS = BUILDER.comment("炸弹底座回收延迟（秒，默认 10，0 = 起爆即回收）：末地水晶链路里那块黑曜石 / 基岩在起爆后**留在原地**这么久，再由她**收进自己的背包**——黑曜石留着才能看出『水晶是放在黑曜石上』那副样子。回收进她自己的背包；**背包满就掉在她脚下**（与挖矿 / 搭路的方块回收同一口径）；重生锚 / 床不进这张表：它们自己那一炸就把方块消耗掉了")
                .translation("config.promaid.bombing.reclaimSeconds")
                .defineInRange("reclaimSeconds", 10, 0, 600);
        COMBAT_BOMBING_PLACE_GAP = BUILDER.comment("放置间隔（tick，默认 10 = 0.5 秒）：先放下黑曜石 / 重生锚 / 床，停这么久再挂末地水晶 / 给她充能——不然两步是同一瞬间完成的，玩家根本看不出中间有过动作。0 = 不间隔")
                .translation("config.promaid.bombing.placeGap").defineInRange("placeGap", 10, 0, 40);
        COMBAT_BOMBING_DIMENSION_GUARD = BUILDER.comment("维度闸（默认开）：只在这个维度『原版真的会炸』时才开放重生锚 / 床链路——判据就是原版 use() 里判断要不要炸的那两句（重生锚看 respawnAnchorWorks、床看 bedWorks）。其他模组新增的维度只要把这两条写成『能用』，这两条链路就整段不开放，不会在『那个维度根本炸不了』的地方硬炸。关掉 = 只看材料、不看维度")
                .translation("config.promaid.bombing.dimensionGuard").define("dimensionGuard", true);
        COMBAT_BOMBING_ANCHOR_NEEDS_GLOWSTONE = BUILDER.comment("重生锚需要萤石（默认开 = 原版口径）：重生锚 0 级充能右键不炸（充能只决定『炸不炸』、不决定『炸多狠』，那一炸固定 5.0），所以炸之前要 1 颗萤石把等级从 0 顶到 1——链路是「先放锚（摆臂）→ 副手换成萤石 → 充能（摆臂）→ 0.5 秒后挥臂，正好压上它自己那一炸」。关掉 = 不消耗萤石，她直接替你把那 1 级补上（照样有充能音效与动作）")
                .translation("config.promaid.bombing.anchorNeedsGlowstone")
                .define("anchorNeedsGlowstone", true);
        COMBAT_BOMBING_BOMB_INTERVAL = BUILDER.comment("轰炸最短间隔（tick，默认 200 = 10 秒）：整条轰炸链路（黑曜石+末地水晶 / 重生锚+萤石 / 床）两次之间的下限——轰炸已经挂进攻击链路（**打完一记之后**才放），这条只是下限；推广到所有攻击模式之后，不加下限会在几秒内烧光她的黑曜石 / 水晶。缺料那一下不占用间隔")
                .translation("config.promaid.bombing.bombInterval")
                .defineInRange("bombInterval", 200, 10, 2400);
        COMBAT_BOMBING_POSE = BUILDER.comment("副手动作表现（默认开）：放置黑曜石/重生锚/床、给重生锚充能、投掷 TNT 时，副手短暂举起她正在用的那一件（方块 / 萤石 / 打火石）——『好像真的打了一下』就是靠它，起爆那一刻还会再举一次。关掉 = 副手全程不被换，只剩挥臂 / 音效 / 爆炸（挥臂是打斗反馈，不归这个开关管）。半路关掉也不会把她的盾牌 / 食物留在手上：还原逻辑独立于开关")
                .translation("config.promaid.bombing.pose").define("pose", true);
        COMBAT_BOMBING_PINK_MARK = BUILDER.comment("女仆放置物的淡粉色标记（默认开，纯客户端）：她刚放下的黑曜石/重生锚/床、刚挂上的末地水晶、刚扔出的 TNT 会套一层很淡的粉色描边与填充，便于分辨「哪些是女仆放的」")
                .translation("config.promaid.bombing.pinkMark").define("pinkMark", true);
        COMBAT_BOMBING_PINK_FIRE = BUILDER.comment("爆炸火焰改粉色（默认开）：**只有她自己那一炸点着的火换成粉色**（重生锚 / 床那一炸会按原版口径在地上留火）。换的时机是「边点边换」：那一炸点着的每一格直接生成为粉色火，与距离无关（一炸 119 格全部直接变粉）。**世界里别的火一概不碰**——打火石 / 闪电 / 岩浆 / 别的模组 /早先留下的原版火，本模组既不换也不灭（早先「全都换」，那等于顺手把全世界的火蔓延关掉，是越界）。粉火长这样：粉色火焰贴图 + 粉色火星，不蔓延、几秒后自己熄灭。关 = 保持原版橙色火。注意末地水晶与 TNT 原版都是 fire=false、本来就不留火，所以这条对它们没有可见变化")
                .translation("config.promaid.bombing.pinkFire").define("pinkFire", true);
        COMBAT_BOMBING_FIRE_RENDER = BUILDER.comment("粉色火焰渲染（默认开）：关掉之后粉色火**还在那个位置**（熄灭逻辑、伤害判定照旧按下面那条走），只是不画出来——相当于「看不见的火」。想彻底不要火请关上面那条『爆炸火焰改粉色』")
                .translation("config.promaid.bombing.fireRender").define("fireRender", true);
        COMBAT_BOMBING_FIRE_PROTECT = BUILDER.comment("火焰伤害保护（默认开）：她炸出来的这种粉色火对**玩家与女仆**完全无效——既不点燃也不掉血（其它生物照常被烧，她扔的毕竟是炸弹）。只保护**她这一炸点着的粉火**：别处的火（你自己点的 / 岩浆 / 别的模组 / 早先留下的原版火）是原版规则，本模组不碰。关掉 = 照原版口径烧人（与站在普通火里一样）")
                .translation("config.promaid.bombing.fireProtect").define("fireProtect", true);
        COMBAT_BOMBING_TNT_TRACK = BUILDER.comment("TNT 追踪飞行（默认开）：扔出去的 TNT 在**离手后的一小段时间里**朝目标方向拐一点弯——**只改方向、速度不变**（目标跑得快也更容易吃到）；关 = 纯弹道抛物线。追多久见下面那条『TNT 追踪时长』")
                .translation("config.promaid.bombing.tntTrack").define("tntTrack", true);
        COMBAT_BOMBING_TNT_TRACK_TICKS = BUILDER.comment("TNT 追踪时长（tick，默认 20 = 1 秒，0 = 不追踪）：扔出去之后只在这段时间内修正方向，之后按当时方向直飞——1 秒是『稍微修一下准度』又不至于像在飞导弹的量；另外每 tick 最多转 5 度（限转角），所以观感是一段平滑小弧线，不会一离手就折线乱拐。\n\n【撞到敌人一定会炸（物理体积）】扔出去的 TNT 撞上敌人、或落地后敌人撞上来，都会在接触点**立刻引爆**（不再从敌人身上穿过去）——这条判定不受上面「追踪飞行」与本条时长影响，开不开追踪都有")
                .translation("config.promaid.bombing.tntTrackTicks").defineInRange("tntTrackTicks", 20, 0, 200);
        BUILDER.pop();

        // ---- 第三方玩法模式黑名单（早期内部五百九十 傀儡师禁切入；早期内部九百九十二 加 拔刀剑/战斗模式——可切入、切入后让位） ----
        //   口径：只有傀儡师禁止自主切入；拔刀剑/战斗模式可被自主切换切进去，
        //   切进去之后本模组战术全体让位、敌人清除后照常还原（见 com.maidsmart.compat.MaidModeCompat）
        BUILDER.comment("第三方模组兼容").translation("config.promaid.compat").push("compat");
        COMPAT_PUPPET_BLACKLIST = BUILDER.comment("第三方玩法模式黑名单（默认开）：三类自带一整套战斗玩法的模组任务自动列入——《傀儡装配》的「傀儡师」、《车万女仆：真正的力量》的「拔刀剑模式》、《史诗战斗联动》的「战斗模式」—— ① 自主参战与 LLM 自主切换能把「拔刀剑模式 / 战斗模式」当普通战斗任务切进去，「傀儡师」永不切入；② 切进去之后（不管谁切进去的），本模组的战术与行动（单兵走位/跳劈/举盾、投弹与轰炸、威胁驱动、走位独占、自动换装、排班换段）全体让位，只保留那个模组原汁原味的玩法，敌人清除后照常还原回战斗前任务；保命动作（自保/落地水/防火/宠物免疫）不在让位之列。没装对应模组时名单等于空，什么都不影响")
                .translation("config.promaid.compat.puppetBlacklist").define("puppetBlacklist", true);
        // R1227：自填让位名单——内置五条（傀儡师 / 拔刀剑 / 战斗动画外模 / 权威血量近战·远程）之外，
        // 玩家还能点名"同样自带一整套战斗玩法"的任务；命中后与内置条目完全同一套让位口径。
        COMPAT_YIELD_TASKS = BUILDER.comment("额外让位的第三方任务（默认空 = 只用内置五条）：一行一条「任务UID」或「任务UID=显示名」，逗号或换行分隔，例如 maidspell:*（万法皆通全部任务）、some_mod:some_combat_task=某模组战斗。\n\nUID 里的 :* 是命名空间通配。列进来的任务与内置五条同口径：她处在这个任务里时，本模组的单兵走位/跳劈/举盾、投弹与轰炸、威胁驱动、走位独占、自动换装、排班换段全体让位，只留那个模组自己的玩法；保命动作（自保/落地水/防火/宠物免疫）不受影响。\n\n【什么时候要加】那个模组自己也有索敌与位移（法术近战、拔刀剑、载具战斗之类），两套战斗体系叠在一起会互相抵消——表现是站在原地反复衡量怎么接近、只盯着第一个目标不动。内置已收录：傀儡师、拔刀剑模式、战斗模式、万法皆通近战/远程。")
                .translation("config.promaid.compat.yieldTasks")
                .defineList("yieldTasks", java.util.List.of(), o -> o instanceof String s && !s.isBlank());
        BUILDER.pop();

        // ---- 搭路（早期内部：主人在上方一定距离内 → 垫方块靠近，默认关） ----
        BUILDER.comment("搭路设置").translation("config.promaid.bridge").push("bridge");
        BRIDGE_ENABLED = BUILDER.comment("搭路（默认开）：她背包有可放置方块、周围无威胁时，朝主人方向铺方块搭桥/搭高靠近（借鉴僵尸搭方块追人；搭的方块到期自动回收）")
                .translation("config.promaid.bridge.enabled").define("enabled", true);
        BRIDGE_MAX_DIST = BUILDER.comment("搭路触发距离（格，默认 32）：主人【高于女仆】需垂直搭高时的启动上限——超过交给传送/跟随；平路/低高差追逐（主人不低于女仆）不受此限制，水平多远都启动平桥追逐")
                .translation("config.promaid.bridge.maxDist").defineInRange("maxDist", 32, 2, 32);
        BRIDGE_AIR_MAX_DIST = BUILDER.comment("空中搭桥触发距离（格，默认 50）：主人【高于女仆】需爬高/或女仆已在空中时，主人再远也直接铺桥走过去——空中没有'走路过去'的选项；设为 0 关闭远距铺桥（只保留近距逻辑）。平路/低高差追逐（主人不低于女仆）已不受任何距离上限约束")
                .translation("config.promaid.bridge.airMaxDist").defineInRange("airMaxDist", 50, 0, 128);
        BRIDGE_MIN_DY = BUILDER.comment("竖直搭高门槛（格，默认 10）：主人比女仆高出的格数达到此值才原地垫柱/斜上台阶（小于此值只走路跟随，不浪费方块）；0 = 不限。键名沿用 minDy，已存档的配置文件会继续用其中写明的数值，需要在面板里改一次才生效")
                .translation("config.promaid.bridge.minDy").defineInRange("minDy", 10, 0, 64);
        BRIDGE_MIN_FLAT_H = BUILDER.comment("水平搭桥门槛（格，默认 5）：女仆与主人的【水平距离】达到此值才铺平桥（0 = 不限）。与「平桥启动水平距离」取较大者生效——后者管启动，这一项管 tick 内每一步的铺块判定")
                .translation("config.promaid.bridge.minFlatH").defineInRange("minFlatH", 5, 0, 64);
        BRIDGE_MIN_DOWN_DY = BUILDER.comment("下搭门槛（格，默认 0 = 不限）：主人低于女仆的格数达到此值才走下行台阶往下铺；0 表示任意高度差都往下搭")
                .translation("config.promaid.bridge.minDownDy").defineInRange("minDownDy", 0, 0, 64);
        BRIDGE_MIN_RADIUS = BUILDER.comment("搭路最小球面半径（格，默认 4）：以女仆为圆心的 3D 欧氏距离（竖直+水平一起算）——主人在此球面内（只近不高）不启桥靠跟随走路；球面外才启桥：高度差够→垂直搭高，竖直差不多+水平远+前方脚下悬空（低头没路）→平铺搭桥；实心地面平路纯走导航不启桥（防反复启停抖动）")
                .translation("config.promaid.bridge.minRadius").defineInRange("minRadius", 4, 4, 8);
        // R1543：启动与收手拆成两个距离，照飞行跟随的 25/5 做滞回——
        // 旧版启动 8、收手 2.5，启动后一靠近门槛就反复 start/stop；
        // 现在 10 起手、5 收手，中间 5 格是明确的"继续搭"区间。
        BRIDGE_START_DIST = BUILDER.comment("搭路启动距离（格，默认 10）：水平或向上竖直距离达到此值才启动（平桥/搭高共用）；与收手距离分开，形成 10→5 的滞回")
                .translation("config.promaid.bridge.startDist").defineInRange("startDist", 10.0, 2.0, 64.0);
        BRIDGE_STOP_DIST = BUILDER.comment("搭路收手距离（格，默认 5）：启动后主人进到这个 3D 距离内才收手，不会在启动门槛上反复启停")
                .translation("config.promaid.bridge.stopDist").defineInRange("stopDist", 5.0, 1.0, 32.0);
        BRIDGE_START_H_DIST = BUILDER.comment("平桥启动水平距离（格，默认 10）：与「搭路启动距离」取较大者；达到此值且朝主人方向前方脚下悬空才启动水平搭桥")
                .translation("config.promaid.bridge.startHDist").defineInRange("startHDist", 10.0, 8.0, 64.0);
        BRIDGE_THREAT_DIST = BUILDER.comment("搭路威胁半径（格，默认 8）：周围此范围内有敌对生物时不搭路（塔会被拆/搭一半挨打）；刷怪频繁的整合包里可再调小，过大会导致搭路几乎永不触发")
                .translation("config.promaid.bridge.threatDist").defineInRange("threatDist", 8, 4, 32);
        // 早期内部一百二十二（反馈："女仆搭方块速度不要跟玩家有过大出入，可以
        // 稍微快一点"）：原版无放置冷却，玩家持续搭约 4~6 块/秒（人手点击上限）。
        // 早期内部二百一十五（反馈"搭建速度过快容易失足摔死——降低默认搭建速度"）：
        // 默认定格 4 tick/块（≈5 块/秒，只比玩家快一档）；2 tick ≈10 块/秒太快
        BRIDGE_STEP_COOLDOWN = BUILDER.comment("搭路节奏（tick/块，默认 4）：每垫一块方块的最短间隔——越小铺得越快（默认 4 tick ≈ 5 块/秒 = 比玩家手速 4~6 块/秒略快一点点；2 tick ≈ 10 块/秒太快，连续跳块容易失足摔死）")
                .translation("config.promaid.bridge.stepCooldown").defineInRange("stepCooldown", 4, 2, 40);
        BRIDGE_PLACED_LIFETIME = BUILDER.comment("搭路方块清理时间（秒，默认 3）：垫的方块放置 N 秒后自动变掉落物回收（女仆站在上面时延后）——与搭块速度联动：默认节奏下同时存在约 20~30 块，不会堆积成片")
                .translation("config.promaid.bridge.placedLifetime").defineInRange("placedLifetime", 3, 1, 60);
        BRIDGE_RECLAIM_TO_MAID = BUILDER.comment("搭路方块回收进背包（默认开，全局开关——搭路/挖矿/伐木/战斗搭方块一切女仆搭的垫脚方块都适用）：开启后到期/被摧毁的垫脚方块不掉落地面，同维度内无论女仆离得多远都直接塞回【搭它的那只女仆】的背包——只有她死亡、或她已在另一个维度、或她背包满了才落地；关闭则一律恢复掉落物落地")
                .translation("config.promaid.bridge.reclaimToMaid").define("reclaimToMaid", true);
        // ---- 早期内部六百八十【搭方块禁用名单】
        // 单一口径在 com.maidsmart.tool.MaidBuildBlockFilter#isBlacklistedBuildBlock（五个消费方
        // 全走 MaidBuildBlockFilter.isUsableBuildBlock，所以这条规则天然覆盖
        // 自保搭高 / 挖矿 / 伐木 / 搭路）；"什么算原版天然"那张表在 com.maidsmart.tool.NaturalBlocks。
        // BRIDGE_BUILD_ALLOWED），重启配置后照旧生效。
        BRIDGE_BUILD_ONLY_NATURAL = BUILDER.comment("搭方块只用原版天然方块（默认开）：开 = 女仆垫脚/搭高/搭桥只能用【原版天然方块】（石头/圆石/泥土/沙砾/原木/矿石/下界岩这类从地形里挖得到的；表见 NaturalBlocks，共一百多项）——合成品（木板/玻璃/石砖/羊毛/混凝土…）与【全部模组方块】默认都不许用，防她把你的建材和模组方块当垫脚石糟蹋；关 = 除下面「禁用名单」外都放行。无论开关如何，沙子/沙砾这类下落方块、仙人掌/岩浆块这类伤害方块、床/门/高植物这类两格方块本来就一直不许搭（那是另外几条判定，不受本开关影响）")
                .translation("config.promaid.bridge.buildOnlyNatural").define("buildOnlyNatural", true);
        BRIDGE_BUILD_FORBIDDEN = BUILDER.comment("搭方块禁用名单（完整注册名，逗号分隔；默认空）：面板「移动与行为 → 搭路 → 搭方块禁用名单」里点成【红框✖】的方块都记在这里——被记下的方块女仆绝不拿来垫脚/搭高/搭桥（自保搭高/挖矿/伐木/搭路/指标石五个链路同时生效）。这是「显式禁用」，优先级最高：即使它本来在天然方块表里也会被禁（例如把 minecraft:cobblestone 写进来 = 连圆石都不许搭）。带不带 minecraft: 前缀都认；留空 = 没有额外禁用")
                .translation("config.promaid.bridge.buildBlacklist")
                .defineList("buildBlacklist", java.util.List.of(), o -> o instanceof String s && !s.isEmpty());
        BRIDGE_BUILD_ALLOWED = BUILDER.comment("搭方块放宽名单（完整注册名，逗号分隔；默认空）：面板里被【取消勾选（绿框✔ = 允许）】的方块记在这里，是「默认禁止」的例外——最典型的用法就是在面板里把想让她用的模组方块点成允许。优先级高于「禁用名单」，也高于「只用原版天然方块」那条默认规则；带不带 minecraft: 前缀都认")
                .translation("config.promaid.bridge.buildWhitelist")
                .defineList("buildWhitelist", java.util.List.of(), o -> o instanceof String s && !s.isEmpty());
        // 早期内部十七：战斗方块清理时间（默认 60 秒——战斗节奏多变女仆可能在
        // 塔上待一阵，比挖矿/搭路的 10 秒长；早期内部十八：女仆踩着时刷新计时，走开后
        // 每块还有完整寿命缓冲，不会整塔瞬间塌）
        // 早期内部三百六十六：寿命 60→30 秒（要求"利落"）；女仆还站在上面的
        // 方块照旧刷新计时（走开后才开始倒数），塔上狙击/守势不受影响
        COMBAT_PLACED_LIFETIME = BUILDER.comment("战斗搭方块清理时间（秒，默认 10）：自保（搭高/搭桥）与高地狙击搭的方块 N 秒后自动回收；女仆还站在上面的方块会刷新计时（走开后才开始倒数），不会把她摔下去")
                .translation("config.promaid.combat.placedLifetime").defineInRange("combatPlacedLifetime", 10, 3, 600);
        BUILDER.pop();

        // ---- 早期内部六百一十五【飞行跟随：整块从 [bridge] 搬出来，与搭路平级】----
        // 用户
        // 它此前挂在 [bridge] 里只有一个理由：六百〇八 的实现位置是"轮到该搭路时的替代路径"。
        // 但它本身是**独立的一整套玩法**（自己的开关、自己的两个距离、两个省料开关），与搭路共用
        // 一节只会让"我只想调飞行"的人在一堆搭路参数里翻。**升级注意**：老配置里 [bridge] 下的
        // flightFollow / flightFollowDist / flightFollowFirework / flightFollowElytra 四行
        // **不再生效**（Forge 不会替你把值搬过来）——要沿用旧设置请手动搬进 [flightFollow]；
        // 面板上它也从「移动与行为 → 搭路」搬到了平级的「移动与行为 → 飞行跟随」。
        BUILDER.comment("飞行跟随设置").translation("config.promaid.flightFollow").push("flightFollow");
        FLIGHT_FOLLOW_ENABLED = BUILDER.comment("飞行跟随（默认开）：开启后，她本来要【搭路】追你的时候（同一档判定）——只要你离她超过下面那条【起手距离】、你俩之间【没有方块阻挡视线】、她包里又有【鞘翅 + 能飞的道具（烟花火箭 / 孔雀羽扇 / 能上天的位移法术，三选一）】、威胁半径内也没有敌对生物，她就不铺方块改穿鞘翅飞过来（起飞与推进跟空袭一模一样，只是目标换成了你）。你进到【收手距离】（见下面那条，默认 5 格）内就收手交回普通跟随——进半径时**解除烟花给的推进矢量**（收掉还挂着的助推烟花 + 速度归零），之后自然滑翔、落地还回胸甲，与空袭打完一波同款；你飞远了会再飞一趟。**所有任务模式通用**（两个空袭任务**未接敌**时也照飞；真在打/真有活干才让位）。**位移法术也算「可以飞行的道具」**——只带法术书、不带烟花的女仆照样起飞（用法术那一支沿用空袭的「位移法术·起飞/补高」开关；它不消耗物资，所以下面那条「消耗烟花」管不到它）。属于观赏玩法（会烧烟花、磨鞘翅耐久），不想要可在面板关掉；关掉后她恢复「搭路追人」。【坐标档】：`/maid_smart elytra_goto <x> <y> <z> [女仆]` 可以让指定的女仆**飞向一个坐标**（走的就是这条链路，判定/起飞/补推/收手完全同款；到点/超时 60 秒/出现威胁即收手，之后交回普通跟随）——来源是粉丝 Roderick32 的「鞘翅赶路」分支，我们只取了他那份实现里「目标可以是一个坐标」这一件本链路没有的能力")
                .translation("config.promaid.flightFollow.enabled").define("enabled", true);
        FLIGHT_FOLLOW_DIST = BUILDER.comment("飞行跟随·起手距离（格，默认 25）：你离她超过这个 3D 距离才起飞追——**更近的距离走路/搭路本来就够得着**，犯不上烧烟花（值太小会太灵敏：她稍微走出去一点就起飞）。范围 3~128。\n\n【起手与收手是两个不同的球】起手 = 这一条（默认 25），收手 = 下面那条（默认 5），默认档留 20 格迟滞——两个门槛分开，避免只有一个球时在边界上来回起降。\n\n注意：老存档的配置文件里若已写着 dist = 5，Forge 不会替你改大，想用新默认请删掉那一行或手动改成 25")
                .translation("config.promaid.flightFollow.dist").defineInRange("dist", 25.0, 3.0, 128.0);
        FLIGHT_FOLLOW_END_DIST = BUILDER.comment("飞行跟随·收手距离（格，默认 5）：你进到这么近（3D 距离）就中断本趟、交回普通跟随，并**解除烟花给的推进矢量**（收掉还挂着的助推火箭 + 速度归零——不然她会带着 1.7 格/tick 的动量从你身边冲过去）。范围 1~64。\n\n【必须比起手距离小】写成大于等于起手距离时，她会「一起飞就已经在收手半径内」= 起飞即刻收手、一次都飞不起来。所以本模组会自动把它压到「起手距离 − 1」以内（面板/日志里生效的那个值才是实际值；默认 25 / 5 用不到这条兜底）")
                .translation("config.promaid.flightFollow.endDist").defineInRange("endDist", 5.0, 1.0, 64.0);
        FLIGHT_FOLLOW_CONSUME = BUILDER.comment("飞行跟随·是否消耗飞行物（默认开）：一个开关同时管三样——烟花火箭每次补推扣 1 枚、激流三叉戟每次推进扣 1 点耐久、鞘翅每 20 tick 扣 1 点耐久。关 = **照旧要求背包里有能飞的道具**（烟花 / 孔雀羽扇 / 能上天的位移法术任一，它是她能飞的凭证），但这一趟飞行不再产生任何损耗（纯观赏档）。\n\n【边界】只管飞行跟随这一条链路：空袭的起飞/抬升/俯冲是战斗动作，照旧消耗；位移法术本来就不消耗物资，开与关都一样（按自己的冷却放）；背包里有烟花时依旧先烧烟花（有羽扇先挥扇），顺序不变。")
                .translation("config.promaid.flightFollow.consume").define("consume", true);
        FLIGHT_FOLLOW_BOOST = BUILDER.comment("加速跟随（默认关）：飞行跟随途中更积极地补推，把和主人之间的距离压住。\n\n【开着时】只要还没进到收手距离（下面那条「收手距离 endDist」，默认 5 格），不管高度差和当前速度如何都会补一口推进（烟花 / 孔雀羽扇 / 激流三叉戟，按原顺序取用），补推冷却从 30 tick 缩到 10 tick（0.5 秒）——阈值与收手距离同源，进了收手距离这条链路本来也就停了。\n\n【关着时】保持原来的「掉了才补」：比主人低 0.5 格以上、或水平速度掉到 0.35 格/tick 以下才补，冷却 1.5 秒。\n\n【代价】更频繁 = 更烧料：烟花/三叉戟耐久消耗随补推次数上升，鞘翅耐久照旧按时间扣。不想要消耗可在上面那条「是否消耗飞行物」关掉。")
                .translation("config.promaid.flightFollow.boostFollow").define("boostFollow", false);
        BUILDER.pop();

// ---- 早期内部六百一十六【压缩盒：一格 114514 个，放进女仆背包算她背包的延伸】----
        // 用户
        //
        //
        // 只有两条可调：她要能"看见"盒子（女仆侧开关）与每格上限。格数固定 5（用户点名的），
        // 界面的交互方式与那一堆原版数量字段的坑写在 CHANGELOG 与 CompressionBoxData 里。
        BUILDER.comment("压缩盒设置").translation("config.promaid.compressionBox").push("compressionBox");
        COMPRESSION_BOX_MAID_EXTENSION = BUILDER.comment("压缩盒·女仆背包延伸（默认开）：开 = 背包里的压缩盒，她的取物/数物代码当它是背包尾部（每个盒子追加 5 格）——找材料、拿食物、取建材都会先看盒子里有没有；关 = 盒子只是个普通收纳道具，她的代码看不见里面的东西。\n\n注意两条硬边界（都与原版把数量写成一字节 / 有取值范围有关，详见 CHANGELOG）：\n- 她一次最多从盒子里拿 64 个（大堆留在盒子里）——不然 114514 个塞进她背包会在存档时被截断；\n- 她的『背包等级』截断（小/中/大背包可用格数）那条路（getAvailableInv）看不见盒子，只有 getMaidInv 这条路看得见。")
                .translation("config.promaid.compressionBox.maidExtension").define("maidExtension", true);
        COMPRESSION_BOX_MAX_STACK = BUILDER.comment("压缩盒·每格上限（默认 114514 = 用户点名的那个数，范围 64~1000000）：盒子里**每一格**能堆多少个。写小一点（比如 1000）更符合直觉，写大一点纯粹是为了那个梗；**往下调不会删已有的东西**（已存的堆只在下次写入时被夹到新上限）。\n\n放进女仆背包时她仍然一次只拿 64（原版堆叠口径，见上一条）。")
                .translation("config.promaid.compressionBox.maxStack").defineInRange("maxStack", 114514, 64, 1000000);
        BUILDER.pop();

        // ---- 杂项 ----
        BUILDER.comment("杂项设置").translation("config.promaid.misc").push("misc");
        MISC_COOK_RADIUS = BUILDER.comment("烧制任务熔炉搜索范围")
                .translation("config.promaid.misc.cookRadius").defineInRange("cookRadius", 16, 4, 48);
        MISC_BREW_RADIUS = BUILDER.comment("酿造任务酿造台搜索范围")
                .translation("config.promaid.misc.brewRadius").defineInRange("brewRadius", 16, 4, 48);
        MISC_PROCESS_COOLDOWN = BUILDER.comment("烧制/酿造处理间隔（tick）")
                .translation("config.promaid.misc.processCooldown").defineInRange("processCooldown", 40, 10, 200);
        // 早期内部一百五十七：熔炉兼容矿物类可烧制物
        MISC_COOK_SMELT_ORES = BUILDER.comment("熔炉烧矿物（默认开）：烧制任务里背包没有食材时，兼容带矿物/原料标签（forge:ores、minecraft:*_ores、forge:raw_materials 等）且当前世界有熔炉配方的物品——铁矿石/粗铁/金矿石/远古残骸等照常放进熔炉烧；关闭 = 只烧食材白名单")
                .translation("config.promaid.misc.cookSmeltOres").define("cookSmeltOres", true);
        // 早期内部一百八十二：通用可烧制物回退——治"女仆只投燃料不投烧制物"
        MISC_COOK_SMELT_ANY = BUILDER.comment("烧任何可烧制物（默认开）：背包没有食材白名单/矿物标签物品时，回退喂任何【当前世界有熔炉配方 且 非装备类】的物品——沙子→玻璃、圆石→石头、原木→木炭、各类模组食材/模组粗矿等都能喂（装备类永不熔：铁金钻石工具盔甲等有烧成粒配方的会被排除）；关闭 = 只按「熔炉烧矿物」+食材白名单喂")
                .translation("config.promaid.misc.cookSmeltAny").define("cookSmeltAny", true);
        // 早期内部一百八十三：散步行为——治 女仆框架 原生散步又少又慢又近（0.3 倍速/5 格/
        // 概率 0.001×0.09²≈平均一两小时才走一次）
        MISC_STROLL_ENABLED = BUILDER.comment("空闲散步（默认开）：女仆空闲时按间隔主动散步——替代 TLM 原生散步（原生只有 0.3 倍速、5 格半径、概率约每两小时才触发一次）；战斗/自保/站桩工作/有移动目标时不打扰")
                .translation("config.promaid.misc.strollEnabled").define("strollEnabled", true);
        // 早期内部六百六十六：上限 24000 → 1728000（24 小时）。旧上限只有 20 分钟，玩家
        // 想"基本别乱跑"就得填更大的数——而 ModConfigSpec.set() **不做范围校验**（javap 实证：
        // 它只把值写进 nightconfig，范围是**下次加载读文件时**才被 correct() 钳的），于是
        // "填 4000000、看着像写进去了、重进游戏变成上限（或根本没生效）"，玩家只会觉得
        // "这个数调不动"。现在上限放到 24 小时，面板侧也补了越界红字与钳位提示
        // （见 PromaidConfigScreen.setIntInRange 的注释）。
        MISC_STROLL_INTERVAL = BUILDER.comment("散步间隔（tick，默认 200=10 秒，范围 20~1728000）：空闲女仆每隔这么久散步一次（找得到落点就走，找不到顺延）。想让她基本不散步就填大值（1728000 tick = 24 小时），或直接把「空闲散步」开关关掉")
                .translation("config.promaid.misc.strollInterval").defineInRange("strollInterval", 200, 20, 1728000);
        MISC_STROLL_RADIUS = BUILDER.comment("散步半径（格，默认 16，范围 4~128）：每次散步在周围这个半径内随机选点（排班/在家模式下不会超出「排班活动半径」）")
                .translation("config.promaid.misc.strollRadius").defineInRange("strollRadius", 16, 4, 128);
        MISC_STROLL_SPEED = BUILDER.comment("散步速度倍率（默认 0.4；范围 0.05~2.5）：这是**女仆基础移动速度的几成**——女仆的基础移动速度属性是 0.7（原版 LivingEntity 的默认值，玩家是 0.1），倍率就乘在它上面。\n\n【对照表】实际格/秒不是线性的（慢到一定程度她会一步一顿，寻路每格重新判定），下面这些数是「走一段路的平均速度」（玩家走路 4.32 格/秒、跑步 5.61）：\n 0.1~0.2 → 0.1（几乎不走，像卡住）\n 0.3 → 1.9　0.4 → 3.3（默认）　0.5 → 4.9（≈玩家走路）\n 0.6 → 6　0.7 → 8（比玩家跑步还快）　1.0 → 14（鬼畜）\n（同一档换地形/机器会有大约 ±20% 波动）\n\n注意 0.2 以下几乎不走，好用的慢档是 0.3~0.4。\n\n游戏里可以用 /maid_smart stroll speed <值> 当场改，/maid_smart stroll check 会把她**自己**的基础移速属性、参考表和当前门禁打出来，/maid_smart stroll go 让她走一次 24 格直线再 check 就能看到实际格/秒。\n\n这一项现在同时也是**干活闲逛 / home 漫游的速度**：烧制/酿造/宰杀「没活可干」时的闲逛、以及 home 模式的漫游/巡逻，都改用这一项。默认 0.4 ≈ 3.3 格/秒，慢悠悠散步的观感。")
                .translation("config.promaid.misc.strollSpeed").defineInRange("strollSpeed", 0.4, 0.05, 2.5);
        // 早期内部四百一十八：床铺互通（女仆睡原版床 / 玩家睡女仆床）
        MISC_BED_INTEROP = BUILDER.comment("床铺互通（默认开）：女仆能睡原版床（16 色床，TLM 原生只认女仆床），玩家也能睡女仆床（并可把女仆床设为重生点）——两个方向互开；关掉恢复 TLM 原版行为（女仆只睡女仆床、玩家不能睡女仆床）")
                .translation("config.promaid.misc.bedInterop").define("bedInterop", true);
        // 早期内部四百二十一：冷却可视化 HUD（反馈："我希望女仆复活的CD及自己回魂符的CD在玩家屏幕上可视化"）
        MISC_COOLDOWN_HUD = BUILDER.comment("冷却可视化 HUD（默认开）：在玩家屏幕左上角实时显示本人女仆的自动复活倒计时与回魂符冷却倒计时——女仆死亡等待复活、或放出后处于回魂符冷却窗口时显示；关掉不显示也不发同步包")
                .translation("config.promaid.misc.cooldownHud").define("cooldownHud", true);
        // 早期内部九百一十四：中键工位标记（旧 misc.workPosMarker）已删除——功能下线
        // 早期内部四百四十三：悬空禁搭方块（反馈："女仆在悬空状态下应该禁止搭建方块——
        // 挖矿/伐木也通用；下落悬空时搭方块又放不了落地水，结果自己摔死"）
        MISC_NO_PLACE_IN_AIR = BUILDER.comment("悬空禁搭方块（默认开）：女仆未落地时不再搭方块——涵盖自保搭高/搭路/挖矿垫脚/伐木垫脚四个模块。触发口径：重锤跃起中（1.21.1）整段空中都禁；其余情况是坠落距离达到「落地水触发高度」时禁（此时落地水会接管，搭方块既救不了她、又会挡住落地水）。水里/岩浆里、骑乘、鞘翅滑翔不算悬空；站在地面照常搭")
                .translation("config.promaid.misc.noPlaceInAir").define("noPlaceInAir", true);
        // 早期内部五百三十六：不得搭在主人身上（反馈："不得将方块搭在主人（尤其是头部）
        // 所在位置…即不得将方块搭在主人碰撞箱所触碰到的空气方块位置"）
        MISC_NO_PLACE_ON_OWNER = BUILDER.comment("不得搭在主人身上（默认开）：目标格被主人碰撞箱占着时不搭方块——防把主人挤住、卡住或盖住头部。覆盖四个自主搭块模块（自保搭高/搭路/挖矿垫脚/伐木垫脚）、插火把、AI 工具 smart_place，以及蓝图建造与碑石建造；蓝图类遇到该情形是【延后】而非跳过——主人让开后自动续建。判据用碰撞箱真正交叠（严格不等式），所以主人站在方块上时不会误判他脚下那格。关掉 = 允许搭在主人身上")
                .translation("config.promaid.misc.noPlaceOnOwner").define("noPlaceOnOwner", true);
        // 早期内部四百四十八：蛋糕可食用开关（兜底逃生通道）
        MISC_CAKE_EDIBLE = BUILDER.comment("蛋糕可食用（默认开）：让女仆把蛋糕当食物（女仆吃整块蛋糕回复 14 点生命并 +10 好感，玩家用蛋糕右击自己的女仆也会触发投喂）。关闭后蛋糕恢复原版行为（只能放置、不能被女仆当食物），「女仆吃蛋糕」相关功能全部停用——这是与第三方模组冲突时的逃生通道（某些模组会把「可食用物品」判定为投喂目标，从而抢走野生女仆的驯服交互）\n\n【1.21.1 侧特有】这个开关在**模组加载时**一次性生效（1.21.1 的食物是数据组件，给 minecraft:cake 挂 FOOD 组件那一步在加载期做完）：关掉后玩家投喂立刻停，但「女仆把蛋糕当食物」要**重启游戏**才回到原版\n\n【R1102】启动自动关闭的探测已扩到「喂食抢答型」附属（如 生活调味料：酒狐萝贝）：它们不改蛋糕本身、却会把可食用物品直接喂给任意女仆（含野生）并抢走交互——检测到这类模组在场、或运行时发现蛋糕驯服被抢，同样自动关闭本功能让出蛋糕驯服")
                .translation("config.promaid.misc.cakeEdible").define("cakeEdible", true);
        // 早期内部一百五十八：兼容高炉/烟熏炉
        MISC_COOK_SMOKER_BLAST = BUILDER.comment("兼容高炉/烟熏炉（默认开）：烧制任务不只操作熔炉——高炉按高炉配方喂料（矿石/粗金属等）、烟熏炉按烟熏配方喂料（生食），成品/燃料逻辑照常；高炉喂料受「熔炉烧矿物」开关约束（高炉只烧矿物，关掉后高炉只收成品/补燃料不喂料）；关闭 = 只操作熔炉")
                .translation("config.promaid.misc.cookSmokerBlast").define("cookSmokerBlast", true);
        // 【R1101】熔炉等价族：实体挂在原版熔炉族（AbstractFurnaceBlockEntity）的模组炉
        MISC_COOK_FURNACE_FAMILY = BUILDER.comment("熔炉等价族（默认关）：烧制任务额外接受「方块实体挂在原版熔炉族（AbstractFurnaceBlockEntity）」的模组熔炉——即方块本身不是熔炉类、方块实体却继承原版熔炉的那一类。这类炉子槽位语义与原版一致（0 进料/1 燃料/2 成品），收成品/补燃料/喂料逻辑全部照旧。注意：完全自定义容器的炉子（如「更好的熔炉」系列）不在此族内——它们的槽位是自己的一套，不适用本开关")
                .translation("config.promaid.misc.cookFurnaceFamily").define("cookFurnaceFamily", false);
        // 【R1101】营火/灵魂营火烹饪：摆食材、烧好收回，绝不站到火上
        MISC_COOK_CAMPFIRE = BUILDER.comment("营火烹饪（默认开）：背包里有营火可烤的食材（生肉/鱼等有营火配方的东西）且工作区内有点着的营火/灵魂营火时，优先到营火边把食材摆上去；成品由营火弹出后她自动捡回背包，不耗燃料。她只站营火旁边的邻格、绝不站到火格上（营火上方有伤害）。附近没有营火则照旧走熔炉链路；不想用营火可在面板关掉")
                .translation("config.promaid.misc.cookCampfire").define("cookCampfire", true);
        // 早期内部三百：木材黑名单开关
        MISC_COOK_BURN_WOOD = BUILDER.comment("烧木材（默认关）：木材类（原木/木板/树苗/竹等）默认进黑名单不烧——女仆不会拿木材当原料烧（避免「用木头烧木头」）；勾选后木材类照常可烧（仍受「烧任何可烧制物」开关约束）")
                .translation("config.promaid.misc.cookBurnWood").define("cookBurnWood", false);
        // 早期内部六百五十二：烧制清单——四张可编辑名单（面板「生产与工作 → 烹饪与酿造 → 烧制清单」）。
        // 【语义，三张表共用一条】禁止永远优先；允许清单非空 = 只在这些里挑，留空 = 自动（旧行为）。
        // 【一条硬约束】允许清单只**缩小**范围，绝不绕过配方：物品仍要当前世界真有炉子配方才会进炉子——
        // 否则又会变成"把烧不动的东西塞进炉子、抱着炉子卡死"（早期内部六百五十一 刚修掉的那个毛病）。
        MISC_COOK_SMELT_ALLOW = BUILDER.comment("烧制清单·只烧这些（默认空 = 按自动判定）：非空时女仆只把清单里的物品当原料放进炉子（仍要求当前世界真有炉子配方——清单只缩小范围，不会让烧不动的东西变成可烧）；留空 = 自动判定（食材白名单 + 矿物标签 + 通用可烧制物回退）。面板：生产与工作 → 烹饪与酿造 → 烧制清单")
                .translation("config.promaid.misc.cookSmeltAllow")
                .defineList("cookSmeltAllow", List.of(), o -> o instanceof String s && !s.isBlank());
        MISC_COOK_SMELT_DENY = BUILDER.comment("烧制清单·禁止烧制（默认空）：清单里的物品永不被放进炉子（优先级高于「只烧这些」与自动判定）。用途：别让她烧你的钻石/下界合金/收藏品。面板同上")
                .translation("config.promaid.misc.cookSmeltDeny")
                .defineList("cookSmeltDeny", List.of(), o -> o instanceof String s && !s.isBlank());
        MISC_COOK_FUEL_ALLOW = BUILDER.comment("烧制清单·只用这些燃料（默认空 = 按燃烧时长自动挑）：非空时只从清单里选燃料（仍在其中按燃烧时长评分，时长一样才比数量）；留空 = 自动（纯燃料优先，没有纯燃料才退而用可烧制燃料）。面板同上")
                .translation("config.promaid.misc.cookFuelAllow")
                .defineList("cookFuelAllow", List.of(), o -> o instanceof String s && !s.isBlank());
        MISC_COOK_FUEL_DENY = BUILDER.comment("烧制清单·禁用燃料（默认空）：清单里的物品永不当燃料（优先级高于「只用这些燃料」与自动评分）。用途：别拿你的木板/原木当柴烧。面板同上")
                .translation("config.promaid.misc.cookFuelDeny")
                .defineList("cookFuelDeny", List.of(), o -> o instanceof String s && !s.isBlank());
        // 早期内部三百一十一：宰杀任务阈值
        MISC_SLAUGHTER_COUNT = BUILDER.comment("宰杀数量阈值（默认 5）：宰杀任务女仆检测周围同种牲畜（牛/猪/羊/鸡/兔等按类型分组）的数量，某组超过此数 → 每 3 秒随机宰杀一只该组牲畜（播放动画）；≤ 阈值不动")
                .translation("config.promaid.misc.slaughterCount").defineInRange("slaughterCount", 5, 2, 64);
        // 早期内部三百一十八：宰杀扫描半径（默认 16，与酿造/熔炉一致）——
        // 旧版硬编码 5×5（±2.5 格），畜栏稍大/牛在 3 格外就扫不到 → 永远"无超阈值组"
        MISC_SLAUGHTER_RADIUS = BUILDER.comment("宰杀扫描半径（默认 16）：宰杀任务女仆检测周围水平半径内同种牲畜的数量（垂直 ±4 格）")
                .translation("config.promaid.misc.slaughterRadius").defineInRange("slaughterRadius", 16, 4, 48);
        MISC_BUBBLE_LIMIT_MS = BUILDER.comment("对话气泡限频（毫秒，防刷屏）")
                .translation("config.promaid.misc.bubbleLimitMs").defineInRange("bubbleLimitMs", 5000, 500, 60000);
        MISC_PROMAID_HINTS = BUILDER.comment("气泡与系统消息（默认开）：开 = 保留本模组加入的聊天气泡、同步到聊天框的台词、与各功能的操作提示；关 = 这些提示全部静默（只管本模组，原版与别的模组的消息不受影响）")
                .translation("config.promaid.misc.promaidHints").define("promaidHints", true);
        MISC_RIGHT_CLICK_WAKE = BUILDER.comment("右击叫醒睡着的女仆（默认开）：手持本模组物品右击睡着的她 = 叫醒 + 一句抱怨气泡（带语音）+ 60 秒内不再找床睡；关 = 右键不接管，交给原版 / TLM 的睡眠逻辑")
                .translation("config.promaid.misc.rightClickWake").define("rightClickWake", true);
        // 早期内部四百一十：排班女仆贴身情绪气泡（30 条文本池，触发 CD 30 秒）
        MISC_SCHEDULE_BUBBLE_ENABLED = BUILDER.comment("排班贴身气泡（默认开）：靠近排班中的女仆（3.5 格内）时，她随机冒出一条贴身气泡对话（30 条文本池，每只女仆 30 秒最多一条）——情绪价值小彩蛋；战斗/自保/睡觉中不打扰")
                .translation("config.promaid.misc.scheduleBubbleEnabled").define("scheduleBubbleEnabled", true);
        MISC_SCHEDULE_BUBBLE_RADIUS = BUILDER.comment("排班贴身气泡触发距离（格，默认 3.5）：主人距排班女仆水平小于此值时可能触发（每只女仆触发冷却 30 秒，与气泡全局限频独立）")
                .translation("config.promaid.misc.scheduleBubbleDist").defineInRange("scheduleBubbleDist", 3.5, 1.0, 16.0);
        MISC_PICKUP_PRIORITY = BUILDER.comment("挖矿中禁止拾取（捡掉落物最低优先级；默认关 = 干活时也去捡掉落物）")
                .translation("config.promaid.misc.pickupPriority").define("pickupPriority", false);
        MISC_PICKUP_VALUE_REORDER = BUILDER.comment("拾取按价值重排（默认开）：同一个地方散着一堆掉落物时，原版低价值物品（废石/泥土/沙子/粘土/地狱岩/凝灰岩等）的拾取优先级降到最低，矿石与模组物品排前面——她不会被一堆挖矿废石挤掉真正的战利品。关掉 = TLM 原版顺序（就近优先，不看价值）")
                .translation("config.promaid.misc.pickupValueReorder").define("pickupValueReorder", true);
        MISC_VERTICAL_RANGE = BUILDER.comment("烹饪/酿造垂直搜索范围")
                .translation("config.promaid.misc.verticalRange")
                .defineInRange("verticalRange", 4, 1, 16);
        MISC_BREW_AUTO = BUILDER.comment("酿造自动下料（true=自动两阶段酿药 / false=只维持：补燃料+收成品，不主动下料——配合 LLM 指令指定目标药水）")
                .translation("config.promaid.misc.brewAuto").define("brewAuto", true);
        // 早期内部：原生任务呆滞修复 + 干活不被打断
        MISC_NATIVE_TASK_SMOOTH = BUILDER.comment("TLM 原生任务呆滞修复（行为无限时长/随机散步让位/走路少刹车/检查节流减半）")
                .translation("config.promaid.misc.nativeTaskSmooth").define("nativeTaskSmooth", true);
        MISC_WORK_UNINTERRUPTED = BUILDER.comment("干活不被打断（工作中跳过吃饭/偷吃/小伤恐慌/切班拽回）")
                .translation("config.promaid.misc.workUninterrupted").define("workUninterrupted", true);
        // 早期内部：产出型任务专项增强
        MISC_PRODUCE_TASK_ENHANCE = BUILDER.comment("产出任务增强（农场连收连种 / 钓鱼主动找水域自带坐垫）")
                .translation("config.promaid.misc.produceTaskEnhance").define("produceTaskEnhance", true);
        // 早期内部：跨维度跟随
        MISC_DIMENSION_FOLLOW = BUILDER.comment("跟随女仆跨维度传送（主人换维度后，跟随模式女仆自动传送到主人身边；坐着的/在家模式的女仆不拉）")
                .translation("config.promaid.misc.dimensionFollow").define("dimensionFollow", true);
        // 早期内部四十四：女仆区块强制加载（"约等于玩家"）——与主人不同维度的
        // 女仆所在区块挂强制加载票（实体正常 ticking），保证跨维度跟随/死亡传送
        // 永远能找到她（旧版主人在远处的女仆区块卸载后传送静默失效）
        MISC_MAID_CHUNK_LOAD = BUILDER.comment("女仆区块强制加载（所有有主女仆所在区块持续保持实体 ticking，随时可传送/召回/救援；关闭后远处女仆所在区块卸载时会冻结失联）")
                .translation("config.promaid.misc.maidChunkLoad").define("maidChunkLoad", true);
        // 早期内部一百三十四：同维度远距拉回——女仆框架 自带的"过远自动传送"只在
        // 非 home、非工作、主人同维度时触发，且 teleportToOwner 偶发静默失败
        //（±3 格随机试探找不到落点）；这里补一道统一兜底：同维度、不守家、没在
        // 干重活、且距离超过阈值 → 直接按跨维度同款 findStand+teleportTo 拉回
        MISC_MAID_SAME_DIM_PULL = BUILDER.comment("同维度远距拉回（默认开）：女仆与主人在同一维度但距离超过阈值时自动传送到主人身边（跨区块传送的兜底——TLM 只拉非home非工作的跟随女仆且可能静默失败）。守家/坐姿/骑乘/干活中的女仆不拉")
                .translation("config.promaid.misc.maidSameDimPull").define("maidSameDimPull", true);
        MISC_MAID_SAME_DIM_DIST = BUILDER.comment("同维度拉回距离阈值（格，默认 48）：女仆与主人同维度且水平/垂直距离超过此值才拉回——低于此值靠走路/跟随，不打扰她")
                .translation("config.promaid.misc.maidSameDimDist").defineInRange("maidSameDimDist", 48, 16, 256);
        // 早期内部一百八十八：Y 轴拉回（反馈："传送机制不检测 Y 轴。女仆搭得太高不会自己传送下来"）
        MISC_MAID_SAME_DIM_VERTICAL = BUILDER.comment("Y 轴拉回门槛（格，默认 16）：女仆与主人同维度、水平距离没超上一条阈值但【垂直高度差】超过本值时——若主人旁边 16 格内有安全落点（findStand）就传送过来；没有安全落点则不传（等有落点/再试）。守家/坐姿/骑乘/干活中同样不拉。")
                .translation("config.promaid.misc.maidSameDimVertical").defineInRange("maidSameDimVertical", 16, 4, 128);
        // 早期内部七百九十九：【issue #36】传送后客户端重建——治"远距离传送后客户端看不见女仆"。
        // 根因是客户端插值被冻住（lerpTo 第一步落点在未加载区块 → 脱离 tick → 永久停在 1/3 → 不渲染），
        // 不是追踪关系掉了。机制与修法照搬上游开源项目 2415564388/maidsync（MIT）。
        MISC_MAID_TELEPORT_REBUILD = BUILDER.comment("传送后客户端重建（默认开·issue #36）：治「远距离传送后女仆在服务端活着、客户端却看不见她」。\n\n【根因】大跳变让客户端走 Entity.lerpTo(目标, 3 步) 逐 tick 插值，第一步落点恰好是起终点的 1/3；若那个落点在客户端【没加载的区块】里，实体就脱离 tick 列表、插值永久冻结在 1/3，她所在 section 未编译 → 模型与碰撞箱一起消失。服务端因为位置基线已对齐、delta≈0，再也不会发位置包（不会自愈）。这解释了「她能打怪、能搭路，就是看不见、也右键不到」。\n\n【修法】① 在 ServerEntity.sendChanges 检测到位置基线大跳变（>64 格）时拦下传送包，改用「删+生成」让客户端整个重建（坐标一次到位、完全不经过插值）；② 1 秒后再补一枪——那时传送已真正生效，生成包才带玩家身边的新坐标（那个区块客户端是加载的）。\n\n关闭 = 回到原版行为（远距离传送后可能看不见她，需要 /maid_smart resync 或重进存档）。\\n\\n【为什么补这个开关】它是在 ServerEntity 层拦包，属于「改客户端实体生命周期」的干预：① 和机械动力（含航空学 / Sable）的物理结构冲突——站在物理方块上时，子关卡的坐标跳变会被误判成传送，按 40 tick 的冷却反复重建客户端实体，表现为每 2 秒抖一下、模型跟不上方块（后续版本已加「连续大跳变 = 被平台搬运」的判定来抑制，但彻底不打交道只能整个关掉）；② 因此它也随 DIY 模式一起关闭（DIY = 不接管女仆任何表现）。\\n\\n【出处】机制移植自开源项目 2415564388/maidsync（MIT），本模组的移植与维护：B站 @扶导员的教室。")
                .translation("config.promaid.misc.maidTeleportRebuild").define("maidTeleportRebuild", true);
        // R1380：金色描边（只认本模组物品打上去的发光）
        MISC_GOLD_OUTLINE = BUILDER.comment("金色描边（默认开）：本模组物品打上的发光标记（武装拴绳的待起飞标记、骑乘指挥棒的选中/绑定标记）在客户端画成金色描边；其余来源的发光——光灵箭射中、别的模组的透视/标记、本模组给友军的临时高亮、枪弹天使第 4 段起的白边——一律保持原版颜色。\n\n【为什么需要这项】描边颜色在原版里只有一个来源（客户端取 entity.getTeamColor()），本模组在那一处把「发光的女仆」染成金色。此前的判据是「任何发光的女仆」，于是别的来源也被染色，看起来像「到处都是金边」。现在只有本模组物品主动打的那几道光标会进白名单（由网络包同步给客户端），名单外全部放行。\n\n关掉 = 完全按原版取色（白边）；物品的标记逻辑、开关（武装拴绳发光 / 骑乘指挥棒光标）都不受影响。")
                .translation("config.promaid.misc.goldOutline").define("goldOutline", true);
        // 早期内部一百五十一：跟随收紧（参考改版 女仆框架 jar——每 tick 重断言跟随目标）
            MISC_FREE_FLIGHT = BUILDER.comment("仿创造飞行（默认关）：让女仆悬浮并自由升降——创造模式飞行的手感。\n\n【为什么需要】整合包里给飞的物品千奇百怪（饰品/护甲套装/药水效果/重力归零类法术），而它们几乎全部**只对玩家生效**（写死 instanceof Player），女仆装着它们一字不动。本功能不复刻每个物品的物理，而是：**她有资格（下表/效果表/重力归零）我们就托住她**——setNoGravity + 每 tick 直接给速度，形成悬停与平滑位移。\n\n【资格三路】①物品表（双手/护甲/背包/饰品栏/额外容器）②效果表（药水效果对女仆天然有效）③重力属性 ≈ 0（通用启发式，覆盖所有重力归零型来源，不需要点名模组）。\n\n【刻意不做】不识别 Iron Jetpacks / 柴油喷气背包这类**自带燃料**的装备：它们的推力绑在玩家身上，我们仿创造飞行等于凭空绕过燃料，算作弊——想用请自己加进物品表。\n\n【安全】收工时若她还在半空会先软着陆（保持无重力缓慢下降）再交还重力，不会把她从高空扔下去。")
                .translation("config.promaid.misc.freeFlight").define("freeFlight", false);
        MISC_FREE_FLIGHT_ITEMS = BUILDER.comment("仿创造飞行·资格物品表（默认空）：命中的物品让她获得飞行资格。\n\n四种写法：① 物品 id（如 modid:item）② #命名空间:标签 认整条物品标签 ③ @命名空间:组件 有该数据组件就算格 ④ @命名空间:组件~文本 组件值里含这段文本才算格（还有一种 @*~文本 = 任意组件含该文本，最宽）。\n\n【为什么要有组件那两路】很多整合包用数据组件授予能力而不是换物品：例如神化（Apotheosis）的 Apothic Attributes 用命令给胸甲挂 neoforge:creative_flight 修饰符——物品 id 没变、物品标签也匹配不到（#neoforge:creative_flight 是修饰符 id 不是物品标签）。这种就写：@apothic_attributes:bonus_stack_attribute_modifiers~neoforge:creative_flight\n\n扫描范围：双手 / 护甲 / 背包 / TLM 饰品栏 / 额外容器（精妙背包等）。")
                .translation("config.promaid.misc.freeFlightItems")
                .defineListAllowEmpty("freeFlightItems", List.of(), () -> "", o -> o instanceof String);
        MISC_FREE_FLIGHT_EFFECTS = BUILDER.comment("仿创造飞行·资格效果表（默认空）：命中的药水效果让她获得飞行资格（效果挂在实体上，这一路对女仆天然有效）。")
                .translation("config.promaid.misc.freeFlightEffects")
                .defineListAllowEmpty("freeFlightEffects", List.of(), () -> "", o -> o instanceof String);
        MISC_FREE_FLIGHT_GRAVITY = BUILDER.comment("仿创造飞行·重力归零也算资格（默认开）：她的重力属性 ≈ 0 时自动获得飞行资格——通用启发式，覆盖任何「重力归零」型来源（不需要点名模组）。她本来就在飘，我们只是把飘变成可控飞行。")
                .translation("config.promaid.misc.freeFlightGravity").define("freeFlightGravity", true);
        MISC_FREE_FLIGHT_IDLE = BUILDER.comment("仿创造飞行·智能待命（默认开）：主人停下不动满【下面那条秒数】后，她**软着陆到你脚边站好**（同高度、约 2 格），你再一动她自动重新起飞。\n\n【为什么需要】始终悬停时她会停在主人身后约 4 格处（3.5 格 + 高 2 格），而**原版实体交互距离只有 3 格**——喂金苹果/药水、TLM 的摸头/抱抱（G/H）、右键交互全都会打不到。智能待命让她「赶路时飞、你停下来时落到你身边待命」。\n\n关掉 = 始终悬停（够资格就一直飘着）。")
                .translation("config.promaid.misc.freeFlightIdle").define("freeFlightIdle", true);
        MISC_FREE_FLIGHT_IDLE_SECONDS = BUILDER.comment("仿创造飞行·主人静止多久后落地待命（秒，默认 3）：主人的水平移动速度低于阈值并持续这么久 → 软着陆；期间主人一动就取消。")
                .translation("config.promaid.misc.freeFlightIdleSeconds")
                .defineInRange("freeFlightIdleSeconds", 3, 1, 30);
        MISC_FREE_FLIGHT_NEAR_DIST = BUILDER.comment("仿创造飞行·落地待命的贴近距离（格，默认 2）：软着陆时机头对着主人漂过去，最终停在他身边这个距离内——留 1 格余量给原版 3 格交互距离。")
                .translation("config.promaid.misc.freeFlightNearDist")
                .defineInRange("freeFlightNearDist", 2, 1, 6);
        MISC_FREE_FLIGHT_TRAVEL = BUILDER.comment("仿创造飞行·走路的活也交给飞（默认开）\n\n【需求方口径】\"本来就走过去应该交给创造\"——她已经会飞了，那些**本来要走路过去**的活（挖矿 / 伐木 / 农活这些直连寻路的目标）就不该再靠两条腿：够远或者要上下，就直接飞过去，落地干活，到地方把控制权交还给她自己的任务。上一批已经把**搭路**（垫方块过沟 / 上坡）整段让位，这一条是它的对偶面：**不搭路，也不绕路**。\n\n【接管条件】她的直连寻路目标与她之间：水平超过下面那条距离，或者高差超过 2 格；且她此刻**在非战斗的工作任务上**。近处挪一步照旧走路（飞过去又慢又吵）。\n\n【不接管的情况】自保逃跑（它的落点是贴着地面的安全点）、战斗走位、刷怪笼插火把（那条链自己拥有走位）、站桩工作（建筑 / 烹饪 / 酿造）、idle / 跟随（跟随有它自己那套飞行跟随）；目标格底下落不下去（沟上 / 虚空上 / 水面上方）也不接管——那种路她原来怎么走现在还怎么走。\n\n【顺带修掉的一个往复】\"在主人身边干活\"时不再做跟随起飞（否则会「落到工位 → 主人走两步她起飞去追 → 挖矿驱动又把她飞回工位」来回摆）；主人真走远（> 16 格）或上天（高差 > 8 格）照旧跟。\n\n注意：只有 1.21.1 树有这一条（仿创造飞行本身只有那边的实现）。日志搜「赶路」。")
                .translation("config.promaid.misc.freeFlightTravel").define("freeFlightTravel", true);
        MISC_FREE_FLIGHT_TRAVEL_DIST = BUILDER.comment("仿创造飞行·超过多远就改飞（格，默认 8）：直连寻路的目标与她水平距离超过这个值 → 起飞飞过去；调大 = 更多路用走的（比如 32：只有跨半个工作区才飞），0 = 只要不是同一格就飞（不建议）。")
                .translation("config.promaid.misc.freeFlightTravelDist")
                .defineInRange("freeFlightTravelDist", 8.0, 0.0, 64.0);
        MISC_GLIDE_SWIM = BUILDER.comment("滑翔时套用游泳姿态（默认开）：鞘翅滑翔时用游泳/俯冲姿势；关闭 = 按 TLM 原版的空中姿态")
                .translation("config.promaid.misc.glideSwim").define("glideSwim", true);
        MISC_DIVE_ANIM = BUILDER.comment("滑翔俯冲时用模型的俯冲动画（默认开）\n\n"
                + "【做什么】滑翔且低头下坠（俯角超过 18 度、竖直速度为负）时，改播模型包里同名的 "
                + "fuchong 动画，不再套游泳或跳起。\n\n【为什么需要】模型包做了俯冲动画也永远是死数据："
                + "TLM 的状态表里没有这一档。本项把它注册成一个同名状态，模型包不用改一行。\n\n"
                + "【模型没这条动画时自动退回游泳】判据取自 TLM 自己的动画表（客户端查一次），"
                + "所以开着也安全，不会出现姿势碎掉。")
                .translation("config.promaid.misc.diveAnim").define("diveAnim", true);
        MISC_SPEAR_CHARGE_ANIM = BUILDER.comment("持矛冲锋动画（默认开）\n\n"
                + "【做什么】战斗任务、主手是长矛、在地上跑动时，改播模型包里同名的 chongci 动画。\n\n"
                + "【为什么需要】同 diveAnim：模型包做了也播不出来。\n\n"
                + "【不触发的场合】骑乘、滑翔、坐下、游泳；模型没这条动画时照旧播走路或奔跑。")
                .translation("config.promaid.misc.spearChargeAnim").define("spearChargeAnim", true);
        MISC_GLIDE_ELYTRA_ANIM = BUILDER.comment("滑翔时改用模型自己的鞘翅动画（默认关）：\n\n【这一项做什么】打开后不再顶游泳位，改为注册一个与模型包/YSM 同名的 elytra_fly 状态——模型包里做了这条动画（如圣女酒狐）的女仆滑翔时就会播它。\n\n【模型没这条动画时自动退回游泳动作】每个模型各自判定：**只有它真有 elytra_fly 才用，没有就自动退回游泳动作**（判据取自 TLM 自己的动画表，客户端查一次，服务端不参与）——所以这个开关开着也安全，不会出现姿势碎掉。想真正用上鞘翅动画，仍然需要你的模型包里有同名动画（可看 logs/promaid.log 的「滑翔动画」分类确认哪些模型命中）。")
                .translation("config.promaid.misc.glideElytraAnimation").define("glideElytraAnimation", false);
    MISC_FOLLOW_TIGHTEN = BUILDER.comment("跟随收紧（默认开，参考改版 TLM jar 设计）：跟随模式的女仆每 tick 重新断言跟随目标——平常跟随在 4 格以内，被其他行为/寻路刹车干扰走远时立即拉回，不再走走停停/乱跑；关闭 = 官方 1.5.3 原版行为（只在跟随行为启动时设一次目标）")
                .translation("config.promaid.misc.followTighten").define("followTighten", true);
        // 早期内部八百一十四：干活时把移速压回 0 好感档（战斗/空闲保持原样）
        MISC_WORK_SPEED_LEVEL0 = BUILDER.comment("干活时移速压回 0 好感档（默认开）：工作/生产任务的女仆，不论好感度多高，移动速度都按「0 好感档」走；战斗任务 / 空闲 / 跟随 / 骑乘一律保持原样（战斗任务/空闲时走 3 级加成）。\n\n【先纠正一个前提】TLM 1.5.3 其实**没有**「好感度越高移速越快」这条加成——官方 jar、整合包里那份 [国创] 分支 jar、服务器 jar 都逐类扫过：FavorabilityManager 只把 攻击/血量 写进属性（好感度档位表里没有任何 SPEED 项），TLM 自己的游戏内手册也只写「更高好感度提升血量与攻击」。\n\n【那「高好感就乱窜」是怎么来的】是**间接**的：①好感度档位决定饰品栏格数（0~1 级 10 格 / 2 级 20 格 / 3 级 30 格），好感高的女仆能挂更多带移速/加速的饰品；②本模组「空闲散步倍率」（移动与跟随 → 散步速度倍率）默认乘在她 0.7 的基础移速上，服务器配置若停在 0.7，就是约 8 格/秒（比玩家跑步 5.61 还快）；③本模组还刻意去掉了原版走路的刹车窗口，速度看着「不停」。\n\n【这一项做什么】干活时把她的移速**有效值钳到基础值**（0.7 = 0 好感、无饰品的裸值）。做法照搬本模组「骑乘指挥棒」给坐骑赋速那一套：每 tick 挂一笔自纠正的加法修改器，令有效值恒等于基础值——不写存档属性、幂等、别的来源（饰品/药水）怎么变都自动补偿；切回战斗/空闲时把这一笔摘掉，真实移速立刻恢复。\n\n【不干预的情况】坐着 / 当乘客 / 骑乘时（她本来就不靠自己的腿走）；战斗类任务（含第三方 IAttackTask）；idle / 跟随。关掉 = 完全不挂修改器。")
                .translation("config.promaid.misc.workSpeedLevel0").define("workSpeedLevel0", true);
        // 早期内部八百一十五：干活时闲逛必须待在圈里（罗盘/工位画的圈）
        MISC_WORK_STAY_IN_CIRCLE = BUILDER.comment("干活时不许出圈（默认开）：女仆工作时会在多个地方高速移动找任务目标，很容易跑出玩家用罗盘画的圈，观感很差。\n\n【为什么会在圈外乱窜】烧制/酿造/宰杀这三种任务在「没炉子/没台子/没牲畜」时会进「闲逛等活」分支（每 2 秒在周围 8 格随机挑一点走过去，边走边找活）。选点本身会过一遍「工作圈」（home 模式不许出圈）；但**跟随模式（非 home）下圈形同不存在**——直接放行，于是她每 2 秒换一个随机方向、满地图乱窜找活。\n\n【这一项做什么】跟随模式下也给闲逛定一个圈：以**主人身边**为圆心（跟随的语义就是待在他附近）、半径取「排班活动半径」（设置里那一项，默认 12 格；调小=更老实待在原地附近），闲逛点必须落在这个圈里；并且取点锚点从「她此刻位置」改成这个固定圆心——否则「围绕自己每 2 秒随机挪 8 格」等于一场没有回复力的随机游走，几十步就漂出去几十格。home 模式照旧用玩家画的圈（罗盘/工位）。\n\n【不影响的】战斗/跟随/空闲/建造（建造是站桩按蓝图放，不闲逛）；关掉 = 跟随模式完全不限。")
                .translation("config.promaid.misc.workStayInCircle").define("workStayInCircle", true);
        // 早期内部八百一十五：河童的罗盘优先
        MISC_COMPASS_PRIORITY = BUILDER.comment("罗盘圈优先（默认开）：让排班表的 home 也读取之前用罗盘画出来的圈，并且罗盘具有更高的优先级——女仆干活不许出圈，休息睡觉之类也按圈内行为准则。\n\n【圈是谁在画】河童的罗盘（右键方块记工位/休闲/睡眠三点 → 右键女仆写入）写的就是 TLM 那份排班锚点；排班表/建造行为则会在「没配过锚点」时拿她**当前站的地方**当锚点（自动锚定 home）。两种来源里，只有罗盘是玩家**亲手画**的。\n\n【这一项做什么】给「玩家画过圈」这件事记一个标记（罗盘写锚点时落上）。此后：①排班表的自动锚定不再拿当前位置覆盖它；②建造行为不再用「当前坐标」把它顶掉；③关排班（或别的路径）也不会把圈清成零。一句话——**玩家画的圈，除了玩家自己再画一次（或在 TLM GUI 里改），谁都不许动**。\n\n【不影响的】关掉 = 自动锚定照旧可能覆盖玩家画的圈。")
                .translation("config.promaid.misc.compassPriority").define("compassPriority", true);
        // 早期内部八百一十六：非战斗模式下女仆移速硬上限（不许比玩家快）
        MISC_NONCOMBAT_SPEED_CAP = BUILDER.comment("非战斗模式下移速硬上限（默认开）：非战斗时，女仆的速度不能比玩家快（哪怕是寻找任务目标）——默认速度最多与玩家奔跑速度持平。\n\n【女仆「寻找任务目标」走的是哪条速度链路】①Brain 写 WALK_TARGET（或任务直接调 PathNavigation.moveTo）→ 原版 MoveToTargetSink 把它变成一条 Path；②PathNavigation 每 tick 把下一个路径点喂给 MoveControl.setWantedPosition(x,y,z,speedModifier)；③TLM 的 MaidMoveControl.tick 在 MOVE_TO / STRAFE 分支里算「速度 = speedModifier × getAttributeValue(MOVEMENT_SPEED)」，然后调 Mob.setSpeed；④Mob.setSpeed 只有两行——LivingEntity.setSpeed(value)（写 speed 字段）+ setZza(value)（写前向输入 zza），travel 用的正是这两个值去算这一 tick 的位移。\n\n【结论】女仆靠腿走的一切速度最后都必然经过 Mob.setSpeed 这一个口子——导航走路、直连 moveTo、闲逛 WALK_TARGET、农活、跟随、挖矿赶路，一条都绕不开。（唯二不经过它的是「直接 setDeltaMovement 施加速度矢量」的那几处：搭路推一步、自保逃跑、飞行/扫帚——那些不是「走路」，本项一律不碰。）\n\n【为什么默认就是玩家奔跑速度】女仆 MOVEMENT_SPEED = 0.7 就是她的裸值，把 speedModifier 记作倍率，对照格/秒：0.3 → 1.9｜0.4 → 3.3（默认散步）｜0.5 → 4.9｜0.6 → 6.0｜0.7 → 8.2｜1.0 → 14（玩家走路 4.32、奔跑 5.61 格/秒；同一档换地形/机器约 ±20% 波动）。玩家奔跑 5.61 落在 0.5 与 0.6 之间 → 约 0.56 倍率，这就是默认上限「5.61 格/秒 = 玩家奔跑」的由来（0.4 只到 3.3，比玩家走路 4.32 还慢，所以上限不能取 0.4——那是「散步」的档，不是上限的档）。\n\n【这一项做什么】非战斗时，把送进 Mob.setSpeed 的那个数硬钳到不超过「上限」那一项（默认 0.56，单位与「散步速度倍率」/「挖矿移速」同一套；只往下钳、绝不往上抬）。这是绝对上限——哪怕饰品把她的 MOVEMENT_SPEED 抬高一倍，钳的是「最终送进去的那个数」，所以她照样不会比玩家快。\n\n【什么时候不钳】战斗（攻击类任务含第三方 IAttackTask / 参战中 / 单兵战术接管——战斗要走位躲技能不能压）；自保逃跑（低血/逃跑/逃离险境，压速等于送死）；飞行 / 扫帚腾空（此刻不靠腿走）；坐着 / 乘客 / 睡觉；无主女仆（与跟随收紧/移动抑制 同一条规矩）。\n\n【关掉】完全不碰 Mob.setSpeed（本模组自己的挖矿赶路 1.5×、砍树、宰杀追击等原样恢复）。")
                .translation("config.promaid.misc.nonCombatSpeedCap").define("nonCombatSpeedCap", true);
        MISC_NONCOMBAT_MAX_SPEED = BUILDER.comment("非战斗移速上限（默认 0.56，范围 0.05~1.5）：与「散步速度倍率」「挖矿移速」同一套单位（乘在她 0.7 的裸移速上的倍率）。\n\n【为什么默认 0.56】对照表：0.3 → 1.9、0.4 → 3.3、0.5 → 4.9、0.6 → 6.0、0.7 → 8.2、1.0 → 14（格/秒）。玩家走路 4.32、奔跑 5.61——插值到「与玩家奔跑持平」就是 0.56 上下，所以默认取 0.56。\n\n【怎么调】填大（如 0.6~1.0）= 放宽，接近狂奔；填小（如 0.3）= 更老实，干活慢悠悠。注意 0.2 以下几乎不走（她一步一顿）。这一项只在「非战斗移速硬上限」开着时生效。")
                .translation("config.promaid.misc.nonCombatMaxSpeed").defineInRange("nonCombatMaxSpeed", 0.56, 0.05, 1.5);
        // 早期内部一百五十二：有增益也喂牛奶（装备/饰品永久增益不再阻止解负面）
        MISC_MILK_FEED_WITH_BUFF = BUILDER.comment("有增益也喂牛奶（默认开）：女仆自己喝牛奶解负面 / 给主人喂牛奶解负面时，身上有增益效果（很多装备/饰品带永久增益）也照喂——牛奶会连增益一起清掉；关闭 = 有增益时不喂牛奶（只喂蜂蜜解中毒）")
                .translation("config.promaid.misc.milkFeedWithBuff").define("milkFeedWithBuff", true);
        // 早期内部八十九：寻路危险方块避让——女仆绕开岩浆/火/仙人掌等
        MISC_DANGER_AVOID = BUILDER.comment("寻路危险方块避让（默认开）：女仆规划路径时自动绕开危险表中的方块（岩浆/火/仙人掌/甜浆果丛/细雪等），宁可停下等过远传送兜底也不往里走；已身处险境时仍保留逃出路径")
                .translation("config.promaid.misc.dangerAvoid").define("dangerAvoid", true);
        // 早期内部八百二十一：营火/灵魂营火补进默认危险表——它们【每 tick 直接造成
        // 火焰伤害但不会点燃她】（CampfireBlock.entityInside 直接 hurt(inFire)，不调 ignite），
        // 所以 isOnFire() 恒为 false：旧表下既不会被险境脱离救走、也进不了自保的「着火」软危险
        // （那里要求 isOnFire），她只会站着持续掉血——正是"站在营火上反应迟钝、不主动跑开"。
        // 加进表后：寻路绕开（malus 已把营火映射成 DAMAGE_FIRE 归入不可通行）+ 险境脱离挪走
        // + 自保兜底三路一起管。旧档由 runConfigMigration 一次性补齐（只补还停在旧默认的档）。
        MISC_DANGER_BLOCKS = BUILDER.comment("危险方块表（完整注册名，一行一个；命中站立格或脚下方块即视为危险）")
                .translation("config.promaid.misc.dangerBlocks")
                .defineList("dangerBlocks", List.of(
                        "minecraft:lava",
                        "minecraft:fire",
                        "minecraft:soul_fire",
                        "minecraft:magma_block",
                        "minecraft:campfire",
                        "minecraft:soul_campfire",
                        "minecraft:cactus",
                        "minecraft:sweet_berry_bush",
                        "minecraft:wither_rose",
                        "minecraft:powder_snow",
                        "minecraft:pointed_dripstone"), o -> o instanceof String s && !s.isEmpty());
        // 早期内部九十：险境脱离——已身处险境的女仆自动挪到最近安全格
        MISC_DANGER_ESCAPE = BUILDER.comment("险境脱离（默认开）：女仆已站在危险方块上（岩浆/火/岩浆块等）时，每 0.5 秒巡检并自动挪到最近的安全格+应急灭火——不等血量跌破自保线白挨伤害。坐姿/骑乘中的不处理（由椅子/载具系统负责），自保中让位（有专属珍珠/放水链路）；0.5 秒一轮、每女仆 1.5 秒冷却防振荡。本项独立于「寻路危险方块避让」：关掉避让（让她照常踩过）不影响这里的脱离救人，两者共用同一张危险表")
                .translation("config.promaid.misc.dangerEscape").define("dangerEscape", true);
        // 早期内部八百二十一：营火/灵魂营火补进默认危险表的一次性迁移标记。
        // 【为什么必须迁】只改 defineList 的默认值对老档毫无作用（老 toml 里已写着旧那份
        // 不含营火的列表，NeoForge 不会再取默认值）。判据与前面几次同款：只有当危险表还【不含】
        // 营火时把两条追加进去（按注册名去重，玩家自己删/改过的表不覆盖），标记落盘后不再碰。
        DANGER_CAMPFIRE_MIGRATED = INTERNAL.comment("内部标记：营火/灵魂营火补入默认危险表是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.misc.dangerCampfireMigrated").define("dangerCampfireMigrated", false);
        // R1130：营火烹饪开关的旧默认是"关"，现在声明里改成"开"——声明只对新档生效，
        // 老 toml 里仍写着 false。一次性标记落盘后，下次启动不再动它（玩家关掉就是关掉）。
        COOK_CAMPFIRE_MIGRATED = INTERNAL.comment("内部标记：营火烹饪开关的默认值迁移是否已执行；一次性，请勿手动修改")
                .translation("config.promaid.misc.cookCampfireMigrated").define("cookCampfireMigrated", false);
        // 早期内部七十九：受困救援——死亡瞬间的坏落点（下界基岩顶等）已被
        // "主人非存活不追"挡住，这里兜底捞回历史上已经受困的女仆
        MISC_MAID_RESCUE = BUILDER.comment("受困救援（默认开）：女仆被困在下界基岩顶层（高度≥126）或掉出世界底部时，自动安全传送到存活的主人身边（跨维度通用；在家模式的女仆也救——基岩顶不是家）；已在主人身边 8 格内不触发")
                .translation("config.promaid.misc.maidRescue").define("maidRescue", true);
        // 早期内部九十四：运行日志——状态迁移事件落盘 logs/promaid.log，方便事后验查
        MISC_LOG_ENABLED = BUILDER.comment("运行日志（默认开）：把排班段应用、战斗参战/还原/僵局阀/任务被接管、险境脱离挪格与应急灭火、跨维跟随传送、自保标记自愈等状态变化写入 游戏目录/logs/promaid.log（满 4MB 自动轮换为 promaid.log.old，并镜像到 latest.log）——出问题后按时间线对账；关闭后完全静默")
                .translation("config.promaid.misc.logEnabled").define("logEnabled", true);
        // 早期内部八百三十五：模式预设（手册首页「DIY / 默认模式」页切换）。本项只记录/展示，不动任何行为。
        MISC_PRESET_MODE = BUILDER.comment("模式预设（手册首页「DIY / 默认模式」页切换）：default = 默认模式（本模组的出厂推荐配置，全功能可用）；diy = DIY 模式（把一切「介入女仆行为」的开关全部关掉，像 TLM 原版一样，玩家再自己挑要加强的开关打开）。本项只记录上一次点的是哪个模式，切模式的实际动作在手册那一页里做")
                .translation("config.promaid.misc.presetMode").define("presetMode", "default");
        // 早期内部二百三十四：手持光源发实光（隐藏光块跟随；1.20.1 无实体发光机制，
        // 用隐形 minecraft:light 光块产出真实方块光）
        MISC_HELD_LIGHT_ENABLED = BUILDER.comment("手持光源发实光（默认开）：女仆主手/副手持有光源类物品（火把/灯笼/萤石/菌光体/灵魂火把等——亮度取自身方块光强）时，她脚底自动跟随一个隐形光块，周围的方块被真实照亮（与所持光源亮度一致）；不拿光源或关闭后光块自动移除。与其他环境光源同等待遇，插火把判定不受读写影响（亮处本就不该插）")
                .translation("config.promaid.misc.heldLightMaid").define("heldLightMaid", true);
    // 早期内部：农场连锁收获 / 收获物自动收集（早期内部：连锁默认开启——要求
    // "连锁采集也应加入"；收获物收集保持默认关，避免自动拾取导致背包爆炸）
    // 早期内部二百二十七（反馈："所有连锁采集默认为开启"）：默认值保持开并注明
    MISC_CHAIN_HARVEST = BUILDER.comment("农场连锁收获（默认开：收割时以目标格为中心蔓延连锁收割相连农田里的成熟作物）")
            .translation("config.promaid.misc.chainHarvest").define("chainHarvest", true);
    // 早期内部六百四十九（issue #22 第三条）：旧注释"收货产物直接进背包，不落地"不准确——
    // 女仆框架 本体 TaskNormalFarm.harvest 走 女仆基类.dropResourcesToMaidInv，**产物本来就进背包**；
    // 本开关管的是"我们连锁收割时要不要顺手把地上的掉落物也立即拾取掉"（默认关 = 让她路过再捡）
    MISC_AUTO_COLLECT = BUILDER.comment("农场掉落物立即拾取（默认关）：我们做连锁/整片收割时，顺手把收割点附近的掉落物直接拾取进她背包。注意：车万女仆本体收割时产物本来就进女仆背包（不落地），本项只影响\"散落在地上的掉落物要不要立刻捡\"；背包放不下的那份仍会掉地")
            .translation("config.promaid.misc.autoCollect").define("autoCollect", false);
    // 早期内部六百三十六：精妙背包适配（issue #20）——"发现自己背包满了之后，再检索一下
    // 有没有精妙背包。有的话就装进去。" 走 女仆框架 现成的额外容器 API（javap 实证两版本签名一致），
    // 不自己去反射精妙背包（它给的是 CapabilityBackpackWrapper，不是 ITEM_HANDLER）
    MISC_BACKPACK_OVERFLOW = BUILDER.comment("背包满时装进精妙背包（默认开）：女仆自己的背包塞不下时，把溢出的那一份再试一次她身上的\"额外容器\"——饰品栏里的精妙背包 / 旅行者背包（TLM 本体的 compat.extracontainer 体系，精妙背包坐 curios 的 back 槽）。\n\n【生效条件】需要 Curios 在场 + TLM 的「女仆饰品」功能开启 + 背包真的戴在她饰品栏里（拿在手上/放在别处不算，TLM 也不认）；一件都不满足时不启用本功能。\n\n【绝不吞物品】额外容器再塞不下才落地——最坏情况仍是「掉在地上」")
            .translation("config.promaid.misc.backpackOverflow").define("backpackOverflow", true);
    // 存储外模（存储外模）存储联动（默认关）：配套命令 /maid_smart bd_*。
    // 默认关的理由：它**会真实搬动物品**（从她背包/掉落物里扣除、插进维度网络），且依赖第三方存储模组。
    MISC_BD_STORAGE = BUILDER.comment("超越维度存储联动（默认关）：把女仆采矿/伐木/收成的产物自动存进"
            + "【她主人的主网络】，并在规则要求时从主网络取货；规则写在 config/promaid_bd_rules.json。"
            + "\n\n【为什么默认关】它会真实搬动物品（从她背包或掉落物里扣除、插进网络），且只在装了"
            + "超越维度（beyonddimensions）时才有意义——没装时整条链路自动不生效（全反射软兼容）。"
            + "\n\n【两级门禁】本开关（全局）+ 该女仆自己的开关（/maid_smart bd_deposit true，存 persistentData）。"
            + "\n\n【网络是按玩家的】女仆用的是**她主人的主网络**——她自己不是玩家、取不到网络。"
            + "\n\n【命令】bd_probe / bd_query / bd_deposit[_dry|_now] / bd_restock_[dry|now] / "
            + "bd_flush_[dry|now] / bd_rule（move·keep·keepN·keepAtLeast·remove·list·tags·builtin）")
            .translation("config.promaid.misc.bdStorage").define("bdStorage", false);
    // 早期内部：农场连锁收获数量上限可自定义
    MISC_CHAIN_HARVEST_LIMIT = BUILDER.comment("农场连锁收获上限（格）：一次连锁收割的最大格数（默认 24，大农田多轮清完）")
            .translation("config.promaid.misc.chainHarvestLimit").defineInRange("chainHarvestLimit", 24, 4, 96);
    // 早期内部：农场批量种植（与连锁收获同格式）——到田里一次种一片空耕地
    MISC_BATCH_PLANT = BUILDER.comment("农场批量种植（种植时以当前格为中心蔓延，把相连农田里的空耕地一次全种上）")
            .translation("config.promaid.misc.batchPlant").define("batchPlant", true);
    MISC_BATCH_PLANT_LIMIT = BUILDER.comment("农场批量种植上限（格）：一次批量种植的最大格数（默认 24，大农田多轮种完）")
            .translation("config.promaid.misc.batchPlantLimit").defineInRange("batchPlantLimit", 24, 4, 96);
    // 早期内部三百五十二：树苗骨粉催熟（伐木女仆背包有骨粉 → 对身边树苗催熟）
    // 早期内部三百五十三：节拍改 0.5 秒一次（要求）
    MISC_MAID_BONEMEAL_SAPLING = BUILDER.comment("树苗骨粉催熟（默认开）：伐木模式的女仆背包里有骨粉时，对身边（半径 6 格、垂直 ±2）的树苗使用骨粉催熟——每 0.5 秒尝试一次，优先催熟已种下的树苗而不是种新的；【骨粉催熟不受光照限制】（地下/室内种下照常催熟），但树干上方被实心方块挡死的树苗不浪费骨粉（长不出来）；深色橡树苗不催（单株永不生长）。关闭 = 女仆不使用骨粉")
            .translation("config.promaid.misc.maidBonemealSapling").define("maidBonemealSapling", true);
    // 早期内部三百五十五：农场作物骨粉催熟（与树苗同款逻辑——主副手/背包找骨粉、
    // 施肥时主手换持骨粉、0.5 秒一株、粒子反馈）
    MISC_MAID_BONEMEAL_FARM = BUILDER.comment("农场作物骨粉催熟（默认开）：农场模式的女仆背包里有骨粉时，对身边（半径 16 格、垂直 ±4）的未成熟作物使用骨粉催熟——每 0.5 秒尝试一株（带粒子特效），优先催熟已种下的作物而不是等自然成熟；只催【当前世界有骨粉配方】的作物（原版/模组作物自动兼容），成熟作物不催（催了也白费）；施肥时主手临时换持骨粉，停止 1 秒后自动还原。关闭 = 女仆不使用骨粉")
            .translation("config.promaid.misc.maidBonemealFarm").define("maidBonemealFarm", true);
    MISC_MAID_BONEMEAL_CROP_BLACKLIST = BUILDER.comment("骨粉催熟作物黑名单（完整方块注册名，逗号分隔；留空 = 所有可催熟作物都催）：名单里的方块农场女仆不会用骨粉催熟——用于排除路边点缀的花簇、装饰性模组植物等。面板：生产与工作 → 农场 → 骨粉作物名单，会列出全部可被骨粉催熟的作物逐项勾选。")
            .translation("config.promaid.misc.maidBonemealCropBlacklist")
            .defineList("maidBonemealCropBlacklist", java.util.List.of(),
                    o -> o instanceof String s && !s.isEmpty());
    // 早期内部：排班表总开关（反馈"玩家可操作"原则——新功能都要有手册内开关）
    MISC_SCHEDULE_ENABLED = BUILDER.comment("排班表系统（默认开）：按游戏内时间自动应用女仆的排班日程；关闭后排班调度停摆（已保存的日程不丢，重新打开恢复生效），女仆保持当前任务")
            .translation("config.promaid.misc.scheduleEnabled").define("scheduleEnabled", true);
    // 早期内部六十一：战斗还原后排班宽限——威胁在还原威胁半径边缘闪烁时，
    // 战斗↔还原循环不再立刻把排班段任务压回去（还原后先干原任务一段时间）
    MISC_SCHEDULE_RESTORE_GRACE = BUILDER.comment("战斗还原后排班宽限（tick，默认 60=3 秒）：主动战斗结束还原原任务后，排班调度等待这么久才接管（期间她继续干战斗前的任务）——防威胁闪烁导致战斗/还原/排班反复拉扯；0 = 还原立即交排班")
            .translation("config.promaid.misc.scheduleRestoreGrace").defineInRange("scheduleRestoreGrace", 60, 0, 400);
    // 早期内部一百三十三：切换前可用性检测 + 反向抑制三件套
    MISC_SCHEDULE_AVAILABILITY_CHECK = BUILDER.comment("排班切换前完整可用性检测（默认开）：开启时段任务应用前还检查目标任务附近有没有活干（挖矿有无矿/伐木有无树/烧制有无炉子/酿造有无酿造台/农场有无作物）——没活不切、保持当前任务；关闭 = 只查任务自己的可用开关（isEnable），任务状态跟着时间段落真实切换")
            .translation("config.promaid.misc.scheduleAvailabilityCheck").define("scheduleAvailabilityCheck", true);
    MISC_SCHEDULE_REVERSE_WINDOW_TICKS = BUILDER.comment("排班反向切换窗口（tick，默认 200=10 秒）：两次任务切换间隔在此窗口内才可能被判为 A→B→A 反向横跳；正常时段切换相隔约 2000 tick，天然不会被误判")
            .translation("config.promaid.misc.scheduleReverseWindowTicks").defineInRange("scheduleReverseWindowTicks", 200, 20, 1200);
    MISC_SCHEDULE_REVERSE_THRESHOLD = BUILDER.comment("排班反向切换阈值（默认 2）：窗口内累计反向次数达到该值即压制本次切换")
            .translation("config.promaid.misc.scheduleReverseThreshold").defineInRange("scheduleReverseThreshold", 2, 1, 20);
    MISC_SCHEDULE_REVERSE_COOLDOWN_TICKS = BUILDER.comment("排班反向切换冷却（tick，默认 200=10 秒）：压制反向切换后保持多久不再反向切")
            .translation("config.promaid.misc.scheduleReverseCooldownTicks").defineInRange("scheduleReverseCooldownTicks", 200, 20, 1200);
    // 早期内部一百七十六（移植 女仆框架-法术类 MINIMUM_TASK_HOLD_TICKS）：排班最短持有期
    MISC_SCHEDULE_MIN_HOLD_TICKS = BUILDER.comment("排班最短持有期（tick，默认 60=3 秒，借鉴 TLM-Sincerely MINIMUM_TASK_HOLD_TICKS）：任何一次排班切换后，此期间内不允许再切换（无论段怎么变）——防段边界秒切/战斗还原压任务导致的连切；正常时段切换相隔约 2000 tick，不受影响；0 = 关闭最短持有")
            .translation("config.promaid.misc.scheduleMinHoldTicks").defineInRange("scheduleMinHoldTicks", 60, 0, 1200);
    // 早期内部一百七十六（移植 女仆框架-法术类 FORCE_BRAIN_REFRESH_ON_STUCK）：切段后大脑自愈
    MISC_SCHEDULE_FORCE_BRAIN_REFRESH = BUILDER.comment("排班切段后大脑自愈（默认开，借鉴 TLM-Sincerely FORCE_BRAIN_REFRESH_ON_STUCK）：段任务应用成功后 3 秒，若女仆任务仍是段任务、但脑内无任何工作记忆（走位/攻击/目标——非坐姿站桩工作可能被 TLM 脑活动卡住），强制 refreshBrain 一次重建 AI；关 = 完全信任 TLM")
            .translation("config.promaid.misc.scheduleForceBrainRefresh").define("scheduleForceBrainRefresh", true);
    // 早期内部一百八十三（反馈："排班状态下增大活动的范围"）：女仆框架 home 模式 restrictTo
    // 的半径下限（女仆框架 自带 MAID_WORK/IDLE/SLEEP_RANGE 默认只有 8~16 格）
    // 早期内部五百六十二：默认 32 → 12 回归 女仆框架 原版量级——旧默认放大三倍正是
    // "不跟随女仆工作区域走乱"的观感放大器；32 变成明确的大范围选项（迁移只迁旧默认）
    SCHEDULE_ACTIVITY_RANGE = BUILDER.comment("排班活动半径（格，默认 12）：排班/在家模式下女仆的工作区域半径下限——这是 TLM home 模式的「工作区域」圈（工位/休闲锚点 ± 本值），任务选点、散步、巡逻都被钳在圈内；本项取 max(本值, TLM 设置) 生效，想让她大范围干活就调大（8~512）")
            .translation("config.promaid.misc.scheduleActivityRange").defineInRange("scheduleActivityRange", 12, 8, 512);
    MISC_SCHEDULE_RANGE_FLOOR = BUILDER.comment("排班活动半径下限生效（默认开）：开 = 工作区域的半径取「max(排班活动半径, TLM 设置)」，本模组那个数只是下限（TLM 调更大时听 TLM 的）；关 = 完全用 TLM 自己的设置（工作/休闲/睡眠三个半径），本模组一个数都不掺")
            .translation("config.promaid.misc.scheduleRangeFloor").define("scheduleRangeFloor", true);
    // 早期内部八百五十九：杂项类改行为的介入补开关（默认开）——随 DIY 关
    MISC_FARMLAND_GUARD = BUILDER.comment("不踩坏农田（默认开）：女仆经过/落在农田上不再把它踩成泥土。关闭 = 回原版（她会踩坏农田）")
            .translation("config.promaid.misc.farmlandGuard").define("farmlandGuard", true);
    MISC_TOOL_AUTO_EQUIP = BUILDER.comment("任务工具自动装备（默认开）：按任务自动把合适工具/武器换到主手、战斗时补副手盾牌、建造时强制坐下。关闭 = 回原版（她不做任何自动换装，主手完全听玩家）")
            .translation("config.promaid.misc.toolAutoEquip").define("toolAutoEquip", true);
    MISC_BAUBLE_TOTEM = BUILDER.comment("饰品/背包不死图腾复活（默认开）：女仆自己致命伤时从饰品栏或背包自动消耗不死图腾复活（手里已有图腾仍由原版处理）。关闭 = 回原版（只有手里拿着图腾才会触发）")
            .translation("config.promaid.misc.baubleTotem").define("baubleTotem", true);
    MISC_ORB_JOIN = BUILDER.comment("经验球归挖矿女仆（默认开）：经验球附近没有玩家、但附近有挖矿任务的已加载女仆时，让她把经验收走。关闭 = 回原版（经验球不会被她自动吸收）")
            .translation("config.promaid.misc.orbJoin").define("orbJoin", true);
    MISC_EQUIP_RESCUE = BUILDER.comment("装备离身诊断（默认开）：女仆装备槽被清空时，只记录离身的那件东西去哪儿了（她身上 / 玩家侧 / 光标 / 地上），不再自动补一件。关掉 = 连日志也不记。")
            .translation("config.promaid.misc.equipRescue").define("equipRescue", true);
    MISC_WORK_TELEPORT_HOLD = BUILDER.comment("干活时不被召回（默认开）：女仆在挖矿/伐木期间，两条\"太远就回去\"的判据一起松——① TLM 自带的「离主人太远就瞬移回主人身边」暂不生效；② 「工作范围」圈的半径读数临时顶到罩得住「她到主人 / 到圈心 / 她自己的检索范围」（+8 格），于是排班/在家的「出圈（半径+4）就传送回工位、否则自己走回去」与跟随模式的「太远就传送 / 太远就自己走回来」都不会半路把她拽回来（跟随那两个分支还会每 tick 清掉她的寻路 → 原地走一步停一步，一并消掉）。切任务 / 行为停转当拍回落常态。关闭 = 回原版（照常被传送、照常被圈拽回）")
            .translation("config.promaid.misc.workTeleportHold").define("workTeleportHold", true);
    MISC_HOME_MOVEMENT = BUILDER.comment("home 模式走位（默认开）：在家模式女仆没有移动目标时，由本模组给 home 锚点附近的随机走位（非干活的持续巡逻、宰杀任务无牲畜时去附近闲逛）。关闭 = 回原版（home 女仆站原地不动）")
            .translation("config.promaid.misc.homeMovement").define("homeMovement", true);
    MISC_STATIONARY_LOCK = BUILDER.comment("站桩锁位（默认开）：站桩/建造坐姿的女仆从实体移动层锁死水平位移（防被各种直连通道推着走）。关闭 = 回原版（坐姿/站桩的她可能被移动源推走）")
            .translation("config.promaid.misc.stationaryLock").define("stationaryLock", true);
    MISC_PLACED_GOLD_MARK = BUILDER.comment("女仆放置方块的金色描边（默认开，纯客户端渲染 + 潜行右键）：她搭路/垫脚/垫塔放的方块套一层金色描边（蓝图建造与指标石临时搭建不在内）；潜行右键描边方块 = 立刻强制回收成掉落物（优先级最低：手里拿着方块、或方块/手里的东西另有交互时一律让位；不用等它到期、或收回她背包）。关闭 = 回原版（无描边、右键不接管）")
            .translation("config.promaid.misc.placedGoldMark").define("placedGoldMark", true);
    MISC_FISHING_CHAIR = BUILDER.comment("钓鱼自动坐垫（默认开）：钓鱼女仆自动生成坐垫并维持坐垫走位。关闭 = 回原版（不生成坐垫）")
            .translation("config.promaid.misc.fishingChair").define("fishingChair", true);
    // 早期内部九百九十三【接管总闸】钓鱼 / 农场（默认开 · 随 DIY 关）：面板「钓鱼」「农场与宰杀」
    // 两页各自的第一条；关 = 该玩法完全按 女仆框架 原版（各子开关保留勾选，重新打开即恢复）。
    MISC_TAKE_OVER_FISHING = BUILDER.comment("接管钓鱼（默认开）：开 = 本模组对钓鱼玩法的增强全部生效（附近没椅子/船时主动找开阔水域、自带坐垫生成在岸边并维持坐垫走位）。关闭 = 钓鱼完全交还 TLM 原版：不做主动找水、不生成坐垫（下面「钓鱼自动坐垫」的勾选保留，重新打开立即恢复）")
            .translation("config.promaid.misc.takeOverFishing").define("takeOverFishing", true);
    MISC_TAKE_OVER_FARM = BUILDER.comment("接管农场（默认开）：开 = 本模组对农场玩法的增强全部生效（连锁收获、批量种植、掉落物顺手拾取、锄地、骨粉催熟、不踩坏农田）。关闭 = 农场完全交还 TLM 原版：上面这些增强全体停手，她只按原版一格一格慢慢干（各子开关的勾选保留，重新打开立即恢复；本页的宰杀不受本开关管）")
            .translation("config.promaid.misc.takeOverFarm").define("takeOverFarm", true);
    MISC_DRIVEN_NO_STROLL = BUILDER.comment("坐骑不闲逛（默认开）：被本模组女仆驾驶的坐骑不许自己随机溜达（原版只对玩家乘客做这件事）。关闭 = 回原版（女仆驾驶时坐骑仍会自己溜达）")
            .translation("config.promaid.misc.drivenNoStroll").define("drivenNoStroll", true);
    MISC_SERVER_FORCED_CONFIG = BUILDER.comment("多人服务器：配置以服务端为准（默认关）。\n\n【作用】关着 = 各人改各人自己那份配置，互不干扰。打开后全服以服务端这一份为准：服务端把配置推给每个客户端，非 OP 只能看、不能改，OP 在面板里的改动写回服务端并同步全服。\n\n【显示条件】只在专用服务器、或局域网里已有多人在线时，且只对本机是 OP 的玩家显示这一行；单机不显示。\n\n【撤销】关掉它，或直接改服务端的 config/promaid-common.toml，即可恢复各人自配。")
            .translation("config.promaid.misc.serverForcedConfig").define("serverForcedConfig", false);
    // 【R1079】整合包/生存服：开局手册的发放与配置入口拆分。
    MISC_GIVE_STARTER_BOOKS = BUILDER.comment("进入存档时发书（默认开）：首次进入存档时把《身怀百技手册》与《排班表》放进背包。关闭 = 一件都不发（整合包作者可让玩家自行获取）。只影响首次发放，已领过的存档不受影响")
            .translation("config.promaid.misc.giveStarterBooks").define("giveStarterBooks", true);
    MISC_BOOK_CONFIG_ACCESS = BUILDER.comment("手册显示配置入口（默认开）：手册首页的「模组详细配置」与「DIY / 默认模式」两个按钮。关闭 = 手册只保留指南/建造/女仆/记忆，生存玩家看不到配置页；整合包作者可先 DIY 好默认配置再关掉它（配置本身仍可从模组列表的 Config 进入）")
            .translation("config.promaid.misc.bookConfigAccess").define("bookConfigAccess", true);
    MISC_ACHIEVEMENTS = BUILDER.comment("成就系统（默认开）：换盾、图腾救主、空袭起飞、连锁回收 16 块、百人斩等时刻会像原版进度一样弹提示并记进「身怀百技」那一栏（只记进度、给少量经验，不改任何玩法）。关闭 = 不再授予、不再弹窗，已获得的进度原样保留")
            .translation("config.promaid.misc.achievements").define("achievements", true);
        MISC_ANGEL_DUEL_PROTECTION = BUILDER.comment("切磋保护（默认开）。\n\n【只影响切磋】玩家主动挑战她的场次里：龙卷风原地不动，炮弹固定 10 点魔法伤害且不再连击递增，卷起一段时间后把人径向甩出；弹雨葬歌（第 6 段）玩家受到的伤害 ×0.4；不给弹射物保护饰品；第 8/9 段不出浮游炮（没装 TACZ 时用弓弩的浮游炮保留）；最终段万法皆通只给梦云水晶；面朝她举盾可挡下她的全部攻击，且每次只扣 1 点耐久；第 4/5 段重锤与长矛命中范围收窄，玩家速度比她快时可躲开；玩家切创造模式时她改打玩家名下的单位，切回生存恢复锁敌；切磋中她被打败时播完动画回零态并清空饰品，不再消失。\n\n关闭 = 回到原来的硬核切磋。非切磋场次（打其它 Boss）不受影响。调节入口：手册 → ⚙ 模组详细配置 → 交互与杂项「切磋保护」。")
                .translation("config.promaid.misc.angelDuelProtection").define("angelDuelProtection", true);
        MISC_ANGEL_DUEL_DEATH_STAR_WITCH = BUILDER.comment("切磋败北死亡动作（默认关）。\n\n关 = 用「更多动画」的 fear_retreat_fall（被手打退摔倒，1.5 秒动画 + 3 秒保持最后姿势，脸部难过）；开 = 用星之魔女同款 death（5 秒，缓慢倒地）。\n\n只影响切磋被打败时的演出，非切磋死亡仍是升天。调节入口：手册 → ⚙ 模组详细配置 → 交互与杂项「切磋死亡动作」。")
                .translation("config.promaid.misc.angelDuelDeathStarWitch").define("angelDuelDeathStarWitch", false);
        MISC_ANGEL_NO_BLOCK_BREAK = BUILDER.comment("天使不拆方块（默认关）。\n\n打开后：她不再为了穿过地形去清掉挡在身前的方块（飞行走廊的破障整段停用），世界里不会被她掏出缺口，也不会有战后还原的补块。\n\n默认关 = 保持原样（她照旧拆掉挡路的方块，战斗结束 / 她离场时统一还原）。她自己的结界屏障、炸弹底座这类自有方块不受这条影响。\n\n注意：关掉破障后，她在山体 / 掩体里可能被挡在外面绕路，属于预期行为。\n\n调节入口：手册 → ⚙ 模组详细配置 → 交互与杂项「天使不拆方块」。")
                .translation("config.promaid.misc.angelNoBlockBreak").define("angelNoBlockBreak", false);
        MISC_ANGEL_ALTAR = BUILDER.comment("殉道坛默认生成（仅创建世界时预设，默认关）。\n\n新建世界时以这里的值作为 promaidAltar 规则的初始值；世界首次判定后会把 on/off 写进存档的 promaid_altar.choice，之后改这里或游戏规则都不再影响该存档。\n\n专用服务器没有创建界面，按这里的值决定；已有坛 marker 的旧存档继续维护原结构，不受这里影响。")
                .translation("config.promaid.misc.angelAltar")
                .define("angelAltar", false);
        MISC_ALTAR_SPAWN_X = BUILDER.comment("殉道坛天使生成点 X 偏移（相对坛心地面）")
                .translation("config.promaid.misc.altarSpawnX")
                .defineInRange("altarSpawnX", 4.735D, -1024.0D, 1024.0D);
        MISC_ALTAR_SPAWN_Y = BUILDER.comment("殉道坛天使生成点 Y 偏移（相对坛心地面）")
                .translation("config.promaid.misc.altarSpawnY")
                .defineInRange("altarSpawnY", 0.0D, -256.0D, 256.0D);
        MISC_ALTAR_SPAWN_Z = BUILDER.comment("殉道坛天使生成点 Z 偏移（相对坛心地面）")
                .translation("config.promaid.misc.altarSpawnZ")
                .defineInRange("altarSpawnZ", 0.0D, -1024.0D, 1024.0D);
        MISC_ALTAR_TELEPORT_X = BUILDER.comment("殉道坛玩家传送点 X 偏移（相对天使生成点）")
                .translation("config.promaid.misc.altarTeleportX")
                .defineInRange("altarTeleportX", 0.313D, -1024.0D, 1024.0D);
        MISC_ALTAR_TELEPORT_Y = BUILDER.comment("殉道坛玩家传送点 Y 偏移（相对天使生成点）")
                .translation("config.promaid.misc.altarTeleportY")
                .defineInRange("altarTeleportY", 2.0D, -256.0D, 256.0D);
        MISC_ALTAR_TELEPORT_Z = BUILDER.comment("殉道坛玩家传送点 Z 偏移（相对天使生成点）")
                .translation("config.promaid.misc.altarTeleportZ")
                .defineInRange("altarTeleportZ", -118.0D, -1024.0D, 1024.0D);
        MISC_OVERLAY_UNDER_SHADERS = BUILDER.comment("光影 / 性能模组下仍显示叠加层（默认开）。\n\n装了 Sodium / Embeddium / Rubidium / Iris / Oculus 时，天使轨迹、浮游炮红线、放置方块描边、飞行轨迹这些走核心 RenderType（LINES / DEBUG_QUADS / leash）的世界空间叠加层照常显示——它们只是线框和薄片，光影片段管线本身有对应程序。\n\n仍然一律停画的只有实心填充层：炸弹落点地面高亮、建造 / 索引石预览的填充块。\n\n如果某个光影包下画面异常，把这条关掉即可回到「装了这类模组就全部停画」的做法。\n\n调节入口：手册 → ⚙ 模组详细配置 → 交互与杂项「光影下仍显示叠加层」。")
                .translation("config.promaid.misc.overlayUnderShaderPack")
                .define("overlayUnderShaderPack", true);
    BUILDER.pop();

        // ---- 语音（早期内部：TTS 音量倍率 / 系统消息朗读 / 系统语音包 / 语音缓存）----
        BUILDER.comment("语音设置（TTS 音量倍率 / 系统消息朗读 / 系统语音包 / 语音缓存）")
                .translation("config.promaid.voice").push("voice");
        TTS_VOLUME_MULTIPLIER = BUILDER.comment("TTS 语音播放音量倍率（与伤害/减伤无关！）：TLM 播放 TTS 语音时的原始音量为 1.0（偏小），此值直接乘在播放音量上——1.5 = 音量放大 50%，2.0 = 放大一倍，0.5 = 减半。默认 2.0，范围 0.1-5.0。作用于 LLM 对话 TTS 与系统消息 TTS 的播放音量")
                .translation("config.promaid.voice.volumeMultiplier")
                .defineInRange("volumeMultiplier", 2.0, 0.1, 5.0);
        TTS_SYSTEM_ENABLED = BUILDER.comment("系统消息朗读（感知/工作/自保等规则气泡也播放 TTS 语音）")
                .translation("config.promaid.voice.systemEnabled").define("systemEnabled", true);
        TTS_SYSTEM_COOLDOWN_S = BUILDER.comment("系统消息朗读冷却（秒，同一女仆两次朗读最小间隔）")
                .translation("config.promaid.voice.systemCooldownS")
                .defineInRange("systemCooldownS", 8, 0, 60);
        TTS_VOICE_PACK_ENABLED = BUILDER.comment("系统语音包（config/maid_smart/system_voice/ 下 manifest.json 映射文本→ogg，命中则免 TTS 直接播放）")
                .translation("config.promaid.voice.voicePackEnabled").define("voicePackEnabled", true);
        TTS_CACHE_MAX_FILES = BUILDER.comment("TTS 语音缓存上限（config/maid_smart/voice_cache/，训练一次保存后复用；超出删最旧）")
                .translation("config.promaid.voice.cacheMaxFiles")
                .defineInRange("cacheMaxFiles", 200, 10, 2000);
        // 早期内部四百二十：内置日语语音包（要求——训练日语系统消息语音打进 jar，
        // 触发系统消息自动播放；可在手册/面板调开关、音量、最小间隔；播放时暂压 女仆框架 原生语音包）
        TTS_JAR_PACK_ENABLED = BUILDER.comment("内置日语语音包（默认开）：随 mod 附带的女仆日语语音（122 条：67 条系统消息 + 49 条排班气泡 + 6 条拥抱/摸头亲昵台词），触发系统消息时自动播放——优先级高于 TLM 原生语音包与 TTS 合成；关掉则只走磁盘语音包/TTS。已按情境分五档情绪（战斗·紧张/关心·温柔/俏皮·日常/干活·汇报/请求·为难）重制——同一位女仆的两条参考音频 + 语速区分，不再一律平淡")
                .translation("config.promaid.voice.jarPackEnabled").define("jarPackEnabled", true);
        TTS_JAR_PACK_VOLUME = BUILDER.comment("内置语音包音量倍率（默认 1.0，范围 0.1-20.0）：只作用于内置日语语音包的播放音量，与上面的「TTS 语音播放音量倍率」相乘。语音素材已做峰值归一化（响度约 +11 dB），1.0~2.0 一般就够；仍嫌小可调到最高 20")
                .translation("config.promaid.voice.jarPackVolume")
                .defineInRange("jarPackVolume", 1.0, 0.1, 20.0);
        TTS_JAR_PACK_MIN_INTERVAL_S = BUILDER.comment("内置语音包最小间隔（秒，默认 5）：同一女仆两次播放内置语音之间的最小间隔，防连续系统消息刷屏轰炸。8 → 5 秒——支援/互助类语音与系统消息共用这道门，间隔太长时一场战斗里只播得出一两句，听感上像「支援语音没做」。调小 = 语音更密（可能重叠），调 0 = 不限制")
                .translation("config.promaid.voice.jarPackMinIntervalS")
                .defineInRange("jarPackMinIntervalS", 5, 0, 60);
        TTS_JAR_PACK_MUTE_NATIVE = BUILDER.comment("播放时暂压原生语音包（默认开）：内置语音播放期间，TLM 原生语音包（女仆音效/语音）暂时静音，播放结束自动解除——避免两套语音重叠")
                .translation("config.promaid.voice.jarPackMuteNative").define("jarPackMuteNative", true);
        BUILDER.pop();

        // R1528：客户端粒子百分比（手册 → 系统与杂项 → 交互与杂项 里调；单机生效）
        CLIENT.comment("天使特效（客户端专属——专用服务器不加载本节）").push("angelVfx");
        ANGEL_PARTICLE_PERCENT = CLIENT.comment("她发出的粒子按此百分比缩放（5~100，默认 50）。调节入口：手册 → ⚙ 模组详细配置 → 系统与杂项 → 交互与杂项「天使粒子百分比」。")
                .defineInRange("particlePercent", 50, 5, 100);
        CLIENT.pop();

        SPEC = BUILDER.build();
        INTERNAL_SPEC = INTERNAL.build();
        CLIENT_SPEC = CLIENT.build();
    }

    /** R1528：客户端配置是否已加载（专用服 = false）。 */
    public static boolean clientConfigLoaded() {
        return CLIENT_SPEC.isLoaded();
    }

    /** R1528：天使粒子百分比（未加载时 = 100）。 */
    public static int angelParticlePercent() {
        return CLIENT_SPEC.isLoaded() ? ANGEL_PARTICLE_PERCENT.get() : 100;
    }


    /** R1528：写入并保存粒子百分比（面板用，钳制到 5~100）。 */
    public static void setAngelParticlePercent(int v) {
        if (!CLIENT_SPEC.isLoaded()) {
            return;
        }
        try {
            ANGEL_PARTICLE_PERCENT.set(Math.max(5, Math.min(100, v)));
            CLIENT_SPEC.save();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSmartConfig.client", ignored);
        }
    }

    /**
     * 「口渴」口渴模组 Was Taken（modid=thirst）是否在场——喂水两项配置的条件注册判据。
     * 本类静态初始化发生在 mod 构造期（ModList 已就绪）；万一被更早加载，保守视为未装
     * （喂水整段不出现，运行时行为由 口渴模组Compat.available() 同口径把关，不会矛盾）。
     */
    private static boolean thirstModLoaded() {
        try {
            return net.neoforged.fml.ModList.get().isLoaded("thirst");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSmartConfig", ignored);
            return false;
        }
    }

    private MaidSmartConfig() {
    }
}
