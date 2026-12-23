package net.tfminecraft.cooking.husbandry;

import net.kyori.adventure.text.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.utils.TimeFormatter;

public final class HusbandryInspectGui {

    private static final long MILLIS_PER_HOUR = 3_600_000L;
    private static final int INVENTORY_SIZE = 54;
    private static final int PRODUCTS_SLOT = 3;
    static final int REMOVE_SLOT = 8;
    private static final int CARE_BAR_START = 20;
    private static final int GENETICS_BAR_START = 38;
    private static final int MOUNT_HEALTH_SLOT = 46;
    private static final int MOUNT_SPEED_SLOT = 49;
    private static final int MOUNT_JUMP_SLOT = 52;

    private HusbandryInspectGui() {}

    public static void open(Player player, LivingEntity entity, HusbandryAnimal animal) {
        if (player == null || entity == null || animal == null) {
            return;
        }
        boolean mount = HusbandryMounts.isMount(entity);
        HusbandryInspectHolder holder = new HusbandryInspectHolder(animal.uuid(), HusbandryIdentity.session(player).orElse(null));
        String species = HusbandryEntities.displayName(entity.getType());
        String displayName = animal.name();
        if (displayName == null || displayName.isBlank() || "???".equals(displayName.trim())) {
            displayName = species;
        }
        Arg name = Arg.text("animal", displayName);
        Inventory inv = Bukkit.createInventory(holder, INVENTORY_SIZE,
                Texts.get("inspect.title", name).onLightBackground().component());
        holder.setInventory(inv);

        int careMax = HusbandryConfig.careMax();
        int yieldPct = HusbandryGuiBars.yieldPercent(animal);

        inv.setItem(0, statusItem(animal));
        inv.setItem(1, named(Material.SHEARS,
                Texts.get(animal.neutered() ? "inspect.neutered" : "inspect.not-neutered"), List.of()));
        inv.setItem(2, ownersItem(animal.uuid()));
        List<Component> about = new ArrayList<>(Texts.lore("inspect.species", Arg.text("species", species)));
        about.addAll(Texts.lore("inspect.state", Arg.text("state", animal.state().storage())));
        about.addAll(growingLine(animal));
        inv.setItem(4, named(Material.NAME_TAG, Texts.get("inspect.name", name), about));
        ItemStack products = productsItem(entity.getType(), yieldPct);
        if (products != null) {
            inv.setItem(PRODUCTS_SLOT, products);
        }

        HusbandryGuiBars.fillBar(inv, CARE_BAR_START, "inspect.care", animal.care(), careMax);
        HusbandryGuiBars.fillBar(inv, GENETICS_BAR_START, "inspect.genetics", animal.genetics(),
                HusbandryConfig.maxGenetics());

        if (mount) {
            inv.setItem(MOUNT_HEALTH_SLOT, named(Material.GOLDEN_APPLE, Texts.get("inspect.health",
                    Arg.text("hearts", String.format("%.1f", HusbandryMounts.healthHearts(entity)))), List.of()));
            inv.setItem(MOUNT_SPEED_SLOT, named(Material.FEATHER, Texts.get("inspect.speed",
                    Arg.text("speed", String.format("%.2f", HusbandryMounts.speedBlocksPerSecond(entity)))), List.of()));
            inv.setItem(MOUNT_JUMP_SLOT, named(Material.LEATHER_BOOTS, Texts.get("inspect.jump",
                    Arg.text("height", String.format("%.2f", HusbandryMounts.jumpBlockHeight(entity)))), List.of()));
        }

        if (HusbandryOwnershipService.isOwner(player, animal.uuid())) {
            inv.setItem(REMOVE_SLOT, named(Material.WRITABLE_BOOK, Texts.get("inspect.remove"),
                    Texts.lore("inspect.remove-details")));
        }
        player.openInventory(inv);
    }

    private static ItemStack productsItem(EntityType type, int yieldPct) {
        HusbandrySpecies species = HusbandryConfig.species(type);
        if (species == null || !HusbandryProducts.hasProducts(species)) {
            return null;
        }
        List<Component> lore = new ArrayList<>(Texts.lore("inspect.yield", Arg.text("percent", yieldPct)));
        for (String key : HusbandryProducts.modeKeys(species)) {
            lore.addAll(Texts.lore(key));
        }
        return named(Material.CHEST, Texts.get("inspect.products"), lore);
    }

    private static List<Component> growingLine(HusbandryAnimal animal) {
        if (HusbandryGrowth.isMature(animal, System.currentTimeMillis())) {
            return Texts.lore("inspect.mature");
        }
        Long matureAt = animal.matureAt();
        long remaining = Math.max(0L, matureAt - System.currentTimeMillis());
        return Texts.lore("inspect.growing",
                Arg.text("time", TimeFormatter.formatTime((int) (remaining / 1000L))));
    }

    private static ItemStack statusItem(HusbandryAnimal animal) {
        boolean hungry = animal.hungrySince() != null;
        boolean dirty = animal.dirtySince() != null;
        if (!hungry && !dirty) {
            return named(Material.LIME_DYE, Texts.get("inspect.happy"), Texts.lore("inspect.happy-details"));
        }
        List<Component> lore = new ArrayList<>();
        if (hungry) {
            lore.addAll(Texts.lore("inspect.hungry"));
        }
        if (dirty) {
            lore.addAll(Texts.lore("inspect.dirty"));
        }
        lore.addAll(decayLine(animal));
        return named(Material.ROTTEN_FLESH, Texts.get("inspect.needs-care"), lore);
    }

    private static List<Component> decayLine(HusbandryAnimal animal) {
        Long hungry = animal.hungrySince();
        Long dirty = animal.dirtySince();
        long earliest = hungry == null ? dirty : (dirty == null ? hungry : Math.min(hungry, dirty));
        long decayStart = earliest + HusbandryConfig.decayGraceSeconds() * 1000L;
        long now = System.currentTimeMillis();
        if (now < decayStart) {
            double hours = (decayStart - now) / (double) MILLIS_PER_HOUR;
            return Texts.lore("inspect.decay-soon", Arg.text("hours", formatHours(hours)));
        }
        return Texts.lore("inspect.decaying", Arg.text("amount", trim(HusbandryConfig.careDownAmount())),
                Arg.text("time", TimeFormatter.formatTime(HusbandryConfig.careDownIntervalSeconds())));
    }

    private static ItemStack ownersItem(UUID animalUuid) {
        List<Component> lore = new ArrayList<>();
        List<HusbandryOwner> owners = HusbandryOwnershipService.listOwners(animalUuid);
        // Not read from the lines: a server may have blanked them.
        boolean owned = !owners.isEmpty();
        for (HusbandryOwner owner : owners) {
            lore.addAll(Texts.lore("coowner".equals(owner.role()) ? "inspect.co-owner" : "inspect.owner",
                    Arg.text("character", HusbandryIdentity.name(owner.ref()))));
        }
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository != null) {
            var asset = repository.property.title(animalUuid).asset();
            if (asset != null) {
                owned = true;
                lore.addAll(HusbandryMessages.asset(asset, HusbandryGuilds.get(false)).itemLines());
            }
            if (repository.hasHeldOwner(animalUuid)) {
                owned = true;
                lore.addAll(Texts.lore("inspect.held-owner"));
            }
        }
        if (!owned) {
            lore.addAll(Texts.lore("inspect.no-owner"));
        }
        return named(Material.PLAYER_HEAD, Texts.get("inspect.owners"), lore);
    }

    private static String formatHours(double hours) {
        return String.format("%.1f", Math.max(0, hours));
    }

    private static String trim(double value) {
        if (value == (long) value) {
            return String.valueOf((long) value);
        }
        return String.format("%.1f", value);
    }

    private static ItemStack named(Material material, Message name, List<Component> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(name.item());
            if (!lore.isEmpty()) {
                meta.lore(lore);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
