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

/** Shared save dialog for the game list and player histories. */
final class PgnExportDialog {
    private final BiFunction<Window, String, Path> chooseFile;
    private final SimpleBooleanProperty saving = new SimpleBooleanProperty();

    PgnExportDialog(BiFunction<Window, String, Path> chooseFile) {
        this.chooseFile = chooseFile;
    }

    static Path chooseFile(Window owner, String filename) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export game as PGN");
        chooser.setInitialFileName(filename);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PGN files", "*.pgn"));
        File chosen = chooser.showSaveDialog(owner);
        return chosen == null ? null : chosen.toPath();
    }

    ReadOnlyBooleanProperty savingProperty() { return saving; }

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
