package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A dump re-entered on the same builder with the getter cache of the dumper (loader
 * performance plan, task B.4, code review). {@code MemberCache.getter} rejects a
 * {@code Field} whose declaring class is not an ancestor of the runtime class of the
 * instance before the cache is touched — a rule of lifetime of the cache, not of the
 * lookup. On every path of the library the fields are the ordered fields of the very
 * instance, so the pair can be rejected only when {@code dump} is re-entered on one and
 * the same builder: a subclass overrides the list element hook
 * {@code OutputStreamBuilder.writeListElement(Field, List, int)} and calls
 * {@code dump(element)} on {@code this} instead of letting {@code writeContainerElement}
 * write the element through a child builder. {@code dump} replaces the instance of the
 * builder, and the fields of the outer structure that remain to be written are then
 * looked up against the instance of the element.
 *
 * <p>That is a misuse of the hook — the stream is wrong either way —, but before the
 * cache every site looked the getter up by name against whatever instance the builder
 * held, and the cache must not change what comes of it. The answers of the base of stage
 * B ({@code 1a6c8a2}), measured there with the structures of this test, are pinned:
 * <ol>
 * <li>The other class has no getter of that name: the dump fails with the
 * {@code FieldWriteException} of a missing getter of {@link OutputStreamBuilder#dump} —
 * the same message, naming the class of the instance the builder holds now, with the
 * genuine {@code NoSuchMethodException} of the JDK as the cause, an object of its own
 * for every dump. With the rejection of the cache escaping {@code dump} instead, an
 * unchecked {@code IllegalArgumentException} takes the place of the managed
 * exception.</li>
 * <li>The other class has a getter of that name: the dump does not fail at all — the
 * value is read from the instance of the element and written, exactly as before the
 * cache.</li>
 * </ol>
 *
 * @author Eugene Savin
 */
public class GetterCacheReentrantDumpTest {

    /**
     * The value the outer structure gives its own {@code tail} field: never written by
     * the re-entering builder, which reads the field from the element instead.
     */
    private static final int TAIL_OF_THE_HOLDER = 5;
    /**
     * The bytes the base of stage B writes for {@link TailedHolder}: the value of the
     * element (7), the own {@code tail} of the element (42), written by the re-entered
     * dump of the element, and the {@code tail} field of the outer structure, which the
     * builder writes after that dump returned — read through {@code Tailed.getTail()}
     * from the element, 42 again, and not the 5 the holder holds.
     */
    private static final byte[] BYTES_OF_THE_BASE = {0, 0, 0, 7, 0, 0, 0, 42, 0, 0, 0, 42};

    /**
     * The outer structure has a getter for every field and the element has none for the
     * field that follows the list: the dump fails in the {@code catch} of
     * {@code dump(Object)}, exactly as a lookup by name does.
     */
    @Test
    public void testAFieldTheElementClassHasNoGetterForFailsAsTheLookupByNameDid() throws Exception {
        Assert.assertTrue(hasGetter(Holder.class, "getTail"), "precondition: the holder has the getter of its tail field");
        Assert.assertFalse(hasGetter(Element.class, "getTail"), "precondition: the element has no getter of that name");

        FieldWriteException first = failureOf(new Holder());
        Assert.assertEquals(first.getMessage(), "Cannot find getter for tail in class " + Element.class.getName(),
                "the message of the missing getter, naming the class of the instance the builder holds now");
        assertThrownByTheLookupByName(first, Element.class, "getTail", "tail");

        FieldWriteException second = failureOf(new Holder());
        Assert.assertEquals(second.getMessage(), first.getMessage(), "every dump fails alike");
        Assert.assertNotSame(first.getCause(), second.getCause(),
                "every failing dump must carry the exception of a lookup of its own, not one kept object");
    }

    /**
     * The element class has a getter of the same name: the lookup by name finds it, and
     * the builder reads the remaining field of the outer structure from the element. The
     * dump succeeds with the bytes of the base of stage B.
     */
    @Test
    public void testAFieldTheElementClassHasAGetterForIsReadFromTheElementAsBeforeTheCache() throws Exception {
        Assert.assertTrue(hasGetter(Tailed.class, "getTail"), "precondition: the element has a getter of that name");
        Assert.assertEquals(new Tailed().getTail(), 42, "precondition: the value of the element");
        Assert.assertEquals(new TailedHolder().getTail(), TAIL_OF_THE_HOLDER, "precondition: the value of the holder");

        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        new ReenteringBuilder(buf).dump(new TailedHolder());
        Assert.assertEquals(buf.toByteArray(), BYTES_OF_THE_BASE,
                "the bytes of the base: the tail of the outer structure is written with the value of the element");
    }

    /**
     * The same structures through the plain builder: each element through a child
     * builder, the instance of the root builder untouched. Every later field is read
     * from the holder, which is what the hook of {@link ReenteringBuilder} breaks.
     */
    @Test
    public void testThePlainBuilderWritesEveryFieldOfTheHolder() throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        new OutputStreamBuilder(buf).dump(new Holder());
        Assert.assertEquals(buf.toByteArray(), new byte[]{0, 0, 0, 7, 0, 0, 0, TAIL_OF_THE_HOLDER},
                "the element through a child builder, then the tail of the holder");
    }

    /**
     * The cause is the exception the lookup by name throws for the missing getter of the
     * other class: the same class and the same message as a direct lookup of the JDK, and
     * thrown by that lookup itself — its stack trace runs through {@code Class.getMethod},
     * which an exception built from the cached answer can not show.
     */
    private static void assertThrownByTheLookupByName(FieldWriteException failure, Class<?> target,
                                                      String getterName, String fieldName) {
        Assert.assertEquals(failure.getCause().getClass(), NoSuchMethodException.class,
                "the cause must be the NoSuchMethodException of the lookup");
        Assert.assertEquals(failure.getCause().getMessage(), missingGetterMessage(target, getterName),
                "the cause must have the message of the lookup by name against the other class");
        boolean thrownByTheLookup = false;
        for (StackTraceElement frame : failure.getCause().getStackTrace()) {
            if (frame.getMethodName().equals("getMethod") && frame.getClassName().equals("java.lang.Class")) {
                thrownByTheLookup = true;
                break;
            }
        }
        Assert.assertTrue(thrownByTheLookup,
                "the cause must be the exception the lookup of the JDK raised: its stack trace must run"
                        + " through Class.getMethod, was " + Arrays.toString(failure.getCause().getStackTrace())
                        + " for field " + fieldName);
    }

    private static boolean hasGetter(Class<?> clazz, String getterName) {
        try {
            clazz.getMethod(getterName);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    /** The message of the exception a direct lookup of the missing getter throws in this JVM. */
    private static String missingGetterMessage(Class<?> target, String getterName) {
        try {
            target.getMethod(getterName);
        } catch (NoSuchMethodException e) {
            return e.getMessage();
        }
        throw new AssertionError("precondition: " + target.getName() + " must have no public " + getterName);
    }

    /**
     * Dumps {@code instance} with a builder that re-enters {@code dump} for every list
     * element and returns the {@code FieldWriteException} of the dump; fails when the
     * dump succeeds or ends with anything else.
     */
    private static FieldWriteException failureOf(Object instance) {
        try {
            new ReenteringBuilder(new ByteArrayOutputStream()).dump(instance);
        } catch (FieldWriteException e) {
            return e;
        }
        throw new AssertionError("the dump must fail: " + instance.getClass().getName());
    }

    /**
     * The builder of the misuse: its list element hook calls {@code dump} on the builder
     * itself. The list is written, the element is dumped — the hook replaces the instance
     * of the builder with the element —, and when the hook returns the outer dump goes on
     * with its next field, which is looked up against the element. The default hook
     * hands the element to a child builder (a clone) and leaves the instance alone.
     */
    private static class ReenteringBuilder extends OutputStreamBuilder {
        ReenteringBuilder(OutputStream out) {
            super(out);
        }

        @Override
        protected void writeListElement(Field f, List list, int index) throws IOException, FieldWriteException {
            dump(list.get(index));
        }
    }

    /** The outer structure: its list first, then a number field the element class has no getter for. */
    public static class Holder {
        @FieldOrder(index = 1)
        private List<Element> items = new ArrayList<>(List.of(new Element()));
        @FieldOrder(index = 2)
        private int tail = TAIL_OF_THE_HOLDER;

        public List<Element> getItems() {
            return items;
        }

        public int getTail() {
            return tail;
        }
    }

    /** The element of {@link Holder}: one number, with its getter. */
    public static class Element {
        @FieldOrder(index = 1)
        private int value = 7;

        public int getValue() {
            return value;
        }
    }

    /** The outer structure of the second case: the same fields, and an element class with a getter of the same name. */
    public static class TailedHolder {
        @FieldOrder(index = 1)
        private List<Tailed> items = new ArrayList<>(List.of(new Tailed()));
        @FieldOrder(index = 2)
        private int tail = TAIL_OF_THE_HOLDER;

        public List<Tailed> getItems() {
            return items;
        }

        public int getTail() {
            return tail;
        }
    }

    /** The element of {@link TailedHolder}: a number, and a {@code tail} field of its own with a getter. */
    public static class Tailed {
        @FieldOrder(index = 1)
        private int value = 7;
        @FieldOrder(index = 2)
        private int tail = 42;

        public int getValue() {
            return value;
        }

        public int getTail() {
            return tail;
        }
    }
}
