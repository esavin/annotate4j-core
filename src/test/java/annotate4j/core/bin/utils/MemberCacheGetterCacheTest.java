package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.dump.exceptions.FieldWriteException;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Counters of the getter cache of the dumper (loader performance plan, task B.4): the
 * getter of a field is resolved by reflection once per (runtime class, field) pair and
 * reused by every further dump — the next value in the same dump, a later dump, another
 * thread. Without the cache the fifteen call sites of {@code OutputStreamBuilder} ran
 * {@code Class.getMethod} — and built the name {@code getX} — for every value they read.
 *
 * <p>Performance is checked by counters, never by time. The counters are the package-private
 * fields of {@link MemberCache} and are reset before every test. A test that expects exact
 * numbers relies on a cold cache for its pairs: the structure classes are declared in this
 * test class and requested by no other test, and the pairs of one such test are requested
 * by no other test method either, so the numbers hold in any test order.
 *
 * <p>{@code gettersComputed} counts the resolutions and {@code getterRequests} the asks. A
 * pair is resolved once, by whoever asks for it first, so the counter of the resolutions
 * can not tell a site of the dumper that resolves a getter by itself and never asks the
 * cache from one that asks: both leave one resolution behind. The counter of the requests
 * can: every one of the fifteen sites is therefore pinned, each with a field kind of its
 * own, to ask the cache for every value — by a lower bound: a change that asks the cache
 * once more passes, a site that bypasses the cache fails and names itself by its case.
 *
 * <p>What the cache must not change is pinned beside the counters: a field without a
 * getter fails every dump with the same message and the genuine
 * {@code NoSuchMethodException} of the JDK as the cause — the miss is a cached answer, the
 * failure is repeated —, and a structure with a field of every kind round-trips. Every
 * failure path of the dumper is pinned by {@code GetterCacheMissingGetterTest}, and that
 * the invocation of the getter stays in the dumper — which the access check of
 * {@code Method.invoke} requires of the caller — by
 * {@code PackagePrivateGetterDumpTest}, a test in the package of the dumper.
 *
 * <p>A concurrent test dumps structures from several threads at once, in rounds that
 * {@link RacingRounds} starts with every thread running.
 *
 * @author Eugene Savin
 */
public class MemberCacheGetterCacheTest {

    /**
     * The (runtime class, field) pairs one dump of a {@link Record} meets: one per field
     * of the record — seventeen — and the one of {@link Nested}.
     */
    private static final long RECORD_PAIRS = 18L;
    /**
     * The asks one dump of a {@link Record} counts today: one per scalar, boxed and
     * {@code String} field (six), one for the nested structure field, one for its own
     * field and one for the counter field (three), and two per sized container
     * ({@code checkContainerSize} asks for the value before the writer of the container
     * asks again) — six arrays, two lists and a map: eighteen. The getter of the counter
     * field is looked up by its name, not by its {@code Field}, and asks nothing.
     */
    private static final long RECORD_ASKS = 27L;
    /**
     * The warm dumps of the request tests: a thousand, so that an ask which is missing
     * from every dump is plainly missing from the counter of the requests.
     */
    private static final int WARM_DUMPS = 1000;
    /** The dumps of the test of a missing getter: the failure is repeated on each. */
    private static final int FAILING_DUMPS = 4;
    /**
     * The structures of the concurrent test, dumped one after the other: three subclasses
     * of {@link RacingRecord}. A subclass declares no field of its own and still has two
     * cold pairs — (subclass, name) and (subclass, point) — because the runtime class is
     * part of the key.
     */
    private static final List<Class<? extends RacingRecord>> RACING_STRUCTURES = List.of(
            RacingRecord2.class, RacingRecord3.class, RacingRecord4.class);
    /** The cold pairs one subclass of {@link RacingRecord} brings to the concurrent test. */
    private static final long RACING_PAIRS_PER_SUBCLASS = 2L;
    /**
     * The asks one dump of a racing structure counts: the two fields of the structure,
     * asked of the runtime class, and the field of its nested point.
     */
    private static final long RACING_ASKS_PER_DUMP = 3L;
    /**
     * The threads of the concurrent test. They spin until their round is released, so
     * only as many of them start together as the machine has cores for: four is what
     * the machine of the suite has, and two threads are enough to meet on a cold pair.
     */
    private static final int RACING_THREADS = 4;

    @BeforeMethod
    public void resetCounters() {
        MemberCache.resetCounters();
    }

    /**
     * A thousand dumps of one structure with a field of every kind the dumper has a
     * lookup for. The warm-up dump computes the getter of every (runtime class, field)
     * pair once, and the thousand further dumps compute nothing — while every one of
     * them asks the cache for every value: a site that went to {@code Class.getMethod}
     * directly would not.
     */
    @Test
    public void testThousandDumpsOfEveryFieldKindComputeTheGetterOnce() throws Exception {
        Record record = record();
        // the warm-up dump on the cold cache
        byte[] expected = dump(record);
        Assert.assertEquals(expected.length, RECORD_BYTES, "precondition: every field of the record is written");
        long computedByWarmUp = MemberCache.gettersComputed.sum();

        for (int i = 0; i < WARM_DUMPS; i++) {
            assertBytes(dump(record), expected);
        }
        Assert.assertEquals(MemberCache.gettersComputed.sum() - computedByWarmUp, 0L,
                "a thousand further dumps must compute no getter: the entries of the pairs are reused");
        Assert.assertEquals(computedByWarmUp, RECORD_PAIRS,
                "the warm-up dump must compute exactly one getter per (runtime class, field) pair of the structure");
        assertAtLeast(MemberCache.getterRequests.sum(), (long) WARM_DUMPS * RECORD_ASKS,
                "every dump must ask the cache for the getter of every value it reads");
    }

    /**
     * Every site of the dumper asks the cache for the getter of the field it reads, and a
     * warm dump computes nothing. The counter of the resolutions can not tell a site that
     * resolves a getter by itself and never asks the cache from one that asks (see
     * {@link #testThousandDumpsOfEveryFieldKindComputeTheGetterOnce}).
     * {@link MemberCache#getterRequests} counts the asks and tells them apart: a site
     * that asks for every value makes it grow with every dump.
     *
     * <p>Each case dumps a structure with a single field of one kind, so that a site
     * which bypasses the cache fails its own case and no other. The bound is one ask per
     * dump for a field that one site reads; two for a sized container, which
     * {@code checkContainerSize} reads before its writer does; and two for a nested
     * structure, whose own field is read by a second site.
     */
    @Test(dataProvider = "sites")
    public void testEverySiteAsksTheCacheForEveryValue(String site, Class<?> structure, long asksPerDump)
            throws Exception {
        Object instance = structure.getDeclaredConstructor().newInstance();
        // the warm-up dump brings the pair into the cache
        byte[] expected = dump(instance);
        // the warm dumps count for themselves
        MemberCache.resetCounters();

        for (int i = 0; i < WARM_DUMPS; i++) {
            assertBytes(dump(instance), expected);
        }
        Assert.assertEquals(MemberCache.gettersComputed.sum(), 0L,
                site + ": a warm dump must compute no getter: the entries of the pairs are reused");
        assertAtLeast(MemberCache.getterRequests.sum(), (long) WARM_DUMPS * asksPerDump,
                "every dump must ask the cache for the getter the site " + site + " reads");
    }

    /**
     * The fifteen sites of {@code OutputStreamBuilder} that resolve the getter of a field
     * by its {@code Field}, each with a field kind of its own. The lookup of a counter
     * field by its name is not among them: it is no (class, field) lookup and does not go
     * through the cache.
     */
    @DataProvider(name = "sites")
    public Object[][] sites() {
        return new Object[][]{
                {"writeByte", ByteField.class, 1L},
                {"writeShort", ShortField.class, 1L},
                {"writeLong", LongField.class, 1L},
                {"writeInt", IntField.class, 1L},
                {"writeInt, a boxed field", BoxedField.class, 1L},
                {"writeString", StringField.class, 1L},
                {"checkContainerSize and writeList, a sized list", SizedListField.class, 2L},
                {"writeList", ListField.class, 1L},
                {"writeMap", MapField.class, 1L},
                {"writeObjectArray", ObjectArrayField.class, 1L},
                {"writeStringArray", StringArrayField.class, 1L},
                {"writeByteArray", ByteArrayField.class, 1L},
                {"writeShortArray", ShortArrayField.class, 1L},
                {"writeIntArray", IntArrayField.class, 1L},
                {"writeLongArray", LongArrayField.class, 1L},
                {"writeClassInstance", NestedFieldHolder.class, 2L}};
    }

    /**
     * A field without a getter. Every dump fails with the same
     * {@code FieldWriteException} message, and the cause is the exception a direct
     * reflective lookup throws for the missing getter: thrown by that lookup itself —
     * its stack trace runs through {@code Class.getMethod} — and an object of its own
     * on every dump. The miss is an answer of the cache: it is resolved once, by the
     * first dump, and the failure is repeated by every dump all the same, which still
     * asks.
     */
    @Test
    public void testAMissingGetterIsResolvedOnceAndFailsEveryDump() throws Exception {
        FieldWriteException first = failureOf(new WithoutGetter());
        Assert.assertEquals(first.getMessage(),
                "Cannot find getter for value in class " + WithoutGetter.class.getName());
        assertReflectiveCause(first, WithoutGetter.class, "value");

        for (int dump = 2; dump <= FAILING_DUMPS; dump++) {
            FieldWriteException failure = failureOf(new WithoutGetter());
            Assert.assertEquals(failure.getMessage(), first.getMessage(),
                    "dump " + dump + ": the same message on every dump");
            assertReflectiveCause(failure, WithoutGetter.class, "value");
            Assert.assertNotSame(first.getCause(), failure.getCause(),
                    "dump " + dump + ": every failing dump must carry the exception of a lookup of its own,"
                            + " not one kept object");
        }
        Assert.assertEquals(MemberCache.gettersComputed.sum(), 1L,
                "the miss is resolved once and answered from the cache afterwards");
        Assert.assertEquals(MemberCache.getterRequests.sum(), (long) FAILING_DUMPS,
                "every failing dump asks the cache for the getter (OutputStreamBuilder.writeInt)");
    }

    /**
     * A structure with a field of every kind the dumper reads round-trips:
     * {@code load(dump(x))} reproduces {@code x}, through the getter cache on the way
     * out and the setter cache on the way back.
     */
    @Test
    public void testAStructureWithEveryFieldKindRoundTrips() throws Exception {
        Record record = record();
        Record loaded = load(dump(record), new Record());
        assertRecord(loaded, record);
    }

    /**
     * Several threads dump the same structures at the same time, each structure in a
     * round of its own, on a cold cache: no dump fails, every dump writes the bytes of a
     * sequential dump, and the getter of every pair is resolved once, however many
     * threads ask for a pair at once — and asked for once per value read.
     *
     * <p>Three things make the race wide, as in the concurrent tests of the setter caches.
     * Every round begins with all threads running: {@link RacingRounds} releases a round
     * only when every thread has arrived and is spinning, and there are three rounds. The
     * structures are three subclasses of the record, each with two cold pairs of its own
     * since the runtime class is part of the key, so the threads meet on six cold pairs.
     * And one sequential dump of the record, and the instances the threads dump, are made
     * before the race: of the library's work nothing but those pairs is cold when the
     * threads meet. The race stays probabilistic — whether two threads really meet inside
     * the computation of a pair is up to the scheduler of the machine —, so a
     * "read — compute — put" sequence instead of {@code computeIfAbsent} fails here with
     * a high probability and never with certainty; SpotBugs
     * ({@code AT_SEQUENCE_OF_CALLS}) rejects one shape of such a sequence for certain.
     * The exact numbers hold in every case for the cache as it is: a pair is computed
     * once whatever the threads do.
     */
    @Test
    public void testConcurrentDumpsComputeEachGetterOnce() throws Exception {
        final int threadCount = RACING_THREADS;
        final int rounds = RACING_STRUCTURES.size();

        // one sequential dump of the record, with the values of the race
        final byte[] expected = dump(racingRecord("same", 42));
        // the instances the threads dump, made here and not in the race
        final RacingRecord[][] instances = new RacingRecord[threadCount][rounds];
        for (int threadIndex = 0; threadIndex < threadCount; threadIndex++) {
            for (int round = 0; round < rounds; round++) {
                RacingRecord record = RACING_STRUCTURES.get(round).getDeclaredConstructor().newInstance();
                record.setName("same");
                record.setPoint(new RacingPoint());
                record.getPoint().setX(42);
                instances[threadIndex][round] = record;
            }
        }
        final byte[][][] written = new byte[threadCount][rounds][];
        // the race counts the pairs of the raced structures alone
        MemberCache.resetCounters();

        RacingRounds.race(threadCount, rounds, "getter-cache-", (threadIndex, round) ->
                written[threadIndex][round] = dump(instances[threadIndex][round]));
        Assert.assertEquals(MemberCache.gettersComputed.sum(), RACING_PAIRS_PER_SUBCLASS * rounds,
                "the getter must be resolved once per pair, however many threads ask for a pair at once");
        Assert.assertEquals(MemberCache.getterRequests.sum(),
                (long) threadCount * rounds * RACING_ASKS_PER_DUMP,
                "every dump of every thread must ask the cache for the getter of every value it reads");

        // every thread dumped its own instance: a dump that did not happen left no bytes
        for (int round = 0; round < rounds; round++) {
            for (int threadIndex = 0; threadIndex < threadCount; threadIndex++) {
                assertBytes(written[threadIndex][round], expected);
            }
        }
        // the sequential dumps after the race: on the warm cache they compute nothing more
        for (int round = 0; round < rounds; round++) {
            assertBytes(dump(instances[0][round]), expected);
        }
        Assert.assertEquals(MemberCache.gettersComputed.sum(), RACING_PAIRS_PER_SUBCLASS * rounds,
                "the sequential dumps after the race must compute nothing more");
    }

    /**
     * The cause is the exception a direct reflective lookup of the JDK throws for the
     * missing getter: the same class and the same message, and thrown by the lookup
     * itself.
     */
    private static void assertReflectiveCause(Throwable failure, Class<?> target, String fieldName) {
        Assert.assertNotNull(failure.getCause(), "the failure must carry the lookup exception as its cause");
        Assert.assertEquals(failure.getCause().getClass(), NoSuchMethodException.class,
                "the cause must be the NoSuchMethodException of the lookup");
        Assert.assertEquals(failure.getCause().getMessage(), missingGetterMessage(target, fieldName),
                "the cause must have the message of the reflective lookup");
        assertThrownByTheLookup(failure.getCause());
    }

    /**
     * The exception was thrown by the lookup of the JDK itself: its stack trace runs
     * through {@code Class.getMethod}, the method that raises the
     * {@code NoSuchMethodException} for a missing method. An exception built by hand with
     * the message of the JDK has the class and the message of the real one, and so does
     * one object built once and handed out again: the stack trace tells the exception of
     * the lookup apart from the first, the identity from the second.
     */
    private static void assertThrownByTheLookup(Throwable exception) {
        boolean thrownByTheLookup = false;
        for (StackTraceElement frame : exception.getStackTrace()) {
            if (frame.getMethodName().equals("getMethod") && frame.getClassName().equals("java.lang.Class")) {
                thrownByTheLookup = true;
                break;
            }
        }
        Assert.assertTrue(thrownByTheLookup,
                "the exception must be the one the lookup of the JDK raised: its stack trace must run"
                        + " through Class.getMethod, was " + Arrays.toString(exception.getStackTrace()));
    }

    /** The message of the exception a direct lookup of the missing getter throws in this JVM. */
    private static String missingGetterMessage(Class<?> target, String fieldName) {
        try {
            ReflectionHelper.getGetter(target, fieldName);
        } catch (NoSuchMethodException e) {
            return e.getMessage();
        }
        throw new AssertionError("precondition: " + target.getName() + " must have no getter for '" + fieldName + "'");
    }

    /**
     * A lower bound on a counter of requests, never an exact number: a change that asks
     * the cache once more passes, and one that asks less than the bound — a site that
     * resolves the getter by itself — fails.
     */
    private static void assertAtLeast(long actual, long bound, String what) {
        if (actual < bound) {
            Assert.fail(what + ": at least " + bound + " asks expected, but the cache was asked " + actual + " times");
        }
    }

    private static void assertBytes(byte[] actual, byte[] expected) {
        Assert.assertEquals(actual, expected, "the bytes of the dump");
    }

    private static void assertRecord(Record actual, Record expected) {
        Assert.assertEquals(actual.getByteValue(), expected.getByteValue(), "the byte field");
        Assert.assertEquals(actual.getShortValue(), expected.getShortValue(), "the short field");
        Assert.assertEquals(actual.getIntValue(), expected.getIntValue(), "the int field");
        Assert.assertEquals(actual.getLongValue(), expected.getLongValue(), "the long field");
        Assert.assertEquals(actual.getBoxed(), expected.getBoxed(), "the boxed field");
        Assert.assertEquals(actual.getName(), expected.getName(), "the String field");
        Assert.assertEquals(actual.getBytes(), expected.getBytes(), "the byte[] field");
        Assert.assertEquals(actual.getShorts(), expected.getShorts(), "the short[] field");
        Assert.assertEquals(actual.getInts(), expected.getInts(), "the int[] field");
        Assert.assertEquals(actual.getLongs(), expected.getLongs(), "the long[] field");
        Assert.assertEquals(actual.getStrings(), expected.getStrings(), "the String[] field");
        Assert.assertEquals(actual.getBoxes(), expected.getBoxes(), "the Long[] field");
        Assert.assertEquals(actual.getItems(), expected.getItems(), "the List field");
        Assert.assertEquals(actual.getPairs(), expected.getPairs(), "the Map field");
        Assert.assertEquals(actual.getNested().getValue(), expected.getNested().getValue(), "the field of the nested structure");
        Assert.assertEquals(actual.getCount(), expected.getCount(), "the counter field");
        Assert.assertEquals(actual.getMore(), expected.getMore(), "the counter-sized List field");
    }

    private static byte[] dump(Object instance) throws FieldWriteException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        new OutputStreamBuilder(buf).dump(instance);
        return buf.toByteArray();
    }

    @SuppressWarnings("unchecked")
    private static <T> T load(byte[] data, T instance) throws FieldReadException {
        return (T) new InputStreamLoader(new ByteArrayInputStream(data), instance).load();
    }

    /**
     * Dumps {@code instance} and returns the {@code FieldWriteException} of the dump;
     * fails when the dump succeeds or ends with anything else.
     */
    private static FieldWriteException failureOf(Object instance) {
        try {
            dump(instance);
        } catch (FieldWriteException e) {
            return e;
        }
        throw new AssertionError("the dump must fail: " + instance.getClass().getName());
    }

    /**
     * A {@link Record} with a value in every field. The counter field counts the
     * elements of the list it sizes.
     */
    private static Record record() {
        Record record = new Record();
        record.setByteValue((byte) 1);
        record.setShortValue((short) 2);
        record.setIntValue(3);
        record.setLongValue(4L);
        record.setBoxed(5);
        record.setName("tag");
        record.setBytes(new byte[]{6, 7});
        record.setShorts(new short[]{8, 9});
        record.setInts(new int[]{10, 11});
        record.setLongs(new long[]{12L, 13L});
        record.setStrings(new String[]{"a", "b"});
        record.setBoxes(new Long[]{14L, 15L});
        record.setItems(List.of(16, 17));
        record.setPairs(Map.of("key", 18));
        Nested nested = new Nested();
        nested.setValue(19);
        record.setNested(nested);
        record.setCount(1);
        record.setMore(List.of(20));
        return record;
    }

    /**
     * The bytes one dump of {@link #record()} writes: 1 + 2 + 4 + 8 + 4 for the numbers,
     * 4 for the terminated string, 2 + 4 + 8 + 16 for the primitive arrays, 4 + 16 for
     * the object arrays, 8 for the list, 8 for the map pair, 4 for the nested structure,
     * 4 for the counter and 4 for the counter-sized list.
     */
    private static final int RECORD_BYTES = 1 + 2 + 4 + 8 + 4 + 4 + 2 + 4 + 8 + 16 + 4 + 16 + 8 + 8 + 4 + 4 + 4;

    /** A racing record: the name and the number of its nested point. */
    private static RacingRecord racingRecord(String name, int x) {
        RacingRecord record = new RacingRecord();
        record.setName(name);
        record.setPoint(new RacingPoint());
        record.getPoint().setX(x);
        return record;
    }

    /**
     * A record with a field of every kind the dumper reads. Its pairs — and the one of
     * {@link Nested} — belong to {@link #testThousandDumpsOfEveryFieldKindComputeTheGetterOnce}
     * and to {@link #testAStructureWithEveryFieldKindRoundTrips}.
     */
    public static class Record {
        @FieldOrder(index = 1)
        private byte byteValue;
        @FieldOrder(index = 2)
        private short shortValue;
        @FieldOrder(index = 3)
        private int intValue;
        @FieldOrder(index = 4)
        private long longValue;
        @FieldOrder(index = 5)
        private Integer boxed;
        @FieldOrder(index = 6)
        private String name;
        @FieldOrder(index = 7)
        @ContainerSize(value = 2)
        private byte[] bytes;
        @FieldOrder(index = 8)
        @ContainerSize(value = 2)
        private short[] shorts;
        @FieldOrder(index = 9)
        @ContainerSize(value = 2)
        private int[] ints;
        @FieldOrder(index = 10)
        @ContainerSize(value = 2)
        private long[] longs;
        @FieldOrder(index = 11)
        @ContainerSize(value = 2)
        private String[] strings;
        @FieldOrder(index = 12)
        @ContainerSize(value = 2)
        private Long[] boxes;
        @FieldOrder(index = 13)
        @ContainerSize(value = 2)
        private List<Integer> items;
        @FieldOrder(index = 14)
        @ContainerSize(value = 1)
        private Map<String, Integer> pairs;
        @FieldOrder(index = 15)
        private Nested nested;
        /** The counter field: it sizes the list below and is written as any number. */
        @FieldOrder(index = 16)
        private int count;
        @FieldOrder(index = 17)
        @ContainerSize(fieldName = "count")
        private List<Integer> more;

        public byte getByteValue() {
            return byteValue;
        }

        public void setByteValue(byte byteValue) {
            this.byteValue = byteValue;
        }

        public short getShortValue() {
            return shortValue;
        }

        public void setShortValue(short shortValue) {
            this.shortValue = shortValue;
        }

        public int getIntValue() {
            return intValue;
        }

        public void setIntValue(int intValue) {
            this.intValue = intValue;
        }

        public long getLongValue() {
            return longValue;
        }

        public void setLongValue(long longValue) {
            this.longValue = longValue;
        }

        public Integer getBoxed() {
            return boxed;
        }

        public void setBoxed(Integer boxed) {
            this.boxed = boxed;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public byte[] getBytes() {
            return bytes;
        }

        public void setBytes(byte[] bytes) {
            this.bytes = bytes;
        }

        public short[] getShorts() {
            return shorts;
        }

        public void setShorts(short[] shorts) {
            this.shorts = shorts;
        }

        public int[] getInts() {
            return ints;
        }

        public void setInts(int[] ints) {
            this.ints = ints;
        }

        public long[] getLongs() {
            return longs;
        }

        public void setLongs(long[] longs) {
            this.longs = longs;
        }

        public String[] getStrings() {
            return strings;
        }

        public void setStrings(String[] strings) {
            this.strings = strings;
        }

        public Long[] getBoxes() {
            return boxes;
        }

        public void setBoxes(Long[] boxes) {
            this.boxes = boxes;
        }

        public List<Integer> getItems() {
            return items;
        }

        public void setItems(List<Integer> items) {
            this.items = items;
        }

        public Map<String, Integer> getPairs() {
            return pairs;
        }

        public void setPairs(Map<String, Integer> pairs) {
            this.pairs = pairs;
        }

        public Nested getNested() {
            return nested;
        }

        public void setNested(Nested nested) {
            this.nested = nested;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }

        public List<Integer> getMore() {
            return more;
        }

        public void setMore(List<Integer> more) {
            this.more = more;
        }
    }

    /** The nested structure of {@link Record}: one number. */
    public static class Nested {
        @FieldOrder(index = 1)
        private int value;

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    /** A structure whose only ordered field has no getter. Its pair belongs to {@link #testAMissingGetterIsResolvedOnceAndFailsEveryDump}. */
    public static class WithoutGetter {
        @FieldOrder(index = 1)
        private int value;
    }

    /** A structure with one {@code byte} field: only {@code writeByte} asks for its getter. */
    public static class ByteField {
        @FieldOrder(index = 1)
        private byte value = 1;

        public byte getValue() {
            return value;
        }
    }

    /** A structure with one {@code short} field: only {@code writeShort} asks for its getter. */
    public static class ShortField {
        @FieldOrder(index = 1)
        private short value = 2;

        public short getValue() {
            return value;
        }
    }

    /** A structure with one {@code long} field: only {@code writeLong} asks for its getter. */
    public static class LongField {
        @FieldOrder(index = 1)
        private long value = 3;

        public long getValue() {
            return value;
        }
    }

    /** A structure with one {@code int} field: only {@code writeInt} asks for its getter. */
    public static class IntField {
        @FieldOrder(index = 1)
        private int value = 4;

        public int getValue() {
            return value;
        }
    }

    /** A structure with one boxed {@code Integer} field: {@code writeInt} asks for its getter. */
    public static class BoxedField {
        @FieldOrder(index = 1)
        private Integer value = 5;

        public Integer getValue() {
            return value;
        }
    }

    /** A structure with one {@code String} field: only {@code writeString} asks for its getter. */
    public static class StringField {
        @FieldOrder(index = 1)
        private String value = "tag";

        public String getValue() {
            return value;
        }
    }

    /**
     * A structure with one sized list: {@code checkContainerSize} asks for the getter of
     * the field before {@code writeList} asks for it again.
     */
    public static class SizedListField {
        @FieldOrder(index = 1)
        @ContainerSize(value = 1)
        private List<Integer> value = List.of(6);

        public List<Integer> getValue() {
            return value;
        }
    }

    /** A structure with one list without a declared size: only {@code writeList} asks for its getter. */
    public static class ListField {
        @FieldOrder(index = 1)
        private List<Integer> value = List.of(7);

        public List<Integer> getValue() {
            return value;
        }
    }

    /** A structure with one map without a declared size: only {@code writeMap} asks for its getter. */
    public static class MapField {
        @FieldOrder(index = 1)
        private Map<String, Integer> value = Map.of("key", 8);

        public Map<String, Integer> getValue() {
            return value;
        }
    }

    /** A structure with one object array: only {@code writeObjectArray} asks for its getter. */
    public static class ObjectArrayField {
        @FieldOrder(index = 1)
        private Long[] value = {9L};

        public Long[] getValue() {
            return value;
        }
    }

    /** A structure with one {@code String} array: only {@code writeStringArray} asks for its getter. */
    public static class StringArrayField {
        @FieldOrder(index = 1)
        private String[] value = {"a"};

        public String[] getValue() {
            return value;
        }
    }

    /** A structure with one {@code byte} array: only {@code writeByteArray} asks for its getter. */
    public static class ByteArrayField {
        @FieldOrder(index = 1)
        private byte[] value = {10};

        public byte[] getValue() {
            return value;
        }
    }

    /** A structure with one {@code short} array: only {@code writeShortArray} asks for its getter. */
    public static class ShortArrayField {
        @FieldOrder(index = 1)
        private short[] value = {11};

        public short[] getValue() {
            return value;
        }
    }

    /** A structure with one {@code int} array: only {@code writeIntArray} asks for its getter. */
    public static class IntArrayField {
        @FieldOrder(index = 1)
        private int[] value = {12};

        public int[] getValue() {
            return value;
        }
    }

    /** A structure with one {@code long} array: only {@code writeLongArray} asks for its getter. */
    public static class LongArrayField {
        @FieldOrder(index = 1)
        private long[] value = {13};

        public long[] getValue() {
            return value;
        }
    }

    /** A structure with one nested structure field: {@code writeClassInstance} asks for its getter. */
    public static class NestedFieldHolder {
        @FieldOrder(index = 1)
        private Nested value = new Nested();

        public Nested getValue() {
            return value;
        }
    }

    /**
     * The record of the concurrent test, as classes of their own: its race needs a cold
     * cache for its pairs, which the dumps of the other tests would have warmed. The
     * record itself is dumped once, sequentially, before the race; the race dumps the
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

    /** The nested structure of {@link RacingRecord}. */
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
}
