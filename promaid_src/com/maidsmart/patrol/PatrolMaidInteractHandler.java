package com.maidsmart.patrol;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * 手持巡逻航图**右击自己的女仆 / 她正在驾驶的飞行载具** = 打开「这只女仆的飞行指令面板
 * （覆盖原来的开女仆界面 / 上载具，与酿造手册同一套路）。
 *
 * <p>载具这一档照指挥棒的口径：`EntityInteract` 比载具自己的 `interact` 先到，两侧都取消，
 * 本地预测也不会先把主人塞进座位。只认**0 号座（驾驶位）**上的自家女仆；副驾座、鞍座上的
 * 女仆一律不选，原交互照旧（该骑还是骑）。而且必须是真的飞行载具（直升机/固定翼）——
 * 鞍座坐骑与地面车不算起飞条件，仍然按"先让她下车再飞"处理。
 */
public class PatrolMaidInteractHandler {

    @SubscribeEvent
    public void onInteract(PlayerInteractEvent.EntityInteract event) {
        Player player = event.getEntity();
        InteractionHand hand = event.getHand();
        ItemStack stack = player.m_21120_(hand);
        if (!PatrolChartKit.isChart(stack)) {
            return;
        }
        EntityMaid maid = targetMaid(player, event.getTarget());
        if (maid == null) {
            return;
        }
        // 两侧都吞：载具外模的 载具实体.interact 在客户端本地也跑一次（startRiding 预演）。
        // 业务只做一次——只有服务端发开屏包。
        //
        // 【R1182】取消必须带"消费掉这次点击"的结果：默认取消结果是 PASS，客户端
        // Minecraft#startUseItem 在 ENTITY 那一支拿到"不消费"后会继续往下走、接着调手持
        // 物品的 use()——航图的 use() 又发一次 openFor(open=true)，于是飞行指令面板刚
        // 打开就被巡逻航图主界面顶掉（"打开后立刻跳回航图页面"）。
        event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        event.setCanceled(true);
        if (!(player instanceof ServerPlayer sp)) {
            return;
        }
        sp.m_6674_(hand); // 挥手动画
        PatrolNetworking.openMaidFlight(sp, maid, hand);
    }

    /** 准星这一下落到哪只可指挥的女仆上：她本人，或她正坐在**飞行载具 0 号座**上（其余一律 null） */
    private static EntityMaid targetMaid(Player player, Entity raw) {
        Entity target = com.maidsmart.combat.MaidMountCompat.resolveMount(raw); // 多部件载具先归到本体
        if (target instanceof EntityMaid maid) {
            return maid.m_21830_(player) ? maid : null; // 别人家的女仆：不拦，原交互照旧
        }
        if (target != null && com.maidsmart.combat.MaidMountCompat.isFlyingVehicle(target)
                && target.m_146895_() instanceof EntityMaid driver // m_146895_ = getFirstPassenger（座位 0）
                && driver.m_21830_(player)) {
            return driver;
        }
        return null;
    }
}
