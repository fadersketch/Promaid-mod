package com.maidsmart;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ToolRegister;
import com.github.tartaricacid.touhoulittlemaid.api.ILittleMaid;
import com.github.tartaricacid.touhoulittlemaid.api.LittleMaidExtension;
import com.github.tartaricacid.touhoulittlemaid.entity.data.TaskDataRegister;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.maidsmart.build.BuildPlan;
import com.maidsmart.build.MaidBuildTask;
import com.maidsmart.build.SmartBuildListTool;
import com.maidsmart.build.SmartBuildTool;
import com.maidsmart.combat.SelfPreservationBehavior;
import com.maidsmart.dialogue.AutonomousTaskManager;
import com.maidsmart.dialogue.ProactiveDialogueManager;
import com.maidsmart.dialogue.WorkStatusReporter;
import com.maidsmart.memory.AiMemoryContext;
import com.maidsmart.memory.AiMemoryManager;
import com.maidsmart.memory.QueryMemoryTool;
import com.maidsmart.protect.MasterDeathTeleportHandler;
import com.maidsmart.task.MaidBrewTask;
import com.maidsmart.task.MaidCookTask;
import com.maidsmart.task.MaidSlaughterTask;import com.maidsmart.task.MaidMineTask;
import com.maidsmart.task.MaidWoodTask;
import com.maidsmart.tool.SmartGiveItemTool;
import com.maidsmart.tool.SmartMoveToTool;
import com.maidsmart.tool.SmartPickupTool;
import com.maidsmart.tool.SmartReportTool;
import com.github.tartaricacid.touhoulittlemaid.api.entity.ai.IExtraMaidBrain;
import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.ExtraMaidBrainManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.datafixers.util.Pair;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.neoforged.neoforge.common.NeoForge;

import java.util.List;

/**
 * 女仆 AI 增强扩展（Promaid 早期内部，原 MaidSmartExtension）。
 * 通过官方 @LittleMaidExtension 机制被主模组自动发现（ModList 扫描）：
 * - P1：4 个新 AI 工具（移动/给物品/拾取/汇报）+ 建造工具
 * - P2：挖矿 / 整理箱子 任务
 * - P3：主动对话契机（关心/夜晚/好感/击杀/沉默）
 * - P4：烹饪 / 酿造 任务 + 自主决策 + 长期记忆
 * - P5：建造系统（Promaid 手册/工头/全局进度）+ 自保战斗 + 主人死亡传送
 *
 * 本扩展不注册任何第三方关系/存储联动类，可独立运行。
 */
@LittleMaidExtension
public class ProMaidExtension implements ILittleMaid {

    /** 早期内部：活跃建造女仆数统计节流计数（每 40 tick 刷新一次） */
    private int maidCountTimer = 0;
    /** 早期内部：挖矿静态 per-maid 数据清理节流计数（每 600 tick = 30 秒一次） */
    private int purgeTimer = 0;
    /** 早期内部：跨维度跟随扫描节流计数（每 100 tick = 5 秒一次） */
    private int dimFollowTimer = 0;
    /** 早期内部j：建造 HUD 广播节流计数（每 20 tick = 1 秒一次） */
    private int hudTimer = 0;
    /** 早期内部：钓鱼女仆走位高频维持节流计数（每 3 tick 一次） */
    private int seatWalkTimer = 0;
    /** 早期内部六百六十七：武装拴绳挂载校验（2 tick 一次；无挂载对时零开销） */
    private int tetherTimer = 0;

    public ProMaidExtension() {
        NeoForge.EVENT_BUS.register(new ProactiveDialogueManager());
        // 早期内部：聊天观察 + 回复反馈学习（真沉默计时 / 提问待答 / 负面反馈→error_mark）
        NeoForge.EVENT_BUS.register(new com.maidsmart.dialogue.ReplyFeedbackTracker());
        NeoForge.EVENT_BUS.register(new AutonomousTaskManager());
        // 早期内部：感知变化检测（借鉴 maidsoulcore PerceptionEventDetector——快照对比
        // 检测敌对出现/主人受伤/主人注视/天气变化，纯规则气泡播报，零 LLM token）
        NeoForge.EVENT_BUS.register(new com.maidsmart.dialogue.PerceptionManager());
        // 早期内部：PAD 情绪层事件钩子（主人互动/被打/静默恢复——独立数值）
        NeoForge.EVENT_BUS.register(new com.maidsmart.affect.AffectEventHooks());
        // 早期内部：自保的"最近攻击者"记录（被攻击事件 → 5 秒威胁窗口，覆盖非 Monster 生物）
        NeoForge.EVENT_BUS.register(com.maidsmart.combat.SelfPreservationBehavior.class);
        // 早期内部四百零二：低血量自动回魂符（血量 ≤ 阈值 / 致死伤害 → 收进主人背包空魂符）
        NeoForge.EVENT_BUS.register(com.maidsmart.combat.MaidSoulSpellGuard.class);
        // 早期内部四百一十六：女仆自动复活（死亡→墓碑到期消失→主人重生点复活）
        NeoForge.EVENT_BUS.register(com.maidsmart.combat.MaidAutoResurrect.class);
        // 早期内部：主动切换战斗模式（主人被敌对生物攻击 → 附近女仆切战斗保护，威胁消失还原）
        NeoForge.EVENT_BUS.register(new com.maidsmart.combat.AutoCombatSwitch());
        // 早期内部九十：险境脱离（已身处危险方块上的女仆自动挪到最近安全格+应急灭火）
        com.maidsmart.protect.DangerEscapeHandler.register();
        // 早期内部一百一十七：危险方块避让改原版寻路 malus 机制（DAMAGE_FIRE 等
        // 覆盖为 -1 不可通行——与 LAVA 同款原版语义，不依赖注入点，全移动链路生效）
        com.maidsmart.protect.MaidDangerMalusHandler.register();
        // 早期内部六十二：女仆着火不传主人（攻击路径取消 + 接触传火自动灭火）
        NeoForge.EVENT_BUS.register(new com.maidsmart.combat.MaidFireGuard());
        // R1879：切磋白心——独立抗伤层 + 霸体/防火，收场/死亡/掉线清理
        NeoForge.EVENT_BUS.register(new com.maidsmart.angel.DuelWhiteHearts());
        // R1225：女仆保养——经验修补跟着主人拾取的经验走，修复护符跟着她自己的每 tick 节奏走
        NeoForge.EVENT_BUS.register(new com.maidsmart.combat.MaidRepairSupport());
        // 早期内部：AI 记忆系统（取代旧 4 键 MaidMemoryManager；旧数据不迁移重新积累）
        NeoForge.EVENT_BUS.register(new AiMemoryManager());
        NeoForge.EVENT_BUS.register(new WorkStatusReporter());
        NeoForge.EVENT_BUS.register(new MasterDeathTeleportHandler());
        // 早期内部：玩家水行为日志（latest.log 搜 "player water"——挖/放水定位钓鱼问题）
        // 早期内部一百一十三：Home 模式守卫巡逻（呆立根治——非干活 home 女仆
        // 每 4 秒在 home 锚点附近随机走位，不再原地呆站）
        com.maidsmart.follow.HomePatrolHandler.register();
        // 早期内部三百三十三：Home 工作移动独立驱动（home+农场/宰杀女仆直连
        // 导航巡逻——全盘推翻，不再依赖 女仆框架 大脑活动/站桩标记）
        com.maidsmart.follow.HomeWorkMovementDriver.ensureRegistered();
        // 早期内部一百二十五：蛋糕投喂（女仆吃完蛋糕 +10 好感；玩家蛋糕右击
        // 自己的女仆 = 立刻吃 + 消耗蛋糕 + 蓝色系统消息/气泡）
        NeoForge.EVENT_BUS.register(new com.maidsmart.task.MaidCakeEatHandler());
        // 早期内部六百七十三：仿创造飞行（事件驱动：core 行为被实例化了却从不被咨询，见控制器类注释）
        NeoForge.EVENT_BUS.register(new com.maidsmart.flight.MaidFreeFlightHandler());
        // 早期内部八百一十四：干活时把移速压回 0 好感档（挂 女仆 tick 事件，每 tick 自纠正一次）
        NeoForge.EVENT_BUS.register(new com.maidsmart.task.MaidWorkSpeedHandler());
        // 早期内部二百三十三：随手种树任务级驱动注册（模块自监听 ServerTick，
        // 扫"任务=伐木"的女仆——触发=伐木模式，与行为运行窗口无关）
        com.maidsmart.task.MaidPlanting.ensureRegistered();
        // 早期内部二百三十四：手持光源发实光（隐藏光块跟随女仆）
        com.maidsmart.tool.MaidHeldLight.ensureRegistered();
        // 早期内部二百九十七：锄地独立驱动（不依赖 TARGET_POS——锄完一块
        // 泥土变耕地后扫描空转，start 不再触发，锄地再也不跑）
        com.maidsmart.build.FarmTillDriver.ensureRegistered();
        // 早期内部三百四十四：中立/魔改生物威胁驱动（行为化 getTarget 判定——
        // 发狂的狼/魔改被动生物 女仆框架 索敌链选不到目标，这里写目标+直接攻击+补触发参战）
        com.maidsmart.combat.NeutralThreatDriver.ensureRegistered();
        NeoForge.EVENT_BUS.register(this);
    }

    /** R1462：喝药客户端姿势由实体 tick 驱动，不能再依赖会随大脑重建消失的 core 行为。 */
    @net.neoforged.bus.api.SubscribeEvent
    public void onMaidTick(com.github.tartaricacid.touhoulittlemaid.api.event.MaidTickEvent event) {
        if (event.getMaid().level() instanceof net.minecraft.server.level.ServerLevel level) {
            com.maidsmart.combat.MaidDrinkPose.tick(event.getMaid());
            com.maidsmart.combat.MaidMaceSmashBehavior.watchdog(event.getMaid(), level.getGameTime());
        }
    }

    /** 服务端启动：注入 server 引用（存档 schematics/ 蓝图目录扫描用） */
    @net.neoforged.bus.api.SubscribeEvent
    public void onServerStarted(net.neoforged.neoforge.event.server.ServerStartedEvent event) {
        com.maidsmart.build.BlueprintLib.setServer(event.getServer());
        // R1637：服务端启动就探一次附属枪包——浮游炮的专属枪与台词都挂在这份结果上，
        // 越早留痕越容易定位"装了包却没反应"。
        com.maidsmart.angel.AngelRules.probeAddonGuns();
        // R1842：确认殉道坛独立维度已由数据包注册；缺包时启动日志明确留痕。
        com.maidsmart.angel.AngelAltar.ensureDimension(event.getServer());
        // 加载全部结束再复核蛋糕 FOOD：被其他模组后写/覆盖则本次运行自动关闭蛋糕功能。
        com.maidsmart.task.MaidCakeEatHandler.verifyAfterLoad();
        // 早期内部：配置默认值迁移兜底——NeoForge 侧仅靠 ModConfigEvent 实测未生效，
        // 服务端启动时再跑一次（迁移幂等：只在"值==旧默认"时才改）。
        // 早期内部五百五十七：顺序调到 applyConfigDefaults **之前**——否则本会话
        // 的建造档位仍是迁移前的旧值（旧档第一次进游戏还会是极速），要再进一次才生效。
        // 早期内部五百六十一：迁移结果**只在真的改过值时**落盘一次。以前是在配置事件里
        // 无条件 save()，而写盘会触发 NeoForge 的文件监听器 → 再发 Reloading → 再写 →
        // 无限写盘风暴（实测 20 秒被重写 38 次），玩家侧表现就是「一点保存就卡死」和
        // 「下次进游戏卡在 mod 加载界面」。这里在配置回调之外，写一次是安全的。
        if (com.maidsmart.ProMaidMod.runConfigMigration()) {
            com.maidsmart.ProMaidMod.persistConfigQuietly();
        }
        // 早期内部：应用配置面板的建造默认档位（build.speedTier / build.turbo）
        com.maidsmart.build.MaidBuildBehavior.applyConfigDefaults();
        // 早期内部二十九：搭路/挖矿/伐木 PLACED 表跨会话兜底清理——
        // ServerStopping 正常退出会清，但崩溃/任务管理器强杀进程时 clearAll
        // 不执行 → 内存表残留进新会话：①搭路 isAirborne 误判（残留位置命中
        // 脚下 → 空中距离上限被错误放宽）②回收失效（残留 tick 是旧会话的
        // gameTime，新会话 gameTime 更小 → lifetime 判定永不过期，方块
        // 永不回收——实测"搭路失效时方块回收也失效"的根因）。
        // 兜底：每次服务端启动时把残留表全清（此时世界刚加载，摧毁的
        // 最多是上个会话崩在地图上的几块垫脚方块——本来也该被回收）。
        com.maidsmart.task.MaidMineBehavior.clearAll(event.getServer());
        com.maidsmart.task.MaidWoodBehavior.clearAll(event.getServer());
        com.maidsmart.task.BridgeUpBehavior.clearAll(event.getServer());
        com.maidsmart.combat.SelfPreservationBehavior.clearCombatPlaced(event.getServer());
        // BRIDGING 标记（persistentData 存档持久化）同理：崩溃时没走到
        // doStop 清标记 → 重进存档女仆永远背着 true → 禁瞬移 + 视觉挂桥。
        // 启动时全量清除（任何女仆此刻都不可能在搭路——行为刚初始化）。
        for (net.minecraft.server.level.ServerLevel level : event.getServer().getAllLevels()) {
            // 早期内部三百三十：女仆基类.class 全图扫描改用 Entity.class 全量 +
            // instanceof 过滤——类查询漏扫（同 FarmTillDriver，真因见 MaidRoster）
            // 早期内部（2026-09-18）【Sable 兼容】：原来的"有限值全世界 AABB"改为
            // level.getAllEntities()——超大 AABB 会被 Sable 直接拒绝（Aborting entity get
            // → 返回空列表 + 每次附完整堆栈刷日志），getAllEntities() 不传 AABB，
            // 同时绕开桶 bug 与 ±∞ 经 blockToSection 溢出两个老坑。
            for (net.minecraft.world.entity.Entity e : com.maidsmart.tool.MaidRoster.inAsEntities(level)) {
                if (!(e instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid)) {
                    continue;
                }
                if (((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getBoolean(com.maidsmart.task.BridgeUpBehavior.BRIDGING_TAG)) {
                    ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().putBoolean(com.maidsmart.task.BridgeUpBehavior.BRIDGING_TAG, false);
                }
                // 早期内部：飞行作战的滑翔/俯冲状态是 static 表——崩溃/强杀时行为没走
                // 到 stop()，残留会让该女仆永久"俯冲中"（再进不了飞行作战 + 空中禁
                // 传送/落地缓冲全线卡死）。启动时对该女仆清一次状态，并清掉滑翔标志位。
                com.maidsmart.combat.SpearCoreCompat.stopCharge(maid);
                com.maidsmart.combat.SpearAttackBehavior.forget(maid.getUUID());
                com.maidsmart.combat.MaidFlightCombatBehavior.forget(maid.getUUID());
                // 早期内部五百四十四：激流突进的表同样会残留（本行为是 core 行为，女仆被强杀时
                // 也走不到 stop()），而且它现在还会让空袭让位 + 豁免自动传送——残留的代价比
                // 之前大得多，必须一起清。
                com.maidsmart.combat.MaidTridentSpinBehavior.forget(maid.getUUID());
                // 早期内部六百〇八：飞行跟随的表同理（也是 core 行为，被强杀时走不到 stop()），
                // 而且她还可能正穿着我们替她换上的鞘翅 —— 收不到 stop 就永远还不回去了。
                com.maidsmart.combat.MaidFlightFollowBehavior.forget(maid.getUUID());
                // 早期内部六百四十（六百四十一 起口径不变）：激流推进剂窗口同理（只在飞行链路的
                // 每 tick 里被驱动，强杀时没人摘得掉它，留着就是表里一条陈旧 UUID）。
                com.maidsmart.combat.MaidRiptideBoost.forget(maid.getUUID());
                com.maidsmart.compat.MaidModeCompat.forget(maid.getUUID()); // R1227：让位留痕表同理
                com.maidsmart.combat.MaidFlightKit.setGliding(maid, false);
            }
        }
        // 全清兜底：static 表不能跨会话残留（世界已重新加载，此刻没有任何女仆在飞）
        com.maidsmart.combat.MaidFlightCombatBehavior.clearAll();
        com.maidsmart.angel.AngelSpellAnimations.clearAll();          // R2044 空中施法动作状态
        com.maidsmart.combat.SpearAttackBehavior.clearAll();
        com.maidsmart.combat.MaidTridentSpinBehavior.clearAll();
        com.maidsmart.combat.MaidFlightFollowBehavior.clearAll(); // 早期内部六百〇八
        com.maidsmart.combat.MaidRiptideBoost.clearAll();         // 早期内部六百四十
        com.maidsmart.combat.MaidMaceSmashBehavior.clearAll();
        com.maidsmart.compat.MaidModeCompat.clearAll();          // R1227 让位留痕表
    }

    /**
     * 早期内部八百二十八【女仆死亡 → 垫脚方块立即落地】：旧版女仆一死，她名下在
     * {@code PlacedBlockTracker} 里登记的垫脚方块会因"绑定女仆不在线"永久暂停计时
     * ——。
     * 这里在死亡事件当场把她的全部垫脚方块销毁并落地成掉落物（不塞背包：人已死）。
     * 覆盖挖矿/伐木/搭路/战斗搭高四张表（reclaimAllFor 遍历全部实例）。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onMaidDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        if (!(event.getEntity() instanceof EntityMaid maid)) {
            return;
        }
        try {
            if (maid.level() instanceof net.minecraft.server.level.ServerLevel
                    && maid.level().getServer() != null) {
                com.maidsmart.task.PlacedBlockTracker.reclaimAllFor(
                        maid.level().getServer(), maid.getUUID());
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
        // 早期内部八百三十三：她 NBT 里若还压着"拆笼借镐时摘下的那件原副手物品"，人一死就落地
        // （先清 NBT 再掉落——复活若从 NBT 重建，不会多出一份）
        try {
            com.maidsmart.combat.MaidSpawnerTorchBehavior.dropSavedOffhand(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
        // 空中/跃起中死亡：行为走不到 stop()，静态 LEAPING 残留会让复活后的女仆
        // 永远不再触发重锤猛击（且连"重锤门"诊断都不打）。
        try {
            com.maidsmart.combat.MaidMaceSmashBehavior.forget(maid.getUUID());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
    }

    @net.neoforged.bus.api.SubscribeEvent
    public void onServerStopping(net.neoforged.neoforge.event.server.ServerStoppingEvent event) {
        // 早期内部：挖矿搭的方块 10 秒清场的最终兜底——内存追踪器随进程消失，
        // 立即销毁全部残留方块变掉落物（重进存档不会看到永不消失的搭方块）
        com.maidsmart.task.MaidMineBehavior.clearAll(event.getServer());
        com.maidsmart.task.MaidWoodBehavior.clearAll(event.getServer());
        com.maidsmart.task.BridgeUpBehavior.clearAll(event.getServer());
        com.maidsmart.combat.SelfPreservationBehavior.clearCombatPlaced(event.getServer());
        com.maidsmart.build.BuildPlan.clearAll();
        com.maidsmart.build.ChunkFreeze.clearAll();
        // 早期内部：指标石会话清空（防跨存档残留锁定/绑定状态）
        com.maidsmart.build.IndexStoneService.clearAll();
        // 早期内部一千〇六：金色描边的待发表清场（方块本身由各追踪器 clearAll 回收）
        com.maidsmart.task.PlacedMarkNetworking.clearAll();
        com.maidsmart.build.BlueprintLib.setServer(null);
        // 早期内部四十四：撤掉全部女仆区块强制加载票（防票残留锁区块）
        com.maidsmart.follow.MaidChunkLoadManager.releaseAll(event.getServer());
        // 早期内部六百九十九：登记表会话复位（内存清空、落盘保留——下次启动再灌回来）
        com.maidsmart.follow.MaidChunkLoadManager.resetSeenSession();
        // 早期内部七百四十二·点3：末制导后门的两张表（在飞的炮弹 / 待认领）跨会话不能留
        com.maidsmart.combat.MaidShellHoming.clearAll();
    }

    /**
     * 早期内部：挖矿搭方块 10 秒清理的全局兜底——旧版清理只挂在挖矿行为
     * tick 上，挖完矿行为停止后不再运行 → 搭的方块永久残留。
     * 现在每 tick 由这里统一执行，与行为生命周期完全无关。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        net.minecraft.server.MinecraftServer server = event.getServer();
        if (server == null) {
            return;
        }
        com.maidsmart.angel.AngelLethalArmorGuard.resetThread();
        // R1842：殉道之羽升空/等待/入坛与掉出虚空回收，每 tick 只遍历在线玩家。
        for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
            com.maidsmart.angel.AngelAltarPortal.tick(player);
        }
        // 早期内部: 自适应建造速度 - 每 tick 测 TPS (20 tick 一次), 建筑行为据此自动调速
        com.maidsmart.build.MaidBuildBehavior.tickTpsMonitor();
        // 早期内部: 活跃建造女仆数统计（40 tick ≈ 2 秒一次）——多女仆翻倍加速的基础
        if (++this.maidCountTimer >= 40) {
            this.maidCountTimer = 0;
            com.maidsmart.build.MaidBuildBehavior.updateActiveBuilders(server);
        }
        // 早期内部四十二：搭方块回收改 PlacedBlockTracker（绑定搭建女仆 +
        // 魂符收回暂停计时）——expirePlaced 内部自遍历全维度，不再按维度循环
        long gt = server.getAllLevels().iterator().next().getGameTime();
        com.maidsmart.task.MaidMineBehavior.expirePlaced(server, gt);
        com.maidsmart.task.MaidWoodBehavior.expirePlaced(server, gt);
        com.maidsmart.task.BridgeUpBehavior.expirePlaced(server, gt);
        // 早期内部：金色描边视觉 TTL（约 3 秒）——只撤框，方块回收寿命不变
        com.maidsmart.task.PlacedMarkNetworking.tick(server);
        // 早期内部十七：战斗搭方块（自保搭高/翻墙/搭桥/封头盖帽）60 秒到期清理
        com.maidsmart.combat.SelfPreservationBehavior.expireCombatPlaced(server, gt);
        // 早期内部：每 30 秒清理挖矿静态 per-maid 数据（防长时运行内存泄漏）
        if (++this.purgeTimer >= 600) {
            this.purgeTimer = 0;
            com.maidsmart.task.MaidMineBehavior.purgeStaleMaids(server);
            com.maidsmart.task.MaidWoodBehavior.purgeStaleMaids(server);
        }
        // 早期内部：每 5 秒扫描跟随女仆是否与主人跨维度 → 传送到主人身边
        // 早期内部四十四：并入 MaidChunkLoadManager——区块强制加载（真·随时
        // 可传送）+ 原版 teleportTo 跨维度跟随
        if (++this.dimFollowTimer >= 100) {
            this.dimFollowTimer = 0;
            com.maidsmart.follow.MaidChunkLoadManager.tick(server);
            // 早期内部九十二：接线跨维度跟随——MISC_DIMENSION_FOLLOW 开关此前是
            // 摆设（配置+面板都在，followIfCrossDimension 却从未被任何代码调用）。
            // 开关开启时每 5 秒扫描全服女仆，异维度跟随者自动传送到主人身边；
            // home/坐姿/骑乘/主人非存活/同维度等豁免在 followIfCrossDimension 内自判。
            // 早期内部六百九十【玩家崩溃报告·肇因就在下面这一层 for】：这里必须走"先攒快照
            // 再遍历"——老版直接 for (Entity en : lvl.getAllEntities())，而 getAllEntities()
            // 是原版实体表的活视图（Int2ObjectLinkedOpenHashMap + Guava
            // unmodifiableIterable，javap 实证）。循环体里的 followIfCrossDimension 会对 女仆做跨维度 teleportTo = 从本维度 byId 里删实体，同一个迭代器接着读 link[槽位] 就越界：玩家那局报的就是 Index 877 / length 513 →「Exception in server tick loop」整合服务端崩回桌面。详见 EntitySnapshot。 ——同样安全，且零女仆时不再白拷全表（见 MaidRoster 类注释的采样报告）。
            if (com.maidsmart.config.MaidSmartConfig.MISC_DIMENSION_FOLLOW.get()) {
                for (com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid fm
                        : com.maidsmart.tool.MaidRoster.all(server)) {
                    com.maidsmart.follow.MaidChunkLoadManager.followIfCrossDimension(fm);
                }
            }
        }
        // 早期内部七十：一键集合"未加载区块召回"队列推进（空队列零开销）
        com.maidsmart.follow.MaidChunkLoadManager.tickPending(server);
        // 早期内部七百四十二·点3：末制导后门——把女仆从载具打出去的炮弹逐拍纠向她的目标。
        // 内部两张表都空时零开销（绝大多数世界从没有过载具开火）。
        com.maidsmart.combat.MaidShellHoming.tick(server);
        // 早期内部六百九十八：持票"即时跟人"——她飞着换区块/被复活落到别的区块后，票当场
        // 跟过去（旧版要等下面那条 5 秒扫描，中间那段她就是"没票区块里的女仆"：
        // 服务端不 tick（客户端看她在空中定住）+ 区块一卸载原版就发删包（幽灵建模）。
        // 空表直接返回，平时零成本。
        com.maidsmart.follow.MaidChunkLoadManager.followTickets(server);
        // 早期内部五百五十六：入世界自动补包队列（空队列零开销）
        com.maidsmart.command.MaidResyncCommand.tickAutoResync(server);
        // 早期内部j：建造 HUD 广播（每秒一次）——客户端左上角显示速度/预计完成时间
        if (++this.hudTimer >= 20) {
            this.hudTimer = 0;
            com.maidsmart.build.BuildHudTracker.broadcast(server);
            // 早期内部九十五：建造区块行每秒同步——红色区块框+幽灵方块投影的
            // 持续驱动（此前只在开手册/创建计划时一次性下发，玩家关掉手册走到工地
            // 后客户端无数据，"建造此建筑里面没有显示投影"的根因）
            com.maidsmart.build.BlueprintBookNetworking.broadcastRegionSync(server);
            // 早期内部q：清扫自动生成的钓鱼坐垫（任务解除/脱离坐垫超 2 秒 → 删除）
            // 早期内部r：逻辑在普通类 FishingChairService（mixin 类不可被普通代码直接引用）
            com.maidsmart.fishing.FishingChairService.sweep(server);
            // 早期内部四百二十一：冷却可视化 HUD（复活倒计时 / 回魂符冷却每秒下发）
            com.maidsmart.combat.CooldownHudTracker.broadcast(server);
        }
        // 早期内部：每 3 tick 高频维持钓鱼女仆走位（找座位行为 12 tick 间隙 + 站立行为
        // 清 WALK_TARGET → 一步一停；3 tick 内补回 → 连续走）
        if (++this.seatWalkTimer >= 3) {
            this.seatWalkTimer = 0;
            // 【联机·服务端】旧版在这里对每个维度取 EntitySnapshot（全量活视图）再 instanceof
            // 过滤女仆 = 15 次/秒 × 全部维度 × 全部实体。改为只遍历"正在走向钓鱼坐垫"的那几只
            // （候选集 = FishingChairService.SEAT_TARGET 本身），没人走坐垫时零开销。
            com.maidsmart.fishing.FishingChairService.tickKeepSeatWalkAll(server);
        }
        // 早期内部六百六十七：武装拴绳——挂载状态校验/自动解除/存档恢复（2 tick 一次）
        if (++this.tetherTimer >= 2) {
            this.tetherTimer = 0;
            com.maidsmart.combat.GunnerTetherManager.tick(server);
            // 早期内部【骑乘指挥棒】：坐骑链路校验/驱动/恢复（与拴绳同频，2 tick 一次）
            com.maidsmart.combat.RideBindManager.tick(server);
        }
        // 早期内部八百零四：饰品「大运」玩家侧——戴着它的玩家鞘翅滑翔时，逐 tick
        // 开路（5×5×5）。女仆侧不在这里（走她自己饰品栏的 onTick，见 DaYunBauble）。
        // 空跑代价 = 一次 List 遍历 + 每个玩家一次 isFallFlying，无人在飞时几乎为零。
        // 早期内部八百零五：**不再在这里判总开关**——BGM 与破坏的两条开关无关
        //（"戴着 + 滑翔"就该响），闸门移到 DaYunPlayerHook.tick 内部（它自己判 mayBreak）。
        com.maidsmart.accessory.DaYunPlayerHook.tick(server);
        // 早期内部：建造传送机制已整体删除（suffocateCheck 救援传送同删）
    }

    /**
     * 手搓标记判断"已发过"，但实机日志显示同一存档 10:55 登录发一次、10:59 又登录
     * 又发一次（背包里确实多出书）——手搓 NBT 标记拦不住跨会话重发。现改为参照
     * 女仆框架《记忆中的幻想乡》的做法：用一个 minecraft:impossible 进度的完成状态当
     * "已领取"记录（由原版进度系统持久化），奖励走进度掉落表自动发放。
     * 具体见 com.maidsmart.FirstJoinGift（含老存档迁移：已拿过的人静默记账不重发）。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onPlayerLoggedIn(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) {
            return;
        }
        com.maidsmart.FirstJoinGift.onLogin(player);
        com.maidsmart.PromaidAdvancements.onLogin(player);
        // 早期内部五百八十四（issue #13）：登录补一次指标石状态同步——客户端那份镜像
        // 只在 S2C 到达时更新，而旧版全项目没有任何"进入世界时同步"的入口（syncTo 只在
        // 右击方块/右击女仆/建造收尾三处），于是"服务端会话已清空、客户端还以为锁着"
        // 会一直持续到下次 syncTo 为止 = 假死锁。
        com.maidsmart.build.IndexStoneNetworking.syncTo(player);
        // 早期内部一千〇六：登录补一份女仆放置方块的金色描边全量（断线重连不丢描边）
        com.maidsmart.task.PlacedMarkNetworking.pushSnapshot(player);
        // 多人下「配置以服务端为准」：登录推一次配置状态；再广播一遍刷新"是不是多人"
        // （LAN 里第二个人进来时它才变成多人，那一行开关要跟着出现）
        com.maidsmart.config.ConfigSyncNetworking.pushState(player);
        com.maidsmart.config.ConfigSyncNetworking.broadcast(player.level().getServer());
    }

    /** 有人下线时同样广播一次——"在线人数 > 1" 的判定要跟着回落。 */
    @net.neoforged.bus.api.SubscribeEvent
    public void onPlayerLoggedOut(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            // R1842：登出清升空状态，避免下次登录带着 levitation 落地；返回点保留。
            com.maidsmart.angel.AngelAltarPortal.onLogout(player);
            com.maidsmart.config.ConfigSyncNetworking.broadcast(player.level().getServer());
        }
    }

    /** 早期内部五百八十四（issue #13）：换维度同样补一次——跨维度后锁定格不在当前
     *  维度，客户端的红框/幽灵格会指向一个本维度不存在的坐标（看着像"锁在虚空上"）。 */
    @net.neoforged.bus.api.SubscribeEvent
    public void onPlayerChangedDimension(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            com.maidsmart.build.IndexStoneNetworking.syncTo(player);
            com.maidsmart.task.PlacedMarkNetworking.pushSnapshot(player); // 早期内部一千〇六：换维度补描边全量
        }
    }
    /**
     * 早期内部：注册指令 —— /maid_smart summon_builders &lt;数量&gt;（批量召唤建造女仆）
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onRegisterCommands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        com.maidsmart.command.MaidArmyCommand.register(event.getDispatcher());
        // 早期内部五百五十五：客户端重同步（修"服务端活着、客户端连实体都没有"）
        com.maidsmart.command.MaidResyncCommand.register(event.getDispatcher());
        // 早期内部六百七十三：仿创造飞行手动触发（/maid_smart freeflight_goto / freeflight_follow /
        // freeflight_enemy：坐标档与两个专用服务器验收入口）
        com.maidsmart.command.MaidFreeFlightGotoCommand.register(event.getDispatcher());
        // 早期内部七百一十八：诡厄巫法（召唤术外模）位移聚晶兼容——第三种飞行「外部持续推进」
        // （来源：社区 PR #26，本模组按自身架构收编其中的 召唤术外模 部分、剔掉与本事无关的
        //  存储外模 半截；命令入口 /maid_smart goety_* 与只读探针 goety_probe）
        com.maidsmart.command.MaidGoetyFlyCommand.register(event.getDispatcher());
        com.maidsmart.command.MaidGoetyProbeCommand.register(event.getDispatcher());
        // 实测 G-16：存储外模（存储外模）存储联动——产物回收 / 溢出入库 / 自动补货 / 缓存冲刷
        // （默认关：见 misc.bdStorage；命令入口 /maid_smart bd_*）
        com.maidsmart.command.MaidBdProbeCommand.register(event.getDispatcher());
        com.maidsmart.command.MaidBdRuleCommand.register(event.getDispatcher());
        // R1114：/set goal <x> <y> <z> [女仆] —— 玩家自己指定目标点（记进航图 + 直接让她飞过去）
        com.maidsmart.command.PatrolGoalCommand.register(event.getDispatcher());
        // 早期内部 巡逻航迹：/maid_smart broom_goto <x y z> [女仆]（照 freeflight_goto 口径）
        //   + broom_patrol status|off [女仆]（排查/解除）
        com.maidsmart.patrol.PatrolCommand.register(event.getDispatcher());
        // R1566：/maid_smart angel tp|leave —— 传送到天使身边 / 让本存档的天使离开
        registerAngelCommand(event.getDispatcher());
        // R1640：/maid_smart book chapter <1-12> [玩家] · book all [玩家]
        registerBookCommand(event.getDispatcher());
        // R1813：/maid_smart altar pos1|pos2|fill|clear|status —— 把封闭空腔填成玻璃
        com.maidsmart.command.MaidAltarSealCommand.register(event.getDispatcher());
    }

    /**
     * R1566：天使救援指令——tp 把执行者传到她身边（跨维度也认），leave 按送别演出请她离场
     * （战斗中提示先按 J 投降）。她全服只有一只，找不到就报错；就地扫描玩家所在维度，
     * 没有再扫其余维度。
     */

    /**
     * R1640：{@code /maid_smart book chapter <1-12> [玩家]} 与 {@code /maid_smart book all [玩家]}
     * ——直接发指定章节 / 全十二章合集。旧版只能 {@code /give} 空模板，到手还会被随机绑章。
     */
    private static void registerBookCommand(
            com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        var book = net.minecraft.commands.Commands.literal("book")
                .requires(src -> src.hasPermission(2));
        var chapter = net.minecraft.commands.Commands.argument("chapter",
                com.mojang.brigadier.arguments.IntegerArgumentType.integer(
                        1, com.maidsmart.ProMaidMod.NAMELESS_CHAPTER_COUNT))
                .executes(ctx -> giveChapter(ctx.getSource(),
                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "chapter"), null));
        chapter.then(net.minecraft.commands.Commands.argument("player",
                        net.minecraft.commands.arguments.EntityArgument.player())
                .executes(ctx -> giveChapter(ctx.getSource(),
                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "chapter"),
                        net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player"))));
        var all = net.minecraft.commands.Commands.literal("all")
                .executes(ctx -> giveVolume(ctx.getSource(), null));
        all.then(net.minecraft.commands.Commands.argument("player",
                        net.minecraft.commands.arguments.EntityArgument.player())
                .executes(ctx -> giveVolume(ctx.getSource(),
                        net.minecraft.commands.arguments.EntityArgument.getPlayer(ctx, "player"))));
        book.then(chapter).then(all);
        dispatcher.register(net.minecraft.commands.Commands.literal("maid_smart").then(book));
    }

    private static int giveChapter(net.minecraft.commands.CommandSourceStack src, int chapter,
                                   net.minecraft.server.level.ServerPlayer target) {
        net.minecraft.server.level.ServerPlayer player = target;
        if (player == null) {
            try {
                player = src.getPlayerOrException();
            } catch (Throwable t) {
                src.sendFailure(net.minecraft.network.chat.Component.literal(
                        "\u00a7c这条命令要由玩家执行，或在后面写上玩家名"));
                return 0;
            }
        }
        give(player, com.maidsmart.ProMaidMod.namelessChapterStack(chapter));
        String who = player.getName().getString();
        src.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                "\u00a7a已把《" + com.maidsmart.ProMaidMod.chapterTitle(chapter) + "》交给 " + who), false);
        return 1;
    }

    private static int giveVolume(net.minecraft.commands.CommandSourceStack src,
                                  net.minecraft.server.level.ServerPlayer target) {
        net.minecraft.server.level.ServerPlayer player = target;
        if (player == null) {
            try {
                player = src.getPlayerOrException();
            } catch (Throwable t) {
                src.sendFailure(net.minecraft.network.chat.Component.literal(
                        "\u00a7c这条命令要由玩家执行，或在后面写上玩家名"));
                return 0;
            }
        }
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        for (int i = 1; i <= com.maidsmart.ProMaidMod.NAMELESS_CHAPTER_COUNT; i++) {
            ids.add(i);
        }
        give(player, com.maidsmart.ProMaidMod.namelessVolumeStack(ids));
        String who = player.getName().getString();
        src.sendSuccess(() -> net.minecraft.network.chat.Component.literal(
                "\u00a7a已把《未知的书稿·合集》交给 " + who), false);
        return 1;
    }

    private static void give(net.minecraft.server.level.ServerPlayer player,
                             net.minecraft.world.item.ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(
                    player.level(), player.getX(), player.getY(), player.getZ(), stack));
        }
    }

    private static void registerAngelCommand(
            com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
        dispatcher.register(net.minecraft.commands.Commands.literal("maid_smart")
                .then(net.minecraft.commands.Commands.literal("angel")
                        .then(net.minecraft.commands.Commands.literal("tp")
                                .executes(ctx -> teleportToAngel(ctx.getSource())))
                        .then(net.minecraft.commands.Commands.literal("summon")
                                .executes(ctx -> summonAngel(ctx.getSource())))
                        .then(net.minecraft.commands.Commands.literal("leave")
                                .executes(ctx -> dismissAngel(ctx.getSource())))
                        .then(net.minecraft.commands.Commands.literal("restore")
                                .executes(ctx -> restoreAngel(ctx.getSource())))));
    }

    /** R1829：/maid_smart angel restore —— 殉道坛天使意外死亡/丢失后的保险恢复。 */
    private static int restoreAngel(net.minecraft.commands.CommandSourceStack source) {
        net.minecraft.server.level.ServerLevel level = source.getLevel();
        net.minecraft.server.level.ServerLevel overworld = level == null ? null
                : level.getServer().overworld();
        if (overworld == null
                || !com.maidsmart.angel.AngelAltar.enabledFor(overworld)
                || !com.maidsmart.angel.AngelAltar.restoreAngel(overworld)) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.cmdRestoreNoAltar"));
            return 0;
        }
        source.sendSuccess(() -> net.minecraft.network.chat.Component.translatable(
                "chat.maid_smart.angel.cmdRestored"), false);
        return 1;
    }

    private static com.maidsmart.angel.EntityBulletAngel findAngel(
            net.minecraft.server.level.ServerPlayer player) {
        // R1600：全域寻回——已加载实体全维度扫描 + 寻回档案同步加载区块按 UUID 找回；
        // 刷怪蛋、/angel summon、/angel tp 共用这一条链，64/128 的找回死区不复存在
        return com.maidsmart.angel.EntityBulletAngel.findAnyAngel(player.level());
    }

    private static int teleportToAngel(net.minecraft.commands.CommandSourceStack source) {
        if (!(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.cmdPlayerOnly"));
            return 0;
        }
        com.maidsmart.angel.EntityBulletAngel angel = findAngel(player);
        if (angel == null) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.cmdNoAngel"));
            return 0;
        }
        // R1840：殉道坛天使存在时，只允许 restore；tp/summon/leave 一律不生效
        if (angel.isAltarAnchored()) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.altarOnlyRestore"));
            return 0;
        }
        if (angel.level() instanceof net.minecraft.server.level.ServerLevel level) {
            player.teleportTo(level, angel.getX(), angel.getY(), angel.getZ(),
                    angel.getYRot(), angel.getXRot());
        }
        return 1;
    }

    /** R1575：/maid_smart angel summon —— 把天使叫到执行者身边（跨维度也认）。 */
    private static int summonAngel(net.minecraft.commands.CommandSourceStack source) {
        if (!(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.cmdPlayerOnly"));
            return 0;
        }
        com.maidsmart.angel.EntityBulletAngel angel = findAngel(player);
        if (angel == null) {
            // R1840：坛存在但没有天使时，也不允许 summon 重新生成，只提示走 restore
            boolean altarWorld = player.level()
                    instanceof net.minecraft.server.level.ServerLevel sl
                    && com.maidsmart.angel.AngelAltar.enabledFor(sl);
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    altarWorld ? "chat.maid_smart.angel.altarOnlyRestore"
                            : "chat.maid_smart.angel.cmdNoAngel"));
            return 0;
        }
        if (angel.isAltarAnchored()) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.altarOnlyRestore"));
            return 0;
        }
        if (angel.isDying() || angel.isFarewell() || angel.isLeaving() || angel.isReviving()) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.cmdBusy"));
            return 0;
        }
        angel.summonTo(player);
        return 1;
    }

    private static int dismissAngel(net.minecraft.commands.CommandSourceStack source) {
        if (!(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.cmdPlayerOnly"));
            return 0;
        }
        com.maidsmart.angel.EntityBulletAngel angel = findAngel(player);
        if (angel == null) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.cmdNoAngel"));
            return 0;
        }
        // 殉道坛天使不会离开世界：/leave 不生效，只允许 restore
        if (angel.isAltarAnchored()) {
            source.sendFailure(net.minecraft.network.chat.Component.translatable(
                    "chat.maid_smart.angel.altarOnlyRestore"));
            return 0;
        }
        // R1592：战斗中也能清掉——先收手（回 0 态、收领域），再走送别
        if (angel.forceFarewell(player)) {
            return 1;
        }
        source.sendFailure(net.minecraft.network.chat.Component.translatable(
                "chat.maid_smart.angel.cmdBusy"));
        return 0;
    }


    /**
     * 重放。根因：魂符收进再放出，persistentData（含"本段已应用"去抖键）随魂符保存，
     * 同段内放出后去抖命中 → 调度器跳过 = "魂符收放后排班没切换"。入世界即清去抖键
     * 并立即按当前时段应用一次（模式/任务/在家锚点全部重放——SchedulePos 锚点随 实体 NBT 保存，不会在放出位置错误重锚）。未开排班/总开关关闭零成本。
     */
    /**
     * 【为什么要记】法术模组的 `MaidSpellEventHandler.onEntityLeaveLevel` 会在"该释放 区块加载"那类移除原因下，**发通知让客户端删掉她的实体**；而它自己的"客户端实体 恢复"只对带锚核的女仆生效。没带锚核的女仆被删掉后若又被加回同一个 level，原版 追踪表未必再发一次生成包 → 表现就是"服务端还活着、客户端永远没有她"（重启游戏 才会回来）。这一行日志是排查该现象的第一现场：出现"客户端看不见她"时，先看这里 有没有同一时刻的离场记录与移除原因。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onMaidLeaveLevel(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()
                || !(event.getEntity() instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid)) {
            return;
        }
        try {
            // 早期内部六百九十七：带上实体网络 id——它与"入世界/重同步"那几行的 id 对起来，
            // 就能一眼看出"离场的是刚复活进来的那一只，还是旧的那一只"（幽灵状态的正主）。
            com.maidsmart.tool.PromaidLog.log("离场", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 离开世界（id " + maid.getId() + "，reason=" + maid.getRemovalReason()
                    + "，维度=" + maid.level().dimension().location() + "）");
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel) {
                com.maidsmart.tool.PromaidLog.log("天使离场", "reason=" + maid.getRemovalReason()
                        + " phase=" + angel.getPhase().index() + " rev=" + angel.isReviving()
                        + " dying=" + angel.isDying() + " 栈="
                        + com.maidsmart.angel.AngelUnwindHeal.stack());
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
        // 魂符收人 / 死亡 / 区块卸载：行为收尾不一定会执行，静态表按 UUID 残留。
        // 统一在离场清一次，避免放出后 UUID 相同却被旧状态判成"仍在空战接管"而原地不动。
        clearCombatStateOnTransition(maid,
                maid.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.DISCARDED
                        || maid.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        // 【R1121】收放魂符 / 死亡 = 这一趟「飞过去」到此为止（玩家口径）。区块卸载不清：
        // 她重新加载后应当继续飞向原来的目标。
        if (maid.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.DISCARDED
                || maid.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.KILLED) {
            com.maidsmart.patrol.MaidTravelTarget.cancel(maid, "魂符收回或死亡");
        }
        // 早期内部五百五十七：**离场也登记一次补包**。
        // 【为什么】实测现场：她飞在离主人上千格处（-1184, 115, 96）时客户端实体丢失，
        // 手动 resync 一次即恢复——服务端始终在追踪，是客户端被"通知删除"后没人补回。
        // 触发者就是上面这条离场链路（法术模组对**没带锚核**的女仆"只删不补"）。
        // 若她随后又被加回同一个 level，"重新入世界"那一枪未必打得到（实测兜底后
        // 出现频率下降了，但没归零）；离场这一枪把窗口两头都盖住：
        // 队列按 UUID 在全部维度里找她，只有"她还活着 + 主人同维度"时才真的补包。
        com.maidsmart.command.MaidResyncCommand.scheduleAutoResync(maid);
        // 收魂 / 死亡 / 换维度：排班表那条远程配置会话静默作废（否则她会报"没能打开"）
        com.maidsmart.schedule.RemoteMaidGui.cancelForMaid(maid.getUUID());
        // 收魂/区块卸载：静态占用表里不再替她"预留"炉子/酿造台（放出后重新扫）。
        com.maidsmart.task.MaidCookBehavior.forgetStation(maid.getUUID());
        com.maidsmart.task.MaidBrewBehavior.forgetStation(maid.getUUID());
        // 早期内部六百九十八【幽灵建模的第二道门】：**她活着**却离场 = 这不是死亡，是区块被拆
        // （reason=null 那一档：区块掉出 entity-ticking / 被卸载）。原版这一刻会给客户端
        // 发一次删包（ChunkMap.removeEntity），而"新实体不补包"（早期内部五百九十六）又拦着
        // 我们按 id 分流去补 —— 结果就是"服务端还活着、客户端永远没有她"。
        // 这里对**存活**离场直接登记一次强制补包（三枪，绕开 596 的 id 分流）；队列自己会
        // 顺延到"她又能被找到 + 主人同维度"那一拍再打，所以早登记不算浪费。
        if (maid.isAlive()) {
            com.maidsmart.command.MaidResyncCommand.scheduleForcedResync(maid);
        }
    }

    /**
     * 清理飞行/长矛链路的静态表。女仆被 discard（魂符收人、死亡、跨维度）时行为 stop()
     * 不保证执行；魂符放出后 UUID 不变，残留的 ACTIVE/STATES 会让通用空袭、战术走位、
     * 长矛冲锋一直以为"独立链路还在接管"，表现就是原地不动。
     * full=true 也清目标/寻路；区块卸载走 pauseRound，保留烟花冷却。
     */
    private static void clearCombatStateOnTransition(
            com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid, boolean full) {
        try {
            java.util.UUID id = maid.getUUID();
            com.maidsmart.combat.SpearAirRaidBehavior.forget(id);
            com.maidsmart.combat.SpearAttackBehavior.forget(id);
            // 重锤跃起状态同样是按 UUID 存的静态表：空中/跃起中死亡或收魂时行为走不到
            // stop()，残留的 LEAPING 会让复活后的女仆永远不再触发猛击（连诊断都不打）。
            com.maidsmart.combat.MaidMaceSmashBehavior.forget(id);
            if (full) {
                com.maidsmart.combat.MaidFlightCombatBehavior.forget(id);
                com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, null);
                maid.getBrain().eraseMemory(
                        net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET);
                maid.getNavigation().stop();
            } else {
                com.maidsmart.combat.MaidFlightCombatBehavior.pauseRound(id);
            }
            com.maidsmart.combat.MaidRiptideBoost.clear(maid);
            com.maidsmart.combat.MaidSelfPropelledWings.clear(maid);
            com.maidsmart.combat.SpearCoreCompat.stopCharge(maid);
            com.maidsmart.combat.MaidFlightKit.setGliding(maid, false);
            com.maidsmart.combat.MaidFlightKit.forgetClimbSpellCache(id);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
    }

    /**
     * R1686：女仆正在跑别家模组的攻击任务（IAttackTask 且命名空间不是本模组/女仆框架）时，
     * 我方战斗战术一律不介入——把战斗完全交回那个模组的任务。
     * 枪械模式属于女仆框架本体（touhou_little_maid 命名空间），仍允许叠加我方战术。
     */
    public static boolean combatTacticsAllowed(EntityMaid maid) {
        if (maid == null) {
            return true;
        }
        try {
            Object task = maid.getTask();
            if (!(task instanceof com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask)) {
                return true;
            }
            net.minecraft.resources.ResourceLocation uid =
                    ((com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask) task).getUid();
            if (uid == null) {
                return true;
            }
            String ns = uid.getNamespace();
            return "maid_smart".equals(ns) || "touhou_little_maid".equals(ns);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("ProMaidExtension.combatTacticsAllowed", t);
            return true;
        }
    }

    /** R1719：装备离身诊断限频表（女仆 UUID → 上次记录毫秒） */
    private static final java.util.Map<java.util.UUID, Long> EQUIP_WATCH_CD =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * R1719：装备离身只做诊断，**绝不补物品**。
     * <p>旧版在这里「离身 1.5 秒、四处查不到」就补一件。查不到不等于丢了：收纳袋、精妙背包、
     * 压缩盒这类把内容存在物品 NBT/组件里的容器，在普通槽位比对里永远「查无」——玩家把它们装进去，
     * 1.5 秒后就凭空多一件，取一次补一次，可以无限刷。既然「取走」这一侧任何外部模组都能瞬间
     * 完成，这条路就堵不住，所以整段补回撤掉：物品按原版行为，搬去哪儿就是哪儿。这里只留日志。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onMaidEquipmentLeave(
            net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.MISC_EQUIP_RESCUE.get()) {
            return; // 关 = 连日志也不记
        }
        try {
            if (!(event.getEntity()
                    instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid)
                    || maid.level().isClientSide()) {
                return;
            }
            if (!maidGuiOpen(maid)) {
                return; // 只记录「玩家开着她界面时」的离身；桌面外的正常搬运不打日志
            }
            net.minecraft.world.item.ItemStack from = event.getFrom();
            if (from.isEmpty() || !event.getTo().isEmpty()) {
                return; // 只处理"槽位被清空"
            }
            long now = System.currentTimeMillis();
            Long last = EQUIP_WATCH_CD.get(maid.getUUID());
            if (last != null && now - last < 1500L) {
                return; // 同一只女仆 1.5 秒只记一条
            }
            EQUIP_WATCH_CD.put(maid.getUUID(), now);
            StringBuilder inv = new StringBuilder();
            for (int i = 0; i < maid.getMaidInv().getSlots(); i++) {
                net.minecraft.world.item.ItemStack st = maid.getMaidInv().getStackInSlot(i);
                if (!st.isEmpty()) {
                    inv.append(i).append(':').append(st.getCount()).append('x')
                            .append(st.getItem()).append(' ');
                }
            }
            StackTraceElement[] stack = new Throwable().getStackTrace();
            StringBuilder frames = new StringBuilder();
            for (int i = 0; i < stack.length && i < 8; i++) {
                frames.append("\n    at ").append(stack[i]);
            }
            com.maidsmart.tool.PromaidLog.log("装备离开", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 槽=" + event.getSlot() + " 失去 " + from.getCount() + "x" + from.getItem()
                    + " | 她背包[" + inv + "] 头=" + short0(maid.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD))
                    + " 主手=" + short0(maid.getMainHandItem())
                    + " | 只诊断、不补回 | 调用栈：" + frames);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
    }

    private static String short0(net.minecraft.world.item.ItemStack st) {
        return st.isEmpty() ? "空" : (st.getCount() + "x" + st.getItem());
    }

    /** R1686：当前是否有玩家正开着她这只女仆的界面（女仆容器）——诊断只在这个场景下记录。 */
    private static boolean maidGuiOpen(EntityMaid maid) {
        try {
            if (maid == null || !(maid.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
                return false;
            }
            net.minecraft.server.MinecraftServer server = sl.getServer();
            if (server == null) {
                return false;
            }
            for (net.minecraft.server.level.ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p.containerMenu
                        instanceof com.github.tartaricacid.touhoulittlemaid.inventory.container.AbstractMaidContainer mc
                        && mc.getMaid() == maid) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
        return false;
    }

    @net.neoforged.bus.api.SubscribeEvent
    public void onMaidJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()
                || !(event.getEntity() instanceof com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid maid)) {
            return; // 只服务端处理女仆
        }
        // 魂符放出 / 死亡重生 / 区块重载：先清掉上一世残留的飞行与长矛静态状态，
        // 再让排班/任务重新接管。旧版漏了这一步，放出后会卡在原地。
        clearCombatStateOnTransition(maid, true);
        // 魂符放出/区块重载：烧制/酿造解绑一次旧工位、重新扫台（避免一直抱着
        // 收魂前的熔炉，看不见旁边新放的高炉）。
        com.maidsmart.task.MaidWorkTags.bumpStationGen(maid);
        com.maidsmart.task.MaidWorkTags.setStationLock(maid, false);
        com.maidsmart.task.MaidCookBehavior.forgetStation(maid.getUUID());
        com.maidsmart.task.MaidBrewBehavior.forgetStation(maid.getUUID());
        // 早期内部五百五十六：入世界 → 延迟给主人补一次实体包（治"客户端实体丢失"）
        com.maidsmart.command.MaidResyncCommand.scheduleAutoResync(maid);
        // 早期内部五百七十六：入世界第一拍法术数据可能还没就绪 —— 清掉位移法术的书单缓存，
        // 下一拍重新问一次（配合 notifyNotReady 的 0.5 秒静默，治"刚放出来就报缺件"）
        com.maidsmart.combat.MaidFlightKit.forgetClimbSpellCache(maid.getUUID());
        try {
            if (com.maidsmart.schedule.ScheduleData.isOn(maid)
                    && com.maidsmart.config.MaidSmartConfig.MISC_SCHEDULE_ENABLED.get()
                    && maid.level() instanceof net.minecraft.server.level.ServerLevel sl) {
                com.maidsmart.schedule.ScheduleManager.clearAppliedForJoin(maid);
                com.maidsmart.schedule.ScheduleManager.applyNow(maid, sl);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
        // 【早期内部六百七十五】武装拴绳：女仆重新入世界（魂符放出的**最后一步** / 区块重载 / 跨维度）
        //  —— 他还挂在她身上就把链路当场重建，否则把残留的金色描边标记与拴绳键清掉。
        //
        //
        //  （事件链的最末）而不是魂符自己的流程里，正是因为"最后一步最安全"。
        com.maidsmart.combat.GunnerTetherManager.onMaidJoin(maid);
        // 早期内部一千〇一十一：入世界第一拍就补一次「最后位置 + 跟随票」——旧版要等每 5 秒
        // 一次的全量 tick；这 5 秒里主人若被命令瞬移走，她的区块会先卸载（EntityLeaveLevel
        // reason=null），随后既不在实体表里、一键集合又只能靠可能过期的 LAST_SEEN 召回
        // （实测「女仆突然彻底消失」）。tick 本身是幂等的，重复调用无害。
        try {
            com.maidsmart.follow.MaidChunkLoadManager.tick(maid.level().getServer());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ProMaidExtension", ignored);
        }
    }

    /**
     * R1720：手稿 / 合订本落地即无敌——对齐女仆框架魂符的口径（它给掉落的魂符实体
     * 打 setInvulnerable）：岩浆、火焰、爆炸、仙人掌都毁不掉；拾取不是伤害，不受影响。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onBookItemJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()
                || !(event.getEntity() instanceof net.minecraft.world.entity.item.ItemEntity item)) {
            return;
        }
        net.minecraft.world.item.ItemStack stack = item.getItem();
        if (stack.getItem() != com.maidsmart.ProMaidMod.NAMELESS_CHAPTER.get()
                && stack.getItem() != com.maidsmart.ProMaidMod.NAMELESS_VOLUME.get()) {
            return;
        }
        if (!item.isInvulnerable()) {
            item.setInvulnerable(true);
        }
    }

    /**
     * 早期内部：经验球归属（借鉴 maidmining）——8 格内有玩家 → 让原版（玩家优先）；
     * 否则 24 格内最近挖矿女仆直接吸收经验并取消生成（治"女仆挖矿 + 玩家同区双倍经验"）。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onOrbJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.MISC_ORB_JOIN.get()) {
            return; // 早期内部八百五十九：关 = 回原版（经验球不会被她自动吸收）
        }
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof net.minecraft.world.entity.ExperienceOrb orb)) {
            return;
        }
        net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) event.getLevel();
        // 8 格内有玩家 → 原版行为（玩家优先吸收）
        net.minecraft.world.entity.player.Player near = level.getEntitiesOfClass(
                        net.minecraft.world.entity.player.Player.class, orb.getBoundingBox().inflate(8.0))
                .stream().findFirst().orElse(null);
        if (near != null) {
            return;
        }
        // 24 格内最近挖矿女仆 → 直接吸收（女仆框架 pickupXPOrb），取消生成
        com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid best = null;
        double bestDist = Double.MAX_VALUE;
        for (com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid m
                : level.getEntitiesOfClass(com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid.class,
                orb.getBoundingBox().inflate(24.0))) {
            if (m.getTask() == null || !MaidMineTask.UID.equals(m.getTask().getUid())) {
                continue;
            }
            double d = m.position().distanceTo(orb.position());
            if (d < bestDist) {
                bestDist = d;
                best = m;
            }
        }
        if (best != null) {
            best.pickupXPOrb(orb);
            event.setCanceled(true);
        }
    }

    /**
     * 界面改成箱子式取放之后，玩家可能「把一叠东西挂在鼠标上」就出事：死掉、
     * 被传送、客户端崩了、直接退游戏。这一叠的真身在服务端（见
     * {@code CompressionBoxService.CARRIES}，客户端自己记账等于送物品），所以必须有
     * 不依赖客户端配合的归还点：
     * <ul>
     *   <li><b>每 tick 对一次账</b>：那只手里已经不是压缩盒（换手/被拿走/丢出去/死了 背包被清）→ 把手上的东西放回背包，装不下掉在脚边；</li> <li><b>掉线</b>：同上（掉线那一刻背包还在，能塞回去）。</li> </ul> 两处都只做一件事：{@code returnCarry}。**任何路径都不许把它弄丢**—— 界面那条路（ESC / 关界面发的 CARRY_DROP）只是快一步，这两道才是保底。 【1.21 那边的写法不同】NeoForge 的 tick 事件是 {@code PlayerTickEvent.Post} （1.20.1 那棵是 {@code TickEvent.PlayerTickEvent} + Phase.END，同一个时机）。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public void onPlayerTickBoxCarry(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
            com.maidsmart.box.CompressionBoxService.tickPlayer(sp);
        }
    }

    /** issue #40：旧版自动收符可能留下"快照为空"的废符，释放时 女仆框架 读 Owner 崩客户端。
     *  每 100 tick 扫一次背包，把这类符还原成空魂符——见
     *  {@link com.maidsmart.combat.MaidSoulSpellGuard#sweepBrokenSlabs} */
    @net.neoforged.bus.api.SubscribeEvent
    public void onPlayerTickSoulSlabSanity(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
            com.maidsmart.combat.MaidSoulSpellGuard.sweepBrokenSlabs(sp);
        }
    }

    /** 见 {@link #onPlayerTickBoxCarry}：掉线也要把鼠标上那一叠还回去 */
    @net.neoforged.bus.api.SubscribeEvent
    public void onPlayerLoggedOutBoxCarry(
            net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
            com.maidsmart.box.CompressionBoxService.returnCarry(sp);
        }
    }

    @Override
    public void registerAITool(ToolRegister register) {
        register.register(new com.maidsmart.tool.GatedTool<>(new SmartMoveToTool()));
        register.register(new com.maidsmart.tool.GatedTool<>(new SmartGiveItemTool()));
        register.register(new com.maidsmart.tool.GatedTool<>(new SmartPickupTool()));
        register.register(new com.maidsmart.tool.GatedTool<>(new SmartReportTool()));
        // 早期内部：战斗指挥（"去打那只怪/攻击最近的怪/帮我打它"——切攻击任务+锁目标）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.SmartAttackTool()));
        register.register(new com.maidsmart.tool.GatedTool<>(new SmartBuildTool()));
        register.register(new com.maidsmart.tool.GatedTool<>(new SmartBuildListTool()));
        // 早期内部：AI 画蓝图（子 Agent 设计器）——玩家对话描述 → 子 LLM 设计 → 存手册 → 正常建造
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.build.SmartDesignTool()));
        // 早期内部：AI 记忆检索工具（LLM 对话中按需调用）
        register.register(new com.maidsmart.tool.GatedTool<>(new QueryMemoryTool(),
                m -> AiMemoryManager.isEnabled(m)));
        // 早期内部：LLM 主动写记忆工具（"记住…"当场写，与被动提取互补）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.memory.RememberTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_REMEMBER.get()));
        // 早期内部：工作笔记工具（跨对话任务状态，临时可覆盖）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.memory.WorkingNoteTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_WORKING_NOTE.get()));
        // 多级记忆索引查询工具（移植自 法术类 query_memory_index：日/3日/周/月
        // 日记式摘要，先列跨度再查内容，前缀和式逐步缩小时间范围）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.memory.QueryMemoryIndexTool(),
                m -> AiMemoryManager.isEnabled(m)
                        && com.maidsmart.config.MaidSmartConfig.MEMORY_INDEX_ENABLE.get()));
        // 早期内部：帮主人做事的"双手"工具——合成 / 放方块（让 AI 女仆有玩家能力）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.SmartCraftTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_CRAFT.get()));
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.SmartPlaceTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_PLACE.get()));
        // 早期内部：感知查询工具（先查后做——look_around/terrain/build_site/inspect/scanblock/scanentity）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.dialogue.PerceptionQueryTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_PERCEPTION.get()));
        // 早期内部：启动预热加载 WorldProbe——LLM 工具在异步线程首次访问该类时
        // ModuleClassLoader 偶发 ClassNotFoundException（实测"让女仆帮忙填坑"对话
        // 报 Async tool execution failed: NoClassDefFoundError: WorldProbe，jar 里
        // 类文件完整、URLClassLoader 可加载）；启动时在主线程强制加载一次，进入
        // 模块缓存后异步调用即可复用；若仍失败日志会暴露真实原因
        try {
            Class.forName("com.maidsmart.dialogue.WorldProbe");
            org.slf4j.LoggerFactory.getLogger(ProMaidExtension.class)
                    .info("WorldProbe preloaded OK");
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(ProMaidExtension.class)
                    .warn("WorldProbe preload failed: {}", t.toString());
        }
        // 早期内部：工作清单工具（query_todo/build_need——任务计划与材料缺口查询闭环）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.dialogue.WorkListTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_WORK_LIST.get()));
        // 早期内部：查看主人物品栏工具（确认/获得主人背包里有什么——只读查询）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.OwnerInventoryTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_OWNER_INVENTORY.get()));
        // 早期内部五百七十八【指挥三件套 + 自检】：让模型真正能"换模式 / 起飞 / 定工位 /
        // 查能不能干"。此前 LLM 只能打怪（smart_attack 顺手切攻击任务），别的模式够不到：
        //   smart_switch_task —— 切换任意任务（女仆框架 原生 + 本模组，支持中文别名，认不出就回可用列表）
        //   smart_air_raid    —— 起飞空袭（近战/远程 + 锁目标 + 缺件回报）/ 停止空袭落地
        //   smart_work_area   —— 设工作区并驻守 / 解除驻守跟随（写的就是 女仆框架 那份 SchedulePos）
        //   smart_readiness   —— 只读自检（空袭三件套、弹药、驻守、排班、锚点、血量）
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.SwitchTaskTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_SWITCH_TASK.get()));
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.AirRaidTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_AIR_RAID.get()));
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.WorkAreaTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_WORK_AREA.get()));
        register.register(new com.maidsmart.tool.GatedTool<>(new com.maidsmart.tool.ReadinessTool(),
                m -> com.maidsmart.config.MaidSmartConfig.TOOL_READINESS.get()));
    }

    @Override
    public void addMaidTask(TaskManager manager) {
        manager.add(new MaidMineTask());
        manager.add(new MaidCookTask());
        manager.add(new MaidBrewTask());
        manager.add(new MaidBuildTask());
        // 早期内部：指标石一次性临时建造任务（隐藏任务——不出现在任务面板，
        // 只由 IndexStoneService 在玩家绑定女仆时临时指派，完成后还原原任务）
        manager.add(new com.maidsmart.build.IndexStoneBuildTask());
        // 早期内部：伐木任务（克隆挖矿架构——木材表/斧判定/树叶放行视线/连锁砍整棵树）
        manager.add(new MaidWoodTask());
        // 早期内部三百一十一：宰杀任务（5×5 同种牲畜超阈值 → 每 3 秒随机宰杀一只）
        manager.add(new MaidSlaughterTask());
        // 早期内部（1.21.1）：飞行作战——鞘翅 + 重锤 + 烟花三件齐备才激活的新作战模式，
        // 不响应自主切换（AutoCombatSwitch.buildPools 按 UID 显式排除）
        manager.add(new com.maidsmart.combat.MaidFlightCombatTask());
    // 早期内部：飞行远战（空中盘旋如幻翼 + 每 5 秒补烟花 + 手持远程武器开火）
    manager.add(new com.maidsmart.combat.MaidFlightRangedTask());
    // 早期内部：扫帚模式（骑 女仆框架 的扫帚实体飞起来 + 远程武器开火 + 平时悬停跟随主人）——
    // 同样不响应自主切换（AutoCombatPools 按 UID 显式排除），只有玩家手动指定 / 指令切换才进
    manager.add(new com.maidsmart.combat.MaidBroomTask());
    // 【R1259】长矛战斗（独立任务）：走 长矛外模 的 SpearUseGoal 三态，和「攻击」彻底分开
    manager.add(new com.maidsmart.combat.MaidSpearTask());
    }

    /**
     * 早期内部八百零四：把「大运」登记成女仆饰品。
     *
     * <p>她饰品栏里放了「大运」→ 女仆框架 的 {@code 女仆基类.tick()} 每 tick 调
     * {@code IMaidBauble.onTick} → {@link com.maidsmart.accessory.DaYunBauble} 判「是否空袭模式 + 是否
     * 真在滑翔」后开路。**只登记，不碰任何原版饰品逻辑**——没放过这件饰品的女仆零影响。
     */
    @Override
    public void bindMaidBauble(com.github.tartaricacid.touhoulittlemaid.item.bauble
            .BaubleManager manager) {
        manager.bind(ProMaidMod.DA_YUN, new com.maidsmart.accessory.DaYunBauble());
    }

    @Override
    public void registerTaskData(TaskDataRegister register) {
        BuildPlan.KEY = register.register(BuildPlan.KEY_ID, BuildPlan.CODEC);
        // 早期内部：AI 记忆 per-maid 开关改用 Forge persistentData（AiMemoryManager）——
        // 原 TaskData 注册（Codec.BOOL 编成 ByteTag）会被 女仆框架 同步（TaskDataRegister
        // writeSyncData）强转 CompoundTag 崩溃。不再注册。
    }

    @Override
    public void registerAIMaidContext(GameContextRegister register) {
        // 早期内部：AI 记忆投影（相关记忆/今日回顾/主人画像；详细检索走 query_memory 工具）
        register.registerCategory("ai_memory", "AI long-term memory of the maid", true);
        register.registerContext("ai_memory", new AiMemoryContext());
        // 早期内部：PAD 情绪层（愉悦/唤醒/支配 + 亲密/冲突/思念 + 修复债务）
        register.registerCategory("ai_affect", "Current emotional state of the maid", true);
        register.registerContext("ai_affect", new com.maidsmart.affect.AffectManager.AffectContext());
        // 早期内部：工作清单（跨轮任务计划投影——LLM 知道自己"在做什么/下一步做什么"）
        register.registerCategory("ai_worklist", "Current task plan of the maid", true);
        register.registerContext("ai_worklist", new com.maidsmart.dialogue.WorkListContext());
    }

    @Override
    public void addExtraMaidBrain(ExtraMaidBrainManager manager) {
        manager.addExtraMaidBrain(new IExtraMaidBrain() {
            /** 早期内部：getCoreBehaviors 消费诊断（只打第一条）——被调用 = 女仆框架
             *  女仆 Brain 构建时确实取了我们注册的 core 行为列表 */
            private boolean coreLogged = false;

            @Override
            public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> getCoreBehaviors() {
                // 早期内部 诊断：Brain 构建消费注册表（女仆生成/脑重建时调用）
                if (!this.coreLogged) {
                    this.coreLogged = true;
                    org.slf4j.Logger log = com.mojang.logging.LogUtils.getLogger();
                    log.info("extra-core registered: SelfPreservation=250 WaterClutch=240 "
                            + "MaceSmash=235 CombatTactics=230 " + "SpearCharge=236 SpearAirRaid=237 "
                            + "ToolAutoEquip=200 AidOwner=190 Torch=185 Shield=180 "
                            + "FlightFollow=246");
                }
                // 自保：core 行为（任何 activity 都运行）。
                // 优先级 250 > 女仆框架 全部行为（core 最高 99：ClearSleep；跟随=3；Panic/Await=1），
                // 保证自保压过战斗/任务/跟随/待命/睡觉/恐慌一切状态，且不会被任何行为抢占。
                // 早期内部：落地水（优先级 240，低于自保 250）——被动技能，不进自保状态，
                // 有水桶+坠落时自动放水缓冲，与自保互不干扰。
                // 早期内部：任务工具自动装备（攻击/弓/弩/三叉戟/挖矿）——canUse 里
                // 换完即停、不占行为槽；优先级低于自保/落地水、高于施工区避让
                return List.of(
                        Pair.of(250, new SelfPreservationBehavior()),
                        // 早期内部六百〇八【飞行跟随】：主人飞远了、她包里有鞘翅+烟花、
                        // 中间没方块挡着 → 背上鞘翅追过去（作者口径"跟空袭起飞一样，target=主人"）。
                        // 卡在 246——**刚好压过搭路（245）**：这就是需求里"在判定使用搭路时"的那个点，
                        // 条件不满足本行为压根不启动，搭路一字不动。默认关（flightFollow.enabled）。
                        Pair.of(246, new com.maidsmart.combat.MaidFlightFollowBehavior()),
                        // 早期内部：搭路（主人在上方时垫方块靠近，默认关）——低于自保、
                        // 高于落地水/战术：搭路条件本身排除威胁/自保，不与战斗抢移动
                        Pair.of(245, new com.maidsmart.task.BridgeUpBehavior()),
                        Pair.of(240, new com.maidsmart.combat.WaterClutchBehavior()),
                        // 早期内部五百三十四：激流三叉戟旋转突进（攻击模式 / 近战空袭 + 主手激流三叉戟）——
                        // 低于落地水（240）、高于战术（230）：突进本身是一次"贴脸手段"，
                        // 命中判定由 MaidSpinAttackTouchMixin 补（原版 doAutoAttackOnTouch 对非玩家是空实现）
                        Pair.of(235, new com.maidsmart.combat.MaidTridentSpinBehavior()),
                        // 早期内部（1.21.1 专属）：重锤猛击——持重锤贴近目标跳起下落猛砸
                        // （参考 vanilla_mob_remake 僵尸用重锤）；高于战术，跃起期间战术让位；
                        // 落地缓冲改由本行为在【猛击结算后】请求 WaterClutchBehavior 强放
                        // 一格水/雪（重锤专属落地水，早期内部四百四十二）
                        Pair.of(235, new com.maidsmart.combat.MaidMaceSmashBehavior()),
                        // 早期内部一千〇一十八：攻击模式长矛持续冲锋——高于战术（230），
                        // 追击/后撤的直连导航由它独占；那一记平A由近战 mixin 整记吞掉。
                        Pair.of(236, new com.maidsmart.combat.SpearAttackBehavior()),
                        // 【R1080】鞘翅长矛：先按通用近战空袭起飞，0.5 秒后切换幻翼状态机
                        // （环绕 → 俯冲 → 长矛冲锋 → 惯性平飞 1 秒 → 循环）。高于战术（230）。
                        Pair.of(237, new com.maidsmart.combat.SpearAirRaidBehavior()),
                        // 早期内部：单兵作战战术（PVP 式走位/拉扯/距离控制）——低于自保/落地水，
                        // 高于自动装备/施工区避让；Brain 1.20.1 无高优先级阻断，不影响 WORK 战斗行为
                        Pair.of(230, new com.maidsmart.combat.MaidCombatTacticsBehavior()),
                        Pair.of(200, new com.maidsmart.task.MaidToolAutoEquipBehavior()),
                        // 早期内部：玩家贴身辅助（被动技能，非工作状态）——低于自动装备/
                        // 战斗/自保，高于施工区避让；自动喂食治疗主人 / 黑暗插火把 / 共享盾牌
                        Pair.of(190, new com.maidsmart.combat.MaidAidOwnerBehavior()),
                        // 【R1252】姐妹/友军支援单独一档：排在自己喝药（250）之后
                        Pair.of(255, new com.maidsmart.combat.MaidAidOwnerBehavior(false)),
                        Pair.of(185, new com.maidsmart.combat.MaidTorchPlacerBehavior()),
                        // 早期内部【防刷怪：发现刷怪笼就插火把】——比被动插火把（185）高一位：
                        // 落在这一格上（她发现刷怪笼会先过去把它按哑，再回去
                        // 干自己的活）。比自动装备（200）低、比战斗/自保那一群更低——打架和逃命
                        // 永远排在插火把前面。开关 combat.spawnerTorch.enable，半径同板块可配。
                        Pair.of(186, new com.maidsmart.combat.MaidSpawnerTorchBehavior()),
                        Pair.of(180, new com.maidsmart.combat.MaidShieldShareBehavior()),
                        // 早期内部一百八十三：空闲散步（反馈："增加女仆散步的频率和速度"）
                        //——低于 女仆框架 core 最高 99 与上面全部行为，只在真正空闲时生效
                        Pair.of(50, new com.maidsmart.task.MaidStrollBehavior()),
                        // 早期内部四百一十：排班贴身气泡（情绪价值彩蛋）——主人靠近
                        // 排班中的女仆时冒一句贴身对话（30 条池，30 秒/只 CD）；战斗/自保/
                        // 睡觉/坐骑中豁免，限频由 ChatBubbleLimitMixin 全局兜底
                        Pair.of(48, new com.maidsmart.task.ScheduleBubbleBehavior())
                        // 早期内部：施工区避让已删除——自保 antiSuffocate 每 tick 防窒息
                        // 兜底后，"非建造女仆接近施工区会逃离"没有存在意义
                        //（原 Pair.of(150, new BuildAreaAvoidBehavior())）
                );
            }

            /**
             * 早期内部四百一十八：床铺互通·方向一（反馈："让女仆床和玩家床的代码互通。
             * 女仆和玩家可以互相使用对方的床"）。
             *
             * REST 活动注册（女仆框架 自带 睡觉任务=5、随机散步=20）：优先级 6 排在
             * 女仆框架 女仆床行为之后——女仆床优先，没有可用女仆床时才睡原版床。
             */
            @Override
            public List<Pair<Integer, BehaviorControl<? super EntityMaid>>> getRestBehaviors() {
                return List.of(
                        Pair.of(6, new com.maidsmart.task.MaidBedInteropBehavior())
                );
            }
        });
    }
}
