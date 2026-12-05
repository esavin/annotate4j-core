package annotate4j.core.tests.roundtrip;

import annotate4j.core.annotation.FieldPostfix;
import annotate4j.core.annotation.FieldPrefix;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/**
 * Round-trip tests for String fields (issue 10): load(dump(x)) must reproduce x, the dumper
 * must write the terminator byte the loader expects (the @StringTerminator value, 0 by
 * default, none for @ContainerSize fields), and string bytes must be ISO-8859-1 on both
 * sides regardless of the platform default charset. The expected byte sequences are
 * hard-coded so the tests are encoding-deterministic.
 *
 * @author Eugene Savin
 */
public class StringRoundTripTest {

    @Test
    public void testPlainStringRoundTrip() throws Exception {
        PlainStringStruct loaded = (PlainStringStruct) load(dump(new PlainStringStruct()), new PlainStringStruct());
        Assert.assertEquals(loaded.getName(), "hello",
                "a String field without annotations must round-trip (null-terminated by default)");
        Assert.assertEquals(loaded.getValue(), 42,
                "the field after a plain string must stay in sync");
    }

    @Test
    public void testPlainStringDumpWritesNullTerminator() throws Exception {
        Assert.assertEquals(dump(new SinglePlainStringStruct()), new byte[]{'h', 'i', 0},
                "a plain String field must be dumped as ISO-8859-1 bytes plus the default 0 terminator");
    }

    @Test
    public void testTerminatedStringRoundTrip() throws Exception {
        TerminatedStringStruct loaded = (TerminatedStringStruct) load(dump(new TerminatedStringStruct()), new TerminatedStringStruct());
        Assert.assertEquals(loaded.getName(), "ab",
                "a @StringTerminator string must round-trip");
        Assert.assertEquals(loaded.getValue(), 42,
                "the field after a terminated string must stay in sync");
    }

    @Test
    public void testTerminatedStringDumpBytes() throws Exception {
        Assert.assertEquals(dump(new SingleTerminatedStringStruct()), new byte[]{'a', 'b', 0x3B},
                "a @StringTerminator(';') string must be dumped as bytes plus the ';' terminator");
    }

    @Test
    public void testSizedStringRoundTrip() throws Exception {
        SizedStringStruct loaded = (SizedStringStruct) load(dump(new SizedStringStruct()), new SizedStringStruct());
        Assert.assertEquals(loaded.getName(), "hello",
                "a @ContainerSize string whose byte length matches the size must round-trip");
        Assert.assertEquals(loaded.getValue(), 42,
                "exactly containerSize bytes must be written for a sized string");
    }

    @Test
    public void testSizedStringDumpWritesNoTerminator() throws Exception {
        Assert.assertEquals(dump(new SingleSizedStringStruct()), new byte[]{'h', 'i'},
                "a @ContainerSize string must be dumped as-is, without a terminator byte");
    }

    @Test
    public void testNonAsciiLatin1StringRoundTrip() throws Exception {
        NonAsciiStringStruct loaded = (NonAsciiStringStruct) load(dump(new NonAsciiStringStruct()), new NonAsciiStringStruct());
        Assert.assertEquals(loaded.getName(), "äöü",
                "Latin-1 characters must round-trip unchanged");
        Assert.assertEquals(loaded.getValue(), 42,
                "the field after a non-ASCII string must stay in sync");
    }

    @Test
    public void testNonAsciiLatin1BytesAreIso88591() throws Exception {
        Assert.assertEquals(dump(new SingleNonAsciiStringStruct()),
                new byte[]{(byte) 0xE4, (byte) 0xF6, (byte) 0xFC, 0},
                "'äöü' must be dumped as the ISO-8859-1 bytes 0xE4 0xF6 0xFC plus the 0 terminator, " +
                        "independently of the platform default charset");
    }

    @Test
    public void testNonLatin1StringRejected() throws Exception {
        // contract change by issue 13: 'Привет' is not representable in ISO-8859-1, and the
        // strict encoding policy (CharsetEncoder with CodingErrorAction.REPORT) must reject
        // it instead of silently replacing every character with '?' and losing the value
        try {
            dump(new CyrillicStringStruct());
            Assert.fail("a string that is not representable in ISO-8859-1 must be rejected"
                    + " with a FieldWriteException, not silently replaced (issue 13)");
        } catch (annotate4j.core.bin.dump.exceptions.FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("name"),
                    "the error must name the field, got: " + e.getMessage());
        }
    }

    @Test
    public void testTerminatedStringWithPrefixPostfixDumpBytes() throws Exception {
        Assert.assertEquals(dump(new PrefixedTerminatedStringStruct()),
                new byte[]{'[', 'a', 'b', 0x3B, ']'},
                "the terminator belongs to the value: prefix, string bytes, terminator, postfix");
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    private static Object load(byte[] data, Object instance) throws Exception {
        return new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    public static class PlainStringStruct {
        @FieldOrder(index = 1)
        private String name = "hello";

        @FieldOrder(index = 2)
        private int value = 42;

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

    public static class SinglePlainStringStruct {
        @FieldOrder(index = 1)
        private String name = "hi";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class TerminatedStringStruct {
        @FieldOrder(index = 1)
        @StringTerminator((byte) ';')
        private String name = "ab";

        @FieldOrder(index = 2)
        private int value = 42;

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

    public static class SingleTerminatedStringStruct {
        @FieldOrder(index = 1)
        @StringTerminator((byte) ';')
        private String name = "ab";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class SizedStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(5)
        private String name = "hello";

        @FieldOrder(index = 2)
        private int value = 42;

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

    public static class SingleSizedStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private String name = "hi";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class NonAsciiStringStruct {
        @FieldOrder(index = 1)
        @StringTerminator(0)
        private String name = "äöü";

        @FieldOrder(index = 2)
        private int value = 42;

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

    public static class SingleNonAsciiStringStruct {
        @FieldOrder(index = 1)
        @StringTerminator(0)
        private String name = "äöü";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class CyrillicStringStruct {
        @FieldOrder(index = 1)
        @StringTerminator(0)
        private String name = "Привет";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class PrefixedTerminatedStringStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("[")
        @FieldPostfix("]")
        @StringTerminator((byte) ';')
        private String name = "ab";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
