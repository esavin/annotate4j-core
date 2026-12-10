package annotate4j.core.bin.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The invocation of a setter stays in the class that makes it today (loader performance
 * plan, task B.1): {@code MemberCache} returns the {@code Method} of a setter and never
 * invokes it, because the access check of {@code Method.invoke} is made against the
 * caller. {@code GenericLoader} and {@code InputStreamLoader} are in the package of the
 * structure of this test and {@code MemberCache} is not, so a public setter declared by
 * a package-private class of this package is invocable on the load path and only there:
 * from another package the invocation fails with an {@code IllegalAccessException}. That
 * is the difference the suite can see only with a structure of the package of the
 * loader — with the invocation moved into the cache class, the load fails with
 * {@code Can not invoke method ...}, caused by that exception.
 *
 * <p>The structure class is package-private, so only a class of the same package can name
 * it: that is why this test lives here. The structure declares a public setter for every
 * kind of field the loader invokes a setter for — a number, a {@code String}, a nested
 * structure, an array and a map the loader creates — and the nested structure one for
 * the injected value, so every invocation of a setter on the load path runs through a
 * method of such a class. The field copy of a class switch is not among them: its
 * invocation is made by {@code CastHelperImpl}, of another package.
 *
 * @author Eugene Savin
 */
public class PackagePrivateSetterLoadTest {

    /**
     * One load of the structure, through every read that invokes a setter. Each value
     * read from the stream is stored by the public setter of a package-private class,
     * invoked by the loader itself: the number by {@code readField}, the string by
     * {@code readString}, the nested structure by {@code readClassInstance(Field)}, the
     * array by {@code readArray}, the map the loader creates by {@code readMap}, and the
     * injected value into the nested instance by {@code injectVariable}. A setter
     * invoked from a class outside this package would fail every one of them.
     */
    @Test
    public void testASetterDeclaredByAPackagePrivateClassOfThePackageOfTheLoaderIsInvoked() throws Exception {
        Assert.assertFalse(Modifier.isPublic(PackagePrivateStructure.class.getModifiers()),
                "precondition: the class of the structure is package-private");
        Assert.assertTrue(Modifier.isPublic(PackagePrivateStructure.class.getDeclaredMethod("setNumber", int.class).getModifiers()),
                "precondition: the setter is public — public, and declared by a class only its own package can access");
        Assert.assertFalse(Modifier.isPublic(PackagePrivatePoint.class.getModifiers()),
                "precondition: the class of the nested structure is package-private");

        PackagePrivateStructure structure = new PackagePrivateStructure();
        Object loaded = new InputStreamLoader(new ByteArrayInputStream(structure()), structure).load();
        Assert.assertSame(loaded, structure, "the load must return the instance: the structure has no inheritor");
        Assert.assertEquals(structure.getNumber(), 7, "the number field, stored by readField");
        Assert.assertEquals(structure.getName(), "tag", "the string field, stored by readString");
        Assert.assertNotNull(structure.getPoint(), "the nested structure field, stored by readClassInstance(Field)");
        Assert.assertEquals(structure.getPoint().getX(), 42, "the number field of the nested structure, stored by readField");
        Assert.assertEquals(structure.getPoint().getName(), "tag", "the injected value, stored by injectVariable");
        Assert.assertEquals(structure.getCodes(), new int[]{1, 2}, "the array field, stored by readArray");
        Assert.assertEquals(structure.getPairs(), Map.of("key", 5), "the map field the loader creates, stored by readMap");
    }

    /**
     * The stream of {@link PackagePrivateStructure}: the number, the terminated string,
     * the number of the nested structure, the two {@code int}s of the array and one map
     * pair.
     */
    private static byte[] structure() throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(7);
        out.write("tag".getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(42);
        out.writeInt(1);
        out.writeInt(2);
        out.write("key".getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(5);
        return buf.toByteArray();
    }

    /**
     * A structure of the package of the loader, package-private itself, with a public
     * setter for one field of every kind. The string field is the injected value: the
     * {@code @Inject} declaration of the nested structure field names it.
     */
    static class PackagePrivateStructure {
        @FieldOrder(index = 1)
        private int number;
        @FieldOrder(index = 2)
        private String name;
        @FieldOrder(index = 3)
        @Inject(fieldName = "name")
        private PackagePrivatePoint point;
        @FieldOrder(index = 4)
        @ContainerSize(value = 2)
        private int[] codes;
        @FieldOrder(index = 5)
        @ContainerSize(value = 1)
        private Map<String, Integer> pairs;

        public int getNumber() {
            return number;
        }

        public void setNumber(int number) {
            this.number = number;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public PackagePrivatePoint getPoint() {
            return point;
        }

        public void setPoint(PackagePrivatePoint point) {
            this.point = point;
        }

        public int[] getCodes() {
            return codes;
        }

        public void setCodes(int[] codes) {
            this.codes = codes;
        }

        public Map<String, Integer> getPairs() {
            return pairs;
        }

        public void setPairs(Map<String, Integer> pairs) {
            this.pairs = pairs;
        }
    }

    /**
     * The nested structure of {@link PackagePrivateStructure}, package-private as well:
     * a public setter for its own number and one for the injected value, which is only
     * ever set by the injection and is no ordered field.
     */
    static class PackagePrivatePoint {
        @FieldOrder(index = 1)
        private int x;
        private String name;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
