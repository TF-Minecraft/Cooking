package net.tfminecraft.cooking.husbandry;

import java.util.Optional;
import java.util.UUID;

import org.bukkit.ChatColor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;
import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;

public final class HusbandryTamingListener implements Listener {

    @EventHandler
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        if (result == null || !HusbandryItems.matches(result, HusbandryConfig.tameItem())) {
            return;
        }
        AnvilView anvil = event.getView();
        String rename = anvil.getRenameText();
        if (rename == null || rename.isBlank()) {
            return;
        }
        HusbandryItems.setTameName(result, rename);
        event.setResult(result);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        Entity clicked = event.getRightClicked();

        if (HusbandryItems.matches(hand, HusbandryConfig.coOwnItem())) {
            event.setCancelled(true);
            if (acceptsLinkedToken(player, hand)) {
                handleCoOwnOnPlayer(player, player, hand);
            } else if (clicked instanceof Player target) {
                handleCoOwnOnPlayer(player, target, hand);
            } else if (clicked instanceof LivingEntity living) {
                handleCoOwnLink(player, living, hand);
            }
            return;
        }

        if (!HusbandryItems.matches(hand, HusbandryConfig.tameItem())) {
            return;
        }
        event.setCancelled(true);
        if (!(clicked instanceof LivingEntity living)) {
            return;
        }
        handleTame(player, living, hand);
    }

    @EventHandler
    public void onInteractUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                && event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack hand = event.getItem();
        if (!HusbandryItems.matches(hand, HusbandryConfig.coOwnItem())) {
            return;
        }
        if (!acceptsLinkedToken(event.getPlayer(), hand)) {
            return;
        }
        event.setCancelled(true);
        handleCoOwnOnPlayer(event.getPlayer(), event.getPlayer(), hand);
    }

    private static boolean acceptsLinkedToken(Player player, ItemStack hand) {
        UUID linked = HusbandryCoOwnToken.parse(HusbandryItems.linkedAnimal(hand));
        return HusbandryCoOwnToken.accepts(
                linked,
                HusbandryOwnershipService.hasAnyOwner(linked),
                HusbandryOwnershipService.isOwner(player, linked) || HusbandryOwnershipService.canManage(player, linked));
    }

    private static void handleTame(Player player, LivingEntity entity, ItemStack hand) {
        String name = HusbandryItems.tameName(hand);
        if (name == null) {
            Texts.send(player, "animals.name-token");
            return;
        }
        if (HusbandryConfig.species(entity.getType()) == null) {
            Texts.send(player, "animals.not-tameable");
            return;
        }
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null) {
            return;
        }
        // Claiming it would throw the rider off and give away the animal they may be breaking in.
        if (!HusbandryOwnershipService.hasAnyOwner(entity.getUniqueId())
                && entity.getPassengers().stream().anyMatch(rider -> rider instanceof Player && !rider.equals(player))) {
            Texts.send(player, "animals.ridden");
            return;
        }
        Optional<HusbandryAnimal> stored = HusbandryEntities.lookup(entity.getUniqueId());
        HusbandryAnimal animal;
        if (stored.isEmpty()) {
            if (HusbandryGuilds.get(true) == null) {
                Texts.send(player, "animals.unavailable");
                return;
            }
            if (!HusbandryOwnershipService.canAccept(player)) {
                HusbandryTickTask.denied++;
                Texts.send(player, "animals.full");
                return;
            }
            animal = HusbandrySpawner.createWildRecord(entity);
        } else {
            animal = stored.get();
        }
        boolean alreadyMine = HusbandryOwnershipService.canManage(player, animal.uuid());
        HusbandryOwnershipService.Result result =
                HusbandryOwnershipService.claimOwner(player, animal, entity, name);
        switch (result) {
            case CHANGED -> Texts.send(player, "animals.changed");
            case CONFIRM -> Texts.send(player, "animals.overflow");
            case UNAVAILABLE -> Texts.send(player, "animals.unavailable");
            case HELD_OWNER -> Texts.send(player, "animals.held-estate");
            case CHARACTER_REQUIRED -> Texts.send(player, "animals.choose-character");
            case AT_CAP -> { HusbandryTickTask.denied++; Texts.send(player, "animals.full"); }
            case NOT_OWNER -> Texts.send(player, "animals.has-owner");
            case OK -> {
                HusbandryEntities.applyPersistFlags(entity);
                HusbandryItems.useFromMainHand(player);
                if (alreadyMine) {
                    Texts.send(player, "animals.renamed", Arg.text("animal", name));
                } else {
                    HusbandryFx.playTame(entity);
                    Texts.send(player, "animals.tamed", Arg.text("animal", name));
                }
            }
        }
    }

    // Keep the existing legacy text representation, formatting, and exact-string comparisons.
    @SuppressWarnings("deprecation")
    private static void handleCoOwnLink(Player player, LivingEntity entity, ItemStack hand) {
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null) {
            return;
        }
        Optional<HusbandryAnimal> stored = HusbandryEntities.lookup(entity.getUniqueId());
        if (stored.isEmpty()) {
            Texts.send(player, "animals.not-shareable");
            return;
        }
        HusbandryAnimal animal = stored.get();
        if (!HusbandryOwnershipService.canManage(player, animal.uuid())) {
            Texts.send(player, "animals.not-yours");
            return;
        }
        String label = animal.name() != null && !animal.name().isBlank()
                ? animal.name()
                : HusbandryEntities.displayName(entity.getType());
        var ref = HusbandryIdentity.session(player).orElseThrow().ref();
        hand.editMeta(meta -> meta.getPersistentDataContainer().set(HusbandryKeys.ISSUER,
                org.bukkit.persistence.PersistentDataType.STRING, ref.ownerId() + "/" + ref.characterId()
                        + "/" + repository.property.authority(animal.uuid())));
        HusbandryItems.setLinkedAnimal(
                hand,
                animal.uuid().toString(),
                ChatColor.GRAY + "Linked to " + label);
        Texts.send(player, "animals.linked", Arg.text("animal", label));
    }

    private static void handleCoOwnOnPlayer(Player actor, Player target, ItemStack hand) {
        String linked = HusbandryItems.linkedAnimal(hand);
        if (linked == null || linked.isBlank()) {
            Texts.send(actor, "animals.token-not-linked");
            return;
        }
        UUID animalUuid;
        try {
            animalUuid = UUID.fromString(linked);
        } catch (IllegalArgumentException ignored) {
            Texts.send(actor, "animals.token-invalid");
            return;
        }
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null) {
            return;
        }
        Optional<HusbandryAnimal> stored = HusbandryEntities.lookup(animalUuid);
        if (stored.isEmpty()) {
            Texts.send(actor, "animals.not-found");
            return;
        }
        HusbandryAnimal animal = stored.get();
        net.tfminecraft.tlibs.character.CharacterRef issuer = null;
        if (actor.equals(target)) {
            String value = hand.getItemMeta().getPersistentDataContainer().get(HusbandryKeys.ISSUER,
                    org.bukkit.persistence.PersistentDataType.STRING);
            if (value == null) { Texts.send(actor, "animals.relink"); return; }
            String[] ids = value.split("/");
            if (ids.length != 3 || !ids[2].equals(repository.property.authority(animalUuid))) return;
            try {
                issuer = new net.tfminecraft.tlibs.character.CharacterRef(UUID.fromString(ids[0]), UUID.fromString(ids[1]));
            } catch (IllegalArgumentException invalid) { return; }
        }
        HusbandryOwnershipService.Result result = HusbandryOwnershipService.share(actor, target, animal, issuer);
        switch (result) {
            case CHARACTER_REQUIRED -> Texts.send(actor, "animals.both-choose-character");
            case HELD_OWNER -> Texts.send(actor, "animals.held-owner");
            case NOT_OWNER -> Texts.send(actor, "animals.not-yours");
            case ALREADY_TARGET_OWNER -> Texts.send(actor, "animals.already-owner");
            case OK -> {
                HusbandryItems.consumeOne(hand);
                String label = animal.name() != null && !animal.name().isBlank() ? animal.name() : "animal";
                if (actor.equals(target)) {
                    Texts.send(actor, "animals.co-owner", Arg.text("animal", label));
                } else {
                    Texts.send(actor, "animals.co-owner-added", Arg.text("player", target.getName()));
                    Texts.send(target, "animals.co-owner", Arg.text("animal", label));
                }
            }
        }
    }
}
