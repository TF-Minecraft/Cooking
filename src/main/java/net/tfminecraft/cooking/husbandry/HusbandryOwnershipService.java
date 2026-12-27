package net.tfminecraft.cooking.husbandry;

import java.util.List;
import java.util.HashMap;
import java.util.Map;
import net.tfminecraft.tlibs.character.CharacterRef;
import static net.tfminecraft.cooking.husbandry.HusbandryOwnershipStore.*;
import java.util.UUID;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

public final class HusbandryOwnershipService {

    public enum Result {
        OK,
        NO_REPOSITORY,
        AT_CAP, CONFIRM, CHANGED, UNAVAILABLE,
        ALREADY_OWNER,
        NOT_OWNER,
        ALREADY_TARGET_OWNER,
        CHARACTER_REQUIRED,
        HELD_OWNER
    }

    private HusbandryOwnershipService() {}

    public static boolean isStaff(Player player) {
        return player != null && player.hasPermission("cooking.admin");
    }

    private record Pending(Object session, UUID animal, UUID guild, String name, long expires) {}
    private static final Map<UUID, Map<UUID, Pending>> warnings = new HashMap<>();

    static void forget(UUID account) { warnings.remove(account); }

    public static boolean canAccept(Player player) {
        var repo = HusbandryEntities.repository();
        var ref = HusbandryIdentity.session(player).map(s -> s.ref()).orElse(null);
        var directory = HusbandryGuilds.get(true);
        return repo != null && ref != null && directory != null && repo.property.fits(directory,
                repo.property.title(null), ref, repo.countForPlayer(ref.ownerId()) < HusbandryConfig.maxAnimals());
    }

    static boolean canUse(Player player, UUID animal) {
        return canUse(player, animal, true);
    }

    static boolean canUse(Player player, UUID animal, boolean fresh) {
        var repo = HusbandryEntities.repository();
        var ref = HusbandryIdentity.session(player).map(s -> s.ref()).orElse(null);
        if (repo == null || ref == null) return false;
        var title = repo.property.title(animal);
        if (title.asset() == null && title.explicit(ref)) return true;
        return title.usable(ref, HusbandryGuilds.get(fresh));
    }

    static boolean mayHarvest(Player player, UUID animal) {
        return !hasAnyOwner(animal) || canUse(player, animal) || isStaff(player);
    }

    static boolean canManage(Player player, UUID animal) {
        if (animal == null) return false;
        var repo = HusbandryEntities.repository();
        var ref = HusbandryIdentity.session(player).map(s -> s.ref()).orElse(null);
        if (repo == null || ref == null || !repo.hasAnyOwner(animal)) return false;
        var title = repo.property.title(animal);
        return title.manages(ref, title.asset() == null ? null : HusbandryGuilds.get(true)) && !repo.isEstateHeld(animal);
    }

    public static boolean isOwner(Player player, UUID animalUuid) {
        return HusbandryIdentity.session(player).map(session -> isOwner(session.ref(), animalUuid)).orElse(false);
    }

    /** Account-only callers cannot acquire a character's permission. */
    @Deprecated
    public static boolean isOwner(UUID account, UUID animal) { return false; }

    public static boolean isOwner(net.tfminecraft.tlibs.character.CharacterRef ref, UUID animalUuid) {
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null || ref == null || animalUuid == null) return false;
        return repository.listOwners(animalUuid).stream().anyMatch(owner -> ref.equals(owner.ref()));
    }

    public static boolean hasAnyOwner(UUID animalUuid) {
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null || animalUuid == null) {
            return false;
        }
        return repository.hasAnyOwner(animalUuid);
    }

    /** The guild that owns the animal, or null. Magic asks this by reflection. */
    public static UUID guildOf(UUID animalUuid) {
        HusbandryRepository repository = HusbandryEntities.repository();
        HusbandryProperty.Asset asset = repository == null ? null : repository.property.title(animalUuid).asset();
        return asset == null ? null : asset.guild();
    }

    /** Whether the player's character may use the animal: an owner, a co-owner or a guild member. Magic asks this too. */
    public static boolean isKeeper(Player player, UUID animalUuid) {
        return canUse(player, animalUuid);
    }

    /** Whether its owners lost track of the animal and were told so. Magic asks this by reflection. */
    public static boolean isLedAway(UUID animalUuid) {
        return HusbandryLedAway.isLedAway(animalUuid);
    }

    /** Epoch millis when an outsider first led the animal away, or 0 if not led away. Magic asks this by reflection. */
    public static long ledAwaySince(UUID animalUuid) {
        return HusbandryLedAway.ledAwaySince(animalUuid);
    }

    public static List<HusbandryOwner> listOwners(UUID animalUuid) {
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null) {
            return List.of();
        }
        return repository.listOwners(animalUuid);
    }

    public static Result claimOwner(Player player, HusbandryAnimal animal, LivingEntity entity, String name) {
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null || player == null || animal == null) {
            return Result.NO_REPOSITORY;
        }
        var session = HusbandryIdentity.session(player).orElse(null);
        if (session == null) return Result.CHARACTER_REQUIRED;
        synchronized (repository.ownershipDatabase()) {
            UUID id = animal.uuid();
            var ref = session.ref();
            var accountWarnings = warnings.computeIfAbsent(ref.ownerId(), ignored -> new HashMap<>());
            long now = System.nanoTime();
            accountWarnings.values().removeIf(w -> now > w.expires());
            var pending = accountWarnings.get(id);
            if (repository.isEstateHeld(id) || repository.hasHeldOwner(id)) return Result.HELD_OWNER;
            if (repository.hasAnyOwner(id)) {
                if (!canManage(player, id)) return Result.NOT_OWNER;
                applyName(animal, entity, name);
                repository.upsertAnimal(animal);
                return Result.OK;
            }
            var directory = HusbandryGuilds.get(true);
            if (directory == null || !directory.available(ref)) return Result.UNAVAILABLE;
            boolean personal = repository.countForPlayer(ref.ownerId()) < HusbandryConfig.maxAnimals();
            if (!repository.property.fits(directory, repository.property.title(id), ref, personal)) return Result.AT_CAP;
            UUID guild = personal ? null : directory.of(ref).id();
            if (personal && pending != null) {
                accountWarnings.remove(id);
                return Result.CHANGED;
            }
            if (!personal && (pending == null || !session.equals(pending.session()) || !id.equals(pending.animal())
                    || !guild.equals(pending.guild()) || !name.equals(pending.name()) || now > pending.expires())) {
                accountWarnings.put(id, new Pending(session, id, guild, name, now + 15_000_000_000L));
                return Result.CONFIRM;
            }
            accountWarnings.remove(id);
            String oldName = animal.name();
            var state = animal.state();
            animal.setName(sanitizeName(name, animal, entity));
            animal.setState(HusbandryAnimalState.OWNED);
            try {
                repository.property.change(id, "claim", ref, personal ? ref : guild, c -> {
                    HusbandryRepository.publish(c, animal);
                    if (personal) put(c, id.toString(), ref, "owner");
                    else HusbandryProperty.issue(c, id, guild, ref);
                });
            } catch (RuntimeException ex) {
                animal.setName(oldName);
                animal.setState(state);
                throw ex;
            }
            HusbandryLedAway.found(id);
            if (entity != null && entity.isValid()) HusbandryStateDisplay.sync(entity, animal);
            return Result.OK;
        }
    }

    public static Result addCoOwner(Player actor, Player target, HusbandryAnimal animal) {
        return share(actor, target, animal, null);
    }

    static Result share(Player actor, Player target, HusbandryAnimal animal, CharacterRef issuer) {
        var repo = HusbandryEntities.repository();
        if (repo == null || animal == null || actor == null || target == null) return Result.NO_REPOSITORY;
        var from = HusbandryIdentity.session(actor).orElse(null);
        var to = HusbandryIdentity.session(target).orElse(null);
        if (from == null || to == null) return Result.CHARACTER_REQUIRED;
        UUID id = animal.uuid();
        if (repo.isEstateHeld(id) || repo.hasHeldOwner(id)) return Result.HELD_OWNER;
        var title = repo.property.title(id);
        var manager = issuer == null ? from.ref() : issuer;
        if (issuer != null && !from.ref().equals(to.ref())) return Result.NOT_OWNER;
        if (!title.manages(manager, HusbandryGuilds.get(true)) || manager.equals(to.ref()) && title.asset() != null) return Result.NOT_OWNER;
        if (title.explicit(to.ref())) return Result.ALREADY_TARGET_OWNER;
        repo.property.change(id, "share", manager, to.ref(), c -> put(c, id.toString(), to.ref(), "coowner"));
        return Result.OK;
    }

    public static Result removeSelf(Player player, HusbandryAnimal animal) {
        var repo = HusbandryEntities.repository();
        if (repo == null || animal == null || player == null) return Result.NO_REPOSITORY;
        UUID id = animal.uuid();
        var ref = HusbandryIdentity.session(player).map(s -> s.ref()).orElse(null);
        if (ref == null) return Result.CHARACTER_REQUIRED;
        if (repo.isEstateHeld(id)) return Result.HELD_OWNER;
        var title = repo.property.title(id);
        if (!title.explicit(ref)) return Result.NOT_OWNER;
        boolean release = ref.equals(title.primary());
        if (!release && title.held() && title.primary() == null && title.asset() == null
                && title.owners().size() == 1 && !repo.hasHeldOwner(id)) return Result.HELD_OWNER;
        if (release && (title.held() || title.owners().size() != 1)) return Result.HELD_OWNER;
        repo.property.change(id, release ? "release" : "leave", ref, null, c -> {
            update(c, "DELETE FROM character_owners WHERE animal_uuid=? AND character_uuid=?",
                    id.toString(), ref.characterId().toString());
            if (release) update(c, "UPDATE animals SET state='untamed' WHERE uuid=?", id.toString());
        });
        if (release) animal.setState(HusbandryAnimalState.UNTAMED);
        return Result.OK;
    }

    public static void applyName(HusbandryAnimal animal, LivingEntity entity, String name) {
        String sanitized = sanitizeName(name, animal, entity);
        animal.setName(sanitized);
        if (entity != null && entity.isValid()) {
            HusbandryStateDisplay.sync(entity, animal);
        }
    }

    private static String sanitizeName(String name, HusbandryAnimal animal, LivingEntity entity) {
        if (name != null && !name.isBlank() && !"???".equals(name.trim())) {
            return name.trim();
        }
        if (animal != null && animal.name() != null && !animal.name().isBlank()
                && !"???".equals(animal.name().trim())) {
            return animal.name();
        }
        if (entity != null) {
            return HusbandryEntities.displayName(entity.getType());
        }
        return "Animal";
    }
}
