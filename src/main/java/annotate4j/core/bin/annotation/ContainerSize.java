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
 * from another field of the structure, the counter field;</li>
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
     * The name of field contains container size. This field should be integer or long type.
     *
     * @return field name
     */
    String fieldName() default "";

    long corrector() default 0;

    long value() default -1;

    /**
     * Read the container until the end of the stream instead of using a fixed or
     * counter-based size. Can not be combined with {@link #value()} or {@link #fieldName()}.
     *
     * @return true when the container is read until end of stream
     */
    boolean untilEof() default false;

}
