package annotate4j.core.validation;

import annotate4j.core.validation.exceptions.ValidationException;

/**
 * Validator provides mechanism to ensure that the validated class has a proper structure:
 * <ul>
 * <li>
 * </li>
 * </ul>
 *
 * @author Eugene Savin
 */
public interface Validator {

    public void validate(Class clazz) throws ValidationException;

    /**
     * Validates the structure for loading: everything {@link #validate(Class)} checks,
     * plus the load-only requirement that every nested type the loader would instantiate
     * — a nested structure field, a {@code List}/{@code Map} entry, an array component —
     * is a concrete class with an accessible no-arg constructor (issue 21). The default
     * implementation delegates to {@link #validate(Class)}.
     */
    default void validateForLoad(Class clazz) throws ValidationException {
        validate(clazz);
    }

    /**
     * Validates the structure for dumping. The dumper writes from an existing instance
     * and never instantiates nested types, so dump validation does not require no-arg
     * constructors (issue 21). The default implementation delegates to
     * {@link #validate(Class)}.
     */
    default void validateForDump(Class clazz) throws ValidationException {
        validate(clazz);
    }

}
