package net.tfminecraft.cooking.husbandry;

import static net.tfminecraft.cooking.husbandry.HusbandryOwnershipStore.rows;
import static net.tfminecraft.cooking.husbandry.HusbandryOwnershipStore.update;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import net.tfminecraft.tlibs.character.CharacterRef;
import net.tfminecraft.tlibs.database.SqliteDatabase;
import net.tfminecraft.tlibs.database.SqliteDatabaseException;

/**
 * Animals somebody led away from their owners, and what the owners are still to hear about it. Both are kept in
 * memory and written through, so asking about an animal costs no query. The writes run on the server thread and so do
 * not wait for the disk: losing the last minute of them with the power is harmless, a frozen server is not.
 */
final class HusbandryLedAwayStore {

    /** What one owner hears once {@code due}, with the direction as one of eight points from south over west. It outlives the animal: its death must not silence the news. */
    record Note(UUID animal, CharacterRef owner, String name, String type, int direction, long due) {}

    private final SqliteDatabase db;
    private final Consumer<Consumer<Connection>> transaction;
    private final Map<UUID, Long> animals = new HashMap<>();
    private final List<Note> notes = new ArrayList<>();

    HusbandryLedAwayStore(SqliteDatabase db, Consumer<Consumer<Connection>> transaction) {
        this.db = db;
        this.transaction = transaction;
        db.execute("""
            CREATE TABLE IF NOT EXISTS led_away (
              animal_uuid TEXT PRIMARY KEY REFERENCES animals(uuid) ON DELETE CASCADE,
              since INTEGER NOT NULL)
            """);
        db.execute("""
            CREATE TABLE IF NOT EXISTS led_away_notes (
              animal_uuid TEXT NOT NULL, account_uuid TEXT NOT NULL, character_uuid TEXT NOT NULL,
              name TEXT NOT NULL, type TEXT NOT NULL, direction INTEGER NOT NULL, due_at INTEGER NOT NULL,
              PRIMARY KEY (animal_uuid, character_uuid))
            """);
        load();
    }

    private void load() {
        synchronized (db) {
            try {
                for (String[] row : rows(db.getConnection(), "SELECT animal_uuid, since FROM led_away")) {
                    animals.put(UUID.fromString(row[0]), Long.parseLong(row[1]));
                }
                for (String[] row : rows(db.getConnection(), """
                        SELECT animal_uuid, account_uuid, character_uuid, name, type, direction, due_at
                        FROM led_away_notes ORDER BY due_at
                        """)) {
                    notes.add(new Note(UUID.fromString(row[0]),
                            new CharacterRef(UUID.fromString(row[1]), UUID.fromString(row[2])),
                            row[3], row[4], Integer.parseInt(row[5]), Long.parseLong(row[6])));
                }
            } catch (SQLException ex) {
                throw new SqliteDatabaseException("Cannot read led away animals", ex);
            }
        }
    }

    boolean contains(UUID animal) {
        return animals.containsKey(animal);
    }

    /** Epoch millis when the animal was first marked led away, or 0 if not led away. */
    long since(UUID animal) {
        return animals.getOrDefault(animal, 0L);
    }

    /** Everything still to be told, oldest first. */
    List<Note> notes() {
        return List.copyOf(notes);
    }

    void add(UUID animal, long since, Collection<Note> news) {
        transaction.accept(connection -> {
            try {
                update(connection, """
                        INSERT OR IGNORE INTO led_away (animal_uuid, since)
                        SELECT uuid, ? FROM animals WHERE uuid = ?
                        """, since, animal.toString());
                update(connection, "DELETE FROM led_away_notes WHERE animal_uuid = ?", animal.toString());
                for (Note note : news) {
                    update(connection, """
                            INSERT OR REPLACE INTO led_away_notes
                            (animal_uuid, account_uuid, character_uuid, name, type, direction, due_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?)
                            """, animal.toString(), note.owner().ownerId().toString(),
                            note.owner().characterId().toString(), note.name(), note.type(), note.direction(),
                            note.due());
                }
            } catch (SQLException ex) {
                throw new SqliteDatabaseException("Cannot record a led away animal", ex);
            }
        });
        animals.putIfAbsent(animal, since);
        notes.removeIf(note -> note.animal().equals(animal));
        notes.addAll(news);
    }

    /** An owner has the animal again, so nobody needs to hear that it is gone. */
    void remove(UUID animal) {
        transaction.accept(connection -> {
            try {
                update(connection, "DELETE FROM led_away WHERE animal_uuid = ?", animal.toString());
                update(connection, "DELETE FROM led_away_notes WHERE animal_uuid = ?", animal.toString());
            } catch (SQLException ex) {
                throw new SqliteDatabaseException("Cannot clear a led away animal", ex);
            }
        });
        animals.remove(animal);
        notes.removeIf(note -> note.animal().equals(animal));
    }

    /** The animal's row is gone, and with it the mark. What the owners are still to hear stays. */
    void dead(UUID animal) {
        animals.remove(animal);
    }

    void told(Note note) {
        transaction.accept(connection -> {
            try {
                update(connection, "DELETE FROM led_away_notes WHERE animal_uuid = ? AND character_uuid = ?",
                        note.animal().toString(), note.owner().characterId().toString());
            } catch (SQLException ex) {
                throw new SqliteDatabaseException("Cannot clear a led away note", ex);
            }
        });
        notes.remove(note);
    }
}
