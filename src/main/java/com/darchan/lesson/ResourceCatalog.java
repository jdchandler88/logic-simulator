package com.darchan.lesson;

import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistReader;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** {@link Catalog#resources()} and {@link Catalog#directory(Path)}. */
final class ResourceCatalog implements Catalog {

    private final Path dir;

    ResourceCatalog(Path dir) {
        this.dir = dir;
    }

    @Override
    public Optional<Lesson> lesson(String id) {
        if (!LessonReader.ID.matcher(id).matches()) {
            return Optional.empty();
        }
        if (dir != null) {
            Path file = dir.resolve(id + ".json");
            if (Files.isRegularFile(file)) {
                return Optional.of(LessonReader.read(file));
            }
        }
        return resource("/lessons/" + id + ".json").map(LessonReader::read);
    }

    @Override
    public Optional<Netlist> library(String id) {
        if (!LessonReader.ID.matcher(id).matches()) {
            return Optional.empty();
        }
        return resource("/netlist/lib/" + id + ".json").map(NetlistReader::read);
    }

    private static Optional<String> resource(String name) {
        try (InputStream in = ResourceCatalog.class.getResourceAsStream(name)) {
            return in == null ? Optional.empty() : Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read resource " + name, e);
        }
    }
}
