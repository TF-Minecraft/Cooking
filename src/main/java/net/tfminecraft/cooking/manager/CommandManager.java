package net.tfminecraft.cooking.manager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.rpcharacters.objects.RPCharacter;
import net.tfminecraft.cooking.nutrition.NutritionContext;
import net.tfminecraft.cooking.Cooking;
import net.tfminecraft.cooking.baking.BakingTrayRecipe;
import net.tfminecraft.cooking.baking.BakingTrayRegistry;
import net.tfminecraft.cooking.baking.BakingTrayState;
import net.tfminecraft.cooking.cache.FurnitureCache;
import net.tfminecraft.cooking.item.FoodItem;
import net.tfminecraft.cooking.item.tag.TagTrack;
import net.tfminecraft.cooking.husbandry.HusbandryAnimal;
import net.tfminecraft.cooking.husbandry.HusbandryConfig;
import net.tfminecraft.cooking.husbandry.HusbandryEntities;
import net.tfminecraft.cooking.husbandry.HusbandryRepository;
import net.tfminecraft.cooking.husbandry.HusbandrySpawner;
import net.tfminecraft.cooking.husbandry.HusbandrySpecies;
import net.tfminecraft.cooking.heat.HeatSources;
import net.tfminecraft.cooking.loader.FoodLoader;
import net.tfminecraft.cooking.loader.ModelLoader;
import net.tfminecraft.cooking.mixing.MixingBowlDisplay;
import net.tfminecraft.cooking.mixing.MixingBowlSlots;
import net.tfminecraft.cooking.nutrition.NutritionConfig;
import net.tfminecraft.cooking.nutrition.NutritionDisplayService;
import net.tfminecraft.cooking.nutrition.NutritionLog;
import net.tfminecraft.cooking.quality.CompositionContext;
import net.tfminecraft.cooking.quality.CompositionQualityResolver;
import net.tfminecraft.cooking.quality.CompositionResult;
import net.tfminecraft.cooking.quality.OriginQualityResolver;
import net.tfminecraft.cooking.utils.FoodParser;
import net.tfminecraft.cooking.utils.ItemBuilder;
import net.tfminecraft.cooking.utils.NameComposer;

import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.interactiblefurniture.furniture.PlacedFurnitureSlot;
import net.tfminecraft.interactiblefurniture.furniture.PlacedSlot;

public class CommandManager implements CommandExecutor, TabCompleter {

    private static final double MIXING_BOWL_SEARCH_RADIUS = 3.0;
    private static final double HEAT_SEARCH_RADIUS = 4.0;
    private static final List<String> SUBCOMMANDS = List.of(
            "reload", "food", "builditem", "preview", "heat", "nametest", "qualitytest", "husbandry");

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            return handleReload(sender);
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("food")) {
            return handleFood(sender, args);
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("husbandry")) {
            return handleHusbandry(sender, args);
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("builditem")) {
            return handleBuildItem(sender, args);
        }

        if (!(sender instanceof Player)) {
            Texts.send(sender, "command.players-only");
            return true;
        }

        Player player = (Player) sender;

        if (args.length == 0) {
            sendUsage(player);
            return true;
        }

        if (args[0].equalsIgnoreCase("preview")) {
            return handlePreview(player, args);
        }

        if (args[0].equalsIgnoreCase("heat")) {
            return handleHeat(player);
        }

        if (args[0].equalsIgnoreCase("nametest")) {
            return handleNameTest(player, args);
        }

        if (args[0].equalsIgnoreCase("qualitytest")) {
            return handleQualityTest(player, args);
        }

        sendUsage(player);
        return true;
    }

    private boolean handleReload(CommandSender sender) {
        Cooking plugin = Cooking.plugin;
        if (plugin == null) {
            Texts.send(sender, "command.not-ready");
            return true;
        }
        plugin.reloadAll();
        Texts.send(sender, "command.reloaded", Arg.text("models", ModelLoader.get().size()),
                Arg.text("types", FoodLoader.get().size()));
        List<String> problems = Texts.problems();
        if (!problems.isEmpty()) {
            Texts.send(sender, "command.problems", Arg.text("count", problems.size()));
            problems.forEach(problem -> Texts.send(sender, "command.problem", Arg.text("problem", problem)));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("cooking.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String sub : SUBCOMMANDS) {
                if (sub.startsWith(prefix)) {
                    out.add(sub);
                }
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("food")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .collect(Collectors.toList());
        }
        if (sender instanceof Player && args.length >= 2) {
            if (args[0].equalsIgnoreCase("preview")) {
                if (args.length == 2) {
                    return matching(List.of("mixing_bowl"), args[1]);
                }
                if (args.length == 3 && args[1].equalsIgnoreCase("mixing_bowl")) {
                    return matching(List.of("flour", "water", "yeast", "dough", "all", "clear"), args[2]);
                }
            }
            if (args[0].equalsIgnoreCase("qualitytest")) {
                if (args.length == 2) {
                    return matching(List.of("pickup", "compose", "compose2"), args[1]);
                }
                if (args.length >= 4 && (args[1].equalsIgnoreCase("compose")
                        || args[1].equalsIgnoreCase("compose2"))) {
                    String expression = String.join(" ", Arrays.copyOfRange(args, 2, args.length - 1));
                    String[] foods = args[1].equalsIgnoreCase("compose2") ? expression.split("\\|", -1)
                            : new String[] { expression };
                    for (String food : foods) {
                        FoodParser.Result parsed = FoodParser.parse(food.trim());
                        if (parsed == null || parsed.template == null) {
                            return Collections.emptyList();
                        }
                    }
                    return matching(Arrays.stream(CompositionContext.values()).map(CompositionContext::name).toList(),
                            args[args.length - 1]);
                }
            }
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("husbandry")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String sub : List.of("spawn", "save")) {
                if (sub.startsWith(prefix)) {
                    out.add(sub);
                }
            }
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("husbandry")
                && args[1].equalsIgnoreCase("spawn")) {
            String prefix = args[2].toUpperCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (EntityType type : HusbandryConfig.species().keySet()) {
                if (type.name().startsWith(prefix)) {
                    out.add(type.name());
                }
            }
            out.sort(String.CASE_INSENSITIVE_ORDER);
            return out;
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("husbandry")
                && args[1].equalsIgnoreCase("spawn")) {
            return matching(List.of("0", "20", "1000"), args[3]);
        }
        if (args.length == 5 && args[0].equalsIgnoreCase("husbandry")
                && args[1].equalsIgnoreCase("spawn")) {
            return matching(List.of("0", "100", "200"), args[4]);
        }
        return Collections.emptyList();
    }

    private static List<String> matching(List<String> candidates, String token) {
        String prefix = token.toLowerCase(Locale.ROOT);
        return candidates.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    private void sendUsage(Player player) {
        Texts.send(player, "command.help", Arg.text("command", "reload"));
        Texts.send(player, "command.help", Arg.text("command", "food <player> <value>"));
        Texts.send(player, "command.help", Arg.text("command", "builditem [player] <string>"));
        Texts.send(player, "command.help", Arg.text("command", "preview mixing_bowl <flour|water|yeast|dough|all|clear>"));
        Texts.send(player, "command.help", Arg.text("command", "heat"));
        Texts.send(player, "command.help", Arg.text("command", "nametest <foodString> [#colour]"));
        Texts.send(player, "command.help", Arg.text("command", "qualitytest pickup <foodString>"));
        Texts.send(player, "command.help", Arg.text("command", "qualitytest compose <foodString> [context]"));
        Texts.send(player, "command.help", Arg.text("command", "qualitytest compose2 <food|food|...> [context]"));
        Texts.send(player, "command.help", Arg.text("command", "husbandry spawn <type> [genetics] [care]"));
        Texts.send(player, "command.help", Arg.text("command", "husbandry save"));
        Texts.send(player, "command.contexts", Arg.text("contexts", formatCompositionContexts()));
    }

    private boolean handleHusbandry(CommandSender sender, String[] args) {
        if (!sender.hasPermission("cooking.admin")) {
            Texts.send(sender, "command.no-permission");
            return true;
        }
        if (Cooking.plugin != null && !Cooking.plugin.isHusbandryEnabled()) {
            Texts.send(sender, "command.husbandry-disabled");
            return true;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("save")) {
            return handleHusbandrySave(sender);
        }
        if (args.length < 2 || !args[1].equalsIgnoreCase("spawn")) {
            Texts.send(sender, "command.usage", Arg.text("command", "husbandry spawn <type> [genetics] [care]"));
            Texts.send(sender, "command.usage", Arg.text("command", "husbandry save"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            Texts.send(sender, "command.spawn-players-only");
            return true;
        }
        if (args.length < 3) {
            Texts.send(sender, "command.usage", Arg.text("command", "husbandry spawn <type> [genetics] [care]"));
            return true;
        }
        EntityType type;
        try {
            type = EntityType.valueOf(args[2].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            Texts.send(sender, "command.spawn-unknown-type");
            return true;
        }
        HusbandrySpecies species = HusbandryConfig.species(type);
        if (species == null) {
            Texts.send(sender, "command.spawn-wrong-type");
            return true;
        }
        int genetics = HusbandryConfig.initialGeneticMax();
        int care = 0;
        if (args.length >= 4) {
            try {
                genetics = Integer.parseInt(args[3]);
            } catch (NumberFormatException ex) {
                Texts.send(sender, "command.spawn-genetics");
                return true;
            }
        }
        if (args.length >= 5) {
            try {
                care = Integer.parseInt(args[4]);
            } catch (NumberFormatException ex) {
                Texts.send(sender, "command.spawn-care");
                return true;
            }
        }
        LivingEntity spawned = HusbandrySpawner.spawn(player, type, genetics, care);
        if (spawned == null) {
            Texts.send(sender, "command.spawn-failed");
            return true;
        }
        Texts.send(sender, "command.spawned", Arg.text("animal", spawned.getName()),
                Arg.text("genetics", Math.max(0, Math.min(HusbandryConfig.maxGenetics(), genetics))),
                Arg.text("care", Math.max(0, Math.min(HusbandryConfig.careMax(), care))));
        return true;
    }

    private boolean handleHusbandrySave(CommandSender sender) {
        HusbandryRepository repository = Cooking.plugin == null ? null : Cooking.plugin.getHusbandryRepository();
        if (repository == null) {
            Texts.send(sender, "command.husbandry-closed");
            return true;
        }
        List<HusbandryAnimal> loaded = HusbandryEntities.snapshotLoaded();
        if (!loaded.isEmpty()) {
            repository.upsertAnimals(loaded);
        }
        repository.checkpointWal(false);
        Texts.send(sender, "command.husbandry-saved", Arg.text("count", loaded.size()));
        return true;
    }

    private boolean handleFood(CommandSender sender, String[] args) {
        if (args.length != 3) {
            Texts.send(sender, "command.usage", Arg.text("command", "food <player> <value>"));
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            Texts.send(sender, "command.player-offline");
            return true;
        }
        NutritionContext context = NutritionContext.capture(target);
        if (context == null) {
            Texts.send(sender, "command.player-no-character");
            return true;
        }
        RPCharacter character = context.character();
        int value;
        try {
            value = Integer.parseInt(args[2]);
        } catch (NumberFormatException ex) {
            Texts.send(sender, "command.food-not-a-number");
            return true;
        }
        if (value < 0 || value > NutritionConfig.maxFood()) {
            Texts.send(sender, "command.food-out-of-range", Arg.text("max", NutritionConfig.maxFood()));
            return true;
        }
        int before = character.getFoodValue();
        character.setFoodValue(value);
        NutritionLog.append("ADMIN_SET", target, character,
                "sender=" + sender.getName()
                + " foodBefore=" + before
                + " requested=" + value
                + " foodAfter=" + character.getFoodValue()
                + " mappedBefore=" + NutritionDisplayService.toFoodLevel(before)
                + " mappedAfter=" + NutritionDisplayService.toFoodLevel(character.getFoodValue())
                + " hudBefore=" + target.getFoodLevel()
                + " saturation=" + target.getSaturation());
        if (!context.save()) {
            Texts.send(sender, "command.food-not-confirmed", Arg.text("player", target.getName()));
            return true;
        }
        NutritionDisplayService.sync(context, "admin");
        if (!context.isCurrent()) {
            Texts.send(sender, "command.food-not-shown", Arg.text("player", target.getName()));
            return true;
        }
        NutritionLog.append("SAVE", target, character,
                "reason=admin sender=" + sender.getName());
        Texts.send(sender, "command.food-set", Arg.text("player", target.getName()), Arg.text("before", before),
                Arg.text("after", character.getFoodValue()));
        if (!sender.equals(target)) {
            Texts.send(target, "eating.set-by-staff", Arg.text("food", character.getFoodValue()),
                    Arg.text("staff", sender.getName()));
        }
        return true;
    }

    private static String formatCompositionContexts() {
        return Arrays.stream(CompositionContext.values())
                .map(CompositionContext::name)
                .collect(Collectors.joining(", "));
    }

    private boolean handleQualityTest(Player player, String[] args) {
        if (args.length < 3) {
            Texts.send(player, "command.usage", Arg.text("command", "qualitytest <pickup|compose|compose2> ..."));
            Texts.send(player, "command.contexts", Arg.text("contexts", formatCompositionContexts()));
            return true;
        }

        if (args[1].equalsIgnoreCase("compose2")) {
            return handleCompose2(player, args);
        }

        StringBuilder builder = new StringBuilder();
        int end = args.length;
        CompositionContext context = CompositionContext.CUTTING_BOARD;

        if (args[1].equalsIgnoreCase("compose") && args.length >= 4) {
            try {
                context = CompositionContext.valueOf(args[end - 1].toUpperCase(Locale.ROOT));
                end--;
            } catch (IllegalArgumentException ignored) {
            }
        }

        for (int i = 2; i < end; i++) {
            if (i > 2) {
                builder.append(' ');
            }
            builder.append(args[i]);
        }

        FoodParser.Result result = FoodParser.parse(builder.toString());
        if (result == null || result.template == null) {
            Texts.send(player, "command.food-unreadable");
            return true;
        }

        if (args[1].equalsIgnoreCase("pickup")) {
            int quality = OriginQualityResolver.resolve(player, result.template);
            Texts.send(player, "command.quality-pickup", Arg.text("quality", quality));
            return true;
        }

        if (args[1].equalsIgnoreCase("compose")) {
            int quality = CompositionQualityResolver.resolve(player, List.of(result.template), context);
            Texts.send(player, "command.quality-composition", Arg.text("context", context.name()), Arg.text("quality", quality));
            return true;
        }

        Texts.send(player, "command.usage", Arg.text("command", "qualitytest <pickup|compose|compose2> ..."));
        return true;
    }

    private boolean handleCompose2(Player player, String[] args) {
        int end = args.length;
        CompositionContext context = CompositionContext.CUTTING_BOARD;

        if (args.length >= 4) {
            try {
                context = CompositionContext.valueOf(args[end - 1].toUpperCase(Locale.ROOT));
                end--;
            } catch (IllegalArgumentException ignored) {
            }
        }

        StringBuilder joined = new StringBuilder();
        for (int i = 2; i < end; i++) {
            if (i > 2) {
                joined.append(' ');
            }
            joined.append(args[i]);
        }

        String[] parts = joined.toString().split("\\|");
        List<FoodItem> inputs = new ArrayList<>();
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            FoodParser.Result result = FoodParser.parse(trimmed);
            if (result == null || result.template == null) {
                Texts.send(player, "command.food-part-unreadable", Arg.text("food", trimmed));
                return true;
            }
            inputs.add(result.template);
        }

        if (inputs.isEmpty()) {
            Texts.send(player, "command.usage", Arg.text("command", "qualitytest compose2 <food|food|...> [context]"));
            return true;
        }

        CompositionResult composed = CompositionQualityResolver.compose(player, inputs, context);
        Texts.send(player, "command.debug-title", Arg.text("title", "Composition (" + context.name() + ")"));
        Texts.send(player, "command.debug-value", Arg.text("name", "Baseline → Final"),
                Arg.text("value", composed.getBaselineQuality() + " → " + composed.getFinalQuality()));
        Texts.send(player, "command.debug-value", Arg.text("name", "Mains (" + composed.getMains().size() + ")"),
                Arg.text("value", formatFoodList(composed.getMains())));
        Texts.send(player, "command.debug-value", Arg.text("name", "Extras (" + composed.getExtras().size() + ")"),
                Arg.text("value", formatFoodList(composed.getExtras())));
        Texts.send(player, "command.debug-value", Arg.text("name", "Neutral (" + composed.getNeutral().size() + ")"),
                Arg.text("value", formatFoodList(composed.getNeutral())));
        Texts.send(player, "command.debug-value", Arg.text("name", "Lineage mains"), Arg.text("value", formatOrigins(composed.getLineage().mains())));
        Texts.send(player, "command.debug-value", Arg.text("name", "Lineage extras"), Arg.text("value", formatOrigins(composed.getLineage().extras())));
        if (!composed.getFreshnessTracks().isEmpty()) {
            StringBuilder freshness = new StringBuilder();
            for (Map.Entry<String, Integer> entry : composed.getFreshnessTracks().entrySet()) {
                if (freshness.length() > 0) {
                    freshness.append(", ");
                }
                freshness.append(entry.getKey()).append('=').append(entry.getValue());
            }
            Texts.send(player, "command.debug-value", Arg.text("name", "Freshness tracks"), Arg.text("value", freshness));
        }
        return true;
    }

    private static String formatFoodList(List<FoodItem> items) {
        if (items.isEmpty()) {
            return "-";
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                builder.append(", ");
            }
            FoodItem item = items.get(i);
            builder.append(item.getId())
                    .append("(q=")
                    .append(item.getQualityMin())
                    .append(", cat=")
                    .append(item.getCategory())
                    .append(')');
        }
        return builder.toString();
    }

    private static String formatOrigins(List<String> origins) {
        if (origins == null || origins.isEmpty()) {
            return "-";
        }
        return String.join(", ", origins);
    }

    private boolean handleNameTest(Player player, String[] args) {
        if (args.length < 2) {
            Texts.send(player, "command.usage", Arg.text("command", "nametest <foodString> [#colour]"));
            return true;
        }

        String colour = null;
        int end = args.length;
        if (args[end - 1].startsWith("#")) {
            colour = args[end - 1];
            end--;
        }

        StringBuilder builder = new StringBuilder();
        for (int i = 1; i < end; i++) {
            if (i > 1) {
                builder.append(' ');
            }
            builder.append(args[i]);
        }

        FoodParser.Result result = FoodParser.parse(builder.toString());
        if (result == null || result.template == null) {
            Texts.send(player, "command.food-unreadable");
            return true;
        }

        Map<String, String> extras = new HashMap<>();
        if (colour != null) {
            extras.put("colour", colour);
        }

        String composed = NameComposer.compose(result.template, extras);
        Texts.send(player, "command.name-composed", Arg.trusted("name", composed));
        return true;
    }

    /** /cooking builditem [player] <itemString>: the console names who gets it, a player gets it unless they name someone. */
    private boolean handleBuildItem(CommandSender sender, String[] args) {
        Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[1]) : null;
        int from = target != null ? 2 : 1;
        if (target == null && sender instanceof Player self) {
            target = self;
        }
        if (target == null || args.length <= from) {
            if (sender instanceof Player) {
                Texts.send(sender, "command.usage", Arg.text("command", "builditem [player] <itemString>"));
            } else {
                Texts.send(sender, "command.usage-builditem-console");
            }
            return true;
        }

        StringBuilder builder = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (i > from) builder.append(" ");
            builder.append(args[i]);
        }
        String itemString = builder.toString();
        ItemBuilder.buildFromString(target, itemString, null);

        Texts.send(sender, target == sender ? "command.item-built" : "command.item-built-for",
                Arg.text("player", target.getName()));
        return true;
    }

    private boolean handlePreview(Player player, String[] args) {
        if (args.length < 2) {
            Texts.send(player, "command.usage", Arg.text("command", "preview <target> ..."));
            Texts.send(player, "command.preview-targets");
            return true;
        }

        if (args[1].equalsIgnoreCase("mixing_bowl")) {
            return handleMixingBowlPreview(player, args);
        }

        Texts.send(player, "command.preview-unknown-target");
        return true;
    }

    private boolean handleMixingBowlPreview(Player player, String[] args) {
        if (args.length < 3) {
            Texts.send(player, "command.usage", Arg.text("command", "preview mixing_bowl <flour|water|yeast|dough|all|clear>"));
            return true;
        }

        Furniture furniture = findNearestMixingBowl(player);
        if (furniture == null) {
            Texts.send(player, "command.preview-no-bowl", Arg.text("radius", MIXING_BOWL_SEARCH_RADIUS));
            return true;
        }

        String action = args[2].toLowerCase();
        if (action.equals("clear")) {
            clearMixingPreview(furniture);
            Texts.send(player, "command.preview-cleared");
            return true;
        }

        if (action.equals("all")) {
            previewSlot(furniture, MixingBowlSlots.FLOUR);
            previewSlot(furniture, MixingBowlSlots.WATER);
            previewSlot(furniture, MixingBowlSlots.YEAST);
            Texts.send(player, "command.preview-all");
            return true;
        }

        if (!isPreviewSlot(action)) {
            Texts.send(player, "command.preview-unknown-slot");
            return true;
        }

        if (!previewSlot(furniture, action)) {
            Texts.send(player, "command.preview-no-model", Arg.text("slot", action));
            return true;
        }

        Texts.send(player, "command.preview-slot", Arg.text("slot", action));
        return true;
    }

    private boolean isPreviewSlot(String action) {
        return action.equals(MixingBowlSlots.FLOUR)
                || action.equals(MixingBowlSlots.WATER)
                || action.equals(MixingBowlSlots.YEAST)
                || action.equals(MixingBowlSlots.DOUGH);
    }

    private Furniture findNearestMixingBowl(Player player) {
        Furniture nearest = null;
        double nearestDistance = MIXING_BOWL_SEARCH_RADIUS;

        for (Map.Entry<UUID, Furniture> entry : InteractibleFurniture.getInstance()
                .getFurnitureManager()
                .getPlacedFurniture()
                .entrySet()) {
            Furniture furniture = entry.getValue();
            if (furniture.isCarried() || !FurnitureCache.isMixingBowl(furniture)) {
                continue;
            }

            if (furniture.getType() == null) {
                continue;
            }

            if (!player.getWorld().equals(furniture.getLoc().getWorld())) continue;
            double distance = furniture.getLoc().distance(player.getLocation());
            if (distance <= nearestDistance) {
                nearestDistance = distance;
                nearest = furniture;
            }
        }

        return nearest;
    }

    private void clearMixingPreview(Furniture furniture) {
        MixingBowlDisplay.clearLayer(furniture, MixingBowlSlots.FLOUR);
        MixingBowlDisplay.clearLayer(furniture, MixingBowlSlots.WATER);
        MixingBowlDisplay.clearLayer(furniture, MixingBowlSlots.YEAST);
        MixingBowlDisplay.clearLayer(furniture, MixingBowlSlots.DOUGH);
    }

    private boolean previewSlot(Furniture furniture, String slotKey) {
        return MixingBowlDisplay.showLayer(furniture, slotKey);
    }

    private boolean handleHeat(Player player) {
        Furniture furniture = findNearestFurniture(player, HEAT_SEARCH_RADIUS);
        if (furniture == null) {
            Texts.send(player, "command.no-furniture", Arg.text("radius", HEAT_SEARCH_RADIUS));
            return true;
        }

        Texts.send(player, "command.debug-title", Arg.text("title", "Heat debug"));
        Texts.send(player, "command.debug-value", Arg.text("name", "Furniture"), Arg.text("value", furniture.getId()));
        Texts.send(player, "command.debug-value", Arg.text("name", "UUID"), Arg.text("value", furniture.getEntityId()));
        Texts.send(player, "command.debug-value", Arg.text("name", "isSource"), Arg.text("value", HeatSources.isSource(furniture)));
        Texts.send(player, "command.debug-value", Arg.text("name", "isConsumer"), Arg.text("value", HeatSources.isConsumer(furniture)));

        if (HeatSources.isSource(furniture)) {
            Texts.send(player, "command.debug-value", Arg.text("name", "hasHeat"), Arg.text("value", HeatSources.hasHeat(furniture)));
        }

        if (HeatSources.isConsumer(furniture)) {
            var source = HeatSources.findSource(furniture);
            Texts.send(player, "command.debug-value", Arg.text("name", "findSource"), Arg.text("value",
                    source.isPresent() ? source.get().getId() + " (" + source.get().getEntityId() + ")" : "none"));
            Texts.send(player, "command.debug-value", Arg.text("name", "consumerHasHeat"), Arg.text("value", HeatSources.consumerHasHeat(furniture)));
            appendBakeDebug(player, furniture);
        }

        return true;
    }

    private void appendBakeDebug(Player player, Furniture consumer) {
        for (PlacedFurnitureSlot slot : consumer.getActiveFurnitureSlots().values()) {
            Furniture tray = slot.getNested();
            if (tray == null || !BakingTrayRegistry.isTray(tray)) {
                continue;
            }

            BakingTrayRecipe recipe = BakingTrayRegistry.getByFurniture(tray);
            Texts.send(player, "command.debug-title", Arg.text("title", "Bake debug"));
            Texts.send(player, "command.debug-value", Arg.text("name", "nestedTray"), Arg.text("value", tray.getId()));
            Texts.send(player, "command.debug-value", Arg.text("name", "recipe"),
                    Arg.text("value", recipe != null ? recipe.getId() : "none"));
            if (recipe != null) {
                Texts.send(player, "command.debug-value", Arg.text("name", "cook-seconds"), Arg.text("value", recipe.getBake().getCookSeconds()));
                Texts.send(player, "command.debug-value", Arg.text("name", "burn-seconds"), Arg.text("value", recipe.getBake().getBurnSeconds()));
                for (String slotId : recipe.getAllSlotIds()) {
                    if (!tray.hasActiveSlot(slotId)) {
                        continue;
                    }
                    PlacedSlot placedSlot = tray.getActiveSlot(slotId).orElse(null);
                    if (placedSlot == null) {
                        continue;
                    }
                    var item = placedSlot.getCurrentItem();
                    if (item == null || item.getType().isAir()) {
                        continue;
                    }
                    FoodItem foodItem = FoodItem.fromItem(item);
                    if (foodItem == null) {
                        continue;
                    }
                    TagTrack cooked = foodItem.getTagTrack("cooked");
                    int cookedValue = cooked != null ? cooked.getValue() : -1;
                    Texts.send(player, "command.debug-value", Arg.text("name", slotId), Arg.text("value",
                            "elapsed=" + BakingTrayState.getSlotElapsed(tray, slotId) + " cooked=" + cookedValue));
                }
            }
            return;
        }
    }

    private Furniture findNearestFurniture(Player player, double radius) {
        Furniture nearest = null;
        double nearestDistance = radius;

        for (Map.Entry<UUID, Furniture> entry : InteractibleFurniture.getInstance()
                .getFurnitureManager()
                .getPlacedFurniture()
                .entrySet()) {
            Furniture furniture = entry.getValue();
            if (furniture.isCarried() || furniture.isAttached()) {
                continue;
            }

            if (!player.getWorld().equals(furniture.getLoc().getWorld())) continue;
            double distance = furniture.getLoc().distance(player.getLocation());
            if (distance <= nearestDistance) {
                nearestDistance = distance;
                nearest = furniture;
            }
        }

        return nearest;
    }
}
