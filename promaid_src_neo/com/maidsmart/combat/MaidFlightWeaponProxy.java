package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.List;
import java.util.function.Predicate;

/**
 * R1964：模组弓/弹射武器的「玩家管线代发」桥。
 *
 * <p>很多模组弓在自己的 {@code use}/{@code releaseUsing} 第一行就 {@code instanceof Player}，
 * 女仆不是 Player，于是手工造箭路径只能把她们当普通弓。这里每次开火临时建一个服务端
 * {@link FakePlayer}：位置对齐女仆眼高、朝向指向目标、主副手与背包槽放的是女仆对应物品栈的
 * 引用（消耗/扣耐久直接落到女仆那份）。先调物品自己的 {@code use} 进入使用态，再以满蓄力
 * {@code releaseUsing}；武器内部生成的自定义箭矢/效果全部照常运行。最后把扫描到的新弹体
 * owner 改回女仆，保证友军免伤、击杀归属与索敌口径仍认女仆而不是假玩家。
 *
 * <p>只对非 minecraft 命名空间的武器启用（见 {@code MaidFlightRangedTask#isVanillaProjectileWeapon}），
 * 未产出弹体时返回 false 由原有手工造箭兜底；所有异常只走 Diag，不让一发失败拖垮开火任务。
 */
public final class MaidFlightWeaponProxy {

    private static final double OWNER_SCAN_RADIUS = 6.0D;
    private static final int FULL_CHARGE_TICKS = 20;

    private MaidFlightWeaponProxy() {
    }

    /** 尝试让武器自己的玩家管线打出一发；返回 true 表示已生成至少一枚归属代理的弹体并已改归女仆。 */
    public static boolean tryFire(EntityMaid shooter, LivingEntity target, ItemStack weapon) {
        if (shooter == null || target == null || weapon == null || weapon.isEmpty()) {
            return false;
        }
        if (!(shooter.level() instanceof ServerLevel level)) {
            return false;
        }
        FakePlayer proxy = null;
        try {
            proxy = new ProxyPlayer(level, shooter, weapon);
            aim(proxy, shooter, target);
            Item item = weapon.getItem();
            item.use(level, proxy, InteractionHand.MAIN_HAND);
            if (proxy.isUsingItem()) {
                int duration = Math.max(1, item.getUseDuration(weapon, proxy));
                int elapsed = Math.min(FULL_CHARGE_TICKS, duration);
                item.releaseUsing(weapon, level, proxy, Math.max(0, duration - elapsed));
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
        }
        if (proxy == null) {
            return false;
        }
        final FakePlayer ref = proxy;
        boolean fired = false;
        try {
            double r = OWNER_SCAN_RADIUS;
            double x = shooter.getX();
            double y = shooter.getY();
            double z = shooter.getZ();
            AABB box = new AABB(x - r, y - r, z - r, x + r, y + r, z + r);
            List<Entity> spawned = level.getEntities((Entity) null, box,
                    e -> e instanceof Projectile p && p.getOwner() == ref);
            for (Entity e : spawned) {
                ((Projectile) e).setOwner(shooter);
                fired = true;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
        }
        return fired;
    }

    private static void aim(FakePlayer proxy, EntityMaid shooter, LivingEntity target) {
        double x = shooter.getX();
        double y = shooter.getY();
        double z = shooter.getZ();
        proxy.setPos(x, y, z);
        double eyeDy = shooter.getEyeY() - proxy.getEyeY();
        proxy.setPos(x, y + eyeDy, z);
        proxy.setDeltaMovement(shooter.getDeltaMovement());
        double dx = target.getX() - x;
        double dz = target.getZ() - z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double aimY = target.getY() + target.getBbHeight() * 0.5D
                + Math.min(horiz * 0.03D, target.getBbHeight() * 0.8D);
        double dy = aimY - shooter.getEyeY();
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.max(1.0E-4D, horiz))));
        proxy.setYRot(yaw);
        proxy.setXRot(pitch);
    }

    private static final class ProxyPlayer extends FakePlayer {
        private final EntityMaid maid;
        private final ItemStack weapon;
        private final ItemStack offhand;

        ProxyPlayer(ServerLevel level, EntityMaid maid, ItemStack weapon) {
            super(level, new GameProfile(maid.getUUID(), "maid"));
            this.maid = maid;
            this.weapon = weapon;
            this.offhand = maid.getOffhandItem();
            try {
                Inventory inv = this.getInventory();
                IItemHandler bag = maid.getAvailableBackpackInv();
                int slots = Math.min(Math.min(36, inv.getContainerSize()), bag.getSlots());
                for (int i = 0; i < slots; i++) {
                    inv.setItem(i, bag.getStackInSlot(i));
                }
                if (inv.getContainerSize() > Inventory.SLOT_OFFHAND) {
                    inv.setItem(Inventory.SLOT_OFFHAND,
                            this.offhand != null ? this.offhand : ItemStack.EMPTY);
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
            }
        }

        @Override
        public ItemStack getMainHandItem() {
            return this.weapon != null ? this.weapon : super.getMainHandItem();
        }

        @Override
        public ItemStack getOffhandItem() {
            return this.offhand != null ? this.offhand : super.getOffhandItem();
        }

        @Override
        public ItemStack getItemInHand(InteractionHand hand) {
            return hand == InteractionHand.OFF_HAND ? this.getOffhandItem() : this.getMainHandItem();
        }

        @Override
        public ItemStack getProjectile(ItemStack stack) {
            try {
                if (stack != null && stack.getItem() instanceof ProjectileWeaponItem pwi) {
                    ItemStack off = this.getOffhandItem();
                    Predicate<ItemStack> held = pwi.getSupportedHeldProjectiles();
                    if (!off.isEmpty() && held != null && held.test(off)) {
                        return off;
                    }
                    Predicate<ItemStack> all = pwi.getAllSupportedProjectiles();
                    if (all != null) {
                        Inventory inv = this.getInventory();
                        for (int i = 0; i < inv.getContainerSize(); i++) {
                            ItemStack s = inv.getItem(i);
                            if (!s.isEmpty() && all.test(s)) {
                                return s;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
            }
            return ItemStack.EMPTY;
        }
    }
}
