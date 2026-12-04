package annotate4j.core.tests.loader;

import annotate4j.core.HasInheritor;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.AmbiguousUntilEofException;
import annotate4j.core.validation.exceptions.MissingContainerSizeException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Tests for the explicit end-of-stream semantics of containers (issue 14).
 *
 * <p>A container field ({@code List}, {@code Map} or array) must declare how many elements it
 * holds: with {@code @ContainerSize(value = ...)} or {@code @ContainerSize(fieldName = ...)},
 * or — for "read until the end of the stream" — with {@code @ContainerSize(untilEof = true)}.
 * A container without {@code @ContainerSize} is a configuration error: the validator rejects
 * the structure and the loader fails fast with a meaningful {@code FieldReadException}
 * (previously the loader silently fell back to a magic {@code Long.MAX_VALUE} size that made
 * unsized arrays fail with a meaningless message while unsized lists/maps read until EOF).
 *
 * <p>For an until-EOF container an end of stream exactly between two elements is the normal
 * termination; an end of stream in the middle of an element means the stream is truncated and
 * raises a {@code FieldReadException} naming the field (previously a truncated file was
 * silently accepted with a partial last element).
 *
 * @author Eugene Savin
 */
public class EofSemanticsTest {

    // ------------------------------------------------------------------
    // A container without @ContainerSize is a configuration error
    // ------------------------------------------------------------------

    @Test
    public void testListWithoutContainerSizeIsConfigurationError() throws Exception {
        // two big-endian ints; pre-fix the list silently read until EOF
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UnsizedListStruct()).load();
            Assert.fail("a List without @ContainerSize must be rejected as a configuration error");
        } catch (FieldReadException e) {
            assertMentionsUntilEof(e, "data");
        }
    }

    @Test
    public void testMapWithoutContainerSizeIsConfigurationError() throws Exception {
        // one pair: NUL-terminated key 'k', big-endian int 5; pre-fix the map silently read until EOF
        byte[] data = {'k', 0, 0, 0, 0, 5};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UnsizedMapStruct()).load();
            Assert.fail("a Map without @ContainerSize must be rejected as a configuration error");
        } catch (FieldReadException e) {
            assertMentionsUntilEof(e, "map");
        }
    }

    @Test
    public void testArrayWithoutContainerSizeIsConfigurationError() throws Exception {
        // pre-fix the array failed with "container size ... exceeds ..." (the Long.MAX_VALUE
        // fallback leaked into the message) instead of naming the configuration problem
        byte[] data = {0, 0, 0, 1};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UnsizedArrayStruct()).load();
            Assert.fail("an array without @ContainerSize must be rejected as a configuration error");
        } catch (FieldReadException e) {
            assertMentionsUntilEof(e, "data");
        }
    }

    private static void assertMentionsUntilEof(FieldReadException e, String fieldName) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the configuration error must have a message");
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the container field '" + fieldName + "', got: " + message);
        Assert.assertTrue(message.contains("untilEof"),
                "the error must explain the @ContainerSize(untilEof = true) alternative, got: " + message);
    }

    // ------------------------------------------------------------------
    // The validator rejects containers without @ContainerSize
    // ------------------------------------------------------------------

    @Test(expectedExceptions = MissingContainerSizeException.class)
    public void testValidatorRejectsListWithoutContainerSize() throws Exception {
        new ValidatorImpl().validate(UnsizedListStruct.class);
    }

    @Test(expectedExceptions = MissingContainerSizeException.class)
    public void testValidatorRejectsMapWithoutContainerSize() throws Exception {
        new ValidatorImpl().validate(UnsizedMapStruct.class);
    }

    @Test(expectedExceptions = MissingContainerSizeException.class)
    public void testValidatorRejectsArrayWithoutContainerSize() throws Exception {
        new ValidatorImpl().validate(UnsizedArrayStruct.class);
    }

    // ------------------------------------------------------------------
    // untilEof = true: uniform read-until-EOF for List, Map and arrays
    // ------------------------------------------------------------------

    @Test
    public void testUntilEofListReadsAllElements() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofListStruct()).load();
        Assert.assertEquals(((UntilEofListStruct) result).getData(), List.of(1, 2, 3),
                "an until-EOF list must read every element up to the end of the stream");
    }

    @Test
    public void testUntilEofMapReadsAllPairs() throws Exception {
        // 'a' NUL 1, 'b' NUL 2
        byte[] data = {'a', 0, 0, 0, 0, 1, 'b', 0, 0, 0, 0, 2};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofMapStruct()).load();
        Map<String, Integer> map = ((UntilEofMapStruct) result).getMap();
        Assert.assertEquals(map.size(), 2, "an until-EOF map must read every pair up to the end of the stream");
        Assert.assertEquals(map.get("a"), Integer.valueOf(1));
        Assert.assertEquals(map.get("b"), Integer.valueOf(2));
    }

    @Test
    public void testUntilEofIntArrayReadsAllElements() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofIntArrayStruct()).load();
        Assert.assertEquals(((UntilEofIntArrayStruct) result).getData(), new int[]{1, 2, 3},
                "an until-EOF int array must read every element up to the end of the stream");
    }

    @Test
    public void testUntilEofByteArrayReadsAllBytes() throws Exception {
        byte[] data = {10, 20, 30, 40, 50};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofByteArrayStruct()).load();
        Assert.assertEquals(((UntilEofByteArrayStruct) result).getData(), new byte[]{10, 20, 30, 40, 50},
                "an until-EOF byte array must read every remaining byte of the stream");
    }

    @Test
    public void testUntilEofStringArrayReadsAllElements() throws Exception {
        byte[] data = {'a', 0, 'b', 'b', 0};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofStringArrayStruct()).load();
        Assert.assertEquals(((UntilEofStringArrayStruct) result).getData(), new String[]{"a", "bb"},
                "an until-EOF object array must read every element up to the end of the stream");
    }

    // ------------------------------------------------------------------
    // EOF exactly between elements: normal termination of an until-EOF container
    // ------------------------------------------------------------------

    @Test
    public void testEofBetweenUntilEofListElementsTerminatesNormally() throws Exception {
        // exactly two elements, no trailing bytes: the EOF hits the boundary before element 3
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofListStruct()).load();
        Assert.assertEquals(((UntilEofListStruct) result).getData(), List.of(1, 2),
                "an EOF between two elements of an until-EOF container is the normal termination");
    }

    @Test
    public void testEmptyStreamYieldsEmptyUntilEofList() throws Exception {
        Object result = new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new UntilEofListStruct()).load();
        Assert.assertEquals(((UntilEofListStruct) result).getData(), List.of(),
                "an empty stream is a valid empty until-EOF container");
    }

    // ------------------------------------------------------------------
    // EOF in the middle of an element: truncated stream
    // ------------------------------------------------------------------

    @Test
    public void testTruncatedNestedListElementThrowsTruncatedStream() throws Exception {
        // one full Pair (8 bytes) followed by 6 bytes of the next one (int a + half of int b)
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3, 0, 0};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofPairListStruct()).load();
            Assert.fail("an EOF in the middle of a list element must raise a truncated-stream error, "
                    + "not silently accept the file with a partial last element");
        } catch (FieldReadException e) {
            assertTruncated(e, "pairs");
        }
    }

    @Test
    public void testTruncatedScalarListElementThrowsTruncatedStream() throws Exception {
        // one full int (4 bytes) followed by half of the next one
        byte[] data = {0, 0, 0, 1, 0, 0};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofListStruct()).load();
            Assert.fail("an EOF in the middle of a scalar list element must raise a truncated-stream error");
        } catch (FieldReadException e) {
            assertTruncated(e, "data");
        }
    }

    @Test
    public void testTruncatedMapPairThrowsTruncatedStream() throws Exception {
        // key 'k' NUL followed by only 2 bytes of the 4-byte value
        byte[] data = {'k', 0, 0, 0};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofMapStruct()).load();
            Assert.fail("an EOF in the middle of a map pair must raise a truncated-stream error");
        } catch (FieldReadException e) {
            assertTruncated(e, "map");
        }
    }

    @Test
    public void testTruncatedUntilEofArrayThrowsTruncatedStream() throws Exception {
        // one full int followed by half of the next one
        byte[] data = {0, 0, 0, 1, 0, 0};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofIntArrayStruct()).load();
            Assert.fail("an EOF in the middle of an until-EOF array element must raise a truncated-stream error");
        } catch (FieldReadException e) {
            assertTruncated(e, "data");
        }
    }

    @Test
    public void testTruncatedUntilEofStringArrayThrowsTruncatedStream() throws Exception {
        // "a" NUL then "bb" without the terminator: the second string is cut off
        byte[] data = {'a', 0, 'b', 'b'};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofStringArrayStruct()).load();
            Assert.fail("an unterminated trailing string element must raise a truncated-stream error");
        } catch (FieldReadException e) {
            assertTruncated(e, "data");
        }
    }

    private static void assertTruncated(FieldReadException e, String fieldName) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the truncated-stream error must have a message");
        Assert.assertTrue(message.toLowerCase().contains("truncated"),
                "the error must say the stream is truncated, got: " + message);
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the container field '" + fieldName + "', got: " + message);
    }

    // ------------------------------------------------------------------
    // Validator acceptance of explicit until-EOF containers
    // ------------------------------------------------------------------

    @Test
    public void testUntilEofListAcceptedByValidator() throws Exception {
        new ValidatorImpl().validate(UntilEofListStruct.class);
    }

    @Test
    public void testUntilEofMapAndArraysAcceptedByValidator() throws Exception {
        new ValidatorImpl().validate(UntilEofMapStruct.class);
        new ValidatorImpl().validate(UntilEofIntArrayStruct.class);
        new ValidatorImpl().validate(UntilEofByteArrayStruct.class);
        new ValidatorImpl().validate(UntilEofStringArrayStruct.class);
    }

    @Test(expectedExceptions = AmbiguousUntilEofException.class)
    public void testUntilEofCombinedWithValueRejectedByValidator() throws Exception {
        new ValidatorImpl().validate(UntilEofWithValueStruct.class);
    }

    @Test
    public void testUntilEofCombinedWithValueFailsFastAtLoadTime() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new UntilEofWithValueStruct()).load();
            Assert.fail("@ContainerSize(untilEof = true) combined with value() must fail fast at load time");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains("untilEof"),
                    "the error must name the conflicting untilEof declaration, got: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Pinned behavior that must not change
    // ------------------------------------------------------------------

    @Test
    public void testEofInSizedContainerStillPropagates() throws Exception {
        // @ContainerSize(3) but the stream holds only one int: a sized container must not
        // treat EOF as normal termination
        byte[] data = {0, 0, 0, 1};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new SizedListStruct()).load();
            Assert.fail("an EOF inside a sized container must propagate as a failure");
        } catch (FieldReadException e) {
            Assert.assertNotNull(e.getMessage());
        }
    }

    /**
     * Pins the partial-instance behavior for an EOF on the first field of a subclass after a
     * ClassSwitcher switch (the case the removed {@code new Object()} parent sentinel and its
     * TODO comment were about): the parent fields were already read, so the record is
     * genuinely truncated and the exception must carry the partially created inheritor.
     */
    @Test
    public void testPartialInstanceOnEofAfterClassSwitchFirstField() throws Exception {
        // one byte: the tag read by the base class; the subclass int field hits the EOF
        byte[] data = {7};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new SwitchBase()).load();
            Assert.fail("an EOF on the first subclass field after a class switch must fail the load");
        } catch (FieldReadException e) {
            Object partial = e.getPartialCreatedInstance();
            Assert.assertNotNull(partial,
                    "the parent fields were read before the switch, so the exception must carry "
                            + "the partially created inheritor instance");
            Assert.assertTrue(partial instanceof SwitchChild,
                    "the partial instance must be the switched inheritor, got: " + partial.getClass().getName());
            Assert.assertEquals(((SwitchChild) partial).getTag(), (byte) 7,
                    "the fields read before the switch must be present in the partial instance");
        }
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class UnsizedListStruct {
        @FieldOrder(index = 1)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class UnsizedMapStruct {
        @FieldOrder(index = 1)
        private Map<String, Integer> map;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class UnsizedArrayStruct {
        @FieldOrder(index = 1)
        private int[] data;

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

    public static class UntilEofMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private Map<String, Integer> map;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class UntilEofIntArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class UntilEofByteArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private byte[] data;

        public byte[] getData() {
            return data;
        }

        public void setData(byte[] data) {
            this.data = data;
        }
    }

    public static class UntilEofStringArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private String[] data;

        public String[] getData() {
            return data;
        }

        public void setData(String[] data) {
            this.data = data;
        }
    }

    public static class UntilEofWithValueStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true, value = 2)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class SizedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 3)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class Pair {
        @FieldOrder(index = 1)
        private int a;
        @FieldOrder(index = 2)
        private int b;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }
    }

    public static class UntilEofPairListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Pair> pairs;

        public List<Pair> getPairs() {
            return pairs;
        }

        public void setPairs(List<Pair> pairs) {
            this.pairs = pairs;
        }
    }

    public static class SwitchBase implements HasInheritor<SwitchBase> {
        @FieldOrder(index = 1)
        private byte tag;

        public byte getTag() {
            return tag;
        }

        public void setTag(byte tag) {
            this.tag = tag;
        }

        @Override
        public Class<? extends SwitchBase> getInheritor() {
            return SwitchChild.class;
        }

        @Override
        public Collection<Class<? extends SwitchBase>> getInheritors() {
            return List.of(SwitchChild.class);
        }
    }

    public static class SwitchChild extends SwitchBase {
        @FieldOrder(index = 2)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }
}
