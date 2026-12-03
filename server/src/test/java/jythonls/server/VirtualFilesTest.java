package jythonls.server;

import static org.junit.jupiter.api.Assertions.*;
import java.io.File;
import java.nio.file.Files;
import jythonls.core.Engine;
import jythonls.core.EngineConfig;
import org.junit.jupiter.api.Test;

class VirtualFilesTest {
    @Test void writesOnceAndRoundTrips() throws Exception {
        File root=Files.createTempDirectory("jython-ls-vfs").toFile();
        try {
            VirtualFiles v=new VirtualFiles(root);
            java.net.URI first=v.materialise(new Engine(new EngineConfig()),"jythonls:/java/java/lang/String.java");
            assertNotNull(first); File file=new File(first); assertTrue(file.isFile()); assertTrue(Files.readString(file.toPath()).contains("class String"));
            long stamp=file.lastModified(); assertFalse(file.canWrite());
            assertEquals(first,v.materialise(new Engine(new EngineConfig()),"jythonls:/java/java/lang/String.java"));
            assertEquals(stamp,file.lastModified());
            assertNull(v.materialise(new Engine(new EngineConfig()),"jythonls:/java/../../escape.java"));
        } finally { root.delete(); }
    }
}
