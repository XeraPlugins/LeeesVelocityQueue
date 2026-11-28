package me.txmc.lvq.workers;

import com.velocitypowered.api.proxy.Player;
import me.txmc.lvq.Main;
import me.txmc.lvq.PlayerQueue;
import me.txmc.lvq.Reloadable;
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
    static final String DEFAULT_SERVER_DOWN = "&c8b8t is offline, the queue will resume once it's back online";
    private final Main plugin;
    private final PlayerQueue prioQueue;
    private final PlayerQueue normalQueue;
    private String queuePositionMessage;
    private String serverDownMessage;
    private boolean queuePositionChatEnabled;
    private String queuePositionHotbar;
    private boolean queuePositionHotbarEnabled;
    private String queuePositionTitle;
    private boolean queuePositionTitleEnabled;
    private String queueEndMessage;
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
     * main server is unreachable. The server-down message is chat only.
     */
    @Override
    public void run() {
        String position = queuePositionChatEnabled && !isBlank(queuePositionMessage) ? queuePositionMessage : null;
        String down = !plugin.isMainServerOnline() && !isBlank(serverDownMessage) ? serverDownMessage : null;
        if (position == null && down == null) return;
        sendChat(prioQueue, position, down);
        sendChat(normalQueue, position, down);
    }

    private void sendChat(PlayerQueue queue, String positionMessage, String downMessage) {
        List<UUID> uuids = queue.getUUIDsInQueue();
        for (int i = 0; i < uuids.size(); i++) {
            UUID uuid = uuids.get(i);
            if (!plugin.getServerFullSent().contains(uuid)) continue;
            int position = i + 1;
            plugin.getServer().getPlayer(uuid).ifPresent(p -> {
                if (positionMessage != null) sendMessage(p, positionMessage, position);
                if (downMessage != null) sendMessage(p, downMessage, position);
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
        if (queuePositionHotbarEnabled && !isBlank(queuePositionHotbar)) {
            player.sendActionBar(translateChars(format(queuePositionHotbar, position)));
        }
        if (queuePositionTitleEnabled && !isBlank(queuePositionTitle)) {
            player.showTitle(Title.title(translateChars(format(queuePositionTitle, position)), Component.empty(), TITLE_TIMES));
        }
    }

    /**
     * Shows the queue-end ("Connecting to ...") message on the title and hotbar when a player is
     * being moved to the main server, if enabled. The chat copy is sent by the queue worker.
     */
    public void showConnecting(Player player) {
        if (isBlank(queueEndMessage)) return;
        if (queueEndHotbarEnabled) player.sendActionBar(translateChars(queueEndMessage));
        if (queueEndTitleEnabled) player.showTitle(Title.title(translateChars(queueEndMessage), Component.empty(), TITLE_TIMES));
    }

    /** Refreshes the hotbar and title for every queued player. Runs once a second. */
    public void refreshAll() {
        boolean hotbar = queuePositionHotbarEnabled && !isBlank(queuePositionHotbar);
        boolean title = queuePositionTitleEnabled && !isBlank(queuePositionTitle);
        if (!hotbar && !title) return;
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
        queuePositionMessage = plugin.getConfig().node("messages", "queue-position").getString();
        queuePositionChatEnabled = plugin.getConfig().node("messages", "queue-position-chat-enabled").getBoolean(true);
        serverDownMessage = plugin.getConfig().node("messages", "server-down").getString(DEFAULT_SERVER_DOWN);
        queuePositionHotbar = plugin.getConfig().node("messages", "queue-position-hotbar").getString("");
        queuePositionHotbarEnabled = plugin.getConfig().node("messages", "queue-position-hotbar-enabled").getBoolean(true);
        queuePositionTitle = plugin.getConfig().node("messages", "queue-position-title").getString("");
        queuePositionTitleEnabled = plugin.getConfig().node("messages", "queue-position-title-enabled").getBoolean(false);
        queueEndMessage = plugin.getConfig().node("messages", "queue-end").getString();
        queueEndTitleEnabled = plugin.getConfig().node("messages", "queue-end-title-enabled").getBoolean(true);
        queueEndHotbarEnabled = plugin.getConfig().node("messages", "queue-end-hotbar-enabled").getBoolean(true);
    }
}
