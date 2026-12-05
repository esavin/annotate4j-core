package annotate4j.core.tests.loader;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.bin.utils.FieldsBuilder;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Collections;

/**
 * Tests for issue 25: {@code FieldsBuilder.buildFields(instance, parent)} promises the
 * ordered fields declared strictly BELOW the class of {@code parent}, but the recursive
 * walk never checked {@code instanceClass == parentClass}, so a parent object of the
 * SAME class as the instance (including the instance itself) did not terminate the walk
 * at all and every ordered field of the whole hierarchy was returned again. The case is
 * reachable through a self-switch (a {@code HasSubclass} structure whose
 * {@code getSubclass()} resolves to its own class), where the continuation load would
 * re-read fields that were already read before the switch.
 *
 * @author Eugene Savin
 */
public class FieldsBuilderSameParentClassTest {

    @Test
    public void testSameInstanceAsParentReturnsNoFields() {
        ChildStruct instance = new ChildStruct();
        Field[] fields = FieldsBuilder.buildFields(instance, instance);
        Assert.assertEquals(fields.length, 0,
                "no fields are below the class of the instance itself, got: "
                        + fieldNames(fields, ", "));
    }

    @Test
    public void testOtherInstanceOfSameClassAsParentReturnsNoFields() {
        Field[] fields = FieldsBuilder.buildFields(new ChildStruct(), new ChildStruct());
        Assert.assertEquals(fields.length, 0,
                "a parent of the same class as the instance excludes the whole hierarchy, got: "
                        + fieldNames(fields, ", "));
    }

    @Test
    public void testClassInstanceWithSameClassParentReturnsNoFields() {
        // the Class-object form of the instance parameter must behave the same way
        Field[] fields = FieldsBuilder.buildFields(ChildStruct.class, new ChildStruct());
        Assert.assertEquals(fields.length, 0,
                "a parent of the same class as the instance excludes the whole hierarchy, got: "
                        + fieldNames(fields, ", "));
    }

    @Test
    public void testSuperclassParentStillExcludesAlreadyReadHierarchy() {
        // the normal boundary must not change: a parent one level up leaves only the
        // fields declared below the parent's class
        Field[] fields = FieldsBuilder.buildFields(new ChildStruct(), new ParentStruct());
        Assert.assertEquals(fieldNames(fields), new String[]{"childValue"},
                "only the fields below the parent class are returned");
    }

    @Test
    public void testNullParentIncludesWholeHierarchy() {
        Field[] fields = FieldsBuilder.buildFields(new ChildStruct(), null);
        Assert.assertEquals(fieldNames(fields), new String[]{"parentValue", "childValue"},
                "a null parent (no parent) includes the whole hierarchy in FieldOrder order");
    }

    @Test
    public void testObjectParentIncludesWholeHierarchy() {
        Field[] fields = FieldsBuilder.buildFields(new ChildStruct(), new Object());
        Assert.assertEquals(fieldNames(fields), new String[]{"parentValue", "childValue"},
                "an Object parent includes the whole hierarchy in FieldOrder order");
    }

    @Test
    public void testForeignParentStillRejected() {
        try {
            FieldsBuilder.buildFields(new ChildStruct(), new String("not a parent"));
            Assert.fail("a parent object outside the instance hierarchy must be rejected");
        } catch (IllegalArgumentException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the exception must explain the configuration error");
            Assert.assertTrue(message.contains(String.class.getName()),
                    "the message must name the parent class, was: " + message);
            Assert.assertTrue(message.contains(ChildStruct.class.getName()),
                    "the message must name the instance class, was: " + message);
        }
    }

    /**
     * A self-switch (the switcher resolves the structure to its own class) continues the
     * load on a fresh instance of the SAME class with the already-read instance as the
     * parent. The continuation must not re-read the fields that were read before the
     * switch: the fields below the parent class are empty, so a self-switching structure
     * consumes exactly one record's worth of input no matter how deep the switch
     * recursion runs (the recursion itself is bounded by the nesting-depth guard of
     * issue 02). With the issue-25 bug every recursion level re-read the fields and
     * drained the stream.
     */
    @Test
    public void testSelfSwitchDoesNotReReadFields() {
        // far more than the default nesting depth (256) of 4-byte records, so a re-read
        // per recursion level is visible as extra consumed bytes
        byte[] data = new byte[4 * 1024];
        CountingInputStream in = new CountingInputStream(data);
        try {
            new InputStreamLoader(in, new SelfSwitchingStruct()).load();
            Assert.fail("a self-switching structure recurses without a base case and must "
                    + "be stopped by the nesting-depth guard");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.getMessage() != null
                            && e.getMessage().contains("Maximum nesting depth"),
                    "the recursion must end at the nesting-depth guard, got: " + e.getMessage());
        }
        Assert.assertEquals(in.count, 4,
                "only the first pass may consume input (one int field); every switched "
                        + "continuation must see an empty field list below the parent class");
    }

    private static String[] fieldNames(Field[] fields) {
        String[] names = new String[fields.length];
        for (int i = 0; i < fields.length; i++) {
            names[i] = fields[i].getName();
        }
        return names;
    }

    private static String fieldNames(Field[] fields, String separator) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) {
                sb.append(separator);
            }
            sb.append(fields[i].getName());
        }
        return sb.toString();
    }

    /** Counts every byte the loader actually consumes. */
    private static class CountingInputStream extends ByteArrayInputStream {
        private int count;

        CountingInputStream(byte[] buf) {
            super(buf);
        }

        @Override
        public synchronized int read() {
            int r = super.read();
            if (r != -1) {
                count++;
            }
            return r;
        }

        @Override
        public synchronized int read(byte[] b, int off, int len) {
            int r = super.read(b, off, len);
            if (r > 0) {
                count += r;
            }
            return r;
        }
    }

    public static class ParentStruct {
        @FieldOrder(index = 1)
        private int parentValue;

        public int getParentValue() {
            return parentValue;
        }

        public void setParentValue(int parentValue) {
            this.parentValue = parentValue;
        }
    }

    public static class ChildStruct extends ParentStruct {
        @FieldOrder(index = 2)
        private int childValue;

        public int getChildValue() {
            return childValue;
        }

        public void setChildValue(int childValue) {
            this.childValue = childValue;
        }
    }

    /** A structure that switches to its own class: the issue-25 recursion trigger. */
    public static class SelfSwitchingStruct implements HasSubclass<SelfSwitchingStruct> {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        @Override
        public Class<? extends SelfSwitchingStruct> getSubclass() {
            return SelfSwitchingStruct.class;
        }

        @Override
        public Collection<Class<? extends SelfSwitchingStruct>> getSubclasses() {
            return Collections.singletonList(SelfSwitchingStruct.class);
        }
    }
}
