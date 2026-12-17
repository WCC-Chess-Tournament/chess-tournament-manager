package com.chesstournamentmanager;


public record SessionContext(String username, String fullName, UserRole role) {

    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }
}

