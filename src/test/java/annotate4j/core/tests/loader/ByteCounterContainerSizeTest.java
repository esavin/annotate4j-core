package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.SkipBytes;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Tests for GenericLoader.getContainerReadSpec / getSkipBytes: a size/skip counter stored in a
 * byte field is unsigned. When the unsigned value is >= 128 the getter returns a negative
 * number, and the loader must reinterpret it as an unsigned byte (-56 -> 200) instead of
 * returning the negative value unchanged (the old (byte) l narrowing was a no-op that led
 * to NegativeArraySizeException for arrays and to silently empty lists/maps).
 * See issue 05 ((byte) l no-op breaks counters >= 128).
 *
 * @author Eugene Savin
 */
public class ByteCounterContainerSizeTest {

    @Test
    public void testByteCounterAbove127ReadsFullIntArray() throws Exception {
        // stream: unsigned counter 200 (read as byte -56), then 200 big-endian ints
        byte[] data = streamWithCounterAndInts(200, 200);
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new IntArrayStruct()).load();
        int[] array = ((IntArrayStruct) result).getData();
        Assert.assertNotNull(array, "byte counter 200 must not fail the load");
        Assert.assertEquals(array.length, 200,
                "a byte counter with unsigned value 200 must read exactly 200 array elements");
        Assert.assertEquals(array[0], 0);
        Assert.assertEquals(array[199], 199);
    }

    @Test
    public void testByteCounterAbove127ReadsFullList() throws Exception {
        // stream: unsigned counter 200 (read as byte -56), then 200 big-endian ints
        byte[] data = streamWithCounterAndInts(200, 200);
        Object result = new InputStreamLoader(new ByteArrayInputStream(data), new ListStruct()).load();
        List<Integer> list = ((ListStruct) result).getData();
        Assert.assertNotNull(list, "byte counter 200 must not fail the load");
        Assert.assertEquals(list.size(), 200,
                "a byte counter with unsigned value 200 must not produce a silently empty list");
        Assert.assertEquals(list.get(0), Integer.valueOf(0));
        Assert.assertEquals(list.get(199), Integer.valueOf(199));
    }

    @Test(expectedExceptions = FieldReadException.class,
            expectedExceptionsMessageRegExp = ".*[Nn]egative container size.*")
    public void testNegativeTotalOutsideByteRangeThrowsFieldReadException() throws Exception {
        // counter byte -128 plus corrector -200 gives -328: outside the byte range, so it
        // can not be an unsigned counter and must raise a meaningful FieldReadException
        // instead of NegativeArraySizeException
        byte[] data = {(byte) 0x80};
        new InputStreamLoader(new ByteArrayInputStream(data), new CorrectedIntArrayStruct()).load();
    }

    @Test
    public void testSkipBytesWithByteCounterAbove127() throws Exception {
        // stream: unsigned skip counter 200 (read as byte -56), 200 filler bytes, then int 0x01020304
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        buf.write(200);
        for (int i = 0; i < 200; i++) {
            buf.write(0x7E);
        }
        buf.write(0x01);
        buf.write(0x02);
        buf.write(0x03);
        buf.write(0x04);
        Object result = new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), new SkipStruct()).load();
        Assert.assertEquals(((SkipStruct) result).getValue(), 0x01020304,
                "a byte skip counter with unsigned value 200 must skip exactly 200 bytes");
    }

    @Test(expectedExceptions = FieldReadException.class)
    public void testArrayWithoutContainerSizeThrowsFieldReadException() throws Exception {
        // without @ContainerSize the size falls back to Long.MAX_VALUE; the loader must
        // reject it with a meaningful FieldReadException instead of NegativeArraySizeException
        byte[] data = {0, 0, 0, 1};
        new InputStreamLoader(new ByteArrayInputStream(data), new UnsizedIntArrayStruct()).load();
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

    public static class IntArrayStruct {
        @FieldOrder(index = 1)
        private byte count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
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

    public static class ListStruct {
        @FieldOrder(index = 1)
        private byte count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Integer> data;

        public byte getCount() {
            return count;
        }

        public void setCount(byte count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class CorrectedIntArrayStruct {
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

    public static class SkipStruct {
        @FieldOrder(index = 1)
        private byte skip;
        @FieldOrder(index = 2)
        @SkipBytes(fieldName = "skip")
        private int value;

        public byte getSkip() {
            return skip;
        }

        public void setSkip(byte skip) {
            this.skip = skip;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class UnsizedIntArrayStruct {
        @FieldOrder(index = 1)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }
}
