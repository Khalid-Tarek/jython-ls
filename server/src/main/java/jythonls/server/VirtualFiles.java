package jythonls.server;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import jythonls.core.Engine;

/** Materialises core virtual documents in a user cache so editors can open ordinary file URIs. */
final class VirtualFiles {
    private final File root;
    VirtualFiles(File root){this.root=root;}
    File root(){return root;}
    synchronized java.net.URI materialise(Engine engine,String uri)throws IOException{
        String text=engine.virtualDocument(uri);if(text==null)return null;
        String rel=uri.substring("jythonls:/".length());File f=new File(root,rel.replace('/',File.separatorChar));
        if(!f.getCanonicalPath().startsWith(root.getCanonicalPath()+File.separator))throw new IOException("Invalid virtual document URI");
        String hash;try{hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IOException(e);}
        File stamp=new File(f.getPath()+".sha256");if(!f.isFile()||!stamp.isFile()||!hash.equals(new String(Files.readAllBytes(stamp.toPath()),StandardCharsets.UTF_8))){Files.createDirectories(f.toPath().getParent());Files.write(f.toPath(),text.getBytes(StandardCharsets.UTF_8));Files.write(stamp.toPath(),hash.getBytes(StandardCharsets.UTF_8));f.setReadOnly();}
        return f.toURI();
    }
}
