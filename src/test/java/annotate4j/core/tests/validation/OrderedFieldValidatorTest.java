package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.OrderedFieldValidator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.annotations.Test;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.testng.Assert.fail;

/**
 * Regression tests for issue 06: the inverted {@code isAssignableFrom} check in
 * {@code OrderedFieldValidator} treated every supertype of {@code List}
 * ({@code Object}, {@code Collection}, ...) as a list, so a structure with a
 * non-annotated {@code Object} field failed validation with
 * {@code UnsupportedTypeException}.
 *
 * @author Eugene Savin
 */
public class OrderedFieldValidatorTest {

    @Test
    public void testNonAnnotatedObjectFieldIsAccepted() throws ValidationException {
        // A field without @FieldOrder does not take part in the binary layout;
        // its plain Object type must not fail the validation.
        new ValidatorImpl().validate(ObjectFieldStructure.class);
    }

    @Test
    public void testNonAnnotatedListOfMemberClassFieldIsAccepted() throws ValidationException {
        // The list element type is resolved through ParameterizedType, not by
        // parsing the generic type string, so member classes are resolved too.
        new ValidatorImpl().validate(ListOfMemberClassStructure.class);
    }

    @Test
    public void testNonAnnotatedCollectionFieldIsAccepted() throws ValidationException {
        // A field without @FieldOrder does not take part in the binary layout, so its
        // declared type is free: Collection is not a supported container for an ORDERED
        // field, but this one is never read or written. (Until the review of the walker
        // this test asserted the opposite - the field was rejected explicitly - which
        // contradicted the Object field above and the loader, who ignores both alike.)
        new ValidatorImpl().validate(CollectionFieldStructure.class);
    }

    @Test
    public void testNonAnnotatedSetFieldIsAccepted() throws ValidationException {
        new ValidatorImpl().validate(SetFieldStructure.class);
    }

    @Test
    public void testNestedListFieldIsRejected() throws ValidationException {
        // List<List<String>> is not loadable; the ordered field must be rejected with
        // UnsupportedTypeException instead of relying on generic type string parsing
        try {
            new ValidatorImpl().validate(NestedListOrderedStructure.class);
            fail("Expected UnsupportedTypeException for " + NestedListOrderedStructure.class.getName());
        } catch (UnsupportedTypeException expected) {
            // expected
        }
        try {
            new OrderedFieldValidator().validate(NestedListOrderedStructure.class);
            fail("Expected UnsupportedTypeException from OrderedFieldValidator for "
                    + NestedListOrderedStructure.class.getName());
        } catch (UnsupportedTypeException expected) {
            // expected
        }
    }

    @Test
    public void testNonAnnotatedNestedListFieldIsAccepted() throws ValidationException {
        // ... and as a helper field the same type is legal
        new ValidatorImpl().validate(NestedListStructure.class);
        new OrderedFieldValidator().validate(NestedListStructure.class);
    }

    // --- the visitor of OrderedFieldValidator alone: the same checks on ORDERED fields ---

    @Test
    public void testOrderedCollectionFieldIsRejected() throws ValidationException {
        expectUnsupportedTypeFromVisitor(VisitorCollectionStructure.class);
    }

    @Test
    public void testOrderedSetFieldIsRejected() throws ValidationException {
        expectUnsupportedTypeFromVisitor(VisitorSetStructure.class);
    }

    @Test
    public void testOrderedConcreteMapFieldIsRejected() throws ValidationException {
        expectUnsupportedTypeFromVisitor(VisitorHashMapStructure.class);
    }

    @Test
    public void testOrderedExactListAndMapFieldsAreAccepted() throws ValidationException {
        new OrderedFieldValidator().validate(VisitorExactContainersStructure.class);
    }

    private static void expectUnsupportedTypeFromVisitor(Class clazz) throws ValidationException {
        try {
            new OrderedFieldValidator().validate(clazz);
            fail("Expected UnsupportedTypeException for " + clazz.getName());
        } catch (UnsupportedTypeException expected) {
            // expected
        }
    }

    public static class VisitorCollectionStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Collection<String> items;

        public Collection<String> getItems() {
            return items;
        }

        public void setItems(Collection<String> items) {
            this.items = items;
        }
    }

    public static class VisitorSetStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Set<String> items;

        public Set<String> getItems() {
            return items;
        }

        public void setItems(Set<String> items) {
            this.items = items;
        }
    }

    public static class VisitorHashMapStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private HashMap<String, String> table;

        public HashMap<String, String> getTable() {
            return table;
        }

        public void setTable(HashMap<String, String> table) {
            this.table = table;
        }
    }

    public static class VisitorExactContainersStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<String> items;
        @FieldOrder(index = 2)
        @ContainerSize(value = 1)
        private Map<String, String> table;
        @FieldOrder(index = 3)
        private int x;

        public List<String> getItems() {
            return items;
        }

        public void setItems(List<String> items) {
            this.items = items;
        }

        public Map<String, String> getTable() {
            return table;
        }

        public void setTable(Map<String, String> table) {
            this.table = table;
        }

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    private static void expectUnsupportedType(Class clazz) throws ValidationException {
        try {
            new ValidatorImpl().validate(clazz);
            fail("Expected UnsupportedTypeException for " + clazz.getName());
        } catch (UnsupportedTypeException expected) {
            // expected
        }
    }

    public static class ObjectFieldStructure {
        @FieldOrder(index = 1)
        private int x;

        private Object helper;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public Object getHelper() {
            return helper;
        }

        public void setHelper(Object helper) {
            this.helper = helper;
        }
    }

    public static class ListOfMemberClassStructure {
        @FieldOrder(index = 1)
        private int x;

        private List<MemberClass> elements;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public List<MemberClass> getElements() {
            return elements;
        }

        public void setElements(List<MemberClass> elements) {
            this.elements = elements;
        }
    }

    public static class MemberClass {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    public static class CollectionFieldStructure {
        @FieldOrder(index = 1)
        private int x;

        private Collection<String> items;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public Collection<String> getItems() {
            return items;
        }

        public void setItems(Collection<String> items) {
            this.items = items;
        }
    }

    public static class SetFieldStructure {
        @FieldOrder(index = 1)
        private int x;

        private Set<String> items;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public Set<String> getItems() {
            return items;
        }

        public void setItems(Set<String> items) {
            this.items = items;
        }
    }

    public static class NestedListStructure {
        @FieldOrder(index = 1)
        private int x;

        private List<List<String>> nested;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public List<List<String>> getNested() {
            return nested;
        }

        public void setNested(List<List<String>> nested) {
            this.nested = nested;
        }
    }

    public static class NestedListOrderedStructure {
        @FieldOrder(index = 1)
        private int x;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1)
        private List<List<String>> nested;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public List<List<String>> getNested() {
            return nested;
        }

        public void setNested(List<List<String>> nested) {
            this.nested = nested;
        }
    }
}
