package client;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A save section is skipped only when its rows equal what the last COMMITTED save wrote. */
class CharacterSaveSkipTest {
    @Test
    @SuppressWarnings("unchecked")
    void skipsOnlyRowsACommittedSaveWrote() throws Exception {
        Constructor<Character> ctor = Character.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Character chr = ctor.newInstance();
        Method changed = Character.class.getDeclaredMethod("rowsChanged", String.class, List.class, Map.class);
        changed.setAccessible(true);
        Field savedField = Character.class.getDeclaredField("savedRows");
        savedField.setAccessible(true);
        Map<String, byte[]> saved = (Map<String, byte[]>) savedField.get(chr);

        List<Object[]> rows = List.of(new Object[]{1, "a", null, 5L}, new Object[]{2, "b", null, 6L});
        Map<String, byte[]> next = new HashMap<>();
        assertTrue((boolean) changed.invoke(chr, "s", rows, next)); // never saved: written
        assertTrue((boolean) changed.invoke(chr, "s", rows, new HashMap<>())); // that save rolled back (nothing kept): written again
        saved.putAll(next); // the commit
        assertFalse((boolean) changed.invoke(chr, "s", List.of(new Object[]{1, "a", null, 5L}, new Object[]{2, "b", null, 6L}), new HashMap<>())); // same rows: skipped
        assertTrue((boolean) changed.invoke(chr, "other", rows, new HashMap<>())); // per section
        assertTrue((boolean) changed.invoke(chr, "s", List.of(new Object[]{1, "a", null, 5L}, new Object[]{2, "b", null, 7L}), new HashMap<>())); // one value differs
        assertTrue((boolean) changed.invoke(chr, "s", java.util.Collections.singletonList(new Object[]{1, "a", null, 5L}), new HashMap<>())); // a row gone
        assertTrue((boolean) changed.invoke(chr, "s", List.of(new Object[]{1, "a", "", 5L}, new Object[]{2, "b", null, 6L}), new HashMap<>())); // null is not ""
        assertTrue((boolean) changed.invoke(chr, "s", java.util.Collections.singletonList(new Object[]{1, "a", null, 5L, 2, "b", null, 6L}), new HashMap<>())); // row boundaries count
    }
}
