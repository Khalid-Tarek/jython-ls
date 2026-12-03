package testlib.broken;

public class UsesMissing {
    public String ok() { return "ok"; }
    public testlib.missing.Gone bad() { return null; }
}
