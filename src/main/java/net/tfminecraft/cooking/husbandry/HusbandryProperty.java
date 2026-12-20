package net.tfminecraft.cooking.husbandry;

import static net.tfminecraft.cooking.husbandry.HusbandryOwnershipStore.*;

import java.sql.*;
import java.util.*;
import net.tfminecraft.tlibs.character.CharacterRef;
import net.tfminecraft.tlibs.database.SqliteDatabase;
import net.tfminecraft.tlibs.database.SqliteDatabaseException;

/** Ownership rows and audit entries change together, under the repository connection lock. */
final class HusbandryProperty {
    record Asset(UUID guild, CharacterRef claimant, long since, boolean recovery) {}
    record Title(CharacterRef primary, Asset asset, List<HusbandryOwner> owners, boolean held) {
        UUID group(HusbandryGuilds directory) {
            if (asset != null) return asset.guild();
            var g = primary == null ? null : directory.of(primary);
            return g == null ? null : g.id();
        }
        boolean manages(CharacterRef actor, HusbandryGuilds directory) {
            if (held) return false;
            if (primary != null) return primary.equals(actor);
            var g = directory == null ? null : directory.of(actor);
            return asset != null && directory != null && directory.available(actor) && !asset.recovery() && g != null && g.id().equals(asset.guild()) && g.leads(actor);
        }
        boolean explicit(CharacterRef actor) {
            return owners.stream().anyMatch(owner -> actor.equals(owner.ref()));
        }
        boolean usable(CharacterRef actor, HusbandryGuilds directory) {
            if (asset != null && (asset.recovery() || directory == null || !directory.guilds.containsKey(asset.guild()))) return false;
            if (explicit(actor)) return true;
            var g = directory == null ? null : directory.of(actor);
            return !held && g != null && directory.available(actor) && g.id().equals(group(directory));
        }
    }

    private final SqliteDatabase db;
    private Map<UUID, Title> index;
    private HusbandryGuilds counted;
    private final Map<UUID, Integer> guildCounts = new HashMap<>();
    private final Map<UUID, Integer> counts = new HashMap<>();
    private static final Title EMPTY = new Title(null, null, List.of(), false);

    HusbandryProperty(SqliteDatabase db) {
        this.db = db;
        db.execute("""
            CREATE TABLE IF NOT EXISTS guild_animals (
              animal_uuid TEXT PRIMARY KEY REFERENCES animals(uuid) ON DELETE CASCADE,
              guild_uuid TEXT NOT NULL, claimant_account TEXT NOT NULL, claimant_character TEXT NOT NULL,
              since INTEGER NOT NULL, recovery INTEGER NOT NULL DEFAULT 0)
            """);
        db.execute("""
            CREATE TABLE IF NOT EXISTS animal_audit (
              id INTEGER PRIMARY KEY, animal_uuid TEXT NOT NULL, action TEXT NOT NULL,
              actor TEXT NOT NULL, previous TEXT, destination TEXT, at INTEGER NOT NULL)
            """);
        db.execute("CREATE INDEX IF NOT EXISTS husbandry_account ON character_owners(account_uuid, role)");
        db.execute("CREATE INDEX IF NOT EXISTS husbandry_character ON character_owners(character_uuid)");
    }

    void invalidate() { synchronized (db) { index = null; counted = null; } }

    private static UUID id(String s) { return UUID.fromString(s); }

    Map<UUID, Title> all() {
        synchronized (db) {
            if (index != null) return index;
            try {
                Connection c = db.getConnection();
                Map<UUID, List<HusbandryOwner>> owners = new HashMap<>();
                Map<UUID, Asset> assets = new HashMap<>();
                Set<UUID> held = new HashSet<>();
                counts.clear();
                for (var r : rows(c, "SELECT animal_uuid,account_uuid,character_uuid,role FROM character_owners")) {
                    UUID animal;
                    try { animal = id(r[0]); } catch (IllegalArgumentException invalid) { continue; }
                    try {
                        if (!recognized(r[3])) { held.add(animal); continue; }
                        owners.computeIfAbsent(animal, k -> new ArrayList<>())
                                .add(new HusbandryOwner(animal, id(r[1]), id(r[2]), r[3]));
                        if ("owner".equals(r[3])) counts.merge(id(r[1]), 1, Integer::sum);
                    } catch (IllegalArgumentException | NullPointerException malformed) { held.add(animal); }
                }
                for (var r : rows(c, """
                        SELECT o.animal_uuid,o.player_uuid FROM owners o LEFT JOIN husbandry_owner_plan p
                        ON p.animal_uuid=o.animal_uuid AND p.account_uuid=o.player_uuid
                        WHERE p.status IS NULL OR p.status='held'
                        """)) {
                    UUID animal;
                    try { animal = id(r[0]); } catch (IllegalArgumentException invalid) { continue; }
                    held.add(animal);
                    if (owners.getOrDefault(animal, List.of()).stream()
                            .anyMatch(o -> "owner".equals(o.role()) && o.playerUuid().toString().equals(r[1]))) continue;
                    try { counts.merge(id(r[1]), 1, Integer::sum); }
                    catch (IllegalArgumentException ignored) { /* held */ }
                }
                for (var r : rows(c, "SELECT animal_uuid,guild_uuid,claimant_account,claimant_character,since,recovery FROM guild_animals")) {
                    assets.put(id(r[0]), new Asset(id(r[1]), new CharacterRef(id(r[2]), id(r[3])),
                            Long.parseLong(r[4]), !"0".equals(r[5])));
                }
                Set<UUID> keys = new HashSet<>(owners.keySet());
                keys.addAll(assets.keySet());
                keys.addAll(held);
                Map<UUID, Title> result = new HashMap<>();
                for (UUID animal : keys) {
                    var slots = owners.getOrDefault(animal, List.of());
                    var primary = slots.stream().filter(o -> "owner".equals(o.role())).toList();
                    boolean conflict = primary.size() + (assets.containsKey(animal) ? 1 : 0) != 1;
                    result.put(animal, new Title(primary.size() == 1 ? primary.getFirst().ref() : null,
                            assets.get(animal), List.copyOf(slots), conflict || held.contains(animal)));
                }
                return index = Map.copyOf(result);
            } catch (SQLException ex) { throw new SqliteDatabaseException("Cannot index animals", ex); }
        }
    }

    String authority(UUID animal) {
        var title = title(animal);
        return title.asset() == null ? String.valueOf(title.primary() == null ? null : title.primary().characterId())
                : title.asset().guild() + ":" + title.asset().since();
    }

    Title title(UUID animal) { return animal == null ? EMPTY : all().getOrDefault(animal, EMPTY); }
    int personal(UUID account) {
        synchronized (db) { all(); return counts.getOrDefault(account, 0); }
    }

    int usage(HusbandryGuilds directory, UUID guild) {
        synchronized (db) {
            if (counted != directory) {
                guildCounts.clear();
                for (Title title : all().values()) {
                    UUID group = title.group(directory);
                    if (group != null) guildCounts.merge(group, 1, Integer::sum);
                }
                counted = directory;
            }
            return guildCounts.getOrDefault(guild, 0);
        }
    }

    boolean fits(HusbandryGuilds directory, Title before, CharacterRef target, boolean personal) {
        if (directory == null || !directory.available(target)) return false;
        var g = directory.of(target);
        if (!personal && g == null) return false;
        if (personal && (before.primary() == null || !before.primary().ownerId().equals(target.ownerId()))
                && personal(target.ownerId()) >= HusbandryConfig.maxAnimals()) return false;
        return g == null || g.id().equals(before.group(directory)) || usage(directory, g.id()) < g.cap();
    }

    interface Change { void apply(Connection c) throws SQLException; }

    void change(UUID animal, String action, CharacterRef actor, Object destination, Change mutation) {
        synchronized (db) {
            Title before = title(animal);
            String[] receipt = new String[1];
            try {
                db.runTransaction(c -> {
                    try {
                        String key = animal.toString();
                        mutation.apply(c);
                        int primary = scalar(c, "SELECT count(*) FROM character_owners WHERE animal_uuid=? AND role='owner'", key)
                                + scalar(c, "SELECT count(*) FROM guild_animals WHERE animal_uuid=?", key);
                        boolean heldLeave = action.equals("leave") && before.held() && (primary > 0
                                || scalar(c, "SELECT count(*) FROM character_owners WHERE animal_uuid=?", key) > 0
                                || scalar(c, """
                                        SELECT count(*) FROM owners o LEFT JOIN husbandry_owner_plan p
                                        ON p.animal_uuid=o.animal_uuid AND p.account_uuid=o.player_uuid
                                        WHERE o.animal_uuid=? AND (p.status IS NULL OR p.status='held')
                                        """, key) > 0);
                        if (!heldLeave && primary != 1 && (primary != 0 || !action.equals("release")
                                || scalar(c, "SELECT count(*) FROM character_owners WHERE animal_uuid=?", key) != 0))
                            throw new SQLException("Ambiguous animal title");
                        update(c, "INSERT INTO animal_audit(animal_uuid,action,actor,previous,destination,at) VALUES (?,?,?,?,?,?)",
                                key, action, actor.toString(), String.valueOf(before.asset() == null ? before.primary() : before.asset()),
                                String.valueOf(destination), System.currentTimeMillis());
                        receipt[0] = rows(c, "SELECT last_insert_rowid()").getFirst()[0];
                    } catch (SQLException ex) { throw new SqliteDatabaseException("Cannot change animal title", ex); }
                });
            } catch (RuntimeException failure) {
                // A failed auto-commit reset can follow a successful COMMIT. An independent
                // reader cannot see an uncommitted audit row on the writer connection.
                if (receipt[0] == null || !committed(receipt[0], animal)) throw failure;
                restoreWriter();
                java.util.logging.Logger.getLogger("Cooking").log(java.util.logging.Level.WARNING,
                        "Animal change committed but transaction cleanup failed for " + animal, failure);
            } finally {
                invalidate();
            }
        }
    }

    private void restoreWriter() {
        try {
            var writer = db.getConnection();
            if (!writer.getAutoCommit()) writer.setAutoCommit(true);
        } catch (SQLException | RuntimeException failure) {
            // The audit reader already proved the commit. Never report a rollback here.
            java.util.logging.Logger.getLogger("Cooking").log(java.util.logging.Level.SEVERE,
                    "Cannot restore animal database writer after commit. Restart Cooking before further writes.", failure);
            try { db.close(); }
            catch (RuntimeException closeFailure) { failure.addSuppressed(closeFailure); }
        }
    }

    private boolean committed(String receipt, UUID animal) {
        try (var reader = DriverManager.getConnection(db.getConnection().getMetaData().getURL())) {
            return scalar(reader, "SELECT COUNT(*) FROM animal_audit WHERE id=? AND animal_uuid=?",
                    receipt, animal.toString()) == 1;
        } catch (SQLException | RuntimeException ex) {
            // No later minute save may publish a guessed pre-transaction state.
            HusbandryEntities.uncertain(animal);
            throw new SqliteDatabaseException("Cannot verify ownership commit", ex);
        }
    }

    static void issue(Connection c, UUID animal, UUID guild, CharacterRef claimant) throws SQLException {
        update(c, "INSERT INTO guild_animals VALUES (?,?,?,?,?,0)", animal.toString(), guild.toString(),
                claimant.ownerId().toString(), claimant.characterId().toString(), System.currentTimeMillis());
    }
}
