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
import java.io.InputStream;
import java.io.Serializable;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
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
 * <p>{@link MemberCache#injectionSetter} is also called directly, for what the loader of a
 * format meets rarely: a value class that may outlive the receiver — a class of a class
 * loader of its own against a JDK receiver, or a weak hidden class (JEP 371) of the very
 * loader of the receiver — and {@code null} arguments. A hidden value class is checked by
 * its counter, never by garbage collection: a test of this suite can not rely on a
 * collection happening at a certain moment.
 *
 * <p>{@link MemberCache#injectionSetterRequests} counts the asks, and what the counter of
 * the resolutions can not show rests on it: that an injection asks the cache at all. A
 * key is resolved once, by whoever asks for it first, so {@code injectionSettersComputed}
 * looks the same whether every injection asks the cache or resolves the setter by itself
 * and never asks. The one site that injects, {@code InputStreamLoader.injectVariable}, is
 * therefore pinned to ask the cache for every key of every instance — by a lower bound,
 * in every mode of the cache: a change that asks the cache once more passes, an
 * injection that bypasses the cache fails. Each test states its bound.
 *
 * <p>A concurrent test loads structures with an injected value from several threads at
 * once — into a class that accepts it, a class without a setter and an ambiguous one.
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
    /**
     * The loads of {@link #testAHiddenValueClassIsResolvedOnEveryLoad}: each one resolves
     * the two keys of its tree, the instance that accepts the value and the one without
     * the setter.
     */
    private static final int HIDDEN_LOADS = 3;
    /**
     * The rounds of the concurrent test and their value classes: every round injects an
     * instance of another class, so every round meets two cold keys of its own —
     * (RacingNode, "handler", value class) and (RacingPlain, "handler", value class).
     */
    private static final List<Class<? extends Serializable>> RACING_VALUES = List.of(
            Value1.class, Value2.class, Value3.class, Value4.class,
            Value5.class, Value6.class, Value7.class, Value8.class);
    /** The keys one round of the concurrent test resolves. */
    private static final long RACING_KEYS_PER_ROUND = 2L;
    /**
     * The threads of the concurrent test. They spin until their round is released, so
     * only as many of them start together as the machine has cores for: four is what
     * the machine of the suite has, and two threads are enough to meet on a cold key.
     */
    private static final int RACING_THREADS = 4;
    /**
     * The instances of the request tests: every one is injected with every key — a
     * thousand, so that an ask which is missing from every injection is plainly missing
     * from the counter of the requests.
     */
    private static final int INJECTED_INSTANCES = 1000;
    /** The keys of the request tests that {@link Receiver} accepts: one for each of its setters. */
    private static final int ACCEPTED_KEYS = 3;
    /** The keys of the request tests that {@link Plain} has no setter for. */
    private static final int MISSING_KEYS = 2;
    /** The keys of the request tests whose value class is hidden, and is therefore never stored. */
    private static final int HIDDEN_KEYS = 2;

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
        ResolveException previous = null;
        for (int call = 1; call <= 3; call++) {
            AmbiguousTarget target = new AmbiguousTarget();
            try {
                InputStreamLoader.injectVariable(target, injectedVariable);
                Assert.fail("call " + call + " must fail: the injection is ambiguous (issue 27)");
            } catch (ResolveException e) {
                Assert.assertTrue(e.getMessage().startsWith("Ambiguous injection of field 'value' into class "),
                        "the message must name the injected field, got: " + e.getMessage());
                if (previous != null) {
                    Assert.assertEquals(e.getMessage(), previousMessage,
                            "call " + call + " must throw the identical message");
                    // by identity, not by message only: an exception object stored by a
                    // mutant and rethrown would carry the same message
                    Assert.assertNotSame(previous, e, "call " + call + " must throw a newly built exception, "
                            + "not the exception object of an earlier call");
                }
                previous = e;
                previousMessage = e.getMessage();
            }
            Assert.assertNull(target.getChosen(), "call " + call + ": no setter may be invoked");
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L,
                "a lookup that throws is not counted");
    }

    /**
     * The message of an ambiguity lists the candidate signatures sorted, so that the
     * message is the same whatever order {@code Class.getMethods()} reports the
     * candidates in. The other ambiguity tests assert that the message mentions each
     * candidate, and their fixtures declare the overloads in the sorted order already, so
     * a message that listed the candidates in the order of the lookup passed them. Here
     * the whole message is asserted, for three fixtures: one that declares its two
     * overloads in the reverse of the sorted order, and two that declare three overloads
     * in an order that is neither the sorted one nor its reverse.
     *
     * <p>Whether a fixture can tell the sort from the order of the lookup is up to the
     * JVM: it does so only when {@code Class.getMethods()} reports its candidates
     * unsorted, and that order is no contract. Measured on JDK 21 and 25: in the suite —
     * with the coverage agent — the JVM reports the candidates of the two-overload fixture
     * in the sorted order, so that fixture alone can not tell them apart there, while it
     * reports each three-overload fixture unsorted; without the agent the two-overload
     * fixture comes out unsorted. For other classes the order was neither that of the
     * class file nor its reverse. A lookup that lists the candidates unsorted therefore
     * fails here in the suite, on the three-overload fixtures, and outside the suite on
     * the two-overload one.
     */
    @Test
    public void testAnAmbiguityListsItsCandidatesSorted() throws Exception {
        Map<String, Object> injectedVariable = new HashMap<>();
        injectedVariable.put("value", "a String is both Serializable and Comparable");

        for (Class<?> target : List.of(ReverseAmbiguousTarget.class,
                RoundaboutAmbiguousTarget.class, RoundaboutAmbiguousTargetToo.class)) {
            // the candidates as the JDK prints them, in the sorted order
            List<String> sorted = new ArrayList<>();
            for (Method candidate : target.getMethods()) {
                if (candidate.getName().equals("setValue") && candidate.getParameterCount() == 1) {
                    sorted.add(candidate.toString());
                }
            }
            Assert.assertTrue(sorted.size() >= 2, "precondition: " + target.getName() + " has incomparable overloads");
            Collections.sort(sorted);

            try {
                InputStreamLoader.injectVariable(target.getDeclaredConstructor().newInstance(), injectedVariable);
                Assert.fail("the injection into " + target.getName() + " must fail: the value is assignable to"
                        + " incomparable setters (issue 27)");
            } catch (ResolveException e) {
                Assert.assertEquals(e.getMessage(),
                        "Ambiguous injection of field 'value' into class " + target.getName()
                                + ": value of type java.lang.String is assignable to several setters and none of"
                                + " them is the most specific: " + sorted,
                        "the whole message of the ambiguity of " + target.getName()
                                + ", with the candidate signatures in sorted order");
            }
        }
    }

    /**
     * The entry of a key lives in the map of the receiver class and refers to the class of
     * the value, so it is stored only when the value class can never die before the
     * receiver. A class of a class loader of its own as the value class and a JDK class as
     * the receiver — the receiver outlives the value class — is therefore answered
     * without an entry, by a lookup on every call; the reverse, a receiver of that loader
     * and a JDK value class, is cached; and so is a value class of the same loader or of an
     * ancestor loader of the receiver's, while a value class of a descendant loader is not.
     * The answer is the same in every case — the rule is one of lifetime, not an error.
     * The classes are defined from the class files of two nested classes of this test, by
     * small loaders of their own.
     */
    @Test
    public void testAValueClassThatMayOutliveTheReceiverIsAnsweredWithoutAnEntry() throws Exception {
        OwnLoader loader = new OwnLoader(getClass().getClassLoader());
        Class<?> handler = loader.define(ExceptionHandler.class);
        Class<?> receiver = loader.define(Receiver.class);
        Assert.assertNotSame(handler, ExceptionHandler.class, "the handler must be a class of its own loader");
        Assert.assertSame(handler.getClassLoader(), loader, "the handler must be a class of its own loader");
        Assert.assertSame(receiver.getClassLoader(), loader, "the receiver must be a class of its own loader");

        // a JDK class as the receiver and a class of the loader as the value class
        long before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            assertSetter(MemberCache.injectionSetter(Thread.class, "uncaughtExceptionHandler", handler),
                    "setUncaughtExceptionHandler", Thread.class);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 3L,
                "a JDK receiver outlives the value class: every call is answered by a lookup, nothing is stored");

        // the reverse: a class of the loader as the receiver and a JDK class as the value class
        before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            assertSetter(MemberCache.injectionSetter(receiver, "value", String.class), "setValue", receiver);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 1L,
                "the JDK value class never dies before the receiver: one lookup in total");

        // both of the same loader
        before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            assertSetter(MemberCache.injectionSetter(receiver, "handler", handler), "setHandler", receiver);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 1L,
                "a value class of the loader of the receiver dies with it: one lookup in total");

        // a value class of a descendant loader of the loader of the receiver
        OwnLoader parentLoader = new OwnLoader(getClass().getClassLoader());
        OwnLoader childLoader = new OwnLoader(parentLoader);
        Class<?> receiverOfTheParent = parentLoader.define(Receiver.class);
        Class<?> handlerOfTheChild = childLoader.define(ExceptionHandler.class);
        before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            assertSetter(MemberCache.injectionSetter(receiverOfTheParent, "handler", handlerOfTheChild),
                    "setHandler", receiverOfTheParent);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 3L,
                "a value class of a descendant loader may die before the receiver: answered by a lookup on every call");

        // a value class of an ancestor loader of the loader of the receiver
        Class<?> receiverOfTheChild = childLoader.define(Receiver.class);
        Class<?> handlerOfTheParent = parentLoader.define(ExceptionHandler.class);
        before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            assertSetter(MemberCache.injectionSetter(receiverOfTheChild, "handler", handlerOfTheParent),
                    "setHandler", receiverOfTheChild);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 1L,
                "a value class of an ancestor loader never dies before the receiver: one lookup in total");
    }

    /**
     * A weak hidden class (JEP 371) reports the loader of the class that defined it, but
     * that loader does not keep it alive: it is collected as soon as nothing else refers
     * to it. The rule of the loader test above would store an entry for it — the receiver
     * is of the same loader — and the entry in the map of the receiver class would keep
     * the hidden class alive for as long as the receiver class lives. So a hidden class
     * as the value class is never stored: every call resolves it and gets the same
     * answer. The hidden class is defined from the class file of a nested class of this
     * test, weak, by {@code MethodHandles.lookup().defineHiddenClass}; the test pins
     * the counter, not the collection of the class.
     */
    @Test
    public void testAHiddenValueClassIsAnsweredWithoutAnEntry() throws Exception {
        Class<?> hidden = defineWeakHiddenClass(ExceptionHandler.class);
        Assert.assertTrue(hidden.isHidden(), "precondition: the class must be hidden");
        Assert.assertSame(hidden.getClassLoader(), getClass().getClassLoader(),
                "precondition: a hidden class reports the loader of the class that defines it,"
                        + " so the rule of the loader alone would store an entry for it");

        long before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            assertSetter(MemberCache.injectionSetter(Receiver.class, "handler", hidden),
                    "setHandler", Receiver.class);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 3L,
                "a hidden value class dies before the receiver: every call is answered by a lookup,"
                        + " nothing is stored");
    }

    /**
     * An array of a hidden class as the value class. The array class is not hidden
     * itself and reports the loader of its element class, so a check for a hidden value
     * class alone would store it — and keep the element class alive with it.
     */
    @Test
    public void testAnArrayOfAHiddenClassIsAnsweredWithoutAnEntry() throws Exception {
        Class<?> hiddenArray = defineWeakHiddenClass(ExceptionHandler.class).arrayType();
        Assert.assertFalse(hiddenArray.isHidden(),
                "precondition: an array of a hidden class is not hidden itself");
        Assert.assertSame(hiddenArray.getClassLoader(), getClass().getClassLoader(),
                "precondition: an array of a hidden class reports the loader of its element class");

        long before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            assertSetter(MemberCache.injectionSetter(Receiver.class, "handlers", hiddenArray),
                    "setHandlers", Receiver.class);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 3L,
                "an array of a hidden class keeps the hidden class alive: answered by a lookup on"
                        + " every call, nothing is stored");
    }

    /**
     * The same through the public {@code injectVariable}, with both answers a receiver
     * can give: a target that accepts the value invokes its setter on every call, a
     * target without a suitable setter logs the WARNING on every call — and neither
     * stores anything for the hidden value class.
     */
    @Test
    public void testAHiddenValueClassIsResolvedOnEveryInjection() throws Exception {
        Class<?> hidden = defineWeakHiddenClass(ExceptionHandler.class);
        Object instance = hidden.getDeclaredConstructor().newInstance();
        Map<String, Object> injectedVariable = new HashMap<>();
        injectedVariable.put("handler", instance);

        long before = MemberCache.injectionSettersComputed.sum();
        for (int call = 1; call <= 3; call++) {
            Receiver accepting = new Receiver();
            InputStreamLoader.injectVariable(accepting, injectedVariable);
            Assert.assertSame(accepting.getAccepted(), instance,
                    "call " + call + ": the target that accepts the value must receive it");
            InputStreamLoader.injectVariable(new Plain(), injectedVariable);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 2L * 3,
                "every injection of a hidden value class must resolve its key, with a setter or"
                        + " without one: nothing is stored");
    }

    /**
     * The same on the load path: the {@code @Inject} getter of the root hands out an
     * instance of a hidden class — a class a format generates per operation — and every
     * load injects it into two nested instances, one that accepts it and one that has no
     * setter for it. Both keys are resolved by every load: nothing is stored.
     */
    @Test
    public void testAHiddenValueClassIsResolvedOnEveryLoad() throws Exception {
        Class<?> hidden = defineWeakHiddenClass(ExceptionHandler.class);
        Object instance = hidden.getDeclaredConstructor().newInstance();

        long before = MemberCache.injectionSettersComputed.sum();
        for (int load = 1; load <= HIDDEN_LOADS; load++) {
            HiddenSource source = new HiddenSource();
            source.setHandler(instance);
            HiddenSource loaded = load(hiddenSource(load), source);
            Assert.assertEquals(loaded.getNumber(), load,
                    "load " + load + ": the field of the root must be read");
            Assert.assertSame(loaded.getTarget().getAccepted(), instance,
                    "load " + load + ": the nested instance that accepts the value must receive it");
            Assert.assertNotNull(loaded.getPlain(),
                    "load " + load + ": the nested instance without the setter must be read");
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum() - before, 2L * HIDDEN_LOADS,
                "every load must resolve the key of the instance that accepts the hidden value"
                        + " class and the key of the instance without the setter: nothing is stored");
    }

    /**
     * Several threads load the same injected structures at the same time, each value
     * class in a round of its own, on a cold cache. One structure injects its value
     * into a nested instance that accepts it and into one that has no setter for it,
     * the other into an ambiguous one. Nothing fails but the ambiguous structure: its
     * load ends on every thread with the {@code ResolveException} of the ambiguity
     * (issue 27), with the identical message and a distinct exception object per load.
     * Every key is resolved once, however many threads ask for it at once, and the
     * ambiguous key is resolved by every load without ever being counted or stored.
     *
     * <p>Three things make the race wide, as in the concurrent test of the field setter
     * cache ({@code MemberCacheSetterCacheTest}). Every round begins with all threads
     * running — {@link RacingRounds} releases a round only when every thread has
     * arrived and is spinning —, and there are eight rounds. Every round injects an
     * instance of another value class, so the threads meet on sixteen cold keys. And
     * one sequential load of each structure, and the sources and the values of the
     * rounds, are made before the race: of the library's work nothing but the two keys
     * of a round are cold when the threads meet. The race stays probabilistic all the
     * same — whether two threads really meet inside the computation of a key is up to
     * the scheduler of the machine. SpotBugs ({@code AT_SEQUENCE_OF_CALLS}) rejects one
     * shape of a "read — compute — put" sequence for certain — a {@code get} or a
     * {@code containsKey} of the map followed by a {@code put} —, but not every shape:
     * a {@code get} followed by {@code putIfAbsent} passes it, and that one only this
     * race can catch, probabilistically; the counter of the requests does not help
     * there either. The exact numbers hold in every case for the cache as it is.
     */
    @Test
    public void testConcurrentInjectionsResolveEachKeyOnce() throws Exception {
        final int threadCount = RACING_THREADS;
        final int rounds = RACING_VALUES.size();
        final byte[] root = racingRoot(7);
        final byte[] ambiguousRoot = ambiguousRoot("injected", 7);

        // one sequential load of each structure, with a value class of its own
        RacingRoot warmUp = new RacingRoot();
        warmUp.setHandler("warm-up");
        Assert.assertEquals(load(root, warmUp).getNumber(), 7, "precondition: the structure loads");
        final String ambiguousMessage = ambiguousFailureOf(ambiguousRoot, new AmbiguousRoot()).getMessage();
        Assert.assertTrue(ambiguousMessage.startsWith("Ambiguous injection of field 'value' into class "),
                "precondition: the ambiguous structure fails on every load, got: " + ambiguousMessage);
        // the sources of the race — and its values — made here and not in the race
        final RacingRoot[][] sources = new RacingRoot[threadCount][rounds];
        final AmbiguousRoot[][] ambiguousSources = new AmbiguousRoot[threadCount][rounds];
        for (int threadIndex = 0; threadIndex < threadCount; threadIndex++) {
            for (int round = 0; round < rounds; round++) {
                sources[threadIndex][round] = new RacingRoot();
                sources[threadIndex][round].setHandler(
                        RACING_VALUES.get(round).getDeclaredConstructor().newInstance());
                ambiguousSources[threadIndex][round] = new AmbiguousRoot();
            }
        }
        // the race counts the keys of its rounds alone
        MemberCache.resetCounters();

        // the WARNING for the class without the setter is logged once per load tree —
        // once per load of every thread here. Other tests pin it; it is switched off
        // for the race, which would print it threadCount × rounds times.
        Logger logger = Logger.getLogger(InputStreamLoader.class.getName());
        Level previousLevel = logger.getLevel();
        final Queue<ResolveException> ambiguities = new ConcurrentLinkedQueue<>();
        logger.setLevel(Level.OFF);
        try {
            RacingRounds.race(threadCount, rounds, "injection-cache-", (threadIndex, round) -> {
                load(root, sources[threadIndex][round]);
                // the ambiguous structure fails on every load, on every thread
                ambiguities.add(ambiguousFailureOf(ambiguousRoot, ambiguousSources[threadIndex][round]));
            });
        } finally {
            logger.setLevel(previousLevel);
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), RACING_KEYS_PER_ROUND * rounds,
                "the setter of a key must be resolved once, however many threads ask for a key at once");

        // every load of a round injected its value into the instance that accepts it
        for (int round = 0; round < rounds; round++) {
            Class<?> valueClass = RACING_VALUES.get(round);
            for (RacingRoot[] loadedByOneThread : sources) {
                RacingRoot racingRoot = loadedByOneThread[round];
                Assert.assertEquals(racingRoot.getNumber(), 7,
                        "round " + round + ": the field of the root must be read by every thread");
                Assert.assertNotNull(racingRoot.getPlain(),
                        "round " + round + ": the nested instance without the setter must be read");
                Object accepted = racingRoot.getNode().getAccepted();
                Assert.assertNotNull(accepted,
                        "round " + round + ": the nested instance that accepts the value must receive it");
                Assert.assertEquals(accepted.getClass(), valueClass,
                        "round " + round + ": the value the getter of the root handed out");
            }
        }

        // the ambiguous key fails on every load with the same message and its own exception object
        Assert.assertEquals(ambiguities.size(), threadCount * rounds,
                "every load of every thread must end with the ResolveException of the ambiguity");
        Set<ResolveException> distinct = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ResolveException ambiguity : ambiguities) {
            Assert.assertEquals(ambiguity.getMessage(), ambiguousMessage,
                    "the ambiguity must throw the identical message on every load");
            distinct.add(ambiguity);
        }
        Assert.assertEquals(distinct.size(), ambiguities.size(),
                "every load must throw its own exception object: an ambiguity is never stored, nothing is rethrown");
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), RACING_KEYS_PER_ROUND * rounds,
                "the ambiguous key is never counted: a resolution that throws is no completed resolution");
    }

    /**
     * Both {@code null} arguments are rejected before anything is touched, by a check
     * of the lookup itself: the exact message pins that it is this check that throws
     * and not an accidental null pointer further down.
     */
    @Test
    public void testNullArgumentsAreRejected() throws Exception {
        try {
            MemberCache.injectionSetter(null, "value", String.class);
            Assert.fail("a null receiver must be rejected");
        } catch (NullPointerException e) {
            Assert.assertEquals(e.getMessage(), "receiver must not be null",
                    "the message must be the one of the check of the lookup");
        }
        try {
            MemberCache.injectionSetter(Plain.class, "value", null);
            Assert.fail("a null value class must be rejected");
        } catch (NullPointerException e) {
            Assert.assertEquals(e.getMessage(), "valueClass must not be null",
                    "the message must be the one of the check of the lookup");
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L, "no key may be resolved");
    }

    /**
     * Every injection asks the cache for the setter, and a warm injection resolves
     * nothing. The counter of the resolutions can not tell an injection that resolves a
     * setter by itself and never asks the cache from one that asks: a key is resolved
     * once, by whoever asks for it first, and then never again —
     * {@code injectionSettersComputed} is the same in both cases.
     * {@link MemberCache#injectionSetterRequests} counts the asks and tells them apart:
     * an injection that asks for every key makes it grow with every instance.
     *
     * <p>A class that accepts the value. One site injects,
     * {@code InputStreamLoader.injectVariable}, and it asks the cache once per key.
     * The bound: one ask per key per instance — a thousand instances of
     * {@link Receiver}, each injected with its three keys, ask at least three thousand
     * times — and not one resolution.
     */
    @Test
    public void testEveryInjectionIntoAClassThatAcceptsTheValueAsksTheCache() throws Exception {
        Map<String, Object> injected = acceptedValues();
        Assert.assertEquals(injected.size(), ACCEPTED_KEYS, "precondition: one value per key of the bound");
        // the warm-up injection brings the three keys into the cache
        InputStreamLoader.injectVariable(new Receiver(), injected);
        // the counted injections count for themselves
        MemberCache.resetCounters();

        for (int i = 0; i < INJECTED_INSTANCES; i++) {
            Receiver target = new Receiver();
            InputStreamLoader.injectVariable(target, injected);
            Assert.assertNotNull(target.getAccepted(), "instance " + i + ": a setter of the target must be invoked");
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L,
                "a warm injection must resolve nothing: the entries of the keys are reused");
        assertAtLeast(MemberCache.injectionSetterRequests.sum(), (long) INJECTED_INSTANCES * ACCEPTED_KEYS,
                "every injection must ask the cache for the setter of every key the target accepts");
    }

    /**
     * The same for a class that has no setter for the injected keys: "no suitable
     * setter" is a cached answer, so the resolutions stop after the warm-up injection
     * while every injection still asks. The bound: one ask per key per instance — a
     * thousand instances of {@link Plain}, each injected with two keys it has no setter
     * for, ask at least two thousand times — and not one resolution. That every
     * instance really got both keys is what the WARNINGs say: one per key per instance,
     * logged by the public two-argument {@code injectVariable}, which has no load tree
     * to share the warn-once set with.
     */
    @Test
    public void testEveryInjectionIntoAClassWithoutASetterAsksTheCache() throws Exception {
        Map<String, Object> injected = missingValues();
        Assert.assertEquals(injected.size(), MISSING_KEYS, "precondition: one value per key of the bound");
        // the warm-up injection brings the two "no suitable setter" answers into the cache
        injectIntoPlainInstances(injected, 1);
        MemberCache.resetCounters();

        List<LogRecord> warnings = injectIntoPlainInstances(injected, INJECTED_INSTANCES);
        for (String key : injected.keySet()) {
            Assert.assertEquals(missingSetterWarningsOf(warnings, key), INJECTED_INSTANCES,
                    "every instance must be asked for the key '" + key + "': once per injection");
        }
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L,
                "a warm injection must resolve nothing: 'no suitable setter' is a cached answer");
        assertAtLeast(MemberCache.injectionSetterRequests.sum(), (long) INJECTED_INSTANCES * MISSING_KEYS,
                "every injection must ask the cache for the setter of every key the target has no setter for");
    }

    /**
     * The same for a value class the cache never keeps: a weak hidden class (JEP 371)
     * and an array of one are answered without an entry, by a lookup on every call —
     * the rule of lifetime of the cache — but that lookup runs inside the cache, and
     * the injection still asks for it. The bound: one ask per key per instance — a
     * thousand instances of {@link Receiver}, each injected with a hidden value and an
     * array of one, ask at least two thousand times; and since nothing is stored, every
     * ask is answered by a resolution: at least two thousand of them as well.
     */
    @Test
    public void testEveryInjectionOfAHiddenValueClassAsksTheCache() throws Exception {
        Class<?> hidden = defineWeakHiddenClass(ExceptionHandler.class);
        Object instance = hidden.getDeclaredConstructor().newInstance();
        Object array = Array.newInstance(hidden, 1);
        Map<String, Object> injected = new HashMap<>();
        injected.put("handler", instance);
        injected.put("handlers", array);
        Assert.assertEquals(injected.size(), HIDDEN_KEYS, "precondition: one value per key of the bound");
        Receiver warmUp = new Receiver();
        InputStreamLoader.injectVariable(warmUp, injected);
        Assert.assertNotNull(warmUp.getAccepted(), "precondition: the target accepts a value of the hidden class");
        MemberCache.resetCounters();

        for (int i = 0; i < INJECTED_INSTANCES; i++) {
            Receiver target = new Receiver();
            InputStreamLoader.injectVariable(target, injected);
            Assert.assertNotNull(target.getAccepted(), "instance " + i + ": a setter of the target must be invoked");
        }
        assertAtLeast(MemberCache.injectionSetterRequests.sum(), (long) INJECTED_INSTANCES * HIDDEN_KEYS,
                "every injection of a hidden value class must ask the cache for the setter of every key");
        assertAtLeast(MemberCache.injectionSettersComputed.sum(), (long) INJECTED_INSTANCES * HIDDEN_KEYS,
                "a hidden value class is resolved on every injection, since nothing is stored");
    }

    /**
     * A call that is rejected before the cache is no request: a {@code null} receiver,
     * a {@code null} value class. Neither the resolutions nor the requests move for it
     * — the counter of the requests counts the calls that reach the cache, whatever
     * answer they get.
     */
    @Test
    public void testARejectedLookupIsNotARequest() throws Exception {
        try {
            MemberCache.injectionSetter(null, "value", String.class);
            Assert.fail("a null receiver must be rejected");
        } catch (NullPointerException e) {
            // the rejection this test is about
        }
        try {
            MemberCache.injectionSetter(Plain.class, "value", null);
            Assert.fail("a null value class must be rejected");
        } catch (NullPointerException e) {
            // the rejection this test is about
        }
        Assert.assertEquals(MemberCache.injectionSetterRequests.sum(), 0L,
                "a call rejected before the cache must not be counted as a request");
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L, "no key may be resolved");
    }

    /**
     * An ambiguous injection is a request too: the call reaches the cache, and the cache
     * answers it with the {@link ResolveException} of the ambiguity (issue 27). Nothing is
     * resolved — a resolution that throws is no completed resolution — and nothing is
     * stored, but every call asks: three calls, three requests.
     */
    @Test
    public void testAnAmbiguousInjectionIsARequest() {
        Map<String, Object> injectedVariable = new HashMap<>();
        injectedVariable.put("value", "a String is both Serializable and Comparable");

        for (int call = 1; call <= 3; call++) {
            try {
                InputStreamLoader.injectVariable(new AmbiguousTarget(), injectedVariable);
                Assert.fail("call " + call + " must fail: the injection is ambiguous (issue 27)");
            } catch (ResolveException e) {
                // the answer this test is about
            }
        }
        Assert.assertEquals(MemberCache.injectionSetterRequests.sum(), 3L,
                "every call that reaches the cache is a request, one that ends in the ambiguity included");
        Assert.assertEquals(MemberCache.injectionSettersComputed.sum(), 0L,
                "a resolution that throws is no completed resolution: it is not counted");
    }

    /**
     * A lower bound on a counter of requests, never an exact number: a change that asks
     * the cache once more passes, and one that asks less than the bound — an injection
     * that resolves the setter by itself — fails.
     */
    private static void assertAtLeast(long actual, long bound, String what) {
        if (actual < bound) {
            Assert.fail(what + ": at least " + bound + " asks expected, but the cache was asked " + actual + " times");
        }
    }

    /** The values {@link Receiver} accepts: one for each of its three setters, under the key that names it. */
    private static Map<String, Object> acceptedValues() {
        Map<String, Object> injected = new HashMap<>();
        injected.put("value", "a String");
        injected.put("handler", new ExceptionHandler());
        injected.put("handlers", new ExceptionHandler[]{new ExceptionHandler()});
        return injected;
    }

    /** Two values {@link Plain} has no setter for: a handler where it only has {@code setValue(int)}, and a {@code String}. */
    private static Map<String, Object> missingValues() {
        Map<String, Object> injected = new HashMap<>();
        injected.put("handler", new ExceptionHandler());
        injected.put("tag", "a String");
        return injected;
    }

    /**
     * Injects {@code injected} into {@code instances} instances of {@link Plain}, one
     * after the other through the public two-argument {@code injectVariable}, and
     * returns the records the logger of the loader wrote meanwhile. While the loop runs
     * the logger writes to the collecting handler alone: the missing-setter WARNING
     * comes once per key per instance there, and the output of the suite does not need
     * two thousand of them.
     */
    private static List<LogRecord> injectIntoPlainInstances(Map<String, Object> injected, int instances)
            throws ResolveException {
        Logger logger = Logger.getLogger(InputStreamLoader.class.getName());
        Level previousLevel = logger.getLevel();
        boolean previousParentHandlers = logger.getUseParentHandlers();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = warningCollectingHandler(records);
        logger.addHandler(handler);
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.WARNING);
        try {
            for (int i = 0; i < instances; i++) {
                InputStreamLoader.injectVariable(new Plain(), injected);
            }
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
            logger.setUseParentHandlers(previousParentHandlers);
        }
        return records;
    }

    /**
     * The WARNINGs of {@code records} that report {@code key} as a variable
     * {@link Plain} has no suitable setter for.
     */
    private static int missingSetterWarningsOf(List<LogRecord> records, String key) {
        String message = "Can not inject variable '" + key + "' into "
                + Plain.class.getName() + ": no suitable setter found";
        int warnings = 0;
        for (LogRecord record : records) {
            if (record.getLevel().intValue() == Level.WARNING.intValue() && message.equals(record.getMessage())) {
                warnings++;
            }
        }
        return warnings;
    }

    private static void assertSetter(Method setter, String name, Class<?> declaringClass) {
        Assert.assertNotNull(setter, "the setter must be found");
        Assert.assertEquals(setter.getName(), name, "the name of the setter");
        Assert.assertEquals(setter.getDeclaringClass(), declaringClass, "the class that declares the setter");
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

    /**
     * Loads {@code source}, an {@link AmbiguousRoot}, from {@code data} and returns the
     * {@code ResolveException} the load fails with; fails when the load succeeds or
     * ends with anything but the {@code FieldReadException} of the injection.
     */
    private static ResolveException ambiguousFailureOf(byte[] data, AmbiguousRoot source) {
        try {
            load(data, source);
        } catch (FieldReadException e) {
            Assert.assertEquals(e.getMessage(),
                    "Can not inject variables into " + RacingAmbiguous.class.getName(),
                    "the load must fail at the injection into the ambiguous class");
            Assert.assertTrue(e.getCause() instanceof ResolveException,
                    "the cause of the failure must be the ResolveException of the ambiguity, was: " + e.getCause());
            return (ResolveException) e.getCause();
        }
        throw new AssertionError("the load must fail: the nested instance can not accept the injected value");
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

    /** The stream of a {@link RacingRoot}: the number of the root, then the field of each nested instance. */
    private static byte[] racingRoot(int number) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(number);
        out.writeInt(5);
        out.writeInt(9);
        return buf.toByteArray();
    }

    /** The stream of an {@link AmbiguousRoot}: the number, the value to inject, then the field of the nested instance. */
    private static byte[] ambiguousRoot(String value, int x) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(3);
        out.write(value.getBytes(StandardCharsets.ISO_8859_1));
        out.writeByte(0);
        out.writeInt(x);
        return buf.toByteArray();
    }

    /**
     * The stream of a {@link HiddenSource}: the number of the root, then the field of
     * the nested instance that accepts the value and the field of the one without the
     * setter.
     */
    private static byte[] hiddenSource(int number) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeInt(number);
        out.writeInt(7);
        out.writeInt(9);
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

    /**
     * Two incomparable overloads accept a {@code String} value — the injection is
     * ambiguous (issue 27) — declared in the reverse of the sorted order of their
     * signatures, for the test of that order.
     */
    public static class ReverseAmbiguousTarget {
        public void setValue(Comparable<?> value) {
        }

        public void setValue(Serializable value) {
        }
    }

    /**
     * Three incomparable overloads accept a {@code String} value, declared neither in
     * the sorted order of their signatures nor in its reverse, for the test of that
     * order: the JVM reports these candidates unsorted whether it keeps the order of
     * the class file or reverses it.
     */
    public static class RoundaboutAmbiguousTarget {
        public void setValue(Comparable<?> value) {
        }

        public void setValue(Serializable value) {
        }

        public void setValue(CharSequence value) {
        }
    }

    /** Like {@link RoundaboutAmbiguousTarget}, with its overloads declared in another unsorted order. */
    public static class RoundaboutAmbiguousTargetToo {
        public void setValue(Serializable value) {
        }

        public void setValue(Comparable<?> value) {
        }

        public void setValue(CharSequence value) {
        }
    }

    /** A value class for the JDK receiver of the loader test: what {@code Thread.setUncaughtExceptionHandler} accepts. */
    public static class ExceptionHandler implements Thread.UncaughtExceptionHandler {
        @Override
        public void uncaughtException(Thread thread, Throwable throwable) {
        }
    }

    /**
     * A receiver of the loader test and of the hidden class tests: a setter for a JDK
     * value class, one for a handler class and one for an array of them.
     */
    public static class Receiver {
        private Object accepted;

        public Object getAccepted() {
            return accepted;
        }

        public void setValue(String value) {
            accepted = value;
        }

        public void setHandler(Thread.UncaughtExceptionHandler handler) {
            accepted = handler;
        }

        public void setHandlers(Thread.UncaughtExceptionHandler[] handlers) {
            accepted = handlers;
        }
    }

    /**
     * The root of the hidden class test of the load path: its getter — the
     * {@code @Inject} declaration names it — hands out an instance of a hidden class, and
     * the value is injected into two nested instances. Its keys belong to
     * {@link #testAHiddenValueClassIsResolvedOnEveryLoad} alone.
     */
    public static class HiddenSource {
        @FieldOrder(index = 1)
        private int number;
        @FieldOrder(index = 2)
        @Inject(fieldName = "handler")
        private HiddenTarget target;
        @FieldOrder(index = 3)
        @Inject(fieldName = "handler")
        private HiddenPlain plain;
        /** Not an ordered field: it is only ever set by the test and handed out by the getter. */
        private Object handler;

        public int getNumber() {
            return number;
        }

        public void setNumber(int number) {
            this.number = number;
        }

        public HiddenTarget getTarget() {
            return target;
        }

        public void setTarget(HiddenTarget target) {
            this.target = target;
        }

        public HiddenPlain getPlain() {
            return plain;
        }

        public void setPlain(HiddenPlain plain) {
            this.plain = plain;
        }

        public Object getHandler() {
            return handler;
        }

        public void setHandler(Object handler) {
            this.handler = handler;
        }
    }

    /** A nested instance of the load-path test that accepts the injected handler through the JDK interface. */
    public static class HiddenTarget {
        @FieldOrder(index = 1)
        private int x;
        /** Not an ordered field: it is only ever set by the injection. */
        private Object accepted;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public void setHandler(Thread.UncaughtExceptionHandler handler) {
            accepted = handler;
        }

        public Object getAccepted() {
            return accepted;
        }
    }

    /** A nested instance of the load-path test without a setter for the injected handler: the WARNING of issue 13 is logged for it. */
    public static class HiddenPlain {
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
     * The root of the concurrent test: reads a number and injects the value its getter
     * hands out — an instance of the class of the round — into two nested instances.
     * Its keys belong to {@link #testConcurrentInjectionsResolveEachKeyOnce} alone.
     */
    public static class RacingRoot {
        @FieldOrder(index = 1)
        private int number;
        @FieldOrder(index = 2)
        @Inject(fieldName = "handler")
        private RacingNode node;
        @FieldOrder(index = 3)
        @Inject(fieldName = "handler")
        private RacingPlain plain;
        /** Not an ordered field: it is only ever set by the test and handed out by the getter. */
        private Object handler;

        public int getNumber() {
            return number;
        }

        public void setNumber(int number) {
            this.number = number;
        }

        public RacingNode getNode() {
            return node;
        }

        public void setNode(RacingNode node) {
            this.node = node;
        }

        public RacingPlain getPlain() {
            return plain;
        }

        public void setPlain(RacingPlain plain) {
            this.plain = plain;
        }

        public Object getHandler() {
            return handler;
        }

        public void setHandler(Object handler) {
            this.handler = handler;
        }
    }

    /** A nested instance that accepts the injected value: its setter takes any serializable value. */
    public static class RacingNode {
        @FieldOrder(index = 1)
        private int x;
        /** Not an ordered field: it is only ever set by the injection. */
        private Object accepted;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public void setHandler(Serializable handler) {
            accepted = handler;
        }

        public Object getAccepted() {
            return accepted;
        }
    }

    /** A nested instance without a setter for the injected value: the WARNING of issue 13 is logged for it. */
    public static class RacingPlain {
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
     * The root of the ambiguous structure of the concurrent test: the value it reads is
     * injected into a nested instance with two incomparable setters for it.
     */
    public static class AmbiguousRoot {
        @FieldOrder(index = 1)
        private int number;
        @FieldOrder(index = 2)
        private String value;
        @FieldOrder(index = 3)
        @Inject(fieldName = "value")
        private RacingAmbiguous target;

        public int getNumber() {
            return number;
        }

        public void setNumber(int number) {
            this.number = number;
        }

        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }

        public RacingAmbiguous getTarget() {
            return target;
        }

        public void setTarget(RacingAmbiguous target) {
            this.target = target;
        }
    }

    /** Two incomparable overloads accept a {@code String} value: the injection is ambiguous (issue 27) on every load. */
    public static class RacingAmbiguous {
        @FieldOrder(index = 1)
        private int x;

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public void setValue(Serializable value) {
        }

        public void setValue(Comparable<?> value) {
        }
    }

    /** The value class of the first round of the concurrent test. */
    public static class Value1 implements Serializable {
    }

    /** The value class of the second round of the concurrent test. */
    public static class Value2 implements Serializable {
    }

    /** The value class of the third round of the concurrent test. */
    public static class Value3 implements Serializable {
    }

    /** The value class of the fourth round of the concurrent test. */
    public static class Value4 implements Serializable {
    }

    /** The value class of the fifth round of the concurrent test. */
    public static class Value5 implements Serializable {
    }

    /** The value class of the sixth round of the concurrent test. */
    public static class Value6 implements Serializable {
    }

    /** The value class of the seventh round of the concurrent test. */
    public static class Value7 implements Serializable {
    }

    /** The value class of the eighth round of the concurrent test. */
    public static class Value8 implements Serializable {
    }

    /**
     * A class loader of its own for the loader test: it defines a nested class of this test
     * from its class file, so every class it defines is a class of its own — another
     * {@code Class} object than the one the loader of the test already knows.
     */
    private static final class OwnLoader extends ClassLoader {
        OwnLoader(ClassLoader parent) {
            super(parent);
        }

        Class<?> define(Class<?> template) {
            String resource = template.getName().replace('.', '/') + ".class";
            try (InputStream in = template.getClassLoader().getResourceAsStream(resource)) {
                byte[] bytes = in.readAllBytes();
                return defineClass(template.getName(), bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new AssertionError("the class file of " + template.getName(), e);
            }
        }
    }
}
