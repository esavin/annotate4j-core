package annotate4j.core.tests.docs;

import org.testng.Assert;
import org.testng.annotations.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Documentation test for issue 35: the root README must give a new user a working
 * quick start — Maven coordinates and the JDK requirement, an annotated structure
 * class, validate → load → dump with try-with-resources, and links to the detailed
 * function documentation. The quickstart code example is not a static illustration:
 * this test extracts every {@code ```java} block from the README, compiles it with
 * {@link javax.tools.JavaCompiler} against the current API and runs its
 * {@code main(String[])} entry point, so the documented example can not drift away
 * from the code. All relative Markdown links of the README are resolved against the
 * project root, so a moved or renamed document fails the build.
 *
 * @author Eugene Savin
 */
public class ReadmeQuickstartTest {

    private static final Pattern JAVA_BLOCK = Pattern.compile("(?s)```java\\R(.*?)```");
    private static final Pattern PUBLIC_CLASS = Pattern.compile("public\\s+(?:final\\s+)?class\\s+(\\w+)");
    private static final Pattern LINK = Pattern.compile("\\[[^]]*]\\(([^)]+)\\)");

    @Test
    public void testReadmeHasQuickStart() throws Exception {
        String readme = readReadme();

        Assert.assertTrue(readme.contains("## Quick Start"),
                "the README must contain a '## Quick Start' section (issue 35)");
        Assert.assertTrue(readme.contains("<artifactId>annotate4j-core</artifactId>"),
                "the quick start must show the Maven coordinates of the library");
        Assert.assertTrue(readme.contains("21"),
                "the quick start must state the JDK 21 requirement");
        Assert.assertTrue(readme.contains("ValidatorImpl"),
                "the quick start must validate the structure class with ValidatorImpl before loading");
        Assert.assertTrue(readme.contains("try ("),
                "the quick start must show try-with-resources: the loader and the dumper never "
                        + "close the caller-owned streams");
        Assert.assertFalse(readme.contains("indenpendent"),
                "the 'indenpendent' typo must be fixed (issue 35)");
    }

    @Test
    public void testReadmeQuickstartExampleCompilesAndRuns() throws Exception {
        String readme = readReadme();
        List<String> blocks = new ArrayList<>();
        Matcher matcher = JAVA_BLOCK.matcher(readme);
        while (matcher.find()) {
            blocks.add(matcher.group(1));
        }
        Assert.assertFalse(blocks.isEmpty(),
                "the README quick start must contain a Java example (issue 35)");

        Path workDir = Files.createTempDirectory("readme-quickstart");
        try {
            for (String block : blocks) {
                String className = compile(block, workDir);
                if (hasMain(block)) {
                    runMain(workDir, className);
                }
            }
        } finally {
            deleteRecursively(workDir.toFile());
        }
    }

    @Test
    public void testReadmeRelativeLinksResolve() throws Exception {
        String readme = readReadme();
        File basedir = basedir();
        Matcher matcher = LINK.matcher(readme);
        while (matcher.find()) {
            String target = matcher.group(1).trim();
            if (target.startsWith("http://") || target.startsWith("https://")
                    || target.startsWith("mailto:") || target.startsWith("#")) {
                continue;
            }
            int anchor = target.indexOf('#');
            if (anchor >= 0) {
                target = target.substring(0, anchor);
            }
            Assert.assertTrue(new File(basedir, target).exists(),
                    "the README links to a non-existing path: " + target);
        }
    }

    private static String readReadme() throws Exception {
        return Files.readString(new File(basedir(), "README.md").toPath());
    }

    private static File basedir() throws Exception {
        return new File(System.getProperty("basedir", ".")).getCanonicalFile();
    }

    private static boolean hasMain(String source) {
        return source.contains("public static void main(String[]");
    }

    private static String compile(String source, Path workDir) throws Exception {
        Matcher matcher = PUBLIC_CLASS.matcher(source);
        Assert.assertTrue(matcher.find(),
                "the README example must declare one public class");
        String className = matcher.group(1);
        Path sourceFile = workDir.resolve(className + ".java");
        Files.writeString(sourceFile, source);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assert.assertNotNull(compiler,
                "the documentation test needs a JDK (javax.tools.JavaCompiler)");
        int rc = compiler.run(null, null, null,
                "-classpath", System.getProperty("java.class.path"),
                "-d", workDir.toString(),
                sourceFile.toString());
        Assert.assertEquals(rc, 0,
                "the README quickstart example must compile against the current public API");
        return className;
    }

    private static void runMain(Path classesDir, String className) throws Exception {
        URL[] urls = {classesDir.toUri().toURL()};
        try (URLClassLoader loader = new URLClassLoader(urls, ReadmeQuickstartTest.class.getClassLoader())) {
            Class<?> example = Class.forName(className, true, loader);
            Method main = example.getMethod("main", String[].class);
            try {
                main.invoke(null, (Object) new String[0]);
            } catch (InvocationTargetException e) {
                Assert.fail("the README quickstart example failed at run time: " + e.getCause(),
                        e.getCause());
            }
        }
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        if (!file.delete() && file.exists()) {
            file.deleteOnExit();
        }
    }
}
