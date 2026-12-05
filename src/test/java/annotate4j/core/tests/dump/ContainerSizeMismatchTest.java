package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Regression tests for issue 06: the dumper must verify the actual number of elements of a
 * sized (fixed or counter-based) List/Map/array field against {@code @ContainerSize} BEFORE
 * writing the first byte of the field, and reject a mismatch with a {@code FieldWriteException}
 * naming the field, the expected and the actual count. Previously the dumper wrote the whole
 * Java container regardless of the declared size while the loader reads exactly the declared
 * number of elements, so an oversized container silently swallowed the following fields on
 * load and an undersized one consumed the bytes of the next field.
 *
 * <p>The expected size is computed with the same algorithm as the loader
 * ({@code GenericLoader.getContainerReadSpec}): a fixed {@code value()}, or the counter field
 * with the unsigned-byte reinterpretation of a negative raw value in the byte range and the
 * {@code corrector} added afterwards. Null elements count toward the actual size (their
 * write policy is the issue-12 contract). Until-EOF containers have no declared size and are
 * written unchanged.
 *
 * @author Eugene Savin
 */
public class ContainerSizeMismatchTest {

    @Test
    public void testFixedSizeListWithTooManyElementsRejected() throws Exception {
        // the issue-06 reproduction: @ContainerSize(1) but the list holds 2 elements; the
        // dump used to succeed and the loader then read the second element as the trailer
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedListTooManyStruct());
            Assert.fail("a sized List with more elements than @ContainerSize declares must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "values", 1, 2);
        }
        Assert.assertEquals(bos.size(), 0,
                "the size check must run before the first byte of the container field is written");
    }

    @Test
    public void testFixedSizeListWithTooFewElementsRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedListTooFewStruct());
            Assert.fail("a sized List with fewer elements than @ContainerSize declares must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "values", 3, 1);
        }
        Assert.assertEquals(bos.size(), 0,
                "the size check must run before the first byte of the container field is written");
    }

    @Test
    public void testFixedSizeMapSizeMismatchRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedMapStruct());
            Assert.fail("a sized Map with more entries than @ContainerSize declares must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "map", 1, 2);
        }
        Assert.assertEquals(bos.size(), 0,
                "the size check must run before the first byte of the container field is written");
    }

    @Test
    public void testFixedSizeArraySizeMismatchRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedArrayStruct());
            Assert.fail("a sized array with more elements than @ContainerSize declares must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "values", 2, 3);
        }
        Assert.assertEquals(bos.size(), 0,
                "the size check must run before the first byte of the container field is written");
    }

    @Test
    public void testCounterBasedSizeMismatchRejectedBeforeFieldBytes() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new CounterListStruct(2, Arrays.asList(1, 2, 3)));
            Assert.fail("a counter-sized List with more elements than the counter declares must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "values", 2, 3);
        }
        Assert.assertEquals(bos.toByteArray(), new byte[]{0, 0, 0, 2},
                "only the counter field before the container may be written: the size check"
                        + " must run before the first byte of the container field");
    }

    @Test
    public void testUnsignedByteCounterWithCorrectorMismatchRejected() throws Exception {
        // byte counter -128 is the sign-extended form of the unsigned counter 128; with
        // corrector -127 the expected size is 1 (the loader's getContainerReadSpec algorithm)
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new UnsignedByteCounterStruct(Arrays.asList(1, 2)));
            Assert.fail("a list of 2 elements must not match the expected size 1");
        } catch (FieldWriteException e) {
            assertMismatch(e, "values", 1, 2);
        }
        Assert.assertEquals(bos.size(), 1,
                "only the byte counter before the container may be written");
    }

    @Test
    public void testUnsignedByteCounterWithCorrectorMatchAccepted() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new UnsignedByteCounterStruct(Arrays.asList(1)));
        Assert.assertEquals(bos.toByteArray(), new byte[]{(byte) 0x80, 0, 0, 0, 1},
                "a list whose size matches the unsigned-byte counter plus corrector must be written unchanged");
    }

    @Test
    public void testNullElementsCountTowardActualSize() throws Exception {
        // 3 raw elements, one of them null: the actual size is 3, not the 2 writable
        // elements - nulls must not implicitly reduce the actual count (issue 06)
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new NullElementListStruct());
            Assert.fail("a sized List whose raw size (counting nulls) differs from @ContainerSize must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "values", 2, 3);
        }
        Assert.assertEquals(bos.size(), 0,
                "the size check must run before the first byte of the container field is written");
    }

    @Test
    public void testCorrectlySizedContainerWithTrailerDumpsUnchanged() throws Exception {
        FixedListCorrectStruct toDump = new FixedListCorrectStruct();
        toDump.setValues(Arrays.asList(1, -2));
        toDump.setTrailer(0x01020304);

        byte[] data = dump(toDump);
        Assert.assertEquals(data, new byte[]{0, 0, 0, 1, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFE,
                        1, 2, 3, 4},
                "a correctly sized container must be written exactly as before");

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        FixedListCorrectStruct loaded = (FixedListCorrectStruct) new InputStreamLoader(in, new FixedListCorrectStruct()).load();
        Assert.assertEquals(loaded.getValues(), Arrays.asList(1, -2));
        Assert.assertEquals(loaded.getTrailer(), 0x01020304,
                "the trailer after a correctly sized container must stay in sync");
        Assert.assertEquals(in.available(), 0,
                "the load must consume the stream exactly to the end of the structure");
    }

    @Test
    public void testUntilEofContainerDumpsAllElements() throws Exception {
        UntilEofListStruct toDump = new UntilEofListStruct();
        toDump.setValues(Arrays.asList(1, 2, 3));

        byte[] data = dump(toDump);
        Assert.assertEquals(data.length, 12,
                "an until-EOF container has no declared size: every element must be written");

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        UntilEofListStruct loaded = (UntilEofListStruct) new InputStreamLoader(in, new UntilEofListStruct()).load();
        Assert.assertEquals(loaded.getValues(), Arrays.asList(1, 2, 3),
                "an until-EOF container must round-trip unchanged");
        Assert.assertEquals(in.available(), 0);
    }

    @Test
    public void testDumpOfLoadedPrefilledContainerWorks() throws Exception {
        // criterion: dump(load(bytes)) must not break on preinitialized containers - the
        // loader fills the empty prefilled list to exactly the declared size, so dumping
        // the loaded structure passes the new size check (non-empty prefilled containers
        // are the append-semantics contract of issue 28)
        PrefilledListStruct toDump = new PrefilledListStruct();
        toDump.getItems().addAll(Arrays.asList(5, 6));
        toDump.setTrailer(77);

        byte[] firstDump = dump(toDump);
        PrefilledListStruct loaded = (PrefilledListStruct) new InputStreamLoader(
                new ByteArrayInputStream(firstDump), new PrefilledListStruct()).load();
        Assert.assertEquals(loaded.getItems(), Arrays.asList(5, 6));
        Assert.assertEquals(loaded.getTrailer(), 77);

        byte[] secondDump = dump(loaded);
        Assert.assertEquals(secondDump, firstDump,
                "dump(load(bytes)) of a structure with a preinitialized container must reproduce the bytes");
    }

    private static void assertMismatch(FieldWriteException e, String fieldName, long expected, long actual) {
        String message = e.getMessage();
        Assert.assertNotNull(message);
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the field " + fieldName + ", got: " + message);
        Assert.assertTrue(message.contains("expected " + expected),
                "the error must name the expected size " + expected + ", got: " + message);
        Assert.assertTrue(message.contains("actual " + actual),
                "the error must name the actual size " + actual + ", got: " + message);
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    public static class FixedListTooManyStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<Integer> values = List.of(1, 2);

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class FixedListTooFewStruct {
        @FieldOrder(index = 1)
        @ContainerSize(3)
        private List<Integer> values = List.of(1);

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class FixedMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Map<String, Integer> map = new LinkedHashMap<>();

        {
            map.put("a", 1);
            map.put("b", 2);
        }

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class FixedArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private int[] values = {1, 2, 3};

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public int[] getValues() {
            return values;
        }

        public void setValues(int[] values) {
            this.values = values;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class CounterListStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Integer> values;

        @FieldOrder(index = 3)
        private int trailer = 0x01020304;

        public CounterListStruct() {
        }

        public CounterListStruct(int count, List<Integer> values) {
            this.count = count;
            this.values = values;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class UnsignedByteCounterStruct {
        @FieldOrder(index = 1)
        private byte count = (byte) 0x80; // unsigned 128

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -127) // expected size: 128 - 127 = 1
        private List<Integer> values;

        public UnsignedByteCounterStruct() {
        }

        public UnsignedByteCounterStruct(List<Integer> values) {
            this.values = values;
        }

        public byte getCount() {
            return count;
        }

        public void setCount(byte count) {
            this.count = count;
        }

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }
    }

    public static class NullElementListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private List<String> values = Arrays.asList("a", null, "b");

        public List<String> getValues() {
            return values;
        }

        public void setValues(List<String> values) {
            this.values = values;
        }
    }

    public static class FixedListCorrectStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private List<Integer> values;

        @FieldOrder(index = 2)
        private int trailer;

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class UntilEofListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> values;

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }
    }

    public static class PrefilledListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private List<Integer> items = new ArrayList<>();

        @FieldOrder(index = 2)
        private int trailer;

        public List<Integer> getItems() {
            return items;
        }

        public void setItems(List<Integer> items) {
            this.items = items;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }
}
