package annotate4j.core.bin.dump;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;

/**
 * The invocation of a getter stays in the class that makes it today (loader performance
 * plan, task B.4): {@code MemberCache} returns the {@code Method} of a getter and never
 * invokes it, because the access check of {@code Method.invoke} is made against the
 * caller. {@code OutputStreamBuilder} is in the package of the structure of this test
 * and {@code MemberCache} is not, so a public getter declared by a package-private class
 * of this package is invocable on the dump path and only there: from another package the
 * invocation fails with an {@code IllegalAccessException}. That is the difference the
 * suite can see only with a structure of the package of the dumper — with the invocation
 * moved into the cache class, the dump fails with
 * {@code Wrong access flag for getter of ... field in class ...}, caused by that
 * exception.
 *
 * <p>The structure class is package-private, so only a class of the same package can
 * name it: that is why this test lives here. The structure declares a public getter for
 * every kind of field the dumper invokes a getter for — a number, a boxed number, a
 * {@code String}, an array of every supported kind, a list, a map and a nested
 * structure — and, for the sized containers, the value that the size check reads before
 * the writer does; and a public counter getter, so every invocation of a getter on the
 * dump path runs through a method of such a class. The getter of the field copy of a
 * class switch is not among them: it is invoked by {@code CastHelperImpl}, of another
 * package.
 *
 * @author Eugene Savin
 */
public class PackagePrivateGetterDumpTest {

    /**
     * One dump of the structure, through every write that invokes a getter. Each value
     * is read by the public getter of a package-private class, invoked by the dumper
     * itself: the numbers, the string, the arrays, the list and the map — each also by
     * the size check of a sized container —, the nested structure and the counter field
     * a second time, by name. A getter invoked from a class outside this package would
     * fail every one of them.
     */
    @Test
    public void testAGetterDeclaredByAPackagePrivateClassOfThePackageOfTheDumperIsInvoked() throws Exception {
        Assert.assertFalse(Modifier.isPublic(PackagePrivateStructure.class.getModifiers()),
                "precondition: the class of the structure is package-private");
        for (String getter : new String[]{"getByteValue", "getShortValue", "getIntValue", "getLongValue", "getBoxed",
                "getName", "getBytes", "getShorts", "getInts", "getLongs", "getStrings", "getBoxes", "getItems",
                "getPairs", "getNested", "getCount", "getMore"}) {
            Method method = PackagePrivateStructure.class.getMethod(getter);
            Assert.assertTrue(Modifier.isPublic(method.getModifiers()),
                    "precondition: " + getter + " is public — public, and declared by a class only its own package can access");
            Assert.assertEquals(method.getDeclaringClass(), PackagePrivateStructure.class,
                    "precondition: " + getter + " is declared by the package-private class itself");
        }
        Assert.assertFalse(Modifier.isPublic(PackagePrivatePoint.class.getModifiers()),
                "precondition: the class of the nested structure is package-private");

        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        new OutputStreamBuilder(buf).dump(new PackagePrivateStructure());
        Assert.assertEquals(buf.toByteArray(), record(), "the bytes of the dump: every getter was invoked");
    }

    /**
     * The bytes of one dump of {@link PackagePrivateStructure}: the numbers, the
     * terminated string, the arrays, the list, the map pair, the nested structure, the
     * counter and the counter-sized list — the values the structure initializes its
     * fields with.
     */
    private static byte[] record() throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeByte(1);
        out.writeShort(2);
        out.writeInt(3);
        out.writeLong(4);
        out.writeInt(5);
        out.writeBytes("tag");
        out.writeByte(0);
        out.write(new byte[]{6, 7});
        out.writeShort(8);
        out.writeShort(9);
        out.writeInt(10);
        out.writeInt(11);
        out.writeLong(12);
        out.writeLong(13);
        out.writeBytes("a");
        out.writeByte(0);
        out.writeBytes("b");
        out.writeByte(0);
        out.writeLong(14);
        out.writeLong(15);
        out.writeInt(16);
        out.writeInt(17);
        out.writeBytes("key");
        out.writeByte(0);
        out.writeInt(18);
        out.writeInt(19);
        out.writeInt(1);
        out.writeInt(20);
        return buf.toByteArray();
    }

    /**
     * A structure of the package of the dumper, package-private itself, with a public
     * getter for one field of every kind. Every field is initialized, so the dump reads
     * a value through each getter.
     */
    static class PackagePrivateStructure {
        @FieldOrder(index = 1)
        private byte byteValue = 1;
        @FieldOrder(index = 2)
        private short shortValue = 2;
        @FieldOrder(index = 3)
        private int intValue = 3;
        @FieldOrder(index = 4)
        private long longValue = 4;
        @FieldOrder(index = 5)
        private Integer boxed = 5;
        @FieldOrder(index = 6)
        private String name = "tag";
        @FieldOrder(index = 7)
        @ContainerSize(value = 2)
        private byte[] bytes = {6, 7};
        @FieldOrder(index = 8)
        @ContainerSize(value = 2)
        private short[] shorts = {8, 9};
        @FieldOrder(index = 9)
        @ContainerSize(value = 2)
        private int[] ints = {10, 11};
        @FieldOrder(index = 10)
        @ContainerSize(value = 2)
        private long[] longs = {12, 13};
        @FieldOrder(index = 11)
        @ContainerSize(value = 2)
        private String[] strings = {"a", "b"};
        @FieldOrder(index = 12)
        @ContainerSize(value = 2)
        private Long[] boxes = {14L, 15L};
        @FieldOrder(index = 13)
        @ContainerSize(value = 2)
        private List<Integer> items = List.of(16, 17);
        @FieldOrder(index = 14)
        @ContainerSize(value = 1)
        private Map<String, Integer> pairs = Map.of("key", 18);
        @FieldOrder(index = 15)
        private PackagePrivatePoint nested = new PackagePrivatePoint();
        /** The counter field: it sizes the list below, and is written as any number. */
        @FieldOrder(index = 16)
        private int count = 1;
        @FieldOrder(index = 17)
        @ContainerSize(fieldName = "count")
        private List<Integer> more = List.of(20);

        public byte getByteValue() {
            return byteValue;
        }

        public short getShortValue() {
            return shortValue;
        }

        public int getIntValue() {
            return intValue;
        }

        public long getLongValue() {
            return longValue;
        }

        public Integer getBoxed() {
            return boxed;
        }

        public String getName() {
            return name;
        }

        public byte[] getBytes() {
            return bytes;
        }

        public short[] getShorts() {
            return shorts;
        }

        public int[] getInts() {
            return ints;
        }

        public long[] getLongs() {
            return longs;
        }

        public String[] getStrings() {
            return strings;
        }

        public Long[] getBoxes() {
            return boxes;
        }

        public List<Integer> getItems() {
            return items;
        }

        public Map<String, Integer> getPairs() {
            return pairs;
        }

        public PackagePrivatePoint getNested() {
            return nested;
        }

        public int getCount() {
            return count;
        }

        public List<Integer> getMore() {
            return more;
        }
    }

    /** The nested structure of {@link PackagePrivateStructure}, package-private as well: one number, with a public getter. */
    static class PackagePrivatePoint {
        @FieldOrder(index = 1)
        private int value = 19;

        public int getValue() {
            return value;
        }
    }
}
