package dev.huoying.cli;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class TimerConsoleTest {
    private String session(String commands, String... args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var output = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            TimerConsole.run(args, new BufferedReader(new StringReader(commands)), output);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void reportsDecisionsAndClearsStateBetweenRounds() throws Exception {
        String output = session("name Ninja A\nself 1\nopponent 0.01\nopponent 1\nround\nquit\nopponent 1");
        assertTrue(output.contains("opponent=Ninja A"));
        assertTrue(output.contains("NOT_OPPONENT"));
        assertTrue(output.contains("LOW_CONFIDENCE"));
        assertTrue(output.contains("STARTED"));
        assertTrue(output.strip().endsWith("round=2 opponent=? remainingMs=0 active=false"));
    }

    @Test
    void invalidInputDoesNotResetOrStartTheTimer() throws Exception {
        String output = session("opponent\nset 2001\nname\nquit extra\nstatus\nset 2000\nclear",
                "--duration-ms", "2000");
        assertEquals(4, output.lines().filter(line -> line.startsWith("Invalid")).count());
        assertEquals(1, output.lines().filter(line -> line.endsWith("active=true")).count());
        assertTrue(output.strip().endsWith("remainingMs=0 active=false"));
    }

    @Test
    void rejectsFullOnlyCommandsAndInvalidDurations() {
        assertThrows(IllegalArgumentException.class, () -> session("", "--automation-demo"));
        assertThrows(IllegalArgumentException.class, () -> session("", "--news"));
        assertThrows(IllegalArgumentException.class, () -> session("", "--duration-ms", "0"));
    }
}
