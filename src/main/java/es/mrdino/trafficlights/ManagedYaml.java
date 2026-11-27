package es.mrdino.trafficlights;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.comments.CommentLine;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;

final class ManagedYaml {
    private ManagedYaml() {}

    static YamlConfiguration sync(JavaPlugin plugin, String resourcePath) throws IOException {
        Path relative = Path.of(resourcePath).normalize();
        if (relative.isAbsolute() || relative.startsWith("..")) {
            throw new IOException("Invalid managed YAML resource: " + resourcePath);
        }
        Path folder = plugin.getDataFolder().toPath().toAbsolutePath();
        try (var resource = plugin.getResource(resourcePath)) {
            if (resource == null) throw new IOException("Missing bundled YAML resource: " + resourcePath);
            return sync(folder.resolve(relative), folder.resolve(".bundled-defaults").resolve(relative), resource.readAllBytes());
        }
    }

    static YamlConfiguration sync(Path target, Path snapshot, byte[] bundledDefaults) throws IOException {
        target = writablePath(target);
        snapshot = writablePath(snapshot);
        if (target.equals(snapshot)) throw new IOException("YAML file and its baseline refer to the same path: " + target);
        byte[] installed = readIfPresent(target);
        byte[] prior = readIfPresent(snapshot);
        var defaults = read(bundledDefaults, snapshot);
        var previous = prior == null ? null : read(prior, snapshot).root();
        byte[] result = bundledDefaults;
        if (installed != null) {
            var current = read(installed, target);
            result = installed;
            if (merge(current.root(), previous, defaults.root(), current.sharedNodes())) {
                result = serialize(current.root(), target);
            }
        }
        // Validate what Bukkit will actually read before touching the editable file or its baseline.
        YamlConfiguration configuration = configuration(result, target);
        if (!Arrays.equals(installed, result)) write(target, installed, result);
        if (!Arrays.equals(prior, bundledDefaults)) write(snapshot, prior, bundledDefaults);
        return configuration;
    }

    private record Document(MappingNode root, Set<Node> sharedNodes) {}

    private static Document read(byte[] bytes, Path path) throws IOException {
        try {
            Node parsed = yaml().compose(new StringReader(utf8(bytes)));
            if (parsed == null) parsed = new MappingNode(Tag.MAP, new ArrayList<>(), DumperOptions.FlowStyle.BLOCK);
            if (!(parsed instanceof MappingNode root)) throw new IOException("Expected a YAML mapping in " + path);
            if (root.getTag().equals(Tag.COMMENT)) {
                var empty = new MappingNode(Tag.MAP, new ArrayList<>(), DumperOptions.FlowStyle.BLOCK);
                empty.setBlockComments(root.getBlockComments());
                empty.setEndComments(root.getEndComments());
                root = empty;
            }
            var visited = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
            var active = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
            var shared = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
            inspect(root, visited, active, shared, path);
            return new Document(root, shared);
        } catch (YAMLException error) {
            throw new IOException("Invalid YAML in " + path, error);
        }
    }

    private static void inspect(Node node, Set<Node> visited, Set<Node> active, Set<Node> shared, Path path) throws IOException {
        if (active.contains(node)) throw new IOException("Recursive YAML aliases in " + path);
        if (!visited.add(node)) {
            shared.add(node);
            return;
        }
        active.add(node);
        if (node instanceof MappingNode mapping) {
            var keys = new HashSet<String>();
            for (NodeTuple entry : mapping.getValue()) {
                if (entry.getKeyNode() instanceof ScalarNode scalar && !keys.add(scalar.getValue())) {
                    throw new IOException("Duplicate YAML key " + scalar.getValue() + " in " + path);
                }
                inspect(entry.getKeyNode(), visited, active, shared, path);
                inspect(entry.getValueNode(), visited, active, shared, path);
            }
        } else if (node instanceof SequenceNode sequence) {
            for (Node child : sequence.getValue()) inspect(child, visited, active, shared, path);
        }
        active.remove(node);
    }

    private static boolean merge(MappingNode current, MappingNode previous, MappingNode defaults, Set<Node> shared) {
        if (shared.contains(current)) return false;
        var entries = new ArrayList<>(current.getValue());
        Map<String, Integer> local = keys(current);
        Map<String, Integer> old = keys(previous);
        boolean inherits = current.getValue().stream().anyMatch(entry -> entry.getKeyNode().getTag().equals(Tag.MERGE));
        boolean changed = false;
        for (NodeTuple entry : defaults.getValue()) {
            if (!(entry.getKeyNode() instanceof ScalarNode scalarKey)) continue;
            String key = scalarKey.getValue();
            Integer index = local.get(key);
            if (index == null) {
                if (!inherits) {
                    entries.add(entry);
                    changed = true;
                }
                continue;
            }
            NodeTuple existing = entries.get(index);
            Node value = existing.getValueNode();
            Node next = entry.getValueNode();
            Integer oldIndex = old.get(key);
            Node prior = oldIndex == null ? null : previous.getValue().get(oldIndex).getValueNode();
            if (value instanceof MappingNode present && next instanceof MappingNode proposed
                && present.getValue().stream().noneMatch(pair ->
                    pair.getKeyNode() instanceof ScalarNode scalar && scalar.getValue().equals("=="))) {
                changed |= merge(present, prior instanceof MappingNode baseline ? baseline : null, proposed, shared);
            } else if (!(value instanceof MappingNode) && !(next instanceof MappingNode) && prior != null
                && !shared.contains(value) && value.getNodeId() == next.getNodeId()
                && value.getTag().equals(next.getTag()) && same(value, prior, false) && !same(value, next, false)) {
                Node replacement = replacement(value, prior, next);
                if (replacement != null) {
                    entries.set(index, new NodeTuple(existing.getKeyNode(), replacement));
                    changed = true;
                }
            }
        }
        if (changed) current.setValue(entries);
        return changed;
    }

    private static Node replacement(Node value, Node prior, Node next) {
        Node replacement = next;
        if (value instanceof ScalarNode scalar && next instanceof ScalarNode updated) {
            replacement = new ScalarNode(updated.getTag(), updated.getValue(), null, null, scalar.getScalarStyle());
        } else if (!same(value, prior, true)) {
            // A customized comment within a list counts as an edit to that list.
            return null;
        }
        replacement.setBlockComments(value.getBlockComments());
        replacement.setInLineComments(value.getInLineComments());
        replacement.setEndComments(value.getEndComments());
        return replacement;
    }

    private static Map<String, Integer> keys(MappingNode node) {
        var keys = new HashMap<String, Integer>();
        if (node == null) return keys;
        for (int i = 0; i < node.getValue().size(); i++) {
            if (node.getValue().get(i).getKeyNode() instanceof ScalarNode key) keys.put(key.getValue(), i);
        }
        return keys;
    }

    private static boolean same(Node first, Node second, boolean comments) {
        if (!first.getTag().equals(second.getTag()) || first.getNodeId() != second.getNodeId()) return false;
        if (comments && !(sameComments(first.getBlockComments(), second.getBlockComments())
            && sameComments(first.getInLineComments(), second.getInLineComments())
            && sameComments(first.getEndComments(), second.getEndComments()))) return false;
        if (first instanceof ScalarNode a && second instanceof ScalarNode b) return a.getValue().equals(b.getValue());
        if (first instanceof SequenceNode a && second instanceof SequenceNode b) {
            if (a.getValue().size() != b.getValue().size()) return false;
            for (int i = 0; i < a.getValue().size(); i++) {
                if (!same(a.getValue().get(i), b.getValue().get(i), comments)) return false;
            }
            return true;
        }
        if (first instanceof MappingNode a && second instanceof MappingNode b) {
            if (a.getValue().size() != b.getValue().size()) return false;
            for (int i = 0; i < a.getValue().size(); i++) {
                NodeTuple x = a.getValue().get(i);
                NodeTuple y = b.getValue().get(i);
                if (!same(x.getKeyNode(), y.getKeyNode(), comments) || !same(x.getValueNode(), y.getValueNode(), comments)) return false;
            }
            return true;
        }
        return false;
    }

    private static boolean sameComments(List<CommentLine> first, List<CommentLine> second) {
        if (first == null || second == null) return Objects.equals(first, second);
        if (first.size() != second.size()) return false;
        for (int i = 0; i < first.size(); i++) {
            if (!first.get(i).getValue().equals(second.get(i).getValue()) || first.get(i).getCommentType() != second.get(i).getCommentType()) return false;
        }
        return true;
    }

    private static Yaml yaml() {
        var loader = new LoaderOptions();
        loader.setProcessComments(true);
        var dumper = new DumperOptions();
        dumper.setProcessComments(true);
        dumper.setSplitLines(false);
        return new Yaml(new SafeConstructor(loader), new Representer(dumper), dumper, loader);
    }

    private static String utf8(byte[] bytes) throws IOException {
        String content = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        return content.startsWith("\ufeff") ? content.substring(1) : content;
    }

    private static byte[] serialize(MappingNode root, Path path) throws IOException {
        try {
            var output = new StringWriter();
            yaml().serialize(root, output);
            return output.toString().getBytes(StandardCharsets.UTF_8);
        } catch (YAMLException error) {
            throw new IOException("Could not serialize YAML in " + path, error);
        }
    }

    private static YamlConfiguration configuration(byte[] bytes, Path path) throws IOException {
        var value = new YamlConfiguration();
        try {
            value.loadFromString(utf8(bytes));
            return value;
        } catch (InvalidConfigurationException | RuntimeException error) {
            throw new IOException("Invalid YAML in " + path, error);
        }
    }

    private static Path writablePath(Path path) throws IOException {
        return Files.isSymbolicLink(path) ? path.toRealPath() : path.toAbsolutePath().normalize();
    }

    private static byte[] readIfPresent(Path path) throws IOException {
        try {
            return Files.readAllBytes(path);
        } catch (NoSuchFileException ignored) {
            return null;
        }
    }

    private static void write(Path path, byte[] original, byte[] result) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), ".yaml-update-", ".tmp");
        try {
            Files.write(temporary, result);
            if (!Arrays.equals(original, readIfPresent(path))) throw new IOException("YAML changed while updating: " + path);
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
