package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.utils.ReflectionHelper;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * A missing getter with the getter cache of the dumper (loader performance plan, task
 * B.4): the cache answers "there is no getter" from its entry from the second dump on,
 * and every path that meets the answer must fail exactly as the reflective lookup of
 * every single dump did.
 * <ol>
 * <li>On every failure path of the dumper — the fifteen sites of
 * {@code OutputStreamBuilder} that resolve the getter of a field by its {@code Field}:
 * the writers of a {@code byte}, a {@code short}, an {@code int}, a {@code long}, a
 * boxed number and a {@code String}; of a {@code byte}[], {@code short}[],
 * {@code int}[], {@code long}[], {@code String}[] and object array; of a list and a map;
 * the size check of a sized container; and the writer of a nested structure — the same
 * {@code FieldWriteException} message with the genuine {@code NoSuchMethodException}
 * of the JDK as the cause: the same exception class and the same message a direct
 * reflective lookup throws for the missing getter, and thrown by that lookup itself —
 * the stack trace of the cause runs through {@code Class.getMethod}.</li>
 * </ol>
 * The lookups of a counter field by its name are not among those sites and do not go
 * through the cache; their failure is not the subject of this test.
 * All of this held before the cache; the tests pin it and the cache must not change it.
 * What makes the exception "genuine" is pinned with it, by three properties: the class
 * and the message are those of a direct lookup; the stack trace runs through
 * {@code Class.getMethod}, which an exception built by hand can not show however exact
 * its message; and the exception of every failure is an object of its own — one object
 * kept and handed out again would pass the first two.
 *
 * @author Eugene Savin
 */
public class GetterCacheMissingGetterTest {

    /**
     * Every failure path of the dumper, each with a structure of its own that has no
     * getter for its single field.
     */
    @DataProvider(name = "sites")
    public Object[][] sites() {
        return new Object[][]{
                {"writeByte", NoByteGetter.class},
                {"writeShort", NoShortGetter.class},
                {"writeLong", NoLongGetter.class},
                {"writeInt", NoIntGetter.class},
                {"writeInt, a boxed field", NoBoxedGetter.class},
                {"writeString", NoStringGetter.class},
                {"checkContainerSize, a sized list", NoSizedListGetter.class},
                {"writeList", NoListGetter.class},
                {"writeMap", NoMapGetter.class},
                {"writeObjectArray", NoObjectArrayGetter.class},
                {"writeStringArray", NoStringArrayGetter.class},
                {"writeByteArray", NoByteArrayGetter.class},
                {"writeShortArray", NoShortArrayGetter.class},
                {"writeIntArray", NoIntArrayGetter.class},
                {"writeLongArray", NoLongArrayGetter.class},
                {"writeClassInstance", NoNestedGetter.class}};
    }

    @Test(dataProvider = "sites")
    public void testAMissingGetterFailsWithTheReflectiveCause(String site, Class<?> structure) throws Exception {
        Object instance = structure.getDeclaredConstructor().newInstance();
        FieldWriteException first = failureOf(instance);
        Assert.assertEquals(first.getMessage(), "Cannot find getter for value in class " + structure.getName(),
                site + ": the message");
        assertReflectiveCause(first, structure, site);
        assertDistinctCauses(first, failureOf(instance), site);
    }

    /**
     * The two failures of two dumps carry two distinct cause objects. The class and the
     * message of every cause are those of a direct lookup (asserted for each failure),
     * but an exception built once with that message and handed out on every failure
     * looks the same by class and message: only the identity tells it apart. The cache
     * answers "no getter" from the second call on; every failing path must still repeat
     * the lookup of the JDK for its own exception, exactly as before the cache.
     */
    private static void assertDistinctCauses(Throwable first, Throwable second, String site) {
        Assert.assertNotSame(first.getCause(), second.getCause(),
                site + ": every failing dump must carry the exception of a lookup of its own, not one kept object");
    }

    /**
     * The cause is the exception a direct reflective lookup of the JDK throws for the
     * missing getter: the same class and the same message.
     */
    private static void assertReflectiveCause(Throwable failure, Class<?> target, String site) {
        Assert.assertNotNull(failure.getCause(), site + ": the failure must carry the lookup exception as its cause");
        Assert.assertEquals(failure.getCause().getClass(), NoSuchMethodException.class,
                site + ": the cause must be the NoSuchMethodException of the lookup");
        Assert.assertEquals(failure.getCause().getMessage(), missingGetterMessage(target, "value"),
                site + ": the cause must have the message of the reflective lookup");
        assertThrownByTheLookup(failure.getCause(), site);
    }

    /**
     * The exception was thrown by the lookup of the JDK itself: its stack trace runs
     * through {@code Class.getMethod}, the method that raises the
     * {@code NoSuchMethodException} for a missing method. An exception built by hand with
     * the message of the JDK has the class and the message of the real one, and so does
     * one object built once and handed out again: the stack trace tells the exception of
     * the lookup apart from the first, the identity from the second.
     */
    private static void assertThrownByTheLookup(Throwable exception, String site) {
        boolean thrownByTheLookup = false;
        for (StackTraceElement frame : exception.getStackTrace()) {
            if (frame.getMethodName().equals("getMethod") && frame.getClassName().equals("java.lang.Class")) {
                thrownByTheLookup = true;
                break;
            }
        }
        Assert.assertTrue(thrownByTheLookup,
                site + ": the exception must be the one the lookup of the JDK raised: its stack trace must run"
                        + " through Class.getMethod, was " + Arrays.toString(exception.getStackTrace()));
    }

    /** The message of the exception a direct lookup of the missing getter throws in this JVM. */
    private static String missingGetterMessage(Class<?> target, String fieldName) {
        try {
            ReflectionHelper.getGetter(target, fieldName);
        } catch (NoSuchMethodException e) {
            return e.getMessage();
        }
        throw new AssertionError("precondition: " + target.getName() + " must have no getter for '" + fieldName + "'");
    }

    /**
     * Dumps {@code instance} and returns the {@code FieldWriteException} of the dump;
     * fails when the dump succeeds or ends with anything else.
     */
    private static FieldWriteException failureOf(Object instance) {
        try {
            new OutputStreamBuilder(new ByteArrayOutputStream()).dump(instance);
        } catch (FieldWriteException e) {
            return e;
        }
        throw new AssertionError("the dump must fail: " + instance.getClass().getName());
    }

    /** The nested type of the structure without a getter for its nested structure field; it is never reached. */
    public static class Unreached {
        @FieldOrder(index = 1)
        private int value;
    }

    /** A {@code byte} field without a getter: the failure path of {@code writeByte}. */
    public static class NoByteGetter {
        @FieldOrder(index = 1)
        private byte value;
    }

    /** A {@code short} field without a getter: the failure path of {@code writeShort}. */
    public static class NoShortGetter {
        @FieldOrder(index = 1)
        private short value;
    }

    /** A {@code long} field without a getter: the failure path of {@code writeLong}. */
    public static class NoLongGetter {
        @FieldOrder(index = 1)
        private long value;
    }

    /** An {@code int} field without a getter: the failure path of {@code writeInt}. */
    public static class NoIntGetter {
        @FieldOrder(index = 1)
        private int value;
    }

    /** A boxed {@code Integer} field without a getter: the failure path of {@code writeInt} for a boxed field. */
    public static class NoBoxedGetter {
        @FieldOrder(index = 1)
        private Integer value;
    }

    /** A {@code String} field without a getter: the failure path of {@code writeString}. */
    public static class NoStringGetter {
        @FieldOrder(index = 1)
        private String value;
    }

    /** A sized list without a getter: the failure path of {@code checkContainerSize}, before the writer runs. */
    public static class NoSizedListGetter {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Integer> value;
    }

    /** A list without a declared size and without a getter: the failure path of {@code writeList}. */
    public static class NoListGetter {
        @FieldOrder(index = 1)
        private List<Integer> value;
    }

    /** A map without a getter: the failure path of {@code writeMap}. */
    public static class NoMapGetter {
        @FieldOrder(index = 1)
        private Map<String, Integer> value;
    }

    /** An object array without a getter: the failure path of {@code writeObjectArray}. */
    public static class NoObjectArrayGetter {
        @FieldOrder(index = 1)
        private Long[] value;
    }

    /** A {@code String} array without a getter: the failure path of {@code writeStringArray}. */
    public static class NoStringArrayGetter {
        @FieldOrder(index = 1)
        private String[] value;
    }

    /** A {@code byte} array without a getter: the failure path of {@code writeByteArray}. */
    public static class NoByteArrayGetter {
        @FieldOrder(index = 1)
        private byte[] value;
    }

    /** A {@code short} array without a getter: the failure path of {@code writeShortArray}. */
    public static class NoShortArrayGetter {
        @FieldOrder(index = 1)
        private short[] value;
    }

    /** An {@code int} array without a getter: the failure path of {@code writeIntArray}. */
    public static class NoIntArrayGetter {
        @FieldOrder(index = 1)
        private int[] value;
    }

    /** A {@code long} array without a getter: the failure path of {@code writeLongArray}. */
    public static class NoLongArrayGetter {
        @FieldOrder(index = 1)
        private long[] value;
    }

    /** A nested structure field without a getter: the failure path of {@code writeClassInstance}. */
    public static class NoNestedGetter {
        @FieldOrder(index = 1)
        private Unreached value;
    }
}
