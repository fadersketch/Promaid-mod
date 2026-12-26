package com.maidsmart.client;

import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModLoadingContext;

/**
 * 仅客户端类（专用服务器上永不加载）：集中存放一切带客户端类型的方法签名与合成 lambda。
 *
 * 【为什么必须单独成类】@Mod 主类在服务端也会被 FML 反射（getDeclaredConstructor /
 * getDeclaredMethods），反射解析方法描述符时会把内联 lambda 编译出的合成方法一并解析——
 * 主类里内联的 (mc, parent) -> new PromaidConfigScreen(...) 合成方法描述符含
 * net.minecraft.client.gui.screens.Screen，Forge 的 RuntimeDistCleaner 在
 * DEDICATED_SERVER 直接抛 "Attempted to load class ... for invalid dist DEDICATED_SERVER"
 * → 整个 mod 加载失败、服务器启动中止（反馈服崩报告实证，崩溃报告 MOD promaid 条目为 ERROR）。
 * 主类只在 dist.isClient() 分支里静态调用本类，服务端该分支不执行 → 本类不被加载 →
 * 客户端类型永不被触碰。
 */
public final class PromaidClientSetup {
    private PromaidClientSetup() {
    }

    /** 注册"模组列表→promaid→Config"自定义配置面板（客户端专属扩展点） */

    /** R1638：打开自定义成书（原版 openItemGui 只认 vanilla 成书 id，见 ProMaidMod.namelessBook）。
     *  裸 {@code /give} 的书没有书页标签——给一页说明，不让空内容把书屏留成半初始化状态。 */
    public static void openWrittenBook(net.minecraft.world.item.ItemStack stack) {
        try {
            net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess access;
            net.minecraft.nbt.CompoundTag tag = stack.m_41783_();
            if (tag != null && net.minecraft.world.item.WrittenBookItem.m_43471_(tag)) {
                access = new net.minecraft.client.gui.screens.inventory.BookViewScreen
                        .WrittenBookAccess(stack);
            } else {
                access = new net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess() {
                    @Override
                    public int m_5732_() {
                        return 1;
                    }

                    @Override
                    public net.minecraft.network.chat.FormattedText m_7303_(int page) {
                        return net.minecraft.network.chat.FormattedText.m_130775_(
                                "\u00a7c这一本还没有内容。\u00a7r从图书管理员那里买一章，"
                                        + "或把两本以上放进工作台装订成《合集》。");
                    }
                };
            }
            net.minecraft.client.Minecraft.m_91087_().m_91152_(
                    new net.minecraft.client.gui.screens.inventory.BookViewScreen(access));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("openWrittenBook", ignored);
        }
    }

    /** R1702：客户端每 2 秒把游戏语言报给 {@link com.maidsmart.dialogue.OutputLanguage}。
     *  单人档里集成服务端与客户端同进程、共用静态量——主动对话在玩家第一次聊天之前
     *  也能按玩家语言写给模型，而不是空语言让模型自由发挥。 */
    private static int languageReportTicks;

    public static void registerLanguageReporter() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(PromaidClientSetup.class);
    }

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onClientTickReportLanguage(
            net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) {
            return;
        }
        if (++languageReportTicks % 40 != 0) {
            return;
        }
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.m_91087_();
            if (mc != null && mc.m_91102_() != null) {
                com.maidsmart.dialogue.OutputLanguage.noteClientLanguage(
                        mc.m_91102_().m_264236_());
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("PromaidClientSetup.language", ignored);
        }
    }

    public static void registerConfigScreen() {
        ModLoadingContext.get().registerExtensionPoint(
                ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory(
                        (mc, parent) -> new com.maidsmart.config.PromaidConfigScreen(parent)));
    }

    /**
     * 早期内部四百二十：内置日语语音包的客户端钩子——
     * ① PlaySoundEvent：播放窗口内压制 女仆框架 原生语音包；
     * ② ClientTickEvent：未进世界时清压制窗口。
     * 客户端专属（服务端不注册、本类不加载）。
     */
    public static void registerVoiceHooks() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                com.maidsmart.client.PromaidClientSetup::onPlaySound);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                com.maidsmart.client.PromaidClientSetup::onClientTick);
    }

    private static void onPlaySound(net.minecraftforge.client.event.sound.PlaySoundEvent event) {
        com.maidsmart.voice.ClientVoicePlayback.onPlaySound(event);
    }

    private static void onClientTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase == net.minecraftforge.event.TickEvent.Phase.END) {
            com.maidsmart.voice.ClientVoicePlayback.onClientTick();
            com.maidsmart.client.PromaidVoiceSoundInstance.tickPending();
            com.maidsmart.client.AngelModelShield.tick();
        }
    }

    /**
     * 早期内部四百四十四：冷却 HUD 渲染器【显式注册】——1.20.1 侧旧的
     * {@code @Mod.EventBusSubscriber} 注解自动注册没生效（客户端 latest.log 有
     * "first snapshot received" 却没有 "first draw"），改为客户端 Mod 构造期直接
     * 挂到 Forge 事件总线（registered 闸防重复；onSnapshot 里还有一次兜底）。
     */
    public static void registerHudHooks() {
        com.maidsmart.client.CooldownHudRenderer.ensureRegistered();
        // R1879：切磋白心 HUD（独立于原版吸收心，只画切磋补给的白心）
        com.maidsmart.client.WhiteHeartHud.ensureRegistered();
        // 早期内部：指标石预览渲染器（绿框跟随指针 / 红框锁定 / 橙色幽灵格）
        com.maidsmart.build.IndexStonePreviewClient.ensureRegistered();        // 早期内部五百八十七：女仆放置物的淡粉色标记（纯客户端渲染）
        com.maidsmart.client.BombMarkClient.ensureRegistered();
        // 早期内部一千〇六：女仆放置方块的金色描边（S2C 位置表 → LINES 管线，与 BombMark 同源）
        com.maidsmart.client.PlacedMarkClient.ensureRegistered();
        // 早期内部六百六十七：武装拴绳的绳子（S2C 状态 → LINES 管线，与 BombMark 同源）
        com.maidsmart.client.GunnerTetherClient.ensureRegistered();
        // 【R1108】手持武装拴绳/指标石时准星指向的女仆描边（客户端 tick 维护目标，零网络）
        com.maidsmart.client.MaidAimGlowClient.ensureRegistered();
    }

    /**
     * 早期内部：巡逻航图的两件客户端东西——中键打点手势 + 航迹/标记预览渲染。
     * 与服务端铁律一致（{@code Screen} 一律在本客户端专类里开）。
     */
    public static void registerPatrolHooks() {
        com.maidsmart.patrol.PatrolMarkerClient.register();
        com.maidsmart.patrol.PatrolPreviewClient.ensureRegistered();
        // 临时目标点：绿框瞄准 + 右键锁方块（与指标石同一套输入/渲染）
        com.maidsmart.patrol.PatrolTempTargetClient.ensureRegistered();
        // R1166：绕行轨道的调试可视化（线 + 节点框，只有主人看得到）
        com.maidsmart.flight.FlightTrackClient.ensureRegistered();
    }


    /** R1166：绕行轨道（S2C）→ 客户端缓存 + 渲染 */
    public static void updateFlightTrack(
            com.maidsmart.patrol.PatrolNetworking.FlightTrackPacket pkt) {
        try {
            com.maidsmart.flight.FlightTrackClient.accept(pkt.maid, pkt.idx, pkt.clear, pkt.pts);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidClientSetup", ignored);
        }
    }

    /** 临时目标状态（S2C）→ 蓝色标记渲染 */
    public static void updatePatrolTempTarget(
            com.maidsmart.patrol.PatrolNetworking.TempTargetStatePacket pkt) {
        try {
            com.maidsmart.patrol.PatrolTempTargetClient.acceptTarget(
                    pkt.active, pkt.x, pkt.y, pkt.z, pkt.dimension);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidClientSetup", ignored);
        }
    }

    /** 右击女仆（手持航图）：S2C → 打开"这只女仆的飞行指令面板" */
    public static void openMaidFlightScreen(
            com.maidsmart.patrol.PatrolNetworking.OpenMaidFlightPacket pkt) {
        try {
            com.maidsmart.patrol.MaidFlightScreen.accept(pkt.maidId, pkt.maidName,
                    pkt.canFly, pkt.reason, pkt.offHand, pkt.book, pkt.playerDim);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidClientSetup", ignored);
        }
    }

    /** 早期内部：S2C → 打开/刷新巡逻航迹编辑界面（{@code Screen} 只在客户端专类里开）。 */
    public static void openPatrolScreen(
            com.maidsmart.patrol.PatrolNetworking.OpenPatrolPacket pkt) {
        try {
            com.maidsmart.patrol.PatrolChartScreen.accept(pkt.offHand, pkt.book,
                    pkt.problems, pkt.notes, pkt.length, pkt.seconds, pkt.open,
                    pkt.canFlyToTarget, pkt.playerDim);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidClientSetup", ignored);
        }
    }

    /** 早期内部：女仆名单（S2C）→ 交给航图界面 */
    public static void updatePatrolMaids(
            com.maidsmart.patrol.PatrolNetworking.MaidListPacket pkt) {
        try {
            com.maidsmart.patrol.PatrolChartScreen.acceptMaids(pkt.offHand, pkt.rows);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidClientSetup", ignored);
        }
    }

    /** 早期内部：标记态（S2C）→ 预览高亮 + 界面按钮文字 */
    public static void updatePatrolMarking(
            com.maidsmart.patrol.PatrolNetworking.MarkingStatePacket pkt) {
        try {
            com.maidsmart.patrol.PatrolChartScreen.acceptMarking(pkt.marking, pkt.routeId);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidClientSetup", ignored);
        }
    }

    /** 【早期内部七百二十四】右击载具后把被 载具外模 转掉的视角复述回来（仅客户端注册）。 */
    public static void registerRideViewClamp() {
        com.maidsmart.client.RideBatonViewClamp.ensureRegistered();
    }

    /**
     * 【早期内部七百二十七·点4】退出世界时清掉"悬空鞍位（龙）"的客户端镜像表。
     *
     * <p>为什么放在客户端专属类：事件类型 {@code ClientPlayerNetworkEvent.LoggingOut} 是
     * 客户端类型，写在 {@code RideBindManager}（两侧都会加载）里会让专用服务器加载到客户端类。
     */
    public static void registerSeatSyncClear() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> {
                    com.maidsmart.combat.RideBindManager.clearSyncedSeats();
                    // 烟花尾迹的客户端窗口（实体 id 跨世界会撞，退出必须清）
                    com.maidsmart.client.FireworkTrailClient.clear();
                    // R1380：「我们打的发光」名单同理——id 跨世界会撞，留着会被新实体误认成金边
                    com.maidsmart.combat.PromaidGlowMarks.clear();
                });
    }

    /**
     * 早期内部八百零五：「大运」BGM 的客户端两件东西——
     * ① ClientTickEvent：推进 {@link com.maidsmart.client.DaYunMusicPlayer} 的心跳/重建/选谁响；
     * ② LoggingOut：退出世界时清空名单（避免跨世界残留）。
     * 客户端专属（声音实例与 {@code Minecraft} 都是客户端类型，服务端不加载本类）。
     */
    public static void registerDaYunMusicHooks() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.event.TickEvent.ClientTickEvent e) -> {
                    if (e.phase == net.minecraftforge.event.TickEvent.Phase.END) {
                        com.maidsmart.client.DaYunMusicPlayer.onClientTick();
                    }
                });
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) ->
                        com.maidsmart.client.DaYunMusicPlayer.clear());
    }

    /** 早期内部八百零五：S2C 收到「某佩戴者的 BGM 开始/停止」→ 交给客户端播放器。 */
    public static void handleDaYunMusic(int wearerId, int track, boolean playing) {
        try {
            com.maidsmart.client.DaYunMusicPlayer.handle(wearerId, track, playing);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("PromaidClientSetup", ignored);
        }
    }

    /**
     * 枪弹天使第 4 段起的专属 BGM：ClientTickEvent 推进淡入淡出，
     * LoggingOut 退出世界时停声并恢复世界音乐声道。
     */
    public static void registerAngelBgmHooks() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.event.TickEvent.ClientTickEvent e) -> {
                    if (e.phase == net.minecraftforge.event.TickEvent.Phase.END) {
                        com.maidsmart.client.AngelBgm.onClientTick();
                    }
                });
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) ->
                        com.maidsmart.client.AngelBgm.clear());
    }

    /**
     * R1483：风暴粒子帧表注册——maid_smart:gust 用 assets/maid_smart/particles/gust.json
     * 里的 gust_0..11 帧动画（1:1 移植 1.21.1 的 GustParticle）。
     */
    public static void registerAngelParticles() {
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
                .addListener(com.maidsmart.client.PromaidClientSetup::onParticleProviders);
    }

    private static void onParticleProviders(
            net.minecraftforge.client.event.RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(com.maidsmart.angel.AngelParticles.GUST.get(),
                com.maidsmart.client.AngelGustParticle.Provider::new);
    }

    /**
     * 多人下「配置以服务端为准」的客户端钩子：退出世界时把客户端自己那份配置还原回来
     * （锁定期间套用的是服务端值，不清会跨世界残留）。客户端专属——事件类型是客户端类型。
     */
    public static void registerConfigSyncClient() {
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) ->
                        com.maidsmart.config.ConfigSyncNetworking.restoreOwn());
    }

    /**
     * 早期内部一千〇二【粉火黑块】：把 {@code maid_smart:pink_fire} 登记进 cutout 渲染层——
     * Forge 渲染层按【方块实例】查表（javap 实证 ItemBlockRenderTypes.m_276704_：原版把 FIRE
     * （{@code Blocks.f_50083_}）映射到 {@code RenderType.m_110463_}（= cutout）；表里没有的
     * 方块回退 {@code m_110451_}（= solid））——{@code extends FireBlock} 不继承表项，粉火落回
     * solid：贴图透明像素（火焰形状之外）被画成纯黑，整团火就是一块黑板。时机有硬校验
     * （{@code checkClientLoading}：仅客户端加载期可调），故挂 FMLClientSetupEvent。
     */
    public static void registerPinkFireRenderType() {
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
                .addListener((net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent e) ->
                        e.enqueueWork(() -> net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
                                com.maidsmart.combat.PinkFireBlock.block(),
                                // m_110463_ = RenderType.cutout()（SRG 名；javap 实证的固定口径）
                                net.minecraft.client.renderer.RenderType.m_110463_())));
    }

    /** R1313：枪弹天使的渲染器（实体类型在 MOD 总线注册，这里只挂监听） */
    public static void registerAngelRenderer() {
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
                .addListener((net.minecraftforge.client.event.EntityRenderersEvent.RegisterRenderers e) -> {
                    e.registerEntityRenderer(com.maidsmart.angel.AngelRegistry.BULLET_ANGEL.get(),
                            com.maidsmart.client.AngelRenderer::new);
                    // R1455：金色闪电（原版折线渲染 + 顶点染金；雷声由 Mixin 静音）
                    e.registerEntityRenderer(com.maidsmart.angel.AngelRegistry.GOLD_LIGHTNING.get(),
                            com.maidsmart.client.AngelLightningRenderer::new);
                    // R1672：幻化风灵（沉睡 / 苏醒 / 追击的 bedrock 模型）
                    e.registerEntityRenderer(com.maidsmart.angel.AngelRegistry.WIND_SPIRIT.get(),
                            com.maidsmart.client.AngelRenderer.SpiritRenderer::new);
                    // R2052：专武弓自定义箭矢（隐藏物品模型渲染）
                    e.registerEntityRenderer(com.maidsmart.angel.AngelRegistry.ANGEL_ARROW.get(),
                            com.maidsmart.client.AngelArrowRenderer::new);
                });
        // R1315：geo/动画在 女仆框架 资源重载末尾重新塞一遍
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AngelGeoAssets.class);
        // R1422：攻击/飞行的几何尾迹（细线，不用粒子）
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AngelTrailClient.class);
        // R1972：天使箭矢白色拖尾
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AngelArrowTrailClient.class);
        // R1920：霜翼开火特效（3D 白莲/白色弹体/枪口焰光/细线/激光/蝴蝶）
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AngelFrostwingFxClient.class);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AngelSpellFxClient.class);
        // R1932：梦幻灯塔龙卷/弹道/风暴领域/近战受击的客户端战斗特效
        // R1844：殉道之羽升空的羽翼/尾迹/龙翼音效（纯客户端演出）
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.MartyrAscensionClient.class);
        // R1424：永爱之刃的客户端登记自愈 + BGM 曲名条（arc）
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AngelUnwindHealClient.class);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AngelArcHud.class);
        // R1868：坛维度独立昼时——每拍末尾把服务端的钟写回 ClientLevel
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.maidsmart.client.AltarTimeClient.class);
    }

    /** R2043：内置弓的三档拉弓模型属性（pull / pulling），对齐原版弓的物品谓词。 */
    public static void registerAngelWeaponItemProperties() {
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
                .addListener((net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent e) ->
                        e.enqueueWork(() -> {
                            registerBowProperty(com.maidsmart.ProMaidMod.ANGEL_BOW.get(), "pull",
                                    (stack, level, entity, seed) -> {
                                        if (entity == null) {
                                            return 0.0F;
                                        }
                                        if (entity.m_21211_() != stack) {
                                            return 0.0F;
                                        }
                                        return (float) (stack.m_41779_() - entity.m_21212_()) / 20.0F;
                                    });
                            registerBowProperty(com.maidsmart.ProMaidMod.ANGEL_BOW.get(), "pulling",
                                    (stack, level, entity, seed) -> entity != null
                                            && entity.m_6117_() && entity.m_21211_() == stack ? 1.0F : 0.0F);
                            // R2109：守望之盾复用原版盾牌 blocking 谓词，手动举盾切换到原版格挡姿态。
                            registerBowProperty(com.maidsmart.ProMaidMod.ANGEL_SHIELD.get(), "blocking",
                                    (stack, level, entity, seed) -> entity != null
                                            && entity.m_6117_() && entity.m_21211_() == stack ? 1.0F : 0.0F);
                        }));
    }

    /**
     * 1.20.1 的物品属性注册表在公开层只给了补丁重载；原版私有注册口按 SRG 名调用，
     * 避免在成品 class 里引用只存在于加载器补丁 jar 的方法描述符。
     */
    private static void registerBowProperty(net.minecraft.world.item.Item item, String name,
                                            net.minecraft.client.renderer.item.ClampedItemPropertyFunction fn) {
        try {
            for (java.lang.reflect.Method method
                    : net.minecraft.client.renderer.item.ItemProperties.class.getDeclaredMethods()) {
                if (!"m_174570_".equals(method.getName()) || method.getParameterCount() != 3) {
                    continue;
                }
                if (method.getParameterTypes()[2]
                        != net.minecraft.client.renderer.item.ClampedItemPropertyFunction.class) {
                    continue;
                }
                method.setAccessible(true);
                method.invoke(null, item, new net.minecraft.resources.ResourceLocation(name), fn);
                return;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("PromaidClientSetup.bowProperty", ignored);
        }
    }

    /** R1314：枪弹天使的专属血条（客户端自绘，替换原版 BossBar） */
    public static void registerAngelHud() {
        com.maidsmart.client.AngelBossHud.ensureRegistered();
    }

}
