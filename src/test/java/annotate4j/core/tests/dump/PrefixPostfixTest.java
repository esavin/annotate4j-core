package annotate4j.core.tests.dump;

import annotate4j.core.annotation.FieldPostfix;
import annotate4j.core.annotation.FieldPrefix;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;

/**
 * Tests for FieldPrefix/FieldPostfix handling in OutputStreamBuilder under the issue-12
 * null contract. Null has no stream representation, so a null field value is rejected
 * with a FieldWriteException BEFORE any prefix, postfix or value byte is written -
 * regardless of the skipIfFieldNull() flags, which are inert under this contract (one
 * uniform documented behavior for every field kind). Non-null values are wrapped into
 * prefix/postfix as before.
 *
 * @author Eugene Savin
 */
public class PrefixPostfixTest {

    @Test
    public void testNullStringRejectedByDefault() throws Exception {
        // issue 12: a null field value is rejected before any byte is written; previously
        // the default skipIfFieldNull=true silently wrote no bytes at all, desynchronizing
        // the loader on every field after this one
        assertNullRejected(new NullStringStruct(), "s");
    }

    @Test
    public void testNullStringRejectedEvenWhenSkipDisabled() throws Exception {
        // skipIfFieldNull=false can no longer resurrect a null value: prefix/postfix are
        // never written for a null value because the dump is rejected first
        assertNullRejected(new NullStringNoSkipStruct(), "s");
    }

    @Test
    public void testNullStringRejectedRegardlessOfSkipFlags() throws Exception {
        assertNullRejected(new NullStringPrefixOnlyStruct(), "s");
    }

    @Test
    public void testNullNestedObjectRejectedByDefault() throws Exception {
        assertNullRejected(new NullInnerStruct(), "inner");
    }

    @Test
    public void testNullNestedObjectRejectedEvenWhenSkipDisabled() throws Exception {
        assertNullRejected(new NullInnerNoSkipStruct(), "inner");
    }

    @Test
    public void testNonNullStringWritesPrefixValuePostfix() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NonNullStringStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{'[', 'a', 'b', 0, ']'},
                "non-null string must be written null-terminated (issue 10) and wrapped into prefix and postfix");
    }

    @Test
    public void testNonNullNestedObjectWritesPrefixValuePostfix() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NonNullInnerStruct());
        Assert.assertEquals(bos.toByteArray(),
                new byte[]{'<', 0, 0, 0, 7, '>'},
                "non-null nested object must be wrapped into prefix and postfix");
    }

    @Test
    public void testNullStringArrayElementRejected() throws Exception {
        // issue 12: a null String[] element follows the same uniform contract as every
        // other null - FieldWriteException naming the element; previously it was skipped
        // silently, shrinking the array on the wire
        assertNullRejected(new NullArrayElementStruct(), "array[0]");
    }

    private static void assertNullRejected(Object obj, String fieldPath) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            new OutputStreamBuilder(bos).dump(obj);
            Assert.fail("a null value must be rejected with a FieldWriteException (issue 12)");
        } catch (FieldWriteException e) {
            Assert.assertTrue(e.getMessage() != null && e.getMessage().contains(fieldPath),
                    "the error must name the field path " + fieldPath + ", got: " + e.getMessage());
        }
        Assert.assertEquals(bos.size(), 0,
                "no prefix, postfix or value bytes may be written for a null value");
    }

    public static class NullStringStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private String s = null;

        public String getS() {
            return s;
        }

        public void setS(String s) {
            this.s = s;
        }
    }

    public static class NullStringNoSkipStruct {
        @FieldOrder(index = 1)
        @FieldPrefix(value = "<", skipIfFieldNull = false)
        @FieldPostfix(value = ">", skipIfFieldNull = false)
        private String s = null;

        public String getS() {
            return s;
        }

        public void setS(String s) {
            this.s = s;
        }
    }

    public static class NullStringPrefixOnlyStruct {
        @FieldOrder(index = 1)
        @FieldPrefix(value = "<", skipIfFieldNull = false)
        @FieldPostfix(">")
        private String s = null;

        public String getS() {
            return s;
        }

        public void setS(String s) {
            this.s = s;
        }
    }

    public static class NullInnerStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("<")
        @FieldPostfix(">")
        private Inner inner = null;

        public Inner getInner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }
    }

    public static class NullInnerNoSkipStruct {
        @FieldOrder(index = 1)
        @FieldPrefix(value = "<", skipIfFieldNull = false)
        @FieldPostfix(value = ">", skipIfFieldNull = false)
        private Inner inner = null;

        public Inner getInner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }
    }

    public static class NonNullStringStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private String s = "ab";

        public String getS() {
            return s;
        }

        public void setS(String s) {
            this.s = s;
        }
    }

    public static class NonNullInnerStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("<")
        @FieldPostfix(">")
        private Inner inner = new Inner();

        public Inner getInner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }
    }

    public static class NullArrayElementStruct {
        @FieldOrder(index = 1)
        @FieldPrefix("[")
        @FieldPostfix("]")
        private String[] array = {null, "a"};

        public String[] getArray() {
            return array;
        }

        public void setArray(String[] array) {
            this.array = array;
        }
    }

    public static class Inner {
        @FieldOrder(index = 1)
        private int v = 7;

        public int getV() {
            return v;
        }

        public void setV(int v) {
            this.v = v;
        }
    }
}
