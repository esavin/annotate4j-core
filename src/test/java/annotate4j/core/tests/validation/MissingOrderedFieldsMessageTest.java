package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.MissingOrderedFieldsException;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * {@code MissingOrderedFieldsException} used to carry no message: {@code getMessage()}
 * returned {@code null}, so the one thing a log line could print was empty.
 *
 * @author Eugene Savin
 */
public class MissingOrderedFieldsMessageTest {

    @Test
    public void testMessageNamesTheClass() throws Exception {
        try {
            new ValidatorImpl().validate(NoFields.class);
            Assert.fail("a class without ordered fields must not pass");
        } catch (MissingOrderedFieldsException e) {
            Assert.assertNotNull(e.getMessage(), "the exception must have a message");
            Assert.assertTrue(e.getMessage().contains(NoFields.class.getName()), e.getMessage());
            Assert.assertTrue(e.getMessage().contains("@FieldOrder"), e.getMessage());
            Assert.assertNull(e.getSavedException(), "no superclass is involved");
        }
    }

    @Test
    public void testMessageNamesTheSuperclassChainToo() throws Exception {
        try {
            new ValidatorImpl().validate(ChildWithoutFields.class);
            Assert.fail("a class without ordered fields must not pass");
        } catch (MissingOrderedFieldsException e) {
            Assert.assertEquals(e.getClazz(), ChildWithoutFields.class);
            Assert.assertNotNull(e.getSavedException(), "the superclass failure is kept");
            Assert.assertTrue(e.getMessage().contains(ChildWithoutFields.class.getName()), e.getMessage());
            Assert.assertTrue(e.getMessage().contains(ParentWithoutFields.class.getName()),
                    "the message must name where the superclass chain lost the ordered fields: " + e.getMessage());
        }
    }

    public static class NoFields {
        private String helper;

        public String getHelper() {
            return helper;
        }

        public void setHelper(String helper) {
            this.helper = helper;
        }
    }

    public static class ParentWithoutFields {
        private String label;

        public String getLabel() {
            return label;
        }
    }

    /** The whole chain has no ordered field: the failure of the parent is wrapped. */
    public static class ChildWithoutFields extends ParentWithoutFields {
        private String name;

        public String getName() {
            return name;
        }
    }

    /** The positive control: an ordered field inherited from the parent is enough. */
    public static class ParentWithFields {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class ChildWithInheritedFields extends ParentWithFields {
        // inherits the ordered field, so it is a valid structure
    }

    @Test
    public void testInheritedOrderedFieldsAreEnough() throws Exception {
        new ValidatorImpl().validate(ChildWithInheritedFields.class);
    }
}
