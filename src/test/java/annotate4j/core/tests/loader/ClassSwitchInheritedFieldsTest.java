package annotate4j.core.tests.loader;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.bin.utils.CastHelper;
import annotate4j.core.bin.utils.CastHelperImpl;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.util.Collection;
import java.util.List;

/**
 * Issue 08: a class switch lost the ordered fields of the upper superclass
 * levels. The initial load reads the whole hierarchy
 * ({@code Grandparent.inherited}, {@code Root.selector}), but
 * {@code CastHelperImpl.cast} copied only {@code parent.getClass().getDeclaredFields()}
 * — the fields of {@code Root} itself — while the continuation load reads only
 * the fields declared below {@code Root}. The already read
 * {@code Grandparent.inherited} value was silently lost: the inheritor ended
 * up with {@code inherited = 0} instead of the value from the stream.
 *
 * @author Eugene Savin
 */
public class ClassSwitchInheritedFieldsTest {

    /**
     * End-to-end class switch across three inheritance levels: the values read
     * before the switch must survive it, and the ordered fields must not be
     * read/copied twice.
     */
    @Test
    public void testClassSwitchPreservesGrandparentFields() throws Exception {
        // inherited = 10, selector = 1, childValue = 30 (big-endian ints)
        byte[] data = {0, 0, 0, 10, 0, 0, 0, 1, 0, 0, 0, 30};
        Object loaded = new InputStreamLoader(new ByteArrayInputStream(data), new SwitchRoot()).load();

        Assert.assertTrue(loaded instanceof SwitchChild,
                "the switcher must return the inheritor instance, got: " + loaded.getClass().getName());
        SwitchChild child = (SwitchChild) loaded;
        Assert.assertEquals(child.getInherited(), 10,
                "the grandparent field read before the switch must survive the class switch (issue 08)");
        Assert.assertEquals(child.getSelector(), 1,
                "the parent field read before the switch must survive the class switch");
        Assert.assertEquals(child.getChildValue(), 30,
                "the inheritor field read after the switch must be present");
        Assert.assertEquals(child.getInheritedSetterCalls(), 1,
                "an ordered field already read before the switch must not be copied/read again");
    }

    /**
     * The same contract at the {@code CastHelper} level: casting an object to
     * its subclass must copy the ordered fields of the whole hierarchy, not
     * only the fields declared by the parent's own class.
     */
    @Test
    public void testCastCopiesFieldsFromWholeHierarchy() throws Exception {
        SwitchRoot root = new SwitchRoot();
        root.setInherited(10);
        root.setSelector(1);

        CastHelper castHelper = new CastHelperImpl();
        SwitchChild child = (SwitchChild) castHelper.cast(root, new SwitchChild());

        Assert.assertEquals(child.getInherited(), 10,
                "cast must copy the ordered fields declared by the superclass levels too (issue 08)");
        Assert.assertEquals(child.getSelector(), 1,
                "cast must copy the ordered fields declared by the parent class");
    }

    public static class SwitchGrandparent {
        @FieldOrder(index = 1)
        private int inherited;

        public int getInherited() {
            return inherited;
        }

        public void setInherited(int inherited) {
            this.inherited = inherited;
        }
    }

    public static class SwitchRoot extends SwitchGrandparent implements HasSubclass<SwitchRoot> {
        @FieldOrder(index = 2)
        private int selector;

        public int getSelector() {
            return selector;
        }

        public void setSelector(int selector) {
            this.selector = selector;
        }

        @Override
        public Class<? extends SwitchRoot> getSubclass() {
            return SwitchChild.class;
        }

        @Override
        public Collection<Class<? extends SwitchRoot>> getSubclasses() {
            return List.of(SwitchChild.class);
        }
    }

    public static class SwitchChild extends SwitchRoot {
        @FieldOrder(index = 3)
        private int childValue;
        private int inheritedSetterCalls;

        public int getChildValue() {
            return childValue;
        }

        public void setChildValue(int childValue) {
            this.childValue = childValue;
        }

        @Override
        public void setInherited(int inherited) {
            inheritedSetterCalls++;
            super.setInherited(inherited);
        }

        public int getInheritedSetterCalls() {
            return inheritedSetterCalls;
        }
    }
}
