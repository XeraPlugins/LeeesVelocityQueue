package me.txmc.lvq;

import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import com.velocitypowered.api.proxy.server.ServerPing;
import me.txmc.lvq.listeners.DisconnectListener;
import me.txmc.lvq.listeners.PreConnectListener;
import me.txmc.lvq.util.Localization;
import me.txmc.lvq.workers.MessageWorker;
import me.txmc.lvq.workers.QueueWorker;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static me.txmc.lvq.util.MessageUtil.translateChars;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ServerOutageTest {
    private static final String SERVER_DOWN = "&c8b8t is down. The queue is temporarily paused";
    private Main plugin;
    private RegisteredServer mainServer;
    private RegisteredServer queueServer;
    private ProxyServer proxy;
    private CommentedConfigurationNode config;
    private PlayerQueue normalQueue;
    private PlayerQueue priorityQueue;
    private QueueWorker worker;
    private final List<Player> waiting = new ArrayList<>();
    private final List<Player> onMain = new ArrayList<>();
    private final Map<UUID, Player> players = new HashMap<>();

    @TempDir
    Path dataDirectory;

    /** English text from the bundled language file (mock players have no locale, so they get English). */
    private static String en(String key) {
        return Localization.get(null, key);
    }

    @AfterEach
    void resetLanguages() {
        Localization.reset();
    }

    @BeforeEach
    void setUp() throws Exception {
        Localization.reset();
        plugin = mock(Main.class);
        mainServer = mock(RegisteredServer.class);
        queueServer = mock(RegisteredServer.class);
        proxy = mock(ProxyServer.class);
        normalQueue = new PlayerQueue();
        priorityQueue = new PlayerQueue();
        config = YamlConfigurationLoader.builder().path(Path.of("src/main/resources/config.yml")).build().load();
        config.node("queue-grace-ms").set(0);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getMainServer()).thenReturn(mainServer);
        when(plugin.getQueueServer()).thenReturn(queueServer);
        when(plugin.getServer()).thenReturn(proxy);
        when(plugin.getNormalQueue()).thenReturn(normalQueue);
        when(plugin.getPrioQueue()).thenReturn(priorityQueue);
        when(plugin.getServerFullSent()).thenReturn(java.util.concurrent.ConcurrentHashMap.newKeySet());
        when(plugin.getLogger()).thenReturn(mock(Logger.class, RETURNS_DEEP_STUBS));
        when(plugin.isMainServerOnline()).thenCallRealMethod();
        when(plugin.doesServerHaveSlot()).thenCallRealMethod();
        doCallRealMethod().when(plugin).refreshMainServerStatus();
        doCallRealMethod().when(plugin).refreshMainServerStatusAsync();
        when(plugin.getFreeSlots()).thenCallRealMethod();
        when(plugin.getTransfersPerSecond()).thenCallRealMethod();
        setField("mainServer", mainServer);
        setField("maxSlots", 400);
        setField("transfersPerSecond", 3);
        when(mainServer.getServerInfo()).thenReturn(new ServerInfo("8b8t", new InetSocketAddress("localhost", 25566)));
        when(queueServer.getServerInfo()).thenReturn(new ServerInfo("queue", new InetSocketAddress("localhost", 25567)));
        when(queueServer.getPlayersConnected()).thenAnswer(invocation -> new ArrayList<>(waiting));
        when(mainServer.getPlayersConnected()).thenAnswer(invocation -> new ArrayList<>(onMain));
        when(proxy.getPlayer(any(UUID.class))).thenAnswer(invocation -> Optional.ofNullable(players.get(invocation.getArgument(0))));
        offline();
        worker = new QueueWorker(plugin);
        when(plugin.getQueueWorker()).thenReturn(worker);
    }

    @Test
    void distinguishesOfflineFullAndAvailableServers() {
        plugin.refreshMainServerStatus();
        assertFalse(plugin.isMainServerOnline());
        assertFalse(plugin.doesServerHaveSlot());
        online(400);
        plugin.refreshMainServerStatus();
        assertTrue(plugin.isMainServerOnline());
        assertFalse(plugin.doesServerHaveSlot());
        online(399);
        plugin.refreshMainServerStatus();
        assertTrue(plugin.isMainServerOnline());
        assertTrue(plugin.doesServerHaveSlot());
        offline();
        plugin.refreshMainServerStatus();
        assertFalse(plugin.isMainServerOnline());
        assertFalse(plugin.doesServerHaveSlot());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pingTimeoutPausesTransfers() throws Exception {
        online(0);
        plugin.refreshMainServerStatus();
        CompletableFuture<ServerPing> stalledPing = mock(CompletableFuture.class);
        when(stalledPing.get(3, TimeUnit.SECONDS)).thenThrow(new TimeoutException());
        when(mainServer.ping()).thenReturn(stalledPing);
        plugin.refreshMainServerStatus();
        assertFalse(plugin.isMainServerOnline());
        assertFalse(plugin.doesServerHaveSlot());
    }

    @Test
    void pingWithoutPlayerCountsIsOnlineButCannotAdvanceRegularPlayers() {
        when(mainServer.ping()).thenReturn(CompletableFuture.completedFuture(new ServerPing(
                new ServerPing.Version(0, "test"), null, Component.empty(), null)));
        plugin.refreshMainServerStatus();
        assertTrue(plugin.isMainServerOnline());
        assertFalse(plugin.doesServerHaveSlot());
    }

    @Test
    void outagePreservesBothQueuesAndKeepsTheNormalTablist() throws Exception {
        Player first = player(false, false);
        Player second = player(false, false);
        Player priority = player(true, false);
        normalQueue.addToQueue(first.getUniqueId());
        normalQueue.addToQueue(second.getUniqueId());
        priorityQueue.addToQueue(priority.getUniqueId());
        worker.run();
        worker.run();
        assertEquals(List.of(first.getUniqueId(), second.getUniqueId()), normalQueue.getUUIDsInQueue());
        assertEquals(List.of(priority.getUniqueId()), priorityQueue.getUUIDsInQueue());
        for (Player player : List.of(first, second, priority)) {
            verify(player, never()).createConnectionRequest(mainServer);
            verify(player, never()).sendMessage(translateChars(SERVER_DOWN));
            verify(player, never()).showTitle(any());
        }
        verify(first, times(2)).sendPlayerListHeaderAndFooter(normalHeader(1), any());
    }

    @Test
    void playersJoiningDuringAnOutageWaitAndAutomaticallyTransferOnRecovery() {
        Player normal = player(false, false);
        Player priority = player(true, false);
        worker.run();
        assertTrue(normalQueue.isInQueue(normal.getUniqueId()));
        assertTrue(priorityQueue.isInQueue(priority.getUniqueId()));
        online(0);
        worker.run();
        verify(priority).createConnectionRequest(mainServer);
        verify(normal).createConnectionRequest(mainServer);
        assertEquals(0, normalQueue.queueLength());
        assertEquals(0, priorityQueue.queueLength());
    }

    @Test
    void reachableFullServerUsesFullMessageAndDoesNotAdvance() {
        Player player = player(false, false);
        online(400);
        worker.run();
        verify(player).sendMessage(translateChars(en("server-full")));
        verify(player, never()).sendMessage(translateChars(SERVER_DOWN));
        verify(player, never()).createConnectionRequest(mainServer);
        assertTrue(normalQueue.isInQueue(player.getUniqueId()));
    }

    @Test
    void failedTransferPausesBothQueuesAsSoonAsBackendGoesOffline() {
        Player priority = player(true, false);
        Player normal = player(false, false);
        priorityQueue.addToQueue(priority.getUniqueId());
        normalQueue.addToQueue(normal.getUniqueId());
        online(0);
        ConnectionRequestBuilder request = priority.createConnectionRequest(mainServer);
        doAnswer(invocation -> {
            offline();
            return CompletableFuture.failedFuture(new IllegalStateException("Server stopped"));
        }).when(request).connect();
        clearInvocations(priority);
        worker.run();
        assertFalse(plugin.isMainServerOnline());
        assertTrue(priorityQueue.isInQueue(priority.getUniqueId()));
        assertTrue(normalQueue.isInQueue(normal.getUniqueId()));
        verify(normal, never()).createConnectionRequest(mainServer);
        worker.run();
        verify(priority, times(1)).createConnectionRequest(mainServer);
    }

    @Test
    void bypassPlayersWaitOfflineAndResumeEvenWhenServerIsFull() {
        Player bypass = player(false, true);
        worker.run();
        verify(bypass, never()).createConnectionRequest(mainServer);
        online(400);
        worker.run();
        verify(bypass).createConnectionRequest(mainServer);
    }

    @Test
    void preConnectQueuesRegularPlayersWhileOffline() {
        Player player = player(false, false);
        when(player.getCurrentServer()).thenReturn(Optional.empty());
        ServerPreConnectEvent event = new ServerPreConnectEvent(player, mainServer);
        new PreConnectListener(plugin).onPreConnect(event);
        assertEquals(Optional.of(queueServer), event.getResult().getServer());
    }

    @Test
    void unqueuedPlayerAlreadyOnQueueServerCannotConnectToOfflineMainServer() {
        Player player = player(false, false);
        ServerPreConnectEvent event = new ServerPreConnectEvent(player, mainServer);
        new PreConnectListener(plugin).onPreConnect(event);
        assertFalse(event.getResult().isAllowed());
        assertTrue(normalQueue.isInQueue(player.getUniqueId()));
    }

    @Test
    void periodicChatAddsTheOfflineMessageWhileMainIsDown() {
        Player player = player(false, false);
        normalQueue.addToQueue(player.getUniqueId());
        plugin.getServerFullSent().add(player.getUniqueId());
        MessageWorker messages = new MessageWorker(plugin);
        Component position = translateChars(String.format(en("queue-position"), 1));
        messages.run();
        verify(player).sendMessage(position);
        verify(player).sendMessage(translateChars(SERVER_DOWN));
        online(400);
        plugin.refreshMainServerStatus();
        clearInvocations(player);
        messages.run();
        verify(player).sendMessage(position);
        verify(player, never()).sendMessage(translateChars(SERVER_DOWN));
    }

    @Test
    void offlineMessageIsSentEvenWhenPositionChatIsOffAndCanBeDisabled() throws Exception {
        Player player = player(false, false);
        normalQueue.addToQueue(player.getUniqueId());
        plugin.getServerFullSent().add(player.getUniqueId());
        config.node("messages", "queue-position-chat-enabled").set(false);
        new MessageWorker(plugin).run();
        verify(player).sendMessage(translateChars(SERVER_DOWN));
        writeLanguageFile("en", "server-down: \"\"\n");
        clearInvocations(player);
        new MessageWorker(plugin).run();
        verify(player, never()).sendMessage(any(Component.class));
    }

    @Test
    void editedLanguageFileMissingAMessageFallsBackToTheBuiltInText() throws Exception {
        writeLanguageFile("en", "queue-position: \"&6Custom position: &l%d\"\n");
        Player player = player(false, false);
        normalQueue.addToQueue(player.getUniqueId());
        plugin.getServerFullSent().add(player.getUniqueId());
        new MessageWorker(plugin).run();
        verify(player).sendMessage(translateChars("&6Custom position: &l1"));
        verify(player).sendMessage(translateChars(SERVER_DOWN));
    }

    @Test
    void playersSeeTheirOwnLanguageAndUnsupportedLanguagesFallBackToEnglish() {
        Player spanish = player(false, false);
        when(spanish.getEffectiveLocale()).thenReturn(Locale.forLanguageTag("es-MX"));
        Player german = player(false, false);
        when(german.getEffectiveLocale()).thenReturn(Locale.GERMAN);
        Player swedish = player(false, false);
        when(swedish.getEffectiveLocale()).thenReturn(Locale.forLanguageTag("sv-SE"));
        online(400);
        worker.run();
        verify(spanish).sendMessage(translateChars("&r&68b8t está lleno"));
        verify(german).sendMessage(translateChars("&r&68b8t ist voll"));
        verify(swedish).sendMessage(translateChars(en("server-full")));
    }

    @Test
    void traditionalChineseIsPickedByRegion() {
        Player taiwan = mock(Player.class);
        when(taiwan.getEffectiveLocale()).thenReturn(Locale.TRADITIONAL_CHINESE);
        Player china = mock(Player.class);
        when(china.getEffectiveLocale()).thenReturn(Locale.SIMPLIFIED_CHINESE);
        assertEquals("&r&68b8t 已滿", Localization.get(taiwan, "server-full"));
        assertEquals("&r&68b8t 已满", Localization.get(china, "server-full"));
    }

    @Test
    void everyBundledLanguageIsUsedForItsPlayers() {
        for (String lang : Localization.LANGUAGES) {
            if (lang.equals("en")) continue;
            Player player = mock(Player.class);
            when(player.getEffectiveLocale()).thenReturn(Locale.forLanguageTag(lang.replace('_', '-')));
            assertNotEquals(en("queue-end"), Localization.get(player, "queue-end"), lang + " falls back to English");
        }
    }

    @Test
    void everyBundledLanguageHasEveryMessage() {
        for (String lang : Localization.LANGUAGES) {
            Player player = mock(Player.class);
            when(player.getEffectiveLocale()).thenReturn(Locale.forLanguageTag(lang.replace('_', '-')));
            for (String key : List.of("queue-position", "queue-position-hotbar", "queue-position-title",
                    "server-full", "server-down", "queue-end")) {
                assertNotNull(Localization.get(player, key), lang + " is missing " + key);
            }
            assertEquals(7, Localization.getList(player, "tablist", "header").size(), lang + " tab list header");
            assertFalse(Localization.getList(player, "tablist", "normal-queue-footer").isEmpty(), lang + " footer");
        }
    }

    /** Writes an edited language file into the plugin folder and loads it, like a server owner editing it. */
    private void writeLanguageFile(String lang, String content) throws Exception {
        Path dir = dataDirectory.resolve("Localization");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(lang + ".yml"), content);
        Localization.load(dataDirectory, null);
    }

    @Test
    void outageDoesNotChangeTitleOrHotbar() throws Exception {
        config.node("messages", "queue-position-title-enabled").set(true);
        config.node("messages", "queue-position-hotbar-enabled").set(true);
        Player player = player(false, false);
        normalQueue.addToQueue(player.getUniqueId());
        new MessageWorker(plugin).refreshAll();
        Component position = translateChars(String.format(en("queue-position-title"), 1));
        verify(player).showTitle(argThat(title -> title.title().equals(position)));
        verify(player).sendActionBar(translateChars(String.format(en("queue-position-hotbar"), 1)));
    }


    @Test
    void playerWhoCannotJoinDoesNotBlockThoseBehindThem() {
        Player stuck = player(false, false);
        Player next = player(false, false);
        normalQueue.addToQueue(stuck.getUniqueId());
        normalQueue.addToQueue(next.getUniqueId());
        online(0);
        rejectConnections(stuck);
        worker.run();
        verify(stuck).createConnectionRequest(mainServer);
        verify(next).createConnectionRequest(mainServer);
        assertTrue(normalQueue.isInQueue(stuck.getUniqueId()));
        assertFalse(normalQueue.isInQueue(next.getUniqueId()));
    }

    @Test
    void severalPlayersMoveEachTickUpToTheConfiguredLimit() {
        List<Player> queued = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Player player = player(false, false);
            normalQueue.addToQueue(player.getUniqueId());
            queued.add(player);
        }
        online(0);
        worker.run();
        assertEquals(List.of(queued.get(3).getUniqueId(), queued.get(4).getUniqueId()), normalQueue.getUUIDsInQueue());
    }

    @Test
    void transfersNeverExceedFreeSlots() {
        for (int i = 0; i < 5; i++) normalQueue.addToQueue(player(false, false).getUniqueId());
        online(399);
        worker.run();
        assertEquals(4, normalQueue.queueLength());
    }

    @Test
    void priorityPlayersUseFreeSlotsFirst() {
        Player normal = player(false, false);
        Player priority = player(true, false);
        normalQueue.addToQueue(normal.getUniqueId());
        priorityQueue.addToQueue(priority.getUniqueId());
        online(399);
        worker.run();
        verify(priority).createConnectionRequest(mainServer);
        verify(normal, never()).createConnectionRequest(mainServer);
    }

    @Test
    void playerStillConnectingToQueueServerKeepsTheirPlace() {
        Player connecting = player(false, false);
        Player behind = player(false, false);
        when(connecting.getCurrentServer()).thenReturn(Optional.empty());
        waiting.remove(connecting);
        normalQueue.addToQueue(connecting.getUniqueId());
        normalQueue.addToQueue(behind.getUniqueId());
        worker.run();
        assertEquals(List.of(connecting.getUniqueId(), behind.getUniqueId()), normalQueue.getUUIDsInQueue());
    }

    @Test
    void processingErrorKeepsPlayerQueued() {
        Player player = player(false, false);
        normalQueue.addToQueue(player.getUniqueId());
        doThrow(new RuntimeException("boom")).when(player).sendMessage(any(Component.class));
        worker.run();
        assertTrue(normalQueue.isInQueue(player.getUniqueId()));
    }

    @Test
    void connectingMessageIsShownOnTitleAndHotbarWhenEnabled() {
        Player player = player(false, false);
        MessageWorker messages = new MessageWorker(plugin);
        messages.showConnecting(player);
        Component connecting = translateChars(en("queue-end"));
        verify(player).sendActionBar(connecting);
        verify(player).showTitle(argThat(title -> title.title().equals(connecting)));
    }

    @Test
    void connectingTitleAndHotbarCanBeTurnedOff() throws Exception {
        config.node("messages", "queue-end-title-enabled").set(false);
        config.node("messages", "queue-end-hotbar-enabled").set(false);
        Player player = player(false, false);
        new MessageWorker(plugin).showConnecting(player);
        verify(player, never()).sendActionBar(any(Component.class));
        verify(player, never()).showTitle(any());
    }

    @Test
    void transferShowsConnectingMessage() {
        Player player = player(false, false);
        normalQueue.addToQueue(player.getUniqueId());
        online(0);
        worker.run();
        verify(plugin).showConnectingMessage(player);
    }

    @Test
    void playersLeftOnADeadMainServerAreQueuedAndSentToTheQueueServer() throws Exception {
        config.node("main-down-move-delay-seconds").set(0);
        worker.reloadConfig();
        Player normal = onMainServer(false, false);
        Player priority = onMainServer(true, false);
        Player bypass = onMainServer(false, true);
        worker.run();
        assertTrue(normalQueue.isInQueue(normal.getUniqueId()));
        assertTrue(priorityQueue.isInQueue(priority.getUniqueId()));
        assertFalse(normalQueue.isInQueue(bypass.getUniqueId()) || priorityQueue.isInQueue(bypass.getUniqueId()));
        for (Player player : List.of(normal, priority, bypass)) {
            verify(player).createConnectionRequest(queueServer);
        }
        worker.run();
        verify(normal, times(1)).createConnectionRequest(queueServer);
    }

    @Test
    void playersAreNotMovedBeforeTheDelayOrWhenDisabled() throws Exception {
        Player normal = onMainServer(false, false);
        worker.run();
        verify(normal, never()).createConnectionRequest(queueServer);
        config.node("main-down-move-delay-seconds").set(0);
        config.node("queue-on-main-down").set(false);
        worker.reloadConfig();
        worker.run();
        verify(normal, never()).createConnectionRequest(queueServer);
        assertFalse(normalQueue.isInQueue(normal.getUniqueId()));
    }

    @Test
    void playersOnAHealthyMainServerStayPut() throws Exception {
        config.node("main-down-move-delay-seconds").set(0);
        worker.reloadConfig();
        online(10);
        Player normal = onMainServer(false, false);
        worker.run();
        verify(normal, never()).createConnectionRequest(queueServer);
    }

    @Test
    void kickFromMainRequeuesAndRedirectsEveryoneToTheQueueServer() {
        when(plugin.isRequeueOnMainKick()).thenReturn(true);
        DisconnectListener listener = new DisconnectListener(plugin);
        Player normal = onMainServer(false, false);
        Player bypass = onMainServer(false, true);
        for (Player player : List.of(normal, bypass)) {
            KickedFromServerEvent event = new KickedFromServerEvent(player, mainServer, Component.text("Server closed"), false,
                    KickedFromServerEvent.DisconnectPlayer.create(Component.text("Server closed")));
            listener.onKick(event);
            assertInstanceOf(KickedFromServerEvent.RedirectPlayer.class, event.getResult());
            assertEquals(queueServer, ((KickedFromServerEvent.RedirectPlayer) event.getResult()).getServer());
        }
        assertTrue(normalQueue.isInQueue(normal.getUniqueId()));
        assertFalse(normalQueue.isInQueue(bypass.getUniqueId()));
    }

    private Player onMainServer(boolean priority, boolean bypass) {
        Player player = player(priority, bypass);
        waiting.remove(player);
        ServerConnection connection = mock(ServerConnection.class);
        when(connection.getServerInfo()).thenAnswer(invocation -> mainServer.getServerInfo());
        when(player.getCurrentServer()).thenReturn(Optional.of(connection));
        onMain.add(player);
        ConnectionRequestBuilder request = mock(ConnectionRequestBuilder.class);
        ConnectionRequestBuilder.Result result = mock(ConnectionRequestBuilder.Result.class);
        when(result.getStatus()).thenReturn(ConnectionRequestBuilder.Status.SUCCESS);
        when(request.connect()).thenAnswer(invocation -> {
            onMain.remove(player);
            waiting.add(player);
            when(connection.getServerInfo()).thenAnswer(ignored -> queueServer.getServerInfo());
            return CompletableFuture.completedFuture(result);
        });
        when(player.createConnectionRequest(queueServer)).thenReturn(request);
        clearInvocations(player);
        return player;
    }

    private void rejectConnections(Player player) {
        ConnectionRequestBuilder.Result result = mock(ConnectionRequestBuilder.Result.class);
        when(result.getStatus()).thenReturn(ConnectionRequestBuilder.Status.SERVER_DISCONNECTED);
        when(result.getReasonComponent()).thenReturn(Optional.of(Component.text("You are banned")));
        ConnectionRequestBuilder request = player.createConnectionRequest(mainServer);
        doReturn(CompletableFuture.completedFuture(result)).when(request).connect();
        clearInvocations(player);
    }

    private Component normalHeader(int position) throws Exception {
        // The normal queue header (with the position filled in) is shown even while main is down.
        return argThat(component -> component != null && net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                .plainText().serialize(component).contains("Position in queue: " + position));
    }

    private void offline() {
        when(mainServer.ping()).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Connection refused")));
    }

    private void online(int count) {
        ServerPing ping = new ServerPing(new ServerPing.Version(0, "test"),
                new ServerPing.Players(count, 400, List.of()), Component.empty(), null);
        when(mainServer.ping()).thenReturn(CompletableFuture.completedFuture(ping));
    }

    private Player player(boolean priority, boolean bypass) {
        Player player = mock(Player.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getUsername()).thenReturn(uuid.toString());
        when(player.isActive()).thenReturn(true);
        when(player.hasPermission("lvq.priority")).thenReturn(priority);
        when(player.hasPermission("lvq.bypass")).thenReturn(bypass);
        ServerConnection connection = mock(ServerConnection.class);
        when(connection.getServerInfo()).thenAnswer(invocation -> queueServer.getServerInfo());
        when(player.getCurrentServer()).thenReturn(Optional.of(connection));
        ConnectionRequestBuilder request = mock(ConnectionRequestBuilder.class);
        when(player.createConnectionRequest(mainServer)).thenReturn(request);
        ConnectionRequestBuilder.Result result = mock(ConnectionRequestBuilder.Result.class);
        when(result.getStatus()).thenReturn(ConnectionRequestBuilder.Status.SUCCESS);
        when(request.connect()).thenAnswer(invocation -> {
            waiting.remove(player);
            when(connection.getServerInfo()).thenAnswer(ignored -> mainServer.getServerInfo());
            return CompletableFuture.completedFuture(result);
        });
        players.put(uuid, player);
        waiting.add(player);
        clearInvocations(player);
        return player;
    }

    private void setField(String name, Object value) throws Exception {
        Field field = Main.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }
}
