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
import java.util.List;

/**
 * Tests for GenericLoader.getContainerReadSpec (issue 17): the counter-plus-corrector
 * addition must be overflow-safe. The old plain {@code raw + corrector} wrapped around on
 * overflow, so a mathematically negative or too-large size could become a small valid one
 * ({@code Long.MIN_VALUE + Long.MIN_VALUE == 0} loaded an empty container instead of
 * failing) or a spurious {@code Long.MAX_VALUE} ({@code Long.MIN_VALUE - 1}). An
 * overflowing addition must fail with a {@code FieldReadException} naming the container
 * field; a non-overflowing negative total keeps the existing "negative container size"
 * failure; a non-overflowing huge total stays a SIZED container (it must never acquire
 * until-EOF semantics and silently return an empty container — see issue 04).
 *
 * <p>The stream of every case carries only the 8-byte counter and no elements, so even a
 * wrongly wrapped huge size fails fast on the first element read instead of allocating or
 * looping (an OOM guard for the test itself).
 *
 * @author Eugene Savin
 */
public class ContainerSizeArithmeticOverflowTest {

    /**
     * The expected outcome of a (counter, corrector) combination on an element-less stream.
     */
    private enum Outcome {
        /**
         * counter + corrector overflows a long: must fail as an overflow.
         */
        OVERFLOW,
        /**
         * counter + corrector does not overflow but is negative: the existing
         * negative-size failure.
         */
        NEGATIVE,
        /**
         * counter + corrector is a huge positive size: still a sized container, so the
         * empty stream fails the first element read instead of returning an empty
         * container (until-EOF semantics).
         */
        SIZED
    }

    @DataProvider(name = "counterAndCorrector")
    public static Object[][] counterAndCorrector() {
        return new Object[][]{
                // raw counter value, structure with the corrector, expected outcome
                {Long.MIN_VALUE, new CorrectorMinStruct(), Outcome.OVERFLOW},      // MIN + MIN wraps to 0
                {Long.MIN_VALUE, new CorrectorMinusOneStruct(), Outcome.OVERFLOW}, // MIN - 1 wraps to MAX
                {Long.MIN_VALUE, new CorrectorZeroStruct(), Outcome.NEGATIVE},     // MIN + 0 = MIN
                {Long.MIN_VALUE, new CorrectorPlusOneStruct(), Outcome.NEGATIVE},  // MIN + 1
                {Long.MIN_VALUE, new CorrectorMaxStruct(), Outcome.NEGATIVE},      // MIN + MAX = -1
                {Long.MAX_VALUE, new CorrectorMinStruct(), Outcome.NEGATIVE},      // MAX + MIN = -1
                {Long.MAX_VALUE, new CorrectorMinusOneStruct(), Outcome.SIZED},    // MAX - 1
                {Long.MAX_VALUE, new CorrectorZeroStruct(), Outcome.SIZED},        // MAX + 0 = MAX
                {Long.MAX_VALUE, new CorrectorPlusOneStruct(), Outcome.OVERFLOW},  // MAX + 1 wraps to MIN
                {Long.MAX_VALUE, new CorrectorMaxStruct(), Outcome.OVERFLOW},      // MAX + MAX wraps to -2
        };
    }

    @Test(dataProvider = "counterAndCorrector")
    public void testCounterPlusCorrectorNeverWraps(long raw, Object prototype, Outcome outcome)
            throws Exception {
        byte[] data = longBytes(raw);
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), prototype).load();
            Assert.fail("counter " + raw + " with the corrector of " + prototype.getClass().getSimpleName()
                    + " must not load successfully");
        } catch (FieldReadException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            switch (outcome) {
                case OVERFLOW -> {
                    Assert.assertTrue(message.contains("overflow"),
                            "counter " + raw + " + corrector overflow must fail as an overflow,"
                                    + " got: " + message);
                    Assert.assertTrue(message.contains("data"),
                            "the overflow failure must name the container field, got: " + message);
                    Assert.assertTrue(e.getCause() instanceof ArithmeticException,
                            "the overflow failure must keep the ArithmeticException as its cause,"
                                    + " got: " + e.getCause());
                }
                case NEGATIVE -> Assert.assertTrue(message.contains("data"),
                        "a negative total size must name the container field, got: " + message);
                case SIZED -> Assert.assertFalse(message.contains("overflow"),
                        "a huge but non-overflowing size must stay a sized container"
                                + " (no overflow failure), got: " + message);
            }
        }
    }

    @Test
    public void testOrdinaryCounterAndCorrectorStillLoad() throws Exception {
        // long counter 3 with corrector 1 -> 4 big-endian ints follow the counter
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(longBytes(3));
        for (int i = 0; i < 4; i++) {
            buf.write(new byte[]{0, 0, 0, (byte) (i + 1)});
        }
        Object result = new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()),
                new CorrectorPlusOneStruct()).load();
        List<Integer> data = ((CorrectorPlusOneStruct) result).getData();
        Assert.assertNotNull(data, "counter 3 with corrector 1 must not fail the load");
        Assert.assertEquals(data.size(), 4, "counter 3 with corrector 1 must read 4 elements");
        Assert.assertEquals(data.get(0), Integer.valueOf(1));
        Assert.assertEquals(data.get(3), Integer.valueOf(4));
    }

    private static byte[] longBytes(long v) {
        return new byte[]{
                (byte) (v >>> 56), (byte) (v >>> 48), (byte) (v >>> 40), (byte) (v >>> 32),
                (byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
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

    public static class CorrectorMinusOneStruct {
        @FieldOrder(index = 1)
        private long count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -1)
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

    public static class CorrectorZeroStruct {
        @FieldOrder(index = 1)
        private long count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = 0)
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

    public static class CorrectorMaxStruct {
        @FieldOrder(index = 1)
        private long count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = Long.MAX_VALUE)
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
