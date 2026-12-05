package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.Validator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import annotate4j.core.validation.exceptions.ValidationIllegalAccessException;
import annotate4j.core.validation.exceptions.ValidationInstantiationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;

import static org.testng.Assert.fail;

/**
 * Regression tests for issue 21: the loader creates every nested object — a nested
 * structure field, a {@code List}/{@code Map} entry, an array component — through
 * {@code getDeclaredConstructor().newInstance()} ({@code GenericLoader}), but the
 * validator checked no-arg constructors only for {@code HasSubclass} implementations and
 * their alternates. A nested class with correct ordered fields and accessors but with a
 * missing, private or otherwise inaccessible no-arg constructor therefore passed
 * {@code ValidatorImpl} and failed only at load time.
 *
 * The tests pin the fixed contract: load validation rejects a nested type the loader can
 * not instantiate — no no-arg constructor, a non-public constructor or class, an abstract
 * class or an interface — with an informative {@code ValidationException} subtype naming
 * the class, before any reading starts. A constructor that itself throws can not be
 * detected statically: such a structure still passes validation and the load still fails
 * with the typed {@code FieldReadException} carrying the {@code InvocationTargetException}
 * cause.
 *
 * @author Eugene Savin
 */
public class NestedConstructorValidationTest {

    // --- nested structure fields ---

    @Test
    public void testNestedFieldWithoutNoArgConstructorIsRejected() {
        expectInstantiationException(new ValidatorImpl(), StructureWithArgOnlyItem.class,
                ArgOnlyConstructorItem.class);
    }

    @Test
    public void testNestedFieldWithPrivateNoArgConstructorIsRejected() {
        expectIllegalAccessException(new ValidatorImpl(), StructureWithPrivateConstructorItem.class,
                PrivateNoArgConstructorItem.class);
    }

    @Test
    public void testNonPublicNestedClassWithPublicConstructorIsRejected() {
        expectIllegalAccessException(new ValidatorImpl(), StructureWithPackagePrivateItem.class,
                PackagePrivateItem.class);
    }

    @Test
    public void testAbstractNestedFieldTypeIsRejected() {
        expectInstantiationException(new ValidatorImpl(), StructureWithAbstractItem.class,
                AbstractItem.class);
    }

    @Test
    public void testInterfaceNestedFieldTypeIsRejected() {
        // an interface can never be instantiated by the loader either; interfaces keep
        // their pre-issue-21 rejection — UnsupportedTypeException from the
        // supported-type recursion (the same contract as a Collection-typed field) —
        // and are rejected before load, naming the type
        try {
            new ValidatorImpl().validate(StructureWithInterfaceItem.class);
            fail("Expected a rejection: the interface " + NestedInterface.class.getName()
                    + " can not be instantiated by the loader (issue 21)");
        } catch (UnsupportedTypeException e) {
            Assert.assertTrue(e.getMessage().contains(NestedInterface.class.getName()),
                    "the message must name the unsupported type, got: " + e.getMessage());
        } catch (ValidationException e) {
            fail("Expected UnsupportedTypeException for " + NestedInterface.class.getName() + ", got "
                    + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    // --- container entries ---

    @Test
    public void testListElementWithoutNoArgConstructorIsRejected() {
        expectInstantiationException(new ValidatorImpl(), StructureWithArgOnlyListElement.class,
                ArgOnlyConstructorItem.class);
    }

    @Test
    public void testMapValueWithoutNoArgConstructorIsRejected() {
        expectInstantiationException(new ValidatorImpl(), StructureWithArgOnlyMapValue.class,
                ArgOnlyConstructorItem.class);
    }

    @Test
    public void testArrayComponentWithoutNoArgConstructorIsRejected() {
        expectInstantiationException(new ValidatorImpl(), StructureWithArgOnlyArrayComponent.class,
                ArgOnlyConstructorItem.class);
    }

    // --- supported constructors stay accepted ---

    @Test
    public void testPublicNoArgConstructorsAreAccepted() throws ValidationException {
        new ValidatorImpl().validate(FullySupportedStructure.class);
    }

    // --- load validation and dump validation are split (issue 21) ---

    @Test
    public void testValidateForLoadRejectsMissingNoArgConstructor() {
        Validator validator = new ValidatorImpl();
        try {
            validator.validateForLoad(StructureWithArgOnlyItem.class);
            fail("Expected ValidationInstantiationException from validateForLoad: "
                    + ArgOnlyConstructorItem.class.getName() + " has no no-arg constructor");
        } catch (ValidationInstantiationException e) {
            Assert.assertTrue(e.getMessage().contains(ArgOnlyConstructorItem.class.getName()),
                    "the message must name the class that can not be instantiated, got: " + e.getMessage());
        } catch (ValidationException e) {
            fail("Expected ValidationInstantiationException, got " + e.getClass().getName()
                    + ": " + e.getMessage());
        }
    }

    @Test
    public void testValidateForDumpDoesNotRequireNoArgConstructor() throws ValidationException {
        // the dumper writes from an existing instance and never instantiates nested
        // types, so dump validation must not get the load-only constructor requirement
        Validator validator = new ValidatorImpl();
        validator.validateForDump(StructureWithArgOnlyItem.class);
        validator.validateForDump(StructureWithPrivateConstructorItem.class);
        validator.validateForDump(StructureWithAbstractItem.class);
    }

    @Test
    public void testValidateForLoadAndDumpAcceptSupportedConstructors() throws ValidationException {
        Validator validator = new ValidatorImpl();
        validator.validateForLoad(FullySupportedStructure.class);
        validator.validateForDump(FullySupportedStructure.class);
    }

    // --- a throwing constructor can not be detected statically ---

    @Test
    public void testThrowingConstructorPassesValidationAndFailsAtLoad() throws Exception {
        // validation is static: a public no-arg constructor that throws at runtime is
        // accepted, and the load keeps the pre-issue-21 contract — a typed
        // FieldReadException naming the class with the InvocationTargetException cause
        new ValidatorImpl().validate(StructureWithThrowingConstructorItem.class);
        byte[] data = {0, 0, 0, 42};
        InputStreamLoader loader = new InputStreamLoader(new ByteArrayInputStream(data),
                new StructureWithThrowingConstructorItem());
        try {
            loader.load();
            fail("Expected FieldReadException: the constructor of the nested structure throws");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains(ThrowingConstructorItem.class.getName()),
                    "the message must name the class that can not be instantiated, got: " + e.getMessage());
            Assert.assertTrue(e.getCause() instanceof InvocationTargetException,
                    "the InvocationTargetException wrapping the constructor failure must be the cause, got: "
                            + e.getCause());
        }
    }

    // --- helpers ---

    private static void expectInstantiationException(Validator validator, Class<?> structure,
                                                     Class<?> nestedType) {
        try {
            validator.validate(structure);
            fail("Expected ValidationInstantiationException: " + nestedType.getName()
                    + " can not be instantiated by the loader, but the validation of "
                    + structure.getName() + " passed (issue 21)");
        } catch (ValidationInstantiationException e) {
            Assert.assertTrue(e.getMessage().contains(nestedType.getName()),
                    "the message must name the class that can not be instantiated, got: " + e.getMessage());
        } catch (ValidationException e) {
            fail("Expected ValidationInstantiationException for " + nestedType.getName() + ", got "
                    + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    private static void expectIllegalAccessException(Validator validator, Class<?> structure,
                                                     Class<?> nestedType) {
        try {
            validator.validate(structure);
            fail("Expected ValidationIllegalAccessException: the no-arg constructor of "
                    + nestedType.getName() + " is not accessible to the loader, but the validation of "
                    + structure.getName() + " passed (issue 21)");
        } catch (ValidationIllegalAccessException e) {
            Assert.assertTrue(e.getMessage().contains(nestedType.getName()),
                    "the message must name the class that can not be instantiated, got: " + e.getMessage());
        } catch (ValidationException e) {
            fail("Expected ValidationIllegalAccessException for " + nestedType.getName() + ", got "
                    + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    // --- fixtures ---

    public static class StructureWithArgOnlyItem {
        @FieldOrder(index = 1)
        private ArgOnlyConstructorItem item;

        public ArgOnlyConstructorItem getItem() {
            return item;
        }

        public void setItem(ArgOnlyConstructorItem item) {
            this.item = item;
        }
    }

    public static class ArgOnlyConstructorItem {
        @FieldOrder(index = 1)
        private int field;

        public ArgOnlyConstructorItem(int field) {
            this.field = field;
        }

        public int getField() {
            return field;
        }

        public void setField(int field) {
            this.field = field;
        }
    }

    public static class StructureWithPrivateConstructorItem {
        @FieldOrder(index = 1)
        private PrivateNoArgConstructorItem item;

        public PrivateNoArgConstructorItem getItem() {
            return item;
        }

        public void setItem(PrivateNoArgConstructorItem item) {
            this.item = item;
        }
    }

    public static class PrivateNoArgConstructorItem {
        @FieldOrder(index = 1)
        private int field;

        private PrivateNoArgConstructorItem() {
        }

        public PrivateNoArgConstructorItem(int field) {
            this.field = field;
        }

        public int getField() {
            return field;
        }

        public void setField(int field) {
            this.field = field;
        }
    }

    public static class StructureWithPackagePrivateItem {
        @FieldOrder(index = 1)
        private PackagePrivateItem item;

        public PackagePrivateItem getItem() {
            return item;
        }

        public void setItem(PackagePrivateItem item) {
            this.item = item;
        }
    }

    /**
     * The class itself is not public, so the loader's {@code newInstance()} fails with
     * {@code IllegalAccessException} even though the constructor is public.
     */
    static class PackagePrivateItem {
        @FieldOrder(index = 1)
        private int field;

        public PackagePrivateItem() {
        }

        public int getField() {
            return field;
        }

        public void setField(int field) {
            this.field = field;
        }
    }

    public static class StructureWithAbstractItem {
        @FieldOrder(index = 1)
        private AbstractItem item;

        public AbstractItem getItem() {
            return item;
        }

        public void setItem(AbstractItem item) {
            this.item = item;
        }
    }

    public static abstract class AbstractItem {
        @FieldOrder(index = 1)
        private int field;

        public int getField() {
            return field;
        }

        public void setField(int field) {
            this.field = field;
        }
    }

    public static class StructureWithInterfaceItem {
        @FieldOrder(index = 1)
        private NestedInterface item;

        public NestedInterface getItem() {
            return item;
        }

        public void setItem(NestedInterface item) {
            this.item = item;
        }
    }

    public interface NestedInterface {
        int getField();

        void setField(int field);
    }

    public static class StructureWithArgOnlyListElement {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private List<ArgOnlyConstructorItem> items;

        public List<ArgOnlyConstructorItem> getItems() {
            return items;
        }

        public void setItems(List<ArgOnlyConstructorItem> items) {
            this.items = items;
        }
    }

    public static class StructureWithArgOnlyMapValue {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private Map<String, ArgOnlyConstructorItem> items;

        public Map<String, ArgOnlyConstructorItem> getItems() {
            return items;
        }

        public void setItems(Map<String, ArgOnlyConstructorItem> items) {
            this.items = items;
        }
    }

    public static class StructureWithArgOnlyArrayComponent {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private ArgOnlyConstructorItem[] items;

        public ArgOnlyConstructorItem[] getItems() {
            return items;
        }

        public void setItems(ArgOnlyConstructorItem[] items) {
            this.items = items;
        }
    }

    public static class FullySupportedStructure {
        @FieldOrder(index = 1)
        private ValidItem item;

        @FieldOrder(index = 2)
        @ContainerSize(2)
        private List<ValidItem> items;

        @FieldOrder(index = 3)
        @ContainerSize(2)
        private ValidItem[] array;

        public ValidItem getItem() {
            return item;
        }

        public void setItem(ValidItem item) {
            this.item = item;
        }

        public List<ValidItem> getItems() {
            return items;
        }

        public void setItems(List<ValidItem> items) {
            this.items = items;
        }

        public ValidItem[] getArray() {
            return array;
        }

        public void setArray(ValidItem[] array) {
            this.array = array;
        }
    }

    public static class ValidItem {
        @FieldOrder(index = 1)
        private int field;

        public int getField() {
            return field;
        }

        public void setField(int field) {
            this.field = field;
        }
    }

    public static class StructureWithThrowingConstructorItem {
        @FieldOrder(index = 1)
        private ThrowingConstructorItem item;

        public ThrowingConstructorItem getItem() {
            return item;
        }

        public void setItem(ThrowingConstructorItem item) {
            this.item = item;
        }
    }

    public static class ThrowingConstructorItem {
        @FieldOrder(index = 1)
        private int field;

        public ThrowingConstructorItem() {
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
