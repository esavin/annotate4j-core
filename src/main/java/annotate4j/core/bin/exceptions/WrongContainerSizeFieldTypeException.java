package annotate4j.core.bin.exceptions;

/**
 * Throws if ContainerSize.fieldName() has not a Number type
 *
 * @author Eugene Savin
 */
public class WrongContainerSizeFieldTypeException extends FieldReadException {

    private String type;

    private String containerName;

    /**
     * Name of the counter field named by {@code ContainerSize.fieldName()} whose value
     * turned out not to be a {@code Number}; may be {@code null} when the caller does
     * not know it (issue 26).
     */
    private String counterName;

    public WrongContainerSizeFieldTypeException(String containerName, String type) {
        this(containerName, type, null);
    }

    public WrongContainerSizeFieldTypeException(String containerName, String type, String counterName) {
        this.containerName = containerName;
        this.type = type;
        this.counterName = counterName;
    }

    public String getContainerName() {
        return containerName;
    }

    public String getType() {
        return type;
    }

    public String getCounterName() {
        return counterName;
    }

    /**
     * Returns the detail message string of this throwable.
     *
     * @return the detail message string of this <tt>Throwable</tt> instance
     *         (which may be <tt>null</tt>).
     */
    @Override
    public String getMessage() {
        String counter = counterName == null ? "" : " (counter field " + counterName + ")";
        return "A type " + type + " not a java.lang.Number. ContainerSize" + counter
                + " should be a Number for container " + getContainerName();
    }
}
