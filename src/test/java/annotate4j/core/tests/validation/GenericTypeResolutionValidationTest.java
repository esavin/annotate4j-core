package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.DuplicateFieldOrderIndexValidator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

/**
 * Regression tests for issue 18: raw, nested, wildcard and type-variable container
 * generics must never escape the validators as an unchecked {@code ClassCastException}
 * from a blind {@code ParameterizedType}/{@code Class} cast. Every unsupported generic
 * form is rejected with {@code UnsupportedTypeException} naming the declaring class, the
 * field and the actual unsupported {@code Type}.
 *
 * All rejection tests go through the composite entry point {@code ValidatorImpl}: the
 * earlier validators run first, so a blind cast in {@code SupportedTypeValidator} or
 * {@code DuplicateFieldOrderIndexValidator} would otherwise hide behind the already safe
 * {@code OrderedFieldValidator} (see {@code OrderedFieldValidatorTest}, which bypasses
 * the composite entry point for the nested List case).
 *
 * @author Eugene Savin
 */
public class GenericTypeResolutionValidationTest {

    @Test
    public void testRawListFieldIsRejected() throws ValidationException {
        expectUnsupportedContainerType(RawListStructure.class, "items", "java.util.List");
    }

    @Test
    public void testRawMapFieldIsRejected() throws ValidationException {
        expectUnsupportedContainerType(RawMapStructure.class, "map", "java.util.Map");
    }

    @Test
    public void testNestedListElementTypeIsRejected() throws ValidationException {
        expectUnsupportedContainerType(NestedListStructure.class, "items", "java.util.List<java.util.List<java.lang.String>>");
    }

    @Test
    public void testWildcardListElementTypeIsRejected() throws ValidationException {
        expectUnsupportedContainerType(WildcardListStructure.class, "items", "? extends java.lang.Number");
    }

    @Test
    public void testTypeVariableListElementTypeIsRejected() throws ValidationException {
        expectUnsupportedContainerType(TypeVariableListStructure.class, "items", "java.util.List<T>");
    }

    @Test
    public void testWildcardMapValueTypeIsRejected() throws ValidationException {
        expectUnsupportedContainerType(WildcardMapValueStructure.class, "map", "? extends java.lang.Number");
    }

    @Test
    public void testNestedMapValueTypeIsRejected() throws ValidationException {
        expectUnsupportedContainerType(NestedMapValueStructure.class, "map", "java.util.Map<java.lang.String, java.util.List<java.lang.String>>");
    }

    @Test
    public void testDuplicateFieldOrderIndexValidatorRejectsRawListWithoutClassCast() throws ValidationException {
        // ValidatorImpl never reaches DuplicateFieldOrderIndexValidator for a raw List
        // field — SupportedTypeValidator rejects it first — so the generic resolution of
        // DuplicateFieldOrderIndexValidator itself is exercised through its own entry
        // point: it must reject the field with UnsupportedTypeException, not fail with a
        // ClassCastException on its ParameterizedType cast (issue 18).
        try {
            new DuplicateFieldOrderIndexValidator().validate(RawListStructure.class);
            Assert.fail("Expected UnsupportedTypeException for " + RawListStructure.class.getName());
        } catch (UnsupportedTypeException e) {
            Assert.assertEquals(e.getClassName(), RawListStructure.class.getName(),
                    "the exception must name the declaring class");
            Assert.assertEquals(e.getFieldName(), "items",
                    "the exception must name the field");
            Assert.assertNotNull(e.getTypeName(),
                    "the exception must name the actual unsupported type");
        }
    }

    @Test
    public void testSupportedListAndMapGenericsAreStillAccepted() throws ValidationException {
        // the guard against over-rejection: plain class type arguments stay supported
        new ValidatorImpl().validate(SupportedContainersStructure.class);
    }

    private static void expectUnsupportedContainerType(Class<?> clazz, String fieldName, String typeNamePart)
            throws ValidationException {
        try {
            new ValidatorImpl().validate(clazz);
            Assert.fail("Expected UnsupportedTypeException for " + clazz.getName());
        } catch (UnsupportedTypeException e) {
            Assert.assertEquals(e.getClassName(), clazz.getName(),
                    "the exception must name the declaring class");
            Assert.assertEquals(e.getFieldName(), fieldName,
                    "the exception must name the field");
            Assert.assertTrue(e.getTypeName() != null && e.getTypeName().contains(typeNamePart),
                    "the exception must name the actual unsupported type (expected '"
                            + typeNamePart + "'), got: " + e.getTypeName());
        }
    }

    public static class RawListStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List items;

        public List getItems() {
            return items;
        }

        public void setItems(List items) {
            this.items = items;
        }
    }

    public static class RawMapStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map map;

        public Map getMap() {
            return map;
        }

        public void setMap(Map map) {
            this.map = map;
        }
    }

    public static class NestedListStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<List<String>> items;

        public List<List<String>> getItems() {
            return items;
        }

        public void setItems(List<List<String>> items) {
            this.items = items;
        }
    }

    public static class WildcardListStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<? extends Number> items;

        public List<? extends Number> getItems() {
            return items;
        }

        public void setItems(List<? extends Number> items) {
            this.items = items;
        }
    }

    public static class TypeVariableListStructure<T> {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<T> items;

        public List<T> getItems() {
            return items;
        }

        public void setItems(List<T> items) {
            this.items = items;
        }
    }

    public static class WildcardMapValueStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, ? extends Number> map;

        public Map<String, ? extends Number> getMap() {
            return map;
        }

        public void setMap(Map<String, ? extends Number> map) {
            this.map = map;
        }
    }

    public static class NestedMapValueStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, List<String>> map;

        public Map<String, List<String>> getMap() {
            return map;
        }

        public void setMap(Map<String, List<String>> map) {
            this.map = map;
        }
    }

    public static class SupportedContainersStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<String> items;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1)
        private Map<String, Integer> map;

        public List<String> getItems() {
            return items;
        }

        public void setItems(List<String> items) {
            this.items = items;
        }

        public Map<String, Integer> getMap() {
            return map;
        }

        public void setMap(Map<String, Integer> map) {
            this.map = map;
        }
    }
}
