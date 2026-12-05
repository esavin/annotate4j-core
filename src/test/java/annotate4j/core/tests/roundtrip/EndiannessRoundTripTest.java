package annotate4j.core.tests.roundtrip;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.LittleEndian;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Issue 09: the endianness contract of {@code @LittleEndian} is uniform across every
 * supported position — scalar fields, primitive and boxed numeric arrays, numeric lists
 * and numeric map keys/values, both sized and until-EOF. For each combination of
 * container kind, size mode and endianness the test asserts the exact dump bytes (the
 * declared byte order on the wire), the round-trip of the content, the trailer field
 * after (sized) or before (until-EOF, which consumes the stream to the end) the
 * container, and that the load consumes the stream exactly to the end of the structure.
 *
 * @author Eugene Savin
 */
public class EndiannessRoundTripTest {

    private static final short SHORT_V = 0x0102;
    private static final int INT_V = 0x01020304;
    private static final long LONG_V = 0x0102030405060708L;
    private static final int TRAILER_V = 0x0A0B0C0D;
    private static final int MAP_KEY_V = 0x11121314;
    private static final int MAP_VALUE_V = 0x21222324;

    private static final byte[] SHORT_BE = {0x01, 0x02};
    private static final byte[] SHORT_LE = {0x02, 0x01};
    private static final byte[] INT_BE = {0x01, 0x02, 0x03, 0x04};
    private static final byte[] INT_LE = {0x04, 0x03, 0x02, 0x01};
    private static final byte[] LONG_BE = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08};
    private static final byte[] LONG_LE = {0x08, 0x07, 0x06, 0x05, 0x04, 0x03, 0x02, 0x01};
    private static final byte[] TRAILER_BYTES = {0x0A, 0x0B, 0x0C, 0x0D};
    private static final byte[] MAP_KEY_BE = {0x11, 0x12, 0x13, 0x14};
    private static final byte[] MAP_KEY_LE = {0x14, 0x13, 0x12, 0x11};
    private static final byte[] MAP_VALUE_BE = {0x21, 0x22, 0x23, 0x24};
    private static final byte[] MAP_VALUE_LE = {0x24, 0x23, 0x22, 0x21};
    private static final byte[] STRING_KEY_BYTES = {0x6B, 0x00}; // "k" + null terminator

    @DataProvider(name = "endiannessCases")
    public static Object[][] endiannessCases() {
        return new Object[][]{
                {"sized scalar short/int/long, big-endian (default)", SizedScalarsBE.class,
                        concat(SHORT_BE, INT_BE, LONG_BE, TRAILER_BYTES)},
                {"sized scalar short/int/long, little-endian", SizedScalarsLE.class,
                        concat(SHORT_LE, INT_LE, LONG_LE, TRAILER_BYTES)},
                {"sized short[]/int[]/long[], big-endian (default)", SizedPrimitiveArraysBE.class,
                        concat(SHORT_BE, INT_BE, LONG_BE, TRAILER_BYTES)},
                {"sized short[]/int[]/long[], little-endian", SizedPrimitiveArraysLE.class,
                        concat(SHORT_LE, INT_LE, LONG_LE, TRAILER_BYTES)},
                {"sized Short[]/Integer[]/Long[], big-endian (default)", SizedBoxedArraysBE.class,
                        concat(SHORT_BE, INT_BE, LONG_BE, TRAILER_BYTES)},
                {"sized Short[]/Integer[]/Long[], little-endian", SizedBoxedArraysLE.class,
                        concat(SHORT_LE, INT_LE, LONG_LE, TRAILER_BYTES)},
                {"sized List<Short>/<Integer>/<Long>, big-endian (default)", SizedListsBE.class,
                        concat(SHORT_BE, INT_BE, LONG_BE, TRAILER_BYTES)},
                {"sized List<Short>/<Integer>/<Long>, little-endian", SizedListsLE.class,
                        concat(SHORT_LE, INT_LE, LONG_LE, TRAILER_BYTES)},
                {"sized Map<Integer, Integer>, big-endian (default)", SizedIntMapBE.class,
                        concat(MAP_KEY_BE, MAP_VALUE_BE, TRAILER_BYTES)},
                {"sized Map<Integer, Integer>, little-endian", SizedIntMapLE.class,
                        concat(MAP_KEY_LE, MAP_VALUE_LE, TRAILER_BYTES)},
                {"sized Map<String, Integer>, big-endian (default)", SizedStringKeyMapBE.class,
                        concat(STRING_KEY_BYTES, INT_BE, TRAILER_BYTES)},
                {"sized Map<String, Integer>, little-endian", SizedStringKeyMapLE.class,
                        concat(STRING_KEY_BYTES, INT_LE, TRAILER_BYTES)},
                {"until-EOF short[], big-endian (default)", EofShortArrayBE.class,
                        concat(TRAILER_BYTES, SHORT_BE)},
                {"until-EOF short[], little-endian", EofShortArrayLE.class,
                        concat(TRAILER_BYTES, SHORT_LE)},
                {"until-EOF int[], big-endian (default)", EofIntArrayBE.class,
                        concat(TRAILER_BYTES, INT_BE)},
                {"until-EOF int[], little-endian", EofIntArrayLE.class,
                        concat(TRAILER_BYTES, INT_LE)},
                {"until-EOF long[], big-endian (default)", EofLongArrayBE.class,
                        concat(TRAILER_BYTES, LONG_BE)},
                {"until-EOF long[], little-endian", EofLongArrayLE.class,
                        concat(TRAILER_BYTES, LONG_LE)},
                {"until-EOF Short[], big-endian (default)", EofShortBoxedArrayBE.class,
                        concat(TRAILER_BYTES, SHORT_BE)},
                {"until-EOF Short[], little-endian", EofShortBoxedArrayLE.class,
                        concat(TRAILER_BYTES, SHORT_LE)},
                {"until-EOF Integer[], big-endian (default)", EofIntBoxedArrayBE.class,
                        concat(TRAILER_BYTES, INT_BE)},
                {"until-EOF Integer[], little-endian", EofIntBoxedArrayLE.class,
                        concat(TRAILER_BYTES, INT_LE)},
                {"until-EOF Long[], big-endian (default)", EofLongBoxedArrayBE.class,
                        concat(TRAILER_BYTES, LONG_BE)},
                {"until-EOF Long[], little-endian", EofLongBoxedArrayLE.class,
                        concat(TRAILER_BYTES, LONG_LE)},
                {"until-EOF List<Short>, big-endian (default)", EofShortListBE.class,
                        concat(TRAILER_BYTES, SHORT_BE)},
                {"until-EOF List<Short>, little-endian", EofShortListLE.class,
                        concat(TRAILER_BYTES, SHORT_LE)},
                {"until-EOF List<Integer>, big-endian (default)", EofIntListBE.class,
                        concat(TRAILER_BYTES, INT_BE)},
                {"until-EOF List<Integer>, little-endian", EofIntListLE.class,
                        concat(TRAILER_BYTES, INT_LE)},
                {"until-EOF List<Long>, big-endian (default)", EofLongListBE.class,
                        concat(TRAILER_BYTES, LONG_BE)},
                {"until-EOF List<Long>, little-endian", EofLongListLE.class,
                        concat(TRAILER_BYTES, LONG_LE)},
                {"until-EOF Map<Integer, Integer>, big-endian (default)", EofIntMapBE.class,
                        concat(TRAILER_BYTES, MAP_KEY_BE, MAP_VALUE_BE)},
                {"until-EOF Map<Integer, Integer>, little-endian", EofIntMapLE.class,
                        concat(TRAILER_BYTES, MAP_KEY_LE, MAP_VALUE_LE)},
        };
    }

    @Test(dataProvider = "endiannessCases")
    public void testLoadDumpRoundTrip(String name, Class<? extends EndianStruct> structClass,
                                      byte[] expectedBytes) throws Exception {
        EndianStruct toDump = structClass.getDeclaredConstructor().newInstance();
        byte[] data = dump(toDump);
        Assert.assertEquals(data, expectedBytes,
                name + ": the dump must write every multi-byte number in the declared byte order");

        ByteArrayInputStream in = new ByteArrayInputStream(data);
        EndianStruct loadTarget = structClass.getDeclaredConstructor().newInstance();
        loadTarget.clearContainer();
        EndianStruct loaded = (EndianStruct) new InputStreamLoader(in, loadTarget).load();
        Assert.assertEquals(loaded.container(), toDump.container(),
                name + ": the container content must round-trip");
        Assert.assertEquals(loaded.trailer(), TRAILER_V,
                name + ": the trailer field must stay in sync with the container");
        Assert.assertEquals(in.available(), 0,
                name + ": the load must consume the stream exactly to the end of the structure");
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            bos.write(p, 0, p.length);
        }
        return bos.toByteArray();
    }

    private static List<Short> box(short[] array) {
        List<Short> boxed = new ArrayList<>();
        for (short v : array) {
            boxed.add(v);
        }
        return boxed;
    }

    private static List<Integer> box(int[] array) {
        List<Integer> boxed = new ArrayList<>();
        for (int v : array) {
            boxed.add(v);
        }
        return boxed;
    }

    private static List<Long> box(long[] array) {
        List<Long> boxed = new ArrayList<>();
        for (long v : array) {
            boxed.add(v);
        }
        return boxed;
    }

    /**
     * The uniform view of every structure in the matrix: the container (or scalar) content
     * in a canonical, {@code equals}-comparable form and the trailer value.
     */
    public interface EndianStruct {
        Object container();

        int trailer();

        /**
         * Empties the container of a freshly created load instance: the loader fills a
         * {@code List}/{@code Map} returned by the getter in place, so a pre-initialized
         * collection would accumulate the read elements on top of the initial ones.
         * Scalars and arrays are overwritten through the setter and need no reset.
         */
        default void clearContainer() {
        }
    }

    /**
     * Base of the sized structures: the trailer follows the container (index 100 sorts
     * after every container index), so a container that reads too few or too many bytes
     * desynchronizes the trailer and the final stream-position check.
     */
    public abstract static class SizedStruct implements EndianStruct {
        @FieldOrder(index = 100)
        private int trailer = TRAILER_V;

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }

        @Override
        public int trailer() {
            return trailer;
        }
    }

    /**
     * Base of the until-EOF structures: an until-EOF container consumes the stream to the
     * end, so the trailer precedes it; the final stream-position check still catches an
     * under-reading container.
     */
    public abstract static class UntilEofStruct implements EndianStruct {
        @FieldOrder(index = 1)
        private int trailer = TRAILER_V;

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }

        @Override
        public int trailer() {
            return trailer;
        }
    }

    public static class SizedScalarsBE extends SizedStruct {
        @FieldOrder(index = 1)
        private short s = SHORT_V;

        @FieldOrder(index = 2)
        private int i = INT_V;

        @FieldOrder(index = 3)
        private long l = LONG_V;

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

        @Override
        public Object container() {
            return List.of(getS(), getI(), getL());
        }
    }

    public static class SizedScalarsLE extends SizedStruct {
        @FieldOrder(index = 1)
        @LittleEndian
        private short s = SHORT_V;

        @FieldOrder(index = 2)
        @LittleEndian
        private int i = INT_V;

        @FieldOrder(index = 3)
        @LittleEndian
        private long l = LONG_V;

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

        @Override
        public Object container() {
            return List.of(getS(), getI(), getL());
        }
    }

    public static class SizedPrimitiveArraysBE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private short[] shorts = {SHORT_V};

        @FieldOrder(index = 2)
        @ContainerSize(1)
        private int[] ints = {INT_V};

        @FieldOrder(index = 3)
        @ContainerSize(1)
        private long[] longs = {LONG_V};

        public short[] getShorts() {
            return shorts;
        }

        public void setShorts(short[] shorts) {
            this.shorts = shorts;
        }

        public int[] getInts() {
            return ints;
        }

        public void setInts(int[] ints) {
            this.ints = ints;
        }

        public long[] getLongs() {
            return longs;
        }

        public void setLongs(long[] longs) {
            this.longs = longs;
        }

        @Override
        public Object container() {
            return List.of(box(shorts), box(ints), box(longs));
        }
    }

    public static class SizedPrimitiveArraysLE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        @LittleEndian
        private short[] shorts = {SHORT_V};

        @FieldOrder(index = 2)
        @ContainerSize(1)
        @LittleEndian
        private int[] ints = {INT_V};

        @FieldOrder(index = 3)
        @ContainerSize(1)
        @LittleEndian
        private long[] longs = {LONG_V};

        public short[] getShorts() {
            return shorts;
        }

        public void setShorts(short[] shorts) {
            this.shorts = shorts;
        }

        public int[] getInts() {
            return ints;
        }

        public void setInts(int[] ints) {
            this.ints = ints;
        }

        public long[] getLongs() {
            return longs;
        }

        public void setLongs(long[] longs) {
            this.longs = longs;
        }

        @Override
        public Object container() {
            return List.of(box(shorts), box(ints), box(longs));
        }
    }

    public static class SizedBoxedArraysBE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Short[] shorts = {SHORT_V};

        @FieldOrder(index = 2)
        @ContainerSize(1)
        private Integer[] ints = {INT_V};

        @FieldOrder(index = 3)
        @ContainerSize(1)
        private Long[] longs = {LONG_V};

        public Short[] getShorts() {
            return shorts;
        }

        public void setShorts(Short[] shorts) {
            this.shorts = shorts;
        }

        public Integer[] getInts() {
            return ints;
        }

        public void setInts(Integer[] ints) {
            this.ints = ints;
        }

        public Long[] getLongs() {
            return longs;
        }

        public void setLongs(Long[] longs) {
            this.longs = longs;
        }

        @Override
        public Object container() {
            return List.of(List.of(shorts), List.of(ints), List.of(longs));
        }
    }

    public static class SizedBoxedArraysLE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        @LittleEndian
        private Short[] shorts = {SHORT_V};

        @FieldOrder(index = 2)
        @ContainerSize(1)
        @LittleEndian
        private Integer[] ints = {INT_V};

        @FieldOrder(index = 3)
        @ContainerSize(1)
        @LittleEndian
        private Long[] longs = {LONG_V};

        public Short[] getShorts() {
            return shorts;
        }

        public void setShorts(Short[] shorts) {
            this.shorts = shorts;
        }

        public Integer[] getInts() {
            return ints;
        }

        public void setInts(Integer[] ints) {
            this.ints = ints;
        }

        public Long[] getLongs() {
            return longs;
        }

        public void setLongs(Long[] longs) {
            this.longs = longs;
        }

        @Override
        public Object container() {
            return List.of(List.of(shorts), List.of(ints), List.of(longs));
        }
    }

    public static class SizedListsBE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<Short> shorts = new ArrayList<>(List.of(SHORT_V));

        @FieldOrder(index = 2)
        @ContainerSize(1)
        private List<Integer> ints = new ArrayList<>(List.of(INT_V));

        @FieldOrder(index = 3)
        @ContainerSize(1)
        private List<Long> longs = new ArrayList<>(List.of(LONG_V));

        public List<Short> getShorts() {
            return shorts;
        }

        public void setShorts(List<Short> shorts) {
            this.shorts = shorts;
        }

        public List<Integer> getInts() {
            return ints;
        }

        public void setInts(List<Integer> ints) {
            this.ints = ints;
        }

        public List<Long> getLongs() {
            return longs;
        }

        public void setLongs(List<Long> longs) {
            this.longs = longs;
        }

        @Override
        public Object container() {
            return List.of(shorts, ints, longs);
        }

        @Override
        public void clearContainer() {
            shorts.clear();
            ints.clear();
            longs.clear();
        }
    }

    public static class SizedListsLE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        @LittleEndian
        private List<Short> shorts = new ArrayList<>(List.of(SHORT_V));

        @FieldOrder(index = 2)
        @ContainerSize(1)
        @LittleEndian
        private List<Integer> ints = new ArrayList<>(List.of(INT_V));

        @FieldOrder(index = 3)
        @ContainerSize(1)
        @LittleEndian
        private List<Long> longs = new ArrayList<>(List.of(LONG_V));

        public List<Short> getShorts() {
            return shorts;
        }

        public void setShorts(List<Short> shorts) {
            this.shorts = shorts;
        }

        public List<Integer> getInts() {
            return ints;
        }

        public void setInts(List<Integer> ints) {
            this.ints = ints;
        }

        public List<Long> getLongs() {
            return longs;
        }

        public void setLongs(List<Long> longs) {
            this.longs = longs;
        }

        @Override
        public Object container() {
            return List.of(shorts, ints, longs);
        }

        @Override
        public void clearContainer() {
            shorts.clear();
            ints.clear();
            longs.clear();
        }
    }

    public static class SizedIntMapBE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Map<Integer, Integer> map = new LinkedHashMap<>(Map.of(MAP_KEY_V, MAP_VALUE_V));

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }

        @Override
        public Object container() {
            return map;
        }

        @Override
        public void clearContainer() {
            map.clear();
        }
    }

    public static class SizedIntMapLE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        @LittleEndian
        private Map<Integer, Integer> map = new LinkedHashMap<>(Map.of(MAP_KEY_V, MAP_VALUE_V));

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }

        @Override
        public Object container() {
            return map;
        }

        @Override
        public void clearContainer() {
            map.clear();
        }
    }

    public static class SizedStringKeyMapBE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Map<String, Integer> map = new LinkedHashMap<>(Map.of("k", INT_V));

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }

        @Override
        public Object container() {
            return map;
        }

        @Override
        public void clearContainer() {
            map.clear();
        }
    }

    public static class SizedStringKeyMapLE extends SizedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        @LittleEndian
        private Map<String, Integer> map = new LinkedHashMap<>(Map.of("k", INT_V));

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }

        @Override
        public Object container() {
            return map;
        }

        @Override
        public void clearContainer() {
            map.clear();
        }
    }

    public static class EofShortArrayBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private short[] values = {SHORT_V};

        public short[] getValues() {
            return values;
        }

        public void setValues(short[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return box(values);
        }
    }

    public static class EofShortArrayLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private short[] values = {SHORT_V};

        public short[] getValues() {
            return values;
        }

        public void setValues(short[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return box(values);
        }
    }

    public static class EofIntArrayBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private int[] values = {INT_V};

        public int[] getValues() {
            return values;
        }

        public void setValues(int[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return box(values);
        }
    }

    public static class EofIntArrayLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private int[] values = {INT_V};

        public int[] getValues() {
            return values;
        }

        public void setValues(int[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return box(values);
        }
    }

    public static class EofLongArrayBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private long[] values = {LONG_V};

        public long[] getValues() {
            return values;
        }

        public void setValues(long[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return box(values);
        }
    }

    public static class EofLongArrayLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private long[] values = {LONG_V};

        public long[] getValues() {
            return values;
        }

        public void setValues(long[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return box(values);
        }
    }

    public static class EofShortBoxedArrayBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private Short[] values = {SHORT_V};

        public Short[] getValues() {
            return values;
        }

        public void setValues(Short[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return List.of(values);
        }
    }

    public static class EofShortBoxedArrayLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private Short[] values = {SHORT_V};

        public Short[] getValues() {
            return values;
        }

        public void setValues(Short[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return List.of(values);
        }
    }

    public static class EofIntBoxedArrayBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private Integer[] values = {INT_V};

        public Integer[] getValues() {
            return values;
        }

        public void setValues(Integer[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return List.of(values);
        }
    }

    public static class EofIntBoxedArrayLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private Integer[] values = {INT_V};

        public Integer[] getValues() {
            return values;
        }

        public void setValues(Integer[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return List.of(values);
        }
    }

    public static class EofLongBoxedArrayBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private Long[] values = {LONG_V};

        public Long[] getValues() {
            return values;
        }

        public void setValues(Long[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return List.of(values);
        }
    }

    public static class EofLongBoxedArrayLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private Long[] values = {LONG_V};

        public Long[] getValues() {
            return values;
        }

        public void setValues(Long[] values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return List.of(values);
        }
    }

    public static class EofShortListBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Short> values = new ArrayList<>(List.of(SHORT_V));

        public List<Short> getValues() {
            return values;
        }

        public void setValues(List<Short> values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return values;
        }

        @Override
        public void clearContainer() {
            values.clear();
        }
    }

    public static class EofShortListLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private List<Short> values = new ArrayList<>(List.of(SHORT_V));

        public List<Short> getValues() {
            return values;
        }

        public void setValues(List<Short> values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return values;
        }

        @Override
        public void clearContainer() {
            values.clear();
        }
    }

    public static class EofIntListBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Integer> values = new ArrayList<>(List.of(INT_V));

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return values;
        }

        @Override
        public void clearContainer() {
            values.clear();
        }
    }

    public static class EofIntListLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private List<Integer> values = new ArrayList<>(List.of(INT_V));

        public List<Integer> getValues() {
            return values;
        }

        public void setValues(List<Integer> values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return values;
        }

        @Override
        public void clearContainer() {
            values.clear();
        }
    }

    public static class EofLongListBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Long> values = new ArrayList<>(List.of(LONG_V));

        public List<Long> getValues() {
            return values;
        }

        public void setValues(List<Long> values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return values;
        }

        @Override
        public void clearContainer() {
            values.clear();
        }
    }

    public static class EofLongListLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private List<Long> values = new ArrayList<>(List.of(LONG_V));

        public List<Long> getValues() {
            return values;
        }

        public void setValues(List<Long> values) {
            this.values = values;
        }

        @Override
        public Object container() {
            return values;
        }

        @Override
        public void clearContainer() {
            values.clear();
        }
    }

    public static class EofIntMapBE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private Map<Integer, Integer> map = new LinkedHashMap<>(Map.of(MAP_KEY_V, MAP_VALUE_V));

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }

        @Override
        public Object container() {
            return map;
        }

        @Override
        public void clearContainer() {
            map.clear();
        }
    }

    public static class EofIntMapLE extends UntilEofStruct {
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private Map<Integer, Integer> map = new LinkedHashMap<>(Map.of(MAP_KEY_V, MAP_VALUE_V));

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }

        @Override
        public Object container() {
            return map;
        }

        @Override
        public void clearContainer() {
            map.clear();
        }
    }
}
