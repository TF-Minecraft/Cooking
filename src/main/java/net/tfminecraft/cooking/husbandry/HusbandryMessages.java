package net.tfminecraft.cooking.husbandry;

import net.tfminecraft.cooking.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;


/** The {@code animals} texts that need the guild records. */
final class HusbandryMessages {
    private HusbandryMessages() {}

    static Message asset(HusbandryProperty.Asset asset, HusbandryGuilds directory) {
        var g = directory == null ? null : directory.guilds.get(asset.guild());
        return Texts.get("animals.asset", Arg.text("guild", g == null ? asset.guild() : g.name()),
                Arg.text("character", HusbandryIdentity.name(asset.claimant())));
    }

    static void usage(org.bukkit.entity.Player player, HusbandryRepository repo) {
        Texts.send(player, "animals.personal", Arg.text("count", repo.countForPlayer(player.getUniqueId())),
                Arg.text("max", HusbandryConfig.maxAnimals()));
        guildUsage(player, repo);
    }

    static void guildUsage(org.bukkit.entity.Player player, HusbandryRepository repo) {
        var directory = HusbandryGuilds.get(false);
        var ref = HusbandryIdentity.session(player).map(s -> s.ref()).orElse(null);
        if (ref == null) return;
        if (directory == null || !directory.available(ref)) { Texts.send(player, "animals.unavailable"); return; }
        var g = directory.of(ref);
        if (g != null) Texts.send(player, "animals.capacity", Arg.text("guild", g.name()),
                Arg.text("count", repo.property.usage(directory, g.id())), Arg.text("max", g.cap()));
    }
}
