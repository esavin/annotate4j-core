package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.GenericLoader;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The size of an array field comes from the stream, and the sized array readers allocate
 * the whole array before the first element is read. A hostile or corrupted count used to
 * end the load with an {@code OutOfMemoryError} - an {@code Error}, not the declared
 * {@code FieldReadException}. An allocation that can not fit into the maximum heap could
 * never succeed, so it is rejected up front; on top of that an optional element limit
 * ({@code setMaxContainerElements}) caps every sized container.
 *
 * @author Eugene Savin
 */
public class HostileContainerSizeTest {

    /** A loader whose heap sanity check sees a fixed tiny heap, so the tests are deterministic. */
    private static class SmallHeapLoader extends InputStreamLoader {
        static final long HEAP = 4096;

        SmallHeapLoader(byte[] data, Object target) {
            super(new ByteArrayInputStream(data), target);
        }

        @Override
        protected long maxHeapBytes() {
            return HEAP;
        }
    }

    private static byte[] counted(short count, int payloadBytes) {
        return ByteBuffer.allocate(2 + payloadBytes).putShort(count).array();
    }

    private static FieldReadException expectHeapRejection(Object target, byte[] data, String fieldName) {
        try {
            new SmallHeapLoader(data, target).load();
            Assert.fail("the allocation of field '" + fieldName + "' must be rejected before the heap is exhausted");
            return null;
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("maximum heap"),
                    "the rejection must name the heap sanity check, got: " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains(fieldName),
                    "the rejection must name the field, got: " + e.getMessage());
            return e;
        }
    }

    private static FieldReadException expectLimitRejection(Object target, byte[] data, String fieldName) {
        SmallHeapLoader loader = new SmallHeapLoader(data, target);
        loader.setMaxContainerElements(2);
        try {
            loader.load();
            Assert.fail("the size of field '" + fieldName + "' must exceed the configured limit");
            return null;
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("exceeds the configured maximum 2"),
                    "the rejection must name the configured limit, got: " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains(fieldName),
                    "the rejection must name the field, got: " + e.getMessage());
            return e;
        }
    }

    // ------------------------------------------------------------------
    // the heap sanity check: an allocation that can never fit is rejected, not attempted
    // ------------------------------------------------------------------

    @Test
    public void testIntArrayThatCanNotFitTheHeapIsRejected() throws Exception {
        // 2000 ints = 8000 bytes > the 4096 byte "heap"
        expectHeapRejection(new IntArrayStruct(), counted((short) 2000, 0), "data");
    }

    @Test
    public void testByteArrayIsMeasuredWithOneBytePerElement() throws Exception {
        // 5000 bytes > 4096: rejected; 4000 bytes <= 4096: allocated and read
        expectHeapRejection(new ByteArrayStruct(), counted((short) 5000, 0), "data");
        ByteArrayStruct fits = (ByteArrayStruct) new SmallHeapLoader(counted((short) 4000, 4000), new ByteArrayStruct()).load();
        Assert.assertEquals(fits.getData().length, 4000);
    }

    @Test
    public void testShortAndLongArraysAreMeasuredWithTheirElementSize() throws Exception {
        // 3000 shorts = 6000 bytes; 1000 longs = 8000 bytes - both above the 4096 byte "heap"
        expectHeapRejection(new ShortArrayStruct(), counted((short) 3000, 0), "data");
        expectHeapRejection(new LongArrayStruct(), counted((short) 1000, 0), "data");
        // and both fit with 1000 / 400 elements
        Assert.assertEquals(((ShortArrayStruct) new SmallHeapLoader(counted((short) 1000, 2000), new ShortArrayStruct()).load()).getData().length, 1000);
        Assert.assertEquals(((LongArrayStruct) new SmallHeapLoader(counted((short) 400, 3200), new LongArrayStruct()).load()).getData().length, 400);
    }

    @Test
    public void testObjectArrayIsMeasuredWithOneReferencePerElement() throws Exception {
        // 1000 references = 8000 estimated bytes > the 4096 byte "heap"
        expectHeapRejection(new ItemArrayStruct(), counted((short) 1000, 0), "items");
    }

    @Test
    public void testArrayThatFitsTheHeapIsReadNormally() throws Exception {
        IntArrayStruct loaded = (IntArrayStruct) new SmallHeapLoader(
                ByteBuffer.allocate(6).putShort((short) 1).putInt(0x01020304).array(), new IntArrayStruct()).load();
        Assert.assertEquals(loaded.getData(), new int[]{0x01020304});
    }

    @Test
    public void testFixedSizeStringBufferIsRejectedToo() throws Exception {
        // the buffer of a fixed-size String is allocated in full before a byte is read
        expectHeapRejection(new FixedStringStruct(), counted((short) 5000, 0), "name");
        FixedStringStruct fits = (FixedStringStruct) new SmallHeapLoader(
                ByteBuffer.allocate(6).putShort((short) 3).put("abc".getBytes()).array(), new FixedStringStruct()).load();
        Assert.assertEquals(fits.getName(), "abc");
    }

    /** A loader whose heap sanity check never objects, so the JVM-length rule is tested alone. */
    private static class HugeHeapLoader extends InputStreamLoader {
        HugeHeapLoader(byte[] data, Object target) {
            super(new ByteArrayInputStream(data), target);
        }

        @Override
        protected long maxHeapBytes() {
            return Long.MAX_VALUE;
        }
    }

    @Test
    public void testArrayLengthTheJvmRefusesIsRejectedWhateverTheHeap() throws Exception {
        // Integer.MAX_VALUE - 1 and Integer.MAX_VALUE elements: the JVM refuses both with
        // "Requested array size exceeds VM limit" even on a huge heap
        for (long length : new long[]{Integer.MAX_VALUE - 1L, Integer.MAX_VALUE}) {
            byte[] data = ByteBuffer.allocate(8).putLong(length).array();
            try {
                new HugeHeapLoader(data, new CounterLongArrayStruct()).load();
                Assert.fail("an array of " + length + " elements must be rejected before the allocation");
            } catch (FieldReadException e) {
                Assert.assertTrue(e.getMessage().contains("does not allocate an array of " + length),
                        "the rejection must come from the JVM-length rule, got: " + e.getMessage());
            }
        }
    }

    @Test
    public void testTheLargestLengthTheJvmAllocatesReachesTheHeapCheck() throws Exception {
        // Integer.MAX_VALUE - 2 is the largest length the JVM allocates: it is not rejected
        // by the length rule but by the heap check of the small-heap loader
        byte[] data = ByteBuffer.allocate(8).putLong(Integer.MAX_VALUE - 2L).array();
        try {
            new SmallHeapLoader(data, new CounterLongArrayStruct()).load();
            Assert.fail("an int array of Integer.MAX_VALUE - 2 elements does not fit a 4096 byte heap");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("maximum heap"), e.getMessage());
        }
    }

    @Test
    public void testStringBufferLengthTheJvmRefusesIsRejectedWhateverTheHeap() throws Exception {
        // a fixed-size String of Integer.MAX_VALUE bytes: rejected on a huge heap as well
        byte[] data = ByteBuffer.allocate(4).putInt(Integer.MAX_VALUE).array();
        try {
            new HugeHeapLoader(data, new HugeStringStruct()).load();
            Assert.fail("a String buffer of Integer.MAX_VALUE bytes must be rejected before the allocation");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("does not allocate"), e.getMessage());
        }
    }

    public static class HugeStringStruct {
        @FieldOrder(index = 1)
        private int length;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "length")
        private String name;

        public int getLength() {
            return length;
        }

        public void setLength(int length) {
            this.length = length;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Test
    public void testSizeAboveIntegerMaxValueKeepsItsOriginalRejection() throws Exception {
        // the existing > Integer.MAX_VALUE guard of readArray runs first: the message stays
        // the one documented by SizedContainerLongMaxValueTest
        long count = Integer.MAX_VALUE + 1L;
        byte[] data = ByteBuffer.allocate(8).putLong(count).array();
        try {
            new SmallHeapLoader(data, new CounterLongArrayStruct()).load();
            Assert.fail("an array size above Integer.MAX_VALUE must stay rejected");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("exceeds " + Integer.MAX_VALUE),
                    "the > Integer.MAX_VALUE guard must report, got: " + e.getMessage());
        }
    }

    @Test
    public void testListsAndMapsAreNotSubjectToTheHeapCheck() throws Exception {
        // a list or a map grows element by element: nothing is allocated up front, so an
        // empty stream ends the load with the usual stream-EOF failure, not with the heap check
        Object[] targets = {new IntListStruct(), new IntMapStruct()};
        for (Object target : targets) {
            try {
                new SmallHeapLoader(counted((short) 2000, 0), target).load();
                Assert.fail("a sized container with no element bytes must fail on the end of the stream");
            } catch (FieldReadException e) {
                Assert.assertTrue(e.isStreamEof(), "the failure must be the stream end, got: " + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------
    // the optional element limit
    // ------------------------------------------------------------------

    @Test
    public void testConfiguredLimitRejectsArraysListsAndMaps() throws Exception {
        expectLimitRejection(new IntArrayStruct(), counted((short) 3, 12), "data");
        expectLimitRejection(new IntListStruct(), counted((short) 3, 12), "values");
        expectLimitRejection(new IntMapStruct(), counted((short) 3, 24), "table");
    }

    @Test
    public void testConfiguredLimitAllowsSizeWithinLimit() throws Exception {
        SmallHeapLoader loader = new SmallHeapLoader(counted((short) 2, 8), new IntListStruct());
        loader.setMaxContainerElements(2);
        Assert.assertEquals(((IntListStruct) loader.load()).getValues(), List.of(0, 0));
    }

    @Test
    public void testConfiguredLimitAppliesToTheWholeCloneTree() throws Exception {
        // the limit is set on the root loader and must reach the container of a nested
        // structure, because clones copy it at clone time: the outer list holds one
        // element whose own list declares 3 elements - above the limit
        byte[] nested = counted((short) 3, 12);
        byte[] data = ByteBuffer.allocate(2 + nested.length).putShort((short) 1).put(nested).array();
        SmallHeapLoader loader = new SmallHeapLoader(data, new OuterStruct());
        loader.setMaxContainerElements(2);
        try {
            loader.load();
            Assert.fail("the limit set on the root loader must apply to the nested container");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("exceeds the configured maximum 2"), e.getMessage());
            Assert.assertTrue(e.getMessage().contains("values"), e.getMessage());
        }
    }

    @Test
    public void testNegativeLimitIsRejected() {
        try {
            new SmallHeapLoader(new byte[0], new IntArrayStruct()).setMaxContainerElements(-1);
            Assert.fail("a negative limit must be rejected");
        } catch (IllegalArgumentException e) {
            Assert.assertTrue(e.getMessage().contains("-1"));
        }
    }

    @Test
    public void testDefaultIsNoLimit() {
        Assert.assertEquals(GenericLoader.DEFAULT_MAX_CONTAINER_ELEMENTS, Long.MAX_VALUE,
                "by default every previously readable size stays readable; only the heap sanity check is unconditional");
    }

    // ------------------------------------------------------------------
    // Test structures: every container is sized by the leading 'count' field
    // ------------------------------------------------------------------

    public static class IntArrayStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private int[] data;

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class ByteArrayStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public byte[] getData() {
            return data;
        }

        public void setData(byte[] data) {
            this.data = data;
        }
    }

    public static class ShortArrayStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private short[] data;

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public short[] getData() {
            return data;
        }

        public void setData(short[] data) {
            this.data = data;
        }
    }

    public static class LongArrayStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private long[] data;

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public long[] getData() {
            return data;
        }

        public void setData(long[] data) {
            this.data = data;
        }
    }

    public static class CounterLongArrayStruct {
        @FieldOrder(index = 1)
        private long count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private int[] data;

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class Item {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class ItemArrayStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private Item[] items;

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public Item[] getItems() {
            return items;
        }

        public void setItems(Item[] items) {
            this.items = items;
        }
    }

    public static class FixedStringStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private String name;

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class IntListStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Integer> values = new ArrayList<Integer>();

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public List<Integer> getValues() {
            return values;
        }
    }

    public static class IntMapStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private Map<Integer, Integer> table = new HashMap<Integer, Integer>();

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public Map<Integer, Integer> getTable() {
            return table;
        }
    }

    public static class OuterStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<IntListStruct> inners = new ArrayList<IntListStruct>();

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public List<IntListStruct> getInners() {
            return inners;
        }
    }
}
