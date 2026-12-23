package net.tfminecraft.cooking.husbandry;

import static net.tfminecraft.cooking.husbandry.HusbandryOwnershipStore.*;

import java.util.*;
import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.character.CharacterRef;
import net.tfminecraft.tlibs.character.CharacterSession;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

final class HusbandryActions {
    private HusbandryActions() {}
    private record Request(String action, UUID animal, CharacterSession actor, CharacterSession target,
                           UUID source, UUID destination, HusbandryProperty.Title title, long expires,
                           CharacterRef revoke, String code) {}
    private static final Map<UUID, Request> pending = new HashMap<>();
    private static final Map<UUID, Request> offers = new HashMap<>();

    static void forget(UUID id) {
        pending.remove(id);
        offers.remove(id);
        offers.values().removeIf(r -> r.actor().ref().ownerId().equals(id));
    }

    static boolean command(Player player, String[] args, HusbandryRepository repo) {
        String action = args[0].toLowerCase(Locale.ROOT);
        if (!Set.of("donate", "transfer", "assign", "release", "unshare", "recover", "disband",
                "confirm", "accept", "guild", "recovery", "stats").contains(action)) return false;
        synchronized (repo.ownershipDatabase()) {
            if (!run(player, action, args, repo)) Texts.send(player, "animals.denied");
        }
        return true;
    }

    private static boolean run(Player player, String action, String[] args, HusbandryRepository repo) {
        var actor = HusbandryIdentity.session(player).orElse(null);
        if (actor == null) return false;
        boolean staff = HusbandryOwnershipService.isStaff(player);
        if (staff && action.equals("stats")) {
            HusbandryTickTask.report(player, repo);
            return true;
        }
        var directory = HusbandryGuilds.get(true);
        if (directory == null) { Texts.send(player, "animals.unavailable"); return true; }
        var group = directory.of(actor.ref());
        if (action.equals("guild") || action.equals("recovery")) {
            boolean recovery = action.equals("recovery");
            if (recovery ? !staff : group == null || !directory.available(actor.ref())) return false;
            if (recovery) Texts.send(player, "animals.recovery");
            else HusbandryMessages.usage(player, repo);
            for (var animal : repo.listOwnedAnimals()) {
                var title = repo.property.title(animal.uuid());
                var asset = title.asset();
                if (recovery ? asset == null || (!asset.recovery() && directory.guilds.containsKey(asset.guild()))
                        : !group.id().equals(title.group(directory)) || title.held() || asset != null && asset.recovery()) continue;
                Texts.send(player, "animals.row", Arg.text("animal", animal.name()), Arg.text("id", animal.uuid()),
                        asset == null ? Arg.text("owner", HusbandryIdentity.name(title.primary()))
                                : Arg.component("owner", HusbandryMessages.asset(asset, directory).component()));
                if (recovery) Texts.send(player, "animals.origin", Arg.text("guild", asset.guild()),
                        Arg.text("character", asset.claimant().characterId()), Arg.text("account", asset.claimant().ownerId()),
                        Arg.text("since", java.time.Instant.ofEpochMilli(asset.since())),
                        Arg.text("action", asset.recovery() ? "recover" : "disband"));
            }
            return true;
        }

        boolean accepting = action.equals("accept");
        if (accepting || action.equals("confirm")) {
            var requests = accepting ? offers : pending;
            Request request = requests.get(player.getUniqueId());
            if (request == null || args.length != 2 || !request.code().equals(args[1])) return false;
            requests.remove(player.getUniqueId());
            if (System.nanoTime() > request.expires()
                    || !actor.equals(accepting ? request.target() : request.actor())) return false;
            return complete(repo, directory, request, accepting);
        }

        CharacterSession target = actor;
        UUID animal = selected(player, args, staff);
        if (animal == null) return false;
        var title = repo.property.title(animal);
        CharacterRef revoke = null;
        if (action.equals("unshare")) {
            if (!title.manages(actor.ref(), directory)) return false;
            String query = args[args.length - 1];
            Player online = Bukkit.getPlayerExact(query);
            var slots = title.owners().stream().filter(o -> "coowner".equals(o.role())).toList();
            var matches = slots.stream().filter(o -> o.characterUuid().toString().equalsIgnoreCase(query)
                    || online != null && online.getUniqueId().equals(o.playerUuid())
                    || HusbandryIdentity.name(o.ref()).equalsIgnoreCase(query)).toList();
            if (matches.size() != 1) {
                for (var o : slots) Texts.send(player, "animals.slot",
                        Arg.text("character", HusbandryIdentity.name(o.ref())), Arg.text("id", o.characterUuid()));
                return false;
            }
            revoke = matches.getFirst().ref();
        } else if (Set.of("transfer", "assign", "recover").contains(action)) {
            int index = args.length > 1 && args[1].length() == 36 ? 2 : 1;
            if (args.length <= index) return false;
            Player other = Bukkit.getPlayerExact(args[index]);
            target = HusbandryIdentity.session(other).orElse(null);
            if (target == null || target.equals(actor)) return false;
        }
        var dest = directory.of(target.ref());
        Request request = new Request(action, animal, actor, target, title.group(directory),
                dest == null ? null : dest.id(), title, System.nanoTime() + 15_000_000_000L, revoke, UUID.randomUUID().toString().substring(0, 8));
        if (!allowed(repo, directory, request, staff)) return false;
        pending.put(player.getUniqueId(), request);
        String label = repo.getAnimal(animal).orElseThrow().name();
        Texts.send(player, "animals.confirm", Arg.text("action", action), Arg.text("animal", label),
                Arg.text("target", action.equals("donate") ? dest.name() : HusbandryIdentity.name(revoke == null ? target.ref() : revoke)),
                Arg.text("code", request.code()));
        if (title.owners().stream().anyMatch(o -> "coowner".equals(o.role())))
            Texts.send(player, "animals.shared");
        return true;
    }

    static UUID selected(Player player, String[] args, boolean staff) {
        boolean remote = args[0].equalsIgnoreCase("recover") || args[0].equalsIgnoreCase("disband");
        if (remote || args.length > 1 && args[1].length() == 36
                && (!args[0].equalsIgnoreCase("unshare") || args.length > 2)) {
            if (remote && !staff || args.length < 2) return null;
            try { return UUID.fromString(args[1]); }
            catch (IllegalArgumentException ex) { return null; }
        }
        var entity = player.getTargetEntity(6);
        return entity == null ? null : entity.getUniqueId();
    }

    private static boolean allowed(HusbandryRepository repo, HusbandryGuilds directory, Request r, boolean staff) {
        var title = repo.property.title(r.animal());
        var actor = r.actor().ref();
        var target = r.target().ref();
        var dest = directory.of(target);
        if (!repo.hasAnyOwner(r.animal()) || title.held() || !sameTitle(title, r.title()) || repo.isEstateHeld(r.animal())
                || !Objects.equals(title.group(directory), r.source())
                || !Objects.equals(dest == null ? null : dest.id(), r.destination())) return false;
        var asset = title.asset();
        if (r.action().equals("disband")) return staff && asset != null && !asset.recovery()
                && !directory.guilds.containsKey(asset.guild());
        if (r.action().equals("recover")) return staff && asset != null && asset.recovery()
                && repo.property.fits(directory, title, target, true);
        if (!title.manages(actor, directory)) return false;
        return switch (r.action()) {
            case "donate" -> title.primary() != null && dest != null && directory.available(actor);
            case "transfer" -> title.primary() != null && repo.property.fits(directory, title, target, true);
            case "assign" -> asset != null && asset.guild().equals(r.destination())
                    && repo.property.fits(directory, title, target, true);
            case "release" -> title.owners().stream().noneMatch(o -> "coowner".equals(o.role()));
            default -> r.action().equals("unshare") && title.explicit(r.revoke()) && !r.revoke().equals(title.primary());
        };
    }

    private static boolean sameTitle(HusbandryProperty.Title a, HusbandryProperty.Title b) {
        return Objects.equals(a.primary(), b.primary()) && Objects.equals(a.asset(), b.asset())
                && a.owners().size() == b.owners().size() && a.owners().stream().allMatch(o -> b.explicit(o.ref()));
    }

    private static boolean complete(HusbandryRepository repo, HusbandryGuilds directory, Request r, boolean accepting) {
        Player actor = Bukkit.getPlayer(r.actor().ref().ownerId());
        Player target = Bukkit.getPlayer(r.target().ref().ownerId());
        if (!HusbandryIdentity.current(r.actor(), actor) || !HusbandryIdentity.current(r.target(), target)
                || !allowed(repo, directory, r, HusbandryOwnershipService.isStaff(actor))) return false;
        var animal = HusbandryEntities.lookup(r.animal()).orElse(null);
        if (animal == null) return false;
        if (!accepting && Set.of("transfer", "assign", "recover").contains(r.action())) {
            var other = offers.get(target.getUniqueId());
            if (other != null && System.nanoTime() <= other.expires()) return false;
            String code = UUID.randomUUID().toString().substring(0, 8);
            offers.put(target.getUniqueId(), new Request(r.action(), r.animal(), r.actor(), r.target(), r.source(),
                    r.destination(), r.title(), System.nanoTime() + 15_000_000_000L, null, code));
            Texts.send(target, "animals.offer", Arg.text("player", actor.getName()),
                    Arg.text("animal", animal.name()), Arg.text("code", code));
            if (r.title().owners().stream().anyMatch(o -> "coowner".equals(o.role())))
                Texts.send(target, "animals.shared");
            return true;
        }
        commit(repo.property, r.animal(), r.action(), r.actor().ref(),
                r.revoke() == null ? r.target().ref() : r.revoke(), r.destination());
        if (r.action().equals("release")) animal.setState(HusbandryAnimalState.UNTAMED);
        Texts.send(actor, "animals.done", Arg.text("animal", animal.name()));
        if (accepting) Texts.send(target, "animals.done", Arg.text("animal", animal.name()));
        return true;
    }

    static void commit(HusbandryProperty property, UUID animal, String action, CharacterRef actor,
                       CharacterRef target, UUID destination) {
        String key = animal.toString();
        property.change(animal, action, actor, action.equals("donate") ? destination : target, c -> {
            switch (action) {
                case "disband" -> update(c, "UPDATE guild_animals SET recovery=1 WHERE animal_uuid=?", key);
                case "unshare" -> update(c, "DELETE FROM character_owners WHERE animal_uuid=? AND character_uuid=? AND role='coowner'",
                        key, target.characterId().toString());
                case "donate", "release", "transfer", "assign", "recover" -> {
                    update(c, "DELETE FROM character_owners WHERE animal_uuid=? AND role='owner'", key);
                    update(c, "DELETE FROM guild_animals WHERE animal_uuid=?", key);
                    if (action.equals("donate")) HusbandryProperty.issue(c, animal, destination, actor);
                    else if (action.equals("release")) update(c, "UPDATE animals SET state='untamed' WHERE uuid=?", key);
                    else put(c, key, target, "owner");
                }
                default -> throw new IllegalArgumentException(action);
            }
        });
    }
}
