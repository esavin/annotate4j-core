package annotate4j.core.bin.utils;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

/**
 * The single set of generic container type resolution rules (issue 18), shared by the
 * validators ({@code SupportedTypeValidator}, {@code DuplicateFieldOrderIndexValidator},
 * {@code OrderedFieldValidator}) and the runtime ({@code GenericLoader}), so a container
 * field is interpreted identically on the validation and the load path and none of them
 * fails with an unchecked {@code ClassCastException} on a blind
 * {@code (ParameterizedType)} / {@code (Class)} cast.
 *
 * A type argument is resolvable only when it is a direct {@link Class} — that is the
 * explicitly supported form. The resolver deliberately REJECTS every other shape instead
 * of trying to resolve it through generic supertypes: a raw container (no
 * {@link ParameterizedType}), a nested generic such as {@code List<List<String>>} (the
 * argument is itself a {@code ParameterizedType}), a wildcard such as
 * {@code List<? extends Number>} and a type variable such as {@code List<T>} all yield
 * {@code null}, and the caller reports the field with its own exception
 * ({@code UnsupportedTypeException} in a validator, {@code FieldReadException} in the
 * loader) naming the class, the field and the actual unsupported {@code Type}.
 *
 * @author Eugene Savin
 */
public final class GenericTypeResolver {

    private GenericTypeResolver() {
    }

    /**
     * Resolves the {@code argumentIndex}-th actual type argument of the generic type of a
     * container field when the argument is a direct class (the only supported form).
     *
     * @param field         the container field ({@code List}/{@code Map} typed)
     * @param argumentIndex the index of the type argument: 0 is the element type of a
     *                      {@code List} and the key type of a {@code Map}, 1 is the value
     *                      type of a {@code Map}
     * @return the type argument as a {@code Class}, or {@code null} when it can not be
     * resolved: the field type is raw (not a {@link ParameterizedType}), has no argument
     * at {@code argumentIndex}, or the argument is a nested parameterized type, a
     * wildcard or a type variable
     */
    public static Class<?> resolveClassArgument(Field field, int argumentIndex) {
        Type genericType = field.getGenericType();
        if (!(genericType instanceof ParameterizedType)) {
            // a raw container without generic parameters
            return null;
        }
        Type[] arguments = ((ParameterizedType) genericType).getActualTypeArguments();
        if (argumentIndex < 0 || argumentIndex >= arguments.length) {
            return null;
        }
        Type argument = arguments[argumentIndex];
        if (!(argument instanceof Class)) {
            // a nested generic (List<List<String>>), a wildcard (? extends Number) or a
            // type variable (List<T>)
            return null;
        }
        return (Class<?>) argument;
    }
}
