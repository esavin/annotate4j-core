package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.bin.utils.ContainerSizeHelper;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Two {@code @ContainerSize} declarations leave a field without one well-defined meaning and
 * must be rejected up front:
 * <ul>
 * <li>a {@code String} field carrying both {@code @ContainerSize} and
 * {@code @StringTerminator}: the loader reads up to the terminator and ignores the size,
 * the dumper enforces the size — the same value is loadable but not dumpable;</li>
 * <li>a bare {@code @ContainerSize} that names no size source: it used to be reported as a
 * missing counter field with an empty name, or as an absent getter named {@code "get"}.</li>
 * </ul>
 *
 * @author Eugene Savin
 */
public class ContainerDeclarationAmbiguityValidationTest {

    private interface ValidationCall {
        void run() throws Exception;
    }

    // ------------------------------------------------------------------
    // @ContainerSize + @StringTerminator on one String field
    // ------------------------------------------------------------------

    @Test
    public void testTerminatedSizedStringIsRejected() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        expectAmbiguousString(() -> validator.validate(SizedTerminatedString.class));
        expectAmbiguousString(() -> validator.validateForLoad(SizedTerminatedString.class));
        expectAmbiguousString(() -> validator.validateForDump(SizedTerminatedString.class));
    }

    @Test
    public void testEachDeclarationAloneStaysAccepted() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        validator.validate(SizedString.class);
        validator.validate(TerminatedString.class);
        validator.validate(DefaultString.class);
        validator.validateForDump(SizedString.class);
        validator.validateForDump(TerminatedString.class);
    }

    @Test
    public void testWhyThePairIsRejected() throws Exception {
        // the asymmetry the validation now prevents: the loader accepts "abc" + NUL for a
        // declared size of 4 (the terminator wins, the size is ignored) ...
        byte[] data = {'a', 'b', 'c', 0};
        Object loaded = new InputStreamLoader(new ByteArrayInputStream(data), new SizedTerminatedString()).load();
        Assert.assertEquals(((SizedTerminatedString) loaded).getName(), "abc");
        // ... while the dumper rejects the very same value because of the declared size
        SizedTerminatedString same = new SizedTerminatedString();
        same.setName("abc");
        try {
            new OutputStreamBuilder(new ByteArrayOutputStream()).dump(same);
            Assert.fail("the dumper enforces the declared size that the loader ignored");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("length mismatch"), e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // a @ContainerSize that names no size source
    // ------------------------------------------------------------------

    @Test
    public void testBareContainerSizeIsRejectedByTheValidator() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        expectNoSizeSource(() -> validator.validate(BareList.class));
        expectNoSizeSource(() -> validator.validateForLoad(BareList.class));
        expectNoSizeSource(() -> validator.validateForDump(BareList.class));
        expectNoSizeSource(() -> validator.validate(BareArray.class));
        expectNoSizeSource(() -> validator.validate(BareString.class));
    }

    @Test
    public void testCorrectorWithoutASourceIsRejectedToo() throws Exception {
        // a corrector alone is still "no size source": it only qualifies a counter
        expectNoSizeSource(() -> new ValidatorImpl().validate(CorrectorOnly.class));
    }

    @Test
    public void testBareContainerSizeFailsTheLoadAndTheDumpWithADiagnosis() throws Exception {
        // before: "The getter method absent for container items, ContainerSize.fieldName "
        // (empty name) and a NoSuchMethodException for a getter named "get"
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new BareList()).load();
            Assert.fail("a bare @ContainerSize must not load");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("declares no size source"), e.getMessage());
        }
        BareList empty = new BareList();
        try {
            new OutputStreamBuilder(new ByteArrayOutputStream()).dump(empty);
            Assert.fail("a bare @ContainerSize must not dump");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("declares no size source"), e.getMessage());
        }
    }

    @Test
    public void testEveryRealSourceStaysConsistent() throws Exception {
        // the new rule fires only when NO source is set
        Assert.assertEquals(check(BareList.class, "items"), ContainerSizeHelper.DeclarationProblem.NO_SIZE_SOURCE);
        Assert.assertEquals(check(CorrectorOnly.class, "items"), ContainerSizeHelper.DeclarationProblem.NO_SIZE_SOURCE);
        Assert.assertEquals(check(FixedList.class, "items"), ContainerSizeHelper.DeclarationProblem.NONE);
        Assert.assertEquals(check(CounterList.class, "items"), ContainerSizeHelper.DeclarationProblem.NONE);
        Assert.assertEquals(check(UntilEofList.class, "items"), ContainerSizeHelper.DeclarationProblem.NONE);
        // and the other rules are untouched
        Assert.assertEquals(check(FixedAndCounterList.class, "items"), ContainerSizeHelper.DeclarationProblem.FIXED_AND_COUNTER);
        Assert.assertEquals(check(NegativeFixedList.class, "items"), ContainerSizeHelper.DeclarationProblem.NEGATIVE_FIXED_SIZE);
    }

    @Test
    public void testDescriptionNamesTheFieldAndTheRemedy() {
        String message = ContainerSizeHelper.describeProblem(
                ContainerSizeHelper.DeclarationProblem.NO_SIZE_SOURCE, null, "items", "com.example.Struct");
        Assert.assertTrue(message.contains("items") && message.contains("untilEof"), message);
    }

    private static ContainerSizeHelper.DeclarationProblem check(Class<?> structure, String fieldName) throws Exception {
        Field field = structure.getDeclaredField(fieldName);
        return ContainerSizeHelper.checkDeclaration(field.getAnnotation(ContainerSize.class));
    }

    private static void expectAmbiguousString(ValidationCall call) throws Exception {
        try {
            call.run();
            Assert.fail("a String field with both @ContainerSize and @StringTerminator must not pass");
        } catch (ValidationException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), "AmbiguousStringSizeException",
                    "the exception must name the problem, got: " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains("name"), "the message must name the field: " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains("@StringTerminator"), e.getMessage());
        }
    }

    private static void expectNoSizeSource(ValidationCall call) throws Exception {
        try {
            call.run();
            Assert.fail("a @ContainerSize without a size source must not pass the validation");
        } catch (ValidationException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), "MissingContainerSizeSourceException",
                    "the exception must name the problem, got " + e.getClass().getName() + ": " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains("declares no size source"), e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class SizedTerminatedString {
        @FieldOrder(index = 1)
        @ContainerSize(value = 4)
        @StringTerminator
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class SizedString {
        @FieldOrder(index = 1)
        @ContainerSize(value = 4)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class TerminatedString {
        @FieldOrder(index = 1)
        @StringTerminator
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class DefaultString {
        @FieldOrder(index = 1)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class BareList {
        @FieldOrder(index = 1)
        @ContainerSize
        private List<Integer> items = new ArrayList<Integer>();

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class BareArray {
        @FieldOrder(index = 1)
        @ContainerSize
        private byte[] data;

        public byte[] getData() {
            return data;
        }

        public void setData(byte[] data) {
            this.data = data;
        }
    }

    public static class BareString {
        @FieldOrder(index = 1)
        @ContainerSize
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class CorrectorOnly {
        @FieldOrder(index = 1)
        @ContainerSize(corrector = 5)
        private List<Integer> items = new ArrayList<Integer>();

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class FixedList {
        @FieldOrder(index = 1)
        @ContainerSize(value = 0)
        private List<Integer> items = new ArrayList<Integer>();

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class CounterList {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Integer> items = new ArrayList<Integer>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class FixedAndCounterList {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(value = 3, fieldName = "count")
        private List<Integer> items = new ArrayList<Integer>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class NegativeFixedList {
        @FieldOrder(index = 1)
        @ContainerSize(value = -2)
        private List<Integer> items = new ArrayList<Integer>();

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class UntilEofList {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> items = new ArrayList<Integer>();

        public List<Integer> getItems() {
            return items;
        }
    }
}
