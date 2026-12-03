package jythonls.core;

/** 0-based line and column, UTF-16 code units (LSP convention). */
public final class Range {
    public final int startLine, startCol, endLine, endCol;

    public Range(int startLine, int startCol, int endLine, int endCol) {
        this.startLine = startLine;
        this.startCol = startCol;
        this.endLine = endLine;
        this.endCol = endCol;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Range)) return false;
        Range r = (Range) o;
        return startLine == r.startLine && startCol == r.startCol
                && endLine == r.endLine && endCol == r.endCol;
    }

    @Override
    public int hashCode() {
        int h = startLine;
        h = 31 * h + startCol;
        h = 31 * h + endLine;
        return 31 * h + endCol;
    }

    @Override
    public String toString() {
        return startLine + ":" + startCol + "-" + endLine + ":" + endCol;
    }
}
