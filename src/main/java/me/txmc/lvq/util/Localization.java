package me.txmc.lvq.util;

import com.velocitypowered.api.proxy.Player;
import org.slf4j.Logger;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Player-facing queue messages in the same 13 languages as 8b8tCore. Each player sees the file
 * matching their Minecraft client language, falling back to English. The bundled files are copied
 * to {@code plugins/leeesvelocityqueue/Localization/} on first start so they can be edited there;
 * a key missing from an edited file falls back to the bundled text, and setting a message to ""
 * hides it.
 */
public final class Localization {
    public static final List<String> LANGUAGES = List.of(
            "ar", "bg", "bn", "cs", "de", "en", "es", "fa", "fil", "fr", "he", "hi", "hu", "id", "it", "ja",
            "ko", "lt", "ms", "nl", "pl", "pt", "ro", "ru", "th", "tr", "uk", "ur", "vi", "zh", "zh_tw");
    private static final String DEFAULT = "en";

    private static volatile Map<String, ConfigurationNode> bundled;
    private static volatile Map<String, ConfigurationNode> files = Map.of();

    private Localization() {}

    /** Copies any missing language files into the data directory and (re)loads them. */
    public static void load(Path dataDirectory, Logger logger) {
        Map<String, ConfigurationNode> loaded = new HashMap<>();
        Path dir = dataDirectory.resolve("Localization");
        try {
            Files.createDirectories(dir);
            for (String lang : LANGUAGES) {
                Path file = dir.resolve(lang + ".yml");
                if (Files.notExists(file)) {
                    byte[] bytes = readBundled(lang);
                    if (bytes != null) Files.write(file, bytes);
                }
            }
            try (Stream<Path> stream = Files.list(dir)) {
                for (Path file : stream.filter(p -> p.getFileName().toString().endsWith(".yml")).toList()) {
                    String name = file.getFileName().toString();
                    String lang = name.substring(0, name.length() - 4).toLowerCase(Locale.ROOT);
                    try {
                        loaded.put(lang, YamlConfigurationLoader.builder().path(file).build().load());
                    } catch (Exception e) {
                        if (logger != null) logger.atError().setCause(e).log("Failed to load language file {}", name);
                    }
                }
            }
        } catch (Exception e) {
            if (logger != null) logger.atError().setCause(e).log("Failed to load language files; using the built-in messages");
        }
        files = Map.copyOf(loaded);
    }

    /** Forgets the edited files so only the bundled messages are used. */
    public static void reset() {
        files = Map.of();
    }

    /** The message at {@code path} in the player's language, or null if it doesn't exist anywhere. */
    public static String get(Player player, Object... path) {
        for (ConfigurationNode root : chain(language(player))) {
            ConfigurationNode node = root.node(path);
            if (!node.virtual() && node.getString() != null) return node.getString();
        }
        return null;
    }

    /** The list at {@code path} (tab list lines) in the player's language, or an empty list. */
    public static List<String> getList(Player player, Object... path) {
        for (ConfigurationNode root : chain(language(player))) {
            ConfigurationNode node = root.node(path);
            if (node.virtual() || !node.isList()) continue;
            List<String> lines = new ArrayList<>();
            for (ConfigurationNode child : node.childrenList()) {
                String line = child.getString();
                lines.add(line == null ? "" : line);
            }
            return lines;
        }
        return List.of();
    }

    static String language(Player player) {
        Locale locale = player == null ? null : player.getEffectiveLocale();
        if (locale == null) return DEFAULT;
        String code = locale.getLanguage().toLowerCase(Locale.ROOT);
        // Minecraft reports Simplified and Traditional Chinese both as "zh"; the region tells them apart.
        if (code.equals("zh") && isTraditionalChinese(locale)) code = "zh_tw";
        return files.containsKey(code) || bundled().containsKey(code) ? code : DEFAULT;
    }

    private static boolean isTraditionalChinese(Locale locale) {
        String country = locale.getCountry().toUpperCase(Locale.ROOT);
        return locale.getScript().equalsIgnoreCase("Hant")
                || country.equals("TW") || country.equals("HK") || country.equals("MO");
    }

    private static List<ConfigurationNode> chain(String lang) {
        Map<String, ConfigurationNode> disk = files;
        Map<String, ConfigurationNode> builtIn = bundled();
        List<ConfigurationNode> chain = new ArrayList<>(4);
        addIfPresent(chain, disk.get(lang));
        addIfPresent(chain, builtIn.get(lang));
        if (!DEFAULT.equals(lang)) {
            addIfPresent(chain, disk.get(DEFAULT));
            addIfPresent(chain, builtIn.get(DEFAULT));
        }
        return chain;
    }

    private static void addIfPresent(List<ConfigurationNode> list, ConfigurationNode node) {
        if (node != null) list.add(node);
    }

    private static Map<String, ConfigurationNode> bundled() {
        Map<String, ConfigurationNode> result = bundled;
        if (result != null) return result;
        synchronized (Localization.class) {
            if (bundled != null) return bundled;
            Map<String, ConfigurationNode> loaded = new HashMap<>();
            for (String lang : LANGUAGES) {
                try {
                    byte[] bytes = readBundled(lang);
                    if (bytes == null) continue;
                    loaded.put(lang, YamlConfigurationLoader.builder()
                            .source(() -> new BufferedReader(new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)))
                            .build().load());
                } catch (Exception ignored) {
                    // A broken bundled file only affects that language, which then falls back to English.
                }
            }
            bundled = Map.copyOf(loaded);
            return bundled;
        }
    }

    private static byte[] readBundled(String lang) throws Exception {
        try (InputStream is = Localization.class.getClassLoader().getResourceAsStream("Localization/" + lang + ".yml")) {
            return is == null ? null : is.readAllBytes();
        }
    }
}
