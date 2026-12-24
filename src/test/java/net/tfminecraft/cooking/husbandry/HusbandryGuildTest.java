package net.tfminecraft.cooking.husbandry;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static net.tfminecraft.cooking.husbandry.HusbandryOwnershipService.Result.*;
import static net.tfminecraft.cooking.husbandry.HusbandryOwnershipStore.*;

import net.tfminecraft.cooking.testsupport.Said;
import java.nio.file.Path;
import java.util.*;
import net.tfminecraft.tlibs.character.CharacterRef;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class HusbandryGuildTest {
    @TempDir Path temp;
    HusbandryRuntimeCoverageTest.Farm farm;
    HusbandryRepository repo;
    HusbandryProperty property;
    CharacterRef a, b;
    UUID guild = UUID.randomUUID();
    HusbandryGuilds directory;
    HusbandryAnimal cow;

    @BeforeEach void setUp() throws Exception {
        farm = new HusbandryRuntimeCoverageTest.Farm(temp);
        repo = farm.repository;
        property = repo.property;
        a = HusbandryIdentity.session(farm.player).orElseThrow().ref();
        b = HusbandryIdentity.session(farm.neighbour).orElseThrow().ref();
        members(guild, a, a, b);
        cow = farm.ownedOffline("Daisy");
    }

    @AfterEach void close() throws Exception { farm.close(); }

    HusbandryGuilds.Guild group(UUID id, boolean base, CharacterRef leader, CharacterRef... refs) {
        Map<UUID, UUID> seats = new HashMap<>();
        for (var ref : refs) seats.put(ref.characterId(), ref.ownerId());
        return new HusbandryGuilds.Guild(id, "Farm", base, leader == null ? null : leader.characterId(), seats);
    }

    void members(UUID id, CharacterRef leader, CharacterRef... refs) {
        directory = new HusbandryGuilds(List.of(group(id, false, leader, refs)));
        farm.directoryMock.when(() -> HusbandryGuilds.get(anyBoolean())).thenReturn(directory);
    }

    void command(Player player, String... args) {
        assertTrue(HusbandryActions.command(player, args, repo));
    }

    String confirmation(org.mockbukkit.mockbukkit.entity.PlayerMock player) {
        String line;
        while ((line = Said.next(player)) != null) {
            var match = java.util.regex.Pattern.compile("/animals confirm ([a-f0-9]{8})").matcher(line);
            if (match.find()) return match.group(1);
        }
        throw new AssertionError("Missing confirmation");
    }

    void confirm(org.mockbukkit.mockbukkit.entity.PlayerMock player) {
        command(player, "confirm", confirmation(player));
    }

    @Test void delayedConfirmationCannotReleaseAnotherAnimal() {
        var other = farm.ownedOffline("Other");
        command(farm.player, "donate", cow.uuid().toString());
        String old = confirmation(farm.player);
        command(farm.player, "release", other.uuid().toString());
        command(farm.player, "confirm", old);
        command(farm.player, "confirm");
        assertEquals(a, property.title(other.uuid()).primary());
        confirm(farm.player);
        assertFalse(repo.hasAnyOwner(other.uuid()));
    }

    @Test void receiptRetryResumesAfterAReadFailureWithoutChunkReload() {
        var live = farm.record(farm.spawn(Cow.class));
        HusbandryEntities.uncertain(live.uuid());
        doThrow(new net.tfminecraft.tlibs.database.SqliteDatabaseException("busy"))
                .doCallRealMethod().when(repo).getAnimal(live.uuid());
        HusbandryEntities.retryReceipts();
        assertTrue(HusbandryEntities.getLoaded(live.uuid()).isEmpty());
        HusbandryEntities.retryReceipts();
        assertEquals(live.uuid(), HusbandryEntities.getLoaded(live.uuid()).orElseThrow().uuid());
        HusbandryEntities.uncertain(live.uuid());
        assertSame(HusbandryEntities.lookup(live.uuid()).orElseThrow(), HusbandryEntities.getLoaded(live.uuid()).orElseThrow());
    }

    @Test void receiptRetryDropsOfflineAnimals() {
        HusbandryEntities.putLoaded(cow);
        HusbandryEntities.uncertain(cow.uuid());
        HusbandryEntities.retryReceipts();
        assertTrue(HusbandryEntities.getLoaded(cow.uuid()).isEmpty());
    }

    void accept(org.mockbukkit.mockbukkit.entity.PlayerMock player) {
        String line;
        while ((line = Said.next(player)) != null) {
            var match = java.util.regex.Pattern.compile("/animals accept ([a-f0-9]{8})").matcher(line);
            if (match.find()) {
                command(player, "accept", "wrong");
                command(player, "accept", match.group(1));
                return;
            }
        }
        fail("No transfer code");
    }

    void donate() {
        command(farm.player, "donate", cow.uuid().toString());
        confirm(farm.player);
        assertEquals(guild, property.title(cow.uuid()).asset().guild());
        assertTrue(property.authority(cow.uuid()).startsWith(guild.toString()));
    }

    @Test void specialistSeatsDeduplicateAccountsAndFollowOnlyTheirOwnCharacters() {
        var alt = new CharacterRef(a.ownerId(), UUID.randomUUID());
        var base = group(UUID.randomUUID(), true, b, a, b, alt);
        var specialist = group(guild, false, a, a, alt);
        assertEquals(20, base.cap());
        assertEquals(15, specialist.cap());
        for (var order : List.of(List.of(base, specialist), List.of(specialist, base))) {
            var snapshot = new HusbandryGuilds(order);
            assertEquals(specialist, snapshot.of(a));
            assertEquals(base, snapshot.of(b));
            assertEquals(1, property.usage(snapshot, guild));
            assertEquals(0, property.usage(snapshot, base.id()));
        }
        assertThrows(IllegalStateException.class, () -> new HusbandryGuilds(List.of(base, base)));
        assertTrue(HusbandryOwnershipService.canUse(farm.neighbour, cow.uuid()));
        assertFalse(HusbandryOwnershipService.canManage(farm.neighbour, cow.uuid()));
        members(guild, b, b);
        assertFalse(HusbandryOwnershipService.canUse(farm.neighbour, cow.uuid()));
        assertEquals(0, property.usage(directory, guild));
        assertEquals(OK, HusbandryOwnershipService.addCoOwner(farm.player, farm.neighbour, cow));
        assertTrue(HusbandryOwnershipService.canUse(farm.neighbour, cow.uuid()));
        assertEquals(0, property.usage(directory, guild));
        command(farm.player, "unshare", cow.uuid().toString(), farm.neighbour.getName());
        confirm(farm.player);
        assertFalse(HusbandryOwnershipService.canUse(farm.neighbour, cow.uuid()));
    }

    @Test void overflowRechecksGuildAndAnimalAndRejectsFullGuildEvenForEmptyAccount() {
        farm.ownedOffline("Second");
        var wild = farm.record(farm.spawn(Cow.class));
        assertEquals(CONFIRM, HusbandryOwnershipService.claimOwner(farm.player, wild, null, "Wild"));
        assertFalse(repo.hasAnyOwner(wild.uuid()));
        members(UUID.randomUUID(), a, a);
        assertEquals(CONFIRM, HusbandryOwnershipService.claimOwner(farm.player, wild, null, "Wild"));
        members(guild, a, a, b);
        assertEquals(CONFIRM, HusbandryOwnershipService.claimOwner(farm.player, wild, null, "Wild"));
        assertEquals(OK, HusbandryOwnershipService.claimOwner(farm.player, wild, null, "Wild"));
        assertEquals(2, repo.countForPlayer(a.ownerId()));
        assertEquals(a, property.title(wild.uuid()).asset().claimant());
        assertTrue(repo.listOwnedAnimals().stream().anyMatch(x -> x.uuid().equals(wild.uuid())));
        assertTrue(HusbandryOwnershipService.canUse(farm.neighbour, wild.uuid()));
        assertFalse(HusbandryOwnershipService.canManage(farm.neighbour, wild.uuid()));
        for (int i = 3; i < 20; i++) farm.ownedOffline("Existing" + i);
        assertEquals(20, property.usage(directory, guild));
        assertFalse(HusbandryOwnershipService.canAccept(farm.neighbour));
        assertEquals(AT_CAP, HusbandryOwnershipService.claimOwner(farm.neighbour, farm.offline("COW", "New"), null, "New"));
        assertTrue(property.fits(directory, property.title(cow.uuid()), b, true));
        donate();
        assertEquals(20, property.usage(directory, guild));
        assertNull(HusbandryLocator.deleteGhost(repo, wild));
        assertTrue(repo.hasAnyOwner(wild.uuid()));
        members(guild, null, a);
        assertFalse(HusbandryOwnershipService.canManage(farm.player, wild.uuid()));
        assertFalse(HusbandryOwnershipService.canAccept(farm.player));
        assertFalse(property.fits(null, property.title(cow.uuid()), b, true));
    }

    @Test void theAnimalMenuNamesTheGuildInsteadOfCallingItUntamed() {
        donate();
        HusbandryInspectGui.open(farm.player, farm.spawn(Cow.class), cow);
        List<String> owners = farm.player.getOpenInventory().getTopInventory().getItem(2).getItemMeta().getLore();
        assertEquals(1, owners.size());
        assertTrue(owners.get(0).replaceAll("§.", "").startsWith("Guild property of "), owners::toString);
    }

    @Test void confirmationsAndAcceptanceAreBoundToCurrentTitleAndMembership() {
        assertFalse(HusbandryActions.command(farm.player, new String[]{"unknown"}, repo));
        var player = mock(Player.class);
        var entity = farm.spawn(Cow.class);
        when(player.getTargetEntity(6)).thenReturn(entity);
        assertEquals(entity.getUniqueId(), HusbandryActions.selected(player, new String[]{"donate"}, false));
        assertNull(HusbandryActions.selected(player, new String[]{"recover", "invalid"}, true));
        command(farm.player, "guild");
        command(farm.player, "transfer", cow.uuid().toString(), farm.neighbour.getName());
        confirm(farm.player);
        members(guild, a, a);
        accept(farm.neighbour);
        assertEquals(a, property.title(cow.uuid()).primary());
        members(guild, a, a, b);
        donate();
        command(farm.player, "guild");
        command(farm.player, "assign", cow.uuid().toString(), farm.neighbour.getName());
        confirm(farm.player);
        assertNotNull(property.title(cow.uuid()).asset());
        accept(farm.neighbour);
        assertEquals(b, property.title(cow.uuid()).primary());
        assertEquals(OK, HusbandryOwnershipService.addCoOwner(farm.neighbour, farm.player, cow));
        command(farm.neighbour, "transfer", cow.uuid().toString(), farm.player.getName());
        confirm(farm.neighbour);
        accept(farm.player);
        assertEquals(a, property.title(cow.uuid()).primary());
        command(farm.player, "release", cow.uuid().toString());
        confirm(farm.player);
        assertFalse(repo.hasAnyOwner(cow.uuid()));
        assertEquals(HusbandryAnimalState.UNTAMED, repo.getAnimal(cow.uuid()).orElseThrow().state());
    }

    @Test void outageCannotDissolveAndReusedNameDoesNotInherit() throws Exception {
        donate();
        farm.player.setOp(true);
        farm.directoryMock.when(() -> HusbandryGuilds.get(anyBoolean())).thenReturn(null);
        command(farm.player, "disband", cow.uuid().toString());
        assertFalse(HusbandryOwnershipService.canUse(farm.neighbour, cow.uuid()));
        assertEquals(UNAVAILABLE, HusbandryOwnershipService.claimOwner(farm.player, farm.offline("COW","New"), null, "New"));
        assertFalse(property.title(cow.uuid()).asset().recovery());
        members(UUID.randomUUID(), a, a, b);
        command(farm.player, "stats");
        command(farm.player, "recovery");
        assertFalse(HusbandryOwnershipService.canManage(farm.player, cow.uuid()));
        command(farm.player, "disband", cow.uuid().toString());
        confirm(farm.player);
        assertTrue(property.title(cow.uuid()).asset().recovery());
        command(farm.player, "recover", cow.uuid().toString(), farm.neighbour.getName());
        confirm(farm.player);
        accept(farm.neighbour);
        assertEquals(b, property.title(cow.uuid()).primary());
        assertEquals(3, scalar(repo.ownershipDatabase().getConnection(), "SELECT count(*) FROM animal_audit"));
    }

    @Test void tiedAnimalsKeepExplicitAccessButDonationRemovesTheDonorGrant() {
        var living = mock(org.bukkit.entity.LivingEntity.class);
        when(living.getUniqueId()).thenReturn(cow.uuid());
        assertFalse(HusbandryLeashListener.hasLeashRights(farm.neighbour, cow.uuid()));
        assertEquals(OK, HusbandryOwnershipService.addCoOwner(farm.player, farm.neighbour, cow));
        assertTrue(HusbandryLeashListener.canBypassTiedProtection(farm.neighbour, living));
        members(guild, b, a, b);
        donate();
        assertFalse(HusbandryLeashListener.hasLeashRights(farm.player, cow.uuid()));
        assertTrue(HusbandryLeashListener.canBypassTiedProtection(farm.neighbour, living));
    }

    @Test void managerCanRevokeAnInactiveCharacterAndLeaderCanUntie() {
        assertEquals(OK, HusbandryOwnershipService.addCoOwner(farm.player, farm.neighbour, cow));
        farm.characters.set(farm.neighbour, null);
        command(farm.player, "unshare", cow.uuid().toString(), "unknown");
        command(farm.player, "unshare", cow.uuid().toString(), b.characterId().toString());
        confirm(farm.player);
        assertFalse(property.title(cow.uuid()).explicit(b));
        donate();
        var living = mock(org.bukkit.entity.LivingEntity.class);
        when(living.getUniqueId()).thenReturn(cow.uuid());
        assertTrue(HusbandryLeashListener.canBypassTiedProtection(farm.player, living));
    }

    @Test void anUnverifiableReceiptDoesNotReportSuccess() throws Exception {
        var db = spy(repo.ownershipDatabase());
        HusbandryEntities.putLoaded(cow);
        var store = new HusbandryProperty(db);
        store.all();
        var broken = mock(java.sql.Connection.class);
        when(broken.getMetaData()).thenThrow(new java.sql.SQLException("disconnected"));
        doAnswer(call -> {
            call.callRealMethod();
            doReturn(broken).when(db).getConnection();
            throw new net.tfminecraft.tlibs.database.SqliteDatabaseException("reset failed");
        }).when(db).runTransaction(any());
        var failure = assertThrows(net.tfminecraft.tlibs.database.SqliteDatabaseException.class,
                () -> HusbandryActions.commit(store, cow.uuid(), "donate", a, a, guild));
        assertTrue(failure.getMessage().contains("verify ownership"));
        assertTrue(HusbandryEntities.getLoaded(cow.uuid()).isEmpty());
    }

    @Test void brokenWriterIsRetiredWithoutReversingCommittedTitle() throws Exception {
        checkRetiredWriter(false);
    }

    @Test void failedCloseDoesNotReverseACommittedTitle() throws Exception {
        checkRetiredWriter(true);
    }

    void checkRetiredWriter(boolean closeFails) throws Exception {
        var db = spy(repo.ownershipDatabase());
        var store = new HusbandryProperty(db);
        var writer = spy(db.getConnection());
        doThrow(new java.sql.SQLException("reset")).when(writer).getAutoCommit();
        if (closeFails) doThrow(new IllegalStateException("closed")).when(db).close();
        else doNothing().when(db).close();
        doAnswer(call -> {
            call.callRealMethod();
            doReturn(writer).when(db).getConnection();
            throw new net.tfminecraft.tlibs.database.SqliteDatabaseException("reset failed");
        }).when(db).runTransaction(any());
        HusbandryActions.commit(store, cow.uuid(), "donate", a, a, guild);
        verify(db).close();
        assertThrows(net.tfminecraft.tlibs.database.SqliteDatabaseException.class, () -> store.title(cow.uuid()));
        try (var independent = java.sql.DriverManager.getConnection(repo.ownershipDatabase().getConnection().getMetaData().getURL())) {
            assertEquals(1, scalar(independent, "SELECT COUNT(*) FROM guild_animals WHERE animal_uuid=? AND guild_uuid=?",
                    cow.uuid().toString(), guild.toString()));
        }
    }

    @Test void cleanupFailureAfterCommitKeepsLiveClaimAndRefreshesIndex() throws Exception {
        var db = spy(repo.ownershipDatabase());
        var wild = farm.offline("COW", "Wild");
        repo.property = new HusbandryProperty(db);
        assertFalse(repo.hasAnyOwner(wild.uuid()));
        doAnswer(call -> {
            call.callRealMethod();
            db.getConnection().setAutoCommit(false);
            throw new net.tfminecraft.tlibs.database.SqliteDatabaseException("reset failed");
        }).when(db).runTransaction(any());
        assertEquals(OK, HusbandryOwnershipService.claimOwner(farm.player, wild, null, "Saved"));
        assertTrue(db.getConnection().getAutoCommit());
        assertEquals("Saved", wild.name());
        assertEquals(HusbandryAnimalState.OWNED, wild.state());
        assertEquals(a, repo.property.title(wild.uuid()).primary());
        assertEquals(2, repo.countForPlayer(a.ownerId()));
    }

    @Test void lastCoownerCannotAbandonALegacyHold() {
        var orphan = farm.offline("COW", "Old");
        orphan.setState(HusbandryAnimalState.OWNED);
        repo.saveAnimalAndOwner(orphan, new HusbandryOwner(orphan.uuid(), a.ownerId(), a.characterId(), "coowner"));
        assertEquals(HELD_OWNER, HusbandryOwnershipService.removeSelf(farm.player, orphan));
        assertTrue(repo.hasAnyOwner(orphan.uuid()));
        assertEquals(HusbandryAnimalState.OWNED, repo.getAnimal(orphan.uuid()).orElseThrow().state());
    }

    @Test void failedPublicationRollsBackTitleDataAndAudit() throws Exception {
        var db = repo.ownershipDatabase().getConnection();
        update(db, "CREATE TRIGGER reject BEFORE INSERT ON animal_audit BEGIN SELECT RAISE(ABORT,'interrupted'); END");
        assertThrows(RuntimeException.class, this::donate);
        property.invalidate();
        assertEquals(a, property.title(cow.uuid()).primary());
        var wild = farm.offline("COW", "Wild");
        assertThrows(RuntimeException.class, () -> HusbandryOwnershipService.claimOwner(farm.player, wild, null, "Other"));
        assertEquals("Wild", wild.name());
        assertFalse(repo.hasAnyOwner(wild.uuid()));
        assertEquals(0, scalar(db, "SELECT count(*) FROM animal_audit"));
        assertThrows(RuntimeException.class, () -> property.change(cow.uuid(), "bad", a, b,
                c -> put(c, cow.uuid().toString(), b, "owner")));
        assertThrows(IllegalArgumentException.class, () -> HusbandryActions.commit(property, cow.uuid(), "bad", a, b, guild));
    }

    @Test void loadedFarmSpreadsWritesAndDoesNotReviveAnEvictedAnimal() {
        for (int i = 0; i < 53; i++) farm.record(farm.spawn(Cow.class));
        var last = HusbandryEntities.snapshotLoaded().getLast();
        HusbandryTickTask.start();
        farm.server.getScheduler().performTicks(1200);
        verify(repo).saveLoaded(argThat(rows -> rows.size() == 24), anyMap(), anyLong(), eq(true));
        assertTrue(repo.relaxedPending());
        verify(repo, never()).syncRelaxed();
        HusbandryEntities.evict(last.uuid());
        repo.deleteAnimal(last.uuid());
        farm.server.getScheduler().performTicks(2);
        verify(repo, times(2)).saveLoaded(argThat(rows -> rows.size() == 24), anyMap(), anyLong(), eq(true));
        verify(repo).saveLoaded(argThat(rows -> rows.size() == 4), anyMap(), anyLong(), eq(false));
        verify(repo).syncRelaxed();
        assertFalse(repo.relaxedPending());
        assertFalse(repo.exists(last.uuid()));
    }

    @Test void aPassThatEndsEarlyStillSyncsItsRelaxedBatches() {
        for (int i = 0; i < 30; i++) farm.record(farm.spawn(Cow.class));
        HusbandryTickTask.start();
        farm.server.getScheduler().performTicks(1200);
        assertTrue(repo.relaxedPending());
        // Everything left in the queue is gone, so the last batch has nothing to save.
        for (var animal : HusbandryEntities.snapshotLoaded()) HusbandryEntities.evict(animal.uuid());
        farm.server.getScheduler().performTicks(1);
        verify(repo, never()).saveLoaded(any(), anyMap(), anyLong(), eq(false));
        assertFalse(repo.relaxedPending());

        for (int i = 0; i < 30; i++) farm.record(farm.spawn(Cow.class));
        farm.server.getScheduler().performTicks(1199);
        assertTrue(repo.relaxedPending());
        HusbandryTickTask.stop();
        assertFalse(repo.relaxedPending(), "a reload or shutdown halfway through a pass");
    }

    @Test void anExceptionInTheLastBatchStillSyncsTheEarlierOnes() {
        for (int i = 0; i < 30; i++) farm.record(farm.spawn(Cow.class));
        HusbandryTickTask.start();
        farm.server.getScheduler().performTicks(1200);
        assertTrue(repo.relaxedPending());
        doThrow(new IllegalStateException("last batch")).when(repo).saveLoaded(any(), anyMap(), anyLong(), eq(false));
        try {
            farm.server.getScheduler().performTicks(1);
        } catch (RuntimeException fromTheScheduler) {
            // MockBukkit hands a task's exception on; Paper logs it.
        }
        verify(repo).saveLoaded(any(), anyMap(), anyLong(), eq(false));
        assertFalse(repo.relaxedPending());
    }

    @Test void aRelaxedBatchThatFailsIsSavedWithFullSyncs() throws Exception {
        for (int i = 0; i < 30; i++) farm.record(farm.spawn(Cow.class));
        // The write itself fails, after the save has switched the connection to relaxed commits.
        var db = repo.ownershipDatabase().getConnection();
        update(db, "CREATE TRIGGER reject BEFORE INSERT ON animals BEGIN SELECT RAISE(ABORT,'interrupted'); END");
        doAnswer(fallback -> {
            assertEquals(2, repo.synchronousLevel(), "the fallback commits with its own sync");
            update(db, "DROP TRIGGER reject");
            return fallback.callRealMethod();
        }).when(repo).upsertAnimals(any());
        HusbandryTickTask.start();
        farm.server.getScheduler().performTicks(1200);
        verify(repo).saveLoaded(argThat(rows -> rows.size() == 24), anyMap(), anyLong(), eq(true));
        verify(repo).upsertAnimals(argThat(rows -> rows.size() == 24));
        assertEquals(2, repo.synchronousLevel());
        farm.server.getScheduler().performTicks(1);
        verify(repo).saveLoaded(argThat(rows -> rows.size() == 6), anyMap(), anyLong(), eq(false));
        assertFalse(repo.relaxedPending());
    }

    @Test void mountedAccessRevokesAndEquipmentRemainsProtected() throws Exception {
        var horse = farm.spawn(org.bukkit.entity.Horse.class);
        var animal = farm.record(horse);
        farm.own(animal, farm.player);
        var listener = new HusbandryMountListener();
        var rider = farm.neighbour;
        horse.addPassenger(rider);
        HusbandryTickTask.start();
        farm.server.getScheduler().performTicks(20);
        assertEquals(horse, rider.getVehicle());
        var inventory = mock(org.bukkit.inventory.Inventory.class);
        when(inventory.getHolder()).thenReturn(horse);
        var open = mock(org.bukkit.event.inventory.InventoryOpenEvent.class);
        when(open.getInventory()).thenReturn(inventory);
        when(open.getPlayer()).thenReturn(rider);
        listener.protectInventory(open);
        verify(open).setCancelled(true);
        var click = mock(org.bukkit.event.inventory.InventoryClickEvent.class);
        when(click.getInventory()).thenReturn(inventory);
        when(click.getWhoClicked()).thenReturn(rider);
        listener.protectClicks(click);
        verify(click).setCancelled(true);
        var drag = mock(org.bukkit.event.inventory.InventoryDragEvent.class);
        when(drag.getInventory()).thenReturn(inventory);
        when(drag.getWhoClicked()).thenReturn(rider);
        listener.protectDrag(drag);
        verify(drag).setCancelled(true);
        rider.getInventory().setItemInMainHand(new org.bukkit.inventory.ItemStack(org.bukkit.Material.SADDLE));
        var saddle = new org.bukkit.event.player.PlayerInteractEntityEvent(rider, horse);
        listener.protectInteract(saddle);
        assertTrue(saddle.isCancelled());
        rider.getInventory().setItemInMainHand(new org.bukkit.inventory.ItemStack(org.bukkit.Material.SHEARS));
        var remove = new org.bukkit.event.player.PlayerInteractEntityEvent(rider, horse);
        listener.protectInteract(remove);
        assertTrue(remove.isCancelled());
        members(guild, a, a);
        farm.server.getScheduler().performTicks(20);
        assertNull(rider.getVehicle());
        farm.player.setOp(true);
        command(farm.player, "stats");
        farm.config.set("remove-unowned", List.of("HORSE"));
        farm.reload();
        var wild = farm.spawn(org.bukkit.entity.Horse.class);
        HusbandryClaimHint.send(farm.player, wild);
        members(guild, b, b);
        var tame = new org.bukkit.event.entity.EntityTameEvent(wild, farm.player);
        listener.protectTame(tame);
        assertTrue(tame.isCancelled());
    }

    @Test void guildMembersCanBreakInAClaimedHorseAndOutsidersCannot() throws Exception {
        var horse = farm.spawn(org.bukkit.entity.Horse.class);
        var animal = farm.record(horse);
        property.change(animal.uuid(), "claim", a, guild, c -> HusbandryProperty.issue(c, animal.uuid(), guild, a));
        var listener = new HusbandryMountListener();
        // Neither has an owner slot of their own: the horse belongs to the guild.
        for (var member : List.of(farm.player, farm.neighbour)) {
            var tame = new org.bukkit.event.entity.EntityTameEvent(horse, member);
            listener.protectTame(tame);
            assertFalse(tame.isCancelled());
        }
        members(guild, a, a);
        var outsider = new org.bukkit.event.entity.EntityTameEvent(horse, farm.neighbour);
        listener.protectTame(outsider);
        assertTrue(outsider.isCancelled());
    }

    @Test void directoryChecksReadinessAndRefreshesChangedMembership() {
        farm.directoryMock.closeOnDemand();
        var manager = mock(org.bukkit.plugin.PluginManager.class);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class, CALLS_REAL_METHODS);
             var api = mockStatic(net.tfminecraft.simplefactions.api.SimpleFactionsApi.class);
             var factions = mockStatic(net.tfminecraft.simplefactions.managers.FactionManager.class);
             var members = mockStatic(net.tfminecraft.simplefactions.identity.Members.class, CALLS_REAL_METHODS)) {
            bukkit.when(org.bukkit.Bukkit::getPluginManager).thenReturn(manager);
            assertNull(HusbandryGuilds.get(false));
            when(manager.isPluginEnabled("SimpleFactions")).thenReturn(true);
            api.when(net.tfminecraft.simplefactions.api.SimpleFactionsApi::ready).thenReturn(true);
            var g = mock(net.tfminecraft.simplefactions.guild.Guild.class);
            String key = a.characterId().toString();
            when(g.getMembers()).thenReturn(List.of(key));
            when(g.getLeader()).thenReturn(key);
            when(g.getIncarnationId()).thenReturn(guild);
            members.when(() -> net.tfminecraft.simplefactions.identity.Members.accountId(key)).thenReturn(Optional.of(a.ownerId()));
            factions.when(net.tfminecraft.simplefactions.managers.FactionManager::getAllGuilds).thenReturn(List.of(g));
            var snapshot = HusbandryGuilds.get(true);
            assertEquals(guild, snapshot.of(a).id());
            assertSame(snapshot, HusbandryGuilds.get(false));
            assertSame(snapshot, HusbandryGuilds.get(true));
            String missing = b.characterId().toString();
            members.when(() -> net.tfminecraft.simplefactions.identity.Members.accountId(missing)).thenReturn(Optional.empty());
            when(g.getMembers()).thenReturn(List.of("invalid", key, missing));
            var partial = HusbandryGuilds.get(true);
            assertFalse(partial.available(a));
            assertFalse(partial.available(b));
            assertTrue(partial.guilds.containsKey(guild));
            assertTrue(partial.available(new CharacterRef(UUID.randomUUID(), UUID.randomUUID())));
            assertFalse(property.fits(partial, property.title(null), a, true));
            when(g.getMembers()).thenThrow(new IllegalStateException());
            assertNull(HusbandryGuilds.get(true));
        }
    }
}
