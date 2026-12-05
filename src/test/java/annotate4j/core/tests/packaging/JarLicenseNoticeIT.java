package annotate4j.core.tests.packaging;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Regression test for issue 32: the distributed JAR contained only classes, the manifest
 * and Maven metadata — the root {@code LICENSE} (Apache-2.0) and {@code NOTICE} files were
 * not packaged, so a binary artifact recipient did not receive them. The JAR must carry
 * {@code META-INF/LICENSE} and {@code META-INF/NOTICE} whose contents are byte-identical
 * to the root files (no diverging manual copies).
 *
 * <p>Runs in the Maven {@code integration-test} phase via maven-failsafe-plugin, i.e. after
 * the JAR has been assembled by the {@code package} phase, so it inspects the real artifact.
 *
 * @author Eugene Savin
 */
public class JarLicenseNoticeIT {

    @Test
    public void testJarContainsRootLicenseAndNotice() throws Exception {
        File basedir = new File(System.getProperty("basedir", ".")).getCanonicalFile();
        File jar = findBuiltJar(new File(basedir, "target"));

        try (JarFile jarFile = new JarFile(jar)) {
            assertEntryMatchesRootFile(jarFile, basedir, "LICENSE");
            assertEntryMatchesRootFile(jarFile, basedir, "NOTICE");
        }
    }

    private static File findBuiltJar(File targetDir) {
        File[] jars = targetDir.listFiles((dir, name) ->
                name.startsWith("annotate4j-core-") && name.endsWith(".jar")
                        && !name.startsWith("original-"));
        Assert.assertNotNull(jars, "target directory does not exist: " + targetDir);
        Assert.assertEquals(jars.length, 1,
                "expected exactly one annotate4j-core JAR in " + targetDir);
        return jars[0];
    }

    private static void assertEntryMatchesRootFile(JarFile jarFile, File basedir, String name)
            throws IOException {
        JarEntry entry = jarFile.getJarEntry("META-INF/" + name);
        Assert.assertNotNull(entry, "JAR has no META-INF/" + name + " entry");

        byte[] expected = Files.readAllBytes(new File(basedir, name).toPath());
        byte[] actual;
        try (var in = jarFile.getInputStream(entry)) {
            actual = in.readAllBytes();
        }
        Assert.assertEquals(actual, expected,
                "META-INF/" + name + " differs from the root " + name + " file");
    }
}
