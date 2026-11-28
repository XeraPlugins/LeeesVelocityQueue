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
    private final Main plugin;
    private final PlayerQueue prioQueue;
    private final PlayerQueue normalQueue;
    private String queuePositionMessage;
    private boolean queuePositionChatEnabled;
    private String queuePositionHotbar;
    private boolean queuePositionHotbarEnabled;
    private String queuePositionTitle;
    private boolean queuePositionTitleEnabled;
    private String serverDownTitle;
    private boolean serverDownTitleEnabled;
    private String queueEndMessage;
    private boolean queueEndTitleEnabled;
    private boolean queueEndHotbarEnabled;

    public MessageWorker(Main plugin) {
        this.plugin = plugin;
        prioQueue = plugin.getPrioQueue();
        normalQueue = plugin.getNormalQueue();
        reloadConfig();
    }

    /** Periodic chat position message. */
    @Override
    public void run() {
        if (!queuePositionChatEnabled || isBlank(queuePositionMessage)) return;
        String message = plugin.isMainServerOnline() ? queuePositionMessage : plugin.getServerDownMessage();
        sendChat(prioQueue, message);
        sendChat(normalQueue, message);
    }

    private void sendChat(PlayerQueue queue, String message) {
        List<UUID> uuids = queue.getUUIDsInQueue();
        for (int i = 0; i < uuids.size(); i++) {
            UUID uuid = uuids.get(i);
            if (!plugin.getServerFullSent().contains(uuid)) continue;
            int position = i + 1;
            plugin.getServer().getPlayer(uuid).ifPresent(p -> sendMessage(p, message, position));
        }
    }

    public void showPosition(Player player) {
        int position = prioQueue.getQueuePosition(player.getUniqueId());
        if (position < 0) position = normalQueue.getQueuePosition(player.getUniqueId());
        showPosition(player, position);
    }

    private void showPosition(Player player, int position) {
        if (position < 0) return;
        boolean offline = !plugin.isMainServerOnline();
        if (queuePositionHotbarEnabled && !isBlank(queuePositionHotbar)) {
            player.sendActionBar(translateChars(format(offline ? plugin.getServerDownMessage() : queuePositionHotbar, position)));
        }
        String titleMessage = offline ? serverDownTitle : queuePositionTitle;
        boolean titleEnabled = offline ? serverDownTitleEnabled : queuePositionTitleEnabled;
        if (titleEnabled && !isBlank(titleMessage)) {
            player.showTitle(Title.title(translateChars(format(titleMessage, position)), Component.empty(), TITLE_TIMES));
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
        boolean offline = !plugin.isMainServerOnline();
        boolean hotbar = queuePositionHotbarEnabled && !isBlank(queuePositionHotbar);
        boolean title = offline ? serverDownTitleEnabled && !isBlank(serverDownTitle)
                : queuePositionTitleEnabled && !isBlank(queuePositionTitle);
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
        queuePositionHotbar = plugin.getConfig().node("messages", "queue-position-hotbar").getString("");
        queuePositionHotbarEnabled = plugin.getConfig().node("messages", "queue-position-hotbar-enabled").getBoolean(true);
        queuePositionTitle = plugin.getConfig().node("messages", "queue-position-title").getString("");
        queuePositionTitleEnabled = plugin.getConfig().node("messages", "queue-position-title-enabled").getBoolean(false);
        serverDownTitle = plugin.getConfig().node("messages", "server-down-title").getString("&c8b8t is down.");
        serverDownTitleEnabled = plugin.getConfig().node("messages", "server-down-title-enabled").getBoolean(true);
        queueEndMessage = plugin.getConfig().node("messages", "queue-end").getString();
        queueEndTitleEnabled = plugin.getConfig().node("messages", "queue-end-title-enabled").getBoolean(true);
        queueEndHotbarEnabled = plugin.getConfig().node("messages", "queue-end-hotbar-enabled").getBoolean(true);
    }
}
