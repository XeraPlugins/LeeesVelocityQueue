package me.txmc.lvq.listeners;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.server.ServerPing;
import me.txmc.lvq.Main;
import me.txmc.lvq.Reloadable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static me.txmc.lvq.util.MessageUtil.legacyTranslate;

public class ProxyPingListener implements Reloadable {
    private static final Pattern PLACEHOLDER = Pattern.compile("%(.*?)%");
    private static final long SAMPLE_CACHE_MS = 1000L;
    private final Main plugin;
    private final Map<String, IntSupplier> mappings = new HashMap<>();
    private volatile boolean enabled;
    private volatile List<String> playerList = List.of();
    private volatile String versionName;
    private volatile Integer confMaxPlayers;
    // Server-list pings can arrive in floods, so the hover list is rebuilt at most once a second.
    private volatile List<ServerPing.SamplePlayer> cachedSample = List.of();
    private volatile long cachedAt;

    public ProxyPingListener(Main plugin) {
        this.plugin = plugin;
        mappings.put("priority", plugin.getPrioQueue()::queueLength);
        mappings.put("regular", plugin.getNormalQueue()::queueLength);
        mappings.put("totalinqueue", this::getQueueTotal);
        mappings.put("maxplayers", plugin::getMaxSlots);
        reloadConfig();
    }

    @Subscribe(priority = 500)
    public void onProxyPing(ProxyPingEvent event) {
        ServerPing og = event.getPing();
        int playerCount = plugin.getServer().getPlayerCount();
        ServerPing.Version version = (versionName == null || versionName.isEmpty())
                ? og.getVersion()
                : new ServerPing.Version(og.getVersion().getProtocol(), legacyTranslate(versionName));
        int maxPlayers;
        if (confMaxPlayers == null) {
            maxPlayers = og.getPlayers().map(ServerPing.Players::getMax).orElse(playerCount + 1);
        } else {
            maxPlayers = (confMaxPlayers == -1) ? playerCount + 1 : confMaxPlayers;
        }
        List<ServerPing.SamplePlayer> sample = enabled
                ? getSampleList()
                : og.getPlayers().map(ServerPing.Players::getSample).orElse(List.of());
        ServerPing newPing = new ServerPing(
                version,
                new ServerPing.Players(playerCount, maxPlayers, sample),
                og.getDescriptionComponent(),
                og.getFavicon().orElse(null),
                og.getModinfo().orElse(null));

        event.setPing(newPing);
    }

    @Override
    public void reloadConfig() {
        try {
            enabled = plugin.getConfig().node("custom-query", "enable").getBoolean(false);
            List<String> list = plugin.getConfig().node("custom-query", "query").getList(String.class);
            playerList = list == null ? List.of() : List.copyOf(list);
            versionName = plugin.getConfig().node("custom-query", "protocol-message").getString();
            confMaxPlayers = plugin.getConfig().node("custom-query", "max-players").get(Integer.class);
        } catch (Throwable t) {
            plugin.getLogger().atError().setCause(t).log("Failed to load config. Please check stacktrace for more info");
        }
        cachedAt = 0L;
    }

    public int getQueueTotal() {
        return plugin.getPrioQueue().queueLength() + plugin.getNormalQueue().queueLength();
    }

    private List<ServerPing.SamplePlayer> getSampleList() {
        long now = System.currentTimeMillis();
        if (now - cachedAt < SAMPLE_CACHE_MS) return cachedSample;
        List<ServerPing.SamplePlayer> buf = new ArrayList<>(playerList.size());
        for (int i = 0; i < playerList.size(); i++) {
            Matcher matcher = PLACEHOLDER.matcher(playerList.get(i));
            StringBuilder line = new StringBuilder();
            while (matcher.find()) {
                IntSupplier supplier = mappings.get(matcher.group(1).toLowerCase());
                String value = supplier == null ? matcher.group() : String.valueOf(supplier.getAsInt());
                matcher.appendReplacement(line, Matcher.quoteReplacement(value));
            }
            matcher.appendTail(line);
            // Fixed ids avoid a SecureRandom call per line per ping; clients only use them as keys.
            buf.add(new ServerPing.SamplePlayer(legacyTranslate(line.toString()), new UUID(0L, i)));
        }
        cachedSample = List.copyOf(buf);
        cachedAt = now;
        return cachedSample;
    }
}
