package net.tfminecraft.cooking.husbandry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Donkey;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Horse;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityUnleashEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.kyori.adventure.text.Component;
import net.tfminecraft.cooking.Cooking;

class HusbandryLeashListenerTest {

    public static final class FakeBloodBridge {
        static boolean allow;

        public static boolean canStealLeashed(Player player, LivingEntity animal) {
            return allow;
        }
    }

    private Cooking previousPlugin;
    private String previousBridgeClass;
    private Logger testLogger;
    private List<String> logs;
    private World world;

    @BeforeEach
    void setUp() {
        world = mock(World.class);
        when(world.getName()).thenReturn("TFMC_Map");
        previousPlugin = Cooking.plugin;
        previousBridgeClass = HusbandryLeashBridge.serviceClass;
        Cooking.plugin = mock(Cooking.class);
        logs = new ArrayList<>();
        testLogger = Logger.getLogger("HusbandryLeashListenerTest-" + UUID.randomUUID());
        testLogger.setUseParentHandlers(false);
        testLogger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { logs.add(record.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        when(Cooking.plugin.getLogger()).thenReturn(testLogger);
        FakeBloodBridge.allow = false;
        HusbandryLeashBridge.serviceClass = FakeBloodBridge.class.getName();
    }

    @AfterEach
    void tearDown() {
        Cooking.plugin = previousPlugin;
        HusbandryLeashBridge.serviceClass = previousBridgeClass;
    }

    @Test
    void nonOwnerCanLeashLooseTameableAndUnleashOwnHeldAnimal() {
        Player stranger = player("Stranger", Material.LEAD, Material.AIR, false);
        Horse horse = animal(Horse.class, EntityType.HORSE, "Shadow", false, null);
        Wolf wolf = animal(Wolf.class, EntityType.WOLF, null, false, null);
        HusbandryMountListener mounts = new HusbandryMountListener();

        try (MockedStatic<HusbandryOwnershipService> ownership = mockStatic(HusbandryOwnershipService.class)) {
            ownedByOther(ownership, horse.getUniqueId(), stranger);
            ownedByOther(ownership, wolf.getUniqueId(), stranger);

            var leashHorse = new PlayerInteractEntityEvent(stranger, horse, EquipmentSlot.HAND);
            mounts.protectInteract(leashHorse);
            assertFalse(leashHorse.isCancelled());

            var leashWolf = new PlayerInteractEntityEvent(stranger, wolf, EquipmentSlot.HAND);
            mounts.protectInteract(leashWolf);
            assertFalse(leashWolf.isCancelled());

            // Once held by the stranger, they can unleash it even with an empty hand (not sneaking).
            UUID strangerId = stranger.getUniqueId();
            Player emptyHand = player("Stranger", Material.AIR, Material.AIR, false);
            when(emptyHand.getUniqueId()).thenReturn(strangerId);
            when(horse.isLeashed()).thenReturn(true);
            doReturn(emptyHand).when(horse).getLeashHolder();
            ownedByOther(ownership, horse.getUniqueId(), emptyHand);

            var unleashHorse = new PlayerInteractEntityEvent(emptyHand, horse, EquipmentSlot.HAND);
            mounts.protectInteract(unleashHorse);
            assertFalse(unleashHorse.isCancelled());
        }
    }

    @Test
    void sneakAndNonLeadAndOffHandRulesKeepInventoriesAndPetsProtected() {
        Donkey donkey = animal(Donkey.class, EntityType.DONKEY, "Packer", false, null);
        Horse tiedHorse = animal(Horse.class, EntityType.HORSE, "Tied", true, mock(LeashHitch.class));
        HusbandryMountListener mounts = new HusbandryMountListener();

        try (MockedStatic<HusbandryOwnershipService> ownership = mockStatic(HusbandryOwnershipService.class)) {
            Player sneakingWithLead = player("Sneaker", Material.LEAD, Material.AIR, true);
            ownedByOther(ownership, donkey.getUniqueId(), sneakingWithLead);
            var sneakClick = new PlayerInteractEntityEvent(sneakingWithLead, donkey, EquipmentSlot.HAND);
            mounts.protectInteract(sneakClick);
            assertTrue(sneakClick.isCancelled());

            Player appleHand = player("Feeder", Material.APPLE, Material.LEAD, false);
            ownedByOther(ownership, donkey.getUniqueId(), appleHand);
            var mainHandApple = new PlayerInteractEntityEvent(appleHand, donkey, EquipmentSlot.HAND);
            mounts.protectInteract(mainHandApple);
            assertTrue(mainHandApple.isCancelled());
            var offHandLead = new PlayerInteractEntityEvent(appleHand, donkey, EquipmentSlot.OFF_HAND);
            mounts.protectInteract(offHandLead);
            assertFalse(offHandLead.isCancelled());

            Player strangerLead = player("Stranger", Material.LEAD, Material.AIR, false);
            ownedByOther(ownership, tiedHorse.getUniqueId(), strangerLead);
            var tiedClick = new PlayerInteractEntityEvent(strangerLead, tiedHorse, EquipmentSlot.HAND);
            mounts.protectInteract(tiedClick);
            assertTrue(tiedClick.isCancelled());
        }
    }

    @Test
    void tiedProtectionBlocksNonOwnersAcrossAllSpeciesUnlessBloodMagicEligible() {
        Player stranger = player("Stranger", Material.LEAD, Material.AIR, false);
        LeashHitch hitch = mock(LeashHitch.class);
        Cow tiedCow = animal(Cow.class, EntityType.COW, "Bessie", true, hitch);
        Horse tiedHorse = animal(Horse.class, EntityType.HORSE, "Mare", true, hitch);
        Location hitchLoc = location("TFMC_Map", 10, 64, 20);
        when(hitch.getNearbyEntities(12.0, 12.0, 12.0)).thenReturn(List.of(tiedCow, tiedHorse));
        when(hitch.getLocation()).thenReturn(hitchLoc);
        HusbandryLeashListener listener = new HusbandryLeashListener();
        HusbandryMountListener mounts = new HusbandryMountListener();

        try (MockedStatic<HusbandryOwnershipService> ownership = mockStatic(HusbandryOwnershipService.class)) {
            ownedByOther(ownership, tiedCow.getUniqueId(), stranger);
            ownedByOther(ownership, tiedHorse.getUniqueId(), stranger);

            var releashCow = new PlayerLeashEntityEvent(tiedCow, stranger, stranger, EquipmentSlot.HAND);
            listener.protectLeash(releashCow);
            assertTrue(releashCow.isCancelled());

            var unleashCow = new PlayerUnleashEntityEvent(tiedCow, stranger, EquipmentSlot.HAND);
            listener.protectUnleash(unleashCow);
            assertTrue(unleashCow.isCancelled());

            var clickHitch = new PlayerInteractEntityEvent(stranger, hitch, EquipmentSlot.HAND);
            listener.protectHitchInteract(clickHitch);
            assertTrue(clickHitch.isCancelled());

            var breakHitch = new HangingBreakByEntityEvent(hitch, stranger, HangingBreakEvent.RemoveCause.ENTITY);
            listener.protectHitchBreak(breakHitch);
            assertTrue(breakHitch.isCancelled());

            Arrow arrow = mock(Arrow.class);
            when(arrow.getShooter()).thenReturn(stranger);
            var shootHitch = new HangingBreakByEntityEvent(hitch, arrow, HangingBreakEvent.RemoveCause.ENTITY);
            listener.protectHitchBreak(shootHitch);
            assertTrue(shootHitch.isCancelled());

            // With Blood Magic eligibility, untieing/re-leashing is allowed.
            FakeBloodBridge.allow = true;
            var bloodInteractHorse = new PlayerInteractEntityEvent(stranger, tiedHorse, EquipmentSlot.HAND);
            mounts.protectInteract(bloodInteractHorse);
            assertFalse(bloodInteractHorse.isCancelled());

            var bloodReleashCow = new PlayerLeashEntityEvent(tiedCow, stranger, stranger, EquipmentSlot.HAND);
            listener.protectLeash(bloodReleashCow);
            assertFalse(bloodReleashCow.isCancelled());

            var bloodBreakHitch = new HangingBreakByEntityEvent(hitch, stranger, HangingBreakEvent.RemoveCause.ENTITY);
            listener.protectHitchBreak(bloodBreakHitch);
            assertFalse(bloodBreakHitch.isCancelled());
        }
    }

    @Test
    void auditLogsNonOwnerMovesAndSkipsOwnerStaffAndUnowned() {
        Player stranger = player("Viper", Material.LEAD, Material.AIR, false);
        Player owner = player("Owner", Material.LEAD, Material.AIR, false);
        Player staff = player("Admin", Material.LEAD, Material.AIR, false);
        Horse horse = animal(Horse.class, EntityType.HORSE, "Roach", false, null);
        Cow wildCow = animal(Cow.class, EntityType.COW, null, false, null);
        HusbandryLeashListener listener = new HusbandryLeashListener();
        UUID ownerId = UUID.randomUUID();

        UUID horseId = horse.getUniqueId();
        UUID wildCowId = wildCow.getUniqueId();
        List<HusbandryOwner> owners = List.of(new HusbandryOwner(horseId, ownerId, null, "owner"));

        try (MockedStatic<HusbandryOwnershipService> ownership = mockStatic(HusbandryOwnershipService.class)) {
            ownedByOther(ownership, horseId, stranger);
            ownership.when(() -> HusbandryOwnershipService.canManage(owner, horseId)).thenReturn(true);
            ownership.when(() -> HusbandryOwnershipService.isStaff(staff)).thenReturn(true);
            ownership.when(() -> HusbandryOwnershipService.listOwners(horseId)).thenReturn(owners);
            ownership.when(() -> HusbandryOwnershipService.hasAnyOwner(wildCowId)).thenReturn(false);

            listener.auditLeash(new PlayerLeashEntityEvent(horse, stranger, stranger, EquipmentSlot.HAND));
            assertEquals(1, logs.size());
            assertTrue(logs.get(0).contains("LEASH"));
            assertTrue(logs.get(0).contains("Viper"));
            assertTrue(logs.get(0).contains("HORSE/Roach"));
            assertTrue(logs.get(0).contains("TFMC_Map 12 65 -4"));

            // Distance snap while held by stranger logs coordinates.
            when(horse.isLeashed()).thenReturn(true);
            doReturn(stranger).when(horse).getLeashHolder();
            listener.auditUnleash(new EntityUnleashEvent(horse, EntityUnleashEvent.UnleashReason.DISTANCE));
            assertEquals(2, logs.size());
            assertTrue(logs.get(1).contains("UNLEASH(DISTANCE)"));
            assertTrue(logs.get(1).contains("Viper"));

            // Owner and unowned animals do not spam the audit log; staff non-owner actions ARE audited.
            listener.auditLeash(new PlayerLeashEntityEvent(horse, owner, owner, EquipmentSlot.HAND));
            listener.auditLeash(new PlayerLeashEntityEvent(wildCow, stranger, stranger, EquipmentSlot.HAND));
            assertEquals(2, logs.size());
            listener.auditLeash(new PlayerLeashEntityEvent(horse, staff, staff, EquipmentSlot.HAND));
            assertEquals(3, logs.size());
            assertTrue(logs.get(2).contains("staff=true"));
        }
    }

    @Test
    void fenceBreakProtectedAndAuditedAndLeadingAnotherMobDoesNotFalseUntie() {
        Player stranger = player("Stranger", Material.AIR, Material.AIR, false);
        World world = mock(World.class);
        when(world.getName()).thenReturn("TFMC_Map");
        Block fence = mock(Block.class);
        Location blockLoc = new Location(world, 10, 64, 20);
        when(fence.getWorld()).thenReturn(world);
        when(fence.getLocation()).thenReturn(blockLoc);

        LeashHitch hitch = mock(LeashHitch.class);
        Location hitchLoc = mock(Location.class);
        when(hitchLoc.getBlock()).thenReturn(fence);
        when(hitchLoc.getWorld()).thenReturn(world);
        when(hitchLoc.getBlockX()).thenReturn(10);
        when(hitchLoc.getBlockY()).thenReturn(64);
        when(hitchLoc.getBlockZ()).thenReturn(20);
        when(hitch.getLocation()).thenReturn(hitchLoc);

        Horse tiedHorse = animal(Horse.class, EntityType.HORSE, "Mare", true, hitch);
        when(hitch.getNearbyEntities(12.0, 12.0, 12.0)).thenReturn(List.of(tiedHorse));
        when(world.getNearbyEntities(blockLoc.clone().add(0.5, 0.5, 0.5), 0.75, 0.75, 0.75)).thenReturn(List.of(hitch));

        HusbandryLeashListener listener = new HusbandryLeashListener();
        UUID horseId = tiedHorse.getUniqueId();
        try (MockedStatic<HusbandryOwnershipService> ownership = mockStatic(HusbandryOwnershipService.class)) {
            ownedByOther(ownership, horseId, stranger);
            ownership.when(() -> HusbandryOwnershipService.listOwners(horseId)).thenReturn(List.of());

            var breakFence = new BlockBreakEvent(fence, stranger);
            listener.protectFenceBreak(breakFence);
            assertTrue(breakFence.isCancelled());

            // Blood Magic eligibility allows breaking the fence and logs UNTIE_FENCE_BREAK.
            FakeBloodBridge.allow = true;
            var bloodFence = new BlockBreakEvent(fence, stranger);
            listener.protectFenceBreak(bloodFence);
            assertFalse(bloodFence.isCancelled());
            listener.auditFenceBreak(bloodFence);
            assertEquals(1, logs.size());
            assertTrue(logs.get(0).contains("UNTIE_FENCE_BREAK"));

            // Leading another mob within vanilla's 7-block hitch attach radius attaches it without cancelling or logging.
            FakeBloodBridge.allow = false;
            Cow ledCow = animal(Cow.class, EntityType.COW, null, true, stranger);
            when(hitch.getNearbyEntities(7.0, 7.0, 7.0)).thenReturn(List.of(ledCow));
            var attachClick = new PlayerInteractEntityEvent(stranger, hitch, EquipmentSlot.HAND);
            listener.protectHitchInteract(attachClick);
            assertFalse(attachClick.isCancelled());
            listener.auditHitchInteract(attachClick);
            assertEquals(1, logs.size());

            // Non-owner tying an owned animal they are currently holding to a fence hitch is blocked unless eligible,
            // so nobody can lock an animal to a fence they cannot untie.
            UUID cowId = ledCow.getUniqueId();
            ownedByOther(ownership, cowId, stranger);
            var blockedHitchClick = new PlayerInteractEntityEvent(stranger, hitch, EquipmentSlot.HAND);
            listener.protectHitchInteract(blockedHitchClick);
            assertTrue(blockedHitchClick.isCancelled());
            var hitchOwnLed = new PlayerLeashEntityEvent(ledCow, hitch, stranger, EquipmentSlot.HAND);
            listener.protectLeash(hitchOwnLed);
            assertTrue(hitchOwnLed.isCancelled());

            // Mixed group (an unowned animal + a protected owned animal): hitch click proceeds so the unowned animal
            // can attach, while protectLeash still rejects the protected owned animal individually.
            Cow wildLedCow = animal(Cow.class, EntityType.COW, null, true, stranger);
            when(hitch.getNearbyEntities(7.0, 7.0, 7.0)).thenReturn(List.of(ledCow, wildLedCow));
            var mixedHitchClick = new PlayerInteractEntityEvent(stranger, hitch, EquipmentSlot.HAND);
            listener.protectHitchInteract(mixedHitchClick);
            assertFalse(mixedHitchClick.isCancelled());
            var mixedProtectedLeash = new PlayerLeashEntityEvent(ledCow, hitch, stranger, EquipmentSlot.HAND);
            listener.protectLeash(mixedProtectedLeash);
            assertTrue(mixedProtectedLeash.isCancelled());
            var mixedWildLeash = new PlayerLeashEntityEvent(wildLedCow, hitch, stranger, EquipmentSlot.HAND);
            listener.protectLeash(mixedWildLeash);
            assertFalse(mixedWildLeash.isCancelled());
            when(hitch.getNearbyEntities(7.0, 7.0, 7.0)).thenReturn(List.of(ledCow));

            // Eligible Blood Magic mage (off-cooldown) or owner can tie and untie on a fence hitch.
            FakeBloodBridge.allow = true;
            var bloodHitchClick = new PlayerInteractEntityEvent(stranger, hitch, EquipmentSlot.HAND);
            listener.protectHitchInteract(bloodHitchClick);
            assertFalse(bloodHitchClick.isCancelled());
            var bloodHitchLed = new PlayerLeashEntityEvent(ledCow, hitch, stranger, EquipmentSlot.HAND);
            listener.protectLeash(bloodHitchLed);
            assertFalse(bloodHitchLed.isCancelled());
            FakeBloodBridge.allow = false;

            Player owner = player("Owner", Material.LEAD, Material.AIR, false);
            ownership.when(() -> HusbandryOwnershipService.canManage(owner, cowId)).thenReturn(true);
            when(ledCow.getLeashHolder()).thenReturn(owner);
            var ownerHitchClick = new PlayerInteractEntityEvent(owner, hitch, EquipmentSlot.HAND);
            listener.protectHitchInteract(ownerHitchClick);
            assertFalse(ownerHitchClick.isCancelled());
            var ownerHitchLed = new PlayerLeashEntityEvent(ledCow, hitch, owner, EquipmentSlot.HAND);
            listener.protectLeash(ownerHitchLed);
            assertFalse(ownerHitchLed.isCancelled());
        }
    }

    @Test
    void bridgeFailsClosedWhenMagicAbsent() {
        HusbandryLeashBridge.serviceClass = "net.tfminecraft.magic.blood.NoSuchClass";
        assertFalse(HusbandryLeashBridge.canStealLeashed(mock(Player.class), mock(Horse.class)));
        assertFalse(HusbandryLeashBridge.canStealLeashed(null, mock(Horse.class)));
        assertFalse(HusbandryLeashBridge.canStealLeashed(mock(Player.class), null));
    }

    @Test
    void coversNonLivingUnownedAndHitchAuditPaths() {
        HusbandryLeashListener listener = new HusbandryLeashListener();
        Player stranger = player("Stranger", Material.LEAD, Material.AIR, false);
        Player owner = player("Owner", Material.LEAD, Material.AIR, false);
        org.bukkit.entity.Boat boat = mock(org.bukkit.entity.Boat.class);
        Cow wildCow = animal(Cow.class, EntityType.COW, null, false, null);
        Horse ownedHorse = animal(Horse.class, EntityType.HORSE, null, false, null);
        LeashHitch hitch = mock(LeashHitch.class);
        Location hitchLoc = location("TFMC_Map", 5, 64, 5);
        when(hitch.getType()).thenReturn(EntityType.LEASH_KNOT);
        when(hitch.getUniqueId()).thenReturn(UUID.randomUUID());
        when(hitch.getLocation()).thenReturn(hitchLoc);
        when(hitch.getNearbyEntities(12.0, 12.0, 12.0)).thenReturn(List.of(ownedHorse));
        UUID horseId = ownedHorse.getUniqueId();
        UUID wildId = wildCow.getUniqueId();
        UUID ownerAcc = UUID.randomUUID();
        UUID ownerChar = UUID.randomUUID();
        List<HusbandryOwner> owners = List.of(new HusbandryOwner(horseId, ownerAcc, ownerChar, "owner"));

        try (MockedStatic<HusbandryOwnershipService> ownership = mockStatic(HusbandryOwnershipService.class)) {
            ownedByOther(ownership, horseId, stranger);
            ownership.when(() -> HusbandryOwnershipService.canManage(owner, horseId)).thenReturn(true);
            ownership.when(() -> HusbandryOwnershipService.hasAnyOwner(wildId)).thenReturn(false);
            ownership.when(() -> HusbandryOwnershipService.listOwners(horseId)).thenReturn(owners);

            // Non-LivingEntity and unowned early exits
            listener.protectLeash(new PlayerLeashEntityEvent(boat, stranger, stranger, EquipmentSlot.HAND));
            listener.protectLeash(new PlayerLeashEntityEvent(wildCow, stranger, stranger, EquipmentSlot.HAND));
            listener.protectUnleash(new PlayerUnleashEntityEvent(boat, stranger, EquipmentSlot.HAND));
            listener.protectUnleash(new PlayerUnleashEntityEvent(wildCow, stranger, EquipmentSlot.HAND));
            listener.protectHitchInteract(new PlayerInteractEntityEvent(stranger, wildCow, EquipmentSlot.HAND));
            listener.protectHitchBreak(new HangingBreakByEntityEvent(mock(org.bukkit.entity.Painting.class), stranger, HangingBreakEvent.RemoveCause.ENTITY));
            listener.protectHitchBreak(new HangingBreakByEntityEvent(hitch, boat, HangingBreakEvent.RemoveCause.ENTITY));
            listener.auditLeash(new PlayerLeashEntityEvent(boat, stranger, stranger, EquipmentSlot.HAND));
            listener.auditUnleash(new EntityUnleashEvent(boat, EntityUnleashEvent.UnleashReason.UNKNOWN));
            listener.auditUnleash(new EntityUnleashEvent(wildCow, EntityUnleashEvent.UnleashReason.UNKNOWN));
            listener.auditUnleash(new EntityUnleashEvent(ownedHorse, EntityUnleashEvent.UnleashReason.HOLDER_GONE));
            listener.auditHitchInteract(new PlayerInteractEntityEvent(stranger, wildCow, EquipmentSlot.HAND));
            listener.auditHitchBreak(new HangingBreakByEntityEvent(mock(org.bukkit.entity.Painting.class), stranger, HangingBreakEvent.RemoveCause.ENTITY));

            // PlayerUnleashEntityEvent with null holder (unleashed before audit) + non-player holder audit
            listener.auditUnleash(new PlayerUnleashEntityEvent(ownedHorse, stranger, EquipmentSlot.HAND));
            when(ownedHorse.isLeashed()).thenReturn(true);
            doReturn(hitch).when(ownedHorse).getLeashHolder();
            listener.auditUnleash(new PlayerUnleashEntityEvent(ownedHorse, stranger, EquipmentSlot.HAND));

            // Hitch interact & break audit for non-owner and owner (owner skipped)
            when(hitch.getNearbyEntities(7.0, 7.0, 7.0)).thenReturn(List.of(wildCow));
            listener.protectHitchInteract(new PlayerInteractEntityEvent(owner, hitch, EquipmentSlot.HAND));
            listener.auditHitchInteract(new PlayerInteractEntityEvent(stranger, hitch, EquipmentSlot.HAND));
            listener.auditHitchBreak(new HangingBreakByEntityEvent(hitch, stranger, HangingBreakEvent.RemoveCause.ENTITY));
            listener.auditHitchBreak(new HangingBreakByEntityEvent(hitch, owner, HangingBreakEvent.RemoveCause.ENTITY));
            assertEquals(4, logs.size());
            assertTrue(logs.get(1).contains("LEASH_KNOT"));
            assertTrue(logs.get(1).contains(ownerAcc + "/" + ownerChar));
        }

        // Fallback logger when Cooking.plugin is null
        Cooking.plugin = null;
        try (MockedStatic<HusbandryOwnershipService> ownership = mockStatic(HusbandryOwnershipService.class)) {
            ownedByOther(ownership, horseId, stranger);
            ownership.when(() -> HusbandryOwnershipService.listOwners(horseId)).thenReturn(owners);
            listener.auditLeash(new PlayerLeashEntityEvent(ownedHorse, stranger, stranger, EquipmentSlot.HAND));
        }
    }

    private static void ownedByOther(
            MockedStatic<HusbandryOwnershipService> ownership,
            UUID animalId,
            Player actor) {
        ownership.when(() -> HusbandryOwnershipService.hasAnyOwner(animalId)).thenReturn(true);
        ownership.when(() -> HusbandryOwnershipService.canManage(actor, animalId)).thenReturn(false);
        ownership.when(() -> HusbandryOwnershipService.isStaff(actor)).thenReturn(false);
    }

    private static Player player(String name, Material mainHand, Material offHand, boolean sneaking) {
        Player player = mock(Player.class);
        PlayerInventory inv = mock(PlayerInventory.class);
        ItemStack main = mock(ItemStack.class);
        ItemStack off = mock(ItemStack.class);
        when(main.getType()).thenReturn(mainHand);
        when(off.getType()).thenReturn(offHand);
        when(inv.getItem(EquipmentSlot.HAND)).thenReturn(main);
        when(inv.getItem(EquipmentSlot.OFF_HAND)).thenReturn(off);
        when(player.getInventory()).thenReturn(inv);
        when(player.getName()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isSneaking()).thenReturn(sneaking);
        return player;
    }

    private <T extends LivingEntity> T animal(
            Class<T> type,
            EntityType entityType,
            String customName,
            boolean leashed,
            org.bukkit.entity.Entity holder) {
        T entity = mock(type);
        when(entity.getUniqueId()).thenReturn(UUID.randomUUID());
        when(entity.getType()).thenReturn(entityType);
        when(entity.customName()).thenReturn(customName == null ? null : Component.text(customName));
        when(entity.isLeashed()).thenReturn(leashed);
        if (leashed) {
            when(entity.getLeashHolder()).thenReturn(holder);
        } else {
            when(entity.getLeashHolder()).thenThrow(new IllegalStateException("Not leashed"));
        }
        Location loc = location("TFMC_Map", 12, 65, -4);
        when(entity.getLocation()).thenReturn(loc);
        return entity;
    }

    private Location location(String worldName, int x, int y, int z) {
        return new Location(world, x, y, z);
    }
}
