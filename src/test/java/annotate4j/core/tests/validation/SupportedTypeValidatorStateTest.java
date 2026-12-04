package annotate4j.core.tests.validation;

import annotate4j.core.tests.validation.data.staticstate.AnotherInvalidFloatStructure;
import annotate4j.core.tests.validation.data.staticstate.InvalidFloatStructure;
import annotate4j.core.tests.validation.data.staticstate.SelfReferencingStructure;
import annotate4j.core.validation.Validator;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.annotations.Test;

import static org.testng.Assert.fail;

/**
 * Regression tests for issue 04: static state of {@code SupportedTypeValidator}
 * polluted the JVM-wide validation results, so a repeated validation of an
 * invalid class passed without an exception.
 *
 * @author Eugene Savin
 */
public class SupportedTypeValidatorStateTest {

    @Test
    public void testRepeatedValidationOfInvalidClassFailsAgain() throws ValidationException {
        Validator validator = new ValidatorImpl();
        expectUnsupportedType(validator, InvalidFloatStructure.class);
        // A failed validation must not mark the class as processed:
        // the second validation of the same invalid class must fail again.
        expectUnsupportedType(validator, InvalidFloatStructure.class);
    }

    @Test
    public void testValidatorInstancesDoNotShareState() throws ValidationException {
        expectUnsupportedType(new ValidatorImpl(), AnotherInvalidFloatStructure.class);
        // A different validator instance must not observe the previous failure
        // as an already processed (i.e. valid) class.
        expectUnsupportedType(new ValidatorImpl(), AnotherInvalidFloatStructure.class);
    }

    @Test
    public void testSelfReferencingStructureDoesNotRecurseInfinitely() throws ValidationException {
        Validator validator = new ValidatorImpl();
        // Must terminate and pass: the cyclic type graph is handled.
        validator.validate(SelfReferencingStructure.class);
        // Repeated validation of a valid class is stable as well.
        validator.validate(SelfReferencingStructure.class);
    }

    private static void expectUnsupportedType(Validator validator, Class clazz) throws ValidationException {
        try {
            validator.validate(clazz);
            fail("Expected UnsupportedTypeException for " + clazz.getName());
        } catch (UnsupportedTypeException expected) {
            // expected
        }
    }
}
