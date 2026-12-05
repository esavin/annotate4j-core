package annotate4j.core.tests.exceptions;

import annotate4j.core.Converter;
import annotate4j.core.exceptions.ConversionException;
import annotate4j.core.exceptions.ConvertationException;
import annotate4j.core.exceptions.UnsupportedGenericClassesException;
import org.testng.Assert;
import org.testng.annotations.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

/**
 * Tests for issue 29: narrowing the checked exception declared by
 * {@link Converter#convert} from {@link ConvertationException} to its subtype
 * {@link ConversionException} preserves binary compatibility (the JVM method
 * descriptor does not change) but breaks SOURCE compatibility: existing
 * implementations that override
 * {@code convert(F, T) throws ConvertationException} no longer compile,
 * because an overriding method may not widen its throws clause.
 *
 * The interface must keep declaring the old supertype until a major release;
 * new implementations may still throw the narrower {@code ConversionException}.
 *
 * @author Eugene Savin
 */
public class ConverterSourceCompatibilityTest {

    /**
     * An implementation written against the OLD interface (declaring the old
     * supertype) must still compile against the current {@link Converter}.
     */
    @Test
    public void testLegacyImplementationWithConvertationExceptionCompiles() throws Exception {
        String source = "package compat29;\n"
                + "import annotate4j.core.Converter;\n"
                + "import annotate4j.core.exceptions.ConvertationException;\n"
                + "public class LegacyConverter implements Converter<String, String> {\n"
                + "    @Override\n"
                + "    public String convert(String from, String to) throws ConvertationException {\n"
                + "        throw new ConvertationException(\"legacy failure\");\n"
                + "    }\n"
                + "}\n";
        compileConverterSource("LegacyConverter", source);
    }

    /**
     * A NEW implementation may narrow the throws clause to the subtype; it must
     * compile both before and after the fix.
     */
    @Test
    public void testNewImplementationWithConversionExceptionCompiles() throws Exception {
        String source = "package compat29;\n"
                + "import annotate4j.core.Converter;\n"
                + "import annotate4j.core.exceptions.ConversionException;\n"
                + "public class ModernConverter implements Converter<String, String> {\n"
                + "    @Override\n"
                + "    public String convert(String from, String to) throws ConversionException {\n"
                + "        throw new ConversionException(\"modern failure\");\n"
                + "    }\n"
                + "}\n";
        compileConverterSource("ModernConverter", source);
    }

    /**
     * The declared contract of the interface itself: {@code convert} must declare
     * the old supertype so that legacy overriding methods stay legal.
     */
    @Test
    public void testConvertDeclaresTheLegacySupertype() throws Exception {
        Method convert = Converter.class.getMethod("convert", Object.class, Object.class);
        Class<?>[] declared = convert.getExceptionTypes();
        Assert.assertTrue(Arrays.asList(declared).contains(ConvertationException.class),
                "Converter.convert must declare ConvertationException (the supertype) for "
                        + "source compatibility, declared: " + Arrays.toString(declared));
        Assert.assertTrue(Arrays.asList(declared).contains(UnsupportedGenericClassesException.class),
                "Converter.convert must keep declaring UnsupportedGenericClassesException, "
                        + "declared: " + Arrays.toString(declared));
    }

    /**
     * A caller compiled against the OLD api catches {@link ConvertationException};
     * a conversion failure thrown as {@link ConversionException} must still be
     * caught by that block.
     */
    @Test
    public void testOldCatchBlockCatchesNewConversionException() {
        Converter<String, String> modern = new Converter<String, String>() {
            @Override
            public String convert(String from, String to) throws ConversionException {
                throw new ConversionException("modern failure");
            }
        };
        try {
            modern.convert("a", "b");
            Assert.fail("the converter must propagate its failure");
        } catch (ConvertationException e) {
            Assert.assertTrue(e instanceof ConversionException,
                    "the old catch block must catch ConversionException through inheritance");
        } catch (UnsupportedGenericClassesException e) {
            Assert.fail("unexpected exception: " + e);
        }
    }

    /**
     * A caller written against the NEW api catching {@link ConversionException}
     * must catch failures of new-style converters.
     */
    @Test
    public void testNewCatchBlockCatchesConversionException() {
        Converter<String, String> modern = new Converter<String, String>() {
            @Override
            public String convert(String from, String to) throws ConversionException {
                throw new ConversionException("modern failure");
            }
        };
        try {
            modern.convert("a", "b");
            Assert.fail("the converter must propagate its failure");
        } catch (ConversionException e) {
            Assert.assertEquals(e.getMessage(), "modern failure");
        } catch (ConvertationException e) {
            Assert.fail("ConversionException must be delivered, not the plain supertype: " + e);
        } catch (UnsupportedGenericClassesException e) {
            Assert.fail("unexpected exception: " + e);
        }
    }

    /**
     * Compiles one converter source against the current test classpath and asserts
     * that compilation succeeds. The class is deliberately compiled at test runtime
     * (not part of the test sources) so that a broken {@code Converter} contract
     * surfaces as a failed assertion instead of breaking the whole test build.
     */
    private static void compileConverterSource(String className, String source) throws Exception {
        Path sourceDir = Paths.get("target", "issue29-test-sources");
        Path classDir = Paths.get("target", "issue29-test-classes");
        Files.createDirectories(sourceDir);
        Files.createDirectories(classDir);

        Path javaFile = sourceDir.resolve(className + ".java");
        Files.write(javaFile, source.getBytes(StandardCharsets.UTF_8));

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assert.assertNotNull(compiler, "tests must run on a JDK (no system Java compiler)");
        int rc = compiler.run(null, null, null,
                "-classpath", System.getProperty("java.class.path"),
                "-d", classDir.toString(),
                javaFile.toString());
        Assert.assertEquals(rc, 0,
                "compilation of " + className + " against the current Converter interface failed");
    }
}
