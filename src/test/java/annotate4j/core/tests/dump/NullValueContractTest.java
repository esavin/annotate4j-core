package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The issue-12 null contract of the dumper: null has no stream representation (the loader
 * has no presence encoding), so EVERY null — the root object, a field value of any
 * supported kind, an array/list/map itself, a null element of a list, map or array, and a
 * map entry with a null key or value — must be rejected with a {@link FieldWriteException}
 * naming the full field path, before any byte of the value is written. No null may be
 * skipped silently (that desynchronizes the loader) and no null may escape as an unwrapped
 * {@code NullPointerException}.
 *
 * @author Eugene Savin
 */
public class NullValueContractTest {

    @Test
    public void testNullRootRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(null);
            Assert.fail("a null root object must be rejected with a FieldWriteException");
        } catch (FieldWriteException e) {
            Assert.assertNotNull(e.getMessage());
            Assert.assertTrue(e.getMessage().contains("null"),
                    "the error must state that null is not writable, got: " + e.getMessage());
        }
        Assert.assertEquals(bos.size(), 0, "a rejected null root must not write any bytes");
    }

    @Test
    public void testNullStringFieldRejected() throws Exception {
        assertNullRejected(new NullStringStruct(), "name");
    }

    @Test
    public void testNullBoxedByteFieldRejected() throws Exception {
        assertNullRejected(new NullBoxedByteStruct(), "value");
    }

    @Test
    public void testNullBoxedShortFieldRejected() throws Exception {
        assertNullRejected(new NullBoxedShortStruct(), "value");
    }

    @Test
    public void testNullBoxedIntegerFieldRejected() throws Exception {
        assertNullRejected(new NullBoxedIntegerStruct(), "value");
    }

    @Test
    public void testNullBoxedLongFieldRejected() throws Exception {
        assertNullRejected(new NullBoxedLongStruct(), "value");
    }

    @Test
    public void testNullNestedObjectRejected() throws Exception {
        assertNullRejected(new NullNestedStruct(), "inner");
    }

    @Test
    public void testNullNestedFieldReportsFullPath() throws Exception {
        // the null sits two levels deep: the error must name the full field path
        assertNullRejected(new DeepOuterStruct(), "mid.leaf.value");
    }

    @Test
    public void testNullListFieldRejected() throws Exception {
        assertNullRejected(new NullListStruct(), "values");
    }

    @Test
    public void testNullMapFieldRejected() throws Exception {
        assertNullRejected(new NullMapStruct(), "map");
    }

    @Test
    public void testNullPrimitiveArrayFieldRejected() throws Exception {
        assertNullRejected(new NullIntArrayStruct(), "values");
    }

    @Test
    public void testNullStringArrayFieldRejected() throws Exception {
        assertNullRejected(new NullStringArrayStruct(), "values");
    }

    @Test
    public void testNullObjectArrayFieldRejected() throws Exception {
        assertNullRejected(new NullObjectArrayStruct(), "items");
    }

    @Test
    public void testNullListElementRejected() throws Exception {
        NullListElementStruct toDump = new NullListElementStruct();
        toDump.getValues().add("a");
        toDump.getValues().add(null);
        toDump.getValues().add("b");
        assertNullRejected(toDump, "values[1]");
    }

    @Test
    public void testNullElementOfSizedListRejectedWhenSizeMatches() throws Exception {
        // @ContainerSize(3) equals the RAW size (nulls count, issue 06), so the size check
        // passes and the null element itself must be rejected - it must not be silently
        // skipped, which would write 2 elements for a declared size of 3
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new NullElementSizedListStruct());
            Assert.fail("a null element of a correctly sized list must be rejected with a FieldWriteException");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("values[1]"),
                    "the error must name the null element, got: " + e.getMessage());
        }
    }

    @Test
    public void testNullStringArrayElementRejected() throws Exception {
        assertNullRejected(new NullStringArrayElementStruct(), "values[1]");
    }

    @Test
    public void testNullObjectArrayElementRejected() throws Exception {
        assertNullRejected(new NullObjectArrayElementStruct(), "items[1]");
    }

    @Test
    public void testNullMapKeyRejected() throws Exception {
        NullMapKeyStruct toDump = new NullMapKeyStruct();
        toDump.getMap().put(null, 1);
        assertNullRejected(toDump, "map", "key");
    }

    @Test
    public void testNullMapValueRejected() throws Exception {
        NullMapValueStruct toDump = new NullMapValueStruct();
        toDump.getMap().put("a", null);
        assertNullRejected(toDump, "map", "value");
    }

    private static void assertNullRejected(Object obj, String... messageParts) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(obj);
            Assert.fail("a null value must be rejected with a FieldWriteException, not written silently");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message);
            for (String part : messageParts) {
                Assert.assertTrue(message.contains(part),
                        "the error must mention \"" + part + "\", got: " + message);
            }
        }
    }

    public static class NullStringStruct {
        @FieldOrder(index = 1)
        private String name = null;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class NullBoxedByteStruct {
        @FieldOrder(index = 1)
        private Byte value = null;

        public Byte getValue() {
            return value;
        }

        public void setValue(Byte value) {
            this.value = value;
        }
    }

    public static class NullBoxedShortStruct {
        @FieldOrder(index = 1)
        private Short value = null;

        public Short getValue() {
            return value;
        }

        public void setValue(Short value) {
            this.value = value;
        }
    }

    public static class NullBoxedIntegerStruct {
        @FieldOrder(index = 1)
        private Integer value = null;

        public Integer getValue() {
            return value;
        }

        public void setValue(Integer value) {
            this.value = value;
        }
    }

    public static class NullBoxedLongStruct {
        @FieldOrder(index = 1)
        private Long value = null;

        public Long getValue() {
            return value;
        }

        public void setValue(Long value) {
            this.value = value;
        }
    }

    public static class NullNestedStruct {
        @FieldOrder(index = 1)
        private Inner inner = null;

        public Inner getInner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }
    }

    public static class Inner {
        @FieldOrder(index = 1)
        private int v = 7;

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }
    }

    public static class DeepOuterStruct {
        @FieldOrder(index = 1)
        private Mid mid = new Mid();

        public Mid getMid() {
            return mid;
        }

        public void setMid(Mid mid) {
            this.mid = mid;
        }
    }

    public static class Mid {
        @FieldOrder(index = 1)
        private Leaf leaf = new Leaf();

        public Leaf getLeaf() {
            return leaf;
        }

        public void setLeaf(Leaf leaf) {
            this.leaf = leaf;
        }
    }

    public static class Leaf {
        @FieldOrder(index = 1)
        private String value = null;

        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    public static class NullListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<String> values = null;

        public List<String> getValues() {
            return values;
        }

        public void setValues(List<String> values) {
            this.values = values;
        }
    }

    public static class NullMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private Map<String, Integer> map = null;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class NullIntArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private int[] values = null;

        public int[] getValues() {
            return values;
        }

        public void setValues(int[] values) {
            this.values = values;
        }
    }

    public static class NullStringArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private String[] values = null;

        public String[] getValues() {
            return values;
        }

        public void setValues(String[] values) {
            this.values = values;
        }
    }

    public static class NullObjectArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Item[] items = null;

        public Item[] getItems() {
            return items;
        }

        public void setItems(Item[] items) {
            this.items = items;
        }
    }

    public static class Item {
        @FieldOrder(index = 1)
        private int v = 1;

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }
    }

    public static class NullListElementStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<String> values = new ArrayList<>();

        public List<String> getValues() {
            return values;
        }

        public void setValues(List<String> values) {
            this.values = values;
        }
    }

    public static class NullElementSizedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(3)
        private List<String> values = Arrays.asList("a", null, "b");

        public List<String> getValues() {
            return values;
        }

        public void setValues(List<String> values) {
            this.values = values;
        }
    }

    public static class NullStringArrayElementStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private String[] values = {"a", null};

        public String[] getValues() {
            return values;
        }

        public void setValues(String[] values) {
            this.values = values;
        }
    }

    public static class NullObjectArrayElementStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private Item[] items = {new Item(), null};

        public Item[] getItems() {
            return items;
        }

        public void setItems(Item[] items) {
            this.items = items;
        }
    }

    public static class NullMapKeyStruct {
        @FieldOrder(index = 1)
        private int count = 1;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private Map<String, Integer> map = new LinkedHashMap<>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class NullMapValueStruct {
        @FieldOrder(index = 1)
        private int count = 1;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private Map<String, Integer> map = new LinkedHashMap<>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }
}
