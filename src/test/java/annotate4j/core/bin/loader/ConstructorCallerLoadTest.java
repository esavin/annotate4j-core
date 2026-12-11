package annotate4j.core.bin.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.Arrays;

/**
 * The caller of {@code Constructor.newInstance} on the load path is
 * {@code GenericLoader.readNestedClassInstance} (loader performance plan, task B.3, code
 * review). {@code MemberCache} resolves the {@code Constructor} of a class and never
 * calls {@code newInstance}, because the access check of
 * {@code Constructor.newInstance} is made against the caller.
 * {@code PackagePrivateConstructorLoadTest} pins that caller by accessibility — the
 * package-private no-argument constructor of a nested structure of this package is
 * invocable from the loader and from no class of another package —, which a call moved
 * into any other class of this package does not disturb: between those the call makes no
 * difference today. This test pins the caller by name instead, as
 * {@code PackagePrivateConstructorSwitchTest} does for the class switcher.
 *
 * <p>The constructor of the nested structure throws, and on the stack trace of its
 * exception — at the bottom of the cause chain of the failed load — the frame below
 * {@code Constructor.newInstance} is {@code GenericLoader.readNestedClassInstance}. A
 * call moved into any other class, of this package or of another one, fails there. The
 * constructor is public, so that the accessibility plays no part: only the name of the
 * caller decides.
 *
 * <p>The frames of the reflection machinery of the JDK that a JVM shows below
 * {@code Constructor.newInstance} are not looked at. Measured on JDK 21 and on JDK 25:
 * the frame right below {@code Constructor.newInstance} is
 * {@code GenericLoader.readNestedClassInstance}.
 *
 * @author Eugene Savin
 */
public class ConstructorCallerLoadTest {

    /** The message of the exception the constructor of the nested structure throws. */
    private static final String CONSTRUCTOR_FAILURE = "constructor failure";

    /**
     * One load of a structure whose nested structure has a constructor that throws: the
     * load fails with the {@code FieldReadException} of the failed instantiation, and
     * the exception of the constructor is at the bottom of the cause chain. Its stack
     * trace names the caller of {@code Constructor.newInstance} — the class the access
     * check is made against —, and it has to be {@code GenericLoader}, in
     * {@code readNestedClassInstance}: the frame below {@code Constructor.newInstance}.
     */
    @Test
    public void testTheNestedStructureIsInstantiatedByTheLoaderItself() throws Exception {
        Assert.assertTrue(Modifier.isPublic(ThrowingNested.class.getDeclaredConstructor().getModifiers()),
                "precondition: the constructor of the nested structure is public — the accessibility plays no part here");

        FieldReadException failure = failureOf(record(), new Root());
        Assert.assertEquals(failure.getMessage(),
                "Can not instantiate new instance of " + ThrowingNested.class.getName() + " class",
                "the load reports the failed instantiation as it is");
        Assert.assertEquals(failure.getCause().getClass(), InvocationTargetException.class,
                "the cause: the constructor itself threw");
        Throwable thrownByTheConstructor = failure.getCause().getCause();
        Assert.assertEquals(thrownByTheConstructor.getClass(), IllegalStateException.class,
                "the exception of the constructor must be at the bottom, was: " + thrownByTheConstructor);
        Assert.assertEquals(thrownByTheConstructor.getMessage(), CONSTRUCTOR_FAILURE,
                "the message of the exception of the constructor");
        assertInstantiatedByTheLoader(thrownByTheConstructor);
    }

    /**
     * The exception was thrown inside the constructor, so its stack trace runs through
     * {@code Constructor.newInstance}; the frame below it is the class and the method
     * that called it — the JVM checks the access against exactly that class. It has to
     * be {@code GenericLoader.readNestedClassInstance}. The frames of the reflection
     * machinery of the JDK that a JVM shows below {@code Constructor.newInstance} are not
     * looked at, and the caller is the first frame below it that does not belong to that
     * machinery, so that the test reads the same on a JVM that shows one more of them
     * there.
     */
    private static void assertInstantiatedByTheLoader(Throwable thrownByTheConstructor) {
        StackTraceElement[] trace = thrownByTheConstructor.getStackTrace();
        int caller = -1;
        for (int i = 0; i + 1 < trace.length; i++) {
            StackTraceElement frame = trace[i];
            if (frame.getClassName().equals(Constructor.class.getName())
                    && frame.getMethodName().equals("newInstance")) {
                caller = i + 1;
                break;
            }
        }
        Assert.assertTrue(caller >= 0,
                "the stack trace must run through Constructor.newInstance, was " + Arrays.toString(trace));
        while (caller + 1 < trace.length && isOfTheReflectionOfTheJdk(trace[caller])) {
            caller++;
        }
        Assert.assertEquals(trace[caller].getClassName(), GenericLoader.class.getName(),
                "the frame below Constructor.newInstance must be the loader:"
                        + " Constructor.newInstance checks access against its caller, was " + Arrays.toString(trace));
        Assert.assertEquals(trace[caller].getMethodName(), "readNestedClassInstance",
                "and the method of the call, was " + Arrays.toString(trace));
    }

    private static boolean isOfTheReflectionOfTheJdk(StackTraceElement frame) {
        return frame.getClassName().startsWith("java.lang.reflect.")
                || frame.getClassName().startsWith("jdk.internal.reflect.");
    }

    /**
     * Loads {@code instance} from {@code data} and returns the
     * {@code FieldReadException} of the load; fails when the load succeeds or ends with
     * anything else.
     */
    private static FieldReadException failureOf(byte[] data, Object instance) throws IOException {
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
        } catch (FieldReadException e) {
            return e;
        }
        throw new AssertionError("the load must fail: the constructor of the nested structure throws");
    }

    /** The stream of {@link Root}: the number of the nested structure, which is never reached. */
    private static byte[] record() throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(1);
        return buf.toByteArray();
    }

    /** The root: one nested structure field, of the class whose constructor throws. */
    public static class Root {
        @FieldOrder(index = 1)
        private ThrowingNested nested;

        public ThrowingNested getNested() {
            return nested;
        }

        public void setNested(ThrowingNested nested) {
            this.nested = nested;
        }
    }

    /** The nested structure: its public no-argument constructor throws, so the load fails before the first byte is read. */
    public static class ThrowingNested {
        @FieldOrder(index = 1)
        private int value;

        public ThrowingNested() {
            throw new IllegalStateException(CONSTRUCTOR_FAILURE);
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }
}
