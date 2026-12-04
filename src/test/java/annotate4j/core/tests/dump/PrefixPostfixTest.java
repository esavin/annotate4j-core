package annotate4j.core.tests.dump;

import annotate4j.core.annotation.FieldPostfix;
import annotate4j.core.annotation.FieldPrefix;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;

/**
 * Tests for FieldPrefix/FieldPostfix skipIfFieldNull() handling in OutputStreamBuilder.
 * When a field value is null and skipIfFieldNull() is true (the default), neither the
 * prefix/postfix nor the value must be written; when it is false, the prefix/postfix
 * is written even for a null value.
 *
 * @author Eugene Savin
 */
public class PrefixPostfixTest {

    @Test
    public void testNullStringSkipsPrefixAndPostfixByDefault() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NullStringStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[0],
                "null string with default skipIfFieldNull must produce no bytes");
    }

    @Test
    public void testNullStringWritesPrefixAndPostfixWhenSkipDisabled() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NullStringNoSkipStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{'<', '>'},
                "null string with skipIfFieldNull=false must produce prefix and postfix only");
    }

    @Test
    public void testNullStringWritesOnlyPrefixWhenPostfixSkips() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NullStringPrefixOnlyStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{'<'},
                "skip flags of prefix and postfix must be honored independently");
    }

    @Test
    public void testNullNestedObjectSkipsPrefixAndPostfixByDefault() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NullInnerStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[0],
                "null nested object with default skipIfFieldNull must produce no bytes");
    }

    @Test
    public void testNullNestedObjectWritesPrefixAndPostfixWhenSkipDisabled() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NullInnerNoSkipStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{'<', '>'},
                "null nested object with skipIfFieldNull=false must produce prefix and postfix only");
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
    public void testNullStringArrayElementSkippedByDefault() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(new NullArrayElementStruct());
        Assert.assertEquals(bos.toByteArray(), new byte[]{'[', 'a', 0, ']'},
                "null string array element with default skipIfFieldNull must be skipped entirely; " +
                        "the non-null element is null-terminated (issue 10)");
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
