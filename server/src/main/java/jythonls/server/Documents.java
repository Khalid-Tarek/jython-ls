package jythonls.server;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import jythonls.core.Analysis;
import jythonls.core.Engine;
import jythonls.core.host.DocumentContext;

final class Documents {
    static final class Doc { volatile int version; volatile String text; volatile Analysis analysis; Doc(int v,String t){version=v;text=t;} }
    private final Map<String,Doc> docs=new ConcurrentHashMap<>();
    String normalize(String uri){
        String s=uri.replace("%3A",":").replace("%3a",":");
        java.util.regex.Matcher drive=java.util.regex.Pattern.compile("(?i)^(file:/+)([a-z])(:/.*)$").matcher(s);
        if(drive.matches())s=drive.group(1)+drive.group(2).toUpperCase(java.util.Locale.ROOT)+drive.group(3);
        try{return URI.create(s).normalize().toString();}catch(Exception e){return s;}
    }
    Doc put(String uri,int version,String text){Doc d=new Doc(version,text);docs.put(normalize(uri),d);return d;}
    Doc get(String uri){return docs.get(normalize(uri));}
    void remove(String uri){docs.remove(normalize(uri));}
    Analysis analysis(String uri,Engine engine){Doc d=get(uri); if(d==null)return null; Analysis a=d.analysis;if(a==null||a.engine()!=engine)synchronized(d){if(d.analysis==null||d.analysis.engine()!=engine)d.analysis=engine.analyse(normalize(uri),d.text,DocumentContext.EMPTY);a=d.analysis;}return a;}
    Map<String,Doc> all(){return docs;}
}
