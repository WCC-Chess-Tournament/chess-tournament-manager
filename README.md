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
a development mock. Analysis and PGN export remain unfinished starter screens.

## Start and manage tournaments

Open **Tournament Control**, expand **Start a new tournament**, enter a name,
and select **Round Robin** or **Swiss**. Starting includes every currently
registered player (at least two) and freezes that tournament's roster and format.
Later registrations are available for future tournaments. Multiple tournaments
can be saved and reopened using the tournament selector.

### Round Robin

Every player plays every other player once. Games can be played in any order.
Choose or type a player's username, then choose an unplayed opponent. The screen
shows the assigned White and Black players. Select **1-0**, **0-1**, or
**1/2-1/2** and select **Save game**. The opponent is removed from the unplayed list,
and the standings update immediately. Completed games remain in the table and
can be selected to correct their results. The tournament is complete when all
games have results.

### Swiss

Select the number of rounds before starting. Round 1 is generated immediately.
All real games in a round must have results before **Generate next round** is
enabled. The chosen round count is capped at the number of distinct opponents
(or the player count for an odd roster that includes a bye).

This is a simple club-style Swiss system, not an official FIDE pairing system:

- Pairing minimizes total score differences while avoiding previous opponents.
- Color balance is a secondary preference; username order provides stable tie
  handling when no rating or seeding information is available.
- An odd roster receives one automatic one-point bye per round. The lowest-score
  eligible player is preferred, provided the remaining players can all be paired.
  A player cannot receive a second bye in the same tournament.
- A complete matching is computed with JGraphT rather than greedily pairing the
  first available opponents. If the accumulated history makes a complete round
  impossible without rematches or repeated byes, the app reports that and leaves
  the tournament unchanged. The selected round count does not guarantee that
  every later round will remain feasible under these strict rules.
- Results can be corrected in the current round. Generating the next round locks
  earlier results, so pairings continue to reflect the scores used to generate
  them. The tournament completes when the final round is fully scored.

Scoring is **win 1, draw 0.5, loss 0, bye 1**. A bye is not counted as a played
game or a win. Players tied on points remain tied; username sorting is only for
display and does not decide a winner. Changing a saved result recalculates the
standings rather than adding the points a second time.

Only the `ADMIN` development role can start tournaments, generate rounds, or save
results. `PLAYER` can browse saved tournaments, pairings, and standings. Tournament
rosters, games, and results use the same local SQLite database as registration
and survive application restarts.

## Update game results and recorded moves

1. In **Tournament Control**, open a saved tournament and select a game in the
   games table (or choose a Round Robin player and unplayed opponent).
2. Choose **White wins (1–0)**, **Black wins (0–1)**, or **Draw (½–½)**. The screen
   identifies both players by username. A move record is not required.
3. Optionally expand **Recorded moves (PGN)** and paste a single game's notation,
   or use **Load PGN file** to read a UTF-8 `.pgn` file for the selected game.
   **Use PGN result** selects its declared outcome without saving yet.
4. Select **Save game** to store the outcome and optional PGN together. The
   scoreboard immediately recalculates rank, points, played games, wins, draws,
   losses, and byes. Selecting a completed game lets an admin correct its result.

The scoreboard ranks by points, with shared ranks for equal scores. For example,
two tied leaders both have rank 1, and the next player has rank 3. Numeric columns
sort numerically. Byes earn a point but do not count as wins or played games.
Changing a win to a draw replaces the old score; it does not add another result.

PGN is optional and limited to one game of up to 1,000,000 characters. Headers or
movetext-only input are accepted, including comments, variations, numeric
annotations, castling, and promotions. End the game with `1-0`, `0-1`, `1/2-1/2`,
or `*`. If a `Result` header exists, it must match that final marker. A declared
win/draw outcome must also agree with the selected result; a `*` leaves the
explicit selection in charge. Conflicts and malformed notation are rejected
without changing either the saved result or moves. This release validates PGN
structure and notation shapes, not the legality of moves on a chess board.

For example, this records a White win:

```pgn
[Event "Club night"]
[Result "1-0"]

1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 1-0
```

Saved notation reloads when a game is selected. **Clear moves** empties the editor;
the stored notation is removed only after **Save game**. Failed saves preserve
the entered values. Unsaved edits remain available when switching games or
refreshing this screen, but must be saved before logout or closing the app.

Earlier Swiss outcomes remain locked once the next round has been generated.
An admin can still attach, edit, or clear PGN for those games while keeping the
same outcome. PLAYER users can view recorded moves and the scoreboard but cannot
change them. Existing databases gain the PGN field automatically without losing
registered players, tournaments, or results.

## Verify

```powershell
.\mvnw.cmd test
```

Tests use temporary databases and cover registration, tournament persistence,
Round Robin games and score corrections, Swiss pairing and progression, PGN
validation and outcome conflicts, and migration of existing databases.
