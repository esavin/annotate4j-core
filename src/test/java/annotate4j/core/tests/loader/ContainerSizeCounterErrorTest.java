package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.exceptions.WrongContainerSizeFieldTypeException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;

/**
 * Tests for the counter-field error handling of GenericLoader.getContainerReadSpec
 * (issue 26). A counter getter may have a correct declared type ({@code Integer}) yet
 * still return {@code null} (the counter field itself is not an ordered field and was
 * never read from the stream): the old code fell through {@code o instanceof Number}
 * to {@code o.getClass()} and died with an unchecked {@code NullPointerException}
 * instead of a managed {@code FieldReadException}. A non-numeric counter raises the
 * documented {@link WrongContainerSizeFieldTypeException}, but its constructor lost
 * the container name, so the message ended with "for container null" and
 * {@code getContainerName()} returned {@code null}.
 *
 * <p>The sibling reflective-invocation branches are covered as well: a failing counter
 * getter, a failing array setter and a failing map getter must all keep the original
 * {@code InvocationTargetException} as the cause of the {@code FieldReadException}
 * instead of dropping it.
 *
 * @author Eugene Savin
 */
public class ContainerSizeCounterErrorTest {

    @Test
    public void testNullCounterFailsWithFieldReadException() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new NullCounterStruct()).load();
            Assert.fail("a null counter value must fail the load");
        } catch (NullPointerException npe) {
            Assert.fail("a null counter value must fail with a managed FieldReadException,"
                    + " not an unchecked NullPointerException", npe);
        } catch (FieldReadException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains("count"),
                    "the failure must name the counter field, got: " + message);
            Assert.assertTrue(message.contains("data"),
                    "the failure must name the container field, got: " + message);
            Assert.assertTrue(message.contains("null"),
                    "the failure must say that the counter value is null, got: " + message);
        }
    }

    @Test
    public void testNonNumericCounterReportsContainerTypeAndCounter() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new NonNumericCounterStruct()).load();
            Assert.fail("a non-numeric counter value must fail the load");
        } catch (WrongContainerSizeFieldTypeException e) {
            Assert.assertEquals(e.getContainerName(), "data",
                    "the exception must expose the container field name");
            Assert.assertEquals(e.getType(), "java.lang.String",
                    "the exception must expose the actual counter type");
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains("data"),
                    "the message must name the container field, got: " + message);
            Assert.assertTrue(message.contains("java.lang.String"),
                    "the message must name the actual counter type, got: " + message);
            Assert.assertTrue(message.contains("count"),
                    "the message must name the counter field, got: " + message);
            Assert.assertFalse(message.contains("container null"),
                    "the container name must not be lost from the message, got: " + message);
        }
    }

    @Test
    public void testCounterGetterInvocationFailureKeepsCause() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new ThrowingCounterGetterStruct()).load();
            Assert.fail("a throwing counter getter must fail the load");
        } catch (FieldReadException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains("getCount"),
                    "the failure must name the counter getter, got: " + message);
            Assert.assertTrue(e.getCause() instanceof InvocationTargetException,
                    "the failure must keep the InvocationTargetException as its cause,"
                            + " got: " + e.getCause());
            Assert.assertTrue(e.getCause().getCause() instanceof IllegalStateException,
                    "the original application exception must survive in the cause chain,"
                            + " got: " + e.getCause().getCause());
        }
    }

    @Test
    public void testArraySetterFailureKeepsCause() throws Exception {
        // one big-endian int element follows: the read succeeds, the setter throws
        byte[] data = {0, 0, 0, 1};
        try {
            new InputStreamLoader(new ByteArrayInputStream(data),
                    new ThrowingArraySetterStruct()).load();
            Assert.fail("a throwing array setter must fail the load");
        } catch (FieldReadException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains("data"),
                    "the failure must name the array field, got: " + message);
            Assert.assertTrue(e.getCause() instanceof InvocationTargetException,
                    "the failure must keep the InvocationTargetException as its cause,"
                            + " got: " + e.getCause());
            Assert.assertTrue(e.getCause().getCause() instanceof IllegalStateException,
                    "the original application exception must survive in the cause chain,"
                            + " got: " + e.getCause().getCause());
        }
    }

    @Test
    public void testMapGetterFailureKeepsCause() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]),
                    new ThrowingMapGetterStruct()).load();
            Assert.fail("a throwing map getter must fail the load");
        } catch (FieldReadException e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            Assert.assertTrue(message.contains("data"),
                    "the failure must name the map field, got: " + message);
            Assert.assertTrue(e.getCause() instanceof InvocationTargetException,
                    "the failure must keep the InvocationTargetException as its cause,"
                            + " got: " + e.getCause());
            Assert.assertTrue(e.getCause().getCause() instanceof IllegalStateException,
                    "the original application exception must survive in the cause chain,"
                            + " got: " + e.getCause().getCause());
        }
    }

    public static class NullCounterStruct {
        @FieldOrder(index = 1)
        @ContainerSize(fieldName = "count")
        private List<Integer> data;
        // no @FieldOrder: never read from the stream, so the getter returns null
        private Integer count;

        public Integer getCount() {
            return count;
        }

        public void setCount(Integer count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class NonNumericCounterStruct {
        // no @FieldOrder: never read from the stream, keeps its initial value
        private String count = "abc";

        @FieldOrder(index = 1)
        @ContainerSize(fieldName = "count")
        private List<Integer> data;

        public String getCount() {
            return count;
        }

        public void setCount(String count) {
            this.count = count;
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class ThrowingCounterGetterStruct {
        @FieldOrder(index = 1)
        @ContainerSize(fieldName = "count")
        private List<Integer> data;

        public Integer getCount() {
            throw new IllegalStateException("counter getter boom");
        }

        public List<Integer> getData() {
            return data;
        }

        public void setData(List<Integer> data) {
            this.data = data;
        }
    }

    public static class ThrowingArraySetterStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private int[] data;

        public int[] getData() {
            return data;
        }

        public void setData(int[] data) {
            throw new IllegalStateException("array setter boom");
        }
    }

    public static class ThrowingMapGetterStruct {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, Integer> data;

        public Map<String, Integer> getData() {
            throw new IllegalStateException("map getter boom");
        }

        public void setData(Map<String, Integer> data) {
            this.data = data;
        }
    }
}
