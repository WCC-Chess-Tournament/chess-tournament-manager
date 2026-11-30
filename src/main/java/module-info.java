module com.chesstournamentmanager {
    requires javafx.controls;
    requires javafx.fxml;


    opens com.chesstournamentmanager to javafx.fxml;
    exports com.chesstournamentmanager;
}