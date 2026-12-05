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

/**
 * Regression tests for issue 14: a fixed-size {@code String} field
 * ({@code @ContainerSize(value)} or counter-based {@code @ContainerSize(fieldName)}) must
 * be verified BEFORE its first byte is written: the number of ISO-8859-1 bytes of the
 * value must equal the byte length the loader will read. Previously the dumper wrote the
 * string as-is, so a longer value spilled into the following fields on load and a shorter
 * one left the loader consuming the bytes of the next field - the audit probe read
 * {@code text = "ab"}, {@code tail = 0x63010203} and one unread byte from
 * {@code @ContainerSize(2) String text = "abc"} followed by an int trailer, with no
 * exception.
 *
 * <p>The expected byte length is computed with the same algorithm as containers
 * ({@code GenericLoader.getContainerReadSpec}): a fixed {@code value()}, or the counter
 * field with the unsigned-byte reinterpretation of a negative raw value in the byte range
 * and the {@code corrector} added afterwards. The comparison runs on the ENCODED bytes
 * produced by the string policy (strict ISO-8859-1), not on {@code String.length()}. A
 * mismatch is rejected with a {@code FieldWriteException} naming the field path, the
 * expected and the actual byte count; nothing is padded or truncated silently.
 *
 * @author Eugene Savin
 */
public class FixedStringLengthTest {

    @Test
    public void testFixedStringLongerThanDeclaredRejected() throws Exception {
        // the issue-14 reproduction: @ContainerSize(2) but the value encodes to 3 bytes;
        // the dump used to succeed and the loader then read text = "ab" and consumed the
        // first byte of the trailer as the third string byte
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedSize2StringStruct("abc"));
            Assert.fail("a fixed-size String longer than @ContainerSize declares must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "text", 2, 3);
        }
        Assert.assertEquals(bos.size(), 0,
                "the length check must run before the first byte of the string field is written");
    }

    @Test
    public void testFixedStringShorterThanDeclaredRejected() throws Exception {
        // a shorter value is just as unreadable: the loader would consume the bytes of the
        // trailer to fill the declared length, and the dumper must not pad silently
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedSize4StringStruct("abc"));
            Assert.fail("a fixed-size String shorter than @ContainerSize declares must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "text", 4, 3);
        }
        Assert.assertEquals(bos.size(), 0,
                "the length check must run before the first byte of the string field is written");
    }

    @Test
    public void testCounterBasedStringMismatchRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new CounterStringStruct(2, "abc"));
            Assert.fail("a counter-sized String whose byte length differs from the counter must be rejected");
        } catch (FieldWriteException e) {
            assertMismatch(e, "text", 2, 3);
        }
        Assert.assertEquals(bos.toByteArray(), new byte[]{0, 0, 0, 2},
                "only the counter field before the string may be written: the length check"
                        + " must run before the first byte of the string field");
    }

    @Test
    public void testUnsignedByteCounterWithCorrectorStringMismatchRejected() throws Exception {
        // the counter algorithm must be shared with containers (issue 06): byte counter
        // -128 is the sign-extended form of the unsigned counter 128, and with corrector
        // -127 the expected byte length is 1
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new UnsignedByteCounterStringStruct("ab"));
            Assert.fail("a 2-byte string must not match the expected byte length 1");
        } catch (FieldWriteException e) {
            assertMismatch(e, "text", 1, 2);
        }
        Assert.assertEquals(bos.size(), 1,
                "only the byte counter before the string may be written");
    }

    @Test
    public void testUnsignedByteCounterWithCorrectorStringMatchAccepted() throws Exception {
        byte[] data = dump(new UnsignedByteCounterStringStruct("a"));
        Assert.assertEquals(data, new byte[]{(byte) 0x80, 'a'},
                "a string whose byte length matches the unsigned-byte counter plus corrector"
                        + " must be written unchanged");
    }

    @Test
    public void testLengthIsCountedInEncodedBytes() throws Exception {
        // U+00E4 is ONE ISO-8859-1 byte: a byte-counting implementation accepts it for
        // @ContainerSize(1), while a UTF-8 byte count (2 bytes) would wrongly reject it
        byte[] data = dump(new FixedSize1StringStruct("ä"));
        Assert.assertEquals(data, new byte[]{(byte) 0xE4, 1, 2, 3, 4},
                "the byte length must be measured in the ISO-8859-1 bytes of the string policy");

        Loaded<FixedSize1StringStruct> loaded = load(data, new FixedSize1StringStruct());
        Assert.assertEquals(loaded.instance.getText(), "ä");
        Assert.assertEquals(loaded.instance.getTrailer(), 0x01020304,
                "the trailer after a single-byte Latin-1 string must stay in sync");
        Assert.assertEquals(loaded.in.available(), 0);
    }

    @Test
    public void testUnencodableStringRejectedByEncodingPolicy() throws Exception {
        // the length check runs on the ENCODED bytes, so a character with no ISO-8859-1
        // representation is rejected by the strict encoding policy (issue 13) even though
        // String.length() would match the declared size
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedSize1StringStruct("€"));
            Assert.fail("a string that can not be encoded must be rejected before any length comparison");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("text"),
                    "the error must name the field, got: " + e.getMessage());
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testEmptyFixedStringRoundTripsWithTrailer() throws Exception {
        byte[] data = dump(new FixedSize0StringStruct(""));
        Assert.assertEquals(data, new byte[]{1, 2, 3, 4},
                "an empty string with @ContainerSize(0) writes no bytes of its own");

        Loaded<FixedSize0StringStruct> loaded = load(data, new FixedSize0StringStruct());
        Assert.assertEquals(loaded.instance.getText(), "",
                "an empty fixed-size string must round-trip");
        Assert.assertEquals(loaded.instance.getTrailer(), 0x01020304,
                "the trailer after an empty fixed-size string must stay in sync");
        Assert.assertEquals(loaded.in.available(), 0,
                "the load must consume the stream exactly to the end of the structure");
    }

    @Test
    public void testCorrectlySizedFixedStringRoundTripsWithTrailer() throws Exception {
        byte[] data = dump(new FixedSize3StringStruct("abc"));
        Assert.assertEquals(data, new byte[]{'a', 'b', 'c', 1, 2, 3, 4},
                "a correctly sized fixed string must be written exactly as before");

        Loaded<FixedSize3StringStruct> loaded = load(data, new FixedSize3StringStruct());
        Assert.assertEquals(loaded.instance.getText(), "abc");
        Assert.assertEquals(loaded.instance.getTrailer(), 0x01020304,
                "the trailer after a correctly sized fixed string must stay in sync");
        Assert.assertEquals(loaded.in.available(), 0,
                "the load must consume the stream exactly to the end of the structure");
    }

    @Test
    public void testCounterBasedStringMatchRoundTripsWithTrailer() throws Exception {
        byte[] data = dump(new CounterStringStruct(3, "abc"));
        Assert.assertEquals(data, new byte[]{0, 0, 0, 3, 'a', 'b', 'c', 1, 2, 3, 4});

        Loaded<CounterStringStruct> loaded = load(data, new CounterStringStruct());
        Assert.assertEquals(loaded.instance.getText(), "abc",
                "a counter-sized string whose byte length matches the counter must round-trip");
        Assert.assertEquals(loaded.instance.getTrailer(), 0x01020304,
                "the trailer after a counter-sized string must stay in sync");
        Assert.assertEquals(loaded.in.available(), 0);
    }

    private static void assertMismatch(FieldWriteException e, String fieldName, long expected, long actual) {
        String message = e.getMessage();
        Assert.assertNotNull(message);
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the field " + fieldName + ", got: " + message);
        Assert.assertTrue(message.contains("expected " + expected),
                "the error must name the expected byte length " + expected + ", got: " + message);
        Assert.assertTrue(message.contains("actual " + actual),
                "the error must name the actual byte length " + actual + ", got: " + message);
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    private static <T> Loaded<T> load(byte[] data, T instance) throws Exception {
        ByteArrayInputStream in = new ByteArrayInputStream(data);
        Object loaded = new InputStreamLoader(in, instance).load();
        return new Loaded<>(instance, in);
    }

    /** The loaded instance together with the stream, to assert the load consumed it fully. */
    private static class Loaded<T> {
        final T instance;
        final ByteArrayInputStream in;

        Loaded(T instance, ByteArrayInputStream in) {
            this.instance = instance;
            this.in = in;
        }
    }

    /** The issue-14 reproduction shape: @ContainerSize(2) string + int trailer. */
    public static class FixedSize2StringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private String text;

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public FixedSize2StringStruct() {
        }

        public FixedSize2StringStruct(String text) {
            this.text = text;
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

    public static class FixedSize4StringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(4)
        private String text;

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public FixedSize4StringStruct() {
        }

        public FixedSize4StringStruct(String text) {
            this.text = text;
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

    public static class FixedSize1StringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private String text;

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public FixedSize1StringStruct() {
        }

        public FixedSize1StringStruct(String text) {
            this.text = text;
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

    public static class FixedSize0StringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private String text;

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public FixedSize0StringStruct() {
        }

        public FixedSize0StringStruct(String text) {
            this.text = text;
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

    public static class FixedSize3StringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(3)
        private String text;

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public FixedSize3StringStruct() {
        }

        public FixedSize3StringStruct(String text) {
            this.text = text;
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

    public static class CounterStringStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private String text;

        @FieldOrder(index = 3)
        private int trailer = 0x01020304;

        public CounterStringStruct() {
        }

        public CounterStringStruct(int count, String text) {
            this.count = count;
            this.text = text;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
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

    public static class UnsignedByteCounterStringStruct {
        @FieldOrder(index = 1)
        private byte count = (byte) 0x80; // unsigned 128

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -127) // expected byte length: 128 - 127 = 1
        private String text;

        public UnsignedByteCounterStringStruct() {
        }

        public UnsignedByteCounterStringStruct(String text) {
            this.text = text;
        }

        public byte getCount() {
            return count;
        }

        public void setCount(byte count) {
            this.count = count;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }
    }
}
