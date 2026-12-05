package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;

/**
 * The size of an array field, and the length of a fixed-size {@code String} field, are taken
 * from the stream and allocated in full before the first element is read. A count the JVM
 * can not allocate at all — the HotSpot family refuses an array of
 * {@code Integer.MAX_VALUE - 1} or {@code Integer.MAX_VALUE} elements with "Requested array
 * size exceeds VM limit" whatever the heap size — ended the load with an
 * {@code OutOfMemoryError}: an {@code Error}, not the declared checked exception. The load
 * must fail with a managed {@code FieldReadException} before the allocation is attempted.
 *
 * @author Eugene Savin
 */
public class HostileArrayAllocationTest {

    @Test
    public void testArrayLengthTheJvmRefusesIsAFieldReadException() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new HugeArrayStruct()).load();
            Assert.fail("an array length the JVM refuses must be rejected before the allocation");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains(String.valueOf(Integer.MAX_VALUE)),
                    "the rejection must name the declared size, got: " + e.getMessage());
        }
    }

    @Test
    public void testStringBufferLengthTheJvmRefusesIsAFieldReadException() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new HugeStringStruct()).load();
            Assert.fail("a buffer length the JVM refuses must be rejected before the allocation");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains(String.valueOf(Integer.MAX_VALUE)),
                    "the rejection must name the declared size, got: " + e.getMessage());
        }
    }

    public static class HugeArrayStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = Integer.MAX_VALUE)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            this.data = data;
        }
    }

    public static class HugeStringStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = Integer.MAX_VALUE)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
