package net.tfminecraft.cooking.oven;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import net.tfminecraft.cooking.Texts;
import net.tfminecraft.cooking.baking.BakingTrayRegistry;
import net.tfminecraft.cooking.heat.HeatSources;
import net.tfminecraft.cooking.pie.PieConfig;
import net.tfminecraft.cooking.pie.PieTin;
import net.tfminecraft.cooking.pizza.PizzaConfig;
import net.tfminecraft.interactiblefurniture.events.FurnitureSlotFurnitureAddEvent;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.interactiblefurniture.furniture.SlotType;

public final class OvenCavityHandler implements Listener {

    @EventHandler(priority = EventPriority.HIGH)
    public void onFurnitureAdd(FurnitureSlotFurnitureAddEvent event) {
        Furniture parent = event.getFurniture();
        if (!HeatSources.isConsumer(parent)) {
            return;
        }
        if (event.getSlot().getSlotType() != SlotType.FURNITURE) {
            return;
        }

        Furniture nested = event.getNested();
        if (nested == null || BakingTrayRegistry.isTray(nested) || PizzaConfig.isPeel(nested)) {
            return;
        }
        boolean tin = PieConfig.isTin(nested);
        if (tin && PieTin.fitsOven(nested)) {
            return;
        }

        event.setCancelled(true);
        Texts.send(event.getPlayer(), tin ? "pie.not-filled" : "oven.wrong-piece");
    }
}
