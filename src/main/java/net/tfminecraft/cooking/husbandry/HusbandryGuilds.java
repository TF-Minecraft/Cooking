package net.tfminecraft.cooking.husbandry;

import java.util.*;
import net.tfminecraft.simplefactions.api.SimpleFactionsApi;
import net.tfminecraft.simplefactions.identity.Members;
import net.tfminecraft.simplefactions.managers.FactionManager;
import net.tfminecraft.tlibs.character.CharacterRef;
import org.bukkit.Bukkit;

/** Main-thread snapshot. Never infer dissolution from a failed lookup. */
final class HusbandryGuilds {
    record Guild(UUID id, String name, boolean base, UUID leader, Map<UUID, UUID> seats) {
        int cap() { return Math.max(15, 10 * new HashSet<>(seats.values()).size()); }
        boolean leads(CharacterRef ref) { return ref.characterId().equals(leader) && contains(ref); }
        boolean contains(CharacterRef ref) { return ref.ownerId().equals(seats.get(ref.characterId())); }
    }

    private record Roster(UUID id, String name, boolean base, String leader, List<String> members) {}
    private static List<Roster> rosters = List.of();
    private static int tick, checked;
    private static HusbandryGuilds current;
    final Map<UUID, Guild> guilds = new HashMap<>();
    private final Set<UUID> incomplete = new HashSet<>();
    private final Set<UUID> unresolved = new HashSet<>();
    private final Map<UUID, Guild> membership = new HashMap<>();

    HusbandryGuilds(Collection<Guild> groups) {
        var order = Comparator.comparing(Guild::base).thenComparing(Guild::id);
        for (Guild group : groups) {
            if (guilds.put(group.id(), group) != null) throw new IllegalStateException("Duplicate guild");
            for (UUID character : group.seats().keySet()) {
                membership.merge(character, group, (a, b) -> order.compare(a, b) <= 0 ? a : b);
            }
        }
    }

    boolean available(CharacterRef ref) {
        Guild g = membership.get(ref.characterId());
        return !unresolved.contains(ref.characterId()) && (g == null || !incomplete.contains(g.id()) && g.contains(ref));
    }

    Guild of(CharacterRef ref) {
        Guild g = membership.get(ref.characterId());
        return g != null && g.contains(ref) ? g : null;
    }

    static HusbandryGuilds get(boolean fresh) {
        try {
            if (!Bukkit.getPluginManager().isPluginEnabled("SimpleFactions") || !SimpleFactionsApi.ready()) {
                return current = null;
            }
            int now = Bukkit.getCurrentTick();
            if (!fresh && current != null && checked == now) return current;
            checked = now;
            List<Roster> raw = new ArrayList<>();
            for (var guild : FactionManager.getAllGuilds()) {
                raw.add(new Roster(guild.getIncarnationId(), guild.getName(), guild.isBase(),
                        guild.getLeader(), List.copyOf(guild.getMembers())));
            }
            if (current != null && raw.equals(rosters) && now - tick < 1200) return current;
            tick = now;
            List<Guild> groups = new ArrayList<>();
            Set<UUID> incomplete = new HashSet<>();
            Set<UUID> unresolved = new HashSet<>();
            for (var guild : raw) {
                Map<UUID, UUID> seats = new HashMap<>();
                for (String key : guild.members()) {
                    UUID character = Members.characterId(key);
                    if (character == null) {
                        incomplete.add(guild.id());
                        continue;
                    }
                    var account = Members.accountId(key);
                    if (account.isEmpty()) {
                        incomplete.add(guild.id());
                        unresolved.add(character);
                        continue;
                    }
                    seats.put(character, account.get());
                }
                groups.add(new Guild(guild.id(), guild.name(), guild.base(),
                        Members.characterId(guild.leader()), Map.copyOf(seats)));
            }
            rosters = raw;
            current = new HusbandryGuilds(groups);
            current.incomplete.addAll(incomplete);
            current.unresolved.addAll(unresolved);
            return current;
        } catch (RuntimeException | LinkageError unavailable) {
            return current = null;
        }
    }
}
