package net.tfminecraft.cooking.utils;

import java.util.HashMap;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import net.tfminecraft.cooking.item.FoodItem;
import net.tfminecraft.cooking.manager.ConversionManager;

public class InventoryAdder {
    public static ItemStack addItem(Player p, ItemStack in) {
        FoodItem fIn = FoodItem.fromItem(in);
        PlayerInventory inv = p.getInventory();
        int amount = in.getAmount();

        if (fIn == null) {
            HashMap<Integer, ItemStack> left = inv.addItem(in);
            if (left.isEmpty()) return null;
            return left.values().iterator().next();
        }

        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack cur = inv.getItem(slot);
            int space = room(inv, fIn, in, cur);
            if (space <= 0) continue;

            int add = Math.min(space, amount);
            // Keep the older copy's data, so adding food never makes the stack fresher.
            inv.setItem(slot, ConversionManager.mergedFood(cur, in, add));
            amount -= add;

            if (amount <= 0) return null;
        }

        ItemStack rest = in.clone();
        rest.setAmount(amount);

        HashMap<Integer, ItemStack> left = inv.addItem(rest);
        if (left.isEmpty()) return null;
        return left.values().iterator().next();
    }

    /** True when the player holds an equal food, differing at most in aging, with room for more. */
    public static boolean hasStackFor(Player p, ItemStack in) {
        FoodItem fIn = FoodItem.fromItem(in);
        if (fIn == null) return false;
        PlayerInventory inv = p.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            if (room(inv, fIn, in, inv.getItem(slot)) > 0) return true;
        }
        return false;
    }

    /** True when the player holds a food of the same kind, whatever its quality or age, with room for more. */
    public static boolean hasStackOfKind(Player p, ItemStack food) {
        FoodItem kind = FoodItem.fromItem(food);
        if (kind == null) return false;
        PlayerInventory inv = p.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack cur = inv.getItem(slot);
            // As in room(), compare the material and amount before reading the food data.
            if (cur == null || cur.getType() != food.getType()) continue;
            if (cur.getAmount() >= Math.min(cur.getMaxStackSize(), inv.getMaxStackSize())) continue;
            FoodItem held = FoodItem.fromItem(cur);
            if (held != null && sameKind(kind, held)) return true;
        }
        return false;
    }

    private static int room(PlayerInventory inv, FoodItem fIn, ItemStack in, ItemStack cur) {
        // Equal foods share a material; checking it first keeps per-tick pickup attempts cheap.
        if (cur == null || cur.getType() != in.getType()) return 0;

        FoodItem fCur = FoodItem.fromItem(cur);
        if (fCur == null) return 0;

        if (!equalsFood(fIn, fCur)) return 0;
        if (!ConversionManager.sameApartFromAging(in, cur)) return 0;

        return Math.min(cur.getMaxStackSize(), inv.getMaxStackSize()) - cur.getAmount();
    }

    private static boolean sameKind(FoodItem a, FoodItem b) {
        if (!a.getCategory().equals(b.getCategory())) return false;
        if (!a.getId().equals(b.getId())) return false;
        // Don't stack different origins (Carrot vs Potato, etc.)
        String originA = a.getOrigin();
        String originB = b.getOrigin();
        return originA == null ? originB == null : originA.equalsIgnoreCase(originB);
    }

    public static boolean equalsFood(FoodItem a, FoodItem b) {
        if (!sameKind(a, b)) return false;
        if (a.getQualityMin() != b.getQualityMin()) return false;
        if (a.getTagTracks().size() != b.getTagTracks().size()) return false;
        if (!a.sameTags(b)) return false;
        if (a.hasSauce() || b.hasSauce()) return false;
        return true;
    }
}
