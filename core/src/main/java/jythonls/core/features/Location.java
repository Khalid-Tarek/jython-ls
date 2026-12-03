package jythonls.core.features;

import jythonls.core.Range;

/** A place in a document: the analysed file or a virtual {@code jythonls:} document. */
public final class Location {
    public final String uri;
    public final Range range;

    public Location(String uri, Range range) {
        this.uri = uri;
        this.range = range;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Location && uri.equals(((Location) o).uri) && range.equals(((Location) o).range);
    }

    @Override
    public int hashCode() { return uri.hashCode() * 31 + range.hashCode(); }

    @Override
    public String toString() { return uri + ":" + range; }
}
