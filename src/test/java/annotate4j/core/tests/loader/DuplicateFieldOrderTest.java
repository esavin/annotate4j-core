package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/**
 * Tests for FieldsBuilder.buildFields: two fields of a structure sharing the same
 * {@code @FieldOrder(index = ...)} must fail loudly. Previously the second field
 * silently overwrote the first one in the ordered field map, so the overwritten field
 * was never read, the stream position shifted, and the remaining fields got foreign
 * data. See issue 07 (duplicate @FieldOrder silently drops a field and desynchronizes
 * the stream).
 *
 * @author Eugene Savin
 */
public class DuplicateFieldOrderTest {

    @Test
    public void testDuplicateFieldOrderIndexFailsLoudly() throws Exception {
        // stream: int 7, int 9 -- with the old silent drop field a stayed 0 and b read 7
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(new byte[]{0, 0, 0, 7});
        buf.write(new byte[]{0, 0, 0, 9});
        try {
            new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), new DuplicateStruct()).load();
            Assert.fail("a structure with two fields sharing @FieldOrder(index = 1) must not load silently");
        } catch (IllegalStateException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the exception must explain the configuration error");
            Assert.assertTrue(message.contains("a"),
                    "the message must name the first field, was: " + message);
            Assert.assertTrue(message.contains("b"),
                    "the message must name the second field, was: " + message);
            Assert.assertTrue(message.contains(DuplicateStruct.class.getName()),
                    "the message must name the declaring class, was: " + message);
        }
    }

    @Test
    public void testDuplicateFieldOrderIndexInHierarchyFailsLoudly() throws Exception {
        // the collision may also happen between a parent field and a child field
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[]{0, 0, 0, 1, 0, 0, 0, 2}),
                    new ChildDuplicateStruct()).load();
            Assert.fail("a parent/child @FieldOrder collision must not load silently");
        } catch (IllegalStateException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the exception must explain the configuration error");
            Assert.assertTrue(message.contains("ChildDuplicateStruct"),
                    "the message must name the colliding field, was: " + message);
        }
    }

    public static class DuplicateStruct {
        @FieldOrder(index = 1)
        private int a;
        @FieldOrder(index = 1)
        private int b;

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

    public static class ParentStruct {
        @FieldOrder(index = 1)
        private int parentValue;

        public int getParentValue() {
            return parentValue;
        }

        public void setParentValue(int parentValue) {
            this.parentValue = parentValue;
        }
    }

    public static class ChildDuplicateStruct extends ParentStruct {
        @FieldOrder(index = 1)
        private int childValue;

        public int getChildValue() {
            return childValue;
        }

        public void setChildValue(int childValue) {
            this.childValue = childValue;
        }
    }
}
