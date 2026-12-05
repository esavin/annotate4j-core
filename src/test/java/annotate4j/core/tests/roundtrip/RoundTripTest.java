package annotate4j.core.tests.roundtrip;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.LittleEndian;
import annotate4j.core.bin.annotation.SkipBytes;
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
 * Round-trip tests for container and scalar fields (issue 10): load(dump(x)) must reproduce x
 * for Map and long[] fields (which the dumper previously could not write at all), for
 * List&lt;String&gt; fields (whose elements the loader reads as null-terminated strings),
 * and for fields annotated with @SkipBytes (which the dumper previously did not pad with
 * zero bytes). Null list elements have no stream representation and are rejected by the
 * dumper with a FieldWriteException (the issue-12 null contract).
 *
 * @author Eugene Savin
 */
public class RoundTripTest {

    @Test
    public void testMapRoundTrip() throws Exception {
        MapStruct toDump = new MapStruct();
        toDump.setCount(2);
        toDump.getMap().put("one", 1);
        toDump.getMap().put("two", 2);
        MapStruct loaded = (MapStruct) load(dump(toDump), new MapStruct());
        Assert.assertEquals(loaded.getMap(), toDump.getMap(),
                "a Map<String, Integer> field must round-trip: keys as null-terminated strings, values as ints");
    }

    @Test
    public void testMapWithStringValuesRoundTrip() throws Exception {
        MapWithStringValuesStruct toDump = new MapWithStringValuesStruct();
        toDump.setCount(2);
        toDump.getMap().put("a", "x");
        toDump.getMap().put("b", "y");
        MapWithStringValuesStruct loaded = (MapWithStringValuesStruct) load(dump(toDump), new MapWithStringValuesStruct());
        Assert.assertEquals(loaded.getMap(), toDump.getMap(),
                "a Map<String, String> field must round-trip: keys and values as null-terminated strings");
    }

    @Test
    public void testLongArrayRoundTrip() throws Exception {
        LongArrayStruct loaded = (LongArrayStruct) load(dump(new LongArrayStruct()), new LongArrayStruct());
        Assert.assertEquals(loaded.getValues(), new long[]{1L, -2L, 3000000000L},
                "a long[] field must round-trip (written element-wise, big-endian)");
    }

    @Test
    public void testIntArrayRoundTrip() throws Exception {
        IntArrayStruct loaded = (IntArrayStruct) load(dump(new IntArrayStruct()), new IntArrayStruct());
        Assert.assertEquals(loaded.getValues(), new int[]{1, -2, 3},
                "an int[] field must round-trip");
    }

    @Test
    public void testByteArrayRoundTrip() throws Exception {
        ByteArrayStruct loaded = (ByteArrayStruct) load(dump(new ByteArrayStruct()), new ByteArrayStruct());
        Assert.assertEquals(loaded.getValues(), new byte[]{1, -2, 3, -4},
                "a byte[] field must round-trip");
    }

    @Test
    public void testListOfStringsRoundTrip() throws Exception {
        StringListStruct toDump = new StringListStruct();
        toDump.getList().add("ab");
        toDump.getList().add("cd");
        StringListStruct loaded = (StringListStruct) load(dump(toDump), new StringListStruct());
        Assert.assertEquals(loaded.getList(), Arrays.asList("ab", "cd"),
                "List<String> elements must round-trip: the loader reads them as null-terminated strings");
    }

    @Test
    public void testListOfStringsDumpBytes() throws Exception {
        StringListStruct toDump = new StringListStruct();
        toDump.getList().add("ab");
        toDump.getList().add("cd");
        Assert.assertEquals(dump(toDump), new byte[]{'a', 'b', 0, 'c', 'd', 0},
                "each String list element must be dumped as ISO-8859-1 bytes plus the 0 terminator");
    }

    @Test
    public void testNullListElementRejectedByDumper() throws Exception {
        UntilEofStringListStruct toDump = new UntilEofStringListStruct();
        toDump.getList().add("a");
        toDump.getList().add(null);
        toDump.getList().add("b");
        // issue 12: null has no stream representation (the loader has no presence
        // encoding), so the dumper must reject the null element with a FieldWriteException
        // naming the element, instead of the old behavior of skipping it silently - the
        // silent skip wrote 2 elements for a 3-element list and desynchronized the loader.
        // The container is until-EOF because since issue 06 a SIZED container whose raw
        // size - counting null elements - differs from @ContainerSize is rejected by the
        // dumper before any element is written (nulls must not implicitly reduce the
        // actual count).
        try {
            dump(toDump);
            Assert.fail("a null list element must be rejected with a FieldWriteException (issue 12)");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains("list[1]"),
                    "the error must name the null element, got: " + e.getMessage());
        }
    }

    @Test
    public void testListOfIntsRoundTrip() throws Exception {
        IntListStruct toDump = new IntListStruct();
        toDump.getList().add(1);
        toDump.getList().add(-2);
        IntListStruct loaded = (IntListStruct) load(dump(toDump), new IntListStruct());
        Assert.assertEquals(loaded.getList(), Arrays.asList(1, -2),
                "List<Integer> elements must round-trip as big-endian ints");
    }

    @Test
    public void testSkipBytesValueRoundTrip() throws Exception {
        SkipBytesValueStruct loaded = (SkipBytesValueStruct) load(dump(new SkipBytesValueStruct()), new SkipBytesValueStruct());
        Assert.assertEquals(loaded.getA(), 1);
        Assert.assertEquals(loaded.getB(), 2,
                "@SkipBytes(value) must round-trip: the dumper writes the configured number of zero bytes");
    }

    @Test
    public void testSkipBytesValueDumpBytes() throws Exception {
        Assert.assertEquals(dump(new SkipBytesValueStruct()),
                new byte[]{0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 2},
                "the dumper must write 3 zero bytes before the @SkipBytes(3) field");
    }

    @Test
    public void testSkipBytesFieldNameRoundTrip() throws Exception {
        SkipBytesFieldStruct loaded = (SkipBytesFieldStruct) load(dump(new SkipBytesFieldStruct()), new SkipBytesFieldStruct());
        Assert.assertEquals(loaded.getPad(), (byte) 2);
        Assert.assertEquals(loaded.getB(), 5,
                "@SkipBytes(fieldName) must round-trip: the dumper writes the counter's number of zero bytes");
    }

    @Test
    public void testScalarFieldsRoundTrip() throws Exception {
        ScalarStruct loaded = (ScalarStruct) load(dump(new ScalarStruct()), new ScalarStruct());
        Assert.assertEquals(loaded.getB(), (byte) -3);
        Assert.assertEquals(loaded.getS(), (short) -300);
        Assert.assertEquals(loaded.getI(), -70000);
        Assert.assertEquals(loaded.getL(), 3000000000L);
        Assert.assertEquals(loaded.getLe(), 0x01020304,
                "a @LittleEndian scalar must round-trip");
    }

    @Test
    public void testNestedClassRoundTrip() throws Exception {
        OuterStruct loaded = (OuterStruct) load(dump(new OuterStruct()), new OuterStruct());
        Assert.assertEquals(loaded.getInner().getV(), 7,
                "a nested annotated object must round-trip");
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    private static Object load(byte[] data, Object instance) throws Exception {
        return new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    public static class MapStruct {
        @FieldOrder(index = 1)
        private int count;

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

    public static class MapWithStringValuesStruct {
        @FieldOrder(index = 1)
        private int count;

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

    public static class LongArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(3)
        private long[] values = {1L, -2L, 3000000000L};

        public long[] getValues() {
            return values;
        }

        public void setValues(long[] values) {
            this.values = values;
        }
    }

    public static class IntArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(3)
        private int[] values = {1, -2, 3};

        public int[] getValues() {
            return values;
        }

        public void setValues(int[] values) {
            this.values = values;
        }
    }

    public static class ByteArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(4)
        private byte[] values = {1, -2, 3, -4};

        public byte[] getValues() {
            return values;
        }

        public void setValues(byte[] values) {
            this.values = values;
        }
    }

    public static class StringListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private List<String> list = new ArrayList<>();

        public List<String> getList() {
            return list;
        }

        public void setList(List<String> list) {
            this.list = list;
        }
    }

    public static class UntilEofStringListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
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
        private List<Integer> list = new ArrayList<>();

        public List<Integer> getList() {
            return list;
        }

        public void setList(List<Integer> list) {
            this.list = list;
        }
    }

    public static class SkipBytesValueStruct {
        @FieldOrder(index = 1)
        private int a = 1;

        @FieldOrder(index = 2)
        @SkipBytes(3)
        private int b = 2;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }
    }

    public static class SkipBytesFieldStruct {
        @FieldOrder(index = 1)
        private byte pad = 2;

        @FieldOrder(index = 2)
        @SkipBytes(fieldName = "pad")
        private int b = 5;

        public byte getPad() {
            return pad;
        }

        public void setPad(byte pad) {
            this.pad = pad;
        }

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }
    }

    public static class ScalarStruct {
        @FieldOrder(index = 1)
        private byte b = -3;

        @FieldOrder(index = 2)
        private short s = -300;

        @FieldOrder(index = 3)
        private int i = -70000;

        @FieldOrder(index = 4)
        private long l = 3000000000L;

        @FieldOrder(index = 5)
        @LittleEndian
        private int le = 0x01020304;

        public byte getB() {
            return b;
        }

        public void setB(byte b) {
            this.b = b;
        }

        public short getS() {
            return s;
        }

        public void setS(short s) {
            this.s = s;
        }

        public int getI() {
            return i;
        }

        public void setI(int i) {
            this.i = i;
        }

        public long getL() {
            return l;
        }

        public void setL(long l) {
            this.l = l;
        }

        public int getLe() {
            return le;
        }

        public void setLe(int le) {
            this.le = le;
        }
    }

    public static class OuterStruct {
        @FieldOrder(index = 1)
        private Inner inner = new Inner();

        public Inner getInner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }
    }

    public static class Inner {
        @FieldOrder(index = 1)
        private int v = 7;

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }
    }
}
