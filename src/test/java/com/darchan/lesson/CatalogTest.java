package com.darchan.lesson;

import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static com.darchan.lesson.TestLessons.*;
import static org.junit.jupiter.api.Assertions.*;

class CatalogTest {

    @Test
    void resourcesHoldTheBuiltInLessonsAndNetlistLibraries() {
        Catalog c = Catalog.resources();
        assertEquals("ch1-not", c.lesson("ch1-not").orElseThrow().id());
        assertTrue(c.library("arith").orElseThrow().module("half_adder").isPresent());
        assertEquals(Optional.empty(), c.lesson("ch99-nothing"));
        assertEquals(Optional.empty(), c.library("nothing"));
        // ids are names, never paths
        assertEquals(Optional.empty(), c.lesson("../lessons/ch1-not"));
        assertEquals(Optional.empty(), c.library("../netlist/lib/arith"));
        assertEquals(Optional.empty(), c.lesson("Ch1-not"));
    }

    @Test
    void aDirectoryComesBeforeTheResources(@TempDir Path dir) throws Exception {
        Lesson own = LessonReader.read(lesson(IFACE, NOT_ROWS).replace("\"id\": \"t\"", "\"id\": \"ch1-not\""));
        LessonWriter.write(own, dir.resolve("ch1-not.json"));
        Files.createDirectory(dir.resolve("ch1-and-or.json"));
        Catalog c = Catalog.directory(dir);
        assertEquals(own, c.lesson("ch1-not").orElseThrow());
        assertEquals("ch1-and-or", c.lesson("ch1-and-or").orElseThrow().id(), "a directory is not a lesson file");
        assertEquals(Optional.empty(), c.lesson("x/y"));
        assertTrue(c.library("storage").isPresent());
    }

    @Test
    void fixedCatalogsAndFallbacks() {
        Lesson l = read(IFACE, NOT_ROWS);
        Netlist n = NetlistReader.read(netlist(notModule("m")));
        Catalog fixed = Catalog.of(Map.of("t", l), Map.of("lib", n));
        assertEquals(Optional.of(l), fixed.lesson("t"));
        assertEquals(Optional.of(n), fixed.library("lib"));
        assertEquals(Optional.empty(), fixed.lesson("ch1-not"));
        Catalog both = fixed.orElse(Catalog.resources());
        assertEquals(Optional.of(l), both.lesson("t"));
        assertEquals(Optional.of(n), both.library("lib"));
        assertEquals("ch1-not", both.lesson("ch1-not").orElseThrow().id());
        assertTrue(both.library("arith").isPresent());
        assertEquals(Optional.empty(), both.lesson("none"));
    }
}
