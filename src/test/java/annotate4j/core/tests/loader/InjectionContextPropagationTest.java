package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.Inject;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;

/**
 * Issue 22: the injection context must survive the whole descendant chain.
 *
 * <p>{@code InputStreamLoader.load()} used to reset {@code isNeedInjection = false} at the
 * start of EVERY field iteration. A nested structure that inherited an injection context
 * (the {@code injectedVariable} map copied by {@code clone()}) therefore lost the
 * {@code isNeedInjection} flag on its very first field, and — unless that field carried its
 * own {@code @Inject} — every deeper descendant was created without
 * {@code injectVariable(...)} being called on it: the values stopped one nesting level below
 * the {@code @Inject} declaration instead of propagating to the whole subtree.
 *
 * <p>These tests pin the contract described in
 * docs/design/01-binary-loading-architecture.md ("Injection"): a value read once at the top
 * is available deep in the tree, while values a child adds stay inside the child's own
 * subtree.
 *
 * @author Eugene Savin
 */
public class InjectionContextPropagationTest {

    @Test
    public void testInjectedValueReachesDescendantBeyondOneNestedField() throws Exception {
        // the reproduction from the issue: root.token = 7, root.first @Inject("token"),
        // middle.nested carries NO @Inject — leaf must still receive token = 7
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(buf);
        dos.writeInt(7);   // root.token
        dos.writeInt(11);  // middle.middleValue
        dos.writeInt(22);  // leaf.leafValue

        DeepRoot root = new DeepRoot();
        Object result = new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), root).load();

        Assert.assertSame(result, root);
        Assert.assertEquals(root.getToken(), 7, "the root's own field must be read");
        Assert.assertEquals(root.getFirst().getMiddleValue(), 11,
                "the middle structure's own field must be read");
        Assert.assertEquals(root.getFirst().getNested().getLeafValue(), 22,
                "the leaf structure's own field must be read");
        Assert.assertEquals(root.getFirst().getNested().getToken(), Integer.valueOf(7),
                "an injected value must reach descendants deeper than one nested field"
                        + " without a repeated @Inject (issue 22: isNeedInjection was reset"
                        + " per field, so the inherited context was lost before the nested"
                        + " field of the middle structure)");
    }

    @Test
    public void testInjectedValueIsVisibleToEverySubsequentNestedField() throws Exception {
        // several nested fields AFTER the field that declared @Inject: the context must
        // stay active for all of them, not only until the next field iteration
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(buf);
        dos.writeInt(7);   // root.token
        dos.writeInt(1);   // middle.a
        dos.writeInt(2);   // middle.first.leafValue
        dos.writeInt(3);   // middle.b
        dos.writeInt(4);   // middle.second.leafValue

        MultiRoot root = new MultiRoot();
        new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), root).load();

        Assert.assertEquals(root.getChild().getA(), 1);
        Assert.assertEquals(root.getChild().getB(), 3);
        Assert.assertEquals(root.getChild().getFirst().getLeafValue(), 2);
        Assert.assertEquals(root.getChild().getSecond().getLeafValue(), 4);
        Assert.assertEquals(root.getChild().getFirst().getToken(), Integer.valueOf(7),
                "the first nested field after the @Inject declaration must receive the value");
        Assert.assertEquals(root.getChild().getSecond().getToken(), Integer.valueOf(7),
                "a LATER nested field of the same structure must receive the value too"
                        + " (issue 22: the flag was reset before every field)");
    }

    @Test
    public void testRepeatedInjectAnnotationsPropagateToDeeperDescendants() throws Exception {
        // a field carrying SEVERAL @Inject annotations: every declared value must travel
        // the whole descendant chain, not stop after the first nesting level
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(buf);
        dos.writeInt(7);   // root.token
        dos.writeInt(42);  // root.code
        dos.writeInt(9);   // middle.marker
        dos.writeInt(5);   // leaf.leafValue

        RepeatRoot root = new RepeatRoot();
        new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), root).load();

        Assert.assertEquals(root.getMiddle().getMarker(), 9);
        Assert.assertEquals(root.getMiddle().getLeaf().getLeafValue(), 5);
        Assert.assertEquals(root.getMiddle().getLeaf().getToken(), Integer.valueOf(7),
                "the first of several repeated @Inject values must reach a deeper descendant");
        Assert.assertEquals(root.getMiddle().getLeaf().getCode(), Integer.valueOf(42),
                "the second of several repeated @Inject values must reach a deeper descendant");
    }

    @Test
    public void testChildAddedInjectionStaysInOwnSubtreeWithDeepPropagation() throws Exception {
        // root injects 'token' into both subtrees; child1 additionally injects its own
        // 'code'. The child-added value must stay inside child1's subtree, while the
        // root-injected value must reach BOTH subtrees at any depth.
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(buf);
        dos.writeInt(7);    // root.token
        dos.writeInt(111);  // child1.code
        dos.writeInt(5);    // child1.grand.g
        dos.writeInt(9);    // child2.nested.h

        IsoRoot root = new IsoRoot();
        new InputStreamLoader(new ByteArrayInputStream(buf.toByteArray()), root).load();

        IsoGrandChild1 grand1 = root.getFirst().getGrand();
        Assert.assertEquals(grand1.getG(), 5);
        Assert.assertEquals(grand1.getToken(), Integer.valueOf(7),
                "the root-injected value must reach the deeper descendant of child1");
        Assert.assertEquals(grand1.getCode(), Integer.valueOf(111),
                "a value a child adds must stay visible to its own descendants");

        IsoGrandChild2 grand2 = root.getSecond().getNested();
        Assert.assertEquals(grand2.getH(), 9);
        Assert.assertEquals(grand2.getToken(), Integer.valueOf(7),
                "the root-injected value must reach the sibling subtree as well"
                        + " (issue 22: the sibling's nested structure was created without"
                        + " injection because the flag was reset before the nested field)");
        Assert.assertNull(grand2.getCode(),
                "a value added by child1 must NOT leak into the sibling subtree"
                        + " (the injectedVariable map stays copied per loader subtree)");
    }

    public static class DeepRoot {
        @FieldOrder(index = 1)
        private int token;

        @FieldOrder(index = 2)
        @Inject(fieldName = "token")
        private DeepMiddle first;

        public int getToken() {
            return token;
        }

        public void setToken(int token) {
            this.token = token;
        }

        public DeepMiddle getFirst() {
            return first;
        }

        public void setFirst(DeepMiddle first) {
            this.first = first;
        }
    }

    public static class DeepMiddle {
        @FieldOrder(index = 1)
        private int middleValue;

        // deliberately NO @Inject here: the inherited context must propagate anyway
        @FieldOrder(index = 2)
        private DeepLeaf nested;

        public int getMiddleValue() {
            return middleValue;
        }

        public void setMiddleValue(int middleValue) {
            this.middleValue = middleValue;
        }

        public DeepLeaf getNested() {
            return nested;
        }

        public void setNested(DeepLeaf nested) {
            this.nested = nested;
        }
    }

    public static class DeepLeaf {
        @FieldOrder(index = 1)
        private int leafValue;

        // injection target only: boxed type so the injected Integer matches exactly
        private Integer token;

        public int getLeafValue() {
            return leafValue;
        }

        public void setLeafValue(int leafValue) {
            this.leafValue = leafValue;
        }

        public Integer getToken() {
            return token;
        }

        public void setToken(Integer token) {
            this.token = token;
        }
    }

    public static class MultiRoot {
        @FieldOrder(index = 1)
        private int token;

        @FieldOrder(index = 2)
        @Inject(fieldName = "token")
        private MultiMiddle child;

        public int getToken() {
            return token;
        }

        public void setToken(int token) {
            this.token = token;
        }

        public MultiMiddle getChild() {
            return child;
        }

        public void setChild(MultiMiddle child) {
            this.child = child;
        }
    }

    public static class MultiMiddle {
        @FieldOrder(index = 1)
        private int a;

        @FieldOrder(index = 2)
        private DeepLeaf first;

        @FieldOrder(index = 3)
        private int b;

        @FieldOrder(index = 4)
        private DeepLeaf second;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }

        public DeepLeaf getFirst() {
            return first;
        }

        public void setFirst(DeepLeaf first) {
            this.first = first;
        }

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }

        public DeepLeaf getSecond() {
            return second;
        }

        public void setSecond(DeepLeaf second) {
            this.second = second;
        }
    }

    public static class RepeatRoot {
        @FieldOrder(index = 1)
        private int token;

        @FieldOrder(index = 2)
        private int code;

        @FieldOrder(index = 3)
        @Inject(fieldName = "token")
        @Inject(fieldName = "code")
        private RepeatMiddle middle;

        public int getToken() {
            return token;
        }

        public void setToken(int token) {
            this.token = token;
        }

        public int getCode() {
            return code;
        }

        public void setCode(int code) {
            this.code = code;
        }

        public RepeatMiddle getMiddle() {
            return middle;
        }

        public void setMiddle(RepeatMiddle middle) {
            this.middle = middle;
        }
    }

    public static class RepeatMiddle {
        @FieldOrder(index = 1)
        private int marker;

        // deliberately NO @Inject here: both repeated values must propagate anyway
        @FieldOrder(index = 2)
        private RepeatLeaf leaf;

        public int getMarker() {
            return marker;
        }

        public void setMarker(int marker) {
            this.marker = marker;
        }

        public RepeatLeaf getLeaf() {
            return leaf;
        }

        public void setLeaf(RepeatLeaf leaf) {
            this.leaf = leaf;
        }
    }

    public static class RepeatLeaf {
        @FieldOrder(index = 1)
        private int leafValue;

        // injection targets only: boxed types so the injected Integers match exactly
        private Integer token;
        private Integer code;

        public int getLeafValue() {
            return leafValue;
        }

        public void setLeafValue(int leafValue) {
            this.leafValue = leafValue;
        }

        public Integer getToken() {
            return token;
        }

        public void setToken(Integer token) {
            this.token = token;
        }

        public Integer getCode() {
            return code;
        }

        public void setCode(Integer code) {
            this.code = code;
        }
    }

    public static class IsoRoot {
        @FieldOrder(index = 1)
        private int token;

        @FieldOrder(index = 2)
        @Inject(fieldName = "token")
        private IsoChild1 first;

        // deliberately NO @Inject here: the root's own context must still reach this subtree
        @FieldOrder(index = 3)
        private IsoChild2 second;

        public int getToken() {
            return token;
        }

        public void setToken(int token) {
            this.token = token;
        }

        public IsoChild1 getFirst() {
            return first;
        }

        public void setFirst(IsoChild1 first) {
            this.first = first;
        }

        public IsoChild2 getSecond() {
            return second;
        }

        public void setSecond(IsoChild2 second) {
            this.second = second;
        }
    }

    public static class IsoChild1 {
        @FieldOrder(index = 1)
        private int code;

        @FieldOrder(index = 2)
        @Inject(fieldName = "code")
        private IsoGrandChild1 grand;

        public int getCode() {
            return code;
        }

        public void setCode(int code) {
            this.code = code;
        }

        public IsoGrandChild1 getGrand() {
            return grand;
        }

        public void setGrand(IsoGrandChild1 grand) {
            this.grand = grand;
        }
    }

    public static class IsoGrandChild1 {
        @FieldOrder(index = 1)
        private int g;

        // injection targets only: boxed types so the injected Integers match exactly
        private Integer token;
        private Integer code;

        public int getG() {
            return g;
        }

        public void setG(int g) {
            this.g = g;
        }

        public Integer getToken() {
            return token;
        }

        public void setToken(Integer token) {
            this.token = token;
        }

        public Integer getCode() {
            return code;
        }

        public void setCode(Integer code) {
            this.code = code;
        }
    }

    public static class IsoChild2 {
        // deliberately NO @Inject here: the root's context must propagate through this
        // field to the nested structure
        @FieldOrder(index = 1)
        private IsoGrandChild2 nested;

        public IsoGrandChild2 getNested() {
            return nested;
        }

        public void setNested(IsoGrandChild2 nested) {
            this.nested = nested;
        }
    }

    public static class IsoGrandChild2 {
        @FieldOrder(index = 1)
        private int h;

        // injection targets only: 'token' must arrive from the root context, 'code' must
        // NOT leak in from the sibling subtree of child1
        private Integer token;
        private Integer code;

        public int getH() {
            return h;
        }

        public void setH(int h) {
            this.h = h;
        }

        public Integer getToken() {
            return token;
        }

        public void setToken(Integer token) {
            this.token = token;
        }

        public Integer getCode() {
            return code;
        }

        public void setCode(Integer code) {
            this.code = code;
        }
    }
}
