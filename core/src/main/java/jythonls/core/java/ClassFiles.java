package jythonls.core.java;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Minimal class-file reading that needs no class loading. */
final class ClassFiles {
    private ClassFiles() {}

    /** The class's access flags, or -1 when the stream is null or not a class file. */
    static int accessFlags(InputStream in) {
        if (in == null) return -1;
        try (DataInputStream d = new DataInputStream(new java.io.BufferedInputStream(in))) {
            if (d.readInt() != 0xCAFEBABE) return -1;
            d.skipBytes(4);
            int n = d.readUnsignedShort();
            for (int i = 1; i < n; i++) {
                switch (d.readUnsignedByte()) {
                    case 1: d.skipBytes(d.readUnsignedShort()); break;
                    case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18: d.skipBytes(4); break;
                    case 5: case 6: d.skipBytes(8); i++; break;
                    case 7: case 8: case 16: case 19: case 20: d.skipBytes(2); break;
                    case 15: d.skipBytes(3); break;
                    default: return -1;
                }
            }
            return d.readUnsignedShort();
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }
}
