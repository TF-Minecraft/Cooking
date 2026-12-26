package net.tfminecraft.cooking.husbandry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.database.SqliteDatabaseException;
import net.tfminecraft.cooking.Cooking;

public final class HusbandryTickTask {

    private static final long PERIOD_TICKS = 20L * 60L;

    /** Ticks in a row that left relaxed saves waiting for their sync before a warning is logged. */
    static final int WAITING_WARN_TICKS = 5;

    static int denied;
    private static long lastMicros, peakMicros;
    private static final java.util.Deque<UUID> queue = new java.util.ArrayDeque<>();
    private static int ticks;
    private static int taskId = -1;
    private static int waitingTicks;

    private HusbandryTickTask() {}

    public static void start() {
        if (taskId != -1 || Cooking.plugin == null) {
            return;
        }
        waitingTicks = 0;
        ticks = 0;
        HusbandryLedAway.start();
        taskId = Bukkit.getScheduler().runTaskTimer(
                Cooking.plugin, HusbandryTickTask::pulse, 1, 1).getTaskId();
    }

    public static void stop() {
        if (taskId == -1) {
            return;
        }
        Bukkit.getScheduler().cancelTask(taskId);
        taskId = -1;
        queue.clear();
        HusbandryLedAway.clear();
        // A reload starts the minute over: sync what waits now, not up to two minutes from the last tick.
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository != null) {
            if (queue.isEmpty()) syncRelaxed(repository);
        }
    }

    static void report(org.bukkit.entity.Player player, HusbandryRepository repo) {
        Map<String, Integer> chunks = new HashMap<>();
        for (var animal : HusbandryEntities.snapshotLoaded()) {
            var e = Bukkit.getEntity(animal.uuid());
            if (e == null) continue;
            var at = e.getLocation();
            chunks.merge(e.getWorld().getName() + "/" + (at.getBlockX() >> 4) + "/" + (at.getBlockZ() >> 4), 1, Integer::sum);
        }
        Texts.send(player, "animals.stats", Arg.text("owned", repo.property.all().size()),
                Arg.text("untamed", repo.untamed()),
                Arg.text("chunk", chunks.values().stream().mapToInt(Integer::intValue).max().orElse(0)),
                Arg.text("denied", denied), Arg.text("last", lastMicros), Arg.text("peak", peakMicros));
    }

    private static void pulse() {
        if (++ticks % 20 == 0) {
            for (var player : Bukkit.getOnlinePlayers()) {
                var mount = player.getVehicle();
                if (mount != null && HusbandryMounts.isMount(mount)
                        && HusbandryOwnershipService.hasAnyOwner(mount.getUniqueId())
                        && !HusbandryOwnershipService.isStaff(player)
                        && !HusbandryOwnershipService.canUse(player, mount.getUniqueId(), false)) player.leaveVehicle();
            }
            HusbandryLedAway.second();
        }
        if (ticks >= PERIOD_TICKS) {
            ticks = 0;
            HusbandryLedAway.minute();
            HusbandryEntities.retryReceipts();
            for (var animal : HusbandryEntities.snapshotLoaded()) queue.add(animal.uuid());
        } else if (queue.isEmpty()) return;
        long start = System.nanoTime();
        tick();
        lastMicros = (System.nanoTime() - start) / 1000;
        peakMicros = Math.max(peakMicros, lastMicros);
    }

    private static void tick() {
        HusbandryRepository repository = HusbandryEntities.repository();
        if (repository == null) {
            queue.clear();
            return;
        }
        try {
            saveBatch(repository);
        } finally {
            // However the last batch ended, the relaxed saves of this pass and of chunk loads and
            // unloads are put on disk now. A last commit that changes no row would not do that.
            if (queue.isEmpty()) syncRelaxed(repository);
        }
    }

    private static void saveBatch(HusbandryRepository repository) {
        long now = System.currentTimeMillis();
        List<HusbandryAnimal> dirty = new ArrayList<>();
        Map<UUID, byte[]> snapshots = new HashMap<>();
        // Resolve at execution time so an unload, death or transfer cannot resurrect a stale row.
        int batch = Math.max(24, (queue.size() + 99) / 100);
        for (int i = 0; i < batch && !queue.isEmpty(); i++) {
            var animal = HusbandryEntities.getLoaded(queue.removeFirst()).orElse(null);
            if (animal == null) continue;
            Entity entity = Bukkit.getEntity(animal.uuid());
            if (!(entity instanceof LivingEntity) || entity.isDead()) {
                HusbandryEntities.evict(animal.uuid());
                continue;
            }
            LivingEntity living = (LivingEntity) entity;
            if (HusbandrySimulator.visitLongEnough(animal, now)) {
                HusbandrySimulator.tickLoaded(animal, now);
            }
            HusbandryLocation.remember(animal, living);
            HusbandryGrowth.applyMaturity(living, animal, now);
            HusbandryMounts.applyStats(living, animal);
            HusbandryShed.tryShed(living, animal, now);
            HusbandryEggs.tryLay(living, animal, now);
            dirty.add(animal);
            HusbandryStateDisplay.sync(living, animal);
            if (HusbandrySnapshots.shouldCapture(animal)) {
                byte[] snapshot = HusbandrySnapshots.capture(living, false);
                if (snapshot != null) {
                    snapshots.put(animal.uuid(), snapshot);
                }
            }
        }
        if (dirty.isEmpty()) return;
        try {
            // One disk sync per pass, not per batch: only the last batch commits with its own.
            repository.saveLoaded(dirty, snapshots, now, !queue.isEmpty());
        } catch (SqliteDatabaseException together) {
            // A failing snapshot must not cost the animals their save: write the two apart.
            Bukkit.getLogger().warning("[Cooking] Husbandry tick save failed as a whole, saving animals and snapshots apart: "
                    + together.getMessage());
            try {
                repository.upsertAnimals(dirty);
            } catch (SqliteDatabaseException ex) {
                Bukkit.getLogger().severe("[Cooking] Failed to persist husbandry tick: " + ex.getMessage());
            }
            HusbandrySnapshots.save(repository, snapshots);
        }
    }

    private static void syncRelaxed(HusbandryRepository repository) {
        boolean synced;
        try {
            synced = repository.syncRelaxed();
        } catch (SqliteDatabaseException ex) {
            Bukkit.getLogger().severe("[Cooking] Failed to sync husbandry saves: " + ex.getMessage());
            return;
        }
        // A checkpoint that another program holds back fails without an error, minute after minute.
        if (synced) {
            if (waitingTicks >= WAITING_WARN_TICKS) {
                Bukkit.getLogger().info("[Cooking] Husbandry saves are synced to disk again.");
            }
            waitingTicks = 0;
        } else if (++waitingTicks == WAITING_WARN_TICKS) {
            Bukkit.getLogger().warning("[Cooking] Husbandry saves have waited " + WAITING_WARN_TICKS
                    + " minutes for their disk sync, probably because another program is reading husbandry.db."
                    + " A power loss could roll back the animal saves since then.");
        }
    }
}
