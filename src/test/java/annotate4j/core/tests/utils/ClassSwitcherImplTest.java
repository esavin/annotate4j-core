package annotate4j.core.tests.utils;

import annotate4j.core.HasInheritor;
import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.utils.ClassSwitcher;
import annotate4j.core.bin.utils.ClassSwitcherImpl;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.lang.reflect.InvocationTargetException;
import java.util.Collection;
import java.util.Collections;

/**
 * Issue 15: when the no-arg constructor of the resolved inheritor class throws,
 * the class switcher must fail with a typed {@code ResolveException} naming the
 * class, instead of letting the raw constructor exception escape sneaky-thrown
 * from the deprecated {@code Class.newInstance()}.
 *
 * @author Eugene Savin
 */
public class ClassSwitcherImplTest {

    @Test
    public void testThrowingConstructorInInheritorThrowsResolveException() throws Exception {
        ClassSwitcher<BaseStructure, BaseStructure> switcher = new ClassSwitcherImpl<BaseStructure, BaseStructure>();
        try {
            switcher.switchClass(new BaseStructure(), null);
            Assert.fail("Expected ResolveException: the constructor of the resolved inheritor throws, "
                    + "but the raw constructor exception escaped instead (issue 15)");
        } catch (ResolveException e) {
            Assert.assertTrue(e.getMessage().contains(BrokenInheritor.class.getName()),
                    "the message must name the class that can not be instantiated, got: " + e.getMessage());
            Assert.assertTrue(e.getCause() instanceof InvocationTargetException,
                    "the InvocationTargetException wrapping the constructor failure must be the cause, got: "
                            + e.getCause());
        }
    }

    public static class BaseStructure implements HasInheritor<BaseStructure> {

        @Override
        public Class<? extends BaseStructure> getInheritor() {
            return BrokenInheritor.class;
        }

        @Override
        public Collection<Class<? extends BaseStructure>> getInheritors() {
            return Collections.singletonList(BrokenInheritor.class);
        }
    }

    public static class BrokenInheritor extends BaseStructure {

        public BrokenInheritor() {
            throw new IllegalStateException("constructor failure");
        }
    }
}
