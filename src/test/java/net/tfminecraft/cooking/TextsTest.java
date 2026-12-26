package net.tfminecraft.cooking;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.tfminecraft.cooking.testsupport.Said;
import net.tfminecraft.tlibs.feedback.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TextsTest {
    private static final Pattern KEY = Pattern.compile("\"([a-z-]+\\.(?!admin\"|yml\"|db\")[a-zA-Z-]+)\"");
    private static final Set<String> SETTINGS = Set.of("text", "subtitle", "type", "theme", "prefix", "channel", "sound");
    /** The roster texts that are a chat line. The others are parts of one, and those of inspect are the animal menu. */
    private static final Set<String> SENT_ROSTER = Set.of("roster.own-title", "roster.title", "roster.none",
            "roster.how-to-claim", "roster.none-other", "roster.row", "roster.gone");
    private static final YamlConfiguration SHIPPED = YamlConfiguration.loadConfiguration(new InputStreamReader(
            TextsTest.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));

    @TempDir Path folder;
    private final Player player = mock(Player.class);

    @AfterEach
    void cleanup() throws IOException {
        load("");
    }

    private void load(String live) throws IOException {
        Files.writeString(folder.resolve("messages.yml"), live);
        loadFolder();
    }

    private void loadFolder() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("Cooking");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.getResource(anyString())).thenAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0)));
        Texts.load(plugin);
    }

    private static Set<String> keys() {
        Set<String> keys = new TreeSet<>();
        for (String group : SHIPPED.getKeys(false)) {
            for (String key : SHIPPED.getConfigurationSection(group).getKeys(false)) keys.add(group + "." + key);
        }
        return keys;
    }

    private static String all(String value) {
        YamlConfiguration yaml = new YamlConfiguration();
        for (String key : keys()) yaml.set(key, value);
        return yaml.saveToString();
    }

    @Test
    void everyKeyInCodeExistsAndEveryKeyInTheFileIsUsed() throws IOException {
        Set<String> used = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String code = Files.readString(file);
                if (!code.contains("Texts")) continue; // The others read config paths, which look the same.
                // VAR_ constants name saved data, not texts.
                for (String line : code.lines().filter(each -> !each.contains("String VAR_")).toList()) {
                    Matcher key = KEY.matcher(line);
                    while (key.find()) used.add(key.group(1));
                }
            }
        }
        assertEquals(keys(), used);
    }

    @Test
    void sentTextsHaveATypeAndNoTextIsNamedLikeASetting() {
        for (String key : keys()) {
            boolean part = key.startsWith("inspect.") || key.startsWith("roster.") && !SENT_ROSTER.contains(key);
            assertEquals(!part, SHIPPED.isSet(key + ".type"), key);
        }
        for (String key : SHIPPED.getKeys(true)) {
            ConfigurationSection section = SHIPPED.getConfigurationSection(key);
            if (section != null && !section.isSet("text")) {
                assertTrue(Collections.disjoint(SETTINGS, section.getKeys(false)), key);
            }
        }
    }

    @Test
    void channelsFollowTheTypeAndNoTextGainsASoundOrNamesThePlugin() {
        for (String key : keys()) {
            Message message = Texts.get(key);
            boolean bar = message.type() == MessageType.DENIED || message.type() == MessageType.PROGRESS;
            assertEquals(Set.of(bar ? Channel.ACTION_BAR : Channel.CHAT), message.channels(), key);
            if (message.type() == MessageType.ERROR) assertEquals("none", SHIPPED.getString(key + ".sound"), key);
            if (message.type() != MessageType.STAFF) assertFalse(message.plain().contains("Cooking"), key);
        }
        for (String key : Texts.ALWAYS) assertEquals(Set.of(Channel.CHAT), Texts.get(key).channels(), key);
    }

    @Test
    void refusalsAboveTheHotbarColourOnlyTheirKeyWords() {
        for (String key : keys()) {
            if (Texts.get(key).type() != MessageType.DENIED) continue;
            String text = SHIPPED.getString(key + ".text");
            assertTrue(text.startsWith("<text>") && text.contains("<denied>") && !text.endsWith("."), key);
        }
    }

    @Test
    void aFirstStartWritesTheFilesAndShowsTheShippedTexts() {
        loadFolder();
        assertTrue(Files.exists(folder.resolve("messages.yml")));
        assertTrue(Files.exists(folder.resolve("messages-default.yml")));
        assertEquals(List.of(), Texts.problems());
        assertEquals("Neutered.", Texts.get("animals.neutered").plain());
    }

    @Test
    void anOldCopyKeepsWorkingAndItsPositionalTextsAreReplaced() throws IOException {
        load("""
                animals:
                  overflow: 'Your personal places are full. Click again within 15 seconds to claim this animal for your guild. It will stay with the guild if you leave.'
                  full: 'No room left.'
                  personal: 'Personal animals across your account: %s/%s'
                  capacity: '%s animals including personal animals: %s/%s'
                  asset: 'Guild property of %s, originally claimed by %s'
                  confirm: 'Confirm %s of %s to %s within 15 seconds with /animals confirm %s.'
                  offer: '%s offers you %s. Use /animals accept %s within 15 seconds to take personal ownership.'
                  done: 'Animal ownership updated for %s.'
                  row: '%s | %s | %s'
                  origin: 'Guild %s | original character %s | account %s | %s | next action %s'
                  stats: 'Owned %s, untamed %s, largest loaded chunk %s, denied claims %s, last batch %s microseconds, peak %s microseconds.'
                  slot: 'Co-owner %s | Use character UUID %s to revoke this share.'
                """);
        assertEquals(Texts.ONCE_POSITIONAL.size(), Texts.problems().size(), Texts.problems()::toString);
        assertEquals("No room left.", Texts.get("animals.full").plain());
        assertEquals("Personal animals across your account: 3/15",
                Texts.get("animals.personal", Arg.text("count", 3), Arg.text("max", 15)).plain());
        assertEquals("Animal ownership updated for %s.", Texts.get("animals.done", Arg.text("animal", "%s")).plain());
        for (String key : Texts.ONCE_POSITIONAL) assertFalse(Texts.get(key).plain().contains("%s"), key);
    }

    @Test
    void blankTextsAreNotShownUnlessSomethingDependsOnThem() throws IOException {
        for (String blank : List.of("", " ")) {
            load(all(blank));
            Said.clear();
            for (String key : keys()) {
                Texts.send(player, key, Arg.text("action", "x"), Arg.text("animal", "x"), Arg.text("target", "x"),
                        Arg.text("code", "x"), Arg.text("player", "x"));
                if (!Texts.ALWAYS.contains(key)) assertEquals(List.of(), Texts.lore(key), key);
            }
            assertEquals(Texts.ALWAYS.size(), Said.all(player).size(), () -> Said.all(player).toString());
        }
    }

    @Test
    void aBrokenFileKeepsTheTextsItHadAndIsReported() throws IOException {
        load("animals: {neutered: Snip}");
        assertEquals(List.of(), Texts.problems());
        Files.writeString(folder.resolve("messages.yml"), "animals: [\n");
        Texts.reload();
        assertFalse(Texts.problems().isEmpty());
        assertEquals("Snip", Texts.get("animals.neutered").plain());
    }

    @Test
    void aMessageThatFailsDoesNotStopTheAction() {
        Message broken = mock(Message.class);
        when(broken.plain()).thenReturn("text");
        doThrow(new IllegalStateException("no delivery")).when(broken).send(player);
        assertDoesNotThrow(() -> Texts.send(player, broken));
    }

    @Test
    void namesPlayersChoseStayPlainText() {
        String text = Texts.get("animals.tamed", Arg.text("animal", "<red>§cBess<click:run_command:x>")).plain();
        assertEquals("Claimed <red>Bess<click:run_command:x>.", text);
    }

    @Test
    void dietNamesKeepTheColourFromTheConfig() {
        Message diet = Texts.get("eating.diet", Arg.trusted("diet", "#ff5555Terrible"));
        assertEquals("Your diet is now Terrible", diet.plain());
        assertTrue(diet.legacy().endsWith("§x§f§f§5§5§5§5Terrible") || diet.legacy().endsWith("§cTerrible"), diet::legacy);
    }

    @Test
    void theAnimalMenuTitleUsesTheDarkPalette() {
        String title = LegacyComponentSerializer.builder().hexColors().useUnusualXRepeatedCharacterHexFormat().build()
                .serialize(Texts.get("inspect.title", Arg.text("animal", "Bess")).onLightBackground().component());
        assertEquals("§x§6§b§4§a§1§2Bess", title);
    }

    @Test
    void commandHelpShowsItsArguments() {
        for (String key : List.of("animals.help", "animals.recovery", "command.usage-builditem-console")) {
            assertTrue(Texts.get(key).plain().matches(".*<(player|animal UUID|itemString)>.*"), key);
        }
        String slots = "preview mixing_bowl <flour|water|yeast|dough|all|clear>";
        assertEquals("/cooking " + slots, Texts.get("command.help", Arg.text("command", slots)).plain());
    }
}
