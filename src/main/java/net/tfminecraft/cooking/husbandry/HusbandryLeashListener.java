package net.tfminecraft.cooking.husbandry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityUnleashEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.cooking.Cooking;

/**
 * Uniform leash policy and audit logging for all Husbandry-owned animals (livestock, mounts, pets).
 * Non-owners may leash loose owned animals and unleash animals they hold themselves, but cannot
 * untie or re-leash animals already leashed to a fence or another holder unless eligible for a
 * Blood Magic stolen-animal rite. Every non-owner leash, unleash, and hitch break is logged.
 */
public final class HusbandryLeashListener implements Listener {

    private static final double HITCH_SEARCH_RADIUS = 12.0;
    private static final double HITCH_ATTACH_RADIUS = 7.0;

    static boolean isAllowedLeashInteract(Player player, LivingEntity living, EquipmentSlot hand) {
        if (player.isSneaking()) {
            return false;
        }
        if (living.isLeashed()) {
            if (player.equals(living.getLeashHolder())) {
                return true;
            }
            return isLead(player, hand) && HusbandryLeashBridge.canStealLeashed(player, living);
        }
        return isLead(player, hand);
    }

    static boolean hasLeashRights(Player player, UUID animal) {
        return HusbandryOwnershipService.canManage(player, animal)
                || HusbandryOwnershipService.isOwner(player, animal)
                        && HusbandryOwnershipService.canUse(player, animal);
    }

    static boolean canBypassTiedProtection(Player player, LivingEntity animal) {
        UUID id = animal.getUniqueId();
        return hasLeashRights(player, id)
                || HusbandryOwnershipService.isStaff(player)
                || HusbandryLeashBridge.canStealLeashed(player, animal);
    }

    private static boolean isLead(Player player, EquipmentSlot hand) {
        ItemStack item = player.getInventory().getItem(hand);
        return item.getType() == Material.LEAD;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectLeash(PlayerLeashEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity living)) {
            return;
        }
        if (!HusbandryOwnershipService.hasAnyOwner(living.getUniqueId())) {
            return;
        }
        if (event.getLeashHolder() instanceof LeashHitch
                && !canBypassTiedProtection(event.getPlayer(), living)) {
            event.setCancelled(true);
            return;
        }
        if (living.isLeashed()
                && !event.getPlayer().equals(living.getLeashHolder())
                && !canBypassTiedProtection(event.getPlayer(), living)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectUnleash(PlayerUnleashEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity living)) {
            return;
        }
        if (!HusbandryOwnershipService.hasAnyOwner(living.getUniqueId())) {
            return;
        }
        if (living.isLeashed()
                && !event.getPlayer().equals(living.getLeashHolder())
                && !canBypassTiedProtection(event.getPlayer(), living)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectHitchInteract(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof LeashHitch hitch)) {
            return;
        }
        Player player = event.getPlayer();
        // Right-clicking a hitch while leading a mob within vanilla's attach range attaches it instead of untieing.
        if (hasAttachableLedEntity(player, hitch)) {
            if (!hasAllowedAttachableLedEntity(player, hitch)) {
                event.setCancelled(true);
            }
            return;
        }
        for (LivingEntity animal : tiedOwnedAnimals(hitch)) {
            if (!canBypassTiedProtection(player, animal)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectHitchBreak(HangingBreakByEntityEvent event) {
        if (!(event.getEntity() instanceof LeashHitch hitch)) {
            return;
        }
        Player actor = resolvePlayer(event.getRemover());
        if (actor == null) {
            return;
        }
        for (LivingEntity animal : tiedOwnedAnimals(hitch)) {
            if (!canBypassTiedProtection(actor, animal)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectFenceBreak(BlockBreakEvent event) {
        Player actor = event.getPlayer();
        for (LeashHitch hitch : hitchesOnBlock(event.getBlock())) {
            for (LivingEntity animal : tiedOwnedAnimals(hitch)) {
                if (!canBypassTiedProtection(actor, animal)) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void auditLeash(PlayerLeashEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity living)) {
            return;
        }
        Player actor = event.getPlayer();
        UUID id = living.getUniqueId();
        if (!isNonOwnerAction(actor, id)) {
            return;
        }
        logger().info("[Cooking] Husbandry leash LEASH: actor=" + formatPlayer(actor)
                + staffTag(actor)
                + " holder=" + formatHolder(event.getLeashHolder())
                + " wasLeashed=" + living.isLeashed()
                + " animal=" + formatAnimal(living)
                + " owners=" + formatOwners(id)
                + " at " + formatLocation(living.getLocation()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void auditUnleash(EntityUnleashEvent event) {
        if (!(event.getEntity() instanceof LivingEntity living)) {
            return;
        }
        UUID id = living.getUniqueId();
        if (!HusbandryOwnershipService.hasAnyOwner(id)) {
            return;
        }
        Entity holder = living.isLeashed() ? living.getLeashHolder() : null;
        Player actor = event instanceof PlayerUnleashEntityEvent playerUnleash
                ? playerUnleash.getPlayer()
                : (holder instanceof Player holderPlayer ? holderPlayer : null);
        if (actor == null || !isNonOwnerAction(actor, id)) {
            return;
        }
        logger().info("[Cooking] Husbandry leash UNLEASH(" + event.getReason() + "): actor=" + formatPlayer(actor)
                + staffTag(actor)
                + " holder=" + formatHolder(holder)
                + " animal=" + formatAnimal(living)
                + " owners=" + formatOwners(id)
                + " at " + formatLocation(living.getLocation()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void auditHitchInteract(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof LeashHitch hitch)) {
            return;
        }
        Player actor = event.getPlayer();
        if (hasAttachableLedEntity(actor, hitch)) {
            return;
        }
        logHitchUntie("UNTIE_HITCH", actor, hitch);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void auditHitchBreak(HangingBreakByEntityEvent event) {
        if (!(event.getEntity() instanceof LeashHitch hitch)) {
            return;
        }
        Player actor = resolvePlayer(event.getRemover());
        if (actor != null) {
            logHitchUntie("UNTIE_HITCH", actor, hitch);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void auditFenceBreak(BlockBreakEvent event) {
        Player actor = event.getPlayer();
        for (LeashHitch hitch : hitchesOnBlock(event.getBlock())) {
            logHitchUntie("UNTIE_FENCE_BREAK", actor, hitch);
        }
    }

    private static void logHitchUntie(String action, Player actor, LeashHitch hitch) {
        for (LivingEntity animal : tiedOwnedAnimals(hitch)) {
            UUID id = animal.getUniqueId();
            if (!isNonOwnerAction(actor, id)) {
                continue;
            }
            logger().info("[Cooking] Husbandry leash " + action + ": actor=" + formatPlayer(actor)
                    + staffTag(actor)
                    + " hitch=" + formatLocation(hitch.getLocation())
                    + " animal=" + formatAnimal(animal)
                    + " owners=" + formatOwners(id)
                    + " at " + formatLocation(animal.getLocation()));
        }
    }

    private static boolean isNonOwnerAction(Player actor, UUID animalId) {
        return HusbandryOwnershipService.hasAnyOwner(animalId)
                && !hasLeashRights(actor, animalId);
    }

    private static String staffTag(Player actor) {
        return HusbandryOwnershipService.isStaff(actor) ? " staff=true" : "";
    }

    private static boolean hasAttachableLedEntity(Player player, LeashHitch hitch) {
        for (Entity nearby : hitch.getNearbyEntities(HITCH_ATTACH_RADIUS, HITCH_ATTACH_RADIUS, HITCH_ATTACH_RADIUS)) {
            if (nearby instanceof io.papermc.paper.entity.Leashable leashable
                    && leashable.isLeashed()
                    && player.equals(leashable.getLeashHolder())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAllowedAttachableLedEntity(Player player, LeashHitch hitch) {
        for (Entity nearby : hitch.getNearbyEntities(HITCH_ATTACH_RADIUS, HITCH_ATTACH_RADIUS, HITCH_ATTACH_RADIUS)) {
            if (nearby instanceof io.papermc.paper.entity.Leashable leashable
                    && leashable.isLeashed()
                    && player.equals(leashable.getLeashHolder())) {
                if (!(nearby instanceof LivingEntity living)
                        || !HusbandryOwnershipService.hasAnyOwner(living.getUniqueId())
                        || canBypassTiedProtection(player, living)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<LeashHitch> hitchesOnBlock(Block block) {
        List<LeashHitch> hitches = new ArrayList<>();
        Location center = block.getLocation().clone().add(0.5, 0.5, 0.5);
        for (Entity nearby : block.getWorld().getNearbyEntities(center, 0.75, 0.75, 0.75)) {
            if (nearby instanceof LeashHitch hitch && block.equals(hitch.getLocation().getBlock())) {
                hitches.add(hitch);
            }
        }
        return hitches;
    }

    private static List<LivingEntity> tiedOwnedAnimals(LeashHitch hitch) {
        List<LivingEntity> tied = new ArrayList<>();
        for (Entity nearby : hitch.getNearbyEntities(HITCH_SEARCH_RADIUS, HITCH_SEARCH_RADIUS, HITCH_SEARCH_RADIUS)) {
            if (nearby instanceof LivingEntity living
                    && living.isLeashed()
                    && hitch.equals(living.getLeashHolder())
                    && HusbandryOwnershipService.hasAnyOwner(living.getUniqueId())) {
                tied.add(living);
            }
        }
        return tied;
    }

    private static Player resolvePlayer(Entity entity) {
        if (entity instanceof Player player) {
            return player;
        }
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    private static Logger logger() {
        return Cooking.plugin != null ? Cooking.plugin.getLogger() : Logger.getLogger("Cooking");
    }

    private static String formatPlayer(Player player) {
        return player.getName() + "(" + player.getUniqueId() + ")";
    }

    private static String formatHolder(Entity holder) {
        if (holder == null) {
            return "none";
        }
        if (holder instanceof Player player) {
            return "PLAYER:" + formatPlayer(player);
        }
        return holder.getType().name() + "(" + holder.getUniqueId() + ")@" + formatLocation(holder.getLocation());
    }

    private static String formatAnimal(LivingEntity animal) {
        Component custom = animal.customName();
        String name = custom == null ? "" : "/" + PlainTextComponentSerializer.plainText().serialize(custom);
        return animal.getType().name() + name + "(" + animal.getUniqueId() + ")";
    }

    private static String formatOwners(UUID animalId) {
        List<HusbandryOwner> owners = HusbandryOwnershipService.listOwners(animalId);
        var repo = HusbandryEntities.repository();
        var asset = repo == null ? null : repo.property.title(animalId).asset();
        return (asset == null ? "" : "guild=" + asset.guild() + " ") + owners.stream()
                .map(o -> o.characterUuid() != null ? o.playerUuid() + "/" + o.characterUuid() : String.valueOf(o.playerUuid()))
                .collect(Collectors.joining(","));
    }

    private static String formatLocation(Location loc) {
        return loc.getWorld().getName() + " " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ();
    }
}
