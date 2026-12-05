package annotate4j.core.tests.loader;

import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.annotation.LittleEndian;
import annotate4j.core.bin.annotation.SkipBytes;
import annotate4j.core.bin.annotation.StringTerminator;
import annotate4j.core.bin.dump.OutputStreamBuilder;
import annotate4j.core.bin.exceptions.FieldReadException;
import annotate4j.core.bin.loader.InputStreamLoader;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Issue 33: property-style robustness tests of the public load API against malformed
 * input. The existing regression tests (issues 01-32) cover specific failure scenarios;
 * this class pins the two global invariants of the loader on input the tests did not
 * foresee:
 *
 * <ul>
 *   <li>every truncation of a valid stream at EVERY byte offset ends in a managed
 *       outcome: either a successful load (legal only where an until-EOF container may
 *       stop at an element boundary) or the declared checked {@code FieldReadException} —
 *       never an unchecked exception or an {@code Error} leaking from the loader;</li>
 *   <li>random and randomly corrupted inputs terminate (bounded by the TestNG
 *       {@code timeOut} of each test) and follow the same managed-outcome rule.</li>
 * </ul>
 *
 * <p>All randomness is seeded, so a failure is reproducible byte-for-byte. The fuzz
 * structures are deliberately built from bounded-size fields (byte counters, fixed-size
 * arrays and strings) so that random input can not request an unbounded allocation —
 * the allocation guards themselves are covered by issues 15/17/19.
 *
 * @author Eugene Savin
 */
public class TruncatedInputFuzzTest {

    /**
     * Seed of the deterministic pseudo-random input generator: fixed so that any failure
     * reproduces exactly on every run and on CI.
     */
    private static final long FUZZ_SEED = 20261205L;

    /** Number of purely random inputs generated per fuzz structure. */
    private static final int RANDOM_INPUTS_PER_STRUCT = 500;

    /** Number of random corruptions generated from every valid dump. */
    private static final int CORRUPTIONS_PER_STRUCT = 500;

    // ------------------------------------------------------------------
    // Truncation at every byte offset
    // ------------------------------------------------------------------

    /**
     * A fully sized structure (every field has a fixed or counter-based size and a
     * trailer ends the record): ANY prefix shorter than the full dump is a truncated
     * record and must fail with the checked {@code FieldReadException}.
     */
    @Test(timeOut = 120000)
    public void testFullySizedStructureTruncatedAtEveryOffset() throws Exception {
        byte[] valid = dump(new SizedComposite());
        for (int offset = 0; offset < valid.length; offset++) {
            byte[] truncated = Arrays.copyOf(valid, offset);
            Boolean loaded = loadOutcome(truncated, new SizedComposite(),
                    "SizedComposite truncated at offset " + offset + " of " + valid.length);
            Assert.assertFalse(loaded,
                    "SizedComposite truncated at offset " + offset + " of " + valid.length
                            + ": a fully sized structure must not load successfully from a"
                            + " truncated stream");
        }
    }

    /**
     * A structure whose only variable-size part is an until-EOF container: a truncation
     * landing exactly on an element boundary (after the 4-byte header, every 4 bytes) is
     * a legal end of the stream and loads successfully; a truncation in the middle of the
     * header or of an element must fail with the checked {@code FieldReadException}. The
     * exact per-offset classification is asserted, so a loader that silently accepts a
     * mid-element truncation (or rejects a boundary one) fails here.
     */
    @Test(timeOut = 120000)
    public void testUntilEofStructureTruncatedAtEveryOffset() throws Exception {
        byte[] valid = dump(new UntilEofComposite());
        Assert.assertEquals(valid.length % 4, 0,
                "the until-EOF fixture is built from 4-byte units (header and int elements)");
        for (int offset = 0; offset < valid.length; offset++) {
            byte[] truncated = Arrays.copyOf(valid, offset);
            // a legal end of stream exists only AFTER the mandatory 4-byte header:
            // offset 0 truncates the header itself, offsets 4, 8, ... land exactly on an
            // until-EOF element boundary
            boolean onElementBoundary = offset >= 4 && offset % 4 == 0;
            Boolean loaded = loadOutcome(truncated, new UntilEofComposite(),
                    "UntilEofComposite truncated at offset " + offset + " of " + valid.length);
            if (onElementBoundary) {
                Assert.assertTrue(loaded,
                        "UntilEofComposite truncated at offset " + offset + " (an element"
                                + " boundary): the until-EOF container must treat it as the"
                                + " normal end of the stream and load successfully");
            } else {
                Assert.assertFalse(loaded,
                        "UntilEofComposite truncated at offset " + offset + " (in the middle"
                                + " of an element): the load must fail with the checked"
                                + " FieldReadException");
            }
        }
    }

    // ------------------------------------------------------------------
    // Random and randomly corrupted inputs
    // ------------------------------------------------------------------

    /**
     * Purely random inputs of random lengths against every fuzz structure: the load must
     * terminate and end in a managed outcome (success or {@code FieldReadException}) —
     * no unchecked exception, no {@code Error}.
     */
    @Test(timeOut = 120000)
    public void testRandomInputsEndInManagedOutcome() throws Exception {
        Random random = new Random(FUZZ_SEED);
        List<Object> prototypes = fuzzPrototypes();
        for (int i = 0; i < RANDOM_INPUTS_PER_STRUCT; i++) {
            byte[] input = new byte[random.nextInt(65)];
            random.nextBytes(input);
            for (Object prototype : prototypes) {
                loadOutcome(input, prototype,
                        "random input #" + i + " (" + input.length + " bytes, seed "
                                + FUZZ_SEED + ") against " + prototype.getClass().getSimpleName());
            }
        }
    }

    /**
     * Valid dumps corrupted at random (byte flips, truncation to a random prefix, a
     * random tail appended): the load must terminate and end in a managed outcome. Byte
     * flips explore inputs a pure truncation never reaches — corrupted counters, sizes
     * and prefixes inside an otherwise well-formed record.
     */
    @Test(timeOut = 120000)
    public void testCorruptedValidStreamsEndInManagedOutcome() throws Exception {
        Random random = new Random(FUZZ_SEED ^ 0x5DEECE66DL);
        for (Object prototype : fuzzPrototypes()) {
            byte[] valid = dump(prototype);
            for (int i = 0; i < CORRUPTIONS_PER_STRUCT; i++) {
                byte[] corrupted = corrupt(valid, random);
                loadOutcome(corrupted, newPrototype(prototype),
                        "corruption #" + i + " of " + prototype.getClass().getSimpleName()
                                + " (" + corrupted.length + " bytes from " + valid.length
                                + ", seed " + FUZZ_SEED + ")");
            }
        }
    }

    // ------------------------------------------------------------------
    // The managed-outcome property
    // ------------------------------------------------------------------

    /**
     * Loads {@code data} into {@code target} and enforces the global robustness property
     * of the public load API (issue 33): the only legal outcomes are a successful load
     * and the declared checked {@code FieldReadException}. Any other throwable — an
     * unchecked exception or an {@code Error} such as {@code StackOverflowError} — is a
     * defect and fails the test with the offending input described in {@code context}.
     *
     * @return {@code true} when the load succeeded, {@code false} when it failed with
     *         the checked {@code FieldReadException}
     */
    private static boolean loadOutcome(byte[] data, Object target, String context) throws Exception {
        try {
            new InputStreamLoader(new ByteArrayInputStream(data), target).load();
            return true;
        } catch (FieldReadException expected) {
            // the declared checked failure: the only legal error outcome
            return false;
        } catch (Throwable t) {
            throw new AssertionError(context + ": the load leaked the unchecked "
                    + t.getClass().getName() + " instead of ending in a managed outcome"
                    + " (success or the checked FieldReadException)", t);
        }
    }

    /**
     * One random mutation of a valid dump: flip 1-4 random bytes, truncate to a random
     * prefix, append a random tail, or a combination of truncation and flips. The mutated
     * length never exceeds the valid length plus 8 bytes, so the fuzz stays bounded.
     */
    private static byte[] corrupt(byte[] valid, Random random) {
        byte[] corrupted = valid.clone();
        int flips = 1 + random.nextInt(4);
        for (int i = 0; i < flips; i++) {
            if (corrupted.length == 0) {
                break;
            }
            corrupted[random.nextInt(corrupted.length)] = (byte) random.nextInt(256);
        }
        switch (random.nextInt(3)) {
            case 0:
                // truncate to a random prefix (possibly the full length)
                corrupted = Arrays.copyOf(corrupted, random.nextInt(corrupted.length + 1));
                break;
            case 1:
                // append a random tail of 0-8 bytes
                byte[] tail = new byte[random.nextInt(9)];
                random.nextBytes(tail);
                corrupted = concat(corrupted, tail);
                break;
            default:
                // flips only
                break;
        }
        return corrupted;
    }

    private static List<Object> fuzzPrototypes() {
        return List.of(new SizedComposite(), new UntilEofComposite(), new FuzzComposite());
    }

    private static Object newPrototype(Object prototype) {
        try {
            return prototype.getClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] dump(Object obj) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        new OutputStreamBuilder(bos).dump(obj);
        return bos.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] result = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }

    // ------------------------------------------------------------------
    // Fuzz structures: bounded-size fields only, so random input can not
    // request an unbounded allocation
    // ------------------------------------------------------------------

    /**
     * A fully sized record: a byte-counter list, a fixed-size array, a fixed-size string,
     * a padded long and a little-endian trailer. Every field width is bounded, so a
     * random or truncated stream can never request an unbounded allocation.
     */
    public static class SizedComposite {
        @FieldOrder(index = 1)
        private byte counter = 3;

        @FieldOrder(index = 2)
        @ContainerSize(fieldName = "counter")
        private List<Integer> numbers = new ArrayList<>(List.of(1, -2, 3));

        @FieldOrder(index = 3)
        @ContainerSize(2)
        private short[] pairs = {0x0102, -3};

        @FieldOrder(index = 4)
        @ContainerSize(3)
        private String tag = "abc";

        @FieldOrder(index = 5)
        @SkipBytes(2)
        private long big = 0x0102030405060708L;

        @FieldOrder(index = 6)
        @LittleEndian
        private int trailer = 0x0A0B0C0D;

        public byte getCounter() {
            return counter;
        }

        public void setCounter(byte counter) {
            this.counter = counter;
        }

        public List<Integer> getNumbers() {
            return numbers;
        }

        public void setNumbers(List<Integer> numbers) {
            this.numbers = numbers;
        }

        public short[] getPairs() {
            return pairs;
        }

        public void setPairs(short[] pairs) {
            this.pairs = pairs;
        }

        public String getTag() {
            return tag;
        }

        public void setTag(String tag) {
            this.tag = tag;
        }

        public long getBig() {
            return big;
        }

        public void setBig(long big) {
            this.big = big;
        }

        public int getTrailer() {
            return trailer;
        }

        public void setTrailer(int trailer) {
            this.trailer = trailer;
        }
    }

    /**
     * A record whose only variable-size part is an until-EOF little-endian int array
     * after a 4-byte header: every unit on the wire is exactly 4 bytes, so the legal
     * truncation points are easy to enumerate in the test.
     */
    public static class UntilEofComposite {
        @FieldOrder(index = 1)
        private int header = 0x11223344;

        @FieldOrder(index = 2)
        @ContainerSize(untilEof = true)
        @LittleEndian
        private int[] values = {1, -2, 3};

        public int getHeader() {
            return header;
        }

        public void setHeader(int header) {
            this.header = header;
        }

        public int[] getValues() {
            return values;
        }

        public void setValues(int[] values) {
            this.values = values;
        }
    }

    /**
     * A record mixing the remaining field kinds the fuzz must exercise: a little-endian
     * scalar, a terminated string (the terminator may or may not occur in random input)
     * and an until-EOF map with numeric keys and values.
     */
    public static class FuzzComposite {
        @FieldOrder(index = 1)
        @LittleEndian
        private short s = 0x0102;

        @FieldOrder(index = 2)
        @StringTerminator('#')
        private String text = "ab";

        @FieldOrder(index = 3)
        @ContainerSize(untilEof = true)
        private Map<Integer, Integer> map = new HashMap<>(Map.of(7, -8));

        public short getS() {
            return s;
        }

        public void setS(short s) {
            this.s = s;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public Map<Integer, Integer> getMap() {
            return map;
        }

        public void setMap(Map<Integer, Integer> map) {
            this.map = map;
        }
    }
}
