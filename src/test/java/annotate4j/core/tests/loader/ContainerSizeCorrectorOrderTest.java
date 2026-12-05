package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/**
 * Tests for GenericLoader.getContainerReadSpec: the corrector must be added AFTER the raw
 * counter value has been reinterpreted as unsigned. The old order added corrector to the
 * sign-extended value, so a byte counter >= 128 combined with a non-zero corrector broke:
 * a positive corrector silently read a truncated number of elements (unsigned 200 with
 * corrector 100 gave -56 + 100 = 44 instead of 300, desynchronizing the stream), and a
 * corrector zeroing the counter raised a spurious "Negative container size -256"
 * FieldReadException instead of reading an empty container.
 * See issue 23 (corrector applied before unsigned reinterpretation of the container size).
 *
 * @author Eugene Savin
 */
public class ContainerSizeCorrectorOrderTest {

    @Test
    public void testPositiveCorrectorAddedAfterUnsignedReinterpretation() throws Exception {
        // stream: unsigned counter 200 (read as byte -56), then 300 big-endian ints
        byte[] data = streamWithCounterAndInts(200, 300);
        Object result = new InputStreamLoader(new ByteArrayInputStream(data),
                new PositiveCorrectedStruct()).load();
        int[] array = ((PositiveCorrectedStruct) result).getData();
        Assert.assertNotNull(array, "byte counter 200 with corrector 100 must not fail the load");
        Assert.assertEquals(array.length, 300,
                "byte counter 200 with corrector 100 must read 300 elements, not 44");
        Assert.assertEquals(array[0], 0);
        Assert.assertEquals(array[299], 299);
    }

    @Test
    public void testNegativeCorrectorZeroingCounterReadsEmptyArray() throws Exception {
        // stream: unsigned counter 200, corrector -200 -> exactly 0 elements, no exception
        byte[] data = {(byte) 200};
        Object result = new InputStreamLoader(new ByteArrayInputStream(data),
                new ZeroCorrectedStruct()).load();
        int[] array = ((ZeroCorrectedStruct) result).getData();
        Assert.assertNotNull(array, "byte counter 200 with corrector -200 must not throw");
        Assert.assertEquals(array.length, 0,
                "byte counter 200 with corrector -200 must read 0 elements");
    }

    @Test
    public void testSmallNegativeCorrectorReadsReducedArray() throws Exception {
        // stream: unsigned counter 200, corrector -2 -> 198 elements; before the fix this
        // case worked only accidentally ((x + c) & 0xFF == (x & 0xFF) + c while the sum
        // stayed in range) — pin the expected behavior with a test
        byte[] data = streamWithCounterAndInts(200, 198);
        Object result = new InputStreamLoader(new ByteArrayInputStream(data),
                new SlightlyCorrectedStruct()).load();
        int[] array = ((SlightlyCorrectedStruct) result).getData();
        Assert.assertNotNull(array, "byte counter 200 with corrector -2 must not fail the load");
        Assert.assertEquals(array.length, 198,
                "byte counter 200 with corrector -2 must read 198 elements");
        Assert.assertEquals(array[0], 0);
        Assert.assertEquals(array[197], 197);
    }

    private static byte[] streamWithCounterAndInts(int counter, int ints) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(counter);
        for (int i = 0; i < ints; i++) {
            buf.write((i >>> 24) & 0xFF);
            buf.write((i >>> 16) & 0xFF);
            buf.write((i >>> 8) & 0xFF);
            buf.write(i & 0xFF);
        }
        return buf.toByteArray();
    }

    public static class PositiveCorrectedStruct {
        @FieldOrder(index = 1)
        private byte count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = 100)
        private int[] data;

        public byte getCount() {
            return count;
        }

        public void setCount(byte count) {
            this.count = count;
        }

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class ZeroCorrectedStruct {
        @FieldOrder(index = 1)
        private byte count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -200)
        private int[] data;

        public byte getCount() {
            return count;
        }

        public void setCount(byte count) {
            this.count = count;
        }

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class SlightlyCorrectedStruct {
        @FieldOrder(index = 1)
        private byte count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = -2)
        private int[] data;

        public byte getCount() {
            return count;
        }

        public void setCount(byte count) {
            this.count = count;
        }

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }
}
