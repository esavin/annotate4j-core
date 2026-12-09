package annotate4j.core.bin.utils;

import java.util.concurrent.atomic.LongAdder;

/**
 * Counters of the ordered-field hot path of the loader and the dumper (loader performance
 * plan, stage A).
 *
 * <p>Seam of the red tests of task A.1: at this commit the counters are incremented by the
 * uncached walk of {@code FieldsBuilder.buildFieldsBelow}, which runs once per nested
 * object of a load; the cache that makes them stop growing (task A.2) is not here yet.
 * The counters are package-private, static, thread-safe and always on: the tests and the
 * audit of the plan read them, and nothing in the library ever resets them.
 *
 * @author Eugene Savin
 */
public final class MemberCache {

    /** Ordered field arrays computed: one increment per walk of a class that examines declared fields. */
    static final LongAdder fieldsComputed = new LongAdder();
    /** Declared fields examined while computing them: one increment per declared field of the walked class. */
    static final LongAdder declaredFieldsExamined = new LongAdder();
    /** Of those, the declared fields that carry no {@code @FieldOrder}. */
    static final LongAdder unorderedFieldsExamined = new LongAdder();

    private MemberCache() {
    }

    /**
     * Sets the three counters back to zero. For tests and audits only.
     */
    static void resetCounters() {
        fieldsComputed.reset();
        declaredFieldsExamined.reset();
        unorderedFieldsExamined.reset();
    }
}
