# chess-tournament-manager

JavaFX desktop app for managing a chess tournament.

## Run locally

Set `JAVA_HOME` to the installation directory of JDK 18 or JDK 21. The project
targets Java 18 and Maven supplies JavaFX 21.0.6. In an IDE, select the same JDK
for the project and the Maven runner, then reload the Maven project.

From the repository root, check the JDK Maven is using and launch the app:

```powershell
.\mvnw.cmd -v
.\mvnw.cmd clean javafx:run
```

On macOS/Linux, use `./mvnw clean javafx:run`. Maven and dependencies are
downloaded on the first run.

## Java documentation

Open [javadoc.html](javadoc.html) from your checkout in a browser. This single
file works offline. Search for a type or member such as
`TournamentRepository.saveGame`, or start with the package overview to see
how registration, pairing, scoring and replay fit together. The reference
includes private helpers and tests.

To refresh the reference, set `JAVA_HOME` to JDK 18 and run these commands
from the repository root in PowerShell 7 on Windows.

```powershell
.\mvnw.cmd clean test
.\tools\New-Javadoc.ps1
```

The script reads the dependency paths from Maven's test reports and runs the
JDK 18 Javadoc tool with all documentation checks enabled. It writes the standard
pages under `target/javadoc/index.html` and rebuilds the standalone
`javadoc.html` at the repository root. Commit the updated standalone file
alongside documentation changes.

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
a development mock.

## Browse as an ordinary user

Choose the `PLAYER` development role at login to open three read-only views:

- **Scoreboard** shows the selected tournament's ranks, points, played games,
  wins, draws, losses and byes. Equal scores share a rank. Select a player and
  choose **View player profile**, or double-click their row.
- **Next games** shows pairings awaiting a result in the selected tournament.
  Round Robin lists every unplayed pairing, with no fixed order or scheduled
  time. Swiss lists the published round's remaining games and identifies its
  bye separately. When the round is scored, the screen explains that the next
  pairings await publication by the administrator. Each game's White and Black
  players have profile links.
- **Players** searches registered and historical tournament players by name or
  username. A profile shows totals and past results across all saved tournaments,
  including opponents, colors, outcomes and whether recorded moves are available.
  Byes appear separately and do not increase played games or wins. Players who
  have not played yet still have a profile. History is grouped by tournament
  creation order, then round; game dates are not recorded.

The tournament selector applies to Scoreboard and Next games. Profiles always
include every saved tournament. **Refresh** reloads saved results, new pairings
and registrations while keeping the selected tournament and player where possible.
Admins have these same views under **Tournament views**, alongside their existing
registration and tournament controls. Browsing does not change results or pairings.

### Replay or export a recorded game

In a player's past results, select a game with **PGN** in its Moves column and
choose **Replay game**. This opens the repository's chessboard replay screen
directly with the saved notation. Step forward/back, jump to the start/end, select
a move, autoplay, or flip the board. Arrow keys step through moves; Home/End jump
to the endpoints and Space toggles autoplay. Closing replay stops autoplay.
**View PGN** opens the original notation for reading or copying. **Export PGN…**
saves a copy to a file. Games without recorded moves still count in results.
The replay, view and export actions are disabled for those games and for byes.

Replay follows the main line from the standard starting position, skipping
comments and variations. Castling, en passant, promotions and SAN disambiguation
are supported. Unsupported FEN/custom starting positions or variants, illegal
or ambiguous moves, and malformed records produce an explanation instead of a
partial or misleading replay. The original PGN and saved outcome remain unchanged.
This does not add engine analysis or verify that a recorded checkmate/result
claim is correct; an administrator's saved result remains the scoring source.

These views use the same local SQLite database as the admin screens. They do not
yet provide remote access or synchronize tournament data between computers.

## Review and export games as an admin

1. Open **Game Review & PGN Export**. The list shows each completed game with
   saved PGN once, including games from tournaments still in progress. Search by
   tournament name, player name or username. The list reloads when you open the
   tab or select **Refresh**.
2. Select a game to preview its saved notation. Choose **Replay game** or
   double-click the row to open the chessboard. This replaces the unfinished
   Stockfish action. Replay shows the recorded moves without engine analysis.
3. Choose **Export PGN…** and pick a destination. The suggested filename includes
   the game ID and both usernames. The app adds `.pgn` when needed. Cancel to
   leave files unchanged.

Both the admin tab and player profiles export one game as UTF-8 with the entire
saved notation, including any headers, comments, variations, annotations and
original result marker. An export preserves a `*` marker and movetext-only input.
It does not generate new headers or add analysis. For long games the preview is
shortened, but replay and export use the full record. A replay error does not
prevent export. Save any edits in **Tournament Control** before exporting them.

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
validation and outcome conflicts, migration of existing databases, cross-tournament
profiles and pending games, PGN replay positions and rejection cases, recorded
game selection, and PGN file contents and error handling.
