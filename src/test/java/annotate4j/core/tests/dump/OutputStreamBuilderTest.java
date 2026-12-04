package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;

/**
 * Regression tests for issue 01: OutputStreamBuilder.dump() must not swallow
 * write failures - every caught exception has to be rethrown as FieldWriteException.
 *
 * @author Eugene Savin
 */
public class OutputStreamBuilderTest {

    @Test
    public void testGetterFailureThrowsFieldWriteException() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new ThrowingGetterStruct());
            Assert.fail("FieldWriteException expected when a getter throws an exception");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getCause() instanceof InvocationTargetException,
                    "cause should be the InvocationTargetException from the getter, but was: " + e.getCause());
        }
    }

    @Test
    public void testIOExceptionOnFieldWriteThrowsFieldWriteException() throws Exception {
        try {
            new OutputStreamBuilder(new BrokenOutputStream()).dump(new SimpleStruct());
            Assert.fail("FieldWriteException expected when the stream fails on field write");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getCause() instanceof IOException,
                    "cause should be the IOException from the stream, but was: " + e.getCause());
        }
    }

    @Test
    public void testIOExceptionOnNumberWriteThrowsFieldWriteException() throws Exception {
        try {
            new OutputStreamBuilder(new BrokenOutputStream()).dump(Integer.valueOf(5));
            Assert.fail("FieldWriteException expected when the stream fails on number write");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getCause() instanceof IOException,
                    "cause should be the IOException from the stream, but was: " + e.getCause());
        }
    }

    @Test
    public void testMissingGetterThrowsFieldWriteException() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(new MissingGetterStruct());
            Assert.fail("FieldWriteException expected when an ordered field has no getter");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getCause() instanceof NoSuchMethodException,
                    "cause should be the NoSuchMethodException for the getter, but was: " + e.getCause());
        }
    }

    @Test
    public void testSuccessfulDumpWritesFields() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new SimpleStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{0, 0, 0, 5});
    }

    public static class SimpleStruct {
        @FieldOrder(index = 1)
        private int x = 5;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    public static class ThrowingGetterStruct {
        @FieldOrder(index = 1)
        private int x = 5;

        public int getX() {
            throw new RuntimeException("getter blew up");
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    public static class MissingGetterStruct {
        @FieldOrder(index = 1)
        private int x = 5;
    }

    private static class BrokenOutputStream extends OutputStream {
        @Override
        public void write(int b) throws IOException {
            throw new IOException("stream is broken");
        }
    }
}
