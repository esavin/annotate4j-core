package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.Validator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.AmbiguousContainerSizeValueException;
import annotate4j.core.validation.exceptions.AmbiguousUntilEofException;
import annotate4j.core.validation.exceptions.InvalidContainerSizeCorrectorException;
import annotate4j.core.validation.exceptions.InvalidContainerSizeException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

/**
 * Tests for the completeness of the {@code @ContainerSize} declaration rules in the public
 * {@link ValidatorImpl} (issue 16).
 *
 * <p>The declaration modes are resolved by the fact a source is set:
 * {@code value() == -1} means "no fixed size", {@code value() >= 0} — including zero — is a
 * valid fixed size, and {@code value() < -1} is a configuration error. The fixed size, the
 * counter field name and until-EOF are mutually exclusive, and the corrector is only
 * allowed in the counter-based mode.
 *
 * <p>Pre-fix the validator treated a fixed size as set only when {@code value() > 0}, so
 * {@code @ContainerSize(0)} fell into the counter-field branch and was rejected with
 * {@code MissingContainerSizeFieldException} for the empty counter name, a zero or negative
 * value combined with {@code fieldName} was not recognized as ambiguity, values below -1
 * passed or produced the wrong error, and a misplaced corrector was silently accepted.
 *
 * @author Eugene Savin
 */
public class ContainerSizeDeclarationValidationTest {

    private static final Validator VALIDATOR = new ValidatorImpl();

    // ------------------------------------------------------------------
    // value() = 0 is a valid fixed size (an empty container)
    // ------------------------------------------------------------------

    @Test
    public void testZeroFixedSizeIsValidForList() throws Exception {
        VALIDATOR.validate(ZeroFixedListStruct.class);
    }

    @Test
    public void testZeroFixedSizeIsValidForMap() throws Exception {
        VALIDATOR.validate(ZeroFixedMapStruct.class);
    }

    @Test
    public void testZeroFixedSizeIsValidForArray() throws Exception {
        VALIDATOR.validate(ZeroFixedArrayStruct.class);
    }

    @Test
    public void testZeroFixedSizeIsValidForString() throws Exception {
        VALIDATOR.validate(ZeroFixedStringStruct.class);
    }

    // ------------------------------------------------------------------
    // fixed value combined with fieldName is ambiguous - for ANY value != -1
    // ------------------------------------------------------------------

    @Test
    public void testZeroValueWithCounterFieldIsAmbiguous() throws Exception {
        expectValidationFailure(ZeroValueWithCounterStruct.class, AmbiguousContainerSizeValueException.class);
    }

    @Test
    public void testNegativeValueWithCounterFieldIsAmbiguous() throws Exception {
        expectValidationFailure(NegativeValueWithCounterStruct.class, AmbiguousContainerSizeValueException.class);
    }

    @Test
    public void testPositiveValueWithCounterFieldIsAmbiguous() throws Exception {
        // pinned existing behavior: a positive value with fieldName was already ambiguous
        expectValidationFailure(PositiveValueWithCounterStruct.class, AmbiguousContainerSizeValueException.class);
    }

    // ------------------------------------------------------------------
    // value() < -1 is one typed configuration error, whatever the value
    // ------------------------------------------------------------------

    @Test
    public void testNegativeFixedSizeIsRejected() throws Exception {
        expectValidationFailure(NegativeFixedSizeStruct.class, InvalidContainerSizeException.class);
    }

    @Test
    public void testAllInvalidNegativeValuesGetTheSameTypedError() throws Exception {
        ValidationException small = expectValidationFailure(NegativeFixedSizeStruct.class,
                InvalidContainerSizeException.class);
        ValidationException large = expectValidationFailure(LargeNegativeFixedSizeStruct.class,
                InvalidContainerSizeException.class);
        Assert.assertEquals(large.getClass(), small.getClass(),
                "every value below -1 must be rejected with the same typed error");
    }

    // ------------------------------------------------------------------
    // corrector is only allowed in the counter-based mode
    // ------------------------------------------------------------------

    @Test
    public void testFixedValueWithCorrectorIsRejected() throws Exception {
        expectValidationFailure(FixedValueWithCorrectorStruct.class, InvalidContainerSizeCorrectorException.class);
    }

    @Test
    public void testUntilEofWithCorrectorIsRejected() throws Exception {
        expectValidationFailure(UntilEofWithCorrectorStruct.class, AmbiguousUntilEofException.class);
    }

    @Test
    public void testCounterBasedCorrectorIsStillValid() throws Exception {
        // pinned unchanged behavior: the corrector belongs to the counter-based mode
        VALIDATOR.validate(CounterWithCorrectorStruct.class);
    }

    private static ValidationException expectValidationFailure(Class<?> clazz,
                                                               Class<? extends ValidationException> expected) {
        try {
            VALIDATOR.validate(clazz);
            Assert.fail("the structure " + clazz.getSimpleName() + " must be rejected with "
                    + expected.getSimpleName());
        } catch (ValidationException e) {
            if (!expected.isInstance(e)) {
                Assert.fail("expected " + expected.getSimpleName() + " for " + clazz.getSimpleName()
                        + " but got " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            return e;
        }
        throw new IllegalStateException("unreachable");
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class ZeroFixedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class ZeroFixedMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private Map<Integer, Integer> map;

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }
    }

    public static class ZeroFixedArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class ZeroFixedStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class ZeroValueWithCounterStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(value = 0, fieldName = "count")
        private List<Integer> data;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class NegativeValueWithCounterStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(value = -3, fieldName = "count")
        private List<Integer> data;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class PositiveValueWithCounterStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1, fieldName = "count")
        private List<Integer> data;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class NegativeFixedSizeStruct {
        @FieldOrder(index = 1)
        @ContainerSize(-2)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class LargeNegativeFixedSizeStruct {
        @FieldOrder(index = 1)
        @ContainerSize(-1000)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class FixedValueWithCorrectorStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 3, corrector = 1)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class UntilEofWithCorrectorStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true, corrector = 1)
        private List<Integer> data;

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class CounterWithCorrectorStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -1)
        private List<Integer> data;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }
}
