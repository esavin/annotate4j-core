package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * A load re-entered on the same loader with the field setter cache (loader performance
 * plan, task B.4, code review): the setter sites of the analysis that found
 * {@code GetterCacheReentrantDumpTest} on the dump side. {@code MemberCache.setter}
 * rejects a {@code Field} whose declaring class is not an ancestor of the runtime class
 * of the instance before the cache is touched — a rule of lifetime of the cache, which
 * keeps it.
 *
 * <p>On every path of the library the field is one of the ordered fields of the instance
 * the loader held when {@code load()} began, and the instance does not change before
 * {@code load()} returns: a nested structure and the inheritor of a class switch are
 * loaded by clones, each with its own instance and its own fields. Measured on the base
 * of stage B ({@code 1a6c8a2}) and with the cache alike, a class switch inside a
 * structure and a public {@code load(inheritor, parent)} between two loads give the same
 * result. The pair can be rejected only when {@code load} is re-entered on the same
 * loader in the middle of a structure: a subclass overrides the container entry hook
 * {@code GenericLoader.readContainerEntry(Class, Field)} and loads the element it
 * created with {@code load(element, null)} on {@code this} instead of leaving it to
 * {@code readClassInstance(Class)} and a clone. {@code load} replaces {@code instance},
 * and the fields of the outer structure that remain to be read are then asked for the
 * element.
 *
 * <p>That is a misuse of the hook — the objects are wrong either way —, but before the
 * cache every site looked the setter up by name against whatever instance the loader
 * held, and the cache must not change what comes of it: with the rejection of the cache
 * escaping, an unchecked {@code IllegalArgumentException} took the place of the managed
 * exception and of the FINE line of issue 12. The call sites answer with the lookup by
 * name, uncached. The answers of the base, measured there with the structures of this
 * test, are pinned:
 * <ol>
 * <li>{@code readField}, a number field: the FINE line of issue 12 for the field, with
 * the thrown exception of the lookup, once per load — and the load fails at the point
 * of use with {@code Can not invoke setter for field tail: method not found}, an
 * exception that carries no cause.</li>
 * <li>{@code setterOf}, through {@code readString}, {@code readClassInstance(Field)} and
 * {@code readArray}: the same {@code FieldReadException} a missing setter causes, with
 * the genuine {@code NoSuchMethodException} of the JDK — thrown by the lookup by name
 * against the element class — as the cause, and the FINE line of {@code readField}
 * before it.</li>
 * <li>An element class with a setter of the same name: the lookup finds it, the value of
 * the outer field is stored in the element, and the load succeeds as it did.</li>
 * </ol>
 * {@code CastHelperImpl.cast} is not among the sites: it can meet no rejected pair — the
 * inheritor is an instance of the class of the parent object, which is checked before
 * anything is looked up, and the fields are those of the hierarchy of the parent —, as
 * its Javadoc states.
 *
 * @author Eugene Savin
 */
public class SetterCacheReentrantLoadTest {

    private static final String LOADER_LOGGER = InputStreamLoader.class.getName();

    /**
     * The number field of the outer structure: {@code readField} asks the cache for the
     * setter of every field before the value is read, so the rejection comes there
     * first. The setter is missing on the element class, which is tolerated for the
     * lookup — the FINE line of issue 12 — and fails at the point of use, where a
     * number value can only be stored through a setter.
     */
    @Test
    public void testANumberFieldIsAnsweredByTheLookupByName() throws Exception {
        Logger logger = Logger.getLogger(LOADER_LOGGER);
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = fineCollectingHandler(records);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        try {
            FieldReadException first = failureOf(ints(7, 5), new NumberTail(), Element.class);
            Assert.assertEquals(first.getMessage(), "Can not invoke setter for field tail: method not found",
                    "the failure at the point of use, as for a setter the lookup by name does not find");
            Assert.assertNull(first.getCause(), "the exception of the point of use carries no cause");

            FieldReadException second = failureOf(ints(7, 5), new NumberTail(), Element.class);
            Assert.assertEquals(second.getMessage(), first.getMessage(), "every load fails alike");

            List<LogRecord> lines = missingSetterLines(records);
            Assert.assertEquals(lines.size(), 2, "one FINE line per load: the read of the field is logged every time");
            for (LogRecord line : lines) {
                assertMissingSetterLine(line, Element.class, "tail", "setTail", int.class);
            }
            Assert.assertNotSame(lines.get(0).getThrown(), lines.get(1).getThrown(),
                    "every read must log the exception of a lookup of its own, not one kept object");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    /**
     * Every site that asks {@code setterOf} after the value was read. The nested
     * structure is read first — by a clone, with the fields of its own class —, then the
     * setter of the field is looked for.
     */
    @Test(dataProvider = "sites")
    public void testAValueReadForTheOuterStructureIsAnsweredByTheLookupByName(String site, Class<?> structure,
            byte[] fieldBytes, String fieldName, String setterName, Class<?> parameterType,
            String messageStart) throws Exception {
        Logger logger = Logger.getLogger(LOADER_LOGGER);
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = fineCollectingHandler(records);
        logger.addHandler(handler);
        logger.setLevel(Level.FINE);
        try {
            byte[] data = concat(ints(7), fieldBytes);
            FieldReadException first = failureOf(data, structure.getDeclaredConstructor().newInstance(), Element.class);
            Assert.assertEquals(first.getMessage(), messageStart + Element.class.getName() + " class, field " + fieldName,
                    site + ": the message names the element class, the class of the instance the loader holds now");
            assertReflectiveCause(first, Element.class, setterName, parameterType, site);

            FieldReadException second = failureOf(data, structure.getDeclaredConstructor().newInstance(), Element.class);
            Assert.assertEquals(second.getMessage(), first.getMessage(), site + ": every load fails alike");
            Assert.assertNotSame(first.getCause(), second.getCause(),
                    site + ": every failing load must carry the exception of a lookup of its own, not one kept object");

            List<LogRecord> lines = missingSetterLines(records);
            Assert.assertEquals(lines.size(), 2, site + ": one FINE line per load, from readField before the value is read");
            for (LogRecord line : lines) {
                assertMissingSetterLine(line, Element.class, fieldName, setterName, parameterType);
            }
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    /**
     * The reads that store a value through {@code setterOf}, each with an outer
     * structure of its own whose field after the list the element class has no setter
     * for, and the bytes of that field: a terminated {@code String} for
     * {@code readString}, the number of a nested structure for
     * {@code readClassInstance(Field)}, and two numbers of a sized array for
     * {@code readArray}.
     */
    @DataProvider(name = "sites")
    public Object[][] sites() throws Exception {
        return new Object[][]{
                {"readString", StringTail.class, "ab\0".getBytes(StandardCharsets.ISO_8859_1),
                        "name", "setName", String.class, "Can not receive setter for "},
                {"readClassInstance(Field)", NestedTail.class, ints(42),
                        "point", "setPoint", Point.class, "Can not call setter for "},
                {"readArray", ArrayTail.class, ints(1, 2),
                        "codes", "setCodes", int[].class, "Can not receive setter for "}};
    }

    /**
     * The element class has a setter of the same name: the lookup by name finds it, and
     * the loader stores the number it read for the outer field in the element. The load
     * succeeds, as it did before the cache, and returns the element — the instance the
     * loader holds when the outer {@code load()} ends.
     */
    @Test
    public void testASetterOfTheSameNameOfTheElementClassIsInvokedAsBeforeTheCache() throws Exception {
        NumberTail holder = new NumberTail();
        // the element: its number (7) and its own tail (1); then the tail of the outer structure (5)
        Object result = new ReenteringLoader(ints(7, 1, 5), holder, ElementWithTail.class).load();

        Assert.assertEquals(result.getClass(), ElementWithTail.class,
                "the outer load returns the instance the loader holds at its end: the element");
        Assert.assertEquals(holder.getTail(), 0, "the value of the outer tail field never reaches the holder");
        Assert.assertEquals(holder.getItems().size(), 1, "the element is stored in the list of the holder");
        ElementWithTail element = (ElementWithTail) holder.getItems().get(0);
        Assert.assertEquals(element.getValue(), 7, "the number of the element, read by the re-entered load");
        Assert.assertEquals(element.getTail(), 5,
                "the number the outer structure reads for its tail field is stored in the element, by the setter of the same name");
    }

    /**
     * The FINE line of issue 12: the level, the text naming the field and the class of
     * the element, and the very exception the lookup by name throws for the missing
     * setter.
     */
    private static void assertMissingSetterLine(LogRecord line, Class<?> target, String fieldName,
                                                String setterName, Class<?>... parameterTypes) {
        Assert.assertEquals(line.getLevel(), Level.FINE, "the missing setter is logged at FINE");
        Assert.assertEquals(line.getMessage(), "Can not find setter for field " + fieldName
                + " in class " + target.getName(), "the text of the line names the instance the loader holds now");
        Assert.assertNotNull(line.getThrown(), "the line carries the thrown exception");
        Assert.assertEquals(line.getThrown().getClass(), NoSuchMethodException.class,
                "the thrown exception is the NoSuchMethodException of the lookup");
        Assert.assertEquals(line.getThrown().getMessage(), missingSetterMessage(target, setterName, parameterTypes),
                "the thrown exception has the message of the reflective lookup of the JDK");
        assertThrownByTheLookup(line.getThrown(), fieldName);
    }

    /**
     * The cause is the exception the lookup by name throws for the missing setter of the
     * element class: the same class and the same message as a direct lookup of the JDK,
     * and thrown by that lookup itself.
     */
    private static void assertReflectiveCause(FieldReadException failure, Class<?> target, String setterName,
                                              Class<?> parameterType, String site) {
        Assert.assertNotNull(failure.getCause(), site + ": the failure must carry the lookup exception as its cause");
        Assert.assertEquals(failure.getCause().getClass(), NoSuchMethodException.class,
                site + ": the cause must be the NoSuchMethodException of the lookup");
        Assert.assertEquals(failure.getCause().getMessage(), missingSetterMessage(target, setterName, parameterType),
                site + ": the cause must have the message of the reflective lookup against the element class");
        assertThrownByTheLookup(failure.getCause(), site);
    }

    /**
     * The exception was thrown by the lookup of the JDK itself: its stack trace runs
     * through {@code Class.getMethod}, which an exception built by hand can not show
     * however exact its message.
     */
    private static void assertThrownByTheLookup(Throwable exception, String what) {
        boolean thrownByTheLookup = false;
        for (StackTraceElement frame : exception.getStackTrace()) {
            if (frame.getMethodName().equals("getMethod") && frame.getClassName().endsWith("java.lang.Class")) {
                thrownByTheLookup = true;
                break;
            }
        }
        Assert.assertTrue(thrownByTheLookup,
                what + ": the exception must be the one the lookup of the JDK raised: its stack trace must run"
                        + " through Class.getMethod, was " + Arrays.toString(exception.getStackTrace()));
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
     * Loads {@code instance} from {@code data} with the loader that re-enters
     * {@code load} for the element of the list, and returns the
     * {@code FieldReadException} of the load; fails when the load succeeds or ends with
     * anything else.
     */
    private static FieldReadException failureOf(byte[] data, Object instance, Class<? extends Element> elementClass) {
        try {
            new ReenteringLoader(data, instance, elementClass).load();
        } catch (FieldReadException e) {
            return e;
        }
        throw new AssertionError("the load must fail: " + instance.getClass().getName());
    }

    /** The big-endian ints of a record. */
    private static byte[] ints(int... values) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        for (int value : values) {
            out.writeInt(value);
        }
        return buf.toByteArray();
    }

    private static byte[] concat(byte[] first, byte[] second) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(first);
        buf.write(second);
        return buf.toByteArray();
    }

    /**
     * The loader of the misuse: its container entry hook loads the element on the loader
     * itself. The element is created here and read by {@code load(element, null)} on
     * {@code this} — which replaces the instance of the loader —, and when the hook
     * returns the outer {@code load()} goes on with its next field, which is looked up
     * against the element. The default hook hands the class to
     * {@code readClassInstance(Class)}, which creates the instance and loads it with a
     * clone, leaving the instance alone.
     */
    private static class ReenteringLoader extends InputStreamLoader {
        private final Class<? extends Element> elementClass;

        ReenteringLoader(byte[] data, Object instance, Class<? extends Element> elementClass) {
            super(new ByteArrayInputStream(data), instance);
            this.elementClass = elementClass;
        }

        @Override
        protected Object readContainerEntry(Class clazz, Field f) throws FieldReadException {
            if (clazz == Element.class) {
                try {
                    return load(elementClass.getDeclaredConstructor().newInstance(), null);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError("the fixture must be instantiable", e);
                }
            }
            return super.readContainerEntry(clazz, f);
        }
    }

    /** The outer structure of the first case: its list first, then a number field the element class has no setter for. */
    public static class NumberTail {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Element> items = new ArrayList<>();
        @FieldOrder(index = 2)
        private int tail;

        public List<Element> getItems() {
            return items;
        }

        public void setItems(List<Element> items) {
            this.items = items;
        }

        public int getTail() {
            return tail;
        }

        public void setTail(int tail) {
            this.tail = tail;
        }
    }

    /** The element of the lists: one number, with its getter and setter — and no setter for any field of the holders. */
    public static class Element {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /** The element class of the last case: a {@code tail} field of its own, with a setter of the same name as the one of {@link NumberTail}. */
    public static class ElementWithTail extends Element {
        @FieldOrder(index = 2)
        private int tail;

        public int getTail() {
            return tail;
        }

        public void setTail(int tail) {
            this.tail = tail;
        }
    }

    /** The outer structure of the {@code readString} case: its list, then a {@code String} field. */
    public static class StringTail {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Element> items = new ArrayList<>();
        @FieldOrder(index = 2)
        private String name;

        public List<Element> getItems() {
            return items;
        }

        public void setItems(List<Element> items) {
            this.items = items;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    /** The nested structure of the {@code readClassInstance(Field)} case: one number. */
    public static class Point {
        @FieldOrder(index = 1)
        private int x;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    /** The outer structure of the {@code readClassInstance(Field)} case: its list, then a nested structure field. */
    public static class NestedTail {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Element> items = new ArrayList<>();
        @FieldOrder(index = 2)
        private Point point;

        public List<Element> getItems() {
            return items;
        }

        public void setItems(List<Element> items) {
            this.items = items;
        }

        public Point getPoint() {
            return point;
        }

        public void setPoint(Point point) {
            this.point = point;
        }
    }

    /** The outer structure of the {@code readArray} case: its list, then a sized array field. */
    public static class ArrayTail {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Element> items = new ArrayList<>();
        @FieldOrder(index = 2)
        @ContainerSize(value = 2)
        private int[] codes;

        public List<Element> getItems() {
            return items;
        }

        public void setItems(List<Element> items) {
            this.items = items;
        }

        public int[] getCodes() {
            return codes;
        }

        public void setCodes(int[] codes) {
            this.codes = codes;
        }
    }
}
