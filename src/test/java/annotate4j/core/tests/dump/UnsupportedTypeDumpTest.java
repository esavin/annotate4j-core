package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Regression tests for issue 07: an unsupported scalar or object must never be dumped
 * "successfully" as zero bytes. Before the fix, a {@code float}/{@code Float},
 * {@code boolean}, {@code char}, {@code double}, an enum or an arbitrary object without
 * {@code @FieldOrder} fields fell through every writer of {@code writeField} into
 * {@code writeClassInstance}, whose cloned builder found no ordered fields and completed
 * without writing a single byte — a silent value loss that desynchronized every field
 * after it. The public {@code DumpBuilder} does not run the validator, so the dumper
 * itself must reject such values loudly with a {@link FieldWriteException} naming the
 * field and the type. The same rule applies to a bare root object passed to
 * {@code dump(Object)} directly. Supported nested structures and bare
 * {@code Byte}/{@code Short}/{@code Integer}/{@code Long} values must keep working
 * unchanged.
 *
 * @author Eugene Savin
 */
public class UnsupportedTypeDumpTest {

    @Test
    public void testPrimitiveFloatFieldRejected() throws Exception {
        // the issue-07 reproduction: a float field used to dump successfully as 0 bytes
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FloatFieldStruct());
            Assert.fail("a float field has no stream representation and must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "value", "float");
        }
        Assert.assertEquals(bos.size(), 0,
                "an unsupported field must be rejected before its first byte is written");
    }

    @Test
    public void testBoxedFloatFieldRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new BoxedFloatFieldStruct());
            Assert.fail("a Float field has no stream representation and must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "value", "java.lang.Float");
        }
        Assert.assertEquals(bos.size(), 0,
                "an unsupported field must be rejected before its first byte is written");
    }

    @Test
    public void testDoubleFieldRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new DoubleFieldStruct());
            Assert.fail("a double field has no stream representation and must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "value", "double");
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testBooleanFieldRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new BooleanFieldStruct());
            Assert.fail("a boolean field has no stream representation and must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "value", "boolean");
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testCharFieldRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new CharFieldStruct());
            Assert.fail("a char field has no stream representation and must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "value", "char");
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testEnumFieldRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new EnumFieldStruct());
            Assert.fail("an enum field has no stream representation and must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "color", Color.class.getName());
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testArbitraryObjectFieldRejected() throws Exception {
        // a field declared as Object holding an arbitrary JDK object: the runtime class has
        // no @FieldOrder fields, so the nested dump used to write zero bytes silently
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ArbitraryObjectStruct());
            Assert.fail("an arbitrary object field has no stream representation and must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "payload", StringBuilder.class.getName());
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testNestedStructureWithoutOrderedFieldsRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new NestedNoFieldsStruct());
            Assert.fail("a nested structure without @FieldOrder fields must be rejected");
        } catch (FieldWriteException e) {
            assertNamesFieldAndType(e, "nested", NoOrderedFields.class.getName());
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testUnsupportedContainerElementRejected() throws Exception {
        // a container element goes through the same nested dump: an element without
        // @FieldOrder fields must fail the dump instead of writing zero bytes
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ListOfObjectsStruct());
            Assert.fail("a container element without @FieldOrder fields must be rejected");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message);
            Assert.assertTrue(message.contains(StringBuilder.class.getName()),
                    "the error must name the element type " + StringBuilder.class.getName()
                            + ", got: " + message);
        }
    }

    @Test
    public void testUnsupportedRootObjectRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new NoOrderedFields());
            Assert.fail("a root object without @FieldOrder fields must be rejected");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message);
            Assert.assertTrue(message.contains(NoOrderedFields.class.getName()),
                    "the error must name the type " + NoOrderedFields.class.getName()
                            + ", got: " + message);
        }
        Assert.assertEquals(bos.size(), 0,
                "an unsupported root object must be rejected before its first byte is written");
    }

    @Test
    public void testBareRootFloatRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(Float.valueOf(1.5f));
            Assert.fail("a bare Float is not a supported root number and must be rejected");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message);
            Assert.assertTrue(message.contains(Float.class.getName()),
                    "the error must name the type " + Float.class.getName() + ", got: " + message);
        }
        Assert.assertEquals(bos.size(), 0);
    }

    @Test
    public void testBareSupportedNumbersStillWork() throws Exception {
        Assert.assertEquals(dump(Byte.valueOf((byte) 5)), new byte[]{5});
        Assert.assertEquals(dump(Short.valueOf((short) 5)), new byte[]{0, 5});
        Assert.assertEquals(dump(Integer.valueOf(5)), new byte[]{0, 0, 0, 5});
        Assert.assertEquals(dump(Long.valueOf(5L)),
                new byte[]{0, 0, 0, 0, 0, 0, 0, 5});
    }

    @Test
    public void testSupportedNestedStructureStillWorks() throws Exception {
        OuterStruct outer = new OuterStruct();
        Assert.assertEquals(dump(outer), new byte[]{0, 0, 0, 7, 0, 0, 0, 9},
                "a nested structure with @FieldOrder fields must be written exactly as before");
    }

    @Test
    public void testNullNestedStructureRejected() throws Exception {
        // issue 12: null has no stream representation, so a null nested structure is
        // rejected with a FieldWriteException naming the field; the old behavior (silently
        // writing zero bytes) desynchronized every field after it on load
        OuterStruct outer = new OuterStruct();
        outer.setInner(null);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(outer);
            Assert.fail("a null nested structure must be rejected with a FieldWriteException (issue 12)");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains("inner"),
                    "the error must name the field inner, got: " + e.getMessage());
        }
        Assert.assertEquals(bos.size(), 0, "a rejected null nested structure must not write any bytes");
    }

    private static void assertNamesFieldAndType(FieldWriteException e, String fieldName, String typeName) {
        String message = e.getMessage();
        Assert.assertNotNull(message);
        Assert.assertTrue(message.contains(fieldName),
                "the error must name the field " + fieldName + ", got: " + message);
        Assert.assertTrue(message.contains(typeName),
                "the error must name the type " + typeName + ", got: " + message);
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    public enum Color {RED, GREEN}

    public static class NoOrderedFields {
        private int x = 1;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    public static class FloatFieldStruct {
        @FieldOrder(index = 1)
        private float value = 1.5f;

        public float getValue() {
            return value;
        }

        public void setValue(float value) {
            this.value = value;
        }
    }

    public static class BoxedFloatFieldStruct {
        @FieldOrder(index = 1)
        private Float value = 1.5f;

        public Float getValue() {
            return value;
        }

        public void setValue(Float value) {
            this.value = value;
        }
    }

    public static class DoubleFieldStruct {
        @FieldOrder(index = 1)
        private double value = 1.5d;

        public double getValue() {
            return value;
        }

        public void setValue(double value) {
            this.value = value;
        }
    }

    public static class BooleanFieldStruct {
        @FieldOrder(index = 1)
        private boolean value = true;

        public boolean getValue() {
            return value;
        }

        public void setValue(boolean value) {
            this.value = value;
        }
    }

    public static class CharFieldStruct {
        @FieldOrder(index = 1)
        private char value = 'A';

        public char getValue() {
            return value;
        }

        public void setValue(char value) {
            this.value = value;
        }
    }

    public static class EnumFieldStruct {
        @FieldOrder(index = 1)
        private Color color = Color.RED;

        public Color getColor() {
            return color;
        }

        public void setColor(Color color) {
            this.color = color;
        }
    }

    public static class ArbitraryObjectStruct {
        @FieldOrder(index = 1)
        private Object payload = new StringBuilder("abc");

        public Object getPayload() {
            return payload;
        }

        public void setPayload(Object payload) {
            this.payload = payload;
        }
    }

    public static class NestedNoFieldsStruct {
        @FieldOrder(index = 1)
        private NoOrderedFields nested = new NoOrderedFields();

        public NoOrderedFields getNested() {
            return nested;
        }

        public void setNested(NoOrderedFields nested) {
            this.nested = nested;
        }
    }

    public static class ListOfObjectsStruct {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<Object> items = List.of(new StringBuilder("x"));

        public List<Object> getItems() {
            return items;
        }

        public void setItems(List<Object> items) {
            this.items = items;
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

        @FieldOrder(index = 2)
        private int w = 9;

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }

        public int getW() {
            return w;
        }

        public void setW(int w) {
            this.w = w;
        }
    }
}
