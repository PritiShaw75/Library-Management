package com.library.cli;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * Safe interactive terminal I/O helper supporting masked passwords, cancellation, and EOF handling.
 */
public final class ConsoleIO {
    private final BufferedReader reader;
    private final PrintWriter out;
    private final Console systemConsole;

    public ConsoleIO() {
        this(
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)),
                new PrintWriter(System.out, true, StandardCharsets.UTF_8),
                System.console());
    }

    public ConsoleIO(BufferedReader reader, PrintWriter out, Console systemConsole) {
        this.reader = Objects.requireNonNull(reader, "reader must not be null");
        this.out = Objects.requireNonNull(out, "out must not be null");
        this.systemConsole = systemConsole;
    }

    public void println(String text) {
        out.println(text);
        out.flush();
    }

    public void println() {
        out.println();
        out.flush();
    }

    public void printHeader(String title) {
        println();
        println("====================================================================");
        println("  " + title);
        println("====================================================================");
    }

    public String readRawLine(String prompt) {
        out.print(prompt);
        out.flush();
        try {
            String line = reader.readLine();
            if (line == null) {
                throw new EndOfInputException();
            }
            return line;
        } catch (IOException ex) {
            throw new EndOfInputException();
        }
    }

    public String readRequiredString(String prompt) {
        while (true) {
            String line = readRawLine(prompt).trim();
            if ("cancel".equalsIgnoreCase(line)) {
                throw new OperationCancelledException();
            }
            if (!line.isEmpty()) {
                return line;
            }
            println("  [!] Input cannot be empty (type 'cancel' to abort).");
        }
    }

    public String readOptionalString(String prompt, String defaultValue) {
        String line = readRawLine(prompt).trim();
        if ("cancel".equalsIgnoreCase(line)) {
            throw new OperationCancelledException();
        }
        return line.isEmpty() ? defaultValue : line;
    }

    public int readMenuChoice(String prompt, int min, int max) {
        while (true) {
            String raw = readRawLine(prompt).trim();
            try {
                int choice = Integer.parseInt(raw);
                if (choice >= min && choice <= max) {
                    return choice;
                }
            } catch (NumberFormatException ignored) {
                // Handled below
            }
            println("  [!] Please enter a number between " + min + " and " + max + ".");
        }
    }

    public int readInt(String prompt, int min, int max, Integer defaultValue) {
        while (true) {
            String raw = readRawLine(prompt).trim();
            if ("cancel".equalsIgnoreCase(raw)) {
                throw new OperationCancelledException();
            }
            if (raw.isEmpty() && defaultValue != null) {
                return defaultValue;
            }
            try {
                int value = Integer.parseInt(raw);
                if (value >= min && value <= max) {
                    return value;
                }
                println("  [!] Value must be between " + min + " and " + max + ".");
            } catch (NumberFormatException ex) {
                println("  [!] Please enter a valid integer (type 'cancel' to abort).");
            }
        }
    }

    public BigDecimal readPositiveMoney(String prompt) {
        while (true) {
            String raw = readRawLine(prompt).trim();
            if ("cancel".equalsIgnoreCase(raw)) {
                throw new OperationCancelledException();
            }
            try {
                BigDecimal amount = new BigDecimal(raw);
                if (amount.compareTo(BigDecimal.ZERO) > 0) {
                    return amount;
                }
                println("  [!] Amount must be greater than zero.");
            } catch (NumberFormatException ex) {
                println("  [!] Please enter a valid decimal amount (e.g. 2.50).");
            }
        }
    }

    public boolean readYesNo(String prompt, boolean defaultYes) {
        while (true) {
            String raw = readRawLine(prompt).trim().toLowerCase(Locale.ROOT);
            if (raw.isEmpty()) {
                return defaultYes;
            }
            if ("y".equals(raw) || "yes".equals(raw)) {
                return true;
            }
            if ("n".equals(raw) || "no".equals(raw)) {
                return false;
            }
            println("  [!] Please answer 'y' or 'n'.");
        }
    }

    public char[] readPassword(String prompt) {
        if (systemConsole != null) {
            char[] secret = systemConsole.readPassword("%s", prompt);
            if (secret == null) {
                throw new EndOfInputException();
            }
            return secret;
        }
        String line = readRawLine(prompt);
        return line.toCharArray();
    }

    public char[] readConfirmedNewPassword(String prompt, String confirmPrompt) {
        while (true) {
            char[] first = readPassword(prompt);
            if (first.length == 6 && "cancel".equalsIgnoreCase(new String(first))) {
                Arrays.fill(first, '\0');
                throw new OperationCancelledException();
            }
            char[] second = readPassword(confirmPrompt);
            if (Arrays.equals(first, second)) {
                Arrays.fill(second, '\0');
                return first;
            }
            Arrays.fill(first, '\0');
            Arrays.fill(second, '\0');
            println("  [!] Passwords did not match. Please try again.");
        }
    }

    public void pause() {
        readRawLine("Press Enter to continue...");
    }

    public static final class OperationCancelledException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    public static final class EndOfInputException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
