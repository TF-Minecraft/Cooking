package net.tfminecraft.cooking.mixing;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.tfminecraft.cooking.churn.ButterChurnCoverageTest.KitchenFixture;
import net.tfminecraft.cooking.churn.ButterChurnCoverageTest.Station;
import net.tfminecraft.cooking.item.FoodItem;
import net.tfminecraft.cooking.item.model.FoodModel;
import net.tfminecraft.cooking.loader.FoodLoader;
import net.tfminecraft.cooking.utils.DoughRising;
import net.tfminecraft.cooking.utils.ItemRef;
import net.tfminecraft.interactiblefurniture.furniture.PlacedSlot;

class MixingBowlAgingTest {
    private KitchenFixture e;
    private Station s;
    private MixingBowlAging aging;

    @BeforeEach
    void setUp() {
        e = new KitchenFixture();
        s = e.station("bowl");
        for (String slot : List.of("flour", "water", "yeast", "dough")) {
            s.define(slot);
        }
        aging = new MixingBowlAging();
        MixingBowlAging.forgetAll();

        YamlConfiguration modelCfg = new YamlConfiguration();
        modelCfg.set("unrisen.weight", 30);
        modelCfg.set("unrisen.tags", List.of("unrisen"));
        modelCfg.set("unrisen.gui.item", "v.clay_ball");
        modelCfg.set("unrisen.display.item", "v.clay_ball");
        modelCfg.set("rising.weight", 20);
        modelCfg.set("rising.tags", List.of("rising"));
        modelCfg.set("rising.gui.item", "v.snowball");
        modelCfg.set("rising.display.item", "v.snowball");
        modelCfg.set("risen.weight", 10);
        modelCfg.set("risen.tags", List.of("risen"));
        modelCfg.set("risen.gui.item", "v.bread");
        modelCfg.set("risen.display.item", "v.bread");

        YamlConfiguration typeCfg = new YamlConfiguration();
        typeCfg.set("name", "Dough");
        typeCfg.set("age.rising", 1);
        FoodItem dough = new FoodItem("dough", typeCfg);
        dough.setModel(new FoodModel("dough", modelCfg));
        e.templates.put("dough", dough);

        when(e.itemApi.getCreator().getItemFromPath("v.clay_ball")).thenAnswer(inv -> new ItemStack(Material.CLAY_BALL));
        when(e.itemApi.getCreator().getItemFromPath("v.snowball")).thenAnswer(inv -> new ItemStack(Material.SNOWBALL));
        when(e.itemApi.getCreator().getItemFromPath("v.bread")).thenAnswer(inv -> new ItemStack(Material.BREAD));
    }

    @AfterEach
    void tearDown() {
        MixingBowlAging.forgetAll();
        e.close();
    }

    @Test
    void bowlDisplayTransitionsUnrisenRisingRisenWithoutRedundantRewrites() {
        long t0 = 1_000_000L;
        MixingBowlState.setStage(s.f, MixingBowlStage.DOUGH_READY);
        MixingBowlState.setDoughReadyAt(s.f, t0);
        PlacedSlot slot = s.f.getOrCreatePlacedSlot(MixingBowlSlots.DOUGH);

        aging.tick(t0);
        verify(slot, times(1)).forceModel(argThat(stack -> stack.getType() == Material.CLAY_BALL));

        // Same stage: no extra forceModel call.
        aging.tick(t0 + 19_000L);
        verify(slot, times(1)).forceModel(any());

        // Crosses 20s: rising visual.
        aging.tick(t0 + 20_000L);
        verify(slot, times(1)).forceModel(argThat(stack -> stack.getType() == Material.SNOWBALL));

        // Still rising: no extra forceModel call.
        aging.tick(t0 + 44_000L);
        verify(slot, times(2)).forceModel(any());

        // Crosses 45s: risen visual.
        aging.tick(t0 + 45_000L);
        verify(slot, times(1)).forceModel(argThat(stack -> stack.getType() == Material.BREAD));

        // Reload cache clear forces a refresh on the next tick.
        ItemRef.clearCache();
        aging.tick(t0 + 60_000L);
        verify(slot, times(2)).forceModel(argThat(stack -> stack.getType() == Material.BREAD));
    }

    @Test
    void legacyReadyBowlWithoutTimestampStartsRisingAndMarksDirty() {
        long t0 = 2_000_000L;
        MixingBowlState.setStage(s.f, MixingBowlStage.DOUGH_READY);
        assertNull(MixingBowlState.getDoughReadyAt(s.f));

        aging.tick(t0);

        assertEquals(t0, MixingBowlState.getDoughReadyAt(s.f));
        verify(e.manager).markDirty(s.f);
    }

    @Test
    void applyElapsedRisingCarriesBowlProofingProgressAndCapsAtFinalStep() {
        FoodItem template = FoodLoader.getByString("dough");
        assertNotNull(template);

        FoodItem rising = new FoodItem(template);
        MixingBowlAging.applyElapsedRising(rising, 1_000_000L, 1_025_000L);
        assertEquals("rising", rising.getTagTrack(DoughRising.TRACK).getCurrentStep().getId());
        assertEquals(25, rising.getTagTrack(DoughRising.TRACK).getValue());

        FoodItem risen = new FoodItem(template);
        MixingBowlAging.applyElapsedRising(risen, 1_000_000L, 1_999_000L);
        assertEquals("risen", risen.getTagTrack(DoughRising.TRACK).getCurrentStep().getId());
        assertEquals(45, risen.getTagTrack(DoughRising.TRACK).getValue());

        // Null timestamp leaves dough without a track so DoughRising.ensureUnrisen handles it.
        FoodItem untouched = new FoodItem(template);
        MixingBowlAging.applyElapsedRising(untouched, null, 1_025_000L);
        assertFalse(untouched.hasTagTrack(DoughRising.TRACK));
    }

    @Test
    void stateClearRemovesDoughReadyTimestamp() {
        MixingBowlState.setDoughReadyAt(s.f, 123456L);
        assertEquals(123456L, MixingBowlState.getDoughReadyAt(s.f));

        MixingBowlState.clear(s.f);
        assertNull(MixingBowlState.getDoughReadyAt(s.f));
    }

    @Test
    void schedulerAndGuardBranchesHandleNonBowlsMissingAssetsAndDirtFallback() {
        // Non-bowl furniture and non-ready bowls are skipped cleanly.
        e.station("chair");
        MixingBowlState.setStage(s.f, MixingBowlStage.EMPTY);
        aging.tick(1_000_000L);

        // Ready bowl scheduled via start() ticks on the Bukkit scheduler.
        MixingBowlState.setStage(s.f, MixingBowlStage.DOUGH_READY);
        MixingBowlState.setDoughReadyAt(s.f, System.currentTimeMillis());
        PlacedSlot slot = s.f.getOrCreatePlacedSlot(MixingBowlSlots.DOUGH);
        aging.start();
        e.server.getScheduler().performTicks(20);
        verify(slot, times(1)).forceModel(argThat(stack -> stack.getType() == Material.CLAY_BALL));

        // forget() clears cached stage so next tick refreshes; null is ignored.
        MixingBowlAging.forget(null);
        MixingBowlAging.forget(s.f);

        // Failed ItemsAdder lookup returning DIRT is rejected and retried on the next tick.
        when(e.itemApi.getCreator().getItemFromPath("v.clay_ball")).thenReturn(new ItemStack(Material.DIRT));
        assertFalse(aging.ageBowl(s.f, MixingBowlState.getDoughReadyAt(s.f)));
        verify(slot, times(1)).forceModel(any());

        when(e.itemApi.getCreator().getItemFromPath("v.clay_ball")).thenAnswer(inv -> new ItemStack(Material.CLAY_BALL));
        assertTrue(aging.ageBowl(s.f, MixingBowlState.getDoughReadyAt(s.f)));
        verify(slot, times(2)).forceModel(argThat(stack -> stack.getType() == Material.CLAY_BALL));

        // Missing model or missing dough template returns false safely.
        MixingBowlAging.forget(s.f);
        FoodItem noModelDough = new FoodItem("dough", new YamlConfiguration());
        e.templates.put("dough", noModelDough);
        assertFalse(aging.ageBowl(s.f, MixingBowlState.getDoughReadyAt(s.f)));

        e.templates.remove("dough");
        assertFalse(aging.ageBowl(s.f, MixingBowlState.getDoughReadyAt(s.f)));

        // Missing rising track returns without modifying dough.
        List<net.tfminecraft.cooking.item.tag.TagTrack> savedTracks = net.tfminecraft.cooking.loader.TrackLoader.oList;
        try {
            net.tfminecraft.cooking.loader.TrackLoader.oList = List.of();
            FoodItem probe = new FoodItem("dough", new YamlConfiguration());
            MixingBowlAging.applyElapsedRising(probe, 1_000_000L, 1_030_000L);
            assertFalse(probe.hasTagTrack(DoughRising.TRACK));
        } finally {
            net.tfminecraft.cooking.loader.TrackLoader.oList = savedTracks;
        }
    }

    @Test
    void buildDoughRejectsDirtFallbackSoTakePreservesBowlBatch() {
        MixingBowlState.setStage(s.f, MixingBowlStage.DOUGH_READY);
        MixingBowlState.setDoughReadyAt(s.f, System.currentTimeMillis());
        e.builder.when(() -> net.tfminecraft.cooking.utils.ItemBuilder.buildComposedWithQuality(any(), anyInt()))
                .thenReturn(new ItemStack(Material.DIRT));

        net.tfminecraft.interactiblefurniture.events.FurnitureSlotItemTakeEvent take =
                new net.tfminecraft.interactiblefurniture.events.FurnitureSlotItemTakeEvent(
                        e.player, s.f, s.define(MixingBowlSlots.DOUGH), new ItemStack(Material.CLAY_BALL));
        new MixingBowlHandler().onTake(take);

        assertTrue(take.isCancelled());
        assertEquals(MixingBowlStage.DOUGH_READY, MixingBowlState.getStage(s.f));
    }
}
