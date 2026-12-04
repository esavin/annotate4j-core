package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.GenericLoader;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Tests for GenericLoader.clone(): a clone is created for every nested structure read
 * (GenericLoader.readClassInstance), and it must preserve the runtime type of the loader,
 * so that subclasses keep their overridden methods and state for nested structures.
 * See issue 11 (clone() hardcoded InputStreamLoader, silently replacing any subclass
 * with a plain InputStreamLoader for nested reads).
 *
 * @author Eugene Savin
 */
public class GenericLoaderCloneTest {

    @Test
    public void testNestedStructureIsReadBySubclassClone() throws Exception {
        // stream: int 42 (big-endian) for the single field of the nested structure
        byte[] data = {0, 0, 0, 42};
        CountingLoader loader = new CountingLoader(new ByteArrayInputStream(data), new OuterStructure());
        OuterStructure result = (OuterStructure) loader.load();

        Assert.assertNotNull(result.getNested(), "the nested structure field must be read");
        Assert.assertEquals(result.getNested().getValue(), 42,
                "the nested structure must be read from the shared stream");

        Assert.assertEquals(CountingLoader.loadCalls, 2,
                "the subclass load() must be invoked for the top-level structure AND for the "
                        + "nested one; a count of 1 means the nested structure was read by a "
                        + "substituted loader of another class (issue 11)");
        for (Class<?> loaderClass : CountingLoader.loaderClasses) {
            Assert.assertEquals(loaderClass, CountingLoader.class,
                    "every loader in the load tree must keep the subclass type");
        }
    }

    @Test
    public void testCloneOfPlainGenericLoaderSubclassKeepsType() throws Exception {
        // a direct GenericLoader subclass that does NOT implement Cloneable itself:
        // cloning must still work (Cloneable is declared on GenericLoader) and must
        // preserve the subclass type instead of throwing CloneNotSupportedException
        // or substituting another loader class
        MinimalGenericLoader loader = new MinimalGenericLoader();
        Object clone = loader.exposeClone();
        Assert.assertNotNull(clone, "clone() must not return null");
        Assert.assertTrue(clone instanceof MinimalGenericLoader,
                "clone() must preserve the runtime type of the loader, got: " + clone.getClass().getName());
    }

    public static class CountingLoader extends InputStreamLoader {
        static int loadCalls;
        static List<Class<?>> loaderClasses = new ArrayList<>();

        public CountingLoader(InputStream is, Object instance) {
            super(is, instance);
            loadCalls = 0;
            loaderClasses.clear();
        }

        @Override
        public Object load() throws FieldReadException {
            loadCalls++;
            loaderClasses.add(getClass());
            return super.load();
        }
    }

    public static class MinimalGenericLoader extends GenericLoader {
        public Object exposeClone() throws CloneNotSupportedException {
            return clone();
        }

        @Override
        public Object load() throws FieldReadException {
            return instance;
        }
    }

    public static class OuterStructure {
        @FieldOrder(index = 1)
        private NestedStructure nested;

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
    }
}
