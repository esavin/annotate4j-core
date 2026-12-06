package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.ContainerSize;

/**
 * The single source of the {@code @ContainerSize} declaration rules (issue 16), shared by
 * the loader ({@code GenericLoader}), the dumper ({@code OutputStreamBuilder}) and the
 * validator ({@code ContainerValidator}), so a declaration is interpreted identically on
 * every path. The unsigned reading of a counter value
 * ({@link #unsignedCounterValue(long, Number)}) is shared by the loader and the dumper
 * here as well, for the counters of {@code @ContainerSize} and {@code @SkipBytes} alike.
 *
 * <p>The mode is resolved by the fact a size source is set, never by the numeric value
 * alone: {@code value() == -1} is the reserved "not set" marker (the size comes from
 * {@code fieldName()} or {@code untilEof()}), every {@code value() >= 0} — including zero —
 * is a valid fixed size, and a {@code value() < -1} is a configuration error. The three
 * sources — fixed {@code value()}, counter {@code fieldName()} and {@code untilEof()} — are
 * mutually exclusive, and {@code corrector()} is only allowed in the counter-based mode
 * (with {@code fieldName()}), where it is added to the counter value. Exactly one of the
 * three sources must be set: an annotation that names none of them ({@code value() == -1},
 * an empty {@code fieldName()} and {@code untilEof() == false}) is a configuration error
 * too.
 *
 * @author Eugene Savin
 */
public final class ContainerSizeHelper {

    private ContainerSizeHelper() {
    }

    /**
     * The ways a {@code @ContainerSize} declaration can be contradictory or invalid.
     */
    public enum DeclarationProblem {
        /**
         * The declaration is consistent.
         */
        NONE,
        /**
         * {@code untilEof()} combined with {@code value()}, {@code fieldName()} or
         * {@code corrector()}: an until-EOF container has no fixed or counter-based size.
         */
        UNTIL_EOF_COMBINATION,
        /**
         * A fixed size ({@code value() != -1}, including zero and invalid negative values)
         * combined with a counter {@code fieldName()}: exactly one size source may be
         * declared.
         */
        FIXED_AND_COUNTER,
        /**
         * {@code value() < -1}: neither a valid fixed size nor the reserved "not set"
         * marker.
         */
        NEGATIVE_FIXED_SIZE,
        /**
         * {@code corrector() != 0} combined with a fixed {@code value()}: the corrector
         * applies only to the counter-based mode.
         */
        MISPLACED_CORRECTOR,
        /**
         * No size source at all: {@code value() == -1}, {@code fieldName()} is empty and
         * {@code untilEof()} is false. The annotation says the container is sized, but not
         * by what.
         */
        NO_SIZE_SOURCE
    }

    /**
     * Checks the {@code @ContainerSize} declaration of a single field against the
     * declaration rules and returns the first problem found, or
     * {@link DeclarationProblem#NONE}. The check is purely declarative — it does not look
     * at the counter field value or the container content.
     */
    public static DeclarationProblem checkDeclaration(ContainerSize cs) {
        if (cs.untilEof()) {
            if (cs.value() != -1 || !cs.fieldName().isEmpty() || cs.corrector() != 0) {
                return DeclarationProblem.UNTIL_EOF_COMBINATION;
            }
            return DeclarationProblem.NONE;
        }
        if (cs.value() == -1 && cs.fieldName().isEmpty()) {
            return DeclarationProblem.NO_SIZE_SOURCE;
        }
        if (cs.value() != -1 && !cs.fieldName().isEmpty()) {
            return DeclarationProblem.FIXED_AND_COUNTER;
        }
        if (cs.value() < -1) {
            return DeclarationProblem.NEGATIVE_FIXED_SIZE;
        }
        if (cs.value() != -1 && cs.corrector() != 0) {
            return DeclarationProblem.MISPLACED_CORRECTOR;
        }
        return DeclarationProblem.NONE;
    }

    /**
     * A human-readable description of a declaration problem, used as the message of the
     * runtime {@code FieldReadException} / {@code FieldWriteException} so both report the
     * same wording for the same problem. Must not be called with
     * {@link DeclarationProblem#NONE}.
     */
    public static String describeProblem(DeclarationProblem problem, ContainerSize cs,
                                         String fieldName, String className) {
        switch (problem) {
            case UNTIL_EOF_COMBINATION:
                return "@ContainerSize(untilEof = true) on field " + fieldName + " in class " + className
                        + " can not be combined with value(), fieldName() or corrector()";
            case FIXED_AND_COUNTER:
                return "Container field " + fieldName + " in class " + className
                        + " declares both a fixed size value()=" + cs.value() + " and a counter field"
                        + " fieldName()='" + cs.fieldName() + "': exactly one size source must be declared";
            case NEGATIVE_FIXED_SIZE:
                return "Container field " + fieldName + " in class " + className
                        + " declares an invalid fixed size value()=" + cs.value()
                        + ": the fixed size must be 0 or greater (-1 is the reserved 'not set' marker"
                        + " that selects the counter-based fieldName() or untilEof() mode)";
            case MISPLACED_CORRECTOR:
                return "Container field " + fieldName + " in class " + className
                        + " declares corrector()=" + cs.corrector() + " together with the fixed size value()="
                        + cs.value() + ": the corrector applies only to the counter-based mode"
                        + " (@ContainerSize(fieldName = ...))";
            case NO_SIZE_SOURCE:
                return "@ContainerSize on field " + fieldName + " in class " + className
                        + " declares no size source: set value() (a fixed size), fieldName()"
                        + " (a counter field) or untilEof = true";
            default:
                throw new IllegalArgumentException("No description for " + problem);
        }
    }

    /**
     * Reads the raw value of a counter — of {@code @ContainerSize(fieldName = ...)} or of
     * {@code @SkipBytes(fieldName = ...)} — as an unsigned number of the width of the
     * counter's type; the one rule for the loader and the dumper, so the two sides can
     * never disagree on a counter value. The type is that of the value the counter getter
     * returns: a getter declared {@code byte}/{@code Byte} returns a {@link Byte}, one
     * declared {@code short}/{@code Short} a {@link Short}.
     * <ul>
     * <li>a {@link Byte} counter holds a u1: a negative value is the sign-extended form of
     * an unsigned value in 128..255 and is read as {@code raw & 0xFF} (-56 becomes
     * 200);</li>
     * <li>a {@link Short} counter holds a u2: a negative value is the sign-extended form of
     * an unsigned value in 32768..65535 and is read as {@code raw & 0xFFFF} (-25536 becomes
     * 40000);</li>
     * <li>a counter of any other numeric type ({@code Integer}, {@code Long}, ...) is not
     * reinterpreted: its value is returned unchanged, so a negative one stays negative and
     * is rejected by the caller as such.</li>
     * </ul>
     * A non-negative value is returned as is for every type. Previously the value alone
     * decided: every negative counter in the range -255..-1 was read as an unsigned byte
     * whatever its type, so a {@code Short} counter in that range was read with 8 bits
     * instead of 16, and a negative {@code Integer}/{@code Long} counter in it was
     * silently accepted as a small unsigned count.
     *
     * @param raw     the counter value as a {@code long}
     * @param counter the counter value itself, whose type gives the width
     * @return the counter as an unsigned number of the width of its type; {@code raw}
     *         itself when it is not negative, or when its type is wider than
     *         {@code short}
     */
    public static long unsignedCounterValue(long raw, Number counter) {
        if (raw >= 0) {
            return raw;
        }
        if (counter instanceof Byte) {
            return raw & 0xFFL;
        }
        if (counter instanceof Short) {
            return raw & 0xFFFFL;
        }
        return raw;
    }
}
