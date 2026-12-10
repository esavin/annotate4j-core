package annotate4j.core.bin.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Modifier;

/**
 * The instantiation of a nested structure stays in the class that makes it today (loader
 * performance plan, task B.3): {@code MemberCache} resolves the {@code Constructor} of a
 * class and never calls {@code newInstance}, because the access check of
 * {@code Constructor.newInstance} is made against the caller. {@code GenericLoader} is in
 * the package of the structure of this test and {@code MemberCache} is not, so the
 * package-private no-argument constructor of a nested structure of this package is
 * invocable on the load path and only there: from another package the instantiation
 * fails with an {@code IllegalAccessException}. That is the difference the suite can see
 * only with a structure of the package of the loader — with the instantiation moved into
 * the cache class, the load fails with
 * {@code Can not instantiate new instance of ... class}, caused by that exception.
 *
 * <p>The structure class is public, and only its constructor is package-private: that is
 * the exact shape the caller of {@code newInstance} decides about. The structure lives in
 * this package so that the test can name the constructor — the class of the loader — and
 * so that the constructor is accessible to the loader.
 *
 * @author Eugene Savin
 */
public class PackagePrivateConstructorLoadTest {

    /**
     * One load of the structure: the nested instance is created through its
     * package-private constructor by the loader itself, which is in this package, and
     * its field is read. An instantiation from a class outside this package would fail
     * the load before the first byte of the nested structure is read.
     */
    @Test
    public void testANestedStructureWithAPackagePrivateConstructorIsInstantiatedByTheLoader() throws Exception {
        Assert.assertTrue(Modifier.isPublic(PackagePrivateConstructorStructure.class.getModifiers()),
                "precondition: the class of the nested structure is public — only its constructor is not");
        Assert.assertFalse(Modifier.isPublic(PackagePrivateConstructorStructure.class.getDeclaredConstructor().getModifiers()),
                "precondition: the no-argument constructor is package-private — accessible to the loader alone,"
                        + " which is in this package");
        Assert.assertFalse(Modifier.isPrivate(PackagePrivateConstructorStructure.class.getDeclaredConstructor().getModifiers()),
                "precondition: and not private, which no class outside could invoke");

        PackagePrivateConstructorRoot root = new PackagePrivateConstructorRoot();
        Object loaded = new InputStreamLoader(new ByteArrayInputStream(record()), root).load();
        Assert.assertSame(loaded, root, "the load must return the instance: the structure has no inheritor");
        Assert.assertEquals(root.getNumber(), 7, "the number field of the root, read before the nested structure");
        Assert.assertNotNull(root.getNested(), "the nested structure must be instantiated by the loader");
        Assert.assertEquals(root.getNested().getX(), 42, "the number field of the nested structure");
    }

    /** The stream of {@link PackagePrivateConstructorRoot}: its number, then the number of the nested structure. */
    private static byte[] record() throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(7);
        out.writeInt(42);
        return buf.toByteArray();
    }

    /** A public root with one nested structure, of the class with the package-private constructor. */
    public static class PackagePrivateConstructorRoot {
        @FieldOrder(index = 1)
        private int number;
        @FieldOrder(index = 2)
        private PackagePrivateConstructorStructure nested;

        public int getNumber() {
            return number;
        }

        public void setNumber(int number) {
            this.number = number;
        }

        public PackagePrivateConstructorStructure getNested() {
            return nested;
        }

        public void setNested(PackagePrivateConstructorStructure nested) {
            this.nested = nested;
        }
    }

    /**
     * The nested structure: a public class whose no-argument constructor is
     * package-private. The loader finds the constructor by reflection — its
     * accessibility does not matter for the lookup — and can invoke it only because it
     * is in this package.
     */
    public static class PackagePrivateConstructorStructure {
        @FieldOrder(index = 1)
        private int x;

        PackagePrivateConstructorStructure() {
        }

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }
}
