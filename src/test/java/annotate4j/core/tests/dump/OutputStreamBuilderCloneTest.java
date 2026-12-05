package annotate4j.core.tests.dump;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests for OutputStreamBuilder.clone(): a child builder is created for every nested
 * structure and container element written (OutputStreamBuilder.childBuilder), and it must
 * preserve the runtime type of the builder, so that subclasses keep their overridden dump()
 * and state for nested values. See issue 23 (clone()/childBuilder() hardcoded
 * OutputStreamBuilder, silently replacing any subclass with a plain OutputStreamBuilder for
 * nested writes).
 *
 * @author Eugene Savin
 */
public class OutputStreamBuilderCloneTest {

    @Test
    public void testNestedStructureIsWrittenBySubclassClone() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        TrackingBuilder builder = new TrackingBuilder(bos);
        builder.dump(new OuterStructure());

        Assert.assertEquals(TrackingBuilder.dumpCalls, 6,
                "the subclass dump() must be invoked for the root structure AND for every "
                        + "nested value (nested field, list elements, map value, array element); "
                        + "a count of 1 means the nested values were written by a substituted "
                        + "builder of another class (issue 23)");
        for (Class<?> builderClass : TrackingBuilder.builderClasses) {
            Assert.assertEquals(builderClass, TrackingBuilder.class,
                    "every builder in the dump tree must keep the subclass type");
        }
    }

    @Test
    public void testSubclassDumpUsesTheSameOutputStream() throws Exception {
        OuterStructure structure = new OuterStructure();

        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        new OutputStreamBuilder(expected).dump(structure);

        ByteArrayOutputStream actual = new ByteArrayOutputStream();
        new TrackingBuilder(actual).dump(structure);

        Assert.assertEquals(actual.toByteArray(), expected.toByteArray(),
                "the subclass dump tree must write every byte (root and nested values alike) "
                        + "to the one stream handed to the root builder");
    }

    @Test
    public void testCloneOfPlainOutputStreamBuilderSubclassKeepsType() throws Exception {
        // a direct OutputStreamBuilder subclass that does NOT implement Cloneable itself:
        // cloning must still work (Cloneable is declared on OutputStreamBuilder) and must
        // preserve the subclass type instead of throwing CloneNotSupportedException
        // or substituting another builder class
        MinimalBuilder builder = new MinimalBuilder(new ByteArrayOutputStream());
        Object clone = builder.exposeClone();
        Assert.assertNotNull(clone, "clone() must not return null");
        Assert.assertTrue(clone instanceof MinimalBuilder,
                "clone() must preserve the runtime type of the builder, got: " + clone.getClass().getName());
    }

    public static class TrackingBuilder extends OutputStreamBuilder {
        static int dumpCalls;
        static List<Class<?>> builderClasses = new ArrayList<>();

        public TrackingBuilder(OutputStream out) {
            super(out);
            dumpCalls = 0;
            builderClasses.clear();
        }

        @Override
        public void dump(Object obj) throws FieldWriteException {
            dumpCalls++;
            builderClasses.add(getClass());
            super.dump(obj);
        }
    }

    public static class MinimalBuilder extends OutputStreamBuilder {
        public MinimalBuilder(OutputStream out) {
            super(out);
        }

        public Object exposeClone() throws CloneNotSupportedException {
            return clone();
        }
    }

    public static class OuterStructure {
        @FieldOrder(index = 1)
        private NestedStructure nested = new NestedStructure(1);

        @FieldOrder(index = 2)
        private List<NestedStructure> items = new ArrayList<>();

        @FieldOrder(index = 3)
        private Map<String, NestedStructure> named = new LinkedHashMap<>();

        @FieldOrder(index = 4)
        private NestedStructure[] array = {new NestedStructure(4)};

        public OuterStructure() {
            items.add(new NestedStructure(2));
            items.add(new NestedStructure(3));
            named.put("k", new NestedStructure(5));
        }

        public NestedStructure getNested() {
            return nested;
        }

        public List<NestedStructure> getItems() {
            return items;
        }

        public Map<String, NestedStructure> getNamed() {
            return named;
        }

        public NestedStructure[] getArray() {
            return array;
        }
    }

    public static class NestedStructure {
        @FieldOrder(index = 1)
        private int value;

        public NestedStructure() {
        }

        public NestedStructure(int value) {
            this.value = value;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }
}
