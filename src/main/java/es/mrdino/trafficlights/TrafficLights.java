package es.mrdino.trafficlights;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.util.Map;
import java.util.logging.Level;
import org.bukkit.plugin.java.JavaPlugin;

public final class TrafficLights extends JavaPlugin {
    private TrafficDisplays displays;
    private TrafficPack pack;
    private TrafficEditor editor;
    private PoleCollision collision;

    @Override
    public void onEnable() {
        Messages messages;
        try {
            ManagedYaml.sync(this, "config.yml");
            reloadConfig();
            messages = new Messages(this, getConfig().getString("language", "en_us"));
        } catch (IOException | RuntimeException error) {
            getLogger().log(Level.SEVERE, "Could not load Traffic Lights configuration or translations", error);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        TrafficService service;
        try {
            service = new TrafficService(getDataFolder().toPath().resolve("traffic.json"));
        } catch (IOException | RuntimeException error) {
            getLogger().log(Level.SEVERE, "Could not load saved traffic data", error);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        pack = new TrafficPack(this, messages);
        getServer().getPluginManager().registerEvents(pack, this);
        pack.start();
        collision = new PoleCollision(this, service);
        displays = new TrafficDisplays(this, service, pack);
        pack.onViewChanged(displays::refreshVisibility);
        getServer().getPluginManager().registerEvents(displays, this);
        displays.start();
        editor = new TrafficEditor(this, service, displays, messages, pack, collision);
        var commands = new TrafficCommands(service, displays, editor, messages, collision);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
            event -> event.registrar().register("traffic", "Manage traffic signals and controllers", commands));
        getServer().getPluginManager().registerEvents(commands, this);
        getServer().getScheduler().runTaskTimer(this, () -> {
            service.tick();
            displays.tick();
            collision.tick();
        }, 1, 1);
        getServer().getScheduler().runTaskTimer(this, displays::sampleFaultInputs, 1, 4);
        getLogger().info(messages.text("plugin.ready", Map.of("version", getPluginMeta().getVersion())));
    }

    @Override
    public void onDisable() {
        if (editor != null) editor.close();
        if (pack != null) pack.close();
        if (displays != null) displays.close();
        if (collision != null) collision.close();
    }
}
