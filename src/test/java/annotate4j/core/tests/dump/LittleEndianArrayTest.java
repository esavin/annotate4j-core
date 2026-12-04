package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.LittleEndian;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;

/**
 * Tests for LittleEndian handling of short[] and int[] fields in OutputStreamBuilder:
 * the annotation must reverse the byte order of every array element, the same way it
 * does for scalar short/int/long fields.
 *
 * @author Eugene Savin
 */
public class LittleEndianArrayTest {

    @Test
    public void testLittleEndianShortArray() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new LittleEndianShortArrayStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{0x02, 0x01, 0x00, (byte) 0xFF},
                "short[] elements must be written in little-endian order");
    }

    @Test
    public void testLittleEndianIntArray() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new LittleEndianIntArrayStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{0x04, 0x03, 0x02, 0x01},
                "int[] elements must be written in little-endian order");
    }

    @Test
    public void testBigEndianShortArrayByDefault() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new BigEndianShortArrayStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{0x01, 0x02, (byte) 0xFF, 0x00},
                "short[] elements must stay big-endian without @LittleEndian");
    }

    @Test
    public void testBigEndianIntArrayByDefault() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new BigEndianIntArrayStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{0x01, 0x02, 0x03, 0x04},
                "int[] elements must stay big-endian without @LittleEndian");
    }

    public static class LittleEndianShortArrayStruct {
        @FieldOrder(index = 1)
        @LittleEndian
        private short[] array = {0x0102, (short) 0xFF00};

        public short[] getArray() {
            return array;
        }

        public void setArray(short[] array) {
            this.array = array;
        }
    }

    public static class LittleEndianIntArrayStruct {
        @FieldOrder(index = 1)
        @LittleEndian
        private int[] array = {0x01020304};

        public int[] getArray() {
            return array;
        }

        public void setArray(int[] array) {
            this.array = array;
        }
    }

    public static class BigEndianShortArrayStruct {
        @FieldOrder(index = 1)
        private short[] array = {0x0102, (short) 0xFF00};

        public short[] getArray() {
            return array;
        }

        public void setArray(short[] array) {
            this.array = array;
        }
    }

    public static class BigEndianIntArrayStruct {
        @FieldOrder(index = 1)
        private int[] array = {0x01020304};

        public int[] getArray() {
            return array;
        }

        public void setArray(int[] array) {
            this.array = array;
        }
    }
}
