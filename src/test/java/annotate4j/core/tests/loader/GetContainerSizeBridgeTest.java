package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code GenericLoader.getContainerSize(Field)} is the method the one loader subclass
 * outside this project ({@code annotate4j-classfile}) is written against: it overrides
 * {@code readList} and resolves the size with it. Removing the method in issue 04 broke
 * that project against the current source, so it stays as a deprecated bridge with the
 * earlier semantics - the numeric size of a sized container, and the former
 * {@code Long.MAX_VALUE} sentinel for an until-EOF container.
 *
 * @author Eugene Savin
 */
@SuppressWarnings("deprecation")
public class GetContainerSizeBridgeTest {

    /** Resolves the size through the bridge exactly where a legacy subclass does, then reads nothing. */
    private static class ProbingLoader extends InputStreamLoader {
        long seen;

        ProbingLoader(byte[] data, Object target) {
            super(new ByteArrayInputStream(data), target);
        }

        @Override
        protected boolean readList(Field f) throws FieldReadException {
            seen = getContainerSize(f);
            return true;
        }
    }

    public static class CounterStruct {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count", corrector = 1)
        private List<Integer> items = new ArrayList<Integer>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class FixedStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 3)
        private List<Integer> items = new ArrayList<Integer>();

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class UntilEofStruct {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> items = new ArrayList<Integer>();

        public List<Integer> getItems() {
            return items;
        }
    }

    public static class NullCounterStruct {
        @FieldOrder(index = 1)
        @ContainerSize(fieldName = "count")
        private List<Integer> items = new ArrayList<Integer>();
        @FieldOrder(index = 2)
        private Integer count;

        public Integer getCount() {
            return count;
        }

        public List<Integer> getItems() {
            return items;
        }
    }

    @Test
    public void testBridgeResolvesACounterSize() throws Exception {
        ProbingLoader loader = new ProbingLoader(ByteBuffer.allocate(4).putInt(5).array(), new CounterStruct());
        loader.load();
        Assert.assertEquals(loader.seen, 6L, "counter 5 + corrector 1, as getContainerReadSpec resolves it");
    }

    @Test
    public void testBridgeResolvesAFixedSize() throws Exception {
        ProbingLoader loader = new ProbingLoader(new byte[0], new FixedStruct());
        loader.load();
        Assert.assertEquals(loader.seen, 3L);
    }

    @Test
    public void testBridgeKeepsTheUntilEofSentinel() throws Exception {
        ProbingLoader loader = new ProbingLoader(new byte[0], new UntilEofStruct());
        loader.load();
        Assert.assertEquals(loader.seen, Long.MAX_VALUE,
                "an until-EOF container keeps the former sentinel a legacy subclass tests for");
    }

    @Test
    public void testBridgeFailsLikeTheReadSpec() throws Exception {
        ProbingLoader loader = new ProbingLoader(new byte[0], new NullCounterStruct());
        try {
            loader.load();
            Assert.fail("a null counter must fail the same way as getContainerReadSpec");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage().contains("counter field count"), e.getMessage());
        }
    }
}
