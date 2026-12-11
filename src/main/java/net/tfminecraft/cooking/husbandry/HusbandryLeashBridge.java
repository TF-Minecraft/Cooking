package net.tfminecraft.cooking.husbandry;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * Optional reflection bridge to Magic's Blood Magic animal-sacrifice eligibility check.
 * Keeps Cooking free of a compile dependency on Magic; returns {@code false} when Magic
 * is absent or does not expose the hook.
 */
public final class HusbandryLeashBridge {

    static String serviceClass = "net.tfminecraft.magic.blood.AnimalRiteService";

    private HusbandryLeashBridge() {}

    public static boolean canStealLeashed(Player player, LivingEntity animal) {
        if (player == null || animal == null) {
            return false;
        }
        try {
            Class<?> service = Class.forName(serviceClass);
            Object result = service.getMethod("canStealLeashed", Player.class, LivingEntity.class)
                    .invoke(null, player, animal);
            return Boolean.TRUE.equals(result);
        } catch (ReflectiveOperationException | ClassCastException | LinkageError ex) {
            return false;
        }
    }
}
