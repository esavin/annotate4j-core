package annotate4j.core.validation;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.ContainerSize;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.ReflectionHelper;
import annotate4j.core.validation.exceptions.MisplacedUntilEofException;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rejects {@code @ContainerSize(untilEof = true)} containers that can not be the last thing
 * an instance reads from the stream. An until-EOF container has no size: it consumes
 * everything up to the end of the stream. So whatever is read after it always fails with an
 * unexpected end of stream, and {@code load(dump(x))} can never succeed - although every
 * other validator used to accept such a structure, because each of them looks at one field
 * or one class at a time and the problem lies in the placement:
 * <ul>
 * <li>an until-EOF container that is not the ordered field with the greatest
 * {@code FieldOrder.index()} of its class hierarchy: the fields after it are never
 * read;</li>
 * <li>the same through a class switch: a {@code HasSubclass} structure ending with an
 * until-EOF container whose subclasses declare ordered fields of their own;</li>
 * <li>an until-EOF container inside a nested structure that is not itself the last field
 * of its parent, or inside a container element type: it would swallow the fields of the
 * parent, of the grandparent, ... up to the root.</li>
 * </ul>
 * A nested structure ending with an until-EOF container is legal when it is the last field
 * of its parent, which is the last field of its own parent, and so on up to the validated
 * root class - the chain of "last" fields is what makes it the last thing on the stream.
 *
 * <p>All mutable state lives in a per-call {@link Run}, so a validator instance can be
 * reused - sequentially or in parallel - and a failed validation does not pollute the next
 * one.
 *
 * @author Eugene Savin
 */
public class UntilEofPlacementValidator implements Validator {

    @Override
    public void validate(Class clazz) throws ValidationException {
        new Run().checkMisplaced(clazz, new HashSet<Class<?>>());
    }

    /**
     * The state of a single top-level {@link #validate(Class)} call.
     */
    private static final class Run {

        /** Memo of {@link #reachesEof(Class)}: a class and whether an until-EOF container is reachable from it. */
        private final Map<Class<?>, Boolean> reachesEofMemo = new HashMap<Class<?>, Boolean>();
        /** The classes whose {@link #reachesEof(Class)} computation is on the call stack. */
        private final Set<Class<?>> inProgress = new HashSet<Class<?>>();
        /**
         * How many recursion cycles were cut so far. A cycle cut yields a provisional
         * {@code false}; a frame that had a cut below it does not memoize a {@code false}
         * result, because the cut edge could have changed it.
         */
        private int cycleCuts;

        /**
         * Checks the placement of every until-EOF container declared by {@code node} and by
         * the nested structures that end it, and recurses into the {@code HasSubclass}
         * subclasses.
         */
        private void checkMisplaced(Class<?> node, Set<Class<?>> visited) throws ValidationException {
            if (!isStructure(node) || !visited.add(node)) {
                return;
            }
            Field[] fields = orderedFields(node);
            for (int i = 0; i < fields.length; i++) {
                Field field = fields[i];
                boolean last = i == fields.length - 1;
                if (isUntilEof(field)) {
                    if (!last) {
                        throw new MisplacedUntilEofException(node, field, "it is followed by the ordered field '"
                                + fields[i + 1].getName() + "' of the same structure, which is never read");
                    }
                    if (continuationReadsFields(node, new HashSet<Class<?>>())) {
                        throw new MisplacedUntilEofException(node, field, "a subclass selected after this"
                                + " structure is read (HasSubclass) declares ordered fields of its own,"
                                + " which are never read");
                    }
                }
                for (TypeGraphWalker.Node nested : TypeGraphWalker.nestedTypes(field)) {
                    if (!isStructure(nested.getType())) {
                        continue;
                    }
                    if (last && nested.getEdgeKind() == TypeGraphWalker.EdgeKind.STRUCTURE) {
                        // the nested structure is the last field of this one: its own
                        // placement decides, exactly as if it were the root
                        checkMisplaced(nested.getType(), visited);
                    } else if (reachesEof(nested.getType())) {
                        // a container element type, or a nested structure followed by
                        // other fields: an until-EOF container anywhere below it swallows
                        // everything that is read after this field
                        throw new MisplacedUntilEofException(node, field, "the nested structure "
                                + nested.getType().getName() + " reached through it contains an"
                                + " until-EOF container, which would consume the rest of the stream"
                                + (last ? "" : " before the field '" + fields[i + 1].getName()
                                        + "' of this structure is read"));
                    }
                }
            }
            for (Class<?> subclass : TypeGraphWalker.subclassesOf(node)) {
                checkMisplaced(subclass, visited);
            }
        }

        /**
         * True when loading an instance of {@code type} may read the stream to its end:
         * the hierarchy of {@code type} declares an until-EOF container, or a nested
         * structure type reachable from it does.
         */
        private boolean reachesEof(Class<?> type) throws ValidationException {
            if (!isStructure(type)) {
                return false;
            }
            Boolean known = reachesEofMemo.get(type);
            if (known != null) {
                return known;
            }
            if (!inProgress.add(type)) {
                // a cycle in the type graph: the provisional answer is false; the frame of
                // this class processes its own fields anyway, so an until-EOF container
                // that exists is still found there
                cycleCuts++;
                return false;
            }
            int cutsBefore = cycleCuts;
            boolean result = false;
            search:
            for (Field field : orderedFields(type)) {
                if (isUntilEof(field)) {
                    result = true;
                    break;
                }
                for (TypeGraphWalker.Node nested : TypeGraphWalker.nestedTypes(field)) {
                    if (reachesEof(nested.getType())) {
                        result = true;
                        break search;
                    }
                }
            }
            inProgress.remove(type);
            if (result || cycleCuts == cutsBefore) {
                // a "true" is always final; a "false" is memoized only when no cycle was
                // cut below, since a cut may have hidden a reachable until-EOF container
                reachesEofMemo.put(type, result);
            }
            return result;
        }

        /**
         * True when the class switch of {@code node} reads at least one field after the
         * hierarchy of {@code node}: a listed subclass declares ordered fields of its own,
         * or is switchable itself and its continuation does.
         */
        private boolean continuationReadsFields(Class<?> node, Set<Class<?>> visited) throws ValidationException {
            if (!visited.add(node) || !ReflectionHelper.isDirectImplementsOrExtends(node, HasSubclass.class)) {
                return false;
            }
            for (Class<?> subclass : TypeGraphWalker.subclassesOf(node)) {
                if (declaresOrderedFieldsBelow(subclass, node) || continuationReadsFields(subclass, visited)) {
                    return true;
                }
            }
            return false;
        }

        /** True when {@code type} or a superclass of it below {@code boundary} declares an ordered field. */
        private static boolean declaresOrderedFieldsBelow(Class<?> type, Class<?> boundary) {
            for (Class<?> k = type; k != null && k != boundary; k = k.getSuperclass()) {
                if (declaresOrderedFields(k)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean declaresOrderedFields(Class<?> type) {
            for (Field field : type.getDeclaredFields()) {
                if (AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class) != null) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isUntilEof(Field field) throws UnsupportedTypeException {
            ContainerSize containerSize = AnnotationHelper.getAnnotationOrNull(field, ContainerSize.class);
            return containerSize != null && containerSize.untilEof();
        }

        /** The ordered fields of the whole hierarchy of {@code type}, in {@code FieldOrder} sequence. */
        private static Field[] orderedFields(Class<?> type) throws UnsupportedTypeException {
            List<Field> fields = new ArrayList<Field>();
            for (Class<?> k = type; k != null && k != Object.class; k = k.getSuperclass()) {
                for (Field field : k.getDeclaredFields()) {
                    if (AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class) != null) {
                        fields.add(field);
                    }
                }
            }
            fields.sort(Comparator.comparingInt(f -> f.getAnnotation(FieldOrder.class).index()));
            return fields.toArray(new Field[0]);
        }

        /**
         * True for a class that can declare ordered fields: everything but primitives,
         * arrays, interfaces and the system types the loader reads itself.
         */
        private static boolean isStructure(Class<?> type) {
            return !type.isPrimitive() && !type.isArray() && !type.isInterface() && type != Object.class
                    && type != String.class && type != Byte.class && type != Short.class
                    && type != Integer.class && type != Long.class;
        }
    }
}
