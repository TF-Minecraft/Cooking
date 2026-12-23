package net.tfminecraft.cooking.crops;

import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import net.tfminecraft.cooking.Texts;

public final class CropPlantingListener implements Listener {
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlant(BlockPlaceEvent event) {
        Block crop = event.getBlockPlaced();
        if (CropPlantingRule.requiresOpenSky(crop.getType())
                && !CropPlantingRule.hasOpenSky(crop.getLocation())) {
            event.setCancelled(true);
            Texts.send(event.getPlayer(), "crops.needs-sky");
        }
    }
}
