module com.chesstournamentmanager {
    requires javafx.controls;
    requires javafx.fxml;
    requires java.sql;
    requires org.xerial.sqlitejdbc;
    requires org.jgrapht.core;


    opens com.chesstournamentmanager to javafx.fxml;
    exports com.chesstournamentmanager;
}
