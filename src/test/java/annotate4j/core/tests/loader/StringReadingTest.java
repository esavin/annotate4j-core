package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;

/**
 * Tests for GenericLoader.readString: a String field without annotations must be read as a
 * null-terminated string, @StringTerminator selects a custom terminator byte, @ContainerSize
 * selects a fixed byte count, and @StringTerminator wins when both annotations are present.
 * See issue 02 (String without annotations crashed with NegativeArraySizeException).
 *
 * @author Eugene Savin
 */
public class StringReadingTest {

    @Test
    public void testStringWithoutAnnotationsReadsUntilNull() throws Exception {
        // stream: 'h' 'i' NUL
        byte[] data = {'h', 'i', 0};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new PlainStringStruct()).load();
        Assert.assertEquals(((PlainStringStruct) result).getName(), "hi",
                "String without annotations must be read as a null-terminated string");
    }

    @Test
    public void testStringWithoutAnnotationsHighBytes() throws Exception {
        // bytes 0xC3 0xA9 must map to chars U+00C3 U+00A9 (ISO-8859-1), not be mangled by sign extension
        byte[] data = {(byte) 0xC3, (byte) 0xA9, 0};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new PlainStringStruct()).load();
        Assert.assertEquals(((PlainStringStruct) result).getName(), "\u00C3\u00A9",
                "bytes above 0x7F must be decoded one byte per char");
    }

    @Test
    public void testStringTerminatorCustomByte() throws Exception {
        // 'h' 'i' 0x7F terminated by custom terminator 0x7F; the following int must stay readable
        byte[] data = {'h', 'i', 0x7F, 0, 0, 0, 42};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new CustomTerminatedStruct()).load();
        Assert.assertEquals(((CustomTerminatedStruct) result).getName(), "hi",
                "String must be read until the byte named by @StringTerminator");
        Assert.assertEquals(((CustomTerminatedStruct) result).getValue(), 42,
                "the terminator byte must be consumed, the stream must stay in sync");
    }

    @Test
    public void testContainerSizeFixedLength() throws Exception {
        // @ContainerSize(value = 2): exactly 2 bytes, no terminator involved
        byte[] data = {'h', 'i', 0, 0, 0, 42};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new SizedStringStruct()).load();
        Assert.assertEquals(((SizedStringStruct) result).getName(), "hi",
                "String with @ContainerSize must be read as a fixed number of bytes");
        Assert.assertEquals(((SizedStringStruct) result).getValue(), 42,
                "exactly containerSize bytes must be consumed");
    }

    @Test
    public void testStringTerminatorWinsOverContainerSize() throws Exception {
        // both annotations: terminator has priority; a size-based read of 10 bytes would hit EOF here
        byte[] data = {'h', 'i', 0, 0, 0, 0, 42};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new TerminatedAndSizedStruct()).load();
        Assert.assertEquals(((TerminatedAndSizedStruct) result).getName(), "hi",
                "@StringTerminator must take priority over @ContainerSize");
        Assert.assertEquals(((TerminatedAndSizedStruct) result).getValue(), 42,
                "the stream must stay in sync after the terminator byte");
    }

    public static class PlainStringStruct {
        @FieldOrder(index = 1)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class CustomTerminatedStruct {
        @FieldOrder(index = 1)
        @StringTerminator(0x7F)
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

    public static class SizedStringStruct {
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

    public static class TerminatedAndSizedStruct {
        @FieldOrder(index = 1)
        @StringTerminator(0)
        @ContainerSize(10)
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
}
