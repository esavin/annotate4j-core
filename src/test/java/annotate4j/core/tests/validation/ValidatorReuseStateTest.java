package annotate4j.core.tests.validation;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.tests.validation.data.DuplicateFieldOrderIndex;
import annotate4j.core.tests.validation.data.staticstate.InvalidFloatStructure;
import annotate4j.core.validation.DuplicateFieldOrderIndexValidator;
import annotate4j.core.validation.OrderedFieldValidator;
import annotate4j.core.validation.SupportedTypeValidator;
import annotate4j.core.validation.Validator;
import annotate4j.core.validation.exceptions.DuplicateFieldOrderIndexException;
import annotate4j.core.validation.exceptions.SetterNotFoundException;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.annotations.Test;

import java.util.Collection;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.testng.Assert.fail;

/**
 * Regression tests for issue 24: the public {@code Validator} implementations must be
 * safely reusable — validation state belongs to a single top-level {@code validate()}
 * call, not to the validator instance. For every public implementation the sequences
 * are pinned:
 * <ul>
 * <li>{@code success -> success} — a repeated validation of a valid class passes;</li>
 * <li>{@code failure -> the same failure} — a failed validation is not remembered as a
 * passed one, so the retry fails identically;</li>
 * <li>{@code failure -> success} — a failure of one class must not poison the
 * validation of another, valid class on the same instance. (Fixing the input class
 * itself is not applicable: a {@code Class} can not change at runtime.)</li>
 * </ul>
 * Repeated and parallel calls must not share mutable traversal state.
 *
 * @author Eugene Savin
 */
public class ValidatorReuseStateTest {

    // ------------------------------------------------------------------
    // SupportedTypeValidator
    // ------------------------------------------------------------------

    @Test
    public void testSupportedTypeValidatorRepeatedSuccess() throws ValidationException {
        Validator validator = new SupportedTypeValidator();
        validator.validate(ValidStructure.class);
        validator.validate(ValidStructure.class);
    }

    @Test
    public void testSupportedTypeValidatorRepeatedFieldFailure() throws ValidationException {
        Validator validator = new SupportedTypeValidator();
        expectUnsupportedType(validator, InvalidFloatStructure.class);
        expectUnsupportedType(validator, InvalidFloatStructure.class);
    }

    @Test
    public void testSupportedTypeValidatorFailureIsNotRememberedAsSuccess() throws ValidationException {
        // The failure of FailingSubclassSwitch happens in the HasSubclass subclass
        // checks, after the class has already been added to supportedClasses: the
        // retry must not skip the subclass checks and pass.
        Validator validator = new SupportedTypeValidator();
        expectUnsupportedType(validator, FailingSubclassSwitch.class);
        expectUnsupportedType(validator, FailingSubclassSwitch.class);
    }

    @Test
    public void testSupportedTypeValidatorFailureDoesNotPoisonNestedValidation() throws ValidationException {
        Validator validator = new SupportedTypeValidator();
        expectUnsupportedType(validator, FailingSubclassSwitch.class);
        // SwitchHolder nests FailingSubclassSwitch; a fresh validator rejects it
        // (the nested switch class is invalid), so the reused validator must reject
        // it too — the previous failure must not mark the nested class as supported.
        expectUnsupportedType(validator, SwitchHolder.class);
        expectUnsupportedType(new SupportedTypeValidator(), SwitchHolder.class);
    }

    @Test
    public void testSupportedTypeValidatorFailureDoesNotPoisonLaterValidations() throws ValidationException {
        Validator validator = new SupportedTypeValidator();
        expectUnsupportedType(validator, FailingSubclassSwitch.class);
        // an unrelated valid class still passes after the failure...
        validator.validate(ValidStructure.class);
        // ...and the invalid class keeps failing
        expectUnsupportedType(validator, FailingSubclassSwitch.class);
    }

    @Test(timeOut = 120000)
    public void testSupportedTypeValidatorParallelValidationsAreIsolated() throws Exception {
        // Parallel calls on a shared instance must not share mutable traversal state:
        // every call validates the same invalid class and must fail with the same
        // UnsupportedTypeException a single-threaded call produces.
        final SupportedTypeValidator validator = new SupportedTypeValidator();
        final int threadCount = 8;
        final int iterations = 5000;
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> unexpected = new AtomicReference<Throwable>();
        Thread[] threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; i++) {
            threads[i] = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        start.await();
                        for (int j = 0; j < iterations && unexpected.get() == null; j++) {
                            try {
                                validator.validate(FailingChain10.class);
                                unexpected.compareAndSet(null, new AssertionError(
                                        "validation of an invalid class succeeded on a reused validator"));
                            } catch (UnsupportedTypeException expected) {
                                // every call must fail the same way
                            } catch (Throwable t) {
                                unexpected.compareAndSet(null, t);
                            }
                        }
                    } catch (Throwable t) {
                        unexpected.compareAndSet(null, t);
                    }
                }
            });
            threads[i].start();
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        if (unexpected.get() != null) {
            fail("parallel validations on a shared SupportedTypeValidator interfered", unexpected.get());
        }
    }

    // ------------------------------------------------------------------
    // DuplicateFieldOrderIndexValidator
    // ------------------------------------------------------------------

    @Test
    public void testDuplicateFieldOrderIndexValidatorRepeatedSuccess() throws ValidationException {
        // before issue 19 a permanent orderIndexSet raised a false duplicate on the
        // second validation of the same valid class
        Validator validator = new DuplicateFieldOrderIndexValidator();
        validator.validate(ValidStructure.class);
        validator.validate(ValidStructure.class);
    }

    @Test
    public void testDuplicateFieldOrderIndexValidatorRepeatedFailure() throws ValidationException {
        Validator validator = new DuplicateFieldOrderIndexValidator();
        expectDuplicateIndex(validator, DuplicateFieldOrderIndex.class);
        expectDuplicateIndex(validator, DuplicateFieldOrderIndex.class);
    }

    @Test
    public void testDuplicateFieldOrderIndexValidatorFailureDoesNotPoisonLaterValidations() throws ValidationException {
        Validator validator = new DuplicateFieldOrderIndexValidator();
        expectDuplicateIndex(validator, DuplicateFieldOrderIndex.class);
        validator.validate(ValidStructure.class);
        expectDuplicateIndex(validator, DuplicateFieldOrderIndex.class);
    }

    // ------------------------------------------------------------------
    // OrderedFieldValidator
    // ------------------------------------------------------------------

    @Test
    public void testOrderedFieldValidatorRepeatedSuccess() throws ValidationException {
        Validator validator = new OrderedFieldValidator();
        validator.validate(ValidStructure.class);
        validator.validate(ValidStructure.class);
    }

    @Test
    public void testOrderedFieldValidatorRepeatedFailure() throws ValidationException {
        Validator validator = new OrderedFieldValidator();
        expectSetterNotFound(validator, MissingSetterStructure.class);
        expectSetterNotFound(validator, MissingSetterStructure.class);
    }

    @Test
    public void testOrderedFieldValidatorFailureDoesNotPoisonLaterValidations() throws ValidationException {
        Validator validator = new OrderedFieldValidator();
        expectSetterNotFound(validator, MissingSetterStructure.class);
        validator.validate(ValidStructure.class);
        expectSetterNotFound(validator, MissingSetterStructure.class);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static void expectUnsupportedType(Validator validator, Class clazz) throws ValidationException {
        try {
            validator.validate(clazz);
            fail("Expected UnsupportedTypeException for " + clazz.getName());
        } catch (UnsupportedTypeException expected) {
            // expected
        }
    }

    private static void expectDuplicateIndex(Validator validator, Class clazz) throws ValidationException {
        try {
            validator.validate(clazz);
            fail("Expected DuplicateFieldOrderIndexException for " + clazz.getName());
        } catch (DuplicateFieldOrderIndexException expected) {
            // expected
        }
    }

    private static void expectSetterNotFound(Validator validator, Class clazz) throws ValidationException {
        try {
            validator.validate(clazz);
            fail("Expected SetterNotFoundException for " + clazz.getName());
        } catch (SetterNotFoundException expected) {
            // expected
        }
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    public static class ValidStructure {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    /**
     * A structure switch whose subclass list fails validation: the failure happens
     * after the switch class itself has passed its field checks.
     */
    public static class FailingSubclassSwitch implements HasSubclass<FailingSubclassSwitch> {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        @Override
        public Class<? extends FailingSubclassSwitch> getSubclass() {
            return InvalidSubclass.class;
        }

        @Override
        public Collection<Class<? extends FailingSubclassSwitch>> getSubclasses() {
            return Collections.singletonList(InvalidSubclass.class);
        }
    }

    public static class InvalidSubclass extends FailingSubclassSwitch {
        @FieldOrder(index = 2)
        private float value;
    }

    /**
     * Nests {@link FailingSubclassSwitch} as an ordinary structure field.
     */
    public static class SwitchHolder {
        @FieldOrder(index = 1)
        private FailingSubclassSwitch nested;

        public FailingSubclassSwitch getNested() {
            return nested;
        }

        public void setNested(FailingSubclassSwitch nested) {
            this.nested = nested;
        }
    }

    public static class MissingSetterStructure {
        @FieldOrder(index = 1)
        private int id;

        public int getId() {
            return id;
        }
    }

    /**
     * A deep superclass chain ending in an invalid leaf: every validation call
     * recurses through the whole chain before failing, which makes concurrent calls
     * on a shared validator contend on the traversal state.
     */
    public static class FailingChain1 {
        @FieldOrder(index = 1)
        private float value;
    }

    public static class FailingChain2 extends FailingChain1 {
    }

    public static class FailingChain3 extends FailingChain2 {
    }

    public static class FailingChain4 extends FailingChain3 {
    }

    public static class FailingChain5 extends FailingChain4 {
    }

    public static class FailingChain6 extends FailingChain5 {
    }

    public static class FailingChain7 extends FailingChain6 {
    }

    public static class FailingChain8 extends FailingChain7 {
    }

    public static class FailingChain9 extends FailingChain8 {
    }

    public static class FailingChain10 extends FailingChain9 {
    }
}
