package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Counters of the ordered-field cache (loader performance plan, stage A): the ordered field
 * array is computed once per (instance class, parent class) pair, and a pair that is
 * already computed examines nothing again. A failed computation (a duplicate
 * {@code @FieldOrder} index) records nothing, so it runs again on every call.
 *
 * <p>Performance is checked by counters, never by time. The counters are the package-private
 * fields of {@link MemberCache} and are reset before every test. A test that expects exact
 * numbers relies on a cold cache for its class pairs: the structure classes are declared in
 * this test class and requested by no other test, and the class pairs of one such test are
 * requested by no other test method either, so the numbers hold in any test order.
 *
 * <p>{@link MemberCache#orderedFields} is also called directly for the cases
 * {@code FieldsBuilder.buildFields} never forwards to it: a parent class that is the instance
 * class itself, {@code null} arguments, and a parent class that is not an ancestor (the check
 * lives in {@code buildFields}, before the cache).
 *
 * @author Eugene Savin
 */
public class MemberCacheCountersTest {

    /**
     * The class pairs one load of a {@link Child} meets: (Child, Object), (Parent, Object)
     * and (Grandparent, Object) — a nested structure is loaded without a parent.
     */
    private static final long CHILD_CLASS_PAIRS = 3L;
    /**
     * Declared fields examined by the three entries of a {@link Child}:
     * {@code a} | {@code b}, {@code helper} | {@code c}, {@code helperCalls}, {@code CONSTANT}.
     */
    private static final long CHILD_DECLARED_FIELDS = 6L;
    /** Of those, the fields without {@code @FieldOrder}: {@code helper}, {@code helperCalls}, {@code CONSTANT}. */
    private static final long CHILD_UNORDERED_FIELDS = 3L;

    @BeforeMethod
    public void resetCounters() {
        MemberCache.resetCounters();
    }

    @Test
    public void testThousandRecordsOfOneStructureComputeTheFieldArraysOnce() throws Exception {
        // stream (big-endian ints): b = 1, c = 2, a = 3
        byte[] record = record(1, 2, 3);

        // the warm-up load on the cold cache: every class pair of the record is computed once
        assertValues((Child) load(record, new Child()), 3, 1, 2);
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), CHILD_CLASS_PAIRS,
                "the first load must compute exactly one field array per class pair of the structure");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum(), CHILD_DECLARED_FIELDS,
                "the first load must examine the declared fields of every class of the structure once");
        Assert.assertEquals(MemberCache.unorderedFieldsExamined.sum(), CHILD_UNORDERED_FIELDS,
                "the first load must see every field without @FieldOrder exactly once");

        for (int i = 0; i < 1000; i++) {
            assertValues((Child) load(record, new Child()), 3, 1, 2);
        }
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), CHILD_CLASS_PAIRS,
                "a thousand further records of the same structure must compute no field array: "
                        + "the arrays of the class pairs are reused");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum(), CHILD_DECLARED_FIELDS,
                "a thousand further records must examine no declared field");
        Assert.assertEquals(MemberCache.unorderedFieldsExamined.sum(), CHILD_UNORDERED_FIELDS,
                "a thousand further records must see no field without @FieldOrder again");
    }

    /**
     * Several threads load the same structure at the same time on a cold cache: no load
     * fails (in particular the entry of a class takes the fields of its superclasses from
     * their own entries from inside {@code computeIfAbsent}), every loaded record equals
     * the record of a sequential load, and the computation ran once per class pair however
     * many threads asked for a pair at once.
     */
    @Test
    public void testConcurrentLoadsOfTheSameStructureComputeEachClassPairOnce() throws Exception {
        final int threadCount = 8;
        final int loadsPerThread = 50;
        final byte[] record = record(1, 2, 3);
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final RacingChild[][] loaded = new RacingChild[threadCount][loadsPerThread];
        Thread[] threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; i++) {
            final int threadIndex = i;
            threads[i] = new Thread(() -> {
                try {
                    start.await();
                    for (int j = 0; j < loadsPerThread; j++) {
                        loaded[threadIndex][j] = (RacingChild) load(record, new RacingChild());
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            });
            threads[i].start();
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        if (failure.get() != null) {
            throw new AssertionError("concurrent loads of one structure must not fail", failure.get());
        }

        // the sequential load after the race: on the warm cache it computes nothing more
        RacingChild reference = (RacingChild) load(record, new RacingChild());
        assertValues(reference, 3, 1, 2);
        for (RacingChild[] loadedByOneThread : loaded) {
            for (RacingChild child : loadedByOneThread) {
                Assert.assertNotNull(child, "every load of every thread must return its record");
                assertValues(child, reference.getA(), reference.getB(), reference.getC());
            }
        }
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), CHILD_CLASS_PAIRS,
                "the computation must run once per class pair, however many threads ask for a pair at once");
    }

    /**
     * The parent class is part of the key: the same child class below the grandparent and
     * below the parent are entries of their own (two arrays and one array), computed once
     * however often they are asked for. These pairs are met by no load, so the numbers do
     * not depend on the other tests of this class.
     */
    @Test
    public void testEveryParentClassIsACacheEntryOfItsOwn() {
        for (int i = 0; i < 1000; i++) {
            // below the grandparent: the entries (Child, Grandparent) and (Parent, Grandparent)
            Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), new Grandparent())),
                    new String[]{"b", "c"}, "the part of the chain below the grandparent");
            // below the parent: the entry (Child, Parent)
            Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new Child(), new Parent())),
                    new String[]{"c"}, "the part of the chain below the parent");
        }
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 3L,
                "three class pairs asked for a thousand times must be computed three times");
    }

    @Test
    public void testDuplicateIndexThrowsTheSameMessageOnEveryCallAndIsNotCached() {
        // two fields of one class
        assertDuplicateIsNotCached(new DuplicateInOneClass(), "Duplicate @FieldOrder index 1: fields 'first' and "
                + "'second' in class " + DuplicateInOneClass.class.getName());
        // a field of the class against an inherited one
        assertDuplicateIsNotCached(new DuplicateAgainstInherited(), "Duplicate @FieldOrder index 1: fields 'base' and "
                + "'own' in class " + DuplicateAgainstInherited.class.getName());
        // two inherited fields: the exception names the class that declares them, not the asked one
        assertDuplicateIsNotCached(new DuplicateGrandchild(), "Duplicate @FieldOrder index 1: fields 'one' and "
                + "'two' in class " + DuplicateInBase.class.getName());

        // the duplicate sits above those boundaries: the parts below it are not affected
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new DuplicateMiddle(), new DuplicateInBase())),
                new String[]{"middle"}, "the fields below the class with the duplicate");
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new DuplicateGrandchild(), new DuplicateMiddle())),
                new String[]{"own"}, "the fields below the middle class");
    }

    @Test
    public void testForeignParentIsRejectedBeforeTheCache() {
        try {
            FieldsBuilder.buildFields(new Child(), "not a parent");
            Assert.fail("a parent object outside the instance hierarchy must be rejected");
        } catch (IllegalArgumentException e) {
            Assert.assertEquals(e.getMessage(),
                    "parent class java.lang.String is not an ancestor of " + Child.class.getName(),
                    "the message must name the parent class and the instance class");
        }
        assertNoCounters();
    }

    @Test
    public void testParentOfTheSameClassReturnsNoFieldsBeforeTheCache() {
        Assert.assertEquals(FieldsBuilder.buildFields(new Child(), new Child()).length, 0,
                "nothing is declared below the class of the instance itself (issue 25)");
        // the Class-object form of the instance parameter behaves the same way
        Assert.assertEquals(FieldsBuilder.buildFields(Child.class, new Child()).length, 0,
                "nothing is declared below the class of the instance itself (issue 25)");
        assertNoCounters();
    }

    /**
     * The public entry point of the cache answers the same-class case itself. It is
     * reachable directly only ({@code FieldsBuilder.buildFields} returns before the cache),
     * and without the check the walk would never meet its boundary and order the whole
     * hierarchy.
     */
    @Test
    public void testSameClassEndsTheWalkBeforeTheCache() {
        Assert.assertEquals(MemberCache.orderedFields(Child.class, Child.class).length, 0,
                "nothing is declared below the class itself (issue 25)");
        assertNoCounters();
    }

    @Test
    public void testNullArgumentsAreRejected() {
        try {
            MemberCache.orderedFields(null, Object.class);
            Assert.fail("a null instance class must be rejected");
        } catch (NullPointerException e) {
            Assert.assertTrue(e.getMessage().contains("instanceClass"),
                    "the message must name the null argument, was: " + e.getMessage());
        }
        try {
            MemberCache.orderedFields(Child.class, null);
            Assert.fail("a null parent class must be rejected");
        } catch (NullPointerException e) {
            Assert.assertTrue(e.getMessage().contains("parentClass"),
                    "the message must name the null argument, was: " + e.getMessage());
        }
        assertNoCounters();
    }

    /**
     * The check of the parent lives in {@code FieldsBuilder.buildFields}, before the cache.
     * Asked directly for a class that is not an ancestor, the walk simply never meets its
     * boundary: the whole hierarchy is ordered, up to and including {@code Object} itself,
     * as the walk did before the cache.
     */
    @Test
    public void testParentClassThatIsNotAnAncestorOrdersTheWholeHierarchy() {
        Assert.assertEquals(fieldNames(MemberCache.orderedFields(Child.class, String.class)),
                new String[]{"b", "c", "a"}, "a parent class that never ends the walk orders the whole hierarchy");
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 4L,
                "the entries of Child, Parent, Grandparent and Object, each below java.lang.String");
    }

    /** An interface has no superclass: only its own declared fields are examined. */
    @Test
    public void testAClassWithoutASuperclassIsOrderedOnItsOwn() {
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(WithOrderedConstant.class, null)),
                new String[]{"CONSTANT"}, "only the constant with @FieldOrder is an ordered field");
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 1L, "one entry for the interface");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum(), 2L, "its two declared fields");
        Assert.assertEquals(MemberCache.unorderedFieldsExamined.sum(), 1L, "the constant without @FieldOrder");
    }

    private static void assertDuplicateIsNotCached(Object instance, String expectedMessage) {
        for (int call = 1; call <= 3; call++) {
            long declaredBefore = MemberCache.declaredFieldsExamined.sum();
            try {
                FieldsBuilder.buildFields(instance, null);
                Assert.fail("a duplicate @FieldOrder index must fail on call " + call);
            } catch (IllegalStateException e) {
                Assert.assertEquals(e.getMessage(), expectedMessage,
                        "call " + call + " must throw the same IllegalStateException with the same message");
            }
            Assert.assertTrue(MemberCache.declaredFieldsExamined.sum() > declaredBefore,
                    "call " + call + " must examine the declared fields again: a failed computation is not cached");
        }
    }

    private static void assertNoCounters() {
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 0L, "no field array may be computed");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum(), 0L, "no declared field may be examined");
        Assert.assertEquals(MemberCache.unorderedFieldsExamined.sum(), 0L, "no field without @FieldOrder may be seen");
    }

    private static void assertValues(Hierarchy actual, int a, int b, int c) {
        Assert.assertEquals(actual.getA(), a, "the field of the grandparent class (index 3)");
        Assert.assertEquals(actual.getB(), b, "the field of the parent class (index 1)");
        Assert.assertEquals(actual.getC(), c, "the field of the child class (index 2)");
    }

    private static Object load(byte[] record, Object instance) throws FieldReadException {
        return new InputStreamLoader(new ByteArrayInputStream(record), instance).load();
    }

    /** One record of a {@link Hierarchy}: the stream holds b, c, a — the index order of the chain. */
    private static byte[] record(int b, int c, int a) {
        ByteBuffer buf = ByteBuffer.allocate(12);
        buf.putInt(b);
        buf.putInt(c);
        buf.putInt(a);
        return buf.array();
    }

    private static String[] fieldNames(Field[] fields) {
        String[] names = new String[fields.length];
        for (int i = 0; i < fields.length; i++) {
            names[i] = fields[i].getName();
        }
        return names;
    }

    /** Reads the three ordered fields of a hierarchy through its child class. */
    public interface Hierarchy {
        int getA();

        int getB();

        int getC();
    }

    public static class Grandparent {
        @FieldOrder(index = 3)
        private int a;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }
    }

    public static class Parent extends Grandparent {
        @FieldOrder(index = 1)
        private int b;
        /** A helper field without {@code @FieldOrder}: not an ordered field, the loader never reads it. */
        private final String helper = "helper";

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }
    }

    public static class Child extends Parent implements Hierarchy {
        @FieldOrder(index = 2)
        private int c;
        /** Another helper field without {@code @FieldOrder}. */
        private int helperCalls;
        public static final int CONSTANT = 1;

        public int getC() {
            return c;
        }

        public void setC(int c) {
            this.c = c;
        }
    }

    /**
     * The same three levels for the concurrent test, as classes of their own: its race needs
     * a cold cache for its class pairs, which the thousand records of the first test would
     * have warmed.
     */
    public static class RacingGrandparent {
        @FieldOrder(index = 3)
        private int a;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }
    }

    public static class RacingParent extends RacingGrandparent {
        @FieldOrder(index = 1)
        private int b;

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }
    }

    public static class RacingChild extends RacingParent implements Hierarchy {
        @FieldOrder(index = 2)
        private int c;

        public int getC() {
            return c;
        }

        public void setC(int c) {
            this.c = c;
        }
    }

    /** Two fields of one class share an index. */
    public static class DuplicateInOneClass {
        @FieldOrder(index = 1)
        private int first;
        @FieldOrder(index = 1)
        private int second;
    }

    public static class OneOrderedField {
        @FieldOrder(index = 1)
        private int base;
    }

    /** The field of the class shares the index of the inherited one. */
    public static class DuplicateAgainstInherited extends OneOrderedField {
        @FieldOrder(index = 1)
        private int own;
    }

    public static class DuplicateInBase {
        @FieldOrder(index = 1)
        private int one;
        @FieldOrder(index = 1)
        private int two;
    }

    public static class DuplicateMiddle extends DuplicateInBase {
        @FieldOrder(index = 3)
        private int middle;
    }

    /** Asked for its whole chain, it fails on the duplicate of its grandparent class. */
    public static class DuplicateGrandchild extends DuplicateMiddle {
        @FieldOrder(index = 2)
        private int own;
    }

    /** An interface has no superclass; its constants are its declared fields. */
    public interface WithOrderedConstant {
        @FieldOrder(index = 1)
        int CONSTANT = 1;
        int HELPER = 2;
    }
}
