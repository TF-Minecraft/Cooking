package net.tfminecraft.cooking.mixing;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;

import net.tfminecraft.cooking.Cooking;
import net.tfminecraft.cooking.cache.FurnitureCache;
import net.tfminecraft.cooking.item.FoodItem;
import net.tfminecraft.cooking.item.model.ModelData;
import net.tfminecraft.cooking.item.tag.AgeScale;
import net.tfminecraft.cooking.item.tag.TagStep;
import net.tfminecraft.cooking.item.tag.TagTrack;
import net.tfminecraft.cooking.loader.FoodLoader;
import net.tfminecraft.cooking.loader.TrackLoader;
import net.tfminecraft.cooking.utils.DoughRising;
import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.interactiblefurniture.furniture.PlacedSlot;

/**
 * Updates the visual dough stage in placed mixing bowls while dough rests in them, and carries that elapsed rising
 * progress onto the picked-up dough item.
 */
public final class MixingBowlAging {

    private record Shown(String stepId, int generation) {}

    // Only touched on the server thread; dropped automatically when a furniture instance is unloaded.
    private static final Map<Furniture, Shown> SHOWN = new WeakHashMap<>();

    // forgetAll can come from an ItemsAdder reload event on any thread.
    private static final AtomicInteger GENERATION = new AtomicInteger();

    public void start() {
        new BukkitRunnable() {
            @Override
            public void run() {
                tick();
            }
        }.runTaskTimer(Cooking.plugin, 20L, 20L);
    }

    public void tick() {
        tick(System.currentTimeMillis());
    }

    void tick(long now) {
        Map<UUID, Furniture> placed = InteractibleFurniture.getInstance()
                .getFurnitureManager()
                .getPlacedFurniture();

        for (Furniture furniture : placed.values()) {
            if (!FurnitureCache.isMixingBowl(furniture)) {
                continue;
            }
            if (MixingBowlState.getStage(furniture) != MixingBowlStage.DOUGH_READY) {
                SHOWN.remove(furniture);
                continue;
            }
            ageBowl(furniture, now);
        }
    }

    boolean ageBowl(Furniture furniture, long now) {
        Long readyAt = MixingBowlState.getDoughReadyAt(furniture);
        if (readyAt == null) {
            readyAt = now;
            MixingBowlState.setDoughReadyAt(furniture, readyAt);
            InteractibleFurniture.getInstance().getFurnitureManager().markDirty(furniture);
        }

        FoodItem doughTemplate = FoodLoader.getByString("dough");
        if (doughTemplate == null) {
            return false;
        }

        FoodItem probe = new FoodItem(doughTemplate);
        probe.setOrigin("Wheat");
        applyElapsedRising(probe, readyAt, now);

        TagTrack rising = probe.getTagTrack(DoughRising.TRACK);
        TagStep step = rising != null ? rising.getCurrentStep() : null;
        String stepId = step != null ? step.getId() : "";

        int generation = GENERATION.get();
        Shown previous = SHOWN.get(furniture);
        if (previous != null && previous.generation() == generation && previous.stepId().equals(stepId)) {
            return false;
        }

        ModelData model = probe.getModelData();
        if (model == null) {
            return false;
        }
        ItemStack visual = model.apply(furniture.getId(), new ItemStack(Material.PAPER));
        if (visual == null || visual.getType().isAir() || visual.getType() == Material.DIRT) {
            return false;
        }

        PlacedSlot slot = furniture.getOrCreatePlacedSlot(MixingBowlSlots.DOUGH);
        slot.forceModel(visual);
        SHOWN.put(furniture, new Shown(stepId, generation));
        return true;
    }

    /** Applies the dough's rising progress since {@code readyAt} (epoch millis) onto {@code dough}. */
    public static void applyElapsedRising(FoodItem dough, Long readyAt, long now) {
        if (dough == null || readyAt == null || !"dough".equalsIgnoreCase(dough.getId())) {
            return;
        }
        TagTrack template = TrackLoader.getByString(DoughRising.TRACK);
        if (template == null) {
            return;
        }
        long elapsedSeconds = Math.max(0L, (now - readyAt) / 1000L);
        AgeScale.Scaled scaled = AgeScale.apply(0, elapsedSeconds, dough.resolveAgeMultiplier(DoughRising.TRACK), 0.0);
        int value = scaled.value();
        double leftover = scaled.leftover();

        TagTrack rising = new TagTrack(template);
        List<TagStep> steps = rising.getSteps();
        if (!steps.isEmpty()) {
            long maxStep = steps.get(steps.size() - 1).getRequiredValue();
            if (value >= maxStep) {
                value = (int) Math.min(Integer.MAX_VALUE, maxStep);
                leftover = 0.0;
            }
        }
        rising.setValue(value);
        dough.addOrModifyTrack(rising);
        dough.setAgeRemainder(DoughRising.TRACK, leftover);
    }

    public static void forget(Furniture furniture) {
        if (furniture != null) {
            SHOWN.remove(furniture);
        }
    }

    /** Ends every cached bowl display, so each ready bowl is refreshed after /cooking reload or /iareload. */
    public static void forgetAll() {
        GENERATION.incrementAndGet();
    }
}
