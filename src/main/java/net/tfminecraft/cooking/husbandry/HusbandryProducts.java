package net.tfminecraft.cooking.husbandry;

import java.util.ArrayList;
import java.util.List;
import net.tfminecraft.cooking.Texts;

public final class HusbandryProducts {

    private HusbandryProducts() {}

    public static boolean hasProducts(HusbandrySpecies species) {
        if (species == null) {
            return false;
        }
        return species.canSlaughter()
                || species.canShear()
                || species.canShed()
                || species.canMilk()
                || species.hasEgg();
    }

    /** The {@link Texts} keys of how players get this species' products. */
    public static List<String> modeKeys(HusbandrySpecies species) {
        List<String> keys = new ArrayList<>();
        if (species == null) {
            return keys;
        }
        if (species.canSlaughter()) {
            keys.add("inspect.on-slaughter");
        }
        if (species.canShear()) {
            keys.add("inspect.shear");
        }
        if (species.canShed()) {
            keys.add("inspect.shed");
        }
        if (species.canMilk()) {
            keys.add("inspect.milk");
        }
        if (species.hasEgg()) {
            keys.add("inspect.eggs");
        }
        return keys;
    }
}
