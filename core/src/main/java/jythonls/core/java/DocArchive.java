package jythonls.core.java;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * One doc path: a zip or jar, or a directory. Files are read by their path inside it ({@code java/lang/String.java},
 * {@code java/lang/String.html}); nothing is touched until the first read. An entry is also found under a leading
 * folder of any depth in a zip (a JDK {@code src.zip} keeps a module folder first: {@code java.base/java/lang/...},
 * Javadoc zips often an {@code apidocs/} folder), and in a directory under {@code api/}, {@code docs/api/},
 * {@code apidocs/}, {@code src/}, {@code src/main/java/} or a module folder.
 */
final class DocArchive {
    private static final AtomicInteger OPENED = new AtomicInteger();
    private static final String[] DIR_PREFIXES = {"", "api/", "docs/api/", "apidocs/", "src/", "src/main/java/"};

    private final File file;

    DocArchive(File file) { this.file = file; }

    /** How many reads touched the file system, for tests of laziness. */
    static int opened() { return OPENED.get(); }

    /** UTF-8 text of the entry, or null when there is none. Never throws. */
    String read(String rel) {
        try {
            if (file.isDirectory()) {
                OPENED.incrementAndGet();
                return readDirectory(rel);
            }
            if (!file.isFile()) return null;
            OPENED.incrementAndGet();
            return readZip(rel);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private String readDirectory(String rel) throws IOException {
        for (String pre : DIR_PREFIXES) {
            File f = new File(file, pre + rel);
            if (f.isFile()) return text(f);
        }
        File[] modules = file.listFiles(); // an extracted src.zip: one folder per module
        if (modules != null) {
            for (File d : modules) {
                if (d.isDirectory() && d.getName().indexOf('.') > 0) {
                    File f = new File(d, rel);
                    if (f.isFile()) return text(f);
                }
            }
        }
        return null;
    }

    private static String text(File f) throws IOException {
        return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    // ponytail: a miss scans the whole entry list (tens of thousands for a JDK src.zip, about a millisecond);
    // misses are cached by the callers per class. Upgrade path: index the names once per archive.
    private String readZip(String rel) throws IOException {
        try (ZipFile z = new ZipFile(file)) {
            ZipEntry e = z.getEntry(rel);
            if (e == null) {
                String tail = "/" + rel;
                for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                    ZipEntry c = en.nextElement();
                    if (!c.isDirectory() && c.getName().endsWith(tail)) {
                        e = c;
                        break;
                    }
                }
            }
            if (e == null) return null;
            try (InputStream in = z.getInputStream(e)) {
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) buf.write(b, 0, n);
                return new String(buf.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }
}
