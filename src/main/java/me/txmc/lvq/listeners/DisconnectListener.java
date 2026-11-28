package me.txmc.lvq.listeners;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import me.txmc.lvq.Main;
import me.txmc.lvq.PlayerQueue;

import java.util.UUID;

public class DisconnectListener {
    private final Main plugin;
    private final PlayerQueue normalQueue;
    private final PlayerQueue prioQueue;

    public DisconnectListener(Main plugin) {
        this.plugin = plugin;
        normalQueue = plugin.getNormalQueue();
        prioQueue = plugin.getPrioQueue();
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();

        prioQueue.removeFromQueue(uuid);
        normalQueue.removeFromQueue(uuid);
        plugin.getServerFullSent().remove(uuid);
        plugin.getQueueWorker().cleanupPlayer(uuid);
    }

    @Subscribe
    public void onKick(KickedFromServerEvent event) {
        if (!plugin.isRequeueOnMainKick()) return;
        Player player = event.getPlayer();
        RegisteredServer mainServer = plugin.getMainServer();
        RegisteredServer queueServer = plugin.getQueueServer();
        if (mainServer == null || queueServer == null) return;
        if (!event.getServer().getServerInfo().getName().equals(mainServer.getServerInfo().getName())) return;
        if (event.kickedDuringServerConnect()) return;
        if (player.hasPermission("lvq.bypass")) {
            // Bypass players skip the queue but still wait on the queue server instead of being
            // disconnected; they go straight back once the main server is online.
            event.setResult(KickedFromServerEvent.RedirectPlayer.create(queueServer, event.getServerKickReason().orElse(null)));
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean alreadyQueued = prioQueue.isInQueue(uuid) || normalQueue.isInQueue(uuid);
        if (!alreadyQueued) plugin.getQueueWorker().requeuePlayer(player);
        // Let Velocity move the player to the queue server itself instead of racing it with a
        // second connection request. The kick reason is shown so they know why they left main.
        event.setResult(KickedFromServerEvent.RedirectPlayer.create(queueServer, event.getServerKickReason().orElse(null)));
        if (!alreadyQueued) plugin.getLogger().atInfo().log("{} was kicked from the main server, re-adding them to the queue", player.getUsername());
    }
}