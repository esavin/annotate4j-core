package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Dumper-side tests for the {@code @ContainerSize} declaration rules (issue 16): the dumper
 * resolves the declaration exactly like the loader and the validator, so an invalid
 * declaration — a fixed size below -1, a fixed size combined with a counter field, or a
 * corrector outside the counter-based mode — fails the dump with a
 * {@code FieldWriteException} before the container bytes are written, instead of being
 * silently reinterpreted (a mismatched "expected size" comparison against a negative
 * number, or a silently ignored counter/corrector).
 *
 * @author Eugene Savin
 */
public class ContainerSizeDeclarationDumpTest {

    @Test
    public void testZeroFixedSizeListDumpsNothing() throws Exception {
        // @ContainerSize(0) is a valid fixed size: an empty container matches it and the
        // container field writes no bytes of its own
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new ZeroFixedListStruct());
        Assert.assertEquals(bos.size(), 0,
                "an empty list with @ContainerSize(0) writes no bytes of its own");
    }

    @Test
    public void testNegativeFixedSizeRejected() throws Exception {
        // pre-fix: the declaration check degenerated into a size-mismatch comparison
        // against the negative number instead of a configuration error
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new NegativeFixedListStruct());
            Assert.fail("a fixed size below -1 must be rejected with a FieldWriteException");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the declaration error must have a message");
            Assert.assertTrue(message.contains("data"),
                    "the error must name the container field 'data', got: " + message);
            Assert.assertTrue(message.contains("-5"),
                    "the error must name the rejected size -5, got: " + message);
            Assert.assertTrue(message.contains("invalid"),
                    "a negative fixed size must be reported as an invalid declaration,"
                            + " not as a container size mismatch, got: " + message);
        }
        Assert.assertEquals(bos.size(), 0,
                "the declaration check must run before the first byte of the container field");
    }

    @Test
    public void testZeroValueWithCounterFieldRejected() throws Exception {
        // pre-fix: the fixed zero won silently and the counter was ignored
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ZeroValueWithCounterStruct());
            Assert.fail("@ContainerSize(value = 0, fieldName = \"count\") must be rejected:"
                    + " the fixed size and the counter field are mutually exclusive");
        } catch (FieldWriteException e) {
            assertAmbiguous(e);
        }
    }

    @Test
    public void testPositiveValueWithCounterFieldRejected() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new PositiveValueWithCounterStruct());
            Assert.fail("@ContainerSize(value = 1, fieldName = \"count\") must be rejected:"
                    + " the fixed size and the counter field are mutually exclusive");
        } catch (FieldWriteException e) {
            assertAmbiguous(e);
        }
    }

    @Test
    public void testFixedValueWithCorrectorRejected() throws Exception {
        // pre-fix: the corrector was silently ignored, so a 1-element list matched value = 1
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new FixedValueWithCorrectorStruct());
            Assert.fail("@ContainerSize(value = 1, corrector = 5) must be rejected:"
                    + " the corrector applies only to the counter-based mode");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the declaration error must have a message");
            Assert.assertTrue(message.contains("corrector"),
                    "the error must name the misplaced corrector, got: " + message);
        }
    }

    @Test
    public void testUntilEofWithCorrectorRejected() throws Exception {
        // pre-fix: the corrector was silently ignored and the container was written as-is
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new UntilEofWithCorrectorStruct());
            Assert.fail("@ContainerSize(untilEof = true, corrector = 3) must be rejected:"
                    + " the corrector applies only to the counter-based mode");
        } catch (FieldWriteException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the declaration error must have a message");
            Assert.assertTrue(message.contains("corrector"),
                    "the error must name the misplaced corrector, got: " + message);
        }
    }

    private static void assertAmbiguous(FieldWriteException e) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the declaration error must have a message");
        Assert.assertTrue(message.contains("data"),
                "the error must name the container field 'data', got: " + message);
        Assert.assertTrue(message.contains("count"),
                "the error must name the counter field 'count', got: " + message);
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    public static class ZeroFixedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(0)
        private List<Integer> data = new ArrayList<>();

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class NegativeFixedListStruct {
        @FieldOrder(index = 1)
        @ContainerSize(-5)
        private List<Integer> data = new ArrayList<>();

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class ZeroValueWithCounterStruct {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @ContainerSize(value = 0, fieldName = "count")
        private List<Integer> data = new ArrayList<>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class PositiveValueWithCounterStruct {
        @FieldOrder(index = 1)
        private int count = 1;

        @FieldOrder(index = 2)
        @ContainerSize(value = 1, fieldName = "count")
        private List<Integer> data = Arrays.asList(1);

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class FixedValueWithCorrectorStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1, corrector = 5)
        private List<Integer> data = Arrays.asList(7);

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class UntilEofWithCorrectorStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true, corrector = 3)
        private List<Integer> data = Arrays.asList(1, 2);

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }
}
