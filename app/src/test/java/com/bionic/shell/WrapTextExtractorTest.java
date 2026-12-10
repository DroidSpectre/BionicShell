package com.bionic.shell;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class WrapTextExtractorTest {

    @Test
    public void joinsWrappedRowsWithoutNewline() {
        WrapTextExtractor.Source source = source(
                new String[] { "abcd", "ef  " },
                new boolean[] { true, false },
                new boolean[] { false, false });
        assertEquals("abcdef", WrapTextExtractor.extractAll(source));
    }

    @Test
    public void keepsHardBreakAfterWrappedRow() {
        WrapTextExtractor.Source source = source(
                new String[] { "abcd", "ef  " },
                new boolean[] { true, false },
                new boolean[] { true, false });
        assertEquals("abcd\nef", WrapTextExtractor.extractAll(source));
    }

    @Test
    public void keepsTrailingSpaceAtWrappedBoundary() {
        WrapTextExtractor.Source source = source(
                new String[] { "abc ", "def " },
                new boolean[] { true, false },
                new boolean[] { false, false });
        assertEquals("abc def", WrapTextExtractor.extractAll(source));
    }

    @Test
    public void trimsTrailingSpacesOnCompletedRow() {
        WrapTextExtractor.Source source = source(
                new String[] { "abc " },
                new boolean[] { false },
                new boolean[] { false });
        assertEquals("abc", WrapTextExtractor.extractAll(source));
    }

    @Test
    public void extractsSelectionAcrossWrappedRows() {
        WrapTextExtractor.Source source = source(
                new String[] { "abcd", "efgh" },
                new boolean[] { true, false },
                new boolean[] { false, false });
        assertEquals("bcdef", WrapTextExtractor.extractRange(source, 0, 1, 1, 2));
    }

    @Test
    public void joinsFullWidthRowsWhenRequested() {
        WrapTextExtractor.Source source = source(
                new String[] { "abcd", "ef  " },
                new boolean[] { false, false },
                new boolean[] { false, false });
        assertEquals("abcdef", WrapTextExtractor.extractAll(source, true, true));
    }

    @Test
    public void fullWidthRowsStaySeparateByDefault() {
        WrapTextExtractor.Source source = source(
                new String[] { "abcd", "ef  " },
                new boolean[] { false, false },
                new boolean[] { false, false });
        assertEquals("abcd\nef", WrapTextExtractor.extractAll(source));
    }

    @Test
    public void extractAllKeepsContentWhitespace() {
        WrapTextExtractor.Source source = source(
                new String[] { "  ab", "cd  " },
                new boolean[] { true, false },
                new boolean[] { false, false });
        assertEquals("  abcd", WrapTextExtractor.extractAll(source));
    }

    @Test
    public void extractAllDropsBlankEdgeLines() {
        WrapTextExtractor.Source source = source(
                new String[] { "    ", "abcd", "    " },
                new boolean[] { false, true, false },
                new boolean[] { false, false, false });
        assertEquals("abcd", WrapTextExtractor.extractAll(source));
    }

    private static WrapTextExtractor.Source source(String[] rows, boolean[] wrapped,
            boolean[] hardBreak) {
        return new FakeSource(rows, wrapped, hardBreak);
    }

    private static final class FakeSource implements WrapTextExtractor.Source {
        private final String[] mRows;
        private final boolean[] mWrapped;
        private final boolean[] mHardBreak;
        private final int mColumns;

        FakeSource(String[] rows, boolean[] wrapped, boolean[] hardBreak) {
            mRows = rows;
            mWrapped = wrapped;
            mHardBreak = hardBreak;
            mColumns = rows.length == 0 ? 0 : rows[0].length();
        }

        public int getLineCount() {
            return mRows.length;
        }

        public int getColumns() {
            return mColumns;
        }

        public String getRowText(int line, int fromColumn, int toColumn) {
            String row = mRows[line];
            int from = Math.max(0, fromColumn);
            int to = Math.min(row.length(), toColumn);
            if (from >= to) {
                return "";
            }
            return row.substring(from, to);
        }

        public boolean isWrapped(int line) {
            return mWrapped[line];
        }

        public boolean hasHardBreak(int line) {
            return mHardBreak[line];
        }
    }
}
