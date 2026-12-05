package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Dump-side counterpart of issue 17: the expected container size computed by
 * {@code OutputStreamBuilder.getExpectedContainerSize} — documented as "the same algorithm
 * as {@code GenericLoader.getContainerReadSpec}" — must be as overflow-safe as the loader.
 * The old plain {@code raw + corrector} wrapped around on overflow, so
 * {@code Long.MIN_VALUE + Long.MIN_VALUE == 0} matched an empty list and the dump
 * succeeded although the declared counter-plus-corrector size is mathematically negative,
 * while {@code Long.MAX_VALUE + 1} wrapped negative and was misreported as a "negative
 * container size". An overflowing addition must fail with a {@code FieldWriteException}
 * naming the container field.
 *
 * @author Eugene Savin
 */
public class ContainerSizeOverflowDumpTest {

    @Test
    public void testNegativeOverflowRejected() throws Exception {
        // counter Long.MIN_VALUE with corrector Long.MIN_VALUE wraps to 0, which used to
        // match the empty list and let the dump succeed with a mathematically negative size
        CorrectorMinStruct struct = new CorrectorMinStruct();
        struct.setCount(Long.MIN_VALUE);
        struct.setData(new ArrayList<>());
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(struct);
            Assert.fail("an overflowing counter + corrector must not dump successfully");
        } catch (FieldWriteException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains("overflow"),
                    "counter Long.MIN_VALUE + corrector Long.MIN_VALUE must fail as an overflow,"
                            + " got: " + message);
            Assert.assertTrue(message.contains("data"),
                    "the overflow failure must name the container field, got: " + message);
        }
    }

    @Test
    public void testPositiveOverflowRejected() throws Exception {
        // counter Long.MAX_VALUE with corrector 1 wraps to Long.MIN_VALUE and used to be
        // misreported as a plain "negative container size"
        CorrectorPlusOneStruct struct = new CorrectorPlusOneStruct();
        struct.setCount(Long.MAX_VALUE);
        struct.setData(new ArrayList<>());
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(struct);
            Assert.fail("an overflowing counter + corrector must not dump successfully");
        } catch (FieldWriteException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains("overflow"),
                    "counter Long.MAX_VALUE + corrector 1 must fail as an overflow, got: " + message);
            Assert.assertTrue(message.contains("data"),
                    "the overflow failure must name the container field, got: " + message);
        }
    }

    @Test
    public void testOrdinaryCounterAndCorrectorStillDump() throws Exception {
        // counter 2 with corrector 1 -> declared size 3 matches the 3-element list
        CorrectorPlusOneStruct struct = new CorrectorPlusOneStruct();
        struct.setCount(2);
        List<Integer> data = new ArrayList<>();
        data.add(1);
        data.add(2);
        data.add(3);
        struct.setData(data);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(struct);
        Assert.assertTrue(bos.size() > 0, "counter 2 with corrector 1 must dump the 3-element list");
    }

    public static class CorrectorMinStruct {
        @FieldOrder(index = 1)
        private long count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = Long.MIN_VALUE)
        private List<Integer> data;

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class CorrectorPlusOneStruct {
        @FieldOrder(index = 1)
        private long count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = 1)
        private List<Integer> data;

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }
}
