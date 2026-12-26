package io.github.nanamimanatsu.mceft.environment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Named server maps. Drafts and running rounds never share mutable state with disk. */
public final class MapLibrary {
    // Commands can use separate library instances pointing at the same server directory.
    private static final Object WRITES = new Object();
    private final Path directory;

    public MapLibrary(Path directory) {
        this.directory = Objects.requireNonNull(directory);
    }

    public MapLayout load(String name) throws IOException {
        Path path = file(name);
        byte[] bytes;
        try {
            if (!Files.isDirectory(directory, NOFOLLOW_LINKS) || !Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                throw new IOException("地图文件不存在或不可读");
            }
            try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                bytes = in.readNBytes(MapLayout.MAX_JSON_BYTES + 1);
            }
        } catch (IOException ex) {
            throw new IOException("无法读取地图 " + name, ex);
        }
        if (bytes.length > MapLayout.MAX_JSON_BYTES) throw new IOException("地图文件过大");
        try {
            var layout = MapLayout.parse(new String(bytes, StandardCharsets.UTF_8));
            layout.validate();
            return layout;
        } catch (IllegalArgumentException ex) {
            throw new IOException("地图文件无效 " + name + "，" + ex.getMessage(), ex);
        }
    }

    /** Supply the last loaded snapshot to edit, or null for create-only. */
    public void save(String name, MapLayout layout, MapLayout expected) throws IOException {
        Path target = file(name);
        layout.validate();
        synchronized (WRITES) {
            try {
                Files.createDirectories(directory);
                if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("无效地图目录");
                Path temp = Files.createTempFile(directory, ".map-", ".tmp");
                try {
                    Files.writeString(temp, layout.json());
                    if (expected == null) {
                        // ATOMIC_MOVE alone can replace an existing target even without REPLACE_EXISTING.
                        Files.createLink(target, temp);
                    } else {
                        if (!expected.equals(load(name))) throw new FileAlreadyExistsException(name);
                        Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
            } catch (FileAlreadyExistsException ex) {
                throw new IOException("地图已存在或已被修改，请重新载入或另存", ex);
            } catch (IOException | UnsupportedOperationException ex) {
                throw new IOException("无法保存地图，请检查目录和原文件", ex);
            }
        }
    }

    public List<String> names() throws IOException {
        if (Files.notExists(directory, NOFOLLOW_LINKS)) return List.of();
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("无效地图目录");
        var names = new ArrayList<String>();
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path path : files) {
                String file = path.getFileName().toString();
                if (!file.endsWith(".json") || !Files.isRegularFile(path, NOFOLLOW_LINKS)) continue;
                try {
                    names.add(MapLayout.checkedName(file.substring(0, file.length() - 5)));
                } catch (IllegalArgumentException ignored) {
                    // Unrelated files are not valid command suggestions.
                }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException ex) {
            throw new IOException("无法列出地图", ex);
        }
        return names.stream().sorted().toList();
    }

    private Path file(String name) {
        return directory.resolve(MapLayout.checkedName(name) + ".json");
    }
}
