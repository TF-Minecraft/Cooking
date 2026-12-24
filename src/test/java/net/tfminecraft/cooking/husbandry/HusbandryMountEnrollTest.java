package net.tfminecraft.cooking.husbandry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.bukkit.entity.Cow;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Llama;
import org.junit.jupiter.api.Test;

class HusbandryMountEnrollTest {

    @Test
    void wildHorseWithoutRowIsWiped() {
        assertTrue(HusbandryMounts.shouldWipeUnowned(true, false, false, true));
    }

    @Test
    void enrolledUnownedHorseIsKept() {
        assertFalse(HusbandryMounts.shouldWipeUnowned(true, false, true, true));
    }

    @Test
    void ownedEntityIsKeptEvenIfNotConfiguredMount() {
        assertFalse(HusbandryMounts.shouldWipeUnowned(true, true, false, false));
    }

    @Test
    void unownedCowWithRowIsWiped() {
        assertTrue(HusbandryMounts.shouldWipeUnowned(true, false, true, false));
    }

    @Test
    void rideableAnimalsStayWithARecordEvenWithoutMountStats() {
        assertTrue(HusbandryMounts.staysWithRecord(mock(Llama.class)));
        Cow cow = mock(Cow.class);
        when(cow.getType()).thenReturn(EntityType.COW);
        assertFalse(HusbandryMounts.staysWithRecord(cow));
        assertFalse(HusbandryMounts.staysWithRecord(null));
    }

    @Test
    void enrollRowOnlyWhenConfiguredAndMissing() {
        assertTrue(HusbandryMounts.shouldCreateEnrollRow(true, false));
        assertFalse(HusbandryMounts.shouldCreateEnrollRow(true, true));
        assertFalse(HusbandryMounts.shouldCreateEnrollRow(false, false));
    }
}
