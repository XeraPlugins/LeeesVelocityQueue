package me.txmc.lvq.workers;

import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import me.txmc.lvq.Main;
import me.txmc.lvq.PlayerQueue;
import me.txmc.lvq.Reloadable;
import me.txmc.lvq.util.Utils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static me.txmc.lvq.util.MessageUtil.sendMessage;
import static me.txmc.lvq.util.MessageUtil.translateChars;

public class QueueWorker implements Runnable, Reloadable {
    private static final long RETRY_DELAY_MS = 3000L;
    private static final int MAX_RETRIES = 5;
    private static final long DEFAULT_MS_PER_POSITION = 5L * 60L * 1000L;
    private static final long WAIT_WINDOW_MS = 15L * 60L * 1000L;
    private static final long MIN_WAIT_SPAN_MS = 5L * 60L * 1000L;
    private final Main plugin;
    private final AtomicBoolean running = new AtomicBoolean();
    private final Set<UUID> offlineMessageSent = ConcurrentHashMap.newKeySet();
    private final PlayerQueue normalQueue;
    private final PlayerQueue prioQueue;
    private final Set<UUID> pendingTransfers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastAttempt = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> retryCount = new ConcurrentHashMap<>();
    private final Map<UUID, Long> joinQueue = new ConcurrentHashMap<>();
    private final ArrayDeque<Long> recentTransfers = new ArrayDeque<>();
    private final Set<UUID> evacuating = ConcurrentHashMap.newKeySet();
    private long offlineSince;
    private boolean queueOnMainDown;
    private long mainDownMoveDelayMs;
    private long queueGraceMs;
    private String queueEndMessage;
    private String serverFullMessage;
    private String tabHeader;
    private String offlineTabHeader;
    private TextComponent prioFooter;
    private TextComponent normalFooter;

    public QueueWorker(Main plugin) {
        this.plugin = plugin;
        prioQueue = plugin.getPrioQueue();
        normalQueue = plugin.getNormalQueue();
        reloadConfig();
    }

    @Override
    public void run() {
        if (!running.compareAndSet(false, true)) return;
        try {
            RegisteredServer queueServer = plugin.getQueueServer();
            if (plugin.getMainServer() == null || queueServer == null) return;
            plugin.refreshMainServerStatus();
            boolean online = plugin.isMainServerOnline();
            if (online) {
                offlineMessageSent.clear();
                offlineSince = 0L;
            } else {
                long now = System.currentTimeMillis();
                if (offlineSince == 0L) offlineSince = now;
                if (queueOnMainDown && now - offlineSince >= mainDownMoveDelayMs) moveEveryoneOffMainServer(queueServer);
            }
            // Admit as many players as there are free slots, minus transfers still in flight,
            // capped per tick so the main server is not flooded with joins at once.
            int budget = online
                    ? Math.min(Math.max(1, plugin.getTransfersPerSecond()), plugin.getFreeSlots() - pendingTransfers.size())
                    : 0;
            String queueName = queueServer.getServerInfo().getName();
            String mainName = plugin.getMainServer().getServerInfo().getName();
            budget = processQueue(prioQueue, budget, queueName, mainName);
            budget = processQueue(normalQueue, budget, queueName, mainName);
            resendPlayersInQueueServer(queueServer, budget);
        } catch (Throwable t) {
            plugin.getLogger().atWarn().setCause(t).log("Queue worker encountered an unexpected error, continuing next tick");
        } finally {
            running.set(false);
        }
    }

    /**
     * The main server stopped answering pings, but players can stay attached to a frozen or
     * half-dead backend until their connection times out. Put them in the queue and send them
     * to the queue server so they wait there with their place saved. Bypass players are moved
     * too but not queued; they go back as soon as the main server is online again.
     */
    private void moveEveryoneOffMainServer(RegisteredServer queueServer) {
        RegisteredServer mainServer = plugin.getMainServer();
        int moved = 0;
        for (Player player : mainServer.getPlayersConnected()) {
            UUID uuid = player.getUniqueId();
            if (!player.isActive() || pendingTransfers.contains(uuid) || !evacuating.add(uuid)) continue;
            try {
                if (!player.hasPermission("lvq.bypass") && !prioQueue.isInQueue(uuid) && !normalQueue.isInQueue(uuid)) {
                    requeuePlayer(player);
                }
                ConnectionRequestBuilder request = player.createConnectionRequest(queueServer);
                CompletableFuture<ConnectionRequestBuilder.Result> future = request == null ? null : request.connect();
                if (future == null) {
                    evacuating.remove(uuid);
                } else {
                    future.whenComplete((result, error) -> evacuating.remove(uuid));
                }
                moved++;
            } catch (Throwable t) {
                evacuating.remove(uuid);
                plugin.getLogger().atWarn().setCause(t).log("Failed to move {} off the main server", player.getUsername());
            }
        }
        if (moved > 0) {
            plugin.getLogger().atInfo().log("The main server is down; moving {} player(s) to the queue server", moved);
        }
    }

    public void updateTablist(Player player) {
        UUID uuid = player.getUniqueId();
        if (prioQueue.isInQueue(uuid)) {
            updateTablist(player, prioQueue.getQueuePosition(uuid), true);
        } else if (normalQueue.isInQueue(uuid)) {
            updateTablist(player, normalQueue.getQueuePosition(uuid), false);
        }
    }

    private void updateTablist(Player player, int position, boolean priority) {
        if (position < 0) return;
        try {
            player.sendPlayerListHeaderAndFooter(parseHeader(position, priority), priority ? prioFooter : normalFooter);
        } catch (Throwable t) {
            plugin.getLogger().atWarn().setCause(t).log("Failed to update tablist for {}", player.getUsername());
        }
    }

    public boolean isPendingTransfer(UUID uuid) {
        return pendingTransfers.contains(uuid);
    }

    /** Puts a player kicked from the main server back in the queue. The caller redirects them. */
    public void requeuePlayer(Player player) {
        cleanupPlayer(player.getUniqueId());
        plugin.getServerFullSent().remove(player.getUniqueId());
        queuePlayer(player);
    }

    public void cleanupPlayer(UUID uuid) {
        pendingTransfers.remove(uuid);
        evacuating.remove(uuid);
        lastAttempt.remove(uuid);
        retryCount.remove(uuid);
        joinQueue.remove(uuid);
        offlineMessageSent.remove(uuid);
    }

    public void notifyWaiting(Player player) {
        UUID uuid = player.getUniqueId();
        if (!plugin.isMainServerOnline()) {
            if (offlineMessageSent.add(uuid)) sendMessage(player, plugin.getServerDownMessage());
            plugin.getServerFullSent().add(uuid);
        } else if (plugin.getServerFullSent().add(uuid)) {
            sendMessage(player, serverFullMessage);
        }
    }

    private int processQueue(PlayerQueue queue, int budget, String queueName, String mainName) {
        boolean priority = queue == prioQueue;
        int position = 0;
        for (UUID uuid : queue.getUUIDsInQueue()) {
            Player player = plugin.getServer().getPlayer(uuid).orElse(null);
            if (player == null || !player.isActive()) {
                queue.removeFromQueue(uuid);
                cleanupPlayer(uuid);
                continue;
            }
            Optional<ServerConnection> current = player.getCurrentServer();
            if (current.isEmpty()) {
                // Still connecting to the queue server: keep their place instead of dropping them.
                position++;
                continue;
            }
            String currentName = current.get().getServerInfo().getName();
            if (!currentName.equals(queueName)) {
                if (currentName.equals(mainName)) {
                    // A transfer is finishing, or a kick from main is being redirected to the queue.
                    position++;
                    continue;
                }
                queue.removeFromQueue(uuid);
                cleanupPlayer(uuid);
                continue;
            }
            position++;
            try {
                notifyWaiting(player);
                updateTablist(player, position, priority);
                boolean onGrace = isOnJoinGrace(uuid);
                if (budget <= 0 || onGrace || !plugin.isMainServerOnline()) continue;
                if (pendingTransfers.contains(uuid) || isOnRetryCooldown(uuid)) continue;
                // Players behind someone on retry cooldown can move up, so one player who
                // cannot join (banned, whitelist, wrong version) no longer blocks the queue.
                if (advanceToMainServer(player, queue)) budget--;
            } catch (Throwable t) {
                plugin.getLogger().atWarn().setCause(t).log("Failed to process {} in the queue, keeping their position", player.getUsername());
            }
        }
        return budget;
    }

    private boolean isOnJoinGrace(UUID uuid) {
        long now = System.currentTimeMillis();
        return now - joinQueue.computeIfAbsent(uuid, u -> now) < queueGraceMs;
    }

    private boolean isOnRetryCooldown(UUID uuid) {
        Long last = lastAttempt.get(uuid);
        return last != null && System.currentTimeMillis() - last < RETRY_DELAY_MS;
    }

    private void resendPlayersInQueueServer(RegisteredServer queueServer, int budget) {
        for (Player player : queueServer.getPlayersConnected()) {
            UUID uuid = player.getUniqueId();
            try {
                if (player.hasPermission("lvq.bypass")) {
                    if (!plugin.isMainServerOnline()) {
                        notifyWaiting(player);
                    } else if (!pendingTransfers.contains(uuid) && !isOnRetryCooldown(uuid)) {
                        advanceToMainServer(player, null);
                    }
                    continue;
                }
                if (pendingTransfers.contains(uuid)) continue;
                if (prioQueue.isInQueue(uuid) || normalQueue.isInQueue(uuid)) continue;
                if (plugin.isAlwaysQueue() || !plugin.doesServerHaveSlot()) {
                    queuePlayer(player);
                    continue;
                }
                boolean onGrace = isOnJoinGrace(uuid);
                if (budget <= 0 || onGrace || isOnRetryCooldown(uuid)) continue;
                if (advanceToMainServer(player, null)) budget--;
            } catch (Throwable t) {
                plugin.getLogger().atWarn().setCause(t).log("Failed to process {} on the queue server", player.getUsername());
                cleanupPlayer(uuid);
            }
        }
    }

    /**
     * Starts a transfer without blocking the worker thread. Returns true when an attempt was started.
     */
    private boolean advanceToMainServer(Player player, PlayerQueue queue) {
        UUID uuid = player.getUniqueId();
        if (!player.isActive()) {
            if (queue != null) queue.removeFromQueue(uuid);
            cleanupPlayer(uuid);
            return false;
        }
        if (!plugin.isMainServerOnline()) return false;
        if (!pendingTransfers.add(uuid)) return false;
        lastAttempt.put(uuid, System.currentTimeMillis());
        sendMessage(player, queueEndMessage);
        plugin.showConnectingMessage(player);
        CompletableFuture<ConnectionRequestBuilder.Result> future;
        try {
            future = player.createConnectionRequest(plugin.getMainServer()).connect();
            if (future == null) future = CompletableFuture.failedFuture(new IllegalStateException("No connection result"));
        } catch (Throwable t) {
            future = CompletableFuture.failedFuture(t);
        }
        future.whenComplete((result, error) -> {
            pendingTransfers.remove(uuid);
            try {
                onTransferComplete(player, queue, result, error);
            } catch (Throwable t) {
                plugin.getLogger().atWarn().setCause(t).log("Failed to handle the transfer result for {}", player.getUsername());
            }
        });
        return true;
    }

    private void onTransferComplete(Player player, PlayerQueue queue, ConnectionRequestBuilder.Result result, Throwable error) {
        UUID uuid = player.getUniqueId();
        if (error != null || result == null) {
            plugin.getLogger().atWarn().setCause(error).log("Failed to connect {} to the main server, keeping them in the queue", player.getUsername());
            plugin.refreshMainServerStatusAsync();
            handleFailedTransfer(player, queue);
            return;
        }
        switch (result.getStatus()) {
            case SUCCESS, ALREADY_CONNECTED -> {
                cleanupPlayer(uuid);
                plugin.getServerFullSent().remove(uuid);
                if (queue != null) {
                    queue.removeFromQueue(uuid);
                    recordTransfer();
                }
            }
            case CONNECTION_IN_PROGRESS ->
                    // Another connection for this player is already running; try again after the cooldown.
                    plugin.getLogger().atInfo().log("{} already has a connection in progress, will retry shortly", player.getUsername());
            case CONNECTION_CANCELLED -> {
                plugin.getLogger().atInfo().log("{} transfer was cancelled, will retry shortly", player.getUsername());
                handleFailedTransfer(player, queue);
            }
            default -> {
                String reason = result.getReasonComponent()
                        .map(component -> PlainTextComponentSerializer.plainText().serialize(component))
                        .orElse("no reason given");
                plugin.getLogger().atWarn().log("Connection to the main server failed with status {} ({}), keeping {} in the queue",
                        result.getStatus(), reason, player.getUsername());
                plugin.refreshMainServerStatusAsync();
                handleFailedTransfer(player, queue);
            }
        }
    }

    private void handleFailedTransfer(Player player, PlayerQueue queue) {
        UUID uuid = player.getUniqueId();
        if (!player.isActive()) {
            if (queue != null) queue.removeFromQueue(uuid);
            cleanupPlayer(uuid);
            return;
        }
        int attempts = retryCount.merge(uuid, 1, Integer::sum);
        if (attempts < MAX_RETRIES) return;
        retryCount.remove(uuid);
        if (player.hasPermission("lvq.bypass")) return;
        if (!plugin.doesServerHaveSlot()) {
            plugin.getLogger().atInfo().log("{} could not be moved, main server unreachable or full, keeping their place", player.getUsername());
            return;
        }
        joinQueue.remove(uuid);
        if (queue != null) {
            queue.moveToBack(uuid);
        } else {
            queuePlayer(player);
        }
        plugin.getLogger().atWarn().log("Giving up after {} attempts, moved {} to the back of the queue", MAX_RETRIES, player.getUsername());
    }

    private void queuePlayer(Player player) {
        notifyWaiting(player);
        if (player.hasPermission("lvq.priority")) {
            prioQueue.addToQueue(player.getUniqueId());
        } else {
            normalQueue.addToQueue(player.getUniqueId());
        }
        plugin.showPositionMessage(player);
    }

    private void recordTransfer() {
        long now = System.currentTimeMillis();
        synchronized (recentTransfers) {
            recentTransfers.addLast(now);
            pruneTransfers(now);
        }
    }

    private void pruneTransfers(long now) {
        while (!recentTransfers.isEmpty() && now - recentTransfers.peekFirst() > WAIT_WINDOW_MS) {
            recentTransfers.pollFirst();
        }
    }

    /** Estimated wait based on how fast players actually left the queue over the last 15 minutes. */
    long estimateWaitMs(int playersAhead) {
        long now = System.currentTimeMillis();
        synchronized (recentTransfers) {
            pruneTransfers(now);
            if (recentTransfers.size() < 2) return playersAhead * DEFAULT_MS_PER_POSITION;
            long span = Math.max(MIN_WAIT_SPAN_MS, now - recentTransfers.peekFirst());
            return playersAhead * (span / recentTransfers.size());
        }
    }

    @Override
    public void reloadConfig() {
        try {
            queueGraceMs = plugin.getConfig().node("queue-grace-ms").getLong(5000L);
            queueOnMainDown = plugin.getConfig().node("queue-on-main-down").getBoolean(true);
            mainDownMoveDelayMs = Math.max(0L, plugin.getConfig().node("main-down-move-delay-seconds").getLong(10L)) * 1000L;
            queueEndMessage = plugin.getConfig().node("messages", "queue-end").getString();
            serverFullMessage = plugin.getConfig().node("messages", "server-full").getString();
            tabHeader = String.join("\n", plugin.getConfig().node("tablist", "header").getList(String.class, List.of()));
            offlineTabHeader = String.join("\n", plugin.getConfig().node("tablist", "server-down-header")
                    .getList(String.class, List.of("", "&98builders&78tools", "", plugin.getServerDownMessage(), "&7Your queue position is saved: &l%position%", "")));
            prioFooter = parseFooter(plugin.getConfig().node("tablist", "priority-queue-footer").getList(String.class, List.of()));
            normalFooter = parseFooter(plugin.getConfig().node("tablist", "normal-queue-footer").getList(String.class, List.of()));
        } catch (Throwable t) {
            plugin.getLogger().atError().setCause(t).log("Failed to load config. Please check stacktrace for more info");
        }
    }

    private TextComponent parseHeader(int posInQueue, boolean priority) {
        String raw = plugin.isMainServerOnline() ? tabHeader : offlineTabHeader;
        if (raw.contains("%position%")) raw = raw.replace("%position%", String.valueOf(posInQueue));
        if (raw.contains("%wait%")) {
            // Regular players also wait for everyone in the priority queue.
            int ahead = priority ? posInQueue : prioQueue.queueLength() + posInQueue;
            raw = raw.replace("%wait%", Utils.getFormattedInterval(estimateWaitMs(ahead)));
        }
        return translateChars(raw);
    }

    private TextComponent parseFooter(List<String> input) {
        if (input == null || input.isEmpty()) return Component.empty();
        return translateChars(String.join("\n", input));
    }
}
