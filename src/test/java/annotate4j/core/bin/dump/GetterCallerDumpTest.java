package annotate4j.core.bin.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * The caller of {@code Method.invoke} on the dump path is {@code OutputStreamBuilder}
 * itself, at every one of the fifteen sites that read a value through the getter of a
 * field (loader performance plan, task B.4, code review). {@code MemberCache} returns the
 * {@code Method} and never invokes it, because the access check of {@code Method.invoke}
 * is made against the caller. {@code PackagePrivateGetterDumpTest} pins that caller by
 * accessibility — a public getter of a package-private class of this package is
 * invocable from the dumper and from no class of another package —, which a call moved
 * into any other class of this package does not disturb: between those the call makes no
 * difference today. This test pins the caller by name instead.
 *
 * <p>The getter of the structure throws, and on the stack trace of its exception — at
 * the bottom of the cause chain of the failed dump — the frame below
 * {@code Method.invoke} belongs to {@code OutputStreamBuilder}, to the method that holds
 * the call. Every site has a row of its own with a field of the kind that reaches it, so
 * that a call moved away names itself:
 * the writers of a {@code byte}, a {@code short}, an {@code int}, a boxed {@code Integer}
 * and a {@code long}; of a {@code String}; of a list, a map, an object array, a
 * {@code String} array and a {@code byte}, {@code short}, {@code int} and {@code long}
 * array; the writer of a nested structure; and {@code checkContainerSize}, which reads
 * the value of a sized container before its writer does. The containers but the last one
 * are until-EOF containers, for which the size check asks nothing: their writer is the
 * first to invoke the getter. The method is asserted beside the class, so that each row
 * proves the site it names.
 *
 * <p>The frames of the reflection machinery of the JDK that a JVM shows between
 * {@code Method.invoke} and the caller are not looked at. Measured on JDK 21 and on JDK
 * 25: the frame right below {@code Method.invoke} is the site itself.
 *
 * @author Eugene Savin
 */
public class GetterCallerDumpTest {

    /** The message of the exception every getter of the fixtures throws. */
    private static final String GETTER_FAILURE = "getter failure";

    /**
     * Every site that invokes the getter of a field, each with a structure of its own
     * whose single field is of the kind that reaches the site and whose getter throws.
     */
    @DataProvider(name = "sites")
    public Object[][] sites() {
        return new Object[][]{
                {"writeByte", ByteField.class},
                {"writeShort", ShortField.class},
                {"writeInt", IntField.class},
                {"writeInt", BoxedField.class},
                {"writeLong", LongField.class},
                {"writeString", StringField.class},
                {"checkContainerSize", SizedListField.class},
                {"writeList", ListField.class},
                {"writeMap", MapField.class},
                {"writeObjectArray", ObjectArrayField.class},
                {"writeStringArray", StringArrayField.class},
                {"writeByteArray", ByteArrayField.class},
                {"writeShortArray", ShortArrayField.class},
                {"writeIntArray", IntArrayField.class},
                {"writeLongArray", LongArrayField.class},
                {"writeClassInstance", NestedField.class}};
    }

    /**
     * One dump per site: the getter throws, the dump fails with the
     * {@code FieldWriteException} that wraps the {@code InvocationTargetException}, and
     * the exception of the getter is at the bottom of the cause chain. Its stack trace
     * names the caller of {@code Method.invoke} — the class the access check is made
     * against —, and it has to be {@code OutputStreamBuilder}, in the method of the site.
     * A call moved into any other class, of this package or of another one, fails here.
     */
    @Test(dataProvider = "sites")
    public void testTheGetterIsInvokedByTheDumperItself(String site, Class<?> structure) throws Exception {
        Object instance = structure.getDeclaredConstructor().newInstance();
        FieldWriteException failure = failureOf(instance);
        Assert.assertEquals(failure.getMessage(),
                "Getter of value in class " + structure.getName() + " threw an exception",
                site + ": the dump reports the exception of the getter as it is");
        Assert.assertEquals(failure.getCause().getClass(), InvocationTargetException.class,
                site + ": the cause is the InvocationTargetException of the invocation");
        Throwable thrownByTheGetter = failure.getCause().getCause();
        Assert.assertEquals(thrownByTheGetter.getClass(), IllegalStateException.class,
                site + ": the exception of the getter must be at the bottom, was: " + thrownByTheGetter);
        Assert.assertEquals(thrownByTheGetter.getMessage(), GETTER_FAILURE,
                site + ": the message of the exception of the getter");
        assertInvokedByTheDumper(thrownByTheGetter, site);
    }

    /**
     * The exception was thrown inside the getter, so its stack trace runs through
     * {@code Method.invoke}; the frame below it is the class and the method that called
     * it — the JVM checks the access against exactly that class. It has to be
     * {@code OutputStreamBuilder}, in the method of the site. The frames of the
     * reflection machinery of the JDK that a JVM shows below {@code Method.invoke} are
     * not looked at, and the caller is the first frame below it that does not belong to
     * that machinery, so that the test reads the same on a JVM that shows one more of
     * them there.
     */
    private static void assertInvokedByTheDumper(Throwable thrownByTheGetter, String site) {
        StackTraceElement[] trace = thrownByTheGetter.getStackTrace();
        int caller = -1;
        for (int i = 0; i + 1 < trace.length; i++) {
            StackTraceElement frame = trace[i];
            if (frame.getClassName().equals(Method.class.getName()) && frame.getMethodName().equals("invoke")) {
                caller = i + 1;
                break;
            }
        }
        Assert.assertTrue(caller >= 0,
                site + ": the stack trace must run through Method.invoke, was " + Arrays.toString(trace));
        while (caller + 1 < trace.length && isOfTheReflectionOfTheJdk(trace[caller])) {
            caller++;
        }
        Assert.assertEquals(trace[caller].getClassName(), OutputStreamBuilder.class.getName(),
                site + ": the frame below Method.invoke must be the dumper:"
                        + " Method.invoke checks access against its caller, was " + Arrays.toString(trace));
        Assert.assertEquals(trace[caller].getMethodName(), site,
                site + ": and the method of the call, was " + Arrays.toString(trace));
    }

    private static boolean isOfTheReflectionOfTheJdk(StackTraceElement frame) {
        return frame.getClassName().startsWith("java.lang.reflect.")
                || frame.getClassName().startsWith("jdk.internal.reflect.");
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
        throw new AssertionError("the dump must fail: the getter of "
                + instance.getClass().getName() + " throws");
    }

    /** The nested type of the structure whose nested structure field is read; it is never reached. */
    public static class Unreached {
        @FieldOrder(index = 1)
        private int value = 1;

        public int getValue() {
            return value;
        }
    }

    /** A {@code byte} field whose getter throws: the invocation of {@code writeByte}. */
    public static class ByteField {
        @FieldOrder(index = 1)
        private byte value = 1;

        public byte getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** A {@code short} field whose getter throws: the invocation of {@code writeShort}. */
    public static class ShortField {
        @FieldOrder(index = 1)
        private short value = 2;

        public short getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An {@code int} field whose getter throws: the invocation of {@code writeInt}. */
    public static class IntField {
        @FieldOrder(index = 1)
        private int value = 3;

        public int getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** A boxed {@code Integer} field whose getter throws: the invocation of {@code writeInt} for a boxed field. */
    public static class BoxedField {
        @FieldOrder(index = 1)
        private Integer value = 4;

        public Integer getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** A {@code long} field whose getter throws: the invocation of {@code writeLong}. */
    public static class LongField {
        @FieldOrder(index = 1)
        private long value = 5;

        public long getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** A terminated {@code String} field whose getter throws: the invocation of {@code writeString}. */
    public static class StringField {
        @FieldOrder(index = 1)
        private String value = "tag";

        public String getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** A sized list whose getter throws: the invocation of {@code checkContainerSize}, before the writer runs. */
    public static class SizedListField {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Integer> value = List.of(6);

        public List<Integer> getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF list whose getter throws: the size check asks nothing, so the invocation is that of {@code writeList}. */
    public static class ListField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> value = List.of(7);

        public List<Integer> getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF map whose getter throws: the invocation of {@code writeMap}. */
    public static class MapField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private Map<String, Integer> value = Map.of("key", 8);

        public Map<String, Integer> getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF object array whose getter throws: the invocation of {@code writeObjectArray}. */
    public static class ObjectArrayField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private Long[] value = {9L};

        public Long[] getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF {@code String} array whose getter throws: the invocation of {@code writeStringArray}. */
    public static class StringArrayField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private String[] value = {"a"};

        public String[] getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF {@code byte} array whose getter throws: the invocation of {@code writeByteArray}. */
    public static class ByteArrayField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private byte[] value = {10};

        public byte[] getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF {@code short} array whose getter throws: the invocation of {@code writeShortArray}. */
    public static class ShortArrayField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private short[] value = {11};

        public short[] getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF {@code int} array whose getter throws: the invocation of {@code writeIntArray}. */
    public static class IntArrayField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private int[] value = {12};

        public int[] getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** An until-EOF {@code long} array whose getter throws: the invocation of {@code writeLongArray}. */
    public static class LongArrayField {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private long[] value = {13L};

        public long[] getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }

    /** A nested structure field whose getter throws: the invocation of {@code writeClassInstance}. */
    public static class NestedField {
        @FieldOrder(index = 1)
        private Unreached value = new Unreached();

        public Unreached getValue() {
            throw new IllegalStateException(GETTER_FAILURE);
        }
    }
}
