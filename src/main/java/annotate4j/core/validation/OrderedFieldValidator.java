package annotate4j.core.validation;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Implements the Visitor design pattern. Visits all fields annotated with <code>FieldOrder</code> annotation and
 * call for each field <code>internalValidate</code> method.
 * <p>
 * Add your custom validators in <code>internalValidate</code> method.
 * <p>
 * Only {@code FieldOrder}-annotated fields are visited: a field without the annotation
 * takes no part in the binary layout and is never read or written, so its type is not
 * validated at all.
 * <p>
 * The type graph is traversed by the shared {@link TypeGraphWalker} (issue 19): nested
 * structures are visited wherever they appear — as ordinary field types, as {@code List}
 * elements, as {@code Map} keys/values, as array components and as {@code HasSubclass}
 * subclasses — so the per-field accessor and container checks cover every type the
 * loader can reach. Before issue 19 only {@code List} was unwrapped and a nested
 * structure reachable through a {@code Map} or an array was never checked.
 *
 * @author Eugene Savin
 */
public class OrderedFieldValidator implements Validator {

    // the logger used to be named after DuplicateFieldOrderIndexValidator (a copy-paste
    // slip), so the FINE log lines of this validator appeared under another class' name
    private static final Logger log = Logger.getLogger(OrderedFieldValidator.class.getName());

    private final static Set<Class> systemTypes = new HashSet<Class>();

    static {
        systemTypes.add(String.class);
        systemTypes.add(Short.class);
        systemTypes.add(Integer.class);
        systemTypes.add(Byte.class);
        systemTypes.add(Long.class);
    }


    @Override
    public void validate(Class clazz) throws ValidationException {
        new TypeGraphWalker(new TypeGraphWalker.Visitor() {
            @Override
            public boolean visit(Class<?> node) throws ValidationException {
                Field[] fields = node.getDeclaredFields();
                for (Field field : fields) {
                    FieldOrder order = AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class);
                    if (order == null) {
                        // a field without @FieldOrder is never read or written, so nothing
                        // about it is validated - its type is free, like the Object helper
                        // of OrderedFieldValidatorTest
                        continue;
                    }
                    internalValidate(node, field);
                    Class<?> fieldType = field.getType();
                    if (Collection.class.isAssignableFrom(fieldType) && !List.class.equals(fieldType)) {
                        // List is the only supported collection container type, and only with the
                        // exact declared type java.util.List (issue 05): the loader and the dumper
                        // dispatch on List.class, so a concrete implementation (ArrayList,
                        // LinkedList, a user subtype, ...) or any other collection would be
                        // silently read/written as zero bytes.
                        throw new UnsupportedTypeException(node.getName(), field.getName(), fieldType.getName());
                    }
                    if (Map.class.isAssignableFrom(fieldType) && !Map.class.equals(fieldType)) {
                        // same contract for maps (issue 05): only the exact declared type
                        // java.util.Map is supported, not HashMap or any other Map subtype
                        throw new UnsupportedTypeException(node.getName(), field.getName(), fieldType.getName());
                    }
                }
                if (log.isLoggable(Level.FINE)) {
                    log.fine("processed class: " + node.getName());
                }
                // simple types have no ordered fields to check and nothing worth recursing into
                return !systemTypes.contains(node);
            }
        }).walk(clazz);
    }

    private void internalValidate(Class clazz, Field field) throws ValidationException {
        if (!List.class.equals(field.getType()) && !Map.class.equals(field.getType())) {
            // issue 28: a List/Map container field does not require a setter — the loader
            // fills the container returned by the getter in place (append semantics) and
            // never calls a setter for it; a setter is needed only when the getter returns
            // null at load time, which the loader reports with a managed
            // FieldReadException. Every other field type is always stored through a setter.
            new SetterValidator(field).validate(clazz);
        }
        new GetterValidator(field).validate(clazz);
        new ContainerValidator(field).validate(clazz);
    }
}
