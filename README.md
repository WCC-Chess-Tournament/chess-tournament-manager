# chess-tournament-manager

JavaFX desktop app for managing a chess tournament.

## Run locally

Install JDK 21 and set `JAVA_HOME` to its installation directory. From the
repository root, run:

```powershell
.\mvnw.cmd clean javafx:run
```

On macOS/Linux, use `./mvnw clean javafx:run`. Maven and dependencies are
downloaded on the first run.

## Register players

1. On the prototype login screen, enter any nonempty username and password and
   select the `ADMIN` development role.
2. Open **Player Registration** and enter the player's **Full name** and **Username**.
3. Select **Register player**. The saved player appears in the roster immediately.

Both fields are required. Leading and trailing whitespace is removed. Usernames
must be unique across the local roster, ignoring capitalization: `Alex`, `alex`,
and ` alex ` refer to the same username. Names may repeat when usernames differ.
Other characters, including internal spaces and non-ASCII characters, are accepted;
username comparison uses Java's locale-independent lowercase conversion.
On validation or save failure, entered values are retained. Select **Refresh** to
reload the roster or retry after a load error. The `PLAYER` role can view the
roster but cannot register players.

Registrations are stored in SQLite at `data/chess-tournament.db`, relative to the
working directory. Always launch from the repository root to reuse the same
database. Registrations survive logout and application restart. The data folder
is ignored by Git and is local to this computer; it is not shared through GitHub.

Registering a player creates a roster entry, not login credentials. Login remains
a development mock. Tournament pairings, results, analysis, and PGN export remain
unfinished starter screens.

## Verify

```powershell
.\mvnw.cmd test
```

Tests use temporary databases and cover required fields, username uniqueness,
case and whitespace handling, persistence, and storage failures.
