package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.EOFException;

/**
 * Tests for the size guard of a fixed-size String field (issue 15).
 *
 * <p>The resolved {@code long} size of a {@code @ContainerSize} String used to be narrowed
 * to {@code int} for the buffer allocation while the read loop kept the original
 * {@code long}: a size of {@code 2^32} allocated a zero-length buffer and then wrote into
 * it ({@code ArrayIndexOutOfBoundsException}), other out-of-range sizes produced
 * {@code NegativeArraySizeException} or an uncontrolled allocation — none of them the
 * declared checked exception.
 *
 * <p>The contract: a fixed String size outside {@code 0..Integer.MAX_VALUE} — and a size
 * above the configurable maximum of the loader — is rejected with a
 * {@code FieldReadException} BEFORE any buffer is allocated; ordinary empty and fixed
 * strings keep reading correctly, and a truncated fixed string is a
 * {@code FieldReadException} with an {@code EOFException} cause.
 *
 * @author Eugene Savin
 */
public class FixedStringSizeLimitTest {

    // ------------------------------------------------------------------
    // Out-of-range fixed sizes: a typed FieldReadException before any allocation
    // ------------------------------------------------------------------

    @Test
    public void testFixedSize2Pow32Rejected() throws Exception {
        // the reproduction from the issue: (int) 2^32 == 0, so a zero-length buffer was
        // allocated and the read loop (still bounded by the long) wrote buffer[0]
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[16]), new Fixed2Pow32StringStruct()).load();
            Assert.fail("a fixed String size of 2^32 must be rejected with a FieldReadException"
                    + " before any buffer is allocated");
        } catch (FieldReadException e) {
            assertSizeRejected(e, "name", "4294967296");
        }
    }

    @Test
    public void testFixedSizeIntegerMaxValuePlusOneRejected() throws Exception {
        // (int) (Integer.MAX_VALUE + 1L) == Integer.MIN_VALUE: pre-fix NegativeArraySizeException
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[16]),
                    new FixedIntMaxPlusOneStringStruct()).load();
            Assert.fail("a fixed String size of Integer.MAX_VALUE + 1 must be rejected with a"
                    + " FieldReadException before any buffer is allocated");
        } catch (FieldReadException e) {
            assertSizeRejected(e, "name", "2147483648");
        }
    }

    @Test
    public void testFixedSizeLongMaxValueRejected() throws Exception {
        // (int) Long.MAX_VALUE == -1: pre-fix NegativeArraySizeException
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[16]), new FixedLongMaxStringStruct()).load();
            Assert.fail("a fixed String size of Long.MAX_VALUE must be rejected with a"
                    + " FieldReadException before any buffer is allocated");
        } catch (FieldReadException e) {
            assertSizeRejected(e, "name", String.valueOf(Long.MAX_VALUE));
        }
    }

    @Test
    public void testNegativeFixedSizeRejected() throws Exception {
        // pre-fix NegativeArraySizeException from new byte[(int) -1000]
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[16]), new NegativeFixedStringStruct()).load();
            Assert.fail("a negative fixed String size must be rejected with a FieldReadException"
                    + " before any buffer is allocated");
        } catch (FieldReadException e) {
            assertSizeRejected(e, "name", "-1000");
        }
    }

    @Test
    public void testCounterSize2Pow32Rejected() throws Exception {
        // the same overflow through a counter field: size = 0x0000000100000000
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 0, 'h', 'i'};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new Counter2Pow32StringStruct()).load();
            Assert.fail("a counter-based String size of 2^32 must be rejected with a"
                    + " FieldReadException before any buffer is allocated");
        } catch (FieldReadException e) {
            assertSizeRejected(e, "name", "4294967296");
        }
    }

    private static void assertSizeRejected(FieldReadException e, String fieldName, String size) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the size-limit error must have a message");
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the String field '" + fieldName + "', got: " + message);
        Assert.assertTrue(message.contains(size),
                "the error must name the rejected size " + size + ", got: " + message);
    }

    // ------------------------------------------------------------------
    // Configurable maximum size for untrusted input
    // ------------------------------------------------------------------

    @Test
    public void testConfiguredMaximumRejectsLargerSize() throws Exception {
        // even a size within Integer.MAX_VALUE must be rejectable for untrusted input:
        // the configured maximum guards against an unwanted multi-gigabyte allocation
        byte[] data = new byte[100];
        InputStreamLoader loader = new InputStreamLoader(new ByteArrayInputStream(data), new HundredByteStringStruct());
        loader.setMaxFixedStringBytes(10);
        try {
            loader.load();
            Assert.fail("a fixed String size above the configured maximum must be rejected with a"
                    + " FieldReadException before any buffer is allocated");
        } catch (FieldReadException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the configured-maximum error must have a message");
            Assert.assertTrue(message.contains("name"),
                    "the error must name the String field 'name', got: " + message);
            Assert.assertTrue(message.contains("100") && message.contains("10"),
                    "the error must name both the rejected size and the configured maximum, got: " + message);
        }
    }

    @Test
    public void testConfiguredMaximumAllowsSizeWithinLimit() throws Exception {
        // a size exactly at the configured maximum is still legal
        byte[] data = {'h', 'i', 0, 0, 0, 42};
        InputStreamLoader loader = new InputStreamLoader(new ByteArrayInputStream(data), new TwoByteStringStruct());
        loader.setMaxFixedStringBytes(2);
        Object result = loader.load();
        Assert.assertEquals(((TwoByteStringStruct) result).getName(), "hi",
                "a fixed String size at the configured maximum must still be read");
        Assert.assertEquals(((TwoByteStringStruct) result).getValue(), 42,
                "the stream must stay in sync after the fixed-size String");
    }

    @Test
    public void testSetMaxFixedStringBytesRejectsNegative() {
        InputStreamLoader loader = new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new TwoByteStringStruct());
        try {
            loader.setMaxFixedStringBytes(-1);
            Assert.fail("a negative maximum must be rejected with an IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    @Test
    public void testDefaultMaximumIsIntegerMaxValue() {
        Assert.assertEquals(annotate4j.core.bin.loader.GenericLoader.DEFAULT_MAX_FIXED_STRING_BYTES,
                Integer.MAX_VALUE,
                "the default maximum must keep every previously readable size readable");
    }

    // ------------------------------------------------------------------
    // Ordinary fixed strings keep working
    // ------------------------------------------------------------------

    @Test
    public void testEmptyFixedStringReadsAndStaysInSync() throws Exception {
        byte[] data = {0, 0, 0, 42};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new EmptyFixedStringStruct()).load();
        Assert.assertEquals(((EmptyFixedStringStruct) result).getName(), "",
                "a zero-size fixed String must read as the empty string");
        Assert.assertEquals(((EmptyFixedStringStruct) result).getValue(), 42,
                "a zero-size fixed String must consume no bytes: the next field must stay in sync");
    }

    @Test
    public void testTruncatedFixedStringWrapsEof() throws Exception {
        // 3 of the 5 declared bytes are present: the load must fail with a
        // FieldReadException caused by the end of the stream
        byte[] data = {'h', 'i', '!'};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new TruncatedFixedStringStruct()).load();
            Assert.fail("a truncated fixed String must fail the load");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getCause() instanceof EOFException,
                    "a truncated fixed String must be wrapped with an EOFException cause, got: " + e.getCause());
        }
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class Fixed2Pow32StringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(4294967296L) // 2^32: narrows to 0 as an int
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class FixedIntMaxPlusOneStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2147483648L) // Integer.MAX_VALUE + 1: narrows to Integer.MIN_VALUE
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class FixedLongMaxStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(Long.MAX_VALUE) // narrows to -1 as an int
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class NegativeFixedStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(-1000)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class Counter2Pow32StringStruct {
        @FieldOrder(index = 1)
        private long size;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "size")
        private String name;

        public long getSize() {
            return size;
        }

        public void setSize(long size) {
            this.size = size;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class HundredByteStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(100)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class TwoByteStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private String name;

        @FieldOrder(index = 2)
        private int value;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class EmptyFixedStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private String name;

        @FieldOrder(index = 2)
        private int value;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class TruncatedFixedStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(5)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
