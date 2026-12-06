package annotate4j.core.bin.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares how many elements a container field — {@code java.util.List}, {@code java.util.Map}
 * or an array — holds, so the loader knows how many elements to read. The size comes from
 * exactly one of three sources:
 * <ul>
 * <li>{@link #value()} — a fixed number of elements (for a {@code String} field: the fixed
 * byte length of the value);</li>
 * <li>{@link #fieldName()} (plus the optional {@link #corrector()}) — the number is taken
 * from another field of the structure, the counter field. A negative counter value is
 * the sign-extended form of an unsigned counter and is read with the width of the type
 * of the counter: a {@code byte}/{@code Byte} counter as an unsigned byte
 * ({@code raw & 0xFF}, so -56 becomes 200), a {@code short}/{@code Short} counter as an
 * unsigned short ({@code raw & 0xFFFF}, so -25536 becomes 40000). A negative counter of
 * any other numeric type ({@code int}, {@code long}, ...) is not reinterpreted and fails
 * as a negative size. {@link #corrector()} is added after this reinterpretation, and a
 * negative total fails the load with a {@code FieldReadException} (issue 05), as does a
 * counter + corrector sum that overflows a {@code long} (issue 17);</li>
 * <li>{@link #untilEof()} — the container is read until the end of the stream: an end of
 * stream exactly between two elements terminates the container normally, while an end of
 * stream in the middle of an element fails the load with a truncated-stream
 * {@code FieldReadException} naming the field (issue 14).</li>
 * </ul>
 * A container field without this annotation is a configuration error: the validator rejects
 * the structure ({@code MissingContainerSizeException}) and the loader fails fast with a
 * {@code FieldReadException}. The three size sources are mutually exclusive, and
 * {@code corrector()} is only allowed in the counter-based mode (with {@code fieldName()});
 * a contradictory declaration is rejected by the validator and fails the load/dump fast
 * (issue 16). {@code untilEof} is not supported for {@code String} fields (a string needs a
 * terminator or a fixed size), and a {@code String} field can not combine
 * {@code ContainerSize} with {@code StringTerminator}: the validator rejects the pair.
 * An annotation that names none of the three sources - every member left at its default -
 * is a configuration error as well.
 *
 * @author Eugene Savin
 */

@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD})
public @interface ContainerSize {

    /**
     * The name of the field that contains the container size (the counter field). The
     * counter must be numeric: {@code byte}, {@code short}, {@code int}, {@code long} or a
     * {@code Number} subclass; a negative {@code byte} or {@code short} counter is read as
     * an unsigned value of the width of its type (see the class Javadoc). When the
     * structure declares no such field, a JavaBean getter with
     * this name is used instead.
     *
     * @return field name
     */
    String fieldName() default "";

    /**
     * Added to the counter value after its unsigned reinterpretation (see the class
     * Javadoc); use a negative corrector for "counter minus N" sizes. Only allowed in the
     * counter-based mode (with {@link #fieldName()}): a non-zero corrector combined with a
     * fixed {@link #value()} or with {@link #untilEof()} is a configuration error
     * (issue 16).
     *
     * @return the correction added to the counter value
     */
    long corrector() default 0;

    /**
     * A fixed number of elements; every value of 0 or greater — including zero, an empty
     * container — is a valid fixed size. The default -1 means "not set", so the size comes
     * from {@link #fieldName()} or {@link #untilEof()} instead; a value below -1 is a
     * configuration error (issue 16). Can not be combined with {@link #fieldName()} or a
     * non-zero {@link #corrector()}.
     *
     * @return the fixed number of elements, or -1 when not set
     */
    long value() default -1;

    /**
     * Read the container until the end of the stream instead of using a fixed or
     * counter-based size. Can not be combined with {@link #value()} or {@link #fieldName()}.
     * The container must be the last thing the structure reads from the stream - the ordered
     * field with the greatest index of its class, with nothing read after the structure
     * itself - otherwise the fields that follow can never be read; the validator rejects a
     * misplaced until-EOF container.
     *
     * @return true when the container is read until end of stream
     */
    boolean untilEof() default false;

}
