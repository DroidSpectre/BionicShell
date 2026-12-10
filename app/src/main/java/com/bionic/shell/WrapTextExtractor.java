package com.bionic.shell;

public final class WrapTextExtractor {

    public interface Source {
        int getLineCount();

        int getColumns();

        String getRowText(int line, int fromColumn, int toColumn);

        boolean isWrapped(int line);

        boolean hasHardBreak(int line);
    }

    private WrapTextExtractor() {
    }

    public static String extractAll(Source source) {
        return extractAll(source, true, false);
    }

    public static String extractAll(Source source, boolean joinWrapped, boolean joinFullWidth) {
        int lines = source.getLineCount();
        if (lines <= 0) {
            return "";
        }
        return trimBlankEdges(extractRange(source, 0, 0, lines - 1, source.getColumns(),
                joinWrapped, joinFullWidth));
    }

    public static String extractRange(Source source, int startLine, int startColumn,
            int endLine, int endColumn) {
        return extractRange(source, startLine, startColumn, endLine, endColumn, true, false);
    }

    public static String extractRange(Source source, int startLine, int startColumn,
            int endLine, int endColumn, boolean joinWrapped, boolean joinFullWidth) {
        int lines = source.getLineCount();
        if (lines <= 0) {
            return "";
        }

        int firstLine = startLine;
        int firstColumn = startColumn;
        int lastLine = endLine;
        int lastColumn = endColumn;
        if (firstLine > lastLine || (firstLine == lastLine && firstColumn > lastColumn)) {
            int swapLine = firstLine;
            int swapColumn = firstColumn;
            firstLine = lastLine;
            firstColumn = lastColumn;
            lastLine = swapLine;
            lastColumn = swapColumn;
        }

        int columns = source.getColumns();
        firstLine = clamp(firstLine, 0, lines - 1);
        lastLine = clamp(lastLine, 0, lines - 1);
        firstColumn = clamp(firstColumn, 0, columns);
        lastColumn = clamp(lastColumn, 0, columns);

        StringBuilder result = new StringBuilder();
        for (int line = firstLine; line <= lastLine; line++) {
            int from = line == firstLine ? firstColumn : 0;
            int to = line == lastLine ? lastColumn : columns;
            boolean wrapped = source.isWrapped(line);
            boolean fullWidth = to == columns;
            String text = source.getRowText(line, from, to);
            if (wrapped && fullWidth) {
                result.append(text);
            } else {
                appendTrimmed(result, text);
            }
            if (line < lastLine) {
                if (source.hasHardBreak(line)
                        || shouldBreak(wrapped, fullWidth, text, joinWrapped, joinFullWidth)) {
                    result.append('\n');
                }
            }
        }
        return result.toString();
    }

    private static String trimBlankEdges(String text) {
        int start = 0;
        int end = text.length();
        while (start < end) {
            int lineEnd = text.indexOf('\n', start);
            if (lineEnd < 0) {
                lineEnd = end;
            }
            if (!isBlank(text, start, lineEnd)) {
                break;
            }
            start = lineEnd < end ? lineEnd + 1 : end;
        }
        while (end > start) {
            int lineStart = text.lastIndexOf('\n', end - 1) + 1;
            if (!isBlank(text, lineStart, end)) {
                break;
            }
            end = lineStart > start ? lineStart - 1 : start;
        }
        return text.substring(start, end);
    }

    private static boolean isBlank(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            char value = text.charAt(i);
            if (value != ' ' && value != '\t' && value != '\r') {
                return false;
            }
        }
        return true;
    }

    private static boolean shouldBreak(boolean wrapped, boolean fullWidth, String text,
            boolean joinWrapped, boolean joinFullWidth) {
        if (wrapped && joinWrapped) {
            return false;
        }
        if (fullWidth && joinFullWidth && endsWithText(text)) {
            return false;
        }
        return true;
    }

    private static boolean endsWithText(String text) {
        int length = text.length();
        return length > 0 && text.charAt(length - 1) != ' ';
    }

    private static void appendTrimmed(StringBuilder result, String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == ' ') {
            end--;
        }
        if (end > 0) {
            result.append(text, 0, end);
        }
    }

    private static int clamp(int value, int minimum, int maximum) {
        if (value < minimum) {
            return minimum;
        }
        if (value > maximum) {
            return maximum;
        }
        return value;
    }
}
