package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.StringTerminator;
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
 * The issue-13 string representability contract of the dumper: a terminated string whose
 * encoded bytes contain the active terminator byte can not be read back — the loader stops
 * at the first terminator byte and everything after it desynchronizes the stream — so the
 * dumper must reject it with a {@link FieldWriteException} naming the field path instead of
 * writing a stream the loader misreads. The same applies to a string that has no
 * ISO-8859-1 representation at all: the strict encoding policy rejects characters above
 * U+00FF instead of silently replacing them (the replacement also loses the value and can
 * even produce the terminator byte itself, so the terminator check must run on the ENCODED
 * bytes). The check applies to every string position: plain and {@code @StringTerminator}
 * fields, {@code String[]} elements, {@code List<String>} elements and string map keys and
 * values. Strings without an active terminator (a {@code @ContainerSize} field is read by
 * fixed length) may legally contain any Latin-1 byte, including NUL, and representable
 * Latin-1 strings keep the existing byte format.
 *
 * @author Eugene Savin
 */
public class StringRepresentabilityTest {

    @Test
    public void testEmbeddedNulInPlainStringRejected() throws Exception {
        // the default terminator is 0: "a\0b" would be read back as "a" and the rest of
        // the string would be consumed as the trailer field
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new EmbeddedNulStringStruct());
            Assert.fail("a string containing the default NUL terminator must be rejected"
                    + " with a FieldWriteException, not written as a stream the loader misreads");
        } catch (FieldWriteException e) {
            Assert.assertNotNull(e.getMessage());
            Assert.assertTrue(e.getMessage().contains("name"),
                    "the error must name the field, got: " + e.getMessage());
        }
    }

    @Test
    public void testEmbeddedCustomTerminatorRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new EmbeddedCustomTerminatorStruct());
            Assert.fail("a string containing its @StringTerminator byte must be rejected"
                    + " with a FieldWriteException");
        } catch (FieldWriteException e) {
            Assert.assertNotNull(e.getMessage());
            Assert.assertTrue(e.getMessage().contains("name"),
                    "the error must name the field, got: " + e.getMessage());
        }
    }

    @Test
    public void testTerminatorCheckRunsOnEncodedBytes() throws Exception {
        // 'ä' itself is representable, but its ISO-8859-1 encoding IS the terminator byte
        // 0xE4 - the check must run on the encoded bytes, not on the chars
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new EncodedTerminatorStruct());
            Assert.fail("a string whose ENCODED bytes contain the terminator byte must be"
                    + " rejected with a FieldWriteException");
        } catch (FieldWriteException e) {
            Assert.assertNotNull(e.getMessage());
            Assert.assertTrue(e.getMessage().contains("name"),
                    "the error must name the field, got: " + e.getMessage());
        }
    }

    @Test
    public void testEmbeddedNulInListElementRejected() throws Exception {
        EmbeddedNulListStruct toDump = new EmbeddedNulListStruct();
        toDump.getValues().add("a");
        toDump.getValues().add("b\0c");
        assertRejected(toDump, "values[1]");
    }

    @Test
    public void testEmbeddedNulInStringArrayElementRejected() throws Exception {
        assertRejected(new EmbeddedNulStringArrayStruct(), "values[1]");
    }

    @Test
    public void testEmbeddedNulInMapKeyRejected() throws Exception {
        EmbeddedNulMapKeyStruct toDump = new EmbeddedNulMapKeyStruct();
        toDump.getMap().put("a\0b", 1);
        assertRejected(toDump, "map", "key");
    }

    @Test
    public void testEmbeddedNulInMapValueRejected() throws Exception {
        EmbeddedNulMapValueStruct toDump = new EmbeddedNulMapValueStruct();
        toDump.getMap().put("a", "b\0c");
        assertRejected(toDump, "map", "value");
    }

    @Test
    public void testNonLatin1StringRejected() throws Exception {
        // 'Привет' has no ISO-8859-1 representation: the strict policy must reject it
        // instead of silently replacing every character with '?'
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new NonLatin1StringStruct());
            Assert.fail("a string that is not representable in ISO-8859-1 must be rejected"
                    + " with a FieldWriteException, not silently replaced");
        } catch (FieldWriteException e) {
            Assert.assertNotNull(e.getMessage());
            Assert.assertTrue(e.getMessage().contains("name"),
                    "the error must name the field, got: " + e.getMessage());
        }
    }

    @Test
    public void testNonLatin1ListElementRejected() throws Exception {
        NonLatin1ListStruct toDump = new NonLatin1ListStruct();
        toDump.getValues().add("ok");
        toDump.getValues().add("Привет");
        assertRejected(toDump, "values[1]");
    }

    @Test
    public void testLatin1StringKeepsByteFormat() throws Exception {
        // a fully representable Latin-1 string keeps the existing byte format: ISO-8859-1
        // bytes plus the terminator; a ';' inside the value is fine because the ACTIVE
        // terminator of this field is the default NUL, not ';'
        Assert.assertEquals(dump(new Latin1StringStruct()),
                new byte[]{'a', ';', (byte) 0xE4, (byte) 0xF6, (byte) 0xFC, 0},
                "a representable Latin-1 string must keep the current ISO-8859-1 byte format");
    }

    @Test
    public void testSizedStringWithEmbeddedNulRoundTrips() throws Exception {
        // a @ContainerSize string has NO active terminator - the loader reads it by fixed
        // length, so an embedded NUL is representable and must stay writable
        SizedNulStringStruct loaded = (SizedNulStringStruct) load(dump(new SizedNulStringStruct()),
                new SizedNulStringStruct());
        Assert.assertEquals(loaded.getName(), "a\0b",
                "a sized string with an embedded NUL must round-trip: it has no terminator");
        Assert.assertEquals(loaded.getTrailer(), 0x01020304,
                "the field after a sized string with an embedded NUL must stay in sync");
    }

    private static void assertRejected(Object obj, String... messageParts) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(obj);
            Assert.fail("a string value that is not representable in the stream must be"
                    + " rejected with a FieldWriteException, not written silently");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message);
            for (String part : messageParts) {
                Assert.assertTrue(message.contains(part),
                        "the error must mention \"" + part + "\", got: " + message);
            }
        }
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    private static Object load(byte[] data, Object instance) throws Exception {
        return new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    public static class EmbeddedNulStringStruct {
        @FieldOrder(index = 1)
        private String name = "a\0b";

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class EmbeddedCustomTerminatorStruct {
        @FieldOrder(index = 1)
        @StringTerminator((byte) ';')
        private String name = "a;b";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class EncodedTerminatorStruct {
        @FieldOrder(index = 1)
        @StringTerminator((byte) 0xE4)
        private String name = "ä";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class EmbeddedNulListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<String> values = new ArrayList<>();

        public List<String> getValues() {
            return values;
        }

        public void setValues(List<String> values) {
            this.values = values;
        }
    }

    public static class EmbeddedNulStringArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private String[] values = {"a", "b\0c"};

        public String[] getValues() {
            return values;
        }

        public void setValues(String[] values) {
            this.values = values;
        }
    }

    public static class EmbeddedNulMapKeyStruct {
        @FieldOrder(index = 1)
        private int count = 1;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private Map<String, Integer> map = new LinkedHashMap<>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }

    public static class EmbeddedNulMapValueStruct {
        @FieldOrder(index = 1)
        private int count = 1;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private Map<String, String> map = new LinkedHashMap<>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public Map<String, String> getMap() {
            return map;
        }

        public void setMap(Map<String, String> map) {
            this.map = map;
        }
    }

    public static class NonLatin1StringStruct {
        @FieldOrder(index = 1)
        private String name = "Привет";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class NonLatin1ListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<String> values = new ArrayList<>();

        public List<String> getValues() {
            return values;
        }

        public void setValues(List<String> values) {
            this.values = values;
        }
    }

    public static class Latin1StringStruct {
        @FieldOrder(index = 1)
        private String name = "a;äöü";

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class SizedNulStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(3)
        private String name = "a\0b";

        @FieldOrder(index = 2)
        private int trailer = 0x01020304;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }
}
