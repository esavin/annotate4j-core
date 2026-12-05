package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.DuplicateFieldOrderIndexValidator;
import annotate4j.core.validation.OrderedFieldValidator;
import annotate4j.core.validation.Validator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.DuplicateFieldOrderIndexException;
import annotate4j.core.validation.exceptions.GetterNotFoundException;
import annotate4j.core.validation.exceptions.SetterNotFoundException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

import static org.testng.Assert.fail;

/**
 * Regression tests for issue 19: the validators traversed the type graph inconsistently —
 * {@code SupportedTypeValidator} recursed into {@code Map} key/value and array component
 * types, but {@code DuplicateFieldOrderIndexValidator} never unwrapped {@code Map} and
 * {@code OrderedFieldValidator} unwrapped only {@code List}. As a result a nested
 * structure reachable only through a {@code Map} or an array was never checked for
 * missing accessors or duplicate {@code FieldOrder} indexes: the composite validator
 * passed and the loader failed later at read time.
 *
 * The tests pin the fixed contract: missing getters/setters and duplicate order indexes
 * are detected before reading for {@code List}, {@code Map} and arrays; different nested
 * classes keep independent {@code FieldOrder} scopes; cyclic container types terminate;
 * and a failed validation is repeatable (no state is retained between validations).
 *
 * @author Eugene Savin
 */
public class NestedContainerTraversalValidationTest {

    // --- missing accessors in nested types reached through Map / array / List ---

    @Test
    public void testMissingSetterInMapValueTypeIsRejected() throws ValidationException {
        expectSetterNotFound(new ValidatorImpl(), MapValueMissingSetterStructure.class,
                EntryWithoutSetter.class, "id");
    }

    @Test
    public void testMissingSetterInArrayComponentTypeIsRejected() throws ValidationException {
        expectSetterNotFound(new ValidatorImpl(), ArrayComponentMissingSetterStructure.class,
                EntryWithoutSetter.class, "id");
    }

    @Test
    public void testMissingSetterInListElementTypeIsRejected() throws ValidationException {
        // already detected before issue 19 (OrderedFieldValidator unwrapped List);
        // pinned here so the shared walker keeps the List traversal intact
        expectSetterNotFound(new ValidatorImpl(), ListElementMissingSetterStructure.class,
                EntryWithoutSetter.class, "id");
    }

    @Test
    public void testMissingGetterInMapValueTypeIsRejected() throws ValidationException {
        expectGetterNotFound(new ValidatorImpl(), MapValueMissingGetterStructure.class,
                EntryWithoutGetter.class, "id");
    }

    @Test
    public void testMissingGetterInArrayComponentTypeIsRejected() throws ValidationException {
        expectGetterNotFound(new ValidatorImpl(), ArrayComponentMissingGetterStructure.class,
                EntryWithoutGetter.class, "id");
    }

    // --- duplicate FieldOrder indexes in nested types reached through Map / array / List ---

    @Test
    public void testDuplicateOrderIndexInMapValueTypeIsRejected() throws ValidationException {
        expectDuplicateIndex(new ValidatorImpl(), MapValueDuplicateIndexStructure.class,
                EntryWithDuplicateIndex.class);
    }

    @Test
    public void testDuplicateOrderIndexInMapKeyTypeIsRejected() throws ValidationException {
        expectDuplicateIndex(new ValidatorImpl(), MapKeyDuplicateIndexStructure.class,
                EntryWithDuplicateIndex.class);
    }

    @Test
    public void testDuplicateOrderIndexInArrayComponentTypeIsRejected() throws ValidationException {
        expectDuplicateIndex(new ValidatorImpl(), ArrayComponentDuplicateIndexStructure.class,
                EntryWithDuplicateIndex.class);
    }

    @Test
    public void testDuplicateOrderIndexInListElementTypeIsRejected() throws ValidationException {
        expectDuplicateIndex(new ValidatorImpl(), ListElementDuplicateIndexStructure.class,
                EntryWithDuplicateIndex.class);
    }

    // --- FieldOrder index scopes of nested classes stay independent ---

    @Test
    public void testNestedClassesHaveIndependentFieldOrderScopes() throws ValidationException {
        // the root uses indexes 1 and 2, both nested classes reuse index 1 — the scopes of
        // different nested classes (and of the root) must not leak into each other
        new ValidatorImpl().validate(IndependentScopesStructure.class);
    }

    @Test
    public void testSameNestedClassReachedThroughMapAndListIsAccepted() throws ValidationException {
        // FirstNested is reachable both as a Map value and as a List element; the repeated
        // visit must not be mistaken for a duplicate index
        new ValidatorImpl().validate(RepeatedNestedStructure.class);
    }

    // --- cyclic container types terminate ---

    @Test
    public void testCyclicMapValueTypesDoNotRecurseInfinitely() throws ValidationException {
        // a cycle through Map value types crosses a container edge, so an empty map is a
        // base case (issue 02) — the validation must terminate and accept the structure
        Validator validator = new ValidatorImpl();
        validator.validate(CycleA.class);
        // stable on repeated validation with the same instance
        validator.validate(CycleA.class);
    }

    // --- repeated validation after a failure ---

    @Test
    public void testRevalidationAfterFailure() throws ValidationException {
        Validator validator = new ValidatorImpl();
        expectSetterNotFound(validator, MapValueMissingSetterStructure.class,
                EntryWithoutSetter.class, "id");
        // a failed validation is not memoised: the same failure is reported again
        expectSetterNotFound(validator, MapValueMissingSetterStructure.class,
                EntryWithoutSetter.class, "id");
        // and an unrelated valid structure still validates after the failure
        validator.validate(ValidStructure.class);
    }

    @Test
    public void testDuplicateValidatorInstanceDoesNotRetainStateBetweenValidations()
            throws ValidationException {
        DuplicateFieldOrderIndexValidator validator = new DuplicateFieldOrderIndexValidator();
        expectDuplicateIndex(validator, MapValueDuplicateIndexStructure.class,
                EntryWithDuplicateIndex.class);
        expectDuplicateIndex(validator, MapValueDuplicateIndexStructure.class,
                EntryWithDuplicateIndex.class);
        // a successful validation leaves no index state behind: running the same instance
        // again over a valid structure must pass again
        validator.validate(IndependentScopesStructure.class);
        validator.validate(IndependentScopesStructure.class);
    }

    @Test
    public void testOrderedFieldValidatorInstanceDoesNotRetainStateBetweenValidations()
            throws ValidationException {
        OrderedFieldValidator validator = new OrderedFieldValidator();
        expectSetterNotFound(validator, MapValueMissingSetterStructure.class,
                EntryWithoutSetter.class, "id");
        expectSetterNotFound(validator, MapValueMissingSetterStructure.class,
                EntryWithoutSetter.class, "id");
        validator.validate(ValidStructure.class);
        validator.validate(ValidStructure.class);
    }

    private static void expectSetterNotFound(Validator validator, Class structure,
                                             Class expectedClass, String expectedField)
            throws ValidationException {
        try {
            validator.validate(structure);
            fail("Expected SetterNotFoundException for " + structure.getName());
        } catch (SetterNotFoundException e) {
            Assert.assertEquals(e.getClazz(), expectedClass,
                    "the exception must name the nested class with the missing setter");
            Assert.assertEquals(e.getField().getName(), expectedField,
                    "the exception must name the field without a setter");
        }
    }

    private static void expectGetterNotFound(Validator validator, Class structure,
                                             Class expectedClass, String expectedField)
            throws ValidationException {
        try {
            validator.validate(structure);
            fail("Expected GetterNotFoundException for " + structure.getName());
        } catch (GetterNotFoundException e) {
            Assert.assertEquals(e.getClazz(), expectedClass,
                    "the exception must name the nested class with the missing getter");
            Assert.assertEquals(e.getField().getName(), expectedField,
                    "the exception must name the field without a getter");
        }
    }

    private static void expectDuplicateIndex(Validator validator, Class structure,
                                             Class expectedClass) throws ValidationException {
        try {
            validator.validate(structure);
            fail("Expected DuplicateFieldOrderIndexException for " + structure.getName());
        } catch (DuplicateFieldOrderIndexException e) {
            Assert.assertEquals(e.getClassName(), expectedClass.getName(),
                    "the exception must name the nested class with the duplicate index");
        }
    }

    // --- fixture nested types ---

    public static class EntryWithoutSetter {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }
    }

    public static class EntryWithoutGetter {
        @FieldOrder(index = 1)
        private int id;

        public void setId(int id) {
            this.id = id;
        }
    }

    public static class EntryWithDuplicateIndex {
        @FieldOrder(index = 1)
        private int id;

        @FieldOrder(index = 1)
        private int code;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public int getCode() {
            return code;
        }

        public void setCode(int code) {
            this.code = code;
        }
    }

    public static class ValidEntry {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    public static class FirstNested {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    public static class SecondNested {
        @FieldOrder(index = 1)
        private int name;

        public int getName() {
            return name;
        }

        public void setName(int name) {
            this.name = name;
        }
    }

    // --- fixture structures ---

    public static class MapValueMissingSetterStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, EntryWithoutSetter> entries;

        public Map<String, EntryWithoutSetter> getEntries() {
            return entries;
        }

        public void setEntries(Map<String, EntryWithoutSetter> entries) {
            this.entries = entries;
        }
    }

    public static class ArrayComponentMissingSetterStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private EntryWithoutSetter[] entries;

        public EntryWithoutSetter[] getEntries() {
            return entries;
        }

        public void setEntries(EntryWithoutSetter[] entries) {
            this.entries = entries;
        }
    }

    public static class ListElementMissingSetterStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<EntryWithoutSetter> entries;

        public List<EntryWithoutSetter> getEntries() {
            return entries;
        }

        public void setEntries(List<EntryWithoutSetter> entries) {
            this.entries = entries;
        }
    }

    public static class MapValueMissingGetterStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, EntryWithoutGetter> entries;

        public Map<String, EntryWithoutGetter> getEntries() {
            return entries;
        }

        public void setEntries(Map<String, EntryWithoutGetter> entries) {
            this.entries = entries;
        }
    }

    public static class ArrayComponentMissingGetterStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private EntryWithoutGetter[] entries;

        public EntryWithoutGetter[] getEntries() {
            return entries;
        }

        public void setEntries(EntryWithoutGetter[] entries) {
            this.entries = entries;
        }
    }

    public static class MapValueDuplicateIndexStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, EntryWithDuplicateIndex> entries;

        public Map<String, EntryWithDuplicateIndex> getEntries() {
            return entries;
        }

        public void setEntries(Map<String, EntryWithDuplicateIndex> entries) {
            this.entries = entries;
        }
    }

    public static class MapKeyDuplicateIndexStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<EntryWithDuplicateIndex, String> entries;

        public Map<EntryWithDuplicateIndex, String> getEntries() {
            return entries;
        }

        public void setEntries(Map<EntryWithDuplicateIndex, String> entries) {
            this.entries = entries;
        }
    }

    public static class ArrayComponentDuplicateIndexStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private EntryWithDuplicateIndex[] entries;

        public EntryWithDuplicateIndex[] getEntries() {
            return entries;
        }

        public void setEntries(EntryWithDuplicateIndex[] entries) {
            this.entries = entries;
        }
    }

    public static class ListElementDuplicateIndexStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<EntryWithDuplicateIndex> entries;

        public List<EntryWithDuplicateIndex> getEntries() {
            return entries;
        }

        public void setEntries(List<EntryWithDuplicateIndex> entries) {
            this.entries = entries;
        }
    }

    public static class IndependentScopesStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, FirstNested> byName;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1)
        private SecondNested[] items;

        public Map<String, FirstNested> getByName() {
            return byName;
        }

        public void setByName(Map<String, FirstNested> byName) {
            this.byName = byName;
        }

        public SecondNested[] getItems() {
            return items;
        }

        public void setItems(SecondNested[] items) {
            this.items = items;
        }
    }

    public static class RepeatedNestedStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, FirstNested> byName;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1)
        private List<FirstNested> items;

        public Map<String, FirstNested> getByName() {
            return byName;
        }

        public void setByName(Map<String, FirstNested> byName) {
            this.byName = byName;
        }

        public List<FirstNested> getItems() {
            return items;
        }

        public void setItems(List<FirstNested> items) {
            this.items = items;
        }
    }

    public static class ValidStructure {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, ValidEntry> entries;

        public Map<String, ValidEntry> getEntries() {
            return entries;
        }

        public void setEntries(Map<String, ValidEntry> entries) {
            this.entries = entries;
        }
    }

    public static class CycleA {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, CycleB> bees;

        public Map<String, CycleB> getBees() {
            return bees;
        }

        public void setBees(Map<String, CycleB> bees) {
            this.bees = bees;
        }
    }

    public static class CycleB {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, CycleA> ays;

        public Map<String, CycleA> getAys() {
            return ays;
        }

        public void setAys(Map<String, CycleA> ays) {
            this.ays = ays;
        }
    }
}
