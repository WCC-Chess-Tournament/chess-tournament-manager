package com.chesstournamentmanager;

/** Dashboard roles selected by the prototype {@link LoginView}. */
public enum UserRole {
    /** Can register players, manage tournaments, record results and review saved games. */
    ADMIN,
    /** Can browse standings and histories and replay or export saved games. */
    PLAYER
}
