package com.chesstournamentmanager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * Writes a single saved game as UTF-8, preserving the stored headers, annotations,
 * variations and termination marker. Export is independent of whether
 * {@link ChessReplay} can reconstruct the game.
 */
final class PgnExport {
    /** Prevents construction of this stateless file utility. */
    private PgnExport() { }

    /**
     * Builds a file name from the match ID and both usernames in White–Black order.
     *
     * @param game a game with two players
     * @return a single file name ending in {@code .pgn}, without a directory
     */
    static String suggestedFilename(TournamentBrowserData.Game game) {
        return "game-" + game.match().id() + "-" + filenamePart(game.white().username(), "white")
                + "-vs-" + filenamePart(game.black().username(), "black") + ".pgn";
    }

    /**
     * Replaces runs of unsafe punctuation with hyphens and limits a username
     * to 24 Unicode code points without splitting a surrogate pair.
     *
     * @param username the player's recorded username
     * @param fallback the color to use if the name has no usable characters
     * @return a short component for the suggested file name
     */
    private static String filenamePart(String username, String fallback) {
        String safe = username.replaceAll("[^\\p{L}\\p{M}\\p{N}_]+", "-").replaceAll("^-|-$", "");
        if (safe.isBlank()) return fallback;
        // Keep names short even on filesystems with byte limits. Never split a surrogate pair.
        return safe.codePointCount(0, safe.length()) > 24 ? safe.substring(0, safe.offsetByCodePoints(0, 24)) : safe;
    }

    /**
     * Appends the PGN extension if absent, preserving the directory and the
     * capitalization of an existing extension.
     *
     * @param chosen the path returned by the file chooser
     * @return the final path to check for replacement before writing
     * @throws IllegalArgumentException if the path lacks a nonblank file name
     */
    static Path withExtension(Path chosen) {
        if (chosen.getFileName() == null || chosen.getFileName().toString().isBlank()) {
            throw new IllegalArgumentException("Choose a file name for the game.");
        }
        String name = chosen.getFileName().toString();
        return name.toLowerCase(Locale.ROOT).endsWith(".pgn") ? chosen : chosen.resolveSibling(name + ".pgn");
    }

    /**
     * Writes the saved PGN as UTF-8 to a temporary file in the target directory,
     * then moves it over the destination. The move is atomic where supported.
     * The caller must confirm replacement of any existing file before calling.
     *
     * @param destination the confirmed path, including its extension
     * @param game the selected game with saved notation
     * @throws IllegalArgumentException if the game is missing, unscored, a bye or lacks PGN
     * @throws IOException if creating, writing, moving or cleaning up the file fails
     * @see TournamentBrowserData.Game#hasPgn()
     */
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
