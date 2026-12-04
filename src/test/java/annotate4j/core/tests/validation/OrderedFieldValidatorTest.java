package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.OrderedFieldValidator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.annotations.Test;

import java.util.Collection;
import java.util.List;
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
    public void testNonAnnotatedCollectionFieldIsRejected() throws ValidationException {
        // Collection is not a supported container (only List is), so the field
        // is rejected explicitly.
        expectUnsupportedType(CollectionFieldStructure.class);
    }

    @Test
    public void testNonAnnotatedSetFieldIsRejected() throws ValidationException {
        expectUnsupportedType(SetFieldStructure.class);
    }

    @Test
    public void testNestedListFieldIsRejected() throws ValidationException {
        // List<List<String>> is not loadable; OrderedFieldValidator must reject
        // the nesting with UnsupportedTypeException instead of relying on generic
        // type string parsing. (ValidatorImpl is not used here: the unrelated
        // blind ParameterizedType cast in DuplicateFieldOrderIndexValidator fails
        // on such fields before OrderedFieldValidator runs.)
        try {
            new OrderedFieldValidator().validate(NestedListStructure.class);
            fail("Expected UnsupportedTypeException for " + NestedListStructure.class.getName());
        } catch (UnsupportedTypeException expected) {
            // expected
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
}
