package xyz.kweknation.mace;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;

/**
 * MiniMessage helper with the KwekNation theme:
 * &lt;primary&gt; &lt;secondary&gt; &lt;cmd&gt; &lt;text&gt; &lt;muted&gt; &lt;success&gt; &lt;error&gt; &lt;warn&gt;
 * (colours come from "theme:" in config.yml) and &lt;sc:"text"&gt; for small caps.
 */
public final class Messages {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final String[] KEYS = {
            "primary", "secondary", "cmd", "text", "muted", "success", "error", "warn"
    };
    private static final String[] DEFAULTS = {
            "#FF9F1A", "#FFFF55", "#FFFF55", "#FFFFFF", "#AAAAAA", "#55FF55", "#FF5555", "#FF6A2B"
    };

    private final MaceLimiterPlugin plugin;
    private TagResolver resolver;

    public Messages(MaceLimiterPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        TagResolver.Builder builder = TagResolver.builder();
        for (int i = 0; i < KEYS.length; i++) {
            String hex = plugin.getConfig().getString("theme." + KEYS[i], DEFAULTS[i]);
            TextColor color = TextColor.fromHexString(hex);
            if (color == null) color = TextColor.fromHexString(DEFAULTS[i]);
            builder.resolver(TagResolver.resolver(KEYS[i], Tag.styling(color)));
        }
        builder.resolver(TagResolver.resolver("sc", (args, ctx) -> {
            String text = args.popOr("The <sc> tag needs text, e.g. <sc:\"mace\">").value();
            return Tag.selfClosingInserting(Component.text(SmallCaps.of(text)));
        }));
        this.resolver = builder.build();
    }

    /** Reads a message; if the server's config.yml lacks it, the default inside the jar is used. */
    public String raw(String key) {
        String value = plugin.getConfig().getString("messages." + key);
        return value == null ? key : value;
    }

    public String rawOr(String key, String fallbackKey) {
        String path = "messages." + key;
        if (plugin.getConfig().isString(path)) return plugin.getConfig().getString(path, key);
        return raw(fallbackKey);
    }

    public Component parse(String text, String... pairs) {
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            text = text.replace("{" + pairs[i] + "}", pairs[i + 1]);
        }
        return MM.deserialize(text, resolver);
    }

    public Component msg(String key, String... pairs) {
        return parse(raw("prefix") + raw(key), pairs);
    }

    public Component plain(String key, String... pairs) {
        return parse(raw(key), pairs);
    }

    public List<Component> list(String key, String... pairs) {
        List<Component> out = new ArrayList<>();
        for (String line : plugin.getConfig().getStringList("messages." + key)) {
            out.add(parse(line, pairs));
        }
        return out;
    }

    public void send(CommandSender to, String key, String... pairs) {
        to.sendMessage(msg(key, pairs));
    }

    public void sendList(CommandSender to, String key, String... pairs) {
        for (Component c : list(key, pairs)) to.sendMessage(c);
    }
}
