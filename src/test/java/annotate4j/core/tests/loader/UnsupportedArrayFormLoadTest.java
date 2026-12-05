package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

/**
 * Regression tests for issue 20 on the runtime side: a direct load (without validation)
 * of an array form that has no stream representation must fail with a managed
 * {@code FieldReadException} naming the class, the field and the unsupported array type —
 * never with an unchecked {@code ClassCastException}. Before issue 20 a sized
 * {@code boolean[]}/{@code char[]}/{@code float[]}/{@code double[]} field fell through to
 * the generic object-array branch of {@code GenericLoader.readArray}, where the
 * {@code (Object[]) Array.newInstance(elementType, ...)} cast of a primitive array threw
 * an unchecked {@code ClassCastException}; an array container entry ({@code int[][]},
 * {@code List<int[]>}, {@code Map<String, int[]>}) was routed to
 * {@code readClassInstance}, which can not instantiate array classes. The supported forms
 * — {@code byte}/{@code short}/{@code int}/{@code long} arrays — keep loading in both the
 * sized and the until-EOF mode.
 *
 * @author Eugene Savin
 */
public class UnsupportedArrayFormLoadTest {

    private static final byte[] DATA = new byte[64];

    @Test
    public void testBooleanArraySizedFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new BooleanArrayStruct(), "flags", "boolean");
    }

    @Test
    public void testCharArraySizedFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new CharArrayStruct(), "chars", "char");
    }

    @Test
    public void testFloatArraySizedFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new FloatArrayStruct(), "floats", "float");
    }

    @Test
    public void testDoubleArraySizedFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new DoubleArrayStruct(), "doubles", "double");
    }

    @Test
    public void testBooleanArrayUntilEofFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new BooleanArrayUntilEofStruct(), "flags", "boolean");
    }

    @Test
    public void testIntMatrixSizedFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new IntMatrixStruct(), "matrix", "int[]");
    }

    @Test
    public void testIntMatrixUntilEofFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new IntMatrixUntilEofStruct(), "matrix", "int[]");
    }

    @Test
    public void testListOfIntArraysFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new ListOfIntArraysStruct(), "rows", "int[]");
    }

    @Test
    public void testMapWithIntArrayValueFailsWithFieldReadException() throws Exception {
        expectFieldReadException(new MapWithIntArrayValueStruct(), "map", "int[]");
    }

    @Test
    public void testSupportedPrimitiveArraysSizedLoad() throws Exception {
        byte[] data = {
                1, 2,                                           // bytes
                0, 1, 0, 2,                                     // shorts
                0, 0, 0, 1, 0, 0, 0, 2,                         // ints
                0, 0, 0, 0, 0, 0, 0, 1};                        // longs
        SupportedPrimitiveArraysStruct loaded = (SupportedPrimitiveArraysStruct)
                new InputStreamLoader(new ByteArrayInputStream(data), new SupportedPrimitiveArraysStruct()).load();
        Assert.assertEquals(loaded.getBytes(), new byte[]{1, 2},
                "byte[] fields must keep loading in the sized mode");
        Assert.assertEquals(loaded.getShorts(), new short[]{1, 2},
                "short[] fields must keep loading in the sized mode");
        Assert.assertEquals(loaded.getInts(), new int[]{1, 2},
                "int[] fields must keep loading in the sized mode");
        Assert.assertEquals(loaded.getLongs(), new long[]{1},
                "long[] fields must keep loading in the sized mode");
    }

    @Test
    public void testSupportedPrimitiveArrayUntilEofLoads() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3};
        IntArrayUntilEofStruct loaded = (IntArrayUntilEofStruct)
                new InputStreamLoader(new ByteArrayInputStream(data), new IntArrayUntilEofStruct()).load();
        Assert.assertEquals(loaded.getValues(), new int[]{1, 2, 3},
                "int[] fields must keep loading in the until-EOF mode");
    }

    private static void expectFieldReadException(Object instance, String fieldName, String typeNamePart)
            throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(DATA), instance).load();
            Assert.fail("Expected FieldReadException for " + instance.getClass().getName());
        } catch (FieldReadException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains(instance.getClass().getName()),
                    "the message must name the class, got: " + message);
            Assert.assertTrue(message.contains(fieldName),
                    "the message must name the field, got: " + message);
            Assert.assertTrue(message.contains(typeNamePart),
                    "the message must name the unsupported array type (expected '"
                            + typeNamePart + "'), got: " + message);
        }
    }

    public static class BooleanArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private boolean[] flags;

        public boolean[] getFlags() {
            return flags;
        }

        public void setFlags(boolean[] flags) {
            this.flags = flags;
        }
    }

    public static class CharArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private char[] chars;

        public char[] getChars() {
            return chars;
        }

        public void setChars(char[] chars) {
            this.chars = chars;
        }
    }

    public static class FloatArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private float[] floats;

        public float[] getFloats() {
            return floats;
        }

        public void setFloats(float[] floats) {
            this.floats = floats;
        }
    }

    public static class DoubleArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private double[] doubles;

        public double[] getDoubles() {
            return doubles;
        }

        public void setDoubles(double[] doubles) {
            this.doubles = doubles;
        }
    }

    public static class BooleanArrayUntilEofStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private boolean[] flags;

        public boolean[] getFlags() {
            return flags;
        }

        public void setFlags(boolean[] flags) {
            this.flags = flags;
        }
    }

    public static class IntMatrixStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private int[][] matrix;

        public int[][] getMatrix() {
            return matrix;
        }

        public void setMatrix(int[][] matrix) {
            this.matrix = matrix;
        }
    }

    public static class IntMatrixUntilEofStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private int[][] matrix;

        public int[][] getMatrix() {
            return matrix;
        }

        public void setMatrix(int[][] matrix) {
            this.matrix = matrix;
        }
    }

    public static class ListOfIntArraysStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<int[]> rows;

        public List<int[]> getRows() {
            return rows;
        }

        public void setRows(List<int[]> rows) {
            this.rows = rows;
        }
    }

    public static class MapWithIntArrayValueStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, int[]> map;

        public Map<String, int[]> getMap() {
            return map;
        }

        public void setMap(Map<String, int[]> map) {
            this.map = map;
        }
    }

    public static class SupportedPrimitiveArraysStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private byte[] bytes;

        @FieldOrder(index = 2)
        @ContainerSize(value = 2)
        private short[] shorts;

        @FieldOrder(index = 3)
        @ContainerSize(value = 2)
        private int[] ints;

        @FieldOrder(index = 4)
        @ContainerSize(value = 1)
        private long[] longs;

        public byte[] getBytes() {
            return bytes;
        }

        public void setBytes(byte[] bytes) {
            this.bytes = bytes;
        }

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
    }

    public static class IntArrayUntilEofStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private int[] values;

        public int[] getValues() {
            return values;
        }

        public void setValues(int[] values) {
            this.values = values;
        }
    }
}
