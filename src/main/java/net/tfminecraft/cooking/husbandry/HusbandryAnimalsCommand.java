package net.tfminecraft.cooking.husbandry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.cooking.Cooking;

public final class HusbandryAnimalsCommand implements CommandExecutor, TabCompleter, Listener {

    private final Map<UUID, String> knownNames = new HashMap<>();

    public HusbandryAnimalsCommand() {
        // Populate outside completion; getOfflinePlayers may read player data.
        for (OfflinePlayer player : Bukkit.getOfflinePlayers()) {
            String name = player.getName();
            if (name != null) {
                knownNames.put(player.getUniqueId(), name);
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        knownNames.put(player.getUniqueId(), player.getName());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        HusbandryRepository repository = Cooking.plugin == null ? null : Cooking.plugin.getHusbandryRepository();
        if (repository == null) {
            Texts.send(sender, "animals.records-unavailable");
            return true;
        }
        if (args.length > 0 && sender instanceof Player p && HusbandryActions.command(p, args, repository)) return true;
        if (args.length > 0 && !sender.hasPermission("cooking.admin")) {
            Texts.send(sender, "animals.only-own-list");
            return true;
        }
        boolean self = args.length == 0;
        UUID targetId;
        net.tfminecraft.tlibs.character.CharacterRef targetCharacter = null;
        String ownerName;
        if (self) {
            if (!(sender instanceof Player player)) {
                Texts.send(sender, "animals.usage", Arg.text("label", label));
                return true;
            }
            targetId = player.getUniqueId();
            targetCharacter = HusbandryIdentity.session(player).map(session -> session.ref()).orElse(null);
            if (targetCharacter == null) {
                Texts.send(sender, "animals.choose-character-to-list");
                return true;
            }
            ownerName = HusbandryIdentity.name(targetCharacter);
        } else {
            OfflinePlayer offline = Bukkit.getOfflinePlayerIfCached(args[0]);
            if (offline == null) {
                Texts.send(sender, "animals.unknown-player");
                return true;
            }
            targetId = offline.getUniqueId();
            ownerName = offline.getName() == null ? args[0] : offline.getName();
        }
        List<HusbandryOwned> rows = new ArrayList<>();
        int gone = 0;
        for (HusbandryOwned owned : self ? repository.listForCharacter(targetCharacter) : repository.listForPlayer(targetId)) {
            if (self && HusbandryLedAway.isLedAway(owned.animal().uuid())) {
                gone++;
                continue;
            }
            HusbandryAnimal animal = HusbandryEntities.getLoaded(owned.animal().uuid()).orElse(owned.animal());
            Entity live = Bukkit.getEntity(animal.uuid());
            if (live != null) {
                HusbandryLocation.remember(animal, live);
            }
            rows.add(new HusbandryOwned(animal, owned.role()));
        }
        List<Message> lines = HusbandryRoster.render(ownerName, self, rows, HusbandryConfig.maxAnimals(),
                System.currentTimeMillis(), HusbandryLocator::isMissing, gone);
        if (self) {
            lines.add(1, Texts.get("animals.personal", Arg.text("count", repository.countForPlayer(targetId)),
                    Arg.text("max", HusbandryConfig.maxAnimals())));
        }
        for (Message line : lines) {
            Texts.send(sender, line);
        }
        if (self && sender instanceof Player p) {
            HusbandryMessages.guildUsage(p, repository);
            Texts.send(p, "animals.help");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("cooking.admin") || args.length != 1) {
            return Collections.emptyList();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : knownNames.values()) {
            if (name.toLowerCase(Locale.ROOT).startsWith(prefix) && Bukkit.getOfflinePlayerIfCached(name) != null) {
                names.add(name);
            }
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                names.add(player.getName());
            }
        }
        return new ArrayList<>(names);
    }
}
