package testlib;

import java.util.ArrayList;
import java.util.List;

public class Account extends Base implements Named {
    public static final int MAX = 10;
    private String name;

    /** Returns the account name. */
    public String getName() { return name; }

    /** Sets the account name. */
    public void setName(String name) { this.name = name; }

    /** Tells whether the account is active. */
    public boolean isActive() { return true; }

    /** Sets a string value. */
    public void set(String key, String value) {}

    /** Sets an integer value. */
    public void set(String key, int value) {}

    /**
     * Sets a value with flags. Second sentence is ignored.
     * @param key the attribute key
     * @param value the new value
     * @param flags access flags
     */
    public void set(String key, String value, long flags) {}

    /** Lists the items. */
    public List<Item> items() { return new ArrayList<Item>(); }

    public Item[] itemArray() { return new Item[0]; }

    public Account child(String rel) { return new Account(); }

    /** Shows the <b>display</b> name, {@code null} when unset. */
    @Override
    public String displayName() { return name; }

    public static class Item {
        public String getCode() { return "c"; }
    }
}
