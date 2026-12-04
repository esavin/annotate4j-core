package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.bin.utils.FieldsBuilder;
import org.testng.Assert;
import org.testng.annotations.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Tests for issue 09: the static {@code FieldsBuilder.fieldCash} cache was keyed by
 * {@code ClassPair} — a pair of class-NAME strings. Two classes with the same fully
 * qualified name loaded by two different classloaders share one cache entry, so the
 * second class gets the first class's {@code Field[]} (fields of a foreign Class object,
 * and a wrong read when the layouts differ). The static map also pins every cached
 * {@code Field} — and through it the class and its classloader — forever.
 *
 * The same-named classes are produced by compiling two source versions of
 * {@code collide.TestStruct} at test runtime (the class is deliberately not on the test
 * classpath, so each {@link URLClassLoader} genuinely defines its own copy while the
 * shared parent still supplies the {@code FieldOrder} annotation class).
 *
 * @author Eugene Savin
 */
public class FieldsBuilderCacheCollisionTest {

    private static final String STRUCT_FQN = "collide.TestStruct";

    @Test
    public void testSameNamedClassesFromDifferentClassLoadersGetTheirOwnFields() throws Exception {
        ClassLoader parent = getClass().getClassLoader();
        assertNotVisibleTo(parent);

        Class<?> classV1 = loadStructVersion("v1", "alpha", parent);
        Class<?> classV2 = loadStructVersion("v2", "beta", parent);
        Assert.assertNotSame(classV1, classV2,
                "the two classloaders must define distinct Class objects for the same name");

        Field[] fieldsV1 = FieldsBuilder.buildFields(newInstance(classV1), new Object());
        Assert.assertEquals(fieldsV1.length, 1, "the first version declares one ordered field");
        Assert.assertEquals(fieldsV1[0].getName(), "alpha");
        Assert.assertSame(fieldsV1[0].getDeclaringClass(), classV1);

        Field[] fieldsV2 = FieldsBuilder.buildFields(newInstance(classV2), new Object());
        Assert.assertEquals(fieldsV2.length, 1,
                "the second classloader's class must get its own field list");
        Assert.assertEquals(fieldsV2[0].getName(), "beta",
                "the second classloader's class must get its own fields, not the fields cached "
                        + "for the first classloader's same-named class");
        Assert.assertSame(fieldsV2[0].getDeclaringClass(), classV2,
                "the returned fields must belong to the second classloader's Class object");
    }

    @Test
    public void testLoadReadsFieldsOfTheActualClassLoaderVersion() throws Exception {
        ClassLoader parent = getClass().getClassLoader();
        assertNotVisibleTo(parent);

        Class<?> classV1 = loadStructVersion("v1", "alpha", parent);
        Class<?> classV2 = loadStructVersion("v2", "beta", parent);

        Object resultV1 = new InputStreamLoader(new ByteArrayInputStream(new byte[]{0, 0, 0, 7}),
                newInstance(classV1)).load();
        Assert.assertEquals(getInt(resultV1, "getAlpha"), 7,
                "the first version must be populated through its own field");

        // with the name-keyed cache the second load reuses the first class's Field[] and
        // fails with FieldReadException("Can not invoke setter for field alpha ..."),
        // because the second class has no such setter
        Object resultV2 = new InputStreamLoader(new ByteArrayInputStream(new byte[]{0, 0, 0, 9}),
                newInstance(classV2)).load();
        Assert.assertEquals(getInt(resultV2, "getBeta"), 9,
                "the second load must read the second classloader's field, not fail on the "
                        + "first classloader's cached Field");
    }

    @Test
    public void testForeignParentFailsWithMeaningfulException() {
        // a parent object whose class is not an ancestor of the instance class: the
        // recursion walks past Object and dies with a bare NullPointerException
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

    @Test
    public void testLoaderFailsFastOnForeignParent() throws Exception {
        InputStreamLoader loader = new InputStreamLoader(
                new ByteArrayInputStream(new byte[]{0, 0, 0, 1}), new ChildStruct());
        try {
            loader.load(new ChildStruct(), new String("not a parent"));
            Assert.fail("loading with a parent outside the instance hierarchy must be rejected");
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
     * Compiles one source version of {@code collide.TestStruct} into its own directory
     * and loads it through a fresh {@link URLClassLoader} whose parent is the test
     * classloader (which supplies the shared {@code FieldOrder} annotation but cannot
     * see {@code collide.TestStruct} itself).
     */
    private static Class<?> loadStructVersion(String version, String fieldName, ClassLoader parent)
            throws Exception {
        Path classDir = Paths.get("target", "issue09-test-classes", version);
        Path sourceDir = Paths.get("target", "issue09-test-sources", version);
        Files.createDirectories(classDir);
        Files.createDirectories(sourceDir);

        String source = "package collide;\n"
                + "import annotate4j.core.bin.annotation.FieldOrder;\n"
                + "public class TestStruct {\n"
                + "    @FieldOrder(index = 1)\n"
                + "    private int " + fieldName + ";\n"
                + "    public int get" + capitalize(fieldName) + "() { return " + fieldName + "; }\n"
                + "    public void set" + capitalize(fieldName) + "(int " + fieldName + ") { this."
                + fieldName + " = " + fieldName + "; }\n"
                + "}\n";
        Path javaFile = sourceDir.resolve("TestStruct.java");
        Files.write(javaFile, source.getBytes(StandardCharsets.UTF_8));

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assert.assertNotNull(compiler, "tests must run on a JDK (no system Java compiler)");
        int rc = compiler.run(null, null, null,
                "-classpath", System.getProperty("java.class.path"),
                "-d", classDir.toString(),
                javaFile.toString());
        Assert.assertEquals(rc, 0, "compilation of the test structure version " + version + " failed");

        URLClassLoader loader = new URLClassLoader(
                new URL[]{classDir.toUri().toURL()}, parent);
        return Class.forName(STRUCT_FQN, true, loader);
    }

    private static void assertNotVisibleTo(ClassLoader parent) {
        try {
            Class.forName(STRUCT_FQN, false, parent);
            Assert.fail("test precondition broken: " + STRUCT_FQN
                    + " must not be visible to the parent classloader");
        } catch (ClassNotFoundException expected) {
            // the parent cannot see the class, so each URLClassLoader defines its own copy
        }
    }

    private static Object newInstance(Class<?> clazz) throws Exception {
        return clazz.getDeclaredConstructor().newInstance();
    }

    private static int getInt(Object instance, String getterName) throws Exception {
        return ((Number) instance.getClass().getMethod(getterName).invoke(instance)).intValue();
    }

    private static String capitalize(String s) {
        return s.substring(0, 1).toUpperCase() + s.substring(1);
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
}
