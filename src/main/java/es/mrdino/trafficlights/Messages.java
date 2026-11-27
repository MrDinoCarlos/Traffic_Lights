package es.mrdino.trafficlights;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

final class Messages {

    private static final String DEFAULT_LANGUAGE = "en_us";
    private static final Pattern LANGUAGE_CODE = Pattern.compile("[a-z]{2,3}(?:_[a-z0-9]{2,8})*");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9_.-]+)\\}");

    private final YamlConfiguration english;
    private final YamlConfiguration selected;
    private final YamlConfiguration bundledCaptions;
    private final String language;

    Messages(JavaPlugin plugin, String language) throws IOException {
        english = ManagedYaml.sync(plugin, "lang/en_us.yml");
        YamlConfiguration spanish = ManagedYaml.sync(plugin, "lang/es_es.yml");
        String code = language.strip().toLowerCase(Locale.ROOT).replace('-', '_');
        if (code.equals("es")) {
            code = "es_es";
        }
        selected = switch (code) {
            case DEFAULT_LANGUAGE -> english;
            case "es_es" -> spanish;
            default -> loadCustom(plugin, code);
        };
        this.language = selected == null ? DEFAULT_LANGUAGE : code;
        bundledCaptions = switch (this.language) {
            case DEFAULT_LANGUAGE, "es_es" -> {
                String path = "lang/" + this.language + ".yml";
                yield load(Objects.requireNonNull(plugin.getResource(path), path), path);
            }
            default -> null;
        };
    }

    boolean isSpanish() { return language.equals("es_es"); }

    boolean usesBundledCaption(String key) {
        return bundledCaptions != null && Objects.equals(selectedValue(key), bundledCaptions.getString(key));
    }

    String text(String key, Map<String, String> placeholders) {
        String template = Objects.requireNonNullElse(selectedValue(key), key);
        return PLACEHOLDER.matcher(template).replaceAll(match ->
            Matcher.quoteReplacement(placeholders.getOrDefault(match.group(1), match.group()))
        );
    }

    private String selectedValue(String key) {
        String value = selected == null ? null : selected.getString(key);
        return value == null ? english.getString(key) : value;
    }

    private static YamlConfiguration loadCustom(JavaPlugin plugin, String language) throws IOException {
        if (!LANGUAGE_CODE.matcher(language).matches()) return null;
        Path path = plugin.getDataFolder().toPath().resolve("lang").resolve(language + ".yml");
        if (Files.notExists(path)) return null;
        return load(Files.newInputStream(path), path.toString());
    }

    private static YamlConfiguration load(InputStream source, String path) throws IOException {
        try (var reader = new InputStreamReader(source, StandardCharsets.UTF_8)) {
            YamlConfiguration catalog = new YamlConfiguration();
            catalog.load(reader);
            return catalog;
        } catch (InvalidConfigurationException exception) {
            throw new IOException("Could not load message catalog " + path, exception);
        }
    }
}
