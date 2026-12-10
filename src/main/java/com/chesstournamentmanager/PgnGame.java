package com.chesstournamentmanager;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A single PGN game with structural validation and an optional recorded outcome.
 * This checks PGN/SAN syntax, not whether the moves are legal on a chess board.
 */
public record PgnGame(String text, MatchResult result) {
    public static final int MAX_LENGTH = 1_000_000;

    private static final Pattern SAN = Pattern.compile(
            "(?:O-O(?:-O)?|0-0(?:-0)?|[KQRBN](?:[a-h][1-8]?|[1-8])?x?[a-h][1-8]"
                    + "|[a-h](?:x[a-h])?[1-8](?:=[QRBN])?)"
                    + "(?:\\+\\+|[+#])?(?:!!|\\?\\?|!\\?|\\?!|!|\\?)?");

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

    private static final class Parser {
        private final String text;
        private final Map<String, String> tags = new HashMap<>();
        private final Deque<Variation> variations = new ArrayDeque<>();
        private final Variation mainLine = new Variation();
        private int position;
        private boolean movetextStarted;
        private String termination;

        private Parser(String text) {
            this.text = text;
        }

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

        private Variation current() {
            return variations.isEmpty() ? mainLine : variations.peek();
        }

        private IllegalArgumentException invalid(String message) {
            return new IllegalArgumentException(message);
        }
    }

    private static boolean tokenDelimiter(char c) {
        return Character.isWhitespace(c) || "{}();[]$.\"*".indexOf(c) >= 0;
    }

    private static boolean asciiLetter(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
    }

    private static boolean asciiDigit(char c) { return c >= '0' && c <= '9'; }

    private static boolean tagCharacter(char c) {
        return asciiLetter(c) || asciiDigit(c) || c == '_';
    }

    private static boolean isResult(String token) {
        return token.equals("1-0") || token.equals("0-1") || token.equals("1/2-1/2") || token.equals("*");
    }

    private static final class Variation {
        private boolean hasMove;
        private boolean numberPending;
        private boolean terminated;
    }
}
