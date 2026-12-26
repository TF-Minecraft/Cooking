package net.tfminecraft.cooking.husbandry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;

public final class HusbandryRoster {

    private HusbandryRoster() {}

    public static List<Message> render(
            String ownerName,
            boolean self,
            List<HusbandryOwned> owned,
            int maxAnimals,
            long nowMillis) {
        return render(ownerName, self, owned, maxAnimals, nowMillis, uuid -> false, 0);
    }

    public static List<Message> render(
            String ownerName,
            boolean self,
            List<HusbandryOwned> owned,
            int maxAnimals,
            long nowMillis,
            Predicate<UUID> missing,
            int gone) {
        List<HusbandryOwned> rows = owned == null ? List.of() : owned;
        Arg count = Arg.text("count", rows.size());
        Arg player = Arg.text("player", plain(ownerName));
        List<Message> lines = new ArrayList<>();
        lines.add(self ? Texts.get("roster.own-title", count)
                : Texts.get("roster.title", player, count, Arg.text("max", Math.max(1, maxAnimals))));
        if (gone > 0) {
            lines.add(Texts.get("roster.gone", Arg.text("count", gone)));
        }
        if (rows.isEmpty()) {
            if (gone > 0) {
                return lines;
            }
            if (self) {
                lines.add(Texts.get("roster.none"));
                lines.add(Texts.get("roster.how-to-claim"));
            } else {
                lines.add(Texts.get("roster.none-other", player));
            }
            return lines;
        }
        List<HusbandryOwned> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator
                .comparing((HusbandryOwned row) -> sortLabel(row).toLowerCase(Locale.ROOT))
                .thenComparing(row -> speciesLabel(row.animal().type()).toLowerCase(Locale.ROOT))
                .thenComparing(row -> row.animal().uuid() == null ? "" : row.animal().uuid().toString()));
        for (HusbandryOwned row : sorted) {
            lines.add(line(row, nowMillis, missing.test(row.animal().uuid())));
        }
        return lines;
    }

    static String speciesLabel(String type) {
        if (type == null || type.isBlank()) {
            return "Animal";
        }
        String raw = type.toLowerCase(Locale.ROOT).replace('_', ' ');
        StringBuilder out = new StringBuilder();
        for (String word : raw.split(" ")) {
            if (word.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(word.charAt(0)));
            if (word.length() > 1) {
                out.append(word.substring(1));
            }
        }
        return out.isEmpty() ? "Animal" : out.toString();
    }

    private static String sortLabel(HusbandryOwned owned) {
        String name = plain(owned.animal().name());
        if (!name.isEmpty()) {
            return name;
        }
        return speciesLabel(owned.animal().type());
    }

    private static Message line(HusbandryOwned owned, long nowMillis, boolean missing) {
        HusbandryAnimal animal = owned.animal();
        String species = speciesLabel(animal.type());
        String name = plain(animal.name());
        boolean named = !name.isEmpty() && !name.equalsIgnoreCase(species);
        List<Component> details = new ArrayList<>();
        if (named) {
            details.add(part("roster.species", Arg.text("species", species)));
        }
        if ("coowner".equals(owned.role())) {
            details.add(part("roster.co-owner"));
        }
        if (!HusbandryGrowth.isMature(animal, nowMillis)) {
            details.add(part("roster.growing"));
        }
        details.add(status(animal));
        if (missing) {
            details.add(part("roster.missing").hoverEvent(HoverEvent.showText(part("roster.missing-hover"))));
        }
        if (!missing) {
            details.add(place(animal));
        } else if (animal.hasLocation()) {
            details.add(part("roster.last-seen", Arg.component("place", place(animal))));
        }
        Component separator = part("roster.separator");
        Component row = Component.empty();
        for (Component detail : details) {
            row = row.append(separator).append(detail);
        }
        return Texts.get("roster.row", Arg.text("animal", named ? name : species), Arg.component("details", row));
    }

    private static Component part(String key, Arg... args) {
        return Texts.get(key, args).component();
    }

    private static Component status(HusbandryAnimal animal) {
        boolean hungry = animal.hungrySince() != null;
        boolean dirty = animal.dirtySince() != null;
        if (hungry && dirty) {
            return part("roster.hungry-dirty");
        }
        if (hungry) {
            return part("roster.hungry");
        }
        return part(dirty ? "roster.dirty" : "roster.happy");
    }

    private static Component place(HusbandryAnimal animal) {
        if (!animal.hasLocation()) {
            return part("roster.no-place");
        }
        String copy = animal.world() + " " + animal.x() + ", " + animal.y() + ", " + animal.z();
        Component coordinates = part("roster.coordinates",
                Arg.text("x", animal.x()), Arg.text("y", animal.y()), Arg.text("z", animal.z()))
                .clickEvent(ClickEvent.copyToClipboard(copy))
                .hoverEvent(HoverEvent.showText(part("roster.coordinates-hover")));
        return part("roster.place", Arg.text("world", animal.world()), Arg.component("coordinates", coordinates));
    }

    static String plain(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.replaceAll("(?i)§[0-9a-fk-or]", "").replace('\n', ' ').replace('\r', ' ').trim();
    }
}
