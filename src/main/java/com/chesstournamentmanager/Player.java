package com.chesstournamentmanager;

/**
 * A player's display identity in the registration list or a frozen tournament roster.
 * {@link PlayerRepository#register(String, String)} enforces username uniqueness.
 *
 * @param fullName display name, which may be shared by several players
 * @param username roster identifier with the player's chosen capitalization
 */
public record Player(String fullName, String username) {
}
