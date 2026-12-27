package net.tfminecraft.cooking.husbandry;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.tfminecraft.cooking.testsupport.Said;
import net.tfminecraft.tlibs.character.CharacterRef;
import net.tfminecraft.tlibs.database.SqliteDatabaseException;
import net.tfminecraft.tlibs.feedback.MessageType;

class HusbandryLedAwayTest {

    private static final long NOTE = 1_800_000L;
    private static final long TRACE = 21_600_000L;

    @TempDir Path temp;
    HusbandryRuntimeCoverageTest.Farm farm;
    HusbandryRepository repo;
    Cow cow;
    UUID id;
    long now = 10_000_000L;
    final HusbandryLedAway listener = new HusbandryLedAway();

    @BeforeEach void setUp() throws Exception {
        farm = new HusbandryRuntimeCoverageTest.Farm(temp);
        repo = farm.repository;
        HusbandryLedAway.clock = () -> now;
        farm.world.loadChunk(0, 0);
        cow = farm.spawn(Cow.class);
        id = cow.getUniqueId();
        HusbandryAnimal animal = farm.record(cow);
        animal.setName("Daisy");
        farm.own(animal, farm.player);
    }

    @AfterEach void tearDown() throws Exception {
        HusbandryLedAway.clear();
        HusbandryLedAway.clock = System::currentTimeMillis;
        farm.close();
    }

    void hold(Entity holder) {
        doReturn(holder != null).when(cow).isLeashed();
        doReturn(holder).when(cow).getLeashHolder();
    }

    void lead(Player player) {
        listener.onLeash(new PlayerLeashEntityEvent(cow, player, player, EquipmentSlot.HAND));
        hold(player);
    }

    void walkTo(double x, double z) {
        cow.teleport(new Location(farm.world, x, 65, z));
        now += 1000;
        HusbandryLedAway.second();
    }

    void click(Player player, EquipmentSlot hand) {
        listener.onClick(new PlayerInteractEntityEvent(player, cow, hand));
    }

    void steal() {
        lead(farm.neighbour);
        walkTo(0, -20);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
    }

    List<ItemDisplay> traces() {
        return farm.world.getEntities().stream().filter(ItemDisplay.class::isInstance).map(ItemDisplay.class::cast).toList();
    }

    @Test void anAnimalLedFarEnoughLeavesTheListATraceAndALaterNote() {
        lead(farm.neighbour);
        walkTo(0, -15);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        assertTrue(traces().isEmpty());

        walkTo(0, -16);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
        assertTrue(repo.hasAnyOwner(id), "it still belongs to its owner");
        assertEquals(Material.LEAD, traces().getFirst().getItemStack().getType());
        assertEquals(0, traces().getFirst().getLocation().getBlockZ());

        new HusbandryAnimalsCommand().onCommand(farm.player, null, "animals", new String[0]);
        List<String> list = Said.all(farm.player);
        assertTrue(list.contains("No longer where you left them: 1"), list::toString);
        assertTrue(list.stream().noneMatch(line -> line.contains("Daisy") || line.contains("do not own")), list::toString);

        now += NOTE - 1000;
        HusbandryLedAway.second();
        Said.times(0, farm.player, "Daisy is gone. Rope marks lead north.");
        now += 1000;
        HusbandryLedAway.second();
        HusbandryLedAway.second();
        Said.times(1, farm.player, "Daisy is gone. Rope marks lead north.");
        Said.as(MessageType.INFO, farm.player, "Daisy is gone. Rope marks lead north.");
        assertTrue(Said.all(farm.neighbour).isEmpty());
    }

    @Test void shortHopsAddUpUntilTheWalkIsForgotten() {
        lead(farm.neighbour);
        walkTo(10, 0);
        hold(null);
        now += HusbandryLedAway.JUST_HELD + 1000;
        walkTo(30, 0);
        assertFalse(HusbandryOwnershipService.isLedAway(id), "it wandered on by itself");
        cow.teleport(new Location(farm.world, 12, 65, 0));
        lead(farm.neighbour);
        walkTo(17, 0);
        assertTrue(HusbandryOwnershipService.isLedAway(id));

        HusbandryLedAway.found(id);
        lead(farm.neighbour);
        hold(null);
        now += HusbandryLedAway.WALK_MEMORY + 1;
        lead(farm.neighbour);
        walkTo(30, 0);
        assertFalse(HusbandryOwnershipService.isLedAway(id), "an hour later it is a new walk");
        hold(null);
        now += HusbandryLedAway.WALK_MEMORY + 1;
        HusbandryLedAway.second();
        lead(farm.neighbour);
        walkTo(47, 0);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
    }

    @Test void aLeadTiedToAFenceJustBeforeTheLineStillCounts() {
        lead(farm.neighbour);
        hold(mock(LeashHitch.class));
        walkTo(17, 0);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
    }

    @Test void anotherWorldStartsANewWalk() {
        lead(farm.neighbour);
        var other = farm.addWorld("other");
        cow.teleport(new Location(other, 100, 65, 0));
        HusbandryLedAway.second();
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        lead(farm.neighbour);
        cow.teleport(new Location(other, 120, 65, 0));
        HusbandryLedAway.second();
        assertTrue(HusbandryOwnershipService.isLedAway(id));
    }

    @Test void ownersAndStaffLeadItWhereTheyLike() {
        lead(farm.player);
        walkTo(50, 0);
        farm.neighbour.addAttachment(org.mockbukkit.mockbukkit.MockBukkit.createMockPlugin(), "cooking.admin", true);
        lead(farm.neighbour);
        walkTo(100, 0);
        assertFalse(HusbandryOwnershipService.isLedAway(id));

        Entity boat = mock(Entity.class);
        listener.onLeash(new PlayerLeashEntityEvent(boat, farm.neighbour, farm.neighbour, EquipmentSlot.HAND));
        verify(boat, never()).getUniqueId();
    }

    @Test void onlySomebodyWhoMayUseItFindsItAgain() {
        steal();
        click(farm.neighbour, EquipmentSlot.HAND);
        click(farm.player, EquipmentSlot.OFF_HAND);
        listener.onClick(new PlayerInteractEntityEvent(farm.player, mock(LeashHitch.class), EquipmentSlot.HAND));
        assertTrue(HusbandryOwnershipService.isLedAway(id));

        click(farm.player, EquipmentSlot.HAND);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        now += NOTE;
        HusbandryLedAway.second();
        assertTrue(Said.all(farm.player).isEmpty(), "found before the news came");

        // The thief still holds the lead: the walk starts over from here.
        walkTo(0, -30);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        walkTo(0, -36);
        assertTrue(HusbandryOwnershipService.isLedAway(id));

        lead(farm.player);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        click(farm.player, EquipmentSlot.HAND);
        hold(null);
        lead(farm.neighbour);
        hold(farm.player);
        click(farm.player, EquipmentSlot.HAND);
        hold(mock(LeashHitch.class));
        lead(farm.neighbour);
        hold(mock(LeashHitch.class));
        click(farm.player, EquipmentSlot.HAND);
        lead(farm.neighbour);
        hold(null);
        click(farm.player, EquipmentSlot.HAND);
        walkTo(200, 0);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
    }

    @Test void savingItDoesNotWaitForTheDisk() {
        HusbandryRepository real = HusbandryRepository.open(temp.resolve("saves.db").toFile());
        try {
            CharacterRef owner = new CharacterRef(farm.player.getUniqueId(), farm.player.getUniqueId());
            HusbandryLedAwayStore.Note note = new HusbandryLedAwayStore.Note(id, owner, "Daisy", "COW", 4, now);
            List<Runnable> saves = List.of(() -> real.ledAway.add(id, now, List.of(note)),
                    () -> real.ledAway.told(note), () -> real.ledAway.remove(id));
            for (Runnable save : saves) {
                assertFalse(real.relaxedPending());
                save.run();
                assertTrue(real.relaxedPending());
                assertEquals(2, real.synchronousLevel(), "ownership still waits");
                assertTrue(real.syncRelaxed());
            }
        } finally {
            real.closeDatabase();
        }
    }

    @Test void theMarkAndTheNewsSurviveARestartAndTheNewsTheAnimal() throws Exception {
        steal();
        repo.deleteAnimal(id);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        try (var second = new Reopened(temp.resolve("husbandry.db"))) {
            assertFalse(second.repository.ledAway.contains(id), "gone with the animal");
            HusbandryLedAwayStore.Note note = second.repository.ledAway.notes().getFirst();
            assertEquals(new HusbandryLedAwayStore.Note(id, new CharacterRef(farm.player.getUniqueId(),
                    farm.player.getUniqueId()), "Daisy", "COW", 4, now + NOTE), note);
        }
        HusbandryAnimal other = farm.ownedOffline("Bess");
        repo.ledAway.add(other.uuid(), now, List.of());
        try (var second = new Reopened(temp.resolve("husbandry.db"))) {
            assertTrue(second.repository.ledAway.contains(other.uuid()));
        }
    }

    record Reopened(HusbandryRepository repository) implements AutoCloseable {
        Reopened(Path file) { this(HusbandryRepository.open(file.toFile())); }
        @Override public void close() { repository.close(); }
    }

    @Test void theNewsWaitsForTheRightCharacter() {
        HusbandryAnimal nameless = farm.offline("COW", "Cow");
        UUID away = UUID.randomUUID();
        CharacterRef another = new CharacterRef(farm.player.getUniqueId(), UUID.randomUUID());
        CharacterRef current = new CharacterRef(farm.player.getUniqueId(), farm.player.getUniqueId());
        repo.ledAway.add(nameless.uuid(), now, List.of(
                new HusbandryLedAwayStore.Note(nameless.uuid(), new CharacterRef(away, away), "", "COW", 6, now),
                new HusbandryLedAwayStore.Note(nameless.uuid(), another, "", "COW", 6, now),
                new HusbandryLedAwayStore.Note(nameless.uuid(), current, "", "COW", 1, now)));
        HusbandryAnimal plain = farm.offline("COW", "Cow");
        repo.ledAway.add(plain.uuid(), now, List.of(
                new HusbandryLedAwayStore.Note(plain.uuid(), current, "Cow", "COW", 6, now)));
        HusbandryLedAway.second();
        assertEquals(List.of("Your cow is gone. Rope marks lead southwest.", "Your cow is gone. Rope marks lead east."),
                Said.all(farm.player));
        assertEquals(2, repo.ledAway.notes().size());
    }

    @Test void aGuildsAnimalTellsTheMemberWhoClaimedIt() {
        UUID guild = UUID.randomUUID();
        UUID leader = farm.player.getUniqueId();
        var directory = new HusbandryGuilds(List.of(new HusbandryGuilds.Guild(guild, "Farm", false, leader,
                Map.of(leader, leader))));
        farm.directoryMock.when(() -> HusbandryGuilds.get(anyBoolean())).thenReturn(directory);
        CharacterRef claimant = new CharacterRef(leader, leader);
        assertNull(HusbandryOwnershipService.guildOf(id));
        repo.property.change(id, "assign", claimant, guild, c -> {
            HusbandryOwnershipStore.update(c, "DELETE FROM character_owners WHERE animal_uuid=?", id.toString());
            HusbandryProperty.issue(c, id, guild, claimant);
        });
        assertEquals(guild, HusbandryOwnershipService.guildOf(id));
        assertTrue(HusbandryOwnershipService.listOwners(id).isEmpty(), "Magic has to ask for the guild");
        assertTrue(HusbandryOwnershipService.isKeeper(farm.player, id));
        assertFalse(HusbandryOwnershipService.isKeeper(farm.neighbour, id));
        steal();
        assertEquals(claimant, repo.ledAway.notes().getFirst().owner());
    }

    @Test void claimingAReleasedAnimalPutsItBackOnTheList() {
        steal();
        var animal = HusbandryEntities.getLoaded(id).orElseThrow();
        assertEquals(HusbandryOwnershipService.Result.OK, HusbandryOwnershipService.removeSelf(farm.player, animal));
        assertEquals(HusbandryOwnershipService.Result.OK,
                HusbandryOwnershipService.claimOwner(farm.neighbour, animal, cow, "Mine"));
        assertFalse(HusbandryOwnershipService.isLedAway(id));
    }

    @Test void tracesGoWhenTheirTimeIsUp() {
        steal();
        ItemDisplay trace = traces().getFirst();
        ItemDisplay unmarked = farm.spawn(ItemDisplay.class);
        HusbandryLedAway.clear();
        HusbandryLedAway.start();
        HusbandryLedAway.minute();
        assertTrue(trace.isValid());
        now += TRACE;
        HusbandryLedAway.minute();
        assertFalse(trace.isValid());
        assertTrue(unmarked.isValid());

        ItemDisplay old = farm.spawn(ItemDisplay.class);
        old.getPersistentDataContainer().set(HusbandryLedAway.traceKey(), PersistentDataType.LONG, now + 5);
        listener.onEntitiesLoad(new EntitiesLoadEvent(farm.world.getChunkAt(0, 0), List.of(old, cow, unmarked)));
        old.remove();
        HusbandryLedAway.minute();
        assertTrue(unmarked.isValid());
    }

    @Test void noTraceWithoutATimeOrInAnUnloadedChunk() {
        HusbandryConfig.setLedAway(16, 0, 0);
        steal();
        assertTrue(traces().isEmpty());
        HusbandryLedAway.second();
        Said.times(1, farm.player, "Daisy is gone. Rope marks lead north.");

        HusbandryLedAway.found(id);
        HusbandryConfig.setLedAway(16, 0, 60);
        cow.teleport(new Location(farm.world, 5000, 65, 5000));
        lead(farm.neighbour);
        farm.world.unloadChunk(312, 312);
        walkTo(5000, 5020);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
        assertTrue(traces().isEmpty());
    }

    @Test void aDistanceOfNothingTurnsItOff() {
        steal();
        HusbandryConfig.setLedAway(0, 0, 60);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        lead(farm.neighbour);
        walkTo(100, 0);
        assertTrue(Said.all(farm.player).isEmpty());
        assertFalse(HusbandryOwnershipService.isLedAway(null));
    }

    @Test void aDatabaseThatFailsKeepsWatching() {
        HusbandryLedAwayStore real = repo.ledAway;
        HusbandryLedAwayStore broken = spy(real);
        repo.ledAway = broken;
        doThrow(new SqliteDatabaseException("busy")).doCallRealMethod().when(broken).add(any(), anyLong(), any());
        lead(farm.neighbour);
        walkTo(0, 20);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
        assertFalse(real.contains(id));
        long due = now + NOTE;
        hold(null);
        cow.teleport(new Location(farm.world, 90, 65, 0));
        now += HusbandryLedAway.WALK_MEMORY + 1000;
        doThrow(new SqliteDatabaseException("busy")).doCallRealMethod().when(broken).told(any());
        HusbandryLedAway.second();
        assertTrue(broken.contains(id));
        assertEquals(List.of(due, 0L), List.of(broken.notes().getFirst().due(), (long) broken.notes().getFirst().direction()));
        assertTrue(Said.all(farm.player).isEmpty());
        HusbandryLedAway.second();
        Said.times(1, farm.player, "Daisy is gone. Rope marks lead south.");

        doThrow(new SqliteDatabaseException("busy")).doCallRealMethod().when(broken).remove(any());
        click(farm.player, EquipmentSlot.HAND);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
        click(farm.player, EquipmentSlot.HAND);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
    }

    @Test void nothingHappensWithoutRecords() throws Exception {
        steal();
        when(farm.plugin.getHusbandryRepository()).thenReturn(null);
        HusbandryLedAway.second();
        HusbandryLedAway.found(id);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        assertNull(HusbandryOwnershipService.guildOf(id));
        when(farm.plugin.getHusbandryRepository()).thenReturn(repo);
        repo.ownershipDatabase().execute("DROP TABLE led_away");
        repo.ownershipDatabase().execute("DROP TABLE led_away_notes");
        HusbandryLedAwayStore.Note note = repo.ledAway.notes().getFirst();
        assertThrows(SqliteDatabaseException.class, () -> repo.ledAway.add(id, now, List.of()));
        assertThrows(SqliteDatabaseException.class, () -> repo.ledAway.remove(id));
        assertThrows(SqliteDatabaseException.class, () -> repo.ledAway.told(note));
        repo.ownershipDatabase().execute("CREATE VIEW led_away AS SELECT 1 AS other");
        assertThrows(SqliteDatabaseException.class, () -> new HusbandryLedAwayStore(repo.ownershipDatabase(),
                repo.ownershipDatabase()::runTransaction));
    }

    @Test void nobodyIsAThiefWhileGuildRecordsCannotTell() {
        CharacterRef owner = new CharacterRef(farm.player.getUniqueId(), farm.player.getUniqueId());
        CharacterRef leader = new CharacterRef(farm.neighbour.getUniqueId(), farm.neighbour.getUniqueId());
        HusbandryGuilds unsure = mock(HusbandryGuilds.class);
        farm.directoryMock.when(() -> HusbandryGuilds.get(anyBoolean())).thenReturn(null);
        lead(farm.neighbour);
        farm.directoryMock.when(() -> HusbandryGuilds.get(anyBoolean())).thenReturn(unsure);
        lead(farm.neighbour);
        when(unsure.available(leader)).thenReturn(true);
        lead(farm.neighbour);
        walkTo(0, 30);
        assertFalse(HusbandryOwnershipService.isLedAway(id));
        when(unsure.available(owner)).thenReturn(true);
        lead(farm.neighbour);
        when(unsure.available(owner)).thenReturn(false);
        now += HusbandryLedAway.JUST_HELD;
        walkTo(0, 60);
        assertFalse(HusbandryOwnershipService.isLedAway(id));

        farm.directoryMock.when(() -> HusbandryGuilds.get(anyBoolean())).thenReturn(new HusbandryGuilds(List.of()));
        farm.characters.set(farm.neighbour, null);
        walkTo(0, 90);
        assertFalse(HusbandryOwnershipService.isLedAway(id), "nobody plays that character");
    }

    @Test void aReloadKeepsWatching() {
        lead(farm.neighbour);
        HusbandryTickTask.stop();
        HusbandryLedAway.start();
        walkTo(0, 20);
        assertTrue(HusbandryOwnershipService.isLedAway(id));
    }

    @Test void directionsFollowTheCompass() {
        Location from = new Location(farm.world, 0, 0, 0);
        assertEquals(0, HusbandryLedAway.direction(from, new Location(farm.world, 0, 0, 9)));
        assertEquals(2, HusbandryLedAway.direction(from, new Location(farm.world, -9, 0, 0)));
        assertEquals(5, HusbandryLedAway.direction(from, new Location(farm.world, 9, 0, -9)));
    }

    @Test void ledAwaySincePersistsAndHidesWallNametagUntilFound() {
        HusbandryAnimal record = HusbandryEntities.lookup(id).orElseThrow();
        record.setHungrySince(now);
        HusbandryStateDisplay.sync(cow, record);
        assertTrue(cow.isCustomNameVisible(), "afflicted farm animal shows nametag normally");
        assertEquals(0L, HusbandryOwnershipService.ledAwaySince(id));

        steal();
        long stolenAt = now;
        assertEquals(stolenAt, HusbandryOwnershipService.ledAwaySince(id));
        assertFalse(cow.isCustomNameVisible(), "led-away animal hides through-wall nametag");

        // Reloading the store from SQLite preserves the original led-away timestamp.
        HusbandryLedAwayStore reloaded = new HusbandryLedAwayStore(repo.ownershipDatabase(),
                repo.ownershipDatabase()::runTransaction);
        assertEquals(stolenAt, reloaded.since(id));

        // Re-syncing while led away keeps the nametag hidden.
        HusbandryStateDisplay.sync(cow, record);
        assertFalse(cow.isCustomNameVisible());

        // Once the owner finds the animal, ledAwaySince resets and the afflicted nametag returns.
        click(farm.player, EquipmentSlot.HAND);
        assertEquals(0L, HusbandryOwnershipService.ledAwaySince(id));
        assertTrue(cow.isCustomNameVisible(), "found afflicted animal shows nametag again");
    }
}
