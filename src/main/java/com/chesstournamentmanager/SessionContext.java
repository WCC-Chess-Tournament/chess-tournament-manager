package com.chesstournamentmanager;



/**
 * Identity and role supplied to dashboard views for one login.
 * The development login accepts a display identity independently of the
 * registered {@link Player} roster and does not retain a password.
 */
public class SessionContext {
    /** Identifier entered on the login form. */
    private final String username;
    /** Name displayed in the dashboard header. */
    private final String fullName;
    /** Role used when constructing the available screens. */
    private final UserRole role;

    /**
     * Captures a login's identity and role without looking up a player registration.
     *
     * @param username login identifier
     * @param fullName display name, currently the username in the development login
     * @param role role selected for this session
     */
    public SessionContext(String username, String fullName, UserRole role) {
        this.username = username;
        this.fullName = fullName;
        this.role = role;
    }

    /** {@return the login identifier supplied for this session} */
    public String getUsername() {
        return username;
    }

    /** {@return the name displayed on the dashboard} */
    public String getFullName() {
        return fullName;
    }

    /** {@return the selected dashboard role} */
    public UserRole getRole() {
        return role;
    }

    /** {@return whether the dashboard should expose tournament management controls} */
    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }
}

