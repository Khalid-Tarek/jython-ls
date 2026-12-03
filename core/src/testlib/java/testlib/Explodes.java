package testlib;

public class Explodes {
    public static final Object BOOM = init();
    private static Object init() { throw new IllegalStateException("must not initialise"); }
    public static void run() {}
    public void instance() {}
}
