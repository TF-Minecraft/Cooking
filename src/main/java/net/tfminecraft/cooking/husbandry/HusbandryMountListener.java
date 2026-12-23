package net.tfminecraft.cooking.husbandry;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import net.tfminecraft.cooking.Texts;

public final class HusbandryMountListener implements Listener {

    @EventHandler
    public void onMount(EntityMountEvent event) {
        Entity mount = event.getMount();
        if (!HusbandryMounts.isMount(mount)) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (HusbandryEntities.repository() == null || HusbandryIdentity.session(player).isEmpty()) {
            event.setCancelled(true);
            Texts.send(player, "animals.not-ready-to-ride");
            return;
        }
        if (mount instanceof LivingEntity living) {
            HusbandryAnimal animal = HusbandryMounts.enrollIfNeeded(living);
            if (animal != null) {
            HusbandryMounts.applyStats(living, animal);
            }
        }
        if (!HusbandryOwnershipService.hasAnyOwner(mount.getUniqueId())) {
            HusbandryClaimHint.remind(player, mount);
            return;
        }
        if (HusbandryOwnershipService.canUse(player, mount.getUniqueId())
                || HusbandryOwnershipService.isStaff(player)) {
            return;
        }
        event.setCancelled(true);
        Texts.send(player, "animals.not-yours");
    }

    @EventHandler
    public void onCharacterEnd(net.tfminecraft.tlibs.character.CharacterSessionEndEvent event) {
        // The event's session is already noncurrent; clean up the outgoing body directly.
        Player player = event.getPlayer();
        if (!event.getSession().ref().ownerId().equals(player.getUniqueId())) return;
        Entity vehicle = player.getVehicle();
        if (vehicle != null && HusbandryMounts.isMount(vehicle)) player.leaveVehicle();
        org.bukkit.inventory.Inventory open = player.getOpenInventory().getTopInventory();
        if (open != null && open.getHolder() instanceof HusbandryInspectHolder holder
                && holder.belongsTo(event.getSession())) player.closeInventory();
        HusbandryClaimHint.forget(player.getUniqueId());
        HusbandryActions.forget(player.getUniqueId());
        HusbandryOwnershipService.forget(player.getUniqueId());
    }

    @EventHandler
    public void onCharacterStart(net.tfminecraft.tlibs.character.CharacterSessionStartEvent event) {
        if (!HusbandryIdentity.current(event.getSession(), event.getPlayer())) return;
        Entity vehicle = event.getPlayer().getVehicle();
        if (vehicle != null && HusbandryOwnershipService.hasAnyOwner(vehicle.getUniqueId())
                && !HusbandryOwnershipService.canUse(event.getPlayer(), vehicle.getUniqueId())
                && !HusbandryOwnershipService.isStaff(event.getPlayer())) event.getPlayer().leaveVehicle();
    }

    /** Vanilla sitting, feeding and mount-inventory interactions cannot use an account's tame owner. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectInteract(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        if (event.getRightClicked() instanceof LivingEntity animal && HusbandryOwnershipService.hasAnyOwner(animal.getUniqueId())) {
            var item = event.getPlayer().getInventory().getItem(event.getHand());
            if (item != null && (item.getType() == org.bukkit.Material.NAME_TAG
                    || item.getType() == org.bukkit.Material.SHEARS && !(animal instanceof org.bukkit.entity.Sheep)
                            && !(animal instanceof org.bukkit.entity.Goat) && !(animal instanceof org.bukkit.entity.MushroomCow)
                    || item.getType().name().endsWith("_HARNESS")
                    || item.getType() == org.bukkit.Material.SADDLE || item.getType() == org.bukkit.Material.CHEST
                    || item.getType().name().endsWith("_ARMOR") || item.getType().name().endsWith("_CARPET"))
                    && !HusbandryOwnershipService.canManage(event.getPlayer(), animal.getUniqueId())) {
                event.setCancelled(true);
                return;
            }
        }
        if (event.getRightClicked() instanceof org.bukkit.entity.Tameable
                && event.getRightClicked() instanceof LivingEntity living
                && HusbandryOwnershipService.hasAnyOwner(living.getUniqueId())
                && !HusbandryOwnershipService.canUse(event.getPlayer(), living.getUniqueId())
                && !HusbandryOwnershipService.isStaff(event.getPlayer())
                && !HusbandryLeashListener.isAllowedLeashInteract(event.getPlayer(), living, event.getHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protectTame(EntityTameEvent event) {
        if (event.getOwner() instanceof Player player && HusbandryConfig.species(event.getEntity().getType()) != null
                && !HusbandryOwnershipService.hasAnyOwner(event.getEntity().getUniqueId())
                && !HusbandryOwnershipService.canAccept(player)) {
            event.setCancelled(true);
            return;
        }
        if (event.getOwner() instanceof Player player
                && HusbandryOwnershipService.hasAnyOwner(event.getEntity().getUniqueId())
                && !HusbandryOwnershipService.isOwner(player, event.getEntity().getUniqueId())
                && !HusbandryOwnershipService.isStaff(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTame(EntityTameEvent event) {
        if (event.getOwner() instanceof Player player) {
            // The event fires before the animal is tamed, so it cannot report itself as tamed yet.
            HusbandryClaimHint.send(player, event.getEntity(), false);
        }
    }

    @EventHandler
    public void protectInventory(org.bukkit.event.inventory.InventoryOpenEvent event) {
        if (blocked(event.getPlayer(), event.getInventory())) event.setCancelled(true);
    }

    @EventHandler
    public void protectClicks(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (blocked(event.getWhoClicked(), event.getInventory())) event.setCancelled(true);
    }

    @EventHandler
    public void protectDrag(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (blocked(event.getWhoClicked(), event.getInventory())) event.setCancelled(true);
    }

    private static boolean blocked(org.bukkit.entity.HumanEntity viewer, org.bukkit.inventory.Inventory inventory) {
        return viewer instanceof Player player && inventory.getHolder() instanceof LivingEntity animal
                && !(animal instanceof Player) && HusbandryOwnershipService.hasAnyOwner(animal.getUniqueId())
                && !HusbandryOwnershipService.canManage(player, animal.getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        HusbandryClaimHint.forget(event.getPlayer().getUniqueId());
        HusbandryActions.forget(event.getPlayer().getUniqueId());
        HusbandryOwnershipService.forget(event.getPlayer().getUniqueId());
    }
}
