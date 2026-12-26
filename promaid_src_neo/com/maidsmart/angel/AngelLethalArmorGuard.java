package com.maidsmart.angel;

import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public final class AngelLethalArmorGuard {
    private static final EquipmentSlot[] ARMOR_SLOTS = new EquipmentSlot[]{
            EquipmentSlot.HEAD,
            EquipmentSlot.CHEST,
            EquipmentSlot.LEGS,
            EquipmentSlot.FEET
    };
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Deque<Boolean>> STACK = ThreadLocal.withInitial(ArrayDeque::new);

    private AngelLethalArmorGuard() {
    }

    public static boolean wearsLethalArmor(LivingEntity entity) {
        if (!(entity instanceof Player player)) {
            return false;
        }
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = player.getItemBySlot(slot);
            if (AngelRules.isLethalItem(stack)) {
                return true;
            }
        }
        return false;
    }

    public static boolean matches(LivingEntity entity, DamageSource source) {
        return entity != null && source != null
                && AngelRules.isAngelDamageSource(source)
                && wearsLethalArmor(entity);
    }

    public static void enter(LivingEntity entity, DamageSource source) {
        boolean active = matches(entity, source);
        STACK.get().push(active ? Boolean.TRUE : Boolean.FALSE);
        if (active) {
            DEPTH.set(DEPTH.get() + 1);
        }
    }

    public static void exit() {
        Deque<Boolean> stack = STACK.get();
        if (stack.isEmpty()) {
            STACK.remove();
            return;
        }
        if (Boolean.TRUE.equals(stack.pop())) {
            int next = DEPTH.get() - 1;
            if (next <= 0) {
                DEPTH.remove();
            } else {
                DEPTH.set(next);
            }
        }
        if (stack.isEmpty()) {
            STACK.remove();
        }
    }

    public static boolean isSuppressing() {
        Integer depth = DEPTH.get();
        return depth != null && depth > 0;
    }

    public static boolean shouldBypassArmor(DamageSource source) {
        return source != null && isSuppressing() && AngelRules.isAngelDamageSource(source);
    }

    public static void resetThread() {
        DEPTH.remove();
        STACK.remove();
    }
}
