package com.chesstournamentmanager;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A single Portable Game Notation (PGN) record and its declared outcome.
 * Use {@link #parse(String)} to validate input before storing it. A direct
 * record constructor call performs no validation. The parser checks notation
 * structure, while {@link ChessReplay} resolves the main line on the board.
 *
 * @param text normalized PGN, or the empty string for a result without notation
 * @param result the outcome declared by the PGN, or {@code null} for an empty
 *               record or an unknown result marked {@code *}
 */
public record PgnGame(String text, MatchResult result) {
    /** Maximum number of UTF-16 code units accepted before normalizing the input. */
    public static final int MAX_LENGTH = 1_000_000;

    /**
     * Recognizes supported Standard Algebraic Notation (SAN) token shapes,
     * including disambiguation, castling, promotion and annotation suffixes.
     */
    private static final Pattern SAN = Pattern.compile(
            "(?:O-O(?:-O)?|0-0(?:-0)?|[KQRBN](?:[a-h][1-8]?|[1-8])?x?[a-h][1-8]"
                    + "|[a-h](?:x[a-h])?[1-8](?:=[QRBN])?)"
                    + "(?:\\+\\+|[+#])?(?:!!|\\?\\?|!\\?|\\?!|!|\\?)?");

    /**
     * Normalizes line endings, strips outer whitespace and removes a leading
     * byte order mark. Nonblank input must contain one game ending in
     * {@code 1-0}, {@code 0-1}, {@code 1/2-1/2} or {@code *}. A {@code Result}
     * header, when present, must agree with that marker. Comments, annotations
     * and variations remain part of the returned text.
     *
     * @param input PGN with or without headers, or {@code null} if no moves were supplied
     * @return the normalized record and declared result, with an empty record for blank input
     * @throws IllegalArgumentException if the input exceeds {@link #MAX_LENGTH},
     *         contains malformed notation or has inconsistent result markers
     */
    public static PgnGame parse(String input) {
        if (input == null) return new PgnGame("", null);
        if (input.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("PGN is too large. Use one game of at most "
                    + MAX_LENGTH + " characters.");
        }
        String text = input.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (text.startsWith("\uFEFF")) text = text.substring(1).strip();
        if (text.isEmpty()) return new PgnGame("", null);
        return new Parser(text).parse();
    }

    /**
     * Validates one normalized game in a single pass. Each open variation has
     * its own move state so that a result inside a variation cannot decide the game.
     */
    private static final class Parser {
        /** Normalized input, retained unchanged for storage and later export. */
        private final String text;
        /** Decoded tag pairs used to detect duplicates and check the declared result. */
        private final Map<String, String> tags = new HashMap<>();
        /** Open parenthesized lines, with the innermost at the head of the stack. */
        private final Deque<Variation> variations = new ArrayDeque<>();
        /** State of the game outside any parenthesized alternative. */
        private final Variation mainLine = new Variation();
        /** Index of the next unread character in {@link #text}. */
        private int position;
        /** Whether the first movetext token has closed the header section. */
        private boolean movetextStarted;
        /** Main-line termination marker, or {@code null} until one is encountered. */
        private String termination;

        /**
         * Prepares to validate nonempty notation from its first character.
         *
         * @param text normalized PGN from {@link PgnGame#parse(String)}
         */
        private Parser(String text) {
            this.text = text;
        }

        /**
         * Checks the ordering and nesting of headers, moves, annotations and
         * variations, then reconciles the result header with the main-line marker.
         *
         * @return the input text paired with the outcome of the main line
         * @throws IllegalArgumentException if the game is incomplete, malformed or followed by a second record
         */
        private PgnGame parse() {
            while (true) {
                skipTrivia();
                if (position == text.length()) break;
                if (termination != null) {
                    throw invalid("Only one game is allowed. Nothing except comments may follow its result marker.");
                }
                char next = text.charAt(position);
                if (next == '[') {
                    if (movetextStarted) throw invalid("PGN headers must appear before the moves; import one game at a time.");
                    readTag();
                    continue;
                }
                movetextStarted = true;
                if (next == '(') {
                    if (!current().hasMove || current().numberPending) {
                        throw invalid("A variation must follow a move.");
                    }
                    variations.push(new Variation());
                    position++;
                } else if (next == ')') {
                    if (variations.isEmpty()) throw invalid("PGN has an unmatched closing parenthesis.");
                    if (!current().hasMove || current().numberPending) {
                        throw invalid("Each variation must contain a move, with no unfinished move number.");
                    }
                    variations.pop();
                    position++;
                } else if (next == '$') {
                    readNag();
                } else if (next == '.') {
                    if (!current().numberPending) throw invalid("Periods must follow a move number.");
                    while (position < text.length() && text.charAt(position) == '.') position++;
                } else if (next == ']' || next == '}' || next == '"') {
                    throw invalid("PGN has an unexpected closing delimiter or quote.");
                } else {
                    readMovetextToken();
                }
            }
            if (!variations.isEmpty()) throw invalid("PGN has an unclosed variation.");
            if (termination == null) {
                throw invalid("End the PGN with 1-0, 0-1, 1/2-1/2, or *.");
            }
            String headerResult = tags.get("Result");
            if (headerResult != null && !headerResult.equals(termination)) {
                throw invalid("The PGN Result header and final result marker disagree.");
            }
            return new PgnGame(text, switch (termination) {
                case "1-0" -> MatchResult.WHITE_WIN;
                case "0-1" -> MatchResult.BLACK_WIN;
                case "1/2-1/2" -> MatchResult.DRAW;
                default -> null;
            });
        }

        /**
         * Consumes a bracketed name and quoted value, decoding escaped quotes
         * and backslashes before storing the pair.
         *
         * @throws IllegalArgumentException if the tag is malformed, repeated or declares an unknown result token
         */
        private void readTag() {
            position++;
            skipTrivia();
            int start = position;
            if (position == text.length() || !asciiLetter(text.charAt(position))) {
                throw invalid("A PGN header needs a tag name followed by a quoted value.");
            }
            while (position < text.length() && tagCharacter(text.charAt(position))) position++;
            String name = text.substring(start, position);
            int afterName = position;
            skipTrivia();
            if (position == afterName || position == text.length() || text.charAt(position) != '"') {
                throw invalid("The " + name + " header needs a quoted value separated from its name.");
            }
            position++;
            StringBuilder value = new StringBuilder();
            boolean closed = false;
            while (position < text.length()) {
                char c = text.charAt(position++);
                if (c == '"') {
                    closed = true;
                    break;
                }
                if (c == '\\') {
                    if (position == text.length()) throw invalid("PGN has an unfinished header escape.");
                    c = text.charAt(position++);
                    if (c != '\\' && c != '"') {
                        throw invalid("PGN header escapes may contain only a quote or backslash.");
                    }
                }
                if (Character.isISOControl(c)) throw invalid("PGN header values cannot contain line breaks or control characters.");
                value.append(c);
            }
            if (!closed) throw invalid("PGN has an unclosed quoted header value.");
            skipTrivia();
            if (position == text.length() || text.charAt(position++) != ']') {
                throw invalid("PGN header is missing its closing bracket.");
            }
            if (tags.putIfAbsent(name, value.toString()) != null) {
                throw invalid("PGN contains the " + name + " header more than once.");
            }
            if (name.equals("Result") && !isResult(value.toString())) {
                throw invalid("The Result header must be 1-0, 0-1, 1/2-1/2, or *.");
            }
        }

        /**
         * Consumes a numeric annotation glyph such as {@code $1} following a move.
         *
         * @throws IllegalArgumentException if the annotation is misplaced or lacks a number from 0 to 255
         */
        private void readNag() {
            if (!current().hasMove || current().numberPending || current().terminated) {
                throw invalid("A numeric annotation must follow a move.");
            }
            position++;
            int start = position;
            int value = 0;
            while (position < text.length() && asciiDigit(text.charAt(position))) {
                value = value * 10 + text.charAt(position++) - '0';
                if (value > 255) throw invalid("Numeric annotations must be between $0 and $255.");
            }
            if (position == start) throw invalid("A numeric annotation needs digits after $.");
        }

        /**
         * Advances the active line by a move number, SAN move or result marker.
         * A marker in the main line determines the record's declared outcome.
         *
         * @throws IllegalArgumentException if the token is unrecognized or out of sequence
         */
        private void readMovetextToken() {
            int start = position;
            if (text.charAt(position) == '*') {
                position++;
            } else {
                while (position < text.length() && !tokenDelimiter(text.charAt(position))) position++;
            }
            if (position == start) throw invalid("PGN contains an unexpected character.");
            String token = text.substring(start, position);
            Variation current = current();
            if (isResult(token)) {
                if (current.numberPending) throw invalid("A move number must be followed by a move.");
                if (variations.isEmpty()) termination = token;
                else current.terminated = true;
                return;
            }
            if (current.terminated) throw invalid("A variation cannot contain moves after its result marker.");
            if (token.chars().allMatch(c -> c >= '0' && c <= '9')) {
                if (token.chars().allMatch(c -> c == '0')) throw invalid("Move numbers must be positive.");
                if (current.numberPending) throw invalid("A move number must be followed by a move.");
                current.numberPending = true;
            } else if (token.length() <= 12 && SAN.matcher(token).matches()) {
                current.hasMove = true;
                current.numberPending = false;
            } else {
                String preview = token.length() > 40 ? token.substring(0, 40) + "…" : token;
                throw invalid("Unrecognized PGN move: " + preview + ". Use standard algebraic notation, such as e4 or Nf3.");
            }
        }

        /**
         * Skips whitespace, brace comments, semicolon comments and lines beginning
         * with a percent sign while leaving them intact in the stored text.
         *
         * @throws IllegalArgumentException if a brace comment has no closing brace
         */
        private void skipTrivia() {
            while (position < text.length()) {
                char c = text.charAt(position);
                if (Character.isWhitespace(c)) {
                    position++;
                } else if (c == '{') {
                    int closing = text.indexOf('}', position + 1);
                    if (closing == -1) throw invalid("PGN has an unclosed brace comment.");
                    position = closing + 1;
                } else if (c == ';' || (c == '%' && (position == 0 || text.charAt(position - 1) == '\n'))) {
                    int end = text.indexOf('\n', position + 1);
                    position = end == -1 ? text.length() : end + 1;
                } else {
                    return;
                }
            }
        }

        /**
         * Identifies which line a token belongs to.
         *
         * @return the innermost open variation or the main line when the stack is empty
         */
        private Variation current() {
            return variations.isEmpty() ? mainLine : variations.peek();
        }

        /**
         * Builds a validation error suitable for display in the PGN editor.
         *
         * @param message the reason the notation was rejected
         * @return the exception to throw at the validation site
         */
        private IllegalArgumentException invalid(String message) {
            return new IllegalArgumentException(message);
        }
    }

    /**
     * Tests for the end of a move token.
     *
     * @param c the next character in the input
     * @return true for whitespace or a separate PGN delimiter
     */
    private static boolean tokenDelimiter(char c) {
        return Character.isWhitespace(c) || "{}();[]$.\"*".indexOf(c) >= 0;
    }

    /**
     * Tests the first character of a PGN tag name.
     *
     * @param c the candidate character
     * @return true for an uppercase or lowercase ASCII letter
     */
    private static boolean asciiLetter(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
    }

    /**
     * Tests whether a character can be part of a decimal annotation number.
     *
     * @param c the candidate character
     * @return true for an ASCII digit from zero through nine
     */
    private static boolean asciiDigit(char c) { return c >= '0' && c <= '9'; }

    /**
     * Checks the characters following the initial letter of a tag name.
     *
     * @param c the candidate character
     * @return true for an ASCII letter, digit or underscore
     */
    private static boolean tagCharacter(char c) {
        return asciiLetter(c) || asciiDigit(c) || c == '_';
    }

    /**
     * Recognizes a PGN game termination marker.
     *
     * @param token a header value or movetext token
     * @return true for a White win, Black win, draw or unknown-result marker
     */
    private static boolean isResult(String token) {
        return token.equals("1-0") || token.equals("0-1") || token.equals("1/2-1/2") || token.equals("*");
    }

    /** Tracks the syntax of a single line independently of its parent and siblings. */
    private static final class Variation {
        /** Whether the line contains a move that may carry annotations or alternatives. */
        private boolean hasMove;
        /** Whether a move number still requires its corresponding move. */
        private boolean numberPending;
        /** Whether this alternative has already supplied its own result marker. */
        private boolean terminated;

        /** Begins a main line or alternative with no preceding move or pending move number. */
        private Variation() { }
    }
}
