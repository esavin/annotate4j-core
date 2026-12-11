package annotate4j.core.bin.utils;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Counters of the field setter cache (loader performance plan, task B.1): the setter of a
 * field is resolved by reflection once per (runtime class, field) pair, and every further
 * read of the field — the next value in the same load tree, a later load, another thread —
 * reuses it. Without the cache the setter of an array field, of a nested structure field
 * and of a map the loader creates was looked up on every read, and the setter of every
 * other field once per load tree. The setter of a list the loader creates does not come
 * through the cache: {@code readList} looks it up itself, by the type {@code List} and not
 * by the type of the field, on every read that creates the list, as it did before.
 *
 * <p>Performance is checked by counters, never by time. The counters are the package-private
 * fields of {@link MemberCache} and are reset before every test. A test that expects exact
 * numbers relies on a cold cache for its pairs: the structure classes are declared in this
 * test class and requested by no other test, and the pairs of one such test are requested
 * by no other test method either, so the numbers hold in any test order.
 *
 * <p>{@link MemberCache#setter} is also called directly, for what the loader never asks:
 * one and the same {@code Field} asked for two sibling classes, three {@code Field}
 * objects of one declaration, a missing setter, a field that does not belong to the
 * target class and {@code null} arguments.
 *
 * <p>{@link MemberCache#setterRequests} counts the asks, and what the counter of the
 * computations can not show rests on it: that a reader asks the cache at all. A pair is
 * computed once, by whoever asks for it first, so {@code settersComputed} looks the same
 * whether every read asks the cache or a reader resolves the setter by itself and never
 * asks — {@code readField} brings the pair into the cache before any other reader runs,
 * so a {@code GenericLoader.setterOf} that bypassed the cache passed a suite that
 * counted the computations only. Every site that resolves the setter — {@code readField},
 * the readers of a {@code String}, a nested structure, an array and a map field through
 * {@code setterOf}, the field copy of a class switch — is therefore pinned to ask the
 * cache for every value, by a lower bound: a change that asks the cache once more
 * passes, a reader that bypasses the cache fails. Each test states its bound and the
 * sites it counts.
 *
 * <p>A concurrent test loads structures from several threads at once, in rounds that
 * {@link RacingRounds} starts with every thread running.
 *
 * @author Eugene Savin
 */
public class MemberCacheSetterCacheTest {

    /**
     * The (runtime class, field) pairs one load of a {@link ListRecord} meets:
     * (ListRecord, count), (ListRecord, leaves), (Leaf, inner), (Leaf, codes), (Inner, x).
     */
    private static final long LIST_RECORD_PAIRS = 5L;
    /**
     * The pairs one load of a {@link Record} meets: (Record, number), (Record, name),
     * (Record, point), (Record, codes), (Record, pairs), (Point, x).
     */
    private static final long RECORD_PAIRS = 6L;
    /** The pairs one load of a {@link RacingRecord} meets: (RacingRecord, name), (RacingRecord, point), (RacingPoint, x). */
    private static final long RACING_RECORD_PAIRS = 3L;
    /**
     * The setters one class switch of a {@link SwitchRoot} resolves: the two fields of the
     * root's hierarchy are read through the root's setters and copied through the
     * inheritor's — the target class is part of the key — and the own field of the inheritor
     * is read through the inheritor's setter.
     */
    private static final long SWITCH_SETTERS = 5L;
    /**
     * The structures of the concurrent test, raced one after the other: seven subclasses
     * of {@link RacingRecord}. A subclass declares no field of its own and still has two
     * cold pairs — (subclass, name) and (subclass, point) — because the runtime class is
     * part of the key.
     */
    private static final List<Class<? extends RacingRecord>> RACING_STRUCTURES = List.of(
            RacingRecord2.class, RacingRecord3.class, RacingRecord4.class, RacingRecord5.class,
            RacingRecord6.class, RacingRecord7.class, RacingRecord8.class);
    /** The cold pairs one subclass of {@link RacingRecord} brings to the concurrent test. */
    private static final long RACING_SUBCLASS_PAIRS = 2L;
    /**
     * The threads of the concurrent test. They spin until their round is released, so
     * only as many of them start together as the machine has cores for: four is what
     * the machine of the suite has, and two threads are enough to meet on a cold pair.
     */
    private static final int RACING_THREADS = 4;
    /**
     * The warm loads of the request tests: a thousand, so that an ask which is missing
     * from every load is plainly missing from the counter of the requests.
     */
    private static final int WARM_LOADS = 1000;
    /**
     * The fields one cast of the copy test copies — and asks a setter for: the three
     * numbers of the source, which the target inherits.
     */
    private static final long COPIED_FIELDS = 3L;

    @BeforeMethod
    public void resetCounters() {
        MemberCache.resetCounters();
    }

    /**
     * One load tree reads a thousand values of every field of a structure — here a nested
     * structure field and an array field in every element of a list. The warm-up load
     * computes the setter of every (runtime class, field) pair once, and the thousand
     * further values compute nothing.
     */
    @Test
    public void testThousandValuesOfOneFieldComputeTheSetterOnce() throws Exception {
        // the warm-up load on the cold cache: one value of every field
        ListRecord warmUp = load(listRecord(1), new ListRecord());
        assertLeaves(warmUp, 1);
        long computedByWarmUp = MemberCache.settersComputed.sum();

        // a thousand further values of every field, read by one load tree
        ListRecord loaded = load(listRecord(1000), new ListRecord());
        assertLeaves(loaded, 1000);
        Assert.assertEquals(MemberCache.settersComputed.sum() - computedByWarmUp, 0L,
                "a thousand further values of one field must compute no setter: the entries of the pairs are reused");
        Assert.assertEquals(computedByWarmUp, LIST_RECORD_PAIRS,
                "the warm-up load must compute exactly one setter per (runtime class, field) pair of the structure");
    }

    /**
     * A thousand load trees of their own, one record each, over every kind of field. The
     * cache is not the load tree's: the setter is computed once in total, by the first
     * load, and every later load tree reuses it.
     */
    @Test
    public void testThousandSeparateLoadTreesComputeTheSetterOnce() throws Exception {
        for (int i = 0; i < 1000; i++) {
            assertRecord(load(record(i), new Record()), i);
        }
        Assert.assertEquals(MemberCache.settersComputed.sum(), RECORD_PAIRS,
                "a thousand load trees of their own must compute the setter once in total");
    }

    /**
     * A class switch reads the fields of the root's hierarchy through the root's setters,
     * copies them into the inheritor through the inheritor's setters, and reads the own
     * fields of the inheritor. A second load tree repeats none of that: the target class
     * is part of the key, and the cache spans the load trees.
     */
    @Test
    public void testAClassSwitchOfALaterLoadTreeComputesNoSetterAgain() throws Exception {
        SwitchChild first = (SwitchChild) load(switchRecord(1, 7), new SwitchRoot());
        assertSwitched(first, 1, 7);
        Assert.assertEquals(MemberCache.settersComputed.sum(), SWITCH_SETTERS,
                "one setter per (target class, field): two fields read and copied, one field of the inheritor");

        SwitchChild second = (SwitchChild) load(switchRecord(2, 8), new SwitchRoot());
        assertSwitched(second, 2, 8);
        Assert.assertEquals(MemberCache.settersComputed.sum(), SWITCH_SETTERS,
                "a second load tree must compute no setter again");
    }

    /**
     * Two sibling subclasses declare their own setter for a field inherited from a common
     * parent. Each sibling gets its own — the runtime class is part of the key (issue 11)
     * — so the one inherited field costs two computations, one per sibling, and the
     * second sibling is populated through its own setter, never through the first one's.
     */
    @Test
    public void testSiblingsEachGetTheirOwnSetter() throws Exception {
        SiblingLeft left = load(siblingRecord(42), new SiblingLeft());
        Assert.assertEquals(left.getValue(), 42, "the first sibling must receive the value read from the stream");
        Assert.assertEquals(left.getSetterOwner(), "left", "the first sibling must be populated through its own setter");

        SiblingRight right = load(siblingRecord(43), new SiblingRight());
        Assert.assertEquals(right.getValue(), 43, "the second sibling must receive the value read from the stream");
        Assert.assertEquals(right.getSetterOwner(), "right",
                "the second sibling must be populated through its own setter, not through the one of the first");

        Assert.assertEquals(MemberCache.settersComputed.sum(), 2L,
                "one setter per sibling: the one inherited field must be computed twice");
    }

    /**
     * The same through the lookup itself: both siblings are asked for one and the same
     * {@code Field} object — the ordered fields hand it to both — and each gets the
     * public setter of its own class back, the same {@code Method} object on every call.
     */
    @Test
    public void testTheRuntimeClassIsPartOfTheKeyOfTheLookup() throws Exception {
        Field inherited = FieldsBuilder.buildFields(new KeyLeft(), null)[0];
        Assert.assertEquals(inherited.getName(), "value", "precondition: the inherited field");
        Assert.assertSame(inherited, FieldsBuilder.buildFields(new KeyRight(), null)[0],
                "precondition: the ordered fields hand the same Field object to both siblings");

        Method left = MemberCache.setter(KeyLeft.class, inherited);
        Method right = MemberCache.setter(KeyRight.class, inherited);
        Assert.assertNotSame(left, right, "each sibling class must get a setter of its own");
        Assert.assertEquals(left.getDeclaringClass(), KeyLeft.class, "the setter of the first sibling");
        Assert.assertEquals(right.getDeclaringClass(), KeyRight.class, "the setter of the second sibling");
        Assert.assertEquals(MemberCache.settersComputed.sum(), 2L,
                "one computation per sibling class for the one inherited field");

        Assert.assertSame(left, MemberCache.setter(KeyLeft.class, inherited),
                "every further call must return the cached Method of the pair");
        Assert.assertSame(right, MemberCache.setter(KeyRight.class, inherited),
                "every further call must return the cached Method of the pair");
        Assert.assertEquals(MemberCache.settersComputed.sum(), 2L, "a warm pair is not computed again");
    }

    /**
     * "No setter" is an answer of the cache like any other: {@code null} is returned
     * from the first call on, at the price of one lookup for the pair.
     */
    @Test
    public void testAMissingSetterIsAnsweredFromTheCache() throws Exception {
        Field field = WithoutSetter.class.getDeclaredField("value");
        for (int call = 1; call <= 3; call++) {
            Assert.assertNull(MemberCache.setter(WithoutSetter.class, field),
                    "call " + call + ": the class has no setter for the field");
        }
        Assert.assertEquals(MemberCache.settersComputed.sum(), 1L,
                "the missing setter must be looked up once and answered from the cache afterwards");
    }

    /**
     * The key of a pair is the declaration, not the {@link Field} object: every lookup
     * of a declared field hands out a new {@code Field} object, and {@code Field}
     * compares by declaring class, name and type, so three objects of one field are one
     * key — one computation, one {@link Method}. The cache relies on nothing more: a
     * read may bring another {@code Field} object of a field than the read before did.
     */
    @Test
    public void testFieldObjectsOfOneDeclarationAreOneKey() throws Exception {
        Field first = DeclaredOnce.class.getDeclaredField("value");
        Field second = DeclaredOnce.class.getDeclaredField("value");
        Field third = DeclaredOnce.class.getDeclaredField("value");
        Assert.assertNotSame(first, second, "precondition: every lookup of a declared field hands out a new object");
        Assert.assertNotSame(second, third, "precondition: every lookup of a declared field hands out a new object");
        Assert.assertEquals(first, second, "precondition: a Field compares by declaring class, name and type");

        Method setter = MemberCache.setter(DeclaredOnce.class, first);
        Assert.assertEquals(setter.getName(), "setValue", "the setter of the field");
        Assert.assertSame(setter, MemberCache.setter(DeclaredOnce.class, second),
                "another Field object of the same declaration is the same key");
        Assert.assertSame(setter, MemberCache.setter(DeclaredOnce.class, third),
                "a third Field object of the same declaration is the same key");
        Assert.assertEquals(MemberCache.settersComputed.sum(), 1L,
                "three Field objects of one declaration cost one computation");
    }

    /**
     * A field that does not belong to the target class is rejected before anything is
     * touched. This is the first rule of the setter cache: the entry of a field lives in
     * the map of the target class, and stored in the map of a class that never dies —
     * {@code String}, a primitive — a foreign field would keep its declaring class, and
     * that class's class loader, alive forever. On the paths of the library the field
     * always comes from the ordered fields of the very instance, so the check never fires
     * there; it is asked for directly here.
     */
    @Test
    public void testForeignFieldIsRejectedBeforeTheCache() throws Exception {
        Field name = Record.class.getDeclaredField("name");
        Assert.assertEquals(foreignFieldMessage(String.class, name),
                "declaring class " + Record.class.getName() + " of field 'name' is not an ancestor of java.lang.String",
                "a field of an unrelated class asked for String");
        Assert.assertEquals(foreignFieldMessage(Point.class, Record.class.getDeclaredField("point")),
                "declaring class " + Record.class.getName() + " of field 'point' is not an ancestor of "
                        + Point.class.getName(),
                "a field of a class that is no ancestor of the target");
        Assert.assertEquals(foreignFieldMessage(SwitchBase.class, SwitchRoot.class.getDeclaredField("selector")),
                "declaring class " + SwitchRoot.class.getName() + " of field 'selector' is not an ancestor of "
                        + SwitchBase.class.getName(),
                "a field declared by a subclass of the target");
        Assert.assertEquals(foreignFieldMessage(int.class, name),
                "declaring class " + Record.class.getName() + " of field 'name' is not an ancestor of int",
                "a primitive as the target");
        Assert.assertEquals(foreignFieldMessage(String[].class, name),
                "declaring class " + Record.class.getName() + " of field 'name' is not an ancestor of "
                        + "[Ljava.lang.String;",
                "an array class as the target");
        assertNoCounters();
    }

    /**
     * Both {@code null} arguments are rejected before anything is touched, by a check of
     * the lookup itself: the exact message pins that it is this check that throws. By its
     * class alone the rejection would pass without the check for the field: the lookup
     * dereferences the field right after, and the message of that {@code NullPointerException}
     * names the null field too.
     */
    @Test
    public void testNullArgumentsAreRejected() throws Exception {
        try {
            MemberCache.setter(null, Record.class.getDeclaredField("name"));
            Assert.fail("a null target must be rejected");
        } catch (NullPointerException e) {
            Assert.assertEquals(e.getMessage(), "target must not be null",
                    "the message must be the one of the check of the lookup");
        }
        try {
            MemberCache.setter(Record.class, null);
            Assert.fail("a null field must be rejected");
        } catch (NullPointerException e) {
            Assert.assertEquals(e.getMessage(), "field must not be null",
                    "the message must be the one of the check of the lookup");
        }
        assertNoCounters();
    }

    /**
     * Every read asks the cache for the setter, and a warm read computes nothing. The
     * counter of the computations can not tell a reader that resolves a setter by itself
     * and never asks the cache from one that asks: a pair is computed once, by whoever
     * asks for it first, and then never again — {@code settersComputed} is the same in
     * both cases. {@link MemberCache#setterRequests} counts the asks and tells them
     * apart: a reader that asks for every value makes it grow with every read.
     *
     * <p>The plainest read, a number. {@code InputStreamLoader.readField} asks the cache
     * for the setter of every field of a structure before it reads the value, and for a
     * scalar field nobody else asks. The bound: one ask per load — a thousand warm
     * loads ask at least a thousand times — and not one computation.
     */
    @Test
    public void testEveryReadOfAScalarFieldAsksTheCache() throws Exception {
        // the warm-up load brings the pair into the cache
        assertScalar(load(scalarRecord(1), new ScalarRecord()), 1);
        // the warm loads count for themselves
        MemberCache.resetCounters();

        for (int i = 0; i < WARM_LOADS; i++) {
            assertScalar(load(scalarRecord(i), new ScalarRecord()), i);
        }
        assertWarmLoadsAsked(1L, "(readField)");
    }

    /**
     * The same for a {@code String} field. Two sites ask for its setter:
     * {@code InputStreamLoader.readField}, as for every field, and then
     * {@code GenericLoader.readString} — through {@code setterOf} — for the value it
     * stores. The bound: two asks per load, so a thousand warm loads ask at least two
     * thousand times, and not one computation.
     */
    @Test
    public void testEveryReadOfAStringFieldAsksTheCacheTwice() throws Exception {
        assertName(load(stringRecord("warm-up"), new StringRecord()), "warm-up");
        MemberCache.resetCounters();

        for (int i = 0; i < WARM_LOADS; i++) {
            assertName(load(stringRecord("name" + i), new StringRecord()), "name" + i);
        }
        assertWarmLoadsAsked(2L, "(readField, then readString for the value it stores)");
    }

    /**
     * The same for a nested structure field. Two sites ask for its setter:
     * {@code InputStreamLoader.readField}, as for every field, and then
     * {@code GenericLoader.readClassInstance(Field)} — through {@code setterOf} — for
     * the nested instance it stores. The nested structure declares no ordered field,
     * so no read inside it asks for a setter and nothing but these two sites can meet
     * the bound. The bound: two asks per load, so a thousand warm loads ask at least
     * two thousand times, and not one computation.
     */
    @Test
    public void testEveryReadOfANestedStructureFieldAsksTheCacheTwice() throws Exception {
        NestedRecord warmUp = load(nestedRecord(), new NestedRecord());
        Assert.assertNotNull(warmUp.getPoint(), "precondition: the nested structure must be read");
        MemberCache.resetCounters();

        for (int i = 0; i < WARM_LOADS; i++) {
            NestedRecord loaded = load(nestedRecord(), new NestedRecord());
            Assert.assertNotNull(loaded.getPoint(), "load " + i + ": the nested structure must be read");
        }
        assertWarmLoadsAsked(2L, "(readField, then readClassInstance(Field) for the value it stores)");
    }

    /**
     * The same for an array field. Two sites ask for its setter:
     * {@code InputStreamLoader.readField}, as for every field, and then
     * {@code GenericLoader.readArray} — through {@code setterOf} — for the array it
     * stores; the elements of a primitive array are read without a setter. The bound:
     * two asks per load, so a thousand warm loads ask at least two thousand times, and
     * not one computation.
     */
    @Test
    public void testEveryReadOfAnArrayFieldAsksTheCacheTwice() throws Exception {
        assertCodes(load(arrayRecord(7, 8), new ArrayRecord()), 7, 8);
        MemberCache.resetCounters();

        for (int i = 0; i < WARM_LOADS; i++) {
            assertCodes(load(arrayRecord(i, i + 1), new ArrayRecord()), i, i + 1);
        }
        assertWarmLoadsAsked(2L, "(readField, then readArray for the value it stores)");
    }

    /**
     * The same for a map field the loader creates: the getter returns {@code null}, so
     * the loader reads the pairs into a new map and installs it through the setter. Two
     * sites ask for that setter: {@code InputStreamLoader.readField}, as for every
     * field, and then {@code GenericLoader.readMap} — through {@code setterOf} — before
     * it reads the first pair (issue 28). The bound: two asks per load, so a thousand
     * warm loads ask at least two thousand times, and not one computation. A map that
     * the getter returns pre-initialized is filled in place and asked for once, by
     * {@code readField} alone — not the structure of this test.
     */
    @Test
    public void testEveryReadOfAMapFieldTheLoaderCreatesAsksTheCacheTwice() throws Exception {
        MapRecord warmUp = load(mapRecord("warm-up", 1), new MapRecord());
        Assert.assertEquals(warmUp.getPairs(), Map.of("warm-up", 1), "precondition: the map must be read");
        MemberCache.resetCounters();

        for (int i = 0; i < WARM_LOADS; i++) {
            MapRecord loaded = load(mapRecord("key" + i, i), new MapRecord());
            Assert.assertEquals(loaded.getPairs(), Map.of("key" + i, i), "load " + i + ": the map must be read");
        }
        assertWarmLoadsAsked(2L, "(readField, then readMap for the map it creates)");
    }

    /**
     * The copy of a class switch asks the cache for every setter it invokes:
     * {@code CastHelperImpl.cast} resolves the setter of every ordered field of the
     * source on the class of the inheritor through {@link MemberCache#setter}, one ask
     * per copied field. The counter of the computations can not tell a copy that
     * resolves the setters by itself from one that asks (see
     * {@link #testEveryReadOfAScalarFieldAsksTheCache}). The bound: one ask per copied
     * field — three here — for one cast on the warm cache, and not one computation.
     */
    @Test
    public void testACastAsksTheCacheOncePerCopiedField() throws Exception {
        CopiedSource source = copiedSource(1, 2, 3);
        // the warm-up cast brings the three pairs into the cache
        new CastHelperImpl().cast(source, new CopiedTarget());
        // the counted cast counts for itself
        MemberCache.resetCounters();

        CopiedTarget target = new CopiedTarget();
        Assert.assertSame(target, new CastHelperImpl().cast(source, target), "the cast must return the inheritor");
        Assert.assertEquals(target.getFirst(), 1, "the first field must be copied");
        Assert.assertEquals(target.getSecond(), 2, "the second field must be copied");
        Assert.assertEquals(target.getThird(), 3, "the third field must be copied");
        Assert.assertEquals(MemberCache.settersComputed.sum(), 0L,
                "a warm cast must compute no setter: the entries of the pairs are reused");
        assertAtLeast(MemberCache.setterRequests.sum(), COPIED_FIELDS,
                "every copied field must be asked of the cache (CastHelperImpl.cast)");
    }

    /**
     * A call that is rejected before the cache is no request: a {@code null} argument,
     * a field that does not belong to the target class. Neither the computations nor
     * the requests move for it — the counter of the requests counts the calls that
     * reach the cache, whatever answer they get.
     */
    @Test
    public void testARejectedLookupIsNotARequest() throws Exception {
        Field name = Record.class.getDeclaredField("name");
        Assert.assertNotNull(foreignFieldMessage(String.class, name), "a field of an unrelated class is rejected");
        try {
            MemberCache.setter(null, name);
            Assert.fail("a null target must be rejected");
        } catch (NullPointerException e) {
            // the rejection this test is about
        }
        try {
            MemberCache.setter(Record.class, null);
            Assert.fail("a null field must be rejected");
        } catch (NullPointerException e) {
            // the rejection this test is about
        }
        Assert.assertEquals(MemberCache.setterRequests.sum(), 0L,
                "a call rejected before the cache must not be counted as a request");
        assertNoCounters();
    }

    /**
     * Several threads load several structures at the same time, each structure in a
     * round of its own, on a cold cache: no load fails, every loaded record equals the
     * record of a sequential load, and the setter of every pair is computed once,
     * however many threads ask for a pair at once.
     *
     * <p>Three things make the race wide. Every round begins with all threads running:
     * {@link RacingRounds} releases a round only when every thread has arrived and is
     * spinning, and there are seven rounds, so the threads start together seven times.
     * The structures are seven subclasses of the record, each with two cold pairs of
     * its own since the runtime class is part of the key, so the threads meet on
     * fourteen cold keys. And one sequential load of the record, the ordered fields and
     * the instances of the subclasses are made before the race: of the library's work
     * nothing but their pairs is cold when the threads meet, so no thread gets ahead of
     * the others by computing something they do not have.
     *
     * <p>The race stays probabilistic: whether two threads really meet inside the
     * computation of a pair is up to the scheduler of the machine — a thread that is
     * not running when its round is released arrives too late —, so a "read — compute
     * — put" sequence instead of {@code computeIfAbsent} fails here with a high
     * probability and never with certainty. SpotBugs ({@code AT_SEQUENCE_OF_CALLS})
     * rejects one shape of such a sequence for certain — a {@code get} or a
     * {@code containsKey} of the map followed by a {@code put} —, but not every shape:
     * a {@code get} followed by {@code putIfAbsent} passes it, and that one only this
     * race can catch, probabilistically. The counter of the requests does not help
     * there either: a pair that two threads compute at once is still asked for once
     * per read. The exact number holds in every case for the cache as it is: a pair is
     * computed once whatever the threads do.
     */
    @Test
    public void testConcurrentLoadsComputeEachSetterOnce() throws Exception {
        final int threadCount = RACING_THREADS;
        final byte[] record = racingRecord("same", 42);

        // one sequential load of the record, and the ordered fields of every subclass
        assertRacing(load(record, new RacingRecord()), "same", 42);
        Assert.assertEquals(MemberCache.settersComputed.sum(), RACING_RECORD_PAIRS,
                "precondition: the sequential load computes the three pairs of the record");
        for (Class<? extends RacingRecord> structure : RACING_STRUCTURES) {
            FieldsBuilder.buildFields(structure.getDeclaredConstructor().newInstance(), null);
        }
        // the instances the threads load, made here and not in the race
        final RacingRecord[][] loaded = new RacingRecord[threadCount][RACING_STRUCTURES.size()];
        for (RacingRecord[] loadedByOneThread : loaded) {
            for (int round = 0; round < loadedByOneThread.length; round++) {
                loadedByOneThread[round] = RACING_STRUCTURES.get(round).getDeclaredConstructor().newInstance();
            }
        }
        // the race counts the pairs of the raced structures alone
        MemberCache.resetCounters();

        RacingRounds.race(threadCount, RACING_STRUCTURES.size(), "setter-cache-", (threadIndex, round) ->
                load(record, loaded[threadIndex][round]));
        Assert.assertEquals(MemberCache.settersComputed.sum(), RACING_SUBCLASS_PAIRS * RACING_STRUCTURES.size(),
                "the setter must be computed once per pair, however many threads ask for a pair at once");

        // the sequential loads after the race: on the warm cache they compute nothing more
        for (int round = 0; round < RACING_STRUCTURES.size(); round++) {
            RacingRecord reference = load(record, RACING_STRUCTURES.get(round).getDeclaredConstructor().newInstance());
            assertRacing(reference, "same", 42);
            for (RacingRecord[] loadedByOneThread : loaded) {
                // every thread loaded its own instance of the structure: a load that did
                // not happen would leave the fields of that instance unset
                RacingRecord racingRecord = loadedByOneThread[round];
                Assert.assertEquals(racingRecord.getName(), reference.getName(),
                        "the String field must equal the sequential load");
                Assert.assertEquals(racingRecord.getPoint().getX(), reference.getPoint().getX(),
                        "the field of the nested structure must equal the sequential load");
            }
        }
        Assert.assertEquals(MemberCache.settersComputed.sum(), RACING_SUBCLASS_PAIRS * RACING_STRUCTURES.size(),
                "the sequential loads after the race must compute nothing more");
    }

    private static void assertRacing(RacingRecord record, String name, int x) {
        Assert.assertEquals(record.getName(), name, "the String field of the record");
        Assert.assertEquals(record.getPoint().getX(), x, "the field of the nested structure of the record");
    }

    private static void assertLeaves(ListRecord record, int leafCount) {
        Assert.assertEquals(record.getCount(), leafCount, "the counter field");
        Assert.assertEquals(record.getLeaves().size(), leafCount, "the number of the leaves read");
        for (int i = 0; i < leafCount; i++) {
            Leaf leaf = record.getLeaves().get(i);
            Assert.assertEquals(leaf.getInner().getX(), i, "the field of the nested structure of leaf " + i);
            Assert.assertEquals(leaf.getCodes(), new int[]{i, i}, "the array field of leaf " + i);
        }
    }

    private static void assertRecord(Record record, int i) {
        Assert.assertEquals(record.getNumber(), i, "the number field of record " + i);
        Assert.assertEquals(record.getName(), "name" + i, "the String field of record " + i);
        Assert.assertEquals(record.getPoint().getX(), i, "the field of the nested structure of record " + i);
        Assert.assertEquals(record.getCodes(), new int[]{i, i + 1}, "the array field of record " + i);
        Assert.assertEquals(record.getPairs(), Map.of("key" + i, i), "the map field of record " + i);
    }

    private static void assertSwitched(SwitchChild child, int tag, int own) {
        Assert.assertEquals(child.getTag(), tag, "the field of the base class, read before the switch and copied");
        Assert.assertEquals(child.getSelector(), 0, "the field of the root class, read before the switch and copied");
        Assert.assertEquals(child.getOwn(), own, "the own field of the inheritor, read after the switch");
    }

    private static void assertScalar(ScalarRecord record, int number) {
        Assert.assertEquals(record.getNumber(), number, "the number field of the record");
    }

    private static void assertName(StringRecord record, String name) {
        Assert.assertEquals(record.getName(), name, "the string field of the record");
    }

    private static void assertCodes(ArrayRecord record, int first, int second) {
        Assert.assertEquals(record.getCodes(), new int[]{first, second}, "the array field of the record");
    }

    /**
     * What every request test of a load asserts after its warm loads: the loads
     * computed nothing, and they asked the cache for the setter at least
     * {@code asksPerLoad} times per load — a lower bound, see {@link #assertAtLeast}.
     *
     * @param asksPerLoad the sites that ask for the setter of the field in one load
     * @param sites       those sites, for the failure message
     */
    private static void assertWarmLoadsAsked(long asksPerLoad, String sites) {
        Assert.assertEquals(MemberCache.settersComputed.sum(), 0L,
                "a warm load must compute no setter: the entries of the pairs are reused");
        assertAtLeast(MemberCache.setterRequests.sum(), asksPerLoad * WARM_LOADS,
                "every warm load must ask the cache for the setter of its field " + sites);
    }

    /**
     * A lower bound on a counter of requests, never an exact number: a change that asks
     * the cache once more passes, and one that asks less than the bound — a reader that
     * resolves the setter by itself — fails.
     */
    private static void assertAtLeast(long actual, long bound, String what) {
        if (actual < bound) {
            Assert.fail(what + ": at least " + bound + " asks expected, but the cache was asked " + actual + " times");
        }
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

    /**
     * The message of the rejection of a field that does not belong to the target; fails
     * when the call is answered instead of rejected.
     */
    private static String foreignFieldMessage(Class<?> target, Field field) {
        try {
            MemberCache.setter(target, field);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        throw new AssertionError("the field " + field.getName() + " of " + field.getDeclaringClass().getName()
                + " does not belong to " + target.getName() + ": the lookup must reject it before anything is touched");
    }

    @SuppressWarnings("unchecked")
    private static <T> T load(byte[] data, T instance) throws FieldReadException {
        return (T) new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    /**
     * The stream of a {@link ListRecord} with {@code leafCount} leaves: the counter, then
     * per leaf the {@code int} of the nested structure and the two {@code int}s of the
     * array, both {@code i} for leaf {@code i}.
     */
    private static byte[] listRecord(int leafCount) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(leafCount);
        for (int i = 0; i < leafCount; i++) {
            out.writeInt(i);
            out.writeInt(i);
            out.writeInt(i);
        }
        return buf.toByteArray();
    }

    /**
     * The stream of record {@code i} of {@link Record}: a number, a terminated string,
     * the {@code int} of the nested structure, two array elements and one map pair.
     */
    private static byte[] record(int i) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(i);
        out.write(("name" + i).getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(i);
        out.writeInt(i);
        out.writeInt(i + 1);
        out.write(("key" + i).getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(i);
        return buf.toByteArray();
    }

    /** The stream of a class switch: the tag of the base class, the selector, the own field of the inheritor. */
    private static byte[] switchRecord(int tag, int own) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(tag);
        out.writeInt(0);
        out.writeInt(own);
        return buf.toByteArray();
    }

    /** The stream of one sibling record: the inherited {@code int}. */
    private static byte[] siblingRecord(int value) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        new DataOutputStream(buf).writeInt(value);
        return buf.toByteArray();
    }

    /** The stream of a {@link RacingRecord}: a terminated string and the {@code int} of the nested structure. */
    private static byte[] racingRecord(String name, int x) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.write(name.getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(x);
        return buf.toByteArray();
    }

    /** The stream of a {@link ScalarRecord}: one {@code int}. */
    private static byte[] scalarRecord(int number) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        new DataOutputStream(buf).writeInt(number);
        return buf.toByteArray();
    }

    /** The stream of a {@link StringRecord}: one null-terminated string. */
    private static byte[] stringRecord(String name) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.write(name.getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        return buf.toByteArray();
    }

    /** The stream of a {@link NestedRecord}: nothing — the nested structure declares no ordered field. */
    private static byte[] nestedRecord() {
        return new byte[0];
    }

    /** The stream of an {@link ArrayRecord}: the two {@code int}s of the array. */
    private static byte[] arrayRecord(int first, int second) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(first);
        out.writeInt(second);
        return buf.toByteArray();
    }

    /** The stream of a {@link MapRecord}: one pair, a terminated string and an {@code int}. */
    private static byte[] mapRecord(String key, int value) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.write(key.getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(value);
        return buf.toByteArray();
    }

    /** A {@link CopiedSource} with its three numbers set, as a class switch leaves the root: fully read. */
    private static CopiedSource copiedSource(int first, int second, int third) {
        CopiedSource source = new CopiedSource();
        source.setFirst(first);
        source.setSecond(second);
        source.setThird(third);
        return source;
    }

    /**
     * A record with a counter and a sized list of nested leaves. Its pairs — and those of
     * {@link Leaf} and {@link Inner} — belong to
     * {@link #testThousandValuesOfOneFieldComputeTheSetterOnce} alone.
     */
    public static class ListRecord {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Leaf> leaves = new ArrayList<>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Leaf> getLeaves() {
            return leaves;
        }

        public void setLeaves(List<Leaf> leaves) {
            this.leaves = leaves;
        }
    }

    /**
     * One leaf of the list: a nested structure field and an array field — the two kinds
     * of field whose setter was looked up on every read before the cache.
     */
    public static class Leaf {
        @FieldOrder(index = 1)
        private Inner inner;
        @FieldOrder(index = 2)
        @ContainerSize(value = 2)
        private int[] codes;

        public Inner getInner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }

        public int[] getCodes() {
            return codes;
        }

        public void setCodes(int[] codes) {
            this.codes = codes;
        }
    }

    public static class Inner {
        @FieldOrder(index = 1)
        private int x;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    /**
     * A record with one field of every kind: a number, a {@code String}, a nested
     * structure, an array and a {@code Map} the loader creates and installs. Its pairs —
     * and the one of {@link Point} — belong to
     * {@link #testThousandSeparateLoadTreesComputeTheSetterOnce} alone.
     */
    public static class Record {
        @FieldOrder(index = 1)
        private int number;
        @FieldOrder(index = 2)
        private String name;
        @FieldOrder(index = 3)
        private Point point;
        @FieldOrder(index = 4)
        @ContainerSize(value = 2)
        private int[] codes;
        @FieldOrder(index = 5)
        @ContainerSize(value = 1)
        private Map<String, Integer> pairs;

        public int getNumber() {
            return number;
        }

        public void setNumber(int number) {
            this.number = number;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public Point getPoint() {
            return point;
        }

        public void setPoint(Point point) {
            this.point = point;
        }

        public int[] getCodes() {
            return codes;
        }

        public void setCodes(int[] codes) {
            this.codes = codes;
        }

        public Map<String, Integer> getPairs() {
            return pairs;
        }

        public void setPairs(Map<String, Integer> pairs) {
            this.pairs = pairs;
        }
    }

    public static class Point {
        @FieldOrder(index = 1)
        private int x;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    /** The base class of the switch test: its one field is read and then copied into the inheritor. */
    public static class SwitchBase {
        @FieldOrder(index = 1)
        private int tag;

        public int getTag() {
            return tag;
        }

        public void setTag(int tag) {
            this.tag = tag;
        }
    }

    /** The root of the switch test: read, then switched to {@link SwitchChild}. */
    public static class SwitchRoot extends SwitchBase implements HasSubclass<SwitchRoot> {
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

    /** The inheritor of the switch test: it inherits the two copied fields and declares one of its own. */
    public static class SwitchChild extends SwitchRoot {
        @FieldOrder(index = 3)
        private int own;

        public int getOwn() {
            return own;
        }

        public void setOwn(int own) {
            this.own = own;
        }
    }

    /** Declares the inherited field. Its own setter is not public, so only a sibling's setter is ever found. */
    public static class SiblingBase {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        protected void setValue(int value) {
            this.value = value;
        }
    }

    /** The first sibling: its own public setter for the inherited field. */
    public static class SiblingLeft extends SiblingBase {
        private String setterOwner = "";

        @Override
        public void setValue(int value) {
            super.setValue(value);
            setterOwner = "left";
        }

        public String getSetterOwner() {
            return setterOwner;
        }
    }

    /** The second sibling: another public setter for the same inherited field. */
    public static class SiblingRight extends SiblingBase {
        private String setterOwner = "";

        @Override
        public void setValue(int value) {
            super.setValue(value);
            setterOwner = "right";
        }

        public String getSetterOwner() {
            return setterOwner;
        }
    }

    /**
     * The record of the concurrent test, as classes of their own: its race needs a cold
     * cache for its pairs, which the loads of the other tests would have warmed. The
     * record itself is loaded once, sequentially, before the race; the race loads the
     * subclasses below.
     */
    public static class RacingRecord {
        @FieldOrder(index = 1)
        private String name;
        @FieldOrder(index = 2)
        private RacingPoint point;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public RacingPoint getPoint() {
            return point;
        }

        public void setPoint(RacingPoint point) {
            this.point = point;
        }
    }

    public static class RacingPoint {
        @FieldOrder(index = 1)
        private int x;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }
    }

    /**
     * The first structure of the concurrent test: the record with another runtime
     * class. It declares no field and has two cold pairs of its own all the same —
     * (RacingRecord2, name) and (RacingRecord2, point) — because the runtime class is
     * part of the key.
     */
    public static class RacingRecord2 extends RacingRecord {
    }

    /** The second structure of the concurrent test, like {@link RacingRecord2}. */
    public static class RacingRecord3 extends RacingRecord {
    }

    /** The third structure of the concurrent test, like {@link RacingRecord2}. */
    public static class RacingRecord4 extends RacingRecord {
    }

    /** The fourth structure of the concurrent test, like {@link RacingRecord2}. */
    public static class RacingRecord5 extends RacingRecord {
    }

    /** The fifth structure of the concurrent test, like {@link RacingRecord2}. */
    public static class RacingRecord6 extends RacingRecord {
    }

    /** The sixth structure of the concurrent test, like {@link RacingRecord2}. */
    public static class RacingRecord7 extends RacingRecord {
    }

    /** The seventh structure of the concurrent test, like {@link RacingRecord2}. */
    public static class RacingRecord8 extends RacingRecord {
    }

    /** Declares the field the two key siblings inherit. Its own setter is not public. */
    public static class KeyBase {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        protected void setValue(int value) {
            this.value = value;
        }
    }

    /** The first class of the key test: its own public setter for the inherited field. */
    public static class KeyLeft extends KeyBase {
        @Override
        public void setValue(int value) {
            super.setValue(value);
        }
    }

    /** The second class of the key test: another public setter for the same inherited field. */
    public static class KeyRight extends KeyBase {
        @Override
        public void setValue(int value) {
            super.setValue(value);
        }
    }

    /** Declares the field whose three {@code Field} objects the key test asks for; the loader never reads it. */
    public static class DeclaredOnce {
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /** A class without a setter for its only ordered field. */
    public static class WithoutSetter {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }
    }

    /**
     * A structure with one scalar field: only {@code readField} asks for its setter.
     * Its pair belongs to {@link #testEveryReadOfAScalarFieldAsksTheCache}.
     */
    public static class ScalarRecord {
        @FieldOrder(index = 1)
        private int number;

        public int getNumber() {
            return number;
        }

        public void setNumber(int number) {
            this.number = number;
        }
    }

    /**
     * A structure with one {@code String} field: {@code readField} and {@code readString}
     * ask for its setter. Its pair belongs to
     * {@link #testEveryReadOfAStringFieldAsksTheCacheTwice}.
     */
    public static class StringRecord {
        @FieldOrder(index = 1)
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    /**
     * A structure with one nested structure field: {@code readField} and
     * {@code readClassInstance(Field)} ask for its setter. Its pair belongs to
     * {@link #testEveryReadOfANestedStructureFieldAsksTheCacheTwice}.
     */
    public static class NestedRecord {
        @FieldOrder(index = 1)
        private Empty point;

        public Empty getPoint() {
            return point;
        }

        public void setPoint(Empty point) {
            this.point = point;
        }
    }

    /**
     * The nested structure of {@link NestedRecord}: it declares no ordered field, so
     * the loader asks for no setter while it reads it.
     */
    public static class Empty {
    }

    /**
     * A structure with one array field: {@code readField} and {@code readArray} ask for
     * its setter. Its pair belongs to
     * {@link #testEveryReadOfAnArrayFieldAsksTheCacheTwice}.
     */
    public static class ArrayRecord {
        @FieldOrder(index = 1)
        @ContainerSize(value = 2)
        private int[] codes;

        public int[] getCodes() {
            return codes;
        }

        public void setCodes(int[] codes) {
            this.codes = codes;
        }
    }

    /**
     * A structure with one map field that the loader creates — the getter returns
     * {@code null} —: {@code readField} and {@code readMap} ask for its setter. Its pair
     * belongs to {@link #testEveryReadOfAMapFieldTheLoaderCreatesAsksTheCacheTwice}.
     */
    public static class MapRecord {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private Map<String, Integer> pairs;

        public Map<String, Integer> getPairs() {
            return pairs;
        }

        public void setPairs(Map<String, Integer> pairs) {
            this.pairs = pairs;
        }
    }

    /**
     * The source of the copy test: three numbers, each with a setter. Its three pairs
     * with {@link CopiedTarget} belong to {@link #testACastAsksTheCacheOncePerCopiedField}.
     */
    public static class CopiedSource {
        @FieldOrder(index = 1)
        private int first;
        @FieldOrder(index = 2)
        private int second;
        @FieldOrder(index = 3)
        private int third;

        public int getFirst() {
            return first;
        }

        public void setFirst(int first) {
            this.first = first;
        }

        public int getSecond() {
            return second;
        }

        public void setSecond(int second) {
            this.second = second;
        }

        public int getThird() {
            return third;
        }

        public void setThird(int third) {
            this.third = third;
        }
    }

    /**
     * The target of the copy test: it inherits the three fields, and the setters one
     * cast asks the cache for are resolved against this class.
     */
    public static class CopiedTarget extends CopiedSource {
    }
}
