package annotate4j.core.tests.validation;

import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.tests.validation.data.nonpublic.PublicChildOfPkgPrivateBase;
import annotate4j.core.tests.validation.data.nonpublic.PublicChildOfPkgPrivateOrderedParent;
import annotate4j.core.tests.validation.data.nonpublic.PublicWithNested;
import annotate4j.core.tests.validation.data.nonpublic.Structures;
import annotate4j.core.validation.Validator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.ValidationIllegalAccessException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * The loader and the dumper invoke the accessors of a structure through reflection from the
 * library package, which the JVM rejects with an {@code IllegalAccessException} when the
 * structure class is not public — however public its getters and setters are. The validator
 * must report such a class before any load or dump is attempted, for the validated ROOT
 * class (load and dump validation alike) and for every nested type.
 *
 * @author Eugene Savin
 */
public class NonPublicStructureValidationTest {

    /** The exception type the validator reports a non-public structure class with. */
    private static final String INACCESSIBLE = "InaccessibleStructureClassException";

    private interface ValidationCall {
        void run() throws Exception;
    }

    @Test
    public void testPackagePrivateRootIsRejectedForLoadAndDump() throws Exception {
        Validator validator = new ValidatorImpl();
        expectInaccessible(() -> validator.validate(Structures.pkgPrivateStructure()),
                Structures.pkgPrivateStructure());
        expectInaccessible(() -> validator.validateForLoad(Structures.pkgPrivateStructure()),
                Structures.pkgPrivateStructure());
        expectInaccessible(() -> validator.validateForDump(Structures.pkgPrivateStructure()),
                Structures.pkgPrivateStructure());
    }

    @Test
    public void testPackagePrivateNestedTypeIsRejectedForLoad() throws Exception {
        // load validation reported a non-public nested class before, as a
        // ValidationIllegalAccessException; the report must stay catchable as one
        try {
            new ValidatorImpl().validateForLoad(PublicWithNested.class);
            Assert.fail("the nested type is not public");
        } catch (ValidationException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), INACCESSIBLE,
                    "the more specific exception must be thrown, got " + e.getClass().getName());
            Assert.assertTrue(e instanceof ValidationIllegalAccessException,
                    "the old catch block for the access failure must keep matching");
            Assert.assertTrue(e.getMessage().contains(Structures.pkgPrivateStructure().getName()), e.getMessage());
        }
    }

    @Test
    public void testPackagePrivateNestedTypeIsRejectedForDump() throws Exception {
        // the dumper never instantiates the nested type, so the constructor check of load
        // validation does not apply — but the dumper still invokes its accessors
        Validator validator = new ValidatorImpl();
        expectInaccessible(() -> validator.validateForDump(PublicWithNested.class),
                Structures.pkgPrivateStructure());
        expectInaccessible(() -> validator.validate(PublicWithNested.class),
                Structures.pkgPrivateStructure());
    }

    @Test
    public void testPackagePrivateSuperclassWithOrderedFieldsIsRejected() throws Exception {
        try {
            new ValidatorImpl().validate(PublicChildOfPkgPrivateOrderedParent.class);
            Assert.fail("the superclass that declares the ordered field is not public");
        } catch (ValidationException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), INACCESSIBLE, e.getMessage());
            Assert.assertTrue(e.getMessage().contains("PkgPrivateOrderedParent"),
                    "the exception must name the class that is actually inaccessible, got: " + e.getMessage());
        }
    }

    @Test
    public void testPackagePrivateSubclassIsValidatedAsRoot() throws Exception {
        Validator validator = new ValidatorImpl();
        expectInaccessible(() -> validator.validate(Structures.pkgPrivateChild()),
                Structures.pkgPrivateChild());
    }

    @Test
    public void testPackagePrivateBaseWithoutOrderedFieldsIsAccepted() throws Exception {
        // nothing of that superclass is ever accessed reflectively: not a false positive
        new ValidatorImpl().validate(PublicChildOfPkgPrivateBase.class);
        new ValidatorImpl().validateForDump(PublicChildOfPkgPrivateBase.class);
    }

    @Test
    public void testMessageNamesTheClassAndTheRemedy() throws Exception {
        try {
            new ValidatorImpl().validate(Structures.pkgPrivateStructure());
            Assert.fail("not expected to pass");
        } catch (ValidationException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), INACCESSIBLE, e.getMessage());
            Assert.assertTrue(e.getMessage().contains(Structures.pkgPrivateStructure().getName()), e.getMessage());
            Assert.assertTrue(e.getMessage().contains("not public"), e.getMessage());
            Assert.assertNotNull(e.getCause(), "the reflective reason must be kept as the cause");
        }
    }

    @Test
    public void testWhyTheCheckExists() throws Exception {
        // the documented reason: without the check the failure only appears at load/dump
        // time — as a managed exception whose cause is the IllegalAccessException
        Object structure = Structures.newPkgPrivateStructure();
        try {
            new InputStreamLoader(new ByteArrayInputStream(ByteBuffer.allocate(4).putInt(5).array()), structure).load();
            Assert.fail("the loader can not invoke the accessors of a non-public class");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getCause() instanceof IllegalAccessException, String.valueOf(e.getCause()));
        }
        try {
            new OutputStreamBuilder(new ByteArrayOutputStream()).dump(structure);
            Assert.fail("the dumper can not invoke the accessors of a non-public class");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getCause() instanceof IllegalAccessException, String.valueOf(e.getCause()));
        }
    }

    private static void expectInaccessible(ValidationCall call, Class<?> nonPublicClass) throws Exception {
        try {
            call.run();
            Assert.fail("the non-public structure class " + nonPublicClass.getName()
                    + " must not pass the validation");
        } catch (ValidationException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), INACCESSIBLE,
                    "the exception must name the non-public class " + nonPublicClass.getName()
                            + ", got: " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains(nonPublicClass.getName()),
                    "the exception must name the non-public class, got: " + e.getMessage());
        }
    }
}
