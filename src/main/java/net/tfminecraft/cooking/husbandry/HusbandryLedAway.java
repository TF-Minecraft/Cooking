package net.tfminecraft.cooking.husbandry;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import net.tfminecraft.cooking.Cooking;
import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.character.CharacterRef;
import net.tfminecraft.tlibs.database.SqliteDatabaseException;
import net.tfminecraft.tlibs.feedback.Arg;

/**
 * An owned animal that somebody without a right to it leads far enough away: its owners no longer see it, or where
 * it is, on {@code /animals}. A trace stays where it was taken from, and the owners hear later which way it went.
 * It counts as found again once somebody who may use it leads or clicks it. Ownership never changes here.
 */
public final class HusbandryLedAway implements Listener {

    /** Putting the lead on again within this time continues the same walk, so short hops add up. */
    static final long WALK_MEMORY = 3_600_000L;
    /** A lead that was let go this shortly ago may still have brought the animal over the line. */
    static final long JUST_HELD = 5_000L;

    /** The words for {@link #direction}, in its order. */
    private static final List<String> DIRECTIONS = List.of("roster.south", "roster.southwest", "roster.west",
            "roster.northwest", "roster.north", "roster.northeast", "roster.east", "roster.southeast");

    private static final class Walk {
        private final Location from;
        private long held;

        private Walk(Location from, long held) {
            this.from = from;
            this.held = held;
        }
    }

    /** An animal that got far enough, with everything about it settled at that moment. */
    private record Theft(long at, List<HusbandryLedAwayStore.Note> notes) {}

    private static final Map<UUID, Walk> walks = new HashMap<>();
    /** What the database has not taken yet. Tried again until it does, wherever the animal is by then. */
    private static final Map<UUID, Theft> thefts = new HashMap<>();
    /** Traces in loaded chunks and when they go. */
    private static final Map<UUID, Long> traces = new HashMap<>();
    static LongSupplier clock = System::currentTimeMillis;

    private static HusbandryLedAwayStore store() {
        HusbandryRepository repository = HusbandryEntities.repository();
        return repository == null ? null : repository.ledAway;
    }

    static boolean isLedAway(UUID animal) {
        HusbandryLedAwayStore store = store();
        return animal != null && store != null && HusbandryConfig.ledAwayDistance() > 0
                && (thefts.containsKey(animal) || store.contains(animal));
    }

    static long ledAwaySince(UUID animal) {
        HusbandryLedAwayStore store = store();
        if (animal == null || store == null || HusbandryConfig.ledAwayDistance() <= 0) return 0L;
        Theft pending = thefts.get(animal);
        return pending != null ? pending.at() : store.since(animal);
    }

    static NamespacedKey traceKey() {
        return new NamespacedKey(Cooking.plugin, "led_away_trace");
    }

    /** Whether this player surely has no right to the animal. While guild records cannot tell, nobody is a thief. */
    private static boolean outsider(Player player, UUID animal) {
        if (!HusbandryOwnershipService.hasAnyOwner(animal) || HusbandryOwnershipService.isStaff(player)) return false;
        HusbandryGuilds guilds = HusbandryGuilds.get(false);
        CharacterRef character = HusbandryIdentity.session(player).map(session -> session.ref()).orElse(null);
        CharacterRef owner = HusbandryEntities.repository().property.title(animal).primary();
        if (guilds == null || character == null || !guilds.available(character)
                || owner != null && !guilds.available(owner)) return false;
        return !HusbandryOwnershipService.canUse(player, animal, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLeash(PlayerLeashEntityEvent event) {
        if (event.getEntity() instanceof LivingEntity animal) leashed(event.getPlayer(), animal);
    }

    /** Even a click another rule refuses shows that the owner stands beside the animal. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClick(PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.HAND && event.getRightClicked() instanceof LivingEntity animal) {
            foundBy(event.getPlayer(), animal);
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        remember(event.getEntities());
    }

    static void leashed(Player player, LivingEntity animal) {
        UUID id = animal.getUniqueId();
        if (HusbandryConfig.ledAwayDistance() <= 0 || foundBy(player, animal) || !outsider(player, id)) return;
        long now = clock.getAsLong();
        Walk walk = walks.get(id);
        if (walk == null || now - walk.held > WALK_MEMORY || walk.from.getWorld() != animal.getWorld()) {
            walks.put(id, new Walk(animal.getLocation().clone(), now));
        } else {
            walk.held = now;
        }
    }

    /** Clears the mark when this player may use the animal, and tells whether they may. */
    private static boolean foundBy(Player player, LivingEntity animal) {
        UUID id = animal.getUniqueId();
        if (!walks.containsKey(id) && !isLedAway(id)) return false;
        if (!HusbandryOwnershipService.canUse(player, id)) return false;
        found(id);
        // Somebody else may still hold the lead: from here on that is a new walk.
        if (animal.isLeashed() && animal.getLeashHolder() instanceof Player holder && outsider(holder, id)) {
            walks.put(id, new Walk(animal.getLocation().clone(), clock.getAsLong()));
        }
        return true;
    }

    /** Whoever owns the animal now knows where it is. */
    static void found(UUID animal) {
        walks.remove(animal);
        thefts.remove(animal);
        HusbandryLedAwayStore store = store();
        if (store != null && store.contains(animal)) {
            try {
                store.remove(animal);
            } catch (SqliteDatabaseException ex) {
                Bukkit.getLogger().severe("[Cooking] Failed to mark " + animal + " as found: " + ex.getMessage());
            }
        }
        if (Bukkit.getServer() != null && Bukkit.getEntity(animal) instanceof LivingEntity living) {
            HusbandryEntities.lookup(animal).ifPresent(record -> HusbandryStateDisplay.sync(living, record));
        }
    }

    /** Once a second. */
    static void second() {
        HusbandryLedAwayStore store = store();
        if (store == null || HusbandryConfig.ledAwayDistance() <= 0) return;
        long now = clock.getAsLong();
        walks.entrySet().removeIf(entry -> saved(() -> follow(entry.getKey(), entry.getValue(), now)));
        thefts.entrySet().removeIf(entry -> saved(() -> {
            store.add(entry.getKey(), entry.getValue().at(), entry.getValue().notes());
            return true;
        }));
        for (HusbandryLedAwayStore.Note note : store.notes()) {
            if (now >= note.due()) saved(() -> tell(store, note));
        }
    }

    /** What the step says, or false when the database failed: the next second tries it again. */
    private static boolean saved(BooleanSupplier step) {
        try {
            return step.getAsBoolean();
        } catch (SqliteDatabaseException ex) {
            Bukkit.getLogger().severe("[Cooking] Failed to save a led away animal: " + ex.getMessage());
            return false;
        }
    }

    /** Whether this walk needs no more watching. */
    private static boolean follow(UUID id, Walk walk, long now) {
        if (now - walk.held > WALK_MEMORY) return true;
        if (!(Bukkit.getEntity(id) instanceof LivingEntity animal)) return false;
        if (animal.isLeashed() && animal.getLeashHolder() instanceof Player holder && outsider(holder, id)) {
            walk.held = now;
        }
        if (now - walk.held > JUST_HELD || isLedAway(id)) return false;
        Location at = animal.getLocation();
        double distance = HusbandryConfig.ledAwayDistance();
        if (at.getWorld() != walk.from.getWorld() || at.distanceSquared(walk.from) < distance * distance) return false;
        take(animal, walk.from, now);
        return true;
    }

    private static void take(LivingEntity animal, Location from, long now) {
        UUID id = animal.getUniqueId();
        int direction = direction(from, animal.getLocation());
        String type = animal.getType().name();
        String name = HusbandryEntities.lookup(id).map(HusbandryAnimal::name).orElse("");
        long due = now + HusbandryConfig.ledAwayNoteSeconds() * 1000L;
        List<HusbandryLedAwayStore.Note> notes = keepers(id).stream()
                .map(owner -> new HusbandryLedAwayStore.Note(id, owner, name, type, direction, due)).toList();
        thefts.put(id, new Theft(now, notes));
        trace(from, now);
        HusbandryEntities.lookup(id).ifPresent(record -> HusbandryStateDisplay.sync(animal, record));
    }

    /** Its owner and co-owners, and for a guild's animal the member who claimed it. */
    private static Set<CharacterRef> keepers(UUID animal) {
        Set<CharacterRef> keepers = new LinkedHashSet<>();
        for (HusbandryOwner owner : HusbandryOwnershipService.listOwners(animal)) {
            if (owner.ref() != null) keepers.add(owner.ref());
        }
        HusbandryProperty.Asset asset = HusbandryEntities.repository().property.title(animal).asset();
        if (asset != null && asset.claimant() != null) keepers.add(asset.claimant());
        return keepers;
    }

    /** Whether the owner is there to hear it. */
    private static boolean tell(HusbandryLedAwayStore store, HusbandryLedAwayStore.Note note) {
        Player player = Bukkit.getPlayer(note.owner().ownerId());
        if (player == null || HusbandryIdentity.session(player)
                .filter(session -> session.ref().equals(note.owner())).isEmpty()) return false;
        store.told(note);
        Texts.send(player, "animals.led-away", Arg.text("animal", label(note)),
                Arg.text("direction", Texts.get(DIRECTIONS.get(note.direction())).plain()));
        return true;
    }

    private static String label(HusbandryLedAwayStore.Note note) {
        String species = HusbandryRoster.speciesLabel(note.type());
        String name = HusbandryRoster.plain(note.name());
        return name.isEmpty() || name.equalsIgnoreCase(species)
                ? Texts.get("roster.your-animal", Arg.text("species", species.toLowerCase(Locale.ROOT))).plain() : name;
    }

    /** Which of the eight compass points one place lies in from another: 0 is south, 2 west, 4 north, 6 east. */
    static int direction(Location from, Location to) {
        double angle = Math.toDegrees(Math.atan2(-(to.getX() - from.getX()), to.getZ() - from.getZ()));
        return (int) Math.round((angle + 360) % 360 / 45.0) % 8;
    }

    /** A piece of lead on the ground. */
    private static void trace(Location from, long now) {
        long expires = now + HusbandryConfig.ledAwayTraceSeconds() * 1000L;
        // Leading an animal off keeps its old place loaded for a while, but never load a chunk for this.
        if (expires <= now || !from.getWorld().isChunkLoaded(from.getBlockX() >> 4, from.getBlockZ() >> 4)) return;
        Location spot = from.clone().add(0, 0.02, 0);
        spot.setYaw(0);
        spot.setPitch(0);
        ItemDisplay trace = from.getWorld().spawn(spot, ItemDisplay.class, display -> {
            display.setItemStack(new ItemStack(Material.LEAD));
            display.setTransformation(new Transformation(new Vector3f(),
                    new AxisAngle4f((float) Math.toRadians(-90), 1f, 0f, 0f),
                    new Vector3f(0.6f, 0.6f, 0.6f), new AxisAngle4f()));
            display.getPersistentDataContainer().set(traceKey(), PersistentDataType.LONG, expires);
        });
        traces.put(trace.getUniqueId(), expires);
    }

    private static void remember(Collection<? extends Entity> entities) {
        for (Entity entity : entities) {
            if (!(entity instanceof ItemDisplay)) continue;
            Long expires = entity.getPersistentDataContainer().get(traceKey(), PersistentDataType.LONG);
            if (expires != null) traces.put(entity.getUniqueId(), expires);
        }
    }

    /** Once a minute: takes away the traces whose time is up. One in an unloaded chunk goes when it loads again. */
    static void minute() {
        long now = clock.getAsLong();
        for (Iterator<Map.Entry<UUID, Long>> it = traces.entrySet().iterator(); it.hasNext();) {
            Map.Entry<UUID, Long> trace = it.next();
            Entity entity = Bukkit.getEntity(trace.getKey());
            if (entity != null && now < trace.getValue()) continue;
            if (entity != null) entity.remove();
            it.remove();
        }
    }

    /** Finds the traces in chunks that were loaded before the listener was. */
    static void start() {
        for (World world : Bukkit.getWorlds()) remember(world.getEntitiesByClass(ItemDisplay.class));
    }

    static void clear() {
        walks.clear();
        thefts.clear();
        traces.clear();
    }
}
