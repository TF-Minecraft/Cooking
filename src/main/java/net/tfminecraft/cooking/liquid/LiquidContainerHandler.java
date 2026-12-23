package net.tfminecraft.cooking.liquid;

import net.tfminecraft.tlibs.feedback.Arg;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;

import net.tfminecraft.cooking.Texts;
import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.cooking.Cooking;
import net.tfminecraft.cooking.cache.FurnitureCache;
import net.tfminecraft.cooking.cache.ItemCache;
import net.tfminecraft.cooking.cup.BucketItems;
import net.tfminecraft.cooking.cup.CupItems;
import net.tfminecraft.cooking.cup.MilkBucketConverter;
import net.tfminecraft.cooking.cup.MilkBucketSnapshot;
import net.tfminecraft.cooking.brewery.BrewLiquid;
import net.tfminecraft.cooking.condiment.CondimentConfig;
import net.tfminecraft.cooking.item.FoodItem;
import net.tfminecraft.cooking.utils.FoodParser;
import net.tfminecraft.cooking.utils.HeldStack;
import net.tfminecraft.cooking.utils.InventoryAdder;
import net.tfminecraft.cooking.utils.ItemBuilder;
import net.tfminecraft.cooking.utils.StationChunks;
import net.tfminecraft.interactiblefurniture.events.FurnitureBreakEvent;
import net.tfminecraft.interactiblefurniture.events.FurnitureInteractEvent;
import net.tfminecraft.interactiblefurniture.events.FurniturePlaceEvent;
import net.tfminecraft.interactiblefurniture.events.FurnitureSlotItemTakeEvent;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;

public final class LiquidContainerHandler implements Listener {

    public void resumeLoadedContainers() {
        for (Furniture furniture : InteractibleFurniture.getInstance().getFurnitureManager().getPlacedFurniture().values()) {
            resumeContainer(furniture);
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        Bukkit.getScheduler().runTaskLater(Cooking.plugin, () -> resumeContainersInChunk(chunk), 1L);
    }

    @EventHandler
    public void onPlace(FurniturePlaceEvent event) {
        Furniture furniture = event.getFurniture();
        if (!FurnitureCache.isLiquidContainer(furniture)) {
            return;
        }
        LiquidContainerState.clear(furniture);
        LiquidContainerDisplay.clearAll(furniture);
        markDirty(furniture);
    }

    @EventHandler
    public void onInteract(FurnitureInteractEvent event) {
        Furniture furniture = event.getFurniture();
        if (!FurnitureCache.isLiquidContainer(furniture)) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            Texts.send(player, "container.hold-to-use");
            return;
        }

        if (hand.getType() == Material.WATER_BUCKET) {
            handleWaterBucket(furniture, player);
            return;
        }
        if (ItemCache.isMilkBucket(hand)) {
            handleMilkBucket(furniture, player);
            return;
        }
        if (ItemCache.isEmptyCup(hand)) {
            handleDispense(furniture, player);
            return;
        }
        BrewLiquid brew = BrewLiquid.from(hand);
        if (brew != null) {
            handleWine(furniture, player, brew);
            return;
        }
        if (hand.getType() == Material.GLASS_BOTTLE && FoodItem.fromItem(hand) == null) {
            handleVinegar(furniture, player);
            return;
        }

        Texts.send(player, "container.wrong-item");
    }

    @EventHandler
    public void onTake(FurnitureSlotItemTakeEvent event) {
        Furniture furniture = event.getFurniture();
        if (!FurnitureCache.isLiquidContainer(furniture)) {
            return;
        }
        String slotId = event.getSlot().getId();
        if (slotId != null && slotId.startsWith("liquid_")) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBreak(FurnitureBreakEvent event) {
        Furniture furniture = event.getFurniture();
        if (!FurnitureCache.isLiquidContainer(furniture)) {
            return;
        }
        LiquidContainerAging.stop(furniture);
    }

    private void handleWaterBucket(Furniture furniture, Player player) {
        if (ItemCache.blocksPerBucket <= 0) {
            Texts.send(player, "container.bucket-not-emptied");
            return;
        }
        if (!LiquidContainerState.canAccept(furniture, LiquidContainerState.TYPE_WATER)) {
            Texts.send(player, held(furniture));
            return;
        }
        if (LiquidContainerState.getBlocks(furniture) >= ItemCache.maxBlocks) {
            Texts.send(player, "container.full");
            return;
        }

        LiquidContainerState.setType(furniture, LiquidContainerState.TYPE_WATER);
        LiquidContainerState.addBlocks(furniture, ItemCache.blocksPerBucket, ItemCache.maxBlocks);
        player.getInventory().setItemInMainHand(BucketItems.empty());
        player.updateInventory();
        furniture.getLoc().getWorld().playSound(furniture.getLoc(), Sound.ITEM_BUCKET_EMPTY, 1f, 1f);

        LiquidContainerDisplay.sync(furniture);
        LiquidContainerAging.stop(furniture);
        markDirty(furniture);
    }

    private void handleMilkBucket(Furniture furniture, Player player) {
        if (ItemCache.blocksPerBucket <= 0) {
            Texts.send(player, "container.bucket-not-emptied");
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        ItemStack converted = MilkBucketConverter.convertIfNeeded(player, hand);
        if (converted != hand) {
            player.getInventory().setItemInMainHand(converted);
            player.updateInventory();
        }
        if (!LiquidContainerState.canAccept(furniture, LiquidContainerState.TYPE_MILK)) {
            Texts.send(player, held(furniture));
            return;
        }
        if (LiquidContainerState.getBlocks(furniture) >= ItemCache.maxBlocks) {
            Texts.send(player, "container.full");
            return;
        }

        boolean firstMilk = LiquidContainerState.isEmpty(furniture)
                || LiquidContainerState.getType(furniture) == null;
        if (firstMilk) {
            int quality = MilkBucketSnapshot.readQuality(player, converted);
            int freshness = MilkBucketSnapshot.readDairyFreshness(player, converted);
            String origin = MilkBucketSnapshot.readOrigin(player, converted);
            LiquidContainerState.setMilkSnapshot(furniture, quality, freshness, origin);
        } else {
            LiquidContainerState.tickAge(furniture);
        }

        LiquidContainerState.setType(furniture, LiquidContainerState.TYPE_MILK);
        LiquidContainerState.addBlocks(furniture, ItemCache.blocksPerBucket, ItemCache.maxBlocks);
        player.getInventory().setItemInMainHand(BucketItems.empty());
        player.updateInventory();
        furniture.getLoc().getWorld().playSound(furniture.getLoc(), Sound.ITEM_BUCKET_EMPTY, 1f, 1f);

        LiquidContainerDisplay.sync(furniture);
        LiquidContainerAging.start(furniture);
        markDirty(furniture);
    }

    private void handleDispense(Furniture furniture, Player player) {
        if (LiquidContainerState.isEmpty(furniture)) {
            Texts.send(player, "container.empty");
            return;
        }
        if (LiquidContainerState.TYPE_WINE.equalsIgnoreCase(LiquidContainerState.getType(furniture))) {
            Texts.send(player, "container.needs-bottle");
            return;
        }

        ItemStack hand = player.getInventory().getItemInMainHand();

        LiquidContainerState.tickAge(furniture);
        String type = LiquidContainerState.getType(furniture);
        ItemStack cup;
        if (LiquidContainerState.TYPE_MILK.equalsIgnoreCase(type)) {
            cup = CupItems.cupOfMilk(
                    player,
                    LiquidContainerState.getMilkQuality(furniture),
                    LiquidContainerState.getDairyFreshness(furniture),
                    LiquidContainerState.getMilkOrigin(furniture));
        } else {
            cup = CupItems.cupOfWater();
        }

        if (cup == null || cup.getType().isAir()) {
            Texts.send(player, "container.cup-not-filled");
            return;
        }

        boolean lastCup = hand.getAmount() <= 1;
        if (!lastCup && !hasStorageSlot(player)) {
            Texts.send(player, "container.no-room");
            return;
        }

        LiquidContainerState.removeBlock(furniture);
        if (lastCup) {
            player.getInventory().setItemInMainHand(cup);
        } else {
            hand.setAmount(hand.getAmount() - 1);
            ItemStack leftover = InventoryAdder.addItem(player, cup);
            if (leftover != null) {
                furniture.getLoc().getWorld().dropItemNaturally(furniture.getLoc(), leftover);
            }
        }
        player.updateInventory();
        furniture.getLoc().getWorld().playSound(furniture.getLoc(), Sound.ITEM_BOTTLE_FILL, 1f, 1f);

        LiquidContainerDisplay.sync(furniture);
        if (LiquidContainerState.isEmpty(furniture)
                || !LiquidContainerState.TYPE_MILK.equalsIgnoreCase(LiquidContainerState.getType(furniture))) {
            LiquidContainerAging.stop(furniture);
        }
        markDirty(furniture);
    }

    /** Wine or cider poured in sours into vinegar (condiments.yml); each bottle is one level and restarts the clock. */
    private void handleWine(Furniture furniture, Player player, BrewLiquid brew) {
        String origin = CondimentConfig.vinegarOrigin(brew.name());
        if (origin == null) {
            Texts.send(player, "container.wrong-brew");
            return;
        }
        boolean sameWine = LiquidContainerState.isEmpty(furniture)
                || origin.equals(LiquidContainerState.getVinegarOrigin(furniture));
        if (!LiquidContainerState.canAccept(furniture, LiquidContainerState.TYPE_WINE) || !sameWine) {
            Texts.send(player, held(furniture));
            return;
        }
        if (LiquidContainerState.getBlocks(furniture) >= ItemCache.maxBlocks) {
            Texts.send(player, "container.full");
            return;
        }
        if (LiquidContainerState.isEmpty(furniture)) LiquidContainerState.clear(furniture);
        LiquidContainerState.setType(furniture, LiquidContainerState.TYPE_WINE);
        LiquidContainerState.setSouring(furniture, origin, brew.stars(),
                System.currentTimeMillis() + CondimentConfig.vinegarMillis());
        LiquidContainerState.addBlocks(furniture, 1, ItemCache.maxBlocks);
        HeldStack.useOneKeepStack(player, new ItemStack(Material.GLASS_BOTTLE));
        furniture.getLoc().getWorld().playSound(furniture.getLoc(), Sound.ITEM_BOTTLE_EMPTY, 1f, 1f);
        LiquidContainerDisplay.sync(furniture);
        markDirty(furniture);
    }

    /** An empty glass bottle draws one level of vinegar once the wine has soured. */
    private void handleVinegar(Furniture furniture, Player player) {
        if (LiquidContainerState.isEmpty(furniture)
                || !LiquidContainerState.TYPE_WINE.equalsIgnoreCase(LiquidContainerState.getType(furniture))) {
            Texts.send(player, "container.needs-wine");
            return;
        }
        long left = LiquidContainerState.getSouredAt(furniture) - System.currentTimeMillis();
        if (left > 0) {
            long minutes = Math.max(1, (left + 59_999) / 60_000);
            Texts.send(player, "container.souring", Arg.text("minutes", minutes));
            return;
        }
        FoodParser.Result parsed = FoodParser.parse(CondimentConfig.vinegarOutput()
                .replace("{origin}", LiquidContainerState.getVinegarOrigin(furniture)));
        ItemStack vinegar = parsed == null || parsed.template == null ? null
                : ItemBuilder.buildSingleWithQuality(parsed.template, null, LiquidContainerState.getVinegarQuality(furniture));
        if (vinegar == null) {
            Texts.send(player, "container.bottle-not-filled");
            return;
        }
        LiquidContainerState.removeBlock(furniture);
        HeldStack.useOneKeepStack(player, vinegar);
        furniture.getLoc().getWorld().playSound(furniture.getLoc(), Sound.ITEM_BOTTLE_FILL, 1f, 1f);
        LiquidContainerDisplay.sync(furniture);
        markDirty(furniture);
    }

    /** The text that says what this container already holds. */
    private static String held(Furniture furniture) {
        String type = LiquidContainerState.getType(furniture);
        if (LiquidContainerState.TYPE_WATER.equalsIgnoreCase(type)) return "container.has-water";
        if (LiquidContainerState.TYPE_MILK.equalsIgnoreCase(type)) return "container.has-milk";
        if (LiquidContainerState.TYPE_WINE.equalsIgnoreCase(type)) return "container.has-wine";
        return "container.has-other";
    }

    private static boolean hasStorageSlot(Player player) {
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack == null || stack.getType() == Material.AIR) {
                return true;
            }
        }
        return false;
    }

    private void resumeContainer(Furniture furniture) {
        if (!FurnitureCache.isLiquidContainer(furniture)) {
            return;
        }
        LiquidContainerState.tickAge(furniture);
        LiquidContainerDisplay.sync(furniture);
        if (LiquidContainerState.TYPE_MILK.equalsIgnoreCase(LiquidContainerState.getType(furniture))
                && !LiquidContainerState.isEmpty(furniture)) {
            LiquidContainerAging.start(furniture);
        }
    }

    private void resumeContainersInChunk(Chunk chunk) {
        for (Furniture furniture : StationChunks.furnitureIn(chunk)) {
            resumeContainer(furniture);
        }
    }

    private static void markDirty(Furniture furniture) {
        InteractibleFurniture.getInstance().getFurnitureManager().markDirty(furniture);
    }
}
