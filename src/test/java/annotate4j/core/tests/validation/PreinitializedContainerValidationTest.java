package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.SetterNotFoundException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Issue 28: the validation contract of pre-initialized {@code List}/{@code Map} containers.
 * The loader fills the container returned by the getter in place (append semantics) and
 * never calls a setter for it, so a {@code List}/{@code Map} field does not require a
 * setter to be loadable — the setter is needed only when the getter returns {@code null}
 * at load time, which the loader reports with a managed {@code FieldReadException}.
 * The validator must accept such structures uniformly (for load and for dump), while a
 * scalar field without a setter stays rejected.
 *
 * @author Eugene Savin
 */
public class PreinitializedContainerValidationTest {

    @Test
    public void testListContainerWithoutSetterPassesValidation() throws ValidationException {
        new ValidatorImpl().validate(ListContainerWithoutSetter.class);
        new ValidatorImpl().validateForLoad(ListContainerWithoutSetter.class);
        new ValidatorImpl().validateForDump(ListContainerWithoutSetter.class);
    }

    @Test
    public void testMapContainerWithoutSetterPassesValidation() throws ValidationException {
        new ValidatorImpl().validate(MapContainerWithoutSetter.class);
        new ValidatorImpl().validateForLoad(MapContainerWithoutSetter.class);
        new ValidatorImpl().validateForDump(MapContainerWithoutSetter.class);
    }

    @Test
    public void testScalarFieldWithoutSetterIsStillRejected() throws ValidationException {
        try {
            new ValidatorImpl().validate(ScalarWithoutSetter.class);
            Assert.fail("expected SetterNotFoundException for a scalar field without a setter");
        } catch (SetterNotFoundException e) {
            Assert.assertEquals(e.getField().getName(), "id",
                    "the exception must name the field without a setter");
        }
    }

    public static class ListContainerWithoutSetter {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<String> items = new ArrayList<>();

        public List<String> getItems() {
            return items;
        }
        // no setter: the loader fills the pre-initialized container in place
    }

    public static class MapContainerWithoutSetter {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Map<String, Integer> entries = new HashMap<>();

        public Map<String, Integer> getEntries() {
            return entries;
        }
        // no setter: the loader fills the pre-initialized container in place
    }

    public static class ScalarWithoutSetter {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }
    }
}
