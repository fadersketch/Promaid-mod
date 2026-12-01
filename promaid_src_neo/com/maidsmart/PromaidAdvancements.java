package com.maidsmart;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 成就授予（data/maid_smart/advancement/*.json，原版进度界面里的「身怀百技」一栏）。
 *
 * <p>两类来源：一半用 女仆框架 自己的 {@code maid_event} 触发器（驯服 / 换任务 / 收菜 / 钓鱼 /
 * 击杀 / 百人斩，零代码）；另一半是 {@code minecraft:impossible}，只由这里显式授予。
 * 只记进度、给少量经验，不改任何玩法；{@code misc.achievements} 关掉即不再授予。
 */
public final class PromaidAdvancements {

    /** 本模组自己的进度判据名（impossible 类条目在 json 里就叫 done） */
    private static final String CRITERION = "done";

    private PromaidAdvancements() {
    }

    /** 玩家登录时补两件"看状态"的成就：根（欢迎）+ 当前配置是「DIY」→ 自己动手。 */
    public static void onLogin(ServerPlayer player) {
        try {
            award(player, "root");
            if (com.maidsmart.config.MaidConfigPreset.MODE_DIY
                    .equals(com.maidsmart.config.MaidConfigPreset.mode())) {
                award(player, "diy_mode");
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("PromaidAdvancements", t);
        }
    }

    /** 给玩家授予一条成就（已拥有 = 原版侧空操作，重复调用安全）。 */
    public static void award(ServerPlayer player, String id) {
        try {
            if (player == null || !com.maidsmart.config.MaidSmartConfig.MISC_ACHIEVEMENTS.get()) {
                return;
            }
            MinecraftServer server = player.level().getServer();
            if (server == null) {
                return;
            }
            AdvancementHolder adv = server.getAdvancements().get(
                    ResourceLocation.fromNamespaceAndPath("maid_smart", id));
            if (adv == null) {
                return; // 数据包没加载到：静默跳过，不影响玩法
            }
            player.getAdvancements().award(adv, CRITERION);
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("PromaidAdvancements", t);
        }
    }

    /**
     * 女仆做的事记在主人头上；主人不在线 / 实体不是女仆 → 什么都不做（不做离线账本）。
     */
    public static void awardToOwner(LivingEntity maidOrPlayer, String id) {
        try {
            if (maidOrPlayer instanceof ServerPlayer player) {
                award(player, id);
                return;
            }
            if (maidOrPlayer instanceof EntityMaid maid
                    && maid.getOwner() instanceof ServerPlayer owner) {
                award(owner, id);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("PromaidAdvancements", t);
        }
    }

    /**
     * R1562：每 2 秒扫一次背包，只读不改——
     * ① 拿到《手册》就点亮 item_blueprint_book（原先要"打开手册"才算，改成到手即触发）；
     * ② 同一本《合集》里收满十二章 → 点亮 nameless_all（散册并集不再算）。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onPlayerTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        net.minecraft.world.entity.player.Player ticked = event.getEntity();
        if (!(ticked instanceof net.minecraft.server.level.ServerPlayer player)
                || player.level().isClientSide()) {
            return;
        }
        if ((player.level().getGameTime() + (player.getUUID().hashCode() & 31)) % 40L != 0L) {
            return;
        }
        try {
            migrateLegacyBooks(player);
            if (holdsBook(player, com.maidsmart.ProMaidMod.BLUEPRINT_BOOK.get())) {
                award(player, "item_blueprint_book");
            }
            if (hasAllNamelessChapters(player)) {
                award(player, "nameless_all");
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("PromaidAdvancements", t);
        }
    }

    /**
     * R1567：旧书迁移——R1564~R1566 的合集用的是自定义成书 id，原版客户端打不开。
     * 这里按书名/章节表认出来，原地换成真正的原版成书（与当前版本同款内容）。
     * <p>R1629：/give 到手的 {@code nameless_chapter} 是无内容的空模板（看起来是废案）——
     * 到手即绑定成随机一章的真书。
     */
    private static void migrateLegacyBooks(net.minecraft.server.level.ServerPlayer player) {
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack s = inv.getItem(i);
            if (s.isEmpty()) {
                continue;
            }
            java.util.Set<Integer> ids = com.maidsmart.ProMaidMod.chapterIdsInStack(s);
            if (ids.isEmpty()) {
                // R1629：/give 到手的空散册模板 → 到手即绑定成随机一章
                if (s.getItem() == com.maidsmart.ProMaidMod.NAMELESS_CHAPTER.get()) {
                    net.minecraft.world.item.ItemStack fixed = com.maidsmart.ProMaidMod.namelessChapterStack(
                            1 + player.level().random.nextInt(com.maidsmart.ProMaidMod.NAMELESS_CHAPTER_COUNT));
                    fixed.setCount(s.getCount());
                    inv.setItem(i, fixed);
                }
                continue;
            }
            // R1630：旧版承载（原版成书）→ 迁移成本模组的散册 / 合订本
            if (s.getItem() != com.maidsmart.ProMaidMod.NAMELESS_CHAPTER.get()
                    && s.getItem() != com.maidsmart.ProMaidMod.NAMELESS_VOLUME.get()) {
                net.minecraft.world.item.ItemStack fixed = ids.size() == 1
                        ? com.maidsmart.ProMaidMod.namelessChapterStack(ids.iterator().next())
                        : com.maidsmart.ProMaidMod.namelessVolumeStack(ids);
                fixed.setCount(s.getCount());
                inv.setItem(i, fixed);
            }
        }
    }

    /** R1562：背包（含副手）里有没有这本书——按物品 id 认，不看内容。 */
    private static boolean holdsBook(net.minecraft.server.level.ServerPlayer player,
                                     net.minecraft.world.item.Item item) {
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).getItem() == item) {
                return true;
            }
        }
        return false;
    }

    /**
     * R1687：未知的书稿集齐判定——必须是**同一本**《合集》里收满十二章。
     * 旧版把背包里所有散册并集起来算，十二章散册（或两本各六章）也会点亮；
     * 现在只认"手稿齐全的合订本"，与成就名「身怀百技」的含义对齐。
     */
    private static boolean hasAllNamelessChapters(net.minecraft.server.level.ServerPlayer player) {
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack s = inv.getItem(i);
            if (s.isEmpty() || s.getItem() != com.maidsmart.ProMaidMod.NAMELESS_VOLUME.get()) {
                continue;
            }
            if (com.maidsmart.ProMaidMod.chapterIdsInStack(s).size()
                    >= com.maidsmart.ProMaidMod.NAMELESS_CHAPTER_COUNT) {
                return true;
            }
        }
        return false;
    }
}
