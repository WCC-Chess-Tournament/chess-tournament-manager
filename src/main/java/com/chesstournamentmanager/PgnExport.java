package com.chesstournamentmanager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/** Exports one stored game without interpreting or rewriting its notation. */
final class PgnExport {
    private PgnExport() { }

    static String suggestedFilename(TournamentBrowserData.Game game) {
        return "game-" + game.match().id() + "-" + filenamePart(game.white().username(), "white")
                + "-vs-" + filenamePart(game.black().username(), "black") + ".pgn";
    }

    private static String filenamePart(String username, String fallback) {
        String safe = username.replaceAll("[^\\p{L}\\p{M}\\p{N}_]+", "-").replaceAll("^-|-$", "");
        if (safe.isBlank()) return fallback;
        // Keep names short even on filesystems with byte limits. Never split a surrogate pair.
        return safe.codePointCount(0, safe.length()) > 24 ? safe.substring(0, safe.offsetByCodePoints(0, 24)) : safe;
    }

    static Path withExtension(Path chosen) {
        if (chosen.getFileName() == null || chosen.getFileName().toString().isBlank()) {
            throw new IllegalArgumentException("Choose a file name for the game.");
        }
        String name = chosen.getFileName().toString();
        return name.toLowerCase(Locale.ROOT).endsWith(".pgn") ? chosen : chosen.resolveSibling(name + ".pgn");
    }

    /** The caller chooses and confirms the final destination, including any replacement. */
    static void write(Path destination, TournamentBrowserData.Game game) throws IOException {
        if (game == null || !game.hasPgn()) {
            throw new IllegalArgumentException("Select a completed game with saved PGN.");
        }
        Path target = destination.toAbsolutePath();
        if (target.getParent() == null) throw new IOException("Choose a file name for the game.");
        Path temporary = Files.createTempFile(target.getParent(), ".chess-", ".tmp");
        try {
            Files.writeString(temporary, game.match().pgn(), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
