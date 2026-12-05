package annotate4j.core.tests.validation;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An until-EOF container consumes everything up to the end of the stream, so it can only be
 * the last thing a structure reads. The other validators look at one field or one class at a
 * time and used to accept misplaced until-EOF containers: such a structure dumps fine and
 * can never be loaded back - the fields after the container fail with an unexpected end of
 * stream.
 *
 * @author Eugene Savin
 */
public class UntilEofPlacementValidationTest {

    private interface ValidationCall {
        void run() throws Exception;
    }

    // ------------------------------------------------------------------
    // the top-level structure
    // ------------------------------------------------------------------

    @Test
    public void testUntilEofContainerFollowedByAFieldIsRejected() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        expectMisplaced(() -> validator.validate(EofNotLast.class), EofNotLast.class, "rest", "trailer");
        expectMisplaced(() -> validator.validateForLoad(EofNotLast.class), EofNotLast.class, "rest", "trailer");
        expectMisplaced(() -> validator.validateForDump(EofNotLast.class), EofNotLast.class, "rest", "trailer");
    }

    @Test
    public void testUntilEofContainerAsTheLastFieldIsAccepted() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        validator.validate(EofLast.class);
        validator.validateForLoad(EofLast.class);
        validator.validateForDump(EofLast.class);
    }

    @Test
    public void testWhyItIsRejected() throws Exception {
        // the structure dumps without complaining and can never be loaded back: the
        // trailer is written behind the until-EOF container, which swallows it
        EofNotLast structure = new EofNotLast();
        structure.getRest().addAll(List.of(1, 2));
        structure.setTrailer(7);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new OutputStreamBuilder(out).dump(structure);
        try {
            new InputStreamLoader(new ByteArrayInputStream(out.toByteArray()), new EofNotLast()).load();
            Assert.fail("the trailer after an until-EOF container can never be read");
        } catch (FieldReadException e) {
            Assert.assertTrue(e.isStreamEof(), "the failure is the end of the stream, got: " + e.getMessage());
        }
    }

    @Test
    public void testLastFieldRoundTrips() throws Exception {
        EofLast structure = new EofLast();
        structure.setHeader(5);
        structure.getRest().addAll(List.of(1, 2, 3));
        Object loaded = roundTrip(structure, new EofLast());
        Assert.assertEquals(((EofLast) loaded).getHeader(), 5);
        Assert.assertEquals(((EofLast) loaded).getRest(), List.of(1, 2, 3));
    }

    // ------------------------------------------------------------------
    // nested structures
    // ------------------------------------------------------------------

    @Test
    public void testNestedStructureEndingItsParentIsAccepted() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        validator.validate(EofOuterLast.class);
        validator.validateForDump(EofOuterLast.class);
        EofOuterLast structure = new EofOuterLast();
        structure.setHeader(2);
        structure.setInner(new EofInner());
        structure.getInner().getRest().addAll(List.of(9, 8));
        EofOuterLast loaded = (EofOuterLast) roundTrip(structure, new EofOuterLast());
        Assert.assertEquals(loaded.getHeader(), 2);
        Assert.assertEquals(loaded.getInner().getRest(), List.of(9, 8));
    }

    @Test
    public void testNestedStructureFollowedByAFieldIsRejected() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        expectMisplaced(() -> validator.validate(EofOuterNotLast.class), EofOuterNotLast.class, "inner", null);
        // the nested structure alone is fine: the placement in its parent is the problem
        validator.validate(EofInner.class);
    }

    @Test
    public void testUntilEofInsideAContainerElementTypeIsRejected() throws Exception {
        // even as the very last field: the list reads its elements one after another, so
        // the first element's until-EOF container swallows all the following ones
        ValidatorImpl validator = new ValidatorImpl();
        expectMisplaced(() -> validator.validate(EofInList.class), EofInList.class, "items", null);
        expectMisplaced(() -> validator.validate(EofInArray.class), EofInArray.class, "items", null);
        expectMisplaced(() -> validator.validate(EofInMap.class), EofInMap.class, "table", null);
    }

    @Test
    public void testUntilEofNotLastInsideANestedStructureIsRejected() throws Exception {
        // the nested structure is the last field of its parent, but it does not end with
        // the until-EOF container itself
        expectMisplaced(() -> new ValidatorImpl().validate(OuterOfBrokenInner.class),
                BrokenInner.class, "rest", "tail");
    }

    @Test
    public void testChainOfLastFieldsIsAcceptedAndABrokenChainIsRejected() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        // Grand -> parent (last) -> inner (last) -> rest (last): the whole chain is "last"
        validator.validate(Grand.class);
        // Grand2 -> parent, then a trailer: the until-EOF container three levels down
        // would swallow it
        expectMisplaced(() -> validator.validate(Grand2.class), Grand2.class, "parent", "trailer");
        // and the same nested structure is fine as a root of its own
        validator.validate(Parent.class);
    }

    // ------------------------------------------------------------------
    // the class switch continuation
    // ------------------------------------------------------------------

    @Test
    public void testSwitchableStructureEndingWithUntilEofDependsOnItsSubclasses() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        // the subclass declares no ordered field: nothing is read after the switch
        validator.validate(SwitchRootOk.class);
        validator.validateForDump(SwitchRootOk.class);
        // the subclass declares an ordered field: it is read after the until-EOF container
        expectMisplaced(() -> validator.validate(SwitchRootBad.class), SwitchRootBad.class, "rest", null);
    }

    // ------------------------------------------------------------------
    // robustness
    // ------------------------------------------------------------------

    @Test
    public void testRecursiveTypesDoNotLoop() throws Exception {
        ValidatorImpl validator = new ValidatorImpl();
        // Node references itself through a List and holds no until-EOF container: the
        // reachability analysis must terminate with "no" for it
        validator.validate(RootOfRecursiveNodes.class);
        // the only misplaced container of this root is its own: 'rest' before 'trailer'
        expectMisplaced(() -> validator.validate(RootOfRecursiveNodesBroken.class),
                RootOfRecursiveNodesBroken.class, "rest", "trailer");

        // the same cycle with an until-EOF container behind it: the cut edge must not
        // hide the container. Inside the recursive node the container element type
        // (the node itself) reaches the until-EOF container, so 'kids' before 'rest' is
        // rejected - the cut edge answered "no", the node's own field still answered "yes"
        expectMisplaced(() -> validator.validate(RootOfEofNodes.class), NodeEof.class, "kids", "rest");
        // and from outside the node is reported, because it does reach the container
        expectMisplaced(() -> validator.validate(RootOfEofNodesBroken.class),
                RootOfEofNodesBroken.class, "node", "trailer");
    }

    @Test
    public void testNullSubclassesAreTolerated() throws Exception {
        // getSubclasses() answering null used to surface as a NullPointerException
        new ValidatorImpl().validate(NullSubclasses.class);
    }

    // ------------------------------------------------------------------
    // helpers and fixtures
    // ------------------------------------------------------------------

    private static Object roundTrip(Object structure, Object target) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new OutputStreamBuilder(out).dump(structure);
        return new InputStreamLoader(new ByteArrayInputStream(out.toByteArray()), target).load();
    }

    private static void expectMisplaced(ValidationCall call, Class<?> declaringClass,
                                        String fieldName, String followedBy) throws Exception {
        try {
            call.run();
            Assert.fail("the until-EOF container '" + fieldName + "' of " + declaringClass.getName()
                    + " is misplaced and must not pass the validation");
        } catch (ValidationException e) {
            Assert.assertEquals(e.getClass().getSimpleName(), "MisplacedUntilEofException",
                    "the exception must name the problem, got " + e.getClass().getName() + ": " + e.getMessage());
            Assert.assertTrue(e.getMessage().contains("on field " + fieldName + " of class " + declaringClass.getName()),
                    "the exception must name the field and its class, got: " + e.getMessage());
            if (followedBy != null) {
                Assert.assertTrue(e.getMessage().contains(followedBy),
                        "the message must name what is never read, got: " + e.getMessage());
            }
        }
    }

    /** The positive control: a SIZED container followed by a trailer is not affected. */
    @Test
    public void testSizedContainerFollowedByAFieldStaysAccepted() throws Exception {
        new ValidatorImpl().validate(SizedThenTrailer.class);
        SizedThenTrailer structure = new SizedThenTrailer();
        structure.getValues().addAll(List.of(1, 2));
        structure.setTrailer(7);
        SizedThenTrailer loaded = (SizedThenTrailer) roundTrip(structure, new SizedThenTrailer());
        Assert.assertEquals(loaded.getTrailer(), 7);
        Assert.assertEquals(loaded.getValues(), List.of(1, 2));
    }

    public static class EofLast {
        @FieldOrder(index = 1)
        private int header;
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();

        public int getHeader() {
            return header;
        }

        public void setHeader(int header) {
            this.header = header;
        }

        public List<Integer> getRest() {
            return rest;
        }
    }

    public static class EofNotLast {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();
        @FieldOrder(index = 2)
        private int trailer;

        public List<Integer> getRest() {
            return rest;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class EofInner {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();

        public List<Integer> getRest() {
            return rest;
        }
    }

    public static class EofOuterLast {
        @FieldOrder(index = 1)
        private int header;
        @FieldOrder(index = 2)
        private EofInner inner;

        public int getHeader() {
            return header;
        }

        public void setHeader(int header) {
            this.header = header;
        }

        public EofInner getInner() {
            return inner;
        }

        public void setInner(EofInner inner) {
            this.inner = inner;
        }
    }

    public static class EofOuterNotLast {
        @FieldOrder(index = 1)
        private EofInner inner;
        @FieldOrder(index = 2)
        private int trailer;

        public EofInner getInner() {
            return inner;
        }

        public void setInner(EofInner inner) {
            this.inner = inner;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class EofInList {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<EofInner> items = new ArrayList<EofInner>();

        public List<EofInner> getItems() {
            return items;
        }
    }

    public static class EofInArray {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private EofInner[] items;

        public EofInner[] getItems() {
            return items;
        }

        public void setItems(EofInner[] items) {
            this.items = items;
        }
    }

    public static class EofInMap {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, EofInner> table = new HashMap<String, EofInner>();

        public Map<String, EofInner> getTable() {
            return table;
        }
    }

    public static class BrokenInner {
        @FieldOrder(index = 1)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();
        @FieldOrder(index = 2)
        private int tail;

        public List<Integer> getRest() {
            return rest;
        }

        public int getTail() {
            return tail;
        }

        public void setTail(int tail) {
            this.tail = tail;
        }
    }

    public static class OuterOfBrokenInner {
        @FieldOrder(index = 1)
        private int header;
        @FieldOrder(index = 2)
        private BrokenInner inner;

        public int getHeader() {
            return header;
        }

        public void setHeader(int header) {
            this.header = header;
        }

        public BrokenInner getInner() {
            return inner;
        }

        public void setInner(BrokenInner inner) {
            this.inner = inner;
        }
    }

    /** Ends with the until-EOF structure: legal as the last field of its own parent. */
    public static class Parent {
        @FieldOrder(index = 1)
        private int value;
        @FieldOrder(index = 2)
        private EofInner inner;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        public EofInner getInner() {
            return inner;
        }

        public void setInner(EofInner inner) {
            this.inner = inner;
        }
    }

    public static class Grand {
        @FieldOrder(index = 1)
        private int header;
        @FieldOrder(index = 2)
        private Parent parent;

        public int getHeader() {
            return header;
        }

        public void setHeader(int header) {
            this.header = header;
        }

        public Parent getParent() {
            return parent;
        }

        public void setParent(Parent parent) {
            this.parent = parent;
        }
    }

    public static class Grand2 {
        @FieldOrder(index = 1)
        private Parent parent;
        @FieldOrder(index = 2)
        private int trailer;

        public Parent getParent() {
            return parent;
        }

        public void setParent(Parent parent) {
            this.parent = parent;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class SwitchRootOk implements HasSubclass<SwitchRootOk> {
        @FieldOrder(index = 1)
        private int tag;
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();

        public int getTag() {
            return tag;
        }

        public void setTag(int tag) {
            this.tag = tag;
        }

        public List<Integer> getRest() {
            return rest;
        }

        public Class<? extends SwitchRootOk> getSubclass() {
            return ChildWithoutFields.class;
        }

        public Collection<Class<? extends SwitchRootOk>> getSubclasses() {
            return List.of(ChildWithoutFields.class);
        }
    }

    /** Declares no ordered field: nothing is read after the class switch. */
    public static class ChildWithoutFields extends SwitchRootOk {
    }

    public static class SwitchRootBad implements HasSubclass<SwitchRootBad> {
        @FieldOrder(index = 1)
        private int tag;
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();

        public int getTag() {
            return tag;
        }

        public void setTag(int tag) {
            this.tag = tag;
        }

        public List<Integer> getRest() {
            return rest;
        }

        public Class<? extends SwitchRootBad> getSubclass() {
            return ChildWithFields.class;
        }

        public Collection<Class<? extends SwitchRootBad>> getSubclasses() {
            return List.of(ChildWithFields.class);
        }
    }

    /** Declares an ordered field: it would be read after the until-EOF container. */
    public static class ChildWithFields extends SwitchRootBad {
        @FieldOrder(index = 3)
        private int extra;

        public int getExtra() {
            return extra;
        }

        public void setExtra(int extra) {
            this.extra = extra;
        }
    }

    public static class Node {
        @FieldOrder(index = 1)
        @ContainerSize(value = 0)
        private List<Node> kids = new ArrayList<Node>();

        public List<Node> getKids() {
            return kids;
        }
    }

    public static class RootOfRecursiveNodes {
        @FieldOrder(index = 1)
        private Node node;
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();

        public Node getNode() {
            return node;
        }

        public void setNode(Node node) {
            this.node = node;
        }

        public List<Integer> getRest() {
            return rest;
        }
    }

    public static class RootOfRecursiveNodesBroken {
        @FieldOrder(index = 1)
        private Node node;
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();
        @FieldOrder(index = 3)
        private int trailer;

        public Node getNode() {
            return node;
        }

        public void setNode(Node node) {
            this.node = node;
        }

        public List<Integer> getRest() {
            return rest;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    /** Recursive and ending with an until-EOF container: can be neither loaded as an element nor placed before anything. */
    public static class NodeEof {
        @FieldOrder(index = 1)
        @ContainerSize(value = 0)
        private List<NodeEof> kids = new ArrayList<NodeEof>();
        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        private List<Integer> rest = new ArrayList<Integer>();

        public List<NodeEof> getKids() {
            return kids;
        }

        public List<Integer> getRest() {
            return rest;
        }
    }

    public static class RootOfEofNodes {
        @FieldOrder(index = 1)
        private NodeEof node;

        public NodeEof getNode() {
            return node;
        }

        public void setNode(NodeEof node) {
            this.node = node;
        }
    }

    public static class RootOfEofNodesBroken {
        @FieldOrder(index = 1)
        private NodeEof node;
        @FieldOrder(index = 2)
        private int trailer;

        public NodeEof getNode() {
            return node;
        }

        public void setNode(NodeEof node) {
            this.node = node;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    public static class NullSubclasses implements HasSubclass<NullSubclasses> {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        public Class<? extends NullSubclasses> getSubclass() {
            return null;
        }

        public Collection<Class<? extends NullSubclasses>> getSubclasses() {
            return null;
        }
    }

    public static class SizedThenTrailer {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private List<Integer> values = new ArrayList<Integer>();
        @FieldOrder(index = 2)
        private int trailer;

        public List<Integer> getValues() {
            return values;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

}
