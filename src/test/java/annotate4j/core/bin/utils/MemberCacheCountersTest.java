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
 * {@code @FieldOrder} index) records no entry for its own pair, so it runs again on every
 * call.
 *
 * <p>Performance is checked by counters, never by time. The counters are the package-private
 * fields of {@link MemberCache} and are reset before every test. A test that expects exact
 * numbers relies on a cold cache for its class pairs: the structure classes are declared in
 * this test class and requested by no other test, and the class pairs of one such test are
 * requested by no other test method either, so the numbers hold in any test order.
 *
 * <p>{@link MemberCache#orderedFields} is also called directly for the cases
 * {@code FieldsBuilder.buildFields} never forwards to it: a parent class that is the instance
 * class itself and {@code null} arguments — for the precondition both entry points share,
 * that the parent class must be {@code Object} or an ancestor of the instance class — and
 * for a parent class that is an ancestor of the instance class without being on its
 * superclass chain: an interface the class implements, or — for an array class — the array
 * of a supertype of its element type.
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
     * Several threads meet one class with different parent classes at the same time while
     * other threads load another structure: the entry of a child below its grandparent —
     * which needs the entry of the parent class below the grandparent — is computed while
     * another thread asks for the entry of the same child below the parent, and a third one
     * walks a different hierarchy. No request fails, every answer is the expected one (the
     * loaded records equal the record of a sequential load), and the number of computations
     * is exactly the number of class pairs met. That number does not depend on the
     * interleaving: a pair is computed at most once, whatever the threads do at once.
     */
    @Test
    public void testConcurrentRequestsWithDifferentParentsComputeEachClassPairOnce() throws Exception {
        final int threadCount = 9;
        final int requestsPerThread = 50;
        final byte[] record = record(1, 2, 3);
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        // per request: the field names of the chain below the grandparent (one third of the
        // threads) or below the parent (another third), or the loaded record (the rest)
        final String[][][] answers = new String[threadCount][requestsPerThread][];
        final LoadedChild[][] loaded = new LoadedChild[threadCount][requestsPerThread];
        Thread[] threads = new Thread[threadCount];
        for (int i = 0; i < threadCount; i++) {
            final int threadIndex = i;
            threads[i] = new Thread(() -> {
                try {
                    start.await();
                    for (int j = 0; j < requestsPerThread; j++) {
                        if (threadIndex % 3 == 0) {
                            answers[threadIndex][j] = fieldNames(
                                    FieldsBuilder.buildFields(new ChainChild(), new ChainGrandparent()));
                        } else if (threadIndex % 3 == 1) {
                            answers[threadIndex][j] = fieldNames(
                                    FieldsBuilder.buildFields(new ChainChild(), new ChainParent()));
                        } else {
                            loaded[threadIndex][j] = (LoadedChild) load(record, new LoadedChild());
                        }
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
            throw new AssertionError("concurrent requests must not fail", failure.get());
        }

        // the sequential load after the race: on the warm cache it computes nothing more
        LoadedChild reference = (LoadedChild) load(record, new LoadedChild());
        assertValues(reference, 3, 1, 2);
        for (int i = 0; i < threadCount; i++) {
            for (int j = 0; j < requestsPerThread; j++) {
                if (i % 3 == 0) {
                    Assert.assertEquals(answers[i][j], new String[]{"b", "c"}, "the chain below the grandparent");
                } else if (i % 3 == 1) {
                    Assert.assertEquals(answers[i][j], new String[]{"c"}, "the chain below the parent");
                } else {
                    Assert.assertNotNull(loaded[i][j], "every load of every thread must return its record");
                    assertValues(loaded[i][j], 3, 1, 2);
                }
            }
        }
        // six class pairs: (ChainChild, ChainGrandparent) with (ChainParent, ChainGrandparent)
        // inside it, (ChainChild, ChainParent), and the three levels of the loaded structure
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 6L,
                "every class pair met by all the threads together must be computed exactly once");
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

    /**
     * A computation that throws is not counted — whether the duplicate index is declared
     * by the asked class itself or by a superclass of it. In the second case the walk
     * reaches the superclass first and fails there, so the asked class and the classes
     * between it and the failing one never get to finish: no entry is stored at all.
     */
    @Test
    public void testFailedComputationIsNotCounted() {
        for (int call = 1; call <= 3; call++) {
            assertDuplicateIsNotCounted(new DuplicateInOneClass(), call);
            assertDuplicateIsNotCounted(new DuplicateGrandchild(), call);
        }
    }

    /**
     * The entry of a class takes the ordered fields of its superclasses from their own
     * entries: once the entry of the parent class exists, the entry of the child costs
     * exactly one computation — the levels above are neither computed nor examined again.
     */
    @Test
    public void testSuperclassEntryIsReusedNotRecomputed() {
        // the parent class alone: its own entry and the one of the grandparent
        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new ChainParent(), null)),
                new String[]{"b", "a"}, "precondition: the entries of the parent and the grandparent class exist");
        long computed = MemberCache.fieldsComputed.sum();
        long declared = MemberCache.declaredFieldsExamined.sum();
        Assert.assertEquals(computed, 2L, "precondition: two entries below the parent class");

        Assert.assertEquals(fieldNames(FieldsBuilder.buildFields(new ChainChild(), null)),
                new String[]{"b", "c", "a"}, "the whole chain");
        Assert.assertEquals(MemberCache.fieldsComputed.sum() - computed, 1L,
                "the entry of the child must be the only computation: the entry of the parent class is reused");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum() - declared,
                (long) ChainChild.class.getDeclaredFields().length,
                "only the declared fields of the child class may be examined: the superclass levels are not walked again");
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
     * The parent class must be {@code Object} or an ancestor of the instance class. The
     * public entry point of the cache rejects any other parent before the cache is touched,
     * with the same {@code IllegalArgumentException} as {@code FieldsBuilder.buildFields}
     * for a parent object outside the hierarchy. This is the first rule of the class
     * comment of {@link MemberCache}: a foreign class is no legal parent, and nothing of
     * it is kept — no map, no entry, no computation. Stored as the key of an entry, it
     * would be kept alive as long as the class of the map lives: forever, in the map of
     * a class that never dies ({@code Object}, or a primitive).
     */
    @Test
    public void testParentClassThatIsNotAnAncestorIsRejectedBeforeTheCache() {
        // a structure class and a foreign parent class: the direct call names the pair
        // exactly like the library path does
        String libraryMessage = libraryForeignParentMessage(new Child());
        Assert.assertEquals(libraryMessage,
                "parent class java.lang.String is not an ancestor of " + Child.class.getName(),
                "the message of FieldsBuilder.buildFields");
        Assert.assertEquals(directForeignParentMessage(Child.class), libraryMessage,
                "the direct call and the library path must throw the same message");

        // a primitive as the instance class: here the map that never dies is its own
        Assert.assertEquals(directForeignParentMessage(int.class),
                "parent class java.lang.String is not an ancestor of int", "a primitive as the instance class");
        // Object as the instance class: there is nothing above it at all
        Assert.assertEquals(directForeignParentMessage(Object.class),
                "parent class java.lang.String is not an ancestor of java.lang.Object",
                "Object as the instance class");
        assertNoCounters();
    }

    /**
     * {@code Object} is a legal parent for every instance class. For a primitive only the
     * explicit exemption of {@code Object} makes it one: a primitive has no superclass and
     * no interface, so {@code Object.class.isAssignableFrom} is false for it. Nothing mortal
     * can be pinned by such an entry — it sits in the map of the primitive itself and is
     * keyed by {@code Object}.
     */
    @Test
    public void testObjectIsALegalParentForEveryInstanceClass() {
        Assert.assertFalse(Object.class.isAssignableFrom(int.class),
                "precondition: a primitive is not assignable to Object");
        Assert.assertEquals(MemberCache.orderedFields(int.class, Object.class).length, 0,
                "a primitive declares no field, and Object is still a legal parent for it");
    }

    /**
     * A parent class may be an ancestor of the instance class without being on its
     * superclass chain: an interface the class implements. The precondition holds, but the
     * walk up the hierarchy never meets the parent and ends at {@code Object}. The whole
     * chain is ordered, and the check of the parent is not repeated inside the walk: asked
     * for the superclass of the class, with the interface as the parent, it would reject a
     * pair the caller never asked for. Only the classes of the chain that implement the
     * interface get an entry: nothing keyed by the interface may sit in the map of a class
     * that does not implement it — from there a younger interface would pin its class
     * loader — nor in the map of {@code Object}, which declares no field. The classes
     * without an entry are still examined for the asked entry: their fields belong to the
     * answer.
     */
    @Test
    public void testInterfaceParentOutsideTheSuperclassChainOrdersTheWholeChain() {
        // an interface the asked class implements itself
        Assert.assertEquals(fieldNames(MemberCache.orderedFields(ContractChild.class, OwnContract.class)),
                new String[]{"child", "base"}, "the whole chain below an interface the class implements");
        // an interface only its superclass implements
        Assert.assertEquals(fieldNames(MemberCache.orderedFields(ContractChild.class, Contract.class)),
                new String[]{"child", "base"}, "the whole chain below an interface inherited from the superclass");
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 3L,
                "one entry per class of the chain that implements the interface — the asked class alone for OwnContract, "
                        + "both classes for Contract — and none for a class that does not implement it or for the level of Object");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum(), 4L,
                "the one declared field of each of the two classes, once per interface parent, stored or not");
        Assert.assertEquals(MemberCache.unorderedFieldsExamined.sum(), 0L, "both declared fields carry @FieldOrder");
    }

    /**
     * An array class is a legal parent of an array class as well: the array of a supertype
     * of the element type is an ancestor that is not on the superclass chain. An array
     * declares no field, so the whole chain below such a parent is empty. The superclass
     * of an array class is {@code Object}: the only entry is the asked class itself, and
     * the walk stops there instead of asking {@code Object} for the array parent.
     */
    @Test
    public void testArrayParentOutsideTheSuperclassChainIsALegalParent() {
        // the array of a supertype of the element type
        Assert.assertEquals(MemberCache.orderedFields(ContractChild[].class, Object[].class).length, 0,
                "Object[] is an ancestor of ContractChild[] outside its superclass chain");
        // the array of an interface the element type implements
        Assert.assertEquals(MemberCache.orderedFields(ContractChild[].class, Contract[].class).length, 0,
                "Contract[] is an ancestor of ContractChild[] outside its superclass chain");
        // a two-dimensional array class: also an array of a supertype of its element type
        Assert.assertEquals(MemberCache.orderedFields(ContractChild[][].class, Object[].class).length, 0,
                "Object[] is an ancestor of ContractChild[][] outside its superclass chain");
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 3L,
                "one entry per asked pair: the array class itself, never the level of Object above it");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum(), 0L, "an array declares no field");
        Assert.assertEquals(MemberCache.unorderedFieldsExamined.sum(), 0L, "an array declares no field");
    }

    /**
     * Two calls for one class pair return two arrays — the array is copied for every
     * caller — whose elements are the same {@code Field} objects: the fields are looked up
     * once, with the entry, and every later call for the pair gets those very objects.
     * Only this much holds: an entry computed for another parent class may hold another
     * {@code Field} object for the same declared field, so a caller keyed by
     * {@code Field} may compare by identity inside one class pair only.
     */
    @Test
    public void testTheSameClassPairAnswersTheSameFieldObjects() {
        Field[] first = MemberCache.orderedFields(ReusedRecord.class, Object.class);
        Assert.assertEquals(fieldNames(first), new String[]{"first", "later"},
                "precondition: the ordered fields of the record");

        assertSameFields(first, MemberCache.orderedFields(ReusedRecord.class, Object.class),
                "two calls of MemberCache.orderedFields for one class pair");
        // the library path asks the same pair, (ReusedRecord, Object)
        assertSameFields(first, FieldsBuilder.buildFields(new ReusedRecord(), null),
                "FieldsBuilder.buildFields without a parent asks the same pair");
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

    private static void assertSameFields(Field[] expected, Field[] actual, String what) {
        Assert.assertNotSame(expected, actual, what + ": every call must return an array of its own");
        Assert.assertEquals(fieldNames(actual), fieldNames(expected), what + ": the same fields in the same order");
        for (int i = 0; i < expected.length; i++) {
            Assert.assertSame(expected[i], actual[i],
                    what + ": element " + i + " must be the same Field object on every call");
        }
    }

    private static void assertDuplicateIsNotCached(Object instance, String expectedMessage) {
        IllegalStateException first = null;
        for (int call = 1; call <= 3; call++) {
            long declaredBefore = MemberCache.declaredFieldsExamined.sum();
            try {
                FieldsBuilder.buildFields(instance, null);
                Assert.fail("a duplicate @FieldOrder index must fail on call " + call);
            } catch (IllegalStateException e) {
                Assert.assertEquals(e.getMessage(), expectedMessage,
                        "call " + call + " must throw the same IllegalStateException with the same message");
                if (first != null) {
                    // by identity, not by message only: an exception object stored by a
                    // mutant and rethrown would carry the same message
                    Assert.assertNotSame(first, e, "call " + call + " must throw a newly built exception, "
                            + "not the exception object of an earlier call");
                }
                first = e;
            }
            Assert.assertTrue(MemberCache.declaredFieldsExamined.sum() > declaredBefore,
                    "call " + call + " must examine the declared fields again: a failed computation is not cached");
        }
    }

    private static void assertDuplicateIsNotCounted(Object instance, int call) {
        try {
            FieldsBuilder.buildFields(instance, null);
            Assert.fail("a duplicate @FieldOrder index must fail on call " + call);
        } catch (IllegalStateException expected) {
            // the duplicate index: the computation failed
        }
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 0L,
                "call " + call + " failed: a failed computation computes no array and must not be counted");
    }

    /**
     * The message of the cache entry point asked for {@code String} as the parent class;
     * fails when the call is answered instead of rejected.
     */
    private static String directForeignParentMessage(Class<?> instanceClass) {
        try {
            MemberCache.orderedFields(instanceClass, String.class);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        throw new AssertionError("java.lang.String is not an ancestor of " + instanceClass.getName()
                + ": the cache must reject the pair before it is touched");
    }

    /**
     * The message of the library path for a parent object outside the hierarchy of the
     * instance; fails when the call is answered instead of rejected.
     */
    private static String libraryForeignParentMessage(Object instance) {
        try {
            FieldsBuilder.buildFields(instance, "not a parent");
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        throw new AssertionError("a parent object outside the instance hierarchy must be rejected");
    }

    /** Every counter of {@link MemberCache} is at zero: the test moved none of them. */
    private static void assertNoCounters() {
        Assert.assertEquals(MemberCache.fieldsComputed.sum(), 0L, "no field array may be computed");
        Assert.assertEquals(MemberCache.declaredFieldsExamined.sum(), 0L, "no declared field may be examined");
        Assert.assertEquals(MemberCache.unorderedFieldsExamined.sum(), 0L, "no field without @FieldOrder may be seen");
        Assert.assertEquals(MemberCache.settersComputed.sum(), 0L, "no setter may be computed");
        Assert.assertEquals(MemberCache.setterRequests.sum(), 0L, "the cache may not be asked for a setter");
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L, "no injection setter may be resolved");
        Assert.assertEquals(MemberCache.injectionSetterRequests.sum(), 0L, "the cache may not be asked for an injection setter");
        Assert.assertEquals(MemberCache.constructorsComputed.sum(), 0L, "no constructor may be resolved");
        Assert.assertEquals(MemberCache.constructorRequests.sum(), 0L, "the cache may not be asked for a constructor");
        Assert.assertEquals(MemberCache.gettersComputed.sum(), 0L, "no getter may be resolved");
        Assert.assertEquals(MemberCache.getterRequests.sum(), 0L, "the cache may not be asked for a getter");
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

    /**
     * An ancestor of {@link ContractChild} and {@link ContractBase} that is not on their
     * superclass chain. The pairs of these classes — and of the array classes built on
     * them — with a parent class outside the superclass chain belong to two tests alone
     * (the interface parent and the array parent), so the exact numbers of either hold in
     * any test order.
     */
    public interface Contract {
    }

    /** Implemented by {@link ContractChild} itself; {@link ContractBase} does not implement it. */
    public interface OwnContract {
    }

    /** Implements the contract only; the asked class inherits it from here. */
    public static class ContractBase implements Contract {
        @FieldOrder(index = 2)
        private int base;
    }

    public static class ContractChild extends ContractBase implements OwnContract {
        @FieldOrder(index = 1)
        private int child;
    }

    /**
     * Its one class pair, below {@code Object}, belongs to
     * {@link #testTheSameClassPairAnswersTheSameFieldObjects} alone: the test reads no
     * counter, but it must not warm the pairs of the tests that do.
     */
    public static class ReusedRecord {
        @FieldOrder(index = 2)
        private int later;
        @FieldOrder(index = 1)
        private int first;
        /** A field without {@code @FieldOrder}: examined with the entry, never returned. */
        private String helper;
    }

    /**
     * A three-level chain whose pairs with the whole hierarchy belong to
     * {@link #testSuperclassEntryIsReusedNotRecomputed} and whose pairs with a parent class
     * of its own belong to
     * {@link #testConcurrentRequestsWithDifferentParentsComputeEachClassPairOnce}: no pair
     * is requested by both tests, so the numbers of either hold in any order.
     */
    public static class ChainGrandparent {
        @FieldOrder(index = 3)
        private int a;
    }

    public static class ChainParent extends ChainGrandparent {
        @FieldOrder(index = 1)
        private int b;
    }

    public static class ChainChild extends ChainParent {
        @FieldOrder(index = 2)
        private int c;
    }

    /** A second three-level structure, loaded by every third thread of the second concurrency test. */
    public static class LoadedGrandparent {
        @FieldOrder(index = 3)
        private int a;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }
    }

    public static class LoadedParent extends LoadedGrandparent {
        @FieldOrder(index = 1)
        private int b;

        public int getB() {
            return b;
        }

        public void setB(int b) {
            this.b = b;
        }
    }

    public static class LoadedChild extends LoadedParent implements Hierarchy {
        @FieldOrder(index = 2)
        private int c;

        public int getC() {
            return c;
        }

        public void setC(int c) {
            this.c = c;
        }
    }
}
