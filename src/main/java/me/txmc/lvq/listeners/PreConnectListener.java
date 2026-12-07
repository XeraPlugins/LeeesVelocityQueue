package me.txmc.lvq.listeners;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import me.txmc.lvq.Main;
import me.txmc.lvq.PlayerQueue;
import me.txmc.lvq.workers.QueueWorker;

import java.time.Duration;
import java.util.UUID;

public class PreConnectListener {
    private final Main plugin;
    private final PlayerQueue normalQueue;
    private final PlayerQueue prioQueue;
    private boolean unconfiguredLogged;

    public PreConnectListener(Main plugin) {
        this.plugin = plugin;
        normalQueue = plugin.getNormalQueue();
        prioQueue = plugin.getPrioQueue();
    }

    @Subscribe
    public void onPreConnect(ServerPreConnectEvent event) {
        Player player = event.getPlayer();
        RegisteredServer server = event.getOriginalServer();
        RegisteredServer mainServer = plugin.getMainServer();
        RegisteredServer queueServer = plugin.getQueueServer();
        if (!isConfigured(mainServer, queueServer)) return;
        if (player.hasPermission("lvq.bypass")) return;
        boolean inQueue = prioQueue.isInQueue(player.getUniqueId()) || normalQueue.isInQueue(player.getUniqueId());
        String targetName = server.getServerInfo().getName();
        String queueName = queueServer.getServerInfo().getName();
        if (inQueue) {
            boolean advancingToMain = targetName.equals(mainServer.getServerInfo().getName())
                    && plugin.getQueueWorker().isPendingTransfer(player.getUniqueId());
            if (!targetName.equals(queueName) && !advancingToMain) {
                event.setResult(ServerPreConnectEvent.ServerResult.denied());
            }
            return;
        }
        if (targetName.equals(mainServer.getServerInfo().getName()) && (plugin.isAlwaysQueue() || !plugin.doesServerHaveSlot())) {
            if (player.hasPermission("lvq.priority")) {
                prioQueue.addToQueue(player.getUniqueId());
            } else normalQueue.addToQueue(player.getUniqueId());
            event.setResult(isOnQueueServer(player, queueServer)
                    ? ServerPreConnectEvent.ServerResult.denied()
                    : ServerPreConnectEvent.ServerResult.allowed(queueServer));
        }
    }

    @Subscribe
    public void onConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission("lvq.bypass")) return;
        RegisteredServer queueServer = plugin.getQueueServer();
        if (queueServer == null) return;
        if (!event.getServer().getServerInfo().getName().equals(queueServer.getServerInfo().getName())) return;
        boolean inQueue = prioQueue.isInQueue(player.getUniqueId()) || normalQueue.isInQueue(player.getUniqueId());
        if (!inQueue) return;
        plugin.getServer().getScheduler().buildTask(plugin, () -> {
            UUID uuid = player.getUniqueId();
            if (!player.isActive()) return;
            if (!prioQueue.isInQueue(uuid) && !normalQueue.isInQueue(uuid)) return;
            if (!event.getServer().getServerInfo().getName().equals(plugin.getQueueServer().getServerInfo().getName())) return;
            if (!player.getCurrentServer().map(con -> con.getServerInfo().getName().equals(plugin.getQueueServer().getServerInfo().getName())).orElse(false)) return;
            plugin.getQueueWorker().notifyWaiting(player);
        }).delay(Duration.ofMillis(500)).schedule();
    }

    /**
     * Velocity clears the tab list header and footer when a player switches servers, so the queue tab list is
     * sent as soon as the player lands on the queue server, then again shortly after in case the queue server
     * sends its own, instead of waiting for the next once-a-second queue update.
     */
    @Subscribe
    public void onPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        if (player.hasPermission("lvq.bypass")) return;
        RegisteredServer queueServer = plugin.getQueueServer();
        QueueWorker worker = plugin.getQueueWorker();
        if (queueServer == null || worker == null || !isOnQueueServer(player, queueServer)) return;
        UUID uuid = player.getUniqueId();
        if (!prioQueue.isInQueue(uuid) && !normalQueue.isInQueue(uuid)) return;
        worker.updateTablist(player);
        for (long delayMs : new long[]{250L, 1000L}) {
            plugin.getServer().getScheduler().buildTask(plugin, () -> {
                if (player.isActive()) worker.updateTablist(player);
            }).delay(Duration.ofMillis(delayMs)).schedule();
        }
    }

    private boolean isConfigured(RegisteredServer mainServer, RegisteredServer queueServer) {
        if (mainServer != null && queueServer != null) return true;
        if (!unconfiguredLogged) {
            plugin.getLogger().atWarn().log("Queue handling disabled: ensure the main-server and queue-server names in config.yml match servers registered in velocity.toml");
            unconfiguredLogged = true;
        }
        return false;
    }

    @Subscribe
    public void onCommand(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player player)) return;
        if (player.hasPermission("lvq.bypass")) return;
        if (prioQueue.isInQueue(player.getUniqueId()) || normalQueue.isInQueue(player.getUniqueId())) {
            event.setResult(CommandExecuteEvent.CommandResult.denied());
        }
    }

    private boolean isOnQueueServer(Player player, RegisteredServer queueServer) {
        return player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName()
                        .equals(queueServer.getServerInfo().getName()))
                .orElse(false);
    }
}
