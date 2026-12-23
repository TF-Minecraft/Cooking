package net.tfminecraft.cooking.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * What players and the console were told in this test, as plain text. Runs for every test, and fails one that left a
 * placeholder empty.
 */
public final class Said implements BeforeEachCallback, AfterEachCallback {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-z_]+}");
    private static final Map<CommandSender, Integer> read = new IdentityHashMap<>();
    private static SentMessages sent;

    @Override
    public void beforeEach(ExtensionContext context) {
        read.clear();
        sent = SentMessages.record();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        List<SentMessages.Sent> all = sent.all();
        sent.close();
        for (SentMessages.Sent one : all) {
            assertFalse(PLACEHOLDER.matcher(one.message().plain()).find(), one.toString());
        }
    }

    /** Everything this player was told, oldest first. */
    public static List<String> all(CommandSender to) {
        return sent.all().stream().filter(one -> one.to() == to).map(one -> one.message().plain()).toList();
    }

    /** Fails unless this player was told exactly this text this often. */
    public static void times(int times, CommandSender to, String text) {
        assertEquals(times, all(to).stream().filter(text::equals).count(), () -> '"' + text + "\" in " + all(to));
    }

    /** Exactly this text, with this type. */
    public static void as(MessageType type, CommandSender to, String text) {
        sent.assertSent(to, type, text);
    }

    /** The oldest text this player was told and no earlier call returned, or null. */
    public static String next(CommandSender to) {
        List<String> all = all(to);
        int index = read.getOrDefault(to, 0);
        if (index >= all.size()) {
            return null;
        }
        read.put(to, index + 1);
        return all.get(index);
    }

    public static void clear() {
        sent.clear();
        read.clear();
    }
}
