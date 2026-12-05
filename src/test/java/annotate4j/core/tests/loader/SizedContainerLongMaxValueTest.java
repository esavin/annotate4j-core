package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

/**
 * Tests for the separation of the container read MODE from the numeric container SIZE
 * (issue 04).
 *
 * <p>{@code Long.MAX_VALUE} used to be both a perfectly legal fixed/counter container size
 * and the internal until-EOF marker: the container read loops reconstructed the mode from
 * the number, so a sized container whose size happened to be {@code Long.MAX_VALUE} was
 * silently read as an until-EOF container — an end of stream at an element boundary was
 * accepted as normal termination instead of failing the load, and a sized array bypassed
 * the {@code > Integer.MAX_VALUE} allocation guard.
 *
 * <p>The mode must come from the {@code @ContainerSize} annotation itself
 * ({@code untilEof() = true}), never from the numeric size:
 * <ul>
 * <li>a sized List/Map with the size {@code Long.MAX_VALUE} fails with a
 * {@code FieldReadException} when the stream ends before all elements are read;</li>
 * <li>a sized array with the size {@code Long.MAX_VALUE} is rejected by the existing
 * {@code > Integer.MAX_VALUE} check before anything is read;</li>
 * <li>an explicit {@code untilEof = true} container keeps the until-EOF semantics,
 * including the empty stream.</li>
 * </ul>
 *
 * @author Eugene Savin
 */
public class SizedContainerLongMaxValueTest {

    private static final byte[] LONG_MAX_VALUE_BYTES =
            {0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};

    // ------------------------------------------------------------------
    // Sized List with the size Long.MAX_VALUE: EOF is a failure, not a normal termination
    // ------------------------------------------------------------------

    @Test
    public void testFixedLongMaxValueListThrowsOnEof() throws Exception {
        // the stream ends before the first element of a sized container: the load must
        // fail, not return an empty list as if the container were until-EOF
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new FixedMaxListStruct()).load();
            Assert.fail("a fixed-size list with the size Long.MAX_VALUE must not be read as until-EOF:"
                    + " the EOF before the first element must fail the load");
        } catch (FieldReadException e) {
            Assert.assertNotNull(e.getMessage(), "the EOF failure must have a message");
        }
    }

    @Test
    public void testCounterLongMaxValueListThrowsOnEof() throws Exception {
        // the reproduction from the issue: count = Long.MAX_VALUE, no element bytes at all;
        // pre-fix the EOF was accepted as the normal termination of an "until-EOF" list
        // and the loader returned an empty list
        try {
            new InputStreamLoader(new ByteArrayInputStream(LONG_MAX_VALUE_BYTES),
                    new CounterMaxListStruct()).load();
            Assert.fail("a counter-based list with the size Long.MAX_VALUE must not be read as until-EOF:"
                    + " the EOF before the first element must fail the load");
        } catch (FieldReadException e) {
            Assert.assertNotNull(e.getMessage(), "the EOF failure must have a message");
        }
    }

    @Test
    public void testCounterLongMaxValueListReadsElementsThenThrowsOnEof() throws Exception {
        // two real elements followed by the end of the stream: a sized container still
        // needs Long.MAX_VALUE elements, so the EOF after the second element is a failure
        byte[] data = {0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                0, 0, 0, 1, 0, 0, 0, 2};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new CounterMaxListStruct()).load();
            Assert.fail("a sized list must fail when the stream ends before all Long.MAX_VALUE"
                    + " elements are read, even after some elements were read successfully");
        } catch (FieldReadException e) {
            Assert.assertNotNull(e.getMessage(), "the EOF failure must have a message");
        }
    }

    // ------------------------------------------------------------------
    // Sized Map with the size Long.MAX_VALUE: EOF is a failure, not a normal termination
    // ------------------------------------------------------------------

    @Test
    public void testFixedLongMaxValueMapThrowsOnEof() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new FixedMaxMapStruct()).load();
            Assert.fail("a fixed-size map with the size Long.MAX_VALUE must not be read as until-EOF:"
                    + " the EOF before the first pair must fail the load");
        } catch (FieldReadException e) {
            Assert.assertNotNull(e.getMessage(), "the EOF failure must have a message");
        }
    }

    @Test
    public void testCounterLongMaxValueMapThrowsOnEof() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(LONG_MAX_VALUE_BYTES),
                    new CounterMaxMapStruct()).load();
            Assert.fail("a counter-based map with the size Long.MAX_VALUE must not be read as until-EOF:"
                    + " the EOF before the first pair must fail the load");
        } catch (FieldReadException e) {
            Assert.assertNotNull(e.getMessage(), "the EOF failure must have a message");
        }
    }

    // ------------------------------------------------------------------
    // Sized array with the size Long.MAX_VALUE: rejected by the > Integer.MAX_VALUE check
    // ------------------------------------------------------------------

    @Test
    public void testFixedLongMaxValueArrayRejectedBySizeCheck() throws Exception {
        // the stream holds two ints; pre-fix the array was silently read as until-EOF and
        // the size guard was bypassed entirely
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new FixedMaxArrayStruct()).load();
            Assert.fail("a fixed-size array with the size Long.MAX_VALUE must be rejected by the"
                    + " existing > Integer.MAX_VALUE check, not read as until-EOF");
        } catch (FieldReadException e) {
            assertSizeLimit(e, "data");
        }
    }

    @Test
    public void testCounterLongMaxValueArrayRejectedBySizeCheck() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(LONG_MAX_VALUE_BYTES),
                    new CounterMaxArrayStruct()).load();
            Assert.fail("a counter-based array with the size Long.MAX_VALUE must be rejected by the"
                    + " existing > Integer.MAX_VALUE check, not read as until-EOF");
        } catch (FieldReadException e) {
            assertSizeLimit(e, "data");
        }
    }

    private static void assertSizeLimit(FieldReadException e, String fieldName) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the size-limit error must have a message");
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the array field '" + fieldName + "', got: " + message);
        Assert.assertTrue(message.contains("exceeds") && message.contains(String.valueOf(Integer.MAX_VALUE)),
                "the error must come from the > Integer.MAX_VALUE size check, got: " + message);
    }

    // ------------------------------------------------------------------
    // Explicit untilEof = true keeps the until-EOF semantics
    // ------------------------------------------------------------------

    @Test
    public void testUntilEofListStillReadsUntilEndOfStream() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofListStruct()).load();
        Assert.assertEquals(((UntilEofListStruct) result).getData(), List.of(1, 2, 3),
                "an explicit until-EOF list must keep reading every element up to the end of the stream");
    }

    @Test
    public void testEmptyStreamStillYieldsEmptyUntilEofList() throws Exception {
        Object result = new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new UntilEofListStruct()).load();
        Assert.assertEquals(((UntilEofListStruct) result).getData(), List.of(),
                "an empty stream must still be a valid empty until-EOF container");
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class FixedMaxListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = Long.MAX_VALUE)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class CounterMaxListStruct {
        @FieldOrder(index = 1)
        private long count;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Integer> values;

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }
    }

    public static class FixedMaxMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = Long.MAX_VALUE)
        private Map<String, Integer> map;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class CounterMaxMapStruct {
        @FieldOrder(index = 1)
        private long count;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private Map<String, Integer> map;

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class FixedMaxArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = Long.MAX_VALUE)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class CounterMaxArrayStruct {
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

    public static class UntilEofListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }
}
