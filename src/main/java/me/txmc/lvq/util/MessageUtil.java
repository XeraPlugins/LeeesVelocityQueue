package me.txmc.lvq.util;

import com.velocitypowered.api.command.CommandSource;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.IllegalFormatException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class MessageUtil {
    private static final MiniMessage miniMessage = MiniMessage.miniMessage();
    private static final int CACHE_LIMIT = 4096;
    // Queue messages repeat constantly (same text, a handful of positions), so parsed
    // components are cached. Components are immutable and safe to share between players.
    private static final Map<String, TextComponent> cache = new ConcurrentHashMap<>();
    private static final String[] CODES = new String[128];

    static {
        String[][] pairs = {
                {"l", "bold"}, {"o", "italic"}, {"n", "underlined"}, {"m", "strikethrough"},
                {"k", "obfuscated"}, {"r", "reset"},
                {"0", "black"}, {"1", "dark_blue"}, {"2", "dark_green"}, {"3", "dark_aqua"},
                {"4", "dark_red"}, {"5", "dark_purple"}, {"6", "gold"}, {"7", "gray"},
                {"8", "dark_gray"}, {"9", "blue"}, {"a", "green"}, {"b", "aqua"},
                {"c", "red"}, {"d", "light_purple"}, {"e", "yellow"}, {"f", "white"}
        };
        for (String[] pair : pairs) {
            char c = pair[0].charAt(0);
            String tag = "<" + pair[1] + ">";
            CODES[c] = tag;
            CODES[Character.toUpperCase(c)] = tag;
        }
    }

    public static TextComponent translateChars(String input) {
        if (input == null) return Component.empty();
        TextComponent cached = cache.get(input);
        if (cached != null) return cached;
        Component parsed = miniMessage.deserialize(convertToMiniMessageFormat(input));
        TextComponent result = parsed instanceof TextComponent text ? text : Component.text().append(parsed).build();
        if (cache.size() >= CACHE_LIMIT) cache.clear();
        cache.put(input, result);
        return result;
    }

    /** Converts legacy {@code &} codes (including {@code &#RRGGBB}) to MiniMessage tags in one pass. */
    public static String convertToMiniMessageFormat(String input) {
        if (input.indexOf('&') < 0) return input;
        StringBuilder out = new StringBuilder(input.length() + 32);
        int length = input.length();
        for (int i = 0; i < length; i++) {
            char c = input.charAt(i);
            if (c == '&' && i + 1 < length) {
                char next = input.charAt(i + 1);
                if (next == '#' && i + 7 < length && isHex(input, i + 2, i + 8)) {
                    out.append("<#").append(input, i + 2, i + 8).append('>');
                    i += 7;
                    continue;
                }
                String tag = next < 128 ? CODES[next] : null;
                if (tag != null) {
                    out.append(tag);
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean isHex(String s, int from, int to) {
        for (int i = from; i < to; i++) {
            if (Character.digit(s.charAt(i), 16) < 0) return false;
        }
        return true;
    }

    /**
     * Sends a colour-coded message. Arguments are applied with {@link String#format} only when
     * given, so a literal {@code %} in a configured message no longer throws. Null or empty
     * messages are skipped, which lets server owners disable a message by setting it to "".
     */
    public static void sendMessage(CommandSource player, String message, Object... args) {
        if (message == null || message.isEmpty()) return;
        player.sendMessage(translateChars(format(message, args)));
    }

    public static String format(String message, Object... args) {
        if (args == null || args.length == 0) return message;
        try {
            return String.format(message, args);
        } catch (IllegalFormatException e) {
            return message;
        }
    }

    public static String legacyTranslate(String input) {
        return input.replace('&', '§');
    }
}
