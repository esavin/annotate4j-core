package annotate4j.core.tests.utils;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.utils.CastHelper;
import annotate4j.core.bin.utils.CastHelperImpl;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * Issue 12: {@code CastHelperImpl.cast} printed field-copy failures to stderr
 * (three {@code printStackTrace()} calls marked with "TODO: add specific
 * exception") and silently left the field uncopied, so the inheritor lost
 * already read data. A copy failure must raise the typed
 * {@code CastException} (a {@code FieldReadException}).
 *
 * @author Eugene Savin
 */
public class CastHelperTest {

    @Test
    public void testInheritorWithoutSetterRaisesTypedException() throws Exception {
        CastHelper castHelper = new CastHelperImpl();
        try {
            castHelper.cast(new ParentWithoutSetter(7), new InheritorWithoutSetter());
            Assert.fail("Expected a typed exception: the inheritor has no setter for the copied field, "
                    + "but the failure was printed to stderr and the field was left uncopied (issue 12)");
        } catch (FieldReadException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), "CastException",
                    "a field copy failure must raise the typed CastException, got: " + e.getClass().getName());
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains("value"),
                    "the message must name the field that could not be copied, got: " + e.getMessage());
        }
    }

    @Test
    public void testThrowingGetterRaisesTypedException() throws Exception {
        CastHelper castHelper = new CastHelperImpl();
        try {
            castHelper.cast(new ParentWithThrowingGetter(), new InheritorWithThrowingGetter());
            Assert.fail("Expected a typed exception: the parent getter throws on invocation, "
                    + "but the failure was printed to stderr and the field was left uncopied (issue 12)");
        } catch (FieldReadException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), "CastException",
                    "a field copy failure must raise the typed CastException, got: " + e.getClass().getName());
        }
    }

    public static class ParentWithoutSetter {
        @FieldOrder(index = 1)
        private int value;

        public ParentWithoutSetter(int value) {
            this.value = value;
        }

        public int getValue() {
            return value;
        }
        // no setter: the inheritor has no way to receive the copied value
    }

    public static class InheritorWithoutSetter extends ParentWithoutSetter {
        public InheritorWithoutSetter() {
            super(0);
        }
    }

    public static class ParentWithThrowingGetter {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            throw new IllegalStateException("getter failed");
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class InheritorWithThrowingGetter extends ParentWithThrowingGetter {
    }
}
