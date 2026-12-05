package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Regression tests for issue 01: an until-EOF container whose element is read successfully
 * but consumes no bytes looped forever — the loop terminates only on an end-of-stream
 * exception, and a zero-width element never requests the stream, so the container grew
 * without bound (out-of-memory on untrusted input, even on an empty stream).
 *
 * <p>The required behavior: after every successfully read until-EOF element (or map pair)
 * the loader compares the stream position with the element start and fails fast with a
 * {@code FieldReadException} when no byte was consumed — before the element is added to the
 * container. This must hold for {@code List}, {@code Map} and array containers, and for a
 * loader over a raw {@code DataInput}, where the exact byte position is unavailable and two
 * unknown (-1) positions must not be mistaken for a zero-byte read.
 *
 * <p>Safety limiter: a pre-fix run never terminates on its own, so {@link ZeroWidthElement}
 * counts its instantiations and throws after a small bound — the pre-fix failure is then a
 * fast, deterministic assertion error instead of a timeout or an out-of-memory crash. The
 * {@code timeOut} attribute of every reproduction test is a second safety net.
 *
 * @author Eugene Savin
 */
public class UntilEofZeroProgressTest {

    @BeforeMethod
    public void resetLimiter() {
        ZeroWidthElement.resetLimiter();
    }

    // ------------------------------------------------------------------
    // Zero-width until-EOF elements must fail fast, not loop forever
    // ------------------------------------------------------------------

    @Test(timeOut = 10000)
    public void testUntilEofListWithZeroWidthElementFailsFast() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new UntilEofZeroWidthListStruct()).load();
            Assert.fail("an until-EOF list of zero-width elements must fail fast, "
                    + "not add elements forever");
        } catch (FieldReadException e) {
            assertZeroProgress(e, "elements");
        }
    }

    @Test(timeOut = 10000)
    public void testUntilEofMapWithZeroWidthElementFailsFast() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new UntilEofZeroWidthMapStruct()).load();
            Assert.fail("an until-EOF map of zero-width pairs must fail fast, "
                    + "not add pairs forever");
        } catch (FieldReadException e) {
            assertZeroProgress(e, "elements");
        }
    }

    @Test(timeOut = 10000)
    public void testUntilEofArrayWithZeroWidthElementFailsFast() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new UntilEofZeroWidthArrayStruct()).load();
            Assert.fail("an until-EOF array of zero-width elements must fail fast, "
                    + "not add elements forever");
        } catch (FieldReadException e) {
            assertZeroProgress(e, "elements");
        }
    }

    @Test(timeOut = 10000)
    public void testUntilEofListWithZeroWidthElementFailsFastOnNonEmptyStream() throws Exception {
        // the zero-width element never consumes the available bytes either: the loop is
        // infinite on any input, not only on an empty stream
        byte[] data = {0, 0, 0, 7};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new UntilEofZeroWidthListStruct()).load();
            Assert.fail("an until-EOF list of zero-width elements must fail fast on a "
                    + "non-empty stream too");
        } catch (FieldReadException e) {
            assertZeroProgress(e, "elements");
        }
    }

    // ------------------------------------------------------------------
    // Raw DataInput fallback: streamPosition() is -1 there, so the
    // zero-progress detection must use a read-operation counter instead
    // ------------------------------------------------------------------

    @Test(timeOut = 10000)
    public void testRawDataInputUntilEofListWithZeroWidthElementFailsFast() throws Exception {
        try {
            loadViaRawDataInput(new byte[0], new UntilEofZeroWidthListStruct());
            Assert.fail("over a raw DataInput an until-EOF list of zero-width elements must "
                    + "fail fast, not add elements forever");
        } catch (FieldReadException e) {
            assertZeroProgress(e, "elements");
        }
    }

    @Test(timeOut = 10000)
    public void testRawDataInputUntilEofMapWithZeroWidthElementFailsFast() throws Exception {
        try {
            loadViaRawDataInput(new byte[0], new UntilEofZeroWidthMapStruct());
            Assert.fail("over a raw DataInput an until-EOF map of zero-width pairs must "
                    + "fail fast, not add pairs forever");
        } catch (FieldReadException e) {
            assertZeroProgress(e, "elements");
        }
    }

    @Test(timeOut = 10000)
    public void testRawDataInputUntilEofArrayWithZeroWidthElementFailsFast() throws Exception {
        try {
            loadViaRawDataInput(new byte[0], new UntilEofZeroWidthArrayStruct());
            Assert.fail("over a raw DataInput an until-EOF array of zero-width elements must "
                    + "fail fast, not add elements forever");
        } catch (FieldReadException e) {
            assertZeroProgress(e, "elements");
        }
    }

    // ------------------------------------------------------------------
    // Pinned behavior: ordinary until-EOF containers still read to EOF,
    // including the raw DataInput fallback (the read counter must see
    // every byte consumed by scalar, string and nested-class elements)
    // ------------------------------------------------------------------

    @Test
    public void testRawDataInputUntilEofListStillReadsToEof() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2};
        Object result = loadViaRawDataInput(data, new EofSemanticsTest.UntilEofListStruct());
        Assert.assertEquals(((EofSemanticsTest.UntilEofListStruct) result).getData(), List.of(1, 2),
                "over a raw DataInput an ordinary until-EOF list must still read to the end "
                        + "of the stream");
    }

    @Test
    public void testRawDataInputUntilEofMapStillReadsToEof() throws Exception {
        // 'a' NUL 1, 'b' NUL 2
        byte[] data = {'a', 0, 0, 0, 0, 1, 'b', 0, 0, 0, 0, 2};
        Object result = loadViaRawDataInput(data, new EofSemanticsTest.UntilEofMapStruct());
        Map<String, Integer> map = ((EofSemanticsTest.UntilEofMapStruct) result).getMap();
        Assert.assertEquals(map.size(), 2,
                "over a raw DataInput an ordinary until-EOF map must still read to the end "
                        + "of the stream");
        Assert.assertEquals(map.get("a"), Integer.valueOf(1));
        Assert.assertEquals(map.get("b"), Integer.valueOf(2));
    }

    @Test
    public void testRawDataInputUntilEofNestedClassListStillReadsToEof() throws Exception {
        // two full Pair elements (8 bytes each): a nested-class element consumes bytes, so
        // the read-operation counter of the raw DataInput fallback must see the progress
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3, 0, 0, 0, 4};
        Object result = loadViaRawDataInput(data, new EofSemanticsTest.UntilEofPairListStruct());
        List<EofSemanticsTest.Pair> pairs = ((EofSemanticsTest.UntilEofPairListStruct) result).getPairs();
        Assert.assertEquals(pairs.size(), 2,
                "over a raw DataInput an until-EOF list of nested-class elements must still "
                        + "read to the end of the stream");
        Assert.assertEquals(pairs.get(0).getA(), 1);
        Assert.assertEquals(pairs.get(0).getB(), 2);
        Assert.assertEquals(pairs.get(1).getA(), 3);
        Assert.assertEquals(pairs.get(1).getB(), 4);
    }

    @Test
    public void testRawDataInputUntilEofArrayStillReadsToEof() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3};
        Object result = loadViaRawDataInput(data, new EofSemanticsTest.UntilEofIntArrayStruct());
        Assert.assertEquals(((EofSemanticsTest.UntilEofIntArrayStruct) result).getData(),
                new int[]{1, 2, 3},
                "over a raw DataInput an ordinary until-EOF array must still read to the end "
                        + "of the stream");
    }

    private static void assertZeroProgress(FieldReadException e, String fieldName) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the zero-progress error must have a message");
        Assert.assertTrue(message.contains("consumed no bytes"),
                "the error must say the element consumed no bytes, got: " + message);
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the container field '" + fieldName + "', got: " + message);
    }

    /**
     * Loads {@code instance} through the raw {@code DataInput} path of the loader — the
     * package-private constructor that leaves {@code countingStream} null, so
     * {@code streamPosition()} returns -1 and the until-EOF loops can not compare byte
     * positions. The constructor is package-private, hence the reflective call.
     */
    private static Object loadViaRawDataInput(byte[] data, Object instance) throws Exception {
        Constructor<InputStreamLoader> constructor = InputStreamLoader.class
                .getDeclaredConstructor(DataInput.class, Map.class);
        constructor.setAccessible(true);
        InputStreamLoader loader = constructor.newInstance(
                new DataInputStream(new ByteArrayInputStream(data)), null);
        return loader.load(instance, null);
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    /**
     * A nested structure that is read successfully while consuming no bytes: its only field
     * is a list whose size comes from the {@code count} getter, which always returns 0, so
     * the nested load performs no read at all. This is the structure from the issue 01
     * reproduction — it passes the validator, yet every instance is zero-width.
     *
     * <p>The static limiter exists only to keep a pre-fix (unfixed loader) run finite: the
     * until-EOF loop would otherwise add instances until the heap is exhausted. After the
     * fix the loader fails fast on the first zero-width element and the limiter is never
     * reached.
     */
    public static class ZeroWidthElement {
        private static final int LIMIT = 8;
        private static final AtomicInteger CREATED = new AtomicInteger();

        @FieldOrder(index = 1)
        @ContainerSize(fieldName = "count")
        private List<Integer> values;

        public ZeroWidthElement() {
            if (CREATED.incrementAndGet() > LIMIT) {
                throw new IllegalStateException("test limiter: the until-EOF loop added more "
                        + "than " + LIMIT + " zero-width elements without making progress");
            }
        }

        static void resetLimiter() {
            CREATED.set(0);
        }

        public int getCount() {
            return 0;
        }

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }
    }

    public static class UntilEofZeroWidthListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<ZeroWidthElement> elements;

        public List<ZeroWidthElement> getElements() {
            return elements;
        }

        public void setElements(List<ZeroWidthElement> elements) {
            this.elements = elements;
        }
    }

    public static class UntilEofZeroWidthMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private Map<ZeroWidthElement, ZeroWidthElement> elements;

        public Map<ZeroWidthElement, ZeroWidthElement> getElements() {
            return elements;
        }

        public void setElements(Map<ZeroWidthElement, ZeroWidthElement> elements) {
            this.elements = elements;
        }
    }

    public static class UntilEofZeroWidthArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private ZeroWidthElement[] elements;

        public ZeroWidthElement[] getElements() {
            return elements;
        }

        public void setElements(ZeroWidthElement[] elements) {
            this.elements = elements;
        }
    }
}
