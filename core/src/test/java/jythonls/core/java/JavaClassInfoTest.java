package jythonls.core.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import jythonls.core.types.TypeKind;
import jythonls.core.types.TypeRef;
import org.junit.jupiter.api.Test;

class JavaClassInfoTest {
    private static final ClassIndex IDX = ClassIndexTest.jar("testlib.jar");

    private static Map<String, JavaMember> byName(JavaClassInfo ci, boolean statics) {
        Map<String, JavaMember> m = new HashMap<String, JavaMember>();
        for (JavaMember jm : ci.members(statics)) m.put(jm.name, jm);
        return m;
    }

    @Test
    void instanceMembersIncludeInheritedAndBeanProps() {
        Map<String, JavaMember> m = byName(IDX.classInfo("testlib.Account"), false);
        for (String n : new String[] {"getName", "setName", "name", "active", "baseMethod", "displayName", "toString"}) {
            assertTrue(m.containsKey(n), n);
        }
        assertEquals(JavaMember.Kind.BEAN_PROPERTY, m.get("name").kind);
        assertEquals(TypeRef.javaInstance("java.lang.String"), m.get("name").type);
        assertEquals(JavaMember.Kind.BEAN_PROPERTY, m.get("active").kind);
        assertEquals("testlib.Base", m.get("baseMethod").declaringClass);
        assertFalse(m.containsKey("MAX"));
    }

    @Test
    void staticViewHasStaticsAndInnerClasses() {
        Map<String, JavaMember> m = byName(IDX.classInfo("testlib.Account"), true);
        assertEquals(JavaMember.Kind.FIELD, m.get("MAX").kind);
        assertEquals(JavaMember.Kind.INNER_CLASS, m.get("Item").kind);
        assertFalse(m.containsKey("getName"));
        assertEquals(1, IDX.classInfo("testlib.Account").constructors().size());
    }

    @Test
    void overloadsAreAllListed() {
        assertEquals(3, IDX.classInfo("testlib.Account").named("set", false).size());
        for (JavaMember jm : IDX.classInfo("testlib.Account").named("set", false)) {
            if (jm.paramTypes.size() == 3) assertEquals("set(String, String, long) → void", jm.signature());
        }
    }

    @Test
    void genericsGiveElementTypes() {
        JavaClassInfo ci = IDX.classInfo("testlib.Account");
        TypeRef items = ci.named("items", false).get(0).type;
        assertEquals(TypeKind.JAVA_INSTANCE, items.kind);
        assertEquals("java.util.List", items.name);
        assertEquals(TypeRef.javaInstance("testlib.Account$Item"), items.element);
        TypeRef arr = ci.named("itemArray", false).get(0).type;
        assertEquals(TypeKind.JAVA_ARRAY, arr.kind);
        assertEquals(TypeRef.javaInstance("testlib.Account$Item"), arr.element);
    }

    @Test
    void iterableElementOfJdkTypes() {
        assertNull(IDX.classInfo("testlib.Account").iterableElement());
        ClassIndex jdk = new ClassIndex(java.util.Collections.<ClassSource>singletonList(new JdkClassSource()));
        assertNotNull(jdk.classInfo("java.util.ArrayList").iterableElement());
        assertTrue(jdk.classInfo("java.util.List").isInterface);
    }

    @Test
    void missingDependencyDegrades() {
        ClassIndex idx = ClassIndexTest.jar("testlib.broken");
        JavaClassInfo ci = idx.classInfo("testlib.broken.UsesMissing");
        assertNotNull(ci);
        assertEquals(1, ci.named("ok", false).size());
        assertEquals(TypeRef.javaInstance("java.lang.String"), ci.named("ok", false).get(0).type);
        for (JavaMember bad : ci.named("bad", false)) assertEquals(TypeKind.UNKNOWN, bad.type.kind);
        assertTrue(byName(ci, false).containsKey("toString"));
    }

    @Test
    void neverInitialises() {
        assertTrue(IDX.classesIn("testlib").contains("Explodes"));
        JavaClassInfo ci = IDX.classInfo("testlib.Explodes");
        assertNotNull(ci);
        assertTrue(byName(ci, true).containsKey("run"));
        assertTrue(byName(ci, true).containsKey("BOOM"));
        assertTrue(byName(ci, false).containsKey("instance"));
    }
}
