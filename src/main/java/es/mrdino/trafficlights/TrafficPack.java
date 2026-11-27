package es.mrdino.trafficlights;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.logging.Level;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

final class TrafficPack implements Listener, AutoCloseable {
    private static final String FILE = "traffic-lights-pack.zip";
    private static final UUID ID = UUID.nameUUIDFromBytes("es.mrdino.trafficlights:pack".getBytes(StandardCharsets.UTF_8));

    private final JavaPlugin plugin;
    private final Messages messages;
    private final Set<UUID> loaded = new HashSet<>();
    private HttpServer server;
    private ResourcePackRequest request;
    private Plugin nexo;
    private Consumer<Player> viewChanged = player -> {};

    TrafficPack(JavaPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    void start() {
        var config = plugin.getConfig();
        if (!config.contains("resource-pack", true)) {
            var defaults = config.getDefaults().getConfigurationSection("resource-pack");
            var section = config.createSection("resource-pack", defaults.getValues(false));
            for (String key : defaults.getKeys(false)) section.setComments(key, defaults.getComments(key));
            plugin.saveConfig();
        }
        if (!config.getBoolean("resource-pack.enabled", true)) return;
        try (var resource = plugin.getResource(FILE)) {
            if (resource == null) throw new IOException("The Traffic Lights resource pack is missing from the JAR.");
            byte[] pack = resource.readAllBytes();
            Plugin detected = plugin.getServer().getPluginManager().getPlugin("Nexo");
            if (config.getBoolean("resource-pack.use-nexo", true) && detected != null && detected.isEnabled()) {
                try {
                    installNexo(detected, pack);
                    return;
                } catch (IOException error) {
                    plugin.getLogger().log(Level.WARNING, "Could not register the Traffic Lights pack with Nexo. Using standalone delivery.", error);
                }
            }
            host(pack);
        } catch (IOException | IllegalArgumentException error) {
            plugin.getLogger().log(Level.WARNING, "Could not start Traffic Lights resource-pack delivery.", error);
        }
    }

    private void host(byte[] pack) throws IOException {
        var config = plugin.getConfig();
        String publicHost = config.getString("resource-pack.public-address", "localhost").strip();
        String bind = config.getString("resource-pack.bind-address", "0.0.0.0").strip();
        int port = config.getInt("resource-pack.port", 8254);
        int publicPort = config.getInt("resource-pack.public-port", 0);
        if (publicHost.isBlank() || publicHost.equals("0.0.0.0") || publicHost.equals("::") || publicHost.equals("[::]")) {
            throw new IllegalArgumentException("resource-pack.public-address must be a public IP or hostname, or localhost for local testing.");
        }
        if (port < 1 || port > 65535 || publicPort < 0 || publicPort > 65535) {
            throw new IllegalArgumentException("Resource-pack ports must be valid TCP ports.");
        }
        String hash = sha1(pack);
        String path = "/traffic-lights/" + hash + ".zip";
        URI url;
        try {
            url = new URI("http", null, publicHost, publicPort == 0 ? port : publicPort, path, null, null);
        } catch (URISyntaxException error) {
            throw new IllegalArgumentException("Use only the IP or hostname in resource-pack.public-address.", error);
        }
        if (url.getHost() == null) throw new IllegalArgumentException("Invalid resource-pack.public-address.");
        ResourcePackRequest delivery = ResourcePackRequest.resourcePackRequest()
            .packs(ResourcePackInfo.resourcePackInfo(ID, url, hash))
            .required(config.getBoolean("resource-pack.required", false))
            .prompt(Component.text(messages.text("pack.prompt", java.util.Map.of())))
            .build();
        server = HttpServer.create(new InetSocketAddress(bind, port), 16);
        server.createContext(path, exchange -> sendPack(exchange, path, pack));
        server.start();
        request = delivery;
        plugin.getLogger().info("Traffic Lights resource pack available at " + url);
        plugin.getServer().getOnlinePlayers().forEach(this::send);
    }

    private static void sendPack(HttpExchange exchange, String path, byte[] pack) throws IOException {
        try (exchange) {
            if (!exchange.getRequestURI().getPath().equals(path)) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            String method = exchange.getRequestMethod();
            if (!method.equals("GET") && !method.equals("HEAD")) {
                exchange.getResponseHeaders().set("Allow", "GET, HEAD");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "application/zip");
            exchange.getResponseHeaders().set("Cache-Control", "public, max-age=31536000, immutable");
            if (method.equals("HEAD")) {
                exchange.getResponseHeaders().set("Content-Length", Integer.toString(pack.length));
                exchange.sendResponseHeaders(200, -1);
            } else {
                exchange.sendResponseHeaders(200, pack.length);
                exchange.getResponseBody().write(pack);
            }
        }
    }

    private void installNexo(Plugin detected, byte[] pack) throws IOException {
        Path directory = detected.getDataFolder().toPath().resolve("pack/external_packs");
        Files.createDirectories(directory);
        Path target = directory.resolve(FILE);
        boolean changed = !Files.isRegularFile(target) || Files.size(target) != pack.length
            || !Arrays.equals(Files.readAllBytes(target), pack);
        if (changed) {
            Path temporary = Files.createTempFile(directory, ".traffic-lights-", ".tmp");
            try {
                Files.write(temporary, pack);
                try {
                    Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException error) {
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        nexo = detected;
        plugin.getLogger().info("Traffic Lights pack registered with Nexo at " + target);
        if (changed) reloadNexo(detected);
    }

    private void reloadNexo(Plugin detected) {
        Runnable reload = () -> {
            if (!detected.isEnabled()) return;
            var server = plugin.getServer();
            if (server.dispatchCommand(server.getConsoleSender(), "nexo:nexo reload pack")
                || server.dispatchCommand(server.getConsoleSender(), "nexo reload pack")) {
                plugin.getLogger().info("Requested Nexo resource-pack compilation.");
            } else {
                plugin.getLogger().warning("Nexo did not accept the pack reload command. The external pack is registered for its next generation.");
            }
        };
        try {
            Object generator = detected.getClass().getMethod("packGenerator").invoke(detected);
            Object future = generator == null ? null : generator.getClass().getMethod("getPackGenFuture").invoke(generator);
            if (future instanceof CompletionStage<?> generation) {
                generation.whenComplete((value, failure) -> {
                    if (plugin.isEnabled()) plugin.getServer().getScheduler().runTask(plugin, reload);
                });
                return;
            }
        } catch (ReflectiveOperationException | LinkageError ignored) {
            // Older Nexo versions can use the documented reload command directly.
        }
        plugin.getServer().getScheduler().runTask(plugin, reload);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) { send(event.getPlayer()); }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { loaded.remove(event.getPlayer().getUniqueId()); }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent event) {
        if (!event.getID().equals(nexo == null ? ID : nexoPackId())) return;
        UUID player = event.getPlayer().getUniqueId();
        boolean changed = switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> loaded.add(player);
            case ACCEPTED, DOWNLOADED -> false;
            default -> loaded.remove(player);
        };
        if (changed) viewChanged.accept(event.getPlayer());
    }

    boolean hasPack(Player player) { return loaded.contains(player.getUniqueId()); }
    boolean active() { return request != null || nexo != null; }
    void onViewChanged(Consumer<Player> listener) { viewChanged = listener; }

    private UUID nexoPackId() {
        try {
            Object packServer = nexo.getClass().getMethod("packServer").invoke(nexo);
            if (packServer == null) return null;
            Object info = packServer.getClass().getMethod("packInfo").invoke(packServer);
            return info instanceof ResourcePackInfo resource ? resource.id() : null;
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    private void send(Player player) {
        if (request != null) player.sendResourcePacks(request);
    }

    private static String sha1(byte[] contents) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(contents));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-1 is unavailable.", error);
        }
    }

    @Override
    public void close() {
        if (server != null) server.stop(0);
        if (request != null) plugin.getServer().getOnlinePlayers().forEach(player -> player.removeResourcePacks(ID));
        loaded.clear();
    }
}
