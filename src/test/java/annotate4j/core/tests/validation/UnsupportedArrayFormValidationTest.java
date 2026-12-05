package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

/**
 * Regression tests for issue 20 on the validation side: an array type can never be a
 * container entry, so the validator must reject an array whose component is itself an
 * array ({@code int[][]}, {@code Item[][]}) and a {@code List}/{@code Map} whose element,
 * key or value type is an array ({@code List<int[]>}, {@code Map<String, int[]>}) with an
 * {@code UnsupportedTypeException} naming the declaring class, the field and the
 * unsupported array type — before issue 20 these forms passed validation because the
 * primitive array classes sit in the supported-type set, and the load then failed inside
 * {@code readClassInstance}, which can not instantiate array classes. The dumper already
 * rejects the same shapes ({@code OutputStreamBuilder.writeContainerElement}), so the
 * validation matrix must match it. Arrays of {@code boolean}/{@code char}/{@code float}/
 * {@code double} stay rejected, and the supported forms — {@code byte}/{@code short}/
 * {@code int}/{@code long} arrays and arrays of nested annotated classes — stay accepted.
 *
 * @author Eugene Savin
 */
public class UnsupportedArrayFormValidationTest {

    @Test
    public void testArrayOfPrimitiveArraysIsRejected() throws Exception {
        expectUnsupported(IntMatrixStruct.class, "matrix", "int[]");
    }

    @Test
    public void testArrayOfNestedClassArraysIsRejected() throws Exception {
        expectUnsupported(ItemMatrixStruct.class, "matrix", "[]");
    }

    @Test
    public void testListOfPrimitiveArraysIsRejected() throws Exception {
        expectUnsupported(ListOfIntArraysStruct.class, "rows", "int[]");
    }

    @Test
    public void testListOfNestedClassArraysIsRejected() throws Exception {
        expectUnsupported(ListOfItemArraysStruct.class, "rows", "[]");
    }

    @Test
    public void testMapWithArrayValueIsRejected() throws Exception {
        expectUnsupported(MapWithIntArrayValueStruct.class, "map", "int[]");
    }

    @Test
    public void testUnsupportedPrimitiveArraysAreRejected() throws Exception {
        expectUnsupported(BooleanArrayStruct.class, "flags", "boolean");
        expectUnsupported(CharArrayStruct.class, "chars", "char");
        expectUnsupported(FloatArrayStruct.class, "floats", "float");
        expectUnsupported(DoubleArrayStruct.class, "doubles", "double");
    }

    @Test
    public void testSupportedPrimitiveArraysAreAccepted() throws Exception {
        new ValidatorImpl().validate(SupportedPrimitiveArraysStruct.class);
    }

    @Test
    public void testNestedClassArrayIsAccepted() throws Exception {
        new ValidatorImpl().validate(NestedClassArrayStruct.class);
    }

    private static void expectUnsupported(Class<?> clazz, String fieldName, String typeNamePart) throws Exception {
        try {
            new ValidatorImpl().validate(clazz);
            Assert.fail("Expected UnsupportedTypeException for " + clazz.getName());
        } catch (UnsupportedTypeException e) {
            Assert.assertEquals(e.getClassName(), clazz.getName(),
                    "the exception must name the declaring class");
            Assert.assertEquals(e.getFieldName(), fieldName,
                    "the exception must name the field");
            String typeName = e.getTypeName() == null ? "" : e.getTypeName();
            Assert.assertTrue(typeName.contains(typeNamePart),
                    "the exception must name the unsupported array type (expected '"
                            + typeNamePart + "'), got: " + e.getTypeName());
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

    public static class ItemMatrixStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Item[][] matrix;

        public Item[][] getMatrix() {
            return matrix;
        }

        public void setMatrix(Item[][] matrix) {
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

    public static class ListOfItemArraysStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Item[]> rows;

        public List<Item[]> getRows() {
            return rows;
        }

        public void setRows(List<Item[]> rows) {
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

    public static class BooleanArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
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
        @ContainerSize(value = 1)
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
        @ContainerSize(value = 1)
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
        @ContainerSize(value = 1)
        private double[] doubles;

        public double[] getDoubles() {
            return doubles;
        }

        public void setDoubles(double[] doubles) {
            this.doubles = doubles;
        }
    }

    public static class SupportedPrimitiveArraysStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private byte[] bytes;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1)
        private short[] shorts;

        @FieldOrder(index = 3)
        @ContainerSize(value = 1)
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

    public static class NestedClassArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Item[] items;

        public Item[] getItems() {
            return items;
        }

        public void setItems(Item[] items) {
            this.items = items;
        }
    }

    public static class Item {
        @FieldOrder(index = 1)
        private int v;

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }
    }
}
