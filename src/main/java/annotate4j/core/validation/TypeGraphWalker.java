package annotate4j.core.validation;

import annotate4j.core.HasSubclass;
import annotate4j.core.bin.annotation.FieldOrder;
import annotate4j.core.bin.utils.AnnotationHelper;
import annotate4j.core.bin.utils.GenericTypeResolver;
import annotate4j.core.bin.utils.ReflectionHelper;
import annotate4j.core.validation.exceptions.UnsupportedTypeException;
import annotate4j.core.validation.exceptions.ValidationException;
import annotate4j.core.validation.exceptions.ValidationIllegalAccessException;
import annotate4j.core.validation.exceptions.ValidationInstantiationException;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The shared recursive walker over the type graph of a structure (issue 19). Before
 * issue 19 every validator unwrapped container fields on its own and the traversals
 * diverged: {@code SupportedTypeValidator} recursed into {@code Map} key/value and array
 * component types, {@code DuplicateFieldOrderIndexValidator} skipped {@code Map}
 * entirely and {@code OrderedFieldValidator} unwrapped only {@code List} — so a nested
 * structure reachable only through a {@code Map} or an array was never checked for
 * missing accessors or duplicate {@code FieldOrder} indexes and the loader failed later
 * at read time.
 *
 * The walker resolves the nested types of a field through {@link #nestedTypes(Field)}:
 * the component type of an array, the element type of a {@code List}, the key and value
 * types of a {@code Map}, or the declared type of an ordinary field. {@code List}/{@code
 * Map} type arguments are resolved through the shared {@link GenericTypeResolver} rules
 * (issue 18), so a raw, nested, wildcard or type-variable generic is rejected with
 * {@code UnsupportedTypeException} naming the declaring class, the field and the actual
 * unsupported {@code Type}.
 *
 * {@link #walk(Class)} traverses the whole type graph reachable from a root class —
 * field nested types, superclass links and {@code HasSubclass} subclasses — and calls
 * the {@link Visitor} once for every class node. Cycles and shared nested types are
 * guarded by a visited set, so a cyclic type graph never recurses infinitely. Each
 * validator applies its own per-node checks in the visitor; per-node state (such as
 * {@code FieldOrder} index scopes) is keyed by the visited node, and the superclass
 * chain is walked before the node itself so a visitor can derive a node's scope from its
 * superclass.
 *
 * @author Eugene Savin
 */
public final class TypeGraphWalker {

    /**
     * The kind of edge a nested type is reached through: a container edge (a
     * {@code List}/{@code Map}/array element type) provides a base case for the loader's
     * recursion — an empty container terminates it — while a structure edge (the declared
     * type of an ordinary field) is read unconditionally (issue 02).
     */
    public enum EdgeKind {
        /** the declared type of an ordinary (non-container) field — a nested structure */
        STRUCTURE,
        /** the component type of an array, the element type of a {@code List}, or a key/value type of a {@code Map} */
        CONTAINER
    }

    /**
     * A nested type of a field with the edge kind it is reached through.
     */
    public static final class Node {
        private final Class<?> type;
        private final EdgeKind edgeKind;

        private Node(Class<?> type, EdgeKind edgeKind) {
            this.type = type;
            this.edgeKind = edgeKind;
        }

        public Class<?> getType() {
            return type;
        }

        public EdgeKind getEdgeKind() {
            return edgeKind;
        }
    }

    /**
     * The per-node checks a validator applies during the walk.
     */
    public interface Visitor {
        /**
         * Called once for every class node reachable from the root, after the node's
         * superclass chain has been walked (so per-hierarchy state can be derived from
         * the superclass).
         *
         * @param node the class being visited
         * @return {@code true} to walk the node's nested types and {@code HasSubclass}
         * subclasses, {@code false} to prune the traversal below this node
         * @throws ValidationException when the node's own checks fail
         */
        boolean visit(Class<?> node) throws ValidationException;
    }

    private final Visitor visitor;

    public TypeGraphWalker(Visitor visitor) {
        this.visitor = visitor;
    }

    /**
     * Walks the type graph reachable from {@code root} — the declared field types
     * (unwrapping containers through {@link #nestedTypes(Field)}), the superclass chain
     * and the {@code HasSubclass} subclasses — calling the visitor once per class node.
     * A visited set guards against cycles and shared nested types.
     *
     * <p>Only the {@code FieldOrder}-annotated fields of a node are unwrapped and walked:
     * they are the fields the loader reads and the dumper writes
     * ({@code FieldsBuilder.buildFields}). Any other field (a helper, static or transient
     * field) is not part of the validated type graph and is skipped entirely.
     */
    public void walk(Class<?> root) throws ValidationException {
        walk(root, new HashSet<Class<?>>());
    }

    private void walk(Class<?> node, Set<Class<?>> visited) throws ValidationException {
        if (node.isArray()) {
            // an array class has no fields of its own; its content is the component type
            walk(node.getComponentType(), visited);
            return;
        }
        if (!visited.add(node)) {
            // already visited: a cycle in the type graph or a nested type shared by
            // several fields — never recurse twice
            return;
        }
        Class<?> superClass = node.getSuperclass();
        if (superClass != null && !superClass.equals(Object.class)) {
            walk(superClass, visited);
        }
        if (!visitor.visit(node)) {
            return;
        }
        for (Field field : node.getDeclaredFields()) {
            if (AnnotationHelper.getAnnotationOrNull(field, FieldOrder.class) == null) {
                // a field without @FieldOrder is never read or written (the loader and the
                // dumper build their field list from the annotated fields only), so it is
                // not part of the validated type graph at all: neither its type nor the
                // generic shape of a container is checked. The same rule is applied by the
                // visitor of OrderedFieldValidator, so any helper field - a Logger, a
                // HashMap cache, a List<List<String>> matrix, ... - is legal as long as
                // it carries no @FieldOrder
                continue;
            }
            for (Node nested : nestedTypes(field)) {
                walk(nested.getType(), visited);
            }
        }
        walkSubclasses(node, visited);
    }

    /**
     * The {@code HasSubclass.getSubclasses()} alternates of {@code node} when the node
     * directly implements {@code HasSubclass} (or its deprecated predecessor), an empty
     * collection otherwise. The implementation is instantiated to enumerate the subclasses;
     * a missing/inaccessible/throwing no-arg constructor is reported as
     * {@code ValidationInstantiationException} / {@code ValidationIllegalAccessException},
     * as the validators did before the walker was extracted.
     */
    @SuppressWarnings("unchecked")
    static Collection<Class<?>> subclassesOf(Class<?> node) throws ValidationException {
        if (!ReflectionHelper.isDirectImplementsOrExtends(node, HasSubclass.class)) {
            return Collections.emptyList();
        }
        HasSubclass hs;
        try {
            hs = (HasSubclass) node.getDeclaredConstructor().newInstance();
        } catch (NoSuchMethodException | InstantiationException | InvocationTargetException e) {
            // no no-arg constructor, an abstract class/interface, or the constructor threw
            throw new ValidationInstantiationException(node, e);
        } catch (IllegalAccessException e) {
            throw new ValidationIllegalAccessException(node, e);
        }
        Collection<Class<?>> subclasses = hs.getSubclasses();
        // null means "no subclasses"; it used to surface as a NullPointerException
        return subclasses == null ? Collections.emptyList() : subclasses;
    }

    /**
     * Walks the classes returned by {@code HasSubclass.getSubclasses()} when the node
     * directly implements {@code HasSubclass} (see {@link #subclassesOf(Class)}).
     */
    private void walkSubclasses(Class<?> node, Set<Class<?>> visited) throws ValidationException {
        for (Class<?> subclass : subclassesOf(node)) {
            walk(subclass, visited);
        }
    }

    /**
     * Resolves the nested types of a field:
     * <ul>
     * <li>an array yields its component type ({@code CONTAINER} edge);</li>
     * <li>a {@code List} yields its element type ({@code CONTAINER} edge);</li>
     * <li>a {@code Map} yields its key and value types ({@code CONTAINER} edges);</li>
     * <li>any other field yields its declared type ({@code STRUCTURE} edge).</li>
     * </ul>
     * The {@code List}/{@code Map} branches match the exact declared types only (issue
     * 05) and resolve the type arguments through {@link GenericTypeResolver}
     * (issue 18).
     *
     * @throws UnsupportedTypeException when a {@code List}/{@code Map} type argument is
     * not a direct class — a raw container, a nested generic, a wildcard or a type
     * variable — naming the declaring class, the field and the actual unsupported
     * {@code Type}
     */
    public static List<Node> nestedTypes(Field field) throws UnsupportedTypeException {
        Class<?> fieldType = field.getType();
        if (fieldType.isArray()) {
            return Collections.singletonList(new Node(fieldType.getComponentType(), EdgeKind.CONTAINER));
        }
        if (List.class.equals(fieldType)) {
            Class<?> elementType = GenericTypeResolver.resolveClassArgument(field, 0);
            if (elementType == null) {
                throw unresolvableTypeArgument(field);
            }
            return Collections.singletonList(new Node(elementType, EdgeKind.CONTAINER));
        }
        if (Map.class.equals(fieldType)) {
            Class<?> keyType = GenericTypeResolver.resolveClassArgument(field, 0);
            Class<?> valueType = GenericTypeResolver.resolveClassArgument(field, 1);
            if (keyType == null || valueType == null) {
                throw unresolvableTypeArgument(field);
            }
            List<Node> nodes = new ArrayList<Node>(2);
            nodes.add(new Node(keyType, EdgeKind.CONTAINER));
            nodes.add(new Node(valueType, EdgeKind.CONTAINER));
            return nodes;
        }
        return Collections.singletonList(new Node(fieldType, EdgeKind.STRUCTURE));
    }

    private static UnsupportedTypeException unresolvableTypeArgument(Field field) {
        return new UnsupportedTypeException(field.getDeclaringClass().getName(), field.getName(),
                field.getGenericType().getTypeName());
    }
}
