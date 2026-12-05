package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.List;

/**
 * Regression tests for issue 02: a mandatory recursive structure (a nested-structure field
 * of the structure's own type, read unconditionally before any byte is consumed) made the
 * loader recurse until {@code StackOverflowError} — an {@code Error}, not the declared
 * checked {@code FieldReadException}.
 *
 * <p>The required behavior:
 * <ul>
 * <li>loading a structure whose nesting has no base case ends with a managed
 * {@code FieldReadException} that names the nesting-depth limit;</li>
 * <li>the limit is configurable ({@code setMaxNestingDepth}) and has a safe default;</li>
 * <li>the boundary is exact: nesting exactly at the limit succeeds, one level beyond it
 * fails;</li>
 * <li>recursive structures WITH a base case (recursion through a container that may be
 * empty) keep loading correctly.</li>
 * </ul>
 *
 * <p>Every reproduction test carries a {@code timeOut}: the pre-fix failure mode is an
 * unbounded recursion, so a hanging run must not block the suite.
 *
 * @author Eugene Savin
 */
public class RecursiveStructureDepthTest {

    // ------------------------------------------------------------------
    // The issue 02 reproduction: no input may lead to StackOverflowError
    // ------------------------------------------------------------------

    @Test(timeOut = 10000)
    public void testSelfOnlyLoadFailsWithManagedException() throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new SelfOnly()).load();
            Assert.fail("loading a mandatory self-recursive structure must fail with a "
                    + "managed FieldReadException, not StackOverflowError");
        } catch (FieldReadException e) {
            assertDepthMessage(e);
        }
    }

    @Test(timeOut = 10000)
    public void testSelfOnlyLoadWithConfiguredLimitFailsFast() throws Exception {
        InputStreamLoader loader =
                new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new SelfOnly());
        setMaxNestingDepth(loader, 4);
        try {
            loader.load();
            Assert.fail("loading a mandatory self-recursive structure must fail with a "
                    + "managed FieldReadException at the configured limit");
        } catch (FieldReadException e) {
            assertDepthMessage(e);
            Assert.assertTrue(e.getMessage().contains("4"),
                    "the error must name the configured limit 4, got: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Boundary of maxNestingDepth: exactly at the limit succeeds,
    // one level beyond the limit fails
    // ------------------------------------------------------------------

    @Test(timeOut = 10000)
    public void testNestingDepthAtTheLimitSucceeds() throws Exception {
        // a chain of 4 nodes nests 3 levels deep (root is level 0)
        InputStreamLoader loader =
                new InputStreamLoader(new ByteArrayInputStream(chainData(4)), new ChainNode());
        setMaxNestingDepth(loader, 3);
        ChainNode root = (ChainNode) loader.load();
        assertChain(root, 4);
    }

    @Test(timeOut = 10000)
    public void testNestingDepthBeyondTheLimitFails() throws Exception {
        InputStreamLoader loader =
                new InputStreamLoader(new ByteArrayInputStream(chainData(4)), new ChainNode());
        setMaxNestingDepth(loader, 2);
        try {
            loader.load();
            Assert.fail("a structure nested one level beyond maxNestingDepth must fail "
                    + "with a FieldReadException");
        } catch (FieldReadException e) {
            assertDepthMessage(e);
        }
    }

    @Test
    public void testDefaultLimitAllowsModerateNesting() throws Exception {
        // recursion through a container with a base case must keep working under the
        // default limit: a 50-node chain is far below any reasonable default
        ChainNode root = (ChainNode) new InputStreamLoader(
                new ByteArrayInputStream(chainData(50)), new ChainNode()).load();
        assertChain(root, 50);
    }

    @Test
    public void testNonPositiveMaxNestingDepthIsRejected() throws Exception {
        InputStreamLoader loader =
                new InputStreamLoader(new ByteArrayInputStream(new byte[0]), new ChainNode());
        try {
            setMaxNestingDepth(loader, 0);
            Assert.fail("a non-positive maxNestingDepth must be rejected");
        } catch (InvocationTargetException e) {
            Assert.assertTrue(e.getCause() instanceof IllegalArgumentException,
                    "a non-positive maxNestingDepth must be rejected with "
                            + "IllegalArgumentException, got: " + e.getCause());
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /**
     * Invokes the configurable nesting-depth limit that the issue 02 fix adds to the
     * loader. The call is reflective because the red-phase commit of these tests predates
     * the API: before the fix this lookup fails with {@code NoSuchMethodException}, which
     * is exactly the expected red-phase failure of the configuration tests.
     */
    private static void setMaxNestingDepth(InputStreamLoader loader, int maxNestingDepth)
            throws Exception {
        InputStreamLoader.class.getMethod("setMaxNestingDepth", int.class)
                .invoke(loader, maxNestingDepth);
    }

    private static void assertDepthMessage(FieldReadException e) {
        String message = e.getMessage();
        Assert.assertNotNull(message, "the nesting-depth error must have a message");
        Assert.assertTrue(message.contains("nesting depth"),
                "the error must mention the nesting depth, got: " + message);
    }

    /**
     * Encodes a linear chain of {@code nodes} {@link ChainNode}s: every node except the
     * last has exactly one child, so the chain nests {@code nodes - 1} levels deep.
     */
    private static byte[] chainData(int nodes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(bos);
        for (int i = 1; i <= nodes; i++) {
            dos.writeInt(i); // value
            dos.writeInt(i < nodes ? 1 : 0); // childCount
        }
        return bos.toByteArray();
    }

    private static void assertChain(ChainNode root, int nodes) {
        ChainNode current = root;
        for (int i = 1; i <= nodes; i++) {
            Assert.assertNotNull(current, "node " + i + " of " + nodes + " is missing");
            Assert.assertEquals(current.getValue(), i, "value of node " + i);
            Assert.assertEquals(current.getChildren().size(), i < nodes ? 1 : 0,
                    "child count of node " + i);
            if (i < nodes) {
                current = current.getChildren().get(0);
            }
        }
    }

    // ------------------------------------------------------------------
    // Test structures
    // ------------------------------------------------------------------

    /**
     * The structure from the issue 02 reproduction: the only field is a mandatory
     * (unconditional) nested structure of its own type, so there is no base case — the
     * loader recurses before reading a single byte.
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

    /**
     * A recursive structure WITH a base case: the recursion goes through a container
     * whose size comes from the {@code childCount} field, so a zero count terminates the
     * recursion. This structure must keep loading correctly.
     */
    public static class ChainNode {
        @FieldOrder(index = 1)
        private int value;

        @FieldOrder(index = 2)
        private int childCount;

        @FieldOrder(index = 3)
        @ContainerSize(fieldName = "childCount")
        private List<ChainNode> children;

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

        public List<ChainNode> getChildren() {
            return children;
        }

        public void setChildren(List<ChainNode> children) {
            this.children = children;
        }
    }
}
