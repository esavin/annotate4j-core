package annotate4j.core.validation.exceptions;

/**
 * Thrown when the type graph contains a cycle consisting only of mandatory edges —
 * nested-structure fields (which the loader reads unconditionally; there is no presence
 * marker for nullable/conditional links) and superclass links (whose fields are always
 * read as part of the instance). Such a cycle has no base case: loading the structure
 * never terminates, so the structure is rejected up front (issue 02).
 *
 * <p>A cycle that passes through a container edge (a List/Map/array element type) is NOT
 * rejected: an empty container is a valid base case that terminates the recursion.
 *
 * @author Eugene Savin
 */
public class MandatoryRecursionException extends ValidationException {

    private final String cyclePath;

    public MandatoryRecursionException(String cyclePath) {
        this.cyclePath = cyclePath;
    }

    /**
     * The mandatory cycle as a chain of class names, e.g. {@code A -> B -> A}.
     */
    public String getCyclePath() {
        return cyclePath;
    }

    @Override
    public String getMessage() {
        return "Mandatory recursion without a base case: " + cyclePath
                + "; a recursive field is read unconditionally, so loading this structure"
                + " never terminates — route the recursion through a container"
                + " (List/Map/array) so that an empty container can terminate it";
    }
}
