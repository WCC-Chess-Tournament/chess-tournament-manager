package com.chesstournamentmanager;

import com.chesstournamentmanager.TournamentBrowserData.Game;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.stage.FileChooser;
import javafx.stage.Window;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Coordinates PGN export from the recorded games list and player profiles.
 * The JavaFX application thread handles file choice and feedback. A worker
 * thread writes the selected record using {@link PgnExport}.
 */
final class PgnExportDialog {
    /** Maps a dialog owner and suggested name to a path, or {@code null} on cancellation. */
    private final BiFunction<Window, String, Path> chooseFile;
    /** Tracks whether a PGN file write is in progress so controls can prevent duplicate exports. */
    private final SimpleBooleanProperty saving = new SimpleBooleanProperty();

    /**
     * Creates an export handler with a destination picker.
     *
     * @param chooseFile a save dialog or other callback returning a path or {@code null}
     * @see #chooseFile(Window, String)
     */
    PgnExportDialog(BiFunction<Window, String, Path> chooseFile) {
        this.chooseFile = chooseFile;
    }

    /**
     * Opens a native save dialog with the PGN file filter selected.
     *
     * @param owner the window requesting the export
     * @param filename the suggested file name with its extension
     * @return the user's chosen path, or {@code null} if the dialog was cancelled
     */
    static Path chooseFile(Window owner, String filename) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export game as PGN");
        chooser.setInitialFileName(filename);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PGN files", "*.pgn"));
        File chosen = chooser.showSaveDialog(owner);
        return chosen == null ? null : chosen.toPath();
    }

    ReadOnlyBooleanProperty savingProperty() { return saving; }

    /**
     * Prompts for a destination and starts a background write of the selected game.
     * If adding the extension points to an existing file, the user is asked to
     * confirm replacement. Requests are ignored during a write or when the game
     * has no exportable PGN. Call on the JavaFX application thread.
     *
     * @param owner the parent of the save and replacement dialogs
     * @param game the selected record, or {@code null} for no selection
     * @param message receives status text and a flag indicating whether it reports an error
     */
    void export(Window owner, Game game, BiConsumer<String, Boolean> message) {
        if (saving.get() || game == null || !game.hasPgn()) return;
        Path destination;
        try {
            Path chosen = chooseFile.apply(owner, PgnExport.suggestedFilename(game));
            if (chosen == null) {
                message.accept("Export cancelled.", false);
                return;
            }
            destination = PgnExport.withExtension(chosen);
            // The native save dialog only checks the name the user picked.
            if (!chosen.equals(destination) && Files.exists(destination)) {
                Alert replace = new Alert(Alert.AlertType.CONFIRMATION,
                        "Replace the existing file " + destination + "?", ButtonType.YES, ButtonType.NO);
                replace.setTitle("Export PGN");
                replace.setHeaderText("A file with the .pgn extension already exists.");
                replace.initOwner(owner);
                if (replace.showAndWait().orElse(ButtonType.NO) != ButtonType.YES) {
                    message.accept("Export cancelled.", false);
                    return;
                }
            }
        } catch (IllegalArgumentException | SecurityException exception) {
            message.accept("Could not use this file name. Choose another name or folder.", true);
            return;
        }

        // Capture this selection before starting I/O, even if the user goes to another game.
        Task<Void> write = new Task<>() {
            @Override protected Void call() throws IOException {
                PgnExport.write(destination, game);
                return null;
            }
        };
        saving.set(true);
        message.accept("Saving " + destination.getFileName() + "…", false);
        write.setOnSucceeded(event -> {
            saving.set(false);
            message.accept("Exported PGN to " + destination, false);
        });
        write.setOnFailed(event -> {
            saving.set(false);
            message.accept("Could not export " + destination.getFileName()
                    + ". Check the file name and folder permissions, then try again.", true);
        });
        new Thread(write, "pgn-export").start();
    }
}
