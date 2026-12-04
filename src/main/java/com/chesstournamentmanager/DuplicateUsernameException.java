package com.chesstournamentmanager;

public class DuplicateUsernameException extends IllegalArgumentException {
    public DuplicateUsernameException(String username) {
        super("The username \"" + username + "\" is already registered.");
    }
}
