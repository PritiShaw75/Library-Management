package com.library.util;

import com.library.security.InputSanitizer;

import java.util.ArrayList;
import java.util.List;

/**
 * Clean ASCII table formatter for terminal output with truncation and injection neutralization.
 */
public final class TableFormatter {
    private TableFormatter() {
    }

    public static String format(String[] headers, List<String[]> rows, int[] maxWidths) {
        if (headers == null || headers.length == 0) {
            return "";
        }
        int cols = headers.length;
        int[] widths = new int[cols];
        for (int c = 0; c < cols; c++) {
            int maxAllowed = (maxWidths != null && c < maxWidths.length && maxWidths[c] > 3) ? maxWidths[c] : 40;
            widths[c] = Math.min(maxAllowed, InputSanitizer.sanitizeForLog(headers[c]).length());
        }

        List<String[]> safeRows = new ArrayList<>(rows.size());
        for (String[] row : rows) {
            String[] safeRow = new String[cols];
            for (int c = 0; c < cols; c++) {
                String rawCell = (row != null && c < row.length && row[c] != null) ? row[c] : "";
                String safeCell = InputSanitizer.sanitizeForLog(rawCell);
                int maxAllowed = (maxWidths != null && c < maxWidths.length && maxWidths[c] > 3) ? maxWidths[c] : 40;
                if (safeCell.length() > maxAllowed) {
                    safeCell = safeCell.substring(0, maxAllowed - 3) + "...";
                }
                safeRow[c] = safeCell;
                widths[c] = Math.max(widths[c], safeCell.length());
            }
            safeRows.add(safeRow);
        }

        StringBuilder sb = new StringBuilder();
        String border = buildBorder(widths);
        sb.append(border).append(System.lineSeparator());
        sb.append(buildRow(headers, widths)).append(System.lineSeparator());
        sb.append(border).append(System.lineSeparator());
        for (String[] safeRow : safeRows) {
            sb.append(buildRow(safeRow, widths)).append(System.lineSeparator());
        }
        sb.append(border);
        return sb.toString();
    }

    private static String buildBorder(int[] widths) {
        StringBuilder sb = new StringBuilder();
        sb.append('+');
        for (int w : widths) {
            sb.append("-".repeat(w + 2)).append('+');
        }
        return sb.toString();
    }

    private static String buildRow(String[] cells, int[] widths) {
        StringBuilder sb = new StringBuilder();
        sb.append('|');
        for (int c = 0; c < widths.length; c++) {
            String val = c < cells.length && cells[c] != null ? InputSanitizer.sanitizeForLog(cells[c]) : "";
            if (val.length() > widths[c]) {
                val = val.substring(0, widths[c]);
            }
            sb.append(' ').append(val).append(" ".repeat(widths[c] - val.length())).append(" |");
        }
        return sb.toString();
    }
}
