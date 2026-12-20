package net.tfminecraft.cooking.husbandry;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.tfminecraft.cooking.Cooking;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.*;
import java.nio.charset.StandardCharsets;

final class HusbandryMessages {
    private HusbandryMessages() {}
    private static YamlConfiguration messages;

    static String text(String key, Object... args) {
        if (messages == null) {
            var plugin = Cooking.plugin;
            try (var reader = new InputStreamReader(HusbandryMessages.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8)) {
                messages = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "messages.yml"));
                messages.setDefaults(YamlConfiguration.loadConfiguration(reader));
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
        }
        return messages.getString("animals." + key).formatted(args);
    }

    static void send(CommandSender sender, String key, Object... args) {
        int colour = switch (key) {
            case "changed", "confirm", "overflow", "offer", "shared" -> 0xD6CF69;
            case "done" -> 0x87D65C;
            case "denied", "unavailable", "full", "relink" -> 0xE8706A;
            default -> 0xAAAAAA;
        };
        sender.sendMessage(Component.text(text(key, args), TextColor.color(colour)));
    }

    static String asset(HusbandryProperty.Asset asset, HusbandryGuilds directory) {
        var g = directory == null ? null : directory.guilds.get(asset.guild());
        return text("asset", g == null ? asset.guild() : g.name(), HusbandryIdentity.name(asset.claimant()));
    }

    static void usage(org.bukkit.entity.Player player, HusbandryRepository repo) {
        send(player, "personal", repo.countForPlayer(player.getUniqueId()), HusbandryConfig.maxAnimals());
        guildUsage(player, repo);
    }

    static void guildUsage(org.bukkit.entity.Player player, HusbandryRepository repo) {
        var directory = HusbandryGuilds.get(false);
        var ref = HusbandryIdentity.session(player).map(s -> s.ref()).orElse(null);
        if (ref == null) return;
        if (directory == null || !directory.available(ref)) { send(player, "unavailable"); return; }
        var g = directory.of(ref);
        if (g != null) send(player, "capacity", g.name(), repo.property.usage(directory, g.id()), g.cap());
    }
}
