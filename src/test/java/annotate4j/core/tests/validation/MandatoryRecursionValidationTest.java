package annotate4j.core.tests.validation;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.validation.ValidatorImpl;
import annotate4j.core.validation.exceptions.ValidationException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;

/**
 * Regression tests for issue 02, validation part: a type graph whose cycle consists only
 * of mandatory edges (nested-structure fields, which are read unconditionally and have no
 * presence marker) has no base case and must be rejected by the validator — otherwise the
 * loader recurses until {@code StackOverflowError} (see
 * {@code annotate4j.core.tests.loader.RecursiveStructureDepthTest}).
 *
 * <p>Not every cyclic graph is rejected: a cycle that passes through a container edge
 * (List/Map/array element) has a base case — an empty container terminates the recursion —
 * and must keep validating.
 *
 * @author Eugene Savin
 */
public class MandatoryRecursionValidationTest {

    @Test
    public void testDirectMandatorySelfRecursionIsRejected() {
        expectMandatoryRecursion(SelfOnly.class);
    }

    @Test
    public void testIndirectMandatoryRecursionIsRejected() {
        expectMandatoryRecursion(MutualA.class);
    }

    @Test
    public void testRecursionThroughContainerIsAllowed() throws ValidationException {
        // the recursion goes through a List: an empty children list is the base case
        new ValidatorImpl().validate(ListNode.class);
    }

    @Test
    public void testMixedCycleThroughContainerIsAllowed() throws ValidationException {
        // ContainerCycleA -> ContainerCycleB is a container edge (base case: an empty
        // list), ContainerCycleB -> ContainerCycleA is a mandatory field: the cycle as a
        // whole can terminate, so it must validate
        new ValidatorImpl().validate(ContainerCycleA.class);
    }

    private static void expectMandatoryRecursion(Class clazz) {
        try {
            new ValidatorImpl().validate(clazz);
            Assert.fail("the validator must reject the mandatory recursion of "
                    + clazz.getName() + ": the structure has no base case and loading it "
                    + "never terminates");
        } catch (ValidationException e) {
            String message = e.getMessage();
            Assert.assertNotNull(message, "the recursion error must have a message");
            Assert.assertTrue(message.contains("recursion") || message.contains("recursive"),
                    "the error must explain the mandatory recursion, got: " + message);
        }
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    /**
     * The structure from the issue 02 reproduction: a mandatory (unconditional) field of
     * the structure's own type — no base case, no presence marker.
     */
    public static class SelfOnly {
        @FieldOrder(index = 1)
        private SelfOnly next;

        public SelfOnly getNext() {
            return next;
        }

        public void setNext(SelfOnly next) {
            this.next = next;
        }
    }

    /** One half of an indirect mandatory recursion: A -> B -> A. */
    public static class MutualA {
        @FieldOrder(index = 1)
        private MutualB b;

        public MutualB getB() {
            return b;
        }

        public void setB(MutualB b) {
            this.b = b;
        }
    }

    /** The other half of the indirect mandatory recursion: A -> B -> A. */
    public static class MutualB {
        @FieldOrder(index = 1)
        private MutualA a;

        public MutualA getA() {
            return a;
        }

        public void setA(MutualA a) {
            this.a = a;
        }
    }

    /** A self-recursion with a base case: the children list may be empty. */
    public static class ListNode {
        @FieldOrder(index = 1)
        private int value;

        @FieldOrder(index = 2)
        private int childCount;

        @FieldOrder(index = 3)
        @ContainerSize(fieldName = "childCount")
        private List<ListNode> children;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        public int getChildCount() {
            return childCount;
        }

        public void setChildCount(int childCount) {
            this.childCount = childCount;
        }

        public List<ListNode> getChildren() {
            return children;
        }

        public void setChildren(List<ListNode> children) {
            this.children = children;
        }
    }

    /** The container half of an allowed mixed cycle: A -> List&lt;B&gt; -> A. */
    public static class ContainerCycleA {
        @FieldOrder(index = 1)
        private int childCount;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "childCount")
        private List<ContainerCycleB> children;

        public int getChildCount() {
            return childCount;
        }

        public void setChildCount(int childCount) {
            this.childCount = childCount;
        }

        public List<ContainerCycleB> getChildren() {
            return children;
        }

        public void setChildren(List<ContainerCycleB> children) {
            this.children = children;
        }
    }

    /** The mandatory half of an allowed mixed cycle: A -> List&lt;B&gt; -> A. */
    public static class ContainerCycleB {
        @FieldOrder(index = 1)
        private ContainerCycleA parent;

        public ContainerCycleA getParent() {
            return parent;
        }

        public void setParent(ContainerCycleA parent) {
            this.parent = parent;
        }
    }
}
