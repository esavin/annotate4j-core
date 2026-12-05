package annotate4j.core.bin.utils;

import annotate4j.core.bin.annotation.ContainerSize;

/**
 * The single source of the {@code @ContainerSize} declaration rules (issue 16), shared by
 * the loader ({@code GenericLoader}), the dumper ({@code OutputStreamBuilder}) and the
 * validator ({@code ContainerValidator}), so a declaration is interpreted identically on
 * every path.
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
}
