package annotate4j.core.tests.loader;

import annotate4j.core.bin.loader.GenericLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * {@code GenericLoader.getContainerSize(Field)} is the method the one loader subclass
 * outside this project is written against: {@code annotate4j-classfile}'s
 * {@code EntrySizeSupportLoader} overrides {@code readList} and resolves the container size
 * with it. Removing the method in issue 04 broke that project against the current source.
 *
 * @author Eugene Savin
 */
public class GetContainerSizeBridgeTest {

    @Test
    public void testLoaderSubclassesCanResolveTheContainerSize() throws Exception {
        Method bridge;
        try {
            bridge = GenericLoader.class.getDeclaredMethod("getContainerSize", Field.class);
        } catch (NoSuchMethodException e) {
            Assert.fail("GenericLoader must keep getContainerSize(Field): the loader subclass of "
                    + "annotate4j-classfile resolves the size of a container field with it, and "
                    + "without the method that project does not compile against the current source"
                    + " (currently failing: the method was replaced by getContainerReadSpec in issue 04)");
            return;
        }
        Assert.assertTrue(Modifier.isProtected(bridge.getModifiers()),
                "the method is a protected extension point: " + Modifier.toString(bridge.getModifiers()));
        Assert.assertEquals(bridge.getReturnType(), long.class);
    }
}
