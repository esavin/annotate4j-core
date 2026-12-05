package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.SkipBytes;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Regression tests for issue 10: {@code @SkipBytes} must skip EXACTLY the configured number
 * of bytes, and a skip that can not be completed is always an error.
 *
 * <p>{@code DataInput.skipBytes()} may legally return less than requested — including
 * {@code 0} — even when data is still available (an {@code InputStream} is allowed to
 * answer {@code skip()} with {@code 0}). The loader previously ignored the returned count,
 * so such a stream left the padding unread and the field was filled with padding bytes.
 * The required behavior is a {@code skipFully} loop: skip until the exact count is
 * consumed, fall back to reading and discarding a byte when {@code skip()} makes no
 * progress, and raise an {@code EOFException} (wrapped into a {@code FieldReadException}
 * with the stream-EOF marker) when the stream ends inside the padding — even when the
 * padded field is an until-EOF or zero-length container, which otherwise terminates
 * "successfully" on the untouched padding bytes.
 *
 * <p>The same exactness rules apply to the dynamic count: a missing counter getter, a
 * non-numeric counter value and a negative skip count (literal or resolved) are
 * configuration errors and must fail loudly on BOTH sides — the loader with a
 * {@code FieldReadException} and the dumper with a {@code FieldWriteException} — instead
 * of silently degrading to a zero skip.
 *
 * @author Eugene Savin
 */
public class SkipBytesExactSkipTest {

    // ------------------------------------------------------------------
    // Exact skipping: streams whose skip() returns 0 or partial counts
    // ------------------------------------------------------------------

    @Test(timeOut = 10000)
    public void testZeroSkipStreamSkipsPaddingExactly() throws Exception {
        // stream {9, 9, 42} with a legal skip() == 0: the loader must fall back to reading
        // and discarding the padding bytes, not leave them for the field
        ByteArrayInputStream in = new ZeroSkipInputStream(new byte[]{9, 9, 42});
        Object result = new InputStreamLoader(in, new PaddedByteStruct()).load();
        Assert.assertEquals(((PaddedByteStruct) result).getValue(), (byte) 42,
                "a stream whose skip() returns 0 must still have its @SkipBytes(2) padding "
                        + "skipped exactly - the field value must come after the padding");
        Assert.assertEquals(in.available(), 0,
                "the whole stream (2 padding bytes + 1 value byte) must be consumed");
    }

    @Test(timeOut = 10000)
    public void testPartialSkipsAccumulateToExactCount() throws Exception {
        // skip() advances at most 1 byte per call: the sequential partial skips must add
        // up to exactly the configured padding
        ByteArrayInputStream in = new PartialSkipInputStream(new byte[]{9, 9, 42}, 1);
        Object result = new InputStreamLoader(in, new PaddedByteStruct()).load();
        Assert.assertEquals(((PaddedByteStruct) result).getValue(), (byte) 42,
                "partial skips of 1 byte must accumulate to the exact @SkipBytes(2) padding");
        Assert.assertEquals(in.available(), 0,
                "the whole stream (2 padding bytes + 1 value byte) must be consumed");
    }

    @Test(timeOut = 10000)
    public void testPartialSkipsBeforeIntTrailer() throws Exception {
        // 10 padding bytes, then a big-endian int; skip() advances at most 3 bytes per call
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        for (int i = 0; i < 10; i++) {
            buf.write(0x7E);
        }
        buf.write(0x01);
        buf.write(0x02);
        buf.write(0x03);
        buf.write(0x04);
        ByteArrayInputStream in = new PartialSkipInputStream(buf.toByteArray(), 3);
        Object result = new InputStreamLoader(in, new PaddedIntStruct()).load();
        Assert.assertEquals(((PaddedIntStruct) result).getValue(), 0x01020304,
                "partial skips of at most 3 bytes must accumulate to the exact "
                        + "@SkipBytes(10) padding before the int trailer");
        Assert.assertEquals(in.available(), 0,
                "the whole stream (10 padding bytes + 4 value bytes) must be consumed");
    }

    // ------------------------------------------------------------------
    // EOF inside the padding is always an error - even when the padded
    // field is an until-EOF or zero-length container that would
    // otherwise terminate "successfully" on the untouched padding
    // ------------------------------------------------------------------

    @Test(timeOut = 10000)
    public void testEofInsidePaddingBeforeUntilEofContainerFails() throws Exception {
        // pre-fix the skip of 5 bytes on an empty stream silently skipped 0 bytes, and the
        // until-EOF list then terminated normally with an empty list - a successful load
        // of a stream that is missing ALL the mandatory padding bytes
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new UntilEofAfterSkipStruct()).load();
            Assert.fail("an EOF inside the @SkipBytes(5) padding must fail the load even "
                    + "when the padded field is an until-EOF container");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.isStreamEof(),
                    "an EOF inside the padding must be classified as a genuine end of stream");
        }
    }

    @Test(timeOut = 10000)
    public void testEofInsidePaddingBeforeZeroLengthContainerFails() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new ZeroLengthAfterSkipStruct()).load();
            Assert.fail("an EOF inside the @SkipBytes(5) padding must fail the load even "
                    + "when the padded field is a zero-length container");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.isStreamEof(),
                    "an EOF inside the padding must be classified as a genuine end of stream");
        }
    }

    @Test(timeOut = 10000)
    public void testPartialPaddingThenEofFails() throws Exception {
        // only 3 of the 10 padding bytes are present: the loader must consume what is
        // there and then fail - never stop early and never succeed
        ByteArrayInputStream in = new ByteArrayInputStream(new byte[]{0, 0, 0});
        try {
            new InputStreamLoader(in, new PaddedIntStruct()).load();
            Assert.fail("a stream truncated inside the @SkipBytes(10) padding must fail "
                    + "the load");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.isStreamEof(),
                    "an EOF inside the padding must be classified as a genuine end of stream");
        }
        Assert.assertEquals(in.available(), 0,
                "the loader must consume the 3 available padding bytes before failing, "
                        + "not stop at the first partial skip");
    }

    @Test(timeOut = 10000)
    public void testZeroSkipStreamEofInsidePaddingFails() throws Exception {
        // the skip() == 0 fallback must still detect the end of the stream (and must not
        // loop forever on an empty stream)
        try {
            new InputStreamLoader(new ZeroSkipInputStream(new byte[0]),
                    new PaddedByteStruct()).load();
            Assert.fail("an EOF inside the padding must fail the load on a zero-skip "
                    + "stream too");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.isStreamEof(),
                    "an EOF inside the padding must be classified as a genuine end of stream");
        }
    }

    // ------------------------------------------------------------------
    // Dynamic count configuration errors must fail loudly on the loader
    // ------------------------------------------------------------------

    @Test
    public void testMissingSkipCounterGetterFails() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[]{42}),
                    new MissingCounterStruct()).load();
            Assert.fail("a @SkipBytes(fieldName) counter without a getter is a "
                    + "configuration error and must not silently degrade to a zero skip");
        } catch (FieldReadException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("missing"),
                    "the error must name the counter field 'missing', got: " + message);
        }
    }

    @Test
    public void testNonNumericSkipCounterFails() throws Exception {
        // stream: NUL-terminated string "a" for the pad field, then the value byte
        byte[] data = {'a', 0, 42};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new NonNumericCounterStruct()).load();
            Assert.fail("a @SkipBytes(fieldName) counter that is not a Number is a "
                    + "configuration error and must not silently degrade to a zero skip");
        } catch (FieldReadException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("pad"),
                    "the error must name the counter field 'pad', got: " + message);
        }
    }

    @Test
    public void testNegativeSkipCounterFails() throws Exception {
        // counter int -300: outside the unsigned-byte reinterpretation range (-1..-255),
        // so it is a genuinely negative skip count and must be rejected
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(0xFF);
        buf.write(0xFF);
        buf.write(0xFE);
        buf.write(0xD4); // -300 big-endian
        buf.write(42);
        try {
            new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()),
                    new NegativeCounterStruct()).load();
            Assert.fail("a negative @SkipBytes count must be rejected, not silently "
                    + "treated as a zero skip");
        } catch (FieldReadException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("Negative") || message.contains("negative"),
                    "the error must say the skip count is negative, got: " + message);
        }
    }

    @Test
    public void testNegativeLiteralSkipValueFails() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[]{42}),
                    new NegativeLiteralSkipStruct()).load();
            Assert.fail("a negative literal @SkipBytes value must be rejected, not "
                    + "silently treated as a zero skip");
        } catch (FieldReadException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("Negative") || message.contains("negative"),
                    "the error must say the skip count is negative, got: " + message);
        }
    }

    // ------------------------------------------------------------------
    // The dumper uses the SAME dynamic-count rules (issue 10): the same
    // configuration errors fail the dump with a FieldWriteException
    // ------------------------------------------------------------------

    @Test
    public void testDumpMissingSkipCounterGetterFails() throws Exception {
        try {
            dump(new MissingCounterStruct());
            Assert.fail("the dumper must reject a @SkipBytes(fieldName) counter without a "
                    + "getter, exactly like the loader");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("missing"),
                    "the error must name the counter field 'missing', got: " + message);
        }
    }

    @Test
    public void testDumpNonNumericSkipCounterFails() throws Exception {
        NonNumericCounterStruct struct = new NonNumericCounterStruct();
        struct.setPad("a");
        try {
            dump(struct);
            Assert.fail("the dumper must reject a @SkipBytes(fieldName) counter that is "
                    + "not a Number, exactly like the loader");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("pad"),
                    "the error must name the counter field 'pad', got: " + message);
        }
    }

    @Test
    public void testDumpNegativeSkipCounterFails() throws Exception {
        NegativeCounterStruct struct = new NegativeCounterStruct();
        struct.setPad(-300);
        try {
            dump(struct);
            Assert.fail("the dumper must reject a negative @SkipBytes count, exactly "
                    + "like the loader");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("Negative") || message.contains("negative"),
                    "the error must say the skip count is negative, got: " + message);
        }
    }

    @Test
    public void testDumpNegativeLiteralSkipValueFails() throws Exception {
        try {
            dump(new NegativeLiteralSkipStruct());
            Assert.fail("the dumper must reject a negative literal @SkipBytes value, "
                    + "exactly like the loader");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configuration error must have a message");
            Assert.assertTrue(message.contains("Negative") || message.contains("negative"),
                    "the error must say the skip count is negative, got: " + message);
        }
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    // ------------------------------------------------------------------
    // Test streams
    // ------------------------------------------------------------------

    /**
     * A legal {@code InputStream} whose {@code skip()} always answers {@code 0} even when
     * data is available — {@code InputStream.skip} is explicitly allowed to do this.
     */
    private static class ZeroSkipInputStream extends ByteArrayInputStream {
        ZeroSkipInputStream(byte[] data) {
            super(data);
        }

        @Override
        public synchronized long skip(long n) {
            return 0;
        }
    }

    /**
     * A legal {@code InputStream} whose {@code skip()} never advances more than
     * {@code maxSkip} bytes per call, so the exact skip can only be reached by
     * accumulating several partial skips.
     */
    private static class PartialSkipInputStream extends ByteArrayInputStream {
        private final int maxSkip;

        PartialSkipInputStream(byte[] data, int maxSkip) {
            super(data);
            this.maxSkip = maxSkip;
        }

        @Override
        public synchronized long skip(long n) {
            return super.skip(Math.min(n, maxSkip));
        }
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class PaddedByteStruct {
        @FieldOrder(index = 1)
        @SkipBytes(2)
        private byte value;

        public byte getValue() {
            return value;
        }

        public void setValue(byte value) {
            this.value = value;
        }
    }

    public static class PaddedIntStruct {
        @FieldOrder(index = 1)
        @SkipBytes(10)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class UntilEofAfterSkipStruct {
        @FieldOrder(index = 1)
        @SkipBytes(5)
        @ContainerSize(untilEof = true)
        private List<Integer> values;

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }
    }

    public static class ZeroLengthAfterSkipStruct {
        @FieldOrder(index = 1)
        @SkipBytes(5)
        @ContainerSize(0)
        private List<Integer> values;

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }
    }

    public static class MissingCounterStruct {
        @FieldOrder(index = 1)
        @SkipBytes(fieldName = "missing")
        private byte value;

        public byte getValue() {
            return value;
        }

        public void setValue(byte value) {
            this.value = value;
        }
    }

    public static class NonNumericCounterStruct {
        @FieldOrder(index = 1)
        private String pad;
        @FieldOrder(index = 2)
        @SkipBytes(fieldName = "pad")
        private byte value;

        public String getPad() {
            return pad;
        }

        public void setPad(String pad) {
            this.pad = pad;
        }

        public byte getValue() {
            return value;
        }

        public void setValue(byte value) {
            this.value = value;
        }
    }

    public static class NegativeCounterStruct {
        @FieldOrder(index = 1)
        private int pad;
        @FieldOrder(index = 2)
        @SkipBytes(fieldName = "pad")
        private byte value;

        public int getPad() {
            return pad;
        }

        public void setPad(int pad) {
            this.pad = pad;
        }

        public byte getValue() {
            return value;
        }

        public void setValue(byte value) {
            this.value = value;
        }
    }

    public static class NegativeLiteralSkipStruct {
        @FieldOrder(index = 1)
        @SkipBytes(-5)
        private byte value;

        public byte getValue() {
            return value;
        }

        public void setValue(byte value) {
            this.value = value;
        }
    }
}
