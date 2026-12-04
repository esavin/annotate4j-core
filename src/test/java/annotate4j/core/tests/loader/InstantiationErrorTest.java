package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;

/**
 * Issue 15: when the no-arg constructor of a nested structure throws, the loader
 * must abort with a typed {@code FieldReadException} naming the class, instead of
 * letting the raw constructor exception escape sneaky-thrown from the deprecated
 * {@code Class.newInstance()}.
 *
 * @author Eugene Savin
 */
public class InstantiationErrorTest {

    @Test
    public void testThrowingConstructorInNestedClassThrowsFieldReadException() throws Exception {
        // stream: a single int for the field of the nested structure; it is never
        // reached because the nested instance can not be created
        byte[] data = {0, 0, 0, 42};
        InputStreamLoader loader = new InputStreamLoader(new ByteArrayInputStream(data), new OuterStructure());
        try {
            loader.load();
            Assert.fail("Expected FieldReadException: the constructor of the nested structure throws, "
                    + "but the raw constructor exception escaped instead (issue 15)");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains(ThrowingConstructorStructure.class.getName()),
                    "the message must name the class that can not be instantiated, got: " + e.getMessage());
            Assert.assertTrue(e.getCause() instanceof InvocationTargetException,
                    "the InvocationTargetException wrapping the constructor failure must be the cause, got: "
                            + e.getCause());
        }
    }

    public static class OuterStructure {
        @FieldOrder(index = 1)
        private ThrowingConstructorStructure nested;

        public ThrowingConstructorStructure getNested() {
            return nested;
        }

        public void setNested(ThrowingConstructorStructure nested) {
            this.nested = nested;
        }
    }

    public static class ThrowingConstructorStructure {
        @FieldOrder(index = 1)
        private int field;

        public ThrowingConstructorStructure() {
            throw new IllegalStateException("constructor failure");
        }

        public int getField() {
            return field;
        }

        public void setField(int field) {
            this.field = field;
        }
    }
}
