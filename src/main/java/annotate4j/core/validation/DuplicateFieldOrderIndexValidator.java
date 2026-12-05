package annotate4j.core.validation;

import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.validation.exceptions.DuplicateFieldOrderIndexException;
import annotate4j.core.validation.exceptions.ValidationException;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Rejects two fields of the same class hierarchy sharing a {@code FieldOrder.index()}.
 * The type graph is traversed by the shared {@link TypeGraphWalker} (issue 19), so the
 * check covers nested structures reached through {@code List} elements, {@code Map}
 * keys/values and array components as well — before issue 19 a {@code Map} was never
 * unwrapped and a duplicate index inside a {@code Map} key/value type surfaced only at
 * load time.
 *
 * Each class hierarchy gets its own index scope: a node starts with a copy of its
 * superclass scope (superclass fields are read as part of every instance), while
 * unrelated nested classes — siblings or types reached through container fields — never
 * share indexes. All state is local to a single {@code validate()} call, so a validator
 * instance can be reused and a failed validation does not pollute the next one.
 *
 * @author Eugene Savin
 */
public class DuplicateFieldOrderIndexValidator implements Validator {

    private static Logger log = Logger.getLogger(DuplicateFieldOrderIndexValidator.class.getName());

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
        // one FieldOrder index scope per class hierarchy, keyed by the visited node
        final Map<Class<?>, Set<Integer>> scopes = new HashMap<Class<?>, Set<Integer>>();
        new TypeGraphWalker(new TypeGraphWalker.Visitor() {
            @Override
            public boolean visit(Class<?> node) throws ValidationException {
                // the superclass chain is walked before the node, so its scope is already
                // known; the node starts with a copy of it — superclass fields share the
                // node's index space, while sibling classes stay independent
                Set<Integer> scope = new HashSet<Integer>();
                Set<Integer> superScope = scopes.get(node.getSuperclass());
                if (superScope != null) {
                    scope.addAll(superScope);
                }
                scopes.put(node, scope);
                for (Field field : node.getDeclaredFields()) {
                    FieldOrder order = AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class);
                    if (order != null && !scope.add(order.index())) {
                        throw new DuplicateFieldOrderIndexException(node.getName(), field.getName(), order.index());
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
}
