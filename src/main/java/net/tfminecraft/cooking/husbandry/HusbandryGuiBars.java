package net.tfminecraft.cooking.husbandry;


import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;

final class HusbandryGuiBars {

    static final int BAR_SLOTS = 5;

    private HusbandryGuiBars() {}

    static int yieldPercent(HusbandryAnimal animal) {
        if (animal == null) {
            return 0;
        }
        int effective = HusbandryConfig.effectiveGenetics(animal);
        int max = HusbandryConfig.maxGenetics();
        return (int) Math.round(100.0 * effective / max);
    }

    static int filledSegments(int value, int max) {
        if (max <= 0 || value <= 0) {
            return 0;
        }
        return Math.max(0, Math.min(BAR_SLOTS, (int) Math.round(BAR_SLOTS * (double) value / max)));
    }

    static ItemStack barSegment(String labelKey, int value, int max, boolean filled) {
        Material material = filled ? Material.GREEN_CONCRETE : Material.GRAY_CONCRETE;
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Texts.get(labelKey).item());
            meta.lore(Texts.lore("inspect.bar", Arg.text("value", value), Arg.text("max", max)));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    static void fillBar(org.bukkit.inventory.Inventory inv, int startSlot, String labelKey, int value, int max) {
        int filled = filledSegments(value, max);
        for (int i = 0; i < BAR_SLOTS; i++) {
            inv.setItem(startSlot + i, barSegment(labelKey, value, max, i < filled));
        }
    }
}
