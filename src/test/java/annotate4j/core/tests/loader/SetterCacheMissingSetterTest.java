package annotate4j.core.tests.loader;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.CastException;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * A missing setter with the field setter cache (loader performance plan, task B.1): the
 * cache answers "there is no setter" from its entry from the second read on, and every
 * path that meets the answer must fail — or stay tolerant — exactly as the reflective
 * lookup of every single call did.
 * <ol>
 * <li>On the failure paths — a {@code String} field, a nested structure field, an array
 * field, a {@code Map} field the loader has to create, and the field copy of a class
 * switch — the same {@code FieldReadException} message with the genuine
 * {@code NoSuchMethodException} of the JDK as the cause: the same exception class and
 * the same message a direct reflective lookup throws for the missing setter, and thrown
 * by that lookup itself — the stack trace of the cause runs through
 * {@code Class.getMethod}.</li>
 * <li>On the tolerated path — a container that already holds data (issue 12) — the same
 * FINE line, with the same thrown exception, once per field read, and the container is
 * filled in place.</li>
 * <li>A number field without a setter fails at its point of use with the same
 * exception, which carries no cause.</li>
 * </ol>
 * All of this held before the cache; the tests pin it and the cache must not change it.
 * What makes the exception "genuine" is pinned with it, by three properties: the class
 * and the message are those of a direct lookup; the stack trace runs through
 * {@code Class.getMethod}, which an exception built by hand can not show however exact
 * its message; and the exception of every failure and of every FINE line is an object of
 * its own — one object kept and handed out again would pass the first two.
 *
 * @author Eugene Savin
 */
public class SetterCacheMissingSetterTest {

    private static final String LOADER_LOGGER = InputStreamLoader.class.getName();

    @Test
    public void testMissingStringSetterFailsWithTheReflectiveCause() throws Exception {
        byte[] data = "x\0".getBytes(StandardCharsets.ISO_8859_1);
        FieldReadException failure = failureOf(data, new StringWithoutSetter());
        Assert.assertEquals(failure.getMessage(), "Can not receive setter for "
                + StringWithoutSetter.class.getName() + " class, field name");
        assertReflectiveCause(failure, StringWithoutSetter.class, "setName", String.class);
        assertDistinctCauses(failure, failureOf(data, new StringWithoutSetter()));
    }

    /**
     * The nested instance is read first, then the setter of the field is looked for: the
     * failure names the outer class and the field, as before the cache.
     */
    @Test
    public void testMissingNestedStructureSetterFailsWithTheReflectiveCause() throws Exception {
        FieldReadException failure = failureOf(record(42), new NestedWithoutSetter());
        Assert.assertEquals(failure.getMessage(), "Can not call setter for "
                + NestedWithoutSetter.class.getName() + " class, field inner");
        assertReflectiveCause(failure, NestedWithoutSetter.class, "setInner", Inner.class);
        assertDistinctCauses(failure, failureOf(record(42), new NestedWithoutSetter()));
    }

    @Test
    public void testMissingArraySetterFailsWithTheReflectiveCause() throws Exception {
        FieldReadException failure = failureOf(record(7, 8), new ArrayWithoutSetter());
        Assert.assertEquals(failure.getMessage(), "Can not receive setter for "
                + ArrayWithoutSetter.class.getName() + " class, field codes");
        assertReflectiveCause(failure, ArrayWithoutSetter.class, "setCodes", int[].class);
        assertDistinctCauses(failure, failureOf(record(7, 8), new ArrayWithoutSetter()));
    }

    /**
     * The getter returns {@code null}, so the loader creates the map and needs the setter
     * to install it: the lookup fails before the first pair is read (issue 28).
     */
    @Test
    public void testMissingMapSetterFailsWithTheReflectiveCause() throws Exception {
        // one pair: a terminated String key and an int value
        byte[] data = "key\0".getBytes(StandardCharsets.ISO_8859_1);
        byte[] record = new byte[data.length + 4];
        System.arraycopy(data, 0, record, 0, data.length);
        record[data.length + 3] = 1;

        FieldReadException failure = failureOf(record, new MapWithoutSetter());
        Assert.assertEquals(failure.getMessage(), "The getter of container field pairs in class "
                + MapWithoutSetter.class.getName() + " returned null and the"
                + " field has no setter to install a new container: either pre-initialize"
                + " the field with a mutable container or add a setter");
        assertReflectiveCause(failure, MapWithoutSetter.class, "setPairs", Map.class);
        assertDistinctCauses(failure, failureOf(record, new MapWithoutSetter()));
    }

    /**
     * A class switch copies every ordered field of the whole hierarchy into the inheritor
     * through getter/setter pairs. The container field of the base class needs no setter
     * while it is read — it already holds a list — but the copy does: the switch fails
     * with the {@code CastException} of issue 12 and the reflective cause.
     */
    @Test
    public void testClassSwitchToAnInheritorWithoutASetterFailsWithTheReflectiveCause() throws Exception {
        // stream: one list element ("a"), then the selector of the root
        byte[] element = "a\0".getBytes(StandardCharsets.ISO_8859_1);
        byte[] data = new byte[element.length + 4];
        System.arraycopy(element, 0, data, 0, element.length);
        data[data.length - 1] = 1;

        CastException first = switchFailureOf(data);
        Assert.assertEquals(first.getMessage(), "Can not copy field items from "
                + SwitchRoot.class.getName() + " to " + SwitchChild.class.getName());
        assertReflectiveCause(first, SwitchChild.class, "setItems", List.class);
        CastException second = switchFailureOf(data);
        assertReflectiveCause(second, SwitchChild.class, "setItems", List.class);
        assertDistinctCauses(first, second);
    }

    /**
     * A number value can only be stored through a setter: the missing setter fails at the
     * point of use, with the exception that carries no cause.
     */
    @Test
    public void testMissingSetterOfANumberFieldFailsAtThePointOfUse() throws Exception {
        FieldReadException failure = failureOf(record(5), new NumberWithoutSetter());
        Assert.assertEquals(failure.getMessage(),
                "Can not invoke setter for field value: method not found");
        Assert.assertNull(failure.getCause(), "the exception of the point of use carries no cause");
    }

    /**
     * Issue 12: a container that already holds data is filled in place and needs no
     * setter. The missing setter is not silent either: one FINE line per field read —
     * one per load here — with the text and the thrown exception of the reflective lookup.
     */
    @Test
    public void testMissingSetterOfAContainerIsLoggedAtFineOncePerRead() throws Exception {
        Logger logger = Logger.getLogger(LOADER_LOGGER);
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = fineCollectingHandler(records);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        try {
            for (int i = 1; i <= 2; i++) {
                PreinitializedList structure = new PreinitializedList();
                Object result = new InputStreamLoader(
                        new ByteArrayInputStream("hello\0".getBytes(StandardCharsets.ISO_8859_1)), structure)
                        .load();
                Assert.assertSame(result, structure, "load " + i + " must succeed");
                Assert.assertEquals(structure.getItems(), List.of("hello"),
                        "load " + i + ": the pre-initialized container must be filled in place");
            }

            List<LogRecord> lines = missingSetterLines(records);
            Assert.assertEquals(lines.size(), 2,
                    "one FINE line per load: the read of a field without a setter is logged every time");
            for (LogRecord line : lines) {
                assertMissingSetterLine(line, PreinitializedList.class, "items", "setItems", List.class);
            }
            assertDistinctThrown(lines.get(0), lines.get(1));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    /**
     * The same inside one load tree: two nested instances of the class read the field
     * without the setter twice, so the FINE line is logged twice.
     */
    @Test
    public void testMissingSetterIsLoggedOncePerNestedInstanceOfOneLoadTree() throws Exception {
        Logger logger = Logger.getLogger(LOADER_LOGGER);
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = fineCollectingHandler(records);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        try {
            // stream: one element of the first nested list ("a"), one of the second ("bb")
            byte[] data = "a\0bb\0".getBytes(StandardCharsets.ISO_8859_1);
            Twice structure = new Twice();
            Object result = new InputStreamLoader(new ByteArrayInputStream(data), structure).load();

            Assert.assertSame(result, structure);
            Assert.assertEquals(structure.getFirst().getItems(), List.of("a"), "the first nested container");
            Assert.assertEquals(structure.getSecond().getItems(), List.of("bb"), "the second nested container");
            List<LogRecord> lines = missingSetterLines(records);
            Assert.assertEquals(lines.size(), 2,
                    "two nested instances read the field without the setter: two FINE lines");
            for (LogRecord line : lines) {
                assertMissingSetterLine(line, PreinitializedList.class, "items", "setItems", List.class);
            }
            assertDistinctThrown(lines.get(0), lines.get(1));
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    /**
     * The FINE line of issue 12: the level, the text naming the field and the class, and
     * the very exception the reflective lookup throws for the missing setter.
     */
    private static void assertMissingSetterLine(LogRecord line, Class<?> target, String fieldName,
                                                String setterName, Class<?>... parameterTypes) {
        Assert.assertEquals(line.getLevel(), Level.FINE, "the missing setter is logged at FINE");
        Assert.assertEquals(line.getMessage(), "Can not find setter for field " + fieldName
                + " in class " + target.getName(), "the text of the line");
        Assert.assertNotNull(line.getThrown(), "the line carries the thrown exception");
        Assert.assertEquals(line.getThrown().getClass(), NoSuchMethodException.class,
                "the thrown exception is the NoSuchMethodException of the lookup");
        Assert.assertEquals(line.getThrown().getMessage(),
                missingSetterMessage(target, setterName, parameterTypes),
                "the thrown exception has the message of the reflective lookup of the JDK");
        assertThrownByTheLookup(line.getThrown());
    }

    /**
     * The two FINE lines of two reads carry two distinct exception objects: the line of
     * every read logs the exception the lookup repeated for that read throws.
     */
    private static void assertDistinctThrown(LogRecord first, LogRecord second) {
        Assert.assertNotSame(first.getThrown(), second.getThrown(),
                "every read must log the exception of a lookup of its own, not one kept object");
    }

    /**
     * The two failures of two loads carry two distinct cause objects. The class and the
     * message of every cause are those of a direct lookup (asserted for each failure),
     * but an exception built once with that message and handed out on every failure
     * looks the same by class and message: only the identity tells it apart. The cache
     * answers "no setter" from the second call on; every failing path must still repeat
     * the lookup of the JDK for its own exception, exactly as before the cache.
     */
    private static void assertDistinctCauses(Throwable first, Throwable second) {
        Assert.assertNotSame(first.getCause(), second.getCause(),
                "every failing load must carry the exception of a lookup of its own, not one kept object");
    }

    private static List<LogRecord> missingSetterLines(List<LogRecord> records) {
        List<LogRecord> lines = new ArrayList<>();
        for (LogRecord record : records) {
            if (record.getMessage() != null && record.getMessage().startsWith("Can not find setter for field ")) {
                lines.add(record);
            }
        }
        return lines;
    }

    /**
     * The cause is the exception a direct reflective lookup of the JDK throws for the
     * missing setter: the same class and the same message.
     */
    private static void assertReflectiveCause(Throwable failure, Class<?> target, String setterName,
                                              Class<?>... parameterTypes) {
        Assert.assertNotNull(failure.getCause(), "the failure must carry the lookup exception as its cause");
        Assert.assertEquals(failure.getCause().getClass(), NoSuchMethodException.class,
                "the cause must be the NoSuchMethodException of the lookup");
        Assert.assertEquals(failure.getCause().getMessage(), missingSetterMessage(target, setterName, parameterTypes),
                "the cause must have the message of the reflective lookup");
        assertThrownByTheLookup(failure.getCause());
    }

    /**
     * The exception was thrown by the lookup of the JDK itself: its stack trace runs
     * through {@code Class.getMethod}, the method that raises the
     * {@code NoSuchMethodException} for a missing method. An exception built by hand with
     * the message of the JDK has the class and the message of the real one, and so does
     * one object built once and handed out again: the stack trace tells the exception of
     * the lookup apart from the first, the identity from the second.
     */
    private static void assertThrownByTheLookup(Throwable exception) {
        boolean thrownByTheLookup = false;
        for (StackTraceElement frame : exception.getStackTrace()) {
            if (frame.getMethodName().equals("getMethod") && frame.getClassName().endsWith("java.lang.Class")) {
                thrownByTheLookup = true;
                break;
            }
        }
        Assert.assertTrue(thrownByTheLookup,
                "the exception must be the one the lookup of the JDK raised: its stack trace must run"
                        + " through Class.getMethod, was " + Arrays.toString(exception.getStackTrace()));
    }

    /** The message of the exception a direct lookup of the missing setter throws in this JVM. */
    private static String missingSetterMessage(Class<?> target, String setterName, Class<?>... parameterTypes) {
        try {
            target.getMethod(setterName, parameterTypes);
        } catch (NoSuchMethodException e) {
            return e.getMessage();
        }
        throw new AssertionError("precondition: " + target.getName() + " must have no public " + setterName);
    }

    /**
     * Loads {@code instance} from {@code data} and returns the {@code FieldReadException}
     * of the load; fails when the load succeeds or ends with anything else.
     */
    private static FieldReadException failureOf(byte[] data, Object instance) {
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
        } catch (FieldReadException e) {
            return e;
        }
        throw new AssertionError("the load must fail: " + instance.getClass().getName());
    }

    /**
     * Loads a {@link SwitchRoot} from {@code data} and returns the {@code CastException}
     * of the load; fails when the load succeeds or ends with anything else.
     */
    private static CastException switchFailureOf(byte[] data) throws FieldReadException {
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), new SwitchRoot()).load();
        } catch (CastException e) {
            return e;
        }
        throw new AssertionError("the switch must fail: the container field has no setter to copy it with");
    }

    private static Handler fineCollectingHandler(List<LogRecord> records) {
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.FINE);
        return handler;
    }

    /** The big-endian ints of a record. */
    private static byte[] record(int... values) {
        byte[] data = new byte[4 * values.length];
        for (int i = 0; i < values.length; i++) {
            data[4 * i] = (byte) (values[i] >>> 24);
            data[4 * i + 1] = (byte) (values[i] >>> 16);
            data[4 * i + 2] = (byte) (values[i] >>> 8);
            data[4 * i + 3] = (byte) values[i];
        }
        return data;
    }

    /** A {@code String} field without a setter: the value is read, then the store fails. */
    public static class StringWithoutSetter {
        @FieldOrder(index = 1)
        private String name;

        public String getName() {
            return name;
        }
        // no setName
    }

    /** A nested structure field without a setter: the nested instance is read, then the store fails. */
    public static class NestedWithoutSetter {
        @FieldOrder(index = 1)
        private Inner inner;

        public Inner getInner() {
            return inner;
        }
        // no setInner
    }

    public static class Inner {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /** A sized array field without a setter. */
    public static class ArrayWithoutSetter {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private int[] codes;

        public int[] getCodes() {
            return codes;
        }
        // no setCodes
    }

    /** A {@code Map} field that is not pre-initialized and has no setter: the loader can not install the map it creates. */
    public static class MapWithoutSetter {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, Integer> pairs;

        public Map<String, Integer> getPairs() {
            return pairs;
        }
        // no setPairs
    }

    /** A number field without a setter. */
    public static class NumberWithoutSetter {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }
        // no setValue
    }

    /** A pre-initialized container without a setter: legal (issue 12), the loader fills it in place. */
    public static class PreinitializedList {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<String> items = new ArrayList<>();

        public List<String> getItems() {
            return items;
        }
        // no setItems
    }

    /** Two nested instances of the class without the setter, read by one load. */
    public static class Twice {
        @FieldOrder(index = 1)
        private PreinitializedList first;
        @FieldOrder(index = 2)
        private PreinitializedList second;

        public PreinitializedList getFirst() {
            return first;
        }

        public void setFirst(PreinitializedList first) {
            this.first = first;
        }

        public PreinitializedList getSecond() {
            return second;
        }

        public void setSecond(PreinitializedList second) {
            this.second = second;
        }
    }

    /** A switchable structure whose only ordered field is a pre-initialized list without a setter. */
    public static class SwitchBase {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<String> items = new ArrayList<>();

        public List<String> getItems() {
            return items;
        }
        // no setItems: the field can be read in place, but not copied into an inheritor
    }

    public static class SwitchRoot extends SwitchBase implements HasSubclass<SwitchRoot> {
        @FieldOrder(index = 2)
        private int selector;

        public int getSelector() {
            return selector;
        }

        public void setSelector(int selector) {
            this.selector = selector;
        }

        @Override
        public Class<? extends SwitchRoot> getSubclass() {
            return SwitchChild.class;
        }

        @Override
        public Collection<Class<? extends SwitchRoot>> getSubclasses() {
            return List.of(SwitchChild.class);
        }
    }

    /** The inheritor: it inherits the list without a setter, so the field copy of the switch fails. */
    public static class SwitchChild extends SwitchRoot {
        @FieldOrder(index = 3)
        private int own;

        public int getOwn() {
            return own;
        }

        public void setOwn(int own) {
            this.own = own;
        }
    }
}
