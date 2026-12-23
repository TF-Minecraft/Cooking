package net.tfminecraft.cooking;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Logger;

import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;

/**
 * Every text Cooking shows, from {@code messages.yml}. The file gives each sent text its type, and with it the
 * colour and the place on screen. Until {@link #load} the copy in the jar is used.
 */
public final class Texts {

    private static final PluginMessages BUNDLED = PluginMessages.bundled(Cooking.class);

    /** A second click or a command acts on these, or contents stay behind: blanking them must not hide that. */
    static final Set<String> ALWAYS = Set.of("animals.overflow", "animals.changed", "animals.confirm",
            "animals.offer", "mill.contents-kept");

    /** Texts that were filled in by position up to 0.7.11, so an old file still has {@code %s} in them. */
    static final List<String> ONCE_POSITIONAL = List.of("animals.personal", "animals.capacity", "animals.asset",
            "animals.confirm", "animals.offer", "animals.done", "animals.row", "animals.origin", "animals.stats",
            "animals.slot");

    private static PluginMessages messages = BUNDLED;

    private Texts() {}

    public static void load(Plugin plugin) {
        messages = PluginMessages.load(plugin);
        positionalProblems().forEach(plugin.getLogger()::warning);
    }

    /** Reads the server's file again. A file that cannot be read keeps the texts it had. */
    public static void reload() {
        messages.reload();
    }

    /** Everything wrong with the server's file, for staff. */
    public static List<String> problems() {
        List<String> problems = new ArrayList<>(messages.problems());
        problems.addAll(positionalProblems());
        return problems;
    }

    private static List<String> positionalProblems() {
        return ONCE_POSITIONAL.stream().filter(Texts::isPositional)
                .map(key -> key + ": %s is no longer filled in, copy the {names} from messages-default.yml")
                .toList();
    }

    private static boolean isPositional(String key) {
        return messages.get(key, MessageType.INFO).plain().contains("%s");
    }

    public static Message get(String key, Arg... args) {
        Message message = messages.get(key, MessageType.INFO, args);
        boolean unusable = ALWAYS.contains(key) && message.plain().isBlank()
                || ONCE_POSITIONAL.contains(key) && isPositional(key);
        return unusable ? BUNDLED.get(key, MessageType.INFO, args) : message;
    }

    /**
     * Sends a text, unless it is empty or only spaces. Never throws: food and animals change hands around these
     * calls, and a message that fails must not leave that half done.
     */
    public static void send(CommandSender to, String key, Arg... args) {
        deliver(to, () -> get(key, args));
    }

    /** The same for a message that was put together elsewhere. */
    public static void send(CommandSender to, Message message) {
        deliver(to, () -> message);
    }

    private static void deliver(CommandSender to, Supplier<Message> text) {
        try {
            Message message = text.get();
            if (!message.plain().isBlank()) message.send(to);
        } catch (RuntimeException failed) {
            Logger.getLogger("Cooking").warning("Could not show a message: " + failed);
        }
    }

    /** The text as lore: no line at all when it is blank. */
    public static List<Component> lore(String key, Arg... args) {
        Message message = get(key, args);
        return message.plain().isBlank() ? List.of() : message.itemLines();
    }
}
