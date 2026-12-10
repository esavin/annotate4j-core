package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.exceptions.ResolveException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Counters of the injection setter cache (loader performance plan, task B.2): the setter
 * that accepts an injected value is resolved by reflection once per (receiver class,
 * field name, value class) key and reused by every further injection. Without the cache
 * every nested instance of a load looked it up again — and threw and caught a
 * {@code NoSuchMethodException} in every class that has no setter for the injected key,
 * which is the normal case.
 *
 * <p>Performance is checked by counters, never by time. The counters are the package-private
 * fields of {@link MemberCache} and are reset before every test. A test that expects exact
 * numbers relies on a cold cache for its keys: the structure classes are declared in this
 * test class and requested by no other test, and the keys of one such test are requested
 * by no other test method either, so the numbers hold in any test order.
 *
 * @author Eugene Savin
 */
public class MemberCacheInjectionSetterCacheTest {

    /** The keys one load of a {@link ListRoot} resolves: (Plain, "token", Integer). */
    private static final long LIST_ROOT_KEYS = 1L;
    /**
     * The keys one load of a {@link TreeRoot} resolves — one value that two classes
     * accept: (Node, "tag", String) and (Leaf, "tag", String).
     */
    private static final long TREE_KEYS = 2L;

    @BeforeMethod
    public void resetCounters() {
        MemberCache.resetCounters();
    }

    /**
     * A thousand nested instances of a class that has no setter for the injected key.
     * "No setter" is a result of the cache like any other: the key is resolved once, by
     * the warm-up load, and the thousand further instances resolve nothing. The WARNING
     * that names the missing setter (issue 13) is still logged — once per load tree, not
     * once per instance (plan task 5.2).
     */
    @Test
    public void testThousandNestedInstancesWithoutSetterResolveTheKeyOnce() throws Exception {
        Logger logger = Logger.getLogger(InputStreamLoader.class.getName());
        Level previousLevel = logger.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = warningCollectingHandler(records);
        logger.addHandler(handler);
        logger.setLevel(Level.WARNING);
        try {
            // the warm-up load on the cold cache: one child without the setter
            ListRoot warmUp = load(listRoot(999, new int[]{0}), new ListRoot());
            Assert.assertEquals(warmUp.getToken(), 999, "the root's own field must be read");
            assertChildren(warmUp, 1);
            long resolvedByWarmUp = MemberCache.injectionSettersComputed.sum();

            // a thousand further instances of the class without the setter
            int[] values = new int[1000];
            for (int i = 0; i < values.length; i++) {
                values[i] = i;
            }
            ListRoot loaded = load(listRoot(999, values), new ListRoot());
            Assert.assertEquals(loaded.getToken(), 999, "the root's own field must be read");
            assertChildren(loaded, 1000);
            Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - resolvedByWarmUp, 0L,
                    "a thousand further nested instances without the setter must resolve nothing:"
                            + " 'no suitable setter' is a cached answer");
            Assert.assertEquals(resolvedByWarmUp, LIST_ROOT_KEYS,
                    "the warm-up load must resolve the one key of the structure once");

            Assert.assertEquals(missingSetterWarnings(records, Plain.class), 2,
                    "one WARNING per load tree — two load trees here — never one per instance:"
                            + " the warn-once set of the load tree is not replaced by the cache");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }

    /**
     * An injected value that several classes accept: a structure tree in which two classes
     * declare the setter for the injected key. Every (receiver class, name, value class)
     * key is resolved once — by the warm-up load — and a thousand further loads resolve
     * nothing, while every instance of every load still receives the value.
     */
    @Test
    public void testInjectedValueThatSeveralClassesAcceptIsResolvedOnce() throws Exception {
        // the warm-up load on the cold cache
        TreeRoot warmUp = load(tree("tag", 1, 2), new TreeRoot());
        assertTree(warmUp, "tag", 1, 2);
        long resolvedByWarmUp = MemberCache.injectionSettersComputed.sum();

        for (int i = 0; i < 1000; i++) {
            assertTree(load(tree("tag" + i, i, -i), new TreeRoot()), "tag" + i, i, -i);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - resolvedByWarmUp, 0L,
                "a thousand further loads must resolve nothing: the entries of the keys are reused");
        Assert.assertEquals(resolvedByWarmUp, TREE_KEYS,
                "the warm-up load must resolve the injected value once per (receiver class, name,"
                        + " value class): the node and the leaf accept it");
    }

    /**
     * An ambiguous injection — two incomparable overloads accept the value (issue 27) — is
     * a failed resolution: it throws on every call with the identical message, no setter
     * is invoked, and it is neither counted nor cached.
     */
    @Test
    public void testAmbiguousInjectionThrowsOnEveryCallAndIsNotCounted() {
        Map<String, Object> injectedVariable = new HashMap<>();
        injectedVariable.put("value", "a String is both Serializable and Comparable");

        String previousMessage = null;
        for (int call = 1; call <= 3; call++) {
            AmbiguousTarget target = new AmbiguousTarget();
            try {
                InputStreamLoader.injectVariable(target, injectedVariable);
                Assert.fail("call " + call + " must fail: the injection is ambiguous (issue 27)");
            } catch (ResolveException e) {
                Assert.assertTrue(e.getMessage().startsWith("Ambiguous injection of field 'value' into class "),
                        "the message must name the injected field, got: " + e.getMessage());
                if (previousMessage != null) {
                    Assert.assertEquals(e.getMessage(), previousMessage,
                            "call " + call + " must throw the identical message");
                }
                previousMessage = e.getMessage();
            }
            Assert.assertNull(target.getChosen(), "call " + call + ": no setter may be invoked");
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L,
                "a lookup that throws is not counted");
    }

    private static void assertChildren(ListRoot root, int childCount) {
        Assert.assertEquals(root.getCount(), childCount, "the counter field");
        Assert.assertEquals(root.getChildren().size(), childCount, "the number of the children read");
        for (int i = 0; i < childCount; i++) {
            Assert.assertEquals(root.getChildren().get(i).getValue(), i, "the field of child " + i);
        }
    }

    private static void assertTree(TreeRoot root, String tag, int first, int second) {
        Assert.assertEquals(root.getTag(), tag, "the root's own field must be read");
        Node node = root.getNode();
        Assert.assertNotNull(node, "the nested node must be read");
        Assert.assertEquals(node.getTag(), tag, "the node must receive the injected value");
        Assert.assertEquals(node.getFirst().getTag(), tag, "the first leaf must receive the injected value");
        Assert.assertEquals(node.getSecond().getTag(), tag, "the second leaf must receive the injected value");
        Assert.assertEquals(node.getFirst().getValue(), first, "the field of the first leaf");
        Assert.assertEquals(node.getSecond().getValue(), second, "the field of the second leaf");
    }

    private static int missingSetterWarnings(List<LogRecord> records, Class<?> targetClass) {
        int warnings = 0;
        for (LogRecord record : records) {
            if (record.getLevel().intValue() == Level.WARNING.intValue() && record.getMessage() != null
                    && record.getMessage().equals("Can not inject variable 'token' into "
                    + targetClass.getName() + ": no suitable setter found")) {
                warnings++;
            }
        }
        return warnings;
    }

    private static Handler warningCollectingHandler(List<LogRecord> records) {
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
        return handler;
    }

    @SuppressWarnings("unchecked")
    private static <T> T load(byte[] data, T instance) throws FieldReadException {
        return (T) new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    /** The stream of a {@link ListRoot}: the token, the counter, then one {@code int} per child. */
    private static byte[] listRoot(int token, int[] childValues) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(token);
        out.writeInt(childValues.length);
        for (int value : childValues) {
            out.writeInt(value);
        }
        return buf.toByteArray();
    }

    /** The stream of a {@link TreeRoot}: the tag, then the field of each leaf of the node. */
    private static byte[] tree(String tag, int first, int second) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.write(tag.getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(first);
        out.writeInt(second);
        return buf.toByteArray();
    }

    /**
     * Reads a token and broadcasts it to a list of children. Its one key belongs to
     * {@link #testThousandNestedInstancesWithoutSetterResolveTheKeyOnce} alone.
     */
    public static class ListRoot {
        @FieldOrder(index = 1)
        private int token;
        @FieldOrder(index = 2)
        private int count;
        @FieldOrder(index = 3)
        @ContainerSize(fieldName = "count")
        @Inject(fieldName = "token")
        private List<Plain> children = new ArrayList<>();

        public int getToken() {
            return token;
        }

        public void setToken(int token) {
            this.token = token;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Plain> getChildren() {
            return children;
        }

        public void setChildren(List<Plain> children) {
            this.children = children;
        }
    }

    /** Has no setter for the injected {@code token}: the WARNING of issue 13 is logged for it. */
    public static class Plain {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /**
     * Reads a tag and injects it into a tree of two classes that both accept it. Its keys
     * — and those of {@link Node} and {@link Leaf} — belong to
     * {@link #testInjectedValueThatSeveralClassesAcceptIsResolvedOnce} alone.
     */
    public static class TreeRoot {
        @FieldOrder(index = 1)
        private String tag;
        @FieldOrder(index = 2)
        @Inject(fieldName = "tag")
        private Node node;

        public String getTag() {
            return tag;
        }

        public void setTag(String tag) {
            this.tag = tag;
        }

        public Node getNode() {
            return node;
        }

        public void setNode(Node node) {
            this.node = node;
        }
    }

    /** The node of the tree: accepts the injected value and holds two leaves that accept it too. */
    public static class Node {
        @FieldOrder(index = 1)
        private Leaf first;
        @FieldOrder(index = 2)
        private Leaf second;
        /** Not an ordered field: it is only ever set by the injection. */
        private String tag;

        public Leaf getFirst() {
            return first;
        }

        public void setFirst(Leaf first) {
            this.first = first;
        }

        public Leaf getSecond() {
            return second;
        }

        public void setSecond(Leaf second) {
            this.second = second;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(String tag) {
            this.tag = tag;
        }
    }

    /** A leaf of the tree: accepts the injected value as well. */
    public static class Leaf {
        @FieldOrder(index = 1)
        private int value;
        /** Not an ordered field: it is only ever set by the injection. */
        private String tag;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(String tag) {
            this.tag = tag;
        }
    }

    /** Two incomparable overloads accept a {@code String} value: the injection is ambiguous (issue 27). */
    public static class AmbiguousTarget {
        private Object chosen;

        public Object getChosen() {
            return chosen;
        }

        public void setValue(Serializable value) {
            chosen = "serializable: " + value;
        }

        public void setValue(Comparable<?> value) {
            chosen = "comparable: " + value;
        }
    }
}
