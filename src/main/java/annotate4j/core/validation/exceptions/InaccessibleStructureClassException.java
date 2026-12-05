package annotate4j.core.validation.exceptions;

/**
 * Raised when a structure class that declares {@code FieldOrder} fields is not public.
 * The loader and the dumper invoke the getters and setters of a structure through
 * reflection from the library package ({@code annotate4j.core.bin.loader} and
 * {@code annotate4j.core.bin.dump}); for a non-public class the JVM rejects the invocation
 * with an {@code IllegalAccessException} no matter how public the accessors themselves are,
 * so the structure can be neither loaded nor dumped.
 *
 * <p>Before this check the validator accepted such a class as the validated ROOT (load and
 * dump validation alike) and as a nested type under dump validation, and the failure
 * surfaced only at load/dump time. Under load validation a non-public nested class was
 * already reported as a {@link ValidationIllegalAccessException} (the loader can not
 * instantiate it), which is why this exception extends that class: existing
 * {@code catch (ValidationIllegalAccessException)} blocks keep working.
 *
 * @author Eugene Savin
 */
public class InaccessibleStructureClassException extends ValidationIllegalAccessException {

    private static final long serialVersionUID = 1L;

    public InaccessibleStructureClassException(Class clazz) {
        super(clazz, new IllegalAccessException("the structure class is not public"));
    }

    @Override
    public String getMessage() {
        return "Class " + getClazz().getName() + " declares @FieldOrder fields but is not public:"
                + " the loader and the dumper invoke the getters and setters of a structure"
                + " through reflection from the library package, which the JVM rejects with an"
                + " IllegalAccessException for a non-public class; make the structure class (and"
                + " every superclass of it that declares ordered fields) public";
    }
}
