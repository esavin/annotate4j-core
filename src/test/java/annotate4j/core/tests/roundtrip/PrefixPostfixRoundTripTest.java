package annotate4j.core.tests.roundtrip;

import annotate4j.core.annotation.FieldPostfix;
import annotate4j.core.annotation.FieldPrefix;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.exceptions.FieldReadException;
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
 * Round-trip tests for {@code FieldPrefix}/{@code FieldPostfix} (issue 30): the dumper
 * writes the ISO-8859-1 literal bytes of the annotations before/after a String value, a
 * nested object and every container element (list element, map key and value, String[]
 * element, object-array element), so the loader must consume and verify the same literals —
 * {@code load(dump(x))} reproduces {@code x} and the stream never desynchronizes. A literal
 * mismatch (corrupted or foreign stream) and a literal truncated by the end of the stream
 * fail the load with a typed {@link FieldReadException}.
 *
 * @author Eugene Savin
 */
public class PrefixPostfixRoundTripTest {

    @Test
    public void testPrefixedStringRoundTrip() throws Exception {
        PrefixedStringStruct loaded = (PrefixedStringStruct) load(dump(new PrefixedStringStruct()),
                new PrefixedStringStruct());
        Assert.assertEquals(loaded.getS(), "a",
                "a null-terminated String wrapped into @FieldPrefix/@FieldPostfix must round-trip:"
                        + " the loader consumes the literal bytes instead of reading them as value bytes");
        Assert.assertEquals(loaded.getTail(), 42,
                "the field after a prefixed/postfixed string must stay synchronized");
    }

    @Test
    public void testPrefixedTerminatedStringRoundTrip() throws Exception {
        PrefixedTerminatedStruct loaded = (PrefixedTerminatedStruct) load(dump(new PrefixedTerminatedStruct()),
                new PrefixedTerminatedStruct());
        Assert.assertEquals(loaded.getS(), "ab",
                "a @StringTerminator string wrapped into prefix/postfix must round-trip:"
                        + " the terminator belongs to the value, the postfix follows it");
    }

    @Test
    public void testPrefixedFixedSizeStringRoundTrip() throws Exception {
        PrefixedFixedSizeStruct loaded = (PrefixedFixedSizeStruct) load(dump(new PrefixedFixedSizeStruct()),
                new PrefixedFixedSizeStruct());
        Assert.assertEquals(loaded.getS(), "abc",
                "a fixed-size (@ContainerSize) string wrapped into prefix/postfix must round-trip");
    }

    @Test
    public void testPrefixedNestedObjectRoundTrip() throws Exception {
        PrefixedNestedStruct loaded = (PrefixedNestedStruct) load(dump(new PrefixedNestedStruct()),
                new PrefixedNestedStruct());
        Assert.assertEquals(loaded.getInner().getV(), 7,
                "a nested object wrapped into prefix/postfix must round-trip");
        Assert.assertEquals(loaded.getTail(), 42,
                "the field after a prefixed/postfixed nested object must stay synchronized");
    }

    @Test
    public void testPrefixedStringListElementsRoundTrip() throws Exception {
        StringListStruct toDump = new StringListStruct();
        toDump.getList().add("ab");
        toDump.getList().add("cd");
        StringListStruct loaded = (StringListStruct) load(dump(toDump), new StringListStruct());
        Assert.assertEquals(loaded.getList(), Arrays.asList("ab", "cd"),
                "every String list element is wrapped into prefix/postfix on dump, so the loader"
                        + " must consume the literals around every element");
    }

    @Test
    public void testPrefixedIntListElementsRoundTrip() throws Exception {
        IntListStruct toDump = new IntListStruct();
        toDump.getList().add(1);
        toDump.getList().add(-2);
        IntListStruct loaded = (IntListStruct) load(dump(toDump), new IntListStruct());
        Assert.assertEquals(loaded.getList(), Arrays.asList(1, -2),
                "every numeric list element is wrapped into prefix/postfix on dump, so the loader"
                        + " must consume the literals around every element");
    }

    @Test
    public void testPrefixedMapEntriesRoundTrip() throws Exception {
        MapStruct toDump = new MapStruct();
        toDump.setCount(2);
        toDump.getMap().put("one", 1);
        toDump.getMap().put("two", 2);
        MapStruct loaded = (MapStruct) load(dump(toDump), new MapStruct());
        Assert.assertEquals(loaded.getMap(), toDump.getMap(),
                "map keys and values are each wrapped into prefix/postfix on dump, so the loader"
                        + " must consume the literals around every key and every value");
    }

    @Test
    public void testPrefixedStringArrayElementsRoundTrip() throws Exception {
        StringArrayStruct loaded = (StringArrayStruct) load(dump(new StringArrayStruct()),
                new StringArrayStruct());
        Assert.assertEquals(loaded.getArray(), new String[]{"ab", "cd"},
                "every String[] element is wrapped into prefix/postfix on dump, so the loader"
                        + " must consume the literals around every element");
    }

    @Test
    public void testPrefixedObjectArrayElementsRoundTrip() throws Exception {
        ObjectArrayStruct loaded = (ObjectArrayStruct) load(dump(new ObjectArrayStruct()),
                new ObjectArrayStruct());
        Assert.assertEquals(loaded.getArray().length, 2);
        Assert.assertEquals(loaded.getArray()[0].getV(), 7,
                "every object-array element is wrapped into prefix/postfix on dump, so the loader"
                        + " must consume the literals around every element");
        Assert.assertEquals(loaded.getArray()[1].getV(), 8);
    }

    @Test
    public void testPrefixedUntilEofListRoundTrip() throws Exception {
        UntilEofStringListStruct toDump = new UntilEofStringListStruct();
        toDump.getList().add("a");
        toDump.getList().add("b");
        UntilEofStringListStruct loaded = (UntilEofStringListStruct) load(dump(toDump),
                new UntilEofStringListStruct());
        Assert.assertEquals(loaded.getList(), Arrays.asList("a", "b"),
                "an until-EOF list of prefixed elements must terminate normally: the end of"
                        + " stream exactly at the next element boundary (before its prefix)"
                        + " is the normal end of the container, not a failure");
    }

    @Test
    public void testPrefixMismatchRejected() throws Exception {
        byte[] bytes = dump(new PrefixedStringStruct());
        bytes[0] = 'X'; // corrupt the prefix literal
        try {
            load(bytes, new PrefixedStringStruct());
            Assert.fail("a stream whose prefix literal does not match @FieldPrefix must be"
                    + " rejected with a FieldReadException");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains("FieldPrefix"),
                    "the error must name the @FieldPrefix literal, got: " + e.getMessage());
            Assert.assertFalse(e.isStreamEof(),
                    "a literal mismatch is corrupted data, not an end of stream");
        }
    }

    @Test
    public void testPostfixMismatchRejected() throws Exception {
        // PrefixedTerminatedStruct dumps as '[', 'a', 'b', ';', ']' - the postfix is last
        byte[] bytes = dump(new PrefixedTerminatedStruct());
        bytes[bytes.length - 1] = 'X'; // corrupt the postfix literal after the terminator
        try {
            load(bytes, new PrefixedTerminatedStruct());
            Assert.fail("a stream whose postfix literal does not match @FieldPostfix must be"
                    + " rejected with a FieldReadException");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains("FieldPostfix"),
                    "the error must name the @FieldPostfix literal, got: " + e.getMessage());
            Assert.assertFalse(e.isStreamEof(),
                    "a literal mismatch is corrupted data, not an end of stream");
        }
    }

    @Test
    public void testTruncatedPrefixRejected() throws Exception {
        // the two-byte prefix "<:" is cut to one byte by the end of the stream
        try {
            load(new byte[]{'<'}, new PrefixedStringStruct());
            Assert.fail("a prefix literal truncated by the end of the stream must be rejected"
                    + " with a FieldReadException");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.isStreamEof(),
                    "a truncated literal is a genuine end of stream and must carry the"
                            + " stream-EOF marker so until-EOF containers can classify it");
        }
    }

    @Test
    public void testTruncatedPostfixRejected() throws Exception {
        // PrefixedTerminatedStruct dumps as '[', 'a', 'b', ';', ']' - keep everything but
        // the postfix byte, so the stream ends inside the postfix literal
        byte[] bytes = dump(new PrefixedTerminatedStruct());
        byte[] truncated = Arrays.copyOf(bytes, bytes.length - 1);
        try {
            load(truncated, new PrefixedTerminatedStruct());
            Assert.fail("a postfix literal truncated by the end of the stream must be rejected"
                    + " with a FieldReadException");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.isStreamEof(),
                    "a truncated literal is a genuine end of stream and must carry the"
                            + " stream-EOF marker so until-EOF containers can classify it");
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

    public static class PrefixedStringStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("<:")
        @FieldPostfix(":>")
        private String s = "a";

        @FieldOrder(index = 2)
        private int tail = 42;

        public String getS() {
            return s;
        }

        public void setS(String s) {
            this.s = s;
        }

        public int getTail() {
            return tail;
        }

        public void setTail(int tail) {
            this.tail = tail;
        }
    }

    public static class PrefixedTerminatedStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("[")
        @FieldPostfix("]")
        @StringTerminator((byte) ';')
        private String s = "ab";

        public String getS() {
            return s;
        }

        public void setS(String s) {
            this.s = s;
        }
    }

    public static class PrefixedFixedSizeStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("[")
        @FieldPostfix("]")
        @ContainerSize(3)
        private String s = "abc";

        public String getS() {
            return s;
        }

        public void setS(String s) {
            this.s = s;
        }
    }

    public static class PrefixedNestedStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("<")
        @FieldPostfix(">")
        private Inner inner = new Inner();

        @FieldOrder(index = 2)
        private int tail = 42;

        public Inner getInner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }

        public int getTail() {
            return tail;
        }

        public void setTail(int tail) {
            this.tail = tail;
        }
    }

    public static class StringListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private List<String> list = new ArrayList<>();

        public List<String> getList() {
            return list;
        }

        public void setList(List<String> list) {
            this.list = list;
        }
    }

    public static class IntListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private List<Integer> list = new ArrayList<>();

        public List<Integer> getList() {
            return list;
        }

        public void setList(List<Integer> list) {
            this.list = list;
        }
    }

    public static class MapStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        @FieldPrefix("[")
        @FieldPostfix("]")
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

    public static class StringArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private String[] array = {"ab", "cd"};

        public String[] getArray() {
            return array;
        }

        public void setArray(String[] array) {
            this.array = array;
        }
    }

    public static class ObjectArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private Inner[] array = {new Inner(), new Inner(8)};

        public Inner[] getArray() {
            return array;
        }

        public void setArray(Inner[] array) {
            this.array = array;
        }
    }

    public static class UntilEofStringListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private List<String> list = new ArrayList<>();

        public List<String> getList() {
            return list;
        }

        public void setList(List<String> list) {
            this.list = list;
        }
    }

    public static class Inner {
        @FieldOrder(index = 1)
        private int v = 7;

        public Inner() {
        }

        public Inner(int v) {
            this.v = v;
        }

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }
    }
}
