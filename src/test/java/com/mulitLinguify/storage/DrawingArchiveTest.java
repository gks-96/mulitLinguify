package com.mulitLinguify.storage;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DrawingArchiveTest {

    @Test
    void objectNameUsesCourseWriterAndCodePoint() {
        String name = DrawingArchive.objectName(
                "punjabi",
                "rds",
                "ਕ",
                Instant.parse("2026-12-11T03:30:00Z"),
                "ab12",
                "freehand");

        assertEquals("punjabi/rds/0A15/20261211T033000Z-ab12.png", name);
    }

    @Test
    void traceDrawingsUseASeparateFolder() {
        String name = DrawingArchive.objectName(
                "punjabi",
                "rds",
                "ਕ",
                Instant.parse("2026-12-11T03:30:00Z"),
                "ab12",
                "trace");

        assertEquals("punjabi/rds/trace/0A15/20261211T033000Z-ab12.png", name);
        assertEquals("freehand", DrawingArchive.drawingMode(null));
        assertEquals("freehand", DrawingArchive.drawingMode(" Freehand "));
        assertEquals("trace", DrawingArchive.drawingMode(" Trace "));
    }

    @Test
    void writerIdRejectsAPath() {
        assertEquals("", DrawingArchive.writerId("../admin"));
        assertEquals("aman", DrawingArchive.writerId(" Aman "));
    }

    @Test
    void letterKeepsOneCharacter() {
        assertEquals("ਕ", DrawingArchive.letter(" ਕ "));
        assertEquals("", DrawingArchive.letter("   "));
    }
}
