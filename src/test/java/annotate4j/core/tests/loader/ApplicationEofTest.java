package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.EOFException;
import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;

/**
 * Regression tests for issue 03: an {@code EOFException} thrown by application code (a
 * constructor, a setter or an injection callback) was mistaken for the end of the input
 * stream, because {@code GenericLoader.isEndOfStream} searched the whole cause chain of a
 * {@code FieldReadException} for an {@code EOFException}. As a result an until-EOF container
 * silently swallowed the application failure and returned a partial (or empty) result, or
 * reported a "truncated stream" for a stream that was not truncated at all.
 *
 * <p>The required behavior: only an {@code EOFException} raised by an actual
 * {@code DataInput} read operation may terminate an until-EOF container or mark a stream as
 * truncated. An application-thrown {@code EOFException} must always fail the load with the
 * original cause preserved in the exception chain — both at an element boundary (no bytes of
 * the element consumed) and after a partial read (some bytes of the element consumed).
 *
 * @author Eugene Savin
 */
public class ApplicationEofTest {

    // ------------------------------------------------------------------
    // Application EOF at an element boundary (no bytes consumed):
    // pre-fix the until-EOF container swallowed the failure and
    // terminated "normally" with an empty/partial container
    // ------------------------------------------------------------------

    @Test
    public void testConstructorEofAtBoundaryFailsLoad() throws Exception {
        // empty stream: the first element is constructed before any read; its constructor
        // throws EOFException, which pre-fix was accepted as the normal end of the list
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new UntilEofEofConstructorListStruct()).load();
            Assert.fail("an EOFException thrown by the element constructor must fail the load, "
                    + "not terminate the until-EOF list as if the stream ended");
        } catch (FieldReadException e) {
            assertApplicationEof(e, "constructor failure");
        }
    }

    @Test
    public void testConstructorEofAtBoundaryFailsLoadOnRawDataInput() throws Exception {
        // the same reproduction through the raw DataInput fallback of the loader, where
        // streamPosition() is -1 and the truncated-element decision relies on the
        // partial-instance marker instead of byte positions
        try {
            loadViaRawDataInput(new byte[0], new UntilEofEofConstructorListStruct());
            Assert.fail("an EOFException thrown by the element constructor must fail the load "
                    + "over a raw DataInput too");
        } catch (FieldReadException e) {
            assertApplicationEof(e, "constructor failure");
        }
    }

    @Test
    public void testInjectionEofAtBoundaryFailsLoad() throws Exception {
        // count = 5, then the stream ends: the first element is constructed, the injection
        // callback throws EOFException, pre-fix the list terminated "normally" and empty
        byte[] data = {0, 0, 0, 5};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new UntilEofEofInjectionListStruct()).load();
            Assert.fail("an EOFException thrown by an injection callback must fail the load, "
                    + "not terminate the until-EOF list as if the stream ended");
        } catch (FieldReadException e) {
            assertApplicationEof(e, "injection failure");
            Assert.assertTrue(hasCause(e, ResolveException.class),
                    "the ResolveException from the failed injection must stay in the cause chain, "
                            + "got: " + e);
        }
    }

    // ------------------------------------------------------------------
    // Application EOF after a partial read (bytes of the element already
    // consumed): pre-fix the failure was misreported as a truncated stream
    // ------------------------------------------------------------------

    @Test
    public void testConstructorEofAfterPartialReadIsNotTruncation() throws Exception {
        // one header int (4 bytes) of the first element, then the constructor of its nested
        // field throws EOFException: the stream is NOT truncated, the application failed
        byte[] data = {0, 0, 0, 7};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new UntilEofPartiallyReadListStruct()).load();
            Assert.fail("an EOFException thrown by a nested constructor must fail the load");
        } catch (FieldReadException e) {
            assertApplicationEof(e, "nested constructor failure");
            assertNotTruncated(e);
        }
    }

    @Test
    public void testSetterEofAfterPartialReadIsNotTruncation() throws Exception {
        // the element int is read (4 bytes), then its setter throws EOFException
        byte[] data = {0, 0, 0, 5};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new UntilEofEofSetterListStruct()).load();
            Assert.fail("an EOFException thrown by the element setter must fail the load");
        } catch (FieldReadException e) {
            assertApplicationEof(e, "setter failure");
            assertNotTruncated(e);
        }
    }

    @Test
    public void testMapValueConstructorEofAfterPartialReadIsNotTruncation() throws Exception {
        // key 'k' NUL is read (2 bytes of the pair), then the value constructor throws
        // EOFException: again an application failure, not a truncated stream
        byte[] data = {'k', 0};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new UntilEofEofConstructorMapStruct()).load();
            Assert.fail("an EOFException thrown by the map value constructor must fail the load");
        } catch (FieldReadException e) {
            assertApplicationEof(e, "constructor failure");
            assertNotTruncated(e);
        }
    }

    // ------------------------------------------------------------------
    // Pinned behavior: a genuine stream EOF still terminates an until-EOF
    // container at an element boundary and still reports truncation in the
    // middle of an element (see EofSemanticsTest for the full matrix)
    // ------------------------------------------------------------------

    @Test
    public void testGenuineStreamEofStillTerminatesUntilEofList() throws Exception {
        byte[] data = {0, 0, 0, 1, 0, 0, 0, 2};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data),
                new EofSemanticsTest.UntilEofListStruct()).load();
        Assert.assertEquals(((EofSemanticsTest.UntilEofListStruct) result).getData(), List.of(1, 2),
                "a genuine end of stream between elements must still terminate the until-EOF list");
    }

    @Test
    public void testGenuineStreamEofStillReportsTruncation() throws Exception {
        // one full int followed by half of the next one
        byte[] data = {0, 0, 0, 1, 0, 0};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new EofSemanticsTest.UntilEofListStruct()).load();
            Assert.fail("a genuine end of stream in the middle of an element must still "
                    + "report a truncated stream");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains("Truncated"),
                    "a genuine mid-element end of stream must still be reported as truncation, "
                            + "got: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Assertions and helpers
    // ------------------------------------------------------------------

    /**
     * Asserts that the load failed because of the application-thrown {@code EOFException}:
     * the failure is a {@code FieldReadException} whose cause chain still contains the
     * original {@code EOFException} with its message.
     */
    private static void assertApplicationEof(FieldReadException e, String eofMessage) {
        EOFException eof = findCause(e, EOFException.class);
        Assert.assertNotNull(eof,
                "the application-thrown EOFException must be preserved in the cause chain, got: " + e);
        Assert.assertEquals(eof.getMessage(), eofMessage,
                "the cause chain must contain the original application EOFException");
    }

    /**
     * Asserts that the failure is NOT reported as a truncated stream: the stream did not
     * end, the application code threw the {@code EOFException}.
     */
    private static void assertNotTruncated(FieldReadException e) {
        String message = e.getMessage();
        Assert.assertFalse(message != null && message.contains("Truncated"),
                "an application-thrown EOFException must not be misreported as a truncated "
                        + "stream, got: " + message);
    }

    private static <T extends Throwable> T findCause(Throwable t, Class<T> type) {
        while (t != null) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            t = t.getCause();
        }
        return null;
    }

    private static boolean hasCause(Throwable t, Class<? extends Throwable> type) {
        return findCause(t, type) != null;
    }

    /**
     * Loads {@code instance} through the raw {@code DataInput} path of the loader — the
     * package-private constructor that leaves {@code countingStream} null, so
     * {@code streamPosition()} returns -1. The constructor is package-private, hence the
     * reflective call.
     */
    private static Object loadViaRawDataInput(byte[] data, Object instance) throws Exception {
        Constructor<InputStreamLoader> constructor = InputStreamLoader.class
                .getDeclaredConstructor(DataInput.class, Map.class);
        constructor.setAccessible(true);
        InputStreamLoader loader = constructor.newInstance(
                new DataInputStream(new ByteArrayInputStream(data)), null);
        return loader.load(instance, null);
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    /**
     * The element from the issue 03 reproduction: its constructor throws an
     * {@code EOFException}, which is an application failure, not the end of the stream.
     */
    public static class EofConstructorElement {
        public EofConstructorElement() throws EOFException {
            throw new EOFException("constructor failure");
        }
    }

    public static class UntilEofEofConstructorListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<EofConstructorElement> elements;

        public List<EofConstructorElement> getElements() {
            return elements;
        }

        public void setElements(List<EofConstructorElement> elements) {
            this.elements = elements;
        }
    }

    public static class UntilEofEofConstructorMapStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private Map<String, EofConstructorElement> map;

        public Map<String, EofConstructorElement> getMap() {
            return map;
        }

        public void setMap(Map<String, EofConstructorElement> map) {
            this.map = map;
        }
    }

    /**
     * The nested field of {@link PartiallyReadElement}: its constructor throws an
     * {@code EOFException} after the enclosing element already consumed bytes.
     */
    public static class EofConstructorNested {
        public EofConstructorNested() throws EOFException {
            throw new EOFException("nested constructor failure");
        }
    }

    /**
     * An element that reads one int and then enters a nested structure whose constructor
     * throws an {@code EOFException} — an application failure after a partial read.
     */
    public static class PartiallyReadElement {
        @FieldOrder(index = 1)
        private int header;
        @FieldOrder(index = 2)
        private EofConstructorNested nested;

        public int getHeader() {
            return header;
        }

        public void setHeader(int header) {
            this.header = header;
        }

        public EofConstructorNested getNested() {
            return nested;
        }

        public void setNested(EofConstructorNested nested) {
            this.nested = nested;
        }
    }

    public static class UntilEofPartiallyReadListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<PartiallyReadElement> elements;

        public List<PartiallyReadElement> getElements() {
            return elements;
        }

        public void setElements(List<PartiallyReadElement> elements) {
            this.elements = elements;
        }
    }

    /**
     * An element whose setter throws an {@code EOFException} after its value was read from
     * the stream — an application failure, not the end of the stream.
     */
    public static class EofSetterElement {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) throws EOFException {
            throw new EOFException("setter failure");
        }
    }

    public static class UntilEofEofSetterListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<EofSetterElement> elements;

        public List<EofSetterElement> getElements() {
            return elements;
        }

        public void setElements(List<EofSetterElement> elements) {
            this.elements = elements;
        }
    }

    /**
     * An element whose injection callback throws an {@code EOFException}: the setter for the
     * injected variable exists (so the lookup inside {@code InputStreamLoader.injectVariable}
     * succeeds) but rejects the value with an {@code EOFException}.
     */
    public static class EofInjectionElement {
        public void setCount(Integer count) throws EOFException {
            throw new EOFException("injection failure");
        }
    }

    public static class UntilEofEofInjectionListStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @Inject(fieldName = "count")
        private List<EofInjectionElement> elements;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<EofInjectionElement> getElements() {
            return elements;
        }

        public void setElements(List<EofInjectionElement> elements) {
            this.elements = elements;
        }
    }
}
