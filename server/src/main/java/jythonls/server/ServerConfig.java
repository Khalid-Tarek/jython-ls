package jythonls.server;

import com.google.gson.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import jythonls.core.EngineConfig;
import jythonls.core.host.HostHookAdapter;
import jythonls.core.types.TypeRef;

final class ServerConfig {
    final File root;
    final List<String> classpath=new ArrayList<>();
    final List<String> docPaths=new ArrayList<>();
    String jythonHome;
    final Map<String,String> globals=new LinkedHashMap<>();
    boolean hints=true;
    final List<String> problems=new ArrayList<>();
    private ServerConfig(File root){this.root=root;}
    static ServerConfig load(File root,JsonElement init){ServerConfig c=new ServerConfig(root==null?new File("."):root);JsonObject file=null;File f=new File(c.root,".jython-ls.json");if(f.isFile())try(Reader r=Files.newBufferedReader(f.toPath())){JsonElement e=JsonParser.parseReader(r);if(e.isJsonObject())file=e.getAsJsonObject();else c.problems.add(".jython-ls.json must contain an object");}catch(Exception e){c.problems.add("Could not read .jython-ls.json: "+e.getMessage());}else{} JsonObject merged=file==null?new JsonObject():file.deepCopy();if(init!=null&&init.isJsonObject())init.getAsJsonObject().entrySet().forEach(e->merged.add(e.getKey(),e.getValue())); c.apply(merged); return c;}
    ServerConfig merge(JsonElement settings){if(settings!=null&&settings.isJsonObject())apply(settings.getAsJsonObject());return this;}
    private void apply(JsonObject o){if(o.has("jythonls")&&o.get("jythonls").isJsonObject())o=o.getAsJsonObject("jythonls"); if(o.has("classpath")&&o.get("classpath").isJsonArray()){classpath.clear();for(JsonElement e:o.getAsJsonArray("classpath"))if(e.isJsonPrimitive())classpath.add(e.getAsString());} if(o.has("docPaths")&&o.get("docPaths").isJsonArray()){docPaths.clear();for(JsonElement e:o.getAsJsonArray("docPaths"))if(e.isJsonPrimitive())docPaths.add(e.getAsString());} if(o.has("jythonHome"))jythonHome=o.get("jythonHome").isJsonNull()?null:o.get("jythonHome").getAsString(); if(o.has("hints"))hints=o.get("hints").getAsBoolean(); if(o.has("globals")){globals.clear();JsonElement g=o.get("globals");if(g.isJsonObject())for(Map.Entry<String,JsonElement> e:g.getAsJsonObject().entrySet())globals.put(e.getKey(),e.getValue().isJsonNull()?null:e.getValue().getAsString());else if(g.isJsonArray())for(JsonElement e:g.getAsJsonArray())globals.put(e.getAsString(),null);} }
    EngineConfig toEngineConfig(){EngineConfig e=new EngineConfig();for(String p:classpath){File f=resolve(p);if(!f.exists()){problems.add("Classpath entry does not exist: "+f);continue;}if(f.isDirectory()){File[] jars=f.listFiles((d,n)->n.toLowerCase(Locale.ROOT).endsWith(".jar"));if(jars!=null)e.classpath.addAll(Arrays.asList(jars));}e.classpath.add(f);}for(String p:docPaths){File f=resolve(p);if(!f.exists())problems.add("docPaths entry does not exist: "+f);else e.docPaths.add(f);}if(jythonHome!=null&&!jythonHome.isEmpty()){File f=resolve(jythonHome);if(!f.exists())problems.add("jythonHome does not exist: "+f);else e.jythonHome=f;}e.hook=new HostHookAdapter(){public Map<String,TypeRef> globals(jythonls.core.host.DocumentContext ctx){Map<String,TypeRef> m=new LinkedHashMap<>();for(Map.Entry<String,String>x:globals.entrySet())m.put(x.getKey(),x.getValue()==null?TypeRef.unknown():TypeRef.javaInstance(x.getValue()));return m;}};return e;}
    private File resolve(String p){File f=new File(p);return f.isAbsolute()?f:new File(root,p);}
}
