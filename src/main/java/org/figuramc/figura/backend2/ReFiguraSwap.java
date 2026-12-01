package org.figuramc.figura.backend2;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

/**
 * Started by ReFiguraUpdater when the game closes, with the game's own java and only this class on the class path
 * (copied out to a temp folder, so neither jar is held open): waits for the game to exit, deletes the old jar
 * (Windows keeps it locked till then) and gives the downloaded one its .jar name. JDK classes only.
 * Arguments: game pid, old jar, downloaded jar, its final name, log file.
 */
public final class ReFiguraSwap {
    private ReFiguraSwap() {
    }

    public static void main(String[] args) throws Exception {
        long pid = Long.parseLong(args[0]);
        Path old = Path.of(args[1]), pending = Path.of(args[2]), target = Path.of(args[3]), log = Path.of(args[4]);
        ProcessHandle.of(pid).ifPresent(game -> {
            try {
                game.onExit().get(10, TimeUnit.MINUTES);
            } catch (Exception ignored) {
            }
        });
        for (int i = 0; i < 60 && Files.exists(old); i++) {
            try {
                Files.delete(old);
            } catch (IOException e) {
                Thread.sleep(500);
            }
        }
        if (Files.exists(old)) {
            log(log, "could not delete " + old + ", the update waits for the next time the game closes");
            return;
        }
        Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
        log(log, "updated: " + old.getFileName() + " -> " + target.getFileName());
    }

    private static void log(Path log, String line) {
        try {
            Files.createDirectories(log.getParent());
            Files.writeString(log, LocalDateTime.now() + " " + line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }
}
