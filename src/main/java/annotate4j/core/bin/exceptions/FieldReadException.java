package annotate4j.core.bin.exceptions;

/**
 * @author Eugene Savin
 */
public class FieldReadException extends Exception {

    private Object partialCreatedInstance;
    /**
     * True when this exception was raised because the end of the stream was reached while
     * reading from the {@code DataInput} (issue 03). The marker is set only at the actual
     * read boundaries of the loader, so an {@code EOFException} thrown by application code
     * (a constructor, a setter, an injection callback) is never mistaken for the end of the
     * stream. The until-EOF container loops and the partial-instance logic use this marker —
     * not a cause-chain scan — to classify the failure.
     */
    private boolean streamEof;

    /**
     * Constructs a new exception with <code>null</code> as its detail message.
     * The cause is not initialized, and may subsequently be initialized by a
     * call to {@link #initCause}.
     */
    public FieldReadException() {
    }

    /**
     * Constructs a new exception with the specified cause and a detail
     * message of <tt>(cause==null ? null : cause.toString())</tt> (which
     * typically contains the class and detail message of <tt>cause</tt>).
     * This constructor is useful for exceptions that are little more than
     * wrappers for other throwables (for example, {@link
     * java.security.PrivilegedActionException}).
     *
     * @param cause the cause (which is saved for later retrieval by the
     *              {@link #getCause()} method).  (A <tt>null</tt> value is
     *              permitted, and indicates that the cause is nonexistent or
     *              unknown.)
     * @since 1.4
     */
    public FieldReadException(Throwable cause) {
        super(cause);
    }

    /**
     * Constructs a new exception with the specified detail message.  The
     * cause is not initialized, and may subsequently be initialized by
     * a call to {@link #initCause}.
     *
     * @param message the detail message. The detail message is saved for
     *                later retrieval by the {@link #getMessage()} method.
     */
    public FieldReadException(String message) {
        super(message);
    }

    /**
     * Constructs a new exception with the specified detail message and
     * cause.  <p>Note that the detail message associated with
     * <code>cause</code> is <i>not</i> automatically incorporated in
     * this exception's detail message.
     *
     * @param message the detail message (which is saved for later retrieval
     *                by the {@link #getMessage()} method).
     * @param cause   the cause (which is saved for later retrieval by the
     *                {@link #getCause()} method).  (A <tt>null</tt> value is
     *                permitted, and indicates that the cause is nonexistent or
     *                unknown.)
     * @since 1.4
     */
    public FieldReadException(String message, Throwable cause) {
        super(message, cause);
    }

    public Object getPartialCreatedInstance() {
        return partialCreatedInstance;
    }

    public void setPartialCreatedInstance(Object partialCreatedInstance) {
        this.partialCreatedInstance = partialCreatedInstance;
    }

    public boolean isStreamEof() {
        return streamEof;
    }

    public void setStreamEof(boolean streamEof) {
        this.streamEof = streamEof;
    }
}
