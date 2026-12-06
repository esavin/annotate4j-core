package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.SkipBytes;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Tests for OutputStreamBuilder.getExpectedContainerSize / getSkipBytes: the dumper must
 * compute the size a counter declares exactly as the loader reads it — with the width of
 * the counter's type. A {@code short} counter holding an unsigned value of 32768 or more
 * is negative in Java; before the fix only the value range -1..-255 was reinterpreted,
 * and as an unsigned byte, so such an object failed the dump with "Negative container
 * size" / "Negative skip count", and a {@code short} counter of -200 declared 56 elements
 * instead of 65336.
 *
 * <p>The unchanged cases are pinned as well: a {@code byte} counter still declares an
 * unsigned byte, and a negative {@code int} counter below -255 still fails with the same
 * message. A negative {@code int} counter in the former byte range -1..-255 is now
 * rejected too: the width comes from the type of the counter, and an {@code int} is not
 * a byte.
 *
 * @author Eugene Savin
 */
public class ShortCounterContainerSizeDumpTest {

    /** The int written after every container: it proves that the stream stays in sync. */
    private static final int TRAILER = 0x01020304;

    // ------------------------------------------------------------------
    // A short counter declares an unsigned short
    // ------------------------------------------------------------------

    @Test
    public void testShortCounterAbove32767IsWrittenAndRoundTrips() throws Exception {
        // the counter 40000 is 0x9C40 on the stream and -25536 in the short field
        ShortCounterByteArrayStruct toDump = new ShortCounterByteArrayStruct((short) 40000, payload(40000));
        byte[] data = dump(toDump);
        Assert.assertEquals(data, stream(u2(40000), payload(40000)),
                "a container sized by a short counter of 40000 must be written in full");

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        ShortCounterByteArrayStruct loaded = (ShortCounterByteArrayStruct) new InputStreamLoader(in, new ShortCounterByteArrayStruct()).load();
        Assert.assertEquals(loaded.getCount(), (short) 40000);
        Assert.assertEquals(loaded.getData(), payload(40000));
        Assert.assertEquals(loaded.getTrailer(), TRAILER, "the trailer after the container must stay in sync");
        Assert.assertEquals(in.available(), 0, "the load must consume the stream exactly to the end");
        Assert.assertEquals(dump(loaded), data, "dump(load(dump(x))) must reproduce the bytes");
    }

    @Test
    public void testShortCounterMinusOneExpects65535Elements() throws Exception {
        // (short) -1 is the largest u2 value: the boundary of the type
        byte[] data = dump(new ShortCounterByteArrayStruct((short) -1, payload(65535)));
        Assert.assertEquals(data.length, 2 + 65535 + 4, "a container of 65535 elements must be written in full");

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ShortCounterByteArrayStruct((short) -1, payload(65534)));
            Assert.fail("a container of 65534 elements must not match the 65535 a short counter of -1 declares");
        } catch (FieldWriteException e) {
            assertMismatch(e, "data", 65535, 65534);
        }
        Assert.assertEquals(bos.size(), 2, "only the counter before the container may be written");
    }

    @Test
    public void testShortCounterInFormerByteRangeExpectsTheUnsignedShortValue() throws Exception {
        // -200 used to declare the unsigned byte 56; it is the unsigned short 65336
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ShortCounterByteArrayStruct((short) -200, payload(56)));
            Assert.fail("a container of 56 elements must not match the 65336 a short counter of -200 declares");
        } catch (FieldWriteException e) {
            assertMismatch(e, "data", 65336, 56);
        }
        Assert.assertEquals(bos.size(), 2, "only the counter before the container may be written");

        byte[] data = dump(new ShortCounterByteArrayStruct((short) -200, payload(65336)));
        Assert.assertEquals(data, stream(u2(65336), payload(65336)),
                "a container of 65336 elements must match the short counter -200");
    }

    @Test
    public void testShortCounterListIsWrittenAndRoundTrips() throws Exception {
        List<Byte> values = new ArrayList<>();
        for (int i = 0; i < 40000; i++) {
            values.add((byte) i);
        }
        byte[] data = dump(new ShortCounterListStruct((short) 40000, values));
        Assert.assertEquals(data, stream(u2(40000), payload(40000)),
                "a list sized by a short counter of 40000 must be written element by element");

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        ShortCounterListStruct loaded = (ShortCounterListStruct) new InputStreamLoader(in, new ShortCounterListStruct()).load();
        Assert.assertEquals(loaded.getData(), values, "the list must round-trip");
        Assert.assertEquals(in.available(), 0, "the load must consume the stream exactly to the end");
    }

    @Test
    public void testCorrectorIsAddedAfterTheUnsignedShortReinterpretation() throws Exception {
        // counter -200 is the unsigned short 65336; with corrector -65000 the dumper
        // expects 336 elements
        byte[] data = dump(new CorrectedShortCounterStruct((short) -200, payload(336)));
        Assert.assertEquals(data, stream(u2(65336), payload(336)));

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new CorrectedShortCounterStruct((short) -200, payload(337)));
            Assert.fail("337 elements must not match the 336 of counter 65336 plus corrector -65000");
        } catch (FieldWriteException e) {
            assertMismatch(e, "data", 336, 337);
        }
    }

    @Test
    public void testSizedStringWithShortCounterAbove32767() throws Exception {
        // the CONSTANT_Utf8 shape: a u2 length followed by that many bytes
        String text = "a".repeat(40000);
        byte[] data = dump(new ShortCounterStringStruct((short) 40000, text));
        Assert.assertEquals(data.length, 2 + 40000 + 4, "a 40000-byte string must be written in full");

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        ShortCounterStringStruct loaded = (ShortCounterStringStruct) new InputStreamLoader(in, new ShortCounterStringStruct()).load();
        Assert.assertEquals(loaded.getText(), text, "the sized string must round-trip");
        Assert.assertEquals(loaded.getTrailer(), TRAILER, "the trailer after the string must stay in sync");
        Assert.assertEquals(in.available(), 0, "the load must consume the stream exactly to the end");

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ShortCounterStringStruct((short) 40000, "a".repeat(39999)));
            Assert.fail("a 39999-byte string must not match the 40000 a short counter of -25536 declares");
        } catch (FieldWriteException e) {
            assertMismatch(e, "text", 40000, 39999);
        }
        Assert.assertEquals(bos.size(), 2, "only the counter before the string may be written");
    }

    // ------------------------------------------------------------------
    // @SkipBytes with a short counter
    // ------------------------------------------------------------------

    @Test
    public void testSkipBytesWithShortCounterAbove32767() throws Exception {
        // the dumper writes the 40000 zero bytes the loader will skip
        ShortCounterSkipStruct toDump = new ShortCounterSkipStruct((short) 40000, TRAILER);
        byte[] data = dump(toDump);
        Assert.assertEquals(data.length, 2 + 40000 + 4);
        for (int i = 2; i < 2 + 40000; i++) {
            if (data[i] != 0) {
                Assert.fail("padding byte " + i + " must be zero, got " + data[i]);
            }
        }

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        ShortCounterSkipStruct loaded = (ShortCounterSkipStruct) new InputStreamLoader(in, new ShortCounterSkipStruct()).load();
        Assert.assertEquals(loaded.getValue(), TRAILER,
                "a short skip counter with unsigned value 40000 must make the dumper write exactly 40000 padding bytes");
        Assert.assertEquals(in.available(), 0, "the load must consume the stream exactly to the end");
    }

    // ------------------------------------------------------------------
    // Unchanged: a byte counter is an unsigned byte, a negative int
    // counter below -255 is still an error
    // ------------------------------------------------------------------

    @Test
    public void testByteCounterIsStillAnUnsignedByte() throws Exception {
        // the counter 0xC8 is -56 in a byte field; the width of a byte counter is 8 bits:
        // it declares 200 elements, not the 65480 a 16-bit reading would give
        byte[] data = dump(new ByteCounterByteArrayStruct((byte) 0xC8, payload(200)));
        Assert.assertEquals(data, stream(u1(0xC8), payload(200)),
                "a container of 200 elements must match the byte counter -56");

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ByteCounterByteArrayStruct((byte) 0xC8, payload(65480)));
            Assert.fail("a byte counter of -56 must not be read as an unsigned short");
        } catch (FieldWriteException e) {
            assertMismatch(e, "data", 200, 65480);
        }
    }

    @Test
    public void testNonNegativeIntCounterIsUsedAsIs() throws Exception {
        byte[] data = dump(new IntCounterByteArrayStruct(40000, payload(40000)));
        Assert.assertEquals(data, stream(u4(40000), payload(40000)),
                "an int counter of 40000 needs no reinterpretation");
    }

    @Test
    public void testNegativeIntCounterStillFailsWithTheSameMessage() throws Exception {
        assertNegativeSizeRejected(new IntCounterByteArrayStruct(-300, payload(0)), -300);
    }

    @Test
    public void testNegativeIntCounterInFormerByteRangeIsRejected() throws Exception {
        // -200 and -1 fit neither the width of an int (genuinely negative values) nor a
        // byte field, so they no longer declare the unsigned bytes 56 and 255
        assertNegativeSizeRejected(new IntCounterByteArrayStruct(-200, payload(56)), -200);
        assertNegativeSizeRejected(new IntCounterByteArrayStruct(-1, payload(255)), -1);
    }

    @Test
    public void testNegativeIntSkipCounterStillFailsWithTheSameMessage() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new IntCounterSkipStruct(-300, TRAILER));
            Assert.fail("a negative int skip counter must be rejected, not silently treated as a zero skip");
        } catch (FieldWriteException e) {
            Assert.assertEquals(e.getMessage(), "Negative skip count -300 resolved from the @SkipBytes counter"
                    + " field skip of field value in class " + IntCounterSkipStruct.class.getName()
                    + ": a skip count must not be negative");
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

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

    private static void assertNegativeSizeRejected(IntCounterByteArrayStruct toDump, long size) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(toDump);
            Assert.fail("a negative counter of a type wider than short must fail the dump, not be read as unsigned");
        } catch (FieldWriteException e) {
            Assert.assertEquals(e.getMessage(), "Negative container size " + size
                    + " for field data in class " + toDump.getClass().getName());
        }
        Assert.assertEquals(bos.size(), 4, "only the counter before the container may be written");
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    /** {@code elements} payload bytes: element {@code i} is {@code (byte) i}. */
    private static byte[] payload(int elements) {
        byte[] data = new byte[elements];
        for (int i = 0; i < elements; i++) {
            data[i] = (byte) i;
        }
        return data;
    }

    /** The stream a counter structure must produce: the counter, the payload, the trailer. */
    private static byte[] stream(byte[] counter, byte[] payload) {
        return ByteBuffer.allocate(counter.length + payload.length + 4)
                .put(counter).put(payload).putInt(TRAILER).array();
    }

    private static byte[] u1(int value) {
        return new byte[]{(byte) value};
    }

    private static byte[] u2(int value) {
        return ByteBuffer.allocate(2).putShort((short) value).array();
    }

    private static byte[] u4(int value) {
        return ByteBuffer.allocate(4).putInt(value).array();
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    /** A u2 counter, {@code count} bytes and an int trailer. */
    public static class ShortCounterByteArrayStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer = TRAILER;

        public ShortCounterByteArrayStruct() {
        }

        public ShortCounterByteArrayStruct(short count, byte[] data) {
            this.count = count;
            this.data = data;
        }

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

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    /** A u2 counter, {@code count} one-byte list elements and an int trailer. */
    public static class ShortCounterListStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Byte> data;
        @FieldOrder(index = 3)
        private int trailer = TRAILER;

        public ShortCounterListStruct() {
        }

        public ShortCounterListStruct(short count, List<Byte> data) {
            this.count = count;
            this.data = data;
        }

        public short getCount() {
            return count;
        }

        public void setCount(short count) {
            this.count = count;
        }

        public List<Byte> getData() {
            return data;
        }

        public void setData(List<Byte> data) {
            this.data = data;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    /** The counter -200 (the unsigned short 65336) less 65000: 336 elements. */
    public static class CorrectedShortCounterStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -65000)
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer = TRAILER;

        public CorrectedShortCounterStruct() {
        }

        public CorrectedShortCounterStruct(short count, byte[] data) {
            this.count = count;
            this.data = data;
        }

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

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    /** A u2 byte length, a sized {@code String} and an int trailer. */
    public static class ShortCounterStringStruct {
        @FieldOrder(index = 1)
        private short length;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "length")
        private String text;
        @FieldOrder(index = 3)
        private int trailer = TRAILER;

        public ShortCounterStringStruct() {
        }

        public ShortCounterStringStruct(short length, String text) {
            this.length = length;
            this.text = text;
        }

        public short getLength() {
            return length;
        }

        public void setLength(short length) {
            this.length = length;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    /** A u1 counter, {@code count} bytes and an int trailer. */
    public static class ByteCounterByteArrayStruct {
        @FieldOrder(index = 1)
        private byte count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer = TRAILER;

        public ByteCounterByteArrayStruct() {
        }

        public ByteCounterByteArrayStruct(byte count, byte[] data) {
            this.count = count;
            this.data = data;
        }

        public byte getCount() {
            return count;
        }

        public void setCount(byte count) {
            this.count = count;
        }

        public byte[] getData() {
            return data;
        }

        public void setData(byte[] data) {
            this.data = data;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    /** A u4 counter, {@code count} bytes and an int trailer. */
    public static class IntCounterByteArrayStruct {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer = TRAILER;

        public IntCounterByteArrayStruct() {
        }

        public IntCounterByteArrayStruct(int count, byte[] data) {
            this.count = count;
            this.data = data;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public byte[] getData() {
            return data;
        }

        public void setData(byte[] data) {
            this.data = data;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class ShortCounterSkipStruct {
        @FieldOrder(index = 1)
        private short skip;
        @FieldOrder(index = 2)
        @SkipBytes(fieldName = "skip")
        private int value;

        public ShortCounterSkipStruct() {
        }

        public ShortCounterSkipStruct(short skip, int value) {
            this.skip = skip;
            this.value = value;
        }

        public short getSkip() {
            return skip;
        }

        public void setSkip(short skip) {
            this.skip = skip;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class IntCounterSkipStruct {
        @FieldOrder(index = 1)
        private int skip;
        @FieldOrder(index = 2)
        @SkipBytes(fieldName = "skip")
        private int value;

        public IntCounterSkipStruct() {
        }

        public IntCounterSkipStruct(int skip, int value) {
            this.skip = skip;
            this.value = value;
        }

        public int getSkip() {
            return skip;
        }

        public void setSkip(int skip) {
            this.skip = skip;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }
}
