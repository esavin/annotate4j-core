package annotate4j.core.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Specify postfix for field. This postfix will be written after the field when this field is dumped
 * <p/>
 *
 * <p>Round-trip contract (issue 30): the literal is encoded as ISO-8859-1 and written by
 * the dumper after a {@code String} value (after its terminator, when one is active), a
 * nested object and every container element (list element, map key and value, array
 * element); the loader consumes and verifies the same bytes at the same positions, so
 * {@code load(dump(x))} reproduces {@code x}, and a stream whose literal bytes do not
 * match fails with a {@code FieldReadException}. On numeric scalar fields and primitive
 * numeric arrays the annotation is inert: neither the dumper nor the loader processes it
 * there.
 *
 * @author Eugene Savin
 */

@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD})
public @interface FieldPostfix {

    public String value();

    /**
     * Do not process <code>FieldPostfix.value</code> if the field value is null.
     *
     * <p>Inert since the issue-12 null contract: null has no stream representation, so a
     * null field value is rejected with a {@code FieldWriteException} before any prefix,
     * postfix or value byte is written, and this flag no longer changes the output. It is
     * kept for API compatibility.
     *
     * @return
     */
    public boolean skipIfFieldNull() default true;
}
