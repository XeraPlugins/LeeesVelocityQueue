package me.txmc.lvq;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import com.velocitypowered.api.scheduler.ScheduledTask;
import lombok.Getter;
import me.txmc.lvq.commands.LvqCommand;
import me.txmc.lvq.listeners.DisconnectListener;
import me.txmc.lvq.listeners.PreConnectListener;
import me.txmc.lvq.listeners.ProxyPingListener;
import me.txmc.lvq.workers.MessageWorker;
import me.txmc.lvq.workers.QueueWorker;
import org.slf4j.Logger;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

@Plugin(id = "leeesvelocityqueue",
        name = "LeeesVelocityQueue",
        version = "1.3.0-RELEASE", description = "A 2b2t like queue plugin for Velocity",
        authors = {"254n_m", "Leeewith3Es"})
public class Main implements Reloadable {
    private static final long PING_TIMEOUT_SECONDS = 3L;
    private static final long DISPLAY_REFRESH_MS = 1000L;

    @Getter private final ProxyServer server;
    @Getter private final Logger logger;
    @Getter private PlayerQueue normalQueue;
    @Getter private PlayerQueue prioQueue;
    @Getter private CommentedConfigurationNode config;
    @Getter private RegisteredServer mainServer;
    @Getter private RegisteredServer queueServer;
    @Getter private int maxSlots;
    @Getter private boolean alwaysQueue;
    @Getter private boolean requeueOnMainKick;
    @Getter private int transfersPerSecond;
    @Getter private QueueWorker queueWorker;
    @Getter private MessageWorker messageWorker;
    @Getter private final List<Reloadable> reloadables = new CopyOnWriteArrayList<>();

    @Getter private final Set<UUID> serverFullSent = ConcurrentHashMap.newKeySet();
    @Getter private volatile boolean mainServerOnline;
    private volatile boolean mainServerHasSlot;
    private volatile int mainServerOnlineCount;
    private ScheduledTask queueNotifyTask;
    private ScheduledTask messageTask;
    private ScheduledTask hotbarTitleTask;
    private final Path dataDirectory;
    private int messageInterval;

    @Inject
    public Main(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;

        registerReloadable(this);
        try {
            loadConfig();
        } catch (Throwable t) {
            logger.atError().setCause(t).log("Failed to load config");
        }
    }

    @Subscribe
    public void onInitialize(ProxyInitializeEvent event) {
        if (config == null) {
            logger.atError().log("LeeesVelocityQueue is disabled because config.yml could not be loaded");
            return;
        }
        normalQueue = new PlayerQueue();
        prioQueue = new PlayerQueue();
        reloadConfig();
        server.getEventManager().register(this, new PreConnectListener(this));
        server.getEventManager().register(this, new DisconnectListener(this));
        server.getEventManager().register(this, registerReloadable(new ProxyPingListener(this)));
        server.getCommandManager().register(server.getCommandManager().metaBuilder("lvq").plugin(this).build(), new LvqCommand(this));
        queueWorker = registerReloadable(new QueueWorker(this));
        queueNotifyTask = server.getScheduler().buildTask(this, queueWorker).repeat(Duration.ofSeconds(1)).schedule();
        messageWorker = registerReloadable(new MessageWorker(this));
        scheduleChatMessages();
        hotbarTitleTask = server.getScheduler().buildTask(this, messageWorker::refreshAll).repeat(Duration.ofMillis(DISPLAY_REFRESH_MS)).schedule();
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        if (queueNotifyTask != null) queueNotifyTask.cancel();
        if (messageTask != null) messageTask.cancel();
        if (hotbarTitleTask != null) hotbarTitleTask.cancel();
        reloadables.clear();
    }

    private <T extends Reloadable> T registerReloadable(T r) {
        reloadables.add(r);
        return r;
    }

    private void scheduleChatMessages() {
        if (messageWorker == null) return;
        if (messageTask != null) messageTask.cancel();
        messageTask = server.getScheduler().buildTask(this, messageWorker).repeat(Duration.ofSeconds(messageInterval)).schedule();
    }

    public void loadConfig() throws Throwable {
        Files.createDirectories(dataDirectory);
        Path configFile = dataDirectory.resolve("config.yml");
        if (Files.notExists(configFile)) {
            try (InputStream is = getClass().getClassLoader().getResourceAsStream("config.yml")) {
                if (is == null) throw new NullPointerException("Missing resource config.yml");
                Files.copy(is, configFile);
            }
        }
        config = YamlConfigurationLoader.builder().path(configFile).build().load();
    }

    @Override
    public void reloadConfig() {
        String mainServerName = getConfig().node("main-server").getString();
        String queueServerName = getConfig().node("queue-server").getString();

        RegisteredServer previousMainServer = mainServer;
        mainServer = mainServerName == null ? null : getServer().getServer(mainServerName).orElse(null);
        if (previousMainServer != mainServer) {
            mainServerOnline = false;
            mainServerHasSlot = false;
            mainServerOnlineCount = 0;
        }
        queueServer = queueServerName == null ? null : getServer().getServer(queueServerName).orElse(null);
        if (mainServer == null) getLogger().atError().log("{} is not a valid server, please ensure that the server name in the lvq configuration file matches the one in velocity.toml", mainServerName);
        if (queueServer == null) getLogger().atError().log("{} is not a valid server, please ensure that the server name in the lvq configuration file matches the one in velocity.toml", queueServerName);
        maxSlots = getConfig().node("main-server-slots").getInt();
        alwaysQueue = getConfig().node("always-queue").getBoolean(false);
        requeueOnMainKick = getConfig().node("requeue-on-main-kick").getBoolean(true);
        transfersPerSecond = Math.max(1, getConfig().node("transfers-per-second").getInt(3));
        int previousInterval = messageInterval;
        messageInterval = Math.max(1, getConfig().node("messages", "queue-position-chat-interval").getInt(10));
        if (previousInterval != 0 && previousInterval != messageInterval) scheduleChatMessages();
    }

    public void showPositionMessage(Player player) {
        if (messageWorker != null) messageWorker.showPosition(player);
    }

    public void showConnectingMessage(Player player) {
        if (messageWorker != null) messageWorker.showConnecting(player);
    }

    public String getServerDownMessage() {
        return getConfig().node("messages", "server-down")
                .getString("&c8b8t is down. The queue is paused until the server comes back online.");
    }

    public boolean doesServerHaveSlot() {
        return mainServerOnline && mainServerHasSlot;
    }

    /**
     * Free slots on the main server, using the larger of the last ping's player count and the
     * players this proxy already has connected there, so a stale ping cannot over-admit.
     */
    public int getFreeSlots() {
        if (!mainServerOnline) return 0;
        RegisteredServer target = mainServer;
        int local = target == null ? 0 : target.getPlayersConnected().size();
        return Math.max(0, maxSlots - Math.max(mainServerOnlineCount, local));
    }

    // Poll from the queue worker, including when nobody is waiting. Event listeners only
    // read the cached status so a dead backend cannot block a player's login.
    public void refreshMainServerStatus() {
        RegisteredServer target = mainServer;
        ServerPing ping = null;
        try {
            if (target != null) ping = target.ping().get(PING_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // A failed or timed-out ping means transfers must wait for the next poll.
        }
        applyStatus(target, ping);
    }

    /** Non-blocking status refresh, safe to call from connection callbacks on network threads. */
    public void refreshMainServerStatusAsync() {
        RegisteredServer target = mainServer;
        if (target == null) return;
        try {
            target.ping().orTimeout(PING_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .whenComplete((ping, error) -> applyStatus(target, error == null ? ping : null));
        } catch (Throwable t) {
            applyStatus(target, null);
        }
    }

    private synchronized void applyStatus(RegisteredServer target, ServerPing ping) {
        if (target != mainServer) return;
        boolean online = ping != null;
        int count = ping == null ? 0 : ping.getPlayers().map(ServerPing.Players::getOnline).orElse(maxSlots);
        boolean wasOnline = mainServerOnline;
        mainServerOnlineCount = count;
        mainServerHasSlot = online && ping.getPlayers().isPresent() && count < maxSlots;
        mainServerOnline = online;
        if (wasOnline && !online) {
            getLogger().atWarn().log("The main server is offline; queue transfers are paused");
        } else if (!wasOnline && online) {
            getLogger().atInfo().log("The main server is online; queue transfers will resume when a slot is available");
        }
    }
}
