package com.chesstournamentmanager;

/** Signals that a registration conflicts with an existing username after normalization. */
public class DuplicateUsernameException extends IllegalArgumentException {
    /**
     * Identifies the attempted username in the registration error.
     *
     * @param username spelling entered by the registrant, with outer whitespace removed
     */
    public DuplicateUsernameException(String username) {
        super("The username \"" + username + "\" is already registered.");
    }
}
