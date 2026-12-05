package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Issue 28: the contract of pre-initialized {@code List}/{@code Map} containers.
 * The loader fills the container returned by the getter in place (append semantics) and
 * never calls a setter for it, so:
 * <ul>
 * <li>a mutable pre-initialized container needs no setter and is appended to;</li>
 * <li>an immutable container ({@code List.of()}, {@code Map.of()}, ...) that would have to
 * receive elements fails with a managed {@code FieldReadException} carrying the field
 * context and the {@code UnsupportedOperationException} cause — never with a raw
 * {@code UnsupportedOperationException} after a partial read;</li>
 * <li>a {@code null} getter result without a setter fails fast, before any byte of the
 * container is consumed from the stream;</li>
 * <li>{@code dump(load(...))} round-trips when the pre-initialized container was empty;
 * a container grown by the append makes the dumped content larger than the declared
 * {@code @ContainerSize}, which the dumper rejects with a managed
 * {@code FieldWriteException} (the issue 06 size check) instead of writing an
 * inconsistent stream.</li>
 * </ul>
 *
 * @author Eugene Savin
 */
public class PreinitializedContainerContractTest {

    private static final byte[] ONE_STRING = "hello\0".getBytes(StandardCharsets.ISO_8859_1);
    // one Map<String, Integer> pair: the null-terminated key "k" and the big-endian int 7
    private static final byte[] ONE_PAIR = {'k', 0, 0, 0, 0, 7};

    @Test
    public void testMutablePreinitializedListWithoutSetterIsFilledInPlace() throws Exception {
        MutableListStructure structure = new MutableListStructure();
        List<String> before = structure.getItems();
        new InputStreamLoader(new ByteArrayInputStream(ONE_STRING), structure).load();

        Assert.assertSame(structure.getItems(), before,
                "the pre-initialized container must be filled in place, not replaced");
        Assert.assertEquals(structure.getItems(), List.of("hello"));
    }

    @Test
    public void testNonemptyMutablePreinitializedListIsAppendedTo() throws Exception {
        // append semantics: the elements read from the stream are added after the
        // elements the container already holds
        NonemptyListStructure structure = new NonemptyListStructure();
        new InputStreamLoader(new ByteArrayInputStream(ONE_STRING), structure).load();

        Assert.assertEquals(structure.getItems(), List.of("existing", "hello"),
                "the loader appends the read elements to the pre-initialized container");
    }

    @Test
    public void testImmutableListFailsWithManagedFieldReadException() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(ONE_STRING), new ImmutableListStructure()).load();
            Assert.fail("expected FieldReadException for an immutable pre-initialized List");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("items"),
                    "the exception must name the container field, got: " + e.getMessage());
            Assert.assertTrue(e.getCause() instanceof UnsupportedOperationException,
                    "the UnsupportedOperationException must be preserved as the cause, got: "
                            + e.getCause());
        }
    }

    @Test
    public void testImmutableMapFailsWithManagedFieldReadException() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(ONE_PAIR), new ImmutableMapStructure()).load();
            Assert.fail("expected FieldReadException for an immutable pre-initialized Map");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("entries"),
                    "the exception must name the container field, got: " + e.getMessage());
            Assert.assertTrue(e.getCause() instanceof UnsupportedOperationException,
                    "the UnsupportedOperationException must be preserved as the cause, got: "
                            + e.getCause());
        }
    }

    @Test
    public void testImmutableContainerWithZeroElementsLoads() throws Exception {
        // an immutable container is a legal choice when the load adds no elements to it
        EmptyImmutableListStructure structure = new EmptyImmutableListStructure();
        new InputStreamLoader(new ByteArrayInputStream(new byte[0]), structure).load();

        Assert.assertEquals(structure.getItems(), List.of(),
                "a zero-size load must not mutate the pre-initialized container");
    }

    @Test
    public void testNullGetterWithoutSetterFailsFastBeforeReading() throws Exception {
        ByteArrayInputStream in = new ByteArrayInputStream(ONE_STRING);
        try {
            new InputStreamLoader(in, new NullGetterNoSetterStructure()).load();
            Assert.fail("expected FieldReadException for a null container without a setter");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("items"),
                    "the exception must name the container field, got: " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains("null"),
                    "the exception must explain that the getter returned null, got: "
                            + e.getMessage());
            Assert.assertEquals(in.available(), ONE_STRING.length,
                    "the failure must happen before any container element is read"
                            + " (fail fast, the stream is not consumed)");
        }
    }

    @Test
    public void testDumpLoadRoundTripWithEmptyPreinitializedContainer() throws Exception {
        RoundTripStructure original = new RoundTripStructure();
        original.getItems().add("a");
        original.getItems().add("b");

        byte[] dumped = dump(original);
        RoundTripStructure loaded = new RoundTripStructure();
        new InputStreamLoader(new ByteArrayInputStream(dumped), loaded).load();
        Assert.assertEquals(loaded.getItems(), List.of("a", "b"),
                "the loaded container must hold exactly the dumped elements");

        Assert.assertEquals(dump(loaded), dumped,
                "dump(load(...)) must reproduce the original stream byte for byte");
    }

    @Test
    public void testDumpAfterAppendToNonemptyPreinitializedContainerFailsManaged() throws Exception {
        // append semantics + the issue 06 size check: the container grown by the load no
        // longer matches the declared @ContainerSize, so the dump must fail with a
        // managed FieldWriteException instead of writing an inconsistent stream
        NonemptyListStructure structure = new NonemptyListStructure();
        new InputStreamLoader(new ByteArrayInputStream(ONE_STRING), structure).load();
        Assert.assertEquals(structure.getItems(), List.of("existing", "hello"));

        try {
            dump(structure);
            Assert.fail("expected FieldWriteException: the appended container no longer"
                    + " matches the declared @ContainerSize");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage().contains("items"),
                    "the exception must name the container field, got: " + e.getMessage());
        }
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    public static class MutableListStructure {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<String> items = new ArrayList<>();

        public List<String> getItems() {
            return items;
        }
        // no setter: legal — the loader fills the pre-initialized container in place
    }

    public static class NonemptyListStructure {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<String> items = new ArrayList<>(List.of("existing"));

        public List<String> getItems() {
            return items;
        }
    }

    public static class ImmutableListStructure {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<String> items = List.of();

        public List<String> getItems() {
            return items;
        }
    }

    public static class ImmutableMapStructure {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private Map<String, Integer> entries = Map.of();

        public Map<String, Integer> getEntries() {
            return entries;
        }
    }

    public static class EmptyImmutableListStructure {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private List<String> items = List.of();

        public List<String> getItems() {
            return items;
        }
    }

    public static class NullGetterNoSetterStructure {
        @FieldOrder(index = 1)
        @ContainerSize(1)
        private List<String> items; // null: the getter returns null and there is no setter

        public List<String> getItems() {
            return items;
        }
    }

    public static class RoundTripStructure {
        @FieldOrder(index = 1)
        @ContainerSize(2)
        private List<String> items = new ArrayList<>();

        public List<String> getItems() {
            return items;
        }
    }
}
