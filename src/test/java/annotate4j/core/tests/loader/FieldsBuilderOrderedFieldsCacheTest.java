package annotate4j.core.tests.loader;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.bin.utils.FieldsBuilder;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Tests for the ordered-field cache behind {@code FieldsBuilder.buildFields(Object, Object)}
 * (loader performance plan, stage A). The ordered field array is computed once per
 * (instance class, parent class) pair and reused by every call, and the cached array must
 * stay invisible to the callers:
 * <ul>
 * <li>every call returns a fresh copy: a caller that writes into the returned array or
 * reorders it changes nothing but its own array — the next call, the next load and the
 * next dump see the original fields, exactly as when every call built its own array;</li>
 * <li>the entry of a class takes the ordered fields of its superclasses from their own
 * entries. That recursion must not re-enter the map being computed (a
 * {@code ConcurrentHashMap.computeIfAbsent} recursing into its own map fails with
 * "Recursive update"), and the order of the whole chain and of every part of it below a
 * parent class must stay the same;</li>
 * <li>the contract of {@code buildFields} holds for every legal parent, also for one that
 * is an ancestor of the instance class without being on its superclass chain (an array of
 * a supertype of the element type): the check of the parent runs once, before the cache,
 * and is not repeated by the walk up the hierarchy, which ends at {@code Object}.</li>
 * </ul>
 *
 * @author Eugene Savin
 */
public class FieldsBuilderOrderedFieldsCacheTest {

    private static final String[] RECORD_FIELDS = {"tag", "count", "value"};
    private static final String[] WHOLE_CHAIN = {"b", "c", "a"};
    private static final String[] BELOW_GRANDPARENT = {"b", "c"};
    private static final String[] BELOW_PARENT = {"c"};
    private static final String[] NO_FIELDS = {};

    @Test
    public void testWritingIntoTheReturnedArrayDoesNotReachTheNextCall() {
        OrderedRecord record = new OrderedRecord();
        Field[] first = FieldsBuilder.buildFields(record, null);
        Assert.assertEquals(fieldNames(first), RECORD_FIELDS,
                "precondition: the array holds the ordered fields of the record");
        Arrays.fill(first, null);

        Field[] second = FieldsBuilder.buildFields(record, null);
        Assert.assertNotSame(first, second, "every call must return an array of its own");
        Assert.assertEquals(fieldNames(second), RECORD_FIELDS,
                "a caller writing into the returned array must not change what the next call returns");
    }

    @Test
    public void testReorderingTheReturnedArrayDoesNotReachTheNextCall() {
        Field[] first = FieldsBuilder.buildFields(new OrderedRecord(), null);
        Collections.reverse(Arrays.asList(first));
        Assert.assertEquals(fieldNames(first), new String[]{"value", "count", "tag"},
                "precondition: the caller reordered its own array");

        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new OrderedRecord(), null)), RECORD_FIELDS,
                "a caller reordering the returned array must not change the order the next call returns");
    }

    @Test
    public void testModifyingTheReturnedArrayDoesNotReachTheNextLoadOrDump() throws Exception {
        Field[] fields = FieldsBuilder.buildFields(new OrderedRecord(), null);
        Arrays.fill(fields, null);
        Collections.reverse(Arrays.asList(fields));

        // stream: tag = 7, count = 9, value = 5
        byte[] recordBytes = orderedRecordBytes((byte) 7, 9, 5L);
        ByteArrayInputStream in = new ByteArrayInputStream(recordBytes);
        OrderedRecord loaded = (OrderedRecord) new InputStreamLoader(in, new OrderedRecord()).load();
        Assert.assertEquals(loaded.getTag(), 7, "the load must read the fields in the declared order");
        Assert.assertEquals(loaded.getCount(), 9, "the load must read the fields in the declared order");
        Assert.assertEquals(loaded.getValue(), 5L, "the load must read the fields in the declared order");
        Assert.assertEquals(in.available(), 0, "the load must consume exactly one record");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new OutputStreamBuilder(out).dump(loaded);
        Assert.assertEquals(out.toByteArray(), recordBytes,
                "the dump must write the fields in the declared order after a caller modified a returned array");
    }

    /**
     * The field of the grandparent has the HIGHEST index: the order is the index order
     * across the entries of all three levels, so an entry that merely appended its
     * declared fields to the inherited ones would return {@code a b c} here.
     */
    @Test
    public void testThreeLevelHierarchyKeepsTheOrderOfTheChainAndOfItsParts() {
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), null)), WHOLE_CHAIN,
                "the whole chain is ordered by index across all three levels");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), new Grandparent())),
                BELOW_GRANDPARENT, "only the fields below the grandparent");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), new Parent())), BELOW_PARENT,
                "only the field below the parent");

        // the same requests in another order: every part keeps its own order
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), new Parent())), BELOW_PARENT,
                "the part below the parent, asked again");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), null)), WHOLE_CHAIN,
                "the whole chain after the parts");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), new Grandparent())),
                BELOW_GRANDPARENT, "the part below the grandparent after the whole chain");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Parent(), null)), new String[]{"b", "a"},
                "the middle class on its own");
    }

    @Test
    public void testThreeLevelHierarchyLoads() throws Exception {
        // stream (big-endian ints): b = 1, c = 2, a = 3
        byte[] data = ints(1, 2, 3);
        ByteArrayInputStream in = new ByteArrayInputStream(data);
        Child loaded = (Child) new InputStreamLoader(in, new Child()).load();
        Assert.assertEquals(loaded.getB(), 1, "the field of the parent class comes first (index 1)");
        Assert.assertEquals(loaded.getC(), 2, "the field of the child class comes second (index 2)");
        Assert.assertEquals(loaded.getA(), 3, "the field of the grandparent class comes last (index 3)");
        Assert.assertEquals(in.available(), 0, "the load must consume exactly one record");
    }

    /**
     * A class switch reads the root as a whole chain and continues on the inheritor with
     * the root instance as the parent: the continuation load uses the entry of the child
     * below the parent class, so only the fields not read yet are taken from the stream.
     */
    @Test
    public void testLoadBelowTheParentAfterAClassSwitch() throws Exception {
        // stream (big-endian ints): b = 1, a = 10 read as a SwitchRoot (b, a), then c = 30
        byte[] data = ints(1, 10, 30);
        ByteArrayInputStream in = new ByteArrayInputStream(data);
        Object loaded = new InputStreamLoader(in, new SwitchRoot()).load();
        Assert.assertTrue(loaded instanceof SwitchChild, "the switcher must return the inheritor instance");
        SwitchChild child = (SwitchChild) loaded;
        Assert.assertEquals(child.getB(), 1, "the field read before the switch must survive it");
        Assert.assertEquals(child.getA(), 10, "the grandparent field read before the switch must survive it");
        Assert.assertEquals(child.getC(), 30, "the field below the parent class is read after the switch");
        Assert.assertEquals(in.available(), 0, "the load must consume exactly one record");
    }

    /**
     * A parent class may be an ancestor of the instance class without being on its
     * superclass chain: for an array, every array of a supertype of its element type is
     * one. The Javadoc of {@code buildFields} makes such a parent legal ("not an instance
     * of a class in {@code instance}'s hierarchy" is the only rejected case). The walk up
     * the hierarchy never meets that parent and ends at {@code Object}; an array declares
     * no field, so the result is empty — the same answer as without the cache.
     */
    @Test
    public void testParentArrayOutsideTheSuperclassChainIsALegalParent() {
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new String[0], new Object[0])), NO_FIELDS,
                "Object[] is an ancestor of String[] outside its superclass chain");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new int[2][], new Object[0])), NO_FIELDS,
                "Object[] is an ancestor of int[][] outside its superclass chain");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new String[0], new CharSequence[0])), NO_FIELDS,
                "CharSequence[] is an ancestor of String[] outside its superclass chain");
    }

    /**
     * The same through the loader: a load continued below such a parent object has nothing
     * to read below it and returns the instance it was given.
     */
    @Test
    public void testLoadWithAParentArrayOutsideTheSuperclassChainReturnsTheInstance() throws Exception {
        String[] structure = new String[0];
        Object loaded = new InputStreamLoader(new ByteArrayInputStream(new byte[0]), structure)
                .load(structure, new Object[0]);
        Assert.assertSame(loaded, structure,
                "a load below a legal parent outside the superclass chain must return the instance");
    }

    /**
     * A {@code null} instance is rejected with the documented
     * {@code IllegalArgumentException}, never with a bare {@code NullPointerException}
     * from the resolution of the instance class or from the cache. The instance is checked
     * before the parent: a parent outside the hierarchy changes nothing.
     */
    @Test
    public void testNullInstanceIsRejectedWithTheDocumentedException() {
        assertNullInstanceRejected(null, "no parent");
        assertNullInstanceRejected(new Object(), "an Object instance as the parent");
        assertNullInstanceRejected("not a parent", "a parent outside the hierarchy");
    }

    private static void assertNullInstanceRejected(Object parent, String parentDescription) {
        try {
            FieldsBuilder.buildFields(null, parent);
            Assert.fail("a null instance must be rejected (" + parentDescription + ")");
        } catch (IllegalArgumentException e) {
            Assert.assertEquals(e.getMessage(), "instance must not be null",
                    "the message for " + parentDescription);
        }
    }

    private static String[] fieldNames(Field[] fields) {
        String[] names = new String[fields.length];
        for (int i = 0; i < fields.length; i++) {
            Assert.assertNotNull(fields[i], "a returned array must hold only real fields");
            names[i] = fields[i].getName();
        }
        return names;
    }

    private static byte[] ints(int... values) {
        ByteBuffer buf = ByteBuffer.allocate(4 * values.length);
        for (int value : values) {
            buf.putInt(value);
        }
        return buf.array();
    }

    private static byte[] orderedRecordBytes(byte tag, int count, long value) {
        ByteBuffer buf = ByteBuffer.allocate(13);
        buf.put(tag);
        buf.putInt(count);
        buf.putLong(value);
        return buf.array();
    }

    public static class OrderedRecord {
        @FieldOrder(index = 2)
        private int count;
        @FieldOrder(index = 1)
        private byte tag;
        @FieldOrder(index = 3)
        private long value;

        public byte getTag() {
            return tag;
        }

        public void setTag(byte tag) {
            this.tag = tag;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public long getValue() {
            return value;
        }

        public void setValue(long value) {
            this.value = value;
        }
    }

    /** The grandparent: its field has the highest index, so it is read last. */
    public static class Grandparent {
        @FieldOrder(index = 3)
        private int a;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }
    }

    public static class Parent extends Grandparent {
        @FieldOrder(index = 1)
        private int b;

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }
    }

    public static class Child extends Parent {
        @FieldOrder(index = 2)
        private int c;

        public int getC() {
            return c;
        }

        public void setC(int c) {
            this.c = c;
        }
    }

    /** The root of a class switch: read as a whole chain, then continued on a child. */
    public static class SwitchRoot extends Grandparent implements HasSubclass<SwitchRoot> {
        @FieldOrder(index = 1)
        private int b;

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }

        @Override
        public Class<? extends SwitchRoot> getSubclass() {
            return SwitchChild.class;
        }

        @Override
        public Collection<Class<? extends SwitchRoot>> getSubclasses() {
            return List.of(SwitchChild.class);
        }
    }

    public static class SwitchChild extends SwitchRoot {
        @FieldOrder(index = 2)
        private int c;

        public int getC() {
            return c;
        }

        public void setC(int c) {
            this.c = c;
        }
    }
}
