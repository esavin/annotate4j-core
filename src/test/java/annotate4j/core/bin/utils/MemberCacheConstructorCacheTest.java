package annotate4j.core.bin.utils;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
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
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Counters of the constructor cache (loader performance plan, task B.3): the
 * no-argument constructor of a structure class is resolved by reflection into one cached
 * value per class — at most one resolution per racing thread — and reused by every
 * further nested instance — the next instance in the same load tree, a later load,
 * another thread. Without the cache
 * {@code GenericLoader.readNestedClassInstance} ran {@code Class.getDeclaredConstructor()}
 * for every nested instance of every load, and {@code ClassSwitcherImpl.switchClass} for
 * every instance of an inheritor.
 *
 * <p>Performance is checked by counters, never by time. The counters are the package-private
 * fields of {@link MemberCache} and are reset before every test. A test that expects exact
 * numbers relies on a cold cache for its classes: the structure classes are declared in this
 * test class and requested by no other test, and the classes of one such test are requested
 * by no other test method either, so the numbers hold in any test order.
 *
 * <p>{@code constructorsComputed} counts the resolutions and {@code constructorRequests}
 * the asks. A class has one value, computed by whoever asks for it first — under a race,
 * once per racing thread at most —, so the counter of the resolutions can not tell
 * a site that instantiates a nested structure by itself and never asks the cache from one
 * that asks: both leave the same number behind. The counter of the
 * requests can: both sites that instantiate — {@code readNestedClassInstance} and
 * {@code ClassSwitcherImpl.switchClass} — are therefore pinned to ask the cache for every
 * instance, by a lower bound: a change that asks the cache once more passes, a site that
 * bypasses the cache fails. Each test states its bound and the sites it counts.
 *
 * <p><b>What the counters can not see.</b> They tell a site that never asks the cache
 * from one that asks; they can not tell a site that asks and then looks the constructor
 * up by itself anyway. A mutant of {@code readNestedClassInstance} that calls
 * {@code Class.getDeclaredConstructor()} right after
 * {@code MemberCache.noArgConstructor} passes every test of the suite: the ask is
 * counted, the class is resolved once, and a class without a constructor fails the same
 * way. The code is right — both sites use what the cache answers and look nothing up
 * but on the path of a cached miss —; nothing in the suite fails if the lookup returns
 * to a site, so only the measurement of the load time on the stand guards against it.
 *
 * <p>What the cache must not change is pinned beside the counters. A class without a
 * no-argument constructor fails every load and every class switch with the same message and
 * the genuine {@code NoSuchMethodException} of the JDK as the cause — the miss is a cached
 * answer, the failure is repeated —, and an abstract class, a non-public class, a
 * constructor that is not public and a constructor that throws fail with the same exception
 * classes, messages and cause types as without the cache. The instantiation itself stays in
 * the loader and in the switcher, which the access check of
 * {@code Constructor.newInstance} requires of the caller:
 * {@code PackagePrivateConstructorLoadTest}, in the package of the loader, pins that.
 *
 * <p>{@link MemberCache#noArgConstructor} is also called directly, for what the loader
 * can not show: that the lookup answers exactly what {@code Class.getDeclaredConstructor()}
 * answers — the constructor whatever its accessibility, and nothing for a class without
 * one, an interface, a primitive or an array class — that it returns the same object on
 * every call, that a hidden class (JEP 371) gets a value of its own, and that a
 * {@code null} argument is rejected.

 * <p>A concurrent test loads structures from several threads at once, in rounds that
 * {@link RacingRounds} starts with every thread running.
 *
 * @author Eugene Savin
 */
public class MemberCacheConstructorCacheTest {

    /**
     * The classes the loader instantiates for one load of a {@link ListRoot}:
     * {@link Item} and {@link Point} — the root itself is made by the caller of the loader.
     */
    private static final long LIST_ROOT_CLASSES = 2L;
    /** The nested instances one item of a {@link ListRoot} costs: the item and its point. */
    private static final long INSTANCES_PER_ITEM = 2L;
    /**
     * The warm loads of the request tests: a thousand, so that an ask which is missing
     * from every load is plainly missing from the counter of the requests.
     */
    private static final int WARM_LOADS = 1000;
    /** The loads and the switches of the tests of a missing constructor: the failure is repeated on each. */
    private static final int FAILING_LOADS = 4;
    /**
     * The roots of the concurrent test, raced one after the other. Every root declares a
     * list of nested structures of a class of its own, so every round meets a cold class.
     */
    private static final List<Class<? extends RacingStructure>> RACING_ROOTS = List.of(
            RacingRoot1.class, RacingRoot2.class, RacingRoot3.class, RacingRoot4.class);
    /** The nested instances one load of a racing root creates in the race: a list of eight items. */
    private static final int RACING_ITEMS = 8;
    /**
     * The threads of the concurrent test. They spin until their round is released, so
     * only as many of them start together as the machine has cores for: four is what
     * the machine of the suite has, and two threads are enough to meet on a cold class.
     */
    private static final int RACING_THREADS = 4;

    @BeforeMethod
    public void resetCounters() {
        MemberCache.resetCounters();
    }

    /**
     * A thousand nested instances of two classes, read by one load tree. The warm-up load
     * resolves the constructor of every class once, and the thousand further instances
     * resolve nothing — while every one of them asks the cache: a site that went to
     * {@code Class.getDeclaredConstructor()} directly would not.
     */
    @Test
    public void testThousandNestedInstancesResolveTheConstructorOnce() throws Exception {
        // the warm-up load on the cold cache: one item
        ListRoot warmUp = load(listRoot(new int[]{7}), new ListRoot());
        assertItems(warmUp, new int[]{7});
        long resolvedByWarmUp = MemberCache.constructorsComputed.sum();

        // a thousand further items, each a nested instance of its own with a nested point
        int[] values = new int[1000];
        for (int i = 0; i < values.length; i++) {
            values[i] = i;
        }
        ListRoot loaded = load(listRoot(values), new ListRoot());
        assertItems(loaded, values);
        Assert.assertEquals(MemberCache.constructorsComputed.sum() - resolvedByWarmUp, 0L,
                "a thousand further nested instances must resolve no constructor: the entries of the classes are reused");
        Assert.assertEquals(resolvedByWarmUp, LIST_ROOT_CLASSES,
                "the warm-up load must resolve the constructor once per class the loader instantiates");
        assertAtLeast(MemberCache.constructorRequests.sum(), (long) values.length * INSTANCES_PER_ITEM,
                "every nested instance must ask the cache for its constructor (GenericLoader.readNestedClassInstance)");
    }

    /**
     * A class switch instantiates the inheritor. A warm-up load resolves the constructor
     * of the inheritor once, and a thousand further load trees resolve nothing — while
     * every switch asks the cache.
     */
    @Test
    public void testAClassSwitchOfALaterLoadTreeResolvesTheConstructorOnce() throws Exception {
        // the warm-up load on the cold cache
        SwitchChild warmUp = (SwitchChild) load(switchRecord(1, 7), new SwitchRoot());
        assertSwitched(warmUp, 1, 7);
        Assert.assertEquals(MemberCache.constructorsComputed.sum(), 1L,
                "the warm-up load must resolve the constructor of the inheritor once");
        // the warm loads count for themselves
        MemberCache.resetCounters();

        for (int i = 0; i < WARM_LOADS; i++) {
            SwitchChild child = (SwitchChild) load(switchRecord(i, i + 1), new SwitchRoot());
            assertSwitched(child, i, i + 1);
        }
        Assert.assertEquals(MemberCache.constructorsComputed.sum(), 0L,
                "a warm class switch must resolve no constructor again: the entry of the inheritor class is reused");
        assertAtLeast(MemberCache.constructorRequests.sum(), WARM_LOADS,
                "every class switch must ask the cache for the constructor of the inheritor (ClassSwitcherImpl.switchClass)");
    }

    /**
     * A nested structure class without a no-argument constructor. The loader fails every
     * load with the same {@code FieldReadException} message, and the cause is the
     * exception a direct reflective lookup throws for the missing constructor: thrown by
     * that lookup itself — its stack trace runs through
     * {@code Class.getDeclaredConstructor} — and an object of its own on every load. The
     * miss is an answer of the cache: it is resolved once, by the first load, and the
     * failure is repeated by every load all the same, which still asks.
     */
    @Test
    public void testAClassWithoutANoArgConstructorFailsOnEveryLoad() throws Exception {
        // the stream carries the int of the field of the nested structure; it is never reached
        byte[] data = {0, 0, 0, 42};
        FieldReadException first = failureOf(data, new NoConstructorRoot());
        Assert.assertEquals(first.getMessage(),
                "Can not instantiate new instance of " + NoConstructor.class.getName() + " class");
        assertReflectiveCause(first, NoConstructor.class);

        for (int load = 2; load <= FAILING_LOADS; load++) {
            FieldReadException failure = failureOf(data, new NoConstructorRoot());
            Assert.assertEquals(failure.getMessage(), first.getMessage(),
                    "load " + load + ": the same message on every load");
            assertReflectiveCause(failure, NoConstructor.class);
            Assert.assertNotSame(first.getCause(), failure.getCause(),
                    "load " + load + ": every failing load must carry the exception of a lookup of its own,"
                            + " not one kept object");
        }
        Assert.assertEquals(MemberCache.constructorsComputed.sum(), 1L,
                "the miss is resolved once and answered from the cache afterwards");
        Assert.assertEquals(MemberCache.constructorRequests.sum(), (long) FAILING_LOADS,
                "every failing load asks the cache for the constructor (GenericLoader.readNestedClassInstance)");
    }

    /**
     * The same through a class switch: {@code ClassSwitcherImpl.switchClass} instantiates
     * the inheritor and fails with the {@code ResolveException} of the same text, caused by
     * the genuine {@code NoSuchMethodException} of the JDK — on every switch, with the miss
     * resolved once.
     */
    @Test
    public void testAClassSwitchToAnInheritorWithoutANoArgConstructorFailsOnEverySwitch() throws Exception {
        NoConstructorSwitchRoot root = new NoConstructorSwitchRoot();
        root.setSelector(5);
        ResolveException first = switchFailureOf(root);
        Assert.assertEquals(first.getMessage(),
                "Can not instantiate new instance of " + NoConstructorChild.class.getName() + " class");
        assertReflectiveCause(first, NoConstructorChild.class);

        for (int attempt = 2; attempt <= FAILING_LOADS; attempt++) {
            ResolveException failure = switchFailureOf(root);
            Assert.assertEquals(failure.getMessage(), first.getMessage(),
                    "switch " + attempt + ": the same message on every switch");
            assertReflectiveCause(failure, NoConstructorChild.class);
            Assert.assertNotSame(first.getCause(), failure.getCause(),
                    "switch " + attempt + ": every failing switch must carry the exception of a lookup of its own,"
                            + " not one kept object");
        }
        Assert.assertEquals(MemberCache.constructorsComputed.sum(), 1L,
                "the miss is resolved once and answered from the cache afterwards");
        Assert.assertEquals(MemberCache.constructorRequests.sum(), (long) FAILING_LOADS,
                "every failing switch asks the cache for the constructor (ClassSwitcherImpl.switchClass)");
    }

    /**
     * The same on the load path: the {@code ResolveException} of the switch reaches the
     * caller of the load wrapped in a {@code FieldReadException}, with the same message as
     * before the cache and the genuine cause at the bottom. The structure is one of this
     * test's own, {@link NoConstructorLoadSwitchRoot} and {@link NoConstructorLoadChild}:
     * {@link NoConstructorChild} belongs to the test that counts the resolutions of the
     * switch, and a load of this test must not resolve its constructor first.
     */
    @Test
    public void testALoadThatSwitchesToAnInheritorWithoutANoArgConstructorFailsTheSameWay() throws Exception {
        // the stream carries the selector of the root, read before the switch
        byte[] data = {0, 0, 0, 5};
        FieldReadException failure = failureOf(data, new NoConstructorLoadSwitchRoot());
        Assert.assertEquals(failure.getMessage(), ResolveException.class.getName()
                        + ": Can not instantiate new instance of " + NoConstructorLoadChild.class.getName() + " class",
                "the load wraps the ResolveException of the switch as it is");
        Assert.assertTrue(failure.getCause() instanceof ResolveException,
                "the cause must be the ResolveException of the switch, was: " + failure.getCause());
        Assert.assertEquals(failure.getCause().getMessage(),
                "Can not instantiate new instance of " + NoConstructorLoadChild.class.getName() + " class");
        assertReflectiveCause(failure.getCause(), NoConstructorLoadChild.class);
    }

    /**
     * An abstract nested class: its constructor is found, and the instantiation fails in
     * {@code Constructor.newInstance} with an {@code InstantiationException} — the same
     * message and the same cause type on every load, as without the cache.
     */
    @Test
    public void testAnAbstractNestedClassFailsWithAnInstantiationException() throws Exception {
        assertFailsLikeBefore(AbstractRoot.class, AbstractNested.class, InstantiationException.class);
    }

    /**
     * A non-public nested class: the loader is in another package, so the instantiation
     * fails with an {@code IllegalAccessException} — the same on every load.
     */
    @Test
    public void testANonPublicNestedClassFailsWithAnIllegalAccessException() throws Exception {
        Assert.assertFalse(Modifier.isPublic(PkgPrivateNested.class.getModifiers()),
                "precondition: the nested class is not public");
        assertFailsLikeBefore(PkgPrivateRoot.class, PkgPrivateNested.class, IllegalAccessException.class);
    }

    /**
     * A public nested class with a constructor that is not public: the loader can find the
     * constructor and can not invoke it — an {@code IllegalAccessException} on every load.
     */
    @Test
    public void testANonPublicConstructorFailsWithAnIllegalAccessException() throws Exception {
        Assert.assertFalse(Modifier.isPublic(PrivateConstructorNested.class.getDeclaredConstructor().getModifiers()),
                "precondition: the no-argument constructor is not public");
        assertFailsLikeBefore(PrivateConstructorRoot.class, PrivateConstructorNested.class, IllegalAccessException.class);
    }

    /**
     * A constructor that throws: the {@code InvocationTargetException} of the
     * instantiation is the cause, with the exception of the constructor at the bottom —
     * the same on every load.
     */
    @Test
    public void testAConstructorThatThrowsFailsWithTheInvocationTargetException() throws Exception {
        for (int load = 1; load <= FAILING_LOADS; load++) {
            FieldReadException failure = failureOf(record(42), new ThrowingRoot());
            Assert.assertEquals(failure.getMessage(),
                    "Can not instantiate new instance of " + ThrowingNested.class.getName() + " class",
                    "load " + load + ": the message");
            Assert.assertEquals(failure.getCause().getClass(), InvocationTargetException.class,
                    "load " + load + ": the cause type");
            Assert.assertTrue(failure.getCause().getCause() instanceof IllegalStateException,
                    "load " + load + ": the exception of the constructor must be at the bottom, was: "
                            + failure.getCause().getCause());
            Assert.assertEquals(failure.getCause().getCause().getMessage(), "constructor failure",
                    "load " + load + ": the message of the exception of the constructor");
        }
    }

    /**
     * Several threads load the same structure at the same time, each structure in a
     * round of its own, on a cold cache for its nested class: no load fails, every
     * loaded structure equals the one of a sequential load, every nested instance asks
     * the cache for its constructor, the race resolves the constructor of a class at
     * most once per thread — and nothing is resolved once more afterwards.
     *
     * <p>Why "at most once per thread" and not "once": {@link ClassValue} promises
     * that one value is associated with a class and returned to every caller, not that
     * the value is computed once. The threads that meet a cold class before its value
     * is associated may each compute it — one lookup more per racing thread, for that
     * one class, and one result kept. The computation is a pure lookup, so that costs
     * nothing but the lookup. Measured with this race: six to eight resolutions for
     * four classes, on JDK 21 and on JDK 25 alike, never fewer than four. The number is
     * pinned where it is exact: after the race nothing is resolved any more, and every
     * nested instance asks exactly once.
     *
     * <p>Three things make the race wide, as in the concurrent tests of the setter
     * caches. Every round begins with all threads running: {@link RacingRounds}
     * releases a round only when every thread has arrived and is spinning, and there
     * are four rounds. The structures are four roots of their own, each with a nested
     * structure of a class of its own, so the threads meet on four cold classes. And
     * one sequential load of every root with an empty list, and the instances the
     * threads load, are made before the race: of the library's work nothing but the
     * constructor of the nested class of a round is cold when the threads meet.
     */
    @Test
    public void testConcurrentLoadsResolveEachConstructorOncePerThreadAtMost() throws Exception {
        final int threadCount = RACING_THREADS;
        final int rounds = RACING_ROOTS.size();

        // one sequential load of every root with no item: everything of the root is warm,
        // the constructor of its nested class is not
        for (Class<? extends RacingStructure> root : RACING_ROOTS) {
            RacingStructure warm = load(racingRecord(new int[0]), root.getDeclaredConstructor().newInstance());
            Assert.assertTrue(warm.getItems().isEmpty(), "precondition: the root loads an empty list");
        }
        // the instances the threads load, made here and not in the race
        final RacingStructure[][] loaded = new RacingStructure[threadCount][rounds];
        for (int threadIndex = 0; threadIndex < threadCount; threadIndex++) {
            for (int round = 0; round < rounds; round++) {
                loaded[threadIndex][round] = RACING_ROOTS.get(round).getDeclaredConstructor().newInstance();
            }
        }
        final int[] values = new int[RACING_ITEMS];
        for (int i = 0; i < values.length; i++) {
            values[i] = i;
        }
        final byte[] record = racingRecord(values);
        // the race counts the constructors of its rounds alone
        MemberCache.resetCounters();

        RacingRounds.race(threadCount, rounds, "constructor-cache-", (threadIndex, round) ->
                load(record, loaded[threadIndex][round]));
        final long resolvedByRace = MemberCache.constructorsComputed.sum();
        Assert.assertTrue(resolvedByRace >= rounds,
                "the constructor of every class must be resolved by the race, at least once: " + resolvedByRace);
        Assert.assertTrue(resolvedByRace <= (long) threadCount * rounds,
                "the constructor of a class must be resolved at most once per racing thread: "
                        + threadCount * rounds + " expected at most, but " + resolvedByRace + " were resolved");
        Assert.assertEquals(MemberCache.constructorRequests.sum(), (long) threadCount * rounds * RACING_ITEMS,
                "every nested instance of every thread must ask the cache for its constructor");

        // the sequential loads after the race: on the warm cache they resolve nothing more
        for (int round = 0; round < rounds; round++) {
            RacingStructure reference = load(record, RACING_ROOTS.get(round).getDeclaredConstructor().newInstance());
            assertRacing(reference, values);
            for (int threadIndex = 0; threadIndex < threadCount; threadIndex++) {
                // every thread loaded its own instance: a load that did not happen would
                // leave the list of that instance empty
                assertRacing(loaded[threadIndex][round], values);
            }
        }
        Assert.assertEquals(MemberCache.constructorsComputed.sum(), resolvedByRace,
                "the sequential loads after the race must resolve nothing more");
    }

    /**
     * The lookup itself, for what the loader can not show. It answers exactly what
     * {@code Class.getDeclaredConstructor()} answers: the constructor the class
     * declares, whatever its accessibility — a private one is found and returned as it
     * is, nothing is made accessible —, and nothing for a class without one, an
     * interface, a primitive or an array class. A class is resolved when it is asked
     * for the first time; every further call returns the same {@link Constructor}.
     */
    @Test
    public void testTheLookupAnswersWhatTheReflectiveLookupAnswers() throws Exception {
        long before = MemberCache.constructorsComputed.sum();
        long asked = MemberCache.constructorRequests.sum();
        Constructor<?> declared = Direct.class.getDeclaredConstructor();
        Constructor<?> first = MemberCache.noArgConstructor(Direct.class);
        Assert.assertEquals(first, declared, "the no-argument constructor of the class");
        Assert.assertNotSame(first, declared,
                "the cache holds an object of its own: every reflective lookup hands out a new one");
        Assert.assertSame(MemberCache.noArgConstructor(Direct.class), first,
                "every further call must return the cached Constructor");
        Assert.assertSame(MemberCache.noArgConstructor(Direct.class), first,
                "and the call after that");
        Assert.assertEquals(MemberCache.constructorsComputed.sum() - before, 1L,
                "three calls must resolve the constructor once");
        Assert.assertEquals(MemberCache.constructorRequests.sum() - asked, 3L,
                "and every call must be a request, the calls that reuse alike");

        Constructor<?> hiddenAway = MemberCache.noArgConstructor(PrivateConstructorNested.class);
        Assert.assertNotNull(hiddenAway, "a private no-argument constructor is found: the lookup does not care for accessibility");
        Assert.assertTrue(Modifier.isPrivate(hiddenAway.getModifiers()),
                "and returned as it is: the cache makes nothing accessible (decision K6)");
        Assert.assertNotNull(MemberCache.noArgConstructor(AbstractNested.class),
                "an abstract class has a no-argument constructor all the same — it can not be instantiated, that is all");
        assertNoConstructor(DirectWithArgument.class, "a class that declares a constructor with an argument only");
        assertNoConstructor(RacingStructure.class, "an interface");
        assertNoConstructor(int.class, "a primitive");
        assertNoConstructor(int[].class, "an array class");
    }

    /**
     * A weak hidden class (JEP 371) gets a value of its own: the lookup does not mistake
     * it for the class it was defined from — it is another {@code Class} object —, and
     * resolves its constructor once like that of any other class. The value lives in the
     * hidden class, so it dies with it; that a weak hidden class is collected with its
     * value is a matter for a probe, not for a test of this suite.
     */
    @Test
    public void testAHiddenClassGetsAValueOfItsOwn() throws Exception {
        Class<?> hidden = defineWeakHiddenClass(HiddenTemplate.class);
        Assert.assertTrue(hidden.isHidden(), "precondition: the class must be hidden");
        Assert.assertNotSame(hidden, HiddenTemplate.class,
                "precondition: another Class object than the one it was defined from");

        long before = MemberCache.constructorsComputed.sum();
        long asked = MemberCache.constructorRequests.sum();
        Constructor<?> constructor = MemberCache.noArgConstructor(hidden);
        Assert.assertEquals(constructor.getDeclaringClass(), hidden, "the constructor of the hidden class itself");
        Assert.assertSame(MemberCache.noArgConstructor(hidden), constructor,
                "every further call must return the cached Constructor of the hidden class");
        Assert.assertEquals(MemberCache.constructorsComputed.sum() - before, 1L,
                "two calls must resolve the constructor of the hidden class once");
        Assert.assertEquals(MemberCache.constructorRequests.sum() - asked, 2L, "and each one is a request");
        Assert.assertNotSame(constructor, MemberCache.noArgConstructor(HiddenTemplate.class),
                "the hidden class and the class it was defined from are two classes with two values");
    }

    /**
     * A {@code null} argument is rejected before anything is touched, by a check of the
     * lookup itself: the exact message pins that it is this check that throws, and no
     * counter moves.
     */
    @Test
    public void testANullArgumentIsRejected() {
        try {
            MemberCache.noArgConstructor(null);
            Assert.fail("a null class must be rejected");
        } catch (NullPointerException e) {
            Assert.assertEquals(e.getMessage(), "clazz must not be null",
                    "the message must be the one of the check of the lookup");
        }
        Assert.assertEquals(MemberCache.constructorsComputed.sum(), 0L, "no constructor may be resolved");
        Assert.assertEquals(MemberCache.constructorRequests.sum(), 0L,
                "a call rejected before the cache must not be counted as a request");
    }

    /** The reflective lookup of the JDK throws for the class, and the cache answers {@code null}. */
    private static void assertNoConstructor(Class<?> clazz, String what) {
        try {
            clazz.getDeclaredConstructor();
            Assert.fail("precondition: " + what + " must have no no-argument constructor for the JDK either");
        } catch (NoSuchMethodException e) {
            // the answer of the JDK: there is none
        }
        Assert.assertNull(MemberCache.noArgConstructor(clazz), "the lookup must answer null for " + what);
    }

    /**
     * Defines a weak hidden class (JEP 371) from the class file of {@code template}, a
     * nested class of this test: a class of its own that reports the loader of this test
     * as its loader, but is kept alive by nothing but the references to it. It is
     * defined without {@code NESTMATE} from a class file without a static initializer,
     * which is what makes it weak: the VM may unload it as soon as nothing refers to it.
     */
    private static Class<?> defineWeakHiddenClass(Class<?> template) throws IllegalAccessException {
        String resource = template.getName().replace('.', '/') + ".class";
        byte[] bytes;
        try (InputStream in = template.getClassLoader().getResourceAsStream(resource)) {
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new AssertionError("the class file of " + template.getName(), e);
        }
        return MethodHandles.lookup().defineHiddenClass(bytes, true).lookupClass();
    }

    /** The counter of a racing root counts its values, and its list holds one item per value, each with its number. */
    private static void assertRacing(RacingStructure structure, int[] values) {
        Assert.assertEquals(structure.getCount(), values.length, "the counter field");
        Assert.assertEquals(structure.getItems().size(), values.length, "the number of the items read");
        for (int i = 0; i < values.length; i++) {
            Assert.assertEquals(structure.getItems().get(i).getX(), values[i], "the number field of item " + i);
        }
    }

    /**
     * What the tests of an instantiation that fails assert: the message of the
     * {@code FieldReadException} and the type of its cause are the same on every load.
     */
    private static void assertFailsLikeBefore(Class<?> rootClass, Class<?> nestedClass,
                                              Class<? extends Throwable> causeType) throws Exception {
        for (int load = 1; load <= FAILING_LOADS; load++) {
            FieldReadException failure = failureOf(record(42), rootClass.getDeclaredConstructor().newInstance());
            Assert.assertEquals(failure.getMessage(),
                    "Can not instantiate new instance of " + nestedClass.getName() + " class",
                    "load " + load + ": the message");
            Assert.assertEquals(failure.getCause().getClass(), causeType,
                    "load " + load + ": the cause type");
        }
    }

    /**
     * The cause is the exception a direct reflective lookup of the JDK throws for the
     * missing constructor: the same class and the same message, and thrown by the lookup
     * itself.
     */
    private static void assertReflectiveCause(Throwable failure, Class<?> nestedClass) {
        Assert.assertNotNull(failure.getCause(), "the failure must carry the lookup exception as its cause");
        Assert.assertEquals(failure.getCause().getClass(), NoSuchMethodException.class,
                "the cause must be the NoSuchMethodException of the lookup");
        Assert.assertEquals(failure.getCause().getMessage(), missingConstructorMessage(nestedClass),
                "the cause must have the message of the reflective lookup");
        assertThrownByTheLookup(failure.getCause());
    }

    /**
     * The exception was thrown by the lookup of the JDK itself: its stack trace runs
     * through {@code Class.getDeclaredConstructor}, the method that raises the
     * {@code NoSuchMethodException} for a missing constructor. An exception built by hand
     * with the message of the JDK has the class and the message of the real one, and so
     * does one object built once and handed out again: the stack trace tells the exception
     * of the lookup apart from the first, the identity from the second.
     */
    private static void assertThrownByTheLookup(Throwable exception) {
        boolean thrownByTheLookup = false;
        for (StackTraceElement frame : exception.getStackTrace()) {
            if (frame.getMethodName().equals("getDeclaredConstructor") && frame.getClassName().equals("java.lang.Class")) {
                thrownByTheLookup = true;
                break;
            }
        }
        Assert.assertTrue(thrownByTheLookup,
                "the exception must be the one the lookup of the JDK raised: its stack trace must run"
                        + " through Class.getDeclaredConstructor, was " + Arrays.toString(exception.getStackTrace()));
    }

    /** The message of the exception a direct lookup of the missing constructor throws in this JVM. */
    private static String missingConstructorMessage(Class<?> nestedClass) {
        try {
            nestedClass.getDeclaredConstructor();
        } catch (NoSuchMethodException e) {
            return e.getMessage();
        }
        throw new AssertionError("precondition: " + nestedClass.getName() + " must have no no-argument constructor");
    }

    /**
     * A lower bound on a counter of requests, never an exact number: a change that asks
     * the cache once more passes, and one that asks less than the bound — a site that
     * instantiates by itself — fails.
     */
    private static void assertAtLeast(long actual, long bound, String what) {
        if (actual < bound) {
            Assert.fail(what + ": at least " + bound + " asks expected, but the cache was asked " + actual + " times");
        }
    }

    private static void assertItems(ListRoot root, int[] values) {
        Assert.assertEquals(root.getCount(), values.length, "the counter field");
        Assert.assertEquals(root.getItems().size(), values.length, "the number of the items read");
        for (int i = 0; i < values.length; i++) {
            Item item = root.getItems().get(i);
            Assert.assertEquals(item.getX(), values[i], "the number field of item " + i);
            Assert.assertEquals(item.getPoint().getY(), 2 * values[i], "the number field of the point of item " + i);
        }
    }

    private static void assertSwitched(SwitchChild child, int selector, int own) {
        Assert.assertEquals(child.getSelector(), selector, "the field of the root, read before the switch");
        Assert.assertEquals(child.getOwn(), own, "the own field of the inheritor, read after the switch");
    }

    @SuppressWarnings("unchecked")
    private static <T> T load(byte[] data, T instance) throws FieldReadException {
        return (T) new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    /**
     * Loads {@code instance} from {@code data} and returns the
     * {@code FieldReadException} of the load; fails when the load succeeds or ends
     * with anything else.
     */
    private static FieldReadException failureOf(byte[] data, Object instance) {
        try {
            load(data, instance);
        } catch (FieldReadException e) {
            return e;
        }
        throw new AssertionError("the load must fail: " + instance.getClass().getName());
    }

    /**
     * Asks the switcher for the inheritor of {@code root} and returns the
     * {@code ResolveException} of the switch; fails when the inheritor is created
     * or anything else is thrown.
     */
    private static ResolveException switchFailureOf(NoConstructorSwitchRoot root) {
        try {
            new ClassSwitcherImpl<NoConstructorSwitchRoot, NoConstructorSwitchRoot>().switchClass(root, null);
        } catch (ResolveException e) {
            return e;
        }
        throw new AssertionError("the switch must fail: the inheritor has no no-argument constructor");
    }

    /**
     * The stream of a {@link ListRoot} with {@code values.length} items: the counter,
     * then per item its number and the number of its point.
     */
    private static byte[] listRoot(int[] values) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(values.length);
        for (int value : values) {
            out.writeInt(value);
            out.writeInt(2 * value);
        }
        return buf.toByteArray();
    }

    /** The stream of a class switch: the selector of the root, then the own field of the inheritor. */
    private static byte[] switchRecord(int selector, int own) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(selector);
        out.writeInt(own);
        return buf.toByteArray();
    }

    /** The stream of a root with one nested structure that declares one {@code int}: the number of that field. */
    private static byte[] record(int value) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        new DataOutputStream(buf).writeInt(value);
        return buf.toByteArray();
    }

    /**
     * The stream of a racing root: the counter, then one {@code int} per item of its
     * list.
     */
    private static byte[] racingRecord(int[] values) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(values.length);
        for (int value : values) {
            out.writeInt(value);
        }
        return buf.toByteArray();
    }

    /**
     * A root with a counter and a sized list of nested items. Its classes — and those of
     * {@link Item} and {@link Point} — belong to
     * {@link #testThousandNestedInstancesResolveTheConstructorOnce} alone.
     */
    public static class ListRoot {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<Item> items = new ArrayList<>();

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Item> getItems() {
            return items;
        }

        public void setItems(List<Item> items) {
            this.items = items;
        }
    }

    /** One item of the list: a number and a nested structure — two nested instances per item. */
    public static class Item {
        @FieldOrder(index = 1)
        private int x;
        @FieldOrder(index = 2)
        private Point point;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public Point getPoint() {
            return point;
        }

        public void setPoint(Point point) {
            this.point = point;
        }
    }

    public static class Point {
        @FieldOrder(index = 1)
        private int y;

        public int getY() {
            return y;
        }

        public void setY(int y) {
            this.y = y;
        }
    }

    /** The root of the switch test: read, then switched to {@link SwitchChild}. */
    public static class SwitchRoot implements HasSubclass<SwitchRoot> {
        @FieldOrder(index = 1)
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

    /** The inheritor of the switch test: the class a class switch instantiates. */
    public static class SwitchChild extends SwitchRoot {
        @FieldOrder(index = 2)
        private int own;

        public int getOwn() {
            return own;
        }

        public void setOwn(int own) {
            this.own = own;
        }
    }

    /**
     * A root whose nested structure has no no-argument constructor. Belongs to
     * {@link #testAClassWithoutANoArgConstructorFailsOnEveryLoad} alone, with
     * {@link NoConstructor}: that test counts the resolutions of the miss.
     */
    public static class NoConstructorRoot {
        @FieldOrder(index = 1)
        private NoConstructor nested;

        public NoConstructor getNested() {
            return nested;
        }

        public void setNested(NoConstructor nested) {
            this.nested = nested;
        }
    }

    /**
     * Declares one constructor, with an argument: there is no no-argument constructor.
     * Asked by {@link #testAClassWithoutANoArgConstructorFailsOnEveryLoad} alone — by
     * no direct call of the lookup —, so that the miss is cold when that test counts.
     */
    public static class NoConstructor {
        @FieldOrder(index = 1)
        private int value;

        public NoConstructor(int value) {
            this.value = value;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /**
     * The root of the switch test of the missing constructor: switched to
     * {@link NoConstructorChild}. The two belong to
     * {@link #testAClassSwitchToAnInheritorWithoutANoArgConstructorFailsOnEverySwitch}
     * alone: that test counts the resolutions of the miss of the inheritor.
     */
    public static class NoConstructorSwitchRoot implements HasSubclass<NoConstructorSwitchRoot> {
        @FieldOrder(index = 1)
        private int selector;

        public int getSelector() {
            return selector;
        }

        public void setSelector(int selector) {
            this.selector = selector;
        }

        @Override
        public Class<? extends NoConstructorSwitchRoot> getSubclass() {
            return NoConstructorChild.class;
        }

        @Override
        public Collection<Class<? extends NoConstructorSwitchRoot>> getSubclasses() {
            return List.of(NoConstructorChild.class);
        }
    }

    /**
     * The inheritor the switch of the missing-constructor test can not instantiate.
     * Asked by {@link #testAClassSwitchToAnInheritorWithoutANoArgConstructorFailsOnEverySwitch}
     * alone: its miss is resolved once, by that test, and by nothing before it.
     */
    public static class NoConstructorChild extends NoConstructorSwitchRoot {
        @FieldOrder(index = 2)
        private int own;

        public NoConstructorChild(int own) {
            this.own = own;
        }

        public int getOwn() {
            return own;
        }

        public void setOwn(int own) {
            this.own = own;
        }
    }

    /**
     * The root of the load-path test of the missing constructor: switched to
     * {@link NoConstructorLoadChild}. A structure of its own, the same as
     * {@link NoConstructorSwitchRoot} in every part but the name: the load of this root
     * must not warm the constructor of {@link NoConstructorChild}, whose resolutions
     * another test counts.
     */
    public static class NoConstructorLoadSwitchRoot implements HasSubclass<NoConstructorLoadSwitchRoot> {
        @FieldOrder(index = 1)
        private int selector;

        public int getSelector() {
            return selector;
        }

        public void setSelector(int selector) {
            this.selector = selector;
        }

        @Override
        public Class<? extends NoConstructorLoadSwitchRoot> getSubclass() {
            return NoConstructorLoadChild.class;
        }

        @Override
        public Collection<Class<? extends NoConstructorLoadSwitchRoot>> getSubclasses() {
            return List.of(NoConstructorLoadChild.class);
        }
    }

    /** The inheritor the load-path test of the missing constructor switches to and can not instantiate. */
    public static class NoConstructorLoadChild extends NoConstructorLoadSwitchRoot {
        @FieldOrder(index = 2)
        private int own;

        public NoConstructorLoadChild(int own) {
            this.own = own;
        }

        public int getOwn() {
            return own;
        }

        public void setOwn(int own) {
            this.own = own;
        }
    }

    /** A root whose nested structure is abstract. */
    public static class AbstractRoot {
        @FieldOrder(index = 1)
        private AbstractNested nested;

        public AbstractNested getNested() {
            return nested;
        }

        public void setNested(AbstractNested nested) {
            this.nested = nested;
        }
    }

    /** Abstract, with a public no-argument constructor: found by the lookup, not instantiable. */
    public static abstract class AbstractNested {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /** A root whose nested structure is a class that is not public. */
    public static class PkgPrivateRoot {
        @FieldOrder(index = 1)
        private PkgPrivateNested nested;

        public PkgPrivateNested getNested() {
            return nested;
        }

        public void setNested(PkgPrivateNested nested) {
            this.nested = nested;
        }
    }

    /** Not public: the loader, of another package, can not instantiate it. */
    static class PkgPrivateNested {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /** A root whose nested structure has a constructor that is not public. */
    public static class PrivateConstructorRoot {
        @FieldOrder(index = 1)
        private PrivateConstructorNested nested;

        public PrivateConstructorNested getNested() {
            return nested;
        }

        public void setNested(PrivateConstructorNested nested) {
            this.nested = nested;
        }
    }

    /** Public, with a private no-argument constructor: found by the lookup, not invocable by the loader. */
    public static class PrivateConstructorNested {
        @FieldOrder(index = 1)
        private int value;

        private PrivateConstructorNested() {
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /** A root whose nested structure has a constructor that throws. */
    public static class ThrowingRoot {
        @FieldOrder(index = 1)
        private ThrowingNested nested;

        public ThrowingNested getNested() {
            return nested;
        }

        public void setNested(ThrowingNested nested) {
            this.nested = nested;
        }
    }

    public static class ThrowingNested {
        @FieldOrder(index = 1)
        private int value;

        public ThrowingNested() {
            throw new IllegalStateException("constructor failure");
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /**
     * A class of its own for the direct calls of the lookup: no load instantiates it, so
     * its constructor is resolved by the test that asks for it and by nothing else.
     */
    public static class Direct {
    }

    /**
     * A class of its own for the direct calls of the lookup, like {@link Direct}: it
     * declares one constructor, with an argument, so there is no no-argument constructor.
     * Asked for here and in no test that counts; {@link NoConstructor} stays cold for
     * the test that counts the resolutions of its miss on the load path.
     */
    public static class DirectWithArgument {
        public DirectWithArgument(int value) {
        }
    }

    /**
     * The template of the hidden class of the hidden-class test: the hidden class is
     * defined from its class file. Asked for by that test alone.
     */
    public static class HiddenTemplate {
    }

    /** What the roots of the concurrent test have in common: a counter and its sized list of nested items. */
    public interface RacingStructure {
        int getCount();

        List<? extends RacingItem> getItems();
    }

    /** The base class of the nested structures of the concurrent test. */
    public static class RacingItem {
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
     * The first root of the concurrent test, as classes of its own: its race needs a
     * cold cache for the constructor of {@link RacingItem1}, which the loads of the
     * other tests would have warmed. The list is pre-initialized, so the root needs
     * no setter for it.
     */
    public static class RacingRoot1 implements RacingStructure {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<RacingItem1> items = new ArrayList<>();

        @Override
        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        @Override
        public List<RacingItem1> getItems() {
            return items;
        }
    }

    /** The nested structure of the first root: the class whose constructor the threads meet on. */
    public static class RacingItem1 extends RacingItem {
    }

    /** The second root of the concurrent test, like {@link RacingRoot1}. */
    public static class RacingRoot2 implements RacingStructure {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<RacingItem2> items = new ArrayList<>();

        @Override
        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        @Override
        public List<RacingItem2> getItems() {
            return items;
        }
    }

    /** The nested structure of the second root, like {@link RacingItem1}. */
    public static class RacingItem2 extends RacingItem {
    }

    /** The third root of the concurrent test, like {@link RacingRoot1}. */
    public static class RacingRoot3 implements RacingStructure {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<RacingItem3> items = new ArrayList<>();

        @Override
        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        @Override
        public List<RacingItem3> getItems() {
            return items;
        }
    }

    /** The nested structure of the third root, like {@link RacingItem1}. */
    public static class RacingItem3 extends RacingItem {
    }

    /** The fourth root of the concurrent test, like {@link RacingRoot1}. */
    public static class RacingRoot4 implements RacingStructure {
        @FieldOrder(index = 1)
        private int count;
        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "count")
        private List<RacingItem4> items = new ArrayList<>();

        @Override
        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        @Override
        public List<RacingItem4> getItems() {
            return items;
        }
    }

    /** The nested structure of the fourth root, like {@link RacingItem1}. */
    public static class RacingItem4 extends RacingItem {
    }
}
