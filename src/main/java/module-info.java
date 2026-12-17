/**
 * Runs the JavaFX tournament manager with SQLite storage and graph-based Swiss pairing.
 * The application and its domain types share the exported
 * {@link com.chesstournamentmanager} package.
 */
module com.chesstournamentmanager {
    requires javafx.controls;
    requires javafx.fxml;
    requires java.sql;
    requires org.xerial.sqlitejdbc;
    requires org.jgrapht.core;


    opens com.chesstournamentmanager to javafx.fxml;
    exports com.chesstournamentmanager;
}
