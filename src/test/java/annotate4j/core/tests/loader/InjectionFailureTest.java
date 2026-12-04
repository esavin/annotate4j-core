package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;

/**
 * Issue 12: a failing injection into a freshly created nested structure was
 * printed to stderr ({@code printStackTrace}) and the load continued, leaving
 * the injection-dependent fields at their default values. The failure must
 * abort the load with a {@code FieldReadException} carrying the
 * {@code ResolveException} as its cause.
 *
 * @author Eugene Savin
 */
public class InjectionFailureTest {

    @Test
    public void testInjectionFailureAbortsLoad() throws Exception {
        // stream: int 5 (the value behind the injected "count"), then int 42
        // for the single field of the nested structure
        byte[] data = {0, 0, 0, 5, 0, 0, 0, 42};
        InputStreamLoader loader = new InputStreamLoader(new ByteArrayInputStream(data), new OuterStructure());
        try {
            loader.load();
            Assert.fail("Expected FieldReadException: the injection into the nested structure fails, "
                    + "but the error was printed to stderr and the load continued (issue 12)");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getCause() instanceof ResolveException,
                    "the ResolveException from the failed injection must be the cause, got: " + e.getCause());
        }
    }

    public static class OuterStructure {
        @FieldOrder(index = 1)
        private int count;

        @FieldOrder(index = 2)
        @Inject(fieldName = "count")
        private NestedStructure nested;

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public NestedStructure getNested() {
            return nested;
        }

        public void setNested(NestedStructure nested) {
            this.nested = nested;
        }
    }

    public static class NestedStructure {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        // The injection target: the setter exists (so the lookup inside
        // InputStreamLoader.injectVariable succeeds — injected values arrive
        // boxed, hence Integer) but rejects the value, which makes
        // injectVariable raise ResolveException (a wrapped
        // InvocationTargetException).
        public void setCount(Integer count) {
            throw new IllegalStateException("injection rejected");
        }
    }
}
