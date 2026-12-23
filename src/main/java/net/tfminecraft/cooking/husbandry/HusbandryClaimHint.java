package net.tfminecraft.cooking.husbandry;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;

/** Tells players who tame or ride an unowned animal how to claim it, and their animal limit. */
public final class HusbandryClaimHint {

    static final long COOLDOWN_MILLIS = 60_000L;

    private static final Map<UUID, Long> LAST_SENT = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_BIRTH = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_UNTAMED_BIRTH = new ConcurrentHashMap<>();

    private HusbandryClaimHint() {}

    /** True when the chunk-load cleanup would remove this animal, using the same rule. */
    public static boolean needsClaim(Entity entity) {
        if (entity == null || !HusbandryConfig.isRemoveUnowned(entity.getType())) {
            return false;
        }
        UUID uuid = entity.getUniqueId();
        HusbandryRepository repository = HusbandryEntities.repository();
        boolean hasRow = HusbandryEntities.getLoaded(uuid).isPresent()
                || (repository != null && repository.exists(uuid));
        return HusbandryMounts.shouldWipeUnowned(
                true,
                HusbandryOwnershipService.hasAnyOwner(uuid),
                hasRow,
                HusbandryMounts.hasConfiguredStats(entity));
    }

    /** Any listed animal without a Cooking owner, including ridden mounts the cleanup keeps as wild. */
    public static boolean isUnclaimed(Entity entity) {
        return entity != null
                && HusbandryConfig.isRemoveUnowned(entity.getType())
                && !HusbandryOwnershipService.hasAnyOwner(entity.getUniqueId());
    }

    /** Sends the hint unless this player saw one within the cooldown. */
    public static void remind(Player player, Entity entity) {
        long now = System.currentTimeMillis();
        Long last = LAST_SENT.get(player.getUniqueId());
        if (last != null && now - last < COOLDOWN_MILLIS) {
            return;
        }
        send(player, entity, entity instanceof Tameable tameable && !tameable.isTamed());
    }

    /**
     * {@code untamed} comes from the caller: during {@code EntityTameEvent} the animal is not tamed yet,
     * so reading it from the entity would tell a player who just tamed it to tame it first.
     */
    public static void send(Player player, Entity entity, boolean untamed) {
        if (player == null || !isUnclaimed(entity)) {
            return;
        }
        // Riding enrolls a mount, and the cleanup keeps enrolled mounts as unowned wild animals.
        boolean staysWild = !needsClaim(entity);
        LAST_SENT.put(player.getUniqueId(), System.currentTimeMillis());
        boolean claimable = HusbandryConfig.species(entity.getType()) != null;
        var repository = HusbandryEntities.repository();
        if (repository == null) return;
        int owned = repository.countForPlayer(player.getUniqueId());
        var directory = HusbandryGuilds.get(false);
        var ref = directory == null ? null : HusbandryIdentity.session(player).map(s -> s.ref()).orElse(null);
        if (directory != null && ref != null && directory.of(ref) != null && claimable) {
            Texts.send(player, unclaimed(HusbandryEntities.displayName(entity.getType()), staysWild));
            Texts.send(player, untamed ? "animals.tameFirst" : "animals.wild");
            HusbandryMessages.usage(player, repository);
            return;
        }
        for (Message line : lines(HusbandryEntities.displayName(entity.getType()),
                claimable, untamed, staysWild, owned, HusbandryConfig.maxAnimals())) Texts.send(player, line);
    }

    /**
     * Tells a breeder to claim a newborn the cleanup would remove. Every birth restarts the cooldown, so
     * breeding a whole herd shows this once. Animals that must be tamed first have their own advice and cooldown.
     */
    static void born(Player breeder, Entity child) {
        if (!breeder.isOnline() || !needsClaim(child)) {
            return;
        }
        // A young llama cannot be ridden, and so not tamed, until it has grown up.
        boolean untamed = child instanceof Tameable tameable && !tameable.isTamed();
        long now = System.currentTimeMillis();
        Long last = (untamed ? LAST_UNTAMED_BIRTH : LAST_BIRTH).put(breeder.getUniqueId(), now);
        if (last != null && now - last < COOLDOWN_MILLIS) {
            return;
        }
        Texts.send(breeder, "animals.newborn");
        Texts.send(breeder, untamed ? "animals.newborn-untamed" : "animals.newborn-claim");
    }

    public static void forget(UUID playerUuid) {
        LAST_SENT.remove(playerUuid);
        LAST_BIRTH.remove(playerUuid);
        LAST_UNTAMED_BIRTH.remove(playerUuid);
    }

    static List<Message> lines(
            String species,
            boolean claimable,
            boolean untamed,
            boolean staysWild,
            int owned,
            int cap) {
        Message warning = unclaimed(species, staysWild);
        if (!claimable) {
            return List.of(warning, Texts.get("animals.not-claimable"));
        }
        Arg count = Arg.text("count", owned);
        Arg max = Arg.text("max", cap);
        if (owned >= cap) {
            return List.of(warning, Texts.get("animals.own-too-many", count, max), Texts.get("animals.how-to-release"));
        }
        return List.of(warning, Texts.get(untamed ? "animals.how-to-claim-untamed" : "animals.how-to-claim"),
                Texts.get("animals.owned-count", count, max));
    }

    private static Message unclaimed(String species, boolean staysWild) {
        return Texts.get(staysWild ? "animals.unclaimed" : "animals.unclaimed-leaves",
                Arg.text("species", species.toLowerCase(Locale.ROOT)));
    }
}
