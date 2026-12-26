package com.maidsmart;

import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Promaid（更智能的女仆框架，早期内部）的 @Mod 入口。
 *
 * 由原 maid_smart 改名重组（早期内部 拆分）：全部可独立运行功能（只依赖原版 女仆框架）
 * 迁入本模组——建造系统/工头、AI 工具、自保、主动对话、基础记忆、挖矿/整理/
 * 烹饪/酿造/建造任务。本模组零依赖，可单独运行。
 *
 * Forge 要求 mods.toml 声明的每个 mod 都能在 jar 中找到对应的 @Mod 注解类；
 * 女仆框架 的扩展发现扫描 ModList 中的 @LittleMaidExtension——本类必须存在，
 * ProMaidExtension 才能被 女仆框架 发现并注册全部功能。
 *
 * 兼容性说明（早期内部）：物品/网络/TaskData/蓝图路径等持久化标识【保留
 * maid_smart 命名空间】（如 maid_smart:blueprint_book）——旧存档物品与数据
 * 不丢失。仅 modId 变为 promaid。
 */
@Mod("promaid")
public class ProMaidMod {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("maid_smart");

    /** Promaid 手册（早期内部）：右键打开全部蓝图列表（内置+外部），点击即让附近女仆建造 */
    public static final DeferredItem<Item> BLUEPRINT_BOOK = ITEMS.register("blueprint_book",
            () -> new com.maidsmart.build.BlueprintBookItem(new Item.Properties()));

    /** 排班表（早期内部）：纸+墨囊合成，右键打开排班界面（快捷设置 + 按游戏内时间的日程编排） */
    public static final DeferredItem<Item> SCHEDULE_BOOK = ITEMS.register("schedule_book",
            () -> new com.maidsmart.schedule.ScheduleBookItem(new Item.Properties()));

    /** 女仆药剂手册（早期内部二百七十七）：水瓶+书本合成，右键女仆打开酿造配置 GUI */
    /** 早期内部：最近一次配置事件带来的 COMMON 配置对象——迁移改完值后显式 save，
     *  让磁盘文件与运行时一致（NeoForge 不会自动回写迁移结果）。 */
    public static net.neoforged.fml.config.ModConfig COMMON_CONFIG;

    public static final DeferredItem<Item> BREW_MANUAL = ITEMS.register("brew_manual",
            () -> new com.maidsmart.brew.BrewManualItem(new Item.Properties()));

    /** 指标石（早期内部）：9 平滑石头合成，右击方块锁定（绿→红）→ 右击女仆绑定 → 临时搭建 */
    public static final DeferredItem<Item> INDEX_STONE = ITEMS.register("index_stone",
            () -> new com.maidsmart.build.IndexStoneItem(new Item.Properties()));

    /** 压缩盒（早期内部六百一十六）：5 格 × 每格 114514，放进女仆背包 = 背包延伸
     *  （网络层经 @EventBusSubscriber 自注册，与药剂手册同款）
     *  【R1146】不可堆叠：一叠多个盒子共用同一份 NBT，拆 stack 会把内容复制成多份。 */
    public static final DeferredItem<Item> COMPRESSION_BOX = ITEMS.register("compression_box",
            () -> new com.maidsmart.box.CompressionBoxItem(new Item.Properties().stacksTo(1)));

    /** 武装拴绳（早期内部六百六十七）：右击飞行中的女仆把自己挂到她下方（直升机二号位），再右击解除 */
    public static final DeferredItem<Item> COMBAT_LEASH = ITEMS.register("combat_leash",
            () -> new com.maidsmart.combat.CombatLeashItem(new Item.Properties()));

    /** 骑乘指挥棒（早期内部）：右击已上鞍的坐骑与自己的女仆各一次 = 配对，她骑上去跟着主人走 */
    public static final DeferredItem<Item> RIDE_BATON = ITEMS.register("ride_baton",
            () -> new com.maidsmart.combat.RideBatonItem(new Item.Properties()));

    /** 巡逻航图（早期内部）：扫帚模式 + home 模式下沿玩家画的轨道巡逻——右键开界面，轨道管理页里
     *  绑定女仆 / 点「开始标记」后用鼠标中键打点 / 点「连接」首尾成环（并查障碍物） */
    public static final DeferredItem<Item> PATROL_CHART = ITEMS.register("patrol_chart",
            () -> new com.maidsmart.patrol.PatrolChartItem(new Item.Properties()));

    /** 饰品「大运」（早期内部八百零四）：鞘翅飞行途中击毁周边 5×5×5 内的软方块。
     *  女仆侧 = 放进她自己的饰品栏且处于空袭模式；玩家侧 = 放进 饰品栏外模 饰品栏后滑翔 */
    public static final DeferredItem<Item> DA_YUN = ITEMS.register("da_yun",
            () -> new com.maidsmart.accessory.DaYunItem(new Item.Properties()));

    /** R1313 / R1412：枪弹天使刷怪蛋——只有刷怪蛋 / 指令能生成（见 AngelRegistry 注释）；
     *  专属子类挂说明栏，染色改纯白（贴图自带颜色，不再吃原版蛋染色） */
    public static final DeferredItem<Item> BULLET_ANGEL_SPAWN_EGG = ITEMS.register("bullet_angel_spawn_egg",
            () -> new com.maidsmart.angel.AngelSpawnEggItem(
                    com.maidsmart.angel.AngelRegistry.BULLET_ANGEL, 0xFFFFFF, 0xFFFFFF,
                    new Item.Properties()));

    /** R1842：殉道之羽——女仆框架祭坛合成，主世界长夜露天升空进入殉道坛维度；
     *  不可堆叠、使用不消耗，坛内再次使用返回来处。 */
    public static final DeferredItem<Item> MARTYR_FEATHER = ITEMS.register("martyr_feather",
            () -> new com.maidsmart.angel.MartyrFeatherItem(new Item.Properties().stacksTo(1)));

    /** R1881：击败天使 50% 掉落的唱片；曲目与第 4 段战斗 BGM 相同，放进唱片机播放。 */
    public static final DeferredItem<Item> ANGEL_BGM_DISC = ITEMS.register("angel_bgm_disc",
            () -> new com.maidsmart.angel.AngelBgmDiscItem());

    /** R2043：内置移植长矛（破晓之矛 · 赫莱昂）——直接携带长矛蓄力/戳刺行为。R2045：专武不可破坏。 */
    public static final DeferredItem<Item> ANGEL_SPEAR = ITEMS.register("angel_spear",
            () -> new com.maidsmart.combat.AngelSpearItem(new Item.Properties()
                    .durability(com.maidsmart.combat.AngelSpearItem.DURABILITY)
                    .component(net.minecraft.core.component.DataComponents.UNBREAKABLE,
                            new net.minecraft.world.item.component.Unbreakable(false))
                    .rarity(net.minecraft.world.item.Rarity.EPIC).fireResistant()
                    .attributes(com.maidsmart.combat.AngelSpearItem.createAttributes())));

    /** R2043：内置移植重锤（宣判之锤 · 迦铎尔）——继承原版 MaceItem 的完整重锤行为。R2045：专武不可破坏。 */
    public static final DeferredItem<Item> ANGEL_MACE = ITEMS.register("angel_mace",
            () -> new com.maidsmart.combat.AngelMaceItem(new Item.Properties()
                    .rarity(net.minecraft.world.item.Rarity.EPIC).durability(500)
                    .fireResistant()
                    .component(net.minecraft.core.component.DataComponents.UNBREAKABLE,
                            new net.minecraft.world.item.component.Unbreakable(false))
                    .component(net.minecraft.core.component.DataComponents.TOOL,
                            net.minecraft.world.item.MaceItem.createToolProperties())
                    .attributes(com.maidsmart.combat.AngelMaceItem.createAttributes())));

    /** R2043：内置移植弓（圣咏之弓 · 瑟弥雅）——原版弓的完整蓄力/射击/附魔行为。R2045：不可破坏且自带无限。 */
    public static final DeferredItem<Item> ANGEL_BOW = ITEMS.register("angel_bow",
            () -> new com.maidsmart.combat.AngelBowItem(new Item.Properties()
                    .durability(com.maidsmart.combat.AngelBowItem.DURABILITY)
                    .fireResistant()
                    .component(net.minecraft.core.component.DataComponents.UNBREAKABLE,
                            new net.minecraft.world.item.component.Unbreakable(false))));

    /** R2065：内置专武三叉戟（逆潮之戟 · 涅瑞尔）——激流三叉戟底子，无冷却突进且无需雨天。 */
    public static final DeferredItem<Item> ANGEL_TRIDENT = ITEMS.register("angel_trident",
            () -> new com.maidsmart.combat.AngelTridentItem(new Item.Properties()
                    .durability(com.maidsmart.combat.AngelTridentItem.DURABILITY)
                    .component(net.minecraft.core.component.DataComponents.UNBREAKABLE,
                            new net.minecraft.world.item.component.Unbreakable(false))
                    .rarity(net.minecraft.world.item.Rarity.EPIC).fireResistant()
                    .component(net.minecraft.core.component.DataComponents.TOOL,
                            net.minecraft.world.item.TridentItem.createToolProperties())
                    .attributes(com.maidsmart.combat.AngelTridentItem.createAttributes())));

    /** R2106：内置专武盾牌（守望之盾 · 萨赫利尔）——盾牌底子；守望模式下携带即正面持续举盾。 */
    public static final DeferredItem<Item> ANGEL_SHIELD = ITEMS.register("angel_shield",
            () -> new com.maidsmart.combat.AngelShieldItem(new Item.Properties()
                    .durability(com.maidsmart.combat.AngelShieldItem.DURABILITY)
                    .component(net.minecraft.core.component.DataComponents.UNBREAKABLE,
                            new net.minecraft.world.item.component.Unbreakable(false))
                    .rarity(net.minecraft.world.item.Rarity.EPIC).fireResistant()));

    /** R2052：隐藏物品——仅作为自定义天使箭矢的渲染模型载体，不进入创造栏。 */
    public static final DeferredItem<Item> ANGEL_ARROW = ITEMS.register("angel_arrow",
            () -> new Item(new Item.Properties()));

    /** R2015：未装长矛核心时的内置替代长矛（隐藏物品，供天使 1/5 段使用）。 */
    public static final DeferredItem<Item> FALLBACK_SPEAR = ITEMS.register("fallback_spear",
            () -> new com.maidsmart.combat.FallbackSpearItem(new Item.Properties().stacksTo(1)));

    /** R2017：缺 Trials / 铁魔法 / 万法皆通时替代同名附属物品（隐藏，贴图来自对应附属）。 */
    public static final DeferredItem<Item> FALLBACK_MACE = ITEMS.register("fallback_mace",
            () -> new Item(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<Item> FALLBACK_WIND_CHARGE = ITEMS.register("fallback_wind_charge",
            () -> new Item(new Item.Properties()));
    public static final DeferredItem<Item> FALLBACK_SPELL_BOOK = ITEMS.register("fallback_spell_book",
            () -> new Item(new Item.Properties().stacksTo(1)));
    static {
        for (String id : com.maidsmart.angel.AngelAddonSupport.FALLBACK_TRINKET_IDS) {
            ITEMS.register(com.maidsmart.angel.AngelAddonSupport.fallbackTrinketPath(id),
                    () -> new Item(new Item.Properties().stacksTo(1)));
        }
    }

    /** R1430：复活绕体内圈的法术图标——隐藏物品，只靠 CustomModelData 切 12 张法术贴图。 */
    public static final DeferredItem<Item> SPELL_ICON = ITEMS.register("spell_icon",
            () -> new Item(new Item.Properties()));

    /** R1528：未知的书稿——隐藏的成书，图书管理员出售（第 n 章标价 n 颗绿宝石）；
     *  内容是枪弹天使的背景故事，一张一章。 */
    public static final DeferredItem<Item> NAMELESS_CHAPTER = ITEMS.register("nameless_chapter",
            ProMaidMod::namelessBook);

    /** R1630：未知的书稿·合订本——多章装订后的独立物品（书册的独立贴图，不再是原版成书）。 */
    public static final DeferredItem<Item> NAMELESS_VOLUME = ITEMS.register("nameless_volume",
            ProMaidMod::namelessBook);

    /**
     * R1638：原版两条开书链路都按 vanilla 成书 id 卡门——javap 实证
     * {@code ServerPlayer.openItemGui} 只在 {@code stack.is(Items.WRITTEN_BOOK)} 时发开书包，
     * {@code LocalPlayer} 那条只认可写成书；散册 / 合订本是自有物品，右键什么都不发生。
     * 这里在客户端直接开书页（服务端只记统计）。
     */
    private static net.minecraft.world.item.WrittenBookItem namelessBook() {
        return new net.minecraft.world.item.WrittenBookItem(new net.minecraft.world.item.Item.Properties().fireResistant()) {
            @Override
            public net.minecraft.world.InteractionResultHolder<net.minecraft.world.item.ItemStack> use(
                    net.minecraft.world.level.Level level,
                    net.minecraft.world.entity.player.Player player,
                    net.minecraft.world.InteractionHand hand) {
                net.minecraft.world.item.ItemStack stack = player.getItemInHand(hand);
                player.awardStat(net.minecraft.stats.Stats.ITEM_USED.get(this));
                if (level.isClientSide) {
                    com.maidsmart.client.PromaidClientSetup.openWrittenBook(stack);
                }
                return net.minecraft.world.InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
        };
    }

    /** R1562：未知的书稿合并配方——同一物品不按 NBT 区分章节，必须自定义 matches/assemble。 */
    public static final DeferredRegister<net.minecraft.world.item.crafting.RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(net.minecraft.core.registries.Registries.RECIPE_SERIALIZER, "maid_smart");

    public static final net.neoforged.neoforge.registries.DeferredHolder<net.minecraft.world.item.crafting.RecipeSerializer<?>, net.minecraft.world.item.crafting.RecipeSerializer<?>> VOLUME_MERGE_SERIALIZER =
            RECIPE_SERIALIZERS.register("volume_merge",
                    () -> new net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<>(
                            VolumeMergeRecipe::new));

    /** R1562：未知的书稿的章数（lore/chapter_1..12.txt）——交易 / 掉落 / 合并 / 成就共用。 */
    public static final int NAMELESS_CHAPTER_COUNT = 12;

    /** R1562：《未知的书稿》合集的书名后缀。 */
    public static final String NAMELESS_VOLUME_HEAD = "合集";

    private static final java.util.Map<String, Integer> CHAPTER_ID_BY_TITLE = new java.util.HashMap<>();

    public ProMaidMod(ModContainer container) {
        // 【R1274】先把 Diag 类初始化掉。它只在 catch 里被调用，万一"第一次碰它"正好赶上
        // 栈已耗尽的 StackOverflowError，<clinit> 就会在栈上抛错、这个类永久损坏，
        // 此后每一处 Diag.swallow 都抛 NoClassDefFoundError（实测 2026-11-07 那次的第二阶段）。
        com.maidsmart.diag.Diag.touch();
        IEventBus modBus = container.getEventBus();
        ITEMS.register(modBus);
        RECIPE_SERIALIZERS.register(modBus);
        // R2014：本模组独立创造模式物品栏；原版建筑/工具页不再注入
        CreativeTabHandler.register(modBus);
        // R1313：枪弹天使实体类型 + 属性；「玩家留一滴血」的伤害闸门挂在游戏总线
        com.maidsmart.angel.AngelRegistry.register(modBus);
        // R1483：风暴粒子类型（maid_smart:gust，1.21.1 贴图/帧动画移植）
        com.maidsmart.angel.AngelParticles.register(modBus);
        // R1737：铁魔法在场才注册玩家的专属法术「七星坠击」（软依赖：缺模组整段跳过）
        if (net.neoforged.fml.ModList.get().isLoaded("irons_spellbooks")) {
            try {
                com.maidsmart.combat.MaidSpellCastCompat.registerIssSpells(modBus);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("ISS专属法术注册", t);
            }
        }
        // R2017：内置法术场推进不依赖铁魔法/万法皆通，始终注册。
        com.maidsmart.combat.MaidSpellCastCompat.registerSkillTicker();
        // R1409：把枪弹天使模型包落到 游戏目录/tlm_custom_pack/（女仆框架 只认这个文件夹）
        com.maidsmart.angel.AngelPackInstaller.install();
        // R2078：把内置阿瓦契尔 TaCZ 枪包落到 游戏目录/tacz/promaid_avachiel（GunPackLoader 只认这里）
        com.maidsmart.angel.AvachielPackInstaller.install();
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(com.maidsmart.angel.AngelRules.class);
        // R2078：玩家手持 TaCZ 阿瓦契尔——真实扣弹触发原版命中/特效，并取消 TaCZ 实体弹丸
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(com.maidsmart.angel.AvachielPlayerGun.class);
        // R2103：枪伤第二次尝试——百分比账本受击监听（账本未登记目标直接放行）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(com.maidsmart.angel.AngelPercentLedger.class);
        // R1528：未知的书稿的图书管理员交易——VillagerTradesEvent 走游戏总线（反编译实证）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(com.maidsmart.ProMaidMod.class);
        // R1562：手册到手 / 集齐未知的书稿的背包巡检挂在游戏总线
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                com.maidsmart.PromaidAdvancements.class);
        // R1423：永爱之刃会把天使从区块存储里手工摘除（不走 remove()），LevelTick 尾部把登记补回来
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(com.maidsmart.angel.AngelUnwindHeal.class);
        // R1408：喂食类外模一系模组会用 EntityInteract 抢走"给天使喂食"的右击，这里在 LOWEST 收回来
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(com.maidsmart.angel.AngelFeedGuard.class);
        // R1565：TACZ 枪击事件守门（装了 TACZ 才挂）——还原被女仆肢解取消的枪伤
        com.maidsmart.angel.AngelRules.hookTaczGunGuard();
        // 早期内部六百四十四：蛋糕变可食用——1.21.1 的食物是数据组件（Item 上已无
        // isEdible/getFoodProperties），所以用 NeoForge 的「改默认数据组件」事件给
        // minecraft:cake 补上 FOOD 组件。旧版这里挂的是一条注错方法的 mixin
        //（MaidCakeEdibleMixin 注入 Item.use 却把返回值写成 Boolean），右键蛋糕直接崩服。
        // 注意这是 mod 总线事件（IModBusEvent），必须挂 container.getEventBus()。
        // LOWEST = 让其他模组先挂；轮到本模组时能看见他们已写进蛋糕的 FOOD 组件。
        modBus.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
                net.neoforged.neoforge.event.ModifyDefaultComponentsEvent.class,
                com.maidsmart.task.MaidCakeEatHandler::onModifyDefaultComponents);
        // 早期内部六百〇二：粉火"一定会灭"的兜底层（登记表到期抹除 + 区块加载清理）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(com.maidsmart.combat.PinkFireSweep.class);
        // R1815：龙卷之护佑命中后的 5 秒禁疗 / 正面效果拦截
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                com.maidsmart.combat.TornadoSuppression.class);
        // 早期内部五百九十七：粉色火焰方块（maid_smart:pink_fire）——爆炸火焰改粉色的载体
        com.maidsmart.combat.PinkFireBlock.register(modBus);
        // 早期内部八百零五：「大运」BGM 声音事件注册（MOD 总线）。
        // 网络层由 @EventBusSubscriber 自注册（见 DaYunMusicNetworking），这里不用手动挂。
        com.maidsmart.accessory.DaYunSounds.register(modBus);
        // 枪弹天使第 4 段起的专属 BGM 声音事件
        com.maidsmart.angel.AngelSounds.register(modBus);
        // 早期内部：排班表调度器（按游戏内时间自动切工作模式/任务；网络层经 @EventBusSubscriber 自注册）
        com.maidsmart.schedule.ScheduleManager.register();
        // 早期内部二百七十七：女仆药剂手册网络层 + 右键女仆交互
        // 早期内部二百八十五：情绪价值交互（G 摸摸头 / H 抱抱，键位+服务端验证）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.brew.BrewManualInteractHandler());
        // 早期内部：指标石右键女仆 = 绑定/解绑（网络层经 @EventBusSubscriber 自注册）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.build.IndexStoneInteractHandler());
        // R1400：激流自主起手每拍驱动——目标在高空时大脑不会选中近战行为，事件这里兜住
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.combat.MaidTridentSpinTickHandler());
        // R1408：吟唱（施法前摇）期间保持空袭高度——法术把视线钉在目标上时不再缓慢下沉
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.combat.MaidSpellFlightHold());
        // 早期内部 巡逻航图：物品判定工具 + 下线清标记态。**不再**拦右键女仆——绑定/解绑都搬到
        // 航图的轨道管理页里点（玩家定的设计："跟建造模式的女仆管理同款"）。
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.patrol.PatrolChartKit());
        // R1171：手持航图右击自己的女仆 → 飞行指令面板（覆盖原交互，照酿造手册）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.patrol.PatrolMaidInteractHandler());
        // 早期内部：指标石中断清理（女仆被收回/死亡 → 结束临时搭建）
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.build.IndexStoneInterruptHandler());
        // 【R1109】叫醒睡着的女仆（本模组物品右击）+ 魂符收回清冷却
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.task.MaidWakeHandler());
        // 早期内部一千〇六：空手潜行右键女仆搭的方块 = 立刻强制回收成掉落物
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(
                new com.maidsmart.task.PlacedMarkInteractHandler());
        // 早期内部二百三十五：两个自监听 ServerTick 的模块在此注册（@Mod 构造器
        // 保证每次加载恰好一次——女仆框架 扩展实例化时机不可靠，曾导致驱动永不生效）
        com.maidsmart.task.MaidPlanting.ensureRegistered();
        com.maidsmart.tool.MaidHeldLight.ensureRegistered();
        // 早期内部：全模组配置（COMMON——客户端/服务端都可读，配置面板可热更新）
        container.registerConfig(ModConfig.Type.COMMON, com.maidsmart.config.MaidSmartConfig.SPEC);
        container.registerConfig(ModConfig.Type.COMMON, com.maidsmart.config.MaidSmartConfig.INTERNAL_SPEC, "promaid-internal.toml");
        // R1528：客户端专属配置（粒子百分比面板；专用服务器不加载）
        container.registerConfig(ModConfig.Type.CLIENT, com.maidsmart.config.MaidSmartConfig.CLIENT_SPEC, "promaid-client.toml");
        // 早期内部七十二：穿透预算语义修正后默认 22→6——旧档配置文件里存的
        // 还是旧默认 22，加载时自动迁到 6（玩家手动改过的值 ≠22 不动）
        modBus.addListener(ModConfigEvent.Loading.class, (e) -> onConfigLoad(e));
        modBus.addListener(ModConfigEvent.Reloading.class, (e) -> onConfigLoad(e));
        // 早期内部：MC 主菜单→模组→promaid→Config 打开自定义配置面板（仅客户端）。
        // 早期内部【专用服务器崩溃修复】：带 Screen 签名的 lambda 一律放客户端专类
        // （com.maidsmart.client.PromaidClientSetup）——主类内联会让合成方法描述符
        // 带客户端类型，服务端 FML 反射主类时被 RuntimeDistCleaner 拦截
        //（反馈服崩报告：Attempted to load class net.minecraft.client.gui.screens.Screen
        //  for invalid dist DEDICATED_SERVER）。服务端不执行本分支 → 客户端类不加载。
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) {
            com.maidsmart.client.PromaidClientSetup.registerConfigScreen(container);
            // R1702：对话输出语言默认跟随玩家客户端语言（每 2 秒同步一次）
            com.maidsmart.client.PromaidClientSetup.registerLanguageReporter();
            // 早期内部四百二十：内置日语语音包客户端钩子（播放压制 + tick 兜底）
            com.maidsmart.client.PromaidClientSetup.registerVoiceHooks();
            // 早期内部：指标石预览渲染器（绿框跟随指针 / 红框锁定 / 橙色幽灵格 + 长射线锁定）
            com.maidsmart.client.PromaidClientSetup.registerIndexStoneHooks();
            // 早期内部九百一十四：中键工位标记（旧 registerWorkPosMarker）已删除——功能下线
            // 早期内部：鼠标中键（标记态下）巡逻打点 + 轨道/标记预览渲染（客户端专属）
            com.maidsmart.client.PromaidClientSetup.registerPatrolHooks();
            // 【早期内部七百二十四】右击载具后把被 载具外模 转掉的视角复述回来（客户端 tick 复述）
            com.maidsmart.client.PromaidClientSetup.registerRideViewClamp();
            // 【早期内部七百二十七·点4】退出世界清掉"悬空鞍位（龙）"的客户端镜像表
            com.maidsmart.client.PromaidClientSetup.registerSeatSyncClear();
            // 早期内部八百零五：「大运」BGM 客户端（每刻推进 + 退出世界清表）
            com.maidsmart.client.PromaidClientSetup.registerDaYunMusicHooks();
            // 枪弹天使第 4 段起的专属 BGM（客户端淡出世界音乐 + 淡入循环曲）
            com.maidsmart.client.PromaidClientSetup.registerAngelBgmHooks();
            // R1483：风暴粒子帧表注册（gust_0..11）
            com.maidsmart.client.PromaidClientSetup.registerAngelParticles(modBus);
            // 多人下「配置以服务端为准」：退出世界时还原客户端自己那份配置（客户端专属）
            com.maidsmart.client.PromaidClientSetup.registerConfigSyncClient();
            // 早期内部一千〇二：粉火登记进 cutout 渲染层（修「粉色火焰渲染成黑色方块」——
            // 渲染层按方块实例查表，继承 FireBlock 不继承表项，详见 PromaidClientSetup）
            com.maidsmart.client.PromaidClientSetup.registerPinkFireRenderType(modBus);
            // R2043：内置弓的三档拉弓物品模型属性（pull / pulling）
            com.maidsmart.client.PromaidClientSetup.registerAngelWeaponItemProperties(modBus);
        }
    }

    /** 早期内部七十二：穿透预算旧默认迁移（22 → 6；手动改过的值不动） */
    /** 早期内部：把默认值迁移集中到静态入口——配置事件与服务端启动都可调用。
     *  实测教训：NeoForge 侧仅靠 ModConfigEvent 没能生效，故启动时兜底再跑一次
     *（迁移是幂等的：只在"值==旧默认"时才改，跑多次无副作用）。 */
    /** 早期内部五百六十一：**返回值 = 这次是否真的改过值**（改过才需要落盘一次），
     *  并且本方法只允许在【配置事件之外】调用（服务端启动时）。原因见 {@link #onConfigLoad}。 */
    public static boolean runConfigMigration() {
        boolean changed = false;
        try {
            // R1125：挖矿/伐木自动收集默认关闭 → 开启（玩家定调）。老 toml 里还写着 false 的
            // 按旧默认迁一次；一次性标记保证之后玩家自己关掉不会再被打开。
            if (!com.maidsmart.config.MaidSmartConfig.AUTO_COLLECT_ON_MIGRATED.get()) {
                com.maidsmart.config.MaidSmartConfig.AUTO_COLLECT_ON_MIGRATED.set(true);
                changed = true;
                boolean mineOn = com.maidsmart.config.MaidSmartConfig.MINE_AUTO_COLLECT.get();
                boolean woodOn = com.maidsmart.config.MaidSmartConfig.WOOD_AUTO_COLLECT.get();
                if (!mineOn) {
                    com.maidsmart.config.MaidSmartConfig.MINE_AUTO_COLLECT.set(true);
                }
                if (!woodOn) {
                    com.maidsmart.config.MaidSmartConfig.WOOD_AUTO_COLLECT.set(true);
                }
                com.maidsmart.tool.PromaidLog.log("配置迁移",
                        "自动收集默认开启：挖矿 " + mineOn + " → true，伐木 " + woodOn + " → true");
            }
            // 【早期内部六百八十一】这里原来有一条「22 → 6」的**强制**迁移：声明的默认值那时是
            // 22、迁移一启动就把它改成 6，于是"声明 22"永远看不到。默认值已表态为 22，
            // 这条迁移也跟着撤掉——留着它等于玩家永远拿不到默认值。
            if (com.maidsmart.config.MaidSmartConfig.BRIDGE_STEP_COOLDOWN.get() == 2
                    || com.maidsmart.config.MaidSmartConfig.BRIDGE_STEP_COOLDOWN.get() == 8) {
                com.maidsmart.config.MaidSmartConfig.BRIDGE_STEP_COOLDOWN.set(5);
                changed = true;
            }
            if (com.maidsmart.config.MaidSmartConfig.BRIDGE_PLACED_LIFETIME.get() == 10) {
                com.maidsmart.config.MaidSmartConfig.BRIDGE_PLACED_LIFETIME.set(2);
                changed = true;
            }
            // 【早期内部六百八十一】同上：原来这里**无条件**把可用性检测关成 false，与声明默认
            // 值 true 打架。撤掉，让声明值说了算。
            // 早期内部：落地水触发高度默认 6 → 4 格（旧档存的旧默认自动迁移；手改过的不动）
            // 早期内部五百八十九：投掷 TNT 间隔默认 120 → 40（）
            // 只迁移"还是旧默认值"的配置，玩家自己调过的值不动
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_BOMBING_TNT_INTERVAL.get() == 120) {
                com.maidsmart.config.MaidSmartConfig.COMBAT_BOMBING_TNT_INTERVAL.set(40);
                changed = true;
            }
            // 早期内部五百九十：投掷间隔默认 40 → 200（TNT 改挂攻击链路的末段，
            // 这条间隔从此只是"两次投放之间的下限"= 10 秒；上面那次 120→40 的老配置
            // 会紧接着被这一次接到 200，玩家自己调过的值一律不动）
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_BOMBING_TNT_INTERVAL.get() == 40) {
                com.maidsmart.config.MaidSmartConfig.COMBAT_BOMBING_TNT_INTERVAL.set(200);
                changed = true;
            }
            if (com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_FALL_DISTANCE.get() == 6.0) {
                com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_FALL_DISTANCE.set(4.0);
                changed = true;
            }
            // 早期内部五百五十七：建造默认速度 x1.5 → x1、极速模式 开 → 关。
            // 【用一次性标记来判定，而不是"值 == 旧默认"】——实测玩家 toml 里的实际组合是
            // `speedTier = "x1" + turbo = true`（档位早就是 x1、只有极速还开着），
            // 只凭值分不出"旧默认留下的 true"和"玩家自己打开的 true"。
            // 标记跑过一次就不再碰这两个值：玩家之后想开极速，随时打开都能留着。
            if (!com.maidsmart.config.MaidSmartConfig.BUILD_SPEED_MIGRATED.get()) {
                com.maidsmart.config.MaidSmartConfig.BUILD_SPEED_MIGRATED.set(true);
                changed = true;
                if (com.maidsmart.config.MaidSmartConfig.BUILD_TURBO.get()) {
                    com.maidsmart.config.MaidSmartConfig.BUILD_TURBO.set(false);
                }
                if ("x1.5".equals(com.maidsmart.config.MaidSmartConfig.BUILD_SPEED_TIER.get())) {
                    com.maidsmart.config.MaidSmartConfig.BUILD_SPEED_TIER.set("x1");
                }
            }
            // 早期内部五百六十二：排班活动半径默认 32 → 12（回归 女仆框架 home 工作区域
            // 原版量级）。同款一次性标记——玩家手动设的 32（真想要大圈）不会被误迁。
            if (!com.maidsmart.config.MaidSmartConfig.SCHEDULE_RANGE_MIGRATED.get()) {
                com.maidsmart.config.MaidSmartConfig.SCHEDULE_RANGE_MIGRATED.set(true);
                changed = true;
                if (com.maidsmart.config.MaidSmartConfig.SCHEDULE_ACTIVITY_RANGE.get() == 32) {
                    com.maidsmart.config.MaidSmartConfig.SCHEDULE_ACTIVITY_RANGE.set(12);
                }
            }
            // 早期内部六百二十：散步速度倍率默认 0.7 → 0.4。
            // 【为什么必须迁】反馈是"空闲散步速度快得跟快步跑一样"——实测 0.7 档 ≈8 格/秒，
            // 比玩家跑步（5.61）还快，正是玩家看到的那个数。只改 defineInRange 的默认值
            // **对老档毫无作用**（老 toml 里已经写着 0.7，NeoForge 不会再取默认值），
            // 所以这里照 五百六十二 的办法用一次性标记迁一次：只有还停在旧默认 0.7 的会动，
            // 标记落盘之后玩家想写回 0.7（或任何值）都随便。
            if (!com.maidsmart.config.MaidSmartConfig.STROLL_SPEED_MIGRATED.get()) {
                // 先读再写：读失败（配置还没挂上）就别动标记，下次启动还能再迁
                double before = -1.0;
                try {
                    before = com.maidsmart.config.MaidSmartConfig.MISC_STROLL_SPEED.get();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                com.maidsmart.config.MaidSmartConfig.STROLL_SPEED_MIGRATED.set(true);
                changed = true;
                if (before == 0.7) {
                    com.maidsmart.config.MaidSmartConfig.MISC_STROLL_SPEED.set(0.4);
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "散步速度倍率迁移：0.7 → 0.4（旧档里留下的老默认值）");
                } else {
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "散步速度倍率不需要迁移（现值 " + before + "）");
                }
            }
            // 早期内部六百八十一：把 679 误当作默认值的 12 项搬回真默认（一次性）。
            // 【为什么要有这条】679 把"玩家 1.21.1 实例当前值"写成了默认值，本批已撤回；
            // 但老 toml 里的值不会自己变。只搬还停在旧值上的键——谁自己调过就别动谁。
            if (!com.maidsmart.config.MaidSmartConfig.DEFAULT_REPAIR_MIGRATED.get()) {
                com.maidsmart.config.MaidSmartConfig.DEFAULT_REPAIR_MIGRATED.set(true);
                changed = true;
                int repaired = 0;
                if (com.maidsmart.config.MaidSmartConfig.MINE_BREAK_BUDGET.get() == 6) {
                    com.maidsmart.config.MaidSmartConfig.MINE_BREAK_BUDGET.set(22);
                    repaired++;
                }
                if (com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get() == 1) {
                    com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.set(60);
                    repaired++;
                }
                if (com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_DELAY_SECONDS.get() == 10) {
                    com.maidsmart.config.MaidSmartConfig.AUTO_RESURRECT_DELAY_SECONDS.set(60);
                    repaired++;
                }
                if (com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_LANDING_SCAN.get() == 3) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_WATER_LANDING_SCAN.set(2);
                    repaired++;
                }
                if (com.maidsmart.config.MaidSmartConfig.AID_THIRST_THRESHOLD != null
                        && com.maidsmart.config.MaidSmartConfig.AID_THIRST_THRESHOLD.get() == 20) {
                    com.maidsmart.config.MaidSmartConfig.AID_THIRST_THRESHOLD.set(15);
                    repaired++;
                }
                if (com.maidsmart.config.MaidSmartConfig.PLAYER_DAMAGE_MODE.get() == 2) {
                    com.maidsmart.config.MaidSmartConfig.PLAYER_DAMAGE_MODE.set(4);
                    repaired++;
                }
                if (com.maidsmart.config.MaidSmartConfig.COMBAT_WORK_RANGE.get() == 32) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_WORK_RANGE.set(15);
                    repaired++;
                }
                if (!com.maidsmart.config.MaidSmartConfig.MISC_SCHEDULE_AVAILABILITY_CHECK.get()) {
                    com.maidsmart.config.MaidSmartConfig.MISC_SCHEDULE_AVAILABILITY_CHECK.set(true);
                    repaired++;
                }
                if (com.maidsmart.config.MaidSmartConfig.FLIGHT_FOLLOW_ENABLED.get()) {
                    com.maidsmart.config.MaidSmartConfig.FLIGHT_FOLLOW_ENABLED.set(false);
                    repaired++;
                }
                if (!com.maidsmart.config.MaidSmartConfig.FLIGHT_FOLLOW_CONSUME.get()) {
                    com.maidsmart.config.MaidSmartConfig.FLIGHT_FOLLOW_CONSUME.set(true);
                    repaired++;
                }
                com.maidsmart.tool.PromaidLog.log("配置迁移",
                        "默认值修复：把误当默认的 12 项搬回真默认，本次改了 " + repaired + " 项");
            }
            // 早期内部六百八十二：扫帚接敌爬升高度默认 10 → 15（一次性标记）。
            // 【为什么必须迁】只改 defineInRange 的默认值对老档毫无作用（老 toml 里已经写着 10）；
            // 用一次性标记钉死只迁一次——还停在旧默认 10 的会动，玩家自己调过的其它值一律不碰。
            if (!com.maidsmart.config.MaidSmartConfig.BROOM_CLIMB_MIGRATED.get()) {
                // 先读再写：读失败（配置还没挂上）就别动标记，下次启动还能再迁
                double broomClimbBefore = -1.0;
                try {
                    broomClimbBefore = com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_CLIMB.get();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                com.maidsmart.config.MaidSmartConfig.BROOM_CLIMB_MIGRATED.set(true);
                changed = true;
                if (broomClimbBefore == 10.0) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_CLIMB.set(15.0);
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "扫帚接敌爬升高度迁移：10 → 15（旧档里留下的老默认值）");
                } else {
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "扫帚接敌爬升高度不需要迁移（现值 " + broomClimbBefore + "）");
                }
            }
            // 早期内部六百八十六：同一项**第二次**改默认（15 → 12，一次性标记）。
            // 【为什么必须换标记】上面那个 BROOM_CLIMB_MIGRATED 在老档里已经是 true，复用它
            // 就等于"迁过了"——判据与 682 同款：只搬还停在旧默认 15 的那些，别的值一律不碰。
            if (!com.maidsmart.config.MaidSmartConfig.BROOM_CLIMB_12_MIGRATED.get()) {
                double broomClimb12Before = -1.0;
                try {
                    broomClimb12Before = com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_CLIMB.get();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                com.maidsmart.config.MaidSmartConfig.BROOM_CLIMB_12_MIGRATED.set(true);
                changed = true;
                if (broomClimb12Before == 15.0) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_CLIMB.set(12.0);
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "扫帚接敌爬升高度迁移：15 → 12（旧档里留下的上一版默认值）");
                } else {
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "扫帚接敌爬升高度不需要第二次迁移（现值 " + broomClimb12Before + "）");
                }
            }
            // TD-08（早期内部八百八十二）：巡逻总开关原先与扫帚总开关**撞同一个 TOML 路径 broom.enable**
            //（后定义者覆盖前者，两个控件实为同一个值）→ 已拆到 broom.patrolEnable。老档把撞键里
            // 那个值原样搬到巡逻那一侧（两边与从前一致）；一次性标记钉死只迁一次。
            if (!com.maidsmart.config.MaidSmartConfig.PATROL_ENABLE_MIGRATED.get()) {
                boolean readOk = false;
                boolean patrolBefore = true;
                try {
                    patrolBefore = com.maidsmart.config.MaidSmartConfig.COMBAT_BROOM_ENABLE.get();
                    readOk = true;
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                if (readOk) { // 读不到（配置还没挂上）就不动标记，下次启动还能再迁
                    com.maidsmart.config.MaidSmartConfig.COMBAT_PATROL_ENABLE.set(patrolBefore);
                    com.maidsmart.config.MaidSmartConfig.PATROL_ENABLE_MIGRATED.set(true);
                    changed = true;
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "巡逻总开关拆键：broom.enable → broom.patrolEnable（沿用原值 " + patrolBefore + "）");
                }
            }
            // 【早期内部七百二十七·点1】骑飞行载具的 airAlt **语义**变了：726 是「爬到敌人**上方**
            // 多少格」（默认 15），727 起是「**离地**多少格」（默认 3）。老档 toml 里存着 15，
            // 不迁的话她会离地 15 格悬停（玩家要的是 3）。判据与扫帚那两次同款：只搬**还停在
            // 旧默认 15** 的档，玩家自己调过的别的值一律不碰（用独立标记钉死只迁一次）。
            if (!com.maidsmart.config.MaidSmartConfig.AIR_ALT_MIGRATED.get()) {
                double airAltBefore = -1.0;
                try {
                    airAltBefore = com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_AIR_ALT.get();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                com.maidsmart.config.MaidSmartConfig.AIR_ALT_MIGRATED.set(true);
                changed = true;
                if (airAltBefore == 15.0) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_AIR_ALT.set(3.0);
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "骑飞行载具悬停高度迁移：15 → 3（语义由「离敌」改为「离地」，旧档里留下的老默认值）");
                } else {
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "骑飞行载具悬停高度不需要迁移（现值 " + airAltBefore + "）");
                }
            }
            // 【早期内部七百二十八】盘旋半径默认 6 → 4。727 那份 jar 已经部署过，玩家档里可能落下
            // 727 的默认 6——不迁的话"缩小绕圈半径"对老档不生效。判据同款：只搬**还停在 6** 的档。
            if (!com.maidsmart.config.MaidSmartConfig.ORBIT_RADIUS_MIGRATED.get()) {
                double orbitBefore = -1.0;
                try {
                    orbitBefore = com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_ORBIT_RADIUS.get();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                com.maidsmart.config.MaidSmartConfig.ORBIT_RADIUS_MIGRATED.set(true);
                changed = true;
                if (orbitBefore == 6.0) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_ORBIT_RADIUS.set(4.0);
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "骑飞行载具盘旋半径迁移：6 → 4（旧档里留下的上一版默认值，玩家要求缩小绕圈）");
                } else {
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "骑飞行载具盘旋半径不需要迁移（现值 " + orbitBefore + "）");
                }
            }
            // 【早期内部九百八十九】TNT 追踪时长默认 10 → 20（0.5 秒 → 1 秒）。反馈："0.5 秒追踪敌人
            // 时间是不够的，大概要 1 秒。"老档 toml 里落着 10（早期内部五百九十一 的默认）——不迁的话
            // 这份修复对老档不生效。判据同款：只搬**还停在 10** 的档，玩家自己调过的一律不碰。
            if (!com.maidsmart.config.MaidSmartConfig.TNT_TRACK_20_MIGRATED.get()) {
                int trackBefore = -1;
                try {
                    trackBefore = com.maidsmart.config.MaidSmartConfig.COMBAT_BOMBING_TNT_TRACK_TICKS.get();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                com.maidsmart.config.MaidSmartConfig.TNT_TRACK_20_MIGRATED.set(true);
                changed = true;
                if (trackBefore == 10) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_BOMBING_TNT_TRACK_TICKS.set(20);
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "TNT 追踪时长迁移：10 → 20（0.5 秒 → 1 秒，旧档里留下的上一版默认值）");
                } else {
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "TNT 追踪时长不需要迁移（现值 " + trackBefore + "）");
                }
            }
            // 【早期内部九百九十八】滑翔类载具盘旋加高默认 30 → 60（本版把默认值调高，与面板项一起
            // 明确"默认 60 格"）。老档 toml 里落着 30（上一版默认）——不迁的话对老档不生效。
            // 判据同款：只搬**还停在 30** 的档，自己调过的一律不碰。
            if (!com.maidsmart.config.MaidSmartConfig.FIXEDWING_ALT_60_MIGRATED.get()) {
                double altBefore = -1.0;
                try {
                    altBefore = com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_FIXEDWING_ALT_BONUS.get();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
                }
                com.maidsmart.config.MaidSmartConfig.FIXEDWING_ALT_60_MIGRATED.set(true);
                changed = true;
                if (altBefore == 30.0) {
                    com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_FIXEDWING_ALT_BONUS.set(60.0);
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "滑翔类盘旋加高迁移：30 → 60（旧档里留下的上一版默认值）");
                } else {
                    com.maidsmart.tool.PromaidLog.log("配置迁移",
                            "滑翔类盘旋加高不需要迁移（现值 " + altBefore + "）");
                }
            }
            // R1049：记忆长度默认值整体上调（64→128、3→5、200→600、600→1200）。
            // 老 toml 里写着旧默认，只改声明对老档无效；一次性标记钉死，只搬还停在旧默认的键。
            if (!com.maidsmart.config.MaidSmartConfig.MEMORY_LENGTH_MIGRATED.get()) {
                com.maidsmart.config.MaidSmartConfig.MEMORY_LENGTH_MIGRATED.set(true);
                changed = true;
                int moved = 0;
                if (com.maidsmart.config.MaidSmartConfig.MEMORY_MAX_ENTRIES.get() == 64) {
                    com.maidsmart.config.MaidSmartConfig.MEMORY_MAX_ENTRIES.set(128);
                    moved++;
                }
                if (com.maidsmart.config.MaidSmartConfig.MEMORY_PROMPT_TOP_N.get() == 3) {
                    com.maidsmart.config.MaidSmartConfig.MEMORY_PROMPT_TOP_N.set(5);
                    moved++;
                }
                if (com.maidsmart.config.MaidSmartConfig.MEMORY_MAX_MESSAGE_CHARS.get() == 200) {
                    com.maidsmart.config.MaidSmartConfig.MEMORY_MAX_MESSAGE_CHARS.set(600);
                    moved++;
                }
                if (com.maidsmart.config.MaidSmartConfig.MEMORY_PROJECTION_CHARS.get() == 600) {
                    com.maidsmart.config.MaidSmartConfig.MEMORY_PROJECTION_CHARS.set(1200);
                    moved++;
                }
                com.maidsmart.tool.PromaidLog.log("配置迁移",
                        "记忆长度默认值上调：本次迁移 " + moved + " 项（段落上限/注入条数/单条字符/投影字符）");
            }
            changed |= migrateAiEnableOff();
            changed |= migrateWhiteHeartTuning();
            changed |= migrateDuelPhase4();
            changed |= migrateDuelAbsorbHalved();
            changed |= migrateDangerCampfire();
            changed |= migrateCookCampfire();
            changed |= migrateOreTable();
            changed |= migrateTagLines();
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
        }
        return changed;
    }
    /**
     * 【事故】1.2.0 起这里在收到配置事件后显式 `save()`（为了让上面的迁移落盘）。但 NeoForge
     * 用文件监听器盯着 config/*.toml：**写盘 → 监听器触发 → 再发一次
     * {@code ModConfigEvent.Reloading} → 我们的处理器再 save() → …** 无限写盘风暴。
     * 并留下截断的 `promaid-common.new.tmp.toml`。
     * 玩家侧表现完全对得上反馈：
     * - 点「保存并返回」= 一次写盘 → 风暴起来 → 客户端卡死/崩（"一保存就崩"）； - 下次进游戏时 NeoForge 发现旧键要修正（"Configuration file ... is not correct. Correcting"）本身也要写盘 → 同样踩进风暴 → **卡在 mod 加载界面**。 【现在】事件里只记录 ModConfig 引用，一个字节都不写；迁移改由服务端启动时跑一次 （{@code ProMaidExtension.onServerStarted} → {@link #runConfigMigration()}）， 只有真的改过值才调用 {@link #persistConfigQuietly()} 落盘一次——那次在配置回调之外， 监听器触发的 Reloading 进来也只是记个引用，风暴断掉。
     */
    private void onConfigLoad(net.neoforged.fml.event.config.ModConfigEvent event) {
        inConfigEvent = true; // 本方法体内禁止任何落盘（见方法注释）
        try {
            if (event.getConfig().getSpec() != com.maidsmart.config.MaidSmartConfig.SPEC) {
                return;
            }
            COMMON_CONFIG = event.getConfig();
            // R1849：注册旧版世界规则 promaidAltar（默认值取 misc.angelAltar）。
            com.maidsmart.angel.AngelAltar.registerGameRule();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
        } finally {
            inConfigEvent = false;
        }
    }

    /** 配置事件处理中标志：这期间任何落盘请求一律拒绝（见 {@link #onConfigLoad}） */
    private static boolean inConfigEvent = false;

    /**
     * 迁移/默认值改动后落盘一次。**只能在配置事件之外调用**（配置事件期间会被直接拒绝，
     * 防"写盘→监听器→再写"自触发风暴）。
     */
    public static void persistConfigQuietly() {
        if (inConfigEvent) {
            return;
        }
        // R1125：一次性迁移标记在 INTERNAL_SPEC 里——它必须跟着落盘，否则下次启动标记又变回
        // false，"玩家手动关掉自动收集"会被再次迁移打开。
        try {
            com.maidsmart.config.MaidSmartConfig.INTERNAL_SPEC.save();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
        }
        try {
            if (COMMON_CONFIG != null && COMMON_CONFIG.getLoadedConfig() != null) {
                COMMON_CONFIG.getLoadedConfig().save();
                return;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
        }
        try {
            com.maidsmart.config.MaidSmartConfig.SPEC.save();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
        }
    }

    /**
     * 进入默认矿表，且更早的默认是【空列表】；而配置文件是唯一事实源（加载时清空
     * 内置表全以文件为准）→ 老玩家存档里的矿表没有铜，女仆永远不选铜矿、甚至把它
     * 当硬挡路报点。两条迁移规则（只补缺，绝不动玩家已有条目）： ① 空表 = 从未配置过 → 播种当前默认全家桶； ② 表里有原版矿但没有铜 → 只补 copper / deepslate_copper 两项。
     */
    /**
     * <p>【为什么必须迁】营火每 tick 直接造成火焰伤害却【不会点燃】她，旧默认危险表里 没有它 → 她站在营火上只会持续掉血、不主动跑开。改 defineList 的默认值对老 toml 毫无作用（老档里已写着旧列表）。判据同 {@link #migrateOreTable()}：只【补缺】， 绝不动玩家已有条目——表里已含营火就什么都不做（玩家自己删过的也不硬塞）。
     */
    private static boolean migrateDangerCampfire() {
        if (com.maidsmart.config.MaidSmartConfig.DANGER_CAMPFIRE_MIGRATED.get()) {
            return false;
        }
        java.util.LinkedHashSet<String> blocks = new java.util.LinkedHashSet<>(
                com.maidsmart.config.MaidSmartConfig.MISC_DANGER_BLOCKS.get());
        boolean changed = false;
        if (!blocks.contains("minecraft:campfire")) {
            blocks.add("minecraft:campfire");
            changed = true;
        }
        if (!blocks.contains("minecraft:soul_campfire")) {
            blocks.add("minecraft:soul_campfire");
            changed = true;
        }
        com.maidsmart.config.MaidSmartConfig.DANGER_CAMPFIRE_MIGRATED.set(true);
        if (changed) {
            com.maidsmart.config.MaidSmartConfig.MISC_DANGER_BLOCKS.set(
                    new java.util.ArrayList<>(blocks));
            com.maidsmart.tool.PromaidLog.log("配置迁移",
                    "危险方块表补入营火/灵魂营火（营火伤害不点燃，旧表下她会站在火上白挨）");
        }
        return changed;
    }

    /**
     * R1876：AI 总开关默认开 → 关的一次性迁移。
     * <p>老 toml 里写着旧默认 true，只改声明不会影响老档；这里把旧档搬成关。
     * 标记落盘后玩家再手动打开不会被反复关（与营火烹饪默认迁移同一套口径）。
     */
    private static boolean migrateAiEnableOff() {
        if (com.maidsmart.config.MaidSmartConfig.AI_ENABLE_OFF_MIGRATED.get()) {
            return false;
        }
        com.maidsmart.config.MaidSmartConfig.AI_ENABLE_OFF_MIGRATED.set(true);
        if (com.maidsmart.config.MaidSmartConfig.AI_ENABLE.get()) {
            com.maidsmart.config.MaidSmartConfig.AI_ENABLE.set(false);
            com.maidsmart.tool.PromaidLog.log("配置迁移",
                    "AI 总开关默认改为关：本次已关闭（想用的玩家可在配置面板再打开；标记已落盘，不再反复关闭）");
        }
        return true;
    }

    /**
     * R1880：白心默认数值调整（老配置仍写着 R1877 的 16 点 / 300 tick）。
     * <p>只搬旧默认值，玩家自己改过的其它数值不动；标记落盘后不再反复覆盖。
     */
    private static boolean migrateWhiteHeartTuning() {
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_WHITE_HEART_TUNING_MIGRATED.get()) {
            return false;
        }
        com.maidsmart.config.MaidSmartConfig.ANGEL_WHITE_HEART_TUNING_MIGRATED.set(true);
        boolean changed = false;
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS_LATE.get() == 16.0D) {
            com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS_LATE.set(20.0D);
            changed = true;
        }
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_LATE_PHASE.get() == 6) {
            com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_LATE_PHASE.set(4);
            changed = true;
        }
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_INTERVAL_TICKS.get() == 300) {
            com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_INTERVAL_TICKS.set(200);
            changed = true;
        }
        if (changed) {
            com.maidsmart.tool.PromaidLog.log("配置迁移",
                    "白心默认数值调整：前 3 段 10 点、4~9 段 20 点、补给间隔 200 tick（10 秒）");
        }
        return true;
    }

    /**
     * R1883：第 4 段白心改回 10 点（5 颗）——加量起始段从 4 挪到 5。
     * <p>只搬还停在旧默认 4 的配置；玩家自己改过的其它值不动；标记落盘后不再反复覆盖。
     */
    private static boolean migrateDuelPhase4() {
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_PHASE4_MIGRATED.get()) {
            return false;
        }
        com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_PHASE4_MIGRATED.set(true);
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_LATE_PHASE.get() == 4) {
            com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_LATE_PHASE.set(5);
            com.maidsmart.tool.PromaidLog.log("配置迁移",
                    "白心调整：第 4 段改为 10 点（5 颗），加量起始段 4→5");
        }
        return true;
    }

    /**
     * R1938：默认白心减半——1~4 段 10→5 点（2.5 颗）、5~9 段 20→10 点（5 颗）。
     * <p>只搬还停在旧默认 10/20 的配置；玩家自己改过的其它值不动；标记落盘后不再反复覆盖。
     */
    private static boolean migrateDuelAbsorbHalved() {
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_HALVED_MIGRATED.get()) {
            return false;
        }
        com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_HALVED_MIGRATED.set(true);
        boolean changed = false;
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS.get() == 10.0D) {
            com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS.set(5.0D);
            changed = true;
        }
        if (com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS_LATE.get() == 20.0D) {
            com.maidsmart.config.MaidSmartConfig.ANGEL_DUEL_ABSORB_POINTS_LATE.set(10.0D);
            changed = true;
        }
        if (changed) {
            com.maidsmart.tool.PromaidLog.log("配置迁移",
                    "白心默认数值减半：1~4 段 5 点（2.5 颗）、5~9 段 10 点（5 颗）");
        }
        return true;
    }

    /**
     * R1130：营火烹饪开关「旧默认关 → 现默认开」的一次性迁移。
     * <p>声明里的默认只对新档生效；老 toml 里写着旧默认 false，她会一直只走炉子链路
     * （日志里 "营火开关=关"，明明旁边点着营火也不用）。只搬"还停在旧默认 false"的键——
     * 玩家升级后确实想关掉，面板里再关一次即可，标记落盘后不再反复打开。
     */
    private static boolean migrateCookCampfire() {
        if (com.maidsmart.config.MaidSmartConfig.COOK_CAMPFIRE_MIGRATED.get()) {
            return false;
        }
        com.maidsmart.config.MaidSmartConfig.COOK_CAMPFIRE_MIGRATED.set(true);
        if (!com.maidsmart.config.MaidSmartConfig.MISC_COOK_CAMPFIRE.get()) {
            com.maidsmart.config.MaidSmartConfig.MISC_COOK_CAMPFIRE.set(true);
            com.maidsmart.tool.PromaidLog.log("配置迁移",
                    "营火烹饪开关的旧默认是关：本次已改为开（可在面板再关掉；标记已落盘，不再反复打开）");
        }
        return true; // 标记本身也要落盘
    }

    private static boolean migrateOreTable() {
        java.util.LinkedHashSet<String> ores = new java.util.LinkedHashSet<>(
                com.maidsmart.config.MaidSmartConfig.MINE_ORE_VALUES.get());
        boolean changed = false;
        if (ores.isEmpty()) {
            ores.addAll(com.maidsmart.config.MaidSmartConfig.DEFAULT_ORE_VALUES);
            changed = true;
        } else {
            boolean hasCopper = ores.stream()
                    .anyMatch(s -> s.startsWith("minecraft:copper_ore="));
            boolean hasVanillaOre = ores.stream()
                    .anyMatch(s -> s.startsWith("minecraft:") && s.contains("_ore="));
            if (!hasCopper && hasVanillaOre) {
                ores.add("minecraft:copper_ore=300");
                ores.add("minecraft:deepslate_copper_ore=300");
                changed = true;
            }
        }
        if (changed) {
            com.maidsmart.config.MaidSmartConfig.MINE_ORE_VALUES.set(
                    new java.util.ArrayList<>(ores));
        }
        return changed;
    }

    /**
     * 【早期内部九百九十九】矿表 / 木材表补**标签行**：老 toml 里只有逐块名单，带矿物 / logs
     * 标签的模组方块一律不认识。这里把默认那两对标签行补进去（矿物 {@code #forge:ores} /
     * {@code #c:ores}，木材 {@code #minecraft:logs} / {@code #minecraft:bamboo_blocks}），
     * 一次性（标记见字段声明）；表里已有任何 {@code #} 行的档一概不动。
     */
    private static boolean migrateTagLines() {
        if (com.maidsmart.config.MaidSmartConfig.MINE_WOOD_TAGLINES_MIGRATED.get()) {
            return false;
        }
        com.maidsmart.config.MaidSmartConfig.MINE_WOOD_TAGLINES_MIGRATED.set(true);
        boolean changed = true; // 标记本身要落盘
        changed |= appendTagLines(com.maidsmart.config.MaidSmartConfig.MINE_ORE_VALUES,
                java.util.List.of("#forge:ores=300", "#c:ores=300"));
        changed |= appendTagLines(com.maidsmart.config.MaidSmartConfig.WOOD_VALUES,
                java.util.List.of("#minecraft:logs=300", "#minecraft:bamboo_blocks=300"));
        if (changed) {
            com.maidsmart.tool.PromaidLog.log("配置迁移",
                    "矿表/木材表补标签行：带矿物 / logs 标签的模组方块默认也算矿 / 算木材");
        }
        return changed;
    }

    /** 表里没有任何 `#` 标签行 → 把给定标签行追加到表尾；已有 → 不动（玩家自己写的不重排）。 */
    private static boolean appendTagLines(
            net.neoforged.neoforge.common.ModConfigSpec.ConfigValue<java.util.List<? extends String>> cv,
            java.util.List<String> lines) {
        java.util.List<String> cur = new java.util.ArrayList<>(cv.get());
        for (String e : cur) {
            if (e != null && e.trim().startsWith("#")) {
                return false;
            }
        }
        cur.addAll(lines);
        cv.set(cur);
        return true;
    }

    /**
     * R1620：《未知的书稿》独立成一项交易——只挂图书管理员 5 级（满级）列表末尾，
     * 每位村民 50% 概率出现；出现时随机一章，价格仍按章号（第 n 章 n 颗绿宝石）。
     * 不再占用 1~5 级的其它交易位。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onVillagerTrades(net.neoforged.neoforge.event.village.VillagerTradesEvent event) {
        if (event.getType() != net.minecraft.world.entity.npc.VillagerProfession.LIBRARIAN) {
            return;
        }
        java.util.List<net.minecraft.world.entity.npc.VillagerTrades.ItemListing> list =
                event.getTrades().get(5);
        if (list == null) {
            return;
        }
        list.add((mob, random) -> {
            // 50%：这一位图书管理员没有这一项（留在列表最下方，不影响上层交易）
            if (random.nextFloat() >= 0.5F) {
                return null;
            }
            int chapter = 1 + random.nextInt(NAMELESS_CHAPTER_COUNT);
            return new net.minecraft.world.item.trading.MerchantOffer(
                    new net.minecraft.world.item.trading.ItemCost(net.minecraft.world.item.Items.EMERALD, chapter),
                    namelessChapterStack(chapter), 8, 2, 0.05F);
        });
    }

    /** R1528：装订一章——书名取原文首行，正文按书页分页（1.21.1 数据组件成书）。 */
    public static net.minecraft.world.item.ItemStack namelessChapterStack(int n) {
        String text = chapterResource(n);
        java.util.List<net.minecraft.server.network.Filterable<net.minecraft.network.chat.Component>> pages =
                new java.util.ArrayList<>();
        for (String page : chapterPages(text)) {
            pages.add(net.minecraft.server.network.Filterable.passThrough(
                    net.minecraft.network.chat.Component.literal(page)));
        }
        // R1630：散册改由本模组物品承载（纸的贴图）——阅读走原版 openItemGui 链路，
        // 只按手牌打开书页、与物品 id 无关（javap 实证 WrittenBookItem.use）。
        net.minecraft.world.item.ItemStack stack =
                new net.minecraft.world.item.ItemStack(NAMELESS_CHAPTER.get());
        stack.set(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT,
                new net.minecraft.world.item.component.WrittenBookContent(
                        net.minecraft.server.network.Filterable.passThrough("未知的书稿·" + chapterHead(text)),
                        "不详", 0, pages, true));
        return stack;
    }

    /** R1562：第 n 章的书名（与 namelessChapterStack 同一拼法）。 */
    public static String chapterTitle(int n) {
        return "未知的书稿·" + chapterHead(chapterResource(n));
    }

    /** R1562：书名 → 章节号（懒加载；title 在 jar 资源里是稳定的）。 */
    public static java.util.Map<String, Integer> chapterIdByTitle() {
        if (CHAPTER_ID_BY_TITLE.isEmpty()) {
            for (int n = 1; n <= NAMELESS_CHAPTER_COUNT; n++) {
                CHAPTER_ID_BY_TITLE.put(chapterTitle(n), n);
                // R1563b：改名前的旧书《无名之章·X》也认——存量书照样计入身怀百技
                CHAPTER_ID_BY_TITLE.put("无名之章·" + chapterHead(chapterResource(n)), n);
            }
        }
        return CHAPTER_ID_BY_TITLE;
    }

    /** R1562：一本书里收录的章节号（单章按书名认；合集读 CUSTOM_DATA 的 maid_chapters 表）。 */
    public static java.util.Set<Integer> chapterIdsInStack(net.minecraft.world.item.ItemStack stack) {
        java.util.Set<Integer> ids = new java.util.TreeSet<>();
        if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.WrittenBookItem)) {
            return ids;
        }
        var content = stack.get(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT);
        if (content != null) {
            Integer byTitle = chapterIdByTitle().get(content.title().raw());
            if (byTitle != null) {
                ids.add(byTitle);
            }
        }
        var custom = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (custom != null) {
            for (int id : custom.copyTag().getIntArray("maid_chapters")) {
                if (id >= 1 && id <= NAMELESS_CHAPTER_COUNT) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    /** R1562：把若干章装订成一册《合集》；页序按卷号排，章节表写进 CUSTOM_DATA 便于再次合并与成就记账。
     *  R1629：每章先给一张扉页（章号 + 原文首行），正文去掉重复的标题行；目录一行一章、不用省略号填充。 */
    public static net.minecraft.world.item.ItemStack namelessVolumeStack(java.util.Collection<Integer> ids) {
        java.util.TreeSet<Integer> sorted = new java.util.TreeSet<>(ids);
        int[] chapters = sorted.stream().mapToInt(Integer::intValue).toArray();
        // R1629：两遍装订——先按「扉页 1 页 + 正文页」排（目录恒占第 1 页），再回填目录的真实页码
        java.util.List<String> texts = new java.util.ArrayList<>();
        java.util.List<String> dividers = new java.util.ArrayList<>();
        java.util.List<java.util.List<String>> bodyPages = new java.util.ArrayList<>();
        java.util.List<Integer> startPages = new java.util.ArrayList<>();
        int cursor = 2;
        for (int n : chapters) {
            String text = chapterResource(n);
            texts.add(text);
            String[] parts = text.split("\n", 2);
            dividers.add("\n\n【第" + n + "章】\n\n" + parts[0].trim());
            java.util.List<String> body = chapterPages(parts.length > 1 ? parts[1] : "");
            bodyPages.add(body);
            startPages.add(cursor);
            cursor += 1 + body.size();
        }
        java.util.List<String> toc = new java.util.ArrayList<>();
        for (int i = 0; i < chapters.length; i++) {
            toc.add(volumeTocLine(chapters[i], chapterHead(texts.get(i)), startPages.get(i)));
        }
        java.util.List<String> plainPages = new java.util.ArrayList<>();
        plainPages.add(String.join("\n", toc));
        for (int i = 0; i < chapters.length; i++) {
            plainPages.add(dividers.get(i));
            plainPages.addAll(bodyPages.get(i));
        }
        java.util.List<net.minecraft.server.network.Filterable<net.minecraft.network.chat.Component>> pages =
                new java.util.ArrayList<>();
        for (String plain : plainPages) {
            pages.add(net.minecraft.server.network.Filterable.passThrough(
                    net.minecraft.network.chat.Component.literal(plain)));
        }
        // R1630：合订本改用本模组物品（独立书册贴图）
        net.minecraft.world.item.ItemStack stack =
                new net.minecraft.world.item.ItemStack(NAMELESS_VOLUME.get());
        stack.set(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT,
                new net.minecraft.world.item.component.WrittenBookContent(
                        net.minecraft.server.network.Filterable.passThrough(
                                "未知的书稿·" + NAMELESS_VOLUME_HEAD),
                        "不详", 0, pages, true));
        net.minecraft.nbt.CompoundTag custom = new net.minecraft.nbt.CompoundTag();
        custom.putIntArray("maid_chapters", chapters);
        stack.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.of(custom));
        return stack;
    }

    /** R1629：合集目录行——head 压缩空白并按显示宽度截断；一行一章，页码用「（第 n 页）」。 */
    private static String volumeTocLine(int n, String head, int page) {
        head = head.replaceAll("\\s+", " ").trim();
        int w = 0;
        StringBuilder cut = new StringBuilder();
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            int cw = c > 0x2E80 ? 2 : 1;
            if (w + cw > 5) {
                break;
            }
            cut.append(c);
            w += cw;
        }
        if (cut.length() < head.length()) {
            cut.append('…');
        }
        return "第" + n + "章　" + cut + "（第" + page + "页）";
    }

    /** R1562：把若干《未知的书稿》在合成台上并成一册《合集》；只收新章节，防两本合集互相吞页。 */
    public static class VolumeMergeRecipe implements net.minecraft.world.item.crafting.CraftingRecipe {
        private final net.minecraft.world.item.crafting.CraftingBookCategory category;

        public VolumeMergeRecipe(net.minecraft.world.item.crafting.CraftingBookCategory category) {
            this.category = category;
        }

        @Override
        public boolean matches(net.minecraft.world.item.crafting.CraftingInput inv,
                               net.minecraft.world.level.Level level) {
            int stacks = 0;
            int maxSingle = 0;
            int total = 0;
            java.util.Set<Integer> all = new java.util.TreeSet<>();
            for (int i = 0; i < inv.size(); i++) {
                net.minecraft.world.item.ItemStack s = inv.getItem(i);
                if (s.isEmpty()) {
                    continue;
                }
                stacks++;
                java.util.Set<Integer> ids = chapterIdsInStack(s);
                total += ids.size();
                all.addAll(ids);
                maxSingle = Math.max(maxSingle, ids.size());
            }
            // R1567：任意两本及以上（章/合集/章+合集）都行，并集必须比任何单本更全——
            // 重复的两本不匹配（防拿重复书无限换合集的空转）。
            // R1720：同一章不许同时出现两次（total == all.size()）——否则「重复手稿 + 另一章」
            // 会匹配、把那份重复的直接吃掉（玩家净少一张）。重复的那张请自己留在背包里。
            return stacks >= 2 && all.size() >= 2 && all.size() > maxSingle
                    && total == all.size();
        }

        @Override
        public net.minecraft.world.item.ItemStack assemble(net.minecraft.world.item.crafting.CraftingInput inv,
                                                           net.minecraft.core.HolderLookup.Provider access) {
            java.util.Set<Integer> ids = new java.util.TreeSet<>();
            for (int i = 0; i < inv.size(); i++) {
                ids.addAll(chapterIdsInStack(inv.getItem(i)));
            }
            return ids.size() < 2 ? net.minecraft.world.item.ItemStack.EMPTY
                    : namelessVolumeStack(ids);
        }

        @Override
        public boolean canCraftInDimensions(int width, int height) {
            return width * height >= 2;
        }

        @Override
        public net.minecraft.world.item.ItemStack getResultItem(net.minecraft.core.HolderLookup.Provider access) {
            return net.minecraft.world.item.ItemStack.EMPTY;
        }

        @Override
        public net.minecraft.world.item.crafting.RecipeSerializer<?> getSerializer() {
            return VOLUME_MERGE_SERIALIZER.get();
        }

        @Override
        public net.minecraft.world.item.crafting.RecipeType<?> getType() {
            return net.minecraft.world.item.crafting.RecipeType.CRAFTING;
        }

        @Override
        public net.minecraft.world.item.crafting.CraftingBookCategory category() {
            return this.category;
        }
    }

    /** R1528：章首标题——原文第一行「一　抄录人」取全角空格前的字作书名后缀。 */
    private static String chapterHead(String text) {
        String head = text.split("\n", 2)[0].trim();
        int cut = head.indexOf('　');
        return cut > 0 ? head.substring(0, cut) : head;
    }

    /** R1528：从 jar 里读章节原文（UTF-8）；读不到就返回空串，页面上留占位一句。 */
    private static String chapterResource(int n) {
        try (java.io.InputStream in = ProMaidMod.class.getResourceAsStream(
                "/assets/maid_smart/lore/chapter_" + n + ".txt")) {
            if (in == null) {
                return "";
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
            }
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("ProMaidMod", ignored);
        }
        return "";
    }

    /** R1528：原文按书页排版断行（全角记 2、半角记 1，一行 ≤22），12 行合成一页。 */
    private static java.util.List<String> chapterPages(String text) {
        java.util.List<String> pages = new java.util.ArrayList<>();
        if (text.isEmpty()) {
            pages.add("……此章尚未抄录。");
            return pages;
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int w = 0;
        for (String raw : text.split("\n", -1)) {
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                int cw = c >= 0x2E80 ? 2 : 1;
                if (w + cw > 22) {
                    lines.add(cur.toString());
                    cur.setLength(0);
                    w = 0;
                }
                cur.append(c);
                w += cw;
            }
            lines.add(cur.toString());
            cur.setLength(0);
            w = 0;
        }
        for (int i = 0; i < lines.size(); i += 12) {
            StringBuilder page = new StringBuilder();
            for (int j = i; j < Math.min(i + 12, lines.size()); j++) {
                if (page.length() > 0) {
                    page.append('\n');
                }
                page.append(lines.get(j));
            }
            pages.add(page.toString());
        }
        return pages;
    }
}
