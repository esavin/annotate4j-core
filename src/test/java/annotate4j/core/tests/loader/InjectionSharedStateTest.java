package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Issue 13: injection shared mutable state.
 *
 * <p>Three defects are pinned here:
 * <ol>
 * <li>The {@code injectedVariable} map was shared by reference across the whole loader
 * clone tree, so an injection added by a nested (child) structure leaked back into the
 * parent's map and from there into sibling subtrees. The map must be scoped per loader
 * subtree: children receive a copy, additions stay visible to the child's own
 * descendants only.</li>
 * <li>{@code InputStreamLoader.injectVariable} recognised collection values by comparing
 * the class name string {@code "java.util.ArrayList"} and substituting {@code List.class},
 * so a value of any other {@code List} implementation (e.g. {@code LinkedList}) never
 * matched a {@code setX(List)} setter. Setter resolution must be: exact type match first,
 * then a scan by setter name with assignability.</li>
 * <li>A missing injection-target setter (a typo in {@code @Inject.fieldName}) was swallowed
 * by an empty catch. It must at least be logged as a {@code WARNING} naming the field.</li>
 * </ol>
 *
 * @author Eugene Savin
 */
public class InjectionSharedStateTest {

    @Test
    public void testChildAddedInjectionIsNotVisibleToParentAndSibling() throws Exception {
        // stream (big-endian ints): parent.token=999, child1.code=111, grandChild.g=5,
        // child2.payload=42
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(buf);
        dos.writeInt(999);
        dos.writeInt(111);
        dos.writeInt(5);
        dos.writeInt(42);

        ParentStructure parent = new ParentStructure();
        Object result = new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), parent).load();

        Assert.assertSame(result, parent);
        Assert.assertEquals(parent.getToken(), 999, "the parent's own field must be read");
        Assert.assertEquals(parent.getChild1().getCode(), 111, "child1's own field must be read");
        Assert.assertEquals(parent.getChild1().getGrandChild().getG(), 5,
                "grandChild's own field must be read");
        Assert.assertEquals(parent.getChild2().getPayload(), 42, "child2's own field must be read");

        Assert.assertEquals(parent.getChild1().getGrandChild().getCode(), Integer.valueOf(111),
                "an injection added by a structure must stay visible to its own descendants: "
                        + "child1 added 'code'=111, so grandChild must receive it");

        Assert.assertEquals(parent.getChild2().getCode(), Integer.valueOf(777),
                "an injection added by child1 must not leak through the shared map into the "
                        + "parent's context and from there into the sibling child2 (issue 13): "
                        + "child2's 'code' must come from the parent's own getter (777), not "
                        + "from child1's leaked value (111)");
    }

    @Test
    public void testInjectionIntoListSetterAcceptsLinkedListValue() throws Exception {
        Map<String, Object> injectedVariable = new HashMap<>();
        LinkedList<String> value = new LinkedList<>(List.of("a", "b"));
        injectedVariable.put("items", value);

        ListTarget target = new ListTarget();
        InputStreamLoader.injectVariable(target, injectedVariable);

        Assert.assertSame(target.getItems(), value,
                "a setItems(List) setter must accept a LinkedList value (issue 13: only "
                        + "java.util.ArrayList was recognised, by class-name string)");
    }

    @Test
    public void testInjectionIntoListSetterStillAcceptsArrayListValue() throws Exception {
        Map<String, Object> injectedVariable = new HashMap<>();
        ArrayList<String> value = new ArrayList<>(List.of("a", "b"));
        injectedVariable.put("items", value);

        ListTarget target = new ListTarget();
        InputStreamLoader.injectVariable(target, injectedVariable);

        Assert.assertSame(target.getItems(), value,
                "the previously supported ArrayList value must keep working");
    }

    @Test
    public void testMissingInjectionSetterIsLoggedAsWarning() throws Exception {
        Logger logger = Logger.getLogger(InputStreamLoader.class.getName());
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        handler.setLevel(Level.WARNING);
        logger.addHandler(handler);
        logger.setLevel(Level.WARNING);
        try {
            Map<String, Object> injectedVariable = new HashMap<>();
            injectedVariable.put("typoField", Integer.valueOf(123));

            InputStreamLoader.injectVariable(new NoSetterTarget(), injectedVariable);

            boolean warned = false;
            for (LogRecord record : records) {
                if (record.getLevel().intValue() == Level.WARNING.intValue()
                        && record.getMessage() != null && record.getMessage().contains("typoField")) {
                    warned = true;
                }
            }
            Assert.assertTrue(warned, "a missing injection-target setter must be logged as a "
                    + "WARNING naming the field (issue 13: the NoSuchMethodException was "
                    + "swallowed by an empty catch, so a typo in @Inject.fieldName was "
                    + "undiscoverable)");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    public static class ParentStructure {
        @FieldOrder(index = 1)
        private int token;

        @FieldOrder(index = 2)
        @Inject(fieldName = "token")
        private ChildStructure1 child1;

        @FieldOrder(index = 3)
        @Inject(fieldName = "code")
        private ChildStructure2 child2;

        // the parent's own 'code': deliberately NOT a @FieldOrder field, so it is never
        // read from the stream — it only backs the getter the sibling's @Inject resolves
        private int code = 777;

        public int getToken() {
            return token;
        }

        public void setToken(int token) {
            this.token = token;
        }

        public ChildStructure1 getChild1() {
            return child1;
        }

        public void setChild1(ChildStructure1 child1) {
            this.child1 = child1;
        }

        public ChildStructure2 getChild2() {
            return child2;
        }

        public void setChild2(ChildStructure2 child2) {
            this.child2 = child2;
        }

        public int getCode() {
            return code;
        }
    }

    public static class ChildStructure1 {
        @FieldOrder(index = 1)
        private int code;

        @FieldOrder(index = 2)
        @Inject(fieldName = "code")
        private GrandChildStructure grandChild;

        public int getCode() {
            return code;
        }

        public void setCode(int code) {
            this.code = code;
        }

        public GrandChildStructure getGrandChild() {
            return grandChild;
        }

        public void setGrandChild(GrandChildStructure grandChild) {
            this.grandChild = grandChild;
        }
    }

    public static class GrandChildStructure {
        @FieldOrder(index = 1)
        private int g;

        // injection target only: boxed type so the injected Integer matches exactly
        private Integer code;

        public int getG() {
            return g;
        }

        public void setG(int g) {
            this.g = g;
        }

        public Integer getCode() {
            return code;
        }

        public void setCode(Integer code) {
            this.code = code;
        }
    }

    public static class ChildStructure2 {
        @FieldOrder(index = 1)
        private int payload;

        // injection target only: boxed type so the injected Integer matches exactly
        private Integer code;

        public int getPayload() {
            return payload;
        }

        public void setPayload(int payload) {
            this.payload = payload;
        }

        public Integer getCode() {
            return code;
        }

        public void setCode(Integer code) {
            this.code = code;
        }
    }

    public static class ListTarget {
        private List<String> items;

        public List<String> getItems() {
            return items;
        }

        public void setItems(List<String> items) {
            this.items = items;
        }
    }

    public static class NoSetterTarget {
        // no setTypoField: the injection key matches nothing in this class
    }
}
