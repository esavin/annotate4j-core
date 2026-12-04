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
 * from another field of the structure, the counter field. A negative counter value in the
 * range -1 to -255 is the sign-extended form of an unsigned byte counter and is first
 * reinterpreted as unsigned ({@code raw & 0xFF}, so -56 becomes 200); {@link #corrector()}
 * is added after this reinterpretation, and a negative total fails the load with a
 * {@code FieldReadException} (issue 05);</li>
 * <li>{@link #untilEof()} — the container is read until the end of the stream: an end of
 * stream exactly between two elements terminates the container normally, while an end of
 * stream in the middle of an element fails the load with a truncated-stream
 * {@code FieldReadException} naming the field (issue 14).</li>
 * </ul>
 * A container field without this annotation is a configuration error: the validator rejects
 * the structure ({@code MissingContainerSizeException}) and the loader fails fast with a
 * {@code FieldReadException}. {@code untilEof} can not be combined with {@code value()} or
 * {@code fieldName()}, and is not supported for {@code String} fields (a string needs a
 * terminator or a fixed size).
 *
 * @author Eugene Savin
 */

@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD})
public @interface ContainerSize {

    /**
     * The name of the field that contains the container size (the counter field). The
     * counter must be numeric: {@code byte}, {@code short}, {@code int}, {@code long} or a
     * {@code Number} subclass; a counter value in the byte range is read as unsigned (see
     * the class Javadoc). When the structure declares no such field, a JavaBean getter with
     * this name is used instead.
     *
     * @return field name
     */
    String fieldName() default "";

    /**
     * Added to the counter value after the unsigned-byte reinterpretation (see the class
     * Javadoc); use a negative corrector for "counter minus N" sizes.
     *
     * @return the correction added to the counter value
     */
    long corrector() default 0;

    /**
     * A fixed number of elements; the default -1 means "not set", so the size comes from
     * {@link #fieldName()} or {@link #untilEof()} instead.
     *
     * @return the fixed number of elements, or -1 when not set
     */
    long value() default -1;

    /**
     * Read the container until the end of the stream instead of using a fixed or
     * counter-based size. Can not be combined with {@link #value()} or {@link #fieldName()}.
     *
     * @return true when the container is read until end of stream
     */
    boolean untilEof() default false;

}
