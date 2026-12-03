package jythonls.core.infer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import jythonls.core.types.TypeRef;

/** Types of names plus which of them are bound, at one point of one scope. */
final class FlowState {
    final Map<String, TypeRef> types = new HashMap<String, TypeRef>();
    /** Bound on every path that reached this point. */
    final Set<String> assigned = new HashSet<String>();
    /** Bound on at least one path. */
    final Set<String> maybe = new HashSet<String>();
    /** Control cannot fall through (return, raise, break, continue). */
    boolean dead;

    FlowState copy() {
        FlowState s = new FlowState();
        s.types.putAll(types);
        s.assigned.addAll(assigned);
        s.maybe.addAll(maybe);
        s.dead = dead;
        return s;
    }

    void set(String name, TypeRef t) {
        types.put(name, t);
        assigned.add(name);
        maybe.add(name);
    }

    void remove(String name) {
        types.remove(name);
        assigned.remove(name);
        maybe.remove(name);
    }

    /**
     * Join of the branches that fall through. When none does the result is dead but still carries the
     * join of all of them, so code that runs anyway (a finally block) knows what was bound.
     */
    static FlowState merge(FlowState... branches) {
        boolean anyAlive = false;
        for (FlowState b : branches) anyAlive |= !b.dead;
        FlowState out = new FlowState();
        boolean first = true;
        for (FlowState b : branches) {
            if (anyAlive && b.dead) continue;
            if (first) {
                out.assigned.addAll(b.assigned);
                first = false;
            } else {
                out.assigned.retainAll(b.assigned);
            }
            out.maybe.addAll(b.maybe);
            for (Map.Entry<String, TypeRef> e : b.types.entrySet()) {
                TypeRef prev = out.types.get(e.getKey());
                out.types.put(e.getKey(), prev == null ? e.getValue() : TypeRef.union(prev, e.getValue()));
            }
        }
        out.dead = !anyAlive;
        return out;
    }
}
