package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.SkipBytes;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.Validator;
import annotate4j.core.validation.ValidatorImpl;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.util.List;

/**
 * Tests for GenericLoader.getContainerReadSpec / getSkipBytes: a counter stored in a
 * {@code short} field is an unsigned short. A u2 value of 32768 or more is read into the
 * field as a negative {@code short}, and the loader must reinterpret it with the full
 * width of the type ({@code raw & 0xFFFF}, so -25536 becomes 40000). Before, only the
 * value range -1..-255 was reinterpreted and always with the width of a byte: a short
 * counter of -25536 failed with "Negative container size", and a short counter of -200
 * yielded 56 elements instead of 65336.
 *
 * <p>The unchanged cases are pinned as well: a {@code byte} counter is still an unsigned
 * byte, a non-negative counter is used as is, and a negative {@code int}/{@code long}
 * counter below -255 still fails with the same message. A negative {@code int}/
 * {@code long} counter in the former byte range -1..-255 is now rejected too: the width
 * comes from the type of the counter, and an {@code int} is not a byte.
 *
 * @author Eugene Savin
 */
public class ShortCounterContainerSizeTest {

    private static final Validator VALIDATOR = new ValidatorImpl();

    /** The int written after every container: it proves that the stream stayed in sync. */
    private static final int TRAILER = 0x01020304;

    // ------------------------------------------------------------------
    // A short counter is read with 16 bits
    // ------------------------------------------------------------------

    @Test
    public void testShortCounterAbove32767ReadsAllElements() throws Exception {
        // stream: u2 counter 40000 (0x9C40, read into the short field as -25536), 40000
        // bytes, trailer — before the fix "Negative container size -25536"
        Loaded<ShortCounterStruct> loaded = load(stream(u2(40000), 40000), new ShortCounterStruct());
        Assert.assertEquals(loaded.instance.getCount(), (short) 40000,
                "the counter field itself keeps the signed short value read from the stream");
        assertPayload(loaded.instance.getData(), 40000);
        assertInSync(loaded);
    }

    @Test
    public void testShortCounterMinus32768Is32768() throws Exception {
        // the first unsigned value above the positive short range
        Loaded<ShortCounterStruct> loaded = load(stream(u2(32768), 32768), new ShortCounterStruct());
        assertPayload(loaded.instance.getData(), 32768);
        assertInSync(loaded);
    }

    @Test
    public void testShortCounterMinusOneIs65535() throws Exception {
        // 0xFFFF, (short) -1: the largest u2 value, the boundary of the type
        Loaded<ShortCounterStruct> loaded = load(stream(u2(65535), 65535), new ShortCounterStruct());
        Assert.assertEquals(loaded.instance.getCount(), (short) -1);
        assertPayload(loaded.instance.getData(), 65535);
        assertInSync(loaded);
    }

    @Test
    public void testShortCounterInFormerByteRangeIsReadWithSixteenBits() throws Exception {
        // -200 used to be read as the unsigned byte 56; with the width of its type it is
        // the unsigned short 65336
        Loaded<ShortCounterStruct> loaded = load(stream(u2(65336), 65336), new ShortCounterStruct());
        Assert.assertEquals(loaded.instance.getCount(), (short) -200);
        assertPayload(loaded.instance.getData(), 65336);
        assertInSync(loaded);
    }

    @Test
    public void testNonNegativeShortCounterIsUsedAsIs() throws Exception {
        Loaded<ShortCounterStruct> loaded = load(stream(u2(300), 300), new ShortCounterStruct());
        assertPayload(loaded.instance.getData(), 300);
        assertInSync(loaded);
    }

    @Test
    public void testBoxedShortCounterIsReadTheSameWay() throws Exception {
        // a Short counter field behaves exactly like a short one
        Loaded<BoxedShortCounterStruct> loaded = load(stream(u2(40000), 40000), new BoxedShortCounterStruct());
        Assert.assertEquals(loaded.instance.getCount(), Short.valueOf((short) 40000));
        assertPayload(loaded.instance.getData(), 40000);
        assertInSync(loaded);
    }

    @Test
    public void testShortCounterListReadsAllElements() throws Exception {
        // stream: u2 counter 40000, 40000 one-byte list elements, trailer
        Loaded<ShortCounterListStruct> loaded = load(stream(u2(40000), 40000), new ShortCounterListStruct());
        List<Byte> data = loaded.instance.getData();
        Assert.assertNotNull(data, "a short counter of 40000 must not fail the load");
        Assert.assertEquals(data.size(), 40000,
                "a short counter with unsigned value 40000 must read exactly 40000 list elements");
        Assert.assertEquals(data.get(0), Byte.valueOf((byte) 0));
        Assert.assertEquals(data.get(39999), Byte.valueOf((byte) 0x3F), "element 39999 is (byte) 39999");
        assertInSync(loaded);
    }

    @Test
    public void testCorrectorIsAddedAfterTheUnsignedShortReinterpretation() throws Exception {
        // counter -200 is the unsigned short 65336; with corrector -65000 the size is 336.
        // Before the fix the counter was read as the unsigned byte 56, and 56 - 65000
        // failed with "Negative container size -64944"
        Loaded<CorrectedShortCounterStruct> loaded = load(stream(u2(65336), 336), new CorrectedShortCounterStruct());
        assertPayload(loaded.instance.getData(), 336);
        assertInSync(loaded);
    }

    @Test
    public void testNegativeTotalOfAShortCounterStillFails() throws Exception {
        // counter -32768 is the unsigned short 32768; with corrector -40000 the total is
        // -7232: a negative size is still a managed FieldReadException
        try {
            new InputStreamLoader(new ByteArrayInputStream(stream(u2(32768), 0)),
                    new NegativeCorrectedShortCounterStruct()).load();
            Assert.fail("a counter + corrector total below zero must fail the load");
        } catch (FieldReadException e) {
            Assert.assertEquals(e.getMessage(), "Negative container size -7232 for field data in class "
                    + NegativeCorrectedShortCounterStruct.class.getName());
        }
    }

    // ------------------------------------------------------------------
    // @SkipBytes with a short counter
    // ------------------------------------------------------------------

    @Test
    public void testSkipBytesWithShortCounterAbove32767() throws Exception {
        // stream: u2 skip counter 40000 (read as -25536), 40000 filler bytes, the trailer
        // as the value — before the fix "Negative skip count -25536"
        ByteArrayInputStream in = new ByteArrayInputStream(skipStream(u2(40000), 40000));
        ShortCounterSkipStruct loaded = (ShortCounterSkipStruct) new InputStreamLoader(in, new ShortCounterSkipStruct()).load();
        Assert.assertEquals(loaded.getSkip(), (short) 40000);
        Assert.assertEquals(loaded.getValue(), TRAILER,
                "a short skip counter with unsigned value 40000 must skip exactly 40000 bytes");
        Assert.assertEquals(in.available(), 0, "the load must consume the stream exactly to the end");
    }

    @Test
    public void testSkipBytesWithShortCounterMinusOneSkips65535() throws Exception {
        // (short) -1 is the largest u2 value — before the fix it was read as the unsigned byte 255
        ByteArrayInputStream in = new ByteArrayInputStream(skipStream(u2(65535), 65535));
        ShortCounterSkipStruct loaded = (ShortCounterSkipStruct) new InputStreamLoader(in, new ShortCounterSkipStruct()).load();
        Assert.assertEquals(loaded.getValue(), TRAILER,
                "a short skip counter of -1 must skip exactly 65535 bytes");
        Assert.assertEquals(in.available(), 0, "the load must consume the stream exactly to the end");
    }

    // ------------------------------------------------------------------
    // Unchanged: a byte counter is an unsigned byte, a non-negative counter
    // is used as is, a negative int/long counter below -255 is still an error
    // ------------------------------------------------------------------

    @Test
    public void testByteCounterIsStillAnUnsignedByte() throws Exception {
        // stream: byte counter 0xC8 (read as -56), 200 bytes, trailer. The width of a byte
        // counter is 8 bits: 200 elements, not the 65480 a 16-bit reading would give
        Loaded<ByteCounterStruct> loaded = load(stream(u1(0xC8), 200), new ByteCounterStruct());
        Assert.assertEquals(loaded.instance.getCount(), (byte) 0xC8);
        assertPayload(loaded.instance.getData(), 200);
        assertInSync(loaded);
    }

    @Test
    public void testNonNegativeIntAndLongCountersAreUsedAsIs() throws Exception {
        // an int or long counter of 40000 fits its positive range: no reinterpretation
        Loaded<IntCounterStruct> intLoaded = load(stream(u4(40000), 40000), new IntCounterStruct());
        assertPayload(intLoaded.instance.getData(), 40000);
        assertInSync(intLoaded);
        Loaded<LongCounterStruct> longLoaded = load(stream(u8(40000), 40000), new LongCounterStruct());
        assertPayload(longLoaded.instance.getData(), 40000);
        assertInSync(longLoaded);
    }

    @Test
    public void testNegativeIntCounterStillFailsWithTheSameMessage() throws Exception {
        assertNegativeSizeRejected(new IntCounterStruct(), u4(-300), -300);
    }

    @Test
    public void testNegativeLongCounterStillFailsWithTheSameMessage() throws Exception {
        assertNegativeSizeRejected(new LongCounterStruct(), u8(-300), -300);
    }

    @Test
    public void testNegativeIntAndLongCountersInFormerByteRangeAreRejected() throws Exception {
        // -200 and -1 fit neither the width of an int/long (genuinely negative values) nor
        // a byte field, so they are no longer read as unsigned bytes (56 and 255 before)
        assertNegativeSizeRejected(new IntCounterStruct(), u4(-200), -200);
        assertNegativeSizeRejected(new IntCounterStruct(), u4(-1), -1);
        assertNegativeSizeRejected(new LongCounterStruct(), u8(-200), -200);
        assertNegativeSizeRejected(new LongCounterStruct(), u8(-1), -1);
    }

    @Test
    public void testNegativeIntSkipCounterStillFailsWithTheSameMessage() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(skipStream(u4(-300), 0)),
                    new IntCounterSkipStruct()).load();
            Assert.fail("a negative int skip counter must be rejected, not silently treated as a zero skip");
        } catch (FieldReadException e) {
            Assert.assertEquals(e.getMessage(), "Negative skip count -300 resolved from the @SkipBytes counter"
                    + " field skip of field value in class " + IntCounterSkipStruct.class.getName()
                    + ": a skip count must not be negative");
        }
    }

    // ------------------------------------------------------------------
    // The validator accepts what the loader reads
    // ------------------------------------------------------------------

    @Test
    public void testShortCounterStructuresPassValidation() throws Exception {
        // a short counter field is a legal counter type and is ordered before its container
        VALIDATOR.validate(ShortCounterStruct.class);
        VALIDATOR.validate(BoxedShortCounterStruct.class);
        VALIDATOR.validate(ShortCounterListStruct.class);
        VALIDATOR.validate(CorrectedShortCounterStruct.class);
        VALIDATOR.validate(ShortCounterSkipStruct.class);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static void assertPayload(byte[] data, int elements) {
        Assert.assertNotNull(data, "the container must be read");
        Assert.assertEquals(data.length, elements,
                "the counter must resolve to " + elements + " element(s)");
        Assert.assertEquals(data[0], (byte) 0);
        Assert.assertEquals(data[elements - 1], (byte) (elements - 1));
    }

    private static void assertInSync(Loaded<?> loaded) {
        Assert.assertEquals(loaded.instance.getTrailer(), TRAILER,
                "the trailer after the container must stay in sync");
        Assert.assertEquals(loaded.in.available(), 0,
                "the load must consume the stream exactly to the end");
    }

    private static <T extends CountedStruct> void assertNegativeSizeRejected(T instance, byte[] counter, long size)
            throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(stream(counter, 0)), instance).load();
            Assert.fail("a negative counter of a type wider than short must fail the load, not be read as unsigned");
        } catch (FieldReadException e) {
            Assert.assertEquals(e.getMessage(), "Negative container size " + size
                    + " for field data in class " + instance.getClass().getName());
        }
    }

    /** Loads {@code data} into {@code instance}, which the loader fills in place. */
    private static <T extends CountedStruct> Loaded<T> load(byte[] data, T instance) throws Exception {
        ByteArrayInputStream in = new ByteArrayInputStream(data);
        new InputStreamLoader(in, instance).load();
        return new Loaded<>(instance, in);
    }

    /** {@code elements} payload bytes: element {@code i} is {@code (byte) i}. */
    private static byte[] payload(int elements) {
        byte[] data = new byte[elements];
        for (int i = 0; i < elements; i++) {
            data[i] = (byte) i;
        }
        return data;
    }

    /** A stream for a counter structure: the counter, the payload, the trailer. */
    private static byte[] stream(byte[] counter, int elements) {
        return ByteBuffer.allocate(counter.length + elements + 4)
                .put(counter).put(payload(elements)).putInt(TRAILER).array();
    }

    /** A stream for a skip structure: the counter, {@code padding} filler bytes, the trailer as the value. */
    private static byte[] skipStream(byte[] counter, int padding) {
        ByteBuffer buf = ByteBuffer.allocate(counter.length + padding + 4);
        buf.put(counter);
        for (int i = 0; i < padding; i++) {
            buf.put((byte) 0x7E);
        }
        buf.putInt(TRAILER);
        return buf.array();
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

    private static byte[] u8(long value) {
        return ByteBuffer.allocate(8).putLong(value).array();
    }

    /** The loaded instance together with its stream, to assert that the load consumed it fully. */
    private static class Loaded<T extends CountedStruct> {
        final T instance;
        final ByteArrayInputStream in;

        Loaded(T instance, ByteArrayInputStream in) {
            this.instance = instance;
            this.in = in;
        }
    }

    /** The {@code int} field every counter structure of this test writes after its container. */
    public interface CountedStruct {
        int getTrailer();
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class ShortCounterStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer;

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

    public static class BoxedShortCounterStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private Short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer;

        public Short getCount() {
            return count;
        }

        public void setCount(Short count) {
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

    public static class ShortCounterListStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Byte> data;
        @FieldOrder(index = 3)
        private int trailer;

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
    public static class CorrectedShortCounterStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -65000)
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer;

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

    /** The counter -32768 (the unsigned short 32768) less 40000: a negative total. */
    public static class NegativeCorrectedShortCounterStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private short count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -40000)
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer;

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

    public static class ByteCounterStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private byte count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer;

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

    public static class IntCounterStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer;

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

    public static class LongCounterStruct implements CountedStruct {
        @FieldOrder(index = 1)
        private long count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private byte[] data;
        @FieldOrder(index = 3)
        private int trailer;

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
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
