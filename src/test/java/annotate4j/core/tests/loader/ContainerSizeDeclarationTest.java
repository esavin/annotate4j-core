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
 * Runtime tests for the {@code @ContainerSize} declaration rules (issue 16): the loader
 * resolves the declaration exactly like the validator — {@code value() == -1} means "no
 * fixed size", {@code value() >= 0} (including zero) is a valid fixed size, {@code value()
 * < -1} is a configuration error, the fixed size / counter field / until-EOF sources are
 * mutually exclusive, and the corrector is only allowed in the counter-based mode.
 *
 * <p>Every invalid declaration must fail with a {@code FieldReadException} BEFORE any
 * allocation or container loop. Pre-fix a negative fixed size produced an unchecked
 * {@code NegativeArraySizeException} for arrays and silently empty lists/maps, a zero fixed
 * value combined with {@code fieldName} silently ignored the counter, and a corrector in
 * the fixed or until-EOF mode was silently ignored.
 *
 * @author Eugene Savin
 */
public class ContainerSizeDeclarationTest {

    // ------------------------------------------------------------------
    // @ContainerSize(0) is a valid fixed size: an empty container
    // ------------------------------------------------------------------

    @Test
    public void testZeroFixedSizeLoadsEmptyList() throws Exception {
        Object result = load(new byte[0], new ZeroFixedListStruct());
        Assert.assertEquals(((ZeroFixedListStruct) result).getData(), List.of(),
                "@ContainerSize(0) must load an empty list");
    }

    @Test
    public void testZeroFixedSizeLoadsEmptyMap() throws Exception {
        Object result = load(new byte[0], new ZeroFixedMapStruct());
        Assert.assertTrue(((ZeroFixedMapStruct) result).getMap().isEmpty(),
                "@ContainerSize(0) must load an empty map");
    }

    @Test
    public void testZeroFixedSizeLoadsEmptyArray() throws Exception {
        Object result = load(new byte[0], new ZeroFixedArrayStruct());
        Assert.assertEquals(((ZeroFixedArrayStruct) result).getData().length, 0,
                "@ContainerSize(0) must load an empty array");
    }

    @Test
    public void testZeroFixedSizeLoadsEmptyString() throws Exception {
        Object result = load(new byte[0], new ZeroFixedStringStruct());
        Assert.assertEquals(((ZeroFixedStringStruct) result).getName(), "",
                "@ContainerSize(0) must load an empty string");
    }

    // ------------------------------------------------------------------
    // value() < -1: one typed error, before any allocation or loop
    // ------------------------------------------------------------------

    @Test
    public void testNegativeFixedSizeListRejected() throws Exception {
        // pre-fix: the read loop condition 'l < -5' was false immediately and the load
        // silently produced an empty list
        try {
            load(new byte[0], new NegativeFixedListStruct());
            Assert.fail("a fixed list size below -1 must be rejected with a FieldReadException"
                    + " before the container is read");
        } catch (FieldReadException e) {
            assertRejected(e, "data", "-5");
        }
    }

    @Test
    public void testNegativeFixedSizeMapRejected() throws Exception {
        // pre-fix: silently an empty map
        try {
            load(new byte[0], new NegativeFixedMapStruct());
            Assert.fail("a fixed map size below -1 must be rejected with a FieldReadException"
                    + " before the container is read");
        } catch (FieldReadException e) {
            assertRejected(e, "map", "-5");
        }
    }

    @Test
    public void testNegativeFixedSizeArrayRejected() throws Exception {
        // pre-fix: an unchecked NegativeArraySizeException from new int[-5]
        try {
            load(new byte[0], new NegativeFixedArrayStruct());
            Assert.fail("a fixed array size below -1 must be rejected with a FieldReadException"
                    + " before the array is allocated");
        } catch (FieldReadException e) {
            assertRejected(e, "data", "-5");
        }
    }

    // ------------------------------------------------------------------
    // a fixed value (including zero and negative) with fieldName is ambiguous
    // ------------------------------------------------------------------

    @Test
    public void testZeroValueWithCounterFieldRejected() throws Exception {
        // pre-fix: the fixed zero won silently and the counter was ignored
        try {
            load(new byte[] {0, 0, 0, 2, 0, 0, 0, 1, 0, 0, 0, 2}, new ZeroValueWithCounterStruct());
            Assert.fail("@ContainerSize(value = 0, fieldName = \"count\") must be rejected:"
                    + " the fixed size and the counter field are mutually exclusive");
        } catch (FieldReadException e) {
            assertRejected(e, "data", "count");
        }
    }

    @Test
    public void testPositiveValueWithCounterFieldRejected() throws Exception {
        try {
            load(new byte[] {0, 0, 0, 2, 0, 0, 0, 1, 0, 0, 0, 2}, new PositiveValueWithCounterStruct());
            Assert.fail("@ContainerSize(value = 1, fieldName = \"count\") must be rejected:"
                    + " the fixed size and the counter field are mutually exclusive");
        } catch (FieldReadException e) {
            assertRejected(e, "data", "count");
        }
    }

    // ------------------------------------------------------------------
    // corrector is only allowed in the counter-based mode
    // ------------------------------------------------------------------

    @Test
    public void testFixedValueWithCorrectorRejected() throws Exception {
        // pre-fix: the corrector was silently ignored and 2 elements were read
        try {
            load(new byte[] {0, 0, 0, 1, 0, 0, 0, 2}, new FixedValueWithCorrectorStruct());
            Assert.fail("@ContainerSize(value = 2, corrector = 1) must be rejected:"
                    + " the corrector applies only to the counter-based mode");
        } catch (FieldReadException e) {
            assertRejected(e, "data", "corrector");
        }
    }

    @Test
    public void testUntilEofWithCorrectorRejected() throws Exception {
        // pre-fix: the corrector was silently ignored and the list was read until EOF
        try {
            load(new byte[] {0, 0, 0, 1}, new UntilEofWithCorrectorStruct());
            Assert.fail("@ContainerSize(untilEof = true, corrector = 1) must be rejected:"
                    + " the corrector applies only to the counter-based mode");
        } catch (FieldReadException e) {
            assertRejected(e, "data", "corrector");
        }
    }

    @Test
    public void testCounterBasedCorrectorStillWorks() throws Exception {
        // pinned unchanged behavior: count = 3 with corrector -1 reads 2 elements
        Object result = load(new byte[] {0, 0, 0, 3, 0, 0, 0, 1, 0, 0, 0, 2},
                new CounterWithCorrectorStruct());
        Assert.assertEquals(((CounterWithCorrectorStruct) result).getData(), List.of(1, 2),
                "the counter-based corrector must keep working");
    }

    private static Object load(byte[] data, Object structure) throws Exception {
        return new InputStreamLoader(new ByteArrayInputStream(data), structure).load();
    }

    private static void assertRejected(FieldReadException e, String fieldName, String detail) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the declaration error must have a message");
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the container field '" + fieldName + "', got: " + message);
        Assert.assertTrue(message.contains(detail),
                "the error must mention '" + detail + "', got: " + message);
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class ZeroFixedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class ZeroFixedMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private Map<Integer, Integer> map;

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }
    }

    public static class ZeroFixedArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class ZeroFixedStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class NegativeFixedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(-5)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class NegativeFixedMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(-5)
        private Map<Integer, Integer> map;

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }
    }

    public static class NegativeFixedArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(-5)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class ZeroValueWithCounterStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(value = 0, fieldName = "count")
        private List<Integer> data;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class PositiveValueWithCounterStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1, fieldName = "count")
        private List<Integer> data;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class FixedValueWithCorrectorStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2, corrector = 1)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class UntilEofWithCorrectorStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true, corrector = 1)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class CounterWithCorrectorStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -1)
        private List<Integer> data;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }
}
