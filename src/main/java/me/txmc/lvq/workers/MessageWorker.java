package me.txmc.lvq.workers;

import com.velocitypowered.api.proxy.Player;
import me.txmc.lvq.Main;
import me.txmc.lvq.PlayerQueue;
import me.txmc.lvq.Reloadable;
import me.txmc.lvq.util.Localization;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static me.txmc.lvq.util.MessageUtil.format;
import static me.txmc.lvq.util.MessageUtil.sendMessage;
import static me.txmc.lvq.util.MessageUtil.translateChars;

public class MessageWorker implements Runnable, Reloadable {
    private static final Duration TITLE_FADE_IN = Duration.ZERO;
    private static final Duration TITLE_STAY = Duration.ofMillis(5000L);
    private static final Duration TITLE_FADE_OUT = Duration.ZERO;
    private static final Title.Times TITLE_TIMES = Title.Times.times(TITLE_FADE_IN, TITLE_STAY, TITLE_FADE_OUT);
    private final Main plugin;
    private final PlayerQueue prioQueue;
    private final PlayerQueue normalQueue;
    private boolean queuePositionChatEnabled;
    private boolean queuePositionHotbarEnabled;
    private boolean queuePositionTitleEnabled;
    private boolean queueEndTitleEnabled;
    private boolean queueEndHotbarEnabled;

    public MessageWorker(Main plugin) {
        this.plugin = plugin;
        prioQueue = plugin.getPrioQueue();
        normalQueue = plugin.getNormalQueue();
        reloadConfig();
    }

    /**
     * Periodic chat message: the queue position, followed by the server-down message while the
     * main server is unreachable. The server-down message is chat only. Both are in the player's language.
     */
    @Override
    public void run() {
        boolean position = queuePositionChatEnabled;
        boolean down = !plugin.isMainServerOnline();
        if (!position && !down) return;
        sendChat(prioQueue, position, down);
        sendChat(normalQueue, position, down);
    }

    private void sendChat(PlayerQueue queue, boolean showPosition, boolean showDown) {
        List<UUID> uuids = queue.getUUIDsInQueue();
        for (int i = 0; i < uuids.size(); i++) {
            UUID uuid = uuids.get(i);
            if (!plugin.getServerFullSent().contains(uuid)) continue;
            int position = i + 1;
            plugin.getServer().getPlayer(uuid).ifPresent(p -> {
                if (showPosition) sendMessage(p, Localization.get(p, "queue-position"), position);
                if (showDown) sendMessage(p, Localization.get(p, "server-down"), position);
            });
        }
    }

    public void showPosition(Player player) {
        int position = prioQueue.getQueuePosition(player.getUniqueId());
        if (position < 0) position = normalQueue.getQueuePosition(player.getUniqueId());
        showPosition(player, position);
    }

    private void showPosition(Player player, int position) {
        if (position < 0) return;
        if (queuePositionHotbarEnabled) {
            String hotbar = Localization.get(player, "queue-position-hotbar");
            if (!isBlank(hotbar)) player.sendActionBar(translateChars(format(hotbar, position)));
        }
        if (queuePositionTitleEnabled) {
            String title = Localization.get(player, "queue-position-title");
            if (!isBlank(title)) player.showTitle(Title.title(translateChars(format(title, position)), Component.empty(), TITLE_TIMES));
        }
    }

    /**
     * Shows the queue-end ("Connecting to ...") message on the title and hotbar when a player is
     * being moved to the main server, if enabled. The chat copy is sent by the queue worker.
     */
    public void showConnecting(Player player) {
        String queueEnd = Localization.get(player, "queue-end");
        if (isBlank(queueEnd)) return;
        if (queueEndHotbarEnabled) player.sendActionBar(translateChars(queueEnd));
        if (queueEndTitleEnabled) player.showTitle(Title.title(translateChars(queueEnd), Component.empty(), TITLE_TIMES));
    }

    /** Refreshes the hotbar and title for every queued player. Runs once a second. */
    public void refreshAll() {
        if (!queuePositionHotbarEnabled && !queuePositionTitleEnabled) return;
        refresh(prioQueue);
        refresh(normalQueue);
    }

    private void refresh(PlayerQueue queue) {
        List<UUID> uuids = queue.getUUIDsInQueue();
        for (int i = 0; i < uuids.size(); i++) {
            int position = i + 1;
            UUID uuid = uuids.get(i);
            // Don't replace the "Connecting to ..." title/hotbar while the transfer is running.
            QueueWorker queueWorker = plugin.getQueueWorker();
            if (queueWorker != null && queueWorker.isPendingTransfer(uuid)) continue;
            plugin.getServer().getPlayer(uuid).ifPresent(p -> showPosition(p, position));
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isEmpty();
    }

    @Override
    public void reloadConfig() {
        // Message text comes from the language files; config.yml only switches each display on or off.
        queuePositionChatEnabled = plugin.getConfig().node("messages", "queue-position-chat-enabled").getBoolean(true);
        queuePositionHotbarEnabled = plugin.getConfig().node("messages", "queue-position-hotbar-enabled").getBoolean(true);
        queuePositionTitleEnabled = plugin.getConfig().node("messages", "queue-position-title-enabled").getBoolean(false);
        queueEndTitleEnabled = plugin.getConfig().node("messages", "queue-end-title-enabled").getBoolean(true);
        queueEndHotbarEnabled = plugin.getConfig().node("messages", "queue-end-hotbar-enabled").getBoolean(true);
    }
}
